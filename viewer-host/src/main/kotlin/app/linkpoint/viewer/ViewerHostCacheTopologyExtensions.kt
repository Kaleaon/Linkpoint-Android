package app.linkpoint.viewer

import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheLocationChangeResult
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.data.LinkpointBackupAgent
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.data.chatAutoReplaceEnabledForAccount
import app.linkpoint.viewer.data.loadChatAutoReplaceLists
import app.linkpoint.viewer.data.loadKeywordAlertConfig
import app.linkpoint.viewer.data.savePasswordEnabled
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.world.ViewportVideoRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal fun ViewerHost.clearAccountScopedState() {
    clearInMemoryGroupNoticeDigest()
    multiHudPersistence.onSessionDisconnected(clearOverrides = true)
    _hudTapMacros.value = emptyList()
    val _ = scope.launch(Dispatchers.IO) {
        val _ = offlineOutboxStore.flushPendingPeers()
    }
    pinnedOutfitIds.value = emptySet()
    outfitTagsByFolder.value = emptyMap()
    outfitColorsByFolder.value = emptyMap()
    outfitWearHistoryByFolder.value = emptyMap()
    session.setUserProtectedFolderIds(emptySet())
    vipFriendIds.value = emptySet()
    session.setVipFriendIds(emptySet())
    contactSetState.value = ContactSetState.EMPTY
    avatarMarkColors.value = emptyMap()
    resetRecentPeopleLifecycleState()
    session.clearRecentPeople()
    teleportRallyController.dismissTeleportRally()
    aoProfile.value = AoProfile()
    _aoMouselookActive.value = false
    synchronized(aoLock) {
        aoController.reset()
        aoRuntime.value = AoRuntimeState()
    }
    danceDeckController.reset()
    assetBlacklistStore.clearAll()
    safetyWatchlistStore.clearAll()
    latestWatchlistAlert.value = null
    mediaDomainFilterStore.clearAll()
    lindenLedger.reset()
    merchantReplyTemplates.reset()
    performanceDeckController.reset()
    landWatchdog.reset()
    parcelAudio.clearAccountScope()
    hopItineraryController.reset()
    regionTrackerController.reset()
    groupTitleRegionCoordinator.reset()
    hypergridPassportController.reset()
    pendingCrossGridTeleportTarget.value = null
    shoppingWishlistControllerIfCreated()?.reset()
    inventoryOrganizationController.reset()
    roleplayController.resetSessionState()
    keywordAlertConfig.value = KeywordAlertConfig()
    companionAlertFilterPolicy.invalidateKeywordMatcher()
    chatAutoReplaceEnabled.value = false
    chatAutoReplaceLists.value = DefaultAutoReplaceLists.defaults()
    clearSessionTransientSkyState()
}

internal fun ViewerHost.reloadKeywordAlertAndAutoReplacePrefs(accountKey: String = activeAccountKey()) {
    keywordAlertConfig.value = prefs.loadKeywordAlertConfig(accountKey)
    companionAlertFilterPolicy.invalidateKeywordMatcher()
    chatAutoReplaceEnabled.value = prefs.chatAutoReplaceEnabledForAccount(accountKey)
    chatAutoReplaceLists.value = prefs.loadChatAutoReplaceLists(accountKey)
}

