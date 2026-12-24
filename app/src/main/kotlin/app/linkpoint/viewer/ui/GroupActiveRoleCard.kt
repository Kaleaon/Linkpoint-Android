package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

@Composable
internal fun GroupActiveRoleCard(
    activeRoleTitle: String,
    roleCount: Int,
    canSendNotices: Boolean,
    canInvite: Boolean,
    onPostNotice: () -> Unit,
    onInviteMember: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.group_active_role_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = activeRoleTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (roleCount > 0) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = MaterialTheme.shapes.small,
                        containerColor = cs.surfaceContainerHigh,
                        borderColor = cs.outlineVariant,
                    ) {
                        Text(
                            text = pluralStringResource(R.plurals.group_role_count_badge, roleCount, roleCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                        )
                    }
                }
            }
            if (canSendNotices || canInvite) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    if (canSendNotices) {
                        ThemedButton(
                            onClick = onPostNotice,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_card_post_notice"),
                        ) {
                            Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_action_post_notice), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (canInvite) {
                        ThemedButton(
                            onClick = onInviteMember,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_card_invite_member"),
                        ) {
                            Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_action_invite_member), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GroupPreferenceToggleRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedSwitchRow(
        title = label,
        summary = description,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}
