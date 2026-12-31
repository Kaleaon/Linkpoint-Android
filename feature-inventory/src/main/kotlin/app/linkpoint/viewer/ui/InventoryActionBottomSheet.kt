package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryActionBottomSheet(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onPrimaryLandmarkTeleport: (InventoryItem) -> Unit,
    onAboutLandmark: (InventoryItem) -> Unit = {},
    onShowLandmarkOnMap: (InventoryItem) -> Unit = {},
    onCopyLandmarkSlurl: (InventoryItem) -> Unit = {},
    onToggleLandmarkFavorite: (InventoryItem, Boolean) -> Unit = { _, _ -> },
    onToggleWearableFavorite: (InventoryItem, Boolean) -> Unit = { _, _ -> },
    onPrimaryReadNotecard: (InventoryItem) -> Unit,
    onPreviewTexture: (InventoryItem) -> Unit,
    onPreviewMedia: (InventoryItem) -> Unit = {},
    onEditNotecard: (InventoryItem) -> Unit,
    onOpenScript: (InventoryItem) -> Unit = {},
    onEditGesture: (InventoryItem) -> Unit = {},
    onOpenMaterial: (InventoryItem) -> Unit = {},
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit = {},
    onNewGesture: (UUID) -> Unit = {},
    onNewMaterial: (UUID) -> Unit = {},
    onNewClothes: (UUID) -> Unit = {},
    onNewBodyParts: (UUID) -> Unit = {},
    onNewSettings: (UUID) -> Unit = {},
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onTryOnFolderOutfit: (InventoryFolder) -> Unit = {},
    onRemoveFolderOutfit: (InventoryFolder) -> Unit = {},
    onOpenAttachmentPicker: (InventoryItem) -> Unit,
    onAttachConflict: ((AttachConflictPreview) -> Unit)? = null,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    onUnpackBox: (InventoryItem) -> Unit,
    onUnpackAndTryOnBox: (InventoryItem) -> Unit = {},
    onRezItem: (InventoryItem) -> Unit,
    onRestoreToLastPosition: (InventoryItem) -> Unit = {},
    onAddAnimationToAo: (InventoryItem) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onUngroupFolder: (InventoryFolder) -> Unit = {},
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onCopy: (InventoryItem) -> Unit,
    onCopyToSuitcase: (InventoryItem, UUID) -> Unit = { _, _ -> },
    onMoveToSuitcase: (InventoryItem, UUID) -> Unit = { _, _ -> },
    onCopyToClipboard: (InventoryItem) -> Unit = {},
    onPasteIntoFolder: (InventoryFolder) -> Unit = {},
    onPasteLinkIntoFolder: (InventoryFolder) -> Unit = {},
    onShare: (InventoryTarget) -> Unit,
    onFindOriginal: (InventoryItem) -> Unit = {},
    onFindAllLinks: (InventoryTarget) -> Unit = {},
    onReplaceLinks: (InventoryItem) -> Unit = {},
    onCleanupBrokenLinks: () -> Unit = {},
    onProperties: (InventoryItem) -> Unit,
    onToggleProtection: (InventoryFolder, Boolean) -> Unit = { _, _ -> },
    onCreateLink: (InventoryItem) -> Unit,
    onRestoreFromTrash: (InventoryTarget) -> Unit,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
    onEmptyLostAndFoundRequest: () -> Unit = {},
    onApplySettingsLocally: (InventoryItem) -> Unit = {},
    onApplySettingsToParcelRequest: (InventoryItem) -> Unit = {},
    onOpenSettingsInEepEditor: (InventoryItem) -> Unit = {},
    onUseSharedEnvironment: () -> Unit = {},
    onCallingCardViewProfile: (UUID, String) -> Unit = { _, _ -> },
    onCallingCardSendIm: (UUID, String) -> Unit = { _, _ -> },
    onCallingCardOfferTeleport: (UUID, String) -> Unit = { _, _ -> },
    onCallingCardRequestTeleport: (UUID, String) -> Unit = { _, _ -> },
    onFolderConferenceChat: (InventoryFolder, List<UUID>) -> Unit = { _, _ -> },
    onChangeThumbnail: ((InventoryTarget) -> Unit)? = null,
    onManageTags: ((InventoryTarget) -> Unit)? = null,
    aisThumbnailSupportedOverride: Boolean? = null,
    mutationBusy: Boolean = false,
    isCrowdDietActive: Boolean = false,
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    onMoveToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)? = null,
    onCopyToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
    onPasteLinkToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
) {
    val uiState = rememberInventoryActionSheetUiState(
        target = target,
        inv = inv,
        host = host,
        mutationBusy = mutationBusy,
        onOutfitNotice = onOutfitNotice,
        onOutfitError = onOutfitError,
    )
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = target.name,
        paneTitleText = target.name,
        onClose = onDismiss,
        closeTestTag = "inventory_action_sheet_close",
        closeContentDescription = stringResource(FeatureInventoryR.string.inventory_action_sheet_close_cd, LocaleFormatters.isolateBidi(target.name)),
        sheetState = sheetState,
        compactBodyHeaderReserve = 120.dp,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        modifier = Modifier.testTag("inventory_action_bottom_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
        ) {
            InventoryActionSheetHeader(
                host = host,
                inv = inv,
                target = target,
                caps = uiState.caps,
                headerIcon = uiState.headerIcon,
                isHighlighted = uiState.wornHeaderEntry != null || uiState.isAttachedItem || uiState.isActiveGesture,
                wornWearableType = uiState.wornHeaderEntry?.wearableType,
                onDismiss = onDismiss,
                showTitleAndClose = false,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(),
            ) {
                if (target is InventoryTarget.Folder) {
                    InventoryActionFolderSection(
                        folder = target.folder,
                        inv = inv,
                        host = host,
                        uiState = uiState,
                        mutationBusy = mutationBusy,
                        isCrowdDietActive = isCrowdDietActive,
                        onFolderConferenceChat = onFolderConferenceChat,
                        onWearFolderOutfit = onWearFolderOutfit,
                        onTryOnFolderOutfit = onTryOnFolderOutfit,
                        onRemoveFolderOutfit = onRemoveFolderOutfit,
                        onNewNotecard = onNewNotecard,
                        onNewScript = onNewScript,
                        onNewGesture = onNewGesture,
                        onNewMaterial = onNewMaterial,
                        onNewClothes = onNewClothes,
                        onNewBodyParts = onNewBodyParts,
                        onNewSettings = onNewSettings,
                    )
                }

                if (target is InventoryTarget.Item) {
                    InventoryActionItemPrimarySection(
                        item = target.item,
                        inv = inv,
                        host = host,
                        uiState = uiState,
                        mutationBusy = mutationBusy,
                        isCrowdDietActive = isCrowdDietActive,
                        onDismiss = onDismiss,
                        onPrimaryLandmarkTeleport = onPrimaryLandmarkTeleport,
                        onAboutLandmark = onAboutLandmark,
                        onShowLandmarkOnMap = onShowLandmarkOnMap,
                        onCopyLandmarkSlurl = onCopyLandmarkSlurl,
                        onToggleLandmarkFavorite = onToggleLandmarkFavorite,
                        onToggleWearableFavorite = onToggleWearableFavorite,
                        onPrimaryReadNotecard = onPrimaryReadNotecard,
                        onPreviewTexture = onPreviewTexture,
                        onPreviewMedia = onPreviewMedia,
                        onEditNotecard = onEditNotecard,
                        onOpenScript = onOpenScript,
                        onEditGesture = onEditGesture,
                        onOpenMaterial = onOpenMaterial,
                        onWearFolderOutfit = onWearFolderOutfit,
                        onRemoveFolderOutfit = onRemoveFolderOutfit,
                        onOpenAttachmentPicker = onOpenAttachmentPicker,
                        onAttachConflict = onAttachConflict,
                        onOutfitNotice = onOutfitNotice,
                        onOutfitError = onOutfitError,
                        onUnpackBox = onUnpackBox,
                        onUnpackAndTryOnBox = onUnpackAndTryOnBox,
                        onRezItem = onRezItem,
                        onRestoreToLastPosition = onRestoreToLastPosition,
                        onAddAnimationToAo = onAddAnimationToAo,
                        onApplySettingsLocally = onApplySettingsLocally,
                        onApplySettingsToParcelRequest = onApplySettingsToParcelRequest,
                        onOpenSettingsInEepEditor = onOpenSettingsInEepEditor,
                        onUseSharedEnvironment = onUseSharedEnvironment,
                        onCallingCardViewProfile = onCallingCardViewProfile,
                        onCallingCardSendIm = onCallingCardSendIm,
                        onCallingCardOfferTeleport = onCallingCardOfferTeleport,
                        onCallingCardRequestTeleport = onCallingCardRequestTeleport,
                    )

                    ThemedHorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }

                InventoryActionCommonManagementSection(
                    target = target,
                    inv = inv,
                    host = host,
                    uiState = uiState,
                    mutationBusy = mutationBusy,
                    aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
                    otherPaneTarget = otherPaneTarget,
                    onShare = onShare,
                    onFindOriginal = onFindOriginal,
                    onFindAllLinks = onFindAllLinks,
                    onReplaceLinks = onReplaceLinks,
                    onCleanupBrokenLinks = onCleanupBrokenLinks,
                    onProperties = onProperties,
                    onManageTags = onManageTags,
                    onChangeThumbnail = onChangeThumbnail,
                    onCopy = onCopy,
                    onCopyToSuitcase = onCopyToSuitcase,
                    onMoveToSuitcase = onMoveToSuitcase,
                    onCreateLink = onCreateLink,
                    onCopyToClipboard = onCopyToClipboard,
                    onPasteIntoFolder = onPasteIntoFolder,
                    onPasteLinkIntoFolder = onPasteLinkIntoFolder,
                    onRestoreFromTrash = onRestoreFromTrash,
                    onCreateSubfolder = onCreateSubfolder,
                    onToggleProtection = onToggleProtection,
                    onRename = onRename,
                    onMove = onMove,
                    onUngroupFolder = onUngroupFolder,
                    onMoveToOtherPane = onMoveToOtherPane,
                    onCopyToOtherPane = onCopyToOtherPane,
                    onPasteLinkToOtherPane = onPasteLinkToOtherPane,
                    onMoveToTrash = onMoveToTrash,
                    onDeletePermanentlyRequest = onDeletePermanentlyRequest,
                    onEmptyTrashRequest = onEmptyTrashRequest,
                    onEmptyLostAndFoundRequest = onEmptyLostAndFoundRequest,
                )
            }
        }
    }
}

