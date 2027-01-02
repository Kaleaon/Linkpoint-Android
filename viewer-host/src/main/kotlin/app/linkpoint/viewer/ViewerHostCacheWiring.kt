package app.linkpoint.viewer

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.ExternalStorageReclaimPolicy
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.ViewportVideoRecorder
import java.io.File

internal fun createViewerHostAssetCacheManager(runtime: ViewerHostRuntime): AssetCacheManager = with(runtime) {
    AssetCacheManager(
        initialRootDir = resolveCacheRoot(effectiveInitialExternal),
        initialTotalLimitBytes = prefs.cacheTotalLimitMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
        initialPolicy = DiskSpacePolicy(
            minFreeDiskBytes = prefs.cacheMinFreeDiskMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            autoPurgeEnabled = prefs.cacheAutoPurgeEnabled,
        ),
        externalBytesProvider = { bucket ->
            with(runtime.host) {
                when (bucket) {
                    CacheBucket.STREAMING -> streamingCacheRef?.streamingBytesUsed() ?: 0L
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.downloadsExtraBytesUsed() ?: 0L
                    CacheBucket.SOUNDS -> soundControllerRef?.stagedBytesUsed() ?: 0L
                    else -> 0L
                }
            }
        },
        externalClearer = { bucket ->
            with(runtime.host) {
                when (bucket) {
                    CacheBucket.STREAMING -> streamingCacheRef?.clearStreamingCache()
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.clearDownloadsExtraCache()
                    CacheBucket.SOUNDS -> soundControllerRef?.clearStagedSounds()
                    else -> Unit
                }
            }
        },
        externalReclaimer = { bucket, bytesToFree ->
            with(runtime.host) {
                if (bytesToFree <= 0L) {
                    PurgeResult()
                } else {
                    when (bucket) {
                        CacheBucket.DOWNLOADS -> streamingCacheRef?.reclaimDownloadsExtraBytes(bytesToFree) ?: PurgeResult()
                        CacheBucket.SOUNDS -> soundControllerRef?.reclaimStagedBytes(bytesToFree) ?: PurgeResult()
                        CacheBucket.STREAMING -> streamingCacheRef?.reclaimStreamingBytes(bytesToFree) ?: PurgeResult()
                        else -> PurgeResult()
                    }
                }
            }
        },
        externalAgePurger = { bucket, cutoff ->
            with(runtime.host) {
                if (cutoff <= 0L) {
                    PurgeResult()
                } else {
                    when (bucket) {
                        CacheBucket.DOWNLOADS -> streamingCacheRef?.purgeDownloadsExtraOlderThan(cutoff) ?: PurgeResult()
                        CacheBucket.SOUNDS -> soundControllerRef?.purgeStagedOlderThan(cutoff) ?: PurgeResult()
                        CacheBucket.STREAMING -> streamingCacheRef?.purgeStreamingOlderThan(cutoff) ?: PurgeResult()
                        else -> PurgeResult()
                    }
                }
            }
        },
        freeSpaceProvider = ::queryFreeDiskBytesFor,
        initialGridKey = initialGridCacheKey,
        initialBucketEnabled = CacheBucket.entries.associateWith { prefs.isCacheBucketEnabled(it) },
        eagerScan = false,
        externalStorageContributors = listOf(
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_VAULT_STAGING,
                purgePriority = -9,
                bytesUsedProvider = {
                    with(runtime.host) {
                        ResidentVaultCodec.stagedBytesUsed(app.cacheDir) +
                            LinkpointBackupAgent.stagedBytesUsed(app.filesDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        val vaultPurged = ResidentVaultCodec.reclaimStaleBytes(
                            stagingParentDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                        )
                        val remainingBytes = (bytesToFree - vaultPurged.bytesFreed).coerceAtLeast(0L)
                        val backupPurged = if (remainingBytes > 0L) {
                            LinkpointBackupAgent.reclaimStaleFiles(
                                filesDir = app.filesDir,
                                bytesToFree = remainingBytes,
                                bypassGraceWindow = false,
                            )
                        } else {
                            PurgeResult()
                        }
                        PurgeResult(
                            filesRemoved = vaultPurged.filesRemoved + backupPurged.filesRemoved,
                            bytesFreed = vaultPurged.bytesFreed + backupPurged.bytesFreed,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SAF_PENDING_ACTIONS,
                purgePriority = -8,
                bytesUsedProvider = {
                    with(runtime.host) {
                        SafPendingActionStore.stagedBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        SafPendingActionStore.reclaimStaleBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE,
                purgePriority = -7,
                bytesUsedProvider = {
                    with(runtime.host) {
                        OfflineColladaExportHelper.stagedBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        OfflineColladaExportHelper.reclaimStaleBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                            keepFilePath = activeColladaStagedExportPath,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP,
                purgePriority = -6,
                bytesUsedProvider = {
                    with(runtime.host) {
                        ViewportVideoRecorder.orphanClipBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        ViewportVideoRecorder.reclaimOrphanClipBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES,
                purgePriority = -5,
                bytesUsedProvider = {
                    with(runtime.host) {
                        InboundShareStager.stagedBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        val activeUpload = pendingInboundUpload.value
                        val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
                        val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
                            ?: activeBulkUploadBatchDirPath
                        InboundShareStager.reclaimStaleBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                            keepFilePath = activeStagedPath,
                            keepDirPath = activeBatchDir,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL,
                purgePriority = -4,
                bytesUsedProvider = {
                    with(runtime.host) {
                        BulkUploadSpooler.spooledBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        BulkUploadSpooler.reclaimStaleBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                            keepDirPath = activeBulkUploadSpoolDirPath,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS,
                purgePriority = -4,
                bytesUsedProvider = {
                    with(runtime.host) {
                        SoundStudioChunkStager.stagedBytesUsed(app.cacheDir)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        SoundStudioChunkStager.reclaimStaleBytes(
                            cacheDir = app.cacheDir,
                            bytesToFree = bytesToFree,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                purgePriority = -3,
                bytesUsedProvider = {
                    with(runtime.host) {
                        UpdateController.cachedUpdateBytes(File(app.cacheDir, "updates"))
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        if (updatesDelegate.isInitialized()) {
                            updates.reclaimUpdateApks(bytesToFree)
                        } else {
                            UpdateController.reclaimUpdateApks(
                                updatesDir = File(app.cacheDir, "updates"),
                                bytesToFree = bytesToFree,
                            )
                        }
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                purgePriority = -2,
                bytesUsedProvider = {
                    with(runtime.host) {
                        AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "shared"))
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        AutoBugReporter.reclaimSharedExports(
                            sharedDir = File(app.cacheDir, "shared"),
                            bytesToFree = bytesToFree,
                            bypassGraceWindow = false,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                purgePriority = -1,
                bytesUsedProvider = {
                    with(runtime.host) {
                        uiSoundsRef?.cachedWavBytesUsed()
                            ?: AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "ui_sounds"))
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        uiSoundsRef?.reclaimCachedWavs(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                purgePriority = 0,
                snapshotProvider = {
                    with(runtime.host) {
                        val snapshot = webViewStorageRef?.cachedStorageSnapshot()
                        if (snapshot == null) {
                            ExternalStorageSnapshot()
                        } else {
                            ExternalStorageSnapshot(
                                sharedBytes = snapshot.sharedBytes,
                                perGridBytes = snapshot.perGridBytes,
                                sharedReclaimableBytes = 0L,
                            )
                        }
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        webViewStorageRef?.reclaimInactiveProfiles(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                purgePriority = 1,
                snapshotProvider = {
                    with(runtime.host) {
                        chatTranslationControllerRef?.externalStorageSnapshot()
                            ?: ExternalStorageSnapshot(sharedReclaimableBytes = 0L)
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        chatTranslationControllerRef?.reclaimUnusedLanguagePacksBlocking(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                purgePriority = 2,
                bytesUsedProvider = { with(runtime.host) { MobileMaterialCompiler.cacheSizeBytes(app) } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        MobileMaterialCompiler.reclaimCacheBytes(app, bytesToFree)
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK,
                purgePriority = 3,
                perGridBytesProvider = { with(runtime.host) { outfitLookbookStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        outfitLookbookStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS,
                purgePriority = 4,
                perGridBytesProvider = { with(runtime.host) { snapshotJournalStoreRef?.perGridThumbnailBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        snapshotJournalStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX,
                purgePriority = 5,
                bytesUsedProvider = { with(runtime.host) { AppSearchIndexManager.legacyLocalStorageBytes(app) } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        AppSearchIndexManager.reclaimLegacyLocalStorageBytes(app, bytesToFree)
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BUG_REPORTS,
                purgePriority = 6,
                bytesUsedProvider = { with(runtime.host) { bugReporter.totalReportsDirBytes() } },
                reclaimer = bugReporter::reclaimBytes,
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                purgePriority = 7,
                bytesUsedProvider = { with(runtime.host) { chatLogStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { chatLogStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        chatLogStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
                purgePriority = 8,
                bytesUsedProvider = { with(runtime.host) { notecardDraftStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { notecardDraftStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        notecardDraftStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX,
                purgePriority = 9,
                perGridBytesProvider = { with(runtime.host) { snapshotJournalStoreRef?.perGridIndexBytesOnDisk() ?: emptyMap() } },
                reclaimPolicy = ExternalStorageReclaimPolicy.Exempt(
                    "Snapshot journal metadata index is preserved; thumbnail blobs are reclaimed via CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS",
                ),
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER,
                purgePriority = 10,
                bytesUsedProvider = { with(runtime.host) { lindenLedgerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { lindenLedgerStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        lindenLedgerStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX,
                purgePriority = 11,
                perGridBytesProvider = { with(runtime.host) { offlineOutboxStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        offlineOutboxStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL,
                purgePriority = 12,
                perGridBytesProvider = { with(runtime.host) { trackJournalStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        trackJournalStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            onAccountReclaimed = { reclaimedScope ->
                                parcelAudioRef?.clearInMemoryTrackJournalIfAccountMatches(reclaimedScope)
                            },
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS,
                purgePriority = 13,
                bytesUsedProvider = { with(runtime.host) { offlineInventorySnapshotStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { offlineInventorySnapshotStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        offlineInventorySnapshotStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST,
                purgePriority = 18,
                bytesUsedProvider = { with(runtime.host) { groupNoticeDigestCacheStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { groupNoticeDigestCacheStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        groupNoticeDigestCacheStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
                purgePriority = 16,
                bytesUsedProvider = { with(runtime.host) { hopItineraryStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { hopItineraryStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        hopItineraryStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeAccountKey(),
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            LocalGridRuntime.studioProjectStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ViewerHostBridge.offlineBuildStudioStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
                purgePriority = 14,
                bytesUsedProvider = {
                    with(runtime.host) {
                        (rentLeaseStoreRef?.sharedLegacyBytesOnDisk() ?: 0L) +
                            (tenantLeaseStoreRef?.sharedLegacyBytesOnDisk() ?: 0L)
                    }
                },
                perGridBytesProvider = {
                    with(runtime.host) {
                        val merged = LinkedHashMap<String, Long>()
                        rentLeaseStoreRef?.perGridBytesOnDisk()?.forEach { (grid, bytes) ->
                            merged[grid] = (merged[grid] ?: 0L) + bytes
                        }
                        tenantLeaseStoreRef?.perGridBytesOnDisk()?.forEach { (grid, bytes) ->
                            merged[grid] = (merged[grid] ?: 0L) + bytes
                        }
                        merged
                    }
                },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        val activeScope = activeAccountKey()
                        val first = rentLeaseStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeScope,
                        ) ?: PurgeResult()
                        val remaining = (bytesToFree - first.bytesFreed).coerceAtLeast(0L)
                        if (remaining > 0L) {
                            val second = tenantLeaseStoreRef?.reclaimBytes(
                                bytesToFree = remaining,
                                activeAccountScope = activeScope,
                            ) ?: PurgeResult()
                            first + second
                        } else {
                            first
                        }
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES,
                purgePriority = 15,
                bytesUsedProvider = { with(runtime.host) { studioLocalAssetStoreRef?.totalBytesOnDisk() ?: 0L } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        studioLocalAssetStoreRef?.reclaimOrphanTempBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC,
                purgePriority = 17,
                bytesUsedProvider = { with(runtime.host) { studioBuildSyncManifestStoreRef?.sharedLegacyBytesOnDisk() ?: 0L } },
                perGridBytesProvider = { with(runtime.host) { studioBuildSyncManifestStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        studioBuildSyncManifestStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
                purgePriority = 19,
                perGridBytesProvider = { with(runtime.host) { spatialPinStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        spatialPinStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeAccountKey(),
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
                purgePriority = 20,
                perGridBytesProvider = { with(runtime.host) { performanceDeckStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        performanceDeckStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeAccountKey(),
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_GESTURE_SOUNDBOARD,
                purgePriority = 21,
                perGridBytesProvider = { with(runtime.host) { gestureSoundboardStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        gestureSoundboardStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeAccountKey(),
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS,
                purgePriority = 22,
                perGridBytesProvider = { with(runtime.host) { scriptDialogShortcutsStoreRef?.perGridBytesOnDisk() ?: emptyMap() } },
                reclaimer = { bytesToFree ->
                    with(runtime.host) {
                        scriptDialogShortcutsStoreRef?.reclaimBytes(
                            bytesToFree = bytesToFree,
                            activeAccountScope = activeAccountKey(),
                        ) ?: PurgeResult()
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SHOPPING_WISHLISTS,
                purgePriority = 23,
                bytesUsedProvider = { runtime.shoppingWishlistStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { runtime.shoppingWishlistStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    runtime.shoppingWishlistStoreRef?.reclaimBytes(
                        bytesToFree = bytesToFree,
                        activeAccountScope = activeAccountKey(),
                    ) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_MUTE_LIST_CACHE,
                purgePriority = 24,
                perGridBytesProvider = { prefs.blobStore.perGridMuteListBytesOnDisk() },
                reclaimer = { bytesToFree -> prefs.blobStore.reclaimMuteListBytes(bytesToFree) },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_PREFS_USER_BLOBS,
                purgePriority = 25,
                bytesUsedProvider = { prefs.blobStore.sharedLegacyUserBlobBytesOnDisk() },
                perGridBytesProvider = { prefs.blobStore.perGridUserBlobBytesOnDisk() },
                reclaimer = { bytesToFree ->
                    prefs.blobStore.reclaimUserBlobBytes(
                        bytesToFree = bytesToFree,
                        activeAccountScope = activeAccountKey(),
                        activeGridKey = activeGridCacheKey.value,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
        ) + localPersistenceExternalStorageContributors(),
        onStreamingDirDeleted = { dir -> with(runtime.host) { streamingCacheRef?.deleteStreamingDirectory(dir) } },
        initialExternalLocation = effectiveInitialExternal,
    )
}

private fun ViewerHostRuntime.localPersistenceExternalStorageContributors(): List<ExternalStorageContributor> = listOf(
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS,
        purgePriority = 26,
        bytesUsedProvider = { inventorySmartCollectionStore.sharedLegacyBytesOnDisk() },
        perGridBytesProvider = { inventorySmartCollectionStore.perGridBytesOnDisk() },
        reclaimer = { bytesToFree ->
            inventorySmartCollectionStore.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            )
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_INVENTORY_ITEM_TAGS,
        purgePriority = 27,
        bytesUsedProvider = { inventoryItemTagStore.sharedLegacyBytesOnDisk() },
        perGridBytesProvider = { inventoryItemTagStore.perGridBytesOnDisk() },
        reclaimer = { bytesToFree ->
            inventoryItemTagStore.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            )
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_HYPERGRID_PASSPORT,
        purgePriority = 28,
        bytesUsedProvider = { hypergridPassportStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { hypergridPassportStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            hypergridPassportStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER,
        purgePriority = 29,
        bytesUsedProvider = { groupNoticeComposerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { groupNoticeComposerStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            groupNoticeComposerStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_STREAM_LIBRARY,
        purgePriority = 30,
        bytesUsedProvider = {
            val store = streamLibraryStoreRef ?: StreamLibraryStore(StreamLibraryStore.defaultFile(app))
            store.totalBytesOnDisk()
        },
        reclaimer = { bytesToFree ->
            val store = streamLibraryStoreRef ?: StreamLibraryStore(StreamLibraryStore.defaultFile(app))
            store.reclaimBytes(
                bytesToFree = bytesToFree,
                onReclaimed = { remaining ->
                    with(host) {
                        parcelAudioRef?.syncBookmarksAfterReclaim(remaining.bookmarks)
                    }
                },
            )
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_REGION_TRACKER,
        purgePriority = 31,
        bytesUsedProvider = { regionTrackerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { regionTrackerStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            regionTrackerStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_SCRIPT_REVISIONS,
        purgePriority = 32,
        bytesUsedProvider = { scriptRevisionStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { scriptRevisionStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            scriptRevisionStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES,
        purgePriority = 33,
        perGridBytesProvider = { merchantReplyTemplateStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            merchantReplyTemplateStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_EXPLORATION_PASSPORT,
        purgePriority = 34,
        bytesUsedProvider = { explorationPassportStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { explorationPassportStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            explorationPassportStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER,
        purgePriority = 35,
        bytesUsedProvider = { incidentEvidenceLockerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { incidentEvidenceLockerStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            incidentEvidenceLockerStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_GROUP_TITLE_REGION_RULES,
        purgePriority = 36,
        bytesUsedProvider = { groupTitleRegionRuleStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { groupTitleRegionRuleStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            groupTitleRegionRuleStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
    ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_IM_INBOX_TRIAGE,
        purgePriority = 37,
        bytesUsedProvider = { imInboxTriageStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
        perGridBytesProvider = { imInboxTriageStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
        reclaimer = { bytesToFree ->
            imInboxTriageStoreRef?.reclaimBytes(
                bytesToFree = bytesToFree,
                activeAccountScope = activeAccountKey(),
            ) ?: PurgeResult()
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    ),
)
