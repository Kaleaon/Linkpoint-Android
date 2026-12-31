package app.linkpoint.core.net

import app.linkpoint.core.model.GroupRoleChange
import app.linkpoint.core.model.GroupRoleUpdateAction
import java.util.UUID

interface MessagesGroupBuilders {
    fun activateGroup(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
        Msg.ActivateGroup,
        Messages.agentData(agentId, sessionId).uuid(groupId).toByteArray(),
        true,
    )

    fun groupProfileRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
        Msg.GroupProfileRequest,
        Messages.agentData(agentId, sessionId).uuid(groupId).toByteArray(),
        true,
    )

    fun groupNoticesListRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
        Msg.GroupNoticesListRequest,
        Messages.agentData(agentId, sessionId).uuid(groupId).toByteArray(),
        true,
    )

    fun groupNoticeRequest(agentId: UUID, sessionId: UUID, noticeId: UUID): Outgoing = Outgoing(
        Msg.GroupNoticeRequest,
        Messages.agentData(agentId, sessionId).uuid(noticeId).toByteArray(),
        true,
    )

    fun joinGroupRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
        Msg.JoinGroupRequest,
        Messages.agentData(agentId, sessionId).uuid(groupId).toByteArray(),
        true,
    )

    fun leaveGroupRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
        Msg.LeaveGroupRequest,
        Messages.agentData(agentId, sessionId).uuid(groupId).toByteArray(),
        true,
    )

    /** Update the resident's square-meter land tier contribution to [groupId] (`SetGroupContribution`, Low 369). */
    fun setGroupContribution(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        contribution: Int,
    ): Outgoing = Outgoing(
        Msg.SetGroupContribution,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .s32(contribution.coerceAtLeast(0))
            .toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Request weekly group L$ planning summary (`GroupAccountSummaryRequest`, Low 353). */
    fun groupAccountSummaryRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = Outgoing(
        Msg.GroupAccountSummaryRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .s32(intervalDays)
            .s32(currentInterval)
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request itemized group L$ accounting details (`GroupAccountDetailsRequest`, Low 355). */
    fun groupAccountDetailsRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = Outgoing(
        Msg.GroupAccountDetailsRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .s32(intervalDays)
            .s32(currentInterval)
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request group L$ sales and payout transactions (`GroupAccountTransactionsRequest`, Low 357). */
    fun groupAccountTransactionsRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = Outgoing(
        Msg.GroupAccountTransactionsRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .s32(intervalDays)
            .s32(currentInterval)
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Update whether the resident receives group notices and lists this group in their profile (`SetGroupAcceptNotices`, Low 370). */
    fun setGroupAcceptNotices(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        acceptNotices: Boolean,
        listInProfile: Boolean,
    ): Outgoing = Outgoing(
        Msg.SetGroupAcceptNotices,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .bool(acceptNotices)
            .bool(listInProfile)
            .toByteArray(),
        true,
    )

    /** Request the list of role titles available to this resident in [groupId] (`GroupTitlesRequest`, Low 375). */
    fun groupTitlesRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = Outgoing(
        Msg.GroupTitlesRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .toByteArray(),
        true,
    )

    /** Switch the resident's active role title within [groupId] (`GroupTitleUpdate`, Low 377). */
    fun groupTitleUpdate(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        titleRoleId: UUID,
    ): Outgoing = Outgoing(
        Msg.GroupTitleUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(titleRoleId)
            .toByteArray(),
        true,
    )

    /** Request the member roster of [groupId] (`GroupMembersRequest`, Low 366). */
    fun groupMembersRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = Outgoing(
        Msg.GroupMembersRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .toByteArray(),
        true,
    )

    /** Request the role definitions of [groupId] (`GroupRoleDataRequest`, Low 371). */
    fun groupRoleDataRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = Outgoing(
        Msg.GroupRoleDataRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .toByteArray(),
        true,
    )

    /** Invite one or more residents to [groupId] with assigned role IDs (`InviteGroupRequest`, Low 349). */
    fun inviteGroupRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        invites: List<Pair<UUID, UUID>>,
    ): Outgoing {
        require(invites.size in 1..255) { "Invite count must be between 1 and 255" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(invites.size)
        invites.forEach { (inviteeId, roleId) ->
            w.uuid(inviteeId).uuid(roleId)
        }
        return Outgoing(Msg.InviteGroupRequest, w.toByteArray(), true)
    }

    /** Eject one or more members from [groupId] (`EjectGroupMemberRequest`, Low 345). */
    fun ejectGroupMemberRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        ejecteeIds: List<UUID>,
    ): Outgoing {
        require(ejecteeIds.size in 1..255) { "Eject count must be between 1 and 255" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(ejecteeIds.size)
        ejecteeIds.forEach { w.uuid(it) }
        return Outgoing(Msg.EjectGroupMemberRequest, w.toByteArray(), true)
    }

    /** Create a new group (`CreateGroupRequest`, Low 339). */
    fun createGroupRequest(
        agentId: UUID,
        sessionId: UUID,
        name: String,
        charter: String = "",
        showInList: Boolean = true,
        insigniaId: UUID = Messages.NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): Outgoing {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Group name must not be empty" }
        return Outgoing(
            Msg.CreateGroupRequest,
            Messages.agentData(agentId, sessionId)
                .str1(cleanName.take(254))
                .str2(charter.take(1024))
                .bool(showInList)
                .uuid(Messages.textureIdOrNull(insigniaId))
                .s32(membershipFee.coerceAtLeast(0))
                .bool(openEnrollment)
                .bool(allowPublish)
                .bool(maturePublish)
                .toByteArray(),
            true,
        )
    }

    /** Update group charter, insignia, fee, and enrollment flags (`UpdateGroupInfo`, Low 341). */
    fun updateGroupInfo(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        charter: String,
        showInList: Boolean,
        insigniaId: UUID = Messages.NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): Outgoing = Outgoing(
        Msg.UpdateGroupInfo,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .str2(charter.take(1024))
            .bool(showInList)
            .uuid(Messages.textureIdOrNull(insigniaId))
            .s32(membershipFee.coerceAtLeast(0))
            .bool(openEnrollment)
            .bool(allowPublish)
            .bool(maturePublish)
            .toByteArray(),
        true,
    )

    /** Add or remove members from group roles (`GroupRoleChanges`, Low 342). */
    fun groupRoleChanges(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        changes: List<GroupRoleChange>,
    ): Outgoing {
        require(changes.size in 1..255) { "Role change count must be between 1 and 255" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(changes.size)
        changes.forEach { change ->
            w.uuid(change.roleId)
                .uuid(change.memberId)
                .u32(if (change.add) 0L else 1L)
        }
        return Outgoing(Msg.GroupRoleChanges, w.toByteArray(), true)
    }

    /** Request the role-to-member mappings of [groupId] (`GroupRoleMembersRequest`, Low 373). */
    fun groupRoleMembersRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = Outgoing(
        Msg.GroupRoleMembersRequest,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(requestId)
            .toByteArray(),
        true,
    )

    /** Create, update, or delete one or more roles in [groupId] (`GroupRoleUpdate`, Low 378). */
    fun groupRoleUpdate(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        actions: List<GroupRoleUpdateAction>,
    ): Outgoing {
        require(actions.size in 1..255) { "Role update action count must be between 1 and 255" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(actions.size)
        actions.forEach { action ->
            w.uuid(action.roleId)
                .str1(action.name.take(254))
                .str1(action.description.take(254))
                .str1(action.title.take(254))
                .u64(action.powers)
                .u8(action.updateType.code)
        }
        return Outgoing(Msg.GroupRoleUpdate, w.toByteArray(), true)
    }
}
