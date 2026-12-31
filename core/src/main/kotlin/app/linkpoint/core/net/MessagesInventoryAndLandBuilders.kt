package app.linkpoint.core.net

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import java.util.UUID

internal fun Messages.transferRequestImpl(
    transferId: UUID,
    channelType: Int,
    sourceType: Int,
    priority: Float,
    params: ByteArray,
): Outgoing = Outgoing(
    Msg.TransferRequest,
    WireWriter()
        .uuid(transferId)
        .s32(channelType)
        .s32(sourceType)
        .f32(priority)
        .bin2(params)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.transferAssetRequestImpl(
    transferId: UUID,
    assetId: UUID,
    assetType: Int,
    priority: Float,
): Outgoing = transferRequest(
    transferId = transferId,
    channelType = TRANSFER_CHANNEL_ASSET,
    sourceType = TRANSFER_SOURCE_ASSET,
    priority = priority,
    params = WireWriter().uuid(assetId).s32(assetType).toByteArray(),
)

internal fun Messages.transferSimInvItemRequestImpl(
    transferId: UUID,
    agentId: UUID,
    sessionId: UUID,
    ownerId: UUID,
    taskId: UUID,
    itemId: UUID,
    assetId: UUID,
    assetType: Int,
    priority: Float,
): Outgoing = transferRequest(
    transferId = transferId,
    channelType = TRANSFER_CHANNEL_ASSET,
    sourceType = TRANSFER_SOURCE_SIM_INV_ITEM,
    priority = priority,
    params = WireWriter()
        .uuid(agentId)
        .uuid(sessionId)
        .uuid(ownerId)
        .uuid(taskId)
        .uuid(itemId)
        .uuid(assetId)
        .s32(assetType)
        .toByteArray(),
)

internal fun Messages.transferAbortImpl(
    transferId: UUID,
    channelType: Int,
): Outgoing = Outgoing(
    Msg.TransferAbort,
    WireWriter()
        .uuid(transferId)
        .s32(channelType)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.transferInfoImpl(
    transferId: UUID,
    channelType: Int,
    targetType: Int,
    status: Int,
    size: Int,
    params: ByteArray,
): Outgoing = Outgoing(
    Msg.TransferInfo,
    WireWriter()
        .uuid(transferId)
        .s32(channelType)
        .s32(targetType)
        .s32(status)
        .s32(size)
        .bin2(params)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.transferPacketImpl(
    transferId: UUID,
    channelType: Int,
    packet: Int,
    status: Int,
    data: ByteArray,
): Outgoing = Outgoing(
    Msg.TransferPacket,
    WireWriter()
        .uuid(transferId)
        .s32(channelType)
        .s32(packet)
        .s32(status)
        .bin2(data)
        .toByteArray(),
    reliable = true,
)

internal fun Messages.requestImageImpl(
    agentId: UUID,
    sessionId: UUID,
    imageId: UUID,
    discardLevel: Int,
    downloadPriority: Float,
    packet: Long,
    type: Int,
): Outgoing = Outgoing(
    Msg.RequestImage,
    agentData(agentId, sessionId)
        .u8(1)
        .uuid(imageId)
        .u8(discardLevel and 0xFF)
        .f32(downloadPriority)
        .u32(packet)
        .u8(type and 0xFF)
        .toByteArray(),
    reliable = true,
)

internal fun Messages.imageDataImpl(
    imageId: UUID,
    codec: Int,
    size: Long,
    packets: Int,
    data: ByteArray,
): Outgoing = Outgoing(
    Msg.ImageData,
    WireWriter()
        .uuid(imageId)
        .u8(codec and 0xFF)
        .u32(size)
        .u16(packets)
        .bin2(data)
        .toByteArray(),
    reliable = true,
)

internal fun Messages.imagePacketImpl(
    imageId: UUID,
    packet: Int,
    data: ByteArray,
): Outgoing = Outgoing(
    Msg.ImagePacket,
    WireWriter()
        .uuid(imageId)
        .u16(packet)
        .bin2(data)
        .toByteArray(),
    reliable = true,
)

internal fun Messages.imageNotInDatabaseImpl(imageId: UUID): Outgoing = Outgoing(
    Msg.ImageNotInDatabase,
    WireWriter().uuid(imageId).toByteArray(),
    reliable = true,
)

internal fun Messages.uuidNameRequestImpl(ids: List<UUID>): Outgoing {
    require(ids.size in 1..255) { "1..255 ids per request" }
    val w = WireWriter().u8(ids.size)
    ids.forEach { w.uuid(it) }
    return Outgoing(Msg.UUIDNameRequest, w.toByteArray(), true)
}

internal fun Messages.uuidGroupNameRequestImpl(ids: List<UUID>): Outgoing {
    require(ids.size in 1..255) { "1..255 ids per request" }
    val w = WireWriter().u8(ids.size)
    ids.forEach { w.uuid(it) }
    return Outgoing(Msg.UUIDGroupNameRequest, w.toByteArray(), true)
}

internal fun Messages.mapBlockRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    minX: Int,
    maxX: Int,
    minY: Int,
    maxY: Int,
    flags: Long,
    estateId: Long,
    godlike: Boolean,
): Outgoing = Outgoing(
    Msg.MapBlockRequest,
    agentData(agentId, sessionId)
        .u32(flags)
        .u32(estateId)
        .bool(godlike)
        .u16(minX.coerceIn(0, 65535))
        .u16(maxX.coerceIn(0, 65535))
        .u16(minY.coerceIn(0, 65535))
        .u16(maxY.coerceIn(0, 65535))
        .toByteArray(),
    true,
)

internal fun Messages.mapItemRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    itemType: Int,
    regionHandle: Long,
    flags: Long,
    estateId: Long,
    godlike: Boolean,
): Outgoing = Outgoing(
    Msg.MapItemRequest,
    agentData(agentId, sessionId)
        .u32(flags)
        .u32(estateId)
        .bool(godlike)
        .u32(itemType.toLong() and 0xFFFFFFFFL)
        .u64(regionHandle)
        .toByteArray(),
    true,
)

internal fun Messages.parcelInfoRequestImpl(agentId: UUID, sessionId: UUID, parcelId: UUID): Outgoing = Outgoing(
    Msg.ParcelInfoRequest,
    agentData(agentId, sessionId).uuid(parcelId).toByteArray(),
    true,
)

internal fun Messages.eventInfoRequestImpl(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
    Msg.EventInfoRequest,
    agentData(agentId, sessionId).u32(eventId).toByteArray(),
    true,
)

internal fun Messages.teleportLocationRequestImpl(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) = Outgoing(
    Msg.TeleportLocationRequest,
    agentData(agentId, sessionId).u64(regionHandle).vec3(x, y, z).vec3(0f, 1f, 0f).toByteArray(),
    true,
)

internal fun Messages.activateGesturesImpl(agentId: UUID, sessionId: UUID, gestures: List<Pair<UUID, UUID>>): Outgoing {
    val w = agentData(agentId, sessionId).u32(0).u8(gestures.size.coerceAtMost(255))
    for ((itemId, assetId) in gestures.take(255)) {
        w.uuid(itemId).uuid(assetId).u32(0)
    }
    return Outgoing(Msg.ActivateGestures, w.toByteArray(), true)
}

internal fun Messages.deactivateGesturesImpl(agentId: UUID, sessionId: UUID, itemIds: List<UUID>): Outgoing {
    val w = agentData(agentId, sessionId).u32(0).u8(itemIds.size.coerceAtMost(255))
    for (itemId in itemIds.take(255)) {
        w.uuid(itemId).u32(0)
    }
    return Outgoing(Msg.DeactivateGestures, w.toByteArray(), true)
}

internal fun Messages.agentAnimationsImpl(agentId: UUID, sessionId: UUID, updates: List<Pair<UUID, Boolean>>): Outgoing {
    val batch = updates.take(255)
    val w = agentData(agentId, sessionId).u8(batch.size)
    for ((animId, start) in batch) {
        w.uuid(animId).bool(start)
    }
    w.u8(0) // PhysicalAvatarEventList
    return Outgoing(Msg.AgentAnimation, w.toByteArray(), true)
}

internal fun Messages.soundTriggerImpl(
    soundId: UUID,
    ownerId: UUID,
    objectId: UUID,
    parentId: UUID,
    regionHandle: Long,
    position: Vec3,
    gain: Float,
): Outgoing = Outgoing(
    Msg.SoundTrigger,
    WireWriter()
        .uuid(soundId).uuid(ownerId).uuid(objectId).uuid(parentId)
        .u64(regionHandle).vec3(position.x, position.y, position.z).f32(gain)
        .toByteArray(),
    false,
)

internal fun Messages.userReportImpl(
    agentId: UUID,
    sessionId: UUID,
    reportType: Int,
    category: Int,
    position: Vec3,
    checkFlags: Int,
    screenshotId: UUID,
    objectId: UUID,
    abuserId: UUID,
    abuseRegionName: String,
    abuseRegionId: UUID,
    summary: String,
    details: String,
    versionString: String,
): Outgoing = Outgoing(
    Msg.UserReport,
    agentData(agentId, sessionId)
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

internal fun Messages.placesQueryImpl(
    agentId: UUID,
    sessionId: UUID,
    queryId: UUID,
    transactionId: UUID,
    queryText: String,
    queryFlags: Long,
    category: Int,
    simName: String,
): Outgoing = Outgoing(
    Msg.PlacesQuery,
    agentData(agentId, sessionId)
        .uuid(queryId)
        .uuid(transactionId)
        .str1(queryText.take(254))
        .u32(queryFlags)
        .u8(category and 0xFF)
        .str1(simName.take(254))
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.dirPlacesQueryImpl(
    agentId: UUID,
    sessionId: UUID,
    queryId: UUID,
    queryText: String,
    queryFlags: Long,
    category: Int,
    simName: String,
    queryStart: Int,
) = Outgoing(
    Msg.DirPlacesQuery,
    agentData(agentId, sessionId)
        .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).u8(category and 0xFF)
        .str1(simName.take(254)).s32(queryStart).toByteArray(),
    true,
)

internal fun Messages.dirFindQueryImpl(
    agentId: UUID,
    sessionId: UUID,
    queryId: UUID,
    queryText: String,
    queryFlags: Long,
    queryStart: Int,
) = Outgoing(
    Msg.DirFindQuery,
    agentData(agentId, sessionId)
        .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).s32(queryStart).toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.dirClassifiedQueryImpl(
    agentId: UUID,
    sessionId: UUID,
    queryId: UUID,
    queryText: String,
    queryFlags: Long,
    category: Long,
    queryStart: Int,
) = Outgoing(
    Msg.DirClassifiedQuery,
    agentData(agentId, sessionId)
        .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).u32(category).s32(queryStart).toByteArray(),
    true,
)

internal fun Messages.dirLandQueryImpl(
    agentId: UUID,
    sessionId: UUID,
    queryId: UUID,
    queryFlags: Long,
    searchType: Long,
    price: Int,
    area: Int,
    queryStart: Int,
) = Outgoing(
    Msg.DirLandQuery,
    agentData(agentId, sessionId)
        .uuid(queryId)
        .u32(queryFlags)
        .u32(searchType)
        .s32(price)
        .s32(area)
        .s32(queryStart)
        .toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.parcelPropertiesUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Int,
    updateFlags: Long,
    parcelFlags: Long,
    salePrice: Int,
    name: String,
    description: String,
    musicUrl: String,
    mediaUrl: String,
    mediaId: UUID,
    mediaAutoScale: Boolean,
    groupId: UUID,
    passPrice: Int,
    passHours: Float,
    landingType: Int,
    userLocation: Vec3,
    userLookAt: Vec3,
    authBuyerId: UUID,
    category: Int,
    snapshotId: UUID,
) = Outgoing(
    Msg.ParcelPropertiesUpdate,
    agentData(agentId, sessionId)
        .s32(localId)
        .u32(updateFlags)
        .u32(parcelFlags)
        .s32(salePrice)
        .str1(name.take(63))
        .str1(description.take(254))
        .str1(musicUrl.take(254))
        .str1(mediaUrl.take(254))
        .uuid(textureIdOrNull(mediaId)) // MediaID
        .u8(if (mediaAutoScale) 1 else 0)
        .uuid(groupId)
        .s32(passPrice)
        .f32(passHours)
        .u8(category and 0xFF) // Category
        .uuid(authBuyerId) // AuthBuyerID
        .uuid(textureIdOrNull(snapshotId)) // SnapshotID
        .vec3(userLocation.x, userLocation.y, userLocation.z) // UserLocation
        .vec3(userLookAt.x, userLookAt.y, userLookAt.z) // UserLookAt
        .u8(landingType)
        .toByteArray(),
    true,
)

internal fun Messages.parcelObjectOwnersRequestImpl(agentId: UUID, sessionId: UUID, localId: Int) = Outgoing(
    Msg.ParcelObjectOwnersRequest,
    agentData(agentId, sessionId).s32(localId).toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.parcelDwellRequestImpl(agentId: UUID, sessionId: UUID, localId: Int, parcelId: UUID) = Outgoing(
    Msg.ParcelDwellRequest,
    agentData(agentId, sessionId).s32(localId).uuid(parcelId).toByteArray(),
    reliable = true,
    zeroCoded = false,
)

internal fun Messages.parcelSetOtherCleanTimeImpl(agentId: UUID, sessionId: UUID, localId: Int, otherCleanTime: Int) = Outgoing(
    Msg.ParcelSetOtherCleanTime,
    agentData(agentId, sessionId).s32(localId).s32(otherCleanTime.coerceAtLeast(0)).toByteArray(),
    reliable = true,
    zeroCoded = true,
)

internal fun Messages.parcelAccessListRequestImpl(agentId: UUID, sessionId: UUID, localId: Int, flags: Long, sequenceId: Int) = Outgoing(
    Msg.ParcelAccessListRequest,
    agentData(agentId, sessionId).s32(sequenceId).u32(flags).s32(localId).toByteArray(),
    true,
)

internal fun Messages.parcelAccessListUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Int,
    flags: Long,
    entries: List<ParcelAccessEntry>,
): Outgoing {
    val w = agentData(agentId, sessionId)
        .u32(flags).s32(localId).uuid(UUID.randomUUID()).s32(1).s32(1)
        .u8(entries.size.coerceAtMost(255))
    for (e in entries.take(255)) {
        w.uuid(e.agentId).s32(e.time).u32(e.flags)
    }
    return Outgoing(Msg.ParcelAccessListUpdate, w.toByteArray(), true)
}

internal fun Messages.parcelReturnObjectsImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Int,
    returnType: Long,
    ownerIds: List<UUID>,
    taskIds: List<UUID>,
): Outgoing {
    val w = agentData(agentId, sessionId).s32(localId).u32(returnType)
    w.u8(ownerIds.size.coerceAtMost(255))
    for (id in ownerIds.take(255)) w.uuid(id)
    w.u8(taskIds.size.coerceAtMost(255))
    for (id in taskIds.take(255)) w.uuid(id)
    return Outgoing(Msg.ParcelReturnObjects, w.toByteArray(), true)
}

