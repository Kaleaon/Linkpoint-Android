package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import kotlin.math.abs
import kotlin.math.sqrt

internal object FilamentTextureAnimStepper {
    fun createAppliedUvCache(faceCount: Int): FloatArray = FloatArray(faceCount.coerceAtLeast(0) * TextureAnimParams.UV_SCRATCH_SIZE) { Float.NaN }

    fun invalidateFace(cache: FloatArray?, faceSlot: Int) {
        if (cache == null || faceSlot < 0) return
        val base = faceSlot * TextureAnimParams.UV_SCRATCH_SIZE
        if (base + TextureAnimParams.UV_SCRATCH_SIZE > cache.size) return
        cache[base + TextureAnimParams.UV_REPEAT_U] = Float.NaN
        cache[base + TextureAnimParams.UV_REPEAT_V] = Float.NaN
        cache[base + TextureAnimParams.UV_OFFSET_U] = Float.NaN
        cache[base + TextureAnimParams.UV_OFFSET_V] = Float.NaN
        cache[base + TextureAnimParams.UV_ROTATION] = Float.NaN
    }

    /**
     * Allocation-free lookup using a pre-boxed [Long] key to avoid `Long.valueOf` boxing
     * on realistic Second Life `localId`s outside the JVM `-128..127` cache.
     */
    @Suppress("UNCHECKED_CAST")
    @PublishedApi
    internal fun <D> getByBoxedKey(map: Map<Long, D>, boxedKey: Any): D? = (map as Map<Any, D>)[boxedKey]

    /**
     * Tests an oriented bounding box `(center, rotation, halfExtents)` against [frustumCuller]
     * by computing its exact world-space AABB half-extents `|R| * h` (falling back to a
     * rotation-invariant sphere half-extent `sqrt(hx^2 + hy^2 + hz^2)` if [rotation] is degenerate).
     */
    fun intersectsOrientedBounds(
        frustumCuller: FrustumCuller,
        center: Vec3,
        rotation: Quat,
        halfExtents: Vec3,
    ): Boolean {
        val hx = kotlin.math.abs(halfExtents.x)
        val hy = kotlin.math.abs(halfExtents.y)
        val hz = kotlin.math.abs(halfExtents.z)
        val qx = rotation.x
        val qy = rotation.y
        val qz = rotation.z
        val qw = rotation.w
        val normSq = qx * qx + qy * qy + qz * qz + qw * qw
        val wx: Float
        val wy: Float
        val wz: Float
        if (normSq > 1e-6f && normSq.isFinite()) {
            val s = 2f / normSq
            val xx = qx * qx * s
            val yy = qy * qy * s
            val zz = qz * qz * s
            val xy = qx * qy * s
            val xz = qx * qz * s
            val yz = qy * qz * s
            val wxq = qw * qx * s
            val wyq = qw * qy * s
            val wzq = qw * qz * s

            val r00 = kotlin.math.abs(1f - (yy + zz))
            val r01 = kotlin.math.abs(xy - wzq)
            val r02 = kotlin.math.abs(xz + wyq)

            val r10 = kotlin.math.abs(xy + wzq)
            val r11 = kotlin.math.abs(1f - (xx + zz))
            val r12 = kotlin.math.abs(yz - wxq)

            val r20 = kotlin.math.abs(xz - wyq)
            val r21 = kotlin.math.abs(yz + wxq)
            val r22 = kotlin.math.abs(1f - (xx + yy))

            wx = r00 * hx + r01 * hy + r02 * hz
            wy = r10 * hx + r11 * hy + r12 * hz
            wz = r20 * hx + r21 * hy + r22 * hz
        } else {
            val r = kotlin.math.sqrt(hx * hx + hy * hy + hz * hz)
            wx = r
            wy = r
            wz = r
        }
        return frustumCuller.intersectsAabb(
            center.x - wx,
            center.y - wy,
            center.z - wz,
            center.x + wx,
            center.y + wy,
            center.z + wz,
        )
    }

