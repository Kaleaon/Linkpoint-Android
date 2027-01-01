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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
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
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Compact top-bar and merged-rail indicator and one-tap resume pill surfaced across all foreground
 * tabs whenever Pocket 3D-Off mode is active.
 */
@Composable
fun PocketModeHeaderPill(
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pillShape = look.badgeShape
    val pillCd = viewerStringResource("pocket_mode_topbar_pill_cd", "Pocket 3D-Off mode active")
    val pillState = viewerStringResource("pocket_mode_topbar_state_active", "3D rendering paused")
    val clickLabel = viewerStringResource("pocket_mode_resume_action", "Resume 3D rendering")

    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.BADGE,
        shape = pillShape,
        containerColor = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = pillCd
                stateDescription = pillState
                onClick(label = clickLabel, action = null)
            }
            .testTag("topbar_pocket_mode_pill"),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (compact) look.densityTokens.textButtonHorizontalPadding else look.densityTokens.cardPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Object,
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                if (!compact) {
                    Text(
                        text = viewerStringResource("pocket_mode_topbar_pill_label", "3D Off"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