internal suspend fun ViewerHost.switchActiveGridCacheLocked(
    grid: Grid,
    updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD,
    clearUntilRelogGroupSnoozes: Boolean = true,
    drainPendingPurges: Boolean = true,
) {
    val _ = advanceCacheTopologyEpoch()
    val targetKey = GridCacheKey.fromGrid(grid)
    val outgoingKey = caches.activeGridKey()
    val effectiveClearUntilRelog = clearUntilRelogGroupSnoozes || targetKey != outgoingKey
    prefs.activeGridCacheKey = targetKey
    if (updateLindenSession) {
        session.setActiveGrid(grid)
    }
    reloadGridScopedPrefs(
        targetKey = targetKey,
        gridKey = grid.key,
        clearUntilRelogGroupSnoozes = effectiveClearUntilRelog,
    )
    activeGridDisplayLabel.value = grid.label
    if (!updateLindenSession) {
        // A grid-switch job launched while disconnected can land after a fast
        // reconnect; never wipe account state (AO profile, pinned outfits,
        // contacts, blacklist, ledger) out from under a CONNECTED session,
        // whose CONNECTED handler already reloaded it. Pre-connect switches
        // (login, enterWorld) are not CONNECTED, so their clear still runs.
        if (session.state.value != ConnectionState.CONNECTED) {
            clearAccountScopedState()
            reloadKeywordAlertAndAutoReplacePrefs()
        }
    }
    if (targetKey == caches.activeGridKey()) {
        activeGridCacheKey.value = targetKey
        if (drainPendingPurges) {
            val _ = drainPendingGridStoragePurgesLocked()
        }
        return
    }
    cancelPendingAppSearchSyncsForGrid(outgoingKey)
    cancelPendingLookbookWritesForGrid(outgoingKey)
    cancelPendingInventorySnapshotWritesForGrid(outgoingKey, includeClosingSnapshots = false)
    cancelPendingGroupNoticeDigestWritesForGrid(outgoingKey)
    outboundChatQueue.clear()
    clearSessionNotifications()
    if (updateLindenSession && session.state.value != ConnectionState.CONNECTED) {
        clearAccountScopedState()
        reloadKeywordAlertAndAutoReplacePrefs()
    }
    chatTranslationController.resetSessionState()
    chatIntelligenceController.resetSessionState()
    clearSessionTransientSkyState()
    clearParcelLandResourcesReport()
    clearParcelBudgetFocusLocalId()
    voiceLiveCaptions.resetForDisconnect()
    voiceActionCoordinator.reset()
    parcelVideo.dismissPopOut()
    griefGuard.onSessionOrRegionReset()
    griefPanicShieldController.reset()
    mcpPolicy.resetSessionState(reason = "grid_switch", clearAuditLog = true)
    mcpApprovalNotifications.cancelForSessionReset()
    automationBannerStateFlow.value = null
    mcpController.clearUndoSnapshots()
    parcelVenueProfileController.resetTransientState()
    eventReadyKitCoordinator.cancelAll()
    withStreamingCacheResetLocked(
        resetStreamingCache = true,
        audioMode = ViewerHost.StreamingCacheResetAudioMode.FULL_RELEASE,
        afterMainTeardown = {
            clearSessionTransientStateBridge(userInitiated = false, clearTransientUserStores = true)
            parcelVenueProfileController.reloadForGrid(targetKey)
            if (session.state.value != ConnectionState.CONNECTED) {
                reloadKeywordAlertAndAutoReplacePrefs()
            }
            webViewStorage.onGridSwitched(targetKey)
        },
    ) {
        withContext(Dispatchers.IO) {
            uiSounds.stop()
            backgroundCache.resetPendingWrites()
            invalidateInMemoryAssetFetchers(clearStagedSoundFiles = false)
            try {
                caches.switchGrid(targetKey)
            } finally {
                backgroundCache.resetPendingWrites()
                clearInMemoryAssetCaches(clearStagedSoundFiles = false)
            }
            val newGridRoot = caches.rootDirectory()
            inventorySoundPreview.stop()
            soundController.switchCacheDirectory(File(newGridRoot, "sound_stage"))
            streamingCache.reconfigure(
                newRootDir = newGridRoot,
                newStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING),
                newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
            )
            activeGridCacheKey.value = targetKey
            synchronized(cacheOverviewLock) { cacheOverview.value = caches.overview() }
            backgroundCache.requestSweep(force = false)
        }
    }
    if (drainPendingPurges) {
        val _ = drainPendingGridStoragePurgesLocked()
    }
}

private fun ViewerHost.invalidateInMemoryAssetFetchers(clearStagedSoundFiles: Boolean) {
    textures.clear()
    sculpts.clear()
    meshes.clear()
    materials.clear()
    legacyMaterials.clear()
    animations.clear()
    sounds.clear()
    session.settingsAssets.clear()
    session.clearLandmarkAssetCache()
    sharedRenderPool.clear()
    streamingCache.clearMemoryCache()
    mapTileLoader.clearMemoryCache()
    if (clearStagedSoundFiles) {
        inventorySoundPreview.stop()
    }
}

