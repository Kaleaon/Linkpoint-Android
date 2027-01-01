package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class RadarAvatarAgeParserTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val refNowMs: Long = Instant.parse("2026-06-15T12:00:00Z").toEpochMilli()

    @Test
    fun parsesStandardSlMmDdYyyyFormat() {
        assertEquals(3, RadarAvatarAgeParser.parseAgeDays("06/12/2026", refNowMs))
        assertEquals(0, RadarAvatarAgeParser.parseAgeDays("06/15/2026", refNowMs))
        assertEquals(365, RadarAvatarAgeParser.parseAgeDays("06/15/2025", refNowMs))
    }

    @Test
    fun parsesSingleDigitMonthAndDayAndIsoFormat() {
        assertEquals(14, RadarAvatarAgeParser.parseAgeDays("6/1/2026", refNowMs))
        assertEquals(10, RadarAvatarAgeParser.parseAgeDays("2026-06-05", refNowMs))
        assertEquals(10, RadarAvatarAgeParser.parseAgeDays("  2026-06-05  ", refNowMs))
    }

    @Test
    fun clampsFutureBirthDateToZeroAndRejectsInvalidStrings() {
        assertEquals(0, RadarAvatarAgeParser.parseAgeDays("06/20/2026", refNowMs))
        assertNull(RadarAvatarAgeParser.parseAgeDays(null, refNowMs))
        assertNull(RadarAvatarAgeParser.parseAgeDays("", refNowMs))
        assertNull(RadarAvatarAgeParser.parseAgeDays("   ", refNowMs))
        assertNull(RadarAvatarAgeParser.parseAgeDays("not-a-date", refNowMs))
        assertNull(RadarAvatarAgeParser.parseAgeDays("13/40/2026", refNowMs))
    }
}
