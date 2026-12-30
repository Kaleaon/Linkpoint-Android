package app.linkpoint.core.net

import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages.AttachmentRezItem
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import java.util.UUID
import kotlin.math.PI

/** Circuit lifecycle, agent movement, appearance, attachments, gestures, economy, Xfer, and asset transfer packet builders. */
interface MessagesAgentBuilders {
    fun useCircuitCode(code: Int, sessionId: UUID, agentId: UUID) = Outgoing(Msg.UseCircuitCode, WireWriter().u32(code.toLong() and 0xFFFFFFFFL).uuid(sessionId).uuid(agentId).toByteArray(), true)

    fun completeAgentMovement(agentId: UUID, sessionId: UUID, code: Int) = Outgoing(Msg.CompleteAgentMovement, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun regionHandshakeReply(agentId: UUID, sessionId: UUID) = Outgoing(Msg.RegionHandshakeReply, agentData(agentId, sessionId).u32(0).toByteArray(), true)

    /** Bandwidth in bits/s for resend, land, wind, cloud, task, texture and asset. */
    fun agentThrottle(agentId: UUID, sessionId: UUID, code: Int, bps: List<Float> = Messages.DEFAULT_THROTTLE): Outgoing {
        val t = WireWriter().apply { bps.forEach { f32(it) } }.toByteArray()
        return Outgoing(Msg.AgentThrottle, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).u32(0).bin1(t).toByteArray(), true)
    }

    /** Wrap an angle to [-pi, pi] so the quaternion's implied w (cos of half the angle) is never negative. */
    fun wrapAngle(a: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        var x = a % twoPi
        if (x > PI) {
            x -= twoPi
        } else if (x < -PI) {
            x += twoPi
        }
        return x
    }

    /**
     * Scales the seven [DEFAULT_THROTTLE] channels (resend, land, wind, cloud, task, texture,
     * asset) proportionally to [maxBandwidthKbps], clamped to
     * [MIN_MAX_BANDWIDTH_KBPS]..[MAX_MAX_BANDWIDTH_KBPS].
     */
    fun throttleForMaxBandwidthKbps(maxBandwidthKbps: Int): List<Float> {
        val clamped = maxBandwidthKbps.coerceIn(Messages.MIN_MAX_BANDWIDTH_KBPS, Messages.MAX_MAX_BANDWIDTH_KBPS)
        if (clamped == Messages.DEFAULT_MAX_BANDWIDTH_KBPS) return Messages.DEFAULT_THROTTLE
        val scale = clamped.toFloat() / Messages.DEFAULT_MAX_BANDWIDTH_KBPS.toFloat()
        return Messages.DEFAULT_THROTTLE.map { it * scale }
    }

    /** An AgentUpdate carrying camera position, facing orientation, camera basis axes, movement control flags, and agent state bits. */
    fun agentUpdate(
        agentId: UUID,
        sessionId: UUID,
        cameraX: Float = 0f,
        cameraY: Float = 0f,
        cameraZ: Float = 0f,
        farMeters: Float = 128f,
        controlFlags: Long = 0,
        bodyYaw: Float = 0f,
        headRotation: Quat? = null,
        atAxis: Vec3? = null,
        leftAxis: Vec3? = null,
        upAxis: Vec3? = null,
        state: Int = 0,
    ): Outgoing {
        val yaw = wrapAngle(bodyYaw)
        val qz = kotlin.math.sin(yaw / 2f)
        val cosY = kotlin.math.cos(yaw)
        val sinY = kotlin.math.sin(yaw)
        val packedHead = if (headRotation != null) {
            val q = headRotation.normalized()
            if (q.w < 0f) Quat(-q.x, -q.y, -q.z, -q.w) else q
        } else {
            Quat(0f, 0f, qz, kotlin.math.cos(yaw / 2f))
        }
        val camAt = atAxis ?: Vec3(cosY, sinY, 0f)
        val camLeft = leftAxis ?: Vec3(-sinY, cosY, 0f)
        val camUp = upAxis ?: Vec3(0f, 0f, 1f)
        val w = agentData(agentId, sessionId)
            .quat(0f, 0f, qz) // body rotation about Z; w is implied and positive in [-pi, pi]
            .quat(packedHead.x, packedHead.y, packedHead.z) // head rotation (pitch-aware when provided, yaw-aligned by default)
            .u8(state and 0xFF) // state
            .vec3(cameraX, cameraY, cameraZ) // camera centre: the simulator sends objects near here
            .vec3(camAt.x, camAt.y, camAt.z)
            .vec3(camLeft.x, camLeft.y, camLeft.z)
            .vec3(camUp.x, camUp.y, camUp.z)
            .f32(farMeters).u32(controlFlags).u8(0)
        return Outgoing(Msg.AgentUpdate, w.toByteArray(), false)
    }

