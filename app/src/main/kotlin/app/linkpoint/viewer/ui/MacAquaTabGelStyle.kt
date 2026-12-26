package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle

internal data class MacAquaTabGelStyle(
    val base: Color,
    val highlight: Color,
    val contentColor: Color,
    val cornerRadius: Dp,
    val activeDotColor: Color,
)

internal fun resolveMacAquaTabGelStyle(
    layout: LayoutPack,
    primaryContainer: Color,
    primary: Color,
    specularHighlight: Color,
    onPrimaryContainer: Color,
    onPrimary: Color = ColorContrast.WHITE,
    scrim: Color = ColorContrast.BLACK,
    baseAlpha: Float = 1f,
): MacAquaTabGelStyle {
    val containerWithAlpha = if (baseAlpha < 1f) {
        primaryContainer.copy(alpha = baseAlpha) // guardrail-allow-container-alpha: near-opaque HUD overlay chrome
    } else {
        primaryContainer
    }
    val gel = resolveMacAquaGelStyle(
        containerColor = containerWithAlpha,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = onPrimaryContainer,
        alternateForeground = onPrimary,
        cornerRadius = layout.navIndicatorRadius.topStart,
    )
    val activeDotColor = ColorContrast.ensureMinContrast(
        fg = primary,
        bg = gel.base.copy(alpha = 1f),
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return MacAquaTabGelStyle(
        base = gel.base,
        highlight = gel.highlight,
        contentColor = requireNotNull(gel.contentColor),
        cornerRadius = gel.cornerRadius,
        activeDotColor = activeDotColor,
    )
}
