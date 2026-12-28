package app.linkpoint.viewer

import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.environmentAcousticsEnabled
import app.linkpoint.viewer.data.frameRateCapKey
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.maxDrawnObjects
import app.linkpoint.viewer.data.maxNonImpostorAvatars
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.data.saveSavedGraphicsPresets
import app.linkpoint.viewer.data.shadowResolutionScale
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SavedGraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun ViewerHost.applyRuntimeDeviceTierStoreAndControllerLimits(
    nextDefaults: DeviceTierDefaults,
) {
    webViewStorage.updateMaxProfiles(nextDefaults.maxWebViewProfiles)
    chatLogStore.updateMaxLogBytes(
        newMaxLogBytes = nextDefaults.chatLogMaxBytes,
        newMaxGlobalLogBytes = nextDefaults.chatLogGlobalMaxBytes,
    )
    outfitLookbookStore.updateLimits(
        maxTotalBytes = nextDefaults.outfitLookbookMaxBytes,
        maxFilesPerAccount = nextDefaults.outfitLookbookMaxFilesPerAccount,
    )
    snapshotJournalStore.updateLimits(
        maxTotalBytes = nextDefaults.snapshotJournalMaxBytes,
        maxEntriesPerAccount = nextDefaults.snapshotJournalMaxEntriesPerAccount,
    )
    lindenLedgerStore.updateLimits(
        maxRecords = nextDefaults.lindenLedgerMaxRecordsPerAccount,
        maxTotalBytes = nextDefaults.lindenLedgerMaxBytes,
    )
    notecardDraftStore.updateLimits(
        maxDraftsPerAccount = nextDefaults.notecardDraftMaxDraftsPerAccount,
        maxTotalBytes = nextDefaults.notecardDraftMaxBytes,
    )
    studioBuildSyncManifestStore.updateLimits(
        maxTotalBytes = nextDefaults.studioBuildSyncManifestMaxBytes,
    )
    offlineInventorySnapshotStore.updateLimits(
        maxBytesPerAccount = nextDefaults.inventorySnapshotMaxBytesPerAccount,
        maxTotalBytes = nextDefaults.inventorySnapshotMaxTotalBytes,
        maxItemsPerAccount = nextDefaults.inventorySnapshotMaxItemsPerAccount,
    )
    bugReporter.updateMaxReportsDirBytes(nextDefaults.bugReportsMaxBytes)
    chatIntelligenceController.updateMaxTrackedThreads(nextDefaults.chatAiMaxTrackedThreads)
    if (!nextDefaults.chatAiNativeMlKitEnabled) {
        chatIntelligenceController.onNativeMlKitDisabled()
    }
    chatTranslationController.updateLimits(
        maxLiveTranslators = nextDefaults.maxLiveTranslators,
        translationCacheMaxEntries = nextDefaults.translationCacheMaxEntries,
        maxMessageStates = nextDefaults.maxTranslationMessageStates,
    )
    companionSessionManager.enforceSessionLimit()
}

