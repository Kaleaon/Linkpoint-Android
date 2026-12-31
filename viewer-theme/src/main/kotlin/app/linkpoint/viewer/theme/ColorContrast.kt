package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.linkpoint.viewer.KeywordHighlightStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-JVM HSL representation matching `linkpoint-design/tools/layout-validator/color-math.mjs`.
 * [h] is in `[0, 360)`, and [s], [l] are in `[0.0, 1.0]`.
 */
data class Hsl(
    val h: Int,
    val s: Double,
    val l: Double,
)

/**
 * Contrast-clamped fill and top-crest stroke colors for one silk wave ribbon in
 * `XmbSilkWaveBackdrop`.
 */
@Immutable
data class XmbSilkWaveRibbonColors(
    val fillColor: Color,
    val crestColor: Color,
)

/**
 * Resolved semantic status triad (`ok`, `warn`, `error`) produced by [ColorContrast.solveCvdStatusTriad].
 */
@Immutable
data class CvdStatusTriad(
    val ok: Color,
    val warn: Color,
    val error: Color,
)

/**
 * WCAG 2.1 contrast and hue-preserving colour adjustment helpers (design §7).
 *
 * Pure Kotlin / Compose Color math with zero Android framework calls so it can
 * be exhaustively unit-tested across all 64 palettes × 21 layout packs on the JVM.
 */
object ColorContrast {
    /**
     * Absolute luminance extremes for worst-case contrast math (compositing a translucent
     * surface over the darkest/brightest possible backdrop, or picking the higher-contrast
     * anchor). These are mathematical endpoints, not theme colors: substituting a pack
     * token such as `scrim`/`onPrimary` would silently weaken the contrast guarantee.
     * UI code must reference these instead of raw `Color.Black`/`Color.White` literals.
     */
    val BLACK: Color = Color.Black
    val WHITE: Color = Color.White

    /** Neutral near-white/near-black blend targets for disabled Mac Aqua gel surfaces. */
    val NEUTRAL_LIGHT: Color = Color(0xFFF2F2F2)
    val NEUTRAL_DARK: Color = Color(0xFF1C1C1C)

    const val WCAG_AA_TEXT = 4.5
    const val WCAG_AA_CHROME = 3.0
    const val WCAG_HIGH_CONTRAST_TEXT = 7.0
    const val WCAG_HIGH_CONTRAST_CHROME = 4.5

    /** Returns the canonical text contrast floor: 7.0:1 in high-contrast mode, 4.5:1 otherwise. */
    fun textFloor(highContrast: Boolean): Double = if (highContrast) WCAG_HIGH_CONTRAST_TEXT else WCAG_AA_TEXT

    /** Returns the canonical non-text chrome contrast floor: 4.5:1 in high-contrast mode, 3.0:1 otherwise. */
    fun chromeFloor(highContrast: Boolean): Double = if (highContrast) WCAG_HIGH_CONTRAST_CHROME else WCAG_AA_CHROME
    const val XMB_WAVE_BACKDROP_MID_ALPHA: Float = 0.82f
    const val XMB_WAVE_PRIMARY_FILL_ALPHA: Float = 0.16f
    const val XMB_WAVE_SECONDARY_FILL_ALPHA: Float = 0.13f
    const val XMB_WAVE_TERTIARY_FILL_ALPHA: Float = 0.10f
    const val XMB_WAVE_CREST_ALPHA_MULTIPLIER: Float = 2.4f
    const val XMB_WAVE_CREST_ALPHA_MAX: Float = 0.45f
    const val XMB_FROSTED_CARD_BORDER_PREFERRED_ALPHA: Float = 0.55f
    const val STATUS_ERR_PRIMARY_MIN_HUE_DEG = 15
    const val STATUS_OK_ERR_MIN_HUE_DEG = 15
    const val STATUS_WARN_PAIR_MIN_HUE_DEG = 12
    const val STATUS_LUMINANCE_FALLBACK_RATIO = 1.5
    const val CVD_STATUS_MIN_SIM_RGB_DISTANCE = 0.20
    const val SEMANTIC_GREEN_HUE_MIN = 110
    const val SEMANTIC_GREEN_HUE_MAX = 170
    private val SEMANTIC_GREEN_ANCHOR_LIGHT = Color(0xFF196B37)
    private val SEMANTIC_GREEN_ANCHOR_DARK = Color(0xFF6CE094)
    const val AERO_GLOSS_DARK_PEAK: Float = 0.14f
    const val AERO_GLOSS_MID_PEAK: Float = 0.02f
    const val AERO_GLOSS_LIGHT_PEAK: Float = 0.22f
    const val AERO_GLOSS_HORIZON_RATIO: Float = 0.35f
    const val AERO_GLOSS_BOTTOM_DARK_PEAK: Float = 0.12f
    const val AERO_GLOSS_BOTTOM_LIGHT_PEAK: Float = 0.16f
    const val AERO_GLOSS_LUM_DARK_LOW: Double = 0.04
    const val AERO_GLOSS_LUM_MID_LOW: Double = 0.14
    const val AERO_GLOSS_LUM_MID_HIGH: Double = 0.20
    const val AERO_GLOSS_LUM_LIGHT_HIGH: Double = 0.50

