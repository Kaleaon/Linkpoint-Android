package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SoundRadarReticleStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.consumeModalSurfaceTaps
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SOUND_RADAR_OVERLAY_TEST_TAG = "world_sound_radar_overlay"
internal const val SOUND_RADAR_CANVAS_TEST_TAG = "world_sound_radar_canvas"
internal const val SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG = "world_sound_radar_caption_pills_canvas"
internal const val SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG = "world_sound_radar_edit_preview_lanes"
internal const val SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG = "world_sound_radar_quick_mute_popover"
internal const val SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG = "world_sound_radar_quick_mute_dismiss"
internal const val SOUND_RADAR_QUICK_MUTE_SLIDER_TEST_TAG = "world_sound_radar_quick_mute_slider"
internal const val SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG = "world_sound_radar_quick_mute_button"
internal const val SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG = "world_sound_radar_quick_mute_open_mixer"
internal const val SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG = "world_sound_radar_quick_mute_close"
internal const val SOUND_RADAR_BLIP_HIT_TARGET_DP: Float = 48f
internal const val SOUND_RADAR_RING_INSET_DP: Float = 14f
internal const val MAX_SOUND_RADAR_CAPTION_PILLS: Int = 3
internal const val SOUND_RADAR_PILL_EDGE_MARGIN_DP: Float = 6f
internal const val SOUND_RADAR_PILL_MAX_WIDTH_DP: Float = 228f
internal const val SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP: Float = 112f
internal const val SOUND_RADAR_PILL_RING_CLEARANCE_DP: Float = 8f
internal const val SOUND_RADAR_PILL_OBSTACLE_CLEARANCE_DP: Float = 6f
internal const val SOUND_RADAR_PILL_VERTICAL_GAP_DP: Float = 8f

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

/** Resolved corner radius and dashed stroke width for edit-mode safe-lane preview boxes. */
internal data class SoundRadarEditPreviewLaneStyle(
    val cornerRadius: Dp,
    val strokeWidth: Dp,
)

/**
 * Resolves edit-mode safe-lane preview box geometry from [look]: sharp packs (including Brutalist)
 * use `0.dp` corners while rounded packs keep `10.dp` corners, and dashed stroke width tracks
 * [ResolvedLook.hudOverlayBorderWidth].
 */
internal fun resolveSoundRadarEditPreviewLaneStyle(look: ResolvedLook): SoundRadarEditPreviewLaneStyle = SoundRadarEditPreviewLaneStyle(
    cornerRadius = if (look.cornerProfile == CornerProfile.SHARP) 0.dp else 10.dp,
    strokeWidth = look.hudOverlayBorderWidth,
)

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
    val aeroFrontTick: Color = stargatePrimaryChevron,
    val aeroSideTick: Color = stargateSecondaryChevron,
    val aeroTickHalo: Color = stargateChevronHalo,
    val aeroRingRim: Color = stargateSecondaryChevron,
    val artDecoOuterPerimeter: Color = stargatePrimaryChevron,
    val artDecoInnerPerimeter: Color = stargateSecondaryChevron,
    val artDecoPerimeterHalo: Color = stargateChevronHalo,
    val artDecoCardinalTick: Color = stargatePrimaryChevron,
    val artDecoDiagonalTick: Color = stargateSecondaryChevron,
    val artDecoTickHalo: Color = stargateChevronHalo,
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
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): SoundRadarContrastColors {
    val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    fun resolveHalo(foreground: Color): Color = ColorContrast.bestOnColor(
        container = foreground,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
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
        minRatio = chromeFloor,
    )
    val stargateSecondaryBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkPerimeterBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkCardinalTickBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkDiagonalTickBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = guideHalo,
        minRatio = chromeFloor,
    )
    val artDecoMetallic = resolveArtDecoMetallicStyle(
        metallic = extra.metallic,
        fallbackAccent = colorScheme.primary,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    val guideHaloOverBlack = ColorContrast.compositeOver(guideHalo, ColorContrast.BLACK)
    val guideHaloOverWhite = ColorContrast.compositeOver(guideHalo, ColorContrast.WHITE)
    fun resolveArtDecoOnHalo(tint: Color): Color = ColorContrast.ensureMinContrastAgainstBoth(
        fg = tint,
        bg1 = guideHaloOverBlack,
        bg2 = guideHaloOverWhite,
        minRatio = chromeFloor,
    )
    val artDecoHighlightBase = if (artDecoMetallic.useGradient && artDecoMetallic.gradientStops.size >= 3) {
        artDecoMetallic.gradientStops[2]
    } else {
        artDecoMetallic.solidColor
    }
    val artDecoOuterPerimeterBase = resolveArtDecoOnHalo(artDecoMetallic.solidColor)
    val artDecoInnerPerimeterBase = resolveArtDecoOnHalo(
        ColorContrast.compositeOver(artDecoMetallic.subtleColor, guideHalo.copy(alpha = 1f)),
    )
    val artDecoCardinalTickBase = resolveArtDecoOnHalo(artDecoHighlightBase)
    val artDecoDiagonalTickBase = resolveArtDecoOnHalo(colorScheme.secondary)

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
        aeroFrontTick = stargatePrimaryBase.copy(alpha = SOUND_RADAR_FRONT_TICK_ALPHA),
        aeroSideTick = stargateSecondaryBase.copy(alpha = SOUND_RADAR_SIDE_TICK_ALPHA),
        aeroTickHalo = guideHalo,
        aeroRingRim = stargateSecondaryBase,
        artDecoOuterPerimeter = artDecoOuterPerimeterBase,
        artDecoInnerPerimeter = artDecoInnerPerimeterBase,
        artDecoPerimeterHalo = guideHalo,
        artDecoCardinalTick = artDecoCardinalTickBase,
        artDecoDiagonalTick = artDecoDiagonalTickBase,
        artDecoTickHalo = guideHalo,
    )
}

/**
 * Pure-layout calculation of the peripheral radar ring diameter inside the HUD-cleared safe box.
 * Ensures the ring never collides with top/bottom HUD chrome, safe insets, or side drawers.
 */
internal fun computeSoundRadarDiameterDp(
    availableWidth: Dp,
    availableHeight: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val limiting = minOf(availableWidth, availableHeight)
    val maxAllowed = (limiting - 16.dp).coerceAtLeast(0.dp)
    if (maxAllowed <= 0.dp) return 0.dp
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val target = limiting * 0.68f * clampedScale
    return target.coerceIn(112.dp * clampedScale, 288.dp * clampedScale).coerceAtMost(maxAllowed)
}

/**
 * Converts listener-relative [azimuthRad] (`0` = front, `+PI/2` = right, `-PI/2` = left, `±PI` = back)
 * into Compose `Canvas.drawArc` degrees (`-90°` = 12 o'clock / top, `0°` = 3 o'clock / right).
 */
internal fun soundRadarAzimuthToCanvasDeg(azimuthRad: Float): Float = Math.toDegrees(azimuthRad.toDouble()).toFloat() - 90f

internal enum class SoundRadarPillEdge {
    LEFT,
    RIGHT,
}

/** Inclusive vertical interval `[topDp, bottomDp]` in dp coordinates local to the radar overlay canvas. */
internal data class SoundRadarVerticalInterval(
    val topDp: Float,
    val bottomDp: Float,
) {
    val heightDp: Float get() = (bottomDp - topDp).coerceAtLeast(0f)
}

/**
 * Resolved obstacle-aware layout geometry for [SoundRadarOverlay] in local overlay dp coordinates
 * (`[0, overlayWidthDp] x [0, overlayHeightDp]`).
 */
internal data class SoundRadarObstacleAwareLayout(
    val ringTopInsetDp: Float,
    val ringBottomInsetDp: Float,
    val ringStartInsetDp: Float,
    val ringEndInsetDp: Float,
    val ringDiameterDp: Float,
    val ringBoundsLocal: HudRect?,
    val leftEdgeMaxPillWidthDp: Float,
    val rightEdgeMaxPillWidthDp: Float,
    val leftEdgeSafeIntervals: List<SoundRadarVerticalInterval>,
    val rightEdgeSafeIntervals: List<SoundRadarVerticalInterval>,
)

/** Input pill measurement in dp for pure-Kotlin vertical lane placement. */
internal data class SoundRadarPillLayoutRequest(
    val index: Int,
    val widthDp: Float,
    val heightDp: Float,
    val desiredCenterYDp: Float,
)

/** Resolved placement of a pill in local overlay dp coordinates. */
internal data class SoundRadarPlacedPill(
    val index: Int,
    val boundsLocal: HudRect,
)

