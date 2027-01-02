package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Stable
class LandmarkDialogsState {
    var showCreateDialog by mutableStateOf(false)
    var createNameInput by mutableStateOf("")
    var createDescriptionInput by mutableStateOf("")
    var createPinToFavorites by mutableStateOf(false)
    var createTargetFolderId by mutableStateOf<UUID?>(null)
    var landmarkToEdit by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var landmarkToDelete by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var qrLocationToShare by mutableStateOf<Pair<String, String>?>(null)
    var isMutatingLandmark by mutableStateOf(false)

    fun openCreate(
        name: String,
        description: String = "",
        pinToFavorites: Boolean,
        targetFolderId: UUID? = null,
    ) {
        createNameInput = name.take(PlacesUiLogic.MAX_LANDMARK_NAME_LENGTH)
        createDescriptionInput = description.take(PlacesUiLogic.MAX_LANDMARK_DESCRIPTION_LENGTH)
        createPinToFavorites = pinToFavorites
        createTargetFolderId = targetFolderId
        showCreateDialog = true
    }

    fun dismissCreate() {
        showCreateDialog = false
    }
}

@Composable
fun rememberLandmarkDialogsState(): LandmarkDialogsState = remember { LandmarkDialogsState() }

data class LandmarkDialogTestTags(
    val createDialogTag: String,
    val createNameInputTag: String,
    val createDescriptionInputTag: String,
    val createFolderSelectorTag: String,
    val createFolderOptionTagPrefix: String,
    val createPinSwitchTag: String,
    val createSaveButtonTag: String,
    val createCancelButtonTag: String,
    val deleteConfirmTag: String,
    val deleteDismissTag: String,
) {
    companion object {
        val Map = LandmarkDialogTestTags(
            createDialogTag = "map_bookmark_dialog",
            createNameInputTag = "map_bookmark_name_input",
            createDescriptionInputTag = "map_bookmark_description_input",
            createFolderSelectorTag = "map_bookmark_folder_selector",
            createFolderOptionTagPrefix = "map_bookmark_folder_option_",
            createPinSwitchTag = "map_bookmark_pin_switch",
            createSaveButtonTag = "map_bookmark_save_button",
            createCancelButtonTag = "map_bookmark_cancel_button",
            deleteConfirmTag = "map_delete_landmark_confirm",
            deleteDismissTag = "map_delete_landmark_dismiss",
        )

        val Places = LandmarkDialogTestTags(
            createDialogTag = "places_create_landmark_dialog",
            createNameInputTag = "places_create_landmark_name_input",
            createDescriptionInputTag = "places_create_landmark_description_input",
            createFolderSelectorTag = "places_create_landmark_folder_selector",
            createFolderOptionTagPrefix = "places_create_landmark_folder_option_",
            createPinSwitchTag = "places_create_landmark_pin_switch",
            createSaveButtonTag = "places_create_landmark_save_button",
            createCancelButtonTag = "places_create_landmark_cancel_button",
            deleteConfirmTag = "places_delete_landmark_confirm",
            deleteDismissTag = "places_delete_landmark_dismiss",
        )
    }
}