    inline fun <D> step(
        texAnimDrawnIds: Collection<Long>,
        drawn: Map<Long, D>,
        scene: SceneStore,
        elapsedSeconds: Float,
        frustumCuller: FrustumCuller?,
        uvScratch: FloatArray,
        defaultAppearance: FaceAppearance,
        faceCountOf: (D) -> Int,
        faceIndexOf: (D, Int) -> Int,
        appearanceOf: (D, Int) -> FaceAppearance?,
        worldCenterPosOf: (D) -> Vec3,
        worldCenterRotOf: (D) -> Quat = { Quat.IDENTITY },
        worldHalfExtentsOf: (D) -> Vec3,
        ensureAppliedUvCacheOf: (D) -> FloatArray,
        applyFaceUv: (D, Int, Float, Float, Float, Float, Float) -> Boolean,
        nowNanos: Long = 0L,
        visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
        griefGuard: GriefGuardCoordinator? = null,
        selfAvatarId: java.util.UUID? = null,
        selfLocalId: Long = 0L,
        camPos: FloatArray? = null,
        frameIndex: Long = 0L,
        stepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
        maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
    ): Int {
        require(uvScratch.size >= TextureAnimParams.UV_SCRATCH_SIZE) {
            "uvScratch must have length >= ${TextureAnimParams.UV_SCRATCH_SIZE}, got ${uvScratch.size}"
        }
        if (texAnimDrawnIds.isEmpty()) return 0
        var updatedFaces = 0
        if (texAnimDrawnIds is List<*>) {
            val count = texAnimDrawnIds.size
            for (idx in 0 until count) {
                val boxedId = texAnimDrawnIds[idx] ?: continue
                updatedFaces += stepObject(
                    boxedLocalId = boxedId,
                    drawn = drawn,
                    scene = scene,
                    elapsedSeconds = elapsedSeconds,
                    frustumCuller = frustumCuller,
                    uvScratch = uvScratch,
                    defaultAppearance = defaultAppearance,
                    faceCountOf = faceCountOf,
                    faceIndexOf = faceIndexOf,
                    appearanceOf = appearanceOf,
                    worldCenterPosOf = worldCenterPosOf,
                    worldCenterRotOf = worldCenterRotOf,
                    worldHalfExtentsOf = worldHalfExtentsOf,
                    ensureAppliedUvCacheOf = ensureAppliedUvCacheOf,
                    applyFaceUv = applyFaceUv,
                    nowNanos = nowNanos,
                    visualComfort = visualComfort,
                    griefGuard = griefGuard,
                    selfAvatarId = selfAvatarId,
                    selfLocalId = selfLocalId,
                    camPos = camPos,
                    frameIndex = frameIndex,
                    stepDivisor = stepDivisor,
                    maxDistanceMeters = maxDistanceMeters,
                )
            }
        } else {
            val rawIter = (texAnimDrawnIds as Iterable<*>).iterator()
            while (rawIter.hasNext()) {
                val boxedId = rawIter.next() ?: continue
                updatedFaces += stepObject(
                    boxedLocalId = boxedId,
                    drawn = drawn,
                    scene = scene,
                    elapsedSeconds = elapsedSeconds,
                    frustumCuller = frustumCuller,
                    uvScratch = uvScratch,
                    defaultAppearance = defaultAppearance,
                    faceCountOf = faceCountOf,
                    faceIndexOf = faceIndexOf,
                    appearanceOf = appearanceOf,
                    worldCenterPosOf = worldCenterPosOf,
                    worldCenterRotOf = worldCenterRotOf,
                    worldHalfExtentsOf = worldHalfExtentsOf,
                    ensureAppliedUvCacheOf = ensureAppliedUvCacheOf,
                    applyFaceUv = applyFaceUv,
                    nowNanos = nowNanos,
                    visualComfort = visualComfort,
                    griefGuard = griefGuard,
                    selfAvatarId = selfAvatarId,
                    selfLocalId = selfLocalId,
                    camPos = camPos,
                    frameIndex = frameIndex,
                    stepDivisor = stepDivisor,
                    maxDistanceMeters = maxDistanceMeters,
                )
            }
        }
        return updatedFaces
    }

