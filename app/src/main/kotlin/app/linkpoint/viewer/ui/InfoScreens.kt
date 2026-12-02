package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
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
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import java.util.UUID

private fun assetTypeName(type: Int) = when (type) {
    0 -> "Texture"; 1 -> "Sound"; 2 -> "Calling card"; 3 -> "Landmark"; 5 -> "Clothing"; 6 -> "Object"; 7 -> "Notecard"
    10 -> "Script"; 13 -> "Body part"; 20 -> "Animation"; 21 -> "Gesture"; 49 -> "Mesh"; 56 -> "Settings"; else -> "Item ($type)"
}

@Composable
fun InventoryScreen(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    var path by remember { mutableStateOf<List<UUID>>(emptyList()) }
    var filterQuery by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renamingFolder by remember { mutableStateOf<InventoryFolder?>(null) }
    var renameText by remember { mutableStateOf("") }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    val root = inv.rootId
    BackHandler(enabled = path.isNotEmpty()) { path = path.dropLast(1) }
    if (root == null) { Empty("The grid sent no inventory."); return }
    val current = path.lastOrNull() ?: root
    val currentFolder = inv.folders[current]
    val trashId = host.session.trashFolderId()
    val isTrash = currentFolder?.typeDefault == 14 || (trashId != null && current == trashId)
    val defaultLoadError = stringResource(R.string.inventory_load_failed)

    // Fetch a folder's contents the first time it is opened.
    LaunchedEffect(current) {
        if (current in inv.loaded) return@LaunchedEffect
        loading = true; error = null
        try { host.session.fetchInventoryFolder(current) } catch (e: Exception) { error = e.message ?: defaultLoadError }
        loading = false
    }

    val q = filterQuery.trim()
    val folders = remember(inv.folders, current, q) {
        inv.children(current).filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }
    }
    val items = remember(inv.items, current, q) {
        inv.items[current].orEmpty().filter {
            q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true)
        }
    }
    val totalCount = folders.size + items.size
    val isLoaded = current in inv.loaded && !loading && error == null

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) IconButton({ path = path.dropLast(1) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up") }
            Text(
                text = currentFolder?.name ?: "Inventory",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            if (loading) {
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
            if (isTrash) {
                IconButton(
                    onClick = { confirmEmptyTrash = true },
                    modifier = Modifier.testTag("inventory_empty_trash"),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = "Empty Trash")
                }
            } else {
                IconButton(
                    onClick = { newFolderName = ""; showCreateFolder = true },
                    modifier = Modifier.testTag("inventory_new_folder"),
                ) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = "New Folder")
                }
            }
        }
        OutlinedTextField(
            value = filterQuery,
            onValueChange = { filterQuery = it },
            placeholder = { Text("Filter this folder…") },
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
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (folders.isEmpty() && items.isEmpty() && !loading && error == null) {
            Empty(if (q.isNotEmpty()) "No items match \"$q\"." else stringResource(R.string.inventory_folder_empty))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(folders, key = { it.id }) { f ->
                var menuOpen by remember { mutableStateOf(false) }
                ListItem(
                    headlineContent = { Text(f.name) },
                    leadingContent = { Icon(Icons.Filled.Folder, null) },
                    trailingContent = {
                        if (f.typeDefault == -1) {
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "Folder actions")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Rename") },
                                        onClick = {
                                            menuOpen = false
                                            renamingFolder = f
                                            renameText = f.name
                                        },
                                    )
                                    if (trashId != null && f.parentId != trashId && f.id != trashId) {
                                        DropdownMenuItem(
                                            text = { Text("Move to Trash") },
                                            onClick = {
                                                menuOpen = false
                                                host.session.moveInventoryFolder(f.id, trashId)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Delete Permanently") },
                                        onClick = {
                                            menuOpen = false
                                            host.session.removeInventoryFolder(f.id)
                                        },
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.clickable { path = path + f.id },
                )
            }
            items(items, key = { it.id }) { i ->
                ItemRow(
                    item = i,
                    host = host,
                    trashId = trashId,
                    isInTrash = isTrash,
                )
            }
        }
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        host.session.createInventoryFolder(current, newFolderName)
                        showCreateFolder = false
                    },
                    enabled = newFolderName.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text("Cancel") }
            },
        )
    }

    renamingFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { renamingFolder = null },
            title = { Text("Rename Folder") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        host.session.renameInventoryFolder(folder.id, renameText)
                        renamingFolder = null
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolder = null }) { Text("Cancel") }
            },
        )
    }

    if (confirmEmptyTrash && trashId != null) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("Empty Trash?") },
            text = { Text("Permanently delete all folders and items inside your Trash folder?") },
            confirmButton = {
                Button(
                    onClick = {
                        host.session.purgeInventoryFolder(trashId)
                        confirmEmptyTrash = false
                    },
                ) { Text("Empty Trash") }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ItemRow(
    item: InventoryItem,
    host: ViewerHost,
    trashId: UUID?,
    isInTrash: Boolean,
) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(item.name) },
        supportingContent = {
            Text(assetTypeName(item.assetType) + if (item.description.isNotBlank()) " · ${item.description}" else "")
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Item actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    when (item.assetType) {
                        3 -> { // Landmark
                            item.assetId?.let { aid ->
                                DropdownMenuItem(
                                    text = { Text("Teleport") },
                                    onClick = { menuOpen = false; host.session.teleportToLandmark(aid, item.name) },
                                )
                            }
                        }
                        6 -> { // Object
                            DropdownMenuItem(
                                text = { Text("Wear / Attach") },
                                onClick = { menuOpen = false; host.session.attachInventoryItem(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Rez in World") },
                                onClick = { menuOpen = false; host.session.rezInventoryItem(item) },
                            )
                        }
                        5, 13 -> { // Clothing / Body Part
                            DropdownMenuItem(
                                text = { Text("Wear") },
                                onClick = { menuOpen = false; host.session.attachInventoryItem(item) },
                            )
                        }
                        21 -> { // Gesture
                            DropdownMenuItem(
                                text = { Text("Play Gesture") },
                                onClick = { menuOpen = false; host.session.playGestureItem(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Activate Gesture") },
                                onClick = { menuOpen = false; host.session.activateGesture(item) },
                            )
                        }
                    }
                    if (!isInTrash && trashId != null) {
                        DropdownMenuItem(
                            text = { Text("Move to Trash") },
                            onClick = { menuOpen = false; host.session.moveInventoryItem(item.id, trashId) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Delete Permanently") },
                        onClick = { menuOpen = false; host.session.removeInventoryItem(item.id) },
                    )
                }
            }
        },
    )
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
    val session = host.session
    val region by session.region.collectAsState()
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
    val me = ownAvatarPos ?: region?.position?.let { Vec3(it[0], it[1], it[2]) }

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
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).testTag("objects_status_banner"),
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

                ListItem(
                    modifier = Modifier
                        .clickable { detailsHit = hitForRow() }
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
                    trailingContent = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                Text(props?.touchName?.takeIf { it.isNotBlank() } ?: "Touch")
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
                                    Text(props?.sitName?.takeIf { it.isNotBlank() } ?: "Sit")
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
