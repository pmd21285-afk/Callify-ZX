package com.example

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import com.example.data.AccountProviders
import com.example.data.CallifyConstants
import com.example.data.DualAuthPolicy
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.CallifyTheme
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.content.Context
import androidx.test.core.app.ApplicationProvider

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyDualAuthTest {

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    @Before
    fun ensureFirebaseInitialized() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:912760689869:android:36acd7c3b1c165ce998584")
                    .setApiKey("AIzaSyDummyTestKeyForRobolectric000000")
                    .setProjectId("next-6ffe8")
                    .build()
            )
        }
    }

    @Test
    fun gmailValidation_enforcesGmailOnRegisterAndAllowsWorkspaceOnLogin() {
        assertNull(DualAuthPolicy.validateGmailForRegistration("  User.One@GMAIL.com ", isBn = false))
        assertNull(DualAuthPolicy.validateGmailForRegistration("alice@googlemail.com", isBn = false))
        assertNotNull(DualAuthPolicy.validateGmailForRegistration("", isBn = false))
        assertNotNull(DualAuthPolicy.validateGmailForRegistration("not-an-email", isBn = false))
        assertNotNull(DualAuthPolicy.validateGmailForRegistration("alice@yahoo.com", isBn = false))

        // Login/Reset accepts linked Workspace emails too
        assertNull(DualAuthPolicy.validateEmailForLogin("alice@company.com", isBn = false))
        assertNull(DualAuthPolicy.validateEmailForLogin("alice@gmail.com", isBn = false))
        assertNotNull(DualAuthPolicy.validateEmailForLogin("bad@", isBn = false))
    }

    @Test
    fun strongPasswordValidation_rejectsWeakAndMismatchedPasswords() {
        assertFalse(DualAuthPolicy.validatePassword("", "", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("Ab1!", "Ab1!", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("lowercase1!", "lowercase1!", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("UPPERCASE1!", "UPPERCASE1!", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("NoDigits!!", "NoDigits!!", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("NoSymbol123", "NoSymbol123", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword(" Strong1!", " Strong1!", false).isValid)
        assertFalse(DualAuthPolicy.validatePassword("StrongPass1!", "Different1!", false).isValid)

        val valid = DualAuthPolicy.validatePassword("StrongPass1!", "StrongPass1!", false)
        assertTrue(valid.isValid)
        assertTrue(valid.hasMinLength)
        assertTrue(valid.hasUppercase)
        assertTrue(valid.hasLowercase)
        assertTrue(valid.hasDigit)
        assertTrue(valid.hasSpecial)
        assertTrue(valid.matchesConfirmation)
        assertNull(valid.errorMessage)
    }

    @Test
    fun emailVerificationGate_blocksOnlyUnverifiedPasswordOnlyAccounts() {
        val googleOnly = AccountProviders(
            uid = "u_g", email = "u@gmail.com",
            hasGoogle = true, hasPassword = false, isEmailVerified = true, isAnonymous = false
        )
        assertTrue(googleOnly.isGoogleOnly)
        assertFalse(DualAuthPolicy.requiresEmailVerification(googleOnly))

        val dualLinked = googleOnly.copy(hasPassword = true)
        assertTrue(dualLinked.isDualLinked)
        assertFalse(DualAuthPolicy.requiresEmailVerification(dualLinked))

        val passwordUnverified = AccountProviders(
            uid = "u_p", email = "new@gmail.com",
            hasGoogle = false, hasPassword = true, isEmailVerified = false, isAnonymous = false
        )
        assertTrue(passwordUnverified.isPasswordOnly)
        assertTrue(DualAuthPolicy.requiresEmailVerification(passwordUnverified))

        val passwordVerified = passwordUnverified.copy(isEmailVerified = true)
        assertFalse(DualAuthPolicy.requiresEmailVerification(passwordVerified))
    }

    @Test
    fun safeMigrationChecks_enforceExactSameUidAndEmailAndAdminClaimPreservation() {
        assertTrue(DualAuthPolicy.verifySameUid("uid_abc123", "uid_abc123"))
        assertFalse(DualAuthPolicy.verifySameUid("uid_abc123", "uid_new999"))
        assertFalse(DualAuthPolicy.verifySameUid("", ""))

        assertTrue(DualAuthPolicy.verifySameEmail("PMD21285@gmail.com", "pmd21285@gmail.com"))
        assertFalse(DualAuthPolicy.verifySameEmail("alice@gmail.com", "bob@gmail.com"))

        // Super Admin claim remains valid after linking password as long as email_verified stays true
        assertTrue(
            CallifyConstants.isSuperAdminClaims(
                isAnonymous = false,
                phoneNumber = null,
                email = CallifyConstants.SUPER_ADMIN_EMAIL,
                isEmailVerified = true
            )
        )
        assertFalse(
            CallifyConstants.isSuperAdminClaims(
                isAnonymous = false,
                phoneNumber = null,
                email = CallifyConstants.SUPER_ADMIN_EMAIL,
                isEmailVerified = false
            )
        )
    }

    @Test
    fun errorMapping_handlesCollisionWeakPasswordRateLimitAndConsoleDisabled() {
        val collisionReg = DualAuthPolicy.mapAuthError(
            FirebaseAuthUserCollisionException("ERROR_EMAIL_ALREADY_IN_USE", "Exists"),
            isBn = false,
            isLinkingFlow = false
        )
        assertTrue(collisionReg.contains("Continue with Google"))

        val collisionLink = DualAuthPolicy.mapAuthError(
            FirebaseAuthUserCollisionException("ERROR_CREDENTIAL_ALREADY_IN_USE", "Exists"),
            isBn = false,
            isLinkingFlow = true
        )
        assertTrue(collisionLink.contains("no accounts were merged or deleted"))

        val weak = DualAuthPolicy.mapAuthError(
            FirebaseAuthWeakPasswordException("ERROR_WEAK_PASSWORD", "Weak", "short"),
            isBn = false
        )
        assertTrue(weak.contains("too weak"))

        val invalidCred = DualAuthPolicy.mapAuthError(
            FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "Wrong"),
            isBn = false
        )
        assertTrue(invalidCred.contains("Incorrect email or password"))

        val reauth = DualAuthPolicy.mapAuthError(
            FirebaseAuthRecentLoginRequiredException("ERROR_REQUIRES_RECENT_LOGIN", "Reauth"),
            isBn = false
        )
        assertTrue(reauth.contains("re-authenticate"))

        val rateLimit = DualAuthPolicy.mapAuthError(
            FirebaseTooManyRequestsException("Too many requests"),
            isBn = false
        )
        assertTrue(rateLimit.contains("Too many attempts"))

        val disabled = DualAuthPolicy.mapAuthError(
            FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "Disabled"),
            isBn = false
        )
        assertTrue(disabled.contains("Firebase Console"))
    }

    @Test
    fun authScreen_displaysLoginRegisterForgotPasswordAndGoogleSignIn() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CallifyTheme(
                        themeMode = "dark",
                        appTheme = "emerald",
                        fontSize = "normal",
                        language = "en"
                    ) {
                        AuthScreen(
                            language = "en",
                            onLanguageChange = {},
                            onAuthSuccess = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            // Login mode
            composeTestRule.onNodeWithTag("auth_email_input").assertIsDisplayed()
            composeTestRule.onNodeWithTag("auth_password_input").assertIsDisplayed()
            composeTestRule.onNodeWithTag("email_login_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("google_sign_in_button").assertIsDisplayed()
            composeTestRule.onNodeWithText("Continue with Google").assertIsDisplayed()
            composeTestRule.onNodeWithTag("auth_forgot_password_button").assertIsDisplayed()

            // Switch to Register mode
            composeTestRule.onNodeWithTag("auth_switch_to_register_button").performScrollTo().performClick()
            composeTestRule.mainClock.advanceTimeBy(600L)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("auth_confirm_password_input").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("email_register_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()

            // Back to Login -> Forgot Password mode
            composeTestRule.onNodeWithTag("auth_switch_to_login_button").performScrollTo().performClick()
            composeTestRule.mainClock.advanceTimeBy(600L)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("auth_forgot_password_button").performScrollTo().performClick()
            composeTestRule.mainClock.advanceTimeBy(600L)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("send_password_reset_button").performScrollTo().assertIsDisplayed()
        }
    }
}
