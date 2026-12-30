package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.net.ViewerEffectType
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class ViewerEffectLookAtTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(200, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(200, ByteArray(0))
    }

    @Test
    fun viewerEffectMedium17RoundTripWithZeroCoding() {
        assertEquals(0xFF11, Msg.ViewerEffect)

        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val effectId = UUID.randomUUID()
        val targetId = UUID.randomUUID()
        val colorArgb = 0xFF57F1DB.toInt()

        val outgoing = Messages.viewerEffectLookAt(
            agentId = agentId,
            sessionId = sessionId,
            effectId = effectId,
            sourceId = agentId,
            targetId = targetId,
            targetOffsetX = 2.5,
            targetOffsetY = 0.0,
            targetOffsetZ = 0.0,
            lookAtType = LookAtTargetType.IDLE,
            duration = 0f,
            colorArgb = colorArgb,
        )
        assertEquals(Msg.ViewerEffect, outgoing.id)
        assertTrue(outgoing.zeroCoded)

        val wireBytes = PacketCodec.encodeZeroCoded(sequence = 42, flags = 0, messageId = outgoing.id, body = outgoing.body)
        val decodedPacket = PacketCodec.decode(wireBytes)
        assertEquals(Msg.ViewerEffect, decodedPacket.messageId)

        val incoming = Messages.parse(decodedPacket.messageId, decodedPacket.body) as Incoming.ViewerEffect
        assertEquals(agentId, incoming.agentId)
        assertEquals(sessionId, incoming.sessionId)
        assertEquals(1, incoming.effects.size)

        val effect = incoming.effects.single()
        assertEquals(effectId, effect.effectId)
        assertEquals(agentId, effect.agentId)
        assertEquals(ViewerEffectType.LOOK_AT, effect.type)
        assertEquals(colorArgb, effect.colorArgb)
        val lookAt = effect.lookAt
        assertNotNull(lookAt)
        assertEquals(agentId, lookAt!!.sourceId)
        assertEquals(targetId, lookAt.targetId)
        assertEquals(2.5, lookAt.targetOffsetX, 1e-6)
        assertEquals(0.0, lookAt.targetOffsetY, 1e-6)
        assertEquals(0.0, lookAt.targetOffsetZ, 1e-6)
        assertEquals(LookAtTargetType.IDLE, lookAt.lookAtType)
    }

    @Test
    fun viewerEffectLookAtClearAndNonLookAtBlocksDecodeSafely() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val clearEffectId = UUID.randomUUID()
        val pointAtEffectId = UUID.randomUUID()

        val clearTypeData = WireWriter()
            .uuid(agentId)
            .uuid(UUID(0L, 0L))
            .vec3d(0.0, 0.0, 0.0)
            .u8(LookAtTargetType.CLEAR)
            .toByteArray()
        val pointAtTypeData = byteArrayOf(1, 2, 3, 4)

        val body = WireWriter()
            .uuid(agentId)
            .uuid(sessionId)
            .u8(2)
            .uuid(clearEffectId)
            .uuid(agentId)
            .u8(ViewerEffectType.LOOK_AT)
            .f32(0f)
            .u8(255).u8(255).u8(255).u8(255)
            .u8(clearTypeData.size)
            .bytes(clearTypeData)
            .uuid(pointAtEffectId)
            .uuid(agentId)
            .u8(ViewerEffectType.POINT_AT)
            .f32(1f)
            .u8(255).u8(185).u8(95).u8(255)
            .u8(pointAtTypeData.size)
            .bytes(pointAtTypeData)
            .toByteArray()

        val packet = PacketCodec.decode(PacketCodec.encode(1, 0, Msg.ViewerEffect, body))
        val incoming = Messages.parse(packet.messageId, packet.body) as Incoming.ViewerEffect
        assertEquals(2, incoming.effects.size)

        val clearEffect = incoming.effects[0]
        assertEquals(LookAtTargetType.CLEAR, clearEffect.lookAt?.lookAtType)

        val pointAtEffect = incoming.effects[1]
        assertEquals(ViewerEffectType.POINT_AT, pointAtEffect.type)
        assertNull(pointAtEffect.lookAt)
    }

    @Test
    fun coordinatorPrivacyNeutralizesOrientationWhilePreservingDrawDistance() {
        val coordinator = AgentUpdateCoordinator(clock = { 1_000L })
        val _ = coordinator.updateDrawDistance(192f)
        val _ = coordinator.updateCameraPose(
            eye = Vec3(120f, 125f, 32f),
            center = Vec3(140f, 150f, 45f),
        )

        val selfId = UUID.randomUUID()
        val privatePolicy = LookAtPrivacyPolicy(dontSendLookAtToOthers = true, dontSendAnyLookAt = false)
        val neutralSnap = coordinator.resolveSnapshot(
            fallbackPosition = Vec3(128f, 128f, 30f),
            bodyYaw = 0f,
            lookAtPrivacy = privatePolicy,
        )
        assertEquals(192f, neutralSnap.farMeters, 1e-4f)
        assertEquals(120f, neutralSnap.center.x, 1e-4f)
        assertEquals(1f, neutralSnap.atAxis.x, 1e-4f)
        assertEquals(0f, neutralSnap.atAxis.y, 1e-4f)
        assertEquals(0f, neutralSnap.atAxis.z, 1e-4f)

        val spoofed = coordinator.resolveOutgoingLookAt(
            selfId = selfId,
            fallbackPosition = Vec3(128f, 128f, 30f),
            bodyYaw = 0f,
            regionHandle = 0L,
            lookAtPrivacy = privatePolicy,
        )
        assertNotNull(spoofed)
        assertEquals(selfId, spoofed!!.targetId)
        assertEquals(2.5, spoofed.targetOffsetX, 1e-6)
        assertEquals(0.0, spoofed.targetOffsetY, 1e-6)
        assertEquals(0.0, spoofed.targetOffsetZ, 1e-6)

        val suppressed = coordinator.resolveOutgoingLookAt(
            selfId = selfId,
            fallbackPosition = Vec3(128f, 128f, 30f),
            bodyYaw = 0f,
            regionHandle = 0L,
            lookAtPrivacy = LookAtPrivacyPolicy(dontSendAnyLookAt = true),
        )
        assertNull(suppressed)
    }

    @Test
    fun viewerSessionOutgoingPrivacyAndIncomingTrackingWithExpiryAndCap() {
        val nowMs = AtomicLong(10_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = stubHttp, scope = scope, clock = { nowMs.get() })
            val selfId = UUID.randomUUID()
            val sessionId = UUID.randomUUID()

            session.updateCameraPose(eye = Vec3(100f, 100f, 30f), center = Vec3(110f, 115f, 32f))

            // Default (public): sends live global target
            val publicPacket = session.buildOutgoingLookAtPacket(selfId, sessionId)
            assertNotNull(publicPacket)
            val decodedPublic = Messages.parse(publicPacket!!.id, publicPacket.body) as Incoming.ViewerEffect
            val publicLookAt = decodedPublic.effects.single().lookAt!!
            assertEquals(UUID(0L, 0L), publicLookAt.targetId)
            assertEquals(110.0, publicLookAt.targetOffsetX, 1e-4)
            assertEquals(115.0, publicLookAt.targetOffsetY, 1e-4)

            // Neutral spoofing ("Don't send LookAt targets to others")
            session.setLookAtPrivacyPolicy(LookAtPrivacyPolicy(dontSendLookAtToOthers = true, dontSendAnyLookAt = false))
            val spoofedPacket = session.buildOutgoingLookAtPacket(selfId, sessionId)
            assertNotNull(spoofedPacket)
            val decodedSpoofed = Messages.parse(spoofedPacket!!.id, spoofedPacket.body) as Incoming.ViewerEffect
            val spoofedLookAt = decodedSpoofed.effects.single().lookAt!!
            assertEquals(selfId, spoofedLookAt.targetId)
            assertEquals(2.5, spoofedLookAt.targetOffsetX, 1e-6)
            assertEquals(0.0, spoofedLookAt.targetOffsetY, 1e-6)
            assertEquals(0.0, spoofedLookAt.targetOffsetZ, 1e-6)

            // Full suppression ("Don't send any LookAt targets")
            session.setLookAtPrivacyPolicy(LookAtPrivacyPolicy(dontSendLookAtToOthers = true, dontSendAnyLookAt = true))
            assertNull(session.buildOutgoingLookAtPacket(selfId, sessionId))

            // Incoming tracking + cap + clear + expiration
            val avatarA = UUID.randomUUID()
            val incomingA = Messages.viewerEffectLookAt(
                agentId = avatarA,
                sessionId = sessionId,
                effectId = UUID.randomUUID(),
                sourceId = avatarA,
                targetId = UUID(0L, 0L),
                targetOffsetX = 128.0,
                targetOffsetY = 130.0,
                targetOffsetZ = 25.0,
                lookAtType = LookAtTargetType.FREELOOK,
            )
            val decodedA = Messages.parse(incomingA.id, incomingA.body) as Incoming.ViewerEffect
            session.onViewerEffect(decodedA)
            assertEquals(1, session.lookAtTargets.value.size)
            assertEquals(avatarA, session.lookAtTargets.value.single().sourceId)

            // Clear removes avatarA
            val clearA = Messages.viewerEffectLookAt(
                agentId = avatarA,
                sessionId = sessionId,
                effectId = UUID.randomUUID(),
                sourceId = avatarA,
                lookAtType = LookAtTargetType.CLEAR,
            )
            session.onViewerEffect(Messages.parse(clearA.id, clearA.body) as Incoming.ViewerEffect)
            assertTrue(session.lookAtTargets.value.isEmpty())

            // Bounded cap
            for (i in 0 until ViewerSession.MAX_TRACKED_LOOKAT_TARGETS + 10) {
                val av = UUID(0L, i.toLong() + 1L)
                val pkt = Messages.viewerEffectLookAt(
                    agentId = av,
                    sessionId = sessionId,
                    effectId = UUID.randomUUID(),
                    sourceId = av,
                    targetOffsetX = i.toDouble(),
                )
                session.onViewerEffect(Messages.parse(pkt.id, pkt.body) as Incoming.ViewerEffect)
            }
            assertEquals(ViewerSession.MAX_TRACKED_LOOKAT_TARGETS, session.lookAtTargets.value.size)

            // Expiration removes stale entries
            nowMs.addAndGet(ViewerSession.LOOKAT_TARGET_EXPIRY_MS + 1L)
            session.pruneExpiredLookAtTargets()
            assertTrue(session.lookAtTargets.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionDeduplicatesStationaryPitchedCameraUnderLookAtPrivacy(): Unit = runBlocking {
        val policies =
            listOf(
                LookAtPrivacyPolicy(dontSendLookAtToOthers = true, dontSendAnyLookAt = false),
                LookAtPrivacyPolicy(dontSendLookAtToOthers = false, dontSendAnyLookAt = true),
            )
        for (policy in policies) {
            FakeSim("LookAtPrivacySim").use { sim ->
                val executor = Executors.newFixedThreadPool(2)
                val dispatcher = executor.asCoroutineDispatcher()
                val scope = CoroutineScope(SupervisorJob() + dispatcher)
                val nowMs = AtomicLong(10_000L)
                val session = createTestViewerSession(
                    http = stubHttp,
                    scope = scope,
                    circuitFactory = { s, h, p ->
                        Circuit(
                            scope = s,
                            remote = InetSocketAddress(InetAddress.getByName(h), p),
                            ackIntervalMs = 200L,
                            pingIntervalMs = 60_000L,
                            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                        )
                    },
                    clock = nowMs::get,
                    monotonicClock = nowMs::get,
                    foregroundIdleUpdateIntervalMs = 60_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    session.connect(
                        LoginResult(
                            agentId = sim.agent.toString(),
                            sessionId = UUID.randomUUID().toString(),
                            secureSessionId = "",
                            circuitCode = 77,
                            simIp = "127.0.0.1",
                            simPort = sim.socket.localPort,
                            seedCapability = "",
                            firstName = "Test",
                            lastName = "Resident",
                            regionX = sim.gridX * 256,
                            regionY = sim.gridY * 256,
                            message = "",
                            buddies = emptyList(),
                            inventoryRootId = null,
                            mfaHash = null,
                            raw = emptyMap(),
                        ),
                    )
                    assertEquals(ConnectionState.CONNECTED, session.state.value)

                    // Observe the naturally scheduled initial AgentUpdate cycle without requesting
                    // another heartbeat. A flush can enqueue a wake after the startup loop has
                    // already observed its generation, causing another independent idle send.
                    val initialCycle = session.agentUpdateCompletedCycles.awaitFirst(what = "initial AgentUpdate cycle") { it > 0L }
                    assertEquals(60_000L, session.agentUpdateDelayMs())

                    val eye = Vec3(100f, 100f, 30f)
                    val pitchedTarget = Vec3(101f, 100f, 31f)
                    session.setLookAtPrivacyPolicy(policy)
                    sim.agentUpdates.clear()
                    nowMs.addAndGet(500L)
                    session.updateCameraPose(eye = eye, center = pitchedTarget)
                    val initialPacket = sim.awaitState(what = "initial privacy-neutralized AgentUpdate") {
                        sim.agentUpdates.lastOrNull { body ->
                            val (center, atAxis) = decodeCameraCenterAndAtAxis(body)
                            abs(center.x - eye.x) < 0.05f && abs(atAxis.z) < 1e-3f
                        }
                    }
                    assertEquals(0f, decodeCameraCenterAndAtAxis(initialPacket).second.z, 1e-3f)

                    // Simulate 10 stationary pitched frames spaced 200ms apart (past minUpdateIntervalMs):
                    // none of them may emit an AgentUpdate packet.
                    sim.agentUpdates.clear()
                    repeat(10) {
                        nowMs.addAndGet(200L)
                        session.updateCameraPose(eye = eye, center = pitchedTarget)
                    }

                    // Translate camera eye to flush a known packet and verify zero stationary packets preceded it.
                    val movedEye = Vec3(110f, 100f, 30f)
                    val movedTarget = Vec3(111f, 100f, 31f)
                    nowMs.addAndGet(200L)
                    session.updateCameraPose(eye = movedEye, center = movedTarget)
                    val movedPacket = sim.awaitState(what = "translated camera AgentUpdate") {
                        sim.agentUpdates.lastOrNull { body ->
                            val (center, _) = decodeCameraCenterAndAtAxis(body)
                            abs(center.x - movedEye.x) < 0.05f
                        }
                    }
                    assertEquals(0f, decodeCameraCenterAndAtAxis(movedPacket).second.z, 1e-3f)
                    assertEquals("Idle loop must not run during camera-driven measurements", initialCycle, session.agentUpdateCompletedCycles.first())
                    val stationaryUpdates = sim.agentUpdates.count { body ->
                        val (center, _) = decodeCameraCenterAndAtAxis(body)
                        abs(center.x - eye.x) < 0.05f
                    }
                    assertEquals(
                        "stationary pitched frames under $policy must not emit redundant AgentUpdate packets",
                        0,
                        stationaryUpdates,
                    )

                    // Toggling LookAt privacy off immediately emits the preserved raw pitched orientation.
                    sim.agentUpdates.clear()
                    nowMs.addAndGet(200L)
                    session.setLookAtPrivacyPolicy(LookAtPrivacyPolicy())
                    val restoredPacket = sim.awaitState(what = "restored raw pitched AgentUpdate") {
                        sim.agentUpdates.lastOrNull { body ->
                            val (center, atAxis) = decodeCameraCenterAndAtAxis(body)
                            abs(center.x - movedEye.x) < 0.05f && atAxis.z > 0.5f
                        }
                    }
                    assertTrue(
                        "disabling LookAt privacy must emit preserved raw pitch",
                        decodeCameraCenterAndAtAxis(restoredPacket).second.z > 0.5f,
                    )

                    session.logout()
                } finally {
                    scope.cancel()
                    val _ = executor.shutdownNow()
                }
            }
        }
    }

    @Test
    fun viewerEffectPointAtRoundTripWithZeroCoding() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val effectId = UUID.randomUUID()
        val targetId = UUID.randomUUID()
        val colorArgb = 0xFF57F1DB.toInt()

        val outgoing = Messages.viewerEffectPointAt(
            agentId = agentId,
            sessionId = sessionId,
            effectId = effectId,
            sourceId = agentId,
            targetId = targetId,
            targetOffsetX = 1.25,
            targetOffsetY = -0.5,
            targetOffsetZ = 0.75,
            pointAtType = PointAtTargetType.SELECT,
            duration = 0f,
            colorArgb = colorArgb,
        )
        assertEquals(Msg.ViewerEffect, outgoing.id)
        assertFalse(outgoing.reliable)
        assertTrue(outgoing.zeroCoded)

        val wireBytes = PacketCodec.encodeZeroCoded(sequence = 99, flags = 0, messageId = outgoing.id, body = outgoing.body)
        val decodedPacket = PacketCodec.decode(wireBytes)
        assertEquals(Msg.ViewerEffect, decodedPacket.messageId)

        val incoming = Messages.parse(decodedPacket.messageId, decodedPacket.body) as Incoming.ViewerEffect
        assertEquals(agentId, incoming.agentId)
        assertEquals(sessionId, incoming.sessionId)
        assertEquals(1, incoming.effects.size)

        val effect = incoming.effects.single()
        assertEquals(effectId, effect.effectId)
        assertEquals(agentId, effect.agentId)
        assertEquals(ViewerEffectType.POINT_AT, effect.type)
        assertEquals(colorArgb, effect.colorArgb)
        assertNull(effect.lookAt)
        val pointAt = effect.pointAt
        assertNotNull(pointAt)
        assertEquals(agentId, pointAt!!.sourceId)
        assertEquals(targetId, pointAt.targetId)
        assertEquals(1.25, pointAt.targetOffsetX, 1e-6)
        assertEquals(-0.5, pointAt.targetOffsetY, 1e-6)
        assertEquals(0.75, pointAt.targetOffsetZ, 1e-6)
        assertEquals(PointAtTargetType.SELECT, pointAt.pointAtType)
    }

    @Test
    fun viewerSessionPointAtIncomingTrackingExpiryCapAndClear() {
        val nowMs = AtomicLong(10_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = stubHttp, scope = scope, clock = { nowMs.get() })
            val sessionId = UUID.randomUUID()
            val avatarA = UUID.randomUUID()
            val primId = UUID.randomUUID()

            val incomingA = Messages.viewerEffectPointAt(
                agentId = avatarA,
                sessionId = sessionId,
                effectId = UUID.randomUUID(),
                sourceId = avatarA,
                targetId = primId,
                targetOffsetX = 0.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 0.0,
                pointAtType = PointAtTargetType.SELECT,
            )
            session.onViewerEffect(Messages.parse(incomingA.id, incomingA.body) as Incoming.ViewerEffect)
            assertEquals(1, session.pointAtTargets.value.size)
            assertEquals(avatarA, session.pointAtTargets.value.single().sourceId)
            assertEquals(primId, session.pointAtTargets.value.single().targetId)

            // CLEAR removes avatarA
            val clearA = Messages.viewerEffectPointAt(
                agentId = avatarA,
                sessionId = sessionId,
                effectId = UUID.randomUUID(),
                sourceId = avatarA,
                pointAtType = PointAtTargetType.CLEAR,
            )
            session.onViewerEffect(Messages.parse(clearA.id, clearA.body) as Incoming.ViewerEffect)
            assertTrue(session.pointAtTargets.value.isEmpty())

            // Bounded cap (64)
            for (i in 0 until ViewerSession.MAX_TRACKED_POINTAT_TARGETS + 10) {
                val av = UUID(0L, i.toLong() + 1L)
                val pkt = Messages.viewerEffectPointAt(
                    agentId = av,
                    sessionId = sessionId,
                    effectId = UUID.randomUUID(),
                    sourceId = av,
                    targetOffsetX = i.toDouble(),
                    pointAtType = PointAtTargetType.GRAB,
                )
                session.onViewerEffect(Messages.parse(pkt.id, pkt.body) as Incoming.ViewerEffect)
            }
            assertEquals(ViewerSession.MAX_TRACKED_POINTAT_TARGETS, session.pointAtTargets.value.size)

            // Expiration removes stale entries
            nowMs.addAndGet(ViewerSession.POINTAT_TARGET_EXPIRY_MS + 1L)
            session.pruneExpiredPointAtTargets()
            assertTrue(session.pointAtTargets.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionPointAtOutgoingThrottleClearAndPrivacy(): Unit = runBlocking {
        FakeSim("PointAtPrivacySim").use { sim ->
            val executor = Executors.newFixedThreadPool(2)
            val dispatcher = executor.asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val nowMs = AtomicLong(10_000L)
            val session = createTestViewerSession(
                http = stubHttp,
                scope = scope,
                circuitFactory = { s, h, p ->
                    Circuit(
                        scope = s,
                        remote = InetSocketAddress(InetAddress.getByName(h), p),
                        ackIntervalMs = 200L,
                        pingIntervalMs = 60_000L,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
                clock = nowMs::get,
                monotonicClock = nowMs::get,
                foregroundIdleUpdateIntervalMs = 60_000L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 88,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "",
                        firstName = "Builder",
                        lastName = "Resident",
                        regionX = sim.gridX * 256,
                        regionY = sim.gridY * 256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                fun pointAtPackets(): List<app.linkpoint.core.net.ViewerEffectPointAtData> = sim.packets
                    .filter { (msgId, _) -> msgId == Msg.ViewerEffect }
                    .mapNotNull { (msgId, body) -> Messages.parse(msgId, body) as? Incoming.ViewerEffect }
                    .flatMap { it.effects }
                    .mapNotNull { it.pointAt }

                val prim1 = UUID.randomUUID()
                val prim2 = UUID.randomUUID()
                val prim3 = UUID.randomUUID()

                sim.packets.clear()
                session.setPointAtTarget(targetId = prim1, pointAtType = PointAtTargetType.SELECT)
                val firstSent = sim.awaitState(what = "initial PointAt SELECT") {
                    pointAtPackets().lastOrNull { it.targetId == prim1 && it.pointAtType == PointAtTargetType.SELECT }
                }
                assertEquals(prim1, firstSent.targetId)
                assertEquals(prim1, session.pointAtTargets.value.single().targetId)

                // Within 250ms throttle window: local beam updates immediately, wire send is throttled
                nowMs.addAndGet(100L)
                session.setPointAtTarget(targetId = prim2, pointAtType = PointAtTargetType.SELECT)
                assertEquals(prim2, session.pointAtTargets.value.single().targetId)

                // Past 250ms window: wire send proceeds
                nowMs.addAndGet(200L)
                session.setPointAtTarget(targetId = prim2, pointAtType = PointAtTargetType.SELECT)
                val secondSent = sim.awaitState(what = "post-throttle PointAt SELECT") {
                    pointAtPackets().lastOrNull { it.targetId == prim2 && it.pointAtType == PointAtTargetType.SELECT }
                }
                assertEquals(prim2, secondSent.targetId)
                assertEquals(2, pointAtPackets().size)

                // Enabling PrivatePointAtTarget immediately sends CLEAR while preserving local preview
                sim.packets.clear()
                session.setPrivatePointAtTarget(true)
                val clearSent = sim.awaitState(what = "PointAt CLEAR on privacy opt-out") {
                    pointAtPackets().lastOrNull { it.pointAtType == PointAtTargetType.CLEAR }
                }
                assertEquals(PointAtTargetType.CLEAR, clearSent.pointAtType)
                assertEquals(prim2, session.pointAtTargets.value.single().targetId)

                // Subsequent targets while private update local preview only and send zero packets
                sim.packets.clear()
                nowMs.addAndGet(500L)
                session.setPointAtTarget(targetId = prim3, pointAtType = PointAtTargetType.GRAB)
                assertEquals(prim3, session.pointAtTargets.value.single().targetId)
                assertEquals(0, pointAtPackets().size)

                // Explicit clear empties local preview
                session.clearPointAtTarget()
                assertTrue(session.pointAtTargets.value.isEmpty())

                session.logout()
            } finally {
                scope.cancel()
                val _ = executor.shutdownNow()
            }
        }
    }

    private fun decodeCameraCenterAndAtAxis(body: ByteArray): Pair<Vec3, Vec3> {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        val _ = r.vec3() // bodyRot
        val _ = r.vec3() // headRot
        val _ = r.u8() // state
        val center = r.vec3()
        val at = r.vec3()
        return Vec3(center[0], center[1], center[2]) to Vec3(at[0], at[1], at[2])
    }
}