    /**
     * Smoothstep interpolation matching GLSL/AGSL `smoothstep(edge0, edge1, x)`.
     */
    private fun smoothstep(edge0: Double, edge1: Double, value: Double): Double {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    /**
     * Computes the luminance-clamped Frutiger Aero upper specular gloss peak weight matching
     * `LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL` and `frutigerAeroUpperGlossBrush`:
     * - Dark surfaces (`L <= 0.04`) cap at [AERO_GLOSS_DARK_PEAK] (`0.14f`)
     * - Mid-tone surfaces (`0.16 <= L <= 0.18`) dip to [AERO_GLOSS_MID_PEAK] (`0.05f`) so saturated
     *   buttons and active tabs do not cross the WCAG 4.5:1 white/black contrast dead zone
     * - Light surfaces (`L >= 0.50`) cap at [AERO_GLOSS_LIGHT_PEAK] (`0.22f`)
     */
    fun aeroGlossUpperPeak(baseLuminance: Double): Float = if (baseLuminance < AERO_GLOSS_LUM_MID_HIGH) {
        val factor = smoothstep(AERO_GLOSS_LUM_DARK_LOW, AERO_GLOSS_LUM_MID_LOW, baseLuminance)
        (AERO_GLOSS_DARK_PEAK + (AERO_GLOSS_MID_PEAK - AERO_GLOSS_DARK_PEAK) * factor).toFloat()
    } else {
        val factor = smoothstep(AERO_GLOSS_LUM_MID_HIGH, AERO_GLOSS_LUM_LIGHT_HIGH, baseLuminance)
        (AERO_GLOSS_MID_PEAK + (AERO_GLOSS_LIGHT_PEAK - AERO_GLOSS_MID_PEAK) * factor).toFloat()
    }

    /**
     * Computes the luminance-clamped Frutiger Aero bottom aurora glow peak weight matching
     * `LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL` and `frutigerAeroUpperGlossBrush`.
     */
    fun aeroGlossBottomPeak(baseLuminance: Double): Float {
        val factor = smoothstep(AERO_GLOSS_LUM_MID_LOW, AERO_GLOSS_LUM_LIGHT_HIGH, baseLuminance)
        return (AERO_GLOSS_BOTTOM_DARK_PEAK + (AERO_GLOSS_BOTTOM_LIGHT_PEAK - AERO_GLOSS_BOTTOM_DARK_PEAK) * factor).toFloat()
    }

    /**
     * Computes the worst-case opaque composited surface color across the upper specular gloss band
     * of `FRUTIGER_AERO_GLOSS_AGSL` / `frutigerAeroUpperGlossBrush` using Compose Oklab `blend()`
     * for WCAG contrast calibration.
     */
    fun aeroGlossCompositedSurface(
        base: Color,
        highlight: Color,
    ): Color {
        val opaqueBase = base.copy(alpha = 1f)
        val opaqueHighlight = highlight.copy(alpha = 1f)
        val peak = aeroGlossUpperPeak(relativeLuminance(opaqueBase))
        return blend(opaqueBase, opaqueHighlight, peak)
    }

    /**
     * Computes the worst-case opaque composited surface color across the upper specular gloss band
     * using sRGB channel-linear `mix()` matching `LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL`.
     */
    fun aeroGlossAgslCompositedSurface(
        base: Color,
        highlight: Color,
    ): Color {
        val opaqueBase = base.copy(alpha = 1f)
        val opaqueHighlight = highlight.copy(alpha = 1f)
        val peak = aeroGlossUpperPeak(relativeLuminance(opaqueBase))
        return lerpSrgb(opaqueBase, opaqueHighlight, peak)
    }

    /**
     * Computes the worst-case opaque background color envelope for a Frutiger Aero glossed
     * container (`SurfaceTreatment.GLOSS`), including:
     * - the opaque [base] surface,
     * - the AGSL sRGB `mix()` peak gloss surface ([aeroGlossAgslCompositedSurface]), and
     * - the Compose Oklab `blend()` peak gloss surface ([aeroGlossCompositedSurface]).
     *
     * When [alpha] is below `1f`, also composites the base and peak gloss surfaces over
     * [BLACK] and [WHITE] (in both sRGB SRC_OVER and Compose Oklab compositing) so translucent
     * 3D HUD overlays stay legible over arbitrary bright or dark viewports.
     */
    fun aeroGlossCompositeEnvelope(
        base: Color,
        highlight: Color,
        alpha: Float = base.alpha,
    ): List<Color> {
        val opaqueBase = base.copy(alpha = 1f)
        val agslPeak = aeroGlossAgslCompositedSurface(opaqueBase, highlight)
        val oklabPeak = aeroGlossCompositedSurface(opaqueBase, highlight)
        val resolvedAlpha = alpha.coerceIn(0f, 1f)
        if (resolvedAlpha >= 1f) {
            return listOf(opaqueBase, agslPeak, oklabPeak).distinct()
        }
        return listOf(
            opaqueBase,
            agslPeak,
            oklabPeak,
            lerpSrgb(BLACK, opaqueBase, resolvedAlpha),
            lerpSrgb(WHITE, opaqueBase, resolvedAlpha),
            lerpSrgb(BLACK, agslPeak, resolvedAlpha),
            lerpSrgb(WHITE, agslPeak, resolvedAlpha),
            compositeOver(opaqueBase.copy(alpha = resolvedAlpha), BLACK),
            compositeOver(opaqueBase.copy(alpha = resolvedAlpha), WHITE),
            compositeOver(agslPeak.copy(alpha = resolvedAlpha), BLACK),
            compositeOver(agslPeak.copy(alpha = resolvedAlpha), WHITE),
            compositeOver(oklabPeak.copy(alpha = resolvedAlpha), BLACK),
            compositeOver(oklabPeak.copy(alpha = resolvedAlpha), WHITE),
        ).distinct()
    }

    /**
     * Resolves the specular highlight color for gloss compositing, preferring [extra]'s semantic
     * `specularHighlight` and falling back to the equivalent `Theme.kt` derivation from [colorScheme].
     */
    fun specularHighlightFor(
        colorScheme: ColorScheme,
        extra: LinkpointColors? = null,
    ): Color = extra?.specularHighlight ?: if (relativeLuminance(colorScheme.surface) > 0.35) {
        blend(Color.White, colorScheme.onSurface, 0.18f)
    } else {
        blend(colorScheme.onSurface, Color.White, 0.65f)
    }

    /**
     * Picks the best legible foreground on a Frutiger Aero glossed container, ensuring [minRatio]
     * against BOTH the unglossed [base] and the worst-case peak-glossed surface
     * ([aeroGlossCompositedSurface]).
     */
    fun bestOnGlossedColor(
        base: Color,
        highlight: Color,
        preferred: Color,
        alternate: Color? = null,
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val opaqueBase = base.copy(alpha = 1f)
        val glossed = aeroGlossCompositedSurface(opaqueBase, highlight)
        val pref = preferred.copy(alpha = 1f)
        if (contrastRatio(pref, opaqueBase) >= minRatio && contrastRatio(pref, glossed) >= minRatio) {
            return pref
        }
        if (alternate != null) {
            val alt = alternate.copy(alpha = 1f)
            if (contrastRatio(alt, opaqueBase) >= minRatio && contrastRatio(alt, glossed) >= minRatio) {
                return alt
            }
        }
        return ensureMinContrastAgainstBoth(pref, opaqueBase, glossed, minRatio)
    }

    /** Mac OS X Aqua porcelain upper crown highlight alpha on light backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA: Float = 0.16f

    /** Mac OS X Aqua porcelain upper crown highlight alpha on dark backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA: Float = 0.08f

    /** Mac OS X Aqua porcelain mid-crown highlight alpha on light backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_LIGHT_MID_HIGHLIGHT_ALPHA: Float = 0.04f

    /** Mac OS X Aqua porcelain mid-crown highlight alpha on dark backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_DARK_MID_HIGHLIGHT_ALPHA: Float = 0.02f

    /** Mac OS X Aqua porcelain lower luminance falloff alpha on light backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA: Float = 0.04f

    /** Mac OS X Aqua porcelain lower luminance falloff alpha on dark backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_DARK_SHADOW_ALPHA: Float = 0.08f

    /** Mac OS X Aqua porcelain top inner hairline rim alpha on light backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_LIGHT_RIM_ALPHA: Float = 0.55f

    /** Mac OS X Aqua porcelain top inner hairline rim alpha on dark backdrops (`macAquaPorcelainSurface`). */
    const val AQUA_PORCELAIN_DARK_RIM_ALPHA: Float = 0.22f

    /** Mac OS X Aqua horizontal pinstripe alpha (`drawMacAquaPinstripe`). */
    const val MAC_AQUA_PINSTRIPE_ALPHA: Float = 0.10f

    /**
     * Resolves the Mac OS X Aqua porcelain highlight color for a backdrop with polarity
     * [isLightBackdrop], matching `Modifier.macAquaPorcelainSurface`.
     */
    fun aquaPorcelainHighlightFor(
        colorScheme: ColorScheme,
        isLightBackdrop: Boolean,
        specularHighlight: Color = specularHighlightFor(colorScheme),
    ): Color = if (isLightBackdrop) colorScheme.surfaceContainerLowest else specularHighlight

    /**
     * Computes the worst-case opaque composited surface envelope across a Mac OS X Aqua porcelain
     * container (`Modifier.macAquaPorcelainSurface`): the opaque [base] fill, the peak upper crown
     * highlight (`0.16f` light / `0.08f` dark), and the lower luminance falloff (`0.04f` light /
     * `0.08f` dark).
     */
    fun aquaPorcelainCompositeEnvelope(
        base: Color,
        highlight: Color,
        shadow: Color,
        isLightBackdrop: Boolean = isLightSurface(base),
    ): List<Color> {
        val opaqueBase = base.copy(alpha = 1f)
        val opaqueHighlight = highlight.copy(alpha = 1f)
        val opaqueShadow = shadow.copy(alpha = 1f)
        val highlightAlpha = if (isLightBackdrop) {
            AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA
        } else {
            AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA
        }
        val shadowAlpha = if (isLightBackdrop) {
            AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA
        } else {
            AQUA_PORCELAIN_DARK_SHADOW_ALPHA
        }
        return listOf(
            opaqueBase,
            blend(opaqueBase, opaqueHighlight, highlightAlpha),
            blend(opaqueBase, opaqueShadow, shadowAlpha),
        )
    }

    /**
     * Picks the best legible foreground on a Mac OS X Aqua porcelain container, ensuring
     * [minRatio] against the entire [aquaPorcelainCompositeEnvelope].
     */
    fun bestOnAquaPorcelainColor(
        base: Color,
        highlight: Color,
        shadow: Color,
        preferred: Color,
        alternate: Color? = null,
        isLightBackdrop: Boolean = isLightSurface(base),
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val envelope = aquaPorcelainCompositeEnvelope(
            base = base,
            highlight = highlight,
            shadow = shadow,
            isLightBackdrop = isLightBackdrop,
        )
        val pref = preferred.copy(alpha = 1f)
        if (envelope.all { contrastRatio(pref, it) >= minRatio }) {
            return pref
        }
        if (alternate != null) {
            val alt = alternate.copy(alpha = 1f)
            if (envelope.all { contrastRatio(alt, it) >= minRatio }) {
                return alt
            }
        }
        return ensureMinContrastAgainstAll(pref, envelope, minRatio)
    }

    /**
     * Computes the worst-case opaque surface envelope for Mac OS X Aqua horizontal pinstripes
     * (`drawMacAquaPinstripe`), combining the opaque [base] fill, the `0.10f` composited stripe
     * tone, and any [additionalBackgrounds] (such as an active/inactive titlebar tint).
     */
    fun macAquaPinstripeCompositeEnvelope(
        base: Color,
        stripeColor: Color,
        additionalBackgrounds: List<Color> = emptyList(),
    ): List<Color> {
        val opaqueBase = base.copy(alpha = 1f)
        val stripe = compositeOver(
            foreground = stripeColor.copy(alpha = MAC_AQUA_PINSTRIPE_ALPHA),
            background = opaqueBase,
        )
        return if (additionalBackgrounds.isEmpty()) {
            listOf(opaqueBase, stripe)
        } else {
            buildList(additionalBackgrounds.size + 2) {
                add(opaqueBase)
                add(stripe)
                additionalBackgrounds.forEach { add(it.copy(alpha = 1f)) }
            }
        }
    }

    /**
     * Picks the best legible foreground over Mac OS X Aqua horizontal pinstripes, ensuring
     * [minRatio] against the entire [macAquaPinstripeCompositeEnvelope].
     */
    fun bestOnMacAquaPinstripeColor(
        base: Color,
        stripeColor: Color,
        preferred: Color,
        alternate: Color? = null,
        additionalBackgrounds: List<Color> = emptyList(),
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val envelope = macAquaPinstripeCompositeEnvelope(
            base = base,
            stripeColor = stripeColor,
            additionalBackgrounds = additionalBackgrounds,
        )
        val pref = preferred.copy(alpha = 1f)
        if (envelope.all { contrastRatio(pref, it) >= minRatio }) {
            return pref
        }
        if (alternate != null) {
            val alt = alternate.copy(alpha = 1f)
            if (envelope.all { contrastRatio(alt, it) >= minRatio }) {
                return alt
            }
        }
        return ensureMinContrastAgainstAll(pref, envelope, minRatio)
    }

    /** Damped dark-mode AGSL upper meniscus specular gain matching `REFRACTIVE_GLASS_AGSL`. */
    const val LIQUID_GLASS_AGSL_DARK_SPECULAR_GAIN = 0.06f

    /** Additional light-mode AGSL upper meniscus specular gain matching `REFRACTIVE_GLASS_AGSL`. */
    const val LIQUID_GLASS_AGSL_LIGHT_SPECULAR_DELTA = 0.14f

    /** Specular alpha boost factor matching `topSpecular * 0.12` in `REFRACTIVE_GLASS_AGSL`. */
    const val LIQUID_GLASS_AGSL_SPECULAR_ALPHA_BOOST = 0.12f

    /** Maximum shader output alpha matching `clamp(..., 0.0, 0.98)` in `REFRACTIVE_GLASS_AGSL`. */
    const val LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX = 0.98f

    /** Canonical Liquid Glass shell & control alpha/refraction presets. */
    const val LIQUID_GLASS_RAIL_ALPHA = 0.78f
    const val LIQUID_GLASS_RAIL_REFRACTION = 1.0f
    const val LIQUID_GLASS_TOPBAR_ALPHA = 0.80f
    const val LIQUID_GLASS_TOPBAR_REFRACTION = 1.0f
    const val LIQUID_GLASS_DOCK_ALPHA = 0.82f
    const val LIQUID_GLASS_DOCK_REFRACTION = 1.1f
    const val LIQUID_GLASS_CARD_ALPHA = 0.82f
    const val LIQUID_GLASS_CARD_REFRACTION = 0.85f
    const val LIQUID_GLASS_OUTLINED_BUTTON_ALPHA = 0.82f
    const val LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION = 0.65f
    const val LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA = 0.72f
    const val LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA = 0.78f
    const val LIQUID_GLASS_SEGMENTED_REFRACTION = 0.85f
    const val LIQUID_GLASS_INPUT_ALPHA = LIQUID_GLASS_CARD_ALPHA
    const val LIQUID_GLASS_INPUT_REFRACTION = LIQUID_GLASS_CARD_REFRACTION
    const val LIQUID_GLASS_TAB_ROW_ALPHA = LIQUID_GLASS_CARD_ALPHA
    const val LIQUID_GLASS_TAB_ROW_REFRACTION = LIQUID_GLASS_CARD_REFRACTION

    /**
     * Converts an sRGB [Color] to [Hsl] (`h` in `[0, 360)`, `s` and `l` in `[0, 1]`),
     * matching `hexToHsl` in `linkpoint-design/tools/layout-validator/color-math.mjs`.
     */
    fun toHsl(color: Color): Hsl {
        val r = color.red.coerceIn(0f, 1f).toDouble()
        val g = color.green.coerceIn(0f, 1f).toDouble()
        val b = color.blue.coerceIn(0f, 1f).toDouble()
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) / 2.0
        if (delta == 0.0) {
            return Hsl(h = 0, s = 0.0, l = l)
        }
        val s = delta / (1.0 - abs(2.0 * l - 1.0))
        val rawH = when (maxC) {
            r -> ((g - b) / delta) % 6.0
            g -> (b - r) / delta + 2.0
            else -> (r - g) / delta + 4.0
        }
        var h = (rawH * 60.0).roundToInt() % 360
        if (h < 0) h += 360
        return Hsl(h = h, s = s, l = l)
    }

