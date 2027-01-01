package app.linkpoint.viewer.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry

/** The extra tokens a palette carries beyond Material's scheme. */
@Immutable
class LinkpointColors(
    val ok: Color,
    val warn: Color,
    val info: Color,
    val sky1: Color,
    val sky2: Color,
    val ground: Color,
    val ground2: Color,
    val badge: Color,
    val onBadge: Color,
    val onOk: Color = Color.Black,
    val onWarn: Color = Color.Black,
    val onInfo: Color = Color.Black,
    val isLight: Boolean = false,
    val overlayScrim: Color = Color.Black,
    val onOverlayScrim: Color = Color.White,
    val specularHighlight: Color = Color.White,
    val trackFill: Color = Color(0xFF0A0D10),
    val trackOutline: Color = Color(0xFF7A8B99),
    val hudScrim: Color = Color(0xFF0A0D10),
    val reticleHalo: Color = Color.Black,
    val mutedTabOnBackground: Color = Color(0xFF9EA8B3),
    val mutedOnSurface: Color = Color(0xFFB5BFC9),
    val metallic: MetallicEffect? = null,
) {
    fun copy(
        ok: Color = this.ok,
        warn: Color = this.warn,
        info: Color = this.info,
        sky1: Color = this.sky1,
        sky2: Color = this.sky2,
        ground: Color = this.ground,
        ground2: Color = this.ground2,
        badge: Color = this.badge,
        onBadge: Color = this.onBadge,
        onOk: Color = this.onOk,
        onWarn: Color = this.onWarn,
        onInfo: Color = this.onInfo,
        isLight: Boolean = this.isLight,
        overlayScrim: Color = this.overlayScrim,
        onOverlayScrim: Color = this.onOverlayScrim,
        specularHighlight: Color = this.specularHighlight,
        trackFill: Color = this.trackFill,
        trackOutline: Color = this.trackOutline,
        hudScrim: Color = this.hudScrim,
        reticleHalo: Color = this.reticleHalo,
        mutedTabOnBackground: Color = this.mutedTabOnBackground,
        mutedOnSurface: Color = this.mutedOnSurface,
        metallic: MetallicEffect? = this.metallic,
    ): LinkpointColors = LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = sky1,
        sky2 = sky2,
        ground = ground,
        ground2 = ground2,
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = isLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = metallic,
    )
}

val LocalLinkpoint = staticCompositionLocalOf {
    LinkpointColors(
        ok = Color.Green,
        warn = Color.Yellow,
        info = Color.Cyan,
        sky1 = Color.Blue,
        sky2 = Color.Blue,
        ground = Color.Gray,
        ground2 = Color.Black,
        badge = Color.Gray,
        onBadge = Color.Black,
    )
}

val LocalLinkpointLayout = staticCompositionLocalOf { LayoutPacks.DEFAULT }

/** Resolved [LpPackGeometry] for the active layout pack, memoized per layout key. */
val LocalLinkpointPackGeometry = staticCompositionLocalOf<LpPackGeometry> {
    LpLayoutModel.geometryFor(LayoutPacks.DEFAULT.key)
}

/** Active Material 3 [ColorScheme] mirrored for `CompositionLocalConsumerModifierNode` readers. */
val LocalLinkpointColorScheme = staticCompositionLocalOf<ColorScheme> { darkColorScheme() }

/** Active Material 3 [Shapes] mirrored for `CompositionLocalConsumerModifierNode` readers. */
val LocalLinkpointShapes = staticCompositionLocalOf<Shapes> { LayoutPacks.shapesFor(LayoutPacks.DEFAULT) }

/** Semantic resolved look tokens for the active palette × layout pack, memoized per pair. */
val LocalLinkpointLook = staticCompositionLocalOf { LookResolver.default() }

/** Resolved density and spacing tokens for the active layout pack, synchronized with [LocalLinkpointLook]. */
val LocalLinkpointDensity = staticCompositionLocalOf { LookResolver.default().densityTokens }

/** Resolved motion tokens for the active layout pack, power/hardware policy, and reduced-motion state. */
val LocalLinkpointMotion = staticCompositionLocalOf { MotionResolver.default() }

/** Typed runtime status of the Pip-Boy CRT scanline & phosphor vignette overlay. */
val LocalCrtStatus = staticCompositionLocalOf { CrtStatus.ON }

/** Whether the optional Pip-Boy CRT scanline & phosphor vignette overlay is active. */
val LocalCrtEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Liquid Glass AGSL refractive shaders, frosted blur, and animated silk-wave effects are enabled. */
val LocalGlassEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Android system high-contrast mode (or an explicit theme override) is active. */
val LocalHighContrastEnabled = staticCompositionLocalOf { false }

/**
 * Whether the current composition subtree is already hosted inside an active frosted glass
 * container (`ThemedDockedSheetSurface`, frosted `ThemedSurface`/`ThemedCard`, or an explicit
 * `themedLiquidGlass` card). Descendant surfaces read this to skip nested `liquidGlassSurface`
 * shader passes and render lightweight tonal inset containers instead.
 *
 * Must only be set to `true` when [LocalGlassEffectsEnabled] is `true` and the host actively
 * applies a frosted glass backdrop.
 */
val LocalFrostedBackdropHost = staticCompositionLocalOf { false }

/**
 * Active frosted glass composite backdrop envelope (`emptyList()` when outside a frosted host).
 *
 * Provided alongside [LocalFrostedBackdropHost] by frosted containers so descendant status badges,
 * cards, and milestone resolvers composite translucent fills against every worst-case backdrop stop
 * rather than only an opaque surface token. Reset to `emptyList()` whenever a subtree resets
 * [LocalFrostedBackdropHost] to `false`.
 */
val LocalFrostedCompositeEnvelope = staticCompositionLocalOf<List<Color>> { emptyList() }

/**
 * Whether the current composition subtree is already hosted inside an active Frutiger Aero
 * gloss container (such as a glossed `ThemedTabRow`). Descendant controls read this to enforce
 * single-pass Aero gloss ownership and render a non-gloss active tint/rim instead of stacking
 * a second `themedAeroGlossControl` pass.
 */
val LocalAeroGlossHost = staticCompositionLocalOf { false }

/**
 * Material 3 tonal surface container tier for the enclosing host container.
 *
 * Used with [LocalTonalContainerTier] so borderless [CardStyle.TONAL] cards nested inside
 * `surfaceContainerHigh` modals, sheets, tool panels, and floating windows step inward to
 * `surfaceContainer` (and nested cards-in-cards step to `surfaceContainerLow`) instead of
 * blending at 1.00:1 contrast against their parent host.
 */
enum class TonalSurfaceTier {
    BASE,
    LOW,
    STANDARD,
    HIGH,
    HIGHEST,
}

/**
 * Active [TonalSurfaceTier] of the enclosing container surface.
 *
 * Defaults to [TonalSurfaceTier.BASE] on top-level `surface` canvases. Modal and panel hosts
 * provide [TonalSurfaceTier.HIGH] when rendering on `surfaceContainerHigh`, and cards/surfaces
 * propagate their resolved child tier to nested content.
 */
val LocalTonalContainerTier = staticCompositionLocalOf { TonalSurfaceTier.BASE }

