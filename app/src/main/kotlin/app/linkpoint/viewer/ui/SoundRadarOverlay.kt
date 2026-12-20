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
import androidx.compose.runtime.collectAsState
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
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

internal const val SOUND_RADAR_GUIDE_IDLE_ALPHA: Float = 0.86f
internal const val SOUND_RADAR_GUIDE_ACTIVE_ALPHA: Float = 0.94f
internal const val SOUND_RADAR_TICK_FRONT_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_TICK_SIDE_ALPHA: Float = 0.88f
internal const val SOUND_RADAR_GUIDE_HALO_ALPHA: Float = 0.92f
internal const val SOUND_RADAR_BLIP_MIN_ALPHA: Float = 0.90f
internal const val SOUND_RADAR_BLIP_MAX_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_BLIP_HALO_ALPHA: Float = 0.96f

/** Foreground and contrasting halo color pair for a dual-layer [SoundRadarOverlay] element. */
internal data class SoundRadarColorPair(
    val foreground: Color,
    val halo: Color,
)

/**
 * Resolved high-contrast foreground and halo pairs for every [SoundRadarOverlay] drawing pass:
 * guide ring (idle/active), cardinal ticks (front/side), directional blips (voice, avatar sound,
 * object sound), midpoint markers (voice circle, avatar diamond), and elevation chevrons.
 */
internal data class SoundRadarContrastColors(
    val guideRingIdle: SoundRadarColorPair,
    val guideRingActive: SoundRadarColorPair,
    val frontCardinalTick: SoundRadarColorPair,
    val sideCardinalTick: SoundRadarColorPair,
    val voiceBlipBase: SoundRadarColorPair,
    val avatarSoundBlipBase: SoundRadarColorPair,
    val objectSoundBlipBase: SoundRadarColorPair,
    val voiceMidpointMarkerBase: SoundRadarColorPair,
    val avatarMidpointMarkerBase: SoundRadarColorPair,
    val voiceChevronBase: SoundRadarColorPair,
    val avatarChevronBase: SoundRadarColorPair,
    val objectChevronBase: SoundRadarColorPair,
) {
    fun blipArc(kind: SoundRadarBlipKind, intensity: Float): SoundRadarColorPair {
        val base = when (kind) {
            SoundRadarBlipKind.VOICE -> voiceBlipBase
            SoundRadarBlipKind.AVATAR_SOUND -> avatarSoundBlipBase
            SoundRadarBlipKind.OBJECT_SOUND -> objectSoundBlipBase
        }
        val alpha = soundRadarBlipAlpha(intensity)
        return SoundRadarColorPair(
            foreground = base.foreground.copy(alpha = alpha),
            halo = base.halo,
        )
    }

    fun midpointMarker(kind: SoundRadarBlipKind, intensity: Float): SoundRadarColorPair? {
        val base = when (kind) {
            SoundRadarBlipKind.VOICE -> voiceMidpointMarkerBase
            SoundRadarBlipKind.AVATAR_SOUND -> avatarMidpointMarkerBase
            SoundRadarBlipKind.OBJECT_SOUND -> return null
        }
        val alpha = soundRadarBlipAlpha(intensity)
        return SoundRadarColorPair(
            foreground = base.foreground.copy(alpha = alpha),
            halo = base.halo,
        )
    }

    fun elevationChevron(kind: SoundRadarBlipKind, intensity: Float): SoundRadarColorPair {
        val base = when (kind) {
            SoundRadarBlipKind.VOICE -> voiceChevronBase
            SoundRadarBlipKind.AVATAR_SOUND -> avatarChevronBase
            SoundRadarBlipKind.OBJECT_SOUND -> objectChevronBase
        }
        val alpha = soundRadarBlipAlpha(intensity)
        return SoundRadarColorPair(
            foreground = base.foreground.copy(alpha = alpha),
            halo = base.halo,
        )
    }
}

/** Normalized perceptual visual scale in `[0.22, 1.0]` used to scale blip sweep angle and stroke width. */
internal fun soundRadarBlipVisualFactor(intensity: Float): Float = sqrt(intensity.coerceIn(0f, 1f)).coerceIn(0.22f, 1f)

