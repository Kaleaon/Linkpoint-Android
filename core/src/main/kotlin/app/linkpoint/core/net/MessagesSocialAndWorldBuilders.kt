package app.linkpoint.core.net

import app.linkpoint.core.model.GroupRoleChange
import app.linkpoint.core.model.GroupRoleUpdateAction
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import java.util.UUID

internal fun Messages.removeTaskInventoryImpl(agentId: UUID, sessionId: UUID, localId: Long, itemId: UUID): Outgoing = Outgoing(
    Msg.RemoveTaskInventory,
    agentData(agentId, sessionId).u32(localId).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.moveTaskInventoryImpl(agentId: UUID, sessionId: UUID, folderId: UUID, localId: Long, itemId: UUID): Outgoing = Outgoing(
    Msg.MoveTaskInventory,
    agentData(agentId, sessionId).uuid(folderId).u32(localId).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.getScriptRunningImpl(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = Outgoing(
    Msg.GetScriptRunning,
    agentData(agentId, sessionId).uuid(objectId).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.setScriptRunningImpl(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID, running: Boolean): Outgoing = Outgoing(
    Msg.SetScriptRunning,
    agentData(agentId, sessionId).uuid(objectId).uuid(itemId).bool(running).toByteArray(),
    true,
)

internal fun Messages.scriptResetImpl(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = Outgoing(
    Msg.ScriptReset,
    agentData(agentId, sessionId).uuid(objectId).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.agentSetAppearanceImpl(
    agentId: UUID,
    sessionId: UUID,
    serialNum: Long,
    size: Vec3?,
    visualParams: ByteArray,
    textureEntry: ByteArray,
    wearableData: List<Pair<Int, UUID>>,
    hoverZ: Float,
): Outgoing {
    val candidateSize = size ?: VisualParams.computeAvatarSize(visualParams)
    val resolvedSize = if (
        candidateSize.x.isFinite() && candidateSize.x > 0.01f &&
        candidateSize.y.isFinite() && candidateSize.y > 0.01f &&
        candidateSize.z.isFinite() && candidateSize.z > 0.01f
    ) {
        candidateSize
    } else {
        DEFAULT_AVATAR_BOUNDING_SIZE
    }
    val safeHoverZ = if (hoverZ.isFinite()) hoverZ.coerceIn(-2.0f, 2.0f) else 0f
    val wearableList = wearableData.take(255)
    val count = visualParams.size.coerceAtMost(255)
    val w = agentData(agentId, sessionId)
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

internal fun Messages.rebakeAvatarTexturesImpl(textureId: UUID): Outgoing = Outgoing(
    Msg.RebakeAvatarTextures,
    WireWriter().uuid(textureId).toByteArray(),
    true,
)

internal fun Messages.agentIsNowWearingImpl(
    agentId: UUID,
    sessionId: UUID,
    wearables: List<Pair<UUID, Int>>,
    includeAllSlots: Boolean,
): Outgoing {
    val list = if (includeAllSlots) {
        val byType = LinkedHashMap<Int, MutableList<UUID>>()
        for ((itemId, wearableType) in wearables) {
            byType.getOrPut(wearableType) { ArrayList() }.add(itemId)
        }
        val standardSlots = WearableType.entries.sortedBy { it.code }.flatMap { type ->
            val items = byType[type.code]
            if (items.isNullOrEmpty()) {
                listOf(NULL_UUID to type.code)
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
    val w = agentData(agentId, sessionId).u8(list.size)
    for ((itemId, wearableType) in list) {
        w.uuid(itemId).u8(wearableType and 0xFF)
    }
    return Outgoing(Msg.AgentIsNowWearing, w.toByteArray(), true)
}

internal fun Messages.linkInventoryItemImpl(
    agentId: UUID,
    sessionId: UUID,
    folderId: UUID,
    oldItemId: UUID,
    assetType: Int,
    invType: Int,
    name: String,
    description: String,
    callbackId: Long,
    transactionId: UUID,
): Outgoing = Outgoing(
    Msg.LinkInventoryItem,
    agentData(agentId, sessionId)
        .u32(callbackId)
        .uuid(folderId)
        .uuid(transactionId)
        .uuid(oldItemId)
        .u8(assetType and 0xFF)
        .u8(invType and 0xFF)
        .str1(truncateUtf8Bytes(name, 254))
        .str1(truncateUtf8Bytes(description, 254))
        .toByteArray(),
    true,
)

internal fun Messages.agentWearablesRequestImpl(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
    Msg.AgentWearablesRequest,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.agentWearablesUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    serialNum: Long,
    wearables: List<WornWearable>,
): Outgoing {
    val list = wearables.take(255)
    val w = agentData(agentId, sessionId)
        .u32(serialNum)
        .u8(list.size)
    for (entry in list) {
        w.uuid(entry.itemId)
            .uuid(entry.assetId)
            .u8(entry.wearableType.code and 0xFF)
    }
    return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
}

internal fun Messages.agentCachedTextureImpl(
    agentId: UUID,
    sessionId: UUID,
    serialNum: Int,
    wearables: List<Pair<Int, UUID>>,
): Outgoing {
    val list = wearables.take(255)
    val w = agentData(agentId, sessionId).s32(serialNum).u8(list.size)
    for ((wearableIdx, textureId) in list) {
        w.uuid(textureId).u8(wearableIdx and 0xFF)
    }
    return Outgoing(Msg.AgentCachedTexture, w.toByteArray(), true)
}

internal fun Messages.agentCachedTextureResponseImpl(
    agentId: UUID,
    sessionId: UUID,
    serialNum: Int,
    wearables: List<Incoming.CachedTextureEntry>,
): Outgoing {
    val list = wearables.take(255)
    val w = agentData(agentId, sessionId).s32(serialNum).u8(list.size)
    for (entry in list) {
        w.uuid(entry.textureId)
            .u8(entry.textureIndex and 0xFF)
            .str1(entry.hostName.take(254))
    }
    return Outgoing(Msg.AgentCachedTextureResponse, w.toByteArray(), true)
}

internal fun Messages.genericMessageImpl(
    agentId: UUID,
    sessionId: UUID,
    method: String,
    params: List<String>,
    invoice: UUID,
    transactionId: UUID,
): Outgoing {
    val w = agentData(agentId, sessionId)
        .uuid(transactionId)
        .str1(method.take(254))
        .uuid(invoice)
        .u8(params.size.coerceAtMost(255))
    for (p in params.take(255)) {
        w.str1(p.take(254))
    }
    return Outgoing(Msg.GenericMessage, w.toByteArray(), true)
}

internal fun Messages.avatarPropertiesUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    imageId: UUID,
    flImageId: UUID,
    aboutText: String,
    flAboutText: String,
    allowPublish: Boolean,
    maturePublish: Boolean,
    profileUrl: String,
): Outgoing = Outgoing(
    Msg.AvatarPropertiesUpdate,
    agentData(agentId, sessionId)
        .uuid(textureIdOrNull(imageId))
        .uuid(textureIdOrNull(flImageId))
        .str2(aboutText.take(4096))
        .str1(flAboutText.take(254))
        .bool(allowPublish)
        .bool(maturePublish)
        .str1(profileUrl.take(254))
        .toByteArray(),
    true,
)

internal fun Messages.avatarNotesUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    targetId: UUID,
    notes: String,
): Outgoing = Outgoing(
    Msg.AvatarNotesUpdate,
    agentData(agentId, sessionId)
        .uuid(targetId)
        .str2(notes.take(4096))
        .toByteArray(),
    true,
)

internal fun Messages.pickInfoUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    pickId: UUID,
    creatorId: UUID,
    topPick: Boolean,
    parcelId: UUID,
    name: String,
    desc: String,
    snapshotId: UUID,
    posGlobalX: Double,
    posGlobalY: Double,
    posGlobalZ: Double,
    sortOrder: Int,
    enabled: Boolean,
): Outgoing = Outgoing(
    Msg.PickInfoUpdate,
    agentData(agentId, sessionId)
        .uuid(pickId)
        .uuid(creatorId)
        .bool(topPick)
        .uuid(parcelId)
        .str1(name.take(254))
        .str2(desc.take(4096))
        .uuid(textureIdOrNull(snapshotId))
        .vec3d(posGlobalX, posGlobalY, posGlobalZ)
        .s32(sortOrder)
        .bool(enabled)
        .toByteArray(),
    true,
)

internal fun Messages.pickDeleteImpl(agentId: UUID, sessionId: UUID, pickId: UUID): Outgoing = Outgoing(
    Msg.PickDelete,
    agentData(agentId, sessionId).uuid(pickId).toByteArray(),
    true,
)

internal fun Messages.classifiedInfoRequestImpl(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = Outgoing(
    Msg.ClassifiedInfoRequest,
    agentData(agentId, sessionId).uuid(classifiedId).toByteArray(),
    true,
)

internal fun Messages.classifiedInfoUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    classifiedId: UUID,
    category: Long,
    name: String,
    desc: String,
    parcelId: UUID,
    parentEstate: Long,
    snapshotId: UUID,
    posGlobalX: Double,
    posGlobalY: Double,
    posGlobalZ: Double,
    classifiedFlags: Int,
    priceForListing: Int,
): Outgoing = Outgoing(
    Msg.ClassifiedInfoUpdate,
    agentData(agentId, sessionId)
        .uuid(classifiedId)
        .u32(category)
        .str1(name.take(254))
        .str2(desc.take(4096))
        .uuid(parcelId)
        .u32(parentEstate)
        .uuid(textureIdOrNull(snapshotId))
        .vec3d(posGlobalX, posGlobalY, posGlobalZ)
        .u8(classifiedFlags and 0xFF)
        .s32(priceForListing)
        .toByteArray(),
    true,
)

internal fun Messages.classifiedDeleteImpl(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = Outgoing(
    Msg.ClassifiedDelete,
    agentData(agentId, sessionId).uuid(classifiedId).toByteArray(),
    true,
)

internal fun Messages.parcelDeedToGroupImpl(agentId: UUID, sessionId: UUID, groupId: UUID, localId: Int): Outgoing = Outgoing(
    Msg.ParcelDeedToGroup,
    agentData(agentId, sessionId).uuid(groupId).s32(localId).toByteArray(),
    true,
)

internal fun Messages.parcelBuyImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Int,
    price: Int,
    area: Int,
    groupId: UUID,
    finalBuy: Boolean,
    isGroupOwned: Boolean,
    removeContribution: Boolean,
): Outgoing = Outgoing(
    Msg.ParcelBuy,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .bool(finalBuy)
        .bool(isGroupOwned)
        .bool(removeContribution)
        .s32(localId)
        .s32(area)
        .s32(price)
        .toByteArray(),
    true,
)

internal fun Messages.parcelBuyPassImpl(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
    Msg.ParcelBuyPass,
    agentData(agentId, sessionId).s32(localId).toByteArray(),
    true,
)

internal fun Messages.parcelReclaimImpl(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
    Msg.ParcelReclaim,
    agentData(agentId, sessionId).s32(localId).toByteArray(),
    true,
)

internal fun Messages.parcelReleaseImpl(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
    Msg.ParcelRelease,
    agentData(agentId, sessionId).s32(localId).toByteArray(),
    true,
)

internal fun Messages.parcelPropertiesRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    sequenceId: Int,
    west: Float,
    south: Float,
    east: Float,
    north: Float,
    snapSelection: Boolean,
): Outgoing = Outgoing(
    Msg.ParcelPropertiesRequest,
    agentData(agentId, sessionId)
        .s32(sequenceId)
        .f32(ParcelSelectionBounds.snapCoordinate(west))
        .f32(ParcelSelectionBounds.snapCoordinate(south))
        .f32(ParcelSelectionBounds.snapCoordinate(east))
        .f32(ParcelSelectionBounds.snapCoordinate(north))
        .bool(snapSelection)
        .toByteArray(),
    true,
)

internal fun Messages.parcelDivideImpl(
    agentId: UUID,
    sessionId: UUID,
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): Outgoing = Outgoing(
    Msg.ParcelDivide,
    agentData(agentId, sessionId)
        .f32(ParcelSelectionBounds.snapCoordinate(west))
        .f32(ParcelSelectionBounds.snapCoordinate(south))
        .f32(ParcelSelectionBounds.snapCoordinate(east))
        .f32(ParcelSelectionBounds.snapCoordinate(north))
        .toByteArray(),
    true,
)

internal fun Messages.parcelJoinImpl(
    agentId: UUID,
    sessionId: UUID,
    west: Float,
    south: Float,
    east: Float,
    north: Float,
): Outgoing = Outgoing(
    Msg.ParcelJoin,
    agentData(agentId, sessionId)
        .f32(ParcelSelectionBounds.snapCoordinate(west))
        .f32(ParcelSelectionBounds.snapCoordinate(south))
        .f32(ParcelSelectionBounds.snapCoordinate(east))
        .f32(ParcelSelectionBounds.snapCoordinate(north))
        .toByteArray(),
    true,
)

internal fun Messages.requestRegionInfoImpl(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
    Msg.RequestRegionInfo,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.estateCovenantRequestImpl(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
    Msg.EstateCovenantRequest,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.landStatRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    reportType: LandStatReportType,
    requestFlags: Long,
    filter: String,
    parcelLocalId: Int,
): Outgoing = Outgoing(
    Msg.LandStatRequest,
    agentData(agentId, sessionId)
        .u32(reportType.code)
        .u32(requestFlags)
        .str1(filter.take(254))
        .s32(parcelLocalId)
        .toByteArray(),
    true,
)

internal fun Messages.estateOwnerMessageImpl(
    agentId: UUID,
    sessionId: UUID,
    method: String,
    params: List<String>,
    invoice: UUID,
    transactionId: UUID,
): Outgoing {
    val w = agentData(agentId, sessionId)
        .uuid(transactionId)
        .str1(truncateUtf8Bytes(method, 254))
        .uuid(invoice)
        .u8(params.size.coerceAtMost(255))
    for (p in params.take(255)) {
        w.str1(truncateUtf8Bytes(p, 254))
    }
    return Outgoing(Msg.EstateOwnerMessage, w.toByteArray(), true)
}

internal fun Messages.ejectUserImpl(
    agentId: UUID,
    sessionId: UUID,
    targetId: UUID,
    banFromParcel: Boolean,
): Outgoing = Outgoing(
    Msg.EjectUser,
    agentData(agentId, sessionId)
        .uuid(targetId)
        .u32(if (banFromParcel) 1L else 0L)
        .toByteArray(),
    true,
)

internal fun Messages.freezeUserImpl(
    agentId: UUID,
    sessionId: UUID,
    targetId: UUID,
    unfreeze: Boolean,
): Outgoing = Outgoing(
    Msg.FreezeUser,
    agentData(agentId, sessionId)
        .uuid(targetId)
        .u32(if (unfreeze) 1L else 0L)
        .toByteArray(),
    true,
)

internal fun Messages.activateGroupImpl(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
    Msg.ActivateGroup,
    agentData(agentId, sessionId).uuid(groupId).toByteArray(),
    true,
)

internal fun Messages.groupProfileRequestImpl(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
    Msg.GroupProfileRequest,
    agentData(agentId, sessionId).uuid(groupId).toByteArray(),
    true,
)

internal fun Messages.groupNoticesListRequestImpl(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
    Msg.GroupNoticesListRequest,
    agentData(agentId, sessionId).uuid(groupId).toByteArray(),
    true,
)

internal fun Messages.groupNoticeRequestImpl(agentId: UUID, sessionId: UUID, noticeId: UUID): Outgoing = Outgoing(
    Msg.GroupNoticeRequest,
    agentData(agentId, sessionId).uuid(noticeId).toByteArray(),
    true,
)

internal fun Messages.joinGroupRequestImpl(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
    Msg.JoinGroupRequest,
    agentData(agentId, sessionId).uuid(groupId).toByteArray(),
    true,
)

internal fun Messages.leaveGroupRequestImpl(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = Outgoing(
    Msg.LeaveGroupRequest,
    agentData(agentId, sessionId).uuid(groupId).toByteArray(),
    true,
)

internal fun Messages.setGroupContributionImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    contribution: Int,
): Outgoing = Outgoing(
    Msg.SetGroupContribution,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .s32(contribution.coerceAtLeast(0))
        .toByteArray(),
    reliable = true,
    zeroCoded = false,
)

internal fun Messages.groupAccountSummaryRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
    intervalDays: Int,
    currentInterval: Int,
): Outgoing = Outgoing(
    Msg.GroupAccountSummaryRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .s32(intervalDays)
        .s32(currentInterval)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.groupAccountDetailsRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
    intervalDays: Int,
    currentInterval: Int,
): Outgoing = Outgoing(
    Msg.GroupAccountDetailsRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .s32(intervalDays)
        .s32(currentInterval)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.groupAccountTransactionsRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
    intervalDays: Int,
    currentInterval: Int,
): Outgoing = Outgoing(
    Msg.GroupAccountTransactionsRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .s32(intervalDays)
        .s32(currentInterval)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.setGroupAcceptNoticesImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    acceptNotices: Boolean,
    listInProfile: Boolean,
): Outgoing = Outgoing(
    Msg.SetGroupAcceptNotices,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .bool(acceptNotices)
        .bool(listInProfile)
        .toByteArray(),
    true,
)

internal fun Messages.groupTitlesRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
): Outgoing = Outgoing(
    Msg.GroupTitlesRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .toByteArray(),
    true,
)

internal fun Messages.groupTitleUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    titleRoleId: UUID,
): Outgoing = Outgoing(
    Msg.GroupTitleUpdate,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(titleRoleId)
        .toByteArray(),
    true,
)

internal fun Messages.groupMembersRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
): Outgoing = Outgoing(
    Msg.GroupMembersRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .toByteArray(),
    true,
)

internal fun Messages.groupRoleDataRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
): Outgoing = Outgoing(
    Msg.GroupRoleDataRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .toByteArray(),
    true,
)

internal fun Messages.inviteGroupRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    invites: List<Pair<UUID, UUID>>,
): Outgoing {
    require(invites.size in 1..255) { "Invite count must be between 1 and 255" }
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .u8(invites.size)
    invites.forEach { (inviteeId, roleId) ->
        w.uuid(inviteeId).uuid(roleId)
    }
    return Outgoing(Msg.InviteGroupRequest, w.toByteArray(), true)
}

internal fun Messages.ejectGroupMemberRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    ejecteeIds: List<UUID>,
): Outgoing {
    require(ejecteeIds.size in 1..255) { "Eject count must be between 1 and 255" }
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .u8(ejecteeIds.size)
    ejecteeIds.forEach { w.uuid(it) }
    return Outgoing(Msg.EjectGroupMemberRequest, w.toByteArray(), true)
}

