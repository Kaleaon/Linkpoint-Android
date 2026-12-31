package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome

/**
 * Resolves the border stroke for radial pie menu buttons (`ThemedClickableSurface`).
 * Returns `null` under retro bevel packs (`WIN95_CLASSIC`, `WINAMP_CLASSIC`) so
 * `LookResolver` sharp-bevel border suppression and 3D bevel rendering stay active,
 * and under [CardStyle.TONAL] packs so tonal elevation separates surfaces without strokes.
 */
fun resolveRadialPieButtonBorder(
    look: ResolvedLook,
    fallbackColor: Color,
): BorderStroke? = if (look.usesRetroBevelChrome() || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
    null
} else {
    look.borderStroke(color = fallbackColor, width = 1.dp)
}

/**
 * Resolved slice fills, borders, and calibrated text colors for [WorldRadialPieMenuContent].
 */
data class RadialPieSliceColors(
    val activeFill: Color,
    val activeStroke: Color,
    val activeText: Color,
    val inactiveFill: Color,
    val inactiveStroke: Color,
    val inactiveText: Color,
    val disabledFill: Color,
    val disabledStroke: Color,
    val disabledText: Color,
    val activeHighlight: Color = Color.Unspecified,
)

fun resolvePipBoyRadialPieSliceColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    textFloor: Double,
    chromeFloor: Double,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean = look.highContrast,
): RadialPieSliceColors {
    val pipBoyTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = colorScheme,
        isLight = extra.isLight,
        trackOutline = extra.trackOutline,
        highContrast = highContrast,
    )
    val inactiveFill = colorScheme.hudOverlaySurface(look)
    val activeFill = colorScheme.primaryContainer
    val sliceBackdrops = listOf(
        inactiveFill.copy(alpha = 1f),
        ColorContrast.compositeOver(inactiveFill, ColorContrast.BLACK),
        ColorContrast.compositeOver(inactiveFill, ColorContrast.WHITE),
        activeFill.copy(alpha = 1f),
        ColorContrast.compositeOver(activeFill, ColorContrast.BLACK),
        ColorContrast.compositeOver(activeFill, ColorContrast.WHITE),
    )
    val inactiveBackdrops = sliceBackdrops.subList(0, 3)
    val activeBackdrops = sliceBackdrops.subList(3, 6)
    val activeStroke = ColorContrast.ensureMinContrastAgainstAll(
        fg = pipBoyTokens.outgoingLiveRowBorder,
        backgrounds = sliceBackdrops,
        minRatio = chromeFloor,
    ).let { candidate ->
        if (activeBackdrops.all { bg -> ColorContrast.contrastRatio(candidate, bg) >= chromeFloor }) {
            candidate
        } else {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = pipBoyTokens.outgoingLiveRowBorder,
                backgrounds = activeBackdrops,
                minRatio = chromeFloor,
            )
        }
    }
    val inactiveStroke = ColorContrast.ensureMinContrastAgainstAll(
        fg = pipBoyTokens.inactiveBorder,
        backgrounds = sliceBackdrops,
        minRatio = chromeFloor,
    ).let { candidate ->
        if (inactiveBackdrops.all { bg -> ColorContrast.contrastRatio(candidate, bg) >= chromeFloor }) {
            candidate
        } else {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = pipBoyTokens.inactiveBorder,
                backgrounds = inactiveBackdrops,
                minRatio = chromeFloor,
            )
        }
    }
    return RadialPieSliceColors(
        activeFill = activeFill,
        activeStroke = activeStroke,
        activeText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onPrimaryContainer,
            backgrounds = sliceBackdrops.subList(3, 6),
            minRatio = textFloor,
        ),
        inactiveFill = inactiveFill,
        inactiveStroke = inactiveStroke,
        inactiveText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = sliceBackdrops.subList(0, 3),
            minRatio = textFloor,
        ),
        disabledFill = stateTokens.hudDisabledContainerColor,
        disabledStroke = stateTokens.hudDisabledBorderColor,
        disabledText = stateTokens.hudDisabledContentColor,
    )
}

fun resolveCyberpunkRadialPieSliceColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    highContrast: Boolean,
    stateTokens: ThemedControlStateTokens,
): RadialPieSliceColors {
    val cyberpunk = resolveCyberpunkRadialColors(
        colorScheme = colorScheme,
        extra = extra,
        look = look,
        highContrast = highContrast,
    )
    return RadialPieSliceColors(
        activeFill = cyberpunk.activeFill,
        activeStroke = cyberpunk.activeStroke,
        activeText = cyberpunk.activeText,
        inactiveFill = cyberpunk.inactiveFill,
        inactiveStroke = cyberpunk.inactiveStroke,
        inactiveText = cyberpunk.inactiveText,
        disabledFill = stateTokens.hudDisabledContainerColor,
        disabledStroke = stateTokens.hudDisabledBorderColor,
        disabledText = stateTokens.hudDisabledContentColor,
    )
}
