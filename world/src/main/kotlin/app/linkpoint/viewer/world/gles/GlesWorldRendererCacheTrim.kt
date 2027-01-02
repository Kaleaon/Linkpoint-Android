package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.isParcelOverlayActive
import app.linkpoint.viewer.world.resizeAndSweepGpuGeometryCaches
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import app.linkpoint.viewer.world.trimParcelOverlayResources
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

internal fun GlesWorldRenderer.drainPendingTrimWhenStopped() {
    runGlesStoppedTrimDrain(
        destroyed = destroyed,
        isPending = pendingTrim.isPending,
        glInitialized = glInitialized,
        consumePendingTier = { val _ = pendingTrim.consumeTier() },
        makeCurrentOffscreenStatus = { glContext.makeCurrentOffscreenStatus() },
        drainTrim = { drainPendingTrim(fromStoppedHandler = true) },
        finishGl = { GLES20.glFinish() },
        onContextLost = ::handleContextLost,
    )
}

internal fun GlesWorldRenderer.clearRetainedDrawCacheAndScratch() {
    retainedDrawCache.clear()
    pendingTextureIndex.clear()
    if (!isBuildingDrawItems && !isRebuildingObjectDrawItems) {
        scratchDrawItems.clear()
        scratchObjectDrawItems.clear()
        scratchAffectedObjectIds.clear()
    }
}

internal fun GlesWorldRenderer.drainPendingTrim(
    fromStoppedHandler: Boolean = false,
    nowNanos: Long = System.nanoTime(),
) {
    if (destroyed) return
    val trimTier = pendingTrim.consumeTier() ?: return
    runGlesMemoryTrim(
        tier = trimTier,
        protectActiveFrame = !fromStoppedHandler && started,
        evictNeighbors = {
            destroyAllNeighborDrawnObjects()
            envPasses?.destroyNeighborTerrains()
            neighborTrimCooldown.activate(nowNanos)
        },
        clearRetainedDrawCache = ::clearRetainedDrawCacheAndScratch,
        trimTextures = { tier, protect -> textures?.trimMemory(tier, protectActiveFrame = protect) },
        trimAndSweepGeometry = { aggressive ->
            downgradeRemoteMorphedAvatarBodiesOnTrim()
            val activeBuffers = collectActiveMeshBuffers()
            primCache.trim(aggressive, activeBuffers)
            foliageCache.trim(aggressive, activeBuffers)
            meshCache.trim(aggressive, activeBuffers)
            riggedMeshCache.trim(aggressive, activeBuffers)
            sculptCache.trim(aggressive, activeBuffers)
            primCache.sweepPending(activeBuffers) { it.destroy() }
            foliageCache.sweepPending(activeBuffers) { it.destroy() }
            meshCache.sweepPending(activeBuffers) { it.destroy() }
            riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
            sculptCache.sweepPending(activeBuffers) { it.destroy() }
            val _ = sweepRetiredJellyDollSilhouetteBuffers(activeBuffers)
            if (!renderDebugFilter.showWireframe) {
                evictWireframeBuffersAndIndices(activeBuffers)
            }
            if (aggressive || !renderDebugFilter.showPhysicsShapes) {
                physicsOverlayRenderer.clearGpuResources()
            }
            if (aggressive || arrayGhostPreview == null) {
                arrayGhostOverlayRenderer.clearGpuResources()
            }
            if (aggressive || sitTargetGhostPreview == null) {
                sitTargetGhostOverlayRenderer.clearGpuResources()
            }
            if (aggressive || parcelHighlightedLocalIds.isEmpty()) {
                parcelHighlightOverlayRenderer.clearGpuResources()
            }
            if (aggressive || !renderDebugFilter.hasActiveRenderMetadataGeometry) {
                renderMetadataOverlayRenderer.clearGpuResources()
            }
            val parcelOverlayActive = isParcelOverlayActive(
                showPropertyLines = showPropertyLines,
                showLandOwners = showLandOwners,
                banLineMode = banLineMode,
                filter = renderDebugFilter,
            )
            val _ = trimParcelOverlayResources(
                tier = trimTier,
                fromStoppedHandler = fromStoppedHandler,
                parcelOverlayActive = parcelOverlayActive,
                clearOverlay = { parcelOverlayRenderer.clearGpuResources() },
            )
        },
        releaseParticleBuffers = { envPasses?.releaseParticleBuffers() },
        releaseWeatherBuffers = { envPasses?.releaseWeatherBuffers() },
        releaseTerrainStagingBuffers = { envPasses?.trimTerrainMemory(trimTier) },
        releaseGeometryScratchBuffers = { GlesGeometryBuilder.releaseScratchBuffers() },
        onScratchLifecycleTrim = scratchLifecycleCoordinator::onMemoryTrim,
        clearSculptFaceCache = { pickingSupport.clearSculptFaceCache() },
        releasePostTargets = ::releaseOffscreenPostTargets,
        releaseShadowTargets = { envPasses?.releaseShadowTargets() },
        trimSkyIbl = { aggressive -> skyIblManager?.trimMemory(aggressive) },
        trimSplitSpecular = { aggressive ->
            splitSpecularGpuCache.trimMemory(aggressive)
            splitClearcoatGpuCache.trimMemory(aggressive)
            splitSheenGpuCache.trimMemory(aggressive)
            diffuseTransmissionGpuCache.trimMemory(aggressive)
        },
        trimSplitTransmissionThickness = { aggressive -> splitTransmissionThicknessGpuCache.trimMemory(aggressive) },
        refreshGpuMemoryStats = ::refreshGpuMemoryStatsAfterTrim,
    )
    refreshStatsAfterTrim()
}

