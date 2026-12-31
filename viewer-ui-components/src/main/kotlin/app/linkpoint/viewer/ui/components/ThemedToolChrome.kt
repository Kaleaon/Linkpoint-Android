package app.linkpoint.viewer.ui.components

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.ToolPanelLeadingBadge
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.LocalShellOverlayInsets

enum class PanelSpineStyle { NONE, LCARS_ELBOW, ART_DECO_RULE }

typealias PanelLeadingBadge = ToolPanelLeadingBadge

enum class PanelDividerStyle { NONE, SINGLE, DOUBLE_EDITORIAL, ART_DECO_RULE, STARGATE_TACTICAL_RULE }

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
    val divider = when {
        // BOTTOM_EDITORIAL (PressEditorialShell) gets the double editorial rule
        // explicitly, not only via HeadStyle.EDITORIAL fall-through.
        pack.navChrome == NavChrome.BOTTOM_EDITORIAL ||
            look.head == HeadStyle.EDITORIAL -> PanelDividerStyle.DOUBLE_EDITORIAL

        look.head == HeadStyle.RULE -> PanelDividerStyle.ART_DECO_RULE

        pack.navChrome == NavChrome.STARGATE_COMMAND -> PanelDividerStyle.STARGATE_TACTICAL_RULE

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

        pack.navChrome == NavChrome.ORBITAL_HUD -> clampFrostedHeaderTintAlpha(
            accentColor = accentColor,
            requestedAlpha = 0.10f,
            panelEnvelope = if (isOrbitalFrosted) orbitalPanelEnvelope else listOf(orbitalBaseSurface),
            isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(orbitalBaseSurface) >= 0.35),
            minTextContrast = resolved.textFloor,
        )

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

        HeadStyle.PIVOT -> typography.headlineSmall.copy(fontWeight = FontWeight.Light, letterSpacing = pack.headerLetterSpacing.sp)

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
    val titleColor = when {
        isOrbitalFrosted -> ColorContrast.ensureMinContrastAgainstAll(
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

        look.head == HeadStyle.TITLEBAR -> headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> if (isOrbitalFrosted) {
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
    val leadingBadgeColor = when {
        isOrbitalFrosted -> ColorContrast.ensureMinContrastAgainstAll(
            accentColor,
            orbitalHeaderEnvelope,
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
        outerPadding = if (pack.navChrome == NavChrome.WIN95_CLASSIC) 3.dp else 0.dp,
        topStripHeight = topStripHeight,
        spine = spine,
        leadingBadge = leadingBadge,
        leadingBadgeColor = leadingBadgeColor,
        headerBackground = headerBackground,
        useMacAquaPinstripeHeader = pack.navChrome == NavChrome.MAC_AQUA,
        headerPadding = resolved.overlayHeaderPadding.toPaddingValues(),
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

fun resolveToolPanelCloseIconTint(
    tint: Color,
    closeEnabled: Boolean,
    closeStyle: PanelCloseStyle,
    stateTokens: ThemedControlStateTokens,
    hostBackgroundColor: Color? = null,
): Color {
    if (closeEnabled) return tint
    val rawDisabled = tint.copy(alpha = stateTokens.disabledAlpha)
    if (closeStyle != PanelCloseStyle.ICON_BUTTON) return rawDisabled
    val hostBg = hostBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f) ?: return stateTokens.iconButtonDisabledContentColor
    val composited = ColorContrast.compositeOver(rawDisabled, hostBg)
    return ColorContrast.ensureMinContrast(
        fg = composited,
        bg = hostBg,
        minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
    )
}

@Composable
fun ToolPanelCloseButton(
    onClose: () -> Unit,
    contentDescription: String,
    closeStyle: PanelCloseStyle,
    tint: Color,
    iconSize: Dp?,
    closeTestTag: String? = null,
    playInteractionSound: Boolean = true,
    closeEnabled: Boolean = true,
    hostBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val effectiveTint = resolveToolPanelCloseIconTint(
        tint = tint,
        closeEnabled = closeEnabled,
        closeStyle = closeStyle,
        stateTokens = stateTokens,
        hostBackgroundColor = hostBackgroundColor,
    )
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

fun resolveRetroCloseBevelRaised(
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (isPressed) tokens.sunkenPolarity else tokens.raisedPolarity

val LocalEmbeddedInFloater = compositionLocalOf { false }

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint [LayoutPack]s and all Ktheme palettes without a single hardcoded color.
 */
@Composable
fun ThemedToolPanel(
    title: String,
    modifier: Modifier = Modifier,
    titleTestTag: String? = null,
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
    leadingHeaderContent: (@Composable () -> Unit)? = null,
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
    val resolvedCloseContentDescription = closeContentDescription ?: viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title)
    val effectiveEmbeddedInFloater = embeddedInFloater && !embeddedInSheet
    val effectiveShowBody = showBody && (!collapsible || expanded)
    val inheritedLargeType = LocalLargeTypeEnabled.current
    val inheritedDyslexiaMode = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current
    var readerLargeText by rememberSaveable(enableReaderTypographyToggle) {
        mutableStateOf(inheritedLargeType)
    }
    var readerDyslexiaMode by rememberSaveable(enableReaderTypographyToggle, inheritedDyslexiaMode) {
        mutableStateOf(inheritedDyslexiaMode)
    }
    val effectiveHeaderActions: (@Composable () -> Unit)? = if (enableReaderTypographyToggle) {
        {
            ReaderTypographyToggle(
                largeText = readerLargeText,
                onToggle = { readerLargeText = it },
                playInteractionSound = playToggleSound,
            )
            ReaderDyslexiaToggle(
                dyslexiaEnabled = readerDyslexiaMode,
                onToggle = { readerDyslexiaMode = it },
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
            if (effectiveEmbeddedInFloater) {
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
                    titleTestTag = titleTestTag,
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
                    leadingHeaderContent = leadingHeaderContent,
                    headerActions = effectiveHeaderActions,
                    topStripHeightOverride = if (embeddedInSheet) 0.dp else null,
                    topStripTestTag = "tool_panel_top_strip",
                    maxMeasure = maxMeasure,
                )
            }
        }
        val bodyInnerContent: @Composable (Boolean) -> Unit = { enableScroll ->
            val bodyScrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                    .fillMaxWidth()
                    .then(if (enableScroll) Modifier.verticalScroll(bodyScrollState) else Modifier)
                    .padding(bodyPaddingOverride ?: style.bodyPadding),
                verticalArrangement = Arrangement.spacedBy(bodySpacingOverride ?: style.bodySpacing),
            ) {
                CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
                    ReaderTypographyScopedBody(
                        enabled = enableReaderTypographyToggle,
                        largeText = readerLargeText,
                        dyslexiaReadingModeEnabled = readerDyslexiaMode,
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
                    if (style.divider == PanelDividerStyle.ART_DECO_RULE) {
                        val panelBg = if (style.containerColor.alpha > 0f) {
                            style.containerColor
                        } else {
                            cs.surfaceContainerLow
                        }
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("tool_panel_footer_divider"),
                            metallic = lp.metallic,
                            fallbackAccent = cs.primary,
                            showSteppedTicks = true,
                            surfaceBackground = panelBg,
                        )
                    } else {
                        ThemedHorizontalDivider(
                            modifier = Modifier.testTag("tool_panel_footer_divider"),
                            style = resolveToolChromeFooterDividerStyle(pack.navChrome),
                        )
                    }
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
        val unifiedScrollState = rememberScrollState()
        val currentMeasuredHeaderSlot by rememberUpdatedState(measuredHeaderSlot)
        val currentBodyInnerContent by rememberUpdatedState(bodyInnerContent)
        val currentMeasuredFooterSlot by rememberUpdatedState(measuredFooterSlot)
        val movableHeaderSlot = remember { movableContentOf { currentMeasuredHeaderSlot() } }
        val movableBodySlot = remember {
            movableContentOf<Boolean> { enableScroll ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    currentBodyInnerContent(enableScroll)
                }
            }
        }
        val movableFooterSlot = remember { movableContentOf { currentMeasuredFooterSlot?.invoke() } }
        val renderAdaptiveLayout: @Composable (Modifier, Boolean, Boolean) -> Unit = { layoutModifier, unifiedScroll, enableBoundedScroll ->
            if (collapsible) {
                Column(
                    modifier = layoutModifier
                        .then(if (unifiedScroll && fillHeight) Modifier.fillMaxHeight() else Modifier)
                        .then(if (unifiedScroll) Modifier.verticalScroll(unifiedScrollState) else Modifier),
                ) {
                    movableHeaderSlot()
                    if (!fillHeight) {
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
                            movableBodySlot(enableBoundedScroll)
                        }
                    } else if (effectiveShowBody) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (!unifiedScroll) Modifier.weight(1f) else Modifier),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            movableBodySlot(enableBoundedScroll)
                        }
                    }
                    if (hasFooter && measuredFooterSlot != null) {
                        movableFooterSlot()
                    }
                }
            } else {
                // Single persistent Layout across fillHeight and unified-scroll transitions avoids
                // reparenting LayoutNodes (which detaches FocusTargetNode) and never collapses to
                // 0dp inside unbounded scroll containers.
                Layout(
                    modifier = layoutModifier
                        .then(if (unifiedScroll && fillHeight) Modifier.fillMaxHeight() else Modifier)
                        .then(if (unifiedScroll) Modifier.verticalScroll(unifiedScrollState) else Modifier),
                    content = {
                        movableHeaderSlot()
                        if (effectiveShowBody) movableBodySlot(enableBoundedScroll)
                        if (hasFooter && measuredFooterSlot != null) movableFooterSlot()
                    },
                ) { measurables, constraints ->
                    val headerPlaceable = measurables[0].measure(
                        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                    )
                    val footerPlaceable = if (hasFooter) {
                        val footerMaxHeight = if (compactHeightScrollAdaptive) {
                            Constraints.Infinity
                        } else if (constraints.hasBoundedHeight) {
                            (constraints.maxHeight - headerPlaceable.height).coerceAtLeast(0)
                        } else {
                            Constraints.Infinity
                        }
                        measurables.getOrNull(2)?.measure(
                            constraints.copy(minHeight = 0, maxHeight = footerMaxHeight),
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
                    val bodyMinHeight = if (fillHeight && !unifiedScroll && constraints.hasBoundedHeight) bodyMaxHeight else 0
                    val bodyPlaceable = if (effectiveShowBody) {
                        measurables.getOrNull(1)?.measure(
                            constraints.copy(minHeight = bodyMinHeight, maxHeight = bodyMaxHeight),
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
                val rawUnpin = compactHeightScrollAdaptive && effectiveShowBody && constraints.hasBoundedHeight &&
                    (measuredHeaderHeightPx > 0 || effectiveFooterHeightPx > 0) &&
                    (constraints.maxHeight - measuredHeaderHeightPx - effectiveFooterHeightPx) < minBodyHeightPx
                val shouldUnpinChrome = rememberLatchedCompactScroll(rawUnpin, compactHeightScrollAdaptive && effectiveShowBody, 2)
                val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                val innerModifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides (inheritedUnifiedScroll || shouldUnpinChrome)) {
                    renderAdaptiveLayout(
                        innerModifier,
                        shouldUnpinChrome,
                        !shouldUnpinChrome && scrollableBody && constraints.hasBoundedHeight,
                    )
                }
            }
        } else {
            renderAdaptiveLayout(containerModifier, false, false)
        }
    }

    if (effectiveEmbeddedInFloater) {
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
        val decorationKind = resolveChromeSurfaceDecorationKind(pack, glassEnabled = glassEnabled, highContrast = resolvedLook.highContrast)
        HingeSafeModalFrame(paneContentAlignment = Alignment.TopCenter, fillWindowWhenUnconstrained = false, paneTestTag = "hinge_safe_tool_panel_pane") {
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
                val contentCs = MaterialTheme.colorScheme
                CompositionLocalProvider(
                    LocalTonalContainerTier provides resolveTonalSurfaceTier(resolvedLook.panelSurface, contentCs, LocalTonalContainerTier.current),
                    LocalAeroGlossHost provides (decorationKind == ChromeSurfaceDecorationKind.GLOSS),
                ) {
                    FrostedBackdropScope(
                        active = decorationKind == ChromeSurfaceDecorationKind.FROSTED,
                        containerTint = contentCs.surfaceContainerHigh,
                        rawContentColor = style.bodyContentColor.takeIf { it != Color.Unspecified } ?: contentCs.onSurface,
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
    }
}

@SuppressLint("ModifierParameter")
@Composable
fun PanelChromeHeader(
    title: String,
    style: PanelChromeStyle,
    accentColor: Color,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    hasFocusableHeaderPadding: Boolean = false,
    titleTestTag: String? = null,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    closeContentDescription: String = viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title),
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
    maxMeasure: Dp? = null,
) {
    val isCollapsible = collapsible && onToggleExpanded != null
    val toggleLabel = if (isCollapsible) {
        stringResource(if (expanded) ViewerResourceBridge.stringResByName("settings_panel_collapse_cd", "Collapse %1\$s") else ViewerResourceBridge.stringResByName("settings_panel_expand_cd", "Expand %1\$s"), title)
    } else {
        null
    }
    val toggleStateDesc = if (isCollapsible) {
        stringResource(if (expanded) ViewerResourceBridge.stringResByName("settings_panel_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("settings_panel_state_collapsed", "Collapsed"))
    } else {
        null
    }
    val interactiveHeaderModifier = if (isCollapsible) {
        val headerInteractionSource = remember { MutableInteractionSource() }
        val headerShape = LocalLinkpointLook.current.tileShape
        val toggleSound = when {
            !playToggleSound -> null
            !expanded -> UiInteractionSound.TOGGLE_ON
            else -> UiInteractionSound.TOGGLE_OFF
        }
        Modifier
            .defaultMinSize(minHeight = 48.dp)
            .linkpointFocusRingIndicator(headerInteractionSource, shape = headerShape)
            .themedInteractiveState(interactionSource = headerInteractionSource, shape = headerShape)
            .audioClickable(
                interactionSource = headerInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = toggleLabel,
                sound = toggleSound,
                onClick = onToggleExpanded,
            )
            .semantics { stateDescription = toggleStateDesc.orEmpty() }
            .let { base -> if (collapseToggleTestTag != null) base.testTag(collapseToggleTestTag) else base }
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
    val clampedMaxMeasure = maxMeasure?.takeIf { it != Dp.Unspecified && it > 0.dp }
    val measureModifier = clampedMaxMeasure?.let { Modifier.widthIn(max = it) } ?: Modifier
    val reportHeaderHeight = LocalPanelSpineHeaderHeightReporter.current
    if (reportHeaderHeight != null) {
        DisposableEffect(reportHeaderHeight) {
            onDispose {
                reportHeaderHeight(0)
            }
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(headerBgModifier)
            .then(if (reportHeaderHeight != null) Modifier.onSizeChanged { reportHeaderHeight(it.height) } else Modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        val effectiveFontScale = currentEffectiveFontScale()
        val effectiveHeaderWidth = clampedMaxMeasure?.let { maxWidth.coerceAtMost(it) } ?: maxWidth
        val useCompactTwoRowHeader = shouldUseCompactTwoRowPanelHeader(
            maxWidth = effectiveHeaderWidth,
            hasHeaderActions = headerActions != null,
            fontScale = effectiveFontScale,
        )
        val headerPrimaryContent: @Composable RowScope.(Boolean) -> Unit = { includeInlineActions ->
            if (leadingHeaderContent != null) {
                CompositionLocalProvider(LocalContentColor provides style.titleColor) {
                    leadingHeaderContent()
                }
            } else {
                PanelLeadingDecoration(
                    badge = style.leadingBadge,
                    accentColor = style.leadingBadgeColor,
                )
            }
            val horizontalBleed = if (hasFocusableHeaderPadding) AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING else 0.dp
            val hasLeadingHeaderControl = leadingHeaderContent != null || style.leadingBadge != PanelLeadingBadge.NONE
            val hasTrailingHeaderControl = onClose != null || isCollapsible || (includeInlineActions && headerActions != null)
            val startBleed = if (hasLeadingHeaderControl) horizontalBleed.coerceAtMost(style.headerSpacing) else horizontalBleed
            val endBleed = if (hasTrailingHeaderControl) horizontalBleed.coerceAtMost(style.headerSpacing) else horizontalBleed
            val effectiveTitleModifier = if (startBleed > 0.dp || endBleed > 0.dp) {
                Modifier
                    .bleedHeaderFocusPadding(startBleed = startBleed, endBleed = endBleed)
                    .then(titleModifier)
            } else {
                titleModifier
            }
            Column(modifier = Modifier.weight(1f)) {
                val formattedTitle = style.formatTitle(title)
                val taggedTitleModifier = if (titleTestTag != null) {
                    effectiveTitleModifier.testTag(titleTestTag)
                } else {
                    effectiveTitleModifier
                }
                Text(
                    text = formattedTitle,
                    style = style.titleStyle,
                    color = style.titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (formattedTitle != title) taggedTitleModifier.semantics { contentDescription = title } else taggedTitleModifier,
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
                    hostBackgroundColor = style.headerBackground.takeIf { !style.useMacAquaPinstripeHeader },
                )
            }
        }
        if (useCompactTwoRowHeader && headerActions != null) {
            Column(
                modifier = measureModifier.fillMaxWidth().testTag("tool_panel_chrome_header_content").padding(style.headerPadding),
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
            Box(
                modifier = measureModifier
                    .fillMaxWidth()
                    .testTag("tool_panel_chrome_header_content"),
            ) {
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
    }
    if (showDividerAndBelowSubtitle) {
        PanelDividerRule(style)
        if (!subtitle.isNullOrBlank() && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
            val formattedSubtitle = style.formatSubtitle(subtitle)
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Text(
                    text = formattedSubtitle,
                    style = style.subtitleStyle,
                    color = style.subtitleColor,
                    modifier = measureModifier
                        .fillMaxWidth()
                        .padding(style.subtitleBelowPadding)
                        .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                        .then(if (formattedSubtitle != subtitle) Modifier.semantics { contentDescription = subtitle } else Modifier),
                )
            }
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

val PANEL_HEADER_COMPACT_BREAKPOINT: Dp = 380.dp

val PANEL_HEADER_LARGE_FONT_COMPACT_BREAKPOINT: Dp = 600.dp

const val PANEL_HEADER_COMPACT_FONT_SCALE_BREAKPOINT: Float = 1.5f

fun shouldUseCompactTwoRowPanelHeader(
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
    expandContentDescription: String = viewerStringResource("world_tool_dock_expand", "Expand tool panel"),
    collapseContentDescription: String = viewerStringResource("world_tool_dock_collapse", "Collapse tool panel"),
) {
    val performUiAudio = rememberUiAudioPerformer()
    val stateLabel = stringResource(
        if (collapsed) {
            ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")
        } else {
            ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")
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

/**
 * Shared decorative leading indicator renderer for [ThemedSectionTitle] and [ThemedAccordionSection].
 *
 * Preserves existing test tags (`section_title_metro_bar`, `section_title_m3_expressive_pill`,
 * or caller-supplied [testTag] such as `themed_accordion_lcars_pill_cap`) while excluding all
 * decorative chrome from TalkBack via `clearAndSetSemantics {}`.
 */
@Composable
fun SectionTitleLeadingIndicatorChrome(
    indicator: SectionTitleLeadingIndicator,
    color: Color,
    look: ResolvedLook = LocalLinkpointLook.current,
    headerLetterSpacing: Float = look.headerLetterSpacing,
    testTag: String? = null,
) {
    val resolvedTag = testTag ?: when (indicator) {
        SectionTitleLeadingIndicator.STARGATE_CHEVRON -> "section_title_stargate_chevron"
        SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL -> "section_title_m3_expressive_pill"
        SectionTitleLeadingIndicator.METRO_BAR -> "section_title_metro_bar"
        else -> null
    }
    val decorativeModifier = if (resolvedTag != null) {
        Modifier.testTag(resolvedTag).clearAndSetSemantics {}
    } else {
        Modifier.clearAndSetSemantics {}
    }
    when (indicator) {
        SectionTitleLeadingIndicator.LCARS_PILL_CAP -> {
            val lcars = look.lcars
            LcarsPillCap(
                color = color,
                width = lcars.sectionCapWidth,
                height = lcars.sectionCapHeight,
                shape = lcars.pillShape,
                modifier = decorativeModifier,
            )
        }

        SectionTitleLeadingIndicator.CIRCLE_DOT -> Box(
            Modifier
                .size(width = 8.dp, height = 8.dp)
                .clip(look.hudStatusIndicatorShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.STARGATE_CHEVRON -> StargateChevronBadge(
            accentColor = color,
            surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surface,
            highContrast = LocalHighContrastEnabled.current || look.highContrast,
            testTag = resolvedTag,
        )

        SectionTitleLeadingIndicator.ART_DECO_DIAMOND -> Text(
            text = "◆",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = decorativeModifier,
        )

        SectionTitleLeadingIndicator.TERMINAL_PROMPT -> Text(
            text = ">",
            style = MaterialTheme.typography.labelLarge.copy(
                letterSpacing = headerLetterSpacing.sp,
            ),
            color = color,
            modifier = decorativeModifier,
        )

        SectionTitleLeadingIndicator.WINAMP_LED_DOT -> Box(
            Modifier
                .size(6.dp)
                .clip(look.hudStatusIndicatorShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL -> Box(
            Modifier
                .size(width = 4.dp, height = 16.dp)
                .clip(look.badgeShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER -> Box(
            Modifier
                .size(width = 12.dp, height = 8.dp)
                .clip(ChamferedCornerShape(2.dp))
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.METRO_BAR -> Box(
            Modifier
                .size(width = 3.dp, height = 20.dp)
                .clip(RectangleShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.NONE -> Unit
    }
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
    val titleColor = colorOverride ?: resolveSectionTitleColor(
        role = sectionChrome.titleColorRole,
        colorScheme = cs,
    )
    val presentation = resolveSectionTitlePresentation(
        title = title,
        sectionChrome = sectionChrome,
        headerLetterSpacing = pack.headerLetterSpacing,
        uppercaseHeaders = pack.uppercaseHeaders,
        defaultStyle = MaterialTheme.typography.labelLarge,
        metroStyle = MaterialTheme.typography.titleMedium,
    )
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
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            SectionTitleLeadingIndicatorChrome(
                indicator = sectionChrome.leadingIndicator,
                color = titleColor,
                look = look,
                headerLetterSpacing = pack.headerLetterSpacing,
            )
            Text(
                text = presentation.text,
                style = presentation.textStyle,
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
                    surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: cs.surface,
                )
            }

            SectionTitleDividerKind.STARGATE_TACTICAL_RULE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                StargateTacticalRuleDivider(
                    modifier = Modifier.testTag("section_title_stargate_tactical_rule_divider"),
                    accentColor = titleColor,
                    surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: cs.surface,
                    highContrast = LocalHighContrastEnabled.current || look.highContrast,
                )
            }

            SectionTitleDividerKind.DOUBLE_EDITORIAL -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(modifier = Modifier.testTag("section_title_double_editorial_divider"), style = ThemedDividerStyle.DOUBLE_EDITORIAL)
            }

            SectionTitleDividerKind.SINGLE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(modifier = Modifier.testTag("section_title_single_divider"), style = ThemedDividerStyle.SINGLE)
            }

            SectionTitleDividerKind.NONE -> Unit
        }
    }
}

/**
 * Width-aware section header row pairing a [ThemedSectionTitle] with an optional [trailingAction].
 *
 * Keeps the title and trailing action on a single space-between row whenever both fit within the
 * available width plus [horizontalSpacing], and cleanly wraps [trailingAction] onto a second row
 * below the full-width title on narrow phones or large font scales so headings never wrap mid-word.
 */
@Composable
fun ThemedSectionHeaderRow(
    title: String,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    titleColorOverride: Color? = null,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    ThemedSectionHeaderRow(
        titleContent = {
            ThemedSectionTitle(
                title = title,
                modifier = titleModifier,
                colorOverride = titleColorOverride,
            )
        },
        modifier = modifier,
        horizontalSpacing = horizontalSpacing,
        verticalSpacing = verticalSpacing,
        trailingAction = trailingAction,
    )
}

/**
 * Width-aware header row pairing custom [titleContent] with an optional [trailingAction].
 *
 * Places both slots on a single vertically centered space-between row when they fit within the
 * available width plus [horizontalSpacing], and stacks [trailingAction] below [titleContent]
 * separated by [verticalSpacing] when they would otherwise crowd or wrap mid-word.
 */
@Composable
fun ThemedSectionHeaderRow(
    titleContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Box(contentAlignment = Alignment.CenterStart) {
                titleContent()
            }
            if (trailingAction != null) {
                Box(contentAlignment = Alignment.CenterEnd) {
                    trailingAction()
                }
            }
        },
    ) { measurables, constraints ->
        val hSpacingPx = horizontalSpacing.roundToPx().coerceAtLeast(0)
        val vSpacingPx = verticalSpacing.roundToPx().coerceAtLeast(0)
        val availableWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth.coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val childMaxHeight = if (constraints.hasBoundedHeight) {
            constraints.maxHeight.coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val childConstraints = Constraints(
            minWidth = 0,
            maxWidth = availableWidth,
            minHeight = 0,
            maxHeight = childMaxHeight,
        )

        val titlePlaceable = measurables.getOrNull(0)?.measure(childConstraints)
        val actionPlaceable = measurables.getOrNull(1)?.measure(childConstraints)

        val titleWidth = titlePlaceable?.width ?: 0
        val titleHeight = titlePlaceable?.height ?: 0
        val actionWidth = actionPlaceable?.width ?: 0
        val actionHeight = actionPlaceable?.height ?: 0

        val stackActionBelow = constraints.hasBoundedWidth &&
            titlePlaceable != null &&
            actionPlaceable != null &&
            titleWidth + hSpacingPx + actionWidth > availableWidth

        val intrinsicWidth = when {
            titlePlaceable == null -> actionWidth
            actionPlaceable == null -> titleWidth
            stackActionBelow -> maxOf(titleWidth, actionWidth)
            else -> titleWidth + hSpacingPx + actionWidth
        }
        val layoutWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        } else {
            intrinsicWidth.coerceAtLeast(constraints.minWidth)
        }

        val desiredHeight = if (stackActionBelow) {
            titleHeight + vSpacingPx + actionHeight
        } else {
            maxOf(titleHeight, actionHeight)
        }
        val layoutHeight = desiredHeight.coerceIn(
            constraints.minHeight,
            constraints.maxHeight.coerceAtLeast(constraints.minHeight),
        )

        layout(layoutWidth, layoutHeight) {
            if (stackActionBelow) {
                titlePlaceable.placeRelative(0, 0)
                actionPlaceable.placeRelative(0, (titleHeight + vSpacingPx).coerceAtLeast(0))
            } else {
                if (titlePlaceable != null) {
                    val titleY = ((layoutHeight - titleHeight) / 2).coerceAtLeast(0)
                    titlePlaceable.placeRelative(0, titleY)
                }
                if (actionPlaceable != null) {
                    val actionX = (layoutWidth - actionWidth).coerceAtLeast(0)
                    val actionY = ((layoutHeight - actionHeight) / 2).coerceAtLeast(0)
                    actionPlaceable.placeRelative(actionX, actionY)
                }
            }
        }
    }
}
