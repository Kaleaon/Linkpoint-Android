package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class SltInlineConversionAndScheduleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun extractSltTimeConversionsAndFormatLabelHandleNextDayRollover() {
        val london = ZoneId.of("Europe/London")
        // Winter: 2026-01-15T18:00:00Z (10:00 SLT, 18:00 GMT)
        val clock = Clock.fixed(Instant.parse("2026-01-15T18:00:00Z"), london)
        val conversions = extractSltTimeConversions(
            text = "Party starts at 7pm SLT and afterparty at 21:30 SLT!",
            clock = clock,
            localZone = london,
        )
        assertEquals(2, conversions.size)
        // 7pm SLT (PST = UTC-8) = 03:00 GMT next day (tomorrow)
        val firstLabel = formatInlineSltConversionLabel(
            conversions[0],
            locale = Locale.forLanguageTag("en-GB"),
        )
        assertTrue("Expected matched text in '$firstLabel'", firstLabel.contains("7pm SLT"))
        assertTrue("Expected (tomorrow) rollover in '$firstLabel'", firstLabel.contains("(tomorrow)"))
        assertTrue("Expected 03:00 local in '$firstLabel'", firstLabel.contains("03:00"))
    }

    @Test
    fun resolveScheduledNoticeEpochMsHonorsSltAndLocalAcrossDst() {
        val newYork = ZoneId.of("America/New_York")
        val winterPick = LocalDateTime.of(2026, 1, 15, 19, 0)
        // 19:00 EST (UTC-5) = 2026-01-16T00:00:00Z
        assertEquals(
            Instant.parse("2026-01-16T00:00:00Z").toEpochMilli(),
            resolveScheduledNoticeEpochMs(winterPick, useSltZone = false, localZone = newYork),
        )
        // 19:00 SLT/PST (UTC-8) = 2026-01-16T03:00:00Z
        assertEquals(
            Instant.parse("2026-01-16T03:00:00Z").toEpochMilli(),
            resolveScheduledNoticeEpochMs(winterPick, useSltZone = true, localZone = newYork),
        )

        val summerPick = LocalDateTime.of(2026, 7, 15, 19, 0)
        // 19:00 SLT/PDT (UTC-7) = 2026-07-16T02:00:00Z
        assertEquals(
            Instant.parse("2026-07-16T02:00:00Z").toEpochMilli(),
            resolveScheduledNoticeEpochMs(summerPick, useSltZone = true, localZone = newYork),
        )
    }
}
