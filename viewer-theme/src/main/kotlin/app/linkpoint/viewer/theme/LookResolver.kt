package app.linkpoint.viewer.theme

import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * Constructs a semantic [BorderStroke] from a [LayoutPack]'s [LayoutPack.borderWidth] (or an
 * explicit [width] override) and [color], avoiding raw `BorderStroke(...)` literals at call sites.
 */
fun LayoutPack.borderStroke(
    color: Color,
    width: Dp = borderWidth,
): BorderStroke = BorderStroke(width, color)

/**
 * Pure, JVM-testable look resolver modeled on `linkpoint-design/docs/react/src/theme/look.js`.
 * Performs zero Android framework calls and enforces WCAG 2.2 AA contrast (`>= 4.5:1` for text
 * and `>= 3.0:1` for chrome borders/controls) on every resolved surface pair.
 */
object LookResolver {

    internal val PILL_CORNER_SHAPE: Shape = RoundedCornerShape(999.dp)

    /** Resolves pack-matched chamfered drag handle geometry (`2.dp` asymmetric blade for Cyberpunk, symmetric `2.dp` cut for Stargate). */
    fun sheetChamferDragHandleShapeFor(resolvedLook: ResolvedLook): Shape = resolveSheetChamferDragHandleShape(resolvedLook)

    const val HIGH_CONTRAST_CHROME_FLOOR = ColorContrast.WCAG_HIGH_CONTRAST_CHROME

    /** Default modal backdrop blur radius (dp) for Liquid Glass ([NavChrome.LIQUID_GLASS]) when a palette omits [BlurEffect]. */
    const val DEFAULT_FROSTED_BACKDROP_BLUR_RADIUS_DP = 16f

    /** Default modal backdrop blur radius (dp) for Polished ([NavChrome.BOTTOM_DOCK]) soft cards when a palette omits [BlurEffect]. */
    const val DEFAULT_SOFT_FROSTED_BACKDROP_BLUR_RADIUS_DP = 10f

    private fun defaultFrostedBackdropBlurRadiusDp(navChrome: NavChrome): Float = when (navChrome) {
        NavChrome.BOTTOM_DOCK -> DEFAULT_SOFT_FROSTED_BACKDROP_BLUR_RADIUS_DP

        NavChrome.PSP_XMB -> 12f

        NavChrome.ORBITAL_HUD -> 14f

        NavChrome.LIQUID_GLASS -> DEFAULT_FROSTED_BACKDROP_BLUR_RADIUS_DP

        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.BRUTALIST,
        NavChrome.COMPACT_DOCK,
        NavChrome.CYBERPUNK,
        NavChrome.FRUTIGER_AERO,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.LEFT_RAIL,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.MAC_AQUA,
        NavChrome.PIP_BOY,
        NavChrome.SKEUOMORPH,
        NavChrome.STARGATE_COMMAND,
        NavChrome.SWISS_GRID,
        NavChrome.TOP_PIVOT,
        NavChrome.WIN95_CLASSIC,
        NavChrome.WINAMP_CLASSIC,
        -> 0f
    }

    /**
     * Constructs a semantic [BorderStroke] from non-composable style resolvers, avoiding raw
     * `BorderStroke(...)` calls in UI helper code.
     */
    fun borderStroke(
        color: Color,
        width: Dp = 1.dp,
    ): BorderStroke = BorderStroke(width, color)

    /**
     * Resolves raw semantic surface treatment descriptor from [LayoutPack.navChrome] per
     * `skin-contracts.v1.json`. Production UI callers must use [ResolvedLook.surfaceTreatment] or
     * [effectiveSurfaceTreatment] so High-Contrast downgrades are never bypassed.
     */
    @VisibleForTesting
    fun surfaceTreatmentFor(layout: LayoutPack): SurfaceTreatment = resolveSurfaceTreatment(layout)

    /**
     * Resolves the effective [SurfaceTreatment] for [layout] respecting [highContrast].
     * When [highContrast] is `true`, translucent/glossed/porcelain treatments (`FROSTED`, `GLOSS`,
     * and `AQUA_PORCELAIN`) downgrade to [SurfaceTreatment.STANDARD] so surfaces collapse to
     * opaque containers.
     */
    fun effectiveSurfaceTreatment(
        layout: LayoutPack,
        highContrast: Boolean,
    ): SurfaceTreatment {
        val requested = surfaceTreatmentFor(layout)
        return if (
            highContrast && (
                requested == SurfaceTreatment.FROSTED ||
                    requested == SurfaceTreatment.GLOSS ||
                    requested == SurfaceTreatment.AQUA_PORCELAIN
                )
        ) {
            SurfaceTreatment.STANDARD
        } else {
            requested
        }
    }

    /** Resolves semantic chrome profile descriptor from [LayoutPack.navChrome] per `skin-contracts.v1.json`. */
    fun chromeProfileFor(layout: LayoutPack): ChromeProfile = resolveChromeProfile(layout)

    /** Resolves semantic retro bevel tokens from [LayoutPack.navChrome]. */
    fun retroControlBevelFor(layout: LayoutPack): RetroControlBevelTokens = resolveRetroControlBevel(layout)

    /** Resolves semantic world chat chrome tokens from [NavChrome]. */
    fun worldChatChromeFor(navChrome: NavChrome): WorldChatChromeTokens = resolveWorldChatChrome(navChrome)

    /** Resolves semantic radial HUD chrome profile from [NavChrome]. */
    fun radialHudChromeProfileFor(navChrome: NavChrome): RadialHudChromeProfile = resolveRadialHudChromeProfile(navChrome)

    /** Resolves semantic radar chrome profile from [NavChrome]. */
    fun radarChromeProfileFor(navChrome: NavChrome): RadarChromeProfile = resolveRadarChromeProfile(navChrome)

    /**
     * Returns true for sharp-cornered [CardStyle.BEVEL] packs such as Retro OS / Win95
     * (`cornerMedium == 0.dp || cornerSmall == 0.dp`), matching `docs/shared/look.js` (`isSharpBevel`).
     */
    fun isSharpBevel(layout: LayoutPack): Boolean = layout.look.card == CardStyle.BEVEL && (layout.cornerMedium == 0.dp || layout.cornerSmall == 0.dp)

    /**
     * Returns true for sharp-cornered [CardStyle.BEVEL] resolved looks such as Retro OS / Win95
     * and Winamp Classic (`look.look.card == CardStyle.BEVEL && look.cornerProfile == CornerProfile.SHARP`).
     */
    fun isSharpBevel(look: ResolvedLook): Boolean = look.look.card == CardStyle.BEVEL && look.cornerProfile == CornerProfile.SHARP

