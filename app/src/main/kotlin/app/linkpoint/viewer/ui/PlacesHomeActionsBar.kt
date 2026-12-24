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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface

@Composable
internal fun PlacesHomeActionsBar(
    currentRegion: RegionInfo?,
    currentPosition: Vec3?,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    onTeleportHome: () -> Unit,
    onSetHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val regionName = currentRegion?.name?.trim()?.takeIf { it.isNotEmpty() }
    val locationLabel = when {
        regionName != null && currentPosition != null ->
            "$regionName (${currentPosition.x.toInt()}, ${currentPosition.y.toInt()}, ${currentPosition.z.toInt()})"

        regionName != null -> regionName

        else -> null
    }
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant.copy(alpha = 0.4f),
        modifier = modifier
            .fillMaxWidth()
            .testTag("places_home_actions_bar"),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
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
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = locationLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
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
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_map_teleport_home),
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
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.world_map_set_home),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
