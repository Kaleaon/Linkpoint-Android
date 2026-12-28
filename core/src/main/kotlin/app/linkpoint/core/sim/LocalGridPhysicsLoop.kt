package app.linkpoint.core.sim

import app.linkpoint.core.model.SimStatId
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.TerrainDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

internal fun toLocalGridPrimCollider(
    prim: LocalScenePrim,
    byLocalId: Map<Long, LocalScenePrim>,
): LocalSimPhysics.PrimCollider {
    var pos = Vec3(prim.x, prim.y, prim.z)
    var rot = prim.rotation.normalized()
    var cur = prim
    var depth = 0
    while (cur.parentId != 0L && depth < 8) {
        val parent = byLocalId[cur.parentId] ?: break
        val parentRot = parent.rotation.normalized()
        pos = Vec3(parent.x, parent.y, parent.z) + parentRot.rotate(pos)
        rot = (parentRot * rot).normalized()
        cur = parent
        depth++
    }
    return LocalSimPhysics.PrimCollider(prim.localId, pos.x, pos.y, pos.z, prim.sx, prim.sy, prim.sz, rot)
}

internal fun localGridAnimationsFor(state: LocalSimPhysics.AvatarPhysicsState): List<UUID> {
    if (state.seatedOnLocalId != 0L) return listOf(AvatarAnimations.PRIM_SIT_ID)
    if (state.sittingOnGround) return listOf(AvatarAnimations.SIT_GROUND_IDS.first())
    val horizSpeed = hypot(state.vx, state.vy)
    return when {
        state.flying -> when {
            horizSpeed > 0.1f -> listOf(AvatarAnimations.FLY_ID)
            state.vz > 0.1f -> listOf(AvatarAnimations.HOVER_UP_ID)
            state.vz < -0.1f -> listOf(AvatarAnimations.HOVER_DOWN_ID)
            else -> listOf(AvatarAnimations.HOVER_ID)
        }

        !state.grounded -> if (state.vz > 0f) {
            listOf(AvatarAnimations.JUMP_ID)
        } else {
            listOf(AvatarAnimations.FALL_ID)
        }

        state.crouching -> if (horizSpeed > 0.1f) {
            listOf(AvatarAnimations.CROUCH_WALK_ID)
        } else {
            listOf(AvatarAnimations.CROUCH_ID)
        }

        horizSpeed > 3.6f -> listOf(AvatarAnimations.RUN_ID)

        horizSpeed > 0.1f -> listOf(AvatarAnimations.WALK_ID)

        else -> listOf(AvatarAnimations.STAND_ID)
    }
}

internal fun defaultLocalGridSpawnState() = LocalSimPhysics.AvatarPhysicsState(
    x = LocalGridServer.SPAWN_X,
    y = LocalGridServer.SPAWN_Y,
    z = LocalGridServer.SPAWN_Z,
    supportHeight = LocalGridServer.TERRAIN_HEIGHT,
)

