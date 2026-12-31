package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun MapScreenDialogs(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    jumpGridXInput: String,
    onJumpGridXInputChange: (String) -> Unit,
    jumpGridYInput: String,
    onJumpGridYInputChange: (String) -> Unit,
    landmarkUpdatedMsg: String,
    landmarkUpdateFailedMsg: String,
    landmarkDeletedMsg: String,
    landmarkDeleteFailedMsg: String,
) {
    with(uiState) {
        landmarkToEdit?.let { (displayItem, targetItem) ->
            EditLandmarkDialog(
                initialName = targetItem.name,
                initialDescription = targetItem.description,
                enabled = isConnected && !isMutatingLandmark,
                nameInputModifier = Modifier.worldTextInputFocus(host.worldInput),
                descriptionInputModifier = Modifier.worldTextInputFocus(host.worldInput),
                onDismiss = { landmarkToEdit = null },
                onSave = { newName, newDescription ->
                    val cleanName = PlacesUiLogic.sanitizeLandmarkName(newName)
                    val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(newDescription)
                    if (cleanName.isEmpty()) return@EditLandmarkDialog
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        isMutatingLandmark = true
                        landmarkToEdit = null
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
                                snack.showSnackbar(landmarkUpdatedMsg)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                snack.showSnackbar(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = landmarkUpdateFailedMsg,
                                    ),
                                )
                            } finally {
                                isMutatingLandmark = false
                            }
                        }
                    }
                },
            )
        }

        landmarkToDelete?.let { (displayItem, targetItem) ->
            ConfirmDestructiveDialog(
                title = stringResource(UiComponentsR.string.world_places_delete_landmark_title),
                message = stringResource(UiComponentsR.string.world_places_delete_landmark_message, targetItem.name),
                confirmLabel = stringResource(UiComponentsR.string.world_places_action_delete),
                confirmTestTag = "map_delete_landmark_confirm",
                dismissTestTag = "map_delete_landmark_dismiss",
                onDismiss = { landmarkToDelete = null },
                onConfirm = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        isMutatingLandmark = true
                        landmarkToDelete = null
                        scope.launch {
                            try {
                                host.session.trashInventoryItemAsync(targetItem.id)
                                if (displayItem.id != targetItem.id) {
                                    try {
                                        host.session.unpinLandmarkFromFavorites(displayItem.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        // Best-effort cleanup of the Favorites link after trashing target.
                                    }
                                }
                                snack.showSnackbar(landmarkDeletedMsg)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                snack.showSnackbar(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = landmarkDeleteFailedMsg,
                                    ),
                                )
                            } finally {
                                isMutatingLandmark = false
                            }
                        }
                    }
                },
            )
        }

        landmarkQrToShare?.let { (displayLabel, slurl) ->
            QrPairingSheet(
                title = stringResource(UiComponentsR.string.qr_sheet_title_slurl),
                qrPayload = slurl,
                summaryRows = listOf(
                    QrSummaryRow(stringResource(UiComponentsR.string.qr_summary_destination), displayLabel),
                    QrSummaryRow(stringResource(UiComponentsR.string.qr_summary_slurl), slurl),
                ),
                isSensitive = false,
                copyActionLabel = stringResource(UiComponentsR.string.qr_copy_slurl),
                onCopyClick = {
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(UiComponentsR.string.world_map_copied_slurl, slurl))
                    }
                },
                onDismiss = { landmarkQrToShare = null },
            )
        }

        if (showJumpGridDialog) {
            ThemedDialog(
                title = stringResource(UiComponentsR.string.world_map_jump_dialog_title),
                onDismissRequest = { showJumpGridDialog = false },
                modifier = Modifier.testTag("map_jump_grid_dialog"),
                confirmButton = {
                    ThemedButton(
                        onClick = {
                            val gx = jumpGridXInput.toIntOrNull()?.coerceIn(0, 65535)
                            val gy = jumpGridYInput.toIntOrNull()?.coerceIn(0, 65535)
                            if (gx != null && gy != null) {
                                viewport = viewport.copy(
                                    centerGridX = gx + 0.5f,
                                    centerGridY = gy + 0.5f,
                                )
                                selectedTarget = null
                                showJumpGridDialog = false
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_jump_grid_confirm_button"),
                    ) {
                        Text(stringResource(UiComponentsR.string.world_map_jump_go))
                    }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = { showJumpGridDialog = false },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(UiComponentsR.string.action_cancel))
                    }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    ThemedTextField(
                        value = jumpGridXInput,
                        onValueChange = { onJumpGridXInputChange(it.filter { ch -> ch.isDigit() }) },
                        label = { Text(stringResource(UiComponentsR.string.world_map_jump_grid_x)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("map_jump_grid_x_input"),
                    )
                    ThemedTextField(
                        value = jumpGridYInput,
                        onValueChange = { onJumpGridYInputChange(it.filter { ch -> ch.isDigit() }) },
                        label = { Text(stringResource(UiComponentsR.string.world_map_jump_grid_y)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("map_jump_grid_y_input"),
                    )
                }
            }
        }
    }
}
