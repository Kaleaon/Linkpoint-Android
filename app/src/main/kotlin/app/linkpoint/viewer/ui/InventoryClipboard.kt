package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Session-scoped inventory clipboard snapshot: the item a resident chose
 * with Copy, held only for the current login session (never persisted).
 * Mirrors the Apple shell's clipboard contract so both shells gate Paste
 * and Paste as Link identically.
 */
data class InventoryClipboardItem(
    val itemId: UUID,
    val assetType: Int,
    val invType: Int,
    val name: String,
    val description: String,
    val canOwnerCopy: Boolean,
    val assetId: UUID? = null,
    val gridCacheKey: String? = null,
    val agentId: UUID? = null,
) {
    val isLink: Boolean
        get() = assetType == InventoryActionLogic.ASSET_LINK ||
            assetType == InventoryActionLogic.ASSET_LINK_FOLDER

    /**
     * Duplication via a copy request is allowed only when the owner has
     * copy permission and the copied entry is not an inventory link.
     */
    val canPasteCopy: Boolean
        get() = canOwnerCopy && !isLink

    companion object {
        fun from(
            item: InventoryItem,
            gridCacheKey: String? = null,
            agentId: UUID? = null,
        ): InventoryClipboardItem = InventoryClipboardItem(
            itemId = item.id,
            assetType = item.assetType,
            invType = item.invType,
            name = item.name,
            description = item.description,
            canOwnerCopy = item.canOwnerCopy,
            assetId = item.assetId,
            gridCacheKey = gridCacheKey,
            agentId = agentId,
        )
    }
}

/** Payload for creating an `AT_LINK` entry from a clipboard item. */
data class InventoryPasteLinkPayload(
    val targetId: UUID,
    val assetType: Int,
    val invType: Int,
    val name: String,
    val description: String,
)

/** Result of executing a single or bulk Paste as Link batch into a destination folder. */
data class InventoryPasteLinkBatchResult(
    val succeededPayloads: List<InventoryPasteLinkPayload>,
    val failedPayloads: List<Pair<InventoryPasteLinkPayload, Exception>>,
) {
    val succeededCount: Int get() = succeededPayloads.size
    val failedCount: Int get() = failedPayloads.size
    val totalCount: Int get() = succeededCount + failedCount
    val hasFailures: Boolean get() = failedPayloads.isNotEmpty()
    val allFailed: Boolean get() = succeededPayloads.isEmpty() && failedPayloads.isNotEmpty()
}

/**
 * Outcome of executing a batch clipboard paste or paste-as-link operation.
 *
 * [succeeded] holds the entries/payloads that completed without throwing;
 * [failures] pairs each failed entry/payload with its exception;
 * [prunedClipboard] is the clipboard after removing any entries whose backing
 * item is missing or no longer copyable.
 */
data class InventoryClipboardBatchResult<T>(
    val succeeded: List<T>,
    val failures: List<Pair<T, Exception>>,
    val prunedClipboard: List<InventoryClipboardItem>,
)

/**
 * Destination classification for the session inventory clipboard bar.
 */
enum class InventoryClipboardDestinationState {
    /** Active view is a writable folder that can receive Paste / Paste as Link. */
    WRITABLE_FOLDER,

    /** Active view is a read-only folder (Trash, Current Outfit, Library) that cannot receive pastes. */
    READ_ONLY_FOLDER,

    /** Active view has no target folder (e.g. Global Search, Recent, or unloaded folder). */
    NO_TARGET_FOLDER,
}

/**
 * Unified pure UI projection for the session inventory clipboard.
 *
 * Computed from current [InventoryState] and active session scope so every UI
 * surface (clipboard bar and folder action sheet) agrees on visibility,
 * destination warnings, and per-action eligible counts.
 */
data class InventoryClipboardProjection(
    val liveEntries: List<InventoryClipboardItem>,
    val destinationState: InventoryClipboardDestinationState,
    val targetFolder: InventoryFolder?,
    val copyEntries: List<InventoryClipboardItem>,
    val linkPayloads: List<InventoryPasteLinkPayload>,
) {
    val isVisible: Boolean get() = liveEntries.isNotEmpty()
    val liveCount: Int get() = liveEntries.size
    val copyCount: Int get() = copyEntries.size
    val linkCount: Int get() = linkPayloads.size
    val canReceivePaste: Boolean get() = destinationState == InventoryClipboardDestinationState.WRITABLE_FOLDER
    val showReadOnlyHint: Boolean get() = destinationState == InventoryClipboardDestinationState.READ_ONLY_FOLDER
    val canPaste: Boolean get() = canReceivePaste && copyEntries.isNotEmpty()
    val canPasteAsLink: Boolean get() = canReceivePaste && linkPayloads.isNotEmpty()
}

