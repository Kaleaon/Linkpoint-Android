package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.JoystickContrastColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Number of radial compass ticks drawn around Pip-Boy radar scopes (every 22.5 degrees). */
internal const val PIP_BOY_COMPASS_TICK_COUNT: Int = 16

/** Alpha applied to Pip-Boy cardinal crosshair axes. */
internal const val PIP_BOY_CROSSHAIR_ALPHA: Float = 0.55f

/** Boosted phosphor alpha for Pip-Boy shout range rings. */
internal const val PIP_BOY_SHOUT_RING_ALPHA: Float = 0.58f

/** Boosted phosphor alpha for Pip-Boy whisper range rings. */
internal const val PIP_BOY_WHISPER_RING_ALPHA: Float = 0.85f

/** Dark phosphor scrim alpha applied over minimap terrain tiles in Pip-Boy mode. */
internal const val PIP_BOY_TERRAIN_SCRIM_ALPHA: Float = 0.72f

/** Light blueprint scrim alpha applied over map/minimap terrain tiles in light Pip-Boy palettes. */
internal const val PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA: Float = 0.28f

/** Number of radial perimeter ticks drawn on the Pip-Boy virtual joystick CRT reticle. */
internal const val PIP_BOY_JOYSTICK_TICK_COUNT: Int = 8

/** Minimum luminance separation ratio for outgoing Pip-Boy terminal log row fills against background. */
internal const val PIP_BOY_OUTGOING_FILL_MIN_SEPARATION: Double = 1.20

/** Preferred luminance separation ratio for live outgoing Pip-Boy terminal log row fills against background. */
internal const val PIP_BOY_OUTGOING_LIVE_FILL_MIN_SEPARATION: Double = 1.28

/** Shared Android accessibility minimum touch-target size enforced across Pip-Boy interactive controls and rows. */
internal val PIP_BOY_MIN_TOUCH_TARGET: Dp = 48.dp

/**
 * Luminance-aware, WCAG 2.1 AA contrast-verified runtime chrome tokens shared across Pip-Boy
 * terminal chat rows, composer frames, shell link gauges, map terrain scrims, radar scopes,
 * inactive control borders, section dividers, idle telemetry bars, and attached item badges.
 */
@Immutable
internal data class PipBoyRuntimeContrastTokens(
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
internal fun resolvePipBoyRuntimeContrastTokens(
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
    )
}

/**
 * Draws the shared Vault-Tec Pip-Boy phosphor radar scope overlay: cardinal crosshair axes
 * centered on [scopeCenter] and [PIP_BOY_COMPASS_TICK_COUNT] radial compass ticks aligned to
 * [outerRadius]. When [haloColor] has non-zero alpha, draws a thin contrasting halo behind
 * strokes so minor ticks and crosshair axes remain legible over dark, mid-tone, and light terrain.
 * Allocates no objects per frame.
 */
