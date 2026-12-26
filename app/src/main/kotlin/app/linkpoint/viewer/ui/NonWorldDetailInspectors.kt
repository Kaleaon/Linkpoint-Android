package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
private fun DetailMetadataRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(0.38f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.weight(0.62f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailHydratingSkeleton(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SkeletonDetail(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DetailEmptySummaryCard(
    message: String,
    metrics: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("detail_inspector_empty"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                if (metrics.isNotEmpty()) {
                    ThemedHorizontalDivider()
                    metrics.forEach { (label, value) ->
                        DetailMetadataRow(label = label, value = value)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val chat by host.session.chat.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val thread = selectionState.selectedChatThread
    val draftKey = remember(thread) { thread.draftStorageKey() }
    var replyDraft by rememberSaveable(draftKey) { mutableStateOf("") }

    val threadTitle = when (thread) {
        ChatDetailSelection.Local -> stringResource(R.string.inbound_share_dest_local_chat)
        is ChatDetailSelection.Im -> thread.peerName.ifBlank { "—" }
        is ChatDetailSelection.Conference -> thread.name.ifBlank { "—" }
        is ChatDetailSelection.Group -> thread.groupName.ifBlank { "—" }
    }

    val recentMessages = remember(chat, thread) {
        chat.filter { entry ->
            when (thread) {
                ChatDetailSelection.Local -> entry.kind == ChatKind.LOCAL || entry.kind == ChatKind.OBJECT_IM
                is ChatDetailSelection.Im -> entry.kind == ChatKind.IM && entry.sessionId == thread.peerId
                is ChatDetailSelection.Conference -> entry.kind == ChatKind.IM && entry.sessionId == thread.sessionId
                is ChatDetailSelection.Group -> entry.kind == ChatKind.IM && entry.sessionId == thread.groupId
            }
        }.takeLast(8)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_chat"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = threadTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_chat_thread_title"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_share_tab_nearby),
                        value = LocaleFormatters.formatInteger(nearby.size),
                    )
                }
            }
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    if (recentMessages.isEmpty()) {
                        Text(
                            text = stringResource(R.string.split_detail_chat_no_messages),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        recentMessages.forEach { msg ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                            ) {
                                Text(
                                    text = msg.fromName.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = msg.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalShellOverlayInsets.current.calculateBottomPadding()),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedTextField(
                value = replyDraft,
                onValueChange = { replyDraft = it },
                accessibilityLabel = stringResource(R.string.split_detail_chat_reply_hint),
                placeholder = { Text(stringResource(R.string.split_detail_chat_reply_hint)) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("detail_chat_reply_input"),
            )
            ThemedButton(
                onClick = {
                    val text = replyDraft.trim()
                    if (text.isNotEmpty() && isConnected) {
                        when (thread) {
                            ChatDetailSelection.Local -> host.session.sendChat(text)

                            is ChatDetailSelection.Im -> host.session.sendInstantMessage(
                                toId = thread.peerId,
                                text = text,
                                peerName = thread.peerName,
                            )

                            is ChatDetailSelection.Conference -> host.session.sendConferenceChat(
                                conferenceSessionId = thread.sessionId,
                                text = text,
                            )

                            is ChatDetailSelection.Group -> host.session.sendGroupChat(
                                groupId = thread.groupId,
                                text = text,
                            )
                        }
                        replyDraft = ""
                    }
                },
                enabled = isConnected && replyDraft.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_chat_reply_send"),
            ) {
                Text(stringResource(R.string.quick_reply_send))
            }
        }
    }
}

@StringRes
internal fun inventoryDetailPrimaryActionLabelRes(
    decision: InventoryPrimaryTapDecision,
): Int? = when (decision) {
    InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> R.string.notecard_action_teleport
    InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> R.string.social_info_read
    InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW -> R.string.notecard_action_preview
    InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR -> R.string.social_info_edit
    InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW -> R.string.media_action_play
    InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW -> R.string.notecard_action_preview
    InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER -> R.string.notecard_action_open
    InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> null
}

@Composable
internal fun InventoryDetailInspector(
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
                            is InventoryUndoCommand.Rename -> ctx.getString(R.string.inventory_undo_action_rename)
                            is InventoryUndoCommand.Move -> ctx.getString(R.string.inventory_undo_action_move)
                            is InventoryUndoCommand.Trash -> ctx.getString(R.string.inventory_undo_action_trash)
                            is InventoryUndoCommand.Batch -> ctx.getString(R.string.inventory_undo_action_triage)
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
                            message = ctx.getString(R.string.inventory_undo_target_missing),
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
                        fallbackMessage = ctx.getString(R.string.social_inventory_action_failed, "undo"),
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
                title = stringResource(R.string.more_inventory_label),
                message = stringResource(R.string.world_rlva_inventory_locked_message),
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
                message = stringResource(R.string.split_detail_empty_inventory),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_folders) to LocaleFormatters.formatInteger(inv.folders.size),
                    stringResource(R.string.split_detail_label_items) to LocaleFormatters.formatInteger(totalItems),
                    stringResource(R.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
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
        val creatorName = remember(resolved.creatorId) {
            if (resolved.creatorId == UUID(0L, 0L)) "—" else host.session.knownName(resolved.creatorId) ?: resolved.creatorId.toString()
        }
        val acquiredText = remember(resolved.creationDate) {
            if (resolved.creationDate > 0) {
                LocaleFormatters.formatLocalizedDateTime(resolved.creationDate.toLong() * 1000L)
            } else {
                "—"
            }
        }
        val permLabels = buildList {
            if (resolved.canModify) add(stringResource(R.string.inventory_properties_perm_modify))
            if (resolved.canCopy) add(stringResource(R.string.inventory_properties_perm_copy))
            if (resolved.canTransfer) add(stringResource(R.string.inventory_properties_perm_transfer))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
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
                        label = stringResource(R.string.split_detail_label_type),
                        value = InventoryActionLogic.assetTypeLabel(resolved.assetType, ctx),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_creator),
                        value = creatorName,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_acquired),
                        value = acquiredText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner_perms),
                        value = permLabels.joinToString(", ").ifBlank { "—" },
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_description),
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
                            label = { Text(stringResource(R.string.split_detail_rename_label)) },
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
                                                            R.string.split_detail_inventory_renamed_notice,
                                                            LocaleFormatters.isolateBidi(renameResult.newName),
                                                        )
                                                        val undoCommand = renameResult.undoCommand
                                                        if (undoCommand != null) {
                                                            actionCoordinator.showUndo(
                                                                message = noticeMessage,
                                                                undoLabel = ctx.getString(R.string.shell_undo_action),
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
                                                            R.string.split_detail_inventory_rename_failed,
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
                                Text(stringResource(R.string.outfits_save_in_place))
                            }
                            ThemedButton(
                                onClick = { isRenaming = false },
                                enabled = !isRenameBusy,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_cancel))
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
                                    R.string.split_detail_inventory_wear_failed,
                                    itemName,
                                ),
                            ) { ok ->
                                ok.detail?.takeIf { it.isNotBlank() }
                                    ?: ctx.getString(R.string.outfits_item_wearing, itemName)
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
                    Text(stringResource(R.string.bom_wardrobe_action_wear))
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
                                    R.string.split_detail_inventory_rez_failed,
                                    itemName,
                                ),
                            ) { ok ->
                                ok.detail?.takeIf { it.isNotBlank() }
                                    ?: ctx.getString(R.string.split_detail_inventory_rezzed_notice, itemName)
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
                    Text(stringResource(R.string.split_detail_action_rez))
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
                    Text(stringResource(R.string.outfits_action_rename))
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
                                    title = ctx.getString(R.string.inventory_bulk_delete_title),
                                    message = ctx.getString(
                                        R.string.split_detail_inventory_trash_confirm_body,
                                        itemName,
                                    ),
                                    confirmLabel = ctx.getString(R.string.inventory_bulk_delete_confirm),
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
                                                                R.string.split_detail_inventory_trashed_notice,
                                                                itemName,
                                                            ),
                                                            undoLabel = ctx.getString(R.string.shell_undo_action),
                                                            clearOnNullSelection = false,
                                                        ) {
                                                            dispatchUndo(
                                                                expectedCommand = trashResult.undoCommand,
                                                                reselectItemId = trashResult.itemId,
                                                                restoredSuccessMessage = ctx.getString(
                                                                    R.string.split_detail_inventory_restored_notice,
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
                                                            R.string.split_detail_inventory_trash_failed,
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
                    Text(stringResource(R.string.inventory_bulk_delete_confirm), color = cs.error)
                }
            }
        }
    }
}