internal fun GlesWorldRenderer.downgradeRemoteMorphedAvatarBodiesOnTrim() {
    val isEs3 = useEs3Pipeline
    val maxBonesSupported = shaders?.maxBonesForRiggedMesh() ?: lastAppliedMaxBonesSupported
    if (maxBonesSupported <= 0) return
    val downgraded = SplitAvatarBodyOwnership.downgradeRemoteMorphedAvatars(
        drawn = drawn,
        isEligibleForDowngrade = { d ->
            !d.isSelfAvatar &&
                d.isGpuSkinned &&
                d.hasOwnedFaces &&
                d.geometryKind == "AvatarBody"
        },
        downgradeEntry = { localId, current ->
            val maxBoneIdx = (current.boneCount - 1).coerceAtLeast(0)
            val cacheKey = GlesRiggedMeshCacheKey(
                assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                maxBoneIndex = maxBoneIdx,
                maxBonesLimit = maxBonesSupported,
                isEs3 = isEs3,
            )
            val sharedNeutralBufs = riggedMeshCache[cacheKey] ?: return@downgradeRemoteMorphedAvatars false
            val sharedActiveJoints = if (current.faceActiveJoints != null) {
                riggedCompactedActiveJoints[cacheKey]?.takeIf { it.size == sharedNeutralBufs.size }
                    ?: return@downgradeRemoteMorphedAvatars false
            } else {
                null
            }
            val sharedBoneCounts = sharedActiveJoints?.let { joints ->
                IntArray(sharedNeutralBufs.size) { idx -> joints[idx]?.size ?: 0 }
            }
            val _ = avatarTracker.resetRemoteVertexMorphToNeutral(localId)
            val syncedMorphRevision = avatarTracker.stateFor(localId)?.vertexMorphRevision ?: 0L
            val replacement = GlesDrawnObject(
                localId = current.localId,
                signature = current.signature,
                faces = sharedNeutralBufs,
                apps = current.apps,
                ownsFaces = false,
                ownedFaces = null,
                ownerAvatarLocalId = current.ownerAvatarLocalId,
                jointBounds = current.jointBounds,
                isGpuSkinned = sharedNeutralBufs.any { it.isRigged },
                boneCount = sharedBoneCounts?.maxOrNull() ?: current.boneCount,
                faceActiveJoints = sharedActiveJoints,
                faceBoneCounts = sharedBoneCounts,
                isSelfAvatar = false,
                geometryKind = current.geometryKind,
                localHalfExtents = current.localHalfExtents,
            ).apply {
                current.tx.copyInto(tx)
                worldCenterPos = current.worldCenterPos
                worldCenterRot = current.worldCenterRot
                appliedScale = current.appliedScale
                worldHalfExtents = current.worldHalfExtents
                appliedPoseRevision = current.appliedPoseRevision
                appliedVertexMorphRevision = syncedMorphRevision
                appliedVertexMorphs = ClassicVertexMorphWeights.NEUTRAL
                appliedJellyDoll = current.appliedJellyDoll
                boneScratch = current.boneScratch
                fullBoneScratch = current.fullBoneScratch
                faceBoneScratch = current.faceBoneScratch
                hasTransparentFace = current.hasTransparentFace
                val copyCount = minOf(faces.size, current.faces.size)
                for (i in 0 until copyCount) {
                    appliedShaderPath[i] = current.appliedShaderPath[i]
                    appliedHidden[i] = current.appliedHidden[i]
                    appliedIsBom[i] = current.appliedIsBom[i]
                    appliedFaceAlpha[i] = current.appliedFaceAlpha[i]
                    appliedTextureIds[i] = current.appliedTextureIds[i]
                    appliedNormalIds[i] = current.appliedNormalIds[i]
                    appliedMrIds[i] = current.appliedMrIds[i]
                    appliedEmissiveIds[i] = current.appliedEmissiveIds[i]
                    appliedOcclusionIds[i] = current.appliedOcclusionIds[i]
                    appliedSpecularIds[i] = current.appliedSpecularIds[i]
                    appliedSpecularColorIds[i] = current.appliedSpecularColorIds[i]
                    appliedTransmissionIds[i] = current.appliedTransmissionIds[i]
                    appliedThicknessIds[i] = current.appliedThicknessIds[i]
                    appliedClearcoatIds[i] = current.appliedClearcoatIds[i]
                    appliedClearcoatRoughnessIds[i] = current.appliedClearcoatRoughnessIds[i]
                    appliedClearcoatNormalIds[i] = current.appliedClearcoatNormalIds[i]
                    appliedSheenColorIds[i] = current.appliedSheenColorIds[i]
                    appliedSheenRoughnessIds[i] = current.appliedSheenRoughnessIds[i]
                    appliedAnisotropyIds[i] = current.appliedAnisotropyIds[i]
                    appliedDiffuseTransmissionIds[i] = current.appliedDiffuseTransmissionIds[i]
                    appliedDiffuseTransmissionColorIds[i] = current.appliedDiffuseTransmissionColorIds[i]
                    appliedPbrAlphaMode[i] = current.appliedPbrAlphaMode[i]
                }
            }
            drawn[localId] = replacement
            ownedDrawnGeometryTracker.onReplace(current, replacement)
            current.destroy()
            true
        },
    )
    if (downgraded > 0) {
        retainedDrawCache.invalidate()
        markSunShadowSceneMotionDirty()
        forceSync = true
    }
}

