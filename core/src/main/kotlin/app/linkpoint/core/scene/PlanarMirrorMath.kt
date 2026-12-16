package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Resolved world-space geometry and parameters of a visible Second Life planar mirror prim
 * (`PARAMS_REFLECTION_PROBE` with `isMirror == true`).
 */
data class ResolvedPlanarMirror(
    val localId: Long,
    /** World-space center point lying on the mirror plane. */
    val planePoint: Vec3,
    /** Unit world-space normal of the mirror plane oriented toward the viewer camera. */
    val planeNormal: Vec3,
    /** World-space prim extents `(sx, sy, sz)`. */
    val scale: Vec3,
    /** Probe near-clip distance in metres (`probe.clipDistance`). */
    val clipDistance: Float,
    /** Probe ambiance multiplier (`probe.ambiance`). */
    val ambiance: Float,
    /** Whether the mirror probe is flagged dynamic (`probe.isDynamic`). */
    val isDynamic: Boolean,
    /** Squared distance from the camera eye to [planePoint]. */
    val distSq: Float,
)

/**
 * Pure-Kotlin planar mirror reflection math, frustum-visible mirror selection, and amortized
 * local reflection probe cubemap capture scheduling.
 *
 * Kept free of Android/Filament JNI imports so all math, LRU cache eviction, and cadence rules
 * run in fast `:core` JVM unit tests.
 */
object PlanarMirrorMath {
    /** Maximum offscreen planar mirror render target dimension in pixels. */
    const val MAX_MIRROR_TARGET_SIZE: Int = 512

    /** Minimum signed distance (metres) from reflected eye to mirror plane before falling back to symmetric projection. */
    const val MIN_OBLIQUE_PLANE_DISTANCE: Double = 1e-3

    /**
     * Minimum cosine (`-n_view.z`) between reflected camera forward vector and mirror plane normal
     * (~2.9 degrees from coplanar) before falling back to symmetric projection to avoid grazing-angle
     * depth collapse.
     */
    const val MIN_OBLIQUE_NORMAL_Z: Double = 0.05

    /** Minimum `C · q` denominator in Lengyel's oblique near-plane projection before falling back. */
    const val MIN_OBLIQUE_C_DOT_Q: Double = 1e-4

    /**
     * Compute the half-resolution offscreen planar mirror target dimensions, capped at
     * [MAX_MIRROR_TARGET_SIZE] while preserving the viewport aspect ratio.
     * Returns `(0, 0)` when either viewport dimension is non-positive.
     */
    fun resolveMirrorTargetSize(
        viewportWidth: Int,
        viewportHeight: Int,
        maxDimension: Int = MAX_MIRROR_TARGET_SIZE,
    ): Pair<Int, Int> {
        if (viewportWidth <= 0 || viewportHeight <= 0 || maxDimension <= 0) return 0 to 0
        var w = (viewportWidth / 2).coerceAtLeast(1)
        var h = (viewportHeight / 2).coerceAtLeast(1)
        val longest = maxOf(w, h)
        if (longest > maxDimension) {
            val scale = maxDimension.toFloat() / longest.toFloat()
            w = (w * scale).toInt().coerceAtLeast(1)
            h = (h * scale).toInt().coerceAtLeast(1)
        }
        return w to h
    }

    /**
     * Reflect world-space [point] across the plane defined by [planePoint] and unit [planeNormal]:
     * `P' = P - 2 * dot(P - planePoint, planeNormal) * planeNormal`.
     */
    fun reflectPoint(point: Vec3, planePoint: Vec3, planeNormal: Vec3): Vec3 {
        val n = planeNormal.normalized()
        val dist = (point - planePoint).dot(n)
        return Vec3(
            point.x - 2f * dist * n.x,
            point.y - 2f * dist * n.y,
            point.z - 2f * dist * n.z,
        )
    }

    /**
     * Reflect direction vector [dir] across the plane with unit [planeNormal]:
     * `D' = D - 2 * dot(D, planeNormal) * planeNormal`.
     */
    fun reflectDirection(dir: Vec3, planeNormal: Vec3): Vec3 {
        val n = planeNormal.normalized()
        val d = dir.dot(n)
        return Vec3(
            dir.x - 2f * d * n.x,
            dir.y - 2f * d * n.y,
            dir.z - 2f * d * n.z,
        )
    }