internal fun DrawScope.drawPipBoyRadarScope(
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
internal fun DrawScope.drawPipBoyPeripheralCompassReticle(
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
 * Resolves the map canvas backdrop color, swapping the default blue water fill for the dark
 * Pip-Boy CRT [background] when [isPipBoy] is active.
 */
internal fun pipBoyMapBackdropColor(
    isPipBoy: Boolean,
    background: Color,
    defaultWaterColor: Color = Color(MapTiles.WATER_COLOR),
): Color = if (isPipBoy) background else defaultWaterColor

/**
 * Resolves the luminance-aware terrain overlay scrim color for map and minimap surfaces, applying
 * [PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA] on light palettes or [PIP_BOY_TERRAIN_SCRIM_ALPHA] on dark
 * palettes in Pip-Boy mode, or [defaultScrimColor] otherwise.
 */
internal fun pipBoyMapTerrainScrimColor(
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

/**
 * Shared phosphor terrain scrim overlay placed above map terrain tiles and below live radar/pin
 * layers. Renders nothing when the resolved scrim color is fully transparent.
 */
@Composable
internal fun PipBoyMapTerrainScrimOverlay(
    isPipBoy: Boolean,
    background: Color,
    modifier: Modifier = Modifier,
    defaultScrimColor: Color = Color.Transparent,
    isLight: Boolean = ColorContrast.relativeLuminance(background) > 0.35,
    testTagValue: String? = null,
) {
    val scrimColor = pipBoyMapTerrainScrimColor(
        isPipBoy = isPipBoy,
        background = background,
        defaultScrimColor = defaultScrimColor,
        isLight = isLight,
    )
    if (scrimColor.alpha <= 0f) return
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scrimColor)
            .then(if (testTagValue != null) Modifier.testTag(testTagValue) else Modifier),
    )
}

/**
 * Draws the shared Pip-Boy CRT scope overlay centered on the map canvas when [isPipBoy] is active.
 * Delegates to [drawPipBoyRadarScope] with zero per-frame allocations.
 */
internal fun DrawScope.drawPipBoyMapScopeOverlay(
    isPipBoy: Boolean,
    primary: Color,
    reticleStroke: Color,
    crosshairColor: Color = reticleStroke.copy(alpha = PIP_BOY_CROSSHAIR_ALPHA),
    haloColor: Color = Color.Transparent,
    radiusFraction: Float = 0.46f,
) {
    if (!isPipBoy) return
    drawPipBoyRadarScope(
        scopeCenter = Offset(size.width * 0.5f, size.height * 0.5f),
        outerRadius = minOf(size.width, size.height) * radiusFraction,
        primary = primary,
        reticleStroke = reticleStroke,
        crosshairColor = crosshairColor,
        haloColor = haloColor,
    )
}

/**
 * Resolves a WCAG 2.1 contrast-verified (`>= 3.0:1` standard, `>= 4.5:1` High Contrast) phosphor
 * accent color for Pip-Boy tactical panel brackets, dividers, and header telemetry rules over
 * [surfaceBackground].
 */
internal fun resolvePipBoyTacticalAccentColor(
    accentColor: Color,
    surfaceBackground: Color,
    highContrast: Boolean,
): Color = ColorContrast.ensureMinContrast(
    fg = accentColor,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.chromeFloor(highContrast),
)

/**
 * Conditionally applies Vault-Tec Pip-Boy tactical corner L-bracket framing around a panel,
 * header, or trackpad surface without altering layout bounds.
 */
internal fun Modifier.pipBoyTacticalPanelFrame(
    enabled: Boolean,
    color: Color,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
): Modifier = if (enabled) {
    pipBoyCornerBrackets(
        color = color,
        armLength = armLength,
        strokeWidth = strokeWidth,
    )
} else {
    this
}

/**
 * Shared Vault-Tec Pip-Boy horizontal header telemetry rule with terminal end-caps and
 * segmented phosphor bars. Uses [resolvePipBoyTacticalAccentColor] for WCAG 2.1 AA contrast
 * and allocates no objects inside `Canvas`.
 */
@Composable
internal fun PipBoyHeaderTelemetryRule(
    modifier: Modifier = Modifier,
    activeIndex: Int = 0,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = highContrast,
        )
    }
    val opaqueSurface = surfaceBackground.copy(alpha = 1f)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val resolvedAccent = resolvePipBoyTacticalAccentColor(
        accentColor = accentColor,
        surfaceBackground = opaqueSurface,
        highContrast = highContrast,
    )
    val dimAccent = ColorContrast.ensureMinContrast(
        fg = if (accentColor == cs.primary) {
            contrastTokens.telemetryIdleBar
        } else {
            ColorContrast.blend(
                a = opaqueSurface,
                b = resolvedAccent,
                fraction = if (lp.isLight) 0.68f else 0.45f,
            )
        },
        bg = opaqueSurface,
        minRatio = chromeFloor,
    )
    Canvas(modifier = modifier) {
        if (segmentCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val gap = 3.dp.toPx()
        val capWidth = 2.dp.toPx()
        // Left & right terminal end-caps
        drawRect(
            color = resolvedAccent,
            topLeft = Offset.Zero,
            size = Size(capWidth, size.height),
        )
        drawRect(
            color = resolvedAccent,
            topLeft = Offset(size.width - capWidth, 0f),
            size = Size(capWidth, size.height),
        )
        val innerStart = capWidth + gap
        val innerWidth = (size.width - (capWidth + gap) * 2f).coerceAtLeast(0f)
        if (innerWidth <= 0f) return@Canvas
        val segWidth = ((innerWidth - gap * (segmentCount - 1)) / segmentCount).coerceAtLeast(2f)
        val clampedActive = ((activeIndex % segmentCount) + segmentCount) % segmentCount
        val idleHeight = (size.height * 0.5f).coerceAtLeast(1.5f)
        val idleTop = (size.height - idleHeight) * 0.5f
        for (i in 0 until segmentCount) {
            val left = innerStart + i * (segWidth + gap)
            val isActive = i == clampedActive
            drawRect(
                color = if (isActive) resolvedAccent else dimAccent,
                topLeft = Offset(left, if (isActive) 0f else idleTop),
                size = Size(segWidth, if (isActive) size.height else idleHeight),
            )
        }
    }
}