/**
 * Computes safe vertical edge intervals, per-edge unobstructed pill width caps, and center radar
 * ring insets from active HUD [obstacleRects] (in viewport dp coordinates).
 *
 * When [obstacleRects] is empty, all center ring insets are `0f`, preserving the exact default
 * radar ring geometry.
 */
internal fun computeSoundRadarObstacleAwareLayout(
    overlayWidthDp: Float,
    overlayHeightDp: Float,
    overlayOriginXdp: Float,
    overlayOriginYdp: Float,
    showRadarRing: Boolean,
    obstacleRects: List<HudRect>,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    edgeMarginDp: Float = SOUND_RADAR_PILL_EDGE_MARGIN_DP,
    maxPillWidthDp: Float = SOUND_RADAR_PILL_MAX_WIDTH_DP,
    minReadablePillWidthDp: Float = SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP,
    ringClearanceDp: Float = SOUND_RADAR_PILL_RING_CLEARANCE_DP,
    obstacleClearanceDp: Float = SOUND_RADAR_PILL_OBSTACLE_CLEARANCE_DP,
): SoundRadarObstacleAwareLayout {
    if (
        !overlayWidthDp.isFinite() ||
        !overlayHeightDp.isFinite() ||
        overlayWidthDp <= 0f ||
        overlayHeightDp <= 0f
    ) {
        return SoundRadarObstacleAwareLayout(
            ringTopInsetDp = 0f,
            ringBottomInsetDp = 0f,
            ringStartInsetDp = 0f,
            ringEndInsetDp = 0f,
            ringDiameterDp = 0f,
            ringBoundsLocal = null,
            leftEdgeMaxPillWidthDp = 0f,
            rightEdgeMaxPillWidthDp = 0f,
            leftEdgeSafeIntervals = emptyList(),
            rightEdgeSafeIntervals = emptyList(),
        )
    }

    val localObstacles = ArrayList<HudRect>(obstacleRects.size)
    for (rect in obstacleRects) {
        if (
            !rect.left.isFinite() ||
            !rect.top.isFinite() ||
            !rect.right.isFinite() ||
            !rect.bottom.isFinite()
        ) {
            continue
        }
        val left = (rect.left - overlayOriginXdp).coerceIn(0f, overlayWidthDp)
        val top = (rect.top - overlayOriginYdp).coerceIn(0f, overlayHeightDp)
        val right = (rect.right - overlayOriginXdp).coerceIn(0f, overlayWidthDp)
        val bottom = (rect.bottom - overlayOriginYdp).coerceIn(0f, overlayHeightDp)
        if (right > left && bottom > top) {
            val _ = localObstacles.add(HudRect(left = left, top = top, right = right, bottom = bottom))
        }
    }

    var ringTopInset = 0f
    var ringBottomInset = 0f
    val centerBandLeft = overlayWidthDp * 0.35f
    val centerBandRight = overlayWidthDp * 0.65f
    for (obs in localObstacles) {
        if (obs.left < centerBandRight && obs.right > centerBandLeft) {
            if (obs.top <= 8f && obs.bottom < overlayHeightDp * 0.55f) {
                ringTopInset = maxOf(ringTopInset, (obs.bottom + 4f).coerceAtMost(overlayHeightDp))
            } else if (obs.bottom >= overlayHeightDp - 8f && obs.top > overlayHeightDp * 0.45f) {
                ringBottomInset = maxOf(ringBottomInset, (overlayHeightDp - obs.top + 4f).coerceAtMost(overlayHeightDp))
            }
        }
    }
    if (ringTopInset + ringBottomInset > overlayHeightDp) {
        val scale = overlayHeightDp / (ringTopInset + ringBottomInset)
        ringTopInset *= scale
        ringBottomInset *= scale
    }

    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val ringAvailW = overlayWidthDp
    val ringAvailH = (overlayHeightDp - ringTopInset - ringBottomInset).coerceAtLeast(0f)
    val ringDiameter = if (showRadarRing) {
        computeSoundRadarDiameterDp(
            availableWidth = ringAvailW.dp,
            availableHeight = ringAvailH.dp,
            scale = clampedScale,
        ).value
    } else {
        0f
    }
    val ringBoundsLocal = if (showRadarRing && ringDiameter > 0f) {
        val ringCenterX = ringAvailW * 0.5f
        val ringCenterY = ringTopInset + ringAvailH * 0.5f
        val radius = ringDiameter * 0.5f
        HudRect(
            left = (ringCenterX - radius).coerceIn(0f, overlayWidthDp),
            top = (ringCenterY - radius).coerceIn(0f, overlayHeightDp),
            right = (ringCenterX + radius).coerceIn(0f, overlayWidthDp),
            bottom = (ringCenterY + radius).coerceIn(0f, overlayHeightDp),
        )
    } else {
        null
    }

    val baseMaxWidth = minOf(maxPillWidthDp * clampedScale, overlayWidthDp * 0.44f)

    fun solveEdge(isLeft: Boolean): Pair<Float, List<SoundRadarVerticalInterval>> {
        val minTop = edgeMarginDp.coerceIn(0f, overlayHeightDp)
        val maxBottom = (overlayHeightDp - edgeMarginDp).coerceIn(minTop, overlayHeightDp)
        if (maxBottom <= minTop || baseMaxWidth < minReadablePillWidthDp) {
            return 0f to emptyList()
        }

        val spaceToRing = if (ringBoundsLocal != null) {
            if (isLeft) {
                ringBoundsLocal.left - edgeMarginDp - ringClearanceDp
            } else {
                (overlayWidthDp - edgeMarginDp) - (ringBoundsLocal.right + ringClearanceDp)
            }
        } else {
            Float.POSITIVE_INFINITY
        }

        val excludeRingVertically: Boolean
        val effectiveMaxWidth: Float
        if (ringBoundsLocal != null && spaceToRing < minReadablePillWidthDp) {
            excludeRingVertically = true
            effectiveMaxWidth = baseMaxWidth
        } else {
            excludeRingVertically = false
            effectiveMaxWidth = minOf(baseMaxWidth, spaceToRing)
        }

        if (effectiveMaxWidth < minReadablePillWidthDp) {
            return 0f to emptyList()
        }

        val laneLeft = if (isLeft) {
            edgeMarginDp
        } else {
            (overlayWidthDp - edgeMarginDp - effectiveMaxWidth).coerceAtLeast(edgeMarginDp)
        }
        val laneRight = if (isLeft) {
            (edgeMarginDp + effectiveMaxWidth).coerceAtMost(overlayWidthDp - edgeMarginDp)
        } else {
            (overlayWidthDp - edgeMarginDp).coerceAtLeast(laneLeft)
        }

        val blocked = ArrayList<SoundRadarVerticalInterval>(localObstacles.size + 1)
        for (obs in localObstacles) {
            val overlapsHorizontally = obs.left < (laneRight + obstacleClearanceDp) &&
                obs.right > (laneLeft - obstacleClearanceDp)
            if (!overlapsHorizontally) continue
            val blockTop = (obs.top - obstacleClearanceDp).coerceIn(minTop, maxBottom)
            val blockBottom = (obs.bottom + obstacleClearanceDp).coerceIn(minTop, maxBottom)
            if (blockBottom > blockTop) {
                val _ = blocked.add(SoundRadarVerticalInterval(topDp = blockTop, bottomDp = blockBottom))
            }
        }
        if (excludeRingVertically && ringBoundsLocal != null) {
            val blockTop = (ringBoundsLocal.top - ringClearanceDp).coerceIn(minTop, maxBottom)
            val blockBottom = (ringBoundsLocal.bottom + ringClearanceDp).coerceIn(minTop, maxBottom)
            if (blockBottom > blockTop) {
                val _ = blocked.add(SoundRadarVerticalInterval(topDp = blockTop, bottomDp = blockBottom))
            }
        }

        if (blocked.isEmpty()) {
            return effectiveMaxWidth to listOf(SoundRadarVerticalInterval(topDp = minTop, bottomDp = maxBottom))
        }

        blocked.sortBy { it.topDp }
        val merged = ArrayList<SoundRadarVerticalInterval>(blocked.size)
        var curTop = blocked[0].topDp
        var curBottom = blocked[0].bottomDp
        for (i in 1 until blocked.size) {
            val next = blocked[i]
            if (next.topDp <= curBottom) {
                curBottom = maxOf(curBottom, next.bottomDp)
            } else {
                val _ = merged.add(SoundRadarVerticalInterval(topDp = curTop, bottomDp = curBottom))
                curTop = next.topDp
                curBottom = next.bottomDp
            }
        }
        val _ = merged.add(SoundRadarVerticalInterval(topDp = curTop, bottomDp = curBottom))

        val safe = ArrayList<SoundRadarVerticalInterval>(merged.size + 1)
        var cursor = minTop
        for (block in merged) {
            if (block.topDp > cursor) {
                val _ = safe.add(SoundRadarVerticalInterval(topDp = cursor, bottomDp = block.topDp))
            }
            cursor = maxOf(cursor, block.bottomDp)
        }
        if (cursor < maxBottom) {
            val _ = safe.add(SoundRadarVerticalInterval(topDp = cursor, bottomDp = maxBottom))
        }
        return effectiveMaxWidth to safe
    }

    val (leftMaxW, leftSafe) = solveEdge(isLeft = true)
    val (rightMaxW, rightSafe) = solveEdge(isLeft = false)
    return SoundRadarObstacleAwareLayout(
        ringTopInsetDp = ringTopInset,
        ringBottomInsetDp = ringBottomInset,
        ringStartInsetDp = 0f,
        ringEndInsetDp = 0f,
        ringDiameterDp = ringDiameter,
        ringBoundsLocal = ringBoundsLocal,
        leftEdgeMaxPillWidthDp = leftMaxW,
        rightEdgeMaxPillWidthDp = rightMaxW,
        leftEdgeSafeIntervals = leftSafe,
        rightEdgeSafeIntervals = rightSafe,
    )
}

