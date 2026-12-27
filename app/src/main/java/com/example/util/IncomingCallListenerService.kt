package com.example.util

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.CallRecord
import com.example.data.Chat
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges

/**
 * Zero-cost Foreground Service that listens directly to Firestore `calls` for the signed-in user
 * when Firebase Cloud Functions are not deployed (Spark Plan).
 *
 * - Uses `remoteMessaging` foregroundServiceType on Android 14+ (no mic/camera prerequisite,
 *   no 6-hour dataSync timeout).
 * - Immediately stops on logout or when disabled in Settings.
 * - Deduplicates alerts via [CallifyAppState] & [CallifyRingerCoordinator] so foreground and
 *   background alerts never double-ring.
 */
class IncomingCallListenerService : Service() {

    private var authListener: FirebaseAuth.AuthStateListener? = null
    private var callsRegistration: ListenerRegistration? = null
    private var chatsRegistration: ListenerRegistration? = null
    private var announcementsRegistration: ListenerRegistration? = null
    private var listeningUid: String? = null
    private var initialSnapshotProcessed: Boolean = false
    private var chatsBaselineReady: Boolean = false
    private var announcementsBaselineReady: Boolean = false
    private val lastSeenChatMillis = mutableMapOf<String, Long>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeRingingNotifs = mutableSetOf<String>()
    private val ringTimeouts = mutableMapOf<String, Runnable>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cleanupAllAndStop()
            return START_NOT_STICKY
        }

        val currentUser = try {
            Firebase.auth.currentUser
        } catch (_: Exception) {
            null
        }
        if (currentUser == null || !CallNotificationPrefs.isBackgroundListenerEnabled(this)) {
            cleanupAllAndStop()
            return START_NOT_STICKY
        }

        if (!promoteToForeground()) {
            cleanupAllAndStop()
            return START_NOT_STICKY
        }

        ensureAuthListener()
        attachCallsListenerIfNeeded(currentUser.uid)
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout triggered; stopping gracefully.")
        cleanupAllAndStop()
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        cleanupListenersAndAlerts()
        super.onDestroy()
    }

    private fun promoteToForeground(): Boolean {
        return try {
            CallifyNotifications.ensureChannels(this)
            val notification = CallifyNotifications.buildCallListenerNotification(this)
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            } else {
                0
            }
            ServiceCompat.startForeground(this, LISTENER_NOTIF_ID, notification, fgsType)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to promote IncomingCallListenerService to foreground: ${e.message}")
            false
        }
    }

    private fun ensureAuthListener() {
        if (authListener != null) return
        val listener = FirebaseAuth.AuthStateListener { auth ->
            val uid = auth.currentUser?.uid
            if (uid == null) {
                Log.i(TAG, "User signed out — stopping IncomingCallListenerService.")
                cleanupAllAndStop()
            } else if (uid != listeningUid) {
                attachCallsListenerIfNeeded(uid)
            }
        }
        authListener = listener
        try {
            Firebase.auth.addAuthStateListener(listener)
        } catch (_: Exception) {}
    }

    private fun attachCallsListenerIfNeeded(uid: String) {
        if (listeningUid == uid && callsRegistration != null) return
        detachCallsListener()

        val dbId = try {
            getString(R.string.firestore_database_id).trim()
        } catch (_: Exception) {
            ""
        }
        if (dbId.isBlank()) {
            cleanupAllAndStop()
            return
        }

        listeningUid = uid
        initialSnapshotProcessed = false
        chatsBaselineReady = false
        lastSeenChatMillis.clear()

        val db = FirebaseFirestore.getInstance(dbId)
        attachChatsListener(db, uid)
        attachAnnouncementsListener(db, uid)
        callsRegistration = db.collection("calls")
            .whereArrayContains("participantUids", uid)
            .addSnapshotListener(MetadataChanges.EXCLUDE) { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Calls listener error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener

                val isInitial = !initialSnapshotProcessed
                initialSnapshotProcessed = true
                val settings = CallNotificationPrefs.readAlertSettings(this)
                val nowMs = System.currentTimeMillis()

                for (change in snapshot.documentChanges) {
                    val doc = change.document
                    val call = try {
                        doc.toObject(CallRecord::class.java).let {
                            if (it.id.isBlank()) it.copy(id = doc.id) else it
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Skipping malformed call doc ${doc.id}: ${e.message}")
                        continue
                    }

                    if (change.type == DocumentChange.Type.REMOVED) {
                        clearCallAlert(call.id)
                        continue
                    }

                    when (
                        val decision = IncomingCallEvaluator.evaluate(
                            call = call,
                            currentUserId = uid,
                            activeCallId = CallifyAppState.activeCallId,
                            isAppForeground = CallifyAppState.isForeground,
                            settings = settings,
                            isInitialSnapshot = isInitial,
                            nowMillis = nowMs
                        )
                    ) {
                        is IncomingCallDecision.ShowAlert -> {
                            showIncomingAlert(decision, settings)
                        }
                        is IncomingCallDecision.ClearAlert -> {
                            clearCallAlert(decision.callId)
                        }
                        IncomingCallDecision.Ignore -> Unit
                    }
                }
            }
    }

    private fun showIncomingAlert(
        decision: IncomingCallDecision.ShowAlert,
        settings: CallAlertSettings
    ) {
        val callId = decision.callId
        activeRingingNotifs.add(callId)
        val isSilentNotif = settings.callRingtone == "Silent" || settings.callRingtone == "Vibrate Only"

        CallifyNotifications.showIncomingCallNotification(
            context = this,
            callerName = decision.callerName,
            callType = decision.callType,
            callId = callId,
            notificationId = callId.hashCode(),
            silent = isSilentNotif
        )

        scheduleRingTimeout(callId)
    }

    private fun scheduleRingTimeout(callId: String) {
        ringTimeouts.remove(callId)?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            clearCallAlert(callId)
        }
        ringTimeouts[callId] = task
        mainHandler.postDelayed(task, IncomingCallEvaluator.ACTIVE_RING_TIMEOUT_MS)
    }

    private fun clearCallAlert(callId: String) {
        if (callId.isBlank()) return
        ringTimeouts.remove(callId)?.let { mainHandler.removeCallbacks(it) }
        activeRingingNotifs.remove(callId)
        CallifyRingerCoordinator.stop(callId)
        // Always cancel any incoming call notification for this callId (whether posted by Service, FCM, or MainActivity)
        if (CallifyAppState.activeCallId != callId) {
            CallifyNotifications.cancelNotification(this, callId.hashCode())
        }
        CallifyAppState.clearCallNotified(callId)
    }

    private fun attachChatsListener(db: FirebaseFirestore, uid: String) {
        chatsRegistration?.remove()
        chatsRegistration = db.collection("chats")
            .whereArrayContains("memberUids", uid)
            .addSnapshotListener(MetadataChanges.EXCLUDE) { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Background chats listener error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener

                val isInitial = !chatsBaselineReady
                chatsBaselineReady = true
                val settings = CallNotificationPrefs.readAlertSettings(this)
                val isSilent = settings.callRingtone == "Silent" || settings.callRingtone == "Vibrate Only"

                for (change in snapshot.documentChanges) {
                    if (change.type == DocumentChange.Type.REMOVED) {
                        lastSeenChatMillis.remove(change.document.id)
                        continue
                    }
                    val doc = change.document
                    val chat = try {
                        doc.toObject(Chat::class.java).let {
                            if (it.id.isBlank()) it.copy(id = doc.id) else it
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Skipping malformed chat doc ${doc.id}: ${e.message}")
                        continue
                    }
                    val msgMs = chat.lastMessageAt?.toDate()?.time ?: 0L
                    val prevMs = lastSeenChatMillis[chat.id]

                    if (isInitial) {
                        lastSeenChatMillis[chat.id] = msgMs
                        if (chat.lastMessageSenderId.isNotBlank() && chat.lastMessageSenderId != uid) {
                            ackIncomingMessagesDelivered(db, chat.id, uid)
                        }
                        continue
                    }

                    val isNewerMessage = (prevMs == null && msgMs > 0L) || (prevMs != null && msgMs > prevMs)
                    if (!isNewerMessage) continue
                    lastSeenChatMillis[chat.id] = msgMs

                    if (chat.lastMessageSenderId.isBlank() || chat.lastMessageSenderId == uid) continue

                    // Immediately acknowledge server delivery receipt even when UI is backgrounded
                    ackIncomingMessagesDelivered(db, chat.id, uid)

                    val typeAllowed = if (chat.chatType == "group") {
                        settings.groupNotificationsEnabled
                    } else {
                        settings.notificationsEnabled
                    }
                    val isViewingThisChat = CallifyAppState.isForeground && CallifyAppState.activeChatId == chat.id
                    val shouldNotify = !settings.muteAllNotifications &&
                        typeAllowed &&
                        uid !in chat.mutedBy &&
                        !isViewingThisChat

                    if (shouldNotify && CallifyAppState.markMessageNotifiedIfNew("${chat.id}_$msgMs")) {
                        CallifyNotifications.showMessageNotification(
                            context = this,
                            title = chat.title.ifBlank { "New Message" },
                            body = chat.lastMessageText.ifBlank { "Sent a message" },
                            notificationId = messageNotificationId(chat.id),
                            silent = isSilent,
                            chatId = chat.id
                        )
                    }
                }
            }
    }

    private fun attachAnnouncementsListener(db: FirebaseFirestore, uid: String) {
        announcementsRegistration?.remove()
        announcementsBaselineReady = false
        announcementsRegistration = db.collection("official_announcements")
            .whereEqualTo("published", true)
            .addSnapshotListener(MetadataChanges.EXCLUDE) { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Announcements listener error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                if (!announcementsBaselineReady) {
                    announcementsBaselineReady = true
                    return@addSnapshotListener
                }
                val settings = CallNotificationPrefs.readAlertSettings(this)
                if (settings.muteAllNotifications) return@addSnapshotListener

                for (change in snapshot.documentChanges) {
                    if (change.type != DocumentChange.Type.ADDED) continue
                    val doc = change.document
                    val title = doc.getString("title").orEmpty()
                    val rawContent = doc.getString("content").orEmpty()
                    val category = doc.getString("category").orEmpty()
                    if (!AdminNotificationCodec.shouldDeliverToUser(rawContent, category, uid)) {
                        continue
                    }
                    val decoded = AdminNotificationCodec.decodeContent(rawContent, category)
                    CallifyNotifications.showAdminBroadcastNotification(
                        context = this,
                        eventId = doc.id,
                        title = title.ifBlank { decoded.kind.label },
                        body = decoded.message.ifBlank { title },
                        kind = decoded.kind,
                        currentUserId = uid
                    )
                }
            }
    }

    private fun messageNotificationId(chatId: String): Int {
        // Offset cleanly away from LISTENER_NOTIF_ID (41002), UPDATE_NOTIFICATION_ID (42001),
        // and callId.hashCode() to prevent notification ID collisions.
        val base = chatId.hashCode()
        return if (base == LISTENER_NOTIF_ID || base == CallifyNotifications.UPDATE_NOTIFICATION_ID) {
            base + 17
        } else {
            base
        }
    }

    private fun ackIncomingMessagesDelivered(db: FirebaseFirestore, chatId: String, uid: String) {
        if (chatId.isBlank() || uid.isBlank()) return
        val col = db.collection("chats").document(chatId).collection("messages")
        col.whereArrayContains("memberUids", uid)
            .get()
            .addOnSuccessListener { snap ->
                val pendingRefs = snap.documents.mapNotNull { doc ->
                    val senderId = doc.getString("senderId").orEmpty()
                    val delivered = (doc.get("deliveredBy") as? List<*>)?.filterIsInstance<String>().orEmpty()
                    if (senderId.isNotBlank() && senderId != uid && uid !in delivered) doc.reference else null
                }
                if (pendingRefs.isEmpty()) return@addOnSuccessListener
                MessageStatusHelper.chunkForBatch(pendingRefs, MessageStatusHelper.SAFE_BATCH_CHUNK_SIZE)
                    .forEach { chunk ->
                        val batch = db.batch()
                        chunk.forEach { ref ->
                            batch.update(
                                ref,
                                mapOf(
                                    "deliveredBy" to FieldValue.arrayUnion(uid),
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                        batch.commit().addOnFailureListener { err ->
                            Log.w(TAG, "Batch deliveredBy ACK failed for $chatId: ${err.message}")
                        }
                    }
            }
            .addOnFailureListener { err ->
                Log.w(TAG, "Could not query pending incoming messages for $chatId: ${err.message}")
            }
    }

    private fun detachCallsListener() {
        callsRegistration?.remove()
        callsRegistration = null
        chatsRegistration?.remove()
        chatsRegistration = null
        announcementsRegistration?.remove()
        announcementsRegistration = null
        listeningUid = null
        initialSnapshotProcessed = false
        chatsBaselineReady = false
        announcementsBaselineReady = false
        lastSeenChatMillis.clear()
    }

    private fun cleanupListenersAndAlerts() {
        detachCallsListener()
        authListener?.let { listener ->
            try {
                Firebase.auth.removeAuthStateListener(listener)
            } catch (_: Exception) {}
        }
        authListener = null

        ringTimeouts.values.forEach { mainHandler.removeCallbacks(it) }
        ringTimeouts.clear()

        val tracked = activeRingingNotifs.toList()
        activeRingingNotifs.clear()
        tracked.forEach { callId ->
            CallifyNotifications.cancelNotification(this, callId.hashCode())
            CallifyAppState.clearCallNotified(callId)
        }
        CallifyRingerCoordinator.stop()
    }

    private fun cleanupAllAndStop() {
        cleanupListenersAndAlerts()
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    companion object {
        private const val TAG = "CallifyIncomingSvc"
        private const val ACTION_START = "com.example.action.START_INCOMING_LISTENER"
        private const val ACTION_STOP = "com.example.action.STOP_INCOMING_LISTENER"
        const val LISTENER_NOTIF_ID = 41002

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        fun startIfPermitted(context: Context) {
            val appCtx = context.applicationContext
            val user = try {
                Firebase.auth.currentUser
            } catch (_: Exception) {
                null
            } ?: return

            if (!CallNotificationPrefs.isBackgroundListenerEnabled(appCtx)) return
            if (!hasNotificationPermission(appCtx)) return
            if (user.uid.isBlank()) return

            val intent = Intent(appCtx, IncomingCallListenerService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Cannot start IncomingCallListenerService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            try {
                appCtx.stopService(Intent(appCtx, IncomingCallListenerService::class.java))
            } catch (_: Exception) {}
        }
    }
}
