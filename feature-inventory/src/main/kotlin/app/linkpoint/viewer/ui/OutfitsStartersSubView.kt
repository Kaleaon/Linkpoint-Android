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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.StarterAvatarCategory
import app.linkpoint.core.model.StarterOutfitEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.WIDE_GRID_MAX_COLUMNS
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.UUID
import androidx.compose.foundation.lazy.grid.items as gridItems
import app.linkpoint.feature.inventory.R as FeatureInventoryR

const val STARTER_PREFETCH_BATCH_SIZE = 12
private const val STARTER_GRID_ITEM_KEY_PREFIX = "starter_"

/**
 * Returns the maximum decoded thumbnail edge length (in pixels) for starter outfit cards
 * on [deviceTier]. Keeps visible grid memory well below 4 MiB on constrained devices.
 */
fun starterThumbnailMaxDimensionPx(deviceTier: DeviceTier): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> 128
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> 256
}

/**
 * Selects the next batch of unloaded starter avatar folders to prefetch, prioritizing
 * [starterOutfitsRootId], then currently visible starter folder IDs, then remaining
 * filtered starter folder IDs up to [batchSize], while deduplicating and skipping
 * already-loaded or previously failed folders.
 */
fun selectStarterFoldersToPrefetch(
    starterOutfitsRootId: UUID?,
    visibleStarterFolderIds: Collection<UUID>,
    filteredStarterFolderIds: Collection<UUID>,
    loadedFolderIds: Set<UUID>,
    failedFolderIds: Set<UUID> = emptySet(),
    batchSize: Int = STARTER_PREFETCH_BATCH_SIZE,
): List<UUID> {
    if (batchSize <= 0) return emptyList()
    val result = ArrayList<UUID>(minOf(batchSize, STARTER_PREFETCH_BATCH_SIZE))
    val seen = HashSet<UUID>(minOf(batchSize, STARTER_PREFETCH_BATCH_SIZE))
    fun tryAdd(folderId: UUID?): Boolean {
        if (folderId == null) return false
        if (folderId in loadedFolderIds || folderId in failedFolderIds) return false
        if (!seen.add(folderId)) return false
        val _ = result.add(folderId)
        return result.size >= batchSize
    }
    if (tryAdd(starterOutfitsRootId)) return result
    for (folderId in visibleStarterFolderIds) {
        if (tryAdd(folderId)) return result
    }
    for (folderId in filteredStarterFolderIds) {
        if (tryAdd(folderId)) return result
    }
    return result
}

private fun parseStarterGridItemKey(key: Any): UUID? {
    val raw = key as? String ?: return null
    if (!raw.startsWith(STARTER_GRID_ITEM_KEY_PREFIX)) return null
    return runCatching {
        UUID.fromString(raw.removePrefix(STARTER_GRID_ITEM_KEY_PREFIX))
    }.getOrNull()
}

/** Walk every pending folder once in bounded batches, even when content-only changes leave the effect keys unchanged. */
suspend fun prefetchStarterFolderBatches(
    ids: List<UUID>,
    loaded: () -> Set<UUID>,
    fetch: suspend (List<UUID>) -> String?,
): String? {
    for (batch in ids.distinct().chunked(STARTER_PREFETCH_BATCH_SIZE)) {
        val alreadyLoaded = loaded()
        val remaining = batch.filterNot { it in alreadyLoaded }
        if (remaining.isNotEmpty()) {
            fetch(remaining)?.let { return it }
        }
    }
    return null
}

/**
 * Pure filter helper for starter avatar entries projected from `Library/Clothing/Initial Outfits`.
 */
fun filterStarterOutfits(
    entries: List<StarterOutfitEntry>,
    query: String,
    selectedCategory: StarterAvatarCategory?,
): List<StarterOutfitEntry> {
    val trimmed = query.trim().lowercase()
    return entries.filter { entry ->
        val matchesCategory = selectedCategory == null || entry.category == selectedCategory
        val matchesQuery =
            trimmed.isEmpty() ||
                entry.folder.name.lowercase().contains(trimmed) ||
                entry.categoryLabel.lowercase().contains(trimmed)
        matchesCategory && matchesQuery
    }
}

/**
 * Dismissible first-session onboarding banner displayed at the top of Outfits when the resident
 * has no saved outfits yet, offering a direct path into the `Starters` sub-view.
 */
