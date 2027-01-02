package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import com.google.android.filament.EntityManager

internal fun WorldRenderer.destroyWorldRenderer() {
    if (destroyed) return
    destroyed = true
    cubemapCapture.onLifecycleStoppedOrDestroyed()
    clearFirstFrameCallback()
    firstFrameGate.markDestroyed()
    regionFirstFrameGate.markDestroyed()
    trimDispatcher.cancel()
    cancelPendingMaterialWarmups()
    val recorder = videoRecorder
    videoRecorder = null
    attachedSurface?.holder?.removeCallback(this)
    attachedSurface = null
    detachExternalDisplay()
    viewportPicker.shutdown()
    scratchLifecycleCoordinator.onDestroy()
    geometryWorker.shutdown()
    clearReadyFlexGeometry()
    cachedHeightmapSnapshot = null
    cachedHeightmapSnapshotVersion = -1
    pickingSupport.clearSculptFaceCache()
    stop()
    frameMetricsBridge.destroy()
    pssSampler.destroy()
    performanceHintController.close()
    val _ = destroyFilamentRendererBounded(
        timeoutNanos = resolveWorldDestroyFlushTimeoutNanos(postProcessingSupported = postProcessingSupported),
        flushAndWait = { ns -> engine.flushAndWait(ns) },
        hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
        onInitialFlushTimeout = { waitedNanos ->
            android.util.Log.w(
                "WorldRenderer",
                "Filament engine.flushAndWait($waitedNanos ns) timed out during renderer destroy",
            )
        },
        onPostSwapChainFlushTimeout = { waitedNanos ->
            android.util.Log.w(
                "WorldRenderer",
                "Filament engine.flushAndWait($waitedNanos ns) timed out during renderer swapchain destroy",
            )
        },
        destroySceneResources = {
            if (recorder?.destroy() == false) {
                return@destroyFilamentRendererBounded false
            }
            for (d in drawn.values) destroyDrawn(d)
            drawn.clear()
            destroyAllNeighborObjects()
            textureDependencyIndex.clear()
            neighborTrimCooldown.clear()
            ownedDrawnGeometryTracker.clear()
            preparedStaticCandidateCache.clear()
            staticInstancePool.destroyAll()
            readyAttachmentsVersion++
            animatedDrawnIds.clear()
            flexDrawnIds.clear()
            texAnimDrawnIds.clear()
            clearMultiFaceBlendTracking()
            cpuSkinRequiredIds.clear()
            hasPendingStreams = false
            lastMaterialCompletionVersion = -1L
            lastLegacyMaterialCompletionVersion = -1L
            if (beaconEntity != 0) {
                if (beaconAddedToScene) scene.remove(beaconEntity)
                engine.destroyEntity(beaconEntity)
                EntityManager.get().destroy(beaconEntity)
                beaconEntity = 0
            }
            destroyCategoryBeaconResources()
            destroyObjectUpdateBlipResources()
            objectUpdateBlipFace?.destroy(engine)
            objectUpdateBlipFace = null
            physicsOverlayRenderer.destroy(engine, scene)
            arrayGhostOverlayRenderer.destroy(engine, scene)
            sitTargetGhostOverlayRenderer.destroy(engine, scene)
            parcelHighlightOverlayRenderer.destroy(engine, scene)
            renderMetadataOverlayRenderer.destroy(engine, scene)
            beaconFace?.destroy(engine)
            beaconFace = null
            if (beaconUsesCustomFilamat) {
                beaconMaterial?.let { engine.destroyMaterialInstance(it) }
            }
            beaconMaterial = null
            beaconUsesCustomFilamat = false
            clearParcelOverlayRenderables(resetSyncState = true)
            for (avId in avatarSilhouetteOverlays.keys.toList()) destroyAvatarSilhouetteOverlay(avId)
            for (avId in loadingAvatarSilhouetteMaterials.keys.toList()) destroyLoadingAvatarSilhouetteMaterial(avId)
            avatarRevealCoordinator.clear()
            pendingRiggedAttachmentOwners.clear()
            avatarRenderer.clear()
            ownerTransformCache.clear()
            hudRenderer.destroy()
            for (localId in lightEntities.keys.toList()) destroyLightEntity(localId)
            lightFader.reset()
            lightSyncGate.invalidate()
            lastSyncedLightSpecs.clear()
            clearLightSyncScratch()
            primCache.destroyAll { it.destroy(engine) }
            foliageCache.destroyAll { it.destroy(engine) }
            meshCache.destroyAll { it.destroy(engine) }
            riggedMeshCache.destroyAll { it.destroy(engine) }
            DeferredSharedBufferRetirement.destroyAll(
                current = jellyDollSilhouetteFaces,
                pendingRetirement = pendingRetiredJellyDollSilhouetteFaces,
                setCurrent = { jellyDollSilhouetteFaces = it },
            ) { it.destroy(engine) }
            sharedAvatarMorphTargetBufferCache.destroyAll { engine.destroyMorphTargetBuffer(it) }
            riggedCompactedActiveJoints.clear()
            riggedCompactedJointBounds.clear()
            sculptCache.destroyAll { it.destroy(engine) }
            destroyParticleBatches(touchTextures = false)
            particleStepCoordinator.clear()
            particleStepBatches.clear()
            predictivePreloadCoordinator.clearWarmQueue()
            if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
                sharedPool.textureStreamer.onTexturePooled = null
            }
            gpuTextures.onBeforeDestroyTexture = null
            // Destroy all renderers and MaterialInstances BEFORE gpuTextures.destroy() so Filament
            // never observes a live MaterialInstance referencing a destroyed Texture.
            bindWaterRefractionMap(null)
            bindParticleSceneDepthMap(null)
            terrainCoordinator.destroyAll()
            sharedTerrainPbrResources.destroy(engine)
            environmentRenderer.destroy()
            visionSphereOverlay.destroy()
            weatherRenderer.destroy()
            scene.skybox = null
            studioSkybox?.let { engine.destroySkybox(it) }
            studioSkybox = null
            pendingHiResSnapshotCapture.getAndSet(null)?.let { req ->
                req.cancelled.set(true)
                req.finish(null)
            }
            inFlightOffscreenSnapshotResources.drainAndReleaseAll { res ->
                res.release(engine, textureDestroyer)
            }
            view.colorGrading = null
            secondaryViews.forEachActive { _, secondaryView ->
                secondaryView.colorGrading = null
            }
            appliedColorGrading?.let { engine.destroyColorGrading(it) }
            appliedColorGrading = null
            appliedColorGradingKey = null
            lastColorGradingInputChangeNanos = null
            lookCompareDelegate.destroy(engine)
            engine.destroyColorGrading(neutralFallbackColorGrading)
            waterPrimRenderer.destroy()
            waterPrimSyncCache.clear()
            refractionPass.destroy()
            sceneDepthPass.destroy()
            godRaysPass.destroy()
            refractionPassLeft?.destroy()
            refractionPassLeft = null
            refractionPassRight?.destroy()
            refractionPassRight = null
            ibl.destroy(engine, scene)
            activeLocalProbeTexture = null
            activeLocalProbeSh = null
            materials.unbindLocalBoxProbeToWhiteCubemap()
            localProbeCapturePass.destroy()
            reflections.destroy(engine, scene) // destroys the skybox (flat or cubemap), then its texture
            cubemapGgxPrefilterPass.destroy()
            unbindAndReleaseProjectorGoboAtlas()
            val arLayerFlushed = arCoreSceneLayer?.destroy() ?: true
            arCoreSceneLayer = null
            arCoreEglBridge?.release()
            arCoreEglBridge = null
            arCoreSessionActive = false
            arCoreConsecutiveTransferErrors = 0
            arCoreCustomProjection = null
            arCoreLightingOverrideActive = false
            if (!arLayerFlushed) {
                return@destroyFilamentRendererBounded false
            }
            for (i in studioLightEntities.indices) {
                val entity = studioLightEntities[i]
                if (entity != 0) {
                    scene.remove(entity)
                    lm.destroy(entity)
                    engine.destroyEntity(entity)
                    EntityManager.get().destroy(entity)
                    studioLightEntities[i] = 0
                }
            }
            _studioLightThermalCapActive.value = false
            scene.remove(sunEntity)
            engine.destroyEntity(sunEntity)
            EntityManager.get().destroy(sunEntity)
            materials.destroy()
            if (legacyBumpCacheLazy.isInitialized()) {
                legacyBumpCache.destroy()
            }
            if (splitSpecularGpuCacheLazy.isInitialized()) {
                splitSpecularGpuCache.onBeforeDestroyTexture = null
                splitSpecularGpuCache.destroy()
            }
            if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                splitTransmissionThicknessGpuCache.onBeforeDestroyTexture = null
                splitTransmissionThicknessGpuCache.destroy()
            }
            if (ormRepackGpuCacheLazy.isInitialized()) {
                ormRepackGpuCache.onBeforeDestroyTexture = null
                ormRepackGpuCache.destroy()
            }
            if (splitClearcoatGpuCacheLazy.isInitialized()) {
                splitClearcoatGpuCache.onBeforeDestroyTexture = null
                splitClearcoatGpuCache.destroy()
            }
            if (splitSheenGpuCacheLazy.isInitialized()) {
                splitSheenGpuCache.onBeforeDestroyTexture = null
                splitSheenGpuCache.destroy()
            }
            if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                clearcoatIridescenceGpuCache.onBeforeDestroyTexture = null
                clearcoatIridescenceGpuCache.destroy()
            }
            if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                diffuseTransmissionGpuCache.onBeforeDestroyTexture = null
                diffuseTransmissionGpuCache.destroy()
            }
            planarMirrorPass.destroy()
            waterPlanarReflectionPass.destroy()
            projectorShadowPass.destroy()
            gpuTextures.destroy()
            pendingHdrCapture.getAndSet(null)?.let { req ->
                req.cancelled.set(true)
                req.finish(null)
            }
            inFlightHdrResources.drainAndReleaseAll { res ->
                res.release(engine, textureDestroyer)
            }
            true
        },
        abandonResourcesCpuOnly = {
            val _ = recorder?.destroy(abandonSwapChain = true)
            abandonStalledEngineOnDestroy()
        },
        flushAllTextures = { textureDestroyer.flushAll() },
        destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
        abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
        releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
        destroyEngineAndCoreHandles = {
            secondaryViews.releaseAll()
            view.scene = null
            view.camera = null
            view.renderTarget = null
            engine.destroyView(view)
            engine.destroyScene(scene)
            engine.destroyRenderer(renderer)
            engine.destroyCameraComponent(cameraEntity)
            EntityManager.get().destroy(cameraEntity)
            engine.destroy()
        },
        onAbandonStalledBackend = { stage ->
            teardownAbandoned = true
            secondaryViews.abandonAll()
            inFlightHdrResources.abandonAll()
            inFlightOffscreenSnapshotResources.abandonAll()
            android.util.Log.e(
                "WorldRenderer",
                "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
            )
        },
    )
}

