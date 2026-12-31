package app.linkpoint.core.net

import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.LandStatRequestFlags
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.scene.Vec3
import java.util.UUID

interface MessagesLandBuilders {
    fun mapNameRequest(agentId: UUID, sessionId: UUID, name: String) = Outgoing(Msg.MapNameRequest, Messages.agentData(agentId, sessionId).u32(0).u32(0).bool(false).str1(name).toByteArray(), true)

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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId).uuid(parcelId).toByteArray(),
        true,
    )

    fun eventInfoRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
        Msg.EventInfoRequest,
        Messages.agentData(agentId, sessionId).u32(eventId).toByteArray(),
        true,
    )

    /** Subscribe to grid-synced notifications for a directory event (`EventNotificationAddRequest`, Low 181, Unencoded). */
    fun eventNotificationAddRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
        Msg.EventNotificationAddRequest,
        Messages.agentData(agentId, sessionId).u32(eventId).toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Unsubscribe from grid-synced notifications for a directory event (`EventNotificationRemoveRequest`, Low 182, Unencoded). */
    fun eventNotificationRemoveRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
        Msg.EventNotificationRemoveRequest,
        Messages.agentData(agentId, sessionId).u32(eventId).toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Create a landmark inventory item for a directory event (`CreateLandmarkForEvent`, Low 306, Zerocoded). */
    fun createLandmarkForEvent(
        agentId: UUID,
        sessionId: UUID,
        eventId: Long,
        folderId: UUID,
        name: String,
    ): Outgoing = Outgoing(
        Msg.CreateLandmarkForEvent,
        Messages.agentData(agentId, sessionId)
            .u32(eventId)
            .uuid(folderId)
            .str1(truncateUtf8Bytes(name, 254))
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    private fun truncateUtf8Bytes(text: String, maxBytes: Int): String {
        val raw = text.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return text
        val out = StringBuilder(text.length)
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val cpLen = Character.charCount(cp)
            val utf8Len = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + utf8Len > maxBytes) break
            out.appendCodePoint(cp)
            used += utf8Len
            i += cpLen
        }
        return out.toString()
    }

    fun teleportLocationRequest(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) = Outgoing(
        Msg.TeleportLocationRequest,
        Messages.agentData(agentId, sessionId).u64(regionHandle).vec3(x, y, z).vec3(0f, 1f, 0f).toByteArray(),
        true,
    )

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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
            .s32(localId)
            .u32(updateFlags)
            .u32(parcelFlags)
            .s32(salePrice)
            .str1(name.take(63))
            .str1(description.take(254))
            .str1(musicUrl.take(254))
            .str1(mediaUrl.take(254))
            .uuid(Messages.textureIdOrNull(mediaId)) // MediaID
            .u8(if (mediaAutoScale) 1 else 0)
            .uuid(groupId)
            .s32(passPrice)
            .f32(passHours)
            .u8(category and 0xFF) // Category
            .uuid(authBuyerId) // AuthBuyerID
            .uuid(Messages.textureIdOrNull(snapshotId)) // SnapshotID
            .vec3(userLocation.x, userLocation.y, userLocation.z) // UserLocation
            .vec3(userLookAt.x, userLookAt.y, userLookAt.z) // UserLookAt
            .u8(landingType)
            .toByteArray(),
        true,
    )

    /** Request per-owner prim counts for a parcel (`ParcelObjectOwnersRequest`, Low 56). */
    fun parcelObjectOwnersRequest(agentId: UUID, sessionId: UUID, localId: Int) = Outgoing(
        Msg.ParcelObjectOwnersRequest,
        Messages.agentData(agentId, sessionId).s32(localId).toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request live parcel dwell / traffic score (`ParcelDwellRequest`, Low 218). */
    fun parcelDwellRequest(agentId: UUID, sessionId: UUID, localId: Int, parcelId: UUID = Messages.NULL_UUID) = Outgoing(
        Msg.ParcelDwellRequest,
        Messages.agentData(agentId, sessionId).s32(localId).uuid(parcelId).toByteArray(),
        reliable = true,
        zeroCoded = false,
    )

    /** Set parcel auto-return timer in minutes (`ParcelSetOtherCleanTime`, Low 200; 0 disables). */
    fun parcelSetOtherCleanTime(agentId: UUID, sessionId: UUID, localId: Int, otherCleanTime: Int) = Outgoing(
        Msg.ParcelSetOtherCleanTime,
        Messages.agentData(agentId, sessionId).s32(localId).s32(otherCleanTime.coerceAtLeast(0)).toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Request parcel Allowed (flags=1) or Banned (flags=2) residents list. */
    fun parcelAccessListRequest(agentId: UUID, sessionId: UUID, localId: Int, flags: Long, sequenceId: Int = 1) = Outgoing(
        Msg.ParcelAccessListRequest,
        Messages.agentData(agentId, sessionId).s32(sequenceId).u32(flags).s32(localId).toByteArray(),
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
        val w = Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId).s32(localId).u32(returnType)
        w.u8(ownerIds.size.coerceAtMost(255))
        for (id in ownerIds.take(255)) w.uuid(id)
        w.u8(taskIds.size.coerceAtMost(255))
        for (id in taskIds.take(255)) w.uuid(id)
        return Outgoing(Msg.ParcelReturnObjects, w.toByteArray(), true)
    }

    /** Select/highlight objects on parcel (`ParcelSelectObjects`, Low 202): returnType 2 = Owner, 4 = Group, 8 = Other, 16 = Selected list. */
    fun parcelSelectObjects(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        returnType: Long,
        ownerIds: List<UUID> = emptyList(),
    ): Outgoing {
        val w = Messages.agentData(agentId, sessionId).s32(localId).u32(returnType)
        w.u8(ownerIds.size.coerceAtMost(255))
        for (id in ownerIds.take(255)) w.uuid(id)
        return Outgoing(Msg.ParcelSelectObjects, w.toByteArray(), reliable = true, zeroCoded = true)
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
        Messages.agentData(agentId, sessionId)
            .u8(action).u8(brushSize.coerceIn(0, 2)).f32(seconds).f32(height)
            .u8(1).s32(localId).f32(west).f32(south).f32(east).f32(north)
            .u8(1).f32((brushSize + 1) * 2f)
            .toByteArray(),
        true,
    )

    /** Undo the agent's most recent terrain brush stroke (`UndoLand`, Low 77, NotTrusted, Unencoded). */
    fun undoLand(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.UndoLand,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    fun parcelDeedToGroup(agentId: UUID, sessionId: UUID, groupId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelDeedToGroup,
        Messages.agentData(agentId, sessionId).uuid(groupId).s32(localId).toByteArray(),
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId).s32(localId).toByteArray(),
        true,
    )

    fun parcelReclaim(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelReclaim,
        Messages.agentData(agentId, sessionId).s32(localId).toByteArray(),
        true,
    )

    /** Permanently abandon/release an owned parcel (`ParcelRelease`, Low 212). */
    fun parcelRelease(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = Outgoing(
        Msg.ParcelRelease,
        Messages.agentData(agentId, sessionId).s32(localId).toByteArray(),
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
            .f32(ParcelSelectionBounds.snapCoordinate(west))
            .f32(ParcelSelectionBounds.snapCoordinate(south))
            .f32(ParcelSelectionBounds.snapCoordinate(east))
            .f32(ParcelSelectionBounds.snapCoordinate(north))
            .toByteArray(),
        true,
    )

    fun requestRegionInfo(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.RequestRegionInfo,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    fun estateCovenantRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.EstateCovenantRequest,
        Messages.agentData(agentId, sessionId).toByteArray(),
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
        Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
            .uuid(targetId)
            .u32(if (unfreeze) 1L else 0L)
            .toByteArray(),
        true,
    )
}
