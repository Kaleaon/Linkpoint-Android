package app.linkpoint.viewer.ui.components

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DialogFooterBackgroundRole
import app.linkpoint.viewer.theme.DialogFooterChromeTokens
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RegisterBackdropBlurOverlay
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.SyncDialogWindowDimBehind
import app.linkpoint.viewer.theme.SyncDialogWindowSystemBars
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.LocalHostImeVisible
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.LocalSoftKeyRegistry
import app.linkpoint.viewer.ui.ModalSoftKeyBar
import app.linkpoint.viewer.ui.RegisterSoftKeys
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyPriority
import app.linkpoint.viewer.ui.dispatchComposeKeyEvent
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
import app.linkpoint.viewer.ui.safeAreaChromePadding
import kotlinx.coroutines.CancellationException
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

/**
 * Lightweight audio-aware modal wrapper around [Dialog] for custom modal surfaces and
 * [ThemedToolPanel]-backed dialogs that preserve their own layout geometry, insets, and
 * [DialogProperties].
 *
 * Emits [UiInteractionSound.DRAWER_OPEN] once on initial entry (surviving configuration changes
 * via `rememberSaveable`) and [UiInteractionSound.DRAWER_CLOSE] once on user-initiated dismissal
 * (scrim tap, Back press, or invoking the `dismiss` lambda passed to [content]). Programmatic
 * removal from composition does not emit a close cue.
 *
 * By default ([hingeSafe] = `true`), wraps [content] in [HingeSafeModalFrame] so direct callers
 * avoid foldable hinges in `BOOK` and `TABLETOP` postures while preserving `FLAT` layout geometry.
 * Callers that manage their own [HingeSafeModalFrame] (such as [ThemedBottomSheet]) should pass
 * `hingeSafe = false` to avoid nested frames.
 */
