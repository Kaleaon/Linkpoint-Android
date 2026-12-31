package app.linkpoint.core.net

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.Vec3
import java.util.UUID

interface MessagesObjectAttachmentAndScriptBuilders {
    /**
     * Answer a script dialog (message_template.msg: ScriptDialogReply, Low 191, Zerocoded).
     * The simulator delivers [buttonLabel] to the script as a listen event on [channel] from
     * the answering resident, with [buttonIndex] identifying the button; for a text box the
     * label is the typed text and the index is the marker button's. The label travels in a
     * Variable 1 field, so with its NUL terminator it must fit 255 bytes (see WireWriter.str1).
     */
    fun scriptDialogReply(agentId: UUID, sessionId: UUID, objectId: UUID, channel: Int, buttonIndex: Int, buttonLabel: String) = Outgoing(
        Msg.ScriptDialogReply,
        Messages.agentData(agentId, sessionId).uuid(objectId).s32(channel).s32(buttonIndex).str1(buttonLabel).toByteArray(),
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

    /** Reply to a ScriptQuestion permission prompt (ScriptAnswerYes, Low 132). */
    fun scriptAnswerYes(
        agentId: UUID,
        sessionId: UUID,
        taskId: UUID,
        itemId: UUID,
        questions: Int,
    ): Outgoing = Outgoing(
        Msg.ScriptAnswerYes,
        Messages.agentData(agentId, sessionId).uuid(taskId).uuid(itemId).s32(questions).toByteArray(),
        true,
    )

    /** Force the simulator to release all script-captured controls for this agent (ForceScriptControlRelease, Low 192). */
    fun forceScriptControlRelease(
        agentId: UUID,
        sessionId: UUID,
    ): Outgoing = Outgoing(
        Msg.ForceScriptControlRelease,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    /**
     * Revoke granted LSL runtime permissions from an object (`RevokePermissions`, Low 193, NotTrusted, Unencoded).
     *
     * Wire layout (`message_template.msg`):
     * - `AgentData`: `AgentID` (LLUUID), `SessionID` (LLUUID)
     * - `Data`: `ObjectID` (LLUUID), `ObjectPermissions` (U32 bitmask of [app.linkpoint.core.model.ScriptPermissionPrompt] flags)
     */
    fun revokePermissions(
        agentId: UUID,
        sessionId: UUID,
        objectId: UUID,
        objectPermissions: Int = app.linkpoint.core.model.ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
    ): Outgoing = Outgoing(
        Msg.RevokePermissions,
        Messages.agentData(agentId, sessionId)
            .uuid(objectId)
            .u32(objectPermissions.toLong() and 0xFFFFFFFFL)
            .toByteArray(),
        true,
    )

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
            .uuid(Messages.NULL_UUID) // TransactionID (NULL_UUID for existing inventory items)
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
            .uuid(Messages.NULL_UUID) // TransactionID (NULL_UUID for existing inventory items)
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
}
