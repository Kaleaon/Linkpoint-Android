package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.data.WardrobeHygieneScanner
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGrid
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGridSection
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val HYGIENE_SCAN_DEBOUNCE_MS = 300L

/**
 * Resolves the remote Second Life texture asset UUID for an outfit folder in Official Viewer
 * priority order (`lloutfitgallery.cpp:L1320-L1371`):
 * 1. Server-synced `folder.thumbnailId` (`thumbnail.asset_id`), when non-null, non-nil, and
 *    not a BoM sentinel (`IMG_USE_BAKED_*` names no thumbnail texture; blank/invisible stay real).
 * 2. Legacy texture link inside `inv.items[folder.id]` (an item whose resolved asset type is
 *    `ASSET_TEXTURE = 0` with a non-nil, non-BoM `assetId`).
 * 3. `null` when neither is present.
 */
fun resolveOutfitRemoteTextureId(
    folder: InventoryFolder,
    inv: InventoryState,
): UUID? {
    val synced = folder.thumbnailId?.takeUnless {
        it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
    }
    if (synced != null) return synced
    val children = inv.items[folder.id].orEmpty()
    for (item in children) {
        val resolved = inv.resolveItem(item)
        if (resolved.assetType == InventoryActionLogic.ASSET_LINK) continue
        if (inv.effectiveAssetTypeForResolved(resolved) == InventoryActionLogic.ASSET_TEXTURE) {
            val candidate = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: item.assetId?.takeUnless { it == Messages.NULL_UUID }
            val assetId = candidate?.takeUnless { AvatarTextureSlots.isBomSentinel(it) }
            if (assetId != null) return assetId
        }
    }
    return null
}

/**
 * Shared 4:3 visual thumbnail container used by both [OutfitLookbookSheet] and
 * [OutfitsAppearanceScreen]. Resolves thumbnails in Official Viewer order:
 * 1. Synced `folder.thumbnailId` via [ViewerHost.textures] (cached per account in [OutfitLookbookStore]).
 * 2. Legacy texture link inside the outfit folder.
 * 3. Per-account local WebP preview in [OutfitLookbookStore].
 * 4. Styled fallback icon with optional item count.
 */
