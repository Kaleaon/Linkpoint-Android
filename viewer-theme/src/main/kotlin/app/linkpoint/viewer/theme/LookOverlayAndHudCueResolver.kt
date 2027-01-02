package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

internal fun resolveIsFlatWireframeOverlay(layout: LayoutPack): Boolean = (layout.look.card == CardStyle.BOX || layout.look.card == CardStyle.FLAT) &&
    resolveCardShadowElevation(layout) == 0.dp

/**
 * Returns true when [layout] suppresses overlay tonal elevation and drop shadows while
 * preserving hairline/wireframe borders: flat `CardStyle.BOX` / `CardStyle.FLAT` packs
 * (`TERMINAL`, `BRUTALIST`, `METRO`), sharp zero-elevation Swiss `CardStyle.RULE` packs
 * (`SWISS`), and rounded `CardStyle.BEVEL` packs (`SKEUOMORPH`) when [highContrast] is true.
 * Sharp bevel packs (`WIN95_CLASSIC`, `WINAMP_CLASSIC`) are excluded via [isSharpBevel] so
 * they keep `ShadowPolicy.BEVEL` and `bevel3DFrame` chrome in both standard and high-contrast
 * modes. Art Deco (`RULE_RAIL`) keeps inline `CardStyle.RULE` cards at `0.dp` while
 * preserving [ShadowPolicy.ELEVATED] for floating windows and modal overlays.
 */
internal fun resolveIsFlatOverlayChrome(
    layout: LayoutPack,
    highContrast: Boolean = false,
): Boolean = resolveIsFlatWireframeOverlay(layout) ||
    (
        isSwissGridLayout(layout) &&
            layout.look.card == CardStyle.RULE &&
            layout.cornerProfile == CornerProfile.SHARP &&
            resolveCardShadowElevation(layout) == 0.dp
        ) ||
    (highContrast && layout.look.card == CardStyle.BEVEL && !LookResolver.isSharpBevel(layout))

/**
 * Effective [ShadowPolicy] for modal and floating overlays, suppressing elevation to
 * [ShadowPolicy.NONE] for flat overlay packs (and high-contrast rounded bevel packs such as
 * `SKEUOMORPH`) while preserving canonical [LayoutPack.shadowPolicy].
 */
internal fun resolveOverlayShadowPolicy(
    layout: LayoutPack,
    highContrast: Boolean = false,
): ShadowPolicy = if (resolveIsFlatOverlayChrome(layout, highContrast = highContrast)) ShadowPolicy.NONE else layout.shadowPolicy

/**
 * Returns true when [layout] uses flat 1dp wireframe HUD borders and angular status indicator
 * shapes (`TERMINAL` and `BRUTALIST`), scoped strictly to `CardStyle.BOX` so CRT packs like
 * `PIP_BOY` (`CardStyle.CRT`, `1.5.dp` border), flat tile packs like `METRO`
 * (`CardStyle.FLAT`, `NavChrome.TOP_PIVOT`), and hairline rule packs like `SWISS` keep their
 * existing HUD token policy.
 */
internal fun resolveUsesWireframeHudChrome(layout: LayoutPack): Boolean = layout.look.card == CardStyle.BOX && resolveCardShadowElevation(layout) == 0.dp

/**
 * Shared active visual cue thickness policy for stateful HUD chips under [navChrome]:
 * `3.dp` bottom accent bar for [NavChrome.TOP_PIVOT], [wireframeBorderWidth] (default `1.dp`)
 * for flat wireframe HUD chrome ([NavChrome.BRUTALIST], [NavChrome.BOTTOM_TERMINAL]) and
 * hairline rule rail ([NavChrome.LEFT_RAIL]), and `2.dp` active border for all other framed packs.
 */
internal fun resolveHudChipActiveCueThickness(
    navChrome: NavChrome,
    wireframeBorderWidth: Dp = 1.dp,
): Dp = when (navChrome) {
    NavChrome.TOP_PIVOT -> 3.dp

    NavChrome.BRUTALIST,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LEFT_RAIL,
    -> wireframeBorderWidth

    NavChrome.BOTTOM_DOCK,
    NavChrome.LCARS_SPLIT_FRAME,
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
    NavChrome.SKEUOMORPH,
    NavChrome.CYBERPUNK,
    -> 2.dp
}

/**
 * Resolves the active HUD chip border width for [layout] using [usesWireframeHudChrome],
 * hairline rule rail ([NavChrome.LEFT_RAIL]), and the shared [hudChipActiveCueThicknessFor] policy.
 */