@Composable
fun LandmarkDialogsHost(
    host: ViewerHost,
    state: LandmarkDialogsState,
    isConnected: Boolean,
    hasTrashFolder: Boolean,
    disconnectedMsg: String,
    testTags: LandmarkDialogTestTags,
    onStatus: (isError: Boolean, message: String) -> Unit,
    landmarkTree: LandmarkFolderTree = LandmarkFolderTree(rootFolderId = null),
    onFolderExpanded: (UUID) -> Unit = {},
    emitStatusOnQrCopy: Boolean = false,
    scope: CoroutineScope = rememberCoroutineScope(),
    clipboard: Clipboard = LocalClipboard.current,
) {
    val context = LocalContext.current
    val createdMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_created)
    val createdPinnedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_created_pinned)
    val createFailedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_create_failed)
    val updatedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_updated)
    val updateFailedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_update_failed)
    val deletedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_deleted)
    val deletedPermanentlyMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_deleted_permanently)
    val deleteFailedMsg = stringResource(FeatureWorldToolsR.string.world_places_landmark_delete_failed)

    if (state.showCreateDialog) {
        FeatureWorldToolsHostBridge.modals.PlacesCreateLandmarkDialog(
            host = host,
            landmarkTree = landmarkTree,
            isConnected = isConnected,
            createNameInput = state.createNameInput,
            onCreateNameChange = { state.createNameInput = it },
            createDescInput = state.createDescriptionInput,
            onCreateDescChange = { state.createDescriptionInput = it },
            createPinToFavorites = state.createPinToFavorites,
            onCreatePinChange = { state.createPinToFavorites = it },
            createTargetFolderId = state.createTargetFolderId,
            onCreateTargetFolderChange = { state.createTargetFolderId = it },
            disconnectedMsg = disconnectedMsg,
            createdMsg = createdMsg,
            createdPinnedMsg = createdPinnedMsg,
            createFailedMsg = createFailedMsg,
            onDismiss = state::dismissCreate,
            onFolderExpanded = onFolderExpanded,
            onStatus = onStatus,
            dialogTag = testTags.createDialogTag,
            nameInputTag = testTags.createNameInputTag,
            descriptionInputTag = testTags.createDescriptionInputTag,
            folderSelectorTag = testTags.createFolderSelectorTag,
            folderOptionTagPrefix = testTags.createFolderOptionTagPrefix,
            pinSwitchTag = testTags.createPinSwitchTag,
            saveButtonTag = testTags.createSaveButtonTag,
            cancelButtonTag = testTags.createCancelButtonTag,
        )
    }

    state.landmarkToEdit?.let { (displayItem, targetItem) ->
        FeatureWorldToolsHostBridge.modals.EditLandmarkDialog(
            initialName = targetItem.name,
            initialDescription = targetItem.description,
            enabled = isConnected && !state.isMutatingLandmark,
            nameInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            descriptionInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            onDismiss = { state.landmarkToEdit = null },
            onSave = { newName, newDescription ->
                val cleanName = PlacesUiLogic.sanitizeLandmarkName(newName)
                val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(newDescription)
                if (cleanName.isEmpty()) return@EditLandmarkDialog
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { msg -> onStatus(true, msg) },
                ) {
                    state.isMutatingLandmark = true
                    state.landmarkToEdit = null
                    scope.launch {
                        try {
                            if (cleanDesc == targetItem.description) {
                                host.session.renameInventoryItemAsync(targetItem.id, cleanName)
                            } else {
                                val _ = host.session.updateInventoryItemPropertiesAsync(
                                    itemId = targetItem.id,
                                    update = InventoryItemPropertiesUpdate(
                                        name = cleanName,
                                        description = cleanDesc,
                                    ),
                                )
                            }
                            if (displayItem.id != targetItem.id && cleanName != displayItem.name) {
                                try {
                                    host.session.renameInventoryItemAsync(displayItem.id, cleanName)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Link rename is best-effort after target update succeeds.
                                }
                            }
                            onStatus(false, updatedMsg)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onStatus(
                                true,
                                e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = updateFailedMsg,
                                ),
                            )
                        } finally {
                            state.isMutatingLandmark = false
                        }
                    }
                }
            },
        )
    }

    state.landmarkToDelete?.let { (displayItem, targetItem) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_places_delete_landmark_title),
            message = if (hasTrashFolder) {
                stringResource(FeatureWorldToolsR.string.world_places_delete_landmark_message, targetItem.name)
            } else {
                stringResource(FeatureWorldToolsR.string.world_places_delete_landmark_permanent_message, targetItem.name)
            },
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_places_action_delete),
            confirmTestTag = testTags.deleteConfirmTag,
            dismissTestTag = testTags.deleteDismissTag,
            onDismiss = { state.landmarkToDelete = null },
            onConfirm = {
                val _ = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { msg -> onStatus(true, msg) },
                ) {
                    state.isMutatingLandmark = true
                    state.landmarkToDelete = null
                    scope.launch {
                        try {
                            val useTrash = host.session.trashFolderId() != null
                            if (useTrash) {
                                host.session.trashInventoryItemAsync(targetItem.id)
                            } else {
                                host.session.removeInventoryItemAsync(targetItem.id)
                            }
                            if (displayItem.id != targetItem.id) {
                                try {
                                    host.session.unpinLandmarkFromFavorites(displayItem.id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Best-effort cleanup of the Favorites link after deleting target.
                                }
                            }
                            onStatus(false, if (useTrash) deletedMsg else deletedPermanentlyMsg)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onStatus(
                                true,
                                e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = deleteFailedMsg,
                                ),
                            )
                        } finally {
                            state.isMutatingLandmark = false
                        }
                    }
                }
            },
        )
    }

    state.qrLocationToShare?.let { (displayLabel, slurl) ->
        FeatureWorldToolsHostBridge.modals.QrPairingSheet(
            title = stringResource(FeatureWorldToolsR.string.qr_sheet_title_slurl),
            qrPayload = slurl,
            summaryRows = listOf(
                stringResource(FeatureWorldToolsR.string.qr_summary_destination) to displayLabel,
                stringResource(FeatureWorldToolsR.string.qr_summary_slurl) to slurl,
            ),
            isSensitive = false,
            copyActionLabel = stringResource(FeatureWorldToolsR.string.qr_copy_slurl),
            onCopyClick = {
                scope.launch {
                    clipboard.setClipEntry(
                        ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                    )
                    if (emitStatusOnQrCopy) {
                        onStatus(false, context.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurl))
                    }
                }
            },
            onDismiss = { state.qrLocationToShare = null },
        )
    }
}