/**
 * [stats] VRAM fields are normally refreshed only by the render loop's
 * one-second FPS window, so after [stop] they keep reporting the
 * pre-trim value even though [drainPendingTrim] released the caches
 * and (on aggressive trim) the post/shadow pass targets. Recompute
 * them from live allocations so trim consumers (HUD, PSS soak evaluator)
 * see reclaimed residency instead of a stale pre-trim snapshot.
 */
internal fun GlesWorldRenderer.refreshStatsAfterTrim() {
    val gpuMem = computeGpuMemoryBreakdown()
    val mib = 1024L * 1024L
    val trackedGpuMb = (gpuMem.totalBytes / mib).toInt()
    stats = stats.copy(
        vramUsedMb = trackedGpuMb,
        trackedGpuMemoryMb = trackedGpuMb,
        textureMemoryMb = (gpuMem.textureBytes / mib).toInt(),
        geometryMemoryMb = (gpuMem.geometryBytes / mib).toInt(),
        shadowBufferMemoryMb = (gpuMem.passBufferBytes / mib).toInt(),
    )
}

internal fun GlesWorldRenderer.refreshGpuMemoryStatsAfterTrim() {
    val tex = textures
    val gpuMem = computeGpuMemoryBreakdown()
    frameTelemetry.recordGpuMemory(
        textureBytes = gpuMem.textureBytes,
        geometryBytes = gpuMem.geometryBytes,
        shadowBufferBytes = gpuMem.passBufferBytes,
    )
    val snap = frameTelemetry.snapshot(System.nanoTime())
    stats =
        stats.copy(
            vramUsedMb = snap.trackedGpuMemoryMb,
            textureMemoryMb = snap.textureMemoryMb,
            geometryMemoryMb = snap.geometryMemoryMb,
            shadowBufferMemoryMb = snap.shadowBufferMemoryMb,
            trackedGpuMemoryMb = snap.trackedGpuMemoryMb,
            predictivePreloadedMips = tex?.previewMipCount ?: 0,
            predictiveUpgradedMips = tex?.upgradedOnGpuCount ?: 0,
            gpuTextureEvictions = tex?.gpuTextureEvictions ?: stats.gpuTextureEvictions,
            gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: stats.gpuTextureEvictedBytes,
        )
}

