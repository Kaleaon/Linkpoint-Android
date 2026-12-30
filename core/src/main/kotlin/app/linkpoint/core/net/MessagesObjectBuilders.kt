package app.linkpoint.core.net

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.net.Messages.AttachmentRezItem
import app.linkpoint.core.net.Messages.ObjectTransformUpdate
import app.linkpoint.core.net.Messages.ParsedGroupInvitationBucket
import app.linkpoint.core.net.Messages.ParsedGroupNotice
import app.linkpoint.core.net.Messages.ParsedInventoryOfferBucket
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.PI

internal fun Messages.agentThrottleImpl(agentId: UUID, sessionId: UUID, code: Int, bps: List<Float>): Outgoing {
    val t = WireWriter().apply { bps.forEach { f32(it) } }.toByteArray()
    return Outgoing(Msg.AgentThrottle, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).u32(0).bin1(t).toByteArray(), true)
}

internal fun Messages.wrapAngleImpl(a: Float): Float {
    val twoPi = (2.0 * PI).toFloat()
    var x = a % twoPi
    if (x > PI) {
        x -= twoPi
    } else if (x < -PI) {
        x += twoPi
    }
    return x
}

internal fun Messages.throttleForMaxBandwidthKbpsImpl(maxBandwidthKbps: Int): List<Float> {
    val clamped = maxBandwidthKbps.coerceIn(MIN_MAX_BANDWIDTH_KBPS, MAX_MAX_BANDWIDTH_KBPS)
    if (clamped == DEFAULT_MAX_BANDWIDTH_KBPS) return DEFAULT_THROTTLE
    val scale = clamped.toFloat() / DEFAULT_MAX_BANDWIDTH_KBPS.toFloat()
    return DEFAULT_THROTTLE.map { it * scale }
}

internal fun Messages.agentUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    cameraX: Float,
    cameraY: Float,
    cameraZ: Float,
    farMeters: Float,
    controlFlags: Long,
    bodyYaw: Float,
    headRotation: Quat?,
    atAxis: Vec3?,
    leftAxis: Vec3?,
    upAxis: Vec3?,
    state: Int,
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

internal fun Messages.viewerEffectLookAtImpl(
    agentId: UUID,
    sessionId: UUID,
    effectId: UUID,
    sourceId: UUID,
    targetId: UUID,
    targetOffsetX: Double,
    targetOffsetY: Double,
    targetOffsetZ: Double,
    lookAtType: Int,
    duration: Float,
    colorArgb: Int,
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

internal fun Messages.viewerEffectPointAtImpl(
    agentId: UUID,
    sessionId: UUID,
    effectId: UUID,
    sourceId: UUID,
    targetId: UUID,
    targetOffsetX: Double,
    targetOffsetY: Double,
    targetOffsetZ: Double,
    pointAtType: Int,
    duration: Float,
    colorArgb: Int,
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

internal fun Messages.scriptDialogReplyImpl(agentId: UUID, sessionId: UUID, objectId: UUID, channel: Int, buttonIndex: Int, buttonLabel: String) = Outgoing(
    Msg.ScriptDialogReply,
    agentData(agentId, sessionId).uuid(objectId).s32(channel).s32(buttonIndex).str1(buttonLabel).toByteArray(),
    true,
)

internal fun Messages.objectGrabImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3,
    binormal: Vec3,
) = Outgoing(
    Msg.ObjectGrab,
    agentData(agentId, sessionId)
        .u32(localId).vec3(0f, 0f, 0f) // ObjectLocalID, GrabOffset (zero for a touch)
        .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
        .toByteArray(),
    true,
)

internal fun Messages.objectGrabUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    objectId: UUID,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    timeSinceLastMs: Long,
    grabOffsetInitial: Vec3,
    grabPosition: Vec3,
    normal: Vec3,
    binormal: Vec3,
) = Outgoing(
    Msg.ObjectGrabUpdate,
    agentData(agentId, sessionId)
        .uuid(objectId)
        .vec3(grabOffsetInitial.x, grabOffsetInitial.y, grabOffsetInitial.z)
        .vec3(grabPosition.x, grabPosition.y, grabPosition.z)
        .u32(timeSinceLastMs.coerceAtLeast(0L))
        .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
        .toByteArray(),
    true,
)

internal fun Messages.objectDeGrabImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3,
    binormal: Vec3,
) = Outgoing(
    Msg.ObjectDeGrab,
    agentData(agentId, sessionId)
        .u32(localId)
        .surfaceInfo(faceIndex, position, uv, st, normal, binormal)
        .toByteArray(),
    true,
)