internal fun Messages.createGroupRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    name: String,
    charter: String,
    showInList: Boolean,
    insigniaId: UUID,
    membershipFee: Int,
    openEnrollment: Boolean,
    allowPublish: Boolean,
    maturePublish: Boolean,
): Outgoing {
    val cleanName = name.trim()
    require(cleanName.isNotEmpty()) { "Group name must not be empty" }
    return Outgoing(
        Msg.CreateGroupRequest,
        agentData(agentId, sessionId)
            .str1(cleanName.take(254))
            .str2(charter.take(1024))
            .bool(showInList)
            .uuid(textureIdOrNull(insigniaId))
            .s32(membershipFee.coerceAtLeast(0))
            .bool(openEnrollment)
            .bool(allowPublish)
            .bool(maturePublish)
            .toByteArray(),
        true,
    )
}

internal fun Messages.updateGroupInfoImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    charter: String,
    showInList: Boolean,
    insigniaId: UUID,
    membershipFee: Int,
    openEnrollment: Boolean,
    allowPublish: Boolean,
    maturePublish: Boolean,
): Outgoing = Outgoing(
    Msg.UpdateGroupInfo,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .str2(charter.take(1024))
        .bool(showInList)
        .uuid(textureIdOrNull(insigniaId))
        .s32(membershipFee.coerceAtLeast(0))
        .bool(openEnrollment)
        .bool(allowPublish)
        .bool(maturePublish)
        .toByteArray(),
    true,
)

