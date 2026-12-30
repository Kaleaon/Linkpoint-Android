package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ResolvedPlanarMirror
import kotlin.math.sqrt

/**
 * Reusable, allocation-free-per-query holder for active secondary render-pass visibility volumes
 * evaluated during a single frame's avatar pose and rigged skinning pass.
 *
 * Covers the five secondary passes that can reveal avatars and Animesh outside the main camera
 * frustum: directional sun shadows, spot projector shadows, planar mirrors, water planar
 * reflections, and local cubemap reflection probes.
 */
class SecondaryPassVisibilityVolumes {
    var projectorFrustums: List<FrustumCuller> = emptyList()
        private set

    var hasSunShadow: Boolean = false
        private set
    var sunShadowOriginX: Float = 0f
        private set
    var sunShadowOriginY: Float = 0f
        private set
    var sunShadowOriginZ: Float = 0f
        private set
    var sunShadowRangeMeters: Float = 0f
        private set

    var planarMirrorFrustum: FrustumCuller? = null

    var waterReflectionFrustum: FrustumCuller? = null

    var hasLocalProbe: Boolean = false
        private set
    var localProbeCenterX: Float = 0f
        private set
    var localProbeCenterY: Float = 0f
        private set
    var localProbeCenterZ: Float = 0f
        private set
    var localProbeCaptureRadiusMeters: Float = 0f
        private set

    /** True when at least one secondary render pass volume is active for the current frame. */
    val hasAnyActiveVolume: Boolean
        get() = hasSunShadow ||
            projectorFrustums.isNotEmpty() ||
            planarMirrorFrustum != null ||
            waterReflectionFrustum != null ||
            hasLocalProbe

    /** True when a planar mirror, water reflection, or local cubemap probe pass is active. */
    val hasAnyReflectionOrProbeVolume: Boolean
        get() = planarMirrorFrustum != null ||
            waterReflectionFrustum != null ||
            hasLocalProbe

    /** Reset all secondary pass volumes to inactive without allocating. */
    fun clear() {
        projectorFrustums = emptyList()
        hasSunShadow = false
        sunShadowOriginX = 0f
        sunShadowOriginY = 0f
        sunShadowOriginZ = 0f
        sunShadowRangeMeters = 0f
        planarMirrorFrustum = null
        waterReflectionFrustum = null
        hasLocalProbe = false
        localProbeCenterX = 0f
        localProbeCenterY = 0f
        localProbeCenterZ = 0f
        localProbeCaptureRadiusMeters = 0f
    }

    /** Set active projector shadow frustums for the current frame. */
    fun setProjectorFrustums(frustums: List<FrustumCuller>) {
        projectorFrustums = frustums
    }

    /** Set active directional sun shadow caster range centered at the camera origin. */
    fun setSunShadow(
        originX: Float,
        originY: Float,
        originZ: Float,
        rangeMeters: Float,
    ) {
        if (rangeMeters.isFinite() && rangeMeters > 0f) {
            hasSunShadow = true
            sunShadowOriginX = originX
            sunShadowOriginY = originY
            sunShadowOriginZ = originZ
            sunShadowRangeMeters = rangeMeters
        } else {
            hasSunShadow = false
            sunShadowRangeMeters = 0f
        }
    }

    /** Set active local reflection probe capture sphere. */
    fun setLocalProbe(
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        captureRadiusMeters: Float,
    ) {
        if (captureRadiusMeters.isFinite() && captureRadiusMeters > 0f) {
            hasLocalProbe = true
            localProbeCenterX = centerX
            localProbeCenterY = centerY
            localProbeCenterZ = centerZ
            localProbeCaptureRadiusMeters = captureRadiusMeters
        } else {
            hasLocalProbe = false
            localProbeCaptureRadiusMeters = 0f
        }
    }

