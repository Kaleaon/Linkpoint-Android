package app.linkpoint.core

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.core.model.RentalNoticeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

class RentalNoticeParserTest {

    @Test
    fun parsesCasperLetRenewalReceiptWithRelativeDurationAndSlurl() {
        val nowMs = Instant.parse("2026-08-01T12:00:00Z").toEpochMilli()
        val boxId = UUID.randomUUID()
        val signal = RentalNoticeParser.parseObjectMessage(
            senderId = boxId,
            senderName = "CasperLet Rental Box #12",
            text = "Thank you for your payment of L$750! Your rental is paid for 2 weeks 3 days at " +
                "https://maps.secondlife.com/secondlife/Coral%20Bay/128/64/25.",
            source = RentalDetectionSource.OBJECT_IM,
            currentRegionName = "Fallback",
            nowMs = nowMs,
        )

        assertNotNull(signal)
        val parsed = requireNotNull(signal)
        assertEquals(RentalDetectionSource.OBJECT_IM, parsed.source)
        assertEquals(RentalNoticeKind.RECEIPT_OR_RENEWAL, parsed.kind)
        assertEquals(boxId, parsed.rentBoxId)
        assertEquals("CasperLet Rental Box #12", parsed.rentBoxName)
        assertEquals(750, parsed.amountLinden)
        assertEquals(17, parsed.estimatedCycleDays)
        assertEquals(nowMs + 17L * 86_400_000L, parsed.estimatedExpiryUtcMs)
        assertEquals("Coral Bay", parsed.regionName)
        assertTrue(parsed.slurl.contains("Coral%20Bay/128/64/25"))
    }

    @Test
    fun parsesHippoRentTaskAlertWithExplicitIsoDate() {
        val nowMs = Instant.parse("2026-08-01T12:00:00Z").toEpochMilli()
        val signal = RentalNoticeParser.parseObjectMessage(
            senderId = null,
            senderName = "HippoRENT Tier Box",
            text = "Rent reminder: your parcel lease expires on 2026-08-15 18:30 UTC. Please renew to avoid return.",
            source = RentalDetectionSource.OBJECT_ALERT,
            currentRegionName = "Meadow",
            nowMs = nowMs,
            fallbackX = 40,
            fallbackY = 80,
            fallbackZ = 22,
        )

        assertNotNull(signal)
        val parsed = requireNotNull(signal)
        assertEquals(RentalDetectionSource.OBJECT_ALERT, parsed.source)
        assertEquals(RentalNoticeKind.EXPIRY_WARNING, parsed.kind)
        assertEquals(Instant.parse("2026-08-15T18:30:00Z").toEpochMilli(), parsed.estimatedExpiryUtcMs)
        assertTrue(parsed.slurl.contains("Meadow/40/80/22"))
    }

    @Test
    fun ignoresNonRentalObjectChatter() {
        val nowMs = Instant.parse("2026-08-01T12:00:00Z").toEpochMilli()
        val chatter = RentalNoticeParser.parseObjectMessage(
            senderId = UUID.randomUUID(),
            senderName = "Doorbell Greeter",
            text = "Welcome to the gallery! Click the sign for a free landmark.",
            source = RentalDetectionSource.OBJECT_IM,
            nowMs = nowMs,
        )
        assertNull(chatter)
    }

    @Test
    fun parsesConfirmedOutgoingNonResidentPaymentOnly() {
        val nowMs = Instant.parse("2026-08-01T12:00:00Z").toEpochMilli()
        val rentBoxId = UUID.randomUUID()
        val confirmedObjectPay = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = rentBoxId,
            targetName = "Skyline Rental Box",
            isResident = false,
            amount = 500,
            description = "Paid L$500 to Skyline Rental Box",
            timestampMs = nowMs,
        )
        val signal = RentalNoticeParser.parseConfirmedPayment(
            notice = confirmedObjectPay,
            currentRegionName = "Skyline",
            localX = 100,
            localY = 100,
            localZ = 300,
        )
        assertNotNull(signal)
        val parsed = requireNotNull(signal)
        assertEquals(RentalDetectionSource.PAYMENT, parsed.source)
        assertEquals(rentBoxId, parsed.rentBoxId)
        assertEquals(500, parsed.amountLinden)
        assertTrue(parsed.slurl.contains("Skyline/100/100/300"))

        assertNull(
            RentalNoticeParser.parseConfirmedPayment(
                notice = confirmedObjectPay.copy(isResident = true),
            ),
        )
        assertNull(
            RentalNoticeParser.parseConfirmedPayment(
                notice = confirmedObjectPay.copy(direction = PaymentDirection.INCOMING),
            ),
        )
        assertNull(
            RentalNoticeParser.parseConfirmedPayment(
                notice = confirmedObjectPay.copy(status = PaymentStatus.SENT),
            ),
        )
    }
}
