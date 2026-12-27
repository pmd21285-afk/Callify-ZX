package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.DualAuthPolicy
import com.example.data.attemptAutoSignIn
import com.example.data.onGoogleSignInClicked
import com.example.data.registerWithEmailPassword
import com.example.data.sendPasswordReset
import com.example.data.signInWithEmailPassword
import com.example.ui.components.CallifyZxHeroWordmark
import com.example.ui.theme.CallRed
import com.example.ui.theme.CallifyEmerald
import com.example.ui.theme.CallifyOnEmerald
import com.example.ui.theme.DarkBackground
import com.example.ui.theme.DarkCardBorder
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.DarkSurfaceVariant
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay

enum class AuthMode { LOGIN, REGISTER, FORGOT_PASSWORD }

@Composable
fun AuthScreen(
    language: String,
    onLanguageChange: (String) -> Unit,
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val isBn = language == "bn"

    var mode by remember { mutableStateOf(AuthMode.LOGIN) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    var resetCooldown by remember { mutableIntStateOf(0) }

    BackHandler(enabled = mode != AuthMode.LOGIN) {
        mode = AuthMode.LOGIN
        password = ""
        confirmPassword = ""
        errorText = null
        successText = null
    }

    LaunchedEffect(resetCooldown) {
        if (resetCooldown > 0) {
            delay(1000L)
            resetCooldown -= 1
        }
    }

    LaunchedEffect(Unit) {
        if (Firebase.auth.currentUser != null) {
            onAuthSuccess()
        } else {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = onAuthSuccess,
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CallifyEmerald,
        unfocusedBorderColor = DarkCardBorder,
        focusedLabelColor = CallifyEmerald,
        unfocusedLabelColor = Color(0xFF8AA6AD),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = CallifyEmerald,
        focusedLeadingIconColor = CallifyEmerald,
        unfocusedLeadingIconColor = Color(0xFF7D9DA3),
        focusedTrailingIconColor = Color(0xFFB1C7CC),
        unfocusedTrailingIconColor = Color(0xFF7D9DA3),
        focusedContainerColor = DarkBackground.copy(alpha = 0.7f),
        unfocusedContainerColor = DarkBackground.copy(alpha = 0.45f)
    )

    val triggerGoogleSignIn: () -> Unit = {
        errorText = null
        successText = null
        isLoading = true
        onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                isLoading = false
                password = ""
                confirmPassword = ""
                onAuthSuccess()
            },
            onAuthError = { msg ->
                isLoading = false
                errorText = msg
            },
            onAuthCancelled = {
                isLoading = false
            },
            scope = scope
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF052421), DarkBackground, Color(0xFF030F14))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("auth_screen")
    ) {
        // Subtle ambient emerald glow at top center (pure CSS-style radial wash, zero image/logo)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            CallifyEmerald.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top header: pure CALLIFY ZX typography wordmark + language toggle (no logo, no icon, no tagline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                com.example.ui.components.CallifyZxHeaderTitle(
                    textColor = Color.White,
                    modifier = Modifier.testTag("auth_brand_wordmark")
                )
                FilterChip(
                    selected = isBn,
                    onClick = { onLanguageChange(if (isBn) "en" else "bn") },
                    label = { Text(if (isBn) "English" else "বাংলা") },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Translate,
                            contentDescription = if (isBn) "ভাষা পরিবর্তন" else "Switch language",
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = DarkSurfaceVariant.copy(alpha = 0.85f),
                        labelColor = Color.White,
                        iconColor = CallifyEmerald,
                        selectedContainerColor = CallifyEmerald,
                        selectedLabelColor = CallifyOnEmerald,
                        selectedLeadingIconColor = CallifyOnEmerald
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isBn,
                        borderColor = DarkCardBorder
                    ),
                    modifier = Modifier.testTag("auth_language_toggle")
                )
            }

            Spacer(Modifier.height(4.dp))

            // Elevated surface card framing auth controls
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = DarkSurface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, DarkCardBorder),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Clean segmented Login / Register switcher when not in Forgot Password mode
                    if (mode != AuthMode.FORGOT_PASSWORD) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = DarkBackground.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, DarkCardBorder.copy(alpha = 0.8f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AuthModeTab(
                                    label = if (isBn) "লগইন" else "Login",
                                    selected = mode == AuthMode.LOGIN,
                                    enabled = !isLoading,
                                    onClick = {
                                        if (mode != AuthMode.LOGIN) {
                                            mode = AuthMode.LOGIN
                                            password = ""
                                            confirmPassword = ""
                                            errorText = null
                                            successText = null
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("auth_tab_login")
                                )
                                AuthModeTab(
                                    label = if (isBn) "রেজিস্টার" else "Register",
                                    selected = mode == AuthMode.REGISTER,
                                    enabled = !isLoading,
                                    onClick = {
                                        if (mode != AuthMode.REGISTER) {
                                            mode = AuthMode.REGISTER
                                            password = ""
                                            confirmPassword = ""
                                            errorText = null
                                            successText = null
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("auth_tab_register")
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = errorText != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CallRed.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, CallRed.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_error_banner")
                        ) {
                            Text(
                                text = errorText.orEmpty(),
                                color = Color(0xFFFFB4AB),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    AnimatedVisibility(visible = successText != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CallifyEmerald.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, CallifyEmerald.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_success_banner")
                        ) {
                            Text(
                                text = successText.orEmpty(),
                                color = CallifyEmerald,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    AnimatedContent(
                        targetState = mode,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "auth_mode_switch"
                    ) { activeMode ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (activeMode == AuthMode.FORGOT_PASSWORD) {
                                Text(
                                    text = if (isBn) "পাসওয়ার্ড রিসেট করুন" else "Reset your password",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFD6E5E8),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            OutlinedTextField(
                                value = email,
                                onValueChange = {
                                    email = it
                                    if (errorText != null) errorText = null
                                },
                                label = { Text(if (isBn) "Gmail ঠিকানা" else "Gmail Address") },
                                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                                singleLine = true,
                                enabled = !isLoading,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                colors = fieldColors,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_email_input")
                            )

                            if (activeMode == AuthMode.LOGIN || activeMode == AuthMode.REGISTER) {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = {
                                        password = it
                                        if (errorText != null) errorText = null
                                    },
                                    label = { Text(if (isBn) "পাসওয়ার্ড" else "Password") },
                                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (isBn) "পাসওয়ার্ড দেখুন/লুকান" else "Toggle password visibility"
                                            )
                                        }
                                    },
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    enabled = !isLoading,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    colors = fieldColors,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("auth_password_input")
                                )
                            }

                            if (activeMode == AuthMode.REGISTER) {
                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = {
                                        confirmPassword = it
                                        if (errorText != null) errorText = null
                                    },
                                    label = { Text(if (isBn) "কনফার্ম পাসওয়ার্ড" else "Confirm Password") },
                                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                    trailingIcon = {
                                        IconButton(onClick = { showConfirmPassword = !showConfirmPassword }) {
                                            Icon(
                                                imageVector = if (showConfirmPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = if (isBn) "কনফার্ম পাসওয়ার্ড দেখুন/লুকান" else "Toggle confirm password visibility"
                                            )
                                        }
                                    },
                                    visualTransformation = if (showConfirmPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    singleLine = true,
                                    enabled = !isLoading,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    colors = fieldColors,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("auth_confirm_password_input")
                                )

                                val check = remember(password, confirmPassword, isBn) {
                                    DualAuthPolicy.validatePassword(password, confirmPassword, isBn)
                                }
                                if (password.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = DarkBackground.copy(alpha = 0.65f),
                                        border = BorderStroke(1.dp, DarkCardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            PasswordRuleRow(check.hasMinLength, if (isBn) "কমপক্ষে ৮ অক্ষর" else "At least 8 characters")
                                            PasswordRuleRow(check.hasUppercase && check.hasLowercase, if (isBn) "বড় ও ছোট হাতের অক্ষর (A–Z, a–z)" else "Uppercase & lowercase letters")
                                            PasswordRuleRow(check.hasDigit && check.hasSpecial, if (isBn) "সংখ্যা ও বিশেষ চিহ্ন (0–9, !@#)" else "Number & special symbol")
                                        }
                                    }
                                }
                            }

                            if (activeMode == AuthMode.LOGIN) {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    TextButton(
                                        onClick = {
                                            mode = AuthMode.FORGOT_PASSWORD
                                            password = ""
                                            confirmPassword = ""
                                            errorText = null
                                            successText = null
                                        },
                                        enabled = !isLoading,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("auth_forgot_password_button")
                                    ) {
                                        Text(
                                            text = if (isBn) "পাসওয়ার্ড ভুলে গেছেন?" else "Forgot Password?",
                                            color = CallifyEmerald,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    errorText = null
                                    successText = null
                                    when (activeMode) {
                                        AuthMode.LOGIN -> {
                                            isLoading = true
                                            signInWithEmailPassword(
                                                emailRaw = email,
                                                password = password,
                                                isBn = isBn,
                                                scope = scope,
                                                onSuccess = {
                                                    isLoading = false
                                                    password = ""
                                                    onAuthSuccess()
                                                },
                                                onError = { msg ->
                                                    isLoading = false
                                                    errorText = msg
                                                }
                                            )
                                        }
                                        AuthMode.REGISTER -> {
                                            isLoading = true
                                            registerWithEmailPassword(
                                                emailRaw = email,
                                                password = password,
                                                confirmPassword = confirmPassword,
                                                isBn = isBn,
                                                scope = scope,
                                                onRegistered = { _, _, _ ->
                                                    isLoading = false
                                                    password = ""
                                                    confirmPassword = ""
                                                    onAuthSuccess()
                                                },
                                                onError = { msg ->
                                                    isLoading = false
                                                    errorText = msg
                                                }
                                            )
                                        }
                                        AuthMode.FORGOT_PASSWORD -> {
                                            isLoading = true
                                            sendPasswordReset(
                                                emailRaw = email,
                                                isBn = isBn,
                                                scope = scope,
                                                onSuccess = { msg ->
                                                    isLoading = false
                                                    successText = msg
                                                    resetCooldown = DualAuthPolicy.PASSWORD_RESET_COOLDOWN_SECONDS
                                                },
                                                onError = { msg ->
                                                    isLoading = false
                                                    errorText = msg
                                                }
                                            )
                                        }
                                    }
                                },
                                enabled = !isLoading && (activeMode != AuthMode.FORGOT_PASSWORD || resetCooldown == 0),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CallifyEmerald,
                                    contentColor = CallifyOnEmerald
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag(
                                        when (activeMode) {
                                            AuthMode.LOGIN -> "email_login_button"
                                            AuthMode.REGISTER -> "email_register_button"
                                            AuthMode.FORGOT_PASSWORD -> "send_password_reset_button"
                                        }
                                    )
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = CallifyOnEmerald,
                                        strokeWidth = 2.5.dp
                                    )
                                } else {
                                    Text(
                                        text = when (activeMode) {
                                            AuthMode.LOGIN -> if (isBn) "লগইন করুন" else "Login"
                                            AuthMode.REGISTER -> if (isBn) "অ্যাকাউন্ট তৈরি করুন" else "Register"
                                            AuthMode.FORGOT_PASSWORD -> if (resetCooldown > 0) {
                                                if (isBn) "আবার পাঠান (${resetCooldown}s)" else "Resend in ${resetCooldown}s"
                                            } else {
                                                if (isBn) "রিসেট লিংক পাঠান" else "Send Reset Link"
                                            }
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (activeMode != AuthMode.FORGOT_PASSWORD) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    HorizontalDivider(modifier = Modifier.weight(1f), color = DarkCardBorder)
                                    Text(
                                        text = if (isBn) "  অথবা  " else "  OR  ",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF7D9DA3)
                                    )
                                    HorizontalDivider(modifier = Modifier.weight(1f), color = DarkCardBorder)
                                }

                                OutlinedButton(
                                    onClick = triggerGoogleSignIn,
                                    enabled = !isLoading,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, DarkCardBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = DarkBackground.copy(alpha = 0.55f),
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("google_sign_in_button")
                                ) {
                                    Icon(
                                        Icons.Default.AccountCircle,
                                        contentDescription = null,
                                        tint = CallifyEmerald,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isBn) "Google দিয়ে চালিয়ে যান" else "Continue with Google",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                when (activeMode) {
                                    AuthMode.LOGIN -> TextButton(
                                        onClick = {
                                            mode = AuthMode.REGISTER
                                            password = ""
                                            confirmPassword = ""
                                            errorText = null
                                            successText = null
                                        },
                                        enabled = !isLoading,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("auth_switch_to_register_button")
                                    ) {
                                        Text(
                                            text = if (isBn) "নতুন ইউজার? Register করুন" else "New here? Create an account",
                                            color = CallifyEmerald,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                    AuthMode.REGISTER -> TextButton(
                                        onClick = {
                                            mode = AuthMode.LOGIN
                                            password = ""
                                            confirmPassword = ""
                                            errorText = null
                                            successText = null
                                        },
                                        enabled = !isLoading,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("auth_switch_to_login_button")
                                    ) {
                                        Text(
                                            text = if (isBn) "ইতিমধ্যেই অ্যাকাউন্ট আছে? Login করুন" else "Already have an account? Login",
                                            color = CallifyEmerald,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                    AuthMode.FORGOT_PASSWORD -> TextButton(
                                        onClick = {
                                            mode = AuthMode.LOGIN
                                            errorText = null
                                            successText = null
                                        },
                                        enabled = !isLoading,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("auth_back_to_login_button")
                                    ) {
                                        Text(
                                            text = if (isBn) "Login পেজে ফিরে যান" else "Back to Login",
                                            color = CallifyEmerald,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AuthModeTab(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) CallifyEmerald else Color.Transparent,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) CallifyOnEmerald else Color(0xFFB1C7CC)
            )
        }
    }
}

@Composable
internal fun PasswordRuleRow(met: Boolean, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = if (met) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (met) CallifyEmerald else Color(0xFF7D9DA3),
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (met) CallifyEmerald else Color(0xFF91B0B6)
        )
    }
}