/**
 * Maps an opaque container [Color] to its corresponding [TonalSurfaceTier] in [colorScheme],
 * returning [fallback] for transparent, unspecified, or non-neutral semantic container fills.
 */
fun resolveTonalSurfaceTier(
    containerColor: Color,
    colorScheme: ColorScheme,
    fallback: TonalSurfaceTier = TonalSurfaceTier.BASE,
): TonalSurfaceTier {
    if (containerColor == Color.Transparent || containerColor == Color.Unspecified) return fallback
    val opaque = containerColor.copy(alpha = 1f)
    return when (opaque) {
        colorScheme.surfaceContainerHigh.copy(alpha = 1f) -> TonalSurfaceTier.HIGH

        colorScheme.surfaceContainer.copy(alpha = 1f) -> TonalSurfaceTier.STANDARD

        colorScheme.surfaceContainerLow.copy(alpha = 1f) -> TonalSurfaceTier.LOW

        colorScheme.surfaceContainerHighest.copy(alpha = 1f) -> TonalSurfaceTier.HIGHEST

        colorScheme.surface.copy(alpha = 1f),
        colorScheme.surfaceContainerLowest.copy(alpha = 1f),
        colorScheme.background.copy(alpha = 1f),
        -> TonalSurfaceTier.BASE

        else -> fallback
    }
}

/**
 * Resolves the primary foreground ink color for text/icons rendered inside a frosted glass host,
 * returning [ResolvedLook.liquidGlassForeground] when [isFrosted] is `true` and [fallback]
 * otherwise.
 */
fun resolveFrostedPrimaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassForeground else fallback

/**
 * Resolves the secondary foreground ink color for subtitles/metadata rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassSecondaryForeground] when [isFrosted] is `true`
 * and [fallback] otherwise.
 */
fun resolveFrostedSecondaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassSecondaryForeground else fallback

/**
 * Resolves an accent foreground ink color for emphasized titles/icons rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassAccentForeground] when [isFrosted] is `true`
 * and [fallback] otherwise. When a custom [preferred] accent differs from `colorScheme.primary`
 * and a [colorScheme] is supplied, validates it against the frosted card composite envelope via
 * [ColorContrast.ensureMinContrastAgainstAll].
 */
fun resolveFrostedAccentInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
    preferred: Color = Color.Unspecified,
    colorScheme: ColorScheme? = null,
    isLight: Boolean = false,
): Color {
    if (!isFrosted) return fallback
    if (preferred == Color.Unspecified || colorScheme == null || preferred == colorScheme.primary) {
        return look.liquidGlassAccentForeground
    }
    val baseTint = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val envelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = baseTint,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        minTextContrast = look.textFloor,
    )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = preferred,
        backgrounds = envelope,
        minRatio = look.textFloor,
    )
}

/**
 * Returns a lightweight tonal inset fill for child tiles/cards nested inside an active frosted
 * glass host, keeping them visually distinguishable from the parent glass surface without
 * stacking a second shader pass or degrading WCAG AA text contrast.
 */
fun resolveFrostedInsetContainerColor(
    colorScheme: ColorScheme,
    isLight: Boolean,
): Color = colorScheme.surfaceContainerLowest.copy(alpha = if (isLight) 0.20f else 0.18f)

/**
 * Computes a contrast-verified color for a 1.dp hairline inset border rendered inside an active
 * frosted glass host, ensuring at least [minChromeContrast] (WCAG 2.2 AA `>= 3.0:1`, or `>= 4.5:1`
 * in high contrast) against every sample in the frosted composite envelope as well as the nested
 * inset container fill composited over that envelope.
 */
fun resolveFrostedInsetBorderColor(
    rawBorderColor: Color,
    colorScheme: ColorScheme,
    baseSurface: Color,
    isLight: Boolean,
    highlight: Color = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight),
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): Color {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val insetFill = resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight)
    val baseEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = opaqueBase,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = minTextContrast,
    )
    val surfaceHighOpaque = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val surfaceHighEnvelope = if (
        surfaceHighOpaque != opaqueBase &&
        ColorContrast.isLightSurface(surfaceHighOpaque) == isLight
    ) {
        ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = surfaceHighOpaque,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
            minTextContrast = minTextContrast,
        )
    } else {
        emptyList()
    }
    val hostEnvelope = (baseEnvelope + surfaceHighEnvelope).distinct()
    val insetEnvelope = hostEnvelope.map { bg -> ColorContrast.compositeOver(insetFill, bg) }
    val allBackgrounds = (hostEnvelope + insetEnvelope).distinct()
    val seedBorder = ColorContrast.blend(rawBorderColor.copy(alpha = 1f), opaqueBase, 0.35f)
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = seedBorder,
        backgrounds = allBackgrounds,
        minRatio = minChromeContrast,
    )
}

/**
 * Returns a single contrast-verified 1.dp hairline border for child tiles/cards nested inside an
 * active frosted glass host, avoiding a second rim shader while guaranteeing WCAG 2.2 AA chrome
 * contrast (`>= 3.0:1`, or `>= 4.5:1` in high contrast) against both the frosted composite
 * envelope and the nested inset fill.
 */
fun resolveFrostedInsetBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke {
    val rawBorderColor = if (look.liquidGlassRimBorder != Color.Unspecified) {
        look.liquidGlassRimBorder
    } else {
        colorScheme.outlineVariant
    }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val calibratedColor = resolveFrostedInsetBorderColor(
        rawBorderColor = rawBorderColor,
        colorScheme = colorScheme,
        baseSurface = look.cardContrastSurface,
        isLight = look.isLight,
        highlight = look.specularHighlight,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
    )
    return LookResolver.borderStroke(color = calibratedColor, width = 1.dp)
}

/**
 * Whether live API 31+ `RenderEffect` 2D Compose backdrop blur is allowed by [UiEffectsPolicy]
 * (`LocalGlassEffectsEnabled == true`, [DeviceHardwareTier.STANDARD], and
 * `UiEffectsState.powerOrThermalSuspended == false`).
 */
val LocalBackdropBlurEnabled = staticCompositionLocalOf { true }

/**
 * Reference-counted coordinator tracking active modal dialogs, bottom sheets, and Compose
 * overlays so underlying 2D Compose container layers can apply gated API 31+ backdrop blur
 * without touching or reading back `WorldSurfaceView`.
 */
@Stable
class BackdropBlurController {
    private var activeOverlayCount by mutableIntStateOf(0)

    val hasActiveOverlay: Boolean
        get() = activeOverlayCount > 0

    fun increment() {
        activeOverlayCount += 1
    }

    fun decrement() {
        activeOverlayCount = (activeOverlayCount - 1).coerceAtLeast(0)
    }
}

/** Shared [BackdropBlurController] provided by [LinkpointTheme] for 2D modal/overlay backdrops. */
val LocalBackdropBlurController = staticCompositionLocalOf<BackdropBlurController?> { null }

/** Whether continuous decorative animations (silk wave, EQ visualizer, skeleton shimmer) are allowed by power/tier policy. */
val LocalDecorativeMotionAllowed = staticCompositionLocalOf { true }

