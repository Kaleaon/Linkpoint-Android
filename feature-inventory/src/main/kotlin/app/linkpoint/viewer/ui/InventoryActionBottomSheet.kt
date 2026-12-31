package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.net.GridPlatform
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
import kotlinx.coroutines.CancellationException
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
    onChangeThumbnail: ((InventoryTarget) -> Unit)? = null,
    onManageTags: ((InventoryTarget) -> Unit)? = null,
    aisThumbnailSupportedOverride: Boolean? = null,
    mutationBusy: Boolean = false,
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    onMoveToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)? = null,
    onCopyToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
    onPasteLinkToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)? = null,
) {
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val isOpenSimGrid = gridCapabilityProfile.platform == GridPlatform.OPENSIM ||
        gridCapabilityProfile.platform == GridPlatform.LOCAL
    val suitcaseFolderId = remember(inv, isOpenSimGrid) {
        if (isOpenSimGrid) inv.suitcaseFolderId() else null
    }
    val sceneStructuralRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val favoriteWearablesSnapshot by host.session.favoriteWearablesSnapshot.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val unpackRunning = unpackProgress is UnpackProgressState.Working
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitSwapBusy = InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy, activeOutfitOperationFolderId)
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitSwapBusy)
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val sessionCapabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val hasUpdateMaterialCap = remember(sessionCapabilities) {
        InventoryActionLogic.hasUpdateMaterialCapability(sessionCapabilities)
    }
    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canRez()
    }
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
    }
    val rlvaAllowsViewTexture = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewTexture()
    }
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewNote()
    }
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewScript()
    }
    val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
        inv.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }
    val itemActionController = rememberInventoryItemActionController(host)
    val itemEligibility = remember(
        inv,
        target,
        isConnected,
        mutationBusy,
        isOutfitSwapBusy,
        inventoryLocked,
        rlvaAllowsRez,
        rlvaAllowsShare,
        rlvaAllowsViewNote,
        rlvaAllowsViewScript,
        activeWornItemIds,
        isOpenSimGrid,
        host.session.allowNoCopyRezRestoreToWorld,
    ) {
        (target as? InventoryTarget.Item)?.let { itemTarget ->
            InventoryItemActionController.evaluate(
                state = inv,
                item = itemTarget.item,
                isConnected = isConnected,
                isBusy = mutationBusy,
                isOutfitMutationBusy = isOutfitSwapBusy,
                isInventoryLockedByRlva = inventoryLocked,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsShare = rlvaAllowsShare,
                rlvaAllowsViewNote = rlvaAllowsViewNote,
                rlvaAllowsViewScript = rlvaAllowsViewScript,
                activeWornItemIds = activeWornItemIds,
                isSecondLifeGrid = !isOpenSimGrid,
                allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
            )
        }
    }
    val caps = remember(inv, target, itemEligibility, rlvaAllowsRez, rlvaAllowsShare, activeWornItemIds, isOpenSimGrid, host.session.allowNoCopyRezRestoreToWorld) {
        itemEligibility?.capabilities ?: InventoryActionLogic.capabilitiesFor(
            state = inv,
            target = target,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
            isSecondLifeGrid = !isOpenSimGrid,
            allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
        )
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val wornHeaderEntry = (target as? InventoryTarget.Item)?.let { t ->
        val targetId = inv.linkTargetId(t.item)
        wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == t.item.id || it.itemId == targetId }
    }
    val isAttachedItem = (target as? InventoryTarget.Item)?.let { t ->
        InventoryActionLogic.isItemAttached(t.item, inv, wornAttachmentIds)
    } ?: false
    val isActiveGesture = (target as? InventoryTarget.Item)?.let { t ->
        val targetId = inv.linkTargetId(t.item)
        inv.effectiveAssetType(t.item) == InventoryActionLogic.ASSET_GESTURE &&
            activeGestures.any { it.itemId == t.item.id || it.itemId == targetId }
    } ?: false
    val headerIcon = when (target) {
        is InventoryTarget.Folder -> LinkpointIcons.Inventory.Folder

        is InventoryTarget.Item -> when (inv.effectiveAssetType(target.item)) {
            InventoryActionLogic.ASSET_TEXTURE -> LinkpointIcons.Inventory.Texture

            InventoryActionLogic.ASSET_LANDMARK -> LinkpointIcons.World.LocationPlace

            InventoryActionLogic.ASSET_NOTECARD -> LinkpointIcons.Inventory.Notecard

            InventoryActionLogic.ASSET_SCRIPT -> LinkpointIcons.Inventory.LslScript

            InventoryActionLogic.ASSET_SOUND -> LinkpointIcons.Media.VolumeOn

            InventoryActionLogic.ASSET_ANIMATION,
            InventoryActionLogic.ASSET_GESTURE,
            -> LinkpointIcons.Avatar.Animation

            InventoryActionLogic.ASSET_CLOTHING,
            InventoryActionLogic.ASSET_BODY_PART,
            InventoryActionLogic.ASSET_OBJECT,
            InventoryActionLogic.ASSET_MESH,
            -> LinkpointIcons.Avatar.Outfit

            InventoryActionLogic.ASSET_SETTINGS -> LinkpointIcons.World.EnvironmentSun

            InventoryActionLogic.ASSET_MATERIAL -> LinkpointIcons.Layout.Layers

            else -> LinkpointIcons.Inventory.Object
        }
    }

    val sheetCtx = LocalContext.current
    var pendingDropHudConfirm by remember(target) { mutableStateOf(false) }
    fun routeOutfitOutcome(
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ) = InventoryActionLogic.dispatchOutfitActionOutcome(
        InventoryActionLogic.formatOutfitActionOutcome(sheetCtx, result, fallbackErrorMessage, successMessage),
        onOutfitNotice,
        onOutfitError,
    )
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
                caps = caps,
                headerIcon = headerIcon,
                isHighlighted = wornHeaderEntry != null || isAttachedItem || isActiveGesture,
                wornWearableType = wornHeaderEntry?.wearableType,
                onDismiss = onDismiss,
                showTitleAndClose = false,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(),
            ) {
                // Folder shopping & authoring actions
                if (target is InventoryTarget.Folder) {
                    val canWearFolder = InventoryActionLogic.canWearFolder(inv, target.folder)
                    if (canWearFolder) {
                        SafeListItem(
                            enabled = canMutateOutfit,
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_wear_add_outfit_items)) },
                            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_attach_wear_clothing_body_parts)) },
                            leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_wear_folder"),
                            role = Role.Button,
                            onClick = { onWearFolderOutfit(target.folder, true) },
                        )
                        SafeListItem(
                            enabled = canMutateOutfit,
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_to_outfit)) },
                            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_to_outfit_desc)) },
                            leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_add_folder"),
                            role = Role.Button,
                            onClick = { onWearFolderOutfit(target.folder, false) },
                        )
                        SafeListItem(
                            enabled = canMutateOutfit,
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.try_on_action_try_on_folder)) },
                            supportingContent = { Text(stringResource(FeatureInventoryR.string.try_on_action_try_on_folder_desc)) },
                            leadingContent = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_try_on_folder"),
                            role = Role.Button,
                            onClick = { onTryOnFolderOutfit(target.folder) },
                        )
                        val removeFolderLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_remove_from_current_outfit", "Remove from Current Outfit"))
                        SafeListItem(
                            enabled = canMutateOutfit,
                            headlineContent = { Text(removeFolderLabel) },
                            supportingContent = { Text(stringResource(FeatureInventoryR.string.social_info_remove_from_current_outfit_desc)) },
                            leadingContent = { Icon(LinkpointIcons.Action.RemoveCircle, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                        removeFolderLabel,
                                        target.folder.name,
                                    )
                                }
                                .testTag("inventory_sheet_remove_folder"),
                            role = Role.Button,
                            onClick = { onRemoveFolderOutfit(target.folder) },
                        )
                    }
                    if (caps.canCreateSubfolder) {
                        InventoryActionFolderCreateRows(
                            folderId = target.folder.id,
                            onNewNotecard = onNewNotecard,
                            onNewScript = onNewScript,
                            onNewGesture = onNewGesture,
                            canCreateMaterial = hasUpdateMaterialCap,
                            onNewMaterial = onNewMaterial,
                            onNewClothes = onNewClothes,
                            onNewBodyParts = onNewBodyParts,
                            onNewSettings = onNewSettings,
                        )
                    }
                }

                // Primary / type-specific item actions
                if (target is InventoryTarget.Item) {
                    val item = target.item
                    val resolved = inv.resolveItem(item)
                    val targetId = inv.linkTargetId(item)
                    when (inv.effectiveAssetType(item)) {
                        InventoryActionLogic.ASSET_TEXTURE -> {
                            SafeListItem(
                                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_preview_texture)) },
                                supportingContent = if (!rlvaAllowsViewTexture) {
                                    { Text(stringResource(ViewerResourceBridge.stringResByName("world_rlva_texture_view_locked_message", "Texture previews are currently restricted by an active RLVa session."))) }
                                } else {
                                    null
                                },
                                leadingContent = { Icon(LinkpointIcons.Inventory.Texture, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(rlvaAllowsViewTexture)
                                    .testTag("inventory_sheet_preview_texture"),
                                enabled = rlvaAllowsViewTexture,
                                role = Role.Button,
                                onClick = {
                                    if (rlvaAllowsViewTexture) {
                                        onPreviewTexture(resolved)
                                    }
                                },
                            )
                        }

                        InventoryActionLogic.ASSET_LANDMARK -> {
                            InventoryActionLandmarkRows(
                                item = resolved,
                                inv = inv,
                                favoriteLandmarks = favoriteLandmarks,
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
                                supportingContent = if (!rlvaAllowsViewNote) {
                                    { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."))) }
                                } else {
                                    null
                                },
                                leadingContent = { Icon(LinkpointIcons.Inventory.Notecard, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(rlvaAllowsViewNote)
                                    .testTag("inventory_sheet_read_notecard"),
                                enabled = rlvaAllowsViewNote,
                                role = Role.Button,
                                onClick = { onPrimaryReadNotecard(item) },
                            )
                            if (caps.canUseItemActions && InventoryActionLogic.canEditInventoryItem(inv, item)) {
                                SafeListItem(
                                    headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_edit_notecard)) },
                                    supportingContent = if (!rlvaAllowsViewNote) {
                                        { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."))) }
                                    } else {
                                        null
                                    },
                                    leadingContent = { Icon(LinkpointIcons.Action.RenameAnnotate, contentDescription = null) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                        .themedEnabledState(rlvaAllowsViewNote)
                                        .testTag("inventory_sheet_edit_notecard"),
                                    enabled = rlvaAllowsViewNote,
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
                                                ViewerResourceBridge.stringResByName("inventory_sheet_view_script", "View Script")
                                            } else {
                                                ViewerResourceBridge.stringResByName("inventory_sheet_edit_script", "Edit Script")
                                            },
                                        ),
                                    )
                                },
                                supportingContent = if (!rlvaAllowsViewScript) {
                                    { Text(stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions."))) }
                                } else {
                                    null
                                },
                                leadingContent = { Icon(LinkpointIcons.Action.CodeScript, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(rlvaAllowsViewScript)
                                    .testTag(
                                        if (isReadOnlyScript) {
                                            "inventory_sheet_view_script"
                                        } else {
                                            "inventory_sheet_edit_script"
                                        },
                                    ),
                                enabled = rlvaAllowsViewScript,
                                role = Role.Button,
                                onClick = { onOpenScript(item) },
                            )
                        }

                        InventoryActionLogic.ASSET_MATERIAL -> {
                            val isReadOnlyMaterial = !caps.canUseItemActions ||
                                !hasUpdateMaterialCap ||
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
                            if (caps.canUseItemActions) {
                                val attachFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_attach_failed", "Could not attach %1\$s. Please try again."), LocaleFormatters.isolateBidi(item.name))
                                val rezEnabled = itemEligibility?.isRezEligible == true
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
                                            if (!rlvaAllowsRez) {
                                                stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted", "Rezzing objects is blocked by RLVa restrictions."))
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
                                                if (!rlvaAllowsRez) {
                                                    stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted", "Rezzing objects is blocked by RLVa restrictions."))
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
                                    rlvaEnabled,
                                    rlvaRestrictions,
                                    wornAttachmentIds,
                                    sceneStructuralRevision,
                                ) {
                                    host.session.queryRlvaAttachInventoryItemBlockReason(
                                        item = item,
                                        attachmentPt = 0,
                                        add = true,
                                    )?.formatLocalized(sheetCtx)
                                }
                                val canAddAttachment = canMutateOutfit && addBlockReason == null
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
                                            tint = if (!canMutateOutfit) LocalContentColor.current else MaterialTheme.colorScheme.primary,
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
                                            routeOutfitOutcome(res, attachFailedMsg) { ok ->
                                                formatInventorySheetDetail(sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_added_item", "Added %1\$s."), item.name)
                                            }
                                        }
                                    },
                                )
                                val wearBlockReason = remember(
                                    item,
                                    rlvaEnabled,
                                    rlvaRestrictions,
                                    wornAttachmentIds,
                                    sceneStructuralRevision,
                                ) {
                                    host.session.queryRlvaAttachInventoryItemBlockReason(
                                        item = item,
                                        attachmentPt = 0,
                                        add = false,
                                    )?.formatLocalized(sheetCtx)
                                }
                                val canWearAttachment = canMutateOutfit && wearBlockReason == null
                                SafeListItem(
                                    enabled = canWearAttachment,
                                    headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_wear_replace", "Wear (Replace)"))) },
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
                                            routeOutfitOutcome(res, attachFailedMsg) { ok ->
                                                formatInventorySheetDetail(sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_attached_item", "Attached %1\$s."), item.name)
                                            }
                                        }
                                    },
                                )
                                // Attach-to stays enabled for a worn item even
                                // when RLVa detach is locked: same-point
                                // re-attach is allowed by the gate, and the
                                // picker gates each destination individually.
                                val canAttachTo = canMutateOutfit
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
                            val liveAttachedObj = if (isAttachedItem) {
                                remember(targetId, item.id, host.session.selfId, sceneStructuralRevision) {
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
                            if (isAttachedItem) {
                                val canActOnLiveAttachment = isConnected && !isOutfitSwapBusy && liveAttachedObj != null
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
                                                sheetCtx.getString(FeatureInventoryR.string.outfits_worn_attachment_touched, LocaleFormatters.isolateBidi(item.name)),
                                            )
                                        } else {
                                            onOutfitError(
                                                sheetCtx.getString(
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
                                rlvaEnabled,
                                rlvaRestrictions,
                                wornAttachmentIds,
                                sceneStructuralRevision,
                            ) {
                                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                host.session.queryRlvaDetachBlockReason(
                                    itemId = item.id,
                                    targetId = targetId,
                                    rawPointName = pointName,
                                )?.formatLocalized(sheetCtx)
                            }
                            if (caps.canUseItemActions || isAttachedItem) {
                                val canDetachAttachment = canMutateOutfit && detachBlockReason == null
                                SafeListItem(
                                    enabled = canDetachAttachment,
                                    headlineContent = {
                                        Text(
                                            text = stringResource(ViewerResourceBridge.stringResByName("social_info_detach", "Detach")),
                                            color = if (!canDetachAttachment) {
                                                LocalContentColor.current
                                            } else if (isAttachedItem) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            fontWeight = if (isAttachedItem) FontWeight.Medium else FontWeight.Normal,
                                        )
                                    },
                                    supportingContent = {
                                        Text(detachBlockReason ?: stringResource(ViewerResourceBridge.stringResByName("social_info_detach_desc", "Detach from avatar back into inventory")))
                                    },
                                    leadingContent = {
                                        Icon(
                                            LinkpointIcons.Action.RemoveCircle,
                                            contentDescription = null,
                                            tint = if (!canDetachAttachment) {
                                                LocalContentColor.current
                                            } else if (isAttachedItem) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    },
                                    containerColor = if (isAttachedItem) {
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
                                        routeOutfitOutcome(host.session.detachInventoryItemResult(targetId, pointName)) { "Detached ${item.name}." }
                                    },
                                )
                            }
                            if (isAttachedItem) {
                                val isTempAttached = liveAttachedObj?.isTemporaryOnRez == true
                                if (!isTempAttached) {
                                    val canDropAttached =
                                        isConnected && !isOutfitSwapBusy && liveAttachedObj != null && detachBlockReason == null && rlvaAllowsRez
                                    val isHudAttached = liveAttachedObj?.let {
                                        app.linkpoint.core.scene.BeaconClassifier.isHudAttachment(host.session.scene, it)
                                    } ?: (host.session.resolveAttachmentPointId(targetId)?.let(app.linkpoint.core.scene.AttachmentPoint::isHud) == true)
                                    val dropLabel = stringResource(ViewerResourceBridge.stringResByName("world_hud_action_drop", "Drop"))
                                    val sceneUnavailableText = stringResource(FeatureInventoryR.string.outfits_worn_attachment_scene_unavailable)
                                    val executeDrop = {
                                        onDismiss()
                                        val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                        val res = if (liveAttachedObj != null) {
                                            host.session.dropWornObjectResult(liveAttachedObj.localId, pointName)
                                        } else {
                                            host.session.dropInventoryItemResult(targetId, pointName)
                                        }
                                        routeOutfitOutcome(res) {
                                            sheetCtx.getString(
                                                ViewerResourceBridge.stringResByName("world_hud_status_drop_requested", "Drop requested for %1\$s."),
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
                                                    !rlvaAllowsRez -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted", "Rezzing objects is blocked by RLVa restrictions."))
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
                                                pendingDropHudConfirm = true
                                            } else {
                                                executeDrop()
                                            }
                                        },
                                    )
                                    if (pendingDropHudConfirm) {
                                        DropHudConfirmDialog(
                                            hudName = item.name,
                                            confirmEnabled = canDropAttached,
                                            confirmTestTag = "inventory_sheet_drop_hud_confirm",
                                            cancelTestTag = "inventory_sheet_drop_hud_cancel",
                                            onConfirm = {
                                                pendingDropHudConfirm = false
                                                executeDrop()
                                            },
                                            onDismiss = { pendingDropHudConfirm = false },
                                        )
                                    }
                                }
                            }
                            if (caps.canUseItemActions && inv.effectiveAssetType(item) == InventoryActionLogic.ASSET_OBJECT) {
                                val workingUnpack = unpackProgress as? UnpackProgressState.Working
                                val unpackEnabled = !unpackRunning && caps.canRez
                                SafeListItem(
                                    enabled = unpackEnabled,
                                    headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_unpack_box_rez_copy_contents)) },
                                    supportingContent = {
                                        Text(
                                            if (!rlvaAllowsRez) {
                                                stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted", "Rezzing objects is blocked by RLVa restrictions."))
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
                                val unpackTryOnEnabled = unpackEnabled && canMutateOutfit
                                SafeListItem(
                                    enabled = unpackTryOnEnabled,
                                    headlineContent = { Text(stringResource(FeatureInventoryR.string.try_on_action_unpack_and_try_on)) },
                                    supportingContent = {
                                        Text(
                                            if (!rlvaAllowsRez) {
                                                stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_rez_restricted", "Rezzing objects is blocked by RLVa restrictions."))
                                            } else {
                                                workingUnpack?.stepLabel?.asString()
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
                                val isFavorited = resolved.id in favoriteWearablesSnapshot.favoriteTargetIds ||
                                    targetId in favoriteWearablesSnapshot.favoriteTargetIds
                                if (isFavorited || inv.canCreateLinkTo(resolved)) {
                                    InventoryActionFavoriteWearableRow(
                                        isFavorited = isFavorited,
                                        enabled = isConnected && !mutationBusy,
                                        onToggleFavorite = { currentlyFavorited ->
                                            onToggleWearableFavorite(resolved, currentlyFavorited)
                                        },
                                    )
                                }
                            }
                        }

                        InventoryActionLogic.ASSET_CLOTHING,
                        InventoryActionLogic.ASSET_BODY_PART,
                        -> {
                            val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                            val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
                            if (itemEligibility?.isWearEligible == true) {
                                SafeListItem(
                                    enabled = canMutateOutfit,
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
                                            tint = if (!canMutateOutfit) {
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
                                        routeOutfitOutcome(itemActionController.wearItem(item, replace = true, isBusy = mutationBusy)) { ok ->
                                            formatInventorySheetDetail(sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("world_drop_wearing_item", "Wearing %1\$s."), item.name)
                                        }
                                    },
                                )
                                if (wt == null || wt.isStackable) {
                                    SafeListItem(
                                        enabled = canMutateOutfit,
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
                                            routeOutfitOutcome(itemActionController.wearItem(item, replace = false, isBusy = mutationBusy)) { ok ->
                                                formatInventorySheetDetail(sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_added_item", "Added %1\$s."), item.name)
                                            }
                                        },
                                    )
                                }
                            }
                            if (wornEntry != null) {
                                val takeOffFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_takeoff_failed", "Could not take off %1\$s. Please try again."), LocaleFormatters.isolateBidi(item.name))
                                InventoryWornWearableActions(
                                    itemName = item.name,
                                    wornEntry = wornEntry,
                                    isConnected = isConnected,
                                    isOutfitSwapBusy = isOutfitSwapBusy,
                                    onEdit = {
                                        onDismiss()
                                        host.requestWearableEdit(wornEntry.wearableType, wornEntry.itemId)
                                    },
                                    onTakeOff = {
                                        onDismiss()
                                        routeOutfitOutcome(host.session.takeOffWearableItemResult(wornEntry.itemId), takeOffFailedMsg) {
                                            "Took off ${item.name}."
                                        }
                                    },
                                )
                            }
                            if (caps.canUseItemActions) {
                                val isFavorited = resolved.id in favoriteWearablesSnapshot.favoriteTargetIds ||
                                    targetId in favoriteWearablesSnapshot.favoriteTargetIds
                                if (isFavorited || inv.canCreateLinkTo(resolved)) {
                                    InventoryActionFavoriteWearableRow(
                                        isFavorited = isFavorited,
                                        enabled = isConnected && !mutationBusy,
                                        onToggleFavorite = { currentlyFavorited ->
                                            onToggleWearableFavorite(resolved, currentlyFavorited)
                                        },
                                    )
                                }
                            }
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
                                    isConnected = isConnected,
                                    isOutfitSwapBusy = isOutfitSwapBusy,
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
                            if (caps.canUseItemActions) {
                                SafeListItem(
                                    headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_edit_gesture", "Edit Gesture"))) },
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
                                    headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_play_gesture", "Play Gesture"))) },
                                    leadingContent = { Icon(LinkpointIcons.Avatar.Animation, contentDescription = null) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    role = Role.Button,
                                    onClick = {
                                        onDismiss()
                                        runCatching { host.session.playGestureItem(resolved) }
                                            .onFailure { onOutfitNotice(it.toUserFacingError(sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline", "Unable to reach the server. Check your internet connection and try again."))) }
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
                                            .onFailure { onOutfitNotice(it.toUserFacingError(sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline", "Unable to reach the server. Check your internet connection and try again."))) }
                                    },
                                )
                            }
                            if (caps.canUseItemActions || isActiveGesture) {
                                SafeListItem(
                                    headlineContent = {
                                        Text(
                                            text = stringResource(FeatureInventoryR.string.social_info_deactivate_gesture),
                                            color = if (isActiveGesture) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            fontWeight = if (isActiveGesture) FontWeight.Medium else FontWeight.Normal,
                                        )
                                    },
                                    leadingContent = {
                                        Icon(
                                            LinkpointIcons.Action.RemoveCircle,
                                            contentDescription = null,
                                            tint = if (isActiveGesture) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    },
                                    containerColor = if (isActiveGesture) {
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
                                            .onFailure { onOutfitNotice(it.toUserFacingError(sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline", "Unable to reach the server. Check your internet connection and try again."))) }
                                    },
                                )
                            }
                        }

                        InventoryActionLogic.ASSET_SETTINGS -> {
                            if (caps.canUseItemActions) {
                                SafeListItem(
                                    headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_settings_apply_local", "Apply Only to Myself"))) },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                if (envLockedByRlva) {
                                                    ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva", "Sky & environment edits locked by RLVa (@setenv=n)")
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
                                            tint = if (envLockedByRlva) {
                                                stateTokens.listRowDisabledIconColor
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                        )
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                        .testTag("inventory_sheet_settings_apply_local"),
                                    enabled = !envLockedByRlva,
                                    role = Role.Button,
                                    onClick = {
                                        onApplySettingsLocally(resolved)
                                    },
                                )
                                if (parcel != null) {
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
                                    enabled = !envLockedByRlva,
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
                                    enabled = !envLockedByRlva,
                                    role = Role.Button,
                                    onClick = {
                                        onUseSharedEnvironment()
                                    },
                                )
                            }
                        }
                    }

                    ThemedHorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }

                // Share action (enabled for transferable items & user folders; disabled with explanation when blocked)
                InventoryActionSheetShareRow(
                    inv = inv,
                    target = target,
                    caps = caps,
                    rlvaAllowsShare = rlvaAllowsShare,
                    onShare = onShare,
                    activeWornItemIds = activeWornItemIds,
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
                        enabled = !inventoryLocked && !mutationBusy,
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
                )

                if (caps.canCopy && target is InventoryTarget.Item) {
                    InventoryCopyToFolderActionRow(
                        isLibraryItem = inv.isLibraryItem(target.item),
                        onClick = { onCopy(target.item) },
                    )
                }

                if (
                    isOpenSimGrid &&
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
                    isConnected = isConnected,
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
                        headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_new_folder", "New Folder"))) },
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

                if (itemEligibility?.isRenameEligible ?: caps.canRename) {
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
                        headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_ungroup_folder", "Ungroup Folder"))) },
                        leadingContent = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_sheet_ungroup_folder"),
                        enabled = !mutationBusy && isConnected,
                        role = Role.Button,
                        onClick = {
                            onUngroupFolder(target.folder)
                        },
                    )
                }

                if (otherPaneTarget != null) {
                    val destFolder = otherPaneTarget.folder
                    val destLabel = otherPaneTarget.displayLabel.ifBlank {
                        destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory", "My Inventory")) }
                    }
                    val destFolderName = destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory", "My Inventory")) }
                    val crossPaneEligibility = InventoryActionLogic.crossPaneEligibilityFor(
                        state = inv,
                        target = target,
                        destFolderId = destFolder.id,
                        capabilities = caps,
                    )
                    if (crossPaneEligibility.canMove && onMoveToOtherPane != null) {
                        SafeListItem(
                            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_move_to_pane", "Move to %1\$s"), destLabel)) },
                            supportingContent = { Text(destFolderName) },
                            leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_move_to_other_pane"),
                            enabled = !mutationBusy && isConnected,
                            role = Role.Button,
                            onClick = {
                                onMoveToOtherPane(target, otherPaneTarget)
                            },
                        )
                    }
                    if (crossPaneEligibility.canCopy && target is InventoryTarget.Item && onCopyToOtherPane != null) {
                        SafeListItem(
                            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_copy_to_pane", "Copy to %1\$s"), destLabel)) },
                            supportingContent = { Text(destFolderName) },
                            leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_copy_to_other_pane"),
                            enabled = !mutationBusy && isConnected,
                            role = Role.Button,
                            onClick = {
                                onCopyToOtherPane(target.item, otherPaneTarget)
                            },
                        )
                    }
                    if (crossPaneEligibility.canLink && target is InventoryTarget.Item && onPasteLinkToOtherPane != null) {
                        SafeListItem(
                            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_link_to_pane", "Link in %1\$s"), destLabel)) },
                            supportingContent = { Text(destFolderName) },
                            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_sheet_link_to_other_pane"),
                            enabled = !mutationBusy && isConnected,
                            role = Role.Button,
                            onClick = {
                                onPasteLinkToOtherPane(target.item, otherPaneTarget)
                            },
                        )
                    }
                }

                val destructiveCaps = if (itemEligibility != null && caps.canMoveToTrash && !itemEligibility.isTrashEligible) {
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
        }
    }
}

private fun formatInventorySheetDetail(
    ctx: android.content.Context,
    detail: String?,
    isLibraryItem: Boolean,
    @androidx.annotation.StringRes fallbackRes: Int,
    itemName: String,
): String = detail?.takeIf { isLibraryItem && it.isNotBlank() } ?: ctx.getString(fallbackRes, itemName)
