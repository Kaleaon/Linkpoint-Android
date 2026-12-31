package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Pure snapshot helper capturing pre-trash [InventoryUndoCommand.TrashedEntry] metadata for the
 * requested [folderIds] and [itemIds] from [state].
 */
fun buildHygieneTrashedEntrySnapshots(
    state: InventoryState,
    folderIds: List<UUID>,
    itemIds: List<UUID>,
): List<InventoryUndoCommand.TrashedEntry> = buildList(folderIds.size + itemIds.size) {
    folderIds.forEach { folderId ->
        val folder = state.folders[folderId]
        val parentId = folder?.parentId
        if (folder != null && parentId != null) {
            add(
                InventoryUndoCommand.TrashedEntry(
                    id = folderId,
                    isFolder = true,
                    name = folder.name,
                    previousParentId = parentId,
                ),
            )
        }
    }
    itemIds.forEach { itemId ->
        val item = state.findItem(itemId)
        if (item != null) {
            add(
                InventoryUndoCommand.TrashedEntry(
                    id = itemId,
                    isFolder = false,
                    name = item.name,
                    previousParentId = item.parentId,
                ),
            )
        }
    }
}

/**
 * Builds an [InventoryUndoCommand.Trash] containing only the entries from [snapshots] that are
 * present in [BulkInventoryResult.succeededIds], or `null` when nothing succeeded.
 */
fun buildHygieneTrashUndoCommand(
    snapshots: List<InventoryUndoCommand.TrashedEntry>,
    result: BulkInventoryResult,
): InventoryUndoCommand.Trash? {
    if (result.succeeded <= 0) return null
    val succeeded = snapshots.filter { it.id in result.succeededIds }
    return if (succeeded.isNotEmpty()) InventoryUndoCommand.Trash(succeeded) else null
}

/**
 * Executes bulk trash for [folderIds] and [itemIds] and prunes successfully trashed entries from
 * [ViewerHost.inventoryClipboard].
 */
suspend fun executeHygieneBulkTrashAndPruneClipboard(
    host: ViewerHost,
    preDeleteState: InventoryState,
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
    val result = host.session.trashInventoryTargetsBulkAsync(
        folderIds = folderIds,
        itemIds = itemIds,
        onProgress = onProgress,
    )
    host.inventoryClipboard.value = InventoryClipboardPolicy.pruneOnBulkDeleted(
        preDeleteState = preDeleteState,
        clipboard = host.inventoryClipboard.value,
        deletedItemIds = itemIds,
        deletedFolderIds = folderIds,
        failedIds = result.failedIds,
    )
    return result
}

/**
 * Shared modal host for [InventoryHygieneSheet] used by both [InventoryModalsHost] and
 * [OutfitLookbookSheet]. Unifies RLVA/ZERO_UUID jump guards, pre-delete undo snapshots, clipboard
 * pruning, and reversible bulk trash execution.
 */