    inline fun <D> stepObject(
        boxedLocalId: Any,
        drawn: Map<Long, D>,
        scene: SceneStore,
        elapsedSeconds: Float,
        frustumCuller: FrustumCuller?,
        uvScratch: FloatArray,
        defaultAppearance: FaceAppearance,
        faceCountOf: (D) -> Int,
        faceIndexOf: (D, Int) -> Int,
        appearanceOf: (D, Int) -> FaceAppearance?,
        worldCenterPosOf: (D) -> Vec3,
        worldCenterRotOf: (D) -> Quat = { Quat.IDENTITY },
        worldHalfExtentsOf: (D) -> Vec3,
        ensureAppliedUvCacheOf: (D) -> FloatArray,
        applyFaceUv: (D, Int, Float, Float, Float, Float, Float) -> Boolean,
        nowNanos: Long = 0L,
        visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
        griefGuard: GriefGuardCoordinator? = null,
        selfAvatarId: java.util.UUID? = null,
        selfLocalId: Long = 0L,
        camPos: FloatArray? = null,
        frameIndex: Long = 0L,
        stepDivisor: Int = SharedTextureAnimPolicy.FULL_STEP_DIVISOR,
        maxDistanceMeters: Float = Float.POSITIVE_INFINITY,
    ): Int {
        val d = getByBoxedKey(drawn, boxedLocalId) ?: return 0
        val o = scene.getByBoxedKey(boxedLocalId) ?: return 0
        val anim = o.textureAnim ?: return 0
        if (!anim.isEnabled) return 0
        if (griefGuard != null) {
            val fullId = o.fullId
            if (fullId != null && fullId != selfAvatarId && griefGuard.isQuarantined(fullId)) {
                return 0
            }
        }
        if (stepDivisor > 1 && !SharedTextureAnimPolicy.shouldStepOnFrame(o.localId, frameIndex, stepDivisor)) {
            return 0
        }
        if (camPos != null && camPos.size >= 3 && maxDistanceMeters.isFinite()) {
            if (!SharedTextureAnimPolicy.isWithinDistance(
                    center = worldCenterPosOf(d),
                    halfExtents = worldHalfExtentsOf(d),
                    camX = camPos[0],
                    camY = camPos[1],
                    camZ = camPos[2],
                    maxDistanceMeters = maxDistanceMeters,
                )
            ) {
                return 0
            }
        }
        if (frustumCuller != null) {
            if (!intersectsOrientedBounds(
                    frustumCuller = frustumCuller,
                    center = worldCenterPosOf(d),
                    rotation = worldCenterRotOf(d),
                    halfExtents = worldHalfExtentsOf(d),
                )
            ) {
                return 0
            }
        }
        if (griefGuard != null && visualComfort.autoQuarantineStrobesEnabled) {
            val rawHz = anim.effectiveDiscreteFlipRateHz()
            if (rawHz > griefGuard.config.visualStrobeHzThreshold) {
                val isLocalHud = AttachmentPoint.isHud(o.attachmentPoint)
                val isSelfAtt = (selfLocalId != 0L && o.parentId == selfLocalId) ||
                    (selfAvatarId != null && o.fullId == selfAvatarId)
                val incident = griefGuard.recordVisualStrobe(
                    objectId = o.fullId,
                    ownerId = o.ownerId,
                    flashHz = rawHz,
                    position = worldCenterPosOf(d),
                    isSelfAttachment = isSelfAtt,
                    isLocalHud = isLocalHud,
                )
                if (incident != null) {
                    return 0
                }
            }
        }
        val faceCount = faceCountOf(d)
        if (faceCount <= 0) return 0
        val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
            startNanos = o.textureAnimStartNanos,
            nowNanos = nowNanos,
            fallbackElapsedSeconds = elapsedSeconds,
        )
        val appliedCache = ensureAppliedUvCacheOf(d)
        var updatedFaces = 0
        for (i in 0 until faceCount) {
            val faceIdx = faceIndexOf(d, i)
            if (!anim.appliesToFace(faceIdx)) continue
            val baseApp = appearanceOf(d, i) ?: defaultAppearance
            anim.evaluateUv(
                baseRepeatU = baseApp.repeatU,
                baseRepeatV = baseApp.repeatV,
                baseOffsetU = baseApp.offsetU,
                baseOffsetV = baseApp.offsetV,
                baseRotation = baseApp.rotation,
                faceIndex = faceIdx,
                timeSeconds = animTimeSeconds,
                out = uvScratch,
                comfortSettings = visualComfort,
            )
            val repeatU = uvScratch[TextureAnimParams.UV_REPEAT_U]
            val repeatV = uvScratch[TextureAnimParams.UV_REPEAT_V]
            val offsetU = uvScratch[TextureAnimParams.UV_OFFSET_U]
            val offsetV = uvScratch[TextureAnimParams.UV_OFFSET_V]
            val rotation = uvScratch[TextureAnimParams.UV_ROTATION]
            val cacheBase = i * TextureAnimParams.UV_SCRATCH_SIZE
            if (cacheBase + TextureAnimParams.UV_SCRATCH_SIZE <= appliedCache.size &&
                appliedCache[cacheBase + TextureAnimParams.UV_REPEAT_U] == repeatU &&
                appliedCache[cacheBase + TextureAnimParams.UV_REPEAT_V] == repeatV &&
                appliedCache[cacheBase + TextureAnimParams.UV_OFFSET_U] == offsetU &&
                appliedCache[cacheBase + TextureAnimParams.UV_OFFSET_V] == offsetV &&
                appliedCache[cacheBase + TextureAnimParams.UV_ROTATION] == rotation
            ) {
                continue
            }
            if (applyFaceUv(d, i, repeatU, repeatV, offsetU, offsetV, rotation)) {
                if (cacheBase + TextureAnimParams.UV_SCRATCH_SIZE <= appliedCache.size) {
                    appliedCache[cacheBase + TextureAnimParams.UV_REPEAT_U] = repeatU
                    appliedCache[cacheBase + TextureAnimParams.UV_REPEAT_V] = repeatV
                    appliedCache[cacheBase + TextureAnimParams.UV_OFFSET_U] = offsetU
                    appliedCache[cacheBase + TextureAnimParams.UV_OFFSET_V] = offsetV
                    appliedCache[cacheBase + TextureAnimParams.UV_ROTATION] = rotation
                }
                updatedFaces++
            }
        }
        return updatedFaces
    }
}