/** Whether the in-app semantic Large Type typography scale is active. */
val LocalLargeTypeEnabled = staticCompositionLocalOf { false }

/** Active color-vision deficiency (CVD) palette remapping mode. */
val LocalColorVisionMode = staticCompositionLocalOf { ColorVisionMode.OFF }

/** Whether Dyslexia Reading Mode (hyperlegible typeface + expanded spacing) is active. */
val LocalDyslexiaReadingModeEnabled = staticCompositionLocalOf { false }

/** Minimum effective font scale floor applied to responsive layout guards when Large Type is active. */
const val LARGE_TYPE_FONT_SCALE_FLOOR: Float = 1.35f

/**
 * Maximum translucent alpha permitted when tinting a surface with a `*Container` token.
 * Mid-alpha fills (`> 0.22f` and `< 1.0f`) composite into a luminance dead zone where neither
 * `on*Container` nor `onSurface`/`primary` meets WCAG 2.1 AA across all 128 palette modes.
 */
const val MAX_SUBTLE_CONTAINER_TINT_ALPHA: Float = 0.22f

/** Semantic container families backed by WCAG 2.1 AA contrast-verified pairs in [ColorScheme]. */
enum class ContainerTone {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    ERROR,
}

/** Opaque container/content color pair verified at >= 4.5:1 WCAG 2.1 AA contrast. */
@Immutable
data class ContrastSafeContainerColors(
    val container: Color,
    val content: Color,
)

/**
 * Returns an opaque, WCAG 2.1 AA contrast-verified `(container, content)` pair for
 * high-emphasis surfaces (active shell tabs, alert banners, status cards, and badges).
 */
fun ColorScheme.opaqueContainerColors(tone: ContainerTone): ContrastSafeContainerColors = when (tone) {
    ContainerTone.PRIMARY -> ContrastSafeContainerColors(
        container = primaryContainer.copy(alpha = 1f),
        content = onPrimaryContainer.copy(alpha = 1f),
    )

    ContainerTone.SECONDARY -> ContrastSafeContainerColors(
        container = secondaryContainer.copy(alpha = 1f),
        content = onSecondaryContainer.copy(alpha = 1f),
    )

    ContainerTone.TERTIARY -> ContrastSafeContainerColors(
        container = tertiaryContainer.copy(alpha = 1f),
        content = onTertiaryContainer.copy(alpha = 1f),
    )

    ContainerTone.ERROR -> ContrastSafeContainerColors(
        container = errorContainer.copy(alpha = 1f),
        content = onErrorContainer.copy(alpha = 1f),
    )
}

/**
 * Default target translucent alpha for inactive inline transcript search highlights.
 * Clamped downward per palette via [ColorScheme.searchHighlightColors] so both
 * [ColorScheme.onSurface] and [ColorScheme.onSurfaceVariant] text maintain >= 4.5:1 WCAG 2.1 AA
 * contrast across all four chat surfaces.
 */
const val DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA: Float = 0.25f

/**
 * Minimum translucent alpha that still produces a visually discernible inactive search highlight
 * before falling back to an opaque contrast-verified container/content pair.
 */
const val MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA: Float = 0.08f

/**
 * Contrast-verified color tokens for inline transcript search highlights.
 *
 * For inactive matches, [inactiveBackground] is normally a translucent tint derived from
 * [ColorScheme.secondary] with [inactiveForeground] set to [Color.Unspecified] so host text
 * colors (`onSurface`, `onSurfaceVariant`, or inline link color) stay intact at >= 4.5:1 WCAG 2.1 AA
 * contrast over `surface`, `surfaceContainerLow`, `surfaceContainer`, and `surfaceContainerHigh`.
 * When no visible translucent alpha meets 4.5:1, [inactiveBackground] and [inactiveForeground]
 * fall back to an opaque contrast-verified pair (`secondaryContainer` / `onSecondaryContainer`).
 */
@Immutable
data class SearchHighlightColors(
    val inactiveBackground: Color,
    val inactiveForeground: Color,
    val activeBackground: Color,
    val activeForeground: Color,
)

/**
 * Resolves pure-Kotlin contrast-verified active and inactive inline search highlight
 * colors across [ColorScheme.surface], [ColorScheme.surfaceContainerLow],
 * [ColorScheme.surfaceContainer], and [ColorScheme.surfaceContainerHigh].
 *
 * Uses [ColorContrast.textFloor] (`7.0:1` when [highContrast] is true, `4.5:1` otherwise).
 */
