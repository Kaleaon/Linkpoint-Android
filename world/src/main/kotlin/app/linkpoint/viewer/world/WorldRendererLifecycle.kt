package app.linkpoint.viewer.world

import android.content.Context
import android.os.Process
import android.view.SurfaceHolder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.core.scene.sunShadowsEnabled
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import com.google.android.filament.Engine
import com.google.android.filament.LightManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.View

internal fun createWorldFilamentEngineInitResult(
    context: Context,
    requestedFilamentApi: FilamentBackendApi,
    deviceTier: DeviceTier,
    memoryBudgetProfile: MemoryBudgetProfile,
    onResolvedSoftwareOpenGlEs: (Boolean) -> Unit = {},
): FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
    requestedApi = requestedFilamentApi,
    createEngine = { api ->
        val isSoftwareGles = api == FilamentBackendApi.OPENGL_ES &&
            !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context)
        onResolvedSoftwareOpenGlEs(isSoftwareGles)
        FilamentEngineConfigFactory.createEngine(
            api = api,
            deviceTier = deviceTier,
            memoryBudgetProfile = memoryBudgetProfile,
            workload = FilamentEngineWorkload.WORLD,
            isSoftwareOpenGlEs = isSoftwareGles,
        )
    },
    onVulkanInitFailed = { t ->
        android.util.Log.w("WorldRenderer", "Filament Vulkan init failed; falling back to OpenGL ES", t)
    },
    isAsynchronousModeEnabled = { engine -> engine.isAsynchronousModeEnabled() },
)

internal fun WorldRenderer.createSwapChainCoordinator(): SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
    flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
    destroySwapChain = { sc ->
        clearFirstFrameCallbackIfMatches(sc)
        engine.destroySwapChain(sc)
    },
    scheduleDeferredDrain = { delayMs ->
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
    },
    cancelDeferredDrain = {
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
    },
)

internal inline fun invalidatePackedPbrFaceState(
    drawnEntries: Iterable<Drawn>,
    packedFlags: (Drawn) -> BooleanArray,
    resetMasks: (Drawn, Int) -> Unit = { _, _ -> },
) {
    for (d in drawnEntries) {
        val flags = packedFlags(d)
        var cleared = false
        for (i in flags.indices) {
            if (flags[i]) {
                flags[i] = false
                resetMasks(d, i)
                cleared = true
            }
        }
        if (cleared) {
            d.staticSingletonSynced = false
        }
    }
}

