package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class ResolvedSurfaceAndBorderTokens(
    val tileShape: Shape,
    val feedShape: Shape,
    val segShape: Shape,
    val cardSurface: Color,
    val cardContrastSurface: Color,
    val tileSurface: Color,
    val sectionSurface: Color,
    val panelSurface: Color,
    val surfaceTreatment: SurfaceTreatment,
    val chromeProfile: ChromeProfile,
    val isFrosted: Boolean,
    val isGloss: Boolean,
    val glossHighlight: Color,
    val glossCardSurface: Color,
    val frostedCardEnvelope: List<Color>,
    val aquaPorcelainCardEnvelope: List<Color>,
    val cardContentColor: Color,
    val rawBorderColor: Color,
    val cardBorder: BorderStroke?,
    val panelBorder: BorderStroke?,
    val viewportOverlaySurface: Color,
    val viewportOverlayBorder: BorderStroke?,
    val cardAccentBarWidth: Dp,
    val cardAccentBarColor: Color,
    val cardAccentOutlineWidth: Dp,
    val cardAccentOutlineColor: Color,
    val cardTopRuleWidth: Dp,
    val cardBottomRuleWidth: Dp,
    val shadowPolicy: ShadowPolicy,
    val elevatedChrome: Boolean,
    val cardShadowElevation: Dp,
    val chromeShadowElevation: Dp,
    val overlayShadowElevation: Dp,
    val flatOverlayChrome: Boolean,
    val cardTonalElevation: Dp,
)

/** Canonical 8dp two-corner asymmetric chamfer cut size for [LayoutPacks.CYBERPUNK]. */
val CYBERPUNK_CHAMFER_CUT_SIZE: Dp = 8.dp

/** Canonical 2dp chamfer cut size for micro-chrome indicators (drag handles, taskbar focus indicators). */
val MICRO_CHROME_CHAMFER_CUT_SIZE: Dp = 2.dp

/** Semantic surface roles for resolving pack-specific chamfer cut sizes. */
enum class ChamferSurfaceRole {
    CARD,
    TILE,
    FEED,
    PANEL,
    BADGE,
}

/**
 * Resolves the canonical chamfer cut size for [layout] and [role] so clip shapes and
 * chamfer corner-tick decorations share a single source of truth.
 *
 * - [LayoutPacks.CYBERPUNK] resolves to [CYBERPUNK_CHAMFER_CUT_SIZE] (`8.dp`) for
 *   [ChamferSurfaceRole.CARD], [ChamferSurfaceRole.TILE], [ChamferSurfaceRole.FEED],
 *   and [ChamferSurfaceRole.PANEL], and `4.dp` (`layout.cornerSmall.coerceAtLeast(4.dp)`)
 *   for [ChamferSurfaceRole.BADGE].
 * - Sibling [CardStyle.CHAMFER] packs such as [LayoutPacks.STARGATE] preserve their symmetric
 *   four-corner cut sizes (`4.dp` badge, `5.dp` tile, `6.dp` card/feed, `8.dp` panel).
 */
fun resolveChamferCutSize(
    layout: LayoutPack,
    role: ChamferSurfaceRole,
): Dp = when (role) {
    ChamferSurfaceRole.CARD -> if (layout.key == LayoutPacks.CYBERPUNK.key) {
        CYBERPUNK_CHAMFER_CUT_SIZE
    } else {
        layout.cornerMedium.coerceAtLeast(6.dp)
    }

    ChamferSurfaceRole.TILE -> if (layout.key == LayoutPacks.CYBERPUNK.key) {
        CYBERPUNK_CHAMFER_CUT_SIZE
    } else {
        5.dp
    }

    ChamferSurfaceRole.FEED -> if (layout.key == LayoutPacks.CYBERPUNK.key) {
        CYBERPUNK_CHAMFER_CUT_SIZE
    } else {
        6.dp
    }

    ChamferSurfaceRole.PANEL -> if (layout.key == LayoutPacks.CYBERPUNK.key) {
        CYBERPUNK_CHAMFER_CUT_SIZE
    } else {
        8.dp
    }

    ChamferSurfaceRole.BADGE -> layout.cornerSmall.coerceAtLeast(4.dp)
}

/**
 * Builds the canonical two-corner asymmetric chamfer shape for [LayoutPacks.CYBERPUNK]
 * (`topEnd` and `bottomStart` cut at [cutSize], `topStart` and `bottomEnd` sharp `0.dp`).
 * Uses Compose logical corners so RTL locales mirror automatically.
 */
fun cyberpunkChamferShape(cutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE): CutCornerShape = CutCornerShape(
    topStart = 0.dp,
    topEnd = cutSize,
    bottomEnd = 0.dp,
    bottomStart = cutSize,
)

/**
 * Resolves chamfer shape for [CardStyle.CHAMFER] packs: two-corner asymmetric [cyberpunkChamferShape]
 * for [LayoutPacks.CYBERPUNK] and symmetric four-corner [CutCornerShape] for sibling chamfer packs
 * such as [LayoutPacks.STARGATE].
 */
fun resolveChamferShape(
    layout: LayoutPack,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
    symmetricCutSize: Dp = cyberpunkCutSize,
): CutCornerShape = when (layout.chamferMode) {
    ChamferMode.ASYMMETRIC_TWO_CORNER -> cyberpunkChamferShape(cyberpunkCutSize)

    ChamferMode.SYMMETRIC_FOUR_CORNER,
    ChamferMode.NONE,
    -> CutCornerShape(symmetricCutSize)
}

/**
 * Resolves top-edge chamfer geometry for bottom sheets and flat-bottom headers:
 * [ChamferMode.ASYMMETRIC_TWO_CORNER] cuts only `topEnd` at [cutSize] (`topStart` flat `0.dp`),
 * while [ChamferMode.SYMMETRIC_FOUR_CORNER] cuts both `topStart` and `topEnd` at [cutSize].
 * Uses Compose logical corners so RTL locales mirror automatically.
 */