fun ColorScheme.searchHighlightColors(
    targetInactiveAlpha: Float = DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA,
    highContrast: Boolean = false,
): SearchHighlightColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    val activeBg = secondary.copy(alpha = 1f)
    val activeFg = if (ColorContrast.contrastRatio(onSecondary, activeBg) >= textFloor) {
        onSecondary.copy(alpha = 1f)
    } else {
        ColorContrast.bestOnColor(activeBg, onSecondary, onSurface, textFloor)
    }

    val cappedAlpha = targetInactiveAlpha.coerceIn(0f, DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA)
    val backdrops = listOf(surface, surfaceContainerLow, surfaceContainer, surfaceContainerHigh)
    val foregrounds = listOf(onSurface, onSurfaceVariant)

    fun meetsFloor(candidateAlpha: Float): Boolean {
        val tint = activeBg.copy(alpha = candidateAlpha)
        for (bg in backdrops) {
            val composited = ColorContrast.compositeOver(tint, bg)
            for (fg in foregrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < textFloor) {
                    return false
                }
            }
        }
        return true
    }

    val resolvedAlpha = when {
        cappedAlpha <= 0f -> 0f

        meetsFloor(cappedAlpha) -> cappedAlpha

        else -> {
            var lo = 0f
            var hi = cappedAlpha
            repeat(10) {
                val mid = (lo + hi) * 0.5f
                if (meetsFloor(mid)) lo = mid else hi = mid
            }
            lo
        }
    }

    val candidateTint = activeBg.copy(alpha = resolvedAlpha)
    return if (candidateTint.alpha >= MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA && meetsFloor(candidateTint.alpha)) {
        SearchHighlightColors(
            inactiveBackground = candidateTint,
            inactiveForeground = Color.Unspecified,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    } else {
        val fallback = opaqueContainerColors(ContainerTone.SECONDARY)
        val fallbackContent = if (ColorContrast.contrastRatio(fallback.content, fallback.container) >= textFloor) {
            fallback.content
        } else {
            ColorContrast.bestOnColor(fallback.container, fallback.content, onSurface, textFloor)
        }
        SearchHighlightColors(
            inactiveBackground = fallback.container,
            inactiveForeground = fallbackContent,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    }
}

/**
 * Returns the effective font scale for responsive layout guards (scrollable nav bars,
 * adaptive side rail widths, collapsed header actions), applying a [LARGE_TYPE_FONT_SCALE_FLOOR]
 * floor when [largeTypeEnabled] is active while preserving higher Android OS font scales.
 */
fun effectiveFontScale(fontScale: Float, largeTypeEnabled: Boolean): Float = if (largeTypeEnabled) {
    maxOf(fontScale, LARGE_TYPE_FONT_SCALE_FLOOR)
} else {
    fontScale
}

/**
 * Returns the effective font scale for responsive layout guards in the current composition,
 * combining [LocalDensity.current.fontScale] with [largeTypeEnabled] (defaulting to
 * [LocalLargeTypeEnabled.current]) via [effectiveFontScale].
 */

private fun PaletteDef.color(k: String) = Color(c.getValue(k))

private fun PaletteDef.optionalColor(k: String): Color? = c[k]?.let(::Color)

private fun resolveRawPrimary(
    palette: PaletteDef,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val palettePri = palette.color("pri")
    if (!forceVoid || !palette.light) return palettePri
    val chroma = maxOf(palettePri.red, palettePri.green, palettePri.blue) -
        minOf(palettePri.red, palettePri.green, palettePri.blue)
    return if (chroma < 0.02f) rawInk else palettePri
}

private data class ResolvedThemeSurfaces(
    val forceVoid: Boolean,
    val effectiveLight: Boolean,
    val bg: Color,
    val surf: Color,
    val surf2: Color,
    val rawInk: Color,
    val rawInk2: Color,
    val surfLowest: Color,
    val surfLow: Color,
    val surfDefault: Color,
    val surfHigh: Color,
    val surfHighest: Color,
    val surfDim: Color,
    val surfBright: Color,
    val surfVariant: Color,
    val panelSurfaces: List<Color>,
    val textSurfaces: List<Color>,
    val borderSurfaces: List<Color>,
    val mutedSurfaces: List<Color>,
)

private fun clampHighContrastSurface(
    surface: Color,
    effectiveLight: Boolean,
    highContrast: Boolean,
): Color {
    if (!highContrast) return surface
    val anchor = if (effectiveLight) Color.Black else Color.White
    return if (ColorContrast.contrastRatio(anchor, surface) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
        surface
    } else {
        ColorContrast.ensureMinContrast(surface, anchor, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
    }
}

/**
 * Shared OLED Void surface and light-palette ink override constants applied when a layout pack
 * enables [LayoutPack.useVoidBackground] (such as LCARS and Metro). Used by both
 * [resolveThemeSurfaces] / [resolveDynamicThemeSurfaces] and
 * [CustomThemeCodec.auditCustomThemeContrast] so contrast auditing and Theme Studio indicators
 * match rendered colors.
 */
object OledVoidTokens {
    val BG = Color(0xFF000000)
    val SURF = Color(0xFF0E0E14)
    val SURF2 = Color(0xFF1A1A24)
    val LIGHT_INK = Color(0xFFF4F6FA)
    val LIGHT_INK2 = Color(0xFFC2C9D6)
    val SURF_LOW = ColorContrast.blend(BG, SURF, 0.55f)

    const val BG_HEX = "#000000"
    const val SURF_HEX = "#0E0E14"
    const val SURF2_HEX = "#1A1A24"
    const val LIGHT_INK_HEX = "#F4F6FA"
    const val LIGHT_INK2_HEX = "#C2C9D6"

    fun overrideHexForToken(tokenKey: String, isLightPalette: Boolean): String? = when (tokenKey) {
        "bg" -> BG_HEX
        "surf" -> SURF_HEX
        "surf2" -> SURF2_HEX
        "ink" -> if (isLightPalette) LIGHT_INK_HEX else null
        "ink2" -> if (isLightPalette) LIGHT_INK2_HEX else null
        else -> null
    }

    fun overrideColorForToken(tokenKey: String, isLightPalette: Boolean): Color? = when (tokenKey) {
        "bg" -> BG
        "surf" -> SURF
        "surf2" -> SURF2
        "ink" -> if (isLightPalette) LIGHT_INK else null
        "ink2" -> if (isLightPalette) LIGHT_INK2 else null
        else -> null
    }
}

private fun resolveThemeSurfaces(
    palette: PaletteDef,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = palette.light && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else palette.color("bg"),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else palette.color("surf"),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) {
            OledVoidTokens.SURF2
        } else {
            palette.surfaceContainerHigh?.let(::Color) ?: palette.color("surf2")
        },
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK else palette.color("ink")
    val rawInk2 = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK2 else palette.color("ink2")

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerLowest != null) {
            Color(palette.surfaceContainerLowest)
        } else if (effectiveLight) {
            Color.White
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerLow != null) {
            Color(palette.surfaceContainerLow)
        } else {
            ColorContrast.blend(bg, surf, 0.55f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainer != null) {
            Color(palette.surfaceContainer)
        } else {
            surf
        },
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHigh != null) {
            Color(palette.surfaceContainerHigh)
        } else {
            surf2
        },
        effectiveLight,
        highContrast,
    )
    val rawSurfHighest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHighest != null) {
            Color(palette.surfaceContainerHighest)
        } else if (effectiveLight) {
            ColorContrast.blend(surf2, baseInk, 0.08f)
        } else {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        },
        effectiveLight,
        highContrast,
    )
    val surfHighest = if (rawSurfHighest == surfHigh) {
        clampHighContrastSurface(
            ColorContrast.blend(surfHigh, baseInk, 0.03f),
            effectiveLight,
            highContrast,
        )
    } else {
        rawSurfHighest
    }
    val surfDim = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceDim != null) {
            Color(palette.surfaceDim)
        } else if (effectiveLight) {
            ColorContrast.blend(bg, baseInk, 0.06f)
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceBright != null) {
            Color(palette.surfaceBright)
        } else if (effectiveLight) {
            Color.White
        } else {
            surfHighest
        },
        effectiveLight,
        highContrast,
    )
    val colorSchemeOverrides = if (!forceVoid) palette.colorScheme else null
    // Decoupled from surfaceContainerHigh (surfHigh) so recessed track/chip surfaces
    // never collapse to 1.00:1 against elevated panels.
    val synthesizedSurfVariant = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(bg, surf, 0.45f)
    }
    val surfVariant = colorSchemeOverrides?.surfaceVariant
        ?.let { clampHighContrastSurface(Color(it), effectiveLight, highContrast) }
        ?.takeUnless { it == surfHigh }
        ?: synthesizedSurfVariant

    val textSurfaces = listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    val borderSurfaces = if (highContrast) {
        listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    } else {
        listOf(bg, surf, surf2, surfHighest, surfBright, surfDim, surfVariant)
    }
    val mutedSurfaces = listOf(bg, surf, surfLowest, surfLow, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)

    return ResolvedThemeSurfaces(
        forceVoid = forceVoid,
        effectiveLight = effectiveLight,
        bg = bg,
        surf = surf,
        surf2 = surf2,
        rawInk = rawInk,
        rawInk2 = rawInk2,
        surfLowest = surfLowest,
        surfLow = surfLow,
        surfDefault = surfDefault,
        surfHigh = surfHigh,
        surfHighest = surfHighest,
        surfDim = surfDim,
        surfBright = surfBright,
        surfVariant = surfVariant,
        panelSurfaces = panelSurfaces,
        textSurfaces = textSurfaces,
        borderSurfaces = borderSurfaces,
        mutedSurfaces = mutedSurfaces,
    )
}

