package com.example.util

import com.example.data.Message

enum class MessageDeliveryState {
    SENDING,
    FAILED,
    SENT,
    DELIVERED,
    READ
}

/**
 * Pure, unit-testable helpers for strict message delivery state evaluation,
 * deterministic bulk ordering, and safe Firestore WriteBatch chunking.
 */
object MessageStatusHelper {
    const val SAFE_BATCH_CHUNK_SIZE = 100
    const val SAFE_BULK_MESSAGE_CHUNK_SIZE = 50

    /**
     * Resolves an outgoing message's delivery state strictly:
     * - Never reports [MessageDeliveryState.DELIVERED] without recipient server ACK (`deliveredBy`)
     *   or verified P2P media completion (`transferStatus == "delivered"`).
     * - Never reports [MessageDeliveryState.SENT] while local write is pending or queued/failed.
     */
    fun resolveDeliveryState(
        message: Message,
        currentUserId: String,
        readReceiptsEnabled: Boolean,
        queueStatus: String? = null
    ): MessageDeliveryState {
        if (queueStatus == OutgoingMessageQueueStatus.FAILED.wireValue) {
            return MessageDeliveryState.FAILED
        }
        if (message.isPendingWrite ||
            queueStatus == OutgoingMessageQueueStatus.PENDING.wireValue ||
            queueStatus == OutgoingMessageQueueStatus.SENDING.wireValue
        ) {
            return MessageDeliveryState.SENDING
        }

        val isP2pMedia = message.transferMode == "p2p_webrtc"
        if (isP2pMedia && message.transferStatus == "failed_offline") {
            return MessageDeliveryState.FAILED
        }

        if (readReceiptsEnabled && message.readBy.any { it != currentUserId }) {
            return MessageDeliveryState.READ
        }
        val hasRecipientDeliveredAck = message.deliveredBy.any { it != currentUserId }
        val isMediaDelivered = isP2pMedia && message.transferStatus == "delivered"
        if (hasRecipientDeliveredAck || isMediaDelivered) {
            return MessageDeliveryState.DELIVERED
        }
        if (isP2pMedia && message.transferStatus in setOf("offering", "transferring")) {
            return MessageDeliveryState.SENDING
        }
        return MessageDeliveryState.SENT
    }

    /**
     * Deterministic ordering for large bursts (100/200+ messages) sent in the same second:
     * compares seconds, nanoseconds, and finally unique document ID.
     */
    fun sortMessagesDeterministically(messages: List<Message>): List<Message> =
        messages.distinctBy { it.id.ifBlank { "${it.senderId}_${it.text}_${it.createdAt?.nanoseconds}" } }
            .sortedWith(
                compareBy<Message> { it.createdAt?.seconds ?: Long.MAX_VALUE }
                    .thenBy { it.createdAt?.nanoseconds ?: Int.MAX_VALUE }
                    .thenBy { it.id }
            )

    /**
     * Splits IDs into safe Firestore WriteBatch chunks (strictly under Firestore's 500-op hard limit).
     */
    fun <T> chunkForBatch(items: List<T>, maxChunkSize: Int = SAFE_BATCH_CHUNK_SIZE): List<List<T>> {
        val safeSize = maxChunkSize.coerceIn(1, 400)
        return items.chunked(safeSize)
    }

    /**
     * Determines whether an auto-scroll to bottom should happen when a new message arrives.
     */
    fun shouldAutoScrollToBottom(
        isInitialLoad: Boolean,
        lastMessageIsMine: Boolean,
        isUserNearBottom: Boolean,
        isSearching: Boolean
    ): Boolean {
        if (isSearching) return false
        return isInitialLoad || lastMessageIsMine || isUserNearBottom
    }
}
