package app.linkpoint.core.net

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.scene.Vec3
import java.util.UUID

interface MessagesSocialAndWorldBuilders {
    /** chatType: 0 whisper, 1 normal, 2 shout, 4 start typing, 5 stop typing (see [ChatType]). */
    fun chatFromViewer(agentId: UUID, sessionId: UUID, text: String, chatType: Int, channel: Int) = Outgoing(Msg.ChatFromViewer, Messages.agentData(agentId, sessionId).str2(text).u8(chatType).s32(channel).toByteArray(), true)

    fun retrieveInstantMessages(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.RetrieveInstantMessages,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    fun instantMessage(
        agentId: UUID,
        sessionId: UUID,
        fromName: String,
        toId: UUID,
        text: String,
        dialog: Int = 0,
        sessionIdForIm: UUID = imSessionId(agentId, toId),
        binaryBucket: ByteArray = ByteArray(0),
        fromGroup: Boolean = false,
    ) = Outgoing(
        Msg.ImprovedInstantMessage,
        Messages.agentData(agentId, sessionId)
            .bool(fromGroup).uuid(toId).u32(0).uuid(Messages.NULL_UUID).vec3(0f, 0f, 0f)
            .u8(0).u8(dialog).uuid(sessionIdForIm).u32(0).str1(fromName).str2(text).bin2(binaryBucket)
            .u32(0) // EstateBlock
            .toByteArray(),
        true,
    )

    /** Encode a 16-byte big-endian UUID for `ImprovedInstantMessage` binary buckets (e.g. target inventory folder). */
    fun uuidBytes(id: UUID): ByteArray = WireWriter().uuid(id).toByteArray()

    /**
     * Encode packed 16-byte big-endian resident UUIDs for `IM_SESSION_CONFERENCE_START` (`dialog = 14`)
     * binary buckets. Filters out [NULL_UUID] and deduplicates while preserving iteration order.
     */
    fun conferenceBucket(residentIds: Collection<UUID>): ByteArray {
        val uniqueIds = LinkedHashSet<UUID>(residentIds.size)
        for (id in residentIds) {
            if (id != Messages.NULL_UUID) uniqueIds.add(id)
        }
        if (uniqueIds.isEmpty()) return ByteArray(0)
        val writer = WireWriter()
        for (id in uniqueIds) {
            writer.uuid(id)
        }
        return writer.toByteArray()
    }

    /**
     * Extract a printable UTF-8 session title from an incoming `IM_SESSION_INVITE` binary bucket
     * when present, falling back to `"<sender>'s Conference"`.
     */
    fun parseConferenceInviteTitle(bucket: ByteArray, fallbackSender: String): String {
        val fallback = "${fallbackSender.ifBlank { "Resident" }}'s Conference"
        if (bucket.isEmpty()) return fallback
        val nulIdx = bucket.indexOf(0.toByte())
        val slice = if (nulIdx >= 0) bucket.copyOfRange(0, nulIdx) else bucket
        if (slice.isEmpty()) return fallback
        // Ignore raw binary UUID payloads (exact multiples of 16 bytes containing non-printable bytes).
        val hasControl = slice.any { b ->
            val u = b.toInt() and 0xFF
            u < 0x20 && u != 0x09
        }
        if (hasControl) return fallback
        val decoded = slice.toString(Charsets.UTF_8).trim()
        return decoded.takeIf { it.isNotEmpty() && !it.contains('\uFFFD') } ?: fallback
    }

    /** Parse `IM_INVENTORY_OFFERED` / `IM_TASK_INVENTORY_OFFERED` binary bucket (`[S8 assetType][UUID itemId?]`). */
    fun parseInventoryOfferBucket(bucket: ByteArray): Messages.ParsedInventoryOfferBucket {
        if (bucket.isEmpty()) return Messages.ParsedInventoryOfferBucket(-1, null)
        val assetType = bucket[0].toInt()
        val objectId = if (bucket.size >= 17) {
            WireReader(bucket.copyOfRange(1, 17)).uuid().takeIf { it != Messages.NULL_UUID }
        } else {
            null
        }
        return Messages.ParsedInventoryOfferBucket(assetType, objectId)
    }

    fun encodeInventoryOfferBucket(assetType: Int, objectId: UUID = Messages.NULL_UUID): ByteArray = WireWriter().u8(assetType and 0xFF).uuid(objectId).toByteArray()

    /** Parse `IM_GROUP_INVITATION` binary bucket (`[S32 feeBE][UUID roleId?][U8 useOfflineCap?]`). */
    fun parseGroupInvitationBucket(bucket: ByteArray): Messages.ParsedGroupInvitationBucket {
        if (bucket.size < 4) return Messages.ParsedGroupInvitationBucket(0, null, false)
        val r = WireReader(bucket)
        val fee = r.s32().coerceAtLeast(0)
        return when {
            bucket.size == 5 -> Messages.ParsedGroupInvitationBucket(fee, null, r.u8() != 0)

            bucket.size >= 20 -> {
                val roleId = r.uuid().takeIf { it != Messages.NULL_UUID }
                val offlineCap = if (r.remaining >= 1) r.u8() != 0 else false
                Messages.ParsedGroupInvitationBucket(fee, roleId, offlineCap)
            }

            else -> Messages.ParsedGroupInvitationBucket(fee, null, false)
        }
    }

    fun encodeGroupInvitationBucket(membershipFee: Int, roleId: UUID? = null, useOfflineCap: Boolean = false): ByteArray {
        val w = WireWriter().s32(membershipFee.coerceAtLeast(0))
        if (roleId != null) {
            w.uuid(roleId)
            w.u8(if (useOfflineCap) 1 else 0)
        } else if (useOfflineCap) {
            w.u8(1)
        }
        return w.toByteArray()
    }

    /** Parse `IM_GROUP_NOTICE` (`Subject|Body` + `[U8 hasInv][U8 assetType][UUID groupId][itemName\0]`). */
    fun parseGroupNoticePayload(fromAgentId: UUID, rawMessage: String, bucket: ByteArray): Messages.ParsedGroupNotice {
        val pipeIdx = rawMessage.indexOf('|')
        val subject: String
        val body: String
        if (pipeIdx >= 0) {
            subject = rawMessage.substring(0, pipeIdx).trim()
            body = rawMessage.substring(pipeIdx + 1).trim()
        } else {
            val trimmed = rawMessage.trim()
            val nl = trimmed.indexOf('\n')
            if (nl in 1..80) {
                subject = trimmed.substring(0, nl).trim()
                body = trimmed.substring(nl + 1).trim()
            } else {
                subject = trimmed.take(80)
                body = trimmed
            }
        }
        if (bucket.size >= 18) {
            val hasInv = bucket[0].toInt() != 0
            val assetType = bucket[1].toInt()
            val bucketGroup = WireReader(bucket.copyOfRange(2, 18)).uuid()
            val groupId = if (bucketGroup != Messages.NULL_UUID) bucketGroup else fromAgentId
            val itemName = if (hasInv && bucket.size > 18) {
                val end = (18 until bucket.size).firstOrNull { bucket[it] == 0.toByte() } ?: bucket.size
                bucket.copyOfRange(18, end).toString(Charsets.UTF_8).trim().ifEmpty { null }
            } else {
                null
            }
            return Messages.ParsedGroupNotice(
                groupId = groupId,
                subject = subject,
                body = body,
                hasAttachment = hasInv,
                attachmentAssetType = if (hasInv) assetType else null,
                attachmentName = itemName,
            )
        }
        return Messages.ParsedGroupNotice(fromAgentId, subject, body, false, null, null)
    }

    /**
     * Encode an **inbound** simulator display bucket for `IM_GROUP_NOTICE`
     * (`[U8 hasInv][U8 assetType][UUID groupId][itemName\0]`).
     *
     * Use [encodeOutboundGroupNoticeBucket] for client-to-simulator group notice sends.
     */
    fun encodeGroupNoticeBucket(groupId: UUID, hasAttachment: Boolean = false, assetType: Int = 0, itemName: String = ""): ByteArray {
        val w = WireWriter().u8(if (hasAttachment) 1 else 0).u8(assetType and 0xFF).uuid(groupId)
        if (hasAttachment && itemName.isNotEmpty()) {
            val bytes = itemName.toByteArray(Charsets.UTF_8)
            bytes.forEach { w.u8(it.toInt() and 0xFF) }
            w.u8(0)
        }
        return w.toByteArray()
    }

    /**
     * Encode the **outbound** `IM_GROUP_NOTICE` (`dialog = 32`) binary bucket sent to the simulator.
     *
     * Serializes `item_id` and `owner_id` as UTF-8 LLSD XML when an attachment is provided, or
     * returns an empty [ByteArray] when [itemId] is null.
     */
    fun encodeOutboundGroupNoticeBucket(itemId: UUID? = null, ownerId: UUID? = null): ByteArray {
        if (itemId == null) return ByteArray(0)
        val resolvedOwnerId = requireNotNull(ownerId) { "ownerId is required when attaching an inventory item" }
        val xml =
            Llsd.toXml(
                linkedMapOf(
                    "item_id" to itemId,
                    "owner_id" to resolvedOwnerId,
                ),
            )
        return xml.toByteArray(Charsets.UTF_8)
    }

    /** Extract an explicit group name when formatted by standard SL/OpenSim group invite templates, or null if absent. */
    fun extractGroupNameFromInvitationText(text: String): String? {
        Messages.INVITE_COLON_GROUP.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        Messages.INVITE_QUOTED_GROUP.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    /** The id of a one-to-one IM session: the two agent ids combined with XOR. */
    fun imSessionId(a: UUID, b: UUID) = UUID(a.mostSignificantBits xor b.mostSignificantBits, a.leastSignificantBits xor b.leastSignificantBits)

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
        Messages.agentData(agentId, sessionId)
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

    /** Request the resident's mute list from the simulator (`MuteListRequest`, Low 262). */
    fun muteListRequest(
        agentId: UUID,
        sessionId: UUID,
        muteCrc: Long = 0L,
    ): Outgoing = Outgoing(
        Msg.MuteListRequest,
        Messages.agentData(agentId, sessionId).u32(muteCrc).toByteArray(),
        true,
    )

    /** Mute / block a resident or object (`UpdateMuteListEntry`, Low 263). muteType: 0 = by-name, 1 = resident, 2 = object, 3 = group. */
    fun updateMuteListEntry(
        agentId: UUID,
        sessionId: UUID,
        muteId: UUID,
        muteName: String,
        muteType: Int = 1,
        muteFlags: Long = 0L,
    ): Outgoing = Outgoing(
        Msg.UpdateMuteListEntry,
        Messages.agentData(agentId, sessionId).uuid(muteId).str1(truncateUtf8Bytes(muteName, 254)).s32(muteType).u32(muteFlags).toByteArray(),
        true,
    )

    /** Remove a mute/block entry (`RemoveMuteListEntry`, Low 264). */
    fun removeMuteListEntry(
        agentId: UUID,
        sessionId: UUID,
        muteId: UUID,
        muteName: String,
    ): Outgoing = Outgoing(
        Msg.RemoveMuteListEntry,
        Messages.agentData(agentId, sessionId).uuid(muteId).str1(truncateUtf8Bytes(muteName, 254)).toByteArray(),
        true,
    )

    /** Announce an updated mute list Xfer filename (`MuteListUpdate`, Low 318). */
    fun muteListUpdate(agentId: UUID, filename: String): Outgoing = Outgoing(
        Msg.MuteListUpdate,
        WireWriter().uuid(agentId).str1(truncateUtf8Bytes(filename, 254)).toByteArray(),
        true,
    )

    /** Confirm the viewer's cached mute list CRC matches (`UseCachedMuteList`, Low 319). */
    fun useCachedMuteList(agentId: UUID): Outgoing = Outgoing(
        Msg.UseCachedMuteList,
        WireWriter().uuid(agentId).toByteArray(),
        true,
    )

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

    fun moneyBalanceRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.MoneyBalanceRequest, Messages.agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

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

    fun eventInfoRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = Outgoing(
        Msg.EventInfoRequest,
        Messages.agentData(agentId, sessionId).u32(eventId).toByteArray(),
        true,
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

    fun parseGotoUrlPayload(message: String, binaryBucket: ByteArray): Pair<String, String> {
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
}