internal fun Messages.modifyLandImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Int,
    action: Int,
    brushSize: Int,
    seconds: Float,
    height: Float,
    west: Float,
    south: Float,
    east: Float,
    north: Float,
) = Outgoing(
    Msg.ModifyLand,
    agentData(agentId, sessionId)
        .u8(action).u8(brushSize.coerceIn(0, 2)).f32(seconds).f32(height)
        .u8(1).s32(localId).f32(west).f32(south).f32(east).f32(north)
        .u8(1).f32((brushSize + 1) * 2f)
        .toByteArray(),
    true,
)

internal fun Messages.undoLandImpl(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
    Msg.UndoLand,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.createInventoryFolderImpl(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int) = Outgoing(
    Msg.CreateInventoryFolder,
    agentData(agentId, sessionId).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
    true,
)

internal fun Messages.updateInventoryFolderImpl(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int) = Outgoing(
    Msg.UpdateInventoryFolder,
    agentData(agentId, sessionId).u8(1).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
    true,
)

internal fun Messages.moveInventoryFolderImpl(agentId: UUID, sessionId: UUID, folderId: UUID, newParentId: UUID) = Outgoing(
    Msg.MoveInventoryFolder,
    agentData(agentId, sessionId).bool(true).u8(1).uuid(folderId).uuid(newParentId).toByteArray(),
    true,
)

internal fun Messages.removeInventoryFolderImpl(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
    Msg.RemoveInventoryFolder,
    agentData(agentId, sessionId).u8(1).uuid(folderId).toByteArray(),
    true,
)

internal fun Messages.moveInventoryItemImpl(agentId: UUID, sessionId: UUID, itemId: UUID, newFolderId: UUID, newName: String) = Outgoing(
    Msg.MoveInventoryItem,
    agentData(agentId, sessionId).bool(true).u8(1).uuid(itemId).uuid(newFolderId).str1(truncateUtf8Bytes(newName, 63)).toByteArray(),
    true,
)

internal fun Messages.updateInventoryItemImpl(
    agentId: UUID,
    sessionId: UUID,
    item: InventoryItem,
    transactionId: UUID,
    callbackId: Long,
): Outgoing {
    val crc = item.computeCrc32()
    return Outgoing(
        Msg.UpdateInventoryItem,
        agentData(agentId, sessionId)
            .uuid(transactionId)
            .u8(1)
            .uuid(item.id)
            .uuid(item.parentId)
            .u32(callbackId)
            .uuid(item.creatorId)
            .uuid(item.ownerId)
            .uuid(item.groupId)
            .u32(item.baseMask)
            .u32(item.ownerMask)
            .u32(item.groupMask)
            .u32(item.everyoneMask)
            .u32(item.nextOwnerMask)
            .bool(item.groupOwned)
            .uuid(transactionId)
            .u8(item.assetType and 0xFF)
            .u8(item.invType and 0xFF)
            .u32(item.flags.toLong() and 0xFFFFFFFFL)
            .u8(item.saleType and 0xFF)
            .s32(item.salePrice)
            .str1(truncateUtf8Bytes(item.name, 63))
            .str1(truncateUtf8Bytes(item.description, 127))
            .s32(item.creationDate)
            .u32(crc)
            .toByteArray(),
        true,
    )
}

internal fun Messages.updateCreateInventoryItemImpl(
    agentId: UUID,
    simApproved: Boolean,
    transactionId: UUID,
    items: List<InventoryItem>,
    callbackIds: List<Long>,
): Outgoing {
    val itemChunk = items.take(255)
    val w = WireWriter()
        .uuid(agentId)
        .bool(simApproved)
        .uuid(transactionId)
        .u8(itemChunk.size)
    for ((index, item) in itemChunk.withIndex()) {
        val callbackId = callbackIds.getOrElse(index) { 0L }
        w.uuid(item.id)
            .uuid(item.parentId)
            .u32(callbackId)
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
            .str1(truncateUtf8Bytes(item.name, 63))
            .str1(truncateUtf8Bytes(item.description, 127))
            .s32(item.creationDate)
            .u32(item.effectiveCrc32)
    }
    return Outgoing(Msg.UpdateCreateInventoryItem, w.toByteArray(), true)
}

internal fun Messages.copyInventoryFromNotecardImpl(
    agentId: UUID,
    sessionId: UUID,
    notecardItemId: UUID,
    itemId: UUID,
    folderId: UUID,
    objectId: UUID,
): Outgoing = Outgoing(
    Msg.CopyInventoryFromNotecard,
    agentData(agentId, sessionId)
        .uuid(notecardItemId)
        .uuid(objectId)
        .u8(1)
        .uuid(itemId)
        .uuid(folderId)
        .toByteArray(),
    true,
)

internal fun Messages.copyInventoryItemImpl(
    agentId: UUID,
    sessionId: UUID,
    oldItemId: UUID,
    newFolderId: UUID,
    newName: String,
    oldAgentId: UUID,
    callbackId: Long,
) = Outgoing(
    Msg.CopyInventoryItem,
    agentData(agentId, sessionId)
        .u8(1)
        .u32(callbackId)
        .uuid(oldAgentId)
        .uuid(oldItemId)
        .uuid(newFolderId)
        .str1(truncateUtf8Bytes(newName, 63))
        .toByteArray(),
    true,
)

internal fun Messages.removeInventoryItemImpl(agentId: UUID, sessionId: UUID, itemId: UUID) = Outgoing(
    Msg.RemoveInventoryItem,
    agentData(agentId, sessionId).u8(1).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.purgeInventoryDescendentsImpl(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
    Msg.PurgeInventoryDescendents,
    agentData(agentId, sessionId).uuid(folderId).toByteArray(),
    true,
)

internal fun Messages.fetchInventoryDescendentsImpl(
    agentId: UUID,
    sessionId: UUID,
    folderId: UUID,
    ownerId: UUID,
    sortOrder: Int,
    fetchFolders: Boolean,
    fetchItems: Boolean,
) = Outgoing(
    Msg.FetchInventoryDescendents,
    agentData(agentId, sessionId)
        .uuid(folderId)
        .uuid(ownerId)
        .s32(sortOrder)
        .bool(fetchFolders)
        .bool(fetchItems)
        .toByteArray(),
    true,
)

internal fun Messages.inventoryDescendentsImpl(
    folderId: UUID,
    ownerId: UUID,
    version: Int,
    descendents: Int,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
): Outgoing {
    val w = WireWriter()
        .uuid(folderId)
        .uuid(ownerId)
        .s32(version)
        .s32(descendents)
    val folderChunk = folders.take(255)
    w.u8(folderChunk.size)
    for (f in folderChunk) {
        w.uuid(f.id)
            .uuid(f.parentId ?: NULL_UUID)
            .u8(f.typeDefault and 0xFF)
            .str1(truncateUtf8Bytes(f.name, 63))
    }
    val itemChunk = items.take(255)
    w.u8(itemChunk.size)
    for (item in itemChunk) {
        w.uuid(item.id)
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
            .str1(truncateUtf8Bytes(item.name, 63))
            .str1(truncateUtf8Bytes(item.description, 127))
            .s32(item.creationDate)
            .u32(item.crc32)
    }
    return Outgoing(Msg.InventoryDescendents, w.toByteArray(), true)
}

internal fun Messages.inventoryDescendentsChunksImpl(
    folderId: UUID,
    ownerId: UUID,
    version: Int,
    descendents: Int,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    maxDatagramBytes: Int,
): List<Outgoing> {
    if (folders.isEmpty() && items.isEmpty()) {
        return listOf(
            inventoryDescendents(
                folderId = folderId,
                ownerId = ownerId,
                version = version,
                descendents = descendents,
                folders = emptyList(),
                items = emptyList(),
            ),
        )
    }
    val budget = maxDatagramBytes.coerceAtLeast(512)
    // 6-byte PacketCodec header + 4-byte Low message number + 40-byte AgentData + 2 count bytes.
    val fixedOverhead = 10 + 42
    val packets = ArrayList<Outgoing>()
    var batchFolders = ArrayList<InventoryFolder>()
    var batchItems = ArrayList<InventoryItem>()
    var currentBytes = fixedOverhead

    fun flush() {
        if (batchFolders.isEmpty() && batchItems.isEmpty()) return
        packets += inventoryDescendents(
            folderId = folderId,
            ownerId = ownerId,
            version = version,
            descendents = descendents,
            folders = batchFolders,
            items = batchItems,
        )
        batchFolders = ArrayList()
        batchItems = ArrayList()
        currentBytes = fixedOverhead
    }

    for (folder in folders) {
        val nameBytes = truncateUtf8Bytes(folder.name, 63).toByteArray(Charsets.UTF_8).size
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
        val nameBytes = truncateUtf8Bytes(item.name, 63).toByteArray(Charsets.UTF_8).size
        val descBytes = truncateUtf8Bytes(item.description, 127).toByteArray(Charsets.UTF_8).size
        val entryBytes = 140 + nameBytes + descBytes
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

internal fun Messages.objectBuyImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    saleType: Int,
    salePrice: Int,
    categoryId: UUID,
    groupId: UUID,
): Outgoing = Outgoing(
    Msg.ObjectBuy,
    agentData(agentId, sessionId)
        .uuid(groupId)
        .uuid(categoryId)
        .u8(1)
        .u32(localId)
        .u8(saleType and 0xFF)
        .s32(salePrice)
        .toByteArray(),
    true,
)

internal fun Messages.objectNameImpl(agentId: UUID, sessionId: UUID, localId: Long, name: String): Outgoing = Outgoing(
    Msg.ObjectName,
    agentData(agentId, sessionId).u8(1).u32(localId).str1(name.take(63)).toByteArray(),
    true,
)

internal fun Messages.objectDescriptionImpl(agentId: UUID, sessionId: UUID, localId: Long, description: String): Outgoing = Outgoing(
    Msg.ObjectDescription,
    agentData(agentId, sessionId).u8(1).u32(localId).str1(description.take(127)).toByteArray(),
    true,
)

internal fun Messages.objectShapeImpl(agentId: UUID, sessionId: UUID, localId: Long, params: PrimParams): Outgoing {
    val pathBegin = (params.pathBegin / 0.00002f).toInt().coerceIn(0, 50000)
    val pathEnd = (50000 - (params.pathEnd / 0.00002f).toInt()).coerceIn(0, 50000)
    val pathScaleX = (200 - (params.pathScaleX * 100f).toInt()).coerceIn(0, 200)
    val pathScaleY = (200 - (params.pathScaleY * 100f).toInt()).coerceIn(0, 200)
    val pathShearX = (params.shearX * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathShearY = (params.shearY * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathTwist = (params.twist * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathTwistBegin = (params.twistBegin * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathRadiusOffset = (params.radiusOffset * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathTaperX = (params.taperX * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathTaperY = (params.taperY * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val pathRevolutions = (((params.revolutions - 1f) / 0.015f).toInt()).coerceIn(0, 255)
    val pathSkew = (params.skew * 100f).toInt().coerceIn(-128, 127) and 0xFF
    val profileBegin = (params.profileBegin / 0.00002f).toInt().coerceIn(0, 50000)
    val profileEnd = (50000 - (params.profileEnd / 0.00002f).toInt()).coerceIn(0, 50000)
    val profileHollow = (params.profileHollow / 0.00002f).toInt().coerceIn(0, 50000)

    return Outgoing(
        Msg.ObjectShape,
        agentData(agentId, sessionId)
            .u8(1)
            .u32(localId)
            .u8(params.pathCurve)
            .u8(params.profileCurve)
            .u16(pathBegin)
            .u16(pathEnd)
            .u8(pathScaleX)
            .u8(pathScaleY)
            .u8(pathShearX)
            .u8(pathShearY)
            .u8(pathTwist)
            .u8(pathTwistBegin)
            .u8(pathRadiusOffset)
            .u8(pathTaperX)
            .u8(pathTaperY)
            .u8(pathRevolutions)
            .u8(pathSkew)
            .u16(profileBegin)
            .u16(profileEnd)
            .u16(profileHollow)
            .toByteArray(),
        true,
    )
}

internal fun Messages.objectFlagUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    usePhysics: Boolean,
    isTemporary: Boolean,
    isPhantom: Boolean,
    castShadows: Boolean,
    extraPhysics: app.linkpoint.core.scene.ObjectPhysicsData?,
): Outgoing {
    val w = agentData(agentId, sessionId)
        .u32(localId)
        .bool(usePhysics)
        .bool(isTemporary)
        .bool(isPhantom)
        .bool(castShadows)
    if (extraPhysics == null) {
        w.u8(0) // ExtraPhysics block count
    } else {
        val clamped = extraPhysics.clamped()
        w.u8(1)
            .u8(clamped.physicsShapeType)
            .f32(clamped.density)
            .f32(clamped.friction)
            .f32(clamped.restitution)
            .f32(clamped.gravityMultiplier)
    }
    return Outgoing(Msg.ObjectFlagUpdate, w.toByteArray(), true)
}

internal fun Messages.objectClickActionImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    clickAction: Int,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectClickAction requires between 1 and 255 localIds" }
    val w = agentData(agentId, sessionId).u8(localIds.size)
    for (localId in localIds) {
        w.u32(localId).u8(clickAction and 0xFF)
    }
    return Outgoing(Msg.ObjectClickAction, w.toByteArray(), reliable = true, zeroCoded = false)
}

internal fun Messages.objectMaterialImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    material: Int,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectMaterial requires between 1 and 255 localIds" }
    val normalized = material and PhysicalMaterial.MASK
    val w = agentData(agentId, sessionId).u8(localIds.size)
    for (localId in localIds) {
        w.u32(localId).u8(normalized)
    }
    return Outgoing(Msg.ObjectMaterial, w.toByteArray(), reliable = true, zeroCoded = true)
}

internal fun Messages.objectOwnerImpl(
    agentId: UUID,
    sessionId: UUID,
    ownerId: UUID,
    groupId: UUID,
    localIds: List<Long>,
    override: Boolean,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectOwner requires between 1 and 255 localIds" }
    val w = agentData(agentId, sessionId)
        .bool(override)
        .uuid(ownerId)
        .uuid(groupId)
        .u8(localIds.size)
    for (localId in localIds) {
        w.u32(localId)
    }
    return Outgoing(Msg.ObjectOwner, w.toByteArray(), reliable = true, zeroCoded = true)
}

internal fun Messages.objectGroupImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    localIds: List<Long>,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectGroup requires between 1 and 255 localIds" }
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .u8(localIds.size)
    for (localId in localIds) {
        w.u32(localId)
    }
    return Outgoing(Msg.ObjectGroup, w.toByteArray(), reliable = true, zeroCoded = true)
}

internal fun Messages.objectImageImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    textureEntry: ByteArray,
    mediaUrl: String,
): Outgoing = Outgoing(
    Msg.ObjectImage,
    agentData(agentId, sessionId)
        .u8(1)
        .u32(localId)
        .str1(mediaUrl.take(254))
        .bin2(textureEntry)
        .toByteArray(),
    true,
)

internal fun Messages.objectDuplicateImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    offset: Vec3,
    dupFlags: Long,
    groupId: UUID,
): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .vec3(offset.x, offset.y, offset.z)
        .u32(dupFlags)
        .u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectDuplicate, w.toByteArray(), true)
}

internal fun Messages.objectDuplicateOnRayImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    rayStart: Vec3,
    rayEnd: Vec3,
    groupId: UUID,
    bypassRaycast: Boolean,
    rayEndIsIntersection: Boolean,
    copyCenters: Boolean,
    copyRotates: Boolean,
    rayTargetId: UUID,
    dupFlags: Long,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectDuplicateOnRay requires between 1 and 255 localIds" }
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        .vec3(rayStart.x, rayStart.y, rayStart.z)
        .vec3(rayEnd.x, rayEnd.y, rayEnd.z)
        .bool(bypassRaycast)
        .bool(rayEndIsIntersection)
        .bool(copyCenters)
        .bool(copyRotates)
        .uuid(rayTargetId)
        .u32(dupFlags)
        .u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectDuplicateOnRay, w.toByteArray(), reliable = true, zeroCoded = true)
}