@Composable
fun InventoryHygieneSheetHost(
    visible: Boolean,
    host: ViewerHost,
    isConnected: Boolean,
    isMutationBusy: Boolean,
    onJumpToFolder: (InventoryFolder) -> Unit,
    onJumpToItem: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    inv: InventoryState? = null,
    crawlProgress: InventoryCrawlProgress? = null,
    operationScope: CoroutineScope = rememberCoroutineScope(),
    runReversibleBulkOperation: (
        (
            verb: String,
            pastTense: String,
            totalCount: Int,
            syncSelection: Boolean,
            buildUndoCommand: (BulkInventoryResult) -> InventoryUndoCommand?,
            block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
        ) -> Unit
    )? = null,
    onBulkTrashBusyChange: ((Boolean) -> Unit)? = null,
    onBulkTrashProgress: ((done: Int, total: Int) -> Unit)? = null,
    onBulkTrashCompleted: ((result: BulkInventoryResult, summaryMessage: String, undoRecorded: Boolean) -> Unit)? = null,
    onBulkTrashFailed: ((errorMessage: String) -> Unit)? = null,
) {
    var localTrashBusy by remember { mutableStateOf(false) }
    if (!visible) return

    val effectiveInv = inv ?: host.session.inventory.collectAsStateWithLifecycle().value
    val effectiveCrawlProgress = crawlProgress ?: host.session.inventoryCrawlProgress.collectAsStateWithLifecycle().value
    val ctx = LocalContext.current
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    val bulkVerbDeleting = stringResource(ViewerResourceBridge.stringResByName("inventory_bulk_verb_deleting", "Moving to Trash"))
    val bulkPastTrashed = stringResource(ViewerResourceBridge.stringResByName("inventory_bulk_past_trashed", "Moved to Trash"))

    InventoryHygieneSheet(
        host = host,
        inv = effectiveInv,
        crawlProgress = effectiveCrawlProgress,
        isConnected = isConnected,
        isMutationBusy = isMutationBusy || localTrashBusy,
        onJumpToFolder = { folder ->
            if (!inventoryLocked && folder.id != Messages.NULL_UUID) {
                onJumpToFolder(folder)
            }
        },
        onJumpToItem = { item ->
            if (!inventoryLocked && item.id != Messages.NULL_UUID) {
                onJumpToItem(item)
            }
        },
        onTrashTargetsWithUndo = { folderIds, itemIds ->
            val totalCount = folderIds.size + itemIds.size
            if (totalCount == 0) return@InventoryHygieneSheet
            val preDeleteState = host.session.inventory.value
            val snapshotEntries = buildHygieneTrashedEntrySnapshots(
                state = preDeleteState,
                folderIds = folderIds,
                itemIds = itemIds,
            )
            if (runReversibleBulkOperation != null) {
                runReversibleBulkOperation(
                    bulkVerbDeleting,
                    bulkPastTrashed,
                    totalCount,
                    false,
                    { result -> buildHygieneTrashUndoCommand(snapshotEntries, result) },
                ) { onProgress ->
                    executeHygieneBulkTrashAndPruneClipboard(
                        host = host,
                        preDeleteState = preDeleteState,
                        folderIds = folderIds,
                        itemIds = itemIds,
                        onProgress = onProgress,
                    )
                }
            } else {
                if (!isConnected || isMutationBusy || localTrashBusy || inventoryLocked) {
                    return@InventoryHygieneSheet
                }
                val scopeGeneration = host.inventoryUndoCoordinator.state.value.scopeGeneration
                localTrashBusy = true
                onBulkTrashBusyChange?.invoke(true)
                onBulkTrashProgress?.invoke(0, totalCount)
                val _ = operationScope.launch {
                    try {
                        val result = executeHygieneBulkTrashAndPruneClipboard(
                            host = host,
                            preDeleteState = preDeleteState,
                            folderIds = folderIds,
                            itemIds = itemIds,
                            onProgress = { done, total ->
                                onBulkTrashProgress?.invoke(done, total)
                            },
                        )
                        val undoCommand = if (result.succeeded > 0) {
                            buildHygieneTrashUndoCommand(snapshotEntries, result)
                        } else {
                            null
                        }
                        val undoRecorded = if (undoCommand != null) {
                            host.inventoryUndoCoordinator.recordIfCurrent(undoCommand, scopeGeneration)
                        } else {
                            false
                        }
                        val summary = InventoryActionLogic.formatBulkActionSummary(
                            actionPastTense = bulkPastTrashed,
                            succeeded = result.succeeded,
                            failed = result.failed,
                        ).asString(ctx)
                        onBulkTrashCompleted?.invoke(result, summary, undoRecorded)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val errorMessage = e.toUserFacingError(
                            ctx,
                            fallbackMessage = ctx.getString(ViewerResourceBridge.stringResByName("social_inventory_complete_failed", "Could not complete %1\$s"), bulkVerbDeleting),
                        )
                        onBulkTrashFailed?.invoke(errorMessage)
                    } finally {
                        localTrashBusy = false
                        onBulkTrashBusyChange?.invoke(false)
                    }
                }
            }
        },
        onDismiss = onDismiss,
        modifier = modifier,
    )
}
