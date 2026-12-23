package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SOUND_RADAR_OVERLAY_TEST_TAG = "world_sound_radar_overlay"
internal const val SOUND_RADAR_CANVAS_TEST_TAG = "world_sound_radar_canvas"

/** Elevation threshold (`30°` in radians) above which vertical offset chevrons are rendered. */
internal const val SOUND_RADAR_ELEVATION_THRESHOLD_RAD: Float = (PI / 6.0).toFloat()

/** Minimum foreground and halo alpha floors maintaining >= 3.0:1 non-text contrast over any 3D backdrop. */
internal const val SOUND_RADAR_GUIDE_IDLE_ALPHA: Float = 0.84f
internal const val SOUND_RADAR_GUIDE_ACTIVE_ALPHA: Float = 0.94f
internal const val SOUND_RADAR_FRONT_TICK_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_SIDE_TICK_ALPHA: Float = 0.88f
internal const val SOUND_RADAR_BLIP_MIN_ALPHA: Float = 0.88f
internal const val SOUND_RADAR_BLIP_MAX_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_HALO_ALPHA: Float = 0.94f

/** Resolved dual-layer foreground and halo colors for all [SoundRadarOverlay] drawing passes. */
internal data class SoundRadarContrastColors(
    val guideRingIdle: Color,
    val guideRingActive: Color,
    val guideRingHalo: Color,
    val frontTick: Color,
    val sideTick: Color,
    val tickHalo: Color,
    val voiceBlip: Color,
    val voiceBlipHalo: Color,
    val avatarSoundBlip: Color,
    val avatarSoundBlipHalo: Color,
    val objectSoundBlip: Color,
    val objectSoundBlipHalo: Color,
    val voiceMidpoint: Color,
    val voiceMidpointHalo: Color,
    val avatarMidpoint: Color,
    val avatarMidpointHalo: Color,
    val voiceChevron: Color,
    val voiceChevronHalo: Color,
    val avatarChevron: Color,
    val avatarChevronHalo: Color,
    val objectChevron: Color,
    val objectChevronHalo: Color,
    val stargatePrimaryChevron: Color,
    val stargateSecondaryChevron: Color,
    val stargateChevronHalo: Color,
    val stargatePrimaryTick: Color = stargatePrimaryChevron,
    val stargatePrimaryTickHalo: Color = stargateChevronHalo,
    val stargateSecondaryTick: Color = stargateSecondaryChevron,
    val stargateSecondaryTickHalo: Color = stargateChevronHalo,
    val pipBoyCardinalTick: Color = stargatePrimaryChevron,
    val pipBoyMinorTick: Color = stargateSecondaryChevron,
    val pipBoyTickHalo: Color = stargateChevronHalo,
    val cyberpunkPerimeter: Color = stargatePrimaryChevron,
    val cyberpunkPerimeterHalo: Color = stargateChevronHalo,
    val cyberpunkCardinalTick: Color = stargatePrimaryChevron,
    val cyberpunkDiagonalTick: Color = stargateSecondaryChevron,
    val cyberpunkTickHalo: Color = stargateChevronHalo,
)

/**
 * Computes the foreground alpha for a directional blip of [intensity] in `[0, 1]`, preserving
 * intensity progression while enforcing [SOUND_RADAR_BLIP_MIN_ALPHA] for WCAG 2.1 AA 3.0:1 legibility.
 */
internal fun soundRadarBlipAlpha(intensity: Float): Float {
    val visual = sqrt(intensity.coerceIn(0f, 1f)).coerceIn(0.22f, 1f)
    val normalized = ((visual - 0.22f) / (1f - 0.22f)).coerceIn(0f, 1f)
    return (SOUND_RADAR_BLIP_MIN_ALPHA + normalized * (SOUND_RADAR_BLIP_MAX_ALPHA - SOUND_RADAR_BLIP_MIN_ALPHA))
        .coerceIn(SOUND_RADAR_BLIP_MIN_ALPHA, SOUND_RADAR_BLIP_MAX_ALPHA)
}

/**
 * Resolves contrasting dual-layer foreground and halo colors for [SoundRadarOverlay] so every
 * guide ring, cardinal tick, directional arc, midpoint marker, and elevation chevron maintains
 * >= 3.0:1 non-text contrast over both pure black and pure white 3D scenes across all 128 palette modes.
 */