    /**
     * Compute the reflected camera pose across the mirror plane `([planePoint], [planeNormal])`.
     *
     * Reflecting `eye`, `center`, and `up` yields a standard right-handed `lookAt` camera whose
     * clip-space projection maps every world point `Q` on the mirror plane to the exact same NDC
     * coordinates as the reflected scene point seen through `Q`.
     */
    fun reflectCameraPose(
        cameraPose: CameraPose,
        planePoint: Vec3,
        planeNormal: Vec3,
    ): CameraPose {
        val n = planeNormal.normalized()
        val reflectedEye = reflectPoint(cameraPose.eye, planePoint, n)
        val reflectedCenter = reflectPoint(cameraPose.center, planePoint, n)
        val rawUp = reflectDirection(cameraPose.up, n)
        val reflectedUp = if (rawUp.length() > 1e-5f) rawUp.normalized() else Vec3(0f, 0f, 1f)
        return cameraPose.copy(
            eye = reflectedEye,
            center = reflectedCenter,
            up = reflectedUp,
        )
    }

    /**
     * Build a column-major OpenGL right-handed symmetric perspective projection matrix (`z_ndc` in
     * `[-1, 1]`, near mapped to `-1`, far mapped to `+1`) matching Filament's `Camera.setCustomProjection`
     * input convention.
     */
    fun buildPerspectiveProjection(
        fovYDegrees: Double,
        aspect: Double,
        near: Double,
        far: Double,
        out: DoubleArray = DoubleArray(16),
    ): DoubleArray {
        require(out.size >= 16) { "out must have at least 16 elements" }
        val safeFov = fovYDegrees.coerceIn(1.0, 179.0)
        val safeAspect = if (aspect.isFinite() && aspect > 1e-4) aspect else 1.0
        val safeNear = if (near.isFinite() && near > 1e-5) near else 0.05
        val safeFar = if (far.isFinite() && far > safeNear + 1e-3) far else safeNear + 1.0

        val f = 1.0 / tan(safeFov * (PI / 360.0))
        val invDepth = 1.0 / (safeFar - safeNear)
        out.fill(0.0, 0, 16)
        out[0] = f / safeAspect
        out[5] = f
        out[10] = -(safeFar + safeNear) * invDepth
        out[11] = -1.0
        out[14] = -(2.0 * safeFar * safeNear) * invDepth
        return out
    }

    /**
     * Build a column-major OpenGL right-handed `lookAt` view matrix from [pose] (camera looking
     * down `-Z` in view space).
     */
    fun buildLookAtViewMatrix(
        pose: CameraPose,
        out: DoubleArray = DoubleArray(16),
    ): DoubleArray {
        require(out.size >= 16) { "out must have at least 16 elements" }
        var fx = (pose.center.x - pose.eye.x).toDouble()
        var fy = (pose.center.y - pose.eye.y).toDouble()
        var fz = (pose.center.z - pose.eye.z).toDouble()
        val fLen = sqrt(fx * fx + fy * fy + fz * fz)
        if (!fLen.isFinite() || fLen < 1e-6) {
            fx = 0.0
            fy = 0.0
            fz = -1.0
        } else {
            fx /= fLen
            fy /= fLen
            fz /= fLen
        }

        val upX = pose.up.x.toDouble()
        val upY = pose.up.y.toDouble()
        val upZ = pose.up.z.toDouble()
        var rx = fy * upZ - fz * upY
        var ry = fz * upX - fx * upZ
        var rz = fx * upY - fy * upX
        var rLen = sqrt(rx * rx + ry * ry + rz * rz)
        if (!rLen.isFinite() || rLen < 1e-6) {
            // Forward is parallel to up; pick an orthogonal fallback axis.
            val altX = if (abs(fx) < 0.9) 1.0 else 0.0
            val altY = if (abs(fx) < 0.9) 0.0 else 1.0
            rx = fy * 0.0 - fz * altY
            ry = fz * altX - fx * 0.0
            rz = fx * altY - fy * altX
            rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6)
        }
        rx /= rLen
        ry /= rLen
        rz /= rLen

        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx

        val ex = pose.eye.x.toDouble()
        val ey = pose.eye.y.toDouble()
        val ez = pose.eye.z.toDouble()

