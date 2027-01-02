package app.linkpoint.viewer.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DEFAULT_FOCUS_HALO_WIDTH
import app.linkpoint.viewer.theme.DEFAULT_FOCUS_RING_WIDTH
import app.linkpoint.viewer.theme.FocusRingStyle
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.MAX_SUBTLE_CONTAINER_TINT_ALPHA
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Supported domain value units for [ThemedLabeledSlider] so TalkBack announces real-world values
 * (`75%`, `15°`, `256 MB`, `64.0 mm`, `4.0 m`, `1.00x`) instead of raw normalized floats.
 */
enum class SliderValueUnit {
    PERCENT,
    DEGREES,
    MEGABYTES,
    MILLIMETERS,
    METERS,
    MULTIPLIER,
    INTEGER,
}

/**
 * Numeric input parsing mode for [ThemedLabeledSlider]'s optional inline value entry field.
 */
enum class SliderNumericInputMode {
    /** 0..100 integer mapped linearly to `0f..1f` normalized slider value. */
    INTEGER_0_TO_100,

    /** Signed meters in `-2.0..+2.0` mapped linearly to `0f..1f` normalized slider value (`PARAM_ID_HOVER`). */
    SIGNED_METERS_2M,
}

/**
 * Configuration enabling inline numeric entry on [ThemedLabeledSlider].
 */
data class SliderNumericInputConfig(
    val mode: SliderNumericInputMode = SliderNumericInputMode.INTEGER_0_TO_100,
    val worldInput: TextInputFocusController? = null,
    val onNumericCommit: (Float) -> Unit,
)

/**
 * Contrast-verified container, icon, and border colors for [MasterAudioMuteButton].
 */
data class MasterAudioMuteColors(
    val containerColor: Color,
    val effectiveBackground: Color,
    val iconTint: Color,
    val borderColor: Color,
)

/**
 * Visual button variant for [ThemedEntityActionButton].
 */
enum class EntityActionButtonStyle {
    FILLED,
    TONAL,
    OUTLINED,
    TEXT,
}

/**
 * Returns the font-scale-aware label line limit (`2` at or above [largeFontScaleThreshold], `1`
 * below) by reading [currentEffectiveFontScale].
 */
@Composable
@ReadOnlyComposable
fun currentScaledControlLabelMaxLines(
    largeFontScaleThreshold: Float = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
): Int = AccessibleControlsDefaults.scaledControlLabelMaxLines(
    effectiveFontScale = currentEffectiveFontScale(),
    largeFontScaleThreshold = largeFontScaleThreshold,
)

/**
 * Pure, JVM-testable formatting, semantics, live-region coalescing, and contrast helpers for
 * Linkpoint's accessible form controls and dynamic status surfaces.
 */
object AccessibleControlsDefaults {
    val MIN_CONTROL_ROW_HEIGHT: Dp = 48.dp
    const val CHAT_ANNOUNCE_THROTTLE_MS: Long = 1_500L

    /**
     * Returns the font-scale-aware line limit for chip, tab, and compact action button labels:
     * `2` at or above [largeFontScaleThreshold] (default `1.3f`, matching
     * [AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD]) so labels wrap cleanly without
     * ellipsis clipping up to 200% font scale (WCAG 2.2 SC 1.4.4), and `1` below that threshold.
     */
    fun scaledControlLabelMaxLines(
        effectiveFontScale: Float,
        largeFontScaleThreshold: Float = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
    ): Int = if (effectiveFontScale >= largeFontScaleThreshold) 2 else 1

    /**
     * Optional compact 4.dp rounded focus ring shape for callers of
     * [Modifier.linkpointFocusableHeader] that explicitly opt out of inheriting
     * [app.linkpoint.viewer.theme.LocalFocusRingShape] / `look.tileShape`.
     */
    val FOCUSABLE_HEADER_FOCUS_RADIUS: Dp = 4.dp
    val FOCUSABLE_HEADER_FOCUS_SHAPE: Shape = RoundedCornerShape(FOCUSABLE_HEADER_FOCUS_RADIUS)

    /**
     * Default horizontal inset padding inside [Modifier.linkpointFocusableHeader] so the inset
     * focus ring (`2.dp` ring + `1.dp` halo on each side, plus Retro OS `2.dp` extra inset) clears
     * title glyphs in both LTR and RTL.
     */
    val FOCUSABLE_HEADER_HORIZONTAL_PADDING: Dp = 6.dp

    /**
     * Default vertical inset padding for a solid focus ring. Dotted rings with an additional
     * inset use [focusableHeaderContentPadding] to reserve their full inward stroke instead.
     */
    val FOCUSABLE_HEADER_VERTICAL_PADDING: Dp = 4.dp

    /** Default inner content padding applied inside [Modifier.linkpointFocusableHeader]. */
    val FOCUSABLE_HEADER_CONTENT_PADDING: PaddingValues = PaddingValues(
        horizontal = FOCUSABLE_HEADER_HORIZONTAL_PADDING,
        vertical = FOCUSABLE_HEADER_VERTICAL_PADDING,
    )

    /**
     * The halo reaches its full stroke width plus the dotted extra inset inward from the edge
     * (see drawInsetFocusRing). Reserve that distance on all four sides without changing the
     * normal solid-ring padding or smaller explicit caller overrides.
     */
    fun focusableHeaderContentPadding(
        focusRingStyle: FocusRingStyle,
        extraInset: Dp,
    ): PaddingValues {
        val inwardClearance = DEFAULT_FOCUS_RING_WIDTH + DEFAULT_FOCUS_HALO_WIDTH * 2 +
            if (focusRingStyle == FocusRingStyle.DOTTED) extraInset.coerceAtLeast(0.dp) else 0.dp
        return PaddingValues(
            horizontal = FOCUSABLE_HEADER_HORIZONTAL_PADDING.coerceAtLeast(inwardClearance),
            vertical = FOCUSABLE_HEADER_VERTICAL_PADDING.coerceAtLeast(inwardClearance),
        )
    }

    fun formatPercent(normalizedValue: Float): String = "${(normalizedValue * 100f).roundToInt()}%"

    fun formatDegrees(degrees: Float): String = "${degrees.roundToInt()}°"

    fun formatMegabytes(megabytes: Float): String = "${megabytes.roundToInt()} MB"