@Composable
fun OutfitsStarterOnboardingBanner(
    onChooseStarterAvatar: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("outfits_starter_onboarding_banner"),
        accentBarColor = cs.primary,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.outfits_starter_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                    Text(
                        text = stringResource(FeatureInventoryR.string.outfits_starter_banner_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("outfits_starter_banner_dismiss"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.outfits_starter_banner_dismiss_cd),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            ThemedButton(
                onClick = onChooseStarterAvatar,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_starter_banner_cta"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("outfits_choose_starter_avatar", "Choose a Starter Avatar")))
            }
        }
    }
}

/**
 * Native Starter Avatars picker backed by read-only `Library/Clothing/Initial Outfits` folders.
 * Fetches Library folder contents on demand with bounded concurrency and equips via
 * `ViewerSessionOutfitAppearanceHandler.wearOutfitFolderResult`.
 */
@Composable
fun OutfitsStartersSubView(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    busyOutfitId: UUID?,
    status: OutfitStatusMessage?,
    onStatus: (OutfitStatusMessage) -> Unit,
    onWearStarter: (InventoryFolder) -> Unit,
    fetchInventoryFolders: suspend (List<UUID>) -> Unit = host.session::fetchInventoryFolders,
    fetchRemoteTexture: (suspend (UUID, Int) -> TextureData?)? = null,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onThumbnailBitmapAllocated: ((Bitmap) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    val selectedStarterFolderId = (splitSelection?.selectedOutfitsDetail as? OutfitsDetailSelection.StarterOutfit)?.folderId
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    var gridViewMode by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(host, gridViewMode) {
        host.subViews.setOutfitsGridMode("starters", gridViewMode)
    }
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
    var loadingLibrary by remember { mutableStateOf(false) }
    var failedStarterFolderIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    val gridState = rememberLazyGridState()
    val visibleStarterFolderIds by remember(gridState) {
        derivedStateOf {
            gridState.layoutInfo.visibleItemsInfo.mapNotNull { itemInfo ->
                parseStarterGridItemKey(itemInfo.key)
            }
        }
    }

    val selectedCategory = remember(selectedCategoryName) {
        selectedCategoryName?.let { name ->
            StarterAvatarCategory.entries.firstOrNull { it.name == name }
        }
    }
    val starterEntries = outfitsSnapshot.starterOutfitFolders
    val hasOtherCategory = remember(starterEntries) {
        starterEntries.any { it.category == StarterAvatarCategory.OTHER }
    }
    val effectiveCategory = if (selectedCategory == StarterAvatarCategory.OTHER && !hasOtherCategory) {
        null
    } else {
        selectedCategory
    }
    val filteredEntries = remember(starterEntries, searchQuery, effectiveCategory) {
        filterStarterOutfits(
            entries = starterEntries,
            query = searchQuery,
            selectedCategory = effectiveCategory,
        )
    }
    val filteredEntryIds = remember(filteredEntries) {
        filteredEntries.map { it.folder.id }
    }
    val isFilterActive = searchQuery.isNotBlank() || effectiveCategory != null
    val loadFailedMsg = stringResource(FeatureInventoryR.string.outfits_starters_load_failed)

    LaunchedEffect(isConnected) {
        if (isConnected) {
            failedStarterFolderIds = emptySet()
        }
    }

    // On-demand Library fetch when the user enters, scrolls, or filters the Starters sub-view
    // (never at login). Uses ViewerSession.fetchInventoryFolders which enforces bounded concurrency.
    LaunchedEffect(
        isConnected,
        outfitsSnapshot.starterOutfitsRootId,
        outfitsSnapshot.loadedStarterFolderIds,
        filteredEntryIds,
        visibleStarterFolderIds,
    ) {
        val invNow = host.session.inventory.value
        val loadedNow = outfitsSnapshot.loadedStarterFolderIds + invNow.loaded
        val clearedFailed = failedStarterFolderIds.filter { it in loadedNow }
        if (clearedFailed.isNotEmpty()) {
            failedStarterFolderIds = failedStarterFolderIds - clearedFailed.toSet()
        }
        if (!isConnected) return@LaunchedEffect
        // Select every pending folder in priority order (root, visible, filtered),
        // then drain them all in bounded batches instead of stopping after one batch.
        val toFetch = selectStarterFoldersToPrefetch(
            starterOutfitsRootId = outfitsSnapshot.starterOutfitsRootId,
            visibleStarterFolderIds = visibleStarterFolderIds,
            filteredStarterFolderIds = filteredEntryIds,
            loadedFolderIds = loadedNow,
            failedFolderIds = failedStarterFolderIds,
            batchSize = Int.MAX_VALUE,
        )
        if (toFetch.isEmpty()) return@LaunchedEffect
        loadingLibrary = true
        try {
            val err = prefetchStarterFolderBatches(
                ids = toFetch,
                loaded = { outfitsSnapshot.loadedStarterFolderIds + host.session.inventory.value.loaded },
                fetch = { batch ->
                    executeInventoryFolderFetch(loadFailedMsg, context = ctx) {
                        fetchInventoryFolders(batch)
                    }
                },
            )
            if (err != null) {
                failedStarterFolderIds = failedStarterFolderIds + toFetch
                onStatus(OutfitStatusMessage(err, isError = true))
            } else {
                val loadedAfter = host.session.inventory.value.loaded
                val missingAfterFetch = toFetch.filterNot {
                    it in loadedAfter || it in outfitsSnapshot.loadedStarterFolderIds
                }
                if (missingAfterFetch.isNotEmpty()) {
                    failedStarterFolderIds = failedStarterFolderIds + missingAfterFetch
                }
            }
        } finally {
            loadingLibrary = false
        }
    }

    val headerExtraBottomSpace = if (gridViewMode) {
        0.dp
    } else {
        (densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        ResponsiveLazyTileGrid(
            minColumnWidth = adaptiveGridMinCellSize(180.dp),
            maxColumns = WIDE_GRID_MAX_COLUMNS,
            state = gridState,
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight(),
            gridModifier = Modifier.testTag("starters_content_grid"),
            contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(if (gridViewMode) densityTokens.listSpacing else look.cardStackSpacing),
        ) {
            outfitsReconnectingBannerItem(isConnected)

            if (status != null) {
                item(key = "starters_status_banner_item", span = { GridItemSpan(maxLineSpan) }) {
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace)
                            .testTag("starters_status_banner"),
                        accentBarColor = if (status.isError) cs.error else cs.primary,
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Text(
                            text = status.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (status.isError) contentCs.error else contentCs.primary,
                            modifier = Modifier.then(
                                if (status.isError) {
                                    Modifier.linkpointAssertiveAlert()
                                } else {
                                    Modifier.linkpointPoliteStatus()
                                },
                            ),
                        )
                    }
                }
            }

            item(key = "starters_search_bar", span = { GridItemSpan(maxLineSpan) }) {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_starters_search_placeholder),
                    placeholder = { Text(stringResource(FeatureInventoryR.string.outfits_starters_search_placeholder)) },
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
                                    .testTag("starters_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(FeatureInventoryR.string.outfits_starters_search_clear_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("starters_search_field"),
                )
            }

            item(key = "starters_category_chips", span = { GridItemSpan(maxLineSpan) }) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace)
                        .testTag("starters_category_chips_row"),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val categories: List<Pair<StarterAvatarCategory?, Int>> = buildList {
                        val _ = add(null to FeatureInventoryR.string.outfits_starters_category_all)
                        val _ = add(StarterAvatarCategory.MESH to FeatureInventoryR.string.outfits_starters_category_mesh)
                        val _ = add(StarterAvatarCategory.CLASSIC to FeatureInventoryR.string.outfits_starters_category_classic)
                        val _ = add(StarterAvatarCategory.FANTASY to FeatureInventoryR.string.outfits_starters_category_fantasy)
                        if (hasOtherCategory) {
                            val _ = add(StarterAvatarCategory.OTHER to FeatureInventoryR.string.outfits_starters_category_other)
                        }
                    }
                    for ((cat, labelRes) in categories) {
                        val chipKey = when (cat) {
                            StarterAvatarCategory.MESH -> "mesh"
                            StarterAvatarCategory.CLASSIC -> "classic"
                            StarterAvatarCategory.FANTASY -> "fantasy"
                            StarterAvatarCategory.OTHER -> "other"
                            null -> "all"
                        }
                        val isSelected = effectiveCategory == cat
                        ThemedChip(
                            label = stringResource(labelRes),
                            active = isSelected,
                            selected = isSelected,
                            onClick = { selectedCategoryName = cat?.name },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("starters_category_chip_$chipKey"),
                        )
                    }
                }
            }

            item(key = "starters_section_header", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val title = if (isFilterActive) {
                            stringResource(
                                FeatureInventoryR.string.outfits_starters_section_title_filtered,
                                filteredEntries.size,
                                starterEntries.size,
                            )
                        } else {
                            stringResource(FeatureInventoryR.string.outfits_starters_section_title, starterEntries.size)
                        }
                        ThemedSectionTitle(
                            title = title,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("starters_section_title"),
                        )
                        ThemedChip(
                            label = stringResource(
                                if (gridViewMode) FeatureInventoryR.string.outfits_view_mode_list else FeatureInventoryR.string.outfits_view_mode_grid,
                            ),
                            icon = if (gridViewMode) LinkpointIcons.Layout.ListRows else LinkpointIcons.Nav.TilesGrid,
                            accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_view_mode_toggle_cd),
                            onClick = { gridViewMode = !gridViewMode },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("starters_view_mode_toggle"),
                        )
                    }
                    Text(
                        text = stringResource(FeatureInventoryR.string.outfits_starters_helper_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    if (loadingLibrary) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            modifier = Modifier.linkpointPoliteStatus(
                                stringResource(FeatureInventoryR.string.outfits_starters_loading),
                                mergeDescendants = true,
                            ),
                        ) {
                            CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                            Text(
                                text = stringResource(FeatureInventoryR.string.outfits_starters_loading),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (filteredEntries.isEmpty() && !loadingLibrary) {
                item(key = "starters_empty_state", span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = densityTokens.sectionSpacing)
                            .testTag("starters_empty_state"),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Text(
                            text = stringResource(
                                when {
                                    isFilterActive && starterEntries.isNotEmpty() -> FeatureInventoryR.string.outfits_starters_empty_filtered
                                    !isConnected && starterEntries.isEmpty() -> FeatureInventoryR.string.outfits_starters_empty_disconnected
                                    else -> FeatureInventoryR.string.outfits_starters_empty_library
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        if (isFilterActive && starterEntries.isNotEmpty()) {
                            ThemedButton(
                                onClick = {
                                    searchQuery = ""
                                    selectedCategoryName = null
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("starters_clear_filters_button"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_starters_clear_filters))
                            }
                        }
                    }
                }
            }

            if (gridViewMode) {
                gridItems(filteredEntries, key = { "$STARTER_GRID_ITEM_KEY_PREFIX${it.folder.id}" }) { entry ->
                    val folderId = entry.folder.id
                    val folderItems = outfitsSnapshot.starterOutfitFolderItems[folderId]
                    val itemCount = if (folderId in outfitsSnapshot.loadedStarterFolderIds) {
                        folderItems.orEmpty().count { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
                    } else {
                        null
                    }
                    StarterAvatarCard(
                        host = host,
                        entry = entry,
                        folderItems = folderItems.orEmpty(),
                        itemCount = itemCount,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        isThisStarterBusy = busyOutfitId == folderId,
                        isSelected = isSplitDetailPaneActive && selectedStarterFolderId == folderId,
                        gridMode = true,
                        onSelect = if (isSplitDetailPaneActive) {
                            { splitSelection.selectStarterOutfitFolder(folderId) }
                        } else {
                            null
                        },
                        onWear = {
                            if (isSplitDetailPaneActive) {
                                splitSelection.selectStarterOutfitFolder(folderId)
                            }
                            onWearStarter(entry.folder)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        fetchRemoteTexture = fetchRemoteTexture,
                        decodeDispatcher = decodeDispatcher,
                        onThumbnailBitmapAllocated = onThumbnailBitmapAllocated,
                    )
                }
            } else {
                gridItems(
                    filteredEntries,
                    key = { "$STARTER_GRID_ITEM_KEY_PREFIX${it.folder.id}" },
                    span = { GridItemSpan(maxLineSpan) },
                ) { entry ->
                    val folderId = entry.folder.id
                    val folderItems = outfitsSnapshot.starterOutfitFolderItems[folderId]
                    val itemCount = if (folderId in outfitsSnapshot.loadedStarterFolderIds) {
                        folderItems.orEmpty().count { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
                    } else {
                        null
                    }
                    StarterAvatarCard(
                        host = host,
                        entry = entry,
                        folderItems = folderItems.orEmpty(),
                        itemCount = itemCount,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        isThisStarterBusy = busyOutfitId == folderId,
                        isSelected = isSplitDetailPaneActive && selectedStarterFolderId == folderId,
                        gridMode = false,
                        onSelect = if (isSplitDetailPaneActive) {
                            { splitSelection.selectStarterOutfitFolder(folderId) }
                        } else {
                            null
                        },
                        onWear = {
                            if (isSplitDetailPaneActive) {
                                splitSelection.selectStarterOutfitFolder(folderId)
                            }
                            onWearStarter(entry.folder)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        fetchRemoteTexture = fetchRemoteTexture,
                        decodeDispatcher = decodeDispatcher,
                        onThumbnailBitmapAllocated = onThumbnailBitmapAllocated,
                    )
                }
            }
        }
    }
}

@Composable
fun StarterAvatarCard(
    host: ViewerHost,
    entry: StarterOutfitEntry,
    folderItems: List<InventoryItem>,
    itemCount: Int?,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    isThisStarterBusy: Boolean,
    gridMode: Boolean,
    onWear: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    onSelect: (() -> Unit)? = null,
    fetchRemoteTexture: (suspend (UUID, Int) -> TextureData?)? = null,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onThumbnailBitmapAllocated: ((Bitmap) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val targetMaxDimension = remember(deviceTier) { starterThumbnailMaxDimensionPx(deviceTier) }
    val folder = entry.folder
    val categoryDisplay = starterCategoryDisplayLabel(entry)
    val metadataText = if (itemCount != null) {
        val itemsLabel = pluralStringResource(
            ViewerResourceBridge.pluralResByName("world_outfit_lookbook_item_count", "%1\$d item", "%1\$d items"),
            itemCount,
            itemCount,
        )
        stringResource(FeatureInventoryR.string.outfits_starters_meta_category_items, categoryDisplay, itemsLabel)
    } else {
        categoryDisplay
    }
    val remoteTextureId = remember(folder.id, folder.thumbnailId, folderItems) {
        resolveStarterRemoteTextureId(folder, folderItems)
    }
    var thumbnailBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    fun clearAndRecycleThumbnail() {
        val previous = thumbnailBitmap
        imageBitmap = null
        thumbnailBitmap = null
        if (previous != null && !previous.isRecycled) {
            previous.recycle()
        }
    }

    fun replaceThumbnail(next: Bitmap?) {
        val previous = thumbnailBitmap
        imageBitmap = next?.takeIf { !it.isRecycled }?.asImageBitmap()
        thumbnailBitmap = next
        if (next != null) {
            onThumbnailBitmapAllocated?.invoke(next)
        }
        if (previous != null && previous !== next && !previous.isRecycled) {
            previous.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clearAndRecycleThumbnail()
        }
    }

    LaunchedEffect(host.snapshotPreviewTrimEvent) {
        host.snapshotPreviewTrimEvent.drop(1).collect {
            clearAndRecycleThumbnail()
        }
    }

    LaunchedEffect(folder.id, remoteTextureId, targetMaxDimension) {
        clearAndRecycleThumbnail()
        if (remoteTextureId == null) {
            return@LaunchedEffect
        }
        val decoded = try {
            val tex = if (fetchRemoteTexture != null) {
                fetchRemoteTexture(remoteTextureId, targetMaxDimension)
            } else {
                host.textures.awaitTexture(remoteTextureId, targetMaxDimension = targetMaxDimension)
            } ?: return@LaunchedEffect
            withContext(decodeDispatcher) {
                val bmp = tex.toBoundedThumbnailBitmap(
                    maxWidth = targetMaxDimension,
                    maxHeight = targetMaxDimension,
                )
                if (!currentCoroutineContext().isActive) {
                    if (bmp != null && !bmp.isRecycled) {
                        bmp.recycle()
                    }
                    null
                } else {
                    bmp
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        replaceThumbnail(decoded)
    }

    ThemedCard(
        onClick = onSelect,
        modifier = modifier.testTag("starter_card_${folder.id}"),
        border = if (isThisStarterBusy || isSelected) {
            look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth())
        } else {
            null
        },
        accentBarColor = if (isThisStarterBusy || isSelected) cs.primary else null,
        contentPadding = if (gridMode) PaddingValues() else null,
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (gridMode) {
            Column(modifier = Modifier.fillMaxWidth()) {
                StarterAvatarThumbnailBox(
                    folder = folder,
                    categoryDisplay = categoryDisplay,
                    imageBitmap = imageBitmap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing)) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("starter_name_${folder.id}"),
                        )
                        Text(
                            text = metadataText,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("starter_meta_${folder.id}"),
                        )
                    }
                    StarterAvatarWearButton(
                        folderId = folder.id,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        isThisStarterBusy = isThisStarterBusy,
                        onWear = onWear,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = densityTokens.listSpacing,
                verticalSpacing = densityTokens.listSpacing,
                leading = {
                    StarterAvatarThumbnailBox(
                        folder = folder,
                        categoryDisplay = categoryDisplay,
                        imageBitmap = imageBitmap,
                        modifier = Modifier.size(64.dp),
                    )
                },
                title = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    ) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("starter_name_${folder.id}"),
                        )
                        Text(
                            text = metadataText,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("starter_meta_${folder.id}"),
                        )
                    }
                },
                trailing = {
                    StarterAvatarWearButton(
                        folderId = folder.id,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        isThisStarterBusy = isThisStarterBusy,
                        onWear = onWear,
                    )
                },
            )
        }
    }
}

@Composable
private fun StarterAvatarThumbnailBox(
    folder: InventoryFolder,
    categoryDisplay: String,
    imageBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Box(
        modifier = modifier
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
                    .testTag("starter_thumb_image_${folder.id}"),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                modifier = Modifier
                    .padding(look.densityTokens.compactSpacing)
                    .testTag("starter_thumb_fallback_${folder.id}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = cs.surfaceContainerHighest,
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = categoryDisplay,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StarterAvatarWearButton(
    folderId: UUID,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    isThisStarterBusy: Boolean,
    onWear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val wearStateDescription = stringResource(
        if (isThisStarterBusy) FeatureInventoryR.string.outfits_starters_equipping else FeatureInventoryR.string.outfits_starters_wear,
    )
    ThemedButton(
        onClick = onWear,
        enabled = isConnected && !isOutfitMutationBusy && !isThisStarterBusy,
        variant = if (isThisStarterBusy) ThemedButtonVariant.TONAL else ThemedButtonVariant.PRIMARY,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { stateDescription = wearStateDescription }
            .testTag("starter_wear_$folderId"),
    ) {
        if (isThisStarterBusy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                modifier = Modifier.testTag("starter_equipping_$folderId"),
            ) {
                CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                Text(stringResource(FeatureInventoryR.string.outfits_starters_equipping))
            }
        } else {
            Text(stringResource(FeatureInventoryR.string.outfits_starters_wear))
        }
    }
}

@Composable
fun starterCategoryDisplayLabel(entry: StarterOutfitEntry): String = when (entry.category) {
    StarterAvatarCategory.MESH -> stringResource(FeatureInventoryR.string.outfits_starters_category_mesh)

    StarterAvatarCategory.CLASSIC -> stringResource(FeatureInventoryR.string.outfits_starters_category_classic)

    StarterAvatarCategory.FANTASY -> stringResource(FeatureInventoryR.string.outfits_starters_category_fantasy)

    StarterAvatarCategory.OTHER -> entry.categoryLabel.takeIf { it.isNotBlank() && it != "Other" }
        ?: stringResource(FeatureInventoryR.string.outfits_starters_category_other)
}

private fun resolveStarterRemoteTextureId(
    folder: InventoryFolder,
    folderItems: List<InventoryItem>,
): UUID? {
    val nullUuid = UUID(0L, 0L)
    folder.thumbnailId?.takeUnless { it == nullUuid }?.let { return it }
    for (item in folderItems) {
        if (item.assetType == 0) {
            val assetId = item.assetId?.takeUnless { it == nullUuid }
            if (assetId != null) return assetId
        }
    }
    return null
}
