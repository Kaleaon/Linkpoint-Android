package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ManualUuidDisclosure
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun recordAppearanceWearableSaved(
    host: ViewerHost,
    selfId: UUID?,
    slot: WearableType,
    savedWearable: LLWearable,
    itemId: UUID?,
    newItemId: UUID? = itemId,
) {
    host.appearanceDraft.onWearableSaved(
        slot = slot,
        savedWearable = savedWearable,
        itemId = itemId,
        newItemId = newItemId,
    )
    host.appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
    applyShapePreviewToScene(
        host = host,
        selfId = selfId,
        nextParams = host.appearanceDraft.state.value.previewParams,
        authoritative = false,
    )
}

/**
 * Decodes and renders a bounded off-thread texture thumbnail for wearable texture slots and
 * inventory texture picker rows, reusing [TextureData.toUiBitmap] and falling back to the
 * placeholder texture icon for unset or unavailable textures.
 */
@Composable
fun WearableTextureThumbnail(
    host: ViewerHost,
    textureId: UUID?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    previewSize: Dp = 48.dp,
    isLoadingComposite: Boolean = false,
    imageTestTag: String? = null,
    placeholderTestTag: String? = null,
    loadingTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val validId =
        textureId?.takeUnless {
            AvatarTextureSlots.isUnsetTexture(it) || it == Messages.NULL_UUID ||
                AvatarTextureSlots.isBomSentinel(it)
        }
    val hasTex = validId != null
    val maxDimensionPx = with(LocalDensity.current) { previewSize.roundToPx().coerceAtLeast(1) }
    var imageBitmap by remember(validId, maxDimensionPx, textureViewLocked) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(validId, maxDimensionPx, textureViewLocked) {
        imageBitmap = null
        if (validId == null || textureViewLocked) return@LaunchedEffect
        val decoded = host.textures.awaitTexture(validId, targetMaxDimension = maxDimensionPx) ?: return@LaunchedEffect
        imageBitmap = withContext(Dispatchers.Default) {
            decoded.toUiBitmap(maxDimensionPx)?.asImageBitmap()
        }
    }

    val shape = look.tileShape
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(previewSize)
            .clip(shape)
            .background(
                if (hasTex && !textureViewLocked) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                shape,
            )
            .themedBorder(shape = shape),
    ) {
        val bmp = if (textureViewLocked) null else imageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .let { base -> if (imageTestTag != null) base.testTag(imageTestTag) else base },
            )
        } else {
            Icon(
                imageVector = if (textureViewLocked) LinkpointIcons.System.Locked else LinkpointIcons.Inventory.Texture,
                contentDescription = contentDescription,
                tint = if (hasTex && !textureViewLocked) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier
                    .size(22.dp)
                    .let { base -> if (placeholderTestTag != null) base.testTag(placeholderTestTag) else base },
            )
        }
        if (isLoadingComposite) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(cs.hudOverlaySurface(look, glassEnabled = LocalGlassEffectsEnabled.current))
                    .let { base -> if (loadingTestTag != null) base.testTag(loadingTestTag) else base },
            ) {
                CrystalLoader(
                    modifier = Modifier.size(18.dp),
                    variant = CrystalLoaderVariant.Inline,
                )
            }
        }
    }
}

