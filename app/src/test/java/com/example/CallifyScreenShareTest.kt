package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.ActiveCallSessionManager
import com.example.util.CallForegroundService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CallifyScreenShareTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ActiveCallSessionManager.endAndRelease(context)
    }

    @Test
    fun testStartScreenShareWithoutActiveSessionReturnsFalseSafely() {
        var callbackResult: Boolean? = null
        ActiveCallSessionManager.startScreenShareAsync(context, Intent()) { ok ->
            callbackResult = ok
        }
        assertFalse("Must refuse screen share when no call session is active", callbackResult ?: true)
        assertFalse(ActiveCallSessionManager.state.value.isScreenSharing)
    }

    @Test
    fun testStopScreenShareResetsScreenShareAndCameraStateWhenNoCameraActive() {
        ActiveCallSessionManager.stopScreenShare(context)
        val state = ActiveCallSessionManager.state.value
        assertFalse(state.isScreenSharing)
        assertFalse(state.isCameraOn)
        assertFalse(CallForegroundService.mediaProjectionFgsReady.value)
    }

    @Test
    fun testManifestDeclaresMediaProjectionForegroundServicePermission() {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_SERVICES
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "Manifest must declare FOREGROUND_SERVICE_MEDIA_PROJECTION for Android 14+ screen sharing",
            perms.contains(android.Manifest.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION)
        )
        val callService = pkgInfo.services?.firstOrNull {
            it.name.endsWith("CallForegroundService")
        }
        assertTrue("CallForegroundService must be registered in manifest", callService != null)
    }
}
