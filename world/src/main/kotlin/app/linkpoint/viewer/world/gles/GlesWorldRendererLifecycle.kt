package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.BoundedGpuGeometryCache
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderOptimization.RenderResolutionProfile
import app.linkpoint.viewer.world.effectiveWorldLodFactor
import app.linkpoint.viewer.world.isParcelOverlayActive
import app.linkpoint.viewer.world.resizeAndSweepGpuGeometryCaches
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import app.linkpoint.viewer.world.shared.SyntheticPbrPackCompressionConfig
import app.linkpoint.viewer.world.shouldRunHeadlessBackgroundWarmup
import app.linkpoint.viewer.world.trimParcelOverlayResources
import java.util.Collections
import java.util.IdentityHashMap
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
    legacyBumpCache.configureAnisotropy(glContext.maxTextureAnisotropy)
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
        )
    }
    val onAuxiliaryTextureBeforeDestroy: (Int) -> Unit = { oldGlId ->
        retainedDrawCache.onBeforeDestroyTexture(
            oldGlId = oldGlId,
            replacementGlId = null,
            whiteTextureId = texCache.whiteTextureId,
        )
        val scrubbedDrawItems =
            isBuildingDrawItems &&
                rebindOrClearDrawItemsTexture(
                    items = scratchDrawItems,
                    oldGlId = oldGlId,
                    replacementGlId = null,
                    whiteTextureId = texCache.whiteTextureId,
                )
        val scrubbedObjectItems =
            isRebuildingObjectDrawItems &&
                rebindOrClearDrawItemsTexture(
                    items = scratchObjectDrawItems,
                    oldGlId = oldGlId,
                    replacementGlId = null,
                    whiteTextureId = texCache.whiteTextureId,
                )
        if (scrubbedDrawItems || scrubbedObjectItems) {
            retainedDrawCache.invalidate()
        }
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
    val skyIbl = if (es3Pipeline) {
        GlesSkyIblManager(
            cubemapSize = RenderTierPolicy.forTier(deviceTier).skyCubemapSize,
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
    parcelHighlightOverlayRenderer.resetAfterContextLoss()
    renderMetadataOverlayRenderer.resetAfterContextLoss()
    textures?.collectActiveTextureIds = null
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
): Boolean {
    if (!forceCheck && !es2WindowMsaaReconcileDirty) return false
    es2WindowMsaaReconcileDirty = false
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
        onRebuild = { handleContextLost(recoverySurface) },
    )
}

internal fun GlesWorldRenderer.handleContextLost(recoverySurface: Surface?) {
    es2WindowMsaaReconcileDirty = false
    releaseGlBackedStateWithoutContext()

    glContext.destroy()
    val allowEs2WindowMsaa = shouldAllowEs2WindowMsaa()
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

internal fun GlesWorldRenderer.executeDoFrame(frameTimeNanos: Long) {
    if (!glInitialized) return
    if (!glContext.hasWindowSurface) {
        framePacing.resetPresentedTimestamp()
        presentationPacing.reset()
        if (
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = backgroundWarmupEnabled,
                effectiveBatterySaver = effectiveBatterySaver,
                hasVisibleAttachedSurface = false,
                pocketModeEnabled = pocketModeEnabled,
            )
        ) {
            if (lastBackgroundWarmupNanos == 0L ||
                frameTimeNanos - lastBackgroundWarmupNanos >= BACKGROUND_WARMUP_INTERVAL_NS
            ) {
                val dt =
                    if (lastBackgroundWarmupNanos == 0L) {
                        0.05f
                    } else {
                        ((frameTimeNanos - lastBackgroundWarmupNanos) / 1e9f).coerceIn(0f, 0.25f)
                    }
                lastBackgroundWarmupNanos = frameTimeNanos
                lastFrameNanos = frameTimeNanos
                when (glContext.makeCurrentOffscreenStatus()) {
                    GlesEglStatus.OK -> {
                        textures?.beginFrame(currentBudget)
                        updateSceneAndCamera(dt, frameTimeNanos)
                    }

                    GlesEglStatus.CONTEXT_LOST -> {
                        handleContextLost()
                    }

                    GlesEglStatus.SURFACE_ERROR, GlesEglStatus.NOT_READY -> Unit
                }
            }
        } else {
            skipFrameStats.recordIdle()
        }
        return
    }
    lastBackgroundWarmupNanos = 0L

    drainPendingDeviceTier()
    syncVSyncAndDisplayInfo()
    if (reconcileEs2WindowMsaaIfNeeded() && (!glInitialized || !glContext.hasWindowSurface)) {
        return
    }
    applySurfaceScaleIfNeeded(attachedSurface?.holder)
    val decision = currentVSyncDecision
    val capturingCubemap = cubemapPoseOverride != null
    if (!framePacing.shouldRenderFrame(
            frameTimeNanos = frameTimeNanos,
            capturingCubemap = capturingCubemap,
        )
    ) {
        skipFrameStats.recordSpurious()
        return
    }
    framePacing.lastRenderedFrameNanos = frameTimeNanos
    val dt = if (lastFrameNanos == 0L) 0.016f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, 0.1f)
    lastFrameNanos = frameTimeNanos

    val makeCurrentStartNs = System.nanoTime()
    when (val makeCurrentStatus = glContext.makeCurrentWindowStatus()) {
        GlesEglStatus.OK -> {
            val _ = glContext.setSwapInterval(
                GlesPresentationPacingPolicy.resolveFallbackSwapInterval(
                    decision = decision,
                    supportsPresentationTime = glContext.supportsPresentationTime,
                ),
            )
        }

        GlesEglStatus.CONTEXT_LOST -> {
            handleContextLost()
            return
        }

        GlesEglStatus.SURFACE_ERROR -> {
            skipFrameStats.recordDisplayStuffed()
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = makeCurrentStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = makeCurrentStartNs,
                workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            handleSurfaceError()
            return
        }

        GlesEglStatus.NOT_READY -> {
            skipFrameStats.recordDisplayStuffed()
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = makeCurrentStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = makeCurrentStartNs,
                workNanos = (System.nanoTime() - makeCurrentStartNs).coerceAtLeast(0L),
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
            return
        }
    }
    val tex = textures ?: return
    val workStartNs = System.nanoTime()
    frameSyncPhaseNs = 0L
    frameAvatarSkinPhaseNs = 0L
    frameUiPhaseNs = 0L
    pssSampler.requestSampleIfDue(frameTimeNanos)
    tex.beginFrame(currentBudget)
    syncAnisotropy(tex)

    val frameCubemapToken = cubemapCapture.beginFrame()
    activeFrameCubemapToken = frameCubemapToken
    val drainedGpuSampleCount = gpuTimerRing.drainCompleted(
        outDurationsNanos = drainedGpuDurationsScratch,
        nowNanos = workStartNs,
    )
    val pacingGpuExecutionNanos = gpuTimerRing.latestGpuExecutionNanos()
    val telemetry = displayPowerMonitor.telemetry.value
    var swapStartNs = 0L
    var workNanos = 0L
    val swapStatus = app.linkpoint.viewer.world.shared.WorldFrameTrace.frame {
        updateSceneAndCamera(dt, frameTimeNanos)
        val _ = gpuTimerRing.beginFrameQuery()
        try {
            app.linkpoint.viewer.world.shared.WorldFrameTrace.render {
                renderFrame(frameTimeNanos)
            }
        } finally {
            gpuTimerRing.endFrameQuery()
        }
        val presentationTimeNanos = if (glContext.supportsPresentationTime) {
            presentationPacing.computePresentationTimeNanos(
                frameTimeNanos = frameTimeNanos,
                decision = decision,
                telemetry = telemetry,
                capturingCubemap = capturingCubemap,
            )
        } else {
            presentationPacing.reset()
            null
        }
        swapStartNs = System.nanoTime()
        workNanos = swapStartNs - workStartNs
        app.linkpoint.viewer.world.shared.WorldFrameTrace.swapAndSubmit {
            glContext.swapBuffersStatus(presentationTimeNanos)
        }
    }
    when (swapStatus) {
        GlesEglStatus.OK -> {
            cubemapCapture.markFrameRendered(frameCubemapToken)
            if (firstFrameGate.onBackendFrameCompleted()) {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.first3DFrame {}
            }
            if (regionFirstFrameGate.onBackendFrameCompleted()) {
                app.linkpoint.viewer.world.shared.WorldFrameTrace.regionFirst3DFrame {}
            }
        }

        GlesEglStatus.CONTEXT_LOST -> {
            handleContextLost()
            return
        }

        GlesEglStatus.SURFACE_ERROR -> {
            skipFrameStats.recordDisplayStuffed()
            if (drainedGpuSampleCount > 0) {
                frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
            }
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = swapStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = telemetry.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = workStartNs,
                workNanos = workNanos,
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            handleSurfaceError()
            return
        }

        GlesEglStatus.NOT_READY -> {
            skipFrameStats.recordDisplayStuffed()
            if (drainedGpuSampleCount > 0) {
                frameTelemetry.recordGpuDurationSamples(drainedGpuDurationsScratch, drainedGpuSampleCount)
            }
            val skippedResult = recordGlesSurfaceErrorSkippedFrame(
                status = swapStatus,
                framePacing = framePacing,
                frameTelemetry = frameTelemetry,
                performanceHintController = performanceHintController,
                batterySaverEnabled = batterySaverEnabled,
                thermalPressure = telemetry.powerState.thermalPressure,
                capturingCubemap = capturingCubemap,
                targetFps = decision.targetFps,
                workStartNanos = workStartNs,
                workNanos = workNanos,
            )
            if (skippedResult != null) {
                applyPostFrameGovernorResult(skippedResult)
            }
            framePacing.resetPresentedTimestamp()
            presentationPacing.reset()
            return
        }
    }
    val swapWaitNanos = (System.nanoTime() - swapStartNs).coerceAtLeast(0L)

    val gpuMem = computeGpuMemoryBreakdown()
    val freshGpuExecutionNanos = gpuTimerRing.consumeFreshGpuExecutionNanos()
    val frameResult = reportGlesFramePacingAndAdpf(
        framePacing = framePacing,
        frameTelemetry = frameTelemetry,
        performanceHintController = performanceHintController,
        frameTimeNanos = frameTimeNanos,
        workStartNanos = workStartNs,
        workNanos = workNanos,
        swapWaitNanos = swapWaitNanos,
        measuredGpuExecutionNanos = pacingGpuExecutionNanos,
        telemetryGpuExecutionNanos = freshGpuExecutionNanos,
        batterySaverEnabled = batterySaverEnabled,
        telemetry = telemetry,
        capturingCubemap = capturingCubemap,
        decision = decision,
        appliedSwapInterval = glContext.appliedSwapInterval,
        syncNanos = frameSyncPhaseNs,
        avatarSkinNanos = frameAvatarSkinPhaseNs,
        uiNanos = frameUiPhaseNs,
        drawCalls = frameCounters.drawCalls,
        triangleCount = frameCounters.triangleCount,
        textureBytes = gpuMem.textureBytes,
        geometryBytes = gpuMem.geometryBytes,
        shadowBufferBytes = gpuMem.passBufferBytes,
        freshGpuExecutionNanos = freshGpuExecutionNanos,
        isSoftwareGlRenderer = softwareRendererCaps.isSoftwareRenderer,
        drainedGpuDurationsNanos = drainedGpuDurationsScratch,
        drainedGpuDurationCount = drainedGpuSampleCount,
        offscreenDrawCalls = offscreenFrameCounters.drawCalls,
        offscreenTriangleCount = offscreenFrameCounters.triangleCount,
    )
    applyPostFrameGovernorResult(frameResult)

    frames++
    val fpsSample = app.linkpoint.viewer.world.shared.FpsWindowRollover.evaluate(
        frames = frames,
        fpsClockNanos = fpsClock,
        frameTimeNanos = frameTimeNanos,
    )
    if (fpsSample != null) {
        publishFrameTelemetryStats(
            frameCount = fpsSample.normalizedFps,
            avgFrameMs = fpsSample.avgFrameMs,
            nowNanos = frameTimeNanos,
            effectiveBatterySaver = effectiveBatterySaver,
            vsyncStatus = decision.statusBadge,
            targetFps = decision.targetFps.roundToInt(),
            tex = tex,
        )
        frames = 0
        fpsClock = frameTimeNanos
    }
}

