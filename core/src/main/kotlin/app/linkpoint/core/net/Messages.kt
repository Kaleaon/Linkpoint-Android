package app.linkpoint.core.net

import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** A message ready to be sent on a circuit. */
class Outgoing(val id: Int, val body: ByteArray, val reliable: Boolean)

/** Messages the viewer receives, decoded. Anything not listed arrives as [Unhandled]. */
sealed class Incoming {
    data class ChatFromSimulator(
        val fromName: String, val sourceId: UUID, val ownerId: UUID, val sourceType: Int,
        val chatType: Int, val audible: Int, val position: FloatArray, val message: String,
    ) : Incoming()

    data class InstantMessage(
        val fromGroup: Boolean, val fromAgentId: UUID, val toAgentId: UUID, val regionId: UUID,
        val position: FloatArray, val offline: Int, val dialog: Int, val sessionId: UUID,
        val timestamp: Long, val fromName: String, val message: String, val binaryBucket: ByteArray,
    ) : Incoming()

    data class RegionHandshake(
        val regionName: String, val simAccess: Int, val regionFlags: Long, val waterHeight: Float, val regionId: UUID?,
        /** The four terrain detail texture ids, lowest layer first, or empty if the block was short. */
        val terrainDetail: List<UUID> = emptyList(),
        /** Terrain start heights and height ranges at the SW, SE, NW, NE corners (message order 00, 01, 10, 11). */
        val terrainStartHeights: FloatArray? = null, val terrainHeightRanges: FloatArray? = null,
    ) : Incoming()
    data class TerrainLayer(val type: Int, val data: ByteArray) : Incoming()
    data class AvatarProperties(
        val avatarId: UUID, val imageId: UUID, val partnerId: UUID, val aboutText: String, val bornOn: String,
        val profileUrl: String, val flags: Long,
    ) : Incoming()
    data class AgentMovementComplete(val position: FloatArray, val lookAt: FloatArray, val regionHandle: Long) : Incoming()
    data class OnlineStatus(val ids: List<UUID>, val online: Boolean) : Incoming()
    data class UuidNames(val names: List<Triple<UUID, String, String>>) : Incoming()
    data class CoarseLocations(val locations: List<IntArray>, val youIndex: Int, val ids: List<UUID>) : Incoming()
    data class MoneyBalance(val balance: Int, val success: Boolean, val description: String) : Incoming()
    data class TeleportStart(val flags: Long) : Incoming()
    data class TeleportProgress(val flags: Long, val message: String) : Incoming()
    data class TeleportFailed(val reason: String) : Incoming()
    data class TeleportLocal(val position: FloatArray, val lookAt: FloatArray, val flags: Long) : Incoming()
    data class CrossedRegion(val ip: String, val port: Int, val regionHandle: Long, val seedCap: String, val position: FloatArray, val lookAt: FloatArray) : Incoming()
    /** A one-shot sound played at a place (llTriggerSound, collision sounds, UI sounds from the simulator). */
    data class SoundTrigger(val soundId: UUID, val ownerId: UUID, val objectId: UUID, val parentId: UUID, val regionHandle: Long, val position: FloatArray, val gain: Float) : Incoming()
    /** A sound attached to an object (llPlaySound / llLoopSound); [flags] are the [app.linkpoint.core.scene.SoundFlags] bits. */
    data class AttachedSound(val soundId: UUID, val objectId: UUID, val ownerId: UUID, val gain: Float, val flags: Int) : Incoming()
    data class AttachedSoundGainChange(val objectId: UUID, val gain: Float) : Incoming()
    /** (objectId, ownerId, soundId) triples the simulator suggests fetching before they are needed. */
    data class PreloadSound(val entries: List<Triple<UUID, UUID, UUID>>) : Incoming()
    data class ParcelMediaUpdate(
        val url: String, val mediaId: UUID, val autoScale: Boolean,
        val type: String, val description: String, val width: Int, val height: Int, val loop: Boolean,
    ) : Incoming()
    data class ParcelMediaCommand(val flags: Long, val command: Long, val time: Float) : Incoming()
    /**
     * A ScriptDialog (Low 430): an object's llDialog / llTextBox prompt. The owner's name
     * travels as separate first/last fields; [buttons] are the labels in wire order, and a
     * label equal to the text-box marker turns the dialog into a text box (see the model).
     * [ownerId] comes from the OwnerData block newer simulators append; null when absent.
     */
    data class ScriptDialog(
        val objectId: UUID, val ownerFirstName: String, val ownerLastName: String,
        val objectName: String, val message: String, val channel: Int, val imageId: UUID,
        val buttons: List<String>, val ownerId: UUID? = null,
    ) : Incoming()
    /**
     * SimulatorViewerTimeMessage (Low 150): the simulator's space-time counter plus the sun's
     * direction, phase and angular velocity. The official viewer (design §6) keeps only
     * UsecSinceStart — SunPhase (radians, 0 = 06:00 sunrise) and SunDirection are decoded and
     * explicitly ignored; the EEP day cycle comes from wall-clock + day offset instead.
     */
    data class SimulatorViewerTime(
        val usecSinceStart: Long, val secPerDay: Long, val secPerYear: Long,
        val sunDirection: FloatArray, val sunPhase: Float, val sunAngVelocity: FloatArray,
    ) : Incoming()
    data class MapBlocks(val blocks: List<MapBlockInfo>) : Incoming()
    data class KickUser(val reason: String) : Incoming()
    data object LogoutReply : Incoming()
    /**
     * A GenericStreamingMessage (High 31): an experimental streaming method plus its
     * payload. The only method the viewer handles is 0x4175 (GLTF material override,
     * LLSD Notation); anything else gets a once-only warning at the dispatch site.
     */
    data class GenericStreaming(val method: Int, val data: ByteArray) : Incoming()
    data class Unhandled(val id: Int) : Incoming()
}

