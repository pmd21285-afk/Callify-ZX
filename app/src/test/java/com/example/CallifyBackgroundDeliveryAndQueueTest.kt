package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.CallRecord
import com.example.data.Message
import com.example.util.CallAlertSettings
import com.example.util.CallifyAppState
import com.example.util.IncomingCallDecision
import com.example.util.IncomingCallEvaluator
import com.example.util.LocalMediaStore
import com.example.util.MessageDeliveryState
import com.example.util.MessageStatusHelper
import com.example.util.OfflineMediaQueueStore
import com.example.util.OutgoingMessageQueueStatus
import com.example.util.OutgoingMessageQueueStore
import com.example.util.PendingOfflineMedia
import com.example.util.PendingOutgoingMessage
import com.google.firebase.Timestamp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyBackgroundDeliveryAndQueueTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        OutgoingMessageQueueStore.clearForUser(context, "")
        OfflineMediaQueueStore.clear(context)
        CallifyAppState.resetSession()
    }

    @After
    fun tearDown() {
        OutgoingMessageQueueStore.clearForUser(context, "")
        OfflineMediaQueueStore.clear(context)
        CallifyAppState.resetSession()
    }

    @Test
    fun outgoingQueue_isIdempotentAndDeduplicatesByMessageId() {
        val msg = PendingOutgoingMessage(
            messageId = "msg_001",
            chatId = "chat_1",
            senderId = "u1",
            senderName = "Alice",
            text = "Hello",
            memberUids = listOf("u1", "u2"),
            createdAtMs = 1_000L
        )
        OutgoingMessageQueueStore.enqueue(context, msg)
        OutgoingMessageQueueStore.enqueue(context, msg.copy(text = "Hello", retryCount = 2))

        val items = OutgoingMessageQueueStore.getAll(context)
        assertEquals(1, items.size)
        assertEquals("msg_001", items.first().messageId)
        assertEquals(2, items.first().retryCount)
    }

    @Test
    fun outgoingQueue_backoffAndManualRetryResetWork() {
        val base = PendingOutgoingMessage(
            messageId = "msg_backoff",
            chatId = "chat_1",
            senderId = "u1",
            senderName = "Alice",
            text = "Retry me",
            memberUids = listOf("u1", "u2"),
            retryCount = 2,
            lastAttemptAtMs = 10_000L
        )
        assertFalse(OutgoingMessageQueueStore.isEligibleForRetry(base, isOnline = false, nowMs = 50_000L))
        assertFalse(OutgoingMessageQueueStore.isEligibleForRetry(base, isOnline = true, nowMs = 15_000L))
        assertTrue(OutgoingMessageQueueStore.isEligibleForRetry(base, isOnline = true, nowMs = 18_500L))

        val capped = base.copy(retryCount = OutgoingMessageQueueStore.MAX_AUTO_RETRIES)
        assertFalse(OutgoingMessageQueueStore.isEligibleForRetry(capped, isOnline = true, nowMs = 999_999L))

        OutgoingMessageQueueStore.enqueue(context, capped)
        OutgoingMessageQueueStore.markFailed(context, "msg_backoff", "offline")
        assertEquals(OutgoingMessageQueueStatus.FAILED.wireValue, OutgoingMessageQueueStore.getAll(context).first().status)

        OutgoingMessageQueueStore.resetForManualRetry(context, "msg_backoff")
        val reset = OutgoingMessageQueueStore.getAll(context).first()
        assertEquals(0, reset.retryCount)
        assertEquals(OutgoingMessageQueueStatus.PENDING.wireValue, reset.status)
    }

    @Test
    fun mergeWithServerMessages_removesDuplicateAndSortsDeterministically() {
        val t1 = Timestamp(Date(1_000L))
        val server = listOf(
            Message(id = "m1", chatId = "c", senderId = "u1", text = "First", createdAt = t1, isPendingWrite = false),
            Message(id = "m2", chatId = "c", senderId = "u1", text = "Second", createdAt = t1, isPendingWrite = false)
        )
        val queued = listOf(
            PendingOutgoingMessage(messageId = "m2", chatId = "c", senderId = "u1", senderName = "A", text = "Second local", createdAtMs = 1_000L),
            PendingOutgoingMessage(messageId = "m3", chatId = "c", senderId = "u1", senderName = "A", text = "Third pending", createdAtMs = 2_000L)
        )
        val merged = OutgoingMessageQueueStore.mergeWithServerMessages(server, queued)
        assertEquals(listOf("m1", "m2", "m3"), merged.map { it.id })
        assertEquals("Second", merged[1].text)
        assertFalse(merged[1].isPendingWrite)
        assertTrue(merged[2].isPendingWrite)
    }

    @Test
    fun resolveDeliveryState_strictlyRequiresRecipientAckForDelivered() {
        val me = "u1"
        val peer = "u2"

        val pendingLocal = Message(id = "m1", senderId = me, isPendingWrite = true)
        assertEquals(MessageDeliveryState.SENDING, MessageStatusHelper.resolveDeliveryState(pendingLocal, me, true))

        val failedLocal = Message(id = "m1b", senderId = me, isPendingWrite = false)
        assertEquals(
            MessageDeliveryState.FAILED,
            MessageStatusHelper.resolveDeliveryState(failedLocal, me, true, OutgoingMessageQueueStatus.FAILED.wireValue)
        )

        val serverOnly = Message(id = "m2", senderId = me, isPendingWrite = false, deliveredBy = emptyList(), readBy = listOf(me))
        assertEquals(MessageDeliveryState.SENT, MessageStatusHelper.resolveDeliveryState(serverOnly, me, true))

        val deliveredAck = serverOnly.copy(deliveredBy = listOf(peer))
        assertEquals(MessageDeliveryState.DELIVERED, MessageStatusHelper.resolveDeliveryState(deliveredAck, me, true))

        val readAck = deliveredAck.copy(readBy = listOf(me, peer))
        assertEquals(MessageDeliveryState.READ, MessageStatusHelper.resolveDeliveryState(readAck, me, true))
        assertEquals(MessageDeliveryState.DELIVERED, MessageStatusHelper.resolveDeliveryState(readAck, me, false))

        // P2P media must not report SENT/DELIVERED prematurely
        val mediaOffering = Message(id = "m3", senderId = me, transferMode = "p2p_webrtc", transferStatus = "offering")
        assertEquals(MessageDeliveryState.SENDING, MessageStatusHelper.resolveDeliveryState(mediaOffering, me, true))

        val mediaFailed = Message(id = "m4", senderId = me, transferMode = "p2p_webrtc", transferStatus = "failed_offline")
        assertEquals(MessageDeliveryState.FAILED, MessageStatusHelper.resolveDeliveryState(mediaFailed, me, true))

        val mediaDelivered = Message(id = "m5", senderId = me, transferMode = "p2p_webrtc", transferStatus = "delivered")
        assertEquals(MessageDeliveryState.DELIVERED, MessageStatusHelper.resolveDeliveryState(mediaDelivered, me, true))
    }

    @Test
    fun bulk200Messages_chunkingAndDeterministicOrderingPreserveEveryMessage() {
        val tsSame = Timestamp(1_700_000_000L, 123_000)
        val bulk = (1..200).reversed().map { idx ->
            Message(
                id = "msg_${idx.toString().padStart(3, '0')}",
                chatId = "c_bulk",
                senderId = "u1",
                text = "Bulk #$idx",
                createdAt = tsSame
            )
        }
        val sorted = MessageStatusHelper.sortMessagesDeterministically(bulk)
        assertEquals(200, sorted.size)
        assertEquals("msg_001", sorted.first().id)
        assertEquals("msg_200", sorted.last().id)

        val writeChunks = MessageStatusHelper.chunkForBatch(sorted, MessageStatusHelper.SAFE_BULK_MESSAGE_CHUNK_SIZE)
        assertEquals(4, writeChunks.size)
        assertTrue(writeChunks.all { it.size <= 50 })

        val ackChunks = MessageStatusHelper.chunkForBatch(sorted, MessageStatusHelper.SAFE_BATCH_CHUNK_SIZE)
        assertEquals(2, ackChunks.size)
        assertTrue(ackChunks.all { it.size <= 100 })
    }

    @Test
    fun localMediaStore_detectsIncompleteTruncatedFiles() {
        val chatId = "chat_media"
        val msgId = "msg_media_1"
        val relPath = LocalMediaStore.buildRelativeStoragePath(chatId, msgId, "photo.jpg")
        val target = LocalMediaStore.targetFileForRelativePath(context, relPath)
        target.writeBytes(ByteArray(120) { 1 })

        val message = Message(
            id = msgId,
            chatId = chatId,
            storagePath = relPath,
            mediaSizeBytes = 500L
        )
        assertNull(LocalMediaStore.resolveLocalFile(context, message))
        assertTrue(LocalMediaStore.isMediaIncomplete(context, message))

        target.writeBytes(ByteArray(500) { 2 })
        assertNotNull(LocalMediaStore.resolveLocalFile(context, message))
        assertFalse(LocalMediaStore.isMediaIncomplete(context, message))
        target.delete()
    }

    @Test
    fun offlineMediaQueue_respectsPeerOnlineAndBackoff() {
        val tmp = File(context.cacheDir, "queue_test_media.bin").apply { writeBytes(ByteArray(64) { 7 }) }
        val item = PendingOfflineMedia(
            messageId = "m_media_q",
            chatId = "c1",
            transferId = "t1",
            localFilePath = tmp.absolutePath,
            relativeStoragePath = "p2p/c1/m_media_q.bin",
            mediaType = "image",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 64L,
            sha256Hex = "a".repeat(64),
            durationSec = 0L,
            recipientUids = listOf("u2"),
            retryCount = 1,
            lastAttemptAtMs = 1_000L
        )
        assertFalse(OfflineMediaQueueStore.isEligibleForAutoRetry(item, setOf("u3"), nowMs = 20_000L))
        assertFalse(OfflineMediaQueueStore.isEligibleForAutoRetry(item, setOf("u2"), nowMs = 5_000L))
        assertTrue(OfflineMediaQueueStore.isEligibleForAutoRetry(item, setOf("u2"), nowMs = 12_000L))
        tmp.delete()
    }

    @Test
    fun smartAutoScroll_neverYanksUserReadingHistory() {
        assertTrue(MessageStatusHelper.shouldAutoScrollToBottom(isInitialLoad = true, lastMessageIsMine = false, isUserNearBottom = false, isSearching = false))
        assertTrue(MessageStatusHelper.shouldAutoScrollToBottom(isInitialLoad = false, lastMessageIsMine = true, isUserNearBottom = false, isSearching = false))
        assertTrue(MessageStatusHelper.shouldAutoScrollToBottom(isInitialLoad = false, lastMessageIsMine = false, isUserNearBottom = true, isSearching = false))
        assertFalse(MessageStatusHelper.shouldAutoScrollToBottom(isInitialLoad = false, lastMessageIsMine = false, isUserNearBottom = false, isSearching = false))
        assertFalse(MessageStatusHelper.shouldAutoScrollToBottom(isInitialLoad = false, lastMessageIsMine = true, isUserNearBottom = true, isSearching = true))
    }

    @Test
    fun backgroundMessageDedup_doesNotBreakIncomingCallEvaluation() {
        assertTrue(CallifyAppState.markMessageNotifiedIfNew("chat1_1000"))
        assertFalse(CallifyAppState.markMessageNotifiedIfNew("chat1_1000"))

        val call = CallRecord(
            id = "call_bg_1",
            callerId = "u_caller",
            callerName = "Caller",
            participantUids = listOf("u_caller", "u_me"),
            callType = "voice",
            status = "ringing",
            createdAt = Timestamp(Date(System.currentTimeMillis() - 2_000L))
        )
        val decision = IncomingCallEvaluator.evaluate(
            call = call,
            currentUserId = "u_me",
            activeCallId = null,
            isAppForeground = false,
            settings = CallAlertSettings(),
            isInitialSnapshot = false,
            nowMillis = System.currentTimeMillis()
        )
        assertTrue(decision is IncomingCallDecision.ShowAlert)
    }
}
