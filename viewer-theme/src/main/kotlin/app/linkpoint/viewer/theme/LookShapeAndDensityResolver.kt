package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.sqrt

internal fun resolveRoundedCapHorizontalInsetInternal(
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

internal fun resolveButtonShape(layout: LayoutPack): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP -> LookResolver.PILL_CORNER_SHAPE

    CardStyle.CHAMFER -> {
        val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
        resolveChamferShape(layout = layout, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
    }

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(8.dp))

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
internal fun resolveBadgeShape(layout: LayoutPack): Shape = when (layout.look.card) {
    CardStyle.FLAT -> RectangleShape

    CardStyle.CAP, CardStyle.TONAL, CardStyle.GLOSS, CardStyle.FROSTED -> LookResolver.PILL_CORNER_SHAPE

    CardStyle.CHAMFER -> resolveChamferShape(
        layout = layout,
        role = ChamferSurfaceRole.BADGE,
    )

    CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

    CardStyle.BEVEL -> when {
        LookResolver.isSharpBevel(layout) -> RectangleShape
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
internal fun resolveHudStatusIndicatorShape(layout: LayoutPack): Shape = when {
    !layout.isSharpCorners -> CircleShape
    layout.look.card == CardStyle.CHAMFER -> resolveBadgeShape(layout)
    layout.cornerSmall == 0.dp -> RectangleShape
    else -> RoundedCornerShape(layout.cornerSmall.coerceAtMost(2.dp))
}

internal fun resolveDensityTokens(
    layout: LayoutPack,
    compactDensityEnabled: Boolean = false,
): ResolvedDensityTokens {
    val compactGapMin = GeneratedCanonicalDensityAndBevelTokens.COMPACT_GAP_MIN
    val compactGapMax = GeneratedCanonicalDensityAndBevelTokens.COMPACT_GAP_MAX
    if (compactDensityEnabled) {
        val compactBase = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        return if (layout.densityProfile == DensityProfile.COMPACT && layout.look.gap > 0.dp) {
            compactBase.copy(listSpacing = layout.look.gap.coerceIn(compactGapMin, compactGapMax))
        } else {
            compactBase
        }
    }
    val base = LookResolver.densityTokensFor(layout.densityProfile)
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

internal fun resolveNavIndicatorShape(layout: LayoutPack): Shape {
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