internal fun GlesWorldRenderer.releaseOffscreenPostTargets() {
    postBloomPass?.releaseTargets()
    waterReflectionPass?.releaseTargets()
    localProbeCapturePass?.releaseTargets()
    planarMirrorPass?.releaseTargets()
    envPasses?.releaseWaterRippleField()
    resetLocalProbeBindingState()
}

internal inline fun flushGlesDisabledPbrCachesForTier(
    tier: DeviceTier,
    clearPackedPbrCaches: () -> Unit,
) {
    if (tier == DeviceTier.CONSTRAINED) {
        clearPackedPbrCaches()
    }
}

internal enum class GlesRefractionMapTransition {
    UNCHANGED,
    DISABLED,
    ENABLED,
}

internal fun evaluateGlesRefractionMapTransition(
    previousAllowed: Boolean,
    currentAllowed: Boolean,
): GlesRefractionMapTransition = when {
    previousAllowed == currentAllowed -> GlesRefractionMapTransition.UNCHANGED
    !currentAllowed -> GlesRefractionMapTransition.DISABLED
    else -> GlesRefractionMapTransition.ENABLED
}

internal fun GlesWorldRenderer.applyResolvedBudgetOnGlThread(budget: MemoryBudgetProfile) {
    lastResolvedBudget = budget
    textures?.applyBudgetBytes(budget.gpuTextureBudgetBytes)
    resizeGlesSplitMaterialGpuCaches(
        budget = budget,
        splitSpecularGpuCache = splitSpecularGpuCache,
        splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
        splitClearcoatGpuCache = splitClearcoatGpuCache,
        splitSheenGpuCache = splitSheenGpuCache,
        diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
    )
    val activeBuffers = collectActiveMeshBuffers()
    resizeAndSweepGpuGeometryCaches(
        budget = budget,
        primCache = primCache,
        foliageCache = foliageCache,
        meshCache = meshCache,
        riggedMeshCache = riggedMeshCache,
        sculptCache = sculptCache,
        activeEntries = activeBuffers,
    ) { it.destroy() }
}