/**
 * Pure, unit-testable Material 3 [ColorScheme] builder for any [PaletteDef] × [LayoutPack] pair.
 *
 * Maps every M3 tonal & semantic slot (preventing default M3 purple/gray bleed) and enforces
 * WCAG 2.1 contrast automatically via [ColorContrast] (design §7).
 */
fun buildLinkpointColorScheme(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): ColorScheme {
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val rawBg = surfaces.bg
    val rawSurf = surfaces.surf
    val rawSurf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(pri, palette.color("onpri"), ink, textFloor)

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && palette.light) ColorContrast.blend(pri, rawBg, 0.72f) else palette.color("priC"),
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(rawPriC, palette.color("onpriC"), ink, textFloor)

    val colorSchemeOverrides = if (!forceVoid) palette.colorScheme else null

    val sec = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec"), textSurfaces, textFloor)
    val onSec = ColorContrast.bestOnColor(sec, palette.color("onsec"), ink, textFloor)

    val rawSecContainer = colorSchemeOverrides?.secondaryContainer?.let(::Color) ?: if (effectiveLight) {
        ColorContrast.blend(sec, rawSurf, 0.76f)
    } else {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    }
    val guardedSecContainer = if (ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, rawSecContainer, 0.60f)) < textFloor) {
        var candidate = rawSecContainer
        var step = 0.05f
        while (step <= 1.0f && ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, candidate, 0.60f)) < textFloor) {
            candidate = ColorContrast.blend(rawSecContainer, rawSurf, step)
            step += 0.05f
        }
        candidate
    } else {
        rawSecContainer
    }
    val neutralSurfaces = setOf(
        surfaces.bg,
        surfaces.surf,
        surfaces.surfLowest,
        surfaces.surfLow,
        surfaces.surfDefault,
        surfaces.surfHigh,
        surfaces.surfHighest,
    )
    val baseSecContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val secContainer = if (baseSecContainer in neutralSurfaces) {
        val fallbackFactors = if (effectiveLight) {
            listOf(0.70f, 0.64f, 0.58f, 0.82f, 0.88f)
        } else {
            listOf(0.58f, 0.52f, 0.46f, 0.74f, 0.80f)
        }
        fallbackFactors.firstNotNullOfOrNull { factor ->
            val candidate = clampHighContrastSurface(
                ColorContrast.blend(sec, if (effectiveLight) rawSurf else rawSurf2, factor),
                effectiveLight,
                highContrast,
            )
            candidate.takeIf {
                it !in neutralSurfaces &&
                    ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, it, 0.60f)) >= textFloor
            }
        } ?: baseSecContainer
    } else {
        baseSecContainer
    }
    val onSecContainer = ColorContrast.bestOnColor(
        secContainer,
        colorSchemeOverrides?.onSecondaryContainer?.let(::Color) ?: ink,
        if (colorSchemeOverrides?.onSecondaryContainer != null) ink else rawBg,
        textFloor,
    )

    val tert = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec2"), textSurfaces, textFloor)
    val onTert = ColorContrast.bestOnColor(
        tert,
        colorSchemeOverrides?.onTertiary?.let(::Color) ?: rawBg,
        ink,
        textFloor,
    )

    val rawTertContainer = colorSchemeOverrides?.tertiaryContainer?.let(::Color) ?: if (effectiveLight) {
        ColorContrast.blend(tert, rawSurf, 0.78f)
    } else {
        ColorContrast.blend(tert, rawSurf2, 0.68f)
    }
    val baseTertContainer = clampHighContrastSurface(
        rawTertContainer,
        effectiveLight,
        highContrast,
    )
    val tertContainer = if (baseTertContainer in neutralSurfaces) {
        val fallbackFactors = if (effectiveLight) {
            listOf(0.72f, 0.66f, 0.60f, 0.84f, 0.90f)
        } else {
            listOf(0.62f, 0.56f, 0.50f, 0.76f, 0.82f)
        }
        fallbackFactors.firstNotNullOfOrNull { factor ->
            val candidate = clampHighContrastSurface(
                ColorContrast.blend(tert, if (effectiveLight) rawSurf else rawSurf2, factor),
                effectiveLight,
                highContrast,
            )
            candidate.takeIf { it !in neutralSurfaces }
        } ?: baseTertContainer
    } else {
        baseTertContainer
    }
    val onTertContainer = ColorContrast.bestOnColor(
        tertContainer,
        colorSchemeOverrides?.onTertiaryContainer?.let(::Color) ?: ink,
        if (colorSchemeOverrides?.onTertiaryContainer != null) ink else rawBg,
        textFloor,
    )

    val err = if (colorVisionMode.isActive) {
        val rawOkAnchor = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: palette.color("ok")
        val rawWarnAnchor = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: palette.color("warn")
        val rawErrAnchor = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight) ?: palette.color("err")
        ColorContrast.solveCvdStatusTriad(
            rawOk = rawOkAnchor,
            rawWarn = rawWarnAnchor,
            rawError = rawErrAnchor,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = pri,
        ).error
    } else {
        val rawErr = palette.color("err")
        val clampedErr = ColorContrast.ensureMinContrastAgainstAll(rawErr, textSurfaces, textFloor)
        ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedErr,
            anchor = pri,
            backgrounds = textSurfaces,
            minRatio = textFloor,
        )
    }
    val preferredOnErr = if (colorVisionMode.isActive) {
        if (effectiveLight) Color.White else rawBg
    } else {
        palette.optionalColor("onerr") ?: if (effectiveLight) Color.White else rawBg
    }
    val onErr = ColorContrast.bestOnColor(err, preferredOnErr, ink, textFloor)
    val rawErrContainer = if (!colorVisionMode.isActive && colorSchemeOverrides?.errorContainer != null) {
        Color(colorSchemeOverrides.errorContainer)
    } else if (effectiveLight) {
        ColorContrast.blend(err, Color.White, 0.84f)
    } else {
        ColorContrast.blend(err, rawBg, 0.72f)
    }
    val errContainer = clampHighContrastSurface(
        rawErrContainer,
        effectiveLight,
        highContrast,
    )
    val overrideOnErrContainer = if (!colorVisionMode.isActive) colorSchemeOverrides?.onErrorContainer else null
    val onErrContainer = ColorContrast.bestOnColor(
        errContainer,
        if (overrideOnErrContainer != null) Color(overrideOnErrContainer) else ink,
        if (overrideOnErrContainer != null) ink else err,
        textFloor,
    )

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        palette.color("outv")
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    val outline = colorSchemeOverrides?.outline?.let { rawOutlineArgb ->
        val outlineFloor = ColorContrast.chromeFloor(highContrast)
        val outlineSurfaces = if (highContrast) {
            surfaces.borderSurfaces + surfaces.surfLow
        } else {
            surfaces.borderSurfaces
        }
        ColorContrast.ensureMinContrastAgainstAll(Color(rawOutlineArgb), outlineSurfaces, outlineFloor)
    } ?: ink2

    val surfVariant = surfaces.surfVariant

    val inverseSurface = colorSchemeOverrides?.inverseSurface?.let { rawInverseSurfaceArgb ->
        clampHighContrastSurface(
            Color(rawInverseSurfaceArgb).copy(alpha = 1f),
            effectiveLight = !effectiveLight,
            highContrast = highContrast,
        )
    } ?: ink
    val inverseOnSurface = ColorContrast.bestOnColor(
        inverseSurface,
        colorSchemeOverrides?.inverseOnSurface?.let(::Color) ?: rawBg,
        if (colorSchemeOverrides?.inverseOnSurface != null) rawBg else rawSurf,
        textFloor,
    )
    val inversePrimary = ColorContrast.ensureMinContrast(
        colorSchemeOverrides?.inversePrimary?.let { Color(it).copy(alpha = 1f) } ?: pri,
        inverseSurface,
        textFloor,
    )

    val base = if (effectiveLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = pri,
        onPrimary = onPri,
        primaryContainer = rawPriC,
        onPrimaryContainer = onPriC,
        inversePrimary = inversePrimary,
        secondary = sec,
        onSecondary = onSec,
        secondaryContainer = secContainer,
        onSecondaryContainer = onSecContainer,
        tertiary = tert,
        onTertiary = onTert,
        tertiaryContainer = tertContainer,
        onTertiaryContainer = onTertContainer,
        background = rawBg,
        onBackground = ink,
        surface = rawSurf,
        onSurface = ink,
        surfaceVariant = surfVariant,
        onSurfaceVariant = ink2,
        surfaceTint = pri,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = err,
        onError = onErr,
        errorContainer = errContainer,
        onErrorContainer = onErrContainer,
        outline = outline,
        outlineVariant = outv,
        scrim = Color.Black,
        surfaceBright = surfaces.surfBright,
        surfaceDim = surfaces.surfDim,
        surfaceContainerLowest = surfaces.surfLowest,
        surfaceContainerLow = surfaces.surfLow,
        surfaceContainer = surfaces.surfDefault,
        surfaceContainerHigh = surfaces.surfHigh,
        surfaceContainerHighest = surfaces.surfHighest,
    )
}

