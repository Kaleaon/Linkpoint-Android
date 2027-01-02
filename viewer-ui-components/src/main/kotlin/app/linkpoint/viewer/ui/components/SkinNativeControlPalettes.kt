package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import kotlin.math.roundToInt

data class XmbSwitchColors(
    val trackLine: Color,
    val thumbFill: Color,
    val thumbBorder: Color,
)

fun resolveWinampNativeBevel(look: ResolvedLook): RetroControlBevelTokens = look.retroControlBevel.takeIf { it.enabled } ?: LookResolver.retroControlBevelFor(LayoutPacks.WINAMP)

fun resolveWin95NativeBevel(look: ResolvedLook): RetroControlBevelTokens = look.retroControlBevel.takeIf { it.enabled } ?: LookResolver.retroControlBevelFor(LayoutPacks.WIN95)

data class XmbCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

data class XmbRadioColors(
    val ringBorder: Color,
    val dotFill: Color,
)

data class XmbSliderOrbColors(
    val fill: Color,
    val border: Color,
)

data class StargateSwitchColors(
    val trackFill: Color,
    val border: Color,
    val thumb: Color,
)

data class StargateCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

data class StargateRadioColors(
    val ringBorder: Color,
    val dotFill: Color,
)

data class StargateSliderThumbColors(
    val fill: Color,
    val border: Color,
)

fun resolveOrbitalSwitchColors(
    resolved: ResolvedLook,
    specularHighlight: Color,
    checked: Boolean,
): OrbitalSwitchColors = OrbitalSwitchColors(
    trackFill = if (checked) resolved.controlTrackOn else resolved.controlTrackOff,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    thumbFill = if (checked) resolved.controlThumbOn else resolved.controlThumbOff,
    thumbBorder = if (checked) {
        ColorContrast.bestOnColor(
            container = resolved.controlTrackOn.copy(alpha = 1f),
            preferred = specularHighlight.copy(alpha = 1f),
            alternate = resolved.controlThumbOn.copy(alpha = 1f),
            minRatio = resolved.chromeFloor,
        )
    } else {
        Color.Transparent
    },
)

fun resolveOrbitalCheckboxColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    checked: Boolean,
): OrbitalCheckboxColors = OrbitalCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else colorScheme.surfaceContainerLow,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    checkTint = resolved.controlThumbOn,
)

fun resolveOrbitalRadioColors(
    resolved: ResolvedLook,
    activeSurface: Color,
    selected: Boolean,
    surfaceEnvelope: List<Color> = emptyList(),
): OrbitalRadioColors {
    val ringFill = if (selected) resolved.controlTrackOn.copy(alpha = 0.14f) else Color.Transparent
    val ringBorder = if (selected) resolved.controlTrackOn else resolved.controlBorder
    val dotFill = if (selected) {
        val baseSurfaces = if (surfaceEnvelope.isNotEmpty()) {
            surfaceEnvelope
        } else {
            listOf(activeSurface.copy(alpha = 1f))
        }
        val compositedRingBackgrounds = baseSurfaces.map { bg ->
            ColorContrast.compositeOver(ringFill, bg.copy(alpha = 1f))
        }
        ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.controlTrackOn,
            backgrounds = compositedRingBackgrounds,
            minRatio = resolved.chromeFloor,
        )
    } else {
        Color.Transparent
    }
    return OrbitalRadioColors(
        ringFill = ringFill,
        ringBorder = ringBorder,
        dotFill = dotFill,
    )
}

fun resolveOrbitalSliderThumbColors(
    resolved: ResolvedLook,
    specularHighlight: Color,
    activeTrack: Color = resolved.controlTrackOn,
): OrbitalSliderThumbColors {
    val preferred = specularHighlight.copy(alpha = 1f)
    val backgrounds = listOf(resolved.controlTrackOn, activeTrack)
        .map { it.copy(alpha = 1f) }
        .distinct()
    val border = if (backgrounds.size == 1) {
        ColorContrast.bestOnColor(
            container = backgrounds.first(),
            preferred = preferred,
            alternate = resolved.controlThumbOn,
            minRatio = resolved.chromeFloor,
        )
    } else {
        val alternate = resolved.controlThumbOn.copy(alpha = 1f)
        when {
            backgrounds.all { bg -> ColorContrast.contrastRatio(preferred, bg) >= resolved.chromeFloor } -> preferred

            backgrounds.all { bg -> ColorContrast.contrastRatio(alternate, bg) >= resolved.chromeFloor } -> alternate

            else -> ColorContrast.ensureMinContrastAgainstAll(
                fg = preferred,
                backgrounds = backgrounds,
                minRatio = resolved.chromeFloor,
            )
        }
    }
    return OrbitalSliderThumbColors(
        fill = resolved.controlTrackOn,
        border = border,
    )
}

fun resolveStargateSwitchColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): StargateSwitchColors {
    val trackFill = (if (checked) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh).copy(alpha = 1f)
    val border = ColorContrast.ensureMinContrast(
        fg = if (checked) colorScheme.primary else stateTokens.switchUncheckedOutlineColor,
        bg = trackFill,
        minRatio = chromeFloor,
    )
    val thumb = if (checked) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = trackFill,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = trackFill,
            preferred = colorScheme.onSurfaceVariant,
            alternate = colorScheme.onSurface,
            minRatio = chromeFloor,
        )
    }
    return StargateSwitchColors(
        trackFill = trackFill,
        border = border,
        thumb = thumb,
    )
}

