package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class InventoryBulkDialogsContext(
    val host: ViewerHost,
    val ctx: android.content.Context,
    val uiState: InventoryUiState,
    val inv: InventoryState,
    val uiScope: CoroutineScope,
    val snack: SnackbarHostState,
    val selectedTargets: List<InventoryTarget>,
    val bulkCaps: InventoryBulkCapabilities,
    val mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
    val bulkVerbMoving: String,
    val bulkVerbDeleting: String,
    val bulkVerbPurging: String,
    val bulkVerbSharing: String,
    val bulkVerbRestoring: String,
    val bulkPastMoved: String,
    val bulkPastTrashed: String,
    val bulkPastDeleted: String,
    val bulkPastShared: String,
    val bulkPastRestored: String,
    val runBulkOperation: (String, String, Int, Boolean, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    val runReversibleBulkOperation: (
        String,
        String,
        Int,
        Boolean,
        (BulkInventoryResult) -> InventoryUndoCommand?,
        suspend ((Int, Int) -> Unit) -> BulkInventoryResult,
    ) -> Unit,
)

@Composable
internal fun InventoryNoCopyRestoreGuardDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Second Life No-Copy Restore to Last Position Safety Guard Dialog
            pendingNoCopyRestoreItems?.takeIf { it.isNotEmpty() }?.let { requestedItems ->
                val partition = remember(inv, requestedItems) {
                    InventoryActionLogic.partitionRestoreToWorldItems(
                        state = inv,
                        items = requestedItems,
                        isSecondLifeGrid = true,
                        allowNoCopyRestoreToWorld = false,
                    )
                }
                val noCopyItems = partition.guardedNoCopyItems.ifEmpty { requestedItems }
                val copyableItems = partition.copyableItems
                val isBulkSelection = requestedItems.size > 1
                val noCopySummary = remember(noCopyItems) {
                    val preview = noCopyItems.take(3).joinToString(", ") { LocaleFormatters.isolateBidi(it.name) }
                    if (noCopyItems.size > 3) "$preview…" else preview
                }
                ThemedDialog(
                    title = stringResource(R.string.world_inventory_restore_no_copy_dialog_title),
                    onDismissRequest = { pendingNoCopyRestoreItems = null },
                    modifier = Modifier.testTag("inventory_no_copy_restore_dialog"),
                    confirmButton = {
                        ThemedButton(
                            enabled = mutationGate.canMutate,
                            onClick = {
                                if (!mutationGate.canMutate) return@ThemedButton
                                pendingNoCopyRestoreItems = null
                                if (requestedItems.size == 1) {
                                    val single = requestedItems.first()
                                    val res = host.session.rezInventoryItemResult(single)
                                    outfitNotice = InventoryActionLogic.formatOutfitActionResult(ctx, res) { ok ->
                                        ok.detail?.takeIf { it.isNotBlank() }
                                            ?: ctx.getString(R.string.world_drop_rezzed_in_world, single.name)
                                    }
                                } else {
                                    var rezzedCount = 0
                                    var lastError: String? = null
                                    for (item in requestedItems) {
                                        when (val res = host.session.rezInventoryItemResult(item)) {
                                            is app.linkpoint.core.model.OutfitActionResult.Success -> rezzedCount++

                                            else -> {
                                                if (lastError == null) {
                                                    lastError = InventoryActionLogic.formatOutfitActionResult(ctx, res) { "" }
                                                }
                                            }
                                        }
                                    }
                                    outfitNotice = if (rezzedCount > 0) {
                                        ctx.getString(
                                            R.string.world_drop_rezzed_in_world,
                                            if (rezzedCount == 1) requestedItems.first().name else "$rezzedCount",
                                        )
                                    } else {
                                        lastError
                                    }
                                }
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_no_copy_restore_rez_instead"),
                        ) {
                            Text(stringResource(R.string.world_inventory_restore_no_copy_rez_instead))
                        }
                    },
                    dismissButton = {
                        ThemedButton(
                            onClick = { pendingNoCopyRestoreItems = null },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_no_copy_restore_cancel"),
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    },
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.SecurityAlert,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = if (isBulkSelection) {
                                pluralStringResource(
                                    R.plurals.world_inventory_restore_no_copy_dialog_body_bulk,
                                    noCopyItems.size,
                                    noCopyItems.size,
                                    noCopySummary,
                                )
                            } else {
                                stringResource(
                                    R.string.world_inventory_restore_no_copy_dialog_body_single,
                                    LocaleFormatters.isolateBidi(noCopyItems.first().name),
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("inventory_no_copy_restore_dialog_body"),
                        )
                        if (copyableItems.isNotEmpty()) {
                            ThemedButton(
                                enabled = mutationGate.canMutate,
                                onClick = {
                                    if (!mutationGate.canMutate) return@ThemedButton
                                    pendingNoCopyRestoreItems = null
                                    runBulkOperation(
                                        bulkVerbRestoring,
                                        bulkPastRestored,
                                        copyableItems.size,
                                        false,
                                    ) { onProgress ->
                                        host.session.restoreInventoryItemsToWorldResult(
                                            items = copyableItems,
                                            onProgress = onProgress,
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_no_copy_restore_copyable_only"),
                            ) {
                                Text(
                                    pluralStringResource(
                                        R.plurals.world_inventory_restore_no_copy_restore_copyable,
                                        copyableItems.size,
                                        copyableItems.size,
                                    ),
                                )
                            }
                        }
                        InventoryMutationGateNotice(gateState = mutationGate)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryBulkMoveDemosDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Move Demos to Trash Confirmation Dialog (never permanently deletes)
            pendingDemoTrashPlan?.takeIf { !it.isEmpty }?.let { plan ->
                val count = plan.totalTrashableCount
                ThemedDialog(
                    title = stringResource(R.string.inventory_demo_trash_dialog_title),
                    onDismissRequest = { pendingDemoTrashPlan = null },
                    modifier = Modifier.testTag("inventory_demo_trash_dialog"),
                    confirmButton = {
                        ThemedButton(
                            enabled = mutationGate.canMutate,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            onClick = {
                                if (!mutationGate.canMutate) return@ThemedButton
                                pendingDemoTrashPlan = null
                                val preDeleteState = host.session.inventory.value
                                val snapshotEntries = buildList {
                                    plan.folderIds.forEach { folderId ->
                                        val folder = preDeleteState.folders[folderId]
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
                                    plan.itemIds.forEach { itemId ->
                                        val item = preDeleteState.findItem(itemId)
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
                                runReversibleBulkOperation(
                                    bulkVerbDeleting,
                                    bulkPastTrashed,
                                    count,
                                    false,
                                    { result ->
                                        val succeeded = snapshotEntries.filter { it.id in result.succeededIds }
                                        if (succeeded.isNotEmpty()) InventoryUndoCommand.Trash(succeeded) else null
                                    },
                                ) { onProgress ->
                                    val result = host.session.trashInventoryTargetsBulkAsync(
                                        folderIds = plan.folderIds,
                                        itemIds = plan.itemIds,
                                        onProgress = onProgress,
                                    )
                                    host.inventoryClipboard.value = InventoryClipboardPolicy.pruneOnBulkDeleted(
                                        preDeleteState = preDeleteState,
                                        clipboard = host.inventoryClipboard.value,
                                        deletedItemIds = plan.itemIds,
                                        deletedFolderIds = plan.folderIds,
                                        failedIds = result.failedIds,
                                    )
                                    result
                                }
                            },
                            modifier = Modifier.testTag("inventory_demo_trash_confirm"),
                        ) { Text(stringResource(R.string.inventory_demo_trash_dialog_confirm)) }
                    },
                    dismissButton = {
                        ThemedButton(
                            onClick = { pendingDemoTrashPlan = null },
                            variant = ThemedButtonVariant.TEXT,
                        ) { Text(stringResource(R.string.action_cancel)) }
                    },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                        Text(pluralStringResource(R.plurals.inventory_demo_trash_dialog_body, count, count))
                        if (plan.skippedWornCount > 0) {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.inventory_demo_trash_dialog_skipped_worn,
                                    plan.skippedWornCount,
                                    plan.skippedWornCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("inventory_demo_trash_skipped_worn"),
                            )
                        }
                        InventoryMutationGateNotice(gateState = mutationGate)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryBulkDeleteToTrashDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Delete to Trash Confirmation Dialog (single confirmation for the whole selection)
            if (confirmBulkDelete && selectedTargets.isNotEmpty() && bulkCaps.canMoveToTrash) {
                val count = selectedTargets.size
                ThemedDialog(
                    title = stringResource(R.string.inventory_bulk_delete_title),
                    onDismissRequest = { confirmBulkDelete = false },
                    modifier = Modifier.testTag("inventory_bulk_delete_dialog"),
                    confirmButton = {
                        ThemedButton(
                            enabled = mutationGate.canMutate,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            onClick = {
                                if (!mutationGate.canMutate) return@ThemedButton
                                confirmBulkDelete = false
                                val folderIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                                val itemIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
                                val preDeleteState = host.session.inventory.value
                                val snapshotEntries = selectedTargets.mapNotNull { target ->
                                    when (target) {
                                        is InventoryTarget.Folder -> target.folder.parentId?.let { parentId ->
                                            InventoryUndoCommand.TrashedEntry(
                                                id = target.folder.id,
                                                isFolder = true,
                                                name = target.folder.name,
                                                previousParentId = parentId,
                                            )
                                        }

                                        is InventoryTarget.Item -> InventoryUndoCommand.TrashedEntry(
                                            id = target.item.id,
                                            isFolder = false,
                                            name = target.item.name,
                                            previousParentId = target.item.parentId,
                                        )
                                    }
                                }
                                runReversibleBulkOperation(
                                    bulkVerbDeleting,
                                    bulkPastTrashed,
                                    count,
                                    true,
                                    { result ->
                                        val succeeded = snapshotEntries.filter { it.id in result.succeededIds }
                                        if (succeeded.isNotEmpty()) InventoryUndoCommand.Trash(succeeded) else null
                                    },
                                ) { onProgress ->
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
                                    result
                                }
                            },
                            modifier = Modifier.testTag("inventory_bulk_delete_confirm"),
                        ) { Text(stringResource(R.string.inventory_bulk_delete_confirm)) }
                    },
                    dismissButton = {
                        ThemedButton(
                            onClick = { confirmBulkDelete = false },
                            variant = ThemedButtonVariant.TEXT,
                        ) { Text(stringResource(R.string.action_cancel)) }
                    },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                        Text(pluralStringResource(R.plurals.inventory_bulk_delete_body, count, count))
                        InventoryMutationGateNotice(gateState = mutationGate)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InventoryBulkPermanentDeleteDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Permanent Delete Confirmation Dialog (single confirmation for the whole selection)
            if (confirmBulkPermanentDelete && selectedTargets.isNotEmpty()) {
                val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
                val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
                val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                    inv.activeWornItemIds(
                        wornWearables = wornWearables,
                        wornAttachmentIds = wornAttachmentIds,
                    )
                }
                val wornBlocker = remember(inv, selectedTargets, activeWornItemIds) {
                    selectedTargets.firstNotNullOfOrNull { target ->
                        wornDeleteBlockerReason(inv, target, activeWornItemIds)
                    }
                }
                if (bulkCaps.canDeletePermanently || wornBlocker != null) {
                    val count = selectedTargets.size
                    ThemedDialog(
                        title = stringResource(R.string.inventory_bulk_permanent_delete_title),
                        onDismissRequest = { confirmBulkPermanentDelete = false },
                        modifier = Modifier.testTag("inventory_bulk_permanent_delete_dialog"),
                        confirmButton = {
                            ThemedButton(
                                enabled = mutationGate.canMutate && bulkCaps.canDeletePermanently && wornBlocker == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                onClick = {
                                    if (!mutationGate.canMutate) return@ThemedButton
                                    confirmBulkPermanentDelete = false
                                    val preDeleteState = host.session.inventory.value
                                    val liveWornIds = host.session.activeWornItemIds(preDeleteState)
                                    val liveBlocker = selectedTargets.firstNotNullOfOrNull { target ->
                                        wornDeleteBlockerReason(preDeleteState, target, liveWornIds)
                                    }
                                    if (liveBlocker != null) {
                                        error = liveBlocker.toLocalizedMessage(ctx)
                                        return@ThemedButton
                                    }
                                    val folderIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                                    val itemIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
                                    runBulkOperation(bulkVerbPurging, bulkPastDeleted, count, true) { onProgress ->
                                        val result = host.session.deleteInventoryTargetsPermanentlyBulkAsync(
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
                                        val removedTagIds = collectBulkDeletedTagIds(
                                            preDeleteState = preDeleteState,
                                            itemIds = itemIds,
                                            folderIds = folderIds,
                                            succeededIds = result.succeededIds,
                                        )
                                        pruneOrphanedInventoryTagsAsync(
                                            host = host,
                                            removedIds = removedTagIds,
                                        )
                                        result
                                    }
                                },
                                modifier = Modifier.testTag("inventory_bulk_permanent_delete_confirm"),
                            ) { Text(stringResource(R.string.inventory_bulk_permanent_delete_confirm)) }
                        },
                        dismissButton = {
                            ThemedButton(
                                onClick = { confirmBulkPermanentDelete = false },
                                variant = ThemedButtonVariant.TEXT,
                            ) { Text(stringResource(R.string.action_cancel)) }
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                            if (wornBlocker != null) {
                                Text(
                                    text = wornBlocker.toLocalizedMessage(),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else {
                                Text(pluralStringResource(R.plurals.inventory_bulk_permanent_delete_body, count, count))
                            }
                            InventoryMutationGateNotice(gateState = mutationGate)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Collects item and folder subtree UUIDs whose tags should be pruned after a bulk permanent
 * delete. Filters strictly by [succeededIds] so pruned descendants of a failed ancestor folder
 * retain their tags while succeeded ancestor folders still prune their full pre-delete subtrees.
 */
internal fun collectBulkDeletedTagIds(
    preDeleteState: InventoryState,
    itemIds: Collection<UUID>,
    folderIds: Collection<UUID>,
    succeededIds: Set<UUID>,
): Set<UUID> = buildSet {
    itemIds.forEach { id ->
        if (id in succeededIds) add(id)
    }
    folderIds.forEach { folderId ->
        if (folderId in succeededIds) {
            addAll(
                collectSubtreeEntryIds(
                    state = preDeleteState,
                    folderId = folderId,
                    includeRootFolder = true,
                ),
            )
        }
    }
}

@Composable
internal fun InventoryUngroupFolderDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Ungroup Folder Confirmation Dialog
            confirmUngroupFolder?.let { ungroupFolder ->
                val parentName = ungroupFolder.parentId
                    ?.let { inv.folders[it]?.name?.takeIf { n -> n.isNotBlank() } }
                    ?: stringResource(R.string.social_info_inventory_fallback)
                val ungroupVerb = stringResource(R.string.inventory_ungroup_folder_verb)
                val ungroupPast = stringResource(R.string.inventory_ungroup_folder_past)
                InventoryUngroupFolderDialog(
                    folderName = ungroupFolder.name,
                    parentName = parentName,
                    mutationGate = mutationGate,
                    onDismiss = { confirmUngroupFolder = null },
                    onConfirm = {
                        if (!mutationGate.canMutate ||
                            host.session.state.value != ConnectionState.CONNECTED ||
                            mutationBusy ||
                            !uiScope.isActive
                        ) {
                            return@InventoryUngroupFolderDialog
                        }
                        confirmUngroupFolder = null
                        val needsFetch = ungroupFolder.id !in host.session.inventory.value.loaded
                        if (needsFetch) {
                            mutationBusy = true
                            error = null
                        }
                        var launched = false
                        try {
                            val _ = uiScope.launch {
                                if (needsFetch) {
                                    try {
                                        host.session.fetchInventoryFolder(ungroupFolder.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(R.string.social_inventory_complete_failed, ungroupVerb),
                                        )
                                        return@launch
                                    } finally {
                                        mutationBusy = false
                                    }
                                }
                                if (host.session.state.value != ConnectionState.CONNECTED) return@launch
                                val refreshed = host.session.inventory.value
                                val directChildCount = refreshed.folders.values.count { it.parentId == ungroupFolder.id } +
                                    refreshed.items[ungroupFolder.id].orEmpty().size
                                if (directChildCount == 0) {
                                    outfitNotice = ctx.getString(
                                        R.string.inventory_ungroup_folder_empty_notice,
                                        LocaleFormatters.isolateBidi(ungroupFolder.name),
                                    )
                                    return@launch
                                }
                                var recordedUndo: InventoryUndoCommand? = null
                                runReversibleBulkOperation(
                                    ungroupVerb,
                                    ungroupPast,
                                    directChildCount,
                                    false,
                                    { recordedUndo },
                                ) { onProgress ->
                                    when (
                                        val outcome = InventoryActionLogic.executeUngroupFolder(
                                            folder = ungroupFolder,
                                            currentState = { host.session.inventory.value },
                                            fetchFolder = { id -> host.session.fetchInventoryFolder(id) },
                                            moveTargetsBulk = { fIds, iIds, destId, progress ->
                                                host.session.moveInventoryTargetsBulkAsync(
                                                    folderIds = fIds,
                                                    itemIds = iIds,
                                                    destinationFolderId = destId,
                                                    onProgress = progress,
                                                )
                                            },
                                            trashFolder = { id -> host.session.trashInventoryFolderAsync(id) },
                                            onProgress = onProgress,
                                            formatError = { err ->
                                                err.toUserFacingError(ctx, logTag = "InventoryUngroupFolder")
                                            },
                                        )
                                    ) {
                                        InventoryActionLogic.UngroupFolderOutcome.Empty -> {
                                            outfitNotice = ctx.getString(
                                                R.string.inventory_ungroup_folder_empty_notice,
                                                LocaleFormatters.isolateBidi(ungroupFolder.name),
                                            )
                                            BulkInventoryResult(succeeded = 0, failed = 0)
                                        }

                                        is InventoryActionLogic.UngroupFolderOutcome.Completed -> {
                                            recordedUndo = outcome.undoCommand
                                            outcome.moveResult
                                        }
                                    }
                                }
                            }
                            launched = true
                        } finally {
                            if (!launched && needsFetch) {
                                mutationBusy = false
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun InventoryBulkCreateFolderDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // New Folder from Selection Dialog
            if (showBulkCreateFolderDialog && selectedTargets.isNotEmpty() && bulkCaps.canCreateFolderFromSelection) {
                val sharedParentId = remember(inv, selectedTargets) {
                    InventoryActionLogic.commonParentFolderIdForSelection(inv, selectedTargets)
                }
                if (sharedParentId != null) {
                    val parentName = inv.folders[sharedParentId]?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.social_info_inventory_fallback)
                    val count = selectedTargets.size
                    InventoryCreateFolderFromSelectionDialog(
                        parentName = parentName,
                        selectedCount = count,
                        folderName = bulkCreateFolderName,
                        onFolderNameChange = { bulkCreateFolderName = it },
                        onDismiss = { showBulkCreateFolderDialog = false },
                        onConfirm = {
                            if (!mutationGate.canMutate) return@InventoryCreateFolderFromSelectionDialog
                            val nameToCreate = bulkCreateFolderName.trim()
                            val targetsSnapshot = selectedTargets
                            showBulkCreateFolderDialog = false
                            var recordedUndo: InventoryUndoCommand? = null
                            runReversibleBulkOperation(
                                bulkVerbMoving,
                                bulkPastMoved,
                                count,
                                true,
                                { recordedUndo },
                            ) { onProgress ->
                                val result = InventoryActionLogic.executeCreateFolderFromSelection(
                                    parentId = sharedParentId,
                                    folderName = nameToCreate,
                                    targets = targetsSnapshot,
                                    createFolder = { pId, name -> host.session.createInventoryFolderAsync(pId, name) },
                                    moveTargetsBulk = { fIds, iIds, destId, progress ->
                                        host.session.moveInventoryTargetsBulkAsync(
                                            folderIds = fIds,
                                            itemIds = iIds,
                                            destinationFolderId = destId,
                                            onProgress = progress,
                                        )
                                    },
                                    trashFolder = { id -> host.session.trashInventoryFolderAsync(id) },
                                    onProgress = onProgress,
                                )
                                recordedUndo = result.undoCommand
                                result.moveResult
                            }
                        },
                        textFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
                        mutationGate = mutationGate,
                    )
                }
            }
        }
    }
}

@Composable
internal fun InventoryBulkMovePickerDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Move Destination Picker Dialog
            if (showBulkMovePicker && selectedTargets.isNotEmpty() && bulkCaps.canMove) {
                val count = selectedTargets.size
                val candidateFolders = remember(inv, selectedTargets) {
                    InventoryActionLogic.eligibleBulkMoveTargets(inv, selectedTargets)
                }
                InventoryDestinationFolderPickerDialog(
                    title = pluralStringResource(R.plurals.inventory_bulk_move_title, count, count),
                    inv = inv,
                    worldInput = host.worldInput,
                    candidateFolders = candidateFolders,
                    currentParentId = null,
                    filterTestTag = "inventory_bulk_move_filter",
                    dialogTestTag = "inventory_bulk_move_dialog",
                    enabled = mutationGate.canMutate,
                    statusNotice = mutationGate.statusMessage(),
                    onSelectFolder = { dest ->
                        if (!mutationGate.canMutate) return@InventoryDestinationFolderPickerDialog
                        showBulkMovePicker = false
                        val folderIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                        val itemIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
                        val snapshotEntries = selectedTargets.mapNotNull { target ->
                            when (target) {
                                is InventoryTarget.Folder ->
                                    target.folder.parentId
                                        ?.takeIf { parentId ->
                                            parentId != dest.id &&
                                                inv.isValidDestinationFolder(
                                                    destinationFolderId = parentId,
                                                    movingFolderId = target.folder.id,
                                                    allowTrash = false,
                                                )
                                        }
                                        ?.let { parentId ->
                                            InventoryUndoCommand.MovedEntry(
                                                id = target.folder.id,
                                                isFolder = true,
                                                name = target.folder.name,
                                                previousParentId = parentId,
                                            )
                                        }

                                is InventoryTarget.Item ->
                                    target.item.parentId
                                        .takeIf { parentId ->
                                            parentId != dest.id &&
                                                inv.isValidDestinationFolder(
                                                    destinationFolderId = parentId,
                                                    allowTrash = false,
                                                )
                                        }
                                        ?.let { parentId ->
                                            InventoryUndoCommand.MovedEntry(
                                                id = target.item.id,
                                                isFolder = false,
                                                name = target.item.name,
                                                previousParentId = parentId,
                                            )
                                        }
                            }
                        }
                        runReversibleBulkOperation(
                            bulkVerbMoving,
                            bulkPastMoved,
                            count,
                            true,
                            { result ->
                                val succeeded = snapshotEntries.filter { it.id in result.succeededIds }
                                if (succeeded.isNotEmpty()) {
                                    InventoryUndoCommand.Move(
                                        entries = succeeded,
                                        destinationFolderId = dest.id,
                                        destinationName = dest.name,
                                    )
                                } else {
                                    null
                                }
                            },
                        ) { onProgress ->
                            host.session.moveInventoryTargetsBulkAsync(
                                folderIds = folderIds,
                                itemIds = itemIds,
                                destinationFolderId = dest.id,
                                onProgress = onProgress,
                            )
                        }
                    },
                    onDismiss = { showBulkMovePicker = false },
                )
            }
        }
    }
}

@Composable
internal fun InventoryBulkSharePickerDialog(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Share Resident Picker Dialog
            if (showBulkSharePicker && selectedTargets.isNotEmpty()) {
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
                val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
                val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
                val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                    inv.activeWornItemIds(
                        wornWearables = wornWearables,
                        wornAttachmentIds = wornAttachmentIds,
                    )
                }
                val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
                    !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
                }
                val canSelectRecipient = remember(rlvaEnabled, rlvaRestrictions) {
                    { recipientId: UUID -> !rlvaEnabled || host.session.rlva.canShare(recipientId) }
                }
                val rlvaShareBlockedLabel = stringResource(R.string.core_notice_rlva_share_restricted)
                val count = selectedTargets.size
                val selectedFolderIds = remember(selectedTargets) {
                    selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                }
                val shareFailedMsg = stringResource(R.string.inventory_share_failed)
                val subtreeLoadFailedMsg = stringResource(R.string.inventory_share_subtree_load_failed)
                var bulkSubtreeLoadInProgress by remember(selectedFolderIds) { mutableStateOf(false) }
                var bulkSubtreeLoadError by remember(selectedFolderIds) { mutableStateOf<String?>(null) }

                LaunchedEffect(selectedFolderIds, bulkCaps.hasUnloadedShareSubtree) {
                    if (selectedFolderIds.isNotEmpty() && bulkCaps.hasUnloadedShareSubtree && bulkSubtreeLoadError == null) {
                        bulkSubtreeLoadInProgress = true
                        try {
                            host.session.fetchInventorySubtreesAsync(selectedFolderIds)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            bulkSubtreeLoadError = e.toUserFacingError(ctx, fallbackMessage = subtreeLoadFailedMsg)
                        } finally {
                            bulkSubtreeLoadInProgress = false
                        }
                    }
                }

                val isVerifyingBulkShare =
                    bulkSubtreeLoadInProgress || (bulkCaps.hasUnloadedShareSubtree && bulkSubtreeLoadError == null)
                val bulkShareBlockedMessage = when {
                    bulkSubtreeLoadError != null -> bulkSubtreeLoadError

                    !bulkCaps.canShare -> InventoryActionLogic.bulkShareValidationError(
                        state = inv,
                        targets = selectedTargets,
                        rlvaAllowsShare = rlvaAllowsShare,
                        activeWornItemIds = activeWornItemIds,
                    )
                        ?.let { ctx.getString(it.messageResId) }
                        ?: shareFailedMsg

                    else -> null
                }

                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = bulkCaps.requiresNoCopyTransferConfirm,
                    host = host,
                    dialogTitleOverride = pluralStringResource(R.plurals.inventory_bulk_share_title, count, count),
                    noCopyNameOverride = pluralStringResource(R.plurals.inventory_bulk_share_nocopy_label, count, count),
                    isVerifyingShare = isVerifyingBulkShare,
                    shareBlockedMessage = bulkShareBlockedMessage,
                    canSelectRecipient = canSelectRecipient,
                    recipientBlockedLabel = rlvaShareBlockedLabel,
                    mutationGate = mutationGate,
                    onDismiss = { showBulkSharePicker = false },
                    onConfirmShare = { recipientId, recipientName ->
                        if (!mutationGate.canMutate) return@ResidentPickerDialog
                        showBulkSharePicker = false
                        val folderIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                        val itemIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
                        runBulkOperation(bulkVerbSharing, bulkPastShared, count, true) { onProgress ->
                            host.session.shareInventoryTargetsBulkAsync(
                                folderIds = folderIds,
                                itemIds = itemIds,
                                recipientId = recipientId,
                                recipientName = recipientName,
                                onProgress = onProgress,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun InventoryBulkPermissionsSheetHost(dialogs: InventoryBulkDialogsContext) {
    with(dialogs) {
        with(uiState) {
            // Bulk Permissions Bottom Sheet
            if (showBulkPermissionsSheet && selectedTargets.isNotEmpty()) {
                val bulkPermResolution = remember(inv, selectedTargets) {
                    InventoryActionLogic.resolveBulkPermissionTargets(inv, selectedTargets)
                }
                val eligibleFolderIds = bulkPermResolution.eligibleFolderIds
                val bulkVerbPermissions = stringResource(R.string.inventory_bulk_verb_permissions)
                val bulkPastPermissions = stringResource(R.string.inventory_bulk_past_permissions)
                val permSubtreeLoadFailedMsg = stringResource(R.string.inventory_bulk_permissions_subtree_load_failed)
                val permUpdateFailedMsg = stringResource(R.string.inventory_bulk_permissions_failed)
                var permSubtreeLoadInProgress by remember(eligibleFolderIds) { mutableStateOf(false) }
                var permSubtreeLoadError by remember(eligibleFolderIds) { mutableStateOf<String?>(null) }
                var permSubtreeRetryNonce by remember(eligibleFolderIds) { mutableIntStateOf(0) }
                var activePermissionsJob by remember { mutableStateOf<Job?>(null) }
                var permissionsCancelledByUser by remember { mutableStateOf(false) }
                val permSubtreePinHolder = remember(eligibleFolderIds) {
                    object {
                        var handle: AutoCloseable? = null
                        var disposed: Boolean = false

                        fun replace(next: AutoCloseable?) {
                            val previous = handle
                            handle = if (disposed) {
                                next?.close()
                                null
                            } else {
                                next
                            }
                            if (previous !== next) {
                                previous?.close()
                            }
                        }

                        fun dispose() {
                            disposed = true
                            handle?.close()
                            handle = null
                        }
                    }
                }

                DisposableEffect(eligibleFolderIds) {
                    onDispose {
                        permSubtreePinHolder.dispose()
                    }
                }

                LaunchedEffect(eligibleFolderIds, bulkPermResolution.hasUnloadedSubtree, permSubtreeRetryNonce) {
                    if (eligibleFolderIds.isNotEmpty() && bulkPermResolution.hasUnloadedSubtree && permSubtreeLoadError == null) {
                        permSubtreeLoadInProgress = true
                        try {
                            val pinHandle = host.session.fetchAndPinInventorySubtreesAsync(eligibleFolderIds)
                            val postFetchResolution = InventoryActionLogic.resolveBulkPermissionTargets(
                                host.session.inventory.value,
                                selectedTargets,
                            )
                            if (postFetchResolution.hasUnloadedSubtree) {
                                pinHandle.close()
                                permSubtreePinHolder.replace(null)
                                permSubtreeLoadError = permSubtreeLoadFailedMsg
                            } else {
                                permSubtreePinHolder.replace(pinHandle)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            permSubtreePinHolder.replace(null)
                            permSubtreeLoadError = e.toUserFacingError(ctx, fallbackMessage = permSubtreeLoadFailedMsg)
                        } finally {
                            permSubtreeLoadInProgress = false
                        }
                    }
                }

                val isLoadingPermSubtrees =
                    permSubtreeLoadInProgress || (bulkPermResolution.hasUnloadedSubtree && permSubtreeLoadError == null)
                val isApplyingPermissions = activePermissionsJob?.isActive == true

                InventoryBulkPermissionsSheet(
                    resolution = bulkPermResolution,
                    loadingSubtrees = isLoadingPermSubtrees,
                    subtreeLoadError = permSubtreeLoadError,
                    applying = isApplyingPermissions,
                    applyProgress = bulkProgress,
                    onRetrySubtreeLoad = {
                        permSubtreeLoadError = null
                        permSubtreeRetryNonce++
                    },
                    onCancelApply = {
                        permissionsCancelledByUser = true
                        activePermissionsJob?.cancel()
                    },
                    onDismiss = {
                        if (!isApplyingPermissions) {
                            showBulkPermissionsSheet = false
                        }
                    },
                    onApply = { request ->
                        launchBulkPermissionsApply(
                            dialogs = dialogs,
                            request = request,
                            isApplyingPermissions = isApplyingPermissions,
                            bulkVerbPermissions = bulkVerbPermissions,
                            bulkPastPermissions = bulkPastPermissions,
                            permUpdateFailedMsg = permUpdateFailedMsg,
                            onSetCancelled = { permissionsCancelledByUser = it },
                            isCancelled = { permissionsCancelledByUser },
                            onSetActiveJob = { activePermissionsJob = it },
                        )
                    },
                    mutationGate = mutationGate,
                )
            }
        }
    }
}

internal fun launchBulkPermissionsApply(
    dialogs: InventoryBulkDialogsContext,
    request: BulkPermissionsApplyRequest,
    isApplyingPermissions: Boolean,
    bulkVerbPermissions: String,
    bulkPastPermissions: String,
    permUpdateFailedMsg: String,
    onSetCancelled: (Boolean) -> Unit,
    isCancelled: () -> Boolean,
    onSetActiveJob: (kotlinx.coroutines.Job?) -> Unit,
) {
    if (isApplyingPermissions || request.itemIds.isEmpty()) return
    with(dialogs) {
        if (host.session.state.value != ConnectionState.CONNECTED || uiState.mutationBusy || !uiScope.isActive) return
        with(uiState) {
            onSetCancelled(false)
            val preApplySelection = selectionState
            val totalCount = request.itemIds.size
            val updatedBeforeCancel = AtomicInteger(0)
            val lastProgressUpdateMs = AtomicLong(0L)
            mutationBusy = true
            bulkActionVerb = bulkVerbPermissions
            bulkProgress = 0 to totalCount
            bulkFailureDetails = emptyList()
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            var launched = false
            try {
                onSetActiveJob(
                    uiScope.launch {
                        try {
                            val result = host.session.updateInventoryPermissionsBulkAsync(
                                itemIds = request.itemIds,
                                nextOwnerMask = request.nextOwnerMask,
                                groupMask = request.groupMask,
                                everyoneMask = request.everyoneMask,
                                groupEditableBits = request.groupEditableBits,
                                everyoneEditableBits = request.everyoneEditableBits,
                                onProgress = { done, total ->
                                    val nowMs = System.currentTimeMillis()
                                    val prevMs = lastProgressUpdateMs.get()
                                    if (done == 0 || done == total || nowMs - prevMs >= 100L) {
                                        lastProgressUpdateMs.set(nowMs)
                                        bulkProgress = done to total
                                    }
                                },
                                onItemUpdated = { _ ->
                                    val _ = updatedBeforeCancel.incrementAndGet()
                                },
                            )
                            showBulkPermissionsSheet = false
                            selectionState = if (result.hasFailures) {
                                InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
                                    selectionState = preApplySelection,
                                    state = host.session.inventory.value,
                                    failedIds = result.failedIds,
                                )
                            } else {
                                selectionState.exitMultiSelect()
                            }
                            if (result.hasFailures) {
                                bulkFailureDetails = InventoryActionLogic.formatBulkFailureDetails(ctx, result)
                                    .filter { it.isNotBlank() }
                                    .distinct()
                            }
                            val summary = InventoryActionLogic.formatBulkActionSummary(
                                actionPastTense = bulkPastPermissions,
                                succeeded = result.succeeded,
                                failed = result.failed,
                            ).asString(ctx)
                            snack.currentSnackbarData?.dismiss()
                            val _ = snack.showSnackbar(
                                message = summary,
                                duration = SnackbarDuration.Short,
                            )
                        } catch (e: CancellationException) {
                            if (isCancelled()) {
                                showBulkPermissionsSheet = false
                                val updatedCount = updatedBeforeCancel.get()
                                val cancelMsg = if (updatedCount > 0) {
                                    ctx.resources.getQuantityString(
                                        R.plurals.inventory_bulk_permissions_cancelled,
                                        updatedCount,
                                        updatedCount,
                                        totalCount,
                                    )
                                } else {
                                    ctx.getString(R.string.inventory_bulk_permissions_cancelled_zero)
                                }
                                uiScope.launch {
                                    snack.currentSnackbarData?.dismiss()
                                    val _ = snack.showSnackbar(
                                        message = cancelMsg,
                                        duration = SnackbarDuration.Short,
                                    )
                                }
                            }
                            throw e
                        } catch (e: Exception) {
                            showBulkPermissionsSheet = false
                            val msg = e.toUserFacingError(ctx, fallbackMessage = permUpdateFailedMsg)
                            error = msg
                            snack.currentSnackbarData?.dismiss()
                            val _ = snack.showSnackbar(
                                message = msg,
                                duration = SnackbarDuration.Short,
                            )
                        } finally {
                            onSetActiveJob(null)
                            onSetCancelled(false)
                            bulkProgress = null
                            bulkActionVerb = null
                            mutationBusy = false
                        }
                    },
                )
                launched = true
            } finally {
                if (!launched) {
                    onSetActiveJob(null)
                    onSetCancelled(false)
                    bulkProgress = null
                    bulkActionVerb = null
                    mutationBusy = false
                }
            }
        }
    }
}