@Composable
fun AppearanceTexturePickerDialog(
    host: ViewerHost,
    activeTextureSlot: WearableTextureSlotSpec,
    canEditTextures: Boolean,
    manualTextureUuid: String,
    onManualTextureUuidChange: (String) -> Unit,
    inventoryTextures: List<InventoryItem>,
    onApplyTexture: (UUID) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val slotLabel = wearableTextureSlotLabel(activeTextureSlot)
    var showManualUuid by remember(activeTextureSlot) { mutableStateOf(false) }
    val trimmedManualUuid = manualTextureUuid.trim()
    val manualUuidError = if (
        trimmedManualUuid.isNotEmpty() &&
        runCatching { UUID.fromString(trimmedManualUuid) }.isFailure
    ) {
        stringResource(UiComponentsR.string.manual_uuid_error_invalid)
    } else {
        null
    }
    ThemedDialog(
        title = stringResource(UiComponentsR.string.settings_outfits_appearance_pick_texture_title, slotLabel),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 160.dp,
        confirmButton = {
            ThemedButton(
                enabled = canEditTextures && runCatching { UUID.fromString(manualTextureUuid) }.isSuccess,
                onClick = {
                    val parsedUuid =
                        runCatching { UUID.fromString(manualTextureUuid) }.getOrNull() ?: return@ThemedButton
                    onApplyTexture(parsedUuid)
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(UiComponentsR.string.settings_outfits_appearance_apply_uuid))
            }
        },
        dismissButton = {
            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                fillMaxWidth = false,
            ) {
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    enabled = canEditTextures,
                    onClick = { onApplyTexture(AvatarTextureSlots.IMG_DEFAULT_AVATAR) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_clear_texture", "Clear")))
                }
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
            }
        },
    ) {
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (textureViewLocked) {
                ThemedInlineStatusBanner(
                    message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_texture_view_locked_message", "Texture previews are currently restricted by an active RLVa session.")),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("appearance_texture_picker_rlva_texture_locked_banner"),
                )
            }
            if (inventoryTextures.isEmpty()) {
                LinkpointStateBlock(
                    kind = StateBlockKind.EMPTY,
                    surface = StateBlockSurface.INLINE,
                    icon = LinkpointIcons.Inventory.Texture,
                    title = stringResource(UiComponentsR.string.settings_outfits_appearance_no_inventory_textures_title),
                    message = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_no_inventory_textures", "No textures loaded in inventory yet. Open your Textures folder or paste a texture UUID below.")),
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("appearance_picker_textures_empty"),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveDialogListHeight(
                            columnScope = this,
                            unifiedScrollMaxHeight = 148.dp,
                        ),
                ) {
                    items(inventoryTextures, key = { it.id }) { texItem ->
                        SafeListItem(
                            leadingContent = {
                                WearableTextureThumbnail(
                                    host = host,
                                    textureId = texItem.assetId,
                                    contentDescription = null,
                                    previewSize = 40.dp,
                                    imageTestTag = "appearance_picker_thumbnail_image_${texItem.id}",
                                    placeholderTestTag = "appearance_picker_thumbnail_placeholder_${texItem.id}",
                                    modifier = Modifier.testTag("appearance_picker_thumbnail_${texItem.id}"),
                                )
                            },
                            headlineContent = {
                                Text(
                                    texItem.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.themedEnabledState(canEditTextures),
                            enabled = canEditTextures,
                            role = Role.Button,
                            onClick = {
                                val chosenUuid = texItem.assetId ?: return@SafeListItem
                                onApplyTexture(chosenUuid)
                            },
                        )
                    }
                }
            }
            ManualUuidDisclosure(
                expanded = showManualUuid,
                onExpandedChange = { showManualUuid = it },
                hasError = manualUuidError != null,
                toggleTestTag = "appearance_texture_manual_uuid_toggle",
            ) {
                ThemedTextField(
                    value = manualTextureUuid,
                    onValueChange = { onManualTextureUuidChange(it.trim()) },
                    label = { Text(stringResource(UiComponentsR.string.settings_outfits_appearance_texture_uuid_label)) },
                    isError = manualUuidError != null,
                    errorMessage = manualUuidError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                    ),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("appearance_texture_uuid_input"),
                )
            }
        }
    }
}

@Composable
fun AppearanceEditorSyncStatusBanner(
    syncState: AppearanceSyncState,
    errorMessage: String?,
    isConnected: Boolean,
    selectedSlot: WearableType,
    onSaveAsNewShape: () -> Unit,
    onRetry: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activeSyncError = errorMessage ?: (syncState as? AppearanceSyncState.Failed)?.formatLocalized()
    val requiresSaveAsNew = (syncState as? AppearanceSyncState.Failed)?.requiresSaveAsNew == true
    if (!isConnected) {
        SimulatorReconnectingBanner(testTag = "appearance_reconnecting_banner")
    }
    when {
        syncState is AppearanceSyncState.Uploading || syncState is AppearanceSyncState.Baking -> {
            val activeSyncStatusMessage = syncState.formatLocalized()
            ThemedInlineStatusBanner(
                message = if (syncState is AppearanceSyncState.Uploading) {
                    stringResource(UiComponentsR.string.settings_outfits_appearance_shape_uploading)
                } else {
                    stringResource(UiComponentsR.string.settings_outfits_appearance_shape_baking)
                },
                tone = StatusBadgeTone.PRIMARY,
                icon = null,
                leadingContent = {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp),
                        variant = CrystalLoaderVariant.Inline,
                    )
                },
                liveRegionAnnouncement = activeSyncStatusMessage,
                modifier = Modifier.testTag("shape_sync_progress_banner"),
            )
        }

        activeSyncError != null -> {
            ThemedInlineStatusBanner(
                message = activeSyncError,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                modifier = Modifier.testTag("shape_sync_error_banner"),
                trailingAction = {
                    if (requiresSaveAsNew && selectedSlot == WearableType.SHAPE) {
                        ThemedButton(
                            onClick = onSaveAsNewShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_error_save_as_new"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(
                                stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_save_as_new_shape", "Save as New Shape")),
                            )
                        }
                    } else {
                        ThemedButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_sync_retry_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_retry", "Retry")))
                        }
                    }
                },
            )
        }

        syncState is AppearanceSyncState.Succeeded -> {
            val successMessage = syncState.formatLocalized()
            ThemedInlineStatusBanner(
                message = successMessage,
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Status.CloudSynced,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionAnnouncement = successMessage,
                modifier = Modifier.testTag("shape_sync_success_banner"),
            )
        }
    }
}

