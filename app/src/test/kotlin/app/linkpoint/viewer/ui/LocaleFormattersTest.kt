package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

class LocaleFormattersTest {

    @Test
    fun formatIntegerUsesLocaleGroupingSeparators() {
        assertEquals("12,500", LocaleFormatters.formatInteger(12_500, Locale.US))
        assertEquals("12.500", LocaleFormatters.formatInteger(12_500, Locale.GERMANY))

        val frenchGrouping = DecimalFormatSymbols.getInstance(Locale.FRANCE).groupingSeparator
        assertEquals("12${frenchGrouping}500", LocaleFormatters.formatInteger(12_500, Locale.FRANCE))
    }

    @Test
    fun formatDecimalAndSignedDecimalUseLocaleDecimalSeparators() {
        assertEquals("1.50", LocaleFormatters.formatDecimal(1.5f, decimals = 2, locale = Locale.US))
        assertEquals("1,50", LocaleFormatters.formatDecimal(1.5f, decimals = 2, locale = Locale.GERMANY))
        assertEquals("1,50", LocaleFormatters.formatDecimal(1.5f, decimals = 2, locale = Locale.FRANCE))

        assertEquals("+0.25 m", LocaleFormatters.formatSignedMeters(0.25f, locale = Locale.US))
        assertEquals("+0,25 m", LocaleFormatters.formatSignedMeters(0.25f, locale = Locale.GERMANY))
        assertEquals("-0,10 m", LocaleFormatters.formatSignedMeters(-0.10f, locale = Locale.FRANCE))
        assertEquals("+0,00 m", LocaleFormatters.formatSignedMeters(0f, locale = Locale.GERMANY))
    }

    @Test
    fun unitAndCurrencyFormattersSupportCustomLocalizedTemplates() {
        assertEquals("L$ 1,250", LocaleFormatters.formatLinden(1250, locale = Locale.US))
        assertEquals("L$ 1.250", LocaleFormatters.formatLinden(1250, locale = Locale.GERMANY))
        assertEquals("1.250 L$", LocaleFormatters.formatLinden(1250, template = "%s L$", locale = Locale.GERMANY))

        assertEquals("64,0 mm", LocaleFormatters.formatMillimeters(64f, locale = Locale.GERMANY))
        assertEquals("4,5 m", LocaleFormatters.formatMeters(4.5f, locale = Locale.FRANCE))
        assertEquals("1,25x", LocaleFormatters.formatMultiplier(1.25f, locale = Locale.GERMANY))
        assertEquals("16,7 ms", LocaleFormatters.formatMilliseconds(16.7f, locale = Locale.GERMANY))
    }

    @Test
    fun formatByteSizeAndDurationRespectLocale() {
        assertEquals("512 B", LocaleFormatters.formatByteSize(512, locale = Locale.GERMANY))
        assertEquals("1,5 KB", LocaleFormatters.formatByteSize(1536, locale = Locale.GERMANY))
        assertEquals("1,50 MB", LocaleFormatters.formatByteSize(1536 * 1024, locale = Locale.FRANCE))
        assertEquals("2,75s", LocaleFormatters.formatDurationSeconds(2.75f, decimals = 2, locale = Locale.GERMANY))
        assertEquals("01:14", LocaleFormatters.formatMediaDuration(74_000L, locale = Locale.FRANCE))
        assertEquals("1:02:05", LocaleFormatters.formatMediaDuration(3_725_000L, locale = Locale.GERMANY))
    }

    @Test
    fun formatTrimmedDecimalAvoidsGroupingAndTrimsActiveLocaleDecimalSeparator() {
        assertEquals("1.5", LocaleFormatters.formatTrimmedDecimal(1.5, maxDecimals = 2, locale = Locale.US))
        assertEquals("1,5", LocaleFormatters.formatTrimmedDecimal(1.5, maxDecimals = 2, locale = Locale.GERMANY))
        assertEquals("1,5", LocaleFormatters.formatTrimmedDecimal(1.5, maxDecimals = 2, locale = Locale.FRANCE))
        assertEquals("2", LocaleFormatters.formatTrimmedDecimal(2.0, maxDecimals = 2, locale = Locale.GERMANY))
        assertEquals("1000,25", LocaleFormatters.formatTrimmedDecimal(1000.25, maxDecimals = 2, locale = Locale.GERMANY))
        assertEquals("10", LocaleFormatters.formatTrimmedDecimal(10.0, maxDecimals = 0, locale = Locale.US))
    }