/**
 * Places edge caption pills in priority order inside [safeIntervals] without overlapping any
 * obstacle or sibling pill. Lowest-priority overflow pills that cannot fit into any remaining
 * collision-free vertical interval are dropped gracefully.
 */
internal fun placeSoundRadarEdgePills(
    requests: List<SoundRadarPillLayoutRequest>,
    safeIntervals: List<SoundRadarVerticalInterval>,
    isLeft: Boolean,
    overlayWidthDp: Float,
    edgeMarginDp: Float = SOUND_RADAR_PILL_EDGE_MARGIN_DP,
    pillGapDp: Float = SOUND_RADAR_PILL_VERTICAL_GAP_DP,
): List<SoundRadarPlacedPill> {
    if (requests.isEmpty() || safeIntervals.isEmpty() || overlayWidthDp <= 0f) return emptyList()
    val available = ArrayList<SoundRadarVerticalInterval>(safeIntervals.size + requests.size)
    for (iv in safeIntervals) {
        if (iv.heightDp > 0f) {
            val _ = available.add(iv)
        }
    }
    if (available.isEmpty()) return emptyList()

    val placed = ArrayList<SoundRadarPlacedPill>(requests.size)
    for (req in requests) {
        if (req.widthDp <= 0f || req.heightDp <= 0f) continue
        var bestIntervalIdx = -1
        var bestTop = 0f
        var bestDistance = Float.POSITIVE_INFINITY
        for (i in available.indices) {
            val iv = available[i]
            if (iv.heightDp < req.heightDp) continue
            val maxLegalTop = (iv.bottomDp - req.heightDp).coerceAtLeast(iv.topDp)
            val candidateTop = (req.desiredCenterYDp - req.heightDp * 0.5f).coerceIn(iv.topDp, maxLegalTop)
            val dist = abs((candidateTop + req.heightDp * 0.5f) - req.desiredCenterYDp)
            if (dist < bestDistance) {
                bestDistance = dist
                bestIntervalIdx = i
                bestTop = candidateTop
            }
        }
        if (bestIntervalIdx < 0) {
            continue
        }

        val chosen = available.removeAt(bestIntervalIdx)
        val placedBottom = bestTop + req.heightDp
        val topRemainingEnd = bestTop - pillGapDp
        if (topRemainingEnd > chosen.topDp) {
            val _ = available.add(SoundRadarVerticalInterval(topDp = chosen.topDp, bottomDp = topRemainingEnd))
        }
        val bottomRemainingStart = placedBottom + pillGapDp
        if (bottomRemainingStart < chosen.bottomDp) {
            val _ = available.add(SoundRadarVerticalInterval(topDp = bottomRemainingStart, bottomDp = chosen.bottomDp))
        }

        val left = if (isLeft) {
            edgeMarginDp
        } else {
            (overlayWidthDp - edgeMarginDp - req.widthDp).coerceAtLeast(edgeMarginDp)
        }
        val _ = placed.add(
            SoundRadarPlacedPill(
                index = req.index,
                boundsLocal = HudRect(
                    left = left,
                    top = bestTop,
                    right = left + req.widthDp,
                    bottom = placedBottom,
                ),
            ),
        )
    }
    return placed
}

/**
 * Compact directional edge caption pill model for an off-screen speaking avatar.
 */
internal data class SoundRadarCaptionPill(
    val speakerId: UUID,
    val speakerName: String,
    val distanceMeters: Float,
    val captionText: String,
    val azimuthRad: Float,
    val elevationRad: Float,
    val intensity: Float,
    val isLive: Boolean,
    val edge: SoundRadarPillEdge,
)

/**
 * Resolved WCAG 2.1 AA contrast colors for off-screen voice caption pills rendered on [SoundRadarOverlay].
 */
internal data class SoundRadarCaptionPillContrastColors(
    val fill: Color,
    val borderLive: Color,
    val borderRecent: Color,
    val speakerText: Color,
    val distanceText: Color,
    val captionText: Color,
    val chevron: Color,
)

internal fun resolveSoundRadarCaptionPillContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): SoundRadarCaptionPillContrastColors {
    val useFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val useGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
    val chromeFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
    val fill: Color
    val backgrounds: List<Color>
    val recentBorderBase: Color
    val captionTextBase: Color
    if (useFrosted) {
        val tokens = resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.hudOverlaySurface(look, glassEnabled = true),
            look = look,
            colorScheme = colorScheme,
            extraColors = extra,
            glassEnabled = true,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
        fill = tokens.fillTint
        backgrounds = tokens.compositeEnvelope
        recentBorderBase = look.liquidGlassRimBorder
        captionTextBase = look.liquidGlassForeground
    } else if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val porcelainHighlight = if (extra.isLight) colorScheme.surfaceContainerLowest else extra.specularHighlight
        val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled)
        val gel = resolveMacAquaGelStyle(
            containerColor = baseFill,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = ColorContrast.WCAG_AA_TEXT,
        )
        fill = if (glassEnabled) gel.base else gel.base.copy(alpha = 1f)
        backgrounds = resolveMacAquaPorcelainEnvelope(
            fill = fill,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            specularPeak = gel.specularPeakSurface,
            isLight = extra.isLight,
            glassEnabled = glassEnabled,
        )
        recentBorderBase = colorScheme.outline
        captionTextBase = colorScheme.onSurface
    } else {
        val rawFill = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled)
        val glossHighlight = if (useGloss) ColorContrast.specularHighlightFor(colorScheme, extra) else null
        fill = if (useGloss && highContrast && glossHighlight != null) {
            shiftHighContrastCaptionGlossFill(rawFill, glossHighlight)
        } else {
            rawFill
        }
        val baseBackgrounds = if (fill.alpha >= 1f) {
            listOf(fill.copy(alpha = 1f))
        } else {
            listOf(
                ColorContrast.compositeOver(fill, ColorContrast.BLACK),
                ColorContrast.compositeOver(fill, ColorContrast.WHITE),
            )
        }
        backgrounds = if (useGloss && glossHighlight != null) {
            val glossed = ColorContrast.aeroGlossCompositedSurface(
                base = fill,
                highlight = glossHighlight,
            )
            baseBackgrounds + listOf(fill.copy(alpha = 1f), glossed)
        } else {
            baseBackgrounds
        }
        recentBorderBase = colorScheme.outline
        captionTextBase = colorScheme.onSurface
    }
    val borderLive = ColorContrast.ensureMinContrastAgainstAll(
        fg = extra.info,
        backgrounds = backgrounds,
        minRatio = chromeFloor,
    )
    val borderRecent = ColorContrast.ensureMinContrastAgainstAll(
        fg = recentBorderBase,
        backgrounds = backgrounds,
        minRatio = chromeFloor,
    )
    val speakerText = ColorContrast.ensureMinContrastAgainstAll(
        fg = extra.info,
        backgrounds = backgrounds,
        minRatio = textFloor,
    )
    val distanceText = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.onSurfaceVariant,
        backgrounds = backgrounds,
        minRatio = textFloor,
    )
    val captionText = ColorContrast.ensureMinContrastAgainstAll(
        fg = captionTextBase,
        backgrounds = backgrounds,
        minRatio = textFloor,
    )
    return SoundRadarCaptionPillContrastColors(
        fill = fill,
        borderLive = borderLive,
        borderRecent = borderRecent,
        speakerText = speakerText,
        distanceText = distanceText,
        captionText = captionText,
        chevron = borderLive,
    )
}

