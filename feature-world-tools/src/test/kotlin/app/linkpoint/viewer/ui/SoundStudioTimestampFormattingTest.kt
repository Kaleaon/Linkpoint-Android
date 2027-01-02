package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.Locale

class SoundStudioTimestampFormattingTest {

    @get:Rule
    val testTimeout: Timeout = Timeout.seconds(15)

    @Test
    fun formatStudioTimestampRespectsLocaleAndIsolatesRtl() {
        val arLocale = Locale.forLanguageTag("ar")

        assertEquals("0:00.0", formatStudioTimestamp(-2f, locale = Locale.US))
        assertEquals("1:05.4", formatStudioTimestamp(65.4f, locale = Locale.US))

        assertEquals("0:00,0", formatStudioTimestamp(0f, locale = Locale.GERMANY))
        assertEquals("1:05,4", formatStudioTimestamp(65.4f, locale = Locale.GERMANY))

        val arTimestamp = formatStudioTimestamp(65.4f, locale = arLocale)
        assertEquals(
            LocaleFormatters.isolateLtr(
                LocaleFormatters.format("%d:%04.1f", 1, 5.4f, locale = arLocale),
                locale = arLocale,
            ),
            arTimestamp,
        )
        assertTrue(
            "Arabic timestamp should be wrapped in LRI/PDI",
            arTimestamp.startsWith("\u2066") && arTimestamp.endsWith("\u2069"),
        )
    }
}