internal fun resolveSoundRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
): SoundRadarContrastColors {
    fun resolveHalo(foreground: Color): Color = ColorContrast.bestOnColor(
        container = foreground,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    ).copy(alpha = SOUND_RADAR_HALO_ALPHA)

    val guideBase = colorScheme.onSurface.copy(alpha = 1f)
    val voiceBase = extra.info.copy(alpha = 1f)
    val avatarBase = extra.warn.copy(alpha = 1f)
    val objectBase = extra.ok.copy(alpha = 1f)

    val guideHalo = resolveHalo(guideBase)
    val voiceHalo = resolveHalo(voiceBase)
    val avatarHalo = resolveHalo(avatarBase)
    val objectHalo = resolveHalo(objectBase)

    val stargatePrimaryBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = guideHalo,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val stargateSecondaryBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = guideHalo,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val cyberpunkPerimeterBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = guideHalo,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val cyberpunkCardinalTickBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = guideHalo,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val cyberpunkDiagonalTickBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = guideHalo,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )

    return SoundRadarContrastColors(
        guideRingIdle = guideBase.copy(alpha = SOUND_RADAR_GUIDE_IDLE_ALPHA),
        guideRingActive = guideBase.copy(alpha = SOUND_RADAR_GUIDE_ACTIVE_ALPHA),
        guideRingHalo = guideHalo,
        frontTick = guideBase.copy(alpha = SOUND_RADAR_FRONT_TICK_ALPHA),
        sideTick = guideBase.copy(alpha = SOUND_RADAR_SIDE_TICK_ALPHA),
        tickHalo = guideHalo,
        voiceBlip = voiceBase,
        voiceBlipHalo = voiceHalo,
        avatarSoundBlip = avatarBase,
        avatarSoundBlipHalo = avatarHalo,
        objectSoundBlip = objectBase,
        objectSoundBlipHalo = objectHalo,
        voiceMidpoint = guideBase,
        voiceMidpointHalo = guideHalo,
        avatarMidpoint = avatarBase,
        avatarMidpointHalo = avatarHalo,
        voiceChevron = voiceBase,
        voiceChevronHalo = voiceHalo,
        avatarChevron = avatarBase,
        avatarChevronHalo = avatarHalo,
        objectChevron = objectBase,
        objectChevronHalo = objectHalo,
        stargatePrimaryChevron = stargatePrimaryBase,
        stargateSecondaryChevron = stargateSecondaryBase,
        stargateChevronHalo = guideHalo,
        stargatePrimaryTick = stargatePrimaryBase.copy(alpha = SOUND_RADAR_FRONT_TICK_ALPHA),
        stargatePrimaryTickHalo = guideHalo,
        stargateSecondaryTick = stargateSecondaryBase.copy(alpha = SOUND_RADAR_SIDE_TICK_ALPHA),
        stargateSecondaryTickHalo = guideHalo,
        pipBoyCardinalTick = stargatePrimaryBase.copy(alpha = SOUND_RADAR_FRONT_TICK_ALPHA),
        pipBoyMinorTick = stargateSecondaryBase.copy(alpha = SOUND_RADAR_SIDE_TICK_ALPHA),
        pipBoyTickHalo = guideHalo,
        cyberpunkPerimeter = cyberpunkPerimeterBase,
        cyberpunkPerimeterHalo = guideHalo,
        cyberpunkCardinalTick = cyberpunkCardinalTickBase,
        cyberpunkDiagonalTick = cyberpunkDiagonalTickBase,
        cyberpunkTickHalo = guideHalo,
    )
}

/**
 * Pure-layout calculation of the peripheral radar ring diameter inside the HUD-cleared safe box.
 * Ensures the ring never collides with top/bottom HUD chrome, safe insets, or side drawers.
 */
internal fun computeSoundRadarDiameterDp(
    availableWidth: Dp,
    availableHeight: Dp,
): Dp {
    val limiting = minOf(availableWidth, availableHeight)
    val maxAllowed = (limiting - 16.dp).coerceAtLeast(0.dp)
    if (maxAllowed <= 0.dp) return 0.dp
    val target = limiting * 0.68f
    return target.coerceIn(112.dp, 288.dp).coerceAtMost(maxAllowed)
}

/**
 * Converts listener-relative [azimuthRad] (`0` = front, `+PI/2` = right, `-PI/2` = left, `±PI` = back)
 * into Compose `Canvas.drawArc` degrees (`-90°` = 12 o'clock / top, `0°` = 3 o'clock / right).
 */
internal fun soundRadarAzimuthToCanvasDeg(azimuthRad: Float): Float = Math.toDegrees(azimuthRad.toDouble()).toFloat() - 90f

