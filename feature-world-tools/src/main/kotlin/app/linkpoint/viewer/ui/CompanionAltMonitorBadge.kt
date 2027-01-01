package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Keep the visual header label compact; report unread counts independently to accessibility. */
@Composable
fun CompanionAltMonitorBadge(
    activeCount: Int,
    unreadCount: Int,
    onOpen: () -> Unit,
    playInteractionSound: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val badgeLabel = stringResource(ViewerResourceBridge.stringResByName("alt_monitor_topbar_badge", "Alts · %1\$d"), activeCount)
    val openLabel = stringResource(ViewerResourceBridge.stringResByName("alt_monitor_topbar_badge_cd", "Open Alt Monitor"))
    val unreadLabel = pluralStringResource(FeatureWorldToolsR.plurals.alt_monitor_unread_count, unreadCount, unreadCount)
    ThemedSurface(
        onClick = onOpen,
        role = ThemedSurfaceRole.BADGE,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = if (unreadCount > 0) cs.primaryContainer else lp.hudScrim,
        borderColor = if (unreadCount > 0) cs.primary else null,
        playInteractionSound = playInteractionSound,
        modifier = Modifier
            .padding(end = 2.dp)
            .defaultMinSize(minHeight = 48.dp)
            .minimumInteractiveComponentSize()
            .clip(LocalLinkpointLook.current.cardShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = openLabel, action = null)
                contentDescription = badgeLabel
                stateDescription = unreadLabel
            }.testTag("topbar_alt_monitor_badge"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointLook.current.densityTokens.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.FriendsGroups,
                contentDescription = null,
                tint = if (unreadCount > 0) contentCs.onPrimaryContainer else contentCs.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (unreadCount > 0) contentCs.onPrimaryContainer else contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
