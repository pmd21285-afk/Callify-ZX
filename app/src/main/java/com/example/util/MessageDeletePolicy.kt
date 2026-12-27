package com.example.util

import com.example.data.Message

/**
 * Computed action availability for single- or multi-selected chat messages.
 * Strictly enforces sender ownership, time limits, and message type eligibility.
 */
data class MessageSelectionCapabilities(
    val selectedCount: Int,
    val canReply: Boolean,
    val canStar: Boolean,
    val allStarred: Boolean,
    val canForward: Boolean,
    val canCopy: Boolean,
    val canEdit: Boolean,
    val canPin: Boolean,
    val canDeleteForMe: Boolean,
    val canDeleteForEveryone: Boolean,
    val deleteForEveryoneBlockedReasonEn: String? = null,
    val deleteForEveryoneBlockedReasonBn: String? = null
)

object MessageDeletePolicy {
    /** Standard safe recall window: 48 hours from sending. */
    const val DELETE_FOR_EVERYONE_WINDOW_MS: Long = 48L * 60L * 60L * 1000L

    fun isWithinDeleteForEveryoneWindow(
        message: Message,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val createdMs = message.createdAt?.toDate()?.time ?: return true
        val elapsed = nowMs - createdMs
        // Guard against minor negative clock skew while rejecting expired messages.
        return elapsed <= DELETE_FOR_EVERYONE_WINDOW_MS
    }

    fun canDeleteForEveryone(
        message: Message,
        currentUserId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (currentUserId.isBlank()) return false
        if (message.senderId != currentUserId) return false
        if (message.deleted) return false
        if (message.isPendingWrite) return false
        if (message.messageType == "call_event") return false
        return isWithinDeleteForEveryoneWindow(message, nowMs)
    }

    fun evaluateSelection(
        selectedMessages: List<Message>,
        currentUserId: String,
        nowMs: Long = System.currentTimeMillis()
    ): MessageSelectionCapabilities {
        if (selectedMessages.isEmpty()) {
            return MessageSelectionCapabilities(
                selectedCount = 0,
                canReply = false,
                canStar = false,
                allStarred = false,
                canForward = false,
                canCopy = false,
                canEdit = false,
                canPin = false,
                canDeleteForMe = false,
                canDeleteForEveryone = false
            )
        }

        val single = selectedMessages.size == 1
        val first = selectedMessages.first()
        val anyDeleted = selectedMessages.any { it.deleted }
        val anyNotMine = selectedMessages.any { it.senderId != currentUserId }
        val anyPending = selectedMessages.any { it.isPendingWrite }
        val anyCallEvent = selectedMessages.any { it.messageType == "call_event" }
        val anyExpired = selectedMessages.any { !isWithinDeleteForEveryoneWindow(it, nowMs) }

        val canDeleteEveryone = !anyNotMine && !anyDeleted && !anyPending && !anyCallEvent && !anyExpired
        val (blockedEn, blockedBn) = when {
            canDeleteEveryone -> null to null
            anyNotMine -> "You can only delete your own messages for everyone." to
                "সবার জন্য মুছতে কেবল নিজের মেসেজ নির্বাচন করুন।"
            anyDeleted -> "Selected message is already deleted for everyone." to
                "নির্বাচিত মেসেজ ইতিমধ্যেই সবার জন্য মুছে ফেলা হয়েছে।"
            anyCallEvent -> "Call logs can only be deleted for you." to
                "কল লগ কেবল নিজের চ্যাট থেকে মুছতে পারবেন।"
            anyPending -> "Message is still sending. Wait or delete for me." to
                "মেসেজ এখনো পাঠানো হচ্ছে। অপেক্ষা করুন অথবা শুধু আমার জন্য মুছুন।"
            anyExpired -> "Delete for everyone is available within 48 hours of sending." to
                "পাঠানোর ৪৮ ঘণ্টার মধ্যে সবার জন্য মুছতে পারবেন।"
            else -> null to null
        }

        val allStarred = selectedMessages.all { currentUserId in it.starredBy }

        return MessageSelectionCapabilities(
            selectedCount = selectedMessages.size,
            canReply = single && !first.deleted,
            canStar = selectedMessages.none { it.deleted || it.isPendingWrite },
            allStarred = allStarred,
            canForward = !anyDeleted && !anyCallEvent && !anyPending,
            canCopy = !anyDeleted && selectedMessages.any { it.text.isNotBlank() },
            canEdit = single && first.senderId == currentUserId && !first.deleted && !first.isPendingWrite && first.messageType == "text",
            canPin = single && !first.deleted && !first.isPendingWrite,
            canDeleteForMe = true,
            canDeleteForEveryone = canDeleteEveryone,
            deleteForEveryoneBlockedReasonEn = blockedEn,
            deleteForEveryoneBlockedReasonBn = blockedBn
        )
    }

    /** Formats single or multiple selected messages cleanly for clipboard copy. */
    fun formatMessagesForCopy(messages: List<Message>): String {
        val sorted = messages.sortedWith(
            compareBy<Message> { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                .thenBy { it.id }
        )
        return if (sorted.size == 1) {
            sorted.first().text
        } else {
            sorted.filter { it.text.isNotBlank() }
                .joinToString("\n") { msg -> "${msg.senderName}: ${msg.text}" }
        }
    }
}