private fun ViewerHost.invalidateInMemoryBucketFetchers(bucket: CacheBucket) {
    when (bucket) {
        CacheBucket.SOUNDS -> {
            sounds.clear()
        }

        CacheBucket.TEXTURES -> {
            textures.clear()
            sharedRenderPool.clear()
        }

        CacheBucket.MESHES_ASSETS -> {
            meshes.clear()
            sculpts.clear()
            animations.clear()
            session.settingsAssets.clear()
            session.clearLandmarkAssetCache()
            sharedRenderPool.clear()
        }

        CacheBucket.GLTF_ASSETS -> {
            materials.clear()
            legacyMaterials.clear()
            sharedRenderPool.clearPbrMaterialPackCaches()
        }

        CacheBucket.DOWNLOADS -> {
            streamingCache.clearMemoryCache()
            mapTileLoader.clearMemoryCache()
        }

        CacheBucket.STREAMING -> Unit
    }
}

internal fun ViewerHost.clearInMemoryAssetCaches(clearStagedSoundFiles: Boolean) {
    invalidateInMemoryAssetFetchers(clearStagedSoundFiles = clearStagedSoundFiles)
    activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
        flushTextures = true,
        flushGeometry = true,
        flushMedia = true,
    )
    _mapTileCacheTrimSignal.value += 1L
    _assetCacheClearGeneration.update { it + 1L }
}

internal fun ViewerHost.setCacheLocationExternalImpl(external: Boolean) {
    val effectiveExternal = external && hasExternalCacheDir
    val runningLabel =
        if (effectiveExternal) {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_RUNNING_EXTERNAL))
        } else {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_RUNNING_INTERNAL))
        }
    val successMessage =
        if (effectiveExternal) {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVED_EXTERNAL))
        } else {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVED_INTERNAL))
        }
    val alreadyActiveMessage =
        if (effectiveExternal) {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_ALREADY_EXTERNAL))
        } else {
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_ALREADY_INTERNAL))
        }
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = runningLabel,
        failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_FAILED)),
    ) {
        withGridCacheLock {
            val result = applyCacheLocationLocked(effectiveExternal)
            if (!result.changed) {
                alreadyActiveMessage
            } else if (result.cleanupWarnings.isEmpty()) {
                successMessage
            } else {
                "$successMessage (${result.cleanupWarnings.joinToString("; ")})"
            }
        }
    }
}

internal suspend fun ViewerHost.applyCacheLocationLockedImpl(
    requestedExternal: Boolean,
    updateOverview: Boolean = true,
): CacheLocationChangeResult {
    val _ = advanceCacheTopologyEpoch()
    val effectiveExternal = requestedExternal && hasExternalCacheDir
    val newRoot = resolveCacheRootPath(effectiveExternal)
    if (newRoot.absolutePath == caches.baseRootDirectory().absolutePath) {
        val result = caches.configureLocation(
            newRootDir = newRoot,
            isExternal = effectiveExternal,
            clearOldLocation = false,
        )
        prefs.cacheLocationExternal = effectiveExternal
        if (updateOverview) {
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
        return result
    }
    return withStreamingCacheResetLocked(resetStreamingCache = true) {
        try {
            backgroundCache.resetPendingWrites()
            val streamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING)
            val downloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS)
            val streamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
            val downloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS)
            val result = caches.configureLocation(
                newRootDir = newRoot,
                isExternal = effectiveExternal,
                clearOldLocation = true,
                onBeforeDeleteOldRoot = { nextGridRoot ->
                    inventorySoundPreview.stop()
                    soundController.switchCacheDirectory(File(nextGridRoot, "sound_stage"))
                    streamingCache.reconfigure(
                        newRootDir = nextGridRoot,
                        newStreamingLimitBytes = streamingLimitBytes,
                        newDownloadsLimitBytes = downloadsLimitBytes,
                        newStreamingEnabled = streamingEnabled,
                        newDownloadsEnabled = downloadsEnabled,
                    )
                },
            )
            prefs.cacheLocationExternal = effectiveExternal
            result
        } finally {
            if (updateOverview) {
                val _ = runCatching { publishCacheOverview(caches.overview()) }
            }
        }
    }
}

