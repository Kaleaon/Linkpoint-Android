package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import app.linkpoint.viewer.data.ThumbstickPlacement
import kotlin.math.PI

/**
 * Single-item priority banner kinds rendered in the Top-Center HUD slot of [WorldScreen].
 * Ordered strictly from highest to lowest priority so overlapping status banners never stack.
 */
enum class TopCenterBannerKind {
    HUD_ADJUST,
    DIAGNOSTIC_PICK,
    MCP_APPROVAL,
    LOVENSE_CONSENT,
    RENDER_FALLBACK,
    AUTOPILOT,
    CAPTURE_STATUS,
}

/** Pure, JVM-testable priority resolver for the World HUD top-center banner slot. */
object WorldHudBannerQueue {
    fun selectHighestPriority(
        hudAdjustActive: Boolean = false,
        diagnosticPickActive: Boolean = false,
        mcpApprovalPending: Boolean = false,
        lovenseConsentPending: Boolean = false,
        renderFallbackVisible: Boolean = false,
        autopilotActive: Boolean = false,
        captureStatusVisible: Boolean = false,
    ): TopCenterBannerKind? = when {
        hudAdjustActive -> TopCenterBannerKind.HUD_ADJUST
        diagnosticPickActive -> TopCenterBannerKind.DIAGNOSTIC_PICK
        mcpApprovalPending -> TopCenterBannerKind.MCP_APPROVAL
        lovenseConsentPending -> TopCenterBannerKind.LOVENSE_CONSENT
        renderFallbackVisible -> TopCenterBannerKind.RENDER_FALLBACK
        autopilotActive -> TopCenterBannerKind.AUTOPILOT
        captureStatusVisible -> TopCenterBannerKind.CAPTURE_STATUS
        else -> null
    }
}

/** Resolved bottom-corner alignments for the movement pad and Cam/Fly cluster. */
data class WorldHudBottomSlots(
    val movementPadAlignment: Alignment,
    val movementPadHorizontalAlignment: Alignment.Horizontal,
    val camFlyAlignment: Alignment,
    val camFlyHorizontalAlignment: Alignment.Horizontal,
    val autoHideWhenIdle: Boolean,
)

/** Pure slot coordinator for mirroring bottom thumb-zone controls across [ThumbstickPlacement] modes. */
object WorldHudSlotLayout {
    fun resolve(placement: ThumbstickPlacement): WorldHudBottomSlots = when (placement) {
        ThumbstickPlacement.LEFT -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomStart,
            movementPadHorizontalAlignment = Alignment.Start,
            camFlyAlignment = Alignment.BottomEnd,
            camFlyHorizontalAlignment = Alignment.End,
            autoHideWhenIdle = false,
        )
        ThumbstickPlacement.RIGHT -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomEnd,
            movementPadHorizontalAlignment = Alignment.End,
            camFlyAlignment = Alignment.BottomStart,
            camFlyHorizontalAlignment = Alignment.Start,
            autoHideWhenIdle = false,
        )
        ThumbstickPlacement.AUTO_HIDE -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomStart,
            movementPadHorizontalAlignment = Alignment.Start,
            camFlyAlignment = Alignment.BottomEnd,
            camFlyHorizontalAlignment = Alignment.End,
            autoHideWhenIdle = true,
        )
    }

    /**
     * Computes default mobile HUD chrome coverage ratio for a portrait phone viewport
     * (used by unit tests to verify the >= 85% unobstructed 3D viewport guardrail).
     */
    fun defaultChromeCoverageFraction(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        joystickDiameterDp: Float = if (viewportWidthDp < 600f) 112f else 136f,
    ): Float {
        if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 1f
        val viewportArea = viewportWidthDp * viewportHeightDp
        // Top-start 3 pills (Voice, Quick, Tools) + Top-end 48dp Zen button
        val topStartBarArea = 210f * 48f
        val topEndZenArea = 48f * 48f
        // Bottom-start circular joystick + 48dp style toggle
        val joystickRadius = joystickDiameterDp * 0.5f
        val joystickArea = (PI * joystickRadius * joystickRadius).toFloat()
        val styleToggleArea = 48f * 48f
        // Bottom-end compact Cam + Fly pills
        val camFlyArea = 132f * 48f
        // Bottom-center persistent chat bar
        val chatBarWidth = (viewportWidthDp - 16f).coerceAtLeast(0f).coerceAtMost(680f)
        val chatBarArea = chatBarWidth * 48f
        val totalChromeArea = topStartBarArea + topEndZenArea + joystickArea + styleToggleArea + camFlyArea + chatBarArea
        return (totalChromeArea / viewportArea).coerceIn(0f, 1f)
    }
}
