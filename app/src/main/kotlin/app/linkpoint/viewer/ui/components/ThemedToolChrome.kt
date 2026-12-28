package app.linkpoint.viewer.ui.components

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SectionTitleColorRole
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.SectionTitleTypographyRole
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.ToolPanelLeadingBadge
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.LocalShellOverlayInsets

internal enum class PanelSpineStyle { NONE, LCARS_ELBOW, ART_DECO_RULE }

internal typealias PanelLeadingBadge = ToolPanelLeadingBadge

internal enum class PanelDividerStyle { NONE, SINGLE, DOUBLE_EDITORIAL, ART_DECO_RULE }

internal enum class PanelSubtitlePlacement { IN_HEADER, BELOW_HEADER }

internal enum class PanelCloseStyle { ICON_BUTTON, BEVELED_SQUARE }

internal data class ChromeElevation(
    val tonal: Dp,
    val shadow: Dp,
)

/**
 * Resolves surface tonal and drop-shadow elevation from a canonical [ShadowPolicy]:
 * - [ShadowPolicy.NONE]: flat chrome with zero tonal/drop shadow.
 * - [ShadowPolicy.BEVEL]: zero tonal tint and zero Material drop shadow, relying on the crisp 3D bevel frame.
 * - [ShadowPolicy.ELEVATED]: layered tonal and drop-shadow elevation.
 */
internal fun chromeElevationFor(
    shadowPolicy: ShadowPolicy,
    elevatedShadow: Dp,
    @Suppress("UNUSED_PARAMETER") bevelShadow: Dp,
    isTransparentSurface: Boolean = false,
    flatOverlayChrome: Boolean = false,
    suppressTonalElevation: Boolean = false,
): ChromeElevation {
    if (flatOverlayChrome) {
        return ChromeElevation(tonal = 0.dp, shadow = 0.dp)
    }
    val base = when (shadowPolicy) {
        ShadowPolicy.NONE -> ChromeElevation(tonal = 0.dp, shadow = 0.dp)

        ShadowPolicy.BEVEL -> ChromeElevation(tonal = 0.dp, shadow = 0.dp)

        ShadowPolicy.ELEVATED -> ChromeElevation(
            tonal = if (suppressTonalElevation) 0.dp else 6.dp,
            shadow = elevatedShadow,
        )
    }
    return if (isTransparentSurface) base.copy(shadow = 0.dp) else base
}

/**
 * Resolved per-[NavChrome] visual tokens for [ThemedToolPanel], mirroring the
 * single-skeleton token pattern of [ThemedHudChip] across all [NavChrome] layout packs
 * via exhaustive [LookResolver] profiles.
 */
internal data class PanelChromeStyle(
    val shape: Shape,
    val containerColor: Color,
    val border: BorderStroke?,
    val shadowPolicy: ShadowPolicy,
    val elevatedChrome: Boolean,
    val flatOverlayChrome: Boolean = false,
    val suppressTonalElevation: Boolean = false,
    val outerPadding: Dp = 0.dp,
    val topStripHeight: Dp = 0.dp,
    val spine: PanelSpineStyle = PanelSpineStyle.NONE,
    val leadingBadge: PanelLeadingBadge = PanelLeadingBadge.NONE,
    val headerBackground: Color = Color.Transparent,
    val useMacAquaPinstripeHeader: Boolean = false,
    val headerPadding: PaddingValues,
    val headerSpacing: Dp = 0.dp,
    val titleStyle: TextStyle,
    val titleColor: Color,
    val formatTitle: (String) -> String = { it },
    val subtitlePlacement: PanelSubtitlePlacement = PanelSubtitlePlacement.IN_HEADER,
    val subtitleStyle: TextStyle,
    val subtitleColor: Color,
    val headerSubtitleColor: Color = subtitleColor,
    val formatSubtitle: (String) -> String = { it },
    val subtitleSingleLine: Boolean = false,
    val subtitleBelowPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    val divider: PanelDividerStyle = PanelDividerStyle.SINGLE,
    val dividerThickness: Dp = 1.dp,
    val dividerColor: Color = Color.Transparent,
    val closeStyle: PanelCloseStyle = PanelCloseStyle.ICON_BUTTON,
    val closeIconTint: Color,
    val closeIconSize: Dp? = null,
    val bodyPadding: PaddingValues,
    val bodySpacing: Dp,
    val bodyContentColor: Color = Color.Unspecified,
)

internal fun resolveLookOrDefault(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    extra: LinkpointColors?,
    resolvedLook: ResolvedLook?,
): ResolvedLook = resolvedLook ?: LookResolver.resolve(
    layout = pack,
    colorScheme = colorScheme,
    extra = extra ?: LinkpointColors(
        ok = colorScheme.primary,
        warn = colorScheme.tertiary,
        info = colorScheme.secondary,
        sky1 = colorScheme.primary,
        sky2 = colorScheme.secondary,
        ground = colorScheme.surface,
        ground2 = colorScheme.background,
        badge = colorScheme.primary,
        onBadge = colorScheme.onPrimary,
    ),
)

