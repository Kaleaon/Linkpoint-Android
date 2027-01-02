package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun MapScreenDialogs(
    host: ViewerHost,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: Clipboard,
    jumpGridXInput: String,
    onJumpGridXInputChange: (String) -> Unit,
    jumpGridYInput: String,
    onJumpGridYInputChange: (String) -> Unit,
    hasTrashFolder: Boolean = false,
    landmarkTree: LandmarkFolderTree = LandmarkFolderTree(rootFolderId = null),
) {
    with(uiState) {
        LandmarkDialogsHost(
            host = host,
            state = landmarkDialogs,
            isConnected = isConnected,
            hasTrashFolder = hasTrashFolder,
            disconnectedMsg = disconnectedMsg,
            testTags = LandmarkDialogTestTags.Map,
            onStatus = { _, msg -> scope.launch { snack.showSnackbar(msg) } },
            landmarkTree = landmarkTree,
            emitStatusOnQrCopy = true,
            scope = scope,
            clipboard = clipboard,
        )

        if (showJumpGridDialog) {
            ThemedDialog(
                title = stringResource(FeatureWorldToolsR.string.world_map_jump_dialog_title),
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
                        Text(stringResource(FeatureWorldToolsR.string.world_map_jump_go))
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
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_map_jump_grid_x)) },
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
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_map_jump_grid_y)) },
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
