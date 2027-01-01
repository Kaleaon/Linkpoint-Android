package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

private val HUD_CHAT_BAR_BOOK_CENTERED_MIN_WIDTH: Dp = 120.dp

/**
 * Computes the maximum width of the Bottom Chat Bar given viewport width, optional viewport height,
 * [scale], active horizontal edge insets, and optional foldable [safePaneWidthDp], ensuring it
 * stays within viewport and hinge-safe pane bounds, caps at
 * [HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH] (`360.dp`) on short landscape viewports (`< 480.dp` tall),
 * and reserves space for [DesktopCameraHudTaskbarToggle] plus [HUD_SLOT_HORIZONTAL_GUTTER] whenever
 * the full viewport qualifies as a desktop HUD viewport (`>= 840.dp x 480.dp`), including when
 * [safePaneWidthDp] constrains the bar to a narrower trailing book pane.
 */
fun computeChatBarMaxWidthDp(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp = Dp.Unspecified,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    hasDesktopTaskbar: Boolean = false,
    safePaneWidthDp: Dp = Dp.Unspecified,
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    measuredTaskbarToggleWidthDp: Dp = Dp.Unspecified,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
): Dp {
    val effectiveWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        minOf(viewportWidthDp, safePaneWidthDp)
    } else {
        viewportWidthDp
    }
    val isDesktopViewport = viewportHeightDp != Dp.Unspecified &&
        isDesktopHudViewport(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
        )
    val available = if (isDesktopViewport && !hasDesktopTaskbar) {
        val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
            desktopCameraHudScale = desktopCameraHudScale,
        )
        val taskbarToggleReserveDp = if (
            measuredTaskbarToggleWidthDp != Dp.Unspecified &&
            measuredTaskbarToggleWidthDp > 0.dp
        ) {
            maxOf(desktopCameraHudFallback.taskbarToggleReservedWidthDp, measuredTaskbarToggleWidthDp)
        } else {
            desktopCameraHudFallback.taskbarToggleReservedWidthDp
        }
        val baseDesktopReserve = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHorizontalInsetDp
        val startEdge = maxOf(baseDesktopReserve, sideToolbarStartClearanceDp)
        val endEdge = maxOf(baseDesktopReserve, sideToolbarEndClearanceDp)
        val taskbarClearance = taskbarToggleReserveDp + HUD_SLOT_HORIZONTAL_GUTTER
        val centeredAvailable = (effectiveWidthDp - startEdge - endEdge - taskbarClearance * 2).coerceAtLeast(0.dp)
        val isSafePaneConstrained = safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp
        if (isSafePaneConstrained && centeredAvailable < HUD_CHAT_BAR_BOOK_CENTERED_MIN_WIDTH) {
            (effectiveWidthDp - startEdge - endEdge - taskbarClearance).coerceAtLeast(0.dp)
        } else {
            centeredAvailable
        }
    } else {
        val baseEdge = 8.dp + extraHorizontalInsetDp
        val startReserve = maxOf(baseEdge, sideToolbarStartClearanceDp)
        val endReserve = maxOf(baseEdge, sideToolbarEndClearanceDp)
        (effectiveWidthDp - startReserve - endReserve).coerceAtLeast(0.dp)
    }
    val maxCap = if (
        viewportHeightDp != Dp.Unspecified &&
        viewportHeightDp > 0.dp &&
        viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    ) {
        HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH
    } else {
        HUD_CHAT_BAR_MAX_WIDTH
    }
    val base = minOf(available, maxCap)
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val minWidth = minOf(HUD_CHAT_BAR_MIN_WIDTH, available)
    return (base.value * clampedScale).dp.coerceIn(minWidth, available)
}
