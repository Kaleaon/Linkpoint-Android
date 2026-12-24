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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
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
internal const val MAX_SOUND_RADAR_CAPTION_PILLS: Int = 3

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
    val artDecoMetallic = resolveArtDecoMetallicStyle(
        metallic = extra.metallic,
        fallbackAccent = colorScheme.primary,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    val guideHaloOverBlack = ColorContrast.compositeOver(guideHalo, Color.Black)
    val guideHaloOverWhite = ColorContrast.compositeOver(guideHalo, Color.White)
    fun resolveArtDecoOnHalo(tint: Color): Color = ColorContrast.ensureMinContrastAgainstBoth(
        fg = tint,
        bg1 = guideHaloOverBlack,
        bg2 = guideHaloOverWhite,
        minRatio = ColorContrast.WCAG_AA_CHROME,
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

internal enum class SoundRadarPillEdge {
    LEFT,
    RIGHT,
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
): SoundRadarCaptionPillContrastColors {
    val fill = colorScheme.hudOverlaySurface(look)
    val darkBackdrop = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)
    val brightBackdrop = Color(red = 1f, green = 1f, blue = 1f, alpha = 1f)
    fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }
    val bgOverDark = compositeOver(fill, darkBackdrop)
    val bgOverLight = compositeOver(fill, brightBackdrop)
    val borderLive = ColorContrast.ensureMinContrastAgainstBoth(
        fg = extra.info,
        bg1 = bgOverDark,
        bg2 = bgOverLight,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val borderRecent = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outline,
        bg1 = bgOverDark,
        bg2 = bgOverLight,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val speakerText = ColorContrast.ensureMinContrastAgainstBoth(
        fg = extra.info,
        bg1 = bgOverDark,
        bg2 = bgOverLight,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val distanceText = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.onSurfaceVariant,
        bg1 = bgOverDark,
        bg2 = bgOverLight,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val captionText = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.onSurface,
        bg1 = bgOverDark,
        bg2 = bgOverLight,
        minRatio = ColorContrast.WCAG_AA_TEXT,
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
 * Lightweight, strictly touch-passthrough peripheral 3D HUD sound and voice radar ring
 * with optional off-screen directional voice caption pills.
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
) {
    if (!visible) return
    val blips by blipsFlow.collectAsStateWithLifecycle()
    val projectedLabels = projectedWorldLabelsFlow?.collectAsStateWithLifecycle()?.value.orEmpty()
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
) {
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
    val aeroRingBase = remember(cs) { cs.surfaceContainerHigh.copy(alpha = 0.86f) }
    val pillColors = remember(cs, lp, look) { resolveSoundRadarCaptionPillContrastColors(cs, lp, look) }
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
    val speakerStyle = remember(typography) {
        typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    }
    val distanceStyle = remember(typography) {
        typography.labelSmall.copy(fontFeatureSettings = "tnum")
    }
    val captionStyle = remember(typography) {
        typography.bodySmall
    }
    val chevronPath = remember { Path() }
    val pillPath = remember { Path() }

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(
                start = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                end = maxOf(LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH, trailingDrawerClearance),
                top = hudTopClearance,
                bottom = hudBottomClearance,
            )
            .testTag(SOUND_RADAR_OVERLAY_TEST_TAG),
    ) {
        val ringDiameter = computeSoundRadarDiameterDp(
            availableWidth = maxWidth,
            availableHeight = maxHeight,
        )
        if (showRadarRing && ringDiameter > 0.dp) {
            Canvas(
                modifier = Modifier
                    .size(ringDiameter)
                    .testTag(SOUND_RADAR_CANVAS_TEST_TAG),
            ) {
                drawSoundRadarRing(
                    blips = blips,
                    colors = colors,
                    navChrome = pack.navChrome,
                    aeroGlossColors = aeroGlossColors,
                    aeroRingBase = aeroRingBase,
                    glassEnabled = glassEnabled,
                )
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
                    useAeroGloss = pillFrameStyle.useAeroGloss,
                    aeroAccent = pillFrameStyle.aeroAccent,
                    aeroHighlight = pillFrameStyle.aeroHighlight,
                    glassEnabled = glassEnabled,
                )
            }
        }
    }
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
    useAeroGloss: Boolean = false,
    aeroAccent: Color = Color.Unspecified,
    aeroHighlight: Color = Color.Unspecified,
    glassEnabled: Boolean = true,
) {
    if (pills.isEmpty() || size.width <= 0f || size.height <= 0f) return
    val edgeMarginPx = 6.dp.toPx()
    val padHPx = 10.dp.toPx()
    val padVPx = 6.dp.toPx()
    val headerGapPx = 6.dp.toPx()
    val lineGapPx = 3.dp.toPx()
    val pillGapPx = 8.dp.toPx()
    val chevronSizePx = 10.dp.toPx()
    val borderWidthPx = 1.25.dp.toPx()
    val cornerRadiusPx = 12.dp.toPx()
    val chamferCutPx = chamferCutDp.toPx()
    val maxPillWidthPx = minOf(228.dp.toPx(), size.width * 0.44f).coerceAtLeast(112.dp.toPx())
    val maxContentWidthPx = (maxPillWidthPx - padHPx * 2f).roundToInt().coerceAtLeast(64)

    data class MeasuredPill(
        val pill: SoundRadarCaptionPill,
        val widthPx: Float,
        val heightPx: Float,
        val desiredCenterY: Float,
        val speakerLayout: androidx.compose.ui.text.TextLayoutResult,
        val distanceLayout: androidx.compose.ui.text.TextLayoutResult,
        val captionLayout: androidx.compose.ui.text.TextLayoutResult,
    )

    val leftMeasured = ArrayList<MeasuredPill>(pills.size)
    val rightMeasured = ArrayList<MeasuredPill>(pills.size)
    for (pill in pills) {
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
        val desiredCenterY = size.height * (0.5f + azimuthFraction + elevationFraction).coerceIn(0.18f, 0.82f)
        val measured = MeasuredPill(
            pill = pill,
            widthPx = pillW,
            heightPx = pillH,
            desiredCenterY = desiredCenterY,
            speakerLayout = speakerLayout,
            distanceLayout = distanceLayout,
            captionLayout = captionLayout,
        )
        if (pill.edge == SoundRadarPillEdge.LEFT) {
            val _ = leftMeasured.add(measured)
        } else {
            val _ = rightMeasured.add(measured)
        }
    }

    fun layoutAndDrawEdge(items: MutableList<MeasuredPill>, isLeft: Boolean) {
        if (items.isEmpty()) return
        items.sortBy { it.desiredCenterY }
        val minTop = edgeMarginPx
        val maxBottom = (size.height - edgeMarginPx).coerceAtLeast(minTop)
        var cursorTop = minTop
        val placedTops = FloatArray(items.size)
        for (i in items.indices) {
            val item = items[i]
            val idealTop = (item.desiredCenterY - item.heightPx * 0.5f)
                .coerceIn(minTop, (maxBottom - item.heightPx).coerceAtLeast(minTop))
            val top = maxOf(idealTop, cursorTop)
                .coerceAtMost((maxBottom - item.heightPx).coerceAtLeast(minTop))
            placedTops[i] = top
            cursorTop = top + item.heightPx + pillGapPx
        }

        for (i in items.indices) {
            val item = items[i]
            val top = placedTops[i]
            val left = if (isLeft) {
                edgeMarginPx
            } else {
                (size.width - edgeMarginPx - item.widthPx).coerceAtLeast(edgeMarginPx)
            }
            val borderColor = if (item.pill.isLive) colors.borderLive else colors.borderRecent
            val pillTopLeft = Offset(left, top)
            val pillSize = Size(item.widthPx, item.heightPx)
            when (cornerStyle) {
                HudOverlayCornerStyle.CHAMFER -> {
                    buildChamferedRectPath(
                        path = pillPath,
                        left = left,
                        top = top,
                        width = item.widthPx,
                        height = item.heightPx,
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
                    if (useAeroGloss) {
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
                    } else {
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
                left + item.widthPx - padHPx - chevronSizePx * 0.5f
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

    layoutAndDrawEdge(leftMeasured, isLeft = true)
    layoutAndDrawEdge(rightMeasured, isLeft = false)
}

private fun DrawScope.drawSoundRadarRing(
    blips: List<SoundRadarBlip>,
    colors: SoundRadarContrastColors,
    navChrome: NavChrome = NavChrome.BOTTOM_DOCK,
    aeroGlossColors: FrutigerAeroGlossColors? = null,
    aeroRingBase: Color = Color.Transparent,
    glassEnabled: Boolean = true,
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

        NavChrome.FRUTIGER_AERO -> {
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

        NavChrome.LEFT_RAIL -> {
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