/**
 * Emergency CPU-only teardown used when `engine.flushAndWait` timed out at the start of
 * [WorldRenderer.destroy] because Filament's backend thread is wedged: clears Kotlin
 * caches/listeners and stops worker threads without enqueuing native `Engine.destroy*`
 * calls onto a stalled Filament command buffer.
 */
internal fun WorldRenderer.abandonStalledEngineOnDestroy() {
    teardownAbandoned = true
    secondaryViews.abandonAll()
    drawn.clear()
    clearNeighborRenderablesCpuOnly()
    textureDependencyIndex.clear()
    sharedTerrainPbrResources.clearCpuOnly()
    ownedDrawnGeometryTracker.clear()
    preparedStaticCandidateCache.clear()
    readyAttachmentsVersion++
    animatedDrawnIds.clear()
    flexDrawnIds.clear()
    texAnimDrawnIds.clear()
    clearMultiFaceBlendTracking()
    cpuSkinRequiredIds.clear()
    hasPendingStreams = false
    lastMaterialCompletionVersion = -1L
    lastLegacyMaterialCompletionVersion = -1L
    beaconEntity = 0
    beaconFace = null
    beaconMaterial = null
    beaconUsesCustomFilamat = false
    avatarSilhouetteOverlays.clear()
    loadingAvatarSilhouetteMaterials.clear()
    avatarRevealCoordinator.clear()
    pendingRiggedAttachmentOwners.clear()
    avatarRenderer.clearCpuOnly()
    ownerTransformCache.clear()
    lightEntities.clear()
    lightFader.reset()
    lightSyncGate.invalidate()
    lastSyncedLightSpecs.clear()
    clearLightSyncScratch()
    particleBatches.clear()
    particleStepCoordinator.clear()
    particleStepBatches.clear()
    predictivePreloadCoordinator.clearWarmQueue()
    if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
        sharedPool.textureStreamer.onTexturePooled = null
    }
    gpuTextures.onBeforeDestroyTexture = null
    studioSkybox = null
    appliedColorGrading = null
    appliedColorGradingKey = null
    lastColorGradingInputChangeNanos = null
    waterPrimSyncCache.clear()
    refractionPassLeft = null
    refractionPassRight = null
    activeLocalProbeTexture = null
    activeLocalProbeSh = null
    reflections.shutdownWorkerOnly()
    studioLightEntities.fill(0)
    _studioLightThermalCapActive.value = false
    pendingHdrCapture.getAndSet(null)?.let { req ->
        req.cancelled.set(true)
        req.finish(null)
    }
    inFlightHdrResources.abandonAll()
    pendingHiResSnapshotCapture.getAndSet(null)?.let { req ->
        req.cancelled.set(true)
        req.finish(null)
    }
    inFlightOffscreenSnapshotResources.abandonAll()
    arCoreSceneLayer = null
    arCoreEglBridge?.release()
    arCoreEglBridge = null
    arCoreSessionActive = false
    arCoreConsecutiveTransferErrors = 0
    arCoreCustomProjection = null
    arCoreLightingOverrideActive = false
}

