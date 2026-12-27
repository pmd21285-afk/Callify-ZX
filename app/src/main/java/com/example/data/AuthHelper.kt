package com.example.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type received.")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed", e)
            onAuthError(DualAuthPolicy.mapAuthError(e, isBn = false))
        }
    }
}

fun signInWithEmailPassword(
    emailRaw: String,
    password: String,
    isBn: Boolean,
    scope: CoroutineScope,
    onSuccess: (FirebaseUser) -> Unit,
    onError: (String) -> Unit
) {
    val emailErr = DualAuthPolicy.validateEmailForLogin(emailRaw, isBn)
    if (emailErr != null) {
        onError(emailErr)
        return
    }
    if (password.isEmpty()) {
        onError(if (isBn) "পাসওয়ার্ড লিখুন।" else "Please enter your password.")
        return
    }
    val email = DualAuthPolicy.normalizeEmail(emailRaw)
    scope.launch {
        try {
            val result = Firebase.auth.signInWithEmailAndPassword(email, password).await()
            val user = result.user
            if (user == null) {
                onError(if (isBn) "সাইন-ইন সম্পন্ন হয়নি।" else "Sign-in did not return an account.")
                return@launch
            }
            runCatching { user.reload().await() }
            if (user.isEmailVerified) {
                runCatching { user.getIdToken(true).await() }
            }
            onSuccess(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Email/Password sign-in failed", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn))
        }
    }
}

fun registerWithEmailPassword(
    emailRaw: String,
    password: String,
    confirmPassword: String,
    isBn: Boolean,
    scope: CoroutineScope,
    onRegistered: (user: FirebaseUser, verificationEmailSent: Boolean, notice: String?) -> Unit,
    onError: (String) -> Unit
) {
    val emailErr = DualAuthPolicy.validateGmailForRegistration(emailRaw, isBn)
    if (emailErr != null) {
        onError(emailErr)
        return
    }
    val pwResult = DualAuthPolicy.validatePassword(password, confirmPassword, isBn)
    if (!pwResult.isValid) {
        onError(pwResult.errorMessage ?: "Invalid password.")
        return
    }
    val email = DualAuthPolicy.normalizeEmail(emailRaw)
    scope.launch {
        try {
            val result = Firebase.auth.createUserWithEmailAndPassword(email, password).await()
            val user = result.user
            if (user == null) {
                onError(if (isBn) "অ্যাকাউন্ট তৈরি হয়নি।" else "Could not create account.")
                return@launch
            }
            val emailSentResult = runCatching { user.sendEmailVerification().await() }
            val notice = if (emailSentResult.isFailure) {
                DualAuthPolicy.mapAuthError(
                    emailSentResult.exceptionOrNull() ?: Exception("Verification email failed"),
                    isBn = isBn
                )
            } else null
            onRegistered(user, emailSentResult.isSuccess, notice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Email/Password registration failed", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn))
        }
    }
}

fun sendPasswordReset(
    emailRaw: String,
    isBn: Boolean,
    scope: CoroutineScope,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit
) {
    val emailErr = DualAuthPolicy.validateEmailForLogin(emailRaw, isBn)
    if (emailErr != null) {
        onError(emailErr)
        return
    }
    val email = DualAuthPolicy.normalizeEmail(emailRaw)
    scope.launch {
        try {
            Firebase.auth.sendPasswordResetEmail(email).await()
            onSuccess(
                if (isBn) {
                    "$email ঠিকানায় পাসওয়ার্ড রিসেট লিংক পাঠানো হয়েছে। ইনবক্স ও স্প্যাম ফোল্ডার চেক করুন।"
                } else {
                    "Password reset link sent to $email. Check your inbox and spam folder."
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Password reset failed", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn))
        }
    }
}

fun resendVerificationEmail(
    user: FirebaseUser,
    isBn: Boolean,
    scope: CoroutineScope,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit
) {
    scope.launch {
        try {
            user.sendEmailVerification().await()
            onSuccess(
                if (isBn) "ভেরিফিকেশন লিংক আবার পাঠানো হয়েছে।"
                else "Verification email sent again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Resend verification email failed", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn))
        }
    }
}

fun refreshEmailVerificationStatus(
    user: FirebaseUser,
    isBn: Boolean,
    scope: CoroutineScope,
    onVerified: () -> Unit,
    onStillUnverified: (String) -> Unit,
    onError: (String) -> Unit
) {
    scope.launch {
        try {
            user.reload().await()
            val refreshed = Firebase.auth.currentUser
            if (refreshed != null && refreshed.isEmailVerified) {
                // Force-refresh ID token so Firestore security rules immediately observe email_verified == true.
                runCatching { refreshed.getIdToken(true).await() }
                onVerified()
            } else {
                onStillUnverified(
                    if (isBn) "ইমেইল এখনো যাচাই হয়নি। ইনবক্স বা স্প্যাম ফোল্ডারের লিংকে ক্লিক করে আবার চেষ্টা করুন।"
                    else "Email is not verified yet. Click the link in your inbox or spam folder and try again."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Failed to reload verification status", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn))
        }
    }
}

/**
 * Safe Account Migration for existing Google Sign-In users:
 * 1. Verify current user is signed in with Google and does NOT already have Password linked.
 * 2. Capture exact UID and email before linking.
 * 3. Validate strong password + confirmation.
 * 4. Re-authenticate the exact same account with Google (CredentialManager).
 * 5. Build EmailAuthProvider credential using the verified account email.
 * 6. Link via FirebaseUser.linkWithCredential (NEVER creates a new UID, NEVER merges/deletes accounts).
 * 7. Confirm uidAfter == uidBefore and force-refresh ID token.
 */
fun linkPasswordToCurrentGoogleAccount(
    context: Context,
    credentialManager: CredentialManager,
    newPassword: String,
    confirmPassword: String,
    isBn: Boolean,
    scope: CoroutineScope,
    onSuccess: (uid: String, email: String) -> Unit,
    onCancelled: () -> Unit = {},
    onError: (String) -> Unit
) {
    val currentUser = Firebase.auth.currentUser
    if (currentUser == null) {
        onError(if (isBn) "কোনো লগইন করা অ্যাকাউন্ট পাওয়া যায়নি।" else "No signed-in account found.")
        return
    }
    val providers = DualAuthPolicy.fromFirebaseUser(currentUser)
    if (!providers.hasGoogle) {
        onError(
            if (isBn) "এই অপশনটি শুধুমাত্র Google Sign-In অ্যাকাউন্টের জন্য।"
            else "This option is for Google Sign-In accounts only."
        )
        return
    }
    if (providers.hasPassword) {
        onError(
            if (isBn) "এই অ্যাকাউন্টে আগে থেকেই Password লগইন যুক্ত আছে।"
            else "Password login is already linked to this account."
        )
        return
    }
    val accountEmail = DualAuthPolicy.normalizeEmail(providers.email)
    if (accountEmail.isBlank() || !DualAuthPolicy.isValidEmailFormat(accountEmail)) {
        onError(
            if (isBn) "এই Google অ্যাকাউন্টের সঠিক ইমেইল পাওয়া যায়নি।"
            else "Could not determine a valid email for this Google account."
        )
        return
    }
    val pwResult = DualAuthPolicy.validatePassword(newPassword, confirmPassword, isBn)
    if (!pwResult.isValid) {
        onError(pwResult.errorMessage ?: "Invalid password.")
        return
    }
    val activity = context.findActivity() ?: run {
        onError("Unable to launch Google re-authentication without an Activity context.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onError("Google Sign-In configuration missing: default_web_client_id not found.")
        return
    }

    val uidBefore = currentUser.uid
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(signInOption).build()

    scope.launch {
        try {
            // Step 4: Re-authenticate with Google via CredentialManager
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred !is CustomCredential || cred.type != TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                onError(if (isBn) "অপ্রত্যাশিত Google ক্রেডেনশিয়াল পাওয়া গেছে।" else "Unexpected Google credential received.")
                return@launch
            }
            val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
            if (!DualAuthPolicy.verifySameEmail(accountEmail, googleCred.id)) {
                onError(
                    if (isBn) {
                        "ভিন্ন Google অ্যাকাউন্ট নির্বাচন করা হয়েছে। নিরাপত্তার জন্য মূল অ্যাকাউন্ট ($accountEmail) নির্বাচন করুন।"
                    } else {
                        "Different Google account selected. Please re-authenticate with $accountEmail."
                    }
                )
                return@launch
            }
            currentUser.reauthenticate(GoogleAuthProvider.getCredential(googleCred.idToken, null)).await()

            // Steps 5 & 6: Link Email/Password credential to the EXACT SAME FirebaseUser UID
            val emailCredential = EmailAuthProvider.getCredential(accountEmail, newPassword)
            val linkResult = currentUser.linkWithCredential(emailCredential).await()
            val linkedUser = linkResult.user ?: currentUser
            val uidAfter = linkedUser.uid

            // Step 7: Strict UID Preservation check & ID token refresh
            if (!DualAuthPolicy.verifySameUid(uidBefore, uidAfter)) {
                Log.e("Auth", "UID mismatch detected during linkWithCredential! before=$uidBefore after=$uidAfter")
                onError(
                    if (isBn) "নিরাপত্তা ত্রুটি: UID পরিবর্তনের আশঙ্কা দেখা দিয়েছে। পুনরায় চেষ্টা করুন।"
                    else "Safety check failed: account UID did not match."
                )
                return@launch
            }
            runCatching { linkedUser.reload().await() }
            runCatching { linkedUser.getIdToken(true).await() }
            onSuccess(uidAfter, accountEmail)
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google re-auth cancelled: ${e.message}", e)
            onCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Failed to link Email/Password credential to Google account", e)
            onError(DualAuthPolicy.mapAuthError(e, isBn = isBn, isLinkingFlow = true))
        }
    }
}

fun sendPhoneOtp(
    context: Context,
    phoneNumber: String,
    scope: CoroutineScope,
    onCodeSent: (verificationId: String, token: PhoneAuthProvider.ForceResendingToken) -> Unit,
    onAutoVerified: () -> Unit,
    onError: (String) -> Unit
) {
    val activity = context.findActivity() ?: run {
        onError("Unable to verify phone number without an Activity context.")
        return
    }
    val cleaned = phoneNumber.trim().replace(" ", "")
    if (!cleaned.startsWith("+") || cleaned.length < 8) {
        onError("Enter phone number with country code (e.g. +8801XXXXXXXXX).")
        return
    }
    val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
        override fun onVerificationCompleted(credential: PhoneAuthCredential) {
            scope.launch {
                try {
                    Firebase.auth.signInWithCredential(credential).await()
                    onAutoVerified()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e.localizedMessage ?: "Phone sign-in failed.")
                }
            }
        }

        override fun onVerificationFailed(e: FirebaseException) {
            Log.e("Auth", "Phone verification failed", e)
            onError(e.localizedMessage ?: "Phone verification failed.")
        }

        override fun onCodeSent(
            verificationId: String,
            token: PhoneAuthProvider.ForceResendingToken
        ) {
            onCodeSent(verificationId, token)
        }
    }

    val options = PhoneAuthOptions.newBuilder(Firebase.auth)
        .setPhoneNumber(cleaned)
        .setTimeout(60L, TimeUnit.SECONDS)
        .setActivity(activity)
        .setCallbacks(callbacks)
        .build()

    PhoneAuthProvider.verifyPhoneNumber(options)
}

fun verifyPhoneOtp(
    verificationId: String,
    otpCode: String,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit
) {
    val code = otpCode.trim()
    if (code.length < 6) {
        onAuthError("Enter the 6-digit OTP code.")
        return
    }
    val credential = PhoneAuthProvider.getCredential(verificationId, code)
    scope.launch {
        try {
            Firebase.auth.signInWithCredential(credential).await()
            onAuthSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "OTP verification failed", e)
            onAuthError(e.localizedMessage ?: "Invalid OTP code. Please try again.")
        }
    }
}

fun signOutCallify(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