internal fun GlesWorldRenderer.drainPendingGpuCacheFlush() {
    if (pendingLocalTextureEviction.getAndSet(false)) {
        val _ = textures?.evictLocalTextures()
        val _ = evictGlesSplitMaterialLocalTextures(
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitSpecularPackCache = splitSpecularPackCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitClearcoatPackCache = splitClearcoatPackCache,
            splitSheenGpuCache = splitSheenGpuCache,
            splitSheenPackCache = splitSheenPackCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
            diffuseTransmissionPackCache = diffuseTransmissionPackCache,
        )
    }
    while (true) {
        val id = pendingTextureEvictions.poll() ?: break
        val _ = textures?.evictTexture(id)
        val _ = evictGlesSplitMaterialCachesBySourceTextureId(
            sourceId = id,
            splitSpecularGpuCache = splitSpecularGpuCache,
            splitSpecularPackCache = splitSpecularPackCache,
            splitClearcoatGpuCache = splitClearcoatGpuCache,
            splitClearcoatPackCache = splitClearcoatPackCache,
            splitSheenGpuCache = splitSheenGpuCache,
            splitSheenPackCache = splitSheenPackCache,
            splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
            splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
            diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
            diffuseTransmissionPackCache = diffuseTransmissionPackCache,
        )
    }
    val evictAllLocalMeshes = pendingLocalMeshEviction.getAndSet(false)
    val evictedMeshIds = if (pendingMeshEvictions.isEmpty()) {
        emptySet()
    } else {
        HashSet<UUID>().apply {
            while (true) {
                val id = pendingMeshEvictions.poll() ?: break
                val _ = add(id)
            }
        }
    }
    if (evictAllLocalMeshes || evictedMeshIds.isNotEmpty()) {
        val evictedStrings = if (evictedMeshIds.isEmpty()) {
            emptySet()
        } else {
            evictedMeshIds.mapTo(HashSet(evictedMeshIds.size)) { it.toString() }
        }
        fun matchesEvictedMesh(assetId: UUID): Boolean = (evictAllLocalMeshes && app.linkpoint.core.scene.LocalMeshRegistry.isLocalMeshId(assetId)) || assetId in evictedMeshIds
        fun matchesEvictedMeshString(assetIdStr: String?): Boolean {
            if (assetIdStr == null) return false
            if (assetIdStr in evictedStrings) return true
            if (!evictAllLocalMeshes) return false
            val parsed = runCatching { UUID.fromString(assetIdStr) }.getOrNull() ?: return false
            return app.linkpoint.core.scene.LocalMeshRegistry.isLocalMeshId(parsed)
        }
        var anyDrawnRemoved = false
        val it = drawn.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val d = entry.value
            if (matchesEvictedMeshString(d.meshAssetId)) {
                ownedDrawnGeometryTracker.onRemove(d)
                d.destroy()
                it.remove()
                dynamicDrawnIndex.remove(entry.key)
                readyAttachmentsVersion++
                anyDrawnRemoved = true
            }
        }
        val neighborIt = neighborDrawn.entries.iterator()
        while (neighborIt.hasNext()) {
            val entry = neighborIt.next()
            val key = entry.key
            val d = entry.value
            if (matchesEvictedMeshString(d.meshAssetId)) {
                neighborIt.remove()
                pendingTextureIndex.clearObject(key)
                ownedDrawnGeometryTracker.onRemove(d)
                touchDrawnTextures(d)
                d.destroy()
                anyDrawnRemoved = true
            }
        }
        val evictedStatic = meshCache.evictMatching { matchesEvictedMesh(it.assetId) }
        val evictedRigged = riggedMeshCache.evictMatching { matchesEvictedMesh(it.assetId) }
        if (anyDrawnRemoved || evictedStatic > 0 || evictedRigged > 0) {
            val activeBuffers = collectActiveMeshBuffers()
            val _ = meshCache.sweepPending(activeBuffers) { it.destroy() }
            val _ = riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
            retainedDrawCache.invalidate()
            forceSync = true
        }
    }
    val request = pendingGpuCacheFlush.consume() ?: return
    if (request.flushTextures || request.flushMedia || request.flushGeometry) {
        retainedDrawCache.clear()
    }
    if (request.flushTextures || request.flushMedia) {
        pendingTextureIndex.clear()
    }
    if (request.flushTextures) {
        predictivePreloadCoordinator.clearWarmQueue()
        textures?.flushCachedTextures()
        splitSpecularGpuCache.clear()
        splitTransmissionThicknessGpuCache.clear()
        splitClearcoatGpuCache.clear()
        splitSheenGpuCache.clear()
        diffuseTransmissionGpuCache.clear()
        envPasses?.resetTerrainPbrCaches()
        envPasses?.updateDeviceTier(
            tier = deviceTier,
            maxTextureDimension = effectiveTerrainMaxTextureDimension(),
        )
    }
    if (request.flushMedia) {
        textures?.clearMediaTextures()
    }
    if (request.flushGeometry) {
        hudPass?.clearMembers()
        val it = drawn.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val d = entry.value
            if (d.geometryKind == "LLMesh" || d.geometryKind == "Sculpt") {
                ownedDrawnGeometryTracker.onRemove(d)
                d.destroy()
                it.remove()
                dynamicDrawnIndex.remove(entry.key)
                readyAttachmentsVersion++
            }
        }
        val neighborIt = neighborDrawn.entries.iterator()
        while (neighborIt.hasNext()) {
            val entry = neighborIt.next()
            val key = entry.key
            val d = entry.value
            if (d.geometryKind == "LLMesh" || d.geometryKind == "Sculpt") {
                neighborIt.remove()
                pendingTextureIndex.clearObject(key)
                ownedDrawnGeometryTracker.onRemove(d)
                touchDrawnTextures(d)
                d.destroy()
            }
        }
        meshCache.evictAll()
        riggedMeshCache.evictAll()
        sculptCache.evictAll()
        val activeBuffers = collectActiveMeshBuffers()
        meshCache.sweepPending(activeBuffers) { it.destroy() }
        riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
        sculptCache.sweepPending(activeBuffers) { it.destroy() }
        pickingSupport.clearSculptFaceCache()
    }
    retainedDrawCache.invalidate()
    forceSync = true
}

