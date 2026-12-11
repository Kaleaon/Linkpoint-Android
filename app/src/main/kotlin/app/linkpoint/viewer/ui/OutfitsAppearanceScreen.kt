package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.launch

/**
 * **Outfits & Body Shape Studio**:
 * - Tab 0: **Outfits & Worn** (`My Outfits` 1-tap Wear/Add + `Current Outfit` live Detach)
 * - Tab 1: **Body Shape** (`VisualParams.EDITABLE_SLIDERS` + Sync Shape to Grid)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val activeTab = tab.coerceIn(0, 1)
    Column(modifier = modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(selectedTabIndex = activeTab, edgePadding = 8.dp) {
            Tab(
                selected = activeTab == 0,
                onClick = { tab = 0 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_outfits)) },
                modifier = Modifier.testTag("outfits_tab_outfits"),
            )
            Tab(
                selected = activeTab == 1,
                onClick = { tab = 1 },
                text = { Text(stringResource(R.string.settings_outfits_appearance_body_shape)) },
                modifier = Modifier.testTag("outfits_tab_shape"),
            )
        }
        when (activeTab) {
            0 -> OutfitsAndWornTab(host)
            else -> BodyShapeSlidersTab(host)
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
private fun BodyShapeSlidersTab(host: ViewerHost) {
    val selfId = host.session.selfId
    var params by remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        val initial = if (current != null && current.size >= VisualParams.STANDARD_PARAM_COUNT) {
            current.copyOf()
        } else {
            VisualParams.defaultParams().also { padded ->
                if (current != null && current.isNotEmpty()) {
                    current.copyInto(padded, endIndex = minOf(current.size, padded.size))
                }
            }
        }
        mutableStateOf(initial)
    }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    val categories = remember { VisualParams.SHAPE_CATEGORIES }
    var selectedCategory by rememberSaveable { mutableStateOf(categories.firstOrNull() ?: "Body") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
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
    val trimmedQuery = searchQuery.trim()
    val visibleSliders = remember(selectedCategory, trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            VisualParams.EDITABLE_SLIDERS.filter { spec ->
                spec.label.contains(trimmedQuery, ignoreCase = true) ||
                    spec.category.contains(trimmedQuery, ignoreCase = true)
            }
        } else {
            grouped[selectedCategory].orEmpty()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "shape_header") {
            ThemedToolPanel(
                title = "Live Shape Morphs",
                subtitle = "Edits all ${VisualParams.EDITABLE_SLIDERS.size} Second Life shape parameters & syncs 249-byte VisualParams to the grid",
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
                            val wirePayload = if (params.size >= VisualParams.STANDARD_PARAM_COUNT) {
                                params
                            } else {
                                VisualParams.defaultParams().also { padded ->
                                    params.copyInto(padded, endIndex = minOf(params.size, padded.size))
                                }
                            }
                            host.session.syncAvatarAppearance(wirePayload)
                            syncStatus = "Synced body shape to grid"
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_sync_grid"),
                    ) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settings_outfits_appearance_sync_to_grid))
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput).testTag("shape_search"),
                    singleLine = true,
                    placeholder = { Text("Search ${VisualParams.EDITABLE_SLIDERS.size} shape sliders…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    } else {
                        null
                    },
                )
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
        item(key = "shape_category_chips") {
            LazyRow(
                modifier = Modifier.fillMaxWidth().testTag("shape_category_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(categories, key = { it }) { category ->
                    val count = grouped[category]?.size ?: 0
                    FilterChip(
                        selected = trimmedQuery.isEmpty() && selectedCategory == category,
                        onClick = {
                            selectedCategory = category
                            if (searchQuery.isNotEmpty()) searchQuery = ""
                        },
                        label = { Text("$category ($count)") },
                        modifier = Modifier.testTag("shape_cat_chip_$category"),
                    )
                }
            }
        }
        item(key = "shape_cat_title") {
            val heading = if (trimmedQuery.isNotEmpty()) {
                "Matches (${visibleSliders.size})"
            } else {
                "$selectedCategory (${visibleSliders.size})"
            }
            ThemedSectionTitle(heading)
        }
        if (visibleSliders.isEmpty()) {
            item(key = "shape_empty_search") {
                Text(
                    text = "No shape sliders match \"$trimmedQuery\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        } else {
            items(visibleSliders, key = { it.id }) { spec ->
                val value = VisualParams.readSlider(params, spec)
                ThemedLabeledSlider(
                    label = if (trimmedQuery.isNotEmpty()) "${spec.label} (${spec.category})" else spec.label,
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