internal fun ViewerHost.applyRuntimeDeviceTierReclassificationImpl(
    newTier: DeviceTier,
    profile: DeviceHardwareProfile = _deviceHardwareProfile.value,
) {
    val nextDefaults = DeviceTierDefaults.forTier(newTier)
    prefs.updateDeviceTierDefaults(nextDefaults)
    ViewerHostBridge.updateRuntimeDeviceTier(app, profile, newTier)
    _deviceHardwareProfile.value = profile
    _deviceTier.value = newTier
    applyRuntimeDeviceTierStoreAndControllerLimits(nextDefaults)
    offlineOutboxStore.updateLimits(
        maxCachedPeersPerAccount = nextDefaults.offlineOutboxMaxCachedPeersPerAccount,
        maxTotalBytes = nextDefaults.offlineOutboxMaxBytes,
        maxStagedBuildBytes = nextDefaults.offlineOutboxStagedBuildsMaxBytes,
    )
    MobileMaterialCompiler.updateMaxCacheBytes(nextDefaults.filamatCacheMaxBytes, app)
    appSearchIndexManager.updateLimits(
        maxLandmarks = nextDefaults.appSearchMaxLandmarks,
        maxFriends = nextDefaults.appSearchMaxFriends,
    )
    appSearchSyncController.resetCachedSnapshots()
    session.applyDeviceTier(newTier, syncLocalMeshBudget = false)
    localTextureController.syncStudioLocalAssetStoreBudget(newTier)
    (assetHttp as? OkHttpViewerHttp)?.updateConcurrencyLimits(
        maxRequestsPerHost = if (newTier == DeviceTier.CONSTRAINED) {
            ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (newTier == DeviceTier.CONSTRAINED) {
            ViewerHost.ASSET_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            ViewerHost.ASSET_HTTP_MAX_REQUESTS_STANDARD
        },
    )
    (capabilityHttp as? OkHttpViewerHttp)?.updateConcurrencyLimits(
        maxRequestsPerHost = if (newTier == DeviceTier.CONSTRAINED) {
            ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (newTier == DeviceTier.CONSTRAINED) {
            ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_STANDARD
        },
    )
    WorldPicker.configureForTier(newTier)
    DynamicCubemap.trimForMaxCubemapSize(RenderTierPolicy.forTier(newTier).skyCubemapSize)
    val _ = activeRenderEngineRegistry.dispatchDeviceTier(newTier)

    if (!prefs.hasPersistedKey("shadow_detail")) {
        shadowDetail.value = prefs.shadowDetail
    }
    if (!prefs.hasPersistedKey("ssao_quality")) {
        ssaoQuality.value = prefs.ssaoQuality
    }
    if (!prefs.hasPersistedKey("glow_on")) {
        glowOn.value = prefs.glowOn
    }
    if (!prefs.hasPersistedKey("dynamic_sky_ibl")) {
        dynamicSkyIbl.value = prefs.dynamicSkyIbl
    }
    if (!prefs.hasPersistedKey("draw_distance_meters")) {
        drawDistanceMeters.value = prefs.drawDistanceMeters
    }
    if (!prefs.hasPersistedKey("max_drawn_objects")) {
        maxDrawnObjects.value = prefs.maxDrawnObjects
    }
    val resolvedVramMb = prefs.vramBudgetMb
    if (!prefs.hasPersistedKey("vram_budget_mb")) {
        vramBudgetMb.value = resolvedVramMb
    }
    applyRenderMemoryBudget(resolvedVramMb)
    localMeshController.syncLocalMeshBudget(newTier)
    mapTileLoader.updateCacheLimits(
        maxMemoryEntries = nextDefaults.worldMapTileBitmapCacheEntries,
        maxMemoryBytes = memoryBudgetProfile.mapTileCacheBytes,
        maxTileDimensionPx = mapTileMaxDimensionPx(newTier),
        preferRgb565 = newTier == DeviceTier.CONSTRAINED,
    )
    val streamingTier = AssetStreamingTier.fromDeviceTier(newTier)
    sculpts.updateTierLimits(streamingTier)
    meshes.updateTierLimits(streamingTier)
    materials.updateTierLimits(streamingTier)
    legacyMaterials.updateTierLimits(streamingTier)
    animations.updateTierLimits(streamingTier)
    sounds.updateTierLimits(streamingTier)
    soundController.updateMaxBinauralSources(nextDefaults.maxBinauralAudioSources)
    voiceLiveCaptions.updateMaxStoredSegments(nextDefaults.voiceCaptionMaxStoredSegments)
    val prevTextureMaxDim = textures.maxDimension
    textures.updateTierLimits(TextureMemoryTier.fromDeviceTier(newTier))
    if (!prefs.hasPersistedKey("max_texture_dimension")) {
        textures.updateMaxDimension(prefs.maxTextureDimension)
    }
    val currentTextureMaxDim = textures.maxDimension
    maxTextureDimension.value = currentTextureMaxDim
    val _ = sharedRenderPool.onMaxTextureDimensionChanged(prevTextureMaxDim, currentTextureMaxDim)
    if (currentTextureMaxDim < prevTextureMaxDim) {
        val _ = activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
            flushTextures = true,
            flushGeometry = false,
        )
    }
    if (!prefs.hasPersistedKey("mesh_lod_factor")) {
        lodFactor.value = prefs.lodFactor
    }
    if (!prefs.hasPersistedKey("max_avatar_complexity")) {
        maxAvatarComplexity.value = prefs.maxAvatarComplexity
    }
    if (!prefs.hasPersistedKey("max_non_impostor_avatars")) {
        maxNonImpostorAvatars.value = prefs.maxNonImpostorAvatars
    }
    if (!prefs.hasPersistedKey("avatar_physics_detail")) {
        avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
    }
    if (!prefs.hasPersistedKey("shadow_resolution_scale")) {
        shadowResolutionScale.value = prefs.shadowResolutionScale
    }
    if (!prefs.hasPersistedKey("anti_aliasing_mode")) {
        antiAliasingMode.value = prefs.antiAliasingMode
    }
    if (!prefs.hasPersistedKey("frame_rate_cap")) {
        _frameRateCap.value = FrameRateCap.byKey(prefs.frameRateCapKey)
    }
    // Aurora propagation stays with the other unset-key StateFlow updates, ahead of the
    // cellular/cache side effects below, so a failure there cannot leave it stale.
    val updateGodRays = !prefs.hasPersistedKey("aurora_god_rays_enabled")
    val updateSkyAurora = !prefs.hasPersistedKey("aurora_sky_enabled")
    if (updateGodRays || updateSkyAurora) {
        auroraSettings.update { current ->
            current.copy(
                godRaysEnabled = if (updateGodRays) prefs.auroraGodRaysEnabled else current.godRaysEnabled,
                skyAuroraEnabled = if (updateSkyAurora) prefs.auroraSkyEnabled else current.skyAuroraEnabled,
            ).normalized()
        }
    }
    // Every unset-key StateFlow update lands before the cellular/cache side
    // effects below, so a failure there cannot leave trailing flows stale.
    val updatePredictivePreloading = !prefs.hasPersistedKey("predictive_texture_preloading")
    if (updatePredictivePreloading) {
        predictiveTexturePreloading.value = prefs.predictiveTexturePreloading
    }
    if (!prefs.hasPersistedKey("keep_world_scene_in_background")) {
        keepWorldSceneInBackground.value = prefs.keepWorldSceneInBackground
    }
    if (!prefs.hasPersistedKey("pbr_materials_enabled")) {
        pbrMaterialsEnabled.value = prefs.pbrMaterialsEnabled
    }
    if (!prefs.hasPersistedKey("crt_effects_enabled")) {
        crtEffectsEnabled.value = prefs.crtEffectsEnabled
    }
    if (!prefs.hasPersistedKey("glass_effects_enabled")) {
        glassEffectsEnabled.value = prefs.glassEffectsEnabled
    }
    if (!prefs.hasPersistedKey("environment_acoustics_enabled")) {
        val nextEnvAcoustics = prefs.environmentAcousticsEnabled
        audioSettings.update { current ->
            if (current.environmentAcousticsEnabled == nextEnvAcoustics) {
                current
            } else {
                current.copy(environmentAcousticsEnabled = nextEnvAcoustics)
            }
        }
    }
    val previousSystemSearchEnabled = systemSearchIndexingEnabled.value
    if (!prefs.hasPersistedKey(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED)) {
        systemSearchIndexingEnabled.value = prefs.systemSearchIndexingEnabled
    }
    if (previousSystemSearchEnabled && !systemSearchIndexingEnabled.value) {
        cancelAppSearchFriendsSync(resetCache = true)
        scope.launch(Dispatchers.IO) {
            val _ = appSearchIndexManager.clearAll()
            appSearchIndexManager.close()
        }
    }
    val resolvedCacheLimitMb = if (!prefs.hasPersistedKey("cache_total_limit_mb")) {
        prefs.cacheTotalLimitMb.also { cacheTotalLimitMb.value = it }
    } else {
        null
    }
    if (updatePredictivePreloading) {
        runCatching { syncCellularDataSaverRuntime() }
            .onFailure { t ->
                val _ = bugReporter.captureException(
                    throwable = t,
                    title = "Cellular data saver sync failed during tier reclassification",
                )
            }
    }
    if (resolvedCacheLimitMb != null) {
        runCatching { applyCacheTotalLimitMbAsync(resolvedCacheLimitMb) }
            .onFailure { t ->
                val _ = bugReporter.captureException(
                    throwable = t,
                    title = "Cache limit reconfigure failed during tier reclassification",
                )
            }
    }
}

internal fun ViewerHost.dismissPersistedRenderFallbackNoticeImpl() {
    if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
        prefs.renderCrashRecoveryNotice = ""
    }
    val cur = renderBackendStatus.value
    if (cur.crashRecoveryReverted) {
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = renderEngineBackend.value,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = filamentGraphicsApi.value,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
        ).copy(noticeDismissed = true)
    } else if (!cur.noticeDismissed) {
        renderBackendStatus.value = cur.copy(noticeDismissed = true)
    }
}

