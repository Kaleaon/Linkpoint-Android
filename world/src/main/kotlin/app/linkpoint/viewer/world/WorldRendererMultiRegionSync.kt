package app.linkpoint.viewer.world

import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.MultiRegionRenderPolicy
import app.linkpoint.viewer.world.shared.RegionObjectKey
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Multi-region terrain and object/avatar synchronization for the Filament [WorldRenderer].
 *
 * Keeps all neighbor region rendering strictly isolated from root-region single-region invariants
 * (local avatar attachments, HUDs, RLVa, terrain sculpting, and root-region picking):
 * - Neighbor terrain meshes are rendered via per-region [TerrainRenderer] instances keyed by
 *   64-bit region handle with 8-neighbor border stitching, distance-gated LOD, and disabled shadow
 *   casting (`shadowRadiusMeters = 0f`).
 * - Neighbor objects and remote avatars are keyed by [RegionObjectKey] `(regionHandle, localId)`
 *   with per-[app.linkpoint.core.DeviceTier] caps and disabled shadow casting (`castShadows = false`).
 */
internal fun WorldRendererSceneSyncDelegate.syncMultiRegionTerrain(
    region: RegionInfo,
    nowNanos: Long,
    maxTerrainChunksPerFrame: Int,
    terrainShadowRadiusMeters: Float,
    terrainPbrEnabled: Boolean,
) {
    with(host) {
        val effectiveDrawDist = effectiveDrawDistanceMeters()
        val effectiveLod = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
        val visibleNeighbors = session.worldRegions.neighborEntries(excludeHandle = region.handle)
        val regionSnapshots = TerrainEdgeStitcher.buildRegionSnapshots(
            rootHandle = region.handle,
            rootRegion = region,
            rootHeightmap = session.heightmap,
            neighbors = visibleNeighbors,
        )
        val rootNeighbors = TerrainEdgeStitcher.resolveAdjacentHeights(
            targetHandle = region.handle,
            targetSizeX = region.regionSizeX,
            targetSizeY = region.regionSizeY,
            candidates = regionSnapshots,
        )
        val rootScaleX = (region.regionSizeX.coerceAtLeast(256f)) / 256f
        val rootScaleY = (region.regionSizeY.coerceAtLeast(256f)) / 256f

        val terrainUpdate = terrain.update(
            h = session.heightmap,
            info = region.terrain,
            gridX = region.gridX,
            gridY = region.gridY,
            nowNanos = nowNanos,
            camX = camPos[0],
            camY = camPos[1],
            camZ = camPos[2],
            effectiveLodFactor = effectiveLod,
            budgetTier = currentBudget.tier,
            maxChunksPerFrame = maxTerrainChunksPerFrame,
            shadowRadiusMeters = terrainShadowRadiusMeters,
            offsetX = 0f,
            offsetY = 0f,
            scaleX = rootScaleX,
            scaleY = rootScaleY,
            neighbors = rootNeighbors,
        )
        if (terrainUpdate.shadowDirty) {
            projectorShadowSceneMotionDirty = true
        }
        val textureCap = session.capabilities.value["GetTexture"]
        terrain.updateDetail(
            region.terrain,
            textureCapabilityUrl = textureCap,
            pbrEnabled = terrainPbrEnabled,
            nowNanos = nowNanos,
            rlvaCameraTextureOverride = rlvaCameraTextureOverride,
        )

        val powerPolicy = currentPowerLoadPolicy()
        val caps = MultiRegionRenderPolicy.resolveCaps(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = powerPolicy.thermalThrottling,
            gpuOverloaded = powerPolicy.gpuOverloaded,
            memoryTrimSuppressed = neighborTrimCooldown.isSuppressed(nowNanos),
        )
        val activeNeighborHandles = HashSet<Long>(8)
        val neighborChunkBudget = (maxTerrainChunksPerFrame / 2).coerceAtLeast(1)

        for (entry in visibleNeighbors) {
            if (activeNeighborHandles.size >= caps.maxNeighborRegions) break
            val entryHeightmap = entry.heightmapOrNull ?: continue
            if (entryHeightmap.patchCount == 0) continue
            val offset = RegionWorldStore.computeOffsetMeters(region.handle, entry.handle)
            if (!MultiRegionRenderPolicy.isNeighborRegionWithinDrawDistance(
                    offsetX = offset.dx,
                    offsetY = offset.dy,
                    sizeX = entry.regionSizeX,
                    sizeY = entry.regionSizeY,
                    camX = camPos[0],
                    camY = camPos[1],
                    drawDistanceMeters = effectiveDrawDist,
                )
            ) {
                continue
            }
            activeNeighborHandles += entry.handle
            val neighborRenderer = terrainCoordinator.getOrCreateNeighbor(entry.handle) {
                createTerrainRenderer()
            }
            val stitchedNeighbors = TerrainEdgeStitcher.resolveAdjacentHeights(
                targetHandle = entry.handle,
                targetSizeX = entry.regionSizeX,
                targetSizeY = entry.regionSizeY,
                candidates = regionSnapshots,
            )
            val nScaleX = (entry.regionSizeX.coerceAtLeast(256f)) / 256f
            val nScaleY = (entry.regionSizeY.coerceAtLeast(256f)) / 256f
            val _ = neighborRenderer.update(
                h = entryHeightmap,
                info = entry.terrainInfo,
                gridX = entry.gridX,
                gridY = entry.gridY,
                nowNanos = nowNanos,
                camX = camPos[0],
                camY = camPos[1],
                camZ = camPos[2],
                effectiveLodFactor = effectiveLod,
                budgetTier = currentBudget.tier,
                minStep = TerrainLodPolicy.STEP_MEDIUM,
                maxChunksPerFrame = neighborChunkBudget,
                shadowRadiusMeters = 0f,
                offsetX = offset.dx,
                offsetY = offset.dy,
                scaleX = nScaleX,
                scaleY = nScaleY,
                neighbors = stitchedNeighbors,
            )
            neighborRenderer.updateDetail(
                entry.terrainInfo,
                textureCapabilityUrl = textureCap,
                pbrEnabled = false,
                nowNanos = nowNanos,
                rlvaCameraTextureOverride = rlvaCameraTextureOverride,
            )
        }

        // Destroy neighbor terrain renderers that departed or moved out of draw distance.
        terrainCoordinator.retainNeighbors(activeNeighborHandles)
    }
}

