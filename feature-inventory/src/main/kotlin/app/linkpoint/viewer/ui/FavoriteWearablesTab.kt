package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.FavoriteWearableEntry
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableHeaderSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

enum class FavoriteWearablesSortMode {
    NAME,
    RECENT,
    TYPE,
}

/**
 * Pure, JVM-testable helper deciding when [FavoriteWearablesTab] should fold its subfolder strip,
 * `+ Folder` chip, search field, sort button, and status banner into scrollable `LazyColumn`
 * header items so the list never starves below [COMPACT_CHROME_MIN_BODY_HEIGHT_DP] in compact
 * landscape, IME-open, or large font-scale layouts.
 */
fun shouldScrollFavoriteWearablesControlsWithList(
    availableHeight: Dp,
    availableWidth: Dp,
    fontScale: Float,
    imeVisible: Boolean,
    hasStatusBanner: Boolean,
    hasLoadingIndicator: Boolean,
): Boolean {
    if (imeVisible) return true
    if (availableHeight == Dp.Unspecified || availableHeight == Dp.Infinity) return false
    val compactStacked = isCompactActionBarSpace(availableWidth, fontScale)
    val scale = fontScale.coerceAtLeast(1f)
    val baseControlsHeight = if (compactStacked) {
        (240f * scale).dp
    } else {
        (128f * scale).dp
    }
    val extraChromeHeight = (if (hasStatusBanner) 64.dp else 0.dp) +
        (if (hasLoadingIndicator) 36.dp else 0.dp) +
        24.dp
    val minReadableListHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 48.dp
    return (availableHeight - baseControlsHeight - extraChromeHeight) < minReadableListHeight
}

/**
 * Decides whether the Favorites tab's subfolder strip, search/sort controls, and inline banners
 * should scroll inside the results list instead of staying pinned above it.
 *
 * Keeps the controls pinned on tall portrait/tablet screens, while folding them into the list
 * when the IME is open, available vertical space is compact (< 420dp), or large accessibility
 * font scaling (>= 1.3x) squeezes a shorter viewport (< 560dp).
 */
fun shouldScrollFavoriteWearablesChrome(
    availableHeight: Dp,
    effectiveFontScale: Float,
    imeVisible: Boolean,
): Boolean {
    if (imeVisible) return true
    if (availableHeight < 420.dp) return true
    val safeFontScale = if (effectiveFontScale.isFinite() && effectiveFontScale > 0f) {
        effectiveFontScale
    } else {
        1f
    }
    return safeFontScale >= 1.3f && availableHeight < 560.dp
}

/**
 * Pure-Kotlin filtering and sorting for [FavoriteWearableEntry] items so the Favorites tab
 * can filter by subfolder and live text query and sort by Name, Recent, or Type without
 * blocking the UI thread.
 */
fun filterAndSortFavoriteWearables(
    entries: List<FavoriteWearableEntry>,
    selectedSubfolderId: UUID?,
    query: String,
    sortMode: FavoriteWearablesSortMode,
    wornTargetIds: Set<UUID> = emptySet(),
): List<FavoriteWearableEntry> {
    val trimmed = query.trim().lowercase(Locale.ROOT)
    val filtered = entries.filter { entry ->
        val matchesFolder = selectedSubfolderId == null || entry.folderId == selectedSubfolderId
        val matchesQuery = trimmed.isEmpty() ||
            entry.displayName.lowercase(Locale.ROOT).contains(trimmed) ||
            entry.folderName.lowercase(Locale.ROOT).contains(trimmed)
        matchesFolder && matchesQuery
    }
    val comparator = when (sortMode) {
        FavoriteWearablesSortMode.NAME -> compareBy<FavoriteWearableEntry>(
            { it.isBroken },
            { it.displayName.lowercase(Locale.ROOT) },
            { it.linkItem.id.toString() },
        )

        FavoriteWearablesSortMode.RECENT -> compareBy<FavoriteWearableEntry>(
            { it.isBroken },
            { -it.creationDate },
            { it.displayName.lowercase(Locale.ROOT) },
        )

        FavoriteWearablesSortMode.TYPE -> compareBy<FavoriteWearableEntry>(
            { it.isBroken },
            { favoriteAssetTypeSortRank(it.effectiveAssetType) },
            { it.displayName.lowercase(Locale.ROOT) },
        )
    }
    return filtered.sortedWith(
        compareBy<FavoriteWearableEntry> { entry ->
            val isWorn = !entry.isBroken && (entry.targetItemId in wornTargetIds || entry.linkItem.id in wornTargetIds)
            if (isWorn) 0 else 1
        }.then(comparator),
    )
}

