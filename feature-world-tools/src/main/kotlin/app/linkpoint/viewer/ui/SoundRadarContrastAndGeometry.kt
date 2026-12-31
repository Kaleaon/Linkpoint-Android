package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SoundRadarReticleStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

const val MAX_SOUND_RADAR_CAPTION_PILLS: Int = 3

/** Elevation threshold (`30°` in radians) above which vertical offset chevrons are rendered. */
const val SOUND_RADAR_ELEVATION_THRESHOLD_RAD: Float = (PI / 6.0).toFloat()

/** Minimum foreground and halo alpha floors maintaining >= 3.0:1 non-text contrast over any 3D backdrop. */
const val SOUND_RADAR_GUIDE_IDLE_ALPHA: Float = 0.84f
const val SOUND_RADAR_GUIDE_ACTIVE_ALPHA: Float = 0.94f
const val SOUND_RADAR_FRONT_TICK_ALPHA: Float = 1.0f
const val SOUND_RADAR_SIDE_TICK_ALPHA: Float = 0.88f
const val SOUND_RADAR_BLIP_MIN_ALPHA: Float = 0.88f
const val SOUND_RADAR_BLIP_MAX_ALPHA: Float = 1.0f
const val SOUND_RADAR_HALO_ALPHA: Float = 0.94f

/** Resolved corner radius and dashed stroke width for edit-mode safe-lane preview boxes. */
data class SoundRadarEditPreviewLaneStyle(
    val cornerRadius: Dp,
    val strokeWidth: Dp,
)

/**
 * Resolves edit-mode safe-lane preview box geometry from [look]: sharp packs (including Brutalist)
 * use `0.dp` corners while rounded packs keep `10.dp` corners, and dashed stroke width tracks
 * [ResolvedLook.hudOverlayBorderWidth].
 */
fun resolveSoundRadarEditPreviewLaneStyle(look: ResolvedLook): SoundRadarEditPreviewLaneStyle = SoundRadarEditPreviewLaneStyle(
    cornerRadius = if (look.cornerProfile == CornerProfile.SHARP) 0.dp else 10.dp,
    strokeWidth = look.hudOverlayBorderWidth,
)

/** Resolved dual-layer foreground and halo colors for all [SoundRadarOverlay] drawing passes. */
data class SoundRadarContrastColors(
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
fun soundRadarBlipAlpha(intensity: Float): Float {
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
fun resolveSoundRadarContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): SoundRadarContrastColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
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

    val stargatePrimaryBase = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.primary,
        halo = guideHalo,
        minRatio = chromeFloor,
    )
    val stargateSecondaryBase = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.secondary,
        halo = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkPerimeterBase = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.primary,
        halo = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkCardinalTickBase = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.primary,
        halo = guideHalo,
        minRatio = chromeFloor,
    )
    val cyberpunkDiagonalTickBase = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.secondary,
        halo = guideHalo,
        minRatio = chromeFloor,
    )
    val artDecoMetallic = resolveArtDecoMetallicStyle(
        metallic = extra.metallic,
        fallbackAccent = colorScheme.primary,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    fun resolveArtDecoOnHalo(tint: Color): Color = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = tint,
        halo = guideHalo,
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

    val pipBoyMinorTick = resolveTranslucentTickOnHalo(
        base = stargateSecondaryBase,
        halo = guideHalo,
        preferredAlpha = SOUND_RADAR_SIDE_TICK_ALPHA,
        minRatio = chromeFloor,
        highContrast = highContrast,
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
        pipBoyMinorTick = pipBoyMinorTick,
        pipBoyTickHalo = guideHalo,
        cyberpunkPerimeter = cyberpunkPerimeterBase,
        cyberpunkPerimeterHalo = guideHalo,
        cyberpunkCardinalTick = cyberpunkCardinalTickBase,
        cyberpunkDiagonalTick = cyberpunkDiagonalTickBase,
        cyberpunkTickHalo = guideHalo,
        aeroFrontTick = stargatePrimaryBase.copy(alpha = SOUND_RADAR_FRONT_TICK_ALPHA),
        aeroSideTick = stargateSecondaryBase.copy(alpha = if (highContrast) 1f else SOUND_RADAR_SIDE_TICK_ALPHA),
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
 * Resolves a translucent tick color over [halo] so its Porter-Duff SrcOver composite meets
 * [minRatio] against [halo] composited over both `#000000` and `#FFFFFF`.
 *
 * Uses opaque `1.0f` alpha in High Contrast mode. In standard mode, preserves [preferredAlpha]
 * whenever the candidate or an RGB lightness adjustment toward black/white meets [minRatio],
 * raising alpha up to `1.0f` only if RGB clamping alone cannot reach [minRatio].
 */
private fun resolveTranslucentTickOnHalo(
    base: Color,
    halo: Color,
    preferredAlpha: Float,
    minRatio: Double,
    highContrast: Boolean,
): Color {
    val opaqueBase = base.copy(alpha = 1f)
    val requestedAlpha = preferredAlpha.coerceIn(0f, 1f)
    if (highContrast || requestedAlpha >= 1f) {
        return opaqueBase
    }

    val haloOverBlack = ColorContrast.compositeOver(halo, ColorContrast.BLACK)
    val haloOverWhite = ColorContrast.compositeOver(halo, ColorContrast.WHITE)
    fun passes(candidate: Color): Boolean = ColorContrast.contrastRatio(ColorContrast.compositeOver(candidate, haloOverBlack), haloOverBlack) >= minRatio &&
        ColorContrast.contrastRatio(ColorContrast.compositeOver(candidate, haloOverWhite), haloOverWhite) >= minRatio

    val initial = opaqueBase.copy(alpha = requestedAlpha)
    if (passes(initial)) {
        return initial
    }

    fun searchTowardAtAlpha(target: Color, alpha: Float): Color? {
        if (!passes(target.copy(alpha = alpha))) return null
        var lo = 0f
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            val candidate = ColorContrast.blend(opaqueBase, target, mid).copy(alpha = alpha)
            if (passes(candidate)) hi = mid else lo = mid
        }
        return ColorContrast.blend(opaqueBase, target, hi).copy(alpha = alpha)
    }

    val avgLum = (ColorContrast.relativeLuminance(haloOverBlack) + ColorContrast.relativeLuminance(haloOverWhite)) / 2.0
    val preferLight = avgLum < 0.35
    val primaryTarget = if (preferLight) ColorContrast.WHITE else ColorContrast.BLACK
    val fallbackTarget = if (preferLight) ColorContrast.BLACK else ColorContrast.WHITE

    searchTowardAtAlpha(primaryTarget, requestedAlpha)?.let { return it }
    searchTowardAtAlpha(fallbackTarget, requestedAlpha)?.let { return it }

    val whiteMin = minOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, haloOverBlack),
        ColorContrast.contrastRatio(ColorContrast.WHITE, haloOverWhite),
    )
    val blackMin = minOf(
        ColorContrast.contrastRatio(ColorContrast.BLACK, haloOverBlack),
        ColorContrast.contrastRatio(ColorContrast.BLACK, haloOverWhite),
    )
    val anchor = if (whiteMin >= blackMin) ColorContrast.WHITE else ColorContrast.BLACK
    if (passes(anchor)) {
        var lo = requestedAlpha
        var hi = 1f
        repeat(18) {
            val mid = (lo + hi) * 0.5f
            if (passes(anchor.copy(alpha = mid))) hi = mid else lo = mid
        }
        return anchor.copy(alpha = hi)
    }

    return opaqueBase
}