/**
 * Lightweight, strictly touch-passthrough peripheral 3D HUD sound and voice radar ring.
 *
 * Collects [blipsFlow] locally so 10 Hz sound/voice ticks only redraw the Canvas without
 * recomposing the surrounding 3D world HUD.
 */
@Composable
internal fun SoundRadarOverlay(
    blipsFlow: StateFlow<List<SoundRadarBlip>>,
    visible: Boolean,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    modifier: Modifier = Modifier,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
) {
    if (!visible) return
    val blips by blipsFlow.collectAsStateWithLifecycle()
    SoundRadarOverlayContent(
        blips = blips,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHudPadH = extraHudPadH,
        trailingDrawerClearance = trailingDrawerClearance,
        modifier = modifier,
    )
}

@Composable
internal fun SoundRadarOverlayContent(
    blips: List<SoundRadarBlip>,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    modifier: Modifier = Modifier,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
) {
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val colors = resolveSoundRadarContrastColors(cs, lp)
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = 8.dp + extraHudPadH,
                end = maxOf(8.dp + extraHudPadH, trailingDrawerClearance),
                top = hudTopClearance,
                bottom = hudBottomClearance,
            )
            .testTag(SOUND_RADAR_OVERLAY_TEST_TAG),
    ) {
        val ringDiameter = computeSoundRadarDiameterDp(
            availableWidth = maxWidth,
            availableHeight = maxHeight,
        )
        if (ringDiameter <= 0.dp) return@BoxWithConstraints

        Canvas(
            modifier = Modifier
                .size(ringDiameter)
                .testTag(SOUND_RADAR_CANVAS_TEST_TAG),
        ) {
            drawSoundRadarRing(
                blips = blips,
                colors = colors,
                navChrome = pack.navChrome,
            )
        }
    }
}

