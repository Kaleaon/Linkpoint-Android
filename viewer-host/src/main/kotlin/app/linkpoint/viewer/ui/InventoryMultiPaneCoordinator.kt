package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Per-instance navigation, filter, selection, and target-folder state for an open
 * inventory pane or desktop floating window.
 */
data class InventoryPaneState(
    val instanceId: String,
    val displayLabel: String = "",
    val activeSubView: String = "all",
    val path: List<UUID> = emptyList(),
    val libraryPath: List<UUID> = emptyList(),
    val filterQuery: String = "",
    val navigationHistory: InventoryNavigationHistoryState = InventoryNavigationHistoryState(),
    val selectedIds: Set<UUID> = emptySet(),
    val currentFolderId: UUID? = null,
    val lastFocusedOrder: Long = 0L,
    val isMounted: Boolean = false,
)

/**
 * Lightweight routing snapshot for cross-pane writable target resolution.
 * Excludes per-pane ephemeral fields (search query, selection, sub-view, paths, history)
 * so edits in one pane do not recompose sibling inventory panes.
 */
data class InventoryPaneTargetSnapshot(
    val instanceId: String,
    val displayLabel: String = "",
    val currentFolderId: UUID? = null,
    val lastFocusedOrder: Long = 0L,
    val isMounted: Boolean = false,
)

private fun InventoryPaneState.toTargetSnapshot(): InventoryPaneTargetSnapshot = InventoryPaneTargetSnapshot(
    instanceId = instanceId,
    displayLabel = displayLabel,
    currentFolderId = currentFolderId,
    lastFocusedOrder = lastFocusedOrder,
    isMounted = isMounted,
)

/**
 * Writable destination folder exposed by another currently open inventory pane or floater.
 */
data class InventoryOtherPaneTarget(
    val instanceId: String,
    val displayLabel: String,
    val folder: InventoryFolder,
)

/**
 * A folder may receive a paste only when it exists and is outside
 * Trash (root included), Current Outfit, and the Library.
 */
fun canInventoryFolderReceivePaste(state: InventoryState, folderId: UUID): Boolean {
    val folder = state.folders[folderId] ?: return false
    val trashId = state.trashFolderId()
    val isTrashRoot = folder.typeDefault == 14 || (trashId != null && folderId == trashId)
    return !isTrashRoot &&
        !state.isFolderInTrash(folderId) &&
        !state.isCurrentOutfitFolder(folderId) &&
        !state.isLibraryFolder(folderId)
}

/**
 * Session-scoped coordinator holding per-instance [InventoryPaneState] snapshots,
 * wide-viewport dual-pane toggle state, mounted pane refcounting (for background crawl
 * lifecycle), and cross-pane writable target resolution.
 */
class InventoryMultiPaneCoordinator {
    private val lock = Any()
    private var focusCounter = 0L

    private val _panes = MutableStateFlow<Map<String, InventoryPaneState>>(emptyMap())
    val panes: StateFlow<Map<String, InventoryPaneState>> = _panes.asStateFlow()

    private val _paneTargets = MutableStateFlow<Map<String, InventoryPaneTargetSnapshot>>(emptyMap())
    val paneTargets: StateFlow<Map<String, InventoryPaneTargetSnapshot>> = _paneTargets.asStateFlow()

    private val _dualPaneEnabled = MutableStateFlow(false)
    val dualPaneEnabled: StateFlow<Boolean> = _dualPaneEnabled.asStateFlow()

    private val _mountedInstances = MutableStateFlow<Set<String>>(emptySet())
    val mountedInstances: StateFlow<Set<String>> = _mountedInstances.asStateFlow()

    private fun syncPaneTargetLocked(instanceId: String, state: InventoryPaneState) {
        val next = state.toTargetSnapshot()
        if (_paneTargets.value[instanceId] != next) {
            _paneTargets.value = _paneTargets.value + (instanceId to next)
        }
    }

    private fun removePaneTargetLocked(instanceId: String) {
        if (instanceId in _paneTargets.value) {
            _paneTargets.value = _paneTargets.value - instanceId
        }
    }

    fun paneState(instanceId: String): InventoryPaneState = _panes.value[instanceId] ?: InventoryPaneState(instanceId = instanceId)