        // Column 0 (right)
        out[0] = rx
        out[1] = ux
        out[2] = -fx
        out[3] = 0.0
        // Column 1 (up)
        out[4] = ry
        out[5] = uy
        out[6] = -fy
        out[7] = 0.0
        // Column 2 (back = -forward)
        out[8] = rz
        out[9] = uz
        out[10] = -fz
        out[11] = 0.0
        // Column 3 (translation)
        out[12] = -(rx * ex + ry * ey + rz * ez)
        out[13] = -(ux * ex + uy * ey + uz * ez)
        out[14] = fx * ex + fy * ey + fz * ez
        out[15] = 1.0
        return out
    }

    /**
     * Compute a column-major oblique near-plane projection matrix (Lengyel 2005) from
     * [symmetricProjection] so that the near clip plane (`z_ndc = -1`) aligns with the world-space
     * mirror plane `([planePoint], [planeNormal])` in the reflected camera's [viewMatrix] space.
     *
     * Only row 2 (`out[2]`, `out[6]`, `out[10]`, `out[14]`) is modified, preserving projected
     * `xy / w` coordinates so `prim_mirror.mat` samples the reflected render target without shader
     * changes. Falls back cleanly to a copy of [symmetricProjection] when the camera is coplanar
     * with the mirror, at an extreme grazing angle, behind the plane, or when inputs are
     * degenerate/non-finite.
     */
    fun buildObliqueNearPlaneProjection(
        symmetricProjection: DoubleArray,
        viewMatrix: DoubleArray,
        planePoint: Vec3,
        planeNormal: Vec3,
        clipPlaneOffset: Double = 0.0,
        out: DoubleArray = DoubleArray(16),
    ): DoubleArray {
        require(symmetricProjection.size >= 16) { "symmetricProjection must have at least 16 elements" }
        require(viewMatrix.size >= 16) { "viewMatrix must have at least 16 elements" }
        require(out.size >= 16) { "out must have at least 16 elements" }

        fun copyFallback(): DoubleArray {
            if (out !== symmetricProjection) {
                symmetricProjection.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = 16)
            }
            return out
        }

        // Guard projection & plane inputs against NaN / Infinity or degenerate axes.
        val m00 = symmetricProjection[0]
        val m11 = symmetricProjection[5]
        val m20 = symmetricProjection[8]
        val m21 = symmetricProjection[9]
        val m22 = symmetricProjection[10]
        val m23 = symmetricProjection[14]
        if (!m00.isFinite() || abs(m00) < 1e-9 ||
            !m11.isFinite() || abs(m11) < 1e-9 ||
            !m20.isFinite() || !m21.isFinite() || !m22.isFinite() ||
            !m23.isFinite() || abs(m23) < 1e-9
        ) {
            return copyFallback()
        }
        val nWorldLen = sqrt(
            planeNormal.x.toDouble() * planeNormal.x +
                planeNormal.y.toDouble() * planeNormal.y +
                planeNormal.z.toDouble() * planeNormal.z,
        )
        if (!nWorldLen.isFinite() || nWorldLen < 1e-6) return copyFallback()
        val wnX = planeNormal.x.toDouble() / nWorldLen
        val wnY = planeNormal.y.toDouble() / nWorldLen
        val wnZ = planeNormal.z.toDouble() / nWorldLen

        val offset = if (clipPlaneOffset.isFinite() && clipPlaneOffset > 0.0) clipPlaneOffset else 0.0
        val wpX = planePoint.x.toDouble() + wnX * offset
        val wpY = planePoint.y.toDouble() + wnY * offset
        val wpZ = planePoint.z.toDouble() + wnZ * offset
        if (!wpX.isFinite() || !wpY.isFinite() || !wpZ.isFinite()) return copyFallback()

        // Transform plane point and unit normal into reflected camera view space.
        val pvX = viewMatrix[0] * wpX + viewMatrix[4] * wpY + viewMatrix[8] * wpZ + viewMatrix[12]
        val pvY = viewMatrix[1] * wpX + viewMatrix[5] * wpY + viewMatrix[9] * wpZ + viewMatrix[13]
        val pvZ = viewMatrix[2] * wpX + viewMatrix[6] * wpY + viewMatrix[10] * wpZ + viewMatrix[14]

        val nvXRaw = viewMatrix[0] * wnX + viewMatrix[4] * wnY + viewMatrix[8] * wnZ
        val nvYRaw = viewMatrix[1] * wnX + viewMatrix[5] * wnY + viewMatrix[9] * wnZ
        val nvZRaw = viewMatrix[2] * wnX + viewMatrix[6] * wnY + viewMatrix[10] * wnZ
        val nvLen = sqrt(nvXRaw * nvXRaw + nvYRaw * nvYRaw + nvZRaw * nvZRaw)
        if (!nvLen.isFinite() || nvLen < 1e-6) return copyFallback()

        val cx = nvXRaw / nvLen
        val cy = nvYRaw / nvLen
        val cz = nvZRaw / nvLen

        // In reflected camera view space, the camera looks down -Z toward the mirror plane, so
        // cz = dot(planeNormal, -forward) < 0. Guard grazing angles and backward-facing planes.
        if (!cz.isFinite() || -cz < MIN_OBLIQUE_NORMAL_Z) return copyFallback()

        // Signed distance from reflected eye (origin in view space) to the mirror plane along n_v.
        // Reflected eye is behind the mirror plane, so d = dot(n_v, p_v) > 0 and C = (cx, cy, cz, -d)
        // satisfies C · (v, 1) > 0 in front of the mirror and C · (v, 1) < 0 behind it.
        val d = cx * pvX + cy * pvY + cz * pvZ
        if (!d.isFinite() || d < MIN_OBLIQUE_PLANE_DISTANCE) return copyFallback()
        val cw = -d

        // Opposite clip-space corner q' = (sgn(cx), sgn(cy), 1, 1) transformed back into view space.
        val qx = (sign(cx) + m20) / m00
        val qy = (sign(cy) + m21) / m11
        val qz = -1.0
        val qw = (1.0 + m22) / m23

        val cDotQ = cx * qx + cy * qy + cz * qz + cw * qw
        if (!cDotQ.isFinite() || cDotQ <= MIN_OBLIQUE_C_DOT_Q) return copyFallback()

        val scale = 2.0 / cDotQ
        val r20 = cx * scale
        val r21 = cy * scale
        val r22 = cz * scale + 1.0
        val r23 = cw * scale
        if (!r20.isFinite() || !r21.isFinite() || !r22.isFinite() || !r23.isFinite()) {
            return copyFallback()
        }

        if (out !== symmetricProjection) {
            symmetricProjection.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = 16)
        }
        out[2] = r20
        out[6] = r21
        out[10] = r22
        out[14] = r23
        return out
    }

    /**
     * Convenience overload of [buildObliqueNearPlaneProjection] that derives the reflected view
     * matrix directly from [reflectedPose].
     */
    fun buildObliqueNearPlaneProjection(
        symmetricProjection: DoubleArray,
        reflectedPose: CameraPose,
        planePoint: Vec3,
        planeNormal: Vec3,
        clipPlaneOffset: Double = 0.0,
        out: DoubleArray = DoubleArray(16),
    ): DoubleArray {
        val viewMatrix = buildLookAtViewMatrix(reflectedPose)
        return buildObliqueNearPlaneProjection(
            symmetricProjection = symmetricProjection,
            viewMatrix = viewMatrix,
            planePoint = planePoint,
            planeNormal = planeNormal,
            clipPlaneOffset = clipPlaneOffset,
            out = out,
        )
    }

    /**
     * Derive the unit world-space mirror plane normal from the prim's [scale] and [worldRotation],
     * choosing the prim's thinnest local axis (defaulting to local +Z on ties) and orienting it
     * toward [cameraEye] so both sides of a mirror prim reflect cleanly.
     */
    fun resolveMirrorPlaneNormal(
        planePoint: Vec3,
        worldRotation: Quat,
        scale: Vec3,
        cameraEye: Vec3,
    ): Vec3 {
        val sx = abs(scale.x)
        val sy = abs(scale.y)
        val sz = abs(scale.z)
        val localNormal = when {
            sx < sy && sx < sz -> Vec3(1f, 0f, 0f)
            sy < sx && sy < sz -> Vec3(0f, 1f, 0f)
            else -> Vec3(0f, 0f, 1f)
        }
        var worldNormal = worldRotation.rotate(localNormal).normalized()
        val toCamera = cameraEye - planePoint
        if (worldNormal.dot(toCamera) < 0f) {
            worldNormal = Vec3(-worldNormal.x, -worldNormal.y, -worldNormal.z)
        }
        return worldNormal
    }

    /**
     * Select the nearest frustum-visible planar mirror probe (`probe.isMirror == true`) within
     * [drawDistanceMeters] of [cameraEye], tie-broken by ascending `localId`.
     */
    fun findNearestVisibleMirror(
        scene: SceneStore,
        cameraEye: Vec3,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
    ): ResolvedPlanarMirror? {
        if (!scene.hasReflectionProbes) return null
        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        var best: ResolvedPlanarMirror? = null
        var bestDistSq = Float.POSITIVE_INFINITY
        var bestLocalId = Long.MAX_VALUE

        scene.forEachReflectionProbe { obj ->
            val probe = obj.reflectionProbe ?: return@forEachReflectionProbe
            if (!probe.isMirror) return@forEachReflectionProbe
            val wt = scene.worldTransform(obj) ?: return@forEachReflectionProbe
            val pos = wt.first
            val rot = wt.second
            val dx = pos.x - cameraEye.x
            val dy = pos.y - cameraEye.y
            val dz = pos.z - cameraEye.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > maxDistSq) return@forEachReflectionProbe
            if (distSq > bestDistSq || (distSq == bestDistSq && obj.localId >= bestLocalId)) {
                return@forEachReflectionProbe
            }
            val radius = (0.5f * obj.scale.length()).coerceAtLeast(0.5f)
            if (culler != null && !culler.intersectsSphere(pos, radius)) {
                return@forEachReflectionProbe
            }
            val normal = resolveMirrorPlaneNormal(pos, rot, obj.scale, cameraEye)
            best = ResolvedPlanarMirror(
                localId = obj.localId,
                planePoint = pos,
                planeNormal = normal,
                scale = obj.scale,
                clipDistance = probe.clipDistance,
                ambiance = probe.ambiance,
                isDynamic = probe.isDynamic,
                distSq = distSq,
            )
            bestDistSq = distSq
            bestLocalId = obj.localId
        }
        return best
    }
}

