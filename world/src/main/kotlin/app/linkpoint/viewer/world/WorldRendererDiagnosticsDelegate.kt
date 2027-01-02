package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.WorldRenderer.Companion.STOPPED_TRIM_FLUSH_TIMEOUT_NS
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.DiagnosticDrawnRecord
import app.linkpoint.viewer.world.shared.DiagnosticFaceSnapshot
import app.linkpoint.viewer.world.shared.NeighborTrimCooldown
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedSceneDiagnostics
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

internal class WorldRendererDiagnosticsDelegate(
    private val host: WorldRenderer,
) {
    fun detachLocalProbeFromIbl() {
        with(host) {
            detachLocalProbeBeforeRelease(
                hasActiveLocalProbe = activeLocalProbeTexture != null || activeLocalProbeSh != null,
                dynamicSkyIbl = effectiveDynamicSkyIbl,
                iblInstalled = ibl.installed,
                clearActiveLocalProbe = {
                    activeLocalProbeTexture = null
                    activeLocalProbeSh = null
                },
                restoreOutdoorReflections = {
                    if (ibl.updateReflections(engine, scene, reflections.reflections, shOverride = null)) {
                        stats = stats.copy(iblRebuilds = ibl.rebuilds)
                    }
                },
                destroyIndirectLight = {
                    ibl.destroy(engine, scene)
                },
            )
        }
    }

    fun drainPendingTrim(
        fromStoppedHandler: Boolean = false,
        nowNanos: Long = System.nanoTime(),
    ) {
        with(host) {
            if (destroyed) return
            val tier = pendingTrim.consumeTier() ?: return
            val aggressive = tier.isAggressive
            destroyCategoryBeaconResources()
            destroyObjectUpdateBlipResources()
            physicsOverlayRenderer.clearGpuResources(engine, scene)
            arrayGhostOverlayRenderer.clearGpuResources(engine, scene)
            sitTargetGhostOverlayRenderer.clearGpuResources(engine, scene)
            parcelHighlightOverlayRenderer.clearGpuResources(engine, scene)
            renderMetadataOverlayRenderer.clearGpuResources(engine, scene)
            val parcelOverlayActive = isParcelOverlayActive(
                showPropertyLines = showPropertyLines,
                showLandOwners = showLandOwners,
                banLineMode = banLineMode,
                filter = renderDebugFilter,
            )
            val _ = trimParcelOverlayResources(
                tier = tier,
                fromStoppedHandler = fromStoppedHandler,
                parcelOverlayActive = parcelOverlayActive,
                clearOverlay = { clearParcelOverlayRenderables(resetSyncState = true) },
            )
            if (!renderDebugFilter.showWireframe) {
                evictWireframeIndexBuffers()
            }
            destroyParticleBatches()
            weatherRenderer.destroy()
            val _ = trimArCorePassthroughResources(
                tier = tier,
                arCoreSessionActive = arCoreSessionActive,
                hasSceneLayer = arCoreSceneLayer != null,
                deactivateActiveSession = ::teardownArCorePassthroughResources,
                destroySceneLayer = {
                    val _ = arCoreSceneLayer?.destroy()
                    arCoreSceneLayer = null
                },
            )
            reflections.trimMemory(engine, aggressive)
            val _ = runFilamentAggressiveNeighborTrimEviction(
                tier = tier,
                nowNanos = nowNanos,
                neighborTrimCooldown = neighborTrimCooldown,
                destroyAllNeighborTerrains = { destroyAllNeighborTerrains() },
                destroyAllNeighborObjects = { destroyAllNeighborObjects() },
            )
            gpuTextures.trimMemory(tier, protectActiveFrame = !fromStoppedHandler && started)
            if (splitSpecularGpuCacheLazy.isInitialized()) {
                splitSpecularGpuCache.trimMemory(aggressive)
            }
            if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                splitTransmissionThicknessGpuCache.trimMemory(aggressive)
            }
            if (ormRepackGpuCacheLazy.isInitialized()) {
                ormRepackGpuCache.trimMemory(aggressive)
            }
            if (splitClearcoatGpuCacheLazy.isInitialized()) {
                splitClearcoatGpuCache.trimMemory(aggressive)
            }
            if (splitSheenGpuCacheLazy.isInitialized()) {
                splitSheenGpuCache.trimMemory(aggressive)
            }
            if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                clearcoatIridescenceGpuCache.trimMemory(aggressive)
            }
            if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                diffuseTransmissionGpuCache.trimMemory(aggressive)
            }
            terrainCoordinator.trimMemory(tier)
            materials.trimCaches(aggressive)
            preparedStaticCandidateCache.clear()
            geometryWorker.trimMemory(aggressive)
            Geometry.releaseScratchBuffers()
            scratchLifecycleCoordinator.onMemoryTrim(tier)
            clearReadyFlexGeometry()
            reclaimUnusedRetiredMaterials()
            val activeFaces = collectActiveGpuFaces()
            val activeMorphBuffers = collectActiveMorphTargetBuffers()
            primCache.trim(aggressive, activeFaces)
            foliageCache.trim(aggressive, activeFaces)
            meshCache.trim(aggressive, activeFaces)
            riggedMeshCache.trim(aggressive, activeFaces)
            sculptCache.trim(aggressive, activeFaces)
            primCache.sweepPending(activeFaces) { it.destroy(engine) }
            foliageCache.sweepPending(activeFaces) { it.destroy(engine) }
            meshCache.sweepPending(activeFaces) { it.destroy(engine) }
            riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sharedAvatarMorphTargetBufferCache.sweepPending(activeMorphBuffers) { engine.destroyMorphTargetBuffer(it) }
            sculptCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sweepRetiredJellyDollSilhouetteFaces(activeFaces)
            if (aggressive) {
                val recorder = videoRecorder
                if (recorder != null) {
                    disarmArmedReplayOnMemoryTrim(
                        tier = tier,
                        currentState = recorder.state.value.state,
                        disarmReplay = { reason -> recorder.disarmReplayBuffer(reason) },
                    )
                }
                pickingSupport.clearSculptFaceCache()
                view.isShadowingEnabled = false
                val _ = localProbeCapturePass.setShadowingEnabled(
                    enabled = false,
                    onBeforeInvalidate = {
                        materials.unbindLocalBoxProbeToWhiteCubemap()
                        detachLocalProbeFromIbl()
                    },
                )
                if (planarMirrorPass.setShadowingEnabled(false)) {
                    planarMirrorTargetValid = false
                }
                sunShadowsDirty = true
                stats = stats.copy(sunShadowsActive = false)
                runAggressiveOffscreenPassTeardown(
                    unbindAndReleaseProjectorShadow = {
                        materials.bindProjectorShadowMap(null, null)
                        projectorShadowTargetValid = false
                        projectorShadowWasActive = false
                        projectorShadowLastProjectors = emptyList()
                        projectorShadowFramesSinceRedraw = 0
                        projectorShadowSceneMotionDirty = false
                        projectorShadowAvatarMoved = false
                        projectorShadowPass.releaseTargets()
                    },
                    unbindAndReleaseProjectorGoboAtlas = { unbindAndReleaseProjectorGoboAtlas() },
                    unbindAndReleaseRefraction = ::releaseRefractionTargets,
                    unbindAndReleaseSceneDepth = ::releaseSceneDepthTarget,
                    unbindPlanarMirror = {
                        materials.bindPlanarMirrorMap(null, null)
                        planarMirrorTargetValid = false
                        planarMirrorWasActive = false
                        planarMirrorLastLocalId = null
                        planarMirrorLastMatrix = null
                        planarMirrorFramesSinceRedraw = 0
                    },
                    releasePlanarMirrorTarget = { planarMirrorPass.releaseTarget() },
                    unbindWaterPlanarReflection = {
                        environmentRenderer.bindPlanarReflectionMap(null, null)
                        waterPlanarReflectionTargetValid = false
                        waterPlanarReflectionWasActive = false
                        waterPlanarReflectionLastWaterHeight = Float.NaN
                        waterPlanarReflectionLastMatrix = null
                        waterPlanarReflectionFramesSinceRedraw = 0
                    },
                    releaseWaterPlanarReflectionTarget = { waterPlanarReflectionPass.releaseTarget() },
                    releaseGodRaysTarget = { godRaysPass.releaseTarget() },
                    releaseWaterRipples = { environmentRenderer.releaseWaterRipples() },
                    hasActiveLocalProbe = activeLocalProbeTexture != null || activeLocalProbeSh != null || (!effectiveDynamicSkyIbl && ibl.installed),
                    restoreOutdoorReflections = { detachLocalProbeFromIbl() },
                    hasAllocatedLocalProbeTargets = localProbeCapturePass.hasAllocatedTargets,
                    releaseLocalProbeTargets = {
                        materials.unbindLocalBoxProbeToWhiteCubemap()
                        localProbeCapturePass.releaseTargets(
                            onBeforeRetire = { materials.unbindLocalBoxProbeToWhiteCubemap() },
                        )
                    },
                    releaseCubemapGgxPrefilter = { cubemapGgxPrefilterPass.releaseResources() },
                    teardownArCorePassthrough = ::teardownArCorePassthroughResources,
                    cancelPendingHiResSnapshot = {
                        val _ = cancelPendingHiResSnapshotRequest(pendingHiResSnapshotCapture)
                    },
                )
            }
            if (fromStoppedHandler) {
                // Stopped trim executes outside beginFrame()/endFrame(), so RECLAIM_MEMORY is safe now.
                pendingTrimReclaimMemorySkipFrame = false
                val _ = reclaimFilamentMemoryOnTrimIfNeeded(
                    destroyed = destroyed,
                    hasRenderer = true,
                    aggressive = aggressive,
                    fromStoppedHandler = true,
                    inFrame = false,
                    onSkipFrame = ::recordAndSkipFrame,
                )
                val _ = flushStoppedTrimTexturesBounded(
                    timeoutNanos = STOPPED_TRIM_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    flushAllTextures = {
                        textureDestroyer.flushAll()
                        cubemapGgxPrefilterPass.flushDeferredResources()
                    },
                    onTimeout = { waitedNanos ->
                        android.util.Log.w(
                            "WorldRenderer",
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during stopped memory trim; deferring textureDestroyer.flushAll() and prefilter deferred flush",
                        )
                    },
                )
            } else if (aggressive) {
                // Active-frame drainPendingTrim() runs inside update() between beginFrame() and
                // endFrame(); Filament forbids skipFrame() inside an active frame, so defer
                // RECLAIM_MEMORY until immediately after renderer.endFrame().
                pendingTrimReclaimMemorySkipFrame = true
            }
            refreshGpuMemoryStatsAfterTrim()
        }
    }

    internal fun refreshGpuMemoryStatsAfterTrim() {
        with(host) {
            val gpuMem = computeGpuMemoryBreakdown()
            frameTelemetry.recordGpuMemory(
                textureBytes = gpuMem.textureBytes,
                geometryBytes = gpuMem.geometryBytes,
                shadowBufferBytes = gpuMem.passBufferBytes,
            )
            val snap = frameTelemetry.snapshot(System.nanoTime())
            stats = stats.copy(
                vramUsedMb = snap.trackedGpuMemoryMb,
                textureMemoryMb = snap.textureMemoryMb,
                geometryMemoryMb = snap.geometryMemoryMb,
                shadowBufferMemoryMb = snap.shadowBufferMemoryMb,
                trackedGpuMemoryMb = snap.trackedGpuMemoryMb,
                gpuTextureEvictions = gpuTextures.gpuTextureEvictions,
                gpuTextureEvictedBytes = gpuTextures.gpuTextureEvictedBytes,
                skipFrameIdleCount = skipFrameStats.idleCount,
                skipFrameSpuriousCount = skipFrameStats.spuriousCount,
                skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
                skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
            )
        }
    }

    fun drainPendingDeviceTier() {
        with(host) {
            val nextTier = pendingDeviceTier.consume() ?: return
            if (nextTier == deviceTier) return
            val previousEffectiveArc = effectiveMaxAvatarComplexity()
            deviceTier = nextTier
            destroyParticleBatches()
            weatherRenderer.destroy()
            weatherRenderer.updateDeviceTier(nextTier)
            gpuTextures.updateDeviceTier(nextTier)
            val tierResult = framePacing.updateDeviceTier(nextTier)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = tierResult.workerConcurrencyDirty,
                maxBackgroundWorkers = tierResult.maxBackgroundWorkers,
                powerConstrained = tierResult.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textureFetcherRef,
                thermalTier = tierResult.thermalTier,
                effectiveBatterySaver = tierResult.effectiveBatterySaver,
            )
            lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                previousEffectiveCeiling = previousEffectiveArc,
                userMaxAvatarComplexity = avatarRenderer.maxAvatarComplexity,
                avatarComplexityScale = currentBudget.avatarComplexityScale,
                deviceTier = nextTier,
            ) {
                forceSync = true
            }
            if (!currentBudget.predictivePreloadsAllowed) {
                predictivePreloadCoordinator.clearAll()
            }
            val nextTierPolicy = RenderTierPolicy.forTier(nextTier)
            environmentRenderer.updateDeviceTier(nextTier)
            environmentRenderer.releaseDisabledOptionalMaterials(nextTierPolicy)
            godRaysPass.releaseDisabledOptionalMaterials(nextTierPolicy)
            if (!nextTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_WATER_LIT)) {
                waterPrimRenderer.onWaterLitMaterialDetached()
            }
            reflections.updateDeviceTier(engine, nextTier)
            if (!nextTierPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)) {
                materials.unbindLocalBoxProbeToWhiteCubemap()
                detachLocalProbeFromIbl()
                if (localProbeCapturePass.hasAllocatedTargets) {
                    localProbeCapturePass.releaseTargets(
                        onBeforeRetire = { materials.unbindLocalBoxProbeToWhiteCubemap() },
                    )
                }
                cubemapGgxPrefilterPass.releaseResources()
            }
            val previousCoreLitGeneration = materials.coreLitMaterialGeneration
            materials.updateDeviceTier(nextTier)
            val coreLitMaterialSwapped = materials.coreLitMaterialGeneration != previousCoreLitGeneration
            terrainCoordinator.updateDeviceTier(nextTier, effectiveTerrainMaxTextureDimension())
            if (coreLitMaterialSwapped) {
                terrainCoordinator.replaceLitMaterial()
                preparedStaticCandidateCache.clear()
            }
            val tierBudget = recomputeMemoryBudgetForDeviceTier(lastResolvedBudget, nextTier)
            applyResolvedBudgetOnRenderThread(tierBudget)
            vsyncDirty = true
            if (tierResult.renderScaleDirty) {
                dynamicResDirty = true
                syncDynamicResolution()
            }
            if (tierResult.shadowsDirty) {
                sunShadowsDirty = true
            }
            if (tierResult.postProcessingDirty) {
                qualityPostDirty = true
                syncGlow()
                syncQualityPostOptions()
            } else if (coreLitMaterialSwapped) {
                qualityPostDirty = true
                syncQualityPostOptions()
            }
            if (coreLitMaterialSwapped) {
                warmCoreMaterialVariants()
            }
            staticInstancePool.destroyAll()
            flushDisabledPbrRepackCachesForTierPolicy(
                tierPolicy = nextTierPolicy,
                flushOrmRepackCaches = {
                    ormRepackPackCache.clear()
                    if (ormRepackGpuCacheLazy.isInitialized()) {
                        ormRepackGpuCache.clear()
                    }
                    splitClearcoatPackCache.clear()
                    if (splitClearcoatGpuCacheLazy.isInitialized()) {
                        splitClearcoatGpuCache.clear()
                    }
                    splitSheenPackCache.clear()
                    if (splitSheenGpuCacheLazy.isInitialized()) {
                        splitSheenGpuCache.clear()
                    }
                    clearcoatIridescencePackCache.clear()
                    if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                        clearcoatIridescenceGpuCache.clear()
                    }
                    diffuseTransmissionPackCache.clear()
                    if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                        diffuseTransmissionGpuCache.clear()
                    }
                },
                flushRefractionRepackCaches = {
                    splitTransmissionThicknessPackCache.clear()
                    if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                        splitTransmissionThicknessGpuCache.clear()
                    }
                },
                flushSpecularRepackCaches = {
                    splitSpecularPackCache.clear()
                    if (splitSpecularGpuCacheLazy.isInitialized()) {
                        splitSpecularGpuCache.clear()
                    }
                },
            )
            lightSyncGate.invalidate()
            forceSync = true
            val powerPolicy = currentPowerLoadPolicy()
            if (FilamentRenderPolicy.shouldReleaseRefractionTarget(effectiveShadowDetail, powerPolicy, nextTier)) {
                releaseRefractionTargets()
            }
            if (FilamentRenderPolicy.shouldReleaseLocalProbeTargets(
                    dynamicSkyIbl = effectiveDynamicSkyIbl,
                    deviceTier = nextTier,
                    powerPolicy = powerPolicy,
                    allowLocalProbeCapture = currentBudget.allowLocalProbeCapture,
                )
            ) {
                materials.unbindLocalBoxProbeToWhiteCubemap()
                detachLocalProbeFromIbl()
                if (localProbeCapturePass.hasAllocatedTargets) {
                    localProbeCapturePass.releaseTargets(
                        onBeforeRetire = { materials.unbindLocalBoxProbeToWhiteCubemap() },
                    )
                }
            }
            if (FilamentRenderPolicy.shouldReleasePlanarMirrorTarget(
                    shadowDetail = effectiveShadowDetail,
                    deviceTier = nextTier,
                    powerPolicy = powerPolicy,
                    allowPlanarMirrors = currentBudget.allowPlanarMirrors,
                )
            ) {
                materials.bindPlanarMirrorMap(null, null)
                planarMirrorWasActive = false
                planarMirrorLastLocalId = null
                planarMirrorFramesSinceRedraw = 0
                if (planarMirrorPass.isReady) {
                    planarMirrorPass.releaseTarget()
                    planarMirrorTargetValid = false
                    planarMirrorLastMatrix = null
                }
            }
            if (FilamentRenderPolicy.shouldReleaseWaterPlanarReflectionTarget(
                    shadowDetail = effectiveShadowDetail,
                    deviceTier = nextTier,
                    powerPolicy = powerPolicy,
                    allowWaterPlanarReflection = currentBudget.allowPlanarMirrors,
                    pictureInPictureMode = pictureInPictureMode,
                )
            ) {
                environmentRenderer.bindPlanarReflectionMap(null, null)
                waterPlanarReflectionWasActive = false
                waterPlanarReflectionFramesSinceRedraw = 0
                if (waterPlanarReflectionPass.isReady) {
                    waterPlanarReflectionPass.releaseTarget()
                    waterPlanarReflectionTargetValid = false
                    waterPlanarReflectionLastMatrix = null
                }
            }
            val recorder = videoRecorder
            if (recorder != null) {
                disarmArmedReplayOnDeviceTierChange(
                    nextTier = nextTier,
                    currentState = recorder.state.value.state,
                    recordBlockReason = { blockReason ->
                        _videoRecordingState.update { it.copy(lastBlockReason = blockReason) }
                    },
                    disarmReplay = { reason -> recorder.disarmReplayBuffer(reason) },
                )
            }
        }
    }

    internal fun applyResolvedBudgetOnRenderThread(budget: MemoryBudgetProfile) {
        with(host) {
            lastResolvedBudget = budget
            gpuTextures.applyBudgetBytes(budget.gpuTextureBudgetBytes)
            if (splitSpecularGpuCacheLazy.isInitialized()) {
                splitSpecularGpuCache.resize(
                    newMaxEntries = budget.gpuSplitSpecularCacheEntries,
                    newMaxBytes = budget.gpuSplitSpecularCacheBytes,
                )
            }
            if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                splitTransmissionThicknessGpuCache.resize(
                    newMaxEntries = budget.gpuSplitTransmissionThicknessCacheEntries,
                    newMaxBytes = budget.gpuSplitTransmissionThicknessCacheBytes,
                )
            }
            if (ormRepackGpuCacheLazy.isInitialized()) {
                ormRepackGpuCache.resize(
                    newMaxEntries = budget.gpuOrmRepackCacheEntries,
                    newMaxBytes = budget.gpuOrmRepackCacheBytes,
                )
            }
            if (splitClearcoatGpuCacheLazy.isInitialized()) {
                splitClearcoatGpuCache.resize(
                    newMaxEntries = budget.gpuSplitClearcoatCacheEntries,
                    newMaxBytes = budget.gpuSplitClearcoatCacheBytes,
                )
            }
            if (splitSheenGpuCacheLazy.isInitialized()) {
                splitSheenGpuCache.resize(
                    newMaxEntries = budget.gpuSplitSheenCacheEntries,
                    newMaxBytes = budget.gpuSplitSheenCacheBytes,
                )
            }
            if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                clearcoatIridescenceGpuCache.resize(
                    newMaxEntries = budget.gpuClearcoatIridescenceCacheEntries,
                    newMaxBytes = budget.gpuClearcoatIridescenceCacheBytes,
                )
            }
            if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                diffuseTransmissionGpuCache.resize(
                    newMaxEntries = budget.gpuDiffuseTransmissionCacheEntries,
                    newMaxBytes = budget.gpuDiffuseTransmissionCacheBytes,
                )
            }
            val tierPolicy = RenderTierPolicy.forTier(deviceTier)
            materials.resizeCaches(
                maxUnlit = minOf(budget.maxUnlitMaterials, tierPolicy.maxUnlitMaterialInstances),
                maxLit = minOf(budget.maxLitMaterials, tierPolicy.maxLitMaterialInstances),
                maxLitMasked = minOf(budget.maxLitMaskedMaterials, tierPolicy.maxLitMaskedMaterialInstances),
                maxLitBlend = minOf(budget.maxLitBlendMaterials, tierPolicy.maxLitBlendMaterialInstances),
                maxMirror = tierPolicy.maxMirrorMaterialInstances,
            )
            preparedStaticCandidateCache.clear()
            reclaimUnusedRetiredMaterials()
            val activeFaces = collectActiveGpuFaces()
            resizeAndSweepGpuGeometryCaches(
                budget = budget,
                primCache = primCache,
                foliageCache = foliageCache,
                meshCache = meshCache,
                riggedMeshCache = riggedMeshCache,
                sculptCache = sculptCache,
                activeEntries = activeFaces,
            ) { it.destroy(engine) }
            geometryWorker.updateMaxReadyBytes(
                BackgroundGeometryWorker.readyBytesCeilingForPool(sharedPool.maxGeometryPoolBytes),
            )
        }
    }

    private val pendingTextureEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    private val pendingLocalTextureEviction = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingMeshEvictions = java.util.concurrent.ConcurrentLinkedQueue<UUID>()
    private val pendingLocalMeshEviction = java.util.concurrent.atomic.AtomicBoolean(false)

    fun evictTextures(ids: Collection<UUID>) {
        with(host) {
            if (destroyed || ids.isEmpty()) return
            for (id in ids) {
                val _ = pendingTextureEvictions.add(id)
            }
        }
    }

    fun evictLocalTextures() {
        with(host) {
            if (destroyed) return
            pendingLocalTextureEviction.set(true)
        }
    }

    fun evictMeshes(ids: Collection<UUID>) {
        with(host) {
            if (destroyed || ids.isEmpty()) return
            for (id in ids) {
                val _ = pendingMeshEvictions.add(id)
            }
        }
    }

    fun evictLocalMeshes() {
        with(host) {
            if (destroyed) return
            pendingLocalMeshEviction.set(true)
        }
    }

    fun drainPendingGpuCacheFlush() {
        with(host) {
            if (pendingLocalTextureEviction.getAndSet(false)) {
                val _ = gpuTextures.evictLocalTextures()
                val _ = evictFilamentDerivedPbrLocalTextures(
                    ormRepackGpuCacheLazy = ormRepackGpuCacheLazy,
                    ormRepackPackCache = ormRepackPackCache,
                    clearcoatIridescenceGpuCacheLazy = clearcoatIridescenceGpuCacheLazy,
                    clearcoatIridescencePackCache = clearcoatIridescencePackCache,
                    diffuseTransmissionGpuCacheLazy = diffuseTransmissionGpuCacheLazy,
                    diffuseTransmissionPackCache = diffuseTransmissionPackCache,
                    splitSpecularGpuCacheLazy = splitSpecularGpuCacheLazy,
                    splitSpecularPackCache = splitSpecularPackCache,
                    splitTransmissionThicknessGpuCacheLazy = splitTransmissionThicknessGpuCacheLazy,
                    splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
                    splitClearcoatGpuCacheLazy = splitClearcoatGpuCacheLazy,
                    splitClearcoatPackCache = splitClearcoatPackCache,
                    splitSheenGpuCacheLazy = splitSheenGpuCacheLazy,
                    splitSheenPackCache = splitSheenPackCache,
                )
            }
            while (true) {
                val id = pendingTextureEvictions.poll() ?: break
                val _ = gpuTextures.evictTexture(id)
                val _ = evictFilamentDerivedPbrCachesBySourceTextureId(
                    sourceId = id,
                    ormRepackGpuCacheLazy = ormRepackGpuCacheLazy,
                    ormRepackPackCache = ormRepackPackCache,
                    clearcoatIridescenceGpuCacheLazy = clearcoatIridescenceGpuCacheLazy,
                    clearcoatIridescencePackCache = clearcoatIridescencePackCache,
                    diffuseTransmissionGpuCacheLazy = diffuseTransmissionGpuCacheLazy,
                    diffuseTransmissionPackCache = diffuseTransmissionPackCache,
                    splitSpecularGpuCacheLazy = splitSpecularGpuCacheLazy,
                    splitSpecularPackCache = splitSpecularPackCache,
                    splitTransmissionThicknessGpuCacheLazy = splitTransmissionThicknessGpuCacheLazy,
                    splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
                    splitClearcoatGpuCacheLazy = splitClearcoatGpuCacheLazy,
                    splitClearcoatPackCache = splitClearcoatPackCache,
                    splitSheenGpuCacheLazy = splitSheenGpuCacheLazy,
                    splitSheenPackCache = splitSheenPackCache,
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
                fun matchesEvictedMesh(assetId: UUID): Boolean = (evictAllLocalMeshes && LocalMeshRegistry.isLocalMeshId(assetId)) || assetId in evictedMeshIds
                fun matchesEvictedMeshString(assetIdStr: String?): Boolean {
                    if (assetIdStr == null) return false
                    if (assetIdStr in evictedStrings) return true
                    if (!evictAllLocalMeshes) return false
                    val parsed = runCatching { UUID.fromString(assetIdStr) }.getOrNull() ?: return false
                    return LocalMeshRegistry.isLocalMeshId(parsed)
                }
                geometryWorker.invalidate()
                preparedStaticCandidateCache.clear()
                var anyDrawnRemoved = false
                val it = drawn.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    val d = entry.value
                    if (matchesEvictedMeshString(d.meshAssetId)) {
                        textureDependencyIndex.clearObject(RegionObjectKey(0L, entry.key))
                        destroyDrawn(d)
                        it.remove()
                        ownedDrawnGeometryTracker.onRemove(d.ownedGeometryBytes)
                        readyAttachmentsVersion++
                        anyDrawnRemoved = true
                    }
                }
                val neighborIt = neighborDrawn.entries.iterator()
                while (neighborIt.hasNext()) {
                    val entry = neighborIt.next()
                    val d = entry.value
                    if (matchesEvictedMeshString(d.meshAssetId)) {
                        textureDependencyIndex.clearObject(entry.key)
                        destroyDrawn(d)
                        neighborIt.remove()
                        ownedDrawnGeometryTracker.onRemove(d.ownedGeometryBytes)
                        anyDrawnRemoved = true
                    }
                }
                val evictedStatic = meshCache.evictMatching { matchesEvictedMesh(it.assetId) }
                val evictedRigged = riggedMeshCache.evictMatching { matchesEvictedMesh(it.assetId) }
                if (anyDrawnRemoved || evictedStatic > 0 || evictedRigged > 0) {
                    val activeFaces = collectActiveGpuFaces()
                    val _ = meshCache.sweepPending(activeFaces) { it.destroy(engine) }
                    val _ = riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
                    reclaimUnusedRetiredMaterials()
                    forceSync = true
                }
            }
            val request = pendingGpuCacheFlush.consume() ?: return
            if (request.flushTextures) {
                preparedStaticCandidateCache.clear()
                predictivePreloadCoordinator.clearWarmQueue()
                gpuTextures.flushCachedTextures()
                if (splitSpecularGpuCacheLazy.isInitialized()) {
                    splitSpecularGpuCache.clear()
                }
                if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                    splitTransmissionThicknessGpuCache.clear()
                }
                if (ormRepackGpuCacheLazy.isInitialized()) {
                    ormRepackGpuCache.clear()
                }
                if (splitClearcoatGpuCacheLazy.isInitialized()) {
                    splitClearcoatGpuCache.clear()
                }
                if (splitSheenGpuCacheLazy.isInitialized()) {
                    splitSheenGpuCache.clear()
                }
                if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                    clearcoatIridescenceGpuCache.clear()
                }
                if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                    diffuseTransmissionGpuCache.clear()
                }
                terrainCoordinator.resetPbrCaches()
                terrainCoordinator.updateDeviceTier(deviceTier, effectiveTerrainMaxTextureDimension())
            }
            if (request.flushMedia) {
                gpuTextures.clearMediaTextures()
            }
            if (request.flushGeometry) {
                geometryWorker.invalidate()
                clearReadyFlexGeometry()
                preparedStaticCandidateCache.clear()
                staticInstancePool.destroyAll()
                hudRenderer.clearAllSlots()
                val it = drawn.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    val d = entry.value
                    if (d.geometryKind == "LLMesh" || d.geometryKind == "Sculpt") {
                        textureDependencyIndex.clearObject(RegionObjectKey(0L, entry.key))
                        destroyDrawn(d)
                        it.remove()
                        ownedDrawnGeometryTracker.onRemove(d.ownedGeometryBytes)
                        readyAttachmentsVersion++
                    }
                }
                val neighborIt = neighborDrawn.entries.iterator()
                while (neighborIt.hasNext()) {
                    val entry = neighborIt.next()
                    val d = entry.value
                    if (d.geometryKind == "LLMesh" || d.geometryKind == "Sculpt") {
                        textureDependencyIndex.clearObject(entry.key)
                        destroyDrawn(d)
                        neighborIt.remove()
                        ownedDrawnGeometryTracker.onRemove(d.ownedGeometryBytes)
                    }
                }
                meshCache.evictAll()
                riggedMeshCache.evictAll()
                sculptCache.evictAll()
                val activeFaces = collectActiveGpuFaces()
                val activeMorphBuffers = collectActiveMorphTargetBuffers()
                meshCache.sweepPending(activeFaces) { it.destroy(engine) }
                riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
                val _ = sharedAvatarMorphTargetBufferCache.sweepPending(activeMorphBuffers) { engine.destroyMorphTargetBuffer(it) }
                sculptCache.sweepPending(activeFaces) { it.destroy(engine) }
                pickingSupport.clearSculptFaceCache()
            }
            reclaimUnusedRetiredMaterials()
            forceSync = true
        }
    }

    fun onRegionChangedBeforeSync(regionHandle: Long): Boolean = with(host) {
        FilamentRegionChangeCoordinator.handleRegionChangeBeforeSync(
            previousRegionHandle = lastLightRegionHandle,
            newRegionHandle = regionHandle,
            isSoftwareGlRenderer = isSoftwareGlRenderer,
            updateRegionHandle = { next -> lastLightRegionHandle = next },
            resetFadeState = {
                lightFader.reset()
                lightSyncGate.invalidate()
                lastBudgetedLightCount = 0
                lightSpecsScratch.clear()
                lastSyncedLightSpecs.clear()
                appliedLightVisibility.clear()
                avatarRevealCoordinator.clear()
            },
            onDepartingRegionResetState = {
                freezeFrameEnabled = false
                terrain.onRegionChanged()
                neighborTrimCooldown.clear()
            },
            destroyPriorRegionEntities = {
                for (d in drawn.values) destroyDrawn(d)
                drawn.clear()
                destroyAllNeighborObjects()
                textureDependencyIndex.clear()
                staticInstancePool.destroyAll()
                ownedDrawnGeometryTracker.clear()
                animatedDrawnIds.clear()
                flexDrawnIds.clear()
                texAnimDrawnIds.clear()
                clearMultiFaceBlendTracking()
                cpuSkinRequiredIds.clear()
                readyAttachmentsVersion++
                for (localId in lightEntities.keys.toList()) destroyLightEntity(localId)
            },
            evictInactiveCaches = { evictInactiveCachesOnRegionChange() },
            scheduleReclaimMemorySkipFrame = { pendingTrimReclaimMemorySkipFrame = true },
            markForceSync = { forceSync = true },
        )
    }

    fun evictInactiveCachesOnRegionChange() {
        with(host) {
            neighborTrimCooldown.clear()
            geometryWorker.invalidate()
            scratchLifecycleCoordinator.onRegionChange()
            clearReadyFlexGeometry()
            cachedHeightmapSnapshot = null
            cachedHeightmapSnapshotVersion = -1
            preparedStaticCandidateCache.clear()
            materials.trimCaches(aggressive = true)
            terrainCoordinator.trimMemory(aggressive = true)
            reclaimUnusedRetiredMaterials()
            gpuTextures.evictInactiveOnRegionChange()
            if (splitSpecularGpuCacheLazy.isInitialized()) {
                splitSpecularGpuCache.clear()
            }
            if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                splitTransmissionThicknessGpuCache.clear()
            }
            if (ormRepackGpuCacheLazy.isInitialized()) {
                ormRepackGpuCache.clear()
            }
            if (splitClearcoatGpuCacheLazy.isInitialized()) {
                splitClearcoatGpuCache.clear()
            }
            if (splitSheenGpuCacheLazy.isInitialized()) {
                splitSheenGpuCache.clear()
            }
            if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                clearcoatIridescenceGpuCache.clear()
            }
            if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                diffuseTransmissionGpuCache.clear()
            }
            val activeFaces = collectActiveGpuFaces()
            val activeMorphBuffers = collectActiveMorphTargetBuffers()
            primCache.trim(aggressive = true, activeFaces = activeFaces)
            foliageCache.trim(aggressive = true, activeFaces = activeFaces)
            meshCache.trim(aggressive = true, activeFaces = activeFaces)
            riggedMeshCache.trim(aggressive = true, activeFaces = activeFaces)
            sculptCache.trim(aggressive = true, activeFaces = activeFaces)
            primCache.sweepPending(activeFaces) { it.destroy(engine) }
            foliageCache.sweepPending(activeFaces) { it.destroy(engine) }
            meshCache.sweepPending(activeFaces) { it.destroy(engine) }
            riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sharedAvatarMorphTargetBufferCache.sweepPending(activeMorphBuffers) { engine.destroyMorphTargetBuffer(it) }
            sculptCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sweepRetiredJellyDollSilhouetteFaces(activeFaces)
            pickingSupport.clearSculptFaceCache()
        }
    }

    internal fun collectActiveGpuFaces(): Set<GpuFace> {
        with(host) {
            val active: MutableSet<GpuFace> = Collections.newSetFromMap(IdentityHashMap())
            for (d in drawn.values) {
                active.addAll(d.faces)
            }
            for (d in neighborDrawn.values) {
                active.addAll(d.faces)
            }
            staticInstancePool.collectActiveFaces(active)
            preparedStaticCandidateCache.forEachValue { cached ->
                active.addAll(cached.faces)
            }
            hudRenderer.collectActiveFaces(active)
            beaconFace?.let { active.add(it) }
            return active
        }
    }

    internal fun collectActiveMorphTargetBuffers(): Set<MorphTargetBuffer> {
        with(host) {
            val active: MutableSet<MorphTargetBuffer> = Collections.newSetFromMap(IdentityHashMap())
            for (d in drawn.values) {
                d.morphTargetBuffer?.let { active.add(it) }
            }
            for (overlay in avatarSilhouetteOverlays.values) {
                overlay.morphTargetBuffer?.let { active.add(it) }
            }
            return active
        }
    }

    fun collectActiveTextureIds(): Set<UUID> {
        val active = HashSet<UUID>(host.drawn.size * 2)
        collectActiveTextureIdsInto(active)
        return active
    }

    fun collectActiveTextureIdsInto(active: MutableSet<UUID>) {
        with(host) {
            for (d in drawn.values) {
                d.forEachAppliedTextureId { active += it }
            }
            staticInstancePool.collectActiveTextures(active)
            hudRenderer.collectActiveTextures(active)
            terrainCoordinator.collectActiveTextures(active)
            for (d in neighborDrawn.values) {
                for (id in d.applied) if (id != null) active += id
            }
            environmentRenderer.collectActiveTextures(active)
            waterPrimRenderer.collectActiveTextures(active)
            for (i in 0 until particleBatches.size) {
                val slot = particleBatches[i]
                if (slot.boundTexture != null) {
                    active += slot.textureId
                }
            }
            for (i in activeBoundProjectors.indices) {
                active += activeBoundProjectors[i].texture
            }
        }
    }

    fun reclaimRetiredGeometry() {
        with(host) {
            if (primCache.pendingRetirementCount == 0 &&
                foliageCache.pendingRetirementCount == 0 &&
                meshCache.pendingRetirementCount == 0 &&
                riggedMeshCache.pendingRetirementCount == 0 &&
                sharedAvatarMorphTargetBufferCache.pendingRetirementCount == 0 &&
                sculptCache.pendingRetirementCount == 0 &&
                pendingRetiredJellyDollSilhouetteFaces.isEmpty()
            ) {
                return
            }
            val activeFaces = collectActiveGpuFaces()
            val activeMorphBuffers = collectActiveMorphTargetBuffers()
            primCache.sweepPending(activeFaces) { it.destroy(engine) }
            foliageCache.sweepPending(activeFaces) { it.destroy(engine) }
            meshCache.sweepPending(activeFaces) { it.destroy(engine) }
            riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sharedAvatarMorphTargetBufferCache.sweepPending(activeMorphBuffers) { engine.destroyMorphTargetBuffer(it) }
            sculptCache.sweepPending(activeFaces) { it.destroy(engine) }
            val _ = sweepRetiredJellyDollSilhouetteFaces(activeFaces)
        }
    }

    fun reclaimUnusedRetiredMaterials() {
        with(host) {
            val activeNativeObjects = HashSet<Long>(drawn.size * 2)
            for (d in drawn.values) {
                WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity, d.headEntity) { ent ->
                    val ri = rm.getInstance(ent)
                    if (ri == 0) return@forEachEntity
                    val primCount = rm.getPrimitiveCount(ri)
                    for (i in 0 until primCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, i))
                        if (handle != 0L) activeNativeObjects.add(handle)
                    }
                }
            }
            hudRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
            terrainCoordinator.collectActiveMaterialInstances(activeNativeObjects, rm)
            for (d in neighborDrawn.values) {
                WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity) { ent ->
                    val ri = rm.getInstance(ent)
                    if (ri == 0) return@forEachEntity
                    val primCount = rm.getPrimitiveCount(ri)
                    for (i in 0 until primCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, i))
                        if (handle != 0L) activeNativeObjects.add(handle)
                    }
                }
            }
            staticInstancePool.collectActiveMaterialInstances(activeNativeObjects, rm)
            preparedStaticCandidateCache.forEachValue { cached ->
                for (mi in cached.materialInstances) {
                    val handle = safeMaterialNativeObject(mi)
                    if (handle != 0L) activeNativeObjects.add(handle)
                }
            }
            for (ent in parcelOverlayEntities) {
                val ri = rm.getInstance(ent)
                if (ri != 0) {
                    val primCount = rm.getPrimitiveCount(ri)
                    for (i in 0 until primCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, i))
                        if (handle != 0L) activeNativeObjects.add(handle)
                    }
                }
            }
            if (beaconEntity != 0) {
                val beaconRi = rm.getInstance(beaconEntity)
                if (beaconRi != 0) {
                    val beaconPrimCount = rm.getPrimitiveCount(beaconRi)
                    for (i in 0 until beaconPrimCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(beaconRi, i))
                        if (handle != 0L) activeNativeObjects.add(handle)
                    }
                }
            }
            if (!beaconUsesCustomFilamat) {
                val handle = safeMaterialNativeObject(beaconMaterial)
                if (handle != 0L) activeNativeObjects.add(handle)
            }
            for (ent in categoryBeaconEntities) {
                val beaconRi = rm.getInstance(ent)
                if (beaconRi != 0) {
                    val beaconPrimCount = rm.getPrimitiveCount(beaconRi)
                    for (i in 0 until beaconPrimCount) {
                        val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(beaconRi, i))
                        if (handle != 0L) activeNativeObjects.add(handle)
                    }
                }
            }
            for ((cat, mi) in categoryBeaconMaterials) {
                if (categoryBeaconCustomFilamat[cat] != true) {
                    val handle = safeMaterialNativeObject(mi)
                    if (handle != 0L) activeNativeObjects.add(handle)
                }
            }
            physicsOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
            arrayGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
            sitTargetGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
            parcelHighlightOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)
            cubemapGgxPrefilterPass.collectActiveMaterialInstances(activeNativeObjects, rm)
            materials.reclaimUnusedRetired(activeNativeObjects)
        }
    }

    private fun toDiagnosticDrawnMap(): Map<Long, DiagnosticDrawnRecord> {
        with(host) {
            val map = HashMap<Long, DiagnosticDrawnRecord>(drawn.size)
            for ((localId, d) in drawn.entries) {
                val skinningMode = when {
                    d.appliedJellyDoll -> "JellyDoll"
                    d.isGpuSkinned -> "GPU"
                    d.isRiggedAttachment || (d.isAnimesh && d.riggedSkin != null) -> "CPU"
                    d.geometryKind == "AvatarBody" -> "AvatarCPU"
                    else -> "Static"
                }
                val faceSnaps = ArrayList<DiagnosticFaceSnapshot>(d.faces.size)
                for (i in d.faces.indices) {
                    val f = d.faces[i]
                    faceSnaps += DiagnosticFaceSnapshot(
                        faceIndex = f.faceIndex,
                        appearance = d.apps.getOrNull(i),
                        shaderPath = d.appliedShaderPath.getOrElse(i) { "unknown" },
                        hidden = d.appliedHidden.getOrElse(i) { false },
                        alpha = d.appliedFaceAlpha.getOrElse(i) { 1f },
                        textureId = d.applied.getOrNull(i),
                        isBom = d.appliedIsBom.getOrElse(i) { false },
                        pbrAlphaMode = d.appliedPbrAlpha.getOrNull(i),
                    )
                }
                map[localId] = DiagnosticDrawnRecord(
                    localId = localId,
                    worldCenterPos = d.worldCenterPos,
                    worldCenterRot = d.worldCenterRot,
                    appliedScale = d.appliedScale,
                    worldHalfExtents = d.worldHalfExtents,
                    attachmentPointName = d.attachmentPointName,
                    geometryKind = d.geometryKind,
                    meshAssetId = d.meshAssetId,
                    meshLod = d.meshLod,
                    skinningMode = skinningMode,
                    faces = faceSnaps,
                )
            }
            return map
        }
    }

    private fun buildFilamentFacesDiag(
        o: SimObject,
        d: DiagnosticDrawnRecord?,
        includeAllFaces: Boolean,
    ): List<DrawnFaceDiagnostics> {
        with(host) {
            val facesDiag = ArrayList<DrawnFaceDiagnostics>()
            val live = if (d != null) drawn[o.localId] else null
            if (live != null) {
                for (i in live.faces.indices) {
                    val f = live.faces[i]
                    val app = live.apps.getOrNull(i) ?: faceApp(o, f)
                    val pbr = if (o.isAvatar) null else resolvePbrNoFetch(o, f.faceIndex)
                    val texId = live.applied[i] ?: (if (app?.hasTexture == true) app.textureId else null)
                    val resident = texId?.let { gpuTextures.peekAnyResident(it) }
                    val isInv = live.appliedInvisibleTex[i] || AvatarTextureSlots.isInvisibleTexture(texId)
                    val texState = when {
                        texId == null -> "none"
                        isInv -> "invisible_uuid"
                        resident == null -> if (textureFetcherRef.failure(texId) != null) "failed" else "pending"
                        resident.isPreviewMip -> "preview_mip"
                        resident.isFullyTransparent -> "loaded_fully_transparent"
                        else -> "resident"
                    }
                    val rgba = app?.color ?: floatArrayOf(1f, 1f, 1f, 1f)
                    val alphaVal = if (i < live.appliedFaceAlpha.size) live.appliedFaceAlpha[i] else rgba.getOrElse(3) { 1f }
                    facesDiag += DrawnFaceDiagnostics(
                        faceIndex = f.faceIndex,
                        shaderPath = live.appliedShaderPath.getOrElse(i) { "unknown" },
                        hidden = live.appliedHidden.getOrElse(i) { false },
                        colorR = rgba.getOrElse(0) { 1f },
                        colorG = rgba.getOrElse(1) { 1f },
                        colorB = rgba.getOrElse(2) { 1f },
                        alpha = alphaVal,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        repeatU = app?.repeatU ?: 1f,
                        repeatV = app?.repeatV ?: 1f,
                        textureId = texId?.toString(),
                        textureState = texState,
                        isBom = live.appliedIsBom.getOrElse(i) { false },
                        pbrAlphaMode = live.appliedPbrAlpha[i] ?: pbr?.alphaMode?.name,
                        isInvisibleTexUuid = isInv,
                    )
                }
            } else {
                val te = o.textures
                if (te != null) {
                    val distinctIndices = (listOf(0) + te.explicitFaces.sorted()).distinct()
                    val faceIndices = if (includeAllFaces) distinctIndices else distinctIndices.take(8)
                    for (fi in faceIndices) {
                        val app = te.face(fi)
                        val pbr = if (o.isAvatar) null else resolvePbrNoFetch(o, fi)
                        val texId = effectiveBaseColorTexture(
                            pbr,
                            if (app.hasTexture) app.textureId else null,
                            o.mediaTextureIds.getOrNull(fi)?.takeUnless { it == FaceAppearance.NULL_ID },
                        )
                        val isInv = AvatarTextureSlots.isInvisibleTexture(texId)
                        val resident = texId?.let { gpuTextures.peekAnyResident(it) }
                        val texState = when {
                            texId == null -> "none"
                            isInv -> "invisible_uuid"
                            resident == null -> if (textureFetcherRef.failure(texId) != null) "failed" else "pending"
                            resident.isPreviewMip -> "preview_mip"
                            resident.isFullyTransparent -> "loaded_fully_transparent"
                            else -> "resident"
                        }
                        facesDiag += DrawnFaceDiagnostics(
                            faceIndex = fi,
                            shaderPath = "not_drawn",
                            hidden = false,
                            colorR = app.color.getOrElse(0) { 1f },
                            colorG = app.color.getOrElse(1) { 1f },
                            colorB = app.color.getOrElse(2) { 1f },
                            alpha = app.color.getOrElse(3) { 1f },
                            fullbright = app.fullbright,
                            glow = app.glow,
                            repeatU = app.repeatU,
                            repeatV = app.repeatV,
                            textureId = texId?.toString(),
                            textureState = texState,
                            isBom = false,
                            pbrAlphaMode = pbr?.alphaMode?.name,
                            isInvisibleTexUuid = isInv,
                        )
                    }
                }
            }
            return facesDiag
        }
    }

    fun baseColorSpaceForFace(
        hud: Boolean,
        fullbright: Boolean,
        glow: Float,
        allowLitBlend: Boolean,
        faceAlpha: Float,
        isBom: Boolean,
        textureHasAlpha: Boolean,
        textureFullyTransparent: Boolean,
        pbr: ResolvedPbr?,
        legacyMat: LegacyMaterial?,
    ): TextureColorSpace = with(host) {
        resolveBaseColorSpaceForFace(
            hud = hud,
            fullbright = fullbright,
            glow = glow,
            allowLitBlend = allowLitBlend,
            faceAlpha = faceAlpha,
            isBom = isBom,
            textureHasAlpha = textureHasAlpha,
            textureFullyTransparent = textureFullyTransparent,
            pbr = pbr,
            legacyMat = legacyMat,
        )
    }

    fun buildDiagnosticRayTargetsOnMainThread(pose: CameraPose, fov: Float): List<SharedPendingRayTarget> {
        with(host) {
            val selfLocalId = resolveLiveSelfAvatar(session.scene, session.selfId)?.localId
            return SharedSceneDiagnostics.buildDiagnosticRayTargets(
                session = session,
                drawn = toDiagnosticDrawnMap(),
                pose = pose,
                fov = fov,
                culler = frustumCuller,
                selfLocalId = selfLocalId,
                lodFactor = lodFactor,
                waterHiddenLocalIds = waterHiddenLocalIds,
                peekResidentTexture = ::peekDiagnosticTextureInfo,
                textureFetcher = textureFetcherRef,
                meshes = meshes,
                sculpts = sculpts,
                extraFaceBuilder = ::buildFilamentFacesDiag,
            )
        }
    }

    /**
     * Captures all currently drawn entities and all in-sight / proximate / culled scene objects,
     * auto-labeling likely viewport blockers, white/untextured shaders, zero-alpha faces,
     * attachments, and geometry anomalies for live UI inspection and Markdown export.
     */
    fun captureSceneDiagnostics(
        includeMeshIntegrityCheck: Boolean,
        includeAllRegionObjects: Boolean,
    ): SceneDiagnosticsSnapshot {
        with(host) {
            val selfLocalId = resolveLiveSelfAvatar(session.scene, session.selfId)?.localId
            val activeToneMapper = appliedCinematicGrade?.toneMapper ?: CinematicLook.resolveForSky(cinematicLook, latestEnvSample.sky).toneMapper
            val postPlan = appliedPostProcessPlan ?: FilamentRenderPolicy.resolvePostProcess(
                glowOn = glowOn,
                auroraSettings = auroraSettings,
                auroraFrame = latestAuroraFrame,
                filter = renderDebugFilter,
                powerPolicy = currentPowerLoadPolicy(),
                toneMapper = activeToneMapper,
            )
            val fogPlan = appliedViewFogPlan
            val pipelineTelemetry = RenderPipelineTelemetry(
                backendLabel = stats.engineLabel,
                postProcessingEnabled = postPlan.postProcessingEnabled,
                toneMapping = appliedCinematicGrade?.let { FilamentRenderPolicy.toneMappingLabel(it.toneMapper) }
                    ?: postPlan.toneMappingLabel,
                bloomEnabled = postPlan.bloomEnabled,
                bloomStrength = postPlan.bloomStrength,
                bloomLevels = postPlan.bloomLevels,
                bloomHighlightClamp = postPlan.bloomHighlightClamp,
                viewFogEnabled = fogPlan?.enabled == true,
                viewFogIblColor = fogPlan?.fogColorFromIbl == true,
                dynamicResolutionEnabled = FilamentRenderPolicy.resolveDynamicResolutionEnabled(
                    userEnabled = dynamicResolutionEnabled,
                    filter = renderDebugFilter,
                ),
                maxRenderScalePercent = stats.maxRenderScalePercent,
                auroraSkyActive = environmentRenderer.isAuroraSkyActive,
                godRaysActive = environmentRenderer.isGodRaysActive,
                godRaysStrength = environmentRenderer.activeGodRaysStrength,
                refractionPassActive = refractionPassActiveNow,
                shaderVariantsWarmed = materials.warmedVariantCount,
                shaderVariantsScheduled = materials.scheduledWarmupCount,
                skipFrameIdleCount = skipFrameStats.idleCount,
                skipFrameSpuriousCount = skipFrameStats.spuriousCount,
                skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
                skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
            )
            refreshVisibleDrawLoadForTelemetrySnapshot()
            val pacingSnapshot = frameTelemetry.snapshot()
            return SharedSceneDiagnostics.buildSnapshot(
                session = session,
                drawn = toDiagnosticDrawnMap(),
                pose = lastCameraPose,
                fov = fovDegrees,
                cameraModeLabel = cameraRig.mode.label,
                drawDist = drawDistanceMeters,
                culler = frustumCuller,
                filter = renderDebugFilter,
                selfLocalId = selfLocalId,
                lodFactor = lodFactor,
                particlesCount = stats.particles,
                lightsCount = lightEntities.size,
                skyEnabled = environmentRenderer.isSkyVisible,
                cloudsActive = environmentRenderer.isCloudsActive,
                starsActive = environmentRenderer.isStarsActive,
                terrainActive = terrain.isVisibleInScene,
                waterActive = environmentRenderer.isWaterVisible,
                materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList()),
                waterHiddenLocalIds = waterHiddenLocalIds,
                isJellyDolled = avatarRenderer::isJellyDolled,
                peekResidentTexture = ::peekDiagnosticTextureInfo,
                textureFetcher = textureFetcherRef,
                meshes = meshes,
                sculpts = sculpts,
                includeMeshIntegrityCheck = includeMeshIntegrityCheck,
                includeAllRegionObjects = includeAllRegionObjects,
                extraFaceBuilder = ::buildFilamentFacesDiag,
                pipelineTelemetry = pipelineTelemetry,
                frameTelemetry = frameTelemetry.toDiagnosticsTelemetry(
                    fps = stats.fps,
                    targetFps = stats.targetFps,
                    meanFrameMs = stats.frameTimeMs,
                    snapshot = pacingSnapshot,
                ),
                uiFrameTelemetry = frameTelemetry.toUiDiagnosticsTelemetry(
                    snapshot = pacingSnapshot,
                ),
                materialFetcher = materialFetcher,
                sharedPool = sharedPool,
                thermalGovernor = framePacing.buildThermalGovernorTelemetry(
                    displayPowerMonitor.telemetry.value.powerState,
                ),
                gpuTextureEvictions = gpuTextures.gpuTextureEvictions,
                gpuTextureEvictedBytes = gpuTextures.gpuTextureEvictedBytes,
            )
        }
    }

    @androidx.annotation.VisibleForTesting
    fun setThermalOverrideForTesting(override: DevicePowerDisplayMonitor.ThermalSensorOverride?) {
        with(host) {
            displayPowerMonitor.setThermalOverrideForTesting(override)
            vsyncDirty = true
        }
    }
}

/**
 * Pure-Kotlin coordinator for aggressive neighbor eviction during Filament
 * [WorldRendererDiagnosticsDelegate.drainPendingTrim].
 *
 * Tears down neighbor terrains and neighbor objects and activates [neighborTrimCooldown] before
 * GPU texture, material, and geometry active-set sweeps run so evicted neighbor resources are not
 * pinned across [MemoryTrimTier.AGGRESSIVE] trims.
 */
internal fun runFilamentAggressiveNeighborTrimEviction(
    tier: MemoryTrimTier,
    nowNanos: Long,
    neighborTrimCooldown: NeighborTrimCooldown,
    destroyAllNeighborTerrains: () -> Unit,
    destroyAllNeighborObjects: () -> Unit,
): Boolean {
    if (!tier.isAggressive) return false
    destroyAllNeighborTerrains()
    destroyAllNeighborObjects()
    neighborTrimCooldown.activate(nowNanos)
    return true
}
