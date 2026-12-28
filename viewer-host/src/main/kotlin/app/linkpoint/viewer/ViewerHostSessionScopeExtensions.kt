package app.linkpoint.viewer

import app.linkpoint.core.CachedNotecardEvent
import app.linkpoint.core.InventoryResetSnapshot
import app.linkpoint.core.SessionInventoryScope
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.loadCustomGrids
import kotlinx.coroutines.Job

internal fun ViewerHost.resolveCanonicalAccountScope(originScope: SessionInventoryScope?): String? {
    val origin = originScope ?: return null
    val gridKey = origin.gridKey.trim()
    val residentName = origin.residentName.trim()
    if (gridKey.isEmpty() || residentName.isEmpty()) return null
    return prefs.canonicalAccountScope(gridKey, residentName, prefs.loadCustomGrids())
}

internal fun ViewerHost.handleBeforeInventoryReset(event: InventoryResetSnapshot): Job? {
    val targetScope = resolveCanonicalAccountScope(event.originScope) ?: return null
    return persistInventorySnapshotAsync(
        state = event.inventory,
        accountScope = targetScope,
        persistenceScope = null,
    )
}

internal fun ViewerHost.handleNotecardCached(event: CachedNotecardEvent): Job? {
    if (session.isTearingDown) return null
    val activeCacheGrid = GridCacheKey.sanitize(caches.activeGridKey())
    if (!event.fromLocalCache) {
        val targetScope = resolveCanonicalAccountScope(event.originScope) ?: return null
        val activeScope = connectedPersistenceScope() ?: return null
        if (activeScope.accountKey != targetScope) return null
        if (!OfflineInventorySnapshotStore.matchesGrid(targetScope, activeCacheGrid)) return null
        return recordCachedNotecardAsync(
            assetId = event.assetId,
            accountScope = targetScope,
            persistenceScope = activeScope,
            requireActiveGridCacheMatch = true,
        )
    }
    if (session.state.value != ConnectionState.DISCONNECTED) {
        val targetScope = resolveCanonicalAccountScope(event.originScope) ?: return null
        val activeScope = connectedPersistenceScope() ?: return null
        if (activeScope.accountKey != targetScope) return null
        if (!OfflineInventorySnapshotStore.matchesGrid(targetScope, activeCacheGrid)) return null
        return recordCachedNotecardAsync(
            assetId = event.assetId,
            accountScope = targetScope,
            persistenceScope = activeScope,
            requireActiveGridCacheMatch = true,
        )
    }
    val targetScope = resolveCanonicalAccountScope(event.originScope)
        ?: resolveActiveAccountScopeOrNull()
        ?: return null
    if (!OfflineInventorySnapshotStore.matchesGrid(targetScope, activeCacheGrid)) return null
    return recordCachedNotecardAsync(
        assetId = event.assetId,
        accountScope = targetScope,
        persistenceScope = null,
        requireActiveGridCacheMatch = true,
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
