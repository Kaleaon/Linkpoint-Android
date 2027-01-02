package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import kotlinx.coroutines.CancellationException
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
}

/**
 * Outcome of executing a batch clipboard paste or paste-as-link operation.
 *
 * [succeeded] holds the entries/payloads that completed without throwing;
 * [failures] pairs each failed entry/payload with its exception;
 * [prunedClipboard] is the clipboard after removing any entries whose backing
 * item is known to be missing or no longer eligible.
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
    fun canReceivePaste(state: InventoryState, folderId: UUID): Boolean = canInventoryFolderReceivePaste(state, folderId)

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
     * Formats the completion notice for a Paste as Link batch into [folderName], or returns `null`
     * when no payloads succeeded (callers should surface an error banner in that case).
     */
    fun formatPasteLinkNotice(
        result: InventoryPasteLinkBatchResult,
        folderName: String,
    ): UiText? {
        if (result.succeededCount == 0) return null
        val folderLabel: Any = if (folderName.isBlank()) {
            UiText.StringResource(ViewerResourceBridge.stringResByName("inventory_picker_root_my_inventory", "My Inventory"))
        } else {
            folderName
        }
        return when {
            !result.hasFailures && result.succeededCount == 1 -> UiText.StringResource(
                ViewerResourceBridge.stringResByName("inventory_clipboard_pasted_link", "Pasted link to \\\"%1\$s\\\" into %2\$s."),
                result.succeededPayloads.single().name,
                folderLabel,
            )

            !result.hasFailures -> UiText.PluralResource(
                ViewerResourceBridge.pluralResByName("inventory_clipboard_pasted_link_many", "Pasted links to %1\$d item into %2\$s.", "Pasted links to %1\$d items into %2\$s."),
                result.succeededCount,
                result.succeededCount,
                folderLabel,
            )

            else -> UiText.PluralResource(
                ViewerResourceBridge.pluralResByName("inventory_clipboard_pasted_link_partial", "Pasted %1\$d link into %3\$s (%2\$d failed).", "Pasted %1\$d links into %3\$s (%2\$d failed)."),
                result.succeededCount,
                result.succeededCount,
                result.failedCount,
                folderLabel,
            )
        }
    }

    /**
     * Clipboard after [deletedItemIds] are deleted: entries whose own item ID,
     * direct link target (`assetId`), or (when [state] is provided) any hop or
     * terminal target along their `AT_LINK` chain was deleted drop out; the
     * rest stay pasteable.
     */
    fun pruneOnItemsDeleted(
        clipboard: List<InventoryClipboardItem>,
        deletedItemIds: Collection<UUID>,
        state: InventoryState? = null,
    ): List<InventoryClipboardItem> {
        if (deletedItemIds.isEmpty()) return clipboard
        val deletedSet = deletedItemIds as? Set<UUID> ?: deletedItemIds.toSet()
        return clipboard.filterNot { entry ->
            entry.itemId in deletedSet ||
                (entry.isLink && entry.assetId != null && entry.assetId in deletedSet) ||
                (state != null && linkChainReferencesAny(state, entry, deletedSet))
        }
    }

    private fun linkChainReferencesAny(
        state: InventoryState,
        entry: InventoryClipboardItem,
        deletedSet: Set<UUID>,
    ): Boolean {
        if (entry.assetType != InventoryActionLogic.ASSET_LINK) return false
        val visited = HashSet<UUID>()
        visited.add(entry.itemId)
        var nextId: UUID? = state.findItem(entry.itemId)
            ?.takeIf { it.assetType == InventoryActionLogic.ASSET_LINK }
            ?.assetId
            ?: entry.assetId
        while (nextId != null && visited.add(nextId)) {
            if (nextId in deletedSet) return true
            val nextItem = state.findItem(nextId) ?: break
            if (nextItem.assetType != InventoryActionLogic.ASSET_LINK) break
            nextId = nextItem.assetId
        }
        return false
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
     * [deletedItemIds] and [deletedFolderIds] (after mirroring
     * [InventoryState.pruneSelectedDescendants] so descendants covered by a
     * selected ancestor folder are never pruned independently if that ancestor
     * failed) that are not listed in [failedIds].
     */
    fun pruneOnBulkDeleted(
        preDeleteState: InventoryState,
        clipboard: List<InventoryClipboardItem>,
        deletedItemIds: Collection<UUID>,
        deletedFolderIds: Collection<UUID>,
        failedIds: Set<UUID> = emptySet(),
    ): List<InventoryClipboardItem> {
        val (prunedFolderIds, prunedItemIds) = preDeleteState.pruneSelectedDescendants(
            folderIds = deletedFolderIds,
            itemIds = deletedItemIds,
        )
        val succeededItemIds = prunedItemIds.filterNot { it in failedIds }
        val succeededFolderIds = prunedFolderIds.filterNot { it in failedIds }
        val afterItems = pruneOnItemsDeleted(clipboard, succeededItemIds, preDeleteState)
        return succeededFolderIds.fold(afterItems) { entries, folderId ->
            pruneOnFolderDeleted(preDeleteState, entries, folderId)
        }
    }

    /**
     * Executes a single batched clipboard paste or paste-as-link session call
     * with per-item error isolation: [batchAction] receives all [items] at once
     * and returns a per-item [Exception?] list aligned by index (or throws a
     * batch-level [Exception] applied to all items). [CancellationException] is
     * always rethrown, and any failed item that is missing or no longer eligible
     * in [inventoryState] (or reported as not found) is pruned from [clipboard].
     * Paste as Link can legitimately target an unloaded item; with [allowUnloadedTargets],
     * a cache miss alone is not proof of deletion and must not discard a retryable link.
     */
    suspend fun <T> executeBatchedPaste(
        items: List<T>,
        itemIdOf: (T) -> UUID,
        clipboard: () -> List<InventoryClipboardItem>,
        inventoryState: () -> InventoryState,
        allowUnloadedTargets: Boolean = false,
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
                val isMissingOrIneligible = (latestItem == null && !allowUnloadedTargets) ||
                    (latestItem != null && !canCopyToClipboard(latestInv, latestItem)) ||
                    (error is IllegalArgumentException && error.message?.contains("not found", ignoreCase = true) == true)
                if (isMissingOrIneligible) {
                    staleIds += targetId
                }
            }
        }
        val currentClipboard = clipboard()
        val prunedClipboard = pruneOnItemsDeleted(currentClipboard, staleIds, latestInv)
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
fun pasteInventoryClipboardIntoFolder(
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
                ctx.getString(ViewerResourceBridge.stringResByName("inventory_picker_root_my_inventory", "My Inventory"))
            }
            if (result.succeeded.isNotEmpty()) {
                onNotice(
                    if (result.succeeded.size == 1) {
                        ctx.getString(
                            UiComponentsR.string.inventory_clipboard_pasted,
                            result.succeeded.single().name,
                            folderName,
                        )
                    } else {
                        ctx.resources.getQuantityString(
                            ViewerResourceBridge.pluralResByName("inventory_clipboard_pasted_many", "Pasted %1\$d item into %2\$s.", "Pasted %1\$d items into %2\$s."),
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
                    fallbackMessage = ctx.getString(UiComponentsR.string.inventory_clipboard_paste_failed),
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
fun pasteInventoryClipboardLinkIntoFolder(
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
                allowUnloadedTargets = true,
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
                    fallbackMessage = ctx.getString(UiComponentsR.string.inventory_clipboard_paste_as_link_failed),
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
fun formatInventoryClipboardCopiedNotice(
    ctx: Context,
    entries: List<InventoryClipboardItem>,
): String {
    if (entries.isEmpty()) return ""
    return if (entries.size == 1) {
        val entry = entries.single()
        val resId = if (entry.canPasteCopy) {
            ViewerResourceBridge.stringResByName("inventory_clipboard_copied", "Copied \\\"%1\$s\\\" — open a folder and choose Paste.")
        } else {
            ViewerResourceBridge.stringResByName("inventory_clipboard_copied_link_only", "Copied \\\"%1\$s\\\" — open a folder and choose Paste as Link.")
        }
        ctx.getString(resId, entry.name)
    } else {
        val pluralRes = if (entries.any { it.canPasteCopy }) {
            ViewerResourceBridge.pluralResByName("inventory_clipboard_copied_many", "%1\$d item copied — open a folder and choose Paste.", "%1\$d items copied — open a folder and choose Paste.")
        } else {
            ViewerResourceBridge.pluralResByName("inventory_clipboard_copied_link_only_many", "%1\$d item copied — open a folder and choose Paste as Link.", "%1\$d items copied — open a folder and choose Paste as Link.")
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
fun InventoryClipboardBar(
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
            ViewerResourceBridge.pluralResByName("inventory_clipboard_count", "%1\$d item", "%1\$d items"),
            projection.liveCount,
            projection.liveCount,
        )
    }
    val folderFallback = stringResource(ViewerResourceBridge.stringResByName("social_info_folder_fallback", "folder"))
    val resolvedFolderName = LocaleFormatters.isolateBidi(
        projection.targetFolder?.name?.takeIf { it.isNotBlank() } ?: folderFallback,
    )
    val basePasteLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_action_paste", "Paste"))
    val basePasteLinkLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_action_paste_as_link", "Paste as Link"))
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
            ViewerResourceBridge.pluralResByName("inventory_clipboard_count", "%1\$d item", "%1\$d items"),
            projection.copyCount,
            projection.copyCount,
        )
    }
    val pasteLinkSummary = if (projection.linkCount == 1) {
        LocaleFormatters.isolateBidi(projection.linkPayloads.single().name)
    } else {
        pluralStringResource(
            ViewerResourceBridge.pluralResByName("inventory_clipboard_count", "%1\$d item", "%1\$d items"),
            projection.linkCount,
            projection.linkCount,
        )
    }
    val clearLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_clipboard_clear", "Clear"))

    ThemedCard(
        shape = look.cardShape,
        containerColor = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("inventory_clipboard_bar"),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = density.cardPadding,
            ),
            vertical = density.rowVerticalPadding,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Paste,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(UiComponentsR.string.inventory_clipboard_bar_item, clipboardSummary),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.onSurface,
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
                        text = stringResource(UiComponentsR.string.inventory_clipboard_readonly_folder),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inventory_clipboard_readonly_hint"),
                    )
                }

                InventoryClipboardDestinationState.NO_TARGET_FOLDER -> {
                    Text(
                        text = stringResource(UiComponentsR.string.inventory_clipboard_open_folder_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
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
                    ThemedChip(
                        label = pasteLabel,
                        icon = LinkpointIcons.Action.Paste,
                        active = true,
                        enabled = pasteEnabled,
                        accessibilityLabel = stringResource(
                            ViewerResourceBridge.stringResByName("inventory_clipboard_paste_cd", "Paste %1\$s into %2\$s"),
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
                    ThemedChip(
                        label = pasteLinkLabel,
                        icon = LinkpointIcons.Action.LinkSlurl,
                        active = !projection.canPaste,
                        enabled = pasteEnabled,
                        stateDescription = null,
                        accessibilityLabel = stringResource(
                            ViewerResourceBridge.stringResByName("inventory_clipboard_paste_link_cd", "Paste link to %1\$s into %2\$s"),
                            pasteLinkSummary,
                            resolvedFolderName,
                        ),
                        onClick = onPasteAsLink,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_clipboard_paste_link"),
                    )
                }
                ThemedChip(
                    label = clearLabel,
                    icon = LinkpointIcons.Action.ClearInput,
                    enabled = clearEnabled,
                    accessibilityLabel = stringResource(UiComponentsR.string.inventory_clipboard_clear_cd),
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
fun InventoryClipboardBar(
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
