package app.linkpoint.viewer.ui

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

class TransactionsAnalyticsLogicTest {

    private val utc: ZoneOffset = ZoneOffset.UTC
    private val nowMs: Long = ZonedDateTime.of(2026, 6, 15, 14, 0, 0, 0, ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()

    private fun notice(
        id: Long,
        direction: PaymentDirection,
        status: PaymentStatus,
        amount: Int,
        targetName: String,
        targetId: UUID? = UUID.randomUUID(),
        timestampMs: Long = nowMs,
    ): PaymentNotice = PaymentNotice(
        id = id,
        direction = direction,
        status = status,
        targetId = targetId,
        targetName = targetName,
        isResident = true,
        amount = amount,
        timestampMs = timestampMs,
    )

    @Test
    fun computeTodayAndRollingInflowRespectTimezoneAndExcludeFailedOrOutgoing() {
        val yesterdayMs = ZonedDateTime.of(2026, 6, 14, 23, 59, 59, 0, ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val fiveDaysAgoMs = nowMs - 5L * 86_400_000L
        val twentyDaysAgoMs = nowMs - 20L * 86_400_000L
        val fortyDaysAgoMs = nowMs - 40L * 86_400_000L

        val notices = listOf(
            notice(1L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 400, "Buyer.A", timestampMs = nowMs),
            notice(2L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 100, "Buyer.B", timestampMs = nowMs - 3_600_000L),
            notice(3L, PaymentDirection.INCOMING, PaymentStatus.FAILED, 999, "Failed.Buyer", timestampMs = nowMs),
            notice(4L, PaymentDirection.OUTGOING, PaymentStatus.CONFIRMED, 250, "Vendor.Out", timestampMs = nowMs),
            notice(5L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 300, "Buyer.Yesterday", timestampMs = yesterdayMs),
            notice(6L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 500, "Buyer.FiveDays", timestampMs = fiveDaysAgoMs),
            notice(7L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 700, "Buyer.TwentyDays", timestampMs = twentyDaysAgoMs),
            notice(8L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 1000, "Buyer.Old", timestampMs = fortyDaysAgoMs),
        )

        assertEquals(500, TransactionsLogic.computeTodayInflow(notices, nowMs, utc))
        assertEquals(1300, TransactionsLogic.computeRollingDaysInflow(notices, 7L, nowMs, utc))
        assertEquals(2000, TransactionsLogic.computeRollingDaysInflow(notices, 30L, nowMs, utc))
    }

    @Test
    fun computeNetCashflowAggregatesInflowOutflowAndNetAcrossAllWindows() {
        val threeDaysAgoMs = nowMs - 3L * 86_400_000L
        val fifteenDaysAgoMs = nowMs - 15L * 86_400_000L

        val notices = listOf(
            notice(1L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 600, "Buyer.Today", timestampMs = nowMs),
            notice(2L, PaymentDirection.OUTGOING, PaymentStatus.CONFIRMED, 200, "Shop.Today", timestampMs = nowMs),
            notice(3L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 400, "Buyer.3d", timestampMs = threeDaysAgoMs),
            notice(4L, PaymentDirection.OUTGOING, PaymentStatus.CONFIRMED, 900, "Shop.3d", timestampMs = threeDaysAgoMs),
            notice(5L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 1200, "Buyer.15d", timestampMs = fifteenDaysAgoMs),
            notice(6L, PaymentDirection.OUTGOING, PaymentStatus.CONFIRMED, 300, "Shop.15d", timestampMs = fifteenDaysAgoMs),
            notice(7L, PaymentDirection.INCOMING, PaymentStatus.FAILED, 5000, "Ignored.Failed", timestampMs = nowMs),
        )

        val today = TransactionsLogic.computeNetCashflow(notices, days = 1L, nowMs = nowMs, zoneId = utc)
        assertEquals(600, today.inflow)
        assertEquals(200, today.outflow)
        assertEquals(400, today.net)

        val sevenDay = TransactionsLogic.computeNetCashflow(notices, days = 7L, nowMs = nowMs, zoneId = utc)
        assertEquals(1000, sevenDay.inflow)
        assertEquals(1100, sevenDay.outflow)
        assertEquals(-100, sevenDay.net)

        val thirtyDay = TransactionsLogic.computeNetCashflow(notices, days = 30L, nowMs = nowMs, zoneId = utc)
        assertEquals(2200, thirtyDay.inflow)
        assertEquals(1400, thirtyDay.outflow)
        assertEquals(800, thirtyDay.net)
    }

    @Test
    fun computeTopPayersRanksByTotalInflowAndResolvesTiesAlphabetically() {
        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val caraId = UUID.randomUUID()
        val notices = listOf(
            notice(1L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 300, "Alice.Merchant", aliceId),
            notice(2L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 200, "Alice.Merchant", aliceId),
            notice(3L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 500, "Bob.Collector", bobId),
            notice(4L, PaymentDirection.INCOMING, PaymentStatus.RECEIVED, 800, "Cara.Whale", caraId),
            notice(5L, PaymentDirection.OUTGOING, PaymentStatus.CONFIRMED, 9999, "Outgoing.Vendor"),
            notice(6L, PaymentDirection.INCOMING, PaymentStatus.FAILED, 9999, "Failed.Payer"),
        )

        val top = TransactionsLogic.computeTopPayers(notices, limit = 5, locale = Locale.US)
        assertEquals(3, top.size)
        assertEquals("Cara.Whale", top[0].name)
        assertEquals(800, top[0].totalInflow)
        assertEquals(1, top[0].count)

        assertEquals("Alice.Merchant", top[1].name)
        assertEquals(500, top[1].totalInflow)
        assertEquals(2, top[1].count)

        assertEquals("Bob.Collector", top[2].name)
        assertEquals(500, top[2].totalInflow)
        assertEquals(1, top[2].count)
    }

    @Test
    fun formatAnalyticsSummaryTextProducesStructuredReadableSummary() {
        val today = NetCashflowSummary(inflow = 500, outflow = 200)
        val sevenDay = NetCashflowSummary(inflow = 1500, outflow = 1800)
        val thirtyDay = NetCashflowSummary(inflow = 4200, outflow = 2100)
        val topPayers = listOf(
            TopPayerTotal(name = "Cara.Whale", totalInflow = 2500, count = 3),
        )

        val formatted = TransactionsLogic.formatAnalyticsSummaryText(
            todayNet = today,
            sevenDayNet = sevenDay,
            thirtyDayNet = thirtyDay,
            topPayers = topPayers,
            locale = Locale.US,
            labels = TransactionsAnalyticsSummaryLabels(),
        )
        assertTrue(formatted.contains("L\$ Revenue & Spend Summary"))
        assertTrue(formatted.contains("Today:"))
        assertTrue(formatted.contains("7-Day:"))
        assertTrue(formatted.contains("30-Day:"))
        assertTrue(formatted.contains("Top Payers:"))
        assertTrue(formatted.contains("Cara.Whale"))
    }
}