    /**
     * Encode a `ViewerEffect` (`Medium 17`, NotTrusted, Zerocoded) packet containing a single
     * `EffectLookAt` (`type = 8`) block.
     *
     * When [targetId] is [NULL_UUID], `(targetOffsetX, targetOffsetY, targetOffsetZ)` represents
     * global coordinates; otherwise it is a local offset relative to the target object/avatar
     * (e.g. `(2.5, 0.0, 0.0)` relative to `agentId` for neutral privacy spoofing).
     */
    fun viewerEffectLookAt(
        agentId: UUID,
        sessionId: UUID,
        effectId: UUID,
        sourceId: UUID = agentId,
        targetId: UUID = Messages.NULL_UUID,
        targetOffsetX: Double = 0.0,
        targetOffsetY: Double = 0.0,
        targetOffsetZ: Double = 0.0,
        lookAtType: Int = LookAtTargetType.FREELOOK,
        duration: Float = 0f,
        colorArgb: Int = DEFAULT_VIEWER_EFFECT_COLOR_ARGB,
    ): Outgoing {
        val typeData = WireWriter()
            .uuid(sourceId)
            .uuid(targetId)
            .vec3d(targetOffsetX, targetOffsetY, targetOffsetZ)
            .u8(lookAtType)
            .toByteArray()
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF
        val a = (colorArgb ushr 24) and 0xFF
        val w = agentData(agentId, sessionId)
            .u8(1) // Effect block count
            .uuid(effectId)
            .uuid(agentId)
            .u8(ViewerEffectType.LOOK_AT)
            .f32(duration)
            .u8(r).u8(g).u8(b).u8(a)
            .u8(typeData.size)
            .bytes(typeData)
        return Outgoing(Msg.ViewerEffect, w.toByteArray(), reliable = false, zeroCoded = true)
    }

    /**
     * Encode a `ViewerEffect` (`Medium 17`, NotTrusted, Zerocoded) packet containing a single
     * `EffectPointAt` (`type = 9`) block with 57-byte `TypeData` matching `LLHUDEffectPointAt`.
     *
     * When [targetId] is [NULL_UUID], `(targetOffsetX, targetOffsetY, targetOffsetZ)` represents
     * global coordinates; otherwise it is a local offset relative to the target object.
     */
    fun viewerEffectPointAt(
        agentId: UUID,
        sessionId: UUID,
        effectId: UUID,
        sourceId: UUID = agentId,
        targetId: UUID = Messages.NULL_UUID,
        targetOffsetX: Double = 0.0,
        targetOffsetY: Double = 0.0,
        targetOffsetZ: Double = 0.0,
        pointAtType: Int = PointAtTargetType.SELECT,
        duration: Float = 0f,
        colorArgb: Int = DEFAULT_VIEWER_EFFECT_COLOR_ARGB,
    ): Outgoing {
        val typeData = WireWriter()
            .uuid(sourceId)
            .uuid(targetId)
            .vec3d(targetOffsetX, targetOffsetY, targetOffsetZ)
            .u8(pointAtType)
            .toByteArray()
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF
        val a = (colorArgb ushr 24) and 0xFF
        val w = agentData(agentId, sessionId)
            .u8(1) // Effect block count
            .uuid(effectId)
            .uuid(agentId)
            .u8(ViewerEffectType.POINT_AT)
            .f32(duration)
            .u8(r).u8(g).u8(b).u8(a)
            .u8(typeData.size)
            .bytes(typeData)
        return Outgoing(Msg.ViewerEffect, w.toByteArray(), reliable = false, zeroCoded = true)
    }

    /** Request to sit on an in-world object (AgentRequestSit, High 6). */
    fun agentRequestSit(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
    ): Outgoing = Outgoing(
        Msg.AgentRequestSit,
        agentData(agentId, sessionId).uuid(targetId).vec3(offsetX, offsetY, offsetZ).toByteArray(),
        true,
    )

    /** Confirm sit after sit-target response (AgentSit, High 7). */
    fun agentSit(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentSit, agentData(agentId, sessionId).toByteArray(), true)

