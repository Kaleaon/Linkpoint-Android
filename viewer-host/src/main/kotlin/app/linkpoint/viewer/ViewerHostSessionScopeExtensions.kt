package app.linkpoint.viewer

import app.linkpoint.core.InventoryResetSnapshot
import app.linkpoint.core.NotecardCachedEvent
import app.linkpoint.core.SessionOriginScope
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.loadCustomGrids
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.withLock

internal fun ViewerHost.resolveCanonicalAccountScopeOrNull(originScope: SessionOriginScope?): String? {
    val origin = originScope ?: return null
    val gridKey = origin.gridKey.trim()
    val residentName = origin.residentName.trim()
    if (gridKey.isEmpty() || residentName.isEmpty()) return null
    return prefs.canonicalAccountScope(gridKey, residentName)
}

/**
 * Strict live-session account scope resolver using only [ViewerHost.activeSessionGridKey] and
 * [ViewerHost.activeSessionResidentName] without falling back to [Prefs.gridKey] or
 * [Prefs.rememberedName].
 */
internal fun ViewerHost.resolveLiveSessionAccountScopeOrNull(): String? {
    val gridKey = activeSessionGridKey.trim()
    val residentName = activeSessionResidentName.trim()
    if (gridKey.isEmpty() || residentName.isEmpty()) return null
    return prefs.canonicalAccountScope(gridKey, residentName)
}

internal fun ViewerHost.currentCacheTopologyEpoch(): Long = cacheTopologyEpoch.get()

internal fun ViewerHost.persistInventorySnapshotGuardedAsync(
    state: InventoryState,
    accountScope: String?,
    expectedTopologyEpoch: Long? = null,
    expectedWriteEpoch: OfflineInventorySnapshotStore.WriteEpoch? = null,
    persistenceScope: SessionPersistenceScope? = null,
    isClosingSnapshot: Boolean = false,
): Job? {
    if (state.folders.isEmpty() && state.items.isEmpty()) return null
    val targetScope = (persistenceScope?.accountKey ?: accountScope)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return null
    val capturedTopologyEpoch = expectedTopologyEpoch ?: currentCacheTopologyEpoch()
    return runtime.trackInventorySnapshotWriteJob(
        accountScope = targetScope,
        isClosingSnapshot = isClosingSnapshot,
        expectedWriteEpoch = expectedWriteEpoch,
    ) { writeEpoch ->
        if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) {
            return@trackInventorySnapshotWriteJob
        }
        if (isClosingSnapshot) {
            val _ = offlineInventorySnapshotStore.saveSnapshot(
                accountScope = targetScope,
                state = state,
                expectedEpoch = writeEpoch,
            )
            return@trackInventorySnapshotWriteJob
        }
        if (currentCacheTopologyEpoch() != capturedTopologyEpoch) {
            return@trackInventorySnapshotWriteJob
        }
        gridCacheMutex.withLock {
            if (currentCacheTopologyEpoch() != capturedTopologyEpoch) {
                return@withLock
            }
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) {
                return@withLock
            }
            val _ = offlineInventorySnapshotStore.saveSnapshot(
                accountScope = targetScope,
                state = state,
                expectedEpoch = writeEpoch,
            )
        }
    }
}

internal fun ViewerHost.persistInventorySnapshotFromResetAsync(
    resetSnapshot: InventoryResetSnapshot,
): Job? {
    val accountScope = resolveCanonicalAccountScopeOrNull(resetSnapshot.originScope) ?: return null
    return persistInventorySnapshotAsync(
        state = resetSnapshot.inventory,
        accountScope = accountScope,
        persistenceScope = null,
        isClosingSnapshot = true,
    )
}

