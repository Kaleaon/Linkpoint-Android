package app.linkpoint.viewer

import app.linkpoint.core.cache.AssetCacheManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun ViewerHost.setCacheAutoPurgeEnabledImpl(enabled: Boolean) {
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

internal fun ViewerHost.setCacheMinFreeDiskMbImpl(minFreeMb: Int) {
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

internal fun ViewerHost.runBackgroundCacheMaintenanceNowImpl() {
    val _ = cacheOperationCoordinator.launchGuarded(
        runningLabel = cacheOperationMessage(R.string.settings_cache_operation_purge_running),
        failureFallback = cacheOperationMessage(R.string.settings_cache_operation_purge_failed),
    ) {
        val startEpoch = cacheTopologyEpoch.get()
        try {
            val summary = backgroundCache.runMaintenanceNow(forceSweep = true)
            if (summary.filesRemoved > 0) {
                cacheOperationQuantityMessage(
                    R.plurals.settings_cache_operation_purged,
                    summary.filesRemoved,
                    summary.filesRemoved,
                    AssetCacheManager.formatBytes(summary.bytesFreed),
                )
            } else {
                cacheOperationMessage(R.string.settings_cache_operation_maintenance_complete)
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
