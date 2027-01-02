package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NotificationOfferSubtype
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class CallingCardProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun callingCardWireIdsAndCodecRoundTripMatchSecondLifeTemplate() {
        assertEquals(0xFFFF012D.toInt(), Msg.OfferCallingCard)
        assertEquals(0xFFFF012E.toInt(), Msg.AcceptCallingCard)
        assertEquals(0xFFFF012F.toInt(), Msg.DeclineCallingCard)

        val agentId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val sessionId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val destId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val txId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val folderId = UUID.fromString("55555555-5555-4555-8555-555555555555")

        val offerOut = Messages.offerCallingCard(agentId, sessionId, destId, txId)
        val offerBytes = PacketCodec.encode(1, PacketFlags.RELIABLE, offerOut.id, offerOut.body)
        val offerPkt = PacketCodec.decode(offerBytes, offerBytes.size)
        val offerIn = Messages.parse(offerPkt.messageId, offerPkt.body) as Incoming.OfferCallingCard
        assertEquals(agentId, offerIn.sourceId)
        assertEquals(destId, offerIn.destId)
        assertEquals(txId, offerIn.transactionId)

        val acceptOut = Messages.acceptCallingCard(agentId, sessionId, txId, folderId)
        val acceptBytes = PacketCodec.encode(2, PacketFlags.RELIABLE, acceptOut.id, acceptOut.body)
        val acceptPkt = PacketCodec.decode(acceptBytes, acceptBytes.size)
        val acceptIn = Messages.parse(acceptPkt.messageId, acceptPkt.body) as Incoming.AcceptCallingCard
        assertEquals(agentId, acceptIn.agentId)
        assertEquals(txId, acceptIn.transactionId)
        assertEquals(listOf(folderId), acceptIn.folderIds)

        val declineOut = Messages.declineCallingCard(agentId, sessionId, txId)
        val declineBytes = PacketCodec.encode(3, PacketFlags.RELIABLE, declineOut.id, declineOut.body)
        val declinePkt = PacketCodec.decode(declineBytes, declineBytes.size)
        val declineIn = Messages.parse(declinePkt.messageId, declinePkt.body) as Incoming.DeclineCallingCard
        assertEquals(agentId, declineIn.agentId)
        assertEquals(txId, declineIn.transactionId)
    }

    private class CallingCardSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 150 }
        val agent: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val offersReceived = CopyOnWriteArrayList<Incoming.OfferCallingCard>()
        val acceptsReceived = CopyOnWriteArrayList<Incoming.AcceptCallingCard>()
        val declinesReceived = CopyOnWriteArrayList<Incoming.DeclineCallingCard>()
        val folderFetches = CopyOnWriteArrayList<UUID>()
        val signal = TestSignal()

        @Volatile private var running = true

        @Volatile private var client: SocketAddress? = null
        private var seq = 0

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
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.reliable) send(Messages.packetAck(listOf(pkt.sequence)))
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent)
                                    .uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 30f)
                                    .vec3(1f, 0f, 0f)
                                    .u64((1000L * 256 shl 32) or (1001L * 256))
                                    .u32(0)
                                    .u16(0)
                                    .toByteArray(),
                                true,
                            ),
                        )
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter()
                                    .u32(0)
                                    .u8(13)
                                    .str1("CallingCard Sim")
                                    .uuid(UUID.randomUUID())
                                    .bool(false)
                                    .f32(20f)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.OfferCallingCard -> {
                        (Messages.parse(pkt.messageId, pkt.body) as? Incoming.OfferCallingCard)?.let {
                            offersReceived.add(it)
                        }
                    }

                    Msg.AcceptCallingCard -> {
                        (Messages.parse(pkt.messageId, pkt.body) as? Incoming.AcceptCallingCard)?.let {
                            acceptsReceived.add(it)
                        }
                    }

                    Msg.DeclineCallingCard -> {
                        (Messages.parse(pkt.messageId, pkt.body) as? Incoming.DeclineCallingCard)?.let {
                            declinesReceived.add(it)
                        }
                    }

                    Msg.FetchInventoryDescendents -> {
                        val r = WireReader(pkt.body)
                        r.uuid() // AgentID
                        r.uuid() // SessionID
                        val folderId = r.uuid()
                        folderFetches.add(folderId)
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(UUID.randomUUID()).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
                signal.signal()
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun send(msg: Outgoing) {
            val dest = client ?: return
            val encoded = PacketCodec.encode(++seq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
            val _ = runCatching { socket.send(DatagramPacket(encoded, encoded.size, dest)) }
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private val noHttp = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun viewerSessionHandlesCallingCardOfferAcceptDeclineDndAndMute(): Unit = runBlocking {
        CallingCardSim().use { sim ->
            val rootFolderId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
            val callingCardsFolderId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
            val peerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")

            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 9001,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "",
                firstName = "Test",
                lastName = "Resident",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootFolderId.toString(),
                inventorySkeleton = listOf(
                    InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                    InventoryFolder(callingCardsFolderId, rootFolderId, "Calling Cards", 2, 1),
                ),
                libraryRootId = null,
                libraryOwnerId = null,
                librarySkeleton = emptyList(),
                mfaHash = null,
                raw = emptyMap(),
            )

            val sc = liveIoTestScope()
            val session = createTestViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login)
                val _ = session.region.awaitState(timeoutMs = 4_000) { it?.name == "CallingCard Sim" }

                // 1. Outgoing OfferCallingCard
                session.offerCallingCard(peerId)
                val sentOffer = sim.signal.awaitValue(timeoutMs = 2_000, what = "OfferCallingCard") {
                    sim.offersReceived.firstOrNull()
                }
                assertEquals(sim.agent, sentOffer.sourceId)
                assertEquals(peerId, sentOffer.destId)
                assertNotEquals(Messages.NULL_UUID, sentOffer.transactionId)

                // 2. Incoming OfferCallingCard -> queues PendingOffer.CallingCard + notification
                val txAccept = UUID.randomUUID()
                sim.send(Messages.offerCallingCard(peerId, Messages.NULL_UUID, sim.agent, txAccept))
                val queuedOffer = session.offers.awaitStateValue(timeoutMs = 2_000, what = "CallingCard offer") { list ->
                    list.filterIsInstance<PendingOffer.CallingCard>().firstOrNull { it.id == txAccept }
                }
                assertEquals(peerId, queuedOffer.fromId)
                val _ = session.notifications.awaitStateValue(timeoutMs = 2_000, what = "CallingCard notification") { list ->
                    list.firstOrNull { it.offerSubtype == NotificationOfferSubtype.CALLING_CARD }
                }

                // 3. Accept -> sends AcceptCallingCard with Calling Cards folder & triggers folder refresh
                session.acceptOffer(queuedOffer)
                val sentAccept = sim.signal.awaitValue(timeoutMs = 2_000, what = "AcceptCallingCard") {
                    sim.acceptsReceived.firstOrNull { it.transactionId == txAccept }
                }
                assertEquals(listOf(callingCardsFolderId), sentAccept.folderIds)
                val _ = sim.signal.awaitValue(timeoutMs = 2_000, what = "Calling Cards folder refresh") {
                    sim.folderFetches.firstOrNull { it == callingCardsFolderId }
                }
                assertFalse(session.offers.value.any { it.id == queuedOffer.id })

                // 4. Decline -> sends DeclineCallingCard
                val txDecline = UUID.randomUUID()
                sim.send(Messages.offerCallingCard(peerId, Messages.NULL_UUID, sim.agent, txDecline))
                val toDecline = session.offers.awaitStateValue(timeoutMs = 2_000, what = "CallingCard offer to decline") { list ->
                    list.filterIsInstance<PendingOffer.CallingCard>().firstOrNull { it.id == txDecline }
                }
                session.declineOffer(toDecline)
                val _ = sim.signal.awaitValue(timeoutMs = 2_000, what = "DeclineCallingCard") {
                    sim.declinesReceived.firstOrNull { it.transactionId == txDecline }
                }

                // 5. DND auto-declines incoming Calling Card offers without queueing
                session.setDoNotDisturb(true)
                val txDnd = UUID.randomUUID()
                sim.send(Messages.offerCallingCard(peerId, Messages.NULL_UUID, sim.agent, txDnd))
                val _ = sim.signal.awaitValue(timeoutMs = 2_000, what = "DND DeclineCallingCard") {
                    sim.declinesReceived.firstOrNull { it.transactionId == txDnd }
                }
                assertFalse(session.offers.value.any { (it as? PendingOffer.CallingCard)?.id == txDnd })

                // 6. Muted resident auto-declines incoming Calling Card offers without queueing
                session.setDoNotDisturb(false)
                session.muteEntity(peerId, "Muted Peer", isObject = false)
                val txMuted = UUID.randomUUID()
                sim.send(Messages.offerCallingCard(peerId, Messages.NULL_UUID, sim.agent, txMuted))
                val _ = sim.signal.awaitValue(timeoutMs = 2_000, what = "Muted DeclineCallingCard") {
                    sim.declinesReceived.firstOrNull { it.transactionId == txMuted }
                }
                assertFalse(session.offers.value.any { (it as? PendingOffer.CallingCard)?.id == txMuted })

                // 7. Incoming AcceptCallingCard / DeclineCallingCard surface system status chat
                sim.send(Messages.acceptCallingCard(peerId, Messages.NULL_UUID, UUID.randomUUID(), callingCardsFolderId))
                sim.send(Messages.declineCallingCard(peerId, Messages.NULL_UUID, UUID.randomUUID()))
                val _ = session.chat.awaitState(timeoutMs = 2_000) { messages ->
                    messages.any { it.text.contains("accepted your calling card", ignoreCase = true) } &&
                        messages.any { it.text.contains("declined your calling card", ignoreCase = true) }
                }
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
