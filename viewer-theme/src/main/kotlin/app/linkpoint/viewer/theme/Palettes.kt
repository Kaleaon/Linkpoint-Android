package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Shadow effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class ShadowEffect(
    val enabled: Boolean,
    val elevation: Float,
    val blur: Float,
    val color: Long,
)

/** Optional blur effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class BlurEffect(
    val enabled: Boolean,
    val radius: Float,
)

/** Single stop inside [GradientEffect]. */
@Immutable
data class GradientStop(
    val offset: Float,
    val color: Long,
)

/** Optional gradient effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class GradientEffect(
    val enabled: Boolean,
    val angle: Float,
    val stops: List<GradientStop>,
)

/** Metallic finish variants defined in linkpoint-design `palette-schema.v2.json`. */
enum class MetallicVariant {
    BRONZE,
    COPPER,
    GOLD,
    GOLD_ROYAL_BLUE,
    PLATINUM,
    ROSE_GOLD,
    SILVER,
    TITANIUM,
}

/** Four-stop metallic specular ramp. */
@Immutable
data class MetallicGradient(
    val base: Long,
    val highlight: Long,
    val shadow: Long,
    val shimmer: Long,
)

/** Optional metallic sheen effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class MetallicEffect(
    val enabled: Boolean,
    val variant: MetallicVariant,
    val gradient: MetallicGradient,
    val intensity: Float,
)

/** Optional surface overlay effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class OverlayEffect(
    val enabled: Boolean,
    val color: Long,
    val opacity: Float,
    val blendMode: String,
)

/** Optional shimmer animation effect block from linkpoint-design `palette-schema.v2.json`. */
@Immutable
data class ShimmerEffect(
    val enabled: Boolean,
    val speed: Float,
    val intensity: Float,
    val angle: Float,
)

/**
 * Palette-level visual effects metadata from linkpoint-design `palette-schema.v2.json`.
 * [shadows] is universal across all canonical palettes; other effect blocks are optional.
 */
@Immutable
data class PaletteEffects(
    val shadows: ShadowEffect,
    val blur: BlurEffect? = null,
    val gradients: GradientEffect? = null,
    val metallic: MetallicEffect? = null,
    val overlays: OverlayEffect? = null,
    val shimmer: ShimmerEffect? = null,
)

/**
 * Optional canonical Material 3 [androidx.compose.material3.ColorScheme] role overrides
 * exported from `linkpoint-design/docs/<palette>.json` (`colorScheme` block).
 */
@Immutable
data class PaletteColorSchemeOverrides(
    val secondaryContainer: Long? = null,
    val onSecondaryContainer: Long? = null,
    val onTertiary: Long? = null,
    val tertiaryContainer: Long? = null,
    val onTertiaryContainer: Long? = null,
    val errorContainer: Long? = null,
    val onErrorContainer: Long? = null,
    val surfaceVariant: Long? = null,
    val outline: Long? = null,
    val inverseSurface: Long? = null,
    val inverseOnSurface: Long? = null,
    val inversePrimary: Long? = null,
)

/**
 * Immutable colour palette definition.
 *
 * All 64 built-in palettes are generated at build time in [CanonicalPalettes] from
 * `app/src/main/design-tokens/canonical-tokens.json` (schema v7) and carry explicit
 * Material 3 tonal surface container tokens ([surfaceDim] through [surfaceBright]),
 * optional canonical [PaletteColorSchemeOverrides], and [PaletteEffects] metadata.
 * Custom user palettes may omit explicit surface and [colorScheme] tokens so
 * [buildLinkpointColorScheme] falls back to [ColorContrast.blend].
 */
@Immutable
class PaletteDef(
    val key: String,
    val name: String,
    val light: Boolean,
    val note: String,
    val c: Map<String, Long>,
    val surfaceDim: Long? = null,
    val surfaceContainerLowest: Long? = null,
    val surfaceContainerLow: Long? = null,
    val surfaceContainer: Long? = null,
    val surfaceContainerHigh: Long? = null,
    val surfaceContainerHighest: Long? = null,
    val surfaceBright: Long? = null,
    val effects: PaletteEffects? = null,
    val desktopAdaptation: DesktopAdaptation? = null,
    val colorScheme: PaletteColorSchemeOverrides? = null,
)

