package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

data class ResolvedControlAndSegmentTokens(
    val chipActiveBg: Color,
    val chipActiveFg: Color,
    val chipInactiveBg: Color,
    val chipInactiveFg: Color,
    val chipBorderColor: Color,
    val segActiveBg: Color,
    val segActiveFg: Color,
    val segInactiveBg: Color,
    val segInactiveFg: Color,
    val inputContainer: Color,
    val inputFocusedBorder: Color,
    val inputUnfocusedBorder: Color,
    val inputTextColor: Color,
    val inputPlaceholderColor: Color,
    val inputFocusedLabelColor: Color,
    val inputSupportingTextColor: Color,
    val controlTrackOn: Color,
    val controlTrackOff: Color,
    val controlThumbOn: Color,
    val controlThumbOff: Color,
    val controlBorder: Color,
    val focusRingColor: Color,
    val focusRingHaloColor: Color,
)

fun resolveControlAndSegmentTokens(
    layout: LayoutPack,
    look: LayoutLook,
    chromeProfile: ChromeProfile,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    cardContrastSurface: Color,
    panelSurface: Color,
    headerBg: Color,
    isFrosted: Boolean,
    isGloss: Boolean,
    surfaceTreatment: SurfaceTreatment = when {
        isFrosted -> SurfaceTreatment.FROSTED
        isGloss -> SurfaceTreatment.GLOSS
        else -> SurfaceTreatment.STANDARD
    },
    glossHighlight: Color,
    frostedCardEnvelope: List<Color>,
    paletteOverlayEnabled: Boolean,
    paletteOverlayColor: Color,
    paletteOverlayOpacity: Float,
    paletteOverlayBlendMode: String?,
    textFloor: Double,
    chromeFloor: Double,
): ResolvedControlAndSegmentTokens {
    val chipActiveBg = colorScheme.primary
    val chipActiveFg = if (isGloss) {
        ColorContrast.bestOnGlossedColor(
            base = chipActiveBg,
            highlight = glossHighlight,
            preferred = colorScheme.onPrimary,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(chipActiveBg, colorScheme.onPrimary, colorScheme.onSurface, textFloor)
    }
    val chipInactiveBg = when (look.card) {
        CardStyle.CAP -> colorScheme.surfaceContainerHigh
        CardStyle.BOX -> if (!layout.uppercaseHeaders) colorScheme.surfaceContainerHigh else colorScheme.background
        CardStyle.CRT -> colorScheme.background
        CardStyle.TONAL -> colorScheme.surfaceContainerHighest
        else -> colorScheme.surfaceContainerHigh
    }
    val frostedChipInactiveEnvelope = if (isFrosted) {
        val overlaidChipBg = applyPaletteOverlayIfEnabled(chipInactiveBg, paletteOverlayEnabled, paletteOverlayColor, paletteOverlayOpacity, paletteOverlayBlendMode)
        val frostedChipTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = overlaidChipBg,
            alpha = 0.76f,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            minTextContrast = textFloor,
            accent = colorScheme.primary,
        )
        val frostedCompactChipTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = overlaidChipBg,
            alpha = 0.74f,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = 0.80f,
            minTextContrast = textFloor,
            accent = colorScheme.primary,
        )
        listOf(chipInactiveBg) + frostedCardEnvelope + ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedChipTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            accent = colorScheme.primary,
        ) + ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedCompactChipTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = 0.80f,
            accent = colorScheme.primary,
        )
    } else {
        emptyList()
    }
    val chipInactiveBackdrops = ColorContrast.surfaceContrastBackdrops(
        baseSurface = chipInactiveBg,
        surfaceTreatment = surfaceTreatment,
        colorScheme = colorScheme,
        specularHighlight = if (isGloss) glossHighlight else extra.specularHighlight,
        frostedBackdrops = frostedChipInactiveEnvelope,
    )
    val chipInactiveFg = if (isGloss) {
        ColorContrast.bestOnGlossedColor(
            base = chipInactiveBg,
            highlight = glossHighlight,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            chipInactiveBackdrops,
            textFloor,
        )
    }
    val rawChipBorder = if (
        look.card == CardStyle.CAP ||
        look.card == CardStyle.CHAMFER ||
        chromeProfile == ChromeProfile.TERMINAL_CRT
    ) {
        colorScheme.primary
    } else {
        colorScheme.outlineVariant
    }
    val chipBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        rawChipBorder,
        chipInactiveBackdrops,
        chromeFloor,
    )

    val segActiveBg = when (look.seg) {
        SegStyle.FILL -> colorScheme.primary
        SegStyle.PIVOT, SegStyle.TEXT -> Color.Transparent
    }
    val segActiveFg = when (look.seg) {
        SegStyle.FILL -> if (isFrosted) {
            val segActiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = segActiveBg,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = ColorContrast.isLightSurface(segActiveBg),
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = textFloor,
                accent = colorScheme.primary,
            )
            ColorContrast.ensureMinContrastAgainstAll(
                chipActiveFg,
                segActiveEnvelope,
                textFloor,
            )
        } else {
            chipActiveFg
        }

        SegStyle.PIVOT, SegStyle.TEXT -> when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                listOf(colorScheme.surface) + frostedCardEnvelope,
                textFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                colorScheme.primary,
                colorScheme.surface,
                ColorContrast.aeroGlossCompositedSurface(colorScheme.surface, glossHighlight),
                textFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.primary,
                colorScheme.surface,
                textFloor,
            )
        }
    }
    val segInactiveBg = when (look.seg) {
        SegStyle.FILL -> colorScheme.surfaceContainerLow
        SegStyle.PIVOT, SegStyle.TEXT -> Color.Transparent
    }
    val segInactiveRefBg = if (segInactiveBg == Color.Transparent) colorScheme.surface else segInactiveBg
    val segInactiveFg = when {
        isFrosted -> {
            val segInactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = segInactiveRefBg,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = textFloor,
                accent = colorScheme.primary,
            ) + ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = segInactiveRefBg,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = textFloor,
                accent = colorScheme.primary,
            ) + frostedCardEnvelope
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurfaceVariant,
                segInactiveEnvelope,
                textFloor,
            )
        }

        isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
            colorScheme.onSurfaceVariant,
            segInactiveRefBg,
            ColorContrast.aeroGlossCompositedSurface(segInactiveRefBg, glossHighlight),
            textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            colorScheme.onSurfaceVariant,
            segInactiveRefBg,
            textFloor,
        )
    }

    // Input field tokens
    val inputContainer = when (look.card) {
        CardStyle.CAP -> colorScheme.surfaceContainerLow
        CardStyle.BOX -> if (!layout.uppercaseHeaders) colorScheme.surfaceContainerLow else colorScheme.background
        CardStyle.CRT -> colorScheme.background
        CardStyle.TONAL -> colorScheme.surfaceContainerHighest
        else -> colorScheme.surfaceContainerLowest
    }
    val inputFrostedEnvelope = if (isFrosted) {
        ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = inputContainer,
            alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            overlayColor = paletteOverlayColor,
            overlayOpacity = paletteOverlayOpacity,
            overlayBlendMode = paletteOverlayBlendMode,
            minTextContrast = textFloor,
            accent = colorScheme.primary,
        ) + frostedCardEnvelope
    } else {
        emptyList()
    }
    val rawInputUnfocusedBorder = if (
        look.card == CardStyle.CAP ||
        chromeProfile == ChromeProfile.TERMINAL_CRT
    ) {
        colorScheme.primary
    } else {
        colorScheme.outlineVariant
    }
    val inputFocusedBorder = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            inputFrostedEnvelope,
            chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.primary,
            inputContainer,
            chromeFloor,
        )
    }
    val inputUnfocusedBorder = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            rawInputUnfocusedBorder,
            inputFrostedEnvelope,
            chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            rawInputUnfocusedBorder,
            inputContainer,
            chromeFloor,
        )
    }
    val inputTextColor = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            inputFrostedEnvelope,
            textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            inputContainer,
            textFloor,
        )
    }
    val inputPlaceholderColor = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurfaceVariant,
            inputFrostedEnvelope,
            textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.onSurfaceVariant,
            inputContainer,
            textFloor,
        )
    }
    val inputFocusedLabelColor = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            inputFrostedEnvelope,
            textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.primary,
            inputContainer,
            textFloor,
        )
    }
    val inputSupportingTextColor = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurfaceVariant,
            inputFrostedEnvelope,
            textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.onSurfaceVariant,
            inputContainer,
            textFloor,
        )
    }

    // Control indicator tokens (Switch / Checkbox / Radio / Slider)
    val baseControlTrackOn = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            frostedCardEnvelope,
            chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.primary,
            cardContrastSurface,
            chromeFloor,
        )
    }
    // Under high-contrast (textFloor = 7:1), ensureMinContrast(..., chromeFloor = 4.5) can land in a
    // mid-luminance band where neither White nor Black achieves textFloor against controlTrackOn.
    // Push controlTrackOn further away from cardContrastSurface so controlThumbOn can reach textFloor.
    val controlTrackOn = ColorContrast.ensureBestOnColorContrast(
        surface = baseControlTrackOn,
        backdrop = cardContrastSurface,
        minOnRatio = textFloor,
    )
    val controlTrackOff = colorScheme.surfaceContainerHighest
    val controlThumbOn = ColorContrast.bestOnColor(
        controlTrackOn,
        colorScheme.onPrimary,
        colorScheme.background,
        textFloor,
    )
    val controlThumbOff = ColorContrast.bestOnColor(
        controlTrackOff,
        colorScheme.onSurface,
        colorScheme.onSurfaceVariant,
        textFloor,
    )
    val rawControlBorder = if (chromeProfile == ChromeProfile.TERMINAL_CRT) {
        colorScheme.primary
    } else {
        colorScheme.outline
    }
    val controlBorder = if (isFrosted) {
        ColorContrast.ensureMinContrastAgainstAll(
            rawControlBorder,
            frostedCardEnvelope,
            chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            rawControlBorder,
            cardContrastSurface,
            chromeFloor,
        )
    }
    // Focus indicator tokens (WCAG 2.2 SC 2.4.7 / SC 1.4.11 / Techniques G195 & C40)
    val (focusRingColor, focusRingHaloColor) = resolveFocusRingPair(
        preferred = colorScheme.primary,
        cardSurface = cardContrastSurface,
        panelSurface = panelSurface,
        headerBackground = headerBg,
        minRatio = chromeFloor,
    )
    return ResolvedControlAndSegmentTokens(
        chipActiveBg = chipActiveBg,
        chipActiveFg = chipActiveFg,
        chipInactiveBg = chipInactiveBg,
        chipInactiveFg = chipInactiveFg,
        chipBorderColor = chipBorderColor,
        segActiveBg = segActiveBg,
        segActiveFg = segActiveFg,
        segInactiveBg = segInactiveBg,
        segInactiveFg = segInactiveFg,
        inputContainer = inputContainer,
        inputFocusedBorder = inputFocusedBorder,
        inputUnfocusedBorder = inputUnfocusedBorder,
        inputTextColor = inputTextColor,
        inputPlaceholderColor = inputPlaceholderColor,
        inputFocusedLabelColor = inputFocusedLabelColor,
        inputSupportingTextColor = inputSupportingTextColor,
        controlTrackOn = controlTrackOn,
        controlTrackOff = controlTrackOff,
        controlThumbOn = controlThumbOn,
        controlThumbOff = controlThumbOff,
        controlBorder = controlBorder,
        focusRingColor = focusRingColor,
        focusRingHaloColor = focusRingHaloColor,
    )
}