internal fun ViewerHost.setCacheBucketEnabledImpl(bucket: CacheBucket, enabled: Boolean) {
    prefs.setCacheBucketEnabled(bucket, enabled)
    trackGridCacheJob(
        scope.launch(Dispatchers.IO) {
            withGridCacheLock {
                caches.setBucketEnabled(bucket, enabled)
                val newRoot = caches.rootDirectory()
                val newStreamingLimit = caches.bucketLimitBytes(CacheBucket.STREAMING)
                val newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
                val needsStreamReset = streamingCache.willResetStreamingCache(
                    newRootDir = newRoot,
                    newStreamingLimitBytes = newStreamingLimit,
                    newStreamingEnabled = newStreamingEnabled,
                )
                withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                    streamingCache.reconfigure(
                        newRootDir = newRoot,
                        newStreamingLimitBytes = newStreamingLimit,
                        newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                        newStreamingEnabled = newStreamingEnabled,
                        newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                    )
                    caches.enforceGlobalBudget()
                    publishCacheOverview(caches.overview())
                }
            }
        },
    )
}

internal fun ViewerHost.clearCacheBucketImpl(bucket: CacheBucket) {
    val targetKey = activeGridCacheKey.value
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel =
        cacheOperationMessage(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING),
            cacheBucketLabel(bucket),
        ),
        failureFallback =
        cacheOperationMessage(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED),
            cacheBucketLabel(bucket),
        ),
    ) {
        withGridCacheLock {
            if (targetKey != caches.activeGridKey()) {
                return@withGridCacheLock cacheOperationMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SKIPPED),
                    cacheBucketLabel(bucket),
                )
            }
            val _ = advanceCacheTopologyEpoch()
            val needsStreamReset = bucket == CacheBucket.STREAMING
            withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                try {
                    backgroundCache.resetPendingWrites()
                    if (bucket == CacheBucket.SOUNDS) {
                        inventorySoundPreview.stop()
                    }
                    invalidateInMemoryBucketFetchers(bucket)
                    caches.clearBucket(bucket)
                    cacheOperationMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS),
                        cacheBucketLabel(bucket),
                    )
                } finally {
                    backgroundCache.resetPendingWrites()
                    invalidateInMemoryBucketFetchers(bucket)
                    when (bucket) {
                        CacheBucket.SOUNDS -> Unit

                        CacheBucket.TEXTURES -> {
                            activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                                flushTextures = true,
                                flushGeometry = false,
                                flushMedia = true,
                            )
                            _assetCacheClearGeneration.update { it + 1L }
                        }

                        CacheBucket.MESHES_ASSETS -> {
                            activeRenderEngineRegistry.dispatchInvalidateGpuCaches(flushTextures = false, flushGeometry = true)
                            _assetCacheClearGeneration.update { it + 1L }
                        }

                        CacheBucket.GLTF_ASSETS -> {
                            activeRenderEngineRegistry.dispatchInvalidateGpuCaches(flushTextures = true, flushGeometry = false)
                            _assetCacheClearGeneration.update { it + 1L }
                        }

                        CacheBucket.DOWNLOADS -> {
                            _mapTileCacheTrimSignal.value += 1L
                        }

                        CacheBucket.STREAMING -> Unit
                    }
                    val _ = runCatching { publishCacheOverview(caches.overview()) }
                }
            }
        }
    }
}

internal fun ViewerHost.clearAllCachesImpl() {
    val targetKey = activeGridCacheKey.value
    val gridLabel = activeGridDisplayLabel.value
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING), gridLabel),
        failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED), gridLabel),
    ) {
        withGridCacheLock {
            clearGridCacheLocked(targetKey)
        }
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS), gridLabel)
    }
}

