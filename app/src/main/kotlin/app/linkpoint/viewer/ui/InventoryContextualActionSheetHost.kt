package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun InventoryContextualActionSheetHost(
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

        // Long-press / More contextual ModalBottomSheet for folders & items
        activeSheetTarget?.let { target ->
            val clipboard = LocalClipboard.current
            val ctx = LocalContext.current
            val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
            val itemActionController = rememberInventoryItemActionController(host)
            val slurlCopiedMsg = stringResource(R.string.world_places_slurl_copied)
            val unresolvedLandmarkMsg = stringResource(R.string.world_places_landmark_unresolved)
            val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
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
                onShowLandmarkOnMap = { item ->
                    activeSheetTarget = null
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
                            outfitNotice = unresolvedLandmarkMsg
                        }
                    }
                },
                onCopyLandmarkSlurl = { item ->
                    activeSheetTarget = null
                    copyLandmarkSlurlToClipboard(
                        item = item,
                        inv = inv,
                        host = host,
                        clipboard = clipboard,
                        uiScope = uiScope,
                        slurlCopiedMsg = slurlCopiedMsg,
                        unresolvedLandmarkMsg = unresolvedLandmarkMsg,
                        onNotice = { outfitNotice = it },
                    )
                },
                onToggleLandmarkFavorite = { item, currentlyPinned ->
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else if (currentlyPinned) {
                        host.session.unpinLandmarkFromFavorites(item.id)
                        outfitNotice = ctx.getString(R.string.inventory_landmark_unpinned_notice, item.name)
                    } else {
                        host.session.pinLandmarkToFavorites(item.id)
                        outfitNotice = ctx.getString(R.string.inventory_landmark_pinned_notice, item.name)
                    }
                },
                onToggleWearableFavorite = { item, currentlyFavorited ->
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else {
                        uiScope.launch {
                            try {
                                if (currentlyFavorited) {
                                    val _ = host.session.removeFavoriteWearableAsync(item.id)
                                    outfitNotice = ctx.getString(R.string.inventory_favorite_wearable_removed_notice, item.name)
                                } else {
                                    val _ = host.session.addFavoriteWearableAsync(item.id)
                                    outfitNotice = ctx.getString(R.string.inventory_favorite_wearable_added_notice, item.name)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                outfitNotice = e.toUserFacingError(
                                    ctx,
                                    fallbackResId = R.string.inventory_favorite_wearable_failed,
                                )
                            }
                        }
                    }
                },
                onPrimaryReadNotecard = { item ->
                    activeSheetTarget = null
                    if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                    } else {
                        notecardReloadNonce = 0
                        readingNotecard = item
                    }
                },
                onPreviewTexture = { item ->
                    activeSheetTarget = null
                    previewingTexture = item
                },
                onPreviewMedia = { item ->
                    activeSheetTarget = null
                    previewingMedia = item
                },
                onEditNotecard = { item ->
                    activeSheetTarget = null
                    if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                    } else {
                        editingNotecardReloadNonce = 0
                        editingNotecardError = null
                        editingNotecardItem = item
                    }
                },
                onOpenScript = { item ->
                    activeSheetTarget = null
                    if (host.rlvaEnabled.value && !host.session.rlva.canViewScript()) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewscript_restricted)
                    } else {
                        editingScriptIsNewState.value = false
                        editingScript = item
                    }
                },
                onEditGesture = { item ->
                    activeSheetTarget = null
                    editingGestureItem = item
                },
                onOpenMaterial = { item ->
                    activeSheetTarget = null
                    editingMaterialItem = item
                },
                onNewNotecard = { folderId ->
                    activeSheetTarget = null
                    if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
                        outfitNotice = ctx.getString(R.string.core_notice_rlva_viewnote_restricted)
                    } else {
                        notecardEditorMode = NotecardEditMode.Create(folderId)
                    }
                },
                onNewScript = { folderId ->
                    if (!InventoryMutationGateState(
                            isConnected = host.session.state.value == ConnectionState.CONNECTED,
                            isBusy = mutationBusy,
                        ).canMutate
                    ) {
                        return@InventoryActionBottomSheet
                    }
                    activeSheetTarget = null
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
                onWearFolderOutfit = { folder, replace ->
                    if (!InventoryActionLogic.canMutateOutfit(
                            isConnected = host.session.state.value == ConnectionState.CONNECTED,
                            isOutfitMutationBusy = isOutfitSwapBusy,
                        )
                    ) {
                        return@InventoryActionBottomSheet
                    }
                    activeSheetTarget = null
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
                            } else {
                                if (ok.itemCount > 0) {
                                    ctx.resources.getQuantityString(
                                        if (replace) {
                                            R.plurals.social_info_outfit_wearing_items
                                        } else {
                                            R.plurals.social_info_outfit_added_items
                                        },
                                        ok.itemCount,
                                        ok.itemCount,
                                        folder.name,
                                    )
                                } else {
                                    ctx.getString(R.string.social_info_outfit_no_wearables, folder.name)
                                }
                            }
                        }
                        InventoryActionLogic.dispatchOutfitActionOutcome(
                            outcome = outcome,
                            onNotice = ::showOutfitNotice,
                            onError = ::showOutfitError,
                        )
                    }
                },
                onTryOnFolderOutfit = { folder ->
                    if (host.crowdDietState.value.active) {
                        showOutfitError(ctx.getString(R.string.try_on_notice_crowd_diet_active))
                        return@InventoryActionBottomSheet
                    }
                    if (!InventoryActionLogic.canMutateOutfit(
                            isConnected = host.session.state.value == ConnectionState.CONNECTED,
                            isOutfitMutationBusy = isOutfitSwapBusy,
                        )
                    ) {
                        return@InventoryActionBottomSheet
                    }
                    activeSheetTarget = null
                    uiScope.launch {
                        val result = host.tryOnOutfitFolderResult(
                            folderId = folder.id,
                            demoName = folder.name,
                            replace = false,
                        )
                        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                            if (ok.itemCount > 0) {
                                ctx.resources.getQuantityString(
                                    R.plurals.social_info_outfit_added_items,
                                    ok.itemCount,
                                    ok.itemCount,
                                    folder.name,
                                )
                            } else {
                                ctx.getString(R.string.social_info_outfit_no_wearables, folder.name)
                            }
                        }
                        InventoryActionLogic.dispatchOutfitActionOutcome(
                            outcome = outcome,
                            onNotice = ::showOutfitNotice,
                            onError = ::showOutfitError,
                        )
                    }
                },
                onRemoveFolderOutfit = { folder ->
                    if (!InventoryActionLogic.canMutateOutfit(
                            isConnected = host.session.state.value == ConnectionState.CONNECTED,
                            isOutfitMutationBusy = isOutfitSwapBusy,
                        )
                    ) {
                        return@InventoryActionBottomSheet
                    }
                    activeSheetTarget = null
                    val removeFailedFallback = ctx.getString(
                        R.string.social_info_remove_folder_failed_fallback,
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
                                        R.plurals.social_info_remove_folder_success_fallback,
                                        ok.itemCount,
                                        ok.itemCount,
                                        LocaleFormatters.isolateBidi(folder.name),
                                    )
                            }
                            InventoryActionLogic.dispatchOutfitActionOutcome(
                                outcome = outcome,
                                onNotice = ::showOutfitNotice,
                                onError = ::showOutfitError,
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            showOutfitError(
                                e.toUserFacingError(
                                    ctx,
                                    fallbackMessage = removeFailedFallback,
                                ),
                            )
                        }
                    }
                },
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
                        showOutfitError(ctx.getString(R.string.try_on_notice_crowd_diet_active))
                    } else if (host.unpackProgress.value !is UnpackProgressState.Working) {
                        activeSheetTarget = null
                        host.unpackBoxItem(item, alsoTryOn = true)
                    }
                },
                onRezItem = { item ->
                    activeSheetTarget = null
                    val result = itemActionController.rezItem(item, isBusy = mutationBusy)
                    outfitNotice = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
                        ok.detail?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.world_drop_rezzed_in_world, item.name)
                    }
                },
                onRestoreToLastPosition = { item ->
                    activeSheetTarget = null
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
                        pendingNoCopyRestoreItems = listOf(item)
                    } else {
                        val result = host.session.restoreInventoryItemToWorldResult(item)
                        outfitNotice = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
                            ok.detail?.takeIf { it.isNotBlank() }
                                ?: ctx.getString(R.string.world_inventory_restored_to_last_position, LocaleFormatters.isolateBidi(item.name))
                        }
                    }
                },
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
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else {
                        runMutation("copy to My Suitcase") {
                            val _ = host.session.copyInventoryItemAsync(item.id, suitcaseId)
                            outfitNotice = ctx.getString(
                                R.string.inventory_copied_to_suitcase_notice,
                                LocaleFormatters.isolateBidi(item.name),
                            )
                        }
                    }
                },
                onMoveToSuitcase = { item, suitcaseId ->
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else {
                        val noticeMessage = ctx.getString(
                            R.string.inventory_moved_to_suitcase_notice,
                            LocaleFormatters.isolateBidi(item.name),
                        )
                        val canUndoMove = item.parentId != suitcaseId && inv.isValidDestinationFolder(
                            destinationFolderId = item.parentId,
                            movingFolderId = null,
                            allowTrash = false,
                        )
                        if (canUndoMove) {
                            val destinationName = inv.folders[suitcaseId]?.name
                                ?.takeIf { it.isNotBlank() }
                                ?: "My Suitcase"
                            runReversibleMutation(
                                "move to My Suitcase",
                                InventoryUndoCommand.Move(
                                    entries = listOf(
                                        InventoryUndoCommand.MovedEntry(
                                            id = item.id,
                                            isFolder = false,
                                            name = item.name,
                                            previousParentId = item.parentId,
                                        ),
                                    ),
                                    destinationFolderId = suitcaseId,
                                    destinationName = destinationName,
                                ),
                                noticeMessage,
                            ) {
                                host.session.moveInventoryItemAsync(item.id, suitcaseId)
                            }
                        } else {
                            runMutation("move to My Suitcase") {
                                host.session.moveInventoryItemAsync(item.id, suitcaseId)
                                outfitNotice = noticeMessage
                            }
                        }
                    }
                },
                onCopyToMarketplace = { item, marketplaceId ->
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else {
                        runMutation("copy to Marketplace Listings") {
                            val _ = host.session.copyInventoryItemAsync(item.id, marketplaceId)
                            outfitNotice = ctx.getString(
                                R.string.inventory_copied_to_marketplace_notice,
                                LocaleFormatters.isolateBidi(item.name),
                            )
                        }
                    }
                },
                onMoveToMarketplace = { item, marketplaceId ->
                    activeSheetTarget = null
                    if (host.session.state.value != ConnectionState.CONNECTED) {
                        outfitNotice = disconnectedMsg
                    } else {
                        val noticeMessage = ctx.getString(
                            R.string.inventory_moved_to_marketplace_notice,
                            LocaleFormatters.isolateBidi(item.name),
                        )
                        val canUndoMove = item.parentId != marketplaceId && inv.isValidDestinationFolder(
                            destinationFolderId = item.parentId,
                            movingFolderId = null,
                            allowTrash = false,
                        )
                        if (canUndoMove) {
                            val destinationName = inv.folders[marketplaceId]?.name
                                ?.takeIf { it.isNotBlank() }
                                ?: "Marketplace Listings"
                            runReversibleMutation(
                                "move to Marketplace Listings",
                                InventoryUndoCommand.Move(
                                    entries = listOf(
                                        InventoryUndoCommand.MovedEntry(
                                            id = item.id,
                                            isFolder = false,
                                            name = item.name,
                                            previousParentId = item.parentId,
                                        ),
                                    ),
                                    destinationFolderId = marketplaceId,
                                    destinationName = destinationName,
                                ),
                                noticeMessage,
                            ) {
                                host.session.moveInventoryItemAsync(item.id, marketplaceId)
                            }
                        } else {
                            runMutation("move to Marketplace Listings") {
                                host.session.moveInventoryItemAsync(item.id, marketplaceId)
                                outfitNotice = noticeMessage
                            }
                        }
                    }
                },
                onCopyToClipboard = { item ->
                    activeSheetTarget = null
                    val clipboardItem = InventoryClipboardItem.from(
                        item,
                        gridCacheKey = host.activeGridCacheKey.value,
                        agentId = host.session.selfId,
                    )
                    host.inventoryClipboard.value = listOf(clipboardItem)
                    outfitNotice = formatInventoryClipboardCopiedNotice(ctx, listOf(clipboardItem))
                },
                onPasteIntoFolder = { folder ->
                    if (host.session.state.value == ConnectionState.CONNECTED && !mutationBusy) {
                        activeSheetTarget = null
                        onPasteClipboard(folder)
                    }
                },
                onPasteLinkIntoFolder = { folder ->
                    if (host.session.state.value == ConnectionState.CONNECTED && !mutationBusy) {
                        activeSheetTarget = null
                        onPasteClipboardAsLink(folder)
                    }
                },
                onShare = { t ->
                    activeSheetTarget = null
                    sharingTarget = t
                },
                onFindOriginal = { item ->
                    activeSheetTarget = null
                    val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
                    applyFindOriginalResolution(
                        InventoryActionLogic.resolveFindOriginal(
                            state = inv,
                            item = item,
                            isCrawlComplete = isCrawlComplete,
                        ),
                    )
                },
                onFindAllLinks = { t ->
                    activeSheetTarget = null
                    val defaultRootLabel = ctx.getString(R.string.social_info_my_inventory)
                    val defaultFolderLabel = ctx.getString(R.string.social_info_folder_fallback)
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
                    linkManagerRequest = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.FIND_LINKS,
                        source = src,
                    )
                },
                onReplaceLinks = { item ->
                    activeSheetTarget = null
                    linkManagerRequest = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.REPLACE,
                        source = linkManagerSourceForItem(
                            state = inv,
                            item = item,
                            defaultRootLabel = ctx.getString(R.string.social_info_my_inventory),
                            defaultFolderLabel = ctx.getString(R.string.social_info_folder_fallback),
                        ),
                    )
                },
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
                onCopyAssetUuid = { item ->
                    activeSheetTarget = null
                    copyAssetUuidToClipboard(ctx, inv, item, clipboard, uiScope) { outfitNotice = it }
                },
                onToggleProtection = { folder, protect ->
                    val _ = host.setFolderProtected(folder.id, protect)
                },
                onCreateLink = { item ->
                    activeSheetTarget = null
                    linkingTarget = item
                },
                onRestoreFromTrash = { t ->
                    if (!InventoryMutationGateState(
                            isConnected = host.session.state.value == ConnectionState.CONNECTED,
                            isBusy = mutationBusy,
                        ).canMutate
                    ) {
                        return@InventoryActionBottomSheet
                    }
                    activeSheetTarget = null
                    runMutation("restore from Trash") {
                        val destId = when (t) {
                            is InventoryTarget.Folder -> host.session.restoreFolderFromTrashAsync(t.folder.id)
                            is InventoryTarget.Item -> host.session.restoreFromTrashAsync(t.item.id)
                        }
                        val myInventoryLabel = ctx.getString(R.string.social_info_my_inventory)
                        val destLabel = host.session.inventory.value.folders[destId]?.name?.ifBlank { myInventoryLabel } ?: myInventoryLabel
                        outfitNotice = ctx.getString(R.string.social_info_notice_restored_item, t.name, destLabel)
                    }
                },
                onMoveToTrash = { t ->
                    activeSheetTarget = null
                    if (t is InventoryTarget.Item && !itemActionController.evaluate(t.item, isBusy = mutationBusy).isTrashEligible) {
                        return@InventoryActionBottomSheet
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
                            R.string.inventory_undo_trashed,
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
                },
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
                onApplySettingsLocally = { item ->
                    activeSheetTarget = null
                    uiScope.launch {
                        try {
                            val applied = host.auroraWeather.applyInventorySettingsLocally(item)
                            outfitNotice = if (applied != null) {
                                ctx.getString(R.string.social_info_notice_applied_settings_local, item.name)
                            } else {
                                ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            outfitNotice = e.toUserFacingError(ctx, fallbackResId = R.string.social_info_notice_apply_settings_failed)
                        }
                    }
                },
                onApplySettingsToParcelRequest = { item ->
                    activeSheetTarget = null
                    if (!host.session.rlva.canSetEnvironment()) {
                        outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                    } else {
                        confirmApplySettingsParcel = item
                    }
                },
                onOpenSettingsInEepEditor = { item ->
                    activeSheetTarget = null
                    if (!host.session.rlva.canSetEnvironment()) {
                        outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                    } else {
                        host.auroraWeather.openEepEditorWithSettingsItem(item)
                    }
                },
                onUseSharedEnvironment = {
                    activeSheetTarget = null
                    if (!host.session.rlva.canSetEnvironment()) {
                        outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                    } else if (host.auroraWeather.useSharedEnvironment()) {
                        outfitNotice = ctx.getString(R.string.social_info_notice_restored_env)
                    } else {
                        outfitNotice = ctx.getString(R.string.social_info_notice_env_restricted_rlva)
                    }
                },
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
                onFolderConferenceChat = { folder, participantIds ->
                    activeSheetTarget = null
                    if (participantIds.isEmpty()) {
                        outfitNotice = ctx.getString(R.string.inventory_calling_card_conference_unavailable)
                    } else {
                        var startedId: java.util.UUID? = null
                        val ran = runConnectedSessionAction(host.session, disconnectedMsg, { outfitNotice = it }) {
                            startedId = host.session.startConferenceSession(participantIds)
                        }
                        if (ran) {
                            val sid = startedId
                            if (sid != null) {
                                val title = host.session.conferenceSessions.value[sid]?.title?.ifBlank { folder.name } ?: folder.name
                                host.conferenceTarget.value = sid to title
                            } else {
                                outfitNotice = ctx.getString(R.string.inventory_calling_card_conference_unavailable)
                            }
                        }
                    }
                },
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

private fun copyLandmarkSlurlToClipboard(
    item: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    clipboard: Clipboard,
    uiScope: CoroutineScope,
    slurlCopiedMsg: String,
    unresolvedLandmarkMsg: String,
    onNotice: (String) -> Unit,
) {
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
            onNotice(slurlCopiedMsg)
        } else {
            onNotice(unresolvedLandmarkMsg)
        }
    }
}

private fun copyAssetUuidToClipboard(
    ctx: android.content.Context,
    inv: InventoryState,
    item: InventoryItem,
    clipboard: Clipboard,
    uiScope: CoroutineScope,
    onNotice: (String) -> Unit,
) {
    val assetUuid = InventoryActionLogic.resolveCopyableAssetUuid(inv, item) ?: return
    val label = ctx.getString(R.string.inventory_properties_asset_uuid)
    uiScope.launch {
        clipboard.setClipEntry(
            ClipData.newPlainText(label, assetUuid.toString()).toClipEntry(),
        )
        onNotice(ctx.getString(R.string.inventory_properties_copied_uuid, label))
    }
}
