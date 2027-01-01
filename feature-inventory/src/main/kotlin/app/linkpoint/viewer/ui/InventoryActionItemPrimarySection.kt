package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun InventoryActionItemPrimarySection(
    item: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    isCrowdDietActive: Boolean,
    onDismiss: () -> Unit,
    onPrimaryLandmarkTeleport: (InventoryItem) -> Unit,
    onAboutLandmark: (InventoryItem) -> Unit,
    onShowLandmarkOnMap: (InventoryItem) -> Unit,
    onCopyLandmarkSlurl: (InventoryItem) -> Unit,
    onToggleLandmarkFavorite: (InventoryItem, Boolean) -> Unit,
    onToggleWearableFavorite: (InventoryItem, Boolean) -> Unit,
    onPrimaryReadNotecard: (InventoryItem) -> Unit,
    onPreviewTexture: (InventoryItem) -> Unit,
    onPreviewMedia: (InventoryItem) -> Unit,
    onEditNotecard: (InventoryItem) -> Unit,
    onOpenScript: (InventoryItem) -> Unit,
    onEditGesture: (InventoryItem) -> Unit,
    onOpenMaterial: (InventoryItem) -> Unit,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
    onOpenAttachmentPicker: (InventoryItem) -> Unit,
    onAttachConflict: ((AttachConflictPreview) -> Unit)?,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    onUnpackBox: (InventoryItem) -> Unit,
    onUnpackAndTryOnBox: (InventoryItem) -> Unit,
    onRezItem: (InventoryItem) -> Unit,
    onRestoreToLastPosition: (InventoryItem) -> Unit,
    onAddAnimationToAo: (InventoryItem) -> Unit,
    onApplySettingsLocally: (InventoryItem) -> Unit,
    onApplySettingsToParcelRequest: (InventoryItem) -> Unit,
    onOpenSettingsInEepEditor: (InventoryItem) -> Unit,
    onUseSharedEnvironment: () -> Unit,
    onCallingCardViewProfile: (UUID, String) -> Unit,
    onCallingCardSendIm: (UUID, String) -> Unit,
    onCallingCardOfferTeleport: (UUID, String) -> Unit,
    onCallingCardRequestTeleport: (UUID, String) -> Unit,
) {
    val resolved = inv.resolveItem(item)
    val targetId = inv.linkTargetId(item)
    val caps = uiState.caps
    when (inv.effectiveAssetType(item)) {
        InventoryActionLogic.ASSET_CALLING_CARD -> {
            val recipientId = remember(inv, item) {
                InventoryActionLogic.callingCardRecipientId(inv, item)
            }
            if (recipientId != null) {
                val sessionState by host.session.state.collectAsStateWithLifecycle()
                val isConnected = sessionState == ConnectionState.CONNECTED
                val displayName = remember(recipientId, resolved.name, host.session.knownNames) {
                    host.session.knownName(recipientId)?.takeIf { it.isNotBlank() }
                        ?: resolved.name.ifBlank { "—" }
                }
                SafeListItem(
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_calling_card_view_profile)) },
                    leadingContent = { Icon(LinkpointIcons.Avatar.Profile, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_sheet_calling_card_profile"),
                    role = Role.Button,
                    onClick = { onCallingCardViewProfile(recipientId, displayName) },
                )
                SafeListItem(
                    headlineContent = {
                        Text(
                            text = stringResource(FeatureInventoryR.string.inventory_calling_card_send_im),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    leadingContent = {
                        Icon(
                            LinkpointIcons.Comms.ChatThread,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.12f),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_sheet_calling_card_im"),
                    role = Role.Button,
                    onClick = { onCallingCardSendIm(recipientId, displayName) },
                )
                SafeListItem(
                    enabled = isConnected && !mutationBusy,
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_calling_card_offer_teleport)) },
                    leadingContent = { Icon(LinkpointIcons.World.LocationPlace, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(isConnected && !mutationBusy)
                        .testTag("inventory_sheet_calling_card_offer_tp"),
                    role = Role.Button,
                    onClick = { onCallingCardOfferTeleport(recipientId, displayName) },
                )
                SafeListItem(
                    enabled = isConnected && !mutationBusy,
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_calling_card_request_teleport)) },
                    leadingContent = { Icon(LinkpointIcons.Comms.Send, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(isConnected && !mutationBusy)
                        .testTag("inventory_sheet_calling_card_request_tp"),
                    role = Role.Button,
                    onClick = { onCallingCardRequestTeleport(recipientId, displayName) },
                )
            }
        }

        InventoryActionLogic.ASSET_TEXTURE -> {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_preview_texture)) },
                supportingContent = if (!uiState.rlvaAllowsViewTexture) {
                    { Text(stringResource(ViewerResourceBridge.stringResByName("world_rlva_texture_view_locked_message"))) }
                } else {
                    null
                },
                leadingContent = { Icon(LinkpointIcons.Inventory.Texture, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(uiState.rlvaAllowsViewTexture)
                    .testTag("inventory_sheet_preview_texture"),
                enabled = uiState.rlvaAllowsViewTexture,
                role = Role.Button,
                onClick = {
                    if (uiState.rlvaAllowsViewTexture) {
                        onPreviewTexture(resolved)
                    }
                },
            )
        }

        InventoryActionLogic.ASSET_LANDMARK -> {
            InventoryActionLandmarkRows(
                item = resolved,
                inv = inv,
                favoriteLandmarks = uiState.favoriteLandmarks,
                canUseItemActions = caps.canUseItemActions,
                onTeleport = { onPrimaryLandmarkTeleport(resolved) },
                onAbout = { onAboutLandmark(resolved) },
                onShowOnMap = { onShowLandmarkOnMap(resolved) },
                onCopySlurl = { onCopyLandmarkSlurl(resolved) },
                onToggleFavorite = { pinned -> onToggleLandmarkFavorite(resolved, pinned) },
            )
        }

        InventoryActionLogic.ASSET_NOTECARD -> {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_read_notecard)) },
                supportingContent = if (!uiState.rlvaAllowsViewNote) {
                    { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted"))) }
                } else {
                    null
                },
                leadingContent = { Icon(LinkpointIcons.Inventory.Notecard, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(uiState.rlvaAllowsViewNote)
                    .testTag("inventory_sheet_read_notecard"),
                enabled = uiState.rlvaAllowsViewNote,
                role = Role.Button,
                onClick = { onPrimaryReadNotecard(item) },
            )
            if (caps.canUseItemActions && InventoryActionLogic.canEditInventoryItem(inv, item)) {
                SafeListItem(
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_edit_notecard)) },
                    supportingContent = if (!uiState.rlvaAllowsViewNote) {
                        { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted"))) }
                    } else {
                        null
                    },
                    leadingContent = { Icon(LinkpointIcons.Action.RenameAnnotate, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(uiState.rlvaAllowsViewNote)
                        .testTag("inventory_sheet_edit_notecard"),
                    enabled = uiState.rlvaAllowsViewNote,
                    role = Role.Button,
                    onClick = { onEditNotecard(item) },
                )
            }
        }

        InventoryActionLogic.ASSET_SCRIPT -> {
            val isReadOnlyScript = !caps.canUseItemActions || !InventoryActionLogic.canEditInventoryItem(inv, item)
            SafeListItem(
                headlineContent = {
                    Text(
                        stringResource(
                            if (isReadOnlyScript) {
                                ViewerResourceBridge.stringResByName("inventory_sheet_view_script")
                            } else {
                                ViewerResourceBridge.stringResByName("inventory_sheet_edit_script")
                            },
                        ),
                    )
                },
                supportingContent = if (!uiState.rlvaAllowsViewScript) {
                    { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted"))) }
                } else {
                    null
                },
                leadingContent = { Icon(LinkpointIcons.Action.CodeScript, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(uiState.rlvaAllowsViewScript)
                    .testTag(
                        if (isReadOnlyScript) {
                            "inventory_sheet_view_script"
                        } else {
                            "inventory_sheet_edit_script"
                        },
                    ),
                enabled = uiState.rlvaAllowsViewScript,
                role = Role.Button,
                onClick = { onOpenScript(item) },
            )
        }

        InventoryActionLogic.ASSET_MATERIAL -> {
            val isReadOnlyMaterial = !caps.canUseItemActions ||
                !uiState.hasUpdateMaterialCap ||
                !InventoryActionLogic.canEditInventoryItem(inv, item)
            SafeListItem(
                headlineContent = {
                    Text(
                        stringResource(
                            if (isReadOnlyMaterial) {
                                FeatureInventoryR.string.inventory_sheet_view_material
                            } else {
                                FeatureInventoryR.string.inventory_sheet_edit_material
                            },
                        ),
                    )
                },
                leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag(
                        if (isReadOnlyMaterial) {
                            "inventory_sheet_view_material"
                        } else {
                            "inventory_sheet_edit_material"
                        },
                    ),
                role = Role.Button,
                onClick = { onOpenMaterial(item) },
            )
        }

        InventoryActionLogic.ASSET_OBJECT,
        InventoryActionLogic.ASSET_MESH,
        -> {
            InventoryActionObjectMeshSection(
                item = item,
                resolved = resolved,
                targetId = targetId,
                inv = inv,
                host = host,
                uiState = uiState,
                mutationBusy = mutationBusy,
                isCrowdDietActive = isCrowdDietActive,
                onDismiss = onDismiss,
                onRezItem = onRezItem,
                onRestoreToLastPosition = onRestoreToLastPosition,
                onAttachConflict = onAttachConflict,
                onOpenAttachmentPicker = onOpenAttachmentPicker,
                onOutfitNotice = onOutfitNotice,
                onOutfitError = onOutfitError,
                onUnpackBox = onUnpackBox,
                onUnpackAndTryOnBox = onUnpackAndTryOnBox,
                onToggleWearableFavorite = onToggleWearableFavorite,
            )
        }

        InventoryActionLogic.ASSET_CLOTHING,
        InventoryActionLogic.ASSET_BODY_PART,
        -> {
            InventoryActionClothingBodyPartSection(
                item = item,
                resolved = resolved,
                targetId = targetId,
                inv = inv,
                host = host,
                uiState = uiState,
                mutationBusy = mutationBusy,
                onDismiss = onDismiss,
                onToggleWearableFavorite = onToggleWearableFavorite,
            )
        }

        InventoryActionLogic.ASSET_LINK_FOLDER -> {
            val linkedFolder = inv.resolveLinkedFolderId(item)?.let { inv.folders[it] }
            if (
                caps.canUseItemActions &&
                linkedFolder != null &&
                InventoryActionLogic.canWearFolder(inv, linkedFolder)
            ) {
                InventoryLinkedFolderOutfitActions(
                    linkedFolder = linkedFolder,
                    isConnected = uiState.isConnected,
                    isOutfitSwapBusy = uiState.isOutfitSwapBusy,
                    onWearFolderOutfit = onWearFolderOutfit,
                    onRemoveFolderOutfit = onRemoveFolderOutfit,
                )
            }
        }

        InventoryActionLogic.ASSET_SOUND -> {
            if (caps.canUseItemActions) {
                SafeListItem(
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_preview_sound_action)) },
                    supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_preview_sound_action_desc)) },
                    leadingContent = { Icon(LinkpointIcons.Media.VolumeOn, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_sheet_preview_sound"),
                    role = Role.Button,
                    onClick = { onPreviewMedia(item) },
                )
            }
        }

        InventoryActionLogic.ASSET_ANIMATION -> {
            if (caps.canUseItemActions) {
                SafeListItem(
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_preview_animation_action)) },
                    supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_preview_animation_action_desc)) },
                    leadingContent = { Icon(LinkpointIcons.Media.Play, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_sheet_preview_animation"),
                    role = Role.Button,
                    onClick = { onPreviewMedia(item) },
                )
                SafeListItem(
                    headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_to_client_side_ao)) },
                    supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_assign_to_stand_walk_run)) },
                    leadingContent = { Icon(LinkpointIcons.Avatar.Animation, contentDescription = null) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_sheet_add_to_ao"),
                    role = Role.Button,
                    onClick = { onAddAnimationToAo(resolved) },
                )
            }
        }

        InventoryActionLogic.ASSET_GESTURE -> {
            InventoryActionGestureSection(
                resolved = resolved,
                targetId = targetId,
                inv = inv,
                host = host,
                uiState = uiState,
                onDismiss = onDismiss,
                onEditGesture = onEditGesture,
                onOutfitNotice = onOutfitNotice,
            )
        }

        InventoryActionLogic.ASSET_SETTINGS -> {
            InventoryActionSettingsSection(
                resolved = resolved,
                uiState = uiState,
                onApplySettingsLocally = onApplySettingsLocally,
                onApplySettingsToParcelRequest = onApplySettingsToParcelRequest,
                onOpenSettingsInEepEditor = onOpenSettingsInEepEditor,
                onUseSharedEnvironment = onUseSharedEnvironment,
            )
        }
    }
}
