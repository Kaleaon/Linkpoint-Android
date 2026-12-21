package app.linkpoint.core

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.ViewerEffectType
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class ViewerEffectLookAtTest {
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
}