internal fun Messages.retrieveInstantMessagesImpl(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
    Msg.RetrieveInstantMessages,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.instantMessageImpl(
    agentId: UUID,
    sessionId: UUID,
    fromName: String,
    toId: UUID,
    text: String,
    dialog: Int,
    sessionIdForIm: UUID,
    binaryBucket: ByteArray,
    fromGroup: Boolean,
) = Outgoing(
    Msg.ImprovedInstantMessage,
    agentData(agentId, sessionId)
        .bool(fromGroup).uuid(toId).u32(0).uuid(NULL_UUID).vec3(0f, 0f, 0f)
        .u8(0).u8(dialog).uuid(sessionIdForIm).u32(0).str1(fromName).str2(text).bin2(binaryBucket)
        .u32(0) // EstateBlock
        .toByteArray(),
    true,
)

internal fun Messages.conferenceBucketImpl(residentIds: Collection<UUID>): ByteArray {
    val uniqueIds = LinkedHashSet<UUID>(residentIds.size)
    for (id in residentIds) {
        if (id != NULL_UUID) uniqueIds.add(id)
    }
    if (uniqueIds.isEmpty()) return ByteArray(0)
    val writer = WireWriter()
    for (id in uniqueIds) {
        writer.uuid(id)
    }
    return writer.toByteArray()
}

internal fun Messages.parseConferenceInviteTitleImpl(bucket: ByteArray, fallbackSender: String): String {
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

internal fun Messages.parseInventoryOfferBucketImpl(bucket: ByteArray): ParsedInventoryOfferBucket {
    if (bucket.isEmpty()) return ParsedInventoryOfferBucket(-1, null)
    val assetType = bucket[0].toInt()
    val objectId = if (bucket.size >= 17) {
        WireReader(bucket.copyOfRange(1, 17)).uuid().takeIf { it != NULL_UUID }
    } else {
        null
    }
    return ParsedInventoryOfferBucket(assetType, objectId)
}

internal fun Messages.parseGroupInvitationBucketImpl(bucket: ByteArray): ParsedGroupInvitationBucket {
    if (bucket.size < 4) return ParsedGroupInvitationBucket(0, null, false)
    val r = WireReader(bucket)
    val fee = r.s32().coerceAtLeast(0)
    return when {
        bucket.size == 5 -> ParsedGroupInvitationBucket(fee, null, r.u8() != 0)

        bucket.size >= 20 -> {
            val roleId = r.uuid().takeIf { it != NULL_UUID }
            val offlineCap = if (r.remaining >= 1) r.u8() != 0 else false
            ParsedGroupInvitationBucket(fee, roleId, offlineCap)
        }

        else -> ParsedGroupInvitationBucket(fee, null, false)
    }
}

internal fun Messages.encodeGroupInvitationBucketImpl(membershipFee: Int, roleId: UUID?, useOfflineCap: Boolean): ByteArray {
    val w = WireWriter().s32(membershipFee.coerceAtLeast(0))
    if (roleId != null) {
        w.uuid(roleId)
        w.u8(if (useOfflineCap) 1 else 0)
    } else if (useOfflineCap) {
        w.u8(1)
    }
    return w.toByteArray()
}

internal fun Messages.parseGroupNoticePayloadImpl(fromAgentId: UUID, rawMessage: String, bucket: ByteArray): ParsedGroupNotice {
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
        val groupId = if (bucketGroup != NULL_UUID) bucketGroup else fromAgentId
        val itemName = if (hasInv && bucket.size > 18) {
            val end = (18 until bucket.size).firstOrNull { bucket[it] == 0.toByte() } ?: bucket.size
            bucket.copyOfRange(18, end).toString(Charsets.UTF_8).trim().ifEmpty { null }
        } else {
            null
        }
        return ParsedGroupNotice(
            groupId = groupId,
            subject = subject,
            body = body,
            hasAttachment = hasInv,
            attachmentAssetType = if (hasInv) assetType else null,
            attachmentName = itemName,
        )
    }
    return ParsedGroupNotice(fromAgentId, subject, body, false, null, null)
}

internal fun Messages.encodeGroupNoticeBucketImpl(groupId: UUID, hasAttachment: Boolean, assetType: Int, itemName: String): ByteArray {
    val w = WireWriter().u8(if (hasAttachment) 1 else 0).u8(assetType and 0xFF).uuid(groupId)
    if (hasAttachment && itemName.isNotEmpty()) {
        val bytes = itemName.toByteArray(Charsets.UTF_8)
        bytes.forEach { w.u8(it.toInt() and 0xFF) }
        w.u8(0)
    }
    return w.toByteArray()
}

internal fun Messages.encodeOutboundGroupNoticeBucketImpl(itemId: UUID?, ownerId: UUID?): ByteArray {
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

internal fun Messages.extractGroupNameFromInvitationTextImpl(text: String): String? {
    INVITE_COLON_GROUP.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    INVITE_QUOTED_GROUP.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return null
}

internal fun Messages.requestMultipleObjectsImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId).u8(localIds.size)
    localIds.forEach { w.u8(0).u32(it) }
    return Outgoing(Msg.RequestMultipleObjects, w.toByteArray(), true)
}

