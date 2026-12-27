package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.OfficialAnnouncement
import com.example.data.OfficialAnnouncementPolicy
import com.example.ui.theme.AdminGold
import com.example.util.CallifyMediaHelper

/**
 * Permanent pinned Official Announcement card displayed inside every user's Chats list.
 * Backed by a single centralized Firestore collection (`official_announcements`):
 * never expires, zero duplicate copies per user, visible to newly registered users automatically.
 */
@Composable
fun PermanentOfficialAnnouncementCard(
    announcements: List<OfficialAnnouncement>,
    seenIds: Set<String>,
    isBn: Boolean,
    onOpenAnnouncement: (OfficialAnnouncement) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latest = announcements.firstOrNull() ?: return
    val unseenCount = remember(announcements, seenIds) {
        announcements.count { it.id !in seenIds }
    }
    val thumbBitmap = remember(latest.mediaDataUrl) {
        if (latest.mediaDataUrl.isNotBlank()) CallifyMediaHelper.decodeDataUrlBitmap(latest.mediaDataUrl)?.asImageBitmap()
        else null
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = AdminGold.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 1.dp,
            color = if (unseenCount > 0) AdminGold.copy(alpha = 0.85f) else AdminGold.copy(alpha = 0.38f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpenAnnouncement(latest) }
            .testTag("permanent_announcement_card")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(AdminGold.copy(alpha = 0.24f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Campaign,
                        contentDescription = "Official Announcement",
                        tint = AdminGold,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (latest.pinned) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = "Pinned",
                                tint = AdminGold,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = latest.adminName.ifBlank { if (isBn) "Callify অফিসিয়াল" else "Callify Official" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = "Verified Official",
                            tint = AdminGold,
                            modifier = Modifier.size(15.dp)
                        )
                        if (unseenCount > 0) {
                            Surface(shape = RoundedCornerShape(10.dp), color = AdminGold) {
                                Text(
                                    text = if (unseenCount > 1) "NEW ($unseenCount)" else "NEW",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF1B1400),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = latest.title.ifBlank { latest.content },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = latest.content,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onOpenAll,
                    modifier = Modifier.testTag("permanent_announcement_all_btn")
                ) {
                    Icon(Icons.Default.History, contentDescription = null, tint = AdminGold, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isBn) "সব (${announcements.size})" else "All (${announcements.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = AdminGold
                    )
                }
            }
            if (thumbBitmap != null) {
                Spacer(Modifier.height(8.dp))
                Image(
                    bitmap = thumbBitmap,
                    contentDescription = "Announcement preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
        }
    }
}

@Composable
fun PermanentAnnouncementsDialog(
    announcements: List<OfficialAnnouncement>,
    seenIds: Set<String>,
    isBn: Boolean,
    initialAnnouncementId: String? = null,
    onMarkSeen: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val ordered = remember(announcements, initialAnnouncementId) {
        if (initialAnnouncementId == null) announcements
        else announcements.sortedByDescending { it.id == initialAnnouncementId }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Verified, contentDescription = null, tint = AdminGold, modifier = Modifier.size(20.dp))
                Text(
                    text = if (isBn) "Callify অফিসিয়াল ঘোষণা" else "Official Announcements",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(ordered, key = { it.id }) { ann ->
                    val isUnread = ann.id !in seenIds
                    val bmp = remember(ann.mediaDataUrl) {
                        if (ann.mediaDataUrl.isNotBlank()) CallifyMediaHelper.decodeDataUrlBitmap(ann.mediaDataUrl)?.asImageBitmap()
                        else null
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isUnread) AdminGold.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, if (isUnread) AdminGold.copy(alpha = 0.7f) else AdminGold.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMarkSeen(ann.id) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = AdminGold, modifier = Modifier.size(15.dp))
                                Text(
                                    text = ann.adminName.ifBlank { "Callify Official" },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AdminGold
                                )
                                if (isUnread) {
                                    Text(
                                        text = "• NEW",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = formatShortTime(ann.createdAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (ann.title.isNotBlank()) {
                                Text(
                                    text = ann.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = ann.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "Announcement image",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                            val safeLink = ann.linkUrl.trim()
                            if (safeLink.isNotBlank() && OfficialAnnouncementPolicy.isSafeHttpsLink(safeLink)) {
                                OutlinedButton(
                                    onClick = {
                                        onMarkSeen(ann.id)
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeLink)))
                                        }.onFailure {
                                            Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isBn) "লিংক খুলুন" else "Open Link", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ordered.forEach { onMarkSeen(it.id) }
                onDismiss()
            }) {
                Text(if (isBn) "সব পড়া হয়েছে" else "Mark All Read")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isBn) "বন্ধ করুন" else "Close")
            }
        }
    )
}
