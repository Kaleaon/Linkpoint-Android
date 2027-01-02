package app.linkpoint.viewer.world.gles

import android.os.Build
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.SurfaceCallbackPolicy
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderOptimization.RenderResolutionProfile
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.recomputeMemoryBudgetForDeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SyntheticPbrPackCompressionConfig
import java.util.UUID
import kotlin.math.roundToInt

internal const val CAMERA_NEAR = 0.1f
internal const val CAMERA_FAR = 1000f
internal const val MAX_CREATE_PER_SYNC = 24
internal const val AVATAR_ATTACHMENT_MIN_RADIUS = 0.85f
internal const val BACKGROUND_WARMUP_INTERVAL_NS = 500_000_000L
internal const val HUD_SCALE_MIN = 0.4f
internal const val HUD_SCALE_MAX = 2.5f
internal const val HUD_OFFSET_MAX = 1.5f
internal const val MAX_PREDICTIVE_WARM_QUEUE = 128
internal const val PREDICTIVE_PRELOAD_SCHEDULE_INTERVAL_NS = 100_000_000L
internal const val MAX_PRIM_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_ENTRIES
internal const val MAX_PRIM_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_PRIM_BYTES
internal const val MAX_MESH_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_ENTRIES
internal const val MAX_MESH_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_MESH_BYTES
internal const val MAX_SCULPT_CACHE_ENTRIES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_ENTRIES
internal const val MAX_SCULPT_CACHE_BYTES = BoundedGpuGeometryCache.DEFAULT_MAX_SCULPT_BYTES
internal const val WEATHER_SHELTER_CHECK_INTERVAL_NS = 350_000_000L

internal data class PrimCacheKey(
    val params: PrimParams,
    val mirrorMask: Int,
    val detail: Int = 24,
    val planarKey: PlanarUvCacheKey? = null,
)

internal data class GlesSpecularBinding(
    val glId: Int,
    val isTopDown: Boolean,
    val isSrgb: Boolean,
)

internal data class GlesTransmissionThicknessBinding(
    val glId: Int,
    val isTopDown: Boolean,
)

internal data class MeshCacheKey(
    val assetId: UUID,
    val lod: String,
    val mirrorMask: Int,
    val planarKey: PlanarUvCacheKey? = null,
)

internal fun GlesWorldRenderer.resolveActiveRenderResolutionProfile(): RenderResolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
    dynamicResolutionEnabled = FilamentRenderPolicy.resolveDynamicResolutionEnabled(
        userEnabled = dynamicResolutionEnabled,
        filter = renderDebugFilter,
    ),
    drawDistanceMeters = drawDistanceMeters,
    maxDrawnObjects = maxDrawnObjects,
    batterySaverEnabled = effectiveBatterySaver,
    pictureInPictureMode = pictureInPictureMode,
    thermalTier = appliedThermalTier,
    governorMaxScale = currentBudget.dynamicResMaxScale,
    governorMinScale = currentBudget.dynamicResMinScale,
    deviceTier = deviceTier,
    gameMode = displayPowerMonitor.telemetry.value.powerState.gameMode,
    dynamicResolutionSupported = useEs3Pipeline &&
        (postBloomPass?.isFboBroken != true) &&
        softwareRendererCaps.allowOffscreenPostProcessing,
)

internal fun GlesWorldRenderer.syncAppliedRenderScaleStats(
    scale: Float,
    dynamicResActive: Boolean,
) {
    appliedRenderScale = scale
    appliedDynamicResolutionActive = dynamicResActive
    val percent = appliedRenderScalePercent()
    if (stats.maxRenderScalePercent != percent) {
        stats = stats.copy(maxRenderScalePercent = percent)
    }
}

internal fun GlesWorldRenderer.applySurfaceScaleIfNeeded(holder: SurfaceHolder?) {
    if (holder == null) return
    // A fixed buffer may not get a callback when its View layout changes.
    attachedSurface?.let { surfaceScaleState.onLayoutSizeChanged(it.width, it.height) }
    when (
        resolveGlesWorldSurfaceScaleAction(
            surfaceScaleState = surfaceScaleState,
            isHealthyEs3Fbo = glContext.isEs3 &&
                softwareRendererCaps.allowOffscreenPostProcessing &&
                postBloomPass?.isFboBroken != true,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            pictureInPictureMode = pictureInPictureMode,
            thermalTier = appliedThermalTier,
            governorMaxScale = currentBudget.dynamicResMaxScale,
        )
    ) {
        GlesSurfaceScaleAction.NO_OP -> Unit

        GlesSurfaceScaleAction.SET_FIXED_SIZE -> {
            val targetW = surfaceScaleState.appliedFixedWidth
            val targetH = surfaceScaleState.appliedFixedHeight
            holder.setFixedSize(targetW, targetH)
        }

        GlesSurfaceScaleAction.RESTORE_NATIVE -> holder.setSizeFromLayout()
    }
}

