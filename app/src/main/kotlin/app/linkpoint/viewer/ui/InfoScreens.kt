package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    val uiScope = rememberCoroutineScope()
    var path by remember { mutableStateOf<List<UUID>>(emptyList()) }
    var filterQuery by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var mutationBusy by remember { mutableStateOf(false) }

    // Organization & item action dialogs / sheets
    var activeSheetTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var createFolderParentId by remember { mutableStateOf<UUID?>(null) }
    var newFolderName by remember { mutableStateOf("") }
    var renamingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var renameText by remember { mutableStateOf("") }
    var movingTarget by remember { mutableStateOf<InventoryTarget?>(null) }
    var moveSearchQuery by remember { mutableStateOf("") }
    var confirmPermanentDelete by remember { mutableStateOf<InventoryTarget?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }

    // Primary tap modals: Landmark teleport confirmation & Notecard UTF-8 reader
    var confirmLandmarkTeleport by remember { mutableStateOf<InventoryItem?>(null) }
    var readingNotecard by remember { mutableStateOf<InventoryItem?>(null) }
    var notecardBody by remember { mutableStateOf<String?>(null) }
    var notecardLoading by remember { mutableStateOf(false) }
    var notecardError by remember { mutableStateOf<String?>(null) }
    var notecardReloadNonce by remember { mutableIntStateOf(0) }

    val root = inv.rootId
    BackHandler(enabled = path.isNotEmpty()) { path = path.dropLast(1) }
    if (root == null) { Empty("The grid sent no inventory."); return }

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
    LaunchedEffect(current) {
        if (current in inv.loaded) return@LaunchedEffect
        loading = true; error = null
        try { host.session.fetchInventoryFolder(current) } catch (e: Exception) { error = e.message ?: defaultLoadError }
        loading = false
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

    val visible = remember(inv, current, filterQuery) {
        InventoryActionLogic.resolveVisibleEntries(inv, current, filterQuery)
    }
    val folders = visible.folders
    val items = visible.items
    val totalCount = folders.size + items.size
    val isLoaded = (visible.isGlobalSearch || current in inv.loaded) && !loading && error == null

    fun handlePrimaryItemTap(item: InventoryItem) {
        when (InventoryActionLogic.primaryTapDecision(item)) {
            InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> confirmLandmarkTeleport = item
            InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> {
                notecardReloadNonce = 0
                readingNotecard = item
            }
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> activeSheetTarget = InventoryTarget.Item(item)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty() && !visible.isGlobalSearch) {
                IconButton({ path = path.dropLast(1) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up")
                }
            }
            Text(
                text = if (visible.isGlobalSearch) "Search Results" else (currentFolder?.name ?: "Inventory"),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            if (loading || mutationBusy) {
                LinkpointLoadingState(
                    modifier = Modifier.padding(end = 8.dp),
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = stringResource(R.string.loading_folder_contents),
                )
            } else if (isLoaded) {
                val countAnnouncement = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
                Text(
                    text = countAnnouncement,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = countAnnouncement
                        },
                )
            }
            if (isTrash && !visible.isGlobalSearch) {
                IconButton(
                    onClick = { confirmEmptyTrash = true },
                    modifier = Modifier.testTag("inventory_empty_trash"),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Empty Trash")
                }
            } else if (!isTrash) {
                IconButton(
                    onClick = {
                        newFolderName = ""
                        createFolderParentId = current
                    },
                    modifier = Modifier.testTag("inventory_new_folder"),
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = "New Folder")
                }
            }
        }
        OutlinedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            placeholder = { Text("Search loaded folders & items…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (filterQuery.isNotEmpty()) {
                    IconButton(onClick = { filterQuery = "" }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .testTag("inventory_search_input"),
        )
        error?.let { errText ->
            Text(
                text = errText,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (folders.isEmpty() && items.isEmpty() && !loading && error == null) {
            val q = filterQuery.trim()
            Empty(if (q.isNotEmpty()) "No loaded folders or items match \"$q\"." else stringResource(R.string.inventory_folder_empty))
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
                        modifier = Modifier.fillMaxWidth().testTag("inventory_new_folder_name_input"),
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
                    modifier = Modifier.fillMaxWidth().testTag("inventory_rename_input"),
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
                        placeholder = { Text("Filter destination folders…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (destinations.isEmpty()) {
                        Text(
                            text = "No matching destination folders.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(destinations, key = { it.id }) { dest ->
                                val isCurrentParent = dest.id == currentParentId
                                ListItem(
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
                                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = null) },
                                    modifier = if (isCurrentParent) {
                                        Modifier.fillMaxWidth()
                                    } else {
                                        Modifier.fillMaxWidth().clickable {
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

    // Notecard UTF-8 Reader Modal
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
                            SelectionContainer {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                ) {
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
                }
            },
            dismissButton = {
                TextButton(onClick = { readingNotecard = null }) { Text("Close") }
            },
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
    ListItem(
        headlineContent = { Text(folder.name) },
        supportingContent = if (parentPath != null) {
            { Text(parentPath, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        leadingContent = { Icon(Icons.Filled.Folder, contentDescription = null) },
        trailingContent = {
            IconButton(onClick = onOpenActions) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Folder actions")
            }
        },
        modifier = Modifier
            .combinedClickable(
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
    onPrimaryTap: () -> Unit,
    onOpenActions: () -> Unit,
) {
    val subtitle = remember(item, inv, showLocation) {
        buildString {
            append(InventoryActionLogic.assetTypeLabel(item.assetType))
            if (showLocation) {
                append(" · ")
                append(inv.folderBreadcrumb(item.parentId))
            }
            if (item.description.isNotBlank()) {
                append(" · ")
                append(item.description)
            }
        }
    }
    val leadingIcon = when (item.assetType) {
        InventoryActionLogic.ASSET_LANDMARK -> Icons.Filled.Place
        InventoryActionLogic.ASSET_NOTECARD -> Icons.Filled.Description
        else -> null
    }
    ListItem(
        headlineContent = { Text(item.name) },
        supportingContent = {
            Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        leadingContent = if (leadingIcon != null) {
            { Icon(leadingIcon, contentDescription = null) }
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
    onCreateSubfolder: (UUID) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
) {
    val caps = remember(inv, target) { InventoryActionLogic.capabilitiesFor(inv, target) }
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
                        "${InventoryActionLogic.assetTypeLabel(target.item.assetType)} · ${inv.folderBreadcrumb(target.item.parentId)}"
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Primary / type-specific item actions (excluding out-of-scope rezzing and script editing)
            if (target is InventoryTarget.Item) {
                val item = target.item
                when (item.assetType) {
                    InventoryActionLogic.ASSET_LANDMARK -> {
                        ListItem(
                            headlineContent = { Text("Teleport to Landmark…") },
                            leadingContent = { Icon(Icons.Filled.Place, contentDescription = null) },
                            modifier = Modifier.clickable { onPrimaryLandmarkTeleport(item) },
                        )
                    }
                    InventoryActionLogic.ASSET_NOTECARD -> {
                        ListItem(
                            headlineContent = { Text("Read Notecard") },
                            leadingContent = { Icon(Icons.Filled.Description, contentDescription = null) },
                            modifier = Modifier.clickable { onPrimaryReadNotecard(item) },
                        )
                    }
                    InventoryActionLogic.ASSET_OBJECT,
                    InventoryActionLogic.ASSET_CLOTHING,
                    InventoryActionLogic.ASSET_BODY_PART -> {
                        ListItem(
                            headlineContent = {
                                Text(if (item.assetType == InventoryActionLogic.ASSET_OBJECT) "Wear / Attach" else "Wear")
                            },
                            modifier = Modifier.clickable {
                                onDismiss()
                                host.session.attachInventoryItem(item)
                            },
                        )
                    }
                    InventoryActionLogic.ASSET_GESTURE -> {
                        ListItem(
                            headlineContent = { Text("Play Gesture") },
                            modifier = Modifier.clickable {
                                onDismiss()
                                host.session.playGestureItem(item)
                            },
                        )
                        ListItem(
                            headlineContent = { Text("Activate Gesture") },
                            modifier = Modifier.clickable {
                                onDismiss()
                                host.session.activateGesture(item)
                            },
                        )
                    }
                }
            }

            if (caps.canCreateSubfolder) {
                val parentForNew = when (target) {
                    is InventoryTarget.Folder -> target.folder.id
                    is InventoryTarget.Item -> target.item.parentId
                }
                ListItem(
                    headlineContent = { Text("New Folder") },
                    leadingContent = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                    modifier = Modifier.clickable { onCreateSubfolder(parentForNew) },
                )
            }

            if (caps.canRename) {
                ListItem(
                    headlineContent = { Text("Rename") },
                    leadingContent = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    modifier = Modifier.clickable { onRename(target) },
                )
            }

            if (caps.canMove) {
                ListItem(
                    headlineContent = { Text("Move to Folder…") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                    modifier = Modifier.clickable { onMove(target) },
                )
            }

            if (caps.canMoveToTrash) {
                ListItem(
                    headlineContent = { Text("Move to Trash") },
                    leadingContent = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                    modifier = Modifier.clickable { onMoveToTrash(target) },
                )
            }

            if (caps.canDeletePermanentlyWithConfirm) {
                ListItem(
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
                    modifier = Modifier.clickable { onDeletePermanentlyRequest(target) },
                )
            }

            if (caps.canEmptyTrashWithConfirm) {
                ListItem(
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
                    modifier = Modifier.clickable { onEmptyTrashRequest() },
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

@Composable
fun GroupsScreen(host: ViewerHost) {
    val groups by host.session.groups.collectAsState()
    if (groups.isEmpty()) { Empty("The grid has not sent your groups (yet)."); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(groups, key = { it.id }) { g ->
            ListItem(headlineContent = { Text(g.name) }, supportingContent = { Text(if (g.acceptNotices) "Receives group notices" else "Notices off") })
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
        if (p == null) { Text("Waiting for parcel data from the region.", color = MaterialTheme.colorScheme.onSurfaceVariant); return@Column }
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
    val region by host.session.region.collectAsState()
    var objects by remember { mutableStateOf(host.session.scene.snapshot()) }
    LaunchedEffect(Unit) { while (true) { objects = host.session.scene.snapshot(); kotlinx.coroutines.delay(1000) } }
    val me = region?.position
    val rows = objects.filter { !it.isAvatar }.map { o ->
        val wt = host.session.scene.worldTransform(o)?.first
        val d = if (wt != null && me != null) Math.sqrt(((wt.x - me[0]) * (wt.x - me[0]) + (wt.y - me[1]) * (wt.y - me[1]) + (wt.z - me[2]) * (wt.z - me[2])).toDouble()) else null
        o to d
    }.sortedBy { it.second ?: Double.MAX_VALUE }
    Column(Modifier.fillMaxSize()) {
        Text(
            "${objects.size} objects · ${objects.count { it.isAvatar }} avatars · ${objects.count { it.particles != null }} with particles · ${objects.count { it.sculpt?.kind == SculptKind.MESH }} meshes · ${objects.count { it.sculpt?.kind == SculptKind.SCULPT }} sculpts",
            Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium,
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows.take(300), key = { it.first.localId }) { (o, d) ->
                val kind = when { o.sculpt?.kind == SculptKind.MESH -> "Mesh"; o.sculpt != null -> "Sculpt"; o.pcode == PCode.PRIM -> "Prim"; else -> "Object (pcode ${o.pcode})" }
                ListItem(
                    headlineContent = { Text("$kind #${o.localId}" + (o.text?.let { " “$it”" } ?: "")) },
                    supportingContent = { Text("size %.1f × %.1f × %.1f m".format(o.scale.x, o.scale.y, o.scale.z) + (d?.let { " · %.0f m away".format(it) } ?: "")) },
                )
            }
        }
    }
}

/** A resident's profile as the grid reports it. */
@Composable
fun ProfileDialog(host: ViewerHost, id: UUID, name: String, onDismiss: () -> Unit) {
    var profile by remember { mutableStateOf<AvatarProfile?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        profile = null
        failed = false
        profile = try { host.session.requestProfile(id) } catch (_: Exception) { null }
        failed = profile == null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        title = { Text(name) },
        text = {
            val p = profile
            when {
                p != null -> Column(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (p.bornOn.isNotBlank()) Text("Born: ${p.bornOn}", style = MaterialTheme.typography.labelMedium)
                    Text(p.about.ifBlank { "No profile text." })
                    if (p.profileUrl.isNotBlank()) Text(p.profileUrl, style = MaterialTheme.typography.labelSmall)
                }
                failed -> Text(
                    text = stringResource(R.string.profile_load_failed),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                else -> LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth(),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(R.string.loading_profile),
                )
            }
        },
    )
}

/**
 * The oldest unanswered script dialog (llDialog), or text box (llTextBox) when the dialog
 * asks for typed text. One at a time, in arrival order; answering or ignoring it shows the
 * next. Ignoring sends nothing — the script's listen simply times out.
 */
@Composable
fun ScriptDialogCard(host: ViewerHost) {
    val dialogs by host.session.dialogs.collectAsState()
    val dialog = dialogs.firstOrNull() ?: return
    var text by remember(dialog) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { host.session.dismissDialog(dialog) },
        title = { Text(dialog.objectName.ifBlank { "—" }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (dialog.ownerName.isNotBlank()) {
                    Text("Owner: ${dialog.ownerName}", style = MaterialTheme.typography.labelMedium)
                }
                if (dialog.message.isNotBlank()) Text(dialog.message)
                if (dialog.isTextBox) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Your reply") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    // Buttons in wire order, three to a row like the official viewer's grid.
                    dialog.buttons.withIndex().chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((index, label) in row) {
                                Button(
                                    onClick = { host.session.answerDialog(dialog, index) },
                                    modifier = Modifier.weight(1f),
                                ) { Text(label.ifBlank { "—" }, maxLines = 2) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (dialog.isTextBox) {
                Button(
                    onClick = { host.session.answerDialogText(dialog, text) },
                    enabled = text.isNotEmpty(),
                ) { Text("Submit") }
            }
        },
        dismissButton = {
            TextButton({ host.session.dismissDialog(dialog) }) { Text("Ignore") }
        },
    )
}

/** Pending teleport offers and friend requests, answered with one tap. */
@Composable
fun OffersBanner(host: ViewerHost) {
    val offers by host.session.offers.collectAsState()
    val first = offers.firstOrNull() ?: return
    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val what = if (first is app.linkpoint.core.model.PendingOffer.Lure) "teleport offer" else "friend request"
            Text("${first.fromName}: $what" + if (first.text.isNotBlank()) " — ${first.text}" else "", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ host.session.acceptOffer(first) }) { Text("Accept") }
                OutlinedButton({ host.session.declineOffer(first) }) { Text("Decline") }
            }
        }
    }
}
