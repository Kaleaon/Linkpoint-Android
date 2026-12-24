package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
    applyShapePreviewToScene(
        host = host,
        selfId = selfId,
        nextParams = host.appearanceDraft.state.value.previewParams,
        authoritative = false,
    )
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
            Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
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
                Text(
                    text = stringResource(R.string.settings_outfits_appearance_no_inventory_textures),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 220.dp)) {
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
                borderColor = cs.outlineVariant.copy(alpha = 0.6f),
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
                containerColor = cs.subtleContainerTint(ContainerTone.ERROR),
                borderColor = cs.error.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth().testTag("shape_sync_error_banner"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
                borderColor = cs.primary.copy(alpha = 0.45f),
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