    /**
     * Shortest angular distance in degrees `[0, 180]` between two hues,
     * matching `hueDistance` in `linkpoint-design/tools/layout-validator/color-math.mjs`.
     */
    fun hueDistance(h1: Int, h2: Int): Int {
        val diff = abs(h1 - h2) % 360
        return if (diff > 180) 360 - diff else diff
    }

    /**
     * Converts an HSL triple (`h` in `[0, 360)`, `s` and `l` in `[0, 1]`) to an opaque sRGB [Color].
     */
    fun fromHsl(h: Double, s: Double, l: Double): Color {
        val normH = ((h % 360.0) + 360.0) % 360.0
        val sat = s.coerceIn(0.0, 1.0)
        val lig = l.coerceIn(0.0, 1.0)
        val c = (1.0 - abs(2.0 * lig - 1.0)) * sat
        val x = c * (1.0 - abs((normH / 60.0) % 2.0 - 1.0))
        val m = lig - c / 2.0
        val (r1, g1, b1) = when {
            normH < 60.0 -> Triple(c, x, 0.0)
            normH < 120.0 -> Triple(x, c, 0.0)
            normH < 180.0 -> Triple(0.0, c, x)
            normH < 240.0 -> Triple(0.0, x, c)
            normH < 300.0 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        return Color(
            red = (r1 + m).toFloat().coerceIn(0f, 1f),
            green = (g1 + m).toFloat().coerceIn(0f, 1f),
            blue = (b1 + m).toFloat().coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    /**
     * Derives a dynamic positive-status (`ok`) green harmonized gently toward [primary] using
     * pure-JVM HSL hue shifting, while clamping the resulting hue inside the semantic green band
     * (`[SEMANTIC_GREEN_HUE_MIN, SEMANTIC_GREEN_HUE_MAX]`) so positive status stays recognizable
     * across any Material You wallpaper.
     */
    fun harmonizeSemanticGreen(
        primary: Color,
        isLight: Boolean,
        shiftFactor: Double = 0.20,
        maxShiftDeg: Double = 18.0,
    ): Color {
        val anchor = if (isLight) SEMANTIC_GREEN_ANCHOR_LIGHT else SEMANTIC_GREEN_ANCHOR_DARK
        val primaryHsl = toHsl(primary.copy(alpha = 1f))
        if (primaryHsl.s < 0.08) return anchor
        val anchorHsl = toHsl(anchor)
        val signedDiff = ((primaryHsl.h - anchorHsl.h + 540.0) % 360.0) - 180.0
        val clampedMaxShift = maxShiftDeg.coerceAtLeast(0.0)
        val shift = (signedDiff * shiftFactor.coerceIn(0.0, 1.0)).coerceIn(-clampedMaxShift, clampedMaxShift)
        val harmonizedHue = (anchorHsl.h + shift).coerceIn(
            SEMANTIC_GREEN_HUE_MIN.toDouble(),
            SEMANTIC_GREEN_HUE_MAX.toDouble(),
        )
        return fromHsl(harmonizedHue, anchorHsl.s, anchorHsl.l)
    }

    /**
     * Verifies that semantic [error] is visually distinguishable from [primary]
     * (different RGB, and either hue distance >= [minHueDeg] or luminance contrast >= [minLumRatio]),
     * matching `status-hue.error-distinct-from-primary` in `rules.mjs`.
     */
    fun isStatusDistinctFromPrimary(
        error: Color,
        primary: Color,
        minHueDeg: Int = STATUS_ERR_PRIMARY_MIN_HUE_DEG,
        minLumRatio: Double = STATUS_LUMINANCE_FALLBACK_RATIO,
    ): Boolean {
        val err = error.copy(alpha = 1f)
        val pri = primary.copy(alpha = 1f)
        if (err == pri) return false
        val dist = hueDistance(toHsl(err).h, toHsl(pri).h)
        val lumRatio = contrastRatio(err, pri)
        return dist >= minHueDeg || lumRatio >= minLumRatio
    }

    private fun exactHueDegrees(color: Color): Double? {
        val r = color.red.coerceIn(0f, 1f).toDouble()
        val g = color.green.coerceIn(0f, 1f).toDouble()
        val b = color.blue.coerceIn(0f, 1f).toDouble()
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        if (delta < 0.02) return null
        val raw = when (maxC) {
            r -> 60.0 * (((g - b) / delta) % 6.0)
            g -> 60.0 * (((b - r) / delta) + 2.0)
            else -> 60.0 * (((r - g) / delta) + 4.0)
        }
        return (raw + 360.0) % 360.0
    }

    private fun isDistinctByExactHueOrLuminance(
        a: Color,
        b: Color,
        minHueDeg: Int,
        minLumRatio: Double,
    ): Boolean {
        if (a == b) return false
        if (contrastRatio(a, b) >= minLumRatio) return true
        val hueA = exactHueDegrees(a)
        val hueB = exactHueDegrees(b)
        if (hueA == null || hueB == null) {
            return (hueA == null) != (hueB == null) && max(toHsl(a).s, toHsl(b).s) >= 0.25
        }
        val diff = abs(hueA - hueB).let { if (it > 180.0) 360.0 - it else it }
        return diff >= minHueDeg.toDouble()
    }

    /**
     * Euclidean RGB distance in `[0.0, sqrt(3)]` between [a] and [b] after projecting both
     * through [ColorVisionPalette.simulateCvd] for [mode].
     */
    fun simulatedRgbDistance(
        a: Color,
        b: Color,
        mode: ColorVisionMode,
    ): Double {
        val simA = ColorVisionPalette.simulateCvd(a.copy(alpha = 1f), mode)
        val simB = ColorVisionPalette.simulateCvd(b.copy(alpha = 1f), mode)
        return srgbDistance(simA, simB)
    }

    private fun srgbDistance(a: Color, b: Color): Double {
        val dr = (a.red - b.red).toDouble()
        val dg = (a.green - b.green).toDouble()
        val db = (a.blue - b.blue).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun isPureNeutral(color: Color): Boolean {
        val isWhite = color.red >= 0.996f && color.green >= 0.996f && color.blue >= 0.996f
        val isBlack = color.red <= 0.004f && color.green <= 0.004f && color.blue <= 0.004f
        return isWhite || isBlack
    }

    /**
     * Verifies that [a] and [b] remain visually distinct under simulated [mode]:
     * - Distinct non-equal RGB colors
     * - Simulated sRGB Euclidean distance >= [minSimRgbDist]
     * - Simulated exact hue distance >= [minHueDeg] or simulated luminance contrast >= [minLumRatio]
     */
    fun isCvdStatusPairDistinct(
        a: Color,
        b: Color,
        mode: ColorVisionMode,
        minHueDeg: Int = STATUS_WARN_PAIR_MIN_HUE_DEG,
        minLumRatio: Double = STATUS_LUMINANCE_FALLBACK_RATIO,
        minSimRgbDist: Double = CVD_STATUS_MIN_SIM_RGB_DISTANCE,
    ): Boolean {
        val opaqueA = a.copy(alpha = 1f)
        val opaqueB = b.copy(alpha = 1f)
        if (opaqueA == opaqueB) return false
        val simA = ColorVisionPalette.simulateCvd(opaqueA, mode)
        val simB = ColorVisionPalette.simulateCvd(opaqueB, mode)
        return srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(simA, simB, minHueDeg, minLumRatio)
    }

    /**
     * Chroma-preserving HSL lightness clamp for active CVD modes: searches lightness at preserved
     * or boosted saturation before reducing saturation, and never collapses to pure `#FFFFFF` or
     * `#000000`. Returns `null` if no non-neutral candidate at [fg]'s hue meets [minRatio] against
     * every background in [backgrounds].
     */
    private fun clampCvdColor(
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double,
    ): Color? {
        val opaqueFg = fg.copy(alpha = 1f)
        if (backgrounds.isEmpty()) return opaqueFg
        if (!isPureNeutral(opaqueFg) && backgrounds.all { contrastRatio(opaqueFg, it) >= minRatio }) {
            return opaqueFg
        }
        val hsl = toHsl(opaqueFg)
        val avgLum = backgrounds.sumOf { relativeLuminance(it) } / backgrounds.size.toDouble()
        val preferLight = avgLum < 0.35
        val saturations = doubleArrayOf(1.0, max(hsl.s, 0.85), hsl.s, max(0.45, hsl.s * 0.7))
        for (sat in saturations) {
            var best: Color? = null
            if (preferLight) {
                val hiColor = fromHsl(hsl.h.toDouble(), sat, 0.97)
                if (!isPureNeutral(hiColor) && backgrounds.all { contrastRatio(hiColor, it) >= minRatio }) {
                    var lo = hsl.l.coerceIn(0.02, 0.97)
                    var hi = 0.97
                    best = hiColor
                    repeat(14) {
                        val mid = (lo + hi) * 0.5
                        val candidate = fromHsl(hsl.h.toDouble(), sat, mid)
                        if (!isPureNeutral(candidate) && backgrounds.all { contrastRatio(candidate, it) >= minRatio }) {
                            best = candidate
                            hi = mid
                        } else {
                            lo = mid
                        }
                    }
                }
            } else {
                val loColor = fromHsl(hsl.h.toDouble(), sat, 0.02)
                if (!isPureNeutral(loColor) && backgrounds.all { contrastRatio(loColor, it) >= minRatio }) {
                    var lo = 0.02
                    var hi = hsl.l.coerceIn(0.02, 0.97)
                    best = loColor
                    repeat(14) {
                        val mid = (lo + hi) * 0.5
                        val candidate = fromHsl(hsl.h.toDouble(), sat, mid)
                        if (!isPureNeutral(candidate) && backgrounds.all { contrastRatio(candidate, it) >= minRatio }) {
                            best = candidate
                            lo = mid
                        } else {
                            hi = mid
                        }
                    }
                }
            }
            if (best != null) return best
        }
        return null
    }

    private fun buildCvdRoleCandidates(
        anchor: Color,
        roleHues: IntArray,
        backgrounds: List<Color>,
        primaryBackgrounds: List<Color>,
        floor: Double,
        primaryFloor: Double,
        mode: ColorVisionMode,
        includeTintedBridge: Boolean,
    ): List<Pair<Color, Color>> {
        val rawCandidates = ArrayList<Pair<Color, Color>>(32)
        val seen = HashSet<Color>()
        fun addCandidate(candidate: Color?) {
            if (candidate == null || isPureNeutral(candidate) || !seen.add(candidate)) return
            if (
                backgrounds.all { contrastRatio(candidate, it) >= floor } &&
                primaryBackgrounds.all { contrastRatio(candidate, it) >= primaryFloor }
            ) {
                rawCandidates.add(candidate to ColorVisionPalette.simulateCvd(candidate, mode))
            }
        }

        addCandidate(clampCvdColor(anchor, backgrounds, floor))
        val avgLum = backgrounds.sumOf { relativeLuminance(it) } / backgrounds.size.toDouble()
        val preferLight = avgLum < 0.35
        val lightnessLevels = if (preferLight) {
            doubleArrayOf(0.52, 0.64, 0.76, 0.85, 0.91, 0.95)
        } else {
            doubleArrayOf(0.32, 0.24, 0.16, 0.10, 0.05)
        }
        val seedL = if (preferLight) 0.50 else 0.28
        for (h in roleHues) {
            addCandidate(clampCvdColor(fromHsl(h.toDouble(), 1.0, seedL), backgrounds, floor))
            for (l in lightnessLevels) {
                addCandidate(fromHsl(h.toDouble(), 1.0, l))
                addCandidate(fromHsl(h.toDouble(), 0.75, l))
            }
        }
        if (includeTintedBridge) {
            val anchorHue = toHsl(anchor).h.toDouble()
            val bridgeLevels = if (preferLight) {
                doubleArrayOf(0.95, 0.93, 0.90)
            } else {
                doubleArrayOf(0.12, 0.08, 0.05)
            }
            for (l in bridgeLevels) {
                addCandidate(fromHsl(anchorHue, 0.12, l))
                addCandidate(fromHsl(anchorHue, 0.04, l))
                addCandidate(fromHsl(350.0, 0.08, l))
            }
        }

        val diverse = ArrayList<Pair<Color, Color>>(24)
        for (item in rawCandidates) {
            if (diverse.all { srgbDistance(item.second, it.second) >= 0.05 }) {
                diverse.add(item)
                if (diverse.size >= 24) break
            }
        }
        return diverse
    }

    /**
     * Bounded, deterministic CVD-aware status triad solver.
     *
     * Solves `(ok, warn, error)` jointly in simulated [mode] space so all three pairs
     * (`ok` vs `error`, `warn` vs `error`, and `ok` vs `warn`) satisfy simulated
     * `rgbDistance >= [minSimRgbDist]` and simulated hue/luminance distinctness, while
     * maintaining WCAG contrast against [backgrounds] without collapsing multiple status tokens
     * to pure `#FFFFFF` or `#000000` under high-contrast `7.0:1` clamping.
     *
     * When [fixedError] is non-null, `error` is held fixed to [fixedError] while solving `ok`
     * and `warn` against both each other and [fixedError].
     */
    fun solveCvdStatusTriad(
        rawOk: Color,
        rawWarn: Color,
        rawError: Color,
        backgrounds: List<Color>,
        minRatio: Double = WCAG_AA_TEXT,
        mode: ColorVisionMode,
        primary: Color? = null,
        fixedError: Color? = null,
        minSimRgbDist: Double = CVD_STATUS_MIN_SIM_RGB_DISTANCE,
    ): CvdStatusTriad {
        val opaqueOk = rawOk.copy(alpha = 1f)
        val opaqueWarn = rawWarn.copy(alpha = 1f)
        val opaqueErr = (fixedError ?: rawError).copy(alpha = 1f)
        if (!mode.isActive || backgrounds.isEmpty()) {
            val bgs = backgrounds.map { it.copy(alpha = 1f) }
            return CvdStatusTriad(
                ok = ensureMinContrastAgainstAll(opaqueOk, bgs, minRatio),
                warn = ensureMinContrastAgainstAll(opaqueWarn, bgs, minRatio),
                error = fixedError?.copy(alpha = 1f) ?: ensureMinContrastAgainstAll(opaqueErr, bgs, minRatio),
            )
        }

        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        val primaryBgs = bgs.take(4)
        val simPrimary = primary?.let { ColorVisionPalette.simulateCvd(it.copy(alpha = 1f), mode) }

        fun pairDistinct(simA: Color, simB: Color, minHueDeg: Int): Boolean = srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(simA, simB, minHueDeg, STATUS_LUMINANCE_FALLBACK_RATIO)

        // Fast path: chroma-preserving clamp at full minRatio without shifting hues.
        val fastOk = clampCvdColor(opaqueOk, bgs, minRatio)
        val fastWarn = clampCvdColor(opaqueWarn, bgs, minRatio)
        val fastErr = fixedError?.copy(alpha = 1f) ?: clampCvdColor(opaqueErr, bgs, minRatio)
        if (fastOk != null && fastWarn != null && fastErr != null) {
            val simOk = ColorVisionPalette.simulateCvd(fastOk, mode)
            val simWarn = ColorVisionPalette.simulateCvd(fastWarn, mode)
            val simErr = ColorVisionPalette.simulateCvd(fastErr, mode)
            val primaryOk = simPrimary == null ||
                isDistinctByExactHueOrLuminance(
                    simErr,
                    simPrimary,
                    STATUS_ERR_PRIMARY_MIN_HUE_DEG,
                    STATUS_LUMINANCE_FALLBACK_RATIO,
                )
            if (
                primaryOk &&
                pairDistinct(simOk, simErr, STATUS_OK_ERR_MIN_HUE_DEG) &&
                pairDistinct(simWarn, simErr, STATUS_WARN_PAIR_MIN_HUE_DEG) &&
                pairDistinct(simOk, simWarn, STATUS_WARN_PAIR_MIN_HUE_DEG)
            ) {
                return CvdStatusTriad(ok = fastOk, warn = fastWarn, error = fastErr)
            }
        }

        val okHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(175, 185, 165, 195, 210)
            else -> intArrayOf(205, 190, 180, 220, 235)
        }
        val warnHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(56, 64, 46, 85, 120, 280)
            else -> intArrayOf(56, 62, 72, 48, 84)
        }
        val errHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(352, 6, 338, 18, 315, 120, 145)
            else -> intArrayOf(12, 345, 330, 88, 120, 155, 290)
        }

        val simRawOk = ColorVisionPalette.simulateCvd(opaqueOk, mode)
        val simRawWarn = ColorVisionPalette.simulateCvd(opaqueWarn, mode)
        val simRawErr = ColorVisionPalette.simulateCvd(opaqueErr, mode)

        // Progressive contrast floor schedule:
        // 1. Full requested floor (4.5 standard, 7.0 high-contrast) against all backgrounds.
        // 2. For high-contrast (7.0), step down to 4.5 (WCAG AA text) against all backgrounds only
        //    when 7.0 has no non-neutral feasible gamut (e.g. bright outlier surfaces at L=0.10).
        // 3. For extreme outlier surfaces where 4.5 against surfaceBright restricts the gamut to
        //    a 1D dichromatic line (e.g. emerald), step down outlier surfaces to 3.0 while still
        //    enforcing >= 4.5:1 against primary surfaces (bg, surf, surfDefault, surf2).
        val floorSchedule = ArrayList<Pair<Double, Double>>(10)
        floorSchedule.add(minRatio to minRatio)
        if (minRatio > WCAG_AA_TEXT) {
            for (step in doubleArrayOf(6.5, 6.0, 5.5, 5.0, WCAG_AA_TEXT)) {
                floorSchedule.add(step to step)
            }
        }
        for (step in doubleArrayOf(4.0, 3.5, WCAG_AA_CHROME)) {
            if (step < minRatio) {
                floorSchedule.add(step to WCAG_AA_TEXT)
            }
        }

        val fixedErrList = fixedError?.let {
            val e = it.copy(alpha = 1f)
            listOf(e to ColorVisionPalette.simulateCvd(e, mode))
        }

        for ((floor, primaryFloor) in floorSchedule) {
            val okCandidates = buildCvdRoleCandidates(
                anchor = opaqueOk,
                roleHues = okHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = false,
            )
            val warnCandidates = buildCvdRoleCandidates(
                anchor = opaqueWarn,
                roleHues = warnHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = true,
            )
            val errCandidates = fixedErrList ?: buildCvdRoleCandidates(
                anchor = opaqueErr,
                roleHues = errHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = true,
            )
            if (okCandidates.isEmpty() || warnCandidates.isEmpty() || errCandidates.isEmpty()) {
                continue
            }

            var bestTriad: CvdStatusTriad? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for ((okColor, simOk) in okCandidates) {
                for ((errColor, simErr) in errCandidates) {
                    if (!pairDistinct(simOk, simErr, STATUS_OK_ERR_MIN_HUE_DEG)) continue
                    val distOkErr = srgbDistance(simOk, simErr)
                    val primaryBonus = if (
                        simPrimary != null &&
                        isDistinctByExactHueOrLuminance(
                            simErr,
                            simPrimary,
                            STATUS_ERR_PRIMARY_MIN_HUE_DEG,
                            STATUS_LUMINANCE_FALLBACK_RATIO,
                        )
                    ) {
                        0.05
                    } else {
                        0.0
                    }
                    for ((warnColor, simWarn) in warnCandidates) {
                        if (
                            !pairDistinct(simWarn, simErr, STATUS_WARN_PAIR_MIN_HUE_DEG) ||
                            !pairDistinct(simOk, simWarn, STATUS_WARN_PAIR_MIN_HUE_DEG)
                        ) {
                            continue
                        }
                        val minPairDist = min(
                            distOkErr,
                            min(srgbDistance(simWarn, simErr), srgbDistance(simOk, simWarn)),
                        )
                        val anchorDrift = srgbDistance(simOk, simRawOk) +
                            srgbDistance(simWarn, simRawWarn) +
                            srgbDistance(simErr, simRawErr)
                        val score = minPairDist - 0.06 * anchorDrift + primaryBonus
                        if (score > bestScore) {
                            bestScore = score
                            bestTriad = CvdStatusTriad(ok = okColor, warn = warnColor, error = errColor)
                        }
                    }
                }
            }
            if (bestTriad != null) return bestTriad
        }

        // Ultimate fallback (should be unreachable for any valid palette): chroma-preserving clamp.
        return CvdStatusTriad(
            ok = fastOk ?: ensureMinContrastAgainstAll(opaqueOk, bgs, minRatio),
            warn = fastWarn ?: ensureMinContrastAgainstAll(opaqueWarn, bgs, minRatio),
            error = fastErr ?: ensureMinContrastAgainstAll(opaqueErr, bgs, minRatio),
        )
    }

    /**
     * Preserves minimum hue/luminance separation between a clamped [status] token and an [anchor]
     * token (e.g. `error` vs `primary`) when 8-bit sRGB rounding during contrast clamping nudges
     * their hues just under [minHueDeg]. Returns [status] untouched when already distinct.
     */
    fun ensureStatusDistinctFromAnchor(
        status: Color,
        anchor: Color,
        backgrounds: List<Color>,
        minHueDeg: Int = STATUS_ERR_PRIMARY_MIN_HUE_DEG,
        minLumRatio: Double = STATUS_LUMINANCE_FALLBACK_RATIO,
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val opaqueStatus = status.copy(alpha = 1f)
        val opaqueAnchor = anchor.copy(alpha = 1f)
        if (isDistinctByExactHueOrLuminance(opaqueStatus, opaqueAnchor, minHueDeg, minLumRatio)) {
            return opaqueStatus
        }
        val statusHsl = toHsl(opaqueStatus)
        val anchorHsl = toHsl(opaqueAnchor)
        val signedDiff = ((statusHsl.h - anchorHsl.h + 540) % 360) - 180
        val dir = if (signedDiff >= 0) 1.0 else -1.0
        for (step in 1..30) {
            val shifted = fromHsl(statusHsl.h + dir * step, statusHsl.s, statusHsl.l)
            val clamped = ensureMinContrastAgainstAll(shifted, backgrounds, minRatio)
            if (isDistinctByExactHueOrLuminance(clamped, opaqueAnchor, minHueDeg, minLumRatio)) {
                return clamped
            }
        }
        return opaqueStatus
    }

    /**
     * Verifies that the semantic status triad ([ok], [warn], [error]) has unique colors
     * and sufficient pairwise separation (`>= 15deg` ok/error, `>= 12deg` warn pairs, or
     * `>= 1.5:1` luminance fallback), matching `status-hue.semantic-triad-distinct` in `rules.mjs`.
     */
    fun isStatusTriadDistinct(
        ok: Color,
        warn: Color,
        error: Color,
        minOkErrHueDeg: Int = STATUS_OK_ERR_MIN_HUE_DEG,
        minWarnHueDeg: Int = STATUS_WARN_PAIR_MIN_HUE_DEG,
        minLumRatio: Double = STATUS_LUMINANCE_FALLBACK_RATIO,
    ): Boolean {
        val okOpaque = ok.copy(alpha = 1f)
        val warnOpaque = warn.copy(alpha = 1f)
        val errOpaque = error.copy(alpha = 1f)
        if (okOpaque == warnOpaque || okOpaque == errOpaque || warnOpaque == errOpaque) {
            return false
        }
        val okH = toHsl(okOpaque).h
        val warnH = toHsl(warnOpaque).h
        val errH = toHsl(errOpaque).h
        val dOkErr = hueDistance(okH, errH)
        val dWarnErr = hueDistance(warnH, errH)
        val dOkWarn = hueDistance(okH, warnH)
        return (dOkErr >= minOkErrHueDeg || contrastRatio(okOpaque, errOpaque) >= minLumRatio) &&
            (dWarnErr >= minWarnHueDeg || contrastRatio(warnOpaque, errOpaque) >= minLumRatio) &&
            (dOkWarn >= minWarnHueDeg || contrastRatio(okOpaque, warnOpaque) >= minLumRatio)
    }

    private fun linearize(channel: Float): Double {
        val c = channel.coerceIn(0f, 1f).toDouble()
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** Relative luminance per WCAG 2.1 (0.0 black .. 1.0 white). */
    fun relativeLuminance(color: Color): Double = 0.2126 * linearize(color.red) +
        0.7152 * linearize(color.green) +
        0.0722 * linearize(color.blue)

    /** Contrast ratio in [1.0, 21.0] between two opaque colours. */
    fun contrastRatio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = max(la, lb)
        val lo = min(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Blend [a] toward [b] by [fraction] in [0, 1]. */
    fun blend(a: Color, b: Color, fraction: Float): Color = lerp(a, b, fraction.coerceIn(0f, 1f)).copy(alpha = 1f)

    /**
     * Composites a translucent [foreground] over an opaque [background] using Porter-Duff SrcOver.
     */
    fun compositeOver(foreground: Color, background: Color): Color {
        val alpha = foreground.alpha.coerceIn(0f, 1f)
        return lerp(background.copy(alpha = 1f), foreground.copy(alpha = 1f), alpha).copy(alpha = 1f)
    }

    /**
     * Derives the default Liquid Glass specular highlight color from [onSurface] and [isLight],
     * matching `buildLinkpointExtraColors` in `Theme.kt`.
     */
    fun defaultLiquidGlassHighlight(onSurface: Color, isLight: Boolean): Color = if (isLight) {
        blend(Color.White, onSurface, 0.18f)
    } else {
        blend(onSurface, Color.White, 0.65f)
    }

    /**
     * Computes the worst-case opaque composited background envelope for a translucent Liquid Glass
     * [tint] over `#FFFFFF` and `#000000` 3D scenes in both plain fallback mode and damped AGSL
     * peak upper-meniscus mode (`REFRACTIVE_GLASS_AGSL`).
     */
    fun liquidGlassCompositeEnvelope(
        tint: Color,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float = 1.0f,
    ): List<Color> {
        val alpha = tint.alpha.coerceIn(0f, LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX)
        val clampedTint = tint.copy(alpha = alpha)
        val plainOverWhite = compositeOver(clampedTint, Color.White)
        val plainOverBlack = compositeOver(clampedTint, Color.Black)

        val refr = refractionStrength.coerceAtLeast(0f)
        val topSpecular = (
            LIQUID_GLASS_AGSL_DARK_SPECULAR_GAIN +
                if (isLight) LIQUID_GLASS_AGSL_LIGHT_SPECULAR_DELTA else 0f
            ) * refr
        val agslAlpha = (alpha + topSpecular * LIQUID_GLASS_AGSL_SPECULAR_ALPHA_BOOST)
            .coerceIn(0f, LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX)
        val agslTint = Color(
            red = (clampedTint.red + highlight.red * topSpecular).coerceIn(0f, 1f),
            green = (clampedTint.green + highlight.green * topSpecular).coerceIn(0f, 1f),
            blue = (clampedTint.blue + highlight.blue * topSpecular).coerceIn(0f, 1f),
            alpha = agslAlpha,
        )
        val agslOverWhite = compositeOver(agslTint, Color.White)
        val agslOverBlack = compositeOver(agslTint, Color.Black)

        return listOf(plainOverWhite, plainOverBlack, agslOverWhite, agslOverBlack)
    }

    /**
     * Returns a translucent Liquid Glass tint derived from [baseTint] and [alpha] whose
     * [liquidGlassCompositeEnvelope] over `#FFFFFF` and `#000000` (plain and damped AGSL) is
     * guaranteed to support at least [minTextContrast] for legible foreground ink.
     *
     * Leaves [baseTint] and [alpha] untouched whenever the requested tint already satisfies the
     * envelope; otherwise hue-preservingly deepens dark tints (or lightens light tints) and raises
     * alpha only if required.
     */
    fun resolveLiquidGlassTint(
        baseTint: Color,
        alpha: Float,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float = 1.0f,
        minTextContrast: Double = WCAG_AA_TEXT,
    ): Color {
        val requestedAlpha = alpha.coerceIn(0f, LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX)
        val opaqueBase = baseTint.copy(alpha = 1f)
        val anchorInk = if (isLight) Color.Black else Color.White
        val anchorTintTarget = if (isLight) Color.White else Color.Black

        fun isFeasible(candidateTint: Color): Boolean = liquidGlassCompositeEnvelope(
            tint = candidateTint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        ).all { contrastRatio(anchorInk, it) >= minTextContrast }

        val initial = opaqueBase.copy(alpha = requestedAlpha)
        if (isFeasible(initial)) return initial

        // First try hue-preserving luminance adjustment at the requested translucent alpha.
        val extremeAtRequestedAlpha = anchorTintTarget.copy(alpha = requestedAlpha)
        if (isFeasible(extremeAtRequestedAlpha)) {
            var lo = 0f
            var hi = 1f
            repeat(16) {
                val mid = (lo + hi) * 0.5f
                val candidate = lerpSrgb(opaqueBase, anchorTintTarget, mid).copy(alpha = requestedAlpha)
                if (isFeasible(candidate)) hi = mid else lo = mid
            }
            return lerpSrgb(opaqueBase, anchorTintTarget, hi).copy(alpha = requestedAlpha)
        }

        // Fallback when requestedAlpha is too low for any RGB tint to clear minTextContrast:
        // raise alpha minimally on the hue-deepened/lightened tint until feasible.
        var loAlpha = requestedAlpha
        var hiAlpha = LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX
        repeat(16) {
            val midAlpha = (loAlpha + hiAlpha) * 0.5f
            val candidate = anchorTintTarget.copy(alpha = midAlpha)
            if (isFeasible(candidate)) hiAlpha = midAlpha else loAlpha = midAlpha
        }
        return anchorTintTarget.copy(alpha = hiAlpha)
    }

    /**
     * High-contrast-aware overload helper for [resolveLiquidGlassTint] that propagates
     * [textFloor] (`7.0:1` when [highContrast] is `true`, `4.5:1` otherwise).
     */
    fun resolveLiquidGlassTintForContrast(
        baseTint: Color,
        alpha: Float,
        highlight: Color,
        isLight: Boolean,
        highContrast: Boolean,
        refractionStrength: Float = 1.0f,
    ): Color = resolveLiquidGlassTint(
        baseTint = baseTint,
        alpha = alpha,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
        minTextContrast = textFloor(highContrast),
    )

    /**
     * Composites a palette-level [OverlayEffect] tint onto [tint] (preserving [tint]'s alpha)
     * using the declared [overlayBlendMode] (`"screen"`, `"multiply"`, or linear alpha blend).
     * Returns [tint] unchanged when no overlay is active.
     */
    fun applyLiquidGlassOverlayTint(
        tint: Color,
        overlayColor: Color,
        overlayOpacity: Float,
        overlayBlendMode: String? = "screen",
    ): Color {
        val opacity = overlayOpacity.coerceIn(0f, 1f)
        if (overlayColor == Color.Unspecified || opacity <= 0f) return tint
        val mode = overlayBlendMode?.trim()?.lowercase()
        fun blendChannel(base: Float, overlay: Float): Float {
            val blended = when (mode) {
                "screen", null, "" -> 1f - (1f - base) * (1f - overlay)
                "multiply" -> base * overlay
                else -> overlay
            }
            return (base + (blended - base) * opacity).coerceIn(0f, 1f)
        }
        return Color(
            red = blendChannel(tint.red, overlayColor.red),
            green = blendChannel(tint.green, overlayColor.green),
            blue = blendChannel(tint.blue, overlayColor.blue),
            alpha = tint.alpha,
        )
    }

    /**
     * Returns `true` when [color] has higher WCAG contrast against black ink than white ink
     * (exact perceptual midpoint `L >= sqrt(0.0525) - 0.05`). Used to determine explicit luminance
     * polarity for frosted accent surfaces such as `colorScheme.primary`.
     */
    fun isLightSurface(color: Color): Boolean {
        val opaque = color.copy(alpha = 1f)
        return contrastRatio(Color.Black, opaque) >= contrastRatio(Color.White, opaque)
    }

    /**
     * Computes the opaque base surface combined with the translucent + damped AGSL
     * [liquidGlassCompositeEnvelope] for a frosted control rendered through
     * `Modifier.themedLiquidGlass`.
     *
     * Applies any active palette overlay tint via [applyLiquidGlassOverlayTint], calibrates the
     * translucent tint via [resolveLiquidGlassTint], and returns `[opaqueBase] + envelope`.
     */
    fun frostedControlCompositeEnvelope(
        baseSurface: Color,
        alpha: Float,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float = LIQUID_GLASS_CARD_REFRACTION,
        overlayColor: Color = Color.Unspecified,
        overlayOpacity: Float = 0f,
        overlayBlendMode: String? = null,
        minTextContrast: Double = WCAG_AA_TEXT,
    ): List<Color> {
        val opaqueBase = baseSurface.copy(alpha = 1f)
        val overlaidBase = applyLiquidGlassOverlayTint(
            tint = opaqueBase,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        val calibratedTint = resolveLiquidGlassTint(
            baseTint = overlaidBase,
            alpha = alpha,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            minTextContrast = minTextContrast,
        )
        return listOf(opaqueBase) + liquidGlassCompositeEnvelope(
            tint = calibratedTint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        )
    }

    /**
     * High-contrast-aware helper for [frostedControlCompositeEnvelope] that propagates
     * [textFloor] (`7.0:1` when [highContrast] is `true`, `4.5:1` otherwise).
     */
    fun frostedControlCompositeEnvelopeForContrast(
        baseSurface: Color,
        alpha: Float,
        highlight: Color,
        isLight: Boolean,
        highContrast: Boolean,
        refractionStrength: Float = LIQUID_GLASS_CARD_REFRACTION,
        overlayColor: Color = Color.Unspecified,
        overlayOpacity: Float = 0f,
        overlayBlendMode: String? = null,
    ): List<Color> = frostedControlCompositeEnvelope(
        baseSurface = baseSurface,
        alpha = alpha,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = textFloor(highContrast),
    )

    /**
     * Adjusts [fg] in lightness (blending toward white or black to preserve hue)
     * until its contrast ratio against [bg] is at least [minRatio].
     *
     * Returns [fg] untouched if it already meets [minRatio].
     */
    fun ensureMinContrast(fg: Color, bg: Color, minRatio: Double = WCAG_AA_TEXT): Color {
        val opaqueFg = fg.copy(alpha = 1f)
        val opaqueBg = bg.copy(alpha = 1f)
        if (contrastRatio(opaqueFg, opaqueBg) >= minRatio) return opaqueFg

        val bgLum = relativeLuminance(opaqueBg)
        val towardWhite = searchToward(opaqueFg, Color.White, opaqueBg, minRatio)
        val towardBlack = searchToward(opaqueFg, Color.Black, opaqueBg, minRatio)

        val preferLight = bgLum < 0.35
        val primaryCandidate = if (preferLight) towardWhite else towardBlack
        val fallbackCandidate = if (preferLight) towardBlack else towardWhite

        if (primaryCandidate != null) return primaryCandidate
        if (fallbackCandidate != null) return fallbackCandidate

        // Neither direction reached minRatio (e.g. mid-grey bg with high threshold): pick maximum contrast.
        return if (contrastRatio(Color.White, opaqueBg) >= contrastRatio(Color.Black, opaqueBg)) {
            Color.White
        } else {
            Color.Black
        }
    }

    /**
     * Adjusts [fg] so it meets [minRatio] against BOTH [bg1] and [bg2]
     * (e.g. screen `bg` and elevated `surf`), preserving hue where possible.
     */
    fun ensureMinContrastAgainstBoth(
        fg: Color,
        bg1: Color,
        bg2: Color,
        minRatio: Double = WCAG_AA_TEXT,
    ): Color = ensureMinContrastAgainstAll(fg, listOf(bg1, bg2), minRatio)

    /**
     * Adjusts [fg] in lightness (blending toward white or black to preserve hue) until its
     * contrast ratio meets [minRatio] against [halo] composited over both [BLACK] and [WHITE]
     * (worst-case dark and bright 3D backdrops).
     *
     * Returns [fg] untouched if it already meets [minRatio] against both composited backdrops.
     */
    fun ensureMinContrastOnTranslucentHalo(
        fg: Color,
        halo: Color,
        minRatio: Double = WCAG_AA_CHROME,
    ): Color = ensureMinContrastAgainstBoth(
        fg = fg,
        bg1 = compositeOver(halo, BLACK),
        bg2 = compositeOver(halo, WHITE),
        minRatio = minRatio,
    )

    /**
     * Adjusts [fg] in lightness (blending toward white or black to preserve hue)
     * until its contrast ratio against every surface in [backgrounds] is at least [minRatio].
     */
    fun ensureMinContrastAgainstAll(
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val opaqueFg = fg.copy(alpha = 1f)
        if (backgrounds.isEmpty()) return opaqueFg
        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        if (bgs.all { contrastRatio(opaqueFg, it) >= minRatio }) {
            return opaqueFg
        }

        val avgLum = bgs.sumOf { relativeLuminance(it) } / bgs.size.toDouble()
        val towardWhite = searchTowardAll(opaqueFg, Color.White, bgs, minRatio)
        val towardBlack = searchTowardAll(opaqueFg, Color.Black, bgs, minRatio)

        val preferLight = avgLum < 0.35
        val primaryCandidate = if (preferLight) towardWhite else towardBlack
        val fallbackCandidate = if (preferLight) towardBlack else towardWhite

        if (primaryCandidate != null) return primaryCandidate
        if (fallbackCandidate != null) return fallbackCandidate

        // When backgrounds span both dark and light luminances, neither pure White nor pure Black
        // satisfies minRatio against all surfaces, even though an intermediate lightness can.
        // Only adopt a mid-tone when it actually meets minRatio against every background; if no
        // single color can satisfy all backgrounds simultaneously, fall back to White or Black so
        // callers with a primary backdrop do not lose contrast against it.
        val steps = 256
        var bestHueMeeting: Color? = null
        var bestHueT = Float.MAX_VALUE
        for (step in 1 until steps) {
            val t = step.toFloat() / steps.toFloat()
            for (target in arrayOf(Color.White, Color.Black)) {
                val c = lerpSrgb(opaqueFg, target, t)
                val minC = bgs.minOf { contrastRatio(c, it) }
                if (minC >= minRatio && t < bestHueT) {
                    bestHueT = t
                    bestHueMeeting = c
                }
            }
        }
        if (bestHueMeeting != null) return bestHueMeeting

        val fgLum = relativeLuminance(opaqueFg)
        var bestNeutralMeeting: Color? = null
        var bestNeutralLumDist = Double.MAX_VALUE
        for (step in 1 until steps) {
            val t = step.toFloat() / steps.toFloat()
            val c = lerpSrgb(Color.Black, Color.White, t)
            val minC = bgs.minOf { contrastRatio(c, it) }
            if (minC >= minRatio) {
                val dist = kotlin.math.abs(relativeLuminance(c) - fgLum)
                if (dist < bestNeutralLumDist) {
                    bestNeutralLumDist = dist
                    bestNeutralMeeting = c
                }
            }
        }
        if (bestNeutralMeeting != null) return bestNeutralMeeting

        val whiteMin = bgs.minOf { contrastRatio(Color.White, it) }
        val blackMin = bgs.minOf { contrastRatio(Color.Black, it) }
        return if (whiteMin >= blackMin) Color.White else Color.Black
    }

    /**
     * Pushes [surface] away from the best high-contrast on-color anchor when neither pure white
     * nor pure black achieves [minOnRatio] against [surface] (e.g., under 7:1 high-contrast mode).
     */
    fun ensureBestOnColorContrast(
        surface: Color,
        backdrop: Color,
        minOnRatio: Double,
    ): Color {
        if (maxOf(contrastRatio(Color.White, surface), contrastRatio(Color.Black, surface)) >= minOnRatio) {
            return surface
        }
        val anchor = if (isLightSurface(backdrop)) Color.White else Color.Black
        return ensureMinContrast(surface, anchor, minOnRatio)
    }

    private fun srcOverSrgb(foreground: Color, background: Color): Color = lerpSrgb(
        fg = background.copy(alpha = 1f),
        target = foreground.copy(alpha = 1f),
        t = foreground.alpha.coerceIn(0f, 1f),
    )

    /**
     * Computes the WCAG contrast ratio of [foreground] (which may be translucent) after sRGB
     * src-over compositing onto opaque [background].
     */
    fun compositedContrastRatio(foreground: Color, background: Color): Double {
        val opaqueBg = background.copy(alpha = 1f)
        return contrastRatio(srcOverSrgb(foreground, opaqueBg), opaqueBg)
    }

    /**
     * Resolves a contrast-clamped interactive border color starting from [borderColor] against all
     * surfaces in [backgrounds].
     *
     * - Leaves `Color.Transparent`, `Color.Unspecified`, zero-alpha, and empty-[backgrounds] calls
     *   unchanged.
     * - Leaves opaque (`alpha >= 1f`) colors unchanged unless [clampOpaque] is `true`, in which
     *   case contrast is checked against all [backgrounds] and lightness is adjusted via
     *   [ensureMinContrastAgainstAll] only when contrast falls below [minRatio].
     * - Leaves translucent colors unchanged when their sRGB-composited contrast already meets
     *   [minRatio] (`3.0:1`) against every background.
     * - Otherwise raises alpha minimally via binary search (up to `1f`) when the opaque base color
     *   passes against all [backgrounds], or adjusts lightness via [ensureMinContrastAgainstAll]
     *   if even the opaque base falls below [minRatio].
     */
    fun resolveInteractiveBorderColor(
        borderColor: Color,
        backgrounds: List<Color>,
        minRatio: Double = WCAG_AA_CHROME,
        clampOpaque: Boolean = false,
    ): Color {
        if (
            borderColor == Color.Transparent ||
            borderColor == Color.Unspecified ||
            borderColor.alpha <= 0f ||
            (!clampOpaque && borderColor.alpha >= 1f) ||
            backgrounds.isEmpty()
        ) {
            return borderColor
        }
        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        val baseColor = borderColor.copy(alpha = 1f)
        if (borderColor.alpha >= 1f) {
            return if (bgs.all { contrastRatio(baseColor, it) >= minRatio }) {
                borderColor
            } else {
                ensureMinContrastAgainstAll(baseColor, bgs, minRatio)
            }
        }
        val requestedAlpha = borderColor.alpha.coerceIn(0f, 1f)

        fun passes(candidate: Color): Boolean = bgs.all { bg ->
            contrastRatio(srcOverSrgb(candidate, bg), bg) >= minRatio
        }

        val initial = baseColor.copy(alpha = requestedAlpha)
        if (passes(initial)) return initial

        if (passes(baseColor)) {
            var lo = requestedAlpha
            var hi = 1f
            repeat(18) {
                val mid = (lo + hi) * 0.5f
                if (passes(baseColor.copy(alpha = mid))) hi = mid else lo = mid
            }
            return baseColor.copy(alpha = hi)
        }

        return ensureMinContrastAgainstAll(baseColor, bgs, minRatio)
    }

    /**
     * Computes contrast-clamped ribbon fill and top-crest colors for `XmbSilkWaveBackdrop`
     * against [colorScheme]. Searches a shared scale factor across all three ribbons in draw
     * order so every reachable cumulative composite (skipped, fill only, crest only, or crest
     * over fill at each ribbon step) over `background`, `surfaceContainerLow`, and the `0.82f`
     * backdrop gradient midpoint preserves at least [WCAG_AA_TEXT] (4.5:1) for `onSurface` and
     * `onSurfaceVariant` and [WCAG_AA_CHROME] (3.0:1) for `primary` (or [WCAG_HIGH_CONTRAST_TEXT]
     * 7.0:1 and [WCAG_HIGH_CONTRAST_CHROME] 4.5:1 when [highContrast] is true), while leaving
     * palettes with contrast headroom untouched.
     */
    fun resolveXmbSilkWaveRibbons(
        colorScheme: ColorScheme,
        highContrast: Boolean = false,
    ): List<XmbSilkWaveRibbonColors> {
        val bg = colorScheme.background.copy(alpha = 1f)
        val surfaceLow = colorScheme.surfaceContainerLow.copy(alpha = 1f)
        val midStop = srcOverSrgb(surfaceLow.copy(alpha = XMB_WAVE_BACKDROP_MID_ALPHA), bg)
        val backdropBases = listOf(bg, surfaceLow, midStop)
        val onSurface = colorScheme.onSurface.copy(alpha = 1f)
        val onSurfaceVariant = colorScheme.onSurfaceVariant.copy(alpha = 1f)
        val primary = colorScheme.primary.copy(alpha = 1f)
        val textFloor = textFloor(highContrast)
        val chromeFloor = chromeFloor(highContrast)

        val requested = listOf(
            colorScheme.primary.copy(alpha = 1f) to XMB_WAVE_PRIMARY_FILL_ALPHA,
            colorScheme.secondary.copy(alpha = 1f) to XMB_WAVE_SECONDARY_FILL_ALPHA,
            colorScheme.tertiary.copy(alpha = 1f) to XMB_WAVE_TERTIARY_FILL_ALPHA,
        )

        return clampXmbSilkWaveRibbons(
            requested = requested,
            backdropBases = backdropBases,
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            primary = primary,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
        )
    }

    private fun clampXmbSilkWaveRibbons(
        requested: List<Pair<Color, Float>>,
        backdropBases: List<Color>,
        onSurface: Color,
        onSurfaceVariant: Color,
        primary: Color,
        textFloor: Double = WCAG_AA_TEXT,
        chromeFloor: Double = WCAG_AA_CHROME,
    ): List<XmbSilkWaveRibbonColors> {
        val requestedAlphas = requested.map { (ribbonBase, requestedFillAlpha) ->
            val fillReq = requestedFillAlpha.coerceIn(0f, 1f)
            val crestReq = (fillReq * XMB_WAVE_CREST_ALPHA_MULTIPLIER).coerceAtMost(XMB_WAVE_CREST_ALPHA_MAX)
            Triple(ribbonBase, fillReq, crestReq)
        }

        fun surfacePasses(surface: Color): Boolean = contrastRatio(onSurface, surface) >= textFloor &&
            contrastRatio(onSurfaceVariant, surface) >= textFloor &&
            contrastRatio(primary, surface) >= chromeFloor

        fun scaledRibbons(scale: Float): List<XmbSilkWaveRibbonColors> = requestedAlphas.map { (ribbonBase, fillReq, crestReq) ->
            XmbSilkWaveRibbonColors(
                fillColor = ribbonBase.copy(alpha = fillReq * scale),
                crestColor = ribbonBase.copy(alpha = crestReq * scale),
            )
        }

        fun compositeStatesPass(
            surface: Color,
            ribbons: List<XmbSilkWaveRibbonColors>,
            index: Int,
        ): Boolean {
            if (index == ribbons.size) return surfacePasses(surface)
            val ribbon = ribbons[index]
            val fillOnly = srcOverSrgb(ribbon.fillColor, surface)
            val crestOnly = srcOverSrgb(ribbon.crestColor, surface)
            val crestOverFill = srcOverSrgb(ribbon.crestColor, fillOnly)
            return compositeStatesPass(surface, ribbons, index + 1) &&
                compositeStatesPass(fillOnly, ribbons, index + 1) &&
                compositeStatesPass(crestOnly, ribbons, index + 1) &&
                compositeStatesPass(crestOverFill, ribbons, index + 1)
        }

        fun scalePasses(scale: Float): Boolean {
            val ribbons = scaledRibbons(scale)
            return backdropBases.all { base -> compositeStatesPass(base, ribbons, 0) }
        }

        if (scalePasses(1f)) {
            return scaledRibbons(1f)
        }
        if (!scalePasses(0f)) {
            return scaledRibbons(0f)
        }

        var lo = 0f
        var hi = 1f
        repeat(18) {
            val mid = (lo + hi) * 0.5f
            if (scalePasses(mid)) lo = mid else hi = mid
        }
        return scaledRibbons(lo)
    }

    /**
     * Resolves a contrast-clamped border color for `PreviewCardChrome.PSP_XMB_FROSTED` cards
     * starting from `colorScheme.outlineVariant` at [preferredAlpha] (`0.55f`) and raising alpha
     * minimally (or adjusting lightness if even opaque `outlineVariant` is below [minRatio]) so
     * the composited border meets at least [minRatio] (`3.0:1`) against both `background` and
     * `surfaceContainerLow`.
     */
    fun resolveXmbFrostedCardBorder(
        colorScheme: ColorScheme,
        preferredAlpha: Float = XMB_FROSTED_CARD_BORDER_PREFERRED_ALPHA,
        minRatio: Double = WCAG_AA_CHROME,
    ): Color {
        val baseOutline = colorScheme.outlineVariant.copy(alpha = 1f)
        val backgrounds = listOf(
            colorScheme.background.copy(alpha = 1f),
            colorScheme.surfaceContainerLow.copy(alpha = 1f),
        )
        val requestedAlpha = preferredAlpha.coerceIn(0f, 1f)
        if (requestedAlpha < 1f) {
            return resolveInteractiveBorderColor(
                borderColor = baseOutline.copy(alpha = requestedAlpha),
                backgrounds = backgrounds,
                minRatio = minRatio,
            )
        }
        val passesOpaque = backgrounds.all { bg -> contrastRatio(baseOutline, bg) >= minRatio }
        return if (passesOpaque) baseOutline else ensureMinContrastAgainstAll(baseOutline, backgrounds, minRatio)
    }

    /**
     * Returns the monochrome anchor ink (black for light surfaces, white for dark surfaces)
     * without requiring raw `Color.Black` / `Color.White` literals in UI files.
     */
    fun anchorInk(isLight: Boolean): Color = if (isLight) Color.Black else Color.White

    /**
     * Picks whichever monochrome extreme (white or black) has higher WCAG contrast against [bg].
     */
    fun highestContrastAnchor(bg: Color): Color {
        val opaqueBg = bg.copy(alpha = 1f)
        return if (contrastRatio(Color.White, opaqueBg) >= contrastRatio(Color.Black, opaqueBg)) {
            Color.White
        } else {
            Color.Black
        }
    }

    /**
     * Picks the best legible foreground on [container]: keeps [preferred] if it meets
     * [minRatio], otherwise tries [alternate], otherwise adjusts [preferred] via [ensureMinContrast].
     */
    fun bestOnColor(
        container: Color,
        preferred: Color,
        alternate: Color? = null,
        minRatio: Double = WCAG_AA_TEXT,
    ): Color {
        val bg = container.copy(alpha = 1f)
        val pref = preferred.copy(alpha = 1f)
        if (contrastRatio(pref, bg) >= minRatio) return pref
        if (alternate != null) {
            val alt = alternate.copy(alpha = 1f)
            if (contrastRatio(alt, bg) >= minRatio) return alt
        }
        return ensureMinContrast(pref, bg, minRatio)
    }

    private fun lerpSrgb(fg: Color, target: Color, t: Float): Color {
        val f = t.coerceIn(0f, 1f)
        return Color(
            red = fg.red + (target.red - fg.red) * f,
            green = fg.green + (target.green - fg.green) * f,
            blue = fg.blue + (target.blue - fg.blue) * f,
            alpha = 1f,
        )
    }

    private fun searchToward(fg: Color, target: Color, bg: Color, minRatio: Double): Color? {
        if (contrastRatio(target, bg) < minRatio) return null
        var lo = 0f
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            val c = lerpSrgb(fg, target, mid)
            if (contrastRatio(c, bg) >= minRatio) hi = mid else lo = mid
        }
        return lerpSrgb(fg, target, hi)
    }

    private fun searchTowardAll(fg: Color, target: Color, bgs: List<Color>, minRatio: Double): Color? {
        if (bgs.any { contrastRatio(target, it) < minRatio }) return null
        var lo = 0f
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            val c = lerpSrgb(fg, target, mid)
            if (bgs.all { contrastRatio(c, it) >= minRatio }) hi = mid else lo = mid
        }
        return lerpSrgb(fg, target, hi)
    }
}

/**
 * Contrast-verified color tokens for a matched chat keyword alert surface, border,
 * body text, inline keyword span, and non-color alert badge.
 *
 * All surface tokens are opaque composited colors computed via [ColorContrast.blend]
 * so WCAG 2.2 AA contrast ratios (>= 4.5:1 text, >= 3.0:1 borders and icons) hold
 * deterministically across every Linkpoint palette and layout pack.
 */
@Immutable
data class ResolvedKeywordAlertStyle(
    val rawAccent: Color,
    val bubbleSurface: Color,
    val historicalBubbleSurface: Color,
    val bubbleBorder: Color,
    val historicalBubbleBorder: Color,
    val bodyText: Color,
    val historicalBodyText: Color,
    val spanBackground: Color,
    val spanForeground: Color,
    val badgeContainer: Color,
    val badgeBorder: Color,
    val badgeContent: Color,
    val accentIcon: Color,
    val chipAccent: Color,
)

/**
 * Pure-Kotlin WCAG 2.2 AA style resolver for custom chat keyword alerts.
 *
 * Contains zero Android framework imports so JVM unit tests can exhaustively verify
 * every [KeywordHighlightStyle] across all palettes and layout packs.
 */
object KeywordAlertStyleResolver {
    const val BUBBLE_TINT_ALPHA: Float = 0.14f
    const val HISTORICAL_BUBBLE_TINT_ALPHA: Float = 0.08f
    const val SPAN_TINT_ALPHA: Float = 0.14f
    const val BADGE_TINT_ALPHA: Float = 0.20f

    /** Returns the unadjusted palette accent slot for [style]. */
    fun rawAccent(
        style: KeywordHighlightStyle,
        colorScheme: ColorScheme,
        linkpointColors: LinkpointColors,
    ): Color = when (style) {
        KeywordHighlightStyle.AMBER -> linkpointColors.warn
        KeywordHighlightStyle.PRIMARY -> colorScheme.primary
        KeywordHighlightStyle.TERTIARY -> colorScheme.tertiary
        KeywordHighlightStyle.ERROR -> colorScheme.error
    }

    /**
     * Resolves contrast-verified keyword alert tokens for [style] against [baseSurface]
     * using the active [colorScheme] and [linkpointColors].
     */
    fun resolve(
        style: KeywordHighlightStyle,
        colorScheme: ColorScheme,
        linkpointColors: LinkpointColors,
        baseSurface: Color = colorScheme.surfaceContainer,
        highContrast: Boolean = false,
    ): ResolvedKeywordAlertStyle = resolveFromAccent(
        rawAccent = rawAccent(style, colorScheme, linkpointColors),
        baseSurface = baseSurface,
        onSurface = colorScheme.onSurface,
        highContrast = highContrast,
    )

    /**
     * Resolves contrast-verified keyword alert tokens from an arbitrary [rawAccent]
     * against [baseSurface] and preferred text color [onSurface].
     */
    fun resolveFromAccent(
        rawAccent: Color,
        baseSurface: Color,
        onSurface: Color,
        highContrast: Boolean = false,
    ): ResolvedKeywordAlertStyle {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val opaqueAccent = rawAccent.copy(alpha = 1f)
        val opaqueBase = baseSurface.copy(alpha = 1f)
        val opaqueOnSurface = onSurface.copy(alpha = 1f)
        val fallbackInk = if (ColorContrast.relativeLuminance(opaqueBase) < 0.35) {
            Color.White
        } else {
            Color.Black
        }

        val bubbleSurface = blendAlertSurface(opaqueBase, opaqueAccent, BUBBLE_TINT_ALPHA, textFloor, highContrast)
        val historicalBubbleSurface = blendAlertSurface(opaqueBase, opaqueAccent, HISTORICAL_BUBBLE_TINT_ALPHA, textFloor, highContrast)
        val spanBackground = blendAlertSurface(bubbleSurface, opaqueAccent, SPAN_TINT_ALPHA, textFloor, highContrast)
        val badgeContainer = blendAlertSurface(bubbleSurface, opaqueAccent, BADGE_TINT_ALPHA, textFloor, highContrast)

        val bodyText = ColorContrast.bestOnColor(
            container = bubbleSurface,
            preferred = opaqueOnSurface,
            alternate = fallbackInk,
            minRatio = textFloor,
        )
        val historicalBodyText = ColorContrast.bestOnColor(
            container = historicalBubbleSurface,
            preferred = opaqueOnSurface,
            alternate = fallbackInk,
            minRatio = textFloor,
        )
        val spanForeground = ColorContrast.ensureMinContrast(
            fg = opaqueAccent,
            bg = spanBackground,
            minRatio = textFloor,
        )
        val bubbleBorder = ColorContrast.ensureMinContrastAgainstBoth(
            fg = opaqueAccent,
            bg1 = opaqueBase,
            bg2 = bubbleSurface,
            minRatio = chromeFloor,
        )
        val historicalBubbleBorder = ColorContrast.ensureMinContrastAgainstBoth(
            fg = opaqueAccent,
            bg1 = opaqueBase,
            bg2 = historicalBubbleSurface,
            minRatio = chromeFloor,
        )
        val badgeBorder = ColorContrast.ensureMinContrastAgainstBoth(
            fg = opaqueAccent,
            bg1 = bubbleSurface,
            bg2 = badgeContainer,
            minRatio = chromeFloor,
        )
        val badgeContent = ColorContrast.ensureMinContrast(
            fg = opaqueAccent,
            bg = badgeContainer,
            minRatio = textFloor,
        )
        val accentIcon = ColorContrast.ensureMinContrastAgainstBoth(
            fg = opaqueAccent,
            bg1 = badgeContainer,
            bg2 = bubbleSurface,
            minRatio = chromeFloor,
        )
        val chipAccent = ColorContrast.ensureMinContrast(
            fg = opaqueAccent,
            bg = opaqueBase,
            minRatio = chromeFloor,
        )

        return ResolvedKeywordAlertStyle(
            rawAccent = opaqueAccent,
            bubbleSurface = bubbleSurface,
            historicalBubbleSurface = historicalBubbleSurface,
            bubbleBorder = bubbleBorder,
            historicalBubbleBorder = historicalBubbleBorder,
            bodyText = bodyText,
            historicalBodyText = historicalBodyText,
            spanBackground = spanBackground,
            spanForeground = spanForeground,
            badgeContainer = badgeContainer,
            badgeBorder = badgeBorder,
            badgeContent = badgeContent,
            accentIcon = accentIcon,
            chipAccent = chipAccent,
        )
    }

    private fun blendAlertSurface(
        base: Color,
        accent: Color,
        targetAlpha: Float,
        minTextFloor: Double,
        highContrast: Boolean,
    ): Color {
        val candidate = ColorContrast.blend(base, accent, targetAlpha)
        if (!highContrast) return candidate
        fun maxContrast(surface: Color): Double = maxOf(
            ColorContrast.contrastRatio(Color.White, surface),
            ColorContrast.contrastRatio(Color.Black, surface),
        )
        if (maxContrast(candidate) >= minTextFloor) return candidate
        var lo = 0f
        var hi = targetAlpha
        repeat(12) {
            val mid = (lo + hi) * 0.5f
            if (maxContrast(ColorContrast.blend(base, accent, mid)) >= minTextFloor) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return ColorContrast.blend(base, accent, lo)
    }
}
