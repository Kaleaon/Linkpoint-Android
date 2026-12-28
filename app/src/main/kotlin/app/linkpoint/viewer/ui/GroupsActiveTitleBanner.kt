package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import java.util.UUID

/**
 * Id-derived test tag for a group row, or null for the nil UUID.
 *
 * A nil-id group has no identity to tag: emitting
 * `group_name_00000000-0000-0000-0000-000000000000` would collide
 * across every nil-id group and identify nothing (the Android
 * analogue of iOS omitting the identifier for a blank group id).
 */
internal fun groupIdTestTag(prefix: String, id: UUID): String? = uuidIdTestTag(prefix, id)

/** Applies [groupIdTestTag] as a test tag, or no tag for a nil-UUID group. */
internal fun Modifier.testTagForGroupId(prefix: String, id: UUID): Modifier = groupIdTestTag(prefix, id)?.let { testTag(it) } ?: this

/**
 * Id-derived test tag for a person/participant row, or null for the nil UUID.
 *
 * Same policy as [groupIdTestTag]: a nil-id participant has no identity to
 * tag, and `group_roster_row_00000000-0000-0000-0000-000000000000` would
 * collide across every nil-id person.
 */
internal fun personIdTestTag(prefix: String, id: UUID): String? = uuidIdTestTag(prefix, id)

/** Applies [personIdTestTag] as a test tag, or no tag for a nil-UUID person. */
internal fun Modifier.testTagForPersonId(prefix: String, id: UUID): Modifier = personIdTestTag(prefix, id)?.let { testTag(it) } ?: this

/**
 * Composite id-derived test tag (`<prefix>_<id>_<suffix>`), or null for the
 * nil UUID: a nil-id person omits the whole tag, suffix included.
 */
internal fun personIdTestTag(prefix: String, id: UUID, suffix: String): String? = personIdTestTag(prefix, id)?.let { "${it}_$suffix" }

/** Applies the composite [personIdTestTag] as a test tag, or no tag for a nil-UUID person. */
internal fun Modifier.testTagForPersonId(prefix: String, id: UUID, suffix: String): Modifier = personIdTestTag(prefix, id, suffix)?.let { testTag(it) } ?: this

/**
 * Id-derived test tag for a saved contact, whose id is stored as a string,
 * or null when that string carries no person identity.
 *
 * Contacts persist the agent id as text, so a nil-UUID contact arrives as
 * the literal nil string and slips past the UUID-typed [personIdTestTag]
 * policy: `contact_im_00000000-0000-0000-0000-000000000000` would collide
 * across every nil-id contact exactly as the UUID form would. A blank id
 * likewise identifies nothing. Any other stored id keeps its exact previous
 * tag, verbatim — including a legacy non-UUID key, which is still the
 * contact's unique local identity.
 */
internal fun contactIdTestTag(prefix: String, id: String): String? {
    if (id.isBlank()) return null
    val parsed = runCatching { UUID.fromString(id.trim()) }.getOrNull()
    if (parsed != null && parsed.mostSignificantBits == 0L && parsed.leastSignificantBits == 0L) return null
    return "${prefix}_$id"
}

/** Applies [contactIdTestTag] as a test tag, or no tag for a nil/blank contact id. */
internal fun Modifier.testTagForContactId(prefix: String, id: String): Modifier = contactIdTestTag(prefix, id)?.let { testTag(it) } ?: this

/**
 * Composite contact tag (`<prefix>_<id>_<suffix>`), or null for a nil/blank
 * contact id: the whole tag is omitted, suffix included.
 */
internal fun contactIdTestTag(prefix: String, id: String, suffix: String): String? = contactIdTestTag(prefix, id)?.let { "${it}_$suffix" }

/** Applies the composite [contactIdTestTag] as a test tag, or no tag for a nil/blank contact id. */
internal fun Modifier.testTagForContactId(prefix: String, id: String, suffix: String): Modifier = contactIdTestTag(prefix, id, suffix)?.let { testTag(it) } ?: this

