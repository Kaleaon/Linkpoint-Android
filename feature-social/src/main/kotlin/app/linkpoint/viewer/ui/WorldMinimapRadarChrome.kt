package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadarChromeProfile
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.PipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens

private const val MINIMAP_PERIMETER_RADIUS_FRACTION = 0.46f
private const val MINIMAP_MAX_TICK_OUTWARD_PX = 5f
private const val MINIMAP_STARGATE_PRIMARY_TICK_STROKE_PX = 3.2f
private const val MINIMAP_TICK_HALO_PAD_DP = 2f
private const val MINIMAP_PERIMETER_EDGE_MARGIN_PX = 1f
private const val STARGATE_RETICLE_HALO_STROKE_PX = 3.0f
private const val STARGATE_RETICLE_CORE_STROKE_PX = 1.25f
private const val CYBERPUNK_CROSSHAIR_HALO_PAD_PX = 2f
private const val TOP_PIVOT_CROSSHAIR_ALPHA = 0.45f

/**
 * Computes the viewport-inscribed perimeter radius for [WorldMinimapOverlay] so tactical perimeter
 * accents (7 Stargate chevrons, 16 Pip-Boy compass ticks, Art Deco stepped ticks, Cyberpunk
 * chamfer ticks, and Orbital dual rings) remain inside the clipped tile bounds at both standard
 * and compact canvas sizes.
 */
fun minimapPerimeterRadiusPx(
    widthPx: Float,
    heightPx: Float,
    density: Float,
): Float {
    val minDim = minOf(widthPx, heightPx)
    if (minDim <= 0f) return 0f
    val clampedDensity = density.coerceAtLeast(0f)
    val maxHaloHalfCapPx = (MINIMAP_STARGATE_PRIMARY_TICK_STROKE_PX + MINIMAP_TICK_HALO_PAD_DP * clampedDensity) * 0.5f
    val maxOutwardOverhangPx = MINIMAP_MAX_TICK_OUTWARD_PX + maxHaloHalfCapPx + MINIMAP_PERIMETER_EDGE_MARGIN_PX
    val maxInscribed = (minDim * 0.5f - maxOutwardOverhangPx).coerceAtLeast(0f)
    return minOf(minDim * MINIMAP_PERIMETER_RADIUS_FRACTION, maxInscribed)
}

/**
 * Contrast-verified opaque halo and reticle stroke colors for [RadarCrosshairStyle.STARGATE_RETICLE]
 * on [WorldMinimapOverlay], guaranteeing legibility over bright or detailed map tiles.
 */
@Immutable
data class MinimapStargateReticleColors(
    val stroke: Color,
    val halo: Color,
)

/**
 * Resolves WCAG AA (`>= 3.0:1`, or `>= 4.5:1` when [highContrast] is enabled) reticle crosshair
 * stroke and opaque halo colors for [RadarCrosshairStyle.STARGATE_RETICLE] on the world minimap.
 */
fun resolveMinimapStargateReticleColors(
    reticleStroke: Color,
    reticleHalo: Color,
    highContrast: Boolean = false,
): MinimapStargateReticleColors {
    val opaqueHalo = reticleHalo.copy(alpha = 1f)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val contrastedStroke = ColorContrast.ensureMinContrast(
        fg = reticleStroke.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    return MinimapStargateReticleColors(
        stroke = contrastedStroke,
        halo = opaqueHalo,
    )
}

/**
 * Pre-resolved immutable radar chrome tokens cached inside `remember(...)` outside the
 * [WorldMinimapOverlay] `Canvas` draw lambda so live pose and camera updates allocate zero
 * objects per frame.
 */
@Immutable
data class MinimapRadarChromeTokens(
    val navChrome: NavChrome,
    val radarProfile: RadarChromeProfile,
    val subtlePrimaryTint: Color,
    val stargateTickColors: StargateRadarTickColors?,
    val stargateReticleColors: MinimapStargateReticleColors?,
    val cyberpunkRadarColors: CyberpunkRadarColors?,
    val cyberpunkCrosshairStrokeWidth: Dp,
    val artDecoRadarColors: ArtDecoRadarColors?,
    val pipBoyTokens: PipBoyRuntimeContrastTokens?,
    val orbitalDualRingColors: OrbitalDualRingColors?,
    val highContrast: Boolean = false,
    val dualToneCrosshairColors: ViewportDualToneStrokeColors? = null,
    val crosshairStrokeWidth: Dp = resolveTacticalStrokeTokens(highContrast).radarCrosshair,
)

/**
 * [ResolvedLook]-aware overload of [resolveMinimapRadarChromeTokens] deriving
 * `navChrome = look.navChrome`, `highContrast = look.highContrast`, and
 * `brutalist = look.usesWireframeChromePolicy`.
 */
fun resolveMinimapRadarChromeTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    reducedMotion: Boolean = false,
    highContrast: Boolean = look.highContrast,
    radarSurfaceColor: Color = if (LookResolver.radarChromeProfileFor(look.navChrome).perimeterStyle == RadarPerimeterStyle.PIP_BOY_SCOPE) {
        colorScheme.background
    } else {
        colorScheme.surfaceContainerLow
    },
): MinimapRadarChromeTokens = resolveMinimapRadarChromeTokens(
    navChrome = look.navChrome,
    colorScheme = colorScheme,
    extra = extra,
    reducedMotion = reducedMotion,
    highContrast = highContrast,
    brutalist = look.usesWireframeChromePolicy,
    radarSurfaceColor = radarSurfaceColor,
)

