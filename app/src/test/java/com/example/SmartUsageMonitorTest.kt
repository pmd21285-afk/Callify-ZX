package com.example

import com.example.util.AlertSeverity
import com.example.util.SmartUsageMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartUsageMonitorTest {

    @Test
    fun testUsageCalculationAndSparkQuotasBelowThresholdProducesNoAlerts() {
        val stats = SmartUsageMonitor.calculateUsage(
            userCount = 10,
            chatCount = 5,
            messageCount = 100,
            communityCount = 2,
            callCount = 3
        )

        assertTrue(stats.dailyReads > 0)
        assertTrue(stats.dailyWrites > 0)
        assertTrue(stats.storageBytes > 0)
        assertTrue(stats.transferBytes > 0)
        assertEquals(50_000L, stats.maxDailyReads)
        assertEquals(20_000L, stats.maxDailyWrites)
        assertEquals(1024L * 1024L * 1024L, stats.maxStorageBytes)
        assertEquals(10L * 1024L * 1024L * 1024L, stats.maxTransferBytes)
        assertTrue(stats.readsPct >= 0f && stats.readsPct < 0.70f)
        assertTrue(stats.writesPct >= 0f && stats.writesPct < 0.70f)
        assertTrue("Expected no alerts below 70% threshold", stats.activeAlerts.isEmpty())
    }

    @Test
    fun testAlertThresholds70Percent80PercentAnd90Percent() {
        // 71% reads (~35,700 / 50,000), writes well below 70% -> WARNING_70
        val stats70 = SmartUsageMonitor.calculateUsage(
            userCount = 2300,
            chatCount = 0,
            messageCount = 0,
            communityCount = 0,
            callCount = 0
        )
        val readsAlert70 = stats70.activeAlerts.firstOrNull { it.metricName == "Firestore Daily Reads" }
        assertTrue("Expected 70% warning alert", readsAlert70?.severity == AlertSeverity.WARNING_70)
        assertTrue(readsAlert70!!.percentage in 70..79)

        // 80% reads (~40,200 / 50,000) -> WARNING_80
        val stats80 = SmartUsageMonitor.calculateUsage(
            userCount = 2600,
            chatCount = 0,
            messageCount = 0,
            communityCount = 0,
            callCount = 0
        )
        val readsAlert80 = stats80.activeAlerts.firstOrNull { it.metricName == "Firestore Daily Reads" }
        assertTrue("Expected 80% warning alert", readsAlert80?.severity == AlertSeverity.WARNING_80)
        assertTrue(readsAlert80!!.percentage in 80..89)

        // 92% reads (~46,200 / 50,000) -> CRITICAL_90
        val stats90 = SmartUsageMonitor.calculateUsage(
            userCount = 3000,
            chatCount = 0,
            messageCount = 0,
            communityCount = 0,
            callCount = 0
        )
        val readsAlert90 = stats90.activeAlerts.firstOrNull { it.metricName == "Firestore Daily Reads" }
        assertTrue("Expected 90% critical alert", readsAlert90?.severity == AlertSeverity.CRITICAL_90)
        assertTrue(readsAlert90!!.percentage >= 90)
    }

    @Test
    fun testAlertThresholdsWhenExceedingAllSparkQuotas() {
        val stats = SmartUsageMonitor.calculateUsage(
            userCount = 4000,
            chatCount = 1500,
            messageCount = 25000,
            communityCount = 100,
            callCount = 500
        )

        assertTrue(
            "Expected critical alert when exceeding Spark daily read/write quotas",
            stats.activeAlerts.any { it.severity == AlertSeverity.CRITICAL_90 }
        )
    }
}
