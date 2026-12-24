package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import java.util.UUID

@Composable
internal fun GroupsActiveTitleBanner(
    groups: List<GroupInfo>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    onCreateGroup: () -> Unit,
    onClearActiveGroup: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val activeGroup = activeGroupId?.let { id -> groups.firstOrNull { it.id == id } }
    val activeGroupName = activeGroup?.name?.ifBlank { null }
        ?: activeGroupId?.let { id -> profiles[id]?.name?.ifBlank { null } }
    val resolvedActiveTitle = activeGroupId?.let { id ->
        titlesMap[id]?.firstOrNull { it.selected }?.title?.ifBlank { null }
            ?: profiles[id]?.memberTitle?.ifBlank { null }
            ?: activeGroupName
            ?: "—"
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("groups_active_title_banner"),
        containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
        accentBarColor = cs.primary,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.social_info_active_group_title_tag),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                    if (activeGroupId != null && resolvedActiveTitle != null) {
                        Text(
                            text = resolvedActiveTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("groups_active_title_value"),
                        )
                        Text(
                            text = activeGroupName ?: "—",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("groups_active_group_name"),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.social_info_active_group_title_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("groups_active_title_none"),
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.group_action_create_group),
                    icon = Icons.Filled.AddCircleOutline,
                    onClick = onCreateGroup,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_button"),
                )
                if (activeGroupId != null) {
                    ThemedHudChip(
                        label = stringResource(R.string.social_info_clear_active_group_tag),
                        icon = Icons.Filled.Badge,
                        onClick = onClearActiveGroup,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_clear_active_tag_button"),
                    )
                }
            }
        }
    }
}

@Composable
internal fun GroupListCard(
    group: GroupInfo,
    isTagActive: Boolean,
    isChatActive: Boolean,
    groupNoticeCount: Int,
    onSelectGroup: () -> Unit,
    onOpenChat: () -> Unit,
    onToggleActiveTag: () -> Unit,
    onOpenRoles: () -> Unit,
    onToggleNotices: () -> Unit,
    memberCount: Int? = null,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        containerColor = if (isTagActive) cs.subtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
        borderColor = if (isTagActive) cs.primary else cs.outlineVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onSelectGroup() }
            .testTag("group_row_${group.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Icon(
                    imageVector = Icons.Filled.Groups,
                    contentDescription = null,
                    tint = if (isTagActive) cs.primary else cs.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = group.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isTagActive) FontWeight.Bold else FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_name_${group.id}"),
                    )
                    val activeTagPrefix = stringResource(R.string.social_info_group_active_tag_prefix)
                    val noticesStatus = stringResource(
                        if (group.acceptNotices) {
                            R.string.social_info_group_receives_notices
                        } else {
                            R.string.social_info_group_notices_off
                        },
                    )
                    val chatActiveSuffix = stringResource(R.string.social_info_group_chat_active_suffix)
                    val noticeCountText = if (groupNoticeCount > 0) {
                        stringResource(
                            R.string.social_info_group_notice_suffix,
                            pluralStringResource(
                                R.plurals.social_info_group_notice_count,
                                groupNoticeCount,
                                groupNoticeCount,
                            ),
                        )
                    } else {
                        ""
                    }
                    val memberCountText = memberCount?.takeIf { it > 0 }?.let { count ->
                        pluralStringResource(R.plurals.social_profile_group_members, count, count)
                    }
                    val sub = buildString {
                        if (isTagActive) append(activeTagPrefix)
                        if (memberCountText != null) {
                            append(memberCountText)
                            append(" · ")
                        }
                        append(noticesStatus)
                        if (isChatActive) append(chatActiveSuffix)
                        append(noticeCountText)
                    }
                    Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
            ThemedHorizontalDivider()
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_footer_${group.id}"),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedButton(
                    onClick = onOpenChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_open_chat_${group.id}"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.social_info_chat))
                }
                ThemedHudChip(
                    label = stringResource(
                        if (isTagActive) {
                            R.string.my_environments_active_badge
                        } else {
                            R.string.social_info_set_tag
                        },
                    ),
                    icon = Icons.Filled.Badge,
                    checked = isTagActive,
                    onClick = onToggleActiveTag,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_activate_tag_${group.id}"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_info_group_action_roles),
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = onOpenRoles,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_open_roles_${group.id}"),
                )
                ThemedHudChip(
                    label = stringResource(
                        if (group.acceptNotices) {
                            R.string.social_info_group_notices_on
                        } else {
                            R.string.social_info_group_notices_muted
                        },
                    ),
                    icon = if (group.acceptNotices) {
                        LinkpointIcons.Comms.Notifications
                    } else {
                        LinkpointIcons.Comms.NotificationsMuted
                    },
                    checked = group.acceptNotices,
                    onClick = onToggleNotices,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_toggle_notices_${group.id}"),
                )
            }
        }
    }
}
