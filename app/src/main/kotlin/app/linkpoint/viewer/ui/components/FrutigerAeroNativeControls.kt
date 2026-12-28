package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

private const val AERO_SWITCH_UNCHECKED_ALPHA = 0.78f
private const val AERO_CHECKBOX_UNCHECKED_ALPHA = 0.72f
private const val AERO_RADIO_UNSELECTED_ALPHA = 0.75f

@Immutable
internal data class FrutigerAeroSwitchColors(
    val useGloss: Boolean,
    val trackTint: Color,
    val trackBorder: Color,
    val thumbTopFill: Color,
    val thumbBottomFill: Color,
    val thumbBorder: Color,
)

@Immutable
internal data class FrutigerAeroCheckboxColors(
    val useGloss: Boolean,
    val boxTint: Color,
    val boxBorder: Color,
    val checkTint: Color,
)

@Immutable
internal data class FrutigerAeroRadioColors(
    val useGloss: Boolean,
    val ringTint: Color,
    val ringBorder: Color,
    val dotColor: Color,
)

internal fun resolveFrutigerAeroControlCornerRadius(
    shape: Shape,
    width: Dp,
    height: Dp,
    fallback: Dp,
): Dp {
    val maxRadius = (minOf(width, height) / 2f).coerceAtLeast(0.dp)
    if (shape == RectangleShape) return 0.dp
    if (shape == CircleShape) return maxRadius
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(width.value.coerceAtLeast(0f), height.value.coerceAtLeast(0f))
        val topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
        return topStart.coerceAtMost(maxRadius)
    }
    return fallback.coerceAtMost(maxRadius)
}

internal fun resolveFrutigerAeroSwitchColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    checked: Boolean,
    glassEnabled: Boolean,
): FrutigerAeroSwitchColors {
    val useGloss = resolved.surfaceTreatment == SurfaceTreatment.GLOSS && !resolved.highContrast && glassEnabled
    val chromeFloor = ColorContrast.chromeFloor(resolved.highContrast)
    val opaqueTrackBase = if (checked) {
        colorScheme.primary.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    }
    val trackTint = if (useGloss && !checked) {
        colorScheme.surfaceContainerHighest.copy(alpha = AERO_SWITCH_UNCHECKED_ALPHA)
    } else {
        opaqueTrackBase
    }
    val trackGlossed = if (useGloss) {
        ColorContrast.aeroGlossCompositedSurface(opaqueTrackBase, specularHighlight)
    } else {
        opaqueTrackBase
    }
    val trackBorder = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = resolved.controlBorder,
            bg1 = opaqueTrackBase,
            bg2 = trackGlossed,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.controlBorder,
            backgrounds = listOf(opaqueTrackBase, trackGlossed, colorScheme.surface),
            minRatio = chromeFloor,
        )
    }
    val preferredThumbTop = if (useGloss) {
        specularHighlight
    } else if (checked) {
        resolved.controlThumbOn
    } else {
        resolved.controlThumbOff
    }
    val thumbTopFill = ColorContrast.ensureMinContrastAgainstBoth(
        fg = preferredThumbTop,
        bg1 = opaqueTrackBase,
        bg2 = trackGlossed,
        minRatio = chromeFloor,
    )
    val thumbBottomFill = if (!useGloss) {
        thumbTopFill
    } else {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.surfaceContainerHigh,
            bg1 = opaqueTrackBase,
            bg2 = trackGlossed,
            minRatio = chromeFloor,
        )
    }
    val preferredThumbBorder = if (useGloss) specularHighlight else resolved.controlBorder
    val thumbBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = preferredThumbBorder,
        bg1 = opaqueTrackBase,
        bg2 = trackGlossed,
        minRatio = chromeFloor,
    )
    return FrutigerAeroSwitchColors(
        useGloss = useGloss,
        trackTint = trackTint,
        trackBorder = trackBorder,
        thumbTopFill = thumbTopFill,
        thumbBottomFill = thumbBottomFill,
        thumbBorder = thumbBorder,
    )
}

internal fun resolveFrutigerAeroCheckboxColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    checked: Boolean,
    glassEnabled: Boolean,
): FrutigerAeroCheckboxColors {
    val useGloss = resolved.surfaceTreatment == SurfaceTreatment.GLOSS && !resolved.highContrast && glassEnabled
    val chromeFloor = ColorContrast.chromeFloor(resolved.highContrast)
    val textFloor = ColorContrast.textFloor(resolved.highContrast)
    val opaqueBoxBase = if (checked) {
        colorScheme.primary.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    }
    val boxTint = if (useGloss && !checked) {
        colorScheme.surfaceContainerHighest.copy(alpha = AERO_CHECKBOX_UNCHECKED_ALPHA)
    } else {
        opaqueBoxBase
    }
    val boxGlossed = if (useGloss) {
        ColorContrast.aeroGlossCompositedSurface(opaqueBoxBase, specularHighlight)
    } else {
        opaqueBoxBase
    }
    val boxBorder = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = resolved.controlBorder,
            bg1 = opaqueBoxBase,
            bg2 = boxGlossed,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.controlBorder,
            backgrounds = listOf(opaqueBoxBase, boxGlossed, colorScheme.surface),
            minRatio = chromeFloor,
        )
    }
    val checkTint = ColorContrast.bestOnGlossedColor(
        base = opaqueBoxBase,
        highlight = specularHighlight,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return FrutigerAeroCheckboxColors(
        useGloss = useGloss,
        boxTint = boxTint,
        boxBorder = boxBorder,
        checkTint = checkTint,
    )
}

internal fun resolveFrutigerAeroRadioColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    selected: Boolean,
    glassEnabled: Boolean,
): FrutigerAeroRadioColors {
    val useGloss = resolved.surfaceTreatment == SurfaceTreatment.GLOSS && !resolved.highContrast && glassEnabled
    val chromeFloor = ColorContrast.chromeFloor(resolved.highContrast)
    val textFloor = ColorContrast.textFloor(resolved.highContrast)
    val opaqueRingBase = if (selected) {
        colorScheme.primary.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    }
    val ringTint = if (useGloss && !selected) {
        colorScheme.surfaceContainerHighest.copy(alpha = AERO_RADIO_UNSELECTED_ALPHA)
    } else {
        opaqueRingBase
    }
    val ringGlossed = if (useGloss) {
        ColorContrast.aeroGlossCompositedSurface(opaqueRingBase, specularHighlight)
    } else {
        opaqueRingBase
    }
    val ringBorder = if (selected) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = resolved.controlBorder,
            bg1 = opaqueRingBase,
            bg2 = ringGlossed,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.controlBorder,
            backgrounds = listOf(opaqueRingBase, ringGlossed, colorScheme.surface),
            minRatio = chromeFloor,
        )
    }
    val dotColor = ColorContrast.bestOnGlossedColor(
        base = opaqueRingBase,
        highlight = specularHighlight,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return FrutigerAeroRadioColors(
        useGloss = useGloss,
        ringTint = ringTint,
        ringBorder = ringBorder,
        dotColor = dotColor,
    )
}
