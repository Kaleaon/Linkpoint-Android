package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.linkpoint.viewer.ui.components.SafeListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs an outfit Wear/Add coroutine action at the UI boundary so recoverable inventory or network
 * failures surface a clean status message instead of crashing uncaught on the main thread.
 */
internal suspend fun executeOutfitWearAction(
    folderName: String,
    replace: Boolean,
    action: suspend () -> Boolean,
): String = try {
    val ok = action()
    if (ok) {
        if (replace) "Wearing $folderName" else "Added $folderName"
    } else {
        "Blocked by RLVa"
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e.message?.takeIf { it.isNotBlank() }
        ?: if (replace) "Could not wear $folderName" else "Could not add $folderName"
}

/**
 * Runs an inventory folder fetch at the UI boundary, rethrowing [CancellationException] and
 * returning a user-facing error message on failure (or `null` on success).
 */
internal suspend fun executeInventoryFolderFetch(
    fallbackError: String = "Could not load inventory folder.",
    fetch: suspend () -> Unit,
): String? = try {
    fetch()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e.message?.takeIf { it.isNotBlank() } ?: fallbackError
}

/**
 * **Outfits, Inventory Actions & Body Shape Studio**:
 * - Tab 0: **Outfits & Worn** (`My Outfits` 1-tap Wear/Add + `Current Outfit` live Detach)
 * - Tab 1: **Wear & Rez** (browse inventory with attachment-point picker, Detach, Rez)
 * - Tab 2: **Body Shape** (`VisualParams.EDITABLE_SLIDERS` + Sync Shape to Grid)
 * - Tab 3: **Upload** via zero-permission Android Photo Picker (`PickVisualMedia`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier = modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_outfits)) },
                modifier = Modifier.testTag("outfits_tab_outfits"),
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_wear_rez)) },
                modifier = Modifier.testTag("outfits_tab_wear"),
            )
            Tab(
                selected = tab == 2,
                onClick = { tab = 2 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_body_shape)) },
                modifier = Modifier.testTag("outfits_tab_shape"),
            )
            Tab(
                selected = tab == 3,
                onClick = { tab = 3 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_upload)) },
                modifier = Modifier.testTag("outfits_tab_upload"),
            )
        }
        when (tab) {
            0 -> OutfitsAndWornTab(host)
            1 -> InventoryWearAndRezTab(host)
            2 -> BodyShapeSlidersTab(host)
            else -> TextureUploadTab(host)
        }
    }
}

@Composable
private fun OutfitsAndWornTab(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var showSaveOutfit by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var deleteTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }

    val cofId = host.session.currentOutfitFolderId()
    val myOutfitsId = host.session.myOutfitsFolderId()

    LaunchedEffect(cofId, myOutfitsId) {
        loading = true
        try {
            var fetchError: String? = null
            if (cofId != null && cofId !in inv.loaded) {
                fetchError = executeInventoryFolderFetch("Could not load Current Outfit folder.") {
                    host.session.fetchInventoryFolder(cofId)
                }
            }
            if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
                val outfitsErr = executeInventoryFolderFetch("Could not load My Outfits folder.") {
                    host.session.fetchInventoryFolder(myOutfitsId)
                }
                if (fetchError == null) fetchError = outfitsErr
            }
            if (fetchError != null) status = fetchError
        } finally {
            loading = false
        }
    }

    val wornItems = cofId?.let { inv.items[it] }.orEmpty()
    val wornWearablesList = remember(wornWearables) {
        wornWearables.values.sortedBy { it.wearableType.code }
    }
    val wornWearableItemIds = remember(wornWearablesList) {
        wornWearablesList.map { it.itemId }.toSet()
    }
    val wornAttachments = remember(wornItems, wornWearableItemIds) {
        wornItems.filter { item ->
            item.assetType != 25 &&
                item.id !in wornWearableItemIds &&
                (item.assetId == null || item.assetId !in wornWearableItemIds) &&
                item.assetType != 5 &&
                item.assetType != 13
        }
    }
    val totalCurrentlyWorn = wornWearablesList.size + wornAttachments.size
    val outfitFolders = myOutfitsId?.let { inv.children(it) }.orEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "outfits_header") {
            ThemedToolPanel(
                title = "Outfits & Currently Worn",
                subtitle = "Save, rename, wear saved outfits, manage BoM layers & rebake textures",
                headerActions = {
                    IconButton(
                        onClick = { showSaveOutfit = true },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("outfits_save_as_button"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = "Save current outfit", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                loading = true
                                try {
                                    var fetchError: String? = null
                                    if (cofId != null) {
                                        fetchError = executeInventoryFolderFetch("Could not refresh Current Outfit folder.") {
                                            host.session.fetchInventoryFolder(cofId)
                                        }
                                    }
                                    if (myOutfitsId != null) {
                                        val outfitsErr = executeInventoryFolderFetch("Could not refresh My Outfits folder.") {
                                            host.session.fetchInventoryFolder(myOutfitsId)
                                        }
                                        if (fetchError == null) fetchError = outfitsErr
                                    }
                                    if (fetchError != null) status = fetchError
                                } finally {
                                    loading = false
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("outfits_refresh_button"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh outfits", modifier = Modifier.size(18.dp))
                    }
                },
            ) {
                if (loading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.linkpointPoliteStatus("Syncing outfit folders…", mergeDescendants = true),
                    ) {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        Text(stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders), style = MaterialTheme.typography.labelMedium)
                    }
                }
                status?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }
            }
        }

        item(key = "bom_status") {
            BomWearablesStatusCard(
                host = host,
                wornItems = wornItems,
                onRebake = {
                    runCatching { host.session.rebakeAvatarTextures() }
                        .onSuccess { status = "Requested avatar & BoM texture rebake" }
                        .onFailure { status = it.message ?: "Rebake unavailable" }
                },
            )
        }

        item(key = "sec_saved_outfits") {
            ThemedSectionTitle("Saved Outfits (${outfitFolders.size})")
        }
        if (outfitFolders.isEmpty() && !loading) {
            item(key = "no_saved_outfits") {
                Text(
                    if (myOutfitsId == null) "No My Outfits folder received yet." else "No saved outfit folders found.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        items(outfitFolders, key = { "outfit_${it.id}" }) { folder ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Folder, contentDescription = "Folder", tint = cs.primary)
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedHudChip(
                        label = "Wear",
                        icon = Icons.Filled.Checkroom,
                        active = true,
                        onClick = {
                            scope.launch {
                                status = executeOutfitWearAction(folder.name, replace = true) {
                                    host.session.wearOutfitFolder(folder.id, replace = true)
                                }
                            }
                        },
                        modifier = Modifier.testTag("outfit_wear_${folder.id}"),
                    )
                    ThemedHudChip(
                        label = "Add",
                        onClick = {
                            scope.launch {
                                status = executeOutfitWearAction(folder.name, replace = false) {
                                    host.session.wearOutfitFolder(folder.id, replace = false)
                                }
                            }
                        },
                        modifier = Modifier.testTag("outfit_add_${folder.id}"),
                    )
                    IconButton(
                        onClick = { renameTarget = folder },
                        modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).testTag("outfit_rename_${folder.id}"),
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = "Rename outfit", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { deleteTarget = folder },
                        modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp).testTag("outfit_delete_${folder.id}"),
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete outfit", tint = cs.error, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        item(key = "sec_currently_worn") {
            ThemedSectionTitle("Currently Worn ($totalCurrentlyWorn)")
        }
        if (totalCurrentlyWorn == 0 && !loading) {
            item(key = "no_worn_items") {
                Text(
                    if (cofId == null) "Current Outfit Folder not available yet." else "No wearables or attachments currently worn.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        items(wornWearablesList, key = { "worn_wearable_${it.wearableType.code}_${it.itemId}" }) { worn ->
            val label = worn.name.ifBlank { worn.wearableType.label }
            val isRequiredBodyPart = worn.isMandatoryBodyPart
            Surface(
                shape = MaterialTheme.shapes.small,
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isRequiredBodyPart) "${worn.wearableType.label} · Required body part" else worn.wearableType.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedHudChip(
                        label = "Take Off",
                        icon = Icons.Filled.RemoveCircleOutline,
                        enabled = !isRequiredBodyPart,
                        onClick = {
                            val ok = host.session.takeOffWearable(worn.wearableType)
                            status = if (ok) "Took off $label" else "Cannot remove ${worn.wearableType.label}"
                        },
                        modifier = Modifier.testTag("worn_takeoff_${worn.wearableType.name.lowercase()}"),
                    )
                }
            }
        }
        items(wornAttachments, key = { "worn_${it.id}" }) { item ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_attachment),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedHudChip(
                        label = "Take Off",
                        icon = Icons.Filled.RemoveCircleOutline,
                        onClick = {
                            val ok = host.session.detachInventoryItem(item.assetId ?: item.id)
                            status = if (ok) "Detached ${item.name}" else "Blocked by RLVa"
                        },
                        modifier = Modifier.testTag("cof_detach_${item.id}"),
                    )
                }
            }
        }
    }

    if (showSaveOutfit) {
        SaveOutfitDialog(
            host = host,
            onDismiss = { showSaveOutfit = false },
            onSave = { outfitName ->
                showSaveOutfit = false
                scope.launch {
                    try {
                        val savedId = host.session.saveCurrentOutfitAs(outfitName)
                        status = if (savedId != null) "Saved outfit \"$outfitName\"" else "Could not save outfit"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status = e.message?.takeIf { it.isNotBlank() } ?: "Save failed"
                    }
                }
            },
        )
    }

    val pendingRename = renameTarget
    if (pendingRename != null) {
        RenameOutfitDialog(
            host = host,
            initialName = pendingRename.name,
            onDismiss = { renameTarget = null },
            onRename = { newName ->
                try {
                    host.session.renameInventoryFolder(pendingRename.id, newName)
                    status = "Renamed outfit to \"$newName\""
                } catch (e: Exception) {
                    status = e.message?.takeIf { it.isNotBlank() } ?: "Rename failed"
                }
                renameTarget = null
            },
        )
    }

    val pendingDelete = deleteTarget
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.settings_outfits_appearance_delete, pendingDelete.name)) },
            text = { Text(stringResource(R.string.settings_outfits_appearance_removes_this_outfit_folder_and)) },
            confirmButton = {
                Button(
                    onClick = {
                        try {
                            host.session.purgeInventoryFolder(pendingDelete.id)
                            host.session.removeInventoryFolder(pendingDelete.id)
                            status = "Deleted outfit \"${pendingDelete.name}\""
                        } catch (e: Exception) {
                            status = e.message?.takeIf { it.isNotBlank() } ?: "Delete failed"
                        }
                        deleteTarget = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("delete_outfit_confirm"),
                ) { Text(stringResource(R.string.settings_outfits_appearance_delete_2)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        )
    }
}

@Composable
private fun InventoryWearAndRezTab(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    var path by remember { mutableStateOf<List<UUID>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
    val cs = MaterialTheme.colorScheme

    val root = inv.rootId
    BackHandler(enabled = path.isNotEmpty()) { path = path.dropLast(1) }
    if (root == null) {
        Empty("The grid has not sent your inventory yet.")
        return
    }
    val current = path.lastOrNull() ?: root
    LaunchedEffect(current) {
        if (current in inv.loaded) return@LaunchedEffect
        loading = true
        try {
            val fetchError = executeInventoryFolderFetch("Could not load inventory folder.") {
                host.session.fetchInventoryFolder(current)
            }
            if (fetchError != null) status = fetchError
        } finally {
            loading = false
        }
    }

    val folders = inv.children(current)
    val items = inv.items[current].orEmpty()

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) {
                IconButton(onClick = { path = path.dropLast(1) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent folder")
                }
            }
            Text(
                text = inv.folders[current]?.name ?: "Inventory",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.linkpointPoliteStatus("Loading…", mergeDescendants = true),
                ) {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_loading),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                }
            }
        }
        status?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .linkpointPoliteStatus(),
            )
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(folders, key = { it.id }) { folder ->
                SafeListItem(
                    headlineContent = { Text(folder.name) },
                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = "Folder", tint = cs.primary) },
                    modifier = Modifier.clickable(role = Role.Button) { path = path + folder.id },
                )
            }
            items(items, key = { it.id }) { item ->
                val isWearable = item.assetType == 5 || item.assetType == 13
                val isAttachable = item.assetType == 6 || isWearable
                val activeWornSlot = remember(wornWearables, item.id) {
                    wornWearables.values.firstOrNull { it.itemId == item.id }
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (isAttachable) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ThemedHudChip(
                                    label = if (item.assetType == 6) "Attach" else "Wear",
                                    icon = Icons.Filled.Checkroom,
                                    active = true,
                                    onClick = {
                                        if (item.assetType == 6) {
                                            attachPickerItem = item
                                        } else {
                                            val ok = host.session.wearItem(item)
                                            status = if (ok) "Wearing ${item.name}" else "Blocked by RLVa"
                                        }
                                    },
                                    modifier = Modifier.testTag("inv_wear_${item.id}"),
                                )
                                if (isWearable) {
                                    if (activeWornSlot != null) {
                                        ThemedHudChip(
                                            label = "Take Off",
                                            icon = Icons.Filled.RemoveCircleOutline,
                                            enabled = !activeWornSlot.isMandatoryBodyPart,
                                            onClick = {
                                                val ok = host.session.takeOffWearable(activeWornSlot.wearableType)
                                                status = if (ok) "Took off ${item.name}" else "Cannot remove ${activeWornSlot.wearableType.label}"
                                            },
                                            modifier = Modifier.testTag("inv_takeoff_${item.id}"),
                                        )
                                    }
                                } else {
                                    ThemedHudChip(
                                        label = "Detach",
                                        icon = Icons.Filled.RemoveCircleOutline,
                                        onClick = {
                                            val ok = host.session.detachInventoryItem(item.id)
                                            status = if (ok) "Detached ${item.name}" else "Blocked by RLVa"
                                        },
                                        modifier = Modifier.testTag("inv_detach_${item.id}"),
                                    )
                                    ThemedHudChip(
                                        label = "Rez",
                                        icon = Icons.Filled.AddBox,
                                        accent = cs.secondary,
                                        onClick = {
                                            host.session.rezInventoryItem(item)
                                            status = "Rezzed ${item.name} in front of avatar"
                                        },
                                        modifier = Modifier.testTag("inv_rez_${item.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingAttach = attachPickerItem
    if (pendingAttach != null) {
        AlertDialog(
            onDismissRequest = { attachPickerItem = null },
            title = { Text(stringResource(R.string.settings_outfits_appearance_attach, pendingAttach.name)) },
            text = {
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(AttachmentPoints.ALL, key = { it.first }) { (ptId, ptName) ->
                        SafeListItem(
                            headlineContent = { Text(ptName) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                val ok = host.session.attachInventoryItem(pendingAttach, ptId)
                                status = if (ok) "Attached ${pendingAttach.name} to $ptName" else "Blocked by RLVa"
                                attachPickerItem = null
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { attachPickerItem = null }) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        )
    }
}

@Composable
private fun BodyShapeSlidersTab(host: ViewerHost) {
    val selfId = host.session.selfId
    var params by remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        mutableStateOf(if (current != null && current.isNotEmpty()) current.copyOf() else VisualParams.defaultParams())
    }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme

    fun applyParams(next: ByteArray) {
        params = next
        if (selfId != null) {
            val prev = host.session.scene.avatarAppearance(selfId)
            host.session.scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = next,
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 1,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
            )
        }
    }

    val grouped = remember { VisualParams.EDITABLE_SLIDERS.groupBy { it.category } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "shape_header") {
            ThemedToolPanel(
                title = "Live Shape Morphs",
                subtitle = "Updates fitted-mesh collision volumes locally & syncs VisualParams to the grid",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            applyParams(VisualParams.defaultParams())
                            syncStatus = "Reset local shape sliders"
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
                    ) { Text(stringResource(R.string.settings_outfits_appearance_reset_neutral)) }
                    Button(
                        onClick = {
                            host.session.syncAvatarAppearance(params)
                            syncStatus = "Synced body shape to grid"
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_sync_grid"),
                    ) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settings_outfits_appearance_sync_to_grid))
                    }
                }
                syncStatus?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }
            }
        }
        for ((category, sliders) in grouped) {
            item(key = "shape_cat_$category") {
                ThemedSectionTitle(category)
            }
            items(sliders, key = { it.id }) { spec ->
                val value = VisualParams.readSlider(params, spec)
                ThemedLabeledSlider(
                    label = spec.label,
                    value = value,
                    onValueChange = { applyParams(VisualParams.writeSlider(params, spec, it)) },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    sliderModifier = Modifier.testTag("shape_slider_${spec.id}"),
                )
            }
        }
    }
}

@Composable
private fun TextureUploadTab(host: ViewerHost) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var assetName by remember { mutableStateOf("Mobile Texture") }
    var uploading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme

    // Zero-permission Android Photo Picker (strictly Google Play compliant).
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        errorMsg = null
        statusMsg = "Reading image and uploading to simulator…"
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException("Could not read selected image")
                val id = host.session.uploadTexture(assetName.ifBlank { "Mobile Texture" }, bytes)
                statusMsg = "Uploaded texture asset: $id"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMsg = e.message ?: "Upload failed (grid may require upload fee or capability)"
                statusMsg = null
            } finally {
                uploading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ThemedToolPanel(
            title = "Upload Texture Asset",
            subtitle = "Uses Android Photo Picker (no broad storage permissions required)",
        ) {
            OutlinedTextField(
                value = assetName,
                onValueChange = { assetName = it.take(63) },
                label = { Text(stringResource(R.string.settings_outfits_appearance_inventory_texture_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("upload_texture_name"),
            )
            Button(
                enabled = !uploading,
                onClick = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("upload_texture_pick_button"),
            ) {
                Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(if (uploading) "Uploading…" else "Choose Image & Upload")
            }
            statusMsg?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            errorMsg?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
        }
    }
}