internal class LocalGridPhysicsLoop(
    private val isRunning: () -> Boolean,
    private val clock: () -> Long,
    private val peerByAgent: ConcurrentHashMap<UUID, LocalGridPeer>,
    private val sceneObjects: () -> List<LocalScenePrim>,
    private val sceneColliders: () -> List<LocalSimPhysics.PrimCollider>,
    private val sendPacket: (LocalGridPeer, Outgoing) -> Unit,
    private val primitiveUpdate: (LocalScenePrim) -> Outgoing,
) {
    private val physicsLock = Any()
    private var physicsScheduler: ScheduledExecutorService? = null
    private var physicsTask: ScheduledFuture<*>? = null

    @Volatile private var lastSimStatsSentAtMs: Long = 0L

    val isPhysicsLoopActive: Boolean
        get() = synchronized(physicsLock) {
            physicsTask?.let { !it.isCancelled && !it.isDone } == true
        }

    fun startScheduler(): ScheduledExecutorService {
        val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "linkpoint-local-grid-physics").apply { isDaemon = true }
        }
        synchronized(physicsLock) {
            physicsScheduler = scheduler
            physicsTask = null
        }
        return scheduler
    }

    fun stopAndDrain(): ScheduledExecutorService? = synchronized(physicsLock) {
        val _ = physicsTask?.cancel(false)
        physicsTask = null
        val scheduler = physicsScheduler
        physicsScheduler = null
        val _ = scheduler?.shutdownNow()
        scheduler
    }

    fun latchAgentUpdate(peer: LocalGridPeer, body: ByteArray) {
        val r = WireReader(body)
        r.uuid()
        r.uuid()
        val bodyRot = r.vec3()
        r.bytes(12) // head rotation
        r.u8()
        r.vec3()
        r.vec3()
        r.vec3()
        r.vec3()
        r.f32()
        val controls = r.u32()
        val qx = bodyRot[0]
        val qy = bodyRot[1]
        val qz = bodyRot[2]
        val qw = sqrt((1f - qx * qx - qy * qy - qz * qz).coerceAtLeast(0f))
        val packetYaw = Messages.wrapAngle(2f * atan2(qz, qw))
        val turning = (controls and (AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT or AgentControl.YAW_POS or AgentControl.YAW_NEG)) != 0L

        synchronized(peer) {
            val yawResult = peer.yawTracker.latchPacketYaw(packetYaw, peer.physics)
            peer.physics = yawResult.physics
            val clientDrivenYaw = when {
                !turning -> false
                yawResult.packetYawChanged && !peer.physics.isSeated -> true
                else -> peer.input.clientDrivenYaw
            }
            // Preserve one-shot SIT_ON_GROUND / STAND_UP bits until the next physics tick consumes them.
            val pendingOneShots = peer.input.controlFlags and (AgentControl.STAND_UP or AgentControl.SIT_ON_GROUND)
            peer.input = peer.input.copy(
                controlFlags = controls or pendingOneShots,
                clientDrivenYaw = clientDrivenYaw,
            )
        }
    }

    fun updatePhysicsSchedule() {
        synchronized(physicsLock) {
            val scheduler = physicsScheduler
            if (!isRunning() || scheduler == null || scheduler.isShutdown) {
                val _ = physicsTask?.cancel(false)
                physicsTask = null
                return
            }
            if (peerByAgent.isEmpty()) {
                val _ = physicsTask?.cancel(false)
                physicsTask = null
            } else if (physicsTask == null || physicsTask?.isCancelled == true || physicsTask?.isDone == true) {
                physicsTask = try {
                    scheduler.scheduleAtFixedRate(
                        ::tickPhysics,
                        LocalSimPhysics.TICK_INTERVAL_MS,
                        LocalSimPhysics.TICK_INTERVAL_MS,
                        TimeUnit.MILLISECONDS,
                    )
                } catch (_: RejectedExecutionException) {
                    null
                }
            }
        }
    }

    fun tickPhysics() {
        if (!isRunning()) return
        val peers = peerByAgent.values.toList()
        if (peers.isEmpty()) {
            updatePhysicsSchedule()
            return
        }
        val colliders = sceneColliders()
        for (peer in peers) {
            var broadcastState: LocalSimPhysics.AvatarPhysicsState? = null
            var animsChangedTo: List<UUID>? = null
            synchronized(peer) {
                val prev = peer.physics
                val dirty = peer.yawTracker.consumeDirty()
                val stepped = LocalSimPhysics.step(
                    state = prev,
                    input = peer.input,
                    colliders = colliders,
                    terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
                    dt = LocalSimPhysics.FIXED_DT,
                )
                val next = peer.yawTracker.reconcileSeatingTransition(prev, stepped)
                // Consume one-shot control flags after the tick processes them.
                val oneShotMask = AgentControl.STAND_UP or AgentControl.SIT_ON_GROUND
                if ((peer.input.controlFlags and oneShotMask) != 0L) {
                    peer.input = peer.input.copy(controlFlags = peer.input.controlFlags and oneShotMask.inv())
                    if (next.seatedOnLocalId == 0L) {
                        peer.pendingSitTargetId = null
                    }
                }
                peer.physics = next
                val prevAnims = localGridAnimationsFor(prev)
                val nextAnims = localGridAnimationsFor(next)
                if (nextAnims != prevAnims) {
                    animsChangedTo = nextAnims
                }
                val moving = next.vx != 0f || next.vy != 0f || next.vz != 0f || next.angularVelZ != 0f
                if (next != prev || moving || dirty) {
                    broadcastState = next
                }
            }
            val snapshot = broadcastState
            if (snapshot != null) {
                val update = avatarUpdate(peer, snapshot)
                for (recipient in peers) {
                    sendPacket(recipient, update)
                }
            }
            val anims = animsChangedTo
            if (anims != null) {
                val animUpdate = avatarAnimation(peer.account.id, anims)
                for (recipient in peers) {
                    sendPacket(recipient, animUpdate)
                }
            }
        }
        val now = clock()
        if (peers.isNotEmpty() && now - lastSimStatsSentAtMs >= SimStatId.MIN_TELEMETRY_INTERVAL_MS) {
            lastSimStatsSentAtMs = now
            val statsMsg = Messages.simStats(
                regionX = LocalGridServer.REGION_X.toLong(),
                regionY = LocalGridServer.REGION_Y.toLong(),
                objectCapacity = 15_000L,
                stats = mapOf(
                    SimStatId.TIME_DILATION to 1.0f,
                    SimStatId.SIM_FPS to 45.0f,
                    SimStatId.PHYSICS_FPS to (1f / LocalSimPhysics.FIXED_DT),
                    SimStatId.AGENTS to peers.size.toFloat(),
                    SimStatId.ACTIVE_SCRIPTS to 0f,
                ),
            )
            for (recipient in peers) {
                sendPacket(recipient, statsMsg)
            }
        }
    }

    fun sendInitialRegion(peer: LocalGridPeer, spawn: LocalSimPhysics.AvatarPhysicsState) {
        sendPacket(
            peer,
            Outgoing(
                Msg.AgentMovementComplete,
                WireWriter().uuid(peer.account.id).uuid(peer.session)
                    .vec3(spawn.x, spawn.y, spawn.z).vec3(1f, 0f, 0f)
                    .u64(LocalGridServer.LOCAL_REGION_HANDLE)
                    .u32(0).u16(0).toByteArray(),
                true,
            ),
        )
        val handshake = WireWriter().u32(0).u8(13).str1(LocalGridServer.REGION_NAME).uuid(REGION_ID).bool(false)
            .f32(LocalGridServer.WATER_HEIGHT).f32(1f).uuid(UUID(0, 0))
        repeat(4) { handshake.uuid(UUID(0, 0)) }
        repeat(4) { handshake.uuid(UUID(0, 0)) }
        repeat(4) { handshake.f32(LocalGridServer.TERRAIN_HEIGHT) }
        repeat(4) { handshake.f32(0f) }
        sendPacket(peer, Outgoing(Msg.RegionHandshake, handshake.toByteArray(), true))

        for (sceneObject in sceneObjects()) sendPacket(peer, primitiveUpdate(sceneObject))
        sendPacket(peer, avatarUpdate(peer, spawn))
    }

    fun sendInitialTerrain(peer: LocalGridPeer) {
        for (py in 0 until 16) {
            for (px in 0 until 16) {
                val heights = FloatArray(256) { LocalGridServer.TERRAIN_HEIGHT }
                sendPacket(
                    peer,
                    Outgoing(
                        Msg.LayerData,
                        WireWriter().u8(TerrainDecoder.LAYER_LAND).bin2(FlatTerrainEncoder.layer(px, py, heights)).toByteArray(),
                        false,
                    ),
                )
            }
        }
    }

    fun avatarUpdate(peer: LocalGridPeer, state: LocalSimPhysics.AvatarPhysicsState): Outgoing {
        val rot = if (state.seatedOnLocalId != 0L) {
            state.sitLocalRotation.toPackedXyz()
        } else {
            Quat.aroundZ(Messages.wrapAngle(state.yaw)).toPackedXyz()
        }
        val accelZ = if (!state.grounded && !state.flying && !state.isSeated) -LocalSimPhysics.GRAVITY else 0f
        val posX = if (state.seatedOnLocalId != 0L) state.sitLocalX else state.x
        val posY = if (state.seatedOnLocalId != 0L) state.sitLocalY else state.y
        val posZ = if (state.seatedOnLocalId != 0L) state.sitLocalZ else state.z
        val supportHeight = if (state.supportHeight > 0f) state.supportHeight else LocalGridServer.TERRAIN_HEIGHT
        val hasGroundContact = state.grounded && !state.flying && !state.isSeated
        val planeZ = if (hasGroundContact) 1f else 0f
        val planeW = if (hasGroundContact) -supportHeight else 0f
        val body = WireWriter().u64(0).u16(0).u8(1)
            .u32(40 + (peer.account.id.leastSignificantBits and 0x7FFF)).u8(0).uuid(peer.account.id)
            .u32(0).u8(47).u8(0).u8(0).vec3(0.45f, 0.6f, 1.9f)
            .bin1(
                WireWriter().f32(0f).f32(0f).f32(planeZ).f32(planeW)
                    .vec3(posX, posY, posZ)
                    .vec3(state.vx, state.vy, state.vz)
                    .vec3(0f, 0f, accelZ)
                    .vec3(rot.x, rot.y, rot.z)
                    .vec3(0f, 0f, state.angularVelZ).toByteArray(),
            )
            .u32(state.seatedOnLocalId).u32(0)
            .u8(16).u8(1).u16(0).u16(0).u8(100).u8(100)
        repeat(9) { body.u8(0) }
        body.u16(0).u16(0).u16(0).bin2(ByteArray(0)).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            .str1("").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(byteArrayOf(0))
            .uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0)
            .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return Outgoing(Msg.ObjectUpdate, body.toByteArray(), false)
    }

    fun resolveSitTarget(targetId: UUID?): LocalSimPhysics.PrimCollider? {
        if (targetId == null || targetId == Messages.NULL_UUID) return null
        val snapshot = sceneObjects()
        val prim = snapshot.firstOrNull { it.fullId == targetId } ?: return null
        return if (prim.parentId == 0L) {
            LocalSimPhysics.PrimCollider(
                prim.localId,
                prim.x,
                prim.y,
                prim.z,
                prim.sx,
                prim.sy,
                prim.sz,
                prim.rotation.normalized(),
            )
        } else {
            toLocalGridPrimCollider(prim, snapshot.associateBy { it.localId })
        }
    }

    fun killObjects(localIds: List<Long>): List<Outgoing> = localIds.chunked(MAX_KILL_OBJECT_IDS).map { chunk ->
        val writer = WireWriter().u8(chunk.size)
        for (localId in chunk) {
            writer.u32(localId)
        }
        Outgoing(Msg.KillObject, writer.toByteArray(), true)
    }

    fun avatarSitResponse(
        prim: LocalSimPhysics.PrimCollider?,
        targetId: UUID,
        offsetX: Float,
        offsetY: Float,
        offsetZ: Float,
        avatarYaw: Float = 0f,
    ): Outgoing {
        val responseTarget = if (prim != null) targetId else Messages.NULL_UUID
        val hasCustomOffset = prim != null && (offsetX != 0f || offsetY != 0f || offsetZ != 0f)
        val sitX = if (hasCustomOffset) offsetX else 0f
        val sitY = if (hasCustomOffset) offsetY else 0f
        val sitZ = when {
            prim == null -> 0f
            hasCustomOffset -> offsetZ
            else -> LocalSimPhysics.defaultSitOffsetZ(prim)
        }
        val sitRot = if (prim != null) {
            LocalSimPhysics.sitLocalRotationFor(prim.rotation, avatarYaw).toPackedXyz()
        } else {
            Vec3.ZERO
        }
        val body = WireWriter()
            .uuid(responseTarget)
            .bool(false) // AutoPilot
            .vec3(sitX, sitY, sitZ) // SitPosition
            .vec3(sitRot.x, sitRot.y, sitRot.z) // SitRotation (packed parent-local quaternion)
            .vec3(0f, 0f, 0f) // CameraEyeOffset
            .vec3(0f, 0f, 0f) // CameraAtOffset
            .bool(false) // ForceMouselook
            .toByteArray()
        return Outgoing(Msg.AvatarSitResponse, body, true)
    }

    fun avatarAnimation(avatarId: UUID, animations: List<UUID>): Outgoing {
        val body = WireWriter().uuid(avatarId).u8(animations.size)
        for ((index, animId) in animations.withIndex()) {
            body.uuid(animId).s32(index + 1)
        }
        return Outgoing(Msg.AvatarAnimation, body.toByteArray(), true)
    }

    companion object {
        private val REGION_ID = UUID.nameUUIDFromBytes("linkpoint-local-region".toByteArray(Charsets.UTF_8))
        private const val MAX_KILL_OBJECT_IDS = 255
    }
}