    /** Toggle server-side Always Run flag (SetAlwaysRun, Low 88). */
    fun setAlwaysRun(agentId: UUID, sessionId: UUID, alwaysRun: Boolean): Outgoing = Outgoing(Msg.SetAlwaysRun, agentData(agentId, sessionId).bool(alwaysRun).toByteArray(), true)

    /** Query an object's scripted L$ pay buttons and default price (RequestPayPrice, Low 161). */
    fun requestPayPrice(objectId: UUID): Outgoing = Outgoing(Msg.RequestPayPrice, WireWriter().uuid(objectId).toByteArray(), true)

    /** Pay L$ to an object or resident (MoneyTransferRequest, Low 311). */
    fun moneyTransferRequest(
        agentId: UUID,
        sessionId: UUID,
        destId: UUID,
        amount: Int,
        transactionType: Int = 5008, // TRANS_PAY_OBJECT (5001 for gift)
        description: String = "",
        flags: Int = 0,
    ): Outgoing = Outgoing(
        Msg.MoneyTransferRequest,
        agentData(agentId, sessionId)
            .uuid(agentId)
            .uuid(destId)
            .u8(flags)
            .s32(amount)
            .u8(0)
            .u8(0)
            .s32(transactionType)
            .str1(PaymentValidator.sanitizeDescription(description))
            .toByteArray(),
        true,
    )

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
            agentData(agentId, sessionId)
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
        items: List<AttachmentRezItem>,
        compoundMsgId: UUID = UUID.randomUUID(),
        totalObjects: Int = items.size,
        firstDetachAll: Boolean = false,
    ): Outgoing {
        require(items.size in 1..255) { "RezMultipleAttachmentsFromInv requires 1..255 items" }
        require(totalObjects in 1..255) { "TotalObjects must be in 1..255" }
        val w = agentData(agentId, sessionId)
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
        items: List<AttachmentRezItem>,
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
            val currentChunk = mutableListOf<AttachmentRezItem>()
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
        val w = agentData(agentId, sessionId)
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
        val w = agentData(agentId, sessionId).u8(localIds.size)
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
        val w = agentData(agentId, sessionId).u8(localIds.size)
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

    /** Request a file or vfile over the Second Life Xfer system (`RequestXfer`, Low 156). */
    fun requestXfer(
        xferId: Long,
        filename: String,
        filePath: Int = Messages.XFER_FILE_PATH_CACHE,
        deleteOnCompletion: Boolean = true,
        useBigPackets: Boolean = false,
        vFileId: UUID = Messages.NULL_UUID,
        vFileType: Int = -1,
    ): Outgoing = Outgoing(
        Msg.RequestXfer,
        WireWriter()
            .u64(xferId)
            .str1(truncateUtf8Bytes(filename, 254))
            .u8(filePath)
            .bool(deleteOnCompletion)
            .bool(useBigPackets)
            .uuid(vFileId)
            .s16(vFileType)
            .toByteArray(),
        true,
    )

    /** Acknowledge an Xfer data packet (`ConfirmXferPacket`, High 19). */
    fun confirmXferPacket(xferId: Long, packet: Long): Outgoing = Outgoing(
        Msg.ConfirmXferPacket,
        WireWriter().u64(xferId).u32(packet and 0x0FFFFFFFL).toByteArray(),
        false,
    )

    /** Abort an in-flight Xfer (`AbortXfer`, Low 157). */
    fun abortXfer(xferId: Long, result: Int): Outgoing = Outgoing(
        Msg.AbortXfer,
        WireWriter().u64(xferId).s32(result).toByteArray(),
        true,
    )

    /** Build a `SendXferPacket` (High 18) frame; when [packetNum] == 0 and [totalSizePrefix] != null, prefixes S32 size. */
    fun sendXferPacket(
        xferId: Long,
        packetNum: Int,
        payload: ByteArray,
        isLast: Boolean,
        totalSizePrefix: Int? = if (packetNum == 0) payload.size else null,
    ): Outgoing {
        val wirePacket = (packetNum.toLong() and 0x0FFFFFFFL) or (if (isLast) Messages.XFER_EOF_FLAG else 0L)
        val data = if (totalSizePrefix != null) {
            WireWriter().s32(totalSizePrefix).bytes(payload).toByteArray()
        } else {
            payload
        }
        return Outgoing(
            Msg.SendXferPacket,
            WireWriter().u64(xferId).u32(wirePacket).bin2(data).toByteArray(),
            false,
        )
    }

    /**
     * Legacy UDP `AssetUploadRequest` (Low 333) for OpenSim or regions without `UpdateAgentInventory`.
     * Encodes `AssetBlock { TransactionID, Type (S8), Tempfile, StoreLocal, AssetData (Variable 2) }`.
     */
    fun assetUploadRequest(
        transactionId: UUID,
        assetType: Int,
        assetData: ByteArray,
        tempfile: Boolean = false,
        storeLocal: Boolean = false,
    ): Outgoing = Outgoing(
        Msg.AssetUploadRequest,
        WireWriter()
            .uuid(transactionId)
            .u8(assetType and 0xFF)
            .bool(tempfile)
            .bool(storeLocal)
            .bin2(assetData)
            .toByteArray(),
        true,
    )

    /**
     * UDP `TransferRequest` (Low 153, NotTrusted, Zerocoded).
     * Encodes `TransferInfo { TransferID, ChannelType (S32), SourceType (S32), Priority (F32), Params (Variable 2) }`.
     */
    fun transferRequest(
        transferId: UUID,
        channelType: Int = Messages.TRANSFER_CHANNEL_ASSET,
        sourceType: Int = Messages.TRANSFER_SOURCE_ASSET,
        priority: Float = 100.0f,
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

    /**
     * Convenience `TransferRequest` for fetching an asset by UUID and Second Life `AssetType`
     * (`LLTST_ASSET = 2`, `Params = AssetID (LLUUID) + AssetType (S32)`).
     */
    fun transferAssetRequest(
        transferId: UUID,
        assetId: UUID,
        assetType: Int,
        priority: Float = 100.0f,
    ): Outgoing = transferRequest(
        transferId = transferId,
        channelType = Messages.TRANSFER_CHANNEL_ASSET,
        sourceType = Messages.TRANSFER_SOURCE_ASSET,
        priority = priority,
        params = WireWriter().uuid(assetId).s32(assetType).toByteArray(),
    )

    /**
     * Convenience `TransferRequest` for fetching an inventory or task-inventory asset via the
     * simulator (`LLTST_SIM_INV_ITEM = 3`).
     *
     * Encodes `LLTransferSourceParamsInvItem` (100 bytes):
     * `AgentID (LLUUID) + SessionID (LLUUID) + OwnerID (LLUUID) + TaskID (LLUUID) +
     * ItemID (LLUUID) + AssetID (LLUUID) + AssetType (S32)`.
     */
    fun transferSimInvItemRequest(
        transferId: UUID,
        agentId: UUID,
        sessionId: UUID,
        ownerId: UUID,
        taskId: UUID,
        itemId: UUID,
        assetId: UUID = UUID(0L, 0L),
        assetType: Int,
        priority: Float = 100.0f,
    ): Outgoing = transferRequest(
        transferId = transferId,
        channelType = Messages.TRANSFER_CHANNEL_ASSET,
        sourceType = Messages.TRANSFER_SOURCE_SIM_INV_ITEM,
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

    /**
     * UDP `TransferAbort` (Low 155, NotTrusted, Zerocoded).
     * Encodes `TransferInfo { TransferID, ChannelType (S32) }`.
     */
    fun transferAbort(
        transferId: UUID,
        channelType: Int = Messages.TRANSFER_CHANNEL_ASSET,
    ): Outgoing = Outgoing(
        Msg.TransferAbort,
        WireWriter()
            .uuid(transferId)
            .s32(channelType)
            .toByteArray(),
        reliable = true,
        zeroCoded = true,
    )

    /** Server-side `TransferInfo` (Low 154, Trusted, Zerocoded) builder (used in tests). */
    fun transferInfo(
        transferId: UUID,
        channelType: Int = Messages.TRANSFER_CHANNEL_ASSET,
        targetType: Int = 0,
        status: Int = Messages.TRANSFER_STATUS_OK,
        size: Int,
        params: ByteArray = ByteArray(0),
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

    /** Server-side `TransferPacket` (High 17, Trusted, Unencoded) builder (used in tests). */
    fun transferPacket(
        transferId: UUID,
        channelType: Int = Messages.TRANSFER_CHANNEL_ASSET,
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

    /**
     * UDP `RequestImage` (High 8, NotTrusted, Unencoded).
     * Encodes `AgentData { AgentID, SessionID }` + `RequestImage[1] { Image, DiscardLevel (S8), DownloadPriority (F32), Packet (U32), Type (U8) }`.
     */
    fun requestImage(
        agentId: UUID,
        sessionId: UUID,
        imageId: UUID,
        discardLevel: Int = 0,
        downloadPriority: Float = 1_013_000.0f,
        packet: Long = 0L,
        type: Int = 0,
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

    /** Server-side `ImageData` (High 9, Trusted, Unencoded) builder (used in tests). */
    fun imageData(
        imageId: UUID,
        codec: Int = 2,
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

    /** Server-side `ImagePacket` (High 10, Trusted, Unencoded) builder (used in tests). */
    fun imagePacket(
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

    /** Server-side `ImageNotInDatabase` (Low 86, Trusted, Unencoded) builder (used in tests). */
    fun imageNotInDatabase(imageId: UUID): Outgoing = Outgoing(
        Msg.ImageNotInDatabase,
        WireWriter().uuid(imageId).toByteArray(),
        reliable = true,
    )

    fun agentDataUpdateRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentDataUpdateRequest, agentData(agentId, sessionId).toByteArray(), true)

    fun moneyBalanceRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.MoneyBalanceRequest, agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

    fun activateGestures(agentId: UUID, sessionId: UUID, gestures: List<Pair<UUID, UUID>>): Outgoing {
        val w = agentData(agentId, sessionId).u32(0).u8(gestures.size.coerceAtMost(255))
        for ((itemId, assetId) in gestures.take(255)) {
            w.uuid(itemId).uuid(assetId).u32(0)
        }
        return Outgoing(Msg.ActivateGestures, w.toByteArray(), true)
    }

    fun deactivateGestures(agentId: UUID, sessionId: UUID, itemIds: List<UUID>): Outgoing {
        val w = agentData(agentId, sessionId).u32(0).u8(itemIds.size.coerceAtMost(255))
        for (itemId in itemIds.take(255)) {
            w.uuid(itemId).u32(0)
        }
        return Outgoing(Msg.DeactivateGestures, w.toByteArray(), true)
    }

    /** Start or stop an avatar animation (`AgentAnimation`, High 5). */
    fun agentAnimation(agentId: UUID, sessionId: UUID, animId: UUID, start: Boolean = true): Outgoing = agentAnimations(agentId, sessionId, listOf(animId to start))

    /** Atomically start and/or stop multiple avatar animations (`AgentAnimation`, High 5). */
    fun agentAnimations(agentId: UUID, sessionId: UUID, updates: List<Pair<UUID, Boolean>>): Outgoing {
        val batch = updates.take(255)
        val w = agentData(agentId, sessionId).u8(batch.size)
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
        val w = agentData(agentId, sessionId).u8(list.size)
        for ((itemId, wearableType) in list) {
            w.uuid(itemId).u8(wearableType and 0xFF)
        }
        return Outgoing(Msg.AgentIsNowWearing, w.toByteArray(), true)
    }

    fun agentWearablesRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.AgentWearablesRequest,
        agentData(agentId, sessionId).toByteArray(),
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

    fun agentCachedTexture(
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

    /** `AgentCachedTextureResponse` (Low 385, Trusted, Zerocoded): server-to-client reply with cached bake UUIDs (also used in tests). */
    fun agentCachedTextureResponse(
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

    fun logoutRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.LogoutRequest, agentData(agentId, sessionId).toByteArray(), true)

    /** Notifies the simulator that this UDP circuit is closing (`CloseCircuit`, Fixed 0xFFFFFFFD, Unencoded). */
    fun closeCircuit() = Outgoing(Msg.CloseCircuit, ByteArray(0), reliable = false)

    /** Pause simulator world/object updates while backgrounded (`AgentPause`, Low 78). */
    fun agentPause(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentPause, agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    /** Resume simulator world/object updates when returning to foreground (`AgentResume`, Low 79). */
    fun agentResume(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentResume, agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun startPingCheck(pingId: Int, oldestUnacked: Int = 0) = Outgoing(Msg.StartPingCheck, WireWriter().u8(pingId and 0xFF).u32(oldestUnacked.toLong() and 0xFFFFFFFFL).toByteArray(), false)

    fun completePingCheck(pingId: Int) = Outgoing(Msg.CompletePingCheck, WireWriter().u8(pingId).toByteArray(), false)

    fun packetAck(sequences: List<Int>): Outgoing {
        require(sequences.size in 1..255)
        val w = WireWriter().u8(sequences.size)
        sequences.forEach { w.u32(it.toLong() and 0xFFFFFFFFL) }
        return Outgoing(Msg.PacketAck, w.toByteArray(), false)
    }

    /** Encodes a `SimStats` (Low 140) UDP packet for simulator telemetry or tests. */
    fun simStats(
        regionX: Long = 0L,
        regionY: Long = 0L,
        regionFlags: Long = 0L,
        objectCapacity: Long = 15_000L,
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
}
