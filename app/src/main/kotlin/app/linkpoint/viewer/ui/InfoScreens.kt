package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.tools.Ics
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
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
    val activeSessions by host.session.activeGroupSessions.collectAsState()
    val notices by host.session.groupNotices.collectAsState()
    var selectedGroupFilter by remember { mutableStateOf<UUID?>(null) }

    if (groups.isEmpty() && notices.isEmpty()) {
        Empty("The grid has not sent your groups (yet).")
        return
    }

    val filteredNotices = remember(notices, selectedGroupFilter) {
        if (selectedGroupFilter == null) notices else notices.filter { it.groupId == selectedGroupFilter }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("groups_screen"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (groups.isNotEmpty()) {
            item(key = "groups_section_header") {
                Text(
                    "My Groups (${groups.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(groups, key = { "group_${it.id}" }) { g ->
                val isActive = g.id in activeSessions
                val groupNoticeCount = notices.count { it.groupId == g.id }
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("group_row_${g.id}"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(g.name.ifBlank { "—" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val sub = buildString {
                                append(if (g.acceptNotices) "Receives group notices" else "Notices off")
                                if (isActive) append(" · Chat active")
                                if (groupNoticeCount > 0) append(" · $groupNoticeCount notice${if (groupNoticeCount == 1) "" else "s"}")
                            }
                            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
                    "Group Notices (${notices.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (groups.size > 1 && notices.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = selectedGroupFilter == null,
                            onClick = { selectedGroupFilter = null },
                            label = { Text("All") },
                        )
                        groups.forEach { g ->
                            val count = notices.count { it.groupId == g.id }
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

        if (filteredNotices.isEmpty()) {
            item(key = "notices_empty") {
                Text(
                    "No group notices received during this session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            items(filteredNotices, key = { "notice_${it.id}" }) { notice ->
                GroupNoticeCard(notice = notice, host = host, showGroupName = true)
            }
        }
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

/**
 * Interactive pending offers banner for teleport lures, friend requests, avatar & scripted-object
 * inventory offers (`dialog = 4` / `9`), and group invitations (`dialog = 3`) with upfront `L$`
 * enrollment fee disclosure.
 */
@Composable
fun OffersBanner(host: ViewerHost) {
    val offers by host.session.offers.collectAsState()
    val first = offers.firstOrNull() ?: return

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

                is PendingOffer.Lure, is PendingOffer.Friend -> {
                    val what = if (first is PendingOffer.Lure) "teleport offer" else "friend request"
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
                else -> "Accept"
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
            }
        }
    }
}