private fun shiftHighContrastCaptionGlossFill(
    fill: Color,
    highlight: Color,
): Color {
    fun backgroundsFor(candidate: Color): List<Color> {
        val opaque = candidate.copy(alpha = 1f)
        val glossed = ColorContrast.aeroGlossCompositedSurface(opaque, highlight)
        return if (candidate.alpha >= 1f) {
            listOf(opaque, glossed)
        } else {
            listOf(
                opaque,
                glossed,
                ColorContrast.compositeOver(candidate, ColorContrast.BLACK),
                ColorContrast.compositeOver(candidate, ColorContrast.WHITE),
            )
        }
    }
    val initialBgs = backgroundsFor(fill)
    val whiteMin = initialBgs.minOf { ColorContrast.contrastRatio(ColorContrast.WHITE, it) }
    val blackMin = initialBgs.minOf { ColorContrast.contrastRatio(ColorContrast.BLACK, it) }
    if (maxOf(whiteMin, blackMin) >= 7.0) return fill
    val opaque = fill.copy(alpha = 1f)
    val endpoint = if (whiteMin >= blackMin) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = ColorContrast.blend(opaque, away, mid).copy(alpha = fill.alpha)
        val minRatio = backgroundsFor(candidate).minOf { ColorContrast.contrastRatio(endpoint, it) }
        if (minRatio >= 7.0) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi).copy(alpha = fill.alpha)
}

/**
 * Extracts the set of avatar UUIDs currently rendered as visible on-screen 3D voice bubbles
 * so [SoundRadarOverlay] suppresses duplicate off-screen edge pills for those speakers.
 */
internal fun extractOnScreenVoiceSpeakerIds(
    projectedWorldLabels: List<ProjectedWorldLabel>,
): Set<UUID> {
    if (projectedWorldLabels.isEmpty()) return emptySet()
    val ids = LinkedHashSet<UUID>()
    for (label in projectedWorldLabels) {
        if (label.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE) {
            val id = label.avatarFullId ?: continue
            val _ = ids.add(id)
        }
    }
    return ids
}

/**
 * Selects up to [maxPills] (capped at [MAX_SOUND_RADAR_CAPTION_PILLS]) off-screen speaking avatars
 * from [blips], suppressing any speaker whose 3D voice bubble is currently visible in
 * [onScreenVoiceSpeakerIds].
 */
internal fun selectOffScreenVoiceCaptionPills(
    blips: List<SoundRadarBlip>,
    onScreenVoiceSpeakerIds: Set<UUID>,
    allowSpeakerNames: Boolean,
    allowVoiceCaptions: Boolean,
    redactedSpeakerLabel: String,
    maxPills: Int = MAX_SOUND_RADAR_CAPTION_PILLS,
): List<SoundRadarCaptionPill> {
    if (!allowVoiceCaptions || blips.isEmpty() || maxPills <= 0) return emptyList()
    val cap = maxPills.coerceAtMost(MAX_SOUND_RADAR_CAPTION_PILLS)
    val candidates = ArrayList<SoundRadarBlip>(blips.size)
    for (blip in blips) {
        if (blip.kind != SoundRadarBlipKind.VOICE) continue
        val sourceId = blip.sourceId ?: continue
        val caption = blip.captionText?.trim().orEmpty()
        if (caption.isEmpty()) continue
        if (sourceId in onScreenVoiceSpeakerIds) continue
        val _ = candidates.add(blip)
    }
    if (candidates.isEmpty()) return emptyList()
    candidates.sortWith(
        compareByDescending<SoundRadarBlip> { it.captionIsLive }
            .thenByDescending { it.intensity }
            .thenByDescending { it.captionTimestampMs }
            .thenBy { it.distanceMeters },
    )
    return candidates.take(cap).mapNotNull { blip ->
        val speakerId = blip.sourceId ?: return@mapNotNull null
        val resolvedName = if (allowSpeakerNames && !blip.label.isNullOrBlank()) {
            blip.label.trim()
        } else {
            redactedSpeakerLabel
        }
        val edge = if (blip.azimuthRad < 0f) SoundRadarPillEdge.LEFT else SoundRadarPillEdge.RIGHT
        SoundRadarCaptionPill(
            speakerId = speakerId,
            speakerName = resolvedName,
            distanceMeters = blip.distanceMeters.coerceAtLeast(0f),
            captionText = blip.captionText.orEmpty().trim(),
            azimuthRad = blip.azimuthRad,
            elevationRad = blip.elevationRad,
            intensity = blip.intensity.coerceIn(0f, 1f),
            isLive = blip.captionIsLive,
            edge = edge,
        )
    }
}

/**
 * Computes the ring-local pixel center of a directional radar blip for [azimuthRad] on a ring
 * centered at [ringCenter] with radius [ringRadiusPx].
 */
internal fun computeSoundRadarBlipCenterPx(
    azimuthRad: Float,
    ringCenter: Offset,
    ringRadiusPx: Float,
): Offset {
    val centerDeg = soundRadarAzimuthToCanvasDeg(azimuthRad)
    val midRad = Math.toRadians(centerDeg.toDouble())
    return Offset(
        x = ringCenter.x + cos(midRad).toFloat() * ringRadiusPx,
        y = ringCenter.y + sin(midRad).toFloat() * ringRadiusPx,
    )
}

/**
 * Pure hit-testing helper for [SoundRadarOverlayContent]: returns the closest interactive 3D sound
 * blip within [hitRadiusPx] of [tapOffset] (breaking distance ties by higher [SoundRadarBlip.intensity]),
 * or `null` when the tap misses all interactive blips so touches pass through to the 3D viewport.
 */
internal fun hitTestSoundRadarBlip(
    tapOffset: Offset,
    blips: List<SoundRadarBlip>,
    ringCenter: Offset,
    ringRadiusPx: Float,
    hitRadiusPx: Float,
): SoundRadarBlip? {
    if (blips.isEmpty() || ringRadiusPx <= 0f || hitRadiusPx <= 0f) return null
    val maxDistSq = hitRadiusPx * hitRadiusPx
    var bestBlip: SoundRadarBlip? = null
    var bestDistSq = Float.POSITIVE_INFINITY
    for (blip in blips) {
        if (blip.kind == SoundRadarBlipKind.VOICE) continue
        if (blip.mixerSourceKey == null && blip.sourceId == null) continue
        val center = computeSoundRadarBlipCenterPx(blip.azimuthRad, ringCenter, ringRadiusPx)
        val dx = tapOffset.x - center.x
        val dy = tapOffset.y - center.y
        val distSq = dx * dx + dy * dy
        if (distSq <= maxDistSq) {
            val isCloser = distSq < bestDistSq - 1e-3f
            val isTieLouder = abs(distSq - bestDistSq) <= 1e-3f &&
                (bestBlip == null || blip.intensity > bestBlip.intensity)
            if (isCloser || isTieLouder) {
                bestBlip = blip
                bestDistSq = distSq
            }
        }
    }
    return bestBlip
}

