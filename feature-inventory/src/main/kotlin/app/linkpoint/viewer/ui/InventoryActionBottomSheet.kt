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
    onCopyToMarketplace: (InventoryItem, UUID) -> Unit = { _, _ -> },
    onMoveToMarketplace: (InventoryItem, UUID) -> Unit = { _, _ -> },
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

            InventoryMutationGateNotice(
                gateState = uiState.mutationGate,
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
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
                        modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.microSpacing),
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
                    onCopyToMarketplace = onCopyToMarketplace,
                    onMoveToMarketplace = onMoveToMarketplace,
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

internal fun formatInventorySheetDetail(
    ctx: android.content.Context,
    detail: String?,
    isLibraryItem: Boolean,
    @androidx.annotation.StringRes fallbackRes: Int,
    itemName: String,
): String = detail?.takeIf { isLibraryItem && it.isNotBlank() } ?: ctx.getString(fallbackRes, itemName)