internal fun WorldRenderer.createSplitSpecularGpuCache(): FilamentSplitSpecularCache = FilamentSplitSpecularCache(
    engine = engine,
    supportsSrgb8A8 = syntheticPbrFormatProfile.supportsSrgb8A8,
    supportsSrgbAstc4x4 = syntheticPbrFormatProfile.supportsSrgbAstc4x4,
    supportsSrgbEtc2Rgba8 = syntheticPbrFormatProfile.supportsSrgbEtc2Rgba8,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuSplitSpecularCacheEntries,
    maxBytes = lastResolvedBudget.gpuSplitSpecularCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedSpecularPacked },
            resetMasks = { d, i -> d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createSplitTransmissionThicknessGpuCache(): FilamentSplitTransmissionThicknessCache = FilamentSplitTransmissionThicknessCache(
    engine = engine,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuSplitTransmissionThicknessCacheEntries,
    maxBytes = lastResolvedBudget.gpuSplitTransmissionThicknessCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedTransmissionThicknessPacked },
            resetMasks = { d, i -> d.appliedTransmissionThicknessChannelMask[i] = 0f },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createOrmRepackGpuCache(): FilamentOrmRepackCache = FilamentOrmRepackCache(
    engine = engine,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuOrmRepackCacheEntries,
    maxBytes = lastResolvedBudget.gpuOrmRepackCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedOrmPacked },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createSplitClearcoatGpuCache(): FilamentSplitClearcoatCache = FilamentSplitClearcoatCache(
    engine = engine,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuSplitClearcoatCacheEntries,
    maxBytes = lastResolvedBudget.gpuSplitClearcoatCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedClearcoatPacked },
            resetMasks = { d, i -> d.appliedClearcoatChannelMask[i] = 0f },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createSplitSheenGpuCache(): FilamentSplitSheenCache = FilamentSplitSheenCache(
    engine = engine,
    supportsSrgb8A8 = syntheticPbrFormatProfile.supportsSrgb8A8,
    supportsSrgbAstc4x4 = syntheticPbrFormatProfile.supportsSrgbAstc4x4,
    supportsSrgbEtc2Rgba8 = syntheticPbrFormatProfile.supportsSrgbEtc2Rgba8,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuSplitSheenCacheEntries,
    maxBytes = lastResolvedBudget.gpuSplitSheenCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedSheenPacked },
            resetMasks = { d, i -> d.appliedSheenChannelMask[i] = 0f },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createClearcoatIridescenceGpuCache(): FilamentClearcoatIridescenceCache = FilamentClearcoatIridescenceCache(
    engine = engine,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuClearcoatIridescenceCacheEntries,
    maxBytes = lastResolvedBudget.gpuClearcoatIridescenceCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedClearcoatIridescencePacked },
            resetMasks = { d, i ->
                d.appliedIridescenceChannelMask[i] = 0f
                d.appliedClearcoatChannelMask[i] = 0f
            },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.createDiffuseTransmissionGpuCache(): FilamentDiffuseTransmissionCache = FilamentDiffuseTransmissionCache(
    engine = engine,
    supportsSrgb8A8 = syntheticPbrFormatProfile.supportsSrgb8A8,
    supportsSrgbAstc4x4 = syntheticPbrFormatProfile.supportsSrgbAstc4x4,
    supportsSrgbEtc2Rgba8 = syntheticPbrFormatProfile.supportsSrgbEtc2Rgba8,
    textureDestroyer = textureDestroyer,
    maxEntries = lastResolvedBudget.gpuDiffuseTransmissionCacheEntries,
    maxBytes = lastResolvedBudget.gpuDiffuseTransmissionCacheBytes,
    stagingPool = sharedPool.textureStagingPool,
).also { cache ->
    cache.onBeforeDestroyTexture = { oldTexture ->
        materials.onBeforeDestroyTexture(
            oldTexture = oldTexture,
            replacement = null,
            replacementRequiresShaderSrgbDecode = false,
            replacementIsRg8 = false,
        )
        invalidatePackedPbrFaceState(
            drawnEntries = drawn.values,
            packedFlags = { it.appliedDiffuseTransmissionPacked },
            resetMasks = { d, i -> d.appliedDiffuseTransmissionChannelMask[i] = 0f },
        )
        forceSync = true
    }
}

internal fun WorldRenderer.initializeWorldRenderer() {
    sharedPool.configureSyntheticPbrCompression(
        syntheticPbrFormatProfile.toPackCompressionConfig(
            blockCompressor = NativeTextureCompressor.takeIf { it.isAvailable },
        ),
    )
    view.scene = scene
    view.camera = camera
    // A View shows only layer 0 by default — water entities live on layer 1,
    // planar mirror prims live on layer 2, non-shadow-casting effects/translucent
    // prims live on layer 3, and mono screen-space overlays (god rays) live on
    // layer 4, so opt the main View into all four (see WaterRenderLayers).
    view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, true)
    view.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, true)
    view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
    view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, true)
    view.setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, false)
    view.shadowType = View.ShadowType.PCF
    view.isShadowingEnabled = sunShadowsEnabled(effectiveShadowDetail)
    view.colorGrading = neutralFallbackColorGrading
    view.isPostProcessingEnabled = postProcessingSupported
    frameTelemetry.setGpuDurationSource(
        resolveFilamentGpuDurationSource(shouldUseNativeFirstFrameCallback(postProcessingSupported)),
    )
    val initialPowerPolicy = currentPowerLoadPolicy()
    view.isScreenSpaceRefractionEnabled = FilamentRenderPolicy.resolveScreenSpaceRefractionEnabled(
        postProcessingSupported = postProcessingSupported,
        deviceTier = deviceTier,
        batterySaverEnabled = initialPowerPolicy.batterySaverEnabled,
        thermalThrottling = initialPowerPolicy.thermalThrottling,
        conserveMode = initialPowerPolicy.conserveMode,
        hasRefractiveMaterials = true,
    )
    view.antiAliasing = if (postProcessingSupported) View.AntiAliasing.FXAA else View.AntiAliasing.NONE
    view.dithering = if (postProcessingSupported && RenderTierPolicy.forTier(deviceTier).dithering == FilamentDithering.TEMPORAL) {
        View.Dithering.TEMPORAL
    } else {
        View.Dithering.NONE
    }
    scene.skybox = reflections.activeSkybox
    LightManager.Builder(LightManager.Type.DIRECTIONAL)
        .color(lighting.lightColor[0], lighting.lightColor[1], lighting.lightColor[2])
        .intensity(WorldRenderer.SUN_INTENSITY)
        .direction(-lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2])
        // Shadowless at build: the first syncEnvironment applies the
        // Filament CSM options (design §6, E-7, [syncSunShadows]) once
        // the viewport is known, and toggles the caster with
        // setShadowCaster whenever the detail level flips.
        .castShadows(false)
        .build(engine, sunEntity)
    scene.addEntity(sunEntity)
    gpuTextures.collectActiveTextureIds = ::collectActiveTextureIds
    gpuTextures.collectActiveTextureIdsInto = ::collectActiveTextureIdsInto
    gpuTextures.onBeforeDestroyTexture = { textureId, oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8 ->
        materials.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode, replacementIsRg8)
        environmentRenderer.onBeforeDestroyTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)
        waterPrimRenderer.onBeforeDestroyTexture(oldTexture, replacement)
        terrain.onBeforeDestroyTexture(oldTexture, replacement)
        rebindParticleBatchTexture(oldTexture, replacement, replacementRequiresShaderSrgbDecode)
        if (replacement == null) {
            invalidateEvictedTexture(textureId)
            if (ormRepackGpuCacheLazy.isInitialized()) {
                val _ = ormRepackGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = ormRepackPackCache.evictBySourceTextureId(textureId)
            if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
                val _ = clearcoatIridescenceGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = clearcoatIridescencePackCache.evictBySourceTextureId(textureId)
            if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
                val _ = diffuseTransmissionGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = diffuseTransmissionPackCache.evictBySourceTextureId(textureId)
            if (splitSpecularGpuCacheLazy.isInitialized()) {
                val _ = splitSpecularGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = splitSpecularPackCache.evictBySourceTextureId(textureId)
            if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
                val _ = splitTransmissionThicknessGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = splitTransmissionThicknessPackCache.evictBySourceTextureId(textureId)
            if (splitClearcoatGpuCacheLazy.isInitialized()) {
                val _ = splitClearcoatGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = splitClearcoatPackCache.evictBySourceTextureId(textureId)
            if (splitSheenGpuCacheLazy.isInitialized()) {
                val _ = splitSheenGpuCache.evictBySourceTextureId(textureId)
            }
            val _ = splitSheenPackCache.evictBySourceTextureId(textureId)
            if (activeBoundProjectors.any { it.texture == textureId }) {
                lightSyncGate.invalidate()
            }
        }
    }
    sharedPool.textureStreamer.onTexturePooled = sharedTexturePooledListener
    syncDynamicResolution()
    syncVSyncAndDisplayInfo()
    syncCameraExposure()
    syncGlow()
    syncQualityPostOptions()
    warmCoreMaterialVariants()
}

internal fun WorldRenderer.createExternalSurfaceCallback(): SurfaceHolder.Callback = object : SurfaceHolder.Callback {
    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
        if (holder.surface.isValid) {
            lastBackgroundWarmupNanos = 0L
            framePacing.resetPresentedTimestamp()
            externalDisplayMirrorPacer.reset()
            var creationFailed = false
            val _ = swapChainCoordinator.onExternalSurfaceCreated {
                createSwapChainGuarded(
                    isDestroyed = destroyed || externalSurfaceView?.holder !== holder,
                    isSurfaceValid = holder.surface.isValid,
                    create = {
                        engine.createSwapChain(holder.surface, SwapChainFlags.CONFIG_DEFAULT)
                    },
                    onFailure = { t ->
                        creationFailed = true
                        android.util.Log.w("WorldRenderer", "Failed to create external Filament SwapChain", t)
                        externalViewportWidth = 0
                        externalViewportHeight = 0
                        onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
                    },
                )
            }
            val hasExternalSwapChainOrPending =
                swapChainCoordinator.externalSwapChain != null || swapChainCoordinator.hasPendingExternalCreate
            if (creationFailed || !hasExternalSwapChainOrPending) return
            val sv = externalSurfaceView
            if (sv != null && sv.width > 0 && sv.height > 0) {
                externalViewportWidth = sv.width
                externalViewportHeight = sv.height
            }
            if (externalDisplayOnlyMode) {
                displayPowerMonitor.updateDisplay(externalDisplay ?: sv?.display)
            }
            surfaceFrameRateApplier.reset()
            vsyncDirty = true
            onExternalSurfaceReadyChanged?.invoke(
                externalViewportWidth > 0 && externalViewportHeight > 0,
                externalViewportWidth,
                externalViewportHeight,
            )
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
        // A positive resize can follow a failed native creation or deferred hot-unplug.
        // It must not resurrect readiness when this target has no active/queued SwapChain.
        if (!swapChainCoordinator.canAcceptExternalViewport(holder.surface?.isValid == true, width, height)) {
            val sizeChanged = shouldInvalidateViewportEnvironmentAndShadows(
                previousWidth = externalViewportWidth,
                previousHeight = externalViewportHeight,
                nextWidth = 0,
                nextHeight = 0,
            )
            externalViewportWidth = 0
            externalViewportHeight = 0
            if (sizeChanged) {
                sunShadowsDirty = true
                lastEnv = 0L
            }
            onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
            return
        }
        val sizeChanged = shouldInvalidateViewportEnvironmentAndShadows(
            previousWidth = externalViewportWidth,
            previousHeight = externalViewportHeight,
            nextWidth = width,
            nextHeight = height,
        )
        externalViewportWidth = width
        externalViewportHeight = height
        if (sizeChanged) {
            sunShadowsDirty = true
            lastEnv = 0L
        }
        if (externalDisplayOnlyMode) {
            syncMonoOffscreenTargetSize(width, height)
            displayPowerMonitor.updateDisplay(externalDisplay ?: externalSurfaceView?.display)
        }
        framePacing.resetPresentedTimestamp()
        vsyncDirty = true
        onExternalSurfaceReadyChanged?.invoke(true, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
        val sizeChanged = shouldInvalidateViewportEnvironmentAndShadows(
            previousWidth = externalViewportWidth,
            previousHeight = externalViewportHeight,
            nextWidth = 0,
            nextHeight = 0,
        )
        externalViewportWidth = 0
        externalViewportHeight = 0
        if (sizeChanged) {
            sunShadowsDirty = true
            lastEnv = 0L
        }
        val _ = swapChainCoordinator.onExternalSurfaceDestroyed()
        secondaryViews.release(SecondaryViewRole.EXTERNAL_MIRROR)
        externalDisplayMirrorPacer.reset()
        surfaceFrameRateApplier.reset()
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
        vsyncDirty = true
        lastAppliedFov = -1.0
        onExternalSurfaceReadyChanged?.invoke(false, 0, 0)
    }
}

internal fun WorldRenderer.syncRefractionGuardBand(enabled: Boolean) {
    if (refractionGuardBandSync.update(enabled)) {
        monoRefractionTargetValid = false
        leftRefractionTargetValid = false
        rightRefractionTargetValid = false
        sceneDepthTargetValid = false
        sceneDepthLastPose = null
        sceneDepthFramesSinceRedraw = 0
    }
    refractionPass.setGuardBandEnabled(enabled)
    sceneDepthPass.setGuardBandEnabled(enabled)
    godRaysPass.setGuardBandEnabled(enabled)
    refractionPassLeft?.setGuardBandEnabled(enabled)
    refractionPassRight?.setGuardBandEnabled(enabled)
}

internal fun WorldRenderer.ensureStereoRefractionPassesImpl(): Pair<RefractionPass, RefractionPass> {
    val left = refractionPassLeft ?: RefractionPass(
        engine,
        scene,
        camera,
        textureDestroyer = textureDestroyer,
        guardBandEnabled = refractionGuardBandSync.enabled,
    ).also { refractionPassLeft = it }
    val right = refractionPassRight ?: RefractionPass(
        engine,
        scene,
        camera,
        textureDestroyer = textureDestroyer,
        guardBandEnabled = refractionGuardBandSync.enabled,
    ).also { refractionPassRight = it }
    return left to right
}

internal fun WorldRenderer.attachOptionalMaterialImpl(name: String, payload: PreparedMaterialPayload): Boolean {
    if (destroyed) return false
    val attached = materials.attachOptionalMaterial(name, payload)
    if (!attached) return false
    when {
        name == "beacon" -> {
            if (beaconEntity != 0 && !beaconUsesCustomFilamat) {
                val customMi = materials.createBeaconInstance(0.15f, 0.92f, 1.0f, 0.78f)
                if (customMi != null) {
                    val ri = rm.getInstance(beaconEntity)
                    if (ri != 0) {
                        rm.setMaterialInstanceAt(ri, 0, customMi)
                        beaconMaterial = customMi
                        beaconUsesCustomFilamat = true
                    } else {
                        engine.destroyMaterialInstance(customMi)
                    }
                }
            }
        }

        name == RenderTierPolicy.MATERIAL_WATER_LIT -> {
            environmentRenderer.onWaterLitMaterialAttached()
            waterPrimRenderer.onWaterLitMaterialAttached()
            lastEnv = 0L
            waterPrimSyncCache.clear()
            sunShadowsDirty = true
            forceSync = true
        }

        WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(name) -> {
            forceSync = true
        }
    }
    return true
}

internal fun WorldRenderer.warmOptionalMaterialVariantImpl(name: String): Boolean {
    if (destroyed || !shaderVariantWarmupSupported) return false
    val scheduled = materials.warmOptionalVariant(
        name = name,
        handler = mainHandler,
        ssrEnabled = WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
            profileSsrEnabled = appliedQualityPostOptions?.ssrEnabled ?: ssrEnabled,
            usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
        ),
        vsmEnabled = shadowsSupported && !materials.usesLowTierLitMaterials && appliedViewQualityPlan?.shadowType == FilamentShadowType.PCSS,
        allowShadows = shadowsSupported,
        allowSkinning = gpuSkinningSupported,
        onVariantWarmed = { completed, total -> onShaderVariantWarmed(completed, total) },
    )
    if (scheduled) {
        syncShaderWarmupStats()
    }
    return scheduled
}

internal fun WorldRenderer.warmCoreMaterialVariants() {
    if (destroyed || !shaderVariantWarmupSupported) return
    val scheduled = materials.warmCoreVariants(
        handler = mainHandler,
        ssrEnabled = WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
            profileSsrEnabled = appliedQualityPostOptions?.ssrEnabled ?: ssrEnabled,
            usesLowTierLitMaterials = materials.usesLowTierLitMaterials,
        ),
        vsmEnabled = shadowsSupported && !materials.usesLowTierLitMaterials && appliedViewQualityPlan?.shadowType == FilamentShadowType.PCSS,
        allowTwoPassBlend = isTwoPassBlendAllowed(),
        allowShadows = shadowsSupported,
        allowSkinning = gpuSkinningSupported,
        onVariantWarmed = { completed, total -> onShaderVariantWarmed(completed, total) },
    )
    if (scheduled > 0) {
        syncShaderWarmupStats()
    }
}