@Composable
private fun InventoryActionFolderSection(
    folder: InventoryFolder,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    isCrowdDietActive: Boolean,
    onFolderConferenceChat: (InventoryFolder, List<UUID>) -> Unit,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onTryOnFolderOutfit: (InventoryFolder) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit,
    onNewGesture: (UUID) -> Unit,
    onNewMaterial: (UUID) -> Unit,
    onNewClothes: (UUID) -> Unit,
    onNewBodyParts: (UUID) -> Unit,
    onNewSettings: (UUID) -> Unit,
) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val conferenceParticipants = remember(inv, folder.id, host.session.selfId) {
        InventoryActionLogic.callingCardConferenceParticipantIds(inv, folder.id, selfId = host.session.selfId)
    }
    if (conferenceParticipants.isNotEmpty()) {
        SafeListItem(
            enabled = isConnected && !mutationBusy,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_calling_card_conference_chat)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_calling_card_conference_chat_desc)) },
            leadingContent = { Icon(LinkpointIcons.Avatar.NearbyGroup, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .themedEnabledState(isConnected && !mutationBusy)
                .testTag("inventory_sheet_conference_chat"),
            role = Role.Button,
            onClick = { onFolderConferenceChat(folder, conferenceParticipants) },
        )
    }
    val canWearFolder = InventoryActionLogic.canWearFolder(inv, folder)
    if (canWearFolder) {
        SafeListItem(
            enabled = uiState.canMutateOutfit,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_wear_add_outfit_items)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_attach_wear_clothing_body_parts)) },
            leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_wear_folder"),
            role = Role.Button,
            onClick = { onWearFolderOutfit(folder, true) },
        )
        SafeListItem(
            enabled = uiState.canMutateOutfit,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_to_outfit)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_to_outfit_desc)) },
            leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_add_folder"),
            role = Role.Button,
            onClick = { onWearFolderOutfit(folder, false) },
        )
        SafeListItem(
            enabled = uiState.canMutateOutfit && !isCrowdDietActive,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.try_on_action_try_on_folder)) },
            supportingContent = {
                Text(
                    if (isCrowdDietActive) {
                        stringResource(ViewerResourceBridge.stringResByName("try_on_notice_crowd_diet_active"))
                    } else {
                        stringResource(FeatureInventoryR.string.try_on_action_try_on_folder_desc)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_try_on_folder"),
            role = Role.Button,
            onClick = { onTryOnFolderOutfit(folder) },
        )
        val removeFolderLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_remove_from_current_outfit"))
        SafeListItem(
            enabled = uiState.canMutateOutfit,
            headlineContent = { Text(removeFolderLabel) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_remove_from_current_outfit_desc)) },
            leadingContent = { Icon(LinkpointIcons.Action.RemoveCircle, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                        removeFolderLabel,
                        folder.name,
                    )
                }
                .testTag("inventory_sheet_remove_folder"),
            role = Role.Button,
            onClick = { onRemoveFolderOutfit(folder) },
        )
    }
    if (uiState.caps.canCreateSubfolder) {
        InventoryActionFolderCreateRows(
            folderId = folder.id,
            onNewNotecard = onNewNotecard,
            onNewScript = onNewScript,
            onNewGesture = onNewGesture,
            canCreateMaterial = uiState.hasUpdateMaterialCap,
            onNewMaterial = onNewMaterial,
            onNewClothes = onNewClothes,
            onNewBodyParts = onNewBodyParts,
            onNewSettings = onNewSettings,
        )
    }
}

