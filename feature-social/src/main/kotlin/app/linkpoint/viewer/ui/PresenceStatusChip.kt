package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Compact, theme-faithful Presence indicator pill (Online / Away / Busy) for Chat and Top Bar.
 */
@Composable
fun PresenceStatusChip(
    host: ViewerHost,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val onlineAutoResponseActive =
        presence.status == PresenceStatus.ONLINE && presence.hasActiveOnlineAutoResponse()
    val cs = MaterialTheme.colorScheme
    val border = when (presence.status) {
        PresenceStatus.ONLINE -> cs.primary
        PresenceStatus.AWAY -> cs.tertiary
        PresenceStatus.BUSY -> cs.error
    }
    val statusLabel = presence.status.localizedLabel()
    val autoResponseActiveState = stringResource(FeatureSocialR.string.social_presence_auto_response_active_state)
    val clickLabel = if (onlineAutoResponseActive) {
        stringResource(FeatureSocialR.string.social_presence_status_chip_action_auto_response, statusLabel)
    } else {
        stringResource(FeatureSocialR.string.social_presence_status_chip_action, statusLabel)
    }
    ThemedChip(
        onClick = onClick,
        label = {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("presence_status_chip"),
        shape = MaterialTheme.shapes.small,
        role = Role.Button,
        active = true,
        accent = border,
        leadingIcon = {
            Icon(
                imageVector = presence.status.icon(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        trailingContent = if (onlineAutoResponseActive) {
            {
                Icon(
                    imageVector = LinkpointIcons.Comms.Reply,
                    contentDescription = null,
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("presence_status_auto_response_badge"),
                )
            }
        } else {
            null
        },
        onClickLabel = clickLabel,
        stateDescription = if (onlineAutoResponseActive) autoResponseActiveState else null,
    )
}