internal fun Messages.objectLinkImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
    require(localIds.size in 2..255) { "ObjectLink requires between 2 and 255 localIds" }
    val w = agentData(agentId, sessionId).u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectLink, w.toByteArray(), true)
}

internal fun Messages.objectDelinkImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId).u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectDelink, w.toByteArray(), true)
}

internal fun Messages.objectPermissionsImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    field: Int,
    set: Boolean,
    mask: Long,
    override: Boolean,
): Outgoing {
    require(localIds.size in 1..255) { "ObjectPermissions requires between 1 and 255 localIds" }
    val w = agentData(agentId, sessionId)
        .bool(override)
        .u8(localIds.size)
    for (localId in localIds) {
        w.u32(localId)
            .u8(field and 0xFF)
            .u8(if (set) 1 else 0)
            .u32(mask and 0xFFFFFFFFL)
    }
    return Outgoing(Msg.ObjectPermissions, w.toByteArray(), true)
}

internal fun Messages.objectSaleInfoImpl(agentId: UUID, sessionId: UUID, localId: Long, saleType: Int, salePrice: Int): Outgoing = Outgoing(
    Msg.ObjectSaleInfo,
    agentData(agentId, sessionId)
        .u8(1)
        .u32(localId)
        .u8(saleType and 0xFF)
        .s32(salePrice)
        .toByteArray(),
    true,
)