internal suspend fun ViewerHost.clearActiveGridCachesLocked() {
    val _ = advanceCacheTopologyEpoch()
    val activeKey = caches.activeGridKey()
    cancelPendingAppSearchSyncsForGrid(activeKey)
    withStreamingCacheResetLocked(resetStreamingCache = true) {
        try {
            withContext(Dispatchers.Main) {
                webViewStorage.clearGridStorage(activeKey)
                disposeBulkUploadState()
            }
            backgroundCache.resetPendingWrites()
            inventorySoundPreview.stop()
            chatTranslationController.resetSessionState()
            chatIntelligenceController.resetSessionState()
            clearParcelLandResourcesReport()
            clearParcelBudgetFocusLocalId()
            voiceActionCoordinator.reset()
            parcelVideo.dismissPopOut()
            invalidateInMemoryAssetFetchers(clearStagedSoundFiles = true)
            try {
                caches.clearAll()
            } finally {
                backgroundCache.resetPendingWrites()
                clearInMemoryAssetCaches(clearStagedSoundFiles = true)
            }
            cancelPendingLookbookWritesForGrid(activeKey)
            val _ = outfitLookbookStore.clearGrid(activeKey)
            val _ = snapshotJournalStore.clearThumbnailsForGrid(activeKey)
            val _ = trackJournalStore.clearGrid(activeKey)
            cancelPendingInventorySnapshotWritesForGrid(activeKey)
            offlineInventorySnapshotStore.clearGrid(activeKey)
            cancelPendingGroupNoticeDigestWritesForGrid(activeKey)
            val _ = groupNoticeDigestCacheStore.clearGrid(activeKey)
            clearInMemoryGroupNoticeDigest()
            parcelAudio.clearInMemoryTrackJournalIfGridMatches(activeKey)
            prefs.clearGridSessionCaches(activeKey)
            clearInMemoryRecentPeopleForPurgedStorage()
            val _ = appSearchIndexManager.clearGrid(activeKey)
            val _ = BulkUploadSpooler.cleanupStaleDirs(
                cacheDir = app.cacheDir,
                keepDirPath = activeBulkUploadSpoolDirPath,
            )
            val _ = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
            recentTeleportLocations.value = prefs.loadRecentTeleportLocations(prefs.gridKey)
            lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(activeKey)
            cachedFavoritesRevision.value += 1L
            refreshOutfitLookbookState(syncAppSearch = false)
        } finally {
            val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
    }
}

internal fun ViewerHost.clearAllGridCachesImpl() {
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_RUNNING)),
        failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_FAILED)),
    ) {
        withGridCacheLock {
            clearAllGridCachesLocked()
        }
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_SUCCESS))
    }
}

internal suspend fun ViewerHost.clearAllGridCachesLocked() {
    val _ = advanceCacheTopologyEpoch()
    cancelAllPendingAppSearchSyncsAndJoin()
    withStreamingCacheResetLocked(resetStreamingCache = true) {
        try {
            withContext(Dispatchers.Main) {
                webViewStorage.clearAllGridsStorage()
                disposeBulkUploadState()
            }
            backgroundCache.resetPendingWrites()
            inventorySoundPreview.stop()
            chatTranslationController.resetSessionState()
            chatIntelligenceController.resetSessionState()
            clearParcelLandResourcesReport()
            clearParcelBudgetFocusLocalId()
            voiceActionCoordinator.reset()
            parcelVideo.dismissPopOut()
            invalidateInMemoryAssetFetchers(clearStagedSoundFiles = true)
            try {
                caches.clearAllGrids()
            } finally {
                backgroundCache.resetPendingWrites()
                clearInMemoryAssetCaches(clearStagedSoundFiles = true)
            }
            cancelAllPendingLookbookWrites()
            val _ = outfitLookbookStore.clearAllGrids()
            val _ = snapshotJournalStore.clearAllThumbnails()
            val _ = trackJournalStore.clearAllGrids()
            cancelAllPendingInventorySnapshotWrites()
            offlineInventorySnapshotStore.clearAllGrids()
            cancelAllPendingGroupNoticeDigestWrites()
            val _ = groupNoticeDigestCacheStore.clearAllGrids()
            clearInMemoryGroupNoticeDigest()
            parcelAudio.clearInMemoryTrackJournal()
            prefs.clearAllGridSessionCaches()
            clearInMemoryRecentPeopleForPurgedStorage()
            val _ = appSearchIndexManager.clearAll()
            val _ = chatTranslationController.clearNonTargetLanguagePacks()
            val _ = if (updatesDelegate.isInitialized()) {
                updates.clearIdleUpdateApks()
            } else {
                UpdateController.reclaimUpdateApks(
                    updatesDir = File(app.cacheDir, "updates"),
                    bytesToFree = Long.MAX_VALUE,
                )
            }
            val _ = AutoBugReporter.reclaimSharedExports(
                sharedDir = File(app.cacheDir, "shared"),
                bytesToFree = Long.MAX_VALUE,
                bypassGraceWindow = true,
            )
            val _ = uiSounds.reclaimCachedWavs(Long.MAX_VALUE)
            val activeUpload = pendingInboundUpload.value
            val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
            val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
                ?: activeBulkUploadBatchDirPath
            val _ = InboundShareStager.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeStagedPath,
                keepDirPath = activeBatchDir,
            )
            val _ = BulkUploadSpooler.cleanupStaleDirs(
                cacheDir = app.cacheDir,
                keepDirPath = activeBulkUploadSpoolDirPath,
            )
            val _ = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
            val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
            val _ = OfflineColladaExportHelper.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeColladaStagedExportPath,
            )
            val _ = SafPendingActionStore.cleanupStaleFiles(
                cacheDir = app.cacheDir,
            )
            val _ = ResidentVaultCodec.cleanupStaleFiles(
                stagingParentDir = app.cacheDir,
            )
            val _ = LinkpointBackupAgent.cleanupStaleFiles(
                filesDir = app.filesDir,
            )
            recentTeleportLocations.value = emptyList()
            lastSyncedMaturityRating.value = ""
            cachedFavoritesRevision.value += 1L
            refreshOutfitLookbookState(syncAppSearch = false)
        } finally {
            val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
    }
}