private const val FOCUS_RING_PAIR_MIN_CONTRAST = 9.0

/**
 * Resolves a WCAG 2.2 Technique G195 / C40 two-color focus indicator pair
 * (`focusRingColor`, `focusRingHaloColor`) such that:
 * 1. `focusRingColor` meets `>= minRatio` (3.0:1 in standard mode, 4.5:1 in high-contrast mode)
 *    against [cardSurface] (and against [panelSurface] and [headerBackground] whenever a single
 *    color can satisfy all three).
 * 2. `focusRingHaloColor` meets `>= 9.0:1` ([FOCUS_RING_PAIR_MIN_CONTRAST]) against
 *    `focusRingColor` so `max(contrast(ring, bg), contrast(halo, bg)) >= sqrt(9.0) = 3.0:1`
 *    holds against any opaque background color, including colored LCARS navigation rail blocks.
 * 3. For every surface in `[cardSurface, panelSurface, headerBackground]`, the two-color
 *    indicator guarantees `max(contrast(ring, bg), contrast(halo, bg)) >= minRatio`.
 */
private fun resolveFocusRingPair(
    preferred: Color,
    cardSurface: Color,
    panelSurface: Color,
    headerBackground: Color,
    minRatio: Double = ColorContrast.WCAG_AA_CHROME,
): Pair<Color, Color> {
    val surfaces = listOf(cardSurface, panelSurface, headerBackground).map { it.copy(alpha = 1f) }
    val allSatisfied = ColorContrast.ensureMinContrastAgainstAll(preferred, surfaces, minRatio)
    var ring = if (surfaces.all { ColorContrast.contrastRatio(allSatisfied, it) >= minRatio }) {
        allSatisfied
    } else {
        // When surfaces span dark + accent/light extremes (e.g. LCARS or Win95 sweep headers),
        // anchor the primary ring on cardSurface with >= max(4.5, minRatio) contrast so it stays vibrant
        // and the contrasting halo guarantees >= minRatio visibility against every surface (C40).
        ColorContrast.ensureMinContrast(preferred, cardSurface, maxOf(ColorContrast.WCAG_AA_TEXT, minRatio))
    }
    var halo = ColorContrast.ensureMinContrast(
        cardSurface,
        ring,
        FOCUS_RING_PAIR_MIN_CONTRAST,
    )
    val needsPairFallback = ColorContrast.contrastRatio(halo, ring) < FOCUS_RING_PAIR_MIN_CONTRAST ||
        surfaces.any {
            maxOf(
                ColorContrast.contrastRatio(ring, it),
                ColorContrast.contrastRatio(halo, it),
            ) < minRatio
        }
    if (needsPairFallback) {
        ring = ColorContrast.ensureMinContrast(preferred, cardSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
        halo = if (
            ColorContrast.contrastRatio(ColorContrast.BLACK, ring) >=
            ColorContrast.contrastRatio(ColorContrast.WHITE, ring)
        ) {
            ColorContrast.BLACK
        } else {
            ColorContrast.WHITE
        }
        if (ColorContrast.contrastRatio(halo, ring) < FOCUS_RING_PAIR_MIN_CONTRAST) {
            ring = ColorContrast.ensureMinContrast(ring, halo, FOCUS_RING_PAIR_MIN_CONTRAST)
        }
    }
    return ring to halo
}

/**
 * Resolves canonical retro control bevel tokens for [NavChrome.WIN95_CLASSIC]
 * (2dp double bevel) and [NavChrome.WINAMP_CLASSIC] (1.25dp single bevel), including
 * raised/sunken polarities and 28dp × 28dp 0dp-radius close button geometry.
 */
fun resolveRetroControlBevel(layout: LayoutPack): RetroControlBevelTokens = when (layout.navChrome) {
    NavChrome.WIN95_CLASSIC -> RetroControlBevelTokens(
        enabled = true,
        thickness = 2.dp,
        doubleBevel = true,
        raisedPolarity = true,
        sunkenPolarity = false,
        closeButtonSize = 28.dp,
        closeButtonCornerRadius = 0.dp,
        compactThickness = 1.dp,
    )

    NavChrome.WINAMP_CLASSIC -> RetroControlBevelTokens(
        enabled = true,
        thickness = 1.25.dp,
        doubleBevel = false,
        raisedPolarity = true,
        sunkenPolarity = false,
        closeButtonSize = 28.dp,
        closeButtonCornerRadius = 0.dp,
        compactThickness = 1.25.dp,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.TOP_PIVOT,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.PIP_BOY,
    NavChrome.STARGATE_COMMAND,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.SKEUOMORPH,
    NavChrome.CYBERPUNK,
    -> RetroControlBevelTokens(
        enabled = false,
        thickness = 0.dp,
        doubleBevel = false,
        raisedPolarity = true,
        sunkenPolarity = false,
        closeButtonSize = 28.dp,
        closeButtonCornerRadius = 0.dp,
        compactThickness = 0.dp,
    )
}

/** Resolves semantic switch/control track shape for a [LayoutPack]. */
fun resolveControlTrackShape(layout: LayoutPack): Shape = when (layout.navChrome) {
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.LEFT_RAIL,
    -> RectangleShape

    NavChrome.CYBERPUNK -> cyberpunkChamferShape(4.dp)

    NavChrome.STARGATE_COMMAND -> CutCornerShape(4.dp)

    NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

    NavChrome.PIP_BOY,
    NavChrome.BOTTOM_EDITORIAL,
    -> RoundedCornerShape(2.dp)

    NavChrome.COMPACT_DOCK -> RoundedCornerShape(6.dp)

    NavChrome.SKEUOMORPH,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.LIQUID_GLASS,
    NavChrome.PSP_XMB,
    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.M3_EXPRESSIVE,
    -> LookResolver.PILL_CORNER_SHAPE
}

private val ART_DECO_DIAMOND_SHAPE: Shape = CutCornerShape(50)

/** Resolves semantic switch/slider thumb shape for a [LayoutPack]. */
fun resolveControlThumbShape(layout: LayoutPack): Shape = when (layout.navChrome) {
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    -> RectangleShape

    NavChrome.LEFT_RAIL -> ART_DECO_DIAMOND_SHAPE

    NavChrome.CYBERPUNK -> cyberpunkChamferShape(3.dp)

    NavChrome.STARGATE_COMMAND -> CutCornerShape(3.dp)

    NavChrome.BOTTOM_TERMINAL,
    NavChrome.BOTTOM_EDITORIAL,
    -> RoundedCornerShape(2.dp)

    NavChrome.PIP_BOY -> RoundedCornerShape(1.dp)

    NavChrome.SKEUOMORPH,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.LIQUID_GLASS,
    NavChrome.PSP_XMB,
    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.M3_EXPRESSIVE,
    -> CircleShape
}

/** Resolves semantic checkbox shape for a [LayoutPack]. */
fun resolveCheckboxShape(layout: LayoutPack): Shape = when (layout.navChrome) {
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    -> RectangleShape

    NavChrome.LEFT_RAIL -> ART_DECO_DIAMOND_SHAPE

    NavChrome.CYBERPUNK -> cyberpunkChamferShape(4.dp)

    NavChrome.STARGATE_COMMAND -> CutCornerShape(4.dp)

    NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

    NavChrome.PIP_BOY,
    NavChrome.BOTTOM_EDITORIAL,
    -> RoundedCornerShape(2.dp)

    NavChrome.LCARS_SPLIT_FRAME -> LookResolver.PILL_CORNER_SHAPE

    NavChrome.COMPACT_DOCK -> RoundedCornerShape(4.dp)

    NavChrome.SKEUOMORPH,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.LIQUID_GLASS,
    -> RoundedCornerShape(6.dp)

    NavChrome.PSP_XMB,
    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    -> RoundedCornerShape(5.dp)
}

/** Resolves semantic radio indicator shape for a [LayoutPack]. */
fun resolveRadioShape(layout: LayoutPack): Shape = when (layout.navChrome) {
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    -> RectangleShape

    NavChrome.LEFT_RAIL -> ART_DECO_DIAMOND_SHAPE

    NavChrome.CYBERPUNK -> cyberpunkChamferShape(5.dp)

    NavChrome.STARGATE_COMMAND -> CutCornerShape(5.dp)

    NavChrome.LCARS_SPLIT_FRAME -> LookResolver.PILL_CORNER_SHAPE

    NavChrome.PIP_BOY,
    NavChrome.BOTTOM_EDITORIAL,
    -> RoundedCornerShape(2.dp)

    NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

    NavChrome.SKEUOMORPH,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.LIQUID_GLASS,
    NavChrome.PSP_XMB,
    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.M3_EXPRESSIVE,
    -> CircleShape
}

/** Resolves semantic slider track style for a [LayoutPack]. */
fun resolveSliderTrackStyle(layout: LayoutPack): SliderTrackStyle = when (layout.navChrome) {
    // Legacy v1/v2 exempted packs where v2 controlProfile overrides canonical v1 sliderTrackStyle.
    NavChrome.WIN95_CLASSIC -> SliderTrackStyle.SHARP

    NavChrome.PSP_XMB -> SliderTrackStyle.ROUNDED

    // Non-exempted packs (including MAC_AQUA, ORBITAL_HUD, and WINAMP_CLASSIC) consume the generated contract token.
    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.BRUTALIST,
    NavChrome.COMPACT_DOCK,
    NavChrome.CYBERPUNK,
    NavChrome.FRUTIGER_AERO,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.MAC_AQUA,
    NavChrome.ORBITAL_HUD,
    NavChrome.PIP_BOY,
    NavChrome.SKEUOMORPH,
    NavChrome.STARGATE_COMMAND,
    NavChrome.SWISS_GRID,
    NavChrome.TOP_PIVOT,
    NavChrome.WINAMP_CLASSIC,
    -> layout.sliderTrackStyle
}

/** Resolves semantic avatar clip shape for a [LayoutPack]. */
fun resolveAvatarClipShape(layout: LayoutPack): Shape = when (layout.navChrome) {
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.PIP_BOY,
    NavChrome.TOP_PIVOT,
    NavChrome.LEFT_RAIL,
    NavChrome.WIN95_CLASSIC,
    -> RectangleShape

    NavChrome.CYBERPUNK -> cyberpunkChamferShape(6.dp)

    NavChrome.STARGATE_COMMAND -> CutCornerShape(6.dp)

    NavChrome.SKEUOMORPH -> RoundedCornerShape(10.dp)

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    -> CircleShape
}

/**
 * Exhaustively resolves the [SkinControlProfile] for every [NavChrome] layout pack.
 * Uses an exhaustive `when (layout.navChrome)` with no `else` branch so adding a new
 * layout pack fails compilation until its native control treatments are explicitly configured.
 */
fun resolveControlProfile(
    layout: LayoutPack,
    highContrast: Boolean = false,
): SkinControlProfile {
    val trackStyle = resolveSliderTrackStyle(layout)
    val effectiveSurfaceTreatment = LookResolver.effectiveSurfaceTreatment(layout, highContrast)
    return when (layout.navChrome) {
        NavChrome.PIP_BOY -> SkinControlProfile(
            switchStyle = SwitchControlStyle.TERMINAL_BRACKET,
            checkboxStyle = CheckboxControlStyle.TERMINAL_BOX,
            radioStyle = RadioControlStyle.TERMINAL_RING,
            sliderThumbStyle = SliderThumbStyle.TERMINAL_BLOCK,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SEGMENTED_BLOCKS,
        )

        NavChrome.BOTTOM_TERMINAL -> SkinControlProfile(
            switchStyle = SwitchControlStyle.TERMINAL_BRACKET,
            checkboxStyle = CheckboxControlStyle.TERMINAL_BOX,
            radioStyle = RadioControlStyle.TERMINAL_RING,
            sliderThumbStyle = SliderThumbStyle.TERMINAL_BLOCK,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SEGMENTED_BLOCKS,
        )

        NavChrome.TOP_PIVOT -> SkinControlProfile(
            switchStyle = SwitchControlStyle.METRO_BLOCK,
            checkboxStyle = CheckboxControlStyle.METRO_SQUARE,
            radioStyle = RadioControlStyle.METRO_RING,
            sliderThumbStyle = SliderThumbStyle.METRO_BAR,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SHARP_BLOCK,
        )

        NavChrome.LCARS_SPLIT_FRAME -> SkinControlProfile(
            switchStyle = SwitchControlStyle.LCARS_PILL,
            checkboxStyle = CheckboxControlStyle.LCARS_PILL,
            radioStyle = RadioControlStyle.LCARS_PILL,
            sliderThumbStyle = SliderThumbStyle.LCARS_PILL,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SEGMENTED_PILLS,
        )

        NavChrome.STARGATE_COMMAND -> SkinControlProfile(
            switchStyle = SwitchControlStyle.STARGATE_CHAMFER,
            checkboxStyle = CheckboxControlStyle.STARGATE_CHAMFER,
            radioStyle = RadioControlStyle.STARGATE_CHAMFER,
            sliderThumbStyle = SliderThumbStyle.STARGATE_CHAMFER,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.STARGATE_CHEVRONS,
        )

        NavChrome.WINAMP_CLASSIC -> SkinControlProfile(
            switchStyle = SwitchControlStyle.WINAMP_LED,
            checkboxStyle = CheckboxControlStyle.WINAMP_LED,
            radioStyle = RadioControlStyle.WINAMP_LED,
            sliderThumbStyle = SliderThumbStyle.WINAMP_FADER,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.RETRO_BEVEL,
        )

        NavChrome.WIN95_CLASSIC -> SkinControlProfile(
            switchStyle = SwitchControlStyle.WIN95_BEVEL,
            checkboxStyle = CheckboxControlStyle.WIN95_INSET,
            radioStyle = RadioControlStyle.WIN95_INSET,
            sliderThumbStyle = SliderThumbStyle.WIN95_BEVEL,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.RETRO_BEVEL,
        )

        NavChrome.FRUTIGER_AERO -> SkinControlProfile(
            switchStyle = SwitchControlStyle.AERO_GLOSS,
            checkboxStyle = CheckboxControlStyle.AERO_GLOSS,
            radioStyle = RadioControlStyle.AERO_GLOSS,
            sliderThumbStyle = SliderThumbStyle.AQUA_ORB,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.GLASS_SPECULAR,
        )

        NavChrome.MAC_AQUA -> SkinControlProfile(
            switchStyle = SwitchControlStyle.AQUA_GEL,
            checkboxStyle = CheckboxControlStyle.AQUA_GEL,
            radioStyle = RadioControlStyle.AQUA_GEL,
            sliderThumbStyle = SliderThumbStyle.AQUA_ORB,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.MAC_AQUA_GEL,
        )

        NavChrome.LIQUID_GLASS -> if (effectiveSurfaceTreatment == SurfaceTreatment.FROSTED) {
            SkinControlProfile(
                switchStyle = SwitchControlStyle.FROSTED_GLASS,
                checkboxStyle = CheckboxControlStyle.FROSTED_GLASS,
                radioStyle = RadioControlStyle.FROSTED_GLASS,
                sliderThumbStyle = SliderThumbStyle.FROSTED_GLASS,
                sliderTrackStyle = trackStyle,
                progressStyle = SkinProgressStyle.GLASS_SPECULAR,
            )
        } else {
            SkinControlProfile(
                switchStyle = SwitchControlStyle.DOCK_PILL,
                checkboxStyle = CheckboxControlStyle.DOCK_ROUNDED,
                radioStyle = RadioControlStyle.DOCK_RING,
                sliderThumbStyle = SliderThumbStyle.DOCK_ORB,
                sliderTrackStyle = trackStyle,
                progressStyle = SkinProgressStyle.SOFT_ROUNDED,
            )
        }

        NavChrome.PSP_XMB -> SkinControlProfile(
            switchStyle = SwitchControlStyle.XMB_LINE,
            checkboxStyle = CheckboxControlStyle.XMB_GLOW,
            radioStyle = RadioControlStyle.XMB_RING,
            sliderThumbStyle = SliderThumbStyle.XMB_ORB,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.GLASS_SPECULAR,
        )

        NavChrome.SWISS_GRID -> SkinControlProfile(
            switchStyle = SwitchControlStyle.SWISS_HAIRLINE,
            checkboxStyle = CheckboxControlStyle.SWISS_HAIRLINE,
            radioStyle = RadioControlStyle.SWISS_SQUARE,
            sliderThumbStyle = SliderThumbStyle.SWISS_BAR,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.HAIRLINE_RULE,
        )

        NavChrome.BRUTALIST -> SkinControlProfile(
            switchStyle = SwitchControlStyle.BRUTALIST_BLOCK,
            checkboxStyle = CheckboxControlStyle.BRUTALIST_BLOCK,
            radioStyle = RadioControlStyle.BRUTALIST_SQUARE,
            sliderThumbStyle = SliderThumbStyle.BRUTALIST_BLOCK,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SHARP_BLOCK,
        )

        NavChrome.SKEUOMORPH -> SkinControlProfile(
            switchStyle = SwitchControlStyle.SKEUOMORPH_GROOVE,
            checkboxStyle = CheckboxControlStyle.SKEUOMORPH_WELL,
            radioStyle = RadioControlStyle.SKEUOMORPH_WELL,
            sliderThumbStyle = SliderThumbStyle.SKEUOMORPH_KNOB,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SKEUOMORPH_GROOVE,
        )

        NavChrome.CYBERPUNK -> SkinControlProfile(
            switchStyle = SwitchControlStyle.CYBERPUNK_HUD,
            checkboxStyle = CheckboxControlStyle.CYBERPUNK_HUD,
            radioStyle = RadioControlStyle.CYBERPUNK_HUD,
            sliderThumbStyle = SliderThumbStyle.CYBERPUNK_HUD,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.CHAMFERED_HUD,
        )

        NavChrome.LEFT_RAIL -> SkinControlProfile(
            switchStyle = SwitchControlStyle.ART_DECO_DIAMOND,
            checkboxStyle = CheckboxControlStyle.ART_DECO_DIAMOND,
            radioStyle = RadioControlStyle.ART_DECO_DIAMOND,
            sliderThumbStyle = SliderThumbStyle.ART_DECO_DIAMOND,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.HAIRLINE_RULE,
        )

        NavChrome.BOTTOM_EDITORIAL -> SkinControlProfile(
            switchStyle = SwitchControlStyle.EDITORIAL_RULE,
            checkboxStyle = CheckboxControlStyle.EDITORIAL_RULE,
            radioStyle = RadioControlStyle.EDITORIAL_SQUARE,
            sliderThumbStyle = SliderThumbStyle.EDITORIAL_MARKER,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.HAIRLINE_RULE,
        )

        NavChrome.ORBITAL_HUD -> SkinControlProfile(
            switchStyle = SwitchControlStyle.ORBITAL_BEACON,
            checkboxStyle = CheckboxControlStyle.ORBITAL_BEACON,
            radioStyle = RadioControlStyle.ORBITAL_BEACON,
            sliderThumbStyle = SliderThumbStyle.ORBITAL_BEACON,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.GLASS_SPECULAR,
        )

        NavChrome.COMPACT_DOCK -> SkinControlProfile(
            switchStyle = SwitchControlStyle.COMPACT_CAPSULE,
            checkboxStyle = CheckboxControlStyle.COMPACT_ROUNDED,
            radioStyle = RadioControlStyle.COMPACT_RING,
            sliderThumbStyle = SliderThumbStyle.COMPACT_DOT,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SOFT_ROUNDED,
        )

        NavChrome.M3_EXPRESSIVE -> SkinControlProfile(
            switchStyle = SwitchControlStyle.M3_EXPRESSIVE_PILL,
            checkboxStyle = CheckboxControlStyle.M3_EXPRESSIVE_BOX,
            radioStyle = RadioControlStyle.M3_EXPRESSIVE_RING,
            sliderThumbStyle = SliderThumbStyle.M3_EXPRESSIVE_BAR,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SOFT_ROUNDED,
        )

        NavChrome.BOTTOM_DOCK -> SkinControlProfile(
            switchStyle = SwitchControlStyle.DOCK_PILL,
            checkboxStyle = CheckboxControlStyle.DOCK_ROUNDED,
            radioStyle = RadioControlStyle.DOCK_RING,
            sliderThumbStyle = SliderThumbStyle.DOCK_ORB,
            sliderTrackStyle = trackStyle,
            progressStyle = SkinProgressStyle.SOFT_ROUNDED,
        )
    }
}

/** Resolves semantic login header style for a [LayoutPack]. */
fun resolveLoginHeaderStyle(layout: LayoutPack): LoginHeaderStyle = when (layout.navChrome) {
    NavChrome.LCARS_SPLIT_FRAME -> LoginHeaderStyle.LCARS_ELBOW
    NavChrome.BOTTOM_EDITORIAL -> LoginHeaderStyle.EDITORIAL_RULES
    NavChrome.BOTTOM_TERMINAL -> LoginHeaderStyle.TERMINAL_BANNER
    NavChrome.ORBITAL_HUD -> LoginHeaderStyle.ORBITAL_BEACON
    NavChrome.PIP_BOY -> LoginHeaderStyle.PIP_BOY_CONSOLE
    NavChrome.STARGATE_COMMAND -> LoginHeaderStyle.STARGATE_CHEVRONS
    NavChrome.LIQUID_GLASS -> LoginHeaderStyle.LIQUID_GLASS_PILL
    NavChrome.M3_EXPRESSIVE -> LoginHeaderStyle.M3_EXPRESSIVE_PILL
    NavChrome.WINAMP_CLASSIC -> LoginHeaderStyle.WINAMP_DECK
    NavChrome.WIN95_CLASSIC -> LoginHeaderStyle.WIN95_TITLEBAR
    NavChrome.FRUTIGER_AERO -> LoginHeaderStyle.FRUTIGER_AERO_GLOSS
    NavChrome.PSP_XMB -> LoginHeaderStyle.PSP_XMB_DOT
    NavChrome.MAC_AQUA -> LoginHeaderStyle.MAC_AQUA_TITLEBAR
    NavChrome.SWISS_GRID -> LoginHeaderStyle.SWISS_GRID_RULE
    NavChrome.BRUTALIST -> LoginHeaderStyle.BRUTALIST_BLOCK
    NavChrome.SKEUOMORPH -> LoginHeaderStyle.SKEUOMORPH_BEZEL
    NavChrome.CYBERPUNK -> LoginHeaderStyle.CYBERPUNK_HUD
    NavChrome.BOTTOM_DOCK -> LoginHeaderStyle.DOCK_PILL
    NavChrome.COMPACT_DOCK -> LoginHeaderStyle.COMPACT_STRIP
    NavChrome.LEFT_RAIL -> LoginHeaderStyle.ART_DECO_RULE
    NavChrome.TOP_PIVOT -> LoginHeaderStyle.METRO_PIVOT
}

/** Resolves semantic profile & Appearance Studio preview card chrome for a [LayoutPack]. */
fun resolvePreviewCardChrome(layout: LayoutPack): PreviewCardChrome = when (layout.navChrome) {
    NavChrome.LIQUID_GLASS,
    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    -> PreviewCardChrome.LIQUID_GLASS

    NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> PreviewCardChrome.BEVEL_3D

    NavChrome.FRUTIGER_AERO -> PreviewCardChrome.FRUTIGER_AERO_GLOSS

    NavChrome.SWISS_GRID,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    -> PreviewCardChrome.SWISS_HAIRLINE

    NavChrome.LEFT_RAIL -> PreviewCardChrome.ART_DECO_STEPPED

    NavChrome.BRUTALIST -> PreviewCardChrome.BRUTALIST_FRAME

    NavChrome.SKEUOMORPH -> PreviewCardChrome.SKEUOMORPH_TACTILE

    NavChrome.CYBERPUNK -> PreviewCardChrome.CYBERPUNK_CHAMFER

    NavChrome.STARGATE_COMMAND -> PreviewCardChrome.STARGATE_COMMAND

    NavChrome.LCARS_SPLIT_FRAME -> PreviewCardChrome.LCARS_CAP

    NavChrome.MAC_AQUA -> PreviewCardChrome.MAC_AQUA_PINSTRIPE

    NavChrome.PIP_BOY -> PreviewCardChrome.CRT_TERMINAL

    NavChrome.TOP_PIVOT -> PreviewCardChrome.METRO_FLAT

    NavChrome.PSP_XMB -> PreviewCardChrome.PSP_XMB_FROSTED

    NavChrome.COMPACT_DOCK,
    NavChrome.M3_EXPRESSIVE,
    -> PreviewCardChrome.STANDARD
}

/** Exhaustively resolves the [PresetGroupHeaderIndicator] for a [NavChrome] pack. */
fun resolvePresetGroupHeaderIndicator(navChrome: NavChrome): PresetGroupHeaderIndicator = when (navChrome) {
    NavChrome.LCARS_SPLIT_FRAME -> PresetGroupHeaderIndicator.LCARS_PILL_CAP

    NavChrome.BOTTOM_TERMINAL -> PresetGroupHeaderIndicator.TERMINAL_COLONS

    NavChrome.PIP_BOY -> PresetGroupHeaderIndicator.PIP_BOY_BRACKETS

    NavChrome.STARGATE_COMMAND -> PresetGroupHeaderIndicator.STARGATE_CHEVRON

    NavChrome.LEFT_RAIL -> PresetGroupHeaderIndicator.ART_DECO_DIAMOND

    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.SWISS_GRID,
    -> PresetGroupHeaderIndicator.VERTICAL_RULE

    NavChrome.TOP_PIVOT -> PresetGroupHeaderIndicator.METRO_BAR

    NavChrome.MAC_AQUA -> PresetGroupHeaderIndicator.MAC_AQUA_GEL

    NavChrome.FRUTIGER_AERO -> PresetGroupHeaderIndicator.FRUTIGER_AERO_GLOSS

    NavChrome.CYBERPUNK -> PresetGroupHeaderIndicator.CYBERPUNK_SLASH

    NavChrome.M3_EXPRESSIVE -> PresetGroupHeaderIndicator.M3_EXPRESSIVE_PILL

    NavChrome.WINAMP_CLASSIC -> PresetGroupHeaderIndicator.WINAMP_LED_BAR

    NavChrome.WIN95_CLASSIC -> PresetGroupHeaderIndicator.WIN95_BEVEL_SQUARE

    NavChrome.ORBITAL_HUD,
    NavChrome.PSP_XMB,
    -> PresetGroupHeaderIndicator.ORBITAL_BEACON

    NavChrome.BRUTALIST -> PresetGroupHeaderIndicator.BRUTALIST_BLOCK

    NavChrome.SKEUOMORPH -> PresetGroupHeaderIndicator.TACTILE_DOT

    NavChrome.BOTTOM_DOCK,
    NavChrome.COMPACT_DOCK,
    NavChrome.LIQUID_GLASS,
    -> PresetGroupHeaderIndicator.SOFT_BADGE_DOT
}

/** Exhaustively resolves [ToolPanelChromeTokens] for a [NavChrome] pack. */
fun resolveToolPanelChrome(navChrome: NavChrome): ToolPanelChromeTokens = when (navChrome) {
    NavChrome.ORBITAL_HUD -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.ORBITAL_DOT,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.STARGATE_COMMAND -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.STARGATE_CHEVRON,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
    )

    NavChrome.WINAMP_CLASSIC -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.WINAMP_BAR,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.MAC_AQUA -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.M3_EXPRESSIVE -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.M3_PILL,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.PSP_XMB -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.PSP_DOT,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.CYBERPUNK -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.CYBERPUNK_BRACKET,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
    )

    NavChrome.LEFT_RAIL -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.ART_DECO_DIAMOND,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
    )

    NavChrome.TOP_PIVOT,
    NavChrome.SWISS_GRID,
    -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.NONE,
        topStripHeight = 4.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )

    NavChrome.PIP_BOY -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.NONE,
        topStripHeight = 2.dp,
        surfaceCornerFrame = SurfaceCornerFrame.PIP_BOY_BRACKETS,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.COMPACT_DOCK,
    NavChrome.LIQUID_GLASS,
    NavChrome.WIN95_CLASSIC,
    NavChrome.FRUTIGER_AERO,
    NavChrome.BRUTALIST,
    NavChrome.SKEUOMORPH,
    -> ToolPanelChromeTokens(
        leadingBadge = ToolPanelLeadingBadge.NONE,
        topStripHeight = 0.dp,
        surfaceCornerFrame = SurfaceCornerFrame.NONE,
    )
}