@Composable
internal fun OutfitsDetailInspector(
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
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    var isLocalOutfitActionBusy by remember { mutableStateOf(false) }
    val isConnected = connState == ConnectionState.CONNECTED
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy || isLocalOutfitActionBusy,
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(inv) {
        if (inv.rootId != null || inv.folders.isNotEmpty()) {
            selectionState.pruneStaleInventory(inv)
        }
    }

    val folderId = selectionState.selectedOutfitFolderId
    val folder = remember(inv, folderId) { folderId?.let { inv.folders[it] } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_outfits"),
    ) {
        if (selectionState.isDetailHydrating || (folderId != null && folder == null)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (folder == null) {
            val wornCount = remember(wornWearables, wornAttachmentIds) {
                wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
            }
            val myOutfitsId = host.session.myOutfitsFolderId()
            val savedCount = remember(inv, myOutfitsId) {
                myOutfitsId?.let { inv.children(it).size } ?: 0
            }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_outfits),
                metrics = listOf(
                    stringResource(R.string.tab_outfits) to LocaleFormatters.formatInteger(savedCount),
                    stringResource(R.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                ),
            )
            return@Column
        }

        val items = remember(inv, folder.id) {
            inv.items[folder.id].orEmpty().filter { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
        }
        if (isConnected && folder.id !in inv.loaded && items.isEmpty()) {
            DetailHydratingSkeleton()
            return@Column
        }
        val isPinned = folder.id in pinnedIds
        val tags = outfitTagsByFolder[folder.id].orEmpty()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = folder.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_outfit_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_items),
                        value = LocaleFormatters.formatInteger(items.size),
                    )
                    if (tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            tags.forEach { tag ->
                                ThemedStatusBadge(
                                    label = tag.formatted,
                                    tone = StatusBadgeTone.PRIMARY,
                                )
                            }
                        }
                    }
                    if (items.isNotEmpty()) {
                        ThemedHorizontalDivider()
                        items.take(8).forEach { entry ->
                            val resolved = inv.resolveItem(entry)
                            Text(
                                text = resolved.name.ifBlank { entry.name.ifBlank { "—" } },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitWearAction(folder.name, replace = true) {
                                    val res = host.session.wearOutfitFolderResult(folder.id, replace = true)
                                    if (res.isSuccess) {
                                        host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                    }
                                    res
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_wear"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_wear))
                }
                ThemedButton(
                    onClick = {
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitWearAction(folder.name, replace = false) {
                                    val res = host.session.wearOutfitFolderResult(folder.id, replace = false)
                                    if (res.isSuccess) {
                                        host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                    }
                                    res
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_add"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_add))
                }
                ThemedButton(
                    onClick = { val _ = host.togglePinnedOutfit(folder.id) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_pin"),
                ) {
                    Text(
                        stringResource(
                            if (isPinned) R.string.split_detail_action_unpin else R.string.split_detail_action_pin,
                        ),
                    )
                }
                ThemedButton(
                    onClick = {
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitRemoveAction(
                                    folderName = folder.name,
                                    fallbackSuccess = ctx.getString(
                                        R.string.outfits_remove_folder_success_fallback,
                                        folder.name,
                                    ),
                                    fallbackError = ctx.getString(
                                        R.string.outfits_remove_folder_failed_fallback,
                                        folder.name,
                                    ),
                                ) {
                                    host.session.removeOutfitFolderResult(folder.id)
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_remove"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_remove))
                }
            }
        }
    }
}

@Composable
internal fun ObjectsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val sceneRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED

    LaunchedEffect(sceneRevision) {
        selectionState.pruneStaleObject(host.session.scene)
    }

    val selected = selectionState.selectedObjectSnapshot

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_objects"),
    ) {
        if (selectionState.isDetailHydrating || (selectionState.selectedObjectLocalId != null && selected == null)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (selected == null) {
            val objectCount = remember(sceneRevision) { host.session.scene.size }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_objects),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_nearby_objects) to LocaleFormatters.formatInteger(objectCount),
                    stringResource(R.string.tab_parcel) to (parcel?.name?.ifBlank { "—" } ?: "—"),
                ),
            )
            return@Column
        }

        val selectedFullId = selected.fullId
        val selectedSceneObj = remember(sceneRevision, selected.localId, selectedFullId) {
            host.session.scene.get(selected.localId)?.takeIf { matchesObjectInspectorIdentity(selectedFullId, it.fullId) }
        }
        val selectedCircuit = remember(host.session, selected) { host.session.currentCircuit }
        val selectedAccount = remember(host.session, selected) { host.session.selfId }
        val selectedRegion = remember(host.session, selected) { region }
        fun isCurrentSelection(): Boolean = host.session.state.value == ConnectionState.CONNECTED &&
            selectedCircuit != null && host.session.currentCircuit === selectedCircuit &&
            selectedAccount != null && host.session.selfId == selectedAccount && host.session.region.value == selectedRegion &&
            matchesObjectInspectorIdentity(selectedFullId, host.session.scene.get(selected.localId)?.fullId)
        val canAct = isConnected && isCurrentSelection()
        val targetFullId = selectedFullId?.takeIf { canAct }
        val liveProps by remember(host.session, targetFullId) {
            host.session.objectProperties.map { map -> targetFullId?.let { map[it] } }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = targetFullId?.let { host.session.objectProperties.value[it] })
        val ownerId = (liveProps?.ownerId ?: selectedSceneObj?.ownerId?.takeIf { canAct } ?: selected.ownerId)
            ?.takeUnless { it == Messages.NULL_UUID }
        val creatorId = liveProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }

        val nameIds = if (canAct) listOfNotNull(targetFullId, ownerId, creatorId) else emptyList()
        val knownNames by remember(host.session, nameIds) {
            host.session.knownNames.map { names -> names.filterKeys { it in nameIds } }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = host.session.knownNames.value.filterKeys { it in nameIds })

        var fetchedCostData by remember(selected.localId, targetFullId, selectedAccount, selectedCircuit, selectedRegion, canAct) {
            mutableStateOf<ObjectCostData?>(null)
        }

        LaunchedEffect(ownerId, creatorId, selectedCircuit, canAct) {
            if (!isCurrentSelection()) return@LaunchedEffect
            if (ownerId != null && knownNames[ownerId].isNullOrBlank()) {
                host.session.requestAgentName(ownerId)
            }
            if (creatorId != null && knownNames[creatorId].isNullOrBlank()) {
                host.session.requestAgentName(creatorId)
            }
        }

        LaunchedEffect(selected.localId, targetFullId, selectedCircuit, canAct) {
            val fullId = targetFullId ?: return@LaunchedEffect
            if (!isCurrentSelection() || selected.isAvatar || selectedSceneObj?.costData != null) {
                return@LaunchedEffect
            }
            val result = try {
                host.session.requestObjectCostResult(fullId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (result is CapabilityResourceResult.Available && isCurrentSelection()) {
                fetchedCostData = result.data
            }
        }

        val displayName = liveProps?.name?.takeIf { it.isNotBlank() }
            ?: targetFullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: selected.name.takeIf { it.isNotBlank() }
            ?: "—"
        val ownerName = ownerId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: selected.ownerName?.takeIf { it.isNotBlank() }
            ?: "—"
        val creatorName = creatorId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: selected.creatorName?.takeIf { it.isNotBlank() }
            ?: "—"
        val description = liveProps?.description?.takeIf { it.isNotBlank() }
            ?: selected.description?.takeIf { it.isNotBlank() }
            ?: "—"
        val liveLandImpact = selectedSceneObj?.costData?.landImpact?.takeIf { canAct && it > 0 }
            ?: fetchedCostData?.landImpact?.takeIf { it > 0 }
        val primOrLandImpact = liveLandImpact ?: selected.landImpact ?: selected.primCount

        val posText = "${LocaleFormatters.formatInteger(selected.worldPos.x.toInt())}, " +
            "${LocaleFormatters.formatInteger(selected.worldPos.y.toInt())}, " +
            LocaleFormatters.formatInteger(selected.worldPos.z.toInt())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_object_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner),
                        value = ownerName,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_creator),
                        value = creatorName,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_distance),
                        value = LocaleFormatters.formatMeters(selected.distanceMeters),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_position),
                        value = posText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_prims),
                        value = LocaleFormatters.formatInteger(primOrLandImpact),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_description),
                        value = description,
                    )
                }
            }

            val canSitSelected = !selected.isAvatar && !selected.isAttachment &&
                (selectedSceneObj == null || host.session.scene.canSitOn(selectedSceneObj))
            val isolatedObjectName = LocaleFormatters.isolateBidi(displayName)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isCurrentSelection()) {
                            try {
                                val touched = host.session.touchObject(
                                    selected.localId,
                                    0,
                                    selected.worldPos,
                                    Vec3.ZERO,
                                    Vec3.ZERO,
                                )
                                if (touched) {
                                    actionCoordinator.showStatus(
                                        message = ctx.getString(
                                            R.string.split_detail_object_touched_notice,
                                            isolatedObjectName,
                                        ),
                                        tone = DetailInspectorStatusTone.SUCCESS,
                                    )
                                } else {
                                    actionCoordinator.showError(
                                        ctx.getString(
                                            R.string.split_detail_object_touch_failed,
                                            isolatedObjectName,
                                        ),
                                    )
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                actionCoordinator.showError(
                                    e.toUserFacingError(
                                        ctx,
                                        fallbackMessage = ctx.getString(
                                            R.string.split_detail_object_touch_failed,
                                            isolatedObjectName,
                                        ),
                                    ),
                                )
                            }
                        }
                    },
                    enabled = canAct,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_touch"),
                ) {
                    Text(stringResource(R.string.world_action_touch_fallback))
                }
                if (selectedFullId != null && canSitSelected) {
                    ThemedButton(
                        onClick = {
                            if (isCurrentSelection()) {
                                try {
                                    val sat = host.session.sitOn(selectedFullId)
                                    if (sat) {
                                        actionCoordinator.showStatus(
                                            message = ctx.getString(
                                                R.string.split_detail_object_sat_notice,
                                                isolatedObjectName,
                                            ),
                                            tone = DetailInspectorStatusTone.SUCCESS,
                                        )
                                    } else {
                                        actionCoordinator.showError(
                                            ctx.getString(
                                                R.string.split_detail_object_sit_failed,
                                                isolatedObjectName,
                                            ),
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionCoordinator.showError(
                                        e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(
                                                R.string.split_detail_object_sit_failed,
                                                isolatedObjectName,
                                            ),
                                        ),
                                    )
                                }
                            }
                        },
                        enabled = canAct,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_sit"),
                    ) {
                        Text(stringResource(R.string.world_area_search_action_sit))
                    }
                }
                ThemedButton(
                    onClick = {
                        if (isCurrentSelection()) {
                            try {
                                host.session.takeObject(selected.localId)
                                actionCoordinator.showStatus(
                                    message = ctx.getString(
                                        R.string.split_detail_object_taken_notice,
                                        isolatedObjectName,
                                    ),
                                    tone = DetailInspectorStatusTone.SUCCESS,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                actionCoordinator.showError(
                                    e.toUserFacingError(
                                        ctx,
                                        fallbackMessage = ctx.getString(
                                            R.string.split_detail_object_take_failed,
                                            isolatedObjectName,
                                        ),
                                    ),
                                )
                            }
                        }
                    },
                    enabled = canAct,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_take"),
                ) {
                    Text(stringResource(R.string.world_action_take_chip))
                }
                if (selectedFullId != null) {
                    ThemedButton(
                        onClick = {
                            if (isCurrentSelection()) {
                                val muteId = selectedFullId
                                val muteName = displayName.takeUnless { it == "—" } ?: selected.name
                                try {
                                    host.session.muteEntity(
                                        id = muteId,
                                        name = muteName,
                                        isObject = true,
                                    )
                                    actionCoordinator.showUndo(
                                        message = ctx.getString(
                                            R.string.split_detail_object_muted_notice,
                                            isolatedObjectName,
                                        ),
                                        undoLabel = ctx.getString(R.string.shell_undo_action),
                                    ) {
                                        try {
                                            host.session.unmuteEntity(
                                                id = muteId,
                                                name = muteName,
                                            )
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_object_unmuted_notice,
                                                    isolatedObjectName,
                                                ),
                                                tone = DetailInspectorStatusTone.SUCCESS,
                                            )
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            actionCoordinator.showError(
                                                e.toUserFacingError(
                                                    ctx,
                                                    fallbackMessage = ctx.getString(
                                                        R.string.split_detail_object_unmute_failed,
                                                        isolatedObjectName,
                                                    ),
                                                ),
                                            )
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionCoordinator.showError(
                                        e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(
                                                R.string.split_detail_object_mute_failed,
                                                isolatedObjectName,
                                            ),
                                        ),
                                    )
                                }
                            }
                        },
                        enabled = canAct,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_mute"),
                    ) {
                        Text(stringResource(R.string.group_mute_chip_label))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ParcelDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val objectOwners by host.session.parcelObjectOwners.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_parcel"),
    ) {
        val currentParcel = parcel
        if (selectionState.isDetailHydrating || (currentParcel == null && connState == ConnectionState.CONNECTING)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (currentParcel == null) {
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_parcel),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_region) to (region?.name ?: "—"),
                ),
            )
            return@Column
        }

        val ownerText = remember(currentParcel.ownerId) {
            currentParcel.ownerId?.let { host.session.knownName(it) ?: it.toString() } ?: "—"
        }
        val primText = remember(currentParcel.totalPrims, currentParcel.maxPrims) {
            val used = currentParcel.totalPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            val cap = currentParcel.maxPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            "$used / $cap"
        }
        val audioStreamText = when {
            currentParcel.obscureMusic -> stringResource(R.string.parcel_audio_url_hidden)
            currentParcel.musicUrl.isNotBlank() -> currentParcel.musicUrl
            else -> stringResource(R.string.parcel_audio_no_stream)
        }
        val flagBadges = buildList {
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_FLY) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_fly))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L) {
                add(stringResource(R.string.world_parcel_flag_create_objects))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_other_scripts))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L) {
                add(stringResource(R.string.world_parcel_flag_allow_voice_chat))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L) {
                add(stringResource(R.string.world_parcel_flag_restrict_pushobject))
            }
        }
        val selectedOwner = selectionState.selectedParcelObjectOwnerId?.let { ownerId ->
            objectOwners.firstOrNull { it.ownerId == ownerId }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = currentParcel.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_parcel_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_properties_owner),
                        value = ownerText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_area),
                        value = "${LocaleFormatters.formatInteger(currentParcel.areaSqm)} m²",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_prims),
                        value = primText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.parcel_audio_stream_card_title),
                        value = audioStreamText,
                    )
                    if (currentParcel.description.isNotBlank()) {
                        DetailMetadataRow(
                            label = stringResource(R.string.inventory_properties_description),
                            value = currentParcel.description,
                        )
                    }
                    if (selectedOwner != null) {
                        ThemedHorizontalDivider()
                        DetailMetadataRow(
                            label = stringResource(R.string.inventory_properties_owner),
                            value = host.session.knownName(selectedOwner.ownerId) ?: selectedOwner.ownerId.toString(),
                        )
                        DetailMetadataRow(
                            label = stringResource(R.string.split_detail_label_prims),
                            value = LocaleFormatters.formatInteger(selectedOwner.count),
                        )
                    }
                    if (flagBadges.isNotEmpty()) {
                        ThemedHorizontalDivider()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            flagBadges.forEach { flagLabel ->
                                ThemedStatusBadge(
                                    label = flagLabel,
                                    tone = StatusBadgeTone.PRIMARY,
                                )
                            }
                        }
                    }
                }
            }

            if (currentParcel.musicUrl.isNotBlank()) {
                val isMusicPlaying = audioState.music == StreamStatus.PLAYING || audioState.music == StreamStatus.PREPARING
                ThemedButton(
                    onClick = { host.parcelAudio.togglePlayPause() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_parcel_audio_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (isMusicPlaying) R.string.parcel_audio_stop else R.string.parcel_audio_play,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TransactionsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val notices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()

    LaunchedEffect(notices) {
        selectionState.pruneStaleTransaction(notices)
    }

    val selectedId = selectionState.selectedTransactionId
    val selected = remember(notices, selectedId) {
        selectedId?.let { id -> notices.firstOrNull { it.id == id } }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_transactions"),
    ) {
        if (selected == null) {
            val balanceText = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback()
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_transactions),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_balance) to balanceText,
                    stringResource(R.string.split_detail_label_transactions) to LocaleFormatters.formatInteger(notices.size),
                ),
            )
            return@Column
        }

        val signedAmount = if (selected.direction == PaymentDirection.INCOMING) {
            LocaleFormatters.formatSignedLinden(selected.amount)
        } else {
            LocaleFormatters.formatSignedLinden(-selected.amount)
        }
        val receiptClipLabel = stringResource(R.string.transactions_receipt_clip_label)
        val detailsText = selected.description.ifBlank { selected.simulatorMessage }.ifBlank { "—" }
        val balanceAfterText = selected.balanceAfter?.let { LocaleFormatters.formatLinden(it) } ?: "—"

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = selected.targetName.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_transaction_counterparty"),
                    )
                    Text(
                        text = signedAmount,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("detail_transaction_amount"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_status, ""),
                        value = selected.status.name,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_timestamp, ""),
                        value = LocaleFormatters.formatLocalizedDateTime(selected.timestampMs),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_details, ""),
                        value = detailsText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_balance_after, ""),
                        value = balanceAfterText,
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val summary = "${selected.targetName} | $signedAmount | $detailsText"
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(receiptClipLabel, summary).toClipEntry(),
                            )
                        }
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_transaction_copy_receipt"),
                ) {
                    Text(stringResource(R.string.transactions_receipt_copy))
                }
                val residentId = selected.targetId?.takeIf { selected.isResident }
                if (residentId != null) {
                    ThemedButton(
                        onClick = { host.openProfile(residentId, selected.targetName) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_transaction_view_profile"),
                    ) {
                        Text(stringResource(R.string.transactions_action_view_profile))
                    }
                    ThemedButton(
                        onClick = { host.openPaymentModal(PaymentTarget.Resident(residentId, selected.targetName)) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_transaction_pay_again"),
                    ) {
                        Text(stringResource(R.string.split_detail_action_pay_again))
                    }
                }
            }
        }
    }
}

