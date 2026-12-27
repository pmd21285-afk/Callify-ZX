package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.OfficialAnnouncementPolicy
import com.example.util.CallifyUpdateManager
import com.example.util.OfficialUpdatesStore
import com.example.util.UpdateManifest
import com.example.util.UpdateNotificationPrefs
import com.example.util.UpdateState
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyPart1SmartUpdateAndAnnouncementTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val validSha = "a".repeat(64)
    private val validHttpsApk = "https://github.com/real-org/callify-zx/releases/download/v1.5.3/Callify_ZX.apk"

    @Before
    fun setUp() {
        UpdateNotificationPrefs.clearForTests(context)
    }

    @Test
    fun optionalPopupShownOncePerVersionWhileMandatoryAlwaysShown() {
        assertTrue(
            UpdateNotificationPrefs.shouldShowPopupForVersion(
                published = true,
                isMandatory = false,
                remoteVersionCode = 5,
                installedVersionCode = 4,
                dismissedOptionalVersionCode = 0
            )
        )
        UpdateNotificationPrefs.dismissOptionalVersion(context, 5)
        val optionalManifest = UpdateManifest(
            versionCode = 5,
            versionName = "1.5.3",
            title = "Optional",
            releaseDate = "2026-12-27",
            releaseNotes = listOf("Speed"),
            fullApkUrl = validHttpsApk,
            fullApkSha256 = validSha,
            fullApkSizeBytes = 10_000L,
            isMandatory = false,
            published = true
        )
        assertFalse(UpdateNotificationPrefs.shouldShowPopupForVersion(context, optionalManifest, 4))

        // Mandatory ignores "Later" dismissal
        val mandatoryManifest = optionalManifest.copy(isMandatory = true)
        assertTrue(UpdateNotificationPrefs.shouldShowPopupForVersion(context, mandatoryManifest, 4))

        // Unpublished never pops up even if mandatory
        val unpublishedManifest = mandatoryManifest.copy(published = false)
        assertFalse(UpdateNotificationPrefs.shouldShowPopupForVersion(context, unpublishedManifest, 4))

        // Downgrade or same version never pops up
        assertFalse(UpdateNotificationPrefs.shouldShowPopupForVersion(context, mandatoryManifest, 5))
        assertFalse(UpdateNotificationPrefs.shouldShowPopupForVersion(context, mandatoryManifest, 6))
    }

    @Test
    fun parseManifestSupportsPublishedFlagAndAuthorNameBackwardCompatibly() {
        val manager = CallifyUpdateManager(context, currentVersionCodeOverride = 4, currentVersionNameOverride = "1.5.2")

        val legacyMap = mapOf(
            "versionCode" to 5,
            "versionName" to "1.5.3",
            "fullApkUrl" to validHttpsApk,
            "fullApkSha256" to validSha,
            "fullApkSizeBytes" to 50_000_000L
        )
        val legacyParsed = manager.parseManifestMap(legacyMap)
        assertNotNull(legacyParsed)
        assertTrue(legacyParsed!!.published)
        assertEquals("", legacyParsed.authorName)

        val unpublishedMap = legacyMap + mapOf("published" to false, "authorName" to "Super Admin")
        val unpublishedParsed = manager.parseManifestMap(unpublishedMap)
        assertNotNull(unpublishedParsed)
        assertFalse(unpublishedParsed!!.published)
        assertEquals("Super Admin", unpublishedParsed.authorName)

        val badUrlMap = legacyMap + mapOf("fullApkUrl" to "http://insecure.host/app.apk")
        assertNull(manager.parseManifestMap(badUrlMap))
    }

    @Test
    fun unpublishedAndDowngradeManifestsDoNotPromptUpdate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)

        val unpublished = UpdateManifest(
            versionCode = 6,
            versionName = "1.6.0",
            title = "Draft",
            releaseDate = "2026-12-27",
            releaseNotes = emptyList(),
            fullApkUrl = validHttpsApk,
            fullApkSha256 = validSha,
            fullApkSizeBytes = 10_000L,
            isMandatory = true,
            published = false
        )
        val mgr1 = CallifyUpdateManager(
            context = context,
            manifestProvider = { unpublished },
            currentVersionCodeOverride = 4,
            currentVersionNameOverride = "1.5.2",
            dispatcher = dispatcher
        )
        mgr1.checkForUpdatesSuspend()
        assertTrue(mgr1.updateState.value is UpdateState.UpToDate)

        val older = unpublished.copy(versionCode = 3, versionName = "1.5.1", published = true)
        val mgr2 = CallifyUpdateManager(
            context = context,
            manifestProvider = { older },
            currentVersionCodeOverride = 4,
            currentVersionNameOverride = "1.5.2",
            dispatcher = dispatcher
        )
        mgr2.checkForUpdatesSuspend()
        assertTrue(mgr2.updateState.value is UpdateState.UpToDate)
    }

    @Test
    fun speedFormatterProducesReadableUnits() {
        val manager = CallifyUpdateManager(context, currentVersionCodeOverride = 4, currentVersionNameOverride = "1.5.2")
        assertEquals("", manager.formatSpeed(0L))
        assertEquals("512 B/s", manager.formatSpeed(512L))
        assertEquals("200 KB/s", manager.formatSpeed(200L * 1024L))
        assertEquals("2.5 MB/s", manager.formatSpeed((2.5 * 1024L * 1024L).toLong()))
    }

    @Test
    fun officialAnnouncementPolicyEnforcesSafeHttpsLinksAndMediaSize() {
        assertTrue(OfficialAnnouncementPolicy.isSafeHttpsLink(""))
        assertTrue(OfficialAnnouncementPolicy.isSafeHttpsLink("https://github.com/real-org/callify-zx"))
        assertFalse(OfficialAnnouncementPolicy.isSafeHttpsLink("http://insecure.example"))
        assertFalse(OfficialAnnouncementPolicy.isSafeHttpsLink("javascript:alert(1)"))

        assertNotNull(OfficialAnnouncementPolicy.validate("", "", "", ""))
        assertNotNull(OfficialAnnouncementPolicy.validate("Title", "Body", "http://bad.link", ""))
        assertNotNull(OfficialAnnouncementPolicy.validate("Title", "Body", "", "x".repeat(260_001)))
        assertNull(OfficialAnnouncementPolicy.validate("Release Notes", "Permanent message!", "https://github.com/real-org/callify-zx", ""))
    }

    @Test
    fun officialUpdatesStoreTracksSeenIdsPerUserWithoutMixing() {
        OfficialUpdatesStore.markSeen(context, "uid_alpha", "ann_1")
        assertTrue("ann_1" in OfficialUpdatesStore.getSeenIds(context, "uid_alpha"))
        assertFalse("ann_1" in OfficialUpdatesStore.getSeenIds(context, "uid_beta"))
    }
}