internal fun ViewerHost.retryFilamentOrVulkanRendererImpl() {
    val cur = renderBackendStatus.value
    if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
        prefs.renderCrashRecoveryNotice = ""
    }
    RenderBackendProbe.clearVulkanAutoFallback(prefs)
    val targetApi = if (cur.crashRecoveryReverted) {
        cur.requestedFilamentApi
    } else {
        filamentGraphicsApi.value
    }
    prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
    renderEngineBackend.value = RenderEngineBackend.FILAMENT
    prefs.filamentGraphicsApiKey = targetApi.key
    filamentGraphicsApi.value = targetApi
    renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
        requested = RenderEngineBackend.FILAMENT,
        glesMajor = cur.detectedGlesMajor,
        glesMinor = cur.detectedGlesMinor,
        filamentApiPreference = targetApi,
        vulkanCapability = cur.vulkanCapability,
        vulkanRuntimeFallbackActive = false,
    )
    renderEngineRetryNonce.update { it + 1 }
}

internal fun ViewerHost.currentGraphicsSnapshotImpl(): GraphicsQualitySnapshot = GraphicsQualitySnapshot(
    drawDistanceMeters = drawDistanceMeters.value,
    maxDrawnObjects = maxDrawnObjects.value,
    lodFactor = lodFactor.value,
    dynamicResolutionEnabled = dynamicResolutionEnabled.value,
    shadowDetail = shadowDetail.value,
    shadowResolutionScale = shadowResolutionScale.value,
    glowOn = glowOn.value,
    bounceLightLevel = bounceLightLevel.value,
    adaptiveExposure = adaptiveExposure.value,
    dynamicSkyIbl = dynamicSkyIbl.value,
    gpuSkinningEnabled = gpuSkinningEnabled.value,
    vramBudgetMb = vramBudgetMb.value,
    maxTextureDimension = maxTextureDimension.value,
    maxAvatarComplexity = maxAvatarComplexity.value,
    maxNonImpostorAvatars = maxNonImpostorAvatars.value,
    avatarPhysicsDetail = avatarPhysicsDetail.value,
    antiAliasingMode = antiAliasingMode.value,
    ssaoQuality = ssaoQuality.value,
    ssrEnabled = ssrEnabled.value,
    keepWorldSceneInBackground = keepWorldSceneInBackground.value,
    predictiveTexturePreloading = predictiveTexturePreloading.value,
    auroraGodRaysEnabled = auroraSettings.value.godRaysEnabled,
    auroraSkyEnabled = auroraSettings.value.skyAuroraEnabled,
    pbrMaterialsEnabled = pbrMaterialsEnabled.value,
)

