package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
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
import androidx.compose.ui.semantics.Role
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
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

internal fun recordAppearanceWearableSaved(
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
internal fun WearableTextureThumbnail(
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
    val validId =
        textureId?.takeUnless {
            AvatarTextureSlots.isUnsetTexture(it) || it == Messages.NULL_UUID ||
                AvatarTextureSlots.isBomSentinel(it)
        }
    val hasTex = validId != null
    val maxDimensionPx = with(LocalDensity.current) { previewSize.roundToPx().coerceAtLeast(1) }
    var imageBitmap by remember(validId, maxDimensionPx) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(validId, maxDimensionPx) {
        imageBitmap = null
        if (validId == null) return@LaunchedEffect
        val decoded = host.textures.awaitTexture(validId, targetMaxDimension = maxDimensionPx) ?: return@LaunchedEffect
        imageBitmap = withContext(Dispatchers.Default) {
            decoded.toUiBitmap(maxDimensionPx)?.asImageBitmap()
        }
    }

    val shape = MaterialTheme.shapes.extraSmall
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(previewSize)
            .clip(shape)
            .background(
                if (hasTex) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                shape,
            )
            .themedBorder(color = cs.outlineVariant, shape = shape),
    ) {
        val bmp = imageBitmap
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
                imageVector = LinkpointIcons.Inventory.Texture,
                contentDescription = contentDescription,
                tint = if (hasTex) cs.primary else cs.onSurfaceVariant,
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
internal fun AppearanceTexturePickerDialog(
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
    ThemedDialog(
        title = stringResource(R.string.settings_outfits_appearance_pick_texture_title, activeTextureSlot.label),
        onDismissRequest = onDismiss,
        scrollableBody = false,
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
                Text(stringResource(R.string.settings_outfits_appearance_apply_uuid))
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
                    Text(stringResource(R.string.settings_outfits_appearance_clear_texture))
                }
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            }
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            if (inventoryTextures.isEmpty()) {
                LinkpointStateBlock(
                    kind = StateBlockKind.EMPTY,
                    surface = StateBlockSurface.INLINE,
                    icon = LinkpointIcons.Inventory.Texture,
                    title = stringResource(R.string.settings_outfits_appearance_no_inventory_textures_title),
                    message = stringResource(R.string.settings_outfits_appearance_no_inventory_textures),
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
                            unifiedScrollMaxHeight = 220.dp,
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
                            supportingContent = {
                                Text(
                                    texItem.assetId.toString().take(8),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier =
                            Modifier.themedEnabledState(canEditTextures).audioClickable(enabled = canEditTextures, role = Role.Button) {
                                val chosenUuid = texItem.assetId ?: return@audioClickable
                                onApplyTexture(chosenUuid)
                            },
                        )
                    }
                }
            }
            ThemedTextField(
                value = manualTextureUuid,
                onValueChange = { onManualTextureUuidChange(it.trim()) },
                label = { Text(stringResource(R.string.settings_outfits_appearance_texture_uuid_label)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("appearance_texture_uuid_input"),
            )
        }
    }
}

@Composable
internal fun AppearanceEditorSyncStatusBanner(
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
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainerLow,
                borderColor = cs.outlineVariant,
                modifier = Modifier.fillMaxWidth().testTag("shape_sync_progress_banner"),
            ) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
                        .linkpointPoliteStatus(
                            activeSyncStatusMessage,
                            mergeDescendants = true,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                borderColor = cs.error,
                modifier = Modifier.fillMaxWidth().testTag("shape_sync_error_banner"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        LinkpointIcons.Status.ErrorOutline,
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
                            onClick = onSaveAsNewShape,
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_error_save_as_new"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(
                                stringResource(R.string.settings_outfits_appearance_save_as_new_shape),
                            )
                        }
                    } else {
                        ThemedButton(
                            onClick = onRetry,
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_sync_retry_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_retry))
                        }
                    }
                }
            }
        }

        syncState is AppearanceSyncState.Succeeded -> {
            val successMessage = syncState.formatLocalized()
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainerLow,
                borderColor = cs.primary,
                modifier = Modifier.fillMaxWidth().testTag("shape_sync_success_banner"),
            ) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .linkpointPoliteStatus(successMessage, mergeDescendants = true),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        Icons.Filled.CloudDone,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = cs.primary,
                    )
                    Text(
                        text = successMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                    )
                }
            }
        }
    }
}

internal fun LazyGridScope.outfitsReconnectingBannerItem(isConnected: Boolean) {
    if (!isConnected) {
        item(key = "outfits_reconnecting_banner", span = { GridItemSpan(maxLineSpan) }) {
            SimulatorReconnectingBanner(testTag = "outfits_reconnecting_banner")
        }
    }
}

internal fun syncWearableTintBomPreview(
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

internal fun discardAppearanceEditorSlot(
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
    val previousWearable = current.activeWearableFor(slot, itemId)
    val previousParams = current.params.copyOf()
    val wasSlotDirty = current.isSlotDirty(slot, itemId)
    val nextState = host.appearanceDraft.onWearableDiscarded(slot, itemId)
    host.appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
    onStatus(context.getString(R.string.social_outfits_status_discarded))
    onClearError()
    applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.params)
    val slotLabel = context.getString(slot.labelRes())
    val msg = context.getString(R.string.settings_outfits_discard_slot_undo, slotLabel)
    val undoLabel = context.getString(R.string.shell_undo_action)
    scope.launch {
        val _ = showUndoSnackbar(snack, msg, undoLabel) {
            val restored = host.appearanceDraft.restoreSlotSnapshot(
                slot = slot,
                previousWearable = previousWearable,
                previousParams = previousParams,
                wasSlotDirty = wasSlotDirty,
                itemId = itemId,
            )
            onStatus(context.getString(R.string.settings_outfits_restored_slot_edits, slotLabel))
            onClearError()
            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
            if (wasSlotDirty) {
                host.appearanceBomPreview.previewWearableChannels(slot)
            }
        }
    }
}

internal fun formatAttachToPointMessage(
    ctx: android.content.Context,
    add: Boolean,
    itemName: String,
    ptName: String,
): String = ctx.getString(
    if (add) R.string.social_info_notice_added_to_point else R.string.social_info_notice_attached_to_point,
    itemName,
    ptName,
)
