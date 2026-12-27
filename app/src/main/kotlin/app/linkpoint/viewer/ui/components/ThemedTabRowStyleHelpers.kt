package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

/**
 * Resolves frosted tab row colors and divider contrast against the full Liquid Glass composite
 * envelope, propagating [ResolvedLook.textFloor] and [ResolvedLook.chromeFloor].
 */
internal fun resolveFrostedThemedTabRowStyle(
    look: ResolvedLook,
    containerColor: Color,
    dividerStyle: ResolvedThemedDividerStyle,
    inFrostedHost: Boolean,
    glassEnabled: Boolean,
    colorScheme: ColorScheme?,
    showIndicator: Boolean,
): ThemedTabRowStyle {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    if (inFrostedHost && glassEnabled) {
        val insetContainerColor = colorScheme?.let {
            resolveFrostedInsetContainerColor(colorScheme = it, isLight = look.isLight)
        } ?: containerColor.copy(alpha = if (look.isLight) 0.20f else 0.18f)
        val hostBaseSurface = colorScheme?.surfaceContainerHigh ?: containerColor
        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = hostBaseSurface,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = look.specularHighlight,
            isLight = look.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
            minTextContrast = look.textFloor,
        )
        val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(insetContainerColor, it) }
        val nestedEnvelope = hostEnvelope + insetEnvelope
        return ThemedTabRowStyle(
            containerColor = insetContainerColor,
            contentColor = ColorContrast.ensureMinContrastAgainstAll(
                look.textButtonContent,
                nestedEnvelope,
                look.textFloor,
            ),
            unselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
                look.segInactiveContent,
                nestedEnvelope,
                look.textFloor,
            ),
            dividerColor = ColorContrast.ensureMinContrastAgainstAll(
                dividerStyle.color,
                nestedEnvelope,
                look.chromeFloor,
            ),
            dividerThickness = dividerStyle.thickness,
            indicatorShape = look.navIndicatorShape,
            showIndicator = showIndicator,
        )
    }
    val envelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = containerColor,
        alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = look.textFloor,
    )
    return ThemedTabRowStyle(
        containerColor = containerColor,
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            look.textButtonContent,
            envelope,
            look.textFloor,
        ),
        unselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
            look.segInactiveContent,
            envelope,
            look.textFloor,
        ),
        dividerColor = ColorContrast.ensureMinContrastAgainstAll(
            dividerStyle.color,
            envelope,
            look.chromeFloor,
        ),
        dividerThickness = dividerStyle.thickness,
        indicatorShape = look.navIndicatorShape,
        showIndicator = showIndicator,
    )
}
