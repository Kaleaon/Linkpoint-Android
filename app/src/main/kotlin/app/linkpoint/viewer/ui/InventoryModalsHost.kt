package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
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
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.data.rlvaEnabled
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
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

internal data class InventoryMutationGateState(
    val isConnected: Boolean = true,
    val isBusy: Boolean = false,
) {
    val canMutate: Boolean
        get() = isConnected && !isBusy
}

@Composable
internal fun InventoryMutationGateState.statusMessage(): String? = when {
    !isConnected -> stringResource(R.string.inventory_mutation_offline_notice)
    isBusy -> stringResource(R.string.inventory_mutation_busy_notice)
    else -> null
}

@Composable
internal fun InventoryMutationGateNotice(
    gateState: InventoryMutationGateState,
    modifier: Modifier = Modifier,
) {
    val message = gateState.statusMessage() ?: return
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("inventory_mutation_gate_notice"),
    )
}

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
    effectiveActiveSmartCollectionId: String? = null,
    onToggleSmartCollection: (InventorySmartCollection) -> Unit = {},
    onManageSmartCollection: (InventorySmartCollection) -> Unit = {},
) {
    val sessionCapabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewNote()
    }
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val mutationGate = remember(connectionState, uiState.mutationBusy) {
        InventoryMutationGateState(
            isConnected = connectionState == ConnectionState.CONNECTED,
            isBusy = uiState.mutationBusy,
        )
    }
    val canCreateMaterial = remember(sessionCapabilities) {
        InventoryActionLogic.hasUpdateMaterialCapability(sessionCapabilities)
    }
    with(uiState) {
        InventoryCreateMenuHost(
            menuState = createMenuStateHolder.value,
            inv = inv,
            canCreateMaterial = canCreateMaterial,
            mutationGate = mutationGate,
            onDismiss = { createMenuStateHolder.value = null },
            onNewFolder = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                newFolderName = ""
                createFolderParentId = folderId
            },
            onNewNotecard = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                if (!rlvaAllowsViewNote) {
                    outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                } else {
                    notecardEditorMode = NotecardEditMode.Create(folderId)
                }
            },
            onNewScript = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                runMutation("create script") {
                    val created = host.session.createScriptAsync(folderId = folderId)
                    if (host.rlvaEnabled.value && !host.session.rlva.canViewScript()) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewscript_restricted)
                    } else {
                        editingScriptIsNewState.value = true
                        editingScript = created
                    }
                }
            },
            onNewGesture = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                creatingGestureFolderId = folderId
            },
            onNewMaterial = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                creatingMaterialFolderId = folderId
            },
            onCreateWearable = { folderId, wearableType ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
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
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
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
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
                createMenuStateHolder.value = null
                uploadTargetFolderId = folderId
                launchBulkPickerOnOpen = false
                showAssetUpload = true
            },
            onBulkUploadAssets = { folderId ->
                if (!mutationGate.canMutate) return@InventoryCreateMenuHost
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
            effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
            onToggleSmartCollection = onToggleSmartCollection,
            onManageSmartCollection = onManageSmartCollection,
        )
        InventorySmartCollectionAndTagModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            filterState = filterState,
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
        InventoryHygieneSheetHost(
            visible = showInventoryHygieneSheet,
            host = host,
            inv = inv,
            crawlProgress = crawlProgress,
            isConnected = mutationGate.isConnected,
            isMutationBusy = uiState.mutationBusy,
            onJumpToFolder = { folder ->
                showInventoryHygieneSheet = false
                applyFindOriginalResolution(
                    FindOriginalResolution.Resolved(
                        targetId = folder.id,
                        isFolder = true,
                        isLibrary = false,
                        navigationPath = inv.navigationPathTo(folder.id),
                    ),
                )
            },
            onJumpToItem = { item ->
                showInventoryHygieneSheet = false
                val isLibrary = inv.isLibraryItem(item) || inv.isLibraryFolder(item.parentId)
                applyFindOriginalResolution(
                    FindOriginalResolution.Resolved(
                        targetId = item.id,
                        isFolder = false,
                        isLibrary = isLibrary,
                        navigationPath = inv.navigationPathTo(item.parentId),
                    ),
                )
            },
            onDismiss = { showInventoryHygieneSheet = false },
            runReversibleBulkOperation = runReversibleBulkOperation,
        )
        InventoryOrganizeDialogsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            uiScope = uiScope,
            mutationGate = mutationGate,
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
            isConnected = mutationGate.isConnected,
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
            mutationGate = mutationGate,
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
    mutationGate: InventoryMutationGateState,
    trashId: UUID?,
    lostAndFoundId: UUID?,
    runMutation: (String, suspend () -> Unit) -> Unit,
    runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit,
    folders: List<InventoryFolder>,
) {
    with(uiState) {
        confirmApplySettingsParcel?.let { settingsItem ->
            val parcel by host.session.parcel.collectAsStateWithLifecycle()
            val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
            val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
                !host.session.rlva.canSetEnvironment()
            }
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
                        enabled = mutationGate.canMutate && !envLockedByRlva,
                        onClick = {
                            if (!mutationGate.canMutate) return@ThemedButton
                            if (!host.session.rlva.canSetEnvironment()) {
                                confirmApplySettingsParcel = null
                                outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                                return@ThemedButton
                            }
                            val targetParcelId = parcel?.localId
                            confirmApplySettingsParcel = null
                            val resolved = inv.resolveItem(settingsItem)
                            val assetId = resolved.assetId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                            if (targetParcelId == null) {
                                outfitNotice = ctx.getString(R.string.social_info_notice_no_active_parcel)
                            } else if (assetId == null) {
                                outfitNotice = ctx.getString(R.string.social_info_notice_invalid_settings_uuid)
                            } else {
                                runMutation("apply parcel settings") {
                                    try {
                                        val applied = host.session.applySettingsAssetToGrid(assetId, parcelLocalId = targetParcelId)
                                        if (applied != null) {
                                            host.auroraWeather.setPhototoolsSkyPreset(preset = "Region", activeAssetId = null)
                                            outfitNotice = ctx.getString(
                                                R.string.social_info_notice_applied_settings_parcel,
                                                settingsItem.name,
                                                parcelName,
                                            )
                                        } else {
                                            outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                                        }
                                    } catch (e: CancellationException) {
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
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        stringResource(
                            R.string.inventory_settings_confirm_parcel_body,
                            LocaleFormatters.isolateBidi(settingsItem.name),
                            LocaleFormatters.isolateBidi(parcelName),
                        ),
                    )
                    if (envLockedByRlva) {
                        Text(
                            text = stringResource(R.string.world_phototools_sky_env_locked_rlva),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("inventory_settings_parcel_rlva_notice"),
                        )
                    }
                    InventoryMutationGateNotice(gateState = mutationGate)
                }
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
                mutationGate = mutationGate,
                onDismiss = { sharingTarget = null },
                onConfirmShare = { recipientId, recipientName ->
                    if (!mutationGate.canMutate) return@ResidentPickerDialog
                    sharingTarget = null
                    when (target) {
                        is InventoryTarget.Item -> {
                            runMutation("share item") {
                                try {
                                    val _ = host.session.shareInventoryItem(target.item.id, recipientId, recipientName)
                                    outfitNotice = shareSuccessTemplate.replace("%s", recipientName)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.toUserFacingError(ctx, fallbackMessage = shareFailedMsg)
                                }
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
                    if (!mutationGate.canMutate) return@InventoryPropertiesSheet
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
                mutationGate = mutationGate,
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
                            if (!mutationGate.canMutate) return@ThemedButton
                            val nameToCreate = newFolderName
                            createFolderParentId = null
                            runMutation("create folder") {
                                host.session.createInventoryFolderAsync(parentId, nameToCreate)
                            }
                        },
                        enabled = mutationGate.canMutate && newFolderName.isNotBlank(),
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
                    InventoryMutationGateNotice(gateState = mutationGate)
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
                            if (!mutationGate.canMutate) return@ThemedButton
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
                        enabled = mutationGate.canMutate && renameText.isNotBlank(),
                    ) { Text(stringResource(R.string.social_info_save)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { renamingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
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
                    InventoryMutationGateNotice(gateState = mutationGate)
                }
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
                enabled = mutationGate.canMutate,
                statusNotice = mutationGate.statusMessage(),
                onSelectFolder = { dest ->
                    if (!mutationGate.canMutate) return@InventoryDestinationFolderPickerDialog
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
                enabled = mutationGate.canMutate,
                statusNotice = mutationGate.statusMessage(),
                onSelectFolder = { dest ->
                    if (!mutationGate.canMutate) return@InventoryDestinationFolderPickerDialog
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
                enabled = mutationGate.canMutate,
                statusNotice = mutationGate.statusMessage(),
                onSelectFolder = { dest ->
                    if (!mutationGate.canMutate) return@InventoryDestinationFolderPickerDialog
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
                        enabled = mutationGate.canMutate && wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            if (!mutationGate.canMutate) return@ThemedButton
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
                                val removedTagIds = when (target) {
                                    is InventoryTarget.Item -> setOf(target.item.id)

                                    is InventoryTarget.Folder -> collectSubtreeEntryIds(
                                        state = preDeleteState,
                                        folderId = target.folder.id,
                                        includeRootFolder = true,
                                    )
                                }
                                pruneOrphanedInventoryTagsAsync(
                                    host = host,
                                    removedIds = removedTagIds,
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_delete_permanently_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmPermanentDelete = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    if (wornBlocker != null) {
                        Text(
                            text = wornBlocker.toLocalizedMessage(),
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(stringResource(R.string.social_info_permanently_delete_named, LocaleFormatters.isolateBidi(target.name)))
                    }
                    InventoryMutationGateNotice(gateState = mutationGate)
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
                        enabled = mutationGate.canMutate && wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            if (!mutationGate.canMutate) return@ThemedButton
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
                                val removedTagIds = collectSubtreeEntryIds(
                                    state = prePurgeState,
                                    folderId = trashId,
                                    includeRootFolder = false,
                                )
                                pruneOrphanedInventoryTagsAsync(
                                    host = host,
                                    removedIds = removedTagIds,
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_empty_trash_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmEmptyTrash = false }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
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
                    InventoryMutationGateNotice(gateState = mutationGate)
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
                        enabled = mutationGate.canMutate && wornBlocker == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        onClick = {
                            if (!mutationGate.canMutate) return@ThemedButton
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
                                val removedTagIds = collectSubtreeEntryIds(
                                    state = prePurgeState,
                                    folderId = lostAndFoundId,
                                    includeRootFolder = false,
                                )
                                pruneOrphanedInventoryTagsAsync(
                                    host = host,
                                    removedIds = removedTagIds,
                                )
                            }
                        },
                    ) { Text(stringResource(R.string.social_info_empty_lost_and_found_2)) }
                },
                dismissButton = {
                    ThemedButton(onClick = { confirmEmptyLostAndFound = false }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    if (wornBlocker != null) {
                        Text(
                            text = wornBlocker.toLocalizedMessage(),
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(stringResource(R.string.social_info_permanently_delete_all_lost_and_found))
                    }
                    InventoryMutationGateNotice(gateState = mutationGate)
                }
            }
        }
    }
}

internal fun wornDeleteBlockerReason(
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
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    items: List<InventoryItem>,
) {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewNote()
    }
    with(uiState) {
        val rlvaTextureViewLocked = rememberRlvaTextureViewLocked(host)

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
                canEdit = !isNestedNotecard && rlvaAllowsViewNote && InventoryActionLogic.canEditInventoryItem(inv, notecard),
                onDismiss = { readingNotecard = null },
                onRetryLoad = { notecardReloadNonce++ },
                onEdit = {
                    if (!rlvaAllowsViewNote) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                        return@NotecardReaderBottomSheet
                    }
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
                onPreviewTexture = if (rlvaTextureViewLocked) {
                    null
                } else {
                    { embeddedItem ->
                        if (!host.rlvaEnabled.value || host.session.rlva.canViewTexture()) {
                            previewingTexture = embeddedAsInventoryItem(embeddedItem)
                        }
                    }
                },
                onPreviewSound = { embeddedItem ->
                    previewingMedia = embeddedAsInventoryItem(embeddedItem)
                },
                onOpenNotecard = { embeddedItem ->
                    if (!rlvaAllowsViewNote) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                    } else {
                        readingNotecard = embeddedAsInventoryItem(embeddedItem)
                    }
                },
                translationController = host.chatTranslationController,
                documentAudioReader = host.documentAudioReader,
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
                        .adaptiveViewportMaxHeight(
                            viewportFraction = 0.35f,
                            minHeight = 100.dp,
                            minCapFloor = 100.dp,
                            fallbackMaxHeight = 260.dp,
                        ),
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
            val canAttach = isConnected && !isOutfitSwapBusy
            val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val sceneStructuralRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
            val occupancySnapshot = remember(wornAttachmentIds, sceneStructuralRevision, inv) {
                host.session.attachmentOccupancySnapshot()
            }
            val defaultReplacePreview = remember(pendingAttach, wornAttachmentIds, sceneStructuralRevision, inv) {
                host.session.previewAttachConflict(
                    item = pendingAttach,
                    attachmentPt = 0,
                    add = false,
                )
            }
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
                onDismiss = {
                    attachPickerItem = null
                    attachPickerInitialFilter = AttachmentPointFilter.ALL
                },
                pointBlockReason = pointBlockReason,
                selectionEnabled = canAttach,
                occupancySnapshot = occupancySnapshot,
                defaultReplacePreview = defaultReplacePreview,
                initialFilter = attachPickerInitialFilter,
                onSelect = { encodedPt, ptName, add ->
                    if (!canAttach) return@AttachmentPointPickerDialog
                    val basePt = encodedPt and 0x7F
                    val preview = host.session.previewAttachConflict(
                        item = pendingAttach,
                        attachmentPt = basePt,
                        add = add,
                    )
                    if (shouldOpenPickerAttachConflictSheet(basePt, preview, defaultReplacePreview)) {
                        attachPickerItem = null
                        attachPickerInitialFilter = AttachmentPointFilter.ALL
                        pendingAttachConflict = preview
                        return@AttachmentPointPickerDialog
                    }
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
                    attachPickerInitialFilter = AttachmentPointFilter.ALL
                },
            )
        }

        // Conditional Attachment Conflict & 38-Item Cap Resolver Sheet
        pendingAttachConflict?.let { conflict ->
            val canAttach = isConnected && !isOutfitSwapBusy
            val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
            val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
            val sceneStructuralRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
            val occupancySnapshot = remember(wornAttachmentIds, sceneStructuralRevision, inv) {
                host.session.attachmentOccupancySnapshot()
            }
            val addStackBlockReason = remember(
                conflict,
                rlvaEnabled,
                rlvaRestrictions,
                wornAttachmentIds,
                sceneStructuralRevision,
            ) {
                host.session.queryRlvaAttachInventoryItemBlockReason(
                    item = conflict.item,
                    attachmentPt = conflict.targetPointId,
                    add = true,
                )?.formatLocalized(ctx)
            }
            val replaceBlockReason = remember(
                conflict,
                rlvaEnabled,
                rlvaRestrictions,
                wornAttachmentIds,
                sceneStructuralRevision,
            ) {
                host.session.queryRlvaAttachInventoryItemBlockReason(
                    item = conflict.item,
                    attachmentPt = conflict.targetPointId,
                    add = false,
                )?.formatLocalized(ctx)
            }
            val detachBlockReasonForItem = remember(
                rlvaEnabled,
                rlvaRestrictions,
                wornAttachmentIds,
                sceneStructuralRevision,
            ) {
                { itemId: UUID, pointName: String ->
                    host.session.queryRlvaDetachBlockReason(
                        itemId = itemId,
                        rawPointName = pointName,
                    )?.formatLocalized(ctx)
                }
            }
            AttachmentConflictResolverSheet(
                preview = conflict,
                currentSnapshot = occupancySnapshot,
                canMutate = canAttach,
                addStackBlockReason = addStackBlockReason,
                replaceBlockReason = replaceBlockReason,
                detachBlockReasonForItem = detachBlockReasonForItem,
                onDismiss = { pendingAttachConflict = null },
                onAddStack = {
                    pendingAttachConflict = null
                    val isLibraryItem = inv.isLibraryItem(inv.resolveItem(conflict.item))
                    val result = host.session.attachInventoryItemResult(
                        item = conflict.item,
                        attachmentPt = conflict.targetPointId,
                        add = true,
                    )
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                        ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                            ?: ctx.getString(R.string.social_info_notice_added_item, conflict.item.name)
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = ::showOutfitNotice,
                        onError = ::showOutfitError,
                    )
                },
                onPickFreeSlot = {
                    pendingAttachConflict = null
                    attachPickerInitialFilter = AttachmentPointFilter.FREE_ONLY
                    attachPickerItem = conflict.item
                },
                onConfirmReplace = {
                    pendingAttachConflict = null
                    val isLibraryItem = inv.isLibraryItem(inv.resolveItem(conflict.item))
                    val result = host.session.attachInventoryItemResult(
                        item = conflict.item,
                        attachmentPt = conflict.targetPointId,
                        add = false,
                    )
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                        ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                            ?: ctx.getString(R.string.social_info_notice_attached_item, conflict.item.name)
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = ::showOutfitNotice,
                        onError = ::showOutfitError,
                    )
                },
                onDetachWornItem = { entry, pointName ->
                    val res = if (entry.localId != null && inv.findItem(entry.itemId) == null) {
                        host.session.detachWornObjectResult(entry.localId!!, pointName)
                    } else {
                        host.session.detachInventoryItemResult(entry.itemId, pointName)
                    }
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, res) {
                        ctx.getString(R.string.outfits_item_detached, entry.name)
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = ::showOutfitNotice,
                        onError = ::showOutfitError,
                    )
                },
                onRetryAttach = {
                    pendingAttachConflict = null
                    val isLibraryItem = inv.isLibraryItem(inv.resolveItem(conflict.item))
                    val result = host.session.attachInventoryItemResult(
                        item = conflict.item,
                        attachmentPt = conflict.targetPointId,
                        add = conflict.add,
                    )
                    val noticeRes = if (conflict.add) R.string.social_info_notice_added_item else R.string.social_info_notice_attached_item
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                        ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                            ?: ctx.getString(noticeRes, conflict.item.name)
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = ::showOutfitNotice,
                        onError = ::showOutfitError,
                    )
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
    mutationGate: InventoryMutationGateState,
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
    val dialogs = InventoryBulkDialogsContext(
        host = host,
        ctx = ctx,
        uiState = uiState,
        inv = inv,
        uiScope = uiScope,
        snack = snack,
        selectedTargets = selectedTargets,
        bulkCaps = bulkCaps,
        mutationGate = mutationGate,
        bulkVerbMoving = bulkVerbMoving,
        bulkVerbDeleting = bulkVerbDeleting,
        bulkVerbPurging = bulkVerbPurging,
        bulkVerbSharing = bulkVerbSharing,
        bulkVerbRestoring = bulkVerbRestoring,
        bulkPastMoved = bulkPastMoved,
        bulkPastTrashed = bulkPastTrashed,
        bulkPastDeleted = bulkPastDeleted,
        bulkPastShared = bulkPastShared,
        bulkPastRestored = bulkPastRestored,
        runBulkOperation = runBulkOperation,
        runReversibleBulkOperation = runReversibleBulkOperation,
    )
    InventoryNoCopyRestoreGuardDialog(dialogs)
    InventoryBulkMoveDemosDialog(dialogs)
    InventoryBulkDeleteToTrashDialog(dialogs)
    InventoryBulkPermanentDeleteDialog(dialogs)
    InventoryUngroupFolderDialog(dialogs)
    InventoryBulkCreateFolderDialog(dialogs)
    InventoryBulkMovePickerDialog(dialogs)
    InventoryBulkSharePickerDialog(dialogs)
    InventoryBulkPermissionsSheetHost(dialogs)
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
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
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
        mutationGate = mutationGate,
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
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    ThemedDialog(
        title = stringResource(R.string.inventory_bulk_new_folder_title),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("inventory_bulk_new_folder_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (mutationGate.canMutate && folderName.isNotBlank()) {
                        onConfirm()
                    }
                },
                enabled = mutationGate.canMutate && folderName.isNotBlank(),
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
            InventoryMutationGateNotice(gateState = mutationGate)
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
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    ThemedDialog(
        title = stringResource(R.string.inventory_ungroup_folder),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("inventory_ungroup_folder_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = mutationGate.canMutate,
                onClick = {
                    if (mutationGate.canMutate) {
                        onConfirm()
                    }
                },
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
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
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
            InventoryMutationGateNotice(gateState = mutationGate)
        }
    }
}
