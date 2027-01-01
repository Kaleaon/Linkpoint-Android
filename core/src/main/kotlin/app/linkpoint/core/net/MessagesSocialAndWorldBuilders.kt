package app.linkpoint.core.net

import app.linkpoint.core.model.GroupRoleChange
import app.linkpoint.core.model.GroupRoleUpdateAction
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import java.util.UUID

interface MessagesSocialAndWorldBuilders {
    fun avatarPropertiesRequest(agentId: UUID, sessionId: UUID, avatarId: UUID) = Outgoing(Msg.AvatarPropertiesRequest, Messages.agentData(agentId, sessionId).uuid(avatarId).toByteArray(), true)

    /** Offer a teleport to [targetId]: the simulator turns it into a lure instant message for them. */
    fun startLure(agentId: UUID, sessionId: UUID, targetId: UUID, message: String) = Outgoing(Msg.StartLure, Messages.agentData(agentId, sessionId).u8(0).str1(truncateUtf8Bytes(message, 254)).u8(1).uuid(targetId).toByteArray(), true)

    fun teleportLureRequest(agentId: UUID, sessionId: UUID, lureId: UUID, flags: Long = 0) = Outgoing(Msg.TeleportLureRequest, Messages.agentData(agentId, sessionId).uuid(lureId).u32(flags).toByteArray(), true)

