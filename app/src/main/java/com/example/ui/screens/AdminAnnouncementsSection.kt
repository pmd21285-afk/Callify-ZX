package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CallifyAdminViewModel
import com.example.data.CallifyConstants
import com.example.data.OfficialAnnouncementPolicy
import com.example.data.UiState
import com.example.ui.components.formatShortTime
import com.example.ui.components.parseHexColor
import com.example.ui.theme.AdminGold
import com.example.ui.theme.CallRed
import com.example.util.CallifyMediaHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AdminAnnouncementsSection(
    adminViewModel: CallifyAdminViewModel,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val announcementsState by adminViewModel.officialAnnouncementsState.collectAsStateWithLifecycle()
    val announcements = (announcementsState as? UiState.Success)?.data.orEmpty()

    var editingId by remember { mutableStateOf<String?>(null) }
    var titleText by remember { mutableStateOf("") }
    var messageText by remember { mutableStateOf("") }
    var linkUrl by remember { mutableStateOf("") }
    var adminName by remember { mutableStateOf("Callify Official") }
    var selectedCategory by remember { mutableStateOf(CallifyConstants.OFFICIAL_UPDATE_CATEGORIES.first()) }
    var selectedBg by remember { mutableStateOf("#0F172A") }
    var previewDataUrl by remember { mutableStateOf("") }
    var published by remember { mutableStateOf(true) }
    var pinned by remember { mutableStateOf(true) }
    var processingMedia by remember { mutableStateOf(false) }
    var mediaError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val previewBitmap = remember(previewDataUrl) {
        if (previewDataUrl.isNotBlank()) CallifyMediaHelper.decodeDataUrlBitmap(previewDataUrl)?.asImageBitmap()
        else null
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            mediaError = ""
            processingMedia = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    CallifyMediaHelper.compressStoryPhotoWithDiagnostics(context, uri)
                }
                processingMedia = false
                if (result.isSuccess && result.dataUrl != null) {
                    previewDataUrl = result.dataUrl
                } else {
                    mediaError = result.errorReason ?: "Could not compress this image. Try a smaller photo."
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            mediaError = ""
            processingMedia = true
            scope.launch {
                val compressed = withContext(Dispatchers.IO) {
                    CallifyMediaHelper.compressStoryBitmapToDataUrl(bmp)
                }
                processingMedia = false
                if (compressed != null) previewDataUrl = compressed
                else mediaError = "Could not prepare camera photo."
            }
        }
    }

    fun clearForm() {
        editingId = null
        titleText = ""
        messageText = ""
        linkUrl = ""
        previewDataUrl = ""
        published = true
        pinned = true
        mediaError = ""
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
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
                        "Permanent Official Announcements stay pinned in every user's Chats list (never expire, zero duplicate copies per user, visible to new users automatically). Supports Text, Image & HTTPS Link.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = parseHexColor(selectedBg),
                border = BorderStroke(1.dp, AdminGold.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth().height(170.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = "Announcement image preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.58f),
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null, tint = AdminGold, modifier = Modifier.size(14.dp))
                            Text(
                                text = "${adminName.ifBlank { "Callify Official" }} • $selectedCategory",
                                color = AdminGold,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = titleText.ifBlank { "Permanent Official Announcement" },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                        if (messageText.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = messageText,
                                color = Color.White.copy(alpha = 0.9f),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (processingMedia) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    enabled = !processingMedia && !saving,
                    onClick = { mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.weight(1f).height(48.dp).testTag("official_media_gallery_btn")
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Image")
                }
                OutlinedButton(
                    enabled = !processingMedia && !saving,
                    onClick = { cameraLauncher.launch(null) },
                    modifier = Modifier.weight(1f).height(48.dp).testTag("official_media_camera_btn")
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Camera")
                }
                if (previewDataUrl.isNotBlank()) {
                    TextButton(onClick = { previewDataUrl = "" }, modifier = Modifier.height(48.dp)) {
                        Text("Clear")
                    }
                }
            }
            if (mediaError.isNotBlank()) {
                Text(mediaError, style = MaterialTheme.typography.labelSmall, color = CallRed)
            }
        }

        item {
            OutlinedTextField(
                value = titleText,
                onValueChange = { titleText = it.take(100) },
                label = { Text("Announcement Title") },
                placeholder = { Text("Callify ZX Official Update") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("official_announcement_title")
            )
        }

        item {
            OutlinedTextField(
                value = messageText,
                onValueChange = { messageText = it.take(1000) },
                label = { Text("Announcement Message") },
                placeholder = { Text("Write permanent update notes, news, or instructions...") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().testTag("official_announcement_input")
            )
        }

        item {
            OutlinedTextField(
                value = linkUrl,
                onValueChange = { linkUrl = it.take(500) },
                label = { Text("Optional Link (https:// only)") },
                placeholder = { Text("https://...") },
                leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("official_announcement_link")
            )
        }

        item {
            OutlinedTextField(
                value = adminName,
                onValueChange = { adminName = it.take(80) },
                label = { Text("Official Admin Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Text("Category", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CallifyConstants.OFFICIAL_UPDATE_CATEGORIES.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat) }
                    )
                }
            }
        }

        item {
            Text("Background Accent", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("#0F172A", "#064E3B", "#312E81", "#7C2D12", "#4C0519", "#1E293B").forEach { hex ->
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(parseHexColor(hex))
                            .clickable { selectedBg = hex }
                    )
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Published (visible to all users)", fontWeight = FontWeight.SemiBold)
                Switch(checked = published, onCheckedChange = { published = it })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pin at top of Chats list", fontWeight = FontWeight.SemiBold)
                Switch(checked = pinned, onCheckedChange = { pinned = it })
            }
        }

        item {
            val validationError = OfficialAnnouncementPolicy.validate(titleText, messageText, linkUrl, previewDataUrl)
            val canSubmit = !saving && !processingMedia && validationError == null
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (editingId != null) {
                    OutlinedButton(
                        onClick = { clearForm() },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Cancel Edit")
                    }
                }
                Button(
                    enabled = canSubmit,
                    onClick = {
                        saving = true
                        val currentEditId = editingId
                        if (currentEditId != null) {
                            adminViewModel.updateOfficialAnnouncement(
                                id = currentEditId,
                                title = titleText,
                                content = messageText,
                                linkUrl = linkUrl,
                                mediaDataUrl = previewDataUrl,
                                category = selectedCategory,
                                adminName = adminName,
                                bgHex = selectedBg,
                                published = published,
                                pinned = pinned
                            ) { ok, msg ->
                                saving = false
                                onNotify(msg)
                                if (ok) clearForm()
                            }
                        } else {
                            adminViewModel.publishOfficialAnnouncement(
                                title = titleText,
                                content = messageText,
                                linkUrl = linkUrl,
                                mediaDataUrl = previewDataUrl,
                                category = selectedCategory,
                                adminName = adminName,
                                bgHex = selectedBg,
                                published = published,
                                pinned = pinned
                            ) { ok, msg ->
                                saving = false
                                onNotify(msg)
                                if (ok) clearForm()
                            }
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f).height(48.dp).testTag("official_announcement_publish")
                ) {
                    Icon(Icons.Default.Campaign, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            saving -> "Saving..."
                            editingId != null -> "Save Changes"
                            else -> "Publish Permanent Update"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        item {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(
                "Published & Draft Announcements (${announcements.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        if (announcements.isEmpty()) {
            item {
                Text(
                    "No permanent announcements created yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(announcements, key = { it.id }) { ann ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = if (ann.published) BorderStroke(1.dp, AdminGold.copy(alpha = 0.45f)) else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null, tint = AdminGold, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = ann.title.ifBlank { "Official Update" },
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatShortTime(ann.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = ann.content,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${if (ann.published) "Published" else "Unpublished"} • ${ann.adminName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ann.published) Color(0xFF4CAF50) else AdminGold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    editingId = ann.id
                                    titleText = ann.title
                                    messageText = ann.content
                                    linkUrl = ann.linkUrl
                                    adminName = ann.adminName.ifBlank { "Callify Official" }
                                    selectedCategory = ann.category.ifBlank { CallifyConstants.OFFICIAL_UPDATE_CATEGORIES.first() }
                                    selectedBg = ann.bgHex.ifBlank { "#0F172A" }
                                    previewDataUrl = ann.mediaDataUrl
                                    published = ann.published
                                    pinned = ann.pinned
                                }
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit announcement")
                            }
                            IconButton(
                                onClick = {
                                    adminViewModel.setOfficialAnnouncementPublished(ann.id, !ann.published) { msg ->
                                        onNotify(msg)
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (ann.published) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (ann.published) "Unpublish announcement" else "Publish announcement"
                                )
                            }
                            IconButton(
                                onClick = {
                                    adminViewModel.deleteOfficialAnnouncement(ann.id) { msg ->
                                        onNotify(msg)
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete announcement", tint = CallRed)
                            }
                        }
                    }
                }
            }
        }
    }
}