/**
 * Pure, unit-testable extra Linkpoint semantic tokens builder with automatic WCAG contrast.
 */
fun buildLinkpointExtraColors(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(
        palette = palette,
        layout = layout,
        highContrast = highContrast,
        colorVisionMode = colorVisionMode,
    )
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val bg = surfaces.bg
    val surf = surfaces.surf
    val surf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val rawOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: palette.color("ok")
    val rawWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: palette.color("warn")
    val rawInfo = ColorVisionPalette.infoAnchor(colorVisionMode, effectiveLight) ?: palette.color("info")

    val ok: Color
    val warn: Color
    if (colorVisionMode.isActive) {
        val rawErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight) ?: palette.color("err")
        val jointTriad = ColorContrast.solveCvdStatusTriad(
            rawOk = rawOk,
            rawWarn = rawWarn,
            rawError = rawErr,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = resolvedScheme.primary,
        )
        val triad = if (jointTriad.error == resolvedScheme.error) {
            jointTriad
        } else {
            ColorContrast.solveCvdStatusTriad(
                rawOk = rawOk,
                rawWarn = rawWarn,
                rawError = rawErr,
                backgrounds = textSurfaces,
                minRatio = textFloor,
                mode = colorVisionMode,
                primary = resolvedScheme.primary,
                fixedError = resolvedScheme.error,
            )
        }
        ok = triad.ok
        warn = triad.warn
    } else {
        ok = ColorContrast.ensureMinContrastAgainstAll(rawOk, textSurfaces, textFloor)
        val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(rawWarn, textSurfaces, textFloor)
        warn = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedWarn,
            anchor = ok,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
    }
    val info = ColorContrast.ensureMinContrastAgainstAll(rawInfo, textSurfaces, textFloor)
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(palette.color("bdg"), textSurfaces, badgeFloor)
    val onBadge = ColorContrast.bestOnColor(badge, palette.color("onbdg"), ink, textFloor)
    val onOk = ColorContrast.bestOnColor(
        ok,
        if (colorVisionMode.isActive) bg else palette.optionalColor("onok") ?: bg,
        ink,
        textFloor,
    )
    val onWarn = ColorContrast.bestOnColor(
        warn,
        if (colorVisionMode.isActive) bg else palette.optionalColor("onwarn") ?: bg,
        ink,
        textFloor,
    )
    val onInfo = ColorContrast.bestOnColor(info, bg, ink, textFloor)
    val overlayScrim = if (effectiveLight) {
        ColorContrast.blend(ink, Color.Black, 0.65f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.55f)
    }
    val onOverlayScrim = ColorContrast.bestOnColor(
        overlayScrim,
        Color.White,
        ink,
        textFloor,
    )
    val specularHighlight = if (effectiveLight) {
        ColorContrast.blend(Color.White, ink, 0.18f)
    } else {
        ColorContrast.blend(ink, Color.White, 0.65f)
    }

    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15
    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        palette.color("outv")
    }

    val trackFill = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.55f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.35f)
    }
    val hudScrim = if (effectiveLight) {
        ColorContrast.blend(bg, Color.White, 0.20f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.15f)
    }
    val trackOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawOutv,
        backgrounds = listOf(bg, surf, surf2, surfaces.surfHighest, trackFill, hudScrim),
        minRatio = panelChromeFloor,
    )
    val reticleHalo = ColorContrast.bestOnColor(
        container = pri,
        preferred = if (ColorContrast.relativeLuminance(pri) > 0.25) Color.Black else Color.White,
        alternate = ink,
        minRatio = textFloor,
    )

    val mutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(ink, bg, 0.60f),
        backgrounds = listOf(bg, resolvedScheme.surfaceContainerLow),
        minRatio = textFloor,
    )
    val subtleTintedSurfaces = ContainerTone.entries.flatMap { tone ->
        val tint = resolvedScheme.subtleContainerTint(tone, highContrast = highContrast)
        listOf(
            ColorContrast.compositeOver(tint, resolvedScheme.surface),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHigh),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHighest),
        )
    }
    val mutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = palette.optionalColor("muted") ?: ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = palette.color("sky1"),
        sky2 = palette.color("sky2"),
        ground = palette.color("gnd"),
        ground2 = palette.color("gnd2"),
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = effectiveLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = palette.effects?.metallic?.takeIf { it.enabled },
    )
}

/** Returns true when Android 12+ (API 31+) Material You dynamic color APIs are available. */
fun isDynamicColorSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

private fun resolveDynamicRawPrimary(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val dynamicPri = dynamicScheme.primary.copy(alpha = 1f)
    if (!forceVoid || !isLight) return dynamicPri
    val chroma = maxOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue) -
        minOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue)
    return if (chroma < 0.02f) rawInk else dynamicPri
}