object Palettes {
    /** Sentinel key for Android 12+ (API 31+) Material You dynamic wallpaper colors. */
    const val MATERIAL_YOU_KEY: String = "material_you"

    /** Static dark fallback palette used for [MATERIAL_YOU_KEY] on API 29-30 and baseline extra tokens. */
    const val MATERIAL_YOU_DARK_FALLBACK_KEY: String = "material_design_dark"

    /** Static light fallback palette used for [MATERIAL_YOU_KEY] on API 29-30 and baseline extra tokens. */
    const val MATERIAL_YOU_LIGHT_FALLBACK_KEY: String = "material_design"

    /** All 64 canonical palettes from linkpoint-design. */
    private val win95HardShadowEffect: ShadowEffect = ShadowEffect(
        enabled = true,
        elevation = 2.0f,
        blur = 0.0f,
        color = 0x73000000,
    )

    private fun normalizeWin95PaletteShadows(palette: PaletteDef): PaletteDef = when (palette.key) {
        "win95_classic", "retro_os" -> {
            val normalizedDesktop = palette.desktopAdaptation?.let { da ->
                da.copy(
                    windowChrome = da.windowChrome.copy(
                        shadow = da.windowChrome.shadow.copy(
                            enabled = true,
                            offsetX = 2.dp,
                            offsetY = 2.dp,
                            blurRadius = 0.dp,
                            color = Color(0x73000000),
                        ),
                    ),
                )
            }
            val normalizedEffects = palette.effects?.copy(shadows = win95HardShadowEffect)
                ?: PaletteEffects(shadows = win95HardShadowEffect)
            PaletteDef(
                key = palette.key,
                name = palette.name,
                light = palette.light,
                note = palette.note,
                c = palette.c,
                surfaceDim = palette.surfaceDim,
                surfaceContainerLowest = palette.surfaceContainerLowest,
                surfaceContainerLow = palette.surfaceContainerLow,
                surfaceContainer = palette.surfaceContainer,
                surfaceContainerHigh = palette.surfaceContainerHigh,
                surfaceContainerHighest = palette.surfaceContainerHighest,
                surfaceBright = palette.surfaceBright,
                effects = normalizedEffects,
                desktopAdaptation = normalizedDesktop,
                colorScheme = palette.colorScheme,
            )
        }

        else -> palette
    }

    val ALL: List<PaletteDef> = CanonicalPalettes.ALL.map(::normalizeWin95PaletteShadows)

    private val materialDesignDarkBaseline: PaletteDef =
        ALL.firstOrNull { it.key == MATERIAL_YOU_DARK_FALLBACK_KEY } ?: ALL.first()

    /**
     * First-class sentinel palette for Android 12+ Material You dynamic wallpaper colors.
     *
     * Intentionally excluded from [ALL] and [CANONICAL_KEYS] so the 64 generated canonical
     * palettes remain untouched, while [resolveKey], [byKey], and [requireByKey] recognize it.
     * Seeded with [MATERIAL_YOU_DARK_FALLBACK_KEY] tokens so any generic [PaletteDef] consumer
     * reads complete, contrast-valid fallback colors.
     */
    val MATERIAL_YOU: PaletteDef = PaletteDef(
        key = MATERIAL_YOU_KEY,
        name = "Material You",
        light = false,
        note = "Dynamic wallpaper colors (Android 12+) following system dark mode",
        c = materialDesignDarkBaseline.c,
        surfaceDim = materialDesignDarkBaseline.surfaceDim,
        surfaceContainerLowest = materialDesignDarkBaseline.surfaceContainerLowest,
        surfaceContainerLow = materialDesignDarkBaseline.surfaceContainerLow,
        surfaceContainer = materialDesignDarkBaseline.surfaceContainer,
        surfaceContainerHigh = materialDesignDarkBaseline.surfaceContainerHigh,
        surfaceContainerHighest = materialDesignDarkBaseline.surfaceContainerHighest,
        surfaceBright = materialDesignDarkBaseline.surfaceBright,
        effects = materialDesignDarkBaseline.effects,
        desktopAdaptation = materialDesignDarkBaseline.desktopAdaptation,
        colorScheme = materialDesignDarkBaseline.colorScheme,
    )

    private val byKeyMap: Map<String, PaletteDef> = (ALL + MATERIAL_YOU).associateBy { it.key }