    /**
     * Allocation-free sphere intersection test against all active secondary pass volumes.
     * Returns `true` if the bounding sphere `(cx, cy, cz, radius)` intersects any active
     * sun shadow range, projector frustum, planar mirror frustum, water reflection frustum,
     * or local reflection probe capture radius.
     */
    fun intersectsAny(cx: Float, cy: Float, cz: Float, radius: Float): Boolean {
        if (!hasAnyActiveVolume) return false
        val safeR = radius.coerceAtLeast(0f)

        if (hasSunShadow && sunShadowRangeMeters > 0f) {
            val dx = cx - sunShadowOriginX
            val dy = cy - sunShadowOriginY
            val dz = cz - sunShadowOriginZ
            val limit = sunShadowRangeMeters + safeR
            if (dx * dx + dy * dy + dz * dz <= limit * limit) return true
        }

        val projectors = projectorFrustums
        for (i in projectors.indices) {
            if (projectors[i].intersectsSphere(cx, cy, cz, safeR)) return true
        }

        val mirror = planarMirrorFrustum
        if (mirror != null && mirror.intersectsSphere(cx, cy, cz, safeR)) return true

        val water = waterReflectionFrustum
        if (water != null && water.intersectsSphere(cx, cy, cz, safeR)) return true

        if (hasLocalProbe && localProbeCaptureRadiusMeters > 0f) {
            val dx = cx - localProbeCenterX
            val dy = cy - localProbeCenterY
            val dz = cz - localProbeCenterZ
            val limit = localProbeCaptureRadiusMeters + safeR
            if (dx * dx + dy * dy + dz * dz <= limit * limit) return true
        }

        return false
    }

    companion object {
        /** Minimum local reflection probe capture radius (meters) for off-screen avatar animation. */
        const val MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS: Float = 16f

        /**
         * Build the mirrored camera [FrustumCuller] for an active planar mirror prim, matching
         * `PlanarMirrorPass` reflection geometry.
         */
        fun buildPlanarMirrorFrustum(
            cameraPose: CameraPose,
            mirror: ResolvedPlanarMirror,
            cullFovDegrees: Float,
            aspect: Float,
            cameraNear: Float,
            far: Float,
        ): FrustumCuller {
            val reflectedPose = PlanarMirrorMath.reflectCameraPose(
                cameraPose = cameraPose,
                planePoint = mirror.planePoint,
                planeNormal = mirror.planeNormal,
            )
            return FrustumCuller.fromCamera(
                pose = reflectedPose.copy(fovYDegrees = cullFovDegrees),
                aspect = aspect,
                near = maxOf(mirror.clipDistance, cameraNear),
                far = far,
            )
        }

        /**
         * Build the mirrored camera [FrustumCuller] for active planar water reflections using
         * [FrustumCuller.fromMirroredCamera].
         */
        fun buildWaterReflectionFrustum(
            cameraPose: CameraPose,
            waterHeight: Float,
            cullFovDegrees: Float,
            aspect: Float,
            cameraNear: Float,
            far: Float,
        ): FrustumCuller = FrustumCuller.fromMirroredCamera(
            pose = cameraPose.copy(fovYDegrees = cullFovDegrees),
            waterHeight = waterHeight,
            aspect = aspect,
            near = cameraNear,
            far = far,
        )

        /**
         * Resolve the effective spherical capture radius (meters) around an active local
         * reflection probe from its world-space scale extents and current draw distance.
         */
        fun resolveLocalProbeCaptureRadius(
            scaleX: Float,
            scaleY: Float,
            scaleZ: Float,
            drawDistanceMeters: Float,
        ): Float {
            val sx = if (scaleX.isFinite()) kotlin.math.abs(scaleX) else 0f
            val sy = if (scaleY.isFinite()) kotlin.math.abs(scaleY) else 0f
            val sz = if (scaleZ.isFinite()) kotlin.math.abs(scaleZ) else 0f
            val halfDiag = 0.5f * sqrt(sx * sx + sy * sy + sz * sz)
            val safeDraw = if (drawDistanceMeters.isFinite()) {
                drawDistanceMeters.coerceAtLeast(MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS)
            } else {
                MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS
            }
            return halfDiag.coerceIn(MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS, safeDraw)
        }
    }
}