fun resolveStargateCheckboxColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): StargateCheckboxColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val boxFill = if (checked) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = surfaceOpaque,
            minRatio = chromeFloor,
        )
    } else {
        colorScheme.surfaceContainerLow.copy(alpha = 1f)
    }
    val border = if (checked) {
        boxFill
    } else {
        ColorContrast.ensureMinContrast(
            fg = stateTokens.switchUncheckedOutlineColor,
            bg = boxFill,
            minRatio = chromeFloor,
        )
    }
    val checkTint = ColorContrast.bestOnColor(
        container = boxFill,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return StargateCheckboxColors(
        boxFill = boxFill,
        border = border,
        checkTint = checkTint,
    )
}

fun resolveStargateRadioColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    selected: Boolean,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): StargateRadioColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val ringBorder = ColorContrast.ensureMinContrast(
        fg = if (selected) colorScheme.primary else stateTokens.switchUncheckedOutlineColor,
        bg = surfaceOpaque,
        minRatio = chromeFloor,
    )
    val dotFill = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = surfaceOpaque,
        minRatio = chromeFloor,
    )
    return StargateRadioColors(
        ringBorder = ringBorder,
        dotFill = dotFill,
    )
}

fun resolveStargateSliderThumbColors(
    colorScheme: ColorScheme,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): StargateSliderThumbColors {
    val fill = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = colorScheme.surface.copy(alpha = 1f),
        minRatio = chromeFloor,
    )
    val border = ColorContrast.bestOnColor(
        container = fill,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return StargateSliderThumbColors(
        fill = fill,
        border = border,
    )
}

fun resolveXmbSwitchColors(resolved: ResolvedLook, checked: Boolean): XmbSwitchColors = XmbSwitchColors(
    trackLine = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    thumbFill = if (checked) resolved.controlTrackOn else resolved.controlTrackOff,
    thumbBorder = if (checked) resolved.controlThumbOn else resolved.controlBorder,
)

fun resolveXmbCheckboxColors(resolved: ResolvedLook, checked: Boolean): XmbCheckboxColors = XmbCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else Color.Transparent,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    checkTint = resolved.controlThumbOn,
)

fun resolveXmbRadioColors(resolved: ResolvedLook, selected: Boolean): XmbRadioColors = XmbRadioColors(
    ringBorder = if (selected) resolved.controlTrackOn else resolved.controlBorder,
    dotFill = resolved.controlTrackOn,
)

fun resolveXmbSliderOrbColors(resolved: ResolvedLook): XmbSliderOrbColors = XmbSliderOrbColors(
    fill = resolved.controlTrackOn,
    border = resolved.controlThumbOn,
)

fun resolveRoundedSliderTrackHeight(thumbStyle: SliderThumbStyle): Dp = if (thumbStyle == SliderThumbStyle.XMB_ORB) 5.dp else 8.dp

fun resolveRoundedSliderTrackStrokeWidth(resolved: ResolvedLook): Dp = if (resolved.highContrast) resolved.controlBorderWidth else 1.dp

fun resolveXmbControlBorderWidth(resolved: ResolvedLook): Dp = if (resolved.highContrast) resolved.controlBorderWidth else 1.5.dp

data class LcarsCheckboxColors(val boxFill: Color, val checkTint: Color, val border: Color = boxFill)

fun resolveLcarsCheckboxColors(
    colorScheme: ColorScheme,
    checked: Boolean,
    highContrast: Boolean = false,
): LcarsCheckboxColors = LcarsCheckboxColors(
    boxFill = if (checked) colorScheme.primary else colorScheme.surfaceContainerHigh,
    checkTint = ColorContrast.bestOnColor(
        colorScheme.primary,
        colorScheme.onPrimary,
        colorScheme.onSurface,
        ColorContrast.textFloor(highContrast),
    ),
    border = colorScheme.primary,
)

fun resolveLcarsCheckboxColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
    enabled: Boolean = true,
): LcarsCheckboxColors {
    val enabledColors = resolveLcarsCheckboxColors(
        colorScheme = colorScheme,
        checked = checked,
        highContrast = look.highContrast,
    )
    if (enabled) {
        return enabledColors
    }
    val parentEnvelope = lcarsParentSurfaceEnvelope(look, colorScheme)
    val mutedFill = resolveLcarsDisabledFill(
        enabledFill = enabledColors.boxFill,
        cardSurfaceOpaque = parentEnvelope.first(),
        disabledAlpha = stateTokens.disabledAlpha,
        parentSurfaceEnvelope = parentEnvelope,
        highContrast = look.highContrast,
    )
    return LcarsCheckboxColors(
        boxFill = mutedFill,
        checkTint = resolveLcarsDisabledForeground(
            enabledForeground = enabledColors.checkTint,
            mutedFill = mutedFill,
            highContrast = look.highContrast,
        ),
        border = resolveLcarsDisabledBorder(
            enabledBorder = enabledColors.border,
            mutedFill = mutedFill,
            parentSurfaceEnvelope = parentEnvelope,
            disabledAlpha = stateTokens.disabledAlpha,
            highContrast = look.highContrast,
        ),
    )
}

data class LcarsSwitchColors(
    val trackFill: Color,
    val border: Color,
    val foreground: Color,
)

data class LcarsRadioColors(
    val ringFill: Color,
    val border: Color,
    val indicatorFill: Color,
)

private fun lcarsOpaqueOverSurface(color: Color, surfaceOpaque: Color): Color = if (color.alpha < 1f) {
    ColorContrast.blend(surfaceOpaque, color, color.alpha)
} else {
    color.copy(alpha = 1f)
}