/**
 * Pure gates for the session inventory clipboard. Host/UI wiring owns the
 * clipboard state itself (cleared on logout, and when the copied item or
 * an ancestor folder is deleted); this policy only decides what may be
 * copied and where it may be pasted.
 */
object InventoryClipboardPolicy {
    private val ZERO_UUID = UUID(0L, 0L)

    /**
     * Copy captures personal items outside Trash and Current Outfit (links
     * included: a link cannot be paste-copied, but Paste as Link unwraps
     * it to the original item). Read-only Library items cannot be linked, so
     * they are copyable only when they can be paste-copied (`!item.isLink &&
     * item.canOwnerCopy`).
     */
    fun canCopyToClipboard(state: InventoryState, item: InventoryItem): Boolean {
        if (state.isItemInTrash(item) || state.isItemInCurrentOutfit(item)) return false
        if (state.isLibraryItem(item)) return !item.isLink && item.canOwnerCopy
        return true
    }

    /**
     * A folder may receive a paste only when it exists and is outside
     * Trash (root included), Current Outfit, and the Library.
     */
    fun canReceivePaste(state: InventoryState, folderId: UUID): Boolean {
        val folder = state.folders[folderId] ?: return false
        val trashId = state.trashFolderId()
        val isTrashRoot = folder.typeDefault == 14 || (trashId != null && folderId == trashId)
        return !isTrashRoot &&
            !state.isFolderInTrash(folderId) &&
            !state.isCurrentOutfitFolder(folderId) &&
            !state.isLibraryFolder(folderId)
    }

    /**
     * True when [entry] was captured in the same grid cache and account scope as
     * [activeGridCacheKey] and [activeAgentId]. Cross-grid, cross-account, and
     * unscoped entries against an active session are rejected so stale UUIDs
     * can never be pasted on another grid or account.
     */
    fun matchesSessionScope(
        entry: InventoryClipboardItem,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): Boolean = entry.gridCacheKey == activeGridCacheKey && entry.agentId == activeAgentId

    fun canPaste(
        state: InventoryState,
        folderId: UUID,
        clipboard: InventoryClipboardItem?,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): Boolean = canReceivePaste(state, folderId) &&
        clipboard != null &&
        matchesSessionScope(clipboard, activeGridCacheKey, activeAgentId) &&
        canPasteCopyEntry(state, clipboard)

    private fun canPasteCopyEntry(
        state: InventoryState,
        entry: InventoryClipboardItem,
    ): Boolean {
        if (!entry.canPasteCopy) return false
        val item = state.findItem(entry.itemId) ?: return false
        return item.canOwnerCopy && !item.isLink && canCopyToClipboard(state, item)
    }

    fun canPasteAsLink(
        state: InventoryState,
        folderId: UUID,
        clipboard: InventoryClipboardItem?,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): Boolean = canReceivePaste(state, folderId) &&
        resolvePasteLinkTarget(state, clipboard, activeGridCacheKey, activeAgentId) != null

    /**
     * Resolves the `AT_LINK` payload for pasting [clipboard] as an
     * inventory link. Unwraps any existing `AT_LINK` chain via
     * [InventoryState.linkTargetId] so links always point at the original
     * item UUID, rejects `AT_LINK_FOLDER`, cycles, and null UUIDs, rejects
     * non-link entries that no longer exist in [state], and rejects any
     * loaded item or resolved target that moved into Trash or Current Outfit.
     */
    fun resolvePasteLinkTarget(
        state: InventoryState,
        clipboard: InventoryClipboardItem?,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): InventoryPasteLinkPayload? {
        if (clipboard == null) return null
        if (!matchesSessionScope(clipboard, activeGridCacheKey, activeAgentId)) return null
        if (clipboard.assetType == InventoryActionLogic.ASSET_LINK_FOLDER) return null

        val targetId: UUID
        val resolvedInvType: Int
        if (clipboard.assetType == InventoryActionLogic.ASSET_LINK) {
            val loadedItem = state.findItem(clipboard.itemId)
            if (loadedItem != null) {
                if (!canCopyToClipboard(state, loadedItem)) return null
                val unwrappedId = state.linkTargetId(loadedItem)
                if (unwrappedId == loadedItem.id || unwrappedId == ZERO_UUID) return null
                val resolvedItem = state.findItem(unwrappedId)
                if (resolvedItem != null) {
                    if (!state.canCreateLinkTo(resolvedItem)) return null
                    resolvedInvType = resolvedItem.invType
                } else {
                    resolvedInvType = clipboard.invType
                }
                targetId = unwrappedId
            } else {
                val assetId = clipboard.assetId ?: return null
                if (assetId == clipboard.itemId || assetId == ZERO_UUID) return null
                val targetItem = state.findItem(assetId)
                if (targetItem != null) {
                    if (!canCopyToClipboard(state, targetItem)) return null
                    val unwrappedId = state.linkTargetId(targetItem)
                    if (unwrappedId == ZERO_UUID) return null
                    val resolvedItem = state.findItem(unwrappedId)
                    if (resolvedItem != null) {
                        if (!state.canCreateLinkTo(resolvedItem)) return null
                        resolvedInvType = resolvedItem.invType
                    } else {
                        if (targetItem.isLink && unwrappedId == targetItem.id) return null
                        resolvedInvType = targetItem.invType
                    }
                    targetId = unwrappedId
                } else {
                    targetId = assetId
                    resolvedInvType = clipboard.invType
                }
            }
        } else {
            if (clipboard.itemId == ZERO_UUID) return null
            val loadedItem = state.findItem(clipboard.itemId) ?: return null
            if (!state.canCreateLinkTo(loadedItem)) return null
            targetId = clipboard.itemId
            resolvedInvType = loadedItem.invType
        }

        return InventoryPasteLinkPayload(
            targetId = targetId,
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = resolvedInvType,
            name = clipboard.name,
            description = clipboard.description,
        )
    }