fun resolveTopEdgeChamferShape(
    chamferMode: ChamferMode,
    cutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
): CutCornerShape = when (chamferMode) {
    ChamferMode.ASYMMETRIC_TWO_CORNER -> CutCornerShape(
        topStart = 0.dp,
        topEnd = cutSize,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )

    ChamferMode.SYMMETRIC_FOUR_CORNER,
    ChamferMode.NONE,
    -> CutCornerShape(
        topStart = cutSize,
        topEnd = cutSize,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
}

/**
 * Resolves leading-edge chamfer geometry for trailing side sheets and end-aligned docked drawers:
 * [ChamferMode.ASYMMETRIC_TWO_CORNER] cuts only `bottomStart` at [cyberpunkCutSize] (`topStart`
 * flat `0.dp`), while [ChamferMode.SYMMETRIC_FOUR_CORNER] cuts both `topStart` and `bottomStart`
 * at [symmetricCutSize]. Uses Compose logical corners so RTL locales mirror automatically.
 */
fun resolveLeadingEdgeChamferShape(
    chamferMode: ChamferMode,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
    symmetricCutSize: Dp = cyberpunkCutSize,
): CutCornerShape = when (chamferMode) {
    ChamferMode.ASYMMETRIC_TWO_CORNER -> CutCornerShape(
        topStart = 0.dp,
        topEnd = 0.dp,
        bottomEnd = 0.dp,
        bottomStart = cyberpunkCutSize,
    )

    ChamferMode.SYMMETRIC_FOUR_CORNER,
    ChamferMode.NONE,
    -> CutCornerShape(
        topStart = symmetricCutSize,
        topEnd = 0.dp,
        bottomEnd = 0.dp,
        bottomStart = symmetricCutSize,
    )
}

/**
 * Resolves micro-chrome chamfer geometry (`2.dp` drag handles and desktop taskbar focus indicators):
 * two-corner asymmetric [cyberpunkChamferShape] for [ChamferMode.ASYMMETRIC_TWO_CORNER] and
 * symmetric four-corner [CutCornerShape] for [ChamferMode.SYMMETRIC_FOUR_CORNER].
 */
fun resolveMicroChromeChamferShape(
    chamferMode: ChamferMode,
    cutSize: Dp = MICRO_CHROME_CHAMFER_CUT_SIZE,
): CutCornerShape = when (chamferMode) {
    ChamferMode.ASYMMETRIC_TWO_CORNER -> cyberpunkChamferShape(cutSize)

    ChamferMode.SYMMETRIC_FOUR_CORNER,
    ChamferMode.NONE,
    -> CutCornerShape(cutSize)
}

/**
 * Resolves the role-specific chamfer [CutCornerShape] for [layout] using [resolveChamferCutSize].
 */
fun resolveChamferShape(
    layout: LayoutPack,
    role: ChamferSurfaceRole,
): CutCornerShape {
    val cutSize = resolveChamferCutSize(layout = layout, role = role)
    return resolveChamferShape(
        layout = layout,
        cyberpunkCutSize = cutSize,
        symmetricCutSize = cutSize,
    )
}

fun applyPaletteOverlayIfEnabled(
    baseTint: Color,
    paletteOverlayEnabled: Boolean,
    paletteOverlayColor: Color,
    paletteOverlayOpacity: Float,
    paletteOverlayBlendMode: String?,
): Color = if (paletteOverlayEnabled) {
    ColorContrast.applyLiquidGlassOverlayTint(
        tint = baseTint,
        overlayColor = paletteOverlayColor,
        overlayOpacity = paletteOverlayOpacity,
        overlayBlendMode = paletteOverlayBlendMode,
    )
} else {
    baseTint
}

fun resolveSurfaceAndBorderTokens(
    layout: LayoutPack,
    look: LayoutLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    lcarsTokens: LcarsChromeTokens,
    buttonShape: Shape,
    paletteOverlayColor: Color,
    paletteOverlayOpacity: Float,
    paletteOverlayBlendMode: String?,
    highContrast: Boolean,
    textFloor: Double,
    chromeFloor: Double,
    paletteShadowElevation: Dp = 0.dp,
): ResolvedSurfaceAndBorderTokens {
    val tileShape = when (look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CHAMFER -> resolveChamferShape(
            layout = layout,
            role = ChamferSurfaceRole.TILE,
        )

        CardStyle.CAP -> RoundedCornerShape(layout.cornerMedium)

        CardStyle.BOX, CardStyle.CRT ->
            if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> RectangleShape

        CardStyle.BEVEL ->
            if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
            RoundedCornerShape(layout.cornerMedium)
    }
    val feedShape = when (look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CHAMFER -> resolveChamferShape(
            layout = layout,
            role = ChamferSurfaceRole.FEED,
        )

        CardStyle.CAP -> lcarsTokens.feedCardShape

        CardStyle.BOX, CardStyle.CRT ->
            if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> RectangleShape

        CardStyle.BEVEL ->
            if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
            RoundedCornerShape(layout.cornerMedium)
    }
    val segShape = when (look.seg) {
        SegStyle.FILL -> buttonShape
        SegStyle.PIVOT, SegStyle.TEXT -> RectangleShape
    }

    // Surfaces derived from CardStyle (modeled on look.js cardLooks)
    val rawCardSurface = when (look.card) {
        CardStyle.BOX -> if (layout.cornerSmall == 0.dp) colorScheme.surfaceContainer else colorScheme.surfaceContainerLow
        CardStyle.CRT -> colorScheme.surfaceContainerLow
        CardStyle.FLAT -> colorScheme.surfaceContainerLow
        CardStyle.SOFT -> colorScheme.surfaceContainerLow
        CardStyle.BEVEL -> colorScheme.surfaceContainer
        CardStyle.GLOSS -> colorScheme.surfaceContainerLow
        CardStyle.FROSTED -> colorScheme.surfaceContainerLow
        CardStyle.RULE, CardStyle.QUIET -> Color.Transparent
        CardStyle.CAP -> colorScheme.surfaceContainerLow
        CardStyle.TONAL -> colorScheme.surfaceContainerHigh
        CardStyle.CHAMFER -> colorScheme.surfaceContainerLow
    }
    val cardSurface = if (highContrast) {
        if (rawCardSurface == Color.Transparent) {
            colorScheme.surface.copy(alpha = 1f)
        } else {
            rawCardSurface.copy(alpha = 1f)
        }
    } else {
        rawCardSurface
    }
    val cardContrastSurface = if (cardSurface == Color.Transparent) colorScheme.surface else cardSurface
    val rawTileSurface = when (look.card) {
        CardStyle.BOX -> if (layout.cornerSmall == 0.dp || !layout.uppercaseHeaders) colorScheme.surfaceContainer else colorScheme.background
        CardStyle.CRT -> colorScheme.background
        CardStyle.FLAT -> colorScheme.surfaceContainerLow
        CardStyle.SOFT -> colorScheme.surfaceContainerLow
        CardStyle.BEVEL -> colorScheme.surfaceContainer
        CardStyle.GLOSS -> colorScheme.surfaceContainerLow
        CardStyle.FROSTED -> colorScheme.surfaceContainerLow
        CardStyle.RULE, CardStyle.QUIET -> Color.Transparent
        CardStyle.CAP -> colorScheme.surfaceContainer
        CardStyle.TONAL -> colorScheme.surfaceContainer
        CardStyle.CHAMFER -> colorScheme.surfaceContainerLow
    }
    val tileSurface = if (highContrast && rawTileSurface == Color.Transparent) {
        colorScheme.surface.copy(alpha = 1f)
    } else {
        rawTileSurface
    }
    val sectionSurface = when (look.card) {
        CardStyle.BOX -> when {
            layout.cornerSmall == 0.dp -> colorScheme.surfaceContainer
            !layout.uppercaseHeaders -> colorScheme.surfaceContainerLow
            else -> colorScheme.background
        }

        CardStyle.CRT -> colorScheme.background

        CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS, CardStyle.FROSTED -> colorScheme.surfaceContainerLow

        else -> colorScheme.surfaceContainerLow
    }
    val rawPanelSurface = when (look.card) {
        CardStyle.CAP -> colorScheme.background.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

        CardStyle.BOX -> when {
            layout.cornerSmall == 0.dp -> colorScheme.surfaceContainer.copy(alpha = 0.97f)
            !layout.uppercaseHeaders -> colorScheme.surfaceContainer.copy(alpha = 0.95f)
            else -> colorScheme.background.copy(alpha = 0.95f)
        }

        CardStyle.CRT -> colorScheme.background.copy(alpha = 0.95f)

        CardStyle.FLAT -> colorScheme.surface.copy(alpha = 0.97f)

        CardStyle.CHAMFER -> colorScheme.surfaceContainerLow.copy(alpha = 0.95f)

        CardStyle.SOFT -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

        CardStyle.BEVEL -> colorScheme.surfaceContainer.copy(alpha = 0.96f)

        CardStyle.GLOSS -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

        CardStyle.FROSTED -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

        CardStyle.TONAL -> colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)

        CardStyle.RULE, CardStyle.QUIET -> colorScheme.surfaceContainer.copy(alpha = 0.96f)
    }
    val chromeProfile = resolveChromeProfile(layout)
    val isBrutalist = chromeProfile == ChromeProfile.BRUTALIST
    val panelSurface = if (highContrast || isBrutalist) rawPanelSurface.copy(alpha = 1f) else rawPanelSurface
    // The renderer consumes this same treatment token: do not draw gloss or frosted
    // chrome after calculating contrast against their opaque, unglossed surfaces.
    val surfaceTreatment = LookResolver.effectiveSurfaceTreatment(layout, highContrast)
    val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED
    val isGloss = surfaceTreatment == SurfaceTreatment.GLOSS
    val isAquaPorcelain = surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val glossCardSurface = if (isGloss) {
        ColorContrast.aeroGlossCompositedSurface(cardContrastSurface, glossHighlight)
    } else {
        cardContrastSurface
    }
    val glossCardEnvelope = if (isGloss) {
        ColorContrast.aeroGlossCompositeEnvelope(
            base = cardContrastSurface,
            highlight = glossHighlight,
            alpha = 1f,
        )
    } else {
        emptyList()
    }
    val frostedCardEnvelope = if (isFrosted) {
        ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = cardContrastSurface,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = paletteOverlayColor,
            overlayOpacity = paletteOverlayOpacity,
            overlayBlendMode = paletteOverlayBlendMode,
            minTextContrast = textFloor,
            accent = colorScheme.primary,
        )
    } else {
        emptyList()
    }
    val aquaPorcelainCardIsLight = ColorContrast.isLightSurface(cardContrastSurface)
    val aquaPorcelainCardHighlight = ColorContrast.aquaPorcelainHighlightFor(
        colorScheme = colorScheme,
        isLightBackdrop = aquaPorcelainCardIsLight,
        specularHighlight = extra.specularHighlight,
    )
    val aquaPorcelainCardEnvelope = if (isAquaPorcelain) {
        ColorContrast.aquaPorcelainCompositeEnvelope(
            base = cardContrastSurface,
            highlight = aquaPorcelainCardHighlight,
            shadow = colorScheme.scrim,
            isLightBackdrop = aquaPorcelainCardIsLight,
        )
    } else {
        emptyList()
    }
    val aquaPorcelainBorderEnvelope = if (isAquaPorcelain) {
        val cardBases = buildList {
            add(cardContrastSurface.copy(alpha = 1f))
            add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
            if (panelSurface.alpha < 1f) {
                add(ColorContrast.compositeOver(panelSurface, ColorContrast.BLACK))
                add(ColorContrast.compositeOver(panelSurface, ColorContrast.WHITE))
            } else {
                add(panelSurface.copy(alpha = 1f))
            }
        }.distinct()
        cardBases.flatMap { base ->
            val isLightBackdrop = ColorContrast.isLightSurface(base)
            ColorContrast.aquaPorcelainCompositeEnvelope(
                base = base,
                highlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = colorScheme,
                    isLightBackdrop = isLightBackdrop,
                    specularHighlight = extra.specularHighlight,
                ),
                shadow = colorScheme.scrim,
                isLightBackdrop = isLightBackdrop,
            )
        }.distinct()
    } else {
        emptyList()
    }
    val cardContentColor = when {
        isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            frostedCardEnvelope,
            textFloor,
        )

        isGloss -> ColorContrast.bestOnGlossedColor(
            base = cardContrastSurface,
            highlight = glossHighlight,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )

        isAquaPorcelain -> ColorContrast.bestOnAquaPorcelainColor(
            base = cardContrastSurface,
            highlight = aquaPorcelainCardHighlight,
            shadow = colorScheme.scrim,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            isLightBackdrop = aquaPorcelainCardIsLight,
            minRatio = textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            cardContrastSurface,
            textFloor,
        )
    }

    val borderWidth = layout.borderWidth.coerceAtLeast(
        if (highContrast && look.card in setOf(CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER, CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.RULE, CardStyle.QUIET)) {
            2.dp
        } else if (look.card in setOf(CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER, CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS, CardStyle.FROSTED)) {
            1.dp
        } else {
            0.dp
        },
    )
    val rawBorderColor = when {
        look.card == CardStyle.CHAMFER || chromeProfile == ChromeProfile.TERMINAL_CRT -> colorScheme.primary
        else -> colorScheme.outlineVariant
    }
    val safeBorderColor = when {
        isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            rawBorderColor,
            frostedCardEnvelope,
            chromeFloor,
        )

        isGloss -> ColorContrast.ensureMinContrastAgainstAll(
            rawBorderColor,
            glossCardEnvelope,
            chromeFloor,
        )

        isAquaPorcelain -> ColorContrast.ensureMinContrastAgainstAll(
            rawBorderColor,
            aquaPorcelainBorderEnvelope,
            chromeFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            rawBorderColor,
            cardContrastSurface,
            chromeFloor,
        )
    }
    val highContrastBorderWidth = borderWidth.coerceAtLeast(2.dp)
    val highContrastCardBorder = if (highContrast) {
        BorderStroke(highContrastBorderWidth, safeBorderColor)
    } else {
        null
    }
    val cardBorder = when (look.card) {
        CardStyle.RULE, CardStyle.QUIET -> null

        CardStyle.FLAT, CardStyle.CAP, CardStyle.TONAL -> highContrastCardBorder

        CardStyle.BEVEL ->
            if (!LookResolver.isSharpBevel(layout) && borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null

        CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER, CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED ->
            if (borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null
    }
    val glossPanelBorderColor = if (isGloss && borderWidth > 0.dp) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorderColor,
            backgrounds = ColorContrast.aeroGlossCompositeEnvelope(
                base = panelSurface,
                highlight = glossHighlight,
                alpha = panelSurface.alpha,
            ),
            minRatio = chromeFloor,
        )
    } else {
        safeBorderColor
    }
    val panelBorder = when (look.card) {
        CardStyle.FLAT, CardStyle.CAP -> if (highContrast) {
            val panelBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
                fg = rawBorderColor,
                bg1 = panelSurface,
                bg2 = cardContrastSurface,
                minRatio = chromeFloor,
            )
            BorderStroke(highContrastBorderWidth, panelBorderColor)
        } else {
            null
        }

        CardStyle.TONAL -> cardBorder

        CardStyle.RULE, CardStyle.QUIET -> if (borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null

        CardStyle.GLOSS -> if (borderWidth > 0.dp) {
            BorderStroke(borderWidth, if (isGloss) glossPanelBorderColor else safeBorderColor)
        } else {
            null
        }

        else -> cardBorder
    }
    val rawViewportOverlaySurface = if (look.card == CardStyle.FLAT) {
        colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    } else {
        panelSurface
    }
    val viewportOverlaySurface = if (highContrast || isBrutalist) rawViewportOverlaySurface.copy(alpha = 1f) else rawViewportOverlaySurface
    val viewportOverlayBorder = if (look.card == CardStyle.FLAT) {
        val overlayBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
            fg = rawBorderColor,
            bg1 = colorScheme.scrim,
            bg2 = viewportOverlaySurface.copy(alpha = 1f),
            minRatio = chromeFloor,
        )
        BorderStroke(if (highContrast) 2.dp else 1.dp, overlayBorderColor)
    } else {
        panelBorder
    }

    val cardAccentBarWidth = when (look.card) {
        CardStyle.CAP -> lcarsTokens.cardAccentBarWidth
        CardStyle.FLAT -> 4.dp
        CardStyle.SOFT -> 3.dp
        else -> 0.dp
    }
    val cardAccentBarColor = when (look.card) {
        CardStyle.CAP -> colorScheme.tertiary
        CardStyle.FLAT -> colorScheme.primary
        else -> Color.Transparent
    }
    val cardAccentOutlineWidth = when (look.card) {
        CardStyle.TONAL -> 2.dp
        else -> 0.dp
    }
    val cardAccentOutlineColor = when (look.card) {
        CardStyle.TONAL -> ColorContrast.ensureMinContrast(
            colorScheme.primary,
            cardContrastSurface,
            chromeFloor,
        )

        else -> Color.Transparent
    }
    val cardTopRuleWidth = if (look.card == CardStyle.RULE) {
        resolveHighContrastHairlineWidth(highContrast = highContrast)
    } else {
        0.dp
    }
    val cardBottomRuleWidth = if (look.card == CardStyle.QUIET) {
        if (highContrast) borderWidth.coerceAtLeast(2.dp) else 1.dp
    } else {
        0.dp
    }
    val shadowPolicy = layout.shadowPolicy
    val elevatedChrome = shadowPolicy == ShadowPolicy.ELEVATED
    val effectivePaletteShadowElevation = if (look.card == CardStyle.BEVEL) 0.dp else paletteShadowElevation
    val cardShadowElevation = resolveCardShadowElevation(
        layout = layout,
        highContrast = highContrast,
        paletteShadowElevation = effectivePaletteShadowElevation,
    )
    val flatOverlayChrome = LookResolver.isFlatOverlayChrome(layout, highContrast = highContrast)
    val overlayShadowPolicy = if (flatOverlayChrome) ShadowPolicy.NONE else shadowPolicy
    val chromeShadowElevation = resolveChromeShadowElevation(
        overlayShadowPolicy = overlayShadowPolicy,
        cardShadowElevation = cardShadowElevation,
        highContrast = highContrast,
        paletteShadowElevation = effectivePaletteShadowElevation,
    )
    val overlayShadowElevation = resolveOverlayShadowElevation(
        overlayShadowPolicy = overlayShadowPolicy,
        cardShadowElevation = cardShadowElevation,
        highContrast = highContrast,
        paletteShadowElevation = effectivePaletteShadowElevation,
    )
    // Tonal containers already encode depth through surfaceContainer roles;
    // applying tonalElevation on top double-tints surfaceContainerHigh.
    val cardTonalElevation = if (look.card == CardStyle.TONAL) {
        0.dp
    } else {
        cardShadowElevation
    }
    return ResolvedSurfaceAndBorderTokens(
        tileShape = tileShape,
        feedShape = feedShape,
        segShape = segShape,
        cardSurface = cardSurface,
        cardContrastSurface = cardContrastSurface,
        tileSurface = tileSurface,
        sectionSurface = sectionSurface,
        panelSurface = panelSurface,
        surfaceTreatment = surfaceTreatment,
        chromeProfile = chromeProfile,
        isFrosted = isFrosted,
        isGloss = isGloss,
        glossHighlight = glossHighlight,
        glossCardSurface = glossCardSurface,
        frostedCardEnvelope = frostedCardEnvelope,
        aquaPorcelainCardEnvelope = aquaPorcelainCardEnvelope,
        cardContentColor = cardContentColor,
        rawBorderColor = rawBorderColor,
        cardBorder = cardBorder,
        panelBorder = panelBorder,
        viewportOverlaySurface = viewportOverlaySurface,
        viewportOverlayBorder = viewportOverlayBorder,
        cardAccentBarWidth = cardAccentBarWidth,
        cardAccentBarColor = cardAccentBarColor,
        cardAccentOutlineWidth = cardAccentOutlineWidth,
        cardAccentOutlineColor = cardAccentOutlineColor,
        cardTopRuleWidth = cardTopRuleWidth,
        cardBottomRuleWidth = cardBottomRuleWidth,
        shadowPolicy = shadowPolicy,
        elevatedChrome = elevatedChrome,
        cardShadowElevation = cardShadowElevation,
        chromeShadowElevation = chromeShadowElevation,
        overlayShadowElevation = overlayShadowElevation,
        flatOverlayChrome = flatOverlayChrome,
        cardTonalElevation = cardTonalElevation,
    )
}

