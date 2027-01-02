package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun SaveToOutfitConfirmDialog(
    targetFolder: InventoryFolder,
    confirmEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.outfits_save_to_this_confirm_title, targetFolder.name),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("save_to_outfit_confirm_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = confirmEnabled,
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("save_to_outfit_confirm"),
            ) {
                Text(stringResource(FeatureInventoryR.string.outfits_save_to_this_confirm_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("save_to_outfit_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        Text(
            text = stringResource(FeatureInventoryR.string.outfits_save_to_this_confirm_body, targetFolder.name),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun CreateOutfitFolderDialog(
    host: ViewerHost,
    parentLabel: String,
    confirmEnabled: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var folderName by remember { mutableStateOf("") }
    val cleanName = sanitizeOutfitFolderName(folderName)
    val isValid = validateOutfitFolderName(folderName) == OutfitFolderNameValidation.VALID

    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.outfits_new_folder_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("outfits_new_folder_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = confirmEnabled && isValid,
                onClick = {
                    if (confirmEnabled && isValid) {
                        onCreate(cleanName)
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_new_folder_confirm"),
            ) {
                Text(stringResource(FeatureInventoryR.string.outfits_new_folder_confirm_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_new_folder_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        Text(
            text = stringResource(FeatureInventoryR.string.outfits_new_folder_parent_subtitle, parentLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("outfits_new_folder_parent_label"),
        )
        ThemedTextField(
            value = folderName,
            onValueChange = { folderName = it.take(MAX_OUTFIT_FOLDER_NAME_LENGTH) },
            label = { Text(stringResource(FeatureInventoryR.string.outfits_new_folder_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("outfits_new_folder_name_input"),
        )
    }
}

@Composable
fun MoveOutfitToFolderDialog(
    targetFolder: InventoryFolder,
    destinations: List<OutfitMoveDestination>,
    confirmEnabled: Boolean,
    onDismiss: () -> Unit,
    onMove: (destinationId: UUID, destinationLabel: String) -> Unit,
) {
    var selectedDestinationId by remember(targetFolder.id) { mutableStateOf<UUID?>(null) }
    val selectedDestination = destinations.firstOrNull { it.folderId == selectedDestinationId }
    val canConfirm = confirmEnabled && selectedDestination != null && !selectedDestination.isCurrentParent
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.outfits_move_folder_dialog_title, targetFolder.name),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("move_outfit_folder_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = canConfirm,
                onClick = {
                    val dest = selectedDestination ?: return@ThemedButton
                    if (confirmEnabled && !dest.isCurrentParent) {
                        onMove(dest.folderId, dest.label)
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("move_outfit_confirm"),
            ) {
                Text(stringResource(FeatureInventoryR.string.outfits_move_folder_confirm_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("move_outfit_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        if (destinations.isEmpty()) {
            Text(
                text = stringResource(FeatureInventoryR.string.outfits_move_folder_no_destinations),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
        } else {
            destinations.forEach { dest ->
                val isSelected = selectedDestinationId == dest.folderId
                val containerColor = when {
                    isSelected -> cs.secondaryContainer
                    dest.isCurrentParent -> cs.surfaceContainerLow
                    else -> cs.surfaceContainer
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = containerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            enabled = !dest.isCurrentParent,
                            role = Role.RadioButton,
                            onClick = { selectedDestinationId = dest.folderId },
                        )
                        .testTag("move_outfit_dest_${dest.folderId}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.compactSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Folder,
                            contentDescription = null,
                            tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = dest.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (dest.isCurrentParent) contentCs.onSurfaceVariant else contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (dest.isCurrentParent) {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.outfits_move_folder_current_location),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = LinkpointIcons.Status.Confirm,
                                contentDescription = null,
                                tint = contentCs.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