/**
 * The agent identity a saved contact id carries, or null when it carries none.
 *
 * Contacts persist the agent id as text, and the nil UUID parses successfully,
 * so a plain `UUID.fromString` null check treated a nil-id contact as a real
 * agent: its row offered IM and profile actions addressed to the nil agent,
 * and it could inherit the nil UUID's blocked/contact-set resolution. The
 * nil UUID, a blank id and a legacy non-UUID key all identify no agent, so
 * identity-gated actions stay hidden for them while local edit/delete remain.
 * Any other stored UUID is returned exactly as parsed.
 */
internal fun contactIdentityUuid(id: String): UUID? {
    if (id.isBlank()) return null
    val parsed = runCatching { UUID.fromString(id.trim()) }.getOrNull() ?: return null
    if (parsed.mostSignificantBits == 0L && parsed.leastSignificantBits == 0L) return null
    return parsed
}

private fun uuidIdTestTag(prefix: String, id: UUID): String? = if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
    null
} else {
    "${prefix}_$id"
}

/**
 * Id-derived test tag for a group role, never null.
 *
 * Unlike a group or a person, a nil role id is a real identity: it is the
 * group's Everyone role (the assign-roles sheet treats
 * `roleId == Messages.NULL_UUID` as the locked Everyone switch). Omitting
 * its tag under the [groupIdTestTag] policy would make that one legitimate
 * role unaddressable, so the nil id keeps its exact previous tag.
 */
internal fun roleIdTestTag(prefix: String, id: UUID): String = "${prefix}_$id"

/** Applies [roleIdTestTag] as a test tag, including for the Everyone role. */
internal fun Modifier.testTagForRoleId(prefix: String, id: UUID): Modifier = testTag(roleIdTestTag(prefix, id))

@Composable
internal fun GroupsActiveTitleBanner(
    groups: List<GroupInfo>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    onCreateGroup: () -> Unit,
    onClearActiveGroup: () -> Unit,
    canSetGroup: Boolean = true,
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
        containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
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
                    imageVector = LinkpointIcons.System.PermissionsShield,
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
                    if (!canSetGroup) {
                        Row(
                            modifier = Modifier.testTag("groups_active_title_rlva_locked"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.Locked,
                                contentDescription = null,
                                tint = cs.tertiary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.social_rlva_flag_setgroup_locked),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.tertiary,
                            )
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedChip(
                    label = stringResource(R.string.group_action_create_group),
                    icon = LinkpointIcons.Action.AddCircleOutline,
                    onClick = onCreateGroup,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_button"),
                )
                if (activeGroupId != null) {
                    ThemedChip(
                        label = stringResource(R.string.social_info_clear_active_group_tag),
                        icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                        enabled = canSetGroup,
                        stateDescription = if (!canSetGroup) stringResource(R.string.world_rlva_locked_state) else null,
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
    canSetGroup: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        containerColor = if (isTagActive) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
        borderColor = if (isTagActive) cs.primary else cs.outlineVariant,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTagForGroupId("group_row", group.id),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .audioClickable(role = Role.Button) { onSelectGroup() }
                    .testTagForGroupId("group_name", group.id),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Avatar.NearbyGroup,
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
                        modifier = Modifier.fillMaxWidth(),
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
                    .testTagForGroupId("group_footer", group.id),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedButton(
                    onClick = onOpenChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTagForGroupId("group_open_chat", group.id),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.social_info_chat))
                }
                ThemedChip(
                    label = stringResource(
                        if (isTagActive) {
                            R.string.my_environments_active_badge
                        } else {
                            R.string.social_info_set_tag
                        },
                    ),
                    icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                    checked = isTagActive,
                    enabled = canSetGroup,
                    stateDescription = if (!canSetGroup) stringResource(R.string.world_rlva_locked_state) else null,
                    onClick = onToggleActiveTag,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTagForGroupId("group_activate_tag", group.id),
                )
                ThemedChip(
                    label = stringResource(R.string.social_info_group_action_roles),
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = onOpenRoles,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTagForGroupId("group_open_roles", group.id),
                )
                ThemedChip(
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
                        .testTagForGroupId("group_toggle_notices", group.id),
                )
            }
        }
    }
}