data class MapBlockInfo(val x: Int, val y: Int, val name: String, val access: Int, val regionFlags: Long, val waterHeight: Int, val agents: Int, val mapImageId: UUID)

object Messages {
    private val NULL_UUID = UUID(0, 0)

    private fun agentData(agentId: UUID, sessionId: UUID) = WireWriter().uuid(agentId).uuid(sessionId)

    fun useCircuitCode(code: Int, sessionId: UUID, agentId: UUID) =
        Outgoing(Msg.UseCircuitCode, WireWriter().u32(code.toLong() and 0xFFFFFFFFL).uuid(sessionId).uuid(agentId).toByteArray(), true)

    fun completeAgentMovement(agentId: UUID, sessionId: UUID, code: Int) =
        Outgoing(Msg.CompleteAgentMovement, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).toByteArray(), true)

    fun regionHandshakeReply(agentId: UUID, sessionId: UUID) =
        Outgoing(Msg.RegionHandshakeReply, agentData(agentId, sessionId).u32(0).toByteArray(), true)

    /** Bandwidth in bits/s for resend, land, wind, cloud, task, texture and asset. */
    fun agentThrottle(agentId: UUID, sessionId: UUID, code: Int, bps: List<Float> = DEFAULT_THROTTLE): Outgoing {
        val t = WireWriter().apply { bps.forEach { f32(it) } }.toByteArray()
        return Outgoing(Msg.AgentThrottle, agentData(agentId, sessionId).u32(code.toLong() and 0xFFFFFFFFL).u32(0).bin1(t).toByteArray(), true)
    }

    /** Wrap an angle to [-pi, pi] so the quaternion's implied w (cos of half the angle) is never negative. */
    fun wrapAngle(a: Float): Float {
        val twoPi = (2.0 * Math.PI).toFloat()
        var x = a % twoPi
        if (x > Math.PI) x -= twoPi else if (x < -Math.PI) x += twoPi
        return x
    }

    val DEFAULT_THROTTLE = listOf(150_000f, 170_000f, 34_000f, 34_000f, 446_000f, 446_000f, 220_000f)

    /** An idle AgentUpdate: standing still, camera at the origin looking along +X. Keeps the agent alive in the region. */
    fun agentUpdate(agentId: UUID, sessionId: UUID, cameraX: Float = 0f, cameraY: Float = 0f, cameraZ: Float = 0f, farMeters: Float = 128f, controlFlags: Long = 0, bodyYaw: Float = 0f): Outgoing {
        val w = agentData(agentId, sessionId)
            .quat(0f, 0f, kotlin.math.sin(wrapAngle(bodyYaw) / 2f)) // body rotation about Z; w is implied and positive in [-pi, pi]
            .quat(0f, 0f, 0f)                    // head rotation
            .u8(0)                                // state
            .vec3(cameraX, cameraY, cameraZ)      // camera centre: the simulator sends objects near here
            .vec3(1f, 0f, 0f).vec3(0f, 1f, 0f).vec3(0f, 0f, 1f)
            .f32(farMeters).u32(controlFlags).u8(0)
        return Outgoing(Msg.AgentUpdate, w.toByteArray(), false)
    }

    /** chatType: 0 whisper, 1 normal, 2 shout. */
    fun chatFromViewer(agentId: UUID, sessionId: UUID, text: String, chatType: Int, channel: Int) =
        Outgoing(Msg.ChatFromViewer, agentData(agentId, sessionId).str2(text).u8(chatType).s32(channel).toByteArray(), true)

    /**
     * Answer a script dialog (message_template.msg: ScriptDialogReply, Low 431, Zerocoded).
     * The simulator delivers [buttonLabel] to the script as a listen event on [channel] from
     * the answering resident, with [buttonIndex] identifying the button; for a text box the
     * label is the typed text and the index is the marker button's. The label travels in a
     * Variable 1 field, so with its NUL terminator it must fit 255 bytes (see WireWriter.str1).
     */
    fun scriptDialogReply(agentId: UUID, sessionId: UUID, objectId: UUID, channel: Int, buttonIndex: Int, buttonLabel: String) =
        Outgoing(
            Msg.ScriptDialogReply,
            agentData(agentId, sessionId).uuid(objectId).s32(channel).s32(buttonIndex).str1(buttonLabel).toByteArray(),
            true,
        )

    /**
     * Touch an object face (message_template.msg: ObjectGrab, Low 117). This is
     * how HUD buttons are pressed: the simulator fires the object's touch event
     * with the [SurfaceInfo] the picker computed — [position] in the coordinate
     * frame the object's scripts expect (for HUDs, [HudLayout.touchPosition]),
     * [uv] the raw surface coordinates and [st] the texture coordinates after
     * the face's TE transform. A tap is a grab followed by [objectDeGrab], the
     * pair Lumiya's TouchObjectFace sends.
     */
    fun objectGrab(agentId: UUID, sessionId: UUID, localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3) =
        Outgoing(
            Msg.ObjectGrab,
            agentData(agentId, sessionId)
                .u32(localId).vec3(0f, 0f, 0f) // ObjectLocalID, GrabOffset (zero for a touch)
                .u8(1) // one SurfaceInfo block
                .s32(faceIndex).vec3(position.x, position.y, position.z)
                .vec3(uv.x, uv.y, uv.z).vec3(st.x, st.y, st.z)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f) // Normal, Binormal (unused by touch handlers)
                .toByteArray(),
            true,
        )

    /** Release a touched object face (message_template.msg: ObjectDeGrab, Low 119). Same SurfaceInfo as the grab. */
    fun objectDeGrab(agentId: UUID, sessionId: UUID, localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3) =
        Outgoing(
            Msg.ObjectDeGrab,
            agentData(agentId, sessionId)
                .u32(localId)
                .u8(1)
                .s32(faceIndex).vec3(position.x, position.y, position.z)
                .vec3(uv.x, uv.y, uv.z).vec3(st.x, st.y, st.z)
                .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                .toByteArray(),
            true,
        )

    fun instantMessage(agentId: UUID, sessionId: UUID, fromName: String, toId: UUID, text: String, dialog: Int = 0, sessionIdForIm: UUID = imSessionId(agentId, toId)) =
        Outgoing(
            Msg.ImprovedInstantMessage,
            agentData(agentId, sessionId)
                .bool(false).uuid(toId).u32(0).uuid(NULL_UUID).vec3(0f, 0f, 0f)
                .u8(0).u8(dialog).uuid(sessionIdForIm).u32(0).str1(fromName).str2(text).bin2(ByteArray(0))
                .u32(0) // EstateBlock
                .toByteArray(),
            true,
        )

    /** The id of a one-to-one IM session: the two agent ids combined with XOR. */
    fun imSessionId(a: UUID, b: UUID) = UUID(a.mostSignificantBits xor b.mostSignificantBits, a.leastSignificantBits xor b.leastSignificantBits)

    /** Ask for objects the simulator announced by id only (cache miss type 0 = full update). */
    fun requestMultipleObjects(agentId: UUID, sessionId: UUID, localIds: List<Long>): Outgoing {
        require(localIds.size in 1..255)
        val w = agentData(agentId, sessionId).u8(localIds.size)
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
        material: Int = 3,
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
        rayStartX: Float = 0f, rayStartY: Float = 0f, rayStartZ: Float = 0f,
        rayEndX: Float = 0f, rayEndY: Float = 0f, rayEndZ: Float = 0f,
        rayTargetId: UUID = UUID(0, 0),
        rayEndIsIntersection: Boolean = false,
        scaleX: Float = 0.5f, scaleY: Float = 0.5f, scaleZ: Float = 0.5f,
        rotX: Float = 0f, rotY: Float = 0f, rotZ: Float = 0f,
        state: Int = 0,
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
        val w = agentData(agentId, sessionId)
            .u8(1).u32(localId).u16(paramType).bool(paramInUse).u32(paramData.size.toLong()).bin1(paramData)
        return Outgoing(Msg.ObjectExtraParams, w.toByteArray(), true)
    }

    /** Delete objects by local id (message_template.msg: ObjectDelete, Low 89, Zerocoded). */
    fun objectDelete(agentId: UUID, sessionId: UUID, localIds: List<Long>, force: Boolean = false): Outgoing {
        require(localIds.size in 1..255)
        val w = agentData(agentId, sessionId).bool(force).u8(localIds.size)
        localIds.forEach { w.u32(it) }
        return Outgoing(Msg.ObjectDelete, w.toByteArray(), true)
    }

    fun avatarPropertiesRequest(agentId: UUID, sessionId: UUID, avatarId: UUID) =
        Outgoing(Msg.AvatarPropertiesRequest, agentData(agentId, sessionId).uuid(avatarId).toByteArray(), true)

    /** Offer a teleport to [targetId]: the simulator turns it into a lure instant message for them. */
    fun startLure(agentId: UUID, sessionId: UUID, targetId: UUID, message: String) =
        Outgoing(Msg.StartLure, agentData(agentId, sessionId).u8(0).str1(message.take(254)).u8(1).uuid(targetId).toByteArray(), true)

    fun teleportLureRequest(agentId: UUID, sessionId: UUID, lureId: UUID, flags: Long = 0) =
        Outgoing(Msg.TeleportLureRequest, agentData(agentId, sessionId).uuid(lureId).u32(flags).toByteArray(), true)

    fun acceptFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID, callingCardFolder: UUID) =
        Outgoing(Msg.AcceptFriendship, agentData(agentId, sessionId).uuid(transactionId).u8(1).uuid(callingCardFolder).toByteArray(), true)

    fun declineFriendship(agentId: UUID, sessionId: UUID, transactionId: UUID) =
        Outgoing(Msg.DeclineFriendship, agentData(agentId, sessionId).uuid(transactionId).toByteArray(), true)

    fun uuidNameRequest(ids: List<UUID>): Outgoing {
        require(ids.size in 1..255) { "1..255 ids per request" }
        val w = WireWriter().u8(ids.size)
        ids.forEach { w.uuid(it) }
        return Outgoing(Msg.UUIDNameRequest, w.toByteArray(), true)
    }

    fun moneyBalanceRequest(agentId: UUID, sessionId: UUID) =
        Outgoing(Msg.MoneyBalanceRequest, agentData(agentId, sessionId).uuid(NULL_UUID).toByteArray(), true)

    fun mapNameRequest(agentId: UUID, sessionId: UUID, name: String) =
        Outgoing(Msg.MapNameRequest, agentData(agentId, sessionId).u32(0).u32(0).bool(false).str1(name).toByteArray(), true)

    fun teleportLocationRequest(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) =
        Outgoing(
            Msg.TeleportLocationRequest,
            agentData(agentId, sessionId).u64(regionHandle).vec3(x, y, z).vec3(0f, 1f, 0f).toByteArray(),
            true,
        )

    /** Teleport to the home location (a null landmark means "home"). */
    fun teleportHome(agentId: UUID, sessionId: UUID) =
        Outgoing(Msg.TeleportLandmarkRequest, agentData(agentId, sessionId).uuid(NULL_UUID).toByteArray(), true)

    fun logoutRequest(agentId: UUID, sessionId: UUID) =
        Outgoing(Msg.LogoutRequest, agentData(agentId, sessionId).toByteArray(), true)

    fun completePingCheck(pingId: Int) = Outgoing(Msg.CompletePingCheck, WireWriter().u8(pingId).toByteArray(), false)

    fun packetAck(sequences: List<Int>): Outgoing {
        require(sequences.size in 1..255)
        val w = WireWriter().u8(sequences.size)
        sequences.forEach { w.u32(it.toLong() and 0xFFFFFFFFL) }
        return Outgoing(Msg.PacketAck, w.toByteArray(), false)
    }

    /** Decode a received message. Returns null for a start-ping/ack that the circuit handles itself. */
    fun parse(id: Int, body: ByteArray): Incoming = try {
        parseOrThrow(id, body)
    } catch (e: IllegalArgumentException) {
        Incoming.Unhandled(id)
    }

    private fun parseOrThrow(id: Int, body: ByteArray): Incoming {
        val r = WireReader(body)
        return when (id) {
            Msg.ChatFromSimulator -> Incoming.ChatFromSimulator(
                r.str1(), r.uuid(), r.uuid(), r.u8(), r.u8(), r.u8(), r.vec3(), r.str2(),
            )
            Msg.ImprovedInstantMessage -> {
                val sender = r.uuid(); r.uuid() // AgentData: the sender's agent id, then session id
                Incoming.InstantMessage(
                    fromGroup = r.bool(), toAgentId = r.uuid(), regionId = r.run { u32(); uuid() },
                    position = r.vec3(), offline = r.u8(), dialog = r.u8(), sessionId = r.uuid(),
                    timestamp = r.u32(), fromName = r.str1(), message = r.str2(), binaryBucket = r.bin2(),
                    fromAgentId = sender,
                )
            }
            Msg.RegionHandshake -> {
                val flags = r.u32(); val access = r.u8(); val name = r.str1()
                r.uuid(); r.bool()
                val water = r.f32()
                // The terrain block is optional for our purposes: a short message still names the region.
                try {
                    r.f32(); r.uuid()                       // billable factor, cache id
                    repeat(4) { r.uuid() }                  // terrain base textures (unused)
                    val detail = List(4) { r.uuid() }
                    val starts = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
                    val ranges = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
                    Incoming.RegionHandshake(name, access, flags, water, null, detail, starts, ranges)
                } catch (_: IllegalArgumentException) {
                    Incoming.RegionHandshake(name, access, flags, water, null)
                }
            }
            Msg.AgentMovementComplete -> {
                r.uuid(); r.uuid()
                Incoming.AgentMovementComplete(r.vec3(), r.vec3(), r.u64())
            }
            Msg.OnlineNotification, Msg.OfflineNotification -> {
                val n = r.u8()
                Incoming.OnlineStatus(List(n) { r.uuid() }, id == Msg.OnlineNotification)
            }
            Msg.UUIDNameReply -> {
                val n = r.u8()
                Incoming.UuidNames(List(n) { Triple(r.uuid(), r.str1(), r.str1()) })
            }
            Msg.CoarseLocationUpdate -> {
                val n = r.u8()
                val locs = List(n) { intArrayOf(r.u8(), r.u8(), r.u8()) }
                val you = r.s16(); r.s16()
                val count = r.u8()
                Incoming.CoarseLocations(locs, you, List(count) { r.uuid() })
            }
            Msg.MoneyBalanceReply -> {
                r.uuid(); r.uuid()
                val ok = r.bool(); val bal = r.s32(); r.s32(); r.s32()
                Incoming.MoneyBalance(bal, ok, r.str1())
            }
            Msg.TeleportStart -> Incoming.TeleportStart(r.u32())
            Msg.TeleportProgress -> { r.uuid(); Incoming.TeleportProgress(r.u32(), r.str1()) }
            Msg.TeleportFailed -> { r.uuid(); Incoming.TeleportFailed(r.str1()) }
            Msg.TeleportLocal -> { r.uuid(); r.u32(); Incoming.TeleportLocal(r.vec3(), r.vec3(), r.u32()) }
            Msg.CrossedRegion -> {
                r.uuid(); r.uuid()
                val ip = r.ipv4(); val port = r.port(); val handle = r.u64(); val seed = r.str2()
                val pos = r.vec3(); val lookAt = r.vec3()
                Incoming.CrossedRegion(ip, port, handle, seed, pos, lookAt)
            }
            Msg.SoundTrigger -> Incoming.SoundTrigger(r.uuid(), r.uuid(), r.uuid(), r.uuid(), r.u64(), r.vec3(), r.f32())
            Msg.AttachedSound -> Incoming.AttachedSound(r.uuid(), r.uuid(), r.uuid(), r.f32(), r.u8())
            Msg.AttachedSoundGainChange -> Incoming.AttachedSoundGainChange(r.uuid(), r.f32())
            Msg.PreloadSound -> Incoming.PreloadSound(List(r.u8()) { Triple(r.uuid(), r.uuid(), r.uuid()) })
            Msg.ParcelMediaUpdate -> {
                val url = r.str1(); val id = r.uuid(); val auto = r.u8() != 0
                // The extended block is missing from older simulators.
                if (r.remaining >= 2) Incoming.ParcelMediaUpdate(url, id, auto, r.str1(), r.str1(), r.s32(), r.s32(), r.u8() != 0)
                else Incoming.ParcelMediaUpdate(url, id, auto, "", "", 0, 0, false)
            }
            Msg.ParcelMediaCommandMessage -> Incoming.ParcelMediaCommand(r.u32(), r.u32(), r.f32())
            Msg.ScriptDialog -> {
                // Data block, then the variable Buttons block (one Variable 1 label each).
                val objectId = r.uuid()
                val first = r.str1(); val last = r.str1()
                val objectName = r.str1(); val message = r.str2()
                val channel = r.s32(); val imageId = r.uuid()
                val buttons = List(r.u8()) { r.str1() }
                // Newer templates append an OwnerData block (one owner id per entry, in
                // practice one). Older simulators end after the buttons; both are accepted.
                val ownerId = if (r.remaining > 0) {
                    val n = r.u8()
                    if (n > 0) r.uuid().also { repeat(n - 1) { r.uuid() } } else null
                } else null
                Incoming.ScriptDialog(objectId, first, last, objectName, message, channel, imageId, buttons, ownerId)
            }
            Msg.SimulatorViewerTime -> Incoming.SimulatorViewerTime(
                // Single TimeInfo block, no AgentData (message_template.msg:3440-3453).
                r.u64(), r.u32(), r.u32(), r.vec3(), r.f32(), r.vec3(),
            )
            Msg.MapBlockReply -> {
                r.uuid(); r.u32()
                val n = r.u8()
                Incoming.MapBlocks(List(n) {
                    MapBlockInfo(r.u16(), r.u16(), r.str1(), r.u8(), r.u32(), r.u8(), r.u8(), r.uuid())
                })
            }
            Msg.KickUser -> { r.bytes(6); r.uuid(); r.uuid(); Incoming.KickUser(r.str2()) }
            Msg.AvatarPropertiesReply -> {
                r.uuid(); val avatar = r.uuid()
                val image = r.uuid(); r.uuid(); val partner = r.uuid()
                val about = r.str2(); r.str1(); val born = r.str1(); val url = r.str1(); r.bin1()
                Incoming.AvatarProperties(avatar, image, partner, about, born, url, r.u32())
            }
            Msg.LayerData -> { val t = r.u8(); Incoming.TerrainLayer(t, r.bin2()) }
            Msg.GenericStreamingMessage -> Incoming.GenericStreaming(r.u16(), r.bin2())
            Msg.LogoutReply -> Incoming.LogoutReply
            else -> Incoming.Unhandled(id)
        }
    }
}
