package app.linkpoint.core.net

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.LandStatRequestFlags
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Inventory management, world map, teleport, directory search, parcel, terraform, and estate packet builders. */
interface MessagesInventoryAndLandBuilders {
    /** Set the resident's Home start location (`SetStartLocationRequest`, Low 324). */
    fun setStartLocationRequest(
        agentId: UUID,
        sessionId: UUID,
        simName: String,
        position: Vec3,
        lookAt: Vec3 = Vec3(1f, 0f, 0f),
        locationId: Long = 1L,
    ): Outgoing = Outgoing(
        Msg.SetStartLocationRequest,
        agentData(agentId, sessionId)
            .str1(truncateUtf8Bytes(simName, 254))
            .u32(locationId)
            .vec3(position.x, position.y, position.z)
            .vec3(lookAt.x, lookAt.y, lookAt.z)
            .toByteArray(),
        true,
    )

    /** Create an inventory item (`CreateInventoryItem`, Low 305) — e.g. Landmark (`assetType = 3, invType = 3`). */
    fun createInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        folderId: UUID,
        transactionId: UUID = UUID.randomUUID(),
        callbackId: Long = 0L,
        nextOwnerMask: Long = 0x0008E000L,
        assetType: Int = 3,
        invType: Int = 3,
        wearableType: Int = 0,
        name: String,
        description: String = "",
    ): Outgoing = Outgoing(
        Msg.CreateInventoryItem,
        agentData(agentId, sessionId)
            .u32(callbackId)
            .uuid(folderId)
            .uuid(transactionId)
            .u32(nextOwnerMask)
            .u8(assetType and 0xFF)
            .u8(invType and 0xFF)
            .u8(wearableType and 0xFF)
            .str1(truncateUtf8Bytes(name, 254))
            .str1(truncateUtf8Bytes(description, 254))
            .toByteArray(),
        true,
    )

    fun mapNameRequest(agentId: UUID, sessionId: UUID, name: String) = Outgoing(Msg.MapNameRequest, agentData(agentId, sessionId).u32(0).u32(0).bool(false).str1(name).toByteArray(), true)

    fun mapBlockRequest(
        agentId: UUID,
        sessionId: UUID,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        flags: Long = 0L,
        estateId: Long = 0L,
        godlike: Boolean = false,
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

    /** Request world-map items (agents, telehubs, infohubs, events, classifieds) for a region (`MapItemRequest`, Low 410). */
    fun mapItemRequest(
        agentId: UUID,
        sessionId: UUID,
        itemType: Int,
        regionHandle: Long,
        flags: Long = 0L,
        estateId: Long = 0L,
        godlike: Boolean = false,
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

    fun parcelInfoRequest(agentId: UUID, sessionId: UUID, parcelId: UUID): Outgoing = Outgoing(
        Msg.ParcelInfoRequest,
        agentData(agentId, sessionId).uuid(parcelId).toByteArray(),
        true,
    )

    fun eventInfoRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
        Msg.EventInfoRequest,
        agentData(agentId, sessionId).u32(eventId).toByteArray(),
        true,
    )

    fun teleportLocationRequest(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) = Outgoing(
        Msg.TeleportLocationRequest,
        agentData(agentId, sessionId).u64(regionHandle).vec3(x, y, z).vec3(0f, 1f, 0f).toByteArray(),
        true,
    )

    /** Teleport to the home location (a null landmark means "home"). */
    fun teleportHome(agentId: UUID, sessionId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

    /** Teleport to a specific landmark asset UUID. */
    fun teleportLandmark(agentId: UUID, sessionId: UUID, landmarkAssetId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, agentData(agentId, sessionId).uuid(landmarkAssetId).toByteArray(), true)

    /**
     * Query parcels owned by an agent or group (`PlacesQuery`, Low 29, Zerocoded).
     * When [queryFlags] includes [DFQ_GROUP_OWNED], pass the target group UUID as [queryId]
     * and a unique correlation UUID as [transactionId].
     */
    fun placesQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        transactionId: UUID = UUID.randomUUID(),
        queryText: String = "",
        queryFlags: Long = Messages.DFQ_GROUP_OWNED,
        category: Int = -1,
        simName: String = "",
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

    fun dirPlacesQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x00000401L,
        category: Int = -1,
        simName: String = "",
        queryStart: Int = 0,
    ) = Outgoing(
        Msg.DirPlacesQuery,
        agentData(agentId, sessionId)
            .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).u8(category and 0xFF)
            .str1(simName.take(254)).s32(queryStart).toByteArray(),
        true,
    )

    /**
     * General directory search (`DirFindQuery`, Low 31, NotTrusted, Zerocoded in `message_template.msg`).
     * Used for People, Events, and Groups directory searches differentiated by `QueryFlags`.
     */
    fun dirFindQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long,
        queryStart: Int = 0,
    ) = Outgoing(
        Msg.DirFindQuery,
        agentData(agentId, sessionId)
            .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).s32(queryStart).toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    fun dirPeopleQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x00000001L,
        queryStart: Int = 0,
    ) = dirFindQuery(agentId, sessionId, queryId, queryText, queryFlags, queryStart)

    fun dirEventsQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x00000401L,
        queryStart: Int = 0,
    ) = dirFindQuery(agentId, sessionId, queryId, queryText, queryFlags, queryStart)

    fun dirGroupsQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x00000401L,
        queryStart: Int = 0,
    ) = dirFindQuery(agentId, sessionId, queryId, queryText, queryFlags, queryStart)

    fun dirClassifiedQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x0000000EL,
        category: Long = 0L,
        queryStart: Int = 0,
    ) = Outgoing(
        Msg.DirClassifiedQuery,
        agentData(agentId, sessionId)
            .uuid(queryId).str1(queryText.take(254)).u32(queryFlags).u32(category).s32(queryStart).toByteArray(),
        true,
    )

    /**
     * Land Sales directory search (`DirLandQuery`, Low 48, NotTrusted, Zerocoded in `message_template.msg`).
     * Encodes `AgentData` (`AgentID`, `SessionID`) and `QueryData` (`QueryID`, `QueryFlags`,
     * `SearchType`, `Price`, `Area`, `QueryStart`).
     */
    fun dirLandQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryFlags: Long = 0x03018000L,
        searchType: Long = 0xFFFFFFFFL,
        price: Int = 0,
        area: Int = 0,
        queryStart: Int = 0,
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

    fun parcelPropertiesUpdate(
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
        mediaId: UUID = Messages.NULL_UUID,
        mediaAutoScale: Boolean = true,
        groupId: UUID = Messages.NULL_UUID,
        passPrice: Int = 0,
        passHours: Float = 0f,
        landingType: Int = 0,
        userLocation: Vec3 = Vec3.ZERO,
        userLookAt: Vec3 = Vec3(1f, 0f, 0f),
        authBuyerId: UUID = Messages.NULL_UUID,
        category: Int = 0,
        snapshotId: UUID = Messages.NULL_UUID,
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

    /** Request per-owner prim counts for a parcel (`ParcelObjectOwnersRequest`, Low 56). */
    fun parcelObjectOwnersRequest(agentId: UUID, sessionId: UUID, localId: Int) = Outgoing(
        Msg.ParcelObjectOwnersRequest,
        agentData(agentId, sessionId).s32(localId).toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request live parcel dwell / traffic score (`ParcelDwellRequest`, Low 218). */
    fun parcelDwellRequest(agentId: UUID, sessionId: UUID, localId: Int, parcelId: UUID = Messages.NULL_UUID) = Outgoing(
        Msg.ParcelDwellRequest,
        agentData(agentId, sessionId).s32(localId).uuid(parcelId).toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Set parcel auto-return timer in minutes (`ParcelSetOtherCleanTime`, Low 200; 0 disables). */
    fun parcelSetOtherCleanTime(agentId: UUID, sessionId: UUID, localId: Int, otherCleanTime: Int) = Outgoing(
        Msg.ParcelSetOtherCleanTime,
        agentData(agentId, sessionId).s32(localId).s32(otherCleanTime.coerceAtLeast(0)).toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request parcel Allowed (flags=1) or Banned (flags=2) residents list. */
    fun parcelAccessListRequest(agentId: UUID, sessionId: UUID, localId: Int, flags: Long, sequenceId: Int = 1) = Outgoing(
        Msg.ParcelAccessListRequest,
        agentData(agentId, sessionId).s32(sequenceId).u32(flags).s32(localId).toByteArray(),
        true,
    )

    /** Replace parcel Allowed (flags=1) or Banned (flags=2) residents list. */
    fun parcelAccessListUpdate(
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

    /** Return objects on parcel: returnType 2 = Owner, 4 = Group, 8 = Other/Non-owner, 16 = Selected list. */
    fun parcelReturnObjects(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        returnType: Long,
        ownerIds: List<UUID> = emptyList(),
        taskIds: List<UUID> = emptyList(),
    ): Outgoing {
        val w = agentData(agentId, sessionId).s32(localId).u32(returnType)
        w.u8(ownerIds.size.coerceAtMost(255))
        for (id in ownerIds.take(255)) w.uuid(id)
        w.u8(taskIds.size.coerceAtMost(255))
        for (id in taskIds.take(255)) w.uuid(id)
        return Outgoing(Msg.ParcelReturnObjects, w.toByteArray(), true)
    }

    /**
     * Return objects owned by [targetId] across the current region (`SimWideDeletes`, Low 129,
     * NotTrusted, Unencoded in `message_template.msg`).
     * Encodes `AgentData` (`AgentID`, `SessionID`) and `DataBlock` (`TargetID`, `Flags` U32).
     */
    fun simWideDeletes(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        flags: Int,
    ): Outgoing = encodeSimWideDeletesMessage(agentId, sessionId, targetId, flags)

    /** Apply a terraform brush stroke around [west]..[east], [south]..[north] (`ModifyLand`, Low 124). */
    fun modifyLand(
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

    /** Undo the agent's most recent terrain brush stroke (`UndoLand`, Low 77, NotTrusted, Unencoded). */
    fun undoLand(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.UndoLand,
        agentData(agentId, sessionId).toByteArray(),
        true,
    )

    fun createInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = Outgoing(
        Msg.CreateInventoryFolder,
        agentData(agentId, sessionId).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
        true,
    )

    fun updateInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = Outgoing(
        Msg.UpdateInventoryFolder,
        agentData(agentId, sessionId).u8(1).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
        true,
    )

    fun moveInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, newParentId: UUID) = Outgoing(
        Msg.MoveInventoryFolder,
        agentData(agentId, sessionId).bool(true).u8(1).uuid(folderId).uuid(newParentId).toByteArray(),
        true,
    )

    fun removeInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
        Msg.RemoveInventoryFolder,
        agentData(agentId, sessionId).u8(1).uuid(folderId).toByteArray(),
        true,
    )

    fun moveInventoryItem(agentId: UUID, sessionId: UUID, itemId: UUID, newFolderId: UUID, newName: String = "") = Outgoing(
        Msg.MoveInventoryItem,
        agentData(agentId, sessionId).bool(true).u8(1).uuid(itemId).uuid(newFolderId).str1(truncateUtf8Bytes(newName, 63)).toByteArray(),
        true,
    )

    /**
     * Update an inventory item's metadata, permissions, and sale info (`UpdateInventoryItem`, Low 266).
     * Encodes the exact `LLInventoryItem` wire block including its unsigned 32-bit CRC.
     */
    fun updateInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        item: InventoryItem,
        transactionId: UUID = Messages.NULL_UUID,
        callbackId: Long = 0L,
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

    /**
     * Encode an `UpdateCreateInventoryItem` (Low 267) reply for created or updated inventory items.
     * Matches [Incoming.UpdateCreateInventoryItem] decoding (`callbackBeforeFolder = false`).
     */
    fun updateCreateInventoryItem(
        agentId: UUID,
        simApproved: Boolean = true,
        transactionId: UUID = Messages.NULL_UUID,
        items: List<InventoryItem>,
        callbackIds: List<Long> = List(items.size) { 0L },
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
                .uuid(item.assetId ?: Messages.NULL_UUID)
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

    /**
     * Copy an embedded item from a notecard into an inventory folder (`CopyInventoryFromNotecard`, Low 265).
     * For agent inventory notecards, [objectId] is [NULL_UUID]; for in-world object task notecards,
     * [objectId] is the task/prim UUID.
     */
    fun copyInventoryFromNotecard(
        agentId: UUID,
        sessionId: UUID,
        notecardItemId: UUID,
        itemId: UUID,
        folderId: UUID,
        objectId: UUID = Messages.NULL_UUID,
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

    /** Copy an inventory item into [newFolderId] (`CopyInventoryItem`, Low 269). */
    fun copyInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        oldItemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        oldAgentId: UUID = agentId,
        callbackId: Long = 0L,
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

    fun removeInventoryItem(agentId: UUID, sessionId: UUID, itemId: UUID) = Outgoing(
        Msg.RemoveInventoryItem,
        agentData(agentId, sessionId).u8(1).uuid(itemId).toByteArray(),
        true,
    )

    fun purgeInventoryDescendents(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
        Msg.PurgeInventoryDescendents,
        agentData(agentId, sessionId).uuid(folderId).toByteArray(),
        true,
    )

    /** Request folder children over UDP (`FetchInventoryDescendents`, Low 277). */
    fun fetchInventoryDescendents(
        agentId: UUID,
        sessionId: UUID,
        folderId: UUID,
        ownerId: UUID = agentId,
        sortOrder: Int = 1,
        fetchFolders: Boolean = true,
        fetchItems: Boolean = true,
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

    /** Encode an `InventoryDescendents` (Low 278) reply with child folders and items. */
    fun inventoryDescendents(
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
                .uuid(f.parentId ?: Messages.NULL_UUID)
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
                .uuid(item.assetId ?: Messages.NULL_UUID)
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

    fun linkInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        folderId: UUID,
        oldItemId: UUID,
        assetType: Int,
        invType: Int,
        name: String,
        description: String = "",
        callbackId: Long = 0L,
        transactionId: UUID = UUID.randomUUID(),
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

    fun parcelDeedToGroup(agentId: UUID, sessionId: UUID, groupId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelDeedToGroup,
        agentData(agentId, sessionId).uuid(groupId).s32(localId).toByteArray(),
        true,
    )

    fun parcelBuy(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        price: Int,
        area: Int,
        groupId: UUID = Messages.NULL_UUID,
        finalBuy: Boolean = true,
        isGroupOwned: Boolean = false,
        removeContribution: Boolean = false,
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

    fun parcelBuyPass(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelBuyPass,
        agentData(agentId, sessionId).s32(localId).toByteArray(),
        true,
    )

    fun parcelReclaim(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelReclaim,
        agentData(agentId, sessionId).s32(localId).toByteArray(),
        true,
    )

    /** Permanently abandon/release an owned parcel (`ParcelRelease`, Low 212). */
    fun parcelRelease(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelRelease,
        agentData(agentId, sessionId).s32(localId).toByteArray(),
        true,
    )

    /**
     * Request parcel properties for a region rectangle (`ParcelPropertiesRequest`, Medium 11).
     * Bounds are snapped to the 4m parcel grid (`0f..256f`).
     */
    fun parcelPropertiesRequest(
        agentId: UUID,
        sessionId: UUID,
        sequenceId: Int,
        west: Float,
        south: Float,
        east: Float,
        north: Float,
        snapSelection: Boolean = false,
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

    /**
     * Subdivide an owned parcel along a 4m-aligned rectangle (`ParcelDivide`, Low 211).
     * Bounds are snapped to the 4m parcel grid (`0f..256f`).
     */
    fun parcelDivide(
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

    /**
     * Join adjacent same-owner parcels spanning a 4m-aligned rectangle (`ParcelJoin`, Low 210).
     * Bounds are snapped to the 4m parcel grid (`0f..256f`).
     */
    fun parcelJoin(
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

    fun requestRegionInfo(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.RequestRegionInfo,
        agentData(agentId, sessionId).toByteArray(),
        true,
    )

    fun estateCovenantRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.EstateCovenantRequest,
        agentData(agentId, sessionId).toByteArray(),
        true,
    )

    /** Request Top Scripts (`0`) or Top Colliders (`1`) report (`LandStatRequest`, Low 421). */
    fun landStatRequest(
        agentId: UUID,
        sessionId: UUID,
        reportType: LandStatReportType,
        requestFlags: Long = LandStatRequestFlags.NONE,
        filter: String = "",
        parcelLocalId: Int = 0,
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

    fun estateOwnerMessage(
        agentId: UUID,
        sessionId: UUID,
        method: String,
        params: List<String> = emptyList(),
        invoice: UUID = Messages.NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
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

    /**
     * EjectUser (Low 167, NotTrusted, Unencoded, `message_template.msg` L3851-L3867).
     * `Flags = 0` ejects the resident from the parcel; `Flags = 1` ejects and bans them from the parcel.
     */
    fun ejectUser(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        banFromParcel: Boolean = false,
    ): Outgoing = Outgoing(
        Msg.EjectUser,
        agentData(agentId, sessionId)
            .uuid(targetId)
            .u32(if (banFromParcel) 1L else 0L)
            .toByteArray(),
        true,
    )

    /**
     * FreezeUser (Low 168, NotTrusted, Unencoded, `message_template.msg` L3869-L3884).
     * `Flags = 0` freezes the resident on the parcel; `Flags = 1` unfreezes them.
     */
    fun freezeUser(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        unfreeze: Boolean = false,
    ): Outgoing = Outgoing(
        Msg.FreezeUser,
        agentData(agentId, sessionId)
            .uuid(targetId)
            .u32(if (unfreeze) 1L else 0L)
            .toByteArray(),
        true,
    )

    /**
     * Server-side `BulkUpdateInventory` (Low 281) builder matching the client decoder in [parseOrThrow]
     * and [readInventoryItemBlocks] (`callbackBeforeFolder = true`).
     */
    fun bulkUpdateInventory(
        agentId: UUID,
        transactionId: UUID,
        folders: List<InventoryFolder> = emptyList(),
        items: List<InventoryItem> = emptyList(),
        callbackIds: List<Long> = emptyList(),
    ): Outgoing {
        require(folders.size <= 255) { "BulkUpdateInventory supports at most 255 folders per packet" }
        require(items.size <= 255) { "BulkUpdateInventory supports at most 255 items per packet" }
        val w = WireWriter()
            .uuid(agentId)
            .uuid(transactionId)
            .u8(folders.size)
        for (folder in folders) {
            w.uuid(folder.id)
                .uuid(folder.parentId ?: Messages.NULL_UUID)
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
                .uuid(item.assetId ?: Messages.NULL_UUID)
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

    /**
     * Splits [folders] and [items] into one or more `BulkUpdateInventory` (Low 281) packets so that
     * every encoded UDP datagram stays within [maxDatagramBytes] and never truncates a folder or item block.
     */
    fun bulkUpdateInventoryChunks(
        agentId: UUID,
        transactionId: UUID,
        folders: List<InventoryFolder> = emptyList(),
        items: List<InventoryItem> = emptyList(),
        maxDatagramBytes: Int = 1_200,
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
}
