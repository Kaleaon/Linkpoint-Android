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
        reader.uuid(); reader.uuid()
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
        val http = UrlConnectionHttp()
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
                    UrlConnectionHttp(),
                    LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Ada Resident", "secret1234567890", deviceId = "test-device"),
                )
                assertNotEquals("Resident ID must not be deterministic", predictedId, result.agentId)
                assertNotEquals("Inventory root must not be deterministic", predictedRoot, result.inventoryRootId)
                result.agentId to result.inventoryRootId
            }

            LocalGridServer(storage, "127.0.0.1", httpPort = 0, udpPort = 0, inviteCode = "secret1234567890").use { server ->
                server.start()
                val result = LoginClient.login(
                    UrlConnectionHttp(),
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
                    UrlConnectionHttp(),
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
        val http = UrlConnectionHttp()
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
                    authed.soTimeout = 250
                    unauth.soTimeout = 250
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
                    while (System.currentTimeMillis() < moveDeadline && movedY <= 128.1f) {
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
                                r.str1(); r.uuid(); r.uuid(); r.u8(); r.u8(); r.u8(); r.vec3()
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
        val http = UrlConnectionHttp()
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
}
