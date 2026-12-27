package com.example.util

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Real device security capabilities detected through AndroidX BiometricManager & KeyguardManager.
 */
data class BiometricCapability(
    val hasStrongBiometric: Boolean,
    val hasWeakBiometric: Boolean,
    val hasDeviceCredential: Boolean,
    val strongBiometricStatus: Int,
    val weakBiometricStatus: Int,
    val deviceCredentialStatus: Int
) {
    val hasAnyBiometric: Boolean get() = hasStrongBiometric || hasWeakBiometric
    val canAuthenticate: Boolean get() = hasAnyBiometric || hasDeviceCredential
    val canUseFallbackCredential: Boolean get() = hasDeviceCredential && hasAnyBiometric
    val isOnlyDeviceCredential: Boolean get() = !hasAnyBiometric && hasDeviceCredential
}

enum class AppLockAuthMode {
    PREFER_BIOMETRIC,
    DEVICE_CREDENTIAL_ONLY
}

tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/**
 * Wrapper around AndroidX BiometricPrompt supporting:
 * - Fingerprint (Class 3 / BIOMETRIC_STRONG)
 * - Face Authentication (Class 3 or Class 2 / BIOMETRIC_WEAK depending on device hardware)
 * - Device PIN / Pattern / Password fallback (DEVICE_CREDENTIAL)
 *
 * Handles Android API 24–37 compatibility rules safely so `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`
 * never throws IllegalArgumentException on Android 11+ (API 30+).
 */
object BiometricAuthenticatorHelper {

    fun getCapability(context: Context): BiometricCapability {
        val manager = BiometricManager.from(context)
        val strongStatus = manager.canAuthenticate(BIOMETRIC_STRONG)
        val weakStatus = manager.canAuthenticate(BIOMETRIC_WEAK)
        val deviceStatus = manager.canAuthenticate(DEVICE_CREDENTIAL)

        // KeyguardManager provides an extra reliable check for older APIs (24–29)
        val keyguardSecure = runCatching {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isDeviceSecure == true
        }.getOrDefault(false)

        return BiometricCapability(
            hasStrongBiometric = strongStatus == BiometricManager.BIOMETRIC_SUCCESS,
            hasWeakBiometric = weakStatus == BiometricManager.BIOMETRIC_SUCCESS,
            hasDeviceCredential = deviceStatus == BiometricManager.BIOMETRIC_SUCCESS || keyguardSecure,
            strongBiometricStatus = strongStatus,
            weakBiometricStatus = weakStatus,
            deviceCredentialStatus = deviceStatus
        )
    }

