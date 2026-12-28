package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3

/**
 * Active local reflection probe capture volume used during scene culling so off-screen walls,
 * furniture, and avatars surrounding the probe center are retained for cubemap capture even when
 * outside the main camera frustum.
 */
data class LocalProbeCullingVolume(
    val probeLocalId: Long,
    val center: Vec3,
    val radiusMeters: Float,
) {
    /** Allocation-free sphere intersection test against this probe's capture volume. */
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        val reach = radiusMeters + radius.coerceAtLeast(0f)
        val dx = cx - center.x
        val dy = cy - center.y
        val dz = cz - center.z
        return dx * dx + dy * dy + dz * dz <= reach * reach
    }

    fun intersectsSphere(pos: Vec3, radius: Float): Boolean = intersectsSphere(pos.x, pos.y, pos.z, radius)

    companion object {
        /** Minimum capture retention radius (meters) around a local probe center. */
        const val MIN_CAPTURE_RADIUS_METERS: Float = 32f

        /** Extra margin (meters) beyond the probe box half-diagonal so enclosing walls stay retained. */
        const val ENCLOSURE_MARGIN_METERS: Float = 8f

        fun fromProbe(
            probeLocalId: Long,
            center: Vec3,
            scale: Vec3,
            drawDistanceMeters: Float,
        ): LocalProbeCullingVolume {
            val probeHalfDiag = 0.5f * scale.length()
            val desired = maxOf(probeHalfDiag + ENCLOSURE_MARGIN_METERS, MIN_CAPTURE_RADIUS_METERS)
            val clamped = desired.coerceAtMost(drawDistanceMeters.coerceAtLeast(1f))
            return LocalProbeCullingVolume(
                probeLocalId = probeLocalId,
                center = center,
                radiusMeters = clamped,
            )
        }
    }
}

/**
 * Active directional sun shadow culling volume used during scene culling so off-frustum and
 * HZB-occluded walls, ceilings, trees, and avatars inside the active sun shadow map keep casting
 * shadows without entering main color or reflection passes.
 */
class SunShadowCullingVolume(
    val center: Vec3,
    val halfExtentMeters: Float,
    val lightView: FloatArray? = null,
    val lightDir: Vec3? = null,
    val nearMeters: Float = 2f,
    val farMeters: Float = 240f,
    val queryRadiusMeters: Float = if (lightView != null) maxOf(halfExtentMeters * 1.5f, 96f) else halfExtentMeters,
    val tinyObjectRadiusMeters: Float = 0f,
    val tinyObjectMaxDistanceMeters: Float = Float.POSITIVE_INFINITY,
) {
    /**
     * Allocation-free sphere intersection test against the snapped orthographic light-view box
     * (when [lightView] is provided) or a conservative world-space sphere around [center].
     */
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        val effectiveRadius = radius.coerceAtLeast(0f)
        val lv = lightView
        if (lv != null && lv.size >= 16) {
            val limitXY = halfExtentMeters + effectiveRadius
            val vx = lv[0] * cx + lv[4] * cy + lv[8] * cz + lv[12]
            if (vx < -limitXY || vx > limitXY) return false
            val vy = lv[1] * cx + lv[5] * cy + lv[9] * cz + lv[13]
            if (vy < -limitXY || vy > limitXY) return false
            val vz = lv[2] * cx + lv[6] * cy + lv[10] * cz + lv[14]
            return vz >= -farMeters - effectiveRadius && vz <= -nearMeters + effectiveRadius
        }
        val reach = halfExtentMeters + effectiveRadius
        val dx = cx - center.x
        val dy = cy - center.y
        val dz = cz - center.z
        return dx * dx + dy * dy + dz * dz <= reach * reach
    }

    fun intersectsSphere(pos: Vec3, radius: Float): Boolean = intersectsSphere(pos.x, pos.y, pos.z, radius)

    /** Returns true when a static world prop is smaller than the tier tiny-prop cutoff beyond max distance. */
    fun isTinyStaticProp(rawRadiusMeters: Float, distSqFromCamera: Float): Boolean {
        if (tinyObjectRadiusMeters <= 0f) return false
        if (!rawRadiusMeters.isFinite() || rawRadiusMeters < 0f || rawRadiusMeters >= tinyObjectRadiusMeters) return false
        if (!tinyObjectMaxDistanceMeters.isFinite()) return false
        val maxDistSq = tinyObjectMaxDistanceMeters * tinyObjectMaxDistanceMeters
        return distSqFromCamera > maxDistSq
    }

    fun copyForAsync(): SunShadowCullingVolume = SunShadowCullingVolume(
        center = center,
        halfExtentMeters = halfExtentMeters,
        lightView = lightView?.copyOf(),
        lightDir = lightDir,
        nearMeters = nearMeters,
        farMeters = farMeters,
        queryRadiusMeters = queryRadiusMeters,
        tinyObjectRadiusMeters = tinyObjectRadiusMeters,
        tinyObjectMaxDistanceMeters = tinyObjectMaxDistanceMeters,
    )
}

