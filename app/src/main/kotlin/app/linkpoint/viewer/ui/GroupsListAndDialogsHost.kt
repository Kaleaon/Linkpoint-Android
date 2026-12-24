package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

@Composable
internal fun GroupsListAndNoticesView(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeSessions: Set<UUID>,
    groupChat: Map<UUID, List<GroupChatEntry>>,
    liveNotices: List<GroupNotice>,
    filteredLiveNotices: List<GroupNotice>,
    chatUnread: ChatUnreadState,
    unreadGroupNotices: Map<UUID, Int>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    activeSubView: String,
    groupSearchQuery: String,
    onGroupSearchQueryChange: (String) -> Unit,
    groupSortMode: GroupListSortMode,
    onGroupSortModeChange: (GroupListSortMode) -> Unit,
    selectedGroupFilter: UUID?,
    onSelectedGroupFilterIdChange: (String?) -> Unit,
    onSelectGroup: (GroupInfo) -> Unit,
    onOpenGroupRoles: (GroupInfo) -> Unit,
    prefUpdateFailedMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    uiScope: CoroutineScope,
    modals: GroupsModalState,
) {
    val cs = MaterialTheme.colorScheme
    val filteredGroups = remember(
        groups,
        groupSearchQuery,
        groupSortMode,
        activeGroupId,
        activeSessions,
        groupChat,
        liveNotices,
        chatUnread.groupCounts,
        unreadGroupNotices,
        LocalConfiguration.current.locales.toLanguageTags(),
        Locale.getDefault(),
    ) {
        GroupListSortFilter.filterAndSort(
            groups = groups,
            query = groupSearchQuery,
            sortMode = groupSortMode,
            activeGroupId = activeGroupId,
            pinActiveGroup = true,
            activeSessions = activeSessions,
            groupChat = groupChat,
            groupNotices = liveNotices,
            unreadChatCounts = chatUnread.groupCounts,
            unreadNoticeCounts = unreadGroupNotices,
            locale = Locale.getDefault(),
        )
    }
    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("groups_screen"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        if (groups.isNotEmpty()) {
            item(key = "groups_hdr") {
                GroupsActiveTitleBanner(
                    groups = groups,
                    activeGroupId = activeGroupId,
                    profiles = profiles,
                    titlesMap = titlesMap,
                    onCreateGroup = { modals.showCreateGroup = true },
                    onClearActiveGroup = { host.session.activateGroup(null) },
                )
            }
            item(key = "groups_search_and_sort") {
                val look = LocalLinkpointLook.current
                GroupSearchAndSortControls(
                    query = groupSearchQuery,
                    onQueryChange = { onGroupSearchQueryChange(it) },
                    sortMode = groupSortMode,
                    onSortModeChange = { onGroupSortModeChange(it) },
                    worldInput = host.worldInput,
                    testTagPrefix = "groups",
                    modifier = if (look.cardStackSpacing == 0.dp) {
                        Modifier.padding(vertical = look.listSpacing)
                    } else {
                        Modifier
                    },
                )
            }
            if (filteredGroups.isEmpty()) {
                item(key = "groups_empty_filter") {
                    GroupEmptyFilterState(
                        query = groupSearchQuery,
                        onReset = { onGroupSearchQueryChange("") },
                        testTagPrefix = "groups",
                    )
                }
            } else {
                items(filteredGroups, key = { "group_${it.id}" }) { g ->
                    val isTagActive = g.id == activeGroupId
                    val isChatActive = g.id in activeSessions
                    val groupNoticeCount = liveNotices.count { it.groupId == g.id }
                    GroupListCard(
                        group = g,
                        isTagActive = isTagActive,
                        isChatActive = isChatActive,
                        groupNoticeCount = groupNoticeCount,
                        onSelectGroup = { onSelectGroup(g) },
                        onOpenChat = { host.groupTarget.value = g.id to g.name },
                        onToggleActiveTag = { host.session.activateGroup(if (isTagActive) null else g.id) },
                        onOpenRoles = { onOpenGroupRoles(g) },
                        onToggleNotices = {
                            runGroupInlineSessionAction(prefUpdateFailedMsg) {
                                host.session.setGroupAcceptNotices(
                                    groupId = g.id,
                                    acceptNotices = !g.acceptNotices,
                                    listInProfile = g.listInProfile,
                                )
                            }
                        },
                    )
                }
            }
        }

        item(key = "notices_section_header") {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.social_info_group_notices_count, liveNotices.size),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                )
                if (groups.size > 1 && liveNotices.isNotEmpty()) {
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = selectedGroupFilter == null,
                            onClick = { onSelectedGroupFilterIdChange(null) },
                            label = { Text(stringResource(R.string.social_info_all)) },
                        )
                        groups.forEach { g ->
                            val count = liveNotices.count { it.groupId == g.id }
                            if (count > 0 || selectedGroupFilter == g.id) {
                                ThemedChip(
                                    selected = selectedGroupFilter == g.id,
                                    onClick = {
                                        onSelectedGroupFilterIdChange(if (selectedGroupFilter == g.id) null else g.id.toString())
                                    },
                                    label = { Text("${g.name} ($count)") },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (filteredLiveNotices.isEmpty()) {
            item(key = "notices_empty") {
                Text(
                    stringResource(R.string.social_info_no_group_notices_received_during),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        } else {
            items(filteredLiveNotices, key = { "notice_${it.id}" }) { notice ->
                GroupNoticeCard(notice = notice, host = host, exportScope = uiScope, showGroupName = true)
            }
        }
    }
}

@Composable
internal fun GroupsDialogsHost(
    host: ViewerHost,
    profiles: Map<UUID, GroupProfile>,
    rolesMap: Map<UUID, List<GroupRoleData>>,
    roleMembersMap: Map<UUID, Map<UUID, Set<UUID>>>,
    membersMap: Map<UUID, GroupMembersState>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean,
    disconnectedMsg: String,
    uiScope: CoroutineScope,
    modals: GroupsModalState,
    onClearSelectedGroup: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    modals.confirmLeave?.let { grp ->
        ThemedDialog(
            title = stringResource(R.string.social_info_leave_group, LocaleFormatters.isolateBidi(grp.name)),
            onDismissRequest = { modals.confirmLeave = null },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.session.leaveGroup(grp.id)
                        modals.confirmLeave = null
                        onClearSelectedGroup()
                    },
                ) { Text(stringResource(R.string.social_chat_leave)) }
            },
            dismissButton = {
                ThemedButton(onClick = { modals.confirmLeave = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
            },
        ) {
            Text(stringResource(R.string.social_info_you_will_forfeit_your_group))
        }
    }

    modals.showPostNoticeFor?.let { grp ->
        PostGroupNoticeDialog(
            host = host,
            group = grp,
            onDismiss = { modals.showPostNoticeFor = null },
        )
    }

    modals.showInviteFor?.let { grp ->
        InviteGroupMemberDialog(
            host = host,
            group = grp,
            roles = rolesMap[grp.id].orEmpty(),
            onDismiss = { modals.showInviteFor = null },
        )
    }

    modals.confirmEject?.let { (grp, member) ->
        val memberName = knownNames[member.agentId]?.ifBlank { null } ?: member.agentId.toString().take(8)
        val failedCopy = stringResource(R.string.group_eject_failed)
        ThemedDialog(
            title = stringResource(R.string.group_eject_confirm_title, LocaleFormatters.isolateBidi(memberName)),
            onDismissRequest = { modals.confirmEject = null },
            confirmButton = {
                ThemedButton(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    onClick = {
                        modals.confirmEject = null
                        modals.ejectError = null
                        uiScope.launch {
                            val ok = runCatching {
                                host.session.ejectGroupMember(grp.id, member.agentId)
                            }.getOrDefault(false)
                            if (!ok) {
                                modals.ejectError = failedCopy
                            }
                        }
                    },
                ) { Text(stringResource(R.string.group_eject_confirm_action)) }
            },
            dismissButton = {
                ThemedButton(onClick = { modals.confirmEject = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.action_cancel)) }
            },
        ) {
            Text(
                stringResource(
                    R.string.group_eject_confirm_body,
                    LocaleFormatters.isolateBidi(memberName),
                    LocaleFormatters.isolateBidi(grp.name),
                ),
            )
        }
    }

    if (modals.showCreateGroup) {
        CreateGroupDialog(
            host = host,
            onDismiss = { modals.showCreateGroup = false },
        )
    }

    modals.pendingTeleportOffer?.let { (prompt, onSend) ->
        HostTeleportMessageDialog(
            host = host,
            prompt = prompt,
            onConfirm = { msg ->
                modals.pendingTeleportOffer = null
                onSend(msg)
            },
            onDismiss = { modals.pendingTeleportOffer = null },
        )
    }

    modals.showEditInfoFor?.let { grp ->
        EditGroupInfoDialog(
            host = host,
            group = grp,
            profile = profiles[grp.id],
            onDismiss = { modals.showEditInfoFor = null },
        )
    }

    modals.roleEditorState?.let { (grp, existingRole) ->
        val grpProfile = profiles[grp.id]
        val grpPowers = grp.groupPowers or (grpProfile?.powersMask ?: 0L)
        val grpOwnerRole = grpProfile?.ownerRole ?: Messages.NULL_UUID
        RoleEditorDialog(
            host = host,
            groupId = grp.id,
            existingRole = existingRole,
            isOwnersRole = existingRole != null && grpOwnerRole != Messages.NULL_UUID && existingRole.roleId == grpOwnerRole,
            effectivePowers = grpPowers,
            onDismiss = { modals.roleEditorState = null },
        )
    }

    modals.confirmDeleteRole?.let { (grp, role) ->
        val grpOwnerRole = profiles[grp.id]?.ownerRole ?: Messages.NULL_UUID
        val deleteRoleRejectedMsg = stringResource(R.string.group_role_delete_rejected)
        val deleteRoleFailedMsg = stringResource(R.string.group_role_delete_failed)
        DeleteRoleConfirmDialog(
            role = role,
            groupName = grp.name.ifBlank { "—" },
            isConnected = isConnected,
            onConfirm = {
                var errorMsg: String? = null
                var deleted = false
                val dispatched = try {
                    runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { errorMsg = it },
                    ) {
                        deleted = host.session.deleteGroupRole(grp.id, role.roleId, grpOwnerRole)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    errorMsg = e.toUserFacingError(ctx, fallbackMessage = deleteRoleFailedMsg)
                    false
                }
                when {
                    !dispatched -> errorMsg ?: disconnectedMsg
                    !deleted -> deleteRoleRejectedMsg
                    else -> null
                }
            },
            onDismiss = { modals.confirmDeleteRole = null },
        )
    }

    modals.assignRolesTarget?.let { (grp, member) ->
        val grpProfile = profiles[grp.id]
        val grpPowers = grp.groupPowers or (grpProfile?.powersMask ?: 0L)
        val grpOwnerRole = grpProfile?.ownerRole ?: Messages.NULL_UUID
        val memberName = knownNames[member.agentId]?.ifBlank { null } ?: member.agentId.toString().take(8)
        val assigned = roleMembersMap[grp.id]?.get(member.agentId).orEmpty()
        val assignRolesRejectedMsg = stringResource(R.string.group_assign_roles_rejected)
        val assignRolesFailedMsg = stringResource(R.string.group_assign_roles_failed)
        AssignMemberRolesDialog(
            member = member,
            memberName = memberName,
            roles = rolesMap[grp.id].orEmpty(),
            initialAssignedRoleIds = assigned,
            ownerRoleId = grpOwnerRole,
            selfId = host.session.selfId ?: Messages.NULL_UUID,
            effectivePowers = grpPowers,
            isConnected = isConnected,
            onSave = { addIds, removeIds ->
                var errorMsg: String? = null
                var applied = false
                val dispatched = try {
                    runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { errorMsg = it },
                    ) {
                        applied = host.session.updateMemberRoles(
                            groupId = grp.id,
                            memberId = member.agentId,
                            addRoleIds = addIds,
                            removeRoleIds = removeIds,
                            ownerRoleId = grpOwnerRole,
                            targetIsOwner = member.isOwner,
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    errorMsg = e.toUserFacingError(ctx, fallbackMessage = assignRolesFailedMsg)
                    false
                }
                when {
                    !dispatched -> errorMsg ?: disconnectedMsg
                    !applied -> assignRolesRejectedMsg
                    else -> null
                }
            },
            onDismiss = { modals.assignRolesTarget = null },
        )
    }

    modals.showAddBanFor?.let { grp ->
        val ownerIds = membersMap[grp.id]?.members?.filter { it.isOwner }?.map { it.agentId }.orEmpty().toSet()
        BanResidentDialog(
            host = host,
            knownNames = knownNames,
            protectedIds = ownerIds + setOfNotNull(host.session.selfId),
            onSelectResident = { targetId, targetName ->
                modals.showAddBanFor = null
                modals.confirmBanTarget = Triple(grp, targetId, targetName)
            },
            onDismiss = { modals.showAddBanFor = null },
        )
    }

    modals.confirmBanTarget?.let { (grp, targetId, targetName) ->
        val banFailedCopy = stringResource(R.string.group_ban_failed)
        val ownerIds = membersMap[grp.id]?.members?.filter { it.isOwner }?.map { it.agentId }.orEmpty().toSet()
        BanConfirmDialog(
            targetName = targetName,
            groupName = grp.name.ifBlank { "—" },
            onConfirm = {
                modals.confirmBanTarget = null
                modals.banActionError = null
                val _ = uiScope.launch {
                    val ok = host.session.banGroupMembers(
                        groupId = grp.id,
                        agentIds = listOf(targetId),
                        protectedOwnerIds = ownerIds,
                    )
                    if (!ok) {
                        modals.banActionError = banFailedCopy
                    }
                }
            },
            onDismiss = { modals.confirmBanTarget = null },
        )
    }
}