internal fun Messages.requestTaskInventoryImpl(agentId: UUID, sessionId: UUID, localId: Long): Outgoing = Outgoing(
    Msg.RequestTaskInventory,
    agentData(agentId, sessionId).u32(localId).toByteArray(),
    true,
)

internal fun Messages.rezScriptImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    groupId: UUID,
    enabled: Boolean,
    itemId: UUID,
    folderId: UUID,
    name: String,
    description: String,
    baseMask: Long,
    ownerMask: Long,
    groupMask: Long,
    everyoneMask: Long,
    nextOwnerMask: Long,
    groupOwned: Boolean,
    creationDate: Int,
): Outgoing {
    val crc = InventoryItem.computeCrc32(
        itemId = itemId,
        parentId = folderId,
        creatorId = agentId,
        ownerId = agentId,
        lastOwnerId = NULL_UUID,
        groupId = groupId,
        baseMask = baseMask,
        ownerMask = ownerMask,
        everyoneMask = everyoneMask,
        groupMask = groupMask,
        nextOwnerMask = nextOwnerMask,
        assetId = NULL_UUID,
        assetType = 10,
        invType = 10,
        flags = 0,
        salePrice = 0,
        saleType = 0,
        creationDate = creationDate,
    )
    val w = agentData(agentId, sessionId)
        .uuid(groupId)
        // UpdateBlock
        .u32(localId)
        .u8(if (enabled) 1 else 0)
        // InventoryBlock
        .uuid(itemId)
        .uuid(folderId)
        .uuid(agentId) // CreatorID
        .uuid(agentId) // OwnerID
        .uuid(groupId) // GroupID
        .u32(baseMask and 0xFFFFFFFFL)
        .u32(ownerMask and 0xFFFFFFFFL)
        .u32(groupMask and 0xFFFFFFFFL)
        .u32(everyoneMask and 0xFFFFFFFFL)
        .u32(nextOwnerMask and 0xFFFFFFFFL)
        .bool(groupOwned)
        .uuid(NULL_UUID) // TransactionID
        .u8(10) // Type = AT_LSL_TEXT (S8)
        .u8(10) // InvType = IT_LSL (S8)
        .u32(0L) // Flags
        .u8(0) // SaleType
        .s32(0) // SalePrice
        .str1(truncateUtf8Bytes(name, 254))
        .str1(truncateUtf8Bytes(description, 254))
        .s32(creationDate)
        .u32(crc)
    return Outgoing(Msg.RezScript, w.toByteArray(), true)
}