    fun formatMillimeters(millimeters: Float): String = LocaleFormatters.formatMillimeters(millimeters)

    fun formatMeters(meters: Float): String = LocaleFormatters.formatMeters(meters)

    fun formatSignedMeters(meters: Float): String = LocaleFormatters.formatSignedMeters(meters)

    fun formatMultiplier(multiplier: Float): String = LocaleFormatters.formatMultiplier(multiplier)

    fun formatInteger(value: Float): String = "${value.roundToInt()}"

    fun formatSliderValue(value: Float, unit: SliderValueUnit): String = when (unit) {
        SliderValueUnit.PERCENT -> formatPercent(value)
        SliderValueUnit.DEGREES -> formatDegrees(value)
        SliderValueUnit.MEGABYTES -> formatMegabytes(value)
        SliderValueUnit.MILLIMETERS -> formatMillimeters(value)
        SliderValueUnit.METERS -> formatMeters(value)
        SliderValueUnit.MULTIPLIER -> formatMultiplier(value)
        SliderValueUnit.INTEGER -> formatInteger(value)
    }

    /** Format a normalized `0f..1f` value as an editable inline numeric string for [mode]. */
    fun formatSliderNumericInput(
        normalizedValue: Float,
        mode: SliderNumericInputMode,
        locale: Locale = Locale.getDefault(),
    ): String = when (mode) {
        SliderNumericInputMode.INTEGER_0_TO_100 -> "${(normalizedValue.coerceIn(0f, 1f) * 100f).roundToInt()}"

        SliderNumericInputMode.SIGNED_METERS_2M -> {
            val meters = (-2.0f + normalizedValue.coerceIn(0f, 1f) * 4.0f).let {
                if (kotlin.math.abs(it) < 0.016f) 0f else it
            }
            LocaleFormatters.formatDecimal(meters, decimals = 2, locale = locale)
        }
    }

    /**
     * Filter inline numeric text entry for [mode] while preserving localized digits, signs, and
     * decimal separators. Directional marks are stripped before enforcing the length cap so pasted
     * RTL numbers do not truncate early.
     */
    fun filterSliderNumericInput(
        raw: String,
        mode: SliderNumericInputMode,
        locale: Locale = Locale.getDefault(),
    ): String {
        val maxLen = if (mode == SliderNumericInputMode.SIGNED_METERS_2M) 7 else 5
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val localeMinusSign = symbols.minusSign
        val localeDecimalSeparator = symbols.decimalSeparator
        return raw
            .filterNot(LocaleFormatters::isDirectionalMark)
            .filter { ch ->
                ch.isDigit() ||
                    ch == '-' ||
                    ch == '\u2212' ||
                    ch == localeMinusSign ||
                    (
                        mode == SliderNumericInputMode.SIGNED_METERS_2M &&
                            (
                                ch == '+' ||
                                    ch == '.' ||
                                    ch == ',' ||
                                    ch == '\u066B' ||
                                    ch == localeDecimalSeparator
                                )
                        )
            }
            .take(maxLen)
    }