internal fun WorldRenderer.drainSecondaryMaterialWarmupsOnIdleFrame(gpuFallenBehind: Boolean): Int {
    if (!MaterialVariantWarmupCoordinator.canDrainSecondaryOnIdleFrame(
            destroyed = destroyed,
            shaderVariantWarmupSupported = shaderVariantWarmupSupported,
            firstFrameCompleted = firstFrameGate.hasCompleted,
            gpuFallenBehind = gpuFallenBehind,
        )
    ) {
        return 0
    }
    if (!materials.hasPendingSecondaryWarmups) return 0
    val dispatched = materials.drainSecondaryWarmups()
    if (dispatched > 0) {
        syncShaderWarmupStats()
    }
    return dispatched
}

internal fun WorldRenderer.onShaderVariantWarmed(completed: Int, scheduled: Int) {
    if (destroyed) return
    stats = stats.copy(
        shaderVariantsWarmed = completed,
        shaderVariantsScheduled = scheduled,
    )
}

internal fun WorldRenderer.syncShaderWarmupStats() {
    if (destroyed) return
    stats = stats.copy(
        shaderVariantsWarmed = materials.warmedVariantCount,
        shaderVariantsScheduled = materials.scheduledWarmupCount,
    )
}

/** Binds either lazy LINES wireframe geometry or standard TRIANGLES geometry to a Filament RenderableManager.Builder. */
internal fun WorldRenderer.bindFaceGeometry(
    builder: RenderableManager.Builder,
    primIdx: Int,
    face: GpuFace,
    wireframe: Boolean,
) {
    if (wireframe) {
        val wib = face.ensureWireframeIndexBuffer(engine)
        if (wib != null && face.wireframeIndexCount > 0) {
            builder.geometry(primIdx, RenderableManager.PrimitiveType.LINES, face.vb, wib, 0, face.wireframeIndexCount)
            return
        }
    }
    builder.geometry(primIdx, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
}

internal fun WorldRenderer.sweepRetiredJellyDollSilhouetteFaces(
    activeFaces: Set<GpuFace>,
): Int = DeferredSharedBufferRetirement.sweepPending(
    current = jellyDollSilhouetteFaces,
    pendingRetirement = pendingRetiredJellyDollSilhouetteFaces,
    activeFaces = activeFaces,
) { it.destroy(engine) }

/**
 * Evicts cached geometry entries lacking retained [GpuFace.wireframeTriangleIndices] when
 * wireframe mode turns on so visible objects re-upload with triangle indices available.
 */
internal fun WorldRenderer.invalidateGeometryCachesMissingWireframeIndices() {
    val lacksWireframeIndices: (List<GpuFace>) -> Boolean = { faces ->
        faces.any { it.wireframeTriangleIndices == null }
    }
    val _ = primCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = foliageCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = sculptCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = meshCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = riggedMeshCache.evictMatchingFaces(lacksWireframeIndices)
    val _ = DeferredSharedBufferRetirement.retireIfMatching(
        current = jellyDollSilhouetteFaces,
        pendingRetirement = pendingRetiredJellyDollSilhouetteFaces,
        predicate = lacksWireframeIndices,
        setCurrent = { jellyDollSilhouetteFaces = it },
    )
    val activeFaces = diagnosticsDelegate.collectActiveGpuFaces()
    val activeMorphBuffers = diagnosticsDelegate.collectActiveMorphTargetBuffers()
    val _ = primCache.sweepPending(activeFaces) { it.destroy(engine) }
    val _ = foliageCache.sweepPending(activeFaces) { it.destroy(engine) }
    val _ = sculptCache.sweepPending(activeFaces) { it.destroy(engine) }
    val _ = meshCache.sweepPending(activeFaces) { it.destroy(engine) }
    val _ = riggedMeshCache.sweepPending(activeFaces) { it.destroy(engine) }
    val _ = sweepRetiredJellyDollSilhouetteFaces(activeFaces)
    val _ = sharedAvatarMorphTargetBufferCache.sweepPending(activeMorphBuffers) { engine.destroyMorphTargetBuffer(it) }
}

/** Releases lazily-allocated wireframe IndexBuffers and retained CPU triangle indices across all active drawn objects and caches. */
internal fun WorldRenderer.evictWireframeIndexBuffers() {
    val allFaces: MutableSet<GpuFace> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())
    for (d in drawn.values) {
        allFaces.addAll(d.faces)
    }
    for (d in neighborDrawn.values) {
        allFaces.addAll(d.faces)
    }
    staticInstancePool.collectActiveFaces(allFaces)
    primCache.collectAllFaces(allFaces)
    foliageCache.collectAllFaces(allFaces)
    sculptCache.collectAllFaces(allFaces)
    meshCache.collectAllFaces(allFaces)
    riggedMeshCache.collectAllFaces(allFaces)
    DeferredSharedBufferRetirement.collectAll(
        current = jellyDollSilhouetteFaces,
        pendingRetirement = pendingRetiredJellyDollSilhouetteFaces,
        out = allFaces,
    )
    for (face in allFaces) {
        face.destroyWireframeIndexBuffer(engine)
    }
}

