package app.linkpoint.core.net

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import java.util.UUID

interface MessagesObjectBuilders {
    /**
     * Touch an object face (message_template.msg: ObjectGrab, Low 117). This is
     * how HUD buttons are pressed: the simulator fires the object's touch event
     * with the [SurfaceInfo] the picker computed — [position] in the coordinate
     * frame the object's scripts expect (for HUDs, [HudLayout.touchPosition]),
     * [uv] the texture coordinates after the face's TE transform, [st] the raw
     * surface coordinates, and [normal]/[binormal] the surface frame vectors.
     * A tap is a grab followed by [objectDeGrab], the pair Lumiya's
     * TouchObjectFace sends.
     */
    fun objectGrab(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ) = Outgoing(
        Msg.ObjectGrab,
        Messages.agentData(agentId, sessionId)
            .u32(localId).vec3(0f, 0f, 0f) // ObjectLocalID, GrabOffset (zero for a touch)
            .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
            .toByteArray(),
        true,
    )

    /**
     * Stream updated surface coordinates while holding/dragging a touched object face
     * (message_template.msg: ObjectGrabUpdate, Low 118). Used by LSL HUD sliders and
     * color pickers between [objectGrab] and [objectDeGrab].
     */
    fun objectGrabUpdate(
        agentId: UUID,
        sessionId: UUID,
        objectId: UUID,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        timeSinceLastMs: Long = 0L,
        grabOffsetInitial: Vec3 = Vec3.ZERO,
        grabPosition: Vec3 = position,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ) = Outgoing(
        Msg.ObjectGrabUpdate,
        Messages.agentData(agentId, sessionId)
            .uuid(objectId)
            .vec3(grabOffsetInitial.x, grabOffsetInitial.y, grabOffsetInitial.z)
            .vec3(grabPosition.x, grabPosition.y, grabPosition.z)
            .u32(timeSinceLastMs.coerceAtLeast(0L))
            .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
            .toByteArray(),
        true,
    )

    /** Release a touched object face (message_template.msg: ObjectDeGrab, Low 119). Same SurfaceInfo as the grab. */
    fun objectDeGrab(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ) = Outgoing(
        Msg.ObjectDeGrab,
        Messages.agentData(agentId, sessionId)
            .u32(localId)
            .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
            .toByteArray(),
        true,
    )

    /** Ask for objects the simulator announced by id only (cache miss type 0 = full update). */
    fun requestMultipleObjects(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        localIds.forEach { w.u8(0).u32(it) }
        return Outgoing(Msg.RequestMultipleObjects, w.toByteArray(), true)
    }

    /**
     * Create a new prim in the world (message_template.msg: ObjectAdd, Medium 1, Zerocoded).
     * The defaults describe the build floater's default box: a wood prim, straight path /
     * square profile, full path and profile (begin 0, end 100 in 0.01 quanta), scale 1.0
     * (100), one revolution (67 in 0.015 quanta). [bypassRaycast] places the prim at
     * [rayEnd] without a raycast; with it false the simulator raycasts from [rayStart]
     * to [rayEnd] and creates the prim where the ray lands. The simulator assigns the
     * local id and announces the new object with a full ObjectUpdate.
     */
    fun objectAdd(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID = UUID(0, 0),
        pcode: Int = 9,
        material: Int = PhysicalMaterial.WOOD,
        addFlags: Long = 0,
        pathCurve: Int = 16,
        profileCurve: Int = 0,
        pathBegin: Int = 0,
        pathEnd: Int = 100,
        pathScaleX: Int = 100,
        pathScaleY: Int = 100,
        pathShearX: Int = 0,
        pathShearY: Int = 0,
        pathTwist: Int = 0,
        pathTwistBegin: Int = 0,
        pathRadiusOffset: Int = 0,
        pathTaperX: Int = 0,
        pathTaperY: Int = 0,
        pathRevolutions: Int = 67,
        pathSkew: Int = 0,
        profileBegin: Int = 0,
        profileEnd: Int = 100,
        profileHollow: Int = 0,
        bypassRaycast: Boolean = true,
        rayStartX: Float = 0f,
        rayStartY: Float = 0f,
        rayStartZ: Float = 0f,
        rayEndX: Float = 0f,
        rayEndY: Float = 0f,
        rayEndZ: Float = 0f,
        rayTargetId: UUID = UUID(0, 0),
        rayEndIsIntersection: Boolean = false,
        scaleX: Float = 0.5f,
        scaleY: Float = 0.5f,
        scaleZ: Float = 0.5f,
        rotX: Float = 0f,
        rotY: Float = 0f,
        rotZ: Float = 0f,
        state: Int = 0,
    ): Outgoing {
        val w = Messages.agentData(agentId, sessionId).uuid(groupId)
            .u8(pcode).u8(material).u32(addFlags)
            .u8(pathCurve).u8(profileCurve)
            .u16(pathBegin).u16(pathEnd)
            .u8(pathScaleX).u8(pathScaleY)
            .u8(pathShearX).u8(pathShearY)
            .u8(pathTwist).u8(pathTwistBegin).u8(pathRadiusOffset)
            .u8(pathTaperX).u8(pathTaperY)
            .u8(pathRevolutions).u8(pathSkew)
            .u16(profileBegin).u16(profileEnd).u16(profileHollow)
            .u8(if (bypassRaycast) 1 else 0)
            .vec3(rayStartX, rayStartY, rayStartZ).vec3(rayEndX, rayEndY, rayEndZ)
            .uuid(rayTargetId).u8(if (rayEndIsIntersection) 1 else 0)
            .vec3(scaleX, scaleY, scaleZ).quat(rotX, rotY, rotZ)
            .u8(state)
        return Outgoing(Msg.ObjectAdd, w.toByteArray(), true)
    }

