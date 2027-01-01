package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun InventoryActionFolderSection(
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
            actionsEnabled = uiState.mutationGate.canMutate,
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