internal fun WorldRenderer.refreshAnimeshCullRadii(): ((Long) -> Float?)? {
    SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
        animatedIds = animatedDrawnIds,
        outRadii = animeshCullRadii,
        lookupDrawn = { drawn[it] },
        isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
        animeshRootIdOf = { d, localId -> d.animeshRootLocalId ?: localId },
        posedCullRadiusOf = { it.posedCullRadius },
    )
    return if (animeshCullRadii.isEmpty()) null else animeshCullRadiusLookup
}

internal fun WorldRenderer.createBgPrepWorker(): BackgroundFramePrepWorker = BackgroundFramePrepWorker(
    threadName = "linkpoint-filament-frame-prep",
    tidProvider = { Process.myTid() },
    onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
)

internal fun WorldRenderer.createGeometryWorker(): BackgroundGeometryWorker = BackgroundGeometryWorker(
    threadName = "linkpoint-filament-geometry",
    maxReadyBytes = BackgroundGeometryWorker.readyBytesCeilingForPool(sharedPool.maxGeometryPoolBytes),
    workerCount = BackgroundGeometryWorker.workerCountForDeviceTier(deviceTier),
    tidProvider = { Process.myTid() },
    onWorkerThreadStarted = { tid -> performanceHintController.registerWorkerThread(tid) },
)