    /**
     * Returns true for frosted capsule-corner layout packs whose desktop floaters use
     * [LayoutPack.cornerLarge] when expanded and [LayoutPack.cornerSmall] when shaded
     * (`NavChrome.LIQUID_GLASS` and `NavChrome.ORBITAL_HUD`), while keeping
     * `NavChrome.BOTTOM_DOCK` (`POLISHED`) and `NavChrome.PSP_XMB` on their
     * `desktopAdaptation.windowChrome` corner overrides.
     */
    fun usesFrostedCapsuleFloaterCorners(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.LIQUID_GLASS || layout.navChrome == NavChrome.ORBITAL_HUD

    /**
     * Returns true for Mac OS X Aqua layout packs (`NavChrome.MAC_AQUA`) whose native controls
     * (text fields, progress indicators) keep Aqua structural identity even when high-contrast
     * mode downgrades decorative [SurfaceTreatment.AQUA_PORCELAIN] to [SurfaceTreatment.STANDARD].
     */
    fun usesMacAquaControls(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.MAC_AQUA

    /**
     * Returns true for Mac OS X Aqua layout packs (`NavChrome.MAC_AQUA`) whose desktop taskbar
     * preserves floating dock geometry and rounded control radii even when high-contrast mode
     * downgrades decorative [SurfaceTreatment.AQUA_PORCELAIN] to [SurfaceTreatment.STANDARD].
     */
    fun usesMacAquaFloatingDock(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.MAC_AQUA

    /**
     * Computes the minimum horizontal inset required for inner content at vertical inset
     * [verticalPadding] inside a rounded endcap of [cornerRadius] and total [containerHeight]
     * to clear the curved edge without clipping glyphs, icons, or focus rings.
     *
     * Clamps the effective radius to `r = min(cornerRadius, containerHeight / 2)` and vertical
     * inset `v` to `[0, r]`, then computes `x_clear = r - sqrt(v * (2r - v))`, rounded up with
     * [ceil] to whole [Dp]. Returns `0.dp` for non-finite or non-positive inputs and whenever
     * `verticalPadding >= r` (content stays inside the flat vertical middle segment).
     */
    fun resolveRoundedCapHorizontalInset(
        cornerRadius: Dp,
        containerHeight: Dp,
        verticalPadding: Dp = 0.dp,
    ): Dp = resolveRoundedCapHorizontalInsetInternal(
        cornerRadius = cornerRadius,
        containerHeight = containerHeight,
        verticalPadding = verticalPadding,
    )

    /**
     * Computes the minimum horizontal inset required for inner content at vertical inset
     * [verticalPadding] inside a full-pill (`999.dp` corner radius) bar of total height
     * [barHeight] to clear the semicircular endcaps without clipping corners or focus rings.
     *
     * Delegates to [resolveRoundedCapHorizontalInset] with radius `barHeight / 2`.
     */
    fun resolveCapsuleEndcapHorizontalInset(
        barHeight: Dp,
        verticalPadding: Dp = 0.dp,
    ): Dp {
        if (!barHeight.value.isFinite() || barHeight <= 0.dp) return 0.dp
        return resolveRoundedCapHorizontalInset(
            cornerRadius = barHeight / 2f,
            containerHeight = barHeight,
            verticalPadding = verticalPadding,
        )
    }

    /**
     * Resolves horizontal row padding for frosted capsule desktop bars (`NavChrome.LIQUID_GLASS`
     * and `NavChrome.ORBITAL_HUD`), guaranteeing at least [resolveCapsuleEndcapHorizontalInset]
     * whenever [usesFrostedCapsuleFloaterCorners] is true while leaving non-capsule packs on
     * [basePadding].
     */
    fun resolveDesktopCapsuleBarHorizontalPadding(
        layout: LayoutPack,
        basePadding: Dp,
        barHeight: Dp,
        verticalPadding: Dp = 0.dp,
    ): Dp = if (usesFrostedCapsuleFloaterCorners(layout)) {
        maxOf(
            basePadding,
            resolveCapsuleEndcapHorizontalInset(
                barHeight = barHeight,
                verticalPadding = verticalPadding,
            ),
        )
    } else {
        basePadding
    }

    /**
     * Resolves semantic focus ring stroke style from [LayoutPack.look], matching
     * `[data-card-look="bevel"][data-head-look="titlebar"]` in `linkpoint-design`, while
     * enforcing [FocusRingStyle.SOLID] in High Contrast mode.
     */
    fun focusRingStyleFor(
        layout: LayoutPack,
        highContrast: Boolean = false,
    ): FocusRingStyle = if (!highContrast && layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR) {
        FocusRingStyle.DOTTED
    } else {
        FocusRingStyle.SOLID
    }

    /**
     * Resolves extra focus ring inset distance to clear 3D bevel borders on Retro OS controls.
     */
    fun focusRingExtraInsetFor(layout: LayoutPack): Dp = if (layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR) {
        val bevel = resolveRetroControlBevel(layout)
        if (bevel.enabled && bevel.doubleBevel) {
            bevel.thickness * 2
        } else {
            bevel.thickness
        }
    } else {
        0.dp
    }

    /** Resolves semantic button shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun buttonShapeFor(layout: LayoutPack): Shape = resolveButtonShape(layout)

    /** Resolves semantic badge/chip shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun badgeShapeFor(layout: LayoutPack): Shape = resolveBadgeShape(layout)

    /**
     * Resolves semantic status indicator dot shape from [layout] geometry.
     * All 11 [CornerProfile.SHARP] packs resolve to non-circular pack geometry; rounded and pilled
     * packs keep [CircleShape].
     */
    fun hudStatusIndicatorShapeFor(layout: LayoutPack): Shape = resolveHudStatusIndicatorShape(layout)

    /**
     * Resolves semantic color swatch shape from [layout] geometry.
     * Sharp packs resolve to sharp or chamfered geometry via [badgeShapeFor]; rounded and pilled
     * packs keep [CircleShape].
     */
    fun swatchShapeFor(layout: LayoutPack): Shape = if (layout.isSharpCorners) badgeShapeFor(layout) else CircleShape

    /**
     * Resolves immutable LCARS geometry, spacing, shape, and alpha tokens for [layout],
     * monotonically scaled by [densityTokensFor] (`COMPACT` < `STANDARD` < `COMFORTABLE`).
     */
    fun lcarsTokensFor(layout: LayoutPack): LcarsChromeTokens = resolveLcarsTokens(layout)

    /** Resolves standard-density (`1.0x`) [LcarsChromeTokens] for pure helper defaults outside Compose. */
    fun standardLcarsTokens(): LcarsChromeTokens = lcarsTokensFor(
        LayoutPacks.LCARS.copy(densityProfile = DensityProfile.STANDARD),
    )

    /** Resolves semantic list spacing from [densityTokensFor] so it scales monotonically with [DensityProfile]. */
    fun listSpacingFor(layout: LayoutPack): Dp = densityTokensFor(layout).listSpacing

    /**
     * Resolves vertical spacing between stacked cards in list containers.
     * Preserves `0.dp` for zero-gap quiet/ruled card stacks ([LayoutPacks.PRESS] and
     * [LayoutPacks.RULE_RAIL]), while all other packs inherit [densityTokensFor]'s `listSpacing`.
     */
    fun cardStackSpacingFor(layout: LayoutPack): Dp = if (
        layout.look.gap == 0.dp &&
        (layout.look.card == CardStyle.QUIET || layout.look.card == CardStyle.RULE)
    ) {
        layout.look.gap
    } else {
        densityTokensFor(layout).listSpacing
    }

    /**
     * Resolves monotonically scaled control & row density tokens from [DensityProfile]
     * (`COMPACT` < `STANDARD` < `COMFORTABLE`), keeping [ResolvedDensityTokens.minTouchTarget]
     * pinned at `>= 48.dp` across every tier.
     */
    fun densityTokensFor(profile: DensityProfile): ResolvedDensityTokens = GeneratedCanonicalDensityAndBevelTokens.densityTokensFor(profile)

    /**
     * Resolves [ResolvedDensityTokens] from [layout], preserving the Swiss Grid 8dp / 16dp / 24dp
     * modular rhythm when [LayoutPack.navChrome] is [NavChrome.SWISS_GRID], honoring
     * [NavChrome.FRUTIGER_AERO] and [NavChrome.BOTTOM_TERMINAL] spacing overrides, and clamping
     * positive [LayoutLook.gap] to `4.dp..6.dp` for [DensityProfile.COMPACT] packs (such as
     * Brutalist `4.dp`).
     *
     * When [compactDensityEnabled] is `true`, overrides spacing tokens to
     * [DensityProfile.COMPACT] across all layout packs while keeping
     * [ResolvedDensityTokens.minTouchTarget] pinned at `48.dp`.
     */
    fun densityTokensFor(
        layout: LayoutPack,
        compactDensityEnabled: Boolean = false,
    ): ResolvedDensityTokens = resolveDensityTokens(
        layout = layout,
        compactDensityEnabled = compactDensityEnabled,
    )

    /**
     * Resolves the bottom divider opacity for [SegStyle.TEXT] segmented sub-view bars:
     * opaque (`1.0f`) for all [SegStyle.TEXT] packs (and [NavChrome.BRUTALIST]) so the
     * WCAG-calibrated [ResolvedLook.headerDividerColor] preserves `>= 3.0:1` non-text contrast
     * (WCAG 2.2 AA SC 1.4.11), and `0.45f` for non-text segmented styles.
     */
    fun segmentedDividerAlphaFor(layout: LayoutPack): Float = if (layout.look.seg == SegStyle.TEXT || layout.navChrome == NavChrome.BRUTALIST) {
        1.0f
    } else {
        0.45f
    }

    /**
     * Resolves the navigation indicator shape from [LayoutPack.look] and
     * [LayoutPack.navIndicatorRadius] (linkpoint-design schema v4 `navIndicatorRadiusDp`).
     * [CardStyle.CHAMFER] packs (Cyberpunk, Stargate) resolve to [CutCornerShape] matching
     * [buttonShapeFor] and [badgeShapeFor], LCARS uses asymmetric outer-end-cap pill rounding
     * (`0 999dp 999dp 0`), Material 3 uses a symmetric `999.dp` pill, and sharp 0dp non-chamfer
     * packs collapse to [RectangleShape].
     */
    fun navIndicatorShapeFor(layout: LayoutPack): Shape = resolveNavIndicatorShape(layout)

    /** Resolves semantic card shape for [layout]. */
    fun cardShapeFor(layout: LayoutPack): Shape = resolveCardShape(layout)

    /** Resolves semantic panel shape for [layout]. */
    fun panelShapeFor(
        layout: LayoutPack,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): Shape = resolvePanelShape(layout, lcars)

    /** Resolves semantic top-edge bottom-sheet shape for [layout]. */
    fun sheetTopShapeFor(
        layout: LayoutPack,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): Shape = resolveSheetTopShape(layout, lcars)

    /**
     * Trailing-edge rail geometry (`topEnd`/`bottomEnd` at [LayoutPack.cornerLarge], leading
     * edge flat) for start rails in canonical shells.
     */
    fun railTrailingEdgeShapeFor(layout: LayoutPack): Shape = RoundedCornerShape(
        topEnd = layout.cornerLarge,
        bottomEnd = layout.cornerLarge,
    )

    /**
     * Bottom-edge top-bar geometry at [LayoutPack.cornerLarge]; when [useStartRail] the bar
     * abuts the rail so only `bottomEnd` is rounded, otherwise both bottom corners are.
     */
    fun topBarBottomShapeFor(layout: LayoutPack, useStartRail: Boolean): Shape = if (useStartRail) {
        RoundedCornerShape(bottomEnd = layout.cornerLarge)
    } else {
        RoundedCornerShape(
            bottomStart = layout.cornerLarge,
            bottomEnd = layout.cornerLarge,
        )
    }

    /**
     * Desktop taskbar focus-indicator geometry: [CardStyle.CHAMFER] cut corners, sharp
     * BOX/FLAT/RULE/BEVEL rectangles, sharp QUIET micro-radius (2.dp), otherwise circular.
     */
    fun desktopTaskbarFocusIndicatorShapeFor(look: ResolvedLook): Shape = when {
        look.look.card == CardStyle.CHAMFER -> resolveMicroChromeChamferShape(look.chamferMode)

        isSharpBevel(look) ||
            (
                look.cornerProfile == CornerProfile.SHARP &&
                    (look.look.card == CardStyle.BOX || look.look.card == CardStyle.FLAT || look.look.card == CardStyle.RULE)
                ) -> RectangleShape

        look.cornerProfile == CornerProfile.SHARP && look.look.card == CardStyle.QUIET -> RoundedCornerShape(2.dp)

        else -> CircleShape
    }

    /** Resolves semantic leading-edge side-sheet shape for [layout]. */
    fun sheetLeadingEdgeShapeFor(
        layout: LayoutPack,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): Shape = resolveSheetLeadingEdgeShape(layout, lcars)

    /** Resolves semantic input field shape for [layout]. */
    fun inputShapeFor(
        layout: LayoutPack,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): Shape = resolveInputShape(layout, lcars)

    /** Resolves semantic multi-line input field shape for [layout]. */
    fun multilineInputShapeFor(
        layout: LayoutPack,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): Shape = resolveMultilineInputShape(layout, lcars)

    /** Resolves semantic progress track shape for [layout]. */
    fun trackShapeFor(layout: LayoutPack): Shape = resolveTrackShape(layout)

    /** Resolves semantic header foreground/background pair for [layout]. */
    fun headerColorsFor(
        layout: LayoutPack,
        accentColor: Color,
        colorScheme: ColorScheme,
        extra: LinkpointColors? = null,
        highContrast: Boolean = false,
    ): Pair<Color, Color> = resolveHeaderColors(
        layout = layout,
        accentColor = accentColor,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = highContrast,
    )

    /** Resolves complete [ScreenHeaderStyle] tokens from [LayoutLook.head] and [LayoutLook.card]. */
    fun resolveScreenHeaderStyle(
        layout: LayoutPack,
        colorScheme: ColorScheme,
        typography: Typography,
        accentColor: Color = colorScheme.primary,
        extra: LinkpointColors? = null,
        highContrast: Boolean = false,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): ScreenHeaderStyle = app.linkpoint.viewer.theme.resolveScreenHeaderStyle(
        layout = layout,
        colorScheme = colorScheme,
        typography = typography,
        accentColor = accentColor,
        extra = extra,
        highContrast = highContrast,
        lcars = lcars,
    )

    /** Resolves shared [HeadStyle] divider treatment for screen and tool panel headers. */
    fun resolveHeadStyleDivider(layout: LayoutPack): ScreenHeaderDividerStyle = app.linkpoint.viewer.theme.resolveHeadStyleDivider(layout)

    /** Resolves shared [HeadStyle] title typography for screen and tool panel headers. */
    fun resolveHeadStyleTitleTypography(
        layout: LayoutPack,
        typography: Typography,
        lcarsSweepTitleLetterSpacing: TextUnit = lcarsTokensFor(layout).sweepTitleLetterSpacing,
    ): TextStyle = app.linkpoint.viewer.theme.resolveHeadStyleTitleTypography(
        layout = layout,
        typography = typography,
        lcarsSweepTitleLetterSpacing = lcarsSweepTitleLetterSpacing,
    )

    /** Resolves shared [HeadStyle] subtitle typography for screen and tool panel headers. */
    fun resolveHeadStyleSubtitleTypography(
        layout: LayoutPack,
        typography: Typography,
        useEditorialMastheadStyle: Boolean = false,
        lcarsSubtitleLetterSpacing: TextUnit = TextUnit.Unspecified,
    ): TextStyle = app.linkpoint.viewer.theme.resolveHeadStyleSubtitleTypography(
        layout = layout,
        typography = typography,
        useEditorialMastheadStyle = useEditorialMastheadStyle,
        lcarsSubtitleLetterSpacing = lcarsSubtitleLetterSpacing,
    )

    /** Resolves shared [HeadStyle] title casing transform for screen and tool panel headers. */
    fun resolveHeadStyleTitleCasing(layout: LayoutPack): ScreenHeaderCasing = app.linkpoint.viewer.theme.resolveHeadStyleTitleCasing(layout)

    /** Resolves semantic switch/toggle track shape for [layout]. */
    fun controlTrackShapeFor(layout: LayoutPack): Shape = resolveControlTrackShape(layout)

    /** Resolves semantic switch/toggle thumb shape for [layout]. */
    fun controlThumbShapeFor(layout: LayoutPack): Shape = resolveControlThumbShape(layout)

    /** Resolves semantic checkbox shape for [layout]. */
    fun checkboxShapeFor(layout: LayoutPack): Shape = resolveCheckboxShape(layout)

    /** Resolves semantic radio button shape for [layout]. */
    fun radioShapeFor(layout: LayoutPack): Shape = resolveRadioShape(layout)

    /** Resolves semantic slider track style for [layout]. */
    fun sliderTrackStyleFor(layout: LayoutPack): SliderTrackStyle = resolveSliderTrackStyle(layout)

    /** Resolves semantic avatar clip shape for [layout]. */
    fun avatarClipShapeFor(layout: LayoutPack): Shape = resolveAvatarClipShape(layout)

    /** Resolves semantic skin control profile for [layout], downgrading frosted styles when [highContrast] is active. */
    fun controlProfileFor(
        layout: LayoutPack,
        highContrast: Boolean = false,
    ): SkinControlProfile = resolveControlProfile(layout, highContrast = highContrast)

    /** Resolves semantic login header style for [layout]. */
    fun loginHeaderStyleFor(layout: LayoutPack): LoginHeaderStyle = resolveLoginHeaderStyle(layout)

    /** Resolves semantic preview card chrome for [layout]. */
    fun previewCardChromeFor(layout: LayoutPack): PreviewCardChrome = resolvePreviewCardChrome(layout)

    /**
     * Exhaustively resolves the [PresetGroupHeaderIndicator] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (layout.navChrome)` with no `else` branch so adding a new
     * layout pack fails compilation until its preset group header indicator is explicitly configured.
     */
    fun presetGroupHeaderIndicatorFor(layout: LayoutPack): PresetGroupHeaderIndicator = presetGroupHeaderIndicatorFor(layout.navChrome)

    fun presetGroupHeaderIndicatorFor(navChrome: NavChrome): PresetGroupHeaderIndicator = resolvePresetGroupHeaderIndicator(navChrome)

    /**
     * Exhaustively resolves [ToolPanelChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its tool panel chrome tokens are explicitly configured.
     */
    fun toolPanelChromeFor(layout: LayoutPack): ToolPanelChromeTokens = toolPanelChromeFor(layout.navChrome)

    fun toolPanelChromeFor(navChrome: NavChrome): ToolPanelChromeTokens = resolveToolPanelChrome(navChrome)

    /**
     * Exhaustively resolves [OverlayHeaderPaddingTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its overlay header padding tokens are explicitly configured.
     */
    fun overlayHeaderPaddingFor(layout: LayoutPack): OverlayHeaderPaddingTokens = resolveOverlayHeaderPadding(
        navChrome = layout.navChrome,
        lcars = lcarsTokensFor(layout),
    )

    fun overlayHeaderPaddingFor(
        navChrome: NavChrome,
        lcars: LcarsChromeTokens = standardLcarsTokens(),
    ): OverlayHeaderPaddingTokens = resolveOverlayHeaderPadding(navChrome, lcars)

    /**
     * Exhaustively resolves [DialogFooterChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its dialog footer chrome tokens are explicitly configured.
     */
    fun dialogFooterChromeFor(layout: LayoutPack): DialogFooterChromeTokens = dialogFooterChromeFor(layout.navChrome)

    fun dialogFooterChromeFor(navChrome: NavChrome): DialogFooterChromeTokens = resolveDialogFooterChrome(navChrome)

    /**
     * Exhaustively resolves [HudChipChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its HUD chip chrome tokens are explicitly configured.
     */
    fun hudChipChromeFor(layout: LayoutPack): HudChipChromeTokens = hudChipChromeFor(layout.navChrome)

    fun hudChipChromeFor(navChrome: NavChrome): HudChipChromeTokens = resolveHudChipChrome(navChrome)

    /**
     * Exhaustively resolves [SectionTitleChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its section title chrome tokens are explicitly configured.
     */
    fun sectionTitleChromeFor(layout: LayoutPack): SectionTitleChromeTokens = sectionTitleChromeFor(layout.navChrome)

    fun sectionTitleChromeFor(navChrome: NavChrome): SectionTitleChromeTokens = resolveSectionTitleChrome(navChrome)

    /**
     * Returns true when [layout] uses a flat `CardStyle.BOX` or `CardStyle.FLAT` surface that
     * resolves to `0.dp` card elevation (e.g. `TERMINAL`, `BRUTALIST`, `METRO`), so overlays
     * suppress tonal elevation and drop shadows while preserving their 1dp contrast border.
     */
    fun isFlatWireframeOverlay(layout: LayoutPack): Boolean = resolveIsFlatWireframeOverlay(layout)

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
    fun isFlatOverlayChrome(
        layout: LayoutPack,
        highContrast: Boolean = false,
    ): Boolean = resolveIsFlatOverlayChrome(layout = layout, highContrast = highContrast)

    /**
     * Effective [ShadowPolicy] for modal and floating overlays, suppressing elevation to
     * [ShadowPolicy.NONE] for flat overlay packs (and high-contrast rounded bevel packs such as
     * `SKEUOMORPH`) while preserving canonical [LayoutPack.shadowPolicy].
     */
    fun overlayShadowPolicyFor(
        layout: LayoutPack,
        highContrast: Boolean = false,
    ): ShadowPolicy = resolveOverlayShadowPolicy(layout = layout, highContrast = highContrast)

    /**
     * Returns true when [layout] uses flat 1dp wireframe HUD borders and angular status indicator
     * shapes (`TERMINAL` and `BRUTALIST`), scoped strictly to `CardStyle.BOX` so CRT packs like
     * `PIP_BOY` (`CardStyle.CRT`, `1.5.dp` border), flat tile packs like `METRO`
     * (`CardStyle.FLAT`, `NavChrome.TOP_PIVOT`), and hairline rule packs like `SWISS` keep their
     * existing HUD token policy.
     */
    fun usesWireframeHudChrome(layout: LayoutPack): Boolean = resolveUsesWireframeHudChrome(layout)

    /**
     * Shared active visual cue thickness policy for stateful HUD chips under [navChrome]:
     * `3.dp` bottom accent bar for [NavChrome.TOP_PIVOT], [wireframeBorderWidth] (default `1.dp`)
     * for flat wireframe HUD chrome ([NavChrome.BRUTALIST], [NavChrome.BOTTOM_TERMINAL]) and
     * hairline rule rail ([NavChrome.LEFT_RAIL]), and `2.dp` active border for all other framed packs.
     */
    fun hudChipActiveCueThicknessFor(
        navChrome: NavChrome,
        wireframeBorderWidth: Dp = 1.dp,
    ): Dp = resolveHudChipActiveCueThickness(
        navChrome = navChrome,
        wireframeBorderWidth = wireframeBorderWidth,
    )

    /**
     * Resolves the active HUD chip border width for [layout] using [usesWireframeHudChrome]
     * and the shared [hudChipActiveCueThicknessFor] policy.
     */
    fun hudChipActiveBorderWidthFor(
        layout: LayoutPack,
        controlBorderWidth: Dp = layout.borderWidth.coerceAtLeast(1.dp),
    ): Dp = resolveHudChipActiveBorderWidth(
        layout = layout,
        controlBorderWidth = controlBorderWidth,
    )

    /**
     * Converts a [Dp] corner radius into a [Shape], collapsing non-positive radii (or sharp bevel
     * overrides) to [RectangleShape], returning [cyberpunkChamferShape] for
     * [ChamferMode.ASYMMETRIC_TWO_CORNER], [CutCornerShape] for
     * [ChamferMode.SYMMETRIC_FOUR_CORNER] (or legacy `isChamfer = true` when [chamferMode] is
     * omitted), and [RoundedCornerShape] otherwise.
     */
    fun resolveDesktopCornerShape(
        radius: Dp,
        forceSharp: Boolean = false,
        isChamfer: Boolean = false,
        chamferMode: ChamferMode? = null,
    ): Shape = resolveDesktopCornerShapeInternal(
        radius = radius,
        forceSharp = forceSharp,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
    )

    /**
     * Applies [DesktopTextTransform] deterministically using root locale casing.
     */
    fun applyDesktopTextTransform(
        text: String,
        transform: DesktopTextTransform,
    ): String = applyDesktopTextTransformInternal(text = text, transform = transform)

    /**
     * Derives a Compose shadow elevation [Dp] from a [DesktopShadowSpec].
     * Returns `0.dp` when disabled or when rendering a hard pixel shadow (`blurRadius == 0.dp`).
     */
    fun resolveDesktopShadowElevation(
        shadow: DesktopShadowSpec,
        maxElevation: Dp = 16.dp,
    ): Dp = resolveDesktopShadowElevationInternal(shadow = shadow, maxElevation = maxElevation)

    /**
     * Pure, JVM-testable resolver for [DesktopMenuBarTokens] (all 6 fields) and
     * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
     * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
     */
    fun resolveDesktopMenuBarChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        isChamfer: Boolean = false,
        flatOverlayChrome: Boolean = false,
        chamferMode: ChamferMode? = null,
        layout: LayoutPack? = null,
    ): ResolvedDesktopMenuBarChrome = resolveDesktopMenuBarChromeInternal(
        desktopAdaptation = desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = isChamfer,
        flatOverlayChrome = flatOverlayChrome,
        chamferMode = chamferMode,
        layout = layout,
    )

    /**
     * Pure, JVM-testable resolver for [DesktopTaskbarTokens] (all 4 fields) and
     * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
     * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
     */
    fun resolveDesktopTaskbarChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        isChamfer: Boolean = false,
        chamferMode: ChamferMode? = null,
        layout: LayoutPack? = null,
    ): ResolvedDesktopTaskbarChrome = resolveDesktopTaskbarChromeInternal(
        desktopAdaptation = desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
        layout = layout,
    )

    /**
     * Pure, JVM-testable resolver for [DesktopAdaptationCameraHudTokens] (all 3 fields) and
     * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
     */
    fun resolveDesktopCameraHudChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        flatOverlayChrome: Boolean = false,
        isChamfer: Boolean = false,
        chamferMode: ChamferMode? = null,
    ): ResolvedDesktopCameraHudChrome = resolveDesktopCameraHudChromeInternal(
        desktopAdaptation = desktopAdaptation,
        isSharpBevel = isSharpBevel,
        flatOverlayChrome = flatOverlayChrome,
        isChamfer = isChamfer,
        chamferMode = chamferMode,
    )

