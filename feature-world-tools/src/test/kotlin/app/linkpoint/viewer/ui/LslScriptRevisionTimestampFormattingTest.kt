package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.TimeZone

class LslScriptRevisionTimestampFormattingTest {

    @get:Rule
    val testTimeout: Timeout = Timeout.seconds(15)

    @Test
    fun formatRevisionTimestampReturnsEmDashForNonPositiveValues() {
        assertEquals("—", formatRevisionTimestamp(0L))
        assertEquals("—", formatRevisionTimestamp(-1L))
        assertEquals("—", formatRevisionTimestamp(Long.MIN_VALUE))
    }

    @Test
    fun formatRevisionTimestampRespectsTimezoneAndLocaleChanges() {
        val originalTimeZone = TimeZone.getDefault()
        val originalLocale = Locale.getDefault()
        val timestampMs = Instant.parse("2026-07-15T18:45:00Z").toEpochMilli()
        val expectedFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            Locale.setDefault(Locale.US)
            val usUtc = formatRevisionTimestamp(timestampMs)
            val expectedUsUtc = Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.of("UTC"))
                .format(expectedFormatter.withLocale(Locale.US))
            assertEquals(expectedUsUtc, usUtc)

            Locale.setDefault(Locale.GERMANY)
            val deUtc = formatRevisionTimestamp(timestampMs)
            val expectedDeUtc = Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.of("UTC"))
                .format(expectedFormatter.withLocale(Locale.GERMANY))
            assertEquals(expectedDeUtc, deUtc)
            assertNotEquals(usUtc, deUtc)

            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            Locale.setDefault(Locale.US)
            val usPacific = formatRevisionTimestamp(timestampMs)
            val expectedUsPacific = Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.of("America/Los_Angeles"))
                .format(expectedFormatter.withLocale(Locale.US))
            assertEquals(expectedUsPacific, usPacific)
            assertNotEquals(usUtc, usPacific)
        } finally {
            TimeZone.setDefault(originalTimeZone)
            Locale.setDefault(originalLocale)
        }
    }
}
