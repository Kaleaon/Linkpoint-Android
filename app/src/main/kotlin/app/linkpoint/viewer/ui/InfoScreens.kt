package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.tools.Ics
import app.linkpoint.core.tools.NotecardParser as ToolsNotecardParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsState()
    val uiScope = rememberCoroutineScope()
    var path by remember { mutableStateOf<List<UUID>>(emptyList()) }
    var filterQuery by remember { mutableStateOf("") }
    var filterState by remember { mutableStateOf(InventoryFilterState()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var inventoryLoadAttempt by remember { mutableIntStateOf(0) }
    var canRetryInventoryLoad by remember { mutableStateOf(false) }
    var mutationBusy by remember { mutableStateOf(false) }

    // Organization & item action dialogs / sheets
    var activeSheetTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var sharingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var propertiesItem by remember { mutableStateOf<InventoryItem?>(null) }
    var createFolderParentId by remember { mutableStateOf<UUID?>(null) }
    var newFolderName by remember { mutableStateOf("") }
    var renamingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var renameText by remember { mutableStateOf("") }
    var movingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var moveSearchQuery by remember { mutableStateOf("") }
    var copyingTarget by remember { mutableStateOf<InventoryItem?>(null) }
    var copySearchQuery by remember { mutableStateOf("") }
    var confirmPermanentDelete by remember { mutableStateOf<InventoryTarget?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    // Primary tap modals: Landmark teleport confirmation & Notecard UTF-8 reader
    var confirmLandmarkTeleport by remember { mutableStateOf<InventoryItem?>(null) }
    var readingNotecard by remember { mutableStateOf<InventoryItem?>(null) }
    var notecardBody by remember { mutableStateOf<String?>(null) }
    var notecardLoading by remember { mutableStateOf(false) }
    var notecardError by remember { mutableStateOf<String?>(null) }
    var notecardReloadNonce by remember { mutableIntStateOf(0) }
    var previewingTexture by remember { mutableStateOf<InventoryItem?>(null) }
    var notecardEditorMode by remember { mutableStateOf<NotecardEditMode?>(null) }
    var addToAoItem by remember { mutableStateOf<InventoryItem?>(null) }
    var outfitNotice by remember { mutableStateOf<String?>(null) }
    var showAssetUpload by remember { mutableStateOf(false) }
    val root = inv.rootId
    BackHandler(enabled = !showAssetUpload && path.isNotEmpty()) { path = path.dropLast(1) }
    if (root == null) { Empty("The grid sent no inventory."); return }
    if (showAssetUpload) {
        val currentFolderId = path.lastOrNull() ?: root
        AssetUploadScreen(
            host = host,
            initialFolderId = currentFolderId,
            onClose = { showAssetUpload = false },
        )
        return
    }

    // Keep current navigation path valid if a parent folder was moved or deleted.
    LaunchedEffect(inv.folders, path) {
        val validPrefix = path.takeWhile { it in inv.folders }
        if (validPrefix.size != path.size) {
            path = validPrefix
        }
    }

    val current = path.lastOrNull() ?: root
    val currentFolder = inv.folders[current]
    val trashId = inv.trashFolderId()
    val isTrash = currentFolder?.typeDefault == 14 || (trashId != null && current == trashId)
    val defaultLoadError = stringResource(R.string.inventory_load_failed)

    fun runMutation(actionLabel: String, block: suspend () -> Unit) {
        uiScope.launch {
            mutationBusy = true
            error = null
            canRetryInventoryLoad = false
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not $actionLabel"
            } finally {
                mutationBusy = false
            }
        }
    }

    // Fetch a folder's contents the first time it is opened.
    LaunchedEffect(current, inventoryLoadAttempt) {
        if (current in inv.loaded) {
            canRetryInventoryLoad = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        canRetryInventoryLoad = false
        try {
            host.session.fetchInventoryFolder(current)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: defaultLoadError
            canRetryInventoryLoad = true
        } finally {
            loading = false
        }
    }

    // Fetch notecard asset text whenever a notecard is opened or retried.
    LaunchedEffect(readingNotecard?.id, notecardReloadNonce) {
        val card = readingNotecard ?: return@LaunchedEffect
        notecardLoading = true
        notecardError = null
        notecardBody = null
        try {
            notecardBody = host.session.fetchNotecardText(card)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notecardError = e.message ?: "Could not load notecard."
        } finally {
            notecardLoading = false
        }
    }

    val visible = remember(inv, current, filterQuery, filterState, wornWearables) {
        InventoryActionLogic.resolveVisibleEntries(inv, current, filterQuery, filterState, wornWearables)
    }
    val folders = visible.folders
    val items = visible.items
    val totalCount = folders.size + items.size
    val inboxFolderId = inv.receivedItemsFolderId()
    val inboxItemCount = inboxFolderId?.let { inv.items[it]?.size ?: 0 } ?: 0
    val indexedCount = remember(inv, crawlProgress) {
        maxOf(crawlProgress.indexedItems, inv.totalLoadedItemCount())
    }
    val isLoaded = (filterState.tab != InventoryTab.ALL || visible.isGlobalSearch || current in inv.loaded) && !loading && error == null

    // Start throttled background folder crawl while InventoryScreen is open; stop on dispose.
    DisposableEffect(host.session) {
        host.session.startInventoryCrawl()
        onDispose {
            host.session.stopInventoryCrawl()
        }
    }

    // Eagerly load Inbox (typeDefault == 50) or Current Outfit (typeDefault == 46) when those tabs are opened.
    LaunchedEffect(filterState.tab, inv.folders) {
        val targetFolderId = when (filterState.tab) {
            InventoryTab.INBOX -> inv.receivedItemsFolderId()
            InventoryTab.WORN -> inv.currentOutfitFolderId()
            else -> null
        } ?: return@LaunchedEffect
        if (targetFolderId in inv.loaded) return@LaunchedEffect
        loading = true
        error = null
        try {
            host.session.fetchInventoryFolder(targetFolderId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: defaultLoadError
        } finally {
            loading = false
        }
    }

    fun handlePrimaryItemTap(item: InventoryItem) {
        when (InventoryActionLogic.primaryTapDecision(item)) {
            InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> confirmLandmarkTeleport = item
            InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> {
                notecardReloadNonce = 0
                readingNotecard = item
            }
            InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW -> previewingTexture = item
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> activeSheetTarget = InventoryTarget.Item(item)
        }
    }

    DisposableEffect(host.worldInput) {
        onDispose {
            host.worldInput.textInputFocused = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (filterState.tab == InventoryTab.ALL && path.isNotEmpty() && !visible.isGlobalSearch) {
                IconButton(
                    onClick = { path = path.dropLast(1) },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up")
                }
            }
            Column(
                modifier = Modifier
                    .padding(start = 8.dp, end = 4.dp)
                    .weight(1f),
            ) {
                Text(
                    text = when {
                        filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch && path.isNotEmpty() ->
                            currentFolder?.name ?: "Inventory"
                        visible.isGlobalSearch && filterQuery.isNotBlank() -> "Search Results"
                        else -> "Inventory"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (loading || mutationBusy) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 14.dp,
                        label = stringResource(R.string.loading_folder_contents),
                    )
                } else if (crawlProgress.isCrawling && crawlProgress.totalFolders > 0) {
                    Text(
                        text = stringResource(
                            R.string.inventory_indexing_progress,
                            crawlProgress.loadedFolders,
                            crawlProgress.totalFolders,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (isLoaded) {
                    val countAnnouncement = if (filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch) {
                        pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
                    } else {
                        stringResource(R.string.inventory_indexed_count, indexedCount)
                    }
                    Text(
                        text = countAnnouncement,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = countAnnouncement
                        },
                    )
                }
            }
            if (isTrash && !visible.isGlobalSearch) {
                IconButton(
                    onClick = { confirmEmptyTrash = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_empty_trash"),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Empty Trash")
                }
            } else if (!isTrash) {
                IconButton(
                    onClick = { notecardEditorMode = NotecardEditMode.Create(current) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_new_notecard"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = "New Notecard")
                }
                IconButton(
                    onClick = { showAssetUpload = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_upload_asset"),
                ) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = "Upload local asset")
                }
                IconButton(
                    onClick = {
                        newFolderName = ""
                        createFolderParentId = current
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_new_folder"),
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = "New Folder")
                }
            }
        }
        PrimaryTabRow(
            selectedTabIndex = filterState.tab.ordinal,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inventory_tab_row"),
        ) {
            Tab(
                selected = filterState.tab == InventoryTab.ALL,
                onClick = { filterState = filterState.copy(tab = InventoryTab.ALL) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_tab_all"),
                text = { Text(stringResource(R.string.inventory_tab_all), maxLines = 1) },
            )
            Tab(
                selected = filterState.tab == InventoryTab.RECENT,
                onClick = { filterState = filterState.copy(tab = InventoryTab.RECENT) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_tab_recent"),
                text = { Text(stringResource(R.string.inventory_tab_recent), maxLines = 1) },
            )
            Tab(
                selected = filterState.tab == InventoryTab.WORN,
                onClick = { filterState = filterState.copy(tab = InventoryTab.WORN) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_tab_worn"),
                text = { Text(stringResource(R.string.inventory_tab_worn), maxLines = 1) },
            )
            Tab(
                selected = filterState.tab == InventoryTab.INBOX,
                onClick = { filterState = filterState.copy(tab = InventoryTab.INBOX) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_tab_inbox"),
                text = {
                    val inboxLabel = if (inboxItemCount > 0) {
                        stringResource(R.string.inventory_tab_inbox_count, inboxItemCount)
                    } else {
                        stringResource(R.string.inventory_tab_inbox)
                    }
                    Text(inboxLabel, maxLines = 1)
                },
            )
        }
        OutlinedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            placeholder = {
                Text(
                    text = stringResource(R.string.inventory_search_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (filterQuery.isNotEmpty()) {
                    IconButton(onClick = { filterQuery = "" }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .worldTextInputFocus(host.worldInput)
                .testTag("inventory_search_input"),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inventory_filter_chips"),
        ) {
            val assetChipItems = listOf(
                InventoryAssetFilter.ALL to R.string.inventory_filter_all_types,
                InventoryAssetFilter.CLOTHING to R.string.inventory_filter_clothing,
                InventoryAssetFilter.OBJECTS to R.string.inventory_filter_objects,
                InventoryAssetFilter.LANDMARKS to R.string.inventory_filter_landmarks,
                InventoryAssetFilter.NOTECARDS to R.string.inventory_filter_notecards,
                InventoryAssetFilter.TEXTURES to R.string.inventory_filter_textures,
                InventoryAssetFilter.ANIMATIONS to R.string.inventory_filter_animations,
            )
            items(assetChipItems, key = { "asset_${it.first.name}" }) { (assetFilter, labelRes) ->
                val selected = filterState.assetFilter == assetFilter
                FilterChip(
                    selected = selected,
                    onClick = { filterState = filterState.copy(assetFilter = assetFilter) },
                    label = { Text(stringResource(labelRes)) },
                    leadingIcon = if (selected && assetFilter != InventoryAssetFilter.ALL) {
                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
            val permChipItems = listOf(
                InventoryPermissionFilter.TRANSFERABLE to R.string.inventory_filter_transfer,
                InventoryPermissionFilter.COPYABLE to R.string.inventory_filter_copy,
                InventoryPermissionFilter.MODIFIABLE to R.string.inventory_filter_modify,
            )
            items(permChipItems, key = { "perm_${it.first.name}" }) { (permFilter, labelRes) ->
                val selected = permFilter in filterState.permissionFilters
                FilterChip(
                    selected = selected,
                    onClick = {
                        val next = if (selected) {
                            filterState.permissionFilters - permFilter
                        } else {
                            filterState.permissionFilters + permFilter
                        }
                        filterState = filterState.copy(permissionFilters = next)
                    },
                    label = { Text(stringResource(labelRes)) },
                    leadingIcon = if (selected) {
                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
        val sectionLabelRes = when (filterState.tab) {
            InventoryTab.INBOX -> R.string.inventory_section_received_items
            InventoryTab.RECENT -> R.string.inventory_section_recent
            InventoryTab.WORN -> R.string.inventory_section_worn
            InventoryTab.ALL -> null
        }
        if (sectionLabelRes != null) {
            Text(
                text = stringResource(sectionLabelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        InventoryUnpackStatusBanner(host = host)
        val wearableCountInFolder = remember(items, visible.isGlobalSearch) {
            if (visible.isGlobalSearch) 0
            else items.count {
                it.assetType == InventoryActionLogic.ASSET_CLOTHING ||
                    it.assetType == InventoryActionLogic.ASSET_BODY_PART ||
                    it.assetType == InventoryActionLogic.ASSET_OBJECT
            }
        }
        if (wearableCountInFolder > 0 && !isTrash) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = "Wear / Add ($wearableCountInFolder)",
                    icon = Icons.Filled.Checkroom,
                    active = true,
                    onClick = {
                        val worn = host.session.wearFolderOutfitItems(current)
                        outfitNotice = if (worn > 0) {
                            "Wearing/adding $worn outfit item${if (worn == 1) "" else "s"} from ${currentFolder?.name ?: "folder"}."
                        } else {
                            "No wearable items found in this folder."
                        }
                    },
                    modifier = Modifier.testTag("inventory_wear_current_folder"),
                )
                Text(
                    text = "Outfit items in folder",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            modifier = Modifier.padding(top = 4.dp),
        )
        outfitNotice?.let { note ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f).linkpointPoliteStatus(),
                )
                TextButton(onClick = { outfitNotice = null }) { Text("Dismiss") }
            }
        }
        error?.let { errText ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    text = errText,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (canRetryInventoryLoad) {
                    TextButton(
                        onClick = { inventoryLoadAttempt++ },
                        modifier = Modifier.align(Alignment.End).testTag("inventory_retry_load"),
                    ) { Text("Retry") }
                }
            }
        }
        if (folders.isEmpty() && items.isEmpty() && !loading && error == null) {
            val q = filterQuery.trim()
            val emptyMessage = when {
                q.isNotEmpty() || filterState.hasActiveItemFilter -> stringResource(R.string.inventory_empty_filtered)
                filterState.tab == InventoryTab.RECENT -> stringResource(R.string.inventory_empty_recent)
                filterState.tab == InventoryTab.WORN -> stringResource(R.string.inventory_empty_worn)
                filterState.tab == InventoryTab.INBOX -> stringResource(R.string.inventory_empty_inbox)
                else -> stringResource(R.string.inventory_folder_empty)
            }
            Empty(emptyMessage)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(folders, key = { "folder_${it.id}" }) { f ->
                FolderRow(
                    folder = f,
                    inv = inv,
                    showLocation = visible.isGlobalSearch,
                    onOpen = {
                        if (filterState.tab != InventoryTab.ALL) {
                            filterState = filterState.copy(tab = InventoryTab.ALL)
                            path = inv.navigationPathTo(f.id)
                            filterQuery = ""
                        } else if (visible.isGlobalSearch) {
                            path = inv.navigationPathTo(f.id)
                            filterQuery = ""
                        } else {
                            path = path + f.id
                        }
                    },
                    onOpenActions = { activeSheetTarget = InventoryTarget.Folder(f) },
                )
            }
            items(items, key = { "item_${it.id}" }) { i ->
                ItemRow(
                    item = i,
                    inv = inv,
                    showLocation = visible.isGlobalSearch,
                    wornWearable = wornWearables.values.firstOrNull { it.itemId == i.id },
                    onPrimaryTap = { handlePrimaryItemTap(i) },
                    onOpenActions = { activeSheetTarget = InventoryTarget.Item(i) },
                )
            }
        }
    }

    // Long-press / More contextual ModalBottomSheet for folders & items
    activeSheetTarget?.let { target ->
        InventoryActionBottomSheet(
            target = target,
            inv = inv,
            host = host,
            onDismiss = { activeSheetTarget = null },
            onPrimaryLandmarkTeleport = { item ->
                activeSheetTarget = null
                confirmLandmarkTeleport = item
            },
            onPrimaryReadNotecard = { item ->
                activeSheetTarget = null
                notecardReloadNonce = 0
                readingNotecard = item
            },
            onPreviewTexture = { item ->
                activeSheetTarget = null
                previewingTexture = item
            },
            onEditNotecard = { item ->
                activeSheetTarget = null
                uiScope.launch {
                    val existing = runCatching { host.session.fetchNotecardText(item) }.getOrDefault("")
                    notecardEditorMode = NotecardEditMode.Edit(item, existing)
                }
            },
            onNewNotecard = { folderId ->
                activeSheetTarget = null
                notecardEditorMode = NotecardEditMode.Create(folderId)
            },
            onWearFolderOutfit = { folder ->
                activeSheetTarget = null
                val worn = host.session.wearFolderOutfitItems(folder.id)
                outfitNotice = if (worn > 0) {
                    "Wearing/adding $worn outfit item${if (worn == 1) "" else "s"} from \"${folder.name}\"."
                } else {
                    "No loaded wearable items inside \"${folder.name}\". Open the folder first to load its contents."
                }
            },
            onUnpackBox = { item ->
                activeSheetTarget = null
                host.unpackBoxItem(item)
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
            onRename = { t ->
                activeSheetTarget = null
                renameText = t.name
                renamingTarget = t
            },
            onMove = { t ->
                activeSheetTarget = null
                moveSearchQuery = ""
                movingTarget = t
            },
            onCopy = { item ->
                activeSheetTarget = null
                copySearchQuery = ""
                copyingTarget = item
            },
            onShare = { t ->
                activeSheetTarget = null
                sharingTarget = t
            },
            onProperties = { item ->
                activeSheetTarget = null
                propertiesItem = item
            },
            onMoveToTrash = { t ->
                activeSheetTarget = null
                runMutation("move to Trash") {
                    when (t) {
                        is InventoryTarget.Folder -> host.session.trashInventoryFolderAsync(t.folder.id)
                        is InventoryTarget.Item -> host.session.trashInventoryItemAsync(t.item.id)
                    }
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
        )
    }

    // Share Item / Folder Resident Picker Dialog
    sharingTarget?.let { target ->
        val shareCaps = remember(inv, target) { InventoryActionLogic.capabilitiesFor(inv, target) }
        val shareFailedMsg = stringResource(R.string.inventory_share_failed)
        val shareSuccessTemplate = stringResource(R.string.inventory_share_success, target.name, "%s")
        ResidentPickerDialog(
            target = target,
            requiresNoCopyConfirm = shareCaps.requiresNoCopyTransferConfirm,
            host = host,
            onDismiss = { sharingTarget = null },
            onConfirmShare = { recipientId, recipientName ->
                sharingTarget = null
                try {
                    when (target) {
                        is InventoryTarget.Item -> host.session.shareInventoryItem(target.item.id, recipientId, recipientName)
                        is InventoryTarget.Folder -> host.session.shareInventoryFolder(target.folder.id, recipientId, recipientName)
                    }
                    outfitNotice = shareSuccessTemplate.replace("%s", recipientName)
                } catch (e: Exception) {
                    error = e.message ?: shareFailedMsg
                }
            },
        )
    }

    // Item Properties Modal Bottom Sheet
    propertiesItem?.let { item ->
        val latestItem = inv.findItem(item.id) ?: item
        val savedMsg = stringResource(R.string.inventory_properties_saved, latestItem.name)
        val saveFailedMsg = stringResource(R.string.inventory_properties_save_failed)
        InventoryPropertiesSheet(
            item = latestItem,
            inv = inv,
            host = host,
            saving = mutationBusy,
            onDismiss = { propertiesItem = null },
            onSave = { update ->
                runMutation("save item properties") {
                    try {
                        host.session.updateInventoryItemPropertiesAsync(latestItem.id, update)
                        propertiesItem = null
                        outfitNotice = savedMsg
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: saveFailedMsg
                    }
                }
            },
        )
    }

    // Create Folder Dialog
    createFolderParentId?.let { parentId ->
        val parentName = inv.folders[parentId]?.name ?: "Inventory"
        AlertDialog(
            onDismissRequest = { createFolderParentId = null },
            title = { Text("New Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Inside: $parentName",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("Folder name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_new_folder_name_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nameToCreate = newFolderName
                        createFolderParentId = null
                        runMutation("create folder") {
                            host.session.createInventoryFolderAsync(parentId, nameToCreate)
                        }
                    },
                    enabled = newFolderName.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { createFolderParentId = null }) { Text("Cancel") }
            },
        )
    }

    // Rename Folder or Item Dialog
    renamingTarget?.let { target ->
        val isFolder = target is InventoryTarget.Folder
        AlertDialog(
            onDismissRequest = { renamingTarget = null },
            title = { Text(if (isFolder) "Rename Folder" else "Rename Item") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("inventory_rename_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updatedName = renameText
                        renamingTarget = null
                        runMutation("rename") {
                            when (target) {
                                is InventoryTarget.Folder -> host.session.renameInventoryFolderAsync(target.folder.id, updatedName)
                                is InventoryTarget.Item -> host.session.renameInventoryItemAsync(target.item.id, updatedName)
                            }
                        }
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Move Folder or Item Destination Picker Dialog
    movingTarget?.let { target ->
        val movingFolderId = (target as? InventoryTarget.Folder)?.folder?.id
        val currentParentId = when (target) {
            is InventoryTarget.Folder -> target.folder.parentId
            is InventoryTarget.Item -> target.item.parentId
        }
        val destinations = remember(inv, movingFolderId, moveSearchQuery) {
            val q = moveSearchQuery.trim()
            inv.eligibleMoveTargets(movingFolderId).filter { dest ->
                q.isEmpty() ||
                    dest.name.contains(q, ignoreCase = true) ||
                    inv.folderBreadcrumb(dest.id).contains(q, ignoreCase = true)
            }
        }
        AlertDialog(
            onDismissRequest = { movingTarget = null },
            title = { Text("Move \"${target.name}\"") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = moveSearchQuery,
                        onValueChange = { moveSearchQuery = it },
                        label = { Text("Filter destination folders") },
                        placeholder = { Text("Filter destination folders…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = "No matching destination folders.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(destinations, key = { it.id }) { dest ->
                                val isCurrentParent = dest.id == currentParentId
                                SafeListItem(
                                    headlineContent = {
                                        Text(
                                            text = dest.name.ifBlank { "My Inventory" },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            text = if (isCurrentParent) {
                                                "${inv.folderBreadcrumb(dest.id)} · Current folder"
                                            } else {
                                                inv.folderBreadcrumb(dest.id)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = "Folder") },
                                    modifier = if (isCurrentParent) {
                                        Modifier.fillMaxWidth()
                                    } else {
                                        Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                            movingTarget = null
                                            runMutation("move") {
                                                when (target) {
                                                    is InventoryTarget.Folder -> host.session.moveInventoryFolderAsync(target.folder.id, dest.id)
                                                    is InventoryTarget.Item -> host.session.moveInventoryItemAsync(target.item.id, dest.id)
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Copy Item Destination Picker Dialog (reuses folder picker pattern)
    copyingTarget?.let { item ->
        val destinations = remember(inv, copySearchQuery) {
            val q = copySearchQuery.trim()
            inv.eligibleMoveTargets(movingFolderId = null).filter { dest ->
                q.isEmpty() ||
                    dest.name.contains(q, ignoreCase = true) ||
                    inv.folderBreadcrumb(dest.id).contains(q, ignoreCase = true)
            }
        }
        AlertDialog(
            onDismissRequest = { copyingTarget = null },
            title = { Text("Copy \"${item.name}\"") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = copySearchQuery,
                        onValueChange = { copySearchQuery = it },
                        label = { Text("Filter destination folders") },
                        placeholder = { Text("Filter destination folders…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_copy_folder_filter"),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = "No matching destination folders.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(destinations, key = { it.id }) { dest ->
                                val isCurrentParent = dest.id == item.parentId
                                SafeListItem(
                                    headlineContent = {
                                        Text(
                                            text = dest.name.ifBlank { "My Inventory" },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            text = if (isCurrentParent) {
                                                "${inv.folderBreadcrumb(dest.id)} · Current folder"
                                            } else {
                                                inv.folderBreadcrumb(dest.id)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = "Folder") },
                                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                        copyingTarget = null
                                        val destLabel = dest.name.ifBlank { "My Inventory" }
                                        runMutation("copy") {
                                            host.session.copyInventoryItemAsync(item.id, dest.id)
                                            outfitNotice = "Copied \"${item.name}\" to $destLabel."
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { copyingTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Permanent Deletion Confirmation Dialog
    confirmPermanentDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = null },
            title = { Text("Delete Permanently?") },
            text = {
                Text("Permanently delete \"${target.name}\"? This cannot be undone.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        confirmPermanentDelete = null
                        runMutation("delete") {
                            when (target) {
                                is InventoryTarget.Folder -> host.session.removeInventoryFolderAsync(target.folder.id)
                                is InventoryTarget.Item -> host.session.removeInventoryItemAsync(target.item.id)
                            }
                        }
                    },
                ) { Text("Delete Permanently") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentDelete = null }) { Text("Cancel") }
            },
        )
    }

    // Empty Trash Confirmation Dialog
    if (confirmEmptyTrash && trashId != null) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("Empty Trash?") },
            text = { Text("Permanently delete all folders and items inside your Trash folder?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        confirmEmptyTrash = false
                        runMutation("empty Trash") {
                            host.session.purgeInventoryFolderAsync(trashId)
                        }
                    },
                ) { Text("Empty Trash") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") }
            },
        )
    }

    // Landmark Teleport Confirmation Dialog
    confirmLandmarkTeleport?.let { landmark ->
        val assetId = landmark.assetId
        AlertDialog(
            onDismissRequest = { confirmLandmarkTeleport = null },
            modifier = Modifier.testTag("inventory_landmark_confirm_dialog"),
            icon = { Icon(Icons.Filled.Place, contentDescription = null) },
            title = { Text("Teleport to Landmark?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = landmark.name,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (landmark.description.isNotBlank()) {
                        Text(
                            text = landmark.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (assetId == null) {
                        Text(
                            text = "This landmark has no destination asset ID.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            text = "Confirm to start teleporting to this landmark.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLandmarkTeleport = null
                        if (assetId != null) {
                            host.session.teleportToLandmark(assetId, landmark.name)
                        }
                    },
                    enabled = assetId != null,
                ) { Text("Teleport") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLandmarkTeleport = null }) { Text("Cancel") }
            },
        )
    }

    // Notecard UTF-8 Reader Modal (with embedded SLurl extraction)
    readingNotecard?.let { notecard ->
        AlertDialog(
            onDismissRequest = { readingNotecard = null },
            modifier = Modifier.testTag("inventory_notecard_reader_modal"),
            icon = { Icon(Icons.Filled.Description, contentDescription = null) },
            title = {
                Text(
                    text = notecard.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 420.dp),
                ) {
                    when {
                        notecardLoading -> {
                            LinkpointLoadingState(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                layout = LinkpointLoadingLayout.Block,
                                label = "Loading notecard…",
                            )
                        }
                        notecardError != null -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = notecardError!!,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        else -> {
                            val body = notecardBody.orEmpty()
                            val embeddedSlurls = remember(body) { ToolsNotecardParser.extractSlurls(body) }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = body.ifEmpty { "This notecard is empty." },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (body.isEmpty()) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                                if (embeddedSlurls.isNotEmpty()) {
                                    HorizontalDivider()
                                    ThemedSectionTitle("Embedded SLurl Destinations")
                                    for (dest in embeddedSlurls) {
                                        ThemedHudChip(
                                            label = "TP: ${dest.toDisplayLabel()}",
                                            icon = Icons.Filled.TravelExplore,
                                            active = true,
                                            onClick = {
                                                readingNotecard = null
                                                host.pendingTeleportPrompt.value = dest
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (notecardError != null && !notecardLoading) {
                    Button(onClick = { notecardReloadNonce++ }) {
                        Text(stringResource(R.string.action_retry))
                    }
                } else if (!notecardLoading) {
                    Button(
                        onClick = {
                            val currentBody = notecardBody.orEmpty()
                            readingNotecard = null
                            notecardEditorMode = NotecardEditMode.Edit(notecard, currentBody)
                        },
                        modifier = Modifier.testTag("inventory_notecard_edit_button"),
                    ) {
                        Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { readingNotecard = null }) { Text("Close") }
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(
    folder: InventoryFolder,
    inv: InventoryState,
    showLocation: Boolean,
    onOpen: () -> Unit,
    onOpenActions: () -> Unit,
) {
    val parentPath = remember(inv, folder.parentId, showLocation) {
        if (!showLocation) null else folder.parentId?.let { inv.folderBreadcrumb(it) }
    }
    SafeListItem(
        headlineContent = { Text(folder.name) },
        supportingContent = if (parentPath != null) {
            { Text(parentPath, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        leadingContent = { Icon(Icons.Filled.Folder, contentDescription = "Folder") },
        trailingContent = {
            IconButton(onClick = onOpenActions) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Folder actions")
            }
        },
        modifier = Modifier
            .combinedClickable(
                role = Role.Button,
                onClick = onOpen,
                onLongClick = onOpenActions,
            ),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: InventoryItem,
    inv: InventoryState,
    showLocation: Boolean,
    wornWearable: WornWearable? = null,
    onPrimaryTap: () -> Unit,
    onOpenActions: () -> Unit,
) {
    val subtitle = remember(item, inv, showLocation, wornWearable) {
        if (wornWearable != null) {
            buildString {
                append("Worn · ${wornWearable.wearableType.label} layer")
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
            }
        } else {
            buildString {
                append(InventoryActionLogic.assetTypeLabel(inv, item))
                item.wearableType?.let { wt ->
                    append(" · ")
                    append(wt.label)
                }
                if (!item.isLink) {
                    append(" · ")
                    append(item.permissionSummary())
                }
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
            }
        }
    }
    val leadingIcon = when (item.assetType) {
        InventoryActionLogic.ASSET_LANDMARK -> Icons.Filled.Place
        InventoryActionLogic.ASSET_NOTECARD -> Icons.Filled.Description
        InventoryActionLogic.ASSET_TEXTURE -> Icons.Filled.Image
        InventoryActionLogic.ASSET_ANIMATION -> Icons.Filled.Animation
        InventoryActionLogic.ASSET_CLOTHING,
        InventoryActionLogic.ASSET_BODY_PART -> Icons.Filled.Checkroom
        else -> null
    }
    SafeListItem(
        headlineContent = { Text(item.name) },
        supportingContent = {
            Text(
                text = subtitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (wornWearable != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = if (leadingIcon != null) {
            {
                Icon(
                    leadingIcon,
                    contentDescription = null,
                    tint = if (wornWearable != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        trailingContent = {
            IconButton(onClick = onOpenActions) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Item actions")
            }
        },
        modifier = Modifier
            .combinedClickable(
                role = Role.Button,
                onClick = onPrimaryTap,
                onLongClick = onOpenActions,
            ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InventoryActionBottomSheet(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onPrimaryLandmarkTeleport: (InventoryItem) -> Unit,
    onPrimaryReadNotecard: (InventoryItem) -> Unit,
    onPreviewTexture: (InventoryItem) -> Unit,
    onEditNotecard: (InventoryItem) -> Unit,
    onNewNotecard: (UUID) -> Unit,
    onWearFolderOutfit: (InventoryFolder) -> Unit,
    onUnpackBox: (InventoryItem) -> Unit,
    onAddAnimationToAo: (InventoryItem) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onCopy: (InventoryItem) -> Unit,
    onShare: (InventoryTarget) -> Unit,
    onProperties: (InventoryItem) -> Unit,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
) {
    val caps = remember(inv, target) { InventoryActionLogic.capabilitiesFor(inv, target) }
    val wornWearables by host.session.wornWearables.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("inventory_action_bottom_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = when (target) {
                    is InventoryTarget.Folder -> {
                        if (caps.isProtectedSystemFolder) {
                            "System folder · ${inv.folderBreadcrumb(target.folder.id)}"
                        } else {
                            "Folder · ${inv.folderBreadcrumb(target.folder.id)}"
                        }
                    }
                    is InventoryTarget.Item -> {
                        val wt = target.item.wearableType
                        if (wt != null) {
                            "${InventoryActionLogic.assetTypeLabel(target.item.assetType)} · ${wt.label} · ${inv.folderBreadcrumb(target.item.parentId)}"
                        } else {
                            "${InventoryActionLogic.assetTypeLabel(target.item.assetType)} · ${inv.folderBreadcrumb(target.item.parentId)}"
                        }
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val wornHeaderEntry = (target as? InventoryTarget.Item)?.let { t ->
                    wornWearables.values.firstOrNull { it.itemId == t.item.id }
                }
                if (wornHeaderEntry != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .testTag("inventory_sheet_worn_badge"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                            )
                            Text(
                                text = "Currently worn on ${wornHeaderEntry.wearableType.label} layer",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Folder shopping & authoring actions
            if (target is InventoryTarget.Folder && !caps.isTrashRootFolder) {
                SafeListItem(
                    headlineContent = { Text("Wear / Add Outfit Items") },
                    supportingContent = { Text("Attach & wear clothing, body parts, and objects in this folder") },
                    leadingContent = { Icon(Icons.Filled.Checkroom, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onWearFolderOutfit(target.folder) }
                        .testTag("inventory_sheet_wear_folder"),
                )
                SafeListItem(
                    headlineContent = { Text("New Notecard Here") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onNewNotecard(target.folder.id) }
                        .testTag("inventory_sheet_new_notecard"),
                )
            }

            // Primary / type-specific item actions
            if (target is InventoryTarget.Item) {
                val item = target.item
                when (item.assetType) {
                    InventoryActionLogic.ASSET_TEXTURE -> {
                        SafeListItem(
                            headlineContent = { Text("Preview Texture") },
                            leadingContent = { Icon(Icons.Filled.Image, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onPreviewTexture(item) }
                                .testTag("inventory_sheet_preview_texture"),
                        )
                    }
                    InventoryActionLogic.ASSET_LANDMARK -> {
                        SafeListItem(
                            headlineContent = { Text("Teleport to Landmark…") },
                            leadingContent = { Icon(Icons.Filled.Place, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) { onPrimaryLandmarkTeleport(item) },
                        )
                    }
                    InventoryActionLogic.ASSET_NOTECARD -> {
                        SafeListItem(
                            headlineContent = { Text("Read Notecard") },
                            leadingContent = { Icon(Icons.Filled.Description, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) { onPrimaryReadNotecard(item) },
                        )
                        SafeListItem(
                            headlineContent = { Text("Edit Notecard") },
                            leadingContent = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onEditNotecard(item) }
                                .testTag("inventory_sheet_edit_notecard"),
                        )
                    }
                    InventoryActionLogic.ASSET_OBJECT -> {
                        SafeListItem(
                            headlineContent = { Text("Wear / Attach") },
                            leadingContent = { Icon(Icons.Filled.Checkroom, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.attachInventoryItem(item)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text("Unpack Box (Rez & Copy Contents)") },
                            supportingContent = { Text("Rezzes box, copies contents into a folder, then cleans up") },
                            leadingContent = { Icon(Icons.Filled.Unarchive, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onUnpackBox(item) }
                                .testTag("inventory_sheet_unpack_box"),
                        )
                    }
                    InventoryActionLogic.ASSET_CLOTHING,
                    InventoryActionLogic.ASSET_BODY_PART -> {
                        val wt = item.wearableType
                        val wornEntry = wornWearables.values.firstOrNull { it.itemId == item.id }
                        SafeListItem(
                            headlineContent = {
                                Text(if (wt != null) "Wear (Replace ${wt.label})" else "Wear")
                            },
                            supportingContent = wt?.let { slot ->
                                { Text("Updates ${slot.label} wearable layer & Current Outfit") }
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Filled.Checkroom,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            modifier = Modifier
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    host.session.wearItem(item)
                                }
                                .testTag("inventory_sheet_wear_item"),
                        )
                        if (wt != null && !wt.isBodyPart) {
                            SafeListItem(
                                headlineContent = { Text("Add Layer") },
                                supportingContent = { Text("Wear on top of existing ${wt.label} layers") },
                                leadingContent = { Icon(Icons.Filled.Layers, contentDescription = null) },
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        onDismiss()
                                        host.session.wearItem(item)
                                    }
                                    .testTag("inventory_sheet_add_layer"),
                            )
                        }
                        if (wornEntry != null) {
                            val isMandatory = wornEntry.isMandatoryBodyPart
                            SafeListItem(
                                headlineContent = { Text("Take Off") },
                                supportingContent = if (isMandatory) {
                                    { Text("Required body part cannot be removed without a replacement") }
                                } else {
                                    { Text("Remove from ${wornEntry.wearableType.label}") }
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Filled.RemoveCircleOutline,
                                        contentDescription = null,
                                        tint = if (isMandatory) {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                },
                                modifier = Modifier
                                    .clickable(enabled = !isMandatory, role = Role.Button) {
                                        onDismiss()
                                        host.session.takeOffWearableItem(item.id)
                                    }
                                    .testTag("inventory_sheet_takeoff_item"),
                            )
                        }
                    }
                    InventoryActionLogic.ASSET_ANIMATION -> {
                        SafeListItem(
                            headlineContent = { Text("Add to Client-Side AO…") },
                            supportingContent = { Text("Assign to Stand, Walk, Run, Fly, Sit, or other AO slot") },
                            leadingContent = { Icon(Icons.Filled.Animation, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onAddAnimationToAo(item) }
                                .testTag("inventory_sheet_add_to_ao"),
                        )
                    }
                    InventoryActionLogic.ASSET_GESTURE -> {
                        SafeListItem(
                            headlineContent = { Text("Play Gesture") },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.playGestureItem(item)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text("Activate Gesture") },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.activateGesture(item)
                            },
                        )
                    }
                }
            }

            // Share action (enabled for transferable items & user folders; disabled with explanation for non-transferable items)
            if (target is InventoryTarget.Item || caps.canShare) {
                val shareSubtitle = when {
                    caps.canShare -> stringResource(R.string.inventory_action_share_subtitle)
                    target is InventoryTarget.Item && inv.isItemInTrash(target.item) ->
                        stringResource(R.string.inventory_action_share_disabled_trash)
                    target is InventoryTarget.Item && target.item.isLink ->
                        stringResource(R.string.inventory_action_share_disabled_link)
                    else -> stringResource(R.string.inventory_action_share_disabled_no_transfer)
                }
                val shareTint = if (caps.canShare) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                }
                SafeListItem(
                    headlineContent = {
                        Text(
                            text = stringResource(R.string.inventory_action_share),
                            color = if (caps.canShare) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            },
                        )
                    },
                    supportingContent = {
                        Text(
                            text = shareSubtitle,
                            color = shareTint,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            tint = shareTint,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(enabled = caps.canShare, role = Role.Button) { onShare(target) }
                        .testTag("inventory_sheet_share"),
                )
            }

            if (caps.canViewProperties && target is InventoryTarget.Item) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.inventory_action_properties)) },
                    supportingContent = { Text(stringResource(R.string.inventory_action_properties_subtitle)) },
                    leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) { onProperties(target.item) }
                        .testTag("inventory_sheet_properties"),
                )
            }

            if (caps.canCopy && target is InventoryTarget.Item) {
                SafeListItem(
                    headlineContent = { Text("Copy to Folder…") },
                    leadingContent = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onCopy(target.item) }
                        .testTag("inventory_sheet_copy_item"),
                )
            }

            if (caps.canCreateSubfolder) {
                val parentForNew = when (target) {
                    is InventoryTarget.Folder -> target.folder.id
                    is InventoryTarget.Item -> target.item.parentId
                }
                SafeListItem(
                    headlineContent = { Text("New Folder") },
                    leadingContent = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onCreateSubfolder(parentForNew) },
                )
            }

            if (caps.canRename) {
                SafeListItem(
                    headlineContent = { Text("Rename") },
                    leadingContent = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onRename(target) },
                )
            }

            if (caps.canMove) {
                SafeListItem(
                    headlineContent = { Text("Move to Folder…") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onMove(target) },
                )
            }

            if (caps.canMoveToTrash) {
                SafeListItem(
                    headlineContent = { Text("Move to Trash", color = MaterialTheme.colorScheme.error) },
                    leadingContent = {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    modifier = Modifier.clickable(role = Role.Button) { onMoveToTrash(target) },
                )
            }

            if (caps.canDeletePermanentlyWithConfirm) {
                SafeListItem(
                    headlineContent = {
                        Text("Delete Permanently…", color = MaterialTheme.colorScheme.error)
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.DeleteForever,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    modifier = Modifier.clickable(role = Role.Button) { onDeletePermanentlyRequest(target) },
                )
            }

            if (caps.canEmptyTrashWithConfirm) {
                SafeListItem(
                    headlineContent = {
                        Text("Empty Trash…", color = MaterialTheme.colorScheme.error)
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    modifier = Modifier.clickable(role = Role.Button) { onEmptyTrashRequest() },
                )
            }

            if (caps.isProtectedSystemFolder && !caps.isTrashRootFolder) {
                Text(
                    text = "Protected system folders cannot be renamed, moved, or deleted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupsScreen(host: ViewerHost) {
    val groups by host.session.groups.collectAsState()
    val activeSessions by host.session.activeGroupSessions.collectAsState()
    val liveNotices by host.session.groupNotices.collectAsState()
    val activeGroupId by host.session.activeGroupId.collectAsState()
    val profiles by host.session.groupProfiles.collectAsState()
    val noticesMap by host.session.groupNoticeSummaries.collectAsState()
    val receivedNotices by host.session.receivedGroupNotices.collectAsState()
    var selectedGroup by remember { mutableStateOf<GroupInfo?>(null) }
    var selectedGroupFilter by remember { mutableStateOf<UUID?>(null) }
    var confirmLeave by remember { mutableStateOf<GroupInfo?>(null) }
    val cs = MaterialTheme.colorScheme

    if (groups.isEmpty() && liveNotices.isEmpty()) {
        Empty("The grid has not sent your groups (yet).")
        return
    }

    val filteredLiveNotices = remember(liveNotices, selectedGroupFilter) {
        if (selectedGroupFilter == null) liveNotices else liveNotices.filter { it.groupId == selectedGroupFilter }
    }

    val current = selectedGroup?.let { sel -> groups.firstOrNull { it.id == sel.id } }
    BackHandler(enabled = current != null) { selectedGroup = null }

    if (current != null) {
        val profile = profiles[current.id]
        val archivedNotices = noticesMap[current.id].orEmpty()
        val groupLiveNotices = liveNotices.filter { it.groupId == current.id }
        val liveBodies = receivedNotices.filter { it.groupId == current.id }
        val isActive = current.id == activeGroupId

        LaunchedEffect(current.id) {
            runCatching {
                host.session.requestGroupProfile(current.id)
                host.session.requestGroupNotices(current.id)
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selectedGroup = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "All groups")
                }
                Text(
                    text = current.name.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "grp_actions") {
                    ThemedToolPanel(
                        title = profile?.memberTitle?.ifBlank { null } ?: "Group Membership",
                        subtitle = if (profile != null) {
                            "${profile.memberCount} members · ${profile.roleCount} roles · " +
                                if (profile.openEnrollment) "Open enrollment" else "Invite only"
                        } else {
                            "Fetching group charter & roster stats…"
                        },
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemedHudChip(
                                label = if (isActive) "Clear Tag" else "Activate Tag",
                                icon = Icons.Filled.Badge,
                                active = isActive,
                                onClick = {
                                    host.session.activateGroup(if (isActive) null else current.id)
                                },
                                modifier = Modifier.testTag("group_activate_tag"),
                            )
                            ThemedHudChip(
                                label = "Group Chat",
                                icon = Icons.AutoMirrored.Filled.Chat,
                                active = current.id in activeSessions,
                                onClick = { host.groupTarget.value = current.id to current.name },
                                modifier = Modifier.testTag("group_open_chat_${current.id}"),
                            )
                            ThemedHudChip(
                                label = "Leave Group",
                                icon = Icons.AutoMirrored.Filled.ExitToApp,
                                accent = cs.error,
                                onClick = { confirmLeave = current },
                                modifier = Modifier.testTag("group_leave_button"),
                            )
                        }
                        if (profile != null && profile.charter.isNotBlank()) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                            ThemedSectionTitle("Charter")
                            Text(profile.charter, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                if (groupLiveNotices.isNotEmpty()) {
                    item(key = "grp_live_notice_cards_hdr") {
                        ThemedSectionTitle("Received Notices (${groupLiveNotices.size})")
                    }
                    items(groupLiveNotices, key = { "detail_notice_${it.id}" }) { notice ->
                        GroupNoticeCard(notice = notice, host = host, showGroupName = false)
                    }
                }

                if (liveBodies.isNotEmpty()) {
                    item(key = "grp_opened_notices") {
                        ThemedSectionTitle("Opened & Live Notices")
                    }
                    items(liveBodies.take(10), key = { "${it.receivedAt}_${it.subject}" }) { msg ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.secondaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, cs.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(msg.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("From ${msg.fromName}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                Text(msg.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                item(key = "grp_notices_hdr") {
                    ThemedSectionTitle("Group Notices (${archivedNotices.size})")
                }
                if (archivedNotices.isEmpty()) {
                    item(key = "grp_no_notices") {
                        Text(
                            "No archived notices returned by simulator.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    items(archivedNotices, key = { it.noticeId }) { n ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { host.session.requestGroupNoticeBody(n.noticeId) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.Campaign, contentDescription = null, tint = cs.primary)
                                Column(Modifier.weight(1f)) {
                                    Text(n.subject.ifBlank { "(No Subject)" }, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "By ${n.fromName}" + if (n.hasAttachment) " · Has attachment" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                Text("Read", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            }
                        }
                    }
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("groups_screen"),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (groups.isNotEmpty()) {
                item(key = "groups_hdr") {
                    ThemedToolPanel(
                        title = "Groups (${groups.size})",
                        subtitle = "Tap a group for charter & notices, open group chat, or activate your title tag",
                    ) {
                        if (activeGroupId != null) {
                            ThemedHudChip(
                                label = "Clear Active Group Tag",
                                icon = Icons.Filled.Badge,
                                onClick = { host.session.activateGroup(null) },
                            )
                        }
                    }
                }
                items(groups, key = { "group_${it.id}" }) { g ->
                    val isTagActive = g.id == activeGroupId
                    val isChatActive = g.id in activeSessions
                    val groupNoticeCount = liveNotices.count { it.groupId == g.id }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isTagActive) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
                        border = BorderStroke(1.dp, if (isTagActive) cs.primary else cs.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedGroup = g }
                            .testTag("group_row_${g.id}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Filled.Groups,
                                contentDescription = null,
                                tint = if (isTagActive) cs.primary else cs.onSurfaceVariant,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    g.name.ifBlank { "—" },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isTagActive) FontWeight.Bold else FontWeight.SemiBold,
                                )
                                val sub = buildString {
                                    if (isTagActive) append("Active Tag · ")
                                    append(if (g.acceptNotices) "Receives group notices" else "Notices off")
                                    if (isChatActive) append(" · Chat active")
                                    if (groupNoticeCount > 0) append(" · $groupNoticeCount notice${if (groupNoticeCount == 1) "" else "s"}")
                                }
                                Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                            ThemedHudChip(
                                label = if (isTagActive) "Active" else "Set Tag",
                                active = isTagActive,
                                onClick = { host.session.activateGroup(if (isTagActive) null else g.id) },
                            )
                            FilledTonalButton(
                                onClick = { host.groupTarget.value = g.id to g.name },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("group_open_chat_${g.id}"),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Chat")
                            }
                        }
                    }
                }
            }

            item(key = "notices_section_header") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Group Notices (${liveNotices.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                    if (groups.size > 1 && liveNotices.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = selectedGroupFilter == null,
                                onClick = { selectedGroupFilter = null },
                                label = { Text("All") },
                            )
                            groups.forEach { g ->
                                val count = liveNotices.count { it.groupId == g.id }
                                if (count > 0 || selectedGroupFilter == g.id) {
                                    FilterChip(
                                        selected = selectedGroupFilter == g.id,
                                        onClick = { selectedGroupFilter = if (selectedGroupFilter == g.id) null else g.id },
                                        label = { Text("${g.name} ($count)") },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filteredLiveNotices.isEmpty()) {
                item(key = "notices_empty") {
                    Text(
                        "No group notices received during this session.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                items(filteredLiveNotices, key = { "notice_${it.id}" }) { notice ->
                    GroupNoticeCard(notice = notice, host = host, showGroupName = true)
                }
            }
        }
    }

    confirmLeave?.let { grp ->
        AlertDialog(
            onDismissRequest = { confirmLeave = null },
            title = { Text("Leave ${grp.name}?") },
            text = { Text("You will forfeit your group role and title unless re-invited.") },
            confirmButton = {
                Button(
                    onClick = {
                        host.session.leaveGroup(grp.id)
                        confirmLeave = null
                        selectedGroup = null
                    },
                ) { Text("Leave") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Interactive card for a received [GroupNotice] (`dialog = 32`), showing title, sender, body,
 * one-tap inventory attachment accept/decline, and `.ics` calendar export.
 */
@Composable
internal fun GroupNoticeCard(
    notice: GroupNotice,
    host: ViewerHost,
    showGroupName: Boolean = true,
) {
    val ctx = LocalContext.current
    val formattedTime = remember(notice.timestampMs) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(notice.timestampMs))
    }
    val isEventLike = remember(notice.subject, notice.body) {
        Ics.looksLikeEventNotice(notice.subject, notice.body)
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("group_notice_card_${notice.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = notice.subject.ifBlank { "Group Notice" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val metaLine = buildString {
                if (showGroupName) {
                    append(notice.groupName.ifBlank { "—" })
                    append(" · ")
                }
                append("From ")
                append(notice.senderName.ifBlank { "—" })
            }
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            if (notice.body.isNotBlank()) {
                Text(
                    text = notice.body,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (notice.hasAttachment) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            val itemTitle = notice.attachmentName ?: notice.attachmentTypeLabel ?: "Attachment"
                            val typeTag = notice.attachmentTypeLabel ?: "Item"
                            Text(
                                text = "$itemTitle ($typeTag)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            when (notice.attachmentState) {
                                NoticeAttachmentState.ACCEPTED -> Text(
                                    "Saved to Inventory",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                NoticeAttachmentState.DECLINED -> Text(
                                    "Declined",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                NoticeAttachmentState.AVAILABLE -> Unit
                            }
                        }
                        if (notice.attachmentState == NoticeAttachmentState.AVAILABLE) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { host.session.acceptGroupNoticeAttachment(notice) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_accept_attachment_${notice.id}"),
                                ) {
                                    Text("Save Attachment")
                                }
                                OutlinedButton(
                                    onClick = { host.session.declineGroupNoticeAttachment(notice) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_decline_attachment_${notice.id}"),
                                ) {
                                    Text("Decline")
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                val onExportIcs = {
                    val event = Ics.fromGroupNotice(notice, defaultZone = ZoneId.systemDefault())
                    val icsContent = Ics.build(event)
                    shareCalendarIcs(ctx, Ics.fileName(event.summary), icsContent)
                }
                if (isEventLike) {
                    FilledTonalButton(
                        onClick = onExportIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Event (.ics)")
                    }
                } else {
                    TextButton(
                        onClick = onExportIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .ics")
                    }
                }
            }
        }
    }
}

@Composable
fun ParcelScreen(host: ViewerHost) {
    val parcel by host.session.parcel.collectAsState()
    val region by host.session.region.collectAsState()
    val p = parcel
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Region: ${region?.name ?: "—"}", style = MaterialTheme.typography.titleSmall)
        if (p == null) {
            Text(
                "Waiting for parcel data from the region.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.linkpointPoliteStatus(),
            )
            return@Column
        }
        Text(p.name.ifBlank { "Unnamed parcel" }, style = MaterialTheme.typography.titleLarge)
        if (p.description.isNotBlank()) Text(p.description)
        Text("Area: ${p.areaSqm} m²")
        Text("Prims: ${p.totalPrims ?: "—"} of ${p.maxPrims ?: "—"}")
        Text("Owner: ${p.ownerId ?: "—"}", style = MaterialTheme.typography.labelSmall)
        if (p.musicUrl.isNotBlank()) Text("Music stream: ${p.musicUrl}")
        if (p.mediaUrl.isNotBlank()) Text("Media: ${p.mediaUrl}")
    }
}

@Composable
fun ObjectsScreen(host: ViewerHost) {
    val session = host.session
    val isSeated by session.isSeated.collectAsState()
    val propsMap by session.objectProperties.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    var objects by remember { mutableStateOf(session.scene.snapshot()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            objects = session.scene.snapshot()
            kotlinx.coroutines.delay(1000)
        }
    }

    val selfId = session.selfId
    val ownAvatarPos = remember(objects, selfId) {
        selfId?.let { id -> objects.firstOrNull { it.isAvatar && it.fullId == id } }
            ?.let { session.scene.worldTransform(it)?.first }
    }
    val me = ownAvatarPos ?: session.agentPosition.value

    val rows = remember(objects, me) {
        objects
            .filter { !it.isAvatar && session.scene.attachmentRoot(it) == null }
            .map { o ->
                val wt = session.scene.worldTransform(o)?.first
                val d = if (wt != null && me != null) {
                    kotlin.math.sqrt(
                        (wt.x - me.x) * (wt.x - me.x) +
                            (wt.y - me.y) * (wt.y - me.y) +
                            (wt.z - me.z) * (wt.z - me.z),
                    )
                } else {
                    null
                }
                Triple(o, wt, d)
            }
            .sortedBy { it.third ?: Float.MAX_VALUE }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${rows.size} nearby objects · ${objects.count { it.isAvatar }} avatars · ${objects.count { it.sculpt?.kind == SculptKind.MESH }} meshes",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            if (isSeated) {
                FilledTonalButton(
                    onClick = {
                        session.standUp()
                        statusText = "Standing up"
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("objects_header_stand"),
                ) { Text("Stand") }
            }
        }
        statusText?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .linkpointPoliteStatus()
                    .testTag("objects_status_banner"),
            )
        }
        LazyColumn(Modifier.fillMaxSize().testTag("nearby_objects_list")) {
            items(rows.take(300), key = { it.first.localId }) { (o, wt, d) ->
                val targetId = o.fullId
                val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(o.localId, targetId)
                val ownerId = props?.ownerId ?: o.ownerId
                LaunchedEffect(o.localId, targetId) {
                    session.requestObjectProperties(o.localId, targetId)
                }
                LaunchedEffect(ownerId) {
                    if (ownerId != null) session.requestAgentName(ownerId)
                }
                val kind = objectGeometryKindLabel(o)
                val name = resolveObjectDisplayName(o, props, knownNames)
                val ownerName = resolveObjectOwnerName(o, props, knownNames)
                val hitForRow = {
                    WorldPicker.defaultTouchHit(
                        obj = o,
                        worldPos = wt ?: o.position,
                        distance = d ?: 0f,
                        faceIndex = 0,
                    )
                }

                SafeListItem(
                    modifier = Modifier
                        .clickable(role = Role.Button) { detailsHit = hitForRow() }
                        .testTag("objects_row_${o.localId}"),
                    headlineContent = {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        Text(
                            text = "Owner: $ownerName · $kind · %.1f × %.1f × %.1f m".format(o.scale.x, o.scale.y, o.scale.z) +
                                (d?.let { " · %.1f m".format(it) } ?: ""),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    bottomContent = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val hit = hitForRow()
                                    session.touchObject(o.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                                    statusText = "Touched $name"
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("objects_touch_${o.localId}"),
                            ) {
                                Text(
                                    text = props?.touchName?.takeIf { it.isNotBlank() } ?: "Touch",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isSeated) {
                                OutlinedButton(
                                    onClick = {
                                        session.standUp()
                                        statusText = "Standing up"
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("objects_stand_${o.localId}"),
                                ) {
                                    Text("Stand")
                                }
                            } else {
                                OutlinedButton(
                                    enabled = targetId != null,
                                    onClick = {
                                        val id = targetId ?: return@OutlinedButton
                                        val ok = session.sitOn(id)
                                        statusText = if (ok) "Sitting on $name" else "Sit blocked by RLVa"
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("objects_sit_${o.localId}"),
                                ) {
                                    Text(
                                        text = props?.sitName?.takeIf { it.isNotBlank() } ?: "Sit",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
        }
    }

    detailsHit?.let { hit ->
        ObjectDetailsDialog(
            host = host,
            hit = hit,
            onDismiss = { detailsHit = null },
        )
    }
}

/** Full tabbed resident profile dialog (About, Picks, Classifieds, Notes, IM, Pay L$). */
@Composable
fun ProfileDialog(host: ViewerHost, id: UUID, name: String, onDismiss: () -> Unit) {
    val canContactOther = host.session.selfId != id
    ProfileExtrasDialog(
        host = host,
        id = id,
        name = name,
        loadingLabel = stringResource(R.string.loading_profile),
        onSendIm = if (canContactOther) {
            {
                onDismiss()
                host.imTarget.value = id to name.ifBlank { "—" }
            }
        } else null,
        onPayResident = if (canContactOther) {
            {
                onDismiss()
                host.openPaymentModal(PaymentTarget.Resident(id, name.ifBlank { "—" }))
            }
        } else null,
        onDismiss = onDismiss,
    )
}

/**
 * Interactive pending offers banner for teleport lures, friend requests, avatar & scripted-object
 * inventory offers (`dialog = 4` / `9`), and group invitations (`dialog = 3`) with upfront `L$`
 * enrollment fee disclosure and one-tap sender blocking.
 */
@Composable
fun OffersBanner(host: ViewerHost) {
    val offers by host.session.offers.collectAsState()
    val first = offers.firstOrNull() ?: return
    val blockableSenderId = if (first is PendingOffer.GroupInvitation) {
        null
    } else {
        first.fromAgentId?.takeIf { it != UUID(0, 0) && it != host.session.selfId }
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_offers_banner")
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (first) {
                        is PendingOffer.InventoryOffer -> Icon(Icons.Filled.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp))
                        is PendingOffer.GroupInvitation -> Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                        else -> Unit
                    }
                    val badgeTitle = when (first) {
                        is PendingOffer.Lure -> "Teleport Offer"
                        is PendingOffer.TeleportRequest -> "Teleport Request"
                        is PendingOffer.Friend -> "Friendship Offer"
                        is PendingOffer.InventoryOffer -> if (first.isTaskOffer) "Object Inventory Offer" else "Inventory Offer"
                        is PendingOffer.GroupInvitation -> "Group Invitation"
                    }
                    Text(
                        text = badgeTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (first is PendingOffer.InventoryOffer) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ) {
                            Text(
                                text = first.assetTypeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (offers.size > 1) {
                    Text(
                        text = "1 of ${offers.size}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            when (first) {
                is PendingOffer.InventoryOffer -> {
                    val senderLabel = first.fromName.ifBlank { "—" } + if (first.isTaskOffer) " (scripted object)" else ""
                    Text(
                        text = "From: $senderLabel",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = first.text.ifBlank { first.assetTypeLabel },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (first.isTaskOffer) {
                            "Accepting saves this ${first.assetTypeLabel.lowercase()} to your inventory."
                        } else {
                            "Declining moves refused items safely to Trash."
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                is PendingOffer.GroupInvitation -> {
                    Text(
                        text = first.groupName.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Invited by ${first.fromName.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val paid = first.membershipFee > 0
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (paid) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = if (paid) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.testTag("group_invite_fee_badge"),
                    ) {
                        Text(
                            text = if (paid) {
                                "Enrollment fee: L$${first.membershipFee} (charged upon joining)"
                            } else {
                                "Enrollment fee: L$0 (Free to join)"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    if (first.text.isNotBlank()) {
                        Text(
                            text = first.text,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                is PendingOffer.Lure, is PendingOffer.Friend, is PendingOffer.TeleportRequest -> {
                    val what = when (first) {
                        is PendingOffer.Lure -> "teleport offer"
                        is PendingOffer.TeleportRequest -> "teleport request"
                        else -> "friend request"
                    }
                    Text(
                        text = "${first.fromName.ifBlank { "—" }}: $what" +
                            if (first.text.isNotBlank()) " — ${first.text}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            val acceptLabel = when (first) {
                is PendingOffer.GroupInvitation ->
                    if (first.membershipFee > 0) "Pay L$${first.membershipFee} & Join" else "Join Group"
                is PendingOffer.TeleportRequest -> "Send Teleport"
                else -> "Accept"
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { host.session.acceptOffer(first) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_accept_button"),
                ) {
                    Text(acceptLabel)
                }
                OutlinedButton(
                    onClick = { host.session.declineOffer(first) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_decline_button"),
                ) {
                    Text("Decline")
                }
                if (blockableSenderId != null) {
                    TextButton(
                        onClick = {
                            host.session.declineOffer(first)
                            host.session.muteEntity(
                                blockableSenderId,
                                first.fromName,
                                isObject = (first as? PendingOffer.InventoryOffer)?.isTaskOffer == true,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offer_block_button"),
                    ) {
                        Text("Block", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
