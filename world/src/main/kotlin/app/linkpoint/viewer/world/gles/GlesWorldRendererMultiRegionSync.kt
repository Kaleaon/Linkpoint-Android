package app.linkpoint.viewer.world.gles

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.StaticInstancingPolicy
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.MultiRegionRenderPolicy
import app.linkpoint.viewer.world.shared.RegionObjectKey
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Multi-region object and remote-avatar synchronization for [GlesWorldRenderer].
 *
 * Keeps all neighboring-region objects keyed by [RegionObjectKey] `(regionHandle, localId)`
 * separate from root-region `drawn`, with per-[app.linkpoint.core.DeviceTier] caps and disabled
 * shadow casting (`castShadows = false`).
 */
internal fun GlesWorldRenderer.syncNeighborObjects(
    nowNanos: Long,
    camVec: Vec3,
    drawDist: Float,
    filter: RenderDebugFilter,
    derenderedIds: Set<UUID>,
): Boolean {
    val region = session.region.value
    if (region == null || region.handle == 0L || filter.isolatedLocalId != null) {
        if (neighborDrawn.isNotEmpty() || neighborSceneStructuralVersions.isNotEmpty()) {
            destroyAllNeighborDrawnObjects()
            return true
        }
        return false
    }

    val caps = MultiRegionRenderPolicy.resolveCaps(
        deviceTier = deviceTier,
        budgetTier = currentBudget.tier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalThrottling = effectiveThermalThrottling,
        gpuOverloaded = framePacing.isGpuOverloaded,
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
    val activeNeighborScenes = HashMap<Long, SceneStore>(4)
    var created = 0
    var mutated = false
    val maxCreatePerSync = (currentBudget.maxCreatePerSync / 2).coerceAtLeast(2)
    val effectiveLod = effectiveWorldLodFactor(lodFactor, currentBudget.lodScaleMultiplier, deviceTier)
    val lodFovDegrees = effectiveLodFovDegrees()
    val maxFovZoomMultiplier = resolveFovZoomPolicy().maxZoomMultiplier

    for (candidate in candidates) {
        val key = candidate.key
        val o = candidate.obj
        val dist = sqrt(candidate.distSq)
        val rad = maxOf(abs(o.scale.x), abs(o.scale.y), abs(o.scale.z), 0.5f)
        val existing = neighborDrawn[key]
        val lod = if (!o.isAvatar && (o.pcode == PCode.PRIM || PCode.isFoliage(o.pcode))) {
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
        val sig = objectSignature(
            o = o,
            lod = lod,
            ownerKey = 0L,
            maxBonesSupported = 0,
            attachmentPoint = 0,
            isJellyDolled = o.isAvatar,
        )
        val needsWireframeRebuild = filter.showWireframe &&
            existing != null &&
            existing.faces.any { it.wireframeTriangleIndices == null }
        val d: GlesDrawnObject? = if (existing != null && existing.signature == sig && !needsWireframeRebuild) {
            existing
        } else if (created >= maxCreatePerSync) {
            forceSync = true
            existing
        } else {
            val built = buildDrawnObject(
                o = o,
                sig = sig,
                lod = lod,
                ownerAv = null,
                attachRoot = null,
                selfLocalId = null,
                canGpuSkin = false,
                maxBonesSupported = 0,
                forceJellyDoll = o.isAvatar,
            )
            if (built != null) {
                neighborDrawn[key] = built
                ownedDrawnGeometryTracker.onReplace(existing, built)
                if (existing != null) {
                    touchDrawnTextures(existing)
                    existing.destroy()
                }
                created++
                mutated = true
                built
            } else {
                existing
            }
        }
        if (d == null) continue
        keep += key
        activeNeighborScenes[key.regionHandle] = candidate.regionScene
        if (o.isAvatar) {
            val yawRot = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(candidate.worldRot)
            val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(o.scale.z)
            d.worldCenterPos = candidate.worldPos
            d.worldCenterRot = yawRot
            d.appliedScale = Vec3(hScale, hScale, hScale)
            updateObjectTransform(d, o, candidate.worldPos, yawRot, ownerAv = null, attachRoot = null, nowNanos = nowNanos)
        } else {
            updateObjectTransform(d, o, candidate.worldPos, candidate.worldRot, ownerAv = null, attachRoot = null, nowNanos = nowNanos)
        }
    }

    if (neighborDrawn.isNotEmpty()) {
        val it = neighborDrawn.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key !in keep) {
                val removedKey = e.key
                val removed = e.value
                it.remove()
                pendingTextureIndex.clearObject(removedKey)
                ownedDrawnGeometryTracker.onRemove(removed)
                touchDrawnTextures(removed)
                removed.destroy()
                mutated = true
            }
        }
    }
    if (syncNeighborSceneStructuralVersions(neighborSceneStructuralVersions, activeNeighborScenes)) {
        mutated = true
    }
    return mutated
}

/**
 * Reconciles [trackedVersions] against [activeScenes]'s current [SceneStore.structuralVersion].
 * Returns `true` when any active neighbor region's structural version changed (for example,
 * from a `0x4175` glTF material override or local legacy material update) or when a previously
 * tracked neighbor region was removed, so the caller invalidates `retainedDrawCache`.
 */
internal fun syncNeighborSceneStructuralVersions(
    trackedVersions: MutableMap<Long, Long>,
    activeScenes: Map<Long, SceneStore>,
): Boolean {
    var changed = false
    for ((handle, scene) in activeScenes.entries) {
        val currentVersion = scene.structuralVersion
        val prevVersion = trackedVersions.put(handle, currentVersion)
        if (prevVersion != currentVersion) {
            changed = true
        }
    }
    if (trackedVersions.size != activeScenes.size) {
        val it = trackedVersions.entries.iterator()
        while (it.hasNext()) {
            if (it.next().key !in activeScenes) {
                it.remove()
                changed = true
            }
        }
    }
    return changed
}

internal fun GlesWorldRenderer.appendNeighborDrawItems(
    tex: GlesTextureCache,
    fogEye: Vec3,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    tierPolicy: RenderTierPolicy,
    discardBoost: Int,
    maxDim: Int,
    highlightTransparent: Boolean,
    outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
): Boolean {
    if (neighborDrawn.isEmpty()) return false
    var anyPending = false
    for ((key, d) in neighborDrawn.entries) {
        val entry = session.worldRegions.get(key.regionHandle) ?: continue
        val regionScene = entry.sceneOrNull ?: continue
        val o = regionScene.get(key.localId) ?: continue
        val startIdx = outItems.size
        if (buildDrawItemsForObject(
                tex = tex,
                localId = key.localId,
                d = d,
                o = o,
                fogEye = fogEye,
                budget = budget,
                tierPolicy = tierPolicy,
                discardBoost = discardBoost,
                maxDim = maxDim,
                highlightTransparent = highlightTransparent,
                outItems = outItems,
                regionHandle = key.regionHandle,
                sourceScene = regionScene,
            )
        ) {
            anyPending = true
        }
        for (i in startIdx until outItems.size) {
            if (outItems[i].castShadows) {
                outItems[i] = outItems[i].copy(castShadows = false)
            }
        }
    }
    return anyPending
}

internal fun GlesWorldRenderer.destroyAllNeighborDrawnObjects() {
    for ((key, d) in neighborDrawn.entries) {
        pendingTextureIndex.clearObject(key)
        ownedDrawnGeometryTracker.onRemove(d)
        touchDrawnTextures(d)
        d.destroy()
    }
    neighborDrawn.clear()
    neighborSceneStructuralVersions.clear()
}
