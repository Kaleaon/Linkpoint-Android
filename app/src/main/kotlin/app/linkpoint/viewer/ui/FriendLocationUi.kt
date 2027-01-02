package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.UUID
import kotlin.math.roundToInt

internal data class FriendOnlineLocation(
    val regionName: String,
    val x: Int,
    val y: Int,
    val z: Int?,
    val canLocateOnMap: Boolean,
) {
    val formattedText: String
        get() = if (z != null) {
            "$regionName <$x, $y, $z>"
        } else {
            "$regionName <$x, $y>"
        }
}

internal fun resolveFriendOnlineLocation(
    friend: Friend,
    selfId: UUID?,
    nearbyById: Map<UUID, NearbyAvatar>,
    region: RegionInfo?,
    friendLocations: Map<UUID, TrackedFriendLocation>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): FriendOnlineLocation? {
    if (friend.online != true) return null
    val canLocate = canLocateFriendOnMap(friend, selfId)
    val nearbyAvatar = nearbyById[friend.id]
    val currentRegionName = region?.name?.trim()?.takeIf { it.isNotEmpty() }
    if (nearbyAvatar != null && currentRegionName != null) {
        return FriendOnlineLocation(
            regionName = currentRegionName,
            x = nearbyAvatar.x,
            y = nearbyAvatar.y,
            z = nearbyAvatar.z,
            canLocateOnMap = canLocate,
        )
    }
    if (!canLocate) return null
    val remote = friendLocations[friend.id] ?: return null
    if (remote.status != TrackedFriendLocation.Status.LOCATED) return null
    val remoteRegionName = mapBlocks[remote.gridX to remote.gridY]?.name?.trim()?.takeIf { it.isNotEmpty() }
        ?: return null
    return FriendOnlineLocation(
        regionName = remoteRegionName,
        x = remote.localX.roundToInt(),
        y = remote.localY.roundToInt(),
        z = null,
        canLocateOnMap = true,
    )
}

@Composable
internal fun FriendOnlineLocationRow(
    friend: Friend,
    location: FriendOnlineLocation,
    residentFallback: String,
    onLocateOnMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val locateOnMapLabel = stringResource(R.string.social_people_locate_on_map)
    val rowModifier = if (location.canLocateOnMap) {
        val actionLabel = AccessibleControlsDefaults.formatEntityActionLabel(
            locateOnMapLabel,
            friend.name,
            residentFallback,
        )
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.tileShape)
            .semantics(mergeDescendants = true) {
                contentDescription = "$actionLabel, ${location.formattedText}"
            }
            .themedAudioClickable(shape = look.tileShape, drawBorder = false, role = Role.Button, onClick = onLocateOnMap)
            .padding(horizontal = look.densityTokens.compactSpacing, vertical = look.densityTokens.listSpacing)
            .testTag("friend_row_location_${friend.id}")
    } else {
        modifier
            .fillMaxWidth()
            .padding(top = look.densityTokens.listSpacing)
            .testTag("friend_row_location_${friend.id}")
    }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        Icon(
            imageVector = LinkpointIcons.World.LandmarkPin,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = location.formattedText,
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
