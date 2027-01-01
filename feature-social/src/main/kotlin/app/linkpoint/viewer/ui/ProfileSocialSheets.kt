package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.CancellationException
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Filter [groups] to those where the resident holds [GroupPowers.MEMBER_INVITE],
 * combining [GroupInfo.groupPowers] with [GroupProfile.powersMask] to match the
 * Groups screen capability check.
 */
fun filterInvitableGroups(
    groups: List<GroupInfo>,
    groupProfiles: Map<UUID, GroupProfile>,
): List<GroupInfo> = groups.filter { group ->
    val effectivePowers = group.groupPowers or (groupProfiles[group.id]?.powersMask ?: 0L)
    GroupPowers.hasPower(effectivePowers, GroupPowers.MEMBER_INVITE)
}

/**
 * Shared friend permission controls (`ONLINE`, `MAP`, `MODIFY`) reused by both
 * the Friends detail sheet (`FriendDetailSheet.kt`) and resident profile Friend Controls
 * (`ProfileSocialSheets.kt`). Displays outgoing `rightsGiven` switches under "Granted by you"
 * and read-only received `rightsHas` status badges under "Granted to you".
 */
@Composable
fun FriendPermissionsSection(
    friend: Friend,
    enabled: Boolean,
    onToggleRight: (Int) -> Unit,
    modifier: Modifier = Modifier,
    residentDisplayName: String? = friend.name,
    showReceivedSubtitle: Boolean = true,
    onlineSwitchTestTag: String = "friend_right_online_${friend.id}",
    mapSwitchTestTag: String = "friend_right_map_${friend.id}",
    modifySwitchTestTag: String = "friend_right_modify_${friend.id}",
    receivedSectionTestTag: String = "friend_rights_received_${friend.id}",
    receivedOnlineBadgeTestTag: String = "friend_right_has_online_${friend.id}",
    receivedMapBadgeTestTag: String = "friend_right_has_map_${friend.id}",
    receivedModifyBadgeTestTag: String = "friend_right_has_modify_${friend.id}",
    receivedNoneTestTag: String = "friend_rights_received_none_${friend.id}",
) {
    val onlineGranted = (friend.rightsGiven and FriendRights.ONLINE) != 0
    val mapGranted = (friend.rightsGiven and FriendRights.MAP) != 0
    val modifyGranted = (friend.rightsGiven and FriendRights.MODIFY) != 0

    val hasOnline = (friend.rightsHas and FriendRights.ONLINE) != 0
    val hasMap = (friend.rightsHas and FriendRights.MAP) != 0
    val hasModify = (friend.rightsHas and FriendRights.MODIFY) != 0
    val hasAnyReceivedRight = hasOnline || hasMap || hasModify

    val seeOnlineLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_see_online", "See Online"))
    val mapLocationLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_map_location", "Map Location"))
    val modifyObjectsLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_modify_objects", "Modify Objects"))
    val resolvedFriendName = residentDisplayName?.takeIf { it.isNotBlank() }
        ?: stringResource(FeatureSocialR.string.social_people_this_resident_fallback)
    val receivedGrantedState = stringResource(FeatureSocialR.string.social_people_permissions_granted_to_you)
    val receivedNotGrantedState = stringResource(FeatureSocialR.string.social_people_permissions_not_granted_to_you)
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        ThemedSectionTitle(title = stringResource(FeatureSocialR.string.social_people_permissions))
        Text(
            text = stringResource(FeatureSocialR.string.social_people_permissions_granted_by_you),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = seeOnlineLabel,
            checked = onlineGranted,
            enabled = enabled,
            onCheckedChange = { onToggleRight(friend.rightsGiven xor FriendRights.ONLINE) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(onlineSwitchTestTag),
        )
        ThemedSwitchRow(
            title = mapLocationLabel,
            checked = mapGranted,
            enabled = enabled,
            onCheckedChange = { onToggleRight(friend.rightsGiven xor FriendRights.MAP) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(mapSwitchTestTag),
        )
        ThemedSwitchRow(
            title = modifyObjectsLabel,
            checked = modifyGranted,
            enabled = enabled,
            onCheckedChange = { onToggleRight(friend.rightsGiven xor FriendRights.MODIFY) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(modifySwitchTestTag),
        )

        ThemedHorizontalDivider()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(receivedSectionTestTag),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
        ) {
            if (showReceivedSubtitle) {
                Text(
                    text = stringResource(FeatureSocialR.string.social_people_permissions_granted_to_you),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                if (hasAnyReceivedRight) {
                    Text(
                        text = stringResource(
                            FeatureSocialR.string.social_people_permissions_received_from,
                            resolvedFriendName,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_people_permissions_none_granted),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag(receivedNoneTestTag),
                    )
                }
            } else {
                ThemedFlowActionRow(
                    horizontalSpacing = look.densityTokens.listSpacing,
                    verticalSpacing = look.densityTokens.microSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_people_permissions_granted_to_you),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    if (!hasAnyReceivedRight) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_people_permissions_none_granted),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag(receivedNoneTestTag),
                        )
                    }
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.microSpacing,
            ) {
                ThemedStatusBadge(
                    label = seeOnlineLabel,
                    icon = if (hasOnline) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                    tone = if (hasOnline) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                    stateDescriptionText = if (hasOnline) receivedGrantedState else receivedNotGrantedState,
                    modifier = Modifier.testTag(receivedOnlineBadgeTestTag),
                )
                ThemedStatusBadge(
                    label = mapLocationLabel,
                    icon = if (hasMap) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                    tone = if (hasMap) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                    stateDescriptionText = if (hasMap) receivedGrantedState else receivedNotGrantedState,
                    modifier = Modifier.testTag(receivedMapBadgeTestTag),
                )
                ThemedStatusBadge(
                    label = modifyObjectsLabel,
                    icon = if (hasModify) LinkpointIcons.Status.Confirm else LinkpointIcons.System.Locked,
                    tone = if (hasModify) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                    stateDescriptionText = if (hasModify) receivedGrantedState else receivedNotGrantedState,
                    modifier = Modifier.testTag(receivedModifyBadgeTestTag),
                )
            }
        }
    }
}

