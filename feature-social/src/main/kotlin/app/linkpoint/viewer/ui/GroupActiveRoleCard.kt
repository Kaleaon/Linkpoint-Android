package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupActiveRoleCard(
    activeRoleTitle: String,
    roleCount: Int,
    canSendNotices: Boolean,
    canInvite: Boolean,
    onPostNotice: () -> Unit,
    onInviteMember: () -> Unit,
) {
    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                        text = stringResource(FeatureSocialR.string.group_active_role_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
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
                        shape = LocalLinkpointLook.current.tileShape,
                        containerColor = contentCs.surfaceContainerHigh,
                    ) {
                        Text(
                            text = pluralStringResource(ViewerResourceBridge.pluralResByName("group_role_count_badge", "%1\$d role", "%1\$d roles"), roleCount, roleCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                        )
                    }
                }
            }
            if (canSendNotices || canInvite) {
                val roleActions = buildList {
                    if (canSendNotices) {
                        add(
                            AdaptiveCardButtonAction(
                                label = stringResource(ViewerResourceBridge.stringResByName("group_action_post_notice", "Post Notice")),
                                onClick = onPostNotice,
                                variant = ThemedButtonVariant.TONAL,
                                icon = LinkpointIcons.Comms.GroupNotice,
                                testTag = "group_card_post_notice",
                            ),
                        )
                    }
                    if (canInvite) {
                        add(
                            AdaptiveCardButtonAction(
                                label = stringResource(FeatureSocialR.string.group_action_invite_member),
                                onClick = onInviteMember,
                                icon = LinkpointIcons.Avatar.AddFriend,
                                testTag = "group_card_invite_member",
                            ),
                        )
                    }
                }
                AdaptiveCardActionBar(
                    actions = roleActions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                )
            }
        }
    }
}

@Composable
fun GroupPreferenceToggleRow(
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
