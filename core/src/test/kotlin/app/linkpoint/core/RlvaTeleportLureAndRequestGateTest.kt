package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaTeleportLureAndRequestGateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeTeleportSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sentMessageIds = CopyOnWriteArrayList<Int>()
        val sentIms = CopyOnWriteArrayList<Incoming.InstantMessage>()
        val signal = TestSignal()

        @Volatile var running = true
        private var seq = 0
        private var client: java.net.SocketAddress? = null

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
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                val _ = sentMessageIds.add(p.messageId)
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val handle = (256000L shl 32) or 256000L
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(handle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.ImprovedInstantMessage -> {
                        val parsed = Messages.parse(p.messageId, p.body) as? Incoming.InstantMessage
                        if (parsed != null) {
                            val _ = sentIms.add(parsed)
                        }
                        signal.signal()
                    }

                    Msg.StartLure -> {
                        signal.signal()
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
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

        private fun send(out: Outgoing, zero: Boolean = false) {
            val target = client ?: return
            val s = ++seq
            val flags = if (out.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
            } else {
                PacketCodec.encode(s, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, target))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )

        fun startLureCount(): Int = sentMessageIds.count { it == Msg.StartLure }

        fun teleportRequestCount(): Int = sentIms.count { it.dialog == ImDialog.TELEPORT_REQUEST }

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun offerTeleportBlocksShowlocSendImAndStartImWhileHonoringExceptionsAndLindens() = runBlocking {
        FakeTeleportSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val regularPeer = UUID.randomUUID()
                val exemptPeer = UUID.randomUUID()
                val deniedPeer = UUID.randomUUID()
                val lindenPeer = UUID.randomUUID()

                // 1. @showloc=n blocks offerTeleport for non-Lindens, emits typed notice, sends zero StartLure.
                val _ = session.rlva.processCommand(collarId, "Collar", "@showloc=n")
                val showlocNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val showlocBlocked = session.offerTeleportResult(regularPeer, "Join me", peerName = "Alice Resident")
                assertTrue("Expected BlockedByRlva under @showloc=n", showlocBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportLureRestricted,
                    (showlocBlocked as SessionActionResult.BlockedByRlva).typedReason,
                )
                assertEquals(
                    SessionNoticeReason.RlvaTeleportLureRestricted,
                    (showlocNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(0, sim.startLureCount())

                // Linden Lab staff remain exempt even under @showloc=n.
                val lindenShowloc = session.offerTeleportResult(lindenPeer, "Support lure", peerName = "Governor Linden")
                assertEquals(SessionActionResult.Executed, lindenShowloc)
                sim.signal.awaitCondition(2_000L, "StartLure for Linden under @showloc=n") {
                    sim.startLureCount() == 1
                }

                // 2. @sendim=n with per-target exception @sendim:<exemptPeer>=add.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,sendim=n,sendim:$exemptPeer=add")
                val sendImNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val sendImBlocked = session.offerTeleportResult(regularPeer, "Join me", peerName = "Alice Resident")
                assertTrue("Expected BlockedByRlva under @sendim=n", sendImBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (sendImBlocked as SessionActionResult.BlockedByRlva).typedReason,
                )
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (sendImNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(1, sim.startLureCount())

                assertEquals(
                    SessionActionResult.Executed,
                    session.offerTeleportResult(exemptPeer, "Exempt lure", peerName = "Exempt Resident"),
                )
                sim.signal.awaitCondition(2_000L, "StartLure for @sendim-exempt peer") {
                    sim.startLureCount() == 2
                }

                // 3. @startim=n with per-target exception @startim:<exemptPeer>=add.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,startim=n,startim:$exemptPeer=add")
                val startImNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val startImBlocked = session.offerTeleportResult(regularPeer, "Join me", peerName = "Alice Resident")
                assertTrue("Expected BlockedByRlva under @startim=n", startImBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (startImBlocked as SessionActionResult.BlockedByRlva).typedReason,
                )
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (startImNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(2, sim.startLureCount())

                assertEquals(
                    SessionActionResult.Executed,
                    session.offerTeleportResult(exemptPeer, "Exempt startim lure", peerName = "Exempt Resident"),
                )
                sim.signal.awaitCondition(2_000L, "StartLure for @startim-exempt peer") {
                    sim.startLureCount() == 3
                }

                // 4. Directional deny @sendimto:<deniedPeer>=n and @startimto:<deniedPeer>=n.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,sendimto:$deniedPeer=n")
                assertTrue(session.offerTeleportResult(deniedPeer, "Blocked", peerName = "Denied Resident").isBlockedByRlva)
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,startimto:$deniedPeer=n")
                assertTrue(session.offerTeleportResult(deniedPeer, "Blocked", peerName = "Denied Resident").isBlockedByRlva)
                assertEquals(3, sim.startLureCount())

                // Linden Lab staff exempt under both @sendim=n and @startim=n.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,sendim=n,startim=n")
                assertEquals(
                    SessionActionResult.Executed,
                    session.offerTeleportResult(lindenPeer, "Staff lure", peerName = "Support Linden"),
                )
                sim.signal.awaitCondition(2_000L, "StartLure for Linden under @sendim=n,@startim=n") {
                    sim.startLureCount() == 4
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun requestTeleportBlocksSendImAndStartImWhileHonoringExceptionsAndLindens() = runBlocking {
        FakeTeleportSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val regularPeer = UUID.randomUUID()
                val exemptPeer = UUID.randomUUID()
                val deniedPeer = UUID.randomUUID()
                val lindenPeer = UUID.randomUUID()

                // 1. @sendim=n blocks requestTeleport and emits RlvaImRestricted with zero IM_TELEPORT_REQUEST packets.
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$exemptPeer=add")
                val sendImNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val sendImBlocked = session.requestTeleportResult(regularPeer, "TP me?", peerName = "Bob Resident")
                assertTrue("Expected BlockedByRlva under @sendim=n", sendImBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (sendImBlocked as SessionActionResult.BlockedByRlva).typedReason,
                )
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (sendImNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(0, sim.teleportRequestCount())

                // Directional exception allows requestTeleport.
                assertEquals(
                    SessionActionResult.Executed,
                    session.requestTeleportResult(exemptPeer, "TP me?", peerName = "Exempt Resident"),
                )
                sim.signal.awaitCondition(2_000L, "IM_TELEPORT_REQUEST for @sendim-exempt peer") {
                    sim.teleportRequestCount() == 1
                }

                // 2. @startim=n blocks requestTeleport and emits RlvaImRestricted.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,startim=n,startim:$exemptPeer=add")
                val startImNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val startImBlocked = session.requestTeleportResult(regularPeer, "TP me?", peerName = "Bob Resident")
                assertTrue("Expected BlockedByRlva under @startim=n", startImBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (startImBlocked as SessionActionResult.BlockedByRlva).typedReason,
                )
                assertEquals(
                    SessionNoticeReason.RlvaImRestricted,
                    (startImNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(1, sim.teleportRequestCount())

                assertEquals(
                    SessionActionResult.Executed,
                    session.requestTeleportResult(exemptPeer, "TP me?", peerName = "Exempt Resident"),
                )
                sim.signal.awaitCondition(2_000L, "IM_TELEPORT_REQUEST for @startim-exempt peer") {
                    sim.teleportRequestCount() == 2
                }

                // 3. Directional deny @startimto:<deniedPeer>=n and @sendimto:<deniedPeer>=n.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,startimto:$deniedPeer=n")
                assertTrue(session.requestTeleportResult(deniedPeer, "TP me?", peerName = "Denied Resident").isBlockedByRlva)
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,sendimto:$deniedPeer=n")
                assertTrue(session.requestTeleportResult(deniedPeer, "TP me?", peerName = "Denied Resident").isBlockedByRlva)
                assertEquals(2, sim.teleportRequestCount())

                // 4. Linden Lab staff remain exempt under both @sendim=n and @startim=n.
                val _ = session.rlva.processCommand(collarId, "Collar", "@clear,sendim=n,startim=n")
                assertEquals(
                    SessionActionResult.Executed,
                    session.requestTeleportResult(lindenPeer, "Help TP?", peerName = "Governor Linden"),
                )
                sim.signal.awaitCondition(2_000L, "IM_TELEPORT_REQUEST for Linden staff") {
                    sim.teleportRequestCount() == 3
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun acceptOfferTeleportRequestHonorsShowlocAndImLocksWithoutDroppingOffer() = runBlocking {
        FakeTeleportSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val requesterId = UUID.randomUUID()
                val lindenId = UUID.randomUUID()

                session.onInstantMessage(
                    Incoming.InstantMessage(
                        fromGroup = false,
                        fromAgentId = requesterId,
                        toAgentId = sim.agent,
                        regionId = Messages.NULL_UUID,
                        position = floatArrayOf(128f, 128f, 25f),
                        offline = 0,
                        dialog = ImDialog.TELEPORT_REQUEST,
                        sessionId = UUID.randomUUID(),
                        timestamp = 0L,
                        fromName = "Alice Resident",
                        message = "Please TP me",
                        binaryBucket = ByteArray(0),
                    ),
                )
                session.onInstantMessage(
                    Incoming.InstantMessage(
                        fromGroup = false,
                        fromAgentId = lindenId,
                        toAgentId = sim.agent,
                        regionId = Messages.NULL_UUID,
                        position = floatArrayOf(128f, 128f, 25f),
                        offline = 0,
                        dialog = ImDialog.TELEPORT_REQUEST,
                        sessionId = UUID.randomUUID(),
                        timestamp = 0L,
                        fromName = "Support Linden",
                        message = "Staff TP",
                        binaryBucket = ByteArray(0),
                    ),
                )

                val regularOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>()
                    .single { it.fromId == requesterId }
                val lindenOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>()
                    .single { it.fromId == lindenId }

                // Under @showloc=n, accepting a non-Linden teleport request is blocked and stays queued.
                val _ = session.rlva.processCommand(collarId, "Collar", "@showloc=n")
                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptOffer(regularOffer)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportLureRestricted,
                    (noticeDeferred.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(0, sim.startLureCount())
                assertTrue("Blocked offer must stay queued", session.offers.value.any { it.id == regularOffer.id })

                // Linden Lab staff request still succeeds under @showloc=n + @sendim=n + @startim=n.
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendim=n,startim=n")
                session.acceptOffer(lindenOffer)
                sim.signal.awaitCondition(2_000L, "StartLure for Linden TeleportRequest") {
                    sim.startLureCount() == 1
                }
                assertTrue("Accepted Linden offer should be removed", session.offers.value.none { it.id == lindenOffer.id })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
