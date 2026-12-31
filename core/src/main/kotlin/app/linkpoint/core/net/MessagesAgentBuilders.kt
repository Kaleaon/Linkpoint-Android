package app.linkpoint.core.net

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.PI

interface MessagesAgentBuilders {
    fun useCircuitCode(code: Int, sessionId: UUID, agentId: UUID) = Outgoing(Msg.UseCircuitCode, WireWriter().u32(code.toLong() and 0xFFFFFFFFL).uuid(sessionId).uuid(agentId).toByteArray(), true)

    fun completeAgentMovement(agentId: UUID, sessionId: UUID, code: Int) = Outgoing(Msg.CompleteAgentMovement, Messages.agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun regionHandshakeReply(agentId: UUID, sessionId: UUID) = Outgoing(Msg.RegionHandshakeReply, Messages.agentData(agentId, sessionId).u32(0).toByteArray(), true)

    /** Bandwidth in bits/s for resend, land, wind, cloud, task, texture and asset. */
    fun agentThrottle(agentId: UUID, sessionId: UUID, code: Int, bps: List<Float> = Messages.DEFAULT_THROTTLE): Outgoing {
        val t = WireWriter().apply { bps.forEach { f32(it) } }.toByteArray()
        return Outgoing(Msg.AgentThrottle, Messages.agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).u32(0).bin1(t).toByteArray(), true)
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
        val w = Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId)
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

    /** chatType: 0 whisper, 1 normal, 2 shout, 4 start typing, 5 stop typing (see [ChatType]). */
    fun chatFromViewer(agentId: UUID, sessionId: UUID, text: String, chatType: Int, channel: Int) = Outgoing(Msg.ChatFromViewer, Messages.agentData(agentId, sessionId).str2(text).u8(chatType).s32(channel).toByteArray(), true)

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
        Messages.agentData(agentId, sessionId).uuid(targetId).vec3(offsetX, offsetY, offsetZ).toByteArray(),
        true,
    )

    /** Confirm sit after sit-target response (AgentSit, High 7). */
    fun agentSit(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentSit, Messages.agentData(agentId, sessionId).toByteArray(), true)

    /** Toggle server-side Always Run flag (SetAlwaysRun, Low 88). */
    fun setAlwaysRun(agentId: UUID, sessionId: UUID, alwaysRun: Boolean): Outgoing = Outgoing(Msg.SetAlwaysRun, Messages.agentData(agentId, sessionId).bool(alwaysRun).toByteArray(), true)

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
        Messages.agentData(agentId, sessionId)
            .str1(truncateUtf8Bytes(simName, 254))
            .u32(locationId)
            .vec3(position.x, position.y, position.z)
            .vec3(lookAt.x, lookAt.y, lookAt.z)
            .toByteArray(),
        true,
    )

    fun agentDataUpdateRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentDataUpdateRequest, Messages.agentData(agentId, sessionId).toByteArray(), true)

    /** Request account privacy preferences and registered email (`UserInfoRequest`, Low 399, NotTrusted, Unencoded). */
    fun userInfoRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.UserInfoRequest,
        Messages.agentData(agentId, sessionId).toByteArray(),
        true,
    )

    /**
     * Update account privacy preferences (`UpdateUserInfo`, Low 401, NotTrusted, Unencoded).
     * Carries both `IMViaEMail` and `DirectoryVisibility` (`"all"` or `"hidden"`) so updating one
     * preference never resets the other.
     */
    fun updateUserInfo(
        agentId: UUID,
        sessionId: UUID,
        imViaEmail: Boolean,
        directoryVisibility: String,
    ): Outgoing = Outgoing(
        Msg.UpdateUserInfo,
        Messages.agentData(agentId, sessionId)
            .bool(imViaEmail)
            .str1(truncateUtf8Bytes(directoryVisibility, 254))
            .toByteArray(),
        true,
    )

    fun moneyBalanceRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.MoneyBalanceRequest, Messages.agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

    /** Teleport to the home location (a null landmark means "home"). */
    fun teleportHome(agentId: UUID, sessionId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, Messages.agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

    /** Teleport to a specific landmark asset UUID. */
    fun teleportLandmark(agentId: UUID, sessionId: UUID, landmarkAssetId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, Messages.agentData(agentId, sessionId).uuid(landmarkAssetId).toByteArray(), true)

    /** Start or stop an avatar animation (`AgentAnimation`, High 5). */
    fun agentAnimation(agentId: UUID, sessionId: UUID, animId: UUID, start: Boolean = true): Outgoing = Messages.agentAnimations(agentId, sessionId, listOf(animId to start))

    fun logoutRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.LogoutRequest, Messages.agentData(agentId, sessionId).toByteArray(), true)

    /** Notifies the simulator that this UDP circuit is closing (`CloseCircuit`, Fixed 0xFFFFFFFD, Unencoded). */
    fun closeCircuit() = Outgoing(Msg.CloseCircuit, ByteArray(0), reliable = false)

    /** Pause simulator world/object updates while backgrounded (`AgentPause`, Low 78). */
    fun agentPause(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentPause, Messages.agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    /** Resume simulator world/object updates when returning to foreground (`AgentResume`, Low 79). */
    fun agentResume(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentResume, Messages.agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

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