/** Resolves semantic surface treatment descriptor from [LayoutPack.navChrome] per `skin-contracts.v1.json`. */
fun resolveSurfaceTreatment(layout: LayoutPack): SurfaceTreatment = when (layout.navChrome) {
    NavChrome.BOTTOM_DOCK,
    NavChrome.LIQUID_GLASS,
    NavChrome.ORBITAL_HUD,
    NavChrome.PSP_XMB,
    -> SurfaceTreatment.FROSTED

    NavChrome.FRUTIGER_AERO,
    -> SurfaceTreatment.GLOSS

    NavChrome.MAC_AQUA,
    -> SurfaceTreatment.AQUA_PORCELAIN

    NavChrome.SKEUOMORPH,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    -> SurfaceTreatment.BEVEL

    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.BRUTALIST,
    NavChrome.COMPACT_DOCK,
    NavChrome.CYBERPUNK,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.PIP_BOY,
    NavChrome.STARGATE_COMMAND,
    NavChrome.SWISS_GRID,
    NavChrome.TOP_PIVOT,
    -> SurfaceTreatment.STANDARD
}

/**
 * Resolves semantic box/terminal chrome profile from [LayoutPack.navChrome],
 * separating ornamented Terminal/CRT chrome (`BOTTOM_TERMINAL`, `PIP_BOY`),
 * raw flat Brutalist chrome (`BRUTALIST`), and standard chrome (`COMPACT_DOCK` and others).
 */