private fun lcarsParentSurfaceEnvelope(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): List<Color> {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    return listOf(
        lcarsOpaqueOverSurface(look.cardSurface, surfaceOpaque),
        lcarsOpaqueOverSurface(colorScheme.background, surfaceOpaque),
        surfaceOpaque,
        lcarsOpaqueOverSurface(colorScheme.surfaceContainer, surfaceOpaque),
        lcarsOpaqueOverSurface(colorScheme.surfaceContainerHigh, surfaceOpaque),
        lcarsOpaqueOverSurface(colorScheme.surfaceContainerHighest, surfaceOpaque),
    )
}

private fun resolveLcarsDisabledFill(
    enabledFill: Color,
    cardSurfaceOpaque: Color,
    disabledAlpha: Float,
    parentSurfaceEnvelope: List<Color> = emptyList(),
    highContrast: Boolean = false,
): Color {
    val enabledFillOpaque = lcarsOpaqueOverSurface(enabledFill, cardSurfaceOpaque)
    val baseMutedFill = ColorContrast.blend(cardSurfaceOpaque, enabledFillOpaque, disabledAlpha)
    if (!highContrast || parentSurfaceEnvelope.isEmpty()) {
        return baseMutedFill
    }
    val minRatio = ColorContrast.chromeFloor(highContrast)
    fun borderFeasible(candidateFill: Color): Boolean {
        val backgrounds = listOf(candidateFill) + parentSurfaceEnvelope
        return backgrounds.all { ColorContrast.contrastRatio(ColorContrast.WHITE, it) >= minRatio } ||
            backgrounds.all { ColorContrast.contrastRatio(ColorContrast.BLACK, it) >= minRatio }
    }
    if (borderFeasible(baseMutedFill)) {
        return baseMutedFill
    }
    val whiteClearsParents = parentSurfaceEnvelope.all { ColorContrast.contrastRatio(ColorContrast.WHITE, it) >= minRatio }
    val blackClearsParents = parentSurfaceEnvelope.all { ColorContrast.contrastRatio(ColorContrast.BLACK, it) >= minRatio }
    val fallbackAnchor = when {
        whiteClearsParents -> ColorContrast.BLACK
        blackClearsParents -> ColorContrast.WHITE
        else -> ColorContrast.BLACK
    }
    val clampTarget = if (borderFeasible(cardSurfaceOpaque)) cardSurfaceOpaque else fallbackAnchor
    if (!borderFeasible(clampTarget)) {
        return baseMutedFill
    }
    var lo = 0f
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        val candidate = ColorContrast.blend(baseMutedFill, clampTarget, mid)
        if (borderFeasible(candidate)) hi = mid else lo = mid
    }
    return ColorContrast.blend(baseMutedFill, clampTarget, hi)
}

private fun resolveLcarsDisabledForeground(
    enabledForeground: Color,
    mutedFill: Color,
    highContrast: Boolean,
): Color = ColorContrast.ensureMinContrast(
    fg = ColorContrast.blend(enabledForeground, mutedFill, 0.32f),
    bg = mutedFill,
    minRatio = ColorContrast.chromeFloor(highContrast),
)

private fun resolveLcarsDisabledBorder(
    enabledBorder: Color,
    mutedFill: Color,
    parentSurfaceEnvelope: List<Color>,
    disabledAlpha: Float,
    highContrast: Boolean,
): Color {
    val cardSurfaceOpaque = parentSurfaceEnvelope.first()
    val enabledBorderOpaque = lcarsOpaqueOverSurface(enabledBorder, cardSurfaceOpaque)
    val mutedBorderSeed = ColorContrast.blend(cardSurfaceOpaque, enabledBorderOpaque, disabledAlpha)
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = mutedBorderSeed,
        backgrounds = listOf(mutedFill) + parentSurfaceEnvelope,
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
}

fun resolveLcarsSwitchColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
    enabled: Boolean = true,
): LcarsSwitchColors {
    val enabledFill = if (checked) colorScheme.primary else colorScheme.surfaceContainerHigh
    val enabledBorder = if (checked) colorScheme.primary else colorScheme.outlineVariant
    val enabledForeground = ColorContrast.bestOnColor(
        enabledFill,
        colorScheme.onPrimary,
        colorScheme.onSurface,
        ColorContrast.textFloor(look.highContrast),
    )
    if (enabled) {
        return LcarsSwitchColors(
            trackFill = enabledFill,
            border = enabledBorder,
            foreground = enabledForeground,
        )
    }
    val parentEnvelope = lcarsParentSurfaceEnvelope(look, colorScheme)
    val mutedFill = resolveLcarsDisabledFill(
        enabledFill = enabledFill,
        cardSurfaceOpaque = parentEnvelope.first(),
        disabledAlpha = stateTokens.disabledAlpha,
        parentSurfaceEnvelope = parentEnvelope,
        highContrast = look.highContrast,
    )
    return LcarsSwitchColors(
        trackFill = mutedFill,
        border = resolveLcarsDisabledBorder(
            enabledBorder = enabledBorder,
            mutedFill = mutedFill,
            parentSurfaceEnvelope = parentEnvelope,
            disabledAlpha = stateTokens.disabledAlpha,
            highContrast = look.highContrast,
        ),
        foreground = resolveLcarsDisabledForeground(
            enabledForeground = enabledForeground,
            mutedFill = mutedFill,
            highContrast = look.highContrast,
        ),
    )
}

