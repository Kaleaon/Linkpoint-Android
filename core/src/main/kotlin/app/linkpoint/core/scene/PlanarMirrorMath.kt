package app.linkpoint.core.scene

import kotlin.math.abs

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
