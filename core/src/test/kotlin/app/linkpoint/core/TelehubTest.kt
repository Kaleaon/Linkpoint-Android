package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.TelehubState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class TelehubTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun buildTelehubInfoBody(
        objectId: UUID,
        objectName: String,
        position: Vec3,
        rotation: Quat,
        spawnPoints: List<Vec3>,
    ): ByteArray {
        val packed = rotation.toPackedXyz()
        val w = WireWriter()
            .uuid(objectId)
            .str1(objectName)
            .vec3(position.x, position.y, position.z)
            .quat(packed.x, packed.y, packed.z)
            .u8(spawnPoints.size)
        for (sp in spawnPoints) {
            w.vec3(sp.x, sp.y, sp.z)
        }
        return w.toByteArray()
    }

    @Test
    fun telehubInfoMessageIdIsLow10AndDecodesUnencodedPacket() {
        assertEquals(10, Msg.TelehubInfo and 0xFFFF)
        assertEquals(0xFFFF000A.toInt(), Msg.TelehubInfo)

        val objectId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val rot = Quat.aroundZ(Math.PI.toFloat() / 2f)
        val body = buildTelehubInfoBody(
            objectId = objectId,
            objectName = "Welcome Plaza Arch",
            position = Vec3(128.0f, 128.0f, 24.5f),
            rotation = rot,
            spawnPoints = listOf(Vec3(128.0f, 134.0f, 24.5f)),
        )

        val wireBytes = PacketCodec.encode(
            sequence = 7,
            flags = PacketFlags.RELIABLE,
            messageId = Msg.TelehubInfo,
            body = body,
        )
        val decodedPacket = PacketCodec.decode(wireBytes)
        assertEquals(0, decodedPacket.flags and PacketFlags.ZEROCODE)
        assertEquals(Msg.TelehubInfo, decodedPacket.messageId)

        val parsed = Messages.parse(decodedPacket.messageId, decodedPacket.body) as Incoming.TelehubInfo
        assertEquals(objectId, parsed.objectId)
        assertEquals("Welcome Plaza Arch", parsed.objectName)
        assertEquals(128.0f, parsed.position.x, 1e-4f)
        assertEquals(128.0f, parsed.position.y, 1e-4f)
        assertEquals(24.5f, parsed.position.z, 1e-4f)
        assertEquals(rot.z, parsed.rotation.z, 1e-4f)
        assertEquals(rot.w, parsed.rotation.w, 1e-4f)
        assertEquals(1, parsed.spawnPoints.size)
        assertEquals(Vec3(128.0f, 134.0f, 24.5f), parsed.spawnPoints[0])
    }

    @Test
    fun telehubInfoDecodesZeroOneAndSixteenSpawnPoints() {
        // 0 spawnpoints (disconnected null UUID)
        val zeroBody = buildTelehubInfoBody(
            objectId = Messages.NULL_UUID,
            objectName = "",
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            spawnPoints = emptyList(),
        )
        val zeroParsed = Messages.parse(Msg.TelehubInfo, zeroBody) as Incoming.TelehubInfo
        assertEquals(Messages.NULL_UUID, zeroParsed.objectId)
        assertEquals("", zeroParsed.objectName)
        assertTrue(zeroParsed.spawnPoints.isEmpty())

        // 1 spawnpoint
        val hubId = UUID.randomUUID()
        val onePoint = listOf(Vec3(130.5f, 120.25f, 25.0f))
        val oneParsed = Messages.parse(
            Msg.TelehubInfo,
            buildTelehubInfoBody(hubId, "Hub One", Vec3(128f, 128f, 24f), Quat.IDENTITY, onePoint),
        ) as Incoming.TelehubInfo
        assertEquals(hubId, oneParsed.objectId)
        assertEquals("Hub One", oneParsed.objectName)
        assertEquals(onePoint, oneParsed.spawnPoints)

        // 16 spawnpoints (MAX_SPAWNPOINTS_PER_TELEHUB)
        val sixteenPoints = List(TelehubState.MAX_SPAWNPOINTS) { i ->
            Vec3(100f + i, 120f + i * 0.5f, 24.5f)
        }
        val sixteenParsed = Messages.parse(
            Msg.TelehubInfo,
            buildTelehubInfoBody(hubId, "Hub Sixteen", Vec3(128f, 128f, 24.5f), Quat.IDENTITY, sixteenPoints),
        ) as Incoming.TelehubInfo
        assertEquals(TelehubState.MAX_SPAWNPOINTS, sixteenParsed.spawnPoints.size)
        assertEquals(sixteenPoints, sixteenParsed.spawnPoints)

        // Over-limit (>16) clamped to 16
        val twentyPoints = List(20) { i -> Vec3(i.toFloat(), 0f, 0f) }
        val clampedParsed = Messages.parse(
            Msg.TelehubInfo,
            buildTelehubInfoBody(hubId, "Hub Overflow", Vec3(128f, 128f, 24.5f), Quat.IDENTITY, twentyPoints),
        ) as Incoming.TelehubInfo
        assertEquals(TelehubState.MAX_SPAWNPOINTS, clampedParsed.spawnPoints.size)
        assertEquals(twentyPoints.take(TelehubState.MAX_SPAWNPOINTS), clampedParsed.spawnPoints)
    }

    @Test
    fun sessionTelehubCommandsSendAllFivePayloadsAndTrackStateAndReset(): Unit = runBlocking {
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())

        try {
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 303,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Estate",
                    lastName = "Manager",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.region.awaitState(what = "initial RegionHandshake") { it?.name == sim.regionName }

            val hubObjectId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
            val spawnObjectId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")

            // Send all 5 outgoing "telehub" EstateOwnerMessage commands
            suspend fun awaitTelehubCommand(expectedParams: List<String>) {
                val _ = sim.awaitPacketMatching(what = "EstateOwnerMessage telehub $expectedParams") { (id, body) ->
                    if (id != Msg.EstateOwnerMessage) return@awaitPacketMatching false
                    val parsed = Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage
                    parsed?.method == "telehub" && parsed.params == expectedParams
                }
            }

            session.requestTelehubInfo()
            awaitTelehubCommand(listOf("info ui"))

            session.connectTelehub(hubObjectId)
            awaitTelehubCommand(listOf("connect", hubObjectId.toString()))

            session.addTelehubSpawnPoint(spawnObjectId)
            awaitTelehubCommand(listOf("spawnpoint add", spawnObjectId.toString()))

            session.removeTelehubSpawnPoint(2)
            awaitTelehubCommand(listOf("spawnpoint remove", "2"))

            session.disconnectTelehub()
            awaitTelehubCommand(listOf("delete"))

            // Negative spawnpoint index is rejected
            var threw = false
            try {
                session.removeTelehubSpawnPoint(-1)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for negative spawnpoint index", threw)

            // Incoming TelehubInfo updates reactive telehubState
            val replyBody = buildTelehubInfoBody(
                objectId = hubObjectId,
                objectName = "Welcome Plaza Arch",
                position = Vec3(128.0f, 128.0f, 24.5f),
                rotation = Quat.IDENTITY,
                spawnPoints = listOf(
                    Vec3(128.0f, 134.0f, 24.5f),
                    Vec3(122.0f, 128.0f, 24.5f),
                ),
            )
            session.dispatchMessageForTest(Received(Msg.TelehubInfo, replyBody))
            val state = session.telehubState.value
            assertTrue(state.loaded)
            assertTrue(state.isConnected)
            assertEquals(hubObjectId, state.objectId)
            assertEquals("Welcome Plaza Arch", state.objectName)
            assertEquals(Vec3(128.0f, 128.0f, 24.5f), state.position)
            assertEquals(2, state.spawnPoints.size)

            // Logging out/disconnecting session resets telehubState
            session.logout()
            val resetState = session.telehubState.value
            assertFalse(resetState.loaded)
            assertFalse(resetState.isConnected)
            assertEquals(Messages.NULL_UUID, resetState.objectId)
            assertTrue(resetState.spawnPoints.isEmpty())
        } finally {
            sim.close()
            scope.cancel()
        }
    }
}
