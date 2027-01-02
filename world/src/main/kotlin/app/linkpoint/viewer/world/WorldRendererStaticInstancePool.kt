package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.core.scene.intersectsAnyProjectorInfluenceSphere
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.InstanceBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import java.util.UUID
import kotlin.math.abs

internal class CachedPreparedStaticCandidate(
    val faces: List<GpuFace>,
    val materialInstances: List<MaterialInstance>,
    val faceColors: FloatArray,
    val shaderPaths: Array<String>,
    val referencedTextures: Set<UUID>,
    val localHalfExtents: Vec3,
    val geomKind: String,
    val assetStr: String?,
    val batchKey: StaticInstanceBatchKey,
    val usesSecondaryMaterialMaps: Boolean = false,
)

internal class PendingStaticInstance(
    val candidate: SceneDrawCandidate,
    val distMeters: Float,
    val sig: Int,
    val meshLod: String?,
    val castShadows: Boolean,
    val faces: List<GpuFace>,
    val materialInstances: List<MaterialInstance>,
    val faceColors: FloatArray,
    val shaderPaths: Array<String>,
    val referencedTextures: Set<UUID>,
    val hasPreviewMip: Boolean,
    val localHalfExtents: Vec3,
    val geomKind: String,
    val assetStr: String?,
    val batchKey: StaticInstanceBatchKey,
    val reusedFromCache: Boolean = false,
    val usesSecondaryMaterialMaps: Boolean = false,
)

internal class FilamentBatchHandle(
    val entity: Int,
    val instanceBuffer: InstanceBuffer,
    val blendEntity: Int = 0,
    val blendInstanceBuffer: InstanceBuffer? = null,
    val shaderPaths: Array<String>,
    val primaryFaceIndices: IntArray,
    val boundMaterialInstances: List<MaterialInstance>,
    val ownedMaterialInstances: List<MaterialInstance>,
    var appliedBlendCastShadows: Boolean = false,
)

