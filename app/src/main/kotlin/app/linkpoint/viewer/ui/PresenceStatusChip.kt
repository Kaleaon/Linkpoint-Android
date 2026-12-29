package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.audioClickable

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
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val (container, content, border) = when (presence.status) {
        PresenceStatus.ONLINE -> Triple(
            cs.primaryContainer,
            cs.onPrimaryContainer,
            cs.primary,
        )

        PresenceStatus.AWAY -> Triple(
            cs.tertiaryContainer,
            cs.onTertiaryContainer,
            cs.tertiary,
        )

        PresenceStatus.BUSY -> Triple(
            cs.errorContainer,
            cs.onErrorContainer,
            cs.error,
        )
    }
    val statusLabel = presence.status.localizedLabel()
    val autoResponseActiveState = stringResource(R.string.social_presence_auto_response_active_state)
    val clickLabel = if (onlineAutoResponseActive) {
        stringResource(R.string.social_presence_status_chip_action_auto_response, statusLabel)
    } else {
        stringResource(R.string.social_presence_status_chip_action, statusLabel)
    }
    val interactiveModifier = modifier
        .defaultMinSize(minHeight = 48.dp)
        .clip(shape)
        .semantics {
            if (onlineAutoResponseActive) {
                stateDescription = autoResponseActiveState
            }
        }
        .audioClickable(
            role = Role.Button,
            onClickLabel = clickLabel,
            onClick = onClick,
        )
        .testTag("presence_status_chip")
    if (!look.chipsEnabled) {
        val editorialFg = ColorContrast.ensureMinContrast(border, cs.surface, look.textFloor)
        Row(
            modifier = interactiveModifier.padding(
                horizontal = LocalLinkpointDensity.current.menuItemVerticalPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = presence.status.icon(),
                contentDescription = null,
                tint = editorialFg,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = editorialFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onlineAutoResponseActive) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Reply,
                    contentDescription = null,
                    tint = editorialFg,
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("presence_status_auto_response_badge"),
                )
            }
        }
        return
    }
    ThemedSurface(
        onClick = onClick,
        shape = shape,
        containerColor = container,
        border = look.borderStroke(color = border),
        useDefaultBorder = false,
        modifier =
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .semantics {
                role = Role.Button
                onClick(label = clickLabel, action = null)
                if (onlineAutoResponseActive) {
                    stateDescription = autoResponseActiveState
                }
            }
            .testTag("presence_status_chip"),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = presence.status.icon(),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onlineAutoResponseActive) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Reply,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("presence_status_auto_response_badge"),
                )
            }
        }
    }
}