/**
 * Resolves the foreground stroke alpha for a directional blip at [intensity], enforcing a high
 * minimum alpha floor so dual-layer strokes maintain >= 3.0:1 contrast even for quiet sounds.
 */
internal fun soundRadarBlipAlpha(intensity: Float): Float {
    val visual = soundRadarBlipVisualFactor(intensity)
    return (SOUND_RADAR_BLIP_MIN_ALPHA + visual * (SOUND_RADAR_BLIP_MAX_ALPHA - SOUND_RADAR_BLIP_MIN_ALPHA))
        .coerceIn(SOUND_RADAR_BLIP_MIN_ALPHA, SOUND_RADAR_BLIP_MAX_ALPHA)
}

/**
 * Resolves [SoundRadarOverlay] foreground and contrasting halo colors so every dual-layer drawing
 * pass maintains >= 3.0:1 non-text contrast over both pure black and pure white 3D scenes across
 * all canonical palettes in both standard and `forceVoid` modes.
 */
internal fun resolveSoundRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
): SoundRadarContrastColors {
    fun haloFor(foreground: Color): Color = ColorContrast.bestOnColor(
        container = foreground,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )

    val guideBase = colorScheme.onSurface.copy(alpha = 1f)
    val guideHalo = haloFor(guideBase).copy(alpha = SOUND_RADAR_GUIDE_HALO_ALPHA)

    val voiceBase = extra.info.copy(alpha = 1f)
    val voiceHalo = haloFor(voiceBase).copy(alpha = SOUND_RADAR_BLIP_HALO_ALPHA)

    val avatarBase = extra.warn.copy(alpha = 1f)
    val avatarHalo = haloFor(avatarBase).copy(alpha = SOUND_RADAR_BLIP_HALO_ALPHA)

    val objectBase = extra.ok.copy(alpha = 1f)
    val objectHalo = haloFor(objectBase).copy(alpha = SOUND_RADAR_BLIP_HALO_ALPHA)

    val voicePair = SoundRadarColorPair(foreground = voiceBase, halo = voiceHalo)
    val avatarPair = SoundRadarColorPair(foreground = avatarBase, halo = avatarHalo)
    val objectPair = SoundRadarColorPair(foreground = objectBase, halo = objectHalo)
    val voiceMidpointPair = SoundRadarColorPair(
        foreground = guideBase,
        halo = haloFor(guideBase).copy(alpha = SOUND_RADAR_BLIP_HALO_ALPHA),
    )

    return SoundRadarContrastColors(
        guideRingIdle = SoundRadarColorPair(
            foreground = guideBase.copy(alpha = SOUND_RADAR_GUIDE_IDLE_ALPHA),
            halo = guideHalo,
        ),
        guideRingActive = SoundRadarColorPair(
            foreground = guideBase.copy(alpha = SOUND_RADAR_GUIDE_ACTIVE_ALPHA),
            halo = guideHalo,
        ),
        frontCardinalTick = SoundRadarColorPair(
            foreground = guideBase.copy(alpha = SOUND_RADAR_TICK_FRONT_ALPHA),
            halo = guideHalo,
        ),
        sideCardinalTick = SoundRadarColorPair(
            foreground = guideBase.copy(alpha = SOUND_RADAR_TICK_SIDE_ALPHA),
            halo = guideHalo,
        ),
        voiceBlipBase = voicePair,
        avatarSoundBlipBase = avatarPair,
        objectSoundBlipBase = objectPair,
        voiceMidpointMarkerBase = voiceMidpointPair,
        avatarMidpointMarkerBase = avatarPair,
        voiceChevronBase = voicePair,
        avatarChevronBase = avatarPair,
        objectChevronBase = objectPair,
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
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
) {
    if (!visible) return
    val blips by blipsFlow.collectAsState()
    SoundRadarOverlayContent(
        blips = blips,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHudPadH = extraHudPadH,
        extraHudPadTop = extraHudPadTop,
        extraHudPadBottom = extraHudPadBottom,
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
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
) {
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val contrastColors = resolveSoundRadarContrastColors(colorScheme = cs, extra = lp)
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = 8.dp + extraHudPadH,
                end = 8.dp + extraHudPadH + trailingDrawerClearance,
                top = hudTopClearance + extraHudPadTop,
                bottom = hudBottomClearance + extraHudPadBottom,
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
                colors = contrastColors,
            )
        }
    }
}