fun resolveChromeProfile(layout: LayoutPack): ChromeProfile = when (layout.navChrome) {
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.PIP_BOY,
    -> ChromeProfile.TERMINAL_CRT

    NavChrome.BRUTALIST,
    -> ChromeProfile.BRUTALIST

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.COMPACT_DOCK,
    NavChrome.CYBERPUNK,
    NavChrome.FRUTIGER_AERO,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.MAC_AQUA,
    NavChrome.ORBITAL_HUD,
    NavChrome.PSP_XMB,
    NavChrome.SKEUOMORPH,
    NavChrome.STARGATE_COMMAND,
    NavChrome.SWISS_GRID,
    NavChrome.TOP_PIVOT,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    -> ChromeProfile.STANDARD
}

/**
 * Resolves exhaustive [WorldChatChromeTokens] for all 21 [NavChrome] layout packs so
 * `WorldChatBar` and nearby chat toasts never fall through to non-exhaustive `else ->` blocks.
 */
fun resolveWorldChatChrome(navChrome: NavChrome): WorldChatChromeTokens {
    val barChromeStyle = when (navChrome) {
        NavChrome.LIQUID_GLASS,
        NavChrome.ORBITAL_HUD,
        NavChrome.BOTTOM_DOCK,
        -> WorldChatBarChromeStyle.FROSTED_GLASS

        NavChrome.FRUTIGER_AERO -> WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS

        NavChrome.PSP_XMB -> WorldChatBarChromeStyle.PSP_XMB_FROSTED

        NavChrome.TOP_PIVOT -> WorldChatBarChromeStyle.TOP_PIVOT_ACCENT

        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> WorldChatBarChromeStyle.BEVEL_3D

        NavChrome.SKEUOMORPH -> WorldChatBarChromeStyle.SKEUOMORPH_BEVEL

        NavChrome.PIP_BOY -> WorldChatBarChromeStyle.PIP_BOY_BRACKETS

        NavChrome.STARGATE_COMMAND -> WorldChatBarChromeStyle.STARGATE_FRAME

        NavChrome.CYBERPUNK -> WorldChatBarChromeStyle.CYBERPUNK_TICKS

        NavChrome.LEFT_RAIL -> WorldChatBarChromeStyle.ART_DECO_STEPPED

        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.COMPACT_DOCK,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        -> WorldChatBarChromeStyle.STANDARD
    }
    val barShadowPolicy = when (navChrome) {
        NavChrome.SKEUOMORPH -> WorldChatBarShadowPolicy.CARD_ELEVATION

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
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.CYBERPUNK,
        -> WorldChatBarShadowPolicy.DEFAULT
    }
    val toastChromeStyle = when (navChrome) {
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> NearbyChatToastChromeStyle.BEVEL_3D

        NavChrome.SKEUOMORPH -> NearbyChatToastChromeStyle.SKEUOMORPH_BEVEL

        NavChrome.FRUTIGER_AERO -> NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS

        NavChrome.PSP_XMB -> NearbyChatToastChromeStyle.PSP_XMB_FROSTED

        NavChrome.MAC_AQUA -> NearbyChatToastChromeStyle.MAC_AQUA_GEL

        NavChrome.PIP_BOY -> NearbyChatToastChromeStyle.PIP_BOY_BRACKETS

        NavChrome.STARGATE_COMMAND -> NearbyChatToastChromeStyle.STARGATE_FRAME

        NavChrome.CYBERPUNK -> NearbyChatToastChromeStyle.CYBERPUNK_TICKS

        NavChrome.LEFT_RAIL -> NearbyChatToastChromeStyle.ART_DECO_STEPPED

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        -> NearbyChatToastChromeStyle.STANDARD
    }
    val toastSurfacePolicy = when (navChrome) {
        NavChrome.BRUTALIST,
        NavChrome.BOTTOM_TERMINAL,
        -> NearbyChatToastSurfacePolicy.HUD_OVERLAY_ALPHA

        NavChrome.CYBERPUNK -> NearbyChatToastSurfacePolicy.CYBERPUNK_HIGH_OPACITY

        NavChrome.SKEUOMORPH -> NearbyChatToastSurfacePolicy.ELEVATED_TACTILE

        NavChrome.BOTTOM_DOCK,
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
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        -> NearbyChatToastSurfacePolicy.STANDARD
    }
    val toastBorderPolicy = when (navChrome) {
        NavChrome.STARGATE_COMMAND,
        NavChrome.LEFT_RAIL,
        NavChrome.M3_EXPRESSIVE,
        -> NearbyChatToastBorderPolicy.NONE

        NavChrome.BRUTALIST -> NearbyChatToastBorderPolicy.BRUTALIST_HUD

        NavChrome.BOTTOM_TERMINAL -> NearbyChatToastBorderPolicy.WIREFRAME_HUD

        NavChrome.CYBERPUNK -> NearbyChatToastBorderPolicy.CYBERPUNK_CONTRAST_CLAMPED

        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> NearbyChatToastBorderPolicy.BEVEL_TRANSPARENT

        NavChrome.SKEUOMORPH -> NearbyChatToastBorderPolicy.SKEUOMORPH_CONTROL

        NavChrome.BOTTOM_DOCK,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        -> NearbyChatToastBorderPolicy.STANDARD_UNFOCUSED
    }
    return WorldChatChromeTokens(
        barChromeStyle = barChromeStyle,
        barShadowPolicy = barShadowPolicy,
        toastChromeStyle = toastChromeStyle,
        toastSurfacePolicy = toastSurfacePolicy,
        toastBorderPolicy = toastBorderPolicy,
    )
}