private fun resolveDynamicThemeSurfaces(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = isLight && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else dynamicScheme.background.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else dynamicScheme.surface.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK else dynamicScheme.onSurface.copy(alpha = 1f)
    val rawInk2 = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK2 else dynamicScheme.onSurfaceVariant.copy(alpha = 1f)

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceContainerLowest.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        if (forceVoid) ColorContrast.blend(bg, surf, 0.55f) else dynamicScheme.surfaceContainerLow.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (forceVoid) surf else dynamicScheme.surfaceContainer.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (forceVoid) surf2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHighest = clampHighContrastSurface(
        if (forceVoid) {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        } else {
            dynamicScheme.surfaceContainerHighest.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDim = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceDim.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (forceVoid) surfHighest else dynamicScheme.surfaceBright.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    // Decoupled from surfaceContainerHigh (surfHigh) so recessed track/chip surfaces
    // never collapse to 1.00:1 against elevated panels.
    val synthesizedSurfVariant = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(bg, surf, 0.45f)
    }
    val surfVariant = if (forceVoid) {
        synthesizedSurfVariant
    } else {
        clampHighContrastSurface(
            dynamicScheme.surfaceVariant.copy(alpha = 1f),
            effectiveLight,
            highContrast,
        ).takeUnless { it == surfHigh } ?: synthesizedSurfVariant
    }

    val textSurfaces = listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    val borderSurfaces = if (highContrast) {
        listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)
    } else {
        listOf(bg, surf, surf2, surfHighest, surfBright, surfDim, surfVariant)
    }
    val mutedSurfaces = listOf(bg, surf, surfLowest, surfLow, surfDefault, surf2, surfHighest, surfBright, surfDim, surfVariant)

    return ResolvedThemeSurfaces(
        forceVoid = forceVoid,
        effectiveLight = effectiveLight,
        bg = bg,
        surf = surf,
        surf2 = surf2,
        rawInk = rawInk,
        rawInk2 = rawInk2,
        surfLowest = surfLowest,
        surfLow = surfLow,
        surfDefault = surfDefault,
        surfHigh = surfHigh,
        surfHighest = surfHighest,
        surfDim = surfDim,
        surfBright = surfBright,
        surfVariant = surfVariant,
        panelSurfaces = panelSurfaces,
        textSurfaces = textSurfaces,
        borderSurfaces = borderSurfaces,
        mutedSurfaces = mutedSurfaces,
    )
}

/**
 * Pure, JVM-testable Material 3 [ColorScheme] builder that adapts an Android 12+ dynamic
 * [ColorScheme] (from `dynamicDarkColorScheme` / `dynamicLightColorScheme`) into Linkpoint's
 * WCAG 2.1 AA contrast-guarded pipeline and layout pack void-background rules.
 */
