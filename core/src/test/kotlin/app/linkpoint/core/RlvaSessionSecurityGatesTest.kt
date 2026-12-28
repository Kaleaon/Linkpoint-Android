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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaSessionSecurityGatesTest {

    private class FakeSecuritySim : AutoCloseable {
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
                            signal.signal()
                        }
                    }

                    Msg.StartLure, Msg.ActivateGroup -> {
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

        private fun send(o: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (o.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, o.id, o.body)
            } else {
                PacketCodec.encode(s, flags, o.id, o.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 23456,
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

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun startGroupSessionAndAcceptConferenceInvitationEnforceStartImAndImLocks() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val groupId = UUID.randomUUID()
                val inviterId = UUID.randomUUID()
                val confId = UUID.randomUUID()
                val peerNew = UUID.randomUUID()
                val peerActive = UUID.randomUUID()

                // Establish an active 1:1 IM thread with peerActive before locking @startim=n.
                session.onInstantMessage(
                    im(
                        from = peerActive,
                        fromName = "Active Peer",
                        dialog = ImDialog.MESSAGE_FROM_AGENT,
                        message = "already chatting",
                        to = sim.agent,
                    ),
                )
                sim.sentIms.clear()

                // Lock @startim=n (without @sendim=n).
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim=n")

                // 1. Starting a new group session is blocked and emits RlvaImRestricted.
                val groupNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.startGroupSession(groupId)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (groupNotice.await() as ViewerNotice.Error).typedReason)
                assertFalse(groupId in session.activeGroupSessions.value)
                assertTrue(sim.sentIms.none { it.dialog == ImDialog.SESSION_GROUP_START })

                // 2. Accepting a conference invitation is blocked while @startim=n is active.
                val invitation = PendingOffer.ConferenceInvitation(
                    id = confId,
                    sessionId = confId,
                    fromName = "Inviter Resident",
                    sessionName = "Squad Chat",
                    text = "Join us",
                    fromId = inviterId,
                )
                val confNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptConferenceInvitation(invitation)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (confNotice.await() as ViewerNotice.Error).typedReason)
                assertFalse(confId in session.conferenceSessions.value)

                // 3. Starting a new 1:1 IM thread with peerNew is blocked, while replying to peerActive succeeds.
                val blockedNew = session.sendInstantMessageResult(peerNew, "first message", peerName = "New Peer")
                assertTrue(blockedNew is SessionActionResult.BlockedByRlva)
                assertTrue(sim.sentIms.none { it.message == "first message" })

                val replyActive = session.sendInstantMessageResult(peerActive, "reply in active thread", peerName = "Active Peer")
                assertTrue(replyActive is SessionActionResult.Executed)
                sim.signal.awaitCondition(2_000L, "active thread reply") {
                    sim.sentIms.any { it.message == "reply in active thread" }
                }

                // 4. Granting exception for groupId and inviterId allows both starts.
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim:$groupId=add,startim:$inviterId=add")
                session.startGroupSession(groupId)
                assertTrue(groupId in session.activeGroupSessions.value)

                session.acceptConferenceInvitation(invitation)
                assertTrue(confId in session.conferenceSessions.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun activateGroupEnforcesSetGroupRestrictionAndAllowsAfterRelease() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val groupId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=n")

                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.activateGroup(groupId)
                val notice = noticeDeferred.await() as ViewerNotice.Error
                assertTrue(notice.text.contains("RLVa", ignoreCase = true))
                assertNull(session.activeGroupId.value)
                assertTrue(sim.sentMessageIds.none { it == Msg.ActivateGroup })

                // Release @setgroup=y and verify activation succeeds.
                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=y")
                session.activateGroup(groupId)
                assertEquals(groupId, session.activeGroupId.value)
                sim.signal.awaitCondition(2_000L, "ActivateGroup packet") {
                    sim.sentMessageIds.any { it == Msg.ActivateGroup }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun teleportRequestEnforcesTpRequestAndAcceptTpRequestSecRules() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val otherObjId = UUID.randomUUID()
                val ownerId = UUID.randomUUID()
                val strangerId = UUID.randomUUID()
                val lindenId = UUID.randomUUID()

                // Lock @tprequest_sec=n on collar; otherObj's exception must NOT bypass it.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest_sec=n")
                val _ = session.rlva.processCommand(otherObjId, "Other", "@accepttprequest:$ownerId=add")

                session.onInstantMessage(
                    im(
                        from = ownerId,
                        fromName = "Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me please",
                        to = sim.agent,
                    ),
                )
                assertTrue("Cross-object exception must not auto-accept", sim.sentMessageIds.none { it == Msg.StartLure })
                assertTrue("Blocked teleport request must not create offer", session.offers.value.none { it is PendingOffer.TeleportRequest })

                // Linden Lab staff teleport request bypasses @tprequest_sec=n and queues offer.
                session.onInstantMessage(
                    im(
                        from = lindenId,
                        fromName = "Support Linden",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Staff TP request",
                        to = sim.agent,
                    ),
                )
                assertTrue(session.offers.value.any { it is PendingOffer.TeleportRequest && it.fromId == lindenId })

                // Same-object @accepttprequest:ownerId=add auto-accepts by sending StartLure.
                val _ = session.rlva.processCommand(collarId, "Collar", "@accepttprequest:$ownerId=add")
                session.onInstantMessage(
                    im(
                        from = ownerId,
                        fromName = "Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me now",
                        to = sim.agent,
                    ),
                )
                sim.signal.awaitCondition(2_000L, "StartLure auto-accept") {
                    sim.sentMessageIds.any { it == Msg.StartLure }
                }
                assertTrue("Auto-accepted request should not queue pending offer", session.offers.value.none { it is PendingOffer.TeleportRequest && it.fromId == ownerId })

                // Stranger remains blocked.
                session.onInstantMessage(
                    im(
                        from = strangerId,
                        fromName = "Stranger Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Can I come?",
                        to = sim.agent,
                    ),
                )
                assertTrue(session.offers.value.none { it is PendingOffer.TeleportRequest && it.fromId == strangerId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedTeleportRequestAcceptanceEnforcesTpRequestRestrictionsExceptionsAndLindenExemption() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val otherObjId = UUID.randomUUID()
                val requesterA = UUID.randomUUID()
                val requesterB = UUID.randomUUID()
                val requesterSec = UUID.randomUUID()
                val lindenId = UUID.randomUUID()

                // Queue teleport requests BEFORE activating @tprequest restrictions.
                session.onInstantMessage(
                    im(
                        from = requesterA,
                        fromName = "Alice Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me A",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = requesterB,
                        fromName = "Bob Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me B",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = requesterSec,
                        fromName = "Carol Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me Sec",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = lindenId,
                        fromName = "Support Linden",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Staff TP request",
                        to = sim.agent,
                    ),
                )

                val reqA = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().first { it.fromId == requesterA }
                val reqB = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().first { it.fromId == requesterB }
                val reqSec = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().first { it.fromId == requesterSec }
                val lindenReq = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().first { it.fromId == lindenId }

                // Activate @tprequest=n after offers are already queued.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest=n")
                sim.sentMessageIds.clear()

                // Accepting a queued request from a regular resident is blocked and keeps the offer queued.
                val blockedNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptOffer(reqA)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportRequestRestricted,
                    (blockedNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertTrue("Blocked queued TP request must not send StartLure", sim.sentMessageIds.none { it == Msg.StartLure })
                assertTrue("Blocked queued TP request must remain in offers", reqA in session.offers.value)

                // Linden Lab staff queued request remains acceptable under @tprequest=n.
                session.acceptOffer(lindenReq)
                sim.signal.awaitCondition(2_000L, "Linden StartLure") {
                    sim.sentMessageIds.any { it == Msg.StartLure }
                }
                assertFalse("Accepted Linden TP request should be removed from offers", lindenReq in session.offers.value)

                // Per-sender exception allows accepting reqA while reqB remains blocked and declinable.
                sim.sentMessageIds.clear()
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest:$requesterA=add")
                session.acceptOffer(reqA)
                sim.signal.awaitCondition(2_000L, "Excepted StartLure") {
                    sim.sentMessageIds.any { it == Msg.StartLure }
                }
                assertFalse("Accepted excepted TP request should be removed from offers", reqA in session.offers.value)

                // Blocked offer can still be declined.
                session.declineOffer(reqB)
                assertFalse("Declined TP request should be removed from offers", reqB in session.offers.value)

                // Under @tprequest_sec=n, a cross-object exception must not bypass acceptance; same-object exception allows it.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest=y,tprequest_sec=n")
                val _ = session.rlva.processCommand(otherObjId, "Other", "@tprequest:$requesterSec=add")
                sim.sentMessageIds.clear()

                val secBlockedNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptOffer(reqSec)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportRequestRestricted,
                    (secBlockedNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertTrue("Cross-object exception must not bypass @tprequest_sec=n", sim.sentMessageIds.none { it == Msg.StartLure })
                assertTrue("Offer blocked by @tprequest_sec=n must remain in offers", reqSec in session.offers.value)

                val _ = session.rlva.processCommand(collarId, "Collar", "@accepttprequest:$requesterSec=add")
                session.acceptOffer(reqSec)
                sim.signal.awaitCondition(2_000L, "Same-object @tprequest_sec exception StartLure") {
                    sim.sentMessageIds.any { it == Msg.StartLure }
                }
                assertFalse("Accepted @tprequest_sec excepted offer should be removed", reqSec in session.offers.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun im(
        from: UUID,
        fromName: String,
        dialog: Int,
        message: String,
        sessionId: UUID = UUID.randomUUID(),
        to: UUID = UUID.randomUUID(),
    ): Incoming.InstantMessage = Incoming.InstantMessage(
        fromGroup = false,
        fromAgentId = from,
        toAgentId = to,
        regionId = Messages.NULL_UUID,
        position = floatArrayOf(128f, 128f, 25f),
        offline = 0,
        dialog = dialog,
        sessionId = sessionId,
        timestamp = 0L,
        fromName = fromName,
        message = message,
        binaryBucket = ByteArray(0),
    )
}