internal fun WorldRenderer.createPrimCache(): BoundedGpuGeometryCache<PrimCacheKey, GpuFace> = BoundedGpuGeometryCache(
    maxEntries = memoryBudgetProfile.gpuPrimCacheEntries,
    maxEstimatedBytes = memoryBudgetProfile.gpuPrimCacheBytes,
    estimateFaceBytes = GpuFace::estimatedGpuBytes,
)

internal fun WorldRenderer.createFoliageCache(): BoundedGpuGeometryCache<SharedGeometryKey.Foliage, GpuFace> = BoundedGpuGeometryCache(
    maxEntries = memoryBudgetProfile.gpuFoliageCacheEntries,
    maxEstimatedBytes = memoryBudgetProfile.gpuFoliageCacheBytes,
    estimateFaceBytes = GpuFace::estimatedGpuBytes,
)

internal fun WorldRenderer.createMeshCache(): BoundedGpuGeometryCache<MeshCacheKey, GpuFace> = BoundedGpuGeometryCache(
    maxEntries = memoryBudgetProfile.gpuMeshCacheEntries,
    maxEstimatedBytes = memoryBudgetProfile.gpuMeshCacheBytes,
    estimateFaceBytes = GpuFace::estimatedGpuBytes,
)

internal fun WorldRenderer.createRiggedMeshCache(): BoundedGpuGeometryCache<RiggedMeshCacheKey, GpuFace> = BoundedGpuGeometryCache(
    maxEntries = memoryBudgetProfile.gpuRiggedMeshCacheEntries,
    maxEstimatedBytes = memoryBudgetProfile.gpuRiggedMeshCacheBytes,
    onEvictKey = { key ->
        val _ = riggedCompactedActiveJoints.remove(key)
        val _ = riggedCompactedJointBounds.remove(key)
        if (key.assetId == SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID) {
            val _ = sharedAvatarMorphTargetBufferCache.evict()
        }
    },
    estimateFaceBytes = GpuFace::estimatedGpuBytes,
)