internal fun Messages.objectAddImpl(
    agentId: UUID,
    sessionId: UUID,
    groupId: UUID,
    pcode: Int,
    material: Int,
    addFlags: Long,
    pathCurve: Int,
    profileCurve: Int,
    pathBegin: Int,
    pathEnd: Int,
    pathScaleX: Int,
    pathScaleY: Int,
    pathShearX: Int,
    pathShearY: Int,
    pathTwist: Int,
    pathTwistBegin: Int,
    pathRadiusOffset: Int,
    pathTaperX: Int,
    pathTaperY: Int,
    pathRevolutions: Int,
    pathSkew: Int,
    profileBegin: Int,
    profileEnd: Int,
    profileHollow: Int,
    bypassRaycast: Boolean,
    rayStartX: Float,
    rayStartY: Float,
    rayStartZ: Float,
    rayEndX: Float,
    rayEndY: Float,
    rayEndZ: Float,
    rayTargetId: UUID,
    rayEndIsIntersection: Boolean,
    scaleX: Float,
    scaleY: Float,
    scaleZ: Float,
    rotX: Float,
    rotY: Float,
    rotZ: Float,
    state: Int,
): Outgoing {
    val w = agentData(agentId, sessionId).uuid(groupId)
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

internal fun Messages.objectExtraParamsImpl(agentId: UUID, sessionId: UUID, localId: Long, paramType: Int, paramInUse: Boolean, paramData: ByteArray): Outgoing {
    require(!app.linkpoint.core.scene.LocalMeshRegistry.containsSyntheticUuidInExtraParam(paramType, paramData)) {
        "Refusing to transmit synthetic local mesh UUID in ObjectExtraParams"
    }
    val w = agentData(agentId, sessionId)
        .u8(1).u32(localId).u16(paramType).bool(paramInUse).u32(paramData.size.toLong()).bin1(paramData)
    return Outgoing(Msg.ObjectExtraParams, w.toByteArray(), true)
}

internal fun Messages.objectDeleteImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>, force: Boolean): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId).bool(force).u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectDelete, w.toByteArray(), true)
}

internal fun Messages.objectSelectImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId).u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectSelect, w.toByteArray(), true)
}

internal fun Messages.objectDeselectImpl(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId).u8(localIds.size)
    localIds.forEach { w.u32(it) }
    return Outgoing(Msg.ObjectDeselect, w.toByteArray(), true)
}

internal fun Messages.requestObjectPropertiesFamilyImpl(
    agentId: UUID,
    sessionId: UUID,
    objectId: UUID,
    requestFlags: Long,
): Outgoing = Outgoing(
    Msg.RequestObjectPropertiesFamily,
    agentData(agentId, sessionId).u32(requestFlags).uuid(objectId).toByteArray(),
    true,
)

internal fun Messages.agentRequestSitImpl(
    agentId: UUID,
    sessionId: UUID,
    targetId: UUID,
    offsetX: Float,
    offsetY: Float,
    offsetZ: Float,
): Outgoing = Outgoing(
    Msg.AgentRequestSit,
    agentData(agentId, sessionId).uuid(targetId).vec3(offsetX, offsetY, offsetZ).toByteArray(),
    true,
)

internal fun Messages.moneyTransferRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    destId: UUID,
    amount: Int,
    transactionType: Int, // TRANS_PAY_OBJECT (5001 for gift)
    description: String,
    flags: Int,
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