/** Exhaustively resolves [OverlayHeaderPaddingTokens] for a [NavChrome] pack. */
fun resolveOverlayHeaderPadding(
    navChrome: NavChrome,
    lcars: LcarsChromeTokens = LookResolver.standardLcarsTokens(),
): OverlayHeaderPaddingTokens = when (navChrome) {
    NavChrome.WIN95_CLASSIC -> OverlayHeaderPaddingTokens(
        start = 8.dp,
        end = 4.dp,
        top = 4.dp,
        bottom = 4.dp,
    )

    NavChrome.WINAMP_CLASSIC -> OverlayHeaderPaddingTokens(
        start = 8.dp,
        end = 8.dp,
        top = 5.dp,
        bottom = 5.dp,
    )

    NavChrome.COMPACT_DOCK -> OverlayHeaderPaddingTokens(
        start = 10.dp,
        end = 4.dp,
        top = 4.dp,
        bottom = 4.dp,
    )

    NavChrome.LCARS_SPLIT_FRAME -> OverlayHeaderPaddingTokens(
        start = lcars.toolHeaderHorizontalPadding,
        end = lcars.toolHeaderHorizontalPadding,
        top = lcars.toolHeaderVerticalPadding,
        bottom = lcars.toolHeaderVerticalPadding,
    )

    NavChrome.SWISS_GRID -> OverlayHeaderPaddingTokens(
        start = 16.dp,
        end = 6.dp,
        top = 8.dp,
        bottom = 6.dp,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SKEUOMORPH,
    NavChrome.FRUTIGER_AERO,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    -> OverlayHeaderPaddingTokens(
        start = 16.dp,
        end = 8.dp,
        top = 12.dp,
        bottom = 8.dp,
    )

    NavChrome.BOTTOM_TERMINAL,
    NavChrome.PIP_BOY,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.CYBERPUNK,
    NavChrome.STARGATE_COMMAND,
    -> OverlayHeaderPaddingTokens(
        start = 12.dp,
        end = 6.dp,
        top = 8.dp,
        bottom = 6.dp,
    )
}

/** Exhaustively resolves [DialogFooterChromeTokens] for a [NavChrome] pack. */
fun resolveDialogFooterChrome(navChrome: NavChrome): DialogFooterChromeTokens = when (navChrome) {
    NavChrome.BOTTOM_EDITORIAL -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.EDITORIAL,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 2.dp,
    )

    NavChrome.BRUTALIST -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.BRUTALIST,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 2.dp,
    )

    NavChrome.SWISS_GRID -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.SWISS_HAIRLINE,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 0.dp,
    )

    NavChrome.LEFT_RAIL -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.ART_DECO_RULE,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 2.dp,
    )

    NavChrome.CYBERPUNK -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.CYBERPUNK_RULE,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 2.dp,
    )

    NavChrome.STARGATE_COMMAND -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.STARGATE_RULE,
        backgroundRole = DialogFooterBackgroundRole.TRANSPARENT,
        horizontalInsetOffset = 2.dp,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.COMPACT_DOCK,
    NavChrome.FRUTIGER_AERO,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.MAC_AQUA,
    NavChrome.ORBITAL_HUD,
    NavChrome.PIP_BOY,
    NavChrome.PSP_XMB,
    NavChrome.SKEUOMORPH,
    NavChrome.TOP_PIVOT,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    -> DialogFooterChromeTokens(
        dividerKind = DialogFooterDividerKind.NONE,
        backgroundRole = DialogFooterBackgroundRole.SURFACE_DIM_TINT,
        horizontalInsetOffset = 2.dp,
    )
}

