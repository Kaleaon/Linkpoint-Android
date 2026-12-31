package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.ClockDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class ChatDisplayFormattingClockModeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun formatChatTimestampHonorsLocalSltAndBothAcrossDst() {
        val newYork = ZoneId.of("America/New_York")
        val locale = Locale.forLanguageTag("en-GB")

        // Winter (PST = UTC-8, EST = UTC-5): 2026-01-15T20:30:45Z -> 15:30:45 local, 12:30:45 SLT
        val winterMs = Instant.parse("2026-01-15T20:30:45Z").toEpochMilli()
        assertEquals(
            "15:30",
            formatChatTimestamp(
                timestampMs = winterMs,
                showTimestamps = true,
                showSeconds = false,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.LOCAL,
            ),
        )
        assertEquals(
            "12:30 SLT",
            formatChatTimestamp(
                timestampMs = winterMs,
                showTimestamps = true,
                showSeconds = false,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.SLT,
            ),
        )
        assertEquals(
            "12:30 SLT · 15:30",
            formatChatTimestamp(
                timestampMs = winterMs,
                showTimestamps = true,
                showSeconds = false,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.BOTH,
            ),
        )
        assertEquals(
            "12:30:45 SLT · 15:30:45",
            formatChatTimestamp(
                timestampMs = winterMs,
                showTimestamps = true,
                showSeconds = true,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.BOTH,
            ),
        )

        // Summer (PDT = UTC-7, EDT = UTC-4): 2026-07-15T20:30:45Z -> 16:30 local, 13:30 SLT
        val summerMs = Instant.parse("2026-07-15T20:30:45Z").toEpochMilli()
        assertEquals(
            "13:30 SLT",
            formatChatTimestamp(
                timestampMs = summerMs,
                showTimestamps = true,
                showSeconds = false,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.SLT,
            ),
        )
        assertNull(
            formatChatTimestamp(
                timestampMs = summerMs,
                showTimestamps = false,
                showSeconds = false,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.BOTH,
            ),
        )
    }

    @Test
    fun formatInboxRowTimestampHonorsClockDisplayMode() {
        val newYork = ZoneId.of("America/New_York")
        val locale = Locale.forLanguageTag("en-GB")
        val tsMs = Instant.parse("2026-01-15T20:30:00Z").toEpochMilli()

        assertEquals(
            "15:30",
            formatInboxRowTimestamp(
                timestampMs = tsMs,
                showTimestamps = true,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.LOCAL,
            ),
        )
        assertEquals(
            "12:30 SLT",
            formatInboxRowTimestamp(
                timestampMs = tsMs,
                showTimestamps = true,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.SLT,
            ),
        )
        assertEquals(
            "12:30 SLT · 15:30",
            formatInboxRowTimestamp(
                timestampMs = tsMs,
                showTimestamps = true,
                zoneId = newYork,
                locale = locale,
                clockDisplayMode = ClockDisplayMode.BOTH,
            ),
        )
        assertNull(formatInboxRowTimestamp(null, showTimestamps = true, clockDisplayMode = ClockDisplayMode.SLT))
        assertNull(formatInboxRowTimestamp(tsMs, showTimestamps = false, clockDisplayMode = ClockDisplayMode.SLT))
    }
}