internal fun Messages.deRezObjectImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    destination: Int,
    destFolderId: UUID,
    groupId: UUID,
    transactionId: UUID,
): Outgoing {
    require(localIds.size in 1..255)
    val w = agentData(agentId, sessionId)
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

internal fun Messages.multipleObjectUpdateImpl(
    agentId: UUID,
    sessionId: UUID,
    localId: Long,
    position: Vec3?,
    rotationXyz: Vec3?,
    scale: Vec3?,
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
    val w = agentData(agentId, sessionId)
        .u8(1)
        .u32(localId)
        .u8(type)
        .bin1(data.toByteArray())
    return Outgoing(Msg.MultipleObjectUpdate, w.toByteArray(), true)
}

internal fun Messages.multipleObjectUpdateBatchImpl(
    agentId: UUID,
    sessionId: UUID,
    updates: List<ObjectTransformUpdate>,
    maxBodyBytes: Int,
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
        val w = agentData(agentId, sessionId).u8(currentChunk.size)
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

internal fun Messages.rezSingleAttachmentFromInvImpl(
    agentId: UUID,
    sessionId: UUID,
    itemId: UUID,
    ownerId: UUID,
    attachmentPt: Int,
    append: Boolean,
    itemFlags: Int,
    groupMask: Long,
    everyoneMask: Long,
    nextOwnerMask: Long,
    name: String,
    description: String,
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

internal fun Messages.rezMultipleAttachmentsFromInvImpl(
    agentId: UUID,
    sessionId: UUID,
    items: List<AttachmentRezItem>,
    compoundMsgId: UUID,
    totalObjects: Int,
    firstDetachAll: Boolean,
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

internal fun Messages.rezMultipleAttachmentsFromInvChunkedImpl(
    agentId: UUID,
    sessionId: UUID,
    items: List<AttachmentRezItem>,
    firstDetachAll: Boolean,
    maxBodyBytes: Int,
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

internal fun Messages.objectAttachImpl(
    agentId: UUID,
    sessionId: UUID,
    localIds: List<Long>,
    attachmentPt: Int,
    rotationX: Float,
    rotationY: Float,
    rotationZ: Float,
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

internal fun Messages.objectDetachImpl(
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

internal fun Messages.objectDropImpl(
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

internal fun Messages.detachAttachmentIntoInvImpl(agentId: UUID, itemId: UUID): Outgoing = Outgoing(
    Msg.DetachAttachmentIntoInv,
    WireWriter().uuid(agentId).uuid(itemId).toByteArray(),
    true,
)

internal fun Messages.rezObjectImpl(
    agentId: UUID,
    sessionId: UUID,
    itemId: UUID,
    folderId: UUID,
    assetId: UUID,
    invType: Int,
    assetType: Int,
    rayStart: Vec3,
    rayEnd: Vec3,
    name: String,
    description: String,
    agentGroupId: UUID,
    itemGroupId: UUID,
    creatorId: UUID,
    ownerId: UUID,
    lastOwnerId: UUID,
    baseMask: Long,
    ownerMask: Long,
    groupMask: Long,
    everyoneMask: Long,
    nextOwnerMask: Long,
    groupOwned: Boolean,
    flags: Int,
    saleType: Int,
    salePrice: Int,
    creationDate: Int,
    crc32: Long,
    bypassRaycast: Boolean,
    rezSelected: Boolean,
    removeItem: Boolean,
    rayTargetId: UUID,
    rayEndIsIntersection: Boolean,
    transactionId: UUID,
): Outgoing {
    val effectiveCreatorId = if (creatorId == NULL_UUID) agentId else creatorId
    val effectiveOwnerId = if (ownerId == NULL_UUID) agentId else ownerId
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
        agentData(agentId, sessionId)
            .uuid(agentGroupId)
            // RezData
            .uuid(NULL_UUID) // FromTaskID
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

internal fun Messages.rezRestoreToWorldImpl(
    agentId: UUID,
    sessionId: UUID,
    itemId: UUID,
    folderId: UUID,
    assetId: UUID,
    invType: Int,
    assetType: Int,
    name: String,
    description: String,
    itemGroupId: UUID,
    creatorId: UUID,
    ownerId: UUID,
    lastOwnerId: UUID,
    baseMask: Long,
    ownerMask: Long,
    groupMask: Long,
    everyoneMask: Long,
    nextOwnerMask: Long,
    groupOwned: Boolean,
    flags: Int,
    saleType: Int,
    salePrice: Int,
    creationDate: Int,
    transactionId: UUID,
): Outgoing {
    val effectiveCreatorId = if (creatorId == NULL_UUID) agentId else creatorId
    val effectiveOwnerId = if (ownerId == NULL_UUID) agentId else ownerId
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
        body = agentData(agentId, sessionId)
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

internal fun Messages.scriptAnswerYesImpl(
    agentId: UUID,
    sessionId: UUID,
    taskId: UUID,
    itemId: UUID,
    questions: Int,
): Outgoing = Outgoing(
    Msg.ScriptAnswerYes,
    agentData(agentId, sessionId).uuid(taskId).uuid(itemId).s32(questions).toByteArray(),
    true,
)

internal fun Messages.forceScriptControlReleaseImpl(
    agentId: UUID,
    sessionId: UUID,
): Outgoing = Outgoing(
    Msg.ForceScriptControlRelease,
    agentData(agentId, sessionId).toByteArray(),
    true,
)

internal fun Messages.revokePermissionsImpl(
    agentId: UUID,
    sessionId: UUID,
    objectId: UUID,
    objectPermissions: Int,
): Outgoing = Outgoing(
    Msg.RevokePermissions,
    agentData(agentId, sessionId)
        .uuid(objectId)
        .u32(objectPermissions.toLong() and 0xFFFFFFFFL)
        .toByteArray(),
    true,
)

internal fun Messages.muteListRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    muteCrc: Long,
): Outgoing = Outgoing(
    Msg.MuteListRequest,
    agentData(agentId, sessionId).u32(muteCrc).toByteArray(),
    true,
)

internal fun Messages.updateMuteListEntryImpl(
    agentId: UUID,
    sessionId: UUID,
    muteId: UUID,
    muteName: String,
    muteType: Int,
    muteFlags: Long,
): Outgoing = Outgoing(
    Msg.UpdateMuteListEntry,
    agentData(agentId, sessionId).uuid(muteId).str1(truncateUtf8Bytes(muteName, 254)).s32(muteType).u32(muteFlags).toByteArray(),
    true,
)

internal fun Messages.removeMuteListEntryImpl(
    agentId: UUID,
    sessionId: UUID,
    muteId: UUID,
    muteName: String,
): Outgoing = Outgoing(
    Msg.RemoveMuteListEntry,
    agentData(agentId, sessionId).uuid(muteId).str1(truncateUtf8Bytes(muteName, 254)).toByteArray(),
    true,
)

internal fun Messages.muteListUpdateImpl(agentId: UUID, filename: String): Outgoing = Outgoing(
    Msg.MuteListUpdate,
    WireWriter().uuid(agentId).str1(truncateUtf8Bytes(filename, 254)).toByteArray(),
    true,
)

internal fun Messages.useCachedMuteListImpl(agentId: UUID): Outgoing = Outgoing(
    Msg.UseCachedMuteList,
    WireWriter().uuid(agentId).toByteArray(),
    true,
)

internal fun Messages.requestXferImpl(
    xferId: Long,
    filename: String,
    filePath: Int,
    deleteOnCompletion: Boolean,
    useBigPackets: Boolean,
    vFileId: UUID,
    vFileType: Int,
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

internal fun Messages.confirmXferPacketImpl(xferId: Long, packet: Long): Outgoing = Outgoing(
    Msg.ConfirmXferPacket,
    WireWriter().u64(xferId).u32(packet and 0x0FFFFFFFL).toByteArray(),
    false,
)

internal fun Messages.abortXferImpl(xferId: Long, result: Int): Outgoing = Outgoing(
    Msg.AbortXfer,
    WireWriter().u64(xferId).s32(result).toByteArray(),
    true,
)

internal fun Messages.sendXferPacketImpl(
    xferId: Long,
    packetNum: Int,
    payload: ByteArray,
    isLast: Boolean,
    totalSizePrefix: Int?,
): Outgoing {
    val wirePacket = (packetNum.toLong() and 0x0FFFFFFFL) or (if (isLast) XFER_EOF_FLAG else 0L)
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

internal fun Messages.terminateFriendshipImpl(agentId: UUID, sessionId: UUID, exFriendId: UUID): Outgoing = Outgoing(
    Msg.TerminateFriendship,
    agentData(agentId, sessionId).uuid(exFriendId).toByteArray(),
    true,
)

internal fun Messages.grantUserRightsImpl(agentId: UUID, sessionId: UUID, friendId: UUID, rightsMask: Int): Outgoing = Outgoing(
    Msg.GrantUserRights,
    agentData(agentId, sessionId).u8(1).uuid(friendId).s32(rightsMask).toByteArray(),
    true,
)

internal fun Messages.findAgentImpl(hunterId: UUID, preyId: UUID): Outgoing = Outgoing(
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

internal fun Messages.setStartLocationRequestImpl(
    agentId: UUID,
    sessionId: UUID,
    simName: String,
    position: Vec3,
    lookAt: Vec3,
    locationId: Long,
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

internal fun Messages.createInventoryItemImpl(
    agentId: UUID,
    sessionId: UUID,
    folderId: UUID,
    transactionId: UUID,
    callbackId: Long,
    nextOwnerMask: Long,
    assetType: Int,
    invType: Int,
    wearableType: Int,
    name: String,
    description: String,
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

internal fun Messages.assetUploadRequestImpl(
    transactionId: UUID,
    assetType: Int,
    assetData: ByteArray,
    tempfile: Boolean,
    storeLocal: Boolean,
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
