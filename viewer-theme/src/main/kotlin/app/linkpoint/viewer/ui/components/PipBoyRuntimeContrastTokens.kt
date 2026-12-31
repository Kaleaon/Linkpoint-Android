package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.subtleContainerTint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Number of radial compass ticks drawn around Pip-Boy radar scopes (every 22.5 degrees). */
const val PIP_BOY_COMPASS_TICK_COUNT: Int = 16

/** Alpha applied to Pip-Boy cardinal crosshair axes. */
const val PIP_BOY_CROSSHAIR_ALPHA: Float = 0.55f

/** Boosted phosphor alpha for Pip-Boy shout range rings. */
const val PIP_BOY_SHOUT_RING_ALPHA: Float = 0.58f

/** Preferred phosphor alpha for Pip-Boy chat range rings. */
const val PIP_BOY_CHAT_RING_ALPHA: Float = 0.55f

/** Boosted phosphor alpha for Pip-Boy whisper range rings. */
const val PIP_BOY_WHISPER_RING_ALPHA: Float = 0.85f

/** Dark phosphor scrim alpha applied over minimap terrain tiles in Pip-Boy mode. */
const val PIP_BOY_TERRAIN_SCRIM_ALPHA: Float = 0.72f

/** Light blueprint scrim alpha applied over map/minimap terrain tiles in light Pip-Boy palettes. */
const val PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA: Float = 0.28f

/** Number of radial perimeter ticks drawn on the Pip-Boy virtual joystick CRT reticle. */
const val PIP_BOY_JOYSTICK_TICK_COUNT: Int = 8

/** Minimum luminance separation ratio for outgoing Pip-Boy terminal log row fills against background. */
const val PIP_BOY_OUTGOING_FILL_MIN_SEPARATION: Double = 1.20

/** Preferred luminance separation ratio for live outgoing Pip-Boy terminal log row fills against background. */
const val PIP_BOY_OUTGOING_LIVE_FILL_MIN_SEPARATION: Double = 1.28

/** Shared Android accessibility minimum touch-target size enforced across Pip-Boy interactive controls and rows. */
val PIP_BOY_MIN_TOUCH_TARGET: Dp = 48.dp

/**
 * Luminance-aware, WCAG 2.1 AA contrast-verified runtime chrome tokens shared across Pip-Boy
 * terminal chat rows, composer frames, shell link gauges, map terrain scrims, radar scopes,
 * inactive control borders, section dividers, idle telemetry bars, and attached item badges.
 */
@Immutable
data class PipBoyRuntimeContrastTokens(
    val incomingRowBorder: Color,
    val outgoingHistoricalRowBorder: Color,
    val outgoingLiveRowBorder: Color,
    val composerBorder: Color,
    val incomingLiveRowFill: Color,
    val incomingHistoricalRowFill: Color,
    val outgoingHistoricalRowFill: Color,
    val outgoingLiveRowFill: Color,
    val timestampLiveColor: Color,
    val timestampHistoricalColor: Color,
    val linkGaugeEmptyBar: Color,
    val mapTerrainScrim: Color,
    val scopeCardinalTick: Color,
    val scopeMinorTick: Color,
    val scopeCrosshair: Color,
    val scopeHalo: Color,
    val inactiveBorder: Color,
    val sectionDivider: Color,
    val telemetryIdleBar: Color,
    val badgeBorder: Color,
    val invertedBadgeFill: Color,
    val invertedBadgeContent: Color,
    val invertedBadgeBorder: Color,
)

private fun resolvePipBoyRowFill(
    bg: Color,
    preferredTint: Color,
    onSurface: Color,
    targetSeparation: Double,
    textFloor: Double,
): Color {
    val opaquePreferred = preferredTint.copy(alpha = 1f)
    if (
        ColorContrast.contrastRatio(opaquePreferred, bg) >= targetSeparation &&
        ColorContrast.contrastRatio(onSurface, opaquePreferred) >= textFloor
    ) {
        return opaquePreferred
    }
    val clamped = ColorContrast.ensureMinContrast(
        fg = opaquePreferred,
        bg = bg,
        minRatio = targetSeparation,
    )
    if (ColorContrast.contrastRatio(onSurface, clamped) >= textFloor) {
        return clamped
    }
    val towardBg = ColorContrast.ensureMinContrast(
        fg = bg,
        bg = bg,
        minRatio = targetSeparation,
    )
    if (ColorContrast.contrastRatio(onSurface, towardBg) >= textFloor) {
        return towardBg
    }
    return ColorContrast.ensureMinContrast(
        fg = bg,
        bg = onSurface,
        minRatio = textFloor,
    )
}