internal fun ViewerHost.clearGridCacheImpl(gridKey: String) {
    val targetKey = GridCacheKey.sanitize(gridKey)
    val gridLabel = resolveGridDisplayLabel(targetKey)
    val clearingLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING), gridLabel)
    if (!cacheOperationCoordinator.tryBegin(clearingLabel)) return
    val job = scope.launch(Dispatchers.IO) {
        cacheOperationCoordinator.runAcquired(
            failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED), gridLabel),
        ) {
            withGridCacheLock {
                clearGridCacheLocked(targetKey)
            }
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS), gridLabel)
        }
    }
    cacheOperationCoordinator.bindCompletion(job)
}

internal suspend fun ViewerHost.clearGridCacheLocked(targetKey: String) {
    val _ = advanceCacheTopologyEpoch()
    if (targetKey == caches.activeGridKey()) {
        clearActiveGridCachesLocked()
        return
    }
    cancelPendingAppSearchSyncsForGrid(targetKey)
    try {
        withContext(Dispatchers.Main) {
            webViewStorage.clearGridStorage(targetKey)
        }
        caches.clearGrid(targetKey)
        cancelPendingLookbookWritesForGrid(targetKey)
        val _ = outfitLookbookStore.clearGrid(targetKey)
        val _ = snapshotJournalStore.clearThumbnailsForGrid(targetKey)
        val _ = trackJournalStore.clearGrid(targetKey)
        cancelPendingInventorySnapshotWritesForGrid(targetKey)
        offlineInventorySnapshotStore.clearGrid(targetKey)
        cancelPendingGroupNoticeDigestWritesForGrid(targetKey)
        val _ = groupNoticeDigestCacheStore.clearGrid(targetKey)
        clearInMemoryGroupNoticeDigestIfGridMatches(targetKey)
        parcelAudio.clearInMemoryTrackJournalIfGridMatches(targetKey)
        prefs.clearGridSessionCaches(targetKey)
        cachedFavoritesRevision.value += 1L
        val _ = appSearchIndexManager.clearGrid(targetKey)
        refreshOutfitLookbookState(syncAppSearch = false)
    } finally {
        val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
        val _ = runCatching { publishCacheOverview(caches.overview()) }
    }
}

/**
 * Triggers graceful [ViewerHost.logout] for an authenticated local-network handoff release or
 * relog coordinator and suspends until [ViewerSession.logout] finishes (awaiting
 * `Incoming.LogoutReply`) or [timeoutMs] elapses.
 */
internal suspend fun ViewerHost.logoutForHandoffImpl(timeoutMs: Long = 4_500L): Boolean {
    if (session.state.value == ConnectionState.DISCONNECTED) return true
    bugReporter.recordBreadcrumb("handoff", "Graceful logout requested by local handoff peer")
    val existingJob = logoutJob
    val job = when {
        existingJob?.isActive == true -> existingJob

        session.state.value == ConnectionState.LOGGING_OUT -> null

        else -> {
            logout()
            logoutJob
        }
    }
    val completed = withTimeoutOrNull(timeoutMs) {
        if (job != null) {
            job.join()
        } else {
            val _ = session.state.first { it == ConnectionState.DISCONNECTED }
        }
        true
    } ?: false
    return completed && session.state.value == ConnectionState.DISCONNECTED
}