    /**
     * Select [KeyboardOptions] for slider numeric entry fields.
     *
     * Signed fields use [KeyboardType.Text] with autocorrect disabled because Android's
     * [KeyboardType.Decimal] omits `TYPE_NUMBER_FLAG_SIGNED`, causing standard soft keyboards
     * to hide the minus key. Non-negative fields retain numeric keypads.
     */
    fun sliderNumericKeyboardOptions(
        allowsNegative: Boolean,
        allowsDecimal: Boolean = true,
        imeAction: ImeAction = ImeAction.Unspecified,
    ): KeyboardOptions = when {
        allowsNegative -> KeyboardOptions(
            keyboardType = KeyboardType.Text,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        )

        allowsDecimal -> KeyboardOptions(
            keyboardType = KeyboardType.Decimal,
            imeAction = imeAction,
        )

        else -> KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = imeAction,
        )
    }

    /**
     * Parse and clamp a user-entered string for [mode] into a normalized `0f..1f` float.
     * Returns `null` when [raw] is blank or cannot be parsed as a finite number.
     */
    fun parseSliderNumericInput(
        raw: String,
        mode: SliderNumericInputMode,
        locale: Locale = Locale.getDefault(),
    ): Float? {
        val parsed = LocaleFormatters.parseDecimalFloat(raw, locale) ?: return null
        return when (mode) {
            SliderNumericInputMode.INTEGER_0_TO_100 -> parsed.roundToInt().coerceIn(0, 100) / 100f
            SliderNumericInputMode.SIGNED_METERS_2M -> ((parsed.coerceIn(-2.0f, 2.0f) + 2.0f) / 4.0f).coerceIn(0f, 1f)
        }
    }

    fun buildSliderSemantics(
        label: String,
        formattedState: String,
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = label
        stateDescription = formattedState
    }

    fun buildPoliteStatusSemantics(
        announcement: String? = null,
    ): SemanticsPropertyReceiver.() -> Unit = {
        liveRegion = LiveRegionMode.Polite
        if (!announcement.isNullOrBlank()) {
            contentDescription = announcement
        }
    }

    fun buildAssertiveAlertSemantics(
        announcement: String? = null,
    ): SemanticsPropertyReceiver.() -> Unit = {
        liveRegion = LiveRegionMode.Assertive
        if (!announcement.isNullOrBlank()) {
            contentDescription = announcement
        }
    }

    /**
     * Exposes explicit button role, field [label] + [selectedValue], and expanded/collapsed
     * `stateDescription` for [ThemedDropdownSelector] (WCAG 2.2 SC 4.1.2, Technique G10).
     */
    fun buildDropdownSelectorSemantics(
        label: String,
        selectedValue: String,
        expanded: Boolean,
        expandedStateLabel: String = "Expanded",
        collapsedStateLabel: String = "Collapsed",
    ): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Button
        val cleanLabel = label.trim()
        val cleanValue = selectedValue.trim()
        contentDescription = when {
            cleanLabel.isNotEmpty() && cleanValue.isNotEmpty() -> "$cleanLabel: $cleanValue"
            cleanLabel.isNotEmpty() -> cleanLabel
            else -> cleanValue
        }
        stateDescription = if (expanded) expandedStateLabel else collapsedStateLabel
    }

    /**
     * Exposes expanded/collapsed `stateDescription` for expandable triggers such as accordion rows,
     * panel collapse buttons, and popup menu triggers (WCAG 2.2 SC 4.1.2, Techniques G10 & G135,
     * avoiding Failure F15).
     */
    fun buildExpandableStateSemantics(
        expanded: Boolean,
        expandedStateLabel: String = "Expanded",
        collapsedStateLabel: String = "Collapsed",
    ): SemanticsPropertyReceiver.() -> Unit = {
        stateDescription = if (expanded) expandedStateLabel else collapsedStateLabel
    }

    /**
     * Exposes expanded/collapsed `stateDescription`, semantic [role], and optional [onClickLabel]
     * for expandable triggers such as accordion rows, disclosure buttons, and dropdown selectors
     * (WCAG 2.2 SC 4.1.2, SC 1.3.1, Techniques G10 & G135, avoiding Failure F15).
     */
    fun buildExpandableSemantics(
        expanded: Boolean,
        expandedStateLabel: String = "Expanded",
        collapsedStateLabel: String = "Collapsed",
        role: Role? = Role.Button,
        onClickLabel: String? = null,
    ): SemanticsPropertyReceiver.() -> Unit = {
        stateDescription = if (expanded) expandedStateLabel else collapsedStateLabel
        if (role != null) {
            this.role = role
        }
        if (!onClickLabel.isNullOrBlank()) {
            onClick(label = onClickLabel, action = null)
        }
    }

    /**
     * Exposes overlay pane announcement and focus traversal grouping (`paneTitle` +
     * `isTraversalGroup = true`) for modal drawers and sheets (WCAG 2.2 SC 2.4.3, 4.1.2).
     */
    fun buildOverlayPaneSemantics(
        title: String,
    ): SemanticsPropertyReceiver.() -> Unit = {
        paneTitle = title
        isTraversalGroup = true
    }

    /**
     * Exposes programmatic TalkBack heading semantics (`SemanticsProperties.Heading`) without
     * clearing descendant semantics (WCAG 2.2 SC 1.3.1, SC 2.4.6, Technique G130).
     */
    fun buildHeadingSemantics(): SemanticsPropertyReceiver.() -> Unit = {
        heading()
    }

    /**
     * Exposes Android Autofill [ContentType] metadata (WCAG 2.2 SC 1.3.5 Identify Input Purpose).
     */
    fun buildAutofillSemantics(
        type: ContentType,
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentType = type
    }

    /**
     * Exposes TalkBack field-level validation error state via `SemanticsProperties.Error`
     * (WCAG 2.2 SC 3.3.1 Error Identification, Technique ARIA21).
     */
    fun buildFieldErrorSemantics(
        errorMessage: String?,
    ): SemanticsPropertyReceiver.() -> Unit = {
        if (!errorMessage.isNullOrBlank()) {
            error(errorMessage)
        }
    }

    /**
     * Exposes a persistent TalkBack accessible name via `SemanticsProperties.ContentDescription`
     * when [accessibilityLabel] is non-blank (WCAG 2.2 SC 4.1.2 Name, Role, Value, Technique
     * G10 / G135, avoiding failures F68 and F111).
     */
    fun buildFieldLabelSemantics(
        accessibilityLabel: String?,
    ): SemanticsPropertyReceiver.() -> Unit = {
        if (!accessibilityLabel.isNullOrBlank()) {
            contentDescription = accessibilityLabel
        }
    }

    fun buildDeterminateProgressSemantics(
        percent: Int,
        description: String = "Teleport progress",
    ): SemanticsPropertyReceiver.() -> Unit = {
        val fraction = (percent.coerceIn(0, 100) / 100f).coerceIn(0f, 1f)
        contentDescription = description
        progressBarRangeInfo = ProgressBarRangeInfo(current = fraction, range = 0f..1f)
    }

    fun buildMilestoneSemantics(
        label: String,
        state: String,
        description: String = formatMilestoneDescription(label),
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = description
        stateDescription = state
    }

    private fun formatMilestoneDescription(label: String): String = "Milestone $label"

    /**
     * Formats an entity-qualified accessible name that ALWAYS begins with the exact visible
     * [action] label so Android Voice Access matches visible text (WCAG 2.2 SC 2.5.3 Label in Name,
     * G208) while TalkBack and Switch Access distinguish repeated row actions (SC 2.4.6, G131).
     */
    fun formatEntityActionLabel(
        action: String,
        entity: String?,
        fallbackEntity: String = "",
    ): String {
        val cleanAction = action.trim()
        val rawEntity = entity?.trim().orEmpty()
        val resolvedEntity = if (rawEntity.isNotEmpty() && rawEntity != "—") {
            rawEntity
        } else {
            fallbackEntity.trim()
        }
        if (resolvedEntity.isEmpty()) return cleanAction
        if (cleanAction.isEmpty()) return resolvedEntity
        return if (cleanAction.endsWith(resolvedEntity, ignoreCase = true)) {
            cleanAction
        } else {
            "$cleanAction, $resolvedEntity"
        }
    }

    /**
     * Builds programmatic name and state semantics (`contentDescription` + `stateDescription`)
     * for non-color status indicators (WCAG 2.2 SC 4.1.2, G135).
     */
    fun buildStatusSemantics(
        label: String,
        state: String,
    ): SemanticsPropertyReceiver.() -> Unit = {
        val cleanLabel = label.trim()
        if (cleanLabel.isNotEmpty()) {
            contentDescription = cleanLabel
        }
        stateDescription = state.trim()
    }

    /**
     * Computes contrast-safe colors (`>= 4.5:1` text, `>= 3.0:1` icon and border) for a
     * self-tinted status pill or multi-line/key-value telemetry tile rendered over
     * [parentSurface] with a translucent [tintSource] fill at [blendFraction].
     *
     * When [brutalist] or [highContrast] is `true`, `containerColor` is forced to the opaque
     * [effectiveBg] (`alpha == 1f`) so Brutalist and high-contrast themes never emit translucent
     * container washes.
     */
    fun resolveTintedSurfaceColors(
        parentSurface: Color,
        tintSource: Color,
        blendFraction: Float,
        rawText: Color = tintSource,
        rawIcon: Color = tintSource,
        rawBorder: Color = tintSource,
        brutalist: Boolean = false,
        highContrast: Boolean = false,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusBadgeColors {
        val opaqueParent = parentSurface.copy(alpha = 1f)
        val clampedFraction = blendFraction.coerceIn(0f, 1f)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val textFloor = ColorContrast.textFloor(highContrast)
        val rawEffectiveBg = ColorContrast.blend(opaqueParent, tintSource, clampedFraction)
        val effectiveBg = ensureHighContrastBackgroundAnchor(rawEffectiveBg, textFloor)

        if (backgroundEnvelope.isEmpty()) {
            val containerColor = if (brutalist || highContrast) effectiveBg else tintSource.copy(alpha = clampedFraction)
            val safeBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = rawBorder,
                bg1 = opaqueParent,
                bg2 = effectiveBg,
                minRatio = chromeFloor,
            )
            val safeIcon = ColorContrast.ensureMinContrast(
                fg = rawIcon,
                bg = effectiveBg,
                minRatio = chromeFloor,
            )
            val safeText = ColorContrast.ensureMinContrast(
                fg = rawText,
                bg = effectiveBg,
                minRatio = textFloor,
            )

            return StatusBadgeColors(
                effectiveBackground = effectiveBg,
                containerColor = containerColor,
                borderColor = safeBorder,
                iconTint = safeIcon,
                textTint = safeText,
            )
        }

        val parentStops = backgroundEnvelope.map { it.copy(alpha = 1f) }
        val containerColor: Color
        val fillStops: List<Color>
        val borderStops: List<Color>
        if (brutalist || highContrast) {
            containerColor = effectiveBg
            fillStops = listOf(effectiveBg)
            borderStops = parentStops + effectiveBg
        } else {
            val calibratedTintRgb = resolveFeasibleTranslucentTint(
                parentStops = parentStops,
                tintSource = tintSource,
                alpha = clampedFraction,
                textFloor = textFloor,
            )
            containerColor = calibratedTintRgb.copy(alpha = clampedFraction)
            fillStops = parentStops.map { ColorContrast.compositeOver(containerColor, it) }
            borderStops = parentStops + fillStops
        }

        val safeBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorder,
            backgrounds = borderStops,
            minRatio = chromeFloor,
        )
        val safeIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawIcon,
            backgrounds = fillStops,
            minRatio = chromeFloor,
        )
        val safeText = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawText,
            backgrounds = fillStops,
            minRatio = textFloor,
        )

        return StatusBadgeColors(
            effectiveBackground = effectiveBg,
            containerColor = containerColor,
            borderColor = safeBorder,
            iconTint = safeIcon,
            textTint = safeText,
        )
    }

    /**
     * [ResolvedLook]-aware overload of [resolveTintedSurfaceColors] deriving
     * `brutalist = look.usesWireframeChromePolicy` and `highContrast = look.highContrast`.
     */
    fun resolveTintedSurfaceColors(
        parentSurface: Color,
        tintSource: Color,
        blendFraction: Float,
        look: ResolvedLook,
        rawText: Color = tintSource,
        rawIcon: Color = tintSource,
        rawBorder: Color = tintSource,
        highContrast: Boolean = look.highContrast,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusBadgeColors = resolveTintedSurfaceColors(
        parentSurface = parentSurface,
        tintSource = tintSource,
        blendFraction = blendFraction,
        rawText = rawText,
        rawIcon = rawIcon,
        rawBorder = rawBorder,
        brutalist = look.usesWireframeChromePolicy,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )

    /**
     * Computes contrast-safe colors (`>= 4.5:1` text, `>= 3.0:1` icon and border, or `>= 7.0:1`
     * text and `>= 4.5:1` icon and border when [highContrast] is `true`, with opaque fills when
     * [brutalist] or [highContrast] is `true`) for [ThemedStatusBadge] across all palettes and
     * layout packs (WCAG 2.2 G207).
     */
    fun resolveStatusBadgeColors(
        tone: StatusBadgeTone,
        surface: Color,
        surfaceVariant: Color,
        onSurface: Color,
        onSurfaceVariant: Color,
        primary: Color,
        error: Color,
        ok: Color,
        warn: Color,
        outlineVariant: Color,
        blendFraction: Float? = null,
        brutalist: Boolean = false,
        highContrast: Boolean = false,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusBadgeColors {
        val accent = when (tone) {
            StatusBadgeTone.NEUTRAL -> onSurfaceVariant
            StatusBadgeTone.PRIMARY -> primary
            StatusBadgeTone.POSITIVE -> ok
            StatusBadgeTone.WARNING -> warn
            StatusBadgeTone.ERROR -> error
        }
        val effectiveBlend = blendFraction ?: if (tone == StatusBadgeTone.NEUTRAL) 0.35f else 0.16f
        val tintSource = if (tone == StatusBadgeTone.NEUTRAL) surfaceVariant else accent
        val rawBorder = if (tone == StatusBadgeTone.NEUTRAL) outlineVariant else accent
        val rawText = if (tone == StatusBadgeTone.NEUTRAL) onSurface else accent

        return resolveTintedSurfaceColors(
            parentSurface = surface,
            tintSource = tintSource,
            blendFraction = effectiveBlend,
            rawText = rawText,
            rawIcon = accent,
            rawBorder = rawBorder,
            brutalist = brutalist,
            highContrast = highContrast,
            backgroundEnvelope = backgroundEnvelope,
        )
    }

    /**
     * [ResolvedLook]-aware overload of [resolveStatusBadgeColors] deriving
     * `brutalist = look.usesWireframeChromePolicy`, `highContrast = look.highContrast`, and
     * `outlineVariant = look.wireframeInactiveBorderColor(colorScheme)`.
     */
    fun resolveStatusBadgeColors(
        tone: StatusBadgeTone,
        surface: Color,
        colorScheme: ColorScheme,
        linkpointColors: LinkpointColors,
        look: ResolvedLook,
        blendFraction: Float? = null,
        highContrast: Boolean = look.highContrast,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusBadgeColors = resolveStatusBadgeColors(
        tone = tone,
        surface = surface,
        surfaceVariant = colorScheme.surfaceVariant,
        onSurface = colorScheme.onSurface,
        onSurfaceVariant = colorScheme.onSurfaceVariant,
        primary = colorScheme.primary,
        error = colorScheme.error,
        ok = linkpointColors.ok,
        warn = linkpointColors.warn,
        outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
        blendFraction = blendFraction,
        brutalist = look.usesWireframeChromePolicy,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )

    /**
     * Computes contrast-safe multi-role colors (`>= 4.5:1` primary, title accent, and secondary
     * metadata text, or `>= 7.0:1` in [highContrast]; `>= 3.0:1` icon and border against both
     * [parentSurface] and the composited fill, or `>= 4.5:1` in [highContrast]; opaque fills when
     * [brutalist] or [highContrast] is `true`) for [ThemedStatusCard] across all palettes and
     * layout packs.
     */
    fun resolveStatusCardColors(
        tone: StatusBadgeTone,
        parentSurface: Color,
        surfaceVariant: Color,
        onSurface: Color,
        onSurfaceVariant: Color,
        primary: Color,
        error: Color,
        ok: Color,
        warn: Color,
        outlineVariant: Color,
        blendFraction: Float? = null,
        rawTitleAccent: Color? = null,
        brutalist: Boolean = false,
        highContrast: Boolean = false,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusCardColors {
        val textFloor = ColorContrast.textFloor(highContrast)
        val badgeColors = resolveStatusBadgeColors(
            tone = tone,
            surface = parentSurface,
            surfaceVariant = surfaceVariant,
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            primary = primary,
            error = error,
            ok = ok,
            warn = warn,
            outlineVariant = outlineVariant,
            blendFraction = blendFraction,
            brutalist = brutalist,
            highContrast = highContrast,
            backgroundEnvelope = backgroundEnvelope,
        )
        val effectiveBg = badgeColors.effectiveBackground
        val useEnvelopeStops = backgroundEnvelope.isNotEmpty() && !brutalist && !highContrast
        val fillStops = if (useEnvelopeStops) {
            backgroundEnvelope.map { stop ->
                ColorContrast.compositeOver(badgeColors.containerColor, stop.copy(alpha = 1f))
            }
        } else {
            emptyList()
        }
        val safePrimaryText = if (useEnvelopeStops) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = onSurface,
                backgrounds = fillStops,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                fg = onSurface,
                bg = effectiveBg,
                minRatio = textFloor,
            )
        }
        val safeTitleAccent = if (rawTitleAccent != null) {
            if (useEnvelopeStops) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = rawTitleAccent,
                    backgrounds = fillStops,
                    minRatio = textFloor,
                )
            } else {
                ColorContrast.ensureMinContrast(
                    fg = rawTitleAccent,
                    bg = effectiveBg,
                    minRatio = textFloor,
                )
            }
        } else {
            badgeColors.textTint
        }
        val safeSecondaryText = if (useEnvelopeStops) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = onSurfaceVariant,
                backgrounds = fillStops,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                fg = onSurfaceVariant,
                bg = effectiveBg,
                minRatio = textFloor,
            )
        }

        return StatusCardColors(
            effectiveBackground = effectiveBg,
            containerColor = badgeColors.containerColor,
            borderColor = badgeColors.borderColor,
            iconTint = badgeColors.iconTint,
            primaryTextColor = safePrimaryText,
            titleAccentColor = safeTitleAccent,
            secondaryTextColor = safeSecondaryText,
        )
    }

    /**
     * [ResolvedLook]-aware overload of [resolveStatusCardColors] deriving
     * `brutalist = look.usesWireframeChromePolicy`, `highContrast = look.highContrast`, and
     * `outlineVariant = look.wireframeInactiveBorderColor(colorScheme)`.
     */
    fun resolveStatusCardColors(
        tone: StatusBadgeTone,
        parentSurface: Color,
        colorScheme: ColorScheme,
        linkpointColors: LinkpointColors,
        look: ResolvedLook,
        blendFraction: Float? = null,
        rawTitleAccent: Color? = null,
        highContrast: Boolean = look.highContrast,
        backgroundEnvelope: List<Color> = emptyList(),
    ): StatusCardColors = resolveStatusCardColors(
        tone = tone,
        parentSurface = parentSurface,
        surfaceVariant = colorScheme.surfaceVariant,
        onSurface = colorScheme.onSurface,
        onSurfaceVariant = colorScheme.onSurfaceVariant,
        primary = colorScheme.primary,
        error = colorScheme.error,
        ok = linkpointColors.ok,
        warn = linkpointColors.warn,
        outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
        blendFraction = blendFraction,
        rawTitleAccent = rawTitleAccent,
        brutalist = look.usesWireframeChromePolicy,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )

    /**
     * Resolves the [TeleportMilestoneState] for each teleport stage; callers localize it
     * through [TeleportMilestoneState.labelRes] for the milestone's state description.
     */
    fun resolveTeleportMilestoneState(
        milestoneIndex: Int,
        milestoneThresholds: List<Int>,
        percent: Int,
        isFailed: Boolean,
    ): TeleportMilestoneState {
        if (milestoneThresholds.isEmpty() || milestoneIndex !in milestoneThresholds.indices) {
            return if (isFailed) TeleportMilestoneState.FAILED else TeleportMilestoneState.PENDING
        }
        val clamped = percent.coerceIn(0, 100)
        val threshold = milestoneThresholds[milestoneIndex]
        val nextThreshold = milestoneThresholds.getOrNull(milestoneIndex + 1)

        if (!isFailed && clamped >= 100) {
            return TeleportMilestoneState.COMPLETED
        }

        // Determine which milestone is currently active: the highest threshold reached, or 0 while initiating (< first threshold).
        val highestReachedIndex = milestoneThresholds.indexOfLast { clamped >= it }
        val activeIndex = if (highestReachedIndex >= 0) highestReachedIndex else 0

        return when {
            milestoneIndex < activeIndex -> TeleportMilestoneState.COMPLETED

            milestoneIndex == activeIndex -> when {
                isFailed -> TeleportMilestoneState.FAILED
                nextThreshold != null && clamped >= nextThreshold -> TeleportMilestoneState.COMPLETED
                clamped >= threshold || milestoneIndex == 0 -> TeleportMilestoneState.IN_PROGRESS
                else -> TeleportMilestoneState.PENDING
            }

            else -> TeleportMilestoneState.PENDING
        }
    }

    /**
     * [ResolvedLook]-aware overload of [resolveTeleportMilestoneColors] deriving
     * `brutalist = look.usesWireframeChromePolicy`, `highContrast = look.highContrast`, and
     * `outlineVariant = look.wireframeInactiveBorderColor(colorScheme)`.
     */
    fun resolveTeleportMilestoneColors(
        reached: Boolean,
        isFailed: Boolean,
        colorScheme: ColorScheme,
        look: ResolvedLook,
        error: Color = colorScheme.error,
        highContrast: Boolean = look.highContrast,
        backgroundEnvelope: List<Color> = emptyList(),
    ): MilestoneAccessibleColors = resolveTeleportMilestoneColors(
        reached = reached,
        isFailed = isFailed,
        surface = colorScheme.surface,
        surfaceVariant = colorScheme.surfaceVariant,
        onSurface = colorScheme.onSurface,
        onSurfaceVariant = colorScheme.onSurfaceVariant,
        primary = colorScheme.primary,
        error = error,
        outlineVariant = look.wireframeInactiveBorderColor(colorScheme),
        brutalist = look.usesWireframeChromePolicy,
        highContrast = highContrast,
        backgroundEnvelope = backgroundEnvelope,
    )

    /**
     * Computes contrast-safe colors (`>= 4.5:1` text, `>= 3.0:1` border and icon, or `>= 7.0:1`
     * text and `>= 4.5:1` border and icon with opaque reached containers when [highContrast] is
     * `true`) for a teleport milestone tile against the modal surface across all 64 palettes × 21
     * layout packs.
     */
    fun resolveTeleportMilestoneColors(
        reached: Boolean,
        isFailed: Boolean,
        surface: Color,
        surfaceVariant: Color,
        onSurface: Color,
        onSurfaceVariant: Color,
        primary: Color,
        error: Color,
        outlineVariant: Color,
        brutalist: Boolean = false,
        highContrast: Boolean = false,
        backgroundEnvelope: List<Color> = emptyList(),
    ): MilestoneAccessibleColors {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val rawEffectiveBg = when {
            !reached -> surface.copy(alpha = 1f)
            brutalist -> surfaceVariant.copy(alpha = 1f)
            else -> ColorContrast.blend(surface, surfaceVariant, 0.5f)
        }
        val effectiveBg = if (highContrast) {
            ensureHighContrastBackgroundAnchor(rawEffectiveBg, textFloor)
        } else {
            rawEffectiveBg
        }
        val rawAccent = if (isFailed) error else primary
        val rawBorder = if (reached) rawAccent else outlineVariant
        val rawIcon = if (reached) rawAccent else onSurfaceVariant
        val rawText = if (reached) onSurface else onSurfaceVariant

        if (backgroundEnvelope.isEmpty()) {
            val itemBg = when {
                !reached -> Color.Transparent
                brutalist || highContrast -> effectiveBg
                else -> surfaceVariant.copy(alpha = 0.5f)
            }
            val safeBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = rawBorder,
                bg1 = surface,
                bg2 = effectiveBg,
                minRatio = chromeFloor,
            )
            val safeIcon = ColorContrast.ensureMinContrast(
                fg = rawIcon,
                bg = effectiveBg,
                minRatio = chromeFloor,
            )
            val safeText = ColorContrast.ensureMinContrast(
                fg = rawText,
                bg = effectiveBg,
                minRatio = textFloor,
            )

            return MilestoneAccessibleColors(
                effectiveBackground = effectiveBg,
                itemBackground = itemBg,
                borderColor = safeBorder,
                iconTint = safeIcon,
                textTint = safeText,
            )
        }

        val parentStops = backgroundEnvelope.map { it.copy(alpha = 1f) }
        val itemBg: Color
        val fillStops: List<Color>
        val borderStops: List<Color>
        when {
            !reached -> {
                itemBg = Color.Transparent
                fillStops = parentStops
                borderStops = parentStops
            }

            brutalist || highContrast -> {
                itemBg = effectiveBg
                fillStops = listOf(effectiveBg)
                borderStops = parentStops + effectiveBg
            }

            else -> {
                val calibratedTintRgb = resolveFeasibleTranslucentTint(
                    parentStops = parentStops,
                    tintSource = surfaceVariant,
                    alpha = 0.5f,
                    textFloor = textFloor,
                )
                itemBg = calibratedTintRgb.copy(alpha = 0.5f)
                fillStops = parentStops.map { ColorContrast.compositeOver(itemBg, it) }
                borderStops = parentStops + fillStops
            }
        }

        val safeBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorder,
            backgrounds = borderStops,
            minRatio = chromeFloor,
        )
        val safeIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawIcon,
            backgrounds = fillStops,
            minRatio = chromeFloor,
        )
        val safeText = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawText,
            backgrounds = fillStops,
            minRatio = textFloor,
        )

        return MilestoneAccessibleColors(
            effectiveBackground = effectiveBg,
            itemBackground = itemBg,
            borderColor = safeBorder,
            iconTint = safeIcon,
            textTint = safeText,
        )
    }

    /**
     * Non-color authorship prefix (`"You"` vs `"Incoming"`) so sender identity is never conveyed
     * by color alone (WCAG 1.4.1 / 1.3.1).
     */
    fun chatAuthorshipPrefix(
        entry: ChatEntry,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String = if (entry.outgoing) labels.youSender else labels.incomingSender

    const val MASTER_AUDIO_MUTE_LABEL: String = "Mute world audio"

    fun masterAudioMuteStateDescription(
        muted: Boolean,
        mutedLabel: String = "Muted",
        unmutedLabel: String = "Unmuted",
    ): String = if (muted) mutedLabel else unmutedLabel

    fun buildMasterAudioMuteSemantics(
        muted: Boolean,
        label: String = MASTER_AUDIO_MUTE_LABEL,
        mutedLabel: String = "Muted",
        unmutedLabel: String = "Unmuted",
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = label
        stateDescription = masterAudioMuteStateDescription(muted, mutedLabel, unmutedLabel)
        role = Role.Switch
    }

    /**
     * Resolves contrast-safe container, icon, and border colors for [MasterAudioMuteButton]
     * across all Linkpoint palettes and layout packs with zero hardcoded colors (`>= 4.5:1` icon
     * and `>= 3.0:1` border in AA mode; `>= 7.0:1` icon, `>= 4.5:1` border, and opaque containers
     * when [highContrast] is `true`).
     */
    fun resolveMasterAudioMuteColors(
        muted: Boolean,
        surface: Color,
        surfaceContainer: Color,
        primary: Color,
        primaryContainer: Color,
        onPrimaryContainer: Color,
        onSurfaceVariant: Color,
        error: Color,
        outlineVariant: Color,
        tonalFloating: Boolean = false,
        overlaySurfaceAlpha: Float = HUD_OVERLAY_SURFACE_ALPHA,
        brutalist: Boolean = false,
        highContrast: Boolean = false,
    ): MasterAudioMuteColors {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val forceOpaque = brutalist || highContrast
        val floatingAlpha = if (forceOpaque) 1f else overlaySurfaceAlpha.coerceIn(HUD_OVERLAY_SURFACE_ALPHA, 1f)
        val rawContainer = when {
            !muted && tonalFloating -> ColorContrast.blend(surface, primaryContainer, 0.25f).copy(alpha = floatingAlpha)
            !muted && forceOpaque -> primaryContainer.copy(alpha = 1f)
            !muted -> primaryContainer.copy(alpha = MAX_SUBTLE_CONTAINER_TINT_ALPHA)
            tonalFloating -> surface.copy(alpha = floatingAlpha)
            forceOpaque -> surfaceContainer.copy(alpha = 1f)
            else -> surfaceContainer
        }
        val rawEffectiveBg = if (rawContainer.alpha < 0.999f) {
            ColorContrast.blend(surface, rawContainer.copy(alpha = 1f), rawContainer.alpha)
        } else {
            rawContainer
        }
        val effectiveBg = if (highContrast) {
            ensureHighContrastBackgroundAnchor(rawEffectiveBg, textFloor)
        } else {
            rawEffectiveBg
        }
        val containerColor = if (highContrast) effectiveBg else rawContainer
        val rawIcon = if (muted) error else primary
        val rawBorder = if (muted) outlineVariant else primary

        val safeIcon = if (tonalFloating) {
            val darkBackdropBg = compositeOverSrgb(containerColor, Color.Black) // guardrail-allow-hardcoded-color: WCAG worst-case backdrop
            val lightBackdropBg = compositeOverSrgb(containerColor, Color.White) // guardrail-allow-hardcoded-color: WCAG worst-case backdrop
            ColorContrast.ensureMinContrastAgainstAll(
                fg = rawIcon,
                backgrounds = listOf(effectiveBg, darkBackdropBg, lightBackdropBg),
                minRatio = textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                fg = rawIcon,
                bg = effectiveBg,
                minRatio = textFloor,
            )
        }
        val safeBorder = if (tonalFloating) {
            val darkBackdropBg = compositeOverSrgb(containerColor, Color.Black) // guardrail-allow-hardcoded-color: WCAG worst-case backdrop
            val lightBackdropBg = compositeOverSrgb(containerColor, Color.White) // guardrail-allow-hardcoded-color: WCAG worst-case backdrop
            ColorContrast.ensureMinContrastAgainstAll(
                fg = rawBorder,
                backgrounds = listOf(surface, effectiveBg, darkBackdropBg, lightBackdropBg),
                minRatio = chromeFloor,
            )
        } else {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = rawBorder,
                bg1 = surface,
                bg2 = effectiveBg,
                minRatio = chromeFloor,
            )
        }
        return MasterAudioMuteColors(
            containerColor = containerColor,
            effectiveBackground = effectiveBg,
            iconTint = safeIcon,
            borderColor = safeBorder,
        )
    }

    private fun resolveFeasibleTranslucentTint(
        parentStops: List<Color>,
        tintSource: Color,
        alpha: Float,
        textFloor: Double,
    ): Color {
        val opaqueTint = tintSource.copy(alpha = 1f)
        fun isFeasible(candidateRgb: Color): Boolean {
            val candidate = candidateRgb.copy(alpha = alpha)
            val composited = parentStops.map { ColorContrast.compositeOver(candidate, it) }
            val whiteOk = composited.all { ColorContrast.contrastRatio(ColorContrast.WHITE, it) >= textFloor }
            val blackOk = composited.all { ColorContrast.contrastRatio(ColorContrast.BLACK, it) >= textFloor }
            return whiteOk || blackOk
        }
        if (isFeasible(opaqueTint)) return opaqueTint
        val avgLum = parentStops.sumOf { ColorContrast.relativeLuminance(it) } / parentStops.size.toDouble()
        val primaryTarget = if (avgLum < 0.35) ColorContrast.BLACK else ColorContrast.WHITE
        val fallbackTarget = if (avgLum < 0.35) ColorContrast.WHITE else ColorContrast.BLACK
        for (target in arrayOf(primaryTarget, fallbackTarget)) {
            if (isFeasible(target)) {
                var lo = 0f
                var hi = 1f
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    val candidate = ColorContrast.blend(opaqueTint, target, mid)
                    if (isFeasible(candidate)) hi = mid else lo = mid
                }
                return ColorContrast.blend(opaqueTint, target, hi)
            }
        }
        return opaqueTint
    }

    private fun ensureHighContrastBackgroundAnchor(
        rawEffectiveBg: Color,
        textFloor: Double,
    ): Color = if (
        maxOf(
            ColorContrast.contrastRatio(ColorContrast.WHITE, rawEffectiveBg),
            ColorContrast.contrastRatio(ColorContrast.BLACK, rawEffectiveBg),
        ) >= textFloor
    ) {
        rawEffectiveBg
    } else {
        val textAnchor = if (
            ColorContrast.contrastRatio(ColorContrast.WHITE, rawEffectiveBg) >=
            ColorContrast.contrastRatio(ColorContrast.BLACK, rawEffectiveBg)
        ) {
            ColorContrast.WHITE
        } else {
            ColorContrast.BLACK
        }
        ColorContrast.ensureMinContrast(fg = rawEffectiveBg, bg = textAnchor, minRatio = textFloor)
    }

    private fun compositeOverSrgb(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }

    fun formatChatSenderHeader(
        fromName: String,
        outgoing: Boolean,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        val prefix = if (outgoing) labels.youSender else labels.incomingSender
        val sender = fromName.trim()
        return if (sender.isEmpty() || sender.equals(prefix, ignoreCase = true)) {
            prefix
        } else {
            labels.senderHeader.announceFormat(prefix, sender)
        }
    }

    fun formatChatSenderHeader(
        entry: ChatEntry,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        val effectiveFromName = if (
            entry.kind == ChatKind.SYSTEM &&
            (entry.fromName.isBlank() || entry.fromName.equals("System", ignoreCase = true))
        ) {
            labels.systemSender
        } else {
            entry.fromName
        }
        return formatChatSenderHeader(
            fromName = effectiveFromName,
            outgoing = entry.outgoing,
            labels = labels,
        )
    }

    fun formatChatBodyText(
        entry: ChatEntry,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
        hideNames: Boolean = false,
        residentFallback: String = "Resident",
    ): String {
        val reason = entry.systemReason
        if (entry.kind == ChatKind.SYSTEM && reason != null) {
            val effectiveReason = if (hideNames) reason.redactResidentNames(residentFallback) else reason
            val resolver = labels.resolveSystemReason
            if (resolver != null) return resolver(effectiveReason)
            if (hideNames) return effectiveReason.toDiagnosticEnglish()
            return entry.text
        }
        return when {
            entry.kind == ChatKind.LOCAL && entry.chatType == 0 ->
                labels.whispersBody.announceFormat(entry.text)

            entry.kind == ChatKind.LOCAL && entry.chatType == 2 ->
                labels.shoutsBody.announceFormat(entry.text)

            else -> entry.text
        }
    }

    /**
     * Full single-stop spoken description for a 3-part chat message row (`authorship + sender`,
     * `timestamp`, `message body`).
     */
    fun formatChatRowAnnouncement(
        entry: ChatEntry,
        formattedTime: String,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        val header = formatChatSenderHeader(entry, labels)
        val body = formatChatBodyText(entry, labels)
        return labels.rowAnnouncement.announceFormat(header, formattedTime, body)
    }

    /**
     * Formats one or more newly arrived chat/IM entries coalesced within a single throttle window.
     */
    fun formatCoalescedChatAnnouncement(
        entries: List<ChatEntry>,
        senderDisplay: ((ChatEntry) -> String)? = null,
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        if (entries.isEmpty()) return ""
        val latest = entries.last()
        val latestBody = formatChatBodyText(latest, labels)
        val sender = senderDisplay?.invoke(latest)?.takeIf { it.isNotBlank() }
            ?: latest.fromName.ifBlank { labels.unknownSender }
        if (entries.size == 1) {
            return when (latest.kind) {
                ChatKind.IM -> labels.incomingMessageFrom.announceFormat(sender, latestBody)

                ChatKind.SYSTEM -> labels.systemNotice.announceFormat(latestBody)

                ChatKind.LOCAL, ChatKind.OBJECT_IM ->
                    labels.incomingFrom.announceFormat(sender, latestBody)
            }
        }
        return labels.newMessagesLatest(entries.size, sender, latestBody)
    }

    /**
     * Formats one or more newly arrived [GroupChatEntry] messages coalesced within a single
     * throttle window (WCAG 2.2 SC 4.1.3 / Technique ARIA23).
     */
    fun formatCoalescedGroupChatAnnouncement(
        entries: List<GroupChatEntry>,
        groupNames: Map<UUID, String> = emptyMap(),
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        if (entries.isEmpty()) return ""
        val latest = entries.last()
        val sender = latest.fromName.ifBlank { labels.unknownSender }
        val groupLabel = groupNames[latest.groupId]?.takeIf { it.isNotBlank() }
        if (entries.size == 1) {
            return if (groupLabel != null) {
                labels.incomingInFrom.announceFormat(groupLabel, sender, latest.text)
            } else {
                labels.incomingGroupMessageFrom.announceFormat(sender, latest.text)
            }
        }
        return if (groupLabel != null) {
            labels.newGroupMessagesLatestIn(entries.size, groupLabel, sender, latest.text)
        } else {
            labels.newGroupMessagesLatest(entries.size, sender, latest.text)
        }
    }

    /**
     * Formats one or more newly arrived [ConferenceChatEntry] messages coalesced within a single
     * throttle window (WCAG 2.2 SC 4.1.3 / Technique ARIA23).
     */
    fun formatCoalescedConferenceChatAnnouncement(
        entries: List<ConferenceChatEntry>,
        conferenceTitles: Map<UUID, String> = emptyMap(),
        labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    ): String {
        if (entries.isEmpty()) return ""
        val latest = entries.last()
        val sender = latest.fromName.ifBlank { labels.unknownSender }
        val conferenceLabel = conferenceTitles[latest.sessionId]?.takeIf { it.isNotBlank() }
        if (entries.size == 1) {
            return if (conferenceLabel != null) {
                labels.incomingInFrom.announceFormat(conferenceLabel, sender, latest.text)
            } else {
                labels.incomingConferenceMessageFrom.announceFormat(sender, latest.text)
            }
        }
        return if (conferenceLabel != null) {
            labels.newConferenceMessagesLatestIn(entries.size, conferenceLabel, sender, latest.text)
        } else {
            labels.newConferenceMessagesLatest(entries.size, sender, latest.text)
        }
    }

    /**
     * Pure reduced-motion gate combining Android's [Settings.Global.ANIMATOR_DURATION_SCALE]
     * with the in-app `"Reduce motion"` preference (WCAG 2.2 SC 2.2.2 / SC 2.3.3).
     */
    fun isReducedMotionActive(
        animatorDurationScale: Float,
        inAppReduceMotion: Boolean = false,
    ): Boolean = inAppReduceMotion || animatorDurationScale <= 0f

    /**
     * Pure gate for decorative animations combining a caller's animation request,
     * the active reduced-motion preference (WCAG 2.2 SC 2.2.2 / SC 2.3.3), and the
     * live power/device-tier decorative motion policy (`LocalDecorativeMotionAllowed`).
     */
    fun shouldRunDecorativeAnimation(
        requested: Boolean,
        reducedMotion: Boolean,
        decorativeMotionAllowed: Boolean = true,
    ): Boolean = requested && !reducedMotion && decorativeMotionAllowed

    fun readSystemAnimatorDurationScale(context: Context): Float = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    }.getOrDefault(1f)
}