internal fun GlesWorldRenderer.evictInactiveCachesOnRegionChange() {
    neighborTrimCooldown.clear()
    cachedHeightmapSnapshot = null
    cachedHeightmapSnapshotVersion = -1
    lightSyncGate.invalidate()
    runGlesRegionChangeCacheEviction(
        clearRetainedDrawCache = ::clearRetainedDrawCacheAndScratch,
        trimAndSweepGeometry = {
            val activeBuffers = collectActiveMeshBuffers()
            primCache.trim(aggressive = true, activeFaces = activeBuffers)
            foliageCache.trim(aggressive = true, activeFaces = activeBuffers)
            meshCache.trim(aggressive = true, activeFaces = activeBuffers)
            riggedMeshCache.trim(aggressive = true, activeFaces = activeBuffers)
            sculptCache.trim(aggressive = true, activeFaces = activeBuffers)
            primCache.sweepPending(activeBuffers) { it.destroy() }
            foliageCache.sweepPending(activeBuffers) { it.destroy() }
            meshCache.sweepPending(activeBuffers) { it.destroy() }
            riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
            sculptCache.sweepPending(activeBuffers) { it.destroy() }
            val _ = sweepRetiredJellyDollSilhouetteBuffers(activeBuffers)
        },
        clearSculptFaceCache = { pickingSupport.clearSculptFaceCache() },
        evictInactiveTextures = { textures?.evictInactiveOnRegionChange() },
        clearSplitSpecularCache = {
            splitSpecularGpuCache.clear()
            splitClearcoatGpuCache.clear()
            splitSheenGpuCache.clear()
            diffuseTransmissionGpuCache.clear()
        },
        clearSplitTransmissionThicknessCache = { splitTransmissionThicknessGpuCache.clear() },
        releaseParticleBuffers = { envPasses?.releaseParticleBuffers() },
        releaseWeatherBuffers = { envPasses?.releaseWeatherBuffers() },
        releaseGeometryScratchBuffers = { GlesGeometryBuilder.releaseScratchBuffers() },
        onScratchLifecycleRegionChange = scratchLifecycleCoordinator::onRegionChange,
    )
}

/**
 * Evicts cached geometry entries lacking retained [GlesMeshBuffer.wireframeTriangleIndices] when
 * wireframe mode turns on so visible objects re-upload with triangle indices available.
 */