private fun favoriteAssetTypeSortRank(assetType: Int): Int = when {
    assetType == InventoryActionLogic.ASSET_BODY_PART -> 0
    assetType == InventoryActionLogic.ASSET_CLOTHING -> 1
    InventoryState.isAttachableAssetType(assetType) -> 2
    else -> 3
}

/**
 * Formats an [OutfitActionResult] for [FavoriteWearablesTab] through
 * [InventoryActionLogic.formatOutfitActionResult] so typed errors (`MandatoryBodyPart`,
 * `NotConnected`, `NotWorn`, `UnsupportedItem`, etc.) display specific localized feedback.
 */
fun formatFavoriteWearableOutfitResult(
    context: Context,
    result: OutfitActionResult,
    successText: String,
): OutfitStatusMessage = OutfitStatusMessage(
    text = InventoryActionLogic.formatOutfitActionResult(context, result) { ok ->
        ok.formatLocalizedDetail(context, successText)
    },
    isError = !result.isSuccess,
)

@Composable
fun FavoriteWearablesTab(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_favorites", "Favorites")),
            testTag = "outfits_favorites_rlva_locked",
            modifier = modifier,
        )
        return
    }
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    val selectedFavoriteLinkId = (splitSelection?.selectedOutfitsDetail as? OutfitsDetailSelection.FavoriteWearable)?.linkItemId
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val snapshot by host.session.favoriteWearablesSnapshot.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val sessionBusyOutfitId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || sessionBusyOutfitId != null
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitMutationBusy)

    var loading by remember { mutableStateOf(false) }
    var selectedSubfolderIdText by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortModeName by rememberSaveable { mutableStateOf(FavoriteWearablesSortMode.NAME.name) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by rememberSaveable { mutableStateOf("") }
    var creatingFolder by remember { mutableStateOf(false) }
    var createFolderError by remember { mutableStateOf<String?>(null) }
    var removingLinkIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    val effectiveFontScale = currentEffectiveFontScale()

    val sortMode = remember(sortModeName) {
        runCatching { FavoriteWearablesSortMode.valueOf(sortModeName) }
            .getOrDefault(FavoriteWearablesSortMode.NAME)
    }
    val selectedSubfolderId = remember(selectedSubfolderIdText, snapshot.subfolders) {
        val parsed = selectedSubfolderIdText?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (parsed != null && snapshot.subfolders.any { it.id == parsed }) parsed else null
    }

    LaunchedEffect(isConnected) {
        if (!isConnected) return@LaunchedEffect
        loading = true
        try {
            val _ = host.session.ensureFavoriteWearablesLoadedAsync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Non-fatal: keep any already-loaded favorites visible.
        } finally {
            loading = false
        }
    }

    val wornWearableByTargetId = remember(wornWearables) {
        val map = LinkedHashMap<UUID, WornWearable>()
        for (list in wornWearables.values) {
            for (worn in list) {
                map[worn.itemId] = worn
            }
        }
        map
    }
    val wornTargetIds = remember(wornWearableByTargetId, wornAttachmentIds) {
        wornWearableByTargetId.keys + wornAttachmentIds
    }
    val displayedEntries = remember(
        snapshot.entries,
        selectedSubfolderId,
        searchQuery,
        sortMode,
        wornTargetIds,
    ) {
        filterAndSortFavoriteWearables(
            entries = snapshot.entries,
            selectedSubfolderId = selectedSubfolderId,
            query = searchQuery,
            sortMode = sortMode,
            wornTargetIds = wornTargetIds,
        )
    }

    fun handleOutfitResult(
        result: OutfitActionResult,
        successText: String,
    ) {
        val formatted = formatFavoriteWearableOutfitResult(ctx, result, successText)
        statusMessage = formatted.text
        statusIsError = formatted.isError
    }

    val attachConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = { msg ->
            statusMessage = msg.text
            statusIsError = msg.isError
        },
    )

    val subfolderListState = rememberLazyListState()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = densityTokens.screenPadding)
            .testTag("outfits_favorites_tab"),
    ) {
        val imeVisible = rememberEffectiveImeVisible()
        val scrollChromeWithList = shouldScrollFavoriteWearablesChrome(
            availableHeight = maxHeight,
            effectiveFontScale = effectiveFontScale,
            imeVisible = imeVisible,
        ) || shouldScrollFavoriteWearablesControlsWithList(
            availableHeight = maxHeight,
            availableWidth = maxWidth,
            fontScale = effectiveFontScale,
            imeVisible = imeVisible,
            hasStatusBanner = statusMessage != null,
            hasLoadingIndicator = loading,
        )
        val listState = rememberLazyListState()
        PreserveScrollTopOnFold(
            folded = scrollChromeWithList,
            isAtTop = {
                listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            },
            requestScrollToTop = { listState.requestScrollToItem(0) },
        )

        val subfolderStripContent = rememberMovableHeaderSlot(transitionKey = scrollChromeWithList) {
            // Subfolder filter chips group + separate "+ Folder" action
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isCompactFilterStrip = isCompactActionBarSpace(maxWidth, effectiveFontScale)
                MovableReflowRowOrColumn(
                    useRow = !isCompactFilterStrip,
                    horizontalSpacing = densityTokens.compactSpacing,
                    verticalSpacing = densityTokens.compactSpacing,
                    primaryRowModifier = { Modifier.weight(1f) },
                    secondaryRowModifier = { Modifier },
                    primaryColumnModifier = { Modifier.fillMaxWidth() },
                    secondaryColumnModifier = { Modifier },
                    primaryContent = { stripModifier ->
                        LazyRow(
                            state = subfolderListState,
                            modifier = stripModifier
                                .selectableGroup()
                                .testTag("outfits_favorites_subfolder_row"),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item(key = "all") {
                                ThemedChip(
                                    label = stringResource(ViewerResourceBridge.stringResByName("outfits_favorites_chip_all", "All")),
                                    active = selectedSubfolderId == null,
                                    selected = selectedSubfolderId == null,
                                    onClick = { selectedSubfolderIdText = null },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("outfits_favorites_chip_all"),
                                )
                            }
                            items(snapshot.subfolders, key = { it.id }) { folder ->
                                val isSelected = selectedSubfolderId == folder.id
                                ThemedChip(
                                    label = folder.name,
                                    active = isSelected,
                                    selected = isSelected,
                                    onClick = { selectedSubfolderIdText = folder.id.toString() },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("outfits_favorites_chip_folder_${folder.id}"),
                                )
                            }
                        }
                    },
                    secondaryContent = { actionModifier ->
                        ThemedChip(
                            label = stringResource(FeatureInventoryR.string.outfits_favorites_action_new_folder),
                            icon = LinkpointIcons.Action.Add,
                            selected = null,
                            enabled = isConnected && !creatingFolder,
                            onClick = {
                                newFolderName = ""
                                createFolderError = null
                                showCreateFolderDialog = true
                            },
                            modifier = actionModifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("outfits_favorites_new_folder_chip"),
                            playInteractionSound = false,
                        )
                    },
                )
            }
        }

        val searchSortContent = rememberMovableHeaderSlot(transitionKey = scrollChromeWithList) {
            // Search input + Sort dropdown button (stacks on compact widths or large font scale)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isCompactControls = isCompactActionBarSpace(maxWidth, effectiveFontScale)
                val searchAccessibilityLabel = stringResource(FeatureInventoryR.string.outfits_favorites_filter_label)
                val sortLabel = stringResource(sortMode.labelRes())
                val sortButtonCd = stringResource(FeatureInventoryR.string.outfits_favorites_sort_cd, sortLabel)

                MovableReflowRowOrColumn(
                    useRow = !isCompactControls,
                    horizontalSpacing = densityTokens.compactSpacing,
                    verticalSpacing = densityTokens.compactSpacing,
                    primaryRowModifier = { Modifier.weight(1f) },
                    secondaryRowModifier = { Modifier },
                    primaryColumnModifier = { Modifier.fillMaxWidth() },
                    secondaryColumnModifier = { Modifier.fillMaxWidth() },
                    primaryContent = { fieldModifier ->
                        ThemedSearchTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(stringResource(FeatureInventoryR.string.outfits_favorites_filter_placeholder)) },
                            accessibilityLabel = searchAccessibilityLabel,
                            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                            trailingIcon = if (searchQuery.isNotEmpty()) {
                                {
                                    ThemedIconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("outfits_favorites_search_clear"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Close,
                                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("outfits_search_clear_cd", "Clear outfit search")),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            modifier = fieldModifier.testTag("outfits_favorites_search_input"),
                        )
                    },
                    secondaryContent = { buttonModifier ->
                        Box(modifier = buttonModifier) {
                            ThemedButton(
                                onClick = { sortMenuExpanded = true },
                                variant = ThemedButtonVariant.OUTLINED,
                                contentPadding = densityTokens.buttonContentPadding,
                                modifier = Modifier
                                    .then(if (isCompactControls) Modifier.fillMaxWidth() else Modifier)
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { contentDescription = sortButtonCd }
                                    .linkpointExpandableSemantics(expanded = sortMenuExpanded)
                                    .testTag("outfits_favorites_sort_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.SlidersHorizontal,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(densityTokens.microSpacing))
                                Text(
                                    text = sortLabel,
                                    maxLines = if (isCompactControls) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                            ThemedDropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                FavoriteWearablesSortMode.entries.forEach { mode ->
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(mode.labelRes())) },
                                        selected = mode == sortMode,
                                        onClick = {
                                            sortModeName = mode.name
                                            sortMenuExpanded = false
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("outfits_favorites_sort_${mode.name.lowercase(Locale.ROOT)}"),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }

        val statusBannerContent: (@Composable (String) -> Unit) = { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                icon = if (statusIsError) {
                    LinkpointIcons.Status.ErrorOutline
                } else {
                    LinkpointIcons.Status.CheckCircle
                },
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("outfits_favorites_status_banner"),
                trailingAction = {
                    ThemedIconButton(
                        onClick = { statusMessage = null },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("outfits_favorites_status_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureInventoryR.string.outfits_favorites_status_dismiss_cd),
                        )
                    }
                },
            )
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            if (!scrollChromeWithList) {
                Spacer(modifier = Modifier.height(densityTokens.microSpacing))
                subfolderStripContent()
                searchSortContent()
                if (loading) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("outfits_favorites_loading"),
                    )
                }
                statusMessage?.let { msg ->
                    statusBannerContent(msg)
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("outfits_favorites_list"),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                contentPadding = PaddingValues(
                    top = if (scrollChromeWithList) densityTokens.microSpacing else 0.dp,
                    bottom = densityTokens.sectionSpacing,
                ).withShellOverlayBottom(),
            ) {
                if (scrollChromeWithList) {
                    item(key = "favorites_subfolder_strip") {
                        subfolderStripContent()
                    }
                    item(key = "favorites_search_sort_row") {
                        searchSortContent()
                    }
                    if (loading) {
                        item(key = "favorites_loading") {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Inline,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("outfits_favorites_loading"),
                            )
                        }
                    }
                    statusMessage?.let { msg ->
                        item(key = "favorites_status_banner") {
                            statusBannerContent(msg)
                        }
                    }
                }
                if (displayedEntries.isEmpty() && !loading) {
                    item(key = "empty") {
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            title = if (snapshot.entries.isEmpty()) {
                                stringResource(FeatureInventoryR.string.outfits_favorites_empty_title)
                            } else {
                                null
                            },
                            message = if (snapshot.entries.isEmpty()) {
                                stringResource(FeatureInventoryR.string.outfits_favorites_empty_body)
                            } else {
                                stringResource(FeatureInventoryR.string.outfits_favorites_empty_filtered)
                            },
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("outfits_favorites_empty_state"),
                        )
                    }
                } else {
                    items(displayedEntries, key = { it.linkItem.id }) { entry ->
                        val wornEntry = wornWearableByTargetId[entry.targetItemId]
                            ?: wornWearableByTargetId[entry.linkItem.id]
                        val isAttached = entry.targetItemId in wornAttachmentIds || entry.linkItem.id in wornAttachmentIds
                        val isWorn = !entry.isBroken && (wornEntry != null || isAttached)
                        val isRemoving = entry.linkItem.id in removingLinkIds

                        FavoriteWearableCard(
                            entry = entry,
                            inv = inv,
                            host = host,
                            wornEntry = wornEntry,
                            isAttached = isAttached,
                            isWorn = isWorn,
                            isSelected = isSplitDetailPaneActive && selectedFavoriteLinkId == entry.linkItem.id,
                            onSelect = if (isSplitDetailPaneActive) {
                                {
                                    splitSelection.selectFavoriteWearable(
                                        linkItemId = entry.linkItem.id,
                                        targetItemId = entry.targetItemId,
                                    )
                                }
                            } else {
                                null
                            },
                            canMutateOutfit = canMutateOutfit,
                            canRemoveFavorite = isConnected && !isRemoving,
                            onWear = { replace ->
                                if (isSplitDetailPaneActive) {
                                    splitSelection.selectFavoriteWearable(
                                        linkItemId = entry.linkItem.id,
                                        targetItemId = entry.targetItemId,
                                    )
                                }
                                val target = entry.resolvedItem ?: entry.linkItem
                                val res = host.session.wearItemResult(target, replace = replace)
                                val fallback = if (replace) {
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_wearing", "Wearing %1\$s"), entry.displayName)
                                } else {
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_added", "Added %1\$s"), entry.displayName)
                                }
                                handleOutfitResult(res, fallback)
                            },
                            onAttach = { add ->
                                if (isSplitDetailPaneActive) {
                                    splitSelection.selectFavoriteWearable(
                                        linkItemId = entry.linkItem.id,
                                        targetItemId = entry.targetItemId,
                                    )
                                }
                                val target = entry.resolvedItem ?: entry.linkItem
                                attachConflictCoordinator.attachItem(
                                    item = target,
                                    add = add,
                                    displayName = entry.displayName,
                                )
                            },
                            onDetach = {
                                if (isSplitDetailPaneActive) {
                                    splitSelection.selectFavoriteWearable(
                                        linkItemId = entry.linkItem.id,
                                        targetItemId = entry.targetItemId,
                                    )
                                }
                                val pointName = host.session.resolveAttachmentPointName(entry.targetItemId).orEmpty()
                                val res = host.session.detachInventoryItemResult(entry.targetItemId, pointName)
                                handleOutfitResult(
                                    res,
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_detached", "Detached %1\$s"), entry.displayName),
                                )
                            },
                            onTakeOff = {
                                if (isSplitDetailPaneActive) {
                                    splitSelection.selectFavoriteWearable(
                                        linkItemId = entry.linkItem.id,
                                        targetItemId = entry.targetItemId,
                                    )
                                }
                                val idToTakeOff = wornEntry?.itemId ?: entry.targetItemId
                                val res = host.session.takeOffWearableItemResult(idToTakeOff)
                                handleOutfitResult(
                                    res,
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_took_off", "Took off %1\$s"), entry.displayName),
                                )
                            },
                            onRemoveFavorite = {
                                removingLinkIds = removingLinkIds + entry.linkItem.id
                                scope.launch {
                                    try {
                                        val _ = host.session.removeFavoriteWearableAsync(entry.linkItem.id)
                                        statusMessage = ctx.getString(
                                            FeatureInventoryR.string.outfits_favorites_removed_notice,
                                            entry.displayName,
                                        )
                                        statusIsError = false
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        statusMessage = e.toUserFacingError(
                                            ctx,
                                            fallbackMessage = ctx.getString(
                                                FeatureInventoryR.string.outfits_favorites_remove_failed,
                                                entry.displayName,
                                            ),
                                        )
                                        statusIsError = true
                                    } finally {
                                        removingLinkIds = removingLinkIds - entry.linkItem.id
                                    }
                                }
                            },
                        )
                    }
                }

                item(key = "sync_footer") {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("outfits_favorites_sync_footer", "Synced with #Firestorm/#Wearable Favorites")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = densityTokens.compactSpacing)
                            .testTag("outfits_favorites_sync_footer"),
                    )
                }
            }
        }
    }

    AttachmentConflictCoordinatorHost(
        host = host,
        coordinator = attachConflictCoordinator,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        onStatus = { msg ->
            statusMessage = msg.text
            statusIsError = msg.isError
        },
    )

    if (showCreateFolderDialog) {
        ThemedDialog(
            title = stringResource(FeatureInventoryR.string.outfits_favorites_create_folder_title),
            onDismissRequest = {
                if (!creatingFolder) {
                    createFolderError = null
                    showCreateFolderDialog = false
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = {
                        createFolderError = null
                        showCreateFolderDialog = false
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = !creatingFolder,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        val trimmed = newFolderName.trim()
                        if (trimmed.isEmpty()) return@ThemedButton
                        creatingFolder = true
                        createFolderError = null
                        scope.launch {
                            try {
                                val createdId = host.session.createFavoriteWearablesSubfolderAsync(trimmed)
                                selectedSubfolderIdText = createdId.toString()
                                statusMessage = ctx.getString(FeatureInventoryR.string.outfits_favorites_create_folder_success, trimmed)
                                statusIsError = false
                                createFolderError = null
                                showCreateFolderDialog = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                createFolderError = e.toUserFacingError(
                                    ctx,
                                    fallbackResId = FeatureInventoryR.string.outfits_favorites_create_folder_failed,
                                )
                            } finally {
                                creatingFolder = false
                            }
                        }
                    },
                    enabled = isConnected && !creatingFolder && newFolderName.trim().isNotEmpty(),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("outfits_favorites_create_folder_confirm"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("outfits_favorites_create_folder_confirm", "Create")))
                }
            },
        ) {
            ThemedTextField(
                value = newFolderName,
                onValueChange = {
                    newFolderName = it
                    createFolderError = null
                },
                label = { Text(stringResource(FeatureInventoryR.string.outfits_favorites_create_folder_label)) },
                placeholder = { Text(stringResource(FeatureInventoryR.string.outfits_favorites_create_folder_placeholder)) },
                errorMessage = createFolderError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("outfits_favorites_create_folder_input"),
            )
        }
    }
}