/**
 * Resolves an exhaustive [RadarChromeProfile] for all 21 [NavChrome] layout packs, unifying
 * radar perimeter, sound-radar reticle, crosshair, concentric rings, and heading cone alpha.
 */
fun resolveRadarChromeProfile(navChrome: NavChrome): RadarChromeProfile {
    val perimeterStyle = when (navChrome) {
        NavChrome.PIP_BOY -> RadarPerimeterStyle.PIP_BOY_SCOPE

        NavChrome.STARGATE_COMMAND -> RadarPerimeterStyle.STARGATE_CHEVRONS

        NavChrome.LIQUID_GLASS -> RadarPerimeterStyle.LIQUID_GLASS_HALO

        NavChrome.ORBITAL_HUD -> RadarPerimeterStyle.ORBITAL_DUAL_RING

        NavChrome.M3_EXPRESSIVE -> RadarPerimeterStyle.M3_SUBTLE_FILL

        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> RadarPerimeterStyle.RETRO_BEVEL_RING

        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        -> RadarPerimeterStyle.GLOSS_SPECULAR_RING

        NavChrome.PSP_XMB -> RadarPerimeterStyle.XMB_SILK_RING

        NavChrome.CYBERPUNK -> RadarPerimeterStyle.CYBERPUNK_CHAMFER

        NavChrome.TOP_PIVOT -> RadarPerimeterStyle.TOP_PIVOT_TICKS

        NavChrome.LEFT_RAIL -> RadarPerimeterStyle.ART_DECO_PERIMETER

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.COMPACT_DOCK,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> RadarPerimeterStyle.STANDARD
    }
    val soundRadarReticleStyle = when (navChrome) {
        NavChrome.STARGATE_COMMAND -> SoundRadarReticleStyle.STARGATE_CHEVRONS

        NavChrome.PIP_BOY -> SoundRadarReticleStyle.PIP_BOY_COMPASS

        NavChrome.CYBERPUNK -> SoundRadarReticleStyle.CYBERPUNK_OCTAGON

        NavChrome.FRUTIGER_AERO -> SoundRadarReticleStyle.FRUTIGER_AERO_ORB

        NavChrome.LEFT_RAIL -> SoundRadarReticleStyle.ART_DECO_PERIMETER

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> SoundRadarReticleStyle.CARDINAL_TICKS
    }
    val crosshairStyle = when (navChrome) {
        NavChrome.STARGATE_COMMAND -> RadarCrosshairStyle.STARGATE_RETICLE

        NavChrome.CYBERPUNK -> RadarCrosshairStyle.CYBERPUNK

        NavChrome.TOP_PIVOT -> RadarCrosshairStyle.TOP_PIVOT_PRIMARY

        NavChrome.LEFT_RAIL -> RadarCrosshairStyle.ART_DECO

        NavChrome.PIP_BOY -> RadarCrosshairStyle.PIP_BOY_DELEGATED

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> RadarCrosshairStyle.STANDARD_OUTLINE
    }
    val ringStyle = when (navChrome) {
        NavChrome.STARGATE_COMMAND -> RadarRingStyle.STARGATE_TACTICAL

        NavChrome.CYBERPUNK -> RadarRingStyle.CYBERPUNK

        NavChrome.LEFT_RAIL -> RadarRingStyle.ART_DECO

        NavChrome.PIP_BOY -> RadarRingStyle.PIP_BOY

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> RadarRingStyle.STANDARD
    }
    val headingConeAlpha = when (navChrome) {
        NavChrome.PIP_BOY -> 0.22f

        NavChrome.STARGATE_COMMAND -> 0.26f

        NavChrome.CYBERPUNK -> 0.28f

        NavChrome.LIQUID_GLASS -> 0.18f

        NavChrome.ORBITAL_HUD -> 0.20f

        NavChrome.M3_EXPRESSIVE -> 0.26f

        NavChrome.TOP_PIVOT -> 0.28f

        NavChrome.LEFT_RAIL -> 0.25f

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.COMPACT_DOCK,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> 0.22f
    }
    val headingConeCrtAlpha = if (navChrome == NavChrome.PIP_BOY) 0.30f else headingConeAlpha
    return RadarChromeProfile(
        perimeterStyle = perimeterStyle,
        soundRadarReticleStyle = soundRadarReticleStyle,
        crosshairStyle = crosshairStyle,
        ringStyle = ringStyle,
        headingConeAlpha = headingConeAlpha,
        headingConeCrtAlpha = headingConeCrtAlpha,
    )
}