/**
 * Pure-Kotlin state machine for scoping a single offscreen planar mirror texture and `proj * view`
 * matrix to the single active mirror `localId`, while unbinding all secondary mirrors to the
 * glossy IBL fallback (`uUseMirrorMap = 0f`) and supporting deferred retirement of despawned
 * mirrors.
 *
 * Generic over [T] (Filament `Texture` in `:app`, lightweight token in `:core` unit tests) so
 * multi-mirror transfer, newly created mirror scoping, unbind barriers, and retirement are
 * verified directly by pure-JVM tests in `:core`.
 */
class PlanarMirrorBindingState<T : Any> {
    var activeMirrorLocalId: Long? = null
        private set
    var currentTexture: T? = null
        private set
    val currentMatrix: FloatArray = FloatArray(16)
    var hasCurrentMatrix: Boolean = false
        private set
    var currentStrength: Float = 1f
        private set

    /** True when a valid planar mirror texture, matrix, and active mirror ID are bound. */
    val hasBoundMirror: Boolean
        get() = currentTexture != null && hasCurrentMatrix && activeMirrorLocalId != null

    /** True iff [mirrorLocalId] should currently sample the live planar mirror map. */
    fun isActiveFor(mirrorLocalId: Long): Boolean = hasBoundMirror && activeMirrorLocalId == mirrorLocalId

