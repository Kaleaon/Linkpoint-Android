package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun InventoryContextualActionSheetHost(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    isOutfitSwapBusy: Boolean,
    crawlProgress: InventoryCrawlProgress,
    uiScope: CoroutineScope,
    filterState: InventoryFilterState,
    hasPersistedLastLogoff: Boolean,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    applyFindOriginalResolution: (FindOriginalResolution) -> Unit,
    runMutation: (String, suspend () -> Unit) -> Unit,
    runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit = { label, _, _, block ->
        runMutation(label, block)
    },
    onPasteClipboard: (InventoryFolder) -> Unit,
    onPasteClipboardAsLink: (InventoryFolder) -> Unit,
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
    with(uiState) {
        if (showFilterSheet) {
            InventoryFilterSheetHost(
                uiState = uiState,
                filterState = filterState,
                hasPersistedLastLogoff = hasPersistedLastLogoff,
                clearActiveSelection = clearActiveSelection,
                clearSearchAndFilters = clearSearchAndFilters,
                effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
                onToggleSmartCollection = onToggleSmartCollection,
                onManageSmartCollection = onManageSmartCollection,
            )
        }

        // Long-press / More contextual ModalBottomSheet for folders & items
        activeSheetTarget?.let { target ->
            val clipboard = LocalClipboard.current
            val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
            val itemActionController = rememberInventoryItemActionController(host)
            val slurlCopiedMsg = stringResource(FeatureInventoryR.string.world_places_slurl_copied)
            val unresolvedLandmarkMsg = stringResource(UiComponentsR.string.world_places_landmark_unresolved)
            val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
            val handlers = remember(
                host,
                ctx,
                uiState,
                inv,
                isOutfitSwapBusy,
                crawlProgress,
                uiScope,
                clipboard,
                itemActionController,
                slurlCopiedMsg,
                unresolvedLandmarkMsg,
                disconnectedMsg,
                applyFindOriginalResolution,
                runMutation,
                runReversibleMutation,
                onPasteClipboard,
                onPasteClipboardAsLink,
            ) {
                InventoryContextualActionHandlers(
                    host = host,
                    ctx = ctx,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = isOutfitSwapBusy,
                    crawlProgress = crawlProgress,
                    uiScope = uiScope,
                    clipboard = clipboard,
                    itemActionController = itemActionController,
                    slurlCopiedMsg = slurlCopiedMsg,
                    unresolvedLandmarkMsg = unresolvedLandmarkMsg,
                    disconnectedMsg = disconnectedMsg,
                    applyFindOriginalResolution = applyFindOriginalResolution,
                    runMutation = runMutation,
                    runReversibleMutation = runReversibleMutation,
                    onPasteClipboard = onPasteClipboard,
                    onPasteClipboardAsLink = onPasteClipboardAsLink,
                )
            }
            InventoryActionBottomSheet(
                target = target,
                inv = inv,
                host = host,
                mutationBusy = mutationBusy,
                isCrowdDietActive = crowdDietState.active,
                otherPaneTarget = otherPaneTarget,
                onMoveToOtherPane = onMoveTargetToOtherPane?.let { handler ->
                    { targetToMove, dest ->
                        activeSheetTarget = null
                        handler(targetToMove, dest)
                    }
                },
                onCopyToOtherPane = onCopyItemToOtherPane?.let { handler ->
                    { itemToCopy, dest ->
                        activeSheetTarget = null
                        handler(itemToCopy, dest)
                    }
                },
                onPasteLinkToOtherPane = onPasteLinkItemToOtherPane?.let { handler ->
                    { itemToLink, dest ->
                        activeSheetTarget = null
                        handler(itemToLink, dest)
                    }
                },
                onDismiss = { activeSheetTarget = null },
                onPrimaryLandmarkTeleport = { item ->
                    activeSheetTarget = null
                    confirmLandmarkTeleport = item
                },
                onAboutLandmark = { item ->
                    activeSheetTarget = null
                    confirmLandmarkTeleport = item
                },
                onShowLandmarkOnMap = handlers::showLandmarkOnMap,
                onCopyLandmarkSlurl = handlers::copyLandmarkSlurl,
                onToggleLandmarkFavorite = handlers::toggleLandmarkFavorite,
                onToggleWearableFavorite = handlers::toggleWearableFavorite,
                onPrimaryReadNotecard = handlers::readNotecard,
                onPreviewTexture = { item ->
                    activeSheetTarget = null
                    previewingTexture = item
                },
                onPreviewMedia = { item ->
                    activeSheetTarget = null
                    previewingMedia = item
                },
                onEditNotecard = handlers::editNotecard,
                onOpenScript = handlers::openScript,
                onEditGesture = { item ->
                    activeSheetTarget = null
                    editingGestureItem = item
                },
                onOpenMaterial = { item ->
                    activeSheetTarget = null
                    editingMaterialItem = item
                },
                onNewNotecard = handlers::newNotecard,
                onNewScript = handlers::newScript,
                onNewGesture = { folderId ->
                    activeSheetTarget = null
                    creatingGestureFolderId = folderId
                },
                onNewMaterial = { folderId ->
                    activeSheetTarget = null
                    creatingMaterialFolderId = folderId
                },
                onNewClothes = { folderId ->
                    activeSheetTarget = null
                    createMenuStateHolder.value = InventoryCreateMenuState(
                        folderId = folderId,
                        initialPage = InventoryCreateMenuPage.CLOTHES,
                    )
                },
                onNewBodyParts = { folderId ->
                    activeSheetTarget = null
                    createMenuStateHolder.value = InventoryCreateMenuState(
                        folderId = folderId,
                        initialPage = InventoryCreateMenuPage.BODY_PARTS,
                    )
                },
                onNewSettings = { folderId ->
                    activeSheetTarget = null
                    createMenuStateHolder.value = InventoryCreateMenuState(
                        folderId = folderId,
                        initialPage = InventoryCreateMenuPage.SETTINGS,
                    )
                },
                onWearFolderOutfit = handlers::wearFolderOutfit,
                onTryOnFolderOutfit = handlers::tryOnFolderOutfit,
                onRemoveFolderOutfit = handlers::removeFolderOutfit,
                onOpenAttachmentPicker = { item ->
                    activeSheetTarget = null
                    attachPickerInitialFilter = AttachmentPointFilter.ALL
                    attachPickerItem = item
                },
                onAttachConflict = { preview ->
                    activeSheetTarget = null
                    pendingAttachConflict = preview
                },
                onOutfitNotice = ::showOutfitNotice,
                onOutfitError = ::showOutfitError,
                onUnpackBox = { item ->
                    if (host.unpackProgress.value !is UnpackProgressState.Working) {
                        activeSheetTarget = null
                        host.unpackBoxItem(item)
                    }
                },
                onUnpackAndTryOnBox = { item ->
                    if (host.crowdDietState.value.active) {
                        showOutfitError(ctx.getString(FeatureInventoryR.string.try_on_notice_crowd_diet_active))
                    } else if (host.unpackProgress.value !is UnpackProgressState.Working) {
                        activeSheetTarget = null
                        host.unpackBoxItem(item, alsoTryOn = true)
                    }
                },
                onRezItem = handlers::rezItem,
                onRestoreToLastPosition = handlers::restoreToLastPosition,
                onAddAnimationToAo = { item ->
                    activeSheetTarget = null
                    addToAoItem = item
                },
                onCreateSubfolder = { parentId ->
                    activeSheetTarget = null
                    newFolderName = ""
                    createFolderParentId = parentId
                },
                onUngroupFolder = { folder ->
                    activeSheetTarget = null
                    confirmUngroupFolder = folder
                },
                onRename = { t ->
                    activeSheetTarget = null
                    renameText = t.name
                    renamingTarget = t
                },
                onMove = { t ->
                    activeSheetTarget = null
                    movingTarget = t
                },
                onCopy = { item ->
                    activeSheetTarget = null
                    copyingTarget = item
                },
                onCopyToSuitcase = { item, suitcaseId ->
                    handlers.copyToSpecialFolder(
                        item = item,
                        destinationId = suitcaseId,
                        mutationLabel = "copy to My Suitcase",
                        noticeResId = FeatureInventoryR.string.inventory_copied_to_suitcase_notice,
                    )
                },
                onMoveToSuitcase = { item, suitcaseId ->
                    handlers.moveToSpecialFolder(
                        item = item,
                        destinationId = suitcaseId,
                        mutationLabel = "move to My Suitcase",
                        defaultDestinationName = "My Suitcase",
                        noticeResId = FeatureInventoryR.string.inventory_moved_to_suitcase_notice,
                    )
                },
                onCopyToMarketplace = { item, marketplaceId ->
                    handlers.copyToSpecialFolder(
                        item = item,
                        destinationId = marketplaceId,
                        mutationLabel = "copy to Marketplace Listings",
                        noticeResId = FeatureInventoryR.string.inventory_copied_to_marketplace_notice,
                    )
                },
                onMoveToMarketplace = { item, marketplaceId ->
                    handlers.moveToSpecialFolder(
                        item = item,
                        destinationId = marketplaceId,
                        mutationLabel = "move to Marketplace Listings",
                        defaultDestinationName = "Marketplace Listings",
                        noticeResId = FeatureInventoryR.string.inventory_moved_to_marketplace_notice,
                    )
                },
                onCopyToClipboard = handlers::copyToClipboard,
                onPasteIntoFolder = handlers::pasteIntoFolder,
                onPasteLinkIntoFolder = handlers::pasteLinkIntoFolder,
                onShare = { t ->
                    activeSheetTarget = null
                    sharingTarget = t
                },
                onFindOriginal = handlers::findOriginal,
                onFindAllLinks = handlers::findAllLinks,
                onReplaceLinks = handlers::replaceLinks,
                onCleanupBrokenLinks = {
                    activeSheetTarget = null
                    linkManagerRequest = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.BROKEN_LINKS,
                        source = null,
                    )
                },
                onProperties = { item ->
                    activeSheetTarget = null
                    propertiesFeedback = AsyncActionFeedback.Idle
                    propertiesItem = item
                },
                onCopyAssetUuid = handlers::copyAssetUuid,
                onToggleProtection = { folder, protect ->
                    val _ = host.setFolderProtected(folder.id, protect)
                },
                onCreateLink = { item ->
                    activeSheetTarget = null
                    linkingTarget = item
                },
                onRestoreFromTrash = handlers::restoreFromTrash,
                onMoveToTrash = handlers::moveToTrash,
                onDeletePermanentlyRequest = { t ->
                    activeSheetTarget = null
                    confirmPermanentDelete = t
                },
                onEmptyTrashRequest = {
                    activeSheetTarget = null
                    confirmEmptyTrash = true
                },
                onEmptyLostAndFoundRequest = {
                    activeSheetTarget = null
                    confirmEmptyLostAndFound = true
                },
                onApplySettingsLocally = handlers::applySettingsLocally,
                onApplySettingsToParcelRequest = handlers::applySettingsToParcelRequest,
                onOpenSettingsInEepEditor = handlers::openSettingsInEepEditor,
                onUseSharedEnvironment = handlers::useSharedEnvironment,
                onCallingCardViewProfile = { creatorId, displayName ->
                    activeSheetTarget = null
                    host.openProfile(creatorId, displayName)
                },
                onCallingCardSendIm = { creatorId, displayName ->
                    activeSheetTarget = null
                    host.imTarget.value = creatorId to displayName
                },
                onCallingCardOfferTeleport = { creatorId, _ ->
                    activeSheetTarget = null
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, { outfitNotice = it }) {
                        host.session.offerTeleport(creatorId, "")
                    }
                },
                onCallingCardRequestTeleport = { creatorId, _ ->
                    activeSheetTarget = null
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, { outfitNotice = it }) {
                        host.session.requestTeleport(creatorId, "")
                    }
                },
                onFolderConferenceChat = handlers::folderConferenceChat,
                onChangeThumbnail = { t ->
                    activeSheetTarget = null
                    changeThumbnailTarget = t
                },
                onManageTags = { t ->
                    activeSheetTarget = null
                    taggingTarget = t
                },
            )
        }
    }
}