/**
 * Shared confirmation dialog for terminating a friendship (`TerminateFriendship`),
 * reused by both Friends (`PeopleScreens.kt`) and Profile (`ProfileExtrasDialog.kt`).
 */
@Composable
fun RemoveFriendConfirmationDialog(
    friendName: String?,
    isConnected: Boolean,
    onConfirmRemove: () -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String = "friend_remove_confirm_dialog",
    confirmButtonTestTag: String = "friend_remove_confirm_button",
    cancelButtonTestTag: String = "friend_remove_cancel_button",
) {
    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("social_people_remove_friend", "Remove Friend")),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(dialogTestTag),
        confirmButton = {
            ThemedButton(
                enabled = isConnected,
                onClick = onConfirmRemove,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(confirmButtonTestTag),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_people_remove", "Remove")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(cancelButtonTestTag),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        Text(
            stringResource(
                ViewerResourceBridge.stringResByName("social_people_remove_from_your_friends_list", "Remove %1\$s from your Friends list?"),
                friendName?.takeIf { it.isNotBlank() }
                    ?: stringResource(FeatureSocialR.string.social_people_this_resident_fallback),
            ),
        )
    }
}

/**
 * Friend Controls sheet opened from a friend's resident profile, exposing live
 * `ONLINE`, `MAP`, and `MODIFY` permission switches plus a confirmed Remove Friend action.
 */