internal fun WorldRendererSceneSyncDelegate.syncNeighborObjects(
    nowNanos: Long,
    camVec: Vec3,
    drawDist: Float,
    filter: RenderDebugFilter,
    derenderedIds: Set<UUID>,
) {
    with(host) {
        val region = session.region.value
        val isolated = filter.isolatedLocalId != null
        val isMouselook = cameraRig.mode == CameraMode.MOUSELOOK
        if (region == null || region.handle == 0L || isolated) {
            if (neighborDrawn.isNotEmpty()) {
                destroyAllNeighborObjects()
            }
            return
        }

        val powerPolicy = currentPowerLoadPolicy()
        val caps = MultiRegionRenderPolicy.resolveCaps(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = powerPolicy.thermalThrottling,
            gpuOverloaded = powerPolicy.gpuOverloaded,
            memoryTrimSuppressed = neighborTrimCooldown.isSuppressed(nowNanos),
        )
        val candidates = MultiRegionRenderPolicy.collectVisibleNeighborCandidates(
            rootHandle = region.handle,
            worldRegions = session.worldRegions,
            camX = camVec.x,
            camY = camVec.y,
            camZ = camVec.z,
            drawDistanceMeters = drawDist,
            culler = frustumCuller,
            selfAvatarId = session.selfId,
            derenderedIds = derenderedIds,
            caps = caps,
            nowNanos = nowNanos,
        )

        val keep = HashSet<RegionObjectKey>(candidates.size * 2)
        var created = 0
        val maxCreatePerSync = (currentBudget.maxCreatePerSync / 2).coerceAtLeast(2)
        val wireframeForSync = filter.showWireframe
        val effectiveLod = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
        val lodFovDegrees = effectiveLodFovDegrees()
        val maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier

        for (candidate in candidates) {
            val key = candidate.key
            val o = candidate.obj
            val dist = sqrt(candidate.distSq)
            val rad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
            val existing = neighborDrawn[key]
            val meshLod = if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
                MeshLod.selectLodName(
                    dist,
                    rad,
                    effectiveLod,
                    currentLod = existing?.meshLod,
                    fovDegrees = lodFovDegrees,
                    maxFovZoomMultiplier = maxFovZoomMultiplier,
                )
            } else {
                null
            }
            val sig = signature(o, meshLod, ownerKey = 0L, isJellyDolled = o.isAvatar, sceneStore = candidate.regionScene)
            val d: Drawn? = if (existing != null && existing.signature == sig) {
                existing
            } else if (created >= maxCreatePerSync) {
                forceSync = true
                existing
            } else {
                val built: Drawn? = if (o.isAvatar) {
                    val silhouetteFaces = ensureJellyDollSilhouetteFaces(wireframeForSync)
                    buildDrawn(
                        o = o,
                        sig = sig,
                        faces = silhouetteFaces,
                        ownsFaces = false,
                        ownedFaces = null,
                        ownerAvatarLocalId = null,
                        isGpuSkinned = false,
                        boneCount = 0,
                        activeJointIndices = null,
                        castShadows = false,
                        isSelfAvatar = false,
                        geometryKind = "NeighborAvatar",
                        pendingSceneAdditions = sceneAddBatch,
                        morphTargetBuffer = null,
                        isJellyDolled = true,
                        sceneStore = candidate.regionScene,
                    )
                } else {
                    val faces = facesFor(o, dist, lodOverride = meshLod)
                    if (faces == null) {
                        null
                    } else {
                        val metadata = resolveNeighborNonAvatarGeometryMetadata(o)
                        buildDrawn(
                            o = o,
                            sig = sig,
                            faces = faces,
                            castShadows = false,
                            meshAssetId = metadata.meshAssetId,
                            meshLod = meshLod,
                            geometryKind = metadata.geometryKind,
                            pendingSceneAdditions = sceneAddBatch,
                            sceneStore = candidate.regionScene,
                        )
                    }
                }
                if (built != null) {
                    val oldBytes = existing?.ownedGeometryBytes ?: 0L
                    if (existing != null) {
                        textureDependencyIndex.clearObject(key)
                        destroyDrawn(existing)
                    }
                    neighborDrawn[key] = built
                    ownedDrawnGeometryTracker.onReplace(oldBytes, built.ownedGeometryBytes)
                    created++
                    built
                } else {
                    existing
                }
            }
            if (d == null) continue
            keep += key
            if (!o.isAvatar) {
                refreshTextures(d, o, distMeters = dist, sceneStore = candidate.regionScene, regionHandle = key.regionHandle)
            }
            if (o.isAvatar) {
                val yawRot = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(candidate.worldRot)
                val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
                applyTransformAndMarkProjectorShadow(
                    d,
                    candidate.worldPos.x,
                    candidate.worldPos.y,
                    candidate.worldPos.z,
                    yawRot.x,
                    yawRot.y,
                    yawRot.z,
                    yawRot.w,
                    hScale,
                    hScale,
                    hScale,
                    isAvatar = true,
                    isAvatarOrAnimeshBounds = true,
                )
            } else {
                applyTransformAndMarkProjectorShadow(
                    d,
                    candidate.worldPos.x,
                    candidate.worldPos.y,
                    candidate.worldPos.z,
                    candidate.worldRot.x,
                    candidate.worldRot.y,
                    candidate.worldRot.z,
                    candidate.worldRot.w,
                    abs(o.scale.x),
                    abs(o.scale.y),
                    abs(o.scale.z),
                    isAvatar = false,
                )
            }
        }

        // Remove stale neighbor objects that left view, exceeded caps, or belong to disabled regions.
        if (neighborDrawn.isNotEmpty()) {
            val it = neighborDrawn.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key !in keep) {
                    val evicted = e.value
                    it.remove()
                    textureDependencyIndex.clearObject(e.key)
                    ownedDrawnGeometryTracker.onRemove(evicted.ownedGeometryBytes)
                    destroyDrawn(evicted)
                }
            }
        }
        // Keep mouselook variable referenced for future camera-near neighbor fading if needed.
        if (isMouselook && neighborDrawn.isEmpty()) return
    }
}

