package app.linkpoint.core.net

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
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

    fun teleportLocationRequest(agentId: UUID, sessionId: UUID, regionHandle: Long, x: Float, y: Float, z: Float) = Outgoing(
        Msg.TeleportLocationRequest,
        Messages.agentData(agentId, sessionId).u64(regionHandle).vec3(x, y, z).vec3(0f, 1f, 0f).toByteArray(),
        true,
    )

    /** Teleport to the home location (a null landmark means "home"). */
    fun teleportHome(agentId: UUID, sessionId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, Messages.agentData(agentId, sessionId).uuid(Messages.NULL_UUID).toByteArray(), true)

    /** Teleport to a specific landmark asset UUID. */
    fun teleportLandmark(agentId: UUID, sessionId: UUID, landmarkAssetId: UUID) = Outgoing(Msg.TeleportLandmarkRequest, Messages.agentData(agentId, sessionId).uuid(landmarkAssetId).toByteArray(), true)

    fun activateGestures(agentId: UUID, sessionId: UUID, gestures: List<Pair<UUID, UUID>>): Outgoing {
        val w = Messages.agentData(agentId, sessionId).u32(0).u8(gestures.size.coerceAtMost(255))
        for ((itemId, assetId) in gestures.take(255)) {
            w.uuid(itemId).uuid(assetId).u32(0)
        }
        return Outgoing(Msg.ActivateGestures, w.toByteArray(), true)
    }

    fun deactivateGestures(agentId: UUID, sessionId: UUID, itemIds: List<UUID>): Outgoing {
        val w = Messages.agentData(agentId, sessionId).u32(0).u8(itemIds.size.coerceAtMost(255))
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
        val w = Messages.agentData(agentId, sessionId).u8(batch.size)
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
        val w = Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId).u8(list.size)
        for ((itemId, wearableType) in list) {
            w.uuid(itemId).u8(wearableType and 0xFF)
        }
        return Outgoing(Msg.AgentIsNowWearing, w.toByteArray(), true)
    }

    fun agentWearablesRequest(agentId: UUID, sessionId: UUID): Outgoing = Outgoing(
        Msg.AgentWearablesRequest,
        Messages.agentData(agentId, sessionId).toByteArray(),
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
        val w = Messages.agentData(agentId, sessionId)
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
        val w = Messages.agentData(agentId, sessionId).s32(serialNum).u8(list.size)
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
        val w = Messages.agentData(agentId, sessionId).s32(serialNum).u8(list.size)
        for (entry in list) {
            w.uuid(entry.textureId)
                .u8(entry.textureIndex and 0xFF)
                .str1(entry.hostName.take(254))
        }
        return Outgoing(Msg.AgentCachedTextureResponse, w.toByteArray(), true)
    }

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
}
