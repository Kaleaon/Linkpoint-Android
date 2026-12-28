package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

class ObjectDuplicateOnRayTest {

    @Test
    fun objectDuplicateOnRayWireIdAndPayloadMatchMessageTemplate() {
        assertEquals(0xFFFF005B.toInt(), Msg.ObjectDuplicateOnRay)

        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sessionId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val groupId = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")
        val rayTargetId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val rayStart = Vec3(120f, 128f, 32f)
        val rayEnd = Vec3(125.5f, 130.25f, 24.5f)
        val localIds = listOf(1001L, 2002L, 3003L)

        val packet = Messages.objectDuplicateOnRay(
            agentId = agentId,
            sessionId = sessionId,
            localIds = localIds,
            rayStart = rayStart,
            rayEnd = rayEnd,
            groupId = groupId,
            bypassRaycast = true,
            rayEndIsIntersection = true,
            copyCenters = true,
            copyRotates = false,
            rayTargetId = rayTargetId,
            dupFlags = 0x00000010L,
        )

        assertEquals(Msg.ObjectDuplicateOnRay, packet.id)
        assertTrue(packet.reliable)
        assertTrue(packet.zeroCoded)

        val reader = WireReader(packet.body)
        assertEquals(agentId, reader.uuid())
        assertEquals(sessionId, reader.uuid())
        assertEquals(groupId, reader.uuid())
        val decodedStart = reader.vec3()
        assertEquals(rayStart.x, decodedStart[0], 1e-5f)
        assertEquals(rayStart.y, decodedStart[1], 1e-5f)
        assertEquals(rayStart.z, decodedStart[2], 1e-5f)
        val decodedEnd = reader.vec3()
        assertEquals(rayEnd.x, decodedEnd[0], 1e-5f)
        assertEquals(rayEnd.y, decodedEnd[1], 1e-5f)
        assertEquals(rayEnd.z, decodedEnd[2], 1e-5f)
        assertEquals(1, reader.u8()) // BypassRaycast
        assertEquals(1, reader.u8()) // RayEndIsIntersection
        assertEquals(1, reader.u8()) // CopyCenters
        assertEquals(0, reader.u8()) // CopyRotates
        assertEquals(rayTargetId, reader.uuid())
        assertEquals(0x00000010L, reader.u32())

        val count = reader.u8()
        assertEquals(3, count)
        val decodedIds = List(count) { reader.u32() }
        assertEquals(localIds, decodedIds)
        assertEquals(0, reader.remaining)
    }

    @Test
    fun objectDuplicateOnRayRejectsEmptyAndOversizedBatches() {
        val id = UUID.randomUUID()
        try {
            val _ = Messages.objectDuplicateOnRay(
                agentId = id,
                sessionId = id,
                localIds = emptyList(),
                rayStart = Vec3.ZERO,
                rayEnd = Vec3(1f, 0f, 0f),
            )
            fail("Expected IllegalArgumentException for empty localIds")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        try {
            val _ = Messages.objectDuplicateOnRay(
                agentId = id,
                sessionId = id,
                localIds = (1L..256L).toList(),
                rayStart = Vec3.ZERO,
                rayEnd = Vec3(1f, 0f, 0f),
            )
            fail("Expected IllegalArgumentException for >255 localIds")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun viewerSessionDuplicateObjectsOnRayEnforcesRlvaRezGateAnd255Cap() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = createTestViewerSession(UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope)
        var circuit: Circuit? = null
        try {
            val stateField = ViewerSession::class.java.getDeclaredField("_state")
            stateField.isAccessible = true
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

            val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentField.isAccessible = true
            agentField.set(session, UUID.randomUUID())

            val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionField.isAccessible = true
            sessionField.set(session, UUID.randomUUID())

            circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", 9000),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            circuitField.set(session, circuit)

            // Block via RLVa @rez=n
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")
            assertFalse(session.rlva.canRez())

            val blocked = session.duplicateObjectsOnRay(
                localIds = listOf(101L, 102L),
                rayStart = Vec3(128f, 128f, 30f),
                rayEnd = Vec3(130f, 128f, 25f),
                copyCenters = true,
                copyRotates = true,
            )
            assertFalse(blocked)

            // Clear RLVa and verify >255 IDs are capped to 255 without throwing
            session.rlva.clearAll()
            val allowed = session.duplicateObjectsOnRay(
                localIds = (1L..300L).toList(),
                rayStart = Vec3(128f, 128f, 30f),
                rayEnd = Vec3(130f, 128f, 25f),
                copyCenters = true,
                copyRotates = true,
            )
            assertTrue(allowed)

            // Empty list returns false
            val empty = session.duplicateObjectsOnRay(
                localIds = emptyList(),
                rayStart = Vec3(128f, 128f, 30f),
                rayEnd = Vec3(130f, 128f, 25f),
            )
            assertFalse(empty)
        } finally {
            circuit?.close()
            scope.cancel()
        }
    }
}