    /**
     * Registers [instanceId] as mounted and updates its display label + focus order.
     * Returns `true` when the active mounted pane count transitions from `0 -> 1`.
     */
    fun onPaneMounted(instanceId: String, displayLabel: String): Boolean = synchronized(lock) {
        val wasEmpty = _mountedInstances.value.isEmpty()
        _mountedInstances.value = _mountedInstances.value + instanceId
        val existing = _panes.value[instanceId] ?: InventoryPaneState(instanceId = instanceId)
        val nextOrder = ++focusCounter
        val updated = existing.copy(
            displayLabel = displayLabel.ifBlank { existing.displayLabel },
            isMounted = true,
            lastFocusedOrder = nextOrder,
        )
        _panes.value = _panes.value + (instanceId to updated)
        syncPaneTargetLocked(instanceId, updated)
        wasEmpty
    }

    /**
     * Unregisters [instanceId] from the active mounted set while preserving primary state.
     * Returns `true` when the active mounted pane count transitions from `>0 -> 0`.
     */
    fun onPaneUnmounted(instanceId: String): Boolean = synchronized(lock) {
        val hadAny = _mountedInstances.value.isNotEmpty()
        _mountedInstances.value = _mountedInstances.value - instanceId
        _panes.value[instanceId]?.let { existing ->
            val updated = existing.copy(isMounted = false)
            _panes.value = _panes.value + (instanceId to updated)
            syncPaneTargetLocked(instanceId, updated)
        }
        hadAny && _mountedInstances.value.isEmpty()
    }

    /**
     * Applies [transform] to the state for [instanceId].
     */
    fun updatePane(
        instanceId: String,
        bumpFocus: Boolean = false,
        transform: (InventoryPaneState) -> InventoryPaneState,
    ): InventoryPaneState = synchronized(lock) {
        val current = _panes.value[instanceId] ?: InventoryPaneState(instanceId = instanceId)
        val transformed = transform(current)
        val updated = if (bumpFocus) {
            transformed.copy(lastFocusedOrder = ++focusCounter)
        } else {
            transformed
        }
        if (updated != current || instanceId !in _panes.value) {
            _panes.value = _panes.value + (instanceId to updated)
        }
        val currentTarget = current.toTargetSnapshot()
        val updatedTarget = updated.toTargetSnapshot()
        if (updatedTarget != currentTarget) {
            _paneTargets.value = _paneTargets.value + (instanceId to updatedTarget)
        }
        updated
    }

    /** Marks [instanceId] as the most recently interacted inventory pane. */
    fun markFocused(instanceId: String) {
        synchronized(lock) {
            val current = _panes.value[instanceId] ?: return
            val updated = current.copy(lastFocusedOrder = ++focusCounter)
            _panes.value = _panes.value + (instanceId to updated)
            syncPaneTargetLocked(instanceId, updated)
        }
    }