internal fun GlesWorldRenderer.invalidateGeometryCachesMissingWireframeIndices() {
    val lacksWireframeIndices: (List<GlesMeshBuffer>) -> Boolean = { buffers ->
        buffers.any { it.wireframeTriangleIndices == null }
    }
    val _ = primCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = foliageCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = sculptCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = meshCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = riggedMeshCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = DeferredSharedBufferRetirement.retireIfMatching(
        current = jellyDollSilhouetteBufs,
        pendingRetirement = pendingRetiredJellyDollSilhouetteBufs,
        predicate = lacksWireframeIndices,
        setCurrent = { jellyDollSilhouetteBufs = it },
    )
    val activeBuffers = collectActiveMeshBuffers()
    val _ = primCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = foliageCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = sculptCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = meshCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = sweepRetiredJellyDollSilhouetteBuffers(activeBuffers)
}

/** Releases lazily-allocated wireframe IBO/VAOs and retained CPU triangle indices across all active and cached mesh buffers. */
internal fun GlesWorldRenderer.evictWireframeBuffersAndIndices(
    activeBuffers: Set<GlesMeshBuffer> = collectActiveMeshBuffers(),
) {
    val allBuffers: MutableSet<GlesMeshBuffer> = Collections.newSetFromMap(IdentityHashMap())
    allBuffers.addAll(activeBuffers)
    val prim: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = primCache
    val foliage: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = foliageCache
    val mesh: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = meshCache
    val rigged: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = riggedMeshCache
    val sculpt: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = sculptCache
    prim?.collectAllFaces(allBuffers)
    foliage?.collectAllFaces(allBuffers)
    mesh?.collectAllFaces(allBuffers)
    rigged?.collectAllFaces(allBuffers)
    val pendingJellyDoll: MutableSet<GlesMeshBuffer>? = pendingRetiredJellyDollSilhouetteBufs
    if (pendingJellyDoll != null) {
        DeferredSharedBufferRetirement.collectAll(
            current = jellyDollSilhouetteBufs,
            pendingRetirement = pendingJellyDoll,
            out = allBuffers,
        )
    } else {
        jellyDollSilhouetteBufs?.let { allBuffers.addAll(it) }
    }
    sculpt?.collectAllFaces(allBuffers)
    for (buf in allBuffers) {
        buf.destroyWireframeBuffers()
    }
    reconcileWireframeGpuMemoryAccounting(evictOverflow = false)
}

internal fun GlesWorldRenderer.collectActiveMeshBuffers(): Set<GlesMeshBuffer> {
    val active: MutableSet<GlesMeshBuffer> = Collections.newSetFromMap(IdentityHashMap())
    val drawnMap: Map<Long, GlesDrawnObject>? = drawn
    if (drawnMap != null) {
        for (d in drawnMap.values) {
            active.addAll(d.faces)
        }
    }
    val neighborMap: Map<*, GlesDrawnObject>? = neighborDrawn
    if (neighborMap != null) {
        for (d in neighborMap.values) {
            active.addAll(d.faces)
        }
    }
    val waterPrims: GlesWaterPrimRenderer? = waterPrimRenderer
    waterPrims?.collectActiveMeshBuffers(active)
    return active
}

internal fun GlesWorldRenderer.collectActiveTextureIds(): Set<UUID> {
    val active = HashSet<UUID>(drawn.size * 2)
    collectActiveTextureIdsInto(active)
    return active
}