internal fun Messages.updateTaskInventoryImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    item: InventoryItem,
    key: Int,
): Outgoing {
    val effectiveCreator = if (item.creatorId == NULL_UUID) agentId else item.creatorId
    val effectiveOwner = if (item.ownerId == NULL_UUID) agentId else item.ownerId
    val crc = InventoryItem.computeCrc32(
        itemId = item.id,
        parentId = item.parentId,
        creatorId = effectiveCreator,
        ownerId = effectiveOwner,
        lastOwnerId = item.lastOwnerId,
        groupId = item.groupId,
        baseMask = item.baseMask,
        ownerMask = item.ownerMask,
        everyoneMask = item.everyoneMask,
        groupMask = item.groupMask,
        nextOwnerMask = item.nextOwnerMask,
        assetId = item.assetId ?: NULL_UUID,
        assetType = item.assetType,
        invType = item.invType,
        flags = item.flags,
        salePrice = item.salePrice,
        saleType = item.saleType,
        creationDate = item.creationDate,
    )
    val w = agentData(agentId, sessionId)
        // UpdateData
        .u32(localId)
        .u8(key and 0xFF)
        // InventoryData
        .uuid(item.id)
        .uuid(item.parentId)
        .uuid(effectiveCreator)
        .uuid(effectiveOwner)
        .uuid(item.groupId)
        .u32(item.baseMask and 0xFFFFFFFFL)
        .u32(item.ownerMask and 0xFFFFFFFFL)
        .u32(item.groupMask and 0xFFFFFFFFL)
        .u32(item.everyoneMask and 0xFFFFFFFFL)
        .u32(item.nextOwnerMask and 0xFFFFFFFFL)
        .bool(item.groupOwned)
        .uuid(NULL_UUID) // TransactionID (NULL_UUID for existing inventory items)
        .u8(item.assetType and 0xFF)
        .u8(item.invType and 0xFF)
        .u32(item.flags.toLong() and 0xFFFFFFFFL)
        .u8(item.saleType and 0xFF)
        .s32(item.salePrice)
        .str1(truncateUtf8Bytes(item.name, 254))
        .str1(truncateUtf8Bytes(item.description, 254))
        .s32(item.creationDate)
        .u32(crc)
    return Outgoing(Msg.UpdateTaskInventory, w.toByteArray(), true)
}

