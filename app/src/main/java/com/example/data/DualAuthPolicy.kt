package com.example.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider

/**
 * Snapshot of linked authentication providers on a FirebaseUser.
 * Used for pure, testable gating and safe account migration logic.
 */
data class AccountProviders(
    val uid: String,
    val email: String,
    val hasGoogle: Boolean,
    val hasPassword: Boolean,
    val isEmailVerified: Boolean,
    val isAnonymous: Boolean
) {
    val isGoogleOnly: Boolean get() = hasGoogle && !hasPassword
    val isPasswordOnly: Boolean get() = hasPassword && !hasGoogle
    val isDualLinked: Boolean get() = hasGoogle && hasPassword
}

data class PasswordValidationResult(
    val isValid: Boolean,
    val hasMinLength: Boolean,
    val hasUppercase: Boolean,
    val hasLowercase: Boolean,
    val hasDigit: Boolean,
    val hasSpecial: Boolean,
    val matchesConfirmation: Boolean,
    val errorMessage: String?
)

/**
 * Security, validation, error-mapping, and safe-migration rules for Callify ZX's
 * zero-budget Dual Authentication System (Google Sign-In + Gmail & Password).
 */
object DualAuthPolicy {
    const val MIN_PASSWORD_LENGTH = 8
    const val VERIFICATION_RESEND_COOLDOWN_SECONDS = 60
    const val PASSWORD_RESET_COOLDOWN_SECONDS = 60

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
    private val GMAIL_DOMAINS = setOf("gmail.com", "googlemail.com")

    fun normalizeEmail(raw: String): String = raw.trim().lowercase()

    fun isValidEmailFormat(raw: String): Boolean {
        val email = normalizeEmail(raw)
        return email.isNotEmpty() && email.length <= 254 && EMAIL_REGEX.matches(email)
    }

    fun isGmailAddress(raw: String): Boolean {
        val email = normalizeEmail(raw)
        if (!isValidEmailFormat(email)) return false
        val domain = email.substringAfter('@', "")
        return domain in GMAIL_DOMAINS
    }

    fun validateGmailForRegistration(raw: String, isBn: Boolean): String? {
        val email = normalizeEmail(raw)
        if (email.isEmpty()) {
            return if (isBn) "Gmail ঠিকানা লিখুন।" else "Please enter your Gmail address."
        }
        if (!isValidEmailFormat(email)) {
            return if (isBn) "সঠিক Gmail ঠিকানা লিখুন।" else "Please enter a valid Gmail address."
        }
        if (!isGmailAddress(email)) {
            return if (isBn) {
                "নতুন রেজিস্ট্রেশনের জন্য @gmail.com অথবা @googlemail.com ঠিকানা ব্যবহার করুন।"
            } else {
                "Please use a @gmail.com or @googlemail.com address to register."
            }
        }
        return null
    }

    fun validateEmailForLogin(raw: String, isBn: Boolean): String? {
        val email = normalizeEmail(raw)
        if (email.isEmpty()) {
            return if (isBn) "Gmail ঠিকানা লিখুন।" else "Please enter your Gmail address."
        }
        if (!isValidEmailFormat(email)) {
            return if (isBn) "সঠিক ইমেইল ঠিকানা লিখুন।" else "Please enter a valid email address."
        }
        return null
    }