internal fun resolveHudChipActiveBorderWidth(
    layout: LayoutPack,
    controlBorderWidth: Dp = layout.borderWidth.coerceAtLeast(1.dp),
): Dp = when {
    layout.navChrome == NavChrome.TOP_PIVOT -> resolveHudChipActiveCueThickness(NavChrome.TOP_PIVOT)
    resolveUsesWireframeHudChrome(layout) || layout.navChrome == NavChrome.LEFT_RAIL -> controlBorderWidth
    else -> 2.dp
}

internal data class LookButtonColorTokens(
    val primaryBtnBg: Color,
    val primaryBtnFg: Color,
    val tonalBtnBg: Color,
    val tonalBtnFg: Color,
    val outlinedBtnBorder: Color,
    val outlinedBtnFg: Color,
    val textBtnFg: Color,
)

internal fun resolveLookButtonColorTokens(
    look: LayoutLook,
    chromeProfile: ChromeProfile,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    cardContrastSurface: Color,
    glossCardSurface: Color,
    glossHighlight: Color,
    frostedCardEnvelope: List<Color>,
    isFrosted: Boolean,
    isGloss: Boolean,
    paletteOverlayEnabled: Boolean,
    paletteOverlayColor: Color,
    paletteOverlayOpacity: Float,
    paletteOverlayBlendMode: String?,
    textFloor: Double,
    chromeFloor: Double,
): LookButtonColorTokens {
    val primaryBtnBg = colorScheme.primary
    val primaryBtnFg = if (isGloss) {
        ColorContrast.bestOnGlossedColor(
            base = primaryBtnBg,
            highlight = glossHighlight,
            preferred = colorScheme.onPrimary,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(primaryBtnBg, colorScheme.onPrimary, colorScheme.onSurface, textFloor)
    }
    val tonalBtnBg = colorScheme.secondaryContainer
    val tonalBtnFg = if (isGloss) {
        ColorContrast.bestOnGlossedColor(
            base = tonalBtnBg,
            highlight = glossHighlight,
            preferred = colorScheme.onSecondaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(tonalBtnBg, colorScheme.onSecondaryContainer, colorScheme.onSurface, textFloor)
    }
    val rawOutlinedBtnBorder = if (
        look.card == CardStyle.CAP ||
        look.card == CardStyle.CHAMFER ||
        chromeProfile == ChromeProfile.TERMINAL_CRT
    ) {
        colorScheme.primary
    } else {
        colorScheme.outline
    }
    val outlinedBtnSurfaces = if (isFrosted) {
        val frostedButtonTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = applyPaletteOverlayIfEnabled(
                paletteOverlayEnabled = paletteOverlayEnabled,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                baseTint = colorScheme.surfaceContainerHigh,
            ),
            alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            minTextContrast = textFloor,
        )
        listOf(cardContrastSurface) + ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedButtonTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
        )
    } else {
        listOf(cardContrastSurface)
    }
    val outlinedBtnBorder = when {
        isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            rawOutlinedBtnBorder,
            outlinedBtnSurfaces,
            chromeFloor,
        )

        isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
            rawOutlinedBtnBorder,
            cardContrastSurface,
            glossCardSurface,
            chromeFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            rawOutlinedBtnBorder,
            cardContrastSurface,
            chromeFloor,
        )
    }
    val outlinedBtnFg = when {
        isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            outlinedBtnSurfaces,
            textFloor,
        )

        isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
            colorScheme.primary,
            cardContrastSurface,
            glossCardSurface,
            textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            colorScheme.primary,
            cardContrastSurface,
            textFloor,
        )
    }
    val textBtnFg = when {
        isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            frostedCardEnvelope,
            textFloor,
        )

        isGloss -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            listOf(
                cardContrastSurface,
                glossCardSurface,
                colorScheme.surface,
                ColorContrast.aeroGlossCompositedSurface(colorScheme.surface, glossHighlight),
            ),
            textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            colorScheme.primary,
            cardContrastSurface,
            textFloor,
        )
    }
    return LookButtonColorTokens(
        primaryBtnBg = primaryBtnBg,
        primaryBtnFg = primaryBtnFg,
        tonalBtnBg = tonalBtnBg,
        tonalBtnFg = tonalBtnFg,
        outlinedBtnBorder = outlinedBtnBorder,
        outlinedBtnFg = outlinedBtnFg,
        textBtnFg = textBtnFg,
    )
}

