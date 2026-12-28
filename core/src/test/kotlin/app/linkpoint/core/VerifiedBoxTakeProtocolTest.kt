package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID

class VerifiedBoxTakeProtocolTest {
    @Test
    fun rejectsRecycledLocalIdAndWrongRegionAndSessionBeforeSendingOnlyVerifiedInventoryTake() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val regionHandle = 0x10001000L
        val boxId = UUID.randomUUID()
        val localId = 891L
        val rootId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 300 }
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", socket.localPort),
            resendIntervalMs = 60_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(404, ByteArray(0))
        }
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            circuit.start()
            session.circuit = circuit
            session.agentIdBacking = agentId
            session.sessionIdBacking = sessionId
            session._state.value = ConnectionState.CONNECTED
            session._region.value = RegionInfo("Fixture", null, regionHandle)
            session._inventory.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, Messages.NULL_UUID, "Inventory", 8, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
            )

            val original = SimObject(localId = localId, fullId = boxId, ownerId = agentId)
            session.scene.putForTest(original.copy(fullId = UUID.randomUUID()))
            assertFalse(session.takeObjectIfCurrent(localId, boxId, agentId, sessionId, regionHandle))
            session.scene.putForTest(original)
            assertFalse(session.takeObjectIfCurrent(localId, boxId, agentId, sessionId, regionHandle + 1))
            assertFalse(session.takeObjectIfCurrent(localId, boxId, agentId, UUID.randomUUID(), regionHandle))
            session.scene.putForTest(original.copy(ownerId = UUID.randomUUID()))
            assertFalse(session.takeObjectIfCurrent(localId, boxId, agentId, sessionId, regionHandle))
            session.scene.putForTest(original)

            assertTrue(session.takeObjectIfCurrent(localId, boxId, agentId, sessionId, regionHandle))
            val packets = mutableListOf<Pair<Int, ByteArray>>()
            val buffer = ByteArray(4096)
            while (true) {
                val datagram = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(datagram)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val packet = PacketCodec.decode(buffer, datagram.length)
                packets += packet.messageId to packet.body
            }
            assertTrue(packets.none { it.first == Msg.ObjectDelete })
            val takePackets = packets.filter { it.first == Msg.DeRezObject }
            assertEquals("Only the verified matching box may generate a take", 1, takePackets.size)
            val reader = WireReader(takePackets.single().second)
            assertEquals(agentId, reader.uuid())
            assertEquals(sessionId, reader.uuid())
            val _ = reader.uuid() // Active group
            assertEquals(Messages.DEST_TAKE_TO_INVENTORY, reader.u8())
            assertEquals(objectsFolderId, reader.uuid())
            assertTrue(reader.uuid() != Messages.NULL_UUID)
            assertEquals(1, reader.u8())
            assertEquals(0, reader.u8())
            assertEquals(1, reader.u8())
            assertEquals(localId, reader.u32())
        } finally {
            circuit.close()
            socket.close()
            scope.cancel()
        }
    }
}