/**
 * Compact directional edge caption pill model for an off-screen speaking avatar.
 */
data class SoundRadarCaptionPill(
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
data class SoundRadarCaptionPillContrastColors(
    val fill: Color,
    val borderLive: Color,
    val borderRecent: Color,
    val speakerText: Color,
    val distanceText: Color,
    val captionText: Color,
    val chevron: Color,
)

fun resolveSoundRadarCaptionPillContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): SoundRadarCaptionPillContrastColors {
    val useFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val useGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS || look.look.card == CardStyle.GLOSS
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
        val aquaPolicy = MacAquaAccessibilityPolicy.from(
            highContrast = highContrast || look.highContrast,
            glassEnabled = glassEnabled,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
        )
        val porcelainHighlight = if (extra.isLight) colorScheme.surfaceContainerLowest else extra.specularHighlight
        val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = aquaPolicy.allowGelSpecular)
        val gel = resolveMacAquaGelStyle(
            containerColor = baseFill,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = aquaPolicy.textFloor,
            allowSpecular = aquaPolicy.allowGelSpecular,
        )
        fill = if (aquaPolicy.forceOpaqueContainer) gel.base.copy(alpha = 1f) else gel.base
        backgrounds = resolveMacAquaPorcelainEnvelope(
            fill = fill,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            specularPeak = gel.specularPeakSurface,
            isLight = extra.isLight,
            glassEnabled = aquaPolicy.allowPorcelainHighlights,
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
fun extractOnScreenVoiceSpeakerIds(
    projectedWorldLabels: List<ProjectedWorldLabel>,
): Set<UUID> {
    var ids: LinkedHashSet<UUID>? = null
    for (label in projectedWorldLabels) {
        if (label.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE) {
            val id = label.avatarFullId ?: continue
            val target = ids ?: LinkedHashSet<UUID>().also { ids = it }
            val _ = target.add(id)
        }
    }
    return ids ?: emptySet()
}

/**
 * Selects up to [maxPills] (capped at [MAX_SOUND_RADAR_CAPTION_PILLS]) off-screen speaking avatars
 * from [blips], suppressing any speaker whose 3D voice bubble is currently visible in
 * [onScreenVoiceSpeakerIds].
 */
fun selectOffScreenVoiceCaptionPills(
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
fun computeSoundRadarBlipCenterPx(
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
fun hitTestSoundRadarBlip(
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
 * Resolves the annular base fill for the Frutiger Aero peripheral sound radar ring, enforcing an
 * opaque `alpha = 1f` fill whenever [FrutigerAeroAccessibilityPolicy.forceOpaqueContainer] is active.
 */
fun resolveSoundRadarAeroRingBase(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    policy: FrutigerAeroAccessibilityPolicy,
): Color {
    val surface = colorScheme.hudOverlaySurface(look, glassEnabled = policy.allowOrbGloss)
    return if (policy.forceOpaqueContainer) surface.copy(alpha = 1f) else surface
}

/**
 * Returns `true` when [SoundRadarOverlay] should render the translucent Frutiger Aero orb gloss
 * band instead of the high-contrast / reduced-effects solid perimeter.
 */
fun shouldDrawSoundRadarAeroOrbGloss(
    navChrome: NavChrome,
    policy: FrutigerAeroAccessibilityPolicy,
): Boolean = LookResolver.radarChromeProfileFor(navChrome).soundRadarReticleStyle == SoundRadarReticleStyle.FRUTIGER_AERO_ORB &&
    policy.allowOrbGloss
