package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.terrain.TerrainDecoder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGridServerTest {
    @Test
    fun xmlRpcMethodCallsCanBeParsedAndAnswered() {
        val request = XmlRpc.methodCall("login_to_simulator", mapOf("first" to "Ada", "last" to "Resident"))
        val parsed = XmlRpc.parseMethodCall(request)
        assertEquals("login_to_simulator", parsed.method)
        assertEquals("Ada", (parsed.parameters.single() as Map<*, *>)["first"])
        val response = XmlRpc.parseResponse(XmlRpc.methodResponse(mapOf("login" to "true")))
        assertEquals("true", (response as Map<*, *>)["login"])
    }

    @Test
    fun localLoginCreatesStableResidentAndPersistsIt() = runBlocking {
        val directory = Files.createTempDirectory("linkpoint-local-grid").toFile()
        val storage = directory.resolve("residents.properties")
        val firstId = LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
            server.start()
            val result = LoginClient.login(
                UrlConnectionHttp(),
                LoginRequest(
                    LoginClient.resolveCustomGrid(UrlConnectionHttp(), "http://127.0.0.1:${server.endpoint.httpPort}"),
                    "Ada Resident", "local", deviceId = "test-device",
                ),
            )
            assertEquals("Ada Resident", result.fullName)
            assertTrue(result.inventorySkeleton.isNotEmpty())
            assertEquals("127.0.0.1", result.simIp)
            assertEquals("Linkpoint Local", LoginClient.resolveCustomGrid(UrlConnectionHttp(), server.endpoint.loginUrl).label)
            assertNotEquals(0, result.simPort)
            result.agentId
        }

        LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
            server.start()
            val result = LoginClient.login(
                UrlConnectionHttp(),
                LoginRequest(
                    Grid("local", "Local Region", server.endpoint.loginUrl),
                    "Ada Resident",
                    "local",
                    deviceId = "test-device",
                ),
            )
            assertEquals(firstId, result.agentId)
        }
        directory.deleteRecursively()
        Unit
    }

    @Test
    fun lanInviteCodeProtectsLoginAndUdpStreamsRegion() = runBlocking {
        val directory = Files.createTempDirectory("linkpoint-local-grid-lan").toFile()
        val server = LocalGridServer(
            directory.resolve("residents.properties"),
            "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            inviteCode = "73190428",
        ).start()
        val http = UrlConnectionHttp()
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            try {
                LoginClient.login(http, LoginRequest(grid, "A Visitor", "wrong", deviceId = "test-device"))
                throw AssertionError("incorrect invite code should be refused")
            } catch (e: LoginFailure) {
                assertEquals("bad_credentials", e.code)
            }

            val result = LoginClient.login(http, LoginRequest(grid, "A Visitor", "73190428", deviceId = "test-device"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 250
                runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                fun send(seq: Int, message: Outgoing, resent: Boolean = false) {
                    var flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    if (resent) flags = flags or PacketFlags.RESENT
                    val bytes = PacketCodec.encode(
                        seq,
                        flags,
                        message.id,
                        message.body,
                    )
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }
                val sessionId = java.util.UUID.fromString(result.sessionId)
                val agentId = java.util.UUID.fromString(result.agentId)
                send(1, Messages.useCircuitCode(result.circuitCode, sessionId, agentId))
                var circuitSentAt = System.currentTimeMillis()
                var movementSentAt = 0L
                send(2, Messages.completeAgentMovement(agentId, sessionId, result.circuitCode))
                movementSentAt = System.currentTimeMillis()
                val seen = HashSet<Int>()
                var decodedTerrain = false
                var decodedObjects = 0
                var circuitAcknowledged = false
                var movementAcknowledged = false
                val until = System.currentTimeMillis() + 8_000
                while (System.currentTimeMillis() < until && !(Msg.RegionHandshake in seen && decodedTerrain && decodedObjects > 0)) {
                    val now = System.currentTimeMillis()
                    if (!circuitAcknowledged && now - circuitSentAt >= 400) {
                        send(1, Messages.useCircuitCode(result.circuitCode, sessionId, agentId), resent = true)
                        circuitSentAt = now
                    }
                    if (circuitAcknowledged && (movementSentAt == 0L || (!movementAcknowledged && now - movementSentAt >= 500))) {
                        send(2, Messages.completeAgentMovement(agentId, sessionId, result.circuitCode), resent = movementSentAt != 0L)
                        movementSentAt = now
                    }
                    val buffer = ByteArray(65_507)
                    val response = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(response)
                        val packet = PacketCodec.decode(buffer, response.length)
                        seen += packet.messageId
                        if (packet.messageId == Msg.PacketAck) {
                            val reader = WireReader(packet.body)
                            repeat(reader.u8()) {
                                when (reader.u32().toInt()) {
                                    1 -> circuitAcknowledged = true
                                    2 -> movementAcknowledged = true
                                }
                            }
                        }
                        if (packet.messageId == Msg.LayerData) {
                            val reader = WireReader(packet.body)
                            reader.u8()
                            val terrain = TerrainDecoder.decode(reader.bin2())
                            decodedTerrain = terrain.patches.any { patch -> patch.heights.any { it in 23.9f..24.1f } }
                        }
                        if (packet.messageId == Msg.ObjectUpdate) {
                            decodedObjects += ObjectDecoder.decode(packet.messageId, packet.body)
                                .count { it is ObjectChange.Full }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // Continue until the bounded deadline so packets may arrive out of order.
                    }
                }
                assertTrue("RegionHandshake missing; seen=${seen.map { it.toString(16) }} circuit=$circuitAcknowledged movement=$movementAcknowledged", Msg.RegionHandshake in seen)
                assertTrue("Terrain patch missing; seen=${seen.map { it.toString(16) }}", decodedTerrain)
                assertTrue("Object updates missing; seen=${seen.map { it.toString(16) }}", decodedObjects > 0)
            }
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }
}