fun resolveLcarsRadioColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    selected: Boolean,
    enabled: Boolean = true,
): LcarsRadioColors {
    val enabledFill = if (selected) colorScheme.primary else colorScheme.surfaceContainerHigh
    val enabledBorder = colorScheme.primary
    val enabledIndicator = ColorContrast.bestOnColor(
        colorScheme.primary,
        colorScheme.onPrimary,
        colorScheme.onSurface,
        ColorContrast.textFloor(look.highContrast),
    )
    if (enabled) {
        return LcarsRadioColors(
            ringFill = enabledFill,
            border = enabledBorder,
            indicatorFill = enabledIndicator,
        )
    }
    val parentEnvelope = lcarsParentSurfaceEnvelope(look, colorScheme)
    val mutedFill = resolveLcarsDisabledFill(
        enabledFill = enabledFill,
        cardSurfaceOpaque = parentEnvelope.first(),
        disabledAlpha = stateTokens.disabledAlpha,
        parentSurfaceEnvelope = parentEnvelope,
        highContrast = look.highContrast,
    )
    return LcarsRadioColors(
        ringFill = mutedFill,
        border = resolveLcarsDisabledBorder(
            enabledBorder = enabledBorder,
            mutedFill = mutedFill,
            parentSurfaceEnvelope = parentEnvelope,
            disabledAlpha = stateTokens.disabledAlpha,
            highContrast = look.highContrast,
        ),
        indicatorFill = resolveLcarsDisabledForeground(
            enabledForeground = enabledIndicator,
            mutedFill = mutedFill,
            highContrast = look.highContrast,
        ),
    )
}

data class LcarsSliderColors(
    val thumbFill: Color,
    val thumbBorder: Color,
    val filledSegmentFill: Color,
    val unfilledSegmentFill: Color,
    val unfilledSegmentOutline: Color,
)

@Immutable
data class SegmentedPillSliderTrackColors(
    val filledSegmentFill: Color,
    val unfilledSegmentFill: Color,
    val unfilledSegmentOutline: Color,
)

@Immutable
data class SegmentedPillSliderDimensions(
    val segmentGap: Dp,
    val segmentHeight: Dp,
)

val SEGMENTED_PILL_SLIDER_NEUTRAL_GAP: Dp = 3.dp
val SEGMENTED_PILL_SLIDER_NEUTRAL_HEIGHT: Dp = 10.dp

/**
 * Resolves segmented pill slider track dimensions. LCARS keeps its scaled [ResolvedLook.lcars]
 * segment geometry, while non-LCARS packs (such as Orbital HUD) use neutral pill dimensions.
 */
fun resolveSegmentedPillSliderDimensions(
    look: ResolvedLook,
    useLcarsDimensions: Boolean,
): SegmentedPillSliderDimensions = if (useLcarsDimensions) {
    SegmentedPillSliderDimensions(
        segmentGap = look.lcars.sliderSegmentGap,
        segmentHeight = look.lcars.sliderSegmentHeight,
    )
} else {
    SegmentedPillSliderDimensions(
        segmentGap = SEGMENTED_PILL_SLIDER_NEUTRAL_GAP,
        segmentHeight = SEGMENTED_PILL_SLIDER_NEUTRAL_HEIGHT,
    )
}

/**
 * Resolves WCAG-checked segmented pill track colors for non-LCARS themes (such as Orbital HUD).
 *
 * Seeds active fills from [ResolvedLook.controlTrackOn] and inactive outlines from [trackOutline],
 * clamping both to the stricter of [ResolvedLook.chromeFloor] and [ColorContrast.chromeFloor]
 * against the composited [trackFill] and parent surface envelope.
 */
fun resolveSegmentedPillSliderTrackColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    trackFill: Color,
    trackOutline: Color,
    highContrast: Boolean = look.highContrast,
): SegmentedPillSliderTrackColors {
    val chromeFloor = maxOf(look.chromeFloor, ColorContrast.chromeFloor(highContrast))
    val opaqueSurface = colorScheme.surface.copy(alpha = 1f)
    val opaqueTrackFill = if (trackFill.alpha < 1f) {
        ColorContrast.blend(opaqueSurface, trackFill, trackFill.alpha)
    } else {
        trackFill.copy(alpha = 1f)
    }
    val surfaceEnvelope = buildList {
        if (look.frostedCardEnvelope.isNotEmpty()) {
            addAll(look.frostedCardEnvelope.map { it.copy(alpha = 1f) })
        }
        add(look.cardContrastSurface.copy(alpha = 1f))
        add(opaqueSurface)
        add(colorScheme.background.copy(alpha = 1f))
        add(colorScheme.surfaceContainer.copy(alpha = 1f))
        add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
        add(colorScheme.surfaceContainerHighest.copy(alpha = 1f))
    }.distinct()
    val filledSeed = look.controlTrackOn.copy(alpha = 1f)
    val filledSegmentFill = ColorContrast.ensureMinContrastAgainstAll(
        fg = filledSeed,
        backgrounds = listOf(opaqueTrackFill) + surfaceEnvelope,
        minRatio = chromeFloor,
    )
    val outlineSeed = if (trackOutline.alpha < 1f) {
        ColorContrast.blend(opaqueSurface, trackOutline, trackOutline.alpha)
    } else {
        trackOutline.copy(alpha = 1f)
    }
    val unfilledSegmentOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = outlineSeed,
        backgrounds = listOf(opaqueTrackFill) + surfaceEnvelope,
        minRatio = chromeFloor,
    )
    return SegmentedPillSliderTrackColors(
        filledSegmentFill = filledSegmentFill,
        unfilledSegmentFill = opaqueTrackFill,
        unfilledSegmentOutline = unfilledSegmentOutline,
    )
}

