package app.linkpoint.viewer.ui.components

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.HudChipBorderColorRole
import app.linkpoint.viewer.theme.HudChipInactiveColorRole
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.MetallicVariant
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SectionTitleColorRole
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.SectionTitleTypographyRole
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.ToolPanelLeadingBadge
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

private fun preferredAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): Color = when {
    accent == colorScheme.primary -> colorScheme.onPrimary
    accent == colorScheme.secondary -> colorScheme.onSecondary
    accent == colorScheme.tertiary -> colorScheme.onTertiary
    accent == colorScheme.error -> colorScheme.onError
    extra != null && accent == extra.ok -> extra.onOk
    extra != null && accent == extra.warn -> extra.onWarn
    extra != null && accent == extra.info -> extra.onInfo
    extra != null && accent == extra.badge -> extra.onBadge
    else -> colorScheme.onPrimary
}

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) foreground color on top of an active [accent] fill
 * (shared by [ThemedHudChip] and [ThemedToolPanel] sweep headers), preferring the matched
 * semantic on-colour for both Material [ColorScheme] and [LinkpointColors] accent slots.
 */
internal fun activeAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.bestOnColor(
    container = accent,
    preferred = preferredAccentForeground(accent, colorScheme, extra),
    alternate = colorScheme.onSurface,
    minRatio = minRatio,
)

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) foreground color on top of a Frutiger Aero glossed [accent]
 * fill against both the raw [accent] and [ColorContrast.aeroGlossCompositedSurface].
 */
internal fun activeGlossedAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.bestOnGlossedColor(
    base = accent,
    highlight = ColorContrast.specularHighlightFor(colorScheme, extra),
    preferred = preferredAccentForeground(accent, colorScheme, extra),
    alternate = colorScheme.onSurface,
    minRatio = minRatio,
)

/**
 * Computes the header title/icon foreground and effective header container background for
 * [ThemedToolPanel] across all [NavChrome] layout packs by delegating to [LookResolver.headerColorsFor].
 */
internal fun panelHeaderColors(
    navChrome: NavChrome,
    accentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Pair<Color, Color> {
    val pack = LayoutPacks.ALL.firstOrNull { it.navChrome == navChrome } ?: LayoutPacks.DEFAULT
    return LookResolver.headerColorsFor(pack, accentColor, colorScheme, extra, highContrast = highContrast)
}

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
 * - [ShadowPolicy.BEVEL]: zero tonal tint with a crisp offset shadow paired with a raised 3D bevel frame.
 * - [ShadowPolicy.ELEVATED]: layered tonal and drop-shadow elevation.
 */
internal fun chromeElevationFor(
    shadowPolicy: ShadowPolicy,
    elevatedShadow: Dp,
    bevelShadow: Dp,
    isTransparentSurface: Boolean = false,
    flatOverlayChrome: Boolean = false,
    suppressTonalElevation: Boolean = false,
): ChromeElevation {
    if (flatOverlayChrome) {
        return ChromeElevation(tonal = 0.dp, shadow = 0.dp)
    }
    val base = when (shadowPolicy) {
        ShadowPolicy.NONE -> ChromeElevation(tonal = 0.dp, shadow = 0.dp)

        ShadowPolicy.BEVEL -> ChromeElevation(tonal = 0.dp, shadow = bevelShadow)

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
    )
    val border: BorderStroke? = when {
        (LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED && glassEnabled) ||
            look.card == CardStyle.GLOSS ||
            resolved.toolPanelChrome.frameOwnsOuterBorder -> null

        pack.navChrome == NavChrome.LIQUID_GLASS ||
            pack.navChrome == NavChrome.BOTTOM_DOCK ||
            look.card == CardStyle.FROSTED ||
            look.card == CardStyle.SOFT ->
            resolved.borderStroke(color = colorScheme.outlineVariant, width = 1.dp)

        chromeProfile == ChromeProfile.TERMINAL_CRT ->
            resolved.borderStroke(color = accentColor.copy(alpha = 0.78f), width = pack.borderWidth.coerceAtLeast(1.dp))

        look.card == CardStyle.CHAMFER -> resolved.borderStroke(
            color = ColorContrast.ensureMinContrast(
                accentColor,
                if (containerColor.alpha == 0f) resolved.panelSurface else containerColor,
                resolved.chromeFloor,
            ),
            width = if (resolved.highContrast) resolved.controlBorderWidth else 1.25.dp,
        )

        look.card == CardStyle.FLAT -> resolved.viewportOverlayBorder

        look.card == CardStyle.BEVEL -> resolved.panelBorder

        else -> resolved.panelBorder
    }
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
            ColorContrast.WCAG_AA_TEXT,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            headerFg,
            orbitalHeaderBg,
            ColorContrast.WCAG_AA_TEXT,
        )

        else -> headerFg
    }
    val bodyContentColor = when {
        pack.navChrome == NavChrome.ORBITAL_HUD && glassEnabled -> ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            listOf(colorScheme.surfaceContainerHigh) + orbitalPanelEnvelope,
            ColorContrast.WCAG_AA_TEXT,
        )

        pack.navChrome == NavChrome.ORBITAL_HUD -> ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            colorScheme.surfaceContainerHigh,
            ColorContrast.WCAG_AA_TEXT,
        )

        else -> Color.Unspecified
    }
    val subtitleColor = when {
        pack.navChrome == NavChrome.WINAMP_CLASSIC -> ColorContrast.ensureMinContrastAgainstBoth(
            colorScheme.secondary,
            colorScheme.surfaceContainerHighest,
            containerColor,
            ColorContrast.WCAG_AA_TEXT,
        )

        look.card == CardStyle.CAP -> ColorContrast.ensureMinContrast(
            colorScheme.secondary,
            effectivePanelSurface,
            ColorContrast.WCAG_AA_TEXT,
        )

        look.card == CardStyle.FLAT -> ColorContrast.ensureMinContrast(
            accentColor,
            resolved.viewportOverlaySurface.copy(alpha = 1f),
            ColorContrast.WCAG_AA_TEXT,
        )

        look.head == HeadStyle.TITLEBAR -> headerFg

        pack.navChrome == NavChrome.ORBITAL_HUD -> if (glassEnabled) {
            ColorContrast.ensureMinContrastAgainstAll(
                accentColor,
                orbitalHeaderEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
        } else {
            ColorContrast.ensureMinContrast(accentColor, orbitalHeaderBg, ColorContrast.WCAG_AA_TEXT)
        }

        else -> colorScheme.onSurfaceVariant
    }
    val headerSubtitleColor = when {
        look.card == CardStyle.CAP -> ColorContrast.ensureMinContrast(
            headerFg,
            effectiveHeaderBackground,
            ColorContrast.WCAG_AA_TEXT,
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
        dividerThickness = if (look.card == CardStyle.CHAMFER) 1.25.dp else resolvedDivider.thickness,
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
): Color {
    val anchorInk = ColorContrast.anchorInk(isLight)
    fun passes(alpha: Float): Boolean {
        val tint = accentColor.copy(alpha = alpha)
        return panelEnvelope.all { bg ->
            ColorContrast.contrastRatio(anchorInk, ColorContrast.compositeOver(tint, bg)) >= ColorContrast.WCAG_AA_TEXT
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

private fun frostedPanelCompositeEnvelope(
    baseSurface: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    isLightOverride: Boolean? = null,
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
    )
    return ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.95f,
    )
}

private fun frostedChipCompositeEnvelope(
    baseSurface: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): List<Color> {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(opaqueBase) >= 0.35)
    val highlight = extra?.specularHighlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = opaqueBase,
        alpha = 0.74f,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.80f,
    )
    return ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.80f,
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
    val performUiAudio = rememberUiAudioPerformer()
    val effectiveTint = if (closeEnabled) tint else tint.copy(alpha = ThemedControlStateTokens.DISABLED_ALPHA)
    val handleClose = {
        if (closeEnabled) {
            if (playInteractionSound) {
                performUiAudio(UiInteractionSound.BUTTON_TAP)
            }
            onClose()
        }
    }
    val tagModifier = Modifier
        .testTag("tool_panel_close")
        .then(if (closeTestTag != null) Modifier.testTag(closeTestTag) else Modifier)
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
                        .bevel3DFrame(raised = raised, thickness = bevelThickness)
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

internal enum class ChromeSurfaceDecorationKind {
    FROSTED,
    GLOSS,
    AQUA_PORCELAIN,
    BEVEL,
    STANDARD,
}

internal fun resolveChromeSurfaceDecorationKind(
    pack: LayoutPack,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
): ChromeSurfaceDecorationKind {
    // Keep hasContainerColorOverride for API stability; both FROSTED and GLOSS pass
    // containerColorOverride through as a custom tint instead of skipping their surface decoration.
    val _ = hasContainerColorOverride
    return when (LookResolver.surfaceTreatmentFor(pack)) {
        SurfaceTreatment.FROSTED -> if (glassEnabled) {
            ChromeSurfaceDecorationKind.FROSTED
        } else {
            ChromeSurfaceDecorationKind.STANDARD
        }

        SurfaceTreatment.GLOSS -> ChromeSurfaceDecorationKind.GLOSS

        SurfaceTreatment.AQUA_PORCELAIN -> ChromeSurfaceDecorationKind.AQUA_PORCELAIN

        SurfaceTreatment.BEVEL -> ChromeSurfaceDecorationKind.BEVEL

        SurfaceTreatment.STANDARD -> ChromeSurfaceDecorationKind.STANDARD
    }
}

/**
 * Returns `true` when [SurfaceTreatment] attaches an `onDrawBehind` shader (`FROSTED` or `GLOSS`)
 * that paints its own backdrop fill, requiring the outer `Surface` or `.background()` to remain
 * [Color.Transparent] with zero drop shadow so the shader is neither occluded nor bled through.
 */
internal fun SurfaceTreatment.usesShaderBackdrop(): Boolean = this == SurfaceTreatment.FROSTED || this == SurfaceTreatment.GLOSS

/**
 * Shared shader-backdrop policy for chrome surfaces decorated by [themedChromeSurfaceDecoration].
 * Keyed on [resolveChromeSurfaceDecorationKind] (which delegates to [LookResolver.surfaceTreatmentFor]),
 * returning `true` when an `onDrawBehind` shader owns the container fill.
 *
 * When [hasContainerColorOverride] is `true` or [glassEnabled] is `false` on a
 * [SurfaceTreatment.FROSTED] pack, the frosted shader is disabled so the caller's opaque container
 * color owns the fill (`false`).
 */
internal fun chromeSurfaceUsesShaderBackdrop(
    pack: LayoutPack,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
): Boolean = when (resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride, glassEnabled)) {
    ChromeSurfaceDecorationKind.FROSTED,
    ChromeSurfaceDecorationKind.GLOSS,
    -> true

    ChromeSurfaceDecorationKind.AQUA_PORCELAIN,
    ChromeSurfaceDecorationKind.BEVEL,
    ChromeSurfaceDecorationKind.STANDARD,
    -> false
}

/**
 * Resolves the `Surface` container color for a chrome surface using [chromeSurfaceUsesShaderBackdrop],
 * returning [Color.Transparent] whenever an `onDrawBehind` shader owns the container fill and
 * falling back to [fallbackContainerColor] otherwise (promoted to opaque `alpha = 1f` for disabled
 * [SurfaceTreatment.FROSTED] surfaces with any non-transparent fallback color so elevated shadows
 * and backdrops never bleed through).
 */
internal fun resolveChromeSurfaceContainerColor(
    pack: LayoutPack,
    fallbackContainerColor: Color,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
): Color = when {
    chromeSurfaceUsesShaderBackdrop(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
    ) -> Color.Transparent

    !glassEnabled &&
        LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED &&
        fallbackContainerColor != Color.Transparent ->
        fallbackContainerColor.copy(alpha = 1f)

    else -> fallbackContainerColor
}

/**
 * Resolves the `Surface` border for a chrome surface decorated by [themedChromeSurfaceDecoration],
 * omitting the outer `Surface` border whenever the frosted shader or a frame-owned corner frame
 * (such as Stargate tactical framing or Art Deco stepped framing) already paints its own perimeter
 * stroke, and restoring [border] when glass effects are disabled or an opaque override is active
 * on frosted packs.
 */
internal fun resolveChromeSurfaceBorder(
    pack: LayoutPack,
    border: BorderStroke?,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
): BorderStroke? = if (
    LookResolver.toolPanelChromeFor(pack).frameOwnsOuterBorder ||
    resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride, glassEnabled) == ChromeSurfaceDecorationKind.FROSTED
) {
    null
} else {
    border
}

/**
 * WCAG 2.2 AA contrast-verified color set for Stargate Command tactical framing,
 * chevron telemetry accents, and divider rules across both light and dark palettes.
 */
@Immutable
internal data class StargateTacticalColors(
    val border: Color,
    val chevronActive: Color,
    val chevronIdle: Color,
    val chevronUnengaged: Color,
    val divider: Color,
    val labelColor: Color,
)

/**
 * Computes WCAG 2.2 AA contrast-safe colors for Stargate Command tactical borders,
 * chevron telemetry accents (>= 3.0:1 non-text contrast), and tactical labels (>= 4.5:1 text contrast)
 * against [surfaceBackground].
 */
internal fun stargateTacticalColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
): StargateTacticalColors {
    val bg = surfaceBackground.copy(alpha = 1f)
    val border = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val chevronActive = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val chevronIdle = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val chevronUnengaged = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val divider = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val labelColor = ColorContrast.bestOnColor(
        container = bg,
        preferred = accentColor,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return StargateTacticalColors(
        border = border,
        chevronActive = chevronActive,
        chevronIdle = chevronIdle,
        chevronUnengaged = chevronUnengaged,
        divider = divider,
        labelColor = labelColor,
    )
}

/**
 * Contrast-verified top bracket, bottom bracket, and top-edge chevron notch colors for
 * [stargateTacticalFrame] when a surface has a distinct top header/titlebar background.
 */
@Immutable
internal data class StargateTacticalFrameColors(
    val topBorderColor: Color,
    val bottomBorderColor: Color,
    val chevronColor: Color,
)

/**
 * Resolves WCAG 2.2 AA (`>= 3.0:1`) colors for [stargateTacticalFrame], contrasting top brackets
 * and chevron notches against [topSurfaceColor] (when provided) and bottom brackets against
 * [containerColor].
 */
internal fun resolveStargateTacticalFrameColors(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    topSurfaceColor: Color? = null,
): StargateTacticalFrameColors {
    val bottomColors = stargateTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = containerColor,
    )
    if (topSurfaceColor == null) {
        return StargateTacticalFrameColors(
            topBorderColor = bottomColors.border,
            bottomBorderColor = bottomColors.border,
            chevronColor = bottomColors.chevronActive,
        )
    }
    val opaqueTopBg = if (topSurfaceColor.alpha < 1f) {
        ColorContrast.compositeOver(
            foreground = topSurfaceColor,
            background = containerColor.copy(alpha = 1f),
        )
    } else {
        topSurfaceColor
    }
    val topColors = stargateTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = opaqueTopBg,
    )
    return StargateTacticalFrameColors(
        topBorderColor = topColors.border,
        bottomBorderColor = bottomColors.border,
        chevronColor = topColors.chevronActive,
    )
}

