package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.Message
import com.example.ui.components.CallifyZxHeaderTitle
import com.example.ui.components.CallifyZxHeroWordmark
import com.example.ui.components.MessageDeleteConfirmationDialog
import com.example.ui.components.MessageSelectionTopAppBar
import com.example.ui.theme.CallifyTheme
import com.example.util.CallifyMediaHelper
import com.example.util.HiddenMessagesStore
import com.example.util.MessageDeletePolicy
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyZxRedesignAndBugFixTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleMessage(
        id: String = "m1",
        senderId: String = "userA",
        senderName: String = "Alice",
        text: String = "Hello",
        type: String = "text",
        deleted: Boolean = false,
        pending: Boolean = false,
        starredBy: List<String> = emptyList(),
        createdAtMs: Long = System.currentTimeMillis() - 60_000L
    ): Message = Message(
        id = id,
        chatId = "chat1",
        senderId = senderId,
        senderName = senderName,
        messageType = type,
        text = text,
        deleted = deleted,
        isPendingWrite = pending,
        starredBy = starredBy,
        memberUids = listOf("userA", "userB"),
        createdAt = Timestamp(Date(createdAtMs))
    )

    @Test
    fun `delete policy allows sender to delete recent message for everyone`() {
        val now = 1_700_000_000_000L
        val msg = sampleMessage(senderId = "userA", createdAtMs = now - 5 * 60_000L)
        assertTrue(MessageDeletePolicy.canDeleteForEveryone(msg, "userA", now))

        val caps = MessageDeletePolicy.evaluateSelection(listOf(msg), "userA", now)
        assertTrue(caps.canDeleteForEveryone)
        assertTrue(caps.canDeleteForMe)
        assertTrue(caps.canReply)
        assertTrue(caps.canForward)
        assertTrue(caps.canEdit)
        assertTrue(caps.canCopy)
        assertTrue(caps.canPin)
    }

    @Test
    fun `delete policy blocks delete for everyone for other user message`() {
        val now = 1_700_000_000_000L
        val msg = sampleMessage(senderId = "userB", createdAtMs = now - 60_000L)
        assertFalse(MessageDeletePolicy.canDeleteForEveryone(msg, "userA", now))

        val caps = MessageDeletePolicy.evaluateSelection(listOf(msg), "userA", now)
        assertFalse(caps.canDeleteForEveryone)
        assertTrue(caps.canDeleteForMe)
        assertFalse(caps.canEdit)
        assertNotNull(caps.deleteForEveryoneBlockedReasonEn)
    }

    @Test
    fun `delete policy blocks delete for everyone after 48 hours`() {
        val now = 1_700_000_000_000L
        val oldMs = now - (MessageDeletePolicy.DELETE_FOR_EVERYONE_WINDOW_MS + 10_000L)
        val msg = sampleMessage(senderId = "userA", createdAtMs = oldMs)
        assertFalse(MessageDeletePolicy.canDeleteForEveryone(msg, "userA", now))

        val caps = MessageDeletePolicy.evaluateSelection(listOf(msg), "userA", now)
        assertFalse(caps.canDeleteForEveryone)
        assertTrue(caps.canDeleteForMe)
        assertTrue(caps.deleteForEveryoneBlockedReasonEn!!.contains("48 hours"))
    }

    @Test
    fun `delete policy blocks delete for everyone for mixed selection and deleted or pending messages`() {
        val now = 1_700_000_000_000L
        val mine = sampleMessage(id = "m1", senderId = "userA", createdAtMs = now - 60_000L)
        val theirs = sampleMessage(id = "m2", senderId = "userB", createdAtMs = now - 30_000L)
        val mixedCaps = MessageDeletePolicy.evaluateSelection(listOf(mine, theirs), "userA", now)
        assertFalse(mixedCaps.canDeleteForEveryone)
        assertTrue(mixedCaps.canDeleteForMe)
        assertFalse(mixedCaps.canReply)
        assertTrue(mixedCaps.canForward)
        assertEquals(2, mixedCaps.selectedCount)

        val deletedMsg = sampleMessage(id = "m3", senderId = "userA", deleted = true, createdAtMs = now - 10_000L)
        assertFalse(MessageDeletePolicy.canDeleteForEveryone(deletedMsg, "userA", now))

        val pendingMsg = sampleMessage(id = "m4", senderId = "userA", pending = true, createdAtMs = now - 10_000L)
        assertFalse(MessageDeletePolicy.canDeleteForEveryone(pendingMsg, "userA", now))

        val callEvt = sampleMessage(id = "m5", senderId = "userA", type = "call_event", createdAtMs = now - 10_000L)
        assertFalse(MessageDeletePolicy.canDeleteForEveryone(callEvt, "userA", now))
    }

    @Test
    fun `delete policy formats multi-select copy chronologically and detects allStarred`() {
        val now = 1_700_000_000_000L
        val m2 = sampleMessage(id = "m2", senderName = "Bob", text = "Second", createdAtMs = now - 10_000L, starredBy = listOf("userA"))
        val m1 = sampleMessage(id = "m1", senderName = "Alice", text = "First", createdAtMs = now - 20_000L, starredBy = listOf("userA"))

        val formatted = MessageDeletePolicy.formatMessagesForCopy(listOf(m2, m1))
        assertEquals("Alice: First\nBob: Second", formatted)

        val caps = MessageDeletePolicy.evaluateSelection(listOf(m2, m1), "userA", now)
        assertTrue(caps.allStarred)
    }

    @Test
    fun `hidden messages store isolates users and chats`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        HiddenMessagesStore.clearChatHidden(context, "userA", "chat1")
        HiddenMessagesStore.clearChatHidden(context, "userB", "chat1")
        HiddenMessagesStore.clearChatHidden(context, "userA", "chat2")

        val hideRes = HiddenMessagesStore.hideMessages(context, "userA", "chat1", listOf("m1", "m2"))
        assertTrue(hideRes.isSuccess)

        assertEquals(setOf("m1", "m2"), HiddenMessagesStore.getHiddenIds(context, "userA", "chat1"))
        assertTrue(HiddenMessagesStore.getHiddenIds(context, "userB", "chat1").isEmpty())
        assertTrue(HiddenMessagesStore.getHiddenIds(context, "userA", "chat2").isEmpty())

        val emptyRes = HiddenMessagesStore.hideMessages(context, "userA", "chat1", emptyList())
        assertTrue(emptyRes.isFailure)
    }

    @Test
    fun `media helper computes safe sample size and compresses JPEG PNG and large bitmaps within limit`() {
        assertEquals(1, CallifyMediaHelper.computeSampleSize(800, 600, 720))
        assertEquals(2, CallifyMediaHelper.computeSampleSize(2400, 1800, 720))
        assertEquals(16, CallifyMediaHelper.computeSampleSize(12000, 9000, 720))

        // Synthetic JPEG
        val jpegBmp = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        Canvas(jpegBmp).drawColor(Color.rgb(20, 120, 90))
        val jpegOut = CallifyMediaHelper.compressBitmapWithStats(jpegBmp, CallifyMediaHelper.STORY_PHOTO_MAX_DATA_URL_LEN, 74, "image/jpeg")
        assertTrue(jpegOut.isSuccess)
        assertTrue(jpegOut.dataUrl!!.startsWith("data:image/jpeg;base64,"))
        assertTrue(jpegOut.dataUrlLength <= CallifyMediaHelper.STORY_PHOTO_MAX_DATA_URL_LEN)

        // Synthetic transparent PNG
        val pngBmp = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        pngBmp.eraseColor(Color.argb(128, 0, 230, 118))
        val pngBytes = ByteArrayOutputStream().also { pngBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val decodedPng = CallifyMediaHelper.decodeBytesWithExif(pngBytes, CallifyMediaHelper.STORY_PHOTO_MAX_DIM_PX)
        assertNotNull(decodedPng)
        val pngOut = CallifyMediaHelper.compressBitmapWithStats(decodedPng!!, CallifyMediaHelper.STORY_PHOTO_MAX_DATA_URL_LEN, 74, "image/png")
        assertTrue(pngOut.isSuccess)
        assertTrue(pngOut.dataUrlLength <= CallifyMediaHelper.STORY_PHOTO_MAX_DATA_URL_LEN)

        // Large image
        val largeBmp = Bitmap.createBitmap(2400, 1800, Bitmap.Config.RGB_565)
        Canvas(largeBmp).drawColor(Color.rgb(15, 44, 54))
        val largeCompressed = CallifyMediaHelper.compressStoryBitmapToDataUrl(largeBmp)
        assertNotNull(largeCompressed)
        assertTrue(largeCompressed!!.length <= CallifyMediaHelper.STORY_PHOTO_MAX_DATA_URL_LEN)

        // Corrupted bytes return null safely
        assertNull(CallifyMediaHelper.decodeBytesWithExif(byteArrayOf(1, 2, 3, 4), 720))
    }

    @Test
    fun `media helper returns diagnostic error on unreadable uri`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missingFileUri = Uri.parse("file:///nonexistent_dir_callify/missing_story_photo.jpg")
        val res = CallifyMediaHelper.compressStoryPhotoWithDiagnostics(context, missingFileUri)
        assertFalse(res.isSuccess)
        assertNotNull(res.errorReason)
    }

    @Test
    fun `selection toolbar and delete dialog enforce action visibility and callbacks`() {
        val now = 1_700_000_000_000L
        val otherMsg = sampleMessage(senderId = "userB", createdAtMs = now - 60_000L)
        val otherCaps = MessageDeletePolicy.evaluateSelection(listOf(otherMsg), "userA", now)

        var deletedForMe = false
        var cancelled = false

        composeRule.setContent {
            CallifyTheme(themeMode = "dark") {
                MessageDeleteConfirmationDialog(
                    capabilities = otherCaps,
                    isBn = false,
                    onDeleteForEveryone = {},
                    onDeleteForMe = { deletedForMe = true },
                    onDismiss = { cancelled = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_delete_for_everyone_button").assertDoesNotExist()
        composeRule.onNodeWithTag("confirm_delete_for_me_button").assertIsDisplayed().performClick()
        assertTrue(deletedForMe)
        composeRule.onNodeWithTag("confirm_delete_cancel_button").assertIsDisplayed().performClick()
        assertTrue(cancelled)
    }

    @Test
    fun `selection toolbar renders reply star delete forward more for own message`() {
        val now = 1_700_000_000_000L
        val ownMsg = sampleMessage(senderId = "userA", createdAtMs = now - 60_000L)
        val caps = MessageDeletePolicy.evaluateSelection(listOf(ownMsg), "userA", now)
        var deleteClicked = false
        var replyClicked = false

        composeRule.setContent {
            CallifyTheme(themeMode = "dark") {
                MessageSelectionTopAppBar(
                    capabilities = caps,
                    isBn = false,
                    onClearSelection = {},
                    onReply = { replyClicked = true },
                    onToggleStar = {},
                    onRequestDelete = { deleteClicked = true },
                    onForward = {},
                    onCopy = {},
                    onEdit = {},
                    onPin = {},
                    onSelectAll = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("msg_selection_count").assertIsDisplayed()
        composeRule.onNodeWithTag("msg_selection_reply_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("msg_selection_star_button").assertIsDisplayed()
        composeRule.onNodeWithTag("msg_selection_delete_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("msg_selection_forward_button").assertIsDisplayed()
        composeRule.onNodeWithTag("msg_selection_more_button").assertIsDisplayed()
        assertTrue(replyClicked)
        assertTrue(deleteClicked)
    }

    @Test
    fun `callify zx pure typography headers render cleanly`() {
        composeRule.setContent {
            CallifyTheme(themeMode = "dark") {
                CallifyZxHeaderTitle()
                CallifyZxHeroWordmark()
            }
        }
        composeRule.waitForIdle()
    }
}