@Composable
private fun InventoryFilterSheetHost(
    uiState: InventoryUiState,
    filterState: InventoryFilterState,
    hasPersistedLastLogoff: Boolean,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    effectiveActiveSmartCollectionId: String?,
    onToggleSmartCollection: (InventorySmartCollection) -> Unit,
    onManageSmartCollection: (InventorySmartCollection) -> Unit,
) {
    with(uiState) {
        val availableTags = remember(itemTags) {
            itemTags.values.asSequence().flatMap { it.tags.asSequence() }.distinct().sorted().toList()
        }
        InventoryFilterSheet(
            filterState = filterState,
            selectedAssetTypes = selectedAssetTypes,
            enabled = !mutationBusy,
            hasPersistedLastLogoff = hasPersistedLastLogoff,
            sortSystemFoldersToTop = sortSystemFoldersToTop,
            alwaysSortFoldersByName = alwaysSortFoldersByName,
            emptyFolderVisibility = emptyFolderVisibility,
            onToggleSortSystemFoldersToTop = { checked -> sortSystemFoldersToTop = checked },
            onToggleAlwaysSortFoldersByName = { checked -> alwaysSortFoldersByName = checked },
            onSelectEmptyFolderVisibility = { visibility ->
                emptyFolderVisibility = visibility
            },
            onSelectAssetFilter = { assetFilter ->
                clearActiveSelection()
                val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                    .selectAssetFilter(assetFilter)
                baseFilterState = next.filterState
                selectedAssetTypes = next.selectedAssetTypes
            },
            onToggleExtraAssetType = { chip ->
                clearActiveSelection()
                val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                    .toggleExtraAssetType(chip.assetType)
                baseFilterState = next.filterState
                selectedAssetTypes = next.selectedAssetTypes
            },
            onTogglePermissionFilter = { permFilter ->
                clearActiveSelection()
                val next = if (permFilter in baseFilterState.permissionFilters) {
                    baseFilterState.permissionFilters - permFilter
                } else {
                    baseFilterState.permissionFilters + permFilter
                }
                baseFilterState = baseFilterState.copy(permissionFilters = next)
            },
            onToggleIncludeTrash = { checked ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(includeTrash = checked)
            },
            onToggleDemosOnly = { checked ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(demosOnly = checked)
            },
            onToggleSinceLogoff = { checked ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(
                    dateFilter = baseFilterState.dateFilter.copy(sinceLogoff = checked),
                )
            },
            onSelectDateDirection = { direction ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(
                    dateFilter = baseFilterState.dateFilter.copy(direction = direction),
                )
            },
            onHoursAgoChange = { hours ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(
                    dateFilter = baseFilterState.dateFilter.copy(hoursAgo = hours.coerceAtLeast(0)),
                )
            },
            onDaysAgoChange = { days ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(
                    dateFilter = baseFilterState.dateFilter.copy(daysAgo = days.coerceAtLeast(0)),
                )
            },
            onSelectLinkFilter = { linkFilter ->
                clearActiveSelection()
                baseFilterState = baseFilterState.copy(
                    linkFilter = linkFilter.takeUnless { it == InventoryLinkFilter.defaultFor(filterState.tab) },
                )
            },
            smartCollections = smartCollections,
            activeSmartCollectionId = effectiveActiveSmartCollectionId,
            availableTags = availableTags,
            onToggleSmartCollection = onToggleSmartCollection,
            onManageSmartCollection = onManageSmartCollection,
            onRequestSavePreset = { showSaveSmartCollectionDialog = true },
            onSelectTagFilter = { tag ->
                clearActiveSelection()
                val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                    .selectTagFilter(tag)
                baseFilterState = next.filterState
            },
            onSelectColorLabelFilter = { label ->
                clearActiveSelection()
                val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                    .selectColorLabelFilter(label)
                baseFilterState = next.filterState
            },
            onReset = { clearSearchAndFilters() },
            onDismiss = { showFilterSheet = false },
        )
    }
}

