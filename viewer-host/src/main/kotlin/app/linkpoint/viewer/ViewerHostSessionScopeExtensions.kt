package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.loadCustomGrids
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.withLock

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
): Job? {
    if (state.folders.isEmpty() && state.items.isEmpty()) return null
    val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return null
    val capturedTopologyEpoch = expectedTopologyEpoch ?: currentCacheTopologyEpoch()
    return runtime.trackInventorySnapshotWriteJob(
        accountScope = targetScope,
        expectedWriteEpoch = expectedWriteEpoch,
    ) { writeEpoch ->
        if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@trackInventorySnapshotWriteJob
        if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@trackInventorySnapshotWriteJob
        gridCacheMutex.withLock {
            if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@withLock
            if (persistenceScope != null && !isPersistenceScopeActive(persistenceScope)) return@withLock
            val _ = offlineInventorySnapshotStore.saveSnapshot(
                accountScope = targetScope,
                state = state,
                expectedEpoch = writeEpoch,
            )
        }
    }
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
