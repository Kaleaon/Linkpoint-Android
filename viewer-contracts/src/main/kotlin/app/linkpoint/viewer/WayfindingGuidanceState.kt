package app.linkpoint.viewer

import app.linkpoint.core.scene.Vec3

/** Origin of the currently guided spatial wayfinding target. */
enum class SpatialTargetSource {
    BEACON,
    TRACKED_FRIEND,
    TOUR_STOP,
}

/** Resolved spatial target currently tracked by the haptic spatial compass. */
data class SpatialWayfindingTarget(
    val id: String,
    val label: String,
    val position: Vec3,
    val source: SpatialTargetSource,
)

/** Live spatial wayfinding guidance state surfaced to the HUD and Settings UI. */
data class WayfindingGuidanceState(
    val activeTarget: SpatialWayfindingTarget? = null,
    val distanceMeters: Float? = null,
    val bearingErrorDegrees: Float? = null,
    val isBearingLocked: Boolean = false,
    val isArrived: Boolean = false,
)