internal fun Messages.updateTaskInventoryImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    item: TaskInventoryItem,
    nextOwnerMask: Long,
    groupMask: Long = item.groupMask,
    everyoneMask: Long = item.everyoneMask,
    key: Int = 0,
): Outgoing {
    val effectiveCreator = item.creatorId?.takeIf { it != NULL_UUID } ?: agentId
    val effectiveGroup = item.groupId?.takeIf { it != NULL_UUID } ?: NULL_UUID
    val effectiveOwner = if (item.groupOwned) {
        item.ownerId?.takeIf { it != NULL_UUID } ?: NULL_UUID
    } else {
        item.ownerId?.takeIf { it != NULL_UUID } ?: agentId
    }
    val effectiveLastOwner = item.lastOwnerId?.takeIf { it != NULL_UUID } ?: NULL_UUID
    val effectiveAssetId = item.assetId?.takeIf { it != NULL_UUID } ?: NULL_UUID
    val crc = InventoryItem.computeCrc32(
        itemId = item.itemId,
        parentId = item.parentId,
        creatorId = effectiveCreator,
        ownerId = effectiveOwner,
        lastOwnerId = effectiveLastOwner,
        groupId = effectiveGroup,
        baseMask = item.baseMask,
        ownerMask = item.ownerMask,
        everyoneMask = everyoneMask,
        groupMask = groupMask,
        nextOwnerMask = nextOwnerMask,
        assetId = effectiveAssetId,
        assetType = item.assetType,
        invType = item.invType,
        flags = item.flags.toInt(),
        salePrice = item.salePrice,
        saleType = item.saleType,
        creationDate = item.creationDate,
    )
    val w = agentData(agentId, sessionId)
        // UpdateData
        .u32(localId)
        .u8(key and 0xFF)
        // InventoryData
        .uuid(item.itemId)
        .uuid(item.parentId)
        .uuid(effectiveCreator)
        .uuid(effectiveOwner)
        .uuid(effectiveGroup)
        .u32(item.baseMask and 0xFFFFFFFFL)
        .u32(item.ownerMask and 0xFFFFFFFFL)
        .u32(groupMask and 0xFFFFFFFFL)
        .u32(everyoneMask and 0xFFFFFFFFL)
        .u32(nextOwnerMask and 0xFFFFFFFFL)
        .bool(item.groupOwned)
        .uuid(NULL_UUID) // TransactionID (NULL_UUID for existing inventory items)
        .u8(item.assetType and 0xFF)
        .u8(item.invType and 0xFF)
        .u32(item.flags and 0xFFFFFFFFL)
        .u8(item.saleType and 0xFF)
        .s32(item.salePrice)
        .str1(truncateUtf8Bytes(item.name, 254))
        .str1(truncateUtf8Bytes(item.description, 254))
        .s32(item.creationDate)
        .u32(crc)
    return Outgoing(Msg.UpdateTaskInventory, w.toByteArray(), true)
}