fun resolveLcarsSliderColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    trackFill: Color,
    trackOutline: Color,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean = true,
    highContrast: Boolean = look.highContrast,
): LcarsSliderColors {
    val surfaceEnvelope = lcarsParentSurfaceEnvelope(look, colorScheme)
    val cardSurfaceOpaque = surfaceEnvelope.first()
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val enabledUnfilledFillOpaque = lcarsOpaqueOverSurface(trackFill, cardSurfaceOpaque)
    val enabledOutlineOpaque = lcarsOpaqueOverSurface(trackOutline, cardSurfaceOpaque)
    val enabledUnfilledOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = enabledOutlineOpaque,
        backgrounds = listOf(enabledUnfilledFillOpaque) + surfaceEnvelope,
        minRatio = chromeFloor,
    )
    val enabledColors = LcarsSliderColors(
        thumbFill = colorScheme.primary,
        thumbBorder = colorScheme.background,
        filledSegmentFill = colorScheme.primary,
        unfilledSegmentFill = trackFill,
        unfilledSegmentOutline = enabledUnfilledOutline,
    )
    if (enabled) {
        return enabledColors
    }
    val disabledAlpha = stateTokens.disabledAlpha

    val mutedUnfilledFill = resolveLcarsDisabledFill(
        enabledFill = trackFill,
        cardSurfaceOpaque = cardSurfaceOpaque,
        disabledAlpha = disabledAlpha,
    )
    val mutedOutlineSeed = ColorContrast.blend(cardSurfaceOpaque, enabledOutlineOpaque, disabledAlpha)
    val disabledUnfilledOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = mutedOutlineSeed,
        backgrounds = listOf(mutedUnfilledFill) + surfaceEnvelope,
        minRatio = chromeFloor,
    )

    val enabledPrimaryOpaque = lcarsOpaqueOverSurface(colorScheme.primary, cardSurfaceOpaque)
    val mutedPrimarySeed = ColorContrast.blend(cardSurfaceOpaque, enabledPrimaryOpaque, disabledAlpha)
    val disabledPrimary = ColorContrast.ensureMinContrastAgainstAll(
        fg = mutedPrimarySeed,
        backgrounds = surfaceEnvelope,
        minRatio = chromeFloor,
    )

    val enabledThumbBorderOpaque = lcarsOpaqueOverSurface(colorScheme.background, cardSurfaceOpaque)
    val disabledThumbBorder = ColorContrast.ensureMinContrast(
        fg = enabledThumbBorderOpaque,
        bg = disabledPrimary,
        minRatio = chromeFloor,
    )

    return LcarsSliderColors(
        thumbFill = disabledPrimary,
        thumbBorder = disabledThumbBorder,
        filledSegmentFill = disabledPrimary,
        unfilledSegmentFill = mutedUnfilledFill,
        unfilledSegmentOutline = disabledUnfilledOutline,
    )
}

data class SegmentedPillSegmentLayout(
    val logicalIndex: Int,
    val visualIndex: Int,
    val leftPx: Float,
    val isFilled: Boolean,
)

data class SegmentedPillTrackGeometry(
    val segments: Int,
    val filledCount: Int,
    val gapPx: Float,
    val segmentWidthPx: Float,
    val segmentHeightPx: Float,
    val isRtl: Boolean = false,
) {
    fun visualIndexFor(logicalIndex: Int): Int = if (isRtl) (segments - 1 - logicalIndex) else logicalIndex

    fun leftPxFor(logicalIndex: Int): Float = visualIndexFor(logicalIndex) * (segmentWidthPx + gapPx)

    fun isFilled(logicalIndex: Int): Boolean = logicalIndex < filledCount

    fun segmentLayouts(): List<SegmentedPillSegmentLayout> = List(segments) { logicalIndex ->
        SegmentedPillSegmentLayout(
            logicalIndex = logicalIndex,
            visualIndex = visualIndexFor(logicalIndex),
            leftPx = leftPxFor(logicalIndex),
            isFilled = isFilled(logicalIndex),
        )
    }
}

fun resolveSegmentedPillTrackGeometry(
    trackWidthPx: Float,
    trackHeightPx: Float,
    segments: Int,
    nominalGapPx: Float,
    nominalHeightPx: Float,
    fraction: Float,
    isRtl: Boolean = false,
): SegmentedPillTrackGeometry? {
    if (trackWidthPx <= 0f || trackHeightPx <= 0f || segments <= 0) return null
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val filledCount = (clampedFraction * segments).roundToInt().coerceIn(0, segments)
    val safeNominalGap = if (nominalGapPx.isFinite()) nominalGapPx.coerceAtLeast(0f) else 0f
    val effectiveGapPx = if (segments > 1) {
        val maxTotalGap = (trackWidthPx - segments * 1f).coerceAtLeast(0f)
        val nominalTotalGap = safeNominalGap * (segments - 1)
        minOf(nominalTotalGap, maxTotalGap) / (segments - 1)
    } else {
        0f
    }
    val segmentWidthPx = ((trackWidthPx - effectiveGapPx * (segments - 1)) / segments).coerceAtLeast(0f)
    val safeNominalHeight = if (nominalHeightPx.isFinite()) nominalHeightPx else 0f
    val segmentHeightPx = safeNominalHeight.coerceIn(0f, trackHeightPx)
    if (segmentWidthPx <= 0f || segmentHeightPx <= 0f) return null
    return SegmentedPillTrackGeometry(
        segments = segments,
        filledCount = filledCount,
        gapPx = effectiveGapPx,
        segmentWidthPx = segmentWidthPx,
        segmentHeightPx = segmentHeightPx,
        isRtl = isRtl,
    )
}

fun resolveWinampLedSwitchLabelColor(
    colorScheme: ColorScheme,
    checked: Boolean,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): Color = if (checked) {
    ColorContrast.ensureMinContrast(
        colorScheme.primary,
        colorScheme.surfaceContainerHighest,
        textFloor,
    )
} else {
    colorScheme.onSurfaceVariant
}