/** Resolves card shape for the given [LayoutPack] and [LayoutLook]. */
fun resolveCardShape(layout: LayoutPack): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> RoundedCornerShape(
        topStart = 0.dp,
        bottomStart = 0.dp,
        topEnd = layout.cornerMedium,
        bottomEnd = layout.cornerMedium,
    )

    CardStyle.CHAMFER -> resolveChamferShape(
        layout = layout,
        role = ChamferSurfaceRole.CARD,
    )

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerMedium == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

    CardStyle.RULE, CardStyle.QUIET -> RectangleShape

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> RoundedCornerShape(layout.cornerMedium)

    CardStyle.TONAL -> RoundedCornerShape(layout.cornerMedium)
}

/** Resolves panel shape for floating [ThemedToolPanel] containers. */
fun resolvePanelShape(
    layout: LayoutPack,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> lcars.panelShape

    CardStyle.CHAMFER -> resolveChamferShape(
        layout = layout,
        role = ChamferSurfaceRole.PANEL,
    )

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

    CardStyle.RULE, CardStyle.QUIET ->
        if (layout.cornerMedium == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerLarge)

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> RoundedCornerShape(layout.cornerLarge)

    CardStyle.TONAL -> RoundedCornerShape(layout.cornerLarge)
}

/** Resolves pack-matched top sheet corner geometry for bottom sheets across all 21 packs. */
fun resolveSheetTopShape(
    layout: LayoutPack,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> lcars.sheetTopShape

    CardStyle.CHAMFER -> resolveTopEdgeChamferShape(layout.chamferMode)

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerMedium,
            topEnd = layout.cornerMedium,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    }

    CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerMedium == 0.dp) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerMedium,
            topEnd = layout.cornerMedium,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    }

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerLarge,
            topEnd = layout.cornerLarge,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    }

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (layout.isSharpCorners) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerLarge,
            topEnd = layout.cornerLarge,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    }
}

/** Resolves leading-edge sheet corner geometry (`topStart`/`bottomStart` shaped, trailing flat) for trailing side sheets. */
fun resolveSheetLeadingEdgeShape(
    layout: LayoutPack,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> lcars.sheetLeadingEdgeShape

    CardStyle.CHAMFER -> resolveLeadingEdgeChamferShape(layout.chamferMode)

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerMedium,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = layout.cornerMedium,
        )
    }

    CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerMedium == 0.dp) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerMedium,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = layout.cornerMedium,
        )
    }

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerLarge,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = layout.cornerLarge,
        )
    }

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (layout.isSharpCorners) {
        RectangleShape
    } else {
        RoundedCornerShape(
            topStart = layout.cornerLarge,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = layout.cornerLarge,
        )
    }
}

/** Resolves the chamfered drag handle shape for `CardStyle.CHAMFER` bottom sheets from [resolvedLook]. */
fun resolveSheetChamferDragHandleShape(resolvedLook: ResolvedLook): CutCornerShape = resolveMicroChromeChamferShape(resolvedLook.chamferMode)

/** Resolves input field shape modeled on `look.js` and the Stitch LCARS mockup. */
fun resolveInputShape(
    layout: LayoutPack,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> lcars.inputShape

    CardStyle.CHAMFER -> {
        val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
        resolveChamferShape(
            layout = layout,
            cyberpunkCutSize = cutSize,
            symmetricCutSize = cutSize,
        )
    }

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.RULE, CardStyle.QUIET ->
        if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
        RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))
}

/**
 * Resolves multi-line input field shape for [layout].
 * Uses density-scaled [LcarsChromeTokens.multilineInputShape] for `CardStyle.CAP` so tall editors
 * keep bounded trailing corners inside Material 3 text padding, and delegates to [resolveInputShape]
 * for all other card styles.
 */
fun resolveMultilineInputShape(
    layout: LayoutPack,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): Shape = if (layout.look.card == CardStyle.CAP) {
    lcars.multilineInputShape
} else {
    resolveInputShape(layout, lcars)
}

/** Resolves semantic linear/stacked progress track shape purely from a [LayoutPack] and its [LayoutLook]. */
fun resolveTrackShape(layout: LayoutPack): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP, CardStyle.TONAL -> LookResolver.PILL_CORNER_SHAPE

    CardStyle.CHAMFER -> {
        val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
        resolveChamferShape(
            layout = layout,
            cyberpunkCutSize = cutSize,
            symmetricCutSize = cutSize,
        )
    }

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.RULE, CardStyle.QUIET ->
        if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.BEVEL -> when {
        LookResolver.isSharpBevel(layout) -> RectangleShape
        layout.cornerSmall >= 10.dp -> RoundedCornerShape(999.dp)
        else -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
    }

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> if (layout.cornerSmall >= 10.dp) {
        RoundedCornerShape(999.dp)
    } else {
        RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
    }
}

/**
 * Builds the worst-case opaque + frosted composited background envelope over `#000000` and
 * `#FFFFFF` for `NavChrome.PSP_XMB` frosted headers so text, subtitles, dots, and dividers
 * satisfy WCAG 2.2 AA contrast across all 64 canonical palettes.
 */