internal fun WorldRenderer.destroyDrawnSkinningBuffer(d: Drawn) {
    val slice = d.skinningSlice
    if (slice != null) {
        d.skinningSlice = null
        d.skinningBuffer = null
        d.skinningBufferOffset = 0
        avatarRenderer.releaseAttachmentSkinningSlice(slice)
        return
    }
    d.skinningBuffer?.let { sb ->
        d.skinningBuffer = null
        d.skinningBufferOffset = 0
        engine.destroySkinningBuffer(sb)
    }
}

internal fun WorldRenderer.finishDestroyDrawnBody(
    d: Drawn,
    destroyAvatarSilhouetteResources: (Long) -> Unit,
) {
    destroyDrawnSkinningBuffer(d)
    untrackMultiFaceBlendDrawn(d)
    d.blendEntity = 0
    d.headEntity = 0
    d.blendOrderEntity = 0
    d.appliedBlendOrders = null
    d.blendOrderState = null
    if (d.isolatedMaterialKey != 0L) {
        val _ = materials.retireIsolated(d.isolatedMaterialKey)
    }
    if (d.mirrorLocalId != 0L) {
        val _ = materials.retireMirror(d.mirrorLocalId)
    }
    val avOwnerId = d.ownerAvatarLocalId
    if (avOwnerId != null && !d.isBodyAttachment) {
        destroyAvatarSilhouetteResources(avOwnerId)
    }
    for (i in d.faces.indices) {
        if (d.ownsFace(i)) {
            d.faces[i].destroy(engine)
        }
    }
}
