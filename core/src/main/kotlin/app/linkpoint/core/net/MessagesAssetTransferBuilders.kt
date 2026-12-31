package app.linkpoint.core.net

import java.util.UUID

interface MessagesAssetTransferBuilders {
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
        Messages.agentData(agentId, sessionId)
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
}