    /**
     * Update the active planar mirror binding state.
     *
     * Returns `true` if the effective state changed and live mirror instances must be updated;
     * returns `false` when the binding is unchanged (no-op fast path).
     *
     * Passing `texture = null`, `mirrorMatrix = null`, or `activeMirrorLocalId = null` clears the
     * active mirror so every mirror instance reverts to glossy IBL (`uUseMirrorMap = 0f`).
     */
    fun update(
        texture: T?,
        mirrorMatrix: FloatArray?,
        activeMirrorLocalId: Long?,
        strength: Float = 1f,
    ): Boolean {
        val valid = texture != null && mirrorMatrix != null && mirrorMatrix.size >= 16 && activeMirrorLocalId != null
        val effectiveActiveId = if (valid) activeMirrorLocalId else null
        val effectiveTexture = if (valid) texture else null
        val effectiveMatrix = if (valid) mirrorMatrix else null
        val safeStrength = strength.coerceIn(0f, 2f)

        val unchanged = effectiveTexture === currentTexture &&
            effectiveActiveId == this.activeMirrorLocalId &&
            (effectiveMatrix != null) == hasCurrentMatrix &&
            abs(safeStrength - currentStrength) < 1e-4f &&
            (effectiveMatrix == null || matricesClose(currentMatrix, effectiveMatrix))
        if (unchanged) return false

        this.activeMirrorLocalId = effectiveActiveId
        this.currentTexture = effectiveTexture
        this.currentStrength = safeStrength
        if (effectiveMatrix != null) {
            effectiveMatrix.copyInto(currentMatrix, destinationOffset = 0, startIndex = 0, endIndex = 16)
            hasCurrentMatrix = true
        } else {
            hasCurrentMatrix = false
        }
        return true
    }