fun buildLinkpointColorScheme(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): ColorScheme {
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val rawBg = surfaces.bg
    val rawSurf = surfaces.surf
    val rawSurf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(
        pri,
        dynamicScheme.onPrimary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(pri, rawBg, 0.72f)
        } else {
            dynamicScheme.primaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(
        rawPriC,
        dynamicScheme.onPrimaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val sec = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onSec = ColorContrast.bestOnColor(
        sec,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawSecContainer = if (forceVoid && isLight) {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    } else {
        dynamicScheme.secondaryContainer.copy(alpha = 1f)
    }
    val guardedSecContainer = if (ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, rawSecContainer, 0.60f)) < textFloor) {
        var candidate = rawSecContainer
        var step = 0.05f
        while (step <= 1.0f && ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, candidate, 0.60f)) < textFloor) {
            candidate = ColorContrast.blend(rawSecContainer, rawSurf, step)
            step += 0.05f
        }
        candidate
    } else {
        rawSecContainer
    }
    val secContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val onSecContainer = ColorContrast.bestOnColor(
        secContainer,
        dynamicScheme.onSecondaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tert = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.tertiary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onTert = ColorContrast.bestOnColor(
        tert,
        dynamicScheme.onTertiary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tertContainer = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(tert, rawSurf2, 0.68f)
        } else {
            dynamicScheme.tertiaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onTertContainer = ColorContrast.bestOnColor(
        tertContainer,
        dynamicScheme.onTertiaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
    val err = if (colorVisionMode.isActive) {
        val rawDynamicOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight) ?: baseline.color("ok")
        val rawDynamicWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: baseline.color("warn")
        val rawDynamicErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight)
            ?: dynamicScheme.error.copy(alpha = 1f)
        ColorContrast.solveCvdStatusTriad(
            rawOk = rawDynamicOk,
            rawWarn = rawDynamicWarn,
            rawError = rawDynamicErr,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = pri,
        ).error
    } else {
        val rawDynamicErr = dynamicScheme.error.copy(alpha = 1f)
        val clampedErr = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicErr,
            textSurfaces,
            textFloor,
        )
        val shiftedErr = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedErr,
            anchor = pri,
            backgrounds = textSurfaces,
            minRatio = textFloor,
        )
        if (
            ColorContrast.hueDistance(ColorContrast.toHsl(shiftedErr).h, ColorContrast.toHsl(pri).h) < ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG &&
            ColorContrast.contrastRatio(shiftedErr, pri) < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
        ) {
            ColorContrast.ensureStatusDistinctFromAnchor(
                status = ColorContrast.ensureMinContrastAgainstAll(
                    baseline.color("err"),
                    textSurfaces,
                    textFloor,
                ),
                anchor = pri,
                backgrounds = textSurfaces,
                minRatio = textFloor,
            )
        } else {
            shiftedErr
        }
    }
    val onErr = ColorContrast.bestOnColor(
        err,
        if (colorVisionMode.isActive) {
            if (effectiveLight) Color.White else rawBg
        } else {
            dynamicScheme.onError.copy(alpha = 1f)
        },
        ink,
        textFloor,
    )
    val errContainer = clampHighContrastSurface(
        if (colorVisionMode.isActive) {
            if (effectiveLight) {
                ColorContrast.blend(err, Color.White, 0.84f)
            } else {
                ColorContrast.blend(err, rawBg, 0.72f)
            }
        } else if (forceVoid && isLight) {
            ColorContrast.blend(err, rawBg, 0.72f)
        } else {
            dynamicScheme.errorContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onErrContainer = ColorContrast.bestOnColor(
        errContainer,
        if (colorVisionMode.isActive) ink else dynamicScheme.onErrorContainer.copy(alpha = 1f),
        if (colorVisionMode.isActive) err else ink,
        textFloor,
    )

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    val outline = if (forceVoid) {
        ink2
    } else {
        val outlineFloor = ColorContrast.chromeFloor(highContrast)
        val outlineSurfaces = if (highContrast) {
            surfaces.borderSurfaces + surfaces.surfLow
        } else {
            surfaces.borderSurfaces
        }
        ColorContrast.ensureMinContrastAgainstAll(
            dynamicScheme.outline.copy(alpha = 1f),
            outlineSurfaces,
            outlineFloor,
        )
    }

    val surfVariant = surfaces.surfVariant

    val inverseSurface = if (forceVoid) {
        ink
    } else {
        clampHighContrastSurface(
            dynamicScheme.inverseSurface.copy(alpha = 1f),
            effectiveLight = !effectiveLight,
            highContrast = highContrast,
        )
    }
    val inverseOnSurface = if (forceVoid) {
        ColorContrast.bestOnColor(inverseSurface, rawBg, rawSurf, textFloor)
    } else {
        ColorContrast.bestOnColor(
            inverseSurface,
            dynamicScheme.inverseOnSurface.copy(alpha = 1f),
            rawBg,
            textFloor,
        )
    }
    val inversePrimary = if (forceVoid) {
        ColorContrast.ensureMinContrast(pri, inverseSurface, textFloor)
    } else {
        ColorContrast.ensureMinContrast(
            dynamicScheme.inversePrimary.copy(alpha = 1f),
            inverseSurface,
            textFloor,
        )
    }

    val base = if (effectiveLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = pri,
        onPrimary = onPri,
        primaryContainer = rawPriC,
        onPrimaryContainer = onPriC,
        inversePrimary = inversePrimary,
        secondary = sec,
        onSecondary = onSec,
        secondaryContainer = secContainer,
        onSecondaryContainer = onSecContainer,
        tertiary = tert,
        onTertiary = onTert,
        tertiaryContainer = tertContainer,
        onTertiaryContainer = onTertContainer,
        background = rawBg,
        onBackground = ink,
        surface = rawSurf,
        onSurface = ink,
        surfaceVariant = surfVariant,
        onSurfaceVariant = ink2,
        surfaceTint = pri,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = err,
        onError = onErr,
        errorContainer = errContainer,
        onErrorContainer = onErrContainer,
        outline = outline,
        outlineVariant = outv,
        scrim = Color.Black,
        surfaceBright = surfaces.surfBright,
        surfaceDim = surfaces.surfDim,
        surfaceContainerLowest = surfaces.surfLowest,
        surfaceContainerLow = surfaces.surfLow,
        surfaceContainer = surfaces.surfDefault,
        surfaceContainerHigh = surfaces.surfHigh,
        surfaceContainerHighest = surfaces.surfHighest,
    )
}

/**
 * Pure, JVM-testable extra Linkpoint semantic tokens builder for an Android 12+ dynamic
 * [ColorScheme], deriving positive, info, and backdrop tokens directly from [dynamicScheme]
 * with automatic WCAG 2.1 AA contrast and CVD anchor precedence.
 */
fun buildLinkpointExtraColors(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(
        dynamicScheme = dynamicScheme,
        isLight = isLight,
        layout = layout,
        highContrast = highContrast,
        colorVisionMode = colorVisionMode,
    )
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
    val bg = surfaces.bg
    val surf = surfaces.surf
    val surf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val dynamicPrimary = dynamicScheme.primary.copy(alpha = 1f)
    val dynamicTertiary = dynamicScheme.tertiary.copy(alpha = 1f)
    val rawDynamicOk = ColorVisionPalette.okAnchor(colorVisionMode, effectiveLight)
        ?: ColorContrast.harmonizeSemanticGreen(
            primary = dynamicPrimary,
            isLight = effectiveLight,
        )
    val rawDynamicWarn = ColorVisionPalette.warnAnchor(colorVisionMode, effectiveLight) ?: baseline.color("warn")
    val rawDynamicInfo = ColorVisionPalette.infoAnchor(colorVisionMode, effectiveLight)
        ?: ColorContrast.blend(dynamicTertiary, dynamicPrimary, 0.18f)

    val ok: Color
    val warn: Color
    if (colorVisionMode.isActive) {
        val rawDynamicErr = ColorVisionPalette.errorAnchor(colorVisionMode, effectiveLight)
            ?: dynamicScheme.error.copy(alpha = 1f)
        val jointTriad = ColorContrast.solveCvdStatusTriad(
            rawOk = rawDynamicOk,
            rawWarn = rawDynamicWarn,
            rawError = rawDynamicErr,
            backgrounds = textSurfaces,
            minRatio = textFloor,
            mode = colorVisionMode,
            primary = resolvedScheme.primary,
        )
        val triad = if (jointTriad.error == resolvedScheme.error) {
            jointTriad
        } else {
            ColorContrast.solveCvdStatusTriad(
                rawOk = rawDynamicOk,
                rawWarn = rawDynamicWarn,
                rawError = rawDynamicErr,
                backgrounds = textSurfaces,
                minRatio = textFloor,
                mode = colorVisionMode,
                primary = resolvedScheme.primary,
                fixedError = resolvedScheme.error,
            )
        }
        ok = triad.ok
        warn = triad.warn
    } else {
        val clampedOk = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicOk,
            textSurfaces,
            textFloor,
        )
        ok = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedOk,
            anchor = resolvedScheme.error,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(
            rawDynamicWarn,
            textSurfaces,
            textFloor,
        )
        val warnAfterOk = ColorContrast.ensureStatusDistinctFromAnchor(
            status = clampedWarn,
            anchor = ok,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
        warn = ColorContrast.ensureStatusDistinctFromAnchor(
            status = warnAfterOk,
            anchor = resolvedScheme.error,
            backgrounds = textSurfaces,
            minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
            minRatio = textFloor,
        )
    }
    val info = ColorContrast.ensureMinContrastAgainstAll(
        rawDynamicInfo,
        textSurfaces,
        textFloor,
    )
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        textSurfaces,
        badgeFloor,
    )
    val onBadge = ColorContrast.bestOnColor(
        badge,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )
    val onOk = ColorContrast.bestOnColor(ok, bg, ink, textFloor)
    val onWarn = ColorContrast.bestOnColor(
        warn,
        if (colorVisionMode.isActive) bg else baseline.optionalColor("onwarn") ?: bg,
        ink,
        textFloor,
    )
    val onInfo = ColorContrast.bestOnColor(info, bg, ink, textFloor)
    val overlayScrim = if (effectiveLight) {
        ColorContrast.blend(ink, Color.Black, 0.65f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.55f)
    }
    val onOverlayScrim = ColorContrast.bestOnColor(
        overlayScrim,
        Color.White,
        ink,
        textFloor,
    )
    val specularHighlight = if (effectiveLight) {
        ColorContrast.blend(Color.White, ink, 0.18f)
    } else {
        ColorContrast.blend(ink, Color.White, 0.65f)
    }

    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15
    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
    }

    val trackFill = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.55f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.35f)
    }
    val hudScrim = if (effectiveLight) {
        ColorContrast.blend(bg, Color.White, 0.20f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.15f)
    }
    val trackOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawOutv,
        backgrounds = listOf(bg, surf, surf2, surfaces.surfHighest, trackFill, hudScrim),
        minRatio = panelChromeFloor,
    )
    val reticleHalo = ColorContrast.bestOnColor(
        container = pri,
        preferred = if (ColorContrast.relativeLuminance(pri) > 0.25) Color.Black else Color.White,
        alternate = ink,
        minRatio = textFloor,
    )

    val mutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(ink, bg, 0.60f),
        backgrounds = listOf(bg, resolvedScheme.surfaceContainerLow),
        minRatio = textFloor,
    )
    val subtleTintedSurfaces = ContainerTone.entries.flatMap { tone ->
        val tint = resolvedScheme.subtleContainerTint(tone, highContrast = highContrast)
        listOf(
            ColorContrast.compositeOver(tint, resolvedScheme.surface),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHigh),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHighest),
        )
    }
    val mutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = dynamicScheme.primaryContainer.copy(alpha = 1f),
        sky2 = dynamicScheme.secondaryContainer.copy(alpha = 1f),
        ground = dynamicScheme.surfaceContainerLow.copy(alpha = 1f),
        ground2 = dynamicScheme.surfaceContainerHighest.copy(alpha = 1f),
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = effectiveLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = null,
    )
}