private fun DrawScope.drawSoundRadarRing(
    blips: List<SoundRadarBlip>,
    colors: SoundRadarContrastColors,
) {
    val center = Offset(size.width * 0.5f, size.height * 0.5f)
    val paddingPx = 14.dp.toPx()
    val radius = (minOf(size.width, size.height) * 0.5f - paddingPx).coerceAtLeast(16f)
    val arcTopLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)

    // Peripheral guide ring with contrasting reticle halo under-stroke
    val guideColors = if (blips.isEmpty()) colors.guideRingIdle else colors.guideRingActive
    val guideStrokePx = 1.25.dp.toPx()
    val guideHaloPadPx = 2.dp.toPx()
    drawCircle(
        color = guideColors.halo,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx + guideHaloPadPx),
    )
    drawCircle(
        color = guideColors.foreground,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx),
    )

    // Cardinal ticks (top tick stronger for front azimuth 0) with contrasting halo under-stroke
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
        val tickColors = if (isFront) colors.frontCardinalTick else colors.sideCardinalTick
        val tickStrokePx = if (isFront) 2.dp.toPx() else 1.25.dp.toPx()
        drawLine(
            color = tickColors.halo,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx + 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tickColors.foreground,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx,
            cap = StrokeCap.Round,
        )
    }

    for (blip in blips) {
        val visual = soundRadarBlipVisualFactor(blip.intensity)
        val centerDeg = soundRadarAzimuthToCanvasDeg(blip.azimuthRad)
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
        val blipColors = colors.blipArc(blip.kind, blip.intensity)
        val startDeg = centerDeg - sweepDeg * 0.5f

        // Contrasting reticle halo under-stroke for legibility over bright or dark 3D scenes
        drawArc(
            color = blipColors.halo,
            startAngle = startDeg - 1.5f,
            sweepAngle = sweepDeg + 3f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = strokePx + 3.dp.toPx(), cap = StrokeCap.Round),
        )

        // Primary directional arc
        drawArc(
            color = blipColors.foreground,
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

        // Distinct shape accent at arc midpoint for colorblind accessibility with contrasting halo
        val markerColors = colors.midpointMarker(blip.kind, blip.intensity)
        if (markerColors != null) {
            when (blip.kind) {
                SoundRadarBlipKind.VOICE -> {
                    val markerRadius = 3.2.dp.toPx()
                    drawCircle(
                        color = markerColors.halo,
                        radius = markerRadius + 1.5.dp.toPx(),
                        center = midPoint,
                    )
                    drawCircle(
                        color = markerColors.foreground,
                        radius = markerRadius,
                        center = midPoint,
                    )
                }

                SoundRadarBlipKind.AVATAR_SOUND -> {
                    val r = 3.5.dp.toPx()
                    val haloR = r + 1.5.dp.toPx()
                    val diamondHalo = Path().apply {
                        moveTo(midPoint.x, midPoint.y - haloR)
                        lineTo(midPoint.x + haloR, midPoint.y)
                        lineTo(midPoint.x, midPoint.y + haloR)
                        lineTo(midPoint.x - haloR, midPoint.y)
                        close()
                    }
                    val diamond = Path().apply {
                        moveTo(midPoint.x, midPoint.y - r)
                        lineTo(midPoint.x + r, midPoint.y)
                        lineTo(midPoint.x, midPoint.y + r)
                        lineTo(midPoint.x - r, midPoint.y)
                        close()
                    }
                    drawPath(path = diamondHalo, color = markerColors.halo)
                    drawPath(path = diamond, color = markerColors.foreground)
                }

                SoundRadarBlipKind.OBJECT_SOUND -> Unit
            }
        }

        // Elevation chevron when vertical offset exceeds 30 degrees with contrasting halo
        if (abs(blip.elevationRad) > SOUND_RADAR_ELEVATION_THRESHOLD_RAD) {
            val chevronColors = colors.elevationChevron(blip.kind, blip.intensity)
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
            val chevronStrokePx = 1.8.dp.toPx()
            drawPath(
                path = chevron,
                color = chevronColors.halo,
                style = Stroke(
                    width = chevronStrokePx + 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawPath(
                path = chevron,
                color = chevronColors.foreground,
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
