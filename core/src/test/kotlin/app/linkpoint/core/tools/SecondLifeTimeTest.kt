package app.linkpoint.core.tools

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class SecondLifeTimeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun canonicalZoneIsAmericaLosAngelesAndTracksDstTransitions() {
        assertEquals("America/Los_Angeles", SecondLifeTime.ZONE.id)

        // Winter (PST = UTC-8): 2026-01-15T20:00:00Z -> 12:00 SLT
        val winterInstant = Instant.parse("2026-01-15T20:00:00Z")
        val winterSlt = SecondLifeTime.nowSlt(Clock.fixed(winterInstant, ZoneOffset.UTC))
        assertFalse(SecondLifeTime.isDaylightSavingTime(winterInstant))
        assertEquals(12, winterSlt.hour)
        assertEquals(ZoneOffset.ofHours(-8), winterSlt.offset)

        // Summer (PDT = UTC-7): 2026-07-15T20:00:00Z -> 13:00 SLT
        val summerInstant = Instant.parse("2026-07-15T20:00:00Z")
        val summerSlt = SecondLifeTime.nowSlt(Clock.fixed(summerInstant, ZoneOffset.UTC))
        assertTrue(SecondLifeTime.isDaylightSavingTime(summerInstant))
        assertEquals(13, summerSlt.hour)
        assertEquals(ZoneOffset.ofHours(-7), summerSlt.offset)

        // Spring-forward boundary: 2026-03-08 09:59Z (01:59 PST) -> 10:01Z (03:01 PDT)
        val beforeSpring = Instant.parse("2026-03-08T09:59:00Z")
        val afterSpring = Instant.parse("2026-03-08T10:01:00Z")
        assertFalse(SecondLifeTime.isDaylightSavingTime(beforeSpring))
        assertTrue(SecondLifeTime.isDaylightSavingTime(afterSpring))
        assertEquals(1, SecondLifeTime.nowSlt(Clock.fixed(beforeSpring, ZoneOffset.UTC)).hour)
        assertEquals(3, SecondLifeTime.nowSlt(Clock.fixed(afterSpring, ZoneOffset.UTC)).hour)
    }

    @Test
    fun millisUntilNextMinuteCalculatesExactBoundaryDelay() {
        val exactMinute = Clock.fixed(Instant.parse("2026-01-15T12:00:00.000Z"), ZoneOffset.UTC)
        assertEquals(60_000L, SecondLifeTime.millisUntilNextMinute(exactMinute))

        val midMinute = Clock.fixed(Instant.parse("2026-01-15T12:00:17.250Z"), ZoneOffset.UTC)
        assertEquals(42_750L, SecondLifeTime.millisUntilNextMinute(midMinute))

        val lastMilli = Clock.fixed(Instant.parse("2026-01-15T12:00:59.999Z"), ZoneOffset.UTC)
        assertEquals(1L, SecondLifeTime.millisUntilNextMinute(lastMilli))
    }

    @Test
    fun extractTimeExpressionsParses12HourAnd24HourFormatsWithDayRollover() {
        // Winter (PST = UTC-8). User is in Europe/Berlin (UTC+1 in January -> +9h ahead of SLT).
        val clock = Clock.fixed(Instant.parse("2026-01-15T18:00:00Z"), ZoneOffset.UTC)
        val berlin = ZoneId.of("Europe/Berlin")

        val matches = SecondLifeTime.extractTimeExpressions(
            text = "DJ set at 19:00 SLT, warm-up at 7pm SLT, afterparty 7:30 PM PST, and global toast at 23:30 UTC!",
            clock = clock,
            localZone = berlin,
        )

        // 19:00 SLT and 7pm SLT resolve to the same instant + SLT token -> deduplicated to 1 entry.
        assertEquals(3, matches.size)

        val slt1900 = matches[0]
        assertEquals("19:00 SLT", slt1900.matchedText)
        assertEquals("SLT", slt1900.sourceZoneToken)
        // 19:00 PST (UTC-8) = 03:00Z next day = 04:00 Berlin next day
        assertEquals(Instant.parse("2026-01-16T03:00:00Z"), slt1900.resolvedInstant)
        assertEquals(4, slt1900.localDateTime.hour)
        assertEquals(0, slt1900.localDateTime.minute)
        assertEquals(1L, slt1900.dayOffsetFromReference)

        val pst730 = matches[1]
        assertEquals("7:30 PM PST", pst730.matchedText)
        assertEquals(Instant.parse("2026-01-16T03:30:00Z"), pst730.resolvedInstant)
        assertEquals(4, pst730.localDateTime.hour)
        assertEquals(30, pst730.localDateTime.minute)

        val utc2330 = matches[2]
        assertEquals("23:30 UTC", utc2330.matchedText)
        assertEquals(Instant.parse("2026-01-15T23:30:00Z"), utc2330.resolvedInstant)
        assertEquals(0, utc2330.localDateTime.hour)
        assertEquals(30, utc2330.localDateTime.minute)
        assertEquals(1L, utc2330.dayOffsetFromReference)
    }

    @Test
    fun extractTimeExpressionsRespectsSummerDstForSltAndRejectsPlainNumbers() {
        // Summer (PDT = UTC-7). User is in UTC.
        val clock = Clock.fixed(Instant.parse("2026-07-15T18:00:00Z"), ZoneOffset.UTC)
        val matches = SecondLifeTime.extractTimeExpressions(
            text = "Meet at 7pm SLT or 12:00am PDT. Ignore 7pm, 19:00, 128/128/25, L$ 500, and 25:00 SLT.",
            clock = clock,
            localZone = ZoneOffset.UTC,
        )

        assertEquals(2, matches.size)
        // 19:00 PDT (UTC-7) = 02:00Z next day
        assertEquals(Instant.parse("2026-07-16T02:00:00Z"), matches[0].resolvedInstant)
        // 00:00 PDT (UTC-7) = 07:00Z same day
        assertEquals(Instant.parse("2026-07-15T07:00:00Z"), matches[1].resolvedInstant)
    }

    @Test
    fun icsFromGroupNoticeSupports24HourSltTime() {
        val now = Instant.parse("2026-01-15T20:00:00Z") // 12:00 SLT
        val notice = GroupNotice(
            id = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            groupId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
            groupName = "Music Club",
            senderName = "DJ Resident",
            subject = "Tonight's Live Set",
            body = "Doors open at 19:00 SLT at secondlife://Linden%20Village/128/128/25",
            timestampMs = now.toEpochMilli(),
        )
        val event = Ics.fromGroupNotice(notice, now = now)
        // 19:00 PST (UTC-8) on 2026-01-15 = 2026-01-16T03:00:00Z
        assertEquals(Instant.parse("2026-01-16T03:00:00Z"), event.start)
    }
}