internal fun ViewerHost.applyGraphicsSnapshotImpl(snapshot: GraphicsQualitySnapshot) {
    val s = snapshot.clamped()
    setDrawDistanceMeters(s.drawDistanceMeters)
    setMaxDrawnObjects(s.maxDrawnObjects)
    setLodFactor(s.lodFactor)
    setDynamicResolutionEnabled(s.dynamicResolutionEnabled)
    setShadowDetail(s.shadowDetail)
    setShadowResolutionScale(s.shadowResolutionScale)
    setGlowOn(s.glowOn)
    setBounceLightLevel(s.bounceLightLevel)
    setAdaptiveExposure(s.adaptiveExposure)
    setDynamicSkyIbl(s.dynamicSkyIbl)
    setGpuSkinningEnabled(s.gpuSkinningEnabled)
    setVramBudgetMb(s.vramBudgetMb)
    setMaxTextureDimension(s.maxTextureDimension)
    setMaxAvatarComplexity(s.maxAvatarComplexity)
    setMaxNonImpostorAvatars(s.maxNonImpostorAvatars)
    setAvatarPhysicsDetail(s.avatarPhysicsDetail)
    setAntiAliasingMode(s.antiAliasingMode)
    setSsaoQuality(s.ssaoQuality)
    setSsrEnabled(s.ssrEnabled)
    setKeepWorldSceneInBackground(s.keepWorldSceneInBackground)
    setPredictiveTexturePreloading(s.predictiveTexturePreloading)
    setAuroraGodRaysEnabled(s.auroraGodRaysEnabled)
    auroraWeather.setAuroraSkyEnabled(s.auroraSkyEnabled)
    setPbrMaterialsEnabled(s.pbrMaterialsEnabled)
}

