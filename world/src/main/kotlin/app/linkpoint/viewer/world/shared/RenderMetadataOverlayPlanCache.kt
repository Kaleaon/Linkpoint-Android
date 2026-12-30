package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.Vec3

/**
 * Backend-agnostic throttle and cache for [RenderMetadataOverlayFramePlan] shared by both
 * Filament and OpenGL ES 3D render metadata overlay renderers.
 *
 * - Skips re-collection on stationary frames when only static overlays are active and
 *   `sceneVersion`, camera position (within [cameraMoveEpsilonMeters]), mask, range, and active
 *   [RenderMetadataOverlayBudget] remain unchanged.
 * - Immediately invalidates when mask, range, or budget changes.
 * - Throttles animated avatar-rig overlays (`AVATAR_JOINTS` / `COLLISION_SKELETON`) at the active
 *   budget's `animatedRefreshIntervalNanos`.
 */
internal class RenderMetadataOverlayPlanCache(
    private val staticRefreshIntervalOverrideNanos: Long? = null,
    private val animatedRefreshIntervalOverrideNanos: Long? = null,
    private val cameraMoveEpsilonMeters: Float = DEFAULT_CAMERA_MOVE_EPSILON_METERS,
) {
    private val cameraMoveEpsilonSq: Float = cameraMoveEpsilonMeters * cameraMoveEpsilonMeters

    var cachedPlan: RenderMetadataOverlayFramePlan? = null
        private set
    private var lastSyncNanos: Long = Long.MIN_VALUE
    private var lastMask: Int = 0
    private var lastRangeMeters: Float = Float.NaN
    private var lastSceneVersion: Long = Long.MIN_VALUE
    private var lastCameraPos: Vec3? = null
    private var lastBudget: RenderMetadataOverlayBudget? = null

    fun resolve(
        nowNanos: Long,
        sceneVersion: Long,
        effectiveMask: Int,
        cameraPos: Vec3,
        effectiveRangeMeters: Float,
        budget: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget.STANDARD,
        collect: () -> RenderMetadataOverlayFramePlan,
    ): RenderMetadataOverlayFramePlan {
        val current = cachedPlan
        if (current != null && !shouldRefresh(nowNanos, sceneVersion, effectiveMask, cameraPos, effectiveRangeMeters, budget)) {
            return current
        }
        val fresh = collect()
        cachedPlan = fresh
        lastSyncNanos = nowNanos
        lastMask = effectiveMask
        lastRangeMeters = effectiveRangeMeters
        lastSceneVersion = sceneVersion
        lastCameraPos = cameraPos
        lastBudget = budget
        return fresh
    }

    fun reset() {
        cachedPlan = null
        lastSyncNanos = Long.MIN_VALUE
        lastMask = 0
        lastRangeMeters = Float.NaN
        lastSceneVersion = Long.MIN_VALUE
        lastCameraPos = null
        lastBudget = null
    }

    private fun shouldRefresh(
        nowNanos: Long,
        sceneVersion: Long,
        effectiveMask: Int,
        cameraPos: Vec3,
        effectiveRangeMeters: Float,
        budget: RenderMetadataOverlayBudget,
    ): Boolean {
        if (cachedPlan == null) return true
        if (effectiveMask != lastMask || effectiveRangeMeters != lastRangeMeters || budget != lastBudget) return true
        val hasAnimatedRig = (effectiveMask and ANIMATED_RIG_MASK) != 0
        val interval = if (hasAnimatedRig) {
            animatedRefreshIntervalOverrideNanos ?: budget.animatedRefreshIntervalNanos
        } else {
            staticRefreshIntervalOverrideNanos ?: budget.staticRefreshIntervalNanos
        }
        if (lastSyncNanos == Long.MIN_VALUE) return true
        if (nowNanos < lastSyncNanos) return true
        if (hasAnimatedRig) return (nowNanos - lastSyncNanos) >= interval
        val inputsChanged = sceneVersion != lastSceneVersion || cameraMovedBeyondEpsilon(cameraPos)
        if (!inputsChanged) return false
        return (nowNanos - lastSyncNanos) >= interval
    }

    private fun cameraMovedBeyondEpsilon(cameraPos: Vec3): Boolean {
        val prev = lastCameraPos ?: return true
        val dx = cameraPos.x - prev.x
        val dy = cameraPos.y - prev.y
        val dz = cameraPos.z - prev.z
        val distSq = dx * dx + dy * dy + dz * dz
        return !distSq.isFinite() || distSq > cameraMoveEpsilonSq
    }

    companion object {
        const val DEFAULT_CAMERA_MOVE_EPSILON_METERS: Float = 0.05f
        val ANIMATED_RIG_MASK: Int =
            RenderMetadataOverlay.AVATAR_JOINTS.bit or RenderMetadataOverlay.COLLISION_SKELETON.bit
    }
}