    fun validatePassword(
        password: String,
        confirmPassword: String? = null,
        isBn: Boolean = false
    ): PasswordValidationResult {
        val hasMinLength = password.length >= MIN_PASSWORD_LENGTH
        val hasUppercase = password.any { it.isUpperCase() }
        val hasLowercase = password.any { it.isLowerCase() }
        val hasDigit = password.any { it.isDigit() }
        val hasSpecial = password.any { !it.isLetterOrDigit() && !it.isWhitespace() }
        val matchesConfirmation = confirmPassword == null || password == confirmPassword

        val error = when {
            password.isEmpty() ->
                if (isBn) "পাসওয়ার্ড লিখুন।" else "Please enter a password."
            password.trim().length != password.length ->
                if (isBn) "পাসওয়ার্ডের শুরুতে বা শেষে ফাঁকা স্পেস রাখা যাবে না।"
                else "Password cannot start or end with spaces."
            !hasMinLength ->
                if (isBn) "পাসওয়ার্ড কমপক্ষে $MIN_PASSWORD_LENGTH অক্ষরের হতে হবে।"
                else "Password must be at least $MIN_PASSWORD_LENGTH characters."
            !hasUppercase ->
                if (isBn) "কমপক্ষে ১টি বড় হাতের অক্ষর (A–Z) দিন।"
                else "Include at least 1 uppercase letter (A–Z)."
            !hasLowercase ->
                if (isBn) "কমপক্ষে ১টি ছোট হাতের অক্ষর (a–z) দিন।"
                else "Include at least 1 lowercase letter (a–z)."
            !hasDigit ->
                if (isBn) "কমপক্ষে ১টি সংখ্যা (0–9) দিন।"
                else "Include at least 1 number (0–9)."
            !hasSpecial ->
                if (isBn) "কমপক্ষে ১টি বিশেষ চিহ্ন (!@#\$%^&*) দিন।"
                else "Include at least 1 special character (!@#\$%^&*)."
            !matchesConfirmation ->
                if (isBn) "পাসওয়ার্ড ও কনফার্ম পাসওয়ার্ড মেলেনি।"
                else "Password and Confirm Password do not match."
            else -> null
        }

        return PasswordValidationResult(
            isValid = error == null,
            hasMinLength = hasMinLength,
            hasUppercase = hasUppercase,
            hasLowercase = hasLowercase,
            hasDigit = hasDigit,
            hasSpecial = hasSpecial,
            matchesConfirmation = matchesConfirmation,
            errorMessage = error
        )
    }

    fun fromFirebaseUser(user: FirebaseUser): AccountProviders {
        val providerIds = user.providerData.map { it.providerId }.toSet()
        return AccountProviders(
            uid = user.uid,
            email = user.email.orEmpty(),
            hasGoogle = GoogleAuthProvider.PROVIDER_ID in providerIds,
            hasPassword = EmailAuthProvider.PROVIDER_ID in providerIds,
            isEmailVerified = user.isEmailVerified,
            isAnonymous = user.isAnonymous
        )
    }

    /**
     * New/unverified Email+Password-only accounts MUST verify email before accessing chats/profile.
     * Existing Google Sign-In users and dual-linked Google+Password accounts are NOT blocked.
     */
    fun requiresEmailVerification(providers: AccountProviders): Boolean {
        return !providers.isAnonymous &&
            providers.hasPassword &&
            !providers.hasGoogle &&
            !providers.isEmailVerified
    }

    fun requiresEmailVerification(user: FirebaseUser?): Boolean {
        if (user == null) return false
        return requiresEmailVerification(fromFirebaseUser(user))
    }

    fun verifySameUid(uidBefore: String, uidAfter: String): Boolean {
        return uidBefore.isNotBlank() && uidBefore == uidAfter
    }

    fun verifySameEmail(expectedEmail: String, reauthenticatedEmail: String): Boolean {
        val a = normalizeEmail(expectedEmail)
        val b = normalizeEmail(reauthenticatedEmail)
        return a.isNotEmpty() && a == b
    }

