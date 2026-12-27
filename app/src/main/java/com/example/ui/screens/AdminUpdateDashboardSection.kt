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
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CallifyAdminViewModel
import com.example.data.UiState
import com.example.ui.components.formatShortTime
import com.example.ui.theme.AdminGold
import com.example.ui.theme.CallRed
import com.example.util.AdminNotificationKind
import com.example.util.CallifyUpdateCrypto
import com.example.util.CallifyUpdateManager
import com.example.util.UpdateManifest
import com.example.util.UpdateType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminUpdateDashboardSection(
    adminViewModel: CallifyAdminViewModel,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val latestState by adminViewModel.latestUpdateManifestState.collectAsStateWithLifecycle()
    val historyState by adminViewModel.updateHistoryState.collectAsStateWithLifecycle()

    val latestMap = (latestState as? UiState.Success)?.data
    val history = (historyState as? UiState.Success)?.data.orEmpty()

    var versionName by remember { mutableStateOf("") }
    var versionCodeText by remember { mutableStateOf("") }
    var buildNumberText by remember { mutableStateOf("") }
    var minSupportedVersionText by remember { mutableStateOf("0") }
    var title by remember { mutableStateOf("") }
    var apkUrl by remember { mutableStateOf("") }
    var apkSha256 by remember { mutableStateOf("") }
    var apkSizeText by remember { mutableStateOf("") }
    var releaseDate by remember {
        mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
    }
    var releaseNotesText by remember { mutableStateOf("") }
    var bugFixesText by remember { mutableStateOf("") }
    var authorName by remember { mutableStateOf("Callify ZX Admin") }
    var updateType by remember { mutableStateOf(UpdateType.NORMAL) }
    var isMandatory by remember { mutableStateOf(false) }
    var isPublished by remember { mutableStateOf(true) }
    var alsoSendAnnouncement by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf("") }
    var hydratedOnce by remember { mutableStateOf(false) }
    var manifestJsonPreview by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(latestMap) {
        if (!hydratedOnce && latestMap != null) {
            hydratedOnce = true
            val lvCode = (latestMap["versionCode"] as? Number)?.toInt() ?: 0
            val lvMandatory = (latestMap["isMandatory"] as? Boolean) ?: false
            val rawNotes = (latestMap["releaseNotes"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val decoded = CallifyUpdateManager.decodeExtendedReleaseNotes(rawNotes, lvMandatory, lvCode)

            versionName = (latestMap["versionName"] as? String).orEmpty()
            versionCodeText = if (lvCode > 0) lvCode.toString() else ""
            buildNumberText = if (decoded.buildNumber > 0) decoded.buildNumber.toString() else versionCodeText
            minSupportedVersionText = decoded.minSupportedVersionCode.toString()
            title = (latestMap["title"] as? String).orEmpty()
            apkUrl = (latestMap["fullApkUrl"] as? String).orEmpty()
            apkSha256 = (latestMap["fullApkSha256"] as? String).orEmpty()
            apkSizeText = ((latestMap["fullApkSizeBytes"] as? Number)?.toLong()?.toString()).orEmpty()
            releaseDate = (latestMap["releaseDate"] as? String).orEmpty().ifBlank { releaseDate }
            releaseNotesText = decoded.whatsNew.joinToString("\n")
            bugFixesText = decoded.bugFixes.joinToString("\n")
            authorName = (latestMap["authorName"] as? String).orEmpty().ifBlank { "Callify ZX Admin" }
            updateType = decoded.updateType
            isMandatory = lvMandatory || decoded.updateType == UpdateType.CRITICAL
            isPublished = (latestMap["published"] as? Boolean) ?: true
        }
    }

    val currentPublished = (latestMap?.get("published") as? Boolean) ?: true
    val hasLatestDoc = latestMap != null

    if (manifestJsonPreview != null) {
        AlertDialog(
            onDismissRequest = { manifestJsonPreview = null },
            title = { Text("Release Manifest JSON", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Use this JSON for free HTTPS hosting (e.g. GitHub Releases / Cloudflare Pages) or manual verification:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = manifestJsonPreview.orEmpty(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        copyTextToClipboard(context, "Callify Update Manifest", manifestJsonPreview.orEmpty())
                        onNotify("Manifest JSON copied to clipboard.")
                        manifestJsonPreview = null
                    }
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy JSON")
                }
            },
            dismissButton = {
                TextButton(onClick = { manifestJsonPreview = null }) { Text("Close") }
            }
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_update_dashboard")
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Verified, contentDescription = null, tint = AdminGold)
                    Text(
                        "Zero-Budget Smart Update Manager (Firebase Spark Plan). Publish verified HTTPS APK metadata with SHA-256 checksum & duplicate protection. Writes are locked strictly to Super Admin.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (hasLatestDoc) {
            item {
                val lvName = (latestMap["versionName"] as? String).orEmpty()
                val lvCode = (latestMap["versionCode"] as? Number)?.toInt() ?: 0
                val lvMandatory = (latestMap["isMandatory"] as? Boolean) ?: false
                val rawNotes = (latestMap["releaseNotes"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                val decoded = CallifyUpdateManager.decodeExtendedReleaseNotes(rawNotes, lvMandatory, lvCode)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = AdminGold)
                            Column {
                                Text(
                                    "Active Manifest: v$lvName (Build ${decoded.buildNumber})",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "${if (currentPublished) "Published" else "Draft"} • ${decoded.updateType.label}${if (lvMandatory) " • Mandatory" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (currentPublished) Color(0xFF4CAF50) else AdminGold
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    adminViewModel.setUpdateManifestPublished(!currentPublished) { msg ->
                                        onNotify(msg)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_update_toggle_publish_btn")
                            ) {
                                Icon(Icons.Default.VisibilityOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (currentPublished) "Unpublish" else "Re-Publish")
                            }
                            OutlinedButton(
                                onClick = {
                                    val manifest = UpdateManifest(
                                        versionCode = lvCode,
                                        versionName = lvName,
                                        title = (latestMap["title"] as? String).orEmpty(),
                                        releaseDate = (latestMap["releaseDate"] as? String).orEmpty(),
                                        releaseNotes = decoded.whatsNew,
                                        fullApkUrl = (latestMap["fullApkUrl"] as? String).orEmpty(),
                                        fullApkSha256 = (latestMap["fullApkSha256"] as? String).orEmpty(),
                                        fullApkSizeBytes = (latestMap["fullApkSizeBytes"] as? Number)?.toLong() ?: 0L,
                                        isMandatory = lvMandatory,
                                        published = currentPublished,
                                        authorName = (latestMap["authorName"] as? String).orEmpty(),
                                        buildNumber = decoded.buildNumber,
                                        minSupportedVersionCode = decoded.minSupportedVersionCode,
                                        bugFixes = decoded.bugFixes,
                                        updateType = decoded.updateType
                                    )
                                    manifestJsonPreview = CallifyUpdateManager.buildManifestJsonString(manifest)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_update_export_json_btn")
                            ) {
                                Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export JSON")
                            }
                        }
                    }
                }
            }
        }

        item {
            Text("Publish New Update", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = versionName,
                    onValueChange = { versionName = it.take(32) },
                    label = { Text("Version Name") },
                    placeholder = { Text("1.5.3") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("admin_update_version_name")
                )
                OutlinedTextField(
                    value = versionCodeText,
                    onValueChange = { versionCodeText = it.filter(Char::isDigit).take(7) },
                    label = { Text("Version Code") },
                    placeholder = { Text("5") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("admin_update_version_code")
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = buildNumberText,
                    onValueChange = { buildNumberText = it.filter(Char::isDigit).take(7) },
                    label = { Text("Build Number") },
                    placeholder = { Text("5") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("admin_update_build_number")
                )
                OutlinedTextField(
                    value = minSupportedVersionText,
                    onValueChange = { minSupportedVersionText = it.filter(Char::isDigit).take(7) },
                    label = { Text("Min Supported Code") },
                    placeholder = { Text("0 = optional") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("admin_update_min_supported")
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Update Type", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UpdateType.entries.forEach { option ->
                        FilterChip(
                            selected = updateType == option,
                            onClick = {
                                updateType = option
                                if (option == UpdateType.CRITICAL) isMandatory = true
                            },
                            label = { Text(option.label) },
                            modifier = Modifier.testTag("admin_update_type_${option.wireValue}")
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(100) },
                label = { Text("Update Title") },
                placeholder = { Text("Callify ZX v1.5.3 — Performance & Security") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_update_title")
            )
        }

        item {
            OutlinedTextField(
                value = apkUrl,
                onValueChange = { apkUrl = it.take(500) },
                label = { Text("APK Download URL (HTTPS only)") },
                placeholder = { Text("https://github.com/<user>/<repo>/releases/download/v1.5.3/Callify_ZX_v1.5.3.apk") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag("admin_update_apk_url")
            )
        }

        item {
            OutlinedTextField(
                value = apkSha256,
                onValueChange = { apkSha256 = it.trim().take(64) },
                label = { Text("APK SHA-256 Checksum (64 hex chars)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_update_sha256")
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = apkSizeText,
                    onValueChange = { apkSizeText = it.filter(Char::isDigit).take(12) },
                    label = { Text("APK Size (bytes)") },
                    placeholder = { Text("81307725") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("admin_update_size")
                )
                OutlinedTextField(
                    value = releaseDate,
                    onValueChange = { releaseDate = it.take(40) },
                    label = { Text("Release Date") },
                    placeholder = { Text("2026-12-27") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("admin_update_release_date")
                )
            }
        }

        item {
            OutlinedTextField(
                value = authorName,
                onValueChange = { authorName = it.take(80) },
                label = { Text("Published By (Admin Name)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            OutlinedTextField(
                value = releaseNotesText,
                onValueChange = { releaseNotesText = it.take(1200) },
                label = { Text("What's New (one bullet per line)") },
                placeholder = { Text("New Smart Update Diagnostics\nUniversal Admin Notifications\nPerformance boost") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().testTag("admin_update_notes")
            )
        }

        item {
            OutlinedTextField(
                value = bugFixesText,
                onValueChange = { bugFixesText = it.take(1200) },
                label = { Text("Bug Fix Details (one bullet per line)") },
                placeholder = { Text("Fixed update manifest error message\nFixed duplicate notifications") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().testTag("admin_update_bug_fixes")
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mandatory / Critical Lock", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Requires update while online (never deletes user data)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isMandatory || updateType == UpdateType.CRITICAL,
                    onCheckedChange = { checked ->
                        isMandatory = checked
                        if (!checked && updateType == UpdateType.CRITICAL) {
                            updateType = UpdateType.IMPORTANT
                        }
                    },
                    modifier = Modifier.testTag("admin_update_mandatory_switch")
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Publish Immediately", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Off saves as draft without notifying users",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isPublished,
                    onCheckedChange = { isPublished = it },
                    modifier = Modifier.testTag("admin_update_published_switch")
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp), tint = AdminGold)
                        Text("Notify All Users on Publish", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Also creates 1 Spark-free Update Announcement doc",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = alsoSendAnnouncement && isPublished,
                    enabled = isPublished,
                    onCheckedChange = { alsoSendAnnouncement = it },
                    modifier = Modifier.testTag("admin_update_notify_users_switch")
                )
            }
        }

        if (formError.isNotBlank()) {
            item {
                Text(formError, color = CallRed, style = MaterialTheme.typography.bodySmall)
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        val vCode = versionCodeText.toIntOrNull() ?: 0
                        val bNum = buildNumberText.toIntOrNull() ?: vCode
                        val minVc = minSupportedVersionText.toIntOrNull() ?: 0
                        val sizeBytes = apkSizeText.toLongOrNull() ?: 0L
                        val preview = UpdateManifest(
                            versionCode = vCode,
                            versionName = versionName.trim(),
                            title = title.trim().ifBlank { "Callify ZX v${versionName.trim()}" },
                            releaseDate = releaseDate.trim(),
                            releaseNotes = releaseNotesText.lines().map { it.trim() }.filter { it.isNotEmpty() },
                            fullApkUrl = apkUrl.trim(),
                            fullApkSha256 = apkSha256.trim().lowercase(Locale.ROOT),
                            fullApkSizeBytes = sizeBytes,
                            isMandatory = isMandatory || updateType == UpdateType.CRITICAL,
                            published = isPublished,
                            authorName = authorName.trim(),
                            buildNumber = bNum,
                            minSupportedVersionCode = minVc,
                            bugFixes = bugFixesText.lines().map { it.trim() }.filter { it.isNotEmpty() },
                            updateType = updateType
                        )
                        manifestJsonPreview = CallifyUpdateManager.buildManifestJsonString(preview)
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("admin_update_preview_json_btn")
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("JSON")
                }

                Button(
                    enabled = !saving,
                    onClick = {
                        val vCode = versionCodeText.toIntOrNull() ?: 0
                        val bNum = buildNumberText.toIntOrNull() ?: vCode
                        val minVc = minSupportedVersionText.toIntOrNull() ?: 0
                        val sizeBytes = apkSizeText.toLongOrNull() ?: 0L
                        when {
                            versionName.isBlank() -> formError = "Version name is required."
                            vCode <= 0 -> formError = "Enter a valid positive version code."
                            minVc > vCode -> formError = "Min supported code cannot exceed version code ($vCode)."
                            !CallifyUpdateManager.isValidHttpsReleaseUrl(apkUrl) ->
                                formError = "Enter a real https:// APK download URL (no placeholder domains)."
                            !CallifyUpdateCrypto.isValidSha256(apkSha256) ->
                                formError = "SHA-256 must be exactly 64 hex characters."
                            sizeBytes <= 0L -> formError = "Enter the exact APK size in bytes."
                            else -> {
                                formError = ""
                                saving = true
                                val whatsNew = releaseNotesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                val bugFixes = bugFixesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                                val effectiveMandatory = isMandatory || updateType == UpdateType.CRITICAL
                                adminViewModel.publishUpdateManifest(
                                    versionName = versionName,
                                    versionCode = vCode,
                                    title = title,
                                    releaseDate = releaseDate,
                                    releaseNotes = whatsNew,
                                    fullApkUrl = apkUrl,
                                    fullApkSha256 = apkSha256,
                                    fullApkSizeBytes = sizeBytes,
                                    isMandatory = effectiveMandatory,
                                    published = isPublished,
                                    authorName = authorName,
                                    buildNumber = bNum,
                                    minSupportedVersionCode = minVc,
                                    bugFixes = bugFixes,
                                    updateType = updateType
                                ) { success, msg ->
                                    if (!success) {
                                        saving = false
                                        formError = msg
                                        onNotify(msg)
                                    } else if (alsoSendAnnouncement && isPublished) {
                                        val body = buildString {
                                            append("Callify ZX v${versionName.trim()} (Build $bNum) is now available.")
                                            if (whatsNew.isNotEmpty()) {
                                                append(" ${whatsNew.first()}")
                                            }
                                        }
                                        adminViewModel.publishAdminNotification(
                                            title = "Callify ZX v${versionName.trim()} Available",
                                            message = body,
                                            kind = AdminNotificationKind.UPDATE,
                                            targetUid = null,
                                            linkUrl = "",
                                            adminName = authorName,
                                            pinned = false
                                        ) { _, notifMsg, _ ->
                                            saving = false
                                            onNotify("$msg $notifMsg")
                                        }
                                    } else {
                                        saving = false
                                        onNotify(msg)
                                    }
                                }
                            }
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("admin_update_publish_btn")
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (saving) "Publishing..." else "Save & Publish", fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Free Hosting Note: Firebase Spark has no free APK file storage. Upload your signed APK to GitHub Releases or Cloudflare Pages and paste the direct HTTPS URL + SHA-256 above.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.History, contentDescription = null, tint = AdminGold, modifier = Modifier.size(18.dp))
                Text("Previous Version History (${history.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }

        if (history.isEmpty()) {
            item {
                Text(
                    "No releases have been published yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(history, key = { it.id }) { item ->
                val decodedHistory = remember(item.releaseNotes, item.isMandatory, item.versionCode) {
                    CallifyUpdateManager.decodeExtendedReleaseNotes(
                        rawNotes = item.releaseNotes,
                        isMandatory = item.isMandatory,
                        versionCodeFallback = item.versionCode
                    )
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
                            Text("v${item.versionName} (Build ${decodedHistory.buildNumber})", fontWeight = FontWeight.Bold)
                            Text(
                                text = formatShortTime(item.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${if (item.published) "Published" else "Draft"} • ${decodedHistory.updateType.label}${if (item.isMandatory) " • Mandatory" else ""} • ${item.authorName.ifBlank { "Admin" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AdminGold
                        )
                        val summaryBullets = (decodedHistory.whatsNew + decodedHistory.bugFixes).take(3)
                        if (summaryBullets.isNotEmpty()) {
                            Text(
                                text = summaryBullets.joinToString(" • "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
