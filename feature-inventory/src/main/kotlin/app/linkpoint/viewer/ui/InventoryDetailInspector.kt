package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@StringRes
fun inventoryDetailPrimaryActionLabelRes(
    decision: InventoryPrimaryTapDecision,
): Int? = when (decision) {
    InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> ViewerResourceBridge.stringResByName("notecard_action_teleport", "Teleport")
    InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> ViewerResourceBridge.stringResByName("social_info_read", "Read")
    InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW -> ViewerResourceBridge.stringResByName("notecard_action_preview", "Preview")
    InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR -> ViewerResourceBridge.stringResByName("social_info_edit", "Edit")
    InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR -> ViewerResourceBridge.stringResByName("social_info_edit", "Edit")
    InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW -> ViewerResourceBridge.stringResByName("media_action_play", "Play")
    InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW -> ViewerResourceBridge.stringResByName("notecard_action_preview", "Preview")
    InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER -> ViewerResourceBridge.stringResByName("notecard_action_open", "Open")
    InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> null
}

@Composable
fun InventoryDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isOutfitMutationBusy = InventoryActionLogic.isOutfitMutationBusy(
        isSessionOutfitMutationBusy = isSessionOutfitMutationBusy,
        activeOutfitOperationFolderId = activeOutfitOperationFolderId,
    )
    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canRez()
    }
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
    }
    val isSecondLifeGrid = gridCapabilityProfile.platform != GridPlatform.OPENSIM &&
        gridCapabilityProfile.platform != GridPlatform.LOCAL
    val itemActionController = rememberInventoryItemActionController(host)
    val scope = rememberCoroutineScope()

    LaunchedEffect(inv) {
        if (inv.rootId != null || inv.folders.isNotEmpty()) {
            selectionState.pruneStaleInventory(inv)
        }
    }

    val selectedId = selectionState.selectedInventoryItemId
    val selectedItem = remember(inv, selectedId) {
        selectedId?.let { inv.findItem(it) }
    }

    var isRenaming by remember(selectedId) { mutableStateOf(false) }
    var renameDraft by remember(selectedId) { mutableStateOf("") }
    var isRenameBusy by remember(selectedId) { mutableStateOf(false) }
    var isTrashBusy by remember(selectedId) { mutableStateOf(false) }
    var isUndoBusy by remember { mutableStateOf(false) }
    val isActionBusy = isRenameBusy || isTrashBusy || isUndoBusy

    LaunchedEffect(inventoryLocked) {
        if (inventoryLocked) {
            isRenaming = false
            renameDraft = ""
            actionCoordinator.dismissConfirmation()
        }
    }

    fun dispatchUndo(
        expectedCommand: InventoryUndoCommand,
        reselectItemId: UUID? = null,
        restoredSuccessMessage: String? = null,
    ) {
        if (isActionBusy) return
        isUndoBusy = true
        actionCoordinator.scope.launch {
            try {
                when (val outcome = itemActionController.undoLastMutation(expectedCommand = expectedCommand)) {
                    is InventoryUndoOutcome.Applied -> {
                        val didRestoreItem = reselectItemId != null &&
                            outcome.command is InventoryUndoCommand.Trash &&
                            host.session.inventory.value.findItem(reselectItemId) != null
                        if (didRestoreItem) {
                            selectionState.selectInventoryItemId(reselectItemId)
                        }
                        val actionLabel = when (outcome.command) {
                            is InventoryUndoCommand.Rename -> ctx.getString(ViewerResourceBridge.stringResByName("inventory_undo_action_rename", "rename"))
                            is InventoryUndoCommand.Move -> ctx.getString(ViewerResourceBridge.stringResByName("inventory_undo_action_move", "move"))
                            is InventoryUndoCommand.Trash -> ctx.getString(ViewerResourceBridge.stringResByName("inventory_undo_action_trash", "move to Trash"))
                            is InventoryUndoCommand.Batch -> ctx.getString(ViewerResourceBridge.stringResByName("inventory_undo_action_triage", "triage"))
                        }
                        val message = if (
                            restoredSuccessMessage != null &&
                            outcome.failedCount == 0 &&
                            outcome.skippedMissingCount == 0
                        ) {
                            restoredSuccessMessage
                        } else {
                            formatUndoAppliedMessage(ctx, outcome, actionLabel)
                        }
                        actionCoordinator.showStatus(
                            message = message,
                            tone = DetailInspectorStatusTone.SUCCESS,
                            clearOnNullSelection = false,
                            preserveAcrossNextSelectionChange = didRestoreItem,
                        )
                    }

                    is InventoryUndoOutcome.StaleTarget -> {
                        actionCoordinator.showStatus(
                            message = ctx.getString(ViewerResourceBridge.stringResByName("inventory_undo_target_missing", "Cannot undo: item or folder no longer exists.")),
                            tone = DetailInspectorStatusTone.INFO,
                            clearOnNullSelection = false,
                        )
                    }

                    is InventoryUndoOutcome.Failed -> {
                        val feedback = resolveUndoFailureFeedback(ctx, outcome)
                        actionCoordinator.showError(
                            message = feedback.message,
                            clearOnNullSelection = false,
                        )
                    }

                    InventoryUndoOutcome.NothingToApply -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionCoordinator.showError(
                    e.toUserFacingError(
                        ctx,
                        fallbackMessage = ctx.getString(ViewerResourceBridge.stringResByName("social_inventory_action_failed", "Could not %1\$s"), "undo"),
                    ),
                    clearOnNullSelection = false,
                )
            } finally {
                isUndoBusy = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_inventory"),
    ) {
        if (inventoryLocked) {
            RlvaLockedScreenPlaceholder(
                title = stringResource(ViewerResourceBridge.stringResByName("more_inventory_label", "Inventory")),
                message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
                onEmergencyClear = { host.session.clearRlvaRestrictions() },
                onDisableRlva = { host.setRlvaEnabled(false) },
                modifier = Modifier.testTag("detail_inventory_rlva_locked"),
            )
            return@Column
        }
        if (selectionState.isDetailHydrating || (selectedId != null && selectedItem == null)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (selectedItem == null) {
            val totalItems = remember(inv) { inv.items.values.sumOf { it.size } }
            val wornCount = remember(wornWearables, wornAttachmentIds) {
                wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
            }
            DetailEmptySummaryCard(
                message = stringResource(FeatureInventoryR.string.split_detail_empty_inventory),
                metrics = listOf(
                    stringResource(FeatureInventoryR.string.split_detail_label_folders) to LocaleFormatters.formatInteger(inv.folders.size),
                    stringResource(ViewerResourceBridge.stringResByName("split_detail_label_items", "Items")) to LocaleFormatters.formatInteger(totalItems),
                    stringResource(FeatureInventoryR.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                ),
            )
            return@Column
        }

        val resolved = remember(inv, selectedItem) { inv.resolveItem(selectedItem) }
        val eligibility = remember(
            inv,
            selectedItem,
            wornWearables,
            wornAttachmentIds,
            isConnected,
            isActionBusy,
            isOutfitMutationBusy,
            inventoryLocked,
            rlvaAllowsRez,
            rlvaAllowsShare,
            isSecondLifeGrid,
            host.session.allowNoCopyRezRestoreToWorld,
        ) {
            itemActionController.evaluate(
                item = selectedItem,
                isBusy = isActionBusy,
                state = inv,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                isConnected = isConnected,
                isOutfitMutationBusy = isOutfitMutationBusy,
                isInventoryLockedByRlva = inventoryLocked,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsShare = rlvaAllowsShare,
                isSecondLifeGrid = isSecondLifeGrid,
                allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
            )
        }
        val primaryTapDecision = remember(inv, selectedItem) {
            InventoryActionLogic.primaryTapDecision(inv, selectedItem)
        }
        val primaryOpenActionLabelRes = remember(primaryTapDecision) {
            inventoryDetailPrimaryActionLabelRes(primaryTapDecision)
        }
        val knownNames = rememberResolvedAgentNames(host, resolved.creatorId)
        val creatorName = knownNames.resolveAgentName(resolved.creatorId, uuidFallback = true)
        val acquiredText = remember(resolved.creationDate) {
            if (resolved.creationDate > 0) {
                LocaleFormatters.formatLocalizedDateTime(resolved.creationDate.toLong() * 1000L)
            } else {
                "—"
            }
        }
        val permLabels = buildList {
            if (resolved.canModify) add(stringResource(ViewerResourceBridge.stringResByName("inventory_properties_perm_modify", "Modify")))
            if (resolved.canCopy) add(stringResource(ViewerResourceBridge.stringResByName("inventory_properties_perm_copy", "Copy")))
            if (resolved.canTransfer) add(stringResource(ViewerResourceBridge.stringResByName("inventory_properties_perm_transfer", "Transfer")))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = resolved.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_inventory_item_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_type", "Type")),
                        value = InventoryActionLogic.assetTypeLabel(resolved.assetType, ctx),
                    )
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("inventory_properties_creator", "Creator")),
                        value = creatorName,
                    )
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("inventory_properties_acquired", "Acquired")),
                        value = acquiredText,
                    )
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("inventory_properties_owner_perms", "Your Permissions")),
                        value = permLabels.joinToString(", ").ifBlank { "—" },
                    )
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("inventory_properties_description", "Description")),
                        value = resolved.description.ifBlank { "—" },
                    )
                }
            }

            if (isRenaming && eligibility.isRenameEligible) {
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it },
                            label = { Text(stringResource(FeatureInventoryR.string.split_detail_rename_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("detail_inventory_rename_input"),
                        )
                        ThemedFlowActionRow(
                            horizontalSpacing = densityTokens.listSpacing,
                            verticalSpacing = densityTokens.listSpacing,
                        ) {
                            ThemedButton(
                                onClick = {
                                    val trimmed = renameDraft.trim()
                                    if (trimmed.isNotEmpty() && eligibility.canRename) {
                                        isRenameBusy = true
                                        val itemToRename = selectedItem
                                        val originalName = itemToRename.name
                                        scope.launch {
                                            try {
                                                when (val renameResult = itemActionController.renameItem(itemToRename, trimmed)) {
                                                    is InventoryItemRenameResult.Renamed -> {
                                                        isRenaming = false
                                                        val noticeMessage = ctx.getString(
                                                            FeatureInventoryR.string.split_detail_inventory_renamed_notice,
                                                            LocaleFormatters.isolateBidi(renameResult.newName),
                                                        )
                                                        val undoCommand = renameResult.undoCommand
                                                        if (undoCommand != null) {
                                                            actionCoordinator.showUndo(
                                                                message = noticeMessage,
                                                                undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo")),
                                                                clearOnNullSelection = false,
                                                            ) {
                                                                dispatchUndo(expectedCommand = undoCommand)
                                                            }
                                                        } else {
                                                            actionCoordinator.showStatus(
                                                                message = noticeMessage,
                                                                tone = DetailInspectorStatusTone.SUCCESS,
                                                            )
                                                        }
                                                    }

                                                    is InventoryItemRenameResult.Blocked -> {
                                                        actionCoordinator.showError(renameResult.reason)
                                                    }
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                actionCoordinator.showError(
                                                    e.toUserFacingError(
                                                        ctx,
                                                        fallbackMessage = ctx.getString(
                                                            FeatureInventoryR.string.split_detail_inventory_rename_failed,
                                                            LocaleFormatters.isolateBidi(originalName),
                                                        ),
                                                    ),
                                                )
                                            } finally {
                                                isRenameBusy = false
                                            }
                                        }
                                    }
                                },
                                enabled = eligibility.canRename && renameDraft.isNotBlank(),
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_inventory_rename_save"),
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("outfits_save_in_place", "Save")))
                            }
                            ThemedButton(
                                onClick = { isRenaming = false },
                                enabled = !isRenameBusy,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                            }
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (primaryOpenActionLabelRes != null) {
                    ThemedButton(
                        onClick = {
                            if (!isActionBusy && eligibility.capabilities.canUseItemActions) {
                                selectionState.requestOpenInventoryItem(selectedItem.id)
                            }
                        },
                        enabled = !isActionBusy && eligibility.capabilities.canUseItemActions,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_inventory_action_open"),
                    ) {
                        Text(stringResource(primaryOpenActionLabelRes))
                    }
                }
                ThemedButton(
                    onClick = {
                        if (eligibility.canWear) {
                            val itemName = LocaleFormatters.isolateBidi(resolved.name.ifBlank { selectedItem.name })
                            val result = itemActionController.wearItem(selectedItem, replace = false, isBusy = isActionBusy)
                            val outcome = InventoryActionLogic.formatOutfitActionOutcome(
                                context = ctx,
                                result = result,
                                fallbackErrorMessage = ctx.getString(
                                    FeatureInventoryR.string.split_detail_inventory_wear_failed,
                                    itemName,
                                ),
                            ) { ok ->
                                ok.detail?.takeIf { it.isNotBlank() }
                                    ?: ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_wearing", "Wearing %1\$s"), itemName)
                            }
                            actionCoordinator.showOutcome(
                                message = outcome.message,
                                isError = outcome.isError,
                            )
                        }
                    },
                    enabled = eligibility.canWear,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_wear"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.bom_wardrobe_action_wear))
                }
                ThemedButton(
                    onClick = {
                        if (eligibility.canRez) {
                            val itemName = LocaleFormatters.isolateBidi(resolved.name.ifBlank { selectedItem.name })
                            val result = itemActionController.rezItem(selectedItem, isBusy = isActionBusy)
                            val outcome = InventoryActionLogic.formatOutfitActionOutcome(
                                context = ctx,
                                result = result,
                                fallbackErrorMessage = ctx.getString(
                                    FeatureInventoryR.string.split_detail_inventory_rez_failed,
                                    itemName,
                                ),
                            ) { ok ->
                                ok.detail?.takeIf { it.isNotBlank() }
                                    ?: ctx.getString(FeatureInventoryR.string.split_detail_inventory_rezzed_notice, itemName)
                            }
                            actionCoordinator.showOutcome(
                                message = outcome.message,
                                isError = outcome.isError,
                            )
                        }
                    },
                    enabled = eligibility.canRez,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_rez"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.split_detail_action_rez))
                }
                ThemedButton(
                    onClick = {
                        if (eligibility.canRename) {
                            renameDraft = selectedItem.name
                            isRenaming = true
                        }
                    },
                    enabled = eligibility.canRename,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_rename"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("outfits_action_rename", "Rename")))
                }
                ThemedButton(
                    onClick = {
                        if (eligibility.canTrash) {
                            val itemToTrash = selectedItem
                            val itemName = LocaleFormatters.isolateBidi(
                                resolved.name.ifBlank { itemToTrash.name },
                            )
                            actionCoordinator.requestConfirmation(
                                DetailInspectorConfirmation(
                                    title = ctx.getString(ViewerResourceBridge.stringResByName("inventory_bulk_delete_title", "Move to Trash?")),
                                    message = ctx.getString(
                                        FeatureInventoryR.string.split_detail_inventory_trash_confirm_body,
                                        itemName,
                                    ),
                                    confirmLabel = ctx.getString(ViewerResourceBridge.stringResByName("inventory_bulk_delete_confirm", "Move to Trash")),
                                    onConfirm = {
                                        if (isTrashBusy) return@DetailInspectorConfirmation
                                        isTrashBusy = true
                                        actionCoordinator.scope.launch {
                                            try {
                                                when (val trashResult = itemActionController.trashItem(itemToTrash)) {
                                                    is InventoryItemTrashResult.Trashed -> {
                                                        selectionState.selectInventoryItemId(null)
                                                        actionCoordinator.showUndo(
                                                            message = ctx.getString(
                                                                FeatureInventoryR.string.split_detail_inventory_trashed_notice,
                                                                itemName,
                                                            ),
                                                            undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo")),
                                                            clearOnNullSelection = false,
                                                        ) {
                                                            dispatchUndo(
                                                                expectedCommand = trashResult.undoCommand,
                                                                reselectItemId = trashResult.itemId,
                                                                restoredSuccessMessage = ctx.getString(
                                                                    ViewerResourceBridge.stringResByName("split_detail_inventory_restored_notice", "Restored \\\"%1\$s\\\""),
                                                                    itemName,
                                                                ),
                                                            )
                                                        }
                                                    }

                                                    is InventoryItemTrashResult.Blocked -> {
                                                        actionCoordinator.showError(trashResult.reason)
                                                    }
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                actionCoordinator.showError(
                                                    e.toUserFacingError(
                                                        ctx,
                                                        fallbackMessage = ctx.getString(
                                                            ViewerResourceBridge.stringResByName("split_detail_inventory_trash_failed", "Could not move \\\"%1\$s\\\" to Trash"),
                                                            itemName,
                                                        ),
                                                    ),
                                                )
                                            } finally {
                                                isTrashBusy = false
                                            }
                                        }
                                    },
                                ),
                            )
                        }
                    },
                    enabled = eligibility.canTrash,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inventory_action_trash"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("inventory_bulk_delete_confirm", "Move to Trash")), color = cs.error)
                }
            }
        }
    }
}
