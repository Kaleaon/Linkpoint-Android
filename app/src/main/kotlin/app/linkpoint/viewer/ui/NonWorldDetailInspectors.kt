package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import app.linkpoint.core.model.TaskInventoryLoadState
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
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.sqrt

@Composable
internal fun rememberResolvedAgentNames(
    host: ViewerHost,
    vararg agentIds: UUID?,
): Map<UUID, String> {
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val validIds = remember(*agentIds) {
        agentIds.mapNotNull { id ->
            id?.takeUnless { it == Messages.NULL_UUID }
        }.distinct()
    }
    LaunchedEffect(validIds, isConnected) {
        if (!isConnected) return@LaunchedEffect
        val currentNames = host.session.knownNames.value
        for (id in validIds) {
            if (currentNames[id].isNullOrBlank()) {
                host.session.requestAgentName(id)
            }
        }
    }
    return knownNames
}

internal fun Map<UUID, String>.resolveAgentName(
    agentId: UUID?,
    fallback: String? = null,
    uuidFallback: Boolean = false,
): String {
    val validId = agentId?.takeUnless { it == Messages.NULL_UUID }
        ?: return fallback?.takeIf { it.isNotBlank() } ?: "—"
    return this[validId]?.takeIf { it.isNotBlank() }
        ?: fallback?.takeIf { it.isNotBlank() }
        ?: if (uuidFallback) validId.toString() else "—"
}

@Immutable
internal data class DetailFolderHydrationState(
    val isLoaded: Boolean,
    val isLoading: Boolean,
    val errorMessage: String?,
    val retry: () -> Unit,
)

