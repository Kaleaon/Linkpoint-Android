package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Compact top-bar and merged-rail indicator and biometric-unlock trigger displayed while Guest
 * Handoff Mode is active across all navigation shells.
 */
@Composable
fun GuestHandoffHeaderPill(
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pillShape = look.badgeShape
    val pillContentDescription = viewerStringResource("guest_handoff_topbar_pill_cd", "Guest Mode locked")
    val pillStateDescription = viewerStringResource("guest_handoff_topbar_state_locked", "Locked for guest exploration")
    val clickActionLabel = viewerStringResource("guest_handoff_topbar_unlock_action", "Unlock Guest Mode")

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .minimumInteractiveComponentSize()
            .clip(pillShape)
            .themedAudioClickable(
                role = Role.Button,
                onClickLabel = clickActionLabel,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = pillContentDescription
                stateDescription = pillStateDescription
            }
            .testTag("topbar_guest_handoff_pill"),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = pillShape,
            containerColor = cs.errorContainer,
            contentColor = cs.onErrorContainer,
            border = look.borderStroke(color = cs.error),
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (compact) {
                        LocalLinkpointDensity.current.textButtonHorizontalPadding
                    } else {
                        LocalLinkpointDensity.current.listSpacing
                    },
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = null,
                    tint = cs.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
                if (!compact) {
                    Text(
                        text = viewerStringResource("guest_handoff_topbar_pill_label", "Guest Mode"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onErrorContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
