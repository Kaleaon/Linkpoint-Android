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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun PlacesMoveLandmarkDialog(
    host: ViewerHost,
    targetItem: InventoryItem,
    landmarkTree: LandmarkFolderTree,
    isConnected: Boolean,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onFolderExpanded: (UUID) -> Unit,
    onStatus: (isError: Boolean, message: String) -> Unit,
) {
    val destinationFolders = landmarkTree.destinationFolders
    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.world_places_move_landmark_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("places_move_landmark_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("places_move_landmark_cancel_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            for (folder in destinationFolders) {
                val isCurrent = folder.folderId == targetItem.parentId
                val movedTemplate = stringResource(FeatureInventoryR.string.world_places_landmark_moved, targetItem.name, folder.name)
                ThemedClickableSurface(
                    role = ThemedSurfaceRole.CARD,
                    onClick = {
                        if (runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> onStatus(true, msg) },
                            ) {
                                host.session.moveInventoryItem(targetItem.id, folder.folderId)
                            }
                        ) {
                            onDismiss()
                            if (folder.folderId != landmarkTree.rootFolderId) {
                                onFolderExpanded(folder.folderId)
                            }
                            onStatus(false, movedTemplate)
                        }
                    },
                    enabled = isConnected && !isCurrent,
                    shape = LocalLinkpointLook.current.tileShape,
                    color = if (isCurrent) contentCs.surfaceContainerHigh else contentCs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("places_move_landmark_option_${folder.folderId}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (12 + folder.depth * 14).dp, end = LocalLinkpointDensity.current.screenPadding, top = LocalLinkpointDensity.current.rowVerticalPadding, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Folder,
                            contentDescription = null,
                            tint = if (isCurrent) contentCs.onSurfaceVariant else contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isCurrent) contentCs.onSurfaceVariant else contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