    /** Canonical palette keys sourced from linkpoint-design. */
    val CANONICAL_KEYS: Set<String> = CanonicalPalettes.CANONICAL_KEYS

    /** Canonical key aliases (e.g. `pipboy` -> `pipboy_green`, `lcars-blue` -> `lcars_blue`). */
    val ALIASES: Map<String, String> = CanonicalPalettes.ALIASES

    fun isCanonical(key: String?): Boolean {
        val resolved = resolveKey(key) ?: return false
        return resolved in CANONICAL_KEYS
    }

    /** Returns true when [key] resolves to the dynamic Material You sentinel palette. */
    fun isDynamic(key: String?): Boolean = resolveKey(key) == MATERIAL_YOU_KEY

    /** Returns the static Material Design baseline palette for [darkTheme] (`material_design_dark` or `material_design`). */
    fun dynamicFallbackFor(darkTheme: Boolean): PaletteDef = byKey(
        if (darkTheme) MATERIAL_YOU_DARK_FALLBACK_KEY else MATERIAL_YOU_LIGHT_FALLBACK_KEY,
    )

    /** Resolves a palette key or canonical alias to a registered Android palette key, or null if unknown. */
    fun resolveKey(key: String?): String? {
        val raw = key?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (raw == MATERIAL_YOU_KEY || raw == "material-you") return MATERIAL_YOU_KEY
        val mapped = ALIASES[raw] ?: raw
        return mapped.takeIf { byKeyMap.containsKey(it) }
    }

    fun byKey(key: String?): PaletteDef {
        val resolved = resolveKey(key)
        return (if (resolved != null) byKeyMap[resolved] else null) ?: ALL.first()
    }

    /** Resolves a palette key or canonical alias, throwing [IllegalArgumentException] if unknown. */
    fun requireByKey(key: String): PaletteDef {
        val resolved = resolveKey(key)
            ?: throw IllegalArgumentException("Unknown palette key: '$key'")
        return byKeyMap.getValue(resolved)
    }
}

/** Returns true when this [PaletteDef] is the Android 12+ Material You dynamic sentinel palette. */
fun PaletteDef.isDynamicPalette(): Boolean = key == Palettes.MATERIAL_YOU_KEY

/**
 * Alpha at which map label scrims (region name, north indicator) are drawn
 * over tiles. Single-sourced here so the palette derivation enforces ink
 * contrast against exactly the composite the labels render.
 */
const val MAP_LABEL_SCRIM_ALPHA: Float = 0.78f

/**
 * Alpha at which the minimap scrim wash is drawn over terrain tiles.
 * Single-sourced here so `WorldMinimapOverlay` and contrast tests share
 * the exact same wash composite.
 */
const val MINIMAP_OVERLAY_SCRIM_ALPHA: Float = 0.42f

/**
 * Cartographic colours shared by the world map and the minimap, derived once
 * from the active theme tokens instead of each surface picking its own
 * scrim/ink/badge combination.
 *
 * Every foreground/background pair here is contrast-enforced at derivation
 * time, so a palette change cannot silently make map chrome illegible:
 * [overlayInk] on [overlayScrim], [badgeForeground] on [badgeBackground],
 * and [waterChromeAccent] on [water] all meet WCAG AA for text.
 *
 * Map labels render [overlayScrim] translucently over arbitrary tiles, so
 * [overlayInk] is enforced against the rendered composite at
 * [MAP_LABEL_SCRIM_ALPHA] over both tile extremes (black and white), not
 * just the opaque scrim: AA against the stored pair alone can collapse
 * once a bright tile shows through. The derived scrim is deepened (or
 * lightened, for a light scrim) just enough that this is reachable; the
 * minimap's fainter wash carries no text and is not part of the guarantee.
 */
@Immutable
data class MapCartographicPalette(
    /** Offline/open-water tile fill, blended from the sky and info tokens. */
    val water: Color,
    /** Label/accent ink that stays legible on [water]. */
    val waterChromeAccent: Color,
    /** Translucent chrome backdrop drawn over map tiles (apply alpha at use). */
    val overlayScrim: Color,
    /** Ink for labels drawn on [overlayScrim]. */
    val overlayInk: Color,
    /** Badge fill (e.g. the world-map YOU badge). */
    val badgeBackground: Color,
    /** Badge label ink, legible on [badgeBackground]. */
    val badgeForeground: Color,
)

