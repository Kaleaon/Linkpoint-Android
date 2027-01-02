package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.addPendingGridStoragePurge
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadPendingGridStoragePurges
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.removePendingGridStoragePurge
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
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
    if (isPrimarySessionActiveOrReconnecting()) {
        val activeSessionCacheKey = GridCacheKey.fromGrid(resolveActiveGrid())
        if (oldCacheKey == caches.activeGridKey() || oldCacheKey == activeSessionCacheKey) {
            throw IllegalStateException(
                "Disconnect or cancel reconnect before changing the login URL of the active custom grid.",
            )
        }
    }
    if (companionSessionManager.hasActiveOrReconnectingSessionForGrid(existingGrid.key, oldCacheKey)) {
        throw IllegalStateException(
            "Disconnect or cancel reconnect on companion sessions before changing the login URL of this custom grid.",
        )
    }
}

internal fun ViewerHost.requireCustomGridDeletionAllowed(
    cleanKey: String,
    removedCacheKey: String,
) {
    if (isPrimarySessionActiveOrReconnecting()) {
        val activeGridNow = resolveActiveGrid()
        val activeSessionKey = activeGridNow.key.trim().lowercase(Locale.US)
        val activeSessionCacheKey = GridCacheKey.fromGrid(activeGridNow)
        if (activeSessionKey == cleanKey ||
            activeSessionCacheKey == removedCacheKey ||
            caches.activeGridKey() == removedCacheKey
        ) {
            throw IllegalStateException(
                "Disconnect or cancel reconnect before deleting an active custom grid.",
            )
        }
    }
    if (companionSessionManager.hasActiveOrReconnectingSessionForGrid(cleanKey, removedCacheKey)) {
        throw IllegalStateException(
            "Disconnect or cancel reconnect on companion sessions before deleting this custom grid.",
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
    val activeSessionCacheKey = if (isPrimarySessionActiveOrReconnecting()) {
        GridCacheKey.fromGrid(resolveActiveGrid())
    } else {
        null
    }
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
        if (queuedKey == activeKey || queuedKey == activeSessionCacheKey) continue
        if (companionSessionManager.hasActiveOrReconnectingCacheKey(queuedKey)) continue
        purgeUnusedGridStorageLocked(
            gridCacheKey = queuedKey,
            legacyGridKey = null,
        )
        prefs.removePendingGridStoragePurge(queuedKey)
        purgedAny = true
    }
    if (purgedAny) {
        // Invalidate sweeps taken while pending deleted-grid stores were being purged.
        val _ = advanceCacheTopologyEpoch()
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
    invalidateGridHealthState(existingGrid.key, updatedGrid.key, persistedGrid.key)
    val isSelectedOrActive = prefs.gridKey.trim().lowercase(Locale.US) == cleanKey ||
        activeGrid.value.key.trim().lowercase(Locale.US) == cleanKey

    var migratedExclusiveOldScopes: Set<String> = emptySet()
    var migratedIdentities: Set<String> = emptySet()
    if (oldCacheKey != newCacheKey) {
        val previousCustomGrids = updatedList.map { grid ->
            if (grid.key.trim().lowercase(Locale.US) == cleanKey) existingGrid else grid
        }
        val currentSavedAccounts = prefs.loadSavedAccounts()
        savedAccounts.value = currentSavedAccounts
        val oldScopes = LinkedHashSet<String>()
        val identities = LinkedHashSet<String>()
        for (profile in currentSavedAccounts) {
            if (profile.gridKey.trim().lowercase(Locale.US) == cleanKey) {
                val _ = oldScopes.add(
                    prefs.canonicalAccountScope(profile.gridKey, profile.residentName, previousCustomGrids),
                )
                val _ = identities.add(profile.normalizedIdentity())
            }
        }
        val survivingScopes = currentSavedAccounts.mapTo(LinkedHashSet()) { profile ->
            prefs.canonicalAccountScope(profile.gridKey, profile.residentName, updatedList)
        }
        migratedExclusiveOldScopes = oldScopes - survivingScopes
        migratedIdentities = identities
        teardownAccountAndGridSideEffects(
            accountScopes = migratedExclusiveOldScopes,
            accountIdentities = migratedIdentities,
            gridCacheKey = if (oldCacheKeyInUse) null else oldCacheKey,
            clearRecentPeople = true,
            syncNotificationGroups = true,
        )
    }

    if (shouldPurgeOldCacheKey) {
        if (prefs.stripUnifiedPresetSkyAssetsForGridScopes(setOf(oldCacheKey))) {
            unifiedVisualPresets.value = prefs.loadUnifiedVisualPresets()
        }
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
        val gridLabel = existingGrid.label.takeIf { it.isNotBlank() }
            ?: persistedGrid.label.takeIf { it.isNotBlank() }
            ?: resolveGridDisplayLabel(oldCacheKey)
        val clearingLabel = cacheOperationMessage(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING),
            gridLabel,
        )
        if (!cacheOperationCoordinator.tryBegin(clearingLabel)) {
            prefs.addPendingGridStoragePurge(oldCacheKey)
        } else {
            try {
                val job = scope.launch(Dispatchers.IO) {
                    cacheOperationCoordinator.runAcquired(
                        failureFallback = cacheOperationMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED),
                            gridLabel,
                        ),
                    ) {
                        withGridCacheLock {
                            if ((isSelectedOrActive || oldCacheKey == caches.activeGridKey()) &&
                                !isPrimarySessionActiveOrReconnecting()
                            ) {
                                val _ = switchActiveGridCacheForResolvedGridLocked()
                            }
                            val companionUsingOldCache = companionSessionManager.hasActiveOrReconnectingCacheKey(oldCacheKey)
                            if (oldCacheKey != caches.activeGridKey() && !companionUsingOldCache) {
                                purgeUnusedGridStorageLocked(
                                    gridCacheKey = oldCacheKey,
                                    exclusiveScopesToPurge = migratedExclusiveOldScopes,
                                    accountIdentitiesToEvict = migratedIdentities,
                                    legacyGridKey = null,
                                )
                                prefs.removePendingGridStoragePurge(oldCacheKey)
                                // Invalidate sweeps taken while the old grid was being purged.
                                val _ = advanceCacheTopologyEpoch()
                                publishCacheOverview(caches.overview())
                            } else {
                                prefs.addPendingGridStoragePurge(oldCacheKey)
                            }
                        }
                        cacheOperationMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS),
                            gridLabel,
                        )
                    }
                }
                cacheOperationCoordinator.bindCompletion(job)
                trackGridCacheJob(job)
            } catch (t: Throwable) {
                cacheOperationCoordinator.abortBegin()
                throw t
            }
        }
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
