package com.example.data

import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CallifyAdminRepository(private val db: FirebaseFirestore) {

    private val auth = Firebase.auth

    private fun requireUid(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Authentication required.")

    private fun isSuperAdmin(): Boolean =
        CallifyConstants.isSuperAdminUser(auth.currentUser)

    fun observeAllUsers(): Flow<List<UserProfile>> =
        db.collection("users").snapshots().map {
            it.toObjects(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAllChats(): Flow<List<Chat>> =
        db.collection("chats").snapshots().map {
            it.toObjects(Chat::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAllCommunities(): Flow<List<Community>> =
        db.collection("communities").snapshots().map {
            it.toObjects(Community::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAllCalls(): Flow<List<CallRecord>> =
        db.collection("calls").snapshots().map {
            it.toObjects(CallRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAllReports(): Flow<List<Report>> =
        db.collection("reports").snapshots().map {
            it.toObjects(Report::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAdmins(): Flow<List<AdminRecord>> =
        db.collection("admins").snapshots().map {
            it.toObjects(AdminRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }

    fun observeAuditLogs(): Flow<List<AuditLog>> =
        db.collection("audit_logs").snapshots().map { snap ->
            snap.toObjects(AuditLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                .sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeLatestUpdateManifest(): Flow<Map<String, Any?>?> =
        db.collection("app_updates").document("latest").snapshots().map { snap ->
            if (snap.exists()) snap.data else null
        }

    fun observeUpdateHistory(): Flow<List<AppUpdateHistoryRecord>> =
        db.collection("app_update_history").snapshots().map { snap ->
            snap.toObjects(AppUpdateHistoryRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                .sortedWith(
                    compareByDescending<AppUpdateHistoryRecord> { it.versionCode }
                        .thenByDescending { it.createdAt?.seconds ?: 0L }
                )
        }

    fun observeAllOfficialAnnouncements(): Flow<List<OfficialAnnouncement>> =
        db.collection("official_announcements").snapshots().map { snap ->
            snap.toObjects(OfficialAnnouncement::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                .sortedWith(
                    compareByDescending<OfficialAnnouncement> { it.pinned }
                        .thenByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                )
        }

    private suspend fun writeAuditLog(action: String, targetId: String, summary: String) {
        val actor = requireUid()
        db.collection("audit_logs").document().set(
            mapOf(
                "actorUid" to actor,
                "action" to action.take(80),
                "targetId" to targetId.take(128).ifBlank { "global" },
                "summary" to summary.take(300),
                "createdAt" to FieldValue.serverTimestamp()
            )
        ).await()
    }

    suspend fun setUserModeration(targetUid: String, suspended: Boolean, banned: Boolean): Result<Unit> =
        try {
            val actorUid = requireUid()
            if (targetUid == actorUid) {
                return Result.failure(IllegalArgumentException("You cannot suspend or ban your own account."))
            }
            if (!isSuperAdmin()) {
                val targetIsAdmin = runCatching {
                    db.collection("admins").document(targetUid).get().await().exists()
                }.getOrDefault(false)
                if (targetIsAdmin) {
                    return Result.failure(IllegalStateException("Only Super Admin can moderate another Admin."))
                }
            }
            db.collection("users").document(targetUid).update(
                mapOf(
                    "suspended" to suspended,
                    "banned" to banned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog(
                action = if (banned) "ban_user" else if (suspended) "suspend_user" else "restore_user",
                targetId = targetUid,
                summary = "Updated moderation flags: suspended=$suspended, banned=$banned"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/$targetUid")
            Result.failure(e)
        }

    suspend fun appointAdmin(adminUid: String, roleLabel: String): Result<Unit> =
        try {
            val uid = requireUid()
            check(isSuperAdmin()) { "Only Super Admin can appoint admins." }
            val cleanUid = adminUid.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "")
            if (cleanUid.length < 6) return Result.failure(IllegalArgumentException("Enter a valid Firebase UID."))
            db.collection("admins").document(cleanUid).set(
                mapOf(
                    "adminUid" to cleanUid,
                    "grantedBy" to uid,
                    "roleLabel" to roleLabel.trim().take(40).ifBlank { "Admin" },
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("appoint_admin", cleanUid, "Appointed $roleLabel")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "admins/$adminUid")
            Result.failure(e)
        }

    suspend fun removeAdmin(adminUid: String): Result<Unit> =
        try {
            requireUid()
            check(isSuperAdmin()) { "Only Super Admin can remove admins." }
            db.collection("admins").document(adminUid).delete().await()
            writeAuditLog("remove_admin", adminUid, "Removed admin role")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "admins/$adminUid")
            Result.failure(e)
        }

    suspend fun updateReportStatus(reportId: String, status: String): Result<Unit> =
        try {
            requireUid()
            db.collection("reports").document(reportId).update(
                mapOf(
                    "status" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            writeAuditLog("update_report", reportId, "Report marked as $status")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "reports/$reportId")
            Result.failure(e)
        }

    suspend fun savePlatformSettings(
        announcement: String,
        maintenanceMode: Boolean,
        allowNewGroups: Boolean,
        allowPublicChannels: Boolean,
        maxUploadMb: Long
    ): Result<Unit> =
        try {
            val uid = requireUid()
            check(isSuperAdmin()) { "Only Super Admin can modify platform settings." }
            val ref = db.collection("platform_settings").document(CallifyConstants.GLOBAL_SETTINGS_ID)
            val snap = ref.get().await()
            if (snap.exists()) {
                ref.update(
                    mapOf(
                        "announcement" to announcement.trim().take(500),
                        "maintenanceMode" to maintenanceMode,
                        "allowNewGroups" to allowNewGroups,
                        "allowPublicChannels" to allowPublicChannels,
                        "maxUploadMb" to maxUploadMb.coerceIn(1L, 500L),
                        "updatedBy" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "announcement" to announcement.trim().take(500),
                        "maintenanceMode" to maintenanceMode,
                        "allowNewGroups" to allowNewGroups,
                        "allowPublicChannels" to allowPublicChannels,
                        "maxUploadMb" to maxUploadMb.coerceIn(1L, 500L),
                        "updatedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            writeAuditLog("update_settings", "global", "Updated platform configuration")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "platform_settings/global")
            Result.failure(e)
        }

    suspend fun publishOfficialStatus(
        content: String,
        bgHex: String,
        officialCategory: String,
        statusType: String = "text",
        caption: String = "",
        mediaDataUrl: String = ""
    ): Result<String> = try {
        val uid = requireUid()
        check(isSuperAdmin()) { "Only Super Admin can publish official updates." }
        val cleanType = if (statusType in listOf("text", "photo", "video")) statusType else "text"
        val cleanContent = content.trim().take(500).ifBlank {
            when (cleanType) {
                "photo" -> "Official Callify Photo Update"
                "video" -> "Official Callify Video Update"
                else -> return Result.failure(IllegalArgumentException("Update message cannot be empty."))
            }
        }
        val cleanCaption = caption.trim().take(500)
        val cleanCategory = officialCategory.trim().take(60)
        val ref = db.collection("statuses").document()
        // Keep official updates active for 7 days so every user sees them on their Chats Dashboard
        val expiresAt = com.google.firebase.Timestamp(
            com.google.firebase.Timestamp.now().seconds + 7L * 24L * 3600L,
            0
        )
        val payload = mutableMapOf<String, Any>(
            "ownerId" to uid,
            "ownerName" to "Callify Official",
            "ownerAvatarUrl" to "",
            "statusType" to cleanType,
            "content" to cleanContent,
            "caption" to cleanCaption,
            "isOfficial" to true,
            "officialCategory" to cleanCategory,
            "bgHex" to bgHex.ifBlank { "#0B3B2E" },
            "privacy" to "everyone",
            "viewerUids" to emptyList<String>(),
            "reactedBy" to emptyList<String>(),
            "reactionCount" to 0L,
            "expiresAt" to expiresAt,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (mediaDataUrl.isNotBlank() && mediaDataUrl.length <= 260_000) {
            payload["mediaDataUrl"] = mediaDataUrl
        }
        ref.set(payload).await()
        writeAuditLog("publish_official_status", ref.id, "Published official $cleanType update ($cleanCategory)")
        Result.success(ref.id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.CREATE, "statuses")
        Result.failure(e)
    }

    // --- PERMANENT OFFICIAL ANNOUNCEMENTS (centralized, never expiring) ---

    suspend fun publishOfficialAnnouncement(
        title: String,
        content: String,
        linkUrl: String,
        mediaDataUrl: String,
        category: String,
        adminName: String,
        bgHex: String,
        published: Boolean,
        pinned: Boolean = true
    ): Result<String> = try {
        val uid = requireUid()
        check(isSuperAdmin()) { "Only Super Admin can publish official announcements." }
        val validationError = OfficialAnnouncementPolicy.validate(title, content, linkUrl, mediaDataUrl)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val ref = db.collection("official_announcements").document()
        val payload = mutableMapOf<String, Any>(
            "title" to title.trim().take(100).ifBlank { "Callify Official Update" },
            "content" to content.trim().take(1000).ifBlank { "Official announcement" },
            "linkUrl" to linkUrl.trim().take(500),
            "category" to category.trim().take(60).ifBlank { "Update" },
            "adminUid" to uid,
            "adminName" to adminName.trim().take(80).ifBlank { "Callify Official" },
            "bgHex" to bgHex.trim().ifBlank { "#0F172A" }.take(16),
            "published" to published,
            "pinned" to pinned,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (mediaDataUrl.isNotBlank() && mediaDataUrl.length <= 260_000) {
            payload["mediaDataUrl"] = mediaDataUrl
        }
        ref.set(payload).await()
        writeAuditLog("publish_official_announcement", ref.id, "Published permanent announcement: ${payload["title"]}")
        Result.success(ref.id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.CREATE, "official_announcements")
        Result.failure(e)
    }

    suspend fun updateOfficialAnnouncement(
        id: String,
        title: String,
        content: String,
        linkUrl: String,
        mediaDataUrl: String,
        category: String,
        adminName: String,
        bgHex: String,
        published: Boolean,
        pinned: Boolean = true
    ): Result<Unit> = try {
        requireUid()
        check(isSuperAdmin()) { "Only Super Admin can edit official announcements." }
        if (id.isBlank()) return Result.failure(IllegalArgumentException("Missing announcement ID."))
        val validationError = OfficialAnnouncementPolicy.validate(title, content, linkUrl, mediaDataUrl)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val updates = mutableMapOf<String, Any>(
            "title" to title.trim().take(100).ifBlank { "Callify Official Update" },
            "content" to content.trim().take(1000).ifBlank { "Official announcement" },
            "linkUrl" to linkUrl.trim().take(500),
            "mediaDataUrl" to if (mediaDataUrl.length <= 260_000) mediaDataUrl else "",
            "category" to category.trim().take(60).ifBlank { "Update" },
            "adminName" to adminName.trim().take(80).ifBlank { "Callify Official" },
            "bgHex" to bgHex.trim().ifBlank { "#0F172A" }.take(16),
            "published" to published,
            "pinned" to pinned,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        db.collection("official_announcements").document(id).update(updates).await()
        writeAuditLog("update_official_announcement", id, "Updated permanent announcement: ${updates["title"]}")
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "official_announcements/$id")
        Result.failure(e)
    }

    suspend fun setOfficialAnnouncementPublished(id: String, published: Boolean): Result<Unit> = try {
        requireUid()
        check(isSuperAdmin()) { "Only Super Admin can change announcement visibility." }
        db.collection("official_announcements").document(id).update(
            mapOf(
                "published" to published,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        writeAuditLog("toggle_official_announcement", id, "Set published=$published")
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "official_announcements/$id")
        Result.failure(e)
    }

    suspend fun deleteOfficialAnnouncement(id: String): Result<Unit> = try {
        requireUid()
        check(isSuperAdmin()) { "Only Super Admin can delete official announcements." }
        db.collection("official_announcements").document(id).delete().await()
        writeAuditLog("delete_official_announcement", id, "Deleted permanent announcement")
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.DELETE, "official_announcements/$id")
        Result.failure(e)
    }

    // --- ADMIN SMART UPDATE DASHBOARD ---

    suspend fun publishUpdateManifest(
        versionName: String,
        versionCode: Int,
        title: String,
        releaseDate: String,
        releaseNotes: List<String>,
        fullApkUrl: String,
        fullApkSha256: String,
        fullApkSizeBytes: Long,
        isMandatory: Boolean,
        published: Boolean,
        authorName: String,
        buildNumber: Int = versionCode,
        minSupportedVersionCode: Int = 0,
        bugFixes: List<String> = emptyList(),
        updateType: com.example.util.UpdateType = if (isMandatory) {
            com.example.util.UpdateType.CRITICAL
        } else {
            com.example.util.UpdateType.NORMAL
        }
    ): Result<Unit> = try {
        val uid = requireUid()
        check(isSuperAdmin()) { "Only Super Admin can publish app updates." }
        val cleanName = versionName.trim().take(32)
        val cleanUrl = fullApkUrl.trim()
        val cleanSha = fullApkSha256.trim().lowercase(java.util.Locale.ROOT)
        val cleanTitle = title.trim().take(100).ifBlank { "Callify ZX v$cleanName" }
        val cleanDate = releaseDate.trim().take(40)
        val cleanWhatsNew = releaseNotes.map { it.trim() }.filter { it.isNotEmpty() }.take(20)
        val cleanBugFixes = bugFixes.map { it.trim() }.filter { it.isNotEmpty() }.take(20)
        val cleanBuildNumber = if (buildNumber > 0) buildNumber else versionCode
        val cleanMinSupported = minSupportedVersionCode.coerceAtLeast(0)
        val effectiveMandatory = isMandatory || updateType == com.example.util.UpdateType.CRITICAL
        val cleanAuthor = authorName.trim().take(80).ifBlank { "Callify Admin" }

        if (versionCode <= 0 || versionCode > 1_000_000) {
            return Result.failure(IllegalArgumentException("Version code must be between 1 and 1,000,000."))
        }
        if (cleanMinSupported > versionCode) {
            return Result.failure(IllegalArgumentException("Minimum supported version code cannot exceed the new version code ($versionCode)."))
        }
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Version name is required (e.g., 1.5.3)."))
        }
        if (!com.example.util.CallifyUpdateManager.isValidHttpsReleaseUrl(cleanUrl)) {
            return Result.failure(IllegalArgumentException("APK URL must be a real, non-placeholder https:// link."))
        }
        if (!com.example.util.CallifyUpdateCrypto.isValidSha256(cleanSha)) {
            return Result.failure(IllegalArgumentException("SHA-256 checksum must be exactly 64 hex characters."))
        }
        if (fullApkSizeBytes <= 0L || fullApkSizeBytes > 500_000_000L) {
            return Result.failure(IllegalArgumentException("APK size must be between 1 byte and 500 MB."))
        }

        // Pack extended metadata inside releaseNotes to preserve existing firestore.rules strictly
        val encodedNotes = com.example.util.CallifyUpdateManager.encodeExtendedReleaseNotes(
            whatsNew = cleanWhatsNew,
            bugFixes = cleanBugFixes,
            buildNumber = cleanBuildNumber,
            minSupportedVersionCode = cleanMinSupported,
            updateType = updateType
        )

        val latestRef = db.collection("app_updates").document("latest")
        val existingSnap = latestRef.get().await()
        if (existingSnap.exists()) {
            val prevVc = (existingSnap.getLong("versionCode") ?: 0L).toInt()
            val prevSha = existingSnap.getString("fullApkSha256").orEmpty().lowercase(java.util.Locale.ROOT)
            val prevPublished = existingSnap.getBoolean("published") ?: false
            val prevNotes = (existingSnap.get("releaseNotes") as? List<*>)
                ?.mapNotNull { it?.toString() }.orEmpty()
            val prevMandatory = existingSnap.getBoolean("isMandatory") ?: false
            if (prevVc == versionCode &&
                prevSha == cleanSha &&
                prevPublished == published &&
                prevMandatory == effectiveMandatory &&
                prevNotes == encodedNotes
            ) {
                return Result.failure(
                    IllegalStateException("This exact update (v$cleanName, Build $cleanBuildNumber) is already saved/published. Change version or details to avoid a duplicate release.")
                )
            }
        }

        val payload = mapOf(
            "versionCode" to versionCode,
            "versionName" to cleanName,
            "title" to cleanTitle,
            "releaseDate" to cleanDate,
            "releaseNotes" to encodedNotes,
            "fullApkUrl" to cleanUrl,
            "fullApkSha256" to cleanSha,
            "fullApkSizeBytes" to fullApkSizeBytes,
            "isMandatory" to effectiveMandatory,
            "published" to published,
            "authorName" to cleanAuthor,
            "publishedBy" to uid,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        latestRef.set(payload).await()

        val historyId = "v${versionCode}_${System.currentTimeMillis()}"
        val historyPayload = payload.toMutableMap().apply {
            remove("updatedAt")
            put("createdAt", FieldValue.serverTimestamp())
        }
        db.collection("app_update_history").document(historyId).set(historyPayload).await()
        writeAuditLog(
            "publish_app_update",
            "v$cleanName ($versionCode)",
            "Published=$published Type=${updateType.name} Mandatory=$effectiveMandatory"
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.WRITE, "app_updates/latest")
        Result.failure(e)
    }

    suspend fun publishAdminNotification(
        title: String,
        message: String,
        kind: com.example.util.AdminNotificationKind,
        targetUid: String?,
        linkUrl: String,
        adminName: String,
        pinned: Boolean = false
    ): Result<String> {
        val cleanTitle = title.trim().take(100)
        val cleanMessage = message.trim()
        if (cleanTitle.isBlank()) {
            return Result.failure(IllegalArgumentException("Notification title is required."))
        }
        if (cleanMessage.isBlank()) {
            return Result.failure(IllegalArgumentException("Notification message is required."))
        }
        val cleanTarget = targetUid?.trim()?.takeIf { it.isNotBlank() && !it.equals("ALL", ignoreCase = true) }
        val encodedContent = com.example.util.AdminNotificationCodec.encodeContent(
            rawMessage = cleanMessage,
            targetUid = cleanTarget,
            kind = kind
        )
        return publishOfficialAnnouncement(
            title = cleanTitle,
            content = encodedContent,
            linkUrl = linkUrl.trim(),
            mediaDataUrl = "",
            category = kind.category,
            adminName = adminName.trim().ifBlank { "Callify ZX Admin" },
            bgHex = kind.defaultBgHex,
            published = true,
            pinned = pinned
        )
    }

    suspend fun setUpdateManifestPublished(published: Boolean): Result<Unit> = try {
        requireUid()
        check(isSuperAdmin()) { "Only Super Admin can publish or unpublish updates." }
        val ref = db.collection("app_updates").document("latest")
        val snap = ref.get().await()
        if (!snap.exists()) {
            return Result.failure(IllegalStateException("No update manifest exists yet. Publish an update first."))
        }
        ref.update(
            mapOf(
                "published" to published,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        ).await()
        writeAuditLog("toggle_app_update_published", "latest", "Set published=$published")
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.UPDATE, "app_updates/latest")
        Result.failure(e)
    }
}