/** Exhaustively resolves [HudChipChromeTokens] for a [NavChrome] pack. */
fun resolveHudChipChrome(navChrome: NavChrome): HudChipChromeTokens = when (navChrome) {
    NavChrome.LCARS_SPLIT_FRAME -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_ALWAYS,
    )

    NavChrome.BOTTOM_TERMINAL -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
        activeCueThickness = 1.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.PIP_BOY -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.STARGATE_COMMAND -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.CYBERPUNK -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.TOP_PIVOT -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 3.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.BRUTALIST -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 1.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )

    NavChrome.LEFT_RAIL -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 1.dp,
        borderColorRole = HudChipBorderColorRole.OUTLINE_VARIANT_ALWAYS,
    )

    NavChrome.BOTTOM_EDITORIAL -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.OUTLINE_VARIANT_ALWAYS,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.LIQUID_GLASS,
    NavChrome.PSP_XMB,
    -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.FROSTED_ACCENT_WHEN_ACTIVE,
    )

    NavChrome.FRUTIGER_AERO -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE,
    )

    NavChrome.COMPACT_DOCK,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.MAC_AQUA,
    NavChrome.SWISS_GRID,
    NavChrome.SKEUOMORPH,
    -> HudChipChromeTokens(
        inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
        activeCueThickness = 2.dp,
        borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
    )
}

