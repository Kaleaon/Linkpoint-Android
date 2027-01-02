package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.Locale

class ParcelVenueProfileFormattingTest {

    @get:Rule
    val testTimeout: Timeout = Timeout.seconds(15)

    @Test
    fun formatCompactFactorRespectsLocale() {
        val arLocale = Locale.forLanguageTag("ar")

        assertEquals("1.5", formatCompactFactor(1.5f, locale = Locale.US))
        assertEquals("2", formatCompactFactor(2.0f, locale = Locale.US))
        assertEquals("1.25", formatCompactFactor(1.25f, locale = Locale.US))

        assertEquals("1,5", formatCompactFactor(1.5f, locale = Locale.GERMANY))
        assertEquals("2", formatCompactFactor(2.0f, locale = Locale.GERMANY))
        assertEquals("1,25", formatCompactFactor(1.25f, locale = Locale.GERMANY))

        assertEquals(
            LocaleFormatters.formatTrimmedDecimal(1.5, maxDecimals = 2, locale = arLocale),
            formatCompactFactor(1.5f, locale = arLocale),
        )
        assertEquals(
            LocaleFormatters.formatTrimmedDecimal(2.0, maxDecimals = 2, locale = arLocale),
            formatCompactFactor(2.0f, locale = arLocale),
        )
    }
}