internal fun panelChromeStyle(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
    resolvedLook: ResolvedLook? = null,
    glassEnabled: Boolean = true,
): PanelChromeStyle {
    val look = pack.look
    val resolved = resolveLookOrDefault(pack, colorScheme, extra, resolvedLook)
    val chromeProfile = resolved.chromeProfile
    val (headerFg, _) = LookResolver.headerColorsFor(
        layout = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = resolved.highContrast,
    )

    val shape: Shape = resolved.panelShape
    val containerColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = if (look.card == CardStyle.FLAT) {
            resolved.viewportOverlaySurface
        } else {
            resolved.panelSurface
        },
        glassEnabled = glassEnabled,
        highContrast = resolved.highContrast,
    )
    val border: BorderStroke? = resolvePanelChromeBorder(
        pack = pack,
        resolved = resolved,
        colorScheme = colorScheme,
        accentColor = accentColor,
        containerColor = containerColor,
        glassEnabled = glassEnabled,
    )
    val shadowPolicy = resolved.shadowPolicy
    val elevatedChrome = resolved.elevatedChrome

    // Structural pack-specific decorators kept as compact slots rather than per-screen switches
    val isBeveled = pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC
    val spine = when {
        look.card == CardStyle.CAP -> PanelSpineStyle.LCARS_ELBOW
        pack.navChrome == NavChrome.LEFT_RAIL -> PanelSpineStyle.ART_DECO_RULE
        else -> PanelSpineStyle.NONE
    }
    val leadingBadge = resolved.toolPanelChrome.leadingBadge
    val topStripHeight = resolved.toolPanelChrome.topStripHeight
    val closeStyle = if (isBeveled) PanelCloseStyle.BEVELED_SQUARE else PanelCloseStyle.ICON_BUTTON
    val closeIconSize: Dp? = when {
        isBeveled -> 13.dp

        look.card in setOf(CardStyle.CAP, CardStyle.BOX, CardStyle.CRT, CardStyle.RULE, CardStyle.CHAMFER) ||
            pack.navChrome == NavChrome.MAC_AQUA -> 18.dp

        else -> null
    }
    val divider = when {
        // BOTTOM_EDITORIAL (PressEditorialShell) gets the double editorial rule
        // explicitly, not only via HeadStyle.EDITORIAL fall-through.
        pack.navChrome == NavChrome.BOTTOM_EDITORIAL ||
            look.head == HeadStyle.EDITORIAL -> PanelDividerStyle.DOUBLE_EDITORIAL

        look.head == HeadStyle.RULE -> PanelDividerStyle.ART_DECO_RULE

        look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER -> PanelDividerStyle.NONE

        look.head == HeadStyle.TITLEBAR -> PanelDividerStyle.NONE

        look.card == CardStyle.FLAT || look.card == CardStyle.TONAL -> PanelDividerStyle.NONE

        else -> PanelDividerStyle.SINGLE
    }
    val subtitlePlacement = when {
        look.card == CardStyle.CAP || pack.navChrome == NavChrome.WINAMP_CLASSIC -> PanelSubtitlePlacement.BELOW_HEADER
        chromeProfile == ChromeProfile.TERMINAL_CRT -> PanelSubtitlePlacement.BELOW_HEADER
        else -> PanelSubtitlePlacement.IN_HEADER
    }
    val orbitalPanelEnvelope = if (pack.navChrome == NavChrome.ORBITAL_HUD && glassEnabled) {
        frostedPanelCompositeEnvelope(
            baseSurface = colorScheme.surfaceContainerHigh,
            colorScheme = colorScheme,
            extra = extra,
            minTextContrast = resolved.textFloor,
        )
    } else {
        emptyList()
    }
    val headerBackground = when {
        (look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER) ||
            look.head == HeadStyle.TITLEBAR -> accentColor

        look.card == CardStyle.CHAMFER -> if (resolved.highContrast) {
            Color.Transparent
        } else {
            accentColor.copy(alpha = 0.14f)
        }

        chromeProfile == ChromeProfile.TERMINAL_CRT -> accentColor.copy(alpha = 0.14f)

        pack.navChrome == NavChrome.WINAMP_CLASSIC -> colorScheme.surfaceContainerHighest

        pack.navChrome == NavChrome.ORBITAL_HUD -> if (glassEnabled) {
            clampFrostedHeaderTintAlpha(
                accentColor = accentColor,
                requestedAlpha = 0.10f,
                panelEnvelope = orbitalPanelEnvelope,
                isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35),
                minTextContrast = resolved.textFloor,
            )
        } else {
            accentColor.copy(alpha = 0.10f)
        }

        else -> Color.Transparent
    }
    val titleStyle = when (look.head) {
        HeadStyle.SWEEP -> typography.labelLarge.copy(
            letterSpacing = if (look.card == CardStyle.CAP) resolved.lcars.sweepTitleLetterSpacing else pack.headerLetterSpacing.sp,
            fontWeight = FontWeight.Bold,
        )

        HeadStyle.TITLEBAR -> typography.labelLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = pack.headerLetterSpacing.sp,
        )

        HeadStyle.PIVOT -> typography.headlineSmall.copy(fontWeight = FontWeight.Light)

        HeadStyle.EDITORIAL -> LayoutPacks.editorialMastheadTitleStyle(pack, typography)

        HeadStyle.RULE -> typography.labelLarge.copy(letterSpacing = pack.headerLetterSpacing.sp)

        HeadStyle.STACK -> when {
            pack.navChrome == NavChrome.WINAMP_CLASSIC -> typography.labelMedium.copy(fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)

            chromeProfile == ChromeProfile.TERMINAL_CRT || chromeProfile == ChromeProfile.BRUTALIST ->
                typography.labelLarge.copy(letterSpacing = pack.headerLetterSpacing.sp)

            look.card == CardStyle.TONAL -> typography.titleMedium.copy(fontWeight = FontWeight.Bold)

            pack.navChrome == NavChrome.ORBITAL_HUD -> typography.titleSmall.copy(letterSpacing = 1.1.sp)

            pack.navChrome == NavChrome.COMPACT_DOCK || pack.navChrome == NavChrome.MAC_AQUA -> typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)

            pack.navChrome == NavChrome.SWISS_GRID -> typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = pack.headerLetterSpacing.sp,
            )

            else -> typography.titleMedium
        }
    }
    val formatTitle: (String) -> String = when {
        look.card == CardStyle.FLAT -> { s -> s.lowercase() }
        chromeProfile == ChromeProfile.TERMINAL_CRT -> { s -> "[ ${s.uppercase()} ]" }
        pack.uppercaseHeaders -> { s -> s.uppercase() }
        else -> { s -> s }
    }
    val formatSubtitle: (String) -> String = when {
        pack.navChrome == NavChrome.BOTTOM_TERMINAL -> { s -> "> $s" }
        chromeProfile == ChromeProfile.TERMINAL_CRT -> { s -> "// $s" }
        chromeProfile == ChromeProfile.BRUTALIST -> { s -> s }
        pack.uppercaseHeaders -> { s -> s.uppercase() }
        else -> { s -> s }
    }
    val effectivePanelSurface = if (containerColor.alpha < 1f) {
        ColorContrast.compositeOver(containerColor, resolved.panelSurface)
    } else {
        containerColor
    }
    val effectiveHeaderBackground = when {
        headerBackground == Color.Transparent -> effectivePanelSurface
        headerBackground.alpha < 1f -> ColorContrast.compositeOver(headerBackground, effectivePanelSurface)
        else -> headerBackground
    }
    val orbitalHeaderBg = if (pack.navChrome == NavChrome.ORBITAL_HUD) {
        ColorContrast.compositeOver(headerBackground, colorScheme.surfaceContainerHigh)
    } else {
        ColorContrast.blend(colorScheme.surfaceContainerHigh, accentColor, 0.10f)
    }
    val orbitalHeaderEnvelope = if (pack.navChrome == NavChrome.ORBITAL_HUD && glassEnabled) {
        listOf(orbitalHeaderBg) + orbitalPanelEnvelope + orbitalPanelEnvelope.map { bg ->
            ColorContrast.compositeOver(headerBackground, bg)
        }
    } else {
        emptyList()
    }
    val titleColor = when {
        pack.navChrome == NavChrome.ORBITAL_HUD && glassEnabled -> ColorContrast.ensureMinContrastAgainstAll(
            headerFg,
            orbitalHeaderEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            headerFg,
            orbitalHeaderBg,
            resolved.textFloor,
        )

        else -> headerFg
    }
    val bodyContentColor = when {
        pack.navChrome == NavChrome.ORBITAL_HUD && glassEnabled -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            listOf(colorScheme.surfaceContainerHigh) + orbitalPanelEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            colorScheme.surfaceContainerHigh,
            resolved.textFloor,
        )

        else -> Color.Unspecified
    }
    val subtitleColor = when {
        pack.navChrome == NavChrome.WINAMP_CLASSIC -> ColorContrast.ensureMinContrastAgainstBoth(
            colorScheme.secondary,
            colorScheme.surfaceContainerHighest,
            containerColor,
            resolved.textFloor,
        )

        look.card == CardStyle.CAP -> ColorContrast.ensureMinContrast(
            colorScheme.secondary,
            effectivePanelSurface,
            resolved.textFloor,
        )

        look.card == CardStyle.FLAT -> ColorContrast.ensureMinContrast(
            accentColor,
            resolved.viewportOverlaySurface.copy(alpha = 1f),
            resolved.textFloor,
        )

        look.head == HeadStyle.TITLEBAR -> headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> if (glassEnabled) {
            ColorContrast.ensureMinContrastAgainstAll(
                accentColor,
                orbitalHeaderEnvelope,
                resolved.textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(accentColor, orbitalHeaderBg, resolved.textFloor)
        }

        else -> colorScheme.onSurfaceVariant
    }
    val headerSubtitleColor = when {
        look.card == CardStyle.CAP -> ColorContrast.ensureMinContrast(
            headerFg,
            effectiveHeaderBackground,
            resolved.textFloor,
        )

        chromeProfile == ChromeProfile.TERMINAL_CRT || look.card == CardStyle.CHAMFER -> ColorContrast.ensureMinContrast(
            subtitleColor,
            effectiveHeaderBackground,
            resolved.textFloor,
        )

        else -> subtitleColor
    }
    val closeIconTint = when {
        isBeveled -> colorScheme.onSurface

        look.head == HeadStyle.SWEEP || look.head == HeadStyle.TITLEBAR ||
            chromeProfile == ChromeProfile.TERMINAL_CRT ||
            look.card == CardStyle.FLAT || look.head == HeadStyle.EDITORIAL -> headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> subtitleColor

        else -> colorScheme.onSurfaceVariant
    }
    val bodyPad = pack.spacingUnit.coerceIn(8.dp, 16.dp)
    val bodyGap = if (resolved.look.gap <= 0.dp) {
        resolved.densityTokens.listSpacing.coerceIn(6.dp, 12.dp)
    } else {
        resolved.look.gap.coerceIn(4.dp, 16.dp)
    }
    val resolvedDivider = resolveThemedDividerStyle(
        look = resolved,
        style = when (divider) {
            PanelDividerStyle.DOUBLE_EDITORIAL,
            PanelDividerStyle.ART_DECO_RULE,
            -> ThemedDividerStyle.DOUBLE_EDITORIAL

            else -> ThemedDividerStyle.SINGLE
        },
        surfaceColor = containerColor,
        highContrast = resolved.highContrast,
    )

    return PanelChromeStyle(
        shape = shape,
        containerColor = containerColor,
        border = border,
        shadowPolicy = shadowPolicy,
        elevatedChrome = elevatedChrome,
        flatOverlayChrome = resolved.flatOverlayChrome,
        suppressTonalElevation = resolved.look.card == CardStyle.TONAL,
        outerPadding = if (pack.navChrome == NavChrome.WIN95_CLASSIC) 3.dp else 0.dp,
        topStripHeight = topStripHeight,
        spine = spine,
        leadingBadge = leadingBadge,
        headerBackground = headerBackground,
        useMacAquaPinstripeHeader = pack.navChrome == NavChrome.MAC_AQUA,
        headerPadding = when {
            pack.navChrome == NavChrome.WIN95_CLASSIC -> PaddingValues(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)

            pack.navChrome == NavChrome.WINAMP_CLASSIC -> PaddingValues(horizontal = 8.dp, vertical = 5.dp)

            pack.navChrome == NavChrome.COMPACT_DOCK -> PaddingValues(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)

            look.card == CardStyle.CAP -> PaddingValues(
                horizontal = resolved.lcars.toolHeaderHorizontalPadding,
                vertical = resolved.lcars.toolHeaderVerticalPadding,
            )

            look.card in setOf(
                CardStyle.SOFT,
                CardStyle.BEVEL,
                CardStyle.GLOSS,
                CardStyle.FROSTED,
                CardStyle.TONAL,
            ) || pack.navChrome == NavChrome.BOTTOM_DOCK ->
                PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)

            else -> PaddingValues(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp)
        },
        headerSpacing = if (leadingBadge != PanelLeadingBadge.NONE || pack.navChrome == NavChrome.WIN95_CLASSIC) 8.dp else 0.dp,
        titleStyle = titleStyle,
        titleColor = titleColor,
        formatTitle = formatTitle,
        subtitlePlacement = subtitlePlacement,
        subtitleStyle = when {
            look.head == HeadStyle.EDITORIAL -> LayoutPacks.editorialMastheadSubtitleStyle(pack, typography)
            look.card == CardStyle.CAP -> typography.labelSmall.copy(letterSpacing = resolved.lcars.headerTitleLetterSpacing)
            else -> typography.labelSmall
        },
        subtitleColor = subtitleColor,
        headerSubtitleColor = headerSubtitleColor,
        formatSubtitle = formatSubtitle,
        subtitleSingleLine = pack.navChrome == NavChrome.WIN95_CLASSIC || pack.navChrome == NavChrome.MAC_AQUA,
        subtitleBelowPadding = PaddingValues(horizontal = bodyPad, vertical = 4.dp),
        divider = divider,
        dividerThickness = if (look.card == CardStyle.CHAMFER) {
            1.25.dp.coerceAtLeast(resolvedDivider.thickness)
        } else {
            resolvedDivider.thickness
        },
        dividerColor = resolvedDivider.color,
        closeStyle = closeStyle,
        closeIconTint = closeIconTint,
        closeIconSize = closeIconSize,
        bodyPadding = PaddingValues(bodyPad),
        bodySpacing = bodyGap,
        bodyContentColor = bodyContentColor,
    )
}