/**
 * Resolves luminance-aware, contrast-verified [PipBoyRuntimeContrastTokens] for [colorScheme].
 *
 * Guarantees `>= 3.0:1` (`>= 4.5:1` when [highContrast] is `true`) non-text contrast for chat
 * row borders, composer frames, empty link gauge bars, and radar scope strokes, `>= 4.5:1`
 * (`>= 7.0:1` in High Contrast) text contrast for timestamps and row fills, plus `>= 1.20:1`
 * fill separation for outgoing terminal rows while preserving the dark phosphor identity of
 * dark Pip-Boy palettes.
 */
fun resolvePipBoyRuntimeContrastTokens(
    colorScheme: ColorScheme,
    isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.background) > 0.35,
    trackOutline: Color = colorScheme.outlineVariant,
    highContrast: Boolean,
): PipBoyRuntimeContrastTokens {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    val bg = colorScheme.background.copy(alpha = 1f)
    val surface = colorScheme.surface.copy(alpha = 1f)
    val primary = colorScheme.primary.copy(alpha = 1f)
    val primaryContainer = colorScheme.primaryContainer.copy(alpha = 1f)
    val surfaceLow = colorScheme.surfaceContainerLow.copy(alpha = 1f)
    val outlineVariant = colorScheme.outlineVariant.copy(alpha = 1f)
    val onSurface = colorScheme.onSurface.copy(alpha = 1f)
    val chromeSurfaces = listOf(bg, surface, surfaceLow)

    val incomingBorderSeed = ColorContrast.blend(bg, primary, if (isLight) 0.68f else 0.42f)
    val incomingRowBorder = ColorContrast.ensureMinContrast(
        fg = incomingBorderSeed,
        bg = bg,
        minRatio = chromeFloor,
    )
    val outgoingHistoricalBorderSeed = ColorContrast.blend(bg, primary, if (isLight) 0.82f else 0.52f)
    val outgoingHistoricalRowBorder = ColorContrast.ensureMinContrast(
        fg = outgoingHistoricalBorderSeed,
        bg = bg,
        minRatio = chromeFloor,
    )
    val outgoingLiveBorderSeed = ColorContrast.blend(bg, primary, if (isLight) 0.94f else 0.65f)
    val outgoingLiveRowBorder = ColorContrast.ensureMinContrast(
        fg = outgoingLiveBorderSeed,
        bg = bg,
        minRatio = chromeFloor,
    )

    val incomingHistoricalRowFill = ColorContrast.compositeOver(
        foreground = surfaceLow.copy(alpha = if (isLight) 0.72f else 0.55f),
        background = bg,
    )
    val outgoingHistoricalRowFill = resolvePipBoyRowFill(
        bg = bg,
        preferredTint = ColorContrast.blend(bg, primaryContainer, if (isLight) 0.85f else 0.35f),
        onSurface = onSurface,
        targetSeparation = PIP_BOY_OUTGOING_FILL_MIN_SEPARATION,
        textFloor = textFloor,
    )
    val outgoingLiveRowFill = resolvePipBoyRowFill(
        bg = bg,
        preferredTint = ColorContrast.blend(bg, primaryContainer, if (isLight) 1.0f else 0.50f),
        onSurface = onSurface,
        targetSeparation = PIP_BOY_OUTGOING_LIVE_FILL_MIN_SEPARATION,
        textFloor = textFloor,
    )

    val timestampSurfaces = listOf(bg, incomingHistoricalRowFill, outgoingHistoricalRowFill, outgoingLiveRowFill)
    val timestampLiveColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = primary,
        backgrounds = timestampSurfaces,
        minRatio = textFloor,
    )
    val timestampHistoricalColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(bg, primary, if (isLight) 0.85f else 0.72f),
        backgrounds = timestampSurfaces,
        minRatio = textFloor,
    )

    val gaugeTint = colorScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast)
    val gaugeBackdrops = listOf(
        ColorContrast.compositeOver(gaugeTint, bg),
        ColorContrast.compositeOver(gaugeTint, surface),
        ColorContrast.compositeOver(gaugeTint, surfaceLow),
    )
    val gaugeEmptySeed = if (isLight) {
        ColorContrast.blend(gaugeBackdrops.first(), outlineVariant, 0.85f)
    } else {
        ColorContrast.blend(gaugeBackdrops.first(), primary, 0.35f)
    }
    val linkGaugeEmptyBar = ColorContrast.ensureMinContrastAgainstAll(
        fg = gaugeEmptySeed,
        backgrounds = gaugeBackdrops,
        minRatio = chromeFloor,
    )

    val mapTerrainScrim = pipBoyMapTerrainScrimColor(
        isPipBoy = true,
        background = bg,
        isLight = isLight,
    )

    val scopeHalo = bg
    val scopeCardinalTick = ColorContrast.ensureMinContrast(
        fg = primary,
        bg = scopeHalo,
        minRatio = chromeFloor,
    )
    val scopeMinorTick = ColorContrast.ensureMinContrast(
        fg = ColorContrast.compositeOver(trackOutline, scopeHalo),
        bg = scopeHalo,
        minRatio = chromeFloor,
    )
    val scopeCrosshair = ColorContrast.ensureMinContrast(
        fg = ColorContrast.compositeOver(trackOutline.copy(alpha = PIP_BOY_CROSSHAIR_ALPHA), scopeHalo),
        bg = scopeHalo,
        minRatio = chromeFloor,
    )

    val inactiveBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(
            a = if (isLight) surface else bg,
            b = primary,
            fraction = if (isLight) 0.72f else 0.55f,
        ),
        backgrounds = chromeSurfaces,
        minRatio = chromeFloor,
    )
    val sectionDivider = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(
            a = if (isLight) surface else bg,
            b = primary,
            fraction = if (isLight) 0.68f else 0.48f,
        ),
        backgrounds = chromeSurfaces,
        minRatio = chromeFloor,
    )
    val telemetryIdleBar = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(
            a = if (isLight) surfaceLow else bg,
            b = primary,
            fraction = if (isLight) 0.68f else 0.45f,
        ),
        backgrounds = chromeSurfaces,
        minRatio = chromeFloor,
    )
    val badgeBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(
            a = if (isLight) surface else bg,
            b = primary,
            fraction = if (isLight) 0.72f else 0.60f,
        ),
        backgrounds = chromeSurfaces,
        minRatio = chromeFloor,
    )
    val invertedBadgeFill = primaryContainer
    val invertedBadgeContent = ColorContrast.bestOnColor(
        container = invertedBadgeFill,
        preferred = colorScheme.onPrimaryContainer.copy(alpha = 1f),
        alternate = onSurface,
        minRatio = textFloor,
    )
    val invertedBadgeBorder = ColorContrast.ensureMinContrast(
        fg = colorScheme.onPrimary.copy(alpha = 1f),
        bg = primary,
        minRatio = chromeFloor,
    )

    return PipBoyRuntimeContrastTokens(
        incomingRowBorder = incomingRowBorder,
        outgoingHistoricalRowBorder = outgoingHistoricalRowBorder,
        outgoingLiveRowBorder = outgoingLiveRowBorder,
        composerBorder = outgoingLiveRowBorder,
        incomingLiveRowFill = bg,
        incomingHistoricalRowFill = incomingHistoricalRowFill,
        outgoingHistoricalRowFill = outgoingHistoricalRowFill,
        outgoingLiveRowFill = outgoingLiveRowFill,
        timestampLiveColor = timestampLiveColor,
        timestampHistoricalColor = timestampHistoricalColor,
        linkGaugeEmptyBar = linkGaugeEmptyBar,
        mapTerrainScrim = mapTerrainScrim,
        scopeCardinalTick = scopeCardinalTick,
        scopeMinorTick = scopeMinorTick,
        scopeCrosshair = scopeCrosshair,
        scopeHalo = scopeHalo,
        inactiveBorder = inactiveBorder,
        sectionDivider = sectionDivider,
        telemetryIdleBar = telemetryIdleBar,
        badgeBorder = badgeBorder,
        invertedBadgeFill = invertedBadgeFill,
        invertedBadgeContent = invertedBadgeContent,
        invertedBadgeBorder = invertedBadgeBorder,
    )
}

