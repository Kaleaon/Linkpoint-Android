package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class IntRegionCoords(
    val x: Int,
    val y: Int,
    val z: Int,
)

fun Vec3.toIntRegionCoords(): IntRegionCoords = IntRegionCoords(x.toInt(), y.toInt(), z.toInt())

@Composable
fun collectIntRegionCoordsAsState(
    agentPosition: StateFlow<Vec3?>,
): State<IntRegionCoords?> {
    val initial = remember(agentPosition) { agentPosition.value?.toIntRegionCoords() }
    val intCoordsFlow = remember(agentPosition) {
        agentPosition.map { it?.toIntRegionCoords() }.distinctUntilChanged()
    }
    return intCoordsFlow.collectAsStateWithLifecycle(initialValue = initial)
}

@Composable
fun PlacesHomeActionsBar(
    currentRegion: RegionInfo?,
    agentPosition: StateFlow<Vec3?>,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    onTeleportHome: () -> Unit,
    onSetHome: () -> Unit,
    modifier: Modifier = Modifier,
    hideLocation: Boolean = false,
) {
    val currentCoords by collectIntRegionCoordsAsState(agentPosition)
    PlacesHomeActionsBarContent(
        currentRegion = currentRegion,
        currentCoords = if (hideLocation) null else currentCoords,
        hideLocation = hideLocation,
        canTeleportHome = canTeleportHome,
        canSetHome = canSetHome,
        onTeleportHome = onTeleportHome,
        onSetHome = onSetHome,
        modifier = modifier,
    )
}

@Composable
fun PlacesHomeActionsBar(
    currentRegion: RegionInfo?,
    currentPosition: Vec3?,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    onTeleportHome: () -> Unit,
    onSetHome: () -> Unit,
    modifier: Modifier = Modifier,
    hideLocation: Boolean = false,
) {
    PlacesHomeActionsBarContent(
        currentRegion = currentRegion,
        currentCoords = if (hideLocation) null else currentPosition?.toIntRegionCoords(),
        hideLocation = hideLocation,
        canTeleportHome = canTeleportHome,
        canSetHome = canSetHome,
        onTeleportHome = onTeleportHome,
        onSetHome = onSetHome,
        modifier = modifier,
    )
}

@Composable
private fun PlacesHomeActionsBarContent(
    currentRegion: RegionInfo?,
    currentCoords: IntRegionCoords?,
    hideLocation: Boolean,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    onTeleportHome: () -> Unit,
    onSetHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hiddenLocationLabel = viewerStringResource("shell_root_location_hidden", "Location Hidden")
    val locationLabel = PlacesUiLogic.formatCurrentLocationLabel(
        regionName = currentRegion?.name,
        x = currentCoords?.x,
        y = currentCoords?.y,
        z = currentCoords?.z,
        hideLocation = hideLocation,
        hiddenLabel = hiddenLocationLabel,
    )
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("places_home_actions_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            horizontalSpacing = 6.dp,
            verticalSpacing = 4.dp,
        ) {
            if (locationLabel != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .testTag("places_home_current_location"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.LandmarkPin,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = locationLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedButton(
                enabled = canTeleportHome,
                variant = ThemedButtonVariant.PRIMARY,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
                onClick = onTeleportHome,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("places_teleport_home_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Home,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = viewerStringResource("world_map_teleport_home", "Teleport Home"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                enabled = canSetHome,
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 0.dp),
                onClick = onSetHome,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("places_set_home_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Pin,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = viewerStringResource("world_map_set_home", "Set Home"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