internal fun WorldRenderer.createSculptCache(): BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GpuFace> = BoundedGpuGeometryCache(
    maxEntries = memoryBudgetProfile.gpuSculptCacheEntries,
    maxEstimatedBytes = memoryBudgetProfile.gpuSculptCacheBytes,
    estimateFaceBytes = GpuFace::estimatedGpuBytes,
)

internal fun WorldRenderer.createEnvironmentRenderer(): EnvironmentRenderer = EnvironmentRenderer(
    engine = engine,
    scene = scene,
    materials = materials,
    gpuTextures = gpuTextures,
    textureDestroyer = textureDestroyer,
    deviceTier = deviceTier,
)

internal fun WorldRenderer.createReflectionsManager(): ReflectionsManager = ReflectionsManager(
    Skybox.Builder().color(lighting.sky[0], lighting.sky[1], lighting.sky[2], 1f).build(engine),
    stagingPool = sharedPool.textureStagingPool,
    textureDestroyer = textureDestroyer,
    gpuPrefilterPass = if (gpuMipmapGenerationSupported) cubemapGgxPrefilterPass else null,
    allowGpuPrefilter = gpuMipmapGenerationSupported,
    initialCubemapSize = RenderTierPolicy.forTier(deviceTier).skyCubemapSize,
)