/**
 * Lightweight, touch-passthrough peripheral 3D HUD sound and voice radar ring with optional
 * interactive per-blip quick-mute popover and off-screen directional voice caption pills.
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
    projectedWorldLabelsFlow: StateFlow<List<ProjectedWorldLabel>>? = null,
    showRadarRing: Boolean = true,
    showEdgeVoiceCaptionPills: Boolean = false,
    allowVoiceSpeakerNames: Boolean = true,
    allowVoiceCaptions: Boolean = true,
    obstacleRects: List<HudRect> = emptyList(),
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    editPreviewMode: Boolean = false,
    sourceOverridesFlow: StateFlow<SoundSourceOverrides>? = null,
    onSetSourceGain: ((UUID, Float) -> Unit)? = null,
    onToggleSessionMute: ((UUID) -> Unit)? = null,
    onOpenMixer: (() -> Unit)? = null,
) {
    if (!visible) return
    val blips by blipsFlow.collectAsStateWithLifecycle()
    val projectedLabels = projectedWorldLabelsFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
    val sourceOverrides = sourceOverridesFlow?.collectAsStateWithLifecycle()?.value ?: SoundSourceOverrides()
    val onScreenVoiceSpeakerIds = remember(projectedLabels) {
        extractOnScreenVoiceSpeakerIds(projectedLabels)
    }
    SoundRadarOverlayContent(
        blips = blips,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHudPadH = extraHudPadH,
        trailingDrawerClearance = trailingDrawerClearance,
        onScreenVoiceSpeakerIds = onScreenVoiceSpeakerIds,
        showRadarRing = showRadarRing,
        showEdgeVoiceCaptionPills = showEdgeVoiceCaptionPills,
        allowVoiceSpeakerNames = allowVoiceSpeakerNames,
        allowVoiceCaptions = allowVoiceCaptions,
        obstacleRects = obstacleRects,
        scale = scale,
        editPreviewMode = editPreviewMode,
        sourceOverrides = sourceOverrides,
        onSetSourceGain = onSetSourceGain,
        onToggleSessionMute = onToggleSessionMute,
        onOpenMixer = onOpenMixer,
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
    onScreenVoiceSpeakerIds: Set<UUID> = emptySet(),
    showRadarRing: Boolean = true,
    showEdgeVoiceCaptionPills: Boolean = false,
    allowVoiceSpeakerNames: Boolean = true,
    allowVoiceCaptions: Boolean = true,
    obstacleRects: List<HudRect> = emptyList(),
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    editPreviewMode: Boolean = false,
    sourceOverrides: SoundSourceOverrides = SoundSourceOverrides(),
    onSetSourceGain: ((UUID, Float) -> Unit)? = null,
    onToggleSessionMute: ((UUID) -> Unit)? = null,
    onOpenMixer: (() -> Unit)? = null,
) {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val colors = remember(cs, lp, reducedMotion, highContrast) {
        resolveSoundRadarContrastColors(
            colorScheme = cs,
            extra = lp,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
        )
    }
    val aeroGlossColors = remember(cs, lp) { resolveFrutigerAeroGlossColors(cs, lp) }
    val aeroRingBase = remember(cs, look, glassEnabled) { cs.hudOverlaySurface(look, glassEnabled = glassEnabled) }
    val pillColors = remember(cs, lp, look, glassEnabled, highContrast) {
        resolveSoundRadarCaptionPillContrastColors(
            colorScheme = cs,
            extra = lp,
            look = look,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val pillFrameStyle = remember(pack, look, cs, lp, glassEnabled) {
        resolveViewportHoverTooltipFrameStyle(
            layout = pack,
            look = look,
            colorScheme = cs,
            extraColors = lp,
            glassEnabled = glassEnabled,
        )
    }
    val redactedSpeakerLabel = stringResource(R.string.social_voice_captions_speaker_redacted)
    val captionPills = remember(
        blips,
        onScreenVoiceSpeakerIds,
        showEdgeVoiceCaptionPills,
        allowVoiceSpeakerNames,
        allowVoiceCaptions,
        redactedSpeakerLabel,
    ) {
        if (!showEdgeVoiceCaptionPills) {
            emptyList()
        } else {
            selectOffScreenVoiceCaptionPills(
                blips = blips,
                onScreenVoiceSpeakerIds = onScreenVoiceSpeakerIds,
                allowSpeakerNames = allowVoiceSpeakerNames,
                allowVoiceCaptions = allowVoiceCaptions,
                redactedSpeakerLabel = redactedSpeakerLabel,
            )
        }
    }
    val textMeasurer = rememberTextMeasurer(cacheSize = 24)
    val typography = MaterialTheme.typography
    val speakerStyle = remember(typography, clampedScale) {
        typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = typography.labelSmall.fontSize * clampedScale,
        )
    }
    val distanceStyle = remember(typography, clampedScale) {
        typography.labelSmall.copy(
            fontFeatureSettings = "tnum",
            fontSize = typography.labelSmall.fontSize * clampedScale,
        )
    }
    val captionStyle = remember(typography, clampedScale) {
        typography.bodySmall.copy(
            fontSize = typography.bodySmall.fontSize * clampedScale,
        )
    }
    val chevronPath = remember { Path() }
    val pillPath = remember { Path() }
    val interactiveBlipsEnabled = !editPreviewMode &&
        (onSetSourceGain != null || onToggleSessionMute != null || onOpenMixer != null)
    var selectedBlipSnapshot by remember { mutableStateOf<SoundRadarBlip?>(null) }
    var focusedBlipId by remember { mutableStateOf<String?>(null) }
    var restoreBlipFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val activeSelectedBlip = selectedBlipSnapshot?.let { snapshot ->
        blips.firstOrNull {
            it.id == snapshot.id ||
                (it.mixerSourceKey != null && it.mixerSourceKey == snapshot.mixerSourceKey)
        } ?: snapshot
    }

    // Fixed outer inset (pack-invariant footprint): do not derive from the
    // density-varying textButtonHorizontalPadding button-interior token.
    val startPad = 8.dp + extraHudPadH
    val endPad = maxOf(8.dp + extraHudPadH, trailingDrawerClearance)
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = startPad,
                end = endPad,
                top = hudTopClearance,
                bottom = hudBottomClearance,
            )
            .testTag(SOUND_RADAR_OVERLAY_TEST_TAG),
    ) {
        val obstacleLayout = remember(
            maxWidth,
            maxHeight,
            startPad,
            hudTopClearance,
            showRadarRing,
            obstacleRects,
            clampedScale,
        ) {
            computeSoundRadarObstacleAwareLayout(
                overlayWidthDp = maxWidth.value,
                overlayHeightDp = maxHeight.value,
                overlayOriginXdp = startPad.value,
                overlayOriginYdp = hudTopClearance.value,
                showRadarRing = showRadarRing,
                obstacleRects = obstacleRects,
                scale = clampedScale,
            )
        }
        val ringDiameter = obstacleLayout.ringDiameterDp.dp
        if (showRadarRing && ringDiameter > 0.dp) {
            Box(
                modifier = Modifier
                    .padding(
                        start = obstacleLayout.ringStartInsetDp.dp,
                        end = obstacleLayout.ringEndInsetDp.dp,
                        top = obstacleLayout.ringTopInsetDp.dp,
                        bottom = obstacleLayout.ringBottomInsetDp.dp,
                    )
                    .size(ringDiameter),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(SOUND_RADAR_CANVAS_TEST_TAG),
                ) {
                    drawSoundRadarRing(
                        blips = blips,
                        colors = colors,
                        navChrome = pack.navChrome,
                        aeroGlossColors = aeroGlossColors,
                        aeroRingBase = aeroRingBase,
                        glassEnabled = glassEnabled,
                        selectedBlipId = activeSelectedBlip?.id,
                        focusedBlipId = focusedBlipId,
                    )
                }
                if (interactiveBlipsEnabled) {
                    val ringCenterDp = obstacleLayout.ringDiameterDp * 0.5f
                    val ringRadiusDp = (ringCenterDp - SOUND_RADAR_RING_INSET_DP).coerceAtLeast(16f)
                    val halfTargetDp = SOUND_RADAR_BLIP_HIT_TARGET_DP * 0.5f
                    for (blip in blips) {
                        if (blip.kind == SoundRadarBlipKind.VOICE) continue
                        val sourceKey = blip.mixerSourceKey ?: blip.sourceId ?: continue
                        key(blip.id) {
                            val centerDp = computeSoundRadarBlipCenterPx(
                                azimuthRad = blip.azimuthRad,
                                ringCenter = Offset(ringCenterDp, ringCenterDp),
                                ringRadiusPx = ringRadiusDp,
                            )
                            val distanceText = LocaleFormatters.formatMeters(blip.distanceMeters.coerceAtLeast(0f))
                            val blipContentDesc = stringResource(
                                R.string.world_sound_radar_blip_cd,
                                blip.label,
                                distanceText,
                            )
                            val blipInteractionSource = remember { MutableInteractionSource() }
                            val blipFocusRequester = remember { FocusRequester() }
                            Box(
                                modifier = Modifier
                                    .offset(
                                        x = (centerDp.x - halfTargetDp).dp,
                                        y = (centerDp.y - halfTargetDp).dp,
                                    )
                                    .size(SOUND_RADAR_BLIP_HIT_TARGET_DP.dp)
                                    .focusRequester(blipFocusRequester)
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused) {
                                            focusedBlipId = blip.id
                                        } else if (focusedBlipId == blip.id) {
                                            focusedBlipId = null
                                        }
                                    }
                                    .semantics {
                                        contentDescription = blipContentDesc
                                    }
                                    .linkpointFocusRing(
                                        interactionSource = blipInteractionSource,
                                        shape = LocalLinkpointLook.current.badgeShape,
                                    )
                                    .audioClickable(
                                        interactionSource = blipInteractionSource,
                                        indication = null,
                                        role = Role.Button,
                                        sound = null,
                                    ) {
                                        restoreBlipFocusRequester = blipFocusRequester
                                        selectedBlipSnapshot = blip
                                    }
                                    .testTag("sound_radar_blip_hit_$sourceKey"),
                            )
                        }
                    }
                }
            }
        }
        if (editPreviewMode && maxWidth > 0.dp && maxHeight > 0.dp) {
            val previewLaneStyle = remember(look) { resolveSoundRadarEditPreviewLaneStyle(look) }
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG),
            ) {
                val laneStroke = Stroke(
                    width = previewLaneStyle.strokeWidth.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                )
                val edgeMarginPx = SOUND_RADAR_PILL_EDGE_MARGIN_DP.dp.toPx()
                val laneFill = cs.primary.copy(alpha = 0.08f)
                val laneBorder = colors.guideRingActive.copy(alpha = 0.72f)
                val cornerPx = previewLaneStyle.cornerRadius.toPx()
                val corner = CornerRadius(cornerPx, cornerPx)
                val chamferCutPx = pillFrameStyle.cornerSizeDp.toPx()
                val drawPreviewLane: (Float, Float, Float, Float) -> Unit = { leftPx, topPx, wPx, hPx ->
                    if (pillFrameStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER) {
                        buildChamferedRectPath(
                            path = pillPath,
                            left = leftPx,
                            top = topPx,
                            width = wPx,
                            height = hPx,
                            cutPx = chamferCutPx,
                        )
                        drawPath(path = pillPath, color = laneFill)
                        drawPath(path = pillPath, color = laneBorder, style = laneStroke)
                    } else {
                        val topLeft = Offset(leftPx, topPx)
                        val rectSize = Size(wPx, hPx)
                        drawLaneRoundRect(color = laneFill, topLeft = topLeft, size = rectSize, cornerRadius = corner)
                        drawLaneRoundRect(
                            color = laneBorder,
                            topLeft = topLeft,
                            size = rectSize,
                            cornerRadius = corner,
                            style = laneStroke,
                        )
                    }
                }
                if (obstacleLayout.leftEdgeMaxPillWidthDp >= SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) {
                    val wPx = obstacleLayout.leftEdgeMaxPillWidthDp.dp.toPx()
                    for (interval in obstacleLayout.leftEdgeSafeIntervals) {
                        val hPx = interval.heightDp.dp.toPx()
                        if (hPx < 24.dp.toPx()) continue
                        drawPreviewLane(edgeMarginPx, interval.topDp.dp.toPx(), wPx, hPx)
                    }
                }
                if (obstacleLayout.rightEdgeMaxPillWidthDp >= SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) {
                    val wPx = obstacleLayout.rightEdgeMaxPillWidthDp.dp.toPx()
                    val leftPx = (size.width - edgeMarginPx - wPx).coerceAtLeast(edgeMarginPx)
                    for (interval in obstacleLayout.rightEdgeSafeIntervals) {
                        val hPx = interval.heightDp.dp.toPx()
                        if (hPx < 24.dp.toPx()) continue
                        drawPreviewLane(leftPx, interval.topDp.dp.toPx(), wPx, hPx)
                    }
                }
            }
        }
        if (captionPills.isNotEmpty() && maxWidth > 0.dp && maxHeight > 0.dp) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG),
            ) {
                drawOffScreenVoiceCaptionPills(
                    pills = captionPills,
                    colors = pillColors,
                    textMeasurer = textMeasurer,
                    speakerStyle = speakerStyle,
                    distanceStyle = distanceStyle,
                    captionStyle = captionStyle,
                    chevronPath = chevronPath,
                    pillPath = pillPath,
                    cornerStyle = pillFrameStyle.cornerStyle,
                    chamferCutDp = pillFrameStyle.cornerSizeDp,
                    obstacleLayout = obstacleLayout,
                    scale = clampedScale,
                    useAeroGloss = pillFrameStyle.useAeroGloss,
                    aeroAccent = pillFrameStyle.aeroAccent,
                    aeroHighlight = pillFrameStyle.aeroHighlight,
                    useFrostedGlass = pillFrameStyle.useFrostedGlass,
                    frostedHighlight = pillFrameStyle.frostedHighlight,
                    frostedIsLight = pillFrameStyle.frostedIsLight,
                    useAquaPorcelain = pillFrameStyle.useAquaPorcelain,
                    aquaHighlight = pillFrameStyle.aquaHighlight,
                    aquaShadow = pillFrameStyle.aquaShadow,
                    aquaIsLight = pillFrameStyle.aquaIsLight,
                    glassEnabled = glassEnabled,
                )
            }
        }
        if (activeSelectedBlip != null && interactiveBlipsEnabled) {
            val sourceKey = activeSelectedBlip.mixerSourceKey ?: activeSelectedBlip.sourceId
            if (sourceKey != null) {
                AccessibleModalOverlayHost(
                    paneTitle = activeSelectedBlip.label,
                    onDismiss = { selectedBlipSnapshot = null },
                    scrimColor = Color.Transparent,
                    contentAlignment = Alignment.BottomCenter,
                    scrimTestTag = SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG,
                    restoreFocusRequester = restoreBlipFocusRequester,
                    focusKey = activeSelectedBlip.id,
                ) { headerFocusRequester, dismissOverlay ->
                    SoundRadarQuickMutePopover(
                        blip = activeSelectedBlip,
                        sourceKey = sourceKey,
                        overrides = sourceOverrides,
                        headerFocusRequester = headerFocusRequester,
                        onSetSourceGain = { gain -> onSetSourceGain?.invoke(sourceKey, gain) },
                        onToggleSessionMute = { onToggleSessionMute?.invoke(sourceKey) },
                        onOpenMixer = {
                            if (onOpenMixer != null) {
                                selectedBlipSnapshot = null
                                onOpenMixer()
                            } else {
                                dismissOverlay()
                            }
                        },
                        onDismiss = dismissOverlay,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = startPad,
                                end = startPad,
                                bottom = LocalLinkpointLook.current.densityTokens.listSpacing,
                            )
                            .widthIn(max = 360.dp)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SoundRadarQuickMutePopover(
    blip: SoundRadarBlip,
    sourceKey: UUID,
    overrides: SoundSourceOverrides,
    headerFocusRequester: FocusRequester,
    onSetSourceGain: (Float) -> Unit,
    onToggleSessionMute: () -> Unit,
    onOpenMixer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val performUiAudio = rememberUiAudioPerformer()
    val isMuted = overrides.isMuted(sourceKey)
    val effectiveGain = if (isMuted) 0f else overrides.gainFor(sourceKey).coerceIn(0f, 1f)
    val gainPercent = (effectiveGain * 100f).roundToInt().coerceIn(0, 100)
    val categoryLabel = when (blip.kind) {
        SoundRadarBlipKind.AVATAR_SOUND -> stringResource(R.string.world_sound_explorer_category_avatar)
        SoundRadarBlipKind.OBJECT_SOUND -> stringResource(R.string.world_sound_explorer_category_object)
        SoundRadarBlipKind.VOICE -> stringResource(R.string.world_sound_explorer_category_avatar)
    }
    val modeLabel = if (blip.looping) {
        stringResource(R.string.world_sound_explorer_looping)
    } else {
        stringResource(R.string.world_sound_explorer_one_shot)
    }
    val distanceLabel = LocaleFormatters.formatMeters(blip.distanceMeters.coerceAtLeast(0f))
    val activityLabel = when {
        isMuted -> stringResource(R.string.world_sound_live_mixer_activity_muted)
        blip.intensity >= 0.6f -> stringResource(R.string.world_sound_live_mixer_activity_high)
        blip.intensity >= 0.25f -> stringResource(R.string.world_sound_live_mixer_activity_moderate)
        else -> stringResource(R.string.world_sound_live_mixer_activity_quiet)
    }
    val loudnessLabel = stringResource(R.string.world_sound_live_mixer_loudness_label)
    val sliderContentDesc = stringResource(R.string.world_sound_live_mixer_source_volume_cd, blip.label)
    val sliderStateDesc = if (isMuted) {
        stringResource(R.string.world_sound_live_mixer_muted_badge)
    } else {
        "$gainPercent%"
    }

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        modifier = modifier
            .consumeModalSurfaceTaps()
            .testTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = blip.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                    Text(
                        text = "$categoryLabel · $modeLabel · $distanceLabel",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(48.dp, 48.dp)
                        .testTag(SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.world_sound_radar_popover_close_cd),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = loudnessLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = activityLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isMuted) cs.error else cs.primary,
                    )
                }
                SegmentedMeter(
                    value = if (isMuted) 0f else blip.intensity.coerceIn(0f, 1f) * 100f,
                    min = 0f,
                    max = 100f,
                    segments = 12,
                    isLive = !isMuted,
                    contentDescription = "$loudnessLabel: $activityLabel",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = if (isMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                    contentDescription = null,
                    tint = if (isMuted) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                ThemedSlider(
                    value = effectiveGain,
                    onValueChange = onSetSourceGain,
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = sliderContentDesc
                            stateDescription = sliderStateDesc
                        }
                        .testTag(SOUND_RADAR_QUICK_MUTE_SLIDER_TEST_TAG),
                )
                Text(
                    text = "$gainPercent%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (isMuted) cs.error else cs.onSurface,
                    modifier = Modifier.defaultMinSize(minWidth = 44.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val muteStateDescription = stringResource(
                    if (isMuted) {
                        R.string.world_sound_live_mixer_unmute_session
                    } else {
                        R.string.world_sound_live_mixer_mute_session
                    },
                )
                ThemedButton(
                    onClick = {
                        LinkpointUiAudio.performToggle(performUiAudio, checked = !isMuted)
                        onToggleSessionMute()
                    },
                    variant = if (isMuted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
                    playInteractionSound = false,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { stateDescription = muteStateDescription }
                        .testTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG),
                ) {
                    Icon(
                        imageVector = if (isMuted) LinkpointIcons.Media.VolumeOn else LinkpointIcons.Media.VolumeMuted,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isMuted) {
                            stringResource(R.string.world_sound_live_mixer_unmute_session)
                        } else {
                            stringResource(R.string.world_sound_live_mixer_mute_session)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onOpenMixer,
                    variant = ThemedButtonVariant.OUTLINED,
                    playInteractionSound = false,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG),
                ) {
                    Text(
                        text = stringResource(R.string.world_sound_radar_open_mixer),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = stringResource(R.string.world_sound_radar_popover_hint),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

private fun DrawScope.drawLaneRoundRect(
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerRadius: CornerRadius,
    style: DrawStyle = Fill,
) {
    val path = Path().apply {
        addRoundRect(RoundRect(rect = Rect(topLeft, size), cornerRadius = cornerRadius))
    }
    drawPath(path = path, color = color, style = style)
}

private fun DrawScope.drawOffScreenVoiceCaptionPills(
    pills: List<SoundRadarCaptionPill>,
    colors: SoundRadarCaptionPillContrastColors,
    textMeasurer: TextMeasurer,
    speakerStyle: TextStyle,
    distanceStyle: TextStyle,
    captionStyle: TextStyle,
    chevronPath: Path,
    pillPath: Path,
    cornerStyle: HudOverlayCornerStyle,
    chamferCutDp: Dp,
    obstacleLayout: SoundRadarObstacleAwareLayout,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    useAeroGloss: Boolean = false,
    aeroAccent: Color = Color.Unspecified,
    aeroHighlight: Color = Color.Unspecified,
    useFrostedGlass: Boolean = false,
    frostedHighlight: Color = Color.Unspecified,
    frostedIsLight: Boolean = false,
    useAquaPorcelain: Boolean = false,
    aquaHighlight: Color = Color.Unspecified,
    aquaShadow: Color = Color.Unspecified,
    aquaIsLight: Boolean = false,
    glassEnabled: Boolean = true,
) {
    if (pills.isEmpty() || size.width <= 0f || size.height <= 0f) return
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val padHPx = (10.dp * clampedScale).toPx()
    val padVPx = (6.dp * clampedScale).toPx()
    val headerGapPx = (6.dp * clampedScale).toPx()
    val lineGapPx = (3.dp * clampedScale).toPx()
    val chevronSizePx = (10.dp * clampedScale).toPx()
    val borderWidthPx = 1.25.dp.toPx()
    val cornerRadiusPx = (12.dp * clampedScale).toPx()
    val chamferCutPx = (chamferCutDp * clampedScale).toPx()
    val overlayWidthDp = size.width.toDp().value
    val overlayHeightDp = size.height.toDp().value

    data class MeasuredPill(
        val pill: SoundRadarCaptionPill,
        val widthDp: Float,
        val heightDp: Float,
        val desiredCenterYDp: Float,
        val speakerLayout: androidx.compose.ui.text.TextLayoutResult,
        val distanceLayout: androidx.compose.ui.text.TextLayoutResult,
        val captionLayout: androidx.compose.ui.text.TextLayoutResult,
    )

    fun measurePillForEdge(pill: SoundRadarCaptionPill, maxPillWidthDp: Float): MeasuredPill? {
        if (maxPillWidthDp < SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) return null
        val maxPillWidthPx = maxPillWidthDp.dp.toPx()
        val maxContentWidthPx = (maxPillWidthPx - padHPx * 2f).roundToInt().coerceAtLeast(64)
        val distanceText = "${pill.distanceMeters.roundToInt()}m"
        val distanceLayout = textMeasurer.measure(
            text = AnnotatedString(distanceText),
            style = distanceStyle,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            constraints = Constraints(maxWidth = maxContentWidthPx),
        )
        val speakerMaxWidth = (maxContentWidthPx - distanceLayout.size.width - chevronSizePx - headerGapPx * 2f)
            .roundToInt()
            .coerceAtLeast(32)
        val speakerLayout = textMeasurer.measure(
            text = AnnotatedString(pill.speakerName),
            style = speakerStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = speakerMaxWidth),
        )
        val captionLayout = textMeasurer.measure(
            text = AnnotatedString(pill.captionText),
            style = captionStyle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = maxContentWidthPx),
        )
        val headerW = speakerLayout.size.width.toFloat() +
            headerGapPx +
            distanceLayout.size.width.toFloat() +
            headerGapPx +
            chevronSizePx
        val contentW = maxOf(headerW, captionLayout.size.width.toFloat())
        val headerH = maxOf(
            speakerLayout.size.height.toFloat(),
            distanceLayout.size.height.toFloat(),
            chevronSizePx,
        )
        val pillW = (contentW + padHPx * 2f).coerceAtMost(maxPillWidthPx)
        val pillH = padVPx * 2f + headerH + lineGapPx + captionLayout.size.height.toFloat()
        // Map front/side/back azimuth + vertical elevation into a comfortable vertical anchor.
        val azimuthFraction = ((abs(pill.azimuthRad) / PI.toFloat()).coerceIn(0f, 1f) - 0.5f) * 0.42f
        val elevationFraction = (-sin(pill.elevationRad.toDouble()).toFloat()).coerceIn(-0.4f, 0.4f) * 0.35f
        val desiredCenterYDp = overlayHeightDp * (0.5f + azimuthFraction + elevationFraction).coerceIn(0.18f, 0.82f)
        return MeasuredPill(
            pill = pill,
            widthDp = pillW.toDp().value,
            heightDp = pillH.toDp().value,
            desiredCenterYDp = desiredCenterYDp,
            speakerLayout = speakerLayout,
            distanceLayout = distanceLayout,
            captionLayout = captionLayout,
        )
    }

    val leftMeasured = ArrayList<MeasuredPill>(pills.size)
    val rightMeasured = ArrayList<MeasuredPill>(pills.size)
    for (pill in pills) {
        if (pill.edge == SoundRadarPillEdge.LEFT) {
            measurePillForEdge(pill, obstacleLayout.leftEdgeMaxPillWidthDp)?.let {
                val _ = leftMeasured.add(it)
            }
        } else {
            measurePillForEdge(pill, obstacleLayout.rightEdgeMaxPillWidthDp)?.let {
                val _ = rightMeasured.add(it)
            }
        }
    }

    fun layoutAndDrawEdge(
        items: List<MeasuredPill>,
        safeIntervals: List<SoundRadarVerticalInterval>,
        isLeft: Boolean,
    ) {
        if (items.isEmpty() || safeIntervals.isEmpty()) return
        val requests = items.mapIndexed { idx, item ->
            SoundRadarPillLayoutRequest(
                index = idx,
                widthDp = item.widthDp,
                heightDp = item.heightDp,
                desiredCenterYDp = item.desiredCenterYDp,
            )
        }
        val placedPills = placeSoundRadarEdgePills(
            requests = requests,
            safeIntervals = safeIntervals,
            isLeft = isLeft,
            overlayWidthDp = overlayWidthDp,
        )

        for (placed in placedPills) {
            val item = items[placed.index]
            val left = placed.boundsLocal.left.dp.toPx()
            val top = placed.boundsLocal.top.dp.toPx()
            val widthPx = placed.boundsLocal.width.dp.toPx()
            val heightPx = placed.boundsLocal.height.dp.toPx()
            val borderColor = if (item.pill.isLive) colors.borderLive else colors.borderRecent
            val pillTopLeft = Offset(left, top)
            val pillSize = Size(widthPx, heightPx)
            when (cornerStyle) {
                HudOverlayCornerStyle.CHAMFER -> {
                    buildChamferedRectPath(
                        path = pillPath,
                        left = left,
                        top = top,
                        width = widthPx,
                        height = heightPx,
                        cutPx = chamferCutPx,
                    )
                    drawPath(path = pillPath, color = colors.fill)
                    drawPath(
                        path = pillPath,
                        color = borderColor,
                        style = Stroke(width = borderWidthPx),
                    )
                }

                HudOverlayCornerStyle.SHARP -> {
                    drawRect(
                        color = colors.fill,
                        topLeft = pillTopLeft,
                        size = pillSize,
                    )
                    drawRect(
                        color = borderColor,
                        topLeft = pillTopLeft,
                        size = pillSize,
                        style = Stroke(width = borderWidthPx),
                    )
                }

                HudOverlayCornerStyle.ROUNDED -> {
                    if (!useAeroGloss && !useFrostedGlass && !useAquaPorcelain) {
                        val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                        drawRoundRect(
                            color = colors.fill,
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = borderColor,
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadius = corner,
                            style = Stroke(width = borderWidthPx),
                        )
                    } else if (useAeroGloss) {
                        drawFrutigerAeroCanvasGloss(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            base = colors.fill,
                            accent = aeroAccent,
                            highlight = aeroHighlight,
                            glassEnabled = glassEnabled,
                            borderColor = borderColor,
                            borderWidthPx = borderWidthPx,
                        )
                    } else if (useFrostedGlass) {
                        drawLiquidGlassCanvasFrame(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            fillTint = colors.fill,
                            highlight = frostedHighlight,
                            borderColor = borderColor,
                            isLight = frostedIsLight,
                            glassEnabled = glassEnabled,
                            borderWidthPx = borderWidthPx,
                        )
                    } else {
                        drawMacAquaPorcelainCanvasFrame(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            fillColor = colors.fill,
                            highlight = aquaHighlight,
                            shadow = aquaShadow,
                            borderColor = borderColor,
                            isLight = aquaIsLight,
                            glassEnabled = glassEnabled,
                            borderWidthPx = borderWidthPx,
                        )
                    }
                }
            }

            val headerTop = top + padVPx
            val headerH = maxOf(
                item.speakerLayout.size.height.toFloat(),
                item.distanceLayout.size.height.toFloat(),
                chevronSizePx,
            )
            val chevronCenterY = headerTop + headerH * 0.5f
            val chevronCenterX = if (isLeft) {
                left + padHPx + chevronSizePx * 0.5f
            } else {
                left + widthPx - padHPx - chevronSizePx * 0.5f
            }
            val dirX = if (isLeft) -1f else 1f
            val halfW = chevronSizePx * 0.36f
            val halfH = chevronSizePx * 0.42f
            chevronPath.reset()
            chevronPath.moveTo(chevronCenterX - dirX * halfW, chevronCenterY - halfH)
            chevronPath.lineTo(chevronCenterX + dirX * halfW, chevronCenterY)
            chevronPath.lineTo(chevronCenterX - dirX * halfW, chevronCenterY + halfH)
            drawPath(
                path = chevronPath,
                color = colors.chevron,
                style = Stroke(
                    width = 1.75.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            val speakerX = if (isLeft) {
                left + padHPx + chevronSizePx + headerGapPx
            } else {
                left + padHPx
            }
            val distanceX = speakerX + item.speakerLayout.size.width.toFloat() + headerGapPx
            drawText(
                textLayoutResult = item.speakerLayout,
                color = colors.speakerText,
                topLeft = Offset(
                    x = speakerX,
                    y = headerTop + (headerH - item.speakerLayout.size.height) * 0.5f,
                ),
            )
            drawText(
                textLayoutResult = item.distanceLayout,
                color = colors.distanceText,
                topLeft = Offset(
                    x = distanceX,
                    y = headerTop + (headerH - item.distanceLayout.size.height) * 0.5f,
                ),
            )
            drawText(
                textLayoutResult = item.captionLayout,
                color = colors.captionText,
                topLeft = Offset(
                    x = left + padHPx,
                    y = headerTop + headerH + lineGapPx,
                ),
            )
        }
    }

    layoutAndDrawEdge(leftMeasured, obstacleLayout.leftEdgeSafeIntervals, isLeft = true)
    layoutAndDrawEdge(rightMeasured, obstacleLayout.rightEdgeSafeIntervals, isLeft = false)
}

private fun DrawScope.drawSoundRadarRing(
    blips: List<SoundRadarBlip>,
    colors: SoundRadarContrastColors,
    navChrome: NavChrome = NavChrome.BOTTOM_DOCK,
    aeroGlossColors: FrutigerAeroGlossColors? = null,
    aeroRingBase: Color = Color.Transparent,
    glassEnabled: Boolean = true,
    selectedBlipId: String? = null,
    focusedBlipId: String? = null,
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
    when (LookResolver.radarChromeProfileFor(navChrome).soundRadarReticleStyle) {
        SoundRadarReticleStyle.STARGATE_CHEVRONS -> {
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

        SoundRadarReticleStyle.PIP_BOY_COMPASS -> {
            drawPipBoyPeripheralCompassReticle(
                center = center,
                radius = radius,
                primaryTickColor = colors.pipBoyCardinalTick,
                secondaryTickColor = colors.pipBoyMinorTick,
                haloColor = colors.pipBoyTickHalo,
                tickHaloPadPx = tickHaloPadPx,
            )
        }

        SoundRadarReticleStyle.CYBERPUNK_OCTAGON -> {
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

        SoundRadarReticleStyle.FRUTIGER_AERO_ORB -> {
            if (aeroGlossColors != null) {
                val bandHalfWidth = 3.5.dp.toPx()
                val outerBandRadius = radius + bandHalfWidth
                val innerBandRadius = (radius - bandHalfWidth).coerceAtLeast(4f)
                drawFrutigerAeroOrbGloss(
                    center = center,
                    radius = outerBandRadius,
                    innerRadius = innerBandRadius,
                    base = aeroRingBase,
                    accent = aeroGlossColors.accent,
                    highlight = aeroGlossColors.highlight,
                    glassEnabled = glassEnabled,
                    borderColor = colors.aeroRingRim,
                    borderWidthPx = guideStrokePx,
                    drawBase = !glassEnabled,
                    drawRim = true,
                    drawOuterRim = true,
                )
            }
            val cardinalAnglesDeg = floatArrayOf(-90f, 0f, 90f, 180f)
            for (deg in cardinalAnglesDeg) {
                val isFront = deg == -90f
                val rad = Math.toRadians(deg.toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val tickInner = (radius - (if (isFront) 6.dp.toPx() else 4.dp.toPx())).coerceAtLeast(4f)
                val tickOuter = radius + (if (isFront) 5.5.dp.toPx() else 3.5.dp.toPx())
                val tickStart = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
                val tickEnd = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
                val tickStrokePx = if (isFront) 2.4.dp.toPx() else 1.6.dp.toPx()
                drawLine(
                    color = colors.aeroTickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isFront) colors.aeroFrontTick else colors.aeroSideTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
                if (isFront) {
                    val beadRadius = 2.dp.toPx()
                    drawCircle(
                        color = colors.aeroTickHalo,
                        radius = beadRadius + 1.25.dp.toPx(),
                        center = tickEnd,
                    )
                    drawCircle(
                        color = colors.aeroFrontTick,
                        radius = beadRadius,
                        center = tickEnd,
                    )
                }
            }
        }

        SoundRadarReticleStyle.ART_DECO_PERIMETER -> {
            drawArtDecoSoundRadarPerimeter(
                center = center,
                radius = radius,
                outerPerimeterColor = colors.artDecoOuterPerimeter,
                innerPerimeterColor = colors.artDecoInnerPerimeter,
                perimeterHaloColor = colors.artDecoPerimeterHalo,
                cardinalTickColor = colors.artDecoCardinalTick,
                diagonalTickColor = colors.artDecoDiagonalTick,
                tickHaloColor = colors.artDecoTickHalo,
                guideHaloPadPx = guideHaloPadPx,
                tickHaloPadPx = tickHaloPadPx,
            )
        }

        SoundRadarReticleStyle.CARDINAL_TICKS -> {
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

        if (focusedBlipId != null && blip.id == focusedBlipId) {
            drawCircle(
                color = haloColor,
                radius = 12.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 4.dp.toPx()),
            )
            drawCircle(
                color = colors.guideRingActive,
                radius = 12.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        if (selectedBlipId != null && blip.id == selectedBlipId) {
            drawCircle(
                color = haloColor,
                radius = 9.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 3.dp.toPx()),
            )
            drawCircle(
                color = baseColor,
                radius = 6.dp.toPx(),
                center = midPoint,
            )
        }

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
