package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun GroupsListAndNoticesView(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeSessions: Set<UUID>,
    groupChat: Map<UUID, List<GroupChatEntry>>,
    liveNotices: List<GroupNotice>,
    chatUnread: ChatUnreadState,
    unreadGroupNotices: Map<UUID, Int>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    groupSearchQuery: String,
    onGroupSearchQueryChange: (String) -> Unit,
    groupSortMode: GroupListSortMode,
    onGroupSortModeChange: (GroupListSortMode) -> Unit,
    onSelectGroup: (GroupInfo) -> Unit,
    onOpenGroupRoles: (GroupInfo) -> Unit,
    onSwitchTitle: () -> Unit,
    digestTotalCount: Int,
    digestUnreadCount: Int,
    digestAttachmentCount: Int,
    onOpenNoticesDigest: () -> Unit,
    prefUpdateFailedMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    modals: GroupsModalState,
) {
    val canSetGroup = rememberRlvaCanSetGroup(host)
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
                    onClearActiveGroup = { val _ = host.session.activateGroup(null) },
                    canSetGroup = canSetGroup,
                    onSwitchTitle = onSwitchTitle,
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
                        memberCount = profiles[g.id]?.memberCount,
                        charter = profiles[g.id]?.charter,
                        roleTitle = resolveGroupRoleTitle(g.id, titlesMap, profiles),
                        unreadNoticeCount = unreadGroupNotices[g.id] ?: 0,
                        onSelectGroup = { onSelectGroup(g) },
                        onOpenChat = { host.groupTarget.value = g.id to g.name },
                        onToggleActiveTag = { val _ = host.session.activateGroup(if (isTagActive) null else g.id) },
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
                        canSetGroup = canSetGroup,
                    )
                }
            }
        }

        item(key = "notices_digest_banner") {
            ThemedCard(
                onClick = onOpenNoticesDigest,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("groups_notices_digest_banner"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.GroupNotice,
                        contentDescription = null,
                        tint = contentCs.primary,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.group_notices_digest_banner_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.primary,
                        )
                        Text(
                            text = if (digestTotalCount > 0) {
                                pluralStringResource(
                                    FeatureSocialR.plurals.group_notices_digest_banner_summary,
                                    digestTotalCount,
                                    digestTotalCount,
                                    digestUnreadCount,
                                    digestAttachmentCount,
                                )
                            } else {
                                stringResource(FeatureSocialR.string.group_notices_digest_banner_empty)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    ThemedButton(
                        onClick = onOpenNoticesDigest,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_open_notices_digest_button"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.group_notices_digest_banner_action))
                    }
                }
            }
        }
    }
}