private fun clampFrostedHeaderTintAlpha(
    accentColor: Color,
    requestedAlpha: Float,
    panelEnvelope: List<Color>,
    isLight: Boolean,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val anchorInk = ColorContrast.anchorInk(isLight)
    fun passes(alpha: Float): Boolean {
        val tint = accentColor.copy(alpha = alpha)
        return panelEnvelope.all { bg ->
            ColorContrast.contrastRatio(anchorInk, ColorContrast.compositeOver(tint, bg)) >= minTextContrast
        }
    }
    if (passes(requestedAlpha)) return accentColor.copy(alpha = requestedAlpha)
    if (!passes(0f)) return Color.Transparent
    var lo = 0f
    var hi = requestedAlpha
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (passes(mid)) lo = mid else hi = mid
    }
    return accentColor.copy(alpha = lo)
}

internal fun frostedPanelCompositeEnvelope(
    baseSurface: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    isLightOverride: Boolean? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): List<Color> {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val isLight = isLightOverride
        ?: extra?.isLight
        ?: (ColorContrast.relativeLuminance(opaqueBase) >= 0.35)
    val highlight = extra?.specularHighlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = opaqueBase,
        alpha = 0.82f,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.95f,
        minTextContrast = minTextContrast,
    )
    return ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.95f,
    )
}

@Composable
internal fun ToolPanelCloseButton(
    onClose: () -> Unit,
    contentDescription: String,
    closeStyle: PanelCloseStyle,
    tint: Color,
    iconSize: Dp?,
    closeTestTag: String? = null,
    playInteractionSound: Boolean = true,
    closeEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val effectiveTint = if (closeEnabled) tint else tint.copy(alpha = stateTokens.disabledAlpha)
    val handleClose = {
        if (closeEnabled) {
            if (playInteractionSound) {
                performUiAudio(UiInteractionSound.BUTTON_TAP)
            }
            onClose()
        }
    }
    val tagModifier = Modifier.testTag(closeTestTag ?: "tool_panel_close")
    when (closeStyle) {
        PanelCloseStyle.ICON_BUTTON -> ThemedIconButton(
            onClick = handleClose,
            enabled = closeEnabled,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .minimumInteractiveComponentSize()
                .then(tagModifier),
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }

        PanelCloseStyle.BEVELED_SQUARE -> {
            val look = LocalLinkpointLook.current
            val retroBevel = look.retroControlBevel
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val squareSize = if (retroBevel.enabled) retroBevel.closeButtonSize else 28.dp
            val bevelThickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp
            val raised = resolveRetroCloseBevelRaised(isPressed = isPressed, tokens = retroBevel)
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .themedInteractiveState(
                        interactionSource = interactionSource,
                        enabled = closeEnabled,
                        shape = RectangleShape,
                        drawBorder = false,
                    )
                    .linkpointFocusRingIndicator(interactionSource, shape = RectangleShape)
                    .audioClickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = false),
                        enabled = closeEnabled,
                        role = Role.Button,
                        sound = null,
                        onClick = handleClose,
                    )
                    .then(tagModifier),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(squareSize)
                        .clip(RectangleShape)
                        .themedEnabledState(closeEnabled)
                        .then(
                            if (retroBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = if (raised) RetroBevelPolarity.RAISED else RetroBevelPolarity.PRESSED,
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = raised, thickness = bevelThickness) // guardrail-allow-raw-bevel3d: non-retro BEVELED_SQUARE fallback
                            },
                        )
                        .background(cs.surfaceContainer)
                        .testTag("tool_panel_close_bevel_square"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = contentDescription,
                        tint = tint,
                        modifier = Modifier.size(iconSize ?: 13.dp),
                    )
                }
            }
        }
    }
}

internal fun resolveRetroCloseBevelRaised(
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (isPressed) tokens.sunkenPolarity else tokens.raisedPolarity

internal val LocalPanelSpineHeaderHeightReporter = compositionLocalOf<((Int) -> Unit)?> { null }

@Composable
internal fun PanelSpineDecoration(
    spine: PanelSpineStyle,
    accentColor: Color,
    topSweepBarHeight: Dp? = null,
) {
    val cs = MaterialTheme.colorScheme
    when (spine) {
        PanelSpineStyle.NONE -> Unit

        PanelSpineStyle.LCARS_ELBOW -> LcarsPanelSpine(
            accentColor = accentColor,
            secondaryColor = cs.secondary,
            tertiaryColor = cs.tertiary,
            topSweepBarHeight = topSweepBarHeight,
        )

        PanelSpineStyle.ART_DECO_RULE -> Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accentColor),
        )
    }
}

