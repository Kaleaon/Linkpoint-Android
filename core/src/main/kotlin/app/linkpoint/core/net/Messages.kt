package app.linkpoint.core.net

import app.linkpoint.core.model.EstateOwnerReply
import app.linkpoint.core.model.GroupRoleChange
import app.linkpoint.core.model.GroupRoleUpdateAction
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.LandStatRequestFlags
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID

object Messages {
    val NULL_UUID: UUID = UUID(0L, 0L)

    /** A BoM sentinel (`IMG_USE_BAKED_*`) names no display texture (snapshot/insignia/profile/map/dialog/parcel media/terrain): mask like the null UUID. Blank/invisible stay real. */
    internal fun textureIdOrNull(id: UUID): UUID = if (AvatarTextureSlots.isBomSentinel(id)) NULL_UUID else id

    /** `ELLPath::LL_PATH_NONE` (`lldir.h`), used by `RequestXfer` for simulator RAW terrain downloads. */
    const val XFER_FILE_PATH_NONE = 0

    /** `ELLPath::LL_PATH_CACHE` (`lldir.h`), used by `RequestXfer` when fetching mute list files. */
    const val XFER_FILE_PATH_CACHE = 4

    /** EOF flag bit in `SendXferPacket.XferID.Packet` (`LLXferManager::encodePacketNum`). */
    const val XFER_EOF_FLAG = 0x80000000L

    internal fun agentData(agentId: UUID, sessionId: UUID) = WireWriter().uuid(agentId).uuid(sessionId)

    fun useCircuitCode(code: Int, sessionId: UUID, agentId: UUID) = Outgoing(Msg.UseCircuitCode, WireWriter().u32(code.toLong() and 0xFFFFFFFFL).uuid(sessionId).uuid(agentId).toByteArray(), true)