/**
 * Draws the shared Vault-Tec Pip-Boy phosphor radar scope overlay: cardinal crosshair axes
 * centered on [scopeCenter] and [PIP_BOY_COMPASS_TICK_COUNT] radial compass ticks aligned to
 * [outerRadius]. When [haloColor] has non-zero alpha, draws a thin contrasting halo behind
 * strokes so minor ticks and crosshair axes remain legible over dark, mid-tone, and light terrain.
 * Allocates no objects per frame.
 */
fun DrawScope.drawPipBoyRadarScope(
    scopeCenter: Offset,
    outerRadius: Float,
    primary: Color,
    reticleStroke: Color,
    crosshairColor: Color = reticleStroke.copy(alpha = PIP_BOY_CROSSHAIR_ALPHA),
    haloColor: Color = Color.Transparent,
) {
    val drawHalo = haloColor.alpha > 0f
    if (drawHalo) {
        drawLine(
            color = haloColor,
            start = Offset(scopeCenter.x, 0f),
            end = Offset(scopeCenter.x, size.height),
            strokeWidth = 2.6f,
        )
        drawLine(
            color = haloColor,
            start = Offset(0f, scopeCenter.y),
            end = Offset(size.width, scopeCenter.y),
            strokeWidth = 2.6f,
        )
    }
    drawLine(
        color = crosshairColor,
        start = Offset(scopeCenter.x, 0f),
        end = Offset(scopeCenter.x, size.height),
        strokeWidth = 1f,
    )
    drawLine(
        color = crosshairColor,
        start = Offset(0f, scopeCenter.y),
        end = Offset(size.width, scopeCenter.y),
        strokeWidth = 1f,
    )

    if (outerRadius <= 0f) return
    val stepDeg = 360.0 / PIP_BOY_COMPASS_TICK_COUNT
    for (i in 0 until PIP_BOY_COMPASS_TICK_COUNT) {
        val angleRad = (i * stepDeg) * PI / 180.0
        val isCardinal = i % 4 == 0
        val tickLen = if (isCardinal) 9f else 4.5f
        val innerR = (outerRadius - tickLen).coerceAtLeast(0f)
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR)
        val end = Offset(scopeCenter.x + cosA * outerRadius, scopeCenter.y + sinA * outerRadius)
        val strokeWidth = if (isCardinal) 2f else 1.2f
        if (drawHalo) {
            drawLine(
                color = haloColor,
                start = start,
                end = end,
                strokeWidth = strokeWidth + 1.8f,
            )
        }
        drawLine(
            color = if (isCardinal) primary else reticleStroke,
            start = start,
            end = end,
            strokeWidth = strokeWidth,
        )
    }
}