@Composable
internal fun rememberDetailFolderHydration(
    host: ViewerHost,
    folderId: UUID?,
    fallbackErrorMessage: String,
): DetailFolderHydrationState {
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isLoaded = folderId != null && folderId in inv.loaded

    var isLoading by remember(folderId) { mutableStateOf(false) }
    var errorMessage by remember(folderId) { mutableStateOf<String?>(null) }
    var attemptNonce by remember(folderId) { mutableIntStateOf(0) }

    LaunchedEffect(folderId, isLoaded, isConnected, attemptNonce) {
        if (folderId == null || isLoaded) {
            isLoading = false
            errorMessage = null
            return@LaunchedEffect
        }
        if (!isConnected) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMessage = null
        try {
            val err = executeInventoryFolderFetch(
                fallbackError = fallbackErrorMessage,
                context = ctx,
            ) {
                host.session.fetchInventoryFolders(listOf(folderId))
            }
            if (err != null && folderId !in host.session.inventory.value.loaded) {
                errorMessage = err
            }
        } finally {
            isLoading = false
        }
    }

    val retry = remember(folderId) {
        {
            if (folderId != null && !isLoading) {
                errorMessage = null
                attemptNonce++
            }
        }
    }

    return DetailFolderHydrationState(
        isLoaded = isLoaded,
        isLoading = isLoading,
        errorMessage = errorMessage,
        retry = retry,
    )
}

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
    InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR -> R.string.social_info_edit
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
    val folderHydration = rememberDetailFolderHydration(
        host = host,
        folderId = folder?.id,
        fallbackErrorMessage = stringResource(R.string.outfits_load_contents_failed),
    )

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
        val isPinned = folder.id in pinnedIds
        val tags = outfitTagsByFolder[folder.id].orEmpty()
        val itemCountText = if (items.isEmpty() && !folderHydration.isLoaded && (folderHydration.isLoading || folderHydration.errorMessage != null)) {
            "—"
        } else {
            LocaleFormatters.formatInteger(items.size)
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
                        text = folder.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_outfit_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_items),
                        value = itemCountText,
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
                    } else if (folderHydration.isLoading) {
                        ThemedHorizontalDivider()
                        SkeletonDetail(modifier = Modifier.fillMaxWidth())
                    } else if (folderHydration.errorMessage != null) {
                        ThemedHorizontalDivider()
                        Text(
                            text = folderHydration.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier.testTag("detail_outfit_hydration_error"),
                        )
                        ThemedButton(
                            onClick = folderHydration.retry,
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_outfit_retry"),
                        ) {
                            Text(stringResource(R.string.action_retry))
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
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val sceneRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val propsMap by host.session.objectProperties.collectAsStateWithLifecycle()
    val taskInventoryStates by host.session.taskInventoryStates.collectAsStateWithLifecycle()
    val liveAgentPos by rememberQuantizedAgentPosition(host.session.agentPosition)
    val isConnected = connState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)

    LaunchedEffect(sceneRevision) {
        selectionState.pruneStaleObject(host.session.scene)
    }

    val selected = selectionState.selectedObjectSnapshot
    var observedSceneVersion by remember { mutableLongStateOf(host.session.scene.version) }
    var sceneVersionTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(selected?.localId, selected?.fullId) {
        if (selected == null) return@LaunchedEffect
        while (true) {
            delay(AREA_SEARCH_FALLBACK_POLL_MS)
            val currentVersion = host.session.scene.version
            if (currentVersion != observedSceneVersion) {
                observedSceneVersion = currentVersion
                sceneVersionTick++
            }
        }
    }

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
        val selectedSceneObj = remember(sceneRevision, sceneVersionTick, selected.localId, selectedFullId) {
            selectedFullId?.let { host.session.scene.findByFullId(it) } ?: host.session.scene.get(selected.localId)
        }
        val targetFullId = selectedFullId ?: selectedSceneObj?.fullId
        val liveProps = targetFullId?.let { propsMap[it] }
            ?: host.session.objectPropertiesFor(selected.localId, targetFullId)
        val ownerId = (liveProps?.ownerId ?: selectedSceneObj?.ownerId ?: selected.ownerId)
            ?.takeUnless { it == Messages.NULL_UUID }
        val creatorId = liveProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }
        val knownNames = rememberResolvedAgentNames(host, ownerId, creatorId)

        var fetchedCostData by remember(selected.localId, targetFullId) {
            mutableStateOf<ObjectCostData?>(null)
        }
        var derenderMenuExpanded by remember(selected.localId, targetFullId) {
            mutableStateOf(false)
        }

        LaunchedEffect(selected.localId, targetFullId, isConnected) {
            val fullId = targetFullId ?: return@LaunchedEffect
            if (!isConnected || selected.isAvatar) {
                return@LaunchedEffect
            }
            if (selectedSceneObj?.costData == null) {
                val result = try {
                    host.session.requestObjectCostResult(fullId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (result is CapabilityResourceResult.Available) {
                    fetchedCostData = result.data
                }
            }
            try {
                host.session.requestTaskInventory(selected.localId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Task inventory may be unavailable for non-modifiable objects.
            }
        }

        val displayName = liveProps?.name?.takeIf { it.isNotBlank() }
            ?: targetFullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: selected.name.takeIf { it.isNotBlank() }
            ?: "—"
        val ownerName = knownNames.resolveAgentName(ownerId, fallback = selected.ownerName)
        val creatorName = knownNames.resolveAgentName(creatorId, fallback = selected.creatorName)
        val description = liveProps?.description?.takeIf { it.isNotBlank() }
            ?: selected.description?.takeIf { it.isNotBlank() }
            ?: "—"
        val liveLandImpact = selectedSceneObj?.costData?.landImpact?.takeIf { it > 0 }
            ?: fetchedCostData?.landImpact?.takeIf { it > 0 }
        val primOrLandImpact = liveLandImpact ?: selected.landImpact ?: selected.primCount

        val liveWorldPos = remember(sceneRevision, sceneVersionTick, selectedSceneObj, selected.worldPos) {
            selectedSceneObj?.let { host.session.scene.worldTransform(it)?.first ?: it.position }
                ?: selected.worldPos
        }
        val liveDistanceMeters = remember(liveWorldPos, liveAgentPos, selected.distanceMeters) {
            val dx = liveWorldPos.x - liveAgentPos.x
            val dy = liveWorldPos.y - liveAgentPos.y
            val dz = liveWorldPos.z - liveAgentPos.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist.isFinite()) dist else selected.distanceMeters
        }
        val posText = "${LocaleFormatters.formatInteger(liveWorldPos.x.toInt())}, " +
            "${LocaleFormatters.formatInteger(liveWorldPos.y.toInt())}, " +
            LocaleFormatters.formatInteger(liveWorldPos.z.toInt())

        val isAttachment = selected.isAttachment || (selectedSceneObj != null && host.session.scene.isAttached(selectedSceneObj))
        val isSelfAvatar = selected.isAvatar && targetFullId == host.session.selfId
        val isOwnerSelf = !selected.isAvatar && !isAttachment &&
            host.session.selfId != null && ownerId == host.session.selfId
        val isForSale = !selected.isAvatar && (liveProps?.isForSale ?: selected.isForSale)
        val salePrice = if (liveProps?.isForSale == true) liveProps.salePrice else selected.salePrice
        val saleType = if (liveProps?.isForSale == true) liveProps.saleType else selected.saleType
        val taskInventoryState = targetFullId?.let { taskInventoryStates[it] }
        val loadedTaskItems = (taskInventoryState as? TaskInventoryLoadState.Loaded)?.items
        val scripts = remember(loadedTaskItems) { loadedTaskItems?.filter { it.isScript }.orEmpty() }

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
                        value = LocaleFormatters.formatMeters(liveDistanceMeters),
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

            val canSitSelected = !selected.isAvatar && !isAttachment &&
                (selectedSceneObj == null || host.session.scene.canSitOn(selectedSceneObj))
            val isolatedObjectName = LocaleFormatters.isolateBidi(displayName)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        if (isConnected) {
                            try {
                                val touched = host.session.touchObject(
                                    selected.localId,
                                    0,
                                    liveWorldPos,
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
                    enabled = isConnected,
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
                            if (isConnected) {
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
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_sit"),
                    ) {
                        Text(stringResource(R.string.world_area_search_action_sit))
                    }
                }
                if (isOwnerSelf) {
                    ThemedButton(
                        onClick = {
                            if (isConnected) {
                                actionCoordinator.requestConfirmation(
                                    DetailInspectorConfirmation(
                                        title = ctx.resources.getQuantityString(
                                            R.plurals.world_area_search_confirm_take_title,
                                            1,
                                            1,
                                        ),
                                        message = ctx.resources.getQuantityString(
                                            R.plurals.world_area_search_confirm_take_message,
                                            1,
                                            1,
                                        ),
                                        confirmLabel = ctx.getString(R.string.world_action_take_chip),
                                        onConfirm = {
                                            if (host.session.state.value != ConnectionState.CONNECTED) {
                                                actionCoordinator.showError(disconnectedMsg)
                                                return@DetailInspectorConfirmation
                                            }
                                            try {
                                                host.session.takeObject(selected.localId)
                                                actionCoordinator.showStatus(
                                                    message = ctx.getString(
                                                        R.string.split_detail_object_take_requested_notice,
                                                        isolatedObjectName,
                                                    ),
                                                    tone = DetailInspectorStatusTone.INFO,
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
                                        },
                                    ),
                                )
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_take"),
                    ) {
                        Text(stringResource(R.string.world_action_take_chip))
                    }
                }
                if (targetFullId != null && !isSelfAvatar) {
                    ThemedButton(
                        onClick = {
                            ObjectInspectorActions.openPaymentModal(
                                host = host,
                                targetId = targetFullId,
                                displayName = displayName,
                                localId = selected.localId,
                                isAvatar = selected.isAvatar,
                                ownerId = ownerId,
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_pay"),
                    ) {
                        Text(stringResource(R.string.world_area_search_action_pay))
                    }
                }
                if (isForSale) {
                    val buyLabel = stringResource(
                        R.string.commerce_area_search_buy_price,
                        LocaleFormatters.formatLinden(salePrice),
                    )
                    ThemedButton(
                        onClick = {
                            if (isConnected) {
                                actionCoordinator.requestConfirmation(
                                    DetailInspectorConfirmation(
                                        title = ctx.getString(
                                            R.string.commerce_area_search_confirm_buy_title,
                                            displayName,
                                        ),
                                        message = ctx.getString(
                                            R.string.commerce_area_search_confirm_buy_message,
                                            displayName,
                                            ctx.getString(formatSaleTypeLabel(saleType)),
                                            LocaleFormatters.formatLinden(salePrice),
                                        ),
                                        confirmLabel = buyLabel,
                                        onConfirm = {
                                            val _ = scope.launch {
                                                val outcome = ObjectInspectorActions.buyObject(
                                                    session = host.session,
                                                    context = ctx,
                                                    localId = selected.localId,
                                                    fullId = targetFullId,
                                                    displayName = displayName,
                                                    saleType = saleType,
                                                    salePrice = salePrice,
                                                    disconnectedMsg = disconnectedMsg,
                                                )
                                                actionCoordinator.showOutcome(
                                                    message = outcome.message,
                                                    isError = outcome.isError,
                                                )
                                            }
                                        },
                                    ),
                                )
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_buy"),
                    ) {
                        Text(buyLabel)
                    }
                }
                if (targetFullId != null && !selected.isAvatar) {
                    ThemedButton(
                        onClick = {
                            val outcome = ObjectInspectorActions.resetScripts(
                                session = host.session,
                                context = ctx,
                                targetId = targetFullId,
                                scripts = scripts,
                                disconnectedMsg = disconnectedMsg,
                            )
                            actionCoordinator.showStatus(
                                message = outcome.message,
                                tone = if (outcome.isError) DetailInspectorStatusTone.ERROR else DetailInspectorStatusTone.INFO,
                            )
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_reset_scripts"),
                    ) {
                        Text(stringResource(R.string.world_inspector_action_reset_scripts))
                    }
                }
                if (targetFullId != null && !isSelfAvatar) {
                    Box {
                        ThemedButton(
                            onClick = { derenderMenuExpanded = true },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_object_action_derender"),
                        ) {
                            Text(stringResource(R.string.world_inspector_action_derender))
                        }
                        ThemedDropdownMenu(
                            expanded = derenderMenuExpanded,
                            onDismissRequest = { derenderMenuExpanded = false },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_action_derender_temp)) },
                                onClick = {
                                    derenderMenuExpanded = false
                                    ObjectInspectorActions.derenderTemporary(
                                        host = host,
                                        context = ctx,
                                        targetId = targetFullId,
                                        displayName = displayName,
                                        isAvatar = selected.isAvatar,
                                    )?.let { outcome ->
                                        actionCoordinator.showStatus(
                                            message = outcome.message,
                                            tone = DetailInspectorStatusTone.INFO,
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("detail_object_action_derender_temp"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_action_derender_perm), color = cs.error) },
                                onClick = {
                                    derenderMenuExpanded = false
                                    actionCoordinator.requestConfirmation(
                                        DetailInspectorConfirmation(
                                            title = ctx.getString(R.string.world_confirm_derender_perm_title),
                                            message = ctx.getString(
                                                R.string.world_confirm_derender_perm_message,
                                                displayName,
                                            ),
                                            confirmLabel = ctx.getString(R.string.world_confirm_derender_perm_action),
                                            onConfirm = {
                                                ObjectInspectorActions.derenderPermanent(
                                                    host = host,
                                                    context = ctx,
                                                    targetId = targetFullId,
                                                    displayName = displayName,
                                                    isAvatar = selected.isAvatar,
                                                )?.let { outcome ->
                                                    actionCoordinator.showStatus(
                                                        message = outcome.message,
                                                        tone = DetailInspectorStatusTone.INFO,
                                                    )
                                                }
                                            },
                                        ),
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("detail_object_action_derender_perm"),
                            )
                        }
                    }
                }
                ThemedButton(
                    onClick = {
                        ObjectInspectorActions.focusCamera(
                            host = host,
                            fallbackPosition = liveWorldPos,
                            localId = selected.localId,
                            fullId = targetFullId,
                            displayName = displayName,
                        )
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_object_action_focus"),
                ) {
                    Text(stringResource(R.string.world_area_search_action_focus))
                }
                if (ownerId != null) {
                    ThemedButton(
                        onClick = {
                            ObjectInspectorActions.openOwnerProfile(host, ownerId, ownerName)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_owner_profile"),
                    ) {
                        Text(stringResource(R.string.world_area_search_action_owner_profile))
                    }
                }
                if (selectedFullId != null) {
                    ThemedButton(
                        onClick = {
                            if (isConnected) {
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
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_object_action_mute"),
                    ) {
                        Text(stringResource(R.string.group_mute_chip_label))
                    }
                }
            }

            if (!selected.isAvatar && targetFullId != null) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_object_task_inventory_card"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.split_detail_object_task_inventory_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            ThemedButton(
                                onClick = {
                                    if (isConnected) {
                                        try {
                                            host.session.requestTaskInventory(selected.localId)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            actionCoordinator.showError(e.toUserFacingError(ctx))
                                        }
                                    }
                                },
                                enabled = isConnected,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_object_task_inventory_refresh"),
                            ) {
                                Text(stringResource(R.string.split_detail_object_task_inventory_refresh))
                            }
                        }
                        when (taskInventoryState) {
                            is TaskInventoryLoadState.Loading -> {
                                Text(
                                    text = stringResource(R.string.split_detail_object_task_inventory_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }

                            is TaskInventoryLoadState.Failed -> {
                                Text(
                                    text = taskInventoryState.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                )
                            }

                            is TaskInventoryLoadState.Loaded -> {
                                val taskItems = taskInventoryState.items
                                if (taskItems.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.split_detail_object_task_inventory_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                } else {
                                    DetailMetadataRow(
                                        label = stringResource(R.string.split_detail_label_items),
                                        value = LocaleFormatters.formatInteger(taskItems.size),
                                    )
                                    DetailMetadataRow(
                                        label = stringResource(R.string.world_inspector_script_count_label),
                                        value = LocaleFormatters.formatInteger(scripts.size),
                                    )
                                    ThemedHorizontalDivider()
                                    taskItems.take(8).forEach { taskItem ->
                                        Text(
                                            text = taskItem.name.ifBlank { "—" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            null -> {
                                Text(
                                    text = stringResource(R.string.split_detail_object_task_inventory_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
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

        val selectedOwner = selectionState.selectedParcelObjectOwnerId?.let { ownerId ->
            objectOwners.firstOrNull { it.ownerId == ownerId }
        }
        val knownNames = rememberResolvedAgentNames(host, currentParcel.ownerId, selectedOwner?.ownerId)
        val ownerText = knownNames.resolveAgentName(currentParcel.ownerId, uuidFallback = true)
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
                            value = knownNames.resolveAgentName(selectedOwner.ownerId, uuidFallback = true),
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

        val receiptLabels = rememberReceiptLabels()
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
                        label = stringResource(R.string.transactions_receipt_label_status),
                        value = receiptLabels.statusLabel(selected.status),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_timestamp),
                        value = LocaleFormatters.formatLocalizedDateTime(selected.timestampMs),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_details),
                        value = detailsText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.transactions_receipt_label_balance_after),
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
                    val muteAgentId = selected.id.takeIf {
                        selected.type == MuteType.AGENT && (liveEntry?.name ?: selected.name).isBlank()
                    }
                    val knownNames = rememberResolvedAgentNames(host, muteAgentId)
                    val displayName = (liveEntry?.name ?: selected.name).ifBlank {
                        knownNames.resolveAgentName(selected.id)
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
