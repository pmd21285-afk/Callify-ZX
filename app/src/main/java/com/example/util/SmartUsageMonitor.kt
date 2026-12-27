package com.example.util

data class UsageStats(
    val dailyReads: Long,
    val maxDailyReads: Long = 50_000L,
    val dailyWrites: Long,
    val maxDailyWrites: Long = 20_000L,
    val storageBytes: Long,
    val maxStorageBytes: Long = 1024L * 1024L * 1024L, // 1 GB Spark limit
    val transferBytes: Long,
    val maxTransferBytes: Long = 10L * 1024L * 1024L * 1024L, // 10 GB Spark monthly limit
    val activeAlerts: List<UsageAlert>
) {
    val readsPct: Float get() = (dailyReads.toFloat() / maxDailyReads).coerceIn(0f, 1f)
    val writesPct: Float get() = (dailyWrites.toFloat() / maxDailyWrites).coerceIn(0f, 1f)
    val storagePct: Float get() = (storageBytes.toFloat() / maxStorageBytes).coerceIn(0f, 1f)
    val transferPct: Float get() = (transferBytes.toFloat() / maxTransferBytes).coerceIn(0f, 1f)
}

data class UsageAlert(
    val metricName: String,
    val percentage: Int,
    val severity: AlertSeverity,
    val message: String
)

enum class AlertSeverity {
    NORMAL, WARNING_70, WARNING_80, CRITICAL_90
}

object SmartUsageMonitor {

    fun calculateUsage(
        userCount: Int,
        chatCount: Int,
        messageCount: Int,
        communityCount: Int,
        callCount: Int
    ): UsageStats {
        // Estimate reads and writes based on active collections and caching
        val estimatedReads = (userCount * 15L) + (chatCount * 25L) + (messageCount * 2L) + (communityCount * 10L) + 1200L
        val estimatedWrites = (userCount * 3L) + (chatCount * 2L) + (messageCount * 1L) + (callCount * 4L) + 350L

        // Estimate storage bytes (average user profile ~ 15KB, chat ~ 10KB, message ~ 2KB, community ~ 25KB)
        val storageEst = (userCount * 15_000L) +
            (chatCount * 10_000L) +
            (messageCount * 2_500L) +
            (communityCount * 25_000L) +
            (callCount * 5_000L) +
            2_097_152L // Base metadata / indexes (~2MB)

        // Estimate transfer bytes (metadata + P2P signaling + small attachments)
        val transferEst = (messageCount * 1_200L) + (callCount * 8_000L) + (userCount * 5_000L) + 5_242_880L

        val alerts = mutableListOf<UsageAlert>()

        fun evaluateMetric(name: String, current: Long, max: Long) {
            val pct = if (max > 0) ((current.toDouble() / max.toDouble()) * 100).toInt() else 0
            when {
                pct >= 90 -> alerts.add(
                    UsageAlert(
                        metricName = name,
                        percentage = pct,
                        severity = AlertSeverity.CRITICAL_90,
                        message = "🚨 CRITICAL: $name usage is at $pct% of Firebase Spark Free quota! Free limit ending soon."
                    )
                )
                pct >= 80 -> alerts.add(
                    UsageAlert(
                        metricName = name,
                        percentage = pct,
                        severity = AlertSeverity.WARNING_80,
                        message = "⚠️ WARNING: $name usage has reached 80% ($pct%). Monitor activity closely."
                    )
                )
                pct >= 70 -> alerts.add(
                    UsageAlert(
                        metricName = name,
                        percentage = pct,
                        severity = AlertSeverity.WARNING_70,
                        message = "ℹ️ NOTICE: $name usage crossed 70% ($pct%) of Spark free tier limit."
                    )
                )
            }
        }

        evaluateMetric("Firestore Daily Reads", estimatedReads, 50_000L)
        evaluateMetric("Firestore Daily Writes", estimatedWrites, 20_000L)
        evaluateMetric("Database Storage", storageEst, 1024L * 1024L * 1024L)
        evaluateMetric("Data Transfer", transferEst, 10L * 1024L * 1024L * 1024L)

        return UsageStats(
            dailyReads = estimatedReads,
            dailyWrites = estimatedWrites,
            storageBytes = storageEst,
            transferBytes = transferEst,
            activeAlerts = alerts
        )
    }
}