    /**
     * Projects the session [clipboard] against the current [state] and optional
     * [targetFolderId] into a single UI-ready snapshot.
     *
     * - Filters out entries from another grid/account scope and entries that are
     *   no longer actionable for either Paste or Paste as Link (deleted, trashed,
     *   moved to Current Outfit, folder links, or links to ineligible targets),
     *   while preserving unloaded-link resolution rules in [resolvePasteLinkTarget].
     * - Distinguishes writable folders, read-only folders (Trash, Current Outfit,
     *   Library), and views without a target folder (Global Search, Recent).
     * - Computes separate eligible lists/counts for Paste and Paste as Link.
     */
    fun project(
        state: InventoryState,
        clipboard: List<InventoryClipboardItem>,
        targetFolderId: UUID?,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): InventoryClipboardProjection {
        val scoped = clipboard.filter {
            matchesSessionScope(it, activeGridCacheKey, activeAgentId)
        }
        val eligibleCopyEntries = scoped.filter { canPasteCopyEntry(state, it) }
        val eligibleCopyIds = eligibleCopyEntries.mapTo(HashSet()) { it.itemId }
        val eligibleLinkPayloads = ArrayList<InventoryPasteLinkPayload>()
        val resolvedLinkItemIds = HashSet<UUID>()
        for (entry in scoped) {
            val payload = resolvePasteLinkTarget(state, entry, activeGridCacheKey, activeAgentId)
            if (payload != null) {
                resolvedLinkItemIds.add(entry.itemId)
                eligibleLinkPayloads.add(payload)
            }
        }
        val liveEntries = scoped.filter { entry ->
            entry.itemId in eligibleCopyIds || entry.itemId in resolvedLinkItemIds
        }
        val targetFolder = targetFolderId?.let { state.folders[it] }
        val destinationState = when {
            targetFolderId == null || targetFolder == null -> InventoryClipboardDestinationState.NO_TARGET_FOLDER
            canReceivePaste(state, targetFolderId) -> InventoryClipboardDestinationState.WRITABLE_FOLDER
            else -> InventoryClipboardDestinationState.READ_ONLY_FOLDER
        }
        val copyEntries = if (destinationState == InventoryClipboardDestinationState.WRITABLE_FOLDER) {
            eligibleCopyEntries
        } else {
            emptyList()
        }
        val linkPayloads = if (destinationState == InventoryClipboardDestinationState.WRITABLE_FOLDER) {
            eligibleLinkPayloads.distinctBy { it.targetId }
        } else {
            emptyList()
        }
        return InventoryClipboardProjection(
            liveEntries = liveEntries,
            destinationState = destinationState,
            targetFolder = targetFolder,
            copyEntries = copyEntries,
            linkPayloads = linkPayloads,
        )
    }

    /**
     * True when deleting [deletedItemId] must clear the clipboard: either the
     * copied entry itself is gone or it is a link whose target item was deleted.
     */
    fun shouldClearOnItemDeleted(
        clipboard: InventoryClipboardItem?,
        deletedItemId: UUID,
    ): Boolean = clipboard != null &&
        (clipboard.itemId == deletedItemId || (clipboard.isLink && clipboard.assetId == deletedItemId))