/**
 * Coordinates a graceful disconnect, locked disk and in-memory cache purge, and automatic relog
 * (or fallback to the pre-populated login screen when logout times out, credentials are absent,
 * or Terms of Service require explicit acceptance).
 */
internal fun ViewerHost.clearCachesAndRelogImpl(
    clearAllGrids: Boolean,
    targetGridKey: String? = null,
    logoutTimeoutMs: Long = 4_500L,
    logoutAction: suspend () -> Boolean = { logoutForHandoff(timeoutMs = logoutTimeoutMs) },
    onBeforePurge: () -> Unit = {},
) {
    val resolvedTargetKey = targetGridKey?.let(GridCacheKey::sanitize) ?: activeGridCacheKey.value
    val gridLabel = resolveGridDisplayLabel(resolvedTargetKey)
    val runningLabel = if (clearAllGrids) {
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_RELOG_RUNNING))
    } else {
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RELOG_RUNNING), gridLabel)
    }
    val failureFallback = if (clearAllGrids) {
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_FAILED))
    } else {
        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED), gridLabel)
    }
    val snapGrid = retainedGrid
    val snapName = retainedName.ifBlank { prefs.rememberedName }
    val snapSecret = retainedSecret
    val snapRemember = retainedRemember
    val isLocalGrid = snapGrid?.key == Grid.LOCAL.key
    val tosAccepted = isLocalGrid || (snapGrid != null && prefs.tosAccepted(snapGrid.key))

    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = runningLabel,
        failureFallback = failureFallback,
    ) {
        var logoutTimedOut = false
        if (session.state.value != ConnectionState.DISCONNECTED) {
            val loggedOut = logoutAction()
            if (!loggedOut) {
                logoutTimedOut = true
                logoutJob?.cancel()
                logoutJob = null
                session.cancelConnection()
                stopSessionForegroundService()
                withContext(Dispatchers.Main) {
                    clearSessionTransientStateBridge(
                        userInitiated = false,
                        clearTransientUserStores = true,
                    )
                }
            }
        }
        onBeforePurge()
        withGridCacheLock {
            if (clearAllGrids) {
                clearAllGridCachesLocked()
            } else {
                clearGridCacheLocked(resolvedTargetKey)
            }
        }
        if (logoutTimedOut) {
            val timeoutNotice = cacheOperationMessage(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RELOG_TIMEOUT),
            )
            if (snapGrid != null) {
                prefs.gridKey = snapGrid.key
                refreshActiveGrid()
            }
            loginUi.value = LoginUi.Idle
            lastDisconnectNotice.value = DisconnectNotice(reason = timeoutNotice)
            timeoutNotice
        } else if (snapGrid != null && tosAccepted && (isLocalGrid || snapSecret.isNotBlank())) {
            login(
                grid = snapGrid,
                name = snapName,
                password = snapSecret,
                remember = snapRemember,
                start = "last",
                mfaToken = "",
                savePassword = prefs.savePasswordEnabled,
                tosAccepted = tosAccepted,
            )
            if (clearAllGrids) {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_RELOG_SUCCESS))
            } else {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RELOG_SUCCESS), gridLabel)
            }
        } else {
            val signInNotice = cacheOperationMessage(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RELOG_SIGN_IN_REQUIRED),
            )
            if (snapGrid != null) {
                prefs.gridKey = snapGrid.key
                refreshActiveGrid()
            }
            loginUi.value = LoginUi.Idle
            lastDisconnectNotice.value = DisconnectNotice(reason = signInNotice)
            signInNotice
        }
    }
}

/**
 * Resolves a human-readable display label for a per-grid cache directory key by matching built-in
 * grid presets (`AGNI`, `ADITI`, `OSGRID`, `KITELY`, `LOCAL`, etc.) and saved [customGrids] via
 * [GridCacheKey.fromGrid], falling back to the raw [gridKey] for orphaned or unknown directories.
 */
fun resolveGridCacheDisplayLabel(
    gridKey: String,
    customGrids: Iterable<Grid>,
): String {
    val normalized = GridCacheKey.sanitize(gridKey)
    Grid.ALL.firstOrNull { GridCacheKey.fromGrid(it) == normalized }?.let { return it.label }
    customGrids.firstOrNull { GridCacheKey.fromGrid(it) == normalized }?.let { return it.label }
    return gridKey
}