    fun capabilitySummary(capability: BiometricCapability, isBn: Boolean): String {
        return when {
            capability.hasStrongBiometric && capability.hasDeviceCredential ->
                if (isBn) "ফিঙ্গারপ্রিন্ট / ফেস এবং ডিভাইস PIN/প্যাটার্ন সক্রিয়"
                else "Fingerprint / Face & Device PIN/Pattern ready"
            capability.hasWeakBiometric && capability.hasDeviceCredential ->
                if (isBn) "ফেস/বায়োমেট্রিক এবং ডিভাইস PIN/প্যাটার্ন সক্রিয়"
                else "Face/Biometric & Device PIN/Pattern ready"
            capability.hasAnyBiometric ->
                if (isBn) "ফিঙ্গারপ্রিন্ট / ফেস আনলক সক্রিয়"
                else "Fingerprint / Face unlock ready"
            capability.hasDeviceCredential ->
                if (isBn) "ডিভাইস PIN / প্যাটার্ন / পাসওয়ার্ড সক্রিয়"
                else "Device PIN / Pattern / Password ready"
            else ->
                if (isBn) "ফোনে কোনো স্ক্রিন লক বা বায়োমেট্রিক সেট করা নেই"
                else "No biometric or screen lock set on this device"
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        cancelText: String,
        mode: AppLockAuthMode = AppLockAuthMode.PREFER_BIOMETRIC,
        onSucceeded: () -> Unit,
        onFailedAttempt: () -> Unit,
        onError: (errorCode: Int, message: String, isUserCancelled: Boolean) -> Unit
    ) {
        val capability = getCapability(activity)
        if (!capability.canAuthenticate) {
            onError(
                BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                "No biometric or device screen lock is configured on this phone.",
                false
            )
            return
        }

        val effectiveMode = if (mode == AppLockAuthMode.PREFER_BIOMETRIC && !capability.hasAnyBiometric) {
            AppLockAuthMode.DEVICE_CREDENTIAL_ONLY
        } else {
            mode
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSucceeded()
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                onFailedAttempt()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                // If user tapped "Use PIN / Pattern" on a biometric prompt (e.g., weak face unlock or API 24-29),
                // seamlessly open the Android Device Credential prompt instead of failing.
                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                    effectiveMode == AppLockAuthMode.PREFER_BIOMETRIC &&
                    capability.hasDeviceCredential
                ) {
                    authenticateDeviceCredentialOnly(
                        activity = activity,
                        title = title,
                        subtitle = subtitle,
                        onSucceeded = onSucceeded,
                        onFailedAttempt = onFailedAttempt,
                        onError = onError
                    )
                    return
                }
                val isCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                onError(errorCode, errString.toString(), isCancelled)
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)

        val promptInfo = try {
            buildPromptInfo(
                capability = capability,
                effectiveMode = effectiveMode,
                title = title,
                subtitle = subtitle,
                negativeButtonText = negativeButtonText,
                cancelText = cancelText
            )
        } catch (e: IllegalArgumentException) {
            // Defensive fallback if an OEM ROM rejects a combined authenticator flag.
            if (capability.hasDeviceCredential) {
                authenticateDeviceCredentialOnly(
                    activity = activity,
                    title = title,
                    subtitle = subtitle,
                    onSucceeded = onSucceeded,
                    onFailedAttempt = onFailedAttempt,
                    onError = onError
                )
                return
            }
            onError(
                BiometricPrompt.ERROR_HW_UNAVAILABLE,
                e.localizedMessage ?: "Biometric authentication unavailable.",
                false
            )
            return
        }

        runCatching {
            prompt.authenticate(promptInfo)
        }.onFailure { err ->
            if (effectiveMode == AppLockAuthMode.PREFER_BIOMETRIC && capability.hasDeviceCredential) {
                authenticateDeviceCredentialOnly(
                    activity = activity,
                    title = title,
                    subtitle = subtitle,
                    onSucceeded = onSucceeded,
                    onFailedAttempt = onFailedAttempt,
                    onError = onError
                )
            } else {
                onError(
                    BiometricPrompt.ERROR_HW_UNAVAILABLE,
                    err.localizedMessage ?: "Unable to launch authentication prompt.",
                    false
                )
            }
        }
    }

    private fun authenticateDeviceCredentialOnly(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSucceeded: () -> Unit,
        onFailedAttempt: () -> Unit,
        onError: (errorCode: Int, message: String, isUserCancelled: Boolean) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSucceeded()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onFailedAttempt()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    val isCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    onError(errorCode, errString.toString(), isCancelled)
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(DEVICE_CREDENTIAL)
            .build()
        runCatching { prompt.authenticate(info) }
            .onFailure { err ->
                onError(
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                    err.localizedMessage ?: "Unable to launch device lock verification.",
                    false
                )
            }
    }

    private fun buildPromptInfo(
        capability: BiometricCapability,
        effectiveMode: AppLockAuthMode,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        cancelText: String
    ): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)

        if (effectiveMode == AppLockAuthMode.DEVICE_CREDENTIAL_ONLY) {
            return builder
                .setAllowedAuthenticators(DEVICE_CREDENTIAL)
                .build()
        }

        // API 30+ supports BIOMETRIC_STRONG | DEVICE_CREDENTIAL directly with no negative button.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            capability.hasStrongBiometric &&
            capability.hasDeviceCredential
        ) {
            return builder
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build()
        }

        // Class 2 Face Unlock (BIOMETRIC_WEAK) or API 24–29 biometric uses a negative button
        // that triggers DEVICE_CREDENTIAL fallback cleanly on tap.
        val bioFlag = when {
            capability.hasStrongBiometric -> BIOMETRIC_STRONG
            else -> BIOMETRIC_WEAK
        }
        return builder
            .setAllowedAuthenticators(bioFlag)
            .setConfirmationRequired(false)
            .setNegativeButtonText(if (capability.hasDeviceCredential) negativeButtonText else cancelText)
            .build()
    }

    fun openSecuritySettings(context: Context) {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                        putExtra(
                            Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
                        )
                    }
                )
            }
            add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (intent in candidates) {
            val started = runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return
        }
    }
}