    /**
     * Set (or clear) one ExtraParams entry on an object (message_template.msg:
     * ObjectExtraParams, Low 99, Zerocoded) — the viewer-to-simulator half of the
     * ExtraParams block the simulator echoes in ObjectUpdate. [paramType] is the
     * LLNetworkData extra-parameter type (0x80 PARAMS_RENDER_MATERIAL carries an
     * LLRenderMaterialParams payload: U32 face count + one UUID per face);
     * [paramData] is the raw ParamData bytes (Variable 1, at most 255 bytes).
     * [paramInUse] false clears the parameter.
     */
    fun objectExtraParams(agentId: UUID, sessionId: UUID, localId: Long, paramType: Int, paramInUse: Boolean, paramData: ByteArray): Outgoing {
        require(!app.linkpoint.core.scene.LocalMeshRegistry.containsSyntheticUuidInExtraParam(paramType, paramData)) {
            "Refusing to transmit synthetic local mesh UUID in ObjectExtraParams"
        }
        val w = Messages.agentData(agentId, sessionId)
            .u8(1).u32(localId).u16(paramType).bool(paramInUse).u32(paramData.size.toLong()).bin1(paramData)
        return Outgoing(Msg.ObjectExtraParams, w.toByteArray(), true)
    }

    /** Delete objects by local id (message_template.msg: ObjectDelete, Low 89, Zerocoded). */
    fun objectDelete(agentId: UUID, sessionId: UUID, localIds: List<Long>, force: Boolean = false): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId).bool(force).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectDelete, w.toByteArray(), true)
    }

    /** Select objects by local id so the simulator sends full [Msg.ObjectProperties] (Low 110, Zerocoded). */
    fun objectSelect(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectSelect, w.toByteArray(), true)
    }

    /** Deselect objects after querying their properties (Low 111, Zerocoded). */
    fun objectDeselect(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectDeselect, w.toByteArray(), true)
    }

    /** Lightweight object hover/inspect properties request (`RequestObjectPropertiesFamily`, Medium 5). */
    fun requestObjectPropertiesFamily(
        agentId: UUID,
        sessionId: UUID,
        objectId: UUID,
        requestFlags: Long = 0L,
    ): Outgoing = Outgoing(
        Msg.RequestObjectPropertiesFamily,
        Messages.agentData(agentId, sessionId).u32(requestFlags).uuid(objectId).toByteArray(),
        true,
    )

    /** Query an object's scripted L$ pay buttons and default price (RequestPayPrice, Low 161). */
    fun requestPayPrice(objectId: UUID): Outgoing = Outgoing(Msg.RequestPayPrice, WireWriter().uuid(objectId).toByteArray(), true)

    /**
     * Take / return / derez objects into inventory (DeRezObject, Low 291).
     * [destination]: [DEST_TAKE_TO_INVENTORY] (4) = Take to Inventory,
     * [DEST_TAKE_COPY] (1) = Take Copy, [DEST_TRASH] (6) = Move to Trash,
     * [DEST_RETURN_TO_OWNER] (9) = Return to Owner.
     */
    fun deRezObject(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        destination: Int = Messages.DEST_TAKE_TO_INVENTORY,
        destFolderId: UUID = Messages.NULL_UUID,
        groupId: UUID = Messages.NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(destination)
            .uuid(destFolderId)
            .uuid(transactionId) // TransactionID
            .u8(1) // PacketCount
            .u8(0) // PacketNumber
            .u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.DeRezObject, w.toByteArray(), true)
    }

    /**
     * Update an object's position, rotation, and/or scale (MultipleObjectUpdate, Medium 2).
     * Type bitmask: 0x01 = Position, 0x02 = Rotation (packed XYZ quat), 0x04 = Scale.
     */
    fun multipleObjectUpdate(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        position: Vec3? = null,
        rotationXyz: Vec3? = null,
        scale: Vec3? = null,
    ): Outgoing {
        var type = 0
        val data = WireWriter()
        if (position != null) {
            type = type or 0x01
            data.vec3(position.x, position.y, position.z)
        }
        if (rotationXyz != null) {
            type = type or 0x02
            data.quat(rotationXyz.x, rotationXyz.y, rotationXyz.z)
        }
        if (scale != null) {
            type = type or 0x04
            data.vec3(scale.x, scale.y, scale.z)
        }
        val w = Messages.agentData(agentId, sessionId)
            .u8(1)
            .u32(localId)
            .u8(type)
            .bin1(data.toByteArray())
        return Outgoing(Msg.MultipleObjectUpdate, w.toByteArray(), true)
    }

    /**
     * Encode multiple object transform updates into one or more MTU-safe `MultipleObjectUpdate`
     * (Medium 2) packets, chunking `ObjectData` blocks under [maxBodyBytes] (default 1100 bytes)
     * and the 255-block `u8` count ceiling.
     */
    fun multipleObjectUpdateBatch(
        agentId: UUID,
        sessionId: UUID,
        updates: List<Messages.ObjectTransformUpdate>,
        maxBodyBytes: Int = Messages.MAX_MULTI_UPDATE_BODY_BYTES,
    ): List<Outgoing> {
        val encodedEntries = ArrayList<Pair<Long, Pair<Int, ByteArray>>>(updates.size)
        for (update in updates) {
            var type = 0
            val data = WireWriter()
            if (update.position != null) {
                type = type or 0x01
                data.vec3(update.position.x, update.position.y, update.position.z)
            }
            if (update.rotationXyz != null) {
                type = type or 0x02
                data.quat(update.rotationXyz.x, update.rotationXyz.y, update.rotationXyz.z)
            }
            if (update.scale != null) {
                type = type or 0x04
                data.vec3(update.scale.x, update.scale.y, update.scale.z)
            }
            if (type == 0) continue
            encodedEntries += update.localId to (type to data.toByteArray())
        }
        if (encodedEntries.isEmpty()) return emptyList()

        val fixedHeaderBytes = 32 + 1 // AgentData (32) + ObjectData count u8 (1)
        val packets = mutableListOf<Outgoing>()
        val currentChunk = mutableListOf<Pair<Long, Pair<Int, ByteArray>>>()
        var currentBytes = fixedHeaderBytes

        fun flushChunk() {
            if (currentChunk.isEmpty()) return
            val w = Messages.agentData(agentId, sessionId).u8(currentChunk.size)
            for ((localId, typeAndPayload) in currentChunk) {
                w.u32(localId)
                    .u8(typeAndPayload.first)
                    .bin1(typeAndPayload.second)
            }
            packets += Outgoing(Msg.MultipleObjectUpdate, w.toByteArray(), true)
            currentChunk.clear()
            currentBytes = fixedHeaderBytes
        }

        for (entry in encodedEntries) {
            // ObjectLocalID (4) + Type (1) + Data length u8 (1) + payload bytes
            val entryBytes = 6 + entry.second.second.size
            if (currentChunk.isNotEmpty() && (currentChunk.size >= 255 || currentBytes + entryBytes > maxBodyBytes)) {
                flushChunk()
            }
            currentChunk += entry
            currentBytes += entryBytes
        }
        flushChunk()
        return packets
    }

    /**
     * Attach a single inventory object to an attachment point (`RezSingleAttachmentFromInv`, Low 395).
     * When [append] is true (or [ATTACHMENT_ADD_FLAG] is already set in [attachmentPt]), bit `0x80`
     * is set on `AttachmentPt` so the simulator appends without replacing existing attachments on that point.
     */
    fun rezSingleAttachmentFromInv(
        agentId: UUID,
        sessionId: UUID,
        itemId: UUID,
        ownerId: UUID = agentId,
        attachmentPt: Int = 0,
        append: Boolean = false,
        itemFlags: Int = 0,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        nextOwnerMask: Long = 0L,
        name: String = "",
        description: String = "",
    ): Outgoing {
        val wireAttachmentPt = (attachmentPt and 0xFF) or (if (append) 0x80 else 0)
        return Outgoing(
            Msg.RezSingleAttachmentFromInv,
            Messages.agentData(agentId, sessionId)
                .uuid(itemId)
                .uuid(ownerId)
                .u8(wireAttachmentPt)
                .u32(itemFlags.toLong() and 0xFFFFFFFFL) // ItemFlags
                .u32(groupMask and 0xFFFFFFFFL) // GroupMask
                .u32(everyoneMask and 0xFFFFFFFFL) // EveryoneMask
                .u32(nextOwnerMask and 0xFFFFFFFFL) // NextOwnerMask
                .str1(truncateUtf8Bytes(name, 254))
                .str1(truncateUtf8Bytes(description, 254))
                .toByteArray(),
            true,
        )
    }

    /**
     * Attach multiple inventory objects in a single packet (`RezMultipleAttachmentsFromInv`, Low 396).
     * Layout follows `message_template.msg`: `AgentData`, `HeaderData` (`CompoundMsgID`, `TotalObjects`,
     * `FirstDetachAll`), and variable `ObjectData` blocks.
     */
    fun rezMultipleAttachmentsFromInv(
        agentId: UUID,
        sessionId: UUID,
        items: List<Messages.AttachmentRezItem>,
        compoundMsgId: UUID = UUID.randomUUID(),
        totalObjects: Int = items.size,
        firstDetachAll: Boolean = false,
    ): Outgoing {
        require(items.size in 1..255) { "RezMultipleAttachmentsFromInv requires 1..255 items" }
        require(totalObjects in 1..255) { "TotalObjects must be in 1..255" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(compoundMsgId)
            .u8(totalObjects)
            .bool(firstDetachAll)
            .u8(items.size)
        for (item in items) {
            w.uuid(item.itemId)
                .uuid(item.ownerId)
                .u8(item.attachmentPt and 0xFF)
                .u32(item.itemFlags)
                .u32(item.groupMask)
                .u32(item.everyoneMask)
                .u32(item.nextOwnerMask)
                .str1(truncateUtf8Bytes(item.name, 254))
                .str1(truncateUtf8Bytes(item.description, 254))
        }
        return Outgoing(Msg.RezMultipleAttachmentsFromInv, w.toByteArray(), true)
    }

    /**
     * Chunk [items] into one or more MTU-safe `RezMultipleAttachmentsFromInv` (Low 396) packets.
     * Within each compound batch (up to 255 items), all packets share the same `CompoundMsgID`
     * and `TotalObjects`, and only the very first packet carries [firstDetachAll].
     */
    fun rezMultipleAttachmentsFromInvChunked(
        agentId: UUID,
        sessionId: UUID,
        items: List<Messages.AttachmentRezItem>,
        firstDetachAll: Boolean = false,
        maxBodyBytes: Int = Messages.MAX_MULTI_ATTACH_BODY_BYTES,
    ): List<Outgoing> {
        if (items.isEmpty()) return emptyList()
        val fixedHeaderBytes = 32 + 18 + 1 // AgentData (32) + HeaderData (18) + ObjectData count (1)
        val out = mutableListOf<Outgoing>()
        var isFirstPacketOverall = true
        for (batch in items.chunked(255)) {
            val compoundId = UUID.randomUUID()
            val totalObjects = batch.size
            val currentChunk = mutableListOf<Messages.AttachmentRezItem>()
            var currentBytes = fixedHeaderBytes
            for (item in batch) {
                val nameBytes = truncateUtf8Bytes(item.name, 254).toByteArray(Charsets.UTF_8).size
                val descBytes = truncateUtf8Bytes(item.description, 254).toByteArray(Charsets.UTF_8).size
                // ItemID(16) + OwnerID(16) + AttachmentPt(1) + 4*U32(16) + str1(1+name+1) + str1(1+desc+1)
                val itemBytes = 49 + (nameBytes + 2) + (descBytes + 2)
                if (currentChunk.isNotEmpty() && currentBytes + itemBytes > maxBodyBytes) {
                    out += rezMultipleAttachmentsFromInv(
                        agentId = agentId,
                        sessionId = sessionId,
                        items = currentChunk.toList(),
                        compoundMsgId = compoundId,
                        totalObjects = totalObjects,
                        firstDetachAll = isFirstPacketOverall && firstDetachAll,
                    )
                    isFirstPacketOverall = false
                    currentChunk.clear()
                    currentBytes = fixedHeaderBytes
                }
                currentChunk += item
                currentBytes += itemBytes
            }
            if (currentChunk.isNotEmpty()) {
                out += rezMultipleAttachmentsFromInv(
                    agentId = agentId,
                    sessionId = sessionId,
                    items = currentChunk.toList(),
                    compoundMsgId = compoundId,
                    totalObjects = totalObjects,
                    firstDetachAll = isFirstPacketOverall && firstDetachAll,
                )
                isFirstPacketOverall = false
            }
        }
        return out
    }

    /**
     * Attach one or more rezzed world objects to [attachmentPt] (`ObjectAttach`, Low 112).
     * Set bit [ATTACHMENT_ADD_FLAG] (`0x80`) on [attachmentPt] to stack without replacing.
     */
    fun objectAttach(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
        rotationX: Float = 0f,
        rotationY: Float = 0f,
        rotationZ: Float = 0f,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectAttach requires 1..255 localIds" }
        val w = Messages.agentData(agentId, sessionId)
            .u8(attachmentPt and 0xFF)
            .u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId).quat(rotationX, rotationY, rotationZ)
        }
        return Outgoing(Msg.ObjectAttach, w.toByteArray(), true)
    }

    /** Detach one or more worn scene objects by local ID (`ObjectDetach`, Low 113). */
    fun objectDetach(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectDetach requires 1..255 localIds" }
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId)
        }
        return Outgoing(Msg.ObjectDetach, w.toByteArray(), true)
    }

    /** Drop one or more worn scene objects onto land by local ID (`ObjectDrop`, Low 114). */
    fun objectDrop(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectDrop requires 1..255 localIds" }
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId)
        }
        return Outgoing(Msg.ObjectDrop, w.toByteArray(), true)
    }

    /** Detach an attachment back into inventory (DetachAttachmentIntoInv, Low 397). */
    fun detachAttachmentIntoInv(agentId: UUID, itemId: UUID): Outgoing = Outgoing(
        Msg.DetachAttachmentIntoInv,
        WireWriter().uuid(agentId).uuid(itemId).toByteArray(),
        true,
    )

    /** Rez an inventory object into the world at [rayEnd] (RezObject, Low 293). */
    fun rezObject(
        agentId: UUID,
        sessionId: UUID,
        itemId: UUID,
        folderId: UUID,
        assetId: UUID = Messages.NULL_UUID,
        invType: Int = 6,
        assetType: Int = 6,
        rayStart: Vec3,
        rayEnd: Vec3,
        name: String,
        description: String = "",
        agentGroupId: UUID = Messages.NULL_UUID,
        itemGroupId: UUID = Messages.NULL_UUID,
        creatorId: UUID = agentId,
        ownerId: UUID = agentId,
        lastOwnerId: UUID = Messages.NULL_UUID,
        baseMask: Long = 0x7FFFFFFFL,
        ownerMask: Long = 0x7FFFFFFFL,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        nextOwnerMask: Long = 0x7FFFFFFFL,
        groupOwned: Boolean = false,
        flags: Int = 0,
        saleType: Int = 0,
        salePrice: Int = 0,
        creationDate: Int = 0,
        crc32: Long = 0L,
        bypassRaycast: Boolean = true,
        rezSelected: Boolean = false,
        removeItem: Boolean = false,
        rayTargetId: UUID = Messages.NULL_UUID,
        rayEndIsIntersection: Boolean = false,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing {
        val effectiveCreatorId = if (creatorId == Messages.NULL_UUID) agentId else creatorId
        val effectiveOwnerId = if (ownerId == Messages.NULL_UUID) agentId else ownerId
        val effectiveCrc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = folderId,
            creatorId = effectiveCreatorId,
            ownerId = effectiveOwnerId,
            lastOwnerId = lastOwnerId,
            groupId = itemGroupId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            everyoneMask = everyoneMask,
            groupMask = groupMask,
            nextOwnerMask = nextOwnerMask,
            assetId = assetId,
            assetType = assetType,
            invType = invType,
            flags = flags,
            salePrice = salePrice,
            saleType = saleType,
            creationDate = creationDate,
        )
        return Outgoing(
            Msg.RezObject,
            Messages.agentData(agentId, sessionId)
                .uuid(agentGroupId)
                // RezData
                .uuid(Messages.NULL_UUID) // FromTaskID
                .u8(if (bypassRaycast) 1 else 0) // BypassRaycast
                .vec3(rayStart.x, rayStart.y, rayStart.z)
                .vec3(rayEnd.x, rayEnd.y, rayEnd.z)
                .uuid(rayTargetId) // RayTargetID
                .u8(if (rayEndIsIntersection) 1 else 0) // RayEndIsIntersection
                .u8(if (rezSelected) 1 else 0) // RezSelected
                .u8(if (removeItem) 1 else 0) // RemoveItem
                .u32(flags.toLong() and 0xFFFFFFFFL) // ItemFlags
                .u32(groupMask and 0xFFFFFFFFL) // GroupMask
                .u32(everyoneMask and 0xFFFFFFFFL) // EveryoneMask
                .u32(nextOwnerMask and 0xFFFFFFFFL) // NextOwnerMask
                // InventoryData
                .uuid(itemId)
                .uuid(folderId)
                .uuid(effectiveCreatorId) // CreatorID
                .uuid(effectiveOwnerId) // OwnerID
                .uuid(itemGroupId) // GroupID
                .u32(baseMask and 0xFFFFFFFFL) // BaseMask
                .u32(ownerMask and 0xFFFFFFFFL) // OwnerMask
                .u32(groupMask and 0xFFFFFFFFL) // GroupMask
                .u32(everyoneMask and 0xFFFFFFFFL) // EveryoneMask
                .u32(nextOwnerMask and 0xFFFFFFFFL) // NextOwnerMask
                .bool(groupOwned) // GroupOwned
                .uuid(transactionId) // TransactionID
                .u8(assetType and 0xFF) // Type
                .u8(invType and 0xFF) // InvType
                .u32(flags.toLong() and 0xFFFFFFFFL) // Flags
                .u8(saleType and 0xFF) // SaleType
                .s32(salePrice) // SalePrice
                .str1(truncateUtf8Bytes(name, 254))
                .str1(truncateUtf8Bytes(description, 254))
                .s32(creationDate) // CreationDate
                .u32(effectiveCrc) // CRC
                .toByteArray(),
            true,
        )
    }

    /**
     * Restore an inventory object to its last recorded in-world position and rotation
     * (RezRestoreToWorld, Low 425, NotTrusted, Unencoded, UDPDeprecated in message_template.msg).
     *
     * Encodes `AgentData` (`AgentID`, `SessionID`) and the 21-field `InventoryData` block
     * without `AgentData.GroupID` or a `RezData` block, with `zeroCoded = false`.
     */
    fun rezRestoreToWorld(
        agentId: UUID,
        sessionId: UUID,
        itemId: UUID,
        folderId: UUID,
        assetId: UUID = Messages.NULL_UUID,
        invType: Int = 6,
        assetType: Int = 6,
        name: String,
        description: String = "",
        itemGroupId: UUID = Messages.NULL_UUID,
        creatorId: UUID = agentId,
        ownerId: UUID = agentId,
        lastOwnerId: UUID = Messages.NULL_UUID,
        baseMask: Long = 0x7FFFFFFFL,
        ownerMask: Long = 0x7FFFFFFFL,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        nextOwnerMask: Long = 0x7FFFFFFFL,
        groupOwned: Boolean = false,
        flags: Int = 0,
        saleType: Int = 0,
        salePrice: Int = 0,
        creationDate: Int = 0,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing {
        val effectiveCreatorId = if (creatorId == Messages.NULL_UUID) agentId else creatorId
        val effectiveOwnerId = if (ownerId == Messages.NULL_UUID) agentId else ownerId
        val effectiveCrc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = folderId,
            creatorId = effectiveCreatorId,
            ownerId = effectiveOwnerId,
            lastOwnerId = lastOwnerId,
            groupId = itemGroupId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            everyoneMask = everyoneMask,
            groupMask = groupMask,
            nextOwnerMask = nextOwnerMask,
            assetId = assetId,
            assetType = assetType,
            invType = invType,
            flags = flags,
            salePrice = salePrice,
            saleType = saleType,
            creationDate = creationDate,
        )
        return Outgoing(
            id = Msg.RezRestoreToWorld,
            body = Messages.agentData(agentId, sessionId)
                // InventoryData (21 fields)
                .uuid(itemId)
                .uuid(folderId)
                .uuid(effectiveCreatorId) // CreatorID
                .uuid(effectiveOwnerId) // OwnerID
                .uuid(itemGroupId) // GroupID
                .u32(baseMask and 0xFFFFFFFFL) // BaseMask
                .u32(ownerMask and 0xFFFFFFFFL) // OwnerMask
                .u32(groupMask and 0xFFFFFFFFL) // GroupMask
                .u32(everyoneMask and 0xFFFFFFFFL) // EveryoneMask
                .u32(nextOwnerMask and 0xFFFFFFFFL) // NextOwnerMask
                .bool(groupOwned) // GroupOwned
                .uuid(transactionId) // TransactionID
                .u8(assetType and 0xFF) // Type
                .u8(invType and 0xFF) // InvType
                .u32(flags.toLong() and 0xFFFFFFFFL) // Flags
                .u8(saleType and 0xFF) // SaleType
                .s32(salePrice) // SalePrice
                .str1(truncateUtf8Bytes(name, 254))
                .str1(truncateUtf8Bytes(description, 254))
                .s32(creationDate) // CreationDate
                .u32(effectiveCrc) // CRC
                .toByteArray(),
            reliable = true,
            zeroCoded = false,
        )
    }

    fun objectBuy(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        saleType: Int,
        salePrice: Int,
        categoryId: UUID = Messages.NULL_UUID,
        groupId: UUID = Messages.NULL_UUID,
    ): Outgoing = Outgoing(
        Msg.ObjectBuy,
        Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .uuid(categoryId)
            .u8(1)
            .u32(localId)
            .u8(saleType and 0xFF)
            .s32(salePrice)
            .toByteArray(),
        true,
    )

    fun objectName(agentId: UUID, sessionId: UUID, localId: Long, name: String): Outgoing = Outgoing(
        Msg.ObjectName,
        Messages.agentData(agentId, sessionId).u8(1).u32(localId).str1(name.take(63)).toByteArray(),
        true,
    )

    fun objectDescription(agentId: UUID, sessionId: UUID, localId: Long, description: String): Outgoing = Outgoing(
        Msg.ObjectDescription,
        Messages.agentData(agentId, sessionId).u8(1).u32(localId).str1(description.take(127)).toByteArray(),
        true,
    )

    fun objectShape(agentId: UUID, sessionId: UUID, localId: Long, params: PrimParams): Outgoing {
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
            Messages.agentData(agentId, sessionId)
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

    fun objectFlagUpdate(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
        extraPhysics: app.linkpoint.core.scene.ObjectPhysicsData? = null,
    ): Outgoing {
        val w = Messages.agentData(agentId, sessionId)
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

    /**
     * Update object click action (`ObjectClickAction`, Low 95, NotTrusted, Unencoded).
     * `AgentData { AgentID, SessionID }`, `ObjectData Variable { ObjectLocalID U32, ClickAction U8 }`.
     */
    fun objectClickAction(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        clickAction: Int,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectClickAction requires between 1 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId).u8(clickAction and 0xFF)
        }
        return Outgoing(Msg.ObjectClickAction, w.toByteArray(), reliable = true, zeroCoded = false)
    }

    /**
     * Update object physical material (`ObjectMaterial`, Low 97, NotTrusted, Zerocoded).
     * `AgentData { AgentID, SessionID }`, `ObjectData Variable { ObjectLocalID U32, Material U8 }`.
     */
    fun objectMaterial(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        material: Int,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectMaterial requires between 1 and 255 localIds" }
        val normalized = material and PhysicalMaterial.MASK
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId).u8(normalized)
        }
        return Outgoing(Msg.ObjectMaterial, w.toByteArray(), reliable = true, zeroCoded = true)
    }

    /**
     * Transfer object ownership or deed to a group (`ObjectOwner`, Low 100, NotTrusted, Zerocoded).
     * `AgentData { AgentID, SessionID }`, `HeaderData { Override BOOL, OwnerID LLUUID, GroupID LLUUID }`,
     * `ObjectData Variable { ObjectLocalID U32 }`.
     * When deeding to a group, [ownerId] is [NULL_UUID] and [groupId] is the target group UUID.
     */
    fun objectOwner(
        agentId: UUID,
        sessionId: UUID,
        ownerId: UUID,
        groupId: UUID,
        localIds: List<Long>,
        override: Boolean = false,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectOwner requires between 1 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId)
            .bool(override)
            .uuid(ownerId)
            .uuid(groupId)
            .u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId)
        }
        return Outgoing(Msg.ObjectOwner, w.toByteArray(), reliable = true, zeroCoded = true)
    }

    /**
     * Assign or clear an object's group (`ObjectGroup`, Low 101, NotTrusted, Zerocoded).
     * `AgentData { AgentID, SessionID, GroupID }`, `ObjectData Variable { ObjectLocalID U32 }`.
     */
    fun objectGroup(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        localIds: List<Long>,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectGroup requires between 1 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .u8(localIds.size)
        for (localId in localIds) {
            w.u32(localId)
        }
        return Outgoing(Msg.ObjectGroup, w.toByteArray(), reliable = true, zeroCoded = true)
    }

    fun objectImage(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        textureEntry: ByteArray,
        mediaUrl: String = "",
    ): Outgoing = Outgoing(
        Msg.ObjectImage,
        Messages.agentData(agentId, sessionId)
            .u8(1)
            .u32(localId)
            .str1(mediaUrl.take(254))
            .bin2(textureEntry)
            .toByteArray(),
        true,
    )

    fun objectDuplicate(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        offset: Vec3,
        dupFlags: Long = 0L,
        groupId: UUID = Messages.NULL_UUID,
    ): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId)
            .uuid(groupId)
            .vec3(offset.x, offset.y, offset.z)
            .u32(dupFlags)
            .u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectDuplicate, w.toByteArray(), true)
    }

    /**
     * Duplicate one or more objects onto a raycast target (`ObjectDuplicateOnRay`, Low 91).
     */
    fun objectDuplicateOnRay(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        rayStart: Vec3,
        rayEnd: Vec3,
        groupId: UUID = Messages.NULL_UUID,
        bypassRaycast: Boolean = false,
        rayEndIsIntersection: Boolean = false,
        copyCenters: Boolean = false,
        copyRotates: Boolean = false,
        rayTargetId: UUID = Messages.NULL_UUID,
        dupFlags: Long = 0L,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectDuplicateOnRay requires between 1 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId)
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

    /** Link two or more prims into one linkset (`ObjectLink`, Low 115). The first ID in [localIds] becomes the root prim. */
    fun objectLink(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 2..255) { "ObjectLink requires between 2 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectLink, w.toByteArray(), true)
    }

    fun objectDelink(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 1..255)
        val w = Messages.agentData(agentId, sessionId).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectDelink, w.toByteArray(), true)
    }

    /**
     * Update object permissions (`ObjectPermissions`, Low 105).
     * [field]: 0x01 Base, 0x02 Owner, 0x04 Group, 0x08 Everyone, 0x10 NextOwner.
     * [set]: true to grant bits in [mask], false to revoke bits in [mask].
     */
    fun objectPermissions(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        field: Int,
        set: Boolean,
        mask: Long,
        override: Boolean = false,
    ): Outgoing {
        require(localIds.size in 1..255) { "ObjectPermissions requires between 1 and 255 localIds" }
        val w = Messages.agentData(agentId, sessionId)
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

    fun objectSaleInfo(agentId: UUID, sessionId: UUID, localId: Long, saleType: Int, salePrice: Int): Outgoing = Outgoing(
        Msg.ObjectSaleInfo,
        Messages.agentData(agentId, sessionId)
            .u8(1)
            .u32(localId)
            .u8(saleType and 0xFF)
            .s32(salePrice)
            .toByteArray(),
        true,
    )
}