@Composable
private fun InventoryActionItemPrimarySection(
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

@Composable
private fun InventoryActionObjectMeshSection(
    item: InventoryItem,
    resolved: InventoryItem,
    targetId: UUID,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    isCrowdDietActive: Boolean,
    onDismiss: () -> Unit,
    onRezItem: (InventoryItem) -> Unit,
    onRestoreToLastPosition: (InventoryItem) -> Unit,
    onAttachConflict: ((AttachConflictPreview) -> Unit)?,
    onOpenAttachmentPicker: (InventoryItem) -> Unit,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    onUnpackBox: (InventoryItem) -> Unit,
    onUnpackAndTryOnBox: (InventoryItem) -> Unit,
    onToggleWearableFavorite: (InventoryItem, Boolean) -> Unit,
) {
    val caps = uiState.caps
    if (caps.canUseItemActions) {
        val attachFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_attach_failed"), LocaleFormatters.isolateBidi(item.name))
        val rezEnabled = uiState.itemEligibility?.isRezEligible == true
        SafeListItem(
            enabled = rezEnabled,
            headlineContent = {
                Text(
                    text = stringResource(FeatureInventoryR.string.world_inventory_rez_in_world),
                    modifier = Modifier.testTag("inventory_sheet_rez_in_world"),
                )
            },
            supportingContent = {
                Text(
                    if (!uiState.rlvaAllowsRez) {
                        stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))
                    } else {
                        stringResource(FeatureInventoryR.string.world_inventory_rez_in_world_desc)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Action.AddBox, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_rez_item"),
            role = Role.Button,
            onClick = { onRezItem(item) },
        )
        if (!inv.isLibraryItem(resolved)) {
            val restoreEnabled = caps.canRestoreToLastPosition
            SafeListItem(
                enabled = restoreEnabled,
                headlineContent = {
                    Text(
                        text = stringResource(FeatureInventoryR.string.world_inventory_restore_to_last_position),
                        modifier = Modifier.testTag("inventory_sheet_restore_to_last_position_label"),
                    )
                },
                supportingContent = {
                    Text(
                        if (!uiState.rlvaAllowsRez) {
                            stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))
                        } else {
                            stringResource(FeatureInventoryR.string.world_inventory_restore_to_last_position_desc)
                        },
                    )
                },
                leadingContent = {
                    Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null)
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_restore_to_last_position"),
                role = Role.Button,
                onClick = {
                    onRestoreToLastPosition(item)
                },
            )
        }
        val addBlockReason = remember(
            item,
            uiState.rlvaEnabled,
            uiState.rlvaRestrictions,
            uiState.wornAttachmentIds,
            uiState.sceneStructuralRevision,
        ) {
            host.session.queryRlvaAttachInventoryItemBlockReason(
                item = item,
                attachmentPt = 0,
                add = true,
            )?.formatLocalized(uiState.sheetCtx)
        }
        val canAddAttachment = uiState.canMutateOutfit && addBlockReason == null
        SafeListItem(
            enabled = canAddAttachment,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_stack)) },
            supportingContent = {
                Text(addBlockReason ?: stringResource(FeatureInventoryR.string.social_info_add_stack_desc))
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Layout.Layers,
                    contentDescription = null,
                    tint = if (!uiState.canMutateOutfit) LocalContentColor.current else MaterialTheme.colorScheme.primary,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_add_attachment"),
            role = Role.Button,
            onClick = {
                val preview = host.session.previewAttachConflict(item, attachmentPt = 0, add = true)
                if (preview.requiresResolution && onAttachConflict != null) {
                    onDismiss()
                    onAttachConflict(preview)
                } else {
                    onDismiss()
                    val isLibraryItem = inv.isLibraryItem(resolved)
                    val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = true)
                    uiState.routeOutfitOutcome(res, attachFailedMsg) { ok ->
                        formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_added_item"), item.name)
                    }
                }
            },
        )
        val wearBlockReason = remember(
            item,
            uiState.rlvaEnabled,
            uiState.rlvaRestrictions,
            uiState.wornAttachmentIds,
            uiState.sceneStructuralRevision,
        ) {
            host.session.queryRlvaAttachInventoryItemBlockReason(
                item = item,
                attachmentPt = 0,
                add = false,
            )?.formatLocalized(uiState.sheetCtx)
        }
        val canWearAttachment = uiState.canMutateOutfit && wearBlockReason == null
        SafeListItem(
            enabled = canWearAttachment,
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_wear_replace"))) },
            supportingContent = {
                Text(wearBlockReason ?: stringResource(FeatureInventoryR.string.social_info_wear_replace_desc))
            },
            leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_wear_attachment"),
            role = Role.Button,
            onClick = {
                val preview = host.session.previewAttachConflict(item, attachmentPt = 0, add = false)
                if (preview.requiresResolution && onAttachConflict != null) {
                    onDismiss()
                    onAttachConflict(preview)
                } else {
                    onDismiss()
                    val isLibraryItem = inv.isLibraryItem(resolved)
                    val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = false)
                    uiState.routeOutfitOutcome(res, attachFailedMsg) { ok ->
                        formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_attached_item"), item.name)
                    }
                }
            },
        )
        // Attach-to stays enabled for a worn item even
        // when RLVa detach is locked: same-point
        // re-attach is allowed by the gate, and the
        // picker gates each destination individually.
        val canAttachTo = uiState.canMutateOutfit
        SafeListItem(
            enabled = canAttachTo,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_wear_attach)) },
            supportingContent = {
                Text(
                    stringResource(FeatureInventoryR.string.social_info_choose_attachment_point_mode),
                )
            },
            leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_attach_slot"),
            role = Role.Button,
            onClick = { onOpenAttachmentPicker(item) },
        )
    }
    val liveAttachedObj = if (uiState.isAttachedItem) {
        remember(targetId, item.id, host.session.selfId, uiState.sceneStructuralRevision) {
            InventoryActionLogic.findSelfAttachedSceneObject(
                scene = host.session.scene,
                selfId = host.session.selfId,
                targetId = targetId,
                itemId = item.id,
            )
        }
    } else {
        null
    }
    if (uiState.isAttachedItem) {
        val canActOnLiveAttachment = uiState.isConnected && !uiState.isOutfitSwapBusy && liveAttachedObj != null
        val touchLabel = stringResource(FeatureInventoryR.string.outfits_worn_attachment_touch)
        val editLabel = stringResource(FeatureInventoryR.string.outfits_worn_attachment_edit)
        val sceneUnavailableText =
            stringResource(FeatureInventoryR.string.outfits_worn_attachment_scene_unavailable)
        SafeListItem(
            enabled = canActOnLiveAttachment,
            headlineContent = { Text(touchLabel) },
            supportingContent = {
                Text(
                    if (liveAttachedObj != null) {
                        stringResource(FeatureInventoryR.string.outfits_worn_attachment_touch_desc)
                    } else {
                        sceneUnavailableText
                    },
                )
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.TouchInteract,
                    contentDescription = null,
                    tint = if (canActOnLiveAttachment) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription =
                        AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, item.name)
                }
                .testTag("inventory_sheet_touch_item"),
            role = Role.Button,
            onClick = {
                val obj = liveAttachedObj ?: return@SafeListItem
                onDismiss()
                val touched = try {
                    host.session.touchObject(
                        localId = obj.localId,
                        faceIndex = 0,
                        position = Vec3.ZERO,
                        uv = Vec3.ZERO,
                        st = Vec3.ZERO,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (touched) {
                    onOutfitNotice(
                        uiState.sheetCtx.getString(FeatureInventoryR.string.outfits_worn_attachment_touched, LocaleFormatters.isolateBidi(item.name)),
                    )
                } else {
                    onOutfitError(
                        uiState.sheetCtx.getString(
                            FeatureInventoryR.string.outfits_worn_attachment_touch_failed,
                            LocaleFormatters.isolateBidi(item.name),
                        ),
                    )
                }
            },
        )
        SafeListItem(
            enabled = canActOnLiveAttachment,
            headlineContent = { Text(editLabel) },
            supportingContent = {
                Text(
                    if (liveAttachedObj != null) {
                        stringResource(FeatureInventoryR.string.outfits_worn_attachment_edit_desc)
                    } else {
                        sceneUnavailableText
                    },
                )
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.System.Sliders,
                    contentDescription = null,
                    tint = if (canActOnLiveAttachment) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription =
                        AccessibleControlsDefaults.formatEntityActionLabel(editLabel, item.name)
                }
                .testTag("inventory_sheet_edit_item"),
            role = Role.Button,
            onClick = {
                val obj = liveAttachedObj ?: return@SafeListItem
                onDismiss()
                host.requestBuildStudioEdit(obj.localId, BuildStudioTab.OBJECT)
            },
        )
    }
    val detachBlockReason = remember(
        item.id,
        targetId,
        uiState.rlvaEnabled,
        uiState.rlvaRestrictions,
        uiState.wornAttachmentIds,
        uiState.sceneStructuralRevision,
    ) {
        val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
        host.session.queryRlvaDetachBlockReason(
            itemId = item.id,
            targetId = targetId,
            rawPointName = pointName,
        )?.formatLocalized(uiState.sheetCtx)
    }
    if (caps.canUseItemActions || uiState.isAttachedItem) {
        val canDetachAttachment = uiState.canMutateOutfit && detachBlockReason == null
        SafeListItem(
            enabled = canDetachAttachment,
            headlineContent = {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("social_info_detach")),
                    color = if (!canDetachAttachment) {
                        LocalContentColor.current
                    } else if (uiState.isAttachedItem) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (uiState.isAttachedItem) FontWeight.Medium else FontWeight.Normal,
                )
            },
            supportingContent = {
                Text(detachBlockReason ?: stringResource(ViewerResourceBridge.stringResByName("social_info_detach_desc")))
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.RemoveCircle,
                    contentDescription = null,
                    tint = if (!canDetachAttachment) {
                        LocalContentColor.current
                    } else if (uiState.isAttachedItem) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            containerColor = if (uiState.isAttachedItem) {
                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
            } else {
                Color.Transparent
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_detach_item"),
            role = Role.Button,
            onClick = {
                onDismiss()
                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                uiState.routeOutfitOutcome(host.session.detachInventoryItemResult(targetId, pointName)) { "Detached ${item.name}." }
            },
        )
    }
    if (uiState.isAttachedItem) {
        val isTempAttached = liveAttachedObj?.isTemporaryOnRez == true
        if (!isTempAttached) {
            val canDropAttached =
                uiState.isConnected && !uiState.isOutfitSwapBusy && liveAttachedObj != null && detachBlockReason == null && uiState.rlvaAllowsRez
            val isHudAttached = liveAttachedObj?.let {
                app.linkpoint.core.scene.BeaconClassifier.isHudAttachment(host.session.scene, it)
            } ?: (host.session.resolveAttachmentPointId(targetId)?.let(app.linkpoint.core.scene.AttachmentPoint::isHud) == true)
            val dropLabel = stringResource(ViewerResourceBridge.stringResByName("world_hud_action_drop"))
            val sceneUnavailableText = stringResource(FeatureInventoryR.string.outfits_worn_attachment_scene_unavailable)
            val executeDrop = {
                onDismiss()
                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                val res = if (liveAttachedObj != null) {
                    host.session.dropWornObjectResult(liveAttachedObj.localId, pointName)
                } else {
                    host.session.dropInventoryItemResult(targetId, pointName)
                }
                uiState.routeOutfitOutcome(res) {
                    uiState.sheetCtx.getString(
                        ViewerResourceBridge.stringResByName("world_hud_status_drop_requested"),
                        LocaleFormatters.isolateBidi(item.name),
                    )
                }
            }
            SafeListItem(
                enabled = canDropAttached,
                headlineContent = { Text(dropLabel) },
                supportingContent = {
                    Text(
                        when {
                            detachBlockReason != null -> detachBlockReason
                            !uiState.rlvaAllowsRez -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))
                            liveAttachedObj == null -> sceneUnavailableText
                            else -> stringResource(FeatureInventoryR.string.world_action_drop_desc)
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        LinkpointIcons.Nav.ArrowDownward,
                        contentDescription = null,
                        tint = if (canDropAttached) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription =
                            AccessibleControlsDefaults.formatEntityActionLabel(dropLabel, item.name)
                    }
                    .testTag("inventory_sheet_drop_item"),
                role = Role.Button,
                onClick = {
                    if (isHudAttached) {
                        uiState.pendingDropHudConfirm = true
                    } else {
                        executeDrop()
                    }
                },
            )
            if (uiState.pendingDropHudConfirm) {
                DropHudConfirmDialog(
                    hudName = item.name,
                    confirmEnabled = canDropAttached,
                    confirmTestTag = "inventory_sheet_drop_hud_confirm",
                    cancelTestTag = "inventory_sheet_drop_hud_cancel",
                    onConfirm = {
                        uiState.pendingDropHudConfirm = false
                        executeDrop()
                    },
                    onDismiss = { uiState.pendingDropHudConfirm = false },
                )
            }
        }
    }
    if (caps.canUseItemActions && inv.effectiveAssetType(item) == InventoryActionLogic.ASSET_OBJECT) {
        val workingUnpack = uiState.unpackProgress as? UnpackProgressState.Working
        val unpackEnabled = !uiState.unpackRunning && caps.canRez
        SafeListItem(
            enabled = unpackEnabled,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_unpack_box_rez_copy_contents)) },
            supportingContent = {
                Text(
                    if (!uiState.rlvaAllowsRez) {
                        stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))
                    } else {
                        workingUnpack?.stepLabel?.asString()
                            ?: stringResource(FeatureInventoryR.string.social_info_rezzes_box_copies_contents_into)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Inventory.Unarchive, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_unpack_box"),
            role = Role.Button,
            onClick = { onUnpackBox(resolved) },
        )
        val unpackTryOnEnabled = unpackEnabled && uiState.canMutateOutfit && !isCrowdDietActive
        SafeListItem(
            enabled = unpackTryOnEnabled,
            headlineContent = { Text(stringResource(FeatureInventoryR.string.try_on_action_unpack_and_try_on)) },
            supportingContent = {
                Text(
                    when {
                        !uiState.rlvaAllowsRez -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted"))

                        isCrowdDietActive -> stringResource(ViewerResourceBridge.stringResByName("try_on_notice_crowd_diet_active"))

                        else -> workingUnpack?.stepLabel?.asString()
                            ?: stringResource(FeatureInventoryR.string.try_on_action_unpack_and_try_on_desc)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_unpack_and_try_on_box"),
            role = Role.Button,
            onClick = { onUnpackAndTryOnBox(resolved) },
        )
    }
    if (caps.canUseItemActions && inv.isFavoriteWearableItem(item)) {
        val isFavorited = resolved.id in uiState.favoriteWearablesSnapshot.favoriteTargetIds ||
            targetId in uiState.favoriteWearablesSnapshot.favoriteTargetIds
        if (isFavorited || inv.canCreateLinkTo(resolved)) {
            InventoryActionFavoriteWearableRow(
                isFavorited = isFavorited,
                enabled = uiState.isConnected && !mutationBusy,
                onToggleFavorite = { currentlyFavorited ->
                    onToggleWearableFavorite(resolved, currentlyFavorited)
                },
            )
        }
    }
}

@Composable
private fun InventoryActionClothingBodyPartSection(
    item: InventoryItem,
    resolved: InventoryItem,
    targetId: UUID,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    onDismiss: () -> Unit,
    onToggleWearableFavorite: (InventoryItem, Boolean) -> Unit,
) {
    val wornEntry = InventoryActionLogic.findWornWearable(inv, item, uiState.wornWearables)
    val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
    if (uiState.itemEligibility?.isWearEligible == true) {
        SafeListItem(
            enabled = uiState.canMutateOutfit,
            headlineContent = {
                Text(
                    if (wt != null) {
                        stringResource(FeatureInventoryR.string.social_info_wear_replace_slot, stringResource(wt.labelRes()))
                    } else {
                        stringResource(FeatureInventoryR.string.social_info_wear)
                    },
                )
            },
            supportingContent = wt?.let { slot ->
                { Text(stringResource(FeatureInventoryR.string.social_info_updates_wearable_layer_outfit, stringResource(slot.labelRes()))) }
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = if (!uiState.canMutateOutfit) {
                        LocalContentColor.current
                    } else if (wt != null && wt.allowsMultipleLayers) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_wear_item"),
            role = Role.Button,
            onClick = {
                onDismiss()
                val isLibraryItem = inv.isLibraryItem(resolved)
                uiState.routeOutfitOutcome(uiState.itemActionController.wearItem(item, replace = true, isBusy = mutationBusy)) { ok ->
                    formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("world_drop_wearing_item"), item.name)
                }
            },
        )
        if (wt == null || wt.isStackable) {
            SafeListItem(
                enabled = uiState.canMutateOutfit,
                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_layer)) },
                supportingContent = wt?.let { slot ->
                    { Text(stringResource(FeatureInventoryR.string.social_info_wear_on_top_of_layers, stringResource(slot.labelRes()))) }
                },
                leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_add_layer"),
                role = Role.Button,
                onClick = {
                    onDismiss()
                    val isLibraryItem = inv.isLibraryItem(resolved)
                    uiState.routeOutfitOutcome(uiState.itemActionController.wearItem(item, replace = false, isBusy = mutationBusy)) { ok ->
                        formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_added_item"), item.name)
                    }
                },
            )
        }
    }
    if (wornEntry != null) {
        val takeOffFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_takeoff_failed"), LocaleFormatters.isolateBidi(item.name))
        InventoryWornWearableActions(
            itemName = item.name,
            wornEntry = wornEntry,
            isConnected = uiState.isConnected,
            isOutfitSwapBusy = uiState.isOutfitSwapBusy,
            onEdit = {
                onDismiss()
                host.requestWearableEdit(wornEntry.wearableType, wornEntry.itemId)
            },
            onTakeOff = {
                onDismiss()
                uiState.routeOutfitOutcome(host.session.takeOffWearableItemResult(wornEntry.itemId), takeOffFailedMsg) {
                    "Took off ${item.name}."
                }
            },
        )
    }
    if (uiState.caps.canUseItemActions) {
        val isFavorited = resolved.id in uiState.favoriteWearablesSnapshot.favoriteTargetIds ||
            targetId in uiState.favoriteWearablesSnapshot.favoriteTargetIds
        if (isFavorited || inv.canCreateLinkTo(resolved)) {
            InventoryActionFavoriteWearableRow(
                isFavorited = isFavorited,
                enabled = uiState.isConnected && !mutationBusy,
                onToggleFavorite = { currentlyFavorited ->
                    onToggleWearableFavorite(resolved, currentlyFavorited)
                },
            )
        }
    }
}