/**
 * Draws the shared halo-backed Vault-Tec Pip-Boy peripheral compass reticle with
 * [PIP_BOY_COMPASS_TICK_COUNT] (16) radial phosphor ticks around [center] at [radius],
 * starting from 12 o'clock (`-90°`) with emphasized cardinal ticks every 90°.
 * Allocates no objects per frame inside `Canvas`.
 */
fun DrawScope.drawPipBoyPeripheralCompassReticle(
    center: Offset,
    radius: Float,
    primaryTickColor: Color,
    secondaryTickColor: Color,
    haloColor: Color,
    tickHaloPadPx: Float = 2.dp.toPx(),
) {
    if (radius <= 0f) return
    val cardinalInnerOffset = 6.dp.toPx()
    val cardinalOuterOffset = 3.5.dp.toPx()
    val minorInnerOffset = 3.5.dp.toPx()
    val minorOuterOffset = 2.dp.toPx()
    val cardinalStrokePx = 2.dp.toPx()
    val minorStrokePx = 1.25.dp.toPx()
    val stepDeg = 360.0 / PIP_BOY_COMPASS_TICK_COUNT

    for (i in 0 until PIP_BOY_COMPASS_TICK_COUNT) {
        val angleRad = (-90.0 + i * stepDeg) * PI / 180.0
        val isCardinal = i % 4 == 0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val innerOffset = if (isCardinal) cardinalInnerOffset else minorInnerOffset
        val outerOffset = if (isCardinal) cardinalOuterOffset else minorOuterOffset
        val tickInner = (radius - innerOffset).coerceAtLeast(4f)
        val tickOuter = radius + outerOffset
        val start = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
        val end = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
        val strokePx = if (isCardinal) cardinalStrokePx else minorStrokePx
        drawLine(
            color = haloColor,
            start = start,
            end = end,
            strokeWidth = strokePx + tickHaloPadPx,
            cap = StrokeCap.Butt,
        )
        drawLine(
            color = if (isCardinal) primaryTickColor else secondaryTickColor,
            start = start,
            end = end,
            strokeWidth = strokePx,
            cap = StrokeCap.Butt,
        )
    }
}