internal fun GlesWorldRenderer.applyPostFrameGovernorResult(
    frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
) {
    if (frameResult.vsyncDirty) {
        vsyncDirty = true
    }
    if (frameResult.renderScaleDirty) {
        renderScaleDirty = true
    }
    if (frameResult.budgetTierChanged) {
        forceSync = true
    }
    lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
        previousEffectiveCeiling = lastEffectiveMaxAvatarComplexity,
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = frameResult.budget.avatarComplexityScale,
        deviceTier = deviceTier,
    ) {
        forceSync = true
    }
}

internal fun GlesWorldRenderer.reconcileWireframeGpuMemoryAccounting(
    evictOverflow: Boolean = false,
) {
    val currentRevision = GlesGeometryBuilder.wireframeGpuBytesRevision
    if (!evictOverflow && currentRevision == lastReconciledWireframeBytesRevision) return
    lastReconciledWireframeBytesRevision = currentRevision
    val prim: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = primCache
    val foliage: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = foliageCache
    val mesh: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = meshCache
    val rigged: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = riggedMeshCache
    val sculpt: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = sculptCache
    val _ = prim?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = foliage?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = mesh?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = rigged?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val _ = sculpt?.reconcileEstimatedBytes(evictOverflow = evictOverflow)
    val tracker: GlesOwnedGeometryTracker? = ownedDrawnGeometryTracker
    val drawnMap: Map<Long, GlesDrawnObject>? = drawn
    val neighborMap: Map<*, GlesDrawnObject>? = neighborDrawn
    if (tracker != null && (drawnMap != null || neighborMap != null)) {
        val _ = tracker.reconcile(
            drawn = drawnMap?.values ?: emptyList(),
            neighborDrawn = neighborMap?.values ?: emptyList(),
        )
    }
    if (evictOverflow &&
        (
            (prim?.pendingRetirementCount ?: 0) > 0 ||
                (foliage?.pendingRetirementCount ?: 0) > 0 ||
                (mesh?.pendingRetirementCount ?: 0) > 0 ||
                (rigged?.pendingRetirementCount ?: 0) > 0 ||
                (sculpt?.pendingRetirementCount ?: 0) > 0
            )
    ) {
        val activeBuffers = collectActiveMeshBuffers()
        val _ = prim?.sweepPending(activeBuffers) { it.destroy() }
        val _ = foliage?.sweepPending(activeBuffers) { it.destroy() }
        val _ = mesh?.sweepPending(activeBuffers) { it.destroy() }
        val _ = rigged?.sweepPending(activeBuffers) { it.destroy() }
        val _ = sculpt?.sweepPending(activeBuffers) { it.destroy() }
    }
}

