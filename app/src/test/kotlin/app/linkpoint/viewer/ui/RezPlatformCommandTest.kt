package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID

class RezPlatformCommandTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        scope: CoroutineScope,
        remotePort: Int,
    ): Circuit {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", remotePort),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        circuitField.set(session, circuit)
        return circuit
    }

    private fun receiveObjectAddBody(socket: DatagramSocket, timeoutMs: Int = 2000): ByteArray? {
        socket.soTimeout = timeoutMs
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try {
                val dp = DatagramPacket(buf, buf.size)
                socket.receive(dp)
                val decoded = PacketCodec.decode(buf, dp.length)
                if (decoded.messageId == Msg.ObjectAdd) return decoded.body
            } catch (_: SocketTimeoutException) {
                return null
            }
        }
        return null
    }

    private fun decodeScaleX(body: ByteArray): Float {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        val _ = r.uuid() // groupId
        val _ = r.u8() // pcode
        val _ = r.u8() // material
        val _ = r.u32() // addFlags
        val _ = r.u8() // pathCurve
        val _ = r.u8() // profileCurve
        val _ = r.u16() // pathBegin
        val _ = r.u16() // pathEnd
        val _ = r.u8() // pathScaleX
        val _ = r.u8() // pathScaleY
        val _ = r.u8() // pathShearX
        val _ = r.u8() // pathShearY
        val _ = r.u8() // pathTwist
        val _ = r.u8() // pathTwistBegin
        val _ = r.u8() // pathRadiusOffset
        val _ = r.u8() // pathTaperX
        val _ = r.u8() // pathTaperY
        val _ = r.u8() // pathRevolutions
        val _ = r.u8() // pathSkew
        val _ = r.u16() // profileBegin
        val _ = r.u16() // profileEnd
        val _ = r.u16() // profileHollow
        val _ = r.u8() // bypassRaycast
        val _ = r.vec3() // rayStart
        val _ = r.vec3() // rayEnd
        val _ = r.uuid() // rayTargetId
        val _ = r.u8() // rayEndIsIntersection
        return r.f32()
    }

    @Test
    fun parsesValidSlashAndBareRezplatCommands() {
        assertEquals(SlashCommandAction.RezPlatform(null), parseViewerSlashCommand("/rezplat"))
        assertEquals(SlashCommandAction.RezPlatform(null), parseViewerSlashCommand("rezplat"))
        assertEquals(SlashCommandAction.RezPlatform(12f), parseViewerSlashCommand("/rezplat 12"))
        assertEquals(SlashCommandAction.RezPlatform(12f), parseViewerSlashCommand("rezplat 12"))
        assertEquals(SlashCommandAction.RezPlatform(0.01f), parseViewerSlashCommand("/rezplat 0.01"))
        assertEquals(SlashCommandAction.RezPlatform(64f), parseViewerSlashCommand("REZPLAT 64"))
        assertTrue(isViewerChatBarCommandInput("rezplat 10", commandLineEnabled = true))
        assertTrue(isViewerChatBarCommandInput("/rezplat 10", commandLineEnabled = false))
    }

    @Test
    fun bareRezplatFallsBackToChannelZeroChatWhenCommandLineDisabled() {
        assertEquals(
            SlashCommandAction.SendChat("rezplat 12", LocalChatRange.SAY.chatType, 0),
            parseViewerSlashCommand("rezplat 12", commandLineEnabled = false),
        )
        assertEquals(
            SlashCommandAction.RezPlatform(12f),
            parseViewerSlashCommand("/rezplat 12", commandLineEnabled = false),
        )
    }

    @Test
    fun invalidRezplatArgumentsReturnUsageErrorAndDoNotSendLocalChat() {
        val invalidInputs = listOf(
            "/rezplat abc",
            "/rezplat -5",
            "/rezplat 0",
            "/rezplat 65",
            "rezplat abc",
            "rezplat -5",
        )
        for (input in invalidInputs) {
            assertNull("Expected null action for $input", parseViewerSlashCommand(input))
            val err = validateSlashCommandError(input)
            assertNotNull("Expected usage error for $input", err)
            assertTrue("Expected rezplat usage hint in '$err'", err!!.contains("rezplat"))
        }
    }

    @Test
    fun dispatchRezplatUsesExplicitOrDefaultWidthAndRespectsRlva() {
        val socket = DatagramSocket(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ViewerSession(stubHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val circuit = configureConnectedSession(session, scope, socket.localPort)
        try {
            // 1. Invalid argument does not send local chat
            var sentChatCount = 0
            val invalidResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/rezplat abc",
                onSendChat = { _, _, _ -> sentChatCount++ },
            )
            assertEquals(SlashCommandDispatchResult.Ignored, invalidResult)
            assertEquals(0, sentChatCount)

            // 2. Default width (20m) when no argument is provided
            val defaultResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/rezplat",
                defaultRezPlatformSizeMeters = 20f,
            )
            assertTrue(defaultResult is SlashCommandDispatchResult.Status)
            assertEquals("Rezzed 20m platform beneath avatar", (defaultResult as SlashCommandDispatchResult.Status).message)
            val defaultBody = receiveObjectAddBody(socket)
            assertNotNull("Expected ObjectAdd packet for /rezplat", defaultBody)
            assertEquals(20f, decodeScaleX(defaultBody!!), 1e-4f)

            // 3. Explicit width overrides default
            val explicitResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "rezplat 12",
                defaultRezPlatformSizeMeters = 20f,
            )
            assertTrue(explicitResult is SlashCommandDispatchResult.Status)
            assertEquals("Rezzed 12m platform beneath avatar", (explicitResult as SlashCommandDispatchResult.Status).message)
            val explicitBody = receiveObjectAddBody(socket)
            assertNotNull("Expected ObjectAdd packet for rezplat 12", explicitBody)
            assertEquals(12f, decodeScaleX(explicitBody!!), 1e-4f)

            // 4. RLVa @rez=n blocks platform rezzing
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")
            val rlvaResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/rezplat 10",
            )
            assertTrue(rlvaResult is SlashCommandDispatchResult.Error)
            assertNull("Expected no ObjectAdd packet when RLVa blocks rez", receiveObjectAddBody(socket, timeoutMs = 150))
        } finally {
            circuit.close()
            socket.close()
            scope.cancel()
        }
    }
}