internal fun pspXmbFrostedHeaderCompositeEnvelope(
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): List<Color> {
    val baseSurface = colorScheme.surfaceContainerLow.copy(alpha = 1f)
    val isLight = extra?.isLight ?: ColorContrast.isLightSurface(baseSurface)
    val highlight = extra?.specularHighlight ?: if (isLight) Color.White else colorScheme.onSurface
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = baseSurface,
        alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
        minTextContrast = minTextContrast,
    )
    return listOf(baseSurface) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
    )
}

/**
 * Resolves header foreground and opaque reference background from [LayoutLook.head] and [LayoutLook.card].
 */
fun resolveHeaderColors(
    layout: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Pair<Color, Color> {
    val look = layout.look
    val chromeProfile = resolveChromeProfile(layout)
    val textFloor = ColorContrast.textFloor(highContrast)
    return when {
        (look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER) ||
            look.head == HeadStyle.TITLEBAR -> {
            val bg = accentColor.copy(alpha = 1f)
            val preferred = when {
                bg == colorScheme.primary -> colorScheme.onPrimary
                bg == colorScheme.secondary -> colorScheme.onSecondary
                bg == colorScheme.tertiary -> colorScheme.onTertiary
                bg == colorScheme.error -> colorScheme.onError
                extra != null && bg == extra.ok -> extra.onOk
                extra != null && bg == extra.warn -> extra.onWarn
                extra != null && bg == extra.info -> extra.onInfo
                extra != null && bg == extra.badge -> extra.onBadge
                else -> colorScheme.onPrimary
            }
            val fg = ColorContrast.bestOnColor(bg, preferred, colorScheme.onSurface, textFloor)
            fg to bg
        }

        look.card == CardStyle.CHAMFER -> {
            if (highContrast) {
                val bg = colorScheme.surfaceContainerLow
                val fg = ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
                fg to bg
            } else {
                val bg = ColorContrast.blend(colorScheme.surfaceContainerLow, accentColor, 0.14f)
                val panelSurface = colorScheme.surfaceContainerLow.copy(alpha = 0.95f)
                val headerTint = accentColor.copy(alpha = 0.14f)
                val headerEnvelope = listOf(
                    bg,
                    ColorContrast.compositeOver(
                        headerTint,
                        ColorContrast.compositeOver(panelSurface, ColorContrast.BLACK),
                    ),
                    ColorContrast.compositeOver(
                        headerTint,
                        ColorContrast.compositeOver(panelSurface, ColorContrast.WHITE),
                    ),
                )
                val fg = ColorContrast.ensureMinContrastAgainstAll(accentColor, headerEnvelope, textFloor)
                fg to bg
            }
        }

        chromeProfile == ChromeProfile.TERMINAL_CRT -> {
            val baseBg = if (layout.cornerSmall == 0.dp) colorScheme.surfaceContainerHighest else colorScheme.background
            val bg = if (highContrast) {
                colorScheme.background
            } else {
                ColorContrast.blend(baseBg, accentColor, 0.14f)
            }
            val fg = ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
            fg to bg
        }

        chromeProfile == ChromeProfile.BRUTALIST -> {
            val bg = colorScheme.surfaceContainer
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
            fg to bg
        }

        layout.navChrome == NavChrome.PSP_XMB -> {
            val bg = colorScheme.surfaceContainerLow
            if (highContrast) {
                val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
                fg to bg
            } else {
                val headerEnvelope = pspXmbFrostedHeaderCompositeEnvelope(
                    colorScheme = colorScheme,
                    extra = extra,
                    minTextContrast = textFloor,
                )
                val fg = ColorContrast.ensureMinContrastAgainstAll(colorScheme.onSurface, headerEnvelope, textFloor)
                fg to bg
            }
        }

        look.head == HeadStyle.PIVOT -> {
            val bg = if (look.card == CardStyle.FLAT) colorScheme.surface else colorScheme.surfaceContainerLow
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
            fg to bg
        }

        look.head == HeadStyle.RULE -> {
            val bg = colorScheme.surfaceContainer
            val fg = if (highContrast) {
                ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
            } else {
                val panelSurface = colorScheme.surfaceContainer.copy(alpha = 0.96f)
                val headerEnvelope = listOf(
                    bg,
                    ColorContrast.compositeOver(panelSurface, ColorContrast.BLACK),
                    ColorContrast.compositeOver(panelSurface, ColorContrast.WHITE),
                )
                ColorContrast.ensureMinContrastAgainstAll(accentColor, headerEnvelope, textFloor)
            }
            fg to bg
        }

        look.card in setOf(
            CardStyle.SOFT,
            CardStyle.BEVEL,
            CardStyle.GLOSS,
            CardStyle.FROSTED,
            CardStyle.TONAL,
        ) -> {
            val bg = ColorContrast.blend(colorScheme.surfaceContainerHigh, accentColor, 0.08f)
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
            fg to bg
        }

        else -> {
            val bg = colorScheme.surfaceContainer
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
            fg to bg
        }
    }
}

/**
 * Default drop-shadow elevation for opaque elevated chrome and floating overlays whose inline
 * card style stays flat (`0.dp`), such as Art Deco `CardStyle.RULE` and Press `CardStyle.QUIET`
 * under [ShadowPolicy.ELEVATED].
 */
val DEFAULT_ELEVATED_CHROME_SHADOW_ELEVATION: Dp = 4.dp

/** Safe mobile upper bound for palette-declared drop-shadow elevation. */
val MAX_PALETTE_SHADOW_ELEVATION: Dp = 12.dp

/** Safe mobile upper bound for palette-declared drop-shadow blur radius. */
val MAX_PALETTE_SHADOW_BLUR_RADIUS: Dp = 24.dp

/** Minimum shimmer sweep cycle duration (seconds) allowed for decorative shimmer animations. */
const val MIN_PALETTE_SHIMMER_SPEED: Float = 0.5f

/** Maximum shimmer sweep cycle duration (seconds) allowed for decorative shimmer animations. */
const val MAX_PALETTE_SHIMMER_SPEED: Float = 12f

/** Clamps a palette shadow elevation to the safe mobile range `[0.dp, MAX_PALETTE_SHADOW_ELEVATION]`. */
fun clampPaletteShadowElevation(elevation: Dp): Dp = if (!elevation.value.isFinite() || elevation <= 0.dp) {
    0.dp
} else {
    elevation.coerceAtMost(MAX_PALETTE_SHADOW_ELEVATION)
}

/** Normalizes a shimmer gradient angle in degrees into `[0f, 360f)`. */
fun normalizeShimmerAngleDegrees(angle: Float): Float {
    if (!angle.isFinite()) return 90f
    return ((angle % 360f) + 360f) % 360f
}

/**
 * Resolves clamped, high-contrast-gated [ResolvedPaletteShadowTokens] from a palette's
 * [ShadowEffect].
 */
fun resolvePaletteShadowTokens(
    shadows: ShadowEffect?,
    highContrast: Boolean = false,
): ResolvedPaletteShadowTokens {
    if (highContrast || shadows == null || !shadows.enabled) {
        return ResolvedPaletteShadowTokens()
    }
    val elevation = clampPaletteShadowElevation(shadows.elevation.dp)
    val blurRadius = if (!shadows.blur.isFinite() || shadows.blur <= 0f) {
        0.dp
    } else {
        shadows.blur.dp.coerceAtMost(MAX_PALETTE_SHADOW_BLUR_RADIUS)
    }
    if (elevation <= 0.dp && blurRadius <= 0.dp) {
        return ResolvedPaletteShadowTokens()
    }
    return ResolvedPaletteShadowTokens(
        enabled = true,
        elevation = elevation,
        blurRadius = blurRadius,
        color = Color(shadows.color),
    )
}

/**
 * Resolves clamped, high-contrast-gated [ResolvedPaletteShimmerTokens] from a palette's
 * [ShimmerEffect].
 */
fun resolvePaletteShimmerTokens(
    shimmer: ShimmerEffect?,
    highContrast: Boolean = false,
): ResolvedPaletteShimmerTokens {
    if (highContrast || shimmer == null || !shimmer.enabled) {
        return ResolvedPaletteShimmerTokens()
    }
    val intensity = if (shimmer.intensity.isFinite()) shimmer.intensity.coerceIn(0f, 1f) else 0f
    val speed = if (shimmer.speed.isFinite() && shimmer.speed > 0f) {
        shimmer.speed.coerceIn(MIN_PALETTE_SHIMMER_SPEED, MAX_PALETTE_SHIMMER_SPEED)
    } else {
        0f
    }
    if (intensity <= 0f || speed <= 0f) {
        return ResolvedPaletteShimmerTokens()
    }
    return ResolvedPaletteShimmerTokens(
        enabled = true,
        speed = speed,
        intensity = intensity,
        angleDegrees = normalizeShimmerAngleDegrees(shimmer.angle),
    )
}

private fun resolveSoftCardShadowElevation(navChrome: NavChrome): Dp = when (navChrome) {
    NavChrome.ORBITAL_HUD -> 8.dp

    NavChrome.BOTTOM_DOCK,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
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
    NavChrome.PIP_BOY,
    NavChrome.SKEUOMORPH,
    NavChrome.STARGATE_COMMAND,
    NavChrome.SWISS_GRID,
    NavChrome.TOP_PIVOT,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    -> 4.dp
}

/**
 * Resolves card drop-shadow elevation for [layout] from its canonical card style, shadow policy,
 * and optional clamped [paletteShadowElevation] when [ShadowPolicy.ELEVATED] is active and
 * [highContrast] is `false`.
 */
fun resolveCardShadowElevation(
    layout: LayoutPack,
    highContrast: Boolean = false,
    paletteShadowElevation: Dp = 0.dp,
): Dp = if (layout.shadowPolicy == ShadowPolicy.NONE) {
    0.dp
} else {
    val baseElevation = when (layout.look.card) {
        CardStyle.FROSTED -> 6.dp
        CardStyle.SOFT -> resolveSoftCardShadowElevation(layout.navChrome)
        CardStyle.GLOSS, CardStyle.TONAL -> 4.dp
        CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout) || highContrast) 0.dp else 2.dp
        CardStyle.CHAMFER -> if (layout.shadowPolicy == ShadowPolicy.ELEVATED) 2.dp else 0.dp
        CardStyle.BOX -> if (layout.shadowPolicy == ShadowPolicy.ELEVATED && !layout.uppercaseHeaders) 2.dp else 0.dp
        else -> 0.dp
    }
    if (
        layout.shadowPolicy == ShadowPolicy.ELEVATED &&
        layout.look.card != CardStyle.BEVEL &&
        !highContrast &&
        baseElevation > 0.dp
    ) {
        maxOf(baseElevation, clampPaletteShadowElevation(paletteShadowElevation))
    } else {
        baseElevation
    }
}