@Composable
fun GroupsDialogsHost(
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
    val ctx = LocalContext.current
    val canSetGroup = rememberRlvaCanSetGroup(host)
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    modals.confirmLeave?.let { grp ->
        val leaveBlockedByRlva = !canSetGroup && grp.id == activeGroupId
        ThemedDialog(
            title = stringResource(FeatureSocialR.string.social_info_leave_group, LocaleFormatters.isolateBidi(grp.name)),
            onDismissRequest = { modals.confirmLeave = null },
            confirmButton = {
                ThemedButton(
                    enabled = !leaveBlockedByRlva,
                    onClick = {
                        host.session.leaveGroup(grp.id)
                        modals.confirmLeave = null
                        onClearSelectedGroup()
                    },
                    modifier = Modifier.testTag("group_leave_confirm_button"),
                ) { Text(stringResource(FeatureSocialR.string.social_chat_leave)) }
            },
            dismissButton = {
                ThemedButton(onClick = { modals.confirmLeave = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(UiComponentsR.string.action_cancel)) }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                Text(stringResource(FeatureSocialR.string.social_info_you_will_forfeit_your_group))
                if (leaveBlockedByRlva) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_leave_dialog_rlva_lock"),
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
                            text = stringResource(FeatureSocialR.string.social_rlva_leave_active_group_locked),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.tertiary,
                        )
                    }
                }
            }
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
        val failedCopy = stringResource(FeatureSocialR.string.group_eject_failed)
        ThemedDialog(
            title = stringResource(FeatureSocialR.string.group_eject_confirm_title, LocaleFormatters.isolateBidi(memberName)),
            onDismissRequest = { modals.confirmEject = null },
            confirmButton = {
                val frostedCs = MaterialTheme.colorScheme
                ThemedButton(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = frostedCs.error,
                        contentColor = frostedCs.onError,
                    ),
                    onClick = {
                        modals.confirmEject = null
                        modals.ejectError = null
                        uiScope.launch {
                            val ok = runCatchingCancellable {
                                host.session.ejectGroupMember(grp.id, member.agentId)
                            }.getOrDefault(false)
                            if (!ok) {
                                modals.ejectError = failedCopy
                            }
                        }
                    },
                ) { Text(stringResource(FeatureSocialR.string.group_eject_confirm_action)) }
            },
            dismissButton = {
                ThemedButton(onClick = { modals.confirmEject = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(UiComponentsR.string.action_cancel)) }
            },
        ) {
            Text(
                stringResource(
                    FeatureSocialR.string.group_eject_confirm_body,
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
        val deleteRoleRejectedMsg = stringResource(FeatureSocialR.string.group_role_delete_rejected)
        val deleteRoleFailedMsg = stringResource(FeatureSocialR.string.group_role_delete_failed)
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
        val assignRolesRejectedMsg = stringResource(FeatureSocialR.string.group_assign_roles_rejected)
        val assignRolesFailedMsg = stringResource(FeatureSocialR.string.group_assign_roles_failed)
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
        val banFailedCopy = stringResource(FeatureSocialR.string.group_ban_failed)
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

    modals.confirmBulkEject?.let { req ->
        val ejectFailedCopy = stringResource(FeatureSocialR.string.group_eject_failed)
        val ownerIds = membersMap[req.group.id]?.members?.filter { it.isOwner }?.map { it.agentId }.orEmpty().toSet()
        BulkMemberSafetyConfirmDialog(
            actionKind = BulkMemberActionKind.EJECT,
            groupName = req.group.name.ifBlank { "—" },
            selectedCount = req.memberIds.size,
            skippedProtectedCount = req.skippedProtectedCount,
            onConfirm = {
                modals.confirmBulkEject = null
                modals.ejectError = null
                val _ = uiScope.launch {
                    val result = try {
                        host.session.ejectGroupMembers(
                            groupId = req.group.id,
                            ejecteeIds = req.memberIds,
                            protectedOwnerIds = ownerIds,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                    if (result == null) {
                        modals.ejectError = ejectFailedCopy
                    } else if (result.failedIds.isNotEmpty()) {
                        modals.ejectError = ctx.resources.getQuantityString(
                            FeatureSocialR.plurals.group_bulk_eject_partial_failure,
                            result.failedIds.size,
                            result.failedIds.size,
                            result.ejectedIds.size,
                        )
                    }
                    req.onCompleted()
                }
            },
            onDismiss = { modals.confirmBulkEject = null },
        )
    }

    modals.confirmBulkBan?.let { req ->
        val banFailedCopy = stringResource(FeatureSocialR.string.group_ban_failed)
        val ownerIds = membersMap[req.group.id]?.members?.filter { it.isOwner }?.map { it.agentId }.orEmpty().toSet()
        BulkMemberSafetyConfirmDialog(
            actionKind = BulkMemberActionKind.BAN,
            groupName = req.group.name.ifBlank { "—" },
            selectedCount = req.memberIds.size,
            skippedProtectedCount = req.skippedProtectedCount,
            onConfirm = {
                modals.confirmBulkBan = null
                modals.banActionError = null
                val _ = uiScope.launch {
                    val ok = try {
                        host.session.banGroupMembers(
                            groupId = req.group.id,
                            agentIds = req.memberIds,
                            protectedOwnerIds = ownerIds,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        false
                    }
                    if (!ok) {
                        modals.banActionError = banFailedCopy
                    }
                    req.onCompleted()
                }
            },
            onDismiss = { modals.confirmBulkBan = null },
        )
    }

    modals.bulkAssignRolesTarget?.let { req ->
        val grpProfile = profiles[req.group.id]
        val grpPowers = req.group.groupPowers or (grpProfile?.powersMask ?: 0L)
        val grpOwnerRole = grpProfile?.ownerRole ?: Messages.NULL_UUID
        val ownerIds = membersMap[req.group.id]?.members?.filter { it.isOwner }?.map { it.agentId }.orEmpty().toSet()
        val assignRolesRejectedMsg = stringResource(FeatureSocialR.string.group_assign_roles_rejected)
        val assignRolesFailedMsg = stringResource(FeatureSocialR.string.group_assign_roles_failed)
        BulkAssignRolesDialog(
            memberCount = req.memberIds.size,
            roles = rolesMap[req.group.id].orEmpty(),
            ownerRoleId = grpOwnerRole,
            effectivePowers = grpPowers,
            isConnected = isConnected,
            onApply = { addIds, removeIds ->
                var errorMsg: String? = null
                var updatedCount = 0
                var failedCount = 0
                val dispatched = try {
                    runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { errorMsg = it },
                    ) {
                        val result = host.session.updateMembersRoles(
                            groupId = req.group.id,
                            memberIds = req.memberIds,
                            addRoleIds = addIds,
                            removeRoleIds = removeIds,
                            ownerRoleId = grpOwnerRole,
                            protectedOwnerIds = ownerIds,
                        )
                        updatedCount = result.appliedMemberCount
                        failedCount = (result.requestedMemberCount - result.appliedMemberCount - result.skippedOwnerRoleProtectionCount)
                            .coerceAtLeast(0)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    errorMsg = e.toUserFacingError(ctx, fallbackMessage = assignRolesFailedMsg)
                    false
                }
                when {
                    !dispatched -> errorMsg ?: disconnectedMsg

                    failedCount > 0 -> ctx.resources.getQuantityString(
                        FeatureSocialR.plurals.group_bulk_roles_partial_failure,
                        failedCount,
                        failedCount,
                        updatedCount,
                    )

                    updatedCount == 0 -> assignRolesRejectedMsg

                    else -> {
                        req.onCompleted()
                        null
                    }
                }
            },
            onDismiss = { modals.bulkAssignRolesTarget = null },
        )
    }
}
