package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryState
import java.util.UUID

/**
 * Snapshot of a visited location within Inventory (tab + ancestor folder path).
 *
 * Stored in session memory only and cleared on disconnect or account switch.
 */
internal data class InventoryNavigationLocation(
    val tab: InventoryTab,
    val path: List<UUID>,
) {
    val isLibrary: Boolean
        get() = tab == InventoryTab.LIBRARY

    val targetFolderId: UUID?
        get() = path.lastOrNull()

    fun subViewKey(): String = when (tab) {
        InventoryTab.ALL -> "all"
        InventoryTab.RECENT -> "recent"
        InventoryTab.WORN -> "worn"
        InventoryTab.INBOX -> "inbox"
        InventoryTab.MARKETPLACE -> "marketplace"
        InventoryTab.LIBRARY -> "library"
    }
}

internal data class InventoryNavigationStepResult(
    val target: InventoryNavigationLocation?,
    val state: InventoryNavigationHistoryState,
    val skippedStaleCount: Int = 0,
)

/**
 * Session-scoped Back / Forward folder navigation history modeled after `TeleportHistoryState`.
 */
internal data class InventoryNavigationHistoryState(
    val backStack: List<InventoryNavigationLocation> = emptyList(),
    val forwardStack: List<InventoryNavigationLocation> = emptyList(),
    val maxCapacity: Int = DEFAULT_MAX_HISTORY,
) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be positive" }
    }

    val canGoBack: Boolean
        get() = backStack.isNotEmpty()

    val canGoForward: Boolean
        get() = forwardStack.isNotEmpty()

    /**
     * Records a navigation transition from [from] to [to].
     *
     * No-op when [from] equals [to]. Pushes [from] onto [backStack] (evicting the oldest
     * entry when exceeding [maxCapacity]) and clears [forwardStack].
     */
    fun recordTransition(
        from: InventoryNavigationLocation,
        to: InventoryNavigationLocation,
    ): InventoryNavigationHistoryState {
        if (from == to) return this
        val nextBack = if (backStack.lastOrNull() == from) {
            backStack
        } else {
            (backStack + from).takeLast(maxCapacity)
        }
        return copy(
            backStack = nextBack,
            forwardStack = emptyList(),
        )
    }

    /**
     * Steps backward from [current], skipping any stale entries whose target folder no longer
     * exists in [inv] and reconciling paths for folders that were moved since they were visited.
     */
    fun stepBack(
        current: InventoryNavigationLocation,
        inv: InventoryState,
    ): InventoryNavigationStepResult {
        if (backStack.isEmpty()) {
            return InventoryNavigationStepResult(target = null, state = this, skippedStaleCount = 0)
        }
        var remainingBack = backStack
        var skipped = 0
        while (remainingBack.isNotEmpty()) {
            val candidate = remainingBack.last()
            remainingBack = remainingBack.dropLast(1)
            val resolved = resolveLocation(candidate, inv)
            if (resolved == null) {
                skipped++
                continue
            }
            if (resolved == current) {
                continue
            }
            val nextForward = if (forwardStack.lastOrNull() == current) {
                forwardStack
            } else {
                (forwardStack + current).takeLast(maxCapacity)
            }
            return InventoryNavigationStepResult(
                target = resolved,
                state = copy(
                    backStack = remainingBack,
                    forwardStack = nextForward,
                ),
                skippedStaleCount = skipped,
            )
        }
        return InventoryNavigationStepResult(
            target = null,
            state = copy(backStack = emptyList()),
            skippedStaleCount = skipped,
        )
    }

    /**
     * Steps forward from [current], skipping any stale entries whose target folder no longer
     * exists in [inv] and reconciling paths for folders that were moved since they were visited.
     */
    fun stepForward(
        current: InventoryNavigationLocation,
        inv: InventoryState,
    ): InventoryNavigationStepResult {
        if (forwardStack.isEmpty()) {
            return InventoryNavigationStepResult(target = null, state = this, skippedStaleCount = 0)
        }
        var remainingForward = forwardStack
        var skipped = 0
        while (remainingForward.isNotEmpty()) {
            val candidate = remainingForward.last()
            remainingForward = remainingForward.dropLast(1)
            val resolved = resolveLocation(candidate, inv)
            if (resolved == null) {
                skipped++
                continue
            }
            if (resolved == current) {
                continue
            }
            val nextBack = if (backStack.lastOrNull() == current) {
                backStack
            } else {
                (backStack + current).takeLast(maxCapacity)
            }
            return InventoryNavigationStepResult(
                target = resolved,
                state = copy(
                    backStack = nextBack,
                    forwardStack = remainingForward,
                ),
                skippedStaleCount = skipped,
            )
        }
        return InventoryNavigationStepResult(
            target = null,
            state = copy(forwardStack = emptyList()),
            skippedStaleCount = skipped,
        )
    }

    /**
     * Prunes entries whose target folder no longer exists in [inv], reconciles moved folder paths,
     * and collapses consecutive duplicates.
     */
    fun pruneMissing(inv: InventoryState): InventoryNavigationHistoryState {
        val prunedBack = pruneStack(backStack, inv)
        val prunedForward = pruneStack(forwardStack, inv)
        if (prunedBack == backStack && prunedForward == forwardStack) return this
        return copy(
            backStack = prunedBack,
            forwardStack = prunedForward,
        )
    }

    fun clear(): InventoryNavigationHistoryState = if (backStack.isEmpty() && forwardStack.isEmpty()) {
        this
    } else {
        copy(backStack = emptyList(), forwardStack = emptyList())
    }

    companion object {
        const val DEFAULT_MAX_HISTORY: Int = 50

        internal fun resolveLocation(
            location: InventoryNavigationLocation,
            inv: InventoryState,
        ): InventoryNavigationLocation? {
            if (location.tab != InventoryTab.ALL && location.tab != InventoryTab.LIBRARY) {
                return location.copy(path = emptyList())
            }
            val expectedRoot = if (location.isLibrary) inv.libraryRootId else inv.rootId
            if (expectedRoot == null) return null
            val targetFolderId = location.targetFolderId ?: return location.copy(path = emptyList())
            if (targetFolderId == expectedRoot) {
                return location.copy(path = emptyList())
            }
            if (targetFolderId !in inv.folders) return null
            if (location.isLibrary != inv.isLibraryFolder(targetFolderId)) return null
            val reconciled = inv.navigationPathTo(targetFolderId)
            return if (reconciled.lastOrNull() == targetFolderId) {
                location.copy(path = reconciled)
            } else {
                null
            }
        }

        private fun pruneStack(
            stack: List<InventoryNavigationLocation>,
            inv: InventoryState,
        ): List<InventoryNavigationLocation> {
            if (stack.isEmpty()) return stack
            val result = ArrayList<InventoryNavigationLocation>(stack.size)
            for (entry in stack) {
                val resolved = resolveLocation(entry, inv) ?: continue
                if (result.lastOrNull() != resolved) {
                    result.add(resolved)
                }
            }
            return result
        }
    }
}