private class InventoryContextualActionHandlers(
    private val host: ViewerHost,
    private val ctx: android.content.Context,
    private val uiState: InventoryUiState,
    private val inv: InventoryState,
    private val isOutfitSwapBusy: Boolean,
    private val crawlProgress: InventoryCrawlProgress,
    private val uiScope: CoroutineScope,
    private val clipboard: androidx.compose.ui.platform.Clipboard,
    private val itemActionController: InventoryItemActionController,
    private val slurlCopiedMsg: String,
    private val unresolvedLandmarkMsg: String,
    private val disconnectedMsg: String,
    private val applyFindOriginalResolution: (FindOriginalResolution) -> Unit,
    private val runMutation: (String, suspend () -> Unit) -> Unit,
    private val runReversibleMutation: (String, InventoryUndoCommand, String, suspend () -> Unit) -> Unit,
    private val onPasteClipboard: (InventoryFolder) -> Unit,
    private val onPasteClipboardAsLink: (InventoryFolder) -> Unit,
) {
    fun showLandmarkOnMap(item: InventoryItem) {
        uiState.activeSheetTarget = null
        uiScope.launch {
            val resolvedDest = PlacesUiLogic.resolveLandmarkDestination(
                item = item,
                inv = inv,
                resolvedLandmarks = host.session.resolvedLandmarks.value,
                mapBlocks = host.session.mapBlocks.value,
                currentRegion = host.session.region.value,
                fetchLandmarkAsset = host.session::fetchLandmarkAsset,
            )
            if (resolvedDest != null) {
                host.openLocationOnMap(resolvedDest.destination)
            } else {
                uiState.outfitNotice = unresolvedLandmarkMsg
            }
        }
    }

    fun copyLandmarkSlurl(item: InventoryItem) {
        uiState.activeSheetTarget = null
        uiScope.launch {
            val resolvedDest = PlacesUiLogic.resolveLandmarkDestination(
                item = item,
                inv = inv,
                resolvedLandmarks = host.session.resolvedLandmarks.value,
                mapBlocks = host.session.mapBlocks.value,
                currentRegion = host.session.region.value,
                fetchLandmarkAsset = host.session::fetchLandmarkAsset,
            )
            if (resolvedDest != null) {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", resolvedDest.slurl).toClipEntry(),
                )
                uiState.outfitNotice = slurlCopiedMsg
            } else {
                uiState.outfitNotice = unresolvedLandmarkMsg
            }
        }
    }

    fun copyAssetUuid(item: InventoryItem) {
        uiState.activeSheetTarget = null
        val assetUuid = InventoryActionLogic.resolveCopyableAssetUuid(inv, item) ?: return
        val label = ctx.getString(FeatureInventoryR.string.inventory_properties_asset_uuid)
        uiScope.launch {
            clipboard.setClipEntry(
                ClipData.newPlainText(label, assetUuid.toString()).toClipEntry(),
            )
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_properties_copied_uuid, label)
        }
    }

    fun toggleLandmarkFavorite(item: InventoryItem, currentlyPinned: Boolean) {
        uiState.activeSheetTarget = null
        if (host.session.state.value != ConnectionState.CONNECTED) {
            uiState.outfitNotice = disconnectedMsg
        } else if (currentlyPinned) {
            host.session.unpinLandmarkFromFavorites(item.id)
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_landmark_unpinned_notice, item.name)
        } else {
            host.session.pinLandmarkToFavorites(item.id)
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_landmark_pinned_notice, item.name)
        }
    }

    fun toggleWearableFavorite(item: InventoryItem, currentlyFavorited: Boolean) {
        uiState.activeSheetTarget = null
        if (host.session.state.value != ConnectionState.CONNECTED) {
            uiState.outfitNotice = disconnectedMsg
            return
        }
        uiScope.launch {
            try {
                if (currentlyFavorited) {
                    val _ = host.session.removeFavoriteWearableAsync(item.id)
                    uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_favorite_wearable_removed_notice, item.name)
                } else {
                    val _ = host.session.addFavoriteWearableAsync(item.id)
                    uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_favorite_wearable_added_notice, item.name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.outfitNotice = e.toUserFacingError(
                    ctx,
                    fallbackResId = FeatureInventoryR.string.inventory_favorite_wearable_failed,
                )
            }
        }
    }

    fun readNotecard(item: InventoryItem) {
        uiState.activeSheetTarget = null
        if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
        } else {
            uiState.notecardReloadNonce = 0
            uiState.readingNotecard = item
        }
    }

    fun editNotecard(item: InventoryItem) {
        uiState.activeSheetTarget = null
        if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
        } else {
            uiState.editingNotecardReloadNonce = 0
            uiState.editingNotecardError = null
            uiState.editingNotecardItem = item
        }
    }

    fun openScript(item: InventoryItem) {
        uiState.activeSheetTarget = null
        if (host.rlvaEnabled.value && !host.session.rlva.canViewScript()) {
            uiState.outfitNotice = ctx.getString(UiComponentsR.string.core_notice_rlva_viewscript_restricted)
        } else {
            uiState.editingScriptIsNewState.value = false
            uiState.editingScript = item
        }
    }

    fun newNotecard(folderId: java.util.UUID) {
        uiState.activeSheetTarget = null
        if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
        } else {
            uiState.notecardEditorMode = NotecardEditMode.Create(folderId)
        }
    }

    fun newScript(folderId: java.util.UUID) {
        if (!InventoryMutationGateState(
                isConnected = host.session.state.value == ConnectionState.CONNECTED,
                isBusy = uiState.mutationBusy,
            ).canMutate
        ) {
            return
        }
        uiState.activeSheetTarget = null
        runMutation("create script") {
            val created = host.session.createScriptAsync(folderId = folderId)
            if (host.rlvaEnabled.value && !host.session.rlva.canViewScript()) {
                uiState.outfitNotice = ctx.getString(UiComponentsR.string.core_notice_rlva_viewscript_restricted)
            } else {
                uiState.editingScriptIsNewState.value = true
                uiState.editingScript = created
            }
        }
    }

    fun wearFolderOutfit(folder: InventoryFolder, replace: Boolean) {
        if (!InventoryActionLogic.canMutateOutfit(
                isConnected = host.session.state.value == ConnectionState.CONNECTED,
                isOutfitMutationBusy = isOutfitSwapBusy,
            )
        ) {
            return
        }
        uiState.activeSheetTarget = null
        val isLibraryFolder = inv.isLibraryFolder(folder.id)
        uiScope.launch {
            val result = host.session.wearOutfitFolderResult(folder.id, replace = replace)
            if (result.isSuccess) {
                host.recordOutfitWear(folder.id, fallbackName = folder.name)
            }
            val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                val libraryDetail = if (isLibraryFolder) ok.detail?.takeIf { it.isNotBlank() } else null
                if (libraryDetail != null) {
                    libraryDetail
                } else if (ok.itemCount > 0) {
                    ctx.resources.getQuantityString(
                        if (replace) {
                            FeatureInventoryR.plurals.social_info_outfit_wearing_items
                        } else {
                            FeatureInventoryR.plurals.social_info_outfit_added_items
                        },
                        ok.itemCount,
                        ok.itemCount,
                        folder.name,
                    )
                } else {
                    ctx.getString(FeatureInventoryR.string.social_info_outfit_no_wearables, folder.name)
                }
            }
            InventoryActionLogic.dispatchOutfitActionOutcome(
                outcome = outcome,
                onNotice = uiState::showOutfitNotice,
                onError = uiState::showOutfitError,
            )
        }
    }

    fun tryOnFolderOutfit(folder: InventoryFolder) {
        if (host.crowdDietState.value.active) {
            uiState.showOutfitError(ctx.getString(FeatureInventoryR.string.try_on_notice_crowd_diet_active))
            return
        }
        if (!InventoryActionLogic.canMutateOutfit(
                isConnected = host.session.state.value == ConnectionState.CONNECTED,
                isOutfitMutationBusy = isOutfitSwapBusy,
            )
        ) {
            return
        }
        uiState.activeSheetTarget = null
        uiScope.launch {
            val result = host.tryOnOutfitFolderResult(
                folderId = folder.id,
                demoName = folder.name,
                replace = false,
            )
            val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                if (ok.itemCount > 0) {
                    ctx.resources.getQuantityString(
                        FeatureInventoryR.plurals.social_info_outfit_added_items,
                        ok.itemCount,
                        ok.itemCount,
                        folder.name,
                    )
                } else {
                    ctx.getString(FeatureInventoryR.string.social_info_outfit_no_wearables, folder.name)
                }
            }
            InventoryActionLogic.dispatchOutfitActionOutcome(
                outcome = outcome,
                onNotice = uiState::showOutfitNotice,
                onError = uiState::showOutfitError,
            )
        }
    }

    fun removeFolderOutfit(folder: InventoryFolder) {
        if (!InventoryActionLogic.canMutateOutfit(
                isConnected = host.session.state.value == ConnectionState.CONNECTED,
                isOutfitMutationBusy = isOutfitSwapBusy,
            )
        ) {
            return
        }
        uiState.activeSheetTarget = null
        val removeFailedFallback = ctx.getString(
            FeatureInventoryR.string.social_info_remove_folder_failed_fallback,
            LocaleFormatters.isolateBidi(folder.name),
        )
        uiScope.launch {
            try {
                val result = host.session.removeOutfitFolderResult(folder.id)
                val outcome = InventoryActionLogic.formatOutfitActionOutcome(
                    context = ctx,
                    result = result,
                    fallbackErrorMessage = removeFailedFallback,
                ) { ok ->
                    ok.detail?.takeIf { it.isNotBlank() }
                        ?: ctx.resources.getQuantityString(
                            FeatureInventoryR.plurals.social_info_remove_folder_success_fallback,
                            ok.itemCount,
                            ok.itemCount,
                            LocaleFormatters.isolateBidi(folder.name),
                        )
                }
                InventoryActionLogic.dispatchOutfitActionOutcome(
                    outcome = outcome,
                    onNotice = uiState::showOutfitNotice,
                    onError = uiState::showOutfitError,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.showOutfitError(
                    e.toUserFacingError(
                        ctx,
                        fallbackMessage = removeFailedFallback,
                    ),
                )
            }
        }
    }

    fun rezItem(item: InventoryItem) {
        uiState.activeSheetTarget = null
        val result = itemActionController.rezItem(item, isBusy = uiState.mutationBusy)
        uiState.outfitNotice = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
            ok.detail?.takeIf { it.isNotBlank() } ?: ctx.getString(FeatureInventoryR.string.world_drop_rezzed_in_world, item.name)
        }
    }

    fun restoreToLastPosition(item: InventoryItem) {
        uiState.activeSheetTarget = null
        val platform = host.session.gridCapabilityProfile.value.platform
        val isSecondLifeGrid = platform != app.linkpoint.core.net.GridPlatform.OPENSIM &&
            platform != app.linkpoint.core.net.GridPlatform.LOCAL
        val partition = InventoryActionLogic.partitionRestoreToWorldItems(
            state = inv,
            items = listOf(item),
            isSecondLifeGrid = isSecondLifeGrid,
            allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
        )
        if (partition.hasGuardedNoCopy) {
            uiState.pendingNoCopyRestoreItems = listOf(item)
        } else {
            val result = host.session.restoreInventoryItemToWorldResult(item)
            uiState.outfitNotice = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
                ok.detail?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(FeatureInventoryR.string.world_inventory_restored_to_last_position, LocaleFormatters.isolateBidi(item.name))
            }
        }
    }

    fun copyToSpecialFolder(
        item: InventoryItem,
        destinationId: java.util.UUID,
        mutationLabel: String,
        noticeResId: Int,
    ) {
        uiState.activeSheetTarget = null
        if (host.session.state.value != ConnectionState.CONNECTED) {
            uiState.outfitNotice = disconnectedMsg
        } else {
            runMutation(mutationLabel) {
                val _ = host.session.copyInventoryItemAsync(item.id, destinationId)
                uiState.outfitNotice = ctx.getString(
                    noticeResId,
                    LocaleFormatters.isolateBidi(item.name),
                )
            }
        }
    }

    fun moveToSpecialFolder(
        item: InventoryItem,
        destinationId: java.util.UUID,
        mutationLabel: String,
        defaultDestinationName: String,
        noticeResId: Int,
    ) {
        uiState.activeSheetTarget = null
        if (host.session.state.value != ConnectionState.CONNECTED) {
            uiState.outfitNotice = disconnectedMsg
            return
        }
        val noticeMessage = ctx.getString(
            noticeResId,
            LocaleFormatters.isolateBidi(item.name),
        )
        val canUndoMove = item.parentId != destinationId && inv.isValidDestinationFolder(
            destinationFolderId = item.parentId,
            movingFolderId = null,
            allowTrash = false,
        )
        if (canUndoMove) {
            val destinationName = inv.folders[destinationId]?.name
                ?.takeIf { it.isNotBlank() }
                ?: defaultDestinationName
            runReversibleMutation(
                mutationLabel,
                InventoryUndoCommand.Move(
                    entries = listOf(
                        InventoryUndoCommand.MovedEntry(
                            id = item.id,
                            isFolder = false,
                            name = item.name,
                            previousParentId = item.parentId,
                        ),
                    ),
                    destinationFolderId = destinationId,
                    destinationName = destinationName,
                ),
                noticeMessage,
            ) {
                host.session.moveInventoryItemAsync(item.id, destinationId)
            }
        } else {
            runMutation(mutationLabel) {
                host.session.moveInventoryItemAsync(item.id, destinationId)
                uiState.outfitNotice = noticeMessage
            }
        }
    }

    fun copyToClipboard(item: InventoryItem) {
        uiState.activeSheetTarget = null
        val clipboardItem = InventoryClipboardItem.from(
            item,
            gridCacheKey = host.activeGridCacheKey.value,
            agentId = host.session.selfId,
        )
        host.inventoryClipboard.value = listOf(clipboardItem)
        uiState.outfitNotice = formatInventoryClipboardCopiedNotice(ctx, listOf(clipboardItem))
    }

    fun pasteIntoFolder(folder: InventoryFolder) {
        if (host.session.state.value == ConnectionState.CONNECTED && !uiState.mutationBusy) {
            uiState.activeSheetTarget = null
            onPasteClipboard(folder)
        }
    }

    fun pasteLinkIntoFolder(folder: InventoryFolder) {
        if (host.session.state.value == ConnectionState.CONNECTED && !uiState.mutationBusy) {
            uiState.activeSheetTarget = null
            onPasteClipboardAsLink(folder)
        }
    }

    fun findOriginal(item: InventoryItem) {
        uiState.activeSheetTarget = null
        val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
        applyFindOriginalResolution(
            InventoryActionLogic.resolveFindOriginal(
                state = inv,
                item = item,
                isCrawlComplete = isCrawlComplete,
            ),
        )
    }

    fun findAllLinks(t: InventoryTarget) {
        uiState.activeSheetTarget = null
        val defaultRootLabel = ctx.getString(FeatureInventoryR.string.social_info_my_inventory)
        val defaultFolderLabel = ctx.getString(FeatureInventoryR.string.social_info_folder_fallback)
        val src = when (t) {
            is InventoryTarget.Item -> linkManagerSourceForItem(
                state = inv,
                item = t.item,
                defaultRootLabel = defaultRootLabel,
                defaultFolderLabel = defaultFolderLabel,
            )

            is InventoryTarget.Folder -> linkManagerSourceForFolder(
                state = inv,
                folderId = t.folder.id,
                defaultRootLabel = defaultRootLabel,
                defaultFolderLabel = defaultFolderLabel,
            )
        }
        uiState.linkManagerRequest = LinkManagerLaunchRequest(
            initialTab = LinkManagerTab.FIND_LINKS,
            source = src,
        )
    }

    fun replaceLinks(item: InventoryItem) {
        uiState.activeSheetTarget = null
        uiState.linkManagerRequest = LinkManagerLaunchRequest(
            initialTab = LinkManagerTab.REPLACE,
            source = linkManagerSourceForItem(
                state = inv,
                item = item,
                defaultRootLabel = ctx.getString(FeatureInventoryR.string.social_info_my_inventory),
                defaultFolderLabel = ctx.getString(FeatureInventoryR.string.social_info_folder_fallback),
            ),
        )
    }

    fun restoreFromTrash(t: InventoryTarget) {
        if (!InventoryMutationGateState(
                isConnected = host.session.state.value == ConnectionState.CONNECTED,
                isBusy = uiState.mutationBusy,
            ).canMutate
        ) {
            return
        }
        uiState.activeSheetTarget = null
        runMutation("restore from Trash") {
            val destId = when (t) {
                is InventoryTarget.Folder -> host.session.restoreFolderFromTrashAsync(t.folder.id)
                is InventoryTarget.Item -> host.session.restoreFromTrashAsync(t.item.id)
            }
            val myInventoryLabel = ctx.getString(FeatureInventoryR.string.social_info_my_inventory)
            val destLabel = host.session.inventory.value.folders[destId]?.name?.ifBlank { myInventoryLabel } ?: myInventoryLabel
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_restored_item, t.name, destLabel)
        }
    }

    fun moveToTrash(t: InventoryTarget) {
        uiState.activeSheetTarget = null
        if (t is InventoryTarget.Item && !itemActionController.evaluate(t.item, isBusy = uiState.mutationBusy).isTrashEligible) {
            return
        }
        val preDeleteState = host.session.inventory.value
        val previousParentId = when (t) {
            is InventoryTarget.Folder -> t.folder.parentId
            is InventoryTarget.Item -> t.item.parentId
        }
        val trashEntry = previousParentId?.let { parentId ->
            InventoryUndoCommand.TrashedEntry(
                id = when (t) {
                    is InventoryTarget.Folder -> t.folder.id
                    is InventoryTarget.Item -> t.item.id
                },
                isFolder = t is InventoryTarget.Folder,
                name = t.name,
                previousParentId = parentId,
            )
        }
        val trashBlock: suspend () -> Unit = {
            when (t) {
                is InventoryTarget.Folder -> host.session.trashInventoryFolderAsync(t.folder.id)
                is InventoryTarget.Item -> host.session.trashInventoryItemAsync(t.item.id)
            }
            host.inventoryClipboard.value = when (t) {
                is InventoryTarget.Item ->
                    InventoryClipboardPolicy.pruneOnItemsDeleted(
                        host.inventoryClipboard.value,
                        listOf(t.item.id),
                        state = preDeleteState,
                    )

                is InventoryTarget.Folder ->
                    InventoryClipboardPolicy.pruneOnFolderDeleted(
                        preDeleteState,
                        host.inventoryClipboard.value,
                        t.folder.id,
                    )
            }
        }
        if (trashEntry != null) {
            val snackMessage = ctx.getString(
                FeatureInventoryR.string.inventory_undo_trashed,
                LocaleFormatters.isolateBidi(t.name),
            )
            runReversibleMutation(
                "move to Trash",
                InventoryUndoCommand.Trash(listOf(trashEntry)),
                snackMessage,
                trashBlock,
            )
        } else {
            runMutation("move to Trash", trashBlock)
        }
    }

    fun applySettingsLocally(item: InventoryItem) {
        uiState.activeSheetTarget = null
        uiScope.launch {
            try {
                val applied = host.auroraWeather.applyInventorySettingsLocally(item)
                uiState.outfitNotice = if (applied != null) {
                    ctx.getString(FeatureInventoryR.string.social_info_notice_applied_settings_local, item.name)
                } else {
                    ctx.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.outfitNotice = e.toUserFacingError(ctx, fallbackResId = FeatureInventoryR.string.social_info_notice_apply_settings_failed)
            }
        }
    }

    fun applySettingsToParcelRequest(item: InventoryItem) {
        uiState.activeSheetTarget = null
        if (!host.session.rlva.canSetEnvironment()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva)
        } else {
            uiState.confirmApplySettingsParcel = item
        }
    }

    fun openSettingsInEepEditor(item: InventoryItem) {
        uiState.activeSheetTarget = null
        if (!host.session.rlva.canSetEnvironment()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva)
        } else {
            host.auroraWeather.openEepEditorWithSettingsItem(item)
        }
    }

    fun useSharedEnvironment() {
        uiState.activeSheetTarget = null
        if (!host.session.rlva.canSetEnvironment()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva)
        } else if (host.auroraWeather.useSharedEnvironment()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_restored_env)
        } else {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.social_info_notice_env_restricted_rlva)
        }
    }

    fun folderConferenceChat(folder: InventoryFolder, participantIds: List<java.util.UUID>) {
        uiState.activeSheetTarget = null
        if (participantIds.isEmpty()) {
            uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_calling_card_conference_unavailable)
            return
        }
        var startedId: java.util.UUID? = null
        val ran = runConnectedSessionAction(host.session, disconnectedMsg, { uiState.outfitNotice = it }) {
            startedId = host.session.startConferenceSession(participantIds)
        }
        if (ran) {
            val sid = startedId
            if (sid != null) {
                val title = host.session.conferenceSessions.value[sid]?.title?.ifBlank { folder.name } ?: folder.name
                host.conferenceTarget.value = sid to title
            } else {
                uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.inventory_calling_card_conference_unavailable)
            }
        }
    }
}