    fun mapAuthError(throwable: Throwable, isBn: Boolean, isLinkingFlow: Boolean = false): String {
        val errorCode = (throwable as? FirebaseAuthException)?.errorCode.orEmpty()
        return when {
            throwable is FirebaseAuthUserCollisionException ||
                errorCode == "ERROR_EMAIL_ALREADY_IN_USE" ||
                errorCode == "ERROR_CREDENTIAL_ALREADY_IN_USE" ||
                errorCode == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> {
                if (isLinkingFlow) {
                    if (isBn) {
                        "এই ইমেইল বা পাসওয়ার্ড ক্রেডেনশিয়াল ইতিমধ্যেই অন্য অ্যাকাউন্টের সাথে যুক্ত আছে। নিরাপত্তার জন্য কোনো অ্যাকাউন্ট একীভূত বা মুছে ফেলা হয়নি।"
                    } else {
                        "This email or credential is already associated with another account. For safety, no accounts were merged or deleted."
                    }
                } else {
                    if (isBn) {
                        "এই Gmail দিয়ে আগে থেকেই একটি অ্যাকাউন্ট রয়েছে। আপনি আগে Google দিয়ে লগইন করে থাকলে 'Continue with Google' ব্যবহার করুন এবং Settings থেকে নিরাপদভাবে Password যুক্ত করুন।"
                    } else {
                        "An account with this email already exists. If you signed up with Google, tap 'Continue with Google' and safely link a Password in Settings."
                    }
                }
            }
            errorCode == "ERROR_PROVIDER_ALREADY_LINKED" -> {
                if (isBn) "এই অ্যাকাউন্টে আগে থেকেই Password লগইন যুক্ত আছে।"
                else "Password login is already linked to this account."
            }
            throwable is FirebaseAuthWeakPasswordException || errorCode == "ERROR_WEAK_PASSWORD" -> {
                if (isBn) {
                    "পাসওয়ার্ডটি দুর্বল। বড়-ছোট অক্ষর, সংখ্যা ও বিশেষ চিহ্নসহ কমপক্ষে $MIN_PASSWORD_LENGTH অক্ষরের পাসওয়ার্ড দিন।"
                } else {
                    "Password is too weak. Use at least $MIN_PASSWORD_LENGTH characters with uppercase, lowercase, a digit, and a symbol."
                }
            }
            throwable is FirebaseAuthRecentLoginRequiredException ||
                errorCode == "ERROR_REQUIRES_RECENT_LOGIN" -> {
                if (isBn) {
                    "নিরাপত্তার জন্য আবার Google দিয়ে পুনঃযাচাই (re-authenticate) করুন।"
                } else {
                    "For security, please re-authenticate with Google and try again."
                }
            }
            throwable is FirebaseTooManyRequestsException ||
                errorCode == "ERROR_TOO_MANY_REQUESTS" -> {
                if (isBn) {
                    "অনেকবার চেষ্টা করা হয়েছে। কিছুক্ষণ পর আবার চেষ্টা করুন।"
                } else {
                    "Too many attempts. Please wait a moment and try again."
                }
            }
            errorCode == "ERROR_OPERATION_NOT_ALLOWED" -> {
                if (isBn) {
                    "Firebase Console-এ Email/Password লগইন এখনো চালু করা হয়নি। Authentication → Sign-in method → Email/Password চালু করুন।"
                } else {
                    "Email/Password sign-in is not yet enabled in Firebase Console (Authentication → Sign-in method → Email/Password)."
                }
            }
            throwable is FirebaseAuthInvalidUserException ||
                errorCode == "ERROR_USER_NOT_FOUND" -> {
                if (isBn) "এই Gmail-এ কোনো অ্যাকাউন্ট পাওয়া যায়নি।"
                else "No account found for this email address."
            }
            errorCode == "ERROR_USER_DISABLED" -> {
                if (isBn) "এই অ্যাকাউন্টটি নিষ্ক্রিয় করা হয়েছে।"
                else "This account has been disabled."
            }
            errorCode == "ERROR_INVALID_EMAIL" -> {
                if (isBn) "সঠিক ইমেইল ঠিকানা লিখুন।"
                else "Please enter a valid email address."
            }
            throwable is FirebaseAuthInvalidCredentialsException ||
                errorCode == "ERROR_WRONG_PASSWORD" ||
                errorCode == "ERROR_INVALID_LOGIN_CREDENTIALS" -> {
                if (isBn) {
                    "ইমেইল বা পাসওয়ার্ড সঠিক নয়। আপনি Google দিয়ে সাইন আপ করে থাকলে 'Continue with Google' ব্যবহার করুন।"
                } else {
                    "Incorrect email or password. If you originally signed up with Google, use 'Continue with Google'."
                }
            }
            throwable is FirebaseNetworkException -> {
                if (isBn) "ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।"
                else "Network error. Check your internet connection and try again."
            }
            else -> throwable.localizedMessage?.takeIf { it.isNotBlank() }
                ?: if (isBn) "লগইন প্রক্রিয়ায় সমস্যা হয়েছে। আবার চেষ্টা করুন।"
                else "Authentication failed. Please try again."
        }
    }
}