@Composable
fun OutfitLookbookThumbnailBox(
    host: ViewerHost,
    folder: InventoryFolder,
    isActive: Boolean,
    isPinned: Boolean,
    thumbnailRevision: Long,
    itemCount: Int?,
    onTogglePin: () -> Unit,
    pinButtonTestTag: String,
    activeBadgeTestTag: String,
    modifier: Modifier = Modifier,
    invSnapshot: InventoryState? = null,
    fetchRemoteTexture: suspend (UUID) -> TextureData? = { id -> host.textures.awaitTexture(id) },
) {
    LocalOutfitsRecompositionObserver.current?.onLookbookThumbnailBoxComposed()
    val cs = MaterialTheme.colorScheme
    val effectiveInv = if (invSnapshot != null) {
        invSnapshot
    } else {
        val outfitsSnapshot by host.session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
        remember(outfitsSnapshot) { host.session.inventory.value }
    }
    val accountScope = host.activeAccountKey()
    val remoteTextureId = remember(folder.id, folder.thumbnailId, effectiveInv) {
        resolveOutfitRemoteTextureId(folder, effectiveInv)
    }
    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = folder.id,
        key3 = Triple(remoteTextureId, thumbnailRevision, folder.thumbnailId),
    ) {
        value = resolveOutfitThumbnailBitmap(
            store = host.outfitLookbookStore,
            accountScope = accountScope,
            folderId = folder.id,
            remoteTextureId = remoteTextureId,
            fetchRemoteTexture = fetchRemoteTexture,
            fallbackName = folder.name,
            onDominantColorsIndexed = { colors ->
                host.updateOutfitDominantColorsInMemory(folder.id, colors)
            },
        )
    }
    DisposableEffect(thumbnailBitmap) {
        val current = thumbnailBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    val imageBitmap = remember(thumbnailBitmap) {
        thumbnailBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(LocalLinkpointLook.current.cardShape)
            .background(cs.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = folder.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("outfit_thumb_image_${folder.id}"),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding).testTag("outfit_thumb_fallback_${folder.id}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
                if (itemCount != null) {
                    Text(
                        text = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("world_outfit_lookbook_item_count", "%1\$d item", "%1\$d items"),
                            itemCount,
                            itemCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (isActive) {
            ThemedSurface(
                shape = LocalLinkpointLook.current.badgeShape,
                containerColor = cs.primaryContainer,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .testTag(activeBadgeTestTag),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("outfits_active_badge", "Active")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                )
            }
        }
        ThemedEntityIconButton(
            icon = LinkpointIcons.Action.Pin,
            actionLabel = stringResource(
                if (isPinned) {
                    UiComponentsR.string.world_outfit_lookbook_unpin_action
                } else {
                    UiComponentsR.string.world_outfit_lookbook_pin_action
                },
            ),
            entityName = folder.name,
            tint = if (isPinned) cs.primary else cs.onSurfaceVariant,
            iconSize = 18.dp,
            onClick = onTogglePin,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag(pinButtonTestTag),
        )
    }
}

fun extractSavedOutfitFolderId(result: SaveOutfitResult): UUID? = when (result) {
    is SaveOutfitResult.Success -> result.folderId
    is SaveOutfitResult.PartialFailure -> result.folderId
    is SaveOutfitResult.Failed, SaveOutfitResult.NotConnected -> null
}

private sealed interface LookbookGridEntry {
    val gridKey: Any

    data class Category(val node: OutfitCategoryFolderNode) : LookbookGridEntry {
        override val gridKey: Any get() = "lookbook_cat_${node.folder.id}"
    }

    data class Outfit(val folder: InventoryFolder) : LookbookGridEntry {
        override val gridKey: Any get() = folder.id
    }
}

/**
 * Dockable lookbook sheet rendered inside `world_docked_tool_host` on [WorldScreen] so residents
 * can browse visual outfit thumbnails, filter pinned favorites, save new outfits with a live
 * viewport frame, and wear/add looks while orbiting their 3D avatar above.
 */
@Composable
fun OutfitLookbookSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)? = null,
) {
    val recompositionObserver = LocalOutfitsRecompositionObserver.current
    recompositionObserver?.onOutfitLookbookSheetComposed()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits", "Outfits")),
            testTag = "outfit_lookbook_rlva_locked",
            modifier = modifier,
        )
        return
    }
    val outfitsSnapshot by host.session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
    val invSnapshot = remember(outfitsSnapshot) { host.session.inventory.value }
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
    val isOutfitSwapBusy = isOutfitMutationBusy
    val loadContentsFailedMsg = stringResource(ViewerResourceBridge.stringResByName("outfits_load_contents_failed", "Could not load outfit contents."))

    var localExpanded by rememberSaveable { mutableStateOf(true) }
    val expanded = collapsedOverride?.let { !it } ?: localExpanded
    val toggleExpanded: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localExpanded = !localExpanded
        }
    }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var currentCategoryIdRaw by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by remember { mutableStateOf<OutfitTag?>(null) }
    var selectedColorArgb by rememberSaveable { mutableStateOf<Int?>(null) }
    var showColorMatcher by remember { mutableStateOf(false) }
    var hygieneOpen by rememberSaveable { mutableStateOf(false) }
    var showFullInventoryHygiene by rememberSaveable { mutableStateOf(false) }
    var isHygieneCleaning by remember { mutableStateOf(false) }
    var hygieneRefreshRevision by remember { mutableIntStateOf(0) }
    var hygieneUndoAvailable by remember { mutableStateOf(false) }
    var hygieneTrashProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val undoExecutor = remember(host.session) {
        ViewerSessionInventoryUndoExecutor(host.session)
    }
    val undoTrashActionLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_undo_action_trash", "move to Trash"))
    val undoTargetMissingMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_undo_target_missing", "Cannot undo: item or folder no longer exists."))
    val bulkVerbDeleting = stringResource(ViewerResourceBridge.stringResByName("inventory_bulk_verb_deleting", "Moving to Trash"))
    var editTagsTarget by remember { mutableStateOf<InventoryFolder?>(null) }
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val outfitColorsByFolder by host.outfitColorsByFolder.collectAsStateWithLifecycle()
    val outfitWearHistoryByFolder by host.outfitWearHistoryByFolder.collectAsStateWithLifecycle()
    val isCrawling by remember(host.session) {
        host.session.inventoryCrawlProgress
            .map { it.isCrawling }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    var hygieneReport by remember { mutableStateOf(WardrobeHygieneReport()) }
    var status by remember { mutableStateOf<OutfitStatusMessage?>(null) }
    val attachConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = { status = it },
    )
    var showSaveOutfit by remember { mutableStateOf(false) }
    var candidateThumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var expandedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var loadingOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var failedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var refreshing by remember { mutableStateOf(false) }

    val cofId = outfitsSnapshot.cofId
    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId

    LaunchedEffect(
        outfitsSnapshot,
        isCrawling,
        outfitWearHistoryByFolder,
        activeBaseOutfitId,
        hygieneRefreshRevision,
    ) {
        if (!hygieneOpen) {
            delay(HYGIENE_SCAN_DEBOUNCE_MS)
        }
        val currentInv = host.session.inventory.value
        val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(
            currentInv,
            host.session.inventoryCrawlProgress.value,
        )
        val scanned = withContext(Dispatchers.Default) {
            WardrobeHygieneScanner.scan(
                state = currentInv,
                isCrawlComplete = isCrawlComplete,
                wearHistoryByFolder = outfitWearHistoryByFolder,
                activeBaseOutfitId = activeBaseOutfitId,
            )
        }
        hygieneReport = scanned
        recompositionObserver?.onWardrobeHygieneScanExecuted(scanned.totalIssueCount)
    }

    LaunchedEffect(
        isConnected,
        cofId,
        myOutfitsId,
        outfitsSnapshot.cofLoaded,
        outfitsSnapshot.myOutfitsLoaded,
    ) {
        if (!isConnected) return@LaunchedEffect
        val fetchError = fetchOutfitScreenFolders(
            cofId = cofId,
            myOutfitsId = myOutfitsId,
            loadedFolders = outfitsSnapshot.loadedFolderIds,
            fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_load_outfit_folders", "Could not load outfit folders.")),
            context = ctx,
            fetchFolders = host.session::fetchInventoryFolders,
        )
        if (!fetchError.isNullOrBlank()) {
            status = OutfitStatusMessage(fetchError, isError = true)
        }
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            failedOutfitIds = emptySet()
            if (status?.isError == true) {
                status = null
            }
        }
    }

    LaunchedEffect(isConnected, expandedOutfitIds, outfitsSnapshot.loadedOutfitFolderIds) {
        val loadedOutfitFolders = outfitsSnapshot.loadedOutfitFolderIds
        val clearedFailed = failedOutfitIds.filter { it in loadedOutfitFolders || it !in expandedOutfitIds }
        if (clearedFailed.isNotEmpty()) {
            failedOutfitIds = failedOutfitIds - clearedFailed.toSet()
        }
        if (!isConnected) return@LaunchedEffect
        val toReload = selectExpandedOutfitFoldersToReload(
            expandedOutfitIds = expandedOutfitIds,
            loadedFolders = loadedOutfitFolders,
            loadingOutfitIds = loadingOutfitIds,
            failedOutfitIds = failedOutfitIds,
        )
        if (toReload.isEmpty()) return@LaunchedEffect
        loadingOutfitIds = loadingOutfitIds + toReload
        scope.launch {
            try {
                val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                    host.session.fetchInventoryFolders(toReload)
                }
                if (err != null) {
                    failedOutfitIds = failedOutfitIds + toReload
                    status = OutfitStatusMessage(err, isError = true)
                }
            } finally {
                loadingOutfitIds = loadingOutfitIds - toReload.toSet()
            }
        }
    }

    val outfitFolders = outfitsSnapshot.savedOutfitFolders
    val currentCategoryId = remember(currentCategoryIdRaw, outfitsSnapshot.outfitCategoryFolders) {
        resolveEffectiveOutfitCategoryId(currentCategoryIdRaw, outfitsSnapshot)
    }
    LaunchedEffect(isConnected, currentCategoryId, outfitsSnapshot.loadedOutfitCategoryFolderIds) {
        val catId = currentCategoryId ?: return@LaunchedEffect
        if (isConnected && catId !in outfitsSnapshot.loadedOutfitCategoryFolderIds) {
            val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                host.session.fetchInventoryFolders(listOf(catId))
            }
            if (err != null) {
                status = OutfitStatusMessage(err, isError = true)
            }
        }
    }
    val breadcrumbTrail = remember(currentCategoryId, outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.breadcrumbTrail(currentCategoryId)
    }
    val visibleCategories = remember(currentCategoryId, outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.directChildCategories(currentCategoryId)
    }
    val availableTags = remember(outfitFolders, outfitTagsByFolder) {
        collectDistinctOutfitTags(outfitFolders.map { outfitTagsByFolder[it.id].orEmpty() })
    }
    val effectiveSelectedTag = remember(selectedTag, availableTags) {
        selectedTag?.takeIf { sel -> availableTags.any { it.matchesTag(sel) } }
    }
    val isSearchOrFilterActive = searchQuery.isNotBlank() || effectiveSelectedTag != null || selectedColorArgb != null || pinnedOnly
    val pinnedCount = remember(outfitFolders, pinnedIds) {
        outfitFolders.count { it.id in pinnedIds }
    }
    val visibleOutfits = remember(
        outfitsSnapshot,
        currentCategoryId,
        isSearchOrFilterActive,
        searchQuery,
        pinnedIds,
        pinnedOnly,
        outfitTagsByFolder,
        effectiveSelectedTag,
        outfitColorsByFolder,
        selectedColorArgb,
    ) {
        val baseFolders = selectVisibleWearableOutfits(outfitsSnapshot, currentCategoryId, isSearchOrFilterActive)
        val searched = InventoryActionLogic.filterSavedOutfits(
            folders = baseFolders,
            state = invSnapshot,
            query = searchQuery,
            tagsByFolderId = outfitTagsByFolder,
            selectedTag = effectiveSelectedTag,
            dominantColorsByFolderId = outfitColorsByFolder,
            targetColorArgb = selectedColorArgb,
            relativePathsByFolderId = outfitsSnapshot.outfitFolderRelativePaths,
        )
        val ordered = if (selectedColorArgb != null) {
            searched
        } else {
            OutfitLookbookStore.sortOutfitsWithPinnedFirst(searched, pinnedIds)
        }
        if (pinnedOnly) ordered.filter { it.id in pinnedIds } else ordered
    }

    val compactHeightViewport = rememberWindowHeightDp() < 480.dp
    val sheetModifier = if (expanded) {
        modifier
            .fillMaxWidth()
            .then(if (embeddedInSheet) Modifier else Modifier.fillMaxHeight(if (compactHeightViewport) 0.9f else 0.55f))
            .testTag("outfit_lookbook_sheet")
    } else {
        modifier
            .fillMaxWidth()
            .testTag("outfit_lookbook_sheet")
    }

    ThemedToolPanel(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits", "Outfits")),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "outfit_lookbook_close",
        closeContentDescription = stringResource(UiComponentsR.string.world_outfit_lookbook_close_cd),
        showBody = expanded,
        scrollableBody = visibleOutfits.isEmpty() && (isSearchOrFilterActive || visibleCategories.isEmpty()),
        headerActions = {
            ThemedIconButton(
                onClick = {
                    if (!isConnected || refreshing) return@ThemedIconButton
                    scope.launch {
                        refreshing = true
                        if (status?.isError == true) {
                            status = null
                        }
                        val toRefreshExpanded = expandedOutfitIds.filter { it !in loadingOutfitIds }.toSet()
                        val categoryFolderIds = breadcrumbTrail.map { it.folder.id }.ifEmpty { listOfNotNull(currentCategoryId) }
                        failedOutfitIds = failedOutfitIds - toRefreshExpanded
                        loadingOutfitIds = loadingOutfitIds + toRefreshExpanded
                        try {
                            val fetchError = fetchOutfitScreenFolders(
                                cofId = cofId,
                                myOutfitsId = myOutfitsId,
                                loadedFolders = null,
                                expandedOutfitIds = toRefreshExpanded,
                                categoryFolderIds = categoryFolderIds,
                                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_refresh_outfit_folders", "Could not refresh outfit folders.")),
                                context = ctx,
                                fetchFolders = host.session::fetchInventoryFolders,
                            )
                            if (!fetchError.isNullOrBlank()) {
                                failedOutfitIds = failedOutfitIds + toRefreshExpanded
                                status = OutfitStatusMessage(fetchError, isError = true)
                            }
                        } finally {
                            loadingOutfitIds = loadingOutfitIds - toRefreshExpanded
                            refreshing = false
                        }
                    }
                },
                enabled = isConnected && !refreshing,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("outfit_lookbook_refresh"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_outfits_refresh_cd", "Refresh outfits")),
                )
            }
            ThemedIconButton(
                onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) searchQuery = ""
                },
                checked = searchOpen,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("outfit_lookbook_search_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_outfit_lookbook_search_cd", "Search outfits")),
                    tint = if (searchOpen) cs.primary else cs.onSurfaceVariant,
                )
            }
            ThemedToolPanelCollapseButton(
                collapsed = !expanded,
                onToggle = toggleExpanded,
                testTag = "outfit_lookbook_collapse_toggle",
            )
        },
        embeddedInSheet = embeddedInSheet,
        modifier = sheetModifier,
    ) {
        if (searchOpen) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("world_outfit_lookbook_search_cd", "Search outfits")),
                placeholder = { Text(stringResource(ViewerResourceBridge.stringResByName("outfits_search_placeholder", "Search outfits & worn items…"))) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("outfit_lookbook_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("outfits_search_clear_cd", "Clear outfit search")),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("outfit_lookbook_search_field"),
            )
        }

        ThemedFlowActionRow(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("outfits_save_as", "Save As")),
                icon = LinkpointIcons.Media.Camera,
                enabled = isConnected && !isOutfitMutationBusy,
                accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_save_as_cd", "Save current outfit as a new folder")),
                onClick = {
                    scope.launch {
                        val captured = runCatchingCancellable {
                            val live = onCaptureViewportBitmap?.invoke()
                            if (live != null) {
                                withContext(Dispatchers.Default) {
                                    val scaled = OutfitLookbookStore.downscaleThumbnail(live)
                                    if (scaled !== live && !live.isRecycled) {
                                        live.recycle()
                                    }
                                    scaled
                                }
                            } else {
                                host.captureOutfitCandidateBitmap()
                            }
                        }.getOrNull()
                        candidateThumbnail = captured
                        showSaveOutfit = true
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfit_lookbook_save_as"),
            )
            val hygieneChipLabel = if (hygieneReport.totalIssueCount > 0) {
                "${stringResource(UiComponentsR.string.outfits_hygiene_button)} (${hygieneReport.totalIssueCount})"
            } else {
                stringResource(UiComponentsR.string.outfits_hygiene_button)
            }
            ThemedChip(
                label = hygieneChipLabel,
                checked = hygieneOpen,
                accessibilityLabel = stringResource(UiComponentsR.string.outfits_hygiene_button_cd),
                onClick = { hygieneOpen = !hygieneOpen },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfit_lookbook_hygiene_toggle"),
            )
            ThemedChip(
                label = stringResource(UiComponentsR.string.world_outfit_lookbook_filter_all, outfitFolders.size),
                checked = !pinnedOnly,
                onClick = { pinnedOnly = false },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfit_lookbook_filter_all"),
            )
            ThemedChip(
                label = stringResource(UiComponentsR.string.world_outfit_lookbook_filter_pinned, pinnedCount),
                checked = pinnedOnly,
                onClick = { pinnedOnly = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfit_lookbook_filter_pinned"),
            )
        }

        OutfitColorSwatchFilterBar(
            selectedColorArgb = selectedColorArgb,
            onSelectColorArgb = { selectedColorArgb = it },
            testTagPrefix = "outfit_lookbook",
            onMatchColorClick = { showColorMatcher = true },
        )

        OutfitTagFilterChipsRow(
            availableTags = availableTags,
            selectedTag = effectiveSelectedTag,
            onSelectTag = { selectedTag = it },
            testTagPrefix = "outfit_lookbook",
        )

        if (breadcrumbTrail.isNotEmpty()) {
            OutfitsBreadcrumbBar(
                breadcrumbTrail = breadcrumbTrail,
                onNavigateRoot = { currentCategoryIdRaw = null },
                onNavigateUp = {
                    currentCategoryIdRaw = outfitsSnapshot.parentCategoryFolderId(currentCategoryId)?.toString()
                },
                onNavigateToCategory = { currentCategoryIdRaw = it.toString() },
                testTagPrefix = "outfit_lookbook",
            )
        }

        hygieneTrashProgress?.let { (done, total) ->
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("inventory_bulk_progress", "%1\$s (%2\$d/%3\$d)…"), bulkVerbDeleting, done, total),
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("outfit_lookbook_hygiene_progress"),
            )
        }

        status?.let { msg ->
            val showUndoButton = if (hygieneUndoAvailable && !isHygieneCleaning) {
                val undoState by host.inventoryUndoCoordinator.state.collectAsStateWithLifecycle()
                undoState.canUndo
            } else {
                false
            }
            if (showUndoButton) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (msg.isError) cs.error else cs.primary,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (msg.isError) {
                                    Modifier.linkpointAssertiveAlert()
                                } else {
                                    Modifier.linkpointPoliteStatus()
                                },
                            ).testTag("outfit_lookbook_status_banner"),
                    )
                    ThemedButton(
                        onClick = {
                            if (!isConnected || isHygieneCleaning || inventoryLocked) return@ThemedButton
                            isHygieneCleaning = true
                            hygieneUndoAvailable = false
                            val _ = scope.launch {
                                val outcome = try {
                                    host.inventoryUndoCoordinator.undo(undoExecutor)
                                } finally {
                                    isHygieneCleaning = false
                                }
                                when (outcome) {
                                    is InventoryUndoOutcome.Applied -> {
                                        val appliedMsg = formatUndoAppliedMessage(ctx, outcome, undoTrashActionLabel)
                                        status = OutfitStatusMessage(appliedMsg, isError = outcome.failedCount > 0)
                                        hygieneRefreshRevision += 1
                                    }

                                    is InventoryUndoOutcome.StaleTarget -> {
                                        status = OutfitStatusMessage(undoTargetMissingMsg, isError = true)
                                    }

                                    is InventoryUndoOutcome.Failed -> {
                                        val feedback = resolveUndoFailureFeedback(ctx, outcome)
                                        status = OutfitStatusMessage(feedback.message, isError = true)
                                    }

                                    InventoryUndoOutcome.NothingToApply -> Unit
                                }
                            }
                        },
                        variant = ThemedButtonVariant.TEXT,
                        enabled = isConnected && !isHygieneCleaning,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("outfit_lookbook_hygiene_undo"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo")))
                    }
                }
            } else {
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (msg.isError) cs.error else cs.primary,
                    modifier = Modifier
                        .then(
                            if (msg.isError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        ).testTag("outfit_lookbook_status_banner"),
                )
            }
        }

        if (visibleOutfits.isEmpty() && (isSearchOrFilterActive || visibleCategories.isEmpty())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                    .testTag("outfit_lookbook_empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(
                        when {
                            (searchQuery.isNotBlank() || effectiveSelectedTag != null || selectedColorArgb != null) && outfitFolders.isNotEmpty() -> ViewerResourceBridge.stringResByName("outfits_no_matching_saved", "No saved outfits match your search.")
                            pinnedOnly -> UiComponentsR.string.world_outfit_lookbook_empty_pinned
                            currentCategoryId != null -> ViewerResourceBridge.stringResByName("outfits_folder_tree_empty_folder", "No outfits in this folder yet.")
                            else -> UiComponentsR.string.world_outfit_lookbook_empty_all
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                if (outfitFolders.isEmpty() && !pinnedOnly && currentCategoryId == null) {
                    ThemedButton(
                        onClick = {
                            host.subViews.select(app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
                            host.requestAppNavigation(tab = "OUTFITS", clearMoreScreen = true)
                            onClose()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lookbook_choose_starter_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("outfits_choose_starter_avatar", "Choose a Starter Avatar")))
                    }
                }
            }
        } else {
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            val gridSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            val gridSections = remember(isSearchOrFilterActive, visibleCategories, visibleOutfits) {
                buildList {
                    if (!isSearchOrFilterActive && visibleCategories.isNotEmpty()) {
                        add(
                            CompactChromeAdaptiveGridSection<LookbookGridEntry>(
                                id = "categories",
                                items = visibleCategories.map { LookbookGridEntry.Category(it) },
                                key = { it.gridKey },
                            ),
                        )
                    }
                    if (visibleOutfits.isNotEmpty()) {
                        add(
                            CompactChromeAdaptiveGridSection<LookbookGridEntry>(
                                id = "outfits",
                                items = visibleOutfits.map { LookbookGridEntry.Outfit(it) },
                                key = { it.gridKey },
                            ),
                        )
                    }
                }
            }
            CompactChromeAdaptiveGrid(
                sections = gridSections,
                minCellSize = 156.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                    .testTag("outfit_lookbook_grid"),
                horizontalSpacing = gridSpacing,
                verticalSpacing = gridSpacing,
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
            ) { entry ->
                when (entry) {
                    is LookbookGridEntry.Category -> {
                        OutfitCategoryFolderCard(
                            node = entry.node,
                            onOpenFolder = { currentCategoryIdRaw = entry.node.folder.id.toString() },
                            testTagPrefix = "outfit_lookbook",
                        )
                    }

                    is LookbookGridEntry.Outfit -> {
                        val folder = entry.folder
                        OutfitLookbookOutfitCard(
                            host = host,
                            ctx = ctx,
                            scope = scope,
                            folder = folder,
                            outfitsSnapshot = outfitsSnapshot,
                            invSnapshot = invSnapshot,
                            wornWearables = wornWearables,
                            wornAttachmentIds = wornAttachmentIds,
                            isConnected = isConnected,
                            isOutfitSwapBusy = isOutfitSwapBusy,
                            activeBaseOutfitId = activeBaseOutfitId,
                            activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                            pinnedIds = pinnedIds,
                            thumbnailRevision = thumbnailRevision,
                            isSearchOrFilterActive = isSearchOrFilterActive,
                            outfitColorsByFolder = outfitColorsByFolder,
                            outfitTagsByFolder = outfitTagsByFolder,
                            selectedColorArgb = selectedColorArgb,
                            expandedOutfitIds = expandedOutfitIds,
                            loadingOutfitIds = loadingOutfitIds,
                            failedOutfitIds = failedOutfitIds,
                            loadContentsFailedMsg = loadContentsFailedMsg,
                            attachConflictCoordinator = attachConflictCoordinator,
                            onExpandedOutfitIdsChange = { expandedOutfitIds = it },
                            onLoadingOutfitIdsChange = { loadingOutfitIds = it },
                            onFailedOutfitIdsChange = { failedOutfitIds = it },
                            onEditTags = { editTagsTarget = it },
                            onStatus = { status = it },
                        )
                    }
                }
            }
        }
        if (hygieneOpen) {
            OutfitLookbookHygieneDrawerHost(
                host = host,
                ctx = ctx,
                scope = scope,
                hygieneReport = hygieneReport,
                isConnected = isConnected,
                isHygieneCleaning = isHygieneCleaning,
                isCrawling = isCrawling,
                onIsHygieneCleaningChange = { isHygieneCleaning = it },
                onClose = { hygieneOpen = false },
                onOpenFullInventoryHygiene = {
                    hygieneOpen = false
                    showFullInventoryHygiene = true
                },
                onStatus = { status = it },
                onHygieneRefresh = { hygieneRefreshRevision += 1 },
            )
        }
    }

    OutfitLookbookDialogsHost(
        host = host,
        scope = scope,
        isConnected = isConnected,
        isHygieneCleaning = isHygieneCleaning,
        isOutfitMutationBusy = isOutfitMutationBusy,
        showColorMatcher = showColorMatcher,
        selectedColorArgb = selectedColorArgb,
        showFullInventoryHygiene = showFullInventoryHygiene,
        editTagsTarget = editTagsTarget,
        outfitTagsByFolder = outfitTagsByFolder,
        showSaveOutfit = showSaveOutfit,
        candidateThumbnail = candidateThumbnail,
        attachConflictCoordinator = attachConflictCoordinator,
        onSelectedColorArgbChange = { selectedColorArgb = it },
        onDismissColorMatcher = { showColorMatcher = false },
        onCloseSheet = onClose,
        onDismissFullInventoryHygiene = { showFullInventoryHygiene = false },
        onIsHygieneCleaningChange = { isHygieneCleaning = it },
        onHygieneTrashProgressChange = { hygieneTrashProgress = it },
        onHygieneUndoAvailableChange = { hygieneUndoAvailable = it },
        onHygieneRefresh = { hygieneRefreshRevision += 1 },
        onDismissEditTags = { editTagsTarget = null },
        onDismissSaveOutfit = {
            showSaveOutfit = false
            candidateThumbnail = null
        },
        onStatus = { status = it },
    )
}

