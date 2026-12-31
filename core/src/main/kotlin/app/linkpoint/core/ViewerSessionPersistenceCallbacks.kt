package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import java.util.UUID

/**
 * Immutable originating session identity captured when a [ViewerSession] establishes a connection
 * and retained alongside loaded inventory until that inventory is reset.
 */
data class SessionOriginScope(
    val gridKey: String,
    val residentName: String,
    val agentId: UUID,
    val connectionGeneration: Long,
)

/**
 * Payload delivered to [ViewerSession]'s `onBeforeInventoryReset` callback before retained
 * inventory state is cleared. [originScope] is `null` if inventory was populated without an
 * established session, allowing callers to drop unverified writes instead of falling back to
 * mutable grid or account preferences.
 */
data class InventoryResetSnapshot(
    val inventory: InventoryState,
    val originScope: SessionOriginScope?,
)

/**
 * Payload delivered to [ViewerSession]'s `onNotecardCached` callback after a notecard is read
 * from local disk cache or persisted to disk following a verified network fetch or upload.
 *
 * When [fromLocalCache] is `true`, the read satisfied a local disk cache hit (including offline
 * reads while disconnected) and [originScope] is populated only when the session is actively
 * connected. When [fromLocalCache] is `false`, the bytes came from a live network request
 * verified against the originating session identity, connection generation, and disk cache
 * directory generation.
 */
data class NotecardCachedEvent(
    val assetId: UUID,
    val originScope: SessionOriginScope?,
    val fromLocalCache: Boolean,
)

internal fun ViewerSession.snapshotCurrentOriginScope(): SessionOriginScope? {
    inventoryOriginScope?.let { return it }
    val gridKey = currentGridKey.trim().lowercase()
        .ifEmpty { capabilitySeparator.activeGridKey().trim().lowercase() }
    val residentName = login?.fullName?.trim().orEmpty()
    val agent = agentIdBacking ?: return null
    if (gridKey.isEmpty() || residentName.isEmpty()) return null
    return SessionOriginScope(
        gridKey = gridKey,
        residentName = residentName,
        agentId = agent,
        connectionGeneration = groupNoticeDigestConnectionGeneration.get(),
    )
}

internal fun ViewerSession.activeConnectedOriginScopeOrNull(): SessionOriginScope? {
    if (_state.value != ConnectionState.CONNECTED || isTearingDown) return null
    return snapshotCurrentOriginScope()
}

internal fun ViewerSession.isSameNotecardSession(
    expectedIdentity: SessionIdentity?,
    expectedGeneration: Long,
    expectedDirGen: Long?,
): Boolean {
    if (_state.value != ConnectionState.CONNECTED || isTearingDown) return false
    if (groupNoticeDigestConnectionGeneration.get() != expectedGeneration) return false
    if (snapshotSessionIdentity() != expectedIdentity) return false
    if (expectedDirGen != null && assetDiskCache?.dirGeneration() != expectedDirGen) return false
    return true
}
