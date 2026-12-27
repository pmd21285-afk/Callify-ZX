package com.example.ui.components

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.util.CallifyUpdateCheckWorker
import com.example.util.CallifyUpdateManager
import com.example.util.UpdateErrorKind
import com.example.util.UpdateManifest
import com.example.util.UpdateNotificationPrefs
import com.example.util.UpdateState
import com.example.util.UpdateType
import java.io.File

private val YellowIconBackground = Color(0xFFFFC107)
private val DarkCardBackground = Color(0xFF14171A)
private val SecureBadgeBackground = Color(0xFF0F381E)
private val SecureBadgeBorder = Color(0xFF1E5B32)
private val SecureBadgeText = Color(0xFF4CAF50)

/**
 * Smart Update Banner Card matching the design in user screenshot:
 * Yellow rounded icon + "Callify" title + "Smart Update Center" subtitle + green "Secure" badge.
 */
@Composable
fun SmartUpdateCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .testTag("smart_update_card"),
        colors = CardDefaults.cardColors(containerColor = DarkCardBackground),
        shape = RoundedCornerShape(16.dp),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                // Yellow Callify icon box
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(YellowIconBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Callify",
                        tint = Color.Black,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column {
                    Text(
                        text = "CALLIFY ZX",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        color = Color.White
                    )
                    Text(
                        text = "Smart Update Center",
                        fontSize = 13.sp,
                        color = Color(0xFF9E9E9E)
                    )
                }
            }

            // Green "Secure" badge
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SecureBadgeBackground,
                border = androidx.compose.foundation.BorderStroke(1.dp, SecureBadgeBorder)
            ) {
                Text(
                    text = "Secure",
                    color = SecureBadgeText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * Full interactive Smart Update Center Dialog.
 * Supports verified Delta updates, Full APK fallback, mandatory SHA-256 and signing
 * certificate checks, and safe PackageInstaller execution.
 */
@Composable
fun SmartUpdateCenterDialog(
    updateManager: CallifyUpdateManager,
    onDismiss: () -> Unit,
    enforceMandatory: Boolean = false
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val state by updateManager.updateState.collectAsState()
    var updateNotifsEnabled by remember {
        mutableStateOf(UpdateNotificationPrefs.isUpdateNotificationsEnabled(context))
    }

    val isMandatoryActive = enforceMandatory && when (val s = state) {
        is UpdateState.Available -> s.manifest.isMandatory
        is UpdateState.Downloading -> s.manifest?.isMandatory == true
        is UpdateState.Paused -> s.manifest.isMandatory
        is UpdateState.ReadyToInstall -> s.isMandatory
        else -> false
    }

    Dialog(
        onDismissRequest = { if (!isMandatoryActive) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isMandatoryActive,
            dismissOnClickOutside = !isMandatoryActive
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .testTag("smart_update_dialog"),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Header matching screenshot
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(YellowIconBackground),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ChatBubbleOutline,
                                contentDescription = "Callify",
                                tint = Color.Black,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "CALLIFY ZX",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                text = "Smart Update Center",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SecureBadgeBackground,
                            border = androidx.compose.foundation.BorderStroke(1.dp, SecureBadgeBorder)
                        ) {
                            Text(
                                text = "Secure",
                                color = SecureBadgeText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        if (!isMandatoryActive) {
                            Spacer(modifier = Modifier.width(6.dp))
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "Close")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(16.dp))

                // Version Info Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Current Installed Version",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "v${updateManager.currentVersionName} (Build ${updateManager.currentVersionCode})",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Signature verified",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Dynamic State Content
                when (val currentState = state) {
                    is UpdateState.Idle -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Keep Callify updated for the latest features, zero-budget music playback, and security enhancements.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = { updateManager.checkForUpdates() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_update_check_btn"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Check for Updates")
                            }
                        }
                    }

                    is UpdateState.Checking -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Checking for latest Callify updates...",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is UpdateState.UpToDate -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1B3822)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF4CAF50),
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Callify is Up to Date!",
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "You are on the latest v${currentState.currentVersionName}.",
                                        fontSize = 12.sp,
                                        color = Color(0xFFB0BEC5)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { updateManager.checkForUpdates() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check Again")
                        }
                    }

                    is UpdateState.Available -> {
                        val m = currentState.manifest
                        val delta = currentState.deltaPatch
                        val canDelta = currentState.canUseDelta

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = m.title,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            val (typeBg, typeText) = when (m.updateType) {
                                UpdateType.CRITICAL -> Color(0xFF4A1A1A) to Color(0xFFFF8A80)
                                UpdateType.IMPORTANT -> Color(0xFF422B11) to Color(0xFFFFCA28)
                                UpdateType.NORMAL -> SecureBadgeBackground to SecureBadgeText
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = typeBg
                            ) {
                                Text(
                                    text = m.updateType.label.uppercase(),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = typeText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "New Version: v${m.versionName} (Build ${m.buildNumber}) • Released ${m.releaseDate}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (m.isMandatory || m.requiresMandatoryUpdate(updateManager.currentVersionCode)) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF4A1A1A),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE53935)),
                                modifier = Modifier.fillMaxWidth().testTag("smart_update_mandatory_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFF8A80), modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (m.minSupportedVersionCode > 0 && updateManager.currentVersionCode < m.minSupportedVersionCode) {
                                            "Your version is below minimum supported (Build ${m.minSupportedVersionCode}). Update required to continue safely."
                                        } else {
                                            "Critical mandatory update required to continue using Callify ZX. Your chats and data remain safe."
                                        },
                                        fontSize = 11.sp,
                                        color = Color(0xFFFFCDD2),
                                        lineHeight = 15.sp
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Release Notes Card
                        if (m.releaseNotes.isNotEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "What's New in this Update:",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    m.releaseNotes.forEach { note ->
                                        Row(modifier = Modifier.padding(vertical = 2.dp)) {
                                            Text("• ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                            Text(note, fontSize = 12.sp, lineHeight = 16.sp)
                                        }
                                    }
                                }
                            }
                        }

                        if (m.bugFixes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "Bug Fixes:",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    m.bugFixes.forEach { fix ->
                                        Row(modifier = Modifier.padding(vertical = 2.dp)) {
                                            Text("✓ ", color = SecureBadgeText, fontWeight = FontWeight.Bold)
                                            Text(fix, fontSize = 12.sp, lineHeight = 16.sp)
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "SHA-256: ${m.fullApkSha256.take(12)}…${m.fullApkSha256.takeLast(8)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (currentState.storageWarning != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF422B11), RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(currentState.storageWarning, fontSize = 11.sp, color = Color(0xFFFFE082))
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Dynamic size & Delta availability summary derived directly from manifest
                        val savingsPercent = if (delta != null) {
                            updateManager.computeSavingsPercent(m.fullApkSizeBytes, delta.patchSizeBytes)
                        } else 0

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (canDelta && delta != null) SecureBadgeBackground else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = if (canDelta && delta != null) {
                                        "Delta Update Available • ${updateManager.formatBytes(delta.patchSizeBytes)}"
                                    } else {
                                        "Delta: Not Available (Full APK)"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canDelta && delta != null) SecureBadgeText else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = "Full: ${updateManager.formatBytes(m.fullApkSizeBytes)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Smart Delta Option
                        if (canDelta && delta != null) {
                            Button(
                                onClick = { updateManager.startUpdate(m, preferDelta = true) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_update_delta_btn"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Update Now (Smart Delta)", fontWeight = FontWeight.Bold)
                                    val savingsLabel = if (savingsPercent > 0) " (Save $savingsPercent% data)" else ""
                                    Text(
                                        "Only ${updateManager.formatBytes(delta.patchSizeBytes)}$savingsLabel",
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedButton(
                                onClick = { updateManager.startUpdate(m, preferDelta = false) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_update_full_btn"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Full APK Update (${updateManager.formatBytes(m.fullApkSizeBytes)})")
                            }
                        } else {
                            // Full APK button only
                            Button(
                                onClick = { updateManager.startUpdate(m, preferDelta = false) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_update_full_btn"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Update Now • Full APK (${updateManager.formatBytes(m.fullApkSizeBytes)})")
                            }
                        }

                        if (!m.isMandatory) {
                            Spacer(modifier = Modifier.height(4.dp))
                            TextButton(
                                onClick = {
                                    UpdateNotificationPrefs.dismissOptionalVersion(context, m.versionCode)
                                    onDismiss()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_update_later_btn")
                            ) {
                                Text("Later")
                            }
                        }
                    }

                    is UpdateState.Downloading -> {
                        val speedLabel = updateManager.formatSpeed(currentState.speedBytesPerSec)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (currentState.isDelta) "Smart Delta Download" else "Full APK Download",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${(currentState.progress * 100).toInt()}%",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { currentState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${updateManager.formatBytes(currentState.downloadedBytes)} / ${updateManager.formatBytes(currentState.totalBytes)}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (speedLabel.isNotBlank()) {
                                    Text(
                                        text = speedLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = currentState.statusMessage,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { updateManager.pauseDownload() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("smart_update_pause_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pause")
                                }
                                OutlinedButton(
                                    onClick = { updateManager.cancelDownload() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("smart_update_cancel_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Cancel")
                                }
                            }
                        }
                    }

                    is UpdateState.Paused -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Download Paused",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = YellowIconBackground
                                )
                                Text(
                                    text = "${(currentState.progress * 100).toInt()}%",
                                    fontWeight = FontWeight.Bold,
                                    color = YellowIconBackground
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { currentState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = currentState.statusMessage,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        updateManager.resumeDownload(
                                            currentState.manifest,
                                            preferDelta = currentState.isDelta
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("smart_update_resume_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Resume")
                                }
                                OutlinedButton(
                                    onClick = { updateManager.cancelDownload() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("smart_update_cancel_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Cancel")
                                }
                            }
                        }
                    }

                    is UpdateState.Patching -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Reconstructing APK from Base",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${(currentState.progress * 100).toInt()}%",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { currentState.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = currentState.statusMessage,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is UpdateState.Verifying -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = currentState.step,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    is UpdateState.ReadyToInstall -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF103B22)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = Color(0xFF4CAF50),
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Update Ready to Install!",
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "• Version: ${currentState.versionLabel}\n• Size: ${currentState.apkSizeFormatted}\n• Type: ${if (currentState.isDeltaReconstructed) "Delta Reconstructed" else "Full APK"}\n• SHA-256 & Digital Signature: Verified 100% Authentic",
                                    fontSize = 12.sp,
                                    color = Color(0xFFC8E6C9),
                                    lineHeight = 18.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = {
                                if (activity != null) {
                                    updateManager.launchInstaller(activity, currentState.apkFile)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("smart_update_install_btn"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Install Update Now", fontWeight = FontWeight.Bold)
                        }
                    }

                    is UpdateState.Error -> {
                        val isNotPublished = currentState.errorKind == UpdateErrorKind.NOT_PUBLISHED
                        val cardContainer = if (isNotPublished) {
                            Color(0xFF1F2A22)
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                        val cardIconTint = if (isNotPublished) {
                            YellowIconBackground
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                        val cardTextColor = if (isNotPublished) {
                            Color(0xFFE2EFE5)
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        }
                        val lastCheckedMs = UpdateNotificationPrefs.getLastCheckedAtMs(context)
                        val checkedLabel = if (lastCheckedMs > 0L) {
                            java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
                                .format(java.util.Date(lastCheckedMs))
                        } else "Never"

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(if (isNotPublished) "smart_update_not_published_card" else "smart_update_error_card"),
                            colors = CardDefaults.cardColors(containerColor = cardContainer),
                            border = if (isNotPublished) {
                                androidx.compose.foundation.BorderStroke(1.dp, SecureBadgeBorder)
                            } else null,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (isNotPublished) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = cardIconTint,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = if (isNotPublished) {
                                            "No Newer Update Published Yet"
                                        } else {
                                            "Update Check Issue (${currentState.errorKind.name.replace('_', ' ')})"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cardTextColor
                                    )
                                }
                                Text(
                                    text = currentState.message,
                                    fontSize = 12.sp,
                                    color = cardTextColor.copy(alpha = 0.9f),
                                    lineHeight = 16.sp
                                )
                                Text(
                                    text = "Last checked: $checkedLabel" +
                                        if (currentState.diagnosticSource.isNotBlank()) " • Source: ${currentState.diagnosticSource}" else "",
                                    fontSize = 10.sp,
                                    color = cardTextColor.copy(alpha = 0.65f)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (currentState.canRetryFull && currentState.failedManifest != null) {
                            Button(
                                onClick = { updateManager.startUpdate(currentState.failedManifest, preferDelta = false) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Retry with Full APK (${updateManager.formatBytes(currentState.failedManifest.fullApkSizeBytes)})")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        OutlinedButton(
                            onClick = { updateManager.checkForUpdates() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("smart_update_retry_btn"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry Check")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))

                // User toggle for Update Notifications
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Update Notifications",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Alert once when a new Callify version is published",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = updateNotifsEnabled,
                        onCheckedChange = { enabled ->
                            updateNotifsEnabled = enabled
                            UpdateNotificationPrefs.setUpdateNotificationsEnabled(context, enabled)
                            if (enabled) {
                                CallifyUpdateCheckWorker.schedule(context)
                            } else {
                                CallifyUpdateCheckWorker.cancel(context)
                            }
                        },
                        modifier = Modifier.testTag("smart_update_notif_toggle")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))

                // Zero-Budget Hosting & Security Notice
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.outline
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Zero-Budget: Firebase Spark + HTTPS release hosting. Package, version, SHA-256 & signing certificate verified before install. Android Force Stop or strict OEM battery limits can delay background alerts until Callify ZX is reopened.",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline,
                        lineHeight = 14.sp
                    )
                }
            }
        }
    }
}