    /**
     * Resolves desktop floater window chrome tokens for the requested [isActive] and [isShaded]
     * state, delegating to [resolveFloaterChromeInternal].
     */
    fun resolveFloaterChrome(
        layout: LayoutPack,
        colorScheme: ColorScheme,
        isActive: Boolean,
        isShaded: Boolean,
        desktopAdaptation: DesktopAdaptation = layout.desktopAdaptation,
        isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surface) >= 0.45,
        specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
        paletteOverlayColor: Color = Color.Unspecified,
        paletteOverlayOpacity: Float = 0f,
        paletteOverlayBlendMode: String? = null,
        highContrast: Boolean = false,
        lcars: LcarsChromeTokens = lcarsTokensFor(layout),
    ): ResolvedFloaterChrome = resolveFloaterChromeInternal(
        layout = layout,
        colorScheme = colorScheme,
        isActive = isActive,
        isShaded = isShaded,
        desktopAdaptation = desktopAdaptation,
        isLight = isLight,
        specularHighlight = specularHighlight,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        highContrast = highContrast,
        lcars = lcars,
    )

    private data class ResolvedPaletteEffectsBundle(
        val overlayEnabled: Boolean,
        val overlayColor: Color,
        val overlayOpacity: Float,
        val overlayBlendMode: String?,
        val shadow: ResolvedPaletteShadowTokens,
        val shimmer: ResolvedPaletteShimmerTokens,
    )

    private fun resolvePaletteEffectsBundle(
        paletteEffects: PaletteEffects?,
        highContrast: Boolean,
    ): ResolvedPaletteEffectsBundle {
        val rawOverlay = paletteEffects?.overlays
        val clampedOverlayOpacity = rawOverlay?.opacity?.coerceIn(0f, 1f) ?: 0f
        val overlayEnabled = rawOverlay != null && rawOverlay.enabled && clampedOverlayOpacity > 0f
        return ResolvedPaletteEffectsBundle(
            overlayEnabled = overlayEnabled,
            overlayColor = if (overlayEnabled) Color(rawOverlay.color) else Color.Unspecified,
            overlayOpacity = if (overlayEnabled) clampedOverlayOpacity else 0f,
            overlayBlendMode = if (overlayEnabled) rawOverlay.blendMode.trim().takeIf { it.isNotEmpty() } else null,
            shadow = resolvePaletteShadowTokens(shadows = paletteEffects?.shadows, highContrast = highContrast),
            shimmer = resolvePaletteShimmerTokens(shimmer = paletteEffects?.shimmer, highContrast = highContrast),
        )
    }

    fun resolve(
        layout: LayoutPack,
        colorScheme: ColorScheme,
        extra: LinkpointColors,
        paletteEffects: PaletteEffects? = null,
        paletteDesktopAdaptation: DesktopAdaptation? = null,
        compactDensityEnabled: Boolean = false,
        highContrast: Boolean = false,
        glassEnabled: Boolean = true,
    ): ResolvedLook {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val strictlyIsolatedLayout = isPressEditorialLayout(layout) ||
            isSwissGridLayout(layout) ||
            isBrutalistLayout(layout) ||
            isCyberpunkLayout(layout)
        val rawDesktopAdaptation = when {
            strictlyIsolatedLayout -> layout.desktopAdaptation

            layout.desktopAdaptation != DesktopAdaptation.DEFAULT -> mergePaletteDesktopShadowsInternal(
                layout = layout,
                base = layout.desktopAdaptation,
                paletteDesktopAdaptation = paletteDesktopAdaptation,
                isLight = extra.isLight,
                highContrast = highContrast,
            )

            else -> paletteDesktopAdaptation ?: layout.desktopAdaptation
        }
        val sanitizedDesktopAdaptation = if (layout.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
            rawDesktopAdaptation
        } else {
            val isStargatePack = layout.navChrome == NavChrome.STARGATE_COMMAND
            val rawHeaderStyle = rawDesktopAdaptation.windowChrome.headerStyle
            val disallowedHeaderStyle = rawHeaderStyle == DesktopHeaderStyle.LCARS_ELBOW ||
                (!isStargatePack && rawHeaderStyle == DesktopHeaderStyle.STARGATE_TACTICAL)
            val sanitizedWindowChrome = if (disallowedHeaderStyle) {
                rawDesktopAdaptation.windowChrome.copy(
                    headerStyle = layout.desktopAdaptation.windowChrome.headerStyle.takeUnless {
                        it == DesktopHeaderStyle.LCARS_ELBOW ||
                            (!isStargatePack && it == DesktopHeaderStyle.STARGATE_TACTICAL)
                    } ?: DesktopHeaderStyle.STANDARD,
                )
            } else {
                rawDesktopAdaptation.windowChrome
            }
            val sanitizedSweep = if (rawDesktopAdaptation.sweep.showElbowBar) {
                rawDesktopAdaptation.sweep.copy(showElbowBar = false)
            } else {
                rawDesktopAdaptation.sweep
            }
            if (sanitizedWindowChrome == rawDesktopAdaptation.windowChrome && sanitizedSweep == rawDesktopAdaptation.sweep) {
                rawDesktopAdaptation
            } else {
                rawDesktopAdaptation.copy(
                    windowChrome = sanitizedWindowChrome,
                    sweep = sanitizedSweep,
                )
            }
        }
        val resolvedDesktopAdaptation = normalizeZeroCornerDesktopAdaptationInternal(
            layout = layout,
            adaptation = sanitizedDesktopAdaptation,
        )
        val effectsBundle = resolvePaletteEffectsBundle(paletteEffects = paletteEffects, highContrast = highContrast)
        val paletteOverlayEnabled = effectsBundle.overlayEnabled
        val paletteOverlayColor = effectsBundle.overlayColor
        val paletteOverlayOpacity = effectsBundle.overlayOpacity
        val paletteOverlayBlendMode = effectsBundle.overlayBlendMode
        val paletteShadow = effectsBundle.shadow
        val paletteShimmer = effectsBundle.shimmer
        val lcarsTokens = lcarsTokensFor(layout)
        val floaterChromeStates = ResolvedFloaterChromeStates(
            activeExpanded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
                lcars = lcarsTokens,
            ),
            activeShaded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = true,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
                lcars = lcarsTokens,
            ),
            inactiveExpanded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = false,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
                lcars = lcarsTokens,
            ),
            inactiveShaded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = true,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
                lcars = lcarsTokens,
            ),
        )
        val look = layout.look
        val cardShape = cardShapeFor(layout)
        val panelShape = panelShapeFor(layout, lcarsTokens)
        val buttonShape = buttonShapeFor(layout)
        val badgeShape = badgeShapeFor(layout)
        val inputShape = inputShapeFor(layout, lcarsTokens)
        val multilineInputShape = multilineInputShapeFor(layout, lcarsTokens)
        val surfaceTokens = resolveSurfaceAndBorderTokens(
            layout = layout,
            look = look,
            colorScheme = colorScheme,
            extra = extra,
            lcarsTokens = lcarsTokens,
            buttonShape = buttonShape,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            highContrast = highContrast,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            paletteShadowElevation = paletteShadow.elevation,
        )
        val tileShape = surfaceTokens.tileShape
        val feedShape = surfaceTokens.feedShape
        val segShape = surfaceTokens.segShape
        val cardSurface = surfaceTokens.cardSurface
        val cardContrastSurface = surfaceTokens.cardContrastSurface
        val tileSurface = surfaceTokens.tileSurface
        val sectionSurface = surfaceTokens.sectionSurface
        val panelSurface = surfaceTokens.panelSurface
        val surfaceTreatment = surfaceTokens.surfaceTreatment
        val chromeProfile = surfaceTokens.chromeProfile
        val isFrosted = surfaceTokens.isFrosted
        val isGloss = surfaceTokens.isGloss
        val glossHighlight = surfaceTokens.glossHighlight
        val glossCardSurface = surfaceTokens.glossCardSurface
        val frostedCardEnvelope = surfaceTokens.frostedCardEnvelope
        val aquaPorcelainCardEnvelope = surfaceTokens.aquaPorcelainCardEnvelope
        val cardContentColor = surfaceTokens.cardContentColor
        val rawBorderColor = surfaceTokens.rawBorderColor
        val cardBorder = surfaceTokens.cardBorder
        val panelBorder = surfaceTokens.panelBorder
        val viewportOverlaySurface = surfaceTokens.viewportOverlaySurface
        val viewportOverlayBorder = surfaceTokens.viewportOverlayBorder
        val cardAccentBarWidth = surfaceTokens.cardAccentBarWidth
        val cardAccentBarColor = surfaceTokens.cardAccentBarColor
        val cardAccentOutlineWidth = surfaceTokens.cardAccentOutlineWidth
        val cardAccentOutlineColor = surfaceTokens.cardAccentOutlineColor
        val cardTopRuleWidth = surfaceTokens.cardTopRuleWidth
        val cardBottomRuleWidth = surfaceTokens.cardBottomRuleWidth
        val shadowPolicy = surfaceTokens.shadowPolicy
        val elevatedChrome = surfaceTokens.elevatedChrome
        val cardShadowElevation = surfaceTokens.cardShadowElevation
        val chromeShadowElevation = surfaceTokens.chromeShadowElevation
        val overlayShadowElevation = surfaceTokens.overlayShadowElevation
        val flatOverlayChrome = surfaceTokens.flatOverlayChrome
        val cardTonalElevation = surfaceTokens.cardTonalElevation
        val (headerFg, headerBg) = headerColorsFor(
            layout = layout,
            accentColor = colorScheme.primary,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
        val headerDividerColor = ColorContrast.ensureMinContrast(
            if (chromeProfile == ChromeProfile.TERMINAL_CRT || look.card == CardStyle.CHAMFER) {
                colorScheme.primary
            } else {
                colorScheme.outlineVariant
            },
            cardContrastSurface,
            chromeFloor,
        )

        // Button colors (WCAG 2.2 AA verified, including peak gloss compositing on GLOSS skins)
        val buttonTokens = resolveLookButtonColorTokens(
            look = look,
            chromeProfile = chromeProfile,
            colorScheme = colorScheme,
            extra = extra,
            cardContrastSurface = cardContrastSurface,
            glossCardSurface = glossCardSurface,
            glossHighlight = glossHighlight,
            frostedCardEnvelope = frostedCardEnvelope,
            isFrosted = isFrosted,
            isGloss = isGloss,
            paletteOverlayEnabled = paletteOverlayEnabled,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
        )
        val primaryBtnBg = buttonTokens.primaryBtnBg
        val primaryBtnFg = buttonTokens.primaryBtnFg
        val tonalBtnBg = buttonTokens.tonalBtnBg
        val tonalBtnFg = buttonTokens.tonalBtnFg
        val outlinedBtnBorder = buttonTokens.outlinedBtnBorder
        val outlinedBtnFg = buttonTokens.outlinedBtnFg
        val textBtnFg = buttonTokens.textBtnFg

        // Liquid Glass shell chrome translucent + damped AGSL contrast envelope
        val liquidGlassTokens = resolveLiquidGlassChromeTokens(
            colorScheme = colorScheme,
            extra = extra,
            isFrosted = isFrosted,
            highContrast = highContrast,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            frostedCardEnvelope = frostedCardEnvelope,
            withPaletteOverlay = { baseTint ->
                applyPaletteOverlayIfEnabled(
                    baseTint = baseTint,
                    paletteOverlayEnabled = paletteOverlayEnabled,
                    paletteOverlayColor = paletteOverlayColor,
                    paletteOverlayOpacity = paletteOverlayOpacity,
                    paletteOverlayBlendMode = paletteOverlayBlendMode,
                )
            },
        )
        val liquidGlassForeground = liquidGlassTokens.foreground
        val liquidGlassSecondaryForeground = liquidGlassTokens.secondaryForeground
        val liquidGlassAccentForeground = liquidGlassTokens.accentForeground
        val liquidGlassRimBorder = liquidGlassTokens.rimBorder
        val liquidGlassActivePillBorder = liquidGlassTokens.activePillBorder

        val macAquaPolicy = MacAquaAccessibilityPolicy.from(
            highContrast = highContrast,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
        )
        val macAquaPinstripeStripe = if (macAquaPolicy.allowPinstripe) {
            colorScheme.onSurface
        } else {
            colorScheme.surfaceContainerHigh
        }
        val macAquaPinstripeForeground = ColorContrast.bestOnMacAquaPinstripeColor(
            base = colorScheme.surfaceContainerHigh,
            stripeColor = macAquaPinstripeStripe,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )
        val macAquaPinstripeSecondaryForeground = ColorContrast.bestOnMacAquaPinstripeColor(
            base = colorScheme.surfaceContainerHigh,
            stripeColor = macAquaPinstripeStripe,
            preferred = colorScheme.onSurfaceVariant,
            minRatio = textFloor,
        )

        val controlTokens = resolveControlAndSegmentTokens(
            layout = layout,
            look = look,
            chromeProfile = chromeProfile,
            colorScheme = colorScheme,
            extra = extra,
            cardContrastSurface = cardContrastSurface,
            panelSurface = panelSurface,
            headerBg = headerBg,
            surfaceTreatment = surfaceTreatment,
            isFrosted = isFrosted,
            isGloss = isGloss,
            glossHighlight = glossHighlight,
            frostedCardEnvelope = frostedCardEnvelope,
            paletteOverlayEnabled = paletteOverlayEnabled,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
        )
        val chipActiveBg = controlTokens.chipActiveBg
        val chipActiveFg = controlTokens.chipActiveFg
        val chipInactiveBg = controlTokens.chipInactiveBg
        val chipInactiveFg = controlTokens.chipInactiveFg
        val chipBorderColor = controlTokens.chipBorderColor
        val segActiveBg = controlTokens.segActiveBg
        val segActiveFg = controlTokens.segActiveFg
        val segInactiveBg = controlTokens.segInactiveBg
        val segInactiveFg = controlTokens.segInactiveFg
        val inputContainer = controlTokens.inputContainer
        val inputFocusedBorder = controlTokens.inputFocusedBorder
        val inputUnfocusedBorder = controlTokens.inputUnfocusedBorder
        val inputTextColor = controlTokens.inputTextColor
        val inputPlaceholderColor = controlTokens.inputPlaceholderColor
        val inputFocusedLabelColor = controlTokens.inputFocusedLabelColor
        val inputSupportingTextColor = controlTokens.inputSupportingTextColor
        val controlTrackOn = controlTokens.controlTrackOn
        val controlTrackOff = controlTokens.controlTrackOff
        val controlThumbOn = controlTokens.controlThumbOn
        val controlThumbOff = controlTokens.controlThumbOff
        val controlBorder = controlTokens.controlBorder
        val focusRingColor = controlTokens.focusRingColor
        val focusRingHaloColor = controlTokens.focusRingHaloColor

        val densityTokens = densityTokensFor(layout, compactDensityEnabled = compactDensityEnabled)
        val rawBlur = paletteEffects?.blur
        val paletteBlurEnabled = !highContrast && rawBlur != null && rawBlur.enabled && rawBlur.radius > 0f
        val paletteBlurRadius = if (paletteBlurEnabled) rawBlur.radius.coerceAtLeast(0f) else 0f
        val backdropBlurRadiusDp = when {
            highContrast -> 0f
            rawBlur != null -> if (rawBlur.enabled) rawBlur.radius.coerceAtLeast(0f) else 0f
            surfaceTreatment == SurfaceTreatment.FROSTED -> defaultFrostedBackdropBlurRadiusDp(layout.navChrome)
            else -> 0f
        }

        val hudOverlayTokens = resolveHudOverlayLookTokens(
            layout = layout,
            look = look,
            chromeProfile = chromeProfile,
            colorScheme = colorScheme,
            lcarsTokens = lcarsTokens,
            cardContrastSurface = cardContrastSurface,
            panelSurface = panelSurface,
            highContrast = highContrast,
            chromeFloor = chromeFloor,
            glassEnabled = glassEnabled,
        )
        val controlBorderWidth = hudOverlayTokens.controlBorderWidth
        val hudChipActiveBorderWidth = hudOverlayTokens.hudChipActiveBorderWidth
        val hudChipInactiveAlpha = hudOverlayTokens.hudChipInactiveAlpha
        val hudChipLabelFontFamily = hudOverlayTokens.hudChipLabelFontFamily
        val hudOverlayBorderWidth = hudOverlayTokens.hudOverlayBorderWidth
        val statusDotShape = hudOverlayTokens.statusDotShape
        val hudStatusIndicatorShape = hudOverlayTokens.hudStatusIndicatorShape
        val swatchShape = hudOverlayTokens.swatchShape

        return ResolvedLook(
            look = look,
            layoutKey = layout.key,
            navChrome = layout.navChrome,
            cardShape = cardShape,
            tileShape = tileShape,
            panelShape = panelShape,
            feedShape = feedShape,
            cardSurface = cardSurface,
            cardContrastSurface = cardContrastSurface,
            tileSurface = tileSurface,
            sectionSurface = sectionSurface,
            panelSurface = panelSurface,
            viewportOverlaySurface = viewportOverlaySurface,
            cardContentColor = cardContentColor,
            rawBorderColor = rawBorderColor,
            cardBorder = cardBorder,
            panelBorder = panelBorder,
            viewportOverlayBorder = viewportOverlayBorder,
            cardAccentBarWidth = cardAccentBarWidth,
            cardAccentBarColor = cardAccentBarColor,
            cardAccentOutlineWidth = cardAccentOutlineWidth,
            cardAccentOutlineColor = cardAccentOutlineColor,
            cardTopRuleWidth = cardTopRuleWidth,
            cardBottomRuleWidth = cardBottomRuleWidth,
            cardTonalElevation = cardTonalElevation,
            cardShadowElevation = cardShadowElevation,
            chromeShadowElevation = chromeShadowElevation,
            overlayShadowElevation = overlayShadowElevation,
            shadowPolicy = shadowPolicy,
            elevatedChrome = elevatedChrome,
            flatOverlayChrome = flatOverlayChrome,
            surfaceTreatment = surfaceTreatment,
            chromeProfile = chromeProfile,
            usesMacAquaControls = usesMacAquaControls(layout),
            usesMacAquaFloatingDock = usesMacAquaFloatingDock(layout),
            headerBackground = headerBg,
            headerForeground = headerFg,
            headerDividerColor = headerDividerColor,
            buttonShape = buttonShape,
            badgeShape = badgeShape,
            chipShape = badgeShape,
            inputShape = inputShape,
            multilineInputShape = multilineInputShape,
            segShape = segShape,
            navIndicatorShape = navIndicatorShapeFor(layout),
            recessedSurface = colorScheme.surfaceDim,
            highlightedSurface = colorScheme.surfaceBright,
            primaryButtonContainer = primaryBtnBg,
            primaryButtonContent = primaryBtnFg,
            tonalButtonContainer = tonalBtnBg,
            tonalButtonContent = tonalBtnFg,
            outlinedButtonBorder = outlinedBtnBorder,
            outlinedButtonContent = outlinedBtnFg,
            textButtonContent = textBtnFg,
            chipActiveContainer = chipActiveBg,
            chipActiveContent = chipActiveFg,
            chipInactiveContainer = chipInactiveBg,
            chipInactiveContent = chipInactiveFg,
            chipBorderColor = chipBorderColor,
            segActiveContainer = segActiveBg,
            segActiveContent = segActiveFg,
            segInactiveContainer = segInactiveBg,
            segInactiveContent = segInactiveFg,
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
            controlTrackShape = controlTrackShapeFor(layout),
            progressTrackShape = trackShapeFor(layout),
            controlThumbShape = controlThumbShapeFor(layout),
            checkboxShape = checkboxShapeFor(layout),
            radioShape = radioShapeFor(layout),
            sliderTrackStyle = sliderTrackStyleFor(layout),
            controlProfile = controlProfileFor(layout, highContrast = highContrast),
            retroControlBevel = retroControlBevelFor(layout),
            focusRingColor = focusRingColor,
            focusRingHaloColor = focusRingHaloColor,
            focusRingStyle = focusRingStyleFor(layout, highContrast = highContrast),
            focusRingExtraInset = focusRingExtraInsetFor(layout),
            liquidGlassForeground = liquidGlassForeground,
            liquidGlassSecondaryForeground = liquidGlassSecondaryForeground,
            liquidGlassAccentForeground = liquidGlassAccentForeground,
            liquidGlassRimBorder = liquidGlassRimBorder,
            liquidGlassActivePillBorder = liquidGlassActivePillBorder,
            avatarClipShape = avatarClipShapeFor(layout),
            loginHeaderStyle = loginHeaderStyleFor(layout),
            previewCardChrome = previewCardChromeFor(layout),
            presetGroupHeaderIndicator = presetGroupHeaderIndicatorFor(layout),
            toolPanelChrome = toolPanelChromeFor(layout),
            overlayHeaderPadding = overlayHeaderPaddingFor(layout.navChrome, lcarsTokens),
            dialogFooterChrome = dialogFooterChromeFor(layout),
            hudChipChrome = hudChipChromeFor(layout),
            sectionTitleChrome = sectionTitleChromeFor(layout),
            worldChatChrome = worldChatChromeFor(layout.navChrome),
            radarChrome = radarChromeProfileFor(layout.navChrome),
            radialHudChrome = radialHudChromeProfileFor(layout.navChrome),
            spacingUnit = layout.spacingUnit,
            listSpacing = densityTokens.listSpacing,
            cardStackSpacing = cardStackSpacingFor(layout),
            densityTokens = densityTokens,
            chipsEnabled = look.chips,
            cornerProfile = layout.cornerProfile,
            densityProfile = layout.densityProfile,
            motionProfile = layout.motionProfile,
            controlBorderWidth = controlBorderWidth,
            hudChipActiveBorderWidth = hudChipActiveBorderWidth,
            hudChipInactiveAlpha = hudChipInactiveAlpha,
            hudChipLabelFontFamily = hudChipLabelFontFamily,
            hudChipLabelLetterSpacing = hudOverlayTokens.hudChipLabelLetterSpacing,
            chipLabelLetterSpacing = hudOverlayTokens.chipLabelLetterSpacing,
            hudOverlayBorderWidth = hudOverlayBorderWidth,
            hudOverlaySurfaceAlpha = hudOverlayTokens.hudOverlaySurfaceAlpha,
            hudBannerSurfaceAlpha = hudOverlayTokens.hudBannerSurfaceAlpha,
            hudMacroStripSurfaceAlpha = hudOverlayTokens.hudMacroStripSurfaceAlpha,
            hudBannerBorderAlpha = hudOverlayTokens.hudBannerBorderAlpha,
            hudOverlayBorderAlpha = hudOverlayTokens.hudOverlayBorderAlpha,
            statusDotShape = statusDotShape,
            hudStatusIndicatorShape = hudStatusIndicatorShape,
            swatchShape = swatchShape,
            uppercaseLabels = layout.uppercaseHeaders,
            headerLetterSpacing = layout.headerLetterSpacing,
            segmentedDividerAlpha = segmentedDividerAlphaFor(layout),
            bodyFontFamily = layout.bodyFontFamily,
            monoFontFamily = layout.monoFontFamily,
            measure = look.measure,
            paletteBlurEnabled = paletteBlurEnabled,
            paletteBlurRadius = paletteBlurRadius,
            backdropBlurRadiusDp = backdropBlurRadiusDp,
            paletteOverlayEnabled = paletteOverlayEnabled,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            paletteShadow = paletteShadow,
            paletteShimmer = paletteShimmer,
            isLight = extra.isLight,
            highContrast = highContrast,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            specularHighlight = extra.specularHighlight,
            lcars = lcarsTokens,
            desktopAdaptation = resolvedDesktopAdaptation,
            floaterChromeStates = floaterChromeStates,
            glossCardSurface = glossCardSurface,
            frostedCardEnvelope = frostedCardEnvelope,
            aquaPorcelainCardEnvelope = aquaPorcelainCardEnvelope,
            macAquaPinstripeForeground = macAquaPinstripeForeground,
            macAquaPinstripeSecondaryForeground = macAquaPinstripeSecondaryForeground,
            neutralOutlineColor = colorScheme.outline,
            neutralOutlineVariantColor = colorScheme.outlineVariant,
        )
    }

    /** Default fallback [ResolvedLook] for [LocalLinkpointLook] outside [LinkpointTheme]. */
    fun default(): ResolvedLook {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.DEFAULT
        val scheme = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        return resolve(layout, scheme, extra, palette.effects, palette.desktopAdaptation)
    }
}
