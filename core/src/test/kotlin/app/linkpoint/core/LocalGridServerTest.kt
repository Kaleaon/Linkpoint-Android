package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.LocalSimPhysics
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.terrain.TerrainDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class LocalGridServerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
                UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
                LoginRequest(
                    LoginClient.resolveCustomGrid(UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL), "http://127.0.0.1:${server.endpoint.httpPort}"),
                    "Ada Resident",
                    "local",
                    deviceId = "test-device",
                ),
            )
            assertEquals("Ada Resident", result.fullName)
            assertTrue(result.inventorySkeleton.isNotEmpty())
            assertEquals("127.0.0.1", result.simIp)
            assertEquals("Linkpoint Local", LoginClient.resolveCustomGrid(UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL), server.endpoint.loginUrl).label)
            assertNotEquals(0, result.simPort)
            result.agentId
        }

        LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
            server.start()
            val result = LoginClient.login(
                UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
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
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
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

    @Test
    fun agentUpdateAlignsHeadAndCameraWithBodyYawAndLocalGridMovesAlongHeading() = runBlocking {
        val yawNorth = (kotlin.math.PI / 2.0).toFloat()
        val agentId = java.util.UUID.randomUUID()
        val sessionId = java.util.UUID.randomUUID()
        val packet = Messages.agentUpdate(
            agentId = agentId,
            sessionId = sessionId,
            cameraX = 128f,
            cameraY = 128f,
            cameraZ = 25f,
            controlFlags = app.linkpoint.core.net.AgentControl.AT_POS,
            bodyYaw = yawNorth,
        )
        val reader = WireReader(packet.body)
        reader.uuid()
        reader.uuid()
        val bodyRot = reader.vec3()
        val headRot = reader.vec3()
        reader.u8()
        reader.vec3() // camera center
        val camAt = reader.vec3()
        val camLeft = reader.vec3()
        assertEquals(kotlin.math.sin(yawNorth / 2f), bodyRot[2], 1e-4f)
        assertEquals(bodyRot[2], headRot[2], 1e-4f)
        assertEquals(0f, camAt[0], 1e-4f)
        assertEquals(1f, camAt[1], 1e-4f)
        assertEquals(-1f, camLeft[0], 1e-4f)
        assertEquals(0f, camLeft[1], 1e-4f)

        val directory = Files.createTempDirectory("linkpoint-local-grid-move").toFile()
        val server = LocalGridServer(directory.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Walker Resident", "local", deviceId = "test-device"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 300
                val target = InetAddress.getByName(result.simIp)
                val sid = java.util.UUID.fromString(result.sessionId)
                val aid = java.util.UUID.fromString(result.agentId)
                var seq = 1
                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }
                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                // Drain initial avatar spawn at (128, 128, 25)
                var avatarObj: app.linkpoint.core.scene.SimObject? = null
                val initDeadline = System.currentTimeMillis() + 3_000
                val buf = ByteArray(65_507)
                while (System.currentTimeMillis() < initDeadline && avatarObj == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            avatarObj = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .map { it.obj }
                                .firstOrNull { it.fullId == aid }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Initial avatar update missing", avatarObj != null)

                // Face North (+Y) and move forward + fly up
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.AT_POS or
                            app.linkpoint.core.net.AgentControl.UP_POS or
                            app.linkpoint.core.net.AgentControl.FLY,
                        bodyYaw = yawNorth,
                    ),
                )

                var movedObj: app.linkpoint.core.scene.SimObject? = null
                val moveDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < moveDeadline && movedObj == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            movedObj = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .map { it.obj }
                                .firstOrNull { it.fullId == aid && it.position.y > 128.1f }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Avatar should advance along North (+Y) when facing yaw=pi/2", movedObj != null)
                assertEquals(128f, movedObj!!.position.x, 0.05f)
                assertTrue("Avatar Y should increase when walking North", movedObj.position.y > 128.2f)
                assertTrue("Avatar Z should increase when flying up", movedObj.position.z > LocalGridServer.TERRAIN_HEIGHT + 1.1f)
                assertEquals(kotlin.math.sin(yawNorth / 2f), movedObj.rotation.z, 0.02f)
            }
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun residentIdsAreRandomlyGeneratedAndLegacyTwoFieldEntriesLoad() = runBlocking {
        val directory = Files.createTempDirectory("linkpoint-local-grid-uuids").toFile()
        val storage = directory.resolve("residents.properties")
        val predictedId = java.util.UUID.nameUUIDFromBytes("linkpoint-local:ada resident".toByteArray(Charsets.UTF_8)).toString()
        val predictedRoot = java.util.UUID.nameUUIDFromBytes("linkpoint-inventory:ada resident".toByteArray(Charsets.UTF_8)).toString()
        try {
            val (firstId, firstRoot) = LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0, inviteCode = "secret1234567890").use { server ->
                server.start()
                val result = LoginClient.login(
                    UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
                    LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "secret1234567890", deviceId = "test-device"),
                )
                assertNotEquals("Resident ID must not be deterministic", predictedId, result.agentId)
                assertNotEquals("Inventory root must not be deterministic", predictedRoot, result.inventoryRootId)
                result.agentId to result.inventoryRootId
            }

            LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0, inviteCode = "secret1234567890").use { server ->
                server.start()
                val result = LoginClient.login(
                    UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
                    LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "secret1234567890", deviceId = "test-device"),
                )
                assertEquals(firstId, result.agentId)
                assertEquals(firstRoot, result.inventoryRootId)
            }

            // Legacy 2-field properties entry still loads and receives a non-deterministic UUID.
            val legacyStorage = directory.resolve("legacy.properties")
            legacyStorage.writeText("legacy\\ resident=Legacy Resident\n")
            LocalGridServer(legacyStorage, "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val result = LoginClient.login(
                    UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
                    LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Legacy Resident", "local", deviceId = "test-device"),
                )
                val legacyPredicted = java.util.UUID.nameUUIDFromBytes("linkpoint-local:legacy resident".toByteArray(Charsets.UTF_8)).toString()
                assertNotEquals(legacyPredicted, result.agentId)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun socketsBindToExplicitInterfaceAndNeverWildcard() {
        val directory = Files.createTempDirectory("linkpoint-local-grid-bind").toFile()
        try {
            LocalGridServer(
                directory.resolve("residents.properties"),
                advertisedHost = "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
                bindAddress = "127.0.0.1",
                inviteCode = "0123456789abcdef",
            ).use { server ->
                server.start()
                val httpField = LocalGridServer::class.java.getDeclaredField("http").apply { isAccessible = true }
                val udpField = LocalGridServer::class.java.getDeclaredField("udp").apply { isAccessible = true }
                val httpSocket = httpField.get(server) as java.net.ServerSocket
                val udpSocket = udpField.get(server) as DatagramSocket
                assertTrue("HTTP socket must not bind 0.0.0.0", !httpSocket.inetAddress.isAnyLocalAddress)
                assertTrue("UDP socket must not bind 0.0.0.0", !udpSocket.localAddress.isAnyLocalAddress)
                assertEquals("127.0.0.1", httpSocket.inetAddress.hostAddress)
                assertEquals("127.0.0.1", udpSocket.localAddress.hostAddress)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun udpAuthRejectsForgedPacketsPreservesMovedPositionAndSurvivesTruncatedPayloads() = runBlocking {
        val directory = Files.createTempDirectory("linkpoint-local-grid-udp-auth").toFile()
        val server = LocalGridServer(
            directory.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
            inviteCode = "AbCdEf0123456789",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            // Wrong invite code on loopback is rejected.
            try {
                LoginClient.login(http, LoginRequest(grid, "Ada Resident", "inert-wrong-code-marker", deviceId = "test-device"))
                throw AssertionError("invalid credential must be rejected")
            } catch (e: LoginFailure) {
                assertEquals("bad_credentials", e.code)
            }

            val result = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "AbCdEf0123456789", deviceId = "test-device"))
            val aid = java.util.UUID.fromString(result.agentId)
            val sid = java.util.UUID.fromString(result.sessionId)
            val target = InetAddress.getByName(result.simIp)

            DatagramSocket().use { authed ->
                DatagramSocket().use { unauth ->
                    authed.soTimeout = 100
                    unauth.soTimeout = 100
                    var seq = 1
                    fun send(sock: DatagramSocket, message: Outgoing) {
                        val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                        val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                        sock.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                    }
                    fun sendRaw(sock: DatagramSocket, msgId: Int, body: ByteArray) {
                        val bytes = PacketCodec.encode(seq++, PacketFlags.RELIABLE, msgId, body)
                        sock.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                    }

                    // Establish legitimate session and move North (+Y).
                    send(authed, Messages.useCircuitCode(result.circuitCode, sid, aid))
                    send(authed, Messages.completeAgentMovement(aid, sid, result.circuitCode))
                    val buf = ByteArray(65_507)
                    val yawNorth = (kotlin.math.PI / 2.0).toFloat()
                    var spawned = false
                    val spawnDeadline = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < spawnDeadline && !spawned) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            authed.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                spawned = ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .any { it.obj.fullId == aid }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Legitimate avatar should spawn", spawned)

                    send(
                        authed,
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = 128f,
                            cameraY = 128f,
                            cameraZ = 25f,
                            controlFlags = app.linkpoint.core.net.AgentControl.AT_POS,
                            bodyYaw = yawNorth,
                        ),
                    )
                    var movedY = 128f
                    val moveDeadline = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < moveDeadline && movedY <= 128.25f) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            authed.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .map { it.obj }
                                    .firstOrNull { it.fullId == aid }
                                if (obj != null) movedY = obj.position.y
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Avatar should have moved North", movedY > 128.2f)

                    // Stop walking so fixed-rate physics ticks settle before draining packets.
                    send(
                        authed,
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = 128f,
                            cameraY = movedY,
                            cameraZ = 25f,
                            controlFlags = 0L,
                            bodyYaw = yawNorth,
                        ),
                    )
                    kotlinx.coroutines.delay(150)

                    // Drain any remaining initial packets before testing forged packets.
                    while (true) {
                        try {
                            authed.receive(DatagramPacket(buf, buf.size))
                        } catch (_: java.net.SocketTimeoutException) {
                            break
                        }
                    }

                    // 1. Forged packets from unauthenticated socket must be dropped.
                    val zeroUuid = java.util.UUID(0L, 0L)
                    send(unauth, Messages.completeAgentMovement(aid, zeroUuid, 0))
                    send(unauth, Messages.completeAgentMovement(aid, sid, result.circuitCode))
                    send(unauth, Messages.chatFromViewer(zeroUuid, zeroUuid, "inert-udp-session-bypass-marker", 1, 0))
                    send(unauth, Messages.chatFromViewer(aid, zeroUuid, "inert-udp-session-bypass-marker", 1, 0))
                    send(unauth, Messages.chatFromViewer(aid, sid, "inert-udp-session-bypass-marker", 1, 0))
                    send(unauth, Messages.agentUpdate(aid, sid, controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG))
                    send(unauth, Messages.logoutRequest(aid, zeroUuid))
                    send(unauth, Messages.logoutRequest(aid, sid))

                    // 2. Forged packets from authenticated socket with wrong session must also be dropped.
                    send(authed, Messages.chatFromViewer(aid, zeroUuid, "wrong-session-chat", 1, 0))
                    send(authed, Messages.logoutRequest(aid, zeroUuid))

                    // 3. Truncated UDP payloads must not crash serveUdp.
                    sendRaw(unauth, Msg.UseCircuitCode, byteArrayOf(1))
                    sendRaw(authed, Msg.CompleteAgentMovement, byteArrayOf(1, 2, 3))
                    sendRaw(authed, Msg.ChatFromViewer, byteArrayOf(1, 2, 3))
                    sendRaw(authed, Msg.AgentUpdate, byteArrayOf(1, 2, 3))
                    sendRaw(authed, Msg.LogoutRequest, byteArrayOf(1, 2, 3))

                    // Neither unauth nor authed should receive chat, logout, or position reset from forged packets.
                    var unauthReceived = false
                    try {
                        unauth.receive(DatagramPacket(buf, buf.size))
                        unauthReceived = true
                    } catch (_: java.net.SocketTimeoutException) { }
                    assertTrue("Unauthenticated socket must receive no UDP replies", !unauthReceived)

                    var forgedChatOrLogout = false
                    while (true) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            authed.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ChatFromSimulator || p.messageId == Msg.LogoutReply) {
                                forgedChatOrLogout = true
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            break
                        }
                    }
                    assertTrue("Forged chat or logout must not be processed", !forgedChatOrLogout)

                    // 4. Resent valid CompleteAgentMovement must NOT reset the moved avatar back to 128f.
                    send(authed, Messages.completeAgentMovement(aid, sid, result.circuitCode))
                    var resentY = -1f
                    val resentDeadline = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < resentDeadline && resentY < 0f) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            authed.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .map { it.obj }
                                    .firstOrNull { it.fullId == aid }
                                if (obj != null) resentY = obj.position.y
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Resent CompleteAgentMovement must keep moved position (was $resentY)", resentY > 128.2f)

                    // 5. Server UDP loop is still alive after truncated payloads: valid chat succeeds.
                    send(authed, Messages.chatFromViewer(aid, sid, "legit-chat-after-truncated", 1, 0))
                    var receivedValidChat = false
                    val chatDeadline = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < chatDeadline && !receivedValidChat) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            authed.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ChatFromSimulator) {
                                val r = WireReader(p.body)
                                r.str1()
                                r.uuid()
                                r.uuid()
                                r.u8()
                                r.u8()
                                r.u8()
                                r.vec3()
                                if (r.str2() == "legit-chat-after-truncated") receivedValidChat = true
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Valid chat should succeed after truncated payloads", receivedValidChat)
                }
            }
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun repeatLoginEvictsPreviousPeerAndCapabilityToken() = runBlocking {
        val directory = Files.createTempDirectory("linkpoint-local-grid-evict").toFile()
        val server = LocalGridServer(
            directory.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val first = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "test-device"))
            val firstCapResp = http.post(first.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
            assertEquals(200, firstCapResp.status)

            val second = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "test-device"))
            val evictedCapResp = http.post(first.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
            assertEquals("Old capability token must be evicted on repeat login", 403, evictedCapResp.status)

            val secondCapResp = http.post(second.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
            assertEquals(200, secondCapResp.status)
        } finally {
            server.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun spawnPointIsClearOfAllSceneObjects() {
        val intersects = LocalSimPhysics.intersectsAnyCollider(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
            colliders = LocalGridServer.SCENE_COLLIDERS,
        )
        org.junit.Assert.assertFalse("Default spawn point must not intersect any SCENE_OBJECTS collider", intersects)
    }

    @Test
    fun primCollisionStopsAndSlidesAlongFace() {
        val colliders = LocalGridServer.SCENE_COLLIDERS
        // Prim 2 is at (134, 128, 25.5) with size (2, 2, 3), so minX = 133.0.
        // Walk directly East (+X) from spawn (128, 128, 25) for 4 seconds (80 ticks).
        var state = LocalSimPhysics.AvatarPhysicsState(x = LocalGridServer.SPAWN_X, y = LocalGridServer.SPAWN_Y, z = LocalGridServer.SPAWN_Z, yaw = 0f)
        val walkEast = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.AT_POS)
        repeat(80) {
            state = LocalSimPhysics.step(state, walkEast, colliders, LocalGridServer.TERRAIN_HEIGHT)
        }
        val expectedStopX = 133f - LocalSimPhysics.AVATAR_RADIUS
        assertEquals(expectedStopX, state.x, 0.02f)
        assertEquals(128f, state.y, 0.02f)
        assertEquals(0f, state.vx, 1e-4f)
        org.junit.Assert.assertFalse(
            "Avatar must remain outside all prim AABBs after walking into prim",
            LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
        )

        // Now walk diagonally East + North (AT_POS + LEFT_POS while facing East) into the West face of Prim 2:
        // X must stay blocked at expectedStopX while Y slides North smoothly!
        val startY = state.y
        val diagInput = LocalSimPhysics.AvatarControlInput(
            controlFlags = app.linkpoint.core.net.AgentControl.AT_POS or app.linkpoint.core.net.AgentControl.LEFT_POS,
        )
        repeat(10) {
            state = LocalSimPhysics.step(state, diagInput, colliders, LocalGridServer.TERRAIN_HEIGHT)
        }
        assertEquals(expectedStopX, state.x, 0.02f)
        assertTrue("Avatar should slide along +Y while blocked on +X", state.y > startY + 0.5f)
        assertTrue("Sliding velocity vy should be positive", state.vy > 0.5f)
    }

    @Test
    fun multiColliderXAxisPreservesTravelVelocityInBothOrders() {
        val nearPrim = LocalSimPhysics.PrimCollider(
            localId = 101L,
            x = 130.0f,
            y = 128.0f,
            z = 25.5f,
            sx = 1.0f,
            sy = 2.0f,
            sz = 3.0f,
        )
        val farPrim = LocalSimPhysics.PrimCollider(
            localId = 102L,
            x = 130.06f,
            y = 128.0f,
            z = 25.5f,
            sx = 1.0f,
            sy = 2.0f,
            sz = 3.0f,
        )
        val orders = listOf(listOf(nearPrim, farPrim), listOf(farPrim, nearPrim))

        // Walking +X into two overlapping prims stops at the earliest blocking minX face in both orders.
        val walkPosX = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.AT_POS)
        val expectedPosXStop = nearPrim.minX - LocalSimPhysics.AVATAR_RADIUS
        for (colliders in orders) {
            var state = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
            repeat(40) {
                state = LocalSimPhysics.step(state, walkPosX, colliders, LocalGridServer.TERRAIN_HEIGHT)
            }
            assertEquals(expectedPosXStop, state.x, 1e-4f)
            assertEquals(0f, state.vx, 1e-4f)
            assertFalse(
                "Avatar must stay outside both X colliders when walking +X",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Walking -X into the same overlapping prims stops at the earliest blocking maxX face in both orders.
        val walkNegX = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG)
        val expectedNegXStop = farPrim.maxX + LocalSimPhysics.AVATAR_RADIUS
        for (colliders in orders) {
            var state = LocalSimPhysics.AvatarPhysicsState(x = 132.5f, y = 128.0f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
            repeat(40) {
                state = LocalSimPhysics.step(state, walkNegX, colliders, LocalGridServer.TERRAIN_HEIGHT)
            }
            assertEquals(expectedNegXStop, state.x, 1e-4f)
            assertEquals(0f, state.vx, 1e-4f)
            assertFalse(
                "Avatar must stay outside both X colliders when walking -X",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Regression: when a first collider clamps X and a second collider overlaps with its center behind oldPos,
        // preserving travelVx clamps to the entry face rather than snapping forward into the first collider.
        val blockingAhead = LocalSimPhysics.PrimCollider(
            localId = 103L,
            x = 129.0f,
            y = 128.0f,
            z = 25.5f,
            sx = 1.0f,
            sy = 2.0f,
            sz = 3.0f,
        )
        val overlappingBehindMidpoint = LocalSimPhysics.PrimCollider(
            localId = 104L,
            x = 127.85f,
            y = 128.0f,
            z = 25.5f,
            sx = 0.5f,
            sy = 2.0f,
            sz = 3.0f,
        )
        for (colliders in listOf(listOf(blockingAhead, overlappingBehindMidpoint), listOf(overlappingBehindMidpoint, blockingAhead))) {
            val start = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
            val next = LocalSimPhysics.step(start, walkPosX, colliders, LocalGridServer.TERRAIN_HEIGHT)
            assertEquals(overlappingBehindMidpoint.minX - LocalSimPhysics.AVATAR_RADIUS, next.x, 1e-4f)
            assertEquals(0f, next.vx, 1e-4f)
            assertFalse(
                "Avatar must not be snapped into the ahead X collider when travelVx is preserved",
                LocalSimPhysics.intersectsAnyCollider(next.x, next.y, next.z, next.halfHeight, colliders),
            )
        }
    }

    @Test
    fun multiColliderYAxisPreservesTravelVelocityInBothOrders() {
        val nearPrim = LocalSimPhysics.PrimCollider(
            localId = 201L,
            x = 128.0f,
            y = 130.0f,
            z = 25.5f,
            sx = 2.0f,
            sy = 1.0f,
            sz = 3.0f,
        )
        val farPrim = LocalSimPhysics.PrimCollider(
            localId = 202L,
            x = 128.0f,
            y = 130.06f,
            z = 25.5f,
            sx = 2.0f,
            sy = 1.0f,
            sz = 3.0f,
        )
        val orders = listOf(listOf(nearPrim, farPrim), listOf(farPrim, nearPrim))

        // Walking +Y (LEFT_POS with yaw = 0) into two overlapping prims stops at the earliest blocking minY face.
        val walkPosY = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.LEFT_POS)
        val expectedPosYStop = nearPrim.minY - LocalSimPhysics.AVATAR_RADIUS
        for (colliders in orders) {
            var state = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
            repeat(40) {
                state = LocalSimPhysics.step(state, walkPosY, colliders, LocalGridServer.TERRAIN_HEIGHT)
            }
            assertEquals(expectedPosYStop, state.y, 1e-4f)
            assertEquals(0f, state.vy, 1e-4f)
            assertFalse(
                "Avatar must stay outside both Y colliders when walking +Y",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Walking -Y (LEFT_NEG with yaw = 0) into the same overlapping prims stops at the earliest blocking maxY face.
        val walkNegY = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.LEFT_NEG)
        val expectedNegYStop = farPrim.maxY + LocalSimPhysics.AVATAR_RADIUS
        for (colliders in orders) {
            var state = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 132.5f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
            repeat(40) {
                state = LocalSimPhysics.step(state, walkNegY, colliders, LocalGridServer.TERRAIN_HEIGHT)
            }
            assertEquals(expectedNegYStop, state.y, 1e-4f)
            assertEquals(0f, state.vy, 1e-4f)
            assertFalse(
                "Avatar must stay outside both Y colliders when walking -Y",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Regression: when X resolution places the avatar into a corner alongside a second Y collider whose center is
        // behind oldPos, preserving travelVy clamps to the entry face rather than snapping forward into blockingAhead.
        val blockingAhead = LocalSimPhysics.PrimCollider(
            localId = 203L,
            x = 128.0f,
            y = 128.9f,
            z = 25.5f,
            sx = 2.0f,
            sy = 1.0f,
            sz = 3.0f,
        )
        val overlappingBehindMidpoint = LocalSimPhysics.PrimCollider(
            localId = 204L,
            x = 127.3f,
            y = 127.85f,
            z = 25.5f,
            sx = 0.6f,
            sy = 0.5f,
            sz = 3.0f,
        )
        val cornerWallX = LocalSimPhysics.PrimCollider(
            localId = 205L,
            x = 128.6f,
            y = 128.0f,
            z = 25.5f,
            sx = 1.0f,
            sy = 2.0f,
            sz = 3.0f,
        )
        val diagPosXY = LocalSimPhysics.AvatarControlInput(
            controlFlags = app.linkpoint.core.net.AgentControl.AT_POS or app.linkpoint.core.net.AgentControl.LEFT_POS,
        )
        val cornerColliders = listOf(blockingAhead, overlappingBehindMidpoint, cornerWallX)
        val start = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = LocalGridServer.SPAWN_Z, yaw = 0f)
        val next = LocalSimPhysics.step(start, diagPosXY, cornerColliders, LocalGridServer.TERRAIN_HEIGHT)
        assertEquals(overlappingBehindMidpoint.minY - LocalSimPhysics.AVATAR_RADIUS, next.y, 1e-4f)
        assertEquals(0f, next.vy, 1e-4f)
        assertFalse(
            "Avatar must not be snapped into the ahead Y collider when travelVy is preserved",
            LocalSimPhysics.intersectsAnyCollider(next.x, next.y, next.z, next.halfHeight, cornerColliders),
        )
    }

    @Test
    fun multiColliderImmediateNegativeXImpactPreservesTravelVelocityInBothOrders() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT
        val start = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = z, yaw = 0f)
        // Mirror the existing positive-X overlap regression: the second collider's midpoint
        // is ahead of the entry position, so zeroing vx mid-loop would snap into the wall.
        val wall = LocalSimPhysics.PrimCollider(
            localId = 203L,
            x = 127.20f,
            y = 128.0f,
            z = terrain + 1.5f,
            sx = 1.0f,
            sy = 4.0f,
            sz = 3.0f,
        )
        val trim = LocalSimPhysics.PrimCollider(
            localId = 204L,
            x = 128.025f,
            y = 128.0f,
            z = terrain + 1.5f,
            sx = 0.45f,
            sy = 4.0f,
            sz = 3.0f,
        )
        val walkNegX = LocalSimPhysics.AvatarControlInput(controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG)
        val expectedX = trim.maxX + LocalSimPhysics.AVATAR_RADIUS
        for (colliders in listOf(listOf(wall, trim), listOf(trim, wall))) {
            val stepped = LocalSimPhysics.step(start, walkNegX, colliders, terrain)
            assertEquals(expectedX, stepped.x, 1e-4f)
            assertEquals(start.y, stepped.y, 1e-4f)
            assertEquals(0f, stepped.vx, 1e-4f)
            assertFalse(LocalSimPhysics.intersectsAnyCollider(stepped.x, stepped.y, stepped.z, stepped.halfHeight, colliders))
        }
    }

    @Test
    fun multiColliderImmediateYImpactPreservesTravelVelocityAndOrthogonalPositionInBothOrders() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT
        val start = LocalSimPhysics.AvatarPhysicsState(x = 128.0f, y = 128.0f, z = z, yaw = 0f)
        // Both faces are initially clear and intersect the next single-tick destination.
        // Check this exact impact tick, not only the eventual stop after several ticks.
        for (direction in listOf(1f, -1f)) {
            val wall = LocalSimPhysics.PrimCollider(
                localId = 211L,
                x = 128.0f,
                y = 128.0f + direction * 0.95f,
                z = terrain + 1.5f,
                sx = 4.0f,
                sy = 1.0f,
                sz = 3.0f,
            )
            val trim = LocalSimPhysics.PrimCollider(
                localId = 212L,
                x = 128.0f,
                y = 128.0f + direction * 0.88f,
                z = terrain + 1.5f,
                sx = 4.0f,
                sy = 1.0f,
                sz = 3.0f,
            )
            val control = if (direction > 0f) app.linkpoint.core.net.AgentControl.LEFT_POS else app.linkpoint.core.net.AgentControl.LEFT_NEG
            val walk = LocalSimPhysics.AvatarControlInput(controlFlags = control)
            val expectedY = if (direction > 0f) trim.minY - LocalSimPhysics.AVATAR_RADIUS else trim.maxY + LocalSimPhysics.AVATAR_RADIUS
            for (colliders in listOf(listOf(wall, trim), listOf(trim, wall))) {
                val stepped = LocalSimPhysics.step(start, walk, colliders, terrain)
                assertEquals(start.x, stepped.x, 1e-4f)
                assertEquals(expectedY, stepped.y, 1e-4f)
                assertEquals(0f, stepped.vy, 1e-4f)
                assertFalse(LocalSimPhysics.intersectsAnyCollider(stepped.x, stepped.y, stepped.z, stepped.halfHeight, colliders))
            }
        }
    }

    @Test
    fun gravityDescendsSmoothlyWhenFlyTurnsOffMidAir() {
        val startZ = LocalGridServer.TERRAIN_HEIGHT + 11f
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = startZ,
            flying = true,
            grounded = false,
        )
        val noInput = LocalSimPhysics.AvatarControlInput(controlFlags = 0L)
        // First tick after FLY turns off must NOT snap straight to TERRAIN_HEIGHT + 1f.
        state = LocalSimPhysics.step(state, noInput, LocalGridServer.SCENE_COLLIDERS, LocalGridServer.TERRAIN_HEIGHT)
        assertTrue("First tick after unfly should descend smoothly, not teleport to terrain", state.z > LocalGridServer.SPAWN_Z + 9f)
        assertTrue("Downward velocity should be negative under gravity", state.vz < 0f)
        org.junit.Assert.assertFalse(state.grounded)

        // Advance up to 60 ticks (3 seconds) — avatar should land smoothly on TERRAIN_HEIGHT + 1f.
        var prevZ = state.z
        var sawIntermediate = false
        repeat(60) {
            state = LocalSimPhysics.step(state, noInput, LocalGridServer.SCENE_COLLIDERS, LocalGridServer.TERRAIN_HEIGHT)
            if (!state.grounded && state.z < prevZ && state.z > LocalGridServer.SPAWN_Z) {
                sawIntermediate = true
            }
            prevZ = state.z
        }
        assertTrue("Expected smooth intermediate fall positions", sawIntermediate)
        assertTrue("Avatar should be grounded after falling", state.grounded)
        assertEquals(LocalGridServer.SPAWN_Z, state.z, 1e-4f)
        assertEquals(0f, state.vz, 1e-4f)
    }

    @Test
    fun groundJumpCrouchAndTurnRateIntegrateOverDt() {
        val colliders = LocalGridServer.SCENE_COLLIDERS
        var state = LocalSimPhysics.AvatarPhysicsState(x = LocalGridServer.SPAWN_X, y = LocalGridServer.SPAWN_Y, z = LocalGridServer.SPAWN_Z)

        // Jump (UP_POS) launches upward and lands back on terrain under gravity.
        state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_POS), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertTrue("Jump must increase Z above standing height", state.z > LocalGridServer.SPAWN_Z + 0.1f)
        assertTrue("Jump must impart positive vertical velocity", state.vz > 0f)
        org.junit.Assert.assertFalse(state.grounded)

        repeat(40) {
            state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(0L), colliders, LocalGridServer.TERRAIN_HEIGHT)
        }
        assertTrue("Avatar should land after jump", state.grounded)
        assertEquals(LocalGridServer.SPAWN_Z, state.z, 1e-4f)

        // Crouch (UP_NEG) lowers avatar Z and slows walk speed; releasing restores standing height.
        state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_NEG), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertTrue("Avatar should be crouching", state.crouching)
        assertEquals(LocalGridServer.TERRAIN_HEIGHT + LocalSimPhysics.CROUCH_HALF_HEIGHT, state.z, 1e-4f)

        state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(0L), colliders, LocalGridServer.TERRAIN_HEIGHT)
        org.junit.Assert.assertFalse("Releasing UP_NEG should exit crouch", state.crouching)
        assertEquals(LocalGridServer.SPAWN_Z, state.z, 1e-4f)

        // Turn left (TURN_LEFT) and turn right (YAW_NEG) integrate yaw at TURN_RATE_RAD_PER_SEC * dt.
        val initialYaw = state.yaw
        repeat(10) {
            state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.TURN_LEFT), colliders, LocalGridServer.TERRAIN_HEIGHT)
        }
        val expectedLeftYaw = Messages.wrapAngle(initialYaw + LocalSimPhysics.TURN_RATE_RAD_PER_SEC * 10 * LocalSimPhysics.FIXED_DT)
        assertEquals(expectedLeftYaw, state.yaw, 1e-3f)
        assertEquals(LocalSimPhysics.TURN_RATE_RAD_PER_SEC, state.angularVelZ, 1e-4f)

        repeat(10) {
            state = LocalSimPhysics.step(state, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.YAW_NEG), colliders, LocalGridServer.TERRAIN_HEIGHT)
        }
        assertEquals(initialYaw, state.yaw, 1e-3f)
    }

    @Test
    fun crouchTransitionsAnchorHorizontalCollisionToGroundedFeet() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val colliders = LocalGridServer.SCENE_COLLIDERS
        val platform = colliders.first { it.localId == 3L }

        // 1. Standing up from crouch on an elevated prim keeps the avatar on the prim without horizontal ejection.
        val standingOnPlatform = LocalSimPhysics.AvatarPhysicsState(
            x = platform.x,
            y = platform.y,
            z = platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT,
            grounded = true,
        )
        val crouchedOnPlatform = LocalSimPhysics.step(
            standingOnPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_NEG),
            colliders,
            terrain,
        )
        assertTrue("Avatar should crouch on elevated prim", crouchedOnPlatform.crouching)
        assertEquals(platform.x, crouchedOnPlatform.x, 1e-4f)
        assertEquals(platform.y, crouchedOnPlatform.y, 1e-4f)
        assertEquals(platform.maxZ + LocalSimPhysics.CROUCH_HALF_HEIGHT, crouchedOnPlatform.z, 1e-4f)

        val stoodUpOnPlatform = LocalSimPhysics.step(
            crouchedOnPlatform,
            LocalSimPhysics.AvatarControlInput(0L),
            colliders,
            terrain,
        )
        org.junit.Assert.assertFalse("Releasing crouch on elevated prim should stand up", stoodUpOnPlatform.crouching)
        assertTrue("Avatar should remain grounded on elevated prim", stoodUpOnPlatform.grounded)
        assertEquals(platform.x, stoodUpOnPlatform.x, 1e-4f)
        assertEquals(platform.y, stoodUpOnPlatform.y, 1e-4f)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodUpOnPlatform.z, 1e-4f)
        assertEquals(platform.maxZ, stoodUpOnPlatform.supportHeight, 1e-4f)
        org.junit.Assert.assertFalse(
            "Standing up on elevated prim must not intersect any collider",
            LocalSimPhysics.intersectsAnyCollider(
                stoodUpOnPlatform.x,
                stoodUpOnPlatform.y,
                stoodUpOnPlatform.z,
                stoodUpOnPlatform.halfHeight,
                colliders,
            ),
        )

        // 2. Starting crouch while walking toward a low 0.4m obstacle must still collide with it.
        val lowObstacle = LocalSimPhysics.PrimCollider(
            localId = 201L,
            x = 130.5f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.2f,
            sx = 1.0f,
            sy = 2.0f,
            sz = 0.4f,
        )
        val expectedStopX = lowObstacle.minX - LocalSimPhysics.AVATAR_RADIUS
        val nextToObstacle = LocalSimPhysics.AvatarPhysicsState(
            x = expectedStopX - 0.02f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
        )
        val crouchedIntoObstacle = LocalSimPhysics.step(
            nextToObstacle,
            LocalSimPhysics.AvatarControlInput(
                app.linkpoint.core.net.AgentControl.UP_NEG or app.linkpoint.core.net.AgentControl.AT_POS,
            ),
            listOf(lowObstacle),
            terrain,
        )
        assertTrue("Avatar should enter crouch", crouchedIntoObstacle.crouching)
        assertEquals(expectedStopX, crouchedIntoObstacle.x, 1e-4f)
        assertEquals(0f, crouchedIntoObstacle.vx, 1e-4f)
        assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, crouchedIntoObstacle.z, 1e-4f)

        // 3. Jumping from crouch on an elevated prim must not eject the avatar horizontally off the prim.
        val jumpedFromCrouch = LocalSimPhysics.step(
            crouchedOnPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_POS),
            colliders,
            terrain,
        )
        org.junit.Assert.assertFalse("Jumping from crouch should exit crouch", jumpedFromCrouch.crouching)
        org.junit.Assert.assertFalse("Jumping from crouch should become airborne", jumpedFromCrouch.grounded)
        assertEquals(LocalSimPhysics.JUMP_VELOCITY, jumpedFromCrouch.vz, 1e-4f)
        assertEquals(platform.x, jumpedFromCrouch.x, 1e-4f)
        assertEquals(platform.y, jumpedFromCrouch.y, 1e-4f)

        // 4. Starting flight from crouch on an elevated prim must not eject the avatar horizontally off the prim.
        val flewFromCrouch = LocalSimPhysics.step(
            crouchedOnPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.FLY),
            colliders,
            terrain,
        )
        assertTrue("Toggling flight from crouch should enter flying state", flewFromCrouch.flying)
        org.junit.Assert.assertFalse("Flying from crouch should exit crouch", flewFromCrouch.crouching)
        org.junit.Assert.assertFalse("Flying from crouch should not be grounded", flewFromCrouch.grounded)
        assertEquals(platform.x, flewFromCrouch.x, 1e-4f)
        assertEquals(platform.y, flewFromCrouch.y, 1e-4f)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, flewFromCrouch.z, 1e-4f)
        org.junit.Assert.assertFalse(
            "Starting flight from crouch on elevated prim must not intersect any collider",
            LocalSimPhysics.intersectsAnyCollider(
                flewFromCrouch.x,
                flewFromCrouch.y,
                flewFromCrouch.z,
                flewFromCrouch.halfHeight,
                colliders,
            ),
        )

        // 5. Standing up while walking into an overhang blocks at the overhang face using full standing height.
        val overhang = LocalSimPhysics.PrimCollider(
            localId = 202L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.0f,
            sx = 2.0f,
            sy = 4.0f,
            sz = 1.0f,
        )
        val expectedOverhangStopX = overhang.minX - LocalSimPhysics.AVATAR_RADIUS
        val crouchedBeforeOverhang = LocalSimPhysics.AvatarPhysicsState(
            x = expectedOverhangStopX - 0.02f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )
        val stoodIntoOverhang = LocalSimPhysics.step(
            crouchedBeforeOverhang,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS),
            listOf(overhang),
            terrain,
        )
        org.junit.Assert.assertFalse("Avatar outside overhang should stand up", stoodIntoOverhang.crouching)
        assertEquals(expectedOverhangStopX, stoodIntoOverhang.x, 1e-4f)
        assertEquals(0f, stoodIntoOverhang.vx, 1e-4f)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodIntoOverhang.z, 1e-4f)
    }

    @Test
    fun startingCrouchWhileStrafingAlongYBlocksLowObstacleClipping() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val lowObstacle = LocalSimPhysics.PrimCollider(
            localId = 203L,
            x = 130f,
            y = 128f,
            z = terrain + 0.175f,
            sx = 2f,
            sy = 2f,
            sz = 0.35f,
        )
        val lowColliders = listOf(lowObstacle)
        val standingSouthOfCurb = LocalSimPhysics.AvatarPhysicsState(
            x = lowObstacle.x,
            y = lowObstacle.minY - LocalSimPhysics.AVATAR_RADIUS - 0.02f,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = false,
            supportHeight = terrain,
        )

        val crouchedIntoY = LocalSimPhysics.step(
            standingSouthOfCurb,
            LocalSimPhysics.AvatarControlInput(
                app.linkpoint.core.net.AgentControl.UP_NEG or app.linkpoint.core.net.AgentControl.LEFT_POS,
            ),
            lowColliders,
            terrain,
        )

        assertTrue("Avatar should enter crouch", crouchedIntoY.crouching)
        assertEquals(lowObstacle.minY - LocalSimPhysics.AVATAR_RADIUS, crouchedIntoY.y, 1e-4f)
        assertEquals(0f, crouchedIntoY.vy, 1e-4f)
        org.junit.Assert.assertFalse(
            "Starting crouch must not clip into low obstacle along Y",
            LocalSimPhysics.intersectsAnyCollider(
                crouchedIntoY.x,
                crouchedIntoY.y,
                crouchedIntoY.z,
                crouchedIntoY.halfHeight,
                lowColliders,
            ),
        )
    }

    @Test
    fun sitOnPrimSitOnGroundAndStandUpUpdatePoseAndLockLocomotion() {
        val colliders = LocalGridServer.SCENE_COLLIDERS
        val start = LocalSimPhysics.AvatarPhysicsState(x = LocalGridServer.SPAWN_X, y = LocalGridServer.SPAWN_Y, z = LocalGridServer.SPAWN_Z)

        // Sit on Prim 2 (height 3m, center (134, 128, 25.5), maxZ 27.0).
        val prim2 = colliders.first { it.localId == 2L }
        val seated = LocalSimPhysics.sitOnPrim(start, prim2)
        assertEquals(2L, seated.seatedOnLocalId)
        assertTrue(seated.isSeated)
        assertEquals(0f, seated.vx, 1e-4f)
        assertEquals(2.0f, LocalSimPhysics.defaultSitOffsetZ(prim2), 1e-4f)
        assertEquals(0f, seated.sitLocalX, 1e-4f)
        assertEquals(0f, seated.sitLocalY, 1e-4f)
        assertEquals(2.0f, seated.sitLocalZ, 1e-4f)
        assertEquals(prim2.x, seated.x, 1e-4f)
        assertEquals(prim2.y, seated.y, 1e-4f)
        assertEquals(prim2.z + 2.0f, seated.z, 1e-4f)
        assertEquals(prim2.maxZ, seated.supportHeight, 1e-4f)

        // Custom non-zero sit offsets are preserved in both sitLocal and world coordinates.
        val customSeated = LocalSimPhysics.sitOnPrim(start, prim2, offsetX = 0.25f, offsetY = -0.5f, offsetZ = 1.25f)
        assertEquals(0.25f, customSeated.sitLocalX, 1e-4f)
        assertEquals(-0.5f, customSeated.sitLocalY, 1e-4f)
        assertEquals(1.25f, customSeated.sitLocalZ, 1e-4f)
        assertEquals(prim2.x + 0.25f, customSeated.x, 1e-4f)
        assertEquals(prim2.y - 0.5f, customSeated.y, 1e-4f)
        assertEquals(prim2.z + 1.25f, customSeated.z, 1e-4f)
        assertEquals(prim2.maxZ, customSeated.supportHeight, 1e-4f)

        // Movement controls must be ignored while seated.
        val afterWalk = LocalSimPhysics.step(
            seated,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS or app.linkpoint.core.net.AgentControl.FLY),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertEquals(seated.x, afterWalk.x, 1e-4f)
        assertEquals(seated.y, afterWalk.y, 1e-4f)
        assertEquals(seated.z, afterWalk.z, 1e-4f)
        assertEquals(seated.sitLocalZ, afterWalk.sitLocalZ, 1e-4f)
        assertEquals(2L, afterWalk.seatedOnLocalId)

        // STAND_UP places the avatar at the seat's current location, clears sit-local offsets, and sets parentId = 0.
        val stood = LocalSimPhysics.step(afterWalk, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertEquals(0L, stood.seatedOnLocalId)
        org.junit.Assert.assertFalse(stood.isSeated)
        assertEquals(prim2.x, stood.x, 1e-4f)
        assertEquals(prim2.y, stood.y, 1e-4f)
        assertEquals(prim2.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stood.z, 1e-4f)
        assertEquals(0f, stood.sitLocalX, 1e-4f)
        assertEquals(0f, stood.sitLocalY, 1e-4f)
        assertEquals(0f, stood.sitLocalZ, 1e-4f)
        assertEquals(prim2.maxZ, stood.supportHeight, 1e-4f)

        // SIT_ON_GROUND enters ground-sit, locks movement, and STAND_UP restores standing Z.
        val groundSat = LocalSimPhysics.step(start, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertTrue(groundSat.sittingOnGround)
        assertEquals(0L, groundSat.seatedOnLocalId)
        assertEquals(LocalGridServer.TERRAIN_HEIGHT + LocalSimPhysics.SIT_GROUND_HALF_HEIGHT, groundSat.z, 1e-4f)

        val afterGroundWalk = LocalSimPhysics.step(groundSat, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertEquals(groundSat.x, afterGroundWalk.x, 1e-4f)

        val stoodFromGround = LocalSimPhysics.step(afterGroundWalk, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP), colliders, LocalGridServer.TERRAIN_HEIGHT)
        org.junit.Assert.assertFalse(stoodFromGround.isSeated)
        assertEquals(LocalGridServer.SPAWN_Z, stoodFromGround.z, 1e-4f)
        assertTrue(stoodFromGround.grounded)

        // Elevated prim ground sit and stand up use prim top support height (West Platform, localId = 3, top = 26m).
        val platform = colliders.first { it.localId == 3L }
        val onPlatform = LocalSimPhysics.AvatarPhysicsState(
            x = platform.x,
            y = platform.y,
            z = platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT,
            grounded = true,
        )
        val platformGroundSat = LocalSimPhysics.step(
            onPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertTrue(platformGroundSat.sittingOnGround)
        assertTrue(platformGroundSat.grounded)
        assertEquals(platform.maxZ + LocalSimPhysics.SIT_GROUND_HALF_HEIGHT, platformGroundSat.z, 1e-4f)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, platformGroundSat.standZ, 1e-4f)
        assertEquals(platform.maxZ, platformGroundSat.supportHeight, 1e-4f)

        val platformStood = LocalSimPhysics.step(
            platformGroundSat,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        org.junit.Assert.assertFalse(platformStood.isSeated)
        assertTrue(platformStood.grounded)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, platformStood.z, 1e-4f)
        assertEquals(platform.maxZ, platformStood.supportHeight, 1e-4f)

        // Switching directly from ground sit on an elevated prim to sitting on another prim stands up at the current seat.
        val primFromGroundSit = LocalSimPhysics.sitOnPrim(platformGroundSat, prim2)
        assertEquals(prim2.localId, primFromGroundSit.seatedOnLocalId)
        val stoodFromPrim2 = LocalSimPhysics.step(
            primFromGroundSit,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        org.junit.Assert.assertFalse(stoodFromPrim2.isSeated)
        assertTrue(stoodFromPrim2.grounded)
        assertEquals(prim2.x, stoodFromPrim2.x, 1e-4f)
        assertEquals(prim2.y, stoodFromPrim2.y, 1e-4f)
        assertEquals(prim2.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodFromPrim2.z, 1e-4f)
        assertEquals(prim2.maxZ, stoodFromPrim2.supportHeight, 1e-4f)

        // Crouching avatar sitting on an elevated prim aligns to prim top and saves full standing height.
        val crouchingOnPlatform = LocalSimPhysics.step(
            onPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_NEG),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertTrue(crouchingOnPlatform.crouching)
        assertEquals(platform.maxZ + LocalSimPhysics.CROUCH_HALF_HEIGHT, crouchingOnPlatform.z, 1e-4f)

        val crouchGroundSat = LocalSimPhysics.step(
            crouchingOnPlatform,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertTrue(crouchGroundSat.sittingOnGround)
        org.junit.Assert.assertFalse(crouchGroundSat.crouching)
        assertEquals(platform.maxZ + LocalSimPhysics.SIT_GROUND_HALF_HEIGHT, crouchGroundSat.z, 1e-4f)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, crouchGroundSat.standZ, 1e-4f)

        val stoodFromCrouchSit = LocalSimPhysics.step(
            crouchGroundSat,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        org.junit.Assert.assertFalse(stoodFromCrouchSit.isSeated)
        assertTrue(stoodFromCrouchSit.grounded)
        assertEquals(platform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodFromCrouchSit.z, 1e-4f)

        // Airborne and flying avatars must ignore SIT_ON_GROUND instead of freezing in mid-air.
        val airborne = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z + 4f,
            vz = 0f,
            grounded = false,
            flying = false,
        )
        val airborneAttempt = LocalSimPhysics.step(
            airborne,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        org.junit.Assert.assertFalse(airborneAttempt.sittingOnGround)
        org.junit.Assert.assertFalse(airborneAttempt.grounded)
        assertTrue("Airborne avatar should continue falling under gravity", airborneAttempt.vz < 0f)
        assertTrue("Airborne avatar should descend instead of freezing", airborneAttempt.z < airborne.z)

        val flying = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z + 8f,
            grounded = false,
            flying = true,
        )
        val flyingAttempt = LocalSimPhysics.step(
            flying,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            colliders,
            LocalGridServer.TERRAIN_HEIGHT,
        )
        org.junit.Assert.assertFalse(flyingAttempt.sittingOnGround)
        assertTrue(flyingAttempt.flying)
        org.junit.Assert.assertFalse(flyingAttempt.grounded)
        assertEquals(flying.z, flyingAttempt.z, 1e-4f)
    }

    @Test
    fun flyingUpwardStopsAtSolidCeilingUnderside() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val ceiling = LocalSimPhysics.PrimCollider(
            localId = 100L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 4.5f,
            sx = 6f,
            sy = 6f,
            sz = 1f,
        )
        val colliders = listOf(ceiling)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            flying = true,
            grounded = false,
        )
        val flyUp = LocalSimPhysics.AvatarControlInput(
            controlFlags = app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.UP_POS,
        )
        repeat(40) {
            state = LocalSimPhysics.step(state, flyUp, colliders, terrain)
        }
        val expectedZ = ceiling.minZ - LocalSimPhysics.STANDING_HALF_HEIGHT
        assertEquals(expectedZ, state.z, 1e-4f)
        assertEquals(0f, state.vz, 1e-4f)
        assertTrue(state.flying)
        org.junit.Assert.assertFalse(
            "Flying avatar stopped under ceiling must not intersect the ceiling prim",
            LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
        )
    }

    @Test
    fun jumpingUnderThinOverhangBouncesWithoutRoofSnapping() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Thin 0.2m overhang with underside at terrain + 2.5m (0.5m above standing head).
        val overhang = LocalSimPhysics.PrimCollider(
            localId = 101L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.6f,
            sx = 6f,
            sy = 6f,
            sz = 0.2f,
        )
        val colliders = listOf(overhang)
        val expectedMaxZ = overhang.minZ - LocalSimPhysics.STANDING_HALF_HEIGHT
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            grounded = true,
        )

        var maxZ = state.z
        var hitCeilingWithZeroVz = false
        state = LocalSimPhysics.step(
            state,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.UP_POS),
            colliders,
            terrain,
        )
        maxZ = maxOf(maxZ, state.z)
        org.junit.Assert.assertFalse(
            "Jumping avatar must not intersect overhang on launch",
            LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
        )

        val noInput = LocalSimPhysics.AvatarControlInput(0L)
        repeat(40) {
            state = LocalSimPhysics.step(state, noInput, colliders, terrain)
            maxZ = maxOf(maxZ, state.z)
            if (!state.grounded && kotlin.math.abs(state.z - expectedMaxZ) < 1e-4f && state.vz == 0f) {
                hitCeilingWithZeroVz = true
            }
            org.junit.Assert.assertFalse(
                "Jumping avatar must never intersect thin overhang prim",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
            assertTrue("Avatar must never snap onto overhang roof", state.z < overhang.maxZ)
        }

        assertEquals(expectedMaxZ, maxZ, 1e-4f)
        assertTrue("Expected upward velocity to reset to 0 upon hitting overhang underside", hitCeilingWithZeroVz)
        assertTrue("Avatar should land back on the floor under gravity", state.grounded)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, state.z, 1e-4f)
        assertEquals(0f, state.vz, 1e-4f)
    }

    @Test
    fun releasingCrouchUnderLowPrimKeepsAvatarCrouchedUntilClear() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Low beam with 1.5m clearance (fits crouch 1.2m, blocks standing 2.0m), spanning X in [127, 129].
        val lowBeam = LocalSimPhysics.PrimCollider(
            localId = 102L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.0f,
            sx = 2f,
            sy = 4f,
            sz = 1f,
        )
        val colliders = listOf(lowBeam)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )

        // Releasing UP_NEG while still under the beam must keep the avatar crouched.
        val releaseInput = LocalSimPhysics.AvatarControlInput(0L)
        repeat(5) {
            state = LocalSimPhysics.step(state, releaseInput, colliders, terrain)
            assertTrue("Avatar must remain crouched under low beam", state.crouching)
            assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, state.z, 1e-4f)
            org.junit.Assert.assertFalse(
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Walk East (+X) without holding UP_NEG until clear of lowBeam.maxX (129.0).
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        var stoodUpOnceClear = false
        repeat(40) {
            state = LocalSimPhysics.step(state, walkEast, colliders, terrain)
            org.junit.Assert.assertFalse(
                "Avatar must never intersect low beam while walking out",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
            if (state.x - LocalSimPhysics.AVATAR_RADIUS < lowBeam.maxX) {
                assertTrue("Avatar must stay crouched while horizontally under low beam", state.crouching)
            } else if (!state.crouching) {
                stoodUpOnceClear = true
            }
        }
        assertTrue("Avatar should automatically stand once clear of low beam", stoodUpOnceClear)
        org.junit.Assert.assertFalse(state.crouching)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, state.z, 1e-4f)
    }

    @Test
    fun crouchJumpUnderLowCeilingIsBlockedUntilClear() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Low beam with 1.5m clearance (fits crouch 1.2m, blocks standing 2.0m), spanning X in [127, 129].
        val lowBeam = LocalSimPhysics.PrimCollider(
            localId = 1021L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.0f,
            sx = 2f,
            sy = 4f,
            sz = 1f,
        )
        val colliders = listOf(lowBeam)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )

        // Holding UP_NEG + UP_POS (crouch-jump) under the low ceiling must stay crouched and grounded.
        val crouchJump = LocalSimPhysics.AvatarControlInput(
            app.linkpoint.core.net.AgentControl.UP_NEG or app.linkpoint.core.net.AgentControl.UP_POS,
        )
        repeat(10) {
            state = LocalSimPhysics.step(state, crouchJump, colliders, terrain)
            assertTrue("Avatar must remain crouched on crouch-jump under low ceiling", state.crouching)
            assertTrue("Avatar must remain grounded on blocked crouch-jump under low ceiling", state.grounded)
            assertEquals(0f, state.vz, 1e-4f)
            assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, state.z, 1e-4f)
            org.junit.Assert.assertFalse(
                "Blocked crouch-jump must never intersect low ceiling",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Once clear of the low ceiling, crouch-jump (UP_NEG + UP_POS) performs a normal jump.
        val clearState = state.copy(x = lowBeam.maxX + LocalSimPhysics.AVATAR_RADIUS + 0.5f)
        val jumped = LocalSimPhysics.step(clearState, crouchJump, colliders, terrain)
        org.junit.Assert.assertFalse("Open-sky crouch-jump should clear crouch", jumped.crouching)
        org.junit.Assert.assertFalse("Open-sky crouch-jump should leave ground", jumped.grounded)
        assertEquals(LocalSimPhysics.JUMP_VELOCITY, jumped.vz, 1e-4f)
    }

    @Test
    fun flightToggleWhileCrouchedUnderLowCeilingWaitsUntilClear() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Low beam with 1.5m clearance, spanning X in [127, 129].
        val lowBeam = LocalSimPhysics.PrimCollider(
            localId = 1022L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.0f,
            sx = 2f,
            sy = 4f,
            sz = 1f,
        )
        val colliders = listOf(lowBeam)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )

        // Toggling FLY (including with UP_POS) under the low beam must keep flying=false and crouching=true.
        val flyUp = LocalSimPhysics.AvatarControlInput(
            app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.UP_POS,
        )
        repeat(10) {
            state = LocalSimPhysics.step(state, flyUp, colliders, terrain)
            org.junit.Assert.assertFalse("Flight takeoff must be suppressed under low ceiling", state.flying)
            assertTrue("Avatar must remain crouched when FLY is pressed under low ceiling", state.crouching)
            assertTrue("Avatar must remain grounded when FLY is suppressed under low ceiling", state.grounded)
            assertEquals(0f, state.vz, 1e-4f)
            assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, state.z, 1e-4f)
            org.junit.Assert.assertFalse(
                "Suppressed flight toggle must never intersect low ceiling",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }

        // Holding FLY while walking East (+X) out from under the low beam stays crouched until clear, then flies.
        val flyEast = LocalSimPhysics.AvatarControlInput(
            app.linkpoint.core.net.AgentControl.FLY or
                app.linkpoint.core.net.AgentControl.AT_POS or
                app.linkpoint.core.net.AgentControl.UP_POS,
        )
        var tookOffOnceClear = false
        repeat(40) {
            state = LocalSimPhysics.step(state, flyEast, colliders, terrain)
            org.junit.Assert.assertFalse(
                "Avatar must never intersect low beam while walking out with FLY held",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
            if (state.x - LocalSimPhysics.AVATAR_RADIUS < lowBeam.maxX) {
                org.junit.Assert.assertFalse("Must not fly while horizontally under low beam", state.flying)
                assertTrue("Must remain crouched while horizontally under low beam", state.crouching)
            } else if (state.flying) {
                tookOffOnceClear = true
            }
        }
        assertTrue("Avatar should start flying once clear of low beam", tookOffOnceClear)
        assertTrue(state.flying)
        org.junit.Assert.assertFalse(state.crouching)
    }

    @Test
    fun walkingOffDropUnderLowCeilingStaysCrouchedAndStandsWhenClear() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Case 1: 0.2m ledge drop (> 0.05m step-down epsilon) under a continuous low ceiling
        // (1.5m clearance above ledge, 1.7m clearance above terrain -> still < 2.0m standing height).
        val lowLedge = LocalSimPhysics.PrimCollider(
            localId = 1023L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.1f,
            sx = 1.0f,
            sy = 4.0f,
            sz = 0.2f,
        )
        val continuousRoof = LocalSimPhysics.PrimCollider(
            localId = 1024L,
            x = LocalGridServer.SPAWN_X + 1.0f,
            y = LocalGridServer.SPAWN_Y,
            z = lowLedge.maxZ + 2.0f,
            sx = 6.0f,
            sy = 4.0f,
            sz = 1.0f,
        )
        val lowDropColliders = listOf(lowLedge, continuousRoof)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = lowLedge.maxX + LocalSimPhysics.AVATAR_RADIUS - 0.05f,
            y = LocalGridServer.SPAWN_Y,
            z = lowLedge.maxZ + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        var sawAirborneCrouched = false
        repeat(20) {
            state = LocalSimPhysics.step(state, walkEast, lowDropColliders, terrain)
            if (!state.grounded) {
                sawAirborneCrouched = true
            }
            assertTrue("Avatar must stay crouched across ledge drop under low ceiling", state.crouching)
            org.junit.Assert.assertFalse(
                "Avatar must never intersect low ceiling during ledge drop",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, lowDropColliders),
            )
            assertTrue(
                "Avatar head must stay below low ceiling underside",
                state.z + state.halfHeight <= continuousRoof.minZ + 1e-4f,
            )
        }
        assertTrue("Expected avatar to pass through at least one airborne tick on 0.2m drop", sawAirborneCrouched)
        assertTrue("Avatar should land on terrain after drop", state.grounded)
        assertTrue("Avatar must remain crouched on terrain under 1.7m ceiling", state.crouching)
        assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, state.z, 1e-4f)

        // Case 2: 1.0m ledge drop under a ceiling 1.5m above the ledge (2.5m clearance above terrain).
        // Avatar must stay crouched while near the ceiling, then stand up once clear when UP_NEG is not held.
        val tallLedge = LocalSimPhysics.PrimCollider(
            localId = 1025L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.5f,
            sx = 1.0f,
            sy = 4.0f,
            sz = 1.0f,
        )
        val tallRoof = LocalSimPhysics.PrimCollider(
            localId = 1026L,
            x = LocalGridServer.SPAWN_X + 1.0f,
            y = LocalGridServer.SPAWN_Y,
            z = tallLedge.maxZ + 2.0f,
            sx = 6.0f,
            sy = 4.0f,
            sz = 1.0f,
        )
        val deepDropColliders = listOf(tallLedge, tallRoof)
        var deepState = LocalSimPhysics.AvatarPhysicsState(
            x = tallLedge.maxX + LocalSimPhysics.AVATAR_RADIUS - 0.05f,
            y = LocalGridServer.SPAWN_Y,
            z = tallLedge.maxZ + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
        )
        var stoodUpAfterClearingDrop = false
        repeat(30) {
            deepState = LocalSimPhysics.step(deepState, walkEast, deepDropColliders, terrain)
            org.junit.Assert.assertFalse(
                "Avatar must never intersect ceiling during 1.0m ledge drop",
                LocalSimPhysics.intersectsAnyCollider(
                    deepState.x,
                    deepState.y,
                    deepState.z,
                    deepState.halfHeight,
                    deepDropColliders,
                ),
            )
            assertTrue(
                "Avatar head must stay below ceiling underside during 1.0m ledge drop",
                deepState.z + deepState.halfHeight <= tallRoof.minZ + 1e-4f,
            )
            if (!deepState.crouching) {
                stoodUpAfterClearingDrop = true
            }
        }
        assertTrue("Avatar should stand up once drop provides >= 2.0m clearance", stoodUpAfterClearingDrop)
        assertTrue("Avatar should land on terrain after 1.0m drop", deepState.grounded)
        org.junit.Assert.assertFalse(deepState.crouching)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, deepState.z, 1e-4f)
    }

    @Test
    fun standUpUnderLowOverhangEntersCrouchAndHandlesPinchedClearance() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Low canopy with 1.5m clearance (crouch fits, standing does not).
        val lowCanopy = LocalSimPhysics.PrimCollider(
            localId = 103L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.0f,
            sx = 6f,
            sy = 6f,
            sz = 1f,
        )
        val lowColliders = listOf(lowCanopy)
        val crouchedUnderCanopy = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            grounded = true,
            crouching = true,
        )

        // Ground-sit then STAND_UP under low canopy -> unseats into crouched posture.
        val groundSat = LocalSimPhysics.step(
            crouchedUnderCanopy,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            lowColliders,
            terrain,
        )
        assertTrue(groundSat.sittingOnGround)
        val stoodFromGround = LocalSimPhysics.step(
            groundSat,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            lowColliders,
            terrain,
        )
        org.junit.Assert.assertFalse(stoodFromGround.isSeated)
        assertTrue("STAND_UP under low canopy should enter crouch", stoodFromGround.crouching)
        assertTrue(stoodFromGround.grounded)
        assertEquals(terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT, stoodFromGround.z, 1e-4f)
        org.junit.Assert.assertFalse(
            "Unseated avatar must not intersect low canopy",
            LocalSimPhysics.intersectsAnyCollider(
                stoodFromGround.x,
                stoodFromGround.y,
                stoodFromGround.z,
                stoodFromGround.halfHeight,
                lowColliders,
            ),
        )

        // Prim-sit on a low seat under low canopy -> unseats at seat location into crouched posture.
        val seatPrim = LocalSimPhysics.PrimCollider(
            localId = 104L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.1f,
            sx = 1f,
            sy = 1f,
            sz = 0.2f,
        )
        val seatedOnPrim = LocalSimPhysics.sitOnPrim(crouchedUnderCanopy, seatPrim)
        val stoodFromPrim = LocalSimPhysics.step(
            seatedOnPrim,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            listOf(lowCanopy, seatPrim),
            terrain,
        )
        org.junit.Assert.assertFalse(stoodFromPrim.isSeated)
        assertTrue("STAND_UP from prim under low canopy should enter crouch", stoodFromPrim.crouching)
        assertTrue(stoodFromPrim.grounded)
        assertEquals(seatPrim.x, stoodFromPrim.x, 1e-4f)
        assertEquals(seatPrim.y, stoodFromPrim.y, 1e-4f)
        assertEquals(seatPrim.maxZ + LocalSimPhysics.CROUCH_HALF_HEIGHT, stoodFromPrim.z, 1e-4f)
        assertEquals(seatPrim.maxZ, stoodFromPrim.supportHeight, 1e-4f)
        org.junit.Assert.assertFalse(
            LocalSimPhysics.intersectsAnyCollider(
                stoodFromPrim.x,
                stoodFromPrim.y,
                stoodFromPrim.z,
                stoodFromPrim.halfHeight,
                listOf(lowCanopy, seatPrim),
            ),
        )

        // Pinched canopy with 0.9m clearance (< 2 * CROUCH_HALF_HEIGHT): unseats and clamps Z below ceiling.
        val pinchedCanopy = LocalSimPhysics.PrimCollider(
            localId = 105L,
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 1.4f,
            sx = 6f,
            sy = 6f,
            sz = 1f,
        )
        val pinchedGroundSat = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.SIT_GROUND_HALF_HEIGHT,
            grounded = true,
            sittingOnGround = true,
            standX = LocalGridServer.SPAWN_X,
            standY = LocalGridServer.SPAWN_Y,
            standZ = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            supportHeight = terrain,
        )
        val stoodPinched = LocalSimPhysics.step(
            pinchedGroundSat,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            listOf(pinchedCanopy),
            terrain,
        )
        val expectedPinchedZ = kotlin.math.min(
            terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            kotlin.math.max(terrain, pinchedCanopy.minZ - LocalSimPhysics.CROUCH_HALF_HEIGHT),
        )
        org.junit.Assert.assertFalse(stoodPinched.isSeated)
        assertTrue(stoodPinched.crouching)
        assertTrue(stoodPinched.grounded)
        assertEquals(expectedPinchedZ, stoodPinched.z, 1e-4f)
        assertTrue(
            "Pinched STAND_UP head must not exceed ceiling underside",
            stoodPinched.z + stoodPinched.halfHeight <= pinchedCanopy.minZ + 1e-4f,
        )
    }

    @Test
    fun rapidAgentUpdateBurstsProduceSameTravelDistanceAsSteadyUpdates() = runBlocking {
        suspend fun measureDisplacement(burstPackets: Boolean): Float {
            val dir = Files.createTempDirectory("linkpoint-rate-test").toFile()
            val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            try {
                val result = LoginClient.login(http, LoginRequest(grid, "Rate Tester", "local", deviceId = "test-device"))
                DatagramSocket().use { socket ->
                    socket.soTimeout = 100
                    val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                    val target = InetAddress.getByName(result.simIp)
                    val sid = java.util.UUID.fromString(result.sessionId)
                    val aid = java.util.UUID.fromString(result.agentId)
                    var seq = 1
                    fun sendMsg(message: Outgoing) {
                        val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                        val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                        socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                    }
                    sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                    sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                    // Wait for initial avatar spawn and drain the 256 initial LayerData packets.
                    val buf = ByteArray(65_507)
                    val initDeadline = System.currentTimeMillis() + 3_000
                    var spawned = false
                    while (System.currentTimeMillis() < initDeadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                if (ObjectDecoder.decode(p.messageId, p.body)
                                        .filterIsInstance<ObjectChange.Full>()
                                        .any { it.obj.fullId == aid }
                                ) {
                                    spawned = true
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            if (spawned) break
                        }
                    }
                    assertTrue("Initial spawn missing", spawned)

                    val walkPacket = Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.AT_POS,
                        bodyYaw = 0f, // East (+X)
                    )
                    val stopPacket = Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = 0L,
                        bodyYaw = 0f,
                    )

                    val durationMs = 500L
                    val startMs = System.currentTimeMillis()
                    if (burstPackets) {
                        // Spam 40 packets over 500ms (~80 Hz)
                        repeat(40) {
                            sendMsg(walkPacket)
                            kotlinx.coroutines.delay(12)
                        }
                    } else {
                        // Steady 10 Hz (5 packets over 500ms)
                        repeat(5) {
                            sendMsg(walkPacket)
                            kotlinx.coroutines.delay(100)
                        }
                    }
                    val remaining = durationMs - (System.currentTimeMillis() - startMs)
                    if (remaining > 0) kotlinx.coroutines.delay(remaining)
                    sendMsg(stopPacket)
                    kotlinx.coroutines.delay(100)

                    var latestX = LocalGridServer.SPAWN_X
                    val drainDeadline = System.currentTimeMillis() + 400
                    while (System.currentTimeMillis() < drainDeadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .firstOrNull { it.obj.fullId == aid }
                                    ?.let { latestX = it.obj.position.x }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            break
                        }
                    }
                    return latestX - LocalGridServer.SPAWN_X
                }
            } finally {
                server.close()
                dir.deleteRecursively()
            }
        }

        val (steadyDist, burstDist) = coroutineScope {
            val steady = async(liveIoTestDispatcher()) { measureDisplacement(burstPackets = false) }
            val burst = async(liveIoTestDispatcher()) { measureDisplacement(burstPackets = true) }
            steady.await() to burst.await()
        }
        assertTrue("Steady 10 Hz walk should move ~1.6m in 0.5s, got $steadyDist", steadyDist in 0.8f..2.6f)
        assertTrue("Burst 80 Hz walk should move ~1.6m in 0.5s, got $burstDist", burstDist in 0.8f..2.6f)
        assertTrue(
            "Burst distance ($burstDist) must match steady distance ($steadyDist) within tolerance (packet-rate independent)",
            kotlin.math.abs(burstDist - steadyDist) < 0.75f,
        )
    }

    @Test
    fun localGridGravitySitStandAndAvatarUpdateMotionBlock() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-physics-e2e").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Pilot Resident", "local", deviceId = "test-device"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 150
                val target = InetAddress.getByName(result.simIp)
                val sid = java.util.UUID.fromString(result.sessionId)
                val aid = java.util.UUID.fromString(result.agentId)
                var seq = 1
                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }
                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                val buf = ByteArray(65_507)

                // Helper to extract raw motion block (collisionPlane, velocity) from an avatar ObjectUpdate.
                fun parseAvatarMotionBlock(body: ByteArray): Pair<FloatArray, FloatArray>? {
                    val r = WireReader(body)
                    r.u64()
                    r.u16()
                    val count = r.u8()
                    repeat(count) {
                        r.u32()
                        r.u8()
                        val fullId = r.uuid()
                        r.u32()
                        r.u8()
                        r.u8()
                        r.u8()
                        r.vec3() // scale
                        val motion = r.bin1()
                        if (fullId == aid && motion.size == 76) {
                            val mr = WireReader(motion)
                            val plane = floatArrayOf(mr.f32(), mr.f32(), mr.f32(), mr.f32())
                            mr.vec3() // pos
                            val vel = mr.vec3()
                            return plane to vel
                        }
                        return null
                    }
                    return null
                }

                // 1. Fly straight up and verify collision plane & non-zero velocity in avatarUpdate.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.UP_POS,
                        bodyYaw = 0f,
                    ),
                )
                var sawPlane = false
                var sawNonZeroVel = false
                var highZ = LocalGridServer.SPAWN_Z
                val flyDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < flyDeadline && highZ < LocalGridServer.SPAWN_Z + 1.5f) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            parseAvatarMotionBlock(p.body)?.let { (plane, vel) ->
                                if (kotlin.math.abs(plane[2] - 1f) < 1e-3f && kotlin.math.abs(plane[3] + LocalGridServer.TERRAIN_HEIGHT) < 1e-3f) {
                                    sawPlane = true
                                }
                                if (vel[2] > 0.5f) sawNonZeroVel = true
                            }
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.let { highZ = it.obj.position.z }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("avatarUpdate must encode terrain collision plane (0, 0, 1, -TERRAIN_HEIGHT)", sawPlane)
                assertTrue("avatarUpdate must encode non-zero velocity during flight", sawNonZeroVel)
                assertTrue("Avatar should ascend while flying up", highZ >= LocalGridServer.SPAWN_Z + 1.5f)

                // 2. Turn off FLY and send NO further AgentUpdate packets — gravity should bring avatar down to TERRAIN_HEIGHT + 1f.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = highZ,
                        controlFlags = 0L,
                        bodyYaw = 0f,
                    ),
                )
                var landedZ = highZ
                val fallDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < fallDeadline && landedZ > LocalGridServer.SPAWN_Z + 0.05f) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.let { landedZ = it.obj.position.z }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertEquals(LocalGridServer.SPAWN_Z, landedZ, 0.05f)

                // 3. Sit on Prim 2 via AgentRequestSit + AgentSit and verify parentId == 2.
                val prim2Id = java.util.UUID(0x1234, 2L)
                sendMsg(Messages.agentRequestSit(aid, sid, prim2Id))
                sendMsg(Messages.agentSit(aid, sid))
                var seatedObj: app.linkpoint.core.scene.SimObject? = null
                val sitDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < sitDeadline && seatedObj == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            seatedObj = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .map { it.obj }
                                .firstOrNull { it.fullId == aid && it.parentId == 2L }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected ObjectUpdate with parentId == 2 after AgentSit", seatedObj != null)

                // 4. Stand up via AgentUpdate(STAND_UP) and verify parentId == 0.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                        bodyYaw = 0f,
                    ),
                )
                var stoodObj: app.linkpoint.core.scene.SimObject? = null
                val standDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < standDeadline && stoodObj == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            stoodObj = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .map { it.obj }
                                .firstOrNull { it.fullId == aid && it.parentId == 0L }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected ObjectUpdate with parentId == 0 after STAND_UP", stoodObj != null)
            }
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    private suspend fun ViewerSession.awaitSitAndScene(
        timeoutMs: Long = 8_000L,
        what: String,
        predicate: () -> Boolean,
    ) {
        if (predicate()) return
        val _ =
            kotlinx.coroutines.flow.merge(
                isSeated,
                isGroundSitting,
                scene.structuralRevision,
                scene.appearanceRevision,
            ).awaitFirst(timeoutMs = timeoutMs, what = what) { predicate() }
    }

    @Test
    fun viewerSessionSitOnObjectAndStandUpAgainstLocalGrid(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-sit-obj").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "sit-obj"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val prim2Id = UUID(0x1234, 2L)
            val _ =
                session.scene.awaitSceneValue(what = "own avatar and prim 2 in scene") { scene ->
                    val me = scene.findByFullId(agentId)
                    val prim = scene.findByFullId(prim2Id)
                    if (me != null && prim != null) true else null
                }

            assertTrue(session.sitOn(prim2Id))
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "seated on prim 2") {
                val me = session.scene.findByFullId(agentId)
                session.isSeated.value && !session.isGroundSitting.value && me?.parentId == 2L
            }

            assertTrue(session.standUp())
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "stood up from prim 2") {
                val me = session.scene.findByFullId(agentId)
                !session.isSeated.value && !session.isGroundSitting.value && me?.parentId == 0L
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionRejectsUnknownAndNullSitTargetsAgainstLocalGrid() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-sit-reject").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val notices = session.notices.recordIn(scope)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "sit-reject"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val _ = session.scene.awaitSceneValue(what = "own avatar in scene") { it.findByFullId(agentId) }

            assertTrue(session.sitOn(UUID.randomUUID()))
            val _ =
                notices.awaitStateValue(timeoutMs = 3_000L, what = "sit rejection notice for unknown target") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .firstOrNull { it.text.contains("Unable to sit on target object") }
                }
            assertFalse(session.isSeated.value)
            assertEquals(0L, session.scene.findByFullId(agentId)?.parentId)

            val countBeforeNull = notices.value.size
            assertTrue(session.sitOn(Messages.NULL_UUID))
            val _ =
                notices.awaitStateValue(timeoutMs = 3_000L, what = "sit rejection notice for NULL_UUID") { list ->
                    list.drop(countBeforeNull)
                        .filterIsInstance<ViewerNotice.Error>()
                        .firstOrNull { it.text.contains("Unable to sit on target object") }
                }
            assertFalse(session.isSeated.value)
            assertEquals(0L, session.scene.findByFullId(agentId)?.parentId)
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionGroundSitPersistsPastGraceAndClearsOnStandUpOrPrimSit(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-sit-ground").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(
            http,
            scope,
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            sitTransitionGraceMs = 150L,
        )
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "sit-ground"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val prim2Id = UUID(0x1234, 2L)
            val _ =
                session.scene.awaitSceneValue(what = "own avatar and prim 2 in scene") { scene ->
                    if (scene.findByFullId(agentId) != null && scene.findByFullId(prim2Id) != null) true else null
                }

            assertTrue(session.sitOnGround())
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "ground sit animation from LocalGridServer") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                AvatarAnimations.isGroundSitting(anims)
            }

            // Wait past the configured sit transition grace window (150ms) and verify Stand Up stays active.
            delay(250L)
            assertTrue("isSeated should remain true past SIT_TRANSITION_GRACE_MS", session.isSeated.value)
            assertTrue("isGroundSitting should remain true past SIT_TRANSITION_GRACE_MS", session.isGroundSitting.value)
            assertTrue(
                "Ground-sit animation should remain active",
                AvatarAnimations.isGroundSitting(session.scene.avatarAppearance(agentId)?.animations.orEmpty()),
            )

            // Stand up clears both seated state and ground-sit animation.
            assertTrue(session.standUp())
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "stand up from ground sit") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                !session.isSeated.value && !session.isGroundSitting.value && !AvatarAnimations.isGroundSitting(anims)
            }

            // Transitioning directly from ground sit to object sit clears ground-sit animation.
            assertTrue(session.sitOnGround())
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "re-entering ground sit") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                AvatarAnimations.isGroundSitting(anims)
            }
            assertTrue(session.sitOn(prim2Id))
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "switching from ground sit to prim 2") {
                val me = session.scene.findByFullId(agentId)
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                session.isSeated.value &&
                    !session.isGroundSitting.value &&
                    me?.parentId == 2L &&
                    !AvatarAnimations.isGroundSitting(anims)
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun joiningVisitorReceivesExistingGroundSitAnimation(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-sit-visitor").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val sitter = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val joiner = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val sitterLogin = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "sitter"))
            val sitterId = UUID.fromString(sitterLogin.agentId)
            sitter.connect(sitterLogin)
            val _ = sitter.scene.awaitSceneValue(what = "sitter avatar in scene") { it.findByFullId(sitterId) }

            assertTrue(sitter.sitOnGround())
            sitter.awaitSitAndScene(timeoutMs = 3_000L, what = "sitter ground-sit animation") {
                val anims = sitter.scene.avatarAppearance(sitterId)?.animations.orEmpty()
                AvatarAnimations.isGroundSitting(anims)
            }

            val joinerLogin = LoginClient.login(http, LoginRequest(grid, "Grace Resident", "local", deviceId = "joiner"))
            joiner.connect(joinerLogin)
            joiner.awaitSitAndScene(timeoutMs = 4_000L, what = "joiner sees sitter ground-sit animation") {
                val anims = joiner.scene.avatarAppearance(sitterId)?.animations.orEmpty()
                AvatarAnimations.isGroundSitting(anims)
            }
        } finally {
            val _ = runCatching { joiner.logout() }
            val _ = runCatching { sitter.logout() }
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun httpWorkersAreBoundedUnderConcurrentIdleSocketsAndRejectionsReturn503() {
        val dir = Files.createTempDirectory("linkpoint-local-grid-workers").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val sockets = ArrayList<Socket>()
        try {
            val httpPort = server.endpoint.httpPort
            repeat(32) {
                sockets += Socket("127.0.0.1", httpPort).apply { soTimeout = 1_500 }
            }
            val workersField = LocalGridServer::class.java.getDeclaredField("workers").apply { isAccessible = true }
            val executor = workersField.get(server) as ThreadPoolExecutor

            // Saturate both workers and bounded queue so excess sockets hit RejectedExecutionException -> HTTP 503.
            val overflowSockets = ArrayList<Socket>()
            val probePool = java.util.concurrent.Executors.newCachedThreadPool { r ->
                Thread(r, "local-grid-503-probe").apply { isDaemon = true }
            }
            try {
                val extraCount = LocalGridServer.MAX_HTTP_WORKERS + LocalGridServer.MAX_HTTP_QUEUE_CAPACITY - sockets.size + 6
                repeat(extraCount) {
                    overflowSockets += Socket("127.0.0.1", httpPort).apply { soTimeout = 500 }
                }
                val found503 = java.util.concurrent.CompletableFuture<Boolean>()
                val remaining = java.util.concurrent.atomic.AtomicInteger(overflowSockets.size)
                for (sock in overflowSockets) {
                    val _ = probePool.submit {
                        val raw = try {
                            BufferedInputStream(sock.getInputStream()).readBytes().toString(Charsets.US_ASCII)
                        } catch (_: Exception) {
                            ""
                        }
                        if (raw.startsWith("HTTP/1.1 503 ")) {
                            val _ = found503.complete(true)
                        } else if (remaining.decrementAndGet() == 0) {
                            val _ = found503.complete(false)
                        }
                    }
                }
                val saw503 = try {
                    found503.get(2, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: Exception) {
                    false
                }
                assertTrue("Expected overloaded sockets past worker+queue cap to receive HTTP 503", saw503)

                // Verify worker thread count and executor pool size stay strictly bounded while saturated.
                val liveWorkers = Thread.getAllStackTraces().keys.count {
                    it.isAlive && it.name.startsWith("linkpoint-local-grid-http-worker-")
                }
                assertTrue(
                    "Expected at most ${LocalGridServer.MAX_HTTP_WORKERS} HTTP worker threads, saw $liveWorkers",
                    liveWorkers <= LocalGridServer.MAX_HTTP_WORKERS,
                )
                assertTrue(
                    "Executor largestPoolSize (${executor.largestPoolSize}) must not exceed ${LocalGridServer.MAX_HTTP_WORKERS}",
                    executor.largestPoolSize <= LocalGridServer.MAX_HTTP_WORKERS,
                )
            } finally {
                overflowSockets.forEach { val _ = runCatching { it.close() } }
                probePool.shutdownNow()
                val _ = probePool.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)
            }

            // Close idle sockets and wait for the FIFO executor to drain via a barrier task before probing.
            sockets.forEach { val _ = runCatching { it.close() } }
            sockets.clear()
            val drained = java.util.concurrent.CompletableFuture<Unit>()
            assertTrue(
                "Timed out waiting for HTTP worker queue capacity after closing idle sockets",
                executor.queue.offer(
                    Runnable { val _ = drained.complete(Unit) },
                    5,
                    java.util.concurrent.TimeUnit.SECONDS,
                ),
            )
            val _ = executor.prestartCoreThread()
            drained.get(5, java.util.concurrent.TimeUnit.SECONDS)

            val infoResponse = rawHttpRequest(httpPort, "GET", "/get_grid_info")
            assertEquals("Accept loop must keep serving after overload", 200, infoResponse.status)
            assertTrue(infoResponse.body.contains("<gridnick>linkpointlocal</gridnick>"))
        } finally {
            sockets.forEach { val _ = runCatching { it.close() } }
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun loginLocksOutIpAfterFiveFailuresAndRecoversAfterCooldown() {
        val dir = Files.createTempDirectory("linkpoint-local-grid-throttle").toFile()
        var nowMs = 1_000_000L
        val inviteCode = "73190428"
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
            inviteCode = inviteCode,
            clock = { nowMs },
        ).start()
        try {
            val httpPort = server.endpoint.httpPort
            val wrongHash = LoginClient.hashPassword("00000000")
            val rightHash = LoginClient.hashPassword(inviteCode)

            // First 5 consecutive wrong invite code attempts return XML-RPC login=false (HTTP 200).
            repeat(LocalGridServer.MAX_LOGIN_FAILURES) { attempt ->
                val resp = postLoginXmlRpc(httpPort, wrongHash)
                assertEquals("Attempt ${attempt + 1} should return HTTP 200 XML-RPC failure", 200, resp.status)
                val parsed = XmlRpc.parseResponse(resp.body) as Map<*, *>
                assertEquals("false", parsed["login"])
                assertEquals("key", parsed["reason"])
            }

            // Attempts 6..10 are locked out with HTTP 429 and Retry-After.
            repeat(5) {
                val resp = postLoginXmlRpc(httpPort, wrongHash)
                assertEquals(429, resp.status)
                assertEquals("60", resp.headers["retry-after"])
            }

            // Even the correct invite code is blocked mid-cooldown, with updated Retry-After.
            nowMs += 30_000L
            val blockedValid = postLoginXmlRpc(httpPort, rightHash)
            assertEquals(429, blockedValid.status)
            assertEquals("30", blockedValid.headers["retry-after"])

            // Once the lockout window expires, a valid login succeeds.
            nowMs += 30_000L
            val recovered = postLoginXmlRpc(httpPort, rightHash)
            assertEquals(200, recovered.status)
            val recoveredParsed = XmlRpc.parseResponse(recovered.body) as Map<*, *>
            assertEquals("true", recoveredParsed["login"])

            // A successful login clears prior failures: 4 failures + 1 success + 4 failures must not lock out.
            repeat(LocalGridServer.MAX_LOGIN_FAILURES - 1) {
                assertEquals(200, postLoginXmlRpc(httpPort, wrongHash).status)
            }
            val resetSuccess = postLoginXmlRpc(httpPort, rightHash)
            assertEquals(200, resetSuccess.status)
            assertEquals("true", (XmlRpc.parseResponse(resetSuccess.body) as Map<*, *>)["login"])

            repeat(LocalGridServer.MAX_LOGIN_FAILURES - 1) {
                val resp = postLoginXmlRpc(httpPort, wrongHash)
                assertEquals(200, resp.status)
                assertEquals("false", (XmlRpc.parseResponse(resp.body) as Map<*, *>)["login"])
            }
            // 5th consecutive failure triggers lockout on the next request.
            assertEquals(200, postLoginXmlRpc(httpPort, wrongHash).status)
            assertEquals(429, postLoginXmlRpc(httpPort, wrongHash).status)
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun passwordlessLoginDoesNotRateLimitWhenInviteCodeIsNull() {
        val dir = Files.createTempDirectory("linkpoint-local-grid-no-invite").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
            inviteCode = null,
        ).start()
        try {
            val httpPort = server.endpoint.httpPort
            val arbitraryHash = LoginClient.hashPassword("anything")
            repeat(10) {
                val resp = postLoginXmlRpc(httpPort, arbitraryHash)
                assertEquals(200, resp.status)
                assertEquals("true", (XmlRpc.parseResponse(resp.body) as Map<*, *>)["login"])
            }
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    private data class RawHttpResp(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun postLoginXmlRpc(httpPort: Int, passwordHash: String): RawHttpResp {
        val body = XmlRpc.methodCall(
            "login_to_simulator",
            mapOf(
                "first" to "Ada",
                "last" to "Resident",
                "passwd" to passwordHash,
            ),
        )
        return rawHttpRequest(httpPort, "POST", "/login", body, "text/xml")
    }

    private fun rawHttpRequest(
        httpPort: Int,
        method: String,
        path: String,
        body: String = "",
        contentType: String = "text/plain",
    ): RawHttpResp {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", httpPort).use { sock ->
            sock.soTimeout = 5_000
            val request = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$httpPort\r\n")
                if (bodyBytes.isNotEmpty()) {
                    append("Content-Type: $contentType\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            val out = sock.getOutputStream()
            out.write(request.toByteArray(Charsets.US_ASCII))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val raw = BufferedInputStream(sock.getInputStream()).readBytes().toString(Charsets.UTF_8)
            val split = raw.indexOf("\r\n\r\n")
            val head = if (split >= 0) raw.substring(0, split) else raw
            val respBody = if (split >= 0) raw.substring(split + 4) else ""
            val lines = head.split("\r\n")
            val status = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val headers = HashMap<String, String>()
            lines.drop(1).forEach { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }
            return RawHttpResp(status, headers, respBody)
        }
    }

    @Test
    fun localGridServerCloseJoinsThreadsAwaitsExecutorsAndReleasesSockets() {
        val dir = Files.createTempDirectory("linkpoint-local-grid-close").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val idleClient = Socket("127.0.0.1", server.endpoint.httpPort)
        try {
            val httpPort = server.endpoint.httpPort
            val udpPort = server.endpoint.udpPort
            val acceptField = LocalGridServer::class.java.getDeclaredField("acceptThread").apply { isAccessible = true }
            val udpField = LocalGridServer::class.java.getDeclaredField("udpThread").apply { isAccessible = true }
            val workersField = LocalGridServer::class.java.getDeclaredField("workers").apply { isAccessible = true }
            val physicsField = LocalGridServer::class.java.getDeclaredField("physicsScheduler").apply { isAccessible = true }
            val acceptThread = acceptField.get(server) as Thread
            val udpThread = udpField.get(server) as Thread
            val workers = workersField.get(server) as ThreadPoolExecutor
            val physics = physicsField.get(server) as java.util.concurrent.ScheduledExecutorService

            server.close()

            assertFalse("acceptThread should be terminated after close", acceptThread.isAlive)
            assertFalse("udpThread should be terminated after close", udpThread.isAlive)
            assertTrue("workers executor should be terminated after close", workers.isTerminated)
            assertTrue("physicsScheduler should be terminated after close", physics.isTerminated)

            // Both ports must be immediately rebindable after close().
            java.net.ServerSocket(httpPort, 1, InetAddress.getByName("127.0.0.1")).close()
            DatagramSocket(udpPort, InetAddress.getByName("127.0.0.1")).close()
        } finally {
            val _ = runCatching { idleClient.close() }
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun activityTimestampUpdatesOnHttpAndUdpTraffic() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-activity").toFile()
        var nowMs = 1_000L
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
            clock = { nowMs },
        ).start()
        try {
            assertEquals(1_000L, server.lastActivityAtMs)
            assertEquals(0, server.connectedPeerCount)

            nowMs = 5_000L
            val info = rawHttpRequest(server.endpoint.httpPort, "GET", "/get_grid_info")
            assertEquals(200, info.status)
            assertEquals(5_000L, server.lastActivityAtMs)

            nowMs = 9_000L
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val login = LoginClient.login(
                http,
                LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "local", deviceId = "test-device"),
            )
            assertEquals(9_000L, server.lastActivityAtMs)

            nowMs = 15_000L
            DatagramSocket().use { socket ->
                socket.soTimeout = 3_000
                val target = InetAddress.getByName(login.simIp)
                val msg = Messages.useCircuitCode(
                    login.circuitCode,
                    UUID.fromString(login.sessionId),
                    UUID.fromString(login.agentId),
                )
                val bytes = PacketCodec.encode(1, PacketFlags.RELIABLE, msg.id, msg.body)
                socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))

                val buf = ByteArray(65_507)
                val deadline = System.currentTimeMillis() + 3_000L
                var acked = false
                while (System.currentTimeMillis() < deadline && !acked) {
                    val dp = DatagramPacket(buf, buf.size)
                    socket.receive(dp)
                    val packet = PacketCodec.decode(buf, dp.length)
                    if (packet.messageId == Msg.PacketAck) {
                        acked = true
                    }
                }
                assertTrue("Expected PacketAck for UseCircuitCode", acked)
            }
            assertEquals(1, server.connectedPeerCount)
            assertEquals(15_000L, server.lastActivityAtMs)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun physicsLoopRunsOnlyWhilePeersAreConnected() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-physics-gate").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            assertEquals(0, server.connectedPeerCount)
            assertFalse("Physics loop must stay paused with zero peers", server.isPhysicsLoopActive)

            suspend fun connectAndThenLogout(name: String) {
                val login = LoginClient.login(http, LoginRequest(grid, name, "local", deviceId = "test-device"))
                val agentId = UUID.fromString(login.agentId)
                val sessionId = UUID.fromString(login.sessionId)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 3_000
                    val target = InetAddress.getByName(login.simIp)
                    val buf = ByteArray(65_507)
                    val connectMsg = Messages.useCircuitCode(login.circuitCode, sessionId, agentId)
                    val connectBytes = PacketCodec.encode(1, PacketFlags.RELIABLE, connectMsg.id, connectMsg.body)
                    socket.send(DatagramPacket(connectBytes, connectBytes.size, target, login.simPort))

                    val connectDeadline = System.currentTimeMillis() + 3_000L
                    var connected = false
                    while (System.currentTimeMillis() < connectDeadline && !connected) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val packet = PacketCodec.decode(buf, dp.length)
                        if (packet.messageId == Msg.PacketAck) {
                            connected = true
                        }
                    }
                    assertTrue("Expected PacketAck for UseCircuitCode", connected)
                    assertEquals(1, server.connectedPeerCount)
                    assertTrue("Physics loop must start when a peer connects", server.isPhysicsLoopActive)

                    val logoutMsg = Messages.logoutRequest(agentId, sessionId)
                    val logoutBytes = PacketCodec.encode(2, PacketFlags.RELIABLE, logoutMsg.id, logoutMsg.body)
                    socket.send(DatagramPacket(logoutBytes, logoutBytes.size, target, login.simPort))

                    val logoutDeadline = System.currentTimeMillis() + 3_000L
                    var loggedOut = false
                    while (System.currentTimeMillis() < logoutDeadline && !loggedOut) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val packet = PacketCodec.decode(buf, dp.length)
                        if (packet.messageId == Msg.LogoutReply) {
                            loggedOut = true
                        }
                    }
                    assertTrue("Expected LogoutReply for LogoutRequest", loggedOut)
                    assertEquals(0, server.connectedPeerCount)
                    assertFalse("Physics loop must pause when the last peer leaves", server.isPhysicsLoopActive)
                }
            }

            connectAndThenLogout("First Visitor")
            connectAndThenLogout("Reconnecting Visitor")

            server.close()
            assertFalse("Physics loop must remain inactive after close", server.isPhysicsLoopActive)
            assertEquals(0, server.connectedPeerCount)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun stationaryYawUpdateBroadcastsToSelfAndPeerAndHandlesWrapAround() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-yaw").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login1 = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "yaw-1"))
            val login2 = LoginClient.login(http, LoginRequest(grid, "Grace Resident", "local", deviceId = "yaw-2"))
            val aid1 = UUID.fromString(login1.agentId)
            val sid1 = UUID.fromString(login1.sessionId)
            val aid2 = UUID.fromString(login2.agentId)
            val sid2 = UUID.fromString(login2.sessionId)
            val target = InetAddress.getByName(login1.simIp)

            DatagramSocket().use { socket1 ->
                DatagramSocket().use { socket2 ->
                    socket1.soTimeout = 100
                    socket2.soTimeout = 100
                    val _ = runCatching { socket1.receiveBufferSize = 512 * 1024 }
                    val _ = runCatching { socket2.receiveBufferSize = 512 * 1024 }
                    var seq1 = 1
                    var seq2 = 1
                    fun sendMsg(socket: DatagramSocket, seq: Int, port: Int, message: Outgoing) {
                        val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                        val bytes = PacketCodec.encode(seq, flags, message.id, message.body)
                        socket.send(DatagramPacket(bytes, bytes.size, target, port))
                    }

                    fun decodeAvatarYaw(packetBody: ByteArray, targetAgentId: UUID): Float? {
                        val obj = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                            .filterIsInstance<ObjectChange.Full>()
                            .map { it.obj }
                            .firstOrNull { it.fullId == targetAgentId }
                            ?: return null
                        return Messages.wrapAngle(2f * atan2(obj.rotation.z, obj.rotation.w))
                    }

                    fun drainUntilQuiet(socket: DatagramSocket, requiredAgentId: UUID): Boolean {
                        val buf = ByteArray(65_507)
                        val deadline = System.currentTimeMillis() + 3_000L
                        var sawRequired = false
                        while (System.currentTimeMillis() < deadline) {
                            val dp = DatagramPacket(buf, buf.size)
                            try {
                                socket.receive(dp)
                                val p = PacketCodec.decode(buf, dp.length)
                                if (p.messageId == Msg.ObjectUpdate && decodeAvatarYaw(p.body, requiredAgentId) != null) {
                                    sawRequired = true
                                }
                            } catch (_: java.net.SocketTimeoutException) {
                                if (sawRequired) break
                            }
                        }
                        return sawRequired
                    }

                    fun awaitAvatarYaw(socket: DatagramSocket, targetAgentId: UUID, expectedYaw: Float, timeoutMs: Long = 2_000L): Float? {
                        val buf = ByteArray(65_507)
                        val deadline = System.currentTimeMillis() + timeoutMs
                        var lastYaw: Float? = null
                        while (System.currentTimeMillis() < deadline) {
                            val dp = DatagramPacket(buf, buf.size)
                            try {
                                socket.receive(dp)
                                val p = PacketCodec.decode(buf, dp.length)
                                if (p.messageId == Msg.ObjectUpdate) {
                                    val yaw = decodeAvatarYaw(p.body, targetAgentId)
                                    if (yaw != null) {
                                        lastYaw = yaw
                                        if (abs(Messages.wrapAngle(yaw - expectedYaw)) < 0.02f) {
                                            return yaw
                                        }
                                    }
                                }
                            } catch (_: java.net.SocketTimeoutException) {
                            }
                        }
                        return lastYaw
                    }

                    sendMsg(socket1, seq1++, login1.simPort, Messages.useCircuitCode(login1.circuitCode, sid1, aid1))
                    sendMsg(socket1, seq1++, login1.simPort, Messages.completeAgentMovement(aid1, sid1, login1.circuitCode))
                    sendMsg(socket2, seq2++, login2.simPort, Messages.useCircuitCode(login2.circuitCode, sid2, aid2))
                    sendMsg(socket2, seq2++, login2.simPort, Messages.completeAgentMovement(aid2, sid2, login2.circuitCode))

                    assertTrue("Peer 1 should see own spawn", drainUntilQuiet(socket1, aid1))
                    assertTrue("Peer 2 should see peer 1 spawn", drainUntilQuiet(socket2, aid1))

                    // First AgentUpdate with default yaw 0f must not trigger a spurious ObjectUpdate broadcast.
                    sendMsg(
                        socket1,
                        seq1++,
                        login1.simPort,
                        Messages.agentUpdate(
                            agentId = aid1,
                            sessionId = sid1,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = 0L,
                            bodyYaw = 0f,
                        ),
                    )
                    val spuriousSelf = awaitAvatarYaw(socket1, aid1, 0f, timeoutMs = 200L)
                    val spuriousPeer = awaitAvatarYaw(socket2, aid1, 0f, timeoutMs = 200L)
                    assertEquals("Default 0f first AgentUpdate should not trigger self broadcast", null, spuriousSelf)
                    assertEquals("Default 0f first AgentUpdate should not trigger peer broadcast", null, spuriousPeer)

                    // Stationary non-zero yaw update must broadcast to both self and peer on next physics tick.
                    val targetYaw = 1.25f
                    sendMsg(
                        socket1,
                        seq1++,
                        login1.simPort,
                        Messages.agentUpdate(
                            agentId = aid1,
                            sessionId = sid1,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = 0L,
                            bodyYaw = targetYaw,
                        ),
                    )
                    val selfYaw = awaitAvatarYaw(socket1, aid1, targetYaw)
                    val peerYaw = awaitAvatarYaw(socket2, aid1, targetYaw)
                    assertTrue("Expected self ObjectUpdate with yaw $targetYaw, got $selfYaw", selfYaw != null && abs(Messages.wrapAngle(selfYaw - targetYaw)) < 0.02f)
                    assertTrue("Expected peer ObjectUpdate with yaw $targetYaw, got $peerYaw", peerYaw != null && abs(Messages.wrapAngle(peerYaw - targetYaw)) < 0.02f)

                    // Stationary yaw update crossing +PI / -PI boundary must also broadcast cleanly.
                    val nearPosPi = 3.1f
                    sendMsg(
                        socket1,
                        seq1++,
                        login1.simPort,
                        Messages.agentUpdate(
                            agentId = aid1,
                            sessionId = sid1,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = 0L,
                            bodyYaw = nearPosPi,
                        ),
                    )
                    val selfPosPi = awaitAvatarYaw(socket1, aid1, nearPosPi)
                    val peerPosPi = awaitAvatarYaw(socket2, aid1, nearPosPi)
                    assertTrue("Expected self yaw near +PI, got $selfPosPi", selfPosPi != null && abs(Messages.wrapAngle(selfPosPi - nearPosPi)) < 0.02f)
                    assertTrue("Expected peer yaw near +PI, got $peerPosPi", peerPosPi != null && abs(Messages.wrapAngle(peerPosPi - nearPosPi)) < 0.02f)

                    val nearNegPi = -3.1f
                    sendMsg(
                        socket1,
                        seq1++,
                        login1.simPort,
                        Messages.agentUpdate(
                            agentId = aid1,
                            sessionId = sid1,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = 0L,
                            bodyYaw = nearNegPi,
                        ),
                    )
                    val selfNegPi = awaitAvatarYaw(socket1, aid1, nearNegPi)
                    val peerNegPi = awaitAvatarYaw(socket2, aid1, nearNegPi)
                    assertTrue("Expected self wrapped yaw near -PI, got $selfNegPi", selfNegPi != null && abs(Messages.wrapAngle(selfNegPi - nearNegPi)) < 0.02f)
                    assertTrue("Expected peer wrapped yaw near -PI, got $peerNegPi", peerNegPi != null && abs(Messages.wrapAngle(peerNegPi - nearNegPi)) < 0.02f)
                }
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun localSimPhysicsClientDrivenYawSkipsTurnRateIntegrationAndUsesLatchedHeading() {
        val colliders = LocalGridServer.SCENE_COLLIDERS
        val latchedYaw = 1.05f
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
            yaw = latchedYaw,
            grounded = true,
        )

        val steps = 10
        val startX = state.x
        val startY = state.y
        repeat(steps) {
            state = LocalSimPhysics.step(
                state = state,
                input = LocalSimPhysics.AvatarControlInput(
                    controlFlags = app.linkpoint.core.net.AgentControl.TURN_LEFT or app.linkpoint.core.net.AgentControl.AT_POS,
                    clientDrivenYaw = true,
                ),
                colliders = colliders,
                terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
            )
            assertEquals("Client-driven yaw must not integrate TURN_RATE_RAD_PER_SEC", latchedYaw, state.yaw, 1e-4f)
            assertEquals("Client-driven yaw must emit zero angularVelZ", 0f, state.angularVelZ, 1e-4f)
        }

        val expectedDist = LocalSimPhysics.WALK_SPEED * steps * LocalSimPhysics.FIXED_DT
        assertEquals(expectedDist * cos(latchedYaw), state.x - startX, 0.05f)
        assertEquals(expectedDist * sin(latchedYaw), state.y - startY, 0.05f)

        val afterRightTurn = LocalSimPhysics.step(
            state = state,
            input = LocalSimPhysics.AvatarControlInput(
                controlFlags = app.linkpoint.core.net.AgentControl.YAW_NEG,
                clientDrivenYaw = true,
            ),
            colliders = colliders,
            terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
        )
        assertEquals(latchedYaw, afterRightTurn.yaw, 1e-4f)
        assertEquals(0f, afterRightTurn.angularVelZ, 1e-4f)

        val afterFallbackTurn = LocalSimPhysics.step(
            state = afterRightTurn,
            input = LocalSimPhysics.AvatarControlInput(
                controlFlags = app.linkpoint.core.net.AgentControl.TURN_LEFT,
                clientDrivenYaw = false,
            ),
            colliders = colliders,
            terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
        )
        val expectedFallbackYaw = Messages.wrapAngle(latchedYaw + LocalSimPhysics.TURN_RATE_RAD_PER_SEC * LocalSimPhysics.FIXED_DT)
        assertEquals(expectedFallbackYaw, afterFallbackTurn.yaw, 1e-4f)
        assertEquals(LocalSimPhysics.TURN_RATE_RAD_PER_SEC, afterFallbackTurn.angularVelZ, 1e-4f)
    }

    @Test
    fun clientDrivenTurnYawTracksBodyYawWithoutDriftOrReleaseSnap() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-turn-yaw").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "turn-yaw-1"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val target = InetAddress.getByName(login.simIp)

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                var seq = 1

                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun drainUntilQuiet(): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + 3_000L
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                decodeAvatar(p.body)?.let { last = it }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            if (last != null) break
                        }
                    }
                    return last
                }

                fun awaitAvatar(
                    timeoutMs: Long = 2_000L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", drainUntilQuiet() != null)

                // 1. Turning with changing bodyYaw tracks client yaw with zero angular velocity and no drift between packets.
                for (stepYaw in listOf(0.35f, 0.70f, 1.05f)) {
                    sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, stepYaw)
                    val update = awaitAvatar { abs(Messages.wrapAngle(yawOf(it.rotation) - stepYaw)) < 0.02f }
                    assertTrue(
                        "Expected yaw $stepYaw during client-driven turn, got ${update?.let { yawOf(it.rotation) }}",
                        update != null && abs(Messages.wrapAngle(yawOf(update.rotation) - stepYaw)) < 0.02f,
                    )
                    assertEquals("Client-driven turn must emit zero angularVelocity.z", 0f, update!!.angularVelocity.z, 1e-3f)
                }

                // Wait across multiple physics ticks with TURN_LEFT still held and no new AgentUpdate: must not drift.
                val drifted = awaitAvatar(timeoutMs = 200L) { abs(Messages.wrapAngle(yawOf(it.rotation) - 1.05f)) > 0.02f }
                assertTrue(
                    "Client-driven yaw must not drift between packets, got ${drifted?.let { yawOf(it.rotation) }}",
                    drifted == null || abs(Messages.wrapAngle(yawOf(drifted.rotation) - 1.05f)) < 0.02f,
                )

                // Releasing turn flags at the same bodyYaw must not snap or emit a yaw jump.
                sendUpdate(0L, 1.05f)
                val afterRelease = awaitAvatar(timeoutMs = 200L) { true }
                assertTrue(
                    "Releasing turn must not snap yaw, got ${afterRelease?.let { yawOf(it.rotation) }}",
                    afterRelease == null || abs(Messages.wrapAngle(yawOf(afterRelease.rotation) - 1.05f)) < 0.02f,
                )

                // 2. Walking while turning follows the latched client heading (+PI/2 -> +Y) without heading drift.
                val northYaw = (PI / 2.0).toFloat()
                sendUpdate(app.linkpoint.core.net.AgentControl.AT_POS or app.linkpoint.core.net.AgentControl.TURN_LEFT, northYaw)
                val walked = awaitAvatar(timeoutMs = 1_500L) { it.position.y > LocalGridServer.SPAWN_Y + 0.3f }
                assertTrue(
                    "Expected avatar to walk north along latched yaw, got pos=${walked?.position}",
                    walked != null && walked.position.y > LocalGridServer.SPAWN_Y + 0.3f,
                )
                assertEquals(
                    "Walking while turning should keep latched heading",
                    0f,
                    abs(Messages.wrapAngle(yawOf(walked!!.rotation) - northYaw)),
                    0.02f,
                )
                assertEquals("Walking while client-driven turning must emit zero angularVelocity.z", 0f, walked.angularVelocity.z, 1e-3f)
                assertEquals(
                    "Walking north along +PI/2 should not drift laterally in X",
                    LocalGridServer.SPAWN_X,
                    walked.position.x,
                    0.08f,
                )
                sendUpdate(0L, northYaw)
                val _ = awaitAvatar(timeoutMs = 250L) { it.velocity.x == 0f && it.velocity.y == 0f }

                // 3. Wraparound across +PI / -PI while turning tracks smoothly without snapping.
                val nearPosPi = 3.05f
                sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, nearPosPi)
                val posPiObj = awaitAvatar { abs(Messages.wrapAngle(yawOf(it.rotation) - nearPosPi)) < 0.02f }
                assertTrue(
                    "Expected yaw near +PI during turn, got ${posPiObj?.let { yawOf(it.rotation) }}",
                    posPiObj != null && abs(Messages.wrapAngle(yawOf(posPiObj.rotation) - nearPosPi)) < 0.02f,
                )
                assertEquals(0f, posPiObj!!.angularVelocity.z, 1e-3f)

                val nearNegPi = -3.05f
                sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, nearNegPi)
                val negPiObj = awaitAvatar { abs(Messages.wrapAngle(yawOf(it.rotation) - nearNegPi)) < 0.02f }
                assertTrue(
                    "Expected wrapped yaw near -PI during turn, got ${negPiObj?.let { yawOf(it.rotation) }}",
                    negPiObj != null && abs(Messages.wrapAngle(yawOf(negPiObj.rotation) - nearNegPi)) < 0.02f,
                )
                assertEquals(0f, negPiObj!!.angularVelocity.z, 1e-3f)

                sendUpdate(0L, nearNegPi)
                val postWrapRelease = awaitAvatar(timeoutMs = 200L) { true }
                assertTrue(
                    "Releasing after +PI/-PI wrap must not snap yaw, got ${postWrapRelease?.let { yawOf(it.rotation) }}",
                    postWrapRelease == null || abs(Messages.wrapAngle(yawOf(postWrapRelease.rotation) - nearNegPi)) < 0.02f,
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun constantBodyYawWithTurnFlagsFallsBackToFixedRateTurning() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-fallback-turn").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Grace Resident", "local", deviceId = "fallback-turn-1"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val target = InetAddress.getByName(login.simIp)

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                var seq = 1

                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun drainUntilQuiet(): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + 3_000L
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                decodeAvatar(p.body)?.let { last = it }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            if (last != null) break
                        }
                    }
                    return last
                }

                fun awaitAvatar(
                    timeoutMs: Long = 2_000L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", drainUntilQuiet() != null)

                // Send TURN_LEFT with constant bodyYaw = 0f; server must integrate yaw at TURN_RATE_RAD_PER_SEC.
                sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, 0f)
                val firstIntegrated = awaitAvatar { yawOf(it.rotation) > 0.15f }
                assertTrue(
                    "Expected fixed-rate yaw integration > 0.15 rad, got ${firstIntegrated?.let { yawOf(it.rotation) }}",
                    firstIntegrated != null && yawOf(firstIntegrated.rotation) > 0.15f,
                )
                assertEquals(
                    "Fallback turning should emit TURN_RATE_RAD_PER_SEC angularVelocity.z",
                    LocalSimPhysics.TURN_RATE_RAD_PER_SEC,
                    firstIntegrated!!.angularVelocity.z,
                    0.05f,
                )

                // Sending another packet with the same constant bodyYaw = 0f must not reset integrated yaw.
                val yawBeforeRepeat = yawOf(firstIntegrated.rotation)
                sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, 0f)
                val continued = awaitAvatar { yawOf(it.rotation) > yawBeforeRepeat + 0.1f }
                assertTrue(
                    "Expected continued fixed-rate turning past $yawBeforeRepeat, got ${continued?.let { yawOf(it.rotation) }}",
                    continued != null && yawOf(continued.rotation) > yawBeforeRepeat + 0.1f,
                )

                // Release turn with constant bodyYaw = 0f: angular velocity drops to 0 and yaw stays rotated.
                sendUpdate(0L, 0f)
                val stopped = awaitAvatar { abs(it.angularVelocity.z) < 1e-3f }
                assertTrue(
                    "Expected angularVelocity.z to return to 0 on release, got ${stopped?.angularVelocity?.z}",
                    stopped != null && abs(stopped.angularVelocity.z) < 1e-3f,
                )
                assertTrue(
                    "Releasing constant-yaw turn must keep integrated yaw instead of snapping to 0f",
                    yawOf(stopped!!.rotation) > yawBeforeRepeat,
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importedOarPrimsUpdatePhysicsColliders() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-oar-collision").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            // Import an OAR with a wall at x=131 (minX=130), closer than starter East Pillar (x=134, minX=133).
            val oarBytes = ByteArrayOutputStream()
            val _ = LocalGridOarCodec.exportOar(
                regionName = "OAR Collision Region",
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "Imported Wall",
                        x = 131f,
                        y = 128f,
                        z = LocalGridServer.TERRAIN_HEIGHT + 1.5f,
                        sx = 2f,
                        sy = 2f,
                        sz = 3f,
                    ),
                ),
                output = oarBytes,
            )
            val importResult = server.importOar(ByteArrayInputStream(oarBytes.toByteArray()))
            assertEquals(1, importResult.prims.size)

            val login = LoginClient.login(http, LoginRequest(grid, "Walker Resident", "local", deviceId = "oar-coll"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val target = InetAddress.getByName(login.simIp)

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                var seq = 1
                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))

                val buf = ByteArray(65_507)
                var spawned = false
                val initDeadline = System.currentTimeMillis() + 3_000L
                while (System.currentTimeMillis() < initDeadline) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate &&
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .any { it.obj.fullId == aid }
                        ) {
                            spawned = true
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        if (spawned) break
                    }
                }
                assertTrue("Initial spawn missing", spawned)

                // Walk East (+X) into the imported OAR wall at minX = 130f.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = LocalGridServer.SPAWN_X,
                        cameraY = LocalGridServer.SPAWN_Y,
                        cameraZ = LocalGridServer.SPAWN_Z,
                        controlFlags = app.linkpoint.core.net.AgentControl.AT_POS,
                        bodyYaw = 0f,
                    ),
                )
                delay(1_200L)
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = LocalGridServer.SPAWN_X,
                        cameraY = LocalGridServer.SPAWN_Y,
                        cameraZ = LocalGridServer.SPAWN_Z,
                        controlFlags = 0L,
                        bodyYaw = 0f,
                    ),
                )
                delay(150L)

                var latestX = LocalGridServer.SPAWN_X
                val drainDeadline = System.currentTimeMillis() + 500L
                while (System.currentTimeMillis() < drainDeadline) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.let { latestX = it.obj.position.x }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        break
                    }
                }

                val expectedStopX = 130f - LocalSimPhysics.AVATAR_RADIUS
                assertEquals(
                    "Avatar should stop at imported OAR prim face ($expectedStopX), not walk through to starter prim",
                    expectedStopX,
                    latestX,
                    0.05f,
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionSitsOnImportedOarPrimAndRejectsReplacedStarterPrim(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-oar-sit").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val notices = session.notices.recordIn(scope)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "oar-sit"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val starterPrim2Id = UUID(0x1234, 2L)
            val _ =
                session.scene.awaitSceneValue(what = "own avatar and starter prim 2 in scene") { scene ->
                    if (scene.findByFullId(agentId) != null && scene.findByFullId(starterPrim2Id) != null) true else null
                }

            // Import an OAR that replaces the starter prims with a custom seat prim.
            val oarBytes = ByteArrayOutputStream()
            val _ = LocalGridOarCodec.exportOar(
                regionName = "OAR Sit Region",
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "Imported Bench",
                        x = 132f,
                        y = 128f,
                        z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                        sx = 2f,
                        sy = 2f,
                        sz = 2f,
                    ),
                ),
                output = oarBytes,
            )
            val importResult = server.importOar(ByteArrayInputStream(oarBytes.toByteArray()))
            val importedPrim = importResult.prims.single()
            val importedPrimId = UUID(0x1234, importedPrim.localId)

            val _ =
                session.scene.awaitSceneValue(what = "imported OAR prim in scene") { scene ->
                    scene.findByFullId(importedPrimId)
                }

            // Sitting on the replaced starter prim must now be rejected.
            assertTrue(session.sitOn(starterPrim2Id))
            val _ =
                notices.awaitStateValue(timeoutMs = 3_000L, what = "sit rejection notice for replaced starter prim") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .firstOrNull { it.text.contains("Unable to sit on target object") }
                }
            assertFalse(session.isSeated.value)
            assertEquals(0L, session.scene.findByFullId(agentId)?.parentId)

            // Sitting on the imported OAR prim must succeed and standing up restores parentId == 0.
            assertTrue(session.sitOn(importedPrimId))
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "seated on imported OAR prim") {
                val me = session.scene.findByFullId(agentId)
                session.isSeated.value && !session.isGroundSitting.value && me?.parentId == importedPrim.localId
            }

            assertTrue(session.standUp())
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "stood up from imported OAR prim") {
                val me = session.scene.findByFullId(agentId)
                !session.isSeated.value && !session.isGroundSitting.value && me?.parentId == 0L
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpInventoryHandlersRequireVerifiedPeerAndRejectBogusOrTruncatedPackets() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-inv-auth").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "inv-auth"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val rootFolderId = UUID.fromString(login.inventoryRootId)
            val target = InetAddress.getByName(login.simIp)

            DatagramSocket().use { socket ->
                socket.soTimeout = 1_500
                var seq = 1
                fun sendMsg(message: Outgoing): Int {
                    val sentSeq = seq++
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(sentSeq, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                    return sentSeq
                }
                fun sendRaw(msgId: Int, body: ByteArray, reliable: Boolean = true): Int {
                    val sentSeq = seq++
                    val flags = if (reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(sentSeq, flags, msgId, body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                    return sentSeq
                }

                val buf = ByteArray(65_507)
                fun awaitPacketAck(expectedSeq: Int) {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.PacketAck) {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                if (r.u32().toInt() == expectedSeq) return
                            }
                        }
                    }
                    throw AssertionError("Timed out waiting for PacketAck($expectedSeq)")
                }

                fun awaitInventoryDescendents(expectedFolderId: UUID): Incoming.InventoryDescendents {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.InventoryDescendents) {
                            val decoded = Messages.parse(p.messageId, p.body) as Incoming.InventoryDescendents
                            if (decoded.folderId == expectedFolderId) return decoded
                        }
                    }
                    throw AssertionError("Timed out waiting for InventoryDescendents($expectedFolderId)")
                }

                // 1. Establish legitimate UDP circuit.
                val circuitSeq = sendMsg(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
                awaitPacketAck(circuitSeq)

                // Read baseline root and Notecards folders with valid credentials.
                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, rootFolderId, ownerId = agentId))
                val baselineRoot = awaitInventoryDescendents(rootFolderId)
                val notecardsFolder = baselineRoot.folders.first { it.name == "Notecards" }
                val spoofTargetFolderId = UUID.randomUUID()

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val baselineNotecards = awaitInventoryDescendents(notecardsFolder.id)
                val starterNote = baselineNotecards.items.first { it.name == "Welcome" }

                // Drain any pending PacketAcks from the baseline fetches using a StartPingCheck fence.
                val _ = sendMsg(Messages.startPingCheck(pingId = 11))
                val preFenceDeadline = System.currentTimeMillis() + 3_000L
                var preFenceAcked = false
                while (System.currentTimeMillis() < preFenceDeadline && !preFenceAcked) {
                    val dp = DatagramPacket(buf, buf.size)
                    socket.receive(dp)
                    val p = PacketCodec.decode(buf, dp.length)
                    if (p.messageId == Msg.CompletePingCheck && p.body.isNotEmpty() && (p.body[0].toInt() and 0xFF) == 11) {
                        preFenceAcked = true
                    }
                }
                assertTrue("StartPingCheck must still answer CompletePingCheck", preFenceAcked)

                // 2. Send all ten UDP inventory messages with bogus AgentID/SessionID, plus truncated and unknown packets.
                val bogusAgentId = UUID.randomUUID()
                val bogusSessionId = UUID.randomUUID()
                val canaryFolderId = UUID.randomUUID()

                val rejectedSeqs = mutableSetOf<Int>()
                rejectedSeqs += sendMsg(Messages.createInventoryFolder(bogusAgentId, bogusSessionId, canaryFolderId, rootFolderId, "CANARY_UNVERIFIED_FOLDER"))
                rejectedSeqs += sendMsg(Messages.createInventoryFolder(agentId, bogusSessionId, UUID.randomUUID(), rootFolderId, "CANARY_WRONG_SESSION"))
                rejectedSeqs += sendMsg(Messages.createInventoryFolder(bogusAgentId, sessionId, UUID.randomUUID(), rootFolderId, "CANARY_WRONG_AGENT"))
                rejectedSeqs += sendMsg(Messages.updateInventoryFolder(bogusAgentId, bogusSessionId, notecardsFolder.id, rootFolderId, "RENAMED_BY_SPOOF"))
                rejectedSeqs += sendMsg(Messages.moveInventoryFolder(bogusAgentId, bogusSessionId, notecardsFolder.id, spoofTargetFolderId))
                rejectedSeqs += sendMsg(Messages.removeInventoryFolder(bogusAgentId, bogusSessionId, notecardsFolder.id))
                rejectedSeqs += sendMsg(Messages.purgeInventoryDescendents(bogusAgentId, bogusSessionId, notecardsFolder.id))
                rejectedSeqs += sendMsg(
                    Messages.createInventoryItem(
                        agentId = bogusAgentId,
                        sessionId = bogusSessionId,
                        folderId = notecardsFolder.id,
                        transactionId = UUID.randomUUID(),
                        callbackId = 88_001L,
                        nextOwnerMask = app.linkpoint.core.model.InventoryItem.PERM_ALL,
                        assetType = 7,
                        invType = 7,
                        wearableType = 0,
                        name = "CREATED_BY_SPOOF",
                        description = "spoof",
                    ),
                )
                rejectedSeqs += sendMsg(Messages.moveInventoryItem(bogusAgentId, bogusSessionId, starterNote.id, spoofTargetFolderId, "MOVED_BY_SPOOF"))
                rejectedSeqs += sendMsg(
                    Messages.updateInventoryItem(
                        agentId = bogusAgentId,
                        sessionId = bogusSessionId,
                        item = starterNote.copy(name = "UPDATED_BY_SPOOF"),
                    ),
                )
                rejectedSeqs += sendMsg(Messages.copyInventoryItem(bogusAgentId, bogusSessionId, starterNote.id, notecardsFolder.id, "COPIED_BY_SPOOF"))
                rejectedSeqs += sendMsg(Messages.removeInventoryItem(bogusAgentId, bogusSessionId, starterNote.id))
                rejectedSeqs += sendMsg(
                    Messages.linkInventoryItem(
                        agentId = bogusAgentId,
                        sessionId = bogusSessionId,
                        folderId = notecardsFolder.id,
                        oldItemId = starterNote.id,
                        assetType = 24,
                        invType = 7,
                        name = "LINKED_BY_SPOOF",
                    ),
                )
                rejectedSeqs += sendMsg(Messages.fetchInventoryDescendents(bogusAgentId, bogusSessionId, rootFolderId, ownerId = agentId))
                rejectedSeqs += sendMsg(
                    Messages.fetchInventoryDescendents(
                        agentId = bogusAgentId,
                        sessionId = bogusSessionId,
                        folderId = LocalGridServer.LIBRARY_ROOT_ID,
                        ownerId = LocalGridServer.LIBRARY_OWNER_ID,
                    ),
                )
                // Truncated payloads (< 32 bytes) must drop cleanly without PacketAck or crashing serveUdp.
                rejectedSeqs += sendRaw(Msg.CreateInventoryFolder, ByteArray(0))
                rejectedSeqs += sendRaw(Msg.UpdateInventoryItem, ByteArray(16))
                rejectedSeqs += sendRaw(Msg.FetchInventoryDescendents, ByteArray(16))
                // Unknown/unhandled message ID must be dropped by else -> null without PacketAck.
                rejectedSeqs += sendRaw(Msg.EstateCovenantRequest, ByteArray(32))

                // Use StartPingCheck as a FIFO fence: every preceding packet has been processed once CompletePingCheck arrives.
                val _ = sendMsg(Messages.startPingCheck(pingId = 42))
                val fenceDeadline = System.currentTimeMillis() + 3_000L
                var sawFenceReply = false
                val unexpectedAcks = mutableListOf<Int>()
                var sawUnexpectedInventoryReply = false
                while (System.currentTimeMillis() < fenceDeadline && !sawFenceReply) {
                    val dp = DatagramPacket(buf, buf.size)
                    socket.receive(dp)
                    val p = PacketCodec.decode(buf, dp.length)
                    when (p.messageId) {
                        Msg.PacketAck -> {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                val acked = r.u32().toInt()
                                if (acked in rejectedSeqs) unexpectedAcks += acked
                            }
                        }

                        Msg.InventoryDescendents -> sawUnexpectedInventoryReply = true

                        Msg.CompletePingCheck -> {
                            if (p.body.isNotEmpty() && (p.body[0].toInt() and 0xFF) == 42) {
                                sawFenceReply = true
                            }
                        }
                    }
                }
                assertTrue("Expected CompletePingCheck(42) after rejected packets", sawFenceReply)
                assertEquals("Rejected inventory/truncated/unknown packets must not receive PacketAck", emptyList<Int>(), unexpectedAcks)
                assertFalse("Unverified FetchInventoryDescendents must not receive InventoryDescendents reply", sawUnexpectedInventoryReply)

                // 3. Legitimate CreateInventoryFolder and FetchInventoryDescendents still succeed.
                val validFolderId = UUID.randomUUID()
                val validCreateSeq = sendMsg(Messages.createInventoryFolder(agentId, sessionId, validFolderId, rootFolderId, "Legit Folder"))
                awaitPacketAck(validCreateSeq)

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, rootFolderId, ownerId = agentId))
                val afterRoot = awaitInventoryDescendents(rootFolderId)
                assertTrue("Legitimate folder should be created", afterRoot.folders.any { it.id == validFolderId && it.name == "Legit Folder" })
                assertFalse("Bogus canary folder must not exist", afterRoot.folders.any { it.id == canaryFolderId || it.name.startsWith("CANARY_") })
                assertTrue("Notecards folder must remain unmutated in root", afterRoot.folders.any { it.id == notecardsFolder.id && it.name == "Notecards" })

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val afterNotecards = awaitInventoryDescendents(notecardsFolder.id)
                assertEquals(
                    "Notecards items must be unchanged after spoofed mutations",
                    baselineNotecards.items.map { it.id to it.name }.toSet(),
                    afterNotecards.items.map { it.id to it.name }.toSet(),
                )

                // Legitimate library FetchInventoryDescendents with valid caller AgentID/SessionID still succeeds.
                val _ = sendMsg(
                    Messages.fetchInventoryDescendents(
                        agentId = agentId,
                        sessionId = sessionId,
                        folderId = LocalGridServer.LIBRARY_ROOT_ID,
                        ownerId = LocalGridServer.LIBRARY_OWNER_ID,
                    ),
                )
                val libraryDescendents = awaitInventoryDescendents(LocalGridServer.LIBRARY_ROOT_ID)
                assertEquals(LocalGridServer.LIBRARY_OWNER_ID, libraryDescendents.ownerId)
                assertTrue("Library root should still return folders for verified caller", libraryDescendents.folders.isNotEmpty())
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun seatedAvatarReportsWorldCoordsAnimAndClearsOnStandUp() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-sit-world-coords").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Sit Tester", "local", deviceId = "test-device"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                val sid = UUID.fromString(result.sessionId)
                val aid = UUID.fromString(result.agentId)
                var seq = 0
                fun sendMsg(msg: app.linkpoint.core.net.Outgoing) {
                    val bytes = PacketCodec.encode(++seq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }

                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                val buf = ByteArray(65_507)
                var sawInitialAvatar = false
                val initDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < initDeadline && !sawInitialAvatar) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            sawInitialAvatar = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .any { it.obj.fullId == aid && it.obj.parentId == 0L }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected initial ObjectUpdate for avatar", sawInitialAvatar)

                // 1. Sit on Prim 2 (height 3m, center (134, 128, 25.5)).
                val prim2Id = UUID(0x1234, 2L)
                sendMsg(Messages.agentRequestSit(aid, sid, prim2Id))
                sendMsg(Messages.agentSit(aid, sid))

                var sitResponse: app.linkpoint.core.net.Incoming.AvatarSitResponse? = null
                var seatedObj: app.linkpoint.core.scene.SimObject? = null
                var seatedAnim: app.linkpoint.core.net.Incoming.AvatarAnimation? = null
                val sitDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < sitDeadline && (sitResponse == null || seatedObj == null || seatedAnim == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.AvatarSitResponse -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? app.linkpoint.core.net.Incoming.AvatarSitResponse
                                if (parsed?.targetId == prim2Id) sitResponse = parsed
                            }

                            Msg.ObjectUpdate -> {
                                ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .map { it.obj }
                                    .firstOrNull { it.fullId == aid && it.parentId == 2L }
                                    ?.let { seatedObj = it }
                            }

                            Msg.AvatarAnimation -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? app.linkpoint.core.net.Incoming.AvatarAnimation
                                if (parsed != null && parsed.avatarId == aid && AvatarAnimations.PRIM_SIT_ID in parsed.animations) {
                                    seatedAnim = parsed
                                }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val resp = requireNotNull(sitResponse) { "Expected AvatarSitResponse for Prim 2" }
                assertEquals(2.0f, resp.sitPosition.z, 1e-4f)
                val obj = requireNotNull(seatedObj) { "Expected ObjectUpdate with parentId == 2 after AgentSit" }
                assertEquals(2L, obj.parentId)
                assertEquals(0f, obj.position.x, 1e-4f)
                assertEquals(0f, obj.position.y, 1e-4f)
                assertEquals(2.0f, obj.position.z, 1e-4f)
                assertTrue("Expected AvatarAnimation with ANIM_AGENT_SIT", seatedAnim != null)

                // 2. ChatFromSimulator and MapItemReply(AGENT_LOCATIONS) must report Prim 2 world coordinates.
                sendMsg(Messages.chatFromViewer(aid, sid, "Seated hello", 1, 0))
                val regionHandle = ((LocalGridServer.REGION_X.toLong() * 256L) shl 32) or
                    ((LocalGridServer.REGION_Y.toLong() * 256L) and 0xFFFFFFFFL)
                sendMsg(Messages.mapItemRequest(aid, sid, app.linkpoint.core.net.MapItemType.AGENT_LOCATIONS, regionHandle))

                var chatPos: FloatArray? = null
                var mapItem: app.linkpoint.core.net.MapItemInfo? = null
                val queryDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < queryDeadline && (chatPos == null || mapItem == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.ChatFromSimulator -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? app.linkpoint.core.net.Incoming.ChatFromSimulator
                                if (parsed?.message == "Seated hello") chatPos = parsed.position
                            }

                            Msg.MapItemReply -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? app.linkpoint.core.net.Incoming.MapItems
                                if (parsed?.itemType == app.linkpoint.core.net.MapItemType.AGENT_LOCATIONS) {
                                    mapItem = parsed.items.firstOrNull { it.id == aid }
                                }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val pos = requireNotNull(chatPos) { "Expected ChatFromSimulator while seated" }
                assertEquals(134f, pos[0], 0.05f)
                assertEquals(128f, pos[1], 0.05f)
                assertEquals(27.5f, pos[2], 0.05f)
                val agentMapItem = requireNotNull(mapItem) { "Expected MapItemReply(AGENT_LOCATIONS) entry for seated avatar" }
                assertEquals(LocalGridServer.REGION_X.toLong() * 256L + 134L, agentMapItem.globalX)
                assertEquals(LocalGridServer.REGION_Y.toLong() * 256L + 128L, agentMapItem.globalY)

                // 3. Stand up clears sit animation and restores parentId == 0.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                        bodyYaw = 0f,
                    ),
                )
                var clearedAnim = false
                var stoodObj: app.linkpoint.core.scene.SimObject? = null
                val standDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < standDeadline && (!clearedAnim || stoodObj == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.AvatarAnimation -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? app.linkpoint.core.net.Incoming.AvatarAnimation
                                if (parsed != null && parsed.avatarId == aid && parsed.animations == listOf(AvatarAnimations.STAND_ID)) {
                                    clearedAnim = true
                                }
                            }

                            Msg.ObjectUpdate -> {
                                ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .map { it.obj }
                                    .firstOrNull { it.fullId == aid && it.parentId == 0L }
                                    ?.let { stoodObj = it }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected AvatarAnimation clearing sit animation on STAND_UP", clearedAnim)
                assertTrue("Expected ObjectUpdate restoring parentId == 0 on STAND_UP", stoodObj != null)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun elevatedPlatformGroundingEncodesPrimSupportPlaneInObjectUpdate() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-platform-grounding").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Platform Tester", "local", deviceId = "test-device"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                val sid = UUID.fromString(result.sessionId)
                val aid = UUID.fromString(result.agentId)
                var seq = 0
                fun sendMsg(msg: app.linkpoint.core.net.Outgoing) {
                    val bytes = PacketCodec.encode(++seq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }

                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                val buf = ByteArray(65_507)
                fun parseCollisionPlane(body: ByteArray): FloatArray? {
                    val r = WireReader(body)
                    r.u64()
                    r.u16()
                    val count = r.u8()
                    repeat(count) {
                        r.u32()
                        r.u8()
                        val fullId = r.uuid()
                        r.u32()
                        r.u8()
                        r.u8()
                        r.u8()
                        r.vec3()
                        val motion = r.bin1()
                        if (fullId == aid && motion.size == 76) {
                            val mr = WireReader(motion)
                            return floatArrayOf(mr.f32(), mr.f32(), mr.f32(), mr.f32())
                        }
                        return null
                    }
                    return null
                }

                // 1. Fly up above West Platform (localId = 3, center (122, 128, 25), top = 26.0m).
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.UP_POS,
                        bodyYaw = 0f,
                    ),
                )
                var currentZ = LocalGridServer.SPAWN_Z
                val riseDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < riseDeadline && currentZ < 27.5f) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.let { currentZ = it.obj.position.z }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Avatar should rise above West Platform top", currentZ >= 27.5f)

                // 2. Fly west (-X) over West Platform center (x = 122, y = 128).
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = currentZ,
                        controlFlags = app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.AT_POS,
                        bodyYaw = kotlin.math.PI.toFloat(),
                    ),
                )
                var currentX = LocalGridServer.SPAWN_X
                val moveDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < moveDeadline && currentX > 122.5f) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.let { currentX = it.obj.position.x }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Avatar should reach West Platform X footprint (<= 122.5), got $currentX", currentX <= 122.5f)

                // 3. Stop flying and land on West Platform; verify collision plane (0, 0, 1, -26.0).
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = currentX,
                        cameraY = 128f,
                        cameraZ = currentZ,
                        controlFlags = 0L,
                        bodyYaw = kotlin.math.PI.toFloat(),
                    ),
                )
                var landedOnPlatform = false
                var platformPlane: FloatArray? = null
                val landDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < landDeadline && (!landedOnPlatform || platformPlane == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val plane = parseCollisionPlane(p.body)
                            val obj = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .firstOrNull { it.obj.fullId == aid }
                                ?.obj
                            if (obj != null && abs(obj.position.z - 27.0f) < 0.05f) {
                                landedOnPlatform = true
                                if (plane != null) platformPlane = plane
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Avatar should land on West Platform top at z == 27.0m", landedOnPlatform)
                val plane = requireNotNull(platformPlane) { "Expected ObjectUpdate collision plane on West Platform" }
                assertEquals(0f, plane[0], 1e-3f)
                assertEquals(0f, plane[1], 1e-3f)
                assertEquals(1f, plane[2], 1e-3f)
                assertEquals(-26.0f, plane[3], 1e-3f)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun teleportLocationRequestMovesAvatarAndClampsBounds() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-tp-location").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "TP Walker", "local", deviceId = "tp-loc"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                val sid = UUID.fromString(result.sessionId)
                val aid = UUID.fromString(result.agentId)
                var seq = 0
                fun sendMsg(msg: Outgoing): Int {
                    val sentSeq = ++seq
                    val bytes = PacketCodec.encode(sentSeq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                    return sentSeq
                }

                val _ = sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                val _ = sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                val buf = ByteArray(65_507)
                var sawInitial = false
                val initDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < initDeadline && !sawInitial) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            sawInitial = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .any { it.obj.fullId == aid }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected initial ObjectUpdate for avatar", sawInitial)

                // 1. Same-region teleport to open coordinates.
                val tpSeq = sendMsg(
                    Messages.teleportLocationRequest(
                        aid,
                        sid,
                        LocalGridServer.LOCAL_REGION_HANDLE,
                        180f,
                        190f,
                        40f,
                    ),
                )
                var acked = false
                var arrived: Incoming.TeleportLocal? = null
                var updatedObj: app.linkpoint.core.scene.SimObject? = null
                val tpDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < tpDeadline && (!acked || arrived == null || updatedObj == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.PacketAck -> {
                                val r = WireReader(p.body)
                                repeat(r.u8()) {
                                    if (r.u32().toInt() == tpSeq) acked = true
                                }
                            }

                            Msg.TeleportLocal -> {
                                arrived = Messages.parse(p.messageId, p.body) as? Incoming.TeleportLocal
                            }

                            Msg.ObjectUpdate -> {
                                ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .map { it.obj }
                                    .firstOrNull { it.fullId == aid && abs(it.position.x - 180f) < 0.05f && abs(it.position.y - 190f) < 0.05f }
                                    ?.let { updatedObj = it }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected PacketAck for TeleportLocationRequest", acked)
                val tpLocal = requireNotNull(arrived) { "Expected TeleportLocal reply" }
                assertEquals(180f, tpLocal.position[0], 1e-3f)
                assertEquals(190f, tpLocal.position[1], 1e-3f)
                assertEquals(40f, tpLocal.position[2], 1e-3f)
                assertTrue("Expected ObjectUpdate at teleport destination", updatedObj != null)

                // 2. Out-of-bounds coordinates clamp cleanly to region limits and terrain floor.
                val _ = sendMsg(
                    Messages.teleportLocationRequest(
                        aid,
                        sid,
                        LocalGridServer.LOCAL_REGION_HANDLE,
                        999f,
                        -50f,
                        5f,
                    ),
                )
                var clamped: Incoming.TeleportLocal? = null
                val clampDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < clampDeadline && clamped == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.TeleportLocal) {
                            clamped = Messages.parse(p.messageId, p.body) as? Incoming.TeleportLocal
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val clampedTp = requireNotNull(clamped) { "Expected TeleportLocal for clamped destination" }
                assertEquals(LocalSimPhysics.REGION_MAX, clampedTp.position[0], 1e-3f)
                assertEquals(LocalSimPhysics.REGION_MIN, clampedTp.position[1], 1e-3f)
                assertEquals(LocalGridServer.SPAWN_Z, clampedTp.position[2], 1e-3f)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionLocalAndHomeTeleportsCompleteWithoutTimeout(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-session-tp").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "tp-session"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val _ = session.scene.awaitSceneValue(what = "own avatar in scene") { it.findByFullId(agentId) }

            // 1. Fast local teleport completes and updates agentPosition.
            assertTrue(session.teleportLocal(175f, 165f, 25f))
            val arrivedLocal = session.agentPosition.awaitStateValue(timeoutMs = 3_000L, what = "teleportLocal arrival") { pos ->
                pos?.takeIf { abs(it.x - 175f) < 0.1f && abs(it.y - 165f) < 0.1f }
            }
            assertEquals(175f, arrivedLocal.x, 0.1f)
            assertEquals(165f, arrivedLocal.y, 0.1f)

            // 2. Same-region teleportByRegionHandle completes and clears teleportSession.
            session.teleportByRegionHandle(LocalGridServer.LOCAL_REGION_HANDLE, 90f, 110f, 25f, LocalGridServer.REGION_NAME)
            val arrivedHandle = session.agentPosition.awaitStateValue(timeoutMs = 3_000L, what = "teleportByRegionHandle arrival") { pos ->
                pos?.takeIf { abs(it.x - 90f) < 0.1f && abs(it.y - 110f) < 0.1f }
            }
            assertEquals(90f, arrivedHandle.x, 0.1f)
            assertEquals(110f, arrivedHandle.y, 0.1f)
            val _ = session.teleportSession.awaitStateValue(timeoutMs = 3_000L, what = "teleportSession cleared") { st ->
                if (st == null) true else null
            }

            // 3. Teleport Home returns immediately to default spawn (SPAWN_X, SPAWN_Y, SPAWN_Z).
            session.teleportHome()
            val arrivedHome = session.agentPosition.awaitStateValue(timeoutMs = 3_000L, what = "teleportHome arrival") { pos ->
                pos?.takeIf {
                    abs(it.x - LocalGridServer.SPAWN_X) < 0.1f &&
                        abs(it.y - LocalGridServer.SPAWN_Y) < 0.1f &&
                        abs(it.z - LocalGridServer.SPAWN_Z) < 0.1f
                }
            }
            assertEquals(LocalGridServer.SPAWN_X, arrivedHome.x, 0.1f)
            assertEquals(LocalGridServer.SPAWN_Y, arrivedHome.y, 0.1f)
            assertEquals(LocalGridServer.SPAWN_Z, arrivedHome.z, 0.1f)
            val _ = session.teleportSession.awaitStateValue(timeoutMs = 3_000L, what = "home teleportSession cleared") { st ->
                if (st == null) true else null
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun teleportWhileSeatedUnseatsAvatarAndBroadcastsToVisitors() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-tp-seated").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val sitterLogin = LoginClient.login(http, LoginRequest(grid, "Sitter Resident", "local", deviceId = "tp-sit-1"))
            val visitorLogin = LoginClient.login(http, LoginRequest(grid, "Visitor Resident", "local", deviceId = "tp-sit-2"))
            val sitterId = UUID.fromString(sitterLogin.agentId)
            val sitterSid = UUID.fromString(sitterLogin.sessionId)
            val visitorId = UUID.fromString(visitorLogin.agentId)
            val visitorSid = UUID.fromString(visitorLogin.sessionId)

            DatagramSocket().use { sitterSock ->
                DatagramSocket().use { visitorSock ->
                    sitterSock.soTimeout = 100
                    visitorSock.soTimeout = 100
                    val _ = runCatching { sitterSock.receiveBufferSize = 512 * 1024 }
                    val _ = runCatching { visitorSock.receiveBufferSize = 512 * 1024 }
                    val target = InetAddress.getByName(sitterLogin.simIp)
                    var sitterSeq = 0
                    var visitorSeq = 0
                    fun sendSitter(msg: Outgoing) {
                        val bytes = PacketCodec.encode(++sitterSeq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                        sitterSock.send(DatagramPacket(bytes, bytes.size, target, sitterLogin.simPort))
                    }
                    fun sendVisitor(msg: Outgoing) {
                        val bytes = PacketCodec.encode(++visitorSeq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                        visitorSock.send(DatagramPacket(bytes, bytes.size, target, visitorLogin.simPort))
                    }

                    sendSitter(Messages.useCircuitCode(sitterLogin.circuitCode, sitterSid, sitterId))
                    sendSitter(Messages.completeAgentMovement(sitterId, sitterSid, sitterLogin.circuitCode))
                    sendVisitor(Messages.useCircuitCode(visitorLogin.circuitCode, visitorSid, visitorId))
                    sendVisitor(Messages.completeAgentMovement(visitorId, visitorSid, visitorLogin.circuitCode))

                    val buf = ByteArray(65_507)
                    // Wait until visitor sees sitter initially.
                    var visitorSawSitter = false
                    val joinDeadline = System.currentTimeMillis() + 2_000
                    while (System.currentTimeMillis() < joinDeadline && !visitorSawSitter) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            visitorSock.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                visitorSawSitter = ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .any { it.obj.fullId == sitterId }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Visitor should see sitter initially", visitorSawSitter)

                    // Sit on Prim 2.
                    val prim2Id = UUID(0x1234, 2L)
                    sendSitter(Messages.agentRequestSit(sitterId, sitterSid, prim2Id))
                    sendSitter(Messages.agentSit(sitterId, sitterSid))
                    var sitterSeated = false
                    val sitDeadline = System.currentTimeMillis() + 2_000
                    while (System.currentTimeMillis() < sitDeadline && !sitterSeated) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            sitterSock.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                sitterSeated = ObjectDecoder.decode(p.messageId, p.body)
                                    .filterIsInstance<ObjectChange.Full>()
                                    .any { it.obj.fullId == sitterId && it.obj.parentId == 2L }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Sitter should be seated on Prim 2", sitterSeated)

                    // Teleport while seated to (150, 160, 25).
                    sendSitter(
                        Messages.teleportLocationRequest(
                            sitterId,
                            sitterSid,
                            LocalGridServer.LOCAL_REGION_HANDLE,
                            150f,
                            160f,
                            25f,
                        ),
                    )

                    var sitterTpLocal: Incoming.TeleportLocal? = null
                    var sitterUnseatedObj = false
                    var sitterClearedAnim = false
                    val sitterDeadline = System.currentTimeMillis() + 2_000
                    while (System.currentTimeMillis() < sitterDeadline && (sitterTpLocal == null || !sitterUnseatedObj || !sitterClearedAnim)) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            sitterSock.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            when (p.messageId) {
                                Msg.TeleportLocal -> {
                                    sitterTpLocal = Messages.parse(p.messageId, p.body) as? Incoming.TeleportLocal
                                }

                                Msg.ObjectUpdate -> {
                                    if (ObjectDecoder.decode(p.messageId, p.body)
                                            .filterIsInstance<ObjectChange.Full>()
                                            .any {
                                                it.obj.fullId == sitterId &&
                                                    it.obj.parentId == 0L &&
                                                    abs(it.obj.position.x - 150f) < 0.05f &&
                                                    abs(it.obj.position.y - 160f) < 0.05f
                                            }
                                    ) {
                                        sitterUnseatedObj = true
                                    }
                                }

                                Msg.AvatarAnimation -> {
                                    val anim = Messages.parse(p.messageId, p.body) as? Incoming.AvatarAnimation
                                    if (anim != null && anim.avatarId == sitterId && anim.animations == listOf(AvatarAnimations.STAND_ID)) {
                                        sitterClearedAnim = true
                                    }
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Expected TeleportLocal for seated sitter", sitterTpLocal != null)
                    assertTrue("Expected unseated ObjectUpdate for sitter at destination", sitterUnseatedObj)
                    assertTrue("Expected cleared AvatarAnimation for sitter", sitterClearedAnim)

                    var visitorSawUnseated = false
                    var visitorSawClearedAnim = false
                    val visitorDeadline = System.currentTimeMillis() + 2_000
                    while (System.currentTimeMillis() < visitorDeadline && (!visitorSawUnseated || !visitorSawClearedAnim)) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            visitorSock.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            when (p.messageId) {
                                Msg.ObjectUpdate -> {
                                    if (ObjectDecoder.decode(p.messageId, p.body)
                                            .filterIsInstance<ObjectChange.Full>()
                                            .any {
                                                it.obj.fullId == sitterId &&
                                                    it.obj.parentId == 0L &&
                                                    abs(it.obj.position.x - 150f) < 0.05f &&
                                                    abs(it.obj.position.y - 160f) < 0.05f
                                            }
                                    ) {
                                        visitorSawUnseated = true
                                    }
                                }

                                Msg.AvatarAnimation -> {
                                    val anim = Messages.parse(p.messageId, p.body) as? Incoming.AvatarAnimation
                                    if (anim != null && anim.avatarId == sitterId && anim.animations == listOf(AvatarAnimations.STAND_ID)) {
                                        visitorSawClearedAnim = true
                                    }
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    assertTrue("Visitor should receive unseated ObjectUpdate at new position", visitorSawUnseated)
                    assertTrue("Visitor should receive cleared sit AvatarAnimation", visitorSawClearedAnim)
                }
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun teleportIntoSceneColliderNudgesLandingClearOfColliders() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-tp-collider").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Collider Tester", "local", deviceId = "tp-col"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                val sid = UUID.fromString(result.sessionId)
                val aid = UUID.fromString(result.agentId)
                var seq = 0
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(++seq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }
                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                val buf = ByteArray(65_507)
                // Teleport directly into the center of East Pillar (134, 128, 25).
                assertTrue(
                    LocalSimPhysics.intersectsAnyCollider(
                        134f,
                        128f,
                        25f,
                        LocalSimPhysics.STANDING_HALF_HEIGHT,
                        LocalGridServer.SCENE_COLLIDERS,
                    ),
                )
                sendMsg(
                    Messages.teleportLocationRequest(
                        aid,
                        sid,
                        LocalGridServer.LOCAL_REGION_HANDLE,
                        134f,
                        128f,
                        25f,
                    ),
                )
                var arrived: Incoming.TeleportLocal? = null
                val deadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < deadline && arrived == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.TeleportLocal) {
                            arrived = Messages.parse(p.messageId, p.body) as? Incoming.TeleportLocal
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val tp = requireNotNull(arrived) { "Expected TeleportLocal reply when nudging clear of collider" }
                assertTrue("X within bounds", tp.position[0] in LocalSimPhysics.REGION_MIN..LocalSimPhysics.REGION_MAX)
                assertTrue("Y within bounds", tp.position[1] in LocalSimPhysics.REGION_MIN..LocalSimPhysics.REGION_MAX)
                assertTrue("Z within bounds", tp.position[2] in LocalGridServer.SPAWN_Z..LocalSimPhysics.MAX_ALTITUDE)
                assertFalse(
                    "Resolved landing position (${tp.position[0]}, ${tp.position[1]}, ${tp.position[2]}) must be clear of sceneColliders",
                    LocalSimPhysics.intersectsAnyCollider(
                        tp.position[0],
                        tp.position[1],
                        tp.position[2],
                        LocalSimPhysics.STANDING_HALF_HEIGHT,
                        LocalGridServer.SCENE_COLLIDERS,
                    ),
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun teleportRejectsUnknownRegionUnknownLandmarkMalformedPayloadsAndUnverifiedPeers() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-tp-failures").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Failure Tester", "local", deviceId = "tp-fail"))
            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                val target = InetAddress.getByName(result.simIp)
                val sid = UUID.fromString(result.sessionId)
                val aid = UUID.fromString(result.agentId)
                var seq = 0
                fun sendMsg(msg: Outgoing): Int {
                    val sentSeq = ++seq
                    val bytes = PacketCodec.encode(sentSeq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                    return sentSeq
                }
                fun awaitTeleportFailed(timeoutMs: Long = 2_000L): Incoming.TeleportFailed {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.TeleportFailed) {
                                val parsed = Messages.parse(p.messageId, p.body) as? Incoming.TeleportFailed
                                if (parsed != null) return parsed
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    throw AssertionError("Expected TeleportFailed reply within ${timeoutMs}ms")
                }

                val _ = sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                val _ = sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                // 1. Unknown external region handle -> CODE_NO_HOST.
                val externalHandle = ((1001L * 256L) shl 32) or (1001L * 256L)
                val _ = sendMsg(Messages.teleportLocationRequest(aid, sid, externalHandle, 128f, 128f, 25f))
                assertEquals(TeleportMessages.CODE_NO_HOST, awaitTeleportFailed().reason)

                // 2. Unknown non-null landmark UUID -> CODE_LANDMARK_NOT_FOUND.
                val _ = sendMsg(Messages.teleportLandmark(aid, sid, UUID.randomUUID()))
                assertEquals(TeleportMessages.CODE_LANDMARK_NOT_FOUND, awaitTeleportFailed().reason)

                // 3. Non-finite coordinates -> CODE_INVALID_TELEPORT.
                val _ = sendMsg(
                    Messages.teleportLocationRequest(
                        aid,
                        sid,
                        LocalGridServer.LOCAL_REGION_HANDLE,
                        Float.NaN,
                        128f,
                        25f,
                    ),
                )
                assertEquals(TeleportMessages.CODE_INVALID_TELEPORT, awaitTeleportFailed().reason)

                // 4. Truncated TeleportLocationRequest body (only AgentData + 8 bytes) -> CODE_INVALID_TELEPORT.
                val truncatedLoc = Outgoing(
                    Msg.TeleportLocationRequest,
                    WireWriter().uuid(aid).uuid(sid).u64(LocalGridServer.LOCAL_REGION_HANDLE).toByteArray(),
                    true,
                )
                val _ = sendMsg(truncatedLoc)
                assertEquals(TeleportMessages.CODE_INVALID_TELEPORT, awaitTeleportFailed().reason)

                // 5. Truncated TeleportLandmarkRequest body (only AgentData + 4 bytes) -> CODE_INVALID_TELEPORT.
                val truncatedLm = Outgoing(
                    Msg.TeleportLandmarkRequest,
                    WireWriter().uuid(aid).uuid(sid).u32(0L).toByteArray(),
                    true,
                )
                val _ = sendMsg(truncatedLm)
                assertEquals(TeleportMessages.CODE_INVALID_TELEPORT, awaitTeleportFailed().reason)

                // 6. Unverified peer (wrong session UUID) is dropped before PacketAck or TeleportLocal.
                val badSeq = sendMsg(
                    Messages.teleportLocationRequest(
                        aid,
                        UUID.randomUUID(),
                        LocalGridServer.LOCAL_REGION_HANDLE,
                        200f,
                        200f,
                        25f,
                    ),
                )
                val buf = ByteArray(65_507)
                val dropDeadline = System.currentTimeMillis() + 400
                while (System.currentTimeMillis() < dropDeadline) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.PacketAck) {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                assertNotEquals("Unverified teleport must not be acked", badSeq, r.u32().toInt())
                            }
                        }
                        assertNotEquals("Unverified teleport must not reply with TeleportLocal", Msg.TeleportLocal, p.messageId)
                        assertNotEquals("Unverified teleport must not reply with TeleportFailed", Msg.TeleportFailed, p.messageId)
                    } catch (_: java.net.SocketTimeoutException) { }
                }
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun animationsForMapsAllPhysicsStatesAndPriorities() {
        val base = app.linkpoint.core.sim.LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
            supportHeight = LocalGridServer.TERRAIN_HEIGHT,
        )

        // Prim sit takes highest priority over ground sit, flight, and movement.
        assertEquals(
            listOf(AvatarAnimations.PRIM_SIT_ID),
            LocalGridServer.animationsFor(base.copy(seatedOnLocalId = 2L, sittingOnGround = true, flying = true, vx = 5f)),
        )
        // Ground sit takes priority over flight, airborne, crouch, and speed.
        assertEquals(
            listOf(AvatarAnimations.SIT_GROUND_IDS.first()),
            LocalGridServer.animationsFor(base.copy(sittingOnGround = true, flying = true, crouching = true, vx = 5f)),
        )
        // Flying states: FLY > HOVER_UP / HOVER_DOWN > HOVER.
        assertEquals(
            listOf(AvatarAnimations.FLY_ID),
            LocalGridServer.animationsFor(base.copy(flying = true, grounded = false, vx = 0.2f, vz = 5f)),
        )
        assertEquals(
            listOf(AvatarAnimations.HOVER_UP_ID),
            LocalGridServer.animationsFor(base.copy(flying = true, grounded = false, vz = 0.5f)),
        )
        assertEquals(
            listOf(AvatarAnimations.HOVER_DOWN_ID),
            LocalGridServer.animationsFor(base.copy(flying = true, grounded = false, vz = -0.5f)),
        )
        assertEquals(
            listOf(AvatarAnimations.HOVER_ID),
            LocalGridServer.animationsFor(base.copy(flying = true, grounded = false, vx = 0.05f, vz = 0.05f)),
        )
        // Airborne non-flying states: JUMP when vz > 0, FALL otherwise.
        assertEquals(
            listOf(AvatarAnimations.JUMP_ID),
            LocalGridServer.animationsFor(base.copy(grounded = false, vz = 2.0f)),
        )
        assertEquals(
            listOf(AvatarAnimations.FALL_ID),
            LocalGridServer.animationsFor(base.copy(grounded = false, vz = 0f)),
        )
        assertEquals(
            listOf(AvatarAnimations.FALL_ID),
            LocalGridServer.animationsFor(base.copy(grounded = false, vz = -3.0f)),
        )
        // Grounded crouch states.
        assertEquals(
            listOf(AvatarAnimations.CROUCH_ID),
            LocalGridServer.animationsFor(base.copy(crouching = true, vx = 0f, vy = 0f)),
        )
        assertEquals(
            listOf(AvatarAnimations.CROUCH_WALK_ID),
            LocalGridServer.animationsFor(base.copy(crouching = true, vx = 1.8f)),
        )
        // Grounded locomotion speeds.
        assertEquals(
            listOf(AvatarAnimations.STAND_ID),
            LocalGridServer.animationsFor(base.copy(vx = 0.05f, vy = 0.05f)),
        )
        assertEquals(
            listOf(AvatarAnimations.WALK_ID),
            LocalGridServer.animationsFor(base.copy(vx = 3.2f)),
        )
        assertEquals(
            listOf(AvatarAnimations.RUN_ID),
            LocalGridServer.animationsFor(base.copy(vx = 5.2f)),
        )

        // Walking off an elevated prim edge transitions directly into FALL_ID and lands back to STAND_ID.
        val platform = app.linkpoint.core.sim.LocalSimPhysics.PrimCollider(
            localId = 99L,
            x = 128f,
            y = 128f,
            z = LocalGridServer.TERRAIN_HEIGHT + 2f,
            sx = 2f,
            sy = 2f,
            sz = 4f,
        )
        var state = base.copy(
            x = platform.maxX + app.linkpoint.core.sim.LocalSimPhysics.AVATAR_RADIUS - 0.05f,
            y = platform.y,
            z = platform.maxZ + app.linkpoint.core.sim.LocalSimPhysics.STANDING_HALF_HEIGHT,
            supportHeight = platform.maxZ,
            grounded = true,
        )
        state = app.linkpoint.core.sim.LocalSimPhysics.step(
            state = state,
            input = app.linkpoint.core.sim.LocalSimPhysics.AvatarControlInput(
                controlFlags = app.linkpoint.core.net.AgentControl.AT_POS,
            ),
            colliders = listOf(platform),
            terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
        )
        assertFalse("Expected avatar to become airborne after stepping off prim edge", state.grounded)
        assertTrue("Expected downward velocity after stepping off prim edge", state.vz < 0f)
        assertEquals(listOf(AvatarAnimations.FALL_ID), LocalGridServer.animationsFor(state))

        var ticks = 0
        while (!state.grounded && ticks < 200) {
            state = app.linkpoint.core.sim.LocalSimPhysics.step(
                state = state,
                input = app.linkpoint.core.sim.LocalSimPhysics.AvatarControlInput(),
                colliders = listOf(platform),
                terrainHeight = LocalGridServer.TERRAIN_HEIGHT,
            )
            ticks++
        }
        assertTrue("Expected avatar to land on terrain", state.grounded)
        assertEquals(listOf(AvatarAnimations.STAND_ID), LocalGridServer.animationsFor(state))
    }

    @Test
    fun spawnAndVisitorReceiveInitialStandAnimation(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-spawn-stand").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val first = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val second = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val firstLogin = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "stand-1"))
            val firstId = UUID.fromString(firstLogin.agentId)
            first.connect(firstLogin)
            assertEquals(ConnectionState.CONNECTED, first.state.value)

            first.awaitSitAndScene(timeoutMs = 3_000L, what = "initial STAND_ID on spawn") {
                first.scene.avatarAppearance(firstId)?.animations == listOf(AvatarAnimations.STAND_ID)
            }

            val secondLogin = LoginClient.login(http, LoginRequest(grid, "Grace Resident", "local", deviceId = "stand-2"))
            val secondId = UUID.fromString(secondLogin.agentId)
            second.connect(secondLogin)
            assertEquals(ConnectionState.CONNECTED, second.state.value)

            second.awaitSitAndScene(timeoutMs = 4_000L, what = "second avatar sees self and visitor STAND_ID") {
                second.scene.avatarAppearance(secondId)?.animations == listOf(AvatarAnimations.STAND_ID) &&
                    second.scene.avatarAppearance(firstId)?.animations == listOf(AvatarAnimations.STAND_ID)
            }
            first.awaitSitAndScene(timeoutMs = 4_000L, what = "first avatar sees joining visitor STAND_ID") {
                first.scene.avatarAppearance(secondId)?.animations == listOf(AvatarAnimations.STAND_ID)
            }
        } finally {
            val _ = runCatching { second.logout() }
            val _ = runCatching { first.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun locomotionTransitionsEmitAnimationsAndReconcileViewerSessionPosture(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-locomotion-anims").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "locomotion"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            suspend fun awaitAnimAndPosture(what: String, predicate: () -> Boolean) {
                if (predicate()) return
                val _ = kotlinx.coroutines.flow.merge(
                    session.locomotion,
                    session.isFlying,
                    session.scene.appearanceRevision,
                ).awaitFirst(timeoutMs = 4_000L, what = what) { predicate() }
            }

            // 1. Spawn emits STAND_ID.
            awaitAnimAndPosture("initial STAND_ID") {
                session.scene.avatarAppearance(agentId)?.animations == listOf(AvatarAnimations.STAND_ID)
            }

            // 2. Walk -> WALK_ID.
            session.setMovement(forward = 1, strafe = 0, yaw = 0f)
            awaitAnimAndPosture("WALK_ID while walking") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.WALK_ID) &&
                    AvatarAnimations.classify(anims, 0f) == app.linkpoint.core.scene.AvatarMotionPose.WALK
            }

            // 3. Run -> RUN_ID.
            session.setMovement(forward = 1, strafe = 0, yaw = 0f, fast = true)
            awaitAnimAndPosture("RUN_ID while running") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.RUN_ID) &&
                    AvatarAnimations.classify(anims, 0f) == app.linkpoint.core.scene.AvatarMotionPose.RUN
            }

            // 4. Stop -> STAND_ID.
            session.setMovement(forward = 0, strafe = 0, yaw = 0f)
            awaitAnimAndPosture("STAND_ID after stopping") {
                session.scene.avatarAppearance(agentId)?.animations == listOf(AvatarAnimations.STAND_ID)
            }

            // 5. Crouch -> CROUCH_ID and ViewerSession.locomotion.isCrouching.
            session.setMovement(forward = 0, strafe = 0, up = -1, yaw = 0f)
            awaitAnimAndPosture("CROUCH_ID and isCrouching") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                val loco = session.locomotion.value
                anims == listOf(AvatarAnimations.CROUCH_ID) && loco.isCrouching && !loco.isCrouchWalking
            }

            // 6. Crouch-walk -> CROUCH_WALK_ID and ViewerSession.locomotion.isCrouchWalking.
            session.setMovement(forward = 1, strafe = 0, up = -1, yaw = 0f)
            awaitAnimAndPosture("CROUCH_WALK_ID and isCrouchWalking") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                val loco = session.locomotion.value
                anims == listOf(AvatarAnimations.CROUCH_WALK_ID) && loco.isCrouchWalking && !loco.isCrouching
            }

            // 7. Release crouch -> STAND_ID clears crouch flags.
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f)
            awaitAnimAndPosture("STAND_ID clears crouch posture") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                val loco = session.locomotion.value
                anims == listOf(AvatarAnimations.STAND_ID) && !loco.isCrouching && !loco.isCrouchWalking
            }

            // 8. Jump -> JUMP_ID -> FALL_ID -> STAND_ID.
            session.setMovement(forward = 0, strafe = 0, up = 1, yaw = 0f)
            awaitAnimAndPosture("JUMP_ID and isJumping") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.JUMP_ID) && session.locomotion.value.isJumping
            }
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f)
            awaitAnimAndPosture("FALL_ID and isFalling after jump apex") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.FALL_ID) && session.locomotion.value.isFalling
            }
            awaitAnimAndPosture("STAND_ID after landing from jump") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                val loco = session.locomotion.value
                anims == listOf(AvatarAnimations.STAND_ID) && !loco.isJumping && !loco.isFalling
            }

            // 9. Fly / hover transitions -> HOVER_UP_ID, FLY_ID, HOVER_ID, HOVER_DOWN_ID, then FALL_ID -> STAND_ID.
            session.setMovement(forward = 0, strafe = 0, up = 1, yaw = 0f, fly = true)
            awaitAnimAndPosture("HOVER_UP_ID while ascending in flight") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.HOVER_UP_ID) && session.isFlying.value
            }
            // Gain a bit of altitude so descending stays above ground for HOVER_DOWN_ID.
            val _ = session.scene.awaitSceneValue(timeoutMs = 3_000L, what = "altitude gain during flight") { scene ->
                val z = scene.findByFullId(agentId)?.position?.z ?: 0f
                if (z > LocalGridServer.SPAWN_Z + 1.5f) z else null
            }
            session.setMovement(forward = 1, strafe = 0, up = 0, yaw = 0f, fly = true)
            awaitAnimAndPosture("FLY_ID while flying horizontally") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.FLY_ID) && session.isFlying.value
            }
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f, fly = true)
            awaitAnimAndPosture("HOVER_ID while hovering in place") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.HOVER_ID) && session.isFlying.value
            }
            session.setMovement(forward = 0, strafe = 0, up = -1, yaw = 0f, fly = true)
            awaitAnimAndPosture("HOVER_DOWN_ID while descending in flight") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.HOVER_DOWN_ID) && session.isFlying.value
            }
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f, fly = false)
            awaitAnimAndPosture("STAND_ID and isFlying == false after ending flight") {
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                anims == listOf(AvatarAnimations.STAND_ID) && !session.isFlying.value && !session.locomotion.value.isFalling
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionCanSitOnCustomUuidPrimImportedFromPfs(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-sit-pfs").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val customPrimId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
            val customPrim = LocalScenePrim(
                localId = 42L,
                name = "PrimForge Bench",
                x = 128f,
                y = 132f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 2f,
                sy = 1f,
                sz = 1f,
                fullId = customPrimId,
            )
            val pfsBytes = ByteArrayOutputStream()
            val _ = PrimforgeProjectCodec.write(
                project = PrimforgeProject(
                    manifest = PfsManifest(projectName = "Sit Test"),
                    regionName = LocalGridServer.REGION_NAME,
                    prims = listOf(customPrim),
                ),
                output = pfsBytes,
            )
            val _ = server.importPfs(ByteArrayInputStream(pfsBytes.toByteArray()))

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "sit-pfs"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val _ = session.scene.awaitSceneValue(what = "own avatar and custom-UUID prim in scene") { scene ->
                if (scene.findByFullId(agentId) != null && scene.findByFullId(customPrimId) != null) true else null
            }

            assertTrue(session.sitOn(customPrimId))
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "seated on custom-UUID prim") {
                val me = session.scene.findByFullId(agentId)
                val anims = session.scene.avatarAppearance(agentId)?.animations.orEmpty()
                session.isSeated.value &&
                    !session.isGroundSitting.value &&
                    me?.parentId == 42L &&
                    anims == listOf(AvatarAnimations.PRIM_SIT_ID)
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun replaceSceneObjectsUnseatsRemovedOrReplacedPrimKeepsGroundSitAndKillsRemovedPrims(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-replace-unseat").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val sitter = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val visitor = ViewerSession(
            http,
            scope,
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            sitTransitionGraceMs = 150L,
        )
        try {
            val primAId = UUID.fromString("11111111-2222-4333-8444-555555555555")
            val primBId = UUID.fromString("22222222-3333-4444-8555-666666666666")
            val primCId = UUID.fromString("33333333-4444-4555-8666-777777777777")
            val primA = LocalScenePrim(
                localId = 50L,
                name = "Seat A",
                x = 128f,
                y = 132f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 1.5f,
                sy = 1.5f,
                sz = 1f,
                fullId = primAId,
            )
            server.replaceSceneObjects(listOf(primA))

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val sitterLogin = LoginClient.login(http, LoginRequest(grid, "Ada Sitter", "local", deviceId = "rep-sitter"))
            val visitorLogin = LoginClient.login(http, LoginRequest(grid, "Bob Visitor", "local", deviceId = "rep-visitor"))
            val sitterId = UUID.fromString(sitterLogin.agentId)
            val visitorId = UUID.fromString(visitorLogin.agentId)
            sitter.connect(sitterLogin)
            visitor.connect(visitorLogin)

            val _ = sitter.scene.awaitSceneValue(what = "sitter sees self and primA") { scene ->
                if (scene.findByFullId(sitterId) != null && scene.findByFullId(primAId) != null) true else null
            }
            val _ = visitor.scene.awaitSceneValue(what = "visitor sees sitter and primA") { scene ->
                if (scene.findByFullId(visitorId) != null && scene.findByFullId(sitterId) != null && scene.findByFullId(primAId) != null) {
                    true
                } else {
                    null
                }
            }

            assertTrue(sitter.sitOn(primAId))
            sitter.awaitSitAndScene(timeoutMs = 3_000L, what = "sitter seated on primA") {
                sitter.isSeated.value && sitter.scene.findByFullId(sitterId)?.parentId == 50L
            }
            assertTrue(visitor.sitOnGround())
            visitor.awaitSitAndScene(timeoutMs = 3_000L, what = "visitor ground seated") {
                visitor.isGroundSitting.value &&
                    AvatarAnimations.isGroundSitting(visitor.scene.avatarAppearance(visitorId)?.animations.orEmpty())
            }

            // 1. Replace scene removing primA (localId 50) and adding primB (localId 60).
            val primB = LocalScenePrim(
                localId = 60L,
                name = "Seat B",
                x = 130f,
                y = 132f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 1.5f,
                sy = 1.5f,
                sz = 1f,
                fullId = primBId,
            )
            server.replaceSceneObjects(listOf(primB))

            sitter.awaitSitAndScene(timeoutMs = 3_000L, what = "sitter unseated and primA killed") {
                val me = sitter.scene.findByFullId(sitterId)
                val anims = sitter.scene.avatarAppearance(sitterId)?.animations.orEmpty()
                !sitter.isSeated.value &&
                    me?.parentId == 0L &&
                    anims == listOf(AvatarAnimations.STAND_ID) &&
                    sitter.scene.findByFullId(primAId) == null &&
                    sitter.scene.findByFullId(primBId) != null
            }
            visitor.awaitSitAndScene(timeoutMs = 3_000L, what = "visitor sees sitter unseated and primA killed") {
                val other = visitor.scene.findByFullId(sitterId)
                val otherAnims = visitor.scene.avatarAppearance(sitterId)?.animations.orEmpty()
                other?.parentId == 0L &&
                    otherAnims == listOf(AvatarAnimations.STAND_ID) &&
                    visitor.scene.findByFullId(primAId) == null &&
                    visitor.scene.findByFullId(primBId) != null
            }
            assertTrue("Ground-seated visitor must remain seated", visitor.isSeated.value)
            assertTrue("Ground-seated visitor must remain ground-sitting", visitor.isGroundSitting.value)

            // 2. Sit on primB (localId 60, fullId primBId), then replace with same localId 60 but different fullId primCId.
            assertTrue(sitter.sitOn(primBId))
            sitter.awaitSitAndScene(timeoutMs = 3_000L, what = "sitter seated on primB") {
                sitter.isSeated.value && sitter.scene.findByFullId(sitterId)?.parentId == 60L
            }
            val primC = primB.copy(name = "Seat C", fullId = primCId)
            server.replaceSceneObjects(listOf(primC))

            sitter.awaitSitAndScene(timeoutMs = 3_000L, what = "sitter unseated when localId 60 changes fullId") {
                val me = sitter.scene.findByFullId(sitterId)
                val anims = sitter.scene.avatarAppearance(sitterId)?.animations.orEmpty()
                !sitter.isSeated.value &&
                    me?.parentId == 0L &&
                    anims == listOf(AvatarAnimations.STAND_ID) &&
                    sitter.scene.findByFullId(primCId) != null
            }
            assertTrue("Ground-seated visitor must still remain seated", visitor.isSeated.value)
            assertTrue("Ground-seated visitor must still remain ground-sitting", visitor.isGroundSitting.value)
        } finally {
            val _ = runCatching { sitter.logout() }
            val _ = runCatching { visitor.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun syncSeatedPrimUpdatesWorldPositionAndSupportHeightAndStandUpUsesCurrentSeat() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val start = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
            yaw = 0.5f,
        )
        val seat = LocalSimPhysics.PrimCollider(
            localId = 80L,
            x = 132f,
            y = 136f,
            z = terrain + 0.5f,
            sx = 2f,
            sy = 2f,
            sz = 1f,
        )
        val seated = LocalSimPhysics.sitOnPrim(start, seat, offsetX = 0.4f, offsetY = -0.2f, offsetZ = 1.0f)

        // Mismatched prim localId is a no-op.
        val otherPrim = seat.copy(localId = 81L, x = 200f)
        assertEquals(seated, LocalSimPhysics.syncSeatedPrim(seated, otherPrim))

        // Move the occupied prim.
        val movedSeat = seat.copy(x = 160f, y = 170f, z = terrain + 3.5f)
        val syncedMove = LocalSimPhysics.syncSeatedPrim(seated, movedSeat)
        assertEquals(160.4f, syncedMove.x, 1e-4f)
        assertEquals(169.8f, syncedMove.y, 1e-4f)
        assertEquals(terrain + 4.5f, syncedMove.z, 1e-4f)
        assertEquals(movedSeat.maxZ, syncedMove.supportHeight, 1e-4f)
        assertEquals(seated.sitLocalRotation, syncedMove.sitLocalRotation)

        // Rotate the occupied prim around Z by 90 degrees; sitLocalRotation stays unchanged so avatar rotates with parent.
        val rot90 = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val rotatedSeat = movedSeat.copy(rotation = rot90)
        val syncedRotate = LocalSimPhysics.syncSeatedPrim(syncedMove, rotatedSeat)
        val expectedRotWorld = rotatedSeat.localToWorld(seated.sitLocalX, seated.sitLocalY, seated.sitLocalZ)
        assertEquals(expectedRotWorld.x, syncedRotate.x, 1e-4f)
        assertEquals(expectedRotWorld.y, syncedRotate.y, 1e-4f)
        assertEquals(expectedRotWorld.z, syncedRotate.z, 1e-4f)
        assertEquals(rotatedSeat.maxZ, syncedRotate.supportHeight, 1e-4f)
        assertEquals(seated.sitLocalRotation, syncedRotate.sitLocalRotation)

        // Scale the occupied prim taller; supportHeight updates and STAND_UP stands on top without clipping.
        val scaledSeat = rotatedSeat.copy(sz = 3f)
        val syncedScale = LocalSimPhysics.syncSeatedPrim(syncedRotate, scaledSeat)
        assertEquals(scaledSeat.maxZ, syncedScale.supportHeight, 1e-4f)
        val stoodOnScaled = LocalSimPhysics.step(
            syncedScale,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            listOf(scaledSeat),
            terrain,
        )
        org.junit.Assert.assertFalse(stoodOnScaled.isSeated)
        assertEquals(syncedScale.x, stoodOnScaled.x, 1e-4f)
        assertEquals(syncedScale.y, stoodOnScaled.y, 1e-4f)
        assertEquals(scaledSeat.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodOnScaled.z, 1e-4f)
        assertEquals(scaledSeat.maxZ, stoodOnScaled.supportHeight, 1e-4f)

        // Removing a seat prim outside region bounds clamps STAND_UP to [REGION_MIN, REGION_MAX] and lands on terrain.
        val outOfBoundsSeat = seat.copy(x = 270f, y = -5f, z = terrain + 2f)
        val syncedOutOfBounds = LocalSimPhysics.syncSeatedPrim(seated, outOfBoundsSeat)
        val stoodAfterRemoval = LocalSimPhysics.step(
            syncedOutOfBounds,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            emptyList(),
            terrain,
        )
        org.junit.Assert.assertFalse(stoodAfterRemoval.isSeated)
        assertEquals(LocalSimPhysics.REGION_MAX, stoodAfterRemoval.x, 1e-4f)
        assertEquals(LocalSimPhysics.REGION_MIN, stoodAfterRemoval.y, 1e-4f)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodAfterRemoval.z, 1e-4f)
        assertEquals(terrain, stoodAfterRemoval.supportHeight, 1e-4f)
    }

    @Test
    fun replaceSceneObjectsSyncsSeatedAvatarOnMoveRotateScaleAndLinksetRootMove(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-replace-sync").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val seatId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaaa")
            val rootId = UUID.fromString("77777777-8888-4999-8aaa-bbbbbbbbbbbb")
            val childId = UUID.fromString("88888888-9999-4aaa-8bbb-cccccccccccc")
            val seatPrim = LocalScenePrim(
                localId = 80L,
                name = "Moving Chair",
                x = 132f,
                y = 134f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 2f,
                sy = 2f,
                sz = 1f,
                fullId = seatId,
            )
            val linkRoot = LocalScenePrim(
                localId = 90L,
                name = "Linkset Root",
                x = 140f,
                y = 140f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 2f,
                sy = 2f,
                sz = 1f,
                fullId = rootId,
            )
            val linkChild = LocalScenePrim(
                localId = 91L,
                name = "Linkset Seat",
                x = 2f,
                y = 0f,
                z = 0f,
                sx = 1.5f,
                sy = 1.5f,
                sz = 1f,
                parentId = 90L,
                fullId = childId,
            )
            server.replaceSceneObjects(listOf(seatPrim, linkRoot, linkChild))

            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val login = LoginClient.login(
                http,
                LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Mover", "local", deviceId = "sync-seat"),
            )
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val addr = InetAddress.getByName(login.simIp)
            val scene = SceneStore()

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                var seq = 1
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(seq++, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, addr, login.simPort))
                }
                fun extractAvatarFootPlaneHeight(body: ByteArray, avatarId: UUID): Float? {
                    val r = WireReader(body)
                    r.u64()
                    r.u16()
                    val count = r.u8()
                    repeat(count) {
                        r.u32() // localId
                        r.u8() // state
                        val fullId = r.uuid()
                        r.u32() // crc
                        val pcode = r.u8()
                        r.u8() // material
                        r.u8() // clickAction
                        r.vec3() // scale
                        val objData = r.bin1()
                        if (fullId == avatarId && pcode == 47 && objData.size >= 16) {
                            val dr = WireReader(objData)
                            dr.f32()
                            dr.f32()
                            dr.f32()
                            return -dr.f32()
                        }
                        return null
                    }
                    return null
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))

                val buf = ByteArray(65_536)
                val initDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < initDeadline &&
                    (scene.findByFullId(aid) == null || scene.findByFullId(seatId) == null || scene.findByFullId(childId) == null)
                ) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                requireNotNull(scene.findByFullId(seatId)) { "Expected initial seat prim" }

                fun sitAndAwaitParent(targetId: UUID, offset: Vec3, expectedParentId: Long) {
                    fun requestSit() {
                        sendMsg(Messages.agentRequestSit(aid, sid, targetId, offset.x, offset.y, offset.z))
                        sendMsg(Messages.agentSit(aid, sid))
                    }
                    requestSit()
                    val sitDeadline = System.currentTimeMillis() + 5_000
                    while (System.currentTimeMillis() < sitDeadline && scene.findByFullId(aid)?.parentId != expectedParentId) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val _ = scene.process(Received(p.messageId, p.body))
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            requestSit()
                        }
                    }
                    assertEquals(expectedParentId, scene.findByFullId(aid)?.parentId)
                }

                fun standUpAndAwait(cameraX: Float, cameraY: Float, cameraZ: Float) {
                    fun requestStandUp() {
                        sendMsg(
                            Messages.agentUpdate(
                                agentId = aid,
                                sessionId = sid,
                                cameraX = cameraX,
                                cameraY = cameraY,
                                cameraZ = cameraZ,
                                controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                                bodyYaw = 0f,
                            ),
                        )
                    }
                    requestStandUp()
                    val standDeadline = System.currentTimeMillis() + 5_000
                    while (System.currentTimeMillis() < standDeadline && scene.findByFullId(aid)?.parentId != 0L) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val _ = scene.process(Received(p.messageId, p.body))
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            requestStandUp()
                        }
                    }
                }

                // 1. Sit on seatPrim with a custom offset.
                val sitOffset = Vec3(0.4f, -0.2f, 1.0f)
                sitAndAwaitParent(seatId, sitOffset, expectedParentId = 80L)

                fun awaitChatAndSeatedUpdate(
                    chatTag: String,
                ): FloatArray {
                    var footPlaneHeight: Float? = null
                    var chatPos: FloatArray? = null
                    sendMsg(Messages.chatFromViewer(aid, sid, chatTag, 1, 0))
                    val deadline = System.currentTimeMillis() + 3_000
                    while (System.currentTimeMillis() < deadline &&
                        (chatPos == null || footPlaneHeight == null)
                    ) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            when (p.messageId) {
                                Msg.ObjectUpdate -> {
                                    val _ = scene.process(Received(p.messageId, p.body))
                                    extractAvatarFootPlaneHeight(p.body, aid)?.let { footPlaneHeight = it }
                                }

                                Msg.ChatFromSimulator -> {
                                    val parsed = Messages.parse(p.messageId, p.body) as? Incoming.ChatFromSimulator
                                    if (parsed?.message == chatTag) chatPos = parsed.position
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            if (chatPos == null) {
                                sendMsg(Messages.chatFromViewer(aid, sid, chatTag, 1, 0))
                            }
                        }
                    }
                    assertEquals(
                        "Expected zeroed avatar collision plane while seated for $chatTag",
                        0f,
                        requireNotNull(footPlaneHeight) { "Expected avatar ObjectUpdate for $chatTag" },
                        0.01f,
                    )
                    assertEquals(
                        "Expected Vec4.ZERO collisionPlane while seated for $chatTag",
                        app.linkpoint.core.scene.Vec4.ZERO,
                        scene.findByFullId(aid)?.collisionPlane,
                    )
                    return requireNotNull(chatPos) { "Expected ChatFromSimulator for $chatTag" }
                }

                // 2. Move seatPrim -> avatar stays seated, zero collisionPlane and updated ChatFromSimulator.
                val movedSeat = seatPrim.copy(x = 152f, y = 160f, z = LocalGridServer.TERRAIN_HEIGHT + 2.5f)
                server.replaceSceneObjects(listOf(movedSeat, linkRoot, linkChild))
                val movedChat = awaitChatAndSeatedUpdate("moved-seat")
                assertEquals(80L, scene.findByFullId(aid)?.parentId)
                assertEquals(152.4f, movedChat[0], 0.01f)
                assertEquals(159.8f, movedChat[1], 0.01f)
                assertEquals(LocalGridServer.TERRAIN_HEIGHT + 3.5f, movedChat[2], 0.01f)

                // 3. Rotate and scale seatPrim -> avatar stays seated, world chat origin updates and plane stays zero.
                val rot90 = Quat.aroundZ((Math.PI / 2.0).toFloat())
                val rotatedScaledSeat = movedSeat.copy(sz = 3f, rotation = rot90)
                server.replaceSceneObjects(listOf(rotatedScaledSeat, linkRoot, linkChild))
                val expectedRotPos = Vec3(rotatedScaledSeat.x, rotatedScaledSeat.y, rotatedScaledSeat.z) + rot90.rotate(sitOffset)
                val rotScaleChat = awaitChatAndSeatedUpdate("rot-scale-seat")
                assertEquals(80L, scene.findByFullId(aid)?.parentId)
                assertEquals(expectedRotPos.x, rotScaleChat[0], 0.01f)
                assertEquals(expectedRotPos.y, rotScaleChat[1], 0.01f)
                assertEquals(expectedRotPos.z, rotScaleChat[2], 0.01f)

                // 4. Stand up -> lands on top of the moved/rotated/scaled seat with restored supportHeight plane.
                standUpAndAwait(cameraX = 152f, cameraY = 160f, cameraZ = 25f)
                val stoodAvatar = requireNotNull(scene.findByFullId(aid))
                assertEquals(0L, stoodAvatar.parentId)
                assertEquals(expectedRotPos.x, stoodAvatar.position.x, 0.05f)
                assertEquals(expectedRotPos.y, stoodAvatar.position.y, 0.05f)
                assertEquals(LocalGridServer.TERRAIN_HEIGHT + 4.0f + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodAvatar.position.z, 0.05f)
                assertEquals(
                    app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -(LocalGridServer.TERRAIN_HEIGHT + 4.0f)),
                    stoodAvatar.collisionPlane,
                )

                // 5. Sit on linkset child prim, move & rotate the linkset root, then verify chat origin and stand-up.
                sitAndAwaitParent(childId, Vec3(0f, 0f, 0f), expectedParentId = 91L)

                val movedLinkRoot = linkRoot.copy(x = 170f, y = 180f, z = LocalGridServer.TERRAIN_HEIGHT + 4.5f, rotation = rot90)
                server.replaceSceneObjects(listOf(rotatedScaledSeat, movedLinkRoot, linkChild))
                // Child local offset (2, 0, 0) rotated 90 deg around Z -> (0, 2, 0), so child world center = (170, 182, terrain + 4.5).
                val linkChat = awaitChatAndSeatedUpdate("moved-linkset")
                assertEquals(91L, scene.findByFullId(aid)?.parentId)
                assertEquals(170f, linkChat[0], 0.01f)
                assertEquals(182f, linkChat[1], 0.01f)
                assertEquals(LocalGridServer.TERRAIN_HEIGHT + 5.5f, linkChat[2], 0.01f)

                standUpAndAwait(cameraX = 170f, cameraY = 182f, cameraZ = 26f)
                val stoodFromLinkset = requireNotNull(scene.findByFullId(aid))
                assertEquals(0L, stoodFromLinkset.parentId)
                assertEquals(170f, stoodFromLinkset.position.x, 0.05f)
                assertEquals(182f, stoodFromLinkset.position.y, 0.05f)
                assertEquals(LocalGridServer.TERRAIN_HEIGHT + 5.0f + LocalSimPhysics.STANDING_HALF_HEIGHT, stoodFromLinkset.position.z, 0.05f)
                assertEquals(
                    app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -(LocalGridServer.TERRAIN_HEIGHT + 5.0f)),
                    stoodFromLinkset.collisionPlane,
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun replaceSceneObjectsClearsStalePendingSitTarget(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-stale-sit").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val oldPrimId = UUID.fromString("44444444-5555-4666-8777-888888888888")
            val newPrimId = UUID.fromString("55555555-6666-4777-8888-999999999999")
            val oldPrim = LocalScenePrim(
                localId = 70L,
                name = "Old Seat",
                x = 128f,
                y = 132f,
                z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                sx = 1.5f,
                sy = 1.5f,
                sz = 1f,
                fullId = oldPrimId,
            )
            server.replaceSceneObjects(listOf(oldPrim))

            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val login = LoginClient.login(
                http,
                LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "local", deviceId = "stale-sit"),
            )
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val addr = InetAddress.getByName(server.endpoint.host)
            val port = server.endpoint.udpPort

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                var seq = 1
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(seq++, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, addr, port))
                }
                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))

                val buf = ByteArray(4096)
                // Wait for initial region handshake so the peer is registered.
                var sawHandshake = false
                val initDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < initDeadline && !sawHandshake) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.RegionHandshake) sawHandshake = true
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected RegionHandshake", sawHandshake)

                // Send AgentRequestSit for oldPrimId and confirm server accepts it.
                sendMsg(Messages.agentRequestSit(aid, sid, oldPrimId))
                var sitResponseTarget: UUID? = null
                val respDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < respDeadline && sitResponseTarget == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.AvatarSitResponse) {
                            sitResponseTarget = (Messages.parse(p.messageId, p.body) as? Incoming.AvatarSitResponse)?.targetId
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertEquals(oldPrimId, sitResponseTarget)

                // Replace the scene before AgentSit arrives; oldPrimId is removed.
                server.replaceSceneObjects(listOf(oldPrim.copy(name = "New Seat", fullId = newPrimId)))

                // Now send AgentSit — stale pendingSitTargetId must have been cleared, so avatar must NOT sit.
                sendMsg(Messages.agentSit(aid, sid))
                var unexpectedlySeated = false
                val checkDeadline = System.currentTimeMillis() + 400
                while (System.currentTimeMillis() < checkDeadline && !unexpectedlySeated) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val seated = ObjectDecoder.decode(p.messageId, p.body)
                                .filterIsInstance<ObjectChange.Full>()
                                .any { it.obj.fullId == aid && it.obj.parentId != 0L }
                            if (seated) unexpectedlySeated = true
                        } else if (p.messageId == Msg.AvatarAnimation) {
                            val anim = Messages.parse(p.messageId, p.body) as? Incoming.AvatarAnimation
                            if (anim != null && anim.avatarId == aid && AvatarAnimations.PRIM_SIT_ID in anim.animations) {
                                unexpectedlySeated = true
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertFalse("Avatar must not sit using stale pendingSitTargetId after replaceSceneObjects", unexpectedlySeated)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun replaceSceneObjectsChunksKillObjectPacketsAt255Entries(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-kill-chunk").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val initialPrims = (1001L..1260L).map { id ->
                LocalScenePrim(
                    localId = id,
                    name = "Prim $id",
                    x = 128f,
                    y = 128f,
                    z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    fullId = UUID(0x9999L, id),
                )
            }
            server.replaceSceneObjects(initialPrims)

            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val login = LoginClient.login(
                http,
                LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "local", deviceId = "kill-chunk"),
            )
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val addr = InetAddress.getByName(server.endpoint.host)
            val port = server.endpoint.udpPort

            DatagramSocket().use { socket ->
                socket.receiveBufferSize = 2 * 1024 * 1024
                socket.soTimeout = 150
                var seq = 1
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(seq++, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, addr, port))
                }
                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))

                val buf = ByteArray(8192)
                var sawHandshake = false
                var initialObjectUpdates = 0
                var initialTerrainPatches = 0
                val expectedInitialObjectUpdates = initialPrims.size + 1 // 260 prims + self avatar
                val expectedInitialTerrainPatches = 256 // 16x16 terrain patches
                val initDeadline = System.currentTimeMillis() + 3_000
                while (
                    System.currentTimeMillis() < initDeadline &&
                    (!sawHandshake || initialObjectUpdates < expectedInitialObjectUpdates || initialTerrainPatches < expectedInitialTerrainPatches)
                ) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.RegionHandshake -> sawHandshake = true
                            Msg.ObjectUpdate -> initialObjectUpdates++
                            Msg.LayerData -> initialTerrainPatches++
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected RegionHandshake", sawHandshake)

                // Replace all 260 prims with 1 new prim so 260 local IDs must be killed in 2 chunks (255 + 5).
                server.replaceSceneObjects(
                    listOf(
                        LocalScenePrim(
                            localId = 9999L,
                            name = "Replacement",
                            x = 128f,
                            y = 128f,
                            z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                            sx = 1f,
                            sy = 1f,
                            sz = 1f,
                            fullId = UUID(0xAAAA, 9999L),
                        ),
                    ),
                )

                val killedIds = LinkedHashSet<Long>()
                val chunkSizes = ArrayList<Int>()
                var allReliable = true
                val deadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < deadline && killedIds.size < initialPrims.size) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.KillObject) {
                            if ((p.flags and PacketFlags.RELIABLE) == 0) allReliable = false
                            val killed = ObjectDecoder.decode(p.messageId, p.body).filterIsInstance<ObjectChange.Killed>()
                            chunkSizes += killed.size
                            killed.forEach { killedIds += it.localId }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }

                assertTrue("All KillObject packets must be reliable", allReliable)
                assertEquals(listOf(255, 5), chunkSizes)
                assertEquals((1001L..1260L).toSet(), killedIds)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun localGridServerHonorsConfiguredWorkerQueueBodyAndUdpBudgets(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-config").toFile()
        val customConfig = app.linkpoint.core.sim.LocalGridServerConfig(
            maxHttpWorkers = 3,
            maxHttpQueueCapacity = 6,
            maxHttpBodyBytes = 128,
            udpSocketBufferBytes = 128 * 1024,
            maxSavedLinksetSnapshots = 42,
        )
        val _ = assertThrows(IllegalArgumentException::class.java) {
            app.linkpoint.core.sim.LocalGridServerConfig(maxSavedLinksetSnapshots = 0)
        }
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            config = customConfig,
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            assertEquals(3, server.httpWorkerMaxPoolSize)
            assertEquals(6, server.httpQueueCapacity)
            assertEquals(128, server.maxHttpBodyBytes)
            assertEquals(128 * 1024, server.targetUdpBufferBytes)
            assertEquals(42, server.maxSavedLinksetSnapshots)

            val oversizedBody = ByteArray(256) { 'a'.code.toByte() }
            val response = http.post(
                url = server.endpoint.loginUrl,
                body = oversizedBody,
                contentType = "text/xml",
            )
            assertEquals("Bodies exceeding configured maxHttpBodyBytes must return 413", 413, response.status)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun localGridServerTrimMemoryClearsMapTilePrunesStaleAuthTightensWorkersAndPreservesConnectedPeers(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-trim").toFile()
        var nowMs = 100_000L
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            inviteCode = "secret123",
            clock = { nowMs },
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)

            // 1. Populate the cached map tile.
            assertFalse(server.hasCachedMapTile)
            val mapUrl = "http://127.0.0.1:${server.endpoint.httpPort}/map/map-1-1000-1000-objects.jpg"
            val tileBefore = http.get(mapUrl)
            assertEquals(200, tileBefore.status)
            assertTrue("Expected map tile cache to be populated", server.hasCachedMapTile)

            // 2. Connect a resident peer over UDP (UseCircuitCode) so we can verify trimMemory never disconnects active peers.
            val login = LoginClient.login(http, LoginRequest(grid, "Trim Resident", "secret123", deviceId = "trim-peer"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val target = InetAddress.getByName(login.simIp)
            DatagramSocket().use { socket ->
                socket.soTimeout = 3_000
                val msg = Messages.useCircuitCode(login.circuitCode, sid, aid)
                val bytes = PacketCodec.encode(1, PacketFlags.RELIABLE, msg.id, msg.body)
                socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                val buf = ByteArray(65_507)
                val deadline = System.currentTimeMillis() + 3_000L
                var acked = false
                while (System.currentTimeMillis() < deadline && !acked) {
                    val dp = DatagramPacket(buf, buf.size)
                    socket.receive(dp)
                    val packet = PacketCodec.decode(buf, dp.length)
                    if (packet.messageId == Msg.PacketAck) {
                        acked = true
                    }
                }
                assertTrue("Expected PacketAck for UseCircuitCode", acked)

                // Populate 4 XML-backed linkset snapshots via DeRezObject (TAKE_COPY) on default scene prims.
                val objectsFolderId = login.inventorySkeleton.first { it.typeDefault == 6 }.id
                val deRezTx = UUID.randomUUID()
                val deRezMsg = Messages.deRezObject(
                    agentId = aid,
                    sessionId = sid,
                    localIds = listOf(1L, 2L, 3L, 4L),
                    destination = Messages.DEST_TAKE_COPY,
                    destFolderId = objectsFolderId,
                    transactionId = deRezTx,
                )
                val deRezBytes = PacketCodec.encode(2, PacketFlags.RELIABLE, deRezMsg.id, deRezMsg.body)
                socket.send(DatagramPacket(deRezBytes, deRezBytes.size, target, login.simPort))
                val deRezDeadline = System.currentTimeMillis() + 3_000L
                var deRezzed = false
                while (System.currentTimeMillis() < deRezDeadline && !deRezzed) {
                    val dp = DatagramPacket(buf, buf.size)
                    socket.receive(dp)
                    val packet = PacketCodec.decode(buf, dp.length)
                    if (packet.messageId == Msg.DeRezAck) {
                        val ack = Messages.parse(packet.messageId, packet.body) as Incoming.DeRezAck
                        if (ack.transactionId == deRezTx && ack.success) deRezzed = true
                    }
                }
                assertTrue("Expected DeRezAck for TAKE_COPY", deRezzed)
            }
            assertEquals(1, server.connectedPeerCount)
            assertEquals(4, server.savedLinksetSnapshotCount)

            // 3. Record a single failed login attempt (not locked out) and let it expire.
            val _ = runCatching {
                LoginClient.login(http, LoginRequest(grid, "Wrong Resident", "bad-code", deviceId = "bad-peer"))
            }
            assertEquals(1, server.trackedLoginFailureCount)

            // Advance past lockout window so the stale auth failure bucket becomes expired.
            nowMs += LocalGridServer.LOGIN_LOCKOUT_MS + 1_000L

            // MODERATE trim clears cached map tile and expired auth failure without disconnecting peers or evicting snapshots.
            server.trimMemory(MemoryTrimTier.MODERATE)
            assertFalse("MODERATE trim must clear cached map tile", server.hasCachedMapTile)
            assertEquals("MODERATE trim must prune expired auth failures", 0, server.trackedLoginFailureCount)
            assertEquals("MODERATE trim must keep cached linkset snapshots", 4, server.savedLinksetSnapshotCount)
            assertEquals("MODERATE trim must not disconnect active peers", 1, server.connectedPeerCount)

            // Map tile regenerates cleanly after trim.
            val tileAfter = http.get(mapUrl)
            assertEquals(200, tileAfter.status)
            assertTrue(server.hasCachedMapTile)

            // NORMAL trim clears map tile, evicts oldest half of XML-backed snapshots, and tightens HTTP worker keep-alive time.
            server.trimMemory(MemoryTrimTier.NORMAL)
            assertFalse(server.hasCachedMapTile)
            assertEquals("NORMAL trim must evict oldest half of XML-backed snapshots", 2, server.savedLinksetSnapshotCount)
            assertEquals(1_000L, server.currentHttpKeepAliveMs)
            assertEquals(1, server.connectedPeerCount)

            // AGGRESSIVE trim clears non-locked-out failures, evicts all XML-backed snapshots, tightens keep-alive to 1ms, and preserves active peer.
            val _ = runCatching {
                LoginClient.login(http, LoginRequest(grid, "Wrong Resident", "bad-code", deviceId = "bad-peer-2"))
            }
            assertEquals(1, server.trackedLoginFailureCount)
            server.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals("AGGRESSIVE trim must shed non-locked-out auth buckets", 0, server.trackedLoginFailureCount)
            assertEquals("AGGRESSIVE trim must evict all XML-backed snapshots", 0, server.savedLinksetSnapshotCount)
            assertEquals(1L, server.currentHttpKeepAliveMs)
            assertEquals("LocalGridServer.trimMemory must not disconnect active peers", 1, server.connectedPeerCount)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    private fun assertQuatRotationEquals(expected: Quat, actual: Quat, tol: Float = 1e-3f) {
        val e = expected.normalized()
        val a = actual.normalized()
        val dot = abs(e.dot(a))
        assertTrue("Expected rotation $e to match $a (|dot|=$dot)", dot >= 1f - tol)
    }

    @Test
    fun sitOnPrimRotatesSitOffsetAndComputesParentLocalRotationForYawPitchAndRoll() {
        val yaw90 = Quat.aroundZ((PI / 2.0).toFloat())
        val yawPrim = LocalSimPhysics.PrimCollider(
            localId = 101L,
            x = 130f,
            y = 120f,
            z = 26f,
            sx = 2f,
            sy = 1f,
            sz = 1f,
            rotation = yaw90,
        )
        val avatarYaw = 0.4f
        val start = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
            yaw = avatarYaw,
        )
        val sitLocal = Vec3(1.5f, -0.5f, 0.8f)
        val seatedYaw = LocalSimPhysics.sitOnPrim(start, yawPrim, sitLocal.x, sitLocal.y, sitLocal.z)
        val expectedYawWorld = Vec3(yawPrim.x, yawPrim.y, yawPrim.z) + yaw90.rotate(sitLocal)
        assertEquals(expectedYawWorld.x, seatedYaw.x, 1e-4f)
        assertEquals(expectedYawWorld.y, seatedYaw.y, 1e-4f)
        assertEquals(expectedYawWorld.z, seatedYaw.z, 1e-4f)
        assertQuatRotationEquals(Quat.aroundZ(avatarYaw), yaw90 * seatedYaw.sitLocalRotation)

        val pitchedRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 4.0).toFloat())
        val pitchedPrim = LocalSimPhysics.PrimCollider(
            localId = 102L,
            x = 140f,
            y = 125f,
            z = 28f,
            sx = 2f,
            sy = 2f,
            sz = 1f,
            rotation = pitchedRot,
        )
        val seatedPitch = LocalSimPhysics.sitOnPrim(start, pitchedPrim, sitLocal.x, sitLocal.y, sitLocal.z)
        val expectedPitchWorld = Vec3(pitchedPrim.x, pitchedPrim.y, pitchedPrim.z) + pitchedRot.rotate(sitLocal)
        assertEquals(expectedPitchWorld.x, seatedPitch.x, 1e-4f)
        assertEquals(expectedPitchWorld.y, seatedPitch.y, 1e-4f)
        assertEquals(expectedPitchWorld.z, seatedPitch.z, 1e-4f)
        assertQuatRotationEquals(Quat.aroundZ(avatarYaw), pitchedRot * seatedPitch.sitLocalRotation)

        val rolledRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (-PI / 3.0).toFloat())
        val rolledPrim = LocalSimPhysics.PrimCollider(
            localId = 103L,
            x = 135f,
            y = 135f,
            z = 27f,
            sx = 1f,
            sy = 2f,
            sz = 1f,
            rotation = rolledRot,
        )
        val seatedRoll = LocalSimPhysics.sitOnPrim(start, rolledPrim, sitLocal.x, sitLocal.y, sitLocal.z)
        val expectedRollWorld = Vec3(rolledPrim.x, rolledPrim.y, rolledPrim.z) + rolledRot.rotate(sitLocal)
        assertEquals(expectedRollWorld.x, seatedRoll.x, 1e-4f)
        assertEquals(expectedRollWorld.y, seatedRoll.y, 1e-4f)
        assertEquals(expectedRollWorld.z, seatedRoll.z, 1e-4f)
        assertQuatRotationEquals(Quat.aroundZ(avatarYaw), rolledRot * seatedRoll.sitLocalRotation)

        // STAND_UP resets sitLocalRotation to IDENTITY.
        val stood = LocalSimPhysics.step(
            seatedRoll,
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP),
            listOf(rolledPrim),
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertEquals(0L, stood.seatedOnLocalId)
        assertEquals(Quat.IDENTITY, stood.sitLocalRotation)

        // SIT_ON_GROUND resets sitLocalRotation to IDENTITY.
        val groundSat = LocalSimPhysics.step(
            stood.copy(sitLocalRotation = seatedRoll.sitLocalRotation),
            LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND),
            listOf(rolledPrim),
            LocalGridServer.TERRAIN_HEIGHT,
        )
        assertTrue(groundSat.sittingOnGround)
        assertEquals(Quat.IDENTITY, groundSat.sitLocalRotation)
    }

    @Test
    fun sittingOnRotatedPrimEncodesParentLocalQuaternionMatchesWorldTransformChatMapAndStandUp() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-rotated-sit").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val yawPrimRot = Quat.aroundZ((PI / 2.0).toFloat())
            val yawPrimId = UUID(0x7777, 10L)
            val yawPrim = LocalScenePrim(
                localId = 10L,
                name = "Rotated Chair",
                x = 132f,
                y = 124f,
                z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                sx = 2f,
                sy = 2f,
                sz = 2f,
                fullId = yawPrimId,
                rotation = yawPrimRot,
            )
            val pitchedPrimRot = (
                Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 3.0).toFloat()) *
                    Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (PI / 6.0).toFloat())
                ).normalized()
            val pitchedPrimId = UUID(0x7777, 11L)
            val pitchedPrim = LocalScenePrim(
                localId = 11L,
                name = "Tilted Bench",
                x = 140f,
                y = 132f,
                z = LocalGridServer.TERRAIN_HEIGHT + 2f,
                sx = 2f,
                sy = 2f,
                sz = 1f,
                fullId = pitchedPrimId,
                rotation = pitchedPrimRot,
            )
            server.replaceSceneObjects(listOf(yawPrim, pitchedPrim))

            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "rot-sit"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val addr = InetAddress.getByName("127.0.0.1")
            val port = server.endpoint.udpPort
            val scene = SceneStore()

            DatagramSocket().use { socket ->
                socket.soTimeout = 150
                var seq = 1
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(seq++, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, addr, port))
                }
                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))

                val buf = ByteArray(8192)
                val initDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < initDeadline &&
                    (scene.findByFullId(aid) == null || scene.findByFullId(yawPrimId) == null || scene.findByFullId(pitchedPrimId) == null)
                ) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertTrue("Expected initial scene objects and avatar", scene.findByFullId(yawPrimId) != null && scene.findByFullId(aid) != null)

                // Set initial avatar world yaw to 0.6 rad before sitting.
                val initialYaw = 0.6f
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = 0L,
                        bodyYaw = initialYaw,
                    ),
                )
                val yawDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < yawDeadline) {
                    val me = scene.findByFullId(aid)
                    if (me != null && abs(me.rotation.dot(Quat.aroundZ(initialYaw))) > 0.999f) break
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }

                // 1. Sit on the 90-degree yaw prim with custom non-zero offset (2.0, -1.0, 0.8).
                val sitOffset = Vec3(2.0f, -1.0f, 0.8f)
                sendMsg(Messages.agentRequestSit(aid, sid, yawPrimId, sitOffset.x, sitOffset.y, sitOffset.z))
                sendMsg(Messages.agentSit(aid, sid))

                var sitResponse: Incoming.AvatarSitResponse? = null
                val sitDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < sitDeadline &&
                    (sitResponse == null || scene.findByFullId(aid)?.parentId != 10L)
                ) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.AvatarSitResponse -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? Incoming.AvatarSitResponse
                                if (parsed?.targetId == yawPrimId) sitResponse = parsed
                            }

                            Msg.ObjectUpdate -> {
                                val _ = scene.process(Received(p.messageId, p.body))
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val resp = requireNotNull(sitResponse) { "Expected AvatarSitResponse for rotated chair" }
                val expectedLocalRot = LocalSimPhysics.sitLocalRotationFor(yawPrimRot, initialYaw)
                assertQuatRotationEquals(expectedLocalRot, resp.sitRotation)

                val seatedAvatar = requireNotNull(scene.findByFullId(aid))
                assertEquals(10L, seatedAvatar.parentId)
                assertQuatRotationEquals(expectedLocalRot, seatedAvatar.rotation)
                val (worldPos, worldRot) = requireNotNull(scene.worldTransform(seatedAvatar))
                val expectedWorldPos = Vec3(yawPrim.x, yawPrim.y, yawPrim.z) + yawPrimRot.rotate(sitOffset)
                assertEquals(expectedWorldPos.x, worldPos.x, 0.01f)
                assertEquals(expectedWorldPos.y, worldPos.y, 0.01f)
                assertEquals(expectedWorldPos.z, worldPos.z, 0.01f)
                assertQuatRotationEquals(Quat.aroundZ(initialYaw), worldRot)

                // 2. ChatFromSimulator and MapItemReply must report rotated world coordinates.
                sendMsg(Messages.chatFromViewer(aid, sid, "Rotated seat chat", 1, 0))
                val regionHandle = ((LocalGridServer.REGION_X.toLong() * 256L) shl 32) or
                    ((LocalGridServer.REGION_Y.toLong() * 256L) and 0xFFFFFFFFL)
                sendMsg(Messages.mapItemRequest(aid, sid, app.linkpoint.core.net.MapItemType.AGENT_LOCATIONS, regionHandle))

                var chatPos: FloatArray? = null
                var mapItem: app.linkpoint.core.net.MapItemInfo? = null
                val queryDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < queryDeadline && (chatPos == null || mapItem == null)) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.ChatFromSimulator -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? Incoming.ChatFromSimulator
                                if (parsed?.message == "Rotated seat chat") chatPos = parsed.position
                            }

                            Msg.MapItemReply -> {
                                val parsed = Messages.parse(p.messageId, p.body) as? Incoming.MapItems
                                if (parsed?.itemType == app.linkpoint.core.net.MapItemType.AGENT_LOCATIONS) {
                                    mapItem = parsed.items.firstOrNull { it.id == aid }
                                }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val reportedChat = requireNotNull(chatPos) { "Expected ChatFromSimulator while seated on rotated prim" }
                assertEquals(expectedWorldPos.x, reportedChat[0], 0.01f)
                assertEquals(expectedWorldPos.y, reportedChat[1], 0.01f)
                assertEquals(expectedWorldPos.z, reportedChat[2], 0.01f)
                val reportedMap = requireNotNull(mapItem) { "Expected MapItemReply for seated avatar" }
                assertEquals(LocalGridServer.REGION_X.toLong() * 256L + expectedWorldPos.x.toLong(), reportedMap.globalX)
                assertEquals(LocalGridServer.REGION_Y.toLong() * 256L + expectedWorldPos.y.toLong(), reportedMap.globalY)

                // 3. Passive yaw update while seated must not spin the seated avatar on a prim.
                val turnedYaw = -1.1f
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = 0L,
                        bodyYaw = turnedYaw,
                    ),
                )
                val turnDeadline = System.currentTimeMillis() + 300
                var spunWhileSeated = false
                while (System.currentTimeMillis() < turnDeadline) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                            val cur = scene.findByFullId(aid)
                            val wt = cur?.let { scene.worldTransform(it) }
                            if (cur?.parentId == 10L && wt != null && abs(wt.second.dot(Quat.aroundZ(initialYaw))) < 0.998f) {
                                spunWhileSeated = true
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                assertFalse("Passive AgentUpdate body rotation must not spin a seated avatar", spunWhileSeated)
                val stillSeated = requireNotNull(scene.findByFullId(aid))
                assertEquals(10L, stillSeated.parentId)
                assertQuatRotationEquals(expectedLocalRot, stillSeated.rotation)
                val (_, stillWorldRot) = requireNotNull(scene.worldTransform(stillSeated))
                assertQuatRotationEquals(Quat.aroundZ(initialYaw), stillWorldRot)

                // 4. Sit on the pitched+rolled prim and verify all 3 quaternion components round-trip through ObjectUpdate.
                sendMsg(Messages.agentRequestSit(aid, sid, pitchedPrimId, 0.5f, 0.25f, 1.0f))
                sendMsg(Messages.agentSit(aid, sid))
                val pitchSitDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < pitchSitDeadline && scene.findByFullId(aid)?.parentId != 11L) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val pitchedAvatar = requireNotNull(scene.findByFullId(aid))
                assertEquals(11L, pitchedAvatar.parentId)
                assertTrue("Expected non-zero packed qx/qy on pitched+rolled prim", abs(pitchedAvatar.rotation.x) > 0.05f && abs(pitchedAvatar.rotation.y) > 0.05f)
                val (pitchedWorldPos, pitchedWorldRot) = requireNotNull(scene.worldTransform(pitchedAvatar))
                val expectedPitchedPos = Vec3(pitchedPrim.x, pitchedPrim.y, pitchedPrim.z) + pitchedPrimRot.rotate(Vec3(0.5f, 0.25f, 1.0f))
                assertEquals(expectedPitchedPos.x, pitchedWorldPos.x, 0.01f)
                assertEquals(expectedPitchedPos.y, pitchedWorldPos.y, 0.01f)
                assertEquals(expectedPitchedPos.z, pitchedWorldPos.z, 0.01f)
                assertQuatRotationEquals(Quat.aroundZ(initialYaw), pitchedWorldRot)

                // 5. Stand up resets parentId to 0 and applies the deferred seated bodyYaw (turnedYaw).
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                        bodyYaw = turnedYaw,
                    ),
                )
                val standDeadline = System.currentTimeMillis() + 2_000
                while (System.currentTimeMillis() < standDeadline && scene.findByFullId(aid)?.parentId != 0L) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.ObjectUpdate) {
                            val _ = scene.process(Received(p.messageId, p.body))
                        }
                    } catch (_: java.net.SocketTimeoutException) { }
                }
                val stoodAvatar = requireNotNull(scene.findByFullId(aid))
                assertEquals(0L, stoodAvatar.parentId)
                assertEquals(0f, stoodAvatar.rotation.x, 1e-4f)
                assertEquals(0f, stoodAvatar.rotation.y, 1e-4f)
                assertQuatRotationEquals(Quat.aroundZ(turnedYaw), stoodAvatar.rotation)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun viewerSessionSittingOnRotatedLinkedPrimMatchesWorldTransform(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-linked-rot-sit").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
            val childRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 6.0).toFloat())
            val rootPrim = LocalScenePrim(
                localId = 80L,
                name = "Rotated Root",
                x = 130f,
                y = 130f,
                z = LocalGridServer.TERRAIN_HEIGHT + 1f,
                sx = 2f,
                sy = 2f,
                sz = 1f,
                fullId = UUID(0x8888, 80L),
                rotation = rootRot,
            )
            val childPrimId = UUID(0x8888, 81L)
            val childPrim = LocalScenePrim(
                localId = 81L,
                name = "Rotated Child Seat",
                x = 1.5f,
                y = 0f,
                z = 0.5f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                fullId = childPrimId,
                parentId = 80L,
                rotation = childRot,
            )
            server.replaceSceneObjects(listOf(rootPrim, childPrim))

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "linked-rot-sit"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val _ = session.scene.awaitSceneValue(what = "avatar and linked rotated prims in scene") { scene ->
                if (scene.findByFullId(agentId) != null && scene.findByFullId(rootPrim.fullId) != null && scene.findByFullId(childPrimId) != null) {
                    true
                } else {
                    null
                }
            }

            val sitOffset = Vec3(0.4f, -0.3f, 1.0f)
            assertTrue(session.sitOn(childPrimId, sitOffset))
            session.awaitSitAndScene(timeoutMs = 3_000L, what = "seated on rotated linked child prim") {
                val me = session.scene.findByFullId(agentId)
                session.isSeated.value && me?.parentId == 81L
            }

            val me = requireNotNull(session.scene.findByFullId(agentId))
            val (worldPos, worldRot) = requireNotNull(session.scene.worldTransform(me))
            val childWorldPos = Vec3(rootPrim.x, rootPrim.y, rootPrim.z) + rootRot.rotate(Vec3(childPrim.x, childPrim.y, childPrim.z))
            val childWorldRot = (rootRot * childRot).normalized()
            val expectedWorldPos = childWorldPos + childWorldRot.rotate(sitOffset)
            assertEquals(expectedWorldPos.x, worldPos.x, 0.01f)
            assertEquals(expectedWorldPos.y, worldPos.y, 0.01f)
            assertEquals(expectedWorldPos.z, worldPos.z, 0.01f)
            val forward = worldRot.rotate(Vec3(1f, 0f, 0f))
            val up = worldRot.rotate(Vec3(0f, 0f, 1f))
            assertEquals(1f, cos(atan2(forward.y, forward.x)) * forward.x + sin(atan2(forward.y, forward.x)) * forward.y, 1e-3f)
            assertEquals(0f, forward.z, 1e-3f)
            assertEquals(1f, up.z, 1e-3f)
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun rotated90DegreeWallUpdatesBoundsAndBlocksRotatedExtent() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // Unrotated wall is 6m along X and 1m along Y; rotated 90 deg around Z it spans 1m on X and 6m on Y.
        val wall = LocalSimPhysics.PrimCollider(
            localId = 201L,
            x = 132f,
            y = 128f,
            z = terrain + 1.5f,
            sx = 6f,
            sy = 1f,
            sz = 3f,
            rotation = Quat.aroundZ((PI / 2.0).toFloat()),
        )
        assertEquals(131.5f, wall.minX, 1e-3f)
        assertEquals(132.5f, wall.maxX, 1e-3f)
        assertEquals(125.0f, wall.minY, 1e-3f)
        assertEquals(131.0f, wall.maxY, 1e-3f)
        assertEquals(terrain, wall.minZ, 1e-3f)
        assertEquals(terrain + 3f, wall.maxZ, 1e-3f)

        val colliders = listOf(wall)
        // Unrotated X extent (x = 134, y = 128) must be clear now that the wall is rotated 90 deg.
        assertFalse(
            "Point inside unrotated X extent must be clear after 90-degree rotation",
            LocalSimPhysics.intersectsAnyCollider(134f, 128f, terrain + 1f, colliders = colliders),
        )
        // Rotated Y extent (x = 132, y = 130.5) must intersect.
        assertTrue(
            "Point inside rotated Y extent must intersect",
            LocalSimPhysics.intersectsAnyCollider(132f, 130.5f, terrain + 1f, colliders = colliders),
        )

        // Walk East (+X) at y = 130.0 (outside unrotated Y=[127.5, 128.5], inside rotated Y=[125, 131]).
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = 129f,
            y = 130f,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
        )
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        repeat(60) {
            state = LocalSimPhysics.step(state, walkEast, colliders, terrain)
            assertFalse(
                "Avatar must not penetrate 90-degree rotated wall",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }
        assertEquals(131.5f - LocalSimPhysics.AVATAR_RADIUS, state.x, 0.02f)
        assertEquals(0f, state.vx, 1e-3f)
    }

    @Test
    fun diagonal45DegreeWallRejectsEmptyAabbCornersAndSlidesSmoothly() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // 8m long, 1m thick wall rotated +45 deg around Z (long axis runs SW-NE, normal runs NW-SE).
        val wall = LocalSimPhysics.PrimCollider(
            localId = 202L,
            x = 132f,
            y = 128f,
            z = terrain + 1.5f,
            sx = 8f,
            sy = 1f,
            sz = 3f,
            rotation = Quat.aroundZ((PI / 4.0).toFloat()),
        )
        val colliders = listOf(wall)

        // Corner of world AABB (NW corner: x = minX + 0.5, y = maxY - 0.5) is inside world AABB but outside OBB.
        val cornerX = wall.minX + 0.5f
        val cornerY = wall.maxY - 0.5f
        assertTrue("Corner should be inside rotated world AABB", wall.intersectsAabb(cornerX, cornerY, terrain + 1f))
        assertFalse(
            "Empty corner of rotated AABB must not intersect diagonal OBB",
            LocalSimPhysics.intersectsAnyCollider(cornerX, cornerY, terrain + 1f, colliders = colliders),
        )

        // Walk straight East (+X) into the NW face of the 45-degree wall: avatar must stop penetrating and slide NE (+X, +Y).
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = 129.5f,
            y = 128f,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
        )
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        repeat(40) {
            state = LocalSimPhysics.step(state, walkEast, colliders, terrain)
            assertFalse(
                "Avatar must never intersect 45-degree diagonal wall while sliding",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
            )
        }
        assertTrue("Avatar walking East into 45-degree SW-NE wall should slide North (+Y), got y=${state.y}", state.y > 129.0f)
        assertTrue("Avatar sliding along 45-degree wall should also advance East (+X), got x=${state.x}", state.x > 131.5f)
        assertTrue("Sliding velocity should have positive vy, got vy=${state.vy}", state.vy > 0.5f)
    }

    @Test
    fun tiltedRampIsWalkableWhileSteepTiltedWallBlocksHorizontally() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        // 20-degree ramp rising toward +X: negative Y-axis rotation tilts +X upward (+Z).
        val rampAngle = (-20.0 * PI / 180.0).toFloat()
        val ramp = LocalSimPhysics.PrimCollider(
            localId = 203L,
            x = 132f,
            y = 128f,
            z = terrain + 1.0f,
            sx = 6f,
            sy = 4f,
            sz = 0.2f,
            rotation = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), rampAngle),
        )
        val rampColliders = listOf(ramp)
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = 128.5f,
            y = 128f,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
        )
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        var peakZ = state.z
        repeat(40) {
            state = LocalSimPhysics.step(state, walkEast, rampColliders, terrain)
            if (state.z > peakZ) peakZ = state.z
            assertFalse(
                "Avatar walking up tilted ramp must not intersect ramp OBB (x=${state.x}, z=${state.z})",
                LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, rampColliders),
            )
        }
        assertTrue("Avatar should climb tilted ramp well above terrain, peakZ=$peakZ", peakZ > terrain + LocalSimPhysics.STANDING_HALF_HEIGHT + 1.5f)
        assertTrue("Avatar should advance horizontally up the ramp, x=${state.x}", state.x > 134f)

        // Steeply tilted prim (75 deg around Y, near-horizontal surface normal) must NOT act as a walkable floor.
        val steepAngle = (-75.0 * PI / 180.0).toFloat()
        val steepWall = LocalSimPhysics.PrimCollider(
            localId = 204L,
            x = 132f,
            y = 128f,
            z = terrain + 1.5f,
            sx = 3f,
            sy = 4f,
            sz = 0.2f,
            rotation = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), steepAngle),
        )
        val steepColliders = listOf(steepWall)
        val supportOnSteep = LocalSimPhysics.computeSupportHeight(
            x = 132f,
            y = 128f,
            currentZ = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            currentHalfH = LocalSimPhysics.STANDING_HALF_HEIGHT,
            terrainHeight = terrain,
            colliders = steepColliders,
        )
        assertEquals(terrain, supportOnSteep, 1e-4f)

        var blockedState = LocalSimPhysics.AvatarPhysicsState(
            x = 129f,
            y = 128f,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
        )
        repeat(40) {
            blockedState = LocalSimPhysics.step(blockedState, walkEast, steepColliders, terrain)
            assertFalse(
                "Avatar must not penetrate steeply tilted prim",
                LocalSimPhysics.intersectsAnyCollider(blockedState.x, blockedState.y, blockedState.z, blockedState.halfHeight, steepColliders),
            )
        }
        assertTrue("Steeply tilted prim must block avatar instead of acting as ramp, x=${blockedState.x}", blockedState.x < 132f)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, blockedState.z, 1e-3f)
    }

    @Test
    fun descendingTiltedRampsStaysGroundedForWalkRunCrouchJumpAndGroundSit() {
        data class RampConfig(
            val angleDeg: Double,
            val centerZ: Float,
            val startX: Float,
            val endXThreshold: Float,
        )
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val rampConfigs = listOf(
            RampConfig(20.0, terrain + 1.0f, 134.2f, 128.8f),
            RampConfig(45.0, terrain + 2.0f, 133.5f, 129.2f),
        )

        for ((angleDeg, centerZ, startX, endXThreshold) in rampConfigs) {
            val rampAngle = (-angleDeg * PI / 180.0).toFloat()
            val ramp = LocalSimPhysics.PrimCollider(
                localId = 210L + angleDeg.toLong(),
                x = 132f,
                y = 128f,
                z = centerZ,
                sx = 6f,
                sy = 4f,
                sz = 0.2f,
                rotation = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), rampAngle),
            )
            val colliders = listOf(ramp)
            val startSupport = LocalSimPhysics.computeSupportHeight(
                x = startX,
                y = 128f,
                currentZ = centerZ + 3f,
                currentHalfH = LocalSimPhysics.STANDING_HALF_HEIGHT,
                terrainHeight = terrain,
                colliders = colliders,
            )
            assertTrue("Expected elevated starting support on $angleDeg-deg ramp", startSupport > terrain + 1.0f)

            val modes = listOf(
                Triple(
                    "walk",
                    LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_NEG),
                    LocalSimPhysics.STANDING_HALF_HEIGHT,
                ),
                Triple(
                    "run",
                    LocalSimPhysics.AvatarControlInput(
                        controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG or app.linkpoint.core.net.AgentControl.FAST_AT,
                        alwaysRun = true,
                    ),
                    LocalSimPhysics.STANDING_HALF_HEIGHT,
                ),
                Triple(
                    "crouch",
                    LocalSimPhysics.AvatarControlInput(
                        controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG or app.linkpoint.core.net.AgentControl.UP_NEG,
                    ),
                    LocalSimPhysics.CROUCH_HALF_HEIGHT,
                ),
            )

            for ((label, input, expectedEndHalfH) in modes) {
                var state = LocalSimPhysics.AvatarPhysicsState(
                    x = startX,
                    y = 128f,
                    z = startSupport + LocalSimPhysics.STANDING_HALF_HEIGHT,
                    yaw = 0f,
                    grounded = true,
                    supportHeight = startSupport,
                )
                val initialZ = state.z
                repeat(70) { tick ->
                    state = LocalSimPhysics.step(state, input, colliders, terrain)
                    assertTrue(
                        "Avatar $label descending $angleDeg-deg ramp dropped grounded on tick $tick (x=${state.x}, z=${state.z}, vz=${state.vz})",
                        state.grounded,
                    )
                    assertEquals(
                        "Avatar $label descending $angleDeg-deg ramp should keep vz=0 on tick $tick",
                        0f,
                        state.vz,
                        1e-5f,
                    )
                    assertFalse(
                        "Avatar $label descending $angleDeg-deg ramp must not emit FALL_ID on tick $tick",
                        LocalGridServer.animationsFor(state).contains(AvatarAnimations.FALL_ID),
                    )
                    if (label == "crouch") {
                        assertTrue("Avatar crouching down $angleDeg-deg ramp must stay crouched on tick $tick", state.crouching)
                    }
                    assertFalse(
                        "Avatar $label descending $angleDeg-deg ramp must not intersect OBB on tick $tick",
                        LocalSimPhysics.intersectsAnyCollider(state.x, state.y, state.z, state.halfHeight, colliders),
                    )
                }
                assertTrue(
                    "Avatar $label should descend past ramp bottom on $angleDeg-deg ramp, x=${state.x}",
                    state.x < endXThreshold,
                )
                assertTrue(
                    "Avatar $label should descend from initialZ=$initialZ to terrain, z=${state.z}",
                    state.z < initialZ - 1.0f,
                )
                assertEquals(terrain + expectedEndHalfH, state.z, 1e-3f)
            }

            // Mid-descent jump and ground-sit must both succeed because grounded remains true on every descent tick.
            var midDescent = LocalSimPhysics.AvatarPhysicsState(
                x = startX,
                y = 128f,
                z = startSupport + LocalSimPhysics.STANDING_HALF_HEIGHT,
                yaw = 0f,
                grounded = true,
                supportHeight = startSupport,
            )
            val runDown = LocalSimPhysics.AvatarControlInput(
                controlFlags = app.linkpoint.core.net.AgentControl.AT_NEG or app.linkpoint.core.net.AgentControl.FAST_AT,
                alwaysRun = true,
            )
            repeat(5) {
                midDescent = LocalSimPhysics.step(midDescent, runDown, colliders, terrain)
                assertTrue("Expected grounded during mid-descent on $angleDeg-deg ramp", midDescent.grounded)
            }
            assertTrue("Expected mid-descent avatar to still be elevated on $angleDeg-deg ramp", midDescent.supportHeight > terrain + 0.3f)

            val jumped = LocalSimPhysics.step(
                midDescent,
                LocalSimPhysics.AvatarControlInput(
                    app.linkpoint.core.net.AgentControl.AT_NEG or app.linkpoint.core.net.AgentControl.UP_POS,
                ),
                colliders,
                terrain,
            )
            assertFalse("Jump while descending $angleDeg-deg ramp should become airborne", jumped.grounded)
            assertEquals(LocalSimPhysics.JUMP_VELOCITY, jumped.vz, 1e-4f)

            val satOnGround = LocalSimPhysics.step(
                midDescent,
                LocalSimPhysics.AvatarControlInput(
                    app.linkpoint.core.net.AgentControl.AT_NEG or app.linkpoint.core.net.AgentControl.SIT_ON_GROUND,
                ),
                colliders,
                terrain,
            )
            assertTrue("Ground-sit while descending $angleDeg-deg ramp should succeed", satOnGround.sittingOnGround)
            assertTrue("Ground-sit while descending $angleDeg-deg ramp should stay grounded", satOnGround.grounded)
            assertEquals(0f, satOnGround.vz, 1e-5f)
        }
    }

    @Test
    fun flatLedgeAndRampHighEdgeDropsStillTriggerFreeFall() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT

        // 1. Flat-to-flat drop of 0.25m (> 0.05m epsilon, < 0.35m ramp allowance) must still trigger free-fall.
        val lowFlatPlatform = LocalSimPhysics.PrimCollider(
            localId = 220L,
            x = 128f,
            y = 128f,
            z = terrain + 0.125f,
            sx = 2f,
            sy = 2f,
            sz = 0.25f,
        )
        val flatLedgeStart = LocalSimPhysics.AvatarPhysicsState(
            x = lowFlatPlatform.maxX + LocalSimPhysics.AVATAR_RADIUS - 0.05f,
            y = lowFlatPlatform.y,
            z = lowFlatPlatform.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = lowFlatPlatform.maxZ,
        )
        val afterFlatStepOff = LocalSimPhysics.step(
            state = flatLedgeStart,
            input = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS),
            colliders = listOf(lowFlatPlatform),
            terrainHeight = terrain,
        )
        assertFalse("Stepping off 0.25m flat ledge must enter free-fall", afterFlatStepOff.grounded)
        assertTrue("Stepping off 0.25m flat ledge must apply downward velocity", afterFlatStepOff.vz < 0f)
        assertEquals(listOf(AvatarAnimations.FALL_ID), LocalGridServer.animationsFor(afterFlatStepOff))

        // 2. Stepping off the high end of a 20-degree ramp (> 0.35m drop onto terrain) must still trigger free-fall.
        val rampAngle = (-20.0 * PI / 180.0).toFloat()
        val ramp = LocalSimPhysics.PrimCollider(
            localId = 221L,
            x = 132f,
            y = 128f,
            z = terrain + 1.0f,
            sx = 6f,
            sy = 4f,
            sz = 0.2f,
            rotation = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), rampAngle),
        )
        val rampColliders = listOf(ramp)
        val highEndX = 134.6f
        val highEndSupport = LocalSimPhysics.computeSupportHeight(
            x = highEndX,
            y = 128f,
            currentZ = terrain + 4f,
            currentHalfH = LocalSimPhysics.STANDING_HALF_HEIGHT,
            terrainHeight = terrain,
            colliders = rampColliders,
        )
        assertTrue("Expected high end of ramp to be well above terrain", highEndSupport > terrain + 1.5f)
        var rampEdgeState = LocalSimPhysics.AvatarPhysicsState(
            x = highEndX,
            y = 128f,
            z = highEndSupport + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = highEndSupport,
        )
        val walkEast = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        var enteredFreeFall = false
        repeat(15) {
            rampEdgeState = LocalSimPhysics.step(rampEdgeState, walkEast, rampColliders, terrain)
            if (!rampEdgeState.grounded && rampEdgeState.vz < 0f && LocalGridServer.animationsFor(rampEdgeState) == listOf(AvatarAnimations.FALL_ID)) {
                enteredFreeFall = true
            }
        }
        assertTrue("Walking off the high end of a ramp (> 0.35m drop) must trigger free-fall", enteredFreeFall)
    }

    @Test
    fun sitOnRotatedPrimUsesRotatedTopSurfaceAndHandlesDegenerateQuaternions() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val tiltedRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 6.0).toFloat())
        val tiltedPrim = LocalSimPhysics.PrimCollider(
            localId = 205L,
            x = 134f,
            y = 128f,
            z = terrain + 2f,
            sx = 4f,
            sy = 2f,
            sz = 1f,
            rotation = tiltedRot,
        )
        val start = LocalSimPhysics.AvatarPhysicsState(
            x = LocalGridServer.SPAWN_X,
            y = LocalGridServer.SPAWN_Y,
            z = LocalGridServer.SPAWN_Z,
        )
        val seated = LocalSimPhysics.sitOnPrim(start, tiltedPrim)
        val expectedTop = requireNotNull(tiltedPrim.verticalSurfaceAt(seated.x, seated.y)).topZ
        assertEquals(expectedTop, seated.supportHeight, 1e-4f)
        assertNotEquals("Rotated sit supportHeight should differ from unrotated z + sz*0.5", tiltedPrim.z + tiltedPrim.sz * 0.5f, seated.supportHeight, 1e-3f)

        // Non-unit quaternion normalizes safely to match unit 90-degree rotation.
        val nonUnit = LocalSimPhysics.PrimCollider(
            localId = 206L,
            x = 132f,
            y = 128f,
            z = terrain + 1f,
            sx = 4f,
            sy = 1f,
            sz = 2f,
            rotation = Quat(0f, 0f, 2f, 2f),
        )
        assertEquals(131.5f, nonUnit.minX, 1e-3f)
        assertEquals(132.5f, nonUnit.maxX, 1e-3f)
        assertEquals(126.0f, nonUnit.minY, 1e-3f)
        assertEquals(130.0f, nonUnit.maxY, 1e-3f)

        // Zero-length quaternion falls back safely to IDENTITY without NaN.
        val zeroQuat = LocalSimPhysics.PrimCollider(
            localId = 207L,
            x = 132f,
            y = 128f,
            z = terrain + 1f,
            sx = 4f,
            sy = 1f,
            sz = 2f,
            rotation = Quat(0f, 0f, 0f, 0f),
        )
        assertEquals(Quat.IDENTITY, zeroQuat.normalizedRotation)
        assertEquals(130.0f, zeroQuat.minX, 1e-4f)
        assertEquals(134.0f, zeroQuat.maxX, 1e-4f)
        assertFalse(zeroQuat.minX.isNaN())
    }

    @Test
    fun rotatedLinksetChildCollidesAndNudgesTeleportLandingAtComposedWorldTransform() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-rotated-linkset-obb").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val terrain = LocalGridServer.TERRAIN_HEIGHT
            // Root at (130, 128) rotated +90 deg around Z; child at local (4, 0, 0) -> world (130, 132)
            // with local rotation 0 -> world rotation +90 deg around Z (long 4m axis runs along world Y).
            val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
            val rootPrim = LocalScenePrim(
                localId = 90L,
                name = "Linkset Root",
                x = 130f,
                y = 128f,
                z = terrain + 0.5f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                fullId = UUID(0x9999, 90L),
                rotation = rootRot,
            )
            val childPrim = LocalScenePrim(
                localId = 91L,
                name = "Rotated Child Wall",
                x = 4f,
                y = 0f,
                z = 1f,
                sx = 4f,
                sy = 1f,
                sz = 3f,
                fullId = UUID(0x9999, 91L),
                parentId = 90L,
                rotation = Quat.IDENTITY,
            )
            server.replaceSceneObjects(listOf(rootPrim, childPrim))

            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "rot-linkset-tp"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val addr = InetAddress.getByName("127.0.0.1")
            val port = server.endpoint.udpPort

            DatagramSocket().use { socket ->
                socket.soTimeout = 150
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }
                var seq = 1
                fun sendMsg(msg: Outgoing) {
                    val bytes = PacketCodec.encode(seq++, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, addr, port))
                }
                fun sendHandshake() {
                    sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                    sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                }
                sendHandshake()

                val buf = ByteArray(8192)
                var ready = false
                val initDeadline = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < initDeadline && !ready) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.RegionHandshake) ready = true
                    } catch (_: java.net.SocketTimeoutException) {
                        sendHandshake()
                    }
                }
                assertTrue("Expected RegionHandshake", ready)

                // Teleport directly into the rotated child wall's rotated world extent at (130, 133.5, terrain + 1).
                val regionHandle = ((LocalGridServer.REGION_X.toLong() * 256L) shl 32) or
                    ((LocalGridServer.REGION_Y.toLong() * 256L) and 0xFFFFFFFFL)
                fun sendTeleport() {
                    sendMsg(Messages.teleportLocationRequest(aid, sid, regionHandle, 130f, 133.5f, terrain + 1f))
                }
                sendTeleport()

                var landed: Incoming.TeleportLocal? = null
                val tpDeadline = System.currentTimeMillis() + 5_000
                while (System.currentTimeMillis() < tpDeadline && landed == null) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.TeleportLocal) {
                            landed = Messages.parse(p.messageId, p.body) as? Incoming.TeleportLocal
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        sendTeleport()
                    }
                }
                val tp = requireNotNull(landed) { "Expected TeleportLocal response" }
                val expectedChildCollider = LocalSimPhysics.PrimCollider(
                    localId = 91L,
                    x = 130f,
                    y = 132f,
                    z = terrain + 1.5f,
                    sx = 4f,
                    sy = 1f,
                    sz = 3f,
                    rotation = rootRot,
                )
                assertFalse(
                    "Teleport landing (${tp.position[0]}, ${tp.position[1]}, ${tp.position[2]}) must be nudged clear of rotated linkset child",
                    expectedChildCollider.intersectsAvatar(tp.position[0], tp.position[1], tp.position[2]),
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun rotatedLinksetChildColliderResolvesTeleportLandingWithoutIntersection() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-rotated-linkset-tp").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val terrain = LocalGridServer.TERRAIN_HEIGHT
            // Root rotated 90 deg around Z; child wall sits at local (+3, 0, 0) -> world (130, 131)
            // with child local rotation 45 deg around Z -> world rotation 135 deg around Z.
            val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
            val childRot = Quat.aroundZ((PI / 4.0).toFloat())
            val rootPrim = LocalScenePrim(
                localId = 90L,
                name = "Linkset Root",
                x = 130f,
                y = 128f,
                z = terrain + 1.5f,
                sx = 1f,
                sy = 1f,
                sz = 3f,
                fullId = UUID(0x9999, 90L),
                rotation = rootRot,
            )
            val childPrim = LocalScenePrim(
                localId = 91L,
                name = "Rotated Child Wall",
                x = 3f,
                y = 0f,
                z = 0f,
                sx = 6f,
                sy = 0.5f,
                sz = 3f,
                fullId = UUID(0x9999, 91L),
                parentId = 90L,
                rotation = childRot,
            )
            server.replaceSceneObjects(listOf(rootPrim, childPrim))

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "linkset-obb-tp"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            // CONNECTED waits for AgentMovementComplete, but the server sends the
            // RegionHandshake and initial scene afterward. Establish the local-region
            // routing, scene baseline, and spawn position before issuing the named-region teleport.
            val _ = session.region.awaitStateValue(what = "initial local region handshake") { region ->
                region?.takeIf {
                    it.handle == LocalGridServer.LOCAL_REGION_HANDLE && it.name == LocalGridServer.REGION_NAME
                }
            }
            val _ = session.scene.awaitSceneValue(what = "avatar at spawn and rotated linkset in initial scene") { scene ->
                val me = scene.findByFullId(agentId) ?: return@awaitSceneValue null
                if (
                    scene.findByFullId(rootPrim.fullId) != null &&
                    scene.findByFullId(childPrim.fullId) != null &&
                    hypot(me.position.x - LocalGridServer.SPAWN_X, me.position.y - LocalGridServer.SPAWN_Y) <= 0.5f
                ) {
                    true
                } else {
                    null
                }
            }
            val _ = session.agentPosition.awaitStateValue(what = "initial spawn position") { pos ->
                pos?.takeIf { hypot(it.x - LocalGridServer.SPAWN_X, it.y - LocalGridServer.SPAWN_Y) <= 0.5f }
            }

            // CONNECTED waits for AgentMovementComplete, but the server sends the
            // RegionHandshake and initial scene afterward. Establish the local-region
            // routing and scene baseline before issuing the named-region teleport.
            val _ = session.region.awaitStateValue(what = "initial local region handshake") { region ->
                region?.takeIf {
                    it.handle == LocalGridServer.LOCAL_REGION_HANDLE && it.name == LocalGridServer.REGION_NAME
                }
            }
            val _ = session.scene.awaitSceneValue(what = "avatar at spawn and rotated linkset in initial scene") { scene ->
                val me = scene.findByFullId(agentId) ?: return@awaitSceneValue null
                if (
                    scene.findByFullId(rootPrim.fullId) != null &&
                    scene.findByFullId(childPrim.fullId) != null &&
                    hypot(me.position.x - LocalGridServer.SPAWN_X, me.position.y - LocalGridServer.SPAWN_Y) <= 0.5f
                ) {
                    true
                } else {
                    null
                }
            }

            // Teleport directly into the rotated child wall center at world (130, 131, terrain + 1).
            val childWorldPos = Vec3(rootPrim.x, rootPrim.y, rootPrim.z) + rootRot.rotate(Vec3(childPrim.x, childPrim.y, childPrim.z))
            val childWorldRot = (rootRot * childRot).normalized()
            val expectedChildCollider = LocalSimPhysics.PrimCollider(
                localId = childPrim.localId,
                x = childWorldPos.x,
                y = childWorldPos.y,
                z = childWorldPos.z,
                sx = childPrim.sx,
                sy = childPrim.sy,
                sz = childPrim.sz,
                rotation = childWorldRot,
            )

            session.teleport(
                LocalGridServer.REGION_NAME,
                childWorldPos.x,
                childWorldPos.y,
                terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            )
            // TeleportLocal reliably reports the simulator's resolved landing. The preceding
            // scene ObjectUpdate is unreliable, and a stationary avatar need not emit it again.
            val landed = session.agentPosition.awaitStateValue(what = "avatar landed clear of rotated child wall") { pos ->
                pos?.takeIf { hypot(it.x - LocalGridServer.SPAWN_X, it.y - LocalGridServer.SPAWN_Y) > 0.5f }
            }
            assertFalse(
                "Teleport landing must not intersect the rotated linkset child OBB",
                LocalSimPhysics.intersectsAnyCollider(
                    landed.x,
                    landed.y,
                    landed.z,
                    LocalSimPhysics.STANDING_HALF_HEIGHT,
                    listOf(expectedChildCollider),
                ),
            )
            val distFromRequested = hypot(landed.x - childWorldPos.x, landed.y - childWorldPos.y)
            assertTrue(
                "Horizontal OBB push-out should land close to the thin rotated wall (dist=$distFromRequested)",
                distFromRequested < 1.5f,
            )
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun serveUdpDropsZeroCodedAmplificationPacketsAndStaysResponsive(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-udp-zerocode-cap").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val host = InetAddress.getByName("127.0.0.1")
            DatagramSocket().use { attacker ->
                for (size in listOf(1_000, 4_000)) {
                    val payload = ByteArray(size)
                    payload[0] = PacketFlags.ZEROCODE.toByte()
                    payload[4] = 1
                    payload[6] = 0x01
                    var i = 7
                    while (i + 1 < payload.size) {
                        payload[i] = 0x00
                        payload[i + 1] = 0xFF.toByte()
                        i += 2
                    }
                    repeat(5) {
                        attacker.send(DatagramPacket(payload, payload.size, host, server.endpoint.udpPort))
                    }
                }
            }

            // Server UDP loop must remain healthy and serve a legitimate client connection.
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "zerocode-cap"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            val _ = session.scene.awaitSceneValue(what = "avatar present after malformed UDP packets") { scene ->
                scene.findByFullId(agentId)
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun requireTlsServesHttpsRejectsPlaintextAndExposesFingerprintAndHttpsCapabilities(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-tls").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            inviteCode = "84219033",
            requireTls = true,
        ).start()
        try {
            val ep = server.endpoint
            assertTrue("Expected tlsEnabled=true when requireTls=true", ep.tlsEnabled)
            val fp = ep.tlsCertSha256Fingerprint
            assertTrue("Expected non-blank SHA-256 fingerprint", !fp.isNullOrBlank())
            assertEquals("https://127.0.0.1:${ep.httpPort}/login", ep.loginUrl)

            // 1. Plaintext HTTP request to TLS socket must be rejected (no HTTP/1.1 200 response).
            Socket("127.0.0.1", ep.httpPort).use { plain ->
                plain.soTimeout = 3_000
                plain.getOutputStream().write("GET /get_grid_info HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray(Charsets.US_ASCII))
                plain.getOutputStream().flush()
                val rawResponse = runCatching { plain.getInputStream().readAllBytes() }.getOrDefault(ByteArray(0))
                val asText = String(rawResponse, Charsets.ISO_8859_1)
                assertFalse("Plaintext HTTP must not receive an HTTP response on TLS listener", asText.startsWith("HTTP/1.1"))
            }

            // 2. HTTPS /get_grid_info, login, and /seed/ return https:// URLs and match advertised fingerprint.
            val seenFingerprint = AtomicReference<String?>(null)
            val trustCapturing = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain!!.first()
                    val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                    seenFingerprint.set(
                        digest.toHexString(
                            HexFormat {
                                upperCase = true
                                bytes.byteSeparator = ":"
                            },
                        ),
                    )
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustCapturing), SecureRandom())
            }

            fun tlsRequest(
                method: String,
                path: String,
                body: ByteArray = ByteArray(0),
                contentType: String? = null,
                localBindIp: String = "127.0.0.1",
            ): Pair<Int, String> {
                val rawSock = Socket().apply {
                    bind(InetSocketAddress(localBindIp, 0))
                    connect(InetSocketAddress("127.0.0.1", ep.httpPort), 3_000)
                }
                val sslSock = (sslContext.socketFactory.createSocket(rawSock, "127.0.0.1", ep.httpPort, true) as SSLSocket).apply {
                    soTimeout = 5_000
                    startHandshake()
                }
                sslSock.use { sock ->
                    val headers = buildString {
                        append("$method $path HTTP/1.1\r\n")
                        append("Host: 127.0.0.1:${ep.httpPort}\r\n")
                        if (contentType != null) append("Content-Type: $contentType\r\n")
                        append("Content-Length: ${body.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    sock.getOutputStream().apply {
                        write(headers.toByteArray(Charsets.US_ASCII))
                        if (body.isNotEmpty()) write(body)
                        flush()
                    }
                    val respText = String(sock.getInputStream().readAllBytes(), Charsets.UTF_8)
                    val statusLine = respText.substringBefore("\r\n")
                    val statusCode = statusLine.split(' ')[1].toInt()
                    val respBody = respText.substringAfter("\r\n\r\n", "")
                    return statusCode to respBody
                }
            }

            val (infoStatus, infoBody) = tlsRequest("GET", "/get_grid_info")
            assertEquals(200, infoStatus)
            assertEquals(fp, seenFingerprint.get())
            assertTrue(
                "Expected https:// login URL in /get_grid_info, got: $infoBody",
                infoBody.contains("<login>https://127.0.0.1:${ep.httpPort}/login</login>"),
            )

            val loginXml = XmlRpc.methodCall(
                "login_to_simulator",
                mapOf(
                    "first" to "Ada",
                    "last" to "Lovelace",
                    "passwd" to LoginClient.hashPassword("84219033"),
                ),
            ).toByteArray(Charsets.UTF_8)
            val (loginStatus, loginBody) = tlsRequest("POST", "/login", loginXml, "text/xml")
            assertEquals(200, loginStatus)
            val loginMap = XmlRpc.parseResponse(loginBody) as Map<*, *>
            assertEquals("true", loginMap["login"])
            val seedCap = loginMap["seed_capability"] as String
            val mapUrl = loginMap["map-server-url"] as String
            assertTrue("Expected https:// seed_capability, got $seedCap", seedCap.startsWith("https://127.0.0.1:${ep.httpPort}/seed/"))
            assertTrue("Expected https:// map-server-url, got $mapUrl", mapUrl == "https://127.0.0.1:${ep.httpPort}/map")

            val seedPath = java.net.URI(seedCap).path
            val (seedStatus, seedBody) = tlsRequest("POST", seedPath, "<llsd><array/></llsd>".toByteArray(Charsets.UTF_8), "application/llsd+xml")
            assertEquals(200, seedStatus)
            assertTrue("Expected https:// EventQueueGet in /seed/ response", seedBody.contains("https://127.0.0.1:${ep.httpPort}/eq/"))
            assertTrue("Expected https:// FetchInventoryDescendents2 in /seed/ response", seedBody.contains("https://127.0.0.1:${ep.httpPort}/inv/"))
            assertFalse("Must not emit http:// capability URLs when TLS is active", seedBody.contains("http://"))
            assertTrue("Expected https:// asset capability", seedBody.contains("https://127.0.0.1:${ep.httpPort}/asset/"))
            val assetPath = seedPath.replace("/seed/", "/asset/") + "?texture_id=${UUID.randomUUID()}"
            val (assetReplayStatus, _) = tlsRequest("GET", assetPath, localBindIp = "127.0.0.2")
            assertEquals("Asset capability must also reject cross-IP replay", 403, assetReplayStatus)

            // 3. Capability token is bound to the authenticated client IP (127.0.0.1); replay from 127.0.0.2 gets 403.
            val (replayStatus, _) = tlsRequest(
                method = "POST",
                path = seedPath,
                body = "<llsd><array/></llsd>".toByteArray(Charsets.UTF_8),
                contentType = "application/llsd+xml",
                localBindIp = "127.0.0.2",
            )
            assertEquals("Capability token replay from a different client IP must be rejected with 403", 403, replayStatus)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun loopbackDefaultRemainsPlainHttpWithoutTls(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-loopback").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            assertFalse("Loopback server should default to plain HTTP", server.endpoint.tlsEnabled)
            assertEquals(null, server.endpoint.tlsCertSha256Fingerprint)
            assertTrue(server.endpoint.loginUrl.startsWith("http://127.0.0.1:"))
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpUpdateInventoryItemPersistsPropertiesAcrossUdpAndHttpFetchesAndRejectsMissingItems(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-inv-update").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "inv-update"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val rootFolderId = UUID.fromString(login.inventoryRootId)
            val target = InetAddress.getByName(login.simIp)

            // Resolve seed capabilities for HTTP FetchInventoryDescendents2 and FetchInventory2.
            val seedRes = http.post(
                login.seedCapability,
                app.linkpoint.core.llsd.Llsd.toXml(listOf("FetchInventoryDescendents2", "FetchInventory2")).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedRes.body) as Map<*, *>
            val fetchDescendents2Url = caps["FetchInventoryDescendents2"] as String
            val fetchInventory2Url = caps["FetchInventory2"] as String

            DatagramSocket().use { socket ->
                socket.soTimeout = 1_500
                var seq = 1
                fun sendMsg(message: Outgoing): Int {
                    val sentSeq = seq++
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(sentSeq, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                    return sentSeq
                }

                val buf = ByteArray(65_507)
                fun awaitPacketAck(expectedSeq: Int) {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.PacketAck) {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                if (r.u32().toInt() == expectedSeq) return
                            }
                        }
                    }
                    throw AssertionError("Timed out waiting for PacketAck($expectedSeq)")
                }

                fun awaitInventoryDescendents(expectedFolderId: UUID): Incoming.InventoryDescendents {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.InventoryDescendents) {
                            val decoded = Messages.parse(p.messageId, p.body) as Incoming.InventoryDescendents
                            if (decoded.folderId == expectedFolderId) return decoded
                        }
                    }
                    throw AssertionError("Timed out waiting for InventoryDescendents($expectedFolderId)")
                }

                fun awaitUpdateCreateReply(expectedCallbackId: Long): Incoming.UpdateCreateInventoryItem {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.UpdateCreateInventoryItem) {
                            val decoded = Messages.parse(p.messageId, p.body) as Incoming.UpdateCreateInventoryItem
                            if (expectedCallbackId in decoded.callbackIds) return decoded
                        }
                    }
                    throw AssertionError("Timed out waiting for UpdateCreateInventoryItem(callbackId=$expectedCallbackId)")
                }

                val circuitSeq = sendMsg(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
                awaitPacketAck(circuitSeq)

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, rootFolderId, ownerId = agentId))
                val rootDesc = awaitInventoryDescendents(rootFolderId)
                val notecardsFolder = rootDesc.folders.first { it.name == "Notecards" }

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val beforeDesc = awaitInventoryDescendents(notecardsFolder.id)
                val starterNote = beforeDesc.items.first { it.name == "Welcome" }
                val originalAssetId = starterNote.assetId

                val updateTxId = UUID.randomUUID()
                val updateCallbackId = 7001L
                val newGroupId = UUID.randomUUID()
                val edited = starterNote.copy(
                    name = "Updated Welcome Note",
                    description = "Edited on local grid",
                    groupId = newGroupId,
                    groupOwned = true,
                    groupMask = app.linkpoint.core.model.InventoryItem.PERM_COPY,
                    everyoneMask = app.linkpoint.core.model.InventoryItem.PERM_COPY,
                    nextOwnerMask = app.linkpoint.core.model.InventoryItem.PERM_COPY or app.linkpoint.core.model.InventoryItem.PERM_TRANSFER,
                    flags = 0x24,
                    saleType = 2,
                    salePrice = 150,
                    creationDate = 1_700_000_123,
                )
                val _ = sendMsg(
                    Messages.updateInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        item = edited,
                        transactionId = updateTxId,
                        callbackId = updateCallbackId,
                    ),
                )

                val reply = awaitUpdateCreateReply(updateCallbackId)
                assertTrue("UpdateInventoryItem should be approved", reply.simApproved)
                assertEquals(agentId, reply.agentId)
                assertEquals(updateTxId, reply.transactionId)
                assertEquals(listOf(updateCallbackId), reply.callbackIds)
                val confirmed = reply.items.single()
                assertEquals(starterNote.id, confirmed.id)
                assertEquals(originalAssetId, confirmed.assetId)
                assertEquals("Updated Welcome Note", confirmed.name)
                assertEquals("Edited on local grid", confirmed.description)
                assertEquals(newGroupId, confirmed.groupId)
                assertTrue(confirmed.groupOwned)
                assertEquals(edited.nextOwnerMask, confirmed.nextOwnerMask)
                assertEquals(0x24, confirmed.flags)
                assertEquals(2, confirmed.saleType)
                assertEquals(150, confirmed.salePrice)
                assertEquals(1_700_000_123, confirmed.creationDate)
                assertEquals(confirmed.computeCrc32(), confirmed.crc32)

                // Verify persistence via UDP FetchInventoryDescendents and folder version bump.
                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val afterDesc = awaitInventoryDescendents(notecardsFolder.id)
                assertEquals(beforeDesc.version + 1, afterDesc.version)
                val udpPersisted = afterDesc.items.single { it.id == starterNote.id }
                assertEquals("Updated Welcome Note", udpPersisted.name)
                assertEquals("Edited on local grid", udpPersisted.description)
                assertEquals(originalAssetId, udpPersisted.assetId)
                assertEquals(0x24, udpPersisted.flags)
                assertEquals(2, udpPersisted.saleType)
                assertEquals(150, udpPersisted.salePrice)
                assertEquals(1_700_000_123, udpPersisted.creationDate)

                // Verify persistence via HTTP FetchInventoryDescendents2 and FetchInventory2.
                val httpDescRes = http.post(
                    fetchDescendents2Url,
                    app.linkpoint.core.llsd.Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to notecardsFolder.id,
                                    "owner_id" to agentId,
                                    "fetch_folders" to true,
                                    "fetch_items" to true,
                                ),
                            ),
                        ),
                    ).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                )
                val httpDescMap = app.linkpoint.core.llsd.Llsd.parseXml(httpDescRes.body) as Map<*, *>
                val httpFolder = (httpDescMap["folders"] as List<*>).single() as Map<*, *>
                assertEquals(beforeDesc.version + 1, (httpFolder["version"] as Number).toInt())
                val httpFolderItem = (httpFolder["items"] as List<*>)
                    .map { it as Map<*, *> }
                    .single { it["item_id"] == starterNote.id }
                assertEquals("Updated Welcome Note", httpFolderItem["name"])
                assertEquals("Edited on local grid", httpFolderItem["desc"])
                assertEquals(originalAssetId, httpFolderItem["asset_id"])
                assertEquals(0x24, (httpFolderItem["flags"] as Number).toInt())
                assertEquals(1_700_000_123, (httpFolderItem["created_at"] as Number).toInt())
                val folderSale = httpFolderItem["sale_info"] as Map<*, *>
                assertEquals(2, (folderSale["sale_type"] as Number).toInt())
                assertEquals(150, (folderSale["sale_price"] as Number).toInt())

                val httpItemsRes = http.post(
                    fetchInventory2Url,
                    app.linkpoint.core.llsd.Llsd.toXml(
                        mapOf(
                            "items" to listOf(
                                mapOf("item_id" to starterNote.id, "owner_id" to agentId),
                            ),
                        ),
                    ).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                )
                val httpItemsMap = app.linkpoint.core.llsd.Llsd.parseXml(httpItemsRes.body) as Map<*, *>
                val fetchedItem = (httpItemsMap["items"] as List<*>).single() as Map<*, *>
                assertEquals("Updated Welcome Note", fetchedItem["name"])
                assertEquals(0x24, (fetchedItem["flags"] as Number).toInt())
                assertEquals(1_700_000_123, (fetchedItem["created_at"] as Number).toInt())
                val fetchedSale = fetchedItem["sale_info"] as Map<*, *>
                assertEquals(2, (fetchedSale["sale_type"] as Number).toInt())
                assertEquals(150, (fetchedSale["sale_price"] as Number).toInt())

                // Missing item update must be rejected with simApproved = false and must not create an orphan item.
                val missingId = UUID.randomUUID()
                val missingTxId = UUID.randomUUID()
                val missingCallbackId = 7002L
                val _ = sendMsg(
                    Messages.updateInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        item = starterNote.copy(id = missingId, name = "Ghost Item"),
                        transactionId = missingTxId,
                        callbackId = missingCallbackId,
                    ),
                )
                val rejected = awaitUpdateCreateReply(missingCallbackId)
                assertFalse("Missing item UpdateInventoryItem must return simApproved=false", rejected.simApproved)
                assertEquals(missingTxId, rejected.transactionId)
                assertEquals(listOf(missingCallbackId), rejected.callbackIds)

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val afterMissingDesc = awaitInventoryDescendents(notecardsFolder.id)
                assertFalse("Rejected update must not create an orphaned item", afterMissingDesc.items.any { it.id == missingId })
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpCopyAndLinkInventoryItemsResolveCreationCallbacksAndFailFastOnMissingTargets(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-inv-copy-link").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val scope = CoroutineScope(SupervisorJob())
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "inv-copy-link"))
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val rootFolderId = UUID.fromString(login.inventoryRootId)
            session.fetchInventoryFolder(rootFolderId)
            val notecardsFolder = session.inventory.awaitFirst(timeoutMs = 4_000L, what = "Notecards folder") { inv ->
                inv.folders.values.any { it.name == "Notecards" }
            }.folders.values.first { it.name == "Notecards" }

            session.fetchInventoryFolder(notecardsFolder.id)
            val starterNote = session.inventory.awaitFirst(timeoutMs = 4_000L, what = "Welcome starter note") { inv ->
                inv.items[notecardsFolder.id].orEmpty().any { it.name == "Welcome" }
            }.items[notecardsFolder.id].orEmpty().first { it.name == "Welcome" }

            val udpSource = app.linkpoint.core.inventory.UdpInventoryDataSource(
                packetSender = session.udpInventoryPacketSender,
            )

            // 1. Copy an account item via UdpInventoryDataSource; must return server UUID well under 3,000 ms timeout.
            val copiedIdStr = kotlinx.coroutines.withTimeout(1_500L) {
                udpSource.copyItem(
                    itemId = starterNote.id.toString(),
                    targetFolderId = notecardsFolder.id.toString(),
                    newName = "Copied Welcome Note",
                )
            }
            assertTrue("Expected non-null copied item UUID", !copiedIdStr.isNullOrBlank())
            val copiedId = UUID.fromString(copiedIdStr)
            assertNotEquals(starterNote.id, copiedId)

            // 2. Copy a library item into the user's Notecards folder.
            val libraryNotecardsId = UUID.nameUUIDFromBytes(
                "${LocalGridServer.LIBRARY_ROOT_ID}:Notecards".toByteArray(Charsets.UTF_8),
            )
            val libraryWelcomeId = UUID.nameUUIDFromBytes(
                "$libraryNotecardsId:Library Welcome Note".toByteArray(Charsets.UTF_8),
            )
            val copiedLibIdStr = kotlinx.coroutines.withTimeout(1_500L) {
                udpSource.copyItem(
                    itemId = libraryWelcomeId.toString(),
                    targetFolderId = notecardsFolder.id.toString(),
                    newName = "Copied Library Note",
                    oldAgentId = LocalGridServer.LIBRARY_OWNER_ID,
                )
            }
            assertTrue("Expected non-null copied library item UUID", !copiedLibIdStr.isNullOrBlank())
            val copiedLibId = UUID.fromString(copiedLibIdStr)
            assertNotEquals(libraryWelcomeId, copiedLibId)

            // 3. Link an existing item via UdpInventoryDataSource; must resolve PendingLinkRequest well under 3,000 ms.
            val linkIdStr = kotlinx.coroutines.withTimeout(1_500L) {
                udpSource.linkItem(
                    folderId = notecardsFolder.id.toString(),
                    targetId = starterNote.id.toString(),
                    assetType = 24,
                    invType = starterNote.invType,
                    name = "Welcome Link",
                    description = "Outfit/item link",
                )
            }
            assertTrue("Expected non-null link UUID", !linkIdStr.isNullOrBlank())
            val linkId = UUID.fromString(linkIdStr)
            assertNotEquals(starterNote.id, linkId)

            // 4. Missing-item copy must reject immediately via simApproved=false instead of timing out at 3,000 ms.
            val copyFailure = kotlinx.coroutines.withTimeout(1_500L) {
                runCatching {
                    udpSource.copyItem(
                        itemId = UUID.randomUUID().toString(),
                        targetFolderId = notecardsFolder.id.toString(),
                        newName = "Missing Copy",
                    )
                }.exceptionOrNull()
            }
            assertTrue(
                "Missing copy source should fail fast with IOException, got $copyFailure",
                copyFailure is java.io.IOException,
            )

            // 5. Missing-target link must reject immediately via simApproved=false instead of timing out at 3,000 ms.
            val linkFailure = kotlinx.coroutines.withTimeout(1_500L) {
                runCatching {
                    udpSource.linkItem(
                        folderId = notecardsFolder.id.toString(),
                        targetId = UUID.randomUUID().toString(),
                        assetType = 24,
                        invType = 7,
                        name = "Missing Link",
                        description = "",
                    )
                }.exceptionOrNull()
            }
            assertTrue(
                "Missing link target should fail fast with IOException, got $linkFailure",
                linkFailure is java.io.IOException,
            )

            // 6. Edit item properties via ViewerSession and confirm reload from LocalGridServer returns updated values.
            val updated = session.updateInventoryItemPropertiesAsync(
                itemId = starterNote.id,
                update = app.linkpoint.core.model.InventoryItemPropertiesUpdate(
                    name = "Session Edited Welcome",
                    description = "Saved via UDP UpdateInventoryItem",
                    saleType = 2,
                    salePrice = 42,
                ),
            )
            assertEquals("Session Edited Welcome", updated.name)
            session.fetchInventoryFolder(notecardsFolder.id, force = true)
            val reloadedItems = session.inventory.awaitFirst(timeoutMs = 4_000L, what = "reloaded folder items") { inv ->
                val list = inv.items[notecardsFolder.id].orEmpty()
                list.any { it.id == copiedId } &&
                    list.any { it.id == copiedLibId } &&
                    list.any { it.id == linkId } &&
                    list.any {
                        it.id == starterNote.id &&
                            it.name == "Session Edited Welcome" &&
                            it.description == "Saved via UDP UpdateInventoryItem" &&
                            it.saleType == 2 &&
                            it.salePrice == 42
                    }
            }.items[notecardsFolder.id].orEmpty()
            val reloadedLink = reloadedItems.single { it.id == linkId }
            assertEquals(starterNote.id, reloadedLink.assetId)
            assertEquals(24, reloadedLink.assetType)
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun standingAvatarWalksUpFlatCurbAndMultiStepStairs() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT

        // 1. Walking up a 0.20m flat curb while standing grounded succeeds without jumping.
        val curb = LocalSimPhysics.PrimCollider(
            localId = 301L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.10f,
            sx = 2.0f,
            sy = 4.0f,
            sz = 0.20f,
        )
        var state = LocalSimPhysics.AvatarPhysicsState(
            x = curb.minX - LocalSimPhysics.AVATAR_RADIUS - 0.10f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = terrain,
        )
        val walkForward = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)
        repeat(10) {
            state = LocalSimPhysics.step(state, walkForward, listOf(curb), terrain)
        }
        assertTrue("Standing avatar should walk onto 0.20m flat curb", state.x > curb.minX + 0.5f)
        assertTrue("Avatar should remain grounded on 0.20m flat curb", state.grounded)
        assertEquals(curb.maxZ, state.supportHeight, 1e-4f)
        assertEquals(curb.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, state.z, 1e-4f)

        // 2. Climbing a 4-step staircase of 0.25m flat risers reaches the top smoothly.
        val stairs = List(4) { idx ->
            val topZ = terrain + (idx + 1) * 0.25f
            LocalSimPhysics.PrimCollider(
                localId = 310L + idx,
                x = 130.5f + idx * 1.0f,
                y = LocalGridServer.SPAWN_Y,
                z = (terrain + topZ) * 0.5f,
                sx = 1.0f,
                sy = 4.0f,
                sz = topZ - terrain,
            )
        }
        var stairState = LocalSimPhysics.AvatarPhysicsState(
            x = stairs.first().minX - LocalSimPhysics.AVATAR_RADIUS - 0.10f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = terrain,
        )
        repeat(24) {
            stairState = LocalSimPhysics.step(stairState, walkForward, stairs, terrain)
            assertTrue("Avatar should stay grounded while climbing 0.25m flat stairs", stairState.grounded)
        }
        val topStep = stairs.last()
        assertTrue("Avatar should reach the top step of the flat staircase", stairState.x > topStep.minX)
        assertEquals(topStep.maxZ, stairState.supportHeight, 1e-4f)
        assertEquals(topStep.maxZ + LocalSimPhysics.STANDING_HALF_HEIGHT, stairState.z, 1e-4f)
    }

    @Test
    fun flatStepUpBlocksOnTallWallLowCeilingAndCrouchOrAirborne() {
        val terrain = LocalGridServer.TERRAIN_HEIGHT
        val walkForward = LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS)

        // 1. Standing avatar is blocked horizontally by a 0.35m flat wall (> MAX_FLAT_STEP_HEIGHT).
        val wall = LocalSimPhysics.PrimCollider(
            localId = 320L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.175f,
            sx = 2.0f,
            sy = 4.0f,
            sz = 0.35f,
        )
        val expectedWallStopX = wall.minX - LocalSimPhysics.AVATAR_RADIUS
        var wallState = LocalSimPhysics.AvatarPhysicsState(
            x = expectedWallStopX - 0.05f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = terrain,
        )
        repeat(5) {
            wallState = LocalSimPhysics.step(wallState, walkForward, listOf(wall), terrain)
        }
        assertEquals(expectedWallStopX, wallState.x, 1e-4f)
        assertEquals(0f, wallState.vx, 1e-4f)
        assertEquals(terrain, wallState.supportHeight, 1e-4f)

        // 2. Standing avatar is blocked horizontally on a 0.25m flat step under a low ceiling overhang.
        val stepWithCeiling = LocalSimPhysics.PrimCollider(
            localId = 321L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.125f,
            sx = 2.0f,
            sy = 4.0f,
            sz = 0.25f,
        )
        // Ceiling bottom at terrain + 2.15m: fits standing avatar on terrain (2.0m), not on 0.25m step (2.25m).
        val lowCeiling = LocalSimPhysics.PrimCollider(
            localId = 322L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 2.65f,
            sx = 4.0f,
            sy = 4.0f,
            sz = 1.0f,
        )
        val expectedStepStopX = stepWithCeiling.minX - LocalSimPhysics.AVATAR_RADIUS
        var ceilingState = LocalSimPhysics.AvatarPhysicsState(
            x = expectedStepStopX - 0.05f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            supportHeight = terrain,
        )
        repeat(5) {
            ceilingState = LocalSimPhysics.step(ceilingState, walkForward, listOf(stepWithCeiling, lowCeiling), terrain)
        }
        assertEquals(expectedStepStopX, ceilingState.x, 1e-4f)
        assertEquals(0f, ceilingState.vx, 1e-4f)
        assertEquals(terrain, ceilingState.supportHeight, 1e-4f)
        assertEquals(terrain + LocalSimPhysics.STANDING_HALF_HEIGHT, ceilingState.z, 1e-4f)

        // 3. Crouching avatar is blocked horizontally on a 0.20m flat curb.
        val curb = LocalSimPhysics.PrimCollider(
            localId = 323L,
            x = 131.0f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + 0.10f,
            sx = 2.0f,
            sy = 4.0f,
            sz = 0.20f,
        )
        val expectedCurbStopX = curb.minX - LocalSimPhysics.AVATAR_RADIUS
        val crouchStart = LocalSimPhysics.AvatarPhysicsState(
            x = expectedCurbStopX - 0.02f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.CROUCH_HALF_HEIGHT,
            yaw = 0f,
            grounded = true,
            crouching = true,
            supportHeight = terrain,
        )
        val crouchStep = LocalSimPhysics.step(
            crouchStart,
            LocalSimPhysics.AvatarControlInput(
                app.linkpoint.core.net.AgentControl.UP_NEG or app.linkpoint.core.net.AgentControl.AT_POS,
            ),
            listOf(curb),
            terrain,
        )
        assertTrue("Avatar should remain crouched", crouchStep.crouching)
        assertEquals(expectedCurbStopX, crouchStep.x, 1e-4f)
        assertEquals(0f, crouchStep.vx, 1e-4f)
        assertEquals(terrain, crouchStep.supportHeight, 1e-4f)

        // 4. Airborne avatar hitting the side of a 0.20m flat curb does not snap upward onto it.
        val airborneStart = LocalSimPhysics.AvatarPhysicsState(
            x = expectedCurbStopX - 0.02f,
            y = LocalGridServer.SPAWN_Y,
            z = terrain + LocalSimPhysics.STANDING_HALF_HEIGHT + 0.05f,
            yaw = 0f,
            vz = 1.0f,
            grounded = false,
            supportHeight = terrain,
        )
        val airborneStep = LocalSimPhysics.step(airborneStart, walkForward, listOf(curb), terrain)
        assertFalse("Airborne avatar should remain airborne", airborneStep.grounded)
        assertEquals(expectedCurbStopX, airborneStep.x, 1e-4f)
        assertEquals(0f, airborneStep.vx, 1e-4f)
    }

    @Test
    fun seatedBodyYawAppliesOnPrimStandUpAndWalksAlongNewHeading() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-prim-stand-yaw").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val seatId = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444")
            server.replaceSceneObjects(
                listOf(
                    LocalScenePrim(
                        localId = 10L,
                        name = "Yaw Seat",
                        x = LocalGridServer.SPAWN_X + 2f,
                        y = LocalGridServer.SPAWN_Y,
                        z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                        sx = 1.5f,
                        sy = 1.5f,
                        sz = 1f,
                        fullId = seatId,
                    ),
                ),
            )
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Prim Yaw", "local", deviceId = "prim-stand-yaw"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val remote = InetSocketAddress(login.simIp, login.simPort)
            var seq = 0

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }

                fun sendMsg(msg: Outgoing) {
                    val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(++seq, flags, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, remote))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun awaitAvatar(
                    timeoutMs: Long = 2_500L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", awaitAvatar { it.parentId == 0L } != null)

                // Establish pre-sit yaw = 0f (+X).
                sendUpdate(0L, 0f)

                // Sit on prim, turn away and turn back to 0f, then stand up: yaw must remain 0f.
                sendMsg(Messages.agentRequestSit(aid, sid, seatId, 0f, 0f, 0.55f))
                sendMsg(Messages.agentSit(aid, sid))
                assertTrue("Avatar should seat on prim", awaitAvatar { it.parentId == 10L }?.parentId == 10L)
                sendUpdate(0L, -1.2f)
                sendUpdate(0L, 0f)
                sendUpdate(app.linkpoint.core.net.AgentControl.STAND_UP, 0f)
                val stoodAfterTurnBack = requireNotNull(awaitAvatar { it.parentId == 0L })
                assertEquals(0L, stoodAfterTurnBack.parentId)
                assertEquals(0f, yawOf(stoodAfterTurnBack.rotation), 0.05f)

                // Sit again, rotate bodyYaw to +PI/2 (+Y) while seated: must not spin while seated.
                sendMsg(Messages.agentRequestSit(aid, sid, seatId, 0f, 0f, 0.55f))
                sendMsg(Messages.agentSit(aid, sid))
                assertTrue("Avatar should re-seat on prim", awaitAvatar { it.parentId == 10L }?.parentId == 10L)

                val targetYaw = (Math.PI / 2.0).toFloat()
                sendUpdate(0L, targetYaw)
                val spunWhileSeated = awaitAvatar(timeoutMs = 250L) {
                    it.parentId == 10L && abs(Messages.wrapAngle(yawOf(it.rotation))) > 0.05f
                }
                assertFalse(
                    "Seated avatar must not spin while seated",
                    spunWhileSeated != null &&
                        spunWhileSeated.parentId == 10L &&
                        abs(Messages.wrapAngle(yawOf(spunWhileSeated.rotation))) > 0.05f,
                )

                // Stand up with the same targetYaw: avatar must immediately face +PI/2.
                sendUpdate(app.linkpoint.core.net.AgentControl.STAND_UP, targetYaw)
                val stood = requireNotNull(awaitAvatar { it.parentId == 0L })
                assertEquals(0L, stood.parentId)
                assertEquals(
                    "Standing up from prim must apply deferred seated yaw",
                    targetYaw,
                    yawOf(stood.rotation),
                    0.05f,
                )

                // Walk forward with the exact same targetYaw (no further turn): must move along +Y, not stale +X.
                sendUpdate(app.linkpoint.core.net.AgentControl.AT_POS, targetYaw)
                val walked = requireNotNull(awaitAvatar { it.parentId == 0L && it.position.y > stood.position.y + 0.35f })
                assertTrue(
                    "Expected forward walk along +Y after prim stand-up, got delta=(${walked.position.x - stood.position.x}, ${walked.position.y - stood.position.y})",
                    walked.position.y > stood.position.y + 0.35f,
                )
                assertEquals(stood.position.x, walked.position.x, 0.1f)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun seatedBodyYawAppliesOnGroundStandUpAndWalksAlongNewHeading() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-ground-stand-yaw").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ground Yaw", "local", deviceId = "ground-stand-yaw"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val remote = InetSocketAddress(login.simIp, login.simPort)
            var seq = 0

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }

                fun sendMsg(msg: Outgoing) {
                    val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(++seq, flags, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, remote))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun decodeAnimations(packetBody: ByteArray): List<UUID>? {
                    val r = app.linkpoint.core.net.WireReader(packetBody)
                    if (r.uuid() != aid) return null
                    val count = r.u8()
                    return List(count) {
                        val animId = r.uuid()
                        r.s32()
                        animId
                    }
                }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun awaitAvatar(
                    timeoutMs: Long = 2_500L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                fun awaitAnimation(timeoutMs: Long = 2_500L, predicate: (List<UUID>) -> Boolean): Boolean {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.AvatarAnimation) {
                                val anims = decodeAnimations(p.body)
                                if (anims != null && predicate(anims)) return true
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return false
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", awaitAvatar { it.parentId == 0L } != null)

                sendUpdate(0L, 0f)
                sendUpdate(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND, 0f)
                assertTrue(
                    "Avatar should enter ground sit",
                    awaitAnimation { AvatarAnimations.isGroundSitting(it) },
                )

                // Rotate while ground-seated: avatar must not spin while seated.
                val targetYaw = (Math.PI / 2.0).toFloat()
                sendUpdate(0L, targetYaw)
                val spunWhileSeated = awaitAvatar(timeoutMs = 250L) {
                    abs(Messages.wrapAngle(yawOf(it.rotation))) > 0.05f
                }
                assertFalse(
                    "Ground-seated avatar must not spin while seated",
                    spunWhileSeated != null && abs(Messages.wrapAngle(yawOf(spunWhileSeated.rotation))) > 0.05f,
                )

                // Stand up with the same targetYaw: avatar must face +PI/2 and walk along +Y.
                sendUpdate(app.linkpoint.core.net.AgentControl.STAND_UP, targetYaw)
                val stood = requireNotNull(
                    awaitAvatar { abs(Messages.wrapAngle(yawOf(it.rotation) - targetYaw)) < 0.05f },
                )
                assertEquals(
                    "Standing up from ground sit must apply deferred seated yaw",
                    targetYaw,
                    yawOf(stood.rotation),
                    0.05f,
                )

                sendUpdate(app.linkpoint.core.net.AgentControl.AT_POS, targetYaw)
                val walked = requireNotNull(awaitAvatar { it.position.y > stood.position.y + 0.35f })
                assertTrue(
                    "Expected forward walk along +Y after ground stand-up, got delta=(${walked.position.x - stood.position.x}, ${walked.position.y - stood.position.y})",
                    walked.position.y > stood.position.y + 0.35f,
                )
                assertEquals(stood.position.x, walked.position.x, 0.1f)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun seatedBodyYawAppliesOnForcedStandUpWhenSeatRemoved() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-forced-stand-yaw").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val seatId = UUID.fromString("bbbbbbbb-1111-4222-8333-444444444444")
            server.replaceSceneObjects(
                listOf(
                    LocalScenePrim(
                        localId = 10L,
                        name = "Removable Seat",
                        x = LocalGridServer.SPAWN_X + 2f,
                        y = LocalGridServer.SPAWN_Y,
                        z = LocalGridServer.TERRAIN_HEIGHT + 0.5f,
                        sx = 1.5f,
                        sy = 1.5f,
                        sz = 1f,
                        fullId = seatId,
                    ),
                ),
            )
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Forced Yaw", "local", deviceId = "forced-stand-yaw"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val remote = InetSocketAddress(login.simIp, login.simPort)
            var seq = 0

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }

                fun sendMsg(msg: Outgoing) {
                    val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(++seq, flags, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, remote))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun awaitAvatar(
                    timeoutMs: Long = 2_500L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", awaitAvatar { it.parentId == 0L } != null)

                // Sit before sending any AgentUpdate (exercises hasPacketYaw == false path).
                sendMsg(Messages.agentRequestSit(aid, sid, seatId, 0f, 0f, 0.55f))
                val sitRespBuf = ByteArray(65_507)
                val sitRespDeadline = System.currentTimeMillis() + 2_000L
                var gotSitResp = false
                while (System.currentTimeMillis() < sitRespDeadline && !gotSitResp) {
                    val dp = DatagramPacket(sitRespBuf, sitRespBuf.size)
                    try {
                        socket.receive(dp)
                        if (PacketCodec.decode(sitRespBuf, dp.length).messageId == Msg.AvatarSitResponse) {
                            gotSitResp = true
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
                assertTrue("Expected AvatarSitResponse before AgentSit", gotSitResp)
                sendMsg(Messages.agentSit(aid, sid))
                assertTrue("Avatar should seat on prim", awaitAvatar { it.parentId == 10L }?.parentId == 10L)

                // Rotate bodyYaw while seated: must not spin while seated.
                val targetYaw = (Math.PI / 2.0).toFloat()
                sendUpdate(0L, targetYaw)
                val spunWhileSeated = awaitAvatar(timeoutMs = 250L) {
                    it.parentId == 10L && abs(Messages.wrapAngle(yawOf(it.rotation))) > 0.05f
                }
                assertFalse(
                    "Seated avatar must not spin before forced stand-up",
                    spunWhileSeated != null &&
                        spunWhileSeated.parentId == 10L &&
                        abs(Messages.wrapAngle(yawOf(spunWhileSeated.rotation))) > 0.05f,
                )

                // Remove the seat prim to trigger forced stand-up in replaceSceneObjects.
                server.replaceSceneObjects(emptyList())
                val stood = requireNotNull(awaitAvatar { it.parentId == 0L })
                assertEquals(0L, stood.parentId)
                assertEquals(
                    "Forced stand-up on seat removal must apply deferred seated yaw",
                    targetYaw,
                    yawOf(stood.rotation),
                    0.05f,
                )

                // Walk forward with the exact same targetYaw: must walk along +Y without another turn.
                sendUpdate(app.linkpoint.core.net.AgentControl.AT_POS, targetYaw)
                val walked = requireNotNull(awaitAvatar { it.parentId == 0L && it.position.y > stood.position.y + 0.35f })
                assertTrue(
                    "Expected forward walk along +Y after forced stand-up, got delta=(${walked.position.x - stood.position.x}, ${walked.position.y - stood.position.y})",
                    walked.position.y > stood.position.y + 0.35f,
                )
                assertEquals(stood.position.x, walked.position.x, 0.1f)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun constantYawTurnLeftRetainsIntegratedYawAcrossSitAndStandUp() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-turn-left-sit-stand").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Turn Sit", "local", deviceId = "turn-sit-stand"))
            val aid = UUID.fromString(login.agentId)
            val sid = UUID.fromString(login.sessionId)
            val remote = InetSocketAddress(login.simIp, login.simPort)
            var seq = 0

            DatagramSocket().use { socket ->
                socket.soTimeout = 100
                val _ = runCatching { socket.receiveBufferSize = 512 * 1024 }

                fun sendMsg(msg: Outgoing) {
                    val flags = if (msg.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(++seq, flags, msg.id, msg.body)
                    socket.send(DatagramPacket(bytes, bytes.size, remote))
                }

                fun sendUpdate(controlFlags: Long, bodyYaw: Float) {
                    sendMsg(
                        Messages.agentUpdate(
                            agentId = aid,
                            sessionId = sid,
                            cameraX = LocalGridServer.SPAWN_X,
                            cameraY = LocalGridServer.SPAWN_Y,
                            cameraZ = LocalGridServer.SPAWN_Z,
                            controlFlags = controlFlags,
                            bodyYaw = bodyYaw,
                        ),
                    )
                }

                fun decodeAvatar(packetBody: ByteArray) = ObjectDecoder.decode(Msg.ObjectUpdate, packetBody)
                    .filterIsInstance<ObjectChange.Full>()
                    .map { it.obj }
                    .firstOrNull { it.fullId == aid }

                fun decodeAnimations(packetBody: ByteArray): List<UUID>? {
                    val r = app.linkpoint.core.net.WireReader(packetBody)
                    if (r.uuid() != aid) return null
                    val count = r.u8()
                    return List(count) {
                        val animId = r.uuid()
                        r.s32()
                        animId
                    }
                }

                fun yawOf(rot: Quat): Float = Messages.wrapAngle(2f * atan2(rot.z, rot.w))

                fun awaitAvatar(
                    timeoutMs: Long = 2_500L,
                    predicate: (app.linkpoint.core.scene.SimObject) -> Boolean,
                ): app.linkpoint.core.scene.SimObject? {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: app.linkpoint.core.scene.SimObject? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val obj = decodeAvatar(p.body)
                                if (obj != null) {
                                    last = obj
                                    if (predicate(obj)) return obj
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return last
                }

                fun awaitAnimation(timeoutMs: Long = 2_500L, predicate: (List<UUID>) -> Boolean): Boolean {
                    val buf = ByteArray(65_507)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.AvatarAnimation) {
                                val anims = decodeAnimations(p.body)
                                if (anims != null && predicate(anims)) return true
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                        }
                    }
                    return false
                }

                sendMsg(Messages.useCircuitCode(login.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, login.circuitCode))
                assertTrue("Peer should receive spawn ObjectUpdate", awaitAvatar { it.parentId == 0L } != null)

                // Turn left with constant bodyYaw = 0f, then stop and capture integrated yaw.
                sendUpdate(app.linkpoint.core.net.AgentControl.TURN_LEFT, 0f)
                assertTrue("Expected integrated yaw > 0.25 rad", awaitAvatar { yawOf(it.rotation) > 0.25f } != null)
                sendUpdate(0L, 0f)
                val stopped = requireNotNull(awaitAvatar { abs(it.angularVelocity.z) < 1e-3f })
                val integratedYaw = yawOf(stopped.rotation)
                assertTrue("Expected non-zero integrated yaw, got $integratedYaw", integratedYaw > 0.25f)

                // Sit on ground, send constant bodyYaw = 0f while seated, then stand up.
                sendUpdate(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND, 0f)
                assertTrue("Avatar should enter ground sit", awaitAnimation { AvatarAnimations.isGroundSitting(it) })
                sendUpdate(0L, 0f)
                sendUpdate(app.linkpoint.core.net.AgentControl.STAND_UP, 0f)
                assertTrue("Avatar should leave ground sit", awaitAnimation { !AvatarAnimations.isGroundSitting(it) })

                // Walk forward with constant bodyYaw = 0f: integrated yaw must remain intact instead of snapping to 0f.
                sendUpdate(app.linkpoint.core.net.AgentControl.AT_POS, 0f)
                val afterWalk = requireNotNull(awaitAvatar { it.velocity.x != 0f || it.velocity.y != 0f })
                assertEquals(
                    "Constant-yaw TURN_LEFT client must retain integrated yaw across sit and stand-up",
                    integratedYaw,
                    yawOf(afterWalk.rotation),
                    0.05f,
                )
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpCreateInventoryItemSupportsAllAssetTypesAndRejectsMissingFolders(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-inv-create").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "inv-create"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val rootFolderId = UUID.fromString(login.inventoryRootId)
            val target = InetAddress.getByName(login.simIp)

            val seedRes = http.post(
                login.seedCapability,
                app.linkpoint.core.llsd.Llsd.toXml(listOf("FetchInventoryDescendents2")).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedRes.body) as Map<*, *>
            val fetchDescendents2Url = caps["FetchInventoryDescendents2"] as String

            suspend fun fetchHttpFolder(folderId: UUID): Map<*, *> {
                val reqXml = app.linkpoint.core.llsd.Llsd.toXml(
                    mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to agentId,
                                "fetch_folders" to true,
                                "fetch_items" to true,
                                "sort_order" to 0,
                            ),
                        ),
                    ),
                )
                val res = http.post(fetchDescendents2Url, reqXml.toByteArray(Charsets.UTF_8), "application/llsd+xml")
                val parsed = app.linkpoint.core.llsd.Llsd.parseXml(res.body) as Map<*, *>
                val folders = parsed["folders"] as List<*>
                return folders.single() as Map<*, *>
            }

            DatagramSocket().use { socket ->
                socket.soTimeout = 1_500
                var seq = 1
                fun sendMsg(message: Outgoing): Int {
                    val sentSeq = seq++
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(sentSeq, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                    return sentSeq
                }

                val buf = ByteArray(65_507)
                fun awaitPacketAck(expectedSeq: Int) {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.PacketAck) {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                if (r.u32().toInt() == expectedSeq) return
                            }
                        }
                    }
                    throw AssertionError("Timed out waiting for PacketAck($expectedSeq)")
                }

                fun awaitInventoryDescendents(expectedFolderId: UUID): Incoming.InventoryDescendents {
                    val deadline = System.currentTimeMillis() + 3_000L
                    val accFolders = LinkedHashMap<UUID, app.linkpoint.core.model.InventoryFolder>()
                    val accItems = LinkedHashMap<UUID, app.linkpoint.core.model.InventoryItem>()
                    var lastOwnerId: UUID = Messages.NULL_UUID
                    var lastVersion = 0
                    var expectedTotal = -1
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.InventoryDescendents) {
                            val decoded = Messages.parse(p.messageId, p.body) as Incoming.InventoryDescendents
                            if (decoded.folderId == expectedFolderId) {
                                lastOwnerId = decoded.ownerId
                                lastVersion = decoded.version
                                expectedTotal = decoded.descendents
                                decoded.folders.forEach { accFolders[it.id] = it }
                                decoded.items.forEach { accItems[it.id] = it }
                                if (expectedTotal <= 0 || accFolders.size + accItems.size >= expectedTotal) {
                                    return Incoming.InventoryDescendents(
                                        folderId = expectedFolderId,
                                        ownerId = lastOwnerId,
                                        version = lastVersion,
                                        descendents = expectedTotal,
                                        folders = accFolders.values.toList(),
                                        items = accItems.values.toList(),
                                    )
                                }
                            }
                        }
                    }
                    throw AssertionError("Timed out waiting for InventoryDescendents($expectedFolderId)")
                }

                fun awaitAckAndUpdateCreateReply(
                    expectedSeq: Int,
                    expectedCallbackId: Long,
                ): Incoming.UpdateCreateInventoryItem {
                    var acked = false
                    var reply: Incoming.UpdateCreateInventoryItem? = null
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline && (!acked || reply == null)) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        when (p.messageId) {
                            Msg.PacketAck -> {
                                val r = WireReader(p.body)
                                repeat(r.u8()) {
                                    if (r.u32().toInt() == expectedSeq) acked = true
                                }
                            }

                            Msg.UpdateCreateInventoryItem -> {
                                val decoded = Messages.parse(p.messageId, p.body) as Incoming.UpdateCreateInventoryItem
                                if (expectedCallbackId in decoded.callbackIds) {
                                    reply = decoded
                                }
                            }
                        }
                    }
                    assertTrue("Expected PacketAck($expectedSeq) for CreateInventoryItem", acked)
                    return requireNotNull(reply) {
                        "Timed out waiting for UpdateCreateInventoryItem(callbackId=$expectedCallbackId)"
                    }
                }

                val circuitSeq = sendMsg(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
                awaitPacketAck(circuitSeq)

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, rootFolderId, ownerId = agentId))
                val rootDesc = awaitInventoryDescendents(rootFolderId)
                val notecardsFolder = rootDesc.folders.first { it.name == "Notecards" }

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                var expectedVersion = awaitInventoryDescendents(notecardsFolder.id).version
                assertEquals(expectedVersion, (fetchHttpFolder(notecardsFolder.id)["version"] as Number).toInt())

                data class CreateSpec(
                    val name: String,
                    val description: String,
                    val assetType: Int,
                    val invType: Int,
                    val wearableType: Int,
                    val expectedFlags: Int,
                    val nextOwnerMask: Long,
                )

                val specs = listOf(
                    CreateSpec("New Notecard", "Local note", 7, 7, 0, 0, app.linkpoint.core.model.InventoryItem.PERM_ALL),
                    CreateSpec("New Script", "Local script", 10, 10, 0, 0, app.linkpoint.core.model.InventoryItem.PERM_COPY),
                    CreateSpec("New Gesture", "Local gesture", 21, 21, 0, 0, app.linkpoint.core.model.InventoryItem.PERM_TRANSFER),
                    CreateSpec("New Shirt", "Local wearable", 5, 18, 4, 4, app.linkpoint.core.model.InventoryItem.PERM_ALL),
                    CreateSpec("New Landmark", "Local landmark", 3, 3, 0, 0, app.linkpoint.core.model.InventoryItem.PERM_COPY),
                    CreateSpec("New Material", "Local PBR material", 57, 25, 0, 0, app.linkpoint.core.model.InventoryItem.PERM_ALL),
                )

                val createdIds = ArrayList<UUID>(specs.size)
                specs.forEachIndexed { index, spec ->
                    val txId = if (spec.invType == 18) Messages.NULL_UUID else UUID.randomUUID()
                    val callbackId = 9_100L + index
                    val createSeq = sendMsg(
                        Messages.createInventoryItem(
                            agentId = agentId,
                            sessionId = sessionId,
                            folderId = notecardsFolder.id,
                            transactionId = txId,
                            callbackId = callbackId,
                            nextOwnerMask = spec.nextOwnerMask,
                            assetType = spec.assetType,
                            invType = spec.invType,
                            wearableType = spec.wearableType,
                            name = spec.name,
                            description = spec.description,
                        ),
                    )
                    val reply = awaitAckAndUpdateCreateReply(createSeq, callbackId)
                    assertTrue("CreateInventoryItem for ${spec.name} should be approved", reply.simApproved)
                    assertEquals(agentId, reply.agentId)
                    assertEquals(txId, reply.transactionId)
                    assertEquals(listOf(callbackId), reply.callbackIds)

                    val created = reply.items.single()
                    assertNotEquals(Messages.NULL_UUID, created.id)
                    assertTrue("Expected non-null assetId for ${spec.name}", created.assetId != null && created.assetId != Messages.NULL_UUID)
                    assertEquals(notecardsFolder.id, created.parentId)
                    assertEquals(spec.name, created.name)
                    assertEquals(spec.description, created.description)
                    assertEquals(spec.assetType, created.assetType)
                    assertEquals(spec.invType, created.invType)
                    assertEquals(spec.expectedFlags, created.flags)
                    assertEquals(spec.nextOwnerMask, created.nextOwnerMask)
                    assertEquals(created.computeCrc32(), created.crc32)
                    createdIds += created.id

                    expectedVersion += 1
                    val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                    val udpAfter = awaitInventoryDescendents(notecardsFolder.id)
                    assertEquals(expectedVersion, udpAfter.version)
                    assertTrue("UDP fetch should include ${spec.name}", udpAfter.items.any { it.id == created.id })

                    val httpAfter = fetchHttpFolder(notecardsFolder.id)
                    assertEquals(expectedVersion, (httpAfter["version"] as Number).toInt())
                    val httpItems = httpAfter["items"] as List<*>
                    assertTrue(
                        "HTTP FetchInventoryDescendents2 should include ${spec.name}",
                        httpItems.any { (it as Map<*, *>)["item_id"] == created.id },
                    )
                }

                // Creating an item in a nonexistent folder must return simApproved=false and leave inventory unchanged.
                val missingFolderId = UUID.randomUUID()
                val missingTxId = UUID.randomUUID()
                val missingCallbackId = 9_999L
                val missingSeq = sendMsg(
                    Messages.createInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        folderId = missingFolderId,
                        transactionId = missingTxId,
                        callbackId = missingCallbackId,
                        nextOwnerMask = app.linkpoint.core.model.InventoryItem.PERM_ALL,
                        assetType = 7,
                        invType = 7,
                        wearableType = 0,
                        name = "Should Fail",
                        description = "Missing folder",
                    ),
                )
                val rejected = awaitAckAndUpdateCreateReply(missingSeq, missingCallbackId)
                assertFalse("CreateInventoryItem for missing folder must be rejected", rejected.simApproved)
                assertEquals(missingTxId, rejected.transactionId)
                assertEquals(Messages.NULL_UUID, rejected.items.single().id)
                assertEquals(missingFolderId, rejected.items.single().parentId)

                val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, notecardsFolder.id, ownerId = agentId))
                val afterRejectedUdp = awaitInventoryDescendents(notecardsFolder.id)
                assertEquals(expectedVersion, afterRejectedUdp.version)
                assertEquals(createdIds.size + 1, afterRejectedUdp.items.size)
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun udpInventoryFolderAndItemMutationsIncrementVersionsAndGuardTreeIntegrity(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-grid-inv-mutations").toFile()
        val server = LocalGridServer(
            dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            bindAddress = "127.0.0.1",
        ).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "inv-mut"))
            val agentId = UUID.fromString(login.agentId)
            val sessionId = UUID.fromString(login.sessionId)
            val rootFolderId = UUID.fromString(login.inventoryRootId)
            val target = InetAddress.getByName(login.simIp)

            val seedRes = http.post(
                login.seedCapability,
                app.linkpoint.core.llsd.Llsd.toXml(listOf("FetchInventoryDescendents2")).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
            )
            val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedRes.body) as Map<*, *>
            val fetchDescendents2Url = caps["FetchInventoryDescendents2"] as String

            suspend fun fetchHttpFolder(folderId: UUID): Map<*, *> {
                val reqXml = app.linkpoint.core.llsd.Llsd.toXml(
                    mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to agentId,
                                "fetch_folders" to true,
                                "fetch_items" to true,
                                "sort_order" to 0,
                            ),
                        ),
                    ),
                )
                val res = http.post(fetchDescendents2Url, reqXml.toByteArray(Charsets.UTF_8), "application/llsd+xml")
                val parsed = app.linkpoint.core.llsd.Llsd.parseXml(res.body) as Map<*, *>
                val folders = parsed["folders"] as List<*>
                return folders.single() as Map<*, *>
            }

            DatagramSocket().use { socket ->
                socket.soTimeout = 1_500
                var seq = 1
                fun sendMsg(message: Outgoing): Int {
                    val sentSeq = seq++
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(sentSeq, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, login.simPort))
                    return sentSeq
                }

                val buf = ByteArray(65_507)
                fun awaitPacketAck(expectedSeq: Int) {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.PacketAck) {
                            val r = WireReader(p.body)
                            repeat(r.u8()) {
                                if (r.u32().toInt() == expectedSeq) return
                            }
                        }
                    }
                    throw AssertionError("Timed out waiting for PacketAck($expectedSeq)")
                }

                fun awaitInventoryDescendents(expectedFolderId: UUID): Incoming.InventoryDescendents {
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        socket.receive(dp)
                        val p = PacketCodec.decode(buf, dp.length)
                        if (p.messageId == Msg.InventoryDescendents) {
                            val decoded = Messages.parse(p.messageId, p.body) as Incoming.InventoryDescendents
                            if (decoded.folderId == expectedFolderId) return decoded
                        }
                    }
                    throw AssertionError("Timed out waiting for InventoryDescendents($expectedFolderId)")
                }

                suspend fun fetchBothAndAssertMatchingVersion(folderId: UUID): Incoming.InventoryDescendents {
                    val _ = sendMsg(Messages.fetchInventoryDescendents(agentId, sessionId, folderId, ownerId = agentId))
                    val udp = awaitInventoryDescendents(folderId)
                    val httpFolder = fetchHttpFolder(folderId)
                    assertEquals(
                        "UDP and HTTP folder versions must match for $folderId",
                        udp.version,
                        (httpFolder["version"] as Number).toInt(),
                    )
                    return udp
                }

                val circuitSeq = sendMsg(Messages.useCircuitCode(login.circuitCode, sessionId, agentId))
                awaitPacketAck(circuitSeq)

                val baselineRoot = fetchBothAndAssertMatchingVersion(rootFolderId)
                var rootVersion = baselineRoot.version
                val notecardsFolder = baselineRoot.folders.first { it.name == "Notecards" }
                val baselineNotecards = fetchBothAndAssertMatchingVersion(notecardsFolder.id)
                var notecardsVersion = baselineNotecards.version
                val starterNote = baselineNotecards.items.first { it.name == "Welcome" }

                // 1. CreateInventoryFolder increments parent folder version.
                val folderA = UUID.randomUUID()
                val folderB = UUID.randomUUID()
                val childOfA = UUID.randomUUID()
                awaitPacketAck(sendMsg(Messages.createInventoryFolder(agentId, sessionId, folderA, rootFolderId, "Folder A")))
                rootVersion += 1
                assertEquals(rootVersion, fetchBothAndAssertMatchingVersion(rootFolderId).version)

                awaitPacketAck(sendMsg(Messages.createInventoryFolder(agentId, sessionId, folderB, rootFolderId, "Folder B")))
                rootVersion += 1
                assertEquals(rootVersion, fetchBothAndAssertMatchingVersion(rootFolderId).version)

                var folderAVersion = fetchBothAndAssertMatchingVersion(folderA).version
                var folderBVersion = fetchBothAndAssertMatchingVersion(folderB).version
                awaitPacketAck(sendMsg(Messages.createInventoryFolder(agentId, sessionId, childOfA, folderA, "Child A")))
                folderAVersion += 1
                assertEquals(folderAVersion, fetchBothAndAssertMatchingVersion(folderA).version)

                // 2. UpdateInventoryFolder increments both the updated folder and its parent folder version.
                awaitPacketAck(sendMsg(Messages.updateInventoryFolder(agentId, sessionId, folderA, rootFolderId, "Folder A Renamed")))
                rootVersion += 1
                folderAVersion += 1
                val rootAfterRename = fetchBothAndAssertMatchingVersion(rootFolderId)
                assertEquals(rootVersion, rootAfterRename.version)
                assertEquals("Folder A Renamed", rootAfterRename.folders.first { it.id == folderA }.name)
                assertEquals(folderAVersion, fetchBothAndAssertMatchingVersion(folderA).version)

                // 3. MoveInventoryFolder increments source parent, destination parent, and moved folder versions.
                val childVersionBeforeMove = fetchBothAndAssertMatchingVersion(childOfA).version
                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, childOfA, folderB)))
                folderAVersion += 1
                folderBVersion += 1
                val folderAAfterMove = fetchBothAndAssertMatchingVersion(folderA)
                val folderBAfterMove = fetchBothAndAssertMatchingVersion(folderB)
                val childAfterMove = fetchBothAndAssertMatchingVersion(childOfA)
                assertEquals(folderAVersion, folderAAfterMove.version)
                assertEquals(folderBVersion, folderBAfterMove.version)
                assertEquals(childVersionBeforeMove + 1, childAfterMove.version)
                assertFalse(folderAAfterMove.folders.any { it.id == childOfA })
                assertTrue(folderBAfterMove.folders.any { it.id == childOfA })

                // 4. MoveInventoryItem increments both source and destination folder versions.
                awaitPacketAck(sendMsg(Messages.moveInventoryItem(agentId, sessionId, starterNote.id, folderB, "Moved Welcome")))
                notecardsVersion += 1
                folderBVersion += 1
                val notecardsAfterMove = fetchBothAndAssertMatchingVersion(notecardsFolder.id)
                val folderBAfterItemMove = fetchBothAndAssertMatchingVersion(folderB)
                assertEquals(notecardsVersion, notecardsAfterMove.version)
                assertEquals(folderBVersion, folderBAfterItemMove.version)
                assertFalse(notecardsAfterMove.items.any { it.id == starterNote.id })
                assertTrue(folderBAfterItemMove.items.any { it.id == starterNote.id && it.name == "Moved Welcome" })

                // 5. RemoveInventoryItem increments containing folder version.
                awaitPacketAck(sendMsg(Messages.removeInventoryItem(agentId, sessionId, starterNote.id)))
                folderBVersion += 1
                val folderBAfterRemoveItem = fetchBothAndAssertMatchingVersion(folderB)
                assertEquals(folderBVersion, folderBAfterRemoveItem.version)
                assertFalse(folderBAfterRemoveItem.items.any { it.id == starterNote.id })

                // 6. PurgeInventoryDescendents removes descendants and increments purged folder version.
                awaitPacketAck(sendMsg(Messages.purgeInventoryDescendents(agentId, sessionId, folderB)))
                folderBVersion += 1
                val folderBAfterPurge = fetchBothAndAssertMatchingVersion(folderB)
                assertEquals(folderBVersion, folderBAfterPurge.version)
                assertTrue("Purged folder must have no child folders", folderBAfterPurge.folders.isEmpty())
                assertTrue("Purged folder must have no child items", folderBAfterPurge.items.isEmpty())

                // 7. RemoveInventoryFolder removes folder and increments parent folder version.
                awaitPacketAck(sendMsg(Messages.removeInventoryFolder(agentId, sessionId, folderB)))
                rootVersion += 1
                val rootAfterRemoveB = fetchBothAndAssertMatchingVersion(rootFolderId)
                assertEquals(rootVersion, rootAfterRemoveB.version)
                assertFalse(rootAfterRemoveB.folders.any { it.id == folderB })

                // 8. Guard against invalid MoveInventoryFolder operations (root, self, missing target, descendant cycle).
                val subOfA = UUID.randomUUID()
                val grandChildOfA = UUID.randomUUID()
                awaitPacketAck(sendMsg(Messages.createInventoryFolder(agentId, sessionId, subOfA, folderA, "Sub Of A")))
                folderAVersion += 1
                var subOfAVersion = fetchBothAndAssertMatchingVersion(subOfA).version
                awaitPacketAck(sendMsg(Messages.createInventoryFolder(agentId, sessionId, grandChildOfA, subOfA, "Grandchild Of A")))
                subOfAVersion += 1
                val grandChildVersion = fetchBothAndAssertMatchingVersion(grandChildOfA).version

                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, rootFolderId, folderA)))
                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, folderA, folderA)))
                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, folderA, UUID.randomUUID())))
                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, folderA, subOfA)))
                awaitPacketAck(sendMsg(Messages.moveInventoryFolder(agentId, sessionId, folderA, grandChildOfA)))

                // 9. Guard against PurgeInventoryDescendents targeting root.
                awaitPacketAck(sendMsg(Messages.purgeInventoryDescendents(agentId, sessionId, rootFolderId)))

                // Tree and versions must be completely unchanged by all rejected operations.
                val rootFinal = fetchBothAndAssertMatchingVersion(rootFolderId)
                val folderAFinal = fetchBothAndAssertMatchingVersion(folderA)
                val subOfAFinal = fetchBothAndAssertMatchingVersion(subOfA)
                val grandChildFinal = fetchBothAndAssertMatchingVersion(grandChildOfA)
                assertEquals(rootVersion, rootFinal.version)
                assertEquals(folderAVersion, folderAFinal.version)
                assertEquals(subOfAVersion, subOfAFinal.version)
                assertEquals(grandChildVersion, grandChildFinal.version)
                assertTrue("Root must still contain Folder A", rootFinal.folders.any { it.id == folderA })
                assertTrue("Root must still contain Notecards", rootFinal.folders.any { it.id == notecardsFolder.id })
                assertTrue("Folder A must still contain Sub Of A", folderAFinal.folders.any { it.id == subOfA })
                assertTrue("Sub Of A must still contain Grandchild Of A", subOfAFinal.folders.any { it.id == grandChildOfA })
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun avatarUpdateZeroesCollisionPlaneWhenAirborneOrSeatedAndRestoresWhenGrounded(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-collision-plane").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
        try {
            val result = LoginClient.login(http, LoginRequest(grid, "Plane Resident", "local", deviceId = "plane-test"))
            val target = InetAddress.getByName(result.simIp)
            val sid = UUID.fromString(result.sessionId)
            val aid = UUID.fromString(result.agentId)

            val zeroPlaneBytes = WireWriter().f32(0f).f32(0f).f32(0f).f32(0f).toByteArray()
            val terrainPlaneBytes = WireWriter().f32(0f).f32(0f).f32(1f).f32(-LocalGridServer.TERRAIN_HEIGHT).toByteArray()
            val terrainPlane = app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -LocalGridServer.TERRAIN_HEIGHT)

            DatagramSocket().use { socket ->
                socket.soTimeout = 150
                var seq = 1
                fun sendMsg(message: Outgoing) {
                    val flags = if (message.reliable) PacketFlags.RELIABLE else 0
                    val bytes = PacketCodec.encode(seq++, flags, message.id, message.body)
                    socket.send(DatagramPacket(bytes, bytes.size, target, result.simPort))
                }

                fun extractAvatarPlaneAndObject(body: ByteArray): Pair<ByteArray, app.linkpoint.core.scene.SimObject>? {
                    val r = WireReader(body)
                    r.u64()
                    r.u16()
                    val count = r.u8()
                    repeat(count) {
                        r.u32()
                        r.u8()
                        val fullId = r.uuid()
                        r.u32()
                        r.u8()
                        r.u8()
                        r.u8()
                        r.vec3()
                        val motion = r.bin1()
                        if (fullId == aid && motion.size == 76) {
                            val rawPlane = motion.copyOfRange(0, 16)
                            val obj = ObjectDecoder.decode(Msg.ObjectUpdate, body)
                                .filterIsInstance<ObjectChange.Full>()
                                .map { it.obj }
                                .firstOrNull { it.fullId == aid }
                            if (obj != null) return rawPlane to obj
                        }
                        return null
                    }
                    return null
                }

                val buf = ByteArray(65_507)
                fun awaitAvatarUpdate(
                    what: String,
                    timeoutMs: Long = 3_000L,
                    predicate: (ByteArray, app.linkpoint.core.scene.SimObject) -> Boolean,
                ): Pair<ByteArray, app.linkpoint.core.scene.SimObject> {
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var last: Pair<ByteArray, app.linkpoint.core.scene.SimObject>? = null
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(dp)
                            val p = PacketCodec.decode(buf, dp.length)
                            if (p.messageId == Msg.ObjectUpdate) {
                                val extracted = extractAvatarPlaneAndObject(p.body)
                                if (extracted != null) {
                                    last = extracted
                                    if (predicate(extracted.first, extracted.second)) return extracted
                                }
                            }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    throw AssertionError("Timed out waiting for $what (last=${last?.second?.let { "pos=${it.position} parent=${it.parentId} plane=${it.collisionPlane}" }})")
                }

                sendMsg(Messages.useCircuitCode(result.circuitCode, sid, aid))
                sendMsg(Messages.completeAgentMovement(aid, sid, result.circuitCode))

                // 1. Grounded standing encodes (0, 0, 1, -TERRAIN_HEIGHT).
                val (standingPlaneBytes, standingObj) = awaitAvatarUpdate("grounded standing update") { _, _ -> true }
                assertTrue("Grounded standing must encode upward terrain plane bytes", standingPlaneBytes.contentEquals(terrainPlaneBytes))
                assertEquals(terrainPlane, standingObj.collisionPlane)
                assertEquals(
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.GroundContact.GROUNDED,
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.evaluateGroundContact(standingObj.collisionPlane, standingObj.position),
                )

                // 2. Low-altitude flying (< 3m above ground) encodes zero plane (0, 0, 0, 0).
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.FLY or app.linkpoint.core.net.AgentControl.UP_POS,
                        bodyYaw = 0f,
                    ),
                )
                val (flyingPlaneBytes, flyingObj) = awaitAvatarUpdate("low-altitude flying update") { _, obj ->
                    obj.position.z > LocalGridServer.SPAWN_Z + 0.3f
                }
                assertTrue(
                    "Test expects low-altitude flight below 3m above terrain (z=${flyingObj.position.z})",
                    flyingObj.position.z < LocalGridServer.TERRAIN_HEIGHT + 3.0f,
                )
                assertTrue("Low-altitude flying must encode 16 zero bytes for collisionPlane", flyingPlaneBytes.contentEquals(zeroPlaneBytes))
                assertEquals(app.linkpoint.core.scene.Vec4.ZERO, flyingObj.collisionPlane)
                assertEquals(
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.GroundContact.AIRBORNE,
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.evaluateGroundContact(flyingObj.collisionPlane, flyingObj.position),
                )

                // Land back on terrain and verify grounded plane is restored.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = flyingObj.position.z,
                        controlFlags = 0L,
                        bodyYaw = 0f,
                    ),
                )
                val (landedPlaneBytes, landedObj) = awaitAvatarUpdate("landed after flight") { rawPlane, obj ->
                    obj.position.z <= LocalGridServer.SPAWN_Z + 0.05f && rawPlane.contentEquals(terrainPlaneBytes)
                }
                assertTrue("Landing must restore terrain collision plane bytes", landedPlaneBytes.contentEquals(terrainPlaneBytes))
                assertEquals(terrainPlane, landedObj.collisionPlane)

                // 3. Jumping (airborne, not flying) encodes zero plane until touchdown.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.UP_POS,
                        bodyYaw = 0f,
                    ),
                )
                val (jumpPlaneBytes, jumpObj) = awaitAvatarUpdate("airborne jump update") { _, obj ->
                    obj.position.z > LocalGridServer.SPAWN_Z + 0.1f
                }
                assertTrue("Jumping must encode 16 zero bytes for collisionPlane", jumpPlaneBytes.contentEquals(zeroPlaneBytes))
                assertEquals(app.linkpoint.core.scene.Vec4.ZERO, jumpObj.collisionPlane)
                assertEquals(
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.GroundContact.AIRBORNE,
                    app.linkpoint.core.scene.PhysicsLocomotionResolver.evaluateGroundContact(jumpObj.collisionPlane, jumpObj.position),
                )

                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = 0L,
                        bodyYaw = 0f,
                    ),
                )
                val (afterJumpPlaneBytes, _) = awaitAvatarUpdate("grounded after jump") { rawPlane, obj ->
                    obj.position.z <= LocalGridServer.SPAWN_Z + 0.05f && rawPlane.contentEquals(terrainPlaneBytes)
                }
                assertTrue("Touchdown after jump must restore terrain collision plane bytes", afterJumpPlaneBytes.contentEquals(terrainPlaneBytes))

                // 4. Prim-seated encodes zero plane.
                val prim2Id = UUID(0x1234, 2L)
                sendMsg(Messages.agentRequestSit(aid, sid, prim2Id))
                sendMsg(Messages.agentSit(aid, sid))
                val (primSitPlaneBytes, primSitObj) = awaitAvatarUpdate("prim-seated update") { _, obj ->
                    obj.parentId == 2L
                }
                assertTrue("Prim-seated avatar must encode 16 zero bytes for collisionPlane", primSitPlaneBytes.contentEquals(zeroPlaneBytes))
                assertEquals(app.linkpoint.core.scene.Vec4.ZERO, primSitObj.collisionPlane)

                // Stand up from prim and verify prim supportHeight plane (27.0f) is restored.
                val prim2SupportHeight = 27.0f
                val prim2PlaneBytes = WireWriter().f32(0f).f32(0f).f32(1f).f32(-prim2SupportHeight).toByteArray()
                val prim2StandZ = prim2SupportHeight + LocalSimPhysics.STANDING_HALF_HEIGHT
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 128f,
                        cameraY = 128f,
                        cameraZ = 25f,
                        controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                        bodyYaw = 0f,
                    ),
                )
                val (afterPrimStandPlaneBytes, afterPrimStandObj) = awaitAvatarUpdate("grounded after prim stand") { rawPlane, obj ->
                    obj.parentId == 0L && rawPlane.contentEquals(prim2PlaneBytes)
                }
                assertTrue("Standing from prim must restore prim support collision plane bytes", afterPrimStandPlaneBytes.contentEquals(prim2PlaneBytes))
                assertEquals(app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -prim2SupportHeight), afterPrimStandObj.collisionPlane)

                // 5. Ground-seated encodes zero plane.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 134f,
                        cameraY = 128f,
                        cameraZ = prim2StandZ,
                        controlFlags = app.linkpoint.core.net.AgentControl.SIT_ON_GROUND,
                        bodyYaw = 0f,
                    ),
                )
                val (groundSitPlaneBytes, groundSitObj) = awaitAvatarUpdate("ground-seated update") { _, obj ->
                    obj.parentId == 0L && obj.position.z < prim2StandZ - 0.1f
                }
                assertTrue("Ground-seated avatar must encode 16 zero bytes for collisionPlane", groundSitPlaneBytes.contentEquals(zeroPlaneBytes))
                assertEquals(app.linkpoint.core.scene.Vec4.ZERO, groundSitObj.collisionPlane)

                // Stand up from ground sit and verify support plane is restored.
                sendMsg(
                    Messages.agentUpdate(
                        agentId = aid,
                        sessionId = sid,
                        cameraX = 134f,
                        cameraY = 128f,
                        cameraZ = prim2StandZ,
                        controlFlags = app.linkpoint.core.net.AgentControl.STAND_UP,
                        bodyYaw = 0f,
                    ),
                )
                val (afterGroundStandPlaneBytes, _) = awaitAvatarUpdate("grounded after ground sit stand") { rawPlane, obj ->
                    obj.position.z >= prim2StandZ - 0.05f && rawPlane.contentEquals(prim2PlaneBytes)
                }
                assertTrue("Standing from ground sit must restore support collision plane bytes", afterGroundStandPlaneBytes.contentEquals(prim2PlaneBytes))
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun lowAltitudeLocalGridFlightWithOverriddenAnimationsRemainsFlying(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-low-alt-ao-fly").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val scope = liveIoTestScope()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val clockOffsetMs = java.util.concurrent.atomic.AtomicLong(0L)
        val session = ViewerSession(
            http = http,
            scope = scope,
            monotonicClock = { (System.nanoTime() / 1_000_000L) + clockOffsetMs.get() },
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "LowFly Resident", "local", deviceId = "low-fly-ao"))
            val agentId = UUID.fromString(login.agentId)
            session.connect(login)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            suspend fun awaitCondition(what: String, predicate: () -> Boolean) {
                val _ = session.scene.revision.awaitState(timeoutMs = 4_000L, what = what) { predicate() }
            }

            // Wait for initial grounded spawn update.
            awaitCondition("initial grounded avatar in scene") {
                val self = session.scene.findByFullId(agentId)
                self != null && self.collisionPlane == app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -LocalGridServer.TERRAIN_HEIGHT)
            }

            // Start flying and ascend slightly, staying below 3m above terrain.
            session.setMovement(forward = 0, strafe = 0, up = 1, yaw = 0f, fly = true)
            awaitCondition("low-altitude flight with zero collision plane") {
                val self = session.scene.findByFullId(agentId)
                self != null &&
                    self.position.z > LocalGridServer.SPAWN_Z + 0.35f &&
                    self.position.z < LocalGridServer.TERRAIN_HEIGHT + 3.0f &&
                    self.collisionPlane == app.linkpoint.core.scene.Vec4.ZERO
            }

            // Hover at low altitude (< 3m above terrain).
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f, fly = true)
            delay(100)

            val selfFlying = session.scene.findByFullId(agentId)!!
            assertTrue(
                "Avatar must remain below 3.0m above terrain (z=${selfFlying.position.z})",
                selfFlying.position.z < LocalGridServer.TERRAIN_HEIGHT + 3.0f,
            )
            assertEquals(app.linkpoint.core.scene.Vec4.ZERO, selfFlying.collisionPlane)
            assertEquals(
                app.linkpoint.core.scene.PhysicsLocomotionResolver.GroundContact.AIRBORNE,
                app.linkpoint.core.scene.PhysicsLocomotionResolver.evaluateGroundContact(selfFlying.collisionPlane, selfFlying.position),
            )

            // Override built-in animations with a custom AO animation (no built-in FLY/HOVER UUID)
            // and advance past both airborne confirmation and ground-contact debounce windows.
            val customAoFly = UUID.randomUUID()
            session._selfActiveAnimations.value = setOf(customAoFly)
            session.reconcileOwnAvatarAnimations(listOf(customAoFly))
            session.followOwnAvatar()

            clockOffsetMs.addAndGet(app.linkpoint.core.scene.PhysicsLocomotionResolver.AIRBORNE_CONFIRM_DEBOUNCE_MS + 50L)
            session.reconcileOwnAvatarAnimations(listOf(customAoFly))
            session.followOwnAvatar()

            clockOffsetMs.addAndGet(app.linkpoint.core.scene.PhysicsLocomotionResolver.GROUND_CONTACT_DEBOUNCE_MS + 100L)
            session.reconcileOwnAvatarAnimations(listOf(customAoFly))
            session.followOwnAvatar()

            assertTrue("Low-altitude flight with custom AO must remain flying", session.isFlying.value)
            assertTrue("Locomotion state must remain flying", session.locomotion.value.isFlying)

            // Turn off flight and verify touchdown restores grounded collision plane and clears flight.
            session.setMovement(forward = 0, strafe = 0, up = 0, yaw = 0f, fly = false)
            awaitCondition("touchdown restores terrain collision plane and clears flight") {
                val self = session.scene.findByFullId(agentId)
                self != null &&
                    self.position.z <= LocalGridServer.SPAWN_Z + 0.05f &&
                    self.collisionPlane == app.linkpoint.core.scene.Vec4(0f, 0f, 1f, -LocalGridServer.TERRAIN_HEIGHT) &&
                    !session.isFlying.value
            }
        } finally {
            val _ = runCatching { session.logout() }
            scope.cancel()
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importPfsServesBundledMeshTextureSculptAndLlsdPbrMaterialOverHttp() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-pfs-http").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        try {
            val meshId = UUID.fromString("10000000-0000-4000-8000-000000000001")
            val texId = UUID.fromString("10000000-0000-4000-8000-000000000002")
            val sculptId = UUID.fromString("10000000-0000-4000-8000-000000000003")
            val matId = UUID.fromString("10000000-0000-4000-8000-000000000004")
            val specTexId = UUID.fromString("10000000-0000-4000-8000-000000000005")

            val meshBytes = byteArrayOf(0x4D, 0x45, 0x53, 0x48, 0x01, 0x02)
            val texBytes = byteArrayOf(0x54, 0x45, 0x58, 0x01, 0x02, 0x03)
            val sculptBytes = byteArrayOf(0x53, 0x43, 0x55, 0x4C, 0x50, 0x54)
            val specTexBytes = byteArrayOf(0x53, 0x50, 0x45, 0x43, 0x09)
            val material = app.linkpoint.core.scene.GltfMaterial(
                metallicFactor = 0.65f,
                roughnessFactor = 0.35f,
                textures = mapOf(app.linkpoint.core.scene.TextureSlot.BASE_COLOR to texId),
                specularFactor = 0.9f,
                specularTextureId = specTexId,
            )

            val meshPrim = LocalScenePrim(
                localId = 101L,
                name = "PFS Mesh",
                x = 128f,
                y = 130f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                sculpt = app.linkpoint.core.scene.SculptInfo(meshId, 5),
                materialIds = listOf(matId),
            )
            val sculptPrim = LocalScenePrim(
                localId = 102L,
                name = "PFS Sculpt",
                x = 130f,
                y = 130f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                sculpt = app.linkpoint.core.scene.SculptInfo(sculptId, 1),
            )

            val pfsOut = ByteArrayOutputStream()
            val _ = PrimforgeProjectCodec.write(
                project = PrimforgeProject(
                    manifest = PfsManifest(projectName = "HTTP Asset Test"),
                    regionName = LocalGridServer.REGION_NAME,
                    prims = listOf(meshPrim, sculptPrim),
                    pbrMaterials = mapOf(matId to material),
                    assets = mapOf(
                        meshId to app.linkpoint.core.sim.PfsBundledAsset(meshId, "llmesh", meshBytes, app.linkpoint.core.sim.PfsAssetKind.MESH),
                        texId to app.linkpoint.core.sim.PfsBundledAsset(texId, "j2k", texBytes, app.linkpoint.core.sim.PfsAssetKind.TEXTURE),
                        sculptId to app.linkpoint.core.sim.PfsBundledAsset(sculptId, "j2k", sculptBytes, app.linkpoint.core.sim.PfsAssetKind.SCULPT),
                        specTexId to app.linkpoint.core.sim.PfsBundledAsset(specTexId, "j2k", specTexBytes, app.linkpoint.core.sim.PfsAssetKind.TEXTURE),
                    ),
                ),
                output = pfsOut,
            )

            val _ = server.importPfs(ByteArrayInputStream(pfsOut.toByteArray()))

            val grid = Grid("local", "Local Region", server.endpoint.loginUrl)
            val login = LoginClient.login(http, LoginRequest(grid, "Ada Resident", "local", deviceId = "pfs-http"))
            val seedResp = http.post(login.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
            assertEquals(200, seedResp.status)
            val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedResp.body) as Map<*, *>
            val viewerAssetUrl = caps["ViewerAsset"] as String

            val meshResp = http.get("$viewerAssetUrl?mesh_id=$meshId")
            assertEquals(200, meshResp.status)
            org.junit.Assert.assertArrayEquals(meshBytes, meshResp.body)

            val texResp = http.get("$viewerAssetUrl?texture_id=$texId")
            assertEquals(200, texResp.status)
            org.junit.Assert.assertArrayEquals(texBytes, texResp.body)

            val sculptResp = http.get("$viewerAssetUrl?texture_id=$sculptId")
            assertEquals(200, sculptResp.status)
            org.junit.Assert.assertArrayEquals(sculptBytes, sculptResp.body)

            val specTexResp = http.get("$viewerAssetUrl?texture_id=$specTexId")
            assertEquals(200, specTexResp.status)
            org.junit.Assert.assertArrayEquals(specTexBytes, specTexResp.body)

            val matResp = http.get("$viewerAssetUrl?material_id=$matId")
            assertEquals(200, matResp.status)
            val parsedMat = app.linkpoint.core.scene.GltfMaterial.parseAsset(matResp.body)
            assertEquals(0.65f, parsedMat.metallicFactor, 1e-4f)
            assertEquals(0.35f, parsedMat.roughnessFactor, 1e-4f)
            assertEquals(texId, parsedMat.textures[app.linkpoint.core.scene.TextureSlot.BASE_COLOR])
            assertEquals(specTexId, parsedMat.specularTextureId)
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importPfsEnforcesAssetBudgetsAndPreservesActiveIarInventoryAssets() {
        val dir = Files.createTempDirectory("linkpoint-local-pfs-budget").toFile()
        val config = app.linkpoint.core.sim.LocalGridServerConfig(
            maxImportedAssetBytes = 100L,
            maxImportedAssetCount = 3,
        )
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            config = config,
        ).start()
        try {
            // First import an IAR inventory asset (10 bytes, count = 1).
            val iarFolderId = UUID.randomUUID()
            val iarAssetId = UUID.randomUUID()
            val iarPayload = ByteArray(10) { 0x2A }
            val iarOut = ByteArrayOutputStream()
            val _ = app.linkpoint.core.sim.LocalGridIarCodec.writeIar(
                folders = listOf(app.linkpoint.core.sim.IarArchiveFolder(iarFolderId, null, "Wardrobe", "inventory/Wardrobe")),
                items = listOf(
                    app.linkpoint.core.sim.IarArchiveItem(
                        id = UUID.randomUUID(),
                        parentFolderId = iarFolderId,
                        name = "Jacket",
                        assetType = 5,
                        assetId = iarAssetId,
                    ),
                ),
                assets = listOf(
                    app.linkpoint.core.sim.IarArchiveAsset(
                        assetId = iarAssetId,
                        assetType = 5,
                        path = "assets/${iarAssetId}_clothing.txt",
                        data = iarPayload,
                    ),
                ),
                output = iarOut,
            )
            val _ = server.importIar(ByteArrayInputStream(iarOut.toByteArray()))
            assertEquals(1, server.importedAssetCount)
            assertEquals(10L, server.importedAssetBytesTotal)

            // Now import a PFS with 4 assets: two small (30B each), one oversized (200B), and one that exceeds count cap.
            val smallA = UUID.fromString("20000000-0000-4000-8000-000000000001")
            val smallB = UUID.fromString("20000000-0000-4000-8000-000000000002")
            val oversized = UUID.fromString("20000000-0000-4000-8000-000000000003")
            val overCount = UUID.fromString("20000000-0000-4000-8000-000000000004")

            val pfsOut = ByteArrayOutputStream()
            val _ = PrimforgeProjectCodec.write(
                project = PrimforgeProject(
                    manifest = PfsManifest(projectName = "Budget Test"),
                    regionName = LocalGridServer.REGION_NAME,
                    prims = listOf(LocalScenePrim(201L, "Box", 128f, 128f, 25f, 1f, 1f, 1f)),
                    assets = linkedMapOf(
                        smallA to app.linkpoint.core.sim.PfsBundledAsset(smallA, "j2k", ByteArray(30) { 1 }, app.linkpoint.core.sim.PfsAssetKind.TEXTURE),
                        oversized to app.linkpoint.core.sim.PfsBundledAsset(oversized, "llmesh", ByteArray(200) { 2 }, app.linkpoint.core.sim.PfsAssetKind.MESH),
                        smallB to app.linkpoint.core.sim.PfsBundledAsset(smallB, "j2k", ByteArray(30) { 3 }, app.linkpoint.core.sim.PfsAssetKind.TEXTURE),
                        overCount to app.linkpoint.core.sim.PfsBundledAsset(overCount, "j2k", ByteArray(10) { 4 }, app.linkpoint.core.sim.PfsAssetKind.TEXTURE),
                    ),
                ),
                output = pfsOut,
            )

            val _ = server.importPfs(ByteArrayInputStream(pfsOut.toByteArray()))

            assertTrue(
                "importedAssetBytesTotal (${server.importedAssetBytesTotal}) must stay within ${config.maxImportedAssetBytes}",
                server.importedAssetBytesTotal <= config.maxImportedAssetBytes,
            )
            assertTrue(
                "importedAssetCount (${server.importedAssetCount}) must stay within ${config.maxImportedAssetCount}",
                server.importedAssetCount <= config.maxImportedAssetCount,
            )
            org.junit.Assert.assertArrayEquals(
                "Active IAR inventory asset must be preserved when importing a PFS scene",
                iarPayload,
                server.importedAssetBytes(iarAssetId),
            )
            org.junit.Assert.assertNotNull(server.importedAssetBytes(smallA))
            org.junit.Assert.assertNotNull(server.importedAssetBytes(smallB))
            org.junit.Assert.assertNull(server.importedAssetBytes(oversized))
            org.junit.Assert.assertNull(server.importedAssetBytes(overCount))
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importOarExportsToPfsAndBackToOarDirectlyFromUnifiedServerStore() {
        val dir = Files.createTempDirectory("linkpoint-local-oar-pfs-oar").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        try {
            val meshId = UUID.fromString("30000000-0000-4000-8000-000000000001")
            val texId = UUID.fromString("30000000-0000-4000-8000-000000000002")
            val matId = UUID.fromString("30000000-0000-4000-8000-000000000003")
            val pbrTexId = UUID.fromString("30000000-0000-4000-8000-000000000004")

            val meshBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            val texBytes = byteArrayOf(0x55, 0x66, 0x77)
            val pbrTexBytes = byteArrayOf(0x7A, 0x7B, 0x7C)
            val material = app.linkpoint.core.scene.GltfMaterial(
                metallicFactor = 0.5f,
                roughnessFactor = 0.4f,
                textures = mapOf(app.linkpoint.core.scene.TextureSlot.BASE_COLOR to pbrTexId),
            )
            val matLlsdBytes = material.encodeAsset()

            val prim = LocalScenePrim(
                localId = 301L,
                name = "OAR Artifact",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 2f,
                sy = 2f,
                sz = 2f,
                textures = app.linkpoint.core.scene.TextureEntry(
                    default = app.linkpoint.core.scene.FaceAppearance(
                        textureId = texId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    faces = emptyMap(),
                ),
                sculpt = app.linkpoint.core.scene.SculptInfo(meshId, 5),
                materialIds = listOf(matId),
            )

            val oarIn = ByteArrayOutputStream()
            val _ = LocalGridOarCodec.exportOar(
                regionName = "Source OAR",
                prims = listOf(prim),
                output = oarIn,
                assets = mapOf(
                    meshId to app.linkpoint.core.sim.OarArchiveAsset(meshId, LocalGridOarCodec.ASSET_TYPE_MESH, "mesh.llmesh", "assets/${meshId}_mesh.llmesh", meshBytes),
                    texId to app.linkpoint.core.sim.OarArchiveAsset(texId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${texId}_texture.jp2", texBytes),
                    matId to app.linkpoint.core.sim.OarArchiveAsset(matId, LocalGridOarCodec.ASSET_TYPE_MATERIAL, "prmat.dat", "assets/${matId}_prmat.dat", matLlsdBytes),
                    pbrTexId to app.linkpoint.core.sim.OarArchiveAsset(pbrTexId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${pbrTexId}_texture.jp2", pbrTexBytes),
                ),
            )

            val imported = server.importOar(ByteArrayInputStream(oarIn.toByteArray()))
            assertEquals(4, imported.loadedAssetCount)

            // Export directly from LocalGridServer to PFS.
            val pfsOut = ByteArrayOutputStream()
            val _ = server.exportPfs(pfsOut, projectName = "From OAR")
            val parsedPfs = PrimforgeProjectCodec.read(ByteArrayInputStream(pfsOut.toByteArray())).project
            org.junit.Assert.assertArrayEquals(meshBytes, parsedPfs.assets[meshId]?.bytes)
            org.junit.Assert.assertArrayEquals(texBytes, parsedPfs.assets[texId]?.bytes)
            org.junit.Assert.assertArrayEquals(pbrTexBytes, parsedPfs.assets[pbrTexId]?.bytes)
            assertEquals(pbrTexId, parsedPfs.pbrMaterials[matId]?.textures?.get(app.linkpoint.core.scene.TextureSlot.BASE_COLOR))

            // Export directly from LocalGridServer back to OAR.
            val oarOut = ByteArrayOutputStream()
            val _ = server.exportOar(oarOut)
            val parsedOar = LocalGridOarCodec.importOar(ByteArrayInputStream(oarOut.toByteArray()))
            org.junit.Assert.assertArrayEquals(meshBytes, parsedOar.assets[meshId]?.data)
            org.junit.Assert.assertArrayEquals(texBytes, parsedOar.assets[texId]?.data)
            org.junit.Assert.assertArrayEquals(pbrTexBytes, parsedOar.assets[pbrTexId]?.data)
            val parsedOarMat = app.linkpoint.core.scene.GltfMaterial.parseAsset(parsedOar.assets[matId]!!.data)
            assertEquals(pbrTexId, parsedOarMat.textures[app.linkpoint.core.scene.TextureSlot.BASE_COLOR])
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }
}