internal fun GlesWorldRenderer.computeGpuMemoryBreakdown(
    out: app.linkpoint.viewer.world.shared.GpuMemoryBreakdown = gpuMemoryBreakdown,
): app.linkpoint.viewer.world.shared.GpuMemoryBreakdown {
    reconcileWireframeGpuMemoryAccounting(evictOverflow = false)
    val tex = textures
    val prim: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = primCache
    val foliage: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = foliageCache
    val mesh: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = meshCache
    val rigged: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = riggedMeshCache
    val sculpt: BoundedGpuGeometryCache<*, GlesMeshBuffer>? = sculptCache
    val sharedGeometryBytes =
        (prim?.totalEstimatedBytes ?: 0L) +
            (foliage?.totalEstimatedBytes ?: 0L) +
            (mesh?.totalEstimatedBytes ?: 0L) +
            (rigged?.totalEstimatedBytes ?: 0L) +
            (sculpt?.totalEstimatedBytes ?: 0L)
    val legacyBump: GlesLegacyBumpCache? = legacyBumpCache
    val splitSpec: GlesSplitSpecularCache? = splitSpecularGpuCache
    val splitTransThick: GlesSplitTransmissionThicknessCache? = splitTransmissionThicknessGpuCache
    val splitClearcoat: GlesSplitClearcoatCache? = splitClearcoatGpuCache
    val splitSheen: GlesSplitSheenCache? = splitSheenGpuCache
    val diffuseTransmission: GlesDiffuseTransmissionCache? = diffuseTransmissionGpuCache
    val ownedGeom: GlesOwnedGeometryTracker? = ownedDrawnGeometryTracker
    val waterPrims: GlesWaterPrimRenderer? = waterPrimRenderer
    val parcelOverlay: GlesParcelOverlayRenderer? = parcelOverlayRenderer
    val physicsOverlay: GlesPhysicsOverlayRenderer? = physicsOverlayRenderer
    val renderMetadataOverlay: GlesRenderMetadataOverlayRenderer? = renderMetadataOverlayRenderer
    val arrayGhostOverlay: GlesArrayGhostOverlayRenderer? = arrayGhostOverlayRenderer
    val ubo: GlesUniformBuffers? = uniformBuffers
    return app.linkpoint.viewer.world.shared.GpuMemoryBreakdown.populate(
        out = out,
        cachedTextureBytes = tex?.textureBytesUsed ?: 0L,
        mediaTextureBytes = tex?.mediaTextureBytesUsed ?: 0L,
        legacyBumpTextureBytes = legacyBump?.estimatedGpuBytes ?: 0L,
        skyIblTextureBytes = skyIblManager?.estimatedGpuBytes ?: 0L,
        splitSpecularTextureBytes =
        (splitSpec?.estimatedGpuBytes ?: 0L) +
            (splitClearcoat?.estimatedGpuBytes ?: 0L) +
            (splitSheen?.estimatedGpuBytes ?: 0L) +
            (diffuseTransmission?.estimatedGpuBytes ?: 0L),
        splitTransmissionThicknessTextureBytes = splitTransThick?.estimatedGpuBytes ?: 0L,
        environmentTextureBytes = envPasses?.estimatedGpuTextureBytes ?: 0L,
        sharedGeometryCacheBytes = sharedGeometryBytes,
        ownedDrawnGeometryBytes = ownedGeom?.totalBytes ?: 0L,
        environmentGeometryBytes = envPasses?.estimatedGeometryBytes ?: 0L,
        waterPrimGeometryBytes = waterPrims?.estimatedGeometryBytes ?: 0L,
        parcelOverlayGeometryBytes = parcelOverlay?.estimatedGeometryBytes ?: 0L,
        physicsOverlayGeometryBytes = physicsOverlay?.estimatedGeometryBytes ?: 0L,
        renderMetadataOverlayGeometryBytes = renderMetadataOverlay?.estimatedGeometryBytes ?: 0L,
        arrayGhostOverlayGeometryBytes = arrayGhostOverlay?.estimatedGeometryBytes ?: 0L,
        hudGeometryBytes = hudPass?.estimatedGeometryBytes ?: 0L,
        postPassGeometryBytes = postBloomPass?.estimatedGeometryBytes ?: 0L,
        shadowTargetBytes = envPasses?.shadowTargetBytes ?: 0L,
        postTargetBytes = postBloomPass?.allocatedTargetBytes ?: 0L,
        waterReflectionTargetBytes = waterReflectionPass?.allocatedTargetBytes ?: 0L,
        localProbeTargetBytes = localProbeCapturePass?.allocatedTargetBytes ?: 0L,
        planarMirrorTargetBytes = planarMirrorPass?.allocatedTargetBytes ?: 0L,
        pboStagingBytes = tex?.pboRingBytes ?: 0L,
        uniformBufferBytes = ubo?.estimatedGpuBytes ?: 0L,
    )
}