fun LazyGridScope.outfitsReconnectingBannerItem(isConnected: Boolean) {
    if (!isConnected) {
        item(key = "outfits_reconnecting_banner", span = { GridItemSpan(maxLineSpan) }) {
            SimulatorReconnectingBanner(testTag = "outfits_reconnecting_banner")
        }
    }
}

fun syncWearableTintBomPreview(
    host: ViewerHost,
    state: BodyShapeEditorState,
    slot: WearableType,
    itemId: UUID?,
) {
    if (state.isSlotDirty(slot, itemId)) {
        host.appearanceBomPreview.previewWearableChannels(slot)
    } else {
        host.appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
    }
}

fun discardAppearanceEditorSlot(
    host: ViewerHost,
    context: Context,
    selfId: UUID?,
    slot: WearableType,
    itemId: UUID?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onStatus: (String) -> Unit,
    onClearError: () -> Unit,
) {
    val current = host.appearanceDraft.state.value
    val settled = if (slot == WearableType.SHAPE) current.onSliderDragFinished() else current
    val previousWearable = current.activeWearableFor(slot, itemId)
    val previousParams = current.params.copyOf()
    val wasSlotDirty = current.isSlotDirty(slot, itemId)
    val previousUndoStack = if (slot == WearableType.SHAPE) settled.undoStack else null
    val previousRedoStack = if (slot == WearableType.SHAPE) settled.redoStack else null
    val nextState = host.appearanceDraft.onWearableDiscarded(slot, itemId)
    val expectedSlotRevision = nextState.slotRevisionFor(slot, itemId)
    host.appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
    onStatus(context.getString(UiComponentsR.string.social_outfits_status_discarded))
    onClearError()
    applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.params)
    val slotLabel = context.getString(slot.labelRes())
    val msg = context.getString(UiComponentsR.string.settings_outfits_discard_slot_undo, slotLabel)
    val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
    scope.launch {
        val _ = showUndoSnackbar(snack, msg, undoLabel) {
            val beforeRestore = host.appearanceDraft.state.value
            val restored = host.appearanceDraft.restoreSlotSnapshot(
                slot = slot,
                previousWearable = previousWearable,
                previousParams = previousParams,
                wasSlotDirty = wasSlotDirty,
                itemId = itemId,
                expectedSlotRevision = expectedSlotRevision,
                previousUndoStack = previousUndoStack,
                previousRedoStack = previousRedoStack,
            )
            if (restored === beforeRestore) return@showUndoSnackbar
            onStatus(context.getString(UiComponentsR.string.settings_outfits_restored_slot_edits, slotLabel))
            onClearError()
            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
            if (wasSlotDirty) {
                host.appearanceBomPreview.previewWearableChannels(slot)
            }
        }
    }
}

fun formatAttachToPointMessage(
    ctx: android.content.Context,
    add: Boolean,
    itemName: String,
    ptName: String,
): String = ctx.getString(
    if (add) ViewerResourceBridge.stringResByName("social_info_notice_added_to_point", "Added %1\$s to %2\$s.") else ViewerResourceBridge.stringResByName("social_info_notice_attached_to_point", "Attached %1\$s to %2\$s."),
    itemName,
    ptName,
)
