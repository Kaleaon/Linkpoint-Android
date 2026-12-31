package app.linkpoint.viewer

import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.groups.ScheduledGroupNoticeWorkScheduler
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

fun ViewerHost.setCacheAutoPurgeEnabledImpl(enabled: Boolean) {
    prefs.cacheAutoPurgeEnabled = enabled
    cacheAutoPurgeEnabled.value = enabled
    trackGridCacheJob(
        scope.launch(Dispatchers.IO) {
            withGridCacheLock {
                caches.setDiskSpacePolicy(
                    caches.diskSpacePolicy().copy(autoPurgeEnabled = enabled),
                )
                synchronized(cacheOverviewLock) {
                    cacheOverview.update { it.copy(autoPurgeEnabled = enabled) }
                }
            }
            if (enabled) {
                backgroundCache.requestSweep(force = false)
            }
        },
    )
}

fun ViewerHost.setCacheMinFreeDiskMbImpl(minFreeMb: Int) {
    prefs.cacheMinFreeDiskMb = minFreeMb
    val applied = prefs.cacheMinFreeDiskMb
    cacheMinFreeDiskMb.value = applied
    trackGridCacheJob(
        scope.launch(Dispatchers.IO) {
            val minFreeBytes = applied.toLong() * AssetCacheManager.BYTES_PER_MIB
            withGridCacheLock {
                caches.setDiskSpacePolicy(
                    caches.diskSpacePolicy().copy(
                        minFreeDiskBytes = minFreeBytes,
                    ),
                )
                synchronized(cacheOverviewLock) {
                    cacheOverview.update {
                        it.copy(
                            minFreeDiskBytes = minFreeBytes,
                            diskPressureActive = caches.isDiskPressureActive(),
                        )
                    }
                }
            }
            backgroundCache.requestSweep(force = false)
        },
    )
}

fun ViewerHost.runBackgroundCacheMaintenanceNowImpl() {
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = cacheOperationMessage(ViewerHostR.string.settings_cache_operation_purge_running),
        failureFallback = cacheOperationMessage(ViewerHostR.string.settings_cache_operation_purge_failed),
    ) {
        val startEpoch = cacheTopologyEpoch.get()
        try {
            val summary = backgroundCache.runMaintenanceNow(forceSweep = true)
            if (summary.filesRemoved > 0) {
                cacheOperationQuantityMessage(
                    ViewerHostR.plurals.settings_cache_operation_purged,
                    summary.filesRemoved,
                    summary.filesRemoved,
                    AssetCacheManager.formatBytes(summary.bytesFreed),
                )
            } else {
                cacheOperationMessage(ViewerHostR.string.settings_cache_operation_maintenance_complete)
            }
        } finally {
            val _ = runCatching {
                if (cacheTopologyEpoch.get() == startEpoch) {
                    publishSweepCacheOverview(caches.overview(), startEpoch)
                }
            }
        }
    }
}

internal fun ViewerHost.applyMeshCacheLimits(profile: MemoryBudgetProfile) {
    meshes.updateCacheLimits(
        maxRawCacheBytes = profile.meshRawCacheBytes,
        maxDecodedEntries = profile.meshDecodedCacheEntries,
        maxDecodedCacheBytes = profile.meshDecodedCacheBytes,
        maxPhysicsEntries = profile.meshPhysicsCacheEntries,
        maxPhysicsCacheBytes = profile.meshPhysicsCacheBytes,
    )
}

internal fun ViewerHost.cancelScheduledGroupNoticesForAccount(accountScope: String) {
    val noticeIds = groupNoticeComposerStore.scheduledNoticeIdsForAccount(accountScope)
    for (noticeId in noticeIds) {
        ScheduledGroupNoticeWorkScheduler.cancel(app, noticeId)
    }
}

internal fun ViewerHost.cancelScheduledGroupNoticesForGrid(gridCacheKey: String) {
    val noticeIds = groupNoticeComposerStore.scheduledNoticeIdsForGrid(gridCacheKey)
    for (noticeId in noticeIds) {
        ScheduledGroupNoticeWorkScheduler.cancel(app, noticeId)
    }
}

internal fun ViewerHost.cancelGridRemindersForDeletion(
    removedCacheKeyInUse: Boolean,
    removedCacheKey: String,
    cleanKey: String,
) {
    if (!removedCacheKeyInUse) {
        val scopes = setOf(removedCacheKey, cleanKey, GridCacheKey.fromIdentity(cleanKey))
        val _ = EventReminderScheduler.cancelRemindersForGrid(
            context = app,
            gridScope = removedCacheKey,
            additionalScopes = setOf(cleanKey, GridCacheKey.fromIdentity(cleanKey)),
        )
        eventReadyKitCoordinator.cancelQueuedForGridScopes(scopes)
        for (gridScope in scopes) {
            cancelScheduledGroupNoticesForGrid(gridScope)
        }
    } else {
        val aliasScopes = buildSet {
            if (cleanKey != removedCacheKey) add(cleanKey)
            val keyScope = GridCacheKey.fromIdentity(cleanKey)
            if (keyScope != removedCacheKey) add(keyScope)
        }
        if (aliasScopes.isNotEmpty()) {
            val _ = EventReminderScheduler.cancelRemindersForGrid(
                context = app,
                gridScope = aliasScopes.first(),
                additionalScopes = aliasScopes.drop(1).toSet(),
            )
            eventReadyKitCoordinator.cancelQueuedForGridScopes(aliasScopes)
            for (gridScope in aliasScopes) {
                cancelScheduledGroupNoticesForGrid(gridScope)
            }
        }
    }
}