    /**
     * Notify the state machine that [mirrorLocalId] has been retired (despawned or region cleared).
     * Clears the active binding if [mirrorLocalId] was the currently bound mirror.
     */
    fun onMirrorRetired(mirrorLocalId: Long) {
        if (activeMirrorLocalId == mirrorLocalId) {
            activeMirrorLocalId = null
            currentTexture = null
            hasCurrentMatrix = false
        }
    }

    /** Clear all cached binding state (for teardown). */
    fun clear() {
        activeMirrorLocalId = null
        currentTexture = null
        hasCurrentMatrix = false
        currentStrength = 1f
    }

    private fun matricesClose(a: FloatArray, b: FloatArray): Boolean {
        for (i in 0 until 16) {
            if (abs(a[i] - b[i]) > 1e-5f) return false
        }
        return true
    }
}

/**
 * Pure-Kotlin state machine for amortized 6-face local reflection probe cubemap capture with an
 * LRU cache of up to [maxCachedStaticProbes] static probes keyed by `localId`.
 *
 * Generic over [T] (Filament `Texture` in `:app`, lightweight token in `:core` unit tests) so
 * double-buffered staging, face-by-face amortization, structural-version invalidation, dynamic
 * recapture cadence, and safe deferred retirement are pinned by pure-JVM tests.
 */
