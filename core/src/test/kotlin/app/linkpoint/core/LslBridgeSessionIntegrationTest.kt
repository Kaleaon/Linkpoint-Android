package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeConnectionState
import app.linkpoint.core.tools.LslClientBridgeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID

class LslBridgeSessionIntegrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class CapturedChatFromViewer(
        val text: String,
        val chatType: Int,
        val channel: Int,
    )

    private class BridgeFakeSim(
        val agentId: UUID = UUID.fromString("12345678-9abc-def0-1234-56789abcdef0"),
        val regionX: Int = 256000,
        val regionY: Int = 256000,
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val regionHandle: Long = (regionX.toLong() shl 32) or (regionY.toLong() and 0xFFFFFFFFL)
        private val _receivedViewerChat = MutableStateFlow<List<CapturedChatFromViewer>>(emptyList())
        val receivedViewerChat: StateFlow<List<CapturedChatFromViewer>> = _receivedViewerChat.asStateFlow()

        @Volatile var running = true
        private var seq = 0

        @Volatile var clientAddress: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                clientAddress = dp.socketAddress
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.reliable) {
                    send(Messages.packetAck(listOf(pkt.sequence)))
                }
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agentId).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(regionHandle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.ChatFromViewer -> {
                        val r = WireReader(pkt.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val text = r.str2()
                        val chatType = r.u8()
                        val channel = r.s32()
                        _receivedViewerChat.update { it + CapturedChatFromViewer(text, chatType, channel) }
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agentId).uuid(agentId).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun clearReceivedViewerChat() {
            _receivedViewerChat.value = emptyList()
        }

        private fun send(out: Outgoing, zero: Boolean = false) {
            val addr = clientAddress ?: return
            val s = ++seq
            val flags = if (out.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
            } else {
                PacketCodec.encode(s, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, addr))
        }

        fun sendOwnerSay(
            sourceId: UUID,
            fromName: String,
            ownerId: UUID,
            message: String,
        ) {
            val body = WireWriter()
                .str1(fromName)
                .uuid(sourceId)
                .uuid(ownerId)
                .u8(2) // CHAT_SOURCE_OBJECT
                .u8(8) // CHAT_TYPE_OWNER
                .u8(1) // AUDIBLE_FULLY
                .vec3(128f, 128f, 25f)
                .str2(message)
                .toByteArray()
            send(Outgoing(Msg.ChatFromSimulator, body, true))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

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

    @Test
    fun viewerSessionConnectsBridgeFiltersOwnerSayAndEnforcesRlvaAndNegativeChannel() = runBlocking {
        val fakeClock = FakeMonotonicClock(10_000L)
        val sim = BridgeFakeSim()
        val sessionScope = CoroutineScope(SupervisorJob())
        val session = createTestViewerSession(
            http = stubHttp(),
            scope = sessionScope,
            clock = { fakeClock.get() },
            monotonicClock = { fakeClock.get() },
        )
        try {
            session.configureLslBridge(LslBridgeConfig(enabled = true))
            val login = LoginResult(
                agentId = sim.agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "",
                firstName = "Bridge",
                lastName = "Tester",
                regionX = sim.regionX,
                regionY = sim.regionY,
                message = "",
                buddies = emptyList(),
                inventoryRootId = UUID.randomUUID().toString(),
                mfaHash = null,
                raw = emptyMap(),
            )
            session.connect(login)
            val _ = session.state.awaitState(what = "session connected") { it == ConnectionState.CONNECTED }
            val probeList = sim.receivedViewerChat.awaitState(what = "bridge handshake probe") { it.isNotEmpty() }

            val expectedChannel = LslClientBridgeController.deriveBridgeChannel(sim.agentId)
            val probe = probeList.first()
            assertEquals(expectedChannel, probe.channel)
            assertTrue("Outbound bridge probe must use negative channel", probe.channel < 0)
            assertTrue(probe.text.endsWith("|lslBridgeVersion"))

            // Spoofed frame from another owner must NOT connect the bridge.
            val otherOwner = UUID.randomUUID()
            val spoofObj = UUID.randomUUID()
            sim.sendOwnerSay(spoofObj, "#Firestorm LSL Bridge v2.27", otherOwner, "<bridgeVer>2.27</bridgeVer>")
            sim.sendOwnerSay(spoofObj, "Sentinel Object", sim.agentId, "bridge-test-sentinel")
            val _ = session.chat.awaitState(what = "sentinel chat processed") { list ->
                list.any { it.text == "bridge-test-sentinel" }
            }
            assertEquals(LslBridgeConnectionState.CONNECTING, session.lslBridgeStatus.value.connectionState)

            // Owner-verified Firestorm bridge handshake connects and stays hidden from local chat.
            val bridgeObj = UUID.randomUUID()
            sim.sendOwnerSay(
                bridgeObj,
                "#Firestorm LSL Bridge v2.27",
                sim.agentId,
                "<bridgeURL>https://sim.example/cap</bridgeURL><bridgeVer>2.27</bridgeVer>",
            )
            val _ = session.lslBridgeStatus.awaitState(what = "bridge connected") {
                it.connectionState == LslBridgeConnectionState.CONNECTED
            }
            assertTrue(
                "Owner-verified bridge llOwnerSay frames must never leak into local chat",
                session.chat.value.none { it.ownerId == sim.agentId && (it.text.contains("<bridgeVer>") || it.text.contains("<bridgeURL>")) },
            )

            // Enable RLVa @fly=n and verify setFlying(true) + Flight Assist are both gated.
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(bridgeObj, "RLV Relay", "@fly=n")
            session._agentPosition.value = Vec3(128f, 128f, 350f)
            session.setLslBridgeFlightAssist(true)
            session.setFlying(true)
            assertFalse("RLVa @fly=n must block setFlying(true)", session.isFlying.value)
            assertFalse("RLVa @fly=n must prevent Flight Assist boost", session.lslBridgeStatus.value.flightAssistBoostActive)

            // Clear RLVa, fly at 350m, verify Flight Assist activates on negative channel and stops on setFlying(false).
            session.clearRlvaRestrictions()
            sim.clearReceivedViewerChat()
            fakeClock.advanceBy(500L)
            session.setFlying(true)
            val assistSent = sim.receivedViewerChat.awaitState(what = "flight assist start command") { list ->
                list.any { it.text.contains("|lslFlightAssist|") }
            }
            assertTrue(session.lslBridgeStatus.value.flightAssistBoostActive)
            assertTrue(assistSent.all { it.channel == expectedChannel && it.channel < 0 })

            fakeClock.advanceBy(500L)
            session.setFlying(false)
            val stopSent = sim.receivedViewerChat.awaitState(what = "flight assist stop command") { list ->
                list.any { it.text.endsWith("|lslFlightAssist|0") }
            }
            assertFalse(session.lslBridgeStatus.value.flightAssistBoostActive)
            assertTrue(stopSent.all { it.channel == expectedChannel && it.channel < 0 })
        } finally {
            session.logout()
            sim.close()
            sessionScope.cancel()
        }
    }
}
