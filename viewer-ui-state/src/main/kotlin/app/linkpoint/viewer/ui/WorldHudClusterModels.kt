package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import app.linkpoint.viewer.data.OneHandedHudMode

/** Axis-aligned bounding box in dp coordinates used by the pure JVM HUD geometry solver. */
data class HudRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun overlaps(other: HudRect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

/** Resolved one-handed thumb-arc HUD geometry for JVM collision and reachability verification. */
data class WorldHudOneHandedLayoutGeometry(
    val effectiveMode: OneHandedHudMode,
    val movementPadBounds: HudRect,
    val actionClusterBounds: HudRect,
    val utilityRailBounds: HudRect,
    val bannerBounds: HudRect?,
    val chatBarBounds: HudRect?,
    val outerStackWidthDp: Float,
    val thumbDockTopY: Float,
    val maxUtilityRailHeightDp: Float = utilityRailBounds.height,
)

/** Resolved bottom-corner alignments for the movement pad and Cam/Fly cluster. */
data class WorldHudBottomSlots(
    val movementPadAlignment: Alignment,
    val movementPadHorizontalAlignment: Alignment.Horizontal,
    val camFlyAlignment: Alignment,
    val camFlyHorizontalAlignment: Alignment.Horizontal,
    val autoHideWhenIdle: Boolean,
    val oneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    val physicalMovementPadAlignment: Alignment = movementPadAlignment,
    val physicalMovementPadHorizontalAlignment: Alignment.Horizontal = movementPadHorizontalAlignment,
    val physicalCamFlyAlignment: Alignment = camFlyAlignment,
    val physicalCamFlyHorizontalAlignment: Alignment.Horizontal = camFlyHorizontalAlignment,
) {
    val isOneHandedActive: Boolean
        get() = oneHandedMode.isActive
}