internal fun GlesWorldRenderer.buildVirtualAccessibilityNodes(
    width: Int,
    height: Int,
): List<VirtualWorldNode> {
    if (destroyed || width <= 0 || height <= 0) return emptyList()
    val isStereo = isEffectiveStereoPreviewActive(width)
    val hudNodes = if (isStereo) {
        emptyList()
    } else {
        hudPass?.virtualNodes(effectiveVisibleHudIds, ::hudTransformFor, width, height).orEmpty()
    }
    val stereoEyes = if (isStereo) {
        lastStereoEyes ?: cameraRig.resolveStereoEyes(
            Vec3(targetX, targetY, targetZ),
            headTrackingPaused = stereoHeadTrackingPaused,
        )
    } else {
        null
    }
    val activePose = stereoEyes?.first ?: lastCameraPose
    val vpWidth = if (isStereo) (width / 2).coerceAtLeast(1) else width
    val sceneNodes =
        GlesSceneDiagnostics.projectVirtualWorldNodes(
            session = session,
            pose = activePose,
            fovDegrees = fovDegrees,
            selfLocalId = ownLocalId,
            width = width,
            height = height,
            viewportOffsetX = 0,
            viewportWidth = vpWidth,
            nearPlane = CAMERA_NEAR,
            farPlane = CAMERA_FAR,
            strings = app.linkpoint.viewer.world.shared.VirtualAccessibilityStrings.fromContext(context),
        )
    if (hudNodes.isEmpty()) return sceneNodes
    val combined = ArrayList<VirtualWorldNode>(hudNodes.size + sceneNodes.size)
    combined.addAll(hudNodes)
    combined.addAll(sceneNodes)
    return combined
}

