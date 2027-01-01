package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineInventoryFolder
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import app.linkpoint.core.tools.NotecardParser as ToolsNotecardParser
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private data class OfflineInventoryStatusMessage(
    val message: String,
    val isError: Boolean,
    val isInfo: Boolean = false,
)

data class OpenedOfflineNotecard(
    val entry: OfflineInventorySearchEntry,
    val bodyText: String,
    val slurls: List<SlurlDestination>,
)

/**
 * Strictly offline read-only inventory browser and cached notecard reader inside
 * [OfflineCompanionHubScreen].
 *
 * Reads only [ViewerHost.offlineInventorySnapshotStore] and grid-scoped [ViewerHost.caches] on
 * [Dispatchers.IO] / [Dispatchers.Default]. Never accesses `host.session` and never opens any
 * network connection.
 */
@Composable
fun OfflineInventoryTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val snapshotRevision by host.offlineInventorySnapshotStore.revision.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var debouncedQuery by remember(account.canonicalScope) { mutableStateOf("") }
    var selectedFilter by rememberSaveable(account.canonicalScope) { mutableStateOf(OfflineInventoryAssetFilter.ALL) }
    var currentFolderId by rememberSaveable(account.canonicalScope) { mutableStateOf<String?>(null) }
    var statusMessage by remember(account.canonicalScope) { mutableStateOf<OfflineInventoryStatusMessage?>(null) }
    var openedNotecard by remember(account.canonicalScope) { mutableStateOf<OpenedOfflineNotecard?>(null) }
    val listState = key(account.canonicalScope) { rememberLazyListState() }

    LaunchedEffect(account.canonicalScope, searchQuery) {
        if (searchQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(100L)
            debouncedQuery = searchQuery
        }
    }

    val loadedIndex by produceState<OfflineInventoryIndex?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = account.gridCacheKey,
        key3 = snapshotRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            val snapshot = host.offlineInventorySnapshotStore.loadSnapshot(account.canonicalScope)
            val cachedNotecards = host.offlineInventorySnapshotStore.loadCachedNotecards(account.canonicalScope)
            OfflineCompanionHubLogic.buildInventoryIndex(
                snapshot = snapshot,
                cachedNotecards = cachedNotecards,
                hasCachedAssetBytes = { assetId ->
                    host.caches.hasCachedEntryForGrid(
                        gridKey = account.gridCacheKey,
                        bucket = CacheBucket.MESHES_ASSETS,
                        key = "notecard_$assetId",
                    )
                },
            )
        }
    }

    val isFlatSearchMode = debouncedQuery.isNotBlank() || selectedFilter != OfflineInventoryAssetFilter.ALL

    val filteredEntries by produceState<List<OfflineInventorySearchEntry>>(
        initialValue = emptyList(),
        key1 = loadedIndex,
        key2 = debouncedQuery,
        key3 = selectedFilter,
    ) {
        val index = loadedIndex
        value = if (index == null || !isFlatSearchMode) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                OfflineCompanionHubLogic.filterInventory(
                    index = index,
                    query = debouncedQuery,
                    filter = selectedFilter,
                )
            }
        }
    }

    val rootLabel = stringResource(FeatureInventoryR.string.offline_hub_inventory_root_label)
    val folderView = remember(loadedIndex, currentFolderId, rootLabel) {
        val index = loadedIndex ?: return@remember null
        OfflineCompanionHubLogic.browseFolder(
            index = index,
            currentFolderId = currentFolderId,
            rootLabel = rootLabel,
        )
    }

    val onEntryClick: (OfflineInventorySearchEntry) -> Unit = { entry ->
        if (entry.isNotecard) {
            val assetId = entry.item.assetId?.takeIf { it.isNotBlank() }
            if (assetId == null || !entry.isNotecardCached) {
                statusMessage = OfflineInventoryStatusMessage(
                    message = context.getString(FeatureInventoryR.string.offline_hub_inventory_notecard_uncached_notice, entry.item.name),
                    isError = false,
                    isInfo = true,
                )
            } else {
                scope.launch {
                    val decoded = withContext(Dispatchers.IO) {
                        val rawBytes = host.caches.readCachedBytesForGrid(
                            gridKey = account.gridCacheKey,
                            bucket = CacheBucket.MESHES_ASSETS,
                            key = "notecard_$assetId",
                        ) ?: return@withContext null
                        val body = ToolsNotecardParser.parseText(rawBytes)
                        val slurls = ToolsNotecardParser.extractSlurls(body)
                        body to slurls
                    }
                    if (decoded == null) {
                        statusMessage = OfflineInventoryStatusMessage(
                            message = context.getString(
                                FeatureInventoryR.string.offline_hub_inventory_notecard_uncached_notice,
                                entry.item.name,
                            ),
                            isError = false,
                            isInfo = true,
                        )
                    } else {
                        statusMessage = null
                        openedNotecard = OpenedOfflineNotecard(
                            entry = entry,
                            bodyText = decoded.first,
                            slurls = decoded.second,
                        )
                    }
                }
            }
        } else {
            statusMessage = OfflineInventoryStatusMessage(
                message = context.getString(FeatureInventoryR.string.offline_hub_inventory_readonly_item_notice, entry.item.name),
                isError = false,
                isInfo = true,
            )
        }
    }

    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    val filterScrollState = rememberScrollState()
    val breadcrumbScrollState = rememberScrollState()
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { listState.requestScrollToItem(0) },
    )

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val savedAtMs = loadedIndex?.savedAtMs
            if (savedAtMs != null) {
                val formattedTime = remember(savedAtMs, Locale.getDefault()) {
                    LocaleFormatters.formatLocalizedDateTime(savedAtMs, locale = Locale.getDefault())
                }
                Text(
                    text = stringResource(FeatureInventoryR.string.offline_hub_inventory_snapshot_saved_at, formattedTime),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("offline_hub_inventory_freshness"),
                )
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("offline_hub_inventory_search_label", "Search inventory"))) },
                placeholder = { Text(stringResource(FeatureInventoryR.string.offline_hub_inventory_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_inventory_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureInventoryR.string.offline_hub_inventory_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_inventory_search_input"),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(filterScrollState)
                    .selectableGroup()
                    .testTag("offline_hub_inventory_filters"),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (filter in OfflineInventoryAssetFilter.entries) {
                    ThemedChip(
                        label = stringResource(filterLabelRes(filter)),
                        selected = selectedFilter == filter,
                        role = Role.Tab,
                        onClick = { selectedFilter = filter },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .linkpointBringIntoViewOnFocus()
                            .testTag("offline_hub_inventory_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            statusMessage?.let { current ->
                when {
                    current.isError -> ThemedInlineStatusBanner(
                        message = current.message,
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.BadgeAlert,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier.testTag("offline_hub_inventory_status"),
                    )

                    current.isInfo -> ThemedInlineStatusBanner(
                        message = current.message,
                        tone = StatusBadgeTone.PRIMARY,
                        icon = LinkpointIcons.Status.Info,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("offline_hub_inventory_status"),
                    )

                    else -> Text(
                        text = current.message,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus(current.message)
                            .testTag("offline_hub_inventory_status"),
                    )
                }
            }
        }
    }

    val latestControlsContent by rememberUpdatedState(controlsContent)
    val controlsFocusController = rememberMovableFocusController(useUnifiedScroll)
    val currentControlsFocusController = rememberUpdatedState(controlsFocusController)
    val movableControlsContent = remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentControlsFocusController.value)) {
                latestControlsContent()
            }
        }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_inventory_tab"),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_hub_inventory_list"),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
            ) {
                if (hubHeaderContent != null) {
                    item(key = "offline_hub_header") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                        ) {
                            hubHeaderContent()
                        }
                    }
                }
                item(key = "offline_hub_inventory_controls") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace),
                    ) {
                        movableControlsContent()
                    }
                }
                when {
                    loadedIndex == null -> {
                        item(key = "offline_hub_inventory_loading") {
                            SkeletonCardList(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                            )
                        }
                    }

                    loadedIndex?.isEmpty == true -> {
                        item(key = "offline_hub_inventory_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    )
                                    .testTag("offline_hub_inventory_empty"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.offline_hub_inventory_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    isFlatSearchMode -> {
                        if (filteredEntries.isEmpty()) {
                            item(key = "offline_hub_inventory_empty_search") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        )
                                        .testTag("offline_hub_inventory_empty_search"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(FeatureInventoryR.string.offline_hub_inventory_empty_search),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            item(key = "offline_hub_inventory_result_count") {
                                Text(
                                    text = pluralStringResource(
                                        FeatureInventoryR.plurals.offline_hub_inventory_result_count,
                                        filteredEntries.size,
                                        filteredEntries.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(bottom = headerExtraBottomSpace)
                                        .testTag("offline_hub_inventory_result_count"),
                                )
                            }
                            itemsIndexed(
                                filteredEntries,
                                key = { idx, entry ->
                                    "${entry.item.parentId}_${entry.item.id}_${entry.item.assetId.orEmpty()}_$idx"
                                },
                            ) { _, entry ->
                                OfflineInventoryItemRow(
                                    entry = entry,
                                    onClick = { onEntryClick(entry) },
                                )
                            }
                        }
                    }

                    else -> {
                        val activeFolder = folderView
                        if (activeFolder != null) {
                            item(key = "offline_hub_inventory_breadcrumbs") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(breadcrumbScrollState)
                                        .padding(bottom = headerExtraBottomSpace)
                                        .testTag("offline_hub_inventory_breadcrumbs"),
                                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    activeFolder.breadcrumbs.forEachIndexed { idx, crumb ->
                                        if (idx > 0) {
                                            Icon(
                                                imageVector = LinkpointIcons.Nav.ChevronRight,
                                                contentDescription = null,
                                                tint = cs.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        ThemedChip(
                                            label = crumb.label,
                                            selected = idx == activeFolder.breadcrumbs.lastIndex,
                                            onClick = { currentFolderId = crumb.folderId },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .linkpointBringIntoViewOnFocus()
                                                .testTag("offline_hub_inventory_crumb_$idx"),
                                        )
                                    }
                                }
                            }

                            if (activeFolder.subfolders.isEmpty() && activeFolder.items.isEmpty()) {
                                item(key = "offline_hub_inventory_folder_empty") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(
                                                vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            )
                                            .testTag("offline_hub_inventory_folder_empty"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = stringResource(FeatureInventoryR.string.offline_hub_inventory_folder_empty),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                items(activeFolder.subfolders, key = { "folder_${it.id}" }) { folder ->
                                    OfflineInventoryFolderRow(
                                        folder = folder,
                                        onClick = { currentFolderId = folder.id },
                                    )
                                }
                                itemsIndexed(
                                    activeFolder.items,
                                    key = { idx, entry ->
                                        "item_${entry.item.parentId}_${entry.item.id}_${entry.item.assetId.orEmpty()}_$idx"
                                    },
                                ) { _, entry ->
                                    OfflineInventoryItemRow(
                                        entry = entry,
                                        onClick = { onEntryClick(entry) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_inventory_tab"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            movableControlsContent()

            when {
                loadedIndex == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        SkeletonCardList(modifier = Modifier.fillMaxWidth())
                    }
                }

                loadedIndex?.isEmpty == true -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("offline_hub_inventory_empty"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.offline_hub_inventory_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                isFlatSearchMode -> {
                    if (filteredEntries.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_inventory_empty_search"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.offline_hub_inventory_empty_search),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            text = pluralStringResource(
                                FeatureInventoryR.plurals.offline_hub_inventory_result_count,
                                filteredEntries.size,
                                filteredEntries.size,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("offline_hub_inventory_result_count"),
                        )
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_inventory_list"),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        ) {
                            itemsIndexed(
                                filteredEntries,
                                key = { idx, entry ->
                                    "${entry.item.parentId}_${entry.item.id}_${entry.item.assetId.orEmpty()}_$idx"
                                },
                            ) { _, entry ->
                                OfflineInventoryItemRow(
                                    entry = entry,
                                    onClick = { onEntryClick(entry) },
                                )
                            }
                        }
                    }
                }

                else -> {
                    val activeFolder = folderView ?: return@Column
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(breadcrumbScrollState)
                            .testTag("offline_hub_inventory_breadcrumbs"),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        activeFolder.breadcrumbs.forEachIndexed { idx, crumb ->
                            if (idx > 0) {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.ChevronRight,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            ThemedChip(
                                label = crumb.label,
                                selected = idx == activeFolder.breadcrumbs.lastIndex,
                                onClick = { currentFolderId = crumb.folderId },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointBringIntoViewOnFocus()
                                    .testTag("offline_hub_inventory_crumb_$idx"),
                            )
                        }
                    }

                    if (activeFolder.subfolders.isEmpty() && activeFolder.items.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_inventory_folder_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.offline_hub_inventory_folder_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_hub_inventory_list"),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        ) {
                            items(activeFolder.subfolders, key = { "folder_${it.id}" }) { folder ->
                                OfflineInventoryFolderRow(
                                    folder = folder,
                                    onClick = { currentFolderId = folder.id },
                                )
                            }
                            itemsIndexed(
                                activeFolder.items,
                                key = { idx, entry ->
                                    "item_${entry.item.parentId}_${entry.item.id}_${entry.item.assetId.orEmpty()}_$idx"
                                },
                            ) { _, entry ->
                                OfflineInventoryItemRow(
                                    entry = entry,
                                    onClick = { onEntryClick(entry) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    openedNotecard?.let { activeCard ->
        OfflineNotecardReaderSheet(
            notecard = activeCard,
            onCopyText = { textToCopy, label, confirmation ->
                scope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText(label, textToCopy).toClipEntry())
                    statusMessage = OfflineInventoryStatusMessage(message = confirmation, isError = false)
                }
            },
            onConnectAndTeleport = { destination ->
                val landmark = OfflineCompanionHubLogic.slurlToOfflineLandmarkItem(destination)
                if (landmark != null) {
                    openedNotecard = null
                    onConnectAndTeleport(landmark)
                }
            },
            onSaveAsOutboxDraft = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.enqueueNotecardDraft(
                            accountScope = account.canonicalScope,
                            title = activeCard.entry.item.name,
                            description = activeCard.entry.item.description,
                            bodyText = activeCard.bodyText,
                        )
                    }
                    statusMessage = when (result) {
                        is OfflineOutboxResult.Ok -> {
                            openedNotecard = null
                            OfflineInventoryStatusMessage(
                                message = context.getString(
                                    FeatureInventoryR.string.offline_hub_inventory_notecard_draft_saved,
                                    activeCard.entry.item.name,
                                ),
                                isError = false,
                            )
                        }

                        is OfflineOutboxResult.Error -> OfflineInventoryStatusMessage(
                            message = formatOfflineOutboxError(context, result.code, result.detail),
                            isError = true,
                        )
                    }
                }
            },
            onDismiss = { openedNotecard = null },
        )
    }
}

@Composable
private fun OfflineInventoryFolderRow(
    folder: OfflineInventoryFolder,
    onClick: () -> Unit,
) {
    ThemedCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .semantics { onClick(label = folder.name, action = null) }
            .testTag("offline_hub_inventory_folder_${folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.Folder,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun OfflineInventoryItemRow(
    entry: OfflineInventorySearchEntry,
    onClick: () -> Unit,
) {
    val item = entry.item
    val assetTypeLabel = stringResource(assetTypeLabelRes(item.assetType))
    val subtitle = if (entry.folderPath.isNotBlank()) {
        "${entry.folderPath} · $assetTypeLabel"
    } else {
        assetTypeLabel
    }

    ThemedCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .semantics { onClick(label = item.name, action = null) }
            .testTag("offline_hub_inventory_item_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = assetTypeIcon(item.assetType),
                contentDescription = null,
                tint = if (entry.isNotecard && entry.isNotecardCached) contentCs.primary else contentCs.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.isNotecard) {
                val badgeText = stringResource(
                    if (entry.isNotecardCached) {
                        FeatureInventoryR.string.offline_hub_inventory_badge_cached
                    } else {
                        FeatureInventoryR.string.offline_hub_inventory_badge_metadata_only
                    },
                )
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.isNotecardCached) contentCs.primary else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag(
                        if (entry.isNotecardCached) {
                            "offline_hub_inventory_notecard_cached_${item.id}"
                        } else {
                            "offline_hub_inventory_notecard_metadata_only_${item.id}"
                        },
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineNotecardReaderSheet(
    notecard: OpenedOfflineNotecard,
    onCopyText: (text: String, label: String, confirmation: String) -> Unit,
    onConnectAndTeleport: (SlurlDestination) -> Unit,
    onSaveAsOutboxDraft: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val subtitle = if (notecard.entry.folderPath.isNotBlank()) {
        stringResource(FeatureInventoryR.string.offline_hub_notecard_sheet_subtitle_with_path, notecard.entry.folderPath)
    } else {
        stringResource(FeatureInventoryR.string.offline_hub_notecard_sheet_subtitle)
    }
    val primarySlurl = notecard.slurls.firstOrNull()
    val primarySlurlText = primarySlurl?.let {
        OfflineCompanionHubLogic.slurlToOfflineLandmarkItem(it)?.slurl
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = notecard.entry.item.name,
        subtitle = subtitle,
        closeTestTag = "offline_notecard_reader_close",
        closeContentDescription = stringResource(FeatureInventoryR.string.offline_hub_notecard_close_cd),
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("offline_notecard_reader_sheet"),
        footer = {
            val footerSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = footerSpacing,
                verticalSpacing = footerSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (primarySlurlText != null) {
                                FeatureInventoryR.string.offline_hub_notecard_copy_slurl
                            } else {
                                FeatureInventoryR.string.offline_hub_notecard_copy_text
                            },
                        ),
                        onClick = {
                            if (primarySlurlText != null) {
                                onCopyText(
                                    primarySlurlText,
                                    "SLURL",
                                    context.getString(FeatureInventoryR.string.offline_hub_notecard_slurl_copied),
                                )
                            } else {
                                onCopyText(
                                    notecard.bodyText,
                                    notecard.entry.item.name,
                                    context.getString(FeatureInventoryR.string.offline_hub_notecard_text_copied),
                                )
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "offline_notecard_reader_copy_primary",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureInventoryR.string.offline_hub_notecard_save_as_draft),
                        onClick = onSaveAsOutboxDraft,
                        variant = ThemedButtonVariant.PRIMARY,
                        testTag = "offline_notecard_reader_save_draft",
                    ),
                ),
            )
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this)
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = notecard.bodyText.ifBlank {
                    stringResource(FeatureInventoryR.string.offline_hub_notecard_empty_body)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("offline_notecard_reader_body"),
            )

            if (notecard.slurls.isNotEmpty()) {
                ThemedHorizontalDivider()
                Text(
                    text = stringResource(FeatureInventoryR.string.offline_hub_notecard_slurls_heading),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing)) {
                    notecard.slurls.forEachIndexed { idx, dest ->
                        val landmark = OfflineCompanionHubLogic.slurlToOfflineLandmarkItem(dest)
                        val cleanGridHost = dest.gridHost?.trim()?.takeIf { it.isNotEmpty() }
                        val slurlString = landmark?.slurl ?: if (cleanGridHost != null) {
                            "hop://$cleanGridHost/${dest.region}/${dest.x}/${dest.y}/${dest.z}"
                        } else {
                            "secondlife://${dest.region}/${dest.x}/${dest.y}/${dest.z}"
                        }
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_notecard_slurl_card_$idx"),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.World.LandmarkPin,
                                        contentDescription = null,
                                        tint = contentCs.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = slurlString,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                                    ThemedButton(
                                        onClick = {
                                            onCopyText(
                                                slurlString,
                                                "SLURL",
                                                context.getString(FeatureInventoryR.string.offline_hub_notecard_slurl_copied),
                                            )
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_notecard_slurl_copy_$idx"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Copy,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(FeatureInventoryR.string.offline_hub_notecard_copy_slurl))
                                    }
                                    ThemedButton(
                                        onClick = { onConnectAndTeleport(dest) },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_notecard_slurl_teleport_$idx"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.System.Login,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(FeatureInventoryR.string.offline_hub_notecard_queue_teleport))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun filterLabelRes(filter: OfflineInventoryAssetFilter): Int = when (filter) {
    OfflineInventoryAssetFilter.ALL -> FeatureInventoryR.string.offline_hub_inventory_filter_all
    OfflineInventoryAssetFilter.NOTECARDS -> ViewerResourceBridge.stringResByName("offline_hub_inventory_filter_notecards", "Notecards")
    OfflineInventoryAssetFilter.LANDMARKS -> FeatureInventoryR.string.offline_hub_inventory_filter_landmarks
    OfflineInventoryAssetFilter.OUTFITS -> FeatureInventoryR.string.offline_hub_inventory_filter_outfits
    OfflineInventoryAssetFilter.OBJECTS -> FeatureInventoryR.string.offline_hub_inventory_filter_objects
    OfflineInventoryAssetFilter.SCRIPTS -> FeatureInventoryR.string.offline_hub_inventory_filter_scripts
    OfflineInventoryAssetFilter.TEXTURES -> FeatureInventoryR.string.offline_hub_inventory_filter_textures
}

private fun assetTypeLabelRes(assetType: Int): Int = when (assetType) {
    OfflineInventorySearchEntry.ASSET_TYPE_TEXTURE -> FeatureInventoryR.string.offline_hub_inventory_type_texture

    OfflineInventorySearchEntry.ASSET_TYPE_LANDMARK -> FeatureInventoryR.string.offline_hub_inventory_type_landmark

    OfflineInventorySearchEntry.ASSET_TYPE_CLOTHING,
    OfflineInventorySearchEntry.ASSET_TYPE_BODYPART,
    -> ViewerResourceBridge.stringResByName("offline_hub_inventory_type_outfit", "Outfit")

    OfflineInventorySearchEntry.ASSET_TYPE_OBJECT,
    OfflineInventorySearchEntry.ASSET_TYPE_MESH,
    -> FeatureInventoryR.string.offline_hub_inventory_type_object

    OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD -> FeatureInventoryR.string.offline_hub_inventory_type_notecard

    OfflineInventorySearchEntry.ASSET_TYPE_SCRIPT -> FeatureInventoryR.string.offline_hub_inventory_type_script

    else -> FeatureInventoryR.string.offline_hub_inventory_type_item
}

private fun assetTypeIcon(assetType: Int): ImageVector = when (assetType) {
    OfflineInventorySearchEntry.ASSET_TYPE_TEXTURE -> LinkpointIcons.Inventory.Texture

    OfflineInventorySearchEntry.ASSET_TYPE_LANDMARK -> LinkpointIcons.World.LandmarkPin

    OfflineInventorySearchEntry.ASSET_TYPE_CLOTHING,
    OfflineInventorySearchEntry.ASSET_TYPE_BODYPART,
    -> LinkpointIcons.Avatar.Outfit

    OfflineInventorySearchEntry.ASSET_TYPE_OBJECT,
    OfflineInventorySearchEntry.ASSET_TYPE_MESH,
    -> LinkpointIcons.Inventory.Object

    OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD -> LinkpointIcons.Inventory.Notecard

    OfflineInventorySearchEntry.ASSET_TYPE_SCRIPT -> LinkpointIcons.Inventory.LslScript

    else -> LinkpointIcons.Inventory.ReceivedOk
}