@Composable
private fun FavoriteWearableCard(
    entry: FavoriteWearableEntry,
    inv: InventoryState,
    host: ViewerHost,
    wornEntry: WornWearable?,
    isAttached: Boolean,
    isWorn: Boolean,
    canMutateOutfit: Boolean,
    canRemoveFavorite: Boolean,
    onWear: (replace: Boolean) -> Unit,
    onAttach: (add: Boolean) -> Unit,
    onDetach: () -> Unit,
    onTakeOff: () -> Unit,
    onRemoveFavorite: () -> Unit,
    isSelected: Boolean = false,
    onSelect: (() -> Unit)? = null,
) {
    val densityTokens = LocalLinkpointDensity.current
    var menuExpanded by remember { mutableStateOf(false) }
    val isAttachment = entry.isAttachment
    val wearableType: WearableType? = remember(entry, inv, wornEntry) {
        if (entry.isBroken || isAttachment) {
            null
        } else {
            wornEntry?.wearableType ?: entry.resolvedItem?.let { inv.resolveWearableType(it) }
        }
    }
    val attachmentPointName = remember(entry, isAttachment) {
        if (!entry.isBroken && isAttachment) {
            host.session.resolveAttachmentPointName(entry.targetItemId)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    val subtitle = when {
        entry.isBroken -> stringResource(FeatureInventoryR.string.outfits_favorites_broken_subtitle)

        isAttachment -> {
            val typeLabel = stringResource(FeatureInventoryR.string.outfits_favorites_type_attachment)
            if (attachmentPointName != null) "$attachmentPointName • $typeLabel" else typeLabel
        }

        else -> {
            val typeLabel = if (entry.effectiveAssetType == InventoryActionLogic.ASSET_BODY_PART) {
                stringResource(FeatureInventoryR.string.outfits_favorites_type_body_part)
            } else {
                stringResource(FeatureInventoryR.string.outfits_favorites_type_clothing)
            }
            val slotLabel = wearableType?.let { stringResource(it.labelRes()) }
            if (slotLabel != null) "$slotLabel • $typeLabel" else typeLabel
        }
    }

    val isUltraCompact = rememberIsUltraCompactWidth()
    val textMaxLines = if (isUltraCompact) Int.MAX_VALUE else 2

    ThemedCard(
        onClick = onSelect,
        borderColor = when {
            entry.isBroken -> MaterialTheme.colorScheme.error
            isSelected || isWorn -> MaterialTheme.colorScheme.primary
            else -> null
        },
        accentBarColor = if (isSelected) MaterialTheme.colorScheme.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("outfits_favorites_card_${entry.linkItem.id}"),
    ) {
        AdaptiveCompactEntityHeader(
            isUltraCompact = isUltraCompact,
            horizontalSpacing = densityTokens.compactSpacing,
            verticalSpacing = densityTokens.compactSpacing,
            title = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = entry.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = textMaxLines,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (entry.isBroken) {
                            FavoriteStatusBadge(
                                label = stringResource(FeatureInventoryR.string.outfits_favorites_badge_broken),
                                isError = true,
                                testTag = "outfits_favorites_broken_badge_${entry.linkItem.id}",
                            )
                        } else if (isWorn) {
                            FavoriteStatusBadge(
                                label = stringResource(FeatureInventoryR.string.outfits_favorites_badge_worn),
                                isError = false,
                                testTag = "outfits_favorites_worn_badge_${entry.linkItem.id}",
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (entry.isBroken) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = textMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailing = {
                ThemedFlowActionRow(
                    horizontalSpacing = densityTokens.compactSpacing,
                    verticalSpacing = densityTokens.microSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    fillMaxWidth = isUltraCompact,
                ) {
                    when {
                        entry.isBroken -> {
                            val removeCd = stringResource(
                                FeatureInventoryR.string.outfits_favorites_action_remove_cd,
                                entry.displayName,
                            )
                            ThemedButton(
                                onClick = onRemoveFavorite,
                                variant = ThemedButtonVariant.OUTLINED,
                                enabled = canRemoveFavorite,
                                contentPadding = densityTokens.buttonContentPadding,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { contentDescription = removeCd }
                                    .testTag("outfits_favorites_remove_broken_${entry.linkItem.id}"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_remove))
                            }
                        }

                        isWorn && isAttached -> {
                            val detachCd = stringResource(
                                FeatureInventoryR.string.outfits_favorites_action_detach_cd,
                                entry.displayName,
                            )
                            ThemedButton(
                                onClick = onDetach,
                                variant = ThemedButtonVariant.OUTLINED,
                                enabled = canMutateOutfit,
                                contentPadding = densityTokens.buttonContentPadding,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { contentDescription = detachCd }
                                    .testTag("outfits_favorites_detach_${entry.linkItem.id}"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_detach))
                            }
                        }

                        isWorn -> {
                            val canTakeOff = wearableType == null || !wearableType.isBodyPart
                            if (canTakeOff) {
                                val takeOffCd = stringResource(
                                    FeatureInventoryR.string.outfits_favorites_action_take_off_cd,
                                    entry.displayName,
                                )
                                ThemedButton(
                                    onClick = onTakeOff,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    enabled = canMutateOutfit,
                                    contentPadding = densityTokens.buttonContentPadding,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = takeOffCd }
                                        .testTag("outfits_favorites_take_off_${entry.linkItem.id}"),
                                ) {
                                    Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_take_off))
                                }
                            }
                        }

                        isAttachment -> {
                            val attachCd = stringResource(
                                FeatureInventoryR.string.outfits_favorites_action_attach_cd,
                                entry.displayName,
                            )
                            ThemedButton(
                                onClick = { onAttach(true) },
                                variant = ThemedButtonVariant.PRIMARY,
                                enabled = canMutateOutfit,
                                contentPadding = densityTokens.buttonContentPadding,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { contentDescription = attachCd }
                                    .testTag("outfits_favorites_attach_${entry.linkItem.id}"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_attach))
                            }
                        }

                        else -> {
                            val wearCd = stringResource(
                                FeatureInventoryR.string.outfits_favorites_action_wear_cd,
                                entry.displayName,
                            )
                            ThemedButton(
                                onClick = { onWear(true) },
                                variant = ThemedButtonVariant.PRIMARY,
                                enabled = canMutateOutfit,
                                contentPadding = densityTokens.buttonContentPadding,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { contentDescription = wearCd }
                                    .testTag("outfits_favorites_wear_${entry.linkItem.id}"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_wear))
                            }
                            if (wearableType == null || wearableType.isStackable) {
                                val addCd = stringResource(
                                    FeatureInventoryR.string.outfits_favorites_action_add_cd,
                                    entry.displayName,
                                )
                                ThemedButton(
                                    onClick = { onWear(false) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    enabled = canMutateOutfit,
                                    contentPadding = densityTokens.buttonContentPadding,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = addCd }
                                        .testTag("outfits_favorites_add_${entry.linkItem.id}"),
                                ) {
                                    Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_add))
                                }
                            }
                        }
                    }

                    if (!entry.isBroken) {
                        Box {
                            ThemedIconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .linkpointExpandableSemantics(expanded = menuExpanded)
                                    .testTag("outfits_favorites_more_${entry.linkItem.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.MoreVertical,
                                    contentDescription = stringResource(
                                        FeatureInventoryR.string.outfits_favorites_action_more_cd,
                                        entry.displayName,
                                    ),
                                )
                            }
                            ThemedDropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                if (isAttachment && !isWorn) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_wear_replace)) },
                                        enabled = canMutateOutfit,
                                        onClick = {
                                            menuExpanded = false
                                            onAttach(false)
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("outfits_favorites_wear_replace_${entry.linkItem.id}"),
                                    )
                                }
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_remove_from_favorites)) },
                                    enabled = canRemoveFavorite,
                                    onClick = {
                                        menuExpanded = false
                                        onRemoveFavorite()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("outfits_favorites_remove_menu_${entry.linkItem.id}"),
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun FavoriteStatusBadge(
    label: String,
    isError: Boolean,
    testTag: String,
) {
    val densityTokens = LocalLinkpointDensity.current
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val tone = if (isError) ContainerTone.ERROR else ContainerTone.PRIMARY
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = LocalLinkpointLook.current.badgeShape,
        containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(tone, alpha = 0.2f),
        borderColor = color,
        modifier = Modifier.testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(
                horizontal = densityTokens.hudChipHorizontalPadding,
                vertical = 2.dp,
            ),
        )
    }
}

private fun FavoriteWearablesSortMode.labelRes(): Int = when (this) {
    FavoriteWearablesSortMode.NAME -> ViewerResourceBridge.stringResByName("outfits_favorites_sort_name", "Name")
    FavoriteWearablesSortMode.RECENT -> FeatureInventoryR.string.outfits_favorites_sort_recent
    FavoriteWearablesSortMode.TYPE -> FeatureInventoryR.string.outfits_favorites_sort_type
}