/**
 * Derives the shared map palette from this theme's tokens. Pure colour math
 * (no Android framework calls), so it is unit-tested across every palette.
 *
 * Uses [ColorContrast.textFloor] (`7.0:1` when [highContrast] is true, `4.5:1` otherwise).
 */
fun LinkpointColors.mapCartographicPalette(
    highContrast: Boolean = false,
): MapCartographicPalette {
    val textFloor = ColorContrast.textFloor(highContrast)
    val water = ensureSurfaceAdmitsContrast(
        rawSurface = ColorContrast.blend(sky2, info, 0.35f),
        minRatio = textFloor,
    )
    val scrim = labelScrim(overlayScrim, minRatio = textFloor)
    val badgeBg = ensureSurfaceAdmitsContrast(
        rawSurface = badge.copy(alpha = 1f),
        minRatio = textFloor,
    )
    return MapCartographicPalette(
        water = water,
        waterChromeAccent = ColorContrast.ensureMinContrast(
            fg = onInfo,
            bg = water,
            minRatio = textFloor,
        ),
        overlayScrim = scrim,
        overlayInk = ColorContrast.ensureMinContrastAgainstAll(
            fg = onOverlayScrim,
            backgrounds = listOf(
                scrim,
                scrimComposite(scrim, Color.Black),
                scrimComposite(scrim, Color.White),
            ),
            minRatio = textFloor,
        ),
        badgeBackground = badgeBg,
        badgeForeground = ColorContrast.ensureMinContrast(
            fg = onBadge,
            bg = badgeBg,
            minRatio = textFloor,
        ),
    )
}

/**
 * Returns [rawSurface] opaque, deepened toward black or lightened toward white
 * only as far as needed for at least one extreme ink (white or black) to meet
 * [minRatio]. For WCAG AA (`4.5:1`), every luminance already admits >= 4.58:1
 * against either black or white, so [rawSurface] is returned untouched.
 */
private fun ensureSurfaceAdmitsContrast(
    rawSurface: Color,
    minRatio: Double,
): Color {
    val surface = rawSurface.copy(alpha = 1f)
    val whiteRatio = ColorContrast.contrastRatio(Color.White, surface)
    val blackRatio = ColorContrast.contrastRatio(Color.Black, surface)
    if (maxOf(whiteRatio, blackRatio) >= minRatio) return surface
    val target = if (whiteRatio >= blackRatio) Color.Black else Color.White
    val extremeInk = if (target == Color.Black) Color.White else Color.Black
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) * 0.5f
        val candidate = ColorContrast.blend(surface, target, mid)
        if (ColorContrast.contrastRatio(extremeInk, candidate) >= minRatio) hi = mid else lo = mid
    }
    return ColorContrast.blend(surface, target, hi)
}

/** [scrim] at label alpha composited over an opaque [tile] colour. */
private fun scrimComposite(scrim: Color, tile: Color): Color = ColorContrast.blend(tile, scrim, MAP_LABEL_SCRIM_ALPHA)

/**
 * Returns [rawScrim] opaque, deepened toward black (lightened toward white
 * for a light scrim) only as far as needed for the extreme ink (white on a
 * dark scrim, black on a light one) to meet [minRatio] against the worst-case label
 * composite: a white tile showing through a dark scrim, or a black tile
 * through a light one. A mid-luminance scrim admits no ink that meets [minRatio]
 * against both tile extremes at label alpha, so the scrim itself must move;
 * scrims that already admit it are returned untouched.
 */
private fun labelScrim(
    rawScrim: Color,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val scrim = rawScrim.copy(alpha = 1f)
    val darkScrim = ColorContrast.relativeLuminance(scrim) <= 0.35
    val extremeInk = if (darkScrim) Color.White else Color.Black
    val worstTile = if (darkScrim) Color.White else Color.Black
    fun passes(candidate: Color): Boolean = ColorContrast.contrastRatio(extremeInk, scrimComposite(candidate, worstTile)) >=
        minRatio
    if (passes(scrim)) return scrim
    val target = if (darkScrim) Color.Black else Color.White
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) * 0.5f
        if (passes(ColorContrast.blend(scrim, target, mid))) hi = mid else lo = mid
    }
    return ColorContrast.blend(scrim, target, hi)
}