@Composable
private fun InventoryActionGestureSection(
    resolved: InventoryItem,
    targetId: UUID,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    onDismiss: () -> Unit,
    onEditGesture: (InventoryItem) -> Unit,
    onOutfitNotice: (String) -> Unit,
) {
    if (uiState.caps.canUseItemActions) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_edit_gesture"))) },
            supportingContent = {
                Text(
                    if (inv.isLibraryItem(resolved) || !resolved.canModify) {
                        stringResource(FeatureInventoryR.string.social_info_edit_gesture_readonly_desc)
                    } else {
                        stringResource(FeatureInventoryR.string.social_info_edit_gesture_desc)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_edit_gesture"),
            role = Role.Button,
            onClick = { onEditGesture(resolved) },
        )
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_play_gesture"))) },
            leadingContent = { Icon(LinkpointIcons.Avatar.Animation, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.playGestureItem(resolved) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_activate_gesture)) },
            leadingContent = { Icon(LinkpointIcons.Action.AddCircleOutline, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.activateGesture(resolved) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
    }
    if (uiState.caps.canUseItemActions || uiState.isActiveGesture) {
        SafeListItem(
            headlineContent = {
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_deactivate_gesture),
                    color = if (uiState.isActiveGesture) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (uiState.isActiveGesture) FontWeight.Medium else FontWeight.Normal,
                )
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.RemoveCircle,
                    contentDescription = null,
                    tint = if (uiState.isActiveGesture) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            containerColor = if (uiState.isActiveGesture) {
                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
            } else {
                Color.Transparent
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_deactivate_gesture"),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.deactivateGesture(targetId) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
    }
}

@Composable
private fun InventoryActionSettingsSection(
    resolved: InventoryItem,
    uiState: InventoryActionSheetUiState,
    onApplySettingsLocally: (InventoryItem) -> Unit,
    onApplySettingsToParcelRequest: (InventoryItem) -> Unit,
    onOpenSettingsInEepEditor: (InventoryItem) -> Unit,
    onUseSharedEnvironment: () -> Unit,
) {
    if (!uiState.caps.canUseItemActions) return
    SafeListItem(
        headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_settings_apply_local"))) },
        supportingContent = {
            Text(
                stringResource(
                    if (uiState.envLockedByRlva) {
                        ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva")
                    } else {
                        FeatureInventoryR.string.inventory_settings_apply_local_desc
                    },
                ),
            )
        },
        leadingContent = {
            val stateTokens = rememberThemedControlStateTokens()
            Icon(
                LinkpointIcons.World.EnvironmentSun,
                contentDescription = null,
                tint = if (uiState.envLockedByRlva) {
                    stateTokens.listRowDisabledIconColor
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_apply_local"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onApplySettingsLocally(resolved)
        },
    )
    if (uiState.parcel != null) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_apply_parcel)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_apply_parcel_desc)) },
            leadingContent = { Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_settings_apply_parcel"),
            role = Role.Button,
            onClick = {
                onApplySettingsToParcelRequest(resolved)
            },
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_open_eep)) },
        supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_open_eep_desc)) },
        leadingContent = { Icon(LinkpointIcons.System.Sliders, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_open_eep"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onOpenSettingsInEepEditor(resolved)
        },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_use_shared)) },
        supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_use_shared_desc)) },
        leadingContent = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_use_shared"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onUseSharedEnvironment()
        },
    )
}