    fun completeAgentMovement(agentId: UUID, sessionId: UUID, code: Int) = Outgoing(Msg.CompleteAgentMovement, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun regionHandshakeReply(agentId: UUID, sessionId: UUID) = Outgoing(Msg.RegionHandshakeReply, agentData(agentId, sessionId).u32(0).toByteArray(), true)

    /** Bandwidth in bits/s for resend, land, wind, cloud, task, texture and asset. */
    fun agentThrottle(agentId: UUID, sessionId: UUID, code: Int, bps: List<Float> = DEFAULT_THROTTLE): Outgoing = agentThrottleImpl(agentId, sessionId, code, bps)

    /** Wrap an angle to [-pi, pi] so the quaternion's implied w (cos of half the angle) is never negative. */
    fun wrapAngle(a: Float): Float = wrapAngleImpl(a)

    /** Default foreground simulator UDP bandwidth cap in kbps (matches sum of [DEFAULT_THROTTLE]). */
    const val DEFAULT_MAX_BANDWIDTH_KBPS = 1_500

    /** Minimum user-configurable foreground simulator UDP bandwidth cap in kbps. */
    const val MIN_MAX_BANDWIDTH_KBPS = 500

    /** Maximum user-configurable foreground simulator UDP bandwidth cap in kbps. */
    const val MAX_MAX_BANDWIDTH_KBPS = 10_000

    /** Canonical foreground UDP bandwidth cap presets in kbps exposed in Connection settings. */
    val BANDWIDTH_CAP_PRESETS_KBPS = listOf(500, 1_500, 3_000, 10_000)

    val DEFAULT_THROTTLE = listOf(150_000f, 170_000f, 34_000f, 34_000f, 446_000f, 446_000f, 220_000f)

    /**
     * Scales the seven [DEFAULT_THROTTLE] channels (resend, land, wind, cloud, task, texture,
     * asset) proportionally to [maxBandwidthKbps], clamped to
     * [MIN_MAX_BANDWIDTH_KBPS]..[MAX_MAX_BANDWIDTH_KBPS].
     */
    fun throttleForMaxBandwidthKbps(maxBandwidthKbps: Int): List<Float> = throttleForMaxBandwidthKbpsImpl(maxBandwidthKbps)

    /**
     * Low-bandwidth background throttle (58,000 bits/s aggregate vs. 1,500,000 bits/s foreground)
     * across resend, land, wind, cloud, task, texture, and asset channels. Preserves reliable
     * control, chat, and IM delivery while sharply curbing background terrain/texture/asset traffic.
     */
    val BACKGROUND_THROTTLE = listOf(15_000f, 1_000f, 1_000f, 1_000f, 32_000f, 4_000f, 4_000f)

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
    ): Outgoing = agentUpdateImpl(agentId, sessionId, cameraX, cameraY, cameraZ, farMeters, controlFlags, bodyYaw, headRotation, atAxis, leftAxis, upAxis, state)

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
        targetId: UUID = NULL_UUID,
        targetOffsetX: Double = 0.0,
        targetOffsetY: Double = 0.0,
        targetOffsetZ: Double = 0.0,
        lookAtType: Int = LookAtTargetType.FREELOOK,
        duration: Float = 0f,
        colorArgb: Int = DEFAULT_VIEWER_EFFECT_COLOR_ARGB,
    ): Outgoing = viewerEffectLookAtImpl(agentId, sessionId, effectId, sourceId, targetId, targetOffsetX, targetOffsetY, targetOffsetZ, lookAtType, duration, colorArgb)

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
        targetId: UUID = NULL_UUID,
        targetOffsetX: Double = 0.0,
        targetOffsetY: Double = 0.0,
        targetOffsetZ: Double = 0.0,
        pointAtType: Int = PointAtTargetType.SELECT,
        duration: Float = 0f,
        colorArgb: Int = DEFAULT_VIEWER_EFFECT_COLOR_ARGB,
    ): Outgoing = viewerEffectPointAtImpl(agentId, sessionId, effectId, sourceId, targetId, targetOffsetX, targetOffsetY, targetOffsetZ, pointAtType, duration, colorArgb)

    /** chatType: 0 whisper, 1 normal, 2 shout, 4 start typing, 5 stop typing (see [ChatType]). */
    fun chatFromViewer(agentId: UUID, sessionId: UUID, text: String, chatType: Int, channel: Int) = Outgoing(Msg.ChatFromViewer, agentData(agentId, sessionId).str2(text).u8(chatType).s32(channel).toByteArray(), true)

    /**
     * Answer a script dialog (message_template.msg: ScriptDialogReply, Low 191, Zerocoded).
     * The simulator delivers [buttonLabel] to the script as a listen event on [channel] from
     * the answering resident, with [buttonIndex] identifying the button; for a text box the
     * label is the typed text and the index is the marker button's. The label travels in a
     * Variable 1 field, so with its NUL terminator it must fit 255 bytes (see WireWriter.str1).
     */
    fun scriptDialogReply(agentId: UUID, sessionId: UUID, objectId: UUID, channel: Int, buttonIndex: Int, buttonLabel: String) = scriptDialogReplyImpl(agentId, sessionId, objectId, channel, buttonIndex, buttonLabel)

    internal fun WireWriter.surfaceInfo(
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3,
        binormal: Vec3,
    ): WireWriter = u8(1)
        .vec3(uv.x, uv.y, uv.z)
        .vec3(st.x, st.y, st.z)
        .s32(faceIndex)
        .vec3(position.x, position.y, position.z)
        .vec3(normal.x, normal.y, normal.z)
        .vec3(binormal.x, binormal.y, binormal.z)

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
    ) = objectGrabImpl(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal)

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
    ) = objectGrabUpdateImpl(agentId, sessionId, objectId, faceIndex, position, uv, st, timeSinceLastMs, grabOffsetInitial, grabPosition, normal, binormal)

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
    ) = objectDeGrabImpl(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal)

    fun retrieveInstantMessages(agentId: UUID, sessionId: UUID): Outgoing = retrieveInstantMessagesImpl(agentId, sessionId)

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
    ) = instantMessageImpl(agentId, sessionId, fromName, toId, text, dialog, sessionIdForIm, binaryBucket, fromGroup)

    /** Encode a 16-byte big-endian UUID for `ImprovedInstantMessage` binary buckets (e.g. target inventory folder). */
    fun uuidBytes(id: UUID): ByteArray = WireWriter().uuid(id).toByteArray()

    /**
     * Encode packed 16-byte big-endian resident UUIDs for `IM_SESSION_CONFERENCE_START` (`dialog = 14`)
     * binary buckets. Filters out [NULL_UUID] and deduplicates while preserving iteration order.
     */
    fun conferenceBucket(residentIds: Collection<UUID>): ByteArray = conferenceBucketImpl(residentIds)

    /**
     * Extract a printable UTF-8 session title from an incoming `IM_SESSION_INVITE` binary bucket
     * when present, falling back to `"<sender>'s Conference"`.
     */
    fun parseConferenceInviteTitle(bucket: ByteArray, fallbackSender: String): String = parseConferenceInviteTitleImpl(bucket, fallbackSender)

    data class ParsedInventoryOfferBucket(val assetType: Int, val objectId: UUID?)
    data class ParsedGroupInvitationBucket(val membershipFee: Int, val roleId: UUID?, val useOfflineCap: Boolean)
    data class ParsedGroupNotice(
        val groupId: UUID,
        val subject: String,
        val body: String,
        val hasAttachment: Boolean,
        val attachmentAssetType: Int?,
        val attachmentName: String?,
    )

    /** Parse `IM_INVENTORY_OFFERED` / `IM_TASK_INVENTORY_OFFERED` binary bucket (`[S8 assetType][UUID itemId?]`). */
    fun parseInventoryOfferBucket(bucket: ByteArray): ParsedInventoryOfferBucket = parseInventoryOfferBucketImpl(bucket)

    fun encodeInventoryOfferBucket(assetType: Int, objectId: UUID = NULL_UUID): ByteArray = WireWriter().u8(assetType and 0xFF).uuid(objectId).toByteArray()

    /** Parse `IM_GROUP_INVITATION` binary bucket (`[S32 feeBE][UUID roleId?][U8 useOfflineCap?]`). */
    fun parseGroupInvitationBucket(bucket: ByteArray): ParsedGroupInvitationBucket = parseGroupInvitationBucketImpl(bucket)

    fun encodeGroupInvitationBucket(membershipFee: Int, roleId: UUID? = null, useOfflineCap: Boolean = false): ByteArray = encodeGroupInvitationBucketImpl(membershipFee, roleId, useOfflineCap)

    /** Parse `IM_GROUP_NOTICE` (`Subject|Body` + `[U8 hasInv][U8 assetType][UUID groupId][itemName\0]`). */
    fun parseGroupNoticePayload(fromAgentId: UUID, rawMessage: String, bucket: ByteArray): ParsedGroupNotice = parseGroupNoticePayloadImpl(fromAgentId, rawMessage, bucket)

    /**
     * Encode an **inbound** simulator display bucket for `IM_GROUP_NOTICE`
     * (`[U8 hasInv][U8 assetType][UUID groupId][itemName\0]`).
     *
     * Use [encodeOutboundGroupNoticeBucket] for client-to-simulator group notice sends.
     */
    fun encodeGroupNoticeBucket(groupId: UUID, hasAttachment: Boolean = false, assetType: Int = 0, itemName: String = ""): ByteArray = encodeGroupNoticeBucketImpl(groupId, hasAttachment, assetType, itemName)

    /**
     * Encode the **outbound** `IM_GROUP_NOTICE` (`dialog = 32`) binary bucket sent to the simulator.
     *
     * Serializes `item_id` and `owner_id` as UTF-8 LLSD XML when an attachment is provided, or
     * returns an empty [ByteArray] when [itemId] is null.
     */
    fun encodeOutboundGroupNoticeBucket(itemId: UUID? = null, ownerId: UUID? = null): ByteArray = encodeOutboundGroupNoticeBucketImpl(itemId, ownerId)

    internal val INVITE_COLON_GROUP = Regex("""invited you to join (?:(?:a|the)\s+)?group:\s*\r?\n\s*([^\r\n]+)""", RegexOption.IGNORE_CASE)
    internal val INVITE_QUOTED_GROUP = Regex("""invited you to join (?:(?:a|the)\s+group\s+)?["'“]([^"'”\r\n]+)["'”]""", RegexOption.IGNORE_CASE)

    /** Extract an explicit group name when formatted by standard SL/OpenSim group invite templates, or null if absent. */
    fun extractGroupNameFromInvitationText(text: String): String? = extractGroupNameFromInvitationTextImpl(text)

    /** The id of a one-to-one IM session: the two agent ids combined with XOR. */
    fun imSessionId(a: UUID, b: UUID) = UUID(a.mostSignificantBits xor b.mostSignificantBits, a.leastSignificantBits xor b.leastSignificantBits)

    /** Ask for objects the simulator announced by id only (cache miss type 0 = full update). */
    fun requestMultipleObjects(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing = requestMultipleObjectsImpl(agentId, sessionId, localIds)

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
    ): Outgoing = objectAddImpl(agentId, sessionId, groupId, pcode, material, addFlags, pathCurve, profileCurve, pathBegin, pathEnd, pathScaleX, pathScaleY, pathShearX, pathShearY, pathTwist, pathTwistBegin, pathRadiusOffset, pathTaperX, pathTaperY, pathRevolutions, pathSkew, profileBegin, profileEnd, profileHollow, bypassRaycast, rayStartX, rayStartY, rayStartZ, rayEndX, rayEndY, rayEndZ, rayTargetId, rayEndIsIntersection, scaleX, scaleY, scaleZ, rotX, rotY, rotZ, state)

    /**
     * Set (or clear) one ExtraParams entry on an object (message_template.msg:
     * ObjectExtraParams, Low 99, Zerocoded) — the viewer-to-simulator half of the
     * ExtraParams block the simulator echoes in ObjectUpdate. [paramType] is the
     * LLNetworkData extra-parameter type (0x80 PARAMS_RENDER_MATERIAL carries an
     * LLRenderMaterialParams payload: U32 face count + one UUID per face);
     * [paramData] is the raw ParamData bytes (Variable 1, at most 255 bytes).
     * [paramInUse] false clears the parameter.
     */
    fun objectExtraParams(agentId: UUID, sessionId: UUID, localId: Long, paramType: Int, paramInUse: Boolean, paramData: ByteArray): Outgoing = objectExtraParamsImpl(agentId, sessionId, localId, paramType, paramInUse, paramData)

    /** Delete objects by local id (message_template.msg: ObjectDelete, Low 89, Zerocoded). */
    fun objectDelete(agentId: UUID, sessionId: UUID, localIds: List<Long>, force: Boolean = false): Outgoing = objectDeleteImpl(agentId, sessionId, localIds, force)

    /** Select objects by local id so the simulator sends full [Msg.ObjectProperties] (Low 110, Zerocoded). */
    fun objectSelect(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing = objectSelectImpl(agentId, sessionId, localIds)

    /** Deselect objects after querying their properties (Low 111, Zerocoded). */
    fun objectDeselect(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing = objectDeselectImpl(agentId, sessionId, localIds)

    /** Lightweight object hover/inspect properties request (`RequestObjectPropertiesFamily`, Medium 5). */
    fun requestObjectPropertiesFamily(
        agentId: UUID,
        sessionId: UUID,
        objectId: UUID,
        requestFlags: Long = 0L,
    ): Outgoing = requestObjectPropertiesFamilyImpl(agentId, sessionId, objectId, requestFlags)

    /** Request to sit on an in-world object (AgentRequestSit, High 6). */
    fun agentRequestSit(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
    ): Outgoing = agentRequestSitImpl(agentId, sessionId, targetId, offsetX, offsetY, offsetZ)

    /** Confirm sit after sit-target response (AgentSit, High 7). */
    fun agentSit(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentSit, agentData(agentId, sessionId).toByteArray(), true)

    /** Toggle server-side Always Run flag (SetAlwaysRun, Low 88). */
    fun setAlwaysRun(agentId: UUID, sessionId: UUID, alwaysRun: Boolean): Outgoing = Outgoing(Msg.SetAlwaysRun, agentData(agentId, sessionId).bool(alwaysRun).toByteArray(), true)

    /** Query an object's scripted L$ pay buttons and default price (RequestPayPrice, Low 161). */
    fun requestPayPrice(objectId: UUID): Outgoing = Outgoing(Msg.RequestPayPrice, WireWriter().uuid(objectId).toByteArray(), true)

    /** Destination-is-group flag for `MoneyTransferRequest` (`TRANSACTION_FLAG_DEST_GROUP` in `lltransactionflags.h`). */
    const val TRANSACTION_FLAG_DEST_GROUP = 2

    /** Pay L$ to an object or resident (MoneyTransferRequest, Low 311). */
    fun moneyTransferRequest(
        agentId: UUID,
        sessionId: UUID,
        destId: UUID,
        amount: Int,
        transactionType: Int = 5008, // TRANS_PAY_OBJECT (5001 for gift)
        description: String = "",
        flags: Int = 0,
    ): Outgoing = moneyTransferRequestImpl(agentId, sessionId, destId, amount, transactionType, description, flags)

    /** DeRezObject destination codes (`EDeRezDestination` in `llderez.h`). */
    const val DEST_TAKE_COPY = 1
    const val DEST_TAKE_TO_INVENTORY = 4
    const val DEST_TRASH = 6
    const val DEST_RETURN_TO_OWNER = 9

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
        destination: Int = DEST_TAKE_TO_INVENTORY,
        destFolderId: UUID = NULL_UUID,
        groupId: UUID = NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing = deRezObjectImpl(agentId, sessionId, localIds, destination, destFolderId, groupId, transactionId)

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
    ): Outgoing = multipleObjectUpdateImpl(agentId, sessionId, localId, position, rotationXyz, scale)

    /** Safe maximum message body size for `MultipleObjectUpdate` batches so UDP packets stay under the 1200-byte SL MTU. */
    const val MAX_MULTI_UPDATE_BODY_BYTES = 1100

    /** Single object transform entry for [multipleObjectUpdateBatch]. */
    data class ObjectTransformUpdate(
        val localId: Long,
        val position: Vec3? = null,
        val rotationXyz: Vec3? = null,
        val scale: Vec3? = null,
    )

    /**
     * Encode multiple object transform updates into one or more MTU-safe `MultipleObjectUpdate`
     * (Medium 2) packets, chunking `ObjectData` blocks under [maxBodyBytes] (default 1100 bytes)
     * and the 255-block `u8` count ceiling.
     */
    fun multipleObjectUpdateBatch(
        agentId: UUID,
        sessionId: UUID,
        updates: List<ObjectTransformUpdate>,
        maxBodyBytes: Int = MAX_MULTI_UPDATE_BODY_BYTES,
    ): List<Outgoing> = multipleObjectUpdateBatchImpl(agentId, sessionId, updates, maxBodyBytes)

    /** Bit flag OR'd into `AttachmentPt` / `AttachmentPoint` to stack instead of replacing existing attachments. */
    const val ATTACHMENT_ADD_FLAG = 0x80

    /** Safe maximum message body size for `RezMultipleAttachmentsFromInv` so UDP packets stay under the 1200-byte SL MTU. */
    const val MAX_MULTI_ATTACH_BODY_BYTES = 1100

    /** One attachment entry for `RezMultipleAttachmentsFromInv` (Low 396). */
    data class AttachmentRezItem(
        val itemId: UUID,
        val ownerId: UUID,
        val attachmentPt: Int = ATTACHMENT_ADD_FLAG,
        val itemFlags: Long = 0L,
        val groupMask: Long = 0L,
        val everyoneMask: Long = 0L,
        val nextOwnerMask: Long = 0L,
        val name: String = "",
        val description: String = "",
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
    ): Outgoing = rezSingleAttachmentFromInvImpl(agentId, sessionId, itemId, ownerId, attachmentPt, append, itemFlags, groupMask, everyoneMask, nextOwnerMask, name, description)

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
    ): Outgoing = rezMultipleAttachmentsFromInvImpl(agentId, sessionId, items, compoundMsgId, totalObjects, firstDetachAll)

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
        maxBodyBytes: Int = MAX_MULTI_ATTACH_BODY_BYTES,
    ): List<Outgoing> = rezMultipleAttachmentsFromInvChunkedImpl(agentId, sessionId, items, firstDetachAll, maxBodyBytes)

    /**
     * Attach one or more rezzed world objects to [attachmentPt] (`ObjectAttach`, Low 112).
     * Set bit [ATTACHMENT_ADD_FLAG] (`0x80`) on [attachmentPt] to stack without replacing.
     */
    fun objectAttach(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        attachmentPt: Int = ATTACHMENT_ADD_FLAG,
        rotationX: Float = 0f,
        rotationY: Float = 0f,
        rotationZ: Float = 0f,
    ): Outgoing = objectAttachImpl(agentId, sessionId, localIds, attachmentPt, rotationX, rotationY, rotationZ)

    /** Detach one or more worn scene objects by local ID (`ObjectDetach`, Low 113). */
    fun objectDetach(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
    ): Outgoing = objectDetachImpl(agentId, sessionId, localIds)

    /** Drop one or more worn scene objects onto land by local ID (`ObjectDrop`, Low 114). */
    fun objectDrop(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
    ): Outgoing = objectDropImpl(agentId, sessionId, localIds)

    /** Detach an attachment back into inventory (DetachAttachmentIntoInv, Low 397). */
    fun detachAttachmentIntoInv(agentId: UUID, itemId: UUID): Outgoing = detachAttachmentIntoInvImpl(agentId, itemId)

    /** Rez an inventory object into the world at [rayEnd] (RezObject, Low 293). */
    fun rezObject(
        agentId: UUID,
        sessionId: UUID,
        itemId: UUID,
        folderId: UUID,
        assetId: UUID = NULL_UUID,
        invType: Int = 6,
        assetType: Int = 6,
        rayStart: Vec3,
        rayEnd: Vec3,
        name: String,
        description: String = "",
        agentGroupId: UUID = NULL_UUID,
        itemGroupId: UUID = NULL_UUID,
        creatorId: UUID = agentId,
        ownerId: UUID = agentId,
        lastOwnerId: UUID = NULL_UUID,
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
        rayTargetId: UUID = NULL_UUID,
        rayEndIsIntersection: Boolean = false,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing = rezObjectImpl(agentId, sessionId, itemId, folderId, assetId, invType, assetType, rayStart, rayEnd, name, description, agentGroupId, itemGroupId, creatorId, ownerId, lastOwnerId, baseMask, ownerMask, groupMask, everyoneMask, nextOwnerMask, groupOwned, flags, saleType, salePrice, creationDate, crc32, bypassRaycast, rezSelected, removeItem, rayTargetId, rayEndIsIntersection, transactionId)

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
        assetId: UUID = NULL_UUID,
        invType: Int = 6,
        assetType: Int = 6,
        name: String,
        description: String = "",
        itemGroupId: UUID = NULL_UUID,
        creatorId: UUID = agentId,
        ownerId: UUID = agentId,
        lastOwnerId: UUID = NULL_UUID,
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
    ): Outgoing = rezRestoreToWorldImpl(agentId, sessionId, itemId, folderId, assetId, invType, assetType, name, description, itemGroupId, creatorId, ownerId, lastOwnerId, baseMask, ownerMask, groupMask, everyoneMask, nextOwnerMask, groupOwned, flags, saleType, salePrice, creationDate, transactionId)

    /** Reply to a ScriptQuestion permission prompt (ScriptAnswerYes, Low 132). */
    fun scriptAnswerYes(
        agentId: UUID,
        sessionId: UUID,
        taskId: UUID,
        itemId: UUID,
        questions: Int,
    ): Outgoing = scriptAnswerYesImpl(agentId, sessionId, taskId, itemId, questions)

    /** Force the simulator to release all script-captured controls for this agent (ForceScriptControlRelease, Low 192). */
    fun forceScriptControlRelease(
        agentId: UUID,
        sessionId: UUID,
    ): Outgoing = forceScriptControlReleaseImpl(agentId, sessionId)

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
    ): Outgoing = revokePermissionsImpl(agentId, sessionId, objectId, objectPermissions)

    /** Request the resident's mute list from the simulator (`MuteListRequest`, Low 262). */
    fun muteListRequest(
        agentId: UUID,
        sessionId: UUID,
        muteCrc: Long = 0L,
    ): Outgoing = muteListRequestImpl(agentId, sessionId, muteCrc)

    /** Mute / block a resident or object (`UpdateMuteListEntry`, Low 263). muteType: 0 = by-name, 1 = resident, 2 = object, 3 = group. */
    fun updateMuteListEntry(
        agentId: UUID,
        sessionId: UUID,
        muteId: UUID,
        muteName: String,
        muteType: Int = 1,
        muteFlags: Long = 0L,
    ): Outgoing = updateMuteListEntryImpl(agentId, sessionId, muteId, muteName, muteType, muteFlags)

    /** Remove a mute/block entry (`RemoveMuteListEntry`, Low 264). */
    fun removeMuteListEntry(
        agentId: UUID,
        sessionId: UUID,
        muteId: UUID,
        muteName: String,
    ): Outgoing = removeMuteListEntryImpl(agentId, sessionId, muteId, muteName)

    /** Announce an updated mute list Xfer filename (`MuteListUpdate`, Low 318). */
    fun muteListUpdate(agentId: UUID, filename: String): Outgoing = muteListUpdateImpl(agentId, filename)

    /** Confirm the viewer's cached mute list CRC matches (`UseCachedMuteList`, Low 319). */
    fun useCachedMuteList(agentId: UUID): Outgoing = useCachedMuteListImpl(agentId)

    /** Request a file or vfile over the Second Life Xfer system (`RequestXfer`, Low 156). */
    fun requestXfer(
        xferId: Long,
        filename: String,
        filePath: Int = XFER_FILE_PATH_CACHE,
        deleteOnCompletion: Boolean = true,
        useBigPackets: Boolean = false,
        vFileId: UUID = NULL_UUID,
        vFileType: Int = -1,
    ): Outgoing = requestXferImpl(xferId, filename, filePath, deleteOnCompletion, useBigPackets, vFileId, vFileType)

    /** Acknowledge an Xfer data packet (`ConfirmXferPacket`, High 19). */
    fun confirmXferPacket(xferId: Long, packet: Long): Outgoing = confirmXferPacketImpl(xferId, packet)

    /** Abort an in-flight Xfer (`AbortXfer`, Low 157). */
    fun abortXfer(xferId: Long, result: Int): Outgoing = abortXferImpl(xferId, result)

    /** Build a `SendXferPacket` (High 18) frame; when [packetNum] == 0 and [totalSizePrefix] != null, prefixes S32 size. */
    fun sendXferPacket(
        xferId: Long,
        packetNum: Int,
        payload: ByteArray,
        isLast: Boolean,
        totalSizePrefix: Int? = if (packetNum == 0) payload.size else null,
    ): Outgoing = sendXferPacketImpl(xferId, packetNum, payload, isLast, totalSizePrefix)

    fun avatarPropertiesRequest(agentId: UUID, sessionId: UUID, avatarId: UUID) = Outgoing(Msg.AvatarPropertiesRequest, agentData(agentId, sessionId).uuid(avatarId).toByteArray(), true)

    /** Offer a teleport to [targetId]: the simulator turns it into a lure instant message for them. */
    fun startLure(agentId: UUID, sessionId: UUID, targetId: UUID, message: String) = Outgoing(Msg.StartLure, agentData(agentId, sessionId).u8(0).str1(truncateUtf8Bytes(message, 254)).u8(1).uuid(targetId).toByteArray(), true)

    fun teleportLureRequest(agentId: UUID, sessionId: UUID, lureId: UUID, flags: Long = 0) = Outgoing(Msg.TeleportLureRequest, agentData(agentId, sessionId).uuid(lureId).u32(flags).toByteArray(), true)

    fun acceptFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID, callingCardFolder: UUID) = Outgoing(Msg.AcceptFriendship, agentData(agentId, sessionId).uuid(transactionId).u8(1).uuid(callingCardFolder).toByteArray(), true)

    fun declineFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID) = Outgoing(Msg.DeclineFriendship, agentData(agentId, sessionId).uuid(transactionId).toByteArray(), true)

    /** Terminate a friendship (`TerminateFriendship`, Low 300). */
    fun terminateFriendship(agentId: UUID, sessionId: UUID, exFriendId: UUID): Outgoing = terminateFriendshipImpl(agentId, sessionId, exFriendId)

    /** Grant or revoke online/map/modify rights for a friend (`GrantUserRights`, Low 320). */
    fun grantUserRights(agentId: UUID, sessionId: UUID, friendId: UUID, rightsMask: Int): Outgoing = grantUserRightsImpl(agentId, sessionId, friendId, rightsMask)

    /** Query a friend's global map coordinates (`FindAgent`, Low 256, NotTrusted, Unencoded). */
    fun findAgent(hunterId: UUID, preyId: UUID): Outgoing = findAgentImpl(hunterId, preyId)

    /** Set the resident's Home start location (`SetStartLocationRequest`, Low 324). */
    fun setStartLocationRequest(
        agentId: UUID,
        sessionId: UUID,
        simName: String,
        position: Vec3,
        lookAt: Vec3 = Vec3(1f, 0f, 0f),
        locationId: Long = 1L,
    ): Outgoing = setStartLocationRequestImpl(agentId, sessionId, simName, position, lookAt, locationId)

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
    ): Outgoing = createInventoryItemImpl(agentId, sessionId, folderId, transactionId, callbackId, nextOwnerMask, assetType, invType, wearableType, name, description)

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
    ): Outgoing = assetUploadRequestImpl(transactionId, assetType, assetData, tempfile, storeLocal)

    const val TRANSFER_CHANNEL_ASSET = 2
    const val TRANSFER_SOURCE_ASSET = 2
    const val TRANSFER_SOURCE_SIM_INV_ITEM = 3
    const val TRANSFER_STATUS_OK = 0
    const val TRANSFER_STATUS_DONE = 1
    const val TRANSFER_STATUS_SKIP = 2
    const val TRANSFER_STATUS_ABORT = 3
    const val TRANSFER_STATUS_ERROR = -1
    const val TRANSFER_STATUS_UNKNOWN_SOURCE = -2
    const val TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS = -3

    /**
     * UDP `TransferRequest` (Low 153, NotTrusted, Zerocoded).
     * Encodes `TransferInfo { TransferID, ChannelType (S32), SourceType (S32), Priority (F32), Params (Variable 2) }`.
     */
    fun transferRequest(
        transferId: UUID,
        channelType: Int = TRANSFER_CHANNEL_ASSET,
        sourceType: Int = TRANSFER_SOURCE_ASSET,
        priority: Float = 100.0f,
        params: ByteArray,
    ): Outgoing = transferRequestImpl(transferId, channelType, sourceType, priority, params)

    /**
     * Convenience `TransferRequest` for fetching an asset by UUID and Second Life `AssetType`
     * (`LLTST_ASSET = 2`, `Params = AssetID (LLUUID) + AssetType (S32)`).
     */
    fun transferAssetRequest(
        transferId: UUID,
        assetId: UUID,
        assetType: Int,
        priority: Float = 100.0f,
    ): Outgoing = transferAssetRequestImpl(transferId, assetId, assetType, priority)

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
    ): Outgoing = transferSimInvItemRequestImpl(transferId, agentId, sessionId, ownerId, taskId, itemId, assetId, assetType, priority)

    /**
     * UDP `TransferAbort` (Low 155, NotTrusted, Zerocoded).
     * Encodes `TransferInfo { TransferID, ChannelType (S32) }`.
     */
    fun transferAbort(
        transferId: UUID,
        channelType: Int = TRANSFER_CHANNEL_ASSET,
    ): Outgoing = transferAbortImpl(transferId, channelType)

    /** Server-side `TransferInfo` (Low 154, Trusted, Zerocoded) builder (used in tests). */
    fun transferInfo(
        transferId: UUID,
        channelType: Int = TRANSFER_CHANNEL_ASSET,
        targetType: Int = 0,
        status: Int = TRANSFER_STATUS_OK,
        size: Int,
        params: ByteArray = ByteArray(0),
    ): Outgoing = transferInfoImpl(transferId, channelType, targetType, status, size, params)

    /** Server-side `TransferPacket` (High 17, Trusted, Unencoded) builder (used in tests). */
    fun transferPacket(
        transferId: UUID,
        channelType: Int = TRANSFER_CHANNEL_ASSET,
        packet: Int,
        status: Int,
        data: ByteArray,
    ): Outgoing = transferPacketImpl(transferId, channelType, packet, status, data)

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
    ): Outgoing = requestImageImpl(agentId, sessionId, imageId, discardLevel, downloadPriority, packet, type)

    /** Server-side `ImageData` (High 9, Trusted, Unencoded) builder (used in tests). */
    fun imageData(
        imageId: UUID,
        codec: Int = 2,
        size: Long,
        packets: Int,
        data: ByteArray,
    ): Outgoing = imageDataImpl(imageId, codec, size, packets, data)

    /** Server-side `ImagePacket` (High 10, Trusted, Unencoded) builder (used in tests). */
    fun imagePacket(
        imageId: UUID,
        packet: Int,
        data: ByteArray,
    ): Outgoing = imagePacketImpl(imageId, packet, data)

    /** Server-side `ImageNotInDatabase` (Low 86, Trusted, Unencoded) builder (used in tests). */
    fun imageNotInDatabase(imageId: UUID): Outgoing = imageNotInDatabaseImpl(imageId)

    fun uuidNameRequest(ids: List<UUID>): Outgoing = uuidNameRequestImpl(ids)

    fun uuidGroupNameRequest(ids: List<UUID>): Outgoing = uuidGroupNameRequestImpl(ids)

    fun agentDataUpdateRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(Msg.AgentDataUpdateRequest, agentData(agentId, sessionId).toByteArray(), true)

    fun moneyBalanceRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.MoneyBalanceRequest, agentData(agentId, sessionId).uuid(NULL_UUID).toByteArray(), true)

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
    ): Outgoing = mapBlockRequestImpl(agentId, sessionId, minX, maxX, minY, maxY, flags, estateId, godlike)

    /** Request world-map items (agents, telehubs, infohubs, events, classifieds) for a region (`MapItemRequest`, Low 410). */
    fun mapItemRequest(
        agentId: UUID,
        sessionId: UUID,
        itemType: Int,
        regionHandle: Long,
        flags: Long = 0L,
        estateId: Long = 0L,
        godlike: Boolean = false,
    ): Outgoing = mapItemRequestImpl(agentId, sessionId, itemType, regionHandle, flags, estateId, godlike)

    fun parcelInfoRequest(agentId: UUID, sessionId: UUID, parcelId: UUID): Outgoing = parcelInfoRequestImpl(agentId, sessionId, parcelId)

    fun eventInfoRequest(agentId: UUID, sessionId: UUID, eventId: Long): Outgoing = eventInfoRequestImpl(agentId, sessionId, eventId)

    fun teleportLocationRequest(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) = teleportLocationRequestImpl(agentId, sessionId, regionHandle, x, y, z)

    /** Teleport to the home location (a null landmark means "home"). */
    fun teleportHome(agentId: UUID, sessionId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, agentData(agentId, sessionId).uuid(NULL_UUID).toByteArray(), true)

    /** Teleport to a specific landmark asset UUID. */
    fun teleportLandmark(agentId: UUID, sessionId: UUID, landmarkAssetId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, agentData(agentId, sessionId).uuid(landmarkAssetId).toByteArray(), true)

    // ---- Gestures (ActivateGestures Low 316, DeactivateGestures Low 317) ----

    fun activateGestures(agentId: UUID, sessionId: UUID, gestures: List<Pair<UUID, UUID>>): Outgoing = activateGesturesImpl(agentId, sessionId, gestures)

    fun deactivateGestures(agentId: UUID, sessionId: UUID, itemIds: List<UUID>): Outgoing = deactivateGesturesImpl(agentId, sessionId, itemIds)

    /** Start or stop an avatar animation (`AgentAnimation`, High 5). */
    fun agentAnimation(agentId: UUID, sessionId: UUID, animId: UUID, start: Boolean = true): Outgoing = agentAnimations(agentId, sessionId, listOf(animId to start))

    /** Atomically start and/or stop multiple avatar animations (`AgentAnimation`, High 5). */
    fun agentAnimations(agentId: UUID, sessionId: UUID, updates: List<Pair<UUID, Boolean>>): Outgoing = agentAnimationsImpl(agentId, sessionId, updates)

    /** Trigger a 3D sound at [position] (`SoundTrigger`, High 29). */
    fun soundTrigger(
        soundId: UUID,
        ownerId: UUID,
        objectId: UUID,
        parentId: UUID,
        regionHandle: Long,
        position: Vec3,
        gain: Float = 1.0f,
    ): Outgoing = soundTriggerImpl(soundId, ownerId, objectId, parentId, regionHandle, position, gain)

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
        screenshotId: UUID = NULL_UUID,
        objectId: UUID = NULL_UUID,
        abuserId: UUID = NULL_UUID,
        abuseRegionName: String = "",
        abuseRegionId: UUID = NULL_UUID,
        summary: String,
        details: String = "",
        versionString: String = "",
    ): Outgoing = userReportImpl(agentId, sessionId, reportType, category, position, checkFlags, screenshotId, objectId, abuserId, abuseRegionName, abuseRegionId, summary, details, versionString)

    // ---- Grid Directory Search (Dir*Query Low 33..42) ----

    /** Directory query flag requesting agent-owned personal parcels in `PlacesQuery` (Low 29). */
    const val DFQ_AGENT_OWNED: Long = 0x08L

    /** Directory query flag requesting group-owned parcels in `PlacesQuery` (Low 29). */
    const val DFQ_GROUP_OWNED: Long = 0x10L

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
        queryFlags: Long = DFQ_GROUP_OWNED,
        category: Int = -1,
        simName: String = "",
    ): Outgoing = placesQueryImpl(agentId, sessionId, queryId, transactionId, queryText, queryFlags, category, simName)

    fun dirPlacesQuery(
        agentId: UUID,
        sessionId: UUID,
        queryId: UUID,
        queryText: String,
        queryFlags: Long = 0x00000401L,
        category: Int = -1,
        simName: String = "",
        queryStart: Int = 0,
    ) = dirPlacesQueryImpl(agentId, sessionId, queryId, queryText, queryFlags, category, simName, queryStart)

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
    ) = dirFindQueryImpl(agentId, sessionId, queryId, queryText, queryFlags, queryStart)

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
    ) = dirClassifiedQueryImpl(agentId, sessionId, queryId, queryText, queryFlags, category, queryStart)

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
    ) = dirLandQueryImpl(agentId, sessionId, queryId, queryFlags, searchType, price, area, queryStart)

    // ---- Land / Parcel Management & Terraform ----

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
        mediaId: UUID = NULL_UUID,
        mediaAutoScale: Boolean = true,
        groupId: UUID = NULL_UUID,
        passPrice: Int = 0,
        passHours: Float = 0f,
        landingType: Int = 0,
        userLocation: Vec3 = Vec3.ZERO,
        userLookAt: Vec3 = Vec3(1f, 0f, 0f),
        authBuyerId: UUID = NULL_UUID,
        category: Int = 0,
        snapshotId: UUID = NULL_UUID,
    ) = parcelPropertiesUpdateImpl(agentId, sessionId, localId, updateFlags, parcelFlags, salePrice, name, description, musicUrl, mediaUrl, mediaId, mediaAutoScale, groupId, passPrice, passHours, landingType, userLocation, userLookAt, authBuyerId, category, snapshotId)

    /** Request per-owner prim counts for a parcel (`ParcelObjectOwnersRequest`, Low 56). */
    fun parcelObjectOwnersRequest(agentId: UUID, sessionId: UUID, localId: Int) = parcelObjectOwnersRequestImpl(agentId, sessionId, localId)

    /** Request live parcel dwell / traffic score (`ParcelDwellRequest`, Low 218). */
    fun parcelDwellRequest(agentId: UUID, sessionId: UUID, localId: Int, parcelId: UUID = NULL_UUID) = parcelDwellRequestImpl(agentId, sessionId, localId, parcelId)

    /** Set parcel auto-return timer in minutes (`ParcelSetOtherCleanTime`, Low 200; 0 disables). */
    fun parcelSetOtherCleanTime(agentId: UUID, sessionId: UUID, localId: Int, otherCleanTime: Int) = parcelSetOtherCleanTimeImpl(agentId, sessionId, localId, otherCleanTime)

    /** Request parcel Allowed (flags=1) or Banned (flags=2) residents list. */
    fun parcelAccessListRequest(agentId: UUID, sessionId: UUID, localId: Int, flags: Long, sequenceId: Int = 1) = parcelAccessListRequestImpl(agentId, sessionId, localId, flags, sequenceId)

    /** Replace parcel Allowed (flags=1) or Banned (flags=2) residents list. */
    fun parcelAccessListUpdate(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        flags: Long,
        entries: List<ParcelAccessEntry>,
    ): Outgoing = parcelAccessListUpdateImpl(agentId, sessionId, localId, flags, entries)

    /** Return objects on parcel: returnType 2 = Owner, 4 = Group, 8 = Other/Non-owner, 16 = Selected list. */
    fun parcelReturnObjects(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        returnType: Long,
        ownerIds: List<UUID> = emptyList(),
        taskIds: List<UUID> = emptyList(),
    ): Outgoing = parcelReturnObjectsImpl(agentId, sessionId, localId, returnType, ownerIds, taskIds)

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
    ) = modifyLandImpl(agentId, sessionId, localId, action, brushSize, seconds, height, west, south, east, north)

    /** Undo the agent's most recent terrain brush stroke (`UndoLand`, Low 77, NotTrusted, Unencoded). */
    fun undoLand(agentId: UUID, sessionId: UUID): Outgoing = undoLandImpl(agentId, sessionId)

    // ---- Inventory Folder & Item Management ----

    fun createInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = createInventoryFolderImpl(agentId, sessionId, folderId, parentId, name, type)

    fun updateInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, parentId: UUID, name: String, type: Int = -1) = updateInventoryFolderImpl(agentId, sessionId, folderId, parentId, name, type)

    fun moveInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID, newParentId: UUID) = moveInventoryFolderImpl(agentId, sessionId, folderId, newParentId)

    fun removeInventoryFolder(agentId: UUID, sessionId: UUID, folderId: UUID) = removeInventoryFolderImpl(agentId, sessionId, folderId)

    fun moveInventoryItem(agentId: UUID, sessionId: UUID, itemId: UUID, newFolderId: UUID, newName: String = "") = moveInventoryItemImpl(agentId, sessionId, itemId, newFolderId, newName)

    /**
     * Update an inventory item's metadata, permissions, and sale info (`UpdateInventoryItem`, Low 266).
     * Encodes the exact `LLInventoryItem` wire block including its unsigned 32-bit CRC.
     */
    fun updateInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        item: InventoryItem,
        transactionId: UUID = NULL_UUID,
        callbackId: Long = 0L,
    ): Outgoing = updateInventoryItemImpl(agentId, sessionId, item, transactionId, callbackId)

    /**
     * Encode an `UpdateCreateInventoryItem` (Low 267) reply for created or updated inventory items.
     * Matches [Incoming.UpdateCreateInventoryItem] decoding (`callbackBeforeFolder = false`).
     */
    fun updateCreateInventoryItem(
        agentId: UUID,
        simApproved: Boolean = true,
        transactionId: UUID = NULL_UUID,
        items: List<InventoryItem>,
        callbackIds: List<Long> = List(items.size) { 0L },
    ): Outgoing = updateCreateInventoryItemImpl(agentId, simApproved, transactionId, items, callbackIds)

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
        objectId: UUID = NULL_UUID,
    ): Outgoing = copyInventoryFromNotecardImpl(agentId, sessionId, notecardItemId, itemId, folderId, objectId)

    /** Copy an inventory item into [newFolderId] (`CopyInventoryItem`, Low 269). */
    fun copyInventoryItem(
        agentId: UUID,
        sessionId: UUID,
        oldItemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        oldAgentId: UUID = agentId,
        callbackId: Long = 0L,
    ) = copyInventoryItemImpl(agentId, sessionId, oldItemId, newFolderId, newName, oldAgentId, callbackId)

    fun removeInventoryItem(agentId: UUID, sessionId: UUID, itemId: UUID) = removeInventoryItemImpl(agentId, sessionId, itemId)

    fun purgeInventoryDescendents(agentId: UUID, sessionId: UUID, folderId: UUID) = purgeInventoryDescendentsImpl(agentId, sessionId, folderId)

    /** Request folder children over UDP (`FetchInventoryDescendents`, Low 277). */
    fun fetchInventoryDescendents(
        agentId: UUID,
        sessionId: UUID,
        folderId: UUID,
        ownerId: UUID = agentId,
        sortOrder: Int = 1,
        fetchFolders: Boolean = true,
        fetchItems: Boolean = true,
    ) = fetchInventoryDescendentsImpl(agentId, sessionId, folderId, ownerId, sortOrder, fetchFolders, fetchItems)

    /** Encode an `InventoryDescendents` (Low 278) reply with child folders and items. */
    fun inventoryDescendents(
        folderId: UUID,
        ownerId: UUID,
        version: Int,
        descendents: Int,
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
    ): Outgoing = inventoryDescendentsImpl(folderId, ownerId, version, descendents, folders, items)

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
    ): List<Outgoing> = inventoryDescendentsChunksImpl(
        folderId = folderId,
        ownerId = ownerId,
        version = version,
        descendents = descendents,
        folders = folders,
        items = items,
        maxDatagramBytes = maxDatagramBytes,
    )

    // ---- Object Inspect, Rename, Buy ----

    fun objectBuy(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        saleType: Int,
        salePrice: Int,
        categoryId: UUID = NULL_UUID,
        groupId: UUID = NULL_UUID,
    ): Outgoing = objectBuyImpl(agentId, sessionId, localId, saleType, salePrice, categoryId, groupId)

    fun objectName(agentId: UUID, sessionId: UUID, localId: Long, name: String): Outgoing = objectNameImpl(agentId, sessionId, localId, name)

    fun objectDescription(agentId: UUID, sessionId: UUID, localId: Long, description: String): Outgoing = objectDescriptionImpl(agentId, sessionId, localId, description)

    // ---- Build Studio, Shape, Flags, TextureEntry, Task Inventory, & LSL Scripts ----

    fun objectShape(agentId: UUID, sessionId: UUID, localId: Long, params: PrimParams): Outgoing = objectShapeImpl(agentId, sessionId, localId, params)

    fun objectFlagUpdate(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
        extraPhysics: app.linkpoint.core.scene.ObjectPhysicsData? = null,
    ): Outgoing = objectFlagUpdateImpl(agentId, sessionId, localId, usePhysics, isTemporary, isPhantom, castShadows, extraPhysics)

    /**
     * Update object click action (`ObjectClickAction`, Low 95, NotTrusted, Unencoded).
     * `AgentData { AgentID, SessionID }`, `ObjectData Variable { ObjectLocalID U32, ClickAction U8 }`.
     */
    fun objectClickAction(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        clickAction: Int,
    ): Outgoing = objectClickActionImpl(agentId, sessionId, localIds, clickAction)

    /**
     * Update object physical material (`ObjectMaterial`, Low 97, NotTrusted, Zerocoded).
     * `AgentData { AgentID, SessionID }`, `ObjectData Variable { ObjectLocalID U32, Material U8 }`.
     */
    fun objectMaterial(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        material: Int,
    ): Outgoing = objectMaterialImpl(agentId, sessionId, localIds, material)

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
    ): Outgoing = objectOwnerImpl(agentId, sessionId, ownerId, groupId, localIds, override)

    /**
     * Assign or clear an object's group (`ObjectGroup`, Low 101, NotTrusted, Zerocoded).
     * `AgentData { AgentID, SessionID, GroupID }`, `ObjectData Variable { ObjectLocalID U32 }`.
     */
    fun objectGroup(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        localIds: List<Long>,
    ): Outgoing = objectGroupImpl(agentId, sessionId, groupId, localIds)

    fun objectImage(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        textureEntry: ByteArray,
        mediaUrl: String = "",
    ): Outgoing = objectImageImpl(agentId, sessionId, localId, textureEntry, mediaUrl)

    fun objectDuplicate(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        offset: Vec3,
        dupFlags: Long = 0L,
        groupId: UUID = NULL_UUID,
    ): Outgoing = objectDuplicateImpl(agentId, sessionId, localIds, offset, dupFlags, groupId)

    /**
     * Duplicate one or more objects onto a raycast target (`ObjectDuplicateOnRay`, Low 91).
     */
    fun objectDuplicateOnRay(
        agentId: UUID,
        sessionId: UUID,
        localIds: List<Long>,
        rayStart: Vec3,
        rayEnd: Vec3,
        groupId: UUID = NULL_UUID,
        bypassRaycast: Boolean = false,
        rayEndIsIntersection: Boolean = false,
        copyCenters: Boolean = false,
        copyRotates: Boolean = false,
        rayTargetId: UUID = NULL_UUID,
        dupFlags: Long = 0L,
    ): Outgoing = objectDuplicateOnRayImpl(
        agentId = agentId,
        sessionId = sessionId,
        localIds = localIds,
        rayStart = rayStart,
        rayEnd = rayEnd,
        groupId = groupId,
        bypassRaycast = bypassRaycast,
        rayEndIsIntersection = rayEndIsIntersection,
        copyCenters = copyCenters,
        copyRotates = copyRotates,
        rayTargetId = rayTargetId,
        dupFlags = dupFlags,
    )

    /** Link two or more prims into one linkset (`ObjectLink`, Low 115). The first ID in [localIds] becomes the root prim. */
    fun objectLink(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing = objectLinkImpl(agentId, sessionId, localIds)

    fun objectDelink(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing = objectDelinkImpl(agentId, sessionId, localIds)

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
    ): Outgoing = objectPermissionsImpl(agentId, sessionId, localIds, field, set, mask, override)

    fun objectSaleInfo(agentId: UUID, sessionId: UUID, localId: Long, saleType: Int, salePrice: Int): Outgoing = objectSaleInfoImpl(agentId, sessionId, localId, saleType, salePrice)

    fun requestTaskInventory(agentId: UUID, sessionId: UUID, localId: Long): Outgoing = requestTaskInventoryImpl(agentId, sessionId, localId)

    /** Rez a new LSL script inside an in-world prim (`RezScript`, Low 304). */
    fun rezScript(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        groupId: UUID = NULL_UUID,
        enabled: Boolean = true,
        itemId: UUID = NULL_UUID,
        folderId: UUID = NULL_UUID,
        name: String = "New Script",
        description: String = "",
        baseMask: Long = 0x7FFFFFFFL,
        ownerMask: Long = 0x7FFFFFFFL,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        nextOwnerMask: Long = 0x0008E000L,
        groupOwned: Boolean = false,
        creationDate: Int = (System.currentTimeMillis() / 1000L).toInt(),
    ): Outgoing = rezScriptImpl(agentId, sessionId, localId, groupId, enabled, itemId, folderId, name, description, baseMask, ownerMask, groupMask, everyoneMask, nextOwnerMask, groupOwned, creationDate)

    /** Copy/insert an agent inventory item into an in-world prim's contents (`UpdateTaskInventory`, Low 286). */
    fun updateTaskInventory(
        agentId: UUID,
        sessionId: UUID,
        localId: Long,
        item: InventoryItem,
        key: Int = 0,
    ): Outgoing = updateTaskInventoryImpl(agentId, sessionId, localId, item, key)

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
    ): Outgoing = updateTaskInventoryImpl(agentId, sessionId, localId, item, nextOwnerMask, groupMask, everyoneMask, key)

    fun removeTaskInventory(agentId: UUID, sessionId: UUID, localId: Long, itemId: UUID): Outgoing = removeTaskInventoryImpl(agentId, sessionId, localId, itemId)

    /** Copy/move an item from an in-world task's contents into an agent inventory folder (`MoveTaskInventory`, Low 288). */
    fun moveTaskInventory(agentId: UUID, sessionId: UUID, folderId: UUID, localId: Long, itemId: UUID): Outgoing = moveTaskInventoryImpl(agentId, sessionId, folderId, localId, itemId)

    fun getScriptRunning(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = getScriptRunningImpl(agentId, sessionId, objectId, itemId)

    fun setScriptRunning(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID, running: Boolean): Outgoing = setScriptRunningImpl(agentId, sessionId, objectId, itemId, running)

    fun scriptReset(agentId: UUID, sessionId: UUID, objectId: UUID, itemId: UUID): Outgoing = scriptResetImpl(agentId, sessionId, objectId, itemId)

    // ---- Avatar Appearance & Wearables ----

    internal val DEFAULT_AVATAR_BOUNDING_SIZE = Vec3(0.45f, 0.6f, 1.75f)

    fun agentSetAppearance(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        size: Vec3? = null,
        visualParams: ByteArray,
        textureEntry: ByteArray = ByteArray(0),
        wearableData: List<Pair<Int, UUID>> = emptyList(),
        hoverZ: Float = 0f,
    ): Outgoing = agentSetAppearanceImpl(agentId, sessionId, serialNum, size, visualParams, textureEntry, wearableData, hoverZ)

    /** `RebakeAvatarTextures` (Low 87, Trusted, Unencoded): server-to-client request to rebake a texture UUID (also used in tests). */
    fun rebakeAvatarTextures(textureId: UUID): Outgoing = rebakeAvatarTexturesImpl(textureId)

    fun agentIsNowWearing(
        agentId: UUID,
        sessionId: UUID,
        wearables: List<Pair<UUID, Int>>,
        includeAllSlots: Boolean = false,
    ): Outgoing = agentIsNowWearingImpl(agentId, sessionId, wearables, includeAllSlots)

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
    ): Outgoing = linkInventoryItemImpl(agentId, sessionId, folderId, oldItemId, assetType, invType, name, description, callbackId, transactionId)

    fun agentWearablesRequest(agentId: UUID, sessionId: UUID): Outgoing = agentWearablesRequestImpl(agentId, sessionId)

    /**
     * Simulator-only `AgentWearablesUpdate` (Low 382, Trusted, Zerocoded): kept for simulator-side
     * test mocks; clients must transmit `AgentIsNowWearing` (Low 383) instead.
     */
    fun agentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<WornWearable>,
    ): Outgoing = agentWearablesUpdateImpl(agentId, sessionId, serialNum, wearables)
    fun agentCachedTexture(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Int,
        wearables: List<Pair<Int, UUID>>,
    ): Outgoing = agentCachedTextureImpl(agentId, sessionId, serialNum, wearables)

    /** `AgentCachedTextureResponse` (Low 385, Trusted, Zerocoded): server-to-client reply with cached bake UUIDs (also used in tests). */
    fun agentCachedTextureResponse(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Int,
        wearables: List<Incoming.CachedTextureEntry>,
    ): Outgoing = agentCachedTextureResponseImpl(agentId, sessionId, serialNum, wearables)

    // ---- Profile Updates, Picks, Classifieds, Private Notes, Estate & Parcel Actions ----

    fun genericMessage(
        agentId: UUID,
        sessionId: UUID,
        method: String,
        params: List<String> = emptyList(),
        invoice: UUID = NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing = genericMessageImpl(agentId, sessionId, method, params, invoice, transactionId)

    fun avatarPropertiesUpdate(
        agentId: UUID,
        sessionId: UUID,
        imageId: UUID,
        flImageId: UUID = NULL_UUID,
        aboutText: String,
        flAboutText: String = "",
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
        profileUrl: String = "",
    ): Outgoing = avatarPropertiesUpdateImpl(agentId, sessionId, imageId, flImageId, aboutText, flAboutText, allowPublish, maturePublish, profileUrl)

    fun avatarNotesUpdate(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        notes: String,
    ): Outgoing = avatarNotesUpdateImpl(agentId, sessionId, targetId, notes)

    fun pickInfoUpdate(
        agentId: UUID,
        sessionId: UUID,
        pickId: UUID,
        creatorId: UUID,
        topPick: Boolean = false,
        parcelId: UUID = NULL_UUID,
        name: String,
        desc: String,
        snapshotId: UUID = NULL_UUID,
        posGlobalX: Double,
        posGlobalY: Double,
        posGlobalZ: Double,
        sortOrder: Int = 0,
        enabled: Boolean = true,
    ): Outgoing = pickInfoUpdateImpl(agentId, sessionId, pickId, creatorId, topPick, parcelId, name, desc, snapshotId, posGlobalX, posGlobalY, posGlobalZ, sortOrder, enabled)

    fun pickDelete(agentId: UUID, sessionId: UUID, pickId: UUID): Outgoing = pickDeleteImpl(agentId, sessionId, pickId)

    fun classifiedInfoRequest(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = classifiedInfoRequestImpl(agentId, sessionId, classifiedId)

    fun classifiedInfoUpdate(
        agentId: UUID,
        sessionId: UUID,
        classifiedId: UUID,
        category: Long = 1L,
        name: String,
        desc: String,
        parcelId: UUID = NULL_UUID,
        parentEstate: Long = 0L,
        snapshotId: UUID = NULL_UUID,
        posGlobalX: Double,
        posGlobalY: Double,
        posGlobalZ: Double,
        classifiedFlags: Int = 0,
        priceForListing: Int = 50,
    ): Outgoing = classifiedInfoUpdateImpl(agentId, sessionId, classifiedId, category, name, desc, parcelId, parentEstate, snapshotId, posGlobalX, posGlobalY, posGlobalZ, classifiedFlags, priceForListing)

    fun classifiedDelete(agentId: UUID, sessionId: UUID, classifiedId: UUID): Outgoing = classifiedDeleteImpl(agentId, sessionId, classifiedId)

    fun parcelDeedToGroup(agentId: UUID, sessionId: UUID, groupId: UUID, localId: Int): Outgoing = parcelDeedToGroupImpl(agentId, sessionId, groupId, localId)

    fun parcelBuy(
        agentId: UUID,
        sessionId: UUID,
        localId: Int,
        price: Int,
        area: Int,
        groupId: UUID = NULL_UUID,
        finalBuy: Boolean = true,
        isGroupOwned: Boolean = false,
        removeContribution: Boolean = false,
    ): Outgoing = parcelBuyImpl(agentId, sessionId, localId, price, area, groupId, finalBuy, isGroupOwned, removeContribution)

    fun parcelBuyPass(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = parcelBuyPassImpl(agentId, sessionId, localId)

    fun parcelReclaim(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = parcelReclaimImpl(agentId, sessionId, localId)

    /** Permanently abandon/release an owned parcel (`ParcelRelease`, Low 212). */
    fun parcelRelease(agentId: UUID, sessionId: UUID, localId: Int): Outgoing = parcelReleaseImpl(agentId, sessionId, localId)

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
    ): Outgoing = parcelPropertiesRequestImpl(agentId, sessionId, sequenceId, west, south, east, north, snapSelection)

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
    ): Outgoing = parcelDivideImpl(agentId, sessionId, west, south, east, north)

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
    ): Outgoing = parcelJoinImpl(agentId, sessionId, west, south, east, north)

    fun requestRegionInfo(agentId: UUID, sessionId: UUID): Outgoing = requestRegionInfoImpl(agentId, sessionId)

    fun estateCovenantRequest(agentId: UUID, sessionId: UUID): Outgoing = estateCovenantRequestImpl(agentId, sessionId)

    /** Request Top Scripts (`0`) or Top Colliders (`1`) report (`LandStatRequest`, Low 421). */
    fun landStatRequest(
        agentId: UUID,
        sessionId: UUID,
        reportType: LandStatReportType,
        requestFlags: Long = LandStatRequestFlags.NONE,
        filter: String = "",
        parcelLocalId: Int = 0,
    ): Outgoing = landStatRequestImpl(agentId, sessionId, reportType, requestFlags, filter, parcelLocalId)

    fun estateOwnerMessage(
        agentId: UUID,
        sessionId: UUID,
        method: String,
        params: List<String> = emptyList(),
        invoice: UUID = NULL_UUID,
        transactionId: UUID = UUID.randomUUID(),
    ): Outgoing = estateOwnerMessageImpl(agentId, sessionId, method, params, invoice, transactionId)

    /**
     * EjectUser (Low 167, NotTrusted, Unencoded, `message_template.msg` L3851-L3867).
     * `Flags = 0` ejects the resident from the parcel; `Flags = 1` ejects and bans them from the parcel.
     */
    fun ejectUser(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        banFromParcel: Boolean = false,
    ): Outgoing = ejectUserImpl(agentId, sessionId, targetId, banFromParcel)

    /**
     * FreezeUser (Low 168, NotTrusted, Unencoded, `message_template.msg` L3869-L3884).
     * `Flags = 0` freezes the resident on the parcel; `Flags = 1` unfreezes them.
     */
    fun freezeUser(
        agentId: UUID,
        sessionId: UUID,
        targetId: UUID,
        unfreeze: Boolean = false,
    ): Outgoing = freezeUserImpl(agentId, sessionId, targetId, unfreeze)

    // ---- Groups (Active Tag, Profile, Notices, Leave) ----

    fun activateGroup(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = activateGroupImpl(agentId, sessionId, groupId)

    fun groupProfileRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = groupProfileRequestImpl(agentId, sessionId, groupId)

    fun groupNoticesListRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = groupNoticesListRequestImpl(agentId, sessionId, groupId)

    fun groupNoticeRequest(agentId: UUID, sessionId: UUID, noticeId: UUID): Outgoing = groupNoticeRequestImpl(agentId, sessionId, noticeId)

    fun joinGroupRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = joinGroupRequestImpl(agentId, sessionId, groupId)

    fun leaveGroupRequest(agentId: UUID, sessionId: UUID, groupId: UUID): Outgoing = leaveGroupRequestImpl(agentId, sessionId, groupId)

    /** Update the resident's square-meter land tier contribution to [groupId] (`SetGroupContribution`, Low 369). */
    fun setGroupContribution(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        contribution: Int,
    ): Outgoing = setGroupContributionImpl(agentId, sessionId, groupId, contribution)

    /** Request weekly group L$ planning summary (`GroupAccountSummaryRequest`, Low 353). */
    fun groupAccountSummaryRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = groupAccountSummaryRequestImpl(agentId, sessionId, groupId, requestId, intervalDays, currentInterval)

    /** Request itemized group L$ accounting details (`GroupAccountDetailsRequest`, Low 355). */
    fun groupAccountDetailsRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = groupAccountDetailsRequestImpl(agentId, sessionId, groupId, requestId, intervalDays, currentInterval)

    /** Request group L$ sales and payout transactions (`GroupAccountTransactionsRequest`, Low 357). */
    fun groupAccountTransactionsRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
        intervalDays: Int = 7,
        currentInterval: Int = 0,
    ): Outgoing = groupAccountTransactionsRequestImpl(agentId, sessionId, groupId, requestId, intervalDays, currentInterval)

    /** Update whether the resident receives group notices and lists this group in their profile (`SetGroupAcceptNotices`, Low 370). */
    fun setGroupAcceptNotices(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        acceptNotices: Boolean,
        listInProfile: Boolean,
    ): Outgoing = setGroupAcceptNoticesImpl(agentId, sessionId, groupId, acceptNotices, listInProfile)

    /** Request the list of role titles available to this resident in [groupId] (`GroupTitlesRequest`, Low 375). */
    fun groupTitlesRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = groupTitlesRequestImpl(agentId, sessionId, groupId, requestId)

    /** Switch the resident's active role title within [groupId] (`GroupTitleUpdate`, Low 377). */
    fun groupTitleUpdate(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        titleRoleId: UUID,
    ): Outgoing = groupTitleUpdateImpl(agentId, sessionId, groupId, titleRoleId)

    /** Request the member roster of [groupId] (`GroupMembersRequest`, Low 366). */
    fun groupMembersRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = groupMembersRequestImpl(agentId, sessionId, groupId, requestId)

    /** Request the role definitions of [groupId] (`GroupRoleDataRequest`, Low 371). */
    fun groupRoleDataRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = groupRoleDataRequestImpl(agentId, sessionId, groupId, requestId)

    /** Invite one or more residents to [groupId] with assigned role IDs (`InviteGroupRequest`, Low 349). */
    fun inviteGroupRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        invites: List<Pair<UUID, UUID>>,
    ): Outgoing = inviteGroupRequestImpl(agentId, sessionId, groupId, invites)

    /** Eject one or more members from [groupId] (`EjectGroupMemberRequest`, Low 345). */
    fun ejectGroupMemberRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        ejecteeIds: List<UUID>,
    ): Outgoing = ejectGroupMemberRequestImpl(agentId, sessionId, groupId, ejecteeIds)

    /** Create a new group (`CreateGroupRequest`, Low 339). */
    fun createGroupRequest(
        agentId: UUID,
        sessionId: UUID,
        name: String,
        charter: String = "",
        showInList: Boolean = true,
        insigniaId: UUID = NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): Outgoing = createGroupRequestImpl(agentId, sessionId, name, charter, showInList, insigniaId, membershipFee, openEnrollment, allowPublish, maturePublish)

    /** Update group charter, insignia, fee, and enrollment flags (`UpdateGroupInfo`, Low 341). */
    fun updateGroupInfo(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        charter: String,
        showInList: Boolean,
        insigniaId: UUID = NULL_UUID,
        membershipFee: Int = 0,
        openEnrollment: Boolean = false,
        allowPublish: Boolean = true,
        maturePublish: Boolean = false,
    ): Outgoing = updateGroupInfoImpl(agentId, sessionId, groupId, charter, showInList, insigniaId, membershipFee, openEnrollment, allowPublish, maturePublish)

    /** Add or remove members from group roles (`GroupRoleChanges`, Low 342). */
    fun groupRoleChanges(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        changes: List<GroupRoleChange>,
    ): Outgoing = groupRoleChangesImpl(agentId, sessionId, groupId, changes)

    /** Request the role-to-member mappings of [groupId] (`GroupRoleMembersRequest`, Low 373). */
    fun groupRoleMembersRequest(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        requestId: UUID = UUID.randomUUID(),
    ): Outgoing = groupRoleMembersRequestImpl(agentId, sessionId, groupId, requestId)

    /** Create, update, or delete one or more roles in [groupId] (`GroupRoleUpdate`, Low 378). */
    fun groupRoleUpdate(
        agentId: UUID,
        sessionId: UUID,
        groupId: UUID,
        actions: List<GroupRoleUpdateAction>,
    ): Outgoing = groupRoleUpdateImpl(agentId, sessionId, groupId, actions)

    fun logoutRequest(agentId: UUID, sessionId: UUID) = Outgoing(Msg.LogoutRequest, agentData(agentId, sessionId).toByteArray(), true)

    /** Notifies the simulator that this UDP circuit is closing (`CloseCircuit`, Fixed 0xFFFFFFFD, Unencoded). */
    fun closeCircuit() = Outgoing(Msg.CloseCircuit, ByteArray(0), reliable = false)

    /** Pause simulator world/object updates while backgrounded (`AgentPause`, Low 78). */
    fun agentPause(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentPause, agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    /** Resume simulator world/object updates when returning to foreground (`AgentResume`, Low 79). */
    fun agentResume(agentId: UUID, sessionId: UUID, serialNum: Int) = Outgoing(Msg.AgentResume, agentData(agentId, sessionId).u32(serialNum.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun startPingCheck(pingId: Int, oldestUnacked: Int = 0) = Outgoing(Msg.StartPingCheck, WireWriter().u8(pingId and 0xFF).u32(oldestUnacked.toLong() and 0xFFFFFFFFL).toByteArray(), false)

    fun completePingCheck(pingId: Int) = Outgoing(Msg.CompletePingCheck, WireWriter().u8(pingId).toByteArray(), false)

    fun packetAck(sequences: List<Int>): Outgoing = packetAckImpl(sequences)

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
    ): Outgoing = bulkUpdateInventoryImpl(agentId, transactionId, folders, items, callbackIds)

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
    ): List<Outgoing> = bulkUpdateInventoryChunksImpl(agentId, transactionId, folders, items, maxDatagramBytes)

    /** Decode a received message. Returns null for a start-ping/ack that the circuit handles itself. */
    fun parse(id: Int, body: ByteArray): Incoming = try {
        parseOrThrow(id, body)
    } catch (e: IllegalArgumentException) {
        Incoming.Unhandled(id)
    }

    fun parseGotoUrlPayload(message: String, binaryBucket: ByteArray): Pair<String, String> = parseGotoUrlPayloadImpl(message, binaryBucket)

    /** Encodes a `SimStats` (Low 140) UDP packet for simulator telemetry or tests. */
    fun simStats(
        regionX: Long = 0L,
        regionY: Long = 0L,
        regionFlags: Long = 0L,
        objectCapacity: Long = 15_000L,
        stats: Map<Int, Float>,
    ): Outgoing = simStatsImpl(regionX, regionY, regionFlags, objectCapacity, stats)

    /**
     * Decodes the payload of an incoming `EstateOwnerMessage` (Low 260) reply into a typed
     * [EstateOwnerReply] for `estateupdateinfo`, `setaccess`, `setmanagers`, `setallowedgroups`,
     * and `setbanned`.
     */
    fun decodeEstateOwnerReply(method: String, params: List<String>): EstateOwnerReply = decodeEstateOwnerReplyPayload(method, params)
}
