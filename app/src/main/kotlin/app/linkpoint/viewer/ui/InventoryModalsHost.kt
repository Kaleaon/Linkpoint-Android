package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Composable
internal fun InventoryScreenModalsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    isOutfitSwapBusy: Boolean,
    crawlProgress: InventoryCrawlProgress,
    uiScope: CoroutineScope,
    snack: SnackbarHostState,
    filterState: InventoryFilterState,
    hasPersistedLastLogoff: Boolean,
    trashId: UUID?,
    lostAndFoundId: UUID?,
    selectedTargets: List<InventoryTarget>,
    bulkCaps: InventoryBulkCapabilities,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    applyFindOriginalResolution: (FindOriginalResolution) -> Unit,
    runMutation: (String, suspend () -> Unit) -> Unit,
    runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit = { label, _, _, block ->
        runMutation(label, block)
    },
    onPasteClipboard: (InventoryFolder) -> Unit,
    onPasteClipboardAsLink: (InventoryFolder) -> Unit,
    runBulkOperation: (String, String, Int, Boolean, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    runReversibleBulkOperation: (
        String,
        String,
        Int,
        Boolean,
        (BulkInventoryResult) -> InventoryUndoCommand?,
        suspend ((Int, Int) -> Unit) -> BulkInventoryResult,
    ) -> Unit = { verb, pastTense, totalCount, syncSelection, _, block ->
        runBulkOperation(verb, pastTense, totalCount, syncSelection, block)
    },
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    onMoveTargetToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)? = null,
    onCopyItemToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
    onPasteLinkItemToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
) {
    val sessionCapabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val canCreateMaterial = remember(sessionCapabilities) {
        InventoryActionLogic.hasUpdateMaterialCapability(sessionCapabilities)
    }
    with(uiState) {
        InventoryCreateMenuHost(
            menuState = createMenuStateHolder.value,
            inv = inv,
            canCreateMaterial = canCreateMaterial,
            onDismiss = { createMenuStateHolder.value = null },
            onNewFolder = { folderId ->
                createMenuStateHolder.value = null
                newFolderName = ""
                createFolderParentId = folderId
            },
            onNewNotecard = { folderId ->
                createMenuStateHolder.value = null
                notecardEditorMode = NotecardEditMode.Create(folderId)
            },
            onNewScript = { folderId ->
                createMenuStateHolder.value = null
                runMutation("create script") {
                    val created = host.session.createScriptAsync(folderId = folderId)
                    editingScriptIsNewState.value = true
                    editingScript = created
                }
            },
            onNewGesture = { folderId ->
                createMenuStateHolder.value = null
                creatingGestureFolderId = folderId
            },
            onNewMaterial = { folderId ->
                createMenuStateHolder.value = null
                creatingMaterialFolderId = folderId
            },
            onCreateWearable = { folderId, wearableType ->
                createMenuStateHolder.value = null
                runMutation("create ${wearableType.label}") {
                    val created = host.session.createWearableAsync(
                        wearableType = wearableType,
                        folderId = folderId,
                    )
                    outfitNotice = ctx.getString(R.string.inventory_create_wearable_notice, LocaleFormatters.isolateBidi(created.name))
                }
            },
            onCreateSettings = { folderId, kind ->
                createMenuStateHolder.value = null
                runMutation(kind.mutationLabel) {
                    val nowSeconds = System.currentTimeMillis() / 1000.0
                    val sample = host.session.environment.value.sample(nowSeconds)
                    val assetName = ctx.getString(kind.labelRes)
                    val settingsMap = when (kind) {
                        InventorySettingsKind.SKY -> EnvironmentSerializer.skyToLlsd(sample.sky, assetName)
                        InventorySettingsKind.WATER -> EnvironmentSerializer.waterToLlsd(sample.water, assetName)
                        InventorySettingsKind.DAY_CYCLE -> EnvironmentSerializer.singleFrameDayCycle(sample.sky, sample.water, assetName)
                    }
                    val xml = EnvironmentSerializer.toSettingsAssetXml(settingsMap)
                    val _ = host.session.saveSettingsAsset(
                        name = assetName,
                        settingsXml = xml,
                        targetFolderId = folderId,
                    )
                    outfitNotice = ctx.getString(R.string.inventory_create_settings_notice, LocaleFormatters.isolateBidi(assetName))
                }
            },
            onUploadLocalAsset = { folderId ->
                createMenuStateHolder.value = null
                uploadTargetFolderId = folderId
                launchBulkPickerOnOpen = false
                showAssetUpload = true
            },
            onBulkUploadAssets = { folderId ->
                createMenuStateHolder.value = null
                uploadTargetFolderId = folderId
                launchBulkPickerOnOpen = true
                showAssetUpload = true
            },
        )

        changeThumbnailTarget?.let { target ->
            val sheetTarget = when (target) {
                is InventoryTarget.Folder -> {
                    val latest = inv.folders[target.folder.id] ?: target.folder
                    ChangeThumbnailTarget.GeneralFolder(latest)
                }

                is InventoryTarget.Item -> {
                    val latest = inv.findItem(target.item.id) ?: target.item
                    ChangeThumbnailTarget.Item(latest)
                }
            }
            ChangeThumbnailSheet(
                host = host,
                target = sheetTarget,
                onDismiss = { changeThumbnailTarget = null },
                onStatusMessage = { msg, _ ->
                    uiScope.launch {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = msg,
                            duration = SnackbarDuration.Short,
                        )
                    }
                },
            )
        }

        InventoryContextualActionSheetHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = isOutfitSwapBusy,
            crawlProgress = crawlProgress,
            uiScope = uiScope,
            filterState = filterState,
            hasPersistedLastLogoff = hasPersistedLastLogoff,
            clearActiveSelection = clearActiveSelection,
            clearSearchAndFilters = clearSearchAndFilters,
            applyFindOriginalResolution = applyFindOriginalResolution,
            runMutation = runMutation,
            runReversibleMutation = runReversibleMutation,
            onPasteClipboard = onPasteClipboard,
            onPasteClipboardAsLink = onPasteClipboardAsLink,
            folders = folders,
            items = items,
            otherPaneTarget = otherPaneTarget,
            onMoveTargetToOtherPane = onMoveTargetToOtherPane,
            onCopyItemToOtherPane = onCopyItemToOtherPane,
            onPasteLinkItemToOtherPane = onPasteLinkItemToOtherPane,
        )
        linkManagerRequest?.let { req ->
            InventoryLinkManagerSheet(
                host = host,
                request = req,
                onJumpToLink = { linkItem ->
                    val isLibrary = inv.isLibraryItem(linkItem) || inv.isLibraryFolder(linkItem.parentId)
                    applyFindOriginalResolution(
                        FindOriginalResolution.Resolved(
                            targetId = linkItem.id,
                            isFolder = false,
                            isLibrary = isLibrary,
                            navigationPath = inv.navigationPathTo(linkItem.parentId),
                        ),
                    )
                },
                onDismiss = { linkManagerRequest = null },
            )
        }
        if (showProtectedFoldersSheet) {
            ProtectedFoldersSheet(
                inv = inv,
                onOpenFolder = { folder ->
                    showProtectedFoldersSheet = false
                    applyFindOriginalResolution(
                        FindOriginalResolution.Resolved(
                            targetId = folder.id,
                            isFolder = true,
                            isLibrary = false,
                            navigationPath = inv.navigationPathTo(folder.id),
                        ),
                    )
                },
                onUnprotectFolder = { folder ->
                    val _ = host.setFolderProtected(folder.id, false)
                },
                onDismiss = { showProtectedFoldersSheet = false },
            )
        }
        InventoryOrganizeDialogsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            uiScope = uiScope,
            trashId = trashId,
            lostAndFoundId = lostAndFoundId,
            runMutation = runMutation,
            runReversibleMutation = runReversibleMutation,
            folders = folders,
        )
        InventoryPreviewAndEditorModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = isOutfitSwapBusy,
            items = items,
        )
        InventoryBulkActionDialogsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            uiScope = uiScope,
            snack = snack,
            selectedTargets = selectedTargets,
            bulkCaps = bulkCaps,
            runBulkOperation = runBulkOperation,
            runReversibleBulkOperation = runReversibleBulkOperation,
        )
    }
}