internal fun WorldRendererSceneSyncDelegate.refreshNeighborDrawnTexturesForUploads(uploaded: Set<UUID>) {
    if (uploaded.isEmpty()) return
    with(host) {
        if (neighborDrawn.isEmpty()) return
        val _ = textureDependencyIndex.forEachAffectedNeighborObject(
            uploadedIds = uploaded,
            scratchKeys = scratchAffectedTextureKeys,
        ) { key ->
            val d = neighborDrawn[key] ?: return@forEachAffectedNeighborObject
            val entry = session.worldRegions.get(key.regionHandle) ?: return@forEachAffectedNeighborObject
            val regionScene = entry.sceneOrNull ?: return@forEachAffectedNeighborObject
            val o = regionScene.get(key.localId) ?: return@forEachAffectedNeighborObject
            if (!o.isAvatar) {
                refreshTextures(d, o, sceneStore = regionScene, regionHandle = key.regionHandle)
            }
        }
    }
}

internal fun WorldRenderer.destroyAllNeighborObjects() {
    for ((key, d) in neighborDrawn) {
        textureDependencyIndex.clearObject(key)
        ownedDrawnGeometryTracker.onRemove(d.ownedGeometryBytes)
        destroyDrawn(d)
    }
    neighborDrawn.clear()
}

internal fun WorldRenderer.destroyAllNeighborTerrains() {
    terrainCoordinator.destroyAllNeighbors()
}

internal fun WorldRenderer.clearNeighborRenderablesCpuOnly() {
    for (key in neighborDrawn.keys) {
        textureDependencyIndex.clearObject(key)
    }
    neighborDrawn.clear()
    terrainCoordinator.clearNeighborsCpuOnly()
}

internal data class NeighborGeometryMetadata(
    val geometryKind: String,
    val meshAssetId: String?,
)

internal fun resolveNeighborNonAvatarGeometryMetadata(o: SimObject): NeighborGeometryMetadata {
    if (PCode.isFoliage(o.pcode)) {
        return NeighborGeometryMetadata(geometryKind = "Foliage", meshAssetId = null)
    }
    val sculpt = o.sculpt
    if (sculpt != null) {
        val kind = if (sculpt.kind == SculptKind.MESH) "LLMesh" else "Sculpt"
        return NeighborGeometryMetadata(
            geometryKind = kind,
            meshAssetId = sculpt.assetId.toString(),
        )
    }
    return NeighborGeometryMetadata(geometryKind = "Prim", meshAssetId = null)
}
