package com.example.ui.screens

import com.example.ui.components.CallifyZxHeaderTitle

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
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DualAuthPolicy
import com.example.data.refreshEmailVerificationStatus
import com.example.data.resendVerificationEmail
import com.example.ui.theme.CallRed
import com.example.ui.theme.CallifyEmerald
import com.example.ui.theme.CallifyOnEmerald
import com.example.ui.theme.DarkBackground
import com.example.ui.theme.DarkCardBorder
import com.example.ui.theme.DarkSurfaceVariant
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.delay

/**
 * Security gate shown to unverified Email/Password accounts.
 * Private chats, messages, calls history, and profile remain blocked until Firebase verifies the email.
 */
@Composable
fun EmailVerificationScreen(
    user: FirebaseUser,
    isBn: Boolean,
    onVerified: () -> Unit,
    onSignOut: () -> Unit
) {
    BackHandler { /* block bypass into unverified session */ }

    val scope = rememberCoroutineScope()
    var isChecking by remember { mutableStateOf(false) }
    var isResending by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var cooldownSeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(cooldownSeconds) {
        if (cooldownSeconds > 0) {
            delay(1000L)
            cooldownSeconds -= 1
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF062925), DarkBackground, Color(0xFF041217))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("email_verification_screen")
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
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                com.example.ui.components.CallifyZxHeroWordmark()
                Text(
                    text = if (isBn) "ইমেইল যাচাইকরণ" else "Email Verification",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF91B0B6),
                    textAlign = TextAlign.Center
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isBn) "আপনার Gmail যাচাই করুন" else "Verify Your Gmail",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isBn) {
                        "নিরাপত্তার জন্য আমরা আপনার নিচের ঠিকানায় একটি যাচাই লিংক পাঠিয়েছি। ইনবক্স ও স্প্যাম ফোল্ডার চেক করে লিংকে ক্লিক করুন।"
                    } else {
                        "For security, we sent a verification link to your Gmail below. Open your inbox or spam folder and tap the link to continue."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFB1C7CC),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = DarkSurfaceVariant,
                    border = BorderStroke(1.dp, DarkCardBorder)
                ) {
                    Text(
                        text = user.email.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        color = CallifyEmerald,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            AnimatedVisibility(visible = !statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isError) CallRed.copy(alpha = 0.18f) else CallifyEmerald.copy(alpha = 0.16f),
                    border = BorderStroke(
                        1.dp,
                        if (isError) CallRed.copy(alpha = 0.45f) else CallifyEmerald.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        color = if (isError) Color(0xFFFFB4AB) else CallifyEmerald,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Button(
                onClick = {
                    isChecking = true
                    statusMessage = null
                    isError = false
                    refreshEmailVerificationStatus(
                        user = user,
                        isBn = isBn,
                        scope = scope,
                        onVerified = {
                            isChecking = false
                            onVerified()
                        },
                        onStillUnverified = { msg ->
                            isChecking = false
                            isError = true
                            statusMessage = msg
                        },
                        onError = { msg ->
                            isChecking = false
                            isError = true
                            statusMessage = msg
                        }
                    )
                },
                enabled = !isChecking && !isResending,
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CallifyEmerald,
                    contentColor = CallifyOnEmerald
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("verify_email_refresh_button")
            ) {
                if (isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = CallifyOnEmerald,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isBn) "যাচাই করেছি — চালিয়ে যান" else "I've Verified — Continue",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            OutlinedButton(
                onClick = {
                    isResending = true
                    statusMessage = null
                    isError = false
                    resendVerificationEmail(
                        user = user,
                        isBn = isBn,
                        scope = scope,
                        onSuccess = { msg ->
                            isResending = false
                            isError = false
                            statusMessage = msg
                            cooldownSeconds = DualAuthPolicy.VERIFICATION_RESEND_COOLDOWN_SECONDS
                        },
                        onError = { msg ->
                            isResending = false
                            isError = true
                            statusMessage = msg
                        }
                    )
                },
                enabled = !isResending && !isChecking && cooldownSeconds == 0,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, DarkCardBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("resend_verification_email_button")
            ) {
                if (isResending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = CallifyEmerald,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (cooldownSeconds > 0) {
                            if (isBn) "আবার পাঠান (${cooldownSeconds}s)" else "Resend in ${cooldownSeconds}s"
                        } else {
                            if (isBn) "ভেরিফিকেশন ইমেইল আবার পাঠান" else "Resend Verification Email"
                        }
                    )
                }
            }

            TextButton(
                onClick = onSignOut,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("verify_email_sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    tint = Color(0xFF91B0B6),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isBn) "লগআউট / অন্য অ্যাকাউন্ট" else "Log Out / Switch Account",
                    color = Color(0xFF91B0B6)
                )
            }
        }
    }
}
