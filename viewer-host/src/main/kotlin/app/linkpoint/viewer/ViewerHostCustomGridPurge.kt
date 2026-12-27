package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.addPendingGridStoragePurge
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadPendingGridStoragePurges
import app.linkpoint.viewer.data.removePendingGridStoragePurge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale

internal fun ViewerHost.hasPendingGridStoragePurges(): Boolean = prefs.loadPendingGridStoragePurges().isNotEmpty()

internal fun ViewerHost.requireCustomGridUrlChangeAllowed(
    existingGrid: Grid,
    updatedGrid: Grid,
) {
    val oldCacheKey = GridCacheKey.fromGrid(existingGrid)
    val newCacheKey = GridCacheKey.fromGrid(updatedGrid)
    if (oldCacheKey == newCacheKey) return
    if (!isPrimarySessionActiveOrReconnecting()) return
    val activeSessionCacheKey = GridCacheKey.fromGrid(resolveActiveGrid())
    if (oldCacheKey == caches.activeGridKey() || oldCacheKey == activeSessionCacheKey) {
        throw IllegalStateException(
            "Disconnect or cancel reconnect before changing the login URL of the active custom grid.",
        )
    }
}

internal fun ViewerHost.scheduleStartupPendingGridStoragePurgeDrain() {
    if (!hasPendingGridStoragePurges()) return
    trackGridCacheJob(
        scope.launch(Dispatchers.IO) {
            withGridCacheLock {
                val _ = drainPendingGridStoragePurgesLocked()
            }
        },
    )
}

internal suspend fun ViewerHost.drainPendingGridStoragePurgesLocked(): Boolean {
    val pending = prefs.loadPendingGridStoragePurges()
    if (pending.isEmpty()) return false
    val activeKey = caches.activeGridKey()
    val inUseKeys = buildSet {
        for (preset in Grid.ALL) {
            val _ = add(GridCacheKey.fromGrid(preset))
        }
        for (custom in prefs.loadCustomGrids()) {
            val _ = add(GridCacheKey.fromGrid(custom))
        }
    }
    var purgedAny = false
    for (queuedKey in pending) {
        if (queuedKey in inUseKeys) {
            prefs.removePendingGridStoragePurge(queuedKey)
            continue
        }
        if (queuedKey == activeKey) continue
        purgeUnusedGridStorageLocked(
            gridCacheKey = queuedKey,
            legacyGridKey = null,
        )
        prefs.removePendingGridStoragePurge(queuedKey)
        purgedAny = true
    }
    if (purgedAny) {
        publishCacheOverview(caches.overview())
    }
    return purgedAny
}

internal fun ViewerHost.finishCustomGridUpdateImpl(
    existingGrid: Grid,
    updatedGrid: Grid,
    updatedList: List<Grid>,
): Grid {
    val cleanKey = existingGrid.key.trim().lowercase(Locale.US)
    val persistedGrid = updatedList.firstOrNull {
        it.key.trim().lowercase(Locale.US) == cleanKey
    } ?: updatedGrid
    val oldCacheKey = GridCacheKey.fromGrid(existingGrid)
    val newCacheKey = GridCacheKey.fromGrid(persistedGrid)
    val oldCacheKeyInUse = updatedList.any { GridCacheKey.fromGrid(it) == oldCacheKey } ||
        Grid.ALL.any { GridCacheKey.fromGrid(it) == oldCacheKey }
    val shouldPurgeOldCacheKey = oldCacheKey != newCacheKey && !oldCacheKeyInUse

    customGrids.value = updatedList
    val isSelectedOrActive = prefs.gridKey.trim().lowercase(Locale.US) == cleanKey ||
        activeGrid.value.key.trim().lowercase(Locale.US) == cleanKey

    if (shouldPurgeOldCacheKey) {
        val _ = EventReminderScheduler.cancelRemindersForGrid(
            context = app,
            gridScope = oldCacheKey,
        )
        eventReadyKitCoordinator.cancelQueuedForGridScopes(setOf(oldCacheKey))
        if (isSelectedOrActive) {
            if (!isLindenSessionActiveOrReconnecting()) {
                retainedGrid = null
            }
            val _ = syncActiveGridStateInMemory()
        } else {
            refreshActiveGrid()
        }
        trackGridCacheJob(
            scope.launch(Dispatchers.IO) {
                withGridCacheLock {
                    if ((isSelectedOrActive || oldCacheKey == caches.activeGridKey()) &&
                        !isPrimarySessionActiveOrReconnecting()
                    ) {
                        val _ = switchActiveGridCacheForResolvedGridLocked()
                    }
                    if (oldCacheKey != caches.activeGridKey()) {
                        purgeUnusedGridStorageLocked(
                            gridCacheKey = oldCacheKey,
                            legacyGridKey = null,
                        )
                        prefs.removePendingGridStoragePurge(oldCacheKey)
                        publishCacheOverview(caches.overview())
                    } else {
                        prefs.addPendingGridStoragePurge(oldCacheKey)
                    }
                }
            },
        )
    } else if (isSelectedOrActive) {
        if (!isLindenSessionActiveOrReconnecting()) {
            retainedGrid = null
        }
        syncActiveGridSelection()
    } else {
        refreshActiveGrid()
    }
    return persistedGrid
}
