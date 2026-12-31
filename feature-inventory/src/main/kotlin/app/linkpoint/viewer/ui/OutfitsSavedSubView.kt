package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.foundation.lazy.grid.items as gridItems
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun OutfitsSavedSubView(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    busyOutfitId: UUID?,
    searchQuery: String,
    loading: Boolean,
    actionScope: CoroutineScope,
    expandedOutfitIds: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID>,
    onExpandedOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onLoadingOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onFailedOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onEditTags: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onRename: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onDelete: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    currentCategoryId: UUID?,
    breadcrumbTrail: List<OutfitCategoryFolderNode>,
    onCurrentCategoryIdRawChange: (String?) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    showStarterOnboardingBanner: Boolean,
    onOpenStartersSubView: () -> Unit,
    onDismissStarterBanner: () -> Unit,
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onSavedSubViewComposed()
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val outfitColorsByFolder by host.outfitColorsByFolder.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val splitSelection = LocalNonWorldSplitSelection.current
    var selectedTag by remember { mutableStateOf<OutfitTag?>(null) }
    var selectedColorArgb by rememberSaveable { mutableStateOf<Int?>(null) }
    var showColorMatcher by remember { mutableStateOf(false) }
    var changeThumbnailTargetFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var gridViewMode by rememberSaveable { mutableStateOf(true) }
    val loadContentsFailedMsg = stringResource(ViewerResourceBridge.stringResByName("outfits_load_contents_failed", "Could not load outfit contents."))

    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId
    val outfitFolders = outfitsSnapshot.savedOutfitFolders
    LaunchedEffect(isConnected, currentCategoryId, outfitsSnapshot.loadedOutfitCategoryFolderIds) {
        val catId = currentCategoryId ?: return@LaunchedEffect
        if (isConnected && catId !in outfitsSnapshot.loadedOutfitCategoryFolderIds) {
            val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                host.session.fetchInventoryFolders(listOf(catId))
            }
            if (err != null) onStatus(OutfitStatusMessage(err, isError = true))
        }
    }
    val topLevelCategories = remember(outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.directChildCategories(null)
    }
    val visibleCategories = remember(currentCategoryId, outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.directChildCategories(currentCategoryId)
    }
    val availableOutfitTags = remember(outfitFolders, outfitTagsByFolder) {
        collectDistinctOutfitTags(outfitFolders.map { outfitTagsByFolder[it.id].orEmpty() })
    }
    val effectiveSelectedTag = remember(selectedTag, availableOutfitTags) {
        selectedTag?.takeIf { sel -> availableOutfitTags.any { it.matchesTag(sel) } }
    }
    val isSearchActive = searchQuery.isNotBlank() || effectiveSelectedTag != null || selectedColorArgb != null
    val filteredOutfitFolders =
        remember(
            outfitsSnapshot,
            currentCategoryId,
            isSearchActive,
            searchQuery,
            pinnedIds,
            outfitTagsByFolder,
            effectiveSelectedTag,
            outfitColorsByFolder,
            selectedColorArgb,
        ) {
            val baseFolders = selectVisibleWearableOutfits(outfitsSnapshot, currentCategoryId, isSearchActive)
            val matched = InventoryActionLogic.filterSavedOutfits(
                folders = baseFolders,
                state = host.session.inventory.value,
                query = searchQuery,
                tagsByFolderId = outfitTagsByFolder,
                selectedTag = effectiveSelectedTag,
                dominantColorsByFolderId = outfitColorsByFolder,
                targetColorArgb = selectedColorArgb,
                relativePathsByFolderId = outfitsSnapshot.outfitFolderRelativePaths,
            )
            if (selectedColorArgb != null) matched else OutfitLookbookStore.sortOutfitsWithPinnedFirst(matched, pinnedIds)
        }

    val attachConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = onStatus,
    )
    val onWearSavedOutfitItem: (InventoryItem, Boolean) -> Unit = { contentItem, replace ->
        if (!isOutfitMutationBusy && isConnected) {
            attachConflictCoordinator.wearOrAttachItem(
                item = contentItem,
                replace = replace,
            )
        }
    }
    val onTakeOffOrDetachSavedOutfitItem: (InventoryItem) -> Unit = { contentItem ->
        if (!isOutfitMutationBusy && isConnected) {
            val itemState = InventoryActionLogic.resolveSavedOutfitItemActions(
                state = host.session.inventory.value,
                item = contentItem,
                wornWearables = host.session.wornWearables.value,
                wornAttachmentIds = host.session.wornAttachmentIds.value,
            )
            onStatus(
                executeOutfitItemTakeOffOrDetachAction(
                    context = ctx,
                    itemName = itemState.resolvedName,
                    isAttachment = itemState.isAttachment,
                ) {
                    host.session.takeOffOrDetachItemResult(contentItem)
                },
            )
        }
    }
    val onRemoveSavedOutfitItem: (InventoryItem) -> Unit = { contentItem ->
        if (!isOutfitMutationBusy && isConnected) {
            val invNow = host.session.inventory.value
            val resolvedName = invNow.resolveItem(contentItem).name.ifBlank { contentItem.name }
            actionScope.launch {
                onStatus(
                    executeOutfitItemRemoveFromOutfitAction(
                        context = ctx,
                        linkItem = contentItem,
                        isConnected = isConnected,
                        successMessage = ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_removed_from_outfit", "Removed %1\$s from outfit"), resolvedName),
                        failureMessage = ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_remove_from_outfit_failed", "Could not remove %1\$s from outfit"), resolvedName),
                        removeItem = { itemId ->
                            host.session.removeOutfitItemLinkResult(itemId, folderId = contentItem.parentId)
                        },
                    ),
                )
            }
        }
    }

    val renderSavedOutfitCard: @Composable (app.linkpoint.core.model.InventoryFolder, Boolean, Modifier) -> Unit =
        { folder, compactMode, cardModifier ->
            OutfitsSavedLookbookCardItem(
                host = host,
                outfitsSnapshot = outfitsSnapshot,
                folder = folder,
                isActiveOutfit = folder.id == activeBaseOutfitId,
                isPinned = folder.id in pinnedIds,
                isExpanded = folder.id in expandedOutfitIds,
                isLoadingContents = folder.id in loadingOutfitIds,
                isFailedContents = folder.id in failedOutfitIds,
                onRetryLoadContents = {
                    if (isConnected && folder.id !in loadingOutfitIds) {
                        onFailedOutfitIdsChange { it - folder.id }
                        onLoadingOutfitIdsChange { it + folder.id }
                        actionScope.launch {
                            try {
                                val err =
                                    executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                        host.session.fetchInventoryFolders(listOf(folder.id))
                                    }
                                if (err != null) {
                                    onFailedOutfitIdsChange { it + folder.id }
                                    onStatus(OutfitStatusMessage(err, isError = true))
                                }
                            } finally {
                                onLoadingOutfitIdsChange { it - folder.id }
                            }
                        }
                    }
                },
                isOutfitSwapBusy = isOutfitMutationBusy,
                isThisOutfitBusy = busyOutfitId == folder.id,
                thumbnailRevision = thumbnailRevision,
                isConnected = isConnected,
                onWearItem = onWearSavedOutfitItem,
                onTakeOffOrDetachItem = onTakeOffOrDetachSavedOutfitItem,
                onRemoveItemFromOutfit = onRemoveSavedOutfitItem,
                onToggleExpand = {
                    val splitDetailActive = splitSelection?.isSplitDetailPaneActive == true
                    if (splitDetailActive) {
                        splitSelection.selectOutfitFolder(folder.id)
                    }
                    if (folder.id in expandedOutfitIds) {
                        onExpandedOutfitIdsChange { it - folder.id }
                        onFailedOutfitIdsChange { it - folder.id }
                    } else {
                        onExpandedOutfitIdsChange { it + folder.id }
                        onFailedOutfitIdsChange { it - folder.id }
                        if (
                            !splitDetailActive &&
                            isConnected &&
                            folder.id !in outfitsSnapshot.loadedOutfitFolderIds &&
                            folder.id !in loadingOutfitIds
                        ) {
                            onLoadingOutfitIdsChange { it + folder.id }
                            actionScope.launch {
                                try {
                                    val err =
                                        executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                            host.session.fetchInventoryFolders(listOf(folder.id))
                                        }
                                    if (err != null) {
                                        onFailedOutfitIdsChange { it + folder.id }
                                        onStatus(OutfitStatusMessage(err, isError = true))
                                    }
                                } finally {
                                    onLoadingOutfitIdsChange { it - folder.id }
                                }
                            }
                        }
                    }
                },
                onTogglePin = { val _ = host.togglePinnedOutfit(folder.id) },
                onRefreshThumbnail = { changeThumbnailTargetFolderId = folder.id.toString() },
                onWear = {
                    if (splitSelection?.isSplitDetailPaneActive == true) {
                        splitSelection.selectOutfitFolder(folder.id)
                    }
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = true) {
                                val res = host.session.wearOutfitFolderResult(folder.id, replace = true)
                                if (res.isSuccess) {
                                    host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                }
                                res
                            },
                        )
                    }
                },
                onAdd = {
                    if (splitSelection?.isSplitDetailPaneActive == true) {
                        splitSelection.selectOutfitFolder(folder.id)
                    }
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = false) {
                                val res = host.session.wearOutfitFolderResult(folder.id, replace = false)
                                if (res.isSuccess) {
                                    host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                }
                                res
                            },
                        )
                    }
                },
                onRemove = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitRemoveAction(
                                folderName = folder.name,
                                fallbackSuccess = ctx.getString(ViewerResourceBridge.stringResByName("outfits_remove_folder_success_fallback", "Removed %1\$s"), folder.name),
                                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("outfits_remove_folder_failed_fallback", "Could not remove %1\$s"), folder.name),
                            ) {
                                host.session.removeOutfitFolderResult(folder.id)
                            },
                        )
                    }
                },
                onRename = { onRename(folder) },
                onEditTags = { onEditTags(folder) },
                tags = outfitTagsByFolder[folder.id].orEmpty(),
                dominantColors = outfitColorsByFolder[folder.id].orEmpty(),
                targetColorArgb = selectedColorArgb,
                onDelete = { onDelete(folder) },
                onFindOriginalItem = { contentItem ->
                    val resolvedName = host.session.inventory.value.resolveItem(contentItem).name.ifBlank { contentItem.name }
                    host.requestInventoryReveal(contentItem.id, fallbackName = resolvedName)
                },
                onEditWearableItem = { worn ->
                    host.requestWearableEdit(worn.wearableType, worn.itemId)
                },
                compactMode = compactMode,
                folderPathSubtitle = if (isSearchActive) outfitsSnapshot.outfitFolderRelativePaths[folder.id] else null,
                modifier = cardModifier,
            )
        }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val contentWidthPolicy = if (gridViewMode) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = contentWidthPolicy.defaultMaxWidth,
        lookMeasure = look.measure,
        widthPolicy = contentWidthPolicy,
    )
    PredictiveBackContentHost(
        enabled = currentCategoryId != null,
        onBack = { onCurrentCategoryIdRawChange(outfitsSnapshot.parentCategoryFolderId(currentCategoryId)?.toString()) },
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            ResponsiveLazyTileGrid(
                minColumnWidth = adaptiveGridMinCellSize(156.dp),
                maxColumns = 4,
                modifier = Modifier
                    .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                    .fillMaxWidth()
                    .fillMaxHeight(),
                gridModifier = Modifier.testTag("outfits_content_grid"),
                contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                outfitsReconnectingBannerItem(isConnected)
                if (showStarterOnboardingBanner) {
                    item(key = "outfits_starter_onboarding_banner", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsStarterOnboardingBanner(
                            onChooseStarterAvatar = onOpenStartersSubView,
                            onDismiss = onDismissStarterBanner,
                        )
                    }
                }
                if (tryOnSession != null || tryOnHandoff != null) {
                    item(key = "outfits_try_on_sandbox_banner", span = { GridItemSpan(maxLineSpan) }) {
                        TryOnSandboxBannerHost(
                            host = host,
                            maxWidth = effectiveMaxWidth.takeIf { it != Dp.Unspecified } ?: 560.dp,
                        )
                    }
                }
                item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) { heroHeader() }
                if (breadcrumbTrail.isNotEmpty()) {
                    item(key = "outfits_breadcrumb_bar", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsBreadcrumbBar(
                            breadcrumbTrail = breadcrumbTrail,
                            onNavigateRoot = { onCurrentCategoryIdRawChange(null) },
                            onNavigateUp = { onCurrentCategoryIdRawChange(outfitsSnapshot.parentCategoryFolderId(currentCategoryId)?.toString()) },
                            onNavigateToCategory = { onCurrentCategoryIdRawChange(it.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (topLevelCategories.isNotEmpty() && !isSearchActive) {
                    item(key = "outfits_category_quick_chips", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsCategoryQuickChipsRow(
                            topLevelCategories = topLevelCategories,
                            activeTopLevelCategoryId = breadcrumbTrail.firstOrNull()?.folder?.id,
                            onSelectRoot = { onCurrentCategoryIdRawChange(null) },
                            onSelectCategory = { onCurrentCategoryIdRawChange(it.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (!isSearchActive && visibleCategories.isNotEmpty()) {
                    item(key = "sec_outfit_folders", span = { GridItemSpan(maxLineSpan) }) {
                        ThemedSectionTitle(stringResource(FeatureInventoryR.string.outfits_folder_tree_folders_section, visibleCategories.size))
                    }
                    gridItems(
                        visibleCategories,
                        key = { "outfit_cat_${it.folder.id}" },
                        span = if (gridViewMode) null else { _ -> GridItemSpan(maxLineSpan) },
                    ) { catNode ->
                        OutfitCategoryFolderCard(
                            node = catNode,
                            onOpenFolder = { onCurrentCategoryIdRawChange(catNode.folder.id.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                item(key = "sec_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                    val savedTitle = if (isSearchActive) {
                        "Saved Outfits (${filteredOutfitFolders.size}/${outfitFolders.size})"
                    } else {
                        "Saved Outfits (${filteredOutfitFolders.size})"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ThemedSectionTitle(savedTitle, modifier = Modifier.weight(1f))
                        ThemedChip(
                            label = stringResource(
                                if (gridViewMode) FeatureInventoryR.string.outfits_view_mode_list else FeatureInventoryR.string.outfits_view_mode_grid,
                            ),
                            icon = if (gridViewMode) LinkpointIcons.Layout.ViewList else LinkpointIcons.Nav.TilesGrid,
                            accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_view_mode_toggle_cd),
                            onClick = { gridViewMode = !gridViewMode },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_view_mode_toggle"),
                        )
                    }
                }
                item(key = "saved_outfit_color_filters", span = { GridItemSpan(maxLineSpan) }) {
                    OutfitColorSwatchFilterBar(
                        selectedColorArgb = selectedColorArgb,
                        onSelectColorArgb = { selectedColorArgb = it },
                        testTagPrefix = "outfits",
                        onMatchColorClick = { showColorMatcher = true },
                    )
                }
                if (availableOutfitTags.isNotEmpty()) {
                    item(key = "saved_outfit_tag_filters", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitTagFilterChipsRow(
                            availableTags = availableOutfitTags,
                            selectedTag = effectiveSelectedTag,
                            onSelectTag = { selectedTag = it },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (filteredOutfitFolders.isEmpty() && (isSearchActive || visibleCategories.isEmpty()) && !loading) {
                    item(key = "no_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                when {
                                    myOutfitsId == null -> stringResource(FeatureInventoryR.string.settings_outfits_no_my_outfits_folder)
                                    isSearchActive && outfitFolders.isNotEmpty() -> stringResource(ViewerResourceBridge.stringResByName("outfits_no_matching_saved", "No saved outfits match your search."))
                                    currentCategoryId != null -> stringResource(ViewerResourceBridge.stringResByName("outfits_folder_tree_empty_folder", "No outfits in this folder yet."))
                                    else -> stringResource(FeatureInventoryR.string.settings_outfits_no_saved_folders)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            if (outfitFolders.isEmpty() && currentCategoryId == null) {
                                ThemedButton(
                                    onClick = onOpenStartersSubView,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("outfits_saved_choose_starter_button"),
                                ) {
                                    Text(stringResource(ViewerResourceBridge.stringResByName("outfits_choose_starter_avatar", "Choose a Starter Avatar")))
                                }
                            }
                        }
                    }
                }
                if (gridViewMode) {
                    gridItems(filteredOutfitFolders, key = { "outfit_${it.id}" }) { folder ->
                        renderSavedOutfitCard(folder, true, Modifier.fillMaxWidth())
                    }
                } else {
                    gridItems(
                        filteredOutfitFolders,
                        key = { "outfit_${it.id}" },
                        span = { GridItemSpan(maxLineSpan) },
                    ) { folder ->
                        renderSavedOutfitCard(folder, false, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    OutfitCameraColorMatcherHost(
        host = host,
        visible = showColorMatcher,
        selectedColorArgb = selectedColorArgb,
        onColorSelected = { argb ->
            selectedColorArgb = argb
            showColorMatcher = false
        },
        onDismiss = { showColorMatcher = false },
    )

    val pendingThumbnailFolderId = changeThumbnailTargetFolderId
    if (pendingThumbnailFolderId != null) {
        val parsedId = runCatching { UUID.fromString(pendingThumbnailFolderId) }.getOrNull()
        val latestFolder = if (parsedId != null) {
            outfitFolders.firstOrNull { it.id == parsedId }
                ?: host.session.inventory.collectAsStateWithLifecycle().value.folders[parsedId]
        } else {
            null
        }
        if (latestFolder != null) {
            ChangeThumbnailSheet(
                host = host,
                target = ChangeThumbnailTarget.OutfitFolder(latestFolder),
                onDismiss = { changeThumbnailTargetFolderId = null },
                onStatusMessage = { msg, isErr ->
                    onStatus(OutfitStatusMessage(msg, isError = isErr))
                },
            )
        } else {
            LaunchedEffect(pendingThumbnailFolderId) {
                changeThumbnailTargetFolderId = null
            }
        }
    }
    AttachmentConflictCoordinatorHost(
        host = host,
        coordinator = attachConflictCoordinator,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        onStatus = onStatus,
    )
}

@Composable
fun OutfitsAndWornFolderActionDialogs(
    host: ViewerHost,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    editTagsTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissEditTags: () -> Unit,
    renameTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissRename: () -> Unit,
    deleteTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissDelete: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    editTagsTarget?.let { target ->
        val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
        OutfitTagEditorDialog(
            outfitName = target.name,
            initialTags = outfitTagsByFolder[target.id].orEmpty(),
            onSave = { updatedTags ->
                host.saveOutfitTags(
                    folderId = target.id,
                    tags = updatedTags,
                    fallbackName = target.name,
                )
                onDismissEditTags()
            },
            onDismiss = onDismissEditTags,
        )
    }
    val pendingRename = renameTarget
    if (pendingRename != null) {
        val canConfirmRename = isConnected && !isOutfitMutationBusy
        RenameOutfitDialog(
            host = host,
            initialName = pendingRename.name,
            confirmEnabled = canConfirmRename,
            onDismiss = onDismissRename,
            onRename = { newName ->
                if (!isConnected || isOutfitMutationBusy) return@RenameOutfitDialog
                val target = pendingRename
                onDismissRename()
                scope.launch {
                    try {
                        val res = host.session.renameInventoryFolderResult(target.id, newName)
                        onStatus(
                            OutfitStatusMessage(
                                text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                    ctx.getString(FeatureInventoryR.string.settings_outfits_status_renamed_outfit, newName)
                                },
                                isError = !res.isSuccess,
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onStatus(
                            OutfitStatusMessage(
                                text = e.toUserFacingError(ctx, fallbackResId = FeatureInventoryR.string.settings_outfits_error_rename_outfit),
                                isError = true,
                            ),
                        )
                    }
                }
            },
        )
    }

    val pendingDelete = deleteTarget
    if (pendingDelete != null) {
        val inv by host.session.inventory.collectAsStateWithLifecycle()
        val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
        val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
        val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
            inv.activeWornItemIds(
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
            )
        }
        val wornBlockerReason = remember(inv, pendingDelete.id, pendingDelete.name, activeWornItemIds) {
            inv.firstWornDescendantItem(pendingDelete.id, activeWornItemIds)?.let { worn ->
                SessionNoticeReason.AncestorContainsWornItem(
                    folderName = pendingDelete.name,
                    wornItemName = worn.name,
                    action = WornItemBlockedAction.DELETE,
                )
            }
        }
        val canConfirmDelete = isConnected && !isOutfitMutationBusy && wornBlockerReason == null
        ThemedDialog(
            title = stringResource(FeatureInventoryR.string.settings_outfits_appearance_delete, pendingDelete.name),
            onDismissRequest = onDismissDelete,
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmDelete,
                    onClick = {
                        if (!isConnected || isOutfitMutationBusy) return@ThemedButton
                        val target = pendingDelete
                        val liveInv = host.session.inventory.value
                        val liveBlocker = liveInv.firstWornDescendantItem(
                            folderId = target.id,
                            activeWornItemIds = host.session.activeWornItemIds(liveInv),
                        )
                        if (liveBlocker != null) {
                            onDismissDelete()
                            onStatus(
                                OutfitStatusMessage(
                                    text = SessionNoticeReason.AncestorContainsWornItem(
                                        folderName = target.name,
                                        wornItemName = liveBlocker.name,
                                        action = WornItemBlockedAction.DELETE,
                                    ).toLocalizedMessage(ctx),
                                    isError = true,
                                ),
                            )
                            return@ThemedButton
                        }
                        onDismissDelete()
                        scope.launch {
                            try {
                                val res = host.session.deleteInventoryFolderResult(target.id)
                                if (res is OutfitActionResult.Success) {
                                    host.deleteOutfitLookbookEntry(target.id)
                                }
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(FeatureInventoryR.string.settings_outfits_status_deleted_outfit, target.name)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val fallback = ctx.getString(FeatureInventoryR.string.settings_outfits_error_delete_outfit, target.name)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = e.toUserFacingError(ctx, fallbackMessage = fallback),
                                        isError = true,
                                    ),
                                )
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("delete_outfit_confirm"),
                ) { Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_delete_2)) }
            },
            dismissButton = {
                ThemedButton(
                    onClick = onDismissDelete,
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
            },
        ) {
            if (wornBlockerReason != null) {
                Text(
                    text = wornBlockerReason.toLocalizedMessage(),
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_removes_this_outfit_folder_and))
            }
        }
    }
}