/**
 * Applies [snapshot] to live graphics [kotlinx.coroutines.flow.StateFlow]s and renderer runtime
 * budgets without persisting any graphics preference keys to `SharedPreferences`.
 *
 * Used by automatic venue profile application and baseline restoration so runtime overrides never
 * shadow user-uncustomized defaults during later [applyRuntimeDeviceTierReclassificationImpl].
 */
internal fun ViewerHost.applyRuntimeGraphicsSnapshotImpl(snapshot: GraphicsQualitySnapshot) {
    val s = snapshot.clamped()
    drawDistanceMeters.value = s.drawDistanceMeters
    maxDrawnObjects.value = s.maxDrawnObjects
    lodFactor.value = s.lodFactor
    dynamicResolutionEnabled.value = s.dynamicResolutionEnabled
    shadowDetail.value = s.shadowDetail
    shadowResolutionScale.value = s.shadowResolutionScale
    glowOn.value = s.glowOn
    bounceLightLevel.value = s.bounceLightLevel
    adaptiveExposure.value = s.adaptiveExposure
    dynamicSkyIbl.value = s.dynamicSkyIbl
    gpuSkinningEnabled.value = s.gpuSkinningEnabled
    vramBudgetMb.value = s.vramBudgetMb
    applyRenderMemoryBudget(s.vramBudgetMb)
    val textureCeiling = minOf(
        TextureFetcher.MAX_SUPPORTED_DIMENSION,
        textureMemoryTier.maxAllowedDimension,
        textures.tierMaxDimension,
        textures.hardwareMaxDimension,
    )
    val coercedTextureDim = s.maxTextureDimension.coerceIn(
        TextureFetcher.MIN_PRELOAD_MIP_DIM.coerceAtMost(textureCeiling),
        textureCeiling,
    )
    maxTextureDimension.value = coercedTextureDim
    val effectiveTextureDim = CellularDataSaverPolicy.effectiveMaxTextureDimension(
        savedDimension = coercedTextureDim,
        saverActive = cellularDataSaverActive.value,
        preset = cellularDataSaverPreset.value,
    )
    applyRuntimeMaxTextureDimension(effectiveTextureDim)
    maxAvatarComplexity.value = s.maxAvatarComplexity
    maxNonImpostorAvatars.value = s.maxNonImpostorAvatars
    avatarPhysicsDetail.value = s.avatarPhysicsDetail
    antiAliasingMode.value = s.antiAliasingMode
    ssaoQuality.value = s.ssaoQuality
    ssrEnabled.value = s.ssrEnabled
    keepWorldSceneInBackground.value = s.keepWorldSceneInBackground
    if (s.keepWorldSceneInBackground) {
        cancelBackgroundWorldTeardown()
    } else if (!appInForeground.value) {
        scheduleBackgroundWorldTeardown()
    }
    predictiveTexturePreloading.value = s.predictiveTexturePreloading
    if (!rlvaEnabled.value || session.rlva.canSetEnvironment()) {
        auroraSettings.update { current ->
            current.copy(
                godRaysEnabled = s.auroraGodRaysEnabled,
                skyAuroraEnabled = s.auroraSkyEnabled,
            ).normalized()
        }
    }
    pbrMaterialsEnabled.value = s.pbrMaterialsEnabled
}