@Composable
private fun OutfitLookbookOutfitCard(
    host: ViewerHost,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    folder: InventoryFolder,
    outfitsSnapshot: app.linkpoint.core.model.OutfitsInventorySnapshot,
    invSnapshot: InventoryState,
    wornWearables: Map<app.linkpoint.core.model.WearableType, List<app.linkpoint.core.model.WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    activeBaseOutfitId: UUID?,
    activeOutfitOperationFolderId: UUID?,
    pinnedIds: Set<UUID>,
    thumbnailRevision: Long,
    isSearchOrFilterActive: Boolean,
    outfitColorsByFolder: Map<UUID, List<Int>>,
    outfitTagsByFolder: Map<UUID, List<OutfitTag>>,
    selectedColorArgb: Int?,
    expandedOutfitIds: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID>,
    loadContentsFailedMsg: String,
    attachConflictCoordinator: AttachmentConflictCoordinator,
    onExpandedOutfitIdsChange: (Set<UUID>) -> Unit,
    onLoadingOutfitIdsChange: (Set<UUID>) -> Unit,
    onFailedOutfitIdsChange: (Set<UUID>) -> Unit,
    onEditTags: (InventoryFolder) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isActive = folder.id == activeBaseOutfitId
    val isPinned = folder.id in pinnedIds
    val isThisOutfitBusy = activeOutfitOperationFolderId == folder.id
    val isFolderExpanded = folder.id in expandedOutfitIds
    val isFolderLoading = folder.id in loadingOutfitIds
    val isFolderFailed = folder.id in failedOutfitIds
    val itemCount = remember(outfitsSnapshot, folder.id) {
        if (folder.id in outfitsSnapshot.loadedOutfitFolderIds) {
            outfitsSnapshot.outfitFolderItems[folder.id]
                .orEmpty()
                .count { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
        } else {
            null
        }
    }
    val look = LocalLinkpointLook.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lookbook_outfit_card_${folder.id}"),
        border = if (isActive) look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth()) else null,
        accentBarColor = if (isActive) cs.primary else null,
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: full-bleed thumbnail header at top of lookbook card
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            OutfitLookbookThumbnailBox(
                host = host,
                folder = folder,
                isActive = isActive,
                isPinned = isPinned,
                thumbnailRevision = thumbnailRevision,
                itemCount = itemCount,
                onTogglePin = { val _ = host.togglePinnedOutfit(folder.id) },
                pinButtonTestTag = "lookbook_outfit_pin_${folder.id}",
                activeBadgeTestTag = "lookbook_outfit_active_${folder.id}",
                invSnapshot = invSnapshot,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = LocalLinkpointDensity.current.listSpacing, end = LocalLinkpointDensity.current.listSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded"))
                val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed"))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = stringResource(
                                if (isFolderExpanded) {
                                    ViewerResourceBridge.stringResByName("outfits_collapse_contents_cd")
                                } else {
                                    ViewerResourceBridge.stringResByName("outfits_expand_contents_cd")
                                },
                            ),
                        ) {
                            if (folder.id in expandedOutfitIds) {
                                onExpandedOutfitIdsChange(expandedOutfitIds - folder.id)
                                onFailedOutfitIdsChange(failedOutfitIds - folder.id)
                            } else {
                                onExpandedOutfitIdsChange(expandedOutfitIds + folder.id)
                                onFailedOutfitIdsChange(failedOutfitIds - folder.id)
                                if (isConnected && folder.id !in outfitsSnapshot.loadedOutfitFolderIds && folder.id !in loadingOutfitIds) {
                                    onLoadingOutfitIdsChange(loadingOutfitIds + folder.id)
                                    scope.launch {
                                        try {
                                            val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                                host.session.fetchInventoryFolders(listOf(folder.id))
                                            }
                                            if (err != null) {
                                                onFailedOutfitIdsChange(failedOutfitIds + folder.id)
                                                onStatus(OutfitStatusMessage(err, isError = true))
                                            }
                                        } finally {
                                            onLoadingOutfitIdsChange(loadingOutfitIds - folder.id)
                                        }
                                    }
                                }
                            }
                        }
                        .linkpointExpandableState(
                            expanded = isFolderExpanded,
                            expandedStateLabel = expandedStateLabel,
                            collapsedStateLabel = collapsedStateLabel,
                        )
                        .testTag("lookbook_outfit_expand_${folder.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val folderPath = if (isSearchOrFilterActive) {
                            outfitsSnapshot.outfitFolderRelativePaths[folder.id]
                        } else {
                            null
                        }
                        if (!folderPath.isNullOrBlank()) {
                            Text(
                                text = folderPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("lookbook_outfit_folder_path_${folder.id}"),
                            )
                        }
                    }
                    if (isThisOutfitBusy) {
                        CrystalLoader(
                            modifier = Modifier
                                .size(16.dp)
                                .linkpointPoliteStatus(stringResource(ViewerResourceBridge.stringResByName("outfits_updating_folder_status"), folder.name))
                                .testTag("lookbook_outfit_busy_${folder.id}"),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                    }
                    Icon(
                        imageVector = if (isFolderExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                OutfitDominantPaletteRow(
                    dominantColors = outfitColorsByFolder[folder.id].orEmpty(),
                    targetColorArgb = selectedColorArgb,
                    modifier = Modifier.testTag("lookbook_outfit_palette_${folder.id}"),
                )
                OutfitTagBadgesRow(
                    tags = outfitTagsByFolder[folder.id].orEmpty(),
                    modifier = Modifier.testTag("lookbook_outfit_tags_${folder.id}"),
                )
                if (isFolderExpanded) {
                    SavedOutfitContentsList(
                        folderId = folder.id,
                        inv = invSnapshot,
                        wornWearables = wornWearables,
                        wornAttachmentIds = wornAttachmentIds,
                        isLoadingContents = isFolderLoading,
                        isConnected = isConnected,
                        isOutfitSwapBusy = isOutfitSwapBusy,
                        isFailedContents = isFolderFailed,
                        onRetryLoadContents = {
                            if (isConnected && folder.id !in loadingOutfitIds) {
                                onFailedOutfitIdsChange(failedOutfitIds - folder.id)
                                onLoadingOutfitIdsChange(loadingOutfitIds + folder.id)
                                scope.launch {
                                    try {
                                        val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                            host.session.fetchInventoryFolders(listOf(folder.id))
                                        }
                                        if (err != null) {
                                            onFailedOutfitIdsChange(failedOutfitIds + folder.id)
                                            onStatus(OutfitStatusMessage(err, isError = true))
                                        }
                                    } finally {
                                        onLoadingOutfitIdsChange(loadingOutfitIds - folder.id)
                                    }
                                }
                            }
                        },
                        onWearItem = { contentItem: InventoryItem, replace: Boolean ->
                            if (!isOutfitSwapBusy && isConnected) {
                                attachConflictCoordinator.wearOrAttachItem(
                                    item = contentItem,
                                    replace = replace,
                                )
                            }
                        },
                        onTakeOffOrDetachItem = { contentItem: InventoryItem ->
                            if (!isOutfitSwapBusy && isConnected) {
                                val currentInv = host.session.inventory.value
                                val itemState = InventoryActionLogic.resolveSavedOutfitItemActions(
                                    state = currentInv,
                                    item = contentItem,
                                    wornWearables = wornWearables,
                                    wornAttachmentIds = wornAttachmentIds,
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
                        },
                        onRemoveItemFromOutfit = { contentItem: InventoryItem ->
                            if (!isOutfitSwapBusy && isConnected) {
                                val currentInv = host.session.inventory.value
                                val resolvedName = currentInv.resolveItem(contentItem).name.ifBlank { contentItem.name }
                                scope.launch {
                                    onStatus(
                                        executeOutfitItemRemoveFromOutfitAction(
                                            context = ctx,
                                            linkItem = contentItem,
                                            isConnected = isConnected,
                                            successMessage = ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_removed_from_outfit"), resolvedName),
                                            failureMessage = ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_remove_from_outfit_failed"), resolvedName),
                                            removeItem = { itemId ->
                                                host.session.removeOutfitItemLinkResult(itemId, folderId = folder.id)
                                            },
                                        ),
                                    )
                                }
                            }
                        },
                        testTagPrefix = "lookbook_outfit",
                        onFindOriginalItem = { contentItem ->
                            val currentInv = host.session.inventory.value
                            val resolvedName = currentInv.resolveItem(contentItem).name.ifBlank { contentItem.name }
                            host.requestInventoryReveal(contentItem.id, fallbackName = resolvedName)
                        },
                        onEditWearableItem = { worn ->
                            host.requestWearableEdit(worn.wearableType, worn.itemId)
                        },
                    )
                }
                val editTagsLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_action_edit_tags"))
                OutfitFolderActionBar(
                    entityName = folder.name,
                    enabled = isConnected && !isOutfitSwapBusy,
                    layout = OutfitFolderActionBarLayout.INLINE_CHIPS,
                    isActiveOutfit = isActive,
                    wearTestTag = "lookbook_outfit_wear_${folder.id}",
                    addTestTag = "lookbook_outfit_add_${folder.id}",
                    removeTestTag = "lookbook_outfit_remove_${folder.id}",
                    overflowButtonTestTag = "lookbook_outfit_more_${folder.id}",
                    extraOverflowActions = listOf(
                        OutfitFolderOverflowAction(
                            label = editTagsLabel,
                            icon = LinkpointIcons.Inventory.Tag,
                            testTag = "lookbook_outfit_edit_tags_${folder.id}",
                            onClick = { onEditTags(folder) },
                        ),
                    ),
                    onWear = {
                        if (!isConnected || isOutfitSwapBusy) return@OutfitFolderActionBar
                        scope.launch {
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
                        if (!isConnected || isOutfitSwapBusy) return@OutfitFolderActionBar
                        scope.launch {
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
                        if (!isConnected || isOutfitSwapBusy) return@OutfitFolderActionBar
                        scope.launch {
                            onStatus(
                                ctx.executeOutfitRemoveAction(
                                    folderName = folder.name,
                                    fallbackSuccess = ctx.getString(ViewerResourceBridge.stringResByName("outfits_remove_folder_success_fallback"), folder.name),
                                    fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("outfits_remove_folder_failed_fallback"), folder.name),
                                ) {
                                    host.session.removeOutfitFolderResult(folder.id)
                                },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun OutfitLookbookHygieneDrawerHost(
    host: ViewerHost,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    hygieneReport: WardrobeHygieneReport,
    isConnected: Boolean,
    isHygieneCleaning: Boolean,
    isCrawling: Boolean,
    onIsHygieneCleaningChange: (Boolean) -> Unit,
    onClose: () -> Unit,
    onOpenFullInventoryHygiene: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    onHygieneRefresh: () -> Unit,
) {
    WardrobeHygieneDrawer(
        report = hygieneReport,
        isConnected = isConnected,
        isCleaning = isHygieneCleaning,
        onClose = onClose,
        isCrawling = isCrawling,
        onScanRemainingFolders = {
            if (isConnected) {
                host.session.startInventoryCrawl(essentialOnly = false, includeLibrary = true)
            }
        },
        onOpenFullInventoryHygiene = onOpenFullInventoryHygiene,
        onConfirmCleanBrokenLinks = { entries ->
            if (!isConnected || isHygieneCleaning || entries.isEmpty()) return@WardrobeHygieneDrawer
            onIsHygieneCleaningChange(true)
            scope.launch {
                try {
                    val res = host.session.deleteInventoryLinksAsync(entries.map { it.linkItem })
                    onStatus(
                        if (res.failedCount == 0) {
                            OutfitStatusMessage(ctx.resources.getQuantityString(UiComponentsR.plurals.outfits_hygiene_cleaned_broken, res.succeededCount, res.succeededCount), isError = false)
                        } else {
                            OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true)
                        },
                    )
                    onHygieneRefresh()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onStatus(OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true))
                } finally {
                    onIsHygieneCleaningChange(false)
                }
            }
        },
        onConfirmDeleteEmptyFolders = { folders ->
            if (!isConnected || isHygieneCleaning || folders.isEmpty()) return@WardrobeHygieneDrawer
            onIsHygieneCleaningChange(true)
            scope.launch {
                try {
                    var deletedCount = 0
                    var failedCount = 0
                    for (emptyFolder in folders) {
                        val res = host.session.deleteInventoryFolderResult(emptyFolder.id)
                        if (res.isSuccess) {
                            host.deleteOutfitLookbookEntry(emptyFolder.id)
                            deletedCount++
                        } else {
                            failedCount++
                        }
                    }
                    onStatus(
                        if (failedCount == 0) {
                            OutfitStatusMessage(ctx.resources.getQuantityString(UiComponentsR.plurals.outfits_hygiene_cleaned_empty, deletedCount, deletedCount), isError = false)
                        } else {
                            OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true)
                        },
                    )
                    onHygieneRefresh()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onStatus(OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true))
                } finally {
                    onIsHygieneCleaningChange(false)
                }
            }
        },
        onConfirmCleanAll = { entries, folders ->
            if (!isConnected || isHygieneCleaning) return@WardrobeHygieneDrawer
            onIsHygieneCleaningChange(true)
            scope.launch {
                try {
                    var brokenCleaned = 0
                    var failed = 0
                    if (entries.isNotEmpty()) {
                        val linkRes = host.session.deleteInventoryLinksAsync(entries.map { it.linkItem })
                        brokenCleaned = linkRes.succeededCount
                        failed += linkRes.failedCount
                    }
                    var emptyDeleted = 0
                    for (emptyFolder in folders) {
                        val folderRes = host.session.deleteInventoryFolderResult(emptyFolder.id)
                        if (folderRes.isSuccess) {
                            host.deleteOutfitLookbookEntry(emptyFolder.id)
                            emptyDeleted++
                        } else {
                            failed++
                        }
                    }
                    onStatus(
                        if (failed == 0) {
                            OutfitStatusMessage(
                                ctx.getString(
                                    ViewerResourceBridge.stringResByName("outfits_hygiene_cleaned_combined"),
                                    ctx.resources.getQuantityString(UiComponentsR.plurals.outfits_hygiene_cleaned_broken_fragment, brokenCleaned, brokenCleaned),
                                    ctx.resources.getQuantityString(UiComponentsR.plurals.outfits_hygiene_cleaned_empty_fragment, emptyDeleted, emptyDeleted),
                                ),
                                isError = false,
                            )
                        } else {
                            OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true)
                        },
                    )
                    onHygieneRefresh()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onStatus(OutfitStatusMessage(ctx.getString(UiComponentsR.string.outfits_hygiene_cleanup_failed), isError = true))
                } finally {
                    onIsHygieneCleaningChange(false)
                }
            }
        },
    )
}

@Composable
private fun OutfitLookbookDialogsHost(
    host: ViewerHost,
    scope: kotlinx.coroutines.CoroutineScope,
    isConnected: Boolean,
    isHygieneCleaning: Boolean,
    isOutfitMutationBusy: Boolean,
    showColorMatcher: Boolean,
    selectedColorArgb: Int?,
    showFullInventoryHygiene: Boolean,
    editTagsTarget: InventoryFolder?,
    outfitTagsByFolder: Map<UUID, List<OutfitTag>>,
    showSaveOutfit: Boolean,
    candidateThumbnail: Bitmap?,
    attachConflictCoordinator: AttachmentConflictCoordinator,
    onSelectedColorArgbChange: (Int?) -> Unit,
    onDismissColorMatcher: () -> Unit,
    onCloseSheet: () -> Unit,
    onDismissFullInventoryHygiene: () -> Unit,
    onIsHygieneCleaningChange: (Boolean) -> Unit,
    onHygieneTrashProgressChange: (Pair<Int, Int>?) -> Unit,
    onHygieneUndoAvailableChange: (Boolean) -> Unit,
    onHygieneRefresh: () -> Unit,
    onDismissEditTags: () -> Unit,
    onDismissSaveOutfit: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    OutfitCameraColorMatcherHost(
        host = host,
        visible = showColorMatcher,
        selectedColorArgb = selectedColorArgb,
        onColorSelected = { argb ->
            onSelectedColorArgbChange(argb)
            onDismissColorMatcher()
        },
        onDismiss = onDismissColorMatcher,
    )

    InventoryHygieneSheetHost(
        visible = showFullInventoryHygiene,
        host = host,
        isConnected = isConnected,
        isMutationBusy = isHygieneCleaning || isOutfitMutationBusy,
        operationScope = scope,
        onJumpToFolder = { folder ->
            onDismissFullInventoryHygiene()
            onCloseSheet()
            host.requestInventoryReveal(
                itemId = folder.id,
                fallbackName = folder.name,
                isFolder = true,
                followLinks = false,
            )
        },
        onJumpToItem = { item ->
            onDismissFullInventoryHygiene()
            onCloseSheet()
            host.requestInventoryReveal(
                itemId = item.id,
                fallbackName = item.name,
                isFolder = false,
                followLinks = false,
            )
        },
        onBulkTrashBusyChange = { busy ->
            onIsHygieneCleaningChange(busy)
            if (!busy) {
                onHygieneTrashProgressChange(null)
            }
        },
        onBulkTrashProgress = { done, total ->
            onHygieneTrashProgressChange(done to total)
        },
        onBulkTrashCompleted = { result, summary, undoRecorded ->
            onHygieneTrashProgressChange(null)
            onHygieneUndoAvailableChange(undoRecorded)
            onStatus(
                OutfitStatusMessage(
                    text = summary,
                    isError = result.hasFailures && result.succeeded == 0,
                ),
            )
            onHygieneRefresh()
        },
        onBulkTrashFailed = { errorMessage ->
            onHygieneTrashProgressChange(null)
            onHygieneUndoAvailableChange(false)
            onStatus(OutfitStatusMessage(text = errorMessage, isError = true))
        },
        onDismiss = onDismissFullInventoryHygiene,
    )

    editTagsTarget?.let { target ->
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

    SaveOutfitDialogHost(
        visible = showSaveOutfit,
        host = host,
        candidateThumbnail = candidateThumbnail,
        scope = scope,
        confirmEnabled = isConnected && !isOutfitMutationBusy,
        onDismiss = onDismissSaveOutfit,
        onStatus = onStatus,
    )

    AttachmentConflictCoordinatorHost(
        host = host,
        coordinator = attachConflictCoordinator,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        onStatus = onStatus,
    )
}
