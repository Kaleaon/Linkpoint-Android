package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_EYES_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_HEAD_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_LOWER_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_UPPER_FALLBACK
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_READY_FLEX_GEOMETRY_BYTES
import app.linkpoint.viewer.world.WorldRenderer.Companion.MAX_READY_FLEX_GEOMETRY_ENTRIES
import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.PackedFilamentMeshFace
import app.linkpoint.viewer.world.shared.ReadyPackedGeometry
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import com.google.android.filament.*
import java.util.UUID

internal fun WorldRendererSceneSyncDelegate.syncWaterPrimsImpl(
    nowMs: Long,
    activeHeight: Int = host.viewportHeight,
) {
    with(host) {
        val sample = latestEnvSample
        val eye = Vec3(camPos[0], camPos[1], camPos[2])
        if (!renderDebugFilter.showWater || renderDebugFilter.isolatedLocalId != null) {
            waterPrimSyncCache.clear()
            waterHiddenLocalIds = emptySet()
            environmentRenderer.setRegionWaterDisplacers(emptyList())
            val pixelAngle = resolveSkyPixelAngleRadians(activeHeight)
            waterPrimRenderer.sync(emptyList(), emptyList(), sample, camPos, elapsedSeconds, pixelAngle, lighting)
            return
        }
        val result = waterPrimSyncCache.reconcile(
            nowMs = nowMs,
            waterPrims = session.waterPrims.value,
            scene = session.scene,
            structuralVersion = session.scene.structuralVersion,
            meshDecodeVersion = meshes.decodeCompletionVersion,
            sculptDecodeVersion = sculpts.completionVersion,
            eepWater = sample.water,
            eye = eye,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            lodFactor = effectiveLodFactor(),
            fovDegrees = effectiveLodFovDegrees(),
            maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier,
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaver = effectiveBatterySaver,
            resolveAssetFaces = ::cpuFacesForPick,
        )
        val powerPolicy = currentPowerLoadPolicy()
        val waterPrimEffectsEnabled = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = powerPolicy.thermalThrottling,
            conserveMode = powerPolicy.conserveMode,
            effectsBudgetTier = effectsBudgetTier.toCoreQualityTier(),
            gpuOverloaded = powerPolicy.gpuOverloaded,
        )
        when (result) {
            SharedWaterPrimSyncCache.ReconcileResult.Throttled -> {
                waterPrimRenderer.setEffectsEnabled(waterPrimEffectsEnabled)
                return
            }

            is SharedWaterPrimSyncCache.ReconcileResult.Updated -> {
                val entries = ArrayList<WaterPrimRenderer.Entry>(result.waterEntries.size)
                for (planned in result.waterEntries) {
                    entries += WaterPrimRenderer.Entry(
                        plan = planned.plan,
                        geometry = planned.geometry,
                        rotation = planned.rotation,
                        walls = planned.walls,
                        underwater = planned.underwater,
                    )
                }
                waterHiddenLocalIds = result.hiddenLocalIds
                environmentRenderer.setRegionWaterDisplacers(result.displacers)
                val pixelAngle = resolveSkyPixelAngleRadians(activeHeight)
                waterPrimRenderer.sync(
                    entries = entries,
                    displacers = result.displacers,
                    sample = sample,
                    camera = camPos,
                    timeSeconds = elapsedSeconds,
                    pixelAngle = pixelAngle,
                    light = lighting,
                    effectsEnabled = waterPrimEffectsEnabled,
                )
            }
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.signatureImpl(
    o: SimObject,
    meshLod: String? = null,
    ownerKey: Long = 0L,
    attachmentPoint: Int = 0,
    animeshRootLocalId: Long = if (o.isAnimesh) o.localId else 0L,
    isJellyDolled: Boolean = false,
    sceneStore: SceneStore = host.session.scene,
): Int = with(host) {
    computeWorldObjectSignature(
        o = o,
        meshLod = meshLod,
        ownerKey = ownerKey,
        attachmentPoint = attachmentPoint,
        gpuSkinningEnabled = effectiveGpuSkinningEnabled,
        cpuSkinRequired = sceneStore === session.scene && o.localId in cpuSkinRequiredIds,
        pbrOverridesHash = sceneStore.overridesFor(o.localId)?.hashCode() ?: 0,
        animeshRootLocalId = animeshRootLocalId,
        foliageTerrainKey = if (o.isGrass) FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap) else 0L,
        isJellyDolled = isJellyDolled,
    )
}

internal fun WorldRendererSceneSyncDelegate.ensureJellyDollSilhouetteFaces(
    retainWireframeIndices: Boolean,
): List<GpuFace> = with(host) {
    DeferredSharedBufferRetirement.resolveOrUpload(
        current = jellyDollSilhouetteFaces,
        pendingRetirement = pendingRetiredJellyDollSilhouetteFaces,
        canReuse = { existing ->
            !retainWireframeIndices || existing.all { it.wireframeTriangleIndices != null }
        },
        setCurrent = { jellyDollSilhouetteFaces = it },
        upload = {
            listOf(
                Geometry.upload(
                    engine = engine,
                    f = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE,
                    retainWireframeIndices = retainWireframeIndices,
                ),
            )
        },
    )
}

internal fun WorldRendererSceneSyncDelegate.clearReadyFlexGeometryImpl() {
    with(host) {
        readyFlexGeometry.clear()
        readyFlexGeometryBytes = 0L
    }
}

private fun WorldRendererSceneSyncDelegate.retainReadyFlexGeometry(key: SharedGeometryKey.Prim, ready: ReadyPackedGeometry) {
    with(host) {
        val maxFlexBytes = minOf(MAX_READY_FLEX_GEOMETRY_BYTES, (sharedPool.maxGeometryPoolBytes / 8L).coerceAtLeast(256L * 1024L))
        if (ready.estimatedBytes > maxFlexBytes) return
        val existing = readyFlexGeometry.remove(key)
        if (existing != null) {
            readyFlexGeometryBytes = (readyFlexGeometryBytes - existing.estimatedBytes).coerceAtLeast(0L)
        }
        val it = readyFlexGeometry.entries.iterator()
        while (it.hasNext() && (readyFlexGeometry.size >= MAX_READY_FLEX_GEOMETRY_ENTRIES || readyFlexGeometryBytes + ready.estimatedBytes > maxFlexBytes)) {
            val victim = it.next().value
            readyFlexGeometryBytes = (readyFlexGeometryBytes - victim.estimatedBytes).coerceAtLeast(0L)
            it.remove()
        }
        if (readyFlexGeometry.size < MAX_READY_FLEX_GEOMETRY_ENTRIES && readyFlexGeometryBytes + ready.estimatedBytes <= maxFlexBytes) {
            readyFlexGeometry[key] = ready
            readyFlexGeometryBytes += ready.estimatedBytes
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.snapshotHeightmapForFoliage(): HeightmapSnapshot? {
    with(host) {
        val hm = session.heightmap
        val ver = hm.version
        val cached = cachedHeightmapSnapshot
        if (cached != null && cachedHeightmapSnapshotVersion == ver) return cached
        val fresh = hm.snapshotImmutable()
        cachedHeightmapSnapshot = fresh
        cachedHeightmapSnapshotVersion = ver
        return fresh
    }
}

internal fun WorldRendererSceneSyncDelegate.drainReadyGeometry(budget: AdaptiveFrameGovernor.BudgetSnapshot): BackgroundGeometryWorker.DrainResult = with(host) {
    if (geometryWorker.drainFailedRiggedMeshes().isNotEmpty()) {
        forceSync = true
    }
    geometryWorker.drainReadyWithinBudget(
        uploadTimeBudgetNs = budget.uploadTimeBudgetNs,
        maxEntries = budget.maxCreatePerSync.coerceAtLeast(1),
    ) { ready ->
        installReadyGeometry(ready)
    }
}

internal fun <F> installReadyRiggedMeshEntry(
    key: SharedGeometryKey.RiggedMesh,
    ready: ReadyPackedGeometry,
    riggedMeshCache: BoundedGpuGeometryCache<RiggedMeshCacheKey, F>,
    riggedCompactedActiveJoints: MutableMap<RiggedMeshCacheKey, IntArray>,
    riggedCompactedJointBounds: MutableMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>,
    uploadPacked: (List<PackedFilamentMeshFace>) -> List<F>,
) {
    val cacheKey = RiggedMeshCacheKey(
        assetId = key.assetId,
        lod = key.lod,
        maxBoneIndex = key.maxBoneIndex,
        maxBonesLimit = key.maxBonesLimit,
        meshLevelCompacted = ready.meshLevelCompacted,
    )
    if (riggedMeshCache[cacheKey] == null) {
        val uploaded = uploadPacked(ready.packedFaces)
        if (uploaded.isNotEmpty()) {
            riggedMeshCache[cacheKey] = uploaded
            if (ready.meshLevelCompacted) {
                ready.activeJointIndices?.let { riggedCompactedActiveJoints[cacheKey] = it }
                ready.jointBounds?.let { riggedCompactedJointBounds[cacheKey] = it }
            }
        }
    }
}

internal fun pinReadyGeometryToSharedPoolIfNeeded(
    sharedPool: SharedRenderResourcePool,
    ready: ReadyPackedGeometry,
) {
    if (!sharedPool.isBackendSwapPinned || ready.cpuFaces == null) return
    val key = ready.key
    val poolKey = if (key is SharedGeometryKey.RiggedMesh && key.meshLevelCompacted != ready.meshLevelCompacted) {
        key.copy(meshLevelCompacted = ready.meshLevelCompacted)
    } else {
        key
    }
    val _ = sharedPool.putGeometry(poolKey, ready.cpuFaces, filamentPacked = ready.packedFaces)
}

private fun WorldRendererSceneSyncDelegate.installReadyGeometry(ready: ReadyPackedGeometry) {
    with(host) {
        val key = ready.key
        pinReadyGeometryToSharedPoolIfNeeded(sharedPool, ready)
        val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
        val retainWireframe = renderDebugFilter.showWireframe
        when (key) {
            is SharedGeometryKey.Prim -> {
                if (ready.cpuFaces != null) {
                    retainReadyFlexGeometry(key, ready)
                }
                val cacheKey = PrimCacheKey(key.params, key.mirrorMask, key.detail, key.planarKey)
                if (primCache[cacheKey] == null) {
                    primCache[cacheKey] = Geometry.uploadPacked(
                        engine,
                        ready.packedFaces,
                        stagingPool,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            }

            is SharedGeometryKey.Foliage -> {
                if (foliageCache[key] == null) {
                    foliageCache[key] = Geometry.uploadPacked(
                        engine,
                        ready.packedFaces,
                        stagingPool,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            }

            is SharedGeometryKey.Sculpt -> {
                if (sculptCache[key] == null) {
                    sculptCache[key] = Geometry.uploadPacked(
                        engine,
                        ready.packedFaces,
                        stagingPool,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            }

            is SharedGeometryKey.Mesh -> {
                val cacheKey = MeshCacheKey(key.assetId, key.lod, key.mirrorMask, key.planarKey)
                if (meshCache[cacheKey] == null) {
                    meshCache[cacheKey] = Geometry.uploadPacked(
                        engine,
                        ready.packedFaces,
                        stagingPool,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            }

            is SharedGeometryKey.RiggedMesh -> {
                installReadyRiggedMeshEntry(
                    key = key,
                    ready = ready,
                    riggedMeshCache = riggedMeshCache,
                    riggedCompactedActiveJoints = riggedCompactedActiveJoints,
                    riggedCompactedJointBounds = riggedCompactedJointBounds,
                ) { packedFaces ->
                    Geometry.uploadPacked(
                        engine,
                        packedFaces,
                        stagingPool,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            }

            SharedGeometryKey.AvatarJellyDollSilhouette -> Unit
        }
    }
}

private fun WorldRendererSceneSyncDelegate.uploadFromSharedOrEnqueue(
    sharedKey: SharedGeometryKey,
    distanceSq: Float,
    localId: Long,
    enqueueOnMiss: Boolean,
    buildSpecProvider: () -> GeometryBuildSpec?,
): List<GpuFace>? {
    with(host) {
        val entry = sharedPool.getGeometry(sharedKey)
        if (entry != null) {
            val existingPacked = entry.currentFilamentPacked()
            if (existingPacked != null) {
                sharedPool.recordPackedHit()
                val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
                val uploaded = Geometry.uploadPacked(
                    engine,
                    existingPacked,
                    stagingPool,
                    retainWireframeIndices = renderDebugFilter.showWireframe,
                )
                val _ = sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                return uploaded
            }
            if (enqueueOnMiss) {
                val _ = geometryWorker.enqueue(
                    key = sharedKey,
                    spec = GeometryBuildSpec.PackOnly(entry.faces),
                    distanceSq = distanceSq,
                    localId = localId,
                    includeCpuFaces = sharedPool.isBackendSwapPinned,
                )
            }
            return null
        }
        if (!enqueueOnMiss) return null
        val spec = buildSpecProvider() ?: return null
        val _ = geometryWorker.enqueue(
            key = sharedKey,
            spec = spec,
            distanceSq = distanceSq,
            localId = localId,
            includeCpuFaces = sharedPool.isBackendSwapPinned,
        )
        return null
    }
}

internal fun WorldRendererSceneSyncDelegate.uploadCachedMeshFacesImpl(
    assetId: UUID,
    lod: String,
    mask: Int,
    scale: Vec3,
    textures: TextureEntry?,
    rawFaces: List<MeshFace>,
    distanceSq: Float = 0f,
    localId: Long = 0L,
): List<GpuFace>? {
    with(host) {
        val planarKey = PlanarUvProjector.cacheKey(textures, scale)
        val key = MeshCacheKey(assetId, lod, mask, planarKey)
        meshCache[key]?.let { return it }
        val uploaded = uploadFromSharedOrEnqueue(
            sharedKey = SharedGeometryKey.Mesh(assetId, lod, mask, planarKey),
            distanceSq = distanceSq,
            localId = localId,
            enqueueOnMiss = true,
        ) {
            GeometryBuildSpec.Mesh(
                rawFaces = rawFaces,
                mirrorMask = mask,
                scale = scale,
                textures = textures,
            )
        } ?: return null
        meshCache[key] = uploaded
        return uploaded
    }
}

internal fun WorldRendererSceneSyncDelegate.facesForInternalImpl(
    o: SimObject,
    distance: Float,
    lodOverride: String?,
    enqueueOnMiss: Boolean,
): List<GpuFace>? {
    with(host) {
        if (o.isAvatar) {
            return avatarRenderer.buildAvatarBodyFaces(
                o.localId,
                o.scale.z,
                retainWireframeIndices = renderDebugFilter.showWireframe,
            )
        }
        val distSq = distance * distance
        val lodFovDegrees = effectiveLodFovDegrees()
        val fovZoomPolicy = resolveFovZoomPolicy()
        val maxFovZoomMultiplier = fovZoomPolicy.maxZoomMultiplier
        val fallbackLodFactor = effectiveWorldLodFactor(lodFactor, 1f, deviceTier)
        if (PCode.isFoliage(o.pcode)) {
            val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
            val detailTier = MeshLod.detailFromName(lodOverride)
                ?: MeshLod.selectDetail(
                    distance = distance,
                    radius = meshRadius(o),
                    lodFactor = fallbackLodFactor,
                    fovDegrees = lodFovDegrees,
                    maxFovZoomMultiplier = maxFovZoomMultiplier,
                )
            val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
            val terrainKey = FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap)
            val sharedKey = SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
            foliageCache[sharedKey]?.let { return it }
            val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                when {
                    PCode.isTree(o.pcode) -> GeometryBuildSpec.FoliageTree(
                        speciesId = o.treeSpecies,
                        detailTier = detailTier,
                        mirrorMask = mask,
                    )

                    PCode.isGrass(o.pcode) -> GeometryBuildSpec.FoliageGrass(
                        speciesId = o.treeSpecies,
                        detailTier = detailTier,
                        mirrorMask = mask,
                        position = o.position,
                        rotation = o.rotation,
                        scale = o.scale,
                        heightmapSnapshot = if (terrainKey != 0L) snapshotHeightmapForFoliage() else null,
                    )

                    else -> null
                }
            } ?: return null
            foliageCache[sharedKey] = up
            return up
        }
        if (o.pcode != PCode.PRIM) return null
        val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
        val s = o.sculpt
        if (s != null) {
            val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
            if (s.kind != SculptKind.MESH) {
                val detailTier = MeshLod.detailFromName(lodOverride)
                    ?: MeshLod.selectDetail(
                        distance = distance,
                        radius = meshRadius(o),
                        lodFactor = fallbackLodFactor,
                        fovDegrees = lodFovDegrees,
                        maxFovZoomMultiplier = maxFovZoomMultiplier,
                    )
                val gridSize = MeshLod.sculptGridForTier(detailTier)
                val sharedKey = SharedGeometryKey.Sculpt(s.assetId, s.type, mask, gridSize, planarKey)
                sculptCache[sharedKey]?.let { return it }
                val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                    if (!sculpts.request(s.assetId)) return@uploadFromSharedOrEnqueue null
                    val image = sculpts.peek(s.assetId) ?: return@uploadFromSharedOrEnqueue null
                    GeometryBuildSpec.Sculpt(
                        image = image,
                        sculptType = s.type,
                        mirrorMask = mask,
                        gridSize = gridSize,
                        scale = o.scale,
                        textures = o.textures,
                    )
                } ?: return null
                sculptCache[sharedKey] = up
                return up
            }
            val lod = resolveWorldMeshLod(
                distance = distance,
                radius = meshRadius(o),
                lodFactor = fallbackLodFactor,
                preferredLod = lodOverride,
                fovDegrees = lodFovDegrees,
                maxFovZoomMultiplier = maxFovZoomMultiplier,
            )
            val key = MeshCacheKey(s.assetId, lod, mask, planarKey)
            meshCache[key]?.let { return it }
            val sharedKey = SharedGeometryKey.Mesh(s.assetId, lod, mask, planarKey)
            val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
                val priority = WorldMeshRequestTracker.priorityForWorldMesh(
                    distanceMeters = distance,
                    meshRadiusMeters = meshRadius(o),
                    fovDegrees = lodFovDegrees,
                    maxFovZoomMultiplier = maxFovZoomMultiplier,
                    allowForegroundPriorityBoost = fovZoomPolicy.allowForegroundPriorityBoost,
                )
                meshRequestTracker.recordRequested(o.localId, s.assetId, lod, meshes)
                val _ = meshes.request(s.assetId, preferredLod = lod, priority = priority, ownerId = o.localId)
                val decoded = meshes.peekNonBlocking(s.assetId, lod, priority = priority, ownerId = o.localId)
                    ?: return@uploadFromSharedOrEnqueue null
                GeometryBuildSpec.Mesh(
                    rawFaces = decoded.faces,
                    mirrorMask = mask,
                    scale = o.scale,
                    textures = o.textures,
                )
            } ?: return null
            meshCache[key] = up
            return up
        }
        val detailTier = MeshLod.detailFromName(lodOverride)
            ?: MeshLod.selectDetail(
                distance = distance,
                radius = meshRadius(o),
                lodFactor = fallbackLodFactor,
                fovDegrees = lodFovDegrees,
                maxFovZoomMultiplier = maxFovZoomMultiplier,
            )
        val detail = MeshLod.primDetailForTier(detailTier)
        val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
        val cacheKey = PrimCacheKey(o.params, mask, detail, planarKey)
        primCache[cacheKey]?.let { return it }
        val sharedKey = SharedGeometryKey.Prim(o.params, mask, detail, planarKey)
        val up = uploadFromSharedOrEnqueue(sharedKey, distSq, o.localId, enqueueOnMiss) {
            GeometryBuildSpec.Prim(
                params = o.params,
                mirrorMask = mask,
                detail = detail,
                scale = o.scale,
                textures = o.textures,
            )
        } ?: return null
        primCache[cacheKey] = up
        return up
    }
}

internal fun WorldRendererSceneSyncDelegate.faceAppImpl(o: SimObject, f: GpuFace): FaceAppearance? = with(host) {
    when {
        o.isAvatar -> null
        o.isFoliage -> FoliageMeshGenerator.defaultFaceAppearance(o, f.faceIndex)
        else -> o.textures?.face(f.faceIndex)
    }
}

internal fun WorldRendererSceneSyncDelegate.avatarFallbackAppearanceImpl(faceIndex: Int): FaceAppearance = with(host) {
    when (faceIndex) {
        AvatarBodyMesh.FACE_HEAD -> AVATAR_HEAD_FALLBACK
        AvatarBodyMesh.FACE_UPPER -> AVATAR_UPPER_FALLBACK
        AvatarBodyMesh.FACE_LOWER -> AVATAR_LOWER_FALLBACK
        AvatarBodyMesh.FACE_EYES -> AVATAR_EYES_FALLBACK
        else -> AVATAR_HEAD_FALLBACK
    }
}
