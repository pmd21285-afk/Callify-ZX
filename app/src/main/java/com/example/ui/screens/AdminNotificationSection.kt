package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CallifyAdminViewModel
import com.example.data.OfficialAnnouncementPolicy
import com.example.data.UiState
import com.example.ui.components.formatShortTime
import com.example.ui.theme.AdminGold
import com.example.ui.theme.CallRed
import com.example.util.AdminNotificationCodec
import com.example.util.AdminNotificationKind

@Composable
fun AdminNotificationSection(
    adminViewModel: CallifyAdminViewModel,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val announcementsState by adminViewModel.officialAnnouncementsState.collectAsStateWithLifecycle()
    val announcements = (announcementsState as? UiState.Success)?.data.orEmpty()

    var selectedKind by remember { mutableStateOf(AdminNotificationKind.UPDATE) }
    var targetAllUsers by remember { mutableStateOf(true) }
    var targetUid by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var linkUrl by remember { mutableStateOf("") }
    var adminName by remember { mutableStateOf("Callify ZX Admin") }
    var pinInFeed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf("") }
    var fcmPayloadPreview by remember { mutableStateOf<String?>(null) }

    if (fcmPayloadPreview != null) {
        AlertDialog(
            onDismissRequest = { fcmPayloadPreview = null },
            title = { Text("FCM HTTP v1 Payload", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Paste into GitHub Actions (workflow_dispatch) with your FIREBASE_SERVICE_ACCOUNT_JSON secret to send app-killed pushes at $0 cost. No server key is stored in Callify ZX.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = fcmPayloadPreview.orEmpty(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Callify FCM Payload", fcmPayloadPreview.orEmpty()))
                        onNotify("FCM payload JSON copied.")
                        fcmPayloadPreview = null
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy")
                }
            },
            dismissButton = {
                TextButton(onClick = { fcmPayloadPreview = null }) { Text("Close") }
            }
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_notification_section")
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AdminGold.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, AdminGold.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = AdminGold)
                    Text(
                        "Zero-Budget Push Architecture (Spark Plan): Publishing writes 1 single Firestore doc (delivers live & while background listener is active). For true screen-off / app-killed FCM push, copy the generated HTTP v1 JSON and dispatch via free GitHub Actions Secrets — server credentials are NEVER embedded in the APK. Force-stopped apps or OEM battery killers may block delivery.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Notification Type", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AdminNotificationKind.entries.forEach { kind ->
                        FilterChip(
                            selected = selectedKind == kind,
                            onClick = { selectedKind = kind },
                            label = { Text(kind.label) },
                            modifier = Modifier.testTag("admin_notif_kind_${kind.name.lowercase()}")
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = targetAllUsers,
                    onClick = { targetAllUsers = true },
                    label = { Text("All Users") },
                    modifier = Modifier.testTag("admin_notif_target_all")
                )
                FilterChip(
                    selected = !targetAllUsers,
                    onClick = { targetAllUsers = false },
                    label = { Text("Specific User UID") },
                    modifier = Modifier.testTag("admin_notif_target_uid")
                )
            }
        }

        if (!targetAllUsers) {
            item {
                OutlinedTextField(
                    value = targetUid,
                    onValueChange = { targetUid = it.trim().take(128) },
                    label = { Text("Target Firebase UID") },
                    placeholder = { Text("Paste recipient user UID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("admin_notif_uid_input")
                )
            }
        }

        item {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(100) },
                label = { Text("Notification Title") },
                placeholder = { Text("New Update Available") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_notif_title_input")
            )
        }

        item {
            OutlinedTextField(
                value = message,
                onValueChange = { message = it.take(850) },
                label = { Text("Message Body") },
                placeholder = { Text("Callify ZX-এর নতুন ভার্সন এখন উপলব্ধ। নতুন ফিচার ও Bug Fix পেতে এখনই আপডেট করুন।") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().testTag("admin_notif_message_input")
            )
        }

        item {
            OutlinedTextField(
                value = linkUrl,
                onValueChange = { linkUrl = it.take(500) },
                label = { Text("Optional HTTPS Link") },
                placeholder = { Text("https://...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            OutlinedTextField(
                value = adminName,
                onValueChange = { adminName = it.take(80) },
                label = { Text("Sender Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pin in Updates Feed", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Keep visible in Official Announcements tab",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = pinInFeed,
                    onCheckedChange = { pinInFeed = it },
                    modifier = Modifier.testTag("admin_notif_pin_switch")
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        selectedKind = AdminNotificationKind.UPDATE
                        title = "Callify ZX Update Available"
                        message = "Callify ZX-এর নতুন ভার্সন এখন উপলব্ধ। নতুন ফিচার ও Bug Fix পেতে এখনই আপডেট করুন।"
                    },
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Fill Template")
                }
                OutlinedButton(
                    onClick = {
                        val effectiveTarget = if (targetAllUsers) null else targetUid.trim().takeIf { it.isNotBlank() }
                        fcmPayloadPreview = AdminNotificationCodec.buildFcmHttpV1PayloadJson(
                            topic = if (selectedKind == AdminNotificationKind.UPDATE) {
                                AdminNotificationCodec.TOPIC_UPDATES
                            } else {
                                AdminNotificationCodec.TOPIC_ALL_USERS
                            },
                            targetUid = effectiveTarget,
                            kind = selectedKind,
                            eventId = "admin_${System.currentTimeMillis()}",
                            title = title.ifBlank { "Callify ZX Notification" },
                            body = message.ifBlank { "Open Callify ZX to view details." }
                        )
                    },
                    modifier = Modifier.height(48.dp).testTag("admin_notif_fcm_json_btn")
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("FCM JSON")
                }
            }
        }

        if (formError.isNotBlank()) {
            item {
                Text(formError, color = CallRed, style = MaterialTheme.typography.bodySmall)
            }
        }

        item {
            Button(
                enabled = !sending,
                onClick = {
                    val effectiveTarget = if (targetAllUsers) null else targetUid.trim()
                    when {
                        !targetAllUsers && effectiveTarget.isNullOrBlank() ->
                            formError = "Enter a valid Firebase UID or select All Users."
                        title.isBlank() -> formError = "Notification title is required."
                        message.isBlank() -> formError = "Notification message is required."
                        !OfficialAnnouncementPolicy.isSafeHttpsLink(linkUrl) ->
                            formError = "Link URL must be a valid https:// address."
                        else -> {
                            formError = ""
                            sending = true
                            adminViewModel.publishAdminNotification(
                                title = title,
                                message = message,
                                kind = selectedKind,
                                targetUid = effectiveTarget,
                                linkUrl = linkUrl,
                                adminName = adminName,
                                pinned = pinInFeed
                            ) { ok, msg, docId ->
                                sending = false
                                if (ok) {
                                    onNotify(msg)
                                    fcmPayloadPreview = AdminNotificationCodec.buildFcmHttpV1PayloadJson(
                                        topic = if (selectedKind == AdminNotificationKind.UPDATE) {
                                            AdminNotificationCodec.TOPIC_UPDATES
                                        } else {
                                            AdminNotificationCodec.TOPIC_ALL_USERS
                                        },
                                        targetUid = effectiveTarget,
                                        kind = selectedKind,
                                        eventId = docId ?: "admin_${System.currentTimeMillis()}",
                                        title = title,
                                        body = message
                                    )
                                } else {
                                    formError = msg
                                    onNotify(msg)
                                }
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("admin_notif_send_btn")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (sending) "Publishing..." else "Publish Notification", fontWeight = FontWeight.Bold)
            }
        }

        item {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = AdminGold, modifier = Modifier.size(18.dp))
                Text("Recent Broadcasts (${announcements.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }

        if (announcements.isEmpty()) {
            item {
                Text(
                    "No notifications published yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(announcements.take(15), key = { it.id }) { ann ->
                val decoded = remember(ann.content, ann.category) {
                    AdminNotificationCodec.decodeContent(ann.content, ann.category)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(ann.title.ifBlank { decoded.kind.label }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(
                                text = formatShortTime(ann.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${decoded.kind.label} • ${if (decoded.isUniversal) "All Users" else "UID: ${decoded.targetUid?.take(12)}…"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AdminGold
                        )
                        Text(
                            text = decoded.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
