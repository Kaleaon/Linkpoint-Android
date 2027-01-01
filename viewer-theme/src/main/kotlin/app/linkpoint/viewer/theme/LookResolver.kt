package app.linkpoint.viewer.theme

import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.sqrt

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
    ): Dp {
        if (!cornerRadius.value.isFinite() || !containerHeight.value.isFinite()) return 0.dp
        if (cornerRadius <= 0.dp || containerHeight <= 0.dp) return 0.dp
        val radius = minOf(cornerRadius.value, containerHeight.value / 2f)
        val safeVertical = verticalPadding.value.takeIf { it.isFinite() } ?: 0f
        val clampedVerticalInset = safeVertical.coerceIn(0f, radius)
        val horizontalSpan = sqrt((clampedVerticalInset * (2f * radius - clampedVerticalInset)).toDouble())
        val clearance = (radius - horizontalSpan).coerceAtLeast(0.0)
        return ceil(clearance).toFloat().dp
    }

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
     * `[data-card-look="bevel"][data-head-look="titlebar"]` in `linkpoint-design`.
     */
    fun focusRingStyleFor(layout: LayoutPack): FocusRingStyle = if (layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR) {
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
    fun buttonShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> PILL_CORNER_SHAPE

        CardStyle.CHAMFER -> {
            val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
            resolveChamferShape(layout = layout, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
        }

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(8.dp))

        CardStyle.GLOSS -> if (layout.navChrome == NavChrome.FRUTIGER_AERO) {
            RoundedCornerShape(layout.cornerSmall)
        } else {
            RoundedCornerShape(999.dp)
        }

        CardStyle.FROSTED -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))

        CardStyle.SOFT -> if (layout.navChrome == NavChrome.MAC_AQUA || layout.cornerProfile == CornerProfile.PILLED) RoundedCornerShape(999.dp) else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(8.dp))

        CardStyle.TONAL -> RoundedCornerShape(999.dp)
    }

    /** Resolves semantic badge/chip shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun badgeShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP, CardStyle.TONAL, CardStyle.GLOSS, CardStyle.FROSTED -> PILL_CORNER_SHAPE

        CardStyle.CHAMFER -> resolveChamferShape(
            layout = layout,
            role = ChamferSurfaceRole.BADGE,
        )

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> when {
            isSharpBevel(layout) -> RectangleShape
            layout.look.chips -> RoundedCornerShape(999.dp)
            else -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
        }

        CardStyle.SOFT -> if (layout.look.chips) RoundedCornerShape(999.dp) else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
    }

    /**
     * Resolves semantic status indicator dot shape from [layout] geometry.
     * All 11 [CornerProfile.SHARP] packs resolve to non-circular pack geometry; rounded and pilled
     * packs keep [CircleShape].
     */
    fun hudStatusIndicatorShapeFor(layout: LayoutPack): Shape = when {
        !layout.isSharpCorners -> CircleShape
        layout.look.card == CardStyle.CHAMFER -> badgeShapeFor(layout)
        layout.cornerSmall == 0.dp -> RectangleShape
        else -> RoundedCornerShape(layout.cornerSmall.coerceAtMost(2.dp))
    }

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
    fun lcarsTokensFor(layout: LayoutPack): LcarsChromeTokens {
        val density = densityTokensFor(layout)
        val scale = when (density.densityProfile) {
            DensityProfile.COMPACT -> 0.90f
            DensityProfile.STANDARD -> 1.00f
            DensityProfile.COMFORTABLE -> 1.15f
        }
        val medium = layout.cornerMedium.coerceAtLeast(0.dp)
        val lowerEnd = (medium / 3f).coerceAtLeast(0.dp)
        return LcarsChromeTokens(
            elbowOuterRadius = 26.dp * scale,
            elbowInnerRadius = 16.dp * scale,
            compactElbowOuterRadius = 16.dp * scale,
            compactElbowInnerRadius = 10.dp * scale,
            worldElbowOuterRadius = 20.dp * scale,
            worldElbowInnerRadius = 12.dp * scale,
            sweepBarHeight = 16.dp * scale,
            compactSweepBarHeight = 14.dp * scale,
            worldSweepBarHeight = 12.dp * scale,
            elbowOverhang = 20.dp * scale,
            wideHeaderMinHeight = (58.dp * scale).coerceAtLeast(density.minTouchTarget),
            compactHeaderMinHeight = (52.dp * scale).coerceAtLeast(density.minTouchTarget),
            wideSpineWidth = 14.dp * scale,
            compactSpineWidth = 76.dp * scale,
            sweepAccentBlockWidth = 44.dp * scale,
            sweepEndCapWidth = 24.dp * scale,
            compactSweepAccentBlockWidth = 20.dp * scale,
            compactSweepEndCapWidth = 14.dp * scale,
            sectionCapWidth = 18.dp * scale,
            sectionCapHeight = 8.dp * scale,
            settingsCapWidth = 22.dp * scale,
            settingsCapHeight = 10.dp * scale,
            dragHandlePrimaryWidth = 28.dp * scale,
            dragHandleSecondaryWidth = 12.dp * scale,
            dragHandleHeight = 5.dp * scale,
            dragHandleGap = density.listSpacing * 0.5f,
            loginHeaderHeight = 24.dp * scale,
            loginSweepBarHeight = 10.dp * scale,
            loginEndCapWidth = 30.dp * scale,
            panelSpineGap = density.listSpacing * 0.4f,
            panelSpineSweepBarHeight = 8.dp * scale,
            panelSpineInnerRadius = 6.dp * scale,
            panelSpineVerticalPadding = 4.dp * scale,
            headerHorizontalPadding = density.screenPadding * 0.5f,
            headerVerticalPadding = density.screenPadding * 0.25f,
            worldHeaderHorizontalPadding = density.screenPadding * 0.25f,
            worldBadgeHorizontalPadding = density.cardPadding,
            worldBadgeVerticalPadding = density.rowVerticalPadding,
            dialogSweepBodyVerticalPadding = (10.dp + density.cardPadding * 0.5f).coerceAtMost(18.dp),
            cardAccentBarWidth = 10.dp * scale,
            sweepDeskTitleBarEndPadding = 5.dp * scale,
            pillInputEndClearance = (16.dp * scale).coerceAtLeast(12.dp),
            sweepDeskBottomCornerDelta = 8.dp * scale,
            floaterElbowBadgeMaxCapRadius = 24.dp * scale,
            floaterElbowSeparatorWidth = (2.dp * scale).coerceAtLeast(1.dp),
            toolHeaderHorizontalPadding = 12.dp * scale,
            toolHeaderVerticalPadding = 6.dp * scale,
            hudSurfaceBorderWidth = (1.5.dp * scale).coerceAtLeast(1.dp),
            sliderSegmentGap = 4.dp * scale,
            sliderSegmentHeight = (12.dp * scale).coerceAtMost(14.dp),
            activeTabIndicatorHeight = 3.dp,
            desktopBarSweepHeight = 6.dp * scale,
            desktopCameraHudSweepHeight = 4.dp * scale,
            desktopTaskbarPillCapHeight = 24.dp * scale,
            railMergedBadgeHeight = 20.dp * scale,
            railMergedBadgeVerticalPadding = 2.dp * scale,
            worldTopBarVerticalPadding = 16.dp * scale,
            worldBottomBarVerticalPadding = 2.dp * scale,
            codeBadgeDefaultVerticalPadding = 2.dp * scale,
            worldBadgeBaseTextWidth = 60.dp * scale,
            elbowLabelHorizontalPadding = round(6f * scale).dp,
            elbowLabelMeasurementBuffer = (2.dp * scale).coerceAtLeast(1.dp),
            railTwoRowMinHeight = 44.dp * scale,
            railTwoRowMinVerticalPadding = 4.dp * scale,
            terminatorMaxHeight = 48.dp * scale,
            terminatorVerticalPadding = 3.dp * scale,
            slimRailMaxWidth = (88.dp * scale).coerceAtLeast(88.dp),
            worldRailGap = 4.dp * scale,
            worldTopBarCompactHeight = (48.dp * scale).coerceAtLeast(density.minTouchTarget),
            worldTopBarHeight = (50.dp * scale).coerceAtLeast(density.minTouchTarget),
            worldBottomBarHeight = (52.dp * scale).coerceAtLeast(density.minTouchTarget),
            compactNavActiveIndicatorWidth = 24.dp * scale,
            compactNavTabIconSize = 18.dp * scale,
            railBaseItemHeight = (58.dp * scale).coerceAtLeast(density.minTouchTarget),
            railBaseSubItemHeight = (48.dp * scale).coerceAtLeast(density.minTouchTarget),
            railSubViewExtraFixedHeight = 8.dp * scale,
            slimRailItemHorizontalPadding = 2.dp * scale,
            wideRailItemHorizontalPadding = 6.dp * scale,
            slimRailIconSize = 13.dp * scale,
            wideRailIconSize = 15.dp * scale,
            railItemCompactVerticalPadding = 1.dp * scale,
            railItemMediumVerticalPadding = 2.dp * scale,
            railItemExpandedVerticalPadding = 5.dp * scale,
            railItemMediumHeightThreshold = (54.dp * scale).coerceAtLeast(density.minTouchTarget),
            railActiveIndicatorSlimWidth = 3.dp * scale,
            railActiveIndicatorWideWidth = 4.dp * scale,
            railActiveIndicatorCompactHeight = 18.dp * scale,
            railActiveIndicatorExpandedHeight = 26.dp * scale,
            slimRailSubViewStartIndent = 2.dp * scale,
            subViewBadgeMinSize = 16.dp * scale,
            subViewBadgeVerticalPadding = 1.dp * scale,
            dualRingSeparatorWidth = (1.5.dp * scale).coerceAtLeast(1.dp),
            slimRailLabelLetterSpacing = 0.sp,
            labelLetterSpacing = 0.8.sp,
            headerTitleLetterSpacing = 1.2.sp,
            sweepTitleLetterSpacing = 1.6.sp,
            feedCardShape = RoundedCornerShape(
                topStart = 16.dp * scale,
                topEnd = 8.dp * scale,
                bottomStart = 8.dp * scale,
                bottomEnd = 8.dp * scale,
            ),
            worldBadgeShape = RoundedCornerShape(
                topStart = medium,
                bottomStart = medium,
            ),
            lowerSpineCapShape = RoundedCornerShape(
                bottomStart = medium,
                topEnd = lowerEnd,
                bottomEnd = lowerEnd,
            ),
            panelShape = RoundedCornerShape(
                topStart = 24.dp * scale,
                topEnd = 10.dp * scale,
                bottomStart = 24.dp * scale,
                bottomEnd = 10.dp * scale,
            ),
            sheetTopShape = RoundedCornerShape(
                topStart = 24.dp * scale,
                topEnd = 10.dp * scale,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
            sheetLeadingEdgeShape = RoundedCornerShape(
                topStart = 24.dp * scale,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = 10.dp * scale,
            ),
            inputShape = RoundedCornerShape(
                topStart = 6.dp * scale,
                bottomStart = 6.dp * scale,
                topEnd = 999.dp,
                bottomEnd = 999.dp,
            ),
            multilineInputShape = RoundedCornerShape(
                topStart = 6.dp * scale,
                bottomStart = 6.dp * scale,
                topEnd = 12.dp * scale,
                bottomEnd = 12.dp * scale,
            ),
        )
    }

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
    ): ResolvedDensityTokens {
        val compactGapMin = GeneratedCanonicalDensityAndBevelTokens.COMPACT_GAP_MIN
        val compactGapMax = GeneratedCanonicalDensityAndBevelTokens.COMPACT_GAP_MAX
        if (compactDensityEnabled) {
            val compactBase = densityTokensFor(DensityProfile.COMPACT)
            return if (layout.densityProfile == DensityProfile.COMPACT && layout.look.gap > 0.dp) {
                compactBase.copy(listSpacing = layout.look.gap.coerceIn(compactGapMin, compactGapMax))
            } else {
                compactBase
            }
        }
        val base = densityTokensFor(layout.densityProfile)
        return when {
            layout.navChrome == NavChrome.SWISS_GRID -> base.copy(
                rowVerticalPadding = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.rowVerticalPadding,
                microSpacing = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.microSpacing,
                compactSpacing = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.compactSpacing,
                listSpacing = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.listSpacing,
                screenPadding = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.screenPadding,
                cardPadding = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.cardPadding,
                sectionSpacing = GeneratedCanonicalDensityAndBevelTokens.SwissGridOverride.sectionSpacing,
            )

            layout.navChrome == NavChrome.FRUTIGER_AERO -> base.copy(
                microSpacing = GeneratedCanonicalDensityAndBevelTokens.FrutigerAeroOverride.microSpacing,
                compactSpacing = GeneratedCanonicalDensityAndBevelTokens.FrutigerAeroOverride.compactSpacing,
                listSpacing = layout.look.gap,
                screenPadding = layout.spacingUnit,
                cardPadding = layout.spacingUnit,
            )

            layout.navChrome == NavChrome.BOTTOM_TERMINAL -> base.copy(
                microSpacing = GeneratedCanonicalDensityAndBevelTokens.BottomTerminalOverride.microSpacing,
                compactSpacing = GeneratedCanonicalDensityAndBevelTokens.BottomTerminalOverride.compactSpacing,
                listSpacing = layout.look.gap,
            )

            layout.densityProfile == DensityProfile.COMPACT && layout.look.gap > 0.dp ->
                base.copy(listSpacing = layout.look.gap.coerceIn(compactGapMin, compactGapMax))

            else -> base
        }
    }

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
    fun navIndicatorShapeFor(layout: LayoutPack): Shape {
        if (layout.look.card == CardStyle.CHAMFER) {
            val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
            return resolveChamferShape(layout = layout, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
        }
        val radius = layout.navIndicatorRadius
        return if (radius.isZero) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = radius.topStart,
                topEnd = radius.topEnd,
                bottomEnd = radius.bottomEnd,
                bottomStart = radius.bottomStart,
            )
        }
    }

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

    private fun cardShadowElevationFor(layout: LayoutPack): Dp = resolveCardShadowElevation(layout)

    /**
     * Returns true when [layout] uses a flat `CardStyle.BOX` or `CardStyle.FLAT` surface that
     * resolves to `0.dp` card elevation (e.g. `TERMINAL`, `BRUTALIST`, `METRO`), so overlays
     * suppress tonal elevation and drop shadows while preserving their 1dp contrast border.
     */
    fun isFlatWireframeOverlay(layout: LayoutPack): Boolean = (layout.look.card == CardStyle.BOX || layout.look.card == CardStyle.FLAT) &&
        cardShadowElevationFor(layout) == 0.dp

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
    ): Boolean = isFlatWireframeOverlay(layout) ||
        (
            isSwissGridLayout(layout) &&
                layout.look.card == CardStyle.RULE &&
                layout.cornerProfile == CornerProfile.SHARP &&
                cardShadowElevationFor(layout) == 0.dp
            ) ||
        (highContrast && layout.look.card == CardStyle.BEVEL && !isSharpBevel(layout))

    /**
     * Effective [ShadowPolicy] for modal and floating overlays, suppressing elevation to
     * [ShadowPolicy.NONE] for flat overlay packs (and high-contrast rounded bevel packs such as
     * `SKEUOMORPH`) while preserving canonical [LayoutPack.shadowPolicy].
     */
    fun overlayShadowPolicyFor(
        layout: LayoutPack,
        highContrast: Boolean = false,
    ): ShadowPolicy = if (isFlatOverlayChrome(layout, highContrast = highContrast)) ShadowPolicy.NONE else layout.shadowPolicy

    /**
     * Returns true when [layout] uses flat 1dp wireframe HUD borders and angular status indicator
     * shapes (`TERMINAL` and `BRUTALIST`), scoped strictly to `CardStyle.BOX` so CRT packs like
     * `PIP_BOY` (`CardStyle.CRT`, `1.5.dp` border), flat tile packs like `METRO`
     * (`CardStyle.FLAT`, `NavChrome.TOP_PIVOT`), and hairline rule packs like `SWISS` keep their
     * existing HUD token policy.
     */
    fun usesWireframeHudChrome(layout: LayoutPack): Boolean = layout.look.card == CardStyle.BOX && cardShadowElevationFor(layout) == 0.dp

    /**
     * Shared active visual cue thickness policy for stateful HUD chips under [navChrome]:
     * `3.dp` bottom accent bar for [NavChrome.TOP_PIVOT], [wireframeBorderWidth] (default `1.dp`)
     * for flat wireframe HUD chrome ([NavChrome.BRUTALIST], [NavChrome.BOTTOM_TERMINAL]), and
     * `2.dp` active border for all other framed packs.
     */
    fun hudChipActiveCueThicknessFor(
        navChrome: NavChrome,
        wireframeBorderWidth: Dp = 1.dp,
    ): Dp = when (navChrome) {
        NavChrome.TOP_PIVOT -> 3.dp

        NavChrome.BRUTALIST, NavChrome.BOTTOM_TERMINAL -> wireframeBorderWidth

        NavChrome.BOTTOM_DOCK,
        NavChrome.LCARS_SPLIT_FRAME,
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
        NavChrome.SKEUOMORPH,
        NavChrome.CYBERPUNK,
        -> 2.dp
    }

    /**
     * Resolves the active HUD chip border width for [layout] using [usesWireframeHudChrome]
     * and the shared [hudChipActiveCueThicknessFor] policy.
     */
    fun hudChipActiveBorderWidthFor(
        layout: LayoutPack,
        controlBorderWidth: Dp = layout.borderWidth.coerceAtLeast(1.dp),
    ): Dp = when {
        layout.navChrome == NavChrome.TOP_PIVOT -> hudChipActiveCueThicknessFor(NavChrome.TOP_PIVOT)
        usesWireframeHudChrome(layout) -> controlBorderWidth
        else -> 2.dp
    }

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
    ): Shape {
        if (forceSharp || radius <= 0.dp) return RectangleShape
        val effectiveChamferMode = chamferMode ?: if (isChamfer) {
            ChamferMode.SYMMETRIC_FOUR_CORNER
        } else {
            ChamferMode.NONE
        }
        return when (effectiveChamferMode) {
            ChamferMode.ASYMMETRIC_TWO_CORNER -> cyberpunkChamferShape(radius)
            ChamferMode.SYMMETRIC_FOUR_CORNER -> CutCornerShape(radius)
            ChamferMode.NONE -> RoundedCornerShape(radius)
        }
    }

    /**
     * Applies [DesktopTextTransform] deterministically using root locale casing.
     */
    fun applyDesktopTextTransform(
        text: String,
        transform: DesktopTextTransform,
    ): String = when (transform) {
        DesktopTextTransform.UPPERCASE -> text.uppercase()
        DesktopTextTransform.LOWERCASE -> text.lowercase()
        DesktopTextTransform.NONE -> text
    }

    /**
     * Derives a Compose shadow elevation [Dp] from a [DesktopShadowSpec].
     * Returns `0.dp` when disabled or when rendering a hard pixel shadow (`blurRadius == 0.dp`).
     */
    fun resolveDesktopShadowElevation(
        shadow: DesktopShadowSpec,
        maxElevation: Dp = 16.dp,
    ): Dp = when {
        !shadow.enabled -> 0.dp
        shadow.blurRadius <= 0.dp -> 0.dp
        else -> (shadow.blurRadius / 3f).coerceIn(1.dp, maxElevation)
    }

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
    ): ResolvedDesktopMenuBarChrome {
        val menuBar = desktopAdaptation.menuBar
        val sweep = desktopAdaptation.sweep
        val controlShape = resolveDesktopCornerShape(
            radius = desktopAdaptation.windowChrome.controlRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        )
        val dropdownShape = resolveDesktopCornerShape(
            radius = menuBar.dropdownRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        )
        val titleCapShape = resolveDesktopCornerShape(
            radius = sweep.titleCapRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
            chamferMode = chamferMode,
        )
        val suppressShadow = isSharpBevel || flatOverlayChrome
        return ResolvedDesktopMenuBarChrome(
            height = menuBar.height.coerceAtLeast(48.dp),
            fontSize = menuBar.fontSize,
            letterSpacingEm = menuBar.letterSpacingEm,
            textTransform = menuBar.textTransform,
            controlShape = controlShape,
            dropdownRadius = menuBar.dropdownRadius,
            dropdownShape = dropdownShape,
            dropdownShadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else menuBar.dropdownShadow,
            dropdownShadowElevation = if (suppressShadow) {
                0.dp
            } else {
                resolveDesktopShadowElevation(menuBar.dropdownShadow)
            },
            elbowWidth = sweep.elbowWidth,
            titleCapRadius = sweep.titleCapRadius,
            titleCapShape = titleCapShape,
            accentBand = sweep.accentBand,
            showElbowBar = sweep.showElbowBar,
        )
    }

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
    ): ResolvedDesktopTaskbarChrome {
        val taskbar = desktopAdaptation.taskbar
        val sweep = desktopAdaptation.sweep
        val isMetroTaskbar = if (layout != null) {
            layout.look.head == HeadStyle.PIVOT &&
                layout.look.card == CardStyle.FLAT &&
                desktopAdaptation.menuBar.textTransform == DesktopTextTransform.LOWERCASE
        } else {
            desktopAdaptation.windowChrome.headerStyle == DesktopHeaderStyle.FLAT &&
                desktopAdaptation.menuBar.textTransform == DesktopTextTransform.LOWERCASE
        }
        return ResolvedDesktopTaskbarChrome(
            height = taskbar.height.coerceAtLeast(48.dp),
            buttonRadius = taskbar.buttonRadius,
            buttonShape = resolveDesktopCornerShape(
                radius = taskbar.buttonRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            dockAlignment = taskbar.dockAlignment,
            quickChatBorderRadius = taskbar.quickChatBorderRadius,
            quickChatShape = resolveDesktopCornerShape(
                radius = taskbar.quickChatBorderRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            elbowWidth = sweep.elbowWidth,
            titleCapRadius = sweep.titleCapRadius,
            titleCapShape = resolveDesktopCornerShape(
                radius = sweep.titleCapRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            accentBand = sweep.accentBand,
            showElbowBar = sweep.showElbowBar,
            labelTextTransform = if (isMetroTaskbar) DesktopTextTransform.LOWERCASE else DesktopTextTransform.NONE,
            useMonospaceDockLabels = !isMetroTaskbar,
            activeLabelFontWeight = if (isMetroTaskbar) FontWeight.Bold else FontWeight.SemiBold,
            inactiveLabelFontWeight = if (isMetroTaskbar) FontWeight.Light else FontWeight.Normal,
        )
    }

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
    ): ResolvedDesktopCameraHudChrome {
        val cameraHud = desktopAdaptation.cameraHud
        val sweep = desktopAdaptation.sweep
        val suppressShadow = isSharpBevel || flatOverlayChrome
        return ResolvedDesktopCameraHudChrome(
            panelRadius = cameraHud.panelRadius,
            panelShape = resolveDesktopCornerShape(
                radius = cameraHud.panelRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            buttonRadius = cameraHud.buttonRadius,
            buttonShape = resolveDesktopCornerShape(
                radius = cameraHud.buttonRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            shadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else cameraHud.shadow,
            shadowElevation = if (suppressShadow) 0.dp else resolveDesktopShadowElevation(cameraHud.shadow, maxElevation = 12.dp),
            elbowWidth = sweep.elbowWidth,
            titleCapRadius = sweep.titleCapRadius,
            titleCapShape = resolveDesktopCornerShape(
                radius = sweep.titleCapRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
                chamferMode = chamferMode,
            ),
            accentBand = sweep.accentBand,
            showElbowBar = sweep.showElbowBar,
        )
    }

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

    private val DAYLIGHT_FALLBACK_WINDOW_SHADOW: DesktopShadowSpec = DesktopShadowSpec(
        enabled = true,
        offsetX = 0.dp,
        offsetY = 10.dp,
        blurRadius = 26.dp,
        color = Color(0x33000000),
    )

    private val DAYLIGHT_FALLBACK_DROPDOWN_SHADOW: DesktopShadowSpec = DesktopShadowSpec(
        enabled = true,
        offsetX = 0.dp,
        offsetY = 8.dp,
        blurRadius = 20.dp,
        color = Color(0x2E000000),
    )

    private fun resolveElevatedDesktopShadowSlot(
        packShadow: DesktopShadowSpec,
        defaultShadow: DesktopShadowSpec,
        paletteShadow: DesktopShadowSpec?,
        isLight: Boolean,
        lightFallback: DesktopShadowSpec? = null,
    ): DesktopShadowSpec {
        if (packShadow != defaultShadow) return packShadow
        if (paletteShadow != null && paletteShadow.enabled && paletteShadow.blurRadius > 0.dp) {
            return paletteShadow
        }
        return if (isLight && lightFallback != null) lightFallback else packShadow
    }

    private fun mergePaletteDesktopShadows(
        layout: LayoutPack,
        base: DesktopAdaptation,
        paletteDesktopAdaptation: DesktopAdaptation?,
        isLight: Boolean,
        highContrast: Boolean = false,
    ): DesktopAdaptation {
        if (overlayShadowPolicyFor(layout, highContrast = highContrast) != ShadowPolicy.ELEVATED) return base
        val mergedWindowShadow = resolveElevatedDesktopShadowSlot(
            packShadow = base.windowChrome.shadow,
            defaultShadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
            paletteShadow = paletteDesktopAdaptation?.windowChrome?.shadow,
            isLight = isLight,
            lightFallback = DAYLIGHT_FALLBACK_WINDOW_SHADOW,
        )
        val mergedDropdownShadow = resolveElevatedDesktopShadowSlot(
            packShadow = base.menuBar.dropdownShadow,
            defaultShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
            paletteShadow = paletteDesktopAdaptation?.menuBar?.dropdownShadow,
            isLight = isLight,
            lightFallback = DAYLIGHT_FALLBACK_DROPDOWN_SHADOW,
        )
        val mergedCameraHudShadow = resolveElevatedDesktopShadowSlot(
            packShadow = base.cameraHud.shadow,
            defaultShadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
            paletteShadow = paletteDesktopAdaptation?.cameraHud?.shadow,
            isLight = isLight,
        )
        if (
            mergedWindowShadow == base.windowChrome.shadow &&
            mergedDropdownShadow == base.menuBar.dropdownShadow &&
            mergedCameraHudShadow == base.cameraHud.shadow
        ) {
            return base
        }
        return base.copy(
            windowChrome = base.windowChrome.copy(shadow = mergedWindowShadow),
            menuBar = base.menuBar.copy(dropdownShadow = mergedDropdownShadow),
            cameraHud = base.cameraHud.copy(shadow = mergedCameraHudShadow),
        )
    }

    private fun normalizeZeroCornerDesktopAdaptation(
        layout: LayoutPack,
        adaptation: DesktopAdaptation,
    ): DesktopAdaptation {
        if (!layout.collapsesToZeroCornerRadius ||
            layout.look.card == CardStyle.CHAMFER ||
            layout.navChrome == NavChrome.WINAMP_CLASSIC
        ) {
            return adaptation
        }
        val wc = adaptation.windowChrome
        val menuBar = adaptation.menuBar
        val taskbar = adaptation.taskbar
        val cameraHud = adaptation.cameraHud
        val sweep = adaptation.sweep
        val alreadyNormalized = wc.cornerStyle == DesktopCornerStyle.SHARP &&
            wc.panelRadius == 0.dp &&
            wc.controlRadius == 0.dp &&
            menuBar.dropdownRadius == 0.dp &&
            taskbar.buttonRadius == 0.dp &&
            taskbar.quickChatBorderRadius == 0.dp &&
            cameraHud.panelRadius == 0.dp &&
            cameraHud.buttonRadius == 0.dp &&
            sweep.titleCapRadius == 0.dp
        if (alreadyNormalized) return adaptation
        return adaptation.copy(
            windowChrome = wc.copy(
                cornerStyle = DesktopCornerStyle.SHARP,
                panelRadius = 0.dp,
                controlRadius = 0.dp,
            ),
            menuBar = menuBar.copy(
                dropdownRadius = 0.dp,
            ),
            taskbar = taskbar.copy(
                buttonRadius = 0.dp,
                quickChatBorderRadius = 0.dp,
            ),
            cameraHud = cameraHud.copy(
                panelRadius = 0.dp,
                buttonRadius = 0.dp,
            ),
            sweep = sweep.copy(
                titleCapRadius = 0.dp,
            ),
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
    ): ResolvedLook {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val strictlyIsolatedLayout = isPressEditorialLayout(layout) ||
            isSwissGridLayout(layout) ||
            isBrutalistLayout(layout) ||
            isCyberpunkLayout(layout)
        val rawDesktopAdaptation = when {
            strictlyIsolatedLayout -> layout.desktopAdaptation

            layout.desktopAdaptation != DesktopAdaptation.DEFAULT -> mergePaletteDesktopShadows(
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
        val resolvedDesktopAdaptation = normalizeZeroCornerDesktopAdaptation(
            layout = layout,
            adaptation = sanitizedDesktopAdaptation,
        )
        val rawOverlay = paletteEffects?.overlays
        val clampedOverlayOpacity = rawOverlay?.opacity?.coerceIn(0f, 1f) ?: 0f
        val paletteOverlayEnabled = rawOverlay != null && rawOverlay.enabled && clampedOverlayOpacity > 0f
        val paletteOverlayColor = if (paletteOverlayEnabled) Color(rawOverlay.color) else Color.Unspecified
        val paletteOverlayOpacity = if (paletteOverlayEnabled) clampedOverlayOpacity else 0f
        val paletteOverlayBlendMode = if (paletteOverlayEnabled) {
            rawOverlay.blendMode.trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }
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
                baseTint = applyPaletteOverlayIfEnabled(paletteOverlayEnabled = paletteOverlayEnabled, paletteOverlayColor = paletteOverlayColor, paletteOverlayOpacity = paletteOverlayOpacity, paletteOverlayBlendMode = paletteOverlayBlendMode, baseTint = colorScheme.surfaceContainerHigh),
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

        val controlBorderWidth = layout.borderWidth.coerceAtLeast(if (highContrast) 2.dp else 1.dp)
        val isBrutalist = chromeProfile == ChromeProfile.BRUTALIST
        val usesWireframeHud = usesWireframeHudChrome(layout)
        val hudChipActiveBorderWidth = hudChipActiveBorderWidthFor(layout, controlBorderWidth)
        val hudChipInactiveAlpha = when {
            isBrutalist || highContrast -> 1.0f
            look.card == CardStyle.CAP -> lcarsTokens.hudChipInactiveAlpha
            else -> 0.88f
        }
        val hudChipLabelFontFamily = if (isBrutalist) layout.monoFontFamily else layout.bodyFontFamily
        val hudChipLabelLetterSpacing = when {
            isBrutalist -> layout.headerLetterSpacing.em
            layout.uppercaseHeaders -> 0.9.sp
            else -> 0.sp
        }
        val isCyberpunkOrWireframeHud = usesWireframeHud || layout.navChrome == NavChrome.CYBERPUNK
        val hudOverlayBorderWidth = if (usesWireframeHud || highContrast) controlBorderWidth else 1.5.dp
        val hudOverlaySurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudBannerSurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudMacroStripSurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudBorderSurfaces = listOf(
            cardContrastSurface,
            panelSurface,
            colorScheme.surfaceContainer,
            colorScheme.background,
        )
        val hudBannerBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast) {
            1.0f
        } else {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = colorScheme.outlineVariant.copy(alpha = 0.85f),
                backgrounds = hudBorderSurfaces,
                minRatio = chromeFloor,
            ).alpha
        }
        val hudOverlayBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast) {
            1.0f
        } else {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = colorScheme.outlineVariant.copy(alpha = 0.55f),
                backgrounds = hudBorderSurfaces,
                minRatio = chromeFloor,
            ).alpha
        }
        val statusDotShape = when {
            layout.look.card == CardStyle.CHAMFER -> badgeShapeFor(layout)
            layout.cornerProfile == CornerProfile.SHARP -> RectangleShape
            else -> CircleShape
        }
        val hudStatusIndicatorShape = hudStatusIndicatorShapeFor(layout)
        val swatchShape = swatchShapeFor(layout)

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
            focusRingStyle = focusRingStyleFor(layout),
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
            hudChipLabelLetterSpacing = hudChipLabelLetterSpacing,
            hudOverlayBorderWidth = hudOverlayBorderWidth,
            hudOverlaySurfaceAlpha = hudOverlaySurfaceAlpha,
            hudBannerSurfaceAlpha = hudBannerSurfaceAlpha,
            hudMacroStripSurfaceAlpha = hudMacroStripSurfaceAlpha,
            hudBannerBorderAlpha = hudBannerBorderAlpha,
            hudOverlayBorderAlpha = hudOverlayBorderAlpha,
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
