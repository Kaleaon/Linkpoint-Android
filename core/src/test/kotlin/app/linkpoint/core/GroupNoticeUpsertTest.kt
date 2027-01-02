package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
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
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Regression tests for preserving [app.linkpoint.core.model.GroupNotice.attachmentState] and
 * resolved notification state across `ImDialog.GROUP_NOTICE_REQUESTED` and duplicate
 * `ImDialog.GROUP_NOTICE` deliveries.
 */
class GroupNoticeUpsertTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class NoticeTestSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 150 }
        val agent: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val imsReceived = CopyOnWriteArrayList<Incoming.InstantMessage>()
        val knownGroupNames = ConcurrentHashMap<UUID, String>()
        val activitySignal = TestSignal()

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
                                    .str1("Notice Region")
                                    .uuid(UUID.randomUUID())
                                    .bool(false)
                                    .f32(20f)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.ImprovedInstantMessage -> {
                        val parsed = Messages.parse(Msg.ImprovedInstantMessage, pkt.body)
                        if (parsed is Incoming.InstantMessage) imsReceived += parsed
                    }

                    Msg.UUIDGroupNameRequest -> {
                        val r = WireReader(pkt.body)
                        val count = r.u8()
                        val asked = List(count) { r.uuid() }
                        val resolved = asked.mapNotNull { id -> knownGroupNames[id]?.let { id to it } }
                        if (resolved.isNotEmpty()) {
                            val w = WireWriter().u8(resolved.size)
                            resolved.forEach { (id, name) -> w.uuid(id).str1(name) }
                            send(Outgoing(Msg.UUIDGroupNameReply, w.toByteArray(), true))
                        }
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
                activitySignal.signal()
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

        fun injectIm(
            fromId: UUID,
            fromName: String,
            dialog: Int,
            sessionId: UUID,
            message: String,
            binaryBucket: ByteArray = ByteArray(0),
            fromGroup: Boolean = true,
            timestampSec: Long = 1_765_000_000L,
        ) {
            val body = WireWriter()
                .uuid(fromId)
                .uuid(UUID(0, 0))
                .bool(fromGroup)
                .uuid(agent)
                .u32(0)
                .uuid(UUID(0, 0))
                .vec3(0f, 0f, 0f)
                .u8(0)
                .u8(dialog)
                .uuid(sessionId)
                .u32(timestampSec)
                .str1(fromName)
                .str2(message)
                .bin2(binaryBucket)
                .u32(0)
                .toByteArray()
            send(Outgoing(Msg.ImprovedInstantMessage, body, true))
        }

        override fun close() {
            running = false
            val _ = runCatching { socket.close() }
        }
    }

    private val invRoot = UUID.fromString("e0e0e0e0-0000-4000-8000-000000000000")
    private val landmarksFolder = UUID.fromString("e0e0e0e0-0000-4000-8000-000000000003")

    private fun login(sim: NoticeTestSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 777,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Tester",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = invRoot.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(invRoot, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(landmarksFolder, invRoot, "Landmarks", 3, 1),
        ),
        libraryRootId = null,
        libraryOwnerId = null,
        librarySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private val noHttp = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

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
    fun groupNoticeUpsertPreservesAcceptedAttachmentStateAndNotificationResolution() = runBlocking {
        NoticeTestSim().use { sim ->
            val groupId = UUID.randomUUID()
            sim.knownGroupNames[groupId] = "Preserved Guild"

            val sc = liveIoTestScope()
            val s = createTestViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            s.connect(login(sim))

            val noticeId = UUID.randomUUID()
            val attachmentBucket = Messages.encodeGroupNoticeBucket(
                groupId = groupId,
                hasAttachment = true,
                assetType = 3,
                itemName = "Guild Hall LM",
            )
            sim.injectIm(
                fromId = groupId,
                fromName = "Archivist",
                dialog = ImDialog.GROUP_NOTICE,
                sessionId = noticeId,
                message = "Archive Pack|Initial notice body.",
                binaryBucket = attachmentBucket,
            )

            val notice =
                s.groupNotices.awaitStateValue(what = "initial group notice") { list ->
                    list.firstOrNull { it.id == noticeId && it.groupName == "Preserved Guild" }
                }
            assertEquals(NoticeAttachmentState.AVAILABLE, notice.attachmentState)
            assertEquals(1, s.unreadNoticeCount.value)
            assertEquals(
                NotificationStatus.UNREAD,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )

            s.inventoryOfferDeliveryTimeoutMs = 100L
            s.acceptGroupNoticeAttachment(notice)
            val acceptedIm =
                sim.activitySignal.awaitValue(what = "accepted notice IM") {
                    sim.imsReceived.firstOrNull { it.sessionId == noticeId }
                }
            assertEquals(ImDialog.GROUP_NOTICE_INVENTORY_ACCEPTED, acceptedIm.dialog)
            assertEquals(
                NoticeAttachmentState.ACCEPTED,
                s.groupNotices.value.first { it.id == noticeId }.attachmentState,
            )
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )

            // Re-requesting the historical notice updates body while preserving ACCEPTED state.
            sim.injectIm(
                fromId = groupId,
                fromName = "Archivist",
                dialog = ImDialog.GROUP_NOTICE_REQUESTED,
                sessionId = noticeId,
                message = "Archive Pack|Updated historical body.",
                binaryBucket = attachmentBucket,
            )
            val afterRequested =
                s.groupNotices.awaitStateValue(what = "requested notice upsert") { list ->
                    list.firstOrNull { it.id == noticeId && it.body == "Updated historical body." }
                }
            assertEquals(NoticeAttachmentState.ACCEPTED, afterRequested.attachmentState)
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )
            s.acceptGroupNoticeAttachment(afterRequested)
            assertEquals(1, sim.imsReceived.count { it.sessionId == noticeId })

            // Duplicate GROUP_NOTICE preserves ACCEPTED state and does not reopen notification or bump unread count.
            sim.injectIm(
                fromId = groupId,
                fromName = "Archivist",
                dialog = ImDialog.GROUP_NOTICE,
                sessionId = noticeId,
                message = "Archive Pack|Redelivered notice body.",
                binaryBucket = attachmentBucket,
            )
            val afterDuplicate =
                s.groupNotices.awaitStateValue(what = "duplicate GROUP_NOTICE upsert") { list ->
                    list.firstOrNull { it.id == noticeId && it.body == "Redelivered notice body." }
                }
            assertEquals(NoticeAttachmentState.ACCEPTED, afterDuplicate.attachmentState)
            assertEquals(1, s.unreadNoticeCount.value)
            assertEquals(0, s.unreadNotificationCount.value)
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )
            s.acceptGroupNoticeAttachment(afterDuplicate)
            assertEquals(1, sim.imsReceived.count { it.sessionId == noticeId })

            s.logout()
            sc.cancel()
        }
    }

    @Test
    fun groupNoticeUpsertPreservesDeclinedAttachmentStateAndNotificationResolution() = runBlocking {
        NoticeTestSim().use { sim ->
            val groupId = UUID.randomUUID()
            sim.knownGroupNames[groupId] = "Declined Guild"

            val sc = liveIoTestScope()
            val s = createTestViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            s.connect(login(sim))

            val noticeId = UUID.randomUUID()
            val attachmentBucket = Messages.encodeGroupNoticeBucket(
                groupId = groupId,
                hasAttachment = true,
                assetType = 3,
                itemName = "Optional LM",
            )
            sim.injectIm(
                fromId = groupId,
                fromName = "Officer",
                dialog = ImDialog.GROUP_NOTICE,
                sessionId = noticeId,
                message = "Weekly Flyer|Initial flyer body.",
                binaryBucket = attachmentBucket,
            )

            val notice =
                s.groupNotices.awaitStateValue(what = "initial group notice to decline") { list ->
                    list.firstOrNull { it.id == noticeId && it.groupName == "Declined Guild" }
                }
            assertEquals(NoticeAttachmentState.AVAILABLE, notice.attachmentState)
            assertEquals(1, s.unreadNoticeCount.value)

            s.declineGroupNoticeAttachment(notice)
            val declinedIm =
                sim.activitySignal.awaitValue(what = "declined notice IM") {
                    sim.imsReceived.firstOrNull { it.sessionId == noticeId }
                }
            assertEquals(ImDialog.GROUP_NOTICE_INVENTORY_DECLINED, declinedIm.dialog)
            assertEquals(
                NoticeAttachmentState.DECLINED,
                s.groupNotices.value.first { it.id == noticeId }.attachmentState,
            )
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )

            // Re-requesting the notice preserves DECLINED state and prevents duplicate decline IMs.
            sim.injectIm(
                fromId = groupId,
                fromName = "Officer",
                dialog = ImDialog.GROUP_NOTICE_REQUESTED,
                sessionId = noticeId,
                message = "Weekly Flyer|Updated flyer body.",
                binaryBucket = attachmentBucket,
            )
            val afterRequested =
                s.groupNotices.awaitStateValue(what = "requested declined notice upsert") { list ->
                    list.firstOrNull { it.id == noticeId && it.body == "Updated flyer body." }
                }
            assertEquals(NoticeAttachmentState.DECLINED, afterRequested.attachmentState)
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )
            s.declineGroupNoticeAttachment(afterRequested)
            assertEquals(1, sim.imsReceived.count { it.sessionId == noticeId })

            // Duplicate GROUP_NOTICE preserves DECLINED state, unread notice count, and notification resolution.
            sim.injectIm(
                fromId = groupId,
                fromName = "Officer",
                dialog = ImDialog.GROUP_NOTICE,
                sessionId = noticeId,
                message = "Weekly Flyer|Redelivered flyer body.",
                binaryBucket = attachmentBucket,
            )
            val afterDuplicate =
                s.groupNotices.awaitStateValue(what = "duplicate declined GROUP_NOTICE upsert") { list ->
                    list.firstOrNull { it.id == noticeId && it.body == "Redelivered flyer body." }
                }
            assertEquals(NoticeAttachmentState.DECLINED, afterDuplicate.attachmentState)
            assertEquals(1, s.unreadNoticeCount.value)
            assertEquals(0, s.unreadNotificationCount.value)
            assertEquals(
                NotificationStatus.RESOLVED,
                s.notifications.value.first { it.referenceId == noticeId.toString() }.status,
            )
            s.declineGroupNoticeAttachment(afterDuplicate)
            assertEquals(1, sim.imsReceived.count { it.sessionId == noticeId })

            s.logout()
            sc.cancel()
        }
    }

    @Test
    fun groupNoticeWithZeroSessionIdDefaultsToAvailableAndRecordsNotification() = runBlocking {
        NoticeTestSim().use { sim ->
            val groupId = UUID.randomUUID()
            sim.knownGroupNames[groupId] = "Fresh Guild"

            val sc = liveIoTestScope()
            val s = createTestViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            s.connect(login(sim))

            val attachmentBucket = Messages.encodeGroupNoticeBucket(
                groupId = groupId,
                hasAttachment = true,
                assetType = 3,
                itemName = "Fresh LM",
            )
            sim.injectIm(
                fromId = groupId,
                fromName = "Leader",
                dialog = ImDialog.GROUP_NOTICE,
                sessionId = UUID(0, 0),
                message = "Zero Session|Fresh notice.",
                binaryBucket = attachmentBucket,
            )

            val notice =
                s.groupNotices.awaitStateValue(what = "zero-session group notice") { list ->
                    list.firstOrNull { it.subject == "Zero Session" && it.groupName == "Fresh Guild" }
                }
            assertEquals(NoticeAttachmentState.AVAILABLE, notice.attachmentState)
            assertEquals(1, s.unreadNoticeCount.value)
            assertEquals(1, s.unreadNotificationCount.value)

            s.logout()
            sc.cancel()
        }
    }
}