    /** Enables or disables wide-viewport Dual Pane mode, disposing the secondary pane on disable. */
    fun setDualPaneEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (_dualPaneEnabled.value == enabled) return
            _dualPaneEnabled.value = enabled
            if (!enabled) {
                _mountedInstances.value = _mountedInstances.value - DUAL_PANE_SECONDARY_ID
                _panes.value = _panes.value - DUAL_PANE_SECONDARY_ID
                removePaneTargetLocked(DUAL_PANE_SECONDARY_ID)
            }
        }
    }

    /** Toggles wide-viewport Dual Pane mode and returns the new state. */
    fun toggleDualPane(): Boolean = synchronized(lock) {
        val next = !_dualPaneEnabled.value
        _dualPaneEnabled.value = next
        if (!next) {
            _mountedInstances.value = _mountedInstances.value - DUAL_PANE_SECONDARY_ID
            _panes.value = _panes.value - DUAL_PANE_SECONDARY_ID
            removePaneTargetLocked(DUAL_PANE_SECONDARY_ID)
        }
        next
    }

    /**
     * Disposes transient navigation/selection state for a secondary pane instance.
     * Primary pane state (`"inventory"`) is preserved.
     */
    fun disposePane(instanceId: String) {
        if (instanceId == PRIMARY_INSTANCE_ID) return
        synchronized(lock) {
            _mountedInstances.value = _mountedInstances.value - instanceId
            _panes.value = _panes.value - instanceId
            removePaneTargetLocked(instanceId)
            if (instanceId == DUAL_PANE_SECONDARY_ID) {
                _dualPaneEnabled.value = false
            }
        }
    }

    /** Disposes every secondary pane state and disables dual-pane mode while keeping primary intact. */
    fun disposeAllSecondaryPanes() {
        synchronized(lock) {
            _dualPaneEnabled.value = false
            _mountedInstances.value = _mountedInstances.value.filterTo(mutableSetOf()) { it == PRIMARY_INSTANCE_ID }
            _panes.value = _panes.value.filterKeys { it == PRIMARY_INSTANCE_ID }
            val nextTargets = _paneTargets.value.filterKeys { it == PRIMARY_INSTANCE_ID }
            if (nextTargets != _paneTargets.value) {
                _paneTargets.value = nextTargets
            }
        }
    }

    /** Clears all pane state on disconnect or account switch. */
    fun clear() {
        synchronized(lock) {
            focusCounter = 0L
            _dualPaneEnabled.value = false
            _mountedInstances.value = emptySet()
            _panes.value = emptyMap()
            _paneTargets.value = emptyMap()
        }
    }

    /**
     * Resolves the best writable target folder from another currently open inventory pane
     * (preferring the most recently focused other pane whose current folder accepts pastes).
     */
    fun resolveOtherPaneTarget(
        sourceInstanceId: String,
        inv: InventoryState,
        panesSnapshot: Map<String, InventoryPaneState> = _panes.value,
        mountedSnapshot: Set<String> = _mountedInstances.value,
    ): InventoryOtherPaneTarget? = resolveOtherPaneTarget(
        sourceInstanceId = sourceInstanceId,
        inv = inv,
        targetsSnapshot = panesSnapshot.mapValues { (_, state) -> state.toTargetSnapshot() },
        mountedSnapshot = mountedSnapshot,
    )

    /**
     * Resolves the best writable target folder from another currently open inventory pane
     * using lightweight [InventoryPaneTargetSnapshot] routing metadata.
     */
    @JvmName("resolveOtherPaneTargetFromSnapshots")
    fun resolveOtherPaneTarget(
        sourceInstanceId: String,
        inv: InventoryState,
        targetsSnapshot: Map<String, InventoryPaneTargetSnapshot>,
        mountedSnapshot: Set<String> = _mountedInstances.value,
    ): InventoryOtherPaneTarget? {
        val candidates = targetsSnapshot.values
            .asSequence()
            .filter { pane ->
                pane.instanceId != sourceInstanceId &&
                    pane.instanceId in mountedSnapshot &&
                    pane.currentFolderId != null
            }
            .sortedByDescending { it.lastFocusedOrder }
        for (pane in candidates) {
            val folderId = pane.currentFolderId ?: continue
            val folder = inv.folders[folderId] ?: continue
            if (canInventoryFolderReceivePaste(inv, folderId)) {
                return InventoryOtherPaneTarget(
                    instanceId = pane.instanceId,
                    displayLabel = pane.displayLabel,
                    folder = folder,
                )
            }
        }
        return null
    }

    /**
     * True when at least one other open pane currently targets [instanceId] as its writable
     * cross-pane transfer destination.
     */
    fun isTargetForAnotherPane(
        instanceId: String,
        inv: InventoryState,
        panesSnapshot: Map<String, InventoryPaneState> = _panes.value,
        mountedSnapshot: Set<String> = _mountedInstances.value,
    ): Boolean = isTargetForAnotherPane(
        instanceId = instanceId,
        inv = inv,
        targetsSnapshot = panesSnapshot.mapValues { (_, state) -> state.toTargetSnapshot() },
        mountedSnapshot = mountedSnapshot,
    )

    /**
     * True when at least one other open pane currently targets [instanceId] as its writable
     * cross-pane transfer destination, evaluated from lightweight [InventoryPaneTargetSnapshot] metadata.
     */
    @JvmName("isTargetForAnotherPaneFromSnapshots")
    fun isTargetForAnotherPane(
        instanceId: String,
        inv: InventoryState,
        targetsSnapshot: Map<String, InventoryPaneTargetSnapshot>,
        mountedSnapshot: Set<String> = _mountedInstances.value,
    ): Boolean {
        if (instanceId !in mountedSnapshot) return false
        return mountedSnapshot.any { otherId ->
            otherId != instanceId &&
                resolveOtherPaneTarget(
                    sourceInstanceId = otherId,
                    inv = inv,
                    targetsSnapshot = targetsSnapshot,
                    mountedSnapshot = mountedSnapshot,
                )?.instanceId == instanceId
        }
    }

    companion object {
        const val PRIMARY_INSTANCE_ID = "inventory"
        const val DUAL_PANE_SECONDARY_ID = "inventory_dual_pane"
    }
}