/**
 * Draws the Vault-Tec Pip-Boy CRT targeting reticle for `VirtualTouchJoystick`:
 * - High-contrast base fill and dual-ring outer perimeter border
 * - Corner L-bracket framing ticks around the reticle bounding box
 * - 8-way radial perimeter ticks with contrasting halos
 * - Dashed phosphor run-detent ring using pre-allocated [runDetentStroke] / [runDetentHaloStroke]
 * - Hollow crosshair thumbstick knob with contrasting outer halo and center pip
 *
 * Accepts pre-`remember`ed [Stroke] instances so no per-frame allocations occur inside `Canvas`.
 */
internal fun DrawScope.drawPipBoyJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    colors: JoystickContrastColors,
    knobAccentColor: Color,
    knobFillColor: Color,
    outerHaloStroke: Stroke,
    outerBorderStroke: Stroke,
    runDetentHaloStroke: Stroke,
    runDetentStroke: Stroke,
    knobHaloStroke: Stroke,
    knobRingStroke: Stroke,
) {
    // High-opacity themed base fill for strong separation over bright/dark 3D scenes
    drawCircle(
        color = colors.baseFill,
        radius = outerRadius,
        center = center,
    )

    // Dual-ring outer halo + border
    drawCircle(
        color = colors.outerHalo,
        radius = outerRadius,
        center = center,
        style = outerHaloStroke,
    )
    drawCircle(
        color = colors.outerBorder,
        radius = outerRadius,
        center = center,
        style = outerBorderStroke,
    )

    // Corner L-bracket framing ticks around the reticle square bounds
    val inset = strokePx * 1.5f
    val arm = (size.minDimension * 0.14f).coerceAtLeast(8f)
    val left = inset
    val top = inset
    val right = size.width - inset
    val bottom = size.height - inset
    val bracketHaloWidth = strokePx * 3.0f
    val bracketWidth = strokePx * 1.5f
    // Top-left
    drawLine(colors.outerHalo, Offset(left, top), Offset(left + arm, top), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(left, top), Offset(left, top + arm), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(left, top), Offset(left + arm, top), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(left, top), Offset(left, top + arm), strokeWidth = bracketWidth)
    // Top-right
    drawLine(colors.outerHalo, Offset(right - arm, top), Offset(right, top), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(right, top), Offset(right, top + arm), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(right - arm, top), Offset(right, top), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(right, top), Offset(right, top + arm), strokeWidth = bracketWidth)
    // Bottom-left
    drawLine(colors.outerHalo, Offset(left, bottom), Offset(left + arm, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(left, bottom - arm), Offset(left, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(left, bottom), Offset(left + arm, bottom), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(left, bottom - arm), Offset(left, bottom), strokeWidth = bracketWidth)
    // Bottom-right
    drawLine(colors.outerHalo, Offset(right - arm, bottom), Offset(right, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(right, bottom - arm), Offset(right, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(right - arm, bottom), Offset(right, bottom), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(right, bottom - arm), Offset(right, bottom), strokeWidth = bracketWidth)

    // Dashed phosphor run-detent ring with contrasting halo
    drawCircle(
        color = colors.guideHalo,
        radius = runRingRadius,
        center = center,
        style = runDetentHaloStroke,
    )
    drawCircle(
        color = colors.runGuideRing,
        radius = runRingRadius,
        center = center,
        style = runDetentStroke,
    )

    // 8-way radial perimeter ticks (cardinals longer than diagonals)
    val cardinalInner = outerRadius * 0.72f
    val diagonalInner = outerRadius * 0.80f
    val tickOuter = outerRadius * 0.90f
    val tickHaloWidth = strokePx * 2.8f
    val cardinalTickWidth = strokePx * 1.6f
    val diagonalTickWidth = strokePx * 1.15f
    val stepDeg = 360.0 / PIP_BOY_JOYSTICK_TICK_COUNT
    for (i in 0 until PIP_BOY_JOYSTICK_TICK_COUNT) {
        val angleRad = (i * stepDeg) * PI / 180.0
        val isCardinal = i % 2 == 0
        val innerR = if (isCardinal) cardinalInner else diagonalInner
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val start = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
        val end = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
        drawLine(colors.tickHalo, start, end, strokeWidth = tickHaloWidth)
        drawLine(
            colors.directionTick,
            start,
            end,
            strokeWidth = if (isCardinal) cardinalTickWidth else diagonalTickWidth,
        )
    }

    // Hollow crosshair thumbstick knob
    drawCircle(
        color = knobFillColor,
        radius = knobRadius,
        center = knobCenter,
    )
    drawCircle(
        color = colors.outerHalo,
        radius = knobRadius,
        center = knobCenter,
        style = knobHaloStroke,
    )
    drawCircle(
        color = knobAccentColor,
        radius = knobRadius,
        center = knobCenter,
        style = knobRingStroke,
    )
    val crossOuter = knobRadius * 0.72f
    val crossGap = knobRadius * 0.24f
    val crossWidth = strokePx * 1.35f
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x - crossOuter, knobCenter.y),
        end = Offset(knobCenter.x - crossGap, knobCenter.y),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x + crossGap, knobCenter.y),
        end = Offset(knobCenter.x + crossOuter, knobCenter.y),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x, knobCenter.y - crossOuter),
        end = Offset(knobCenter.x, knobCenter.y - crossGap),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x, knobCenter.y + crossGap),
        end = Offset(knobCenter.x, knobCenter.y + crossOuter),
        strokeWidth = crossWidth,
    )
    drawCircle(
        color = knobAccentColor,
        radius = (knobRadius * 0.14f).coerceAtLeast(2f),
        center = knobCenter,
    )
}