internal fun Messages.groupRoleChangesImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    changes: List<GroupRoleChange>,
): Outgoing {
    require(changes.size in 1..255) { "Role change count must be between 1 and 255" }
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .u8(changes.size)
    changes.forEach { change ->
        w.uuid(change.roleId)
            .uuid(change.memberId)
            .u32(if (change.add) 0L else 1L)
    }
    return Outgoing(Msg.GroupRoleChanges, w.toByteArray(), true)
}

internal fun Messages.groupRoleMembersRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    requestId: UUID,
): Outgoing = Outgoing(
    Msg.GroupRoleMembersRequest,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(requestId)
        .toByteArray(),
    true,
)

internal fun Messages.groupRoleUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    actions: List<GroupRoleUpdateAction>,
): Outgoing {
    require(actions.size in 1..255) { "Role update action count must be between 1 and 255" }
    val w = agentData(agentId, sessionId)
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

internal fun Messages.packetAckImpl(sequences: List<Int>): Outgoing {
    require(sequences.size in 1..255)
    val w = WireWriter().u8(sequences.size)
    sequences.forEach { w.u32(it.toLong() and 0xFFFFFFFFL) }
    return Outgoing(Msg.PacketAck, w.toByteArray(), false)
}

internal fun Messages.bulkUpdateInventoryImpl(
    agentId: UUID,
    transactionId: UUID,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    callbackIds: List<Long>,
): Outgoing {
    require(folders.size <= 255) { "BulkUpdateInventory supports at most 255 folders per packet" }
    require(items.size <= 255) { "BulkUpdateInventory supports at most 255 items per packet" }
    val w = WireWriter()
        .uuid(agentId)
        .uuid(transactionId)
        .u8(folders.size)
    for (folder in folders) {
        w.uuid(folder.id)
            .uuid(folder.parentId ?: NULL_UUID)
            .u8(folder.typeDefault and 0xFF)
            .str1(truncateUtf8Bytes(folder.name, 254))
    }
    w.u8(items.size)
    for ((index, item) in items.withIndex()) {
        val callbackId = callbackIds.getOrElse(index) { 0L }
        val crc = if (item.crc32 != 0L) item.crc32 else item.computeCrc32()
        w.uuid(item.id)
            .u32(callbackId)
            .uuid(item.parentId)
            .uuid(item.creatorId)
            .uuid(item.ownerId)
            .uuid(item.groupId)
            .u32(item.baseMask)
            .u32(item.ownerMask)
            .u32(item.groupMask)
            .u32(item.everyoneMask)
            .u32(item.nextOwnerMask)
            .bool(item.groupOwned)
            .uuid(item.assetId ?: NULL_UUID)
            .u8(item.assetType and 0xFF)
            .u8(item.invType and 0xFF)
            .u32(item.flags.toLong() and 0xFFFFFFFFL)
            .u8(item.saleType and 0xFF)
            .s32(item.salePrice)
            .str1(truncateUtf8Bytes(item.name, 254))
            .str1(truncateUtf8Bytes(item.description, 254))
            .s32(item.creationDate)
            .u32(crc)
    }
    return Outgoing(Msg.BulkUpdateInventory, w.toByteArray(), true)
}

internal fun Messages.bulkUpdateInventoryChunksImpl(
    agentId: UUID,
    transactionId: UUID,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    maxDatagramBytes: Int,
): List<Outgoing> {
    if (folders.isEmpty() && items.isEmpty()) return emptyList()
    val budget = maxDatagramBytes.coerceAtLeast(700)
    // 6-byte PacketCodec header + 4-byte Low message number + 32-byte AgentData + 2 count bytes.
    val fixedOverhead = 10 + 34
    val packets = ArrayList<Outgoing>()
    var batchFolders = ArrayList<InventoryFolder>()
    var batchItems = ArrayList<InventoryItem>()
    var currentBytes = fixedOverhead

    fun flush() {
        if (batchFolders.isEmpty() && batchItems.isEmpty()) return
        packets += bulkUpdateInventory(
            agentId = agentId,
            transactionId = transactionId,
            folders = batchFolders,
            items = batchItems,
        )
        batchFolders = ArrayList()
        batchItems = ArrayList()
        currentBytes = fixedOverhead
    }

    for (folder in folders) {
        val nameBytes = truncateUtf8Bytes(folder.name, 254).toByteArray(Charsets.UTF_8).size
        val entryBytes = 35 + nameBytes
        if ((batchFolders.isNotEmpty() || batchItems.isNotEmpty()) &&
            (batchFolders.size >= 255 || currentBytes + entryBytes > budget)
        ) {
            flush()
        }
        batchFolders += folder
        currentBytes += entryBytes
    }

    for (item in items) {
        val nameBytes = truncateUtf8Bytes(item.name, 254).toByteArray(Charsets.UTF_8).size
        val descBytes = truncateUtf8Bytes(item.description, 254).toByteArray(Charsets.UTF_8).size
        val entryBytes = 144 + nameBytes + descBytes
        if ((batchFolders.isNotEmpty() || batchItems.isNotEmpty()) &&
            (batchItems.size >= 255 || currentBytes + entryBytes > budget)
        ) {
            flush()
        }
        batchItems += item
        currentBytes += entryBytes
    }

    flush()
    return packets
}

internal fun Messages.parseGotoUrlPayloadImpl(message: String, binaryBucket: ByteArray): Pair<String, String> {
    val bucketUrl = binaryBucket.toString(Charsets.UTF_8).trimEnd('\u0000').trim()
    if (bucketUrl.isNotEmpty()) {
        return message.trim() to bucketUrl
    }
    val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    val match = urlRegex.find(message)
    if (match != null) {
        val extracted = match.value.trimEnd('.', ',', ';', ')')
        val prompt = message.removeRange(match.range).trim()
        return prompt to extracted
    }
    return message.trim() to ""
}

internal fun Messages.simStatsImpl(
    regionX: Long,
    regionY: Long,
    regionFlags: Long,
    objectCapacity: Long,
    stats: Map<Int, Float>,
): Outgoing {
    val entries = stats.entries.take(255)
    val w = WireWriter()
        .u32(regionX)
        .u32(regionY)
        .u32(regionFlags)
        .u32(objectCapacity)
        .u8(entries.size)
    for ((statId, statValue) in entries) {
        w.u32(statId.toLong() and 0xFFFF_FFFFL)
        w.f32(statValue)
    }
    return Outgoing(Msg.SimStats, w.toByteArray(), reliable = false)
}