internal fun GlesWorldRenderer.collectActiveTextureIdsInto(active: MutableSet<UUID>) {
    for (d in drawn.values) {
        for (id in d.appliedTextureIds) if (id != null) active += id
        for (id in d.appliedNormalIds) if (id != null) active += id
        for (id in d.appliedMrIds) if (id != null) active += id
        for (id in d.appliedEmissiveIds) if (id != null) active += id
        for (id in d.appliedOcclusionIds) if (id != null) active += id
        for (id in d.appliedSpecularIds) if (id != null) active += id
        for (id in d.appliedSpecularColorIds) if (id != null) active += id
        for (id in d.appliedTransmissionIds) if (id != null) active += id
        for (id in d.appliedThicknessIds) if (id != null) active += id
        for (id in d.appliedClearcoatIds) if (id != null) active += id
        for (id in d.appliedClearcoatRoughnessIds) if (id != null) active += id
        for (id in d.appliedClearcoatNormalIds) if (id != null) active += id
        for (id in d.appliedSheenColorIds) if (id != null) active += id
        for (id in d.appliedSheenRoughnessIds) if (id != null) active += id
        for (id in d.appliedAnisotropyIds) if (id != null) active += id
        for (id in d.appliedDiffuseTransmissionIds) if (id != null) active += id
        for (id in d.appliedDiffuseTransmissionColorIds) if (id != null) active += id
    }
    for (d in neighborDrawn.values) {
        for (id in d.appliedTextureIds) if (id != null) active += id
    }
    envPasses?.collectActiveTextures(active)
    hudPass?.collectActiveTextures(active)
    val waterPrims: GlesWaterPrimRenderer? = waterPrimRenderer
    waterPrims?.collectActiveTextures(active)
    for (i in 0 until particleBatches.batchCount) {
        active += particleBatches.textureIdAt(i)
    }
    collectActiveGlesProjectorTextures(activeProjectors, active)
}

internal fun GlesWorldRenderer.touchIfUnbound(
    tex: GlesTextureCache,
    previous: UUID?,
    next: UUID?,
) {
    if (previous != null && previous != next) {
        tex.touch(previous)
    }
}

internal fun GlesWorldRenderer.touchDrawnTextures(d: GlesDrawnObject) {
    val tex = textures ?: return
    for (id in d.appliedTextureIds) if (id != null) tex.touch(id)
    for (id in d.appliedNormalIds) if (id != null) tex.touch(id)
    for (id in d.appliedMrIds) if (id != null) tex.touch(id)
    for (id in d.appliedEmissiveIds) if (id != null) tex.touch(id)
    for (id in d.appliedOcclusionIds) if (id != null) tex.touch(id)
    for (id in d.appliedSpecularIds) if (id != null) tex.touch(id)
    for (id in d.appliedSpecularColorIds) if (id != null) tex.touch(id)
    for (id in d.appliedTransmissionIds) if (id != null) tex.touch(id)
    for (id in d.appliedThicknessIds) if (id != null) tex.touch(id)
    for (id in d.appliedClearcoatIds) if (id != null) tex.touch(id)
    for (id in d.appliedClearcoatRoughnessIds) if (id != null) tex.touch(id)
    for (id in d.appliedClearcoatNormalIds) if (id != null) tex.touch(id)
    for (id in d.appliedSheenColorIds) if (id != null) tex.touch(id)
    for (id in d.appliedSheenRoughnessIds) if (id != null) tex.touch(id)
    for (id in d.appliedAnisotropyIds) if (id != null) tex.touch(id)
    for (id in d.appliedDiffuseTransmissionIds) if (id != null) tex.touch(id)
    for (id in d.appliedDiffuseTransmissionColorIds) if (id != null) tex.touch(id)
}

internal fun GlesWorldRenderer.sweepRetiredJellyDollSilhouetteBuffers(
    activeBuffers: Set<GlesMeshBuffer>,
): Int = DeferredSharedBufferRetirement.sweepPending(
    current = jellyDollSilhouetteBufs,
    pendingRetirement = pendingRetiredJellyDollSilhouetteBufs,
    activeFaces = activeBuffers,
) { it.destroy() }

internal fun GlesWorldRenderer.reclaimRetiredGeometry() {
    if (primCache.pendingRetirementCount == 0 &&
        foliageCache.pendingRetirementCount == 0 &&
        meshCache.pendingRetirementCount == 0 &&
        riggedMeshCache.pendingRetirementCount == 0 &&
        sculptCache.pendingRetirementCount == 0 &&
        pendingRetiredJellyDollSilhouetteBufs.isEmpty()
    ) {
        return
    }
    val activeBuffers = collectActiveMeshBuffers()
    val _ = primCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = foliageCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = meshCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = riggedMeshCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = sculptCache.sweepPending(activeBuffers) { it.destroy() }
    val _ = sweepRetiredJellyDollSilhouetteBuffers(activeBuffers)
}
