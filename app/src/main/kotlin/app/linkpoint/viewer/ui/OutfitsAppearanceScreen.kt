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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Checkroom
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
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.WearableType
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
    var shapeHasUnsavedChanges by remember { mutableStateOf(false) }
    var pendingTabSwitch by remember { mutableStateOf<Int?>(null) }

    fun requestTabChange(targetTab: Int) {
        if (BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = tab,
                targetTab = targetTab,
                bodyShapeTabIndex = 2,
                hasUnsavedChanges = shapeHasUnsavedChanges,
            )
        ) {
            pendingTabSwitch = targetTab
        } else {
            tab = targetTab
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            Tab(
                selected = tab == 0,
                onClick = { requestTabChange(0) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_outfits)) },
                modifier = Modifier.testTag("outfits_tab_outfits"),
            )
            Tab(
                selected = tab == 1,
                onClick = { requestTabChange(1) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_wear_rez)) },
                modifier = Modifier.testTag("outfits_tab_wear"),
            )
            Tab(
                selected = tab == 2,
                onClick = { requestTabChange(2) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_body_shape)) },
                modifier = Modifier.testTag("outfits_tab_shape"),
            )
            Tab(
                selected = tab == 3,
                onClick = { requestTabChange(3) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_upload)) },
                modifier = Modifier.testTag("outfits_tab_upload"),
            )
        }
        when (tab) {
            0 -> OutfitsAndWornTab(host)
            1 -> InventoryWearAndRezTab(host)
            2 -> BodyShapeSlidersTab(
                host = host,
                pendingTabSwitch = pendingTabSwitch,
                onDirtyChanged = { shapeHasUnsavedChanges = it },
                onCompleteTabSwitch = { target ->
                    pendingTabSwitch = null
                    shapeHasUnsavedChanges = false
                    tab = target
                },
                onCancelTabSwitch = { pendingTabSwitch = null },
            )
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
private fun BodyShapeSlidersTab(
    host: ViewerHost,
    pendingTabSwitch: Int? = null,
    onDirtyChanged: (Boolean) -> Unit = {},
    onCompleteTabSwitch: (Int) -> Unit = {},
    onCancelTabSwitch: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val selfId = host.session.selfId
    val wornWearables by host.session.wornWearables.collectAsState()
    val inv by host.session.inventory.collectAsState()

    val initialParams = remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        if (current != null && current.isNotEmpty()) current.copyOf() else VisualParams.defaultParams()
    }
    var savedBaseline by remember(selfId) { mutableStateOf(initialParams.copyOf()) }
    var params by remember(selfId) { mutableStateOf(initialParams.copyOf()) }
    var selectedCategory by rememberSaveable { mutableStateOf(BodyShapeEditorLogic.categories.first()) }
    var saving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var saveAsNameInput by remember { mutableStateOf("") }
    var pendingLeaveAction by remember { mutableStateOf<PendingShapeLeaveAction?>(null) }
    val cs = MaterialTheme.colorScheme

    val wornShape = wornWearables[WearableType.SHAPE]
    val wornShapeItem = remember(wornShape, inv) { host.session.wornShapeItem() }
    val canModifyShape = remember(wornShapeItem) { host.session.canModifyWornShape() }
    val wornShapeName = wornShapeItem?.name?.takeIf { it.isNotBlank() }
        ?: wornShape?.name?.takeIf { it.isNotBlank() }
    val hasUnsavedChanges = remember(params, savedBaseline) {
        BodyShapeEditorLogic.hasUnsavedChanges(params, savedBaseline)
    }

    LaunchedEffect(hasUnsavedChanges) {
        onDirtyChanged(hasUnsavedChanges)
    }

    LaunchedEffect(pendingTabSwitch) {
        if (pendingTabSwitch != null) {
            pendingLeaveAction = PendingShapeLeaveAction.SwitchTab(pendingTabSwitch)
        }
    }

    fun applyLocalParams(next: ByteArray) {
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

    fun finishPendingActionIfNeeded(action: PendingShapeLeaveAction?) {
        pendingLeaveAction = null
        when (action) {
            is PendingShapeLeaveAction.SwitchTab -> onCompleteTabSwitch(action.targetTab)
            PendingShapeLeaveAction.ResetNeutral -> {
                applyLocalParams(VisualParams.defaultParams())
                statusIsError = false
                statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_reset_status)
            }
            null -> Unit
        }
    }

    fun executeSaveInPlace(afterSuccess: PendingShapeLeaveAction? = null) {
        if (saving) return
        saving = true
        statusMessage = null
        statusIsError = false
        scope.launch {
            when (val res = host.session.saveWornShape(params)) {
                is ShapeSaveResult.Success -> {
                    savedBaseline = params.copyOf()
                    statusIsError = false
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_saved_status, res.item.name)
                    if (afterSuccess != null) finishPendingActionIfNeeded(afterSuccess)
                }
                is ShapeSaveResult.BlockedByRlva -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_rlva_blocked)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
                is ShapeSaveResult.NotModifiable -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_readonly_hint)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
                is ShapeSaveResult.Error -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_save_failed, res.reason)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
            }
            saving = false
        }
    }

    fun openSaveAsDialog() {
        saveAsNameInput = BodyShapeEditorLogic.defaultSaveAsName(wornShapeName)
        showSaveAsDialog = true
    }

    fun executeSaveAs(shapeName: String, afterSuccess: PendingShapeLeaveAction? = null) {
        if (saving) return
        val cleanName = BodyShapeEditorLogic.sanitizeSaveAsName(shapeName) ?: return
        showSaveAsDialog = false
        saving = true
        statusMessage = null
        statusIsError = false
        scope.launch {
            when (val res = host.session.saveWornShapeAs(cleanName, params)) {
                is ShapeSaveResult.Success -> {
                    savedBaseline = params.copyOf()
                    statusIsError = false
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_saved_as_status, res.item.name)
                    if (afterSuccess != null) finishPendingActionIfNeeded(afterSuccess)
                }
                is ShapeSaveResult.BlockedByRlva -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_rlva_blocked)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
                is ShapeSaveResult.NotModifiable -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_readonly_hint)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
                is ShapeSaveResult.Error -> {
                    statusIsError = true
                    statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_save_failed, res.reason)
                    if (afterSuccess is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    pendingLeaveAction = null
                }
            }
            saving = false
        }
    }

    val panelSubtitle = when {
        wornShapeName == null -> stringResource(R.string.settings_outfits_appearance_wearing_shape_none)
        !canModifyShape -> stringResource(R.string.settings_outfits_appearance_wearing_shape_readonly, wornShapeName)
        hasUnsavedChanges -> stringResource(R.string.settings_outfits_appearance_wearing_shape_unsaved, wornShapeName)
        else -> stringResource(R.string.settings_outfits_appearance_wearing_shape, wornShapeName)
    }

    val visibleSliders = remember(selectedCategory) {
        BodyShapeEditorLogic.slidersForCategory(selectedCategory)
    }
    val saveEnabled = BodyShapeEditorLogic.canSaveInPlace(
        hasUnsavedChanges = hasUnsavedChanges,
        canModifyWornShape = canModifyShape,
        saving = saving,
    )
    val highlightSaveAs = !canModifyShape

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "shape_header") {
            ThemedToolPanel(
                title = stringResource(R.string.settings_outfits_appearance_live_shape_morphs),
                subtitle = panelSubtitle,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { executeSaveInPlace() },
                        enabled = saveEnabled,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shape_save_button"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = stringResource(
                                if (saving) R.string.settings_outfits_appearance_shape_saving
                                else R.string.settings_outfits_appearance_shape_save,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (highlightSaveAs) {
                        Button(
                            onClick = { openSaveAsDialog() },
                            enabled = !saving,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_save_as_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_appearance_shape_save_as),
                                maxLines = 1,
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = { openSaveAsDialog() },
                            enabled = !saving,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_save_as_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_appearance_shape_save_as),
                                maxLines = 1,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            if (hasUnsavedChanges) {
                                pendingLeaveAction = PendingShapeLeaveAction.ResetNeutral
                            } else {
                                applyLocalParams(VisualParams.defaultParams())
                                statusIsError = false
                                statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_reset_status)
                            }
                        },
                        enabled = !saving,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shape_reset_defaults"),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_shape_reset),
                            maxLines = 1,
                        )
                    }
                }
                if (!canModifyShape && wornShapeName != null) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_shape_readonly_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (statusIsError) cs.error else cs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("shape_status_banner"),
                    )
                }
            }
        }

        item(key = "shape_categories") {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_category_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(BodyShapeEditorLogic.categories, key = { it }) { category ->
                    val label = stringResource(BodyShapeEditorLogic.categoryLabelRes(category))
                    ThemedHudChip(
                        label = label,
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("shape_cat_chip_$category"),
                    )
                }
            }
        }

        item(key = "shape_sliders_card_$selectedCategory") {
            ThemedToolPanel(
                title = stringResource(BodyShapeEditorLogic.categoryLabelRes(selectedCategory)),
            ) {
                visibleSliders.forEachIndexed { index, spec ->
                    if (index > 0) {
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                    }
                    val value = VisualParams.readSlider(params, spec)
                    ThemedLabeledSlider(
                        label = spec.label,
                        value = value,
                        onValueChange = { applyLocalParams(VisualParams.writeSlider(params, spec, it)) },
                        valueRange = 0f..1f,
                        unit = SliderValueUnit.PERCENT,
                        sliderModifier = Modifier.testTag("shape_slider_${spec.id}"),
                    )
                }
            }
        }
    }

    if (showSaveAsDialog) {
        val pendingAfterSaveAs = pendingLeaveAction
        val canConfirmSaveAs = BodyShapeEditorLogic.sanitizeSaveAsName(saveAsNameInput) != null && !saving
        AlertDialog(
            onDismissRequest = { showSaveAsDialog = false },
            title = { Text(stringResource(R.string.settings_outfits_appearance_shape_save_as_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_shape_save_as_prompt),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = saveAsNameInput,
                        onValueChange = { saveAsNameInput = it.take(63) },
                        label = { Text(stringResource(R.string.settings_outfits_appearance_shape_name_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("shape_save_as_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { executeSaveAs(saveAsNameInput, afterSuccess = pendingAfterSaveAs) },
                    enabled = canConfirmSaveAs,
                    modifier = Modifier.testTag("shape_save_as_confirm"),
                ) {
                    Text(stringResource(R.string.settings_outfits_appearance_shape_save_as_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveAsDialog = false }) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
        )
    }

    val pendingAction = pendingLeaveAction
    if (pendingAction != null && !showSaveAsDialog) {
        AlertDialog(
            onDismissRequest = {
                pendingLeaveAction = null
                if (pendingAction is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
            },
            title = { Text(stringResource(R.string.settings_outfits_appearance_shape_unsaved_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_shape_unsaved_message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (canModifyShape) {
                            Button(
                                onClick = { executeSaveInPlace(afterSuccess = pendingAction) },
                                enabled = !saving,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("shape_unsaved_save"),
                            ) {
                                Text(stringResource(R.string.settings_outfits_appearance_shape_save))
                            }
                        }
                        OutlinedButton(
                            onClick = { openSaveAsDialog() },
                            enabled = !saving,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("shape_unsaved_save_as"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_shape_save_as))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (pendingAction) {
                            is PendingShapeLeaveAction.SwitchTab -> {
                                applyLocalParams(savedBaseline.copyOf())
                                statusIsError = false
                                statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_discarded_status)
                                pendingLeaveAction = null
                                onCompleteTabSwitch(pendingAction.targetTab)
                            }
                            PendingShapeLeaveAction.ResetNeutral -> {
                                applyLocalParams(VisualParams.defaultParams())
                                statusIsError = false
                                statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_reset_status)
                                pendingLeaveAction = null
                            }
                        }
                    },
                    modifier = Modifier.testTag("shape_unsaved_discard"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_shape_discard),
                        color = cs.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingLeaveAction = null
                        if (pendingAction is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    },
                    modifier = Modifier.testTag("shape_unsaved_cancel"),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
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
