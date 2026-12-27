package com.example.util

import android.content.Context
import com.example.data.Message
import com.google.firebase.Timestamp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

enum class OutgoingMessageQueueStatus(val wireValue: String) {
    PENDING("pending"),
    SENDING("sending"),
    FAILED("failed");

    companion object {
        fun fromWire(value: String?): OutgoingMessageQueueStatus = when (value) {
            "sending" -> SENDING
            "failed" -> FAILED
            else -> PENDING
        }
    }
}

data class PendingOutgoingMessage(
    val messageId: String,
    val chatId: String,
    val senderId: String,
    val senderName: String,
    val messageType: String = "text",
    val text: String,
    val mediaLabel: String = "",
    val replyToId: String = "",
    val replyPreview: String = "",
    val forwarded: Boolean = false,
    val memberUids: List<String> = emptyList(),
    val status: String = OutgoingMessageQueueStatus.PENDING.wireValue,
    val retryCount: Int = 0,
    val lastAttemptAtMs: Long = 0L,
    val lastError: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val clientOrderSeq: Long = 0L
)

/**
 * Durable, zero-cost device-local queue for outgoing messages.
 *
 * - Strictly keyed & deduplicated by client-generated [PendingOutgoingMessage.messageId]
 *   so Firestore `doc(messageId).set(...)` retries never create duplicate messages.
 * - Survives app restarts and offline sessions via SharedPreferences JSON.
 * - Applies exponential backoff and caps automatic retries while keeping failed items
 *   retryable by user tap.
 */
object OutgoingMessageQueueStore {
    private const val PREFS = "callify_outgoing_message_queue"
    private const val KEY_ITEMS = "pending_messages_json"
    private const val KEY_SEQ = "client_order_seq"
    const val MAX_AUTO_RETRIES = 10
    private const val MAX_QUEUE_SIZE = 250

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun nextOrderSeq(context: Context): Long {
        val p = prefs(context)
        val next = p.getLong(KEY_SEQ, 0L) + 1L
        p.edit().putLong(KEY_SEQ, next).apply()
        return next
    }

    @Synchronized
    fun getAll(context: Context): List<PendingOutgoingMessage> {
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        return parseJsonList(raw).sortedWith(
            compareBy<PendingOutgoingMessage> { it.createdAtMs }
                .thenBy { it.clientOrderSeq }
                .thenBy { it.messageId }
        )
    }

    @Synchronized
    fun getForChat(context: Context, chatId: String, senderId: String): List<PendingOutgoingMessage> {
        if (chatId.isBlank()) return emptyList()
        return getAll(context).filter {
            it.chatId == chatId && (senderId.isBlank() || it.senderId == senderId)
        }
    }

    @Synchronized
    fun enqueue(context: Context, item: PendingOutgoingMessage): PendingOutgoingMessage {
        if (item.messageId.isBlank() || item.chatId.isBlank() || item.senderId.isBlank()) return item
        val all = getAll(context)
        val existing = all.firstOrNull { it.messageId == item.messageId }
        val merged = if (existing != null) {
            item.copy(
                retryCount = maxOf(existing.retryCount, item.retryCount),
                createdAtMs = minOf(existing.createdAtMs, item.createdAtMs),
                clientOrderSeq = if (existing.clientOrderSeq > 0L) existing.clientOrderSeq else item.clientOrderSeq
            )
        } else {
            val seq = if (item.clientOrderSeq > 0L) item.clientOrderSeq else nextOrderSeq(context)
            item.copy(clientOrderSeq = seq)
        }
        val updated = (all.filterNot { it.messageId == item.messageId } + merged)
            .sortedWith(
                compareBy<PendingOutgoingMessage> { it.createdAtMs }
                    .thenBy { it.clientOrderSeq }
                    .thenBy { it.messageId }
            )
            .takeLast(MAX_QUEUE_SIZE)
        save(context, updated)
        return merged
    }

    @Synchronized
    fun markSending(context: Context, messageId: String, nowMs: Long = System.currentTimeMillis()) {
        val updated = getAll(context).map { item ->
            if (item.messageId == messageId) {
                item.copy(
                    status = OutgoingMessageQueueStatus.SENDING.wireValue,
                    retryCount = item.retryCount + 1,
                    lastAttemptAtMs = nowMs
                )
            } else item
        }
        save(context, updated)
    }

    @Synchronized
    fun markFailed(
        context: Context,
        messageId: String,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val updated = getAll(context).map { item ->
            if (item.messageId == messageId) {
                item.copy(
                    status = OutgoingMessageQueueStatus.FAILED.wireValue,
                    lastAttemptAtMs = nowMs,
                    lastError = errorMessage.take(240)
                )
            } else item
        }
        save(context, updated)
    }

    @Synchronized
    fun resetForManualRetry(context: Context, messageId: String) {
        val updated = getAll(context).map { item ->
            if (item.messageId == messageId) {
                item.copy(
                    status = OutgoingMessageQueueStatus.PENDING.wireValue,
                    retryCount = 0,
                    lastAttemptAtMs = 0L,
                    lastError = ""
                )
            } else item
        }
        save(context, updated)
    }

    @Synchronized
    fun remove(context: Context, messageId: String) {
        val current = getAll(context)
        val filtered = current.filterNot { it.messageId == messageId }
        if (filtered.size != current.size) {
            save(context, filtered)
        }
    }

