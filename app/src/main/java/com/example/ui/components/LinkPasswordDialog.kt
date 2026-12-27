package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.AccountProviders
import com.example.data.DualAuthPolicy
import com.example.data.linkPasswordToCurrentGoogleAccount
import com.example.data.sendPasswordReset
import com.example.ui.screens.PasswordRuleRow
import com.example.ui.theme.CallRed
import com.example.ui.theme.CallifyEmerald
import com.example.ui.theme.CallifyOnEmerald
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay

/**
 * Dialog letting existing Google Sign-In users safely link an Email/Password credential
 * to the EXACT SAME Firebase UID (via Google re-authentication + linkWithCredential),
 * or letting already-linked/password users send a secure Firebase password reset email.
 */
@Composable
fun SignInMethodsDialog(
    isBn: Boolean,
    onDismiss: () -> Unit,
    onProvidersChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var providerSnapshot by remember {
        mutableStateOf(Firebase.auth.currentUser?.let { DualAuthPolicy.fromFirebaseUser(it) })
    }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showNewPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    var resetCooldown by remember { mutableIntStateOf(0) }

    LaunchedEffect(resetCooldown) {
        if (resetCooldown > 0) {
            delay(1000L)
            resetCooldown -= 1
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = {
            Text(
                text = if (isBn) "Sign-In পদ্ধতি ও Password" else "Sign-In Methods & Password",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            val snap: AccountProviders? = providerSnapshot
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (snap == null) {
                    Text(if (isBn) "কোনো লগইন করা অ্যাকাউন্ট পাওয়া যায়নি।" else "No active signed-in account.")
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = snap.email.ifBlank { snap.uid.take(16) },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "UID: ${snap.uid.take(18)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            ProviderBadgeRow(
                                label = "Google Sign-In",
                                linked = snap.hasGoogle,
                                isBn = isBn
                            )
                            ProviderBadgeRow(
                                label = if (isBn) "Gmail + Password লগইন" else "Gmail + Password Login",
                                linked = snap.hasPassword,
                                isBn = isBn
                            )
                        }
                    }

                    AnimatedVisibility(visible = !errorText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CallRed.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, CallRed.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorText.orEmpty(),
                                color = Color(0xFFFFB4AB),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = !successText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CallifyEmerald.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, CallifyEmerald.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = successText.orEmpty(),
                                color = CallifyEmerald,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (snap.isGoogleOnly) {
                        Text(
                            text = if (isBn) {
                                "নিরাপদভাবে Password যুক্ত করুন। প্রথমে Google পুনঃযাচাই করা হবে। আপনার UID, চ্যাট, মেসেজ, কন্টাক্ট, কল ও অ্যাডমিন অনুমতি সম্পূর্ণ অপরিবর্তিত থাকবে।"
                            } else {
                                "Safely add a Password to this Google account. You will re-authenticate with Google first. Your UID, chats, messages, contacts, calls, and permissions stay 100% unchanged."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = {
                                newPassword = it
                                if (errorText != null) errorText = null
                            },
                            label = { Text(if (isBn) "নতুন পাসওয়ার্ড" else "New Password") },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { showNewPassword = !showNewPassword }) {
                                    Icon(
                                        imageVector = if (showNewPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle password visibility"
                                    )
                                }
                            },
                            visualTransformation = if (showNewPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().testTag("link_new_password_input")
                        )

                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                if (errorText != null) errorText = null
                            },
                            label = { Text(if (isBn) "কনফার্ম পাসওয়ার্ড" else "Confirm Password") },
                            leadingIcon = { Icon(Icons.Default.Password, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { showConfirmPassword = !showConfirmPassword }) {
                                    Icon(
                                        imageVector = if (showConfirmPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle confirm password visibility"
                                    )
                                }
                            },
                            visualTransformation = if (showConfirmPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().testTag("link_confirm_password_input")
                        )

                        val check = remember(newPassword, confirmPassword, isBn) {
                            DualAuthPolicy.validatePassword(newPassword, confirmPassword, isBn)
                        }
                        if (newPassword.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                PasswordRuleRow(check.hasMinLength, if (isBn) "কমপক্ষে ৮ অক্ষর" else "At least 8 characters")
                                PasswordRuleRow(check.hasUppercase && check.hasLowercase, if (isBn) "বড় ও ছোট হাতের অক্ষর" else "Uppercase & lowercase letters")
                                PasswordRuleRow(check.hasDigit && check.hasSpecial, if (isBn) "সংখ্যা ও বিশেষ চিহ্ন" else "Number & special symbol")
                                PasswordRuleRow(check.matchesConfirmation && confirmPassword.isNotEmpty(), if (isBn) "পাসওয়ার্ড মিলেছে" else "Passwords match")
                            }
                        }

                        Button(
                            onClick = {
                                errorText = null
                                successText = null
                                isBusy = true
                                linkPasswordToCurrentGoogleAccount(
                                    context = context,
                                    credentialManager = credentialManager,
                                    newPassword = newPassword,
                                    confirmPassword = confirmPassword,
                                    isBn = isBn,
                                    scope = scope,
                                    onSuccess = { uid, email ->
                                        isBusy = false
                                        newPassword = ""
                                        confirmPassword = ""
                                        providerSnapshot = Firebase.auth.currentUser?.let {
                                            DualAuthPolicy.fromFirebaseUser(it)
                                        }
                                        successText = if (isBn) {
                                            "সফল! এখন $email দিয়ে Google ও Password উভয়ভাবেই লগইন করতে পারবেন। একই UID (${uid.take(12)}…) অক্ষত আছে।"
                                        } else {
                                            "Success! You can now sign in to $email using both Google and Password. Exact same UID (${uid.take(12)}…) preserved."
                                        }
                                        onProvidersChanged()
                                    },
                                    onCancelled = {
                                        isBusy = false
                                    },
                                    onError = { msg ->
                                        isBusy = false
                                        errorText = msg
                                    }
                                )
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CallifyEmerald,
                                contentColor = CallifyOnEmerald
                            ),
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("link_password_confirm_button")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = CallifyOnEmerald,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (isBn) "Google যাচাই ও Password যুক্ত করুন" else "Verify Google & Link Password",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (isBn) {
                                "আপনার অ্যাকাউন্টে Password লগইন সক্রিয় আছে। পাসওয়ার্ড পরিবর্তন বা রিসেট করতে নিচের বাটনে চাপ দিন।"
                            } else {
                                "Password login is active on this account. Use the button below to send a secure Firebase password reset link."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                errorText = null
                                successText = null
                                isBusy = true
                                sendPasswordReset(
                                    emailRaw = snap.email,
                                    isBn = isBn,
                                    scope = scope,
                                    onSuccess = { msg ->
                                        isBusy = false
                                        successText = msg
                                        resetCooldown = DualAuthPolicy.PASSWORD_RESET_COOLDOWN_SECONDS
                                    },
                                    onError = { msg ->
                                        isBusy = false
                                        errorText = msg
                                    }
                                )
                            },
                            enabled = !isBusy && resetCooldown == 0 && snap.email.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("settings_send_password_reset_button")
                        ) {
                            Text(
                                if (resetCooldown > 0) {
                                    if (isBn) "আবার পাঠান (${resetCooldown}s)" else "Resend in ${resetCooldown}s"
                                } else {
                                    if (isBn) "পাসওয়ার্ড রিসেট ইমেইল পাঠান" else "Send Password Reset Email"
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.testTag("sign_in_methods_close_button")
            ) {
                Text(if (isBn) "বন্ধ করুন" else "Close")
            }
        }
    )
}

@Composable
private fun ProviderBadgeRow(label: String, linked: Boolean, isBn: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = if (linked) Icons.Default.CheckCircle else Icons.Default.Lock,
            contentDescription = null,
            tint = if (linked) CallifyEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "$label — " + if (linked) {
                if (isBn) "যুক্ত আছে" else "Linked"
            } else {
                if (isBn) "যুক্ত নেই" else "Not linked"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (linked) CallifyEmerald else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