class LocalProbeCaptureScheduler<T : Any>(
    private val maxCachedStaticProbes: Int = MAX_CACHED_STATIC_PROBES,
) {
    /** Action returned by [step] telling the renderer what GPU work (at most 1 face) to do. */
    sealed class StepAction<out T : Any> {
        /** No cubemap face render needed this frame; [readyTexture] is the active probe cubemap (or null). */
        data class Idle<T : Any>(val readyTexture: T?) : StepAction<T>()

        /**
         * Render [faceIndex] (`0..5`, matching `+X, -X, +Y, -Y, +Z, -Z`) of probe [probeLocalId]
         * into the staging cubemap. Call [onFaceRendered] after rendering the face; if [faceIndex]
         * is `5`, generate mipmaps and promote the staging cubemap.
         */
        data class CaptureFace<T : Any>(
            val probeLocalId: Long,
            val faceIndex: Int,
            val isFirstFace: Boolean,
            val currentReadyTexture: T?,
        ) : StepAction<T>()
    }

    private data class CachedEntry<T : Any>(
        val localId: Long,
        val texture: T,
        val structuralVersion: Long,
        val isDynamic: Boolean,
    )

    // LinkedHashMap in access-order gives O(1) LRU eviction.
    private val cache = LinkedHashMap<Long, CachedEntry<T>>(maxCachedStaticProbes + 2, 0.75f, true)
    private val retired = ArrayList<T>()

    /** Probe `localId` currently being captured into the staging cubemap, or `null`. */
    var stagingProbeLocalId: Long? = null
        private set

    /** Next face index (`0..5`) to capture into the staging cubemap. */
    var nextFaceIndex: Int = 0
        private set

    private var stagingStructuralVersion: Long = -1L
    private var stagingIsDynamic: Boolean = false
    private var framesSinceLastFace: Int = 0

    /** Number of ready cubemaps currently retained in the cache. */
    val cachedCount: Int get() = cache.size

    /** Ready cubemap for [localId] if cached, updating LRU recency. */
    fun readyTextureFor(localId: Long): T? = cache[localId]?.texture

    /**
     * Advance the amortized capture scheduler by one frame for the active non-mirror probe
     * [probeLocalId] (or `null` when the camera is outdoors).
     */
    fun step(
        probeLocalId: Long?,
        isDynamic: Boolean,
        structuralVersion: Long,
        moderateLoad: Boolean,
        allowCapture: Boolean,
        allowDynamicRecapture: Boolean,
    ): StepAction<T> {
        if (probeLocalId == null || !allowCapture) {
            if (stagingProbeLocalId != null) {
                cancelStaging()
            }
            return StepAction.Idle(readyTexture = null)
        }

        val cached = cache[probeLocalId]
        val isInitialOrStale = cached == null || cached.structuralVersion != structuralVersion

        // If we switched to a different probe mid-capture, restart staging for the new probe.
        if (stagingProbeLocalId != null && stagingProbeLocalId != probeLocalId) {
            cancelStaging()
        }

        val inProgress = stagingProbeLocalId == probeLocalId
        val needCapture = when {
            inProgress -> true
            isInitialOrStale -> true
            isDynamic && allowDynamicRecapture -> true
            else -> false
        }

        if (!needCapture) {
            framesSinceLastFace = 0
            return StepAction.Idle(readyTexture = cached?.texture)
        }

        // Initial capture (no ready texture yet) or structural invalidation captures 1 face per frame
        // so all 6 faces complete in 6 frames. Ongoing dynamic refreshes throttle face cadence.
        val isRefreshOfReadyDynamic = !isInitialOrStale && isDynamic
        if (isRefreshOfReadyDynamic) {
            val cadence = FilamentRenderPolicy.localProbeDynamicFaceCadenceFrames(moderateLoad)
            if (framesSinceLastFace < cadence) {
                framesSinceLastFace++
                return StepAction.Idle(readyTexture = cached.texture)
            }
        }

        if (!inProgress) {
            stagingProbeLocalId = probeLocalId
            nextFaceIndex = 0
            stagingStructuralVersion = structuralVersion
            stagingIsDynamic = isDynamic
        }

        return StepAction.CaptureFace(
            probeLocalId = probeLocalId,
            faceIndex = nextFaceIndex,
            isFirstFace = nextFaceIndex == 0,
            currentReadyTexture = cached?.texture,
        )
    }

    /**
     * Record that [faceIndex] for [probeLocalId] finished rendering.
     * When [faceIndex] is `5` and [promotedTexture] is provided, promotes it into the ready cache,
     * moves any superseded or LRU-evicted textures to the retired queue, and returns `true`.
     */
    fun onFaceRendered(
        probeLocalId: Long,
        faceIndex: Int,
        promotedTexture: T? = null,
    ): Boolean {
        if (stagingProbeLocalId != probeLocalId || faceIndex != nextFaceIndex) return false
        framesSinceLastFace = 0
        if (faceIndex < FACE_COUNT - 1) {
            nextFaceIndex = faceIndex + 1
            return false
        }
        val finishedStructuralVersion = stagingStructuralVersion
        val finishedIsDynamic = stagingIsDynamic
        stagingProbeLocalId = null
        nextFaceIndex = 0
        if (promotedTexture != null) {
            val previous = cache.put(
                probeLocalId,
                CachedEntry(
                    localId = probeLocalId,
                    texture = promotedTexture,
                    structuralVersion = finishedStructuralVersion,
                    isDynamic = finishedIsDynamic,
                ),
            )
            if (previous != null && previous.texture !== promotedTexture) {
                retired += previous.texture
            }
            evictIfNeeded(protectedLocalId = probeLocalId)
            return true
        }
        return false
    }

    /** Drain retired textures that are safe to destroy after consumers have rebound. */
    fun drainRetired(): List<T> {
        if (retired.isEmpty()) return emptyList()
        val copy = ArrayList(retired)
        retired.clear()
        return copy
    }

    /** Release all cached entries into the retired queue and clear staging state. */
    fun clearAll(): List<T> {
        cancelStaging()
        for (entry in cache.values) {
            retired += entry.texture
        }
        cache.clear()
        return drainRetired()
    }

    private fun cancelStaging() {
        stagingProbeLocalId = null
        nextFaceIndex = 0
        framesSinceLastFace = 0
    }

    private fun evictIfNeeded(protectedLocalId: Long) {
        val iter = cache.entries.iterator()
        while (cache.size > maxCachedStaticProbes && iter.hasNext()) {
            val entry = iter.next()
            if (entry.key == protectedLocalId) continue
            retired += entry.value.texture
            iter.remove()
        }
    }

    companion object {
        const val FACE_COUNT: Int = 6
        const val MAX_CACHED_STATIC_PROBES: Int = 4
    }
}
