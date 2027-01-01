package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleEmitter
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldRenderOptimization
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Output of a single CPU particle stepping and budgeting pass produced by
 * [SharedParticleStepCoordinator] for both Filament and OpenGL ES backends.
 */
data class ParticleStepResult(
    val batches: ParticleBatchSet,
    val totalSprites: Int,
)

/**
 * Shared, backend-agnostic CPU particle coordinator used identically by both Linkpoint's
 * Filament renderer (`WorldRenderer`) and OpenGL ES renderer (`GlesWorldRenderer`).
 *
 * Owns per-object [ParticleEmitter] caching, distance-scaled stepping cadence, visibility and
 * blacklist filtering, attachment transform resolution, frustum culling, sprite budgeting, and
 * disabled-state emitter pruning while leaving GPU batch updates inside each backend.
 */
class SharedParticleStepCoordinator(
    private val emitterFactory: (ParticleParams) -> ParticleEmitter = { ParticleEmitter(it) },
) {
    private class CachedEmitter(
        val objectId: UUID?,
        var paramsHash: Int,
        var params: ParticleParams,
        val emitter: ParticleEmitter,
    )

    private val emitters = HashMap<Long, CachedEmitter>()
    private val seen = HashSet<Long>()
    private var particleStepCounter = 0L

    /** Number of live cached [ParticleEmitter] instances currently retained. */
    val activeEmitterCount: Int get() = emitters.size

    /**
     * Filter, step, and budget all scene particle emitters for the current frame.
     *
     * Sprites are packed by `(textureId, blendMode)` into [outBatches] (cleared at the start of
     * every call while retaining pooled buffers). Cached emitters not seen during the pass —
     * including when particles are disabled or [maxParticles] is `<= 0` — are always pruned.
     */
    fun step(
        dt: Float,
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        drawDistanceMeters: Float,
        filter: RenderDebugFilter,
        isMouselook: Boolean,
        maxParticles: Int,
        particleStepDivisor: Int,
        frustumCuller: FrustumCuller?,
        assetBlacklist: AssetBlacklistSnapshot = AssetBlacklistSnapshot.EMPTY,
        ownLocalId: Long? = null,
        selfUuid: UUID? = null,
        isJellyDolled: (Long) -> Boolean = { false },
        attachmentWorldTransform: (
            ownerAvatar: SimObject,
            avatarPos: Vec3,
            avatarRot: Quat,
            attachRoot: SimObject,
            obj: SimObject,
        ) -> Pair<Vec3, Quat>? = { _, _, _, _, _ -> null },
        outBatches: ParticleBatchSet = ParticleBatchSet(),
        onSpritesEmitted: ((textureId: UUID, distSq: Float) -> Unit)? = null,
        griefGuard: GriefGuardCoordinator? = null,
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
        wind: Vec3 = Vec3.ZERO,
        mutedParticleIds: Set<UUID> = emptySet(),
        previewOverride: ParticlePreviewOverride? = null,
    ): ParticleStepResult {
        outBatches.clear()
        seen.clear()
        val maxParticleDist = minOf(PARTICLE_DISTANCE, drawDistanceMeters)
        val isolatedId = filter.isolatedLocalId
        val divisor = particleStepDivisor.coerceAtLeast(1)
        particleStepCounter++
        var totalBudgeted = 0
        val derenderedIds = assetBlacklist.objectAndAvatarIds
        val blacklistedTexIds = assetBlacklist.textureIds
        val resolvedSelfLocalId = ownLocalId ?: selfUuid?.let { scene.findByFullId(it)?.takeIf { av -> av.isAvatar }?.localId }
        val selfVisibility = if (mouselookSelfVisibility != null &&
            mouselookSelfVisibility.isMouselook == isMouselook &&
            mouselookSelfVisibility.visibility == filter.mouselookSelfVisibility &&
            mouselookSelfVisibility.selfLocalId == resolvedSelfLocalId
        ) {
            mouselookSelfVisibility
        } else {
            MouselookSelfVisibilitySnapshot.resolve(
                scene = scene,
                isMouselook = isMouselook,
                visibility = filter.mouselookSelfVisibility,
                selfLocalId = resolvedSelfLocalId,
                selfAvatarId = selfUuid,
                isHeadRiggedMesh = isHeadRiggedMesh,
            )
        }

        if ((filter.showParticles || isolatedId != null) && maxParticles > 0) {
            val particleObjects = scene.particleObjects()
            var previewHandled = false
            val extraPreviewObj = if (previewOverride != null) {
                var inBucket = false
                for (i in particleObjects.indices) {
                    if (particleObjects[i].localId == previewOverride.localId) {
                        inBucket = true
                        break
                    }
                }
                if (inBucket) null else scene.get(previewOverride.localId)
            } else {
                null
            }
            val totalCount = particleObjects.size + if (extraPreviewObj != null) 1 else 0
            for (idx in 0 until totalCount) {
                val o = if (idx < particleObjects.size) particleObjects[idx] else extraPreviewObj!!
                val p = if (previewOverride != null && !previewHandled && o.localId == previewOverride.localId) {
                    previewHandled = true
                    previewOverride.params
                } else {
                    o.particles ?: continue
                }
                if (AvatarTextureSlots.isInvisibleTexture(p.textureId)) continue
                if (blacklistedTexIds.isNotEmpty() && p.textureId in blacklistedTexIds) continue
                if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(o, scene, derenderedIds, selfUuid)) continue
                if (griefGuard != null && o.fullId != selfUuid && griefGuard.isQuarantined(o.fullId)) continue

                val attachRoot = if (!o.isAvatar) scene.attachmentRoot(o) else null
                if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue

                val ownerAvatar = if (attachRoot != null) {
                    scene.get(attachRoot.parentId)?.takeIf { it.isAvatar } ?: continue
                } else {
                    null
                }
                if (mutedParticleIds.isNotEmpty()) {
                    val effectiveOwnerId = ownerAvatar?.fullId ?: o.ownerId
                    val rootFullId = attachRoot?.fullId ?: scene.root(o)?.fullId
                    val isSelfEmitter = selfUuid != null &&
                        (o.fullId == selfUuid || rootFullId == selfUuid || effectiveOwnerId == selfUuid)
                    if (!isSelfEmitter &&
                        (
                            (o.fullId != null && o.fullId in mutedParticleIds) ||
                                (rootFullId != null && rootFullId in mutedParticleIds) ||
                                (effectiveOwnerId != null && effectiveOwnerId in mutedParticleIds)
                            )
                    ) {
                        continue
                    }
                }
                val isSelfAtt = ownerAvatar != null &&
                    (ownerAvatar.localId == ownLocalId || (selfUuid != null && ownerAvatar.fullId == selfUuid))
                val ownerJellyDolled = ownerAvatar != null && isJellyDolled(ownerAvatar.localId)

                val wt = if (attachRoot != null && ownerAvatar != null) {
                    val avWt = scene.worldTransform(ownerAvatar) ?: continue
                    attachmentWorldTransform(ownerAvatar, avWt.first, avWt.second, attachRoot, o) ?: avWt
                } else {
                    scene.worldTransform(o) ?: continue
                }

                val resolvedTarget = if (p.targetPos || p.targetLinear) {
                    resolveTargetPosition(
                        targetId = p.targetId,
                        sourceObj = o,
                        sourceOrigin = wt.first,
                        scene = scene,
                        attachmentWorldTransform = attachmentWorldTransform,
                    )
                } else {
                    null
                }

                val d2 = if (resolvedTarget != null) {
                    segmentPointDistSq(camX, camY, camZ, wt.first, resolvedTarget)
                } else {
                    val dx = wt.first.x - camX
                    val dy = wt.first.y - camY
                    val dz = wt.first.z - camZ
                    dx * dx + dy * dy + dz * dz
                }
                val isMeshObj = o.sculpt?.kind == SculptKind.MESH
                val isSculptObj = o.sculpt?.kind == SculptKind.SCULPT
                val isPrimObj = !o.isAvatar && o.sculpt == null

                val isRiggedHeadAtt = isSelfAtt &&
                    attachRoot != null &&
                    selfVisibility.isHeadRiggedAttachmentRoot(attachRoot.localId)

                if (!WorldRenderOptimization.shouldEmitParticles(
                        localId = o.localId,
                        filter = filter,
                        isAttachment = attachRoot != null,
                        isSelfAttachment = isSelfAtt,
                        isMesh = isMeshObj,
                        isSculpt = isSculptObj,
                        isPrim = isPrimObj,
                        isMouselook = isMouselook,
                        ownerJellyDolled = ownerJellyDolled,
                        distSq = d2,
                        maxDistanceMeters = maxParticleDist,
                        attachmentPoint = attachRoot?.attachmentPoint ?: 0,
                        isRiggedHeadAttachment = isRiggedHeadAtt,
                    )
                ) {
                    continue
                }

                val existing = emitters[o.localId]
                val existingMatchesObject = existing != null && existing.objectId == o.fullId
                if (isolatedId != o.localId &&
                    !isSelfAtt &&
                    frustumCuller != null &&
                    d2 > NEAR_FRUSTUM_GUARD_DIST_SQ
                ) {
                    val baseRadius = SharedWorldPickingSupport.meshRadius(o).coerceAtLeast(MIN_FRUSTUM_RADIUS)
                    val visible = if (resolvedTarget != null) {
                        val midX = (wt.first.x + resolvedTarget.x) * 0.5f
                        val midY = (wt.first.y + resolvedTarget.y) * 0.5f
                        val midZ = (wt.first.z + resolvedTarget.z) * 0.5f
                        val spanDx = resolvedTarget.x - wt.first.x
                        val spanDy = resolvedTarget.y - wt.first.y
                        val spanDz = resolvedTarget.z - wt.first.z
                        val margin = computeTargetedCullMargin(
                            params = p,
                            baseRadius = baseRadius,
                            maxRadius = maxParticleDist,
                        )
                        val cullRadius = 0.5f * sqrt(spanDx * spanDx + spanDy * spanDy + spanDz * spanDz) + margin
                        frustumCuller.intersectsSphere(Vec3(midX, midY, midZ), cullRadius)
                    } else {
                        val liveExtent = if (existingMatchesObject) {
                            existing.emitter.maxLiveDistanceFrom(wt.first.x, wt.first.y, wt.first.z)
                        } else {
                            0f
                        }
                        val cloudRadius = computeParticleCloudRadius(
                            params = p,
                            wind = wind,
                            baseRadius = baseRadius,
                            liveExtent = liveExtent,
                            maxRadius = maxParticleDist,
                        )
                        frustumCuller.intersectsSphere(wt.first, cloudRadius)
                    }
                    if (!visible) {
                        if (existingMatchesObject) {
                            seen += o.localId
                        }
                        continue
                    }
                }

                seen += o.localId
                val key = p.hashCode()
                var cached = existing
                if (cached == null || cached.objectId != o.fullId) {
                    cached = CachedEmitter(o.fullId, key, p, emitterFactory(p))
                    emitters[o.localId] = cached
                } else if (cached.paramsHash != key || cached.params != p) {
                    cached.emitter.updateParams(p)
                    cached.paramsHash = key
                    cached.params = p
                }

                if (divisor <= 1 || d2 <= FAR_STEP_DIVISOR_DIST_SQ || (particleStepCounter + o.localId) % divisor == 0L) {
                    val effectiveDt = if (divisor > 1 && d2 > FAR_STEP_DIVISOR_DIST_SQ) dt * divisor else dt
                    cached.emitter.step(effectiveDt, wt.first, wt.second, targetPos = resolvedTarget, wind = wind)
                }

                if (totalBudgeted >= maxParticles) continue
                val liveCount = cached.emitter.count
                if (liveCount <= 0) continue

                if (griefGuard != null && !isSelfAtt && o.fullId != selfUuid) {
                    val incident = griefGuard.recordParticleEmission(
                        objectId = o.fullId,
                        ownerId = ownerAvatar?.fullId ?: o.ownerId,
                        spriteCount = liveCount,
                        maxParticles = maxParticles,
                        objectName = o.text?.lineSequence()?.firstOrNull()?.trim(),
                        position = wt.first,
                        isSelfAttachment = false,
                    )
                    if (incident != null) {
                        val _ = seen.remove(o.localId)
                        continue
                    }
                }

                val remaining = maxParticles - totalBudgeted
                val toPack = minOf(liveCount, remaining)
                val batch = outBatches.getOrCreate(p.textureId, p.blendMode, expectedAdditionalSprites = toPack)
                val written = cached.emitter.packSprites(batch, toPack)
                totalBudgeted += written
                if (written > 0) {
                    onSpritesEmitted?.invoke(p.textureId, d2)
                }
            }
        }

        emitters.keys.retainAll(seen)
        seen.clear()
        return ParticleStepResult(batches = outBatches, totalSprites = totalBudgeted)
    }

    /** Clear all cached [ParticleEmitter] state when a renderer tears down its resources. */
    fun clear() {
        emitters.clear()
        seen.clear()
        particleStepCounter = 0L
    }

    private fun resolveTargetPosition(
        targetId: UUID,
        sourceObj: SimObject,
        sourceOrigin: Vec3,
        scene: SceneStore,
        attachmentWorldTransform: (
            ownerAvatar: SimObject,
            avatarPos: Vec3,
            avatarRot: Quat,
            attachRoot: SimObject,
            obj: SimObject,
        ) -> Pair<Vec3, Quat>?,
    ): Vec3 {
        if (targetId == ZERO_UUID || targetId == sourceObj.fullId) return sourceOrigin
        val targetObj = scene.findByFullId(targetId) ?: return sourceOrigin
        if (!targetObj.isAvatar) {
            val targetAttachRoot = scene.attachmentRoot(targetObj)
            if (targetAttachRoot != null) {
                val targetOwnerAvatar = scene.get(targetAttachRoot.parentId)?.takeIf { it.isAvatar }
                    ?: return sourceOrigin
                val avWt = scene.worldTransform(targetOwnerAvatar) ?: return sourceOrigin
                return (attachmentWorldTransform(targetOwnerAvatar, avWt.first, avWt.second, targetAttachRoot, targetObj) ?: avWt).first
            }
        }
        return scene.worldTransform(targetObj)?.first ?: sourceOrigin
    }

    private fun segmentPointDistSq(
        px: Float,
        py: Float,
        pz: Float,
        a: Vec3,
        b: Vec3,
    ): Float {
        val abx = b.x - a.x
        val aby = b.y - a.y
        val abz = b.z - a.z
        val apx = px - a.x
        val apy = py - a.y
        val apz = pz - a.z
        val abLenSq = abx * abx + aby * aby + abz * abz
        val t = if (abLenSq > 1e-6f) {
            ((apx * abx + apy * aby + apz * abz) / abLenSq).coerceIn(0f, 1f)
        } else {
            0f
        }
        val cx = a.x + abx * t - px
        val cy = a.y + aby * t - py
        val cz = a.z + abz * t - pz
        return cx * cx + cy * cy + cz * cz
    }

    companion object {
        const val PARTICLE_DISTANCE = 96f
        const val NEAR_FRUSTUM_GUARD_DIST_SQ = 64f
        const val FAR_STEP_DIVISOR_DIST_SQ = 256f
        const val MIN_FRUSTUM_RADIUS = 2f
        private val ZERO_UUID = UUID(0L, 0L)

        /**
         * Collect active entity UUIDs whose [MuteEntry] blocks [MuteFlags.PARTICLES].
         * Excludes name-only entries and [MuteListCodec.NULL_UUID].
         */
        fun resolveMutedParticleIds(entries: List<MuteEntry>): Set<UUID> {
            if (entries.isEmpty()) return emptySet()
            var ids: HashSet<UUID>? = null
            for (i in entries.indices) {
                val entry = entries[i]
                if (entry.type != MuteType.BY_NAME &&
                    entry.id != MuteListCodec.NULL_UUID &&
                    entry.blocksProperty(MuteFlags.PARTICLES)
                ) {
                    val target = ids ?: HashSet<UUID>().also { ids = it }
                    val _ = target.add(entry.id)
                }
            }
            return ids ?: emptySet()
        }

        /**
         * Compute a conservative finite bounding-sphere radius for a non-targeted particle cloud
         * from its [ParticleParams], active region [wind], source prim [baseRadius], and any
         * cached emitter [liveExtent], clamped to [maxRadius] (or [baseRadius] if larger).
         */
        internal fun computeParticleCloudRadius(
            params: ParticleParams,
            wind: Vec3,
            baseRadius: Float,
            liveExtent: Float = 0f,
            maxRadius: Float = PARTICLE_DISTANCE,
        ): Float {
            val safeBase = if (baseRadius.isFinite()) baseRadius.coerceAtLeast(MIN_FRUSTUM_RADIUS) else MIN_FRUSTUM_RADIUS
            val upperBound = if (maxRadius.isFinite()) maxOf(safeBase, maxRadius) else maxOf(safeBase, PARTICLE_DISTANCE)
            val age = safeNonNegative(params.partMaxAge).toDouble()
            val burstRadius = if (params.followSrc) 0.0 else safeAbs(params.burstRadius).toDouble()
            val maxSpeed = maxOf(safeAbs(params.burstSpeedMin), safeAbs(params.burstSpeedMax)).toDouble()
            val accMag = safeVec3Length(params.partAcceleration)
            val windTravel = if (params.wind) safeVec3Length(wind) * age else 0.0
            val spriteHalfDiag = computeSpriteHalfDiagonal(params)
            val parametricRadius = burstRadius + maxSpeed * age + 0.5 * accMag * age * age + windTravel + spriteHalfDiag
            val liveRadius = safeNonNegative(liveExtent).toDouble() + spriteHalfDiag
            val combined = maxOf(safeBase.toDouble(), parametricRadius, liveRadius)
            return if (combined.isFinite()) combined.coerceAtMost(upperBound.toDouble()).toFloat() else upperBound
        }

        /**
         * Compute a conservative finite padding radius around a targeted emitter's source-to-target
         * segment sphere, accounting for source prim [baseRadius], burst spawn radius, and sprite
         * half-diagonal scale.
         */
        internal fun computeTargetedCullMargin(
            params: ParticleParams,
            baseRadius: Float,
            maxRadius: Float = PARTICLE_DISTANCE,
        ): Float {
            val safeBase = if (baseRadius.isFinite()) baseRadius.coerceAtLeast(MIN_FRUSTUM_RADIUS) else MIN_FRUSTUM_RADIUS
            val upperBound = if (maxRadius.isFinite()) maxOf(safeBase, maxRadius) else maxOf(safeBase, PARTICLE_DISTANCE)
            val burstRadius = if (params.followSrc) 0.0 else safeAbs(params.burstRadius).toDouble()
            val spriteHalfDiag = computeSpriteHalfDiagonal(params)
            val margin = safeBase.toDouble() + burstRadius + spriteHalfDiag
            return if (margin.isFinite()) margin.coerceAtMost(upperBound.toDouble()).toFloat() else upperBound
        }

        private fun computeSpriteHalfDiagonal(params: ParticleParams): Double {
            val maxScaleX = if (params.interpScale) {
                maxOf(safeAbs(params.startScaleX), safeAbs(params.endScaleX))
            } else {
                safeAbs(params.startScaleX)
            }.toDouble()
            val maxScaleY = if (params.interpScale) {
                maxOf(safeAbs(params.startScaleY), safeAbs(params.endScaleY))
            } else {
                safeAbs(params.startScaleY)
            }.toDouble()
            return 0.5 * sqrt(maxScaleX * maxScaleX + maxScaleY * maxScaleY)
        }

        private fun safeNonNegative(value: Float): Float = if (value.isFinite() && value > 0f) value else 0f

        private fun safeAbs(value: Float): Float = if (value.isFinite()) abs(value) else 0f

        private fun safeVec3Length(v: Vec3): Double {
            val x = if (v.x.isFinite()) v.x.toDouble() else 0.0
            val y = if (v.y.isFinite()) v.y.toDouble() else 0.0
            val z = if (v.z.isFinite()) v.z.toDouble() else 0.0
            return sqrt(x * x + y * y + z * z)
        }

        /**
         * Resolve the world-space particle wind velocity vector from an evaluated [WeatherFrame].
         *
         * Returns [Vec3.ZERO] when the frame is null, has zero wind drift, or contains non-finite
         * components so clear-weather frames allocate nothing.
         */
        fun resolveParticleWind(weatherFrame: WeatherFrame?): Vec3 {
            if (weatherFrame == null) return Vec3.ZERO
            val dx = weatherFrame.windDriftX
            val dy = weatherFrame.windDriftY
            if (!dx.isFinite() || !dy.isFinite()) return Vec3.ZERO
            if (dx == 0f && dy == 0f) return Vec3.ZERO
            return Vec3(dx, dy, 0f)
        }
    }
}