internal fun GlesWorldRenderer.syncVSyncAndDisplayInfo() {
    val telemetry = displayPowerMonitor.telemetry.value
    val force = vsyncDirty
    vsyncDirty = false
    val previousEffectiveArc = effectiveMaxAvatarComplexity()
    val previousEffectiveBatterySaver = effectiveBatterySaver
    val syncResult = framePacing.syncDisplayTelemetry(
        telemetry = telemetry,
        vsyncMode = vsyncMode,
        frameRateCap = frameRateCap,
        batterySaverEnabled = batterySaverEnabled,
        forceSync = force,
    )
    if (effectiveBatterySaver != previousEffectiveBatterySaver) {
        es2WindowMsaaReconcileDirty = true
    }
    if (syncResult.renderScaleDirty) {
        renderScaleDirty = true
    }
    if (syncResult.budgetTierChanged) {
        forceSync = true
    }
    SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
        dirty = syncResult.workerConcurrencyDirty,
        maxBackgroundWorkers = syncResult.maxBackgroundWorkers,
        powerConstrained = syncResult.workerConcurrencyConstrained,
        sharedPool = sharedPool,
    )
    lastEffectiveMaxAvatarComplexity = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
        previousEffectiveCeiling = previousEffectiveArc,
        userMaxAvatarComplexity = avatarTracker.maxAvatarComplexity,
        avatarComplexityScale = currentBudget.avatarComplexityScale,
        deviceTier = deviceTier,
    ) {
        forceSync = true
    }
    if (syncResult.vsyncDirty) {
        presentationPacing.onVSyncDecisionChanged(syncResult.decision)
        applySurfaceFrameRate(attachedSurface?.holder?.surface, syncResult.decision)
        performanceHintController.updateTargetFps(syncResult.decision.targetFps)
        stats = stats.copy(
            batterySaverActive = effectiveBatterySaver,
            vsyncStatus = syncResult.decision.statusBadge,
            targetFps = syncResult.decision.targetFps.roundToInt(),
        )
    }
    if (syncResult.preferPowerEfficiencyChanged || syncResult.vsyncDirty) {
        performanceHintController.setPreferPowerEfficiency(syncResult.preferPowerEfficiency)
    }
}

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

