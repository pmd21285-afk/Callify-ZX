package com.example.util

import org.json.JSONObject
import java.util.Locale

enum class AdminNotificationKind(
    val wireType: String,
    val label: String,
    val category: String,
    val defaultBgHex: String,
    val isHighPriority: Boolean
) {
    UPDATE(
        wireType = "update_announcement",
        label = "Update Announcement",
        category = "Update",
        defaultBgHex = "#1E293B",
        isHighPriority = false
    ),
    FEATURE(
        wireType = "feature_announcement",
        label = "New Feature",
        category = "Feature",
        defaultBgHex = "#064E3B",
        isHighPriority = false
    ),
    MAINTENANCE(
        wireType = "maintenance",
        label = "Maintenance",
        category = "Maintenance",
        defaultBgHex = "#78350F",
        isHighPriority = true
    ),
    SECURITY(
        wireType = "security_alert",
        label = "Security Alert",
        category = "Security Alert",
        defaultBgHex = "#7F1D1D",
        isHighPriority = true
    );

    companion object {
        fun fromCategoryOrWire(raw: String?): AdminNotificationKind {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                clean.contains("security") -> SECURITY
                clean.contains("maint") -> MAINTENANCE
                clean.contains("feature") -> FEATURE
                clean.contains("update") -> UPDATE
                else -> UPDATE
            }
        }
    }
}

data class DecodedAdminNotification(
    val targetUid: String?,
    val kind: AdminNotificationKind,
    val message: String
) {
    val isUniversal: Boolean get() = targetUid.isNullOrBlank()
}

/**
 * Pure Spark-compatible codec for universal & targeted Admin notifications.
 * Stores optional `[TARGET:ALL]` / `[TARGET:<uid>]` and `[TYPE:<wire>]` headers inside
 * `official_announcements.content` so existing `firestore.rules` remain 100% untouched.
 *
 * ZERO server keys or Firebase Admin credentials are ever stored in this client helper.
 */
object AdminNotificationCodec {
    private const val PREFIX_TARGET = "[TARGET:"
    private const val PREFIX_TYPE = "[TYPE:"
    const val TOPIC_ALL_USERS = "callify_all_users"
    const val TOPIC_UPDATES = "callify_updates"

    fun encodeContent(
        rawMessage: String,
        targetUid: String?,
        kind: AdminNotificationKind
    ): String {
        val cleanTarget = targetUid?.trim().orEmpty().replace("]", "").take(128)
        val headerTarget = if (cleanTarget.isBlank() || cleanTarget.equals("ALL", ignoreCase = true)) {
            "${PREFIX_TARGET}ALL]"
        } else {
            "${PREFIX_TARGET}$cleanTarget]"
        }
        val headerType = "${PREFIX_TYPE}${kind.name}]"
        val cleanBody = rawMessage.trim()
        return "$headerTarget $headerType\n$cleanBody".take(1000)
    }

    fun decodeContent(rawContent: String, categoryFallback: String = ""): DecodedAdminNotification {
        val trimmed = rawContent.trim()
        var targetUid: String? = null
        var kind: AdminNotificationKind? = null

        val lines = trimmed.lines()
        val firstLine = lines.firstOrNull().orEmpty().trim()
        val hasHeader = firstLine.startsWith(PREFIX_TARGET) || firstLine.startsWith(PREFIX_TYPE)

        val messageBody = if (hasHeader) {
            val targetRegex = Regex("""\[TARGET:([^\]]+)\]""")
            val typeRegex = Regex("""\[TYPE:([^\]]+)\]""")
            targetRegex.find(firstLine)?.groupValues?.getOrNull(1)?.trim()?.let { rawTarget ->
                if (!rawTarget.equals("ALL", ignoreCase = true) && rawTarget.isNotBlank()) {
                    targetUid = rawTarget
                }
            }
            typeRegex.find(firstLine)?.groupValues?.getOrNull(1)?.trim()?.let { rawType ->
                kind = AdminNotificationKind.entries.firstOrNull {
                    it.name.equals(rawType, ignoreCase = true) ||
                        it.wireType.equals(rawType, ignoreCase = true)
                }
            }
            lines.drop(1).joinToString("\n").trim()
        } else {
            trimmed
        }

        return DecodedAdminNotification(
            targetUid = targetUid,
            kind = kind ?: AdminNotificationKind.fromCategoryOrWire(categoryFallback),
            message = messageBody
        )
    }

    fun shouldDeliverToUser(
        rawContent: String,
        category: String,
        currentUserId: String
    ): Boolean {
        if (currentUserId.isBlank()) return false
        val decoded = decodeContent(rawContent, category)
        return decoded.isUniversal || decoded.targetUid == currentUserId
    }

    /**
     * Generates an FCM HTTP v1 request body for free manual/CI dispatch via GitHub Actions.
     * Contains NO service-account keys, OAuth tokens, or secrets.
     */
    fun buildFcmHttpV1PayloadJson(
        topic: String? = TOPIC_ALL_USERS,
        targetDeviceToken: String? = null,
        targetUid: String? = null,
        kind: AdminNotificationKind,
        eventId: String,
        title: String,
        body: String,
        versionCode: Int = 0,
        versionName: String = ""
    ): String {
        val messageObj = JSONObject()
        val cleanToken = targetDeviceToken?.trim().orEmpty()
        if (cleanToken.isNotBlank()) {
            messageObj.put("token", cleanToken)
        } else {
            val cleanTopic = topic?.trim()?.takeIf { it.isNotBlank() }
                ?: if (kind == AdminNotificationKind.UPDATE) TOPIC_UPDATES else TOPIC_ALL_USERS
            messageObj.put("topic", cleanTopic)
        }

        val dataObj = JSONObject()
        dataObj.put("type", if (kind == AdminNotificationKind.UPDATE && versionCode > 0) "app_update" else kind.wireType)
        dataObj.put("eventId", eventId.trim().ifBlank { "evt_${System.currentTimeMillis()}" })
        dataObj.put("title", title.trim().take(100))
        dataObj.put("body", body.trim().take(500))
        if (!targetUid.isNullOrBlank()) {
            dataObj.put("targetUids", targetUid.trim())
        }
        if (versionCode > 0) {
            dataObj.put("versionCode", versionCode.toString())
        }
        if (versionName.isNotBlank()) {
            dataObj.put("versionName", versionName.trim())
        }
        messageObj.put("data", dataObj)

        val androidObj = JSONObject()
        androidObj.put("priority", if (kind.isHighPriority) "HIGH" else "NORMAL")
        messageObj.put("android", androidObj)

        return JSONObject().put("message", messageObj).toString(2)
    }
}