    fun acceptFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID, callingCardFolder: UUID) = Outgoing(Msg.AcceptFriendship, Messages.agentData(agentId, sessionId).uuid(transactionId).u8(1).uuid(callingCardFolder).toByteArray(), true)

    fun declineFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID) = Outgoing(Msg.DeclineFriendship, Messages.agentData(agentId, sessionId).uuid(transactionId).toByteArray(), true)

    /** Terminate a friendship (`TerminateFriendship`, Low 300). */
    fun terminateFriendship(agentId: UUID, sessionId: UUID, exFriendId: UUID): Outgoing = Outgoing(
        Msg.TerminateFriendship,
        Messages.agentData(agentId, sessionId).uuid(exFriendId).toByteArray(),
        true,
    )

    /** Offer a calling card to [destId] (`OfferCallingCard`, Low 301, NotTrusted, Unencoded). */
    fun offerCallingCard(
        agentId: UUID,
        sessionId: UUID,
        destId: UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing = Outgoing(
        Msg.OfferCallingCard,
        Messages.agentData(agentId, sessionId)
            .uuid(destId)
            .uuid(transactionId)
            .toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Accept a calling card offer into [folderId] (`AcceptCallingCard`, Low 302, NotTrusted, Unencoded). */
    fun acceptCallingCard(
        agentId: UUID,
        sessionId: UUID,
        transactionId: UUID,
        folderId: UUID,
    ): Outgoing = Outgoing(
        Msg.AcceptCallingCard,
        Messages.agentData(agentId, sessionId)
            .uuid(transactionId)
            .u8(1)
            .uuid(folderId)
            .toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Decline a calling card offer (`DeclineCallingCard`, Low 303, NotTrusted, Unencoded). */
    fun declineCallingCard(
        agentId: UUID,
        sessionId: UUID,
        transactionId: UUID,
    ): Outgoing = Outgoing(
        Msg.DeclineCallingCard,
        Messages.agentData(agentId, sessionId)
            .uuid(transactionId)
            .toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Grant or revoke online/map/modify rights for a friend (`GrantUserRights`, Low 320). */
    fun grantUserRights(agentId: UUID, sessionId: UUID, friendId: UUID, rightsMask: Int): Outgoing = Outgoing(
        Msg.GrantUserRights,
        Messages.agentData(agentId, sessionId).u8(1).uuid(friendId).s32(rightsMask).toByteArray(),
        true,
    )

    /** Query a friend's global map coordinates (`FindAgent`, Low 256, NotTrusted, Unencoded). */
    fun findAgent(hunterId: UUID, preyId: UUID): Outgoing = Outgoing(
        Msg.FindAgent,
        WireWriter()
            .uuid(hunterId)
            .uuid(preyId)
            .u32(0L) // SpaceIP (IPADDR, filled in by simulator)
            .u8(1) // LocationBlock count
            .f64(0.0) // GlobalX
            .f64(0.0) // GlobalY
            .toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    fun uuidNameRequest(ids: List<UUID>): Outgoing {
        require(ids.size in 1..255) { "1..255 ids per request" }
        val w = WireWriter().u8(ids.size)
        ids.forEach { w.uuid(it) }
        return Outgoing(Msg.UUIDNameRequest, w.toByteArray(), true)
    }

    fun uuidGroupNameRequest(ids: List<UUID>): Outgoing {
        require(ids.size in 1..255) { "1..255 ids per request" }
        val w = WireWriter().u8(ids.size)
        ids.forEach { w.uuid(it) }
        return Outgoing(Msg.UUIDGroupNameRequest, w.toByteArray(), true)
    }

    fun activateGestures(agentId: UUID, sessionId: UUID, gestures: List<Pair<UUID, UUID>>): Outgoing {
        val w = Messages.agentData(agentId, sessionId).u32(0).u8(gestures.size.coerceAtMost(255))
        for ((itemId, assetId) in gestures.take(255)) {
            w.uuid(itemId).uuid(assetId).u32(0)
        }
        return Outgoing(Msg.ActivateGestures, w.toByteArray(), true)
    }

    fun deactivateGestures(agentId: UUID, sessionId: UUID, itemIds: List<UUID>): Outgoing {
        val w = Messages.agentData(agentId, sessionId).u32(0).u8(itemIds.size.coerceAtMost(255))
        for (itemId in itemIds.take(255)) {
            w.uuid(itemId).u32(0)
        }
        return Outgoing(Msg.DeactivateGestures, w.toByteArray(), true)
    }

    /** Atomically start and/or stop multiple avatar animations (`AgentAnimation`, High 5). */
    fun agentAnimations(agentId: UUID, sessionId: UUID, updates: List<Pair<UUID, Boolean>>): Outgoing {
        val batch = updates.take(255)
        val w = Messages.agentData(agentId, sessionId).u8(batch.size)
        for ((animId, start) in batch) {
            w.uuid(animId).bool(start)
        }
        w.u8(0) // PhysicalAvatarEventList
        return Outgoing(Msg.AgentAnimation, w.toByteArray(), true)
    }

    /** Trigger a 3D sound at [position] (`SoundTrigger`, High 29). */
    fun soundTrigger(
        soundId: UUID,
        ownerId: UUID,
        objectId: UUID,
        parentId: UUID,
        regionHandle: Long,
        position: Vec3,
        gain: Float = 1.0f,
    ): Outgoing = Outgoing(
        Msg.SoundTrigger,
        WireWriter()
            .uuid(soundId).uuid(ownerId).uuid(objectId).uuid(parentId)
            .u64(regionHandle).vec3(position.x, position.y, position.z).f32(gain)
            .toByteArray(),
        false,
    )

    /**
     * Submit an in-world abuse/complaint report over UDP (`UserReport`, Low 133, NotTrusted,
     * Zerocoded in `message_template.msg`). Used when `SendUserReportWithScreenshot` is absent or
     * when no screenshot is attached.
     */
    fun userReport(
        agentId: UUID,
        sessionId: UUID,
        reportType: Int,
        category: Int,
        position: Vec3,
        checkFlags: Int = 0,
        screenshotId: UUID = Messages.NULL_UUID,
        objectId: UUID = Messages.NULL_UUID,
        abuserId: UUID = Messages.NULL_UUID,
        abuseRegionName: String = "",
        abuseRegionId: UUID = Messages.NULL_UUID,
        summary: String,
        details: String = "",
        versionString: String = "",
    ): Outgoing = Outgoing(
        Msg.UserReport,
        Messages.agentData(agentId, sessionId)
            .u8(reportType and 0xFF)
            .u8(category and 0xFF)
            .vec3(position.x, position.y, position.z)
            .u8(checkFlags and 0xFF)
            .uuid(screenshotId)
            .uuid(objectId)
            .uuid(abuserId)
            .str1(truncateUtf8Bytes(abuseRegionName, 254))
            .uuid(abuseRegionId)
            .str1(truncateUtf8Bytes(summary, 254))
            .str2(truncateUtf8Bytes(details, 65534))
            .str1(truncateUtf8Bytes(versionString, 254))
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    fun agentSetAppearance(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        size: Vec3? = null,
        visualParams: ByteArray,
        textureEntry: ByteArray = ByteArray(0),
        wearableData: List<Pair<Int, UUID>> = emptyList(),
        hoverZ: Float = 0f,
    ): Outgoing {
        val candidateSize = size ?: VisualParams.computeAvatarSize(visualParams)
        val resolvedSize = if (
            candidateSize.x.isFinite() && candidateSize.x > 0.01f &&
            candidateSize.y.isFinite() && candidateSize.y > 0.01f &&
            candidateSize.z.isFinite() && candidateSize.z > 0.01f
        ) {
            candidateSize
        } else {
            Messages.DEFAULT_AVATAR_BOUNDING_SIZE
        }
        val safeHoverZ = if (hoverZ.isFinite()) hoverZ.coerceIn(-2.0f, 2.0f) else 0f
        val wearableList = wearableData.take(255)
        val count = visualParams.size.coerceAtMost(255)
        val w = Messages.agentData(agentId, sessionId)
            .u32(serialNum)
            .vec3(resolvedSize.x, resolvedSize.y, resolvedSize.z)
            .u8(wearableList.size)
        for ((textureIndex, cacheId) in wearableList) {
            w.uuid(cacheId).u8(textureIndex and 0xFF)
        }
        w.bin2(textureEntry)
            .u8(count)
        for (i in 0 until count) {
            w.u8(visualParams[i].toInt() and 0xFF)
        }
        w.vec3(0f, 0f, safeHoverZ)
        return Outgoing(Msg.AgentSetAppearance, w.toByteArray(), true, zeroCoded = true)
    }

    /** `RebakeAvatarTextures` (Low 87, Trusted, Unencoded): server-to-client request to rebake a texture UUID (also used in tests). */
    fun rebakeAvatarTextures(textureId: UUID): Outgoing = Outgoing(
        Msg.RebakeAvatarTextures,
        WireWriter().uuid(textureId).toByteArray(),
        true,
    )

    fun agentIsNowWearing(
        agentId: UUID,
        sessionId: UUID,
        wearables: List<Pair<UUID, Int>>,
        includeAllSlots: Boolean = false,
    ): Outgoing {
        val list = if (includeAllSlots) {
            val byType = LinkedHashMap<Int, MutableList<UUID>>()
            for ((itemId, wearableType) in wearables) {
                byType.getOrPut(wearableType) { ArrayList() }.add(itemId)
            }
            val standardSlots = WearableType.entries.sortedBy { it.code }.flatMap { type ->
                val items = byType[type.code]
                if (items.isNullOrEmpty()) {
                    listOf(Messages.NULL_UUID to type.code)
                } else {
                    items.map { it to type.code }
                }
            }
            val extraSlots = byType.entries
                .filter { (code, _) -> WearableType.fromCode(code) == null }
                .flatMap { (code, items) -> items.map { it to code } }
            (standardSlots + extraSlots).take(255)
        } else {
            wearables.take(255)
        }
        val w = Messages.agentData(agentId, sessionId).u8(list.size)
        for ((itemId, wearableType) in list) {
            w.uuid(itemId).u8(wearableType and 0xFF)
        }
        return Outgoing(Msg.AgentIsNowWearing, w.toByteArray(), true)
    }

    fun agentWearablesRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.AgentWearablesRequest,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    /**
     * Simulator-only `AgentWearablesUpdate` (Low 382, Trusted, Zerocoded): kept for simulator-side
     * test mocks; clients must transmit `AgentIsNowWearing` (Low 383) instead.
     */
    fun agentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<WornWearable>,
    ): Outgoing {
        val list = wearables.take(255)
        val w = Messages.agentData(agentId, sessionId)
            .u32(serialNum)
            .u8(list.size)
        for (entry in list) {
            w.uuid(entry.itemId)
                .uuid(entry.assetId)
                .u8(entry.wearableType.code and 0xFF)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
    }

    fun agentCachedTexture(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Int,
        wearables: List<Pair<Int, UUID>>,
    ): Outgoing {
        val list = wearables.take(255)
        val w = Messages.agentData(agentId, sessionId).s32(serialNum).u8(list.size)
        for ((wearableIdx, textureId) in list) {
            w.uuid(textureId).u8(wearableIdx and 0xFF)
        }
        return Outgoing(Msg.AgentCachedTexture, w.toByteArray(), true)
    }

    /** `AgentCachedTextureResponse` (Low 385, Trusted, Zerocoded): server-to-client reply with cached bake UUIDs (also used in tests). */
    fun agentCachedTextureResponse(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Int,
        wearables: List<Incoming.CachedTextureEntry>,
    ): Outgoing {
        val list = wearables.take(255)
        val w = Messages.agentData(agentId, sessionId).s32(serialNum).u8(list.size)
        for (entry in list) {
            w.uuid(entry.textureId)
                .u8(entry.textureIndex and 0xFF)
                .str1(entry.hostName.take(254))
        }
        return Outgoing(Msg.AgentCachedTextureResponse, w.toByteArray(), true)
    }

    fun genericMessage(
        agentId: UUID,
        sessionId: UUID,
        method: String,
        params: List<String> = emptyList(),
        invoice: UUID = Messages.NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing {
        val w = Messages.agentData(agentId, sessionId)
            .uuid(transactionId)
            .str1(method.take(254))
            .uuid(invoice)
            .u8(params.size.coerceAtMost(255))
        for (p in params.take(255)) {
            w.str1(p.take(254))
        }
        return Outgoing(Msg.GenericMessage, w.toByteArray(), true)
    }

    fun avatarPropertiesUpdate(
        agentId: UUID,
        sessionId: UUID,
        imageId: UUID,
        flImageId: UUID = Messages.NULL_UUID,
        aboutText: String,
        flAboutText: String = "",
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
        profileUrl: String = "",
    ): Outgoing = Outgoing(
        Msg.AvatarPropertiesUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(Messages.textureIdOrNull(imageId))
            .uuid(Messages.textureIdOrNull(flImageId))
            .str2(aboutText.take(4096))
            .str1(flAboutText.take(254))
            .bool(allowPublish)
            .bool(maturePublish)
            .str1(profileUrl.take(254))
            .toByteArray(),
        true,
    )

    fun avatarNotesUpdate(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        notes: String,
    ): Outgoing = Outgoing(
        Msg.AvatarNotesUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(targetId)
            .str2(notes.take(4096))
            .toByteArray(),
        true,
    )

    fun pickInfoUpdate(
        agentId: UUID,
        sessionId: UUID,
        pickId: UUID,
        creatorId: UUID,
        topPick: Boolean = false,
        parcelId: UUID = Messages.NULL_UUID,
        name: String,
        desc: String,
        snapshotId: UUID = Messages.NULL_UUID,
        posGlobalX: Double,
        posGlobalY: Double,
        posGlobalZ: Double,
        sortOrder: Int = 0,
        enabled: Boolean = true,
    ): Outgoing = Outgoing(
        Msg.PickInfoUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(pickId)
            .uuid(creatorId)
            .bool(topPick)
            .uuid(parcelId)
            .str1(name.take(254))
            .str2(desc.take(4096))
            .uuid(Messages.textureIdOrNull(snapshotId))
            .vec3d(posGlobalX, posGlobalY, posGlobalZ)
            .s32(sortOrder)
            .bool(enabled)
            .toByteArray(),
        true,
    )

    fun pickDelete(agentId: UUID, sessionId: UUID, pickId: UUID): Outgoing = Outgoing(
        Msg.PickDelete,
        Messages.agentData(agentId, sessionId).uuid(pickId).toByteArray(),
        true,
    )

    fun classifiedInfoRequest(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = Outgoing(
        Msg.ClassifiedInfoRequest,
        Messages.agentData(agentId, sessionId).uuid(classifiedId).toByteArray(),
        true,
    )

    fun classifiedInfoUpdate(
        agentId: UUID,
        sessionId: UUID,
        classifiedId: UUID,
        category: Long = 1L,
        name: String,
        desc: String,
        parcelId: UUID = Messages.NULL_UUID,
        parentEstate: Long = 0L,
        snapshotId: UUID = Messages.NULL_UUID,
        posGlobalX: Double,
        posGlobalY: Double,
        posGlobalZ: Double,
        classifiedFlags: Int = 0,
        priceForListing: Int = 50,
    ): Outgoing = Outgoing(
        Msg.ClassifiedInfoUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(classifiedId)
            .u32(category)
            .str1(name.take(254))
            .str2(desc.take(4096))
            .uuid(parcelId)
            .u32(parentEstate)
            .uuid(Messages.textureIdOrNull(snapshotId))
            .vec3d(posGlobalX, posGlobalY, posGlobalZ)
            .u8(classifiedFlags and 0xFF)
            .s32(priceForListing)
            .toByteArray(),
        true,
    )

    fun classifiedDelete(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = Outgoing(
        Msg.ClassifiedDelete,
        Messages.agentData(agentId, sessionId).uuid(classifiedId).toByteArray(),
        true,
    )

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
