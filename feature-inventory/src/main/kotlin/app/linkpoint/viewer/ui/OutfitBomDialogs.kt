package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun SaveOutfitDialogHost(
    visible: Boolean,
    host: ViewerHost,
    candidateThumbnail: Bitmap?,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    confirmEnabled: Boolean = true,
) {
    if (!visible) return
    val context = LocalContext.current
    val pendingThumb = candidateThumbnail
    SaveOutfitDialog(
        host = host,
        candidateThumbnail = pendingThumb,
        confirmEnabled = confirmEnabled,
        onDismiss = onDismiss,
        onSave = { outfitName, saveThumb ->
            if (!confirmEnabled) return@SaveOutfitDialog
            onDismiss()
            scope.launch {
                try {
                    val result = host.session.saveCurrentOutfitResult(outfitName)
                    val savedFolderId = extractSavedOutfitFolderId(result)
                    if (savedFolderId != null) {
                        withContext(Dispatchers.IO) {
                            if (saveThumb && pendingThumb != null) {
                                val _ = host.saveOutfitThumbnail(savedFolderId, pendingThumb)
                            }
                            val _ = host.captureOutfitAppearanceSnapshot(savedFolderId)
                        }
                    }
                    onStatus(
                        OutfitStatusMessage(
                            text = InventoryActionLogic.formatSaveOutfitResult(result).asString(context),
                            isError = !result.isSuccess,
                        ),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onStatus(
                        OutfitStatusMessage(
                            text = e.toUserFacingError(
                                context = context,
                                fallbackResId = UiComponentsR.string.settings_outfits_save_failed,
                                logTag = "OutfitBomDialogs",
                            ),
                            isError = true,
                        ),
                    )
                }
            }
        },
    )
}

@Composable
fun SaveOutfitDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onSave: (name: String, saveThumbnail: Boolean) -> Unit,
    candidateThumbnail: Bitmap? = null,
    confirmEnabled: Boolean = true,
) {
    var name by remember { mutableStateOf("") }
    var saveThumbnail by remember(candidateThumbnail != null) { mutableStateOf(candidateThumbnail != null) }
    val imageBitmap = remember(candidateThumbnail) {
        candidateThumbnail?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_save_current_outfit),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                enabled = confirmEnabled && name.trim().isNotEmpty(),
                onClick = {
                    val trimmed = name.trim()
                    if (confirmEnabled && trimmed.isNotEmpty()) {
                        onSave(trimmed, saveThumbnail && imageBitmap != null)
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_outfit_confirm"),
            ) { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_save_outfit)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
        },
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = LocalLinkpointLook.current.cardShape,
            modifier = Modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-dialog-height: 4:3 outfit thumbnail preview container
                .heightIn(max = 160.dp)
                .aspectRatio(4f / 3f)
                .testTag("save_outfit_thumbnail_preview"),
        ) {
            val previewCs = MaterialTheme.colorScheme
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = stringResource(UiComponentsR.string.outfits_save_thumbnail_preview_cd),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val look = LocalLinkpointLook.current
                    val density = LocalLinkpointDensity.current
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                        modifier = Modifier
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = look,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            )
                            .testTag("save_outfit_thumbnail_fallback"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Outfit,
                            contentDescription = null,
                            tint = previewCs.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(UiComponentsR.string.outfits_save_thumbnail_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = previewCs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        ThemedSwitchRow(
            title = stringResource(UiComponentsR.string.outfits_save_thumbnail_toggle),
            checked = saveThumbnail && imageBitmap != null,
            enabled = imageBitmap != null,
            onCheckedChange = { saveThumbnail = it },
            modifier = Modifier.testTag("save_outfit_thumbnail_toggle"),
        )
        Text(
            stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_links_all_currently_worn_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedTextField(
            value = name,
            onValueChange = { name = it.take(63) },
            label = { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_outfit_name)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("save_outfit_name_input"),
        )
    }
}

@Composable
fun RenameOutfitDialog(
    host: ViewerHost,
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    confirmEnabled: Boolean = true,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_rename_outfit),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                enabled = confirmEnabled && name.trim().isNotEmpty(),
                onClick = {
                    val trimmed = name.trim()
                    if (confirmEnabled && trimmed.isNotEmpty()) {
                        onRename(trimmed)
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("rename_outfit_confirm"),
            ) { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_rename)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
        },
    ) {
        ThemedTextField(
            value = name,
            onValueChange = { name = it.take(63) },
            label = { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_outfit_name)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("rename_outfit_name_input"),
        )
    }
}