/**
 * Resolves opaque shell chrome drop-shadow elevation from [overlayShadowPolicy],
 * [cardShadowElevation], [highContrast], and optional clamped [paletteShadowElevation].
 *
 * Flat overlay packs (`overlayShadowPolicy != ShadowPolicy.ELEVATED`), `ShadowPolicy.NONE`, and
 * `ShadowPolicy.BEVEL` resolve to `0.dp`. Elevated packs apply positive [cardShadowElevation] or
 * [paletteShadowElevation] (in standard contrast mode) and fall back to
 * [DEFAULT_ELEVATED_CHROME_SHADOW_ELEVATION] when inline cards stay flat (`0.dp`), while keeping
 * `0.dp` in [highContrast] mode.
 */
fun resolveChromeShadowElevation(
    overlayShadowPolicy: ShadowPolicy,
    cardShadowElevation: Dp,
    highContrast: Boolean = false,
    paletteShadowElevation: Dp = 0.dp,
): Dp {
    if (overlayShadowPolicy != ShadowPolicy.ELEVATED) return 0.dp
    val clampedPaletteElevation = if (highContrast) {
        0.dp
    } else {
        clampPaletteShadowElevation(paletteShadowElevation)
    }
    return when {
        cardShadowElevation > 0.dp -> maxOf(cardShadowElevation, clampedPaletteElevation)
        highContrast -> 0.dp
        clampedPaletteElevation > 0.dp -> clampedPaletteElevation
        else -> DEFAULT_ELEVATED_CHROME_SHADOW_ELEVATION
    }
}

/**
 * Resolves opaque modal and floating overlay drop-shadow elevation from [overlayShadowPolicy],
 * [cardShadowElevation], [highContrast], and optional clamped [paletteShadowElevation].
 */
fun resolveOverlayShadowElevation(
    overlayShadowPolicy: ShadowPolicy,
    cardShadowElevation: Dp,
    highContrast: Boolean = false,
    paletteShadowElevation: Dp = 0.dp,
): Dp = resolveChromeShadowElevation(
    overlayShadowPolicy = overlayShadowPolicy,
    cardShadowElevation = cardShadowElevation,
    highContrast = highContrast,
    paletteShadowElevation = paletteShadowElevation,
)

/**
 * Resolves the Orbital HUD outer shell chrome (canopy, dock capsule, wide rail, desktop bars,
 * and desktop floaters) and beacon dot accent border color so [ColorScheme.primary] meets
 * [ColorContrast.chromeFloor] (`3.0:1` AA, or `4.5:1` when [highContrast] is true) against opaque
 * [ColorScheme.surfaceContainerHigh], [ColorScheme.surfaceContainer], and [ColorScheme.background]
 * as well as the frosted composite envelopes over `#000000` and `#FFFFFF` scenes.
 */
fun resolveOrbitalCapsuleBorderColor(
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): Color {
    val minRatio = ColorContrast.chromeFloor(highContrast)
    val isLight = ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val capsuleFrostedTint = ColorContrast.resolveLiquidGlassTintForContrast(
        baseTint = colorScheme.surfaceContainerHigh,
        alpha = 0.82f,
        highlight = highlight,
        isLight = isLight,
        highContrast = highContrast,
        refractionStrength = 0.95f,
    )
    val railFrostedTint = ColorContrast.resolveLiquidGlassTintForContrast(
        baseTint = colorScheme.surfaceContainer,
        alpha = 0.82f,
        highlight = highlight,
        isLight = isLight,
        highContrast = highContrast,
        refractionStrength = 0.95f,
    )
    val backgrounds = buildList {
        add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
        add(colorScheme.surfaceContainer.copy(alpha = 1f))
        add(colorScheme.background.copy(alpha = 1f))
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = capsuleFrostedTint,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = 0.95f,
            ),
        )
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = railFrostedTint,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = 0.95f,
            ),
        )
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
}
