package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelPurchaseValidationResult
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.ScriptTeleportRequestEvent
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.CommerceConfirmationDialogDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.formatPickerDateLabel
import app.linkpoint.viewer.ui.components.formatPickerTimeLabel
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.text.DateFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import java.util.UUID
import android.text.format.DateFormat as AndroidDateFormat
import app.linkpoint.feature.social.R as FeatureSocialR

class LocaleFormattersTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun formatDecimalAcceptsNumericPrintfTemplatesFromStringResources() {
        // world_phototools_dof_rack_duration_seconds is "%1$.1f s" in every locale; feeding it
        // the pre-formatted String used to throw IllegalFormatConversionException (f != String).
        assertEquals(
            "2.5 s",
            LocaleFormatters.formatDecimal(2.5f, decimals = 1, template = "%1\$.1f s", locale = Locale.US),
        )
        assertEquals(
            "2,5 Sek.",
            LocaleFormatters.formatDecimal(2.5f, decimals = 1, template = "%1\$.1f Sek.", locale = Locale.GERMANY),
        )
        // Template precision wins over the decimals argument for numeric templates.
        assertEquals(
            "2.50 s",
            LocaleFormatters.formatDecimal(2.5, decimals = 1, template = "%1\$.2f s", locale = Locale.US),
        )
        assertEquals(
            "+2.5 m",
            LocaleFormatters.formatSignedDecimal(2.5, decimals = 1, template = "%1\$+.1f m", locale = Locale.US),
        )
        // Literal %% escapes must not be mistaken for the value conversion.
        assertEquals(
            "% 2.5 s",
            LocaleFormatters.formatDecimal(2.5, decimals = 1, template = "%% %1\$.1f s", locale = Locale.US),
        )
        // String templates keep the pre-formatted value (decimals argument applies).
        assertEquals(
            "f/2.8",
            LocaleFormatters.formatDecimal(2.8f, decimals = 1, template = "f/%1\$s", locale = Locale.US),
        )
    }

    @Test
    fun unitAndCurrencyFormattersSupportCustomLocalizedTemplates() {
        assertEquals("L$ 1,250", LocaleFormatters.formatLinden(1250, locale = Locale.US))
        assertEquals("L$ 1.250", LocaleFormatters.formatLinden(1250, locale = Locale.GERMANY))
        assertEquals("1.250 L$", LocaleFormatters.formatLinden(1250, template = "%s L$", locale = Locale.GERMANY))

        assertEquals("+L$ 1,250", LocaleFormatters.formatLinden(1250, template = "+L$ %s", locale = Locale.US))
        assertEquals("-L$ 1,250", LocaleFormatters.formatLinden(1250, template = "-L$ %s", locale = Locale.US))
        assertEquals("+L$ 1.250", LocaleFormatters.formatLinden(1250, template = "+L$ %s", locale = Locale.GERMANY))
        assertEquals("-L$ 1.250", LocaleFormatters.formatLinden(1250, template = "-L$ %s", locale = Locale.GERMANY))
        val frenchGrouping = DecimalFormatSymbols.getInstance(Locale.FRANCE).groupingSeparator
        assertEquals("+L$ 1${frenchGrouping}250", LocaleFormatters.formatLinden(1250, template = "+L$ %s", locale = Locale.FRANCE))
        assertEquals("-L$ 1${frenchGrouping}250", LocaleFormatters.formatLinden(1250, template = "-L$ %s", locale = Locale.FRANCE))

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
        assertEquals("0 B", LocaleFormatters.formatByteSize(-42L, locale = Locale.US))
        assertEquals("1.5 MB", LocaleFormatters.formatByteSize(1536L * 1024L, megabytesDecimals = 1, locale = Locale.US))
        assertEquals("1,5 MB", LocaleFormatters.formatByteSize(1536L * 1024L, megabytesDecimals = 1, locale = Locale.GERMANY))
        val arLocale = Locale.forLanguageTag("ar")
        assertEquals(
            LocaleFormatters.formatDecimal(1.5, decimals = 1, template = "%1\$s م.ب", locale = arLocale),
            LocaleFormatters.formatByteSize(
                bytes = 1536L * 1024L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                megabytesDecimals = 1,
                locale = arLocale,
            ),
        )
        assertEquals("2,75s", LocaleFormatters.formatDurationSeconds(2.75f, decimals = 2, locale = Locale.GERMANY))
        assertEquals("01:14", LocaleFormatters.formatMediaDuration(74_000L, locale = Locale.FRANCE))
        assertEquals("1:02:05", LocaleFormatters.formatMediaDuration(3_725_000L, locale = Locale.GERMANY))
    }

    @Test
    fun animationPreviewFormattersRespectLocaleAndKeepTestTagsAsciiInvariant() {
        val arLocale = Locale.forLanguageTag("ar")
        assertEquals("12.4s", formatAnimationSeconds(12.4f, secondsTemplate = "%1\$ss", locale = Locale.US))
        assertEquals("12,4 s", formatAnimationSeconds(12.4f, secondsTemplate = "%1\$s s", locale = Locale.GERMANY))
        assertEquals(
            LocaleFormatters.formatDurationSeconds(12.4f, decimals = 1, template = "%1\$s ث", locale = arLocale),
            formatAnimationSeconds(12.4f, secondsTemplate = "%1\$s ث", locale = arLocale),
        )
        assertEquals("—", formatAnimationSeconds(-1f, locale = Locale.GERMANY))
        assertEquals("—", formatAnimationSeconds(Float.NaN, locale = Locale.US))

        assertEquals("0.25×", formatAnimationSpeedLabel(0.25f, multiplierTemplate = "%1\$s×", locale = Locale.US))
        assertEquals("0,25×", formatAnimationSpeedLabel(0.25f, multiplierTemplate = "%1\$s×", locale = Locale.GERMANY))
        assertEquals("0,5×", formatAnimationSpeedLabel(0.5f, multiplierTemplate = "%1\$s×", locale = Locale.GERMANY))
        assertEquals("2×", formatAnimationSpeedLabel(2.0f, multiplierTemplate = "%1\$s×", locale = Locale.GERMANY))
        val arSpeed = formatAnimationSpeedLabel(0.5f, multiplierTemplate = "%1\$s×", locale = arLocale)
        assertEquals(
            LocaleFormatters.isolateLtr(
                LocaleFormatters.format("%1\$s×", LocaleFormatters.formatTrimmedDecimal(0.5, maxDecimals = 2, locale = arLocale), locale = arLocale),
                locale = arLocale,
            ),
            arSpeed,
        )
        assertTrue("Arabic speed label should be LTR-isolated", arSpeed.startsWith("\u2066") && arSpeed.endsWith("\u2069"))

        val originalDefault = Locale.getDefault()
        try {
            val expectedTags = mapOf(
                0.25f to "inventory_preview_anim_speed_0_25x",
                0.5f to "inventory_preview_anim_speed_0_5x",
                1.0f to "inventory_preview_anim_speed_1_0x",
                1.5f to "inventory_preview_anim_speed_1_5x",
                2.0f to "inventory_preview_anim_speed_2_0x",
            )
            for (locale in listOf(Locale.US, Locale.GERMANY, arLocale)) {
                Locale.setDefault(locale)
                for ((rate, expectedTag) in expectedTags) {
                    assertEquals("Tag for $rate under $locale", expectedTag, animationSpeedTestTag(rate))
                }
            }
        } finally {
            Locale.setDefault(originalDefault)
        }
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

        val arEg = Locale.forLanguageTag("ar-EG")
        val expectedAr = LocaleFormatters.formatLocalizedTime(epochMs, zoneId = ZoneOffset.UTC, locale = arEg)
        assertEquals(expectedUs, formatScriptDebugTimestamp(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.US))
        assertEquals(expectedDe, formatScriptDebugTimestamp(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.GERMANY))
        assertEquals(expectedAr, formatScriptDebugTimestamp(epochMs, zoneId = ZoneOffset.UTC, locale = arEg))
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

    @Test
    fun parseDecimalRoundTripsAcrossCommaAndArabicLocales() {
        val locales = listOf(
            Locale.forLanguageTag("en"),
            Locale.forLanguageTag("de"),
            Locale.forLanguageTag("fr"),
            Locale.forLanguageTag("ru"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ar-EG"),
        )
        val floatSamples = listOf(0f, 1.5f, 128.25f, -45.5f, 0.01f, 64f)
        val doubleSamples = listOf(0.0, 1.5, 128.125, -180.5, 102400.25)

        for (locale in locales) {
            for (sample in floatSamples) {
                val formatted = LocaleFormatters.formatDecimal(sample, decimals = 3, locale = locale)
                val parsed = LocaleFormatters.parseDecimalFloat(formatted, locale)
                assertNotNull("Expected non-null float for '$formatted' in $locale", parsed)
                assertEquals("Float round-trip mismatch in $locale for '$formatted'", sample, parsed!!, 0.001f)
            }
            for (sample in doubleSamples) {
                val formatted = LocaleFormatters.formatDecimal(sample, decimals = 3, locale = locale)
                val parsed = LocaleFormatters.parseDecimalDouble(formatted, locale)
                assertNotNull("Expected non-null double for '$formatted' in $locale", parsed)
                assertEquals("Double round-trip mismatch in $locale for '$formatted'", sample, parsed!!, 0.001)
            }
        }
    }

    @Test
    fun parseDecimalHandlesArabicIndicUnicodeMinusAndDirectionalMarks() {
        val arLocale = Locale.forLanguageTag("ar")

        assertEquals(12.5f, LocaleFormatters.parseDecimalFloat("١٢٫٥٠", arLocale)!!, 0.001f)
        assertEquals(12.5, LocaleFormatters.parseDecimalDouble("١٢٫٥٠", arLocale)!!, 0.001)
        assertEquals(-45.5f, LocaleFormatters.parseDecimalFloat("\u200F−٤٥٫٥\u200E", arLocale)!!, 0.001f)
        assertEquals(-45.5, LocaleFormatters.parseDecimalDouble("\u061C-٤٥٫٥", arLocale)!!, 0.001)
        assertEquals(-12.75f, LocaleFormatters.parseDecimalFloat("  −12,75  ", Locale.GERMANY)!!, 0.001f)
        assertEquals(3.25, LocaleFormatters.parseDecimalDouble("  3,25  ", Locale.FRANCE)!!, 0.001)
        assertEquals(2.5f, LocaleFormatters.parseDecimalFloat("2.5", Locale.GERMANY)!!, 0.001f)
    }

    @Test
    fun parseDecimalRejectsInvalidMultipleSeparatorsAndNonFiniteValues() {
        val invalidInputs = listOf(
            "",
            "   ",
            "\u200F\u200E",
            "abc",
            "1,2,3",
            "1.2,3",
            "1٫2,3",
            "1..5",
            "1 2",
            "NaN",
            "Infinity",
            "-Infinity",
            "1e500",
        )
        for (raw in invalidInputs) {
            assertNull("Expected null double for '$raw'", LocaleFormatters.parseDecimalDouble(raw, Locale.GERMANY))
            assertNull("Expected null float for '$raw'", LocaleFormatters.parseDecimalFloat(raw, Locale.GERMANY))
        }
        // Overflow from Double to Float should also be rejected as non-finite
        assertNull(LocaleFormatters.parseDecimalFloat("1e50", Locale.US))
    }

    @Test
    fun collationHelpersSortAccentedAndNonLatinNamesAndRespectDynamicLocale() {
        val de = Locale.forLanguageTag("de")
        val ru = Locale.forLanguageTag("ru")
        val zhCn = Locale.forLanguageTag("zh-CN")

        assertTrue(LocaleFormatters.compareStrings("Äpfel", "Zebra", locale = de) < 0)
        assertTrue(LocaleFormatters.compareStrings("Äpfel", "Zebra", locale = de, descending = true) > 0)
        assertEquals(0, LocaleFormatters.compareStrings("alice", "Alice", locale = Locale.US))

        assertEquals(
            listOf("Alpha", "Äpfel", "Zebra"),
            listOf("Zebra", "Äpfel", "Alpha").sortedWith(LocaleFormatters.stringComparator(locale = de)),
        )
        assertEquals(
            listOf("Ёжик", "Елена", "Яна"),
            listOf("Яна", "Елена", "Ёжик").sortedWith(LocaleFormatters.stringComparator(locale = ru)),
        )
        assertEquals(
            listOf("北京", "上海", "深圳"),
            listOf("深圳", "上海", "北京").sortedWith(LocaleFormatters.stringComparator(locale = zhCn)),
        )

        val nullableInput = listOf(null, "Zebra", "  ", "Äpfel", "Alpha")
        val sortedDesc = nullableInput.sortedWith(LocaleFormatters.nullableBlankLastComparator(locale = de, descending = true))
        assertEquals(listOf("Zebra", "Äpfel", "Alpha"), sortedDesc.take(3))
        assertTrue(sortedDesc.drop(3).all { it.isNullOrBlank() })
        assertTrue(LocaleFormatters.compareNullableStringsBlankLast("   ", "Äpfel", locale = de, descending = true) > 0)

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(ru)
            assertTrue(LocaleFormatters.compareStrings("Ёжик", "Яна") < 0)

            Locale.setDefault(de)
            assertTrue(LocaleFormatters.compareStrings("Äpfel", "Zebra") < 0)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun formatLocalizedShortTimeAndDateTimeMatchLocaleConventions() {
        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ja-JP"),
        )

        val shortTimes = mutableMapOf<Locale, String>()
        val shortDateTimes = mutableMapOf<Locale, String>()
        val mediumTimeDateTimes = mutableMapOf<Locale, String>()

        for (locale in locales) {
            val expectedShortTime = sampleInstant.atZone(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
            val expectedShortDateTime = sampleInstant.atZone(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT).withLocale(locale))
            val expectedMediumTimeDateTime = sampleInstant.atZone(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.MEDIUM).withLocale(locale))

            val actualShortTime = LocaleFormatters.formatLocalizedShortTime(
                timestampMs = epochMs,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            val actualShortDateTime = LocaleFormatters.formatLocalizedDateTime(
                timestampMs = epochMs,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            val actualMediumTimeDateTime = LocaleFormatters.formatLocalizedDateTime(
                timestampMs = epochMs,
                timeStyle = FormatStyle.MEDIUM,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )

            assertEquals("Short time mismatch for $locale", expectedShortTime, actualShortTime)
            assertEquals("Short date-time mismatch for $locale", expectedShortDateTime, actualShortDateTime)
            assertEquals("Medium-time date-time mismatch for $locale", expectedMediumTimeDateTime, actualMediumTimeDateTime)

            shortTimes[locale] = actualShortTime
            shortDateTimes[locale] = actualShortDateTime
            mediumTimeDateTimes[locale] = actualMediumTimeDateTime
        }

        val us = Locale.forLanguageTag("en-US")
        val de = Locale.forLanguageTag("de-DE")
        val ja = Locale.forLanguageTag("ja-JP")
        assertNotEquals("en-US and de-DE short time should differ", shortTimes[us], shortTimes[de])
        assertNotEquals("en-US and de-DE date-time should differ", shortDateTimes[us], shortDateTimes[de])
        assertNotEquals("de-DE and ja-JP date-time should differ", shortDateTimes[de], shortDateTimes[ja])
        assertNotEquals("en-US and de-DE medium-time date-time should differ", mediumTimeDateTimes[us], mediumTimeDateTimes[de])
    }

    @Test
    fun localizedDateTimeAndShortTimeRespondToLiveDefaultLocaleSwitches() {
        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val us = Locale.forLanguageTag("en-US")
        val de = Locale.forLanguageTag("de-DE")
        val ja = Locale.forLanguageTag("ja-JP")
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(us)
            val usShortTime = LocaleFormatters.formatLocalizedShortTime(epochMs, zoneId = ZoneOffset.UTC)
            val usDateTime = LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC)
            assertEquals(LocaleFormatters.formatLocalizedShortTime(epochMs, zoneId = ZoneOffset.UTC, locale = us), usShortTime)
            assertEquals(LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC, locale = us), usDateTime)

            Locale.setDefault(de)
            val deShortTime = LocaleFormatters.formatLocalizedShortTime(epochMs, zoneId = ZoneOffset.UTC)
            val deDateTime = LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC)
            assertEquals(LocaleFormatters.formatLocalizedShortTime(epochMs, zoneId = ZoneOffset.UTC, locale = de), deShortTime)
            assertEquals(LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC, locale = de), deDateTime)
            assertNotEquals(usShortTime, deShortTime)
            assertNotEquals(usDateTime, deDateTime)

            Locale.setDefault(ja)
            val jaDateTime = LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC)
            assertEquals(LocaleFormatters.formatLocalizedDateTime(epochMs, zoneId = ZoneOffset.UTC, locale = ja), jaDateTime)
            assertNotEquals(deDateTime, jaDateTime)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun formatBlacklistTimestampFormatsPerLocaleAndPreservesDashPlaceholder() {
        assertEquals("—", formatBlacklistTimestamp(0L))
        assertEquals("—", formatBlacklistTimestamp(-1_000L))

        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ja-JP"),
        )
        for (locale in locales) {
            val expected = LocaleFormatters.formatLocalizedDateTime(
                timestampMs = epochMs,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            assertEquals(
                "Blacklist timestamp mismatch for $locale",
                expected,
                formatBlacklistTimestamp(epochMs, zoneId = ZoneOffset.UTC, locale = locale),
            )
        }

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val usFormatted = formatBlacklistTimestamp(epochMs, zoneId = ZoneOffset.UTC)
            Locale.setDefault(Locale.GERMANY)
            val deFormatted = formatBlacklistTimestamp(epochMs, zoneId = ZoneOffset.UTC)
            assertNotEquals(usFormatted, deFormatted)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun formatReceiptTextUsesLocalizedMediumTimeDateTime() {
        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val notice = PaymentNotice(
            id = 42L,
            direction = PaymentDirection.OUTGOING,
            targetId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            targetName = "Alice Resident",
            isResident = true,
            amount = 250,
            status = PaymentStatus.CONFIRMED,
            timestampMs = epochMs,
            description = "Mesh outfit",
            balanceAfter = 750,
        )
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ja-JP"),
        )

        for (locale in locales) {
            val expectedTimestamp = LocaleFormatters.formatLocalizedDateTime(
                timestampMs = epochMs,
                timeStyle = FormatStyle.MEDIUM,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            val receipt = TransactionsLogic.formatReceiptText(
                notice = notice,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            assertTrue(
                "Expected receipt for $locale to contain 'Timestamp: $expectedTimestamp' but was:\n$receipt",
                receipt.contains("Timestamp: $expectedTimestamp"),
            )
        }

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val usReceipt = TransactionsLogic.formatReceiptText(notice, zoneId = ZoneOffset.UTC)
            Locale.setDefault(Locale.GERMANY)
            val deReceipt = TransactionsLogic.formatReceiptText(notice, zoneId = ZoneOffset.UTC)
            assertNotEquals(usReceipt, deReceipt)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun formatSoundExplorerTimeUsesLocalizedTimeAndPreservesDashPlaceholder() {
        assertEquals("—", formatSoundExplorerTime(0L))
        assertEquals("—", formatSoundExplorerTime(-500L))

        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
        )
        for (locale in locales) {
            val expected = LocaleFormatters.formatLocalizedTime(
                timestampMs = epochMs,
                zoneId = ZoneOffset.UTC,
                locale = locale,
            )
            assertEquals(
                "Sound Explorer timestamp mismatch for $locale",
                expected,
                formatSoundExplorerTime(epochMs, zoneId = ZoneOffset.UTC, locale = locale),
            )
        }

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val usTime = formatSoundExplorerTime(epochMs, zoneId = ZoneOffset.UTC)
            Locale.setDefault(Locale.GERMANY)
            val deTime = formatSoundExplorerTime(epochMs, zoneId = ZoneOffset.UTC)
            assertNotEquals(usTime, deTime)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun formatReceiptTextFormatsCurrencyWithLocaleGroupingAcrossDirections() {
        val sampleInstant = Instant.parse("2026-06-15T15:04:05Z")
        val epochMs = sampleInstant.toEpochMilli()
        val targetId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
        )

        val outgoing = PaymentNotice(
            id = 101L,
            direction = PaymentDirection.OUTGOING,
            targetId = targetId,
            targetName = "Alice Resident",
            isResident = true,
            amount = 12_500,
            status = PaymentStatus.CONFIRMED,
            timestampMs = epochMs,
            balanceAfter = 45_000,
        )
        val incoming = outgoing.copy(id = 102L, direction = PaymentDirection.INCOMING, amount = 3_250)
        val systemPositive = outgoing.copy(id = 103L, direction = PaymentDirection.SYSTEM, amount = 1_500, balanceAfter = null)
        val systemZero = outgoing.copy(id = 104L, direction = PaymentDirection.SYSTEM, amount = 0, balanceAfter = null)

        for (locale in locales) {
            val outgoingReceipt = TransactionsLogic.formatReceiptText(outgoing, zoneId = ZoneOffset.UTC, locale = locale)
            val expectedOutgoingAmount = LocaleFormatters.formatLinden(12_500, template = "-L$ %s", locale = locale)
            val expectedBalance = LocaleFormatters.formatLinden(45_000, locale = locale)
            assertTrue(
                "Expected outgoing amount '$expectedOutgoingAmount' for $locale in:\n$outgoingReceipt",
                outgoingReceipt.contains("Amount: $expectedOutgoingAmount"),
            )
            assertTrue(
                "Expected balance '$expectedBalance' for $locale in:\n$outgoingReceipt",
                outgoingReceipt.contains("Balance After: $expectedBalance"),
            )

            val incomingReceipt = TransactionsLogic.formatReceiptText(incoming, zoneId = ZoneOffset.UTC, locale = locale)
            val expectedIncomingAmount = LocaleFormatters.formatLinden(3_250, template = "+L$ %s", locale = locale)
            assertTrue(
                "Expected incoming amount '$expectedIncomingAmount' for $locale in:\n$incomingReceipt",
                incomingReceipt.contains("Amount: $expectedIncomingAmount"),
            )

            val systemPosReceipt = TransactionsLogic.formatReceiptText(systemPositive, zoneId = ZoneOffset.UTC, locale = locale)
            val expectedSystemPosAmount = LocaleFormatters.formatLinden(1_500, locale = locale)
            assertTrue(
                "Expected system amount '$expectedSystemPosAmount' for $locale in:\n$systemPosReceipt",
                systemPosReceipt.contains("Amount: $expectedSystemPosAmount"),
            )

            val systemZeroReceipt = TransactionsLogic.formatReceiptText(systemZero, zoneId = ZoneOffset.UTC, locale = locale)
            val expectedFallback = LocaleFormatters.lindenFallback(locale)
            assertTrue(
                "Expected placeholder 'Amount: $expectedFallback' for $locale in:\n$systemZeroReceipt",
                systemZeroReceipt.contains("Amount: $expectedFallback"),
            )
        }
    }

    @Test
    fun objectBonusDecimalRoundTripAndFilterWorkAcrossLocales() {
        val locales = listOf(
            Locale.forLanguageTag("en-US"),
            Locale.forLanguageTag("de-DE"),
            Locale.forLanguageTag("ar"),
        )
        val values = listOf(1.0f, 1.5f, 2.25f, 10.0f)
        for (locale in locales) {
            for (value in values) {
                val formatted = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = 2, locale = locale)
                val filtered = filterObjectBonusInput(formatted, locale = locale)
                assertEquals("Filter should preserve formatted bonus '$formatted' for $locale", formatted, filtered)
                val parsed = LocaleFormatters.parseDecimalFloat(filtered, locale = locale)
                assertNotNull("Expected parsed float for '$filtered' in $locale", parsed)
                assertEquals(value, parsed!!, 0.001f)
            }
        }

        // German comma and Arabic-Indic digits + Arabic decimal separator round-trip cleanly.
        assertEquals("1,75", filterObjectBonusInput("1,75.", locale = Locale.GERMANY))
        assertEquals(1.75f, LocaleFormatters.parseDecimalFloat("1,75", locale = Locale.GERMANY)!!, 0.001f)

        val arabicInput = "٢\u066B٥"
        assertEquals(arabicInput, filterObjectBonusInput("\u200F$arabicInput\u066B", locale = Locale.forLanguageTag("ar")))
        assertEquals(2.5f, LocaleFormatters.parseDecimalFloat(arabicInput, locale = Locale.forLanguageTag("ar"))!!, 0.001f)

        // Multiple separators are stripped to a single separator; empty/separator-only parses to null.
        assertEquals("1.25", filterObjectBonusInput("1.2.5", locale = Locale.US))
        assertNull(LocaleFormatters.parseDecimalFloat(".", locale = Locale.US))
    }

    @Test
    fun bidiIsolationHelpersWrapRtlTokensAndLeaveLtrUnchanged() {
        val ar = Locale.forLanguageTag("ar")
        val arEg = Locale.forLanguageTag("ar-EG")
        val he = Locale.forLanguageTag("he")

        assertTrue(LocaleFormatters.isRtlLocale(ar))
        assertTrue(LocaleFormatters.isRtlLocale(arEg))
        assertTrue(LocaleFormatters.isRtlLocale(he))
        assertFalse(LocaleFormatters.isRtlLocale(Locale.US))
        assertFalse(LocaleFormatters.isRtlLocale(Locale.GERMANY))
        assertFalse(LocaleFormatters.isRtlLocale(Locale.FRANCE))

        // LTR locales remain completely unchanged
        assertEquals("L$ 1,250", LocaleFormatters.isolateLtr("L$ 1,250", Locale.US))
        assertEquals("https://secondlife.com", LocaleFormatters.isolateLtr("https://secondlife.com", Locale.GERMANY))
        assertEquals("Alice Resident", LocaleFormatters.isolateBidi("Alice Resident", Locale.FRANCE))
        assertEquals("", LocaleFormatters.isolateLtr("", ar))
        assertEquals("", LocaleFormatters.isolateBidi("", ar))

        // RTL locales wrap LTR tokens in LRI/PDI and dynamic identifiers in FSI/PDI
        assertEquals("\u2066L$ 1,250\u2069", LocaleFormatters.isolateLtr("L$ 1,250", ar))
        assertEquals("\u2066https://secondlife.com\u2069", LocaleFormatters.isolateLtr("https://secondlife.com", arEg))
        assertEquals("\u2068Alice Resident\u2069", LocaleFormatters.isolateBidi("Alice Resident", ar))
        assertEquals("\u2068صندوق الرمل\u2069", LocaleFormatters.isolateBidi("صندوق الرمل", ar))
    }

    @Test
    fun bidiIsolationPreventsDoubleWrappingAndHandlesNestedTokens() {
        val ar = Locale.forLanguageTag("ar")

        val isolatedLtr = LocaleFormatters.isolateLtr("L$ 500", ar)
        assertEquals("\u2066L$ 500\u2069", isolatedLtr)
        assertEquals(isolatedLtr, LocaleFormatters.isolateLtr(isolatedLtr, ar))
        assertEquals(isolatedLtr, LocaleFormatters.isolateBidi(isolatedLtr, ar))

        val isolatedName = LocaleFormatters.isolateBidi("Alice Resident", ar)
        assertEquals("\u2068Alice Resident\u2069", isolatedName)
        assertEquals(isolatedName, LocaleFormatters.isolateBidi(isolatedName, ar))

        // Compound string with sibling isolates has depth dropping to 0 in the middle, so outer wrap still applies
        val siblingCompound = "\u2066L$ 500\u2069 · \u2066L$ 200\u2069"
        assertEquals("\u2066$siblingCompound\u2069", LocaleFormatters.isolateLtr(siblingCompound, ar))
        assertEquals("\u2068$siblingCompound\u2069", LocaleFormatters.isolateBidi(siblingCompound, ar))

        // Already outer-isolated string containing a nested isolate is not wrapped again
        val nestedIsolated = "\u2068Alice \u2066L$ 500\u2069\u2069"
        assertEquals(nestedIsolated, LocaleFormatters.isolateBidi(nestedIsolated, ar))
    }

    @Test
    fun formatLindenAndSignedLindenIsolateRtlWhilePreservingLtrOutputs() {
        val ar = Locale.forLanguageTag("ar")

        // LTR signed outputs remain plain without directional marks
        assertEquals("L$ 1,250", LocaleFormatters.formatSignedLinden(1_250, locale = Locale.US))
        assertEquals("+L$ 1,250", LocaleFormatters.formatSignedLinden(1_250, alwaysShowPositiveSign = true, locale = Locale.US))
        assertEquals("-L$ 250", LocaleFormatters.formatSignedLinden(-250, locale = Locale.US))
        assertEquals("-L$250", LocaleFormatters.formatSignedLinden(-250, spaceAfterSymbol = false, locale = Locale.US))
        assertEquals("L$ 0", LocaleFormatters.formatSignedLinden(0, locale = Locale.US))
        assertEquals("+L$ 0", LocaleFormatters.formatSignedLinden(0, alwaysShowPositiveSign = true, locale = Locale.US))
        assertEquals("-L$ 1.250", LocaleFormatters.formatSignedLinden(-1_250, locale = Locale.GERMANY))

        // Arabic RTL wraps formatLinden and formatSignedLinden in LRI..PDI with intact sign and L$ prefix
        val ar1250 = LocaleFormatters.formatInteger(1_250, ar)
        val ar250 = LocaleFormatters.formatInteger(250, ar)
        assertEquals("\u2066L$ $ar1250\u2069", LocaleFormatters.formatLinden(1_250, locale = ar))
        assertEquals("\u2066+L$ $ar1250\u2069", LocaleFormatters.formatSignedLinden(1_250, alwaysShowPositiveSign = true, locale = ar))
        assertEquals("\u2066-L$ $ar250\u2069", LocaleFormatters.formatSignedLinden(-250, locale = ar))
        assertEquals("\u2066-L$$ar250\u2069", LocaleFormatters.formatSignedLinden(-250, spaceAfterSymbol = false, locale = ar))

        // CommerceConfirmationDialogDefaults.formatSignedLinden also isolates in Arabic RTL
        assertEquals(
            "\u2066-L$ $ar250\u2069",
            CommerceConfirmationDialogDefaults.formatSignedLinden(-250, locale = ar),
        )
    }

    @Test
    fun parseDecimalStripsBidiIsolatesViaIsDirectionalMark() {
        val ar = Locale.forLanguageTag("ar")

        assertTrue(LocaleFormatters.isDirectionalMark(LocaleFormatters.LRI))
        assertTrue(LocaleFormatters.isDirectionalMark(LocaleFormatters.RLI))
        assertTrue(LocaleFormatters.isDirectionalMark(LocaleFormatters.FSI))
        assertTrue(LocaleFormatters.isDirectionalMark(LocaleFormatters.PDI))

        val isolatedNegative = LocaleFormatters.isolateLtr("-45.5", ar)
        val isolatedPositive = LocaleFormatters.isolateLtr("+12.25", ar)
        val isolatedArabicIndic = LocaleFormatters.isolateBidi("١٢٫٥٠", ar)

        assertEquals(-45.5, LocaleFormatters.parseDecimalDouble(isolatedNegative, ar)!!, 0.001)
        assertEquals(-45.5f, LocaleFormatters.parseDecimalFloat(isolatedNegative, ar)!!, 0.001f)
        assertEquals(12.25, LocaleFormatters.parseDecimalDouble(isolatedPositive, ar)!!, 0.001)
        assertEquals(12.25f, LocaleFormatters.parseDecimalFloat(isolatedPositive, ar)!!, 0.001f)
        assertEquals(12.5, LocaleFormatters.parseDecimalDouble(isolatedArabicIndic, ar)!!, 0.001)
    }

    @Test
    fun directionalArrowAndLindenFallbackAdaptToRtlAndLiveLocaleSwitches() {
        val enUs = Locale.forLanguageTag("en-US")
        val ar = Locale.forLanguageTag("ar")
        val arEg = Locale.forLanguageTag("ar-EG")
        val he = Locale.forLanguageTag("he")

        assertEquals("→", LocaleFormatters.directionalArrow(enUs))
        assertEquals("→", LocaleFormatters.directionalArrow(Locale.GERMANY))
        assertEquals("→", LocaleFormatters.directionalArrow(Locale.FRANCE))
        assertEquals("←", LocaleFormatters.directionalArrow(ar))
        assertEquals("←", LocaleFormatters.directionalArrow(arEg))
        assertEquals("←", LocaleFormatters.directionalArrow(he))

        assertEquals("L$ —", LocaleFormatters.lindenFallback(enUs))
        assertEquals("L$ —", LocaleFormatters.lindenFallback(Locale.GERMANY))
        assertEquals("\u2066L$ —\u2069", LocaleFormatters.lindenFallback(ar))
        assertEquals("\u2066L$ —\u2069", LocaleFormatters.lindenFallback(arEg))

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(enUs)
            assertEquals("→", LocaleFormatters.directionalArrow())
            assertEquals("L$ —", LocaleFormatters.lindenFallback())
            assertEquals("3D Mesh (.dae → glTF 2.0 / LLMesh)", UploadAssetKind.MESH.title)
            assertEquals("Audio Clip (.wav → Vorbis)", UploadAssetKind.SOUND.title)

            Locale.setDefault(ar)
            assertEquals("←", LocaleFormatters.directionalArrow())
            assertEquals("\u2066L$ —\u2069", LocaleFormatters.lindenFallback())
            assertEquals("3D Mesh (.dae ← glTF 2.0 / LLMesh)", UploadAssetKind.MESH.title)
            assertEquals("Audio Clip (.wav ← Vorbis)", UploadAssetKind.SOUND.title)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun auditedCurrencyAndArrowSurfacesIsolateAndMirrorInArabicWhilePreservingLtr() {
        val enUs = Locale.forLanguageTag("en-US")
        val ar = Locale.forLanguageTag("ar")

        // PrivacyShieldState: real balance, null fallback, and masked balance
        val shieldOff = PrivacyShieldState(manualEnabled = false)
        val shieldOn = PrivacyShieldState(manualEnabled = true)
        assertEquals("L$ 4,250", shieldOff.formatBalance(4250, locale = enUs))
        assertEquals("L$ —", shieldOff.formatBalance(null, locale = enUs))
        assertEquals("L$ ••••", shieldOn.formatBalance(4250, locale = enUs))
        val arBalance = shieldOff.formatBalance(4250, locale = ar)
        assertEquals(LocaleFormatters.formatLinden(4250, locale = ar), arBalance)
        assertTrue(arBalance.startsWith("\u2066") && arBalance.endsWith("\u2069"))
        assertEquals("\u2066L$ —\u2069", shieldOff.formatBalance(null, locale = ar))
        assertEquals("\u2066L$ ••••\u2069", shieldOn.formatBalance(4250, locale = ar))

        // BuyLandModalDefaults: shortfall currency isolation
        val shortfallReason = ParcelPurchaseValidationResult.InsufficientBalance(
            required = 2_000,
            available = 750,
        )
        assertEquals(
            UiText.StringResource(
                app.linkpoint.viewer.R.string.commerce_buy_land_validation_insufficient_balance,
                LocaleFormatters.formatLinden(1_250, locale = enUs),
            ),
            BuyLandModalDefaults.validationSummary(shortfallReason, locale = enUs),
        )
        val arShortfall = LocaleFormatters.formatLinden(1_250, locale = ar)
        assertEquals(
            UiText.StringResource(
                app.linkpoint.viewer.R.string.commerce_buy_land_validation_insufficient_balance,
                arShortfall,
            ),
            BuyLandModalDefaults.validationSummary(shortfallReason, locale = ar),
        )

        // BackgroundNotificationManager: script teleport arrow mirroring & BiDi name isolation
        val tpRequest = ScriptTeleportRequestEvent(
            objectName = "Teleporter Pad",
            simName = "Sandbox Plaza",
            x = 128,
            y = 64,
            z = 25,
        )
        assertEquals(
            "Teleporter Pad → Sandbox Plaza (128, 64, 25)",
            BackgroundNotificationManager.formatScriptTeleportRequestLine(tpRequest, locale = enUs),
        )
        assertEquals(
            "\u2068Teleporter Pad\u2069 ← \u2068Sandbox Plaza\u2069 (128, 64, 25)",
            BackgroundNotificationManager.formatScriptTeleportRequestLine(tpRequest, locale = ar),
        )
    }

    @Test
    fun pipBoyBalanceValueStripsBidiIsolatesAndLindenPrefixAcrossLocales() {
        val enUs = Locale.forLanguageTag("en-US")
        val ar = Locale.forLanguageTag("ar")

        // LTR balance from LocaleFormatters.formatLinden strips L$ and preserves numeric grouping
        assertEquals("1,250", formatPipBoyBalanceValue(LocaleFormatters.formatLinden(1_250, locale = enUs)))
        assertEquals("—", formatPipBoyBalanceValue(LocaleFormatters.lindenFallback(enUs)))

        // Arabic RTL balance wrapped in LRI/PDI strips directional marks AND L$ without doubling prefix
        val arFormatted = LocaleFormatters.formatLinden(1_250, locale = ar)
        assertTrue(arFormatted.startsWith("\u2066L$"))
        assertEquals(LocaleFormatters.formatInteger(1_250, ar), formatPipBoyBalanceValue(arFormatted))
        assertFalse(formatPipBoyBalanceValue(arFormatted).contains("L$"))

        // Arabic RTL fallback and blank/prefix-only inputs yield clean em-dash fallback
        assertEquals("—", formatPipBoyBalanceValue(LocaleFormatters.lindenFallback(ar)))
        assertEquals("—", formatPipBoyBalanceValue(""))
        assertEquals("—", formatPipBoyBalanceValue("   "))
        assertEquals("—", formatPipBoyBalanceValue("\u2066L$\u2069"))
    }

    @Test
    fun formatPipBoyBalanceLabelIsolatesLindenPrefixInRtlLocaleOrForceRtlLayout() {
        val enUs = Locale.forLanguageTag("en-US")
        val ar = Locale.forLanguageTag("ar")
        val arEg = Locale.forLanguageTag("ar-EG")
        val he = Locale.forLanguageTag("he")

        // LTR layout + LTR locale leaves raw "L$" unchanged for TalkBack and display.
        assertEquals("L$", formatPipBoyBalanceLabel(isRtlLayout = false, locale = enUs))
        assertEquals("L$", formatPipBoyBalanceLabel(isRtlLayout = false, locale = Locale.GERMANY))

        // RTL locales isolate L$ with LRI..PDI even if layout flag is false.
        assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = false, locale = ar))
        assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = false, locale = arEg))
        assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = false, locale = he))

        // Force-RTL (ldrtl with LTR locale) isolates L$ with LRI..PDI.
        assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = true, locale = enUs))
        assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = true, locale = ar))

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(enUs)
            assertEquals("L$", formatPipBoyBalanceLabel())
            assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel(isRtlLayout = true))

            Locale.setDefault(ar)
            assertEquals("\u2066L$\u2069", formatPipBoyBalanceLabel())
        } finally {
            Locale.setDefault(previous)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class LocaleFormattersRtlRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun arabicCommerceStringsPreserveIsolatedArgumentsWithoutXmlControlMarks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ar = Locale.forLanguageTag("ar")
        val arConfig = Configuration(app.resources.configuration).apply { setLocale(ar) }
        val arContext = app.createConfigurationContext(arConfig)
        val arResources = arContext.resources

        val formattedPrice = LocaleFormatters.formatInteger(1_250, ar)
        val confirmPrice = arResources.getString(
            R.string.commerce_buy_land_confirm_price,
            LocaleFormatters.isolateLtr(formattedPrice, ar),
        )
        assertTrue(
            "Expected LRI/PDI around Arabic buy-land price, got: $confirmPrice",
            confirmPrice.contains("\u2066$formattedPrice\u2069"),
        )

        val biometricSubtitle = arResources.getString(
            R.string.commerce_linden_payment_biometric_subtitle,
            500,
            LocaleFormatters.isolateBidi("Alice Resident", ar),
        )
        assertTrue(
            "Expected FSI/PDI around English recipient name in Arabic biometric subtitle, got: $biometricSubtitle",
            biometricSubtitle.contains("\u2068Alice Resident\u2069"),
        )

        val duplicateWarning = arResources.getString(
            R.string.commerce_guardrail_duplicate_detected,
            250,
            LocaleFormatters.isolateBidi("Alice Resident", ar),
            LocaleFormatters.isolateLtr("14:30:00", ar),
        )
        assertTrue(duplicateWarning.contains("\u2068Alice Resident\u2069"))
        assertTrue(duplicateWarning.contains("\u206614:30:00\u2069"))

        val pendingTpChip = arResources.getString(
            FeatureSocialR.string.social_chat_im_chip_pending_tp,
            LocaleFormatters.isolateBidi("Alice Resident", ar),
        )
        assertTrue(pendingTpChip.contains("\u2068Alice Resident\u2069"))

        val estateBanConfirm = arResources.getString(
            R.string.radar_estate_ban_confirm_message,
            LocaleFormatters.isolateBidi("Bob Resident", ar),
        )
        assertTrue(estateBanConfirm.contains("\u2068Bob Resident\u2069"))

        val scriptOwnerSubtitle = arResources.getString(
            R.string.shell_notification_center_owner,
            LocaleFormatters.isolateBidi("Vendor Prim", ar),
            LocaleFormatters.isolateBidi("Alice Resident", ar),
        )
        assertTrue(scriptOwnerSubtitle.contains("\u2068Vendor Prim\u2069"))
        assertTrue(scriptOwnerSubtitle.contains("\u2068Alice Resident\u2069"))

        val groupNoticeSubject = arResources.getString(
            R.string.notif_group_notice_subject,
            LocaleFormatters.isolateBidi("Builders Guild", ar),
        )
        assertTrue(groupNoticeSubject.contains("\u2068Builders Guild\u2069"))
    }

    @Test
    fun eventCalendarCoverChargeIsolatesLindenAmountInArabicAndPreservesLtr() {
        val enUs = Locale.forLanguageTag("en-US")
        val ar = Locale.forLanguageTag("ar")
        val eventInfo = EventDirectoryInfo(
            eventId = 99L,
            creator = "Alice Resident",
            name = "Live Jazz",
            category = "Music",
            description = "Evening set",
            date = "2026-06-15",
            dateUtc = 1_781_535_600L,
            durationMinutes = 60L,
            cover = 1L,
            amount = 250L,
            simName = "Jazz Island",
            globalX = 256_128.0,
            globalY = 256_064.0,
            globalZ = 25.0,
            eventFlags = 0L,
        )
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(enUs)
            val enDraft = requireNotNull(EventCalendarIntents.fromEventDirectoryInfo(eventInfo))
            assertTrue(enDraft.description.contains("Cover: L$250"))

            Locale.setDefault(ar)
            val arDraft = requireNotNull(EventCalendarIntents.fromEventDirectoryInfo(eventInfo))
            val expectedArCover = LocaleFormatters.formatLinden(250L, template = "L$%s", locale = ar)
            assertTrue(expectedArCover.startsWith("\u2066L$") && expectedArCover.endsWith("\u2069"))
            assertTrue(arDraft.description.contains("Cover: $expectedArCover"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun spendGuardrailBannerIsolatesDuplicateRecipientAndTimestampInArabicLocale() {
        val previous = Locale.getDefault()
        val ar = Locale.forLanguageTag("ar")
        try {
            Locale.setDefault(ar)
            val duplicateNotice = PaymentNotice(
                id = 7L,
                direction = PaymentDirection.OUTGOING,
                targetId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                targetName = "Alice Resident",
                isResident = true,
                amount = 250,
                status = PaymentStatus.CONFIRMED,
                timestampMs = Instant.parse("2026-06-15T14:30:00Z").toEpochMilli(),
            )
            val evaluation = SpendGuardrailEvaluation(
                todayOutflowLinden = 250,
                projectedDailyOutflowLinden = 500,
                dailyCapLinden = 0,
                singlePaymentThresholdLinden = 0,
                exceedsDailyCap = false,
                exceedsSinglePaymentThreshold = false,
                recentDuplicate = duplicateNotice,
                mode = SpendGuardrailMode.SOFT_WARNING,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SpendGuardrailBanner(
                        evaluation = evaluation,
                        paymentAmount = 250,
                        acknowledged = false,
                        onAcknowledgedChange = {},
                        bannerTestTag = "rtl_guardrail_banner",
                        ackToggleTestTag = "rtl_guardrail_ack",
                    )
                }
            }

            val _ = composeRule
                .onNodeWithText("\u2068Alice Resident\u2069", substring = true)
                .assertIsDisplayed()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun pipBoyTelemetryCellRendersSingleLindenLabelWithoutDoubledPrefixInArabic() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previous = Locale.getDefault()
        val ar = Locale.forLanguageTag("ar")
        try {
            Locale.setDefault(ar)
            val expectedNumeric = LocaleFormatters.formatInteger(1_250, ar)
            val rtlBalance = LocaleFormatters.formatLinden(1_250, locale = ar)
            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "World",
                    subtitle = "Connected",
                    balance = rtlBalance,
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.INVENTORY,
                    onSelectDestination = {},
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            composeRule.onAllNodes(inTelemetryBar and hasText("L$", substring = true)).assertCountEquals(1)
            val _ = composeRule.onNode(inTelemetryBar and hasText(expectedNumeric)).assertIsDisplayed()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun themedDateTimePickerRowRefreshesDateAndTimeLabelsOnRuntimeLocaleChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val dateTime = LocalDateTime.of(2026, 6, 15, 15, 30)
        val is24Hour = AndroidDateFormat.is24HourFormat(app)
        val enUs = Locale.US
        val deDe = Locale.GERMANY
        val expectedEnDate = formatPickerDateLabel(dateTime.toLocalDate(), locale = enUs)
        val expectedDeDate = formatPickerDateLabel(dateTime.toLocalDate(), locale = deDe)
        val expectedEnTime = formatPickerTimeLabel(dateTime.toLocalTime(), is24Hour = is24Hour, locale = enUs)
        val expectedDeTime = formatPickerTimeLabel(dateTime.toLocalTime(), is24Hour = is24Hour, locale = deDe)
        assertNotEquals(expectedEnDate, expectedDeDate)

        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(enUs) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDateTimePickerRow(
                        dateTime = dateTime,
                        onDateTimeChange = {},
                        dateLabel = "Date",
                        timeLabel = "Time",
                        dateTestTag = "locale_switch_date_trigger",
                        timeTestTag = "locale_switch_time_trigger",
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("locale_switch_date_trigger")
            .assertIsDisplayed()
            .assertTextContains(expectedEnDate, substring = true)
        val _ = composeRule.onNodeWithTag("locale_switch_time_trigger")
            .assertIsDisplayed()
            .assertTextContains(expectedEnTime, substring = true)

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(deDe) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("locale_switch_date_trigger")
            .assertIsDisplayed()
            .assertTextContains(expectedDeDate, substring = true)
        val _ = composeRule.onNodeWithTag("locale_switch_time_trigger")
            .assertIsDisplayed()
            .assertTextContains(expectedDeTime, substring = true)
    }

    @Test
    fun worldMapPhotoMemorySheetRefreshesDateAndChipTimestampsOnRuntimeLocaleChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_locale_switch_photo_memory"))
        val _ = store.clearAllGrids()
        val scope = "agni_locale_photo_memory"
        val ts1 = Instant.parse("2026-06-15T15:30:00Z").toEpochMilli()
        val ts2 = Instant.parse("2026-06-18T10:15:00Z").toEpochMilli()
        val entry1 = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap1.jpg", Uri.parse("content://media/external/images/media/901")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(ts1),
            ),
            thumbnailWebpBytes = null,
        )
        val entry2 = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap2.jpg", Uri.parse("content://media/external/images/media/902")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 130,
                y = 130,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(ts2),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry1, entry2)).single()
        val activeTs = pin.entries.first().capturedAtEpochMs
        val allCapturedAt = pin.entries.map { it.capturedAtEpochMs }

        val enUs = Locale.US
        val deDe = Locale.GERMANY
        val expectedEnDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, enUs).format(Date(activeTs))
        val expectedDeDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, deDe).format(Date(activeTs))
        val expectedEnChip = WorldMapPhotoMemoryLogic.formatChipTimestamp(activeTs, allCapturedAt, locale = enUs)
        val expectedDeChip = WorldMapPhotoMemoryLogic.formatChipTimestamp(activeTs, allCapturedAt, locale = deDe)
        assertNotEquals(expectedEnDate, expectedDeDate)
        assertNotEquals(expectedEnChip, expectedDeChip)

        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(enUs) })

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        WorldMapPhotoMemorySheet(
                            pin = pin,
                            accountScope = scope,
                            journalStore = store,
                            onTeleport = {},
                            onCopySlurl = {},
                            onRemoveEntry = {},
                            onDismiss = {},
                        )
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("world_map_photo_memory_date")
                .assertIsDisplayed()
                .assertTextContains(expectedEnDate, substring = true)
            val _ = composeRule.onNodeWithTag("world_map_photo_memory_chip_${pin.entries.first().id}")
                .assertIsDisplayed()
                .assertTextContains(expectedEnChip, substring = true)

            activeConfig = Configuration(app.resources.configuration).apply { setLocale(deDe) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_map_photo_memory_date")
                .assertIsDisplayed()
                .assertTextContains(expectedDeDate, substring = true)
            val _ = composeRule.onNodeWithTag("world_map_photo_memory_chip_${pin.entries.first().id}")
                .assertIsDisplayed()
                .assertTextContains(expectedDeChip, substring = true)
        } finally {
            val _ = store.clearAllGrids()
        }
    }

    @Test
    fun offlineTravelJournalTabRefreshesDateLabelOnRuntimeLocaleChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.snapshotJournalStore.clearAllGrids()
        val scope = host.prefs.canonicalAccountScope("agni", "Locale Test")
        val account = OfflineHubAccountOption(
            canonicalScope = scope,
            legacyAccountKey = scope,
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Locale Test",
        )
        val capturedAtMs = Instant.parse("2026-06-15T15:30:00Z").toEpochMilli()
        val entry = host.snapshotJournalStore.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("journal_locale.jpg", Uri.parse("content://media/external/images/media/903")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(capturedAtMs),
            ),
            thumbnailWebpBytes = null,
        )

        val enUs = Locale.US
        val deDe = Locale.GERMANY
        val expectedEnDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, enUs).format(Date(capturedAtMs))
        val expectedDeDate = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, deDe).format(Date(capturedAtMs))
        assertNotEquals(expectedEnDate, expectedDeDate)

        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(enUs) })

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineTravelJournalTab(
                            host = host,
                            account = account,
                            onConnectAndTeleport = {},
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("offline_hub_journal_card_${entry.id}").assertIsDisplayed()
                }.isSuccess
            }
            val _ = composeRule.onNodeWithText(expectedEnDate, substring = true).assertIsDisplayed()

            activeConfig = Configuration(app.resources.configuration).apply { setLocale(deDe) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText(expectedDeDate, substring = true).assertIsDisplayed()
        } finally {
            val _ = host.snapshotJournalStore.clearAllGrids()
        }
    }

    @Test
    fun protectedFoldersSheetRefreshesCollationOrderOnRuntimeLocaleChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val aepfelId = UUID.fromString("00000000-0000-4000-8000-0000000000b1")
        val zebraId = UUID.fromString("00000000-0000-4000-8000-0000000000b2")
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                zebraId to InventoryFolder(zebraId, rootId, "Zebra", -1, 1),
                aepfelId to InventoryFolder(aepfelId, rootId, "Äpfel", -1, 1),
            ),
            loaded = setOf(rootId, zebraId, aepfelId),
            userProtectedFolderIds = setOf(zebraId, aepfelId),
        )

        // In German ("de"), "Äpfel" sorts before "Zebra". In Swedish ("sv"), "Zebra" sorts before "Äpfel".
        val deLocale = Locale.forLanguageTag("de")
        val svLocale = Locale.forLanguageTag("sv")
        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(deLocale) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ProtectedFoldersSheet(
                        inv = inv,
                        onOpenFolder = {},
                        onUnprotectFolder = {},
                        onDismiss = {},
                    )
                }
            }
        }

        val deAepfelTop = composeRule.onNodeWithTag("protected_folder_row_$aepfelId").assertIsDisplayed().getBoundsInRoot().top
        val deZebraTop = composeRule.onNodeWithTag("protected_folder_row_$zebraId").assertIsDisplayed().getBoundsInRoot().top
        assertTrue(
            "Expected Äpfel ($deAepfelTop) above Zebra ($deZebraTop) in German locale",
            deAepfelTop < deZebraTop,
        )

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(svLocale) }
        composeRule.waitForIdle()

        val svAepfelTop = composeRule.onNodeWithTag("protected_folder_row_$aepfelId").assertIsDisplayed().getBoundsInRoot().top
        val svZebraTop = composeRule.onNodeWithTag("protected_folder_row_$zebraId").assertIsDisplayed().getBoundsInRoot().top
        assertTrue(
            "Expected Zebra ($svZebraTop) above Äpfel ($svAepfelTop) in Swedish locale",
            svZebraTop < svAepfelTop,
        )
    }
}
