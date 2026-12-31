package app.linkpoint.core.net

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import java.util.UUID

interface MessagesInventoryBuilders {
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
        Messages.agentData(agentId, sessionId)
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

    fun createInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = Outgoing(
        Msg.CreateInventoryFolder,
        Messages.agentData(agentId, sessionId).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
        true,
    )

    fun updateInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = Outgoing(
        Msg.UpdateInventoryFolder,
        Messages.agentData(agentId, sessionId).u8(1).uuid(folderId).uuid(parentId).u8(type and 0xFF).str1(truncateUtf8Bytes(name, 63)).toByteArray(),
        true,
    )

    fun moveInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, newParentId: UUID) = Outgoing(
        Msg.MoveInventoryFolder,
        Messages.agentData(agentId, sessionId).bool(true).u8(1).uuid(folderId).uuid(newParentId).toByteArray(),
        true,
    )

    fun removeInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
        Msg.RemoveInventoryFolder,
        Messages.agentData(agentId, sessionId).u8(1).uuid(folderId).toByteArray(),
        true,
    )

    fun moveInventoryItem(agentId: UUID, sessionId: UUID, itemId: UUID, newFolderId: UUID, newName: String = "") = Outgoing(
        Msg.MoveInventoryItem,
        Messages.agentData(agentId, sessionId).bool(true).u8(1).uuid(itemId).uuid(newFolderId).str1(truncateUtf8Bytes(newName, 63)).toByteArray(),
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
            Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId)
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
        Messages.agentData(agentId, sessionId).u8(1).uuid(itemId).toByteArray(),
        true,
    )

    fun purgeInventoryDescendents(agentId: UUID, sessionId: UUID, folderId: UUID) = Outgoing(
        Msg.PurgeInventoryDescendents,
        Messages.agentData(agentId, sessionId).uuid(folderId).toByteArray(),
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
        Messages.agentData(agentId, sessionId)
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

    /**
     * Encode `InventoryDescendents` (Low 278) into one or more UDP-safe packets bounded by
     * [maxDatagramBytes] and the 255-entry wire limit while preserving the total [descendents] count.
     */
    fun inventoryDescendentsChunks(
        folderId: UUID,
        ownerId: UUID,
        version: Int,
        descendents: Int,
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        maxDatagramBytes: Int = 1_200,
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

    fun requestTaskInventory(agentId: UUID, sessionId: UUID, localId: Long): Outgoing = Outgoing(
        Msg.RequestTaskInventory,
        Messages.agentData(agentId, sessionId).u32(localId).toByteArray(),
        true,
    )

    /** Rez a new LSL script inside an in-world prim (`RezScript`, Low 304). */
    fun rezScript(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        groupId: UUID = Messages.NULL_UUID,
        enabled: Boolean = true,
        itemId: UUID = Messages.NULL_UUID,
        folderId: UUID = Messages.NULL_UUID,
        name: String = "New Script",
        description: String = "",
        baseMask: Long = 0x7FFFFFFFL,
        ownerMask: Long = 0x7FFFFFFFL,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        nextOwnerMask: Long = 0x0008E000L,
        groupOwned: Boolean = false,
        creationDate: Int = (System.currentTimeMillis() / 1000L).toInt(),
    ): Outgoing {
        val crc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = folderId,
            creatorId = agentId,
            ownerId = agentId,
            lastOwnerId = Messages.NULL_UUID,
            groupId = groupId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            everyoneMask = everyoneMask,
            groupMask = groupMask,
            nextOwnerMask = nextOwnerMask,
            assetId = Messages.NULL_UUID,
            assetType = 10,
            invType = 10,
            flags = 0,
            salePrice = 0,
            saleType = 0,
            creationDate = creationDate,
        )
        val w = Messages.agentData(agentId, sessionId)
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
            .uuid(Messages.NULL_UUID) // TransactionID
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

    /** Copy/insert an agent inventory item into an in-world prim's contents (`UpdateTaskInventory`, Low 286). */
    fun updateTaskInventory(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        item: InventoryItem,
        key: Int = 0,
    ): Outgoing {
        val effectiveCreator = if (item.creatorId == Messages.NULL_UUID) agentId else item.creatorId
        val effectiveOwner = if (item.ownerId == Messages.NULL_UUID) agentId else item.ownerId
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
            assetId = item.assetId ?: Messages.NULL_UUID,
            assetType = item.assetType,
            invType = item.invType,
            flags = item.flags,
            salePrice = item.salePrice,
            saleType = item.saleType,
            creationDate = item.creationDate,
        )
        val w = Messages.agentData(agentId, sessionId)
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
            .uuid(Messages.NULL_UUID) // TransactionID (Messages.NULL_UUID for existing inventory items)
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

    /**
     * Update an existing in-world prim task inventory item's metadata or permission masks
     * (`UpdateTaskInventory`, Low 286), preserving provenance and sale fields for valid CRC32.
     */
    fun updateTaskInventory(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        item: TaskInventoryItem,
        nextOwnerMask: Long = item.nextOwnerMask,
        groupMask: Long = item.groupMask,
        everyoneMask: Long = item.everyoneMask,
        key: Int = 0,
    ): Outgoing {
        val effectiveCreator = item.creatorId?.takeIf { it != Messages.NULL_UUID } ?: agentId
        val effectiveGroup = item.groupId?.takeIf { it != Messages.NULL_UUID } ?: Messages.NULL_UUID
        val effectiveOwner = if (item.groupOwned) {
            item.ownerId?.takeIf { it != Messages.NULL_UUID } ?: Messages.NULL_UUID
        } else {
            item.ownerId?.takeIf { it != Messages.NULL_UUID } ?: agentId
        }
        val effectiveLastOwner = item.lastOwnerId?.takeIf { it != Messages.NULL_UUID } ?: Messages.NULL_UUID
        val effectiveAssetId = item.assetId?.takeIf { it != Messages.NULL_UUID } ?: Messages.NULL_UUID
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
        val w = Messages.agentData(agentId, sessionId)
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
            .uuid(Messages.NULL_UUID) // TransactionID (Messages.NULL_UUID for existing inventory items)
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

    fun removeTaskInventory(agentId: UUID, sessionId: UUID, localId: Long, itemId: UUID): Outgoing = Outgoing(
        Msg.RemoveTaskInventory,
        Messages.agentData(agentId, sessionId).u32(localId).uuid(itemId).toByteArray(),
        true,
    )

    /** Copy/move an item from an in-world task's contents into an agent inventory folder (`MoveTaskInventory`, Low 288). */
    fun moveTaskInventory(agentId: UUID, sessionId: UUID, folderId: UUID, localId: Long, itemId: UUID): Outgoing = Outgoing(
        Msg.MoveTaskInventory,
        Messages.agentData(agentId, sessionId).uuid(folderId).u32(localId).uuid(itemId).toByteArray(),
        true,
    )

    fun getScriptRunning(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = Outgoing(
        Msg.GetScriptRunning,
        Messages.agentData(agentId, sessionId).uuid(objectId).uuid(itemId).toByteArray(),
        true,
    )

    fun setScriptRunning(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID, running: Boolean): Outgoing = Outgoing(
        Msg.SetScriptRunning,
        Messages.agentData(agentId, sessionId).uuid(objectId).uuid(itemId).bool(running).toByteArray(),
        true,
    )

    fun scriptReset(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = Outgoing(
        Msg.ScriptReset,
        Messages.agentData(agentId, sessionId).uuid(objectId).uuid(itemId).toByteArray(),
        true,
    )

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
        Messages.agentData(agentId, sessionId)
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
