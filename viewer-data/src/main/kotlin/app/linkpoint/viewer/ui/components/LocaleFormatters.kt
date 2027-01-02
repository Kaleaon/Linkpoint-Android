package app.linkpoint.viewer.ui.components

import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.locale.AppLanguages
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/**
 * Stateless, locale-aware formatting helpers for user-facing Compose UI text.
 *
 * Every function resolves [Locale.getDefault] at call time (instead of caching a top-level
 * formatter) so Android per-app language switches take effect immediately without restarting
 * the process. Pass an explicit [locale] in unit tests for deterministic assertions.
 */
object LocaleFormatters {

    /** Returns the active JVM default [Locale] at call time for non-Context formatting helpers. */
    fun defaultLocale(): Locale = Locale.getDefault()

    /** Format an [Int] with locale-appropriate grouping separators (e.g., `12,500` or `12.500`). */
    fun formatInteger(
        value: Int,
        locale: Locale = Locale.getDefault(),
    ): String = NumberFormat.getIntegerInstance(locale).format(value)

    /** Format a [Long] with locale-appropriate grouping separators. */
    fun formatInteger(
        value: Long,
        locale: Locale = Locale.getDefault(),
    ): String = NumberFormat.getIntegerInstance(locale).format(value)

    /**
     * Format a floating-point [value] with [decimals] fixed fractional digits using [locale].
     * Supply a localized [template] (default `"%s"`) so translators can control spacing and unit order.
     */
    fun formatDecimal(
        value: Double,
        decimals: Int = 2,
        template: String = "%s",
        locale: Locale = Locale.getDefault(),
    ): String {
        val formatted = String.format(locale, "%.${decimals.coerceAtLeast(0)}f", value)
        return applyTemplate(formatted, template, locale, numericValue = value)
    }