internal fun resizeGlesSplitMaterialGpuCaches(
    budget: MemoryBudgetProfile,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache,
) {
    splitSpecularGpuCache.resize(
        newMaxEntries = budget.gpuSplitSpecularCacheEntries,
        newMaxBytes = budget.gpuSplitSpecularCacheBytes,
    )
    splitTransmissionThicknessGpuCache.resize(
        newMaxEntries = budget.gpuSplitTransmissionThicknessCacheEntries,
        newMaxBytes = budget.gpuSplitTransmissionThicknessCacheBytes,
    )
    splitClearcoatGpuCache.resize(
        newMaxEntries = budget.gpuSplitClearcoatCacheEntries,
        newMaxBytes = budget.gpuSplitClearcoatCacheBytes,
    )
    splitSheenGpuCache.resize(
        newMaxEntries = budget.gpuSplitSheenCacheEntries,
        newMaxBytes = budget.gpuSplitSheenCacheBytes,
    )
    diffuseTransmissionGpuCache.resize(
        newMaxEntries = budget.gpuSplitSpecularCacheEntries,
        newMaxBytes = budget.gpuSplitSpecularCacheBytes,
    )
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

internal fun evictGlesSplitMaterialCachesBySourceTextureId(
    sourceId: UUID,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
): Int = splitSpecularGpuCache.evictBySourceTextureId(sourceId) +
    splitSpecularPackCache.evictBySourceTextureId(sourceId) +
    splitClearcoatGpuCache.evictBySourceTextureId(sourceId) +
    splitClearcoatPackCache.evictBySourceTextureId(sourceId) +
    splitSheenGpuCache.evictBySourceTextureId(sourceId) +
    splitSheenPackCache.evictBySourceTextureId(sourceId) +
    splitTransmissionThicknessGpuCache.evictBySourceTextureId(sourceId) +
    splitTransmissionThicknessPackCache.evictBySourceTextureId(sourceId)

internal fun evictGlesSplitMaterialLocalTextures(
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
): Int = splitSpecularGpuCache.evictLocalTextures() +
    splitSpecularPackCache.evictLocalTextures() +
    splitClearcoatGpuCache.evictLocalTextures() +
    splitClearcoatPackCache.evictLocalTextures() +
    splitSheenGpuCache.evictLocalTextures() +
    splitSheenPackCache.evictLocalTextures() +
    splitTransmissionThicknessGpuCache.evictLocalTextures() +
    splitTransmissionThicknessPackCache.evictLocalTextures()

internal fun evictGlesSplitMaterialCachesOnTextureDestroy(
    textureId: UUID,
    replacementGlId: Int?,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
): Int {
    if (replacementGlId != null && replacementGlId != 0) return 0
    return evictGlesSplitMaterialCachesBySourceTextureId(
        sourceId = textureId,
        splitSpecularGpuCache = splitSpecularGpuCache,
        splitSpecularPackCache = splitSpecularPackCache,
        splitClearcoatGpuCache = splitClearcoatGpuCache,
        splitClearcoatPackCache = splitClearcoatPackCache,
        splitSheenGpuCache = splitSheenGpuCache,
        splitSheenPackCache = splitSheenPackCache,
        splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
        splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
    )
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
    return active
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

internal fun GlesWorldRenderer.destroyImpl() {
    if (destroyed) return
    destroyed = true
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

internal fun GlesWorldRenderer.syncSplitMaterialPackGenerations() {
    val currentSplitSpecularReadyGeneration = splitSpecularPackCache.readyGeneration
    if (currentSplitSpecularReadyGeneration != lastSplitSpecularReadyGeneration) {
        lastSplitSpecularReadyGeneration = currentSplitSpecularReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitTransThickReadyGen = splitTransmissionThicknessPackCache.readyGeneration
    if (currentSplitTransThickReadyGen != lastSplitTransmissionThicknessReadyGeneration) {
        lastSplitTransmissionThicknessReadyGeneration = currentSplitTransThickReadyGen
        retainedDrawCache.invalidate()
    }
    val currentSplitClearcoatReadyGeneration = splitClearcoatPackCache.readyGeneration
    if (currentSplitClearcoatReadyGeneration != lastSplitClearcoatReadyGeneration) {
        lastSplitClearcoatReadyGeneration = currentSplitClearcoatReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitSheenReadyGeneration = splitSheenPackCache.readyGeneration
    if (currentSplitSheenReadyGeneration != lastSplitSheenReadyGeneration) {
        lastSplitSheenReadyGeneration = currentSplitSheenReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentDiffuseTransmissionReadyGeneration = diffuseTransmissionPackCache.readyGeneration
    if (currentDiffuseTransmissionReadyGeneration != lastDiffuseTransmissionReadyGeneration) {
        lastDiffuseTransmissionReadyGeneration = currentDiffuseTransmissionReadyGeneration
        retainedDrawCache.invalidate()
    }
}
