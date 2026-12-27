package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.CallifyConstants
import com.example.util.MessageSelectionCapabilities

/**
 * Contextual Action Toolbar shown when one or more chat messages are long-pressed / selected.
 * Displays: Count, Reply, Star/Unstar, Delete, Forward, and More Options.
 * All icons reserve full 48.dp touch targets via standard Material 3 IconButtons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageSelectionTopAppBar(
    capabilities: MessageSelectionCapabilities,
    isBn: Boolean,
    onClearSelection: () -> Unit,
    onReply: () -> Unit,
    onToggleStar: () -> Unit,
    onRequestDelete: () -> Unit,
    onForward: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onPin: () -> Unit,
    onSelectAll: () -> Unit,
    onReactEmoji: ((String) -> Unit)? = null
) {
    var showOverflow by remember { mutableStateOf(false) }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
            actionIconContentColor = MaterialTheme.colorScheme.onSurface
        ),
        navigationIcon = {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.testTag("msg_selection_clear_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (isBn) "সিলেকশন বাতিল" else "Clear selection"
                )
            }
        },
        title = {
            Text(
                text = "${capabilities.selectedCount}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("msg_selection_count")
            )
        },
        actions = {
            if (capabilities.canReply) {
                IconButton(
                    onClick = onReply,
                    modifier = Modifier.testTag("msg_selection_reply_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Reply,
                        contentDescription = if (isBn) "রিপ্লাই" else "Reply"
                    )
                }
            }
            if (capabilities.canStar) {
                IconButton(
                    onClick = onToggleStar,
                    modifier = Modifier.testTag("msg_selection_star_button")
                ) {
                    Icon(
                        imageVector = if (capabilities.allStarred) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = if (capabilities.allStarred) {
                            if (isBn) "আনস্টার" else "Unstar"
                        } else {
                            if (isBn) "স্টার" else "Star"
                        },
                        tint = if (capabilities.allStarred) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            IconButton(
                onClick = onRequestDelete,
                modifier = Modifier.testTag("msg_selection_delete_button")
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = if (isBn) "ডিলিট" else "Delete"
                )
            }
            if (capabilities.canForward) {
                IconButton(
                    onClick = onForward,
                    modifier = Modifier.testTag("msg_selection_forward_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Forward,
                        contentDescription = if (isBn) "ফরওয়ার্ড" else "Forward"
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { showOverflow = true },
                    modifier = Modifier.testTag("msg_selection_more_button")
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = if (isBn) "আরও অপশন" else "More options"
                    )
                }
                DropdownMenu(
                    expanded = showOverflow,
                    onDismissRequest = { showOverflow = false }
                ) {
                    if (capabilities.selectedCount == 1 && onReactEmoji != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CallifyConstants.REACTION_EMOJIS.take(5).forEach { emoji ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    onClick = {
                                        showOverflow = false
                                        onReactEmoji(emoji)
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(
                                        text = emoji,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                    if (capabilities.canCopy) {
                        DropdownMenuItem(
                            text = { Text(if (isBn) "কপি করুন" else "Copy") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = {
                                showOverflow = false
                                onCopy()
                            },
                            modifier = Modifier.testTag("msg_selection_copy_item")
                        )
                    }
                    if (capabilities.canEdit) {
                        DropdownMenuItem(
                            text = { Text(if (isBn) "এডিট করুন" else "Edit") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                showOverflow = false
                                onEdit()
                            },
                            modifier = Modifier.testTag("msg_selection_edit_item")
                        )
                    }
                    if (capabilities.canPin) {
                        DropdownMenuItem(
                            text = { Text(if (isBn) "পিন করুন" else "Pin") },
                            leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                            onClick = {
                                showOverflow = false
                                onPin()
                            },
                            modifier = Modifier.testTag("msg_selection_pin_item")
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (isBn) "সব সিলেক্ট করুন" else "Select all") },
                        leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
                        onClick = {
                            showOverflow = false
                            onSelectAll()
                        },
                        modifier = Modifier.testTag("msg_selection_select_all_item")
                    )
                }
            }
        }
    )
}

/**
 * Confirmation dialog matching Callify ZX & WhatsApp-style right-aligned action stack:
 *   - Delete for everyone (strictly shown only when sender & time-window rules pass)
 *   - Delete for me (always available — local per-user hide, zero shared doc changes)
 *   - Cancel
 */
@Composable
fun MessageDeleteConfirmationDialog(
    capabilities: MessageSelectionCapabilities,
    isBn: Boolean,
    onDeleteForEveryone: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDismiss: () -> Unit
) {
    val count = capabilities.selectedCount
    val titleText = when {
        isBn && count == 1 -> "মেসেজ মুছবেন?"
        isBn -> "${count}টি মেসেজ মুছবেন?"
        count == 1 -> "Delete message?"
        else -> "Delete $count messages?"
    }
    val blockedReason = if (isBn) {
        capabilities.deleteForEveryoneBlockedReasonBn
    } else {
        capabilities.deleteForEveryoneBlockedReasonEn
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                if (!capabilities.canDeleteForEveryone && !blockedReason.isNullOrBlank()) {
                    Text(
                        text = blockedReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    )
                }
                if (capabilities.canDeleteForEveryone) {
                    TextButton(
                        onClick = onDeleteForEveryone,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("confirm_delete_for_everyone_button")
                    ) {
                        Text(
                            text = if (isBn) "সবার জন্য মুছুন" else "Delete for everyone",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }
                TextButton(
                    onClick = onDeleteForMe,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("confirm_delete_for_me_button")
                ) {
                    Text(
                        text = if (isBn) "শুধু আমার জন্য মুছুন" else "Delete for me",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(2.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("confirm_delete_cancel_button")
                ) {
                    Text(
                        text = if (isBn) "বাতিল" else "Cancel",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}