/** Exhaustively resolves [SectionTitleChromeTokens] for a [NavChrome] pack. */
fun resolveSectionTitleChrome(navChrome: NavChrome): SectionTitleChromeTokens = when (navChrome) {
    NavChrome.LCARS_SPLIT_FRAME -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.LCARS_PILL_CAP,
        titleColorRole = SectionTitleColorRole.SECONDARY,
    )

    NavChrome.ORBITAL_HUD,
    NavChrome.PSP_XMB,
    -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.CIRCLE_DOT,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.STARGATE_COMMAND -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.STARGATE_TACTICAL_RULE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.STARGATE_CHEVRON,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.LEFT_RAIL -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.ART_DECO_RULE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.ART_DECO_DIAMOND,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.BOTTOM_TERMINAL,
    NavChrome.PIP_BOY,
    -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.TERMINAL_PROMPT,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.WINAMP_CLASSIC -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.WINAMP_LED_DOT,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.M3_EXPRESSIVE -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.CYBERPUNK -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.TOP_PIVOT -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE,
        leadingIndicator = SectionTitleLeadingIndicator.METRO_BAR,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.BOTTOM_EDITORIAL -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.DOUBLE_EDITORIAL,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.NONE,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.WIN95_CLASSIC,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.SINGLE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.NONE,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.COMPACT_DOCK,
    NavChrome.LIQUID_GLASS,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.SKEUOMORPH,
    -> SectionTitleChromeTokens(
        dividerKind = SectionTitleDividerKind.NONE,
        typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
        leadingIndicator = SectionTitleLeadingIndicator.NONE,
        titleColorRole = SectionTitleColorRole.PRIMARY,
    )
}