internal fun ViewerHost.recordCachedNotecardFromSessionEventAsync(
    event: NotecardCachedEvent,
): Job? {
    if (event.fromLocalCache) {
        val originScope = event.originScope
        if (originScope != null) {
            val accountScope = resolveCanonicalAccountScopeOrNull(originScope) ?: return null
            val persistenceScope = connectedPersistenceScope() ?: return null
            if (!isPersistenceScopeActive(persistenceScope) || persistenceScope.accountKey != accountScope) {
                return null
            }
            return recordCachedNotecardAsync(
                assetId = event.assetId,
                accountScope = accountScope,
                persistenceScope = persistenceScope,
                requireActiveCacheGridMatch = true,
            )
        }
        if (session.state.value != ConnectionState.DISCONNECTED) {
            return null
        }
        val offlineScope = resolveActiveAccountScopeOrNull() ?: return null
        return recordCachedNotecardAsync(
            assetId = event.assetId,
            accountScope = offlineScope,
            persistenceScope = null,
            requireActiveCacheGridMatch = true,
        )
    }
    val accountScope = resolveCanonicalAccountScopeOrNull(event.originScope) ?: return null
    val persistenceScope = connectedPersistenceScope() ?: return null
    if (!isPersistenceScopeActive(persistenceScope) || persistenceScope.accountKey != accountScope) {
        return null
    }
    return recordCachedNotecardAsync(
        assetId = event.assetId,
        accountScope = accountScope,
        persistenceScope = persistenceScope,
        requireActiveCacheGridMatch = true,
    )
}

internal fun ViewerHost.resolveEffectiveGridAndResidentOrNull(): Pair<String, String>? {
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val gridKey = if (connectedOrConnecting && activeSessionGridKey.isNotBlank()) {
        activeSessionGridKey.trim()
    } else {
        resolveActiveGrid().key.trim().ifEmpty { prefs.gridKey.trim() }
    }
    val residentName = if (connectedOrConnecting) {
        activeSessionResidentName.trim()
            .ifEmpty { session.selfName?.trim().orEmpty() }
            .ifEmpty { prefs.rememberedName.trim() }
    } else {
        prefs.rememberedName.trim()
    }
    if (gridKey.isEmpty() || residentName.isEmpty()) return null
    return gridKey to residentName
}

internal fun ViewerHost.resolveHandoffGridKey(): String? = if (isLindenSessionActiveOrReconnecting()) {
    activeSessionGridKey.trim().takeIf { it.isNotEmpty() }
        ?: retainedGrid?.key?.trim()?.takeIf { it.isNotEmpty() }
        ?: resolveActiveGrid().key.trim().takeIf { it.isNotEmpty() }
        ?: prefs.gridKey.trim().takeIf { it.isNotEmpty() }
} else {
    resolveActiveGrid().key.trim().takeIf { it.isNotEmpty() }
        ?: prefs.gridKey.trim().takeIf { it.isNotEmpty() }
}

internal fun ViewerHost.resolveActiveSpatialPinGridKey(): String {
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val customGrids = prefs.loadCustomGrids()
    val rawGridKey = if (connectedOrConnecting && activeSessionGridKey.isNotBlank()) {
        activeSessionGridKey.trim()
    } else {
        resolveActiveGrid().key.trim().ifEmpty { prefs.gridKey.trim() }
    }
    return if (rawGridKey.isNotEmpty()) {
        prefs.canonicalGridCacheKey(rawGridKey, customGrids)
    } else {
        activeGridCacheKey.value.trim().ifEmpty { GridCacheKey.fromGrid(Grid.AGNI) }
    }
}

internal fun ViewerHost.resolveActiveSpatialPinAccountScope(): String {
    resolveActiveAccountScopeOrNull()?.let { return it }
    val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
    val gridKey = resolveActiveSpatialPinGridKey()
    val residentName = if (connectedOrConnecting) {
        activeSessionResidentName.trim()
            .ifEmpty { session.selfName?.trim().orEmpty() }
            .ifEmpty { prefs.rememberedName.trim() }
            .ifEmpty { "Resident" }
    } else {
        prefs.rememberedName.trim().ifEmpty { "Resident" }
    }
    return prefs.canonicalAccountScope(gridKey, residentName, prefs.loadCustomGrids())
}
