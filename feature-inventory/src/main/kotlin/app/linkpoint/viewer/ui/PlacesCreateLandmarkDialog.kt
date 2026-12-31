package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun PlacesCreateLandmarkDialog(
    host: ViewerHost,
    landmarkTree: LandmarkFolderTree,
    isConnected: Boolean,
    createNameInput: String,
    onCreateNameChange: (String) -> Unit,
    createDescInput: String,
    onCreateDescChange: (String) -> Unit,
    createPinToFavorites: Boolean,
    onCreatePinChange: (Boolean) -> Unit,
    createTargetFolderId: UUID?,
    onCreateTargetFolderChange: (UUID) -> Unit,
    disconnectedMsg: String,
    createdMsg: String,
    createdPinnedMsg: String,
    createFailedMsg: String,
    onDismiss: () -> Unit,
    onFolderExpanded: (UUID) -> Unit,
    onStatus: (isError: Boolean, message: String) -> Unit,
    dialogTag: String = "places_create_landmark_dialog",
    nameInputTag: String = "places_create_landmark_name_input",
    descriptionInputTag: String = "places_create_landmark_description_input",
    folderSelectorTag: String = "places_create_landmark_folder_selector",
    folderOptionTagPrefix: String = "places_create_landmark_folder_option_",
    pinSwitchTag: String = "places_create_landmark_pin_switch",
    saveButtonTag: String = "places_create_landmark_save_button",
    cancelButtonTag: String = "places_create_landmark_cancel_button",
) {
    val destinationFolders = landmarkTree.destinationFolders
    val effectiveFolderId = createTargetFolderId
        ?.takeIf { id -> destinationFolders.any { it.folderId == id } }
        ?: landmarkTree.rootFolderId
        ?: destinationFolders.firstOrNull()?.folderId
    var folderMenuExpanded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isConnected) {
        if (isConnected) {
            errorMessage = null
        }
    }
    val selectedFolderLabel = destinationFolders.firstOrNull { it.folderId == effectiveFolderId }?.path
        ?: stringResource(ViewerResourceBridge.stringResByName("world_places_tab_landmarks", "Landmarks"))

    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_dialog_title", "Save Landmark")),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(dialogTag),
        confirmButton = {
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val pinned = createPinToFavorites
                    val cleanName = PlacesUiLogic.sanitizeLandmarkName(createNameInput).ifEmpty { null }
                    val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(createDescInput).ifEmpty { null }
                    errorMessage = null
                    var createdId: UUID? = null
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> errorMessage = msg },
                        ) {
                            createdId = host.session.createLandmarkHere(
                                customName = cleanName,
                                customDescription = cleanDesc,
                                addToFavorites = pinned,
                                targetFolderId = effectiveFolderId,
                            )
                        }
                    ) {
                        onDismiss()
                        if (createdId == null) {
                            onStatus(true, createFailedMsg)
                        } else {
                            if (effectiveFolderId != null && effectiveFolderId != landmarkTree.rootFolderId) {
                                onFolderExpanded(effectiveFolderId)
                            }
                            onStatus(false, if (pinned) createdPinnedMsg else createdMsg)
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(saveButtonTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_save", "Save")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(cancelButtonTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        errorMessage?.let { message ->
            ThemedInlineStatusBanner(
                message = message,
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier.testTag("places_create_landmark_error_banner"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }
        ThemedTextField(
            value = createNameInput,
            onValueChange = {
                errorMessage = null
                onCreateNameChange(it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH))
            },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_name_label", "Landmark name"))) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag(nameInputTag),
        )
        Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        ThemedTextField(
            value = createDescInput,
            onValueChange = {
                errorMessage = null
                onCreateDescChange(it.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH))
            },
            label = { Text(stringResource(FeatureInventoryR.string.world_places_landmark_description_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag(descriptionInputTag),
        )
        if (destinationFolders.isNotEmpty()) {
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
            LandmarkDestinationFolderPicker(
                label = stringResource(FeatureInventoryR.string.world_places_destination_folder_label),
                selectedPath = selectedFolderLabel,
                folders = destinationFolders,
                expanded = folderMenuExpanded,
                onExpandedChange = { folderMenuExpanded = it },
                onSelect = { folder ->
                    errorMessage = null
                    onCreateTargetFolderChange(folder.folderId)
                    folderMenuExpanded = false
                },
                selectorTag = folderSelectorTag,
                optionTagPrefix = folderOptionTagPrefix,
            )
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        ThemedSwitchRow(
            title = stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_pin_to_favorites", "Pin to Favorites")),
            checked = createPinToFavorites,
            onCheckedChange = { checked ->
                errorMessage = null
                onCreatePinChange(checked)
            },
            modifier = Modifier.testTag(pinSwitchTag),
        )
    }
}