internal fun ViewerHost.applyRuntimeDrawDistanceAndComplexityImpl(
    drawDistanceMeters: Float,
    maxAvatarComplexity: Int,
) {
    this.drawDistanceMeters.value = RenderSettingBounds.clampDrawDistance(drawDistanceMeters)
    this.maxAvatarComplexity.value = maxAvatarComplexity.coerceIn(20_000, 350_000)
}

internal fun ViewerHost.saveGraphicsPresetImpl(rawName: String): Boolean {
    val name = SavedGraphicsPresetCodec.sanitizeName(rawName)
    if (name.isEmpty()) return false
    val entry = SavedGraphicsPreset(name = name, snapshot = currentGraphicsSnapshot())
    val updated = (savedGraphicsPresets.value.filterNot { it.name.equals(name, ignoreCase = true) } + entry)
        .takeLast(SavedGraphicsPresetCodec.MAX_SAVED_PRESETS)
    prefs.saveSavedGraphicsPresets(updated)
    savedGraphicsPresets.value = updated
    return true
}

internal fun ViewerHost.deleteSavedGraphicsPresetImpl(name: String) {
    val updated = savedGraphicsPresets.value.filterNot { it.name.equals(name, ignoreCase = true) }
    prefs.saveSavedGraphicsPresets(updated)
    savedGraphicsPresets.value = updated
}

internal fun ViewerHost.applyRenderMemoryBudgetImpl(requestedVramMb: Int) {
    val profile = MemoryBudgetProfile.forAndroidContext(
        context = app,
        vramBudgetMb = requestedVramMb,
        deviceTier = deviceTier,
    )
    memoryBudgetProfile = profile
    sharedRenderPool.applyBudgetProfile(profile)
    applyMeshCacheLimits(profile)
    materials.updateCacheLimits(profile.materialCacheBytes)
    sculpts.updateCacheLimits(profile.sculptCacheBytes)
    textures.updateCacheLimits(
        maxDecodedCacheBytes = minOf(
            profile.textureDecodedCacheBytes,
            textureMemoryTier.maxDecodedCacheBytes,
        ),
        maxMipCacheBytes = minOf(
            profile.textureMipCacheBytes,
            textureMemoryTier.maxMipCacheBytes,
        ),
        maxStagedRawBytes = profile.textureStagedRawBytes,
    )
    legacyMaterials.updateCacheLimits(profile.legacyMaterialCacheEntries)
    animations.updateCacheLimits(profile.animCacheBytes)
    sounds.updateCacheLimits(profile.soundRawCacheBytes)
    soundController.updateCacheLimits(profile.soundPcmCacheBytes)
    backgroundCache.updateCacheLimits(profile.backgroundPendingWriteBytes)
    streamingCache.updateCacheLimits(profile.coilMemoryCacheBytes)
    mapTileLoader.updateCacheLimits(maxMemoryBytes = profile.mapTileCacheBytes)
    localMeshController.syncLocalMeshBudget(deviceTier)
}

internal fun ViewerHost.applyRuntimeMaxTextureDimensionImpl(dimension: Int) {
    val prev = textures.maxDimension
    textures.updateMaxDimension(dimension)
    val current = textures.maxDimension
    val _ = sharedRenderPool.onMaxTextureDimensionChanged(prev, current)
    if (prev != current) {
        val _ = activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
            flushTextures = true,
            flushGeometry = false,
        )
    }
}

internal fun ViewerHost.applyMaxTextureDimensionImpl(dimension: Int) {
    val ceiling = minOf(
        TextureFetcher.MAX_SUPPORTED_DIMENSION,
        textureMemoryTier.maxAllowedDimension,
        textures.tierMaxDimension,
        textures.hardwareMaxDimension,
    )
    maxTextureDimension.value = dimension.coerceIn(
        TextureFetcher.MIN_PRELOAD_MIP_DIM.coerceAtMost(ceiling),
        ceiling,
    )
    syncCellularDataSaverRuntime()
}
