package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Per-instance navigation, filter, selection, and target-folder state for an open
 * [InventoryScreen] pane or desktop floating window.
 */
@Immutable
internal data class InventoryPaneState(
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
 * Writable destination folder exposed by another currently open inventory pane or floater.
 */
@Immutable
internal data class InventoryOtherPaneTarget(
    val instanceId: String,
    val displayLabel: String,
    val folder: InventoryFolder,
)

/**
 * Host-provided dual-pane and multi-window capabilities for [InventoryScreen].
 */
@Immutable
internal data class InventoryHostContext(
    val canToggleDualPane: Boolean = false,
    val isDualPaneActive: Boolean = false,
    val onToggleDualPane: (() -> Unit)? = null,
    val canOpenNewWindow: Boolean = false,
    val hasMultipleWindows: Boolean = false,
    val onOpenNewWindow: (() -> Unit)? = null,
    val onCloseAllWindows: (() -> Unit)? = null,
    val onCollapseSidePane: (() -> Unit)? = null,
    val collapseIcon: ImageVector? = null,
)

internal val LocalInventoryHostContext = staticCompositionLocalOf { InventoryHostContext() }

/**
 * Session-scoped coordinator holding per-instance [InventoryPaneState] snapshots,
 * wide-viewport dual-pane toggle state, mounted pane refcounting (for background crawl
 * lifecycle), and cross-pane writable target resolution.
 */
internal class InventoryMultiPaneCoordinator {
    private val lock = Any()
    private var focusCounter = 0L

    private val _panes = MutableStateFlow<Map<String, InventoryPaneState>>(emptyMap())
    val panes: StateFlow<Map<String, InventoryPaneState>> = _panes.asStateFlow()

    private val _dualPaneEnabled = MutableStateFlow(false)
    val dualPaneEnabled: StateFlow<Boolean> = _dualPaneEnabled.asStateFlow()

    private val _mountedInstances = MutableStateFlow<Set<String>>(emptySet())
    val mountedInstances: StateFlow<Set<String>> = _mountedInstances.asStateFlow()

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
        _panes.value = _panes.value + (
            instanceId to existing.copy(
                displayLabel = displayLabel.ifBlank { existing.displayLabel },
                isMounted = true,
                lastFocusedOrder = nextOrder,
            )
            )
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
            _panes.value = _panes.value + (instanceId to existing.copy(isMounted = false))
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
        updated
    }

    /** Marks [instanceId] as the most recently interacted inventory pane. */
    fun markFocused(instanceId: String) {
        synchronized(lock) {
            val current = _panes.value[instanceId] ?: return
            _panes.value = _panes.value + (instanceId to current.copy(lastFocusedOrder = ++focusCounter))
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
        }
    }

    /** Clears all pane state on disconnect or account switch. */
    fun clear() {
        synchronized(lock) {
            focusCounter = 0L
            _dualPaneEnabled.value = false
            _mountedInstances.value = emptySet()
            _panes.value = emptyMap()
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
    ): InventoryOtherPaneTarget? {
        val candidates = panesSnapshot.values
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
            if (InventoryClipboardPolicy.canReceivePaste(inv, folderId)) {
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
    ): Boolean {
        if (instanceId !in mountedSnapshot) return false
        return mountedSnapshot.any { otherId ->
            otherId != instanceId &&
                resolveOtherPaneTarget(
                    sourceInstanceId = otherId,
                    inv = inv,
                    panesSnapshot = panesSnapshot,
                    mountedSnapshot = mountedSnapshot,
                )?.instanceId == instanceId
        }
    }

    companion object {
        const val PRIMARY_INSTANCE_ID = "inventory"
        const val DUAL_PANE_SECONDARY_ID = "inventory_dual_pane"
    }
}
