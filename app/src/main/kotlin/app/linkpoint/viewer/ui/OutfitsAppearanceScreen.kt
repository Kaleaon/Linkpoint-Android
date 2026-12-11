package app.linkpoint.viewer.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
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
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant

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
 * Runs a Shape save-and-sync coroutine action at the UI boundary so disconnected states or
 * unexpected exceptions never crash the main thread while [CancellationException] still propagates.
 */
internal suspend fun executeShapeSyncAction(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save and sync your shape.",
    action: suspend () -> Boolean,
): String? = if (!isConnected) {
    disconnectedError
} else {
    try {
        action()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message?.takeIf { it.isNotBlank() } ?: "Shape sync failed."
    }
}

/**
 * Runs a BoM / avatar rebake or wearable action safely at the UI boundary without throwing
 * uncaught exceptions when disconnected.
 */
internal fun executeRebakeAction(
    isConnected: Boolean,
    disconnectedError: String = "Not connected to a grid.",
    action: () -> Unit,
): String? = if (!isConnected) {
    disconnectedError
} else {
    try {
        action()
        null
    } catch (e: Exception) {
        e.message?.takeIf { it.isNotBlank() } ?: "Rebake unavailable."
    }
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
            0 -> OutfitsAndWornTab(host = host, onOpenBodyShape = { tab = 1 })
            else -> BodyShapeSlidersTab(host = host)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutfitsAndWornTab(
    host: ViewerHost,
    onOpenBodyShape: () -> Unit,
) {
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val connState by host.session.state.collectAsState()
    val isConnected = connState == ConnectionState.CONNECTED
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
                    val err = executeRebakeAction(isConnected = isConnected) {
                        host.session.rebakeAvatarTextures()
                    }
                    if (err != null) {
                        host.session.rebakeAvatarTextures()
                        status = err
                    }
                },
                onOpenBodyShape = onOpenBodyShape,
                onStatusMessage = { status = it },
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
    val connState by host.session.state.collectAsState()
    val syncState by host.session.appearanceSyncState.collectAsState()
    val inv by host.session.inventory.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val scope = rememberCoroutineScope()
    val isConnected = connState == ConnectionState.CONNECTED
    val isSyncActive = syncState.isActive

    var params by remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        mutableStateOf(if (current != null && current.isNotEmpty()) current.copyOf() else VisualParams.defaultParams())
    }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val isWornShapeNoModify = wornShapeItem != null && !wornShapeItem.canModify
    val defaultNewShapeName = remember(wornShapeItem, wornWearables) {
        val base = wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornWearables[app.linkpoint.core.model.WearableType.SHAPE]?.name?.takeIf { it.isNotBlank() }
            ?: "My Shape"
        "$base (Edited)".take(63)
    }

    val disconnectedMessage = stringResource(R.string.settings_outfits_appearance_shape_disconnected)
    val resetLocalMessage = stringResource(R.string.settings_outfits_appearance_shape_reset_local)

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

    fun launchShapeSync(saveAsNew: Boolean, newName: String? = null) {
        if (isSyncActive) return
        localStatus = null
        localError = null
        scope.launch {
            val err = executeShapeSyncAction(
                isConnected = isConnected,
                disconnectedError = disconnectedMessage,
            ) {
                host.session.saveAndSyncShape(
                    visualParams = params.copyOf(),
                    saveAsNew = saveAsNew,
                    newShapeName = newName,
                )
            }
            if (err != null) {
                localError = err
            }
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
                subtitle = stringResource(R.string.settings_outfits_appearance_shape_subtitle),
            ) {
                val activeErrorMessage = localError ?: (syncState as? AppearanceSyncState.Failed)?.message
                val requiresSaveAsNew = (syncState as? AppearanceSyncState.Failed)?.requiresSaveAsNew == true ||
                    (isWornShapeNoModify && syncState is AppearanceSyncState.Idle && localError == null)

                when {
                    syncState is AppearanceSyncState.Uploading || syncState is AppearanceSyncState.Baking -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth().testTag("shape_sync_progress_banner"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .linkpointPoliteStatus(
                                        if (syncState is AppearanceSyncState.Uploading) {
                                            (syncState as AppearanceSyncState.Uploading).message
                                        } else {
                                            (syncState as AppearanceSyncState.Baking).message
                                        },
                                        mergeDescendants = true,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                                Text(
                                    text = if (syncState is AppearanceSyncState.Uploading) {
                                        stringResource(R.string.settings_outfits_appearance_shape_uploading)
                                    } else {
                                        stringResource(R.string.settings_outfits_appearance_shape_baking)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.primary,
                                )
                            }
                        }
                    }
                    activeErrorMessage != null -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.errorContainer.copy(alpha = 0.35f),
                            border = BorderStroke(1.dp, cs.error.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth().testTag("shape_sync_error_banner"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = cs.error)
                                Text(
                                    text = activeErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onErrorContainer,
                                    modifier = Modifier.weight(1f).linkpointPoliteStatus(),
                                )
                                if (requiresSaveAsNew) {
                                    ThemedButton(
                                        onClick = { showSaveAsDialog = true },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_error_save_as_new"),
                                        variant = ThemedButtonVariant.TEXT,
                                    ) {
                                        Text(stringResource(R.string.settings_outfits_appearance_save_as_new_shape))
                                    }
                                } else {
                                    ThemedButton(
                                        onClick = { launchShapeSync(saveAsNew = false) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_sync_retry_button"),
                                        variant = ThemedButtonVariant.TEXT,
                                    ) {
                                        Text(stringResource(R.string.settings_outfits_appearance_retry))
                                    }
                                }
                            }
                        }
                    }
                    !isConnected -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.errorContainer.copy(alpha = 0.25f),
                            border = BorderStroke(1.dp, cs.error.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("shape_disconnected_banner"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = cs.error)
                                Text(
                                    text = disconnectedMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onErrorContainer,
                                    modifier = Modifier.weight(1f).linkpointPoliteStatus(),
                                )
                            }
                        }
                    }
                    syncState is AppearanceSyncState.Succeeded -> {
                        val succeeded = syncState as AppearanceSyncState.Succeeded
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("shape_sync_success_banner"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .linkpointPoliteStatus(succeeded.message, mergeDescendants = true),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp), tint = cs.primary)
                                Text(
                                    text = succeeded.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                )
                            }
                        }
                    }
                    requiresSaveAsNew -> {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth().testTag("shape_no_modify_banner"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_appearance_shape_no_modify_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedButton(
                        onClick = {
                            applyParams(VisualParams.defaultParams())
                            localError = null
                            localStatus = resetLocalMessage
                        },
                        enabled = !isSyncActive,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(R.string.settings_outfits_appearance_reset_neutral)) }
                    ThemedButton(
                        onClick = { launchShapeSync(saveAsNew = false) },
                        enabled = !isSyncActive,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("shape_sync_grid"),
                    ) {
                        if (isSyncActive) {
                            CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        } else {
                            Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settings_outfits_appearance_sync_to_grid))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = { showSaveAsDialog = true },
                        enabled = !isSyncActive,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_save_as_new"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settings_outfits_appearance_save_as_new_shape))
                    }
                }

                localStatus?.let {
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

    if (showSaveAsDialog) {
        SaveShapeAsDialog(
            host = host,
            initialName = defaultNewShapeName,
            onDismiss = { showSaveAsDialog = false },
            onSave = { chosenName ->
                showSaveAsDialog = false
                launchShapeSync(saveAsNew = true, newName = chosenName)
            },
        )
    }
}
