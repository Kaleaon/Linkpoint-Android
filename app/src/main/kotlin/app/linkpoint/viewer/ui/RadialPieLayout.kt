package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.effectiveFontScale

/** Minimum safe margin from all viewport edges when anchoring [WorldRadialPieMenu]. */
internal const val RADIAL_PIE_VIEWPORT_MARGIN_DP = 115f

private val RADIAL_PIE_OUTER_RADIUS_DP = 108.dp
private val RADIAL_PIE_INNER_RADIUS_DP = 46.dp
private val RADIAL_PIE_RING_DIAMETER_DP = 216.dp
private val RADIAL_PIE_HUB_DIAMETER_DP = 90.dp
private val RADIAL_PIE_SLICE_TARGET_DP = 52.dp
internal val RADIAL_PIE_MORE_PILL_GAP_DP = 14.dp
internal val RADIAL_PIE_MORE_PILL_HEIGHT_DP = 48.dp
internal val RADIAL_PIE_EDGE_PAD_DP = 8.dp
private const val RADIAL_PIE_MIN_RING_DIAMETER_DP = 160f

/**
 * Resolved responsive geometry for [WorldRadialPieMenu], scaled proportionally with
 * [effectiveFontScale] and clamped to safe viewport bounds.
 */
internal data class RadialPieGeometry(
    val scaleFactor: Float,
    val outerRadiusDp: Dp,
    val innerRadiusDp: Dp,
    val ringDiameterDp: Dp,
    val hubDiameterDp: Dp,
    val sliceTargetDp: Dp,
    val viewportMarginDp: Float,
)

/**
 * Computes responsive radial pie menu dimensions for [viewportWidthDp] x [viewportHeightDp]
 * at the given [fontScale]. Scales radii, hub diameter, and slice targets proportionally with
 * font scale while clamping the outer ring inside safe viewport bounds with room for the
 * "More Actions" pill.
 */
internal fun computeRadialPieGeometry(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): RadialPieGeometry {
    val baseDiameter = RADIAL_PIE_RING_DIAMETER_DP.value
    val requestedScale = effectiveFontScale(fontScale, largeTypeEnabled).coerceIn(1.0f, 2.0f)
    val maxDiameterByWidth = (viewportWidthDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP)
    val verticalPillAllowance = RADIAL_PIE_MORE_PILL_GAP_DP.value +
        RADIAL_PIE_MORE_PILL_HEIGHT_DP.value * requestedScale
    val maxDiameterByHeight = (viewportHeightDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f - verticalPillAllowance)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP)
    val maxRingDiameter = minOf(maxDiameterByWidth, maxDiameterByHeight)
    val effectiveScale = ((baseDiameter * requestedScale).coerceAtMost(maxRingDiameter) / baseDiameter)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP / baseDiameter)
    val outerRadius = RADIAL_PIE_OUTER_RADIUS_DP.value * effectiveScale
    val innerRadius = RADIAL_PIE_INNER_RADIUS_DP.value * effectiveScale
    val ringDiameter = outerRadius * 2f
    val hubDiameter = (RADIAL_PIE_HUB_DIAMETER_DP.value * effectiveScale).coerceAtLeast(48f)
    val sliceTarget = (RADIAL_PIE_SLICE_TARGET_DP.value * effectiveScale).coerceAtLeast(48f)
    val marginDp = outerRadius + (RADIAL_PIE_VIEWPORT_MARGIN_DP - RADIAL_PIE_OUTER_RADIUS_DP.value)
    return RadialPieGeometry(
        scaleFactor = effectiveScale,
        outerRadiusDp = outerRadius.dp,
        innerRadiusDp = innerRadius.dp,
        ringDiameterDp = ringDiameter.dp,
        hubDiameterDp = hubDiameter.dp,
        sliceTargetDp = sliceTarget.dp,
        viewportMarginDp = marginDp,
    )
}

/**
 * Centers a pill of width [pillWidthPx] around [centerXPx] while clamping it inside
 * `[edgePadPx, viewportWidthPx - pillWidthPx - edgePadPx]`.
 */
internal fun computeClampedPillLeftPx(
    centerXPx: Float,
    pillWidthPx: Float,
    viewportWidthPx: Float,
    edgePadPx: Float,
    safeLeftPx: Float = 0f,
    safeRightPx: Float = 0f,
): Float {
    val safePillWidth = pillWidthPx.coerceAtLeast(0f)
    val minLeft = safeLeftPx.coerceAtLeast(0f) + edgePadPx
    val maxLeft = (viewportWidthPx - safeRightPx.coerceAtLeast(0f) - safePillWidth - edgePadPx).coerceAtLeast(minLeft)
    return (centerXPx - safePillWidth * 0.5f).coerceIn(minLeft, maxLeft)
}