@Composable
internal fun MuteListDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val mutes by host.session.muteList.collectAsStateWithLifecycle()
    val blacklist by host.assetBlacklist.collectAsStateWithLifecycle()

    LaunchedEffect(mutes, blacklist) {
        selectionState.pruneStaleMute(mutes, blacklist)
    }

    val selected = selectionState.selectedMuteEntry
    val clipLabel = stringResource(R.string.shell_more_block_uuid_clip_label)

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_mute_list"),
    ) {
        if (selected == null) {
            val residentCount = remember(mutes) {
                mutes.count { it.type == MuteType.AGENT || it.type == MuteType.BY_NAME }
            }
            val objectCount = remember(mutes) {
                mutes.count { it.type == MuteType.OBJECT }
            }
            val soundCount = remember(blacklist) {
                blacklist.temporaryEntries.count { it.type == AssetBlacklistType.SOUND } +
                    blacklist.permanentEntries.count { it.type == AssetBlacklistType.SOUND }
            }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_mute_list),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_blocked_residents) to LocaleFormatters.formatInteger(residentCount),
                    stringResource(R.string.split_detail_label_blocked_objects) to LocaleFormatters.formatInteger(objectCount),
                    stringResource(R.string.split_detail_label_blocked_sounds) to LocaleFormatters.formatInteger(soundCount),
                ),
            )
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            when (selected) {
                is MuteDetailSelection.Mute -> {
                    val liveEntry = mutes.firstOrNull {
                        it.id == selected.id && it.name == selected.name && it.type == selected.type
                    }
                    val displayName = (liveEntry?.name ?: selected.name).ifBlank {
                        host.session.knownName(selected.id) ?: "—"
                    }
                    val entryFlags = liveEntry?.flags ?: MuteFlags.DEFAULT
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("detail_mute_name"),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_type),
                                value = stringResource(selected.type.labelRes()),
                            )
                            if (selected.id != MuteListCodec.NULL_UUID) {
                                DetailMetadataRow(
                                    label = stringResource(R.string.inventory_properties_item_uuid),
                                    value = selected.id.toString(),
                                )
                            }
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_flags),
                                value = LocaleFormatters.formatInteger(entryFlags),
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = {
                                val entrySnapshot = liveEntry
                                if (entrySnapshot == null) {
                                    selectionState.clearMuteSelection()
                                    return@ThemedButton
                                }
                                val isolatedName = LocaleFormatters.isolateBidi(displayName)
                                try {
                                    host.session.unmuteEntry(entrySnapshot)
                                    selectionState.clearMuteSelection()
                                    actionCoordinator.showUndo(
                                        message = ctx.getString(
                                            R.string.split_detail_mute_unblocked_notice,
                                            isolatedName,
                                        ),
                                        undoLabel = ctx.getString(R.string.shell_undo_action),
                                        clearOnNullSelection = false,
                                    ) {
                                        try {
                                            host.session.muteEntity(
                                                id = entrySnapshot.id,
                                                name = entrySnapshot.name,
                                                isObject = entrySnapshot.type == MuteType.OBJECT,
                                                flags = entrySnapshot.flags,
                                                muteType = entrySnapshot.type,
                                            )
                                            selectionState.selectMuteEntry(entrySnapshot)
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_mute_restored_notice,
                                                    isolatedName,
                                                ),
                                                tone = DetailInspectorStatusTone.SUCCESS,
                                                preserveAcrossNextSelectionChange = true,
                                            )
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            actionCoordinator.showError(
                                                e.toUserFacingError(
                                                    ctx,
                                                    fallbackMessage = ctx.getString(
                                                        R.string.split_detail_mute_restore_failed,
                                                        isolatedName,
                                                    ),
                                                ),
                                                clearOnNullSelection = false,
                                            )
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionCoordinator.showError(
                                        e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(
                                                R.string.split_detail_mute_unblock_failed,
                                                isolatedName,
                                            ),
                                        ),
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_unblock"),
                        ) {
                            Text(stringResource(R.string.shell_more_unblock))
                        }
                        if (selected.id != MuteListCodec.NULL_UUID) {
                            ThemedButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(
                                            ClipData.newPlainText(clipLabel, selected.id.toString()).toClipEntry(),
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_mute_action_copy_uuid"),
                            ) {
                                Text(stringResource(R.string.commerce_upload_copy_uuid))
                            }
                        }
                    }
                }

                is MuteDetailSelection.Sound -> {
                    val entries = if (selected.isPermanent) blacklist.permanentEntries else blacklist.temporaryEntries
                    val liveSound = entries.firstOrNull {
                        it.type == AssetBlacklistType.SOUND && it.id == selected.id
                    }
                    val displayName = liveSound?.name?.ifBlank { "—" } ?: "—"
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("detail_mute_name"),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_type),
                                value = stringResource(R.string.split_detail_label_blocked_sounds),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.inventory_properties_asset_uuid),
                                value = selected.id.toString(),
                            )
                            DetailMetadataRow(
                                label = stringResource(R.string.split_detail_label_region),
                                value = liveSound?.regionName?.ifBlank { "—" } ?: "—",
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = {
                                val soundSnapshot = liveSound
                                val soundId = selected.id
                                val isPermanent = selected.isPermanent
                                val soundName = soundSnapshot?.name.orEmpty()
                                val soundType = soundSnapshot?.type ?: AssetBlacklistType.SOUND
                                val isolatedName = LocaleFormatters.isolateBidi(displayName)
                                val removed = host.removeFromAssetBlacklist(soundId)
                                selectionState.clearMuteSelection()
                                if (removed) {
                                    actionCoordinator.showUndo(
                                        message = ctx.getString(
                                            R.string.split_detail_mute_unblocked_notice,
                                            isolatedName,
                                        ),
                                        undoLabel = ctx.getString(R.string.shell_undo_action),
                                        clearOnNullSelection = false,
                                    ) {
                                        val restored = if (isPermanent) {
                                            host.derenderPermanent(
                                                id = soundId,
                                                name = soundName,
                                                type = soundType,
                                            )
                                        } else {
                                            host.derenderTemporary(
                                                id = soundId,
                                                name = soundName,
                                                type = soundType,
                                            )
                                        }
                                        if (restored) {
                                            selectionState.selectBlockedSound(
                                                soundId = soundId,
                                                isPermanent = isPermanent,
                                            )
                                            actionCoordinator.showStatus(
                                                message = ctx.getString(
                                                    R.string.split_detail_mute_restored_notice,
                                                    isolatedName,
                                                ),
                                                tone = DetailInspectorStatusTone.SUCCESS,
                                                preserveAcrossNextSelectionChange = true,
                                            )
                                        } else {
                                            actionCoordinator.showError(
                                                ctx.getString(
                                                    R.string.split_detail_mute_restore_failed,
                                                    isolatedName,
                                                ),
                                                clearOnNullSelection = false,
                                            )
                                        }
                                    }
                                }
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_unblock"),
                        ) {
                            Text(stringResource(R.string.group_mute_option_unmute))
                        }
                        ThemedButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipData.newPlainText(clipLabel, selected.id.toString()).toClipEntry(),
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_mute_action_copy_uuid"),
                        ) {
                            Text(stringResource(R.string.commerce_upload_copy_uuid))
                        }
                    }
                }
            }
        }
    }
}