/**
 * Active spotlight projector shadow culling volume used during scene culling so off-frustum and
 * HZB-occluded occluders inside a spotlight frustum continue casting shadows.
 */
data class ProjectorShadowCullingVolume(
    val projectorLocalId: Long,
    val origin: Vec3,
    val axis: Vec3,
    val rangeMeters: Float,
    val tanHalfFov: Float,
    val frustumCuller: FrustumCuller,
) {
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        val reach = rangeMeters + radius.coerceAtLeast(0f)
        val dx = cx - origin.x
        val dy = cy - origin.y
        val dz = cz - origin.z
        if (dx * dx + dy * dy + dz * dz > reach * reach) return false
        return frustumCuller.intersectsSphere(cx, cy, cz, radius)
    }

    fun intersectsSphere(pos: Vec3, radius: Float): Boolean = intersectsSphere(pos.x, pos.y, pos.z, radius)

    companion object {
        fun fromSpotProjector(projector: SpotProjector): ProjectorShadowCullingVolume = ProjectorShadowCullingVolume(
            projectorLocalId = projector.localId,
            origin = projector.origin,
            axis = projector.axis,
            rangeMeters = projector.far.coerceAtLeast(1f),
            tanHalfFov = projector.tanHalfFov,
            frustumCuller = FrustumCuller.fromSpotProjector(projector),
        )
    }
}

/**
 * Prioritized visible draw candidate produced by [SharedSceneCuller] for both Filament and
 * OpenGL ES backends.
 */
data class SceneDrawCandidate(
    val obj: SimObject,
    val pos: Vec3,
    val rot: Quat,
    val distSq: Float,
    val priorityTier: Int,
    val ownerAvatar: SimObject? = null,
    val attachRoot: SimObject? = null,
    val reflectionOnly: Boolean = false,
    val visibilityMask: Int = if (reflectionOnly) PASS_WATER_REFLECTION else PASS_MAIN,
) {
    companion object {
        /** Visible in the main camera frustum (eligible for main, shadow, and reflection passes). */
        const val PASS_MAIN: Int = 1 shl 0

        /** Off-frustum candidate retained for the horizontal water planar reflection pass. */
        const val PASS_WATER_REFLECTION: Int = 1 shl 1

        /** Off-frustum candidate retained for the local reflection probe cubemap capture pass. */
        const val PASS_LOCAL_PROBE: Int = 1 shl 2

        /** Off-frustum candidate retained for the oblique planar mirror reflection pass. */
        const val PASS_PLANAR_MIRROR: Int = 1 shl 3

        /** Off-frustum or HZB-occluded candidate retained for the directional sun shadow pass. */
        const val PASS_SUN_SHADOW: Int = 1 shl 4

        /** Off-frustum or HZB-occluded candidate retained for a spotlight projector shadow pass. */
        const val PASS_PROJECTOR_SHADOW: Int = 1 shl 5

        /** Bitmask of all off-frustum secondary reflection passes. */
        const val PASS_SECONDARY_MASK: Int = PASS_WATER_REFLECTION or PASS_LOCAL_PROBE or PASS_PLANAR_MIRROR

        /** Bitmask of all off-frustum or HZB-occluded light-volume shadow passes. */
        const val PASS_SHADOW_MASK: Int = PASS_SUN_SHADOW or PASS_PROJECTOR_SHADOW

        /** Bitmask of all non-main-camera passes (reflection + shadow). */
        const val PASS_NON_MAIN_MASK: Int = PASS_SECONDARY_MASK or PASS_SHADOW_MASK
    }
}

/**
 * Output of a single backend-agnostic visibility, frustum-culling, and streaming-priority pass.
 */
data class SceneCullingResult(
    val candidates: List<SceneDrawCandidate>,
    val avatarsCount: Int,
    val attachmentsCount: Int,
    val culledCount: Int,
    val culledAvatarIds: Set<Long>,
    val occludedCount: Int = 0,
    val occludedLocalIds: Set<Long> = emptySet(),
    val pendingOcclusionCount: Int = 0,
)
