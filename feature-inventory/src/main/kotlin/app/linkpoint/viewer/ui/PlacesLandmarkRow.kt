package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding

@Composable
fun PlacesLandmarkRow(
    item: InventoryItem,
    isPinned: Boolean,
    canTeleport: Boolean,
    canTogglePin: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    onTeleport: () -> Unit,
    onTogglePin: () -> Unit,
    onCopySlurl: () -> Unit,
    onShareSlurl: () -> Unit,
    onPreviewOnMap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    canMove: Boolean = false,
    onMove: (() -> Unit)? = null,
    folderPathLabel: String? = null,
    reorderMode: Boolean = false,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    regionHealth: MapTiles.RegionHealth = MapTiles.RegionHealth.UNKNOWN,
    resolvedDestination: ResolvedLandmarkDestination? = null,
    onAddToTour: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("places_landmark_row_${item.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                    ),
                    end = LocalLinkpointDensity.current.microSpacing,
                    top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                    bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            PlacesLandmarkCardHeader(
                item = item,
                isPinned = isPinned,
                canTogglePin = canTogglePin,
                canEdit = canEdit,
                canDelete = canDelete,
                canMove = canMove,
                folderPathLabel = folderPathLabel,
                resolvedDestination = resolvedDestination,
                regionHealth = regionHealth,
                reorderMode = reorderMode,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown,
                onTogglePin = onTogglePin,
                onShareSlurl = onShareSlurl,
                onMove = onMove,
                onEdit = onEdit,
                onDelete = onDelete,
                onAddToTour = onAddToTour,
            )
            if (!reorderMode) {
                PlacesLandmarkActionFooter(
                    itemId = item.id,
                    canTeleport = canTeleport,
                    onTeleport = onTeleport,
                    onPreviewOnMap = onPreviewOnMap,
                    onCopySlurl = onCopySlurl,
                )
            }
        }
    }
}
