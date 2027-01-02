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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Id-derived test tag for a group role, never null.
 *
 * Unlike a group or a person, a nil role id is a real identity: it is the
 * group's Everyone role (the assign-roles sheet treats
 * `roleId == Messages.NULL_UUID` as the locked Everyone switch). Omitting
 * its tag under the [groupIdTestTag] policy would make that one legitimate
 * role unaddressable, so the nil id keeps its exact previous tag.
 */
fun roleIdTestTag(prefix: String, id: UUID): String = "${prefix}_$id"

/** Applies [roleIdTestTag] as a test tag, including for the Everyone role. */
fun Modifier.testTagForRoleId(prefix: String, id: UUID): Modifier = testTag(roleIdTestTag(prefix, id))

@Composable
fun GroupsActiveTitleBanner(
    groups: List<GroupInfo>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    onCreateGroup: () -> Unit,
    onClearActiveGroup: () -> Unit,
    canSetGroup: Boolean = true,
    onSwitchTitle: (() -> Unit)? = null,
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
        val contentCs = MaterialTheme.colorScheme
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
                    tint = contentCs.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_info_active_group_title_tag),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.primary,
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
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("groups_active_group_name"),
                        )
                    } else {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_info_active_group_title_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("groups_active_title_none"),
                        )
                    }
                }
            }
            if (!canSetGroup) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("groups_active_title_rlva_lock"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = contentCs.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("social_rlva_group_locked_notice", "Active group and title are locked by RLVa")),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.tertiary,
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                if (onSwitchTitle != null) {
                    ThemedChip(
                        label = stringResource(FeatureSocialR.string.group_action_switch_title),
                        icon = LinkpointIcons.Avatar.Badge,
                        onClick = onSwitchTitle,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_switch_title_button"),
                    )
                }
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("group_action_create_group", "Create Group")),
                    icon = LinkpointIcons.Action.AddCircleOutline,
                    onClick = onCreateGroup,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_button"),
                )
                if (activeGroupId != null) {
                    ThemedChip(
                        label = stringResource(FeatureSocialR.string.social_info_clear_active_group_tag),
                        icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                        enabled = canSetGroup,
                        stateDescription = if (!canSetGroup) stringResource(ViewerResourceBridge.stringResByName("social_rlva_flag_setgroup_locked", "Group locked")) else null,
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

/**
 * Resolves a group's display role title from the selected entry in [titlesMap], falling back to
 * [GroupProfile.memberTitle] in [profiles], or `null` when neither has non-blank text.
 */
fun resolveGroupRoleTitle(
    groupId: UUID,
    titlesMap: Map<UUID, List<GroupTitle>>,
    profiles: Map<UUID, GroupProfile>,
): String? = titlesMap[groupId]?.firstOrNull { it.selected }?.title?.trim()?.takeIf { it.isNotEmpty() }
    ?: profiles[groupId]?.memberTitle?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Hydrates missing [GroupProfile] records for [groups] when connected, deduplicating requests per
 * [sessionKey] and pacing consecutive UDP requests by [requestDelayMs].
 */
@Composable
fun HydrateMissingGroupProfilesEffect(
    groups: List<GroupInfo>,
    profiles: Map<UUID, GroupProfile>,
    isConnected: Boolean,
    enabled: Boolean = true,
    sessionKey: Any = Unit,
    requestDelayMs: Long = ViewerSession.UDP_BULK_THROTTLE_MS,
    onRequestProfile: (UUID) -> Unit,
) {
    val requestedGroupIds = remember(sessionKey) { mutableSetOf<UUID>() }
    val latestProfiles by rememberUpdatedState(profiles)
    val latestOnRequestProfile by rememberUpdatedState(onRequestProfile)
    val groupIds = remember(groups) { groups.map { it.id } }

    LaunchedEffect(groupIds, isConnected, enabled, sessionKey) {
        if (!enabled || !isConnected) return@LaunchedEffect
        var sentAny = false
        for (groupId in groupIds) {
            if (groupId == Messages.NULL_UUID) continue
            if (latestProfiles.containsKey(groupId) || groupId in requestedGroupIds) continue
            if (sentAny && requestDelayMs > 0L) {
                delay(requestDelayMs)
            }
            if (latestProfiles.containsKey(groupId) || !requestedGroupIds.add(groupId)) continue
            val result = runCatching { latestOnRequestProfile(groupId) }
            if (result.isFailure) {
                val err = result.exceptionOrNull()
                if (err is CancellationException) throw err
                val _ = requestedGroupIds.remove(groupId)
            } else {
                sentAny = true
            }
        }
    }
}

/**
 * Hydrates missing [GroupTitle] lists for [groups] when connected, deduplicating requests per
 * [sessionKey] and pacing consecutive UDP `GroupTitlesRequest` packets by [requestDelayMs].
 */
@Composable
fun HydrateMissingGroupTitlesEffect(
    groups: List<GroupInfo>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    isConnected: Boolean,
    enabled: Boolean = true,
    sessionKey: Any = Unit,
    requestDelayMs: Long = ViewerSession.UDP_BULK_THROTTLE_MS,
    onRequestTitles: (UUID) -> Unit,
) {
    val requestedGroupIds = remember(sessionKey) { mutableSetOf<UUID>() }
    val latestTitles by rememberUpdatedState(titlesMap)
    val latestOnRequestTitles by rememberUpdatedState(onRequestTitles)
    val groupIds = remember(groups) { groups.map { it.id } }

    LaunchedEffect(groupIds, isConnected, enabled, sessionKey) {
        if (!enabled || !isConnected) return@LaunchedEffect
        var sentAny = false
        for (groupId in groupIds) {
            if (groupId == Messages.NULL_UUID) continue
            if (!latestTitles[groupId].isNullOrEmpty() || groupId in requestedGroupIds) continue
            if (sentAny && requestDelayMs > 0L) {
                delay(requestDelayMs)
            }
            if (!latestTitles[groupId].isNullOrEmpty() || !requestedGroupIds.add(groupId)) continue
            val result = runCatching { latestOnRequestTitles(groupId) }
            if (result.isFailure) {
                val err = result.exceptionOrNull()
                if (err is CancellationException) throw err
                val _ = requestedGroupIds.remove(groupId)
            } else {
                sentAny = true
            }
        }
    }
}

@Composable
fun GroupListCard(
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
    charter: String? = null,
    roleTitle: String? = null,
    unreadNoticeCount: Int = 0,
    canSetGroup: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val compactSpacing = look.densityTokens.compactSpacing
    val microSpacing = look.densityTokens.microSpacing
    val normalizedCharter = charter?.trim()?.takeIf { it.isNotEmpty() }
    val normalizedRoleTitle = roleTitle?.trim()?.takeIf { it.isNotEmpty() }
    val normalizedUnreadCount = unreadNoticeCount.coerceAtLeast(0)
    val requestedContainerColor = if (isTagActive) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = requestedContainerColor,
        parentTonalTier = LocalTonalContainerTier.current,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = requestedContainerColor,
        borderColor = if (isTagActive) cs.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTagForGroupId("group_row", group.id),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val activeTagPrefix = stringResource(FeatureSocialR.string.social_info_group_active_tag_prefix)
        val noticesStatus = stringResource(
            if (group.acceptNotices) {
                FeatureSocialR.string.social_info_group_receives_notices
            } else {
                FeatureSocialR.string.social_info_group_notices_off
            },
        )
        val chatActiveSuffix = stringResource(FeatureSocialR.string.social_info_group_chat_active_suffix)
        val noticeCountText = if (normalizedUnreadCount == 0 && groupNoticeCount > 0) {
            stringResource(
                ViewerResourceBridge.stringResByName("social_info_group_notice_suffix", "· %1\$s"),
                pluralStringResource(
                    FeatureSocialR.plurals.social_info_group_notice_count,
                    groupNoticeCount,
                    groupNoticeCount,
                ),
            )
        } else {
            ""
        }
        val memberCountText = memberCount?.takeIf { it > 0 }?.let { count ->
            pluralStringResource(
                ViewerResourceBridge.pluralResByName("social_profile_group_members", "%1\$d member", "%1\$d members"),
                count,
                count,
            )
        }
        val hasMetadataChips = normalizedRoleTitle != null || memberCountText != null || normalizedUnreadCount > 0
        val sub = buildString {
            if (isTagActive) append(activeTagPrefix)
            append(noticesStatus)
            if (isChatActive) append(chatActiveSuffix)
            append(noticeCountText)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = look,
                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        containerColor = resolvedContainerColor,
                    ),
                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedAudioClickable(drawBorder = false, role = Role.Button) { onSelectGroup() }
                    .testTagForGroupId("group_name", group.id),
                verticalArrangement = Arrangement.spacedBy(compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = if (normalizedCharter != null) Alignment.Top else Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.NearbyGroup,
                        contentDescription = null,
                        tint = if (isTagActive) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = if (normalizedCharter != null) Modifier.padding(top = microSpacing) else Modifier,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(microSpacing),
                    ) {
                        Text(
                            text = group.name.ifBlank { "—" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isTagActive) FontWeight.Bold else FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (normalizedCharter != null) {
                            Text(
                                text = normalizedCharter,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTagForGroupId("group_charter", group.id),
                            )
                        }
                        if (!hasMetadataChips) {
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTagForGroupId("group_status", group.id),
                            )
                        }
                    }
                }
                if (hasMetadataChips) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTagForGroupId("group_metadata", group.id),
                        horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(compactSpacing),
                    ) {
                        if (normalizedRoleTitle != null) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.surfaceContainerHigh,
                                useDefaultBorder = true,
                                modifier = Modifier.testTagForGroupId("group_role_chip", group.id),
                            ) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.social_info_group_role_chip, normalizedRoleTitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = spacing, vertical = microSpacing),
                                )
                            }
                        }
                        if (memberCountText != null) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.surfaceContainerHigh,
                                useDefaultBorder = true,
                                modifier = Modifier.testTagForGroupId("group_member_count_chip", group.id),
                            ) {
                                Text(
                                    text = memberCountText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = spacing, vertical = microSpacing),
                                )
                            }
                        }
                        if (normalizedUnreadCount > 0) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.primary,
                                contentColor = contentCs.onPrimary,
                                modifier = Modifier.testTagForGroupId("group_unread_notices_badge", group.id),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = spacing, vertical = microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(microSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Comms.Notifications,
                                        contentDescription = null,
                                        tint = contentCs.onPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = pluralStringResource(
                                            FeatureSocialR.plurals.social_info_group_unread_notice_count,
                                            normalizedUnreadCount,
                                            normalizedUnreadCount,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = contentCs.onPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTagForGroupId("group_status", group.id),
                    )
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
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_info_chat", "Chat")))
                }
                ThemedChip(
                    label = stringResource(
                        if (isTagActive) {
                            ViewerResourceBridge.stringResByName("my_environments_active_badge", "Active")
                        } else {
                            FeatureSocialR.string.social_info_set_tag
                        },
                    ),
                    icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                    checked = isTagActive,
                    enabled = canSetGroup,
                    stateDescription = if (!canSetGroup) stringResource(ViewerResourceBridge.stringResByName("social_rlva_flag_setgroup_locked", "Group locked")) else null,
                    onClick = onToggleActiveTag,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTagForGroupId("group_activate_tag", group.id),
                )
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.social_info_group_action_roles),
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = onOpenRoles,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTagForGroupId("group_open_roles", group.id),
                )
                ThemedChip(
                    label = stringResource(
                        if (group.acceptNotices) {
                            FeatureSocialR.string.social_info_group_notices_on
                        } else {
                            FeatureSocialR.string.social_info_group_notices_muted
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