/**
 * Draws an allocation-free Vault-Tec Pip-Boy phosphor viewport reticle around [center] with four
 * corner brackets at [radius], four cardinal ticks between [tickInnerPx] and [tickOuterPx], and an
 * optional square center pip when [centerPipRadiusPx] is positive. When [haloColor] has non-zero
 * alpha, renders a contrasting halo pass behind every stroke and pip first so the reticle stays
 * legible over dark, mid-tone, and bright 3D scenes.
 */
fun DrawScope.drawPipBoyViewportReticle(
    center: Offset,
    radius: Float,
    strokeColor: Color,
    haloColor: Color,
    strokeWidthPx: Float,
    haloPadPx: Float,
    bracketLegLengthPx: Float = (radius * 0.42f).coerceAtLeast(3.dp.toPx()),
    tickInnerPx: Float = radius + 2.dp.toPx(),
    tickOuterPx: Float = radius + 5.dp.toPx(),
    centerPipRadiusPx: Float = 0f,
    pipHaloPadPx: Float = 1.25.dp.toPx(),
    cap: StrokeCap = StrokeCap.Square,
) {
    if (radius <= 0f) return
    val cx = center.x
    val cy = center.y
    val left = cx - radius
    val right = cx + radius
    val top = cy - radius
    val bottom = cy + radius
    val leg = bracketLegLengthPx.coerceIn(1f, radius * 0.85f)
    val drawTicks = tickOuterPx > tickInnerPx
    val drawPip = centerPipRadiusPx > 0f
    val drawHalo = haloColor.alpha > 0f
    val haloStrokeWidthPx = strokeWidthPx + haloPadPx

    if (drawHalo) {
        // Four corner brackets (halo pass)
        drawLine(haloColor, Offset(left, top + leg), Offset(left, top), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(left, top), Offset(left + leg, top), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(right - leg, top), Offset(right, top), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(right, top), Offset(right, top + leg), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(right, bottom - leg), Offset(right, bottom), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(right, bottom), Offset(right - leg, bottom), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(left + leg, bottom), Offset(left, bottom), strokeWidth = haloStrokeWidthPx, cap = cap)
        drawLine(haloColor, Offset(left, bottom), Offset(left, bottom - leg), strokeWidth = haloStrokeWidthPx, cap = cap)

        if (drawTicks) {
            drawLine(haloColor, Offset(cx - tickOuterPx, cy), Offset(cx - tickInnerPx, cy), strokeWidth = haloStrokeWidthPx, cap = cap)
            drawLine(haloColor, Offset(cx + tickInnerPx, cy), Offset(cx + tickOuterPx, cy), strokeWidth = haloStrokeWidthPx, cap = cap)
            drawLine(haloColor, Offset(cx, cy - tickOuterPx), Offset(cx, cy - tickInnerPx), strokeWidth = haloStrokeWidthPx, cap = cap)
            drawLine(haloColor, Offset(cx, cy + tickInnerPx), Offset(cx, cy + tickOuterPx), strokeWidth = haloStrokeWidthPx, cap = cap)
        }

        if (drawPip) {
            val haloHalf = centerPipRadiusPx + pipHaloPadPx
            drawRect(
                color = haloColor,
                topLeft = Offset(cx - haloHalf, cy - haloHalf),
                size = Size(haloHalf * 2f, haloHalf * 2f),
            )
        }
    }

    // Four corner brackets (foreground phosphor pass)
    drawLine(strokeColor, Offset(left, top + leg), Offset(left, top), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(left, top), Offset(left + leg, top), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(right - leg, top), Offset(right, top), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(right, top), Offset(right, top + leg), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(right, bottom - leg), Offset(right, bottom), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(right, bottom), Offset(right - leg, bottom), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(left + leg, bottom), Offset(left, bottom), strokeWidth = strokeWidthPx, cap = cap)
    drawLine(strokeColor, Offset(left, bottom), Offset(left, bottom - leg), strokeWidth = strokeWidthPx, cap = cap)

    if (drawTicks) {
        drawLine(strokeColor, Offset(cx - tickOuterPx, cy), Offset(cx - tickInnerPx, cy), strokeWidth = strokeWidthPx, cap = cap)
        drawLine(strokeColor, Offset(cx + tickInnerPx, cy), Offset(cx + tickOuterPx, cy), strokeWidth = strokeWidthPx, cap = cap)
        drawLine(strokeColor, Offset(cx, cy - tickOuterPx), Offset(cx, cy - tickInnerPx), strokeWidth = strokeWidthPx, cap = cap)
        drawLine(strokeColor, Offset(cx, cy + tickInnerPx), Offset(cx, cy + tickOuterPx), strokeWidth = strokeWidthPx, cap = cap)
    }

    if (drawPip) {
        drawRect(
            color = strokeColor,
            topLeft = Offset(cx - centerPipRadiusPx, cy - centerPipRadiusPx),
            size = Size(centerPipRadiusPx * 2f, centerPipRadiusPx * 2f),
        )
    }
}