/**
 * Renders a purely decorative Pip-Boy terminal glyph (such as `>`, `" "`, or `[::]`)
 * excluded from TalkBack semantics via [Modifier.clearAndSetSemantics], while optionally
 * exposing [testTagValue] in the unmerged semantics tree for automated UI assertions.
 */
@Composable
internal fun PipBoyDecorativeGlyph(
    glyph: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    testTagValue: String? = null,
) {
    Text(
        text = glyph,
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        maxLines = 1,
        overflow = if (overflow == TextOverflow.Clip) TextOverflow.Ellipsis else overflow,
        softWrap = false,
        modifier = modifier.clearAndSetSemantics {
            if (testTagValue != null) {
                testTag = testTagValue
            }
        },
    )
}

/**
 * Monospace `>` command prompt prefix used beside Pip-Boy terminal chat inputs, active tabs,
 * and focused inventory rows. Cleared from TalkBack semantics so screen readers announce only
 * the control label, while optionally exposing [testTagValue] for automated UI assertions.
 */
@Composable
internal fun PipBoyTerminalPromptPrefix(
    modifier: Modifier = Modifier,
    glyph: String = ">",
    style: TextStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = LocalLinkpointLook.current.monoFontFamily,
        fontWeight = FontWeight.Bold,
    ),
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    testTagValue: String? = null,
) {
    PipBoyDecorativeGlyph(
        glyph = glyph,
        modifier = modifier,
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        overflow = TextOverflow.Ellipsis,
        testTagValue = testTagValue,
    )
}

/**
 * Renders a Pip-Boy bracketed command label ([label] wrapped in square brackets) visually while
 * overriding semantics via [Modifier.clearAndSetSemantics] so TalkBack announces only [label]
 * without bracket glyphs.
 */
@Composable
internal fun PipBoyBracketedLabel(
    label: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    fontWeight: FontWeight? = FontWeight.Bold,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = false,
    testTagValue: String? = null,
) {
    Text(
        text = "[$label]",
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(label)
            if (testTagValue != null) {
                testTag = testTagValue
            }
        },
    )
}

