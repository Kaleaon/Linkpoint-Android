package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DialogFooterBackgroundRole
import app.linkpoint.viewer.theme.DialogFooterChromeTokens
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

/**
 * Pure, JVM-testable WCAG 2.2 AA verified modal chrome tokens shared by [ThemedDialog] and
 * [ThemedBottomSheet] across all 21 [LayoutPack] shells and all Ktheme palettes.
 */
@Immutable
data class ModalChromeTokens(
    val panelStyle: PanelChromeStyle,
    val dialogShape: Shape,
    val surfaceColor: Color,
    val opaqueSurfaceRef: Color,
    val contentColor: Color,
    val headerForeground: Color,
    val headerBackgroundRef: Color,
    val subtitleColor: Color,
    val subtitleBackgroundRef: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val border: BorderStroke?,
    val dragHandleColor: Color,
    val destructiveContainer: Color,
    val destructiveContent: Color,
    val dismissContent: Color,
)

private const val MODAL_FROSTED_GLASS_ALPHA = 0.88f
private const val MODAL_FROSTED_GLASS_REFRACTION = 0.95f

val DEFAULT_DIALOG_MAX_WIDTH: Dp = 460.dp

const val THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG = "themed_dialog_editorial_footer_divider"
const val THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG = "themed_dialog_brutalist_footer_divider"
const val THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG = "themed_dialog_terminal_footer_divider"
const val THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG = "themed_dialog_swiss_footer_divider"
const val THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG = "themed_dialog_art_deco_footer_divider"
const val THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG = "themed_dialog_cyberpunk_footer_divider"
const val THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG = "themed_dialog_stargate_footer_divider"
const val THEMED_DIALOG_FOOTER_ACTION_ROW_TAG = "themed_dialog_footer_action_row"

@Immutable
data class ThemedDialogFooterChrome(
    val showDivider: Boolean,
    val dividerTestTag: String?,
    val backgroundColor: Color,
    val horizontalInsetOffset: Dp,
)

fun resolveThemedDialogFooterChrome(
    tokens: DialogFooterChromeTokens,
    colorScheme: ColorScheme,
    chromeProfile: ChromeProfile = ChromeProfile.STANDARD,
): ThemedDialogFooterChrome {
    // Tokenized footer chrome (editorial/brutalist/Swiss) from viewer-theme, with the
    // Terminal CRT footer rule preserved: a terminal profile always shows its divider
    // over a transparent footer, even though its footer tokens resolve to NONE/tint.
    val isTerminal = chromeProfile == ChromeProfile.TERMINAL_CRT
    val tokenDividerTag = when (tokens.dividerKind) {
        DialogFooterDividerKind.NONE -> null
        DialogFooterDividerKind.EDITORIAL -> THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
        DialogFooterDividerKind.BRUTALIST -> THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG
        DialogFooterDividerKind.SWISS_HAIRLINE -> THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG
        DialogFooterDividerKind.ART_DECO_RULE -> THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG
        DialogFooterDividerKind.CYBERPUNK_RULE -> THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG
        DialogFooterDividerKind.STARGATE_RULE -> THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG
    }
    return ThemedDialogFooterChrome(
        showDivider = tokens.showDivider || isTerminal,
        dividerTestTag = tokenDividerTag
            ?: if (isTerminal) THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG else null,
        backgroundColor = if (isTerminal) {
            Color.Transparent
        } else {
            when (tokens.backgroundRole) {
                DialogFooterBackgroundRole.TRANSPARENT -> Color.Transparent
                DialogFooterBackgroundRole.SURFACE_DIM_TINT -> colorScheme.surfaceDim.copy(alpha = 0.22f)
            }
        },
        horizontalInsetOffset = tokens.horizontalInsetOffset,
    )
}

/**
 * Pre-tokenization footer chrome resolution retained for callers/tests keyed on
 * [HeadStyle]/[ChromeProfile]; the horizontal inset matches the former hardcoded
 * `dialogPad + 2.dp` footer padding.
 */