/**
 * Contrast-verified concentric range ring colors for Pip-Boy People Radar scopes.
 */
@Immutable
data class PipBoyRadarRingColors(
    val whisperRing: Color,
    val chatRing: Color,
    val shoutRing: Color,
)

/**
 * Resolves a contrast-verified Pip-Boy HUD ring color by compositing [ringColor] at
 * [preferredAlpha] over opaque [backdrop] before clamping to [ColorContrast.chromeFloor]
 * (`3.0:1` standard, `4.5:1` High Contrast). Preserves the dimmed phosphor appearance whenever
 * the composited stroke already meets the contrast floor.
 */
fun resolvePipBoyHudRingColor(
    ringColor: Color,
    preferredAlpha: Float,
    backdrop: Color,
    highContrast: Boolean,
): Color {
    val opaqueBackdrop = backdrop.copy(alpha = 1f)
    val composited = ColorContrast.compositeOver(
        foreground = ringColor.copy(alpha = preferredAlpha.coerceIn(0f, 1f)),
        background = opaqueBackdrop,
    )
    return ColorContrast.ensureMinContrast(
        fg = composited,
        bg = opaqueBackdrop,
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
}

/**
 * Resolves contrast-verified Pip-Boy People Radar concentric ring colors (whisper, chat, shout)
 * over [radarSurfaceColor] using [resolvePipBoyHudRingColor] so no post-clamp alpha reduction
 * weakens ring legibility in standard or High Contrast mode.
 */
fun resolvePipBoyRadarRingColors(
    primary: Color,
    okColor: Color,
    tertiary: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean,
): PipBoyRadarRingColors = PipBoyRadarRingColors(
    whisperRing = resolvePipBoyHudRingColor(
        ringColor = primary,
        preferredAlpha = PIP_BOY_WHISPER_RING_ALPHA,
        backdrop = radarSurfaceColor,
        highContrast = highContrast,
    ),
    chatRing = resolvePipBoyHudRingColor(
        ringColor = okColor,
        preferredAlpha = PIP_BOY_CHAT_RING_ALPHA,
        backdrop = radarSurfaceColor,
        highContrast = highContrast,
    ),
    shoutRing = resolvePipBoyHudRingColor(
        ringColor = tertiary,
        preferredAlpha = PIP_BOY_SHOUT_RING_ALPHA,
        backdrop = radarSurfaceColor,
        highContrast = highContrast,
    ),
)

/**
 * Resolves the map canvas backdrop color, swapping the default blue water fill for the dark
 * Pip-Boy CRT [background] when [isPipBoy] is active.
 */
fun pipBoyMapBackdropColor(
    isPipBoy: Boolean,
    background: Color,
    defaultWaterColor: Color = Color(MapTiles.WATER_COLOR),
): Color = if (isPipBoy) background else defaultWaterColor

/**
 * Resolves the luminance-aware terrain overlay scrim color for map and minimap surfaces, applying
 * [PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA] on light palettes or [PIP_BOY_TERRAIN_SCRIM_ALPHA] on dark
 * palettes in Pip-Boy mode, or [defaultScrimColor] otherwise.
 */
fun pipBoyMapTerrainScrimColor(
    isPipBoy: Boolean,
    background: Color,
    defaultScrimColor: Color = Color.Transparent,
    isLight: Boolean = ColorContrast.relativeLuminance(background) > 0.35,
): Color = if (isPipBoy) {
    background.copy(
        alpha = if (isLight) PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA else PIP_BOY_TERRAIN_SCRIM_ALPHA,
    )
} else {
    defaultScrimColor
}