@Composable
private fun InventoryActionCommonManagementSection(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    aisThumbnailSupportedOverride: Boolean?,
    otherPaneTarget: InventoryOtherPaneTarget?,
    onShare: (InventoryTarget) -> Unit,
    onFindOriginal: (InventoryItem) -> Unit,
    onFindAllLinks: (InventoryTarget) -> Unit,
    onReplaceLinks: (InventoryItem) -> Unit,
    onCleanupBrokenLinks: () -> Unit,
    onProperties: (InventoryItem) -> Unit,
    onManageTags: ((InventoryTarget) -> Unit)?,
    onChangeThumbnail: ((InventoryTarget) -> Unit)?,
    onCopy: (InventoryItem) -> Unit,
    onCopyToSuitcase: (InventoryItem, UUID) -> Unit,
    onMoveToSuitcase: (InventoryItem, UUID) -> Unit,
    onCreateLink: (InventoryItem) -> Unit,
    onCopyToClipboard: (InventoryItem) -> Unit,
    onPasteIntoFolder: (InventoryFolder) -> Unit,
    onPasteLinkIntoFolder: (InventoryFolder) -> Unit,
    onRestoreFromTrash: (InventoryTarget) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onToggleProtection: (InventoryFolder, Boolean) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onUngroupFolder: (InventoryFolder) -> Unit,
    onMoveToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)?,
    onCopyToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
    onPasteLinkToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
    onEmptyLostAndFoundRequest: () -> Unit,
) {
    val caps = uiState.caps
    // Share action (enabled for transferable items & user folders; disabled with explanation when blocked)
    InventoryActionSheetShareRow(
        inv = inv,
        target = target,
        caps = caps,
        rlvaAllowsShare = uiState.rlvaAllowsShare,
        onShare = onShare,
        activeWornItemIds = uiState.activeWornItemIds,
    )

    InventoryActionSheetLinkItems(
        caps = caps,
        target = target,
        onFindOriginal = onFindOriginal,
        onFindAllLinks = onFindAllLinks,
        onReplaceLinks = onReplaceLinks,
        onCleanupBrokenLinks = onCleanupBrokenLinks,
    )

    if (caps.canViewProperties && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Status.Info, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_properties"),
            role = Role.Button,
            onClick = { onProperties(target.item) },
        )
    }

    if (onManageTags != null) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_tags_and_label)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_tags_and_label_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.Tag, contentDescription = null) },
            enabled = !uiState.inventoryLocked && !mutationBusy,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_manage_tags"),
            role = Role.Button,
            onClick = { onManageTags(target) },
        )
    }

    InventoryChangeThumbnailActionRow(
        host = host,
        inv = inv,
        target = target,
        onChangeThumbnail = onChangeThumbnail,
        aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
        rlvaEnabled = uiState.rlvaEnabled,
        rlvaRestrictions = uiState.rlvaRestrictions,
    )

    if (caps.canCopy && target is InventoryTarget.Item) {
        InventoryCopyToFolderActionRow(
            isLibraryItem = inv.isLibraryItem(target.item),
            onClick = { onCopy(target.item) },
        )
    }

    val suitcaseFolderId = uiState.suitcaseFolderId
    if (
        uiState.isOpenSimGrid &&
        suitcaseFolderId != null &&
        target is InventoryTarget.Item &&
        !inv.isLibraryItem(target.item) &&
        !inv.isItemInSuitcase(target.item) &&
        target.item.hasExportPermission
    ) {
        if (caps.canCopy) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_copy_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.Package, contentDescription = null) },
                modifier = Modifier.testTag("inventory_sheet_copy_to_suitcase"),
                role = Role.Button,
                onClick = { onCopyToSuitcase(target.item, suitcaseFolderId) },
            )
        }
        if (caps.canMove) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_move_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier.testTag("inventory_sheet_move_to_suitcase"),
                role = Role.Button,
                onClick = { onMoveToSuitcase(target.item, suitcaseFolderId) },
            )
        }
    }

    if (caps.canCreateLink && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_create_link)) },
            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
            modifier = Modifier.testTag("inventory_sheet_create_link"),
            role = Role.Button,
            onClick = { onCreateLink(target.item) },
        )
    }

    InventoryClipboardActionSection(
        host = host,
        inv = inv,
        target = target,
        isConnected = uiState.isConnected,
        mutationBusy = mutationBusy,
        onCopyToClipboard = onCopyToClipboard,
        onPasteIntoFolder = onPasteIntoFolder,
        onPasteLinkIntoFolder = onPasteLinkIntoFolder,
    )

    if (caps.canRestoreFromTrash) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_restore_from_trash)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.RestoreTrash, contentDescription = null) },
            modifier = Modifier.testTag("inventory_sheet_restore_from_trash"),
            role = Role.Button,
            onClick = { onRestoreFromTrash(target) },
        )
    }

    if (caps.canCreateSubfolder) {
        val parentForNew = when (target) {
            is InventoryTarget.Folder -> target.folder.id
            is InventoryTarget.Item -> target.item.parentId
        }
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_new_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
            role = Role.Button,
            onClick = { onCreateSubfolder(parentForNew) },
        )
    }

    if (target is InventoryTarget.Folder && caps.canToggleProtection) {
        val protectNext = !caps.isUserProtectedFolder
        SafeListItem(
            headlineContent = {
                Text(
                    stringResource(
                        if (caps.isUserProtectedFolder) {
                            FeatureInventoryR.string.inventory_unprotect_folder
                        } else {
                            FeatureInventoryR.string.inventory_protect_folder
                        },
                    ),
                )
            },
            leadingContent = {
                Icon(
                    imageVector = if (caps.isUserProtectedFolder) {
                        LinkpointIcons.System.Unlocked
                    } else {
                        LinkpointIcons.System.Locked
                    },
                    contentDescription = null,
                )
            },
            modifier = Modifier.testTag("inventory_sheet_toggle_protection"),
            role = Role.Button,
            onClick = {
                onToggleProtection(target.folder, protectNext)
            },
        )
    }

    if (uiState.itemEligibility?.isRenameEligible ?: caps.canRename) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_rename)) },
            leadingContent = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
            role = Role.Button,
            onClick = { onRename(target) },
        )
    }

    if (caps.canMove) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_move_to_folder)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
            role = Role.Button,
            onClick = { onMove(target) },
        )
    }

    if (target is InventoryTarget.Folder && caps.canUngroup) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_ungroup_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_ungroup_folder"),
            enabled = !mutationBusy && uiState.isConnected,
            role = Role.Button,
            onClick = {
                onUngroupFolder(target.folder)
            },
        )
    }

    if (otherPaneTarget != null) {
        val destFolder = otherPaneTarget.folder
        val destLabel = otherPaneTarget.displayLabel.ifBlank {
            destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory")) }
        }
        val destFolderName = destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory")) }
        val crossPaneEligibility = InventoryActionLogic.crossPaneEligibilityFor(
            state = inv,
            target = target,
            destFolderId = destFolder.id,
            capabilities = caps,
        )
        if (crossPaneEligibility.canMove && onMoveToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_move_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_move_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onMoveToOtherPane(target, otherPaneTarget)
                },
            )
        }
        if (crossPaneEligibility.canCopy && target is InventoryTarget.Item && onCopyToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_copy_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_copy_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onCopyToOtherPane(target.item, otherPaneTarget)
                },
            )
        }
        if (crossPaneEligibility.canLink && target is InventoryTarget.Item && onPasteLinkToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_link_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_link_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onPasteLinkToOtherPane(target.item, otherPaneTarget)
                },
            )
        }
    }

    val destructiveCaps = if (uiState.itemEligibility != null && caps.canMoveToTrash && !uiState.itemEligibility.isTrashEligible) {
        caps.copy(canMoveToTrash = false)
    } else {
        caps
    }
    InventoryActionSheetDestructiveActions(
        caps = destructiveCaps,
        target = target,
        onMoveToTrash = onMoveToTrash,
        onDeletePermanentlyRequest = onDeletePermanentlyRequest,
        onEmptyTrashRequest = onEmptyTrashRequest,
        onEmptyLostAndFoundRequest = onEmptyLostAndFoundRequest,
    )
}

private fun formatInventorySheetDetail(
    ctx: android.content.Context,
    detail: String?,
    isLibraryItem: Boolean,
    @androidx.annotation.StringRes fallbackRes: Int,
    itemName: String,
): String = detail?.takeIf { isLibraryItem && it.isNotBlank() } ?: ctx.getString(fallbackRes, itemName)