internal data class HudOverlayLookTokens(
    val controlBorderWidth: Dp,
    val hudChipActiveBorderWidth: Dp,
    val hudChipInactiveAlpha: Float,
    val hudChipLabelFontFamily: FontFamily,
    val hudChipLabelLetterSpacing: TextUnit,
    val chipLabelLetterSpacing: TextUnit,
    val hudOverlayBorderWidth: Dp,
    val hudOverlaySurfaceAlpha: Float,
    val hudBannerSurfaceAlpha: Float,
    val hudMacroStripSurfaceAlpha: Float,
    val hudBannerBorderAlpha: Float,
    val hudOverlayBorderAlpha: Float,
    val statusDotShape: Shape,
    val hudStatusIndicatorShape: Shape,
    val swatchShape: Shape,
)

internal fun resolveHudOverlayLookTokens(
    layout: LayoutPack,
    look: LayoutLook,
    chromeProfile: ChromeProfile,
    colorScheme: ColorScheme,
    lcarsTokens: LcarsChromeTokens,
    cardContrastSurface: Color,
    panelSurface: Color,
    highContrast: Boolean,
    chromeFloor: Double,
    glassEnabled: Boolean = true,
): HudOverlayLookTokens {
    val controlBorderWidth = layout.borderWidth.coerceAtLeast(if (highContrast) 2.dp else 1.dp)
    val isBrutalist = chromeProfile == ChromeProfile.BRUTALIST
    val usesWireframeHud = resolveUsesWireframeHudChrome(layout)
    val hudChipActiveBorderWidth = resolveHudChipActiveBorderWidth(layout, controlBorderWidth)
    val hudChipInactiveAlpha = when {
        isBrutalist || highContrast -> 1.0f
        look.card == CardStyle.CAP -> lcarsTokens.hudChipInactiveAlpha
        else -> 0.88f
    }
    val hudChipLabelFontFamily = if (isBrutalist) layout.monoFontFamily else layout.bodyFontFamily
    val chipLabelLetterSpacing = when {
        isBrutalist -> layout.headerLetterSpacing.em
        layout.uppercaseHeaders -> 0.9.sp
        else -> 0.sp
    }
    val isCyberpunkOrWireframeHud = usesWireframeHud || layout.navChrome == NavChrome.CYBERPUNK
    val hudOverlayBorderWidth = if (usesWireframeHud || highContrast) controlBorderWidth else 1.5.dp
    val opaqueHudOverlays = isBrutalist || highContrast || !glassEnabled
    val hudOverlaySurfaceAlpha = if (opaqueHudOverlays) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
    val hudBannerSurfaceAlpha = if (opaqueHudOverlays) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
    val hudMacroStripSurfaceAlpha = if (opaqueHudOverlays) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
    val hudBorderSurfaces = listOf(
        cardContrastSurface,
        panelSurface,
        colorScheme.surfaceContainer,
        colorScheme.background,
    )
    val hudBannerBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast || !glassEnabled) {
        1.0f
    } else {
        ColorContrast.resolveInteractiveBorderColor(
            borderColor = colorScheme.outlineVariant.copy(alpha = 0.85f),
            backgrounds = hudBorderSurfaces,
            minRatio = chromeFloor,
        ).alpha
    }
    val hudOverlayBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast || !glassEnabled) {
        1.0f
    } else {
        ColorContrast.resolveInteractiveBorderColor(
            borderColor = colorScheme.outlineVariant.copy(alpha = 0.55f),
            backgrounds = hudBorderSurfaces,
            minRatio = chromeFloor,
        ).alpha
    }
    val statusDotShape = when {
        layout.look.card == CardStyle.CHAMFER -> resolveBadgeShape(layout)
        layout.cornerProfile == CornerProfile.SHARP -> RectangleShape
        else -> CircleShape
    }
    val hudStatusIndicatorShape = resolveHudStatusIndicatorShape(layout)
    val swatchShape = LookResolver.swatchShapeFor(layout)
    return HudOverlayLookTokens(
        controlBorderWidth = controlBorderWidth,
        hudChipActiveBorderWidth = hudChipActiveBorderWidth,
        hudChipInactiveAlpha = hudChipInactiveAlpha,
        hudChipLabelFontFamily = hudChipLabelFontFamily,
        hudChipLabelLetterSpacing = chipLabelLetterSpacing,
        chipLabelLetterSpacing = chipLabelLetterSpacing,
        hudOverlayBorderWidth = hudOverlayBorderWidth,
        hudOverlaySurfaceAlpha = hudOverlaySurfaceAlpha,
        hudBannerSurfaceAlpha = hudBannerSurfaceAlpha,
        hudMacroStripSurfaceAlpha = hudMacroStripSurfaceAlpha,
        hudBannerBorderAlpha = hudBannerBorderAlpha,
        hudOverlayBorderAlpha = hudOverlayBorderAlpha,
        statusDotShape = statusDotShape,
        hudStatusIndicatorShape = hudStatusIndicatorShape,
        swatchShape = swatchShape,
    )
}