/**
 * Shared attachment-point picker dialog with an Add vs Replace mode toggle, occupancy filter chips,
 * live occupancy badges showing worn item names, and a displacement preview bar in Replace mode.
 * When Add is selected, encodes the attachment point with the `0x80` add flag (`ptId or 0x80`).
 * Optional [pointBlockReason] disables restricted destination points and displays their lock
 * explanation for the active Add or Replace mode.
 */
fun shouldOpenPickerAttachConflictSheet(
    baseAttachmentPt: Int,
    preview: AttachConflictPreview,
    defaultReplacePreview: AttachConflictPreview?,
): Boolean = preview.exceedsAttachmentCap ||
    (baseAttachmentPt == 0 && preview.hasReplacementConflict && defaultReplacePreview?.hasReplacementConflict != true)

@Composable
fun AttachmentPointPickerDialog(
    itemName: String,
    onDismiss: () -> Unit,
    onSelect: (encodedAttachmentPt: Int, pointName: String, add: Boolean) -> Unit,
    pointBlockReason: ((attachmentPt: Int, add: Boolean) -> String?)? = null,
    selectionEnabled: Boolean = true,
    occupancySnapshot: AttachmentOccupancySnapshot? = null,
    defaultReplacePreview: AttachConflictPreview? = null,
    initialFilter: AttachmentPointFilter = AttachmentPointFilter.ALL,
    initialAddMode: Boolean = true,
) {
    var addMode by remember(initialAddMode) { mutableStateOf(initialAddMode) }
    var activeFilter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var pendingReplacePoint by remember { mutableStateOf<Pair<Int, String>?>(null) }

    val filteredPoints = remember(occupancySnapshot, activeFilter) {
        AttachmentPoints.ALL.filter { (ptId, _) ->
            val slot = if (ptId > 0) occupancySnapshot?.slotsByPointId?.get(ptId) else null
            when (activeFilter) {
                AttachmentPointFilter.ALL -> true
                AttachmentPointFilter.FREE_ONLY -> ptId > 0 && (slot == null || !slot.isOccupied)
                AttachmentPointFilter.OCCUPIED -> ptId > 0 && slot?.isOccupied == true
                AttachmentPointFilter.HUD -> AttachmentPoints.isHud(ptId)
            }
        }
    }

    ThemedDialog(
        title = stringResource(UiComponentsR.string.social_outfit_attach_item_title, itemName),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 280.dp,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = true,
                    label = stringResource(UiComponentsR.string.world_outfit_lookbook_add),
                    testTag = "attach_picker_mode_add",
                ),
                ThemedSegmentedOption(
                    value = false,
                    label = stringResource(UiComponentsR.string.world_outfit_replace_chip),
                    testTag = "attach_picker_mode_replace",
                ),
            ),
            selectedValue = addMode,
            onSelect = { nextAdd ->
                addMode = nextAdd
                if (nextAdd) pendingReplacePoint = null
            },
            role = Role.RadioButton,
            compact = true,
            minTouchTargetHeight = 48.dp,
        )
        Text(
            text = stringResource(
                if (addMode) {
                    UiComponentsR.string.settings_outfit_bom_adds_alongside
                } else {
                    UiComponentsR.string.settings_outfit_bom_replaces_existing
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )
        val densityTokens = LocalLinkpointLook.current.densityTokens
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("attach_picker_filters"),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            val filterChips = listOf(
                Triple(AttachmentPointFilter.ALL, ViewerResourceBridge.stringResByName("attach_picker_filter_all", "All"), "attach_picker_filter_all"),
                Triple(AttachmentPointFilter.FREE_ONLY, ViewerResourceBridge.stringResByName("attach_picker_filter_free", "Free Only"), "attach_picker_filter_free"),
                Triple(AttachmentPointFilter.OCCUPIED, ViewerResourceBridge.stringResByName("attach_picker_filter_occupied", "Occupied"), "attach_picker_filter_occupied"),
                Triple(AttachmentPointFilter.HUD, ViewerResourceBridge.stringResByName("attach_picker_filter_hud", "HUD"), "attach_picker_filter_hud"),
            )
            filterChips.forEach { (filter, labelRes, tag) ->
                ThemedChip(
                    label = stringResource(labelRes),
                    selected = activeFilter == filter,
                    onClick = {
                        activeFilter = filter
                        pendingReplacePoint = null
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(tag),
                )
            }
        }

        val defaultDisplacedItems = defaultReplacePreview
            ?.takeIf { it.hasReplacementConflict }
            ?.displacedItems
            .orEmpty()
        val pendingDisplacedItems = pendingReplacePoint?.let { (ptId, _) ->
            if (ptId > 0) {
                occupancySnapshot?.slotsByPointId?.get(ptId)?.items.orEmpty()
            } else {
                defaultDisplacedItems
            }
        }?.takeIf { !addMode && it.isNotEmpty() }
        if (pendingReplacePoint != null && pendingDisplacedItems != null) {
            val (pendingPtId, pendingPtName) = pendingReplacePoint!!
            val displayPointName = if (pendingPtId == 0) {
                defaultReplacePreview?.targetPointName?.takeIf { it.isNotBlank() } ?: pendingPtName
            } else {
                pendingPtName
            }
            val displacedNames = pendingDisplacedItems.joinToString(", ") { it.name }
            val confirmBlockReason = pointBlockReason?.invoke(pendingPtId, false)
            val canConfirmReplace = selectionEnabled && confirmBlockReason == null
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = contentCs.themedSubtleContainerTint(ContainerTone.TERTIARY),
                borderColor = contentCs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("attach_picker_displacement_preview"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(
                            ViewerResourceBridge.stringResByName("attach_picker_displacement_preview", "Replacing on %1\$s will detach: %2\$s"),
                            displayPointName,
                            displacedNames,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurface,
                    )
                    ThemedButton(
                        onClick = {
                            if (!canConfirmReplace) return@ThemedButton
                            val encoded = InventoryActionLogic.encodeAttachmentPoint(pendingPtId, add = false)
                            onSelect(encoded, pendingPtName, false)
                        },
                        enabled = canConfirmReplace,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("attach_picker_confirm_replace"),
                    ) {
                        Text(
                            pluralStringResource(
                                UiComponentsR.plurals.attach_picker_confirm_replace_items,
                                pendingDisplacedItems.size,
                                pendingDisplacedItems.size,
                            ),
                        )
                    }
                }
            }
        }

        if (filteredPoints.isEmpty()) {
            Text(
                text = stringResource(UiComponentsR.string.attach_picker_no_matching_points),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = densityTokens.rowVerticalPadding)
                    .linkpointPoliteStatus()
                    .testTag("attach_picker_empty_filter"),
            )
        } else {
            CompactChromeAdaptiveList(
                items = filteredPoints,
                key = { it.first },
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveDialogListHeight(
                        columnScope = this,
                        unifiedScrollMaxHeight = 300.dp,
                        boundHeightInUnifiedScroll = false,
                    ),
            ) { (ptId, ptName) ->
                val slot = if (ptId > 0) occupancySnapshot?.slotsByPointId?.get(ptId) else null
                val occupiedItems = slot?.items ?: defaultDisplacedItems.takeIf { ptId == 0 && it.isNotEmpty() }
                val isOccupied = occupiedItems?.isNotEmpty() == true
                val isStacked = (occupiedItems?.size ?: 0) > 1
                val hasReplaceConflict = if (ptId > 0) {
                    slot?.isOccupied == true
                } else {
                    defaultDisplacedItems.isNotEmpty()
                }
                val blockReason = pointBlockReason?.invoke(ptId, addMode)
                val pointEnabled = selectionEnabled && blockReason == null
                val occupiedNamesSummary = occupiedItems?.joinToString(", ") { it.name }.orEmpty()
                val supportingText: String? = when {
                    blockReason != null -> blockReason
                    occupiedItems == null -> null
                    !isOccupied -> stringResource(UiComponentsR.string.attach_picker_point_free)
                    occupiedItems.size == 1 -> stringResource(UiComponentsR.string.attach_picker_point_occupied_single, occupiedNamesSummary)
                    else -> stringResource(ViewerResourceBridge.stringResByName("attach_picker_point_occupied_multiple", "%1\$dx: %2\$s"), occupiedItems.size, occupiedNamesSummary)
                }
                SafeListItem(
                    headlineContent = { Text(ptName) },
                    supportingContent = supportingText?.let { text ->
                        {
                            Text(
                                text = text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = when {
                                    blockReason != null -> contentCs.error
                                    isStacked -> contentCs.tertiary
                                    isOccupied -> contentCs.primary
                                    else -> contentCs.onSurfaceVariant
                                },
                            )
                        }
                    },
                    trailingContent = occupiedItems?.let { itemsOnPoint ->
                        {
                            val count = itemsOnPoint.size
                            val badgeColor = when {
                                count > 1 -> contentCs.tertiary
                                count > 0 -> contentCs.primary
                                else -> contentCs.outline
                            }
                            val badgeText = when {
                                count > 1 -> stringResource(ViewerResourceBridge.stringResByName("outfits_hud_anchor_stacked", "(%1\$dx)"), count)
                                count > 0 -> stringResource(UiComponentsR.string.outfits_hud_anchor_count, count)
                                else -> stringResource(UiComponentsR.string.attach_picker_point_free)
                            }
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = if (count > 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = badgeColor,
                                modifier = Modifier.testTag("attach_picker_badge_$ptId"),
                            )
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(pointEnabled)
                        .testTag("attach_picker_point_$ptId"),
                    enabled = pointEnabled,
                    role = Role.Button,
                    onClick = {
                        if (!pointEnabled) return@SafeListItem
                        if (!addMode && hasReplaceConflict && pendingReplacePoint?.first != ptId) {
                            pendingReplacePoint = ptId to ptName
                        } else {
                            val encoded = InventoryActionLogic.encodeAttachmentPoint(ptId, add = addMode)
                            onSelect(encoded, ptName, addMode)
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun SaveShapeAsDialog(
    host: ViewerHost,
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName.take(63)) }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_save_shape_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                enabled = name.trim().isNotEmpty(),
                onClick = { onSave(name.trim()) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_shape_confirm"),
            ) { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_save_and_wear_shape)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
        },
    ) {
        Text(
            stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_save_shape_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedTextField(
            value = name,
            onValueChange = { name = it.take(63) },
            label = { Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_shape_name)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("save_shape_name_input"),
        )
    }
}

data class WornWearableSummaryEntry(
    val itemId: UUID,
    val slot: WearableType?,
)

/**
 * Shared appearance sync / rebake status banner displayed inside `outfits_header` (always
 * visible even when diagnostics are collapsed) and optionally inside [BomWearablesStatusCard].
 */
@Composable
fun AppearanceSyncStatusBanner(
    syncState: AppearanceSyncState,
    onRebake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    when (syncState) {
        is AppearanceSyncState.Idle -> Unit

        is AppearanceSyncState.Uploading, is AppearanceSyncState.Baking -> {
            val statusMessage = syncState.formatLocalized()
            ThemedInlineStatusBanner(
                message = if (syncState is AppearanceSyncState.Uploading) {
                    stringResource(UiComponentsR.string.settings_outfits_appearance_shape_uploading)
                } else {
                    stringResource(UiComponentsR.string.settings_outfits_appearance_shape_baking)
                },
                tone = StatusBadgeTone.PRIMARY,
                icon = null,
                leadingContent = {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                },
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionAnnouncement = statusMessage,
                modifier = modifier.testTag("bom_rebake_progress_banner"),
            )
        }

        is AppearanceSyncState.Succeeded -> {
            val successMessage = syncState.formatLocalized()
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(successMessage, mergeDescendants = true)
                    .testTag("bom_rebake_success_banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Icon(LinkpointIcons.Status.CloudSynced, contentDescription = null, modifier = Modifier.size(16.dp), tint = cs.primary)
                Text(
                    text = successMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
        }

        is AppearanceSyncState.Failed -> {
            val failedMessage = syncState.formatLocalized()
            ThemedInlineStatusBanner(
                message = failedMessage,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = modifier.testTag("bom_rebake_error_banner"),
                trailingAction = {
                    ThemedButton(
                        onClick = onRebake,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_rebake_retry_button"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_retry", "Retry")))
                    }
                },
            )
        }
    }
}

fun resolveBomAttachmentFaceCount(
    obj: SimObject,
    peekMeshFaceCount: ((UUID) -> Int?)?,
): Int? {
    val sculpt = obj.sculpt
    if (sculpt != null && sculpt.kind == SculptKind.MESH) {
        val meshFaceCount = peekMeshFaceCount?.invoke(sculpt.assetId) ?: return null
        return obj.resolvedFaceCount(meshFaceCount)
    }
    return obj.resolvedFaceCount()
}

/**
 * Resolve hidden classic avatar slots for [attachments] using both legacy `TextureEntry` faces
 * and glTF PBR `BASE_COLOR` textures / material overrides (matching `SharedAvatarPoseCoordinator`).
 */
fun resolveBomHiddenClassicSlots(
    attachments: List<SimObject>,
    scene: SceneStore,
    peekBaseColorMaterial: (UUID) -> UUID?,
    faceCountLookup: ((SimObject) -> Int?)? = null,
    pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
    isRiggedLookup: ((SimObject) -> Boolean)? = null,
): Set<Int> = AvatarAppearanceResolver.hiddenClassicSlots(
    attachments = attachments,
    baseColorResolver = { obj, faceIndex ->
        val matOverride = scene.overridesFor(obj.localId)?.get(faceIndex)
        matOverride?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)
            ?: obj.materialIds.getOrNull(faceIndex)
                ?.takeUnless { it == FaceAppearance.NULL_ID }
                ?.let(peekBaseColorMaterial)
    },
    hasPbrOverrides = { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() },
    faceCountLookup = faceCountLookup,
    pbrFaceVisibleResolver = pbrFaceVisibleResolver,
    isRiggedLookup = isRiggedLookup,
)

fun resolveBomHiddenClassicSlots(
    attachments: List<SimObject>,
    scene: SceneStore,
    materials: MaterialFetcher,
    meshes: MeshFetcher? = null,
): Set<Int> = resolveBomHiddenClassicSlots(
    attachments = attachments,
    scene = scene,
    peekBaseColorMaterial = { id -> materials.peek(id)?.textures?.get(TextureSlot.BASE_COLOR) },
    faceCountLookup = meshes?.let { m -> { obj -> resolveBomAttachmentFaceCount(obj, m::peekFaceCount) } },
    pbrFaceVisibleResolver = { obj, faceIndex ->
        val matOverride = scene.overridesFor(obj.localId)?.get(faceIndex)
        val matId = obj.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val base = matId?.let { materials.peek(it) }
        AvatarAppearanceResolver.isPbrFaceVisible(base, matOverride)
    },
    isRiggedLookup = meshes?.let { m ->
        { obj -> obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.let { m.peekIsRigged(it.assetId) } == true }
    },
)

@Composable
fun BomWearablesStatusCard(
    host: ViewerHost,
    wornItems: List<InventoryItem>,
    onRebake: () -> Unit,
    modifier: Modifier = Modifier,
    showSyncBanner: Boolean = true,
    embeddedInAccordion: Boolean = false,
) {
    LocalOutfitsRecompositionObserver.current?.onBomWearablesStatusCardComposed()
    val cs = MaterialTheme.colorScheme
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val liveWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val isSyncActive = syncState.isActive

    val selfId = host.session.selfId
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val materialRevision by host.materials.completionRevision.collectAsStateWithLifecycle()
    val meshDecodeRevision by host.meshes.decodeCompletionRevision.collectAsStateWithLifecycle()
    val selfAttachments = remember(selfId, selfAttachmentRevision, appearanceRevision) {
        val me = selfId?.let { host.session.scene.findByFullId(it) } ?: return@remember emptyList()
        host.session.scene.bodyAttachmentsOf(me.localId)
    }
    val hiddenClassicSlots = remember(selfAttachments, selfAttachmentRevision, materialRevision, meshDecodeRevision) {
        resolveBomHiddenClassicSlots(
            attachments = selfAttachments,
            scene = host.session.scene,
            materials = host.materials,
            meshes = host.meshes,
        )
    }
    val wearableEntries = remember(wornItems, inv, liveWearables) {
        val entries = ArrayList<WornWearableSummaryEntry>()
        val seenIds = HashSet<UUID>()
        for (item in wornItems) {
            if (!host.session.isWearableItem(item, inv)) continue
            val targetId = inv.linkTargetId(item)
            seenIds.add(item.id)
            seenIds.add(targetId)
            val slot = host.session.resolveWearableSlot(item, inv)
            entries.add(WornWearableSummaryEntry(item.id, slot))
        }
        for ((slot, layers) in liveWearables.entries.sortedBy { it.key.code }) {
            for (worn in layers) {
                if (seenIds.add(worn.itemId)) {
                    entries.add(WornWearableSummaryEntry(worn.itemId, slot))
                }
            }
        }
        entries
    }
    val bomCount = remember(wearableEntries) { wearableEntries.count { it.slot?.isBomLayer == true } }

    val cardBody: @Composable (PaddingValues) -> Unit = { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                        Icon(LinkpointIcons.Layout.Layers, contentDescription = null, modifier = Modifier.size(18.dp), tint = contentCs.primary)
                        Text(stringResource(UiComponentsR.string.settings_outfit_bom_dialogs_wearables_bakes_on_mesh), style = MaterialTheme.typography.titleSmall)
                    }
                    val wearablesSummary = pluralStringResource(
                        ViewerResourceBridge.pluralResByName("settings_outfit_bom_dialogs_wearables_count", "%1\$d wearable", "%1\$d wearables"),
                        wearableEntries.size,
                        wearableEntries.size,
                    )
                    val bomLayersSummary = pluralStringResource(
                        UiComponentsR.plurals.settings_outfit_bom_dialogs_bom_layers_count,
                        bomCount,
                        bomCount,
                    )
                    val classicSlotsSummary = pluralStringResource(
                        UiComponentsR.plurals.settings_outfit_bom_dialogs_classic_slots_bom_active,
                        hiddenClassicSlots.size,
                        hiddenClassicSlots.size,
                    )
                    Text(
                        stringResource(
                            ViewerResourceBridge.stringResByName("settings_outfit_bom_dialogs_wearables_bom_layers_classic_slot", "%1\$s (%2\$s) · %3\$s"),
                            wearablesSummary,
                            bomLayersSummary,
                            classicSlotsSummary,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                ThemedButton(
                    onClick = onRebake,
                    enabled = !isSyncActive,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_rebake_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    if (isSyncActive) {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfit_bom_dialogs_rebaking", "Rebaking…")))
                    } else {
                        Icon(LinkpointIcons.Action.AutoFix, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfit_bom_dialogs_rebake", "Rebake")))
                    }
                }
            }

            if (showSyncBanner) {
                AppearanceSyncStatusBanner(
                    syncState = syncState,
                    onRebake = onRebake,
                )
            }
        }
    }
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.surfaceContainerLow,
            modifier = modifier.fillMaxWidth(),
        ) { bodyPadding ->
            cardBody(bodyPadding)
        }
    } else {
        ThemedSurface(
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.surfaceContainerLow,
            modifier = modifier.fillMaxWidth(),
        ) {
            val density = LocalLinkpointDensity.current
            cardBody(
                PaddingValues(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    vertical = density.cardPadding,
                ),
            )
        }
    }
}
