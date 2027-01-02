package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

private const val HUD_TOP_ESSENTIALS_PHONE_BASE_WIDTH_DP = 220f
private const val HUD_TOP_ESSENTIALS_TABLET_BASE_WIDTH_DP = 320f
private const val HUD_PERF_LAG_BASE_WIDTH_DP = 148f
private const val HUD_VOICE_CAPTIONS_BASE_WIDTH_DP = 240f
private const val HUD_HOP_ITINERARY_BASE_WIDTH_DP = 220f

/**
 * Pure-Kotlin estimated unmeasured 2D HUD cluster footprint in dp.
 */
data class Hud2dClusterFootprintDp(
    val widthDp: Float,
    val heightDp: Float,
)

/**
 * Estimates unmeasured dp width and height for [clusterId] using canonical live 2D HUD tokens and
 * budget helpers from `viewer-ui-state` combined with [layoutSettings] cluster scales.
 *
 * Enforces at least [HUD_MIN_TOUCH_TARGET] (`48.dp`) on each axis to match the live solver floor
 * in `solveActive2dClusterLayout`.
 */
fun estimateHud2dClusterFootprintDp(
    clusterId: Hud2dClusterId,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
): Hud2dClusterFootprintDp {
    val safeViewportW = viewportWidthDp.takeIf { it.isFinite() && it > 0f } ?: 360f
    val safeViewportH = viewportHeightDp.takeIf { it.isFinite() && it > 0f } ?: 780f
    val normalized = layoutSettings.normalized()
    val vpW = safeViewportW.dp
    val vpH = safeViewportH.dp
    val extraH = normalized.overlayExtraHorizontalInsetDp.dp
    val extraTop = normalized.overlayExtraTopInsetDp.dp
    val extraBottom = normalized.overlayExtraBottomInsetDp.dp
    val startRail = sideToolbarStartClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f)?.dp ?: 0.dp
    val endRail = sideToolbarEndClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f)?.dp ?: 0.dp
    val minAxis = HUD_MIN_TOUCH_TARGET.value

    val (rawW, rawH) = when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS -> {
            val isTablet = isTabletHudViewport(viewportWidthDp = vpW, viewportHeightDp = vpH)
            val baseWidth = if (isTablet) HUD_TOP_ESSENTIALS_TABLET_BASE_WIDTH_DP else HUD_TOP_ESSENTIALS_PHONE_BASE_WIDTH_DP
            val availableTopStartWidth = computeTopStartAvailableWidth(
                viewportWidthDp = vpW,
                topStartEndPadding = maxOf(HUD_MIN_TOP_END_WIDTH + 16.dp + extraH, endRail),
                startPadding = maxOf(8.dp + extraH, startRail),
                perfOverlayScale = normalized.perfOverlayScale,
            ).value
            val width = (baseWidth * normalized.topEssentialsScale)
                .coerceAtLeast(minAxis * 2f)
                .coerceAtMost(maxOf(minAxis, availableTopStartWidth))
            val height = maxOf(
                HUD_MIN_TOP_BAR_HEIGHT.value,
                computeScaledTouchTargetDp(scale = normalized.topEssentialsScale).value + 10f,
            )
            width to height
        }

        Hud2dClusterId.PERF_LAG -> {
            val maxCeiling = computePerfOverlayMaxWidthCeiling(
                perfOverlayScale = normalized.perfOverlayScale,
            ).value
            val width = (HUD_PERF_LAG_BASE_WIDTH_DP * normalized.perfOverlayScale)
                .coerceIn(minAxis * 2f, maxOf(minAxis * 2f, maxCeiling))
            val height = computeScaledTouchTargetDp(scale = normalized.perfOverlayScale).value
            width to height
        }

        Hud2dClusterId.MINIMAP -> {
            val availableHeight = (
                vpH -
                    HUD_MIN_TOP_BAR_HEIGHT -
                    HUD_MIN_BOTTOM_BAR_HEIGHT -
                    HUD_SLOT_VERTICAL_GUTTER * 2 -
                    extraTop -
                    extraBottom
                ).coerceAtLeast(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT)
            val budget = computeMinimapBudget(
                viewportWidthDp = vpW,
                availableHeightDp = availableHeight,
                scale = normalized.minimapScale,
                extraHorizontalInsetDp = extraH,
                sideToolbarStartClearanceDp = startRail,
                sideToolbarEndClearanceDp = endRail,
            )
            budget.widthDp.value to budget.totalHeightDp.value
        }

        Hud2dClusterId.CHAT_BAR -> {
            val width = computeChatBarMaxWidthDp(
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                scale = normalized.chatBarScale,
                extraHorizontalInsetDp = extraH,
                desktopCameraHudScale = normalized.desktopCameraHudScale,
                sideToolbarStartClearanceDp = startRail,
                sideToolbarEndClearanceDp = endRail,
            ).value
            val height = maxOf(
                HUD_MIN_BOTTOM_BAR_HEIGHT.value,
                computeScaledTouchTargetDp(scale = normalized.chatBarScale).value + 14f,
            )
            width to height
        }

        Hud2dClusterId.MOVEMENT_PAD -> {
            val diameter = computeJoystickDiameter(
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
                scale = normalized.movementPadScale,
                extraHorizontalInsetDp = extraH,
                extraBottomInsetDp = extraBottom,
            ).value
            diameter to diameter
        }

        Hud2dClusterId.ACTION_CLUSTER -> {
            val compactActionRows = safeViewportW < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
            val width = computeActionClusterFallbackWidthDp(
                compactActionRows = compactActionRows,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                actionClusterScale = normalized.actionClusterScale,
            ).value
            val height = computeActionClusterFallbackHeightDp(
                compactActionRows = compactActionRows,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                actionClusterScale = normalized.actionClusterScale,
            ).value
            width to height
        }

        Hud2dClusterId.DESKTOP_CAMERA_HUD -> {
            val fallback = resolveDesktopCameraHudScaledFallbackDimensions(
                desktopCameraHudScale = normalized.desktopCameraHudScale,
            )
            fallback.panelWidthDp.value to fallback.panelHeightDp.value
        }

        Hud2dClusterId.MACRO_STRIP -> {
            val fallback = resolveHudMacroStripFallbackDimensions(
                macroStripScale = normalized.macroStripScale,
            )
            fallback.widthDp.value to fallback.heightDp.value
        }

        Hud2dClusterId.VOICE_CAPTIONS -> {
            val width = (HUD_VOICE_CAPTIONS_BASE_WIDTH_DP * normalized.voiceCaptionsScale)
                .coerceIn(minAxis * 2f, HUD_CHAT_BAR_MAX_WIDTH.value)
            val height = computeScaledTouchTargetDp(scale = normalized.voiceCaptionsScale).value
            width to height
        }

        Hud2dClusterId.HOP_ITINERARY -> {
            val width = (HUD_HOP_ITINERARY_BASE_WIDTH_DP * normalized.hopItineraryScale)
                .coerceAtLeast(minAxis * 2f)
            val height = computeScaledTouchTargetDp(scale = normalized.hopItineraryScale).value
            width to height
        }
    }

    return Hud2dClusterFootprintDp(
        widthDp = rawW.coerceAtLeast(minAxis),
        heightDp = rawH.coerceAtLeast(minAxis),
    )
}