/**
 * WCAG 2.2 AA contrast-verified color set for Cyberpunk tactical corner ticks,
 * wireframe accents, segmented telemetry bars, dividers, and labels.
 */
@Immutable
internal data class CyberpunkTacticalColors(
    val border: Color,
    val tick: Color,
    val telemetryActive: Color,
    val telemetryIdle: Color,
    val divider: Color,
    val labelColor: Color,
)

/**
 * Computes WCAG 2.2 AA contrast-safe colors for Cyberpunk tactical borders,
 * corner ticks, telemetry bars, dividers (>= 3.0:1 non-text contrast), and tactical
 * labels (>= 4.5:1 text contrast) against [surfaceBackground].
 */
internal fun cyberpunkTacticalColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean = false,
): CyberpunkTacticalColors {
    val bg = surfaceBackground.copy(alpha = 1f)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    val border = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = chromeFloor,
    )
    val tick = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = chromeFloor,
    )
    val telemetryActive = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = chromeFloor,
    )
    val telemetryIdle = ColorContrast.ensureMinContrast(
        fg = colorScheme.secondary,
        bg = bg,
        minRatio = chromeFloor,
    )
    val divider = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = chromeFloor,
    )
    val labelColor = ColorContrast.bestOnColor(
        container = bg,
        preferred = accentColor,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return CyberpunkTacticalColors(
        border = border,
        tick = tick,
        telemetryActive = telemetryActive,
        telemetryIdle = telemetryIdle,
        divider = divider,
        labelColor = labelColor,
    )
}

/**
 * Draws crisp Cyberpunk chamfered neon corner ticks and optional top-edge wireframe accent
 * ticks around a HUD surface, cockpit container, or profile card without altering layout bounds.
 */
fun Modifier.cyberpunkTacticalFrame(
    borderColor: Color,
    tickColor: Color = borderColor,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    showTopEdgeTicks: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = cyberpunkCornerTicks(
    color = borderColor,
    cutSize = cutSize,
    armLength = armLength,
    strokeWidth = strokeWidth,
    cornerRadii = cornerRadii,
).drawWithCache {
    onDrawWithContent {
        drawContent()
        if (!showTopEdgeTicks) return@onDrawWithContent
        val w = size.width
        val h = size.height
        if (w < 64.dp.toPx() || h < 20.dp.toPx()) return@onDrawWithContent

        val sw = strokeWidth.toPx().coerceAtLeast(1f)
        val half = sw / 2f
        val tickW = 8.dp.toPx()
        val tickGap = 4.dp.toPx()
        val tickCount = 3
        val totalW = tickW * tickCount + tickGap * (tickCount - 1)
        val startX = (w - totalW) * 0.5f
        val dropH = 2.dp.toPx()
        for (i in 0 until tickCount) {
            val left = startX + i * (tickW + tickGap)
            val right = left + tickW
            drawLine(
                color = tickColor,
                start = Offset(left, half),
                end = Offset(right, half),
                strokeWidth = sw,
                cap = StrokeCap.Square,
            )
            if (i == 1) {
                val dropY = half + dropH
                drawLine(
                    color = tickColor,
                    start = Offset(left, half),
                    end = Offset(left, dropY),
                    strokeWidth = sw,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = tickColor,
                    start = Offset(right, half),
                    end = Offset(right, dropY),
                    strokeWidth = sw,
                    cap = StrokeCap.Square,
                )
            }
        }
    }
}

/**
 * Convenience overload of [cyberpunkTacticalFrame] that resolves WCAG 2.2 AA tactical border and
 * wireframe tick colors against [containerColor] via [cyberpunkTacticalColors].
 */
internal fun Modifier.cyberpunkTacticalFrameForSurface(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    showTopEdgeTicks: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    highContrast: Boolean = false,
): Modifier {
    val tacticalColors = cyberpunkTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = containerColor,
        highContrast = highContrast,
    )
    return cyberpunkTacticalFrame(
        borderColor = tacticalColors.border,
        tickColor = tacticalColors.tick,
        cutSize = cutSize,
        armLength = armLength,
        strokeWidth = strokeWidth,
        showTopEdgeTicks = showTopEdgeTicks,
        cornerRadii = cornerRadii,
    )
}

/**
 * Maps a normalized `[0f, 1f]` telemetry ratio to `[0, segmentCount]` active Cyberpunk segments.
 */
internal fun resolveCyberpunkTelemetrySegments(
    fraction: Float,
    segmentCount: Int = 8,
): Int {
    if (segmentCount <= 0 || !fraction.isFinite() || fraction <= 0f) return 0
    return kotlin.math.round(fraction.coerceIn(0f, 1f) * segmentCount).toInt().coerceIn(0, segmentCount)
}

/**
 * Maps live frame rate against [targetFps] to a normalized `[0f, 1f]` Cyberpunk telemetry ratio.
 * Unmeasured FPS (`<= 0`) returns `0f`.
 */
internal fun resolveCyberpunkFpsRatio(
    fps: Int,
    targetFps: Int,
): Float {
    if (fps <= 0) return 0f
    val safeTarget = targetFps.coerceAtLeast(1)
    return (fps.toFloat() / safeTarget.toFloat()).coerceIn(0f, 1f)
}

/**
 * Compact Cyberpunk segmented neon telemetry bar for header and HUD surfaces.
 * Uses [cyberpunkTacticalColors] so active and idle segments satisfy WCAG 2.2 AA non-text
 * contrast (`>= 3.0:1`), respects RTL direction, and renders statically without non-essential motion.
 */