internal fun WorldRenderer.createSharedTerrainPbrResources(): SharedTerrainPbrResources = SharedTerrainPbrResources.create(
    engine = engine,
    supportsSrgb8A8 = gpuTextures.supportsSrgb8A8,
    deviceTier = deviceTier,
    maxTextureDimension = effectiveTerrainMaxTextureDimension(),
)

internal fun WorldRenderer.createTerrainRenderer(): TerrainRenderer = TerrainRenderer(
    engine = engine,
    scene = scene,
    materials = materials,
    textures = gpuTextures,
    materialFetcher = materialFetcher,
    textureFetcher = textureFetcherRef,
    deviceTier = deviceTier,
    maxTextureDimension = effectiveTerrainMaxTextureDimension(),
    textureDestroyer = textureDestroyer,
    useLitMaterial = litMaterialSupported,
    sharedResources = sharedTerrainPbrResources,
)

internal fun WorldRenderer.createPredictivePreloadCoordinator(): SharedPredictivePreloadCoordinator = SharedPredictivePreloadCoordinator(
    bgPrepWorker,
    predictivePreloader,
    session.scene,
    { session.selfId },
    sharedPool,
    textureFetcherRef,
    materialFetcher::peek,
    maxWarmQueueSize = WorldRenderer.MAX_PREDICTIVE_WARM_QUEUE,
    useSrgbForColorTextures = true,
)