private fun DrawScope.drawSoundRadarRing(
    blips: List<SoundRadarBlip>,
    colors: SoundRadarContrastColors,
    navChrome: NavChrome = NavChrome.BOTTOM_DOCK,
) {
    val center = Offset(size.width * 0.5f, size.height * 0.5f)
    val paddingPx = 14.dp.toPx()
    val radius = (minOf(size.width, size.height) * 0.5f - paddingPx).coerceAtLeast(16f)
    val arcTopLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)

    // Dual-layer peripheral guide ring + pack-adapted perimeter ticks
    val guideStrokePx = 1.25.dp.toPx()
    val guideHaloPadPx = 2.dp.toPx()
    val guideColor = if (blips.isEmpty()) colors.guideRingIdle else colors.guideRingActive
    drawCircle(
        color = colors.guideRingHalo,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx + guideHaloPadPx),
    )
    drawCircle(
        color = guideColor,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx),
    )

    val tickHaloPadPx = 2.dp.toPx()
    when (navChrome) {
        NavChrome.STARGATE_COMMAND -> {
            // 7 radial chevron ticks around the peripheral ring matching PeopleScreens radar reticle
            val innerOffset = 6.dp.toPx()
            val outerOffset = 4.dp.toPx()
            for (i in 0 until 7) {
                val angleRad = (-90.0 + i * (360.0 / 7.0)) * PI / 180.0
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val tickInner = (radius - innerOffset).coerceAtLeast(4f)
                val tickOuter = radius + outerOffset
                val tickStart = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
                val tickEnd = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
                val tickStrokePx = if (i == 0) 2.5.dp.toPx() else 1.75.dp.toPx()
                drawLine(
                    color = colors.stargateChevronHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (i == 0) colors.stargatePrimaryChevron else colors.stargateSecondaryChevron,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        NavChrome.PIP_BOY -> {
            drawPipBoyPeripheralCompassReticle(
                center = center,
                radius = radius,
                primaryTickColor = colors.pipBoyCardinalTick,
                secondaryTickColor = colors.pipBoyMinorTick,
                haloColor = colors.pipBoyTickHalo,
                tickHaloPadPx = tickHaloPadPx,
            )
        }

        NavChrome.CYBERPUNK -> {
            // Octagonal chamfered wireframe perimeter aligned to radius (zero Path allocations)
            val octStrokePx = 1.6.dp.toPx()
            for (i in 0 until 8) {
                val a0 = (22.5 + i * 45.0) * PI / 180.0
                val a1 = (22.5 + ((i + 1) % 8) * 45.0) * PI / 180.0
                val p0 = Offset(
                    center.x + cos(a0).toFloat() * radius,
                    center.y + sin(a0).toFloat() * radius,
                )
                val p1 = Offset(
                    center.x + cos(a1).toFloat() * radius,
                    center.y + sin(a1).toFloat() * radius,
                )
                drawLine(
                    color = colors.cyberpunkPerimeterHalo,
                    start = p0,
                    end = p1,
                    strokeWidth = octStrokePx + guideHaloPadPx,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = colors.cyberpunkPerimeter,
                    start = p0,
                    end = p1,
                    strokeWidth = octStrokePx,
                    cap = StrokeCap.Square,
                )
            }
            // 8 radial ticks at cardinal and diagonal angles with dual-layer halos
            val cardinalInnerOffset = 6.dp.toPx()
            val cardinalOuterOffset = 4.dp.toPx()
            val diagonalInnerOffset = 3.5.dp.toPx()
            val diagonalOuterOffset = 2.dp.toPx()
            val cardinalStrokePx = 2.2.dp.toPx()
            val diagonalStrokePx = 1.4.dp.toPx()
            for (i in 0 until 8) {
                val angleRad = (-90.0 + i * 45.0) * PI / 180.0
                val isCardinal = i % 2 == 0
                val innerR = (radius - if (isCardinal) cardinalInnerOffset else diagonalInnerOffset)
                    .coerceAtLeast(4f)
                val outerR = radius + if (isCardinal) cardinalOuterOffset else diagonalOuterOffset
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val tickStart = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
                val tickEnd = Offset(center.x + cosA * outerR, center.y + sinA * outerR)
                val tickStrokePx = if (isCardinal) cardinalStrokePx else diagonalStrokePx
                drawLine(
                    color = colors.cyberpunkTickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isCardinal) colors.cyberpunkCardinalTick else colors.cyberpunkDiagonalTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        else -> {
            val cardinalAnglesDeg = floatArrayOf(-90f, 0f, 90f, 180f)
            for (deg in cardinalAnglesDeg) {
                val isFront = deg == -90f
                val rad = Math.toRadians(deg.toDouble())
                val tickInner = radius - (if (isFront) 4.dp.toPx() else 2.5.dp.toPx())
                val tickOuter = radius + (if (isFront) 4.dp.toPx() else 2.5.dp.toPx())
                val tickStart = Offset(
                    x = center.x + (cos(rad) * tickInner).toFloat(),
                    y = center.y + (sin(rad) * tickInner).toFloat(),
                )
                val tickEnd = Offset(
                    x = center.x + (cos(rad) * tickOuter).toFloat(),
                    y = center.y + (sin(rad) * tickOuter).toFloat(),
                )
                val tickStrokePx = if (isFront) 2.dp.toPx() else 1.25.dp.toPx()
                drawLine(
                    color = colors.tickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isFront) colors.frontTick else colors.sideTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }
    }

    for (blip in blips) {
        val visual = sqrt(blip.intensity.coerceIn(0f, 1f)).coerceIn(0.22f, 1f)
        val centerDeg = soundRadarAzimuthToCanvasDeg(blip.azimuthRad)
        val (baseColor, haloColor) = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> colors.voiceBlip to colors.voiceBlipHalo
            SoundRadarBlipKind.AVATAR_SOUND -> colors.avatarSoundBlip to colors.avatarSoundBlipHalo
            SoundRadarBlipKind.OBJECT_SOUND -> colors.objectSoundBlip to colors.objectSoundBlipHalo
        }
        val sweepDeg = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> 22f + visual * 24f
            SoundRadarBlipKind.AVATAR_SOUND -> 18f + visual * 20f
            SoundRadarBlipKind.OBJECT_SOUND -> 14f + visual * 18f
        }
        val strokePx = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> (3.5f + visual * 2.5f).dp.toPx()
            SoundRadarBlipKind.AVATAR_SOUND -> (2.8f + visual * 2.0f).dp.toPx()
            SoundRadarBlipKind.OBJECT_SOUND -> (2.2f + visual * 1.8f).dp.toPx()
        }
        val alpha = soundRadarBlipAlpha(blip.intensity)
        val startDeg = centerDeg - sweepDeg * 0.5f

        // Contrasting reticle halo under-stroke for legibility over bright or dark 3D scenes
        drawArc(
            color = haloColor,
            startAngle = startDeg,
            sweepAngle = sweepDeg,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = strokePx + 3.dp.toPx(), cap = StrokeCap.Round),
        )

        // Primary directional arc
        drawArc(
            color = baseColor.copy(alpha = alpha),
            startAngle = startDeg,
            sweepAngle = sweepDeg,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )

        val midRad = Math.toRadians(centerDeg.toDouble())
        val dirX = cos(midRad).toFloat()
        val dirY = sin(midRad).toFloat()
        val midPoint = Offset(center.x + dirX * radius, center.y + dirY * radius)

        // Distinct shape accent at arc midpoint for colorblind accessibility, backed by contrasting halo
        when (blip.kind) {
            SoundRadarBlipKind.VOICE -> {
                val dotRadiusPx = 3.2.dp.toPx()
                drawCircle(
                    color = colors.voiceMidpointHalo,
                    radius = dotRadiusPx + 1.5.dp.toPx(),
                    center = midPoint,
                )
                drawCircle(
                    color = colors.voiceMidpoint.copy(alpha = alpha),
                    radius = dotRadiusPx,
                    center = midPoint,
                )
            }

            SoundRadarBlipKind.AVATAR_SOUND -> {
                val r = 3.5.dp.toPx()
                val diamond = Path().apply {
                    moveTo(midPoint.x, midPoint.y - r)
                    lineTo(midPoint.x + r, midPoint.y)
                    lineTo(midPoint.x, midPoint.y + r)
                    lineTo(midPoint.x - r, midPoint.y)
                    close()
                }
                drawPath(
                    path = diamond,
                    color = colors.avatarMidpointHalo,
                    style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round),
                )
                drawPath(
                    path = diamond,
                    color = colors.avatarMidpoint.copy(alpha = alpha),
                )
            }

            SoundRadarBlipKind.OBJECT_SOUND -> Unit
        }

        // Elevation chevron with contrasting halo when vertical offset exceeds 30 degrees
        if (abs(blip.elevationRad) > SOUND_RADAR_ELEVATION_THRESHOLD_RAD) {
            val isAbove = blip.elevationRad > 0f
            val radialOffset = if (isAbove) radius + 8.5.dp.toPx() else radius - 8.5.dp.toPx()
            val chevronCenter = Offset(center.x + dirX * radialOffset, center.y + dirY * radialOffset)
            val halfSpan = 3.5.dp.toPx()
            val tipDelta = if (isAbove) -3.dp.toPx() else 3.dp.toPx()
            val chevron = Path().apply {
                moveTo(chevronCenter.x - halfSpan, chevronCenter.y)
                lineTo(chevronCenter.x, chevronCenter.y + tipDelta)
                lineTo(chevronCenter.x + halfSpan, chevronCenter.y)
            }
            val (chevronColor, chevronHalo) = when (blip.kind) {
                SoundRadarBlipKind.VOICE -> colors.voiceChevron to colors.voiceChevronHalo
                SoundRadarBlipKind.AVATAR_SOUND -> colors.avatarChevron to colors.avatarChevronHalo
                SoundRadarBlipKind.OBJECT_SOUND -> colors.objectChevron to colors.objectChevronHalo
            }
            val chevronStrokePx = 1.8.dp.toPx()
            drawPath(
                path = chevron,
                color = chevronHalo,
                style = Stroke(
                    width = chevronStrokePx + 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawPath(
                path = chevron,
                color = chevronColor.copy(alpha = alpha),
                style = Stroke(
                    width = chevronStrokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/** Shared mode selector chips for [SoundRadarMode] used in Quick Prefs and Sound settings. */
@Composable
internal fun SoundRadarModeSelector(
    selectedMode: SoundRadarMode,
    onSelectMode: (SoundRadarMode) -> Unit,
    tagPrefix: String,
    showSummary: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.world_quick_prefs_audio_radar_title),
            style = if (showSummary) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
            color = if (showSummary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (showSummary) {
            Text(
                text = stringResource(R.string.world_quick_prefs_audio_radar_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ThemedFlowActionRow(horizontalSpacing = if (showSummary) density.listSpacing else density.listSpacing / 2) {
            val radarModes = listOf(
                Triple(SoundRadarMode.OFF, R.string.world_quick_prefs_audio_radar_off, "off"),
                Triple(SoundRadarMode.AUTO_WHEN_MUTED, R.string.world_quick_prefs_audio_radar_auto, "auto"),
                Triple(SoundRadarMode.ALWAYS_ON, R.string.world_quick_prefs_audio_radar_always, "always"),
            )
            for ((mode, labelRes, tagSuffix) in radarModes) {
                ThemedChip(
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_$tagSuffix"),
                )
            }
        }
    }
}

@Composable
internal fun ScopedSoundScreenAudioEffects(host: ViewerHost) {
    ScopedSoundPreviewEffect(previewController = host.inventorySoundPreview)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(host.soundController, host.uiSounds, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                host.soundController.cancelStereoPanTest()
                host.uiSounds.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.soundController.cancelStereoPanTest()
            host.uiSounds.stop()
        }
    }
}
