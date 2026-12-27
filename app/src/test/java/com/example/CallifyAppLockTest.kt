package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.util.AppLockLogic
import com.example.util.AppLockStore
import com.example.util.BiometricAuthenticatorHelper
import com.example.util.BiometricCapability
import androidx.biometric.BiometricManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyAppLockTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(AppLockStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun appLockStore_defaultsOffAndPersistsPerUserAcrossSimulatedRestart() {
        val userA = "uid_alice_001"
        val userB = "uid_bob_002"

        // Brand-new users default to disabled with no explicit choice
        assertFalse(AppLockStore.isEnabled(context, userA))
        assertFalse(AppLockStore.hasExplicitChoice(context, userA))
        assertFalse(AppLockStore.isEnabled(context, userB))

        // Enable for userA only
        AppLockStore.setEnabled(context, userA, true)
        assertTrue(AppLockStore.isEnabled(context, userA))
        assertTrue(AppLockStore.hasExplicitChoice(context, userA))

        // Account isolation: userB remains unaffected
        assertFalse(AppLockStore.isEnabled(context, userB))
        assertFalse(AppLockStore.hasExplicitChoice(context, userB))

        // Simulate reading back on cold restart
        val freshCtx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(AppLockStore.isEnabled(freshCtx, userA))
        val restartState = AppLockLogic.initialState(userA, AppLockStore.isEnabled(freshCtx, userA))
        assertTrue(restartState.enabled)
        assertTrue(restartState.isLocked)
        assertTrue(restartState.autoPromptPending)
    }

    @Test
    fun appLockStore_neverStoresPlaintextPinOrPasswordKeys() {
        AppLockStore.setEnabled(context, "uid_sec_test", true)
        val allKeys = context.getSharedPreferences(AppLockStore.PREFS_NAME, Context.MODE_PRIVATE)
            .all
            .keys
            .map { it.lowercase() }

        assertTrue(allKeys.isNotEmpty())
        allKeys.forEach { key ->
            assertFalse("Unexpected credential key found: $key", key.contains("pin"))
            assertFalse("Unexpected credential key found: $key", key.contains("password"))
            assertFalse("Unexpected credential key found: $key", key.contains("passcode"))
            assertFalse("Unexpected credential key found: $key", key.contains("pattern"))
            assertFalse("Unexpected credential key found: $key", key.contains("secret"))
        }
    }

    @Test
    fun appLockLogic_authSuccessAndFailureKeepLockedUntilVerified() {
        var state = AppLockLogic.initialState("uid_u1", localEnabled = true)
        assertTrue(state.isLocked)

        state = AppLockLogic.onPromptLaunched(state)
        assertTrue(state.isPromptActive)
        assertFalse(state.autoPromptPending)

        // Failed biometric attempt must keep app locked and increment attempt counter
        state = AppLockLogic.onAuthFailedAttempt(state, "Biometric mismatch")
        assertTrue(state.isLocked)
        assertEquals(1, state.failedAttempts)
        assertEquals("Biometric mismatch", state.errorMessage)

        // User cancel keeps app locked without looping auto-prompt
        state = AppLockLogic.onAuthError(state, "Canceled", isUserCancelled = true)
        assertTrue(state.isLocked)
        assertFalse(state.isPromptActive)
        assertFalse(state.autoPromptPending)
        assertNull(state.errorMessage)

        // Non-cancel error keeps app locked and surfaces error message
        state = AppLockLogic.onPromptLaunched(state)
        state = AppLockLogic.onAuthError(state, "Too many attempts", isUserCancelled = false)
        assertTrue(state.isLocked)
        assertFalse(state.isPromptActive)
        assertNotNull(state.errorMessage)

        // Only explicit success unlocks the app
        state = AppLockLogic.onPromptLaunched(state)
        state = AppLockLogic.onAuthSucceeded(state)
        assertFalse(state.isLocked)
        assertFalse(state.isPromptActive)
        assertEquals(0, state.failedAttempts)
        assertNull(state.errorMessage)
    }

    @Test
    fun appLockLogic_backgroundRelocksOnlyWhenNotAuthenticating() {
        var state = AppLockLogic.initialState("uid_u2", localEnabled = true)
        state = AppLockLogic.onAuthSucceeded(state)
        assertFalse(state.isLocked)

        // Backgrounding while unlocked MUST re-lock immediately
        state = AppLockLogic.onStop(state)
        assertTrue(state.isLocked)
        assertTrue(state.autoPromptPending)

        // Unlock again, launch system biometric/PIN prompt, and verify ON_STOP during prompt does NOT loop
        state = AppLockLogic.onAuthSucceeded(state)
        state = AppLockLogic.onPromptLaunched(state)
        val afterStopDuringPrompt = AppLockLogic.onStop(state)
        assertFalse(afterStopDuringPrompt.isLocked)
        assertTrue(afterStopDuringPrompt.isPromptActive)

        // Returning to foreground when locked queues one prompt
        val lockedState = AppLockLogic.onAuthError(afterStopDuringPrompt, null, isUserCancelled = true)
        val resumedState = AppLockLogic.onStart(lockedState)
        assertTrue(resumedState.isLocked)
        assertTrue(resumedState.autoPromptPending)
    }

    @Test
    fun appLockLogic_logoutAndAccountSwitchPreservePerUserIsolation() {
        AppLockStore.setEnabled(context, "uid_old", true)
        AppLockStore.setEnabled(context, "uid_new", false)

        // Logout does not wipe uid_old preference
        assertTrue(AppLockStore.isEnabled(context, "uid_old"))

        // Switching to uid_new initializes unlocked state
        val newAccountState = AppLockLogic.initialState("uid_new", AppLockStore.isEnabled(context, "uid_new"))
        assertFalse(newAccountState.enabled)
        assertFalse(newAccountState.isLocked)

        // Switching back to uid_old locks immediately again
        val oldAccountBack = AppLockLogic.initialState("uid_old", AppLockStore.isEnabled(context, "uid_old"))
        assertTrue(oldAccountBack.enabled)
        assertTrue(oldAccountBack.isLocked)
    }

    @Test
    fun appLockLogic_remoteHydrationGuardsAgainstLockoutWithoutDeviceSecurity() {
        // Fresh install, remote says true, device HAS lock -> hydrate & lock
        assertTrue(
            AppLockLogic.shouldHydrateFromRemote(
                hasLocalExplicitChoice = false,
                remoteEnabled = true,
                deviceCanAuthenticate = true
            )
        )
        // Fresh install, remote says true, device has NO lock -> do NOT lock out user
        assertFalse(
            AppLockLogic.shouldHydrateFromRemote(
                hasLocalExplicitChoice = false,
                remoteEnabled = true,
                deviceCanAuthenticate = false
            )
        )
        // Explicit local choice always wins on this device
        assertFalse(
            AppLockLogic.shouldHydrateFromRemote(
                hasLocalExplicitChoice = true,
                remoteEnabled = true,
                deviceCanAuthenticate = true
            )
        )
    }

    @Test
    fun biometricCapability_flagsAndFallbackSummariesMatchDeviceHardware() {
        val strongAndPin = BiometricCapability(
            hasStrongBiometric = true,
            hasWeakBiometric = true,
            hasDeviceCredential = true,
            strongBiometricStatus = BiometricManager.BIOMETRIC_SUCCESS,
            weakBiometricStatus = BiometricManager.BIOMETRIC_SUCCESS,
            deviceCredentialStatus = BiometricManager.BIOMETRIC_SUCCESS
        )
        assertTrue(strongAndPin.canAuthenticate)
        assertTrue(strongAndPin.canUseFallbackCredential)
        assertFalse(strongAndPin.isOnlyDeviceCredential)
        assertTrue(BiometricAuthenticatorHelper.capabilitySummary(strongAndPin, false).contains("Fingerprint"))

        val weakFaceAndPin = strongAndPin.copy(
            hasStrongBiometric = false,
            strongBiometricStatus = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
        )
        assertTrue(weakFaceAndPin.canAuthenticate)
        assertTrue(weakFaceAndPin.hasAnyBiometric)
        assertTrue(weakFaceAndPin.canUseFallbackCredential)
        assertTrue(BiometricAuthenticatorHelper.capabilitySummary(weakFaceAndPin, false).contains("Face"))

        val pinOnly = weakFaceAndPin.copy(
            hasWeakBiometric = false,
            weakBiometricStatus = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
        )
        assertTrue(pinOnly.canAuthenticate)
        assertTrue(pinOnly.isOnlyDeviceCredential)
        assertFalse(pinOnly.canUseFallbackCredential)
        assertTrue(BiometricAuthenticatorHelper.capabilitySummary(pinOnly, false).contains("PIN"))

        val none = pinOnly.copy(
            hasDeviceCredential = false,
            deviceCredentialStatus = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
        )
        assertFalse(none.canAuthenticate)
        assertTrue(BiometricAuthenticatorHelper.capabilitySummary(none, false).contains("No biometric"))
    }
}
