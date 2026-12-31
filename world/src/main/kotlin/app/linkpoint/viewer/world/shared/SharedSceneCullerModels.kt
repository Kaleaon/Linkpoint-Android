package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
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
 * Active directional sun shadow culling volume used during scene culling so off-screen walls,
 * roofs, foliage, and avatars inside the sun shadow caster bounds are retained for the sun
 * shadow depth pass even when outside the main camera frustum or HZB-occluded.
 */
data class SunShadowCullingVolume(
    val center: Vec3,
    val radiusMeters: Float,
    val tinyObjectRadiusMeters: Float = 0f,
    val tinyObjectMaxDistanceMeters: Float = Float.POSITIVE_INFINITY,
) {
    /** Allocation-free sphere intersection test against this sun shadow volume. */
    fun intersectsSphere(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        if (!radiusMeters.isFinite() || radiusMeters <= 0f) return false
        val reach = radiusMeters + radius.coerceAtLeast(0f)
        val dx = cx - center.x
        val dy = cy - center.y
        val dz = cz - center.z
        return dx * dx + dy * dy + dz * dz <= reach * reach
    }

    fun intersectsSphere(pos: Vec3, radius: Float): Boolean = intersectsSphere(pos.x, pos.y, pos.z, radius)

    /**
     * Returns `true` when a static (non-rigged, non-avatar) object with bounding [rawRadius] at
     * squared distance [distSqFromCamera] is too small and far to consume off-frustum sun shadow
     * caster budget.
     */
    fun isTinyObjectRejected(rawRadius: Float, distSqFromCamera: Float): Boolean {
        if (!tinyObjectRadiusMeters.isFinite() || tinyObjectRadiusMeters <= 0f) return false
        if (!rawRadius.isFinite() || rawRadius < 0f || rawRadius >= tinyObjectRadiusMeters) return false
        if (!tinyObjectMaxDistanceMeters.isFinite() || tinyObjectMaxDistanceMeters < 0f) return false
        val maxDistSq = tinyObjectMaxDistanceMeters * tinyObjectMaxDistanceMeters
        return distSqFromCamera.isFinite() && distSqFromCamera > maxDistSq
    }

    companion object {
        /**
         * Bounding-sphere expansion factor applied to the orthographic sun shadow half-extent so
         * the spherical octree query covers the full square orthographic shadow box corners plus
         * nearby off-axis occluders.
         */
        const val HALF_EXTENT_RADIUS_MULTIPLIER: Float = 1.5f

        fun fromHalfExtent(
            center: Vec3,
            halfExtentMeters: Float,
            drawDistanceMeters: Float,
            tinyObjectRadiusMeters: Float = 0f,
            tinyObjectMaxDistanceMeters: Float = Float.POSITIVE_INFINITY,
        ): SunShadowCullingVolume {
            val safeHalfExtent = if (halfExtentMeters.isFinite()) halfExtentMeters.coerceAtLeast(0f) else 0f
            val safeDraw = if (drawDistanceMeters.isFinite()) drawDistanceMeters.coerceAtLeast(1f) else 1f
            val radius = (safeHalfExtent * HALF_EXTENT_RADIUS_MULTIPLIER).coerceAtMost(safeDraw)
            return SunShadowCullingVolume(
                center = center,
                radiusMeters = radius,
                tinyObjectRadiusMeters = tinyObjectRadiusMeters,
                tinyObjectMaxDistanceMeters = tinyObjectMaxDistanceMeters,
            )
        }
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
    val mouselookSelfHidden: Boolean = false,
) {
    /** True when this candidate is visible in the main camera pass. */
    val isMainPass: Boolean
        get() = (visibilityMask and PASS_MAIN) != 0

    /** True when this candidate is tagged for any secondary reflection or local probe pass. */
    val hasReflectionPass: Boolean
        get() = (visibilityMask and PASS_SECONDARY_MASK) != 0

    /** True when this candidate is tagged for sun or projector shadow depth passes. */
    val hasShadowPass: Boolean
        get() = (visibilityMask and PASS_SHADOW_MASK) != 0

    /**
     * True when this candidate is retained exclusively for shadow depth passes (excluded from
     * the main color pass and all secondary reflection/probe passes).
     */
    val isShadowOnly: Boolean
        get() = !isMainPass && !reflectionOnly && !hasReflectionPass && hasShadowPass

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

        /** Off-frustum or HZB-occluded candidate retained for the spotlight projector shadow pass. */
        const val PASS_PROJECTOR_SHADOW: Int = 1 shl 5

        /** Bitmask of all off-frustum secondary reflection passes. */
        const val PASS_SECONDARY_MASK: Int = PASS_WATER_REFLECTION or PASS_LOCAL_PROBE or PASS_PLANAR_MIRROR

        /** Bitmask of all off-frustum or occluded shadow-only depth passes. */
        const val PASS_SHADOW_MASK: Int = PASS_SUN_SHADOW or PASS_PROJECTOR_SHADOW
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