@Composable
private fun InventoryOrganizeDialogsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    uiScope: CoroutineScope,
    trashId: UUID?,
    lostAndFoundId: UUID?,
    runMutation: (String, suspend () -> Unit) -> Unit,
    runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit,
    folders: List<InventoryFolder>,
) {
    with(uiState) {
        confirmApplySettingsParcel?.let { settingsItem ->
            val parcel by host.session.parcel.collectAsStateWithLifecycle()
            val parcelName = parcel?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.world_current_parcel_fallback)
            ThemedDialog(
                title = stringResource(R.string.inventory_settings_confirm_parcel_title),
                onDismissRequest = { confirmApplySettingsParcel = null },
                dismissButton = {
                    ThemedButton(
                        onClick = { confirmApplySettingsParcel = null },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_settings_parcel_cancel"),
                    ) {
                        Text(stringResource(R.string.world_eep_editor_confirm_cancel))
                    }
                },
                confirmButton = {
                    ThemedButton(
                        onClick = {
                            val targetParcelId = parcel?.localId
                            confirmApplySettingsParcel = null
                            val resolved = inv.resolveItem(settingsItem)
                            val assetId = resolved.assetId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                            if (targetParcelId == null) {
                                outfitNotice = ctx.getString(R.string.social_info_notice_no_active_parcel)
                            } else if (assetId == null) {
                                outfitNotice = ctx.getString(R.string.social_info_notice_invalid_settings_uuid)
                            } else {
                                uiScope.launch {
                                    try {
                                        val _ = host.session.applySettingsAssetToGrid(assetId, parcelLocalId = targetParcelId)
                                        host.auroraWeather.setPhototoolsSkyPreset(preset = "Region", activeAssetId = null)
                                        outfitNotice = ctx.getString(
                                            R.string.social_info_notice_applied_settings_parcel,
                                            settingsItem.name,
                                            parcelName,
                                        )
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        outfitNotice = e.toUserFacingError(ctx, fallbackResId = R.string.social_info_notice_parcel_eep_failed)
                                    }
                                }
                            }
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_settings_parcel_confirm"),
                    ) {
                        Text(stringResource(R.string.world_eep_editor_confirm_apply))
                    }
                },
            ) {
                Text(
                    stringResource(
                        R.string.inventory_settings_confirm_parcel_body,
                        LocaleFormatters.isolateBidi(settingsItem.name),
                        LocaleFormatters.isolateBidi(parcelName),
                    ),
                )
            }
        }

        // Share Item / Folder Resident Picker Dialog
        sharingTarget?.let { target ->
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
            val shareCaps = remember(inv, target, rlvaAllowsShare, activeWornItemIds) {
                InventoryActionLogic.capabilitiesFor(
                    state = inv,
                    target = target,
                    rlvaAllowsShare = rlvaAllowsShare,
                    activeWornItemIds = activeWornItemIds,
                )
            }
            val shareFailedMsg = stringResource(R.string.inventory_share_failed)
            val subtreeLoadFailedMsg = stringResource(R.string.inventory_share_subtree_load_failed)
            val shareSuccessTemplate = stringResource(R.string.inventory_share_success, LocaleFormatters.isolateBidi(target.name), "%s")
            var subtreeLoadInProgress by remember(target.id) { mutableStateOf(false) }
            var subtreeLoadError by remember(target.id) { mutableStateOf<String?>(null) }

            LaunchedEffect(target.id, shareCaps.hasUnloadedShareSubtree) {
                if (target is InventoryTarget.Folder && shareCaps.hasUnloadedShareSubtree && subtreeLoadError == null) {
                    subtreeLoadInProgress = true
                    try {
                        host.session.fetchInventorySubtreeAsync(target.folder.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        subtreeLoadError = e.toUserFacingError(ctx, fallbackMessage = subtreeLoadFailedMsg)
                    } finally {
                        subtreeLoadInProgress = false
                    }
                }
            }

            val isVerifyingShare =
                subtreeLoadInProgress || (shareCaps.hasUnloadedShareSubtree && subtreeLoadError == null)
            val shareBlockedMessage = when {
                subtreeLoadError != null -> subtreeLoadError

                !shareCaps.canShare -> InventoryActionLogic.shareValidationError(
                    state = inv,
                    target = target,
                    rlvaAllowsShare = rlvaAllowsShare,
                    activeWornItemIds = activeWornItemIds,
                )
                    ?.let { ctx.getString(it.messageResId) }
                    ?: shareFailedMsg

                else -> null
            }

            ResidentPickerDialog(
                target = target,
                requiresNoCopyConfirm = shareCaps.requiresNoCopyTransferConfirm,
                host = host,
                isVerifyingShare = isVerifyingShare,
                shareBlockedMessage = shareBlockedMessage,
                canSelectRecipient = canSelectRecipient,
                recipientBlockedLabel = rlvaShareBlockedLabel,
                onDismiss = { sharingTarget = null },
                onConfirmShare = { recipientId, recipientName ->
                    sharingTarget = null
                    when (target) {
                        is InventoryTarget.Item -> {
                            try {
                                val _ = host.session.shareInventoryItem(target.item.id, recipientId, recipientName)
                                outfitNotice = shareSuccessTemplate.replace("%s", recipientName)
                            } catch (e: Exception) {
                                error = e.toUserFacingError(ctx, fallbackMessage = shareFailedMsg)
                            }
                        }

                        is InventoryTarget.Folder -> {
                            runMutation("share folder") {
                                try {
                                    val _ = host.session.shareInventoryFolderAsync(
                                        target.folder.id,
                                        recipientId,
                                        recipientName,
                                    )
                                    outfitNotice = shareSuccessTemplate.replace("%s", recipientName)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.toUserFacingError(ctx, fallbackMessage = shareFailedMsg)
                                }
                            }
                        }
                    }
                },
            )
        }

        // Item Properties Modal Bottom Sheet
        propertiesItem?.let { item ->
            val latestItem = inv.findItem(item.id) ?: item
            val savedMsg = stringResource(R.string.inventory_properties_saved, LocaleFormatters.isolateBidi(latestItem.name))
            val saveFailedMsg = stringResource(R.string.inventory_properties_save_failed)
            val copiedUuidTemplate = stringResource(R.string.inventory_properties_copied_uuid, "%s")
            InventoryPropertiesSheet(
                item = latestItem,
                inv = inv,
                host = host,
                saving = mutationBusy,
                actionFeedback = propertiesFeedback,
                onDismissFeedback = { propertiesFeedback = AsyncActionFeedback.Idle },
                onDismiss = {
                    propertiesItem = null
                    propertiesFeedback = AsyncActionFeedback.Idle
                },
                onSave = { update ->
                    propertiesFeedback = AsyncActionFeedback.Idle
                    runMutation("save item properties") {
                        try {
                            host.session.updateInventoryItemPropertiesAsync(latestItem.id, update)
                            propertiesItem = null
                            propertiesFeedback = AsyncActionFeedback.Idle
                            outfitNotice = savedMsg
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            propertiesFeedback = AsyncActionFeedback.Error(
                                e.toUserFacingError(ctx, fallbackMessage = saveFailedMsg),
                            )
                        }
                    }
                },
                onCopiedUuid = { label ->
                    outfitNotice = copiedUuidTemplate.replace("%s", label)
                },
                readOnly = InventoryPropertiesEditorLogic.readOnlyReason(latestItem, inv) != null,
            )
        }

        // Create Folder Dialog
        createFolderParentId?.let { parentId ->
            val parentName = inv.folders[parentId]?.name ?: stringResource(R.string.social_info_inventory_fallback)
            ThemedDialog(
                title = stringResource(R.string.social_info_new_folder),
                onDismissRequest = { createFolderParentId = null },
                confirmButton = {
                    ThemedButton(
                        onClick = {
                            val nameToCreate = newFolderName
                            createFolderParentId = null
                            runMutation("create folder") {
                                host.session.createInventoryFolderAsync(parentId, nameToCreate)
                            }
                        },
                        enabled = newFolderName.isNotBlank(),
                    ) { Text(stringResource(R.string.social_info_create)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { createFolderParentId = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        text = stringResource(R.string.social_info_inside_folder, LocaleFormatters.isolateBidi(parentName)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text(stringResource(R.string.social_info_folder_name)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_new_folder_name_input"),
                    )
                }
            }
        }

        // Rename Folder or Item Dialog
        renamingTarget?.let { target ->
            val itemActionController = rememberInventoryItemActionController(host)
            val isFolder = target is InventoryTarget.Folder
            ThemedDialog(
                title = stringResource(
                    if (isFolder) {
                        R.string.social_info_rename_folder_title
                    } else {
                        R.string.social_info_rename_item_title
                    },
                ),
                onDismissRequest = { renamingTarget = null },
                confirmButton = {
                    ThemedButton(
                        onClick = {
                            if (target is InventoryTarget.Item && !itemActionController.evaluate(target.item, isBusy = mutationBusy).isRenameEligible) {
                                renamingTarget = null
                                return@ThemedButton
                            }
                            val updatedName = renameText
                            val previousName = target.name
                            renamingTarget = null
                            val renameBlock: suspend () -> Unit = {
                                when (target) {
                                    is InventoryTarget.Folder -> host.session.renameInventoryFolderAsync(target.folder.id, updatedName)
                                    is InventoryTarget.Item -> host.session.renameInventoryItemAsync(target.item.id, updatedName)
                                }
                            }
                            if (updatedName != previousName) {
                                val targetId = when (target) {
                                    is InventoryTarget.Folder -> target.folder.id
                                    is InventoryTarget.Item -> target.item.id
                                }
                                runReversibleMutation(
                                    "rename",
                                    InventoryUndoCommand.Rename(
                                        targetId = targetId,
                                        isFolder = target is InventoryTarget.Folder,
                                        previousName = previousName,
                                        newName = updatedName,
                                    ),
                                    ctx.getString(R.string.inventory_undo_renamed, LocaleFormatters.isolateBidi(updatedName)),
                                    renameBlock,
                                )
                            } else {
                                runMutation("rename", renameBlock)
                            }
                        },
                        enabled = renameText.isNotBlank(),
                    ) { Text(stringResource(R.string.social_info_save)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { renamingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                ThemedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text(stringResource(R.string.social_info_new_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("inventory_rename_input"),
                )
            }
        }

        // Move Folder or Item Destination Picker Dialog
        movingTarget?.let { target ->
            val movingFolderId = (target as? InventoryTarget.Folder)?.folder?.id
            val currentParentId = when (target) {
                is InventoryTarget.Folder -> target.folder.parentId
                is InventoryTarget.Item -> target.item.parentId
            }
            val candidateFolders = remember(inv, movingFolderId) {
                inv.eligibleMoveTargets(movingFolderId)
            }
            InventoryDestinationFolderPickerDialog(
                title = stringResource(R.string.social_info_move_named, LocaleFormatters.isolateBidi(target.name)),
                inv = inv,
                worldInput = host.worldInput,
                candidateFolders = candidateFolders,
                currentParentId = currentParentId,
                disableCurrentParent = true,
                filterTestTag = "inventory_move_folder_filter",
                onSelectFolder = { dest ->
                    movingTarget = null
                    val moveBlock: suspend () -> Unit = {
                        when (target) {
                            is InventoryTarget.Folder -> host.session.moveInventoryFolderAsync(target.folder.id, dest.id)
                            is InventoryTarget.Item -> host.session.moveInventoryItemAsync(target.item.id, dest.id)
                        }
                    }
                    val prevParent = currentParentId
                    if (prevParent != null &&
                        prevParent != dest.id &&
                        inv.isValidDestinationFolder(
                            destinationFolderId = prevParent,
                            movingFolderId = movingFolderId,
                            allowTrash = false,
                        )
                    ) {
                        val targetId = when (target) {
                            is InventoryTarget.Folder -> target.folder.id
                            is InventoryTarget.Item -> target.item.id
                        }
                        runReversibleMutation(
                            "move",
                            InventoryUndoCommand.Move(
                                entries = listOf(
                                    InventoryUndoCommand.MovedEntry(
                                        id = targetId,
                                        isFolder = target is InventoryTarget.Folder,
                                        name = target.name,
                                        previousParentId = prevParent,
                                    ),
                                ),
                                destinationFolderId = dest.id,
                                destinationName = dest.name,
                            ),
                            ctx.getString(R.string.inventory_undo_moved, LocaleFormatters.isolateBidi(target.name)),
                            moveBlock,
                        )
                    } else {
                        runMutation("move", moveBlock)
                    }
                },
                onDismiss = { movingTarget = null },
            )
        }

        // Copy Item Destination Picker Dialog (reuses folder picker pattern)
        copyingTarget?.let { item ->
            val candidateFolders = remember(inv) {
                inv.eligibleMoveTargets(movingFolderId = null)
            }
            InventoryDestinationFolderPickerDialog(
                title = stringResource(R.string.social_info_copy_named, LocaleFormatters.isolateBidi(item.name)),
                inv = inv,
                worldInput = host.worldInput,
                candidateFolders = candidateFolders,
                currentParentId = item.parentId,
                filterTestTag = "inventory_copy_folder_filter",
                onSelectFolder = { dest ->
                    copyingTarget = null
                    val destLabel = dest.name.ifBlank { ctx.getString(R.string.inventory_picker_root_my_inventory) }
                    runMutation("copy") {
                        host.session.copyInventoryItemAsync(item.id, dest.id)
                        outfitNotice = ctx.getString(R.string.social_info_notice_copied_item, item.name, destLabel)
                    }
                },
                onDismiss = { copyingTarget = null },
            )
        }

        // Create Link Destination Picker Dialog
        linkingTarget?.let { item ->
            val candidateFolders = remember(inv) {
                inv.eligibleMoveTargets(movingFolderId = null)
            }
            InventoryDestinationFolderPickerDialog(
                title = stringResource(R.string.social_info_create_link_for, LocaleFormatters.isolateBidi(item.name)),
                inv = inv,
                worldInput = host.worldInput,
                candidateFolders = candidateFolders,
                currentParentId = item.parentId,
                filterTestTag = "inventory_link_folder_filter",
                onSelectFolder = { dest ->
                    linkingTarget = null
                    val destLabel = dest.name.ifBlank { ctx.getString(R.string.inventory_picker_root_my_inventory) }
                    runMutation("create link") {
                        host.session.createInventoryLinkAsync(item.id, dest.id)
                        outfitNotice = ctx.getString(R.string.social_info_notice_created_link, item.name, destLabel)
                    }
                },
                onDismiss = { linkingTarget = null },
            )
        }

        // Permanent Deletion Confirmation Dialog
        confirmPermanentDelete?.let { target ->
            val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                inv.activeWornItemIds(
                    wornWearables = wornWearables,
                    wornAttachmentIds = wornAttachmentIds,
                )
            }
            val wornBlocker = remember(inv, target, activeWornItemIds) {
                wornDeleteBlockerReason(inv, target, activeWornItemIds)
            }
            ThemedDialog(
                title = stringResource(R.string.social_info_delete_permanently),
                onDismissRequest = { confirmPermanentDelete = null },
                confirmButton = {
                    ThemedButton(
                        enabled = wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            confirmPermanentDelete = null
                            val preDeleteState = host.session.inventory.value
                            val liveBlocker = wornDeleteBlockerReason(
                                state = preDeleteState,
                                target = target,
                                activeWornItemIds = host.session.activeWornItemIds(preDeleteState),
                            )
                            if (liveBlocker != null) {
                                error = liveBlocker.toLocalizedMessage(ctx)
                                return@ThemedButton
                            }
                            runMutation("delete") {
                                when (target) {
                                    is InventoryTarget.Folder -> host.session.removeInventoryFolderAsync(target.folder.id)
                                    is InventoryTarget.Item -> host.session.removeInventoryItemAsync(target.item.id)
                                }
                                host.inventoryClipboard.value = when (target) {
                                    is InventoryTarget.Item ->
                                        InventoryClipboardPolicy.pruneOnItemsDeleted(host.inventoryClipboard.value, listOf(target.item.id), preDeleteState)

                                    is InventoryTarget.Folder ->
                                        InventoryClipboardPolicy.pruneOnFolderDeleted(
                                            preDeleteState,
                                            host.inventoryClipboard.value,
                                            target.folder.id,
                                        )
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_delete_permanently_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmPermanentDelete = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                if (wornBlocker != null) {
                    Text(
                        text = wornBlocker.toLocalizedMessage(),
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(stringResource(R.string.social_info_permanently_delete_named, LocaleFormatters.isolateBidi(target.name)))
                }
            }
        }

        // Empty Trash Confirmation Dialog
        if (confirmEmptyTrash && trashId != null) {
            val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                inv.activeWornItemIds(
                    wornWearables = wornWearables,
                    wornAttachmentIds = wornAttachmentIds,
                )
            }
            val wornBlocker = remember(inv, trashId, activeWornItemIds) {
                wornEmptyBlockerReason(
                    state = inv,
                    folderId = trashId,
                    fallbackFolderName = "Trash",
                    activeWornItemIds = activeWornItemIds,
                )
            }
            val trashDescendantCount = inv.trashDescendantCount()
            ThemedDialog(
                title = stringResource(R.string.social_info_empty_trash),
                onDismissRequest = { confirmEmptyTrash = false },
                modifier = Modifier.testTag("inventory_empty_trash_dialog"),
                confirmButton = {
                    ThemedButton(
                        enabled = wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            confirmEmptyTrash = false
                            val prePurgeState = host.session.inventory.value
                            val liveBlocker = wornEmptyBlockerReason(
                                state = prePurgeState,
                                folderId = trashId,
                                fallbackFolderName = "Trash",
                                activeWornItemIds = host.session.activeWornItemIds(prePurgeState),
                            )
                            if (liveBlocker != null) {
                                error = liveBlocker.toLocalizedMessage(ctx)
                                return@ThemedButton
                            }
                            runMutation("empty Trash") {
                                host.session.purgeInventoryFolderAsync(trashId)
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_empty_trash_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmEmptyTrash = false }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                if (wornBlocker != null) {
                    Text(
                        text = wornBlocker.toLocalizedMessage(),
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        if (trashDescendantCount > 0) {
                            pluralStringResource(
                                R.plurals.inventory_trash_empty_confirm_count,
                                trashDescendantCount,
                                trashDescendantCount,
                            )
                        } else {
                            stringResource(R.string.social_info_permanently_delete_all_folders_and)
                        },
                    )
                }
            }
        }

        // Empty Lost and Found Confirmation Dialog
        if (confirmEmptyLostAndFound && lostAndFoundId != null) {
            val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                inv.activeWornItemIds(
                    wornWearables = wornWearables,
                    wornAttachmentIds = wornAttachmentIds,
                )
            }
            val wornBlocker = remember(inv, lostAndFoundId, activeWornItemIds) {
                wornEmptyBlockerReason(
                    state = inv,
                    folderId = lostAndFoundId,
                    fallbackFolderName = "Lost And Found",
                    activeWornItemIds = activeWornItemIds,
                )
            }
            ThemedDialog(
                title = stringResource(R.string.social_info_empty_lost_and_found),
                onDismissRequest = { confirmEmptyLostAndFound = false },
                modifier = Modifier.testTag("inventory_empty_lost_and_found_dialog"),
                confirmButton = {
                    ThemedButton(
                        enabled = wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            confirmEmptyLostAndFound = false
                            val prePurgeState = host.session.inventory.value
                            val liveBlocker = wornEmptyBlockerReason(
                                state = prePurgeState,
                                folderId = lostAndFoundId,
                                fallbackFolderName = "Lost And Found",
                                activeWornItemIds = host.session.activeWornItemIds(prePurgeState),
                            )
                            if (liveBlocker != null) {
                                error = liveBlocker.toLocalizedMessage(ctx)
                                return@ThemedButton
                            }
                            runMutation("empty Lost and Found") {
                                host.session.purgeInventoryFolderAsync(lostAndFoundId)
                                host.inventoryClipboard.value = InventoryClipboardPolicy.pruneOnFolderDeleted(
                                    prePurgeState,
                                    host.inventoryClipboard.value,
                                    lostAndFoundId,
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_empty_lost_and_found_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmEmptyLostAndFound = false }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                if (wornBlocker != null) {
                    Text(
                        text = wornBlocker.toLocalizedMessage(),
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(stringResource(R.string.social_info_permanently_delete_all_lost_and_found))
                }
            }
        }
    }
}

private fun wornDeleteBlockerReason(
    state: InventoryState,
    target: InventoryTarget,
    activeWornItemIds: Set<UUID>,
): SessionNoticeReason? = when (target) {
    is InventoryTarget.Item ->
        if (target.item.id in activeWornItemIds) {
            SessionNoticeReason.WornItemCannotDelete(target.item.name.takeIf { it.isNotBlank() })
        } else {
            null
        }

    is InventoryTarget.Folder ->
        state.firstWornDescendantItem(target.folder.id, activeWornItemIds)?.let { worn ->
            SessionNoticeReason.AncestorContainsWornItem(
                folderName = target.folder.name,
                wornItemName = worn.name,
                action = WornItemBlockedAction.DELETE,
            )
        }
}

private fun wornEmptyBlockerReason(
    state: InventoryState,
    folderId: UUID,
    fallbackFolderName: String,
    activeWornItemIds: Set<UUID>,
): SessionNoticeReason? {
    val worn = state.firstWornDescendantItem(folderId, activeWornItemIds) ?: return null
    val folderName = state.folders[folderId]?.name?.takeIf { it.isNotBlank() } ?: fallbackFolderName
    return SessionNoticeReason.AncestorContainsWornItem(
        folderName = folderName,
        wornItemName = worn.name,
        action = WornItemBlockedAction.EMPTY,
    )
}

@Composable
private fun InventoryPreviewAndEditorModalsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    isOutfitSwapBusy: Boolean,
    items: List<InventoryItem>,
) {
    with(uiState) {
        // About Landmark Inspector Bottom Sheet
        confirmLandmarkTeleport?.let { landmark ->
            InventoryLandmarkInspectorSheet(
                landmark = landmark,
                inv = inv,
                host = host,
                onDismiss = { confirmLandmarkTeleport = null },
                onNotice = { message -> outfitNotice = message },
            )
        }

        // Notecard UTF-8 Reader Bottom Sheet (with embedded items copy, direct open, & SLurl extraction)
        readingNotecard?.let { notecard ->
            val resolvedNotecard = inv.resolveItem(notecard)
            val isNestedNotecard = notecard.parentId == Messages.NULL_UUID
            fun embeddedAsInventoryItem(embedded: NotecardEmbeddedItem): InventoryItem = InventoryItem(
                id = embedded.itemId,
                parentId = Messages.NULL_UUID,
                name = embedded.name,
                assetType = embedded.assetType,
                invType = if (embedded.invType >= 0) embedded.invType else embedded.assetType,
                description = embedded.description,
                assetId = embedded.assetId,
            )
            NotecardReaderBottomSheet(
                notecardKey = Triple(notecard.id, resolvedNotecard.assetId, notecardReloadNonce),
                title = resolvedNotecard.name,
                loading = notecardLoading,
                error = notecardError,
                body = notecardBody,
                embeddedItems = notecardEmbeddedItems,
                canEdit = !isNestedNotecard && InventoryActionLogic.canEditInventoryItem(inv, notecard),
                onDismiss = { readingNotecard = null },
                onRetryLoad = { notecardReloadNonce++ },
                onEdit = {
                    val currentBody = notecardBody ?: return@NotecardReaderBottomSheet
                    readingNotecard = null
                    notecardEditorMode = NotecardEditMode.Edit(
                        item = notecard,
                        initialText = currentBody,
                        embeddedItemsBlock = notecardEmbeddedItemsBlock,
                        embeddedItemCount = notecardEmbeddedItemCount,
                        embeddedItems = notecardEmbeddedItems,
                    )
                },
                onTeleportSlurl = { dest ->
                    readingNotecard = null
                    host.pendingTeleportPrompt.value = dest
                },
                onCopyItem = { embeddedItem ->
                    val _ = host.session.copyInventoryFromNotecardAsync(
                        notecardItemId = resolvedNotecard.id,
                        embeddedItem = embeddedItem,
                    )
                },
                onTeleportLandmark = { embeddedItem ->
                    confirmLandmarkTeleport = embeddedAsInventoryItem(embeddedItem)
                },
                onPreviewTexture = { embeddedItem ->
                    previewingTexture = embeddedAsInventoryItem(embeddedItem)
                },
                onPreviewSound = { embeddedItem ->
                    previewingMedia = embeddedAsInventoryItem(embeddedItem)
                },
                onOpenNotecard = { embeddedItem ->
                    readingNotecard = embeddedAsInventoryItem(embeddedItem)
                },
            )
        }

        // Inline Zoomable Texture Preview Modal
        previewingTexture?.let { texItem ->
            InventoryTexturePreviewDialog(
                host = host,
                item = texItem,
                onDismiss = { previewingTexture = null },
            )
        }

        // Dedicated Sound & Animation Preview Bottom Sheet
        previewingMedia?.let { mediaItem ->
            InventoryMediaPreviewSheet(
                item = mediaItem,
                inv = inv,
                host = host,
                onDismiss = { previewingMedia = null },
                onOpenMoreActions = { targetItem -> activeSheetTarget = InventoryTarget.Item(targetItem) },
                onAddAnimationToAo = { animItem -> addToAoItem = animItem },
            )
        }

        // Inventory LSL Script Editor Modal (compiles via UpdateScriptAgent)
        editingScript?.let { scriptItem ->
            val resolvedScript = inv.resolveItem(scriptItem)
            LslScriptEditorDialog(
                host = host,
                inventoryItem = resolvedScript,
                onDismiss = {
                    editingScript = null
                    editingScriptIsNewState.value = false
                },
                readOnly = !InventoryActionLogic.canEditInventoryItem(inv, scriptItem),
                isNewScript = editingScriptIsNewState.value,
            )
        }

        // Inventory Gesture Editor Modal (uploads via UpdateGestureAgentInventory)
        creatingGestureFolderId?.let { folderId ->
            GestureEditorDialog(
                host = host,
                mode = GestureEditMode.Create(folderId = folderId),
                onSaved = { creatingGestureFolderId = null },
                onDismiss = { creatingGestureFolderId = null },
            )
        }

        editingGestureItem?.let { gestureItem ->
            GestureEditorLoaderDialog(
                host = host,
                item = gestureItem,
                onDismiss = { editingGestureItem = null },
            )
        }

        // Standalone PBR Material Editor Modal (uploads via UpdateMaterialAgentInventory)
        creatingMaterialFolderId?.let { folderId ->
            MaterialEditorDialog(
                host = host,
                mode = MaterialEditMode.Create(folderId = folderId),
                onSaved = { savedName, isCopy ->
                    creatingMaterialFolderId = null
                    outfitNotice = ctx.getString(
                        if (isCopy) R.string.material_editor_saved_copy_notice else R.string.material_editor_saved_notice,
                        LocaleFormatters.isolateBidi(savedName),
                    )
                },
                onDismiss = { creatingMaterialFolderId = null },
            )
        }

        editingMaterialItem?.let { materialItem ->
            MaterialEditorDialog(
                host = host,
                mode = MaterialEditMode.Edit(item = materialItem),
                onSaved = { savedName, isCopy ->
                    editingMaterialItem = null
                    outfitNotice = ctx.getString(
                        if (isCopy) R.string.material_editor_saved_copy_notice else R.string.material_editor_saved_notice,
                        LocaleFormatters.isolateBidi(savedName),
                    )
                },
                onDismiss = { editingMaterialItem = null },
            )
        }

        // Loading / Error gate before opening NotecardEditorDialog for existing notecards
        editingNotecardItem?.let { card ->
            ThemedDialog(
                title = card.name,
                onDismissRequest = {
                    editingNotecardItem = null
                    editingNotecardError = null
                },
                modifier = Modifier.testTag("inventory_notecard_edit_load_modal"),
                confirmButton = {
                    if (editingNotecardError != null && !editingNotecardLoading) {
                        ThemedButton(
                            onClick = { editingNotecardReloadNonce++ },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_notecard_edit_retry"),
                        ) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = {
                            editingNotecardItem = null
                            editingNotecardError = null
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(R.string.social_info_close))
                    }
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp, max = 260.dp),
                ) {
                    when {
                        editingNotecardLoading -> {
                            LinkpointLoadingState(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                                layout = LinkpointLoadingLayout.Block,
                                label = stringResource(R.string.commerce_notecard_loading_label),
                            )
                        }

                        editingNotecardError != null -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { liveRegion = LiveRegionMode.Polite }
                                    .testTag("inventory_notecard_edit_load_error"),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Text(
                                    text = editingNotecardError!!,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Create / Edit Notecard Modal
        notecardEditorMode?.let { mode ->
            NotecardEditorDialog(
                host = host,
                mode = mode,
                onSaved = { updatedBody ->
                    notecardEditorMode = null
                    if (mode is NotecardEditMode.Edit) {
                        notecardBody = updatedBody
                    }
                },
                onDismiss = { notecardEditorMode = null },
            )
        }

        // Add Inventory Animation to Built-in Client-Side AO
        addToAoItem?.let { animItem ->
            AddAnimationToAoDialog(
                host = host,
                item = animItem,
                onDismiss = { addToAoItem = null },
            )
        }

        // Shared Attachment Point Picker (Add vs Replace)
        attachPickerItem?.let { pendingAttach ->
            val connState by host.session.state.collectAsStateWithLifecycle()
            val canAttach = connState == ConnectionState.CONNECTED && !isOutfitSwapBusy
            val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val sceneStructuralRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
            val pointBlockReason = remember(
                pendingAttach,
                rlvaEnabled,
                rlvaRestrictions,
                wornAttachmentIds,
                sceneStructuralRevision,
            ) {
                { ptId: Int, add: Boolean ->
                    host.session.queryRlvaAttachInventoryItemBlockReason(
                        item = pendingAttach,
                        attachmentPt = ptId,
                        add = add,
                    )?.formatLocalized(ctx)
                }
            }
            AttachmentPointPickerDialog(
                itemName = pendingAttach.name,
                onDismiss = { attachPickerItem = null },
                pointBlockReason = pointBlockReason,
                selectionEnabled = canAttach,
                onSelect = { encodedPt, ptName, add ->
                    if (!canAttach) return@AttachmentPointPickerDialog
                    val isLibraryItem = inv.isLibraryItem(inv.resolveItem(pendingAttach))
                    val result = host.session.attachInventoryItemResult(pendingAttach, encodedPt)
                    val noticeRes = if (add) R.string.social_info_notice_added_to_point else R.string.social_info_notice_attached_to_point
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                        ok.detail?.takeIf { isLibraryItem && it.isNotBlank() } ?: ctx.getString(noticeRes, pendingAttach.name, ptName)
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = ::showOutfitNotice,
                        onError = ::showOutfitError,
                    )
                    attachPickerItem = null
                },
            )
        }
    }
}

@Composable
private fun InventoryBulkActionDialogsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    uiScope: CoroutineScope,
    snack: SnackbarHostState,
    selectedTargets: List<InventoryTarget>,
    bulkCaps: InventoryBulkCapabilities,
    runBulkOperation: (String, String, Int, Boolean, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    runReversibleBulkOperation: (
        String,
        String,
        Int,
        Boolean,
        (BulkInventoryResult) -> InventoryUndoCommand?,
        suspend ((Int, Int) -> Unit) -> BulkInventoryResult,
    ) -> Unit,
) {
    val bulkVerbMoving = stringResource(R.string.inventory_bulk_verb_moving)
    val bulkVerbDeleting = stringResource(R.string.inventory_bulk_verb_deleting)
    val bulkVerbPurging = stringResource(R.string.inventory_bulk_verb_purging)
    val bulkVerbSharing = stringResource(R.string.inventory_bulk_verb_sharing)
    val bulkVerbRestoring = stringResource(R.string.inventory_bulk_verb_restoring)
    val bulkPastMoved = stringResource(R.string.inventory_bulk_past_moved)
    val bulkPastTrashed = stringResource(R.string.inventory_bulk_past_trashed)
    val bulkPastDeleted = stringResource(R.string.inventory_bulk_past_deleted)
    val bulkPastShared = stringResource(R.string.inventory_bulk_past_shared)
    val bulkPastRestored = stringResource(R.string.inventory_bulk_past_restored)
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
                        onClick = {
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
                            onClick = {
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
                }
            }
        }

        // Bulk Move Demos to Trash Confirmation Dialog (never permanently deletes)
        pendingDemoTrashPlan?.takeIf { !it.isEmpty }?.let { plan ->
            val count = plan.totalTrashableCount
            ThemedDialog(
                title = stringResource(R.string.inventory_demo_trash_dialog_title),
                onDismissRequest = { pendingDemoTrashPlan = null },
                modifier = Modifier.testTag("inventory_demo_trash_dialog"),
                confirmButton = {
                    ThemedButton(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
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
                                    val succeeded = snapshotEntries.filter { it.id !in result.failedIds }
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
                }
            }
        }

        // Bulk Delete to Trash Confirmation Dialog (single confirmation for the whole selection)
        if (confirmBulkDelete && selectedTargets.isNotEmpty() && bulkCaps.canMoveToTrash) {
            val count = selectedTargets.size
            ThemedDialog(
                title = stringResource(R.string.inventory_bulk_delete_title),
                onDismissRequest = { confirmBulkDelete = false },
                modifier = Modifier.testTag("inventory_bulk_delete_dialog"),
                confirmButton = {
                    ThemedButton(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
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
                                    val succeeded = snapshotEntries.filter { it.id !in result.failedIds }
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
                Text(pluralStringResource(R.plurals.inventory_bulk_delete_body, count, count))
            }
        }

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
                            enabled = bulkCaps.canDeletePermanently && wornBlocker == null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            onClick = {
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
                    if (wornBlocker != null) {
                        Text(
                            text = wornBlocker.toLocalizedMessage(),
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(pluralStringResource(R.plurals.inventory_bulk_permanent_delete_body, count, count))
                    }
                }
            }
        }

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
                onDismiss = { confirmUngroupFolder = null },
                onConfirm = {
                    confirmUngroupFolder = null
                    uiScope.launch {
                        if (ungroupFolder.id !in host.session.inventory.value.loaded) {
                            mutationBusy = true
                            error = null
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
                },
            )
        }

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
                )
            }
        }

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
                onSelectFolder = { dest ->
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
                            val succeeded = snapshotEntries.filter { it.id !in result.failedIds }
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
                onDismiss = { showBulkSharePicker = false },
                onConfirmShare = { recipientId, recipientName ->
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
                    if (isApplyingPermissions || request.itemIds.isEmpty()) return@InventoryBulkPermissionsSheet
                    permissionsCancelledByUser = false
                    val preApplySelection = selectionState
                    val totalCount = request.itemIds.size
                    val updatedBeforeCancel = AtomicInteger(0)
                    val lastProgressUpdateMs = AtomicLong(0L)
                    activePermissionsJob = uiScope.launch {
                        mutationBusy = true
                        bulkActionVerb = bulkVerbPermissions
                        bulkProgress = 0 to totalCount
                        bulkFailureDetails = emptyList()
                        error = null
                        canRetryInventoryLoad = false
                        lastFailedRefreshFolderId = null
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
                            if (permissionsCancelledByUser) {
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
                            activePermissionsJob = null
                            permissionsCancelledByUser = false
                            bulkProgress = null
                            bulkActionVerb = null
                            mutationBusy = false
                        }
                    }
                },
            )
        }
    }
}

internal enum class InventoryCreateMenuPage {
    ROOT,
    CLOTHES,
    BODY_PARTS,
    SETTINGS,
}

internal enum class InventorySettingsKind(
    @param:StringRes val labelRes: Int,
    val mutationLabel: String,
) {
    SKY(
        labelRes = R.string.inventory_create_new_sky,
        mutationLabel = "create sky settings",
    ),
    WATER(
        labelRes = R.string.inventory_create_new_water,
        mutationLabel = "create water settings",
    ),
    DAY_CYCLE(
        labelRes = R.string.inventory_create_new_day_cycle,
        mutationLabel = "create day cycle settings",
    ),
}

internal data class InventoryCreateMenuState(
    val folderId: UUID,
    val initialPage: InventoryCreateMenuPage = InventoryCreateMenuPage.ROOT,
)

@Composable
private fun InventoryCreateMenuHost(
    menuState: InventoryCreateMenuState?,
    inv: InventoryState,
    canCreateMaterial: Boolean = false,
    onDismiss: () -> Unit,
    onNewFolder: (UUID) -> Unit,
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit,
    onNewGesture: (UUID) -> Unit,
    onNewMaterial: (UUID) -> Unit = {},
    onCreateWearable: (UUID, WearableType) -> Unit,
    onCreateSettings: (UUID, InventorySettingsKind) -> Unit,
    onUploadLocalAsset: (UUID) -> Unit,
    onBulkUploadAssets: (UUID) -> Unit = {},
) {
    if (menuState == null) return
    val defaultInventoryName = stringResource(R.string.social_info_inventory_fallback)
    val folderName = inv.folders[menuState.folderId]?.name?.ifBlank { defaultInventoryName } ?: defaultInventoryName
    InventoryCreateMenuBottomSheet(
        folderId = menuState.folderId,
        folderName = folderName,
        initialPage = menuState.initialPage,
        onDismiss = onDismiss,
        onNewFolder = onNewFolder,
        onNewNotecard = onNewNotecard,
        onNewScript = onNewScript,
        onCreateWearable = onCreateWearable,
        onUploadLocalAsset = onUploadLocalAsset,
        onBulkUploadAssets = onBulkUploadAssets,
        onNewGesture = onNewGesture,
        canCreateMaterial = canCreateMaterial,
        onNewMaterial = onNewMaterial,
        onCreateSettings = onCreateSettings,
    )
}

@Composable
internal fun InventoryCreateFolderFromSelectionDialog(
    parentName: String,
    selectedCount: Int,
    folderName: String,
    onFolderNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    textFieldModifier: Modifier = Modifier,
) {
    ThemedDialog(
        title = stringResource(R.string.inventory_bulk_new_folder_title),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("inventory_bulk_new_folder_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = folderName.isNotBlank(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_bulk_new_folder_confirm"),
            ) { Text(stringResource(R.string.social_info_create)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_bulk_new_folder_cancel"),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = pluralStringResource(
                    R.plurals.inventory_bulk_new_folder_subtitle,
                    selectedCount,
                    LocaleFormatters.isolateBidi(parentName),
                    selectedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("inventory_bulk_new_folder_subtitle"),
            )
            ThemedTextField(
                value = folderName,
                onValueChange = onFolderNameChange,
                label = { Text(stringResource(R.string.social_info_folder_name)) },
                singleLine = true,
                modifier = textFieldModifier
                    .fillMaxWidth()
                    .testTag("inventory_bulk_new_folder_name_input"),
            )
        }
    }
}

@Composable
internal fun InventoryUngroupFolderDialog(
    folderName: String,
    parentName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedDialog(
        title = stringResource(R.string.inventory_ungroup_folder),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("inventory_ungroup_folder_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_ungroup_folder_confirm"),
            ) { Text(stringResource(R.string.inventory_ungroup_folder_confirm)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_ungroup_folder_cancel"),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        Text(
            text = stringResource(
                R.string.inventory_ungroup_folder_body,
                LocaleFormatters.isolateBidi(folderName),
                LocaleFormatters.isolateBidi(parentName),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("inventory_ungroup_folder_body"),
        )
    }
}