    @Test
    fun formatLocalizedTimeMatchesFormatStyleMediumPerLocale() {
        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()

        val expectedUs = sampleInstant.atZone(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(Locale.US))
        val expectedDe = sampleInstant.atZone(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(Locale.GERMANY))
        val expectedFr = sampleInstant.atZone(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(Locale.FRANCE))

        val actualUs = LocaleFormatters.formatLocalizedTime(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.US)
        val actualDe = LocaleFormatters.formatLocalizedTime(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.GERMANY)
        val actualFr = LocaleFormatters.formatLocalizedTime(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.FRANCE)

        assertEquals(expectedUs, actualUs)
        assertEquals(expectedDe, actualDe)
        assertEquals(expectedFr, actualFr)
        assertNotEquals("US and German medium time should reflect 12h vs 24h conventions", actualUs, actualDe)
    }

    @Test
    fun parseDecimalDoubleAndFloatAcceptCommaAndDotDecimalsAcrossLocales() {
        val ptBr = Locale.forLanguageTag("pt-BR")
        val locales = listOf(Locale.US, Locale.GERMANY, Locale.FRANCE, ptBr)

        for (locale in locales) {
            assertEquals(128.5, LocaleFormatters.parseDecimalDouble("128,500", locale)!!, 1e-6)
            assertEquals(128.5, LocaleFormatters.parseDecimalDouble("128.500", locale)!!, 1e-6)
            assertEquals(-45.5, LocaleFormatters.parseDecimalDouble("-45,5", locale)!!, 1e-6)
            assertEquals(45.5, LocaleFormatters.parseDecimalDouble("+45.5", locale)!!, 1e-6)
            assertEquals(0.25, LocaleFormatters.parseDecimalDouble("  0,25  ", locale)!!, 1e-6)
            assertEquals(0.5, LocaleFormatters.parseDecimalDouble(",5", locale)!!, 1e-6)
            assertEquals(0.5, LocaleFormatters.parseDecimalDouble(".5", locale)!!, 1e-6)
            assertEquals(2.0, LocaleFormatters.parseDecimalDouble("2", locale)!!, 1e-6)

            assertEquals(128.5f, LocaleFormatters.parseDecimalFloat("128,500", locale)!!, 1e-4f)
            assertEquals(128.5f, LocaleFormatters.parseDecimalFloat("128.500", locale)!!, 1e-4f)
            assertEquals(-45.5f, LocaleFormatters.parseDecimalFloat(" -45,5 ", locale)!!, 1e-4f)
            assertEquals(2.5f, LocaleFormatters.parseDecimalFloat("+2,50", locale)!!, 1e-4f)

            // Round-trip formatted values
            val formatted3 = LocaleFormatters.formatDecimal(64.25f, decimals = 3, locale = locale)
            assertEquals(64.25f, LocaleFormatters.parseDecimalFloat(formatted3, locale)!!, 1e-4f)
            val formatted1 = LocaleFormatters.formatDecimal(90.5f, decimals = 1, locale = locale)
            assertEquals(90.5f, LocaleFormatters.parseDecimalFloat(formatted1, locale)!!, 1e-4f)
        }
    }

    @Test
    fun parseDecimalRejectsBlankMalformedNonFiniteAndTrailingJunk() {
        val ptBr = Locale.forLanguageTag("pt-BR")
        val locales = listOf(Locale.US, Locale.GERMANY, Locale.FRANCE, ptBr)
        val invalidInputs = listOf(
            "",
            "   ",
            ".",
            ",",
            "+",
            "-",
            "-.",
            "+,",
            "12,,5",
            "12..5",
            "12.,5",
            "12,.5",
            "1,234.5",
            "1.234,5",
            "1,2,3",
            "1.2.3",
            "abc",
            "12,5m",
            "12.5f",
            "12.5d",
            "12 5",
            "1e5",
            "NaN",
            "Infinity",
            "-Infinity",
        )

        for (locale in locales) {
            for (input in invalidInputs) {
                assertNull("Expected null Double for '$input' in $locale", LocaleFormatters.parseDecimalDouble(input, locale))
                assertNull("Expected null Float for '$input' in $locale", LocaleFormatters.parseDecimalFloat(input, locale))
            }
            // Float overflow rejected while finite values pass
            assertNull(LocaleFormatters.parseDecimalFloat("1" + "0".repeat(40), locale))
            assertNull(LocaleFormatters.parseDecimalDouble("1" + "0".repeat(400), locale))
        }
    }

    @Test
    fun readsDefaultLocaleDynamicallyAtCallTime() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("12,500", LocaleFormatters.formatInteger(12_500))
            assertEquals("1.50", LocaleFormatters.formatDecimal(1.5f))
            assertEquals(1.5f, LocaleFormatters.parseDecimalFloat("1.50")!!, 1e-4f)

            Locale.setDefault(Locale.GERMANY)
            assertEquals("12.500", LocaleFormatters.formatInteger(12_500))
            assertEquals("1,50", LocaleFormatters.formatDecimal(1.5f))
            assertEquals(1.5f, LocaleFormatters.parseDecimalFloat("1,50")!!, 1e-4f)
            assertTrue(LocaleFormatters.formatSignedMeters(0.25f).contains(','))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