internal fun GlesWorldRenderer.ensureGlInitialized() {
    if (glInitialized) return
    val isSoftwareRenderer = RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
        gpuRenderer = glContext.glRenderer,
        buildFingerprint = Build.FINGERPRINT.orEmpty(),
        deviceModel = Build.MODEL.orEmpty(),
        hardware = Build.HARDWARE.orEmpty(),
        product = Build.PRODUCT.orEmpty(),
    )
    val caps = resolveGlesSoftwareRendererCapabilities(
        isSoftwareRenderer = isSoftwareRenderer,
        maxTextureSize = glContext.maxTextureSize,
        deviceTier = deviceTier,
    )
    softwareRendererCaps = caps
    val _ = gpuTimerRing.configure(extensionSupported = glContext.supportsDisjointTimerQuery)
    val es3Pipeline = glContext.isEs3 && caps.allowEs3ShaderPipeline
    _gpuSkinningSupportedState.value = es3Pipeline && glContext.supportsHardwareSkinning
    legacyBumpCache.configureContext(
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    splitSpecularGpuCache.configureContext(
        maxTextureSize = glContext.maxTextureSize,
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    splitTransmissionThicknessGpuCache.configureContext(
        maxTextureSize = glContext.maxTextureSize,
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    splitClearcoatGpuCache.configureContext(
        maxTextureSize = glContext.maxTextureSize,
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    splitSheenGpuCache.configureContext(
        maxTextureSize = glContext.maxTextureSize,
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    diffuseTransmissionGpuCache.configureContext(
        maxTextureSize = glContext.maxTextureSize,
        isEs3 = es3Pipeline,
        maxHardwareAnisotropy = glContext.maxTextureAnisotropy,
    )
    // OpenGL ES synthetic PBR GPU caches upload uncompressed RGBA8/RG8 textures; reset and
    // invalidate any Filament-compressed CPU repack entries across backend swaps.
    sharedPool.configureSyntheticPbrCompression(SyntheticPbrPackCompressionConfig.UNCOMPRESSED)
    val texCache =
        GlesTextureCache(
            fetcher = textureFetcher,
            isEs3 = es3Pipeline,
            sharedPool = sharedPool,
            maxTextureSize = glContext.maxTextureSize,
            compressionProfile = if (es3Pipeline) glContext.compressionProfile else TextureCompressionProfile.UNCOMPRESSED,
            blockCompressor = NativeTextureCompressor.takeIf { it.isAvailable },
            deviceTier = deviceTier,
            maxTextureAnisotropy = glContext.maxTextureAnisotropy,
            allowGpuMipmapGeneration = caps.allowGpuMipmapGeneration,
            compressedSrgbCaps = if (es3Pipeline) glContext.compressedSrgbCaps else GlesCompressedSrgbCaps.NONE,
        ).also {
            it.budgetBytes = lastResolvedBudget.gpuTextureBudgetBytes
            it.initFallbacks()
            syncAnisotropy(it)
        }
    resizeGlesSplitMaterialGpuCaches(
        budget = lastResolvedBudget,
        splitSpecularGpuCache = splitSpecularGpuCache,
        splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
        splitClearcoatGpuCache = splitClearcoatGpuCache,
        splitSheenGpuCache = splitSheenGpuCache,
        diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
    )
    val lib = GlesShaderLibrary(
        preferEs3 = es3Pipeline,
        deviceTier = deviceTier,
        shadowDetail = effectiveShadowDetail,
        allowTerrainPbrArrays = !caps.isSoftwareRenderer,
    ).also {
        if (caps.allowEagerCoreShaderCompile) {
            it.compileCore()
        }
    }
    if (es3Pipeline) {
        uniformBuffers.init()
    }
    val env =
        GlesEnvironmentPasses(
            textures = texCache,
            isEs3 = es3Pipeline,
            deviceTier = deviceTier,
            allowGpuMipmapGeneration = caps.allowGpuMipmapGeneration,
            maxTerrainArrayDimension = effectiveTerrainMaxTextureDimension(caps),
            allowTerrainPbrArrays = !caps.isSoftwareRenderer,
        ).also {
            it.initGpuResources()
        }
    texCache.collectActiveTextureIds = ::collectActiveTextureIds
    texCache.collectActiveTextureIdsInto = ::collectActiveTextureIdsInto
    texCache.onAssetTextureUploaded = pendingTextureIndex::recordUploadedTexture
    texCache.onBeforeDestroyTexture = { textureId, oldGlId, replacementGlId ->
        textureDestroyEpoch++
        val effectiveReplacementGlId = replacementGlId?.takeIf { it != 0 }
        val replacementFlipY = effectiveReplacementGlId?.let { texCache.isTopDownGlId(it) } ?: false
        val replacementIsSrgb = effectiveReplacementGlId?.let { texCache.isSrgbGlId(it) } ?: false
        val replacementWidth = effectiveReplacementGlId?.let { texCache.widthOfGlId(it) }
        env.onBeforeDestroyTexture(oldGlId, replacementGlId)
        hudPass?.markTexturesDirty()
        val _ =
            scrubGlesActiveProjectorsOnTextureDestroy(
                activeProjectors = activeProjectors,
                buffers = projectorUniformBuffers,
                oldGlId = oldGlId,
                replacementGlId = replacementGlId,
                replacementFlipY = replacementFlipY,
                replacementWidth = replacementWidth,
            )
        retainedDrawCache.onBeforeDestroyTexture(
            oldGlId = oldGlId,
            replacementGlId = replacementGlId,
            whiteTextureId = texCache.whiteTextureId,
            replacementFlipY = replacementFlipY,
            replacementIsSrgb = replacementIsSrgb,
        )
        val scrubbedDrawItems =
            isBuildingDrawItems &&
                rebindOrClearDrawItemsTexture(
                    items = scratchDrawItems,
                    oldGlId = oldGlId,
                    replacementGlId = replacementGlId,
                    whiteTextureId = texCache.whiteTextureId,
                    replacementFlipY = replacementFlipY,
                    replacementIsSrgb = replacementIsSrgb,
                )
        val scrubbedObjectItems =
            isRebuildingObjectDrawItems &&
                rebindOrClearDrawItemsTexture(
                    items = scratchObjectDrawItems,
                    oldGlId = oldGlId,
                    replacementGlId = replacementGlId,
                    whiteTextureId = texCache.whiteTextureId,
                    replacementFlipY = replacementFlipY,
                    replacementIsSrgb = replacementIsSrgb,
                )
        if ((scrubbedDrawItems || scrubbedObjectItems) && effectiveReplacementGlId == null) {
            retainedDrawCache.invalidate()
        }
        val _ = evictGlesSplitMaterialCachesOnTextureDestroy(
            textureId = textureId,
            replacementGlId = replacementGlId,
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
    val onAuxiliaryTextureBeforeDestroy: (Int) -> Unit = { oldGlId ->
        handleGlesAuxiliaryTextureBeforeDestroy(
            oldGlId = oldGlId,
            whiteTextureId = texCache.whiteTextureId,
            retainedDrawCache = retainedDrawCache,
            isBuildingDrawItems = isBuildingDrawItems,
            scratchDrawItems = scratchDrawItems,
            isRebuildingObjectDrawItems = isRebuildingObjectDrawItems,
            scratchObjectDrawItems = scratchObjectDrawItems,
            onIncrementDestroyEpoch = { textureDestroyEpoch++ },
        )
    }
    legacyBumpCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    splitSpecularGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    splitTransmissionThicknessGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    splitClearcoatGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    splitSheenGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    diffuseTransmissionGpuCache.onBeforeDestroyTexture = onAuxiliaryTextureBeforeDestroy
    val hud =
        GlesHudPass(
            session = session,
            meshes = meshes,
            sculpts = sculpts,
            textures = texCache,
            isEs3 = es3Pipeline,
            supportsUintIndices = glContext.supportsUintIndices,
            sharedPool = sharedPool,
            lodFactorProvider = { effectiveWorldLodFactor(lodFactor, 1f, deviceTier) },
            geometrySignature = { objectSignature(it, null, 0L) },
            onHudMediaPickProvider = { onHudMediaPick },
            onHudClickActionProvider = { onHudClickAction },
            mediaEnabledProvider = { sharedMediaEnabled },
            cameraModeProvider = { cameraRig.mode },
            showHudsInMouselookProvider = { showHudsInMouselook },
            materialFetcher = materialFetcher,
            legacyMaterialFetcher = legacyMaterialFetcher,
        ).also {
            it.pbrMaterialsEnabled = effectivePbrMaterialsEnabled()
            it.setViewport(viewportWidth, viewportHeight)
        }
    val post = GlesPostBloomPass(
        isEs3 = es3Pipeline,
        maxSamples = glContext.maxSamples,
        msaaFormatCaps = glContext.msaaFormatCaps,
    ).also { it.initGpuResources() }
    val waterRefl = GlesWaterPlanarReflectionPass(
        isEs3 = es3Pipeline,
        gpuMipmapsSupported = softwareRendererCaps.allowGpuMipmapGeneration,
    )
    val localProbePass = GlesLocalProbeCapturePass(isEs3 = es3Pipeline)
    val mirrorPass = GlesPlanarMirrorPass(
        isEs3 = es3Pipeline,
        gpuMipmapsSupported = softwareRendererCaps.allowGpuMipmapGeneration,
    )
    val staticSkyIblEnabled = effectivePbrMaterialsEnabled() || dynamicSkyIbl
    val skyIbl = if (es3Pipeline) {
        GlesSkyIblManager(
            cubemapSize = RenderTierPolicy.forTier(deviceTier).skyCubemapSize,
            staticIblEnabled = staticSkyIblEnabled,
        ).also { it.initGlResources() }
    } else {
        null
    }
    textures = texCache
    shaders = lib
    envPasses = env
    syncAnisotropy(texCache)
    skyIblManager = skyIbl
    lastAppliedDynamicSkyIbl = null
    lastAppliedStaticSkyIbl = null
    lastAllowedDynamicSkyIblRebuild = null
    hudPass = hud
    postBloomPass = post
    waterReflectionPass = waterRefl
    localProbeCapturePass = localProbePass
    planarMirrorPass = mirrorPass
    activeLocalProbeTexId = 0
    activeLocalProbeUniforms = null
    localProbeCrossFade.reset()
    sharedPool.textureStreamer.onTexturePooled = sharedTexturePooledListener
    glInitialized = true
    stats = stats.copy(engineLabel = glContext.engineLabel)
}

/**
 * Release all GL-backed caches, callbacks, and subsystem state without issuing any `glDelete*`
 * calls against an invalidated or unavailable EGL context. Shared by [handleContextLost] and
 * [destroy] when EGL context activation fails so both paths cannot drift.
 */
internal fun GlesWorldRenderer.releaseGlBackedStateWithoutContext() {
    pendingGpuCacheFlush.clear()
    drawn.clear()
    neighborDrawn.clear()
    neighborTrimCooldown.clear()
    neighborSceneStructuralVersions.clear()
    ownedDrawnGeometryTracker.clear()
    frameCounters.reset()
    offscreenFrameCounters.reset()
    lastPostPassTelemetry.reset()
    dynamicDrawnIndex.clear()
    pendingTextureIndex.clear()
    readyAttachmentsVersion++
    retainedDrawCache.clear()
    sunShadowSceneMotionDirty = false
    projectorShadowSceneMotionDirty = false
    particleBatches.clear()
    clearGlesActiveProjectors(activeProjectors, projectorUniformBuffers)
    primCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
    foliageCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
    meshCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
    riggedMeshCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
    DeferredSharedBufferRetirement.clearWithoutDestroy(
        pendingRetirement = pendingRetiredJellyDollSilhouetteBufs,
        setCurrent = { jellyDollSilhouetteBufs = it },
    )
    sculptCache.destroyAll { /* context lost: do not call glDeleteBuffers */ }
    waterPrimRenderer.resetAfterContextLoss()
    waterPrimSyncCache.markDirty()
    parcelOverlayRenderer.resetAfterContextLoss()
    physicsOverlayRenderer.resetAfterContextLoss()
    arrayGhostOverlayRenderer.resetAfterContextLoss()
    sitTargetGhostOverlayRenderer.resetAfterContextLoss()
    parcelHighlightOverlayRenderer.resetAfterContextLoss()
    renderMetadataOverlayRenderer.resetAfterContextLoss()
    textures?.collectActiveTextureIds = null
    textures?.collectActiveTextureIdsInto = null
    textures?.onBeforeDestroyTexture = null
    textures?.onAssetTextureUploaded = null
    legacyBumpCache.onBeforeDestroyTexture = null
    splitSpecularGpuCache.onBeforeDestroyTexture = null
    splitTransmissionThicknessGpuCache.onBeforeDestroyTexture = null
    splitClearcoatGpuCache.onBeforeDestroyTexture = null
    splitSheenGpuCache.onBeforeDestroyTexture = null
    diffuseTransmissionGpuCache.onBeforeDestroyTexture = null
    envPasses?.handleContextLost()
    skyIblManager?.handleContextLost()
    skyIblManager = null
    lastAppliedDynamicSkyIbl = null
    lastAppliedStaticSkyIbl = null
    enclosingLocalProbeObj = null
    localProbeAmbiance.reset()
    localProbeCrossFade.reset()
    activeLocalProbeTexId = 0
    activeLocalProbeUniforms = null
    localProbeCapturePass?.resetAfterContextLoss()
    localProbeCapturePass = null
    planarMirrorPass?.resetAfterContextLoss()
    planarMirrorPass = null
    hudPass?.handleContextLost()
    hudPass = null
    hudStreamPollAllowed = false
    hudMediaFrameCreatedThisFrame = false
    postBloomPass = null
    waterReflectionPass?.resetAfterContextLoss()
    waterReflectionPass = null
    reflectionCulling.reset()
    offscreenPassCoordinator.reset()
    lastMonoRenderWidth = 0
    lastMonoRenderHeight = 0
    lastMonoLinearSceneOutput = false
    lastRetainMouselookHeadForReflections = false
    lastGlesRefractionMapsAllowed = false
    envPasses = null
    textures?.resetAfterContextLoss()
    textures = null
    legacyBumpCache.resetAfterContextLoss()
    splitSpecularGpuCache.resetAfterContextLoss()
    splitTransmissionThicknessGpuCache.resetAfterContextLoss()
    splitClearcoatGpuCache.resetAfterContextLoss()
    splitSheenGpuCache.resetAfterContextLoss()
    diffuseTransmissionGpuCache.resetAfterContextLoss()
    uniformBuffers.resetAfterContextLoss()
    shaders = null
    glInitialized = false
    lastEnvSyncNanos = 0L
    lastInteriorSyncNanos = 0L
    lastStructuralVersion = -1L
    lastJellyDollStateVersion = -1L
    lastSyncedMeshDecodeVersion = -1L
    lastSyncedMaterialCompletionVersion = -1L
    lastSyncedLegacyMaterialCompletionVersion = -1L
    bgPrepWorker.invalidate()
    renderScaleController.reset()
    syncAppliedRenderScaleStats(scale = 1.0f, dynamicResActive = false)
    renderScaleDirty = true
    val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
    presentationPacing.reset()
    lastAppliedMaxBonesSupported = -1
    forceSync = true
    gpuTimerRing.releaseQueries(contextValid = false)
}

internal fun GlesWorldRenderer.reconcileEs2WindowMsaaIfNeeded(
    recoverySurface: Surface? = null,
    forceCheck: Boolean = false,
    nowNanos: Long = System.nanoTime(),
): Boolean {
    if (!forceCheck && !es2WindowMsaaReconcileDirty && !es2WindowMsaaRecoveryCooldown.isRecoveryPending) {
        return false
    }
    es2WindowMsaaReconcileDirty = false
    val bypassCooldown = forceCheck || es2WindowMsaaCooldownBypassRequested
    es2WindowMsaaCooldownBypassRequested = false
    if (destroyed) return false
    return GlesAntiAliasingPolicy.reconcileEs2WindowMsaa(
        isInitialized = glContext.isInitialized,
        isEs3 = glContext.isEs3,
        requestedMode = antiAliasingMode,
        deviceTier = deviceTier,
        batterySaverEnabled = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = batterySaverEnabled,
            telemetry = displayPowerMonitor.telemetry.value,
        ),
        eglConfigSamples = glContext.eglConfigSamples,
        es2WindowMsaaHardwareFallback = glContext.es2WindowMsaaHardwareFallback,
        thermalThrottling = effectiveThermalThrottling,
        conserveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        recoveryCooldown = es2WindowMsaaRecoveryCooldown,
        nowNanos = nowNanos,
        bypassRecoveryCooldown = bypassCooldown,
        onRebuild = { handleContextLost(recoverySurface) },
    )
}

internal fun GlesWorldRenderer.handleContextLost(recoverySurface: Surface?) {
    es2WindowMsaaReconcileDirty = false
    releaseGlBackedStateWithoutContext()

    glContext.destroy()
    val allowEs2WindowMsaa = shouldAllowEs2WindowMsaa()
    if (allowEs2WindowMsaa) {
        es2WindowMsaaRecoveryCooldown.reset()
    }
    val surface =
        recoverySurface?.takeIf { it.isValid }
            ?: attachedSurface?.holder?.surface?.takeIf { it.isValid }
    if (surface != null) {
        if (glContext.attachWindowSurface(surface, allowEs2WindowMsaa = allowEs2WindowMsaa)) {
            ensureGlInitialized()
            surfaceFrameRateApplier.reset()
            vsyncDirty = true
        }
    } else if (glContext.initialize(allowEs2WindowMsaa = allowEs2WindowMsaa)) {
        ensureGlInitialized()
    }
}

/**
 * Recover from `EGL_BAD_SURFACE` / `EGL_BAD_NATIVE_WINDOW`: reset pacing state, detach the
 * broken window surface while keeping the EGL context and GL resources alive on the 1x1
 * pbuffer, and attempt a single immediate re-attachment when the hosted [Surface] is valid.
 */
internal fun GlesWorldRenderer.handleSurfaceError() {
    val surface = attachedSurface?.holder?.surface?.takeIf { it.isValid }
    val _ = GlesEglErrorPolicy.recoverWindowSurface(
        destroyed = destroyed,
        hasValidSurface = surface != null,
        resetPacing = {
            gpuTimerRing.releaseQueries(
                contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
            )
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
        },
        detachWindowSurface = { glContext.detachWindowSurface() },
        attachWindowSurface = {
            glContext.attachWindowSurfaceStatus(
                checkNotNull(surface),
                allowEs2WindowMsaa = shouldAllowEs2WindowMsaa(),
            )
        },
        onRecovered = {
            surfaceFrameRateApplier.reset()
            vsyncDirty = true
        },
        onContextLost = { handleContextLost(surface) },
    )
}

internal fun GlesWorldRenderer.destroyImpl() {
    if (destroyed) return
    destroyed = true
    es2WindowMsaaRecoveryCooldown.reset()
    es2WindowMsaaCooldownBypassRequested = false
    lastObservedEs2MsaaThermalThrottling = false
    lastObservedEs2MsaaConserveBudget = false
    firstFrameGate.markDestroyed()
    regionFirstFrameGate.markDestroyed()
    _studioLightThermalCapActive.value = false
    cubemapCapture.onLifecycleStoppedOrDestroyed()
    trimDispatcher.cancel()
    stop()
    frameMetricsBridge.destroy()
    pssSampler.destroy()
    if (sharedPool.textureStreamer.onTexturePooled === sharedTexturePooledListener) {
        sharedPool.textureStreamer.onTexturePooled = null
    }
    predictivePreloadCoordinator.clearWarmQueue()
    categoryBeaconCollector.clear()
    cachedHeightmapSnapshot = null
    cachedHeightmapSnapshotVersion = -1
    pickingSupport.clearSculptFaceCache()
    viewportPicker.shutdown()
    scratchLifecycleCoordinator.onDestroy()
    performanceHintController.close()
    surfaceScaleState.reset()
    attachedSurface?.holder?.removeCallback(this)
    attachedSurface = null
    clearGlesActiveProjectors(activeProjectors, projectorUniformBuffers)

    if (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()) {
        gpuTimerRing.releaseQueries(contextValid = true)
        pendingTextureIndex.clear()
        for (d in drawn.values) d.destroy()
        drawn.clear()
        destroyAllNeighborDrawnObjects()
        neighborTrimCooldown.clear()
        ownedDrawnGeometryTracker.clear()
        frameCounters.reset()
        offscreenFrameCounters.reset()
        lastPostPassTelemetry.reset()
        dynamicDrawnIndex.clear()
        readyAttachmentsVersion++
        retainedDrawCache.clear()
        particleBatches.clear()
        primCache.destroyAll { it.destroy() }
        foliageCache.destroyAll { it.destroy() }
        meshCache.destroyAll { it.destroy() }
        riggedMeshCache.destroyAll { it.destroy() }
        DeferredSharedBufferRetirement.destroyAll(
            current = jellyDollSilhouetteBufs,
            pendingRetirement = pendingRetiredJellyDollSilhouetteBufs,
            setCurrent = { jellyDollSilhouetteBufs = it },
        ) { it.destroy() }
        sculptCache.destroyAll { it.destroy() }
        waterPrimRenderer.destroy()
        parcelOverlayRenderer.destroy()
        physicsOverlayRenderer.destroy()
        arrayGhostOverlayRenderer.destroy()
        sitTargetGhostOverlayRenderer.destroy()
        parcelHighlightOverlayRenderer.destroy()
        renderMetadataOverlayRenderer.destroy()
        hudPass?.destroy()
        hudPass = null
        postBloomPass?.destroy()
        postBloomPass = null
        waterReflectionPass?.destroy()
        waterReflectionPass = null
        localProbeCapturePass?.destroy()
        localProbeCapturePass = null
        planarMirrorPass?.destroy()
        planarMirrorPass = null
        activeLocalProbeTexId = 0
        activeLocalProbeUniforms = null
        localProbeCrossFade.reset()
        offscreenPassCoordinator.reset()
        lastMonoRenderWidth = 0
        lastMonoRenderHeight = 0
        lastMonoLinearSceneOutput = false
        textures?.collectActiveTextureIds = null
        textures?.collectActiveTextureIdsInto = null
        textures?.onBeforeDestroyTexture = null
        textures?.onAssetTextureUploaded = null
        legacyBumpCache.onBeforeDestroyTexture = null
        splitSpecularGpuCache.onBeforeDestroyTexture = null
        splitTransmissionThicknessGpuCache.onBeforeDestroyTexture = null
        splitClearcoatGpuCache.onBeforeDestroyTexture = null
        splitSheenGpuCache.onBeforeDestroyTexture = null
        diffuseTransmissionGpuCache.onBeforeDestroyTexture = null
        envPasses?.destroy()
        envPasses = null
        skyIblManager?.destroy()
        skyIblManager = null
        lastAppliedDynamicSkyIbl = null
        lastAppliedStaticSkyIbl = null
        enclosingLocalProbeObj = null
        localProbeAmbiance.reset()
        textures?.destroy()
        textures = null
        legacyBumpCache.destroy()
        splitSpecularGpuCache.destroy()
        splitTransmissionThicknessGpuCache.destroy()
        splitClearcoatGpuCache.destroy()
        splitSheenGpuCache.destroy()
        diffuseTransmissionGpuCache.destroy()
        uniformBuffers.destroy()
        shaders?.destroy()
        shaders = null
    } else {
        releaseGlBackedStateWithoutContext()
    }
    avatarRevealCoordinator.clear()
    pendingRiggedAttachmentOwners.clear()
    waterPrimSyncCache.clear()
    particleStepCoordinator.clear()
    avatarTracker.clear()
    ownerTransformCache.clear()
    lightSyncGate.invalidate()
    lastMaterialCompletionVersion = -1L
    lastLegacyMaterialCompletionVersion = -1L
    lastSyncedMeshDecodeVersion = -1L
    lastSyncedMaterialCompletionVersion = -1L
    lastSyncedLegacyMaterialCompletionVersion = -1L
    lastBomMaterialVersion = -1L
    lastSplitSpecularReadyGeneration = -1L
    lastSplitTransmissionThicknessReadyGeneration = -1L
    lastSplitClearcoatReadyGeneration = -1L
    lastSplitSheenReadyGeneration = -1L
    lastDiffuseTransmissionReadyGeneration = -1L
    GlesGeometryBuilder.releaseScratchBuffers()
    glContext.destroy()
}

internal inline fun <M> handleGlesAuxiliaryTextureBeforeDestroy(
    oldGlId: Int,
    whiteTextureId: Int,
    retainedDrawCache: RetainedGlesDrawCache<M>,
    isBuildingDrawItems: Boolean,
    scratchDrawItems: MutableList<GlesDrawItem<M>>,
    isRebuildingObjectDrawItems: Boolean,
    scratchObjectDrawItems: MutableList<GlesDrawItem<M>>,
    onIncrementDestroyEpoch: () -> Unit,
) {
    onIncrementDestroyEpoch()
    retainedDrawCache.onBeforeDestroyTexture(
        oldGlId = oldGlId,
        replacementGlId = null,
        whiteTextureId = whiteTextureId,
    )
    val scrubbedDrawItems =
        isBuildingDrawItems &&
            rebindOrClearDrawItemsTexture(
                items = scratchDrawItems,
                oldGlId = oldGlId,
                replacementGlId = null,
                whiteTextureId = whiteTextureId,
            )
    val scrubbedObjectItems =
        isRebuildingObjectDrawItems &&
            rebindOrClearDrawItemsTexture(
                items = scratchObjectDrawItems,
                oldGlId = oldGlId,
                replacementGlId = null,
                whiteTextureId = whiteTextureId,
            )
    if (scrubbedDrawItems || scrubbedObjectItems) {
        retainedDrawCache.invalidate()
    }
}

internal fun GlesWorldRenderer.updateRenderDebugFilterImpl(transform: (RenderDebugFilter) -> RenderDebugFilter) {
    val prevHighlight = renderDebugFilter.highlightTransparent
    val prevMouselookVis = renderDebugFilter.mouselookSelfVisibility
    val prevWireframe = renderDebugFilter.showWireframe
    val next = transform(renderDebugFilter)
    renderDebugFilter = next
    if (prevHighlight != next.highlightTransparent ||
        prevMouselookVis != next.mouselookSelfVisibility ||
        prevWireframe != next.showWireframe
    ) {
        retainedDrawCache.invalidate()
    }
    if (!prevWireframe && next.showWireframe) {
        pendingWireframeBufferEvict = false
        pendingWireframeCacheRefresh = true
    } else if (prevWireframe && !next.showWireframe) {
        pendingWireframeCacheRefresh = false
        pendingWireframeBufferEvict = true
    }
    forceSync = true
}

internal fun GlesWorldRenderer.resetRenderDebugFilterImpl(preserveMouselookPref: Boolean) {
    val prevHighlight = renderDebugFilter.highlightTransparent
    val prevMouselookVis = renderDebugFilter.mouselookSelfVisibility
    val prevWireframe = renderDebugFilter.showWireframe
    val keepMouselook = if (preserveMouselookPref) {
        renderDebugFilter.mouselookSelfVisibility
    } else {
        MouselookSelfVisibility.HIDE_ALL
    }
    val keepFriendsOnly = if (preserveMouselookPref) renderDebugFilter.renderFriendsOnly else false
    renderDebugFilter = RenderDebugFilter(
        mouselookSelfVisibility = keepMouselook,
        renderFriendsOnly = keepFriendsOnly,
    )
    if (prevHighlight || prevMouselookVis != keepMouselook || prevWireframe) {
        retainedDrawCache.invalidate()
    }
    if (prevWireframe) {
        pendingWireframeCacheRefresh = false
        pendingWireframeBufferEvict = true
    }
    forceSync = true
}

internal fun GlesWorldRenderer.captureSceneDiagnosticsImpl(
    includeMeshIntegrityCheck: Boolean,
    includeAllRegionObjects: Boolean,
): SceneDiagnosticsSnapshot = MainThreadMarshal.runOnMainThreadBounded(
    mainHandler = mainHandler,
    operationName = "GlesWorldRenderer.captureSceneDiagnostics",
) {
    val env = envPasses
    val pacingSnapshot = frameTelemetry.snapshot()
    GlesSceneDiagnostics.captureSnapshot(
        session = session,
        drawn = drawn,
        avatarTracker = avatarTracker,
        pose = lastCameraPose,
        cameraModeLabel = cameraRig.mode.label,
        fov = fovDegrees,
        drawDist = drawDistanceMeters,
        filter = renderDebugFilter,
        culler = frustumCuller,
        selfLocalId = ownLocalId,
        lodFactor = lodFactor,
        textures = textures,
        textureFetcher = textureFetcher,
        waterHiddenLocalIds = waterHiddenLocalIds,
        meshes = meshes,
        sculpts = sculpts,
        particlesCount = stats.particles,
        lightsCount = activeLights.size,
        skyEnabled = renderDebugFilter.showSky,
        cloudsActive = env?.isCloudsActive == true,
        starsActive = env?.isStarsActive == true,
        terrainActive = renderDebugFilter.showTerrain && env?.isTerrainReady == true,
        waterActive = renderDebugFilter.showWater,
        materialStatuses = shaders?.compileRecords().orEmpty(),
        includeMeshIntegrityCheck = includeMeshIntegrityCheck,
        includeAllRegionObjects = includeAllRegionObjects,
        pipelineTelemetry = lastPostPassTelemetry.toRenderPipelineTelemetry(
            isEs3 = glContext.isEs3,
            dynamicResolutionEnabled = appliedDynamicResolutionActive,
            maxRenderScalePercent = appliedRenderScalePercent(),
            auroraSkyActive =
            renderDebugFilter.showSky && renderDebugFilter.showSkyAurora && auroraSettings.skyAuroraEnabled,
            shaderVariantsWarmed = shaders?.warmedVariantCount ?: 0,
            shaderVariantsScheduled = shaders?.scheduledWarmupCount ?: 0,
            skipFrameIdleCount = skipFrameStats.idleCount,
            skipFrameSpuriousCount = skipFrameStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
            pboStagingBytes = textures?.pboRingBytes ?: 0L,
            pboUploadCount = textures?.pboUploadCount ?: 0L,
            pboCpuFallbackCount = textures?.pboCpuFallbackCount ?: 0L,
        ),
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
    )
}

internal fun GlesWorldRenderer.attachImpl(sv: WorldSurfaceView) {
    SurfaceCallbackPolicy.attach(
        previousSurface = attachedSurface,
        newSurface = sv,
        holderOf = { it.holder },
        removeCallback = { it.removeCallback(this) },
        addCallback = { it.addCallback(this) },
        onReplaceSurface = {
            frameMetricsBridge.detach()
            surfaceFrameRateApplier.reset()
            surfaceScaleState.reset()
            val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
            glContext.detachWindowSurface()
        },
        onAttachSurface = { surfaceView ->
            attachedSurface = surfaceView
            displayPowerMonitor.updateDisplay(surfaceView.display)
            if (started) {
                frameMetricsBridge.attach(surfaceView)
            }
            vsyncDirty = true
        },
    )
    attachViewportSurfaceListeners(sv, context)
}

internal fun GlesWorldRenderer.stopImpl() {
    cubemapCapture.onLifecycleStoppedOrDestroyed()
    activeTouchController?.dispatchCancel()
    hudControls.cancelActiveHudGrab()
    worldTouchGrab.cancelActiveGrab()
    started = false
    lastFrameNanos = 0L
    clearRetainedDrawCacheAndScratch()
    gpuTimerRing.releaseQueries(
        contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
    )
    val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
    presentationPacing.reset()
    projectedLabels.reset()
    gizmoController.reset()
    frameMetricsBridge.detach()
    pssSampler.stop()
    displayPowerMonitor.stop()
    Choreographer.getInstance().removeFrameCallback(this)
    trimDispatcher.onStopped()
}

internal fun GlesWorldRenderer.surfaceCreatedImpl(holder: SurfaceHolder) {
    if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
    if (reconcileEs2WindowMsaaIfNeeded(recoverySurface = holder.surface, forceCheck = true)) {
        return
    }
    when (glContext.attachWindowSurfaceStatus(holder.surface, allowEs2WindowMsaa = shouldAllowEs2WindowMsaa())) {
        GlesEglStatus.OK -> {
            ensureGlInitialized()
            surfaceFrameRateApplier.reset()
            presentationPacing.reset()
            vsyncDirty = true
        }

        GlesEglStatus.CONTEXT_LOST -> {
            handleContextLost(holder.surface)
        }

        GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> return
    }
}

internal fun GlesWorldRenderer.surfaceChangedImpl(
    holder: SurfaceHolder,
    format: Int,
    width: Int,
    height: Int,
) {
    if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
    surfaceScaleState.onSurfaceChanged(
        width = width,
        height = height,
        layoutWidth = attachedSurface?.width ?: 0,
        layoutHeight = attachedSurface?.height ?: 0,
    )
    applySurfaceScaleIfNeeded(holder)
    viewportWidth = width.coerceAtLeast(1)
    viewportHeight = height.coerceAtLeast(1)
    aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
    hudPass?.setViewport(viewportWidth, viewportHeight)
    displayPowerMonitor.updateDisplay(attachedSurface?.display)
    vsyncDirty = true
}

internal fun GlesWorldRenderer.surfaceDestroyedImpl(holder: SurfaceHolder) {
    if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
    activeTouchController?.dispatchCancel()
    worldTouchGrab.cancelActiveGrab()
    surfaceScaleState.reset()
    surfaceFrameRateApplier.reset()
    presentationPacing.reset()
    val _ = framePacing.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
    gpuTimerRing.releaseQueries(
        contextValid = glContext.isInitialized && (glContext.makeCurrentOffscreen() || glContext.makeCurrentWindow()),
    )
    // Keep EGLContext + shaders + VBOs + GL textures alive on the 1x1 pbuffer so
    // switching tabs (background retention) resumes instantaneously without rebuilding.
    glContext.detachWindowSurface()
}

/**
 * Recover from `EGL_CONTEXT_LOST`: drop all stale GL object handles without issuing `glDelete*`
 * calls against the invalidated context, tear down and recreate the EGL context, re-attach the
 * live [Surface] if valid, and re-initialize GL resources.
 */
internal fun GlesWorldRenderer.handleContextLostImpl() {
    handleContextLost(attachedSurface?.holder?.surface)
}

internal fun GlesWorldRenderer.publishFrameTelemetryStats(
    frameCount: Int,
    avgFrameMs: Float,
    nowNanos: Long,
    effectiveBatterySaver: Boolean = batterySaverEnabled,
    vsyncStatus: String = currentVSyncDecision.statusBadge,
    targetFps: Int = currentVSyncDecision.targetFps.roundToInt(),
    tex: GlesTextureCache? = textures,
) {
    val memBreakdown = computeGpuMemoryBreakdown()
    stats = buildGles1HzWorldStats(
        currentStats = stats,
        frameCount = frameCount,
        avgFrameMs = avgFrameMs,
        nowNanos = nowNanos,
        engineLabel = glContext.engineLabel,
        effectiveBatterySaver = effectiveBatterySaver,
        maxRenderScalePercent = appliedRenderScalePercent(),
        vsyncStatus = vsyncStatus,
        targetFps = targetFps,
        frameTelemetry = frameTelemetry,
        framePacing = framePacing,
        powerState = displayPowerMonitor.telemetry.value.powerState,
        session = session,
        textureFetcher = textureFetcher,
        previewMipCount = tex?.previewMipCount ?: 0,
        upgradedOnGpuCount = tex?.upgradedOnGpuCount ?: 0,
        texBytesUsed = memBreakdown.textureBytes,
        gpuMemoryBreakdown = memBreakdown,
        gpuTextureEvictions = tex?.gpuTextureEvictions ?: 0L,
        gpuTextureEvictedBytes = tex?.gpuTextureEvictedBytes ?: 0L,
        skipFrameIdleCount = skipFrameStats.idleCount,
        skipFrameSpuriousCount = skipFrameStats.spuriousCount,
        skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
        skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
        pboStagingBytes = tex?.pboRingBytes ?: 0L,
        pboUploadCount = tex?.pboUploadCount ?: 0L,
        pboCpuFallbackCount = tex?.pboCpuFallbackCount ?: 0L,
    )
}

internal fun GlesWorldRenderer.drainPendingDeviceTierImpl() {
    val nextTier = pendingDeviceTier.consume() ?: return
    if (nextTier == deviceTier) return
    val _ = runGlesDeviceTierSwitch(
        nextTier = nextTier,
        glInitialized = glInitialized,
        makeCurrentStatus = {
            if (glContext.hasWindowSurface) {
                glContext.makeCurrentWindowStatus()
            } else {
                glContext.makeCurrentOffscreenStatus()
            }
        },
        applyNonGlState = { tier ->
            val previousEffectiveArc = effectiveMaxAvatarComplexity()
            val previousEffectiveDrawDist = effectiveDrawDistanceMeters()
            val previousEffectiveMaxObjects = effectiveMaxDrawnObjects()
            val previousEffectivePbr = effectivePbrMaterialsEnabled()
            deviceTier = tier
            if (glInitialized) {
                softwareRendererCaps = resolveGlesSoftwareRendererCapabilities(
                    isSoftwareRenderer = softwareRendererCaps.isSoftwareRenderer,
                    maxTextureSize = glContext.maxTextureSize,
                    deviceTier = tier,
                )
                _gpuSkinningSupportedState.value = useEs3Pipeline && glContext.supportsHardwareSkinning
            }
            val tierResult = framePacing.updateDeviceTier(tier)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = tierResult.workerConcurrencyDirty,
                maxBackgroundWorkers = tierResult.maxBackgroundWorkers,
                powerConstrained = tierResult.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                textureFetcher = textureFetcher,
                thermalTier = tierResult.thermalTier,
                effectiveBatterySaver = tierResult.effectiveBatterySaver,
            )
            var effectiveArcChanged = false
            lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                previousEffectiveCeiling = previousEffectiveArc,
                userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
                avatarComplexityScale = currentBudget.avatarComplexityScale,
                deviceTier = tier,
            ) {
                effectiveArcChanged = true
            }
            if (!currentBudget.predictivePreloadsAllowed) {
                predictivePreloadCoordinator.clearAll()
            }
            lastResolvedBudget = recomputeMemoryBudgetForDeviceTier(lastResolvedBudget, tier)
            vsyncDirty = true
            es2WindowMsaaReconcileDirty = true
            if (tierResult.renderScaleDirty) {
                renderScaleDirty = true
            }
            if ((surfaceScaleState.nativeWidth <= 0 || surfaceScaleState.nativeHeight <= 0) &&
                viewportWidth > 0 &&
                viewportHeight > 0
            ) {
                surfaceScaleState.onSurfaceChanged(viewportWidth, viewportHeight)
            }
            applySurfaceScaleIfNeeded(attachedSurface?.holder)
            val effectiveCapsChanged =
                effectiveDrawDistanceMeters() != previousEffectiveDrawDist ||
                    effectiveMaxDrawnObjects() != previousEffectiveMaxObjects ||
                    effectivePbrMaterialsEnabled() != previousEffectivePbr
            if (tierResult.shadowsDirty || tierResult.postProcessingDirty || tierResult.budgetTierChanged || effectiveArcChanged || effectiveCapsChanged) {
                forceSync = true
            }
            if (tier == DeviceTier.CONSTRAINED) {
                retainedDrawCache.clear()
                pendingTextureIndex.clear()
            } else {
                retainedDrawCache.invalidate()
            }
        },
        applyGlCleanup = { tier ->
            val hadAllocatedConstrainedTargets = tier == DeviceTier.CONSTRAINED && hasAllocatedOffscreenPostTargets()
            envPasses?.updateDeviceTier(
                tier = tier,
                maxTextureDimension = effectiveTerrainMaxTextureDimension(),
            )
            shaders?.updateWarmupPolicy(deviceTier = tier, shadowDetail = shadowDetail)
            textures?.updateDeviceTier(tier)
            skyIblManager?.updateDeviceTier(tier)
            applyResolvedBudgetOnGlThread(lastResolvedBudget)
            if (tier == DeviceTier.CONSTRAINED) {
                val hadPackedPbrCaches =
                    splitSpecularGpuCache.size > 0 ||
                        splitTransmissionThicknessGpuCache.size > 0 ||
                        splitClearcoatGpuCache.size > 0 ||
                        splitSheenGpuCache.size > 0 ||
                        diffuseTransmissionGpuCache.size > 0
                flushGlesDisabledPbrCachesForTier(tier) {
                    splitSpecularPackCache.clear()
                    splitSpecularGpuCache.clear()
                    splitTransmissionThicknessPackCache.clear()
                    splitTransmissionThicknessGpuCache.clear()
                    splitClearcoatPackCache.clear()
                    splitClearcoatGpuCache.clear()
                    splitSheenPackCache.clear()
                    splitSheenGpuCache.clear()
                    diffuseTransmissionPackCache.clear()
                    diffuseTransmissionGpuCache.clear()
                }
                lastGlesRefractionMapsAllowed = false
                resetLocalProbeBindingState()
                if (hadAllocatedConstrainedTargets || hasAllocatedOffscreenPostTargets()) {
                    postBloomPass?.releaseTargets()
                    waterReflectionPass?.releaseTargets()
                    localProbeCapturePass?.releaseTargets()
                    planarMirrorPass?.releaseTargets()
                    envPasses?.releaseShadowTargets()
                    envPasses?.releaseTerrainPbrArrays()
                    envPasses?.releaseWaterRippleField()
                }
                if (hadPackedPbrCaches || hadAllocatedConstrainedTargets || hasAllocatedOffscreenPostTargets()) {
                    refreshGpuMemoryStatsAfterTrim()
                    refreshStatsAfterTrim()
                }
            }
            if (shaders?.updateShaderProfile(tier) == true) {
                drawShadowState.reset()
            }
        },
        onContextLost = ::handleContextLost,
        requeueTier = { tier ->
            val _ = pendingDeviceTier.requestIfAbsent(tier)
        },
    )
}

internal fun GlesWorldRenderer.hasAllocatedOffscreenPostTargetsImpl(): Boolean = postBloomPass?.hasAllocatedTargets == true ||
    waterReflectionPass?.hasAllocatedTargets == true ||
    localProbeCapturePass?.hasAllocatedTargets == true ||
    planarMirrorPass?.hasAllocatedTargets == true ||
    envPasses?.hasAllocatedShadowTargets == true ||
    envPasses?.hasAllocatedTerrainPbrArrays == true ||
    envPasses?.hasAllocatedWaterRippleField == true

internal fun GlesWorldRenderer.resetLocalProbeBindingState() {
    activeLocalProbeTexId = 0
    activeLocalProbeUniforms = null
    localProbeCrossFade.reset()
}