/**
 * Resolves [RadarChromeProfile] and all active palette/contrast tokens for [WorldMinimapOverlay]
 * via [LookResolver.radarChromeProfileFor] with zero hardcoded single-pack branches.
 */
fun resolveMinimapRadarChromeTokens(
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
    brutalist: Boolean = false,
    radarSurfaceColor: Color = if (LookResolver.radarChromeProfileFor(navChrome).perimeterStyle == RadarPerimeterStyle.PIP_BOY_SCOPE) {
        colorScheme.background
    } else {
        colorScheme.surfaceContainerLow
    },
): MinimapRadarChromeTokens {
    val radarProfile = LookResolver.radarChromeProfileFor(navChrome)
    val stargateTickColors = if (radarProfile.perimeterStyle == RadarPerimeterStyle.STARGATE_CHEVRONS) {
        resolveStargateRadarTickColors(
            primary = colorScheme.primary,
            secondary = colorScheme.secondary,
            reticleHalo = extra.reticleHalo,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val stargateReticleColors = if (radarProfile.crosshairStyle == RadarCrosshairStyle.STARGATE_RETICLE) {
        resolveMinimapStargateReticleColors(
            reticleStroke = extra.trackOutline,
            reticleHalo = extra.reticleHalo,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val cyberpunkRadarColors = if (
        radarProfile.perimeterStyle == RadarPerimeterStyle.CYBERPUNK_CHAMFER ||
        radarProfile.crosshairStyle == RadarCrosshairStyle.CYBERPUNK
    ) {
        resolveCyberpunkRadarColors(
            primary = colorScheme.primary,
            secondary = colorScheme.secondary,
            tertiary = colorScheme.tertiary,
            okColor = extra.ok,
            radarSurfaceColor = radarSurfaceColor,
            highContrast = highContrast,
            reticleHalo = extra.reticleHalo,
        )
    } else {
        null
    }
    val artDecoRadarColors = if (
        radarProfile.perimeterStyle == RadarPerimeterStyle.ART_DECO_PERIMETER ||
        radarProfile.crosshairStyle == RadarCrosshairStyle.ART_DECO
    ) {
        resolveArtDecoRadarColors(
            metallic = extra.metallic,
            primary = colorScheme.primary,
            secondary = colorScheme.secondary,
            tertiary = colorScheme.tertiary,
            okColor = extra.ok,
            radarSurfaceColor = radarSurfaceColor,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val pipBoyTokens = if (
        radarProfile.perimeterStyle == RadarPerimeterStyle.PIP_BOY_SCOPE ||
        radarProfile.crosshairStyle == RadarCrosshairStyle.PIP_BOY_DELEGATED
    ) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            isLight = extra.isLight,
            trackOutline = extra.trackOutline,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val orbitalDualRingColors = if (radarProfile.perimeterStyle == RadarPerimeterStyle.ORBITAL_DUAL_RING) {
        resolveOrbitalDualRingColors(
            primary = colorScheme.primary,
            secondary = colorScheme.secondary,
            reticleHalo = extra.reticleHalo,
            radarSurfaceColor = radarSurfaceColor,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val dualToneCrosshairColors = when (radarProfile.crosshairStyle) {
        RadarCrosshairStyle.TOP_PIVOT_PRIMARY -> resolveViewportDualToneStrokeColors(
            strokeColor = colorScheme.primary,
            preferredHalo = extra.reticleHalo,
            alternateHalo = colorScheme.onSurface,
            highContrast = highContrast,
            preferredStrokeAlpha = TOP_PIVOT_CROSSHAIR_ALPHA,
        )

        RadarCrosshairStyle.ART_DECO -> resolveViewportDualToneStrokeColors(
            strokeColor = requireNotNull(artDecoRadarColors).crosshair,
            preferredHalo = extra.reticleHalo,
            alternateHalo = colorScheme.onSurface,
            highContrast = highContrast,
        )

        RadarCrosshairStyle.STANDARD_OUTLINE -> resolveViewportDualToneStrokeColors(
            strokeColor = extra.trackOutline,
            preferredHalo = extra.reticleHalo,
            alternateHalo = colorScheme.onSurface,
            highContrast = highContrast,
        )

        RadarCrosshairStyle.STARGATE_RETICLE,
        RadarCrosshairStyle.CYBERPUNK,
        RadarCrosshairStyle.PIP_BOY_DELEGATED,
        -> null
    }
    val radarCrosshairStrokeWidth = resolveTacticalStrokeTokens(highContrast).radarCrosshair
    return MinimapRadarChromeTokens(
        navChrome = navChrome,
        radarProfile = radarProfile,
        subtlePrimaryTint = colorScheme.subtleContainerTint(
            tone = ContainerTone.PRIMARY,
            alpha = 0.10f,
            highContrast = highContrast,
            brutalist = brutalist,
        ),
        stargateTickColors = stargateTickColors,
        stargateReticleColors = stargateReticleColors,
        cyberpunkRadarColors = cyberpunkRadarColors,
        cyberpunkCrosshairStrokeWidth = radarCrosshairStrokeWidth,
        artDecoRadarColors = artDecoRadarColors,
        pipBoyTokens = pipBoyTokens,
        orbitalDualRingColors = orbitalDualRingColors,
        highContrast = highContrast,
        dualToneCrosshairColors = dualToneCrosshairColors,
        crosshairStrokeWidth = radarCrosshairStrokeWidth,
    )
}

/**
 * Draws [WorldMinimapOverlay] viewport crosshairs and tactical perimeter accents according to
 * [MinimapRadarChromeTokens.radarProfile] with zero per-frame object allocations.
 */
fun DrawScope.drawMinimapRadarChrome(
    tokens: MinimapRadarChromeTokens,
    primary: Color,
    secondary: Color,
    trackOutline: Color,
    reticleHalo: Color,
    specularHighlight: Color,
    radarSurfaceColor: Color,
) {
    val w = size.width
    val h = size.height
    val centerX = w * 0.5f
    val centerY = h * 0.5f

    when (tokens.radarProfile.crosshairStyle) {
        RadarCrosshairStyle.STARGATE_RETICLE -> {
            val reticle = requireNotNull(tokens.stargateReticleColors)
            drawLine(
                color = reticle.halo,
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = STARGATE_RETICLE_HALO_STROKE_PX,
            )
            drawLine(
                color = reticle.halo,
                start = Offset(centerX, 0f),
                end = Offset(centerX, h),
                strokeWidth = STARGATE_RETICLE_HALO_STROKE_PX,
            )
            drawLine(
                color = reticle.stroke,
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = STARGATE_RETICLE_CORE_STROKE_PX,
            )
            drawLine(
                color = reticle.stroke,
                start = Offset(centerX, 0f),
                end = Offset(centerX, h),
                strokeWidth = STARGATE_RETICLE_CORE_STROKE_PX,
            )
        }

        RadarCrosshairStyle.CYBERPUNK -> {
            val colors = requireNotNull(tokens.cyberpunkRadarColors)
            val strokeWidthPx = tokens.cyberpunkCrosshairStrokeWidth.toPx()
            val halo = colors.halo
            if (halo != null) {
                drawCyberpunkDualHaloLine(
                    start = Offset(0f, centerY),
                    end = Offset(w, centerY),
                    strokeColor = colors.crosshair,
                    haloColor = halo,
                    strokeWidthPx = strokeWidthPx,
                    haloPadPx = CYBERPUNK_CROSSHAIR_HALO_PAD_PX,
                )
                drawCyberpunkDualHaloLine(
                    start = Offset(centerX, 0f),
                    end = Offset(centerX, h),
                    strokeColor = colors.crosshair,
                    haloColor = halo,
                    strokeWidthPx = strokeWidthPx,
                    haloPadPx = CYBERPUNK_CROSSHAIR_HALO_PAD_PX,
                )
            } else {
                drawLine(colors.crosshair, Offset(0f, centerY), Offset(w, centerY), strokeWidth = strokeWidthPx)
                drawLine(colors.crosshair, Offset(centerX, 0f), Offset(centerX, h), strokeWidth = strokeWidthPx)
            }
        }

        RadarCrosshairStyle.TOP_PIVOT_PRIMARY -> {
            val colors = tokens.dualToneCrosshairColors ?: resolveViewportDualToneStrokeColors(
                strokeColor = primary,
                preferredHalo = reticleHalo,
                highContrast = tokens.highContrast,
                preferredStrokeAlpha = TOP_PIVOT_CROSSHAIR_ALPHA,
            )
            drawDualToneMinimapCrosshair(
                colors = colors,
                width = w,
                height = h,
                centerX = centerX,
                centerY = centerY,
                coreStrokeWidthPx = tokens.crosshairStrokeWidth.toPx(),
            )
        }

        RadarCrosshairStyle.ART_DECO -> {
            val colors = tokens.dualToneCrosshairColors ?: resolveViewportDualToneStrokeColors(
                strokeColor = requireNotNull(tokens.artDecoRadarColors).crosshair,
                preferredHalo = reticleHalo,
                highContrast = tokens.highContrast,
            )
            drawDualToneMinimapCrosshair(
                colors = colors,
                width = w,
                height = h,
                centerX = centerX,
                centerY = centerY,
                coreStrokeWidthPx = tokens.crosshairStrokeWidth.toPx(),
            )
        }

        RadarCrosshairStyle.PIP_BOY_DELEGATED -> Unit

        RadarCrosshairStyle.STANDARD_OUTLINE -> {
            val colors = tokens.dualToneCrosshairColors ?: resolveViewportDualToneStrokeColors(
                strokeColor = trackOutline,
                preferredHalo = reticleHalo,
                highContrast = tokens.highContrast,
            )
            drawDualToneMinimapCrosshair(
                colors = colors,
                width = w,
                height = h,
                centerX = centerX,
                centerY = centerY,
                coreStrokeWidthPx = tokens.crosshairStrokeWidth.toPx(),
            )
        }
    }

    val perimeterRadius = minimapPerimeterRadiusPx(w, h, density)
    if (perimeterRadius > 0f) {
        drawRadarTacticalPerimeter(
            navChrome = tokens.navChrome,
            scopeCenter = Offset(centerX, centerY),
            shoutRadius = perimeterRadius,
            primary = primary,
            secondary = secondary,
            subtlePrimaryTint = tokens.subtlePrimaryTint,
            reticleStroke = trackOutline,
            reticleHalo = reticleHalo,
            specularHighlight = specularHighlight,
            radarSurfaceColor = radarSurfaceColor,
            cyberpunkRadarColors = tokens.cyberpunkRadarColors,
            pipBoyTokens = tokens.pipBoyTokens,
            artDecoRadarColors = tokens.artDecoRadarColors,
            stargateTickColors = tokens.stargateTickColors,
            orbitalDualRingColors = tokens.orbitalDualRingColors,
            highContrast = tokens.highContrast,
        )
    }
}

private fun DrawScope.drawDualToneMinimapCrosshair(
    colors: ViewportDualToneStrokeColors,
    width: Float,
    height: Float,
    centerX: Float,
    centerY: Float,
    coreStrokeWidthPx: Float,
) {
    val haloStrokeWidthPx = coreStrokeWidthPx + CYBERPUNK_CROSSHAIR_HALO_PAD_PX
    drawLine(
        color = colors.halo,
        start = Offset(0f, centerY),
        end = Offset(width, centerY),
        strokeWidth = haloStrokeWidthPx,
    )
    drawLine(
        color = colors.halo,
        start = Offset(centerX, 0f),
        end = Offset(centerX, height),
        strokeWidth = haloStrokeWidthPx,
    )
    drawLine(
        color = colors.stroke,
        start = Offset(0f, centerY),
        end = Offset(width, centerY),
        strokeWidth = coreStrokeWidthPx,
    )
    drawLine(
        color = colors.stroke,
        start = Offset(centerX, 0f),
        end = Offset(centerX, height),
        strokeWidth = coreStrokeWidthPx,
    )
}