internal fun WorldRenderer.createHudRenderer(): HudRenderer = HudRenderer(
    engine = engine,
    session = session,
    meshes = meshes,
    sculpts = sculpts,
    host = this,
    mediaEnabledProvider = { sharedMediaEnabled },
    translucentBlendSupported = postProcessingSupported,
)

internal fun WorldRenderer.createMaterials(
    preloadedCorePayloads: Map<String, PreparedMaterialPayload>?,
    deferOptionalMaterials: Boolean,
): Materials = Materials(
    engine = engine,
    context = context,
    preloadedCorePayloads = preloadedCorePayloads,
    deferOptionalMaterials = deferOptionalMaterials,
    targetApi = activeFilamentApi.toMaterialTargetApi(),
    deviceTier = deviceTier,
    isTexturePendingDestroy = textureDestroyer::isPendingDestroy,
)

internal fun WorldRenderer.createGpuTextures(textureFetcher: TextureFetcher): GpuTextures = GpuTextures(
    engine = engine,
    fetcher = textureFetcher,
    sharedPool = sharedPool,
    initialBudgetBytes = memoryBudgetProfile.gpuTextureBudgetBytes,
    textureDestroyer = textureDestroyer,
    deviceTier = deviceTier,
    allowGpuMipmapGeneration = gpuMipmapGenerationSupported,
)