    /**
     * True when deleting [deletedFolderId] must clear the clipboard: either the
     * copied item itself or (for a copied link) its target item/folder lived in
     * that folder's subtree (checked against the pre-delete [state]).
     */
    fun shouldClearOnFolderDeleted(
        state: InventoryState,
        clipboard: InventoryClipboardItem?,
        deletedFolderId: UUID,
    ): Boolean {
        if (clipboard == null) return false
        val item = state.findItem(clipboard.itemId)
        if (item != null && state.isInSubtree(item.parentId, deletedFolderId)) {
            return true
        }
        if (clipboard.isLink) {
            if (clipboard.assetType == InventoryActionLogic.ASSET_LINK_FOLDER) {
                val linkedFolderId = item?.assetId ?: clipboard.assetId
                if (linkedFolderId != null && state.isInSubtree(linkedFolderId, deletedFolderId)) {
                    return true
                }
            }
            val directTargetId = item?.assetId ?: clipboard.assetId
            val directTarget = directTargetId?.let { state.findItem(it) }
            if (directTarget != null && state.isInSubtree(directTarget.parentId, deletedFolderId)) {
                return true
            }
            val unwrappedTargetId = when {
                item != null -> state.linkTargetId(item)
                directTarget != null -> state.linkTargetId(directTarget)
                else -> null
            }
            if (unwrappedTargetId != null && unwrappedTargetId != directTargetId) {
                val unwrappedTarget = state.findItem(unwrappedTargetId)
                if (unwrappedTarget != null && state.isInSubtree(unwrappedTarget.parentId, deletedFolderId)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Captures a multi-selection into clipboard entries, in selection
     * order: items in Trash or Current Outfit are skipped (the same gate
     * as [canCopyToClipboard]) and duplicate item ids collapse to their
     * first occurrence, so pasting never duplicates an entry the resident
     * selected twice through overlapping views. Folders are not clipboard
     * entries; callers pass only the selected items.
     */
    fun captureSelection(
        state: InventoryState,
        items: List<InventoryItem>,
        gridCacheKey: String? = null,
        agentId: UUID? = null,
    ): List<InventoryClipboardItem> = items
        .filter { canCopyToClipboard(state, it) }
        .distinctBy { it.id }
        .map { InventoryClipboardItem.from(it, gridCacheKey = gridCacheKey, agentId = agentId) }

    /** True when at least one clipboard entry may paste-copy into [folderId]. */
    fun canPasteAny(
        state: InventoryState,
        folderId: UUID,
        clipboard: List<InventoryClipboardItem>,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): Boolean = pasteCopyEntries(
        state = state,
        folderId = folderId,
        clipboard = clipboard,
        activeGridCacheKey = activeGridCacheKey,
        activeAgentId = activeAgentId,
    ).isNotEmpty()

    /**
     * The entries a Paste into [folderId] would copy: owner-copyable
     * non-links matching the active grid and account scope that still exist
     * in [state] outside Trash and Current Outfit, in clipboard order. Empty
     * when the folder cannot receive a paste at all, so callers can iterate
     * the result directly.
     */
    fun pasteCopyEntries(
        state: InventoryState,
        folderId: UUID,
        clipboard: List<InventoryClipboardItem>,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): List<InventoryClipboardItem> = if (!canReceivePaste(state, folderId)) {
        emptyList()
    } else {
        clipboard.filter {
            matchesSessionScope(it, activeGridCacheKey, activeAgentId) &&
                canPasteCopyEntry(state, it)
        }
    }

    /** True when at least one clipboard entry may paste as a link into [folderId]. */
    fun canPasteAsLinkAny(
        state: InventoryState,
        folderId: UUID,
        clipboard: List<InventoryClipboardItem>,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): Boolean = pasteLinkPayloads(
        state = state,
        folderId = folderId,
        clipboard = clipboard,
        activeGridCacheKey = activeGridCacheKey,
        activeAgentId = activeAgentId,
    ).isNotEmpty()

    /**
     * The link payloads a Paste as Link into [folderId] would create, in
     * clipboard order. Entries that fail session-scope validation or cannot
     * resolve (folder links, degenerate targets) are skipped, and payloads
     * dedupe by target id: copying both an item and a link to it creates one
     * link, not two. Empty when the folder cannot receive a paste at all.
     */
    fun pasteLinkPayloads(
        state: InventoryState,
        folderId: UUID,
        clipboard: List<InventoryClipboardItem>,
        activeGridCacheKey: String? = null,
        activeAgentId: UUID? = null,
    ): List<InventoryPasteLinkPayload> = if (!canReceivePaste(state, folderId)) {
        emptyList()
    } else {
        clipboard
            .mapNotNull { resolvePasteLinkTarget(state, it, activeGridCacheKey, activeAgentId) }
            .distinctBy { it.targetId }
    }

    /**
     * Executes [createLink] for each payload in [payloads], isolating non-cancellation failures
     * per payload so one failed link never cancels the remaining entries in a bulk paste.
     */
    suspend fun executePasteLinkBatch(
        payloads: List<InventoryPasteLinkPayload>,
        createLink: suspend (InventoryPasteLinkPayload) -> UUID,
    ): InventoryPasteLinkBatchResult {
        val succeeded = mutableListOf<InventoryPasteLinkPayload>()
        val failed = mutableListOf<Pair<InventoryPasteLinkPayload, Exception>>()
        for (payload in payloads) {
            try {
                val _ = createLink(payload)
                succeeded += payload
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += payload to e
            }
        }
        return InventoryPasteLinkBatchResult(
            succeededPayloads = succeeded,
            failedPayloads = failed,
        )
    }

    /**
     * Formats the completion notice for a Paste as Link batch into [folderName], or returns `null`
     * when no payloads succeeded (callers should surface an error banner in that case).
     */
    fun formatPasteLinkNotice(
        result: InventoryPasteLinkBatchResult,
        folderName: String,
    ): UiText? {
        if (result.succeededCount == 0) return null
        val folderLabel: Any = if (folderName.isBlank()) {
            UiText.StringResource(R.string.inventory_picker_root_my_inventory)
        } else {
            folderName
        }
        return when {
            !result.hasFailures && result.succeededCount == 1 -> UiText.StringResource(
                R.string.inventory_clipboard_pasted_link,
                result.succeededPayloads.single().name,
                folderLabel,
            )

            !result.hasFailures -> UiText.PluralResource(
                R.plurals.inventory_clipboard_pasted_link_many,
                result.succeededCount,
                result.succeededCount,
                folderLabel,
            )

            else -> UiText.PluralResource(
                R.plurals.inventory_clipboard_pasted_link_partial,
                result.succeededCount,
                result.succeededCount,
                result.failedCount,
                folderLabel,
            )
        }
    }

    /**
     * Clipboard after [deletedItemIds] are deleted: entries whose own item ID
     * or link target (`assetId`) was deleted drop out; the rest stay pasteable.
     */
    fun pruneOnItemsDeleted(
        clipboard: List<InventoryClipboardItem>,
        deletedItemIds: Collection<UUID>,
    ): List<InventoryClipboardItem> {
        if (deletedItemIds.isEmpty()) return clipboard
        val deletedSet = deletedItemIds as? Set<UUID> ?: deletedItemIds.toSet()
        return clipboard.filterNot { entry ->
            entry.itemId in deletedSet || (entry.isLink && entry.assetId != null && entry.assetId in deletedSet)
        }
    }

    /**
     * Clipboard after [deletedFolderId] is deleted: entries whose item (or link
     * target) lived in that folder's subtree (checked against the pre-delete
     * [state]) drop out; the rest stay pasteable.
     */
    fun pruneOnFolderDeleted(
        state: InventoryState,
        clipboard: List<InventoryClipboardItem>,
        deletedFolderId: UUID,
    ): List<InventoryClipboardItem> = clipboard.filterNot { shouldClearOnFolderDeleted(state, it, deletedFolderId) }

    /**
     * Clipboard after a bulk delete/trash completes, pruning only the targets in
     * [deletedItemIds] and [deletedFolderIds] that are not listed in [failedIds].
     */
    fun pruneOnBulkDeleted(
        preDeleteState: InventoryState,
        clipboard: List<InventoryClipboardItem>,
        deletedItemIds: Collection<UUID>,
        deletedFolderIds: Collection<UUID>,
        failedIds: Set<UUID> = emptySet(),
    ): List<InventoryClipboardItem> {
        val succeededItemIds = deletedItemIds.filterNot { it in failedIds }
        val succeededFolderIds = deletedFolderIds.filterNot { it in failedIds }
        val afterItems = pruneOnItemsDeleted(clipboard, succeededItemIds)
        return succeededFolderIds.fold(afterItems) { entries, folderId ->
            pruneOnFolderDeleted(preDeleteState, entries, folderId)
        }
    }

    /**
     * Executes a batch clipboard paste or paste-as-link loop with per-item
     * error isolation: a failure on one item never aborts remaining items,
     * [CancellationException] is always rethrown, and any item that is
     * missing or no longer copyable in [inventoryState] (or reported as
     * not found) is pruned from [clipboard].
     */
    suspend fun <T> executeBatchPaste(
        items: List<T>,
        itemIdOf: (T) -> UUID,
        clipboard: () -> List<InventoryClipboardItem>,
        inventoryState: () -> InventoryState,
        action: suspend (T) -> Unit,
    ): InventoryClipboardBatchResult<T> {
        val succeeded = mutableListOf<T>()
        val failures = mutableListOf<Pair<T, Exception>>()
        val staleIds = mutableSetOf<UUID>()
        for (item in items) {
            try {
                action(item)
                succeeded.add(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures.add(item to e)
                val targetId = itemIdOf(item)
                val latestInv = inventoryState()
                val latestItem = latestInv.findItem(targetId)
                val isMissingOrIneligible = latestItem == null ||
                    !canCopyToClipboard(latestInv, latestItem) ||
                    (e is IllegalArgumentException && e.message?.contains("not found", ignoreCase = true) == true)
                if (isMissingOrIneligible) {
                    staleIds.add(targetId)
                }
            }
        }
        val currentClipboard = clipboard()
        val prunedClipboard = if (staleIds.isEmpty()) {
            currentClipboard
        } else {
            currentClipboard.filterNot { entry ->
                entry.itemId in staleIds || (entry.isLink && entry.assetId in staleIds)
            }
        }
        return InventoryClipboardBatchResult(
            succeeded = succeeded,
            failures = failures,
            prunedClipboard = prunedClipboard,
        )
    }

    /**
     * Executes a single batched clipboard paste or paste-as-link session call
     * with per-item error isolation: [batchAction] receives all [items] at once
     * and returns a per-item [Exception?] list aligned by index (or throws a
     * batch-level [Exception] applied to all items). [CancellationException] is
     * always rethrown, and any failed item that is missing or no longer copyable
     * in [inventoryState] (or reported as not found) is pruned from [clipboard].
     */
    suspend fun <T> executeBatchedPaste(
        items: List<T>,
        itemIdOf: (T) -> UUID,
        clipboard: () -> List<InventoryClipboardItem>,
        inventoryState: () -> InventoryState,
        batchAction: suspend (List<T>) -> List<Exception?>,
    ): InventoryClipboardBatchResult<T> {
        val perItemErrors: List<Exception?> = try {
            batchAction(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            List(items.size) { e }
        }
        val succeeded = mutableListOf<T>()
        val failures = mutableListOf<Pair<T, Exception>>()
        val staleIds = mutableSetOf<UUID>()
        val latestInv = inventoryState()
        for (index in items.indices) {
            val item = items[index]
            val error = perItemErrors.getOrNull(index)
            if (error == null) {
                succeeded += item
            } else {
                failures += item to error
                val targetId = itemIdOf(item)
                val latestItem = latestInv.findItem(targetId)
                val isMissingOrIneligible = latestItem == null ||
                    !canCopyToClipboard(latestInv, latestItem) ||
                    (error is IllegalArgumentException && error.message?.contains("not found", ignoreCase = true) == true)
                if (isMissingOrIneligible) {
                    staleIds += targetId
                }
            }
        }
        val currentClipboard = clipboard()
        val prunedClipboard = if (staleIds.isEmpty()) {
            currentClipboard
        } else {
            currentClipboard.filterNot { entry ->
                entry.itemId in staleIds || (entry.isLink && entry.assetId in staleIds)
            }
        }
        return InventoryClipboardBatchResult(
            succeeded = succeeded,
            failures = failures,
            prunedClipboard = prunedClipboard,
        )
    }
}

/**
 * Shared paste-copy mutation helper used by both [InventoryClipboardBar] and
 * folder rows in [InventoryClipboardActionSection].
 */
internal fun pasteInventoryClipboardIntoFolder(
    host: ViewerHost,
    ctx: Context,
    folder: InventoryFolder,
    runMutation: (String, suspend () -> Unit) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
    onBulkFailures: (List<String>) -> Unit,
) {
    val entries = InventoryClipboardPolicy.pasteCopyEntries(
        host.session.inventory.value,
        folder.id,
        host.inventoryClipboard.value,
        activeGridCacheKey = host.activeGridCacheKey.value,
        activeAgentId = host.session.selfId,
    )
    if (entries.isNotEmpty()) {
        runMutation("paste") {
            val result = InventoryClipboardPolicy.executeBatchedPaste(
                items = entries,
                itemIdOf = { it.itemId },
                clipboard = { host.inventoryClipboard.value },
                inventoryState = { host.session.inventory.value },
            ) { batchEntries ->
                host.session.copyInventoryItemsBatchAsync(
                    itemIds = batchEntries.map { it.itemId },
                    targetFolderId = folder.id,
                ).outcomes.map { it.error }
            }
            host.inventoryClipboard.value = result.prunedClipboard
            val folderName = folder.name.ifBlank {
                ctx.getString(R.string.inventory_picker_root_my_inventory)
            }
            if (result.succeeded.isNotEmpty()) {
                onNotice(
                    if (result.succeeded.size == 1) {
                        ctx.getString(
                            R.string.inventory_clipboard_pasted,
                            result.succeeded.single().name,
                            folderName,
                        )
                    } else {
                        ctx.resources.getQuantityString(
                            R.plurals.inventory_clipboard_pasted_many,
                            result.succeeded.size,
                            result.succeeded.size,
                            folderName,
                        )
                    },
                )
            }
            val failureMessages = result.failures.map { (entry, cause) ->
                val reason = cause.toUserFacingError(
                    ctx,
                    fallbackMessage = ctx.getString(R.string.inventory_clipboard_paste_failed),
                )
                "${entry.name}: $reason"
            }.distinct()
            if (failureMessages.isEmpty()) {
                onBulkFailures(emptyList())
            } else if (result.succeeded.isEmpty() && failureMessages.size == 1) {
                onBulkFailures(emptyList())
                onError(failureMessages.single())
            } else {
                onBulkFailures(failureMessages)
            }
        }
    }
}

/**
 * Shared paste-as-link mutation helper used by both [InventoryClipboardBar] and
 * folder rows in [InventoryClipboardActionSection].
 */
internal fun pasteInventoryClipboardLinkIntoFolder(
    host: ViewerHost,
    ctx: Context,
    folder: InventoryFolder,
    runMutation: (String, suspend () -> Unit) -> Unit,
    onNotice: (String) -> Unit,
    onError: (String) -> Unit,
    onBulkFailures: (List<String>) -> Unit,
) {
    val payloads = InventoryClipboardPolicy.pasteLinkPayloads(
        host.session.inventory.value,
        folder.id,
        host.inventoryClipboard.value,
        activeGridCacheKey = host.activeGridCacheKey.value,
        activeAgentId = host.session.selfId,
    )
    if (payloads.isNotEmpty()) {
        runMutation("paste as link") {
            val result = InventoryClipboardPolicy.executeBatchedPaste(
                items = payloads,
                itemIdOf = { it.targetId },
                clipboard = { host.inventoryClipboard.value },
                inventoryState = { host.session.inventory.value },
            ) { batchPayloads ->
                host.session.createInventoryLinksBatchAsync(
                    requests = batchPayloads.map { payload ->
                        InventoryLinkBatchRequest(
                            targetId = payload.targetId,
                            invType = payload.invType,
                            name = payload.name,
                            description = payload.description,
                            assetType = payload.assetType,
                        )
                    },
                    targetFolderId = folder.id,
                ).outcomes.map { it.error }
            }
            host.inventoryClipboard.value = result.prunedClipboard
            val notice = InventoryClipboardPolicy.formatPasteLinkNotice(
                InventoryPasteLinkBatchResult(
                    succeededPayloads = result.succeeded,
                    failedPayloads = result.failures,
                ),
                folder.name,
            )
            if (notice != null) {
                onNotice(notice.asString(ctx))
            }
            val failureMessages = result.failures.map { (payload, cause) ->
                val reason = cause.toUserFacingError(
                    ctx,
                    fallbackMessage = ctx.getString(R.string.inventory_clipboard_paste_as_link_failed),
                )
                "${payload.name}: $reason"
            }.distinct()
            if (failureMessages.isEmpty()) {
                onBulkFailures(emptyList())
            } else if (result.succeeded.isEmpty() && failureMessages.size == 1) {
                onBulkFailures(emptyList())
                onError(failureMessages.single())
            } else {
                onBulkFailures(failureMessages)
            }
        }
    }
}

/**
 * Formats the confirmation notice shown after copying one or more items to the
 * session inventory clipboard. Distinguishes copyable items (Paste available)
 * from link-only items (no-copy or inventory links where only Paste as Link is
 * allowed).
 */
internal fun formatInventoryClipboardCopiedNotice(
    ctx: Context,
    entries: List<InventoryClipboardItem>,
): String {
    if (entries.isEmpty()) return ""
    return if (entries.size == 1) {
        val entry = entries.single()
        val resId = if (entry.canPasteCopy) {
            R.string.inventory_clipboard_copied
        } else {
            R.string.inventory_clipboard_copied_link_only
        }
        ctx.getString(resId, entry.name)
    } else {
        val pluralRes = if (entries.any { it.canPasteCopy }) {
            R.plurals.inventory_clipboard_copied_many
        } else {
            R.plurals.inventory_clipboard_copied_link_only_many
        }
        ctx.resources.getQuantityString(pluralRes, entries.size, entries.size)
    }
}

/**
 * Persistent compact clipboard bar rendered inside open inventory folders whenever
 * the session clipboard is non-empty. Modeled on [OutfitFolderActionBar] with
 * `>= 48.dp` touch targets and clear accessibility labels.
 */
@Composable
internal fun InventoryClipboardBar(
    projection: InventoryClipboardProjection,
    pasteEnabled: Boolean,
    clearEnabled: Boolean,
    onPaste: () -> Unit,
    onPasteAsLink: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!projection.isVisible) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val clipboardSummary = if (projection.liveCount == 1) {
        LocaleFormatters.isolateBidi(projection.liveEntries.single().name)
    } else {
        pluralStringResource(
            R.plurals.inventory_clipboard_count,
            projection.liveCount,
            projection.liveCount,
        )
    }
    val folderFallback = stringResource(R.string.social_info_folder_fallback)
    val resolvedFolderName = LocaleFormatters.isolateBidi(
        projection.targetFolder?.name?.takeIf { it.isNotBlank() } ?: folderFallback,
    )
    val basePasteLabel = stringResource(R.string.inventory_action_paste)
    val basePasteLinkLabel = stringResource(R.string.inventory_action_paste_as_link)
    val pasteLabel = if (projection.liveCount > 1) {
        "$basePasteLabel (${projection.copyCount})"
    } else {
        basePasteLabel
    }
    val pasteLinkLabel = if (projection.liveCount > 1) {
        "$basePasteLinkLabel (${projection.linkCount})"
    } else {
        basePasteLinkLabel
    }
    val pasteCopySummary = if (projection.copyCount == 1) {
        LocaleFormatters.isolateBidi(projection.copyEntries.single().name)
    } else {
        pluralStringResource(
            R.plurals.inventory_clipboard_count,
            projection.copyCount,
            projection.copyCount,
        )
    }
    val pasteLinkSummary = if (projection.linkCount == 1) {
        LocaleFormatters.isolateBidi(projection.linkPayloads.single().name)
    } else {
        pluralStringResource(
            R.plurals.inventory_clipboard_count,
            projection.linkCount,
            projection.linkCount,
        )
    }
    val clearLabel = stringResource(R.string.inventory_clipboard_clear)

    ThemedSurface(
        shape = look.cardShape,
        containerColor = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("inventory_clipboard_bar"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentPaste,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.inventory_clipboard_bar_item, clipboardSummary),
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inventory_clipboard_bar_label"),
                )
            }
            when (projection.destinationState) {
                InventoryClipboardDestinationState.READ_ONLY_FOLDER -> {
                    Text(
                        text = stringResource(R.string.inventory_clipboard_readonly_folder),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inventory_clipboard_readonly_hint"),
                    )
                }

                InventoryClipboardDestinationState.NO_TARGET_FOLDER -> {
                    Text(
                        text = stringResource(R.string.inventory_clipboard_open_folder_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inventory_clipboard_no_target_hint"),
                    )
                }

                InventoryClipboardDestinationState.WRITABLE_FOLDER -> Unit
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (projection.canPaste) {
                    ThemedHudChip(
                        label = pasteLabel,
                        icon = Icons.Filled.ContentPaste,
                        active = true,
                        enabled = pasteEnabled,
                        accessibilityLabel = stringResource(
                            R.string.inventory_clipboard_paste_cd,
                            pasteCopySummary,
                            resolvedFolderName,
                        ),
                        onClick = onPaste,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_clipboard_paste"),
                    )
                }
                if (projection.canPasteAsLink) {
                    ThemedHudChip(
                        label = pasteLinkLabel,
                        icon = LinkpointIcons.Action.LinkSlurl,
                        active = !projection.canPaste,
                        enabled = pasteEnabled,
                        stateDescription = null,
                        accessibilityLabel = stringResource(
                            R.string.inventory_clipboard_paste_link_cd,
                            pasteLinkSummary,
                            resolvedFolderName,
                        ),
                        onClick = onPasteAsLink,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_clipboard_paste_link"),
                    )
                }
                ThemedHudChip(
                    label = clearLabel,
                    icon = Icons.Filled.Clear,
                    enabled = clearEnabled,
                    accessibilityLabel = stringResource(R.string.inventory_clipboard_clear_cd),
                    onClick = onClear,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_clipboard_clear"),
                )
            }
        }
    }
}

@Composable
internal fun InventoryClipboardBar(
    clipboard: List<InventoryClipboardItem>,
    targetFolderName: String?,
    canReceivePaste: Boolean,
    canPaste: Boolean,
    canPasteAsLink: Boolean,
    pasteEnabled: Boolean,
    clearEnabled: Boolean,
    onPaste: () -> Unit,
    onPasteAsLink: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val destinationState = when {
        canReceivePaste -> InventoryClipboardDestinationState.WRITABLE_FOLDER
        targetFolderName != null -> InventoryClipboardDestinationState.READ_ONLY_FOLDER
        else -> InventoryClipboardDestinationState.NO_TARGET_FOLDER
    }
    val syntheticFolder = targetFolderName?.let {
        InventoryFolder(
            id = UUID(0L, 0L),
            parentId = null,
            name = it,
            typeDefault = -1,
            version = 0,
        )
    }
    val copyEntries = if (canReceivePaste && canPaste) clipboard else emptyList()
    val linkPayloads = if (canReceivePaste && canPasteAsLink) {
        clipboard.map {
            InventoryPasteLinkPayload(
                targetId = it.assetId ?: it.itemId,
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = it.invType,
                name = it.name,
                description = it.description,
            )
        }
    } else {
        emptyList()
    }
    InventoryClipboardBar(
        projection = InventoryClipboardProjection(
            liveEntries = clipboard,
            destinationState = destinationState,
            targetFolder = syntheticFolder,
            copyEntries = copyEntries,
            linkPayloads = linkPayloads,
        ),
        pasteEnabled = pasteEnabled,
        clearEnabled = clearEnabled,
        onPaste = onPaste,
        onPasteAsLink = onPasteAsLink,
        onClear = onClear,
        modifier = modifier,
    )
}