@Composable
fun ThemedModalDialog(
    onDismissRequest: () -> Unit,
    paneTitle: String,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    hingeSafe: Boolean = true,
    paneContentAlignment: Alignment = Alignment.Center,
    paneTestTag: String? = null,
    dimBehind: Boolean = true,
    softKeyLeft: SoftKeyAction? = null,
    softKeyCenter: SoftKeyAction? = null,
    softKeyRight: SoftKeyAction? = null,
    registerSoftKeys: Boolean = true,
    showSoftKeyBar: Boolean = true,
    applySafeAreaInsets: Boolean = false,
    applyImePadding: Boolean = false,
    content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentDismissOnBackPress by rememberUpdatedState(properties.dismissOnBackPress)
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismiss: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val defaultDialogCloseLabel = viewerStringResource("shell_soft_key_close", "Close")
    val resolvedSoftKeyRight = softKeyRight ?: if (canDismiss) {
        SoftKeyAction(
            label = defaultDialogCloseLabel,
            sound = null,
            allowDuringTextInput = true,
            onInvoke = handleDismiss,
        )
    } else {
        null
    }

    val hostImeVisible = rememberEffectiveImeVisible()
    if (dimBehind) {
        RegisterBackdropBlurOverlay()
    }
    // ui-audio-primitive: ThemedDialog wraps Compose Dialog with dialog open/close audio
    Dialog(
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismiss()
            }
        },
        properties = properties,
    ) {
        if (registerSoftKeys) {
            RegisterSoftKeys(
                left = softKeyLeft,
                center = softKeyCenter,
                right = resolvedSoftKeyRight,
                priority = SoftKeyPriority.MODAL,
            )
        }
        SyncDialogWindowSystemBars()
        SyncDialogWindowDimBehind(dimBehind = dimBehind)
        CompositionLocalProvider(
            LocalDpadCaptureCoordinator provides dpadCaptureCoordinator,
            LocalHostImeVisible provides hostImeVisible,
            LocalInsideModalWindow provides true,
            LocalEmbeddedInPanelSpine provides false,
            LocalPanelSpineHeaderHeightReporter provides null,
        ) {
            ProvideModalTransitionAudioScope(transitionAudio) {
                val dialogView = LocalView.current
                val imeVisible = rememberEffectiveImeVisible()
                val renderSoftKeyBar = showSoftKeyBar &&
                    LocalKeypadMode.current.isKeypadActive &&
                    !imeVisible
                // ui-audio-primitive: modal dialog primitive dispatches transition close audio via handleDismiss
                val keyDispatchModifier = Modifier.onPreviewKeyEvent { keyEvent ->
                    if (
                        softKeyRegistry?.dispatchComposeKeyEvent(
                            keyEvent,
                            focusedView = dialogView,
                            isImeVisible = imeVisible,
                        ) == true
                    ) {
                        true
                    } else if (
                        isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
                        dpadCaptureCoordinator.tryExitActiveCapture()
                    ) {
                        true
                    } else if (
                        shouldRouteOverlayEscapeToDismissHandler(
                            keyEvent.key,
                            keyEvent.type,
                            currentDismissOnBackPress,
                            currentCanDismiss,
                        ) || (
                            keyEvent.key == Key.Back &&
                                keyEvent.type == KeyEventType.KeyDown &&
                                (currentDismissOnBackPress || !currentCanDismiss)
                            )
                    ) {
                        handleDismiss()
                        true
                    } else {
                        false
                    }
                }
                val rootModifier = if (paneTitle.isNotBlank()) {
                    Modifier
                        .accessibleOverlayPane(paneTitle)
                        .then(keyDispatchModifier)
                } else {
                    keyDispatchModifier
                }
                val safeAreaModifier = when {
                    !applySafeAreaInsets -> Modifier

                    renderSoftKeyBar -> Modifier.safeAreaChromePadding(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    )

                    else -> Modifier.safeAreaChromePadding()
                }
                val insetModifier = safeAreaModifier.then(
                    if (applyImePadding) Modifier.imePadding() else Modifier,
                )
                if (hingeSafe) {
                    HingeSafeModalFrame(
                        modifier = rootModifier,
                        paneContentAlignment = paneContentAlignment,
                        fillWindowWhenUnconstrained = false,
                        onScrimClick = if (properties.dismissOnClickOutside) {
                            {
                                if (currentCanDismiss || currentOnDismissBlocked != null) {
                                    handleDismiss()
                                }
                            }
                        } else {
                            null
                        },
                        paneTestTag = paneTestTag,
                    ) { safePane ->
                        // Keep a single stable Column -> Box tree inside HingeSafeModalFrame so
                        // toggling ModalSoftKeyBar visibility on IME open/close never detaches
                        // FocusTargetNode or TextInputSession while bounding ModalSoftKeyBar to
                        // the hinge-safe modal pane.
                        Column(
                            modifier = if (safePane.isConstrained) Modifier.fillMaxSize() else Modifier,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = safePane.isConstrained)
                                    .then(if (safePane.isConstrained) Modifier.fillMaxWidth() else Modifier),
                                contentAlignment = if (safePane.isConstrained) {
                                    paneContentAlignment
                                } else {
                                    Alignment.TopStart
                                },
                            ) {
                                Box(
                                    modifier = insetModifier.then(
                                        if (safePane.isConstrained && properties.dismissOnClickOutside) {
                                            Modifier.pointerInput(Unit) {
                                                // ui-audio-quiet: consumes interior dialog taps so backdrop scrim does not dismiss
                                                detectTapGestures {}
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                                ) {
                                    content(handleDismiss)
                                }
                            }
                            if (renderSoftKeyBar) {
                                ModalSoftKeyBar(
                                    applySystemBarPadding = !properties.decorFitsSystemWindows,
                                    clampToBookLeadingPane = false,
                                )
                            }
                        }
                    }
                } else {
                    // Keep a single stable Column -> Box tree around dialog content so toggling
                    // ModalSoftKeyBar visibility on IME open/close never detaches FocusTargetNode
                    // or TextInputSession.
                    Column(modifier = rootModifier) {
                        Box(modifier = Modifier.weight(1f, fill = false)) {
                            if (applySafeAreaInsets || applyImePadding) {
                                Box(modifier = insetModifier) {
                                    content(handleDismiss)
                                }
                            } else {
                                content(handleDismiss)
                            }
                        }
                        if (renderSoftKeyBar) {
                            ModalSoftKeyBar(
                                applySystemBarPadding = !properties.decorFitsSystemWindows,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Semantic modal dialog archetype controlling responsive width breakpoints and reading-measure
 * opt-out for [ThemedDialog].
 */
enum class AdaptiveDialogArchetype {
    /** Standard confirmation, form, or short-content modal (`460.dp`, honors reading measure). */
    STANDARD,

    /**
     * Wide creative studio or multi-step wizard modal (`460.dp` on phones `< 600.dp` or compact
     * height `< 480.dp`, `720.dp` on `600..1023.dp`, `860.dp` on `>= 1024.dp`, opting out of
     * editorial reading measure).
     */
    CREATIVE_STUDIO,
}

/** Resolved sizing specification for [ThemedDialog]. */
@Immutable
data class AdaptiveDialogSpec(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val applyReadingMeasure: Boolean,
    val twoColumn: Boolean = false,
)

val ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP: Dp = DEFAULT_DIALOG_MAX_WIDTH
val ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP: Dp = 680.dp
val ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP: Dp = 720.dp
val ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP: Dp = 860.dp

/** Current [AdaptiveDialogSpec] exposed to [ThemedDialog] content. */
val LocalAdaptiveDialogSpec = compositionLocalOf {
    AdaptiveDialogSpec(
        maxWidth = ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP,
        maxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
        applyReadingMeasure = true,
        twoColumn = false,
    )
}

/**
 * Pure, JVM-testable breakpoint resolver mapping [windowWidthDp], [archetype], [windowHeightDp],
 * and optional foldable [safePaneWidthDp] to an [AdaptiveDialogSpec].
 *
 * Compact-height viewports (`< 480.dp`) and phone widths (`< 600.dp`) keep the narrow `460.dp`
 * width ceiling and `twoColumn = false`. When [safePaneWidthDp] is specified (separating foldable
 * posture), [maxWidth] is clamped to [safePaneWidthDp] and [twoColumn] is clamped to `false` when
 * `safePaneWidthDp < ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP`.
 */
fun resolveAdaptiveDialogSpec(
    windowWidthDp: Dp,
    archetype: AdaptiveDialogArchetype,
    windowHeightDp: Dp = COMPACT_HEIGHT_MIN_DP.dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
): AdaptiveDialogSpec {
    val baseSpec = when (archetype) {
        AdaptiveDialogArchetype.STANDARD -> AdaptiveDialogSpec(
            maxWidth = ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP,
            maxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
            applyReadingMeasure = true,
            twoColumn = false,
        )

        AdaptiveDialogArchetype.CREATIVE_STUDIO -> {
            val isCompactHeight = windowHeightDp < COMPACT_HEIGHT_MIN_DP.dp
            val isTabletOrWider = windowWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
            val width = when {
                isCompactHeight -> ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP
                !isTabletOrWider -> ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP
                windowWidthDp < ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP
                else -> ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP
            }
            AdaptiveDialogSpec(
                maxWidth = width,
                maxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
                applyReadingMeasure = false,
                twoColumn = !isCompactHeight && isTabletOrWider,
            )
        }
    }
    if (safePaneWidthDp == Dp.Unspecified || safePaneWidthDp <= 0.dp) {
        return baseSpec
    }
    val clampedTwoColumn = baseSpec.twoColumn && safePaneWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
    return baseSpec.copy(
        maxWidth = baseSpec.maxWidth.coerceAtMost(safePaneWidthDp),
        twoColumn = clampedTwoColumn,
    )
}

/**
 * Pure, JVM-testable resolver computing the base maximum width for [ThemedDialog] after applying
 * the archetype default or explicit [applyReadingMeasure] override against [lookMeasure].
 *
 * When [applyReadingMeasure] is `null`, falls back to [AdaptiveDialogSpec.applyReadingMeasure]
 * (`true` for [AdaptiveDialogArchetype.STANDARD], `false` for
 * [AdaptiveDialogArchetype.CREATIVE_STUDIO]) regardless of whether an explicit [maxWidth] exceeds
 * [DEFAULT_DIALOG_MAX_WIDTH]. Callers requiring wider non-reading layouts under editorial layout
 * packs (such as Press `520.dp`) opt out explicitly via `applyReadingMeasure = false` or
 * [AdaptiveDialogArchetype.CREATIVE_STUDIO].
 */
fun resolveThemedDialogBaseMaxWidth(
    adaptiveDialogSpec: AdaptiveDialogSpec,
    maxWidth: Dp? = null,
    applyReadingMeasure: Boolean? = null,
    lookMeasure: Dp? = null,
): Dp {
    val effectiveMaxWidth = maxWidth ?: adaptiveDialogSpec.maxWidth
    val effectiveApplyReadingMeasure = applyReadingMeasure ?: adaptiveDialogSpec.applyReadingMeasure
    return if (effectiveMaxWidth != Dp.Unspecified) {
        if (effectiveApplyReadingMeasure && lookMeasure != null && lookMeasure != Dp.Unspecified && lookMeasure > 0.dp) {
            lookMeasure.coerceAtMost(effectiveMaxWidth)
        } else {
            effectiveMaxWidth
        }
    } else {
        Dp.Unspecified
    }
}

/**
 * Pure, JVM-testable resolver computing the effective maximum width for [ThemedDialog].
 *
 * Computes `availableWidthDp * widthFraction` (using [safePaneWidthDp] when constrained on a
 * separating foldable or [windowWidthDp] otherwise) and caps it at [dialogMaxWidth] when
 * specified. Applying `Modifier.widthIn(max = resolvedMaxWidth).fillMaxWidth()` preserves the
 * `widthFraction` margin on phones and narrow panes while letting tablets use the full
 * [dialogMaxWidth] budget without an extra fractional reduction.
 */
fun resolveThemedDialogMaxWidth(
    windowWidthDp: Dp,
    dialogMaxWidth: Dp,
    widthFraction: Float = 0.92f,
    safePaneWidthDp: Dp = Dp.Unspecified,
): Dp {
    val availableWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        safePaneWidthDp
    } else {
        windowWidthDp
    }
    val clampedFraction = widthFraction.coerceIn(0f, 1f)
    val fractionalWidth = if (availableWidthDp != Dp.Unspecified && availableWidthDp > 0.dp) {
        availableWidthDp * clampedFraction
    } else {
        Dp.Unspecified
    }
    return when {
        fractionalWidth == Dp.Unspecified -> dialogMaxWidth
        dialogMaxWidth == Dp.Unspecified -> fractionalWidth
        else -> fractionalWidth.coerceAtMost(dialogMaxWidth)
    }
}

/**
 * Pure, JVM-testable resolver computing the effective maximum height for [ThemedDialog].
 *
 * Computes `availableHeightDp * heightFraction` (using [safePaneHeightDp] when constrained on a
 * separating foldable or [windowHeightDp] otherwise) and caps it at [dialogMaxHeight] when
 * specified. Applying `Modifier.heightIn(max = resolvedMaxHeight)` preserves vertical scrim
 * margin on landscape tablets, split-screen windows, and foldable panes while letting tall
 * viewports use the full [dialogMaxHeight] budget.
 */
fun resolveThemedDialogMaxHeight(
    windowHeightDp: Dp,
    dialogMaxHeight: Dp,
    heightFraction: Float = 0.85f,
    safePaneHeightDp: Dp = Dp.Unspecified,
): Dp {
    val availableHeightDp = if (safePaneHeightDp != Dp.Unspecified && safePaneHeightDp > 0.dp) {
        safePaneHeightDp
    } else {
        windowHeightDp
    }
    val clampedFraction = heightFraction.coerceIn(0f, 1f)
    val fractionalHeight = if (availableHeightDp != Dp.Unspecified && availableHeightDp > 0.dp) {
        availableHeightDp * clampedFraction
    } else {
        Dp.Unspecified
    }
    return when {
        fractionalHeight == Dp.Unspecified -> dialogMaxHeight
        dialogMaxHeight == Dp.Unspecified -> fractionalHeight
        else -> fractionalHeight.coerceAtMost(dialogMaxHeight)
    }
}

private fun resolveThemedDialogViewportBounds(
    adaptiveDialogSpec: AdaptiveDialogSpec,
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    maxWidth: Dp?,
    maxHeight: Dp?,
    widthFraction: Float,
    heightFraction: Float,
    applyReadingMeasure: Boolean?,
    lookMeasure: Dp?,
    safePane: HingeSafeModalPaneMetrics,
): Pair<Dp, Dp> {
    val effectiveMaxHeight = maxHeight ?: adaptiveDialogSpec.maxHeight
    val baseMaxWidth = resolveThemedDialogBaseMaxWidth(
        adaptiveDialogSpec = adaptiveDialogSpec,
        maxWidth = maxWidth,
        applyReadingMeasure = applyReadingMeasure,
        lookMeasure = lookMeasure,
    )
    val dialogMaxWidth = if (safePane.isConstrained && safePane.paneWidthDp > 0.dp) {
        if (baseMaxWidth != Dp.Unspecified) {
            baseMaxWidth.coerceAtMost(safePane.paneWidthDp)
        } else {
            safePane.paneWidthDp
        }
    } else {
        baseMaxWidth
    }
    val dialogMaxHeight = if (safePane.isConstrained && safePane.paneHeightDp > 0.dp) {
        if (effectiveMaxHeight != Dp.Unspecified) {
            effectiveMaxHeight.coerceAtMost(safePane.paneHeightDp)
        } else {
            safePane.paneHeightDp
        }
    } else {
        effectiveMaxHeight
    }
    val resolvedMaxWidth = resolveThemedDialogMaxWidth(
        windowWidthDp = windowWidthDp,
        dialogMaxWidth = dialogMaxWidth,
        widthFraction = widthFraction,
        safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
    )
    val resolvedMaxHeight = resolveThemedDialogMaxHeight(
        windowHeightDp = windowHeightDp,
        dialogMaxHeight = dialogMaxHeight,
        heightFraction = heightFraction,
        safePaneHeightDp = if (safePane.isConstrained) safePane.paneHeightDp else Dp.Unspecified,
    )
    return resolvedMaxWidth to resolvedMaxHeight
}

/**
 * Shared layout-pack-native modal dialog replacing raw Material 3 `AlertDialog` across Linkpoint.
 *
 * Applies [LocalLinkpointLook] and [panelChromeStyle] (shape, contrast-verified border, pack
 * decorators such as LCARS elbow spines, Win95/Winamp 3D bevels, Pip-Boy corner brackets, and
 * Liquid Glass frosted surfaces with palette overlay tints), activates gated API 31+ `RenderEffect`
 * backdrop blur on underlying 2D Compose container layers when `SurfaceTreatment.FROSTED`,
 * `LocalGlassEffectsEnabled`, and `UiEffectsPolicy` permit (falling back cleanly to procedural
 * frosted fills on API < 31, constrained hardware, or active power/thermal throttling without
 * touching `WorldSurfaceView`), sets TalkBack `paneTitle` and `heading()` semantics, preserves
 * `imePadding()`, and guarantees >= 48dp minimum touch targets on close and footer controls.
 */
@Composable
fun ThemedDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    showCloseButton: Boolean = true,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    enableReaderTypographyToggle: Boolean = false,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    equalWidthButtons: Boolean = false,
    archetype: AdaptiveDialogArchetype = AdaptiveDialogArchetype.STANDARD,
    maxWidth: Dp? = null,
    maxHeight: Dp? = null,
    widthFraction: Float = 0.92f,
    heightFraction: Float = 0.85f,
    applyReadingMeasure: Boolean? = null,
    bodyHorizontalPadding: Dp = Dp.Unspecified,
    fillMaxHeight: Boolean = false,
    paneTitleText: String = title,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    topAccentBarHeight: Dp? = null,
    topAccentBarTestTag: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    softKeyLeft: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyCenter: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyRight: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    confirmButton: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val resolvedCloseCd = closeContentDescription ?: viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title)
    val inheritedLargeType = LocalLargeTypeEnabled.current
    var readerLargeText by rememberSaveable(enableReaderTypographyToggle) {
        mutableStateOf(inheritedLargeType)
    }
    val effectiveHeaderActions: (@Composable () -> Unit)? = if (enableReaderTypographyToggle) {
        {
            ReaderTypographyToggle(
                largeText = readerLargeText,
                onToggle = { readerLargeText = it },
            )
            headerActions?.invoke()
        }
    } else {
        headerActions
    }
    ThemedDialog(
        onDismissRequest = onDismissRequest,
        headerContent = { style, focusRequester, handleDismiss ->
            PanelChromeHeader(
                title = title,
                style = style,
                accentColor = accentColor,
                titleModifier = Modifier.linkpointFocusableHeader(focusRequester),
                hasFocusableHeaderPadding = true,
                subtitle = subtitle,
                onClose = if (showCloseButton) handleDismiss else null,
                closeTestTag = closeTestTag,
                closeContentDescription = resolvedCloseCd,
                closeEnabled = canDismiss || onDismissBlocked != null,
                playCloseSound = !playTransitionSound,
                showDividerAndBelowSubtitle = true,
                headerActions = effectiveHeaderActions,
                topStripHeightOverride = topAccentBarHeight,
                topStripTestTag = topAccentBarTestTag,
                leadingHeaderContent = leadingHeaderContent,
            )
        },
        modifier = modifier,
        accentColor = accentColor,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        compactMinBodyHeight = compactMinBodyHeight,
        compactBodyHeaderReserve = compactBodyHeaderReserve,
        equalWidthButtons = equalWidthButtons,
        archetype = archetype,
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        widthFraction = widthFraction,
        heightFraction = heightFraction,
        applyReadingMeasure = applyReadingMeasure,
        bodyHorizontalPadding = bodyHorizontalPadding,
        fillMaxHeight = fillMaxHeight,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        onDismissBlocked = onDismissBlocked,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        softKeyLeft = softKeyLeft,
        softKeyCenter = softKeyCenter,
        softKeyRight = softKeyRight,
        dismissButton = dismissButton,
        confirmButton = confirmButton,
        content = {
            ReaderTypographyScopedBody(
                enabled = enableReaderTypographyToggle,
                largeText = readerLargeText,
            ) {
                content()
            }
        },
    )
}

/**
 * Shared internal modal shell backing both [ThemedDialog] and [ThemedAlertDialog].
 * Applies layout-pack chrome (`modalChromeTokens`, `themedChromeSurfaceDecoration`,
 * `PanelSpineContainer`), focus lifecycle (`NonModalPanelFocusEffect`), TalkBack pane semantics
 * (`accessibleOverlayPane`), Escape key handling (`shouldDismissOverlayOnKeyEvent`),
 * `safeAreaChromePadding()`, `imePadding()`, optional vertical body scrolling, wrapping footer
 * actions, and single-emission transition audio cues.
 */
@Composable
fun ThemedDialog(
    onDismissRequest: () -> Unit,
    headerContent: @Composable (
        style: PanelChromeStyle,
        headerFocusRequester: FocusRequester,
        handleDismiss: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    shape: Shape? = null,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    tonalElevation: Dp = Dp.Unspecified,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    equalWidthButtons: Boolean = false,
    archetype: AdaptiveDialogArchetype = AdaptiveDialogArchetype.STANDARD,
    maxWidth: Dp? = null,
    maxHeight: Dp? = null,
    widthFraction: Float = 0.92f,
    heightFraction: Float = 0.85f,
    applyReadingMeasure: Boolean? = null,
    bodyHorizontalPadding: Dp = Dp.Unspecified,
    fillMaxHeight: Boolean = false,
    paneTitleText: String = "",
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    canDismiss: Boolean = true,
    onDismissBlocked: (() -> Unit)? = null,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
    softKeyLeft: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyCenter: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    softKeyRight: app.linkpoint.viewer.ui.SoftKeyAction? = null,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    confirmButton: (@Composable RowScope.() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { containerSize.width.toDp() }
    val windowHeightDp = with(density) { containerSize.height.toDp() }
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentOnDismissBlocked by rememberUpdatedState(onDismissBlocked)
    val currentDismissOnBackPress by rememberUpdatedState(properties.dismissOnBackPress)
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
    )
    val handleDismiss: () -> Unit = {
        if (currentCanDismiss) {
            transitionAudio.emitCloseOnce()
            currentOnDismiss()
        } else {
            currentOnDismissBlocked?.invoke()
        }
    }
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val style = tokens.panelStyle
    val resolvedShape = shape ?: tokens.dialogShape
    val resolvedSurfaceColor = if (containerColor != Color.Unspecified) containerColor else tokens.surfaceColor
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else tokens.contentColor
    val softKeyRegistry = app.linkpoint.viewer.ui.LocalSoftKeyRegistry.current
    val defaultDialogCloseLabel = viewerStringResource("shell_soft_key_close", "Close")
    val resolvedSoftKeyRight = softKeyRight ?: if (canDismiss) {
        app.linkpoint.viewer.ui.SoftKeyAction(
            label = defaultDialogCloseLabel,
            sound = null,
            allowDuringTextInput = true,
            onInvoke = handleDismiss,
        )
    } else {
        null
    }

    val hostImeVisible = rememberEffectiveImeVisible()
    RegisterBackdropBlurOverlay()
    // ui-audio-primitive: ThemedAlertDialog wraps Compose Dialog with dialog open/close audio
    Dialog(
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismiss()
            }
        },
        properties = properties,
    ) {
        app.linkpoint.viewer.ui.RegisterSoftKeys(
            left = softKeyLeft,
            center = softKeyCenter,
            right = resolvedSoftKeyRight,
            priority = SoftKeyPriority.MODAL,
        )
        SyncDialogWindowSystemBars()
        CompositionLocalProvider(
            LocalDpadCaptureCoordinator provides dpadCaptureCoordinator,
            LocalHostImeVisible provides hostImeVisible,
            LocalInsideModalWindow provides true,
            LocalEmbeddedInPanelSpine provides false,
            LocalPanelSpineHeaderHeightReporter provides null,
            LocalFrostedBackdropHost provides false,
            LocalAeroGlossHost provides false,
        ) {
            ProvideModalTransitionAudioScope(transitionAudio) {
                var panelHasFocus by remember { mutableStateOf(false) }
                NonModalPanelFocusEffect(
                    panelFocusRequester = headerFocusRequester,
                    restoreFocusRequester = restoreFocusRequester,
                    focusKey = focusKey,
                    panelHasFocus = { panelHasFocus },
                )
                HingeSafeModalFrame(
                    paneContentAlignment = Alignment.Center,
                    fillWindowWhenUnconstrained = false,
                    onScrimClick = if (properties.dismissOnClickOutside) {
                        {
                            if (currentCanDismiss || currentOnDismissBlocked != null) {
                                handleDismiss()
                            }
                        }
                    } else {
                        null
                    },
                    paneTestTag = "hinge_safe_dialog_pane",
                ) { safePane ->
                    val adaptiveDialogSpec = resolveAdaptiveDialogSpec(
                        windowWidthDp = windowWidthDp,
                        archetype = archetype,
                        windowHeightDp = windowHeightDp,
                        safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
                    )
                    // Clamp both width and height against the active viewport or foldable safe pane
                    // so tall modals preserve scrim margin unless fillMaxHeight = true.
                    val (resolvedMaxWidth, resolvedMaxHeight) = resolveThemedDialogViewportBounds(
                        adaptiveDialogSpec = adaptiveDialogSpec,
                        windowWidthDp = windowWidthDp,
                        windowHeightDp = windowHeightDp,
                        maxWidth = maxWidth,
                        maxHeight = maxHeight,
                        widthFraction = widthFraction,
                        heightFraction = heightFraction,
                        applyReadingMeasure = applyReadingMeasure,
                        lookMeasure = resolvedLook.measure,
                        safePane = safePane,
                    )
                    val dialogPad = pack.spacingUnit.coerceIn(12.dp, 20.dp)
                    val dialogView = LocalView.current
                    val imeVisible = rememberEffectiveImeVisible()
                    val baseModifier = modifier
                        .onFocusChanged { panelHasFocus = it.hasFocus }
                        .safeAreaChromePadding()
                        .then(if (resolvedMaxWidth != Dp.Unspecified) Modifier.widthIn(max = resolvedMaxWidth) else Modifier)
                        .fillMaxWidth()
                        .then(
                            when {
                                fillMaxHeight -> Modifier.fillMaxHeight()
                                resolvedMaxHeight != Dp.Unspecified -> Modifier.heightIn(max = resolvedMaxHeight)
                                else -> Modifier
                            },
                        )
                        .imePadding()
                        .then(
                            if (safePane.isConstrained) {
                                Modifier.pointerInput(Unit) {
                                    // ui-audio-quiet: consumes interior alert dialog taps so backdrop scrim does not dismiss
                                    detectTapGestures {}
                                }
                            } else {
                                Modifier
                            },
                        )
                        .accessibleOverlayPane(paneTitleText)
                        // ui-audio-primitive: alert dialog primitive dispatches transition close audio via handleDismiss
                        .onPreviewKeyEvent { keyEvent ->
                            if (
                                softKeyRegistry?.dispatchComposeKeyEvent(
                                    keyEvent,
                                    focusedView = dialogView,
                                    isImeVisible = imeVisible,
                                ) == true
                            ) {
                                true
                            } else if (
                                isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
                                dpadCaptureCoordinator.tryExitActiveCapture()
                            ) {
                                true
                            } else if (
                                shouldRouteOverlayEscapeToDismissHandler(
                                    keyEvent.key,
                                    keyEvent.type,
                                    currentDismissOnBackPress,
                                    currentCanDismiss,
                                ) || (
                                    keyEvent.key == Key.Back &&
                                        keyEvent.type == KeyEventType.KeyDown &&
                                        (currentDismissOnBackPress || !currentCanDismiss)
                                    )
                            ) {
                                handleDismiss()
                                true
                            } else {
                                false
                            }
                        }

                    val frameContainerColor = if (containerColor != Color.Unspecified && containerColor.alpha >= 1f) {
                        containerColor
                    } else {
                        tokens.opaqueSurfaceRef
                    }
                    val decorationKind = resolveChromeSurfaceDecorationKind(
                        pack = pack,
                        hasContainerColorOverride = resolvedSurfaceColor != Color.Transparent,
                        glassEnabled = glassEnabled,
                        highContrast = resolvedLook.highContrast,
                        inFrostedHost = false,
                    )
                    val elevation = chromeElevationFor(
                        shadowPolicy = style.shadowPolicy,
                        elevatedShadow = 12.dp,
                        bevelShadow = 3.dp,
                        isTransparentSurface = resolvedSurfaceColor == Color.Transparent,
                        flatOverlayChrome = style.flatOverlayChrome,
                        suppressTonalElevation = style.suppressTonalElevation,
                    )
                    val porcelainOwnsFill = decorationKind == ChromeSurfaceDecorationKind.AQUA_PORCELAIN &&
                        resolvedSurfaceColor != Color.Transparent
                    val decoratedModifier = baseModifier
                        .then(
                            if (porcelainOwnsFill && elevation.shadow > 0.dp) {
                                Modifier.shadow(elevation = elevation.shadow, shape = resolvedShape, clip = false)
                            } else {
                                Modifier
                            },
                        )
                        .rememberThemedChromeSurfaceDecoration(
                            pack = pack,
                            accentColor = accentColor,
                            colorScheme = cs,
                            glassAlpha = 0.88f,
                            containerColorOverride = resolvedSurfaceColor.takeIf { it != Color.Transparent },
                            drawRim = tokens.border == null,
                            glassEnabled = glassEnabled,
                            topSurfaceColor = style.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent },
                            frameContainerColor = frameContainerColor,
                            frameSurfaceBackground = frameContainerColor,
                            paintPorcelainBaseFill = porcelainOwnsFill,
                            allowFrostedBackdropInHost = true,
                        )

                    val dialogColumn: @Composable (Modifier) -> Unit = { colModifier ->
                        val hasFooter = dismissButton != null || confirmButton != null
                        val parentHeaderHeightReporter = LocalPanelSpineHeaderHeightReporter.current
                        var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
                        var childReportedHeaderHeightPx by remember { mutableStateOf<Int?>(null) }
                        var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
                        val bodyScrollState = rememberScrollState()
                        val childHeaderHeightReporter: ((Int) -> Unit)? = remember(parentHeaderHeightReporter) {
                            parentHeaderHeightReporter?.let { parentReporter ->
                                { heightPx ->
                                    if (heightPx > 0) {
                                        childReportedHeaderHeightPx = heightPx
                                        parentReporter(heightPx)
                                    } else {
                                        childReportedHeaderHeightPx = null
                                        parentReporter(measuredHeaderHeightPx)
                                    }
                                }
                            }
                        }
                        SideEffect {
                            parentHeaderHeightReporter?.invoke(childReportedHeaderHeightPx ?: measuredHeaderHeightPx)
                        }
                        val dialogTopStripBorderInset = ((tokens.border?.width ?: 0.dp) - style.outerPadding).coerceAtLeast(0.dp)
                        val dialogTopStripSurfaceBg = resolvedSurfaceColor.takeIf { it.alpha > 0f } ?: frameContainerColor
                        val measuredHeaderSlot: @Composable () -> Unit = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { size ->
                                        measuredHeaderHeightPx = size.height
                                        if (childReportedHeaderHeightPx == null) {
                                            parentHeaderHeightReporter?.invoke(size.height)
                                        }
                                    },
                            ) {
                                CompositionLocalProvider(
                                    LocalPanelSpineHeaderHeightReporter provides childHeaderHeightReporter,
                                    LocalChromeTopStripHostMetrics provides ChromeTopStripHostMetrics(
                                        outerBorderThickness = dialogTopStripBorderInset,
                                        surfaceBackground = dialogTopStripSurfaceBg,
                                    ),
                                ) {
                                    headerContent(style, headerFocusRequester, handleDismiss)
                                }
                            }
                        }
                        val measuredFooterSlot: (@Composable () -> Unit)? = if (hasFooter) {
                            {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { measuredFooterHeightPx = it.height },
                                ) {
                                    val footerChrome = resolveThemedDialogFooterChrome(
                                        tokens = resolvedLook.dialogFooterChrome,
                                        colorScheme = cs,
                                        chromeProfile = resolvedLook.chromeProfile,
                                    )
                                    if (footerChrome.showDivider) {
                                        when (resolvedLook.dialogFooterChrome.dividerKind) {
                                            DialogFooterDividerKind.EDITORIAL -> {
                                                val footerRule = resolveThemedDividerStyle(
                                                    look = resolvedLook,
                                                    style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                                                    surfaceColor = tokens.opaqueSurfaceRef,
                                                    highContrast = resolvedLook.highContrast,
                                                )
                                                ThemedHorizontalDivider(
                                                    modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                                                    thickness = footerRule.thickness,
                                                    color = footerRule.color,
                                                    style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                                                    surfaceColor = tokens.opaqueSurfaceRef,
                                                )
                                            }

                                            DialogFooterDividerKind.ART_DECO_RULE -> {
                                                ArtDecoRuleHeaderDivider(
                                                    modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                                                    metallic = lp.metallic,
                                                    fallbackAccent = accentColor,
                                                    showSteppedTicks = true,
                                                    surfaceBackground = tokens.opaqueSurfaceRef,
                                                )
                                            }

                                            DialogFooterDividerKind.CYBERPUNK_RULE -> {
                                                CyberpunkTelemetryHeaderRule(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(4.dp)
                                                        .then(footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier),
                                                    accentColor = accentColor,
                                                    surfaceBackground = tokens.opaqueSurfaceRef,
                                                )
                                            }

                                            DialogFooterDividerKind.STARGATE_RULE -> {
                                                StargateTacticalFooterRule(
                                                    modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                                                    accentColor = accentColor,
                                                    surfaceBackground = tokens.opaqueSurfaceRef,
                                                    highContrast = resolvedLook.highContrast,
                                                )
                                            }

                                            else -> {
                                                val footerRule = resolveThemedDividerStyle(
                                                    look = resolvedLook,
                                                    style = ThemedDividerStyle.SINGLE,
                                                    surfaceColor = tokens.opaqueSurfaceRef,
                                                    highContrast = resolvedLook.highContrast,
                                                )
                                                ThemedHorizontalDivider(
                                                    modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                                                    thickness = footerRule.thickness,
                                                    color = footerRule.color,
                                                )
                                            }
                                        }
                                    }
                                    val footerSpacing = if (equalWidthButtons) 10.dp else 8.dp
                                    ThemedFlowActionRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
                                            .then(
                                                if (footerChrome.backgroundColor != Color.Transparent) {
                                                    Modifier.background(footerChrome.backgroundColor)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(
                                                PaddingValues(
                                                    start = dialogPad + footerChrome.horizontalInsetOffset,
                                                    end = dialogPad + footerChrome.horizontalInsetOffset,
                                                    top = (dialogPad * 0.5f).coerceAtLeast(LocalLinkpointDensity.current.compactSpacing),
                                                    bottom = dialogPad,
                                                ),
                                            ),
                                        horizontalSpacing = footerSpacing,
                                        verticalSpacing = 8.dp,
                                        horizontalArrangement = Arrangement.spacedBy(footerSpacing, Alignment.End),
                                    ) {
                                        dismissButton?.invoke(this)
                                        confirmButton?.invoke(this)
                                    }
                                }
                            }
                        } else {
                            null
                        }
                        val bodySlot: @Composable ColumnScope.(Boolean, Boolean) -> Unit = { enableBodyScroll, applyWeight ->
                            if (content != null) {
                                val resolvedBodyHorizontalPad = if (bodyHorizontalPadding != Dp.Unspecified) {
                                    bodyHorizontalPadding
                                } else {
                                    dialogPad
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (applyWeight) Modifier.weight(1f, fill = fillMaxHeight) else Modifier)
                                        .then(if (enableBodyScroll) Modifier.verticalScroll(bodyScrollState) else Modifier)
                                        .padding(
                                            horizontal = resolvedBodyHorizontalPad,
                                            vertical = if (pack.look.head == HeadStyle.SWEEP) {
                                                resolvedLook.lcars.dialogSweepBodyVerticalPadding
                                            } else {
                                                dialogPad
                                            },
                                        ),
                                    verticalArrangement = Arrangement.spacedBy(style.bodySpacing),
                                ) {
                                    CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                                        content()
                                    }
                                }
                            }
                        }
                        Column(
                            modifier = colModifier.then(
                                if (style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
                            ),
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = fillMaxHeight),
                            ) {
                                val baseMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                                    compactMinBodyHeight = compactMinBodyHeight,
                                    compactBodyHeaderReserve = compactBodyHeaderReserve,
                                )
                                val effectiveMinBodyHeight = if (scrollableBody) {
                                    baseMinBodyHeight
                                } else {
                                    baseMinBodyHeight * currentEffectiveFontScale().coerceAtLeast(1f)
                                }
                                val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
                                val effectiveFooterHeightPx = if (hasFooter) measuredFooterHeightPx else 0
                                val hasBoundedHeight = constraints.hasBoundedHeight
                                val rawShouldUnpinChrome = compactHeightScrollAdaptive &&
                                    content != null &&
                                    hasBoundedHeight &&
                                    (measuredHeaderHeightPx > 0 || effectiveFooterHeightPx > 0) &&
                                    (constraints.maxHeight - measuredHeaderHeightPx - effectiveFooterHeightPx) < minBodyHeightPx
                                val shouldUnpinChrome = rememberLatchedCompactScroll(
                                    rawEnabled = rawShouldUnpinChrome,
                                    canLatch = compactHeightScrollAdaptive && content != null && hasBoundedHeight,
                                )
                                val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                                val isUnifiedScroll = inheritedUnifiedScroll || shouldUnpinChrome
                                val effectiveAdaptiveDialogSpec = if (isUnifiedScroll && adaptiveDialogSpec.twoColumn) {
                                    adaptiveDialogSpec.copy(twoColumn = false)
                                } else {
                                    adaptiveDialogSpec
                                }
                                CompositionLocalProvider(
                                    LocalCompactChromeUnifiedScroll provides isUnifiedScroll,
                                    LocalAdaptiveDialogSpec provides effectiveAdaptiveDialogSpec,
                                ) {
                                    // Keep a single stable Column slot so IME-induced height changes
                                    // crossing shouldUnpinChrome never detach dialog text fields.
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
                                            .then(if (shouldUnpinChrome) Modifier.verticalScroll(bodyScrollState) else Modifier),
                                    ) {
                                        measuredHeaderSlot()
                                        bodySlot(
                                            !shouldUnpinChrome && scrollableBody && hasBoundedHeight,
                                            !shouldUnpinChrome,
                                        )
                                        measuredFooterSlot?.invoke()
                                    }
                                }
                            }

                            ModalSoftKeyBar(applySystemBarPadding = false)
                        }
                    }

                    val resolvedTonalElevation = if (tonalElevation != Dp.Unspecified) {
                        tonalElevation
                    } else {
                        elevation.tonal
                    }
                    val dialogTonalTier = resolveTonalSurfaceTier(
                        containerColor = frameContainerColor,
                        colorScheme = cs,
                        fallback = LocalTonalContainerTier.current,
                    )
                    Surface(
                        modifier = decoratedModifier.applyDialogOverlayEntryMotion(rememberThemedDialogOverlayEntryMotion()),
                        shape = resolvedShape,
                        color = if (porcelainOwnsFill) Color.Transparent else resolvedSurfaceColor,
                        contentColor = resolvedContentColor,
                        border = tokens.border,
                        tonalElevation = if (porcelainOwnsFill) 0.dp else resolvedTonalElevation,
                        shadowElevation = if (porcelainOwnsFill) 0.dp else elevation.shadow,
                    ) {
                        val glossContainerColor = resolvedSurfaceColor.takeIf { it != Color.Transparent }
                            ?: cs.surfaceContainerHigh
                        CompositionLocalProvider(
                            LocalTonalContainerTier provides dialogTonalTier,
                            LocalAeroGlossHost provides (decorationKind == ChromeSurfaceDecorationKind.GLOSS && glassEnabled),
                        ) {
                            FrostedBackdropScope(
                                active = decorationKind == ChromeSurfaceDecorationKind.FROSTED,
                                containerTint = cs.surfaceContainerHigh,
                                rawContentColor = resolvedContentColor,
                                glassAlpha = 0.88f,
                                refractionStrength = 0.95f,
                            ) {
                                GlossedBackdropScope(
                                    active = decorationKind == ChromeSurfaceDecorationKind.GLOSS,
                                    containerColor = glossContainerColor,
                                    rawContentColor = resolvedContentColor,
                                    containerAlpha = glossContainerColor.alpha,
                                ) {
                                    PanelSpineContainer(
                                        spine = style.spine,
                                        accentColor = accentColor,
                                        content = dialogColumn,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class DialogOverlayEntryMotion(
    val alpha: Float,
    val scale: Float,
)

private fun Modifier.applyDialogOverlayEntryMotion(motion: DialogOverlayEntryMotion): Modifier = graphicsLayer {
    alpha = motion.alpha
    scaleX = motion.scale
    scaleY = motion.scale
}

@Composable
private fun rememberThemedDialogOverlayEntryMotion(): DialogOverlayEntryMotion {
    val motion = rememberEffectiveLinkpointMotion()
    val overlayEntryProgress = remember {
        Animatable(if (motion.isMotionCollapsed) 1f else 0f)
    }
    LaunchedEffect(motion.isMotionCollapsed) {
        if (motion.isMotionCollapsed) {
            overlayEntryProgress.snapTo(1f)
        } else {
            val _ = overlayEntryProgress.animateTo(
                targetValue = 1f,
                animationSpec = motion.overlaySpec(),
            )
        }
    }
    val effectiveEntryProgress = if (motion.isMotionCollapsed) 1f else overlayEntryProgress.value
    val entryStartScale = if (motion.isExpressiveActive) 0.94f else 0.97f
    val entryScale = if (motion.isMotionCollapsed) {
        1f
    } else {
        entryStartScale + (1f - entryStartScale) * effectiveEntryProgress
    }
    return DialogOverlayEntryMotion(
        alpha = effectiveEntryProgress.coerceIn(0f, 1f),
        scale = entryScale,
    )
}

/**
 * Synchronizes an embedded [WebView] canvas with the active theme surface so initial
 * page loads, reloads, and runtime theme switches paint with [surfaceColor] instead of
 * flashing pure white. When the runtime WebView supports [WebViewFeature.ALGORITHMIC_DARKENING],
 * toggles algorithmic darkening to match [isDark].
 */
fun applyThemedWebViewSurface(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
) = applyThemedWebViewSurfaceInternal(
    webView = webView,
    surfaceColor = surfaceColor,
    isDark = isDark,
)

fun applyThemedWebViewSurfaceInternal(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
    isAlgorithmicDarkeningSupported: () -> Boolean = {
        WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
    },
    setAlgorithmicDarkeningAllowed: (WebSettings, Boolean) -> Unit = { settings, allowed ->
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, allowed)
        }
    },
) {
    webView.setBackgroundColor(surfaceColor.toArgb())
    val _ = runCatching {
        if (isAlgorithmicDarkeningSupported()) {
            setAlgorithmicDarkeningAllowed(webView.settings, isDark)
        }
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
    }
}
