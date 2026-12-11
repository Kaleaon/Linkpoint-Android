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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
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
 * - Tab 1: **Body Shape** (`VisualParams.EDITABLE_SLIDERS` + LLWearable v22 Save / Save As)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val activeTab = tab.coerceIn(0, 1)
    var shapeHasUnsavedChanges by remember { mutableStateOf(false) }
    var pendingTabSwitch by remember { mutableStateOf<Int?>(null) }

    fun requestTabChange(targetTab: Int) {
        if (BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = activeTab,
                targetTab = targetTab,
                bodyShapeTabIndex = 1,
                hasUnsavedChanges = shapeHasUnsavedChanges,
            )
        ) {
            pendingTabSwitch = targetTab
        } else {
            tab = targetTab
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(selectedTabIndex = activeTab, edgePadding = 8.dp) {
            Tab(
                selected = activeTab == 0,
                onClick = { requestTabChange(0) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_outfits)) },
                modifier = Modifier.testTag("outfits_tab_outfits"),
            )
            Tab(
                selected = activeTab == 1,
                onClick = { requestTabChange(1) },
                text = { Text(stringResource(R.string.settings_outfits_appearance_body_shape)) },
                modifier = Modifier.testTag("outfits_tab_shape"),
            )
        }
        when (activeTab) {
            0 -> OutfitsAndWornTab(host)
            else -> BodyShapeSlidersTab(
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
        if (current != null && current.size >= VisualParams.STANDARD_PARAM_COUNT) {
            current.copyOf()
        } else {
            VisualParams.defaultParams().also { padded ->
                if (current != null && current.isNotEmpty()) {
                    current.copyInto(padded, endIndex = minOf(current.size, padded.size))
                }
            }
        }
    }
    var savedBaseline by remember(selfId) { mutableStateOf(initialParams.copyOf()) }
    var params by remember(selfId) { mutableStateOf(initialParams.copyOf()) }
    val categories = remember { BodyShapeEditorLogic.categories }
    var selectedCategory by rememberSaveable { mutableStateOf(categories.firstOrNull() ?: "Body") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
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
                    ThemedButton(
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
                    ThemedButton(
                        onClick = { openSaveAsDialog() },
                        enabled = !saving,
                        variant = if (highlightSaveAs) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("shape_save_as_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_shape_save_as),
                            maxLines = 1,
                        )
                    }
                    ThemedButton(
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
                        variant = ThemedButtonVariant.OUTLINED,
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
                Spacer(Modifier.height(8.dp))
                ThemedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("shape_search"),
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
                items(categories, key = { it }) { category ->
                    val label = stringResource(BodyShapeEditorLogic.categoryLabelRes(category))
                    val count = grouped[category]?.size ?: 0
                    ThemedHudChip(
                        label = "$label ($count)",
                        selected = trimmedQuery.isEmpty() && selectedCategory == category,
                        onClick = {
                            selectedCategory = category
                            if (searchQuery.isNotEmpty()) searchQuery = ""
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("shape_cat_chip_$category"),
                    )
                }
            }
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
            item(key = "shape_sliders_card_${if (trimmedQuery.isNotEmpty()) "search" else selectedCategory}") {
                val categoryTitle = stringResource(BodyShapeEditorLogic.categoryLabelRes(selectedCategory))
                val panelTitle = if (trimmedQuery.isNotEmpty()) {
                    "Matches (${visibleSliders.size})"
                } else {
                    "$categoryTitle (${visibleSliders.size})"
                }
                ThemedToolPanel(title = panelTitle) {
                    visibleSliders.forEachIndexed { index, spec ->
                        if (index > 0) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                        }
                        val value = VisualParams.readSlider(params, spec)
                        ThemedLabeledSlider(
                            label = if (trimmedQuery.isNotEmpty()) "${spec.label} (${spec.category})" else spec.label,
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
                    ThemedTextField(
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
                ThemedButton(
                    onClick = { executeSaveAs(saveAsNameInput, afterSuccess = pendingAfterSaveAs) },
                    enabled = canConfirmSaveAs,
                    modifier = Modifier.testTag("shape_save_as_confirm"),
                ) {
                    Text(stringResource(R.string.settings_outfits_appearance_shape_save_as_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showSaveAsDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                ) {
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
                            ThemedButton(
                                onClick = { executeSaveInPlace(afterSuccess = pendingAction) },
                                enabled = !saving,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("shape_unsaved_save"),
                            ) {
                                Text(stringResource(R.string.settings_outfits_appearance_shape_save))
                            }
                        }
                        ThemedButton(
                            onClick = { openSaveAsDialog() },
                            enabled = !saving,
                            variant = ThemedButtonVariant.OUTLINED,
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
                ThemedButton(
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
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("shape_unsaved_discard"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_outfits_appearance_shape_discard),
                        color = cs.error,
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = {
                        pendingLeaveAction = null
                        if (pendingAction is PendingShapeLeaveAction.SwitchTab) onCancelTabSwitch()
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("shape_unsaved_cancel"),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
        )
    }
}