@Composable
internal fun PanelSpineContainer(
    spine: PanelSpineStyle,
    accentColor: Color,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    if (spine != PanelSpineStyle.NONE) {
        var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val reportHeaderHeight: (Int) -> Unit = remember {
            { heightPx ->
                if (measuredHeaderHeightPx != heightPx) {
                    measuredHeaderHeightPx = heightPx
                }
            }
        }
        val topSweepBarHeight = if (measuredHeaderHeightPx > 0) {
            with(density) { measuredHeaderHeightPx.toDp() }
        } else {
            null
        }
        CompositionLocalProvider(LocalPanelSpineHeaderHeightReporter provides reportHeaderHeight) {
            if (fillHeight) {
                Row(modifier = modifier.fillMaxSize()) {
                    PanelSpineDecoration(
                        spine = spine,
                        accentColor = accentColor,
                        topSweepBarHeight = topSweepBarHeight,
                    )
                    content(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                // Measure panel content first and size the spine decoration to match its measured
                // height, avoiding IntrinsicSize.Min which crashes SubcomposeLayout descendants
                // (such as BoxWithConstraints in BuildStudioSheet and ThemedSelectionActionBar).
                val lcars = LocalLinkpointLook.current.lcars
                val spineWidthDp = when (spine) {
                    PanelSpineStyle.LCARS_ELBOW -> lcars.panelSpineTotalWidth
                    PanelSpineStyle.ART_DECO_RULE -> 3.dp
                    PanelSpineStyle.NONE -> 0.dp
                }
                Layout(
                    modifier = modifier.fillMaxWidth(),
                    content = {
                        PanelSpineDecoration(
                            spine = spine,
                            accentColor = accentColor,
                            topSweepBarHeight = topSweepBarHeight,
                        )
                        content(Modifier)
                    },
                ) { measurables, constraints ->
                    val spineWidthPx = spineWidthDp.roundToPx().coerceAtMost(constraints.maxWidth)
                    val contentMaxWidth = (constraints.maxWidth - spineWidthPx).coerceAtLeast(0)
                    val contentMinWidth = if (constraints.hasBoundedWidth) contentMaxWidth else 0
                    val contentConstraints = constraints.copy(
                        minWidth = contentMinWidth,
                        maxWidth = contentMaxWidth,
                    )
                    val contentPlaceable = measurables[1].measure(contentConstraints)
                    val totalHeight = contentPlaceable.height.coerceIn(constraints.minHeight, constraints.maxHeight)
                    val spinePlaceable = measurables[0].measure(
                        Constraints.fixed(width = spineWidthPx, height = totalHeight),
                    )
                    val totalWidth = (spinePlaceable.width + contentPlaceable.width)
                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                    layout(totalWidth, totalHeight) {
                        spinePlaceable.placeRelative(0, 0)
                        contentPlaceable.placeRelative(spinePlaceable.width, 0)
                    }
                }
            }
        }
    } else {
        content(if (fillHeight) modifier.fillMaxSize() else modifier.fillMaxWidth())
    }
}

val LocalEmbeddedInFloater = compositionLocalOf { false }

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint [LayoutPack]s and all Ktheme palettes without a single hardcoded color.
 */
@Composable
fun ThemedToolPanel(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    closeEnabled: Boolean = true,
    showBody: Boolean = true,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    enableReaderTypographyToggle: Boolean = false,
    headerFocusRequester: FocusRequester? = LocalPanelHeaderFocusRequester.current,
    scrollableBody: Boolean = false,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    embeddedInSheet: Boolean = false,
    embeddedInFloater: Boolean = false,
    playCloseSound: Boolean = !embeddedInSheet && !embeddedInFloater && !LocalModalTransitionAudioActive.current,
    playToggleSound: Boolean = true,
    fillHeight: Boolean = false,
    weightBody: Boolean = false,
    bodyPaddingOverride: PaddingValues? = null,
    bodySpacingOverride: Dp? = null,
    applyReadingMeasure: Boolean = true,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val resolvedCloseContentDescription = closeContentDescription ?: stringResource(R.string.shell_chrome_close_named_cd, title)
    val effectiveShowBody = showBody && (!collapsible || expanded)
    val inheritedLargeType = LocalLargeTypeEnabled.current
    var readerLargeText by rememberSaveable(enableReaderTypographyToggle) {
        mutableStateOf(inheritedLargeType)
    }
    val effectiveHeaderActions: (@Composable () -> Unit)? = if (enableReaderTypographyToggle) {
        {
            ReaderTypographyToggle(
                largeText = readerLargeText,
                onToggle = { readerLargeText = it },
                playInteractionSound = playToggleSound,
            )
            headerActions?.invoke()
        }
    } else {
        headerActions
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val modalTransitionCloseAudio = LocalModalTransitionCloseAudio.current
    val resolvedOnClose: (() -> Unit)? = onClose?.let { closeCallback ->
        {
            if (closeEnabled) {
                modalTransitionCloseAudio?.invoke()
                closeCallback()
            }
        }
    }

    val effectiveBorder = resolveChromeSurfaceBorder(
        pack = pack,
        border = style.border,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
    )
    val baseSurfaceModifier = modifier.semantics { paneTitle = title }
    val surfaceModifier = baseSurfaceModifier.rememberThemedChromeSurfaceDecoration(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        glassAlpha = 0.82f,
        drawRim = effectiveBorder == null,
        glassEnabled = glassEnabled,
        topSurfaceColor = style.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent },
        frameContainerColor = resolvedLook.panelSurface,
        frameSurfaceBackground = resolveChromeSurfaceContainerColor(
            pack = pack,
            fallbackContainerColor = resolvedLook.panelSurface,
            glassEnabled = glassEnabled,
        ),
    )

    val panelColumn: @Composable (Modifier) -> Unit = { colModifier ->
        val containerModifier = colModifier.then(
            if (!embeddedInSheet && !embeddedInFloater && style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
        )
        val maxMeasure = resolvePanelReadingMeasure(
            lookMeasure = resolvedLook.measure,
            applyReadingMeasure = applyReadingMeasure,
            widthPolicy = widthPolicy,
        )
        val headerSlot: @Composable () -> Unit = {
            if (embeddedInFloater) {
                val hasSubtitle = !subtitle.isNullOrBlank()
                if (hasSubtitle || effectiveHeaderActions != null) {
                    val layoutDirection = LocalLayoutDirection.current
                    val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Row(
                            modifier = Modifier
                                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                                .fillMaxWidth()
                                .padding(
                                    start = effectivePadding.calculateStartPadding(layoutDirection),
                                    end = effectivePadding.calculateEndPadding(layoutDirection),
                                    top = effectivePadding.calculateTopPadding(),
                                )
                                .testTag("tool_panel_embedded_status_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(
                                if (style.headerSpacing > 0.dp) style.headerSpacing else LocalLinkpointDensity.current.listSpacing,
                            ),
                        ) {
                            if (hasSubtitle) {
                                val rawSubtitle = subtitle.orEmpty()
                                val formattedSubtitle = style.formatSubtitle(rawSubtitle)
                                Text(
                                    text = formattedSubtitle,
                                    style = style.subtitleStyle,
                                    color = style.subtitleColor,
                                    maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                                    overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                                        .then(if (formattedSubtitle != rawSubtitle) Modifier.semantics { contentDescription = rawSubtitle } else Modifier),
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                            effectiveHeaderActions?.invoke()
                        }
                    }
                } else {
                    Box(modifier = Modifier.height(0.dp))
                }
            } else {
                PanelChromeHeader(
                    title = title,
                    style = style,
                    accentColor = accentColor,
                    modifier = Modifier.testTag("tool_panel_chrome_header"),
                    titleModifier = Modifier.then(
                        if (headerFocusRequester != null) {
                            Modifier.linkpointFocusableHeader(headerFocusRequester)
                        } else {
                            Modifier.semantics { heading() }
                        },
                    ),
                    hasFocusableHeaderPadding = headerFocusRequester != null,
                    subtitle = subtitle,
                    subtitleTestTag = subtitleTestTag,
                    onClose = resolvedOnClose,
                    closeTestTag = closeTestTag,
                    closeContentDescription = resolvedCloseContentDescription,
                    closeEnabled = closeEnabled,
                    playCloseSound = playCloseSound,
                    playToggleSound = playToggleSound,
                    showDividerAndBelowSubtitle = effectiveShowBody,
                    collapsible = collapsible,
                    expanded = expanded,
                    onToggleExpanded = onToggleExpanded,
                    collapseToggleTestTag = collapseToggleTestTag,
                    headerActions = effectiveHeaderActions,
                )
            }
        }
        val bodyInnerContent: @Composable (Boolean) -> Unit = { enableScroll ->
            Column(
                modifier = Modifier
                    .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                    .fillMaxWidth()
                    .then(if (enableScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(bodyPaddingOverride ?: style.bodyPadding),
                verticalArrangement = Arrangement.spacedBy(bodySpacingOverride ?: style.bodySpacing),
            ) {
                CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                    ReaderTypographyScopedBody(
                        enabled = enableReaderTypographyToggle,
                        largeText = readerLargeText,
                    ) {
                        content()
                    }
                }
            }
        }
        val footerSlot: (@Composable () -> Unit)? = footer?.let { footerContent ->
            {
                val layoutDirection = LocalLayoutDirection.current
                val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                val effectiveSpacing = bodySpacingOverride ?: style.bodySpacing
                val shellOverlayBottom = if (embeddedInSheet || embeddedInFloater) {
                    0.dp
                } else {
                    LocalShellOverlayInsets.current.calculateBottomPadding()
                }
                val innerOverlayInsets = if (embeddedInSheet || embeddedInFloater) {
                    LocalShellOverlayInsets.current
                } else {
                    PaddingValues(0.dp)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(
                            modifier = Modifier
                                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                                .fillMaxWidth()
                                .padding(
                                    start = effectivePadding.calculateStartPadding(layoutDirection),
                                    end = effectivePadding.calculateEndPadding(layoutDirection),
                                    top = effectiveSpacing,
                                    bottom = effectivePadding.calculateBottomPadding() + shellOverlayBottom,
                                ),
                            verticalArrangement = Arrangement.spacedBy(effectiveSpacing),
                        ) {
                            CompositionLocalProvider(
                                LocalPanelHeaderFocusRequester provides null,
                                LocalShellOverlayInsets provides innerOverlayInsets,
                            ) {
                                footerContent()
                            }
                        }
                    }
                }
            }
        }
        val hasFooter = effectiveShowBody && footerSlot != null
        var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
        var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
        val measuredHeaderSlot: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { measuredHeaderHeightPx = it.height },
            ) {
                headerSlot()
            }
        }
        val measuredFooterSlot: (@Composable () -> Unit)? = footerSlot?.let { slot ->
            {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { measuredFooterHeightPx = it.height },
                ) {
                    slot()
                }
            }
        }
        val renderUnifiedScrollLayout: @Composable (Modifier) -> Unit = { layoutModifier ->
            Column(
                modifier = layoutModifier
                    .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                    .verticalScroll(rememberScrollState()),
            ) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                    measuredHeaderSlot()
                    if (effectiveShowBody) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            bodyInnerContent(false)
                        }
                    }
                    if (hasFooter && measuredFooterSlot != null) {
                        measuredFooterSlot()
                    }
                }
            }
        }
        val renderPinnedLayout: @Composable (Modifier, Boolean) -> Unit = { layoutModifier, enableBoundedScroll ->
            if (fillHeight || collapsible) {
                Column(modifier = layoutModifier) {
                    measuredHeaderSlot()
                    if (collapsible && !fillHeight) {
                        val themeMotion = LocalLinkpointMotion.current
                        val effectiveMotion = if (reducedMotion && !themeMotion.isMotionCollapsed) {
                            themeMotion.collapsed()
                        } else {
                            themeMotion
                        }
                        AnimatedVisibility(
                            visible = effectiveShowBody,
                            enter = effectiveMotion.expandEnterTransition(),
                            exit = effectiveMotion.shrinkExitTransition(),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                bodyInnerContent(enableBoundedScroll)
                            }
                        }
                    } else if (effectiveShowBody) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            bodyInnerContent(enableBoundedScroll)
                        }
                    }
                    if (hasFooter && measuredFooterSlot != null) {
                        measuredFooterSlot()
                    }
                }
            } else {
                // Measure header (and optional pinned footer) first and cap body height to remaining
                // space when height is bounded (sheets, dialogs, docked panels) without collapsing to
                // 0dp inside unbounded scroll containers such as LazyColumn or verticalScroll.
                Layout(
                    modifier = layoutModifier,
                    content = {
                        measuredHeaderSlot()
                        if (effectiveShowBody) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                bodyInnerContent(enableBoundedScroll)
                            }
                        }
                        if (hasFooter && measuredFooterSlot != null) {
                            measuredFooterSlot()
                        }
                    },
                ) { measurables, constraints ->
                    val headerPlaceable = measurables[0].measure(
                        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                    )
                    val footerPlaceable = if (hasFooter) {
                        val remainingAfterHeader = if (constraints.hasBoundedHeight) {
                            (constraints.maxHeight - headerPlaceable.height).coerceAtLeast(0)
                        } else {
                            Constraints.Infinity
                        }
                        measurables.getOrNull(2)?.measure(
                            constraints.copy(minHeight = 0, maxHeight = remainingAfterHeader),
                        )
                    } else {
                        null
                    }
                    val bodyMaxHeight = if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight - headerPlaceable.height - (footerPlaceable?.height ?: 0))
                            .coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                    val bodyPlaceable = if (effectiveShowBody) {
                        measurables.getOrNull(1)?.measure(
                            constraints.copy(minHeight = 0, maxHeight = bodyMaxHeight),
                        )
                    } else {
                        null
                    }
                    val totalHeight = (headerPlaceable.height + (bodyPlaceable?.height ?: 0) + (footerPlaceable?.height ?: 0))
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
                    val totalWidth = maxOf(
                        headerPlaceable.width,
                        bodyPlaceable?.width ?: 0,
                        footerPlaceable?.width ?: 0,
                    ).coerceIn(constraints.minWidth, constraints.maxWidth)
                    layout(totalWidth, totalHeight) {
                        headerPlaceable.placeRelative(0, 0)
                        bodyPlaceable?.placeRelative(0, headerPlaceable.height)
                        footerPlaceable?.placeRelative(0, headerPlaceable.height + (bodyPlaceable?.height ?: 0))
                    }
                }
            }
        }

        if (compactHeightScrollAdaptive || scrollableBody) {
            BoxWithConstraints(modifier = containerModifier) {
                val effectiveMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                    compactMinBodyHeight = compactMinBodyHeight,
                    compactBodyHeaderReserve = compactBodyHeaderReserve,
                )
                val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
                val effectiveFooterHeightPx = if (hasFooter) measuredFooterHeightPx else 0
                val shouldUnpinChrome = compactHeightScrollAdaptive &&
                    effectiveShowBody &&
                    constraints.hasBoundedHeight &&
                    (measuredHeaderHeightPx > 0 || effectiveFooterHeightPx > 0) &&
                    (constraints.maxHeight - measuredHeaderHeightPx - effectiveFooterHeightPx) < minBodyHeightPx
                val innerModifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                if (shouldUnpinChrome) {
                    renderUnifiedScrollLayout(innerModifier)
                } else {
                    renderPinnedLayout(innerModifier, scrollableBody && constraints.hasBoundedHeight)
                }
            }
        } else {
            renderPinnedLayout(containerModifier, false)
        }
    }

    if (embeddedInFloater) {
        panelColumn(
            if (fillHeight) baseSurfaceModifier.fillMaxSize() else baseSurfaceModifier.fillMaxWidth(),
        )
    } else if (embeddedInSheet) {
        PanelSpineContainer(
            spine = style.spine,
            accentColor = accentColor,
            modifier = baseSurfaceModifier,
            fillHeight = fillHeight,
            content = panelColumn,
        )
    } else {
        val effectiveContainerColor = resolveChromeSurfaceContainerColor(
            pack = pack,
            fallbackContainerColor = resolvedLook.panelSurface,
            glassEnabled = glassEnabled,
            highContrast = resolvedLook.highContrast,
        )
        val elevation = chromeElevationFor(
            shadowPolicy = style.shadowPolicy,
            elevatedShadow = 8.dp,
            bevelShadow = 2.dp,
            isTransparentSurface = effectiveContainerColor == Color.Transparent,
            flatOverlayChrome = style.flatOverlayChrome,
            suppressTonalElevation = style.suppressTonalElevation,
        )
        val isFrostedHost = resolveChromeSurfaceDecorationKind(
            pack = pack,
            glassEnabled = glassEnabled,
            highContrast = resolvedLook.highContrast,
        ) == ChromeSurfaceDecorationKind.FROSTED
        ThemedSurface(
            modifier = surfaceModifier,
            role = ThemedSurfaceRole.PANEL,
            shape = style.shape,
            containerColor = effectiveContainerColor,
            contentColor = style.bodyContentColor.takeIf { it != Color.Unspecified },
            border = effectiveBorder,
            useDefaultBorder = false,
            tonalElevation = elevation.tonal,
            shadowElevation = elevation.shadow,
            applySurfaceTreatment = false,
            allowSurfaceTreatment = false,
        ) {
            FrostedBackdropScope(
                active = isFrostedHost,
                containerTint = cs.surfaceContainerHigh,
                rawContentColor = style.bodyContentColor.takeIf { it != Color.Unspecified } ?: cs.onSurface,
                glassAlpha = 0.82f,
                refractionStrength = 0.95f,
            ) {
                PanelSpineContainer(
                    spine = style.spine,
                    accentColor = accentColor,
                    fillHeight = fillHeight,
                    content = panelColumn,
                )
            }
        }
    }
}

