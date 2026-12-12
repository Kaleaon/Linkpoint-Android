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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CardGiftcard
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
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteType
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
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedTextField

private val UuidListSaver = listSaver<List<UUID>, String>(
    save = { list -> list.map(UUID::toString) },
    restore = { saved -> saved.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() } },
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val uiScope = rememberCoroutineScope()
    var path by rememberSaveable(stateSaver = UuidListSaver) { mutableStateOf<List<UUID>>(emptyList()) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var viewMode by remember { mutableStateOf(InventoryViewMode.ALL) }
    var recentWindow by remember { mutableStateOf(RecentTimeWindow.LAST_7D) }
    var sortOrder by remember { mutableStateOf(InventorySortOrder.NAME_ASC) }
    var selectedAssetTypes by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var includeTrashInSearch by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var inventoryLoadAttempt by remember { mutableIntStateOf(0) }
    var forceRefreshNonce by remember { mutableIntStateOf(0) }
    var canRetryInventoryLoad by remember { mutableStateOf(false) }
    var mutationBusy by remember { mutableStateOf(false) }

    // Organization & item action dialogs / sheets
    var activeSheetTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var createFolderParentId by remember { mutableStateOf<UUID?>(null) }
    var newFolderName by remember { mutableStateOf("") }
    var renamingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var renameText by remember { mutableStateOf("") }
    var movingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var moveSearchQuery by remember { mutableStateOf("") }
    var copyingTarget by remember { mutableStateOf<InventoryItem?>(null) }
    var copySearchQuery by remember { mutableStateOf("") }
    var linkingTarget by remember { mutableStateOf<InventoryItem?>(null) }
    var linkSearchQuery by remember { mutableStateOf("") }
    var confirmPermanentDelete by remember { mutableStateOf<InventoryTarget?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    // Primary tap modals: Landmark teleport confirmation & Notecard UTF-8 reader
    var confirmLandmarkTeleport by remember { mutableStateOf<InventoryItem?>(null) }
    var readingNotecard by remember { mutableStateOf<InventoryItem?>(null) }
    var notecardBody by remember { mutableStateOf<String?>(null) }
    var notecardLoading by remember { mutableStateOf(false) }
    var notecardError by remember { mutableStateOf<String?>(null) }
    var notecardReloadNonce by remember { mutableIntStateOf(0) }
    var editingNotecardItem by remember { mutableStateOf<InventoryItem?>(null) }
    var editingNotecardLoading by remember { mutableStateOf(false) }
    var editingNotecardError by remember { mutableStateOf<String?>(null) }
    var editingNotecardReloadNonce by remember { mutableIntStateOf(0) }
    var previewingTexture by remember { mutableStateOf<InventoryItem?>(null) }
    var editingScript by remember { mutableStateOf<InventoryItem?>(null) }
    var notecardEditorMode by remember { mutableStateOf<NotecardEditMode?>(null) }
    var addToAoItem by remember { mutableStateOf<InventoryItem?>(null) }
    var givingItem by remember { mutableStateOf<InventoryItem?>(null) }
    var outfitNotice by remember { mutableStateOf<String?>(null) }
    var showAssetUpload by remember { mutableStateOf(false) }
    val root = inv.rootId
    val hasActiveSearch = filterQuery.isNotBlank() || selectedAssetTypes.isNotEmpty() || includeTrashInSearch
    fun clearSearchAndFilters() {
        filterQuery = ""
        selectedAssetTypes = emptySet()
        includeTrashInSearch = false
    }
    BackHandler(enabled = !showAssetUpload && (viewMode == InventoryViewMode.RECENT || hasActiveSearch || path.isNotEmpty())) {
        when {
            hasActiveSearch -> clearSearchAndFilters()
            viewMode == InventoryViewMode.RECENT -> {
                viewMode = InventoryViewMode.ALL
                sortOrder = InventorySortOrder.NAME_ASC
            }
            else -> path = path.dropLast(1)
        }
    }
    // RLVa @showinv=n locks the whole inventory screen; emergency release stays reachable.
    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    if (inventoryLocked) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(R.string.more_inventory_label),
            message = "Inventory is locked by an active RLVa restriction (@showinv).",
            onEmergencyClear = { host.session.clearRlvaRestrictions() },
            onDisableRlva = { host.setRlvaEnabled(false) },
            modifier = Modifier.testTag("inventory_rlva_locked"),
        )
        return
    }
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

    // Keep current navigation path valid with full parent ancestry if a folder was moved or deleted.
    LaunchedEffect(inv.folders, path) {
        val reconciled = InventoryActionLogic.reconcileNavigationPath(inv, path)
        if (reconciled != path) {
            path = reconciled
        }
    }

    val current = path.lastOrNull() ?: root
    val currentFolder = inv.folders[current]
    val trashId = inv.trashFolderId()
    val isTrashRoot = currentFolder?.typeDefault == 14 || (trashId != null && current == trashId)
    val isInTrashSubtree = isTrashRoot || (trashId != null && inv.isInSubtree(current, trashId))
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
            error = null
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

    // Fetch existing notecard text before opening the editor so failures never overwrite with blank text.
    LaunchedEffect(editingNotecardItem?.id, editingNotecardReloadNonce) {
        val card = editingNotecardItem ?: return@LaunchedEffect
        editingNotecardLoading = true
        editingNotecardError = null
        try {
            val existing = host.session.fetchNotecardText(card)
            editingNotecardItem = null
            notecardEditorMode = NotecardEditMode.Edit(card, existing)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            editingNotecardError = e.message?.takeIf { it.isNotBlank() } ?: "Could not load notecard."
        } finally {
            editingNotecardLoading = false
        }
    }

    val nowEpochSec = remember(inv, viewMode, recentWindow, forceRefreshNonce) {
        System.currentTimeMillis() / 1000L
    }
    val minCreationDateSec = remember(viewMode, recentWindow, nowEpochSec, host.session.loginTimestampSec) {
        if (viewMode == InventoryViewMode.RECENT) {
            recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec)
        } else {
            0
        }
    }
    val visible = remember(inv, current, filterQuery, viewMode, selectedAssetTypes, minCreationDateSec, sortOrder, includeTrashInSearch) {
        InventoryActionLogic.resolveVisibleEntries(
            state = inv,
            currentFolderId = current,
            query = filterQuery,
            viewMode = viewMode,
            selectedAssetTypes = selectedAssetTypes,
            minCreationDateSec = minCreationDateSec,
            sortOrder = sortOrder,
            includeTrash = includeTrashInSearch,
        )
    }
    val folders = visible.folders
    val items = visible.items
    val totalCount = folders.size + items.size
    val isLoaded = (visible.isGlobalSearch || visible.isRecentView || current in inv.loaded) && !loading && error == null

    fun triggerManualRefresh(folderId: UUID) {
        forceRefreshNonce++
        uiScope.launch {
            loading = true
            error = null
            canRetryInventoryLoad = false
            try {
                host.session.fetchInventoryFolder(folderId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: defaultLoadError
                canRetryInventoryLoad = true
            } finally {
                loading = false
            }
        }
    }

    fun handlePrimaryItemTap(item: InventoryItem) {
        val resolved = inv.resolveItem(item)
        when (InventoryActionLogic.primaryTapDecision(inv, item)) {
            InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> confirmLandmarkTeleport = resolved
            InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> {
                notecardReloadNonce = 0
                readingNotecard = resolved
            }
            InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW -> previewingTexture = resolved
            InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER -> {
                val targetFolderId = inv.resolveLinkedFolderId(item)
                if (targetFolderId != null) {
                    path = inv.navigationPathTo(targetFolderId)
                    filterQuery = ""
                } else {
                    activeSheetTarget = InventoryTarget.Item(item)
                }
            }
            InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR -> editingScript = resolved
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
            if (hasActiveSearch || (path.isNotEmpty() && !visible.isRecentView)) {
                IconButton(
                    onClick = {
                        if (hasActiveSearch) {
                            clearSearchAndFilters()
                        } else {
                            path = path.dropLast(1)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (hasActiveSearch) "Clear search" else "Up",
                    )
                }
            }
            Column(
                modifier = Modifier
                    .padding(start = 8.dp, end = 4.dp)
                    .weight(1f),
            ) {
                Text(
                    text = when {
                        visible.isRecentView -> "Recent Items"
                        visible.isGlobalSearch -> "Search Results"
                        else -> currentFolder?.name ?: "Inventory"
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
                } else if (isLoaded) {
                    val baseCount = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
                    val countAnnouncement = if (visible.isGlobalSearch) "$baseCount (loaded folders)" else baseCount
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
            IconButton(
                onClick = { triggerManualRefresh(current) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_refresh"),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh))
            }
            if (!visible.isGlobalSearch && !visible.isRecentView && isTrashRoot) {
                IconButton(
                    onClick = { confirmEmptyTrash = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_empty_trash"),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Empty Trash")
                }
            } else if (!visible.isGlobalSearch && !visible.isRecentView && !isInTrashSubtree) {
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
        // Segmented All / Recent pill toggle
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .testTag("inventory_view_toggle"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (mode in InventoryViewMode.entries) {
                    val selected = viewMode == mode
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(role = Role.Tab) {
                                if (viewMode != mode) {
                                    viewMode = mode
                                    sortOrder = if (mode == InventoryViewMode.RECENT) {
                                        InventorySortOrder.NEWEST_FIRST
                                    } else {
                                        InventorySortOrder.NAME_ASC
                                    }
                                }
                            }
                            .testTag("inventory_tab_${mode.name.lowercase()}"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        val breadcrumbFolders = remember(inv, current) { inv.folderBreadcrumbFolders(current) }
        if (!visible.isRecentView && breadcrumbFolders.isNotEmpty()) {
            val breadcrumbScroll = rememberScrollState()
            LaunchedEffect(current, breadcrumbFolders.size) {
                breadcrumbScroll.animateScrollTo(breadcrumbScroll.maxValue)
            }
            val breadcrumbText = remember(inv, current) { inv.folderBreadcrumb(current) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(breadcrumbScroll)
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .semantics { contentDescription = "Current folder path: $breadcrumbText" }
                    .testTag("inventory_breadcrumb_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                breadcrumbFolders.forEachIndexed { index, folder ->
                    val isCurrentSegment = index == breadcrumbFolders.lastIndex
                    if (index > 0) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = folder.name.ifBlank { "My Inventory" },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCurrentSegment) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isCurrentSegment) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clickable(role = Role.Button) {
                                if (hasActiveSearch) {
                                    clearSearchAndFilters()
                                }
                                path = inv.navigationPathTo(folder.id)
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("inventory_breadcrumb_${folder.id}"),
                    )
                }
            }
        }
        ThemedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            placeholder = {
                Text(
                    text = stringResource(R.string.social_info_search_loaded_folders_items),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (filterQuery.isNotEmpty()) {
                    IconButton(onClick = { clearSearchAndFilters() }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp)
                .worldTextInputFocus(host.worldInput)
                .testTag("inventory_search_input"),
        )
        // Time window chips (in Recent mode) + Sort order toggle (A-Z / Newest)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (visible.isRecentView) {
                for (window in RecentTimeWindow.entries) {
                    val selected = recentWindow == window
                    ThemedChip(
                        selected = selected,
                        onClick = { recentWindow = window },
                        label = { Text(window.label, maxLines = 1) },
                        shape = CircleShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_recent_window_${window.name.lowercase()}"),
                    )
                }
            }
            ThemedChip(
                selected = sortOrder == InventorySortOrder.NEWEST_FIRST,
                onClick = {
                    sortOrder = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                        InventorySortOrder.NAME_ASC
                    } else {
                        InventorySortOrder.NEWEST_FIRST
                    }
                },
                label = {
                    Text(
                        text = stringResource(
                            if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                                R.string.social_info_inventory_sort_newest
                            } else {
                                R.string.social_info_inventory_sort_alpha
                            },
                        ),
                        maxLines = 1,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                            Icons.Filled.ArrowDownward
                        } else {
                            Icons.Filled.SortByAlpha
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = CircleShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sort_toggle"),
            )
            if (visible.isGlobalSearch) {
                ThemedChip(
                    selected = includeTrashInSearch,
                    onClick = { includeTrashInSearch = !includeTrashInSearch },
                    label = { Text(stringResource(R.string.social_info_include_trash), maxLines = 1) },
                    shape = CircleShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_include_trash"),
                )
            }
        }
        // Horizontal asset-type filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedChip(
                selected = selectedAssetTypes.isEmpty(),
                onClick = { selectedAssetTypes = emptySet() },
                label = { Text(stringResource(R.string.social_info_filter_all), maxLines = 1) },
                shape = CircleShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_type_chip_all"),
            )
            for (chip in InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS) {
                val selected = chip.assetType in selectedAssetTypes
                ThemedChip(
                    selected = selected,
                    onClick = {
                        selectedAssetTypes = if (selected) {
                            selectedAssetTypes - chip.assetType
                        } else {
                            selectedAssetTypes + chip.assetType
                        }
                    },
                    label = { Text(chip.label, maxLines = 1) },
                    shape = CircleShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_type_chip_${chip.label.lowercase()}"),
                )
            }
        }
        if (visible.unloadedFolderCount > 0 && (visible.isRecentView || visible.isGlobalSearch || selectedAssetTypes.isNotEmpty())) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = pluralStringResource(
                        R.plurals.social_info_inventory_loaded_only,
                        visible.unloadedFolderCount,
                        visible.unloadedFolderCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = {
                        val nextFolder = if (current !in inv.loaded) {
                            current
                        } else {
                            inv.folders.keys.firstOrNull { it !in inv.loaded } ?: current
                        }
                        triggerManualRefresh(nextFolder)
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_unloaded_refresh"),
                ) {
                    Text(stringResource(R.string.commerce_linden_payment_modal_refresh))
                }
            }
        }
        InventoryUnpackStatusBanner(host = host)
        val wearableCountInFolder = remember(inv, items, visible.isGlobalSearch, visible.isRecentView) {
            if (visible.isGlobalSearch || visible.isRecentView) 0
            else items.count { InventoryActionLogic.isWearableOrAttachable(inv, it) }
        }
        if (wearableCountInFolder > 0 && !isInTrashSubtree) {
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
                    text = stringResource(R.string.social_info_outfit_items_in_folder),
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
                ThemedButton(onClick = { outfitNotice = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.social_info_dismiss)) }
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
                    ThemedButton(
                        onClick = { inventoryLoadAttempt++ },
                        modifier = Modifier.align(Alignment.End).testTag("inventory_retry_load"),
                        variant = ThemedButtonVariant.TEXT,
                    ) { Text(stringResource(R.string.action_retry)) }
                }
            }
        }
        if (folders.isEmpty() && items.isEmpty() && !loading && error == null) {
            val q = filterQuery.trim()
            val emptyMessage = when {
                q.isNotEmpty() -> "No loaded folders or items match \"$q\"."
                visible.isRecentView -> "No loaded items found in the ${recentWindow.label} window."
                selectedAssetTypes.isNotEmpty() -> "No items in this folder match the selected type filter."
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
                        if (visible.isGlobalSearch) {
                            path = inv.navigationPathTo(f.id)
                            clearSearchAndFilters()
                        } else {
                            path = path + f.id
                        }
                    },
                    onOpenActions = { activeSheetTarget = InventoryTarget.Folder(f) },
                )
            }
            items(items, key = { "item_${it.id}" }) { i ->
                val targetId = inv.linkTargetId(i)
                ItemRow(
                    item = i,
                    inv = inv,
                    showLocation = visible.isGlobalSearch || visible.isRecentView,
                    relativeAge = if (visible.isRecentView) {
                        InventoryActionLogic.formatRelativeAge(i.creationDate, nowEpochSec)
                    } else {
                        null
                    },
                    wornWearable = wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == i.id || it.itemId == targetId },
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
                editingNotecardReloadNonce = 0
                editingNotecardError = null
                editingNotecardItem = item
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
            onRezItem = { item ->
                activeSheetTarget = null
                host.session.rezInventoryItem(item)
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
            onGiveToResident = { item ->
                activeSheetTarget = null
                givingItem = item
            },
            onCreateLink = { item ->
                activeSheetTarget = null
                linkSearchQuery = ""
                linkingTarget = item
            },
            onRestoreFromTrash = { t ->
                activeSheetTarget = null
                runMutation("restore from Trash") {
                    val destId = when (t) {
                        is InventoryTarget.Folder -> host.session.restoreFolderFromTrashAsync(t.folder.id)
                        is InventoryTarget.Item -> host.session.restoreFromTrashAsync(t.item.id)
                    }
                    val destLabel = host.session.inventory.value.folders[destId]?.name?.ifBlank { "My Inventory" } ?: "My Inventory"
                    outfitNotice = "Restored \"${t.name}\" to $destLabel."
                }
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

    // Give Item to Resident Picker Dialog
    givingItem?.let { item ->
        GiveInventoryItemDialog(
            item = item,
            host = host,
            onDismiss = { givingItem = null },
            onConfirmGive = { recipientId, recipientName ->
                givingItem = null
                runMutation("give item") {
                    host.session.giveInventoryItem(item, recipientId)
                    outfitNotice = if (item.canCopy) {
                        "Sent \"${item.name}\" to $recipientName."
                    } else {
                        "Gave \"${item.name}\" to $recipientName and removed it from inventory."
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
            title = { Text(stringResource(R.string.social_info_new_folder)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.social_info_inside_folder, parentName),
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
            },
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
        )
    }

    // Rename Folder or Item Dialog
    renamingTarget?.let { target ->
        val isFolder = target is InventoryTarget.Folder
        AlertDialog(
            onDismissRequest = { renamingTarget = null },
            title = { Text(if (isFolder) "Rename Folder" else "Rename Item") },
            text = {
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
            },
            confirmButton = {
                ThemedButton(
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
                ) { Text(stringResource(R.string.social_info_save)) }
            },
            dismissButton = {
                ThemedButton(onClick = { renamingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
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
            title = { Text(stringResource(R.string.social_info_move_named, target.name)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedTextField(
                        value = moveSearchQuery,
                        onValueChange = { moveSearchQuery = it },
                        label = { Text(stringResource(R.string.social_info_filter_destination_folders)) },
                        placeholder = { Text(stringResource(R.string.social_info_filter_destination_folders_2)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = stringResource(R.string.social_info_no_matching_destination_folders),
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
                ThemedButton(onClick = { movingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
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
            title = { Text(stringResource(R.string.social_info_copy_named, item.name)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedTextField(
                        value = copySearchQuery,
                        onValueChange = { copySearchQuery = it },
                        label = { Text(stringResource(R.string.social_info_filter_destination_folders)) },
                        placeholder = { Text(stringResource(R.string.social_info_filter_destination_folders_2)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_copy_folder_filter"),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = stringResource(R.string.social_info_no_matching_destination_folders),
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
                ThemedButton(onClick = { copyingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    // Create Link Destination Picker Dialog
    linkingTarget?.let { item ->
        val destinations = remember(inv, linkSearchQuery) {
            val q = linkSearchQuery.trim()
            inv.eligibleMoveTargets(movingFolderId = null).filter { dest ->
                q.isEmpty() ||
                    dest.name.contains(q, ignoreCase = true) ||
                    inv.folderBreadcrumb(dest.id).contains(q, ignoreCase = true)
            }
        }
        AlertDialog(
            onDismissRequest = { linkingTarget = null },
            title = { Text(stringResource(R.string.social_info_create_link_for, item.name)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedTextField(
                        value = linkSearchQuery,
                        onValueChange = { linkSearchQuery = it },
                        label = { Text(stringResource(R.string.social_info_filter_destination_folders)) },
                        placeholder = { Text(stringResource(R.string.social_info_filter_destination_folders_2)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("inventory_link_folder_filter"),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = stringResource(R.string.social_info_no_matching_destination_folders),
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
                                        linkingTarget = null
                                        val destLabel = dest.name.ifBlank { "My Inventory" }
                                        runMutation("create link") {
                                            host.session.createInventoryLinkAsync(item.id, dest.id)
                                            outfitNotice = "Created link to \"${item.name}\" in $destLabel."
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
                ThemedButton(onClick = { linkingTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    // Permanent Deletion Confirmation Dialog
    confirmPermanentDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = null },
            title = { Text(stringResource(R.string.social_info_delete_permanently)) },
            text = {
                Text(stringResource(R.string.social_info_permanently_delete_named, target.name))
            },
            confirmButton = {
                ThemedButton(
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
                ) { Text(stringResource(R.string.social_info_delete_permanently_2)) }
            },
            dismissButton = {
                ThemedButton(onClick = { confirmPermanentDelete = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    // Empty Trash Confirmation Dialog
    if (confirmEmptyTrash && trashId != null) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text(stringResource(R.string.social_info_empty_trash)) },
            text = { Text(stringResource(R.string.social_info_permanently_delete_all_folders_and)) },
            confirmButton = {
                ThemedButton(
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
                ) { Text(stringResource(R.string.social_info_empty_trash_2)) }
            },
            dismissButton = {
                ThemedButton(onClick = { confirmEmptyTrash = false }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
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
            title = { Text(stringResource(R.string.social_info_teleport_to_landmark)) },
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
                            text = stringResource(R.string.social_info_landmark_no_destination_asset),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.social_info_landmark_confirm_teleport),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        confirmLandmarkTeleport = null
                        if (assetId != null) {
                            host.session.teleportToLandmark(assetId, landmark.name)
                        }
                    },
                    enabled = assetId != null,
                ) { Text(stringResource(R.string.commerce_grid_search_teleport)) }
            },
            dismissButton = {
                ThemedButton(onClick = { confirmLandmarkTeleport = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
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
                    ThemedButton(onClick = { notecardReloadNonce++ }) {
                        Text(stringResource(R.string.action_retry))
                    }
                } else if (!notecardLoading) {
                    ThemedButton(
                        onClick = {
                            val currentBody = notecardBody.orEmpty()
                            readingNotecard = null
                            notecardEditorMode = NotecardEditMode.Edit(notecard, currentBody)
                        },
                        modifier = Modifier.testTag("inventory_notecard_edit_button"),
                    ) {
                        Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.social_info_edit))
                    }
                }
            },
            dismissButton = {
                ThemedButton(onClick = { readingNotecard = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.commerce_inventory_shopping_too_close)) }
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

    // Inventory LSL Script Editor Modal (compiles via UpdateScriptAgent)
    editingScript?.let { scriptItem ->
        LslScriptEditorDialog(
            host = host,
            inventoryItem = scriptItem,
            onDismiss = { editingScript = null },
        )
    }

    // Loading / Error gate before opening NotecardEditorDialog for existing notecards
    editingNotecardItem?.let { card ->
        AlertDialog(
            onDismissRequest = {
                editingNotecardItem = null
                editingNotecardError = null
            },
            modifier = Modifier.testTag("inventory_notecard_edit_load_modal"),
            icon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
            title = {
                Text(
                    text = card.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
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
                                    .padding(vertical = 24.dp),
                                layout = LinkpointLoadingLayout.Block,
                                label = "Loading notecard…",
                            )
                        }
                        editingNotecardError != null -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { liveRegion = LiveRegionMode.Polite }
                                    .testTag("inventory_notecard_edit_load_error"),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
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
            },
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
    relativeAge: String? = null,
    wornWearable: WornWearable? = null,
    onPrimaryTap: () -> Unit,
    onOpenActions: () -> Unit,
) {
    val subtitle = remember(item, inv, showLocation, relativeAge, wornWearable) {
        if (wornWearable != null) {
            buildString {
                append("Worn · ${wornWearable.wearableType.label} layer")
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
                if (relativeAge != null) {
                    append(" · ")
                    append(relativeAge)
                }
            }
        } else {
            buildString {
                append(InventoryActionLogic.assetTypeLabel(inv, item))
                inv.resolveWearableType(item)?.let { wt ->
                    append(" · ")
                    append(wt.label)
                }
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
                if (relativeAge != null) {
                    append(" · ")
                    append(relativeAge)
                }
                if (item.description.isNotBlank()) {
                    append(" · ")
                    append(item.description)
                }
            }
        }
    }
    val leadingIcon = when (inv.effectiveAssetType(item)) {
        InventoryActionLogic.ASSET_LANDMARK -> Icons.Filled.Place
        InventoryActionLogic.ASSET_NOTECARD -> Icons.Filled.Description
        InventoryActionLogic.ASSET_TEXTURE -> Icons.Filled.Image
        InventoryActionLogic.ASSET_ANIMATION -> Icons.Filled.Animation
        InventoryActionLogic.ASSET_CLOTHING,
        InventoryActionLogic.ASSET_BODY_PART -> Icons.Filled.Checkroom
        InventoryActionLogic.ASSET_LINK_FOLDER -> Icons.Filled.Folder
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
    onRezItem: (InventoryItem) -> Unit,
    onAddAnimationToAo: (InventoryItem) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onCopy: (InventoryItem) -> Unit,
    onGiveToResident: (InventoryItem) -> Unit,
    onCreateLink: (InventoryItem) -> Unit,
    onRestoreFromTrash: (InventoryTarget) -> Unit,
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
                        val wt = inv.resolveWearableType(target.item)
                        val typeLabel = InventoryActionLogic.assetTypeLabel(inv, target.item)
                        if (wt != null) {
                            "$typeLabel · ${wt.label} · ${inv.folderBreadcrumb(target.item.parentId)}"
                        } else {
                            "$typeLabel · ${inv.folderBreadcrumb(target.item.parentId)}"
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
                    val targetId = inv.linkTargetId(t.item)
                    wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == t.item.id || it.itemId == targetId }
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
                                text = stringResource(R.string.social_info_currently_worn_on_layer, wornHeaderEntry.wearableType.label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Folder shopping & authoring actions
            if (target is InventoryTarget.Folder && caps.canCreateSubfolder) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_wear_add_outfit_items)) },
                    supportingContent = { Text(stringResource(R.string.social_info_attach_wear_clothing_body_parts)) },
                    leadingContent = { Icon(Icons.Filled.Checkroom, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onWearFolderOutfit(target.folder) }
                        .testTag("inventory_sheet_wear_folder"),
                )
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_new_notecard_here)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onNewNotecard(target.folder.id) }
                        .testTag("inventory_sheet_new_notecard"),
                )
            }

            // Primary / type-specific item actions
            if (target is InventoryTarget.Item) {
                val item = target.item
                val resolved = inv.resolveItem(item)
                val effType = inv.effectiveAssetType(item)
                val targetId = inv.linkTargetId(item)
                when (effType) {
                    InventoryActionLogic.ASSET_TEXTURE -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_preview_texture)) },
                            leadingContent = { Icon(Icons.Filled.Image, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onPreviewTexture(resolved) }
                                .testTag("inventory_sheet_preview_texture"),
                        )
                    }
                    InventoryActionLogic.ASSET_LANDMARK -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_teleport_to_landmark_2)) },
                            leadingContent = { Icon(Icons.Filled.Place, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) { onPrimaryLandmarkTeleport(resolved) },
                        )
                    }
                    InventoryActionLogic.ASSET_NOTECARD -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_read_notecard)) },
                            leadingContent = { Icon(Icons.Filled.Description, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) { onPrimaryReadNotecard(resolved) },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_edit_notecard)) },
                            leadingContent = { Icon(Icons.Filled.EditNote, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onEditNotecard(resolved) }
                                .testTag("inventory_sheet_edit_notecard"),
                        )
                    }
                    InventoryActionLogic.ASSET_OBJECT,
                    InventoryActionLogic.ASSET_MESH -> {
                        SafeListItem(
                            headlineContent = {
                                Text(
                                    text = stringResource(R.string.world_inventory_rez_in_world),
                                    modifier = Modifier.testTag("inventory_sheet_rez_in_world"),
                                )
                            },
                            supportingContent = { Text(stringResource(R.string.world_inventory_rez_in_world_desc)) },
                            leadingContent = { Icon(Icons.Filled.AddBox, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onRezItem(item) }
                                .testTag("inventory_sheet_rez_item"),
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_wear_attach)) },
                            leadingContent = { Icon(Icons.Filled.Checkroom, contentDescription = null) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.attachInventoryItem(item)
                            },
                        )
                        Text(
                            text = stringResource(R.string.social_info_attach_to_slot),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((slotId, slotName) in AttachmentPoints.ALL) {
                                ThemedChip(
                                    selected = false,
                                    onClick = {
                                        onDismiss()
                                        host.session.attachInventoryItem(item, slotId)
                                    },
                                    label = { Text(slotName) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("inventory_sheet_attach_slot_$slotId"),
                                )
                            }
                        }
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_detach)) },
                            leadingContent = { Icon(Icons.Filled.RemoveCircleOutline, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                    host.session.detachInventoryItem(targetId, pointName)
                                }
                                .testTag("inventory_sheet_detach_item"),
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_unpack_box_rez_copy_contents)) },
                            supportingContent = { Text(stringResource(R.string.social_info_rezzes_box_copies_contents_into)) },
                            leadingContent = { Icon(Icons.Filled.Unarchive, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onUnpackBox(resolved) }
                                .testTag("inventory_sheet_unpack_box"),
                        )
                    }
                    InventoryActionLogic.ASSET_CLOTHING,
                    InventoryActionLogic.ASSET_BODY_PART -> {
                        val wt = inv.resolveWearableType(item)
                        val wornEntry = wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == item.id || it.itemId == targetId }
                        SafeListItem(
                            headlineContent = {
                                Text(if (wt != null) "Wear (Replace ${wt.label})" else "Wear")
                            },
                            supportingContent = wt?.let { slot ->
                                { Text(stringResource(R.string.social_info_updates_wearable_layer_outfit, slot.label)) }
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
                                    host.session.wearItem(item, replace = true)
                                }
                                .testTag("inventory_sheet_wear_item"),
                        )
                        if (wt != null && wt.isStackable) {
                            SafeListItem(
                                headlineContent = { Text(stringResource(R.string.social_info_add_layer)) },
                                supportingContent = { Text(stringResource(R.string.social_info_wear_on_top_of_layers, wt.label)) },
                                leadingContent = { Icon(Icons.Filled.Layers, contentDescription = null) },
                                modifier = Modifier
                                    .clickable(role = Role.Button) {
                                        onDismiss()
                                        host.session.wearItem(item, replace = false)
                                    }
                                    .testTag("inventory_sheet_add_layer"),
                            )
                        }
                        if (wornEntry != null) {
                            val isMandatory = wornEntry.isMandatoryBodyPart
                            SafeListItem(
                                headlineContent = { Text(stringResource(R.string.social_info_take_off)) },
                                supportingContent = if (isMandatory) {
                                    { Text(stringResource(R.string.social_info_required_body_part_cannot_be)) }
                                } else {
                                    { Text(stringResource(R.string.social_info_remove_from_layer, wornEntry.wearableType.label)) }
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
                                        host.session.takeOffWearableItem(wornEntry.itemId)
                                    }
                                    .testTag("inventory_sheet_takeoff_item"),
                            )
                        }
                    }
                    InventoryActionLogic.ASSET_ANIMATION -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_add_to_client_side_ao)) },
                            supportingContent = { Text(stringResource(R.string.social_info_assign_to_stand_walk_run)) },
                            leadingContent = { Icon(Icons.Filled.Animation, contentDescription = null) },
                            modifier = Modifier
                                .clickable(role = Role.Button) { onAddAnimationToAo(resolved) }
                                .testTag("inventory_sheet_add_to_ao"),
                        )
                    }
                    InventoryActionLogic.ASSET_GESTURE -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_play_gesture)) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.playGestureItem(resolved)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(R.string.social_info_activate_gesture)) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                onDismiss()
                                host.session.activateGesture(resolved)
                            },
                        )
                    }
                }
            }

            if (caps.canGive && target is InventoryTarget.Item) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .defaultMinSize(minHeight = 56.dp)
                        .clickable(role = Role.Button) { onGiveToResident(target.item) }
                        .testTag("inventory_sheet_give_to_resident"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CardGiftcard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.social_info_give_to_resident),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(
                                    if (caps.isNoCopy) {
                                        R.string.social_info_give_to_resident_nocopy_subtitle
                                    } else {
                                        R.string.social_info_give_to_resident_subtitle
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (caps.canCopy && target is InventoryTarget.Item) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_copy_to_folder)) },
                    leadingContent = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onCopy(target.item) }
                        .testTag("inventory_sheet_copy_item"),
                )
            }

            if (caps.canCreateLink && target is InventoryTarget.Item) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_create_link)) },
                    leadingContent = { Icon(Icons.Filled.Link, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onCreateLink(target.item) }
                        .testTag("inventory_sheet_create_link"),
                )
            }

            if (caps.canRestoreFromTrash) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_restore_from_trash)) },
                    leadingContent = { Icon(Icons.Filled.RestoreFromTrash, contentDescription = null) },
                    modifier = Modifier
                        .clickable(role = Role.Button) { onRestoreFromTrash(target) }
                        .testTag("inventory_sheet_restore_from_trash"),
                )
            }

            if (caps.canCreateSubfolder) {
                val parentForNew = when (target) {
                    is InventoryTarget.Folder -> target.folder.id
                    is InventoryTarget.Item -> target.item.parentId
                }
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_new_folder)) },
                    leadingContent = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onCreateSubfolder(parentForNew) },
                )
            }

            if (caps.canRename) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_rename)) },
                    leadingContent = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onRename(target) },
                )
            }

            if (caps.canMove) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_move_to_folder)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onMove(target) },
                )
            }

            if (caps.canMoveToTrash) {
                SafeListItem(
                    headlineContent = { Text(stringResource(R.string.social_info_move_to_trash), color = MaterialTheme.colorScheme.error) },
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
                        Text(stringResource(R.string.social_info_delete_permanently_3), color = MaterialTheme.colorScheme.error)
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
                        Text(stringResource(R.string.social_info_empty_trash_3), color = MaterialTheme.colorScheme.error)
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
                    text = stringResource(R.string.social_info_protected_system_folders),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun GiveInventoryItemDialog(
    item: InventoryItem,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onConfirmGive: (UUID, String) -> Unit,
) {
    val nearbyAvatars by host.session.nearby.collectAsState()
    val friends by host.session.friends.collectAsState()
    val knownNames by host.session.knownNames.collectAsState()
    val gridSearch by host.session.gridSearch.collectAsState()
    var query by remember { mutableStateOf("") }
    var uuidFallback by remember { mutableStateOf("") }
    var selectedRecipient by remember { mutableStateOf<ResidentSuggestion?>(null) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            delay(250)
            host.session.searchPeople(trimmed)
        }
    }

    val suggestions = remember(query, gridSearch.people, nearbyAvatars, friends, knownNames, host.session.selfId) {
        buildResidentSuggestions(
            query = query,
            directoryPeople = gridSearch.people,
            nearbyAvatars = nearbyAvatars,
            friends = friends,
            knownNames = knownNames,
            selfId = host.session.selfId,
        ).take(8)
    }

    val parsedFallback = remember(uuidFallback, query, host.session.selfId) {
        val candidate = parseFallbackUuid(uuidFallback) ?: parseFallbackUuid(query)
        candidate?.takeIf { it != host.session.selfId }
    }
    val resolvedRecipientId: UUID? = selectedRecipient?.agentId ?: parsedFallback
    val resolvedRecipientName: String = selectedRecipient?.name
        ?: parsedFallback?.let { knownNames[it] ?: it.toString().take(8) }
        ?: ""
    val isNoCopy = !item.canCopy

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.social_info_give_dialog_title, item.name)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isNoCopy) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inventory_give_nocopy_warning"),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = stringResource(R.string.social_info_give_nocopy_warning),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                ThemedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (selectedRecipient != null && !selectedRecipient!!.name.contains(it.trim(), ignoreCase = true)) {
                            selectedRecipient = null
                        }
                    },
                    label = { Text(stringResource(R.string.social_info_give_search_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("inventory_give_search_input"),
                )
                if (suggestions.isEmpty()) {
                    Text(
                        text = stringResource(
                            if (query.isBlank()) {
                                R.string.social_info_give_no_suggestions
                            } else {
                                R.string.social_info_give_no_matches
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                    ) {
                        items(suggestions, key = { it.agentId }) { suggestion ->
                            val isSelected = selectedRecipient?.agentId == suggestion.agentId
                            SafeListItem(
                                headlineContent = { Text(suggestion.name) },
                                supportingContent = { Text(suggestion.source) },
                                leadingContent = {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Filled.Check else Icons.Filled.Person,
                                        contentDescription = null,
                                        tint = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(role = Role.Button) {
                                        selectedRecipient = suggestion
                                        uuidFallback = ""
                                    }
                                    .testTag("inventory_give_suggestion_${suggestion.agentId}"),
                            )
                        }
                    }
                }
                ThemedTextField(
                    value = uuidFallback,
                    onValueChange = {
                        uuidFallback = it
                        if (it.isNotBlank()) selectedRecipient = null
                    },
                    label = { Text(stringResource(R.string.social_info_give_uuid_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("inventory_give_uuid_fallback"),
                )
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val targetId = resolvedRecipientId ?: return@ThemedButton
                    onConfirmGive(targetId, resolvedRecipientName.ifBlank { targetId.toString().take(8) })
                },
                enabled = resolvedRecipientId != null,
                colors = if (isNoCopy) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    null
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_give_confirm"),
            ) {
                Text(
                    stringResource(
                        if (isNoCopy) {
                            R.string.social_info_give_confirm_nocopy
                        } else {
                            R.string.social_info_give_confirm_send
                        },
                    ),
                )
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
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
            host.session.markGroupNoticesRead(current.id)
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
                                checked = isActive,
                                onClick = {
                                    host.session.activateGroup(if (isActive) null else current.id)
                                },
                                modifier = Modifier.testTag("group_activate_tag"),
                            )
                            ThemedHudChip(
                                label = "Group Chat",
                                icon = Icons.AutoMirrored.Filled.Chat,
                                checked = current.id in activeSessions,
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
                                Text(stringResource(R.string.social_info_from_sender, msg.fromName), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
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
                            stringResource(R.string.social_info_no_archived_notices_returned_by),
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
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable(role = Role.Button) { host.session.requestGroupNoticeBody(n.noticeId) },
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
                                        stringResource(R.string.social_info_by_sender, n.fromName) +
                                            if (n.hasAttachment) stringResource(R.string.social_info_has_attachment_suffix) else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                Text(stringResource(R.string.social_info_read), style = MaterialTheme.typography.labelMedium, color = cs.primary)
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
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(role = Role.Button) { selectedGroup = g }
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
                                checked = isTagActive,
                                onClick = { host.session.activateGroup(if (isTagActive) null else g.id) },
                            )
                            ThemedButton(
                                onClick = { host.groupTarget.value = g.id to g.name },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("group_open_chat_${g.id}"),
                                variant = ThemedButtonVariant.TONAL,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.social_info_chat))
                            }
                        }
                    }
                }
            }

            item(key = "notices_section_header") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.social_info_group_notices_count, liveNotices.size),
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
                            ThemedChip(
                                selected = selectedGroupFilter == null,
                                onClick = { selectedGroupFilter = null },
                                label = { Text(stringResource(R.string.social_info_all)) },
                            )
                            groups.forEach { g ->
                                val count = liveNotices.count { it.groupId == g.id }
                                if (count > 0 || selectedGroupFilter == g.id) {
                                    ThemedChip(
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
                        stringResource(R.string.social_info_no_group_notices_received_during),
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
            title = { Text(stringResource(R.string.social_info_leave_group, grp.name)) },
            text = { Text(stringResource(R.string.social_info_you_will_forfeit_your_group)) },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.session.leaveGroup(grp.id)
                        confirmLeave = null
                        selectedGroup = null
                    },
                ) { Text(stringResource(R.string.social_chat_leave)) }
            },
            dismissButton = {
                ThemedButton(onClick = { confirmLeave = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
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
                val sourceLabel = notice.groupName.ifBlank { notice.senderName }.ifBlank { "Group Notice" }
                LinkifiedMessageText(
                    messageId = notice.id,
                    rawText = notice.body,
                    onLinkClick = { uri -> host.handleViewerUri(uri, sourceLabel = sourceLabel) },
                    style = MaterialTheme.typography.bodyMedium,
                    resolveAgentName = { host.session.knownName(it) },
                    resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
                )
            }

            if (notice.hasAttachment) {
                Surface(
                    shape = MaterialTheme.shapes.small,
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
                                    stringResource(R.string.social_info_saved_to_inventory),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                NoticeAttachmentState.DECLINED -> Text(
                                    stringResource(R.string.social_info_declined),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                NoticeAttachmentState.AVAILABLE -> Unit
                            }
                        }
                        if (notice.attachmentState == NoticeAttachmentState.AVAILABLE) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ThemedButton(
                                    onClick = { host.session.acceptGroupNoticeAttachment(notice) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_accept_attachment_${notice.id}"),
                                ) {
                                    Text(stringResource(R.string.social_info_save_attachment))
                                }
                                ThemedButton(
                                    onClick = { host.session.declineGroupNoticeAttachment(notice) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("notice_decline_attachment_${notice.id}"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(R.string.social_info_decline))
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
                    ThemedButton(
                        onClick = onExportIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.social_info_add_event_ics))
                    }
                } else {
                    ThemedButton(
                        onClick = onExportIcs,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notice_export_ics_${notice.id}"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.social_info_export_ics))
                    }
                }
            }
        }
    }
}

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
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val first = offers.firstOrNull() ?: return
    // RLVa @shownames=n masks sender names; @tplure=n blocks accepting teleport lures.
    val showNames = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowNames()
    }
    val lureBlocked = remember(rlvaEnabled, rlvaRestrictions, first) {
        rlvaEnabled && first is PendingOffer.Lure &&
            !host.session.rlva.canAcceptTeleportLure(first.fromAgentId)
    }
    fun senderDisplayName(name: String): String =
        if (showNames) name.ifBlank { "—" } else "—"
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
                            shape = MaterialTheme.shapes.extraSmall,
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
                        text = stringResource(R.string.social_info_offer_position, offers.size),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            when (first) {
                is PendingOffer.InventoryOffer -> {
                    val senderLabel = senderDisplayName(first.fromName) + if (first.isTaskOffer) " (scripted object)" else ""
                    Text(
                        text = stringResource(R.string.social_info_from_sender_label, senderLabel),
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
                        text = stringResource(R.string.social_info_invited_by, senderDisplayName(first.fromName)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val paid = first.membershipFee > 0
                    Surface(
                        shape = MaterialTheme.shapes.small,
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
                        text = "${senderDisplayName(first.fromName)}: $what" +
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

            if (lureBlocked) {
                val lureBlockedNote = "Teleport lures are blocked by an active RLVa restriction (@tplure)."
                Text(
                    text = lureBlockedNote,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("offer_lure_rlva_blocked").linkpointPoliteStatus(),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = {
                        if (lureBlocked) return@ThemedButton
                        host.session.acceptOffer(first)
                    },
                    enabled = !lureBlocked,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_accept_button"),
                ) {
                    Text(acceptLabel)
                }
                ThemedButton(
                    onClick = { host.session.declineOffer(first) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offer_decline_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.social_info_decline))
                }
                if (blockableSenderId != null) {
                    ThemedButton(
                        onClick = {
                            val blockType = offerBlockMuteType(first)
                            host.session.declineOffer(first)
                            host.session.muteEntity(
                                blockableSenderId,
                                if (showNames) first.fromName else "",
                                muteType = blockType,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offer_block_button"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(R.string.chat_action_block), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

internal fun offerBlockMuteType(offer: PendingOffer): MuteType = when {
    offer is PendingOffer.InventoryOffer && offer.isTaskOffer ->
        if (offer.fromGroup) MuteType.GROUP else MuteType.AGENT
    offer is PendingOffer.GroupInvitation -> MuteType.GROUP
    else -> MuteType.AGENT
}
