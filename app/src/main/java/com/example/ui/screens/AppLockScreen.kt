package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.CallRed
import com.example.ui.theme.CallifyEmerald
import com.example.ui.theme.CallifyOnEmerald
import com.example.ui.theme.DarkBackground
import com.example.ui.theme.DarkCardBorder
import com.example.ui.theme.DarkSurfaceVariant
import com.example.util.BiometricCapability

/**
 * Full-screen opaque App Lock gate displayed whenever Callify ZX is locked.
 * Rendered instead of private chats, messages, calls history, and profile content so no
 * sensitive data is exposed or reachable while locked.
 */
@Composable
fun AppLockScreen(
    isBn: Boolean,
    accountLabel: String,
    capability: BiometricCapability,
    isPromptActive: Boolean,
    errorMessage: String?,
    failedAttempts: Int,
    onUnlockWithBiometric: () -> Unit,
    onUnlockWithDeviceCredential: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onSignOut: () -> Unit
) {
    // Pressing Back must never bypass the lock screen.
    BackHandler { /* intentionally locked */ }

    var showSignOutConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF062925),
                        DarkBackground,
                        Color(0xFF041217)
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("app_lock_screen")
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                com.example.ui.components.CallifyZxHeroWordmark()
                Surface(
                    shape = CircleShape,
                    color = DarkSurfaceVariant,
                    border = BorderStroke(1.5.dp, CallifyEmerald.copy(alpha = 0.7f)),
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = if (isBn) "লক করা" else "Locked",
                            tint = CallifyEmerald,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isBn) "Callify ZX লক করা আছে" else "Callify ZX is Locked",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (capability.canAuthenticate) {
                        if (isBn) {
                            "চ্যাট, মেসেজ ও প্রোফাইল দেখতে ফিঙ্গারপ্রিন্ট, ফেস অথবা ডিভাইস PIN/প্যাটার্ন যাচাই করুন।"
                        } else {
                            "Verify with Fingerprint, Face, or Device PIN/Pattern to access your chats, messages, and profile."
                        }
                    } else {
                        if (isBn) {
                            "আপনার ফোনে কোনো ফিঙ্গারপ্রিন্ট, ফেস বা স্ক্রিন লক চালু নেই। Android Settings থেকে স্ক্রিন লক সেট করুন অথবা অ্যাকাউন্ট থেকে লগআউট করুন।"
                        } else {
                            "No biometric or device screen lock is configured. Set up a screen lock in Android Settings or sign out."
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFB1C7CC),
                    textAlign = TextAlign.Center
                )
                if (accountLabel.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = DarkSurfaceVariant,
                        border = BorderStroke(1.dp, DarkCardBorder)
                    ) {
                        Text(
                            text = accountLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = CallifyEmerald,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = !errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CallRed.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, CallRed.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_lock_error_banner")
                ) {
                    val attemptsNote = if (failedAttempts > 1) {
                        if (isBn) " ($failedAttempts বার ব্যর্থ)" else " ($failedAttempts failed attempts)"
                    } else ""
                    Text(
                        text = (errorMessage ?: "") + attemptsNote,
                        color = Color(0xFFFFB4AB),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (capability.canAuthenticate) {
                Button(
                    onClick = {
                        if (capability.hasAnyBiometric) {
                            onUnlockWithBiometric()
                        } else {
                            onUnlockWithDeviceCredential()
                        }
                    },
                    enabled = !isPromptActive,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CallifyEmerald,
                        contentColor = CallifyOnEmerald
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("app_lock_primary_unlock_button")
                ) {
                    Icon(
                        imageVector = if (capability.hasAnyBiometric) {
                            Icons.Default.Fingerprint
                        } else {
                            Icons.Default.Password
                        },
                        contentDescription = null,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            isPromptActive -> if (isBn) "যাচাই চলছে…" else "Verifying…"
                            capability.hasAnyBiometric -> if (isBn) "ফিঙ্গারপ্রিন্ট / ফেস দিয়ে আনলক করুন" else "Unlock with Biometrics"
                            else -> if (isBn) "PIN / প্যাটার্ন দিয়ে আনলক করুন" else "Unlock with Device PIN"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (capability.canUseFallbackCredential) {
                    OutlinedButton(
                        onClick = onUnlockWithDeviceCredential,
                        enabled = !isPromptActive,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, DarkCardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("app_lock_device_credential_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Password,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isBn) "PIN / প্যাটার্ন / পাসওয়ার্ড ব্যবহার করুন" else "Use PIN / Pattern / Password",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            } else {
                Button(
                    onClick = onOpenSecuritySettings,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CallifyEmerald,
                        contentColor = CallifyOnEmerald
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("app_lock_open_security_settings_button")
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isBn) "Android Security Settings খুলুন" else "Open Security Settings",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            TextButton(
                onClick = { showSignOutConfirm = true },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("app_lock_sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    tint = Color(0xFF91B0B6),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isBn) "লগআউট / অ্যাকাউন্ট পরিবর্তন" else "Log Out / Switch Account",
                    color = Color(0xFF91B0B6),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = {
                Text(if (isBn) "অ্যাকাউন্ট থেকে লগআউট করবেন?" else "Log out of Callify ZX?")
            },
            text = {
                Text(
                    if (isBn) {
                        "নিরাপত্তার জন্য আপনি লগআউট হবেন এবং অন্য অ্যাকাউন্টে Google দিয়ে সাইন-ইন করতে পারবেন। আপনার App Lock সেটিংস সংরক্ষিত থাকবে।"
                    } else {
                        "You will be signed out safely and can sign back in or switch Google accounts. Your App Lock setting will remain saved for this account."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CallRed)
                ) {
                    Text(if (isBn) "লগআউট" else "Log Out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) {
                    Text(if (isBn) "বাতিল" else "Cancel")
                }
            }
        )
    }
}