fun resolveWinampFaderGripColor(
    colorScheme: ColorScheme,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    colorScheme.primary,
    colorScheme.surfaceContainerHighest,
    chromeFloor,
)

fun resolveSharpSliderActiveFillColor(
    colorScheme: ColorScheme,
    trackFill: Color,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    colorScheme.primary,
    trackFill,
    chromeFloor,
)

fun resolveWinampLedSwitchCheckedIndicatorColor(
    colorScheme: ColorScheme,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    colorScheme.primary,
    colorScheme.surfaceContainerHighest,
    chromeFloor,
)

const val FROSTED_NATIVE_CONTROL_REFRACTION = 0.85f
const val FROSTED_NATIVE_SWITCH_CHECKED_ALPHA = 0.42f
const val FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA = 0.68f
const val FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA = 0.45f
const val FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA = 0.68f
const val FROSTED_NATIVE_RADIO_SELECTED_ALPHA = 0.42f
const val FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA = 0.68f
const val FROSTED_NATIVE_SLIDER_THUMB_ALPHA = 0.86f
private const val FROSTED_NATIVE_NESTED_ACTIVE_ALPHA = 0.78f

private data class FrostedNativeSurfaceResolution(
    val useLiquidGlassSurface: Boolean,
    val surfaceTint: Color,
    val surfaceIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

private fun lerpFrostedSrgb(from: Color, to: Color, t: Float): Color {
    val clamped = t.coerceIn(0f, 1f)
    return Color(
        red = from.red + (to.red - from.red) * clamped,
        green = from.green + (to.green - from.green) * clamped,
        blue = from.blue + (to.blue - from.blue) * clamped,
        alpha = from.alpha,
    )
}

private fun resolveFrostedNativeSurface(
    baseSurface: Color,
    requestedAlpha: Float,
    activeFill: Boolean,
    minContrast: Double,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSurfaceResolution {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val surfaceIsLight = ColorContrast.isLightSurface(opaqueBase)
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

    if (!glassEnabled || look.highContrast || look.surfaceTreatment != SurfaceTreatment.FROSTED) {
        return FrostedNativeSurfaceResolution(
            useLiquidGlassSurface = false,
            surfaceTint = opaqueBase,
            surfaceIsLight = surfaceIsLight,
            compositeEnvelope = listOf(opaqueBase),
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
        )
    }

    if (inFrostedHost) {
        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = colorScheme.surfaceContainerHigh,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = themeIsLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        if (!activeFill) {
            val insetFill = resolveFrostedInsetContainerColor(
                colorScheme = colorScheme,
                isLight = themeIsLight,
            )
            val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(insetFill, it) }
            return FrostedNativeSurfaceResolution(
                useLiquidGlassSurface = false,
                surfaceTint = insetFill,
                surfaceIsLight = themeIsLight,
                compositeEnvelope = hostEnvelope + insetEnvelope,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
        }
        val anchorInk = if (surfaceIsLight) ColorContrast.BLACK else ColorContrast.WHITE
        val anchorTarget = if (surfaceIsLight) ColorContrast.WHITE else ColorContrast.BLACK
        val initialAlpha = maxOf(requestedAlpha, FROSTED_NATIVE_NESTED_ACTIVE_ALPHA).coerceIn(0f, 1f)

        fun nestedEnvelopeFor(candidateFill: Color): List<Color> = hostEnvelope.map { ColorContrast.compositeOver(candidateFill, it) }

        fun isNestedFeasible(candidateFill: Color): Boolean = nestedEnvelopeFor(candidateFill).all {
            ColorContrast.contrastRatio(anchorInk, it) >= minContrast
        }

        var resolvedInsetFill = opaqueBase.copy(alpha = initialAlpha)
        if (!isNestedFeasible(resolvedInsetFill)) {
            if (isNestedFeasible(opaqueBase)) {
                var lo = initialAlpha
                var hi = 1f
                repeat(12) {
                    val mid = (lo + hi) * 0.5f
                    if (isNestedFeasible(opaqueBase.copy(alpha = mid))) hi = mid else lo = mid
                }
                resolvedInsetFill = opaqueBase.copy(alpha = hi)
            } else {
                var lo = 0f
                var hi = 1f
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    val candidate = lerpFrostedSrgb(opaqueBase, anchorTarget, mid).copy(alpha = 1f)
                    if (isNestedFeasible(candidate)) hi = mid else lo = mid
                }
                resolvedInsetFill = lerpFrostedSrgb(opaqueBase, anchorTarget, hi).copy(alpha = 1f)
            }
        }
        val combinedEnvelope = listOf(resolvedInsetFill.copy(alpha = 1f)) + nestedEnvelopeFor(resolvedInsetFill)
        return FrostedNativeSurfaceResolution(
            useLiquidGlassSurface = false,
            surfaceTint = resolvedInsetFill,
            surfaceIsLight = surfaceIsLight,
            compositeEnvelope = combinedEnvelope,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
    }

    // Standalone frosted surface: calibrate via ColorContrast.resolveLiquidGlassTint and
    // ColorContrast.frostedControlCompositeEnvelope with explicit surface polarity and palette overlay.
    val baseEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = opaqueBase,
        alpha = requestedAlpha,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = minContrast,
    )
    var calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = opaqueBase,
        alpha = requestedAlpha,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        minTextContrast = minContrast,
    )
    var renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
        tint = calibratedTint,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val anchorInk = if (surfaceIsLight) ColorContrast.BLACK else ColorContrast.WHITE
    val anchorTarget = if (surfaceIsLight) ColorContrast.WHITE else ColorContrast.BLACK

    fun isRenderedFeasible(candidateTint: Color): Boolean {
        val overlaid = ColorContrast.applyLiquidGlassOverlayTint(
            tint = candidateTint,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = overlaid,
            highlight = highlight,
            isLight = surfaceIsLight,
            refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        ).all { ColorContrast.contrastRatio(anchorInk, it) >= minContrast }
    }

    if (renderedTint != calibratedTint && !isRenderedFeasible(calibratedTint)) {
        val extremeAtAlpha = anchorTarget.copy(alpha = calibratedTint.alpha)
        if (isRenderedFeasible(extremeAtAlpha)) {
            var lo = 0f
            var hi = 1f
            repeat(16) {
                val mid = (lo + hi) * 0.5f
                val candidate = lerpFrostedSrgb(calibratedTint, anchorTarget, mid).copy(alpha = calibratedTint.alpha)
                if (isRenderedFeasible(candidate)) hi = mid else lo = mid
            }
            calibratedTint = lerpFrostedSrgb(calibratedTint, anchorTarget, hi).copy(alpha = calibratedTint.alpha)
        } else {
            var loAlpha = calibratedTint.alpha
            var hiAlpha = ColorContrast.LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX
            repeat(16) {
                val midAlpha = (loAlpha + hiAlpha) * 0.5f
                val candidate = anchorTarget.copy(alpha = midAlpha)
                if (isRenderedFeasible(candidate)) hiAlpha = midAlpha else loAlpha = midAlpha
            }
            calibratedTint = anchorTarget.copy(alpha = hiAlpha)
        }
        renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
            tint = calibratedTint,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
    }

    val renderedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
        tint = renderedTint,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
    )
    val fullEnvelope = if (renderedTint == calibratedTint) {
        baseEnvelope
    } else {
        baseEnvelope + renderedEnvelope
    }
    return FrostedNativeSurfaceResolution(
        useLiquidGlassSurface = true,
        surfaceTint = calibratedTint,
        surfaceIsLight = surfaceIsLight,
        compositeEnvelope = fullEnvelope,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
}