internal class StaticInstancePool(
    private val host: WorldRenderer,
) {
    internal val stickyPool = StickyStaticInstancePool<PendingStaticInstance, GpuFace, MaterialInstance, FilamentBatchHandle>()
    private val dirtyBatchCoordinator =
        StaticInstanceDirtyBatchCoordinator<StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>>()
    private val scratchUnionBox = Box()
    private val pendingDestroyInstanceBuffers = ArrayList<InstanceBuffer>()
    private val pendingDestroyMaterialInstances = ArrayList<MaterialInstance>()

    private fun updateScratchUnionBox(bounds: FloatArray): Box {
        scratchUnionBox.setCenter(bounds[0], bounds[1], bounds[2])
        scratchUnionBox.setHalfExtent(bounds[3], bounds[4], bounds[5])
        return scratchUnionBox
    }

    val totalInstanceCount: Int
        get() = stickyPool.totalInstanceCount

    var totalDrawCalls: Int = 0
        internal set

    var totalTriangleCount: Int = 0
        internal set

    val hasPreviewMips: Boolean
        get() = stickyPool.hasPreviewMips

    fun meshLodFor(localId: Long): String? = stickyPool.meshLodFor(localId)

    fun hasMember(localId: Long): Boolean = stickyPool.hasMember(localId)

    fun needsSpatialCellRelocation(localId: Long, pos: Vec3): Boolean = stickyPool.needsSpatialCellRelocation(localId, pos.x, pos.y, pos.z)

    fun syncBatches(
        groups: List<Pair<StaticInstanceBatchKey, List<PendingStaticInstance>>>,
        maxBatchCreations: Int = Int.MAX_VALUE,
        deferredMemberIds: MutableSet<Long>? = null,
        onRetainDeferredMember: ((Long) -> Unit)? = null,
    ): StaticInstanceBatchSyncResult {
        return with(host) {
            sceneAddBatch.clear()
            sceneRemoveBatch.clear()
            var batchIntersectsProjector = false
            val checkProjectorFrustums = !projectorShadowSceneMotionDirty && activeProjectorFrustums.isNotEmpty()

            val result = stickyPool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                deferredMemberIds = deferredMemberIds,
                onRetainDeferredMember = onRetainDeferredMember,
                localIdOf = { it.candidate.obj.localId },
                batchKeyOf = { it.batchKey },
                facesOf = { it.faces },
                materialsOf = { it.materialInstances },
                meshLodOf = { it.meshLod },
                referencedTexturesOf = { it.referencedTextures },
                hasPreviewMipOf = { it.hasPreviewMip },
                usesSecondaryMaterialMapsOf = { it.usesSecondaryMaterialMaps },
                localHalfExtentsOf = { it.localHalfExtents },
                posXOf = { it.candidate.pos.x },
                posYOf = { it.candidate.pos.y },
                posZOf = { it.candidate.pos.z },
                rotXOf = { item ->
                    val rot = if (item.candidate.obj.isAvatar) {
                        StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(item.candidate.rot)
                    } else {
                        item.candidate.rot
                    }
                    rot.x
                },
                rotYOf = { item ->
                    val rot = if (item.candidate.obj.isAvatar) {
                        StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(item.candidate.rot)
                    } else {
                        item.candidate.rot
                    }
                    rot.y
                },
                rotZOf = { item ->
                    val rot = if (item.candidate.obj.isAvatar) {
                        StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(item.candidate.rot)
                    } else {
                        item.candidate.rot
                    }
                    rot.z
                },
                rotWOf = { item ->
                    val rot = if (item.candidate.obj.isAvatar) {
                        StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(item.candidate.rot)
                    } else {
                        item.candidate.rot
                    }
                    rot.w
                },
                scaleXOf = { item ->
                    val obj = item.candidate.obj
                    if (obj.isAvatar) StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(obj.scale.z) else abs(obj.scale.x)
                },
                scaleYOf = { item ->
                    val obj = item.candidate.obj
                    if (obj.isAvatar) StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(obj.scale.z) else abs(obj.scale.y)
                },
                scaleZOf = { item ->
                    val obj = item.candidate.obj
                    if (obj.isAvatar) StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(obj.scale.z) else abs(obj.scale.z)
                },
                faceColorsOf = { it.faceColors },
                onMemberTransformOrMembershipChanged = { prevX, prevY, prevZ, prevR, hasPrev, newX, newY, newZ, newR, hasNew ->
                    if (checkProjectorFrustums && !batchIntersectsProjector) {
                        if ((hasPrev && anyProjectorFrustumIntersects(prevX, prevY, prevZ, prevR)) ||
                            (hasNew && anyProjectorFrustumIntersects(newX, newY, newZ, newR))
                        ) {
                            batchIntersectsProjector = true
                        }
                    }
                },
                buildBatch = { key, template, memberIds, transforms, memberTransformInputs, memberBoundRadii, unionBounds, referencedTextures, hasPreviewMip, activeCount ->
                    buildBatch(
                        key = key,
                        faces = template.faces,
                        materialInstances = template.materialInstances,
                        shaderPaths = template.shaderPaths,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        unionBox = updateScratchUnionBox(unionBounds),
                        meshLod = template.meshLod,
                        referencedTextures = referencedTextures,
                        hasPreviewMip = hasPreviewMip,
                        localHalfExtents = template.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, memberTransformInputs, memberBoundRadii, unionBounds, activeCount ->
                    buildBatch(
                        key = oldBatch.key,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        shaderPaths = oldBatch.handle.shaderPaths,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        unionBox = updateScratchUnionBox(unionBounds),
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { batch -> destroyBatch(batch) },
                onUploadTransforms = { existing ->
                    if (existing.transformsDirty) {
                        val count = existing.capacity
                        existing.handle.instanceBuffer.setLocalTransforms(existing.transforms, 0, count)
                        existing.handle.blendInstanceBuffer?.setLocalTransforms(existing.transforms, 0, count)
                        existing.transformsDirty = false
                        existing.boundsDirty = true
                        if (batchIntersectsProjector) {
                            projectorShadowSceneMotionDirty = true
                        }
                    }
                },
                onUploadColors = { existing ->
                    uploadBatchInstanceColors(existing)
                },
                onUpdateBounds = { existing, bounds ->
                    val transformsChanged = existing.transformsDirty
                    if (transformsChanged || existing.boundsDirty) {
                        val unionBox = updateScratchUnionBox(bounds)
                        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(
                            existing.handle.entity,
                            existing.handle.blendEntity,
                        ) { ent ->
                            val ri = rm.getInstance(ent)
                            if (ri != 0) rm.setAxisAlignedBoundingBox(ri, unionBox)
                        }
                        existing.boundsDirty = false
                    }
                },
                onFlushSceneMutations = {
                    flushPendingSceneRemoves()
                    sceneAddBatch.flush { entities -> scene.addEntities(entities) }
                },
            )

            dirtyBatchCoordinator.clearDirtyBatches()
            val transparentShadowsEnabled = WorldRenderOptimization.isTransparentShadowCastingEnabled(
                deviceTier = deviceTier,
                budgetTier = currentBudget.tier,
                batterySaverEnabled = effectiveBatterySaver,
            )
            var batchCalls = 0
            var batchTris = 0
            stickyPool.forEachBatch { batch ->
                if (batch.handle.blendEntity != 0) {
                    val desiredBlendShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                        isCompanionBlendEntity = true,
                        objectCastShadows = batch.key.castShadows,
                        transparentShadowsEnabled = transparentShadowsEnabled,
                    )
                    if (batch.handle.appliedBlendCastShadows != desiredBlendShadows) {
                        val blendInst = rm.getInstance(batch.handle.blendEntity)
                        if (blendInst != 0) {
                            rm.setCastShadows(blendInst, desiredBlendShadows)
                        }
                        batch.handle.appliedBlendCastShadows = desiredBlendShadows
                    }
                }
                val perInstanceTris = batch.faces.sumOf { it.indexCount / 3 }
                batchCalls += batch.faces.size
                batchTris += perInstanceTris * batch.activeCount
            }
            totalDrawCalls = batchCalls
            totalTriangleCount = batchTris
            return@with result
        }
    }

    fun updateMemberTransform(localId: Long, o: SimObject, pos: Vec3, rot: Quat): Boolean {
        return with(host) {
            val batch = stickyPool.memberToBatch[localId] ?: return@with false
            val idx = stickyPool.memberToIndex[localId] ?: return@with false
            val effectiveRot = if (o.isAvatar) StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(rot) else rot
            val sx: Float
            val sy: Float
            val sz: Float
            if (o.isAvatar) {
                val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
                sx = hScale
                sy = hScale
                sz = hScale
            } else {
                sx = abs(o.scale.x)
                sy = abs(o.scale.y)
                sz = abs(o.scale.z)
            }
            if (StaticInstancingPolicy.memberTransformInputMatches(
                    stored = batch.memberTransformInputs,
                    index = idx,
                    px = pos.x,
                    py = pos.y,
                    pz = pos.z,
                    rx = effectiveRot.x,
                    ry = effectiveRot.y,
                    rz = effectiveRot.z,
                    rw = effectiveRot.w,
                    sx = sx,
                    sy = sy,
                    sz = sz,
                )
            ) {
                return@with false
            }
            StaticInstancingPolicy.writeTransformInputs(
                out = batch.memberTransformInputs,
                index = idx,
                px = pos.x,
                py = pos.y,
                pz = pos.z,
                rx = effectiveRot.x,
                ry = effectiveRot.y,
                rz = effectiveRot.z,
                rw = effectiveRot.w,
                sx = sx,
                sy = sy,
                sz = sz,
            )
            val base = idx * 16
            val prevX = batch.transforms[base + 12]
            val prevY = batch.transforms[base + 13]
            val prevZ = batch.transforms[base + 14]
            val prevR = batch.memberBoundRadii[idx]
            if (!dirtyBatchCoordinator.stageMemberTransform(
                    batch = batch,
                    memberIndex = idx,
                    posX = pos.x,
                    posY = pos.y,
                    posZ = pos.z,
                    rotX = effectiveRot.x,
                    rotY = effectiveRot.y,
                    rotZ = effectiveRot.z,
                    rotW = effectiveRot.w,
                    scaleX = sx,
                    scaleY = sy,
                    scaleZ = sz,
                )
            ) {
                return@with false
            }
            val newR = batch.memberBoundRadii[idx]
            if (activeProjectorFrustums.isNotEmpty() &&
                (
                    anyProjectorFrustumIntersects(prevX, prevY, prevZ, prevR) ||
                        anyProjectorFrustumIntersects(pos.x, pos.y, pos.z, newR)
                    )
            ) {
                projectorShadowSceneMotionDirty = true
            }
            return@with true
        }
    }

    fun flushDirtyBatches() {
        with(host) {
            val _ = dirtyBatchCoordinator.flushDirtyBatches(
                onUploadTransforms = { batch ->
                    batch.handle.instanceBuffer.setLocalTransforms(batch.transforms, 0, batch.capacity)
                    batch.handle.blendInstanceBuffer?.setLocalTransforms(batch.transforms, 0, batch.capacity)
                },
                onUpdateBounds = { batch, bounds ->
                    val unionBox = updateScratchUnionBox(bounds)
                    WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                        val ri = rm.getInstance(ent)
                        if (ri != 0) rm.setAxisAlignedBoundingBox(ri, unionBox)
                    }
                },
            )
        }
    }

    fun hasTexture(textureId: UUID): Boolean {
        var found = false
        stickyPool.forEachBatch { batch ->
            if (!found && textureId in batch.referencedTextures) found = true
        }
        return found
    }

    fun hasAnyTexture(uploaded: Set<UUID>): Boolean {
        if (uploaded.isEmpty()) return false
        var found = false
        stickyPool.forEachBatch { batch ->
            if (!found && StaticInstancingPolicy.hasAnyReferencedTexture(batch.referencedTextures, uploaded)) {
                found = true
            }
        }
        return found
    }

    fun collectActiveFaces(out: MutableSet<GpuFace>) {
        stickyPool.forEachBatch { batch ->
            val _ = out.addAll(batch.faces)
        }
    }

    fun collectActiveTextures(out: MutableSet<UUID>) {
        stickyPool.forEachBatch { batch ->
            val _ = out.addAll(batch.referencedTextures)
        }
    }

    fun collectActiveMaterialInstances(out: MutableSet<Long>, renderableManager: RenderableManager) {
        stickyPool.forEachBatch { batch ->
            val templates = batch.materialInstances
            for (i in templates.indices) {
                val handle = safeMaterialNativeObject(templates[i])
                if (handle != 0L) {
                    val _ = out.add(handle)
                }
            }
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                val ri = renderableManager.getInstance(ent)
                if (ri == 0) return@forEachEntity
                val primCount = renderableManager.getPrimitiveCount(ri)
                for (i in 0 until primCount) {
                    val handle = safeMaterialNativeObject(renderableManager.getMaterialInstanceAt(ri, i))
                    if (handle != 0L) {
                        val _ = out.add(handle)
                    }
                }
            }
        }
    }

    fun collectScopedProjectorMaterialHandles(
        projectors: List<SpotProjector>,
        out: MutableSet<Long>,
    ) {
        stickyPool.forEachBatch { batch ->
            val count = batch.memberIds.size
            var intersects = false
            for (i in 0 until count) {
                if (batch.memberIds[i] == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
                val base = i * 16
                if (intersectsAnyProjectorInfluenceSphere(
                        projectors = projectors,
                        cx = batch.transforms[base + 12],
                        cy = batch.transforms[base + 13],
                        cz = batch.transforms[base + 14],
                        radius = batch.memberBoundRadii[i],
                    )
                ) {
                    intersects = true
                    break
                }
            }
            if (intersects) {
                val mats = batch.handle.boundMaterialInstances
                for (i in mats.indices) {
                    val handle = safeMaterialNativeObject(mats[i])
                    if (handle != 0L) {
                        val _ = out.add(handle)
                    }
                }
            }
        }
    }

    fun invalidateSecondaryMaterialBatches() {
        with(host) {
            dirtyBatchCoordinator.removeDirtyBatchesWhere { it.usesSecondaryMaterialMaps }
            sceneRemoveBatch.clear()
            val removedBatches = stickyPool.removeBatchesWhere(
                predicate = { it.usesSecondaryMaterialMaps },
                destroyHandle = { batch -> destroyBatch(batch) },
            )
            if (removedBatches > 0) {
                flushPendingSceneRemoves()
                var batchCalls = 0
                var batchTris = 0
                stickyPool.forEachBatch { batch ->
                    val perInstanceTris = batch.faces.sumOf { it.indexCount / 3 }
                    batchCalls += batch.faces.size
                    batchTris += perInstanceTris * batch.activeCount
                }
                totalDrawCalls = batchCalls
                totalTriangleCount = batchTris
            }
            val _ = preparedStaticCandidateCache.removeWhere { it.usesSecondaryMaterialMaps }
        }
    }

    fun destroyAll() {
        with(host) {
            dirtyBatchCoordinator.clearDirtyBatches()
            sceneRemoveBatch.clear()
            stickyPool.clearAll { batch ->
                destroyBatch(batch)
            }
            flushPendingSceneRemoves()
            totalDrawCalls = 0
            totalTriangleCount = 0
            preparedStaticCandidateCache.clear()
        }
    }

    private fun buildBatch(
        key: StaticInstanceBatchKey,
        faces: List<GpuFace>,
        materialInstances: List<MaterialInstance>,
        shaderPaths: Array<String>,
        memberIds: LongArray,
        transforms: FloatArray,
        memberTransformInputs: FloatArray,
        memberBoundRadii: FloatArray,
        unionBox: Box,
        meshLod: String?,
        referencedTextures: MutableSet<UUID>,
        hasPreviewMip: Boolean,
        localHalfExtents: Vec3,
        activeCount: Int,
    ): StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle> {
        return with(host) {
            val count = memberIds.size
            val splitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
                shaderPaths = shaderPaths,
                isMirror = false,
                hud = false,
            )
            val boundMaterialInstances = ArrayList<MaterialInstance>(faces.size)
            val ownedMaterialInstances = ArrayList<MaterialInstance>()
            for (faceIdx in faces.indices) {
                val templateMi = materialInstances[faceIdx]
                val shaderPath = shaderPaths[faceIdx]
                val boundMi = if (StaticInstancingPolicy.supportsPerInstanceTint(shaderPath) &&
                    safeMaterialNativeObject(templateMi) != 0L &&
                    templateMi.material.hasParameter("uInstanceColors")
                ) {
                    materials.duplicateStaticBatchInstance(
                        template = templateMi,
                        isLit = shaderPath.startsWith("prim_lit"),
                    ).also { dup ->
                        val _ = ownedMaterialInstances.add(dup)
                    }
                } else {
                    templateMi
                }
                val _ = boundMaterialInstances.add(boundMi)
            }
            val instanceBuffer = InstanceBuffer.Builder(count)
                .localTransforms(transforms)
                .build(engine)
            val entity = EntityManager.get().create()
            tm.create(entity)
            val wireframe = renderDebugFilter.showWireframe
            val b = RenderableManager.Builder(splitPlan.primaryFaceIndices.size)
            val assignPrimaryBlendOrder = !splitPlan.isMixed &&
                splitPlan.primaryPriority == FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES &&
                splitPlan.primaryFaceIndices.size >= 2
            for ((primIdx, faceIdx) in splitPlan.primaryFaceIndices.withIndex()) {
                val f = faces[faceIdx]
                bindFaceGeometry(b, primIdx, f, wireframe)
                b.material(primIdx, boundMaterialInstances[faceIdx])
                if (assignPrimaryBlendOrder) {
                    b.blendOrder(primIdx, primIdx.coerceAtMost(WorldRenderOptimization.DynamicBlendOrder.MAX_BLEND_ORDER))
                }
            }
            b.instances(count, instanceBuffer)
                .boundingBox(unionBox)
                .priority(splitPlan.primaryPriority)
                .culling(true)
                .castShadows(key.castShadows)
                .receiveShadows(shadowsSupported)
            splitPlan.primaryWaterLayerMaskValues?.let { layerValues ->
                b.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
            }
            b.build(engine, entity)
            sceneAddBatch.add(entity)

            var blendEntity = 0
            var blendInstanceBuffer: InstanceBuffer? = null
            var appliedBlendCastShadows = false
            if (splitPlan.isMixed) {
                val transparentShadowsEnabled = WorldRenderOptimization.isTransparentShadowCastingEnabled(
                    deviceTier = deviceTier,
                    budgetTier = currentBudget.tier,
                    batterySaverEnabled = effectiveBatterySaver,
                )
                appliedBlendCastShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                    isCompanionBlendEntity = true,
                    objectCastShadows = key.castShadows,
                    transparentShadowsEnabled = transparentShadowsEnabled,
                )
                val bBuf = InstanceBuffer.Builder(count)
                    .localTransforms(transforms)
                    .build(engine)
                val bEnt = EntityManager.get().create()
                tm.create(bEnt)
                val bb = RenderableManager.Builder(splitPlan.blendFaceIndices.size)
                val assignCompanionBlendOrder = splitPlan.blendFaceIndices.size >= 2
                for ((primIdx, faceIdx) in splitPlan.blendFaceIndices.withIndex()) {
                    val f = faces[faceIdx]
                    bindFaceGeometry(bb, primIdx, f, wireframe)
                    bb.material(primIdx, boundMaterialInstances[faceIdx])
                    if (assignCompanionBlendOrder) {
                        bb.blendOrder(primIdx, primIdx.coerceAtMost(WorldRenderOptimization.DynamicBlendOrder.MAX_BLEND_ORDER))
                    }
                }
                bb.instances(count, bBuf)
                    .boundingBox(unionBox)
                    .priority(splitPlan.blendPriority ?: FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(true)
                    .castShadows(appliedBlendCastShadows)
                    .receiveShadows(shadowsSupported)
                splitPlan.blendWaterLayerMaskValues?.let { layerValues ->
                    bb.layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, layerValues)
                }
                bb.build(engine, bEnt)
                sceneAddBatch.add(bEnt)
                blendEntity = bEnt
                blendInstanceBuffer = bBuf
            }
            return@with StickyStaticInstanceBatch(
                key = key,
                handle = FilamentBatchHandle(
                    entity = entity,
                    instanceBuffer = instanceBuffer,
                    blendEntity = blendEntity,
                    blendInstanceBuffer = blendInstanceBuffer,
                    shaderPaths = shaderPaths,
                    primaryFaceIndices = splitPlan.primaryFaceIndices,
                    boundMaterialInstances = boundMaterialInstances,
                    ownedMaterialInstances = ownedMaterialInstances,
                    appliedBlendCastShadows = appliedBlendCastShadows,
                ),
                faces = faces,
                materialInstances = materialInstances,
                memberIds = memberIds,
                transforms = transforms,
                memberTransformInputs = memberTransformInputs,
                memberBoundRadii = memberBoundRadii,
                meshLod = meshLod,
                referencedTextures = referencedTextures,
                hasPreviewMip = hasPreviewMip,
                localHalfExtents = localHalfExtents,
                activeCount = activeCount,
            )
        }
    }

    private fun uploadBatchInstanceColors(
        batch: StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>,
    ) {
        val count = batch.capacity
        val boundMats = batch.handle.boundMaterialInstances
        val shaderPaths = batch.handle.shaderPaths
        for (faceIdx in boundMats.indices) {
            if (!StaticInstancingPolicy.supportsPerInstanceTint(shaderPaths[faceIdx])) continue
            val mi = boundMats[faceIdx]
            if (safeMaterialNativeObject(mi) == 0L) continue
            if (!mi.material.hasParameter("uInstanceColors")) continue
            mi.setParameter(
                "uInstanceColors",
                MaterialInstance.FloatElement.FLOAT4,
                batch.instanceColors,
                faceIdx * count * 4,
                count,
            )
        }
    }

    private fun destroyBatch(batch: StickyStaticInstanceBatch<GpuFace, MaterialInstance, FilamentBatchHandle>) {
        with(host) {
            for (id in batch.referencedTextures) {
                gpuTextures.touch(id)
            }
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(batch.handle.entity, batch.handle.blendEntity) { ent ->
                sceneAddBatch.removeIfPresent(ent)
                sceneRemoveBatch.add(ent)
            }
            batch.handle.blendInstanceBuffer?.let { val _ = pendingDestroyInstanceBuffers.add(it) }
            val _ = pendingDestroyInstanceBuffers.add(batch.handle.instanceBuffer)
            val ownedMats = batch.handle.ownedMaterialInstances
            for (i in ownedMats.indices) {
                val mi = ownedMats[i]
                materials.unregisterStaticBatchInstance(mi)
                val _ = pendingDestroyMaterialInstances.add(mi)
            }
        }
    }

    private fun flushPendingSceneRemoves() {
        with(host) {
            sceneRemoveBatch.flushRemoveAndDestroy(
                removeBatch = { entities -> scene.removeEntities(entities) },
                destroyEntity = { ent ->
                    engine.destroyEntity(ent)
                    EntityManager.get().destroy(ent)
                },
            )
            for (i in pendingDestroyInstanceBuffers.indices) {
                engine.destroyInstanceBuffer(pendingDestroyInstanceBuffers[i])
            }
            pendingDestroyInstanceBuffers.clear()
            for (i in pendingDestroyMaterialInstances.indices) {
                val mi = pendingDestroyMaterialInstances[i]
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            pendingDestroyMaterialInstances.clear()
        }
    }
}