    @Synchronized
    fun removeAcked(context: Context, serverMessageIds: Set<String>) {
        if (serverMessageIds.isEmpty()) return
        val current = getAll(context)
        val filtered = current.filterNot { it.messageId in serverMessageIds }
        if (filtered.size != current.size) {
            save(context, filtered)
        }
    }

    @Synchronized
    fun clearForUser(context: Context, uid: String) {
        if (uid.isBlank()) {
            prefs(context).edit().remove(KEY_ITEMS).apply()
            return
        }
        val filtered = getAll(context).filterNot { it.senderId == uid }
        save(context, filtered)
    }

    fun backoffDelayMs(retryCount: Int): Long = when {
        retryCount <= 0 -> 0L
        retryCount == 1 -> 3_000L
        retryCount == 2 -> 8_000L
        retryCount == 3 -> 20_000L
        retryCount == 4 -> 45_000L
        retryCount == 5 -> 90_000L
        else -> 180_000L
    }

    /**
     * Pure unit-testable predicate deciding whether a queued outgoing message should auto-retry.
     */
    fun isEligibleForRetry(
        item: PendingOutgoingMessage,
        isOnline: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isOnline) return false
        if (item.messageId.isBlank() || item.chatId.isBlank()) return false
        if (item.retryCount >= MAX_AUTO_RETRIES) return false
        val waitMs = backoffDelayMs(item.retryCount)
        if (item.lastAttemptAtMs > 0L && (nowMs - item.lastAttemptAtMs) < waitMs) return false
        return true
    }

    /**
     * Converts a local queued item to a UI-renderable [Message] placeholder while awaiting server ACK.
     */
    fun toLocalMessage(item: PendingOutgoingMessage): Message {
        val ts = Timestamp(Date(item.createdAtMs.coerceAtLeast(1L)))
        return Message(
            id = item.messageId,
            chatId = item.chatId,
            senderId = item.senderId,
            senderName = item.senderName,
            messageType = item.messageType,
            text = item.text,
            mediaLabel = item.mediaLabel,
            replyToId = item.replyToId,
            replyPreview = item.replyPreview,
            forwarded = item.forwarded,
            memberUids = item.memberUids,
            deliveredBy = emptyList(),
            readBy = listOf(item.senderId),
            createdAt = ts,
            updatedAt = ts,
            isPendingWrite = true
        )
    }

    /**
     * Merges Firestore messages with durable local queue items without duplicates.
     * Server-confirmed messages always take precedence over local queue entries with the same ID.
     */
    fun mergeWithServerMessages(
        serverMessages: List<Message>,
        queuedItems: List<PendingOutgoingMessage>
    ): List<Message> {
        val serverById = serverMessages.associateBy { it.id }
        val localOnly = queuedItems
            .filter { it.messageId.isNotBlank() && it.messageId !in serverById }
            .map { toLocalMessage(it) }
        return MessageStatusHelper.sortMessagesDeterministically(serverMessages + localOnly)
    }

    internal fun serializeList(items: List<PendingOutgoingMessage>): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("messageId", item.messageId)
                    put("chatId", item.chatId)
                    put("senderId", item.senderId)
                    put("senderName", item.senderName)
                    put("messageType", item.messageType)
                    put("text", item.text)
                    put("mediaLabel", item.mediaLabel)
                    put("replyToId", item.replyToId)
                    put("replyPreview", item.replyPreview)
                    put("forwarded", item.forwarded)
                    put("memberUids", JSONArray(item.memberUids))
                    put("status", item.status)
                    put("retryCount", item.retryCount)
                    put("lastAttemptAtMs", item.lastAttemptAtMs)
                    put("lastError", item.lastError)
                    put("createdAtMs", item.createdAtMs)
                    put("clientOrderSeq", item.clientOrderSeq)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseJsonList(raw: String): List<PendingOutgoingMessage> {
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val msgId = obj.optString("messageId")
                val chatId = obj.optString("chatId")
                val senderId = obj.optString("senderId")
                if (msgId.isBlank() || chatId.isBlank() || senderId.isBlank()) return@mapNotNull null
                val membersArr = obj.optJSONArray("memberUids")
                val members = if (membersArr != null) {
                    (0 until membersArr.length()).mapNotNull { membersArr.optString(it).takeIf { s -> s.isNotBlank() } }
                } else emptyList()
                PendingOutgoingMessage(
                    messageId = msgId,
                    chatId = chatId,
                    senderId = senderId,
                    senderName = obj.optString("senderName"),
                    messageType = obj.optString("messageType", "text"),
                    text = obj.optString("text"),
                    mediaLabel = obj.optString("mediaLabel"),
                    replyToId = obj.optString("replyToId"),
                    replyPreview = obj.optString("replyPreview"),
                    forwarded = obj.optBoolean("forwarded", false),
                    memberUids = members,
                    status = obj.optString("status", OutgoingMessageQueueStatus.PENDING.wireValue),
                    retryCount = obj.optInt("retryCount", 0),
                    lastAttemptAtMs = obj.optLong("lastAttemptAtMs", 0L),
                    lastError = obj.optString("lastError"),
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    clientOrderSeq = obj.optLong("clientOrderSeq", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, items: List<PendingOutgoingMessage>) {
        prefs(context).edit().putString(KEY_ITEMS, serializeList(items)).apply()
    }
}