/**
 * Left-aligned monospace terminal log row for `ChatScreen`'s `TranscriptList` when
 * `NavChrome.PIP_BOY` is active. Replaces rounded left/right chat bubbles with a flat
 * phosphor terminal stream featuring `[HH:MM]` timestamps, search-highlighted sender names,
 * optional contact set & keyword alert badges, and crisp phosphor highlights.
 */
@Composable
internal fun PipBoyTerminalLogRow(
    formattedTime: String?,
    highlightedSender: AnnotatedString,
    senderColor: Color,
    isOutgoing: Boolean,
    isHistorical: Boolean,
    isKeywordMatch: Boolean,
    isActiveSearchMessage: Boolean,
    containerColor: Color,
    borderColor: Color,
    keywordAlertStateA11y: String,
    messageActionLabel: String,
    rowTestTag: String,
    actionsRowTestTag: String,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    badges: (@Composable RowScope.() -> Unit)? = null,
    bodyContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, look.highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = look.highContrast,
        )
    }
    val effectiveContainerColor = when {
        isKeywordMatch -> containerColor
        isOutgoing && isHistorical -> contrastTokens.outgoingHistoricalRowFill
        isOutgoing -> contrastTokens.outgoingLiveRowFill
        isHistorical -> contrastTokens.incomingHistoricalRowFill
        else -> contrastTokens.incomingLiveRowFill
    }
    val effectiveBorderColor = when {
        isActiveSearchMessage -> cs.secondary
        isKeywordMatch -> borderColor
        isOutgoing && isHistorical -> contrastTokens.outgoingHistoricalRowBorder
        isOutgoing -> contrastTokens.outgoingLiveRowBorder
        else -> contrastTokens.incomingRowBorder
    }
    val borderWidth = if (isActiveSearchMessage || isKeywordMatch) {
        look.emphasisBorderWidth()
    } else {
        look.controlBorderWidth.coerceAtLeast(1.dp)
    }
    val effectiveBorder = border ?: if (!isActiveSearchMessage && !look.highContrast) {
        look.borderStroke(
            color = effectiveBorderColor,
            width = borderWidth,
            enforceContrast = false,
        )
    } else {
        look.borderStroke(
            color = effectiveBorderColor,
            width = borderWidth,
            containerColor = if (look.highContrast) effectiveContainerColor else null,
            extraBackgrounds = if (look.highContrast) listOf(cs.background) else emptyList(),
        )
    }

    val rowShape = if (look.navChrome == NavChrome.PIP_BOY) RectangleShape else look.cardShape

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = rowShape,
        containerColor = effectiveContainerColor,
        border = effectiveBorder,
        modifier = modifier
            .fillMaxWidth()
            .clip(rowShape)
            .semantics {
                if (isKeywordMatch) {
                    stateDescription = keywordAlertStateA11y
                }
                customActions = listOf(
                    CustomAccessibilityAction(label = messageActionLabel) {
                        onOpenActions()
                        true
                    },
                )
            }
            .testTag(rowTestTag),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Transparent)
                // guardrail-allow-literal-padding: layout pack density clamp bounds
                .padding(
                    horizontal = densityTokens.controlHorizontalPadding.coerceAtMost(10.dp),
                    vertical = densityTokens.rowVerticalPadding.coerceAtMost(8.dp),
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing.coerceAtMost(4.dp)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing.coerceAtMost(6.dp)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                        .audioCombinedClickable(
                            role = Role.Button,
                            onClickLabel = messageActionLabel,
                            onLongClickLabel = messageActionLabel,
                            hapticEffect = HapticEffect.CHIP_TAP,
                            onClick = onOpenActions,
                            onLongClick = onOpenActions,
                        )
                        .testTag(actionsRowTestTag),
                ) {
                    if (!formattedTime.isNullOrEmpty()) {
                        PipBoyBracketedLabel(
                            label = formattedTime,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = look.monoFontFamily,
                            ),
                            fontWeight = null,
                            color = if (isHistorical) {
                                contrastTokens.timestampHistoricalColor
                            } else {
                                contrastTokens.timestampLiveColor
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = highlightedSender,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = look.monoFontFamily,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = senderColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    badges?.invoke(this)
                }
                bodyContent()
            }
        }
    }
}
