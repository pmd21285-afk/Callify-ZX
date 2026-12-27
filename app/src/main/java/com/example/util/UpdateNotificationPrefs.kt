package com.example.util

import android.content.Context

/**
 * Local preference store for Callify Smart Update notifications and in-app popups.
 * Prevents duplicate alerts/popups for the same optional versionCode, persists the user's
 * ON/OFF notification toggle, and tracks the last update check timestamp.
 */
object UpdateNotificationPrefs {
    private const val PREFS_NAME = "callify_update_prefs"
    private const val KEY_NOTIFICATIONS_ENABLED = "update_notifications_enabled"
    private const val KEY_LAST_NOTIFIED_VERSION_CODE = "last_notified_version_code"
    private const val KEY_DISMISSED_OPTIONAL_VERSION_CODE = "dismissed_optional_version_code"
    private const val KEY_LAST_CHECKED_AT_MS = "last_checked_at_ms"
    private const val KEY_CUSTOM_MANIFEST_URL = "custom_manifest_url"
    private const val KEY_NOTIFIED_BROADCAST_PREFIX = "notified_broadcasts_"
    private const val KEY_NOTIFIED_FCM_IDS = "notified_fcm_event_ids"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isUpdateNotificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTIFICATIONS_ENABLED, true)

    fun setUpdateNotificationsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, enabled).apply()
    }

    fun getCustomManifestUrl(context: Context): String =
        prefs(context).getString(KEY_CUSTOM_MANIFEST_URL, "").orEmpty().trim()

    fun setCustomManifestUrl(context: Context, url: String) {
        val clean = url.trim()
        if (clean.isEmpty() || CallifyUpdateManager.isValidHttpsReleaseUrl(clean)) {
            prefs(context).edit().putString(KEY_CUSTOM_MANIFEST_URL, clean).apply()
        }
    }

    fun markBroadcastNotifiedIfNew(context: Context, userId: String, eventId: String): Boolean {
        val cleanId = eventId.trim()
        if (cleanId.isEmpty()) return true
        val key = "$KEY_NOTIFIED_BROADCAST_PREFIX${userId.ifBlank { "anon" }}"
        val current = prefs(context).getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (cleanId in current) return false
        current.add(cleanId)
        val trimmed = if (current.size > 150) current.toList().takeLast(150).toSet() else current
        prefs(context).edit().putStringSet(key, trimmed).commit()
        return true
    }

    fun markFcmEventNotifiedIfNew(context: Context, eventId: String): Boolean {
        val cleanId = eventId.trim()
        if (cleanId.isEmpty()) return true
        val current = prefs(context).getStringSet(KEY_NOTIFIED_FCM_IDS, emptySet()).orEmpty().toMutableSet()
        if (cleanId in current) return false
        current.add(cleanId)
        val trimmed = if (current.size > 200) current.toList().takeLast(200).toSet() else current
        prefs(context).edit().putStringSet(KEY_NOTIFIED_FCM_IDS, trimmed).commit()
        return true
    }

    fun clearSessionNotificationState(context: Context) {
        prefs(context).edit()
            .remove(KEY_NOTIFIED_FCM_IDS)
            .apply()
    }

    fun getLastNotifiedVersionCode(context: Context): Int =
        prefs(context).getInt(KEY_LAST_NOTIFIED_VERSION_CODE, 0)

    fun markVersionNotified(context: Context, versionCode: Int) {
        if (versionCode <= 0) return
        val current = getLastNotifiedVersionCode(context)
        if (versionCode > current) {
            prefs(context).edit().putInt(KEY_LAST_NOTIFIED_VERSION_CODE, versionCode).apply()
        }
    }

    fun getDismissedOptionalVersionCode(context: Context): Int =
        prefs(context).getInt(KEY_DISMISSED_OPTIONAL_VERSION_CODE, 0)

    fun dismissOptionalVersion(context: Context, versionCode: Int) {
        if (versionCode <= 0) return
        val current = getDismissedOptionalVersionCode(context)
        if (versionCode > current) {
            prefs(context).edit().putInt(KEY_DISMISSED_OPTIONAL_VERSION_CODE, versionCode).apply()
        }
    }

    /**
     * Pure helper deciding whether an in-app update popup should automatically open.
     * - Unpublished or non-newer versions never pop up.
     * - Mandatory updates always pop up until installed.
     * - Optional updates pop up at most once per versionCode (respects "Later").
     */
    fun shouldShowPopupForVersion(
        published: Boolean,
        isMandatory: Boolean,
        remoteVersionCode: Int,
        installedVersionCode: Int,
        dismissedOptionalVersionCode: Int
    ): Boolean {
        if (!published) return false
        if (remoteVersionCode <= installedVersionCode) return false
        if (isMandatory) return true
        return remoteVersionCode > dismissedOptionalVersionCode
    }

    fun shouldShowPopupForVersion(
        context: Context,
        manifest: UpdateManifest,
        installedVersionCode: Int
    ): Boolean = shouldShowPopupForVersion(
        published = manifest.published,
        isMandatory = manifest.requiresMandatoryUpdate(installedVersionCode),
        remoteVersionCode = manifest.versionCode,
        installedVersionCode = installedVersionCode,
        dismissedOptionalVersionCode = getDismissedOptionalVersionCode(context)
    )

    /**
     * Pure helper deciding whether an update notification should be displayed.
     * Guarantees no duplicate alerts for the same version and honors the user toggle.
     */
    fun shouldNotifyForVersion(
        notificationsEnabled: Boolean,
        remoteVersionCode: Int,
        installedVersionCode: Int,
        lastNotifiedVersionCode: Int
    ): Boolean {
        if (!notificationsEnabled) return false
        if (remoteVersionCode <= installedVersionCode) return false
        return remoteVersionCode > lastNotifiedVersionCode
    }

    fun shouldNotifyForVersion(
        context: Context,
        remoteVersionCode: Int,
        installedVersionCode: Int
    ): Boolean {
        return shouldNotifyForVersion(
            notificationsEnabled = isUpdateNotificationsEnabled(context),
            remoteVersionCode = remoteVersionCode,
            installedVersionCode = installedVersionCode,
            lastNotifiedVersionCode = getLastNotifiedVersionCode(context)
        )
    }

    fun getLastCheckedAtMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECKED_AT_MS, 0L)

    fun setLastCheckedAtMs(context: Context, timestampMs: Long) {
        prefs(context).edit().putLong(KEY_LAST_CHECKED_AT_MS, timestampMs).apply()
    }

    fun clearForTests(context: Context) {
        prefs(context).edit().clear().commit()
    }
}
