package app.linkpoint.viewer.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedTextField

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

@OptIn(ExperimentalLayoutApi::class)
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
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Folder, contentDescription = "Folder", tint = cs.primary)
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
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
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfit_wear_${folder.id}"),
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
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfit_add_${folder.id}"),
                        )
                        IconButton(
                            onClick = { renameTarget = folder },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("outfit_rename_${folder.id}"),
                        ) {
                            Icon(Icons.Filled.Edit, contentDescription = "Rename outfit", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { deleteTarget = folder },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("outfit_delete_${folder.id}"),
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete outfit", tint = cs.error, modifier = Modifier.size(18.dp))
                        }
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
                            val targetId = item.assetId ?: item.id
                            val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                            val ok = host.session.detachInventoryItem(targetId, pointName)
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
                ThemedButton(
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
                ThemedButton(onClick = { deleteTarget = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        )
    }
}

@Composable
private fun BodyShapeSlidersTab(host: ViewerHost) {
    val selfId = host.session.selfId
    val appearanceVersion by host.session.scene.avatarAppearanceVersion.collectAsState()
    val hoverHeight by host.localHoverHeight.collectAsState()
    val liveAppearance = remember(selfId, appearanceVersion) {
        host.session.scene.avatarAppearance(selfId)
    }
    val hasServerParams = liveAppearance?.serverVisualParamsReceived == true &&
        liveAppearance.visualParams.isNotEmpty()
    var params by remember(selfId) {
        val current = liveAppearance?.visualParams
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
    LaunchedEffect(selfId, liveAppearance?.revision) {
        val incoming = liveAppearance?.visualParams
        if (incoming != null && incoming.isNotEmpty() && !params.contentEquals(incoming)) {
            params = incoming.copyOf()
        }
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
                authoritative = false,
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
                subtitle = if (hasServerParams) {
                    "Edits all ${VisualParams.EDITABLE_SLIDERS.size} Second Life shape parameters & syncs ${VisualParams.STANDARD_PARAM_COUNT}-byte VisualParams to the grid"
                } else {
                    "Waiting for server AvatarAppearance before enabling grid sync"
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedButton(
                        onClick = {
                            applyParams(VisualParams.defaultParams())
                            syncStatus = "Reset local shape sliders"
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(R.string.settings_outfits_appearance_reset_neutral)) }
                    ThemedButton(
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
                        enabled = hasServerParams,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_sync_grid"),
                    ) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settings_outfits_appearance_sync_to_grid))
                    }
                }
                Spacer(Modifier.height(8.dp))
                ThemedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput).testTag("shape_search"),
                    singleLine = true,
                    placeholder = {
                        Text(
                            pluralStringResource(
                                R.plurals.settings_outfits_appearance_shape_search_placeholder,
                                VisualParams.EDITABLE_SLIDERS.size,
                                VisualParams.EDITABLE_SLIDERS.size,
                            ),
                        )
                    },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.settings_outfits_appearance_shape_search_clear_cd),
                                    modifier = Modifier.size(18.dp),
                                )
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
        item(key = "shape_hover_height") {
            ThemedToolPanel(
                title = "Hover Height",
                subtitle = "Adjusts ground clearance via AgentPreferences without modifying shape bytes",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.world_quick_prefs_hover_height,
                            String.format(Locale.US, "%+.2f m", hoverHeight),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                    )
                    ThemedButton(
                        onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                        enabled = abs(hoverHeight) > 0.004f,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shape_hover_reset"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(R.string.world_quick_prefs_reset_0_00m))
                    }
                }
                ThemedLabeledSlider(
                    label = "Hover Height",
                    value = hoverHeight,
                    onValueChange = { next ->
                        val snapped = if (abs(next) < 0.015f) 0f else next
                        host.setLocalHoverHeight(snapped)
                    },
                    valueRange = -0.50f..0.50f,
                    unit = SliderValueUnit.METERS,
                    valueFormatter = { String.format(Locale.US, "%+.2f m", it) },
                    showHeader = false,
                    sliderModifier = Modifier.testTag("shape_hover_slider"),
                )
            }
        }
        item(key = "shape_category_chips") {
            LazyRow(
                modifier = Modifier.fillMaxWidth().testTag("shape_category_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(categories, key = { it }) { category ->
                    val count = grouped[category]?.size ?: 0
                    ThemedChip(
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
                    text = stringResource(R.string.settings_outfits_appearance_shape_search_empty, trimmedQuery),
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