@SuppressLint("ModifierParameter")
@Composable
internal fun PanelChromeHeader(
    title: String,
    style: PanelChromeStyle,
    accentColor: Color,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    hasFocusableHeaderPadding: Boolean = false,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    closeContentDescription: String = stringResource(R.string.shell_chrome_close_named_cd, title),
    closeEnabled: Boolean = true,
    playCloseSound: Boolean = true,
    playToggleSound: Boolean = true,
    showDividerAndBelowSubtitle: Boolean = true,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    topStripHeightOverride: Dp? = null,
    topStripTestTag: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
) {
    val isCollapsible = collapsible && onToggleExpanded != null
    val toggleLabel = if (isCollapsible) {
        if (expanded) {
            stringResource(R.string.settings_panel_collapse_cd, title)
        } else {
            stringResource(R.string.settings_panel_expand_cd, title)
        }
    } else {
        null
    }
    val toggleStateDesc = if (isCollapsible) {
        if (expanded) {
            stringResource(R.string.settings_panel_state_expanded)
        } else {
            stringResource(R.string.settings_panel_state_collapsed)
        }
    } else {
        null
    }
    val interactiveHeaderModifier = if (isCollapsible) {
        Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(
                role = Role.Button,
                onClickLabel = toggleLabel,
                sound = if (playToggleSound) {
                    if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                } else {
                    null
                },
                onClick = onToggleExpanded,
            )
            .semantics {
                stateDescription = toggleStateDesc.orEmpty()
            }
            .let { base ->
                if (collapseToggleTestTag != null) base.testTag(collapseToggleTestTag) else base
            }
    } else {
        Modifier
    }
    val effectiveTopStripHeight = topStripHeightOverride ?: style.topStripHeight
    if (effectiveTopStripHeight > 0.dp) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(effectiveTopStripHeight)
                .background(accentColor)
                .then(if (topStripTestTag != null) Modifier.testTag(topStripTestTag) else Modifier),
        )
    }
    val headerBgModifier = when {
        style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()
        style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)
        else -> Modifier
    }
    val headerRowArrangement = if (style.headerSpacing > 0.dp) {
        Arrangement.spacedBy(style.headerSpacing)
    } else {
        Arrangement.Start
    }
    val showSubtitleInHeader = !subtitle.isNullOrBlank() && (
        style.subtitlePlacement == PanelSubtitlePlacement.IN_HEADER ||
            (isCollapsible && !showDividerAndBelowSubtitle && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER)
        )
    val reportHeaderHeight = LocalPanelSpineHeaderHeightReporter.current
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(headerBgModifier)
            .then(
                if (reportHeaderHeight != null) {
                    Modifier.onSizeChanged { size -> reportHeaderHeight(size.height) }
                } else {
                    Modifier
                },
            ),
    ) {
        val effectiveFontScale = currentEffectiveFontScale()
        val useCompactTwoRowHeader = shouldUseCompactTwoRowPanelHeader(
            maxWidth = maxWidth,
            hasHeaderActions = headerActions != null,
            fontScale = effectiveFontScale,
        )
        val headerPrimaryContent: @Composable RowScope.(Boolean) -> Unit = { includeInlineActions ->
            if (leadingHeaderContent != null) {
                leadingHeaderContent()
            } else {
                PanelLeadingDecoration(
                    badge = style.leadingBadge,
                    accentColor = accentColor,
                )
            }
            val horizontalBleed = if (hasFocusableHeaderPadding) {
                AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING
            } else {
                0.dp
            }
            val hasLeadingHeaderControl = leadingHeaderContent != null || style.leadingBadge != PanelLeadingBadge.NONE
            val hasTrailingHeaderControl = onClose != null || isCollapsible || (includeInlineActions && headerActions != null)
            val startBleed = if (hasLeadingHeaderControl) {
                horizontalBleed.coerceAtMost(style.headerSpacing)
            } else {
                horizontalBleed
            }
            val endBleed = if (hasTrailingHeaderControl) {
                horizontalBleed.coerceAtMost(style.headerSpacing)
            } else {
                horizontalBleed
            }
            val effectiveTitleModifier = if (startBleed > 0.dp || endBleed > 0.dp) {
                Modifier
                    .bleedHeaderFocusPadding(startBleed = startBleed, endBleed = endBleed)
                    .then(titleModifier)
            } else {
                titleModifier
            }
            Column(modifier = Modifier.weight(1f)) {
                val formattedTitle = style.formatTitle(title)
                Text(
                    text = formattedTitle,
                    style = style.titleStyle,
                    color = style.titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (formattedTitle != title) effectiveTitleModifier.semantics { contentDescription = title } else effectiveTitleModifier,
                )
                if (showSubtitleInHeader) {
                    val rawSubtitle = subtitle.orEmpty()
                    val formattedSubtitle = style.formatSubtitle(rawSubtitle)
                    Text(
                        text = formattedSubtitle,
                        style = style.subtitleStyle,
                        color = style.headerSubtitleColor,
                        maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                        overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                        modifier = Modifier
                            .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                            .then(
                                if (formattedSubtitle != rawSubtitle) {
                                    Modifier.semantics { contentDescription = rawSubtitle }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
            if (includeInlineActions && headerActions != null) {
                ProvidePanelHeaderActionContrast(style) { headerActions() }
            }
            if (isCollapsible) {
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ChevronRight,
                    contentDescription = null,
                    tint = style.closeIconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onClose != null) {
                ToolPanelCloseButton(
                    onClose = onClose,
                    contentDescription = closeContentDescription,
                    closeStyle = style.closeStyle,
                    tint = style.closeIconTint,
                    iconSize = style.closeIconSize,
                    closeTestTag = closeTestTag,
                    playInteractionSound = playCloseSound,
                    closeEnabled = closeEnabled,
                )
            }
        }
        if (useCompactTwoRowHeader && headerActions != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(style.headerPadding),
                verticalArrangement = if (style.headerSpacing > 0.dp) {
                    Arrangement.spacedBy(style.headerSpacing)
                } else {
                    Arrangement.Top
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(interactiveHeaderModifier),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = headerRowArrangement,
                ) {
                    headerPrimaryContent(false)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (style.headerSpacing > 0.dp) {
                        Arrangement.spacedBy(style.headerSpacing, Alignment.End)
                    } else {
                        Arrangement.End
                    },
                    verticalArrangement = if (style.headerSpacing > 0.dp) {
                        Arrangement.spacedBy(style.headerSpacing)
                    } else {
                        Arrangement.Top
                    },
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ProvidePanelHeaderActionContrast(style) { headerActions() }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(interactiveHeaderModifier)
                    .padding(style.headerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = headerRowArrangement,
            ) {
                headerPrimaryContent(true)
            }
        }
    }
    if (showDividerAndBelowSubtitle) {
        PanelDividerRule(style)
        if (!subtitle.isNullOrBlank() && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
            val formattedSubtitle = style.formatSubtitle(subtitle)
            Text(
                text = formattedSubtitle,
                style = style.subtitleStyle,
                color = style.subtitleColor,
                modifier = Modifier
                    .padding(style.subtitleBelowPadding)
                    .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                    .then(if (formattedSubtitle != subtitle) Modifier.semantics { contentDescription = subtitle } else Modifier),
            )
        }
    }
}

/**
 * Compensates for [Modifier.linkpointFocusableHeader]'s horizontal inset padding inside
 * [PanelChromeHeader] so the title glyphs align flush with the header subtitle and keep full
 * horizontal budget on compact 2.0x font-scale viewports while the focus ring bleeds cleanly into
 * adjacent header margin/spacing.
 */
private fun Modifier.bleedHeaderFocusPadding(
    startBleed: Dp,
    endBleed: Dp,
): Modifier = layout { measurable, constraints ->
    val startPx = startBleed.roundToPx().coerceAtLeast(0)
    val endPx = endBleed.roundToPx().coerceAtLeast(0)
    val totalBleedPx = startPx + endPx
    val expandedConstraints = if (constraints.hasBoundedWidth && totalBleedPx > 0) {
        constraints.copy(
            maxWidth = constraints.maxWidth + totalBleedPx,
        )
    } else {
        constraints
    }
    val placeable = measurable.measure(expandedConstraints)
    val reportedWidth = (placeable.width - totalBleedPx)
        .coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(reportedWidth, placeable.height) {
        placeable.placeRelative(x = -startPx, y = 0)
    }
}

internal val PANEL_HEADER_COMPACT_BREAKPOINT: Dp = 380.dp

internal val PANEL_HEADER_LARGE_FONT_COMPACT_BREAKPOINT: Dp = 600.dp

internal const val PANEL_HEADER_COMPACT_FONT_SCALE_BREAKPOINT: Float = 1.5f

internal fun shouldUseCompactTwoRowPanelHeader(
    maxWidth: Dp,
    hasHeaderActions: Boolean,
    fontScale: Float = 1f,
): Boolean = hasHeaderActions && (
    maxWidth < PANEL_HEADER_COMPACT_BREAKPOINT ||
        (fontScale >= PANEL_HEADER_COMPACT_FONT_SCALE_BREAKPOINT && maxWidth < PANEL_HEADER_LARGE_FONT_COMPACT_BREAKPOINT)
    )

@Composable
fun ThemedToolPanelCollapseButton(
    collapsed: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    playInteractionSound: Boolean = true,
    expandContentDescription: String = stringResource(R.string.world_tool_dock_expand),
    collapseContentDescription: String = stringResource(R.string.world_tool_dock_collapse),
) {
    val performUiAudio = rememberUiAudioPerformer()
    val stateLabel = stringResource(
        if (collapsed) {
            R.string.a11y_state_collapsed
        } else {
            R.string.a11y_state_expanded
        },
    )
    ThemedIconButton(
        onClick = {
            if (playInteractionSound) {
                LinkpointUiAudio.performToggle(performUiAudio, collapsed)
            }
            onToggle()
        },
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag),
        playInteractionSound = false,
        stateDescription = stateLabel,
    ) {
        Icon(
            imageVector = if (collapsed) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
            contentDescription = if (collapsed) {
                expandContentDescription
            } else {
                collapseContentDescription
            },
        )
    }
}

/** Resolves the divider style for [ThemedSectionTitle] from [LookResolver.sectionTitleChromeFor]. */
internal fun sectionTitleDividerStyle(navChrome: NavChrome): ThemedDividerStyle? = when (LookResolver.sectionTitleChromeFor(navChrome).dividerKind) {
    SectionTitleDividerKind.DOUBLE_EDITORIAL -> ThemedDividerStyle.DOUBLE_EDITORIAL

    SectionTitleDividerKind.SINGLE -> ThemedDividerStyle.SINGLE

    SectionTitleDividerKind.ART_DECO_RULE,
    SectionTitleDividerKind.NONE,
    -> null
}

/** Theme-adapted section divider label inside tool panels and settings screens. */
@Composable
fun ThemedSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    fillMaxWidth: Boolean = false,
    colorOverride: Color? = null,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val sectionChrome = look.sectionTitleChrome
    val cs = MaterialTheme.colorScheme
    val titleColor = colorOverride ?: when (sectionChrome.titleColorRole) {
        SectionTitleColorRole.SECONDARY -> cs.secondary
        SectionTitleColorRole.PRIMARY -> cs.primary
    }
    val text = when (sectionChrome.typographyRole) {
        SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE -> title.lowercase()
        SectionTitleTypographyRole.LABEL_LARGE -> if (pack.uppercaseHeaders) title.uppercase() else title
    }
    val textStyle = when (sectionChrome.typographyRole) {
        SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE -> MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.Light,
            letterSpacing = pack.headerLetterSpacing.sp,
        )

        SectionTitleTypographyRole.LABEL_LARGE -> MaterialTheme.typography.labelLarge.copy(
            letterSpacing = pack.headerLetterSpacing.sp,
        )
    }
    val hasDivider = sectionChrome.dividerKind != SectionTitleDividerKind.NONE
    Column(
        modifier = modifier
            .then(
                when {
                    fillMaxWidth -> Modifier.fillMaxWidth()
                    hasDivider -> Modifier.width(IntrinsicSize.Max)
                    else -> Modifier
                },
            )
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            when (sectionChrome.leadingIndicator) {
                SectionTitleLeadingIndicator.LCARS_PILL_CAP -> {
                    val lcars = look.lcars
                    LcarsPillCap(
                        color = titleColor,
                        width = lcars.sectionCapWidth,
                        height = lcars.sectionCapHeight,
                        shape = lcars.pillShape,
                    )
                }

                SectionTitleLeadingIndicator.CIRCLE_DOT -> Box(
                    Modifier
                        .size(width = 8.dp, height = 8.dp)
                        .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                        .background(titleColor),
                )

                SectionTitleLeadingIndicator.STARGATE_CHEVRON -> Box(
                    Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .clip(ChamferedCornerShape(2.dp))
                        .background(titleColor),
                )

                SectionTitleLeadingIndicator.ART_DECO_DIAMOND -> Text(
                    text = "◆",
                    style = MaterialTheme.typography.labelSmall,
                    color = titleColor,
                    modifier = Modifier.clearAndSetSemantics {},
                )

                SectionTitleLeadingIndicator.TERMINAL_PROMPT -> Text(
                    text = ">",
                    style = MaterialTheme.typography.labelLarge.copy(
                        letterSpacing = pack.headerLetterSpacing.sp,
                    ),
                    color = titleColor,
                    modifier = Modifier.clearAndSetSemantics {},
                )

                SectionTitleLeadingIndicator.WINAMP_LED_DOT -> Box(
                    Modifier
                        .size(6.dp)
                        .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                        .background(titleColor),
                )

                SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL -> Box(
                    Modifier
                        .size(width = 4.dp, height = 16.dp)
                        .clip(look.badgeShape)
                        .background(titleColor)
                        .testTag("section_title_m3_expressive_pill"),
                )

                SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER -> Box(
                    Modifier
                        .size(width = 12.dp, height = 8.dp)
                        .clip(ChamferedCornerShape(2.dp))
                        .background(titleColor)
                        .clearAndSetSemantics {},
                )

                SectionTitleLeadingIndicator.METRO_BAR -> Box(
                    Modifier
                        .size(width = 3.dp, height = 20.dp)
                        .clip(RectangleShape)
                        .background(titleColor)
                        .testTag("section_title_metro_bar")
                        .clearAndSetSemantics {},
                )

                SectionTitleLeadingIndicator.NONE -> Unit
            }
            Text(
                text = text,
                style = textStyle,
                color = titleColor,
            )
        }
        when (sectionChrome.dividerKind) {
            SectionTitleDividerKind.ART_DECO_RULE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ArtDecoRuleHeaderDivider(
                    metallic = LocalLinkpoint.current.metallic,
                    fallbackAccent = titleColor,
                    showSteppedTicks = true,
                    surfaceBackground = cs.surface,
                )
            }

            SectionTitleDividerKind.DOUBLE_EDITORIAL -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(style = ThemedDividerStyle.DOUBLE_EDITORIAL)
            }

            SectionTitleDividerKind.SINGLE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(style = ThemedDividerStyle.SINGLE)
            }

            SectionTitleDividerKind.NONE -> Unit
        }
    }
}

