package app.linkpoint.viewer.ui

import android.graphics.Bitmap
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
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
    val cs = MaterialTheme.colorScheme

    val connState by host.session.state.collectAsState()
    val caps by host.session.capabilities.collectAsState()
    val balanceLinden by host.session.balance.collectAsState()
    val hasUploadCap = connState == ConnectionState.CONNECTED && !caps["NewFileAgentInventory"].isNullOrBlank()

    // Auto-refresh live L$ balance when opening the tab if unknown (matching LindenPaymentModal).
    LaunchedEffect(connState, balanceLinden) {
        if (connState == ConnectionState.CONNECTED && balanceLinden == null) {
            host.session.refreshBalance()
        }
    }

    var assetName by remember { mutableStateOf("Mobile Texture") }
    var imageInspection by remember { mutableStateOf<AssetInspection.Image?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rawBytes by remember { mutableStateOf<ByteArray?>(null) }
    var encoding by remember { mutableStateOf(false) }
    var quoteState by remember { mutableStateOf<UploadQuoteState>(UploadQuoteState.Idle) }
    var uploading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun requestTextureQuote() {
        val cleanName = assetName.ifBlank { "Mobile Texture" }.take(63)
        if (imageInspection?.encodedJ2cBytes?.isNotEmpty() != true || !hasUploadCap || uploading) return
        errorMsg = null
        quoteState = UploadQuoteState.Quoting
        scope.launch {
            if (balanceLinden == null) host.session.refreshBalance()
            val res = runCatching { host.session.requestTextureUploadQuote(name = cleanName) }
            res.onSuccess { quote ->
                quoteState = UploadQuoteState.Quoted(quote)
                statusMsg = "Server quoted ${AssetUploadLogic.formatLindenOrPlaceholder(quote.uploadPrice)} for \"$cleanName\"."
            }.onFailure { err ->
                quoteState = UploadQuoteState.Failed(err.message ?: "Fee quote request failed")
            }
        }
    }

    // Zero-permission Android Photo Picker (strictly Google Play compliant).
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        encoding = true
        errorMsg = null
        quoteState = UploadQuoteState.Idle
        statusMsg = "Encoding image to JPEG2000 (.j2c)…"
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException("Could not read selected image")
                val (info, preview) = withContext(Dispatchers.Default) {
                    decodeAndEncodeImageForUpload(bytes, "${assetName.ifBlank { "texture" }}.png")
                }
                rawBytes = bytes
                imageInspection = info
                previewBitmap = preview
                statusMsg = "Encoded .j2c (${info.encodedWidthPx}×${info.encodedHeightPx}, ${AssetUploadLogic.formatByteSize(info.encodedJ2cBytes?.size ?: 0)}). Requesting server fee quote…"
                encoding = false
                if (hasUploadCap) {
                    requestTextureQuote()
                }
            } catch (e: Exception) {
                errorMsg = e.message ?: "Image encoding failed"
                statusMsg = null
                encoding = false
            }
        }
    }

    val payloadReady = !encoding && AssetUploadLogic.isPayloadReadyForQuote(
        kind = UploadAssetKind.IMAGE,
        meshStage = MeshConversionStage.NO_FILE,
        inspection = imageInspection,
        rawBytes = rawBytes,
        parseError = errorMsg,
    )
    val canConfirm = !encoding && AssetUploadLogic.isReadyForGridUpload(
        kind = UploadAssetKind.IMAGE,
        meshStage = MeshConversionStage.NO_FILE,
        inspection = imageInspection,
        rawBytes = rawBytes,
        parseError = errorMsg,
        quoteState = quoteState,
        balanceLinden = balanceLinden,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ThemedToolPanel(
            title = "Upload Texture Asset",
            subtitle = "Encodes to JPEG2000 (.j2c ≤ 1024 px, lossless alpha) with confirmed server fee quote",
            headerActions = {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainerHighest.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier
                        .clickable(enabled = connState == ConnectionState.CONNECTED) {
                            host.session.refreshBalance()
                        }
                        .testTag("texture_upload_balance_pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AccountBalanceWallet,
                            contentDescription = "Refresh L$ balance",
                            tint = cs.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Balance: ${AssetUploadLogic.formatLindenOrPlaceholder(balanceLinden)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = cs.onSurface,
                        )
                    }
                }
            },
        ) {
            OutlinedTextField(
                value = assetName,
                onValueChange = {
                    assetName = it.take(63)
                    if (quoteState !is UploadQuoteState.Idle) quoteState = UploadQuoteState.Idle
                },
                label = { Text(stringResource(R.string.settings_outfits_appearance_inventory_texture_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("upload_texture_name"),
            )
            Button(
                enabled = !encoding && !uploading,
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
                Text(if (encoding) "Encoding .j2c…" else "Choose Image & Encode (.j2c)")
            }

            imageInspection?.let { info ->
                NonMeshAssetInspectionCard(
                    inspection = info,
                    imagePreviewBitmap = previewBitmap,
                )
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

            ServerFeeQuoteTray(
                quoteState = quoteState,
                balanceLinden = balanceLinden,
                payloadReadyForQuote = payloadReady,
                canConfirmUpload = canConfirm,
                hasUploadCap = hasUploadCap,
                uploading = uploading,
                onRequestQuote = ::requestTextureQuote,
                onConfirmUpload = {
                    val q = (quoteState as? UploadQuoteState.Quoted)?.quote ?: return@ServerFeeQuoteTray
                    val j2c = imageInspection?.encodedJ2cBytes ?: return@ServerFeeQuoteTray
                    uploading = true
                    errorMsg = null
                    scope.launch {
                        try {
                            val result = host.session.confirmAssetUpload(q, j2c)
                            quoteState = UploadQuoteState.Idle
                            statusMsg = "Uploaded texture asset: ${result.assetId} (inventory & L$ balance refreshed)"
                        } catch (e: Exception) {
                            errorMsg = e.message ?: "Upload failed"
                        } finally {
                            uploading = false
                        }
                    }
                },
                onRefreshBalance = { host.session.refreshBalance() },
            )
        }
    }
}
