package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ScreenHeaderDividerStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.ToolPanelLeadingBadge

enum class PanelSpineStyle { NONE, LCARS_ELBOW, ART_DECO_RULE }

typealias PanelLeadingBadge = ToolPanelLeadingBadge

enum class PanelDividerStyle { NONE, SINGLE, DOUBLE_EDITORIAL, ART_DECO_RULE, STARGATE_TACTICAL_RULE, PIP_BOY_TELEMETRY_RULE }

enum class PanelSubtitlePlacement { IN_HEADER, BELOW_HEADER }

enum class PanelCloseStyle { ICON_BUTTON, BEVELED_SQUARE }

data class ChromeElevation(
    val tonal: Dp,
    val shadow: Dp,
)

/**
 * Resolves surface tonal and drop-shadow elevation from a canonical [ShadowPolicy]:
 * - [ShadowPolicy.NONE]: flat chrome with zero tonal/drop shadow.
 * - [ShadowPolicy.BEVEL]: zero tonal tint and zero Material drop shadow, relying on the crisp 3D bevel frame.
 * - [ShadowPolicy.ELEVATED]: layered tonal and drop-shadow elevation.
 */
fun chromeElevationFor(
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
data class PanelChromeStyle(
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
    val leadingBadgeColor: Color,
    val headerBackground: Color = Color.Transparent,
    val headerGradientEnd: Color? = null,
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

fun resolveLookOrDefault(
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

fun panelChromeStyle(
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
        resolved.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> PanelSpineStyle.NONE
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
    val divider = when (LookResolver.resolveHeadStyleDivider(pack)) {
        ScreenHeaderDividerStyle.DOUBLE_EDITORIAL -> PanelDividerStyle.DOUBLE_EDITORIAL
        ScreenHeaderDividerStyle.ART_DECO_RULE -> PanelDividerStyle.ART_DECO_RULE
        ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE -> PanelDividerStyle.STARGATE_TACTICAL_RULE
        ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE -> PanelDividerStyle.PIP_BOY_TELEMETRY_RULE
        ScreenHeaderDividerStyle.NONE -> PanelDividerStyle.NONE
        ScreenHeaderDividerStyle.SINGLE -> PanelDividerStyle.SINGLE
    }
    val subtitlePlacement = when {
        look.card == CardStyle.CAP || pack.navChrome == NavChrome.WINAMP_CLASSIC -> PanelSubtitlePlacement.BELOW_HEADER
        chromeProfile == ChromeProfile.TERMINAL_CRT -> PanelSubtitlePlacement.BELOW_HEADER
        else -> PanelSubtitlePlacement.IN_HEADER
    }
    val isOrbitalFrosted = pack.navChrome == NavChrome.ORBITAL_HUD &&
        resolved.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val orbitalBaseSurface = if (isOrbitalFrosted) {
        colorScheme.surfaceContainerHigh
    } else {
        resolved.panelSurface.copy(alpha = 1f)
    }
    val orbitalPanelEnvelope = if (isOrbitalFrosted) {
        frostedPanelCompositeEnvelope(
            baseSurface = orbitalBaseSurface,
            colorScheme = colorScheme,
            extra = extra,
            minTextContrast = resolved.textFloor,
        )
    } else {
        emptyList()
    }
    val isPspFrosted = pack.navChrome == NavChrome.PSP_XMB &&
        resolved.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        !resolved.highContrast
    val pspBaseSurface = if (isPspFrosted) {
        colorScheme.surfaceContainerLow
    } else {
        resolved.panelSurface.copy(alpha = 1f)
    }
    val pspPanelEnvelope = if (isPspFrosted) {
        frostedPanelCompositeEnvelope(
            baseSurface = pspBaseSurface,
            colorScheme = colorScheme,
            extra = extra,
            minTextContrast = resolved.textFloor,
        )
    } else {
        emptyList()
    }
    val win95TitlebarGradient = if (pack.navChrome == NavChrome.WIN95_CLASSIC) {
        resolveWin95TitlebarGradientColors(
            colorScheme = colorScheme,
            highContrast = resolved.highContrast,
            startColor = accentColor,
            preferredContent = headerFg,
        )
    } else {
        null
    }
    val headerBackground = when {
        win95TitlebarGradient != null -> win95TitlebarGradient.start

        (look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER) ||
            look.head == HeadStyle.TITLEBAR -> accentColor

        look.card == CardStyle.CHAMFER -> if (resolved.highContrast) {
            Color.Transparent
        } else {
            accentColor.copy(alpha = 0.14f)
        }

        chromeProfile == ChromeProfile.TERMINAL_CRT -> if (resolved.highContrast) {
            Color.Transparent
        } else {
            accentColor.copy(alpha = 0.14f)
        }

        pack.navChrome == NavChrome.WINAMP_CLASSIC -> colorScheme.surfaceContainerHighest

        pack.navChrome == NavChrome.ORBITAL_HUD -> clampFrostedHeaderTintAlpha(
            accentColor = accentColor,
            requestedAlpha = 0.10f,
            panelEnvelope = if (isOrbitalFrosted) orbitalPanelEnvelope else listOf(orbitalBaseSurface),
            isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(orbitalBaseSurface) >= 0.35),
            minTextContrast = resolved.textFloor,
        )

        pack.navChrome == NavChrome.PSP_XMB -> if (resolved.highContrast || !isPspFrosted) {
            colorScheme.surfaceContainerLow
        } else {
            val pspIsLight = extra?.isLight ?: ColorContrast.isLightSurface(pspBaseSurface)
            val specularColor = extra?.specularHighlight ?: if (pspIsLight) colorScheme.surfaceBright else colorScheme.onSurface
            clampFrostedHeaderTintAlpha(
                accentColor = specularColor,
                requestedAlpha = 0.10f,
                panelEnvelope = pspPanelEnvelope,
                isLight = pspIsLight,
                minTextContrast = resolved.textFloor,
            )
        }

        else -> Color.Transparent
    }
    val titleStyle = LookResolver.resolveHeadStyleTitleTypography(
        layout = pack,
        typography = typography,
        lcarsSweepTitleLetterSpacing = resolved.lcars.sweepTitleLetterSpacing,
    )
    val subtitleStyle = LookResolver.resolveHeadStyleSubtitleTypography(
        layout = pack,
        typography = typography,
        useEditorialMastheadStyle = true,
        lcarsSubtitleLetterSpacing = resolved.lcars.headerTitleLetterSpacing,
    )
    val titleCasing = LookResolver.resolveHeadStyleTitleCasing(pack)
    val formatTitle: (String) -> String = { s -> titleCasing.format(s) }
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
        ColorContrast.compositeOver(headerBackground, orbitalBaseSurface)
    } else {
        ColorContrast.blend(orbitalBaseSurface, accentColor, 0.10f)
    }
    val orbitalHeaderEnvelope = if (isOrbitalFrosted) {
        listOf(orbitalHeaderBg) + orbitalPanelEnvelope + orbitalPanelEnvelope.map { bg ->
            ColorContrast.compositeOver(headerBackground, bg)
        }
    } else {
        emptyList()
    }
    val pspHeaderBg = if (pack.navChrome == NavChrome.PSP_XMB) {
        if (headerBackground.alpha < 1f) {
            ColorContrast.compositeOver(headerBackground, pspBaseSurface)
        } else {
            headerBackground
        }
    } else {
        pspBaseSurface
    }
    val pspHeaderEnvelope = if (isPspFrosted) {
        listOf(pspHeaderBg) + pspPanelEnvelope + pspPanelEnvelope.map { bg ->
            ColorContrast.compositeOver(headerBackground, bg)
        }
    } else {
        emptyList()
    }
    val translucentHeaderEnvelope = if (
        (look.card == CardStyle.CHAMFER || look.card == CardStyle.RULE || chromeProfile == ChromeProfile.TERMINAL_CRT) &&
        containerColor.alpha < 1f &&
        headerBackground.alpha < 1f
    ) {
        val panelOverBlack = ColorContrast.compositeOver(containerColor, ColorContrast.BLACK)
        val panelOverWhite = ColorContrast.compositeOver(containerColor, ColorContrast.WHITE)
        listOf(
            effectiveHeaderBackground,
            ColorContrast.compositeOver(headerBackground, panelOverBlack),
            ColorContrast.compositeOver(headerBackground, panelOverWhite),
        )
    } else {
        emptyList()
    }
    val titleColor = when {
        win95TitlebarGradient != null -> win95TitlebarGradient.content

        isOrbitalFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            headerFg,
            orbitalHeaderEnvelope,
            resolved.textFloor,
        )

        translucentHeaderEnvelope.isNotEmpty() -> ColorContrast.ensureMinContrastAgainstAll(
            headerFg,
            translucentHeaderEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            headerFg,
            orbitalHeaderBg,
            resolved.textFloor,
        )

        isPspFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            headerFg,
            pspHeaderEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.PSP_XMB -> ColorContrast.ensureMinContrast(
            headerFg,
            pspHeaderBg,
            resolved.textFloor,
        )

        else -> headerFg
    }
    val bodyContentColor = when {
        isOrbitalFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            listOf(orbitalBaseSurface) + orbitalPanelEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            orbitalBaseSurface,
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

        look.head == HeadStyle.TITLEBAR -> win95TitlebarGradient?.content ?: headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> if (isOrbitalFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                accentColor,
                orbitalHeaderEnvelope,
                resolved.textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(accentColor, orbitalHeaderBg, resolved.textFloor)
        }

        isPspFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurfaceVariant,
            pspHeaderEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.PSP_XMB -> ColorContrast.ensureMinContrast(
            colorScheme.onSurfaceVariant,
            pspHeaderBg,
            resolved.textFloor,
        )

        else -> colorScheme.onSurfaceVariant
    }
    val headerSubtitleColor = when {
        look.card == CardStyle.CAP -> ColorContrast.ensureMinContrast(
            headerFg,
            effectiveHeaderBackground,
            resolved.textFloor,
        )

        translucentHeaderEnvelope.isNotEmpty() -> ColorContrast.ensureMinContrastAgainstAll(
            subtitleColor,
            translucentHeaderEnvelope,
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

        translucentHeaderEnvelope.isNotEmpty() -> {
            val baseTint = if (look.card == CardStyle.CHAMFER || chromeProfile == ChromeProfile.TERMINAL_CRT) {
                headerFg
            } else {
                colorScheme.onSurfaceVariant
            }
            ColorContrast.ensureMinContrastAgainstAll(
                baseTint,
                translucentHeaderEnvelope,
                resolved.textFloor,
            )
        }

        look.head == HeadStyle.SWEEP || look.head == HeadStyle.TITLEBAR ||
            chromeProfile == ChromeProfile.TERMINAL_CRT ||
            look.card == CardStyle.FLAT || look.head == HeadStyle.EDITORIAL -> headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> subtitleColor

        isPspFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurfaceVariant,
            pspHeaderEnvelope,
            resolved.textFloor,
        )

        pack.navChrome == NavChrome.PSP_XMB -> ColorContrast.ensureMinContrast(
            colorScheme.onSurfaceVariant,
            pspHeaderBg,
            resolved.textFloor,
        )

        else -> colorScheme.onSurfaceVariant
    }
    val leadingBadgeColor = when {
        isOrbitalFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            accentColor,
            orbitalHeaderEnvelope,
            resolved.chromeFloor,
        )

        translucentHeaderEnvelope.isNotEmpty() -> ColorContrast.ensureMinContrastAgainstAll(
            accentColor,
            translucentHeaderEnvelope,
            resolved.chromeFloor,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            accentColor,
            orbitalHeaderBg,
            resolved.chromeFloor,
        )

        else -> accentColor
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
        outerPadding = resolveSharpBevelFrameInset(look = resolved, layout = pack),
        topStripHeight = topStripHeight,
        spine = spine,
        leadingBadge = leadingBadge,
        leadingBadgeColor = leadingBadgeColor,
        headerBackground = headerBackground,
        headerGradientEnd = win95TitlebarGradient?.end,
        useMacAquaPinstripeHeader = pack.navChrome == NavChrome.MAC_AQUA,
        headerPadding = resolved.overlayHeaderPadding.toPaddingValues(),
        headerSpacing = if (leadingBadge != PanelLeadingBadge.NONE || pack.navChrome == NavChrome.WIN95_CLASSIC) 8.dp else 0.dp,
        titleStyle = titleStyle,
        titleColor = titleColor,
        formatTitle = formatTitle,
        subtitlePlacement = subtitlePlacement,
        subtitleStyle = subtitleStyle,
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
    ).withMacAquaChromeColors(
        navChrome = pack.navChrome,
        resolved = resolved,
        colorScheme = colorScheme,
        effectivePanelSurface = effectivePanelSurface,
        isBeveled = isBeveled,
        glassEnabled = glassEnabled,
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

fun frostedPanelCompositeEnvelope(
    baseSurface: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    isLightOverride: Boolean? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): List<Color> {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val themeIsLight = extra?.isLight ?: ColorContrast.isLightSurface(opaqueBase)
    val polarity = resolveLiquidGlassPolarity(
        resolvedBaseColor = baseSurface,
        isLightOverride = isLightOverride,
        themeIsLight = themeIsLight,
        themeSpecularHighlight = extra?.specularHighlight,
        onSurface = colorScheme.onSurface,
    )
    val isLight = polarity.isLight
    val highlight = polarity.highlight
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
