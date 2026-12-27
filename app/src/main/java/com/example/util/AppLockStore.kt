package com.example.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Immutable session state for Callify ZX's real AndroidX Biometric App Lock.
 * Never stores any custom PIN, pattern, password, or biometric data.
 */
data class AppLockState(
    val userId: String = "",
    val enabled: Boolean = false,
    val isLocked: Boolean = false,
    val isPromptActive: Boolean = false,
    val failedAttempts: Int = 0,
    val errorMessage: String? = null,
    val autoPromptPending: Boolean = false
)

/**
 * Pure, testable state transition logic for Callify ZX App Lock.
 */
object AppLockLogic {
    fun initialState(userId: String, localEnabled: Boolean): AppLockState = AppLockState(
        userId = userId,
        enabled = localEnabled,
        isLocked = localEnabled,
        isPromptActive = false,
        failedAttempts = 0,
        errorMessage = null,
        autoPromptPending = localEnabled
    )

    fun onToggleApplied(state: AppLockState, newEnabled: Boolean): AppLockState = state.copy(
        enabled = newEnabled,
        isLocked = false,
        isPromptActive = false,
        failedAttempts = 0,
        errorMessage = null,
        autoPromptPending = false
    )

    fun shouldHydrateFromRemote(
        hasLocalExplicitChoice: Boolean,
        remoteEnabled: Boolean?,
        deviceCanAuthenticate: Boolean
    ): Boolean {
        return !hasLocalExplicitChoice && remoteEnabled == true && deviceCanAuthenticate
    }

    fun onRemoteHydrated(state: AppLockState, enableAndLock: Boolean): AppLockState {
        if (!enableAndLock) return state
        return state.copy(
            enabled = true,
            isLocked = true,
            autoPromptPending = true,
            errorMessage = null
        )
    }

    fun onStop(state: AppLockState): AppLockState {
        // Never re-lock because the system biometric or device credential UI covered the Activity.
        if (!state.enabled || state.isPromptActive) return state
        return state.copy(
            isLocked = true,
            errorMessage = null,
            autoPromptPending = true
        )
    }

    fun onStart(state: AppLockState): AppLockState {
        if (!state.enabled || !state.isLocked || state.isPromptActive) return state
        return state.copy(autoPromptPending = true)
    }

    fun onPromptLaunched(state: AppLockState): AppLockState = state.copy(
        isPromptActive = true,
        autoPromptPending = false,
        errorMessage = null
    )

    fun onAuthSucceeded(state: AppLockState): AppLockState = state.copy(
        isLocked = false,
        isPromptActive = false,
        failedAttempts = 0,
        errorMessage = null,
        autoPromptPending = false
    )

    fun onAuthFailedAttempt(state: AppLockState, message: String): AppLockState = state.copy(
        isLocked = true,
        failedAttempts = state.failedAttempts + 1,
        errorMessage = message
    )

    fun onAuthError(
        state: AppLockState,
        message: String?,
        isUserCancelled: Boolean
    ): AppLockState = state.copy(
        isLocked = true,
        isPromptActive = false,
        autoPromptPending = false,
        errorMessage = if (isUserCancelled) null else message
    )

    fun onDeviceCredentialRemoved(state: AppLockState, message: String): AppLockState = state.copy(
        isLocked = true,
        isPromptActive = false,
        autoPromptPending = false,
        errorMessage = message
    )
}

/**
 * Local zero-cost persistence strictly for per-UID App Lock enabled/disabled boolean flags.
 *
 * Security guarantee:
 * - Zero custom PINs, patterns, passwords, hashes, or biometric templates are ever stored.
 * - All credential verification is delegated exclusively to AndroidX BiometricPrompt / Keystore / OS lock screen.
 * - Scoped per Firebase UID so Account Switching never leaks an unlocked session or overwrites another user's choice.
 */
object AppLockStore {
    internal const val PREFS_NAME = "callify_app_lock_prefs"
    private const val KEY_ENABLED_PREFIX = "app_lock_enabled_"
    private const val KEY_EXPLICIT_PREFIX = "app_lock_explicit_"

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context, userId: String): Boolean {
        if (userId.isBlank()) return false
        return prefs(context).getBoolean(KEY_ENABLED_PREFIX + userId, false)
    }

    fun hasExplicitChoice(context: Context, userId: String): Boolean {
        if (userId.isBlank()) return false
        return prefs(context).getBoolean(KEY_EXPLICIT_PREFIX + userId, false)
    }

    fun setEnabled(context: Context, userId: String, enabled: Boolean) {
        if (userId.isBlank()) return
        prefs(context).edit()
            .putBoolean(KEY_ENABLED_PREFIX + userId, enabled)
            .putBoolean(KEY_EXPLICIT_PREFIX + userId, true)
            .commit()
        _revision.value++
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        prefs(context).edit()
            .remove(KEY_ENABLED_PREFIX + userId)
            .remove(KEY_EXPLICIT_PREFIX + userId)
            .commit()
        _revision.value++
    }
}
