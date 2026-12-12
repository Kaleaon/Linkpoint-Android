package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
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
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Resolve the worn attachment point label (e.g. `"Chest"` or `"HUD Top Right"`) for a COF
 * attachment item by correlating its inventory UUID against live scene objects via `AttachItemID`.
 * Falls back to [fallback] (`"Attachment"`) when the scene object has not arrived yet.
 */
internal fun resolveWornAttachmentLabel(
    item: InventoryItem,
    scene: SceneStore,
    fallback: String,
): String {
    val targetId = item.assetId ?: item.id
    val liveObj =
        scene.findByAttachItemId(targetId)
            ?: if (item.id != targetId) scene.findByAttachItemId(item.id) else null
    val pt = liveObj?.attachmentPoint ?: 0
    return if (pt > 0) AttachmentPoints.nameOf(pt) else fallback
}

/**
 * Runs an outfit Wear/Add coroutine action at the UI boundary so recoverable inventory or network
 * failures surface a clean status message instead of crashing uncaught on the main thread.
 */
internal suspend fun executeOutfitWearAction(
    folderName: String,
    replace: Boolean,
    action: suspend () -> Any,
): String =
    try {
        when (val res = action()) {
            is OutfitActionResult -> {
                InventoryActionLogic.formatOutfitActionResult(res) {
                    if (replace) "Wearing $folderName" else "Added $folderName"
                }
            }

            true -> {
                if (replace) "Wearing $folderName" else "Added $folderName"
            }

            false -> {
                "Blocked by RLVa"
            }

            else -> {
                if (replace) "Could not wear $folderName" else "Could not add $folderName"
            }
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
): String? =
    try {
        fetch()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message?.takeIf { it.isNotBlank() } ?: fallbackError
    }

/**
 * Batches the Current Outfit and My Outfits folder fetches into a single `FetchInventoryDescendents2`
 * request. When [loadedFolders] is provided, already-loaded folders are skipped; when `null`, all
 * non-null folders are refreshed.
 */
internal suspend fun fetchOutfitScreenFolders(
    cofId: UUID?,
    myOutfitsId: UUID?,
    loadedFolders: Set<UUID>?,
    fallbackError: String = "Could not load outfit folders.",
    fetchFolders: suspend (List<UUID>) -> Unit,
): String? {
    val folderIds =
        buildList {
            if (cofId != null && (loadedFolders == null || cofId !in loadedFolders)) add(cofId)
            if (myOutfitsId != null && (loadedFolders == null || myOutfitsId !in loadedFolders)) add(myOutfitsId)
        }
    if (folderIds.isEmpty()) return null
    return executeInventoryFolderFetch(fallbackError) {
        fetchFolders(folderIds)
    }
}

/**
 * Runs a Shape save-and-sync coroutine action at the UI boundary so disconnected states or
 * unexpected exceptions never crash the main thread while [CancellationException] still propagates.
 */
internal suspend fun executeShapeSyncAction(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save and sync your shape.",
    action: suspend () -> Boolean,
): String? =
    if (!isConnected) {
        disconnectedError
    } else {
        try {
            val _ = action()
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
): String? =
    if (!isConnected) {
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
 * **Outfits & Appearance Editor**:
 * - Tab 0: **Outfits & Worn** (`My Outfits` 1-tap Wear/Add + `Current Outfit` live Detach)
 * - Tab 1: **Body Shape** (`VisualParams.EDITABLE_SLIDERS` + LLWearable v22 Save / Save As)
 * - Tab 2: **Appearance** (Body Shape, Skin, Hair, Eyes, and worn Clothing/BoM layers)
 * - Tab 3: **Body Shape Studio** (Reactive live-preview shape morphs + 3D world overlay)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val outfitEntries = remember { host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_OUTFITS) }
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OUTFITS] ?: "outfits"
    var shapeHasUnsavedChanges by remember { mutableStateOf(false) }
    var pendingTabSwitch by remember { mutableStateOf<Int?>(null) }

    val activeTabIndex = outfitEntries.indexOfFirst { it.id == activeSubView }.coerceAtLeast(0)
    val bodyShapeTabIndex = outfitEntries.indexOfFirst { it.id == "shape" }.coerceAtLeast(0)

    fun requestSubViewChange(targetId: String) {
        val targetIndex = outfitEntries.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        if (BodyShapeEditorLogic.shouldPromptOnTabSwitch(
                currentTab = activeTabIndex,
                targetTab = targetIndex,
                bodyShapeTabIndex = bodyShapeTabIndex,
                hasUnsavedChanges = shapeHasUnsavedChanges,
            )
        ) {
            pendingTabSwitch = targetIndex
        } else {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, targetId)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        ThemedSegmentedSubViewBar(
            entries = outfitEntries,
            selectedId = activeSubView,
            onSelect = { requestSubViewChange(it) },
            labelProvider = { entry ->
                when (entry.id) {
                    "outfits" -> stringResource(R.string.settings_outfits_appearance_outfits)
                    "shape" -> stringResource(R.string.settings_outfits_appearance_shape_tab)
                    "appearance" -> stringResource(R.string.settings_outfits_appearance_body_shape)
                    else -> stringResource(R.string.settings_outfits_appearance_body_shape_studio)
                }
            },
            testTagProvider = { entry ->
                when (entry.id) {
                    "outfits" -> "outfits_tab_outfits"
                    "shape" -> "outfits_tab_shape"
                    "appearance" -> "outfits_tab_appearance"
                    else -> "outfits_tab_shape_studio"
                }
            },
        )
        when (activeSubView) {
            "outfits" -> {
                OutfitsAndWornTab(
                    host = host,
                    onOpenBodyShape = { host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "shape") },
                )
            }

            "shape" -> {
                BodyShapeSlidersTab(
                    host = host,
                    pendingTabSwitch = pendingTabSwitch,
                    onDirtyChanged = { shapeHasUnsavedChanges = it },
                    onCompleteTabSwitch = { targetIndex ->
                        pendingTabSwitch = null
                        shapeHasUnsavedChanges = false
                        val targetId = outfitEntries.getOrNull(targetIndex)?.id ?: "outfits"
                        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, targetId)
                    },
                    onCancelTabSwitch = { pendingTabSwitch = null },
                )
            }

            "appearance" -> {
                AppearanceEditorTab(host)
            }

            else -> {
                BodyShapeStudioTab(host)
            }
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
            val fetchError =
                fetchOutfitScreenFolders(
                    cofId = cofId,
                    myOutfitsId = myOutfitsId,
                    loadedFolders = inv.loaded,
                    fallbackError = "Could not load outfit folders.",
                    fetchFolders = host.session::fetchInventoryFolders,
                )
            if (fetchError != null) status = fetchError
        } finally {
            loading = false
        }
    }

    val wornItems = cofId?.let { inv.items[it] }.orEmpty()
    val wornWearablesList =
        remember(wornWearables) {
            wornWearables.entries
                .sortedBy { it.key.code }
                .flatMap { it.value }
        }
    val wornWearableItemIds =
        remember(wornWearablesList) {
            wornWearablesList.map { it.itemId }.toSet()
        }
    val wornAttachments =
        remember(inv, wornItems, wornWearableItemIds) {
            wornItems.filter { item ->
                val effType = inv.effectiveAssetType(item)
                val targetId = inv.linkTargetId(item)
                effType != InventoryActionLogic.ASSET_LINK_FOLDER &&
                    item.id !in wornWearableItemIds &&
                    targetId !in wornWearableItemIds &&
                    (item.assetId == null || item.assetId !in wornWearableItemIds) &&
                    !InventoryActionLogic.isWearable(inv, item) &&
                    !host.session.isWearableItem(item, inv)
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
                        modifier =
                            Modifier
                                .defaultMinSize(
                                    minWidth = 48.dp,
                                    minHeight = 48.dp,
                                ).testTag("outfits_save_as_button"),
                    ) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = "Save current outfit",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                loading = true
                                try {
                                    val fetchError =
                                        fetchOutfitScreenFolders(
                                            cofId = cofId,
                                            myOutfitsId = myOutfitsId,
                                            loadedFolders = null,
                                            fallbackError = "Could not refresh outfit folders.",
                                            fetchFolders = host.session::fetchInventoryFolders,
                                        )
                                    if (fetchError != null) status = fetchError
                                } finally {
                                    loading = false
                                }
                            }
                        },
                        modifier =
                            Modifier
                                .defaultMinSize(
                                    minWidth = 48.dp,
                                    minHeight = 48.dp,
                                ).testTag("outfits_refresh_button"),
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = "Refresh outfits",
                            modifier = Modifier.size(18.dp),
                        )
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
                        Text(
                            stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders),
                            style = MaterialTheme.typography.labelMedium,
                        )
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
                    val err =
                        executeRebakeAction(isConnected = isConnected) {
                            host.session.rebakeAvatarTextures()
                        }
                    if (err != null) {
                        host.session.rebakeAvatarTextures()
                        status = err
                    }
                },
                onTakeOffWearable = { slot, itemName ->
                    val res = host.session.takeOffWearableResult(slot)
                    status = InventoryActionLogic.formatOutfitActionResult(res) { "Took off $itemName" }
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
                    @OptIn(ExperimentalLayoutApi::class)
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
                            accessibilityLabel =
                                AccessibleControlsDefaults.formatEntityActionLabel(
                                    "Wear",
                                    folder.name,
                                ),
                            onClick = {
                                scope.launch {
                                    status =
                                        executeOutfitWearAction(folder.name, replace = true) {
                                            host.session.wearOutfitFolderResult(folder.id, replace = true)
                                        }
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfit_wear_${folder.id}"),
                        )
                        ThemedHudChip(
                            label = "Add",
                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel("Add", folder.name),
                            onClick = {
                                scope.launch {
                                    status =
                                        executeOutfitWearAction(folder.name, replace = false) {
                                            host.session.wearOutfitFolderResult(folder.id, replace = false)
                                        }
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfit_add_${folder.id}"),
                        )
                        ThemedEntityIconButton(
                            icon = Icons.Filled.Edit,
                            actionLabel = "Rename outfit",
                            entityName = folder.name,
                            iconSize = 18.dp,
                            onClick = { renameTarget = folder },
                            modifier =
                                Modifier
                                    .defaultMinSize(
                                        minWidth = 48.dp,
                                        minHeight = 48.dp,
                                    ).testTag("outfit_rename_${folder.id}"),
                        )
                        ThemedEntityIconButton(
                            icon = Icons.Filled.Delete,
                            actionLabel = "Delete outfit",
                            entityName = folder.name,
                            tint = cs.error,
                            iconSize = 18.dp,
                            onClick = { deleteTarget = folder },
                            modifier =
                                Modifier
                                    .defaultMinSize(
                                        minWidth = 48.dp,
                                        minHeight = 48.dp,
                                    ).testTag("outfit_delete_${folder.id}"),
                        )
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
                    if (cofId ==
                        null
                    ) {
                        "Current Outfit Folder not available yet."
                    } else {
                        "No wearables or attachments currently worn."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        items(wornWearablesList, key = { "worn_wearable_${it.wearableType.code}_${it.itemId}" }) { worn ->
            val label = worn.name.ifBlank { worn.wearableType.label }
            val isRequiredBodyPart = worn.isMandatoryBodyPart
            val slotLayers = wornWearables[worn.wearableType].orEmpty()
            val layerIndex = slotLayers.indexOfFirst { it.itemId == worn.itemId }
            val slotSubtitle =
                when {
                    isRequiredBodyPart -> "${worn.wearableType.label} · Required body part"
                    slotLayers.size > 1 && layerIndex >= 0 -> "${worn.wearableType.label} · Layer ${layerIndex + 1}"
                    else -> worn.wearableType.label
                }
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
                            text = slotSubtitle,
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
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel("Take Off", label),
                        onClick = {
                            val ok = host.session.takeOffWearableItem(worn.itemId)
                            status = if (ok) "Took off $label" else "Cannot remove ${worn.wearableType.label}"
                        },
                        modifier =
                            Modifier
                                .defaultMinSize(
                                    minHeight = 48.dp,
                                ).testTag("worn_takeoff_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                    )
                }
            }
        }
        items(wornAttachments, key = { "worn_${it.id}" }) { item ->
            val fallbackLabel = stringResource(R.string.settings_outfits_appearance_attachment)
            val resolvedSlotLabel = resolveWornAttachmentLabel(item, host.session.scene, fallbackLabel)
            val resolvedPointName = if (resolvedSlotLabel != fallbackLabel) resolvedSlotLabel.lowercase() else ""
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
                            text = resolvedSlotLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("cof_attachment_slot_${item.id}"),
                        )
                    }
                    ThemedHudChip(
                        label = "Take Off",
                        icon = Icons.Filled.RemoveCircleOutline,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel("Take Off", item.name),
                        onClick = {
                            val targetId = inv.linkTargetId(item)
                            val pointName =
                                resolvedPointName.ifEmpty {
                                    host.session.resolveAttachmentPointName(targetId).orEmpty()
                                }
                            val res = host.session.detachInventoryItemResult(targetId, pointName)
                            status = InventoryActionLogic.formatOutfitActionResult(res) { "Detached ${item.name}" }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("cof_detach_${item.id}"),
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
                val target = pendingRename
                renameTarget = null
                scope.launch {
                    try {
                        val res = host.session.renameInventoryFolderResult(target.id, newName)
                        status = InventoryActionLogic.formatOutfitActionResult(res) { "Renamed outfit to \"$newName\"" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status = e.message?.takeIf { it.isNotBlank() } ?: "Could not rename outfit"
                    }
                }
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
                        val target = pendingDelete
                        deleteTarget = null
                        scope.launch {
                            try {
                                val res = host.session.deleteInventoryFolderResult(target.id)
                                status =
                                    InventoryActionLogic.formatOutfitActionResult(
                                        res,
                                    ) { "Deleted outfit \"${target.name}\"" }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                status =
                                    e.message?.takeIf { it.isNotBlank() }
                                        ?: "Could not delete outfit \"${target.name}\""
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("delete_outfit_confirm"),
                ) { Text(stringResource(R.string.settings_outfits_appearance_delete_2)) }
            },
            dismissButton = {
                ThemedButton(onClick = {
                    deleteTarget = null
                }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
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

    val initialParams =
        remember(selfId) {
            val current =
                host.session.scene
                    .avatarAppearance(selfId)
                    ?.visualParams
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

    val wornShape = wornWearables[WearableType.SHAPE]?.lastOrNull()
    val wornShapeItem = remember(wornShape, inv) { host.session.wornShapeItem() }
    val canModifyShape = remember(wornShapeItem) { host.session.canModifyWornShape() }
    val wornShapeName =
        wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornShape?.name?.takeIf { it.isNotBlank() }
    val hasUnsavedChanges =
        remember(params, savedBaseline) {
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
            is PendingShapeLeaveAction.SwitchTab -> {
                onCompleteTabSwitch(action.targetTab)
            }

            PendingShapeLeaveAction.ResetNeutral -> {
                applyLocalParams(VisualParams.defaultParams())
                statusIsError = false
                statusMessage = ctx.getString(R.string.settings_outfits_appearance_shape_reset_status)
            }

            null -> {}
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
                    statusMessage =
                        ctx.getString(R.string.settings_outfits_appearance_shape_saved_status, res.item.name)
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

    fun executeSaveAs(
        shapeName: String,
        afterSuccess: PendingShapeLeaveAction? = null,
    ) {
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
                    statusMessage =
                        ctx.getString(R.string.settings_outfits_appearance_shape_saved_as_status, res.item.name)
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

    val panelSubtitle =
        when {
            wornShapeName == null -> {
                stringResource(R.string.settings_outfits_appearance_wearing_shape_none)
            }

            !canModifyShape -> {
                stringResource(
                    R.string.settings_outfits_appearance_wearing_shape_readonly,
                    wornShapeName,
                )
            }

            hasUnsavedChanges -> {
                stringResource(
                    R.string.settings_outfits_appearance_wearing_shape_unsaved,
                    wornShapeName,
                )
            }

            else -> {
                stringResource(R.string.settings_outfits_appearance_wearing_shape, wornShapeName)
            }
        }

    val grouped = remember { VisualParams.EDITABLE_SLIDERS.groupBy { it.category } }
    val trimmedQuery = searchQuery.trim()
    val visibleSliders =
        remember(selectedCategory, trimmedQuery) {
            if (trimmedQuery.isNotEmpty()) {
                VisualParams.EDITABLE_SLIDERS.filter { spec ->
                    spec.label.contains(trimmedQuery, ignoreCase = true) ||
                        spec.category.contains(trimmedQuery, ignoreCase = true)
                }
            } else {
                grouped[selectedCategory].orEmpty()
            }
        }
    val saveEnabled =
        BodyShapeEditorLogic.canSaveInPlace(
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
                        modifier =
                            Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_save_button"),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text =
                                stringResource(
                                    if (saving) {
                                        R.string.settings_outfits_appearance_shape_saving
                                    } else {
                                        R.string.settings_outfits_appearance_shape_save
                                    },
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = { openSaveAsDialog() },
                        enabled = !saving,
                        variant = if (highlightSaveAs) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        modifier =
                            Modifier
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
                        modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_reset_defaults"),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_shape_reset),
                            maxLines = 1,
                        )
                    }
                }
                ThemedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier =
                        Modifier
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
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon =
                        if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription =
                                            stringResource(
                                                R.string.settings_outfits_appearance_shape_search_clear_cd,
                                            ),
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
                        modifier =
                            Modifier
                                .linkpointPoliteStatus()
                                .testTag("shape_status_banner"),
                    )
                }
            }
        }
        item(key = "shape_categories") {
            LazyRow(
                modifier =
                    Modifier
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
                        modifier =
                            Modifier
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
                val panelTitle =
                    if (trimmedQuery.isNotEmpty()) {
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
                        modifier =
                            Modifier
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
                                modifier =
                                    Modifier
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
                            modifier =
                                Modifier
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
                                statusMessage =
                                    ctx.getString(R.string.settings_outfits_appearance_shape_discarded_status)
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

@Composable
private fun BodyShapeStudioTab(host: ViewerHost) {
    BodyShapeStudioContent(
        host = host,
        onOpenLivePreview = {
            host.requestAppNavigation(
                tab = "WORLD",
                worldTool = "BODY_SHAPE",
                zenMode = false,
            )
        },
    )
}

@Composable
private fun AppearanceEditorTab(host: ViewerHost) {
    val selfId = host.session.selfId
    val ctx = LocalContext.current
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val appearanceVersion by host.session.scene.avatarAppearanceVersion
        .collectAsState()
    val hoverHeight by host.localHoverHeight.collectAsState()
    val liveAppearance =
        remember(selfId, appearanceVersion) {
            host.session.scene.avatarAppearance(selfId)
        }
    val connState by host.session.state.collectAsState()
    val syncState by host.session.appearanceSyncState.collectAsState()
    val wornWearables by host.session.wornWearables.collectAsState()
    val inv by host.session.inventory.collectAsState()
    val caps by host.session.capabilities.collectAsState()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val isConnected = connState == ConnectionState.CONNECTED
    val isSyncActive = syncState.isActive
    val disconnectedMessage = stringResource(R.string.settings_outfits_appearance_shape_disconnected)

    val baseSlots =
        remember {
            listOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES)
        }
    val availableSlots =
        remember(wornWearables) {
            val wornClothing =
                wornWearables.entries
                    .asSequence()
                    .filter { (slot, layers) -> !slot.isBodyPart && layers.isNotEmpty() }
                    .map { it.key }
                    .sortedBy { it.code }
                    .toList()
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
        val current = liveAppearance?.visualParams
        val initial =
            if (current != null && current.size >= VisualParams.STANDARD_PARAM_COUNT) {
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
    var params by remember(selfId) { mutableStateOf(savedVisualParams.copyOf()) }
    LaunchedEffect(selfId, liveAppearance?.revision) {
        val incoming = liveAppearance?.visualParams
        if (incoming != null && incoming.isNotEmpty() && dirtySlots.isEmpty() && !params.contentEquals(incoming)) {
            val normalized =
                if (incoming.size >= VisualParams.STANDARD_PARAM_COUNT) {
                    incoming.copyOf()
                } else {
                    VisualParams.defaultParams().also { padded ->
                        incoming.copyInto(padded, endIndex = minOf(incoming.size, padded.size))
                    }
                }
            savedVisualParams = normalized
            params = normalized.copyOf()
        }
    }
    val shapeCategories = remember { VisualParams.SHAPE_CATEGORIES }
    var selectedShapeCategory by rememberSaveable { mutableStateOf(shapeCategories.firstOrNull() ?: "Body") }
    var shapeSearchQuery by rememberSaveable { mutableStateOf("") }

    var loadingWearable by remember { mutableStateOf(false) }
    var savingWearable by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showSaveCopyDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var copyNameDraft by remember { mutableStateOf("") }
    var pickingTextureSlot by remember { mutableStateOf<WearableTextureSlotSpec?>(null) }
    var manualTextureUuid by remember { mutableStateOf("") }

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val defaultNewShapeName =
        remember(wornShapeItem, wornWearables) {
            val base =
                wornShapeItem?.name?.takeIf { it.isNotBlank() }
                    ?: wornWearables[WearableType.SHAPE]?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                    ?: "My Shape"
            "$base (Edited)".take(63)
        }

    DisposableEffect(host.session) {
        onDispose {
            if (dirtySlots.isEmpty()) {
                host.session.setAppearanceEditingDirty(false)
            }
        }
    }

    val wornEntry = wornWearables[selectedSlot]?.lastOrNull()
    val wornAssetId = wornEntry?.assetId

    LaunchedEffect(selectedSlot, wornAssetId) {
        if (selectedSlot in dirtySlots) return@LaunchedEffect
        loadingWearable = true
        errorMessage = null
        val loaded =
            try {
                host.session.fetchWornWearable(selectedSlot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        val effective =
            loaded ?: LLWearable.createDefault(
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

    val activeWearable =
        draftBySlot[selectedSlot]
            ?: savedBySlot[selectedSlot]
            ?: LLWearable.createDefault(
                wearableType = selectedSlot,
                name = wornEntry?.name?.ifBlank { selectedSlot.label } ?: selectedSlot.label,
                seedVisualParams = params,
            )
    val isSlotDirty = selectedSlot in dirtySlots
    val hasUpdateCap = !caps["UpdateWearableAgentInventory"].isNullOrBlank()
    val hasShapeUpdateCap = !caps["UpdateAgentInventory"].isNullOrBlank()
    val canModify = wornEntry != null && host.session.canModifyWearable(selectedSlot)
    val canSaveInPlace =
        wornEntry != null && canModify &&
            (hasUpdateCap || (selectedSlot == WearableType.SHAPE && hasShapeUpdateCap))

    fun applyPreview(
        nextWearable: LLWearable,
        nextParams: ByteArray,
    ) {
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
                authoritative = false,
            )
        }
    }

    fun launchShapeSync(
        saveAsNew: Boolean,
        newName: String? = null,
    ) {
        if (isSyncActive || savingWearable) return
        statusMessage = null
        errorMessage = null
        savingWearable = true
        scope.launch {
            try {
                var syncedOk = false
                val err =
                    executeShapeSyncAction(
                        isConnected = isConnected,
                        disconnectedError = disconnectedMessage,
                    ) {
                        syncedOk =
                            host.session.saveAndSyncShape(
                                visualParams = params.copyOf(),
                                saveAsNew = saveAsNew,
                                newShapeName = newName,
                            )
                        syncedOk
                    }
                if (err != null) {
                    errorMessage = err
                } else if (syncedOk) {
                    savedBySlot = savedBySlot + (WearableType.SHAPE to activeWearable)
                    savedVisualParams = params.copyOf()
                    dirtySlots = dirtySlots - WearableType.SHAPE
                    if (dirtySlots.isEmpty()) {
                        host.session.setAppearanceEditingDirty(false)
                    }
                }
            } finally {
                savingWearable = false
            }
        }
    }

    fun discardCurrentSlot() {
        val restored =
            savedBySlot[selectedSlot] ?: LLWearable.createDefault(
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
    val trimmedShapeQuery = shapeSearchQuery.trim()
    val visibleShapeSliders =
        remember(selectedShapeCategory, trimmedShapeQuery) {
            if (trimmedShapeQuery.isNotEmpty()) {
                VisualParams.EDITABLE_SLIDERS.filter { spec ->
                    spec.label.contains(trimmedShapeQuery, ignoreCase = true) ||
                        spec.category.contains(trimmedShapeQuery, ignoreCase = true)
                }
            } else {
                groupedSliders[selectedShapeCategory].orEmpty()
            }
        }
    val textureSlots = remember(selectedSlot) { VisualParams.textureSlotsFor(selectedSlot) }
    val inventoryTextures =
        remember(inv.items) {
            inv.items.values
                .asSequence()
                .flatten()
                .filter { it.assetType == 0 && it.assetId != null }
                .distinctBy { it.assetId }
                .sortedBy { it.name.lowercase() }
                .toList()
        }
    val textureNameByAssetId =
        remember(inventoryTextures) {
            inventoryTextures.associate { it.assetId!! to it.name }
        }

    val wearableDisplayName =
        activeWearable.name.ifBlank {
            wornEntry?.name?.ifBlank { selectedSlot.label }
                ?: selectedSlot.label
        }
    val cardTitle =
        if (canModify) {
            stringResource(R.string.settings_outfits_appearance_editable_title, wearableDisplayName)
        } else {
            stringResource(R.string.settings_outfits_appearance_readonly_title, wearableDisplayName)
        }
    val subtitleText =
        when {
            savingWearable || isSyncActive -> {
                stringResource(R.string.settings_outfits_appearance_saving_wearable)
            }

            loadingWearable -> {
                stringResource(R.string.settings_outfits_appearance_loading_wearable)
            }

            errorMessage != null -> {
                errorMessage!!
            }

            isSlotDirty -> {
                stringResource(R.string.settings_outfits_appearance_unsaved_changes)
            }

            statusMessage != null -> {
                statusMessage!!
            }

            !canModify -> {
                stringResource(R.string.settings_outfits_appearance_no_modify_hint)
            }

            !hasUpdateCap && !(selectedSlot == WearableType.SHAPE && hasShapeUpdateCap) -> {
                stringResource(R.string.settings_outfits_appearance_copy_only_hint)
            }

            else -> {
                stringResource(R.string.settings_outfits_appearance_saved)
            }
        }

    Box(Modifier.fillMaxSize()) {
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
                            shape = LocalLinkpointLook.current.chipShape,
                            color = if (isSelected) cs.primaryContainer else cs.surfaceContainer,
                            contentColor = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            border = if (isSelected) null else BorderStroke(1.dp, cs.outlineVariant),
                            modifier =
                                Modifier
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
                    shape = MaterialTheme.shapes.small,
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
                                    color =
                                        when {
                                            errorMessage != null -> cs.error
                                            isSlotDirty -> cs.primary
                                            else -> cs.onSurfaceVariant
                                        },
                                    modifier = Modifier.linkpointPoliteStatus().testTag("appearance_status_text"),
                                )
                            }
                            ThemedButton(
                                enabled = isSlotDirty && !savingWearable,
                                variant = ThemedButtonVariant.TEXT,
                                onClick = { discardCurrentSlot() },
                                modifier =
                                    Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("appearance_discard"),
                            ) {
                                Text(stringResource(R.string.settings_outfits_appearance_discard))
                            }
                        }
                        val activeSyncError = errorMessage ?: (syncState as? AppearanceSyncState.Failed)?.message
                        val requiresSaveAsNew = (syncState as? AppearanceSyncState.Failed)?.requiresSaveAsNew == true
                        when {
                            syncState is AppearanceSyncState.Uploading || syncState is AppearanceSyncState.Baking -> {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = cs.surfaceContainerLow,
                                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth().testTag("shape_sync_progress_banner"),
                                ) {
                                    Row(
                                        modifier =
                                            Modifier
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
                                        CrystalLoader(
                                            modifier = Modifier.size(16.dp),
                                            variant = CrystalLoaderVariant.Inline,
                                        )
                                        Text(
                                            text =
                                                if (syncState is AppearanceSyncState.Uploading) {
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

                            activeSyncError != null -> {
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
                                        Icon(
                                            Icons.Filled.ErrorOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = cs.error,
                                        )
                                        Text(
                                            text = activeSyncError,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onErrorContainer,
                                            modifier = Modifier.weight(1f).linkpointPoliteStatus(),
                                        )
                                        if (requiresSaveAsNew && selectedSlot == WearableType.SHAPE) {
                                            ThemedButton(
                                                onClick = { showSaveAsDialog = true },
                                                modifier =
                                                    Modifier
                                                        .defaultMinSize(
                                                            minHeight = 48.dp,
                                                        ).testTag("shape_error_save_as_new"),
                                                variant = ThemedButtonVariant.TEXT,
                                            ) {
                                                Text(
                                                    stringResource(
                                                        R.string.settings_outfits_appearance_save_as_new_shape,
                                                    ),
                                                )
                                            }
                                        } else {
                                            ThemedButton(
                                                onClick = {
                                                    if (selectedSlot == WearableType.SHAPE) {
                                                        launchShapeSync(saveAsNew = false)
                                                    } else {
                                                        executeRebakeAction(
                                                            isConnected = isConnected,
                                                            disconnectedError = disconnectedMessage,
                                                        ) { host.session.rebakeAvatarTextures() }?.let {
                                                            errorMessage =
                                                                it
                                                        }
                                                    }
                                                },
                                                modifier =
                                                    Modifier
                                                        .defaultMinSize(
                                                            minHeight = 48.dp,
                                                        ).testTag("shape_sync_retry_button"),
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
                                        Icon(
                                            Icons.Filled.ErrorOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = cs.error,
                                        )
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
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                                .linkpointPoliteStatus(succeeded.message, mergeDescendants = true),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.CloudDone,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = cs.primary,
                                        )
                                        Text(
                                            text = succeeded.message,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.primary,
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedButton(
                                enabled =
                                    isSlotDirty && canSaveInPlace && !savingWearable && !isSyncActive &&
                                        !loadingWearable,
                                onClick = {
                                    if (selectedSlot == WearableType.SHAPE && !hasUpdateCap) {
                                        launchShapeSync(saveAsNew = false)
                                    } else {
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
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                errorMessage = e.message ?: "Could not save wearable"
                                            } finally {
                                                savingWearable = false
                                            }
                                        }
                                    }
                                },
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("appearance_save"),
                            ) {
                                Text(stringResource(R.string.settings_outfits_appearance_save))
                            }
                            ThemedButton(
                                enabled = !savingWearable && !isSyncActive && !loadingWearable,
                                variant = ThemedButtonVariant.OUTLINED,
                                onClick = {
                                    if (selectedSlot == WearableType.SHAPE) {
                                        showSaveAsDialog = true
                                    } else {
                                        copyNameDraft = "$wearableDisplayName (Copy)".take(63)
                                        showSaveCopyDialog = true
                                    }
                                },
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag(
                                            if (selectedSlot ==
                                                WearableType.SHAPE
                                            ) {
                                                "shape_save_as_new"
                                            } else {
                                                "appearance_save_as_copy"
                                            },
                                        ),
                            ) {
                                Icon(
                                    Icons.Filled.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text =
                                        if (selectedSlot == WearableType.SHAPE) {
                                            stringResource(R.string.settings_outfits_appearance_save_as_new_shape)
                                        } else {
                                            stringResource(R.string.settings_outfits_appearance_save_as_copy)
                                        },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // 3. Curated Parameter Sliders Grouped by Category (with search + category filter for 83 Shape params)
            if (selectedSlot == WearableType.SHAPE) {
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
                                text =
                                    stringResource(
                                        R.string.world_quick_prefs_hover_height,
                                        String.format(Locale.US, "%+.2f m", hoverHeight),
                                    ),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                            )
                            ThemedButton(
                                onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                                enabled = abs(hoverHeight) > 0.004f,
                                modifier =
                                    Modifier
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
                item(key = "shape_search_box") {
                    ThemedTextField(
                        value = shapeSearchQuery,
                        onValueChange = { shapeSearchQuery = it },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(
                                    host.worldInput,
                                ).testTag("appearance_shape_search"),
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
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon =
                            if (shapeSearchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { shapeSearchQuery = "" }) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription =
                                                stringResource(
                                                    R.string.settings_outfits_appearance_shape_search_clear_cd,
                                                ),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                    )
                }
                item(key = "shape_category_chips") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().testTag("appearance_shape_category_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(shapeCategories, key = { it }) { category ->
                            val count = groupedSliders[category]?.size ?: 0
                            ThemedChip(
                                selected = trimmedShapeQuery.isEmpty() && selectedShapeCategory == category,
                                onClick = {
                                    selectedShapeCategory = category
                                    if (shapeSearchQuery.isNotEmpty()) shapeSearchQuery = ""
                                },
                                label = { Text("$category ($count)") },
                                modifier = Modifier.testTag("appearance_shape_cat_chip_$category"),
                            )
                        }
                    }
                }
                item(key = "shape_cat_title") {
                    val heading =
                        if (trimmedShapeQuery.isNotEmpty()) {
                            "Matches (${visibleShapeSliders.size})"
                        } else {
                            "$selectedShapeCategory (${visibleShapeSliders.size})"
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSectionTitle(heading)
                        ThemedButton(
                            onClick = {
                                val previousWearable = activeWearable
                                val previousParams = params.copyOf()
                                val wasSlotDirty = isSlotDirty
                                val neutralParams = VisualParams.defaultParams()
                                var neutralWearable = activeWearable
                                for (spec in VisualParams.EDITABLE_SLIDERS) {
                                    neutralWearable = neutralWearable.withSliderNormalized(spec, spec.defaultNormalized)
                                }
                                applyPreview(neutralWearable, neutralParams)
                                statusMessage = "Reset local shape sliders"
                                val msg = ctx.getString(R.string.settings_outfits_reset_shape_undo)
                                val undoLabel = ctx.getString(R.string.shell_undo_action)
                                scope.launch {
                                    showUndoSnackbar(snack, msg, undoLabel) {
                                        draftBySlot = draftBySlot + (WearableType.SHAPE to previousWearable)
                                        val restoredDirty =
                                            if (wasSlotDirty) {
                                                dirtySlots + WearableType.SHAPE
                                            } else {
                                                dirtySlots - WearableType.SHAPE
                                            }
                                        dirtySlots = restoredDirty
                                        params = previousParams
                                        statusMessage = "Restored previous shape sliders"
                                        errorMessage = null
                                        host.session.setAppearanceEditingDirty(restoredDirty.isNotEmpty())
                                        if (selfId != null) {
                                            val prev = host.session.scene.avatarAppearance(selfId)
                                            host.session.scene.applyAvatarAppearance(
                                                avatarId = selfId,
                                                textureEntryBytes = ByteArray(0),
                                                visualParams = previousParams,
                                                appearanceVersion = prev?.appearanceVersion ?: 1,
                                                cofVersion = prev?.cofVersion ?: 1,
                                                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
                                            )
                                        }
                                    }
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_reset_neutral))
                        }
                    }
                }
                if (visibleShapeSliders.isEmpty()) {
                    item(key = "shape_empty_search") {
                        Text(
                            text =
                                stringResource(
                                    R.string.settings_outfits_appearance_shape_search_empty,
                                    trimmedShapeQuery,
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                } else {
                    item(key = "appearance_shape_group_${selectedShapeCategory}_$trimmedShapeQuery") {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainer,
                            border = BorderStroke(1.dp, cs.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (spec in visibleShapeSliders) {
                                    val value = activeWearable.readSliderNormalized(spec)
                                    ThemedLabeledSlider(
                                        label =
                                            if (trimmedShapeQuery.isNotEmpty()) {
                                                "${spec.label} (${spec.category})"
                                            } else {
                                                spec.label
                                            },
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
            } else {
                for ((category, sliders) in groupedSliders) {
                    item(key = "appearance_cat_${selectedSlot.code}_$category") {
                        ThemedSectionTitle(category)
                    }
                    item(key = "appearance_group_${selectedSlot.code}_$category") {
                        Surface(
                            shape = MaterialTheme.shapes.small,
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
            }

            // 4. Wearable Texture Slots (Skin, Hair, Eyes, Clothing, Tattoo, Alpha, Universal)
            if (textureSlots.isNotEmpty()) {
                item(key = "appearance_tex_title_${selectedSlot.code}") {
                    ThemedSectionTitle(
                        stringResource(R.string.settings_outfits_appearance_textures_section, selectedSlot.label),
                    )
                }
                item(key = "appearance_tex_card_${selectedSlot.code}") {
                    Surface(
                        shape = MaterialTheme.shapes.small,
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
                                val currentTexLabel =
                                    if (hasTex) {
                                        textureNameByAssetId[currentTexId] ?: currentTexId.toString().take(8)
                                    } else {
                                        "—"
                                    }
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 72.dp)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier =
                                            Modifier
                                                .size(48.dp)
                                                .background(
                                                    if (hasTex) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                                                    MaterialTheme.shapes.extraSmall,
                                                ).border(1.dp, cs.outlineVariant, MaterialTheme.shapes.extraSmall),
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
                                    ThemedButton(
                                        variant = ThemedButtonVariant.OUTLINED,
                                        onClick = {
                                            manualTextureUuid = if (hasTex) currentTexId.toString() else ""
                                            pickingTextureSlot = slotSpec
                                        },
                                        modifier =
                                            Modifier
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
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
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

    if (showSaveCopyDialog) {
        AlertDialog(
            onDismissRequest = { showSaveCopyDialog = false },
            title = {
                Text(
                    stringResource(R.string.settings_outfits_appearance_save_copy_dialog_title, selectedSlot.label),
                )
            },
            text = {
                ThemedTextField(
                    value = copyNameDraft,
                    onValueChange = { copyNameDraft = it.take(63) },
                    label = { Text(stringResource(R.string.settings_outfits_appearance_wearable_name_label)) },
                    singleLine = true,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("appearance_copy_name_input"),
                )
            },
            confirmButton = {
                ThemedButton(
                    enabled = !savingWearable && !isSyncActive,
                    onClick = {
                        val chosenName = copyNameDraft.trim().ifBlank { "$wearableDisplayName (Copy)" }
                        showSaveCopyDialog = false
                        savingWearable = true
                        errorMessage = null
                        statusMessage = null
                        scope.launch {
                            try {
                                val newWorn =
                                    host.session.saveWearableAsCopy(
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
                            } catch (e: CancellationException) {
                                throw e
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
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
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
            title = {
                Text(
                    stringResource(R.string.settings_outfits_appearance_pick_texture_title, activeTextureSlot.label),
                )
            },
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
                                    headlineContent = {
                                        Text(
                                            texItem.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            texItem.assetId.toString().take(8),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    modifier =
                                        Modifier.clickable {
                                            val chosenUuid = texItem.assetId ?: return@clickable
                                            applyPreview(
                                                activeWearable.withTexture(activeTextureSlot.teIndex, chosenUuid),
                                                params,
                                            )
                                            pickingTextureSlot = null
                                        },
                                )
                            }
                        }
                    }
                    ThemedTextField(
                        value = manualTextureUuid,
                        onValueChange = { manualTextureUuid = it.trim() },
                        label = { Text(stringResource(R.string.settings_outfits_appearance_texture_uuid_label)) },
                        singleLine = true,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("appearance_texture_uuid_input"),
                    )
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = runCatching { UUID.fromString(manualTextureUuid) }.isSuccess,
                    onClick = {
                        val parsedUuid =
                            runCatching { UUID.fromString(manualTextureUuid) }.getOrNull() ?: return@ThemedButton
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
                    ThemedButton(
                        variant = ThemedButtonVariant.TEXT,
                        onClick = {
                            applyPreview(
                                activeWearable.withTexture(activeTextureSlot.teIndex, FaceAppearance.NULL_ID),
                                params,
                            )
                            pickingTextureSlot = null
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.settings_outfits_appearance_clear_texture))
                    }
                    ThemedButton(
                        variant = ThemedButtonVariant.TEXT,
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
