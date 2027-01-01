package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.RadialHudPerimeterStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.PipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.StargateRadialChevronColors
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import app.linkpoint.viewer.ui.components.drawStargateRadialPieChrome
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolveStargateRadialChevronColors

/**
 * Pre-resolved, zero-per-frame-allocation perimeter chrome tokens and strokes shared between
 * `WorldRadialPieMenu` and `GamepadActionWheelOverlay`.
 */
@Immutable
internal data class RadialWheelPerimeterChromeState(
    val perimeterStyle: RadialHudPerimeterStyle,
    val cyberpunkColors: CyberpunkRadialColors?,
    val pipBoyTokens: PipBoyRuntimeContrastTokens?,
    val stargateChevronColors: StargateRadialChevronColors?,
    val aeroGlossColors: FrutigerAeroGlossColors,
    val aquaPorcelainHighlight: Color,
    val isGlossSurface: Boolean,
    val isAquaPorcelain: Boolean,
    val isLight: Boolean,
    val glassEnabled: Boolean,
    val sliceStroke: Stroke,
    val perimeterHaloStroke: Stroke,
    val perimeterRimStroke: Stroke,
)

@Composable
internal fun rememberRadialWheelPerimeterChromeState(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    glassEnabled: Boolean,
    highContrast: Boolean,
    sliceStrokeWidthPx: Float,
): RadialWheelPerimeterChromeState {
    val effectivePerimeterStyle = if (
        look.radialHudChrome.perimeterStyle == RadialHudPerimeterStyle.STANDARD &&
        isPipBoyRadialPieLook(look)
    ) {
        RadialHudPerimeterStyle.PIP_BOY_SCOPE
    } else {
        look.radialHudChrome.perimeterStyle
    }
    val isCyberpunk = effectivePerimeterStyle == RadialHudPerimeterStyle.CYBERPUNK_OCTAGON
    val isPipBoy = effectivePerimeterStyle == RadialHudPerimeterStyle.PIP_BOY_SCOPE
    val isStargate = effectivePerimeterStyle == RadialHudPerimeterStyle.STARGATE_CHEVRONS
    val isGlossSurface = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val aeroGlossColors = remember(colorScheme, extra) {
        resolveFrutigerAeroGlossColors(colorScheme, extra)
    }
    val cyberpunkColors = remember(isCyberpunk, colorScheme, extra, look, highContrast) {
        if (isCyberpunk) resolveCyberpunkRadialColors(colorScheme, extra, look, highContrast) else null
    }
    val pipBoyTokens = remember(isPipBoy, colorScheme, extra, highContrast) {
        if (isPipBoy) {
            resolvePipBoyRuntimeContrastTokens(
                colorScheme = colorScheme,
                isLight = extra.isLight,
                trackOutline = extra.trackOutline,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val stargateChevronColors = remember(isStargate, colorScheme, extra, highContrast) {
        if (isStargate) {
            resolveStargateRadialChevronColors(
                primary = colorScheme.primary,
                secondary = colorScheme.secondary,
                tertiary = colorScheme.tertiary,
                reticleHalo = extra.reticleHalo,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val aquaPorcelainHighlight = if (extra.isLight) colorScheme.surfaceContainerLowest else extra.specularHighlight
    val sliceStroke = remember(sliceStrokeWidthPx) { Stroke(width = sliceStrokeWidthPx) }
    val perimeterHaloStroke = remember(sliceStrokeWidthPx) {
        Stroke(width = sliceStrokeWidthPx * 3.0f)
    }
    val perimeterRimStroke = remember(sliceStrokeWidthPx) {
        Stroke(width = sliceStrokeWidthPx * 1.25f)
    }
    return RadialWheelPerimeterChromeState(
        perimeterStyle = effectivePerimeterStyle,
        cyberpunkColors = cyberpunkColors,
        pipBoyTokens = pipBoyTokens,
        stargateChevronColors = stargateChevronColors,
        aeroGlossColors = aeroGlossColors,
        aquaPorcelainHighlight = aquaPorcelainHighlight,
        isGlossSurface = isGlossSurface,
        isAquaPorcelain = isAquaPorcelain,
        isLight = extra.isLight,
        glassEnabled = glassEnabled,
        sliceStroke = sliceStroke,
        perimeterHaloStroke = perimeterHaloStroke,
        perimeterRimStroke = perimeterRimStroke,
    )
}

/**
 * Draws the pack-specific outer perimeter chrome pass shared across `WorldRadialPieMenu` and
 * `GamepadActionWheelOverlay`, keyed exhaustively off [RadialHudPerimeterStyle].
 */
internal fun DrawScope.drawRadialWheelPerimeterChrome(
    state: RadialWheelPerimeterChromeState,
    center: Offset,
    innerRadiusPx: Float,
    outerRadiusPx: Float,
    sliceStrokeWidthPx: Float,
    activeSliceColor: Color,
    inactiveSliceColor: Color,
    inactiveSliceStroke: Color,
    activeSliceMidAngleDeg: Float?,
) {
    when (state.perimeterStyle) {
        RadialHudPerimeterStyle.CYBERPUNK_OCTAGON -> {
            val colors = state.cyberpunkColors ?: return
            drawCyberpunkRadialPiePerimeters(
                center = center,
                innerRadius = innerRadiusPx,
                outerRadius = outerRadiusPx,
                sliceStrokeWidthPx = sliceStrokeWidthPx,
                colors = colors,
            )
        }

        RadialHudPerimeterStyle.PIP_BOY_SCOPE -> {
            val tokens = state.pipBoyTokens ?: return
            drawCircle(
                color = tokens.scopeHalo,
                radius = outerRadiusPx,
                center = center,
                style = state.perimeterHaloStroke,
            )
            drawCircle(
                color = inactiveSliceStroke,
                radius = outerRadiusPx,
                center = center,
                style = state.perimeterRimStroke,
            )
            drawPipBoyPeripheralCompassReticle(
                center = center,
                radius = outerRadiusPx,
                primaryTickColor = tokens.scopeCardinalTick,
                secondaryTickColor = tokens.scopeMinorTick,
                haloColor = tokens.scopeHalo,
            )
        }

        RadialHudPerimeterStyle.STARGATE_CHEVRONS -> {
            val chevronColors = state.stargateChevronColors ?: return
            drawStargateRadialPieChrome(
                center = center,
                outerRadius = outerRadiusPx,
                chevronColors = chevronColors,
                perimeterHaloStroke = state.perimeterHaloStroke,
                perimeterRimStroke = state.perimeterRimStroke,
                activeSliceMidAngleDeg = activeSliceMidAngleDeg,
            )
        }

        RadialHudPerimeterStyle.MAC_AQUA_PORCELAIN -> {
            if (state.isAquaPorcelain && state.glassEnabled && outerRadiusPx > sliceStrokeWidthPx * 2f) {
                drawCircle(
                    color = state.aquaPorcelainHighlight.copy(alpha = if (state.isLight) 0.55f else 0.22f),
                    radius = outerRadiusPx - sliceStrokeWidthPx,
                    center = center,
                    style = state.sliceStroke,
                )
            }
        }

        RadialHudPerimeterStyle.FRUTIGER_AERO_RIM -> {
            if (state.isGlossSurface) {
                val activePeak = ColorContrast.aeroGlossUpperPeak(
                    ColorContrast.relativeLuminance(activeSliceColor),
                )
                val inactivePeak = ColorContrast.aeroGlossUpperPeak(
                    ColorContrast.relativeLuminance(inactiveSliceColor),
                )
                val sheenBase = if (activePeak < inactivePeak) activeSliceColor else inactiveSliceColor
                drawFrutigerAeroOrbGloss(
                    center = center,
                    radius = outerRadiusPx,
                    innerRadius = innerRadiusPx,
                    base = sheenBase,
                    accent = state.aeroGlossColors.accent,
                    highlight = state.aeroGlossColors.highlight,
                    glassEnabled = state.glassEnabled,
                    borderColor = inactiveSliceStroke,
                    borderWidthPx = sliceStrokeWidthPx,
                    drawBase = false,
                    drawRim = true,
                    drawOuterRim = true,
                )
            }
        }

        RadialHudPerimeterStyle.STANDARD -> Unit
    }
}