data class FrostedNativeSwitchColors(
    val useLiquidGlassSurface: Boolean,
    val trackTint: Color,
    val trackIsLight: Boolean,
    val trackCompositeEnvelope: List<Color>,
    val trackBorderColor: Color,
    val thumbFillColor: Color,
    val thumbBorderColor: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

fun resolveFrostedNativeSwitchColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    checked: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSwitchColors {
    val baseTrackColor = if (checked) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseTrackColor,
        requestedAlpha = if (checked) FROSTED_NATIVE_SWITCH_CHECKED_ALPHA else FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA,
        activeFill = checked,
        minContrast = look.textFloor,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val trackBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    val rawThumbColor = if (checked) look.controlThumbOn else look.controlThumbOff
    val thumbFillColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawThumbColor,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    val thumbBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    return FrostedNativeSwitchColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        trackTint = surface.surfaceTint,
        trackIsLight = surface.surfaceIsLight,
        trackCompositeEnvelope = surface.compositeEnvelope,
        trackBorderColor = trackBorderColor,
        thumbFillColor = thumbFillColor,
        thumbBorderColor = thumbBorderColor,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

data class FrostedNativeCheckboxColors(
    val useLiquidGlassSurface: Boolean,
    val boxTint: Color,
    val boxIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val borderColor: Color,
    val checkTint: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

fun resolveFrostedNativeCheckboxColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    checked: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeCheckboxColors {
    val baseFill = if (checked) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseFill,
        requestedAlpha = if (checked) FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA else FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA,
        activeFill = checked,
        minContrast = look.textFloor,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val borderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    val checkTint = ColorContrast.ensureMinContrastAgainstAll(
        fg = look.controlThumbOn,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.textFloor,
    )
    return FrostedNativeCheckboxColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        boxTint = surface.surfaceTint,
        boxIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        borderColor = borderColor,
        checkTint = checkTint,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

data class FrostedNativeRadioColors(
    val useLiquidGlassSurface: Boolean,
    val ringTint: Color,
    val ringIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val ringBorder: Color,
    val dotColor: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

fun resolveFrostedNativeRadioColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    selected: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeRadioColors {
    val baseFill = if (selected) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseFill,
        requestedAlpha = if (selected) FROSTED_NATIVE_RADIO_SELECTED_ALPHA else FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA,
        activeFill = selected,
        minContrast = look.textFloor,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val ringBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (selected) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    val dotColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = look.controlThumbOn,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    return FrostedNativeRadioColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        ringTint = surface.surfaceTint,
        ringIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        ringBorder = ringBorder,
        dotColor = dotColor,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

data class FrostedNativeSliderThumbColors(
    val useLiquidGlassSurface: Boolean,
    val thumbTint: Color,
    val thumbIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val thumbBorder: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

fun resolveFrostedNativeSliderThumbColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSliderThumbColors {
    val surface = resolveFrostedNativeSurface(
        baseSurface = look.controlThumbOn,
        requestedAlpha = FROSTED_NATIVE_SLIDER_THUMB_ALPHA,
        activeFill = true,
        minContrast = look.textFloor,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val thumbBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = surface.compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    return FrostedNativeSliderThumbColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        thumbTint = surface.surfaceTint,
        thumbIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        thumbBorder = thumbBorder,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

@Immutable
data class MacAquaSwitchColors(
    val checkedTrackGel: MacAquaGelStyle,
    val uncheckedTrackFill: Color,
    val uncheckedTrackBorder: Color,
    val thumbTopFill: Color,
    val thumbBottomFill: Color,
    val thumbBorder: Color,
)

@Immutable
data class MacAquaCheckboxColors(
    val checkedGel: MacAquaGelStyle,
    val uncheckedFill: Color,
    val uncheckedBorder: Color,
    val checkTint: Color,
)

@Immutable
data class MacAquaRadioColors(
    val selectedGel: MacAquaGelStyle,
    val unselectedFill: Color,
    val unselectedBorder: Color,
    val dotColor: Color,
)

@Immutable
data class MacAquaSliderOrbColors(
    val orbGel: MacAquaGelStyle,
    val border: Color,
)

fun resolveMacAquaSwitchColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    switchUncheckedOutlineColor: Color,
    checked: Boolean,
    glassEnabled: Boolean,
    policy: MacAquaAccessibilityPolicy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
): MacAquaSwitchColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val preferredThumbTop = if (allowSpecular) {
        specularHighlight
    } else if (checked) {
        resolved.controlThumbOn
    } else {
        resolved.controlThumbOff
    }
    val checkedTrackGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = preferredThumbTop,
        alternateForeground = colorScheme.onPrimary,
        minContrastRatio = chromeFloor,
        cornerRadius = 13.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUncheckedTrack = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val uncheckedTrackFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
    } else {
        opaqueUncheckedTrack
    }
    val uncheckedTrackBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = switchUncheckedOutlineColor,
        bg1 = opaqueUncheckedTrack,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )

    val activeTrackBase = if (checked) checkedTrackGel.base.copy(alpha = 1f) else opaqueUncheckedTrack
    val activeTrackPeak = if (checked && allowSpecular) checkedTrackGel.specularPeakSurface else activeTrackBase
    val thumbTopFill = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = preferredThumbTop,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = preferredThumbTop,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    val thumbBottomFill = if (!allowSpecular) {
        thumbTopFill
    } else if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.surfaceContainerHigh,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.surfaceContainerHigh,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    val preferredThumbBorder = if (allowSpecular) specularHighlight else resolved.controlBorder
    val thumbBorder = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = preferredThumbBorder,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = preferredThumbBorder,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    return MacAquaSwitchColors(
        checkedTrackGel = checkedTrackGel,
        uncheckedTrackFill = uncheckedTrackFill,
        uncheckedTrackBorder = uncheckedTrackBorder,
        thumbTopFill = thumbTopFill,
        thumbBottomFill = thumbBottomFill,
        thumbBorder = thumbBorder,
    )
}

fun resolveMacAquaCheckboxColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaCheckboxColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val checkedGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimary,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = chromeFloor,
        cornerRadius = 6.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUnchecked = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val uncheckedFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    } else {
        opaqueUnchecked
    }
    val uncheckedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outlineVariant,
        bg1 = opaqueUnchecked,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val checkTint = checkedGel.contentColor ?: ColorContrast.bestOnColor(
        container = checkedGel.specularPeakSurface,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return MacAquaCheckboxColors(
        checkedGel = checkedGel,
        uncheckedFill = uncheckedFill,
        uncheckedBorder = uncheckedBorder,
        checkTint = checkTint,
    )
}

fun resolveMacAquaRadioColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaRadioColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val selectedGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimary,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = chromeFloor,
        cornerRadius = 10.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUnselected = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val unselectedFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
    } else {
        opaqueUnselected
    }
    val unselectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outlineVariant,
        bg1 = opaqueUnselected,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val dotColor = selectedGel.contentColor ?: ColorContrast.bestOnColor(
        container = selectedGel.specularPeakSurface,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return MacAquaRadioColors(
        selectedGel = selectedGel,
        unselectedFill = unselectedFill,
        unselectedBorder = unselectedBorder,
        dotColor = dotColor,
    )
}

fun resolveMacAquaSliderOrbColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaSliderOrbColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val orbGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primaryContainer,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.primary,
        alternateForeground = colorScheme.onPrimaryContainer,
        minContrastRatio = chromeFloor,
        cornerRadius = 10.dp,
        allowSpecular = allowSpecular,
    )
    val orbPeak = if (allowSpecular) orbGel.specularPeakSurface else orbGel.base.copy(alpha = 1f)
    val border = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.primary,
        bg1 = orbGel.base.copy(alpha = 1f),
        bg2 = orbPeak,
        minRatio = chromeFloor,
    )
    return MacAquaSliderOrbColors(
        orbGel = orbGel,
        border = border,
    )
}

data class ArtDecoCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

data class ArtDecoRadioColors(
    val border: Color,
    val innerFill: Color,
)

/**
 * Resolves the diamond stroke color for Art Deco checkbox and radio indicators.
 * Uses [ResolvedLook.controlTrackOn] when checked/selected and [ResolvedLook.controlBorder] when inactive.
 */
fun artDecoDiamondBorderColor(
    active: Boolean,
    resolved: ResolvedLook,
): Color = if (active) resolved.controlTrackOn else resolved.controlBorder

fun resolveArtDecoCheckboxColors(
    resolved: ResolvedLook,
    checked: Boolean,
): ArtDecoCheckboxColors = ArtDecoCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else Color.Transparent,
    border = artDecoDiamondBorderColor(active = checked, resolved = resolved),
    checkTint = resolved.controlThumbOn,
)

fun resolveArtDecoRadioColors(
    resolved: ResolvedLook,
    selected: Boolean,
): ArtDecoRadioColors = ArtDecoRadioColors(
    border = artDecoDiamondBorderColor(active = selected, resolved = resolved),
    innerFill = resolved.controlTrackOn,
)