    /** Convenience overload for [Float] values. */
    fun formatDecimal(
        value: Float,
        decimals: Int = 2,
        template: String = "%s",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(value.toDouble(), decimals = decimals, template = template, locale = locale)

    /**
     * Format a floating-point [value] with an explicit `+`/`-` sign and [decimals] fractional digits.
     */
    fun formatSignedDecimal(
        value: Double,
        decimals: Int = 2,
        template: String = "%s",
        locale: Locale = Locale.getDefault(),
    ): String {
        val formatted = String.format(locale, "%+.${decimals.coerceAtLeast(0)}f", value)
        return applyTemplate(formatted, template, locale, numericValue = value)
    }

    /** Convenience overload for [Float] values. */
    fun formatSignedDecimal(
        value: Float,
        decimals: Int = 2,
        template: String = "%s",
        locale: Locale = Locale.getDefault(),
    ): String = formatSignedDecimal(value.toDouble(), decimals = decimals, template = template, locale = locale)

    /**
     * Format a decimal without grouping separators and trim trailing fractional zeros and the
     * active [locale] decimal separator (for editable numeric inputs that must round-trip cleanly).
     */
    fun formatTrimmedDecimal(
        value: Double,
        maxDecimals: Int = 2,
        locale: Locale = Locale.getDefault(),
    ): String {
        val decimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        val raw = String.format(locale, "%.${maxDecimals.coerceAtLeast(0)}f", value)
        if (decimalSeparator !in raw) return raw
        return raw.trimEnd('0').trimEnd(decimalSeparator)
    }

    /**
     * Parse a user-entered decimal string into a finite [Double] using [locale].
     *
     * Trims whitespace and Unicode directional marks, accepts an optional leading `+`, `-`,
     * Unicode minus `−` (`U+2212`), or [locale] minus sign, converts Unicode decimal digits via
     * [Character.digit], and normalizes at most one decimal separator matching `.`, `,`, `٫`
     * (`U+066B`), or the active [locale]'s [DecimalFormatSymbols.decimalSeparator]. Returns `null`
     * for blank strings, strings without digits, multiple or mixed separators, non-finite values
     * (`NaN`, `Infinity`, overflow), or trailing/non-numeric characters.
     */
    fun parseDecimalDouble(
        raw: String,
        locale: Locale = Locale.getDefault(),
    ): Double? = normalizeDecimalString(raw, locale)?.toDoubleOrNull()?.takeIf(Double::isFinite)

    /**
     * Parse a user-entered decimal string into a finite [Float] using [locale].
     *
     * See [parseDecimalDouble] for supported digits, separators, and rejection rules.
     */
    fun parseDecimalFloat(
        raw: String,
        locale: Locale = Locale.getDefault(),
    ): Float? = normalizeDecimalString(raw, locale)?.toFloatOrNull()?.takeIf(Float::isFinite)

    /**
     * Format a Linden Dollar amount with locale-aware grouping separators (default `"L$ %s"`).
     * Wraps the formatted currency token in LRI/PDI when [locale] is RTL so `L$` and digits stay
     * visually atomic, while leaving LTR outputs unchanged.
     */
    fun formatLinden(
        amount: Int,
        template: String = "L$ %s",
        locale: Locale = Locale.getDefault(),
    ): String = isolateLtr(applyTemplate(formatInteger(amount, locale), template, locale), locale)

    /** Convenience [Long] overload of [formatLinden]. */
    fun formatLinden(
        amount: Long,
        template: String = "L$ %s",
        locale: Locale = Locale.getDefault(),
    ): String = isolateLtr(applyTemplate(formatInteger(amount, locale), template, locale), locale)

    /**
     * Format the unknown/unavailable Linden Dollar fallback (`"L$ —"`), wrapped in LRI/PDI when
     * [locale] is RTL so the currency prefix and em-dash stay visually atomic while leaving LTR
     * outputs unchanged.
     */
    fun lindenFallback(locale: Locale = Locale.getDefault()): String = isolateLtr(LINDEN_FALLBACK, locale)

    /**
     * Return a locale-aware directional flow arrow: `"←"` in RTL locales (matching `values-ar`
     * string catalogs) and `"→"` in LTR locales.
     */
    fun directionalArrow(locale: Locale = Locale.getDefault()): String = if (isRtlLocale(locale)) RTL_ARROW else LTR_ARROW

    /**
     * Format a signed Linden Dollar amount as an atomic LTR currency token (isolated with LRI/PDI
     * when [locale] is RTL). Negative values render with a leading `-` before `L$` (e.g.,
     * `-L$ 250` or `-L$250`), while non-negative values render with `+L$` when
     * [alwaysShowPositiveSign] is `true` or plain `L$` otherwise.
     */
    fun formatSignedLinden(
        amount: Int,
        alwaysShowPositiveSign: Boolean = false,
        spaceAfterSymbol: Boolean = true,
        locale: Locale = Locale.getDefault(),
    ): String {
        val separator = if (spaceAfterSymbol) " " else ""
        val magnitude = formatInteger(abs(amount.toLong()), locale)
        val formatted = when {
            amount < 0 -> "-L$$separator$magnitude"
            alwaysShowPositiveSign -> "+L$$separator$magnitude"
            else -> "L$$separator$magnitude"
        }
        return isolateLtr(formatted, locale)
    }

    /** Returns `true` when [locale] uses a Right-to-Left script (e.g. Arabic, Hebrew, Persian). */
    fun isRtlLocale(locale: Locale = Locale.getDefault()): Boolean = AppLanguages.isRtl(AppLanguages.SYSTEM_DEFAULT_TAG, systemLocale = locale)

    /**
     * Wrap an inherently Left-to-Right token (such as an `L$` currency value, signed number,
     * timestamp, or URL) in Unicode LRI/PDI (`U+2066`..`U+2069`) when [locale] is RTL.
     *
     * Returns [text] unchanged for LTR locales, empty strings, or strings already wrapped in an
     * outer LRI/PDI isolate.
     */
    fun isolateLtr(
        text: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (text.isEmpty() || !isRtlLocale(locale) || hasOuterIsolate(text, LRI)) return text
        return "$LRI$text$PDI"
    }

    /**
     * Wrap a dynamic identifier (such as an avatar, group, object, parcel, or region name) in
     * Unicode FSI/PDI (`U+2068`..`U+2069`) when [locale] is RTL so its own script direction is
     * inferred independently without scrambling surrounding prose.
     *
     * Returns [text] unchanged for LTR locales, empty strings, or strings already wrapped in an
     * outer directional isolate (`LRI`, `RLI`, or `FSI` matched with `PDI`).
     */
    fun isolateBidi(
        text: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (text.isEmpty() || !isRtlLocale(locale) || hasOuterIsolate(text)) return text
        return "$FSI$text$PDI"
    }

    /** Format a byte count into B / KB / MB using [locale] and optional localized unit templates. */
    fun formatByteSize(
        bytes: Int,
        bytesTemplate: String = "%s B",
        kilobytesTemplate: String = "%s KB",
        megabytesTemplate: String = "%s MB",
        locale: Locale = Locale.getDefault(),
    ): String = formatByteSize(
        bytes = bytes.toLong(),
        bytesTemplate = bytesTemplate,
        kilobytesTemplate = kilobytesTemplate,
        megabytesTemplate = megabytesTemplate,
        megabytesDecimals = 2,
        locale = locale,
    )

    /**
     * Format a byte count into B / KB / MB using [locale] and optional localized unit templates.
     * Negative byte counts are clamped to zero.
     */
    fun formatByteSize(
        bytes: Long,
        bytesTemplate: String = "%s B",
        kilobytesTemplate: String = "%s KB",
        megabytesTemplate: String = "%s MB",
        megabytesDecimals: Int = 2,
        locale: Locale = Locale.getDefault(),
    ): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> applyTemplate(formatInteger(safe, locale), bytesTemplate, locale)
            safe < 1024L * 1024L -> formatDecimal(safe / 1024.0, decimals = 1, template = kilobytesTemplate, locale = locale)
            else -> formatDecimal(safe / (1024.0 * 1024.0), decimals = megabytesDecimals, template = megabytesTemplate, locale = locale)
        }
    }

    /** Format a duration in seconds with [decimals] fixed fractional digits (default `"%ss"`). */
    fun formatDurationSeconds(
        seconds: Float,
        decimals: Int = 2,
        template: String = "%ss",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(seconds, decimals = decimals, template = template, locale = locale)

    /** Format a millisecond media playback position as `MM:SS` (or `H:MM:SS` when >= 1 hour). */
    fun formatMediaDuration(
        positionMs: Long,
        locale: Locale = Locale.getDefault(),
    ): String {
        val totalSeconds = positionMs.coerceAtLeast(0L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(locale, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(locale, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Format a non-negative elapsed duration in seconds into a compact relative age label
     * (e.g. `"Just now"`, `"15m ago"`, `"2h ago"`, `"3d ago"`, `"2mo ago"`).
     *
     * Numeric counts are formatted with [formatInteger] for [locale] and wrapped with
     * [isolateLtr] in RTL locales so digits and localized units render cleanly. Pass
     * [monthsTemplate] = `null` to cap buckets at days.
     */
    fun formatRelativeAgeSeconds(
        elapsedSeconds: Long,
        justNowLabel: String = "Just now",
        minutesTemplate: String = "%1\$sm ago",
        hoursTemplate: String = "%1\$sh ago",
        daysTemplate: String = "%1\$sd ago",
        monthsTemplate: String? = "%1\$smo ago",
        locale: Locale = Locale.getDefault(),
    ): String {
        val diff = elapsedSeconds.coerceAtLeast(0L)
        return when {
            diff < 60L -> justNowLabel

            diff < 3_600L -> applyTemplate(
                isolateLtr(formatInteger(diff / 60L, locale), locale),
                minutesTemplate,
                locale,
            )

            diff < 86_400L -> applyTemplate(
                isolateLtr(formatInteger(diff / 3_600L, locale), locale),
                hoursTemplate,
                locale,
            )

            monthsTemplate == null || diff < 30L * 86_400L -> applyTemplate(
                isolateLtr(formatInteger(diff / 86_400L, locale), locale),
                daysTemplate,
                locale,
            )

            else -> applyTemplate(
                isolateLtr(formatInteger(diff / (30L * 86_400L), locale), locale),
                monthsTemplate,
                locale,
            )
        }
    }

    /** Format an epoch-millisecond timestamp using the locale's [FormatStyle.MEDIUM] time style. */
    fun formatLocalizedTime(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = Instant.ofEpochMilli(timestampMs)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(locale))

    /** Format an epoch-millisecond timestamp using the locale's [FormatStyle.SHORT] time style. */
    fun formatLocalizedShortTime(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = Instant.ofEpochMilli(timestampMs)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

    /** Format an [Instant] as a 24-hour `HH:mm` clock readout in [zoneId] using [locale] digits and symbols. */
    fun format24HourClock(
        instant: Instant,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = instant
        .atZone(zoneId)
        .format(
            DateTimeFormatter.ofPattern("HH:mm", locale)
                .withDecimalStyle(DecimalStyle.of(locale)),
        )

    /**
     * Format an epoch-millisecond timestamp using locale-appropriate date and time styles
     * (defaulting to [FormatStyle.SHORT] for both date and time).
     */
    fun formatLocalizedDateTime(
        timestampMs: Long,
        dateStyle: FormatStyle = FormatStyle.SHORT,
        timeStyle: FormatStyle = FormatStyle.SHORT,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = Instant.ofEpochMilli(timestampMs)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofLocalizedDateTime(dateStyle, timeStyle).withLocale(locale))

    /** Format a [LocalDate] with an explicit [pattern] under [locale]. */
    fun formatLocalizedDate(
        date: LocalDate,
        pattern: String,
        locale: Locale = Locale.getDefault(),
    ): String = DateTimeFormatter.ofPattern(pattern, locale).format(date)

    /** Format millimeters with 1 decimal place (default `"%s mm"`). */
    fun formatMillimeters(
        millimeters: Float,
        template: String = "%s mm",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(millimeters, decimals = 1, template = template, locale = locale)

    /** Format meters with 1 decimal place (default `"%s m"`). */
    fun formatMeters(
        meters: Float,
        template: String = "%s m",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(meters, decimals = 1, template = template, locale = locale)

    /** Format signed meters with 2 decimal places (default `"%s m"`). */
    fun formatSignedMeters(
        meters: Float,
        template: String = "%s m",
        locale: Locale = Locale.getDefault(),
    ): String = formatSignedDecimal(meters, decimals = 2, template = template, locale = locale)

    /** Format a scale/speed multiplier with 2 decimal places (default `"%sx"`). */
    fun formatMultiplier(
        multiplier: Float,
        template: String = "%sx",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(multiplier, decimals = 2, template = template, locale = locale)

    /** Format milliseconds with 1 decimal place (default `"%s ms"`). */
    fun formatMilliseconds(
        milliseconds: Float,
        template: String = "%s ms",
        locale: Locale = Locale.getDefault(),
    ): String = formatDecimal(milliseconds, decimals = 1, template = template, locale = locale)

    /** Format a multi-argument [pattern] using the active or supplied [locale]. */
    fun format(
        pattern: String,
        vararg args: Any?,
        locale: Locale = Locale.getDefault(),
    ): String = String.format(locale, pattern, *args)

    /**
     * Parse a user-entered floating-point string safely under [locale], accepting both
     * the active locale's decimal separator (e.g. `,` in de/fr/es/pt-BR/ru/it) and `.`
     * while rejecting NaN, infinity, and trailing non-numeric characters.
     */
    fun parseDecimal(
        input: String,
        locale: Locale = Locale.getDefault(),
    ): Double? {
        val trimmed = input.trim().replace("\u00A0", "").replace(" ", "")
        if (trimmed.isEmpty()) return null
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val decSep = symbols.decimalSeparator
        val grpSep = symbols.groupingSeparator
        val normalized = buildString(trimmed.length) {
            var seenDecimal = false
            for (i in trimmed.indices) {
                val ch = trimmed[i]
                when {
                    ch in '0'..'9' -> append(ch)

                    (ch == '+' || ch == '-') && i == 0 -> append(ch)

                    ch == decSep || ch == '.' -> {
                        if (seenDecimal) return null
                        seenDecimal = true
                        append('.')
                    }

                    ch == grpSep && grpSep != decSep && grpSep != '.' -> {
                        // Ignore valid grouping separators before decimal point
                        if (seenDecimal) return null
                    }

                    else -> return null
                }
            }
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** Convenience [Float] overload of [parseDecimal]. */
    fun parseFloat(
        input: String,
        locale: Locale = Locale.getDefault(),
    ): Float? = parseDecimal(input, locale)?.toFloat()?.takeIf { it.isFinite() }

    /**
     * Compare two non-null strings using [locale] collation at [java.text.Collator.SECONDARY]
     * strength (case-insensitive, accent-aware). Resolves [Locale.getDefault] at call time.
     */
    fun compareStrings(
        a: String,
        b: String,
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Int = LocaleCollation.compare(a, b, locale = locale, descending = descending)

    /**
     * Compare two nullable strings using [locale] collation at [java.text.Collator.SECONDARY]
     * strength, trimming whitespace and always placing `null` or blank values last (regardless of
     * [descending]). Resolves [Locale.getDefault] at call time.
     */
    fun compareNullableStringsBlankLast(
        a: String?,
        b: String?,
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Int = LocaleCollation.compareNullableBlankLast(a, b, locale = locale, descending = descending)

    /**
     * Return a single-sort-pass [Comparator] for non-null strings using [locale] collation at
     * [java.text.Collator.SECONDARY] strength. Resolves [Locale.getDefault] at call time.
     */
    fun stringComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<String> = LocaleCollation.stringComparator(locale = locale, descending = descending)

    /**
     * Return a single-sort-pass [Comparator] for nullable strings using [locale] collation at
     * [java.text.Collator.SECONDARY] strength, trimming whitespace and always placing `null` or
     * blank values last (regardless of [descending]). Resolves [Locale.getDefault] at call time.
     */
    fun nullableBlankLastComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<String?> = LocaleCollation.nullableBlankLastComparator(locale = locale, descending = descending)

    private fun normalizeDecimalString(
        raw: String,
        locale: Locale,
    ): String? {
        val trimmed = raw.filterNot(::isDirectionalMark).trim()
        if (trimmed.isEmpty()) return null
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val localeDecimalSeparator = symbols.decimalSeparator
        val localeMinusSign = symbols.minusSign
        val normalized = StringBuilder(trimmed.length)
        var startIndex = 0
        when (trimmed[0]) {
            '+' -> {
                normalized.append('+')
                startIndex = 1
            }

            '-', UNICODE_MINUS, localeMinusSign -> {
                normalized.append('-')
                startIndex = 1
            }
        }
        var seenDecimalSeparator = false
        var seenDigit = false
        for (i in startIndex until trimmed.length) {
            val ch = trimmed[i]
            val digit = Character.digit(ch, 10)
            when {
                digit >= 0 -> {
                    seenDigit = true
                    normalized.append('0' + digit)
                }

                ch == '.' || ch == ',' || ch == ARABIC_DECIMAL_SEPARATOR || ch == localeDecimalSeparator -> {
                    if (seenDecimalSeparator) return null
                    seenDecimalSeparator = true
                    normalized.append('.')
                }

                else -> return null
            }
        }
        if (!seenDigit) return null
        return normalized.toString()
    }

    private fun hasOuterIsolate(
        text: String,
        openingMark: Char? = null,
    ): Boolean {
        if (text.length < 2 || text.last() != PDI) return false
        val first = text.first()
        if (openingMark != null) {
            if (first != openingMark) return false
        } else if (first != LRI && first != RLI && first != FSI) {
            return false
        }
        var depth = 0
        for (i in 0 until text.lastIndex) {
            when (text[i]) {
                LRI, RLI, FSI -> depth++

                PDI -> {
                    depth--
                    if (depth <= 0) return false
                }
            }
        }
        return depth == 1
    }

    const val LRI: Char = '\u2066'
    const val RLI: Char = '\u2067'
    const val FSI: Char = '\u2068'
    const val PDI: Char = '\u2069'

    fun isDirectionalMark(ch: Char): Boolean = ch == '\u061C' ||
        ch == '\u200E' ||
        ch == '\u200F' ||
        ch == '\uFEFF' ||
        ch in '\u202A'..'\u202E' ||
        ch in '\u2066'..'\u2069'

    private const val ARABIC_DECIMAL_SEPARATOR: Char = '\u066B'
    private const val UNICODE_MINUS: Char = '\u2212'
    private const val LINDEN_FALLBACK: String = "L$ —"
    private const val LTR_ARROW: String = "\u2192"
    private const val RTL_ARROW: String = "\u2190"

    /**
     * Localized templates come in two shapes: string templates (`"%1$s s"`, the historical
     * contract — [formattedValue] already carries locale separators and the caller's decimal
     * count) and numeric templates (`"%1$.1f s"`, e.g. `world_phototools_dof_rack_duration_seconds`
     * in every locale). Feeding the pre-formatted String to a numeric conversion throws
     * [java.util.IllegalFormatConversionException] (`f != String`), so when the template's first
     * conversion is numeric and a [numericValue] is available, format the raw number and let the
     * template's own precision/flags apply. String templates keep the exact prior behavior.
     */
    private fun applyTemplate(
        formattedValue: String,
        template: String,
        locale: Locale,
        numericValue: Double? = null,
    ): String {
        if (template == "%s") return formattedValue
        val conversion = TEMPLATE_CONVERSION.findAll(template)
            .firstOrNull { it.groupValues[1].isNotEmpty() }
            ?.groupValues?.get(1)?.firstOrNull()
        val argument: Any = when {
            numericValue == null || conversion == null -> formattedValue
            conversion in FLOATING_CONVERSIONS -> numericValue
            conversion in INTEGER_CONVERSIONS -> numericValue.toLong()
            else -> formattedValue
        }
        return String.format(locale, template, argument)
    }

    // First printf conversion in a template: literal %% and %n are consumed as whole
    // matches (empty capture group) so their second character cannot start a spurious
    // conversion match; real conversions are %[argument_index$][flags][width][.precision]conversion.
    private val TEMPLATE_CONVERSION: Regex =
        Regex("""%%|%n|%(?:\d+\$)?[-+ 0,(#]*\d*(?:\.\d+)?([a-zA-Z])""")
    private const val FLOATING_CONVERSIONS: String = "fFeEgGaA"
    private const val INTEGER_CONVERSIONS: String = "doxX"
}