fun resolveThemedDialogFooterChrome(
    headStyle: HeadStyle,
    chromeProfile: ChromeProfile,
    colorScheme: ColorScheme,
): ThemedDialogFooterChrome {
    val isEditorial = headStyle == HeadStyle.EDITORIAL
    val isBrutalist = chromeProfile == ChromeProfile.BRUTALIST
    val isTerminal = chromeProfile == ChromeProfile.TERMINAL_CRT
    return ThemedDialogFooterChrome(
        showDivider = isEditorial || isBrutalist || isTerminal,
        dividerTestTag = when {
            isEditorial -> THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
            isBrutalist -> THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG
            isTerminal -> THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG
            else -> null
        },
        backgroundColor = if (isEditorial || isBrutalist || isTerminal) {
            Color.Transparent
        } else {
            colorScheme.surfaceDim.copy(alpha = 0.22f)
        },
        horizontalInsetOffset = 2.dp,
    )
}

/**
 * Resolves WCAG-verified modal chrome tokens (`>= resolved.textFloor` text, `>= resolved.chromeFloor`
 * border, drag-handle, and close-icon contrast) from [panelChromeStyle] and [ResolvedLook] for any
 * palette × layout pair.
 */
fun modalChromeTokens(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
    resolvedLook: ResolvedLook? = null,
    glassEnabled: Boolean = true,
): ModalChromeTokens {
    val resolved = resolveLookOrDefault(pack, colorScheme, extra, resolvedLook)
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        typography = typography,
        extra = extra,
        resolvedLook = resolved,
        glassEnabled = glassEnabled,
    )
    val (headerFg, headerBgRef) = LookResolver.headerColorsFor(
        layout = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = resolved.highContrast,
    )

    val surfaceTreatment = resolved.surfaceTreatment
    val textFloor = resolved.textFloor
    val chromeFloor = resolved.chromeFloor
    val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED
    val isFrostedGlass = isFrosted && glassEnabled
    val isGloss = surfaceTreatment == SurfaceTreatment.GLOSS
    val isAquaPorcelain = surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val baseSurfaceRef = when {
        resolved.chromeProfile == ChromeProfile.TERMINAL_CRT -> colorScheme.background
        isFrosted || isGloss -> colorScheme.surfaceContainerHigh
        else -> resolved.panelSurface.copy(alpha = 1f)
    }
    val opaqueSurfaceRef = if (isGloss) {
        ColorContrast.aeroGlossCompositedSurface(base = baseSurfaceRef, highlight = glossHighlight)
    } else {
        baseSurfaceRef
    }
    val surfaceColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = opaqueSurfaceRef,
        glassEnabled = glassEnabled,
        highContrast = resolved.highContrast,
    )
    val isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(colorScheme.surface) > 0.35)
    val frostedBodyEnvelope: List<Color> = if (isFrostedGlass) {
        val rawBaseTint = if (resolved.paletteOverlayEnabled) {
            applyLiquidGlassOverlayTint(
                tint = opaqueSurfaceRef,
                overlayColor = resolved.paletteOverlayColor,
                overlayOpacity = resolved.paletteOverlayOpacity,
                overlayBlendMode = resolved.paletteOverlayBlendMode,
            )
        } else {
            opaqueSurfaceRef
        }
        val frostedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = rawBaseTint,
            alpha = MODAL_FROSTED_GLASS_ALPHA,
            highlight = glossHighlight,
            isLight = isLight,
            refractionStrength = MODAL_FROSTED_GLASS_REFRACTION,
            minTextContrast = textFloor,
        )
        listOf(opaqueSurfaceRef) + ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedTint,
            highlight = glossHighlight,
            isLight = isLight,
            refractionStrength = MODAL_FROSTED_GLASS_REFRACTION,
        )
    } else {
        emptyList()
    }
    val headerBackground: Color = if (
        isFrostedGlass &&
        style.headerBackground != Color.Transparent &&
        style.headerBackground.alpha < 1f
    ) {
        val anchorInk = ColorContrast.anchorInk(isLight)
        val anchorTintTarget = ColorContrast.anchorInk(!isLight)
        val headerAlpha = style.headerBackground.alpha
        val opaqueHeader = style.headerBackground.copy(alpha = 1f)
        fun isHeaderFeasible(candidate: Color): Boolean = frostedBodyEnvelope.all { bg ->
            ColorContrast.contrastRatio(anchorInk, ColorContrast.compositeOver(candidate, bg)) >= textFloor
        }
        when {
            isHeaderFeasible(style.headerBackground) -> style.headerBackground

            isHeaderFeasible(anchorTintTarget.copy(alpha = headerAlpha)) -> {
                var lo = 0f
                var hi = 1f
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    val candidate = ColorContrast.blend(opaqueHeader, anchorTintTarget, mid).copy(alpha = headerAlpha)
                    if (isHeaderFeasible(candidate)) hi = mid else lo = mid
                }
                ColorContrast.blend(opaqueHeader, anchorTintTarget, hi).copy(alpha = headerAlpha)
            }

            else -> {
                var lo = 0f
                var hi = headerAlpha
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    val candidate = opaqueHeader.copy(alpha = mid)
                    if (isHeaderFeasible(candidate)) lo = mid else hi = mid
                }
                opaqueHeader.copy(alpha = lo)
            }
        }
    } else {
        style.headerBackground
    }
    val frostedHeaderEnvelope: List<Color> = if (isFrostedGlass) {
        val composited = when {
            headerBackground == Color.Transparent -> frostedBodyEnvelope

            headerBackground.alpha < 1f -> frostedBodyEnvelope.map { bg ->
                ColorContrast.compositeOver(headerBackground, bg)
            }

            else -> listOf(headerBackground.copy(alpha = 1f))
        }
        (composited + headerBgRef.copy(alpha = 1f)).distinct()
    } else {
        emptyList()
    }

    val aquaPorcelainBodyEnvelope: List<Color> = if (isAquaPorcelain) {
        val isLightBackdrop = ColorContrast.isLightSurface(opaqueSurfaceRef)
        val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
            colorScheme = colorScheme,
            isLightBackdrop = isLightBackdrop,
            specularHighlight = resolved.specularHighlight,
        )
        ColorContrast.aquaPorcelainCompositeEnvelope(
            base = opaqueSurfaceRef,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            isLightBackdrop = isLightBackdrop,
        )
    } else {
        emptyList()
    }
    val pinstripeHeaderEnvelope: List<Color> = if (style.useMacAquaPinstripeHeader) {
        ColorContrast.macAquaPinstripeCompositeEnvelope(
            base = colorScheme.surfaceContainerHigh,
            stripeColor = colorScheme.onSurface,
        )
    } else {
        emptyList()
    }

    val contentColor = when {
        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = frostedBodyEnvelope,
            minRatio = textFloor,
        )

        isGloss -> ColorContrast.bestOnGlossedColor(
            base = baseSurfaceRef,
            highlight = glossHighlight,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )

        isAquaPorcelain -> {
            val isLightBackdrop = ColorContrast.isLightSurface(opaqueSurfaceRef)
            val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
                colorScheme = colorScheme,
                isLightBackdrop = isLightBackdrop,
                specularHighlight = resolved.specularHighlight,
            )
            ColorContrast.bestOnAquaPorcelainColor(
                base = opaqueSurfaceRef,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                isLightBackdrop = isLightBackdrop,
                minRatio = textFloor,
            )
        }

        else -> ColorContrast.bestOnColor(
            container = opaqueSurfaceRef,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )
    }
    val effectiveHeaderBgRef = if (
        pack.navChrome == NavChrome.ORBITAL_HUD &&
        !isFrostedGlass &&
        headerBackground != Color.Transparent &&
        headerBackground.alpha < 1f
    ) {
        ColorContrast.compositeOver(headerBackground, opaqueSurfaceRef)
    } else {
        headerBgRef
    }
    val headerGradientEnd = style.headerGradientEnd?.takeIf { headerBackground != Color.Transparent }
    val headerForeground = when {
        headerGradientEnd != null -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.titleColor,
            backgrounds = listOf(effectiveHeaderBgRef, headerGradientEnd).distinct(),
            minRatio = textFloor,
        )

        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = headerFg,
            backgrounds = frostedHeaderEnvelope,
            minRatio = textFloor,
        )

        style.useMacAquaPinstripeHeader -> ColorContrast.bestOnMacAquaPinstripeColor(
            base = colorScheme.surfaceContainerHigh,
            stripeColor = colorScheme.onSurface,
            preferred = headerFg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = headerFg,
            bg = effectiveHeaderBgRef,
            minRatio = textFloor,
        )
    }

    val subtitleBgRef = when {
        style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER -> opaqueSurfaceRef
        style.headerBackground != Color.Transparent -> effectiveHeaderBgRef
        else -> opaqueSurfaceRef
    }
    val subtitleColor = when {
        isFrostedGlass -> {
            val subtitleEnvelope = if (style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
                frostedBodyEnvelope
            } else {
                frostedHeaderEnvelope
            }
            ColorContrast.ensureMinContrastAgainstAll(
                fg = style.subtitleColor,
                backgrounds = subtitleEnvelope,
                minRatio = textFloor,
            )
        }

        style.useMacAquaPinstripeHeader && style.subtitlePlacement != PanelSubtitlePlacement.BELOW_HEADER ->
            ColorContrast.ensureMinContrastAgainstAll(
                fg = style.subtitleColor,
                backgrounds = pinstripeHeaderEnvelope,
                minRatio = textFloor,
            )

        isAquaPorcelain &&
            (style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER || style.headerBackground == Color.Transparent) ->
            ColorContrast.ensureMinContrastAgainstAll(
                fg = style.subtitleColor,
                backgrounds = aquaPorcelainBodyEnvelope,
                minRatio = textFloor,
            )

        headerGradientEnd != null && style.subtitlePlacement != PanelSubtitlePlacement.BELOW_HEADER ->
            ColorContrast.ensureMinContrastAgainstAll(
                fg = style.subtitleColor,
                backgrounds = listOf(effectiveHeaderBgRef, headerGradientEnd).distinct(),
                minRatio = textFloor,
            )

        else -> ColorContrast.ensureMinContrast(
            fg = style.subtitleColor,
            bg = subtitleBgRef,
            minRatio = textFloor,
        )
    }
    val headerSubtitleBgRef = when {
        headerBackground == Color.Transparent -> opaqueSurfaceRef
        headerBackground.alpha < 1f -> ColorContrast.compositeOver(headerBackground, opaqueSurfaceRef)
        else -> headerBgRef
    }
    val headerSubtitleColor = when {
        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = frostedHeaderEnvelope,
            minRatio = textFloor,
        )

        style.useMacAquaPinstripeHeader -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = pinstripeHeaderEnvelope,
            minRatio = textFloor,
        )

        isGloss && headerBackground == Color.Transparent -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = listOf(baseSurfaceRef, opaqueSurfaceRef),
            minRatio = textFloor,
        )

        isAquaPorcelain && headerBackground == Color.Transparent -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = aquaPorcelainBodyEnvelope,
            minRatio = textFloor,
        )

        headerBackground != Color.Transparent && headerBackground.alpha < 1f -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = listOf(headerSubtitleBgRef, effectiveHeaderBgRef).distinct(),
            minRatio = textFloor,
        )

        headerBackground != Color.Transparent && headerBackground != headerSubtitleBgRef -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = listOf(headerBackground, headerSubtitleBgRef),
            minRatio = textFloor,
        )

        headerGradientEnd != null -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.headerSubtitleColor,
            backgrounds = listOf(headerSubtitleBgRef, headerGradientEnd).distinct(),
            minRatio = textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = style.headerSubtitleColor,
            bg = headerSubtitleBgRef,
            minRatio = textFloor,
        )
    }

    val rawBorderColor = when {
        resolved.chromeProfile == ChromeProfile.TERMINAL_CRT ||
            pack.look.card == CardStyle.CHAMFER ||
            pack.look.card == CardStyle.CAP -> accentColor

        else -> colorScheme.outlineVariant
    }
    val borderColor = when {
        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorderColor,
            backgrounds = frostedBodyEnvelope,
            minRatio = chromeFloor,
        )

        isAquaPorcelain -> ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorderColor,
            backgrounds = aquaPorcelainBodyEnvelope,
            minRatio = chromeFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = rawBorderColor,
            bg = opaqueSurfaceRef,
            minRatio = chromeFloor,
        )
    }
    val borderWidth = when (pack.look.card) {
        CardStyle.CHAMFER -> 1.25.dp.coerceAtLeast(resolved.controlBorderWidth)

        CardStyle.BOX, CardStyle.CRT, CardStyle.FLAT, CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS,
        CardStyle.FROSTED, CardStyle.RULE, CardStyle.QUIET, CardStyle.CAP, CardStyle.TONAL,
        -> pack.borderWidth.coerceAtLeast(1.dp).coerceAtLeast(resolved.controlBorderWidth)
    }
    val border: BorderStroke? = when {
        isFrostedGlass ||
            isGloss ||
            resolved.toolPanelChrome.frameOwnsOuterBorder -> null

        pack.look.card == CardStyle.BEVEL -> resolved.panelBorder

        pack.look.card == CardStyle.TONAL -> resolved.panelBorder

        else -> resolved.borderStroke(
            color = borderColor,
            width = borderWidth,
            containerColor = opaqueSurfaceRef,
        )
    }

    val rawDragHandleColor = when {
        resolved.chromeProfile == ChromeProfile.TERMINAL_CRT ||
            pack.look.card == CardStyle.CAP ||
            pack.look.card == CardStyle.CHAMFER ||
            pack.navChrome == NavChrome.LEFT_RAIL -> accentColor

        else -> colorScheme.outline
    }
    val dragHandleColor = when {
        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = rawDragHandleColor,
            backgrounds = frostedBodyEnvelope,
            minRatio = chromeFloor,
        )

        isAquaPorcelain -> ColorContrast.ensureMinContrastAgainstAll(
            fg = rawDragHandleColor,
            backgrounds = aquaPorcelainBodyEnvelope,
            minRatio = chromeFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = rawDragHandleColor,
            bg = opaqueSurfaceRef,
            minRatio = chromeFloor,
        )
    }

    val destructiveContainer = colorScheme.error
    val destructiveContent = ColorContrast.bestOnColor(
        container = destructiveContainer,
        preferred = colorScheme.onError,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    val dismissContent = when {
        isFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.outlinedButtonContent,
            backgrounds = frostedBodyEnvelope,
            minRatio = textFloor,
        )

        isAquaPorcelain -> ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.outlinedButtonContent,
            backgrounds = aquaPorcelainBodyEnvelope,
            minRatio = textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = resolved.outlinedButtonContent,
            bg = opaqueSurfaceRef,
            minRatio = textFloor,
        )
    }
    val closeIconTint = when {
        isFrostedGlass && style.closeStyle != PanelCloseStyle.BEVELED_SQUARE -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.closeIconTint,
            backgrounds = frostedHeaderEnvelope,
            minRatio = chromeFloor,
        )

        style.useMacAquaPinstripeHeader &&
            style.closeStyle != PanelCloseStyle.BEVELED_SQUARE -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.closeIconTint,
            backgrounds = pinstripeHeaderEnvelope,
            minRatio = chromeFloor,
        )

        style.headerBackground != Color.Transparent || style.closeStyle == PanelCloseStyle.BEVELED_SQUARE ->
            style.closeIconTint

        isAquaPorcelain -> ColorContrast.ensureMinContrastAgainstAll(
            fg = style.closeIconTint,
            backgrounds = aquaPorcelainBodyEnvelope,
            minRatio = chromeFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = style.closeIconTint,
            bg = opaqueSurfaceRef,
            minRatio = chromeFloor,
        )
    }

    return ModalChromeTokens(
        panelStyle = style.copy(
            headerBackground = headerBackground,
            headerGradientEnd = headerGradientEnd,
            titleColor = headerForeground,
            subtitleColor = subtitleColor,
            headerSubtitleColor = headerSubtitleColor,
            closeIconTint = closeIconTint,
        ),
        dialogShape = style.shape,
        surfaceColor = surfaceColor,
        opaqueSurfaceRef = opaqueSurfaceRef,
        contentColor = contentColor,
        headerForeground = headerForeground,
        headerBackgroundRef = effectiveHeaderBgRef,
        subtitleColor = subtitleColor,
        subtitleBackgroundRef = subtitleBgRef,
        borderColor = borderColor,
        borderWidth = borderWidth,
        border = border,
        dragHandleColor = dragHandleColor,
        destructiveContainer = destructiveContainer,
        destructiveContent = destructiveContent,
        dismissContent = dismissContent,
    )
}