/** Art Deco double-rule header banner with wide-tracked eyebrow and subtitle labels. */
@Composable
fun ThemedArtDecoRuleHeader(
    eyebrow: String,
    subtitle: String,
    headerLetterSpacing: Float,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val metallic = LocalLinkpoint.current.metallic
    val eyebrowTracking = headerLetterSpacing.sp
    Column(
        modifier = modifier
            .fillMaxWidth()
            .artDecoSteppedFrame(
                metallic = metallic,
                fallbackAccent = cs.primary,
                outerStrokeWidth = 1.dp,
                bracketStrokeWidth = 1.5.dp,
                stepOuterLength = 8.dp,
                stepInnerLength = 4.dp,
                stepInset = 2.5.dp,
                surfaceBackground = cs.surface,
            )
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ArtDecoRuleHeaderDivider(
            metallic = metallic,
            fallbackAccent = cs.primary,
            showSteppedTicks = true,
            surfaceBackground = cs.surface,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = eyebrow,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = eyebrowTracking),
                fontWeight = FontWeight.Bold,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = LocalLinkpointLook.current.densityTokens.listSpacing),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = eyebrowTracking),
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ArtDecoRuleHeaderDivider(
            metallic = metallic,
            fallbackAccent = cs.primary,
            showSteppedTicks = false,
            surfaceBackground = cs.surface,
        )
    }
}