@Composable
fun ProfileFriendControlsDialog(
    host: ViewerHost,
    friend: Friend,
    residentName: String,
    isConnected: Boolean,
    onStatus: (String, Boolean) -> Unit,
    onFriendRemoved: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val canMutate = isConnected && friend.id != host.session.selfId
    var confirmRemove by remember(friend.id) { mutableStateOf(false) }
    var inlineStatus by remember(friend.id) { mutableStateOf<String?>(null) }
    var inlineStatusError by remember(friend.id) { mutableStateOf(false) }

    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("social_profile_friend_controls", "Friend Controls")),
        subtitle = residentName,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("profile_friend_controls_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_friend_controls_close_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            inlineStatus?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (inlineStatusError) contentCs.error else contentCs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("profile_friend_controls_status"),
                )
            }

            FriendPermissionsSection(
                friend = friend,
                enabled = canMutate,
                residentDisplayName = residentName,
                showReceivedSubtitle = false,
                onToggleRight = { updatedMask ->
                    val res = runCatching { host.session.grantFriendRights(friend.id, updatedMask) }
                    if (res.isSuccess) {
                        val msg = context.getString(ViewerResourceBridge.stringResByName("social_profile_friend_permissions_updated", "Updated friend permissions for %1\$s."), residentName)
                        inlineStatus = msg
                        inlineStatusError = false
                        onStatus(msg, false)
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is CancellationException) throw err
                        val msg = err?.toUserFacingError(
                            context = context,
                            fallbackResId = FeatureSocialR.string.social_profile_friend_permissions_failed,
                            logTag = "ProfileSocialSheets",
                        ) ?: context.getString(FeatureSocialR.string.social_profile_friend_permissions_failed)
                        inlineStatus = msg
                        inlineStatusError = true
                        onStatus(msg, true)
                    }
                },
                onlineSwitchTestTag = "profile_friend_right_online_${friend.id}",
                mapSwitchTestTag = "profile_friend_right_map_${friend.id}",
                modifySwitchTestTag = "profile_friend_right_modify_${friend.id}",
                receivedSectionTestTag = "profile_friend_rights_received_${friend.id}",
                receivedOnlineBadgeTestTag = "profile_friend_right_has_online_${friend.id}",
                receivedMapBadgeTestTag = "profile_friend_right_has_map_${friend.id}",
                receivedModifyBadgeTestTag = "profile_friend_right_has_modify_${friend.id}",
                receivedNoneTestTag = "profile_friend_rights_received_none_${friend.id}",
            )

            ThemedHorizontalDivider()

            ThemedButton(
                enabled = canMutate,
                onClick = { confirmRemove = true },
                colors = ButtonDefaults.buttonColors(containerColor = contentCs.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_remove_friend_btn"),
            ) {
                Icon(LinkpointIcons.Avatar.RemoveBlock, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("social_people_remove_friend", "Remove Friend")))
            }
        }
    }

    if (confirmRemove) {
        RemoveFriendConfirmationDialog(
            friendName = residentName,
            isConnected = canMutate,
            onConfirmRemove = {
                val res = runCatching { host.session.removeFriend(friend.id) }
                if (res.isSuccess) {
                    confirmRemove = false
                    onFriendRemoved(context.getString(ViewerResourceBridge.stringResByName("social_profile_friend_removed", "Removed %1\$s from Friends."), residentName))
                } else {
                    confirmRemove = false
                    val err = res.exceptionOrNull()
                    if (err is CancellationException) throw err
                    val msg = err?.toUserFacingError(
                        context = context,
                        fallbackResId = FeatureSocialR.string.social_profile_friend_remove_failed,
                        logTag = "ProfileSocialSheets",
                    ) ?: context.getString(FeatureSocialR.string.social_profile_friend_remove_failed)
                    inlineStatus = msg
                    inlineStatusError = true
                    onStatus(msg, true)
                }
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/**
 * Reusable group-invite picker dialog for inviting a resident ([inviteeId], [inviteeName])
 * to one of the user's groups where they hold [GroupPowers.MEMBER_INVITE].
 */
@Composable
fun InviteResidentToGroupDialog(
    host: ViewerHost,
    inviteeId: UUID,
    inviteeName: String,
    onInvited: (String) -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val groupProfiles by host.session.groupProfiles.collectAsStateWithLifecycle()
    val groupRolesMap by host.session.groupRoles.collectAsStateWithLifecycle()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val canInviteTarget = isConnected && inviteeId != host.session.selfId && inviteeId != Messages.NULL_UUID

    val invitableGroups = remember(groups, groupProfiles) {
        filterInvitableGroups(groups, groupProfiles)
    }

    var selectedGroupId by remember(inviteeId) { mutableStateOf<UUID?>(null) }
    var selectedRoleId by remember(inviteeId) { mutableStateOf(Messages.NULL_UUID) }
    var roleMenuExpanded by remember(inviteeId) { mutableStateOf(false) }

    LaunchedEffect(invitableGroups, selectedGroupId) {
        if (selectedGroupId != null && invitableGroups.none { it.id == selectedGroupId }) {
            selectedGroupId = null
            selectedRoleId = Messages.NULL_UUID
        }
    }

    val selectedGroup = remember(invitableGroups, selectedGroupId) {
        selectedGroupId?.let { gid -> invitableGroups.firstOrNull { it.id == gid } }
    }
    val roles = selectedGroup?.let { groupRolesMap[it.id].orEmpty() }.orEmpty()
    val everyoneLabel = stringResource(ViewerResourceBridge.stringResByName("group_invite_role_everyone", "Everyone"))
    val selectedRoleLabel = roles.firstOrNull { it.roleId == selectedRoleId }?.name?.ifBlank { null }
        ?: everyoneLabel

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.social_profile_group_invite_title, inviteeName),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        modifier = Modifier.testTag("profile_group_invite_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = canInviteTarget && selectedGroup != null,
                onClick = {
                    val group = selectedGroup ?: return@ThemedButton
                    val res = runCatching {
                        host.session.inviteGroupMember(
                            groupId = group.id,
                            inviteeId = inviteeId,
                            roleId = selectedRoleId,
                        )
                    }
                    if (res.isSuccess) {
                        onInvited(
                            context.getString(
                                ViewerResourceBridge.stringResByName("social_profile_group_invite_sent", "Invited %1\$s to %2\$s."),
                                inviteeName,
                                group.name,
                            ),
                        )
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is CancellationException) throw err
                        onError(
                            err?.toUserFacingError(
                                context = context,
                                fallbackResId = FeatureSocialR.string.social_profile_group_invite_failed,
                                logTag = "ProfileSocialSheets",
                            ) ?: context.getString(FeatureSocialR.string.social_profile_group_invite_failed),
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_group_invite_send_btn"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_invite_send))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_group_invite_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (invitableGroups.isEmpty()) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("social_profile_group_invite_empty", "You do not have permission to invite members to any of your groups.")),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("profile_group_invite_empty"),
                )
            } else {
                ThemedSectionTitle(title = stringResource(FeatureSocialR.string.social_profile_group_invite_select_group))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    invitableGroups.forEach { group ->
                        val isSelected = selectedGroupId == group.id
                        val groupInteractionSource = remember { MutableInteractionSource() }
                        ThemedSurface(
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = if (isSelected) contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY) else contentCs.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedInteractiveState(
                                    interactionSource = groupInteractionSource,
                                    shape = MaterialTheme.shapes.small,
                                )
                                .audioSelectable(
                                    selected = isSelected,
                                    interactionSource = groupInteractionSource,
                                    indication = LocalIndication.current,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedGroupId = group.id
                                        selectedRoleId = Messages.NULL_UUID
                                        roleMenuExpanded = false
                                        if (isConnected) {
                                            val _ = runCatching { host.session.requestGroupRoles(group.id) }
                                        }
                                    },
                                )
                                .testTagForGroupId("profile_group_invite_group", group.id),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.NearbyGroup,
                                    contentDescription = null,
                                    tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = group.name.ifBlank { "—" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.CheckCircle,
                                        contentDescription = null,
                                        tint = contentCs.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedGroup != null) {
                    ThemedHorizontalDivider()
                    AdaptiveCompactEntityHeader(
                        title = {
                            Text(
                                text = stringResource(FeatureSocialR.string.group_invite_role_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                            )
                        },
                        trailing = {
                            Box {
                                ThemedButton(
                                    onClick = { roleMenuExpanded = true },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_group_invite_role_btn"),
                                ) {
                                    Text(selectedRoleLabel)
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedDropdownMenu(
                                    expanded = roleMenuExpanded,
                                    onDismissRequest = { roleMenuExpanded = false },
                                ) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(everyoneLabel) },
                                        onClick = {
                                            selectedRoleId = Messages.NULL_UUID
                                            roleMenuExpanded = false
                                        },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("profile_group_invite_role_everyone"),
                                    )
                                    roles.filter { it.roleId != Messages.NULL_UUID }.forEach { role ->
                                        ThemedDropdownMenuItem(
                                            text = { Text(role.name.ifBlank { role.title.ifBlank { "—" } }) },
                                            onClick = {
                                                selectedRoleId = role.roleId
                                                roleMenuExpanded = false
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTagForRoleId("profile_group_invite_role", role.roleId),
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
