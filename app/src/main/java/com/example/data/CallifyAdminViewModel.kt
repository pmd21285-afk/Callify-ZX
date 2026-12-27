package com.example.data

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class CallifyAdminViewModel(
    private val adminRepo: CallifyAdminRepository,
    val currentUserId: String
) : ViewModel() {

    val isSuperAdmin: Boolean
        get() = CallifyConstants.isSuperAdminUser(Firebase.auth.currentUser)

    private fun <T> Flow<T>.toAdminState(label: String): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val fsError = error.unwrapFirestoreError()
                if (fsError !is FirebaseFirestoreException && error is CancellationException) {
                    throw error
                }
                Log.w("AdminVM", "Admin stream error ($label)", fsError)
                emit(UiState.Error(fsError.message ?: "Unable to load $label"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val usersState = adminRepo.observeAllUsers().toAdminState("users")
    val chatsState = adminRepo.observeAllChats().toAdminState("chats")
    val communitiesState = adminRepo.observeAllCommunities().toAdminState("communities")
    val callsState = adminRepo.observeAllCalls().toAdminState("calls")
    val reportsState = adminRepo.observeAllReports().toAdminState("reports")
    val adminsState = adminRepo.observeAdmins().toAdminState("admins")
    val auditLogsState = adminRepo.observeAuditLogs().toAdminState("audit logs")
    val latestUpdateManifestState = adminRepo.observeLatestUpdateManifest().toAdminState("latest update manifest")
    val updateHistoryState = adminRepo.observeUpdateHistory().toAdminState("update history")
    val officialAnnouncementsState = adminRepo.observeAllOfficialAnnouncements().toAdminState("official announcements")

    fun moderateUser(targetUid: String, suspended: Boolean, banned: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.setUserModeration(targetUid, suspended, banned)
                .onSuccess { onDone("User status updated.") }
                .onFailure { onDone(it.message ?: "Update failed.") }
        }
    }

    fun appointAdmin(adminUid: String, roleLabel: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.appointAdmin(adminUid, roleLabel)
                .onSuccess { onDone("Admin appointed.") }
                .onFailure { onDone(it.message ?: "Appointment failed.") }
        }
    }

    fun removeAdmin(adminUid: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.removeAdmin(adminUid)
                .onSuccess { onDone("Admin removed.") }
                .onFailure { onDone(it.message ?: "Removal failed.") }
        }
    }

    fun resolveReport(reportId: String, status: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.updateReportStatus(reportId, status)
                .onSuccess { onDone("Report marked $status.") }
                .onFailure { onDone(it.message ?: "Update failed.") }
        }
    }

    fun saveSettings(
        announcement: String,
        maintenanceMode: Boolean,
        allowNewGroups: Boolean,
        allowPublicChannels: Boolean,
        maxUploadMb: Long,
        onDone: (String) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.savePlatformSettings(
                announcement = announcement,
                maintenanceMode = maintenanceMode,
                allowNewGroups = allowNewGroups,
                allowPublicChannels = allowPublicChannels,
                maxUploadMb = maxUploadMb
            ).onSuccess { onDone("Platform settings saved.") }
                .onFailure { onDone(it.message ?: "Failed to save settings.") }
        }
    }

    fun publishOfficialStatus(
        content: String,
        bgHex: String,
        officialCategory: String,
        statusType: String = "text",
        caption: String = "",
        mediaDataUrl: String = "",
        onComplete: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.publishOfficialStatus(
                content = content,
                bgHex = bgHex,
                officialCategory = officialCategory,
                statusType = statusType,
                caption = caption,
                mediaDataUrl = mediaDataUrl
            ).onSuccess {
                onComplete(true, "Official $statusType update published!")
            }.onFailure { err ->
                onComplete(false, err.message ?: "Failed to publish announcement")
            }
        }
    }

    fun publishOfficialAnnouncement(
        title: String,
        content: String,
        linkUrl: String,
        mediaDataUrl: String,
        category: String,
        adminName: String,
        bgHex: String,
        published: Boolean,
        pinned: Boolean = true,
        onComplete: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.publishOfficialAnnouncement(
                title = title,
                content = content,
                linkUrl = linkUrl,
                mediaDataUrl = mediaDataUrl,
                category = category,
                adminName = adminName,
                bgHex = bgHex,
                published = published,
                pinned = pinned
            ).onSuccess {
                onComplete(true, if (published) "Permanent announcement published!" else "Announcement saved as draft.")
            }.onFailure { err ->
                onComplete(false, err.message ?: "Failed to publish announcement")
            }
        }
    }

    fun updateOfficialAnnouncement(
        id: String,
        title: String,
        content: String,
        linkUrl: String,
        mediaDataUrl: String,
        category: String,
        adminName: String,
        bgHex: String,
        published: Boolean,
        pinned: Boolean = true,
        onComplete: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.updateOfficialAnnouncement(
                id = id,
                title = title,
                content = content,
                linkUrl = linkUrl,
                mediaDataUrl = mediaDataUrl,
                category = category,
                adminName = adminName,
                bgHex = bgHex,
                published = published,
                pinned = pinned
            ).onSuccess {
                onComplete(true, "Announcement updated!")
            }.onFailure { err ->
                onComplete(false, err.message ?: "Failed to update announcement")
            }
        }
    }

    fun setOfficialAnnouncementPublished(id: String, published: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.setOfficialAnnouncementPublished(id, published)
                .onSuccess { onDone(if (published) "Announcement published." else "Announcement unpublished.") }
                .onFailure { onDone(it.message ?: "Update failed.") }
        }
    }

    fun deleteOfficialAnnouncement(id: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.deleteOfficialAnnouncement(id)
                .onSuccess { onDone("Announcement deleted.") }
                .onFailure { onDone(it.message ?: "Delete failed.") }
        }
    }

    fun publishUpdateManifest(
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
        },
        onComplete: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.publishUpdateManifest(
                versionName = versionName,
                versionCode = versionCode,
                title = title,
                releaseDate = releaseDate,
                releaseNotes = releaseNotes,
                fullApkUrl = fullApkUrl,
                fullApkSha256 = fullApkSha256,
                fullApkSizeBytes = fullApkSizeBytes,
                isMandatory = isMandatory,
                published = published,
                authorName = authorName,
                buildNumber = buildNumber,
                minSupportedVersionCode = minSupportedVersionCode,
                bugFixes = bugFixes,
                updateType = updateType
            ).onSuccess {
                onComplete(
                    true,
                    if (published) "Smart Update v$versionName (Build $buildNumber) published!" else "Update v$versionName saved as draft."
                )
            }.onFailure { err ->
                onComplete(false, err.message ?: "Failed to save update manifest.")
            }
        }
    }

    fun setUpdateManifestPublished(published: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            adminRepo.setUpdateManifestPublished(published)
                .onSuccess { onDone(if (published) "Update published." else "Update unpublished.") }
                .onFailure { onDone(it.message ?: "Action failed.") }
        }
    }

    fun publishAdminNotification(
        title: String,
        message: String,
        kind: com.example.util.AdminNotificationKind,
        targetUid: String?,
        linkUrl: String,
        adminName: String,
        pinned: Boolean = false,
        onComplete: (Boolean, String, String?) -> Unit
    ) {
        viewModelScope.launch {
            adminRepo.publishAdminNotification(
                title = title,
                message = message,
                kind = kind,
                targetUid = targetUid,
                linkUrl = linkUrl,
                adminName = adminName,
                pinned = pinned
            ).onSuccess { docId ->
                val scopeLabel = if (targetUid.isNullOrBlank()) "all users" else "user $targetUid"
                onComplete(true, "Notification published for $scopeLabel.", docId)
            }.onFailure { err ->
                onComplete(false, err.message ?: "Failed to publish notification.", null)
            }
        }
    }
}