/** A single proportional segment rendered inside [ThemedStackedTrack]. */
@Immutable
data class TrackSegment(
    val fraction: Float,
    val color: Color,
)

/**
 * Theme-adapted linear progress/meter track with a recessed [LinkpointColors.trackFill]
 * interior and a [ResolvedLook.controlBorderWidth] [LinkpointColors.trackOutline] border
 * (WCAG 2.2 SC 1.4.11, G209). Defaults to [ResolvedLook.progressTrackShape].
 *
 * Exposes determinate [ProgressBarRangeInfo] semantics in `0f..1f` by default (WCAG 2.2
 * SC 4.1.2, SC 1.3.1), with optional [contentDescription] and [stateDescription]. Set
 * [decorative] to `true` to suppress progress semantics on purely ornamental bars.
 */
@Composable
fun ThemedLinearTrack(
    progress: Float,
    modifier: Modifier = Modifier,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 6.dp,
    shape: Shape? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    decorative: Boolean = false,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val resolvedShape = shape ?: look.progressTrackShape
    val borderWidth = look.controlBorderWidth
    val clamped = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else height / 2
    val recessedWellBrush = if (isSkeuomorphBevel) {
        skeuomorphRecessedWellBrush(
            resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            ),
        )
    } else {
        null
    }
    val fillSheenBrush = if (isSkeuomorphBevel) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to lp.specularHighlight.copy(alpha = if (lp.isLight) 0.32f else 0.20f),
                0.5f to Color.Transparent,
                1.0f to cs.scrim.copy(alpha = if (lp.isLight) 0.14f else 0.22f),
            ),
        )
    } else {
        null
    }
    val semanticsModifier = if (decorative) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier.semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(current = clamped, range = 0f..1f)
            if (!contentDescription.isNullOrBlank()) {
                this.contentDescription = contentDescription
            }
            if (!stateDescription.isNullOrBlank()) {
                this.stateDescription = stateDescription
            }
        }
    }
    Box(
        modifier = modifier
            .then(semanticsModifier)
            .fillMaxWidth()
            .height(height)
            .clip(resolvedShape)
            .background(trackFillColor)
            .then(
                if (recessedWellBrush != null) {
                    Modifier
                        .background(recessedWellBrush)
                        .roundedTactileBevel(
                            cornerRadius = grooveCornerRadius,
                            raised = false,
                            drawRim = false,
                        )
                } else {
                    Modifier
                },
            )
            .themedBorder(color = borderColor, width = borderWidth, shape = resolvedShape),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = clamped)
                    .background(fillColor)
                    .then(
                        if (fillSheenBrush != null) {
                            Modifier.background(fillSheenBrush)
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

/**
 * Theme-adapted multi-segment stacked bar with a recessed [LinkpointColors.trackFill]
 * interior and a [ResolvedLook.controlBorderWidth] [LinkpointColors.trackOutline] border
 * (WCAG 2.2 SC 1.4.11, G209). Defaults to [ResolvedLook.progressTrackShape].
 */
@Composable
fun ThemedStackedTrack(
    segments: List<TrackSegment>,
    modifier: Modifier = Modifier,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 16.dp,
    shape: Shape? = null,
    minSegmentWidth: Dp = 3.dp,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val resolvedShape = shape ?: look.progressTrackShape
    val borderWidth = look.controlBorderWidth
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val grooveCornerRadius = if (resolvedShape == RectangleShape) 0.dp else height / 2
    val recessedWellBrush = if (isSkeuomorphBevel) {
        skeuomorphRecessedWellBrush(
            resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            ),
        )
    } else {
        null
    }
    val segmentSheenBrush = if (isSkeuomorphBevel) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to lp.specularHighlight.copy(alpha = if (lp.isLight) 0.32f else 0.20f),
                0.5f to Color.Transparent,
                1.0f to cs.scrim.copy(alpha = if (lp.isLight) 0.14f else 0.22f),
            ),
        )
    } else {
        null
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(resolvedShape)
            .background(trackFillColor)
            .then(
                if (recessedWellBrush != null) {
                    Modifier
                        .background(recessedWellBrush)
                        .roundedTactileBevel(
                            cornerRadius = grooveCornerRadius,
                            raised = false,
                            drawRim = false,
                        )
                } else {
                    Modifier
                },
            )
            .themedBorder(color = borderColor, width = borderWidth, shape = resolvedShape),
    ) {
        var cursorX = 0f
        val minNonZeroPx = minSegmentWidth.toPx()
        for (segment in segments) {
            if (segment.fraction <= 0f || cursorX >= size.width) continue
            val rawW = segment.fraction.coerceIn(0f, 1f) * size.width
            val w = maxOf(minNonZeroPx, rawW).coerceAtMost(size.width - cursorX)
            if (w > 0f) {
                drawRect(
                    color = segment.color,
                    topLeft = Offset(cursorX, 0f),
                    size = Size(w, size.height),
                )
                if (segmentSheenBrush != null) {
                    drawRect(
                        brush = segmentSheenBrush,
                        topLeft = Offset(cursorX, 0f),
                        size = Size(w, size.height),
                    )
                }
                cursorX += w
            }
        }
    }
}
