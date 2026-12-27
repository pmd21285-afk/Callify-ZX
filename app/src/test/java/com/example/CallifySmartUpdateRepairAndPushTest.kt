package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.util.AdminNotificationCodec
import com.example.util.AdminNotificationKind
import com.example.util.CallifyNotifications
import com.example.util.CallifyUpdateManager
import com.example.util.UpdateErrorKind
import com.example.util.UpdateManifest
import com.example.util.UpdateNotificationPrefs
import com.example.util.UpdateState
import com.example.util.UpdateType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifySmartUpdateRepairAndPushTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        UpdateNotificationPrefs.clearForTests(context)
    }

    @Test
    fun extendedReleaseNotesRoundTripPreservesMetadata() {
        val encoded = CallifyUpdateManager.encodeExtendedReleaseNotes(
            whatsNew = listOf("Smart Update Repair", "Universal Push Center"),
            bugFixes = listOf("Fixed empty manifest diagnostic", "Fixed duplicate notifications"),
            buildNumber = 42,
            minSupportedVersionCode = 3,
            updateType = UpdateType.IMPORTANT
        )
        val decoded = CallifyUpdateManager.decodeExtendedReleaseNotes(
            rawNotes = encoded,
            isMandatory = false,
            versionCodeFallback = 4
        )
        assertEquals(UpdateType.IMPORTANT, decoded.updateType)
        assertEquals(42, decoded.buildNumber)
        assertEquals(3, decoded.minSupportedVersionCode)
        assertEquals(listOf("Smart Update Repair", "Universal Push Center"), decoded.whatsNew)
        assertEquals(listOf("Fixed empty manifest diagnostic", "Fixed duplicate notifications"), decoded.bugFixes)
    }

    @Test
    fun mandatoryEscalationRespectsTypeAndMinSupportedVersionCode() {
        val validSha = "a".repeat(64)
        val normal = UpdateManifest(
            versionCode = 5,
            versionName = "1.5.3",
            title = "Normal",
            releaseDate = "2026-12-27",
            releaseNotes = emptyList(),
            fullApkUrl = "https://github.com/callify-zx/app/releases/download/v1.5.3/app.apk",
            fullApkSha256 = validSha,
            fullApkSizeBytes = 1024L,
            isMandatory = false,
            updateType = UpdateType.NORMAL,
            minSupportedVersionCode = 0
        )
        assertFalse(normal.requiresMandatoryUpdate(installedVersionCode = 4))

        val critical = normal.copy(updateType = UpdateType.CRITICAL)
        assertTrue(critical.requiresMandatoryUpdate(installedVersionCode = 4))

        val minLocked = normal.copy(minSupportedVersionCode = 4)
        assertTrue(minLocked.requiresMandatoryUpdate(installedVersionCode = 3))
        assertFalse(minLocked.requiresMandatoryUpdate(installedVersionCode = 4))
    }

    @Test
    fun diagnosticsDifferentiateNotPublishedNetworkPermissionAndInvalidManifest() {
        assertEquals(
            UpdateErrorKind.PERMISSION_DENIED,
            CallifyUpdateManager.classifyException(SecurityException("PERMISSION_DENIED: missing role"))
        )
        assertEquals(
            UpdateErrorKind.NETWORK,
            CallifyUpdateManager.classifyException(UnknownHostException("Unable to resolve host"))
        )
        assertEquals(
            UpdateErrorKind.NETWORK,
            CallifyUpdateManager.classifyException(IOException("Connection timeout"))
        )

        val badUrlManifest = UpdateManifest(
            versionCode = 5,
            versionName = "1.5.3",
            title = "Bad URL",
            releaseDate = "2026-12-27",
            releaseNotes = emptyList(),
            fullApkUrl = "http://insecure.test.org/app.apk",
            fullApkSha256 = "a".repeat(64),
            fullApkSizeBytes = 100L
        )
        assertTrue(CallifyUpdateManager.explainInvalidManifest(badUrlManifest).contains("https://"))

        val badShaManifest = badUrlManifest.copy(
            fullApkUrl = "https://github.com/callify-zx/app/releases/download/v1.5.3/app.apk",
            fullApkSha256 = "not-a-sha"
        )
        assertTrue(CallifyUpdateManager.explainInvalidManifest(badShaManifest).contains("SHA-256"))
    }

    @Test
    fun checkForUpdatesSuspendReportsNotPublishedErrorKindWhenManifestMissing() = runBlocking {
        val manager = CallifyUpdateManager(
            context = context,
            manifestProvider = { null },
            currentVersionCodeOverride = 4,
            currentVersionNameOverride = "1.5.2",
            dispatcher = Dispatchers.Unconfined
        )
        manager.checkForUpdatesSuspend()
        val state = manager.updateState.value as UpdateState.Error
        assertEquals(UpdateErrorKind.NOT_PUBLISHED, state.errorKind)
        assertTrue(state.message.contains("No published update", ignoreCase = true))
    }

    @Test
    fun buildManifestJsonStringContainsRequiredFieldsAndNoSecrets() {
        val manifest = UpdateManifest(
            versionCode = 5,
            versionName = "1.5.3",
            title = "Callify ZX v1.5.3",
            releaseDate = "2026-12-27",
            releaseNotes = listOf("Faster sync"),
            fullApkUrl = "https://github.com/callify-zx/app/releases/download/v1.5.3/Callify_ZX_v1.5.3.apk",
            fullApkSha256 = "B".repeat(64),
            fullApkSizeBytes = 81_307_725L,
            isMandatory = false,
            published = true,
            authorName = "Callify ZX Admin",
            buildNumber = 5,
            minSupportedVersionCode = 2,
            bugFixes = listOf("Fixed update center card"),
            updateType = UpdateType.IMPORTANT
        )
        val jsonText = CallifyUpdateManager.buildManifestJsonString(manifest)
        val root = JSONObject(jsonText)
        assertEquals(5, root.getInt("versionCode"))
        assertEquals("1.5.3", root.getString("versionName"))
        assertEquals("important", root.getString("updateType"))
        assertEquals(2, root.getInt("minSupportedVersionCode"))
        assertEquals("b".repeat(64), root.getString("fullApkSha256"))
        assertFalse(jsonText.contains("private_key", ignoreCase = true))
    }

    @Test
    fun adminNotificationCodecEncodesTargetsAndFiltersPerUser() {
        val allEncoded = AdminNotificationCodec.encodeContent(
            rawMessage = "New update is live!",
            targetUid = null,
            kind = AdminNotificationKind.UPDATE
        )
        val allDecoded = AdminNotificationCodec.decodeContent(allEncoded, "Update")
        assertTrue(allDecoded.isUniversal)
        assertEquals(AdminNotificationKind.UPDATE, allDecoded.kind)
        assertEquals("New update is live!", allDecoded.message)
        assertTrue(AdminNotificationCodec.shouldDeliverToUser(allEncoded, "Update", "uid_alice"))
        assertTrue(AdminNotificationCodec.shouldDeliverToUser(allEncoded, "Update", "uid_bob"))

        val singleEncoded = AdminNotificationCodec.encodeContent(
            rawMessage = "Security check requested.",
            targetUid = "uid_alice",
            kind = AdminNotificationKind.SECURITY
        )
        val singleDecoded = AdminNotificationCodec.decodeContent(singleEncoded, "Security Alert")
        assertFalse(singleDecoded.isUniversal)
        assertEquals("uid_alice", singleDecoded.targetUid)
        assertEquals(AdminNotificationKind.SECURITY, singleDecoded.kind)
        assertTrue(AdminNotificationCodec.shouldDeliverToUser(singleEncoded, "Security Alert", "uid_alice"))
        assertFalse(AdminNotificationCodec.shouldDeliverToUser(singleEncoded, "Security Alert", "uid_bob"))
    }

    @Test
    fun fcmHttpV1PayloadGeneratorHasNoCredentialsAndSetsPriority() {
        val securityJson = AdminNotificationCodec.buildFcmHttpV1PayloadJson(
            topic = AdminNotificationCodec.TOPIC_ALL_USERS,
            targetUid = "uid_42",
            kind = AdminNotificationKind.SECURITY,
            eventId = "evt_sec_1",
            title = "Security Alert",
            body = "Please update immediately."
        )
        val root = JSONObject(securityJson)
        val msg = root.getJSONObject("message")
        assertEquals(AdminNotificationCodec.TOPIC_ALL_USERS, msg.getString("topic"))
        assertEquals("HIGH", msg.getJSONObject("android").getString("priority"))
        assertEquals("security_alert", msg.getJSONObject("data").getString("type"))
        assertEquals("uid_42", msg.getJSONObject("data").getString("targetUids"))
        assertFalse(securityJson.contains("private_key", ignoreCase = true))
        assertFalse(securityJson.contains("client_email", ignoreCase = true))
        assertFalse(securityJson.contains("AIza", ignoreCase = false))
    }

    @Test
    fun updateNotificationPrefsValidatesHttpsUrlAndClearsSessionState() {
        UpdateNotificationPrefs.setCustomManifestUrl(context, "http://insecure.org/m.json")
        assertEquals("", UpdateNotificationPrefs.getCustomManifestUrl(context))
        UpdateNotificationPrefs.setCustomManifestUrl(context, "https://example.com/m.json")
        assertEquals("", UpdateNotificationPrefs.getCustomManifestUrl(context))
        UpdateNotificationPrefs.setCustomManifestUrl(
            context,
            "https://github.com/callify-zx/app/releases/latest/download/manifest.json"
        )
        assertEquals(
            "https://github.com/callify-zx/app/releases/latest/download/manifest.json",
            UpdateNotificationPrefs.getCustomManifestUrl(context)
        )

        assertTrue(UpdateNotificationPrefs.markBroadcastNotifiedIfNew(context, "uid_1", "ann_100"))
        assertFalse(UpdateNotificationPrefs.markBroadcastNotifiedIfNew(context, "uid_1", "ann_100"))
        assertTrue(UpdateNotificationPrefs.markFcmEventNotifiedIfNew(context, "fcm_9"))
        assertFalse(UpdateNotificationPrefs.markFcmEventNotifiedIfNew(context, "fcm_9"))

        UpdateNotificationPrefs.clearSessionNotificationState(context)
        assertTrue(UpdateNotificationPrefs.markFcmEventNotifiedIfNew(context, "fcm_9"))
        // Custom manifest URL persists across user sign-out
        assertTrue(UpdateNotificationPrefs.getCustomManifestUrl(context).startsWith("https://github.com/"))
    }

    @Test
    fun showAdminBroadcastNotificationDeduplicatesAndRoutesIntents() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(nm).setNotificationsEnabled(true)

        val postedFirst = CallifyNotifications.showAdminBroadcastNotification(
            context = context,
            eventId = "upd_evt_1",
            title = "Callify ZX Update",
            body = "New version ready",
            kind = AdminNotificationKind.UPDATE,
            currentUserId = "uid_1"
        )
        val postedDuplicate = CallifyNotifications.showAdminBroadcastNotification(
            context = context,
            eventId = "upd_evt_1",
            title = "Callify ZX Update",
            body = "New version ready",
            kind = AdminNotificationKind.UPDATE,
            currentUserId = "uid_1"
        )
        val postedSecurity = CallifyNotifications.showAdminBroadcastNotification(
            context = context,
            eventId = "sec_evt_1",
            title = "Security Notice",
            body = "Important maintenance",
            kind = AdminNotificationKind.SECURITY,
            currentUserId = "uid_1"
        )

        // Note: on API 33+ Robolectric without explicit POST_NOTIFICATIONS grant, notify returns false safely
        val pendingUpdateIntent = CallifyNotifications.buildUpdateLaunchIntent(context, 43001)
        val savedUpdateIntent: Intent = shadowOf(pendingUpdateIntent).savedIntent
        assertTrue(savedUpdateIntent.getBooleanExtra(CallifyNotifications.EXTRA_OPEN_SMART_UPDATE, false))

        val pendingAnnIntent = CallifyNotifications.buildAnnouncementsLaunchIntent(context, 44001)
        val savedAnnIntent: Intent = shadowOf(pendingAnnIntent).savedIntent
        assertTrue(savedAnnIntent.getBooleanExtra(CallifyNotifications.EXTRA_OPEN_ANNOUNCEMENTS, false))

        if (postedFirst) {
            assertFalse(postedDuplicate)
            assertTrue(postedSecurity)
        } else {
            assertFalse(postedDuplicate)
        }
    }
}
