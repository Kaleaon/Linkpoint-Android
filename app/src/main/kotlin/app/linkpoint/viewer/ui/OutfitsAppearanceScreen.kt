package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
            2 -> AppearanceEditorTab(host)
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
        if (cofId != null && cofId !in inv.loaded) {
            runCatching { host.session.fetchInventoryFolder(cofId) }
        }
        if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
            runCatching { host.session.fetchInventoryFolder(myOutfitsId) }
        }
        loading = false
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
                                if (cofId != null) runCatching { host.session.fetchInventoryFolder(cofId) }
                                if (myOutfitsId != null) runCatching { host.session.fetchInventoryFolder(myOutfitsId) }
                                loading = false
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
                                val ok = host.session.wearOutfitFolder(folder.id, replace = true)
                                status = if (ok) "Wearing ${folder.name}" else "Blocked by RLVa"
                            }
                        },
                        modifier = Modifier.testTag("outfit_wear_${folder.id}"),
                    )
                    ThemedHudChip(
                        label = "Add",
                        onClick = {
                            scope.launch {
                                val ok = host.session.wearOutfitFolder(folder.id, replace = false)
                                status = if (ok) "Added ${folder.name}" else "Blocked by RLVa"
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
                    runCatching { host.session.saveCurrentOutfitAs(outfitName) }
                        .onSuccess { status = if (it != null) "Saved outfit \"$outfitName\"" else "Could not save outfit" }
                        .onFailure { status = it.message ?: "Save failed" }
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
                host.session.renameInventoryFolder(pendingRename.id, newName)
                status = "Renamed outfit to \"$newName\""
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
                        host.session.purgeInventoryFolder(pendingDelete.id)
                        host.session.removeInventoryFolder(pendingDelete.id)
                        status = "Deleted outfit \"${pendingDelete.name}\""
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
        runCatching { host.session.fetchInventoryFolder(current) }
        loading = false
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
private fun AppearanceEditorTab(host: ViewerHost) {
    val selfId = host.session.selfId
    val wornWearables by host.session.wornWearables.collectAsState()
    val inv by host.session.inventory.collectAsState()
    val caps by host.session.capabilities.collectAsState()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    val baseSlots = remember {
        listOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES)
    }
    val availableSlots = remember(wornWearables) {
        val wornClothing = wornWearables.keys
            .filter { !it.isBodyPart }
            .sortedBy { it.code }
        baseSlots + wornClothing
    }

    var selectedSlot by rememberSaveable { mutableStateOf(WearableType.SHAPE) }
    LaunchedEffect(availableSlots) {
        if (selectedSlot !in availableSlots) {
            selectedSlot = WearableType.SHAPE
        }
    }

    var savedBySlot by remember(selfId) { mutableStateOf<Map<WearableType, LLWearable>>(emptyMap()) }
    var draftBySlot by remember(selfId) { mutableStateOf<Map<WearableType, LLWearable>>(emptyMap()) }
    var dirtySlots by remember(selfId) { mutableStateOf<Set<WearableType>>(emptySet()) }
    var savedVisualParams by remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        mutableStateOf(if (current != null && current.isNotEmpty()) current.copyOf() else VisualParams.defaultParams())
    }
    var params by remember(selfId) { mutableStateOf(savedVisualParams.copyOf()) }

    var loadingWearable by remember { mutableStateOf(false) }
    var savingWearable by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showSaveCopyDialog by remember { mutableStateOf(false) }
    var copyNameDraft by remember { mutableStateOf("") }
    var pickingTextureSlot by remember { mutableStateOf<WearableTextureSlotSpec?>(null) }
    var manualTextureUuid by remember { mutableStateOf("") }

    DisposableEffect(host.session) {
        onDispose {
            if (dirtySlots.isEmpty()) {
                host.session.setAppearanceEditingDirty(false)
            }
        }
    }

    val wornEntry = wornWearables[selectedSlot]
    val wornAssetId = wornEntry?.assetId

    LaunchedEffect(selectedSlot, wornAssetId) {
        if (selectedSlot in dirtySlots) return@LaunchedEffect
        loadingWearable = true
        errorMessage = null
        val loaded = try {
            host.session.fetchWornWearable(selectedSlot)
        } catch (_: Exception) {
            null
        }
        val effective = loaded ?: LLWearable.createDefault(
            wearableType = selectedSlot,
            name = wornEntry?.name?.ifBlank { selectedSlot.label } ?: selectedSlot.label,
            creatorId = selfId ?: UUID(0L, 0L),
            ownerId = selfId ?: UUID(0L, 0L),
            seedVisualParams = params,
        )
        savedBySlot = savedBySlot + (selectedSlot to effective)
        draftBySlot = draftBySlot + (selectedSlot to effective)
        if (loaded != null) {
            val synced = loaded.applyToVisualParams(savedVisualParams)
            savedVisualParams = synced
            if (dirtySlots.isEmpty()) {
                params = synced.copyOf()
            }
        }
        loadingWearable = false
    }

    val activeWearable = draftBySlot[selectedSlot]
        ?: savedBySlot[selectedSlot]
        ?: LLWearable.createDefault(
            wearableType = selectedSlot,
            name = wornEntry?.name?.ifBlank { selectedSlot.label } ?: selectedSlot.label,
            seedVisualParams = params,
        )
    val isSlotDirty = selectedSlot in dirtySlots
    val hasUpdateCap = !caps["UpdateWearableAgentInventory"].isNullOrBlank()
    val canModify = wornEntry != null && host.session.canModifyWearable(selectedSlot)
    val canSaveInPlace = wornEntry != null && hasUpdateCap && canModify

    fun applyPreview(nextWearable: LLWearable, nextParams: ByteArray) {
        draftBySlot = draftBySlot + (selectedSlot to nextWearable)
        dirtySlots = dirtySlots + selectedSlot
        params = nextParams
        statusMessage = null
        errorMessage = null
        host.session.setAppearanceEditingDirty(true)
        if (selfId != null) {
            val prev = host.session.scene.avatarAppearance(selfId)
            host.session.scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = nextParams,
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 1,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
            )
        }
    }

    fun discardCurrentSlot() {
        val restored = savedBySlot[selectedSlot] ?: LLWearable.createDefault(
            wearableType = selectedSlot,
            name = wornEntry?.name?.ifBlank { selectedSlot.label } ?: selectedSlot.label,
            seedVisualParams = savedVisualParams,
        )
        val remainingDirty = dirtySlots - selectedSlot
        dirtySlots = remainingDirty
        draftBySlot = draftBySlot + (selectedSlot to restored)
        val restoredParams = restored.applyToVisualParams(savedVisualParams)
        params = restoredParams
        statusMessage = "Discarded unsaved changes"
        errorMessage = null
        if (remainingDirty.isEmpty()) {
            host.session.setAppearanceEditingDirty(false)
        }
        if (selfId != null) {
            val prev = host.session.scene.avatarAppearance(selfId)
            host.session.scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = restoredParams,
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 1,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
            )
        }
    }

    val groupedSliders = remember(selectedSlot) { VisualParams.slidersByCategory(selectedSlot) }
    val textureSlots = remember(selectedSlot) { VisualParams.textureSlotsFor(selectedSlot) }
    val inventoryTextures = remember(inv.items) {
        inv.items.values
            .asSequence()
            .flatten()
            .filter { it.assetType == 0 && it.assetId != null }
            .distinctBy { it.assetId }
            .sortedBy { it.name.lowercase() }
            .toList()
    }
    val textureNameByAssetId = remember(inventoryTextures) {
        inventoryTextures.associate { it.assetId!! to it.name }
    }

    val wearableDisplayName = activeWearable.name.ifBlank { wornEntry?.name?.ifBlank { selectedSlot.label } ?: selectedSlot.label }
    val cardTitle = if (canModify) {
        stringResource(R.string.settings_outfits_appearance_editable_title, wearableDisplayName)
    } else {
        stringResource(R.string.settings_outfits_appearance_readonly_title, wearableDisplayName)
    }
    val subtitleText = when {
        savingWearable -> stringResource(R.string.settings_outfits_appearance_saving_wearable)
        loadingWearable -> stringResource(R.string.settings_outfits_appearance_loading_wearable)
        errorMessage != null -> errorMessage!!
        isSlotDirty -> stringResource(R.string.settings_outfits_appearance_unsaved_changes)
        statusMessage != null -> statusMessage!!
        !canModify -> stringResource(R.string.settings_outfits_appearance_no_modify_hint)
        !hasUpdateCap -> stringResource(R.string.settings_outfits_appearance_copy_only_hint)
        else -> stringResource(R.string.settings_outfits_appearance_saved)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Horizontal Wearable Slot Chips
        item(key = "appearance_slot_chips") {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.fillMaxWidth().testTag("appearance_slot_chips"),
            ) {
                items(availableSlots, key = { it.code }) { slot ->
                    val isSelected = slot == selectedSlot
                    val chipHasDirty = slot in dirtySlots
                    Surface(
                        onClick = { selectedSlot = slot },
                        shape = RoundedCornerShape(999.dp),
                        color = if (isSelected) cs.primaryContainer else cs.surfaceContainer,
                        contentColor = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        border = if (isSelected) null else BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("appearance_slot_${slot.name.lowercase()}"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = if (chipHasDirty) "${slot.label} •" else slot.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        // 2. Compact Action Card (Title, Unsaved Status, Discard, Save, Save As Copy)
        item(key = "appearance_action_card") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = cs.surfaceContainer,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("appearance_action_card"),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = cardTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    errorMessage != null -> cs.error
                                    isSlotDirty -> cs.primary
                                    else -> cs.onSurfaceVariant
                                },
                                modifier = Modifier.linkpointPoliteStatus().testTag("appearance_status_text"),
                            )
                        }
                        TextButton(
                            enabled = isSlotDirty && !savingWearable,
                            onClick = { discardCurrentSlot() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("appearance_discard"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_discard))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            enabled = isSlotDirty && canSaveInPlace && !savingWearable && !loadingWearable,
                            shape = RoundedCornerShape(999.dp),
                            onClick = {
                                savingWearable = true
                                errorMessage = null
                                statusMessage = null
                                scope.launch {
                                    try {
                                        host.session.saveWearableInPlace(selectedSlot, activeWearable, params)
                                        savedBySlot = savedBySlot + (selectedSlot to activeWearable)
                                        savedVisualParams = params.copyOf()
                                        dirtySlots = dirtySlots - selectedSlot
                                        if (dirtySlots.isEmpty()) {
                                            host.session.setAppearanceEditingDirty(false)
                                        }
                                        statusMessage = "Saved ${selectedSlot.label}"
                                    } catch (e: Exception) {
                                        errorMessage = e.message ?: "Could not save wearable"
                                    } finally {
                                        savingWearable = false
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("appearance_save"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_save))
                        }
                        OutlinedButton(
                            enabled = !savingWearable && !loadingWearable,
                            shape = RoundedCornerShape(999.dp),
                            onClick = {
                                copyNameDraft = "$wearableDisplayName (Copy)".take(63)
                                showSaveCopyDialog = true
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("appearance_save_as_copy"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_save_as_copy))
                        }
                    }
                }
            }
        }

        // 3. Curated Parameter Sliders Grouped by Category
        for ((category, sliders) in groupedSliders) {
            item(key = "appearance_cat_${selectedSlot.code}_$category") {
                ThemedSectionTitle(category)
            }
            item(key = "appearance_group_${selectedSlot.code}_$category") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (spec in sliders) {
                            val value = activeWearable.readSliderNormalized(spec)
                            ThemedLabeledSlider(
                                label = spec.label,
                                value = value,
                                onValueChange = { nextVal ->
                                    val updatedWearable = activeWearable.withSliderNormalized(spec, nextVal)
                                    val nextParams = VisualParams.writeSlider(params, spec, nextVal)
                                    applyPreview(updatedWearable, nextParams)
                                },
                                valueRange = 0f..1f,
                                unit = SliderValueUnit.PERCENT,
                                sliderModifier = Modifier.testTag("appearance_slider_${spec.id}"),
                            )
                        }
                    }
                }
            }
        }

        // 4. Wearable Texture Slots (Skin, Hair, Eyes, Clothing, Tattoo, Alpha, Universal)
        if (textureSlots.isNotEmpty()) {
            item(key = "appearance_tex_title_${selectedSlot.code}") {
                ThemedSectionTitle(stringResource(R.string.settings_outfits_appearance_textures_section, selectedSlot.label))
            }
            item(key = "appearance_tex_card_${selectedSlot.code}") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth().testTag("appearance_textures_card"),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        textureSlots.forEachIndexed { index, slotSpec ->
                            if (index > 0) {
                                HorizontalDivider(color = cs.outlineVariant)
                            }
                            val currentTexId = activeWearable.textures[slotSpec.teIndex]
                            val hasTex = currentTexId != null && currentTexId != FaceAppearance.NULL_ID
                            val currentTexLabel = if (hasTex) {
                                textureNameByAssetId[currentTexId] ?: currentTexId.toString().take(8)
                            } else {
                                "—"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 72.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(
                                            if (hasTex) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                                            RoundedCornerShape(8.dp),
                                        )
                                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(8.dp)),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Image,
                                        contentDescription = null,
                                        tint = if (hasTex) cs.primary else cs.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = slotSpec.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = currentTexLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    shape = RoundedCornerShape(999.dp),
                                    onClick = {
                                        manualTextureUuid = if (hasTex) currentTexId.toString() else ""
                                        pickingTextureSlot = slotSpec
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("appearance_pick_texture_${slotSpec.teIndex}"),
                                ) {
                                    Text(stringResource(R.string.settings_outfits_appearance_pick))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveCopyDialog) {
        AlertDialog(
            onDismissRequest = { showSaveCopyDialog = false },
            title = { Text(stringResource(R.string.settings_outfits_appearance_save_copy_dialog_title, selectedSlot.label)) },
            text = {
                OutlinedTextField(
                    value = copyNameDraft,
                    onValueChange = { copyNameDraft = it.take(63) },
                    label = { Text(stringResource(R.string.settings_outfits_appearance_wearable_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("appearance_copy_name_input"),
                )
            },
            confirmButton = {
                Button(
                    enabled = !savingWearable,
                    onClick = {
                        val chosenName = copyNameDraft.trim().ifBlank { "$wearableDisplayName (Copy)" }
                        showSaveCopyDialog = false
                        savingWearable = true
                        errorMessage = null
                        statusMessage = null
                        scope.launch {
                            try {
                                val newWorn = host.session.saveWearableAsCopy(
                                    wearableType = selectedSlot,
                                    wearable = activeWearable,
                                    newName = chosenName,
                                    visualParams = params,
                                )
                                val savedCopy = activeWearable.copy(name = newWorn.name)
                                savedBySlot = savedBySlot + (selectedSlot to savedCopy)
                                draftBySlot = draftBySlot + (selectedSlot to savedCopy)
                                savedVisualParams = params.copyOf()
                                dirtySlots = dirtySlots - selectedSlot
                                if (dirtySlots.isEmpty()) {
                                    host.session.setAppearanceEditingDirty(false)
                                }
                                statusMessage = "Saved and wearing \"${newWorn.name}\""
                            } catch (e: Exception) {
                                errorMessage = e.message ?: "Could not save wearable copy"
                            } finally {
                                savingWearable = false
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("appearance_confirm_save_copy"),
                ) {
                    Text(stringResource(R.string.settings_outfits_appearance_save_as_copy))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSaveCopyDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
        )
    }

    val activeTextureSlot = pickingTextureSlot
    if (activeTextureSlot != null) {
        AlertDialog(
            onDismissRequest = { pickingTextureSlot = null },
            title = { Text(stringResource(R.string.settings_outfits_appearance_pick_texture_title, activeTextureSlot.label)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (inventoryTextures.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_no_inventory_textures),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.height(220.dp)) {
                            items(inventoryTextures, key = { it.id }) { texItem ->
                                SafeListItem(
                                    headlineContent = { Text(texItem.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text(texItem.assetId.toString().take(8), style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.clickable {
                                        val chosenUuid = texItem.assetId ?: return@clickable
                                        applyPreview(activeWearable.withTexture(activeTextureSlot.teIndex, chosenUuid), params)
                                        pickingTextureSlot = null
                                    },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = manualTextureUuid,
                        onValueChange = { manualTextureUuid = it.trim() },
                        label = { Text(stringResource(R.string.settings_outfits_appearance_texture_uuid_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("appearance_texture_uuid_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = runCatching { UUID.fromString(manualTextureUuid) }.isSuccess,
                    onClick = {
                        val parsedUuid = runCatching { UUID.fromString(manualTextureUuid) }.getOrNull() ?: return@Button
                        applyPreview(activeWearable.withTexture(activeTextureSlot.teIndex, parsedUuid), params)
                        pickingTextureSlot = null
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_outfits_appearance_apply_uuid))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            applyPreview(activeWearable.withTexture(activeTextureSlot.teIndex, FaceAppearance.NULL_ID), params)
                            pickingTextureSlot = null
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.settings_outfits_appearance_clear_texture))
                    }
                    TextButton(
                        onClick = { pickingTextureSlot = null },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.settings_cache_settings_cancel))
                    }
                }
            },
        )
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
