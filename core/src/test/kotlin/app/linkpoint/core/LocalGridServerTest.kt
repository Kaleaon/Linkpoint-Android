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
import app.linkpoint.core.sim.LocalSimPhysics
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
                UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL),
                LoginRequest(
                    LoginClient.resolveCustomGrid(UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL), "http://127.0.0.1:${server.endpoint.httpPort}"),
                    "Ada Resident", "local", deviceId = "test-device",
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
    fun sitOnPrimSitOnGroundAndStandUpUpdatePoseAndLockLocomotion() {
        val colliders = LocalGridServer.SCENE_COLLIDERS
        val start = LocalSimPhysics.AvatarPhysicsState(x = LocalGridServer.SPAWN_X, y = LocalGridServer.SPAWN_Y, z = LocalGridServer.SPAWN_Z)

        // Sit on Prim 2.
        val prim2 = colliders.first { it.localId == 2L }
        val seated = LocalSimPhysics.sitOnPrim(start, prim2)
        assertEquals(2L, seated.seatedOnLocalId)
        assertTrue(seated.isSeated)
        assertEquals(0f, seated.vx, 1e-4f)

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
        assertEquals(2L, afterWalk.seatedOnLocalId)

        // STAND_UP restores standing coordinates and parentId = 0.
        val stood = LocalSimPhysics.step(afterWalk, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertEquals(0L, stood.seatedOnLocalId)
        org.junit.Assert.assertFalse(stood.isSeated)
        assertEquals(LocalGridServer.SPAWN_X, stood.x, 1e-4f)
        assertEquals(LocalGridServer.SPAWN_Y, stood.y, 1e-4f)
        assertEquals(LocalGridServer.SPAWN_Z, stood.z, 1e-4f)

        // SIT_ON_GROUND enters ground-sit, locks movement, and STAND_UP restores standing Z.
        val groundSat = LocalSimPhysics.step(stood, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.SIT_ON_GROUND), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertTrue(groundSat.sittingOnGround)
        assertEquals(0L, groundSat.seatedOnLocalId)
        assertEquals(LocalGridServer.TERRAIN_HEIGHT + LocalSimPhysics.SIT_GROUND_HALF_HEIGHT, groundSat.z, 1e-4f)

        val afterGroundWalk = LocalSimPhysics.step(groundSat, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.AT_POS), colliders, LocalGridServer.TERRAIN_HEIGHT)
        assertEquals(groundSat.x, afterGroundWalk.x, 1e-4f)

        val stoodFromGround = LocalSimPhysics.step(afterGroundWalk, LocalSimPhysics.AvatarControlInput(app.linkpoint.core.net.AgentControl.STAND_UP), colliders, LocalGridServer.TERRAIN_HEIGHT)
        org.junit.Assert.assertFalse(stoodFromGround.isSeated)
        assertEquals(LocalGridServer.SPAWN_Z, stoodFromGround.z, 1e-4f)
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
                    runCatching { socket.receiveBufferSize = 512 * 1024 }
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

        val steadyDist = measureDisplacement(burstPackets = false)
        val burstDist = measureDisplacement(burstPackets = true)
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
                    r.u64(); r.u16()
                    val count = r.u8()
                    repeat(count) {
                        r.u32(); r.u8()
                        val fullId = r.uuid()
                        r.u32(); r.u8(); r.u8(); r.u8()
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
}
