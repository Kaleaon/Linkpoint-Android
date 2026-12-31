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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun PlacesCreateFolderDialog(
    host: ViewerHost,
    landmarkTree: LandmarkFolderTree,
    isConnected: Boolean,
    newFolderNameInput: String,
    onNewFolderNameChange: (String) -> Unit,
    newFolderParentId: UUID?,
    onNewFolderParentChange: (UUID) -> Unit,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onFolderExpanded: (UUID) -> Unit,
    onStatus: (isError: Boolean, message: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val destinationFolders = landmarkTree.destinationFolders
    val effectiveParentId = newFolderParentId
        ?.takeIf { id -> destinationFolders.any { it.folderId == id } }
        ?: landmarkTree.rootFolderId
    var parentMenuExpanded by remember { mutableStateOf(false) }
    var isCreating by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isConnected) {
        if (isConnected) {
            errorMessage = null
        }
    }
    val selectedParentLabel = destinationFolders.firstOrNull { it.folderId == effectiveParentId }?.path
        ?: stringResource(ViewerResourceBridge.stringResByName("world_places_tab_landmarks", "Landmarks"))
    val cleanFolderName = PlacesUiLogic.sanitizeLandmarkName(newFolderNameInput)
    val folderCreatedTemplate = stringResource(FeatureInventoryR.string.world_places_folder_created, cleanFolderName)
    val folderCreateFailedFallback = stringResource(ViewerResourceBridge.stringResByName("core_notice_inv_create_folder_failed", "Could not create inventory folder."))

    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.world_places_create_folder_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("places_create_folder_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = !isCreating && isConnected && effectiveParentId != null && cleanFolderName.isNotEmpty(),
                onClick = {
                    val parentId = effectiveParentId ?: return@ThemedButton
                    if (isCreating) return@ThemedButton
                    errorMessage = null
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> errorMessage = msg },
                    ) {
                        isCreating = true
                        scope.launch {
                            try {
                                val _ = host.session.createInventoryFolderAsync(parentId, cleanFolderName)
                                onDismiss()
                                if (parentId != landmarkTree.rootFolderId) {
                                    onFolderExpanded(parentId)
                                }
                                onStatus(false, folderCreatedTemplate)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                errorMessage = e.toUserFacingError(ctx, fallbackMessage = folderCreateFailedFallback)
                            } finally {
                                isCreating = false
                            }
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("places_create_folder_confirm_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_places_create_folder_button", "New folder")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("places_create_folder_cancel_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        errorMessage?.let { message ->
            ThemedInlineStatusBanner(
                message = message,
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier.testTag("places_create_folder_error_banner"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }
        ThemedTextField(
            value = newFolderNameInput,
            onValueChange = {
                errorMessage = null
                onNewFolderNameChange(it.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH))
            },
            label = { Text(stringResource(FeatureInventoryR.string.world_places_create_folder_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("places_create_folder_name_input"),
        )
        if (destinationFolders.size > 1) {
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
            LandmarkDestinationFolderPicker(
                label = stringResource(FeatureInventoryR.string.world_places_create_folder_parent_label),
                selectedPath = selectedParentLabel,
                folders = destinationFolders,
                expanded = parentMenuExpanded,
                onExpandedChange = { parentMenuExpanded = it },
                onSelect = { folder ->
                    errorMessage = null
                    onNewFolderParentChange(folder.folderId)
                    parentMenuExpanded = false
                },
                selectorTag = "places_create_folder_parent_selector",
                optionTagPrefix = "places_create_folder_parent_option_",
            )
        }
    }
}