@Composable
fun CyberpunkTelemetryHeaderRule(
    modifier: Modifier = Modifier,
    activeIndex: Int? = null,
    fillFraction: Float? = null,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalLinkpointLook.current.highContrast
    val tactical = cyberpunkTacticalColors(
        colorScheme = cs,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
    Canvas(modifier = modifier.clipToBounds()) {
        if (segmentCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val capWidth = 2.dp.toPx()
        val gap = 3.dp.toPx()
        // Terminal neon end-caps
        drawRect(
            color = tactical.tick,
            topLeft = Offset.Zero,
            size = Size(capWidth, size.height),
        )
        drawRect(
            color = tactical.tick,
            topLeft = Offset(size.width - capWidth, 0f),
            size = Size(capWidth, size.height),
        )
        val innerStart = capWidth + gap
        val innerWidth = (size.width - (capWidth + gap) * 2f).coerceAtLeast(0f)
        if (innerWidth <= 0f) return@Canvas

        val segments = resolveStargateChevronSegments(
            totalWidth = innerWidth,
            count = segmentCount,
            preferredGapPx = gap,
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas

        val filledSegments = fillFraction?.let {
            resolveCyberpunkTelemetrySegments(fraction = it, segmentCount = segmentCount)
        }
        val clampedActive = activeIndex?.let { ((it % segmentCount) + segmentCount) % segmentCount }
        val idleHeight = (size.height * 0.5f).coerceAtLeast(1.5f)
        val idleTop = (size.height - idleHeight) * 0.5f

        for (segment in segments) {
            val i = segment.logicalIndex
            val isActive = when {
                filledSegments != null -> i < filledSegments
                clampedActive != null -> i == clampedActive
                else -> i == 0
            }
            drawRect(
                color = if (isActive) tactical.telemetryActive else tactical.telemetryIdle,
                topLeft = Offset(innerStart + segment.left, if (isActive) 0f else idleTop),
                size = Size(segment.width, if (isActive) size.height else idleHeight),
            )
        }
    }
}

internal data class ResolvedStargateCornerChamfers(
    val topLeftPx: Float,
    val topRightPx: Float,
    val bottomLeftPx: Float,
    val bottomRightPx: Float,
)

internal fun resolveStargateCornerChamfers(
    chamferSize: Dp,
    cornerRadii: SurfaceCornerRadii?,
    layoutDirection: LayoutDirection,
    widthPx: Float,
    heightPx: Float,
    density: Density,
): ResolvedStargateCornerChamfers {
    if (widthPx <= 0f || heightPx <= 0f) {
        return ResolvedStargateCornerChamfers(0f, 0f, 0f, 0f)
    }
    val effectiveRadii = cornerRadii ?: SurfaceCornerRadii.all(chamferSize)
    val maxChamfer = minOf(widthPx, heightPx) * 0.25f
    fun Dp.toClampedChamferPx(): Float {
        if (this <= 0.dp) return 0f
        return with(density) { toPx() }.coerceIn(0f, maxChamfer)
    }
    return ResolvedStargateCornerChamfers(
        topLeftPx = effectiveRadii.topLeft(layoutDirection).toClampedChamferPx(),
        topRightPx = effectiveRadii.topRight(layoutDirection).toClampedChamferPx(),
        bottomLeftPx = effectiveRadii.bottomLeft(layoutDirection).toClampedChamferPx(),
        bottomRightPx = effectiveRadii.bottomRight(layoutDirection).toClampedChamferPx(),
    )
}

/**
 * Draws crisp Stargate Command chamfered tactical corner brackets and optional top-edge
 * chevron telemetry notches around a HUD surface, drawer, chat bar, or split-pane control
 * without altering layout bounds.
 */
fun Modifier.stargateTacticalFrame(
    borderColor: Color,
    chevronColor: Color = borderColor,
    chamferSize: Dp = 7.dp,
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    topBorderColor: Color = borderColor,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithCache {
    val notchPath = Path()
    onDrawWithContent {
        drawContent()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@onDrawWithContent

        val sw = strokeWidth.toPx().coerceAtLeast(1f)
        val half = sw / 2f
        val chamfers = resolveStargateCornerChamfers(
            chamferSize = chamferSize,
            cornerRadii = cornerRadii,
            layoutDirection = layoutDirection,
            widthPx = w,
            heightPx = h,
            density = this,
        )
        val maxArm = minOf(w, h) * 0.35f

        // Top-left chamfered corner bracket
        if (chamfers.topLeftPx > 0f) {
            val chamfer = chamfers.topLeftPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(topBorderColor, Offset(half, half + chamfer), Offset(half + chamfer, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(half + chamfer, half), Offset(half + chamfer + arm, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(half, half + chamfer), Offset(half, half + chamfer + arm), sw, StrokeCap.Square)
        }

        // Top-right chamfered corner bracket
        if (chamfers.topRightPx > 0f) {
            val chamfer = chamfers.topRightPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(topBorderColor, Offset(w - half - chamfer, half), Offset(w - half, half + chamfer), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(w - half - chamfer - arm, half), Offset(w - half - chamfer, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(w - half, half + chamfer), Offset(w - half, half + chamfer + arm), sw, StrokeCap.Square)
        }

        // Bottom-left chamfered corner bracket
        if (chamfers.bottomLeftPx > 0f) {
            val chamfer = chamfers.bottomLeftPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(borderColor, Offset(half, h - half - chamfer), Offset(half + chamfer, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(half + chamfer, h - half), Offset(half + chamfer + arm, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(half, h - half - chamfer - arm), Offset(half, h - half - chamfer), sw, StrokeCap.Square)
        }

        // Bottom-right chamfered corner bracket
        if (chamfers.bottomRightPx > 0f) {
            val chamfer = chamfers.bottomRightPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(borderColor, Offset(w - half - chamfer, h - half), Offset(w - half, h - half - chamfer), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(w - half - chamfer - arm, h - half), Offset(w - half - chamfer, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(w - half, h - half - chamfer - arm), Offset(w - half, h - half - chamfer), sw, StrokeCap.Square)
        }

        // Subtle top-center chevron notch accents when the surface is wide enough
        if (showChevronNotches && w >= 64.dp.toPx() && h >= 20.dp.toPx()) {
            val notchW = 8.dp.toPx()
            val notchH = 2.5.dp.toPx()
            val notchGap = 4.dp.toPx()
            val totalNotchW = notchW * 3f + notchGap * 2f
            val startX = (w - totalNotchW) * 0.5f
            val tip = 2.dp.toPx()
            for (i in 0 until 3) {
                val left = startX + i * (notchW + notchGap)
                notchPath.rewind()
                notchPath.moveTo(left, half)
                notchPath.lineTo(left + notchW, half)
                notchPath.lineTo(left + notchW - tip, half + notchH)
                notchPath.lineTo(left + tip, half + notchH)
                notchPath.close()
                val alpha = if (i == 1) 1f else 0.72f
                drawPath(path = notchPath, color = chevronColor.copy(alpha = alpha))
            }
        }
    }
}

/**
 * Convenience overload of [stargateTacticalFrame] that resolves WCAG 2.2 AA tactical border and
 * chevron colors against [containerColor] (and optionally [topSurfaceColor] for top brackets and
 * chevron notches) via [resolveStargateTacticalFrameColors].
 */
internal fun Modifier.stargateTacticalFrameForSurface(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    chamferSize: Dp = 8.dp,
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    topSurfaceColor: Color? = null,
): Modifier {
    val frameColors = resolveStargateTacticalFrameColors(
        accentColor = accentColor,
        containerColor = containerColor,
        colorScheme = colorScheme,
        topSurfaceColor = topSurfaceColor,
    )
    return stargateTacticalFrame(
        borderColor = frameColors.bottomBorderColor,
        chevronColor = frameColors.chevronColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        topBorderColor = frameColors.topBorderColor,
    )
}

/**
 * Resolved shared chrome corner-frame dispatch, tactical colors (when Stargate or Cyberpunk is
 * active), and outer `Surface` border policy for persistent bars, dropdowns, and transient
 * snackbars.
 */
@Immutable
internal data class ChromeSurfaceFramingSpec(
    val surfaceCornerFrame: SurfaceCornerFrame,
    val frameOwnsOuterBorder: Boolean,
    val surfaceBorder: BorderStroke?,
    val stargateTacticalColors: StargateTacticalColors?,
    val chamferSize: Dp,
    val strokeWidth: Dp,
    val showChevronNotches: Boolean,
    val cyberpunkTacticalColors: CyberpunkTacticalColors? = null,
    val showTopEdgeTicks: Boolean = showChevronNotches,
) {
    val isTacticalFrame: Boolean
        get() = surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME ||
            surfaceCornerFrame == SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS

    val dividerColor: Color?
        get() = stargateTacticalColors?.divider ?: cyberpunkTacticalColors?.divider
}

/**
 * Resolves shared chrome corner framing, outer `Surface` border suppression via
 * [resolveChromeSurfaceBorder] (using [LookResolver.toolPanelChromeFor] `frameOwnsOuterBorder` so
 * both [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME] and [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME]
 * suppress colliding flat borders while [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS] preserves its
 * fallback border), and WCAG 2.2 AA tactical colors when Stargate or Cyberpunk is active.
 */
internal fun resolveChromeSurfaceFramingSpec(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    border: BorderStroke? = null,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    highContrast: Boolean = false,
): ChromeSurfaceFramingSpec {
    val chrome = LookResolver.toolPanelChromeFor(pack)
    val surfaceCornerFrame = chrome.surfaceCornerFrame
    val resolvedBorder = resolveChromeSurfaceBorder(
        pack = pack,
        border = border,
        glassEnabled = false,
    )
    val stargateTacticalColors = if (surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME) {
        stargateTacticalColors(
            colorScheme = colorScheme,
            accentColor = accentColor,
            surfaceBackground = containerColor,
        )
    } else {
        null
    }
    val cyberpunkTacticalColors = if (surfaceCornerFrame == SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS) {
        cyberpunkTacticalColors(
            colorScheme = colorScheme,
            accentColor = accentColor,
            surfaceBackground = containerColor,
            highContrast = highContrast,
        )
    } else {
        null
    }
    return ChromeSurfaceFramingSpec(
        surfaceCornerFrame = surfaceCornerFrame,
        frameOwnsOuterBorder = chrome.frameOwnsOuterBorder,
        surfaceBorder = resolvedBorder,
        stargateTacticalColors = stargateTacticalColors,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        cyberpunkTacticalColors = cyberpunkTacticalColors,
        showTopEdgeTicks = showTopEdgeTicks,
    )
}

/**
 * Exhaustively applies the active [SurfaceCornerFrame] ornament for shared chrome surfaces
 * (dropdown menus, chat composer, parcel audio bar, and snackbars) with no silent `else`
 * fallthrough.
 */
internal fun Modifier.chromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    artDecoMetallicStyle: ArtDecoMetallicStyle? = null,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    topSurfaceColor: Color? = null,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    cornerRadii: SurfaceCornerRadii? = null,
    cyberpunkCutSize: Dp = 8.dp,
    includePipBoyBrackets: Boolean = false,
    includeCyberpunkCornerTicks: Boolean = false,
    artDecoDrawOuterPerimeter: Boolean = true,
    highContrast: Boolean = false,
): Modifier = when (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame) {
    SurfaceCornerFrame.NONE -> this

    SurfaceCornerFrame.PIP_BOY_BRACKETS -> if (includePipBoyBrackets) {
        pipBoyCornerBrackets(
            color = resolvePipBoyTacticalAccentColor(
                accentColor = accentColor,
                surfaceBackground = containerColor,
            ),
        )
    } else {
        this
    }

    SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> if (
        cornerRadii != null || cornerRadius != null || bottomCornerRadius != null
    ) {
        val tactical = stargateTacticalColors(
            colorScheme = colorScheme,
            accentColor = accentColor,
            surfaceBackground = containerColor,
        )
        stargateTacticalFrame(
            borderColor = tactical.border,
            chevronColor = tactical.chevronActive,
            chamferSize = chamferSize,
            strokeWidth = strokeWidth,
            showChevronNotches = showChevronNotches,
            cornerRadii = resolveStargateChromeCornerRadii(
                cornerRadii = cornerRadii,
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
            ),
        )
    } else {
        stargateTacticalFrameForSurface(
            accentColor = accentColor,
            containerColor = containerColor,
            colorScheme = colorScheme,
            chamferSize = chamferSize,
            strokeWidth = strokeWidth,
            showChevronNotches = showChevronNotches,
            topSurfaceColor = topSurfaceColor,
        )
    }

    SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> if (includeCyberpunkCornerTicks) {
        cyberpunkTacticalFrameForSurface(
            accentColor = accentColor,
            containerColor = containerColor,
            colorScheme = colorScheme,
            cutSize = cornerRadius ?: cyberpunkCutSize,
            showTopEdgeTicks = showTopEdgeTicks,
            cornerRadii = cornerRadii,
            highContrast = highContrast,
        )
    } else {
        this
    }

    SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
        val resolvedStyle = artDecoMetallicStyle ?: resolveArtDecoMetallicStyle(
            metallic = null,
            fallbackAccent = accentColor,
        )
        artDecoSteppedFrame(
            style = resolvedStyle,
            drawOuterPerimeter = artDecoDrawOuterPerimeter,
        )
    }
}

/**
 * Applies tactical chrome surface framing for [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME] and
 * [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS], resolving WCAG 2.2 AA contrast-safe border and
 * accent colors against [containerColor]. Returns `this` unchanged for non-tactical layout packs.
 */
internal fun Modifier.themedChromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    topSurfaceColor: Color? = null,
    cyberpunkCutSize: Dp = 8.dp,
    highContrast: Boolean = false,
): Modifier = when (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame) {
    SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
    SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
    -> chromeSurfaceFrame(
        pack = pack,
        colorScheme = colorScheme,
        containerColor = containerColor,
        accentColor = accentColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        showTopEdgeTicks = showTopEdgeTicks,
        topSurfaceColor = topSurfaceColor,
        cyberpunkCutSize = cyberpunkCutSize,
        includeCyberpunkCornerTicks = true,
        highContrast = highContrast,
    )

    SurfaceCornerFrame.NONE,
    SurfaceCornerFrame.PIP_BOY_BRACKETS,
    SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
    -> this
}

/**
 * Composable entry point for [chromeSurfaceFrame] that resolves [ArtDecoMetallicStyle] via
 * [rememberChromeArtDecoMetallicStyle] (honoring metallic tokens, reduced-motion, and
 * high-contrast accessibility state) when [pack] uses [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME].
 */
@Composable
internal fun Modifier.rememberChromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    topSurfaceColor: Color? = null,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    cornerRadii: SurfaceCornerRadii? = null,
    cyberpunkCutSize: Dp = 8.dp,
    includePipBoyBrackets: Boolean = false,
    includeCyberpunkCornerTicks: Boolean = false,
    artDecoDrawOuterPerimeter: Boolean = true,
    highContrast: Boolean = LocalLinkpointLook.current.highContrast,
): Modifier {
    val artDecoMetallicStyle = rememberChromeArtDecoMetallicStyle(
        pack = pack,
        accentColor = accentColor,
    )
    return chromeSurfaceFrame(
        pack = pack,
        colorScheme = colorScheme,
        containerColor = containerColor,
        artDecoMetallicStyle = artDecoMetallicStyle,
        accentColor = accentColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        showTopEdgeTicks = showTopEdgeTicks,
        topSurfaceColor = topSurfaceColor,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
        cyberpunkCutSize = cyberpunkCutSize,
        includePipBoyBrackets = includePipBoyBrackets,
        includeCyberpunkCornerTicks = includeCyberpunkCornerTicks,
        artDecoDrawOuterPerimeter = artDecoDrawOuterPerimeter,
        highContrast = highContrast,
    )
}

/**
 * Resolved Stargate Command tactical framing, divider color, and outer `Surface` border policy
 * for persistent bars and transient snackbars.
 */
@Immutable
internal data class StargateChromeFramingSpec(
    val isStargateFrame: Boolean,
    val surfaceBorder: BorderStroke?,
    val tacticalColors: StargateTacticalColors?,
    val chamferSize: Dp,
    val strokeWidth: Dp,
    val showChevronNotches: Boolean,
)

/**
 * Resolves Stargate Command framing, WCAG 2.2 AA contrast-verified tactical colors, and outer
 * `Surface` border suppression for persistent bars (`ParcelAudioBar`, `ChatComposer`) and
 * transient snackbars (`LinkpointSnackbarHost`) against the actual [containerColor].
 *
 * Non-Stargate layout packs leave [surfaceBorder] untouched (via [resolveChromeSurfaceBorder]
 * with `glassEnabled = false`) and return `isStargateFrame = false`.
 */
internal fun resolveStargateChromeFramingSpec(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    border: BorderStroke? = null,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
): StargateChromeFramingSpec {
    val spec = resolveChromeSurfaceFramingSpec(
        pack = pack,
        colorScheme = colorScheme,
        containerColor = containerColor,
        border = border,
        accentColor = accentColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
    )
    return StargateChromeFramingSpec(
        isStargateFrame = spec.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
        surfaceBorder = spec.surfaceBorder,
        tacticalColors = spec.stargateTacticalColors,
        chamferSize = spec.chamferSize,
        strokeWidth = spec.strokeWidth,
        showChevronNotches = spec.showChevronNotches,
    )
}

/**
 * Applies [stargateTacticalFrameForSurface] when [pack] uses [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME],
 * resolving WCAG 2.2 AA contrast-safe border and chevron colors against [containerColor].
 * Returns `this` unchanged for all non-Stargate layout packs.
 */
internal fun Modifier.stargateChromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    topSurfaceColor: Color? = null,
): Modifier {
    if (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame != SurfaceCornerFrame.STARGATE_TACTICAL_FRAME) {
        return this
    }
    return stargateTacticalFrameForSurface(
        accentColor = accentColor,
        containerColor = containerColor,
        colorScheme = colorScheme,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        topSurfaceColor = topSurfaceColor,
    )
}

internal data class StargateChevronSegmentLayout(
    val logicalIndex: Int,
    val left: Float,
    val width: Float,
) {
    val right: Float
        get() = left + width
}

internal fun resolveStargateChevronSegments(
    totalWidth: Float,
    count: Int,
    preferredGapPx: Float,
    isRtl: Boolean,
): List<StargateChevronSegmentLayout> {
    if (count <= 0 || totalWidth <= 0f) return emptyList()
    val safePreferredGap = preferredGapPx.coerceAtLeast(0f)
    val gap = if (count > 1) {
        minOf(safePreferredGap, (totalWidth * 0.4f) / (count - 1))
    } else {
        0f
    }
    val segWidth = ((totalWidth - gap * (count - 1)) / count).coerceAtLeast(0f)
    if (segWidth <= 0f) return emptyList()
    return List(count) { logicalIndex ->
        val visualIndex = if (isRtl) (count - 1 - logicalIndex) else logicalIndex
        StargateChevronSegmentLayout(
            logicalIndex = logicalIndex,
            left = visualIndex * (segWidth + gap),
            width = segWidth,
        )
    }
}

internal class StargateChevronSegmentCache {
    private var cachedWidth: Float = Float.NaN
    private var cachedCount: Int = -1
    private var cachedPreferredGapPx: Float = Float.NaN
    private var cachedIsRtl: Boolean = false
    private var cachedSegments: List<StargateChevronSegmentLayout> = emptyList()

    fun getOrCompute(
        totalWidth: Float,
        count: Int,
        preferredGapPx: Float,
        isRtl: Boolean,
    ): List<StargateChevronSegmentLayout> {
        if (cachedWidth == totalWidth &&
            cachedCount == count &&
            cachedPreferredGapPx == preferredGapPx &&
            cachedIsRtl == isRtl
        ) {
            return cachedSegments
        }
        val computed = resolveStargateChevronSegments(
            totalWidth = totalWidth,
            count = count,
            preferredGapPx = preferredGapPx,
            isRtl = isRtl,
        )
        cachedWidth = totalWidth
        cachedCount = count
        cachedPreferredGapPx = preferredGapPx
        cachedIsRtl = isRtl
        cachedSegments = computed
        return computed
    }
}

/**
 * Shared Stargate Command angled chevron telemetry accent strip matching `DesignPackShells`.
 * Uses [stargateTacticalColors] so active, engaged, and unengaged chevrons satisfy WCAG 2.2 AA contrast.
 */
@Composable
fun StargateChevronTelemetryAccent(
    modifier: Modifier = Modifier,
    activeIndex: Int = 0,
    chevronCount: Int = 7,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val tactical = stargateTacticalColors(
        colorScheme = cs,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
    )
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    Canvas(modifier = modifier.clipToBounds()) {
        if (chevronCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val segments = segmentCache.getOrCompute(
            totalWidth = size.width,
            count = chevronCount,
            preferredGapPx = 4.dp.toPx(),
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas
        val clampedActive = ((activeIndex % chevronCount) + chevronCount) % chevronCount
        for (segment in segments) {
            val i = segment.logicalIndex
            val left = segment.left
            val segWidth = segment.width
            val color = when {
                i == clampedActive -> tactical.chevronActive
                i < clampedActive -> tactical.chevronIdle
                else -> tactical.chevronUnengaged
            }
            val tip = 2.5.dp.toPx().coerceAtMost(segWidth * 0.25f)
            chevronPath.rewind()
            chevronPath.moveTo(left + tip, 0f)
            chevronPath.lineTo(left + segWidth - tip, 0f)
            chevronPath.lineTo(left + segWidth, size.height)
            chevronPath.lineTo(left, size.height)
            chevronPath.close()
            drawPath(path = chevronPath, color = color)
        }
    }
}

/**
 * WCAG 2.2 AA contrast-verified color set for Pip-Boy CRT telemetry framing and segmented
 * phosphor gauges across both dark phosphor and daylight (`pipboy_manual`) palettes.
 */
@Immutable
data class PipBoyTelemetryColors(
    val border: Color,
    val segmentFilled: Color,
    val segmentEmpty: Color,
)

/**
 * Computes WCAG 2.2 AA (`>= 3.0:1` non-text contrast) colors for Pip-Boy CRT borders and
 * segmented phosphor gauges against [surfaceBackground].
 */
fun pipBoyTelemetryColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
): PipBoyTelemetryColors {
    val bg = surfaceBackground.copy(alpha = 1f)
    val contrastedAccent = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val isLight = ColorContrast.relativeLuminance(bg) > 0.35
    val segmentEmptySeed = ColorContrast.blend(
        a = bg,
        b = contrastedAccent,
        fraction = if (isLight) 0.68f else 0.45f,
    )
    val contrastedEmpty = ColorContrast.ensureMinContrast(
        fg = segmentEmptySeed,
        bg = bg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return PipBoyTelemetryColors(
        border = contrastedAccent,
        segmentFilled = contrastedAccent,
        segmentEmpty = contrastedEmpty,
    )
}

/**
 * Maps a normalized `[0f, 1f]` telemetry ratio to `[0, segmentCount]` filled phosphor segments.
 */
fun resolvePipBoyTelemetrySegments(
    fraction: Float,
    segmentCount: Int = 8,
): Int {
    if (segmentCount <= 0 || !fraction.isFinite() || fraction <= 0f) return 0
    return kotlin.math.round(fraction.coerceIn(0f, 1f) * segmentCount).toInt().coerceIn(0, segmentCount)
}

/**
 * Maps live frame rate against [targetFps] to `[0, segmentCount]` filled phosphor segments.
 * Unmeasured FPS (`<= 0`) returns `0` segments so unmeasured telemetry never shows false-positive health.
 */
fun resolvePipBoyFpsGaugeSegments(
    fps: Int,
    targetFps: Int,
    segmentCount: Int = 8,
): Int {
    if (fps <= 0 || segmentCount <= 0) return 0
    val safeTarget = targetFps.coerceAtLeast(1)
    return resolvePipBoyTelemetrySegments(fps.toFloat() / safeTarget.toFloat(), segmentCount)
        .coerceAtLeast(1)
}

/**
 * Shared Pip-Boy CRT segmented phosphor gauge primitive modeled on `PipBoyLinkGaugeCell` and
 * [StargateChevronTelemetryAccent]. Uses [pipBoyTelemetryColors] so both filled and empty
 * segments meet WCAG 2.2 AA non-text contrast (`>= 3.0:1`) across all five Pip-Boy phosphor
 * palettes, rendering empty slots as hollow `1.dp` outlines to stay distinct from filled slots.
 */
@Composable
fun PipBoySegmentedPhosphorGauge(
    filledSegments: Int,
    modifier: Modifier = Modifier,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    segmentGap: Dp = 2.dp,
    segmentTestTagPrefix: String? = null,
) {
    if (segmentCount <= 0) return
    val cs = MaterialTheme.colorScheme
    val colors = remember(cs, accentColor, surfaceBackground) {
        pipBoyTelemetryColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
        )
    }
    val clampedFilled = filledSegments.coerceIn(0, segmentCount)
    Row(
        modifier = modifier.defaultMinSize(minHeight = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(segmentGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until segmentCount) {
            val filled = i < clampedFilled
            val segModifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (filled) {
                        Modifier.background(colors.segmentFilled)
                    } else {
                        Modifier.themedBorder(width = 1.dp, color = colors.segmentEmpty)
                    },
                )
                .let { base ->
                    if (segmentTestTagPrefix != null) {
                        base.testTag(
                            if (filled) {
                                "${segmentTestTagPrefix}_filled_$i"
                            } else {
                                "${segmentTestTagPrefix}_empty_$i"
                            },
                        )
                    } else {
                        base
                    }
                }
            Box(modifier = segModifier)
        }
    }
}

/**
 * Shared telemetry card container that resolves [LocalLinkpointLook] shapes (`cardShape` or
 * `badgeShape`), applies [LocalLinkpointLayout.current.borderWidth], and adds CRT phosphor
 * corner-bracket framing when `pack.navChrome == NavChrome.PIP_BOY`.
 */
@Composable
fun ThemedTelemetryCard(
    modifier: Modifier = Modifier,
    useBadgeShape: Boolean = false,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = Color.Unspecified,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    borderColor: Color? = null,
    showBorder: Boolean = true,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val shape = if (useBadgeShape) look.badgeShape else look.cardShape
    val resolvedBorderWidth = pack.borderWidth.coerceAtLeast(1.dp)
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else cs.onSurface

    val pipBoyBorderColor = if (isPipBoy) {
        val bg = containerColor.copy(alpha = 1f)
        if (borderColor != null) {
            ColorContrast.ensureMinContrast(
                fg = borderColor,
                bg = bg,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        } else {
            pipBoyTelemetryColors(
                colorScheme = cs,
                accentColor = accentColor,
                surfaceBackground = bg,
            ).border
        }
    } else {
        null
    }

    val resolvedBorder = when {
        !showBorder && !isPipBoy -> null

        pipBoyBorderColor != null -> look.borderStroke(
            color = pipBoyBorderColor,
            width = resolvedBorderWidth,
        )

        else -> look.borderStroke(
            color = borderColor ?: cs.outlineVariant,
            width = resolvedBorderWidth,
        )
    }

    val surfaceModifier = if (pipBoyBorderColor != null) {
        modifier.pipBoyCornerBrackets(
            color = pipBoyBorderColor,
            armLength = 6.dp,
            strokeWidth = resolvedBorderWidth,
        )
    } else {
        modifier
    }

    ThemedSurface(
        modifier = surfaceModifier,
        role = if (useBadgeShape) ThemedSurfaceRole.BADGE else ThemedSurfaceRole.CARD,
        shape = shape,
        containerColor = containerColor,
        contentColor = resolvedContentColor,
        border = resolvedBorder,
        useDefaultBorder = false,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
        content = content,
    )
}

/**
 * Applies [LocalLinkpointLook.current.monoFontFamily] and tabular numerals (`tnum`) so live
 * numeric telemetry readouts maintain steady character widths during updates.
 */
@Composable
fun TextStyle.withTelemetryTabularMono(): TextStyle = copy(
    fontFamily = LocalLinkpointLook.current.monoFontFamily,
    fontFeatureSettings = "tnum",
)

internal data class HudSurfaceBorderPolicy(
    val surfaceBorder: BorderStroke?,
    val rimBorderColor: Color?,
    val rimBorderWidth: Dp,
)

internal fun resolveHudSurfaceBorderPolicy(
    pack: LayoutPack,
    styleBorder: BorderStroke?,
    fallbackBorder: BorderStroke?,
    borderOverride: BorderStroke? = null,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
): HudSurfaceBorderPolicy {
    val usesFrostedShader = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
    ) == ChromeSurfaceDecorationKind.FROSTED
    if (usesFrostedShader) {
        val overrideSolidColor = (borderOverride?.brush as? SolidColor)?.value
        return if (borderOverride != null && overrideSolidColor != null) {
            HudSurfaceBorderPolicy(
                surfaceBorder = null,
                rimBorderColor = overrideSolidColor,
                rimBorderWidth = borderOverride.width,
            )
        } else {
            HudSurfaceBorderPolicy(
                surfaceBorder = borderOverride,
                rimBorderColor = null,
                rimBorderWidth = 1.dp,
            )
        }
    }
    val toolPanelChrome = LookResolver.toolPanelChromeFor(pack)
    if (toolPanelChrome.frameOwnsOuterBorder) {
        val surfaceBorder = if (toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME) {
            null
        } else {
            borderOverride
        }
        return HudSurfaceBorderPolicy(
            surfaceBorder = surfaceBorder,
            rimBorderColor = null,
            rimBorderWidth = 1.dp,
        )
    }
    val needsLcarsFrame = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME || pack.look.card == CardStyle.CAP
    val resolvedSurfaceBorder = borderOverride
        ?: styleBorder
        ?: if (
            needsLcarsFrame ||
            (LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED && (hasContainerColorOverride || !glassEnabled))
        ) {
            fallbackBorder
        } else {
            null
        }
    return HudSurfaceBorderPolicy(
        surfaceBorder = resolvedSurfaceBorder,
        rimBorderColor = null,
        rimBorderWidth = 1.dp,
    )
}

internal fun resolveStargateChromeCornerRadii(
    cornerRadii: SurfaceCornerRadii?,
    cornerRadius: Dp?,
    bottomCornerRadius: Dp?,
    fallbackChamfer: Dp = 8.dp,
): SurfaceCornerRadii {
    if (cornerRadii != null) return cornerRadii
    val top = cornerRadius ?: fallbackChamfer
    val bottom = bottomCornerRadius ?: cornerRadius ?: fallbackChamfer
    return SurfaceCornerRadii.topBottom(top = top, bottom = bottom)
}

internal fun resolveCyberpunkChromeCornerRadii(
    cornerRadii: SurfaceCornerRadii?,
    cornerRadius: Dp?,
    bottomCornerRadius: Dp?,
    fallbackCutSize: Dp = 8.dp,
): SurfaceCornerRadii {
    if (cornerRadii != null) return cornerRadii
    val top = cornerRadius ?: fallbackCutSize
    val bottom = bottomCornerRadius ?: cornerRadius ?: fallbackCutSize
    return SurfaceCornerRadii.topBottom(top = top, bottom = bottom)
}

internal fun resolveHudSurfaceTopStripColor(
    accentColor: Color,
    surfaceBackground: Color,
): Color = ColorContrast.ensureMinContrast(
    fg = accentColor,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.WCAG_AA_CHROME,
)

/**
 * Resolves the [ArtDecoMetallicStyle] for shared chrome surfaces when [pack] uses
 * [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME], reading [LocalLinkpoint] metallic tokens alongside
 * reduced-motion and high-contrast accessibility state. Returns `null` for non-Art-Deco packs.
 */
@Composable
internal fun rememberChromeArtDecoMetallicStyle(
    pack: LayoutPack,
    accentColor: Color,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
): ArtDecoMetallicStyle? {
    if (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame != SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
        return null
    }
    val metallic = LocalLinkpoint.current.metallic
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    return remember(metallic, accentColor, reducedMotion, highContrast, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = accentColor,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            surfaceBackground = surfaceBackground,
        )
    }
}

/**
 * Composable entry point for [themedChromeSurfaceDecoration] that automatically resolves
 * [ArtDecoMetallicStyle] from [LocalLinkpoint] and accessibility state whenever [pack] uses
 * [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME].
 */
@Composable
internal fun Modifier.rememberThemedChromeSurfaceDecoration(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    glassAlpha: Float = 0.82f,
    containerColorOverride: Color? = null,
    bottomCornerRadius: Dp? = null,
    rimBorderColor: Color? = null,
    rimBorderWidth: Dp = 1.dp,
    cornerRadius: Dp? = null,
    drawRim: Boolean = true,
    glassEnabled: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier {
    val artDecoMetallicStyle = rememberChromeArtDecoMetallicStyle(
        pack = pack,
        accentColor = accentColor,
        surfaceBackground = containerColorOverride ?: colorScheme.surfaceContainerLow,
    )
    val highContrast = LocalLinkpointLook.current.highContrast
    return themedChromeSurfaceDecoration(
        pack = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        glassAlpha = glassAlpha,
        containerColorOverride = containerColorOverride,
        bottomCornerRadius = bottomCornerRadius,
        rimBorderColor = rimBorderColor,
        rimBorderWidth = rimBorderWidth,
        cornerRadius = cornerRadius,
        drawRim = drawRim,
        glassEnabled = glassEnabled,
        cornerRadii = cornerRadii,
        artDecoMetallicStyle = artDecoMetallicStyle,
        highContrast = highContrast,
    )
}

internal fun Modifier.themedChromeSurfaceDecoration(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    glassAlpha: Float = 0.82f,
    containerColorOverride: Color? = null,
    bottomCornerRadius: Dp? = null,
    rimBorderColor: Color? = null,
    rimBorderWidth: Dp = 1.dp,
    cornerRadius: Dp? = null,
    drawRim: Boolean = true,
    glassEnabled: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    artDecoMetallicStyle: ArtDecoMetallicStyle? = null,
    highContrast: Boolean = false,
): Modifier {
    val treatmentModifier = when (
        resolveChromeSurfaceDecorationKind(
            pack = pack,
            hasContainerColorOverride = containerColorOverride != null,
            glassEnabled = glassEnabled,
        )
    ) {
        ChromeSurfaceDecorationKind.FROSTED -> {
            val effectiveCornerRadius = cornerRadius ?: pack.cornerLarge
            themedLiquidGlass(
                cornerRadius = effectiveCornerRadius,
                alpha = glassAlpha,
                refractionStrength = 0.95f,
                bottomCornerRadius = bottomCornerRadius ?: effectiveCornerRadius,
                tintOverride = containerColorOverride,
                borderColor = rimBorderColor,
                rimWidth = rimBorderWidth,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.GLOSS -> {
            val glossCornerRadius = cornerRadius ?: if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
            frutigerAeroGloss(
                cornerRadius = glossCornerRadius,
                tint = containerColorOverride ?: colorScheme.surfaceContainerHigh,
                bottomCornerRadius = bottomCornerRadius ?: glossCornerRadius,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.AQUA_PORCELAIN -> {
            val porcelainCornerRadius = cornerRadius ?: if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
            macAquaPorcelainSurface(
                cornerRadius = porcelainCornerRadius,
                bottomCornerRadius = bottomCornerRadius ?: porcelainCornerRadius,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.BEVEL -> if (LookResolver.isSharpBevel(pack)) {
            val retroBevel = LookResolver.retroControlBevelFor(pack)
            bevel3DFrame(
                raised = retroBevel.raisedPolarity,
                thickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp,
                doubleBevel = retroBevel.doubleBevel,
            )
        } else {
            val bevelCornerRadius = cornerRadius ?: pack.cornerLarge
            roundedTactileBevel(
                cornerRadius = bevelCornerRadius,
                bottomCornerRadius = bottomCornerRadius ?: bevelCornerRadius,
                raised = true,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.STANDARD -> this
    }
    return when (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame) {
        SurfaceCornerFrame.PIP_BOY_BRACKETS -> treatmentModifier.pipBoyCornerBrackets(color = accentColor)

        SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> {
            val tactical = stargateTacticalColors(
                colorScheme = colorScheme,
                accentColor = accentColor,
                surfaceBackground = containerColorOverride ?: colorScheme.surfaceContainerLow,
            )
            treatmentModifier.stargateTacticalFrame(
                borderColor = tactical.border,
                chevronColor = tactical.chevronActive,
                chamferSize = 8.dp,
                cornerRadii = resolveStargateChromeCornerRadii(
                    cornerRadii = cornerRadii,
                    cornerRadius = cornerRadius,
                    bottomCornerRadius = bottomCornerRadius,
                ),
            )
        }

        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> {
            val tactical = cyberpunkTacticalColors(
                colorScheme = colorScheme,
                accentColor = accentColor,
                surfaceBackground = containerColorOverride ?: colorScheme.surfaceContainerLow,
                highContrast = highContrast,
            )
            treatmentModifier.cyberpunkCornerTicks(
                color = tactical.tick,
                cornerRadii = resolveCyberpunkChromeCornerRadii(
                    cornerRadii = cornerRadii,
                    cornerRadius = cornerRadius,
                    bottomCornerRadius = bottomCornerRadius,
                ),
            )
        }

        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
            val resolvedStyle = artDecoMetallicStyle ?: resolveArtDecoMetallicStyle(
                metallic = null,
                fallbackAccent = accentColor,
                surfaceBackground = containerColorOverride ?: colorScheme.surfaceContainerLow,
            )
            treatmentModifier.artDecoSteppedFrame(
                style = resolvedStyle,
                drawOuterPerimeter = drawRim,
            )
        }

        SurfaceCornerFrame.NONE -> treatmentModifier
    }
}

@Composable
internal fun PanelLeadingDecoration(
    badge: PanelLeadingBadge,
    accentColor: Color,
) {
    when (badge) {
        PanelLeadingBadge.NONE -> Unit

        PanelLeadingBadge.ORBITAL_DOT -> {
            val badgeShape = LocalLinkpointLook.current.badgeShape
            Box(
                Modifier
                    .size(width = 10.dp, height = 10.dp)
                    .clip(badgeShape)
                    .background(accentColor),
            )
        }

        PanelLeadingBadge.STARGATE_CHEVRON -> Box(
            Modifier
                .size(width = 14.dp, height = 6.dp)
                .clip(ChamferedCornerShape(2.dp))
                .background(accentColor),
        )

        PanelLeadingBadge.WINAMP_BAR -> Box(
            Modifier
                .width(12.dp)
                .height(4.dp)
                .background(accentColor.copy(alpha = 0.7f)),
        )

        PanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS -> MacAquaTrafficLights()

        PanelLeadingBadge.M3_PILL -> {
            val badgeShape = LocalLinkpointLook.current.badgeShape
            Box(
                Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .clip(badgeShape)
                    .background(accentColor),
            )
        }

        PanelLeadingBadge.PSP_DOT -> Box(
            Modifier
                .size(8.dp)
                .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                .background(accentColor)
                .testTag("panel_leading_psp_dot")
                .clearAndSetSemantics {},
        )

        PanelLeadingBadge.CYBERPUNK_BRACKET -> Row(
            modifier = Modifier.clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 4.dp, height = 14.dp)
                    .clip(ChamferedCornerShape(1.5.dp))
                    .background(accentColor),
            )
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier
                    .size(width = 6.dp, height = 2.dp)
                    .background(accentColor.copy(alpha = 0.85f)),
            )
        }

        PanelLeadingBadge.ART_DECO_DIAMOND -> Text(
            text = "◆",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
internal fun PanelDividerRule(style: PanelChromeStyle) {
    when (style.divider) {
        PanelDividerStyle.NONE -> Unit

        PanelDividerStyle.SINGLE -> ThemedHorizontalDivider(
            thickness = style.dividerThickness,
            color = style.dividerColor,
        )

        PanelDividerStyle.DOUBLE_EDITORIAL -> ThemedHorizontalDivider(
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
        )

        PanelDividerStyle.ART_DECO_RULE -> {
            val panelBg = if (style.containerColor.alpha > 0f) {
                style.containerColor
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
            ArtDecoRuleHeaderDivider(
                modifier = Modifier.testTag("panel_art_deco_rule_divider"),
                metallic = LocalLinkpoint.current.metallic,
                fallbackAccent = MaterialTheme.colorScheme.primary,
                showSteppedTicks = true,
                surfaceBackground = panelBg,
            )
        }
    }
}

/**
 * Optional ambient [FocusRequester] provided by a non-modal drawer host (such as `WorldScreen`)
 * so the outer [ThemedToolPanel] heading automatically receives initial focus on open, while
 * nested panels inside `content` reset it to `null` to avoid focus collisions.
 */
val LocalPanelHeaderFocusRequester = staticCompositionLocalOf<FocusRequester?> { null }

/**
 * Computes WCAG 2.2 AA (>= 4.5:1) content foreground and opaque reference background for
 * [ThemedHudSurface] across all [LayoutPack] styles, supporting both default pack surfaces
 * and semantic container overrides (e.g. warning/error strips).
 */
internal fun hudSurfaceColors(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    resolvedLook: ResolvedLook? = null,
    glassEnabled: Boolean = true,
): Pair<Color, Color> {
    val resolved = resolveLookOrDefault(pack, colorScheme, extra, resolvedLook)
    val surfaceTreatment = LookResolver.surfaceTreatmentFor(pack)
    val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED
    val isGloss = surfaceTreatment == SurfaceTreatment.GLOSS
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val baseBg = when {
        containerColorOverride != null -> containerColorOverride.copy(alpha = 1f)
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> colorScheme.background
        pack.navChrome == NavChrome.BOTTOM_TERMINAL || pack.navChrome == NavChrome.PIP_BOY -> colorScheme.background
        isFrosted || isGloss -> colorScheme.surfaceContainerHigh
        else -> resolved.viewportOverlaySurface.copy(alpha = 1f)
    }
    val refBg = if (isGloss) {
        ColorContrast.aeroGlossCompositedSurface(base = baseBg, highlight = glossHighlight)
    } else {
        baseBg
    }
    val preferredFg = contentColorOverride ?: colorScheme.onSurface
    val fg = when {
        isFrosted && glassEnabled -> {
            val isLight = if (containerColorOverride == null) {
                extra?.isLight ?: (ColorContrast.relativeLuminance(baseBg) >= 0.35)
            } else {
                ColorContrast.highestContrastAnchor(baseBg) == ColorContrast.anchorInk(isLight = true)
            }
            val frostedBaseTint = if (resolved.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseBg,
                    overlayColor = resolved.paletteOverlayColor,
                    overlayOpacity = resolved.paletteOverlayOpacity,
                    overlayBlendMode = resolved.paletteOverlayBlendMode,
                )
            } else {
                baseBg
            }
            val frostedHudTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = frostedBaseTint,
                alpha = 0.82f,
                highlight = glossHighlight,
                isLight = isLight,
                refractionStrength = 0.95f,
            )
            val frostedHudEnvelope = listOf(refBg) +
                frostedPanelCompositeEnvelope(
                    baseSurface = baseBg,
                    colorScheme = colorScheme,
                    extra = extra,
                    isLightOverride = isLight,
                ) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedHudTint,
                    highlight = glossHighlight,
                    isLight = isLight,
                    refractionStrength = 0.95f,
                )
            val preferred = preferredFg.copy(alpha = 1f)
            val alternate = colorScheme.onSurface.copy(alpha = 1f)
            when {
                frostedHudEnvelope.all { ColorContrast.contrastRatio(preferred, it) >= ColorContrast.WCAG_AA_TEXT } -> preferred

                frostedHudEnvelope.all { ColorContrast.contrastRatio(alternate, it) >= ColorContrast.WCAG_AA_TEXT } -> alternate

                else -> ColorContrast.ensureMinContrastAgainstAll(
                    fg = preferred,
                    backgrounds = frostedHudEnvelope,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        isGloss -> ColorContrast.bestOnGlossedColor(
            base = baseBg,
            highlight = glossHighlight,
            preferred = preferredFg,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )

        else -> ColorContrast.bestOnColor(
            container = refBg,
            preferred = preferredFg,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    return fg to refBg
}

/**
 * Compact theme-adapted HUD surface container for lightweight cards, telemetry strips, and
 * persistent viewport overlays that reuse [panelChromeStyle] tokens (shape, container color,
 * border, elevation, and pack decorators) without a full [ThemedToolPanel] header bar.
 */
@Composable
fun ThemedHudSurface(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    borderOverride: BorderStroke? = null,
    shapeOverride: Shape? = null,
    shadowElevationOverride: Dp? = null,
    showTopStrip: Boolean = false,
    paneTitle: String? = null,
    onDismissRequest: (() -> Unit)? = null,
    content: @Composable () -> Unit,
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
    val (contentColor, _) = hudSurfaceColors(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        containerColorOverride = containerColorOverride,
        contentColorOverride = contentColorOverride,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val effectiveContainerColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = containerColorOverride ?: style.containerColor,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
    )
    val isLcarsHud = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME || pack.look.card == CardStyle.CAP
    val lcarsFallbackBorder = if (isLcarsHud) {
        val rawBorderColor = if (resolvedLook.cardAccentBarColor != Color.Transparent) {
            accentColor
        } else {
            resolvedLook.outlinedButtonBorder
        }
        val contrastBorderColor = ColorContrast.ensureMinContrast(
            rawBorderColor,
            effectiveContainerColor.copy(alpha = 1f),
            ColorContrast.WCAG_AA_CHROME,
        )
        resolvedLook.borderStroke(
            color = contrastBorderColor,
            width = resolvedLook.lcars.hudSurfaceBorderWidth,
        )
    } else {
        null
    }
    val borderPolicy = resolveHudSurfaceBorderPolicy(
        pack = pack,
        styleBorder = style.border,
        fallbackBorder = resolvedLook.viewportOverlayBorder
            ?: resolvedLook.panelBorder
            ?: lcarsFallbackBorder
            ?: resolvedLook.borderStroke(color = cs.outlineVariant, width = 1.dp),
        borderOverride = borderOverride,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val overlayAccessibilityModifier = Modifier
        .then(
            if (!paneTitle.isNullOrBlank()) {
                Modifier.accessibleOverlayPane(paneTitle)
            } else {
                Modifier
            },
        )
        .then(
            if (onDismissRequest != null) {
                Modifier.onPreviewKeyEvent { keyEvent ->
                    if (
                        keyEvent.key == Key.Escape &&
                        shouldDismissOverlayOnKeyEvent(
                            key = keyEvent.key,
                            type = keyEvent.type,
                            canDismiss = true,
                        )
                    ) {
                        currentOnDismissRequest?.invoke()
                        true
                    } else {
                        false
                    }
                }
            } else {
                Modifier
            },
        )
    val overrideCornerRadii = resolveHudSurfaceOverrideCornerRadii(shapeOverride)
    val surfaceModifier = modifier
        .then(overlayAccessibilityModifier)
        .rememberThemedChromeSurfaceDecoration(
            pack = pack,
            accentColor = accentColor,
            colorScheme = cs,
            glassAlpha = 0.82f,
            containerColorOverride = containerColorOverride,
            bottomCornerRadius = overrideCornerRadii?.bottomStart,
            rimBorderColor = borderPolicy.rimBorderColor,
            rimBorderWidth = borderPolicy.rimBorderWidth,
            cornerRadius = overrideCornerRadii?.topStart,
            drawRim = borderPolicy.surfaceBorder == null,
            glassEnabled = glassEnabled,
            cornerRadii = overrideCornerRadii,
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
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
    ) == ChromeSurfaceDecorationKind.FROSTED

    ThemedSurface(
        modifier = surfaceModifier,
        role = ThemedSurfaceRole.PANEL,
        shape = shapeOverride ?: style.shape,
        containerColor = effectiveContainerColor,
        contentColor = contentColor,
        border = borderPolicy.surfaceBorder,
        useDefaultBorder = false,
        tonalElevation = elevation.tonal,
        shadowElevation = shadowElevationOverride ?: elevation.shadow,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
    ) {
        FrostedBackdropScope(
            active = isFrostedHost,
            containerTint = containerColorOverride ?: cs.surfaceContainerHigh,
            rawContentColor = contentColor,
            glassAlpha = 0.82f,
            refractionStrength = 0.95f,
        ) {
            if (showTopStrip && style.topStripHeight > 0.dp) {
                val topStripBg = if (effectiveContainerColor.alpha > 0f) {
                    effectiveContainerColor
                } else {
                    containerColorOverride ?: style.containerColor
                }
                val clampedTopStripColor = resolveHudSurfaceTopStripColor(
                    accentColor = accentColor,
                    surfaceBackground = topStripBg,
                )
                Column {
                    Box(Modifier.fillMaxWidth().height(style.topStripHeight).background(clampedTopStripColor))
                    content()
                }
            } else {
                content()
            }
        }
    }
}

/**
 * Framed wireframe terminal banner with a `1.dp` contrast-verified border, a bold `>` prompt
 * cue, and a bottom rule matching the Terminal layout grid language.
 */
@Composable
fun ThemedTerminalBanner(
    label: String,
    modifier: Modifier = Modifier,
) {
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerSurface = look.headerBackground
    val borderColor = ColorContrast.ensureMinContrast(
        cs.primary,
        bannerSurface,
        ColorContrast.WCAG_AA_CHROME,
    )
    val promptTextColor = ColorContrast.ensureMinContrast(
        look.headerForeground,
        bannerSurface,
        ColorContrast.WCAG_AA_TEXT,
    )
    val bannerLabel = label
        .removePrefix("//")
        .trimStart()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = bannerSurface,
            border = look.borderStroke(borderColor, width = layout.borderWidth.coerceAtLeast(1.dp)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Text(
                    text = ">",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = promptTextColor,
                )
                Text(
                    text = bannerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = promptTextColor,
                )
            }
        }
        ThemedHorizontalDivider()
    }
}

/**
 * Minimum visible body viewport height required before [ThemedToolPanel] unpins its header and
 * footer into a single unified vertical scroll container on bounded compact-height viewports.
 * Matches `MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP` in `LayoutInvariantChecker`.
 */
internal val COMPACT_CHROME_MIN_BODY_HEIGHT_DP: Dp = 72.dp

/**
 * `true` while an enclosing [ThemedToolPanel] has switched to unified vertical scrolling on a
 * compact-height viewport so child panes can avoid nested unbounded `verticalScroll` or `weight(1f)`.
 */
internal val LocalCompactChromeUnifiedScroll = compositionLocalOf { false }

/**
 * Pure clamp for sheet/list [minHeight] and [maxHeight] bounds against an available viewport
 * [availableMaxHeight] (for example `BoxWithConstraintsScope.maxHeight`).
 *
 * When [availableMaxHeight] is finite, `effectiveMax` never exceeds [availableMaxHeight] and
 * `effectiveMin` never exceeds `effectiveMax`, preventing hardcoded floors from clipping controls
 * on compact-height landscape or IME-open screens.
 */
internal fun clampHeightBoundsToViewport(
    availableMaxHeight: Dp,
    minHeight: Dp = Dp.Unspecified,
    maxHeight: Dp = Dp.Unspecified,
): Pair<Dp, Dp> {
    if (!availableMaxHeight.isSpecified || availableMaxHeight == Dp.Infinity) {
        return minHeight to maxHeight
    }
    val boundedAvailable = availableMaxHeight.coerceAtLeast(0.dp)
    val effectiveMax = if (maxHeight.isSpecified) {
        maxHeight.coerceAtMost(boundedAvailable)
    } else {
        boundedAvailable
    }
    val effectiveMin = if (minHeight.isSpecified) {
        minHeight.coerceAtMost(effectiveMax)
    } else {
        Dp.Unspecified
    }
    return effectiveMin to effectiveMax
}

/**
 * Applies [heightIn] with [minHeight] and [maxHeight] clamped to [availableMaxHeight] so sheets
 * and lists never force a minimum height larger than the visible viewport.
 */
internal fun Modifier.viewportBoundedHeightIn(
    availableMaxHeight: Dp,
    minHeight: Dp = Dp.Unspecified,
    maxHeight: Dp = Dp.Unspecified,
): Modifier {
    val (clampedMin, clampedMax) = clampHeightBoundsToViewport(
        availableMaxHeight = availableMaxHeight,
        minHeight = minHeight,
        maxHeight = maxHeight,
    )
    return heightIn(min = clampedMin, max = clampedMax)
}

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint [LayoutPack]s and all Ktheme palettes without a single hardcoded color.
 */
@Composable
fun ThemedToolPanel(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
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
    headerFocusRequester: FocusRequester? = LocalPanelHeaderFocusRequester.current,
    scrollableBody: Boolean = false,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    embeddedInSheet: Boolean = false,
    playCloseSound: Boolean = !embeddedInSheet && !LocalModalTransitionAudioActive.current,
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
    )
    val baseSurfaceModifier = modifier.semantics { paneTitle = title }
    val surfaceModifier = baseSurfaceModifier.rememberThemedChromeSurfaceDecoration(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        glassAlpha = 0.82f,
        drawRim = effectiveBorder == null,
        glassEnabled = glassEnabled,
    )

    val panelColumn: @Composable (Modifier) -> Unit = { colModifier ->
        val containerModifier = colModifier.then(
            if (!embeddedInSheet && style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
        )
        val headerSlot: @Composable () -> Unit = {
            PanelChromeHeader(
                title = title,
                style = style,
                accentColor = accentColor,
                titleModifier = Modifier.then(
                    if (headerFocusRequester != null) {
                        Modifier.linkpointFocusableHeader(headerFocusRequester)
                    } else {
                        Modifier.semantics { heading() }
                    },
                ),
                hasFocusableHeaderPadding = headerFocusRequester != null,
                subtitle = subtitle,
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
                headerActions = headerActions,
            )
        }
        val maxMeasure = resolvePanelReadingMeasure(
            lookMeasure = resolvedLook.measure,
            applyReadingMeasure = applyReadingMeasure,
            widthPolicy = widthPolicy,
        )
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
                    content()
                }
            }
        }
        val footerSlot: (@Composable () -> Unit)? = footer?.let { footerContent ->
            {
                val layoutDirection = LocalLayoutDirection.current
                val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                val effectiveSpacing = bodySpacingOverride ?: style.bodySpacing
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
                                    bottom = effectivePadding.calculateBottomPadding(),
                                ),
                            verticalArrangement = Arrangement.spacedBy(effectiveSpacing),
                        ) {
                            CompositionLocalProvider(LocalPanelHeaderFocusRequester provides null) {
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
                val minBodyHeightPx = with(LocalDensity.current) { compactMinBodyHeight.roundToPx() }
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

    if (embeddedInSheet) {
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
                Text(
                    text = style.formatTitle(title),
                    style = style.titleStyle,
                    color = style.titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = effectiveTitleModifier,
                )
                if (showSubtitleInHeader) {
                    Text(
                        text = style.formatSubtitle(subtitle.orEmpty()),
                        style = style.subtitleStyle,
                        color = style.headerSubtitleColor,
                        maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                        overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                    )
                }
            }
            if (includeInlineActions && headerActions != null) {
                CompositionLocalProvider(LocalContentColor provides style.closeIconTint) {
                    headerActions()
                }
            }
            if (isCollapsible) {
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else LinkpointIcons.Nav.ChevronRight,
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
                    CompositionLocalProvider(LocalContentColor provides style.closeIconTint) {
                        headerActions()
                    }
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
            Text(
                text = style.formatSubtitle(subtitle),
                style = style.subtitleStyle,
                color = style.subtitleColor,
                modifier = Modifier.padding(style.subtitleBelowPadding),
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

internal val PANEL_HEADER_COMPACT_BREAKPOINT: Dp = 340.dp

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
            imageVector = if (collapsed) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (collapsed) {
                expandContentDescription
            } else {
                collapseContentDescription
            },
        )
    }
}

private fun resolveActiveChipBackground(
    accent: Color,
    isGlossed: Boolean,
    colorScheme: ColorScheme,
    extra: LinkpointColors?,
    highContrast: Boolean,
): Color {
    val rawBg = accent.copy(alpha = 1f)
    if (!highContrast) return rawBg
    val textFloor = ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
    if (isGlossed) {
        val highlight = ColorContrast.specularHighlightFor(colorScheme, extra)
        val glossed = ColorContrast.aeroGlossCompositedSurface(rawBg, highlight)
        val whiteOk = ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg) >= textFloor &&
            ColorContrast.contrastRatio(ColorContrast.WHITE, glossed) >= textFloor
        val blackOk = ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg) >= textFloor &&
            ColorContrast.contrastRatio(ColorContrast.BLACK, glossed) >= textFloor
        if (whiteOk || blackOk) return rawBg
        val contrastTarget = if (ColorContrast.relativeLuminance(rawBg) < 0.25) {
            ColorContrast.WHITE
        } else {
            ColorContrast.BLACK
        }
        var adjusted = ColorContrast.ensureMinContrast(
            fg = rawBg,
            bg = contrastTarget,
            minRatio = textFloor,
        )
        val adjustedGlossed = ColorContrast.aeroGlossCompositedSurface(adjusted, highlight)
        if (ColorContrast.contrastRatio(contrastTarget, adjustedGlossed) < textFloor) {
            adjusted = ColorContrast.ensureMinContrast(
                fg = adjusted,
                bg = contrastTarget,
                minRatio = textFloor + 1.5,
            )
        }
        return adjusted
    }
    val maxPossible = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg),
        ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg),
    )
    if (maxPossible >= textFloor) return rawBg
    val contrastTarget = if (ColorContrast.relativeLuminance(rawBg) < 0.18) {
        ColorContrast.WHITE
    } else {
        ColorContrast.BLACK
    }
    return ColorContrast.ensureMinContrast(
        fg = rawBg,
        bg = contrastTarget,
        minRatio = textFloor,
    )
}

/**
 * Computes the foreground and opaque reference background for [ThemedHudChip] in both
 * active and inactive states across all [NavChrome] styles via exhaustive [LookResolver.hudChipChromeFor].
 */
internal fun hudChipColors(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Pair<Color, Color> {
    val chipChrome = LookResolver.hudChipChromeFor(navChrome)
    val textFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    if (active) {
        val isGlossed = chipChrome.inactiveColorRole == HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH
        val bg = resolveActiveChipBackground(
            accent = accent,
            isGlossed = isGlossed,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
        val fg = if (isGlossed) {
            activeGlossedAccentForeground(bg, colorScheme, extra, minRatio = textFloor)
        } else {
            activeAccentForeground(bg, colorScheme, extra, minRatio = textFloor)
        }
        return fg to bg
    }
    return when (chipChrome.inactiveColorRole) {
        HudChipInactiveColorRole.ACCENT_ON_BACKGROUND -> {
            val fg = ColorContrast.ensureMinContrast(accent, colorScheme.background, textFloor)
            fg to colorScheme.background
        }

        HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerLow, textFloor)
            fg to colorScheme.surfaceContainerLow
        }

        HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW -> {
            val fg = ColorContrast.ensureMinContrast(accent, colorScheme.surfaceContainerLow, textFloor)
            fg to colorScheme.surfaceContainerLow
        }

        HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = if (glassEnabled && !highContrast) {
                val backgrounds = listOf(colorScheme.surfaceContainerHigh) + frostedChipCompositeEnvelope(
                    baseSurface = colorScheme.surfaceContainerHigh,
                    colorScheme = colorScheme,
                    extra = extra,
                )
                ColorContrast.ensureMinContrastAgainstAll(
                    colorScheme.onSurface,
                    backgrounds,
                    textFloor,
                )
            } else {
                ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerHigh, textFloor)
            }
            fg to colorScheme.surfaceContainerHigh
        }

        HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = ColorContrast.bestOnGlossedColor(
                base = colorScheme.surfaceContainerHigh,
                highlight = ColorContrast.specularHighlightFor(colorScheme, extra),
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = textFloor,
            )
            fg to colorScheme.surfaceContainerHigh
        }

        HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerHigh, textFloor)
            fg to colorScheme.surfaceContainerHigh
        }
    }
}

/**
 * Computes the high-contrast border / accent-bar color for an active stateful [ThemedHudChip]
 * so the non-color active indicator (`2.dp` border on framed [NavChrome] packs or `3.dp` bottom
 * bar on [NavChrome.TOP_PIVOT]) meets WCAG contrast across every palette × layout pair.
 */
internal fun hudChipActiveBorderColor(
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Color {
    val isGlossed = LookResolver.hudChipChromeFor(navChrome).borderColorRole == HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE
    val bg = resolveActiveChipBackground(
        accent = accent,
        isGlossed = isGlossed,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = highContrast,
    )
    val minRatio = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    return if (isGlossed) {
        activeGlossedAccentForeground(bg, colorScheme, extra, minRatio = minRatio)
    } else {
        activeAccentForeground(bg, colorScheme, extra, minRatio = minRatio)
    }
}

/**
 * Returns the active visual cue thickness for a stateful [ThemedHudChip] under [navChrome]
 * from [LookResolver.hudChipChromeFor]: `3.dp` bottom bar for [NavChrome.TOP_PIVOT], `1.dp`
 * wireframe border for [NavChrome.BRUTALIST] and [NavChrome.BOTTOM_TERMINAL], and `2.dp` active
 * border for all other framed packs.
 */
internal fun hudChipActiveCueThickness(navChrome: NavChrome): Dp = LookResolver.hudChipChromeFor(navChrome).activeCueThickness

/**
 * Computes the WCAG 2.2 SC 1.4.11 (>= 3.0:1, or >= 4.5:1 in high-contrast mode) border color for
 * [ThemedHudChip] across all [NavChrome] styles via exhaustive [LookResolver.hudChipChromeFor],
 * including [NavChrome.TOP_PIVOT], [NavChrome.LIQUID_GLASS], and [NavChrome.FRUTIGER_AERO].
 */
internal fun hudChipBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Color {
    val chipChrome = LookResolver.hudChipChromeFor(navChrome)
    val chromeFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val referenceBg = if (active) {
        resolveActiveChipBackground(
            accent = accent,
            isGlossed = chipChrome.borderColorRole == HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
    } else {
        when (chipChrome.inactiveColorRole) {
            HudChipInactiveColorRole.ACCENT_ON_BACKGROUND -> colorScheme.background

            HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW,
            HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW,
            -> colorScheme.surfaceContainerLow

            HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH,
            HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
            HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            -> colorScheme.surfaceContainerHigh
        }
    }
    return when (chipChrome.borderColorRole) {
        HudChipBorderColorRole.ACCENT_ALWAYS -> if (highContrast) {
            ColorContrast.ensureMinContrast(fg = accent, bg = referenceBg, minRatio = chromeFloor)
        } else {
            accent
        }

        HudChipBorderColorRole.OUTLINE_VARIANT_ALWAYS -> if (highContrast) {
            ColorContrast.ensureMinContrast(fg = colorScheme.outlineVariant, bg = referenceBg, minRatio = chromeFloor)
        } else {
            colorScheme.outlineVariant
        }

        HudChipBorderColorRole.ACCENT_WHEN_ACTIVE -> {
            val raw = if (active) accent else colorScheme.outlineVariant
            if (highContrast) {
                ColorContrast.ensureMinContrast(fg = raw, bg = referenceBg, minRatio = chromeFloor)
            } else {
                raw
            }
        }

        HudChipBorderColorRole.FROSTED_ACCENT_WHEN_ACTIVE -> when {
            active -> if (highContrast) {
                ColorContrast.ensureMinContrast(fg = accent, bg = referenceBg, minRatio = chromeFloor)
            } else {
                accent
            }

            glassEnabled && !highContrast -> ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outlineVariant,
                backgrounds = listOf(colorScheme.surfaceContainerHigh) + frostedChipCompositeEnvelope(
                    baseSurface = colorScheme.surfaceContainerHigh,
                    colorScheme = colorScheme,
                    extra = extra,
                ),
                minRatio = chromeFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                fg = colorScheme.outlineVariant,
                bg = colorScheme.surfaceContainerHigh,
                minRatio = chromeFloor,
            )
        }

        HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE -> {
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
            if (active) {
                ColorContrast.ensureMinContrastAgainstBoth(
                    fg = accent,
                    bg1 = referenceBg,
                    bg2 = ColorContrast.aeroGlossCompositedSurface(referenceBg, glossHighlight),
                    minRatio = chromeFloor,
                )
            } else {
                val backgrounds = if (highContrast) {
                    listOf(
                        colorScheme.surfaceContainerHigh,
                        ColorContrast.aeroGlossCompositedSurface(colorScheme.surfaceContainerHigh, glossHighlight),
                    )
                } else {
                    listOf(
                        colorScheme.background,
                        colorScheme.surface,
                        colorScheme.surfaceContainerHigh,
                        ColorContrast.aeroGlossCompositedSurface(colorScheme.surfaceContainerHigh, glossHighlight),
                    )
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.outlineVariant,
                    backgrounds = backgrounds,
                    minRatio = chromeFloor,
                )
            }
        }
    }
}

internal data class HudChipBorderPolicy(
    val modifierBorder: BorderStroke?,
    val rimBorderColor: Color?,
    val rimBorderWidth: Dp,
)

internal fun resolveHudChipBorderPolicy(
    pack: LayoutPack,
    isActive: Boolean,
    effectiveBorder: BorderStroke?,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
): HudChipBorderPolicy {
    val usesFrostedChipRim = LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost
    val solidColor = (effectiveBorder?.brush as? SolidColor)?.value
    return if (usesFrostedChipRim && (effectiveBorder == null || solidColor != null)) {
        HudChipBorderPolicy(
            modifierBorder = null,
            rimBorderColor = solidColor,
            rimBorderWidth = effectiveBorder?.width ?: 1.dp,
        )
    } else if (LookResolver.retroControlBevelFor(pack).enabled) {
        HudChipBorderPolicy(
            modifierBorder = null,
            rimBorderColor = null,
            rimBorderWidth = 1.dp,
        )
    } else {
        HudChipBorderPolicy(
            modifierBorder = effectiveBorder,
            rimBorderColor = null,
            rimBorderWidth = 1.dp,
        )
    }
}

/**
 * Resolves a WCAG 2.2 SC 1.4.11 (>= 3.0:1) border color for floating 3D HUD icon buttons
 * (such as [WorldZenToggleButton]) built on [hudChipBorderColor], ensuring reliable edge
 * separation against both [colorScheme.surface] and matching bright/dark 3D scene backdrops.
 */
internal fun resolveHudFloatingButtonBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
): Color {
    val baseBorder = hudChipBorderColor(
        active = active,
        accent = accent,
        navChrome = navChrome,
        colorScheme = colorScheme,
    )
    // Extreme scene backdrop for the contrast math only (pure white/black),
    // never a rendered UI color, so no theme token applies.
    val matchingExtremeBackdrop = if (ColorContrast.relativeLuminance(colorScheme.surface) >= 0.5) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    return ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = colorScheme.surface,
        bg2 = matchingExtremeBackdrop,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
}

internal data class HudIconButtonTokens(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val drawExplicitBorder: Boolean,
    val shape: Shape,
)

internal fun shouldDrawHudIconButtonExplicitBorder(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
): Boolean = !(surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled)

internal fun resolveHudIconButtonTokens(
    active: Boolean,
    accent: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
    recessed: Boolean = false,
): HudIconButtonTokens {
    if (recessed) {
        val recessedColors = colorScheme.hudRecessedOverlayColors(look)
        val contentColor = if (active) {
            colorScheme.hudRecessedOverlayContentColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        val borderColor = if (active) {
            colorScheme.hudRecessedOverlayBorderColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
        return HudIconButtonTokens(
            containerColor = recessedColors.surface,
            contentColor = contentColor,
            borderColor = borderColor,
            borderWidth = look.hudOverlayBorderWidth,
            drawExplicitBorder = true,
            shape = look.buttonShape,
        )
    }
    val containerColor = when {
        active -> colorScheme.primaryContainer
        look.surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled -> colorScheme.surface.copy(alpha = 1f)
        else -> colorScheme.hudOverlaySurface(look, colorScheme.surface)
    }
    val contentColor = if (active) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val baseBorder = resolveHudFloatingButtonBorderColor(
        active = active,
        accent = accent,
        navChrome = look.navChrome,
        colorScheme = if (active) {
            colorScheme.copy(surface = containerColor.copy(alpha = 1f))
        } else {
            colorScheme
        },
    )
    val containerOpaque = containerColor.copy(alpha = 1f)
    // Geometric contrast midpoint between pure black and pure white is luminance ~0.18:
    // L >= 0.18 already exceeds 3.0:1 vs Black (so border must contrast vs White),
    // while L < 0.18 already exceeds 3.0:1 vs White (so border must contrast vs Black).
    val extremeBackdrop = if (ColorContrast.relativeLuminance(containerOpaque) >= 0.18) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = containerOpaque,
        bg2 = extremeBackdrop,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return HudIconButtonTokens(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        borderWidth = look.hudOverlayBorderWidth,
        drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
            surfaceTreatment = look.surfaceTreatment,
            glassEnabled = glassEnabled,
        ),
        shape = look.buttonShape,
    )
}

/**
 * Shared floating 3D HUD icon button primitive that enforces 48.dp minimum touch targets,
 * pack-native [ResolvedLook.buttonShape], active/inactive overlay fills, and WCAG 2.2 AA
 * (`>= 3.0:1`) edge separation over bright and dark 3D viewports while delegating rim rendering
 * to frosted glass when active.
 */
@Composable
fun ThemedHudIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    recessed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = resolveHudIconButtonTokens(
        active = active,
        accent = accent,
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        recessed = recessed,
    )
    val borderModifier = if (tokens.drawExplicitBorder) {
        Modifier.themedBorder(color = tokens.borderColor, width = tokens.borderWidth, shape = tokens.shape)
    } else {
        Modifier
    }
    ThemedFilledTonalIconButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(
                minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            )
            .then(borderModifier),
        enabled = enabled,
        shape = tokens.shape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = tokens.containerColor,
            contentColor = tokens.contentColor,
        ),
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        active = active,
        drawBevelRim = !tokens.drawExplicitBorder,
        content = content,
    )
}

/** Theme-adapted compact action pill/tile for the 3D HUD cockpit and toolbars. */
internal fun hudChipUsesShaderBackdrop(
    pack: LayoutPack,
    isActive: Boolean,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
): Boolean = when {
    LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost -> true

    pack.navChrome == NavChrome.FRUTIGER_AERO -> true

    pack.navChrome == NavChrome.MAC_AQUA && isActive -> true

    else -> false
}

internal fun hudChipFrostedGlassAlpha(
    enabled: Boolean,
    hudOverlaySurfaceAlpha: Float = HUD_OVERLAY_SURFACE_ALPHA,
): Float = if (enabled) {
    0.74f
} else {
    hudOverlaySurfaceAlpha.coerceIn(HUD_OVERLAY_SURFACE_ALPHA, 1f)
}

internal fun hudChipFrostedCornerRadius(pack: LayoutPack): Dp = if (pack.look.chips || pack.look.card == CardStyle.FROSTED) {
    999.dp
} else {
    pack.cornerSmall.coerceAtLeast(6.dp)
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a non-null
 * [ThemedHudSurface] `shapeOverride`. Returns `null` when [shapeOverride] is `null` (preserving
 * the default `pack.cornerLarge` fallback) or when [shapeOverride] is neither [RectangleShape]
 * nor a [CornerBasedShape].
 */
internal fun resolveHudSurfaceOverrideCornerRadii(shapeOverride: Shape?): SurfaceCornerRadii? {
    if (shapeOverride == null) return null
    if (shapeOverride == RectangleShape) return SurfaceCornerRadii.Zero
    if (shapeOverride is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shapeOverride.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shapeOverride.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shapeOverride.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shapeOverride.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    return null
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a chip's
 * [shape] so [Modifier.frutigerAeroGloss] and [Modifier.roundedTactileBevel] conform to both
 * default chip shapes and custom shape overrides (such as `DesktopCameraHud`'s `buttonShape`).
 */
internal fun resolveHudChipGlossCornerRadii(
    pack: LayoutPack,
    shape: Shape,
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    val fallback = if (pack.look.chips) 999.dp else pack.cornerSmall.coerceAtLeast(0.dp)
    return SurfaceCornerRadii.all(fallback)
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a chip's
 * [shape] so frosted [Modifier.themedLiquidGlass] chips conform to both default pack shapes
 * and custom shape overrides (such as `DesktopCameraHud`'s `buttonShape`).
 */
internal fun resolveHudChipFrostedCornerRadii(
    pack: LayoutPack,
    shape: Shape,
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    return SurfaceCornerRadii.all(hudChipFrostedCornerRadius(pack))
}

internal fun hudChipBackgroundColor(
    pack: LayoutPack,
    isActive: Boolean,
    enabled: Boolean,
    activeBaseBg: Color,
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens? = null,
): Color {
    if (
        hudChipUsesShaderBackdrop(
            pack = pack,
            isActive = isActive,
            glassEnabled = glassEnabled,
            inFrostedBackdropHost = inFrostedBackdropHost,
        )
    ) {
        return Color.Transparent
    }
    if (!enabled) {
        val resolvedTokens = stateTokens ?: ThemedControlStateTokens.resolve(
            look = resolvedLook,
            colorScheme = colorScheme,
            highContrast = highContrast,
        )
        return resolvedTokens.hudDisabledContainerColor
    }
    return when {
        isActive -> activeBaseBg
        resolvedLook.look.card == CardStyle.CAP -> colorScheme.background.copy(alpha = resolvedLook.lcars.hudChipInactiveAlpha)
        else -> resolvedLook.chipInactiveContainer.copy(alpha = resolvedLook.hudChipInactiveAlpha)
    }
}

internal fun hudChipBorder(
    showStatefulActiveCue: Boolean,
    navChrome: NavChrome,
    resolvedLook: ResolvedLook,
    chipBorderColor: Color,
    activeCueColor: Color,
): BorderStroke? = if (
    resolvedLook.retroControlBevel.enabled ||
    navChrome == NavChrome.WINAMP_CLASSIC ||
    navChrome == NavChrome.WIN95_CLASSIC
) {
    null
} else if (showStatefulActiveCue) {
    if (navChrome == NavChrome.TOP_PIVOT) {
        resolvedLook.borderStroke(color = chipBorderColor, width = 1.dp)
    } else {
        resolvedLook.borderStroke(color = activeCueColor, width = resolvedLook.hudChipActiveBorderWidth)
    }
} else {
    when {
        resolvedLook.look.card == CardStyle.TONAL -> null

        resolvedLook.look.card == CardStyle.CAP -> resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.lcars.hudSurfaceBorderWidth,
        )

        else -> resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.controlBorderWidth.coerceAtLeast(0.75.dp),
        )
    }
}

internal fun resolveMacAquaHudChipGel(
    accent: Color,
    preferredForeground: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    enabled: Boolean = true,
    highContrast: Boolean = false,
): MacAquaGelStyle {
    val enabledFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    val resolved = resolveMacAquaGelStyle(
        containerColor = accent.copy(alpha = 1f),
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = preferredForeground,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = enabledFloor,
        cornerRadius = 24.dp,
    )
    if (enabled) return resolved
    val disabledAlpha = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val disabledFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val disabledBase = ColorContrast.blend(
        surfaceOpaque,
        resolved.base.copy(alpha = 1f),
        disabledAlpha,
    )
    return resolveMacAquaGelStyle(
        containerColor = disabledBase,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight.copy(alpha = specularHighlight.alpha * 0.55f),
        foreground = ColorContrast.blend(
            resolved.contentColor ?: colorScheme.onSurface,
            disabledBase,
            0.32f,
        ),
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = disabledFloor,
        cornerRadius = 24.dp,
    )
}

@Composable
fun ThemedHudChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    role: Role = Role.Button,
    selected: Boolean? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    recessed: Boolean = false,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val chipInteractionSource = remember { MutableInteractionSource() }
    val isStateful = selected != null || checked != null || role == Role.Tab || role == Role.RadioButton
    val isActive = checked ?: selected ?: active
    val densityTokens = resolvedLook.densityTokens
    val displayLabel = when {
        resolvedLook.isCommandPromptChrome && isActive -> "> ${label.uppercase()}"
        pack.uppercaseHeaders -> label.uppercase()
        else -> label
    }
    val effectiveContentDescription = contentDescription ?: accessibilityLabel?.takeIf { it.isNotBlank() }
    val semanticsModifier = if (effectiveContentDescription != null || stateDescription != null) {
        Modifier.semantics(mergeDescendants = true) {
            if (effectiveContentDescription != null) this.contentDescription = effectiveContentDescription
            if (stateDescription != null) this.stateDescription = stateDescription
        }
    } else {
        Modifier
    }
    if (!resolvedLook.chipsEnabled && !recessed && role == Role.Tab) {
        val hairlineTokens = resolveHairlineChipTabTokens(
            selected = isActive,
            enabled = enabled,
            look = resolvedLook,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
        val interactionSource = remember { MutableInteractionSource() }
        ThemedHairlineChipTab(
            onClick = onClick,
            label = {
                Text(
                    text = displayLabel,
                    style = LocalTextStyle.current.copy(
                        fontFamily = resolvedLook.hudChipLabelFontFamily,
                        fontWeight = if (isActive || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Medium
                        },
                        letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (!accessibilityLabel.isNullOrBlank()) Modifier.clearAndSetSemantics {} else Modifier,
                )
            },
            modifier = modifier
                .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
                .defaultMinSize(minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = hairlineTokens.shape,
                    pointerIcon = PointerIcon.Hand,
                    stateTokens = stateTokens,
                    drawBorder = false,
                ),
            selected = isActive,
            enabled = enabled,
            playInteractionSound = playInteractionSound,
            leadingIcon = icon?.let { iconVector ->
                {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = hairlineTokens.contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            interactionSource = interactionSource,
            tokens = hairlineTokens,
            minTouchTarget = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            horizontalPadding = densityTokens.hudChipHorizontalPadding,
            verticalPadding = densityTokens.menuItemVerticalPadding,
            trailingContent = trailingContent,
            sound = UiInteractionSound.TAB_SWITCH,
            suppressSoundWhenSelected = true,
            semanticsModifier = semanticsModifier,
        )
        return
    }
    val showStatefulActiveCue = isStateful && isActive
    val resolvedShape: Shape = shape ?: resolvedLook.chipShape
    val recessedColors = if (recessed) cs.hudRecessedOverlayColors(resolvedLook) else null
    val (fg, baseBg) = if (recessedColors != null) {
        val recessedFg = if (isActive) {
            cs.hudRecessedOverlayContentColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        recessedFg to recessedColors.surface
    } else {
        hudChipColors(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val activeCueColor = hudChipActiveBorderColor(
        accent = accent,
        navChrome = pack.navChrome,
        colorScheme = cs,
        extra = lp,
        highContrast = highContrast,
    )
    val effectiveBg = if (recessedColors != null) {
        if (enabled) recessedColors.surface else stateTokens.hudDisabledContainerColor
    } else {
        hudChipBackgroundColor(
            pack = pack,
            isActive = isActive,
            enabled = enabled,
            activeBaseBg = baseBg,
            resolvedLook = resolvedLook,
            colorScheme = cs,
            glassEnabled = glassEnabled,
            inFrostedBackdropHost = inFrostedBackdropHost,
            highContrast = highContrast,
            stateTokens = stateTokens,
        )
    }
    val chipBorderColor = if (recessedColors != null) {
        if (showStatefulActiveCue) {
            cs.hudRecessedOverlayBorderColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
    } else {
        hudChipBorderColor(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val border = if (recessedColors != null) {
        resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.hudOverlayBorderWidth,
        )
    } else {
        hudChipBorder(
            showStatefulActiveCue = showStatefulActiveCue,
            navChrome = pack.navChrome,
            resolvedLook = resolvedLook,
            chipBorderColor = chipBorderColor,
            activeCueColor = activeCueColor,
        )
    }
    val disabledBorderColor = when {
        recessedColors != null -> stateTokens.hudDisabledBorderColor
        showStatefulActiveCue && pack.navChrome != NavChrome.TOP_PIVOT -> stateTokens.chipDisabledSelectedBorderColor
        else -> stateTokens.chipDisabledBorderColor
    }
    val effectiveBorder = if (enabled || border == null) {
        border
    } else {
        resolvedLook.borderStroke(
            color = disabledBorderColor,
            width = border.width,
        )
    }
    val topPivotBarModifier = if (showStatefulActiveCue && pack.navChrome == NavChrome.TOP_PIVOT) {
        val barHeight = hudChipActiveCueThickness(NavChrome.TOP_PIVOT)
        val barColor = if (enabled) activeCueColor else stateTokens.chipDisabledSelectedBorderColor
        Modifier.drawWithContent {
            drawContent()
            val px = barHeight.toPx()
            drawRect(
                color = barColor,
                topLeft = Offset(0f, size.height - px),
                size = Size(size.width, px),
            )
        }
    } else {
        Modifier
    }
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val hapticClick = {
        if (enabled) {
            performHaptic(
                if (isStateful) {
                    HapticEffect.SELECTION_TICK
                } else {
                    HapticEffect.CHIP_TAP
                },
            )
            if (playInteractionSound) {
                when {
                    checked != null -> LinkpointUiAudio.performToggle(performUiAudio, !checked)
                    role == Role.Tab -> if (!isActive) performUiAudio(UiInteractionSound.TAB_SWITCH)
                    isStateful -> performUiAudio(UiInteractionSound.SELECTION_TICK)
                    else -> performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
            }
            onClick()
        }
    }
    val interactionIndication = LocalIndication.current
    val interactionModifier = when {
        checked != null -> Modifier.audioToggleable(
            value = checked,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            role = if (role == Role.Button) Role.Checkbox else role,
            sound = { null },
            onValueChange = { hapticClick() },
        )

        selected != null || role == Role.Tab || role == Role.RadioButton -> Modifier.audioSelectable(
            selected = isActive,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null,
            onClick = hapticClick,
            role = role,
        )

        else -> Modifier.audioClickable(
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null,
            onClick = hapticClick,
            role = role,
        )
    }
    val macAquaChipGel = if (!recessed && pack.navChrome == NavChrome.MAC_AQUA && isActive) {
        resolveMacAquaHudChipGel(
            accent = accent,
            preferredForeground = fg,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = enabled,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val effectiveFg = macAquaChipGel?.contentColor
        ?: if (enabled) {
            fg
        } else {
            stateTokens.hudDisabledContentColor
        }
    val skeuomorphChipElevation = if (pack.navChrome == NavChrome.SKEUOMORPH && enabled) {
        if (isActive) {
            (resolvedLook.cardElevation * 0.35f).coerceAtLeast(1.dp)
        } else {
            resolvedLook.cardElevation
        }
    } else {
        0.dp
    }
    val chipBorderPolicy = resolveHudChipBorderPolicy(
        pack = pack,
        isActive = isActive,
        effectiveBorder = effectiveBorder,
        glassEnabled = glassEnabled && !recessed,
        inFrostedBackdropHost = inFrostedBackdropHost,
    )
    val skinSurfaceModifier = when {
        !recessed &&
            LookResolver.surfaceTreatmentFor(pack) == SurfaceTreatment.FROSTED &&
            !isActive &&
            glassEnabled &&
            !inFrostedBackdropHost -> {
            val frostedCornerRadii = resolveHudChipFrostedCornerRadii(pack = pack, shape = resolvedShape)
            Modifier.themedLiquidGlass(
                cornerRadius = frostedCornerRadii.topStart,
                alpha = hudChipFrostedGlassAlpha(
                    enabled = enabled,
                    hudOverlaySurfaceAlpha = resolvedLook.hudOverlaySurfaceAlpha,
                ),
                refractionStrength = 0.8f,
                borderColor = chipBorderPolicy.rimBorderColor,
                rimWidth = chipBorderPolicy.rimBorderWidth,
                cornerRadii = frostedCornerRadii,
            )
        }

        resolvedLook.retroControlBevel.enabled ->
            Modifier.retroBevelChrome(
                look = resolvedLook,
                polarity = resolveRetroBevelPolarity(selectedOrChecked = isActive),
            )

        pack.navChrome == NavChrome.SKEUOMORPH -> {
            val bevelCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
            Modifier
                .then(
                    if (skeuomorphChipElevation > 0.dp) {
                        Modifier.shadow(
                            elevation = skeuomorphChipElevation,
                            shape = resolvedShape,
                            clip = false,
                        )
                    } else {
                        Modifier
                    },
                )
                .roundedTactileBevel(
                    cornerRadius = bevelCornerRadii.topStart,
                    raised = !isActive,
                    drawRim = chipBorderPolicy.modifierBorder == null,
                    cornerRadii = bevelCornerRadii,
                    enabled = enabled,
                )
        }

        macAquaChipGel != null -> Modifier.macAquaGel(
            base = macAquaChipGel.base,
            highlight = macAquaChipGel.highlight,
            cornerRadius = macAquaChipGel.cornerRadius,
        )

        else -> Modifier
    }
    val aeroGlossModifier = if (!recessed && pack.navChrome == NavChrome.FRUTIGER_AERO) {
        val aeroBaseTint = if (isActive) baseBg else cs.surfaceContainerHigh
        val glossCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
        Modifier.frutigerAeroGloss(
            cornerRadius = glossCornerRadii.topStart,
            tint = if (enabled) aeroBaseTint else stateTokens.hudDisabledContainerColor.copy(alpha = 1f),
            drawRim = chipBorderPolicy.modifierBorder == null,
            cornerRadii = glossCornerRadii,
        )
    } else {
        Modifier
    }
    val drawInteractiveBorder = pack.navChrome != NavChrome.TOP_PIVOT &&
        !resolvedLook.retroControlBevel.enabled &&
        !resolvedLook.usesRetroBevelChrome() &&
        !resolvedLook.usesSkeuomorphTactileBevel()

    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        Row(
            modifier = modifier
                .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
                .then(semanticsModifier)
                .then(interactionModifier)
                .minimumInteractiveComponentSize()
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .then(skinSurfaceModifier)
                .clip(resolvedShape)
                .then(aeroGlossModifier)
                .then(
                    if (effectiveBg != Color.Transparent) {
                        Modifier.background(effectiveBg, resolvedShape)
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (chipBorderPolicy.modifierBorder != null) {
                        Modifier.themedBorder(border = chipBorderPolicy.modifierBorder, shape = resolvedShape)
                    } else {
                        Modifier
                    },
                )
                .then(topPivotBarModifier)
                .themedInteractiveState(
                    interactionSource = chipInteractionSource,
                    enabled = enabled,
                    shape = resolvedShape,
                    pointerIcon = PointerIcon.Hand,
                    stateTokens = stateTokens,
                    borderWidth = resolvedLook.controlBorderWidth,
                    drawBorder = drawInteractiveBorder,
                )
                .padding(
                    horizontal = densityTokens.hudChipHorizontalPadding,
                    vertical = densityTokens.menuItemVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(
                densityTokens.hudChipIconGap,
                Alignment.CenterHorizontally,
            ),
        ) {
            if (pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(resolvedLook.hudStatusIndicatorShape)
                        .background(
                            if (isActive) {
                                effectiveFg
                            } else {
                                cs.outlineVariant.copy(alpha = if (enabled) 0.55f else 0.25f)
                            },
                        ),
                )
            }
            if (showStatefulActiveCue) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    tint = effectiveFg,
                    modifier = Modifier.size(14.dp),
                )
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = effectiveFg, modifier = Modifier.size(16.dp))
            }
            Text(
                text = displayLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = resolvedLook.hudChipLabelFontFamily,
                    fontWeight = if (isActive || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) FontWeight.Bold else FontWeight.SemiBold,
                    letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                ),
                color = effectiveFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (!accessibilityLabel.isNullOrBlank()) Modifier.clearAndSetSemantics {} else Modifier,
            )
            trailingContent?.invoke(this)
        }
    }
}

/**
 * Shared theme-adapted HUD chip for toggling global master audio mute in the 3D viewport toolbar.
 * Exposes `Role.Switch`, `"Mute world audio"`, and `"Muted"` / `"Unmuted"` `stateDescription`
 * while preserving >= 48.dp touch target height and palette-safe contrast via [ThemedHudChip].
 */
@Composable
fun AudioMuteHudChip(
    muted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    ThemedHudChip(
        label = stringResource(if (muted) R.string.shell_chrome_audio_off else R.string.shell_chrome_audio_on),
        icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
        active = !muted,
        accent = if (muted) cs.error else cs.primary,
        role = Role.Switch,
        checked = muted,
        contentDescription = stringResource(R.string.shell_master_audio_mute_label),
        stateDescription = AccessibleControlsDefaults.masterAudioMuteStateDescription(
            muted,
            stringResource(R.string.shell_master_audio_mute_state_muted),
            stringResource(R.string.shell_master_audio_mute_state_unmuted),
        ),
        playInteractionSound = false,
        onClick = {
            LinkpointUiAudio.performToggle(performUiAudio, muted)
            onToggle()
        },
        modifier = modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
    )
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
                Spacer(Modifier.height(4.dp))
                ArtDecoRuleHeaderDivider(
                    metallic = LocalLinkpoint.current.metallic,
                    fallbackAccent = titleColor,
                    showSteppedTicks = true,
                    surfaceBackground = cs.surface,
                )
            }

            SectionTitleDividerKind.DOUBLE_EDITORIAL -> {
                Spacer(Modifier.height(4.dp))
                ThemedHorizontalDivider(style = ThemedDividerStyle.DOUBLE_EDITORIAL)
            }

            SectionTitleDividerKind.SINGLE -> {
                Spacer(Modifier.height(4.dp))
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

/**
 * Resolved metallic hairline and stepped corner styling for Art Deco chrome.
 *
 * When [useGradient] is `true`, [gradientStops] holds the specular stops derived from
 * [MetallicEffect.gradient]. When reduced motion or high-contrast accessibility mode is
 * active (or the palette has no enabled metallic effect), [useGradient] is `false` and
 * callers render with [solidColor] directly.
 */
@Immutable
data class ArtDecoMetallicStyle(
    val useGradient: Boolean,
    val solidColor: Color,
    val subtleColor: Color,
    val gradientStops: List<Color>,
    val variant: MetallicVariant?,
    val intensity: Float,
) {
    /** Builds a linear [Brush] across `(0, 0) -> (width, height)` or a [SolidColor] fallback. */
    fun strokeBrush(size: Size): Brush = if (useGradient && gradientStops.size >= 2) {
        Brush.linearGradient(
            colors = gradientStops,
            start = Offset.Zero,
            end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
        )
    } else {
        SolidColor(solidColor)
    }

    /** Builds a horizontal [Brush] across `(0, 0) -> (width, 0)` or a [SolidColor] fallback. */
    fun horizontalBrush(width: Float): Brush = if (useGradient && gradientStops.size >= 2) {
        Brush.horizontalGradient(
            colors = gradientStops,
            startX = 0f,
            endX = width.coerceAtLeast(1f),
        )
    } else {
        SolidColor(solidColor)
    }
}

/**
 * Pure, JVM-testable resolver translating a palette's [MetallicEffect] into Art Deco chrome
 * colors and gradient stops, degrading gracefully to solid accent gold when [reducedMotion]
 * or [highContrast] is enabled, or to solid [fallbackAccent] when [isFocused] is `false`.
 *
 * When [surfaceBackground] is non-null (and specified), `solidColor`, `subtleColor` (after
 * compositing its preferred alpha over [surfaceBackground]), and every stop in `gradientStops`
 * are calibrated to opaque colors meeting [ColorContrast.WCAG_AA_CHROME] (3.0:1) in standard
 * mode or [ColorContrast.WCAG_AA_TEXT] (4.5:1) when [highContrast] is `true`.
 */
fun resolveArtDecoMetallicStyle(
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
    isFocused: Boolean = true,
    surfaceBackground: Color? = null,
): ArtDecoMetallicStyle {
    val calibrationSurface = surfaceBackground?.takeIf { it != Color.Unspecified }?.copy(alpha = 1f)
    val contrastFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    fun calibrate(color: Color): Color = if (calibrationSurface != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.compositeOver(color, calibrationSurface),
            bg = calibrationSurface,
            minRatio = contrastFloor,
        )
    } else {
        color
    }

    val active = metallic?.takeIf { it.enabled && isFocused }
    if (active == null) {
        val solidColor = calibrate(fallbackAccent)
        val rawSubtle = if (highContrast) {
            fallbackAccent
        } else {
            fallbackAccent.copy(alpha = (fallbackAccent.alpha * 0.55f).coerceIn(0f, 1f))
        }
        val subtleColor = if (highContrast) solidColor else calibrate(rawSubtle)
        return ArtDecoMetallicStyle(
            useGradient = false,
            solidColor = solidColor,
            subtleColor = subtleColor,
            gradientStops = listOf(solidColor),
            variant = null,
            intensity = 0f,
        )
    }

    val clampedIntensity = active.intensity.coerceIn(0f, 1f)
    val rawBaseColor = Color(active.gradient.base)
    val baseColor = calibrate(rawBaseColor)
    val useGradient = !reducedMotion && !highContrast && clampedIntensity > 0f
    val stops = if (useGradient) {
        listOf(
            calibrate(Color(active.gradient.shadow)),
            baseColor,
            calibrate(Color(active.gradient.highlight)),
            calibrate(Color(active.gradient.shimmer)),
            baseColor,
        )
    } else {
        listOf(baseColor)
    }
    val subtleColor = if (highContrast) {
        baseColor
    } else {
        val preferredSubtle = rawBaseColor.copy(
            alpha = (0.45f + 0.35f * clampedIntensity).coerceIn(0.45f, 0.85f),
        )
        calibrate(preferredSubtle)
    }

    return ArtDecoMetallicStyle(
        useGradient = useGradient,
        solidColor = baseColor,
        subtleColor = subtleColor,
        gradientStops = stops,
        variant = active.variant,
        intensity = clampedIntensity,
    )
}

/**
 * Returns `true` when high-contrast mode is active for the current composition by reading
 * [LocalHighContrastEnabled.current] provided by [app.linkpoint.viewer.theme.LinkpointTheme]
 * (covering both in-app overrides and live API 34+ `UiModeManager` contrast updates).
 * Falls back safely to `false` outside `LinkpointTheme` or in previews.
 */
@Composable
fun rememberHighContrastEnabled(): Boolean = LocalHighContrastEnabled.current

/**
 * Draws a thin (1-2 dp) Art Deco geometric stepped corner frame with metallic gold hairline
 * highlights around a surface without intruding into content or touch targets.
 */
fun Modifier.artDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    drawOuterPerimeter: Boolean = true,
): Modifier = drawWithContent {
    drawContent()
    drawArtDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
    )
}

/**
 * Theme-aware convenience overload for [artDecoSteppedFrame] reading [LocalLinkpoint],
 * [LocalLinkpointMotion], reduced motion, and high-contrast accessibility state.
 */
@Composable
fun Modifier.artDecoSteppedFrame(
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    isFocused: Boolean = true,
    drawOuterPerimeter: Boolean = true,
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, isFocused, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
        )
    }
    return artDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
    )
}

private fun DrawScope.drawArtDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp,
    bracketStrokeWidth: Dp,
    stepOuterLength: Dp,
    stepInnerLength: Dp,
    stepInset: Dp,
    drawOuterPerimeter: Boolean = true,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return

    val outerPx = outerStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val bracketPx = bracketStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val brush = style.strokeBrush(size)

    // 1. Thin outer hairline perimeter using calibrated subtleColor at full alpha
    if (drawOuterPerimeter) {
        val halfOuter = outerPx / 2f
        drawRect(
            color = style.subtleColor,
            topLeft = Offset(halfOuter, halfOuter),
            size = Size((w - outerPx).coerceAtLeast(1f), (h - outerPx).coerceAtLeast(1f)),
            style = Stroke(width = outerPx),
        )
    }

    // 2. Stepped geometric L-brackets at all 4 corners (outer + recessed inner tier)
    val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
    val outerLen = stepOuterLength.toPx().coerceAtMost(maxCornerSpan)
    val insetPx = stepInset.toPx().coerceAtMost(maxCornerSpan * 0.45f)
    val innerLen = stepInnerLength.toPx().coerceAtMost((maxCornerSpan - insetPx).coerceAtLeast(0f))
    val halfBracket = bracketPx / 2f

    fun drawCorner(cornerX: Float, cornerY: Float, dirX: Float, dirY: Float) {
        val ox = cornerX + dirX * halfBracket
        val oy = cornerY + dirY * halfBracket
        drawLine(
            brush = brush,
            start = Offset(ox, oy),
            end = Offset(ox + dirX * outerLen, oy),
            strokeWidth = bracketPx,
        )
        drawLine(
            brush = brush,
            start = Offset(ox, oy),
            end = Offset(ox, oy + dirY * outerLen),
            strokeWidth = bracketPx,
        )
        if (innerLen >= 2f) {
            val ix = ox + dirX * insetPx
            val iy = oy + dirY * insetPx
            drawLine(
                brush = brush,
                start = Offset(ix, iy),
                end = Offset(ix + dirX * innerLen, iy),
                strokeWidth = outerPx,
            )
            drawLine(
                brush = brush,
                start = Offset(ix, iy),
                end = Offset(ix, iy + dirY * innerLen),
                strokeWidth = outerPx,
            )
        }
    }

    drawCorner(0f, 0f, 1f, 1f)
    drawCorner(w, 0f, -1f, 1f)
    drawCorner(0f, h, 1f, -1f)
    drawCorner(w, h, -1f, -1f)
}

/**
 * Stepped geometric Art Deco double-hairline rule divider tinted by the active palette's
 * metallic gold tokens (degrading to solid accent gold in reduced-motion or high-contrast mode).
 */
@Composable
fun ArtDecoRuleHeaderDivider(
    modifier: Modifier = Modifier,
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    showSteppedTicks: Boolean = true,
    isFocused: Boolean = true,
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
) {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, isFocused, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
        )
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(if (showSteppedTicks) 6.dp else 4.dp),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas
        val primaryStroke = 1.5.dp.toPx().coerceAtLeast(1f)
        val secondaryStroke = 1.dp.toPx().coerceAtLeast(1f)
        val brush = style.horizontalBrush(w)
        val topY = primaryStroke / 2f
        val bottomY = (h - secondaryStroke / 2f).coerceAtLeast(topY + primaryStroke)

        // Primary upper metallic hairline
        drawLine(
            brush = brush,
            start = Offset(0f, topY),
            end = Offset(w, topY),
            strokeWidth = primaryStroke,
        )

        // Inset lower stepped hairline using calibrated subtleColor at full alpha
        val stepInset = if (showSteppedTicks) 8.dp.toPx().coerceAtMost(w * 0.15f) else 0f
        drawLine(
            color = style.subtleColor,
            start = Offset(stepInset, bottomY),
            end = Offset((w - stepInset).coerceAtLeast(stepInset), bottomY),
            strokeWidth = secondaryStroke,
        )

        if (showSteppedTicks && stepInset >= 3f) {
            drawLine(
                brush = brush,
                start = Offset(stepInset, topY),
                end = Offset(stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
            drawLine(
                brush = brush,
                start = Offset(w - stepInset, topY),
                end = Offset(w - stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
        }
    }
}
