package app.linkpoint.core

import app.linkpoint.core.chat.ChatHistoryDeduplicator
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.ServerDmHistoryClient
import app.linkpoint.core.net.ServerDmHistoryPage
import app.linkpoint.core.net.ServerDmMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ServerDmHistoryTest {
    private val agentId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val peerId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val secondPeerId = UUID.fromString("33333333-3333-3333-3333-333333333333")

    // Valid RFC 4122 UUIDv1 strings ordered chronologically: T1 < T2 < T3.
    private val msgId1 = "10000000-0000-11f1-8000-000000000001"
    private val msgId2 = "20000000-0000-11f1-8000-000000000002"
    private val msgId3 = "30000000-0000-11f1-8000-000000000003"

    @Test
    fun `Caps wantedFor includes server DM history on Second Life and excludes OpenSim and LocalGrid`() {
        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val unknownWanted = Caps.wantedFor(GridPlatform.UNKNOWN)
        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        val localWanted = Caps.wantedFor(GridPlatform.LOCAL)

        assertTrue(Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS in slWanted)
        assertTrue(Caps.CAP_PERSISTENT_CHAT_HISTORY in slWanted)
        assertTrue(Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS in unknownWanted)
        assertTrue(Caps.CAP_PERSISTENT_CHAT_HISTORY in unknownWanted)

        assertFalse(Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS in openSimWanted)
        assertFalse(Caps.CAP_PERSISTENT_CHAT_HISTORY in openSimWanted)

        assertFalse(Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS in localWanted)
        assertFalse(Caps.CAP_PERSISTENT_CHAT_HISTORY in localWanted)
    }

    @Test
    fun `parseConversationList parses direct threads and ignores group, adhoc, and null system rows`() {
        val convId = ServerDmHistoryClient.directConversationId(agentId, peerId)
        val systemConvId = ServerDmHistoryClient.directConversationId(agentId, Messages.NULL_UUID)
        val payload = listOf(
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to convId,
                "other_participant_id" to peerId.toString(),
                "last_msg_id" to msgId2,
            ),
            mapOf(
                "conversation_type" to "group",
                "conversation_id" to "group-1234",
            ),
            mapOf(
                "conversation_type" to "adhoc",
                "conversation_id" to "adhoc-5678",
            ),
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to systemConvId,
                "other_participant_id" to Messages.NULL_UUID.toString(),
                "last_msg_id" to msgId1,
            ),
        )
        val xml = Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
        val parsed = ServerDmHistoryClient.parseConversationList(xml, agentId)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.size)
        assertEquals(peerId, parsed.single().residentId)
        assertEquals(convId, parsed.single().conversationId)
        assertEquals(msgId2, parsed.single().lastMsgId)
    }

    @Test
    fun `parseConversationList rejects duplicate participants and mismatched conversation IDs`() {
        val convId = ServerDmHistoryClient.directConversationId(agentId, peerId)
        val duplicatePayload = listOf(
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to convId,
                "other_participant_id" to peerId.toString(),
                "last_msg_id" to msgId2,
            ),
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to convId,
                "other_participant_id" to peerId.toString(),
                "last_msg_id" to msgId1,
            ),
        )
        assertNull(
            ServerDmHistoryClient.parseConversationList(
                Llsd.toXml(duplicatePayload).toByteArray(Charsets.UTF_8),
                agentId,
            ),
        )

        val mismatchedPayload = listOf(
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to "wrong_conversation_id",
                "other_participant_id" to peerId.toString(),
                "last_msg_id" to msgId2,
            ),
        )
        assertNull(
            ServerDmHistoryClient.parseConversationList(
                Llsd.toXml(mismatchedPayload).toByteArray(Charsets.UTF_8),
                agentId,
            ),
        )
    }

    @Test
    fun `parseHistoryPage validates descending UUIDv1 order, cursor echo, and returns chronological rows`() {
        val convId = ServerDmHistoryClient.directConversationId(agentId, peerId)
        val headPayload = mapOf(
            "conversation_id" to convId,
            "limit" to 100,
            "messages" to listOf(
                mapOf(
                    "conversation_id" to convId,
                    "msg_id" to msgId3,
                    "from_id" to agentId.toString(),
                    "from_name" to "Me Resident",
                    "message" to "On my way!",
                    "dialog" to 0,
                    "created_at" to "2026-11-24T18:31:00Z",
                ),
                mapOf(
                    "conversation_id" to convId,
                    "msg_id" to msgId2,
                    "from_id" to peerId.toString(),
                    "from_name" to "Aria Vance",
                    "message" to "See you at the sandbox?",
                    "dialog" to 0,
                    "created_at" to "2026-11-24T18:30:00",
                ),
            ),
        )
        val page = ServerDmHistoryClient.parseHistoryPage(
            bytes = Llsd.toXml(headPayload).toByteArray(Charsets.UTF_8),
            agentId = agentId,
            residentId = peerId,
            requestedCursor = null,
        )
        assertNotNull(page)
        assertFalse(page!!.terminal)
        assertEquals(msgId2, page.nextCursor)
        assertEquals(listOf(msgId2, msgId3), page.messages.map { it.msgId })
        assertEquals(listOf("See you at the sandbox?", "On my way!"), page.messages.map { it.message })
        assertTrue(page.messages[0].timestampMs < page.messages[1].timestampMs)

        // Older page with before_msg_id cursor echoed and strictly older message.
        val olderPayload = mapOf(
            "conversation_id" to convId,
            "limit" to 100,
            "before_msg_id" to msgId2,
            "messages" to listOf(
                mapOf(
                    "conversation_id" to convId,
                    "msg_id" to msgId1,
                    "from_id" to peerId.toString(),
                    "from_name" to "Aria Vance",
                    "message" to "Hey there",
                    "dialog" to 0,
                    "created_at" to "2026-11-24T18:25:00.500Z",
                ),
            ),
        )
        val olderPage = ServerDmHistoryClient.parseHistoryPage(
            bytes = Llsd.toXml(olderPayload).toByteArray(Charsets.UTF_8),
            agentId = agentId,
            residentId = peerId,
            requestedCursor = msgId2,
        )
        assertNotNull(olderPage)
        assertEquals(listOf(msgId1), olderPage!!.messages.map { it.msgId })
        assertEquals(msgId1, olderPage.nextCursor)

        // Terminal empty page clears nextCursor.
        val emptyPayload = mapOf(
            "conversation_id" to convId,
            "limit" to 100,
            "before_msg_id" to msgId1,
            "messages" to emptyList<Any>(),
        )
        val terminalPage = ServerDmHistoryClient.parseHistoryPage(
            bytes = Llsd.toXml(emptyPayload).toByteArray(Charsets.UTF_8),
            agentId = agentId,
            residentId = peerId,
            requestedCursor = msgId1,
        )
        assertNotNull(terminalPage)
        assertTrue(terminalPage!!.terminal)
        assertNull(terminalPage.nextCursor)
        assertTrue(terminalPage.messages.isEmpty())
    }

    @Test
    fun `fetchConversationSummaries and fetchHistoryPage enforce EndpointPolicy, byte cap, and silent degradation`() = runBlocking {
        val publicPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
            if (host == "sim.agni.lindenlab.com") {
                listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            } else {
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
        }
        val recordedMaxBytes = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                recordedMaxBytes.set(maxResponseBytes)
                if (url.contains("error500")) return HttpResponse(500, ByteArray(0))
                if (url.contains("timeout")) throw IOException("Read timed out")
                if (url.contains("cancel")) throw CancellationException("Disconnected")
                return HttpResponse(200, Llsd.toXml(emptyList<Any>()).toByteArray(Charsets.UTF_8))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                recordedMaxBytes.set(maxResponseBytes)
                return HttpResponse(503, ByteArray(0))
            }
        }

        // Private loopback URL rejected by EndpointPolicy.PUBLIC_ONLY without calling HTTP.
        assertNull(
            ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "http://127.0.0.1:9000/cap/convs",
                agentId = agentId,
                endpointPolicy = publicPolicy,
            ),
        )
        assertEquals(0, recordedMaxBytes.get())

        // Valid URL passes Caps.MAX_CAPABILITY_RESPONSE_BYTES and succeeds.
        val ok = ServerDmHistoryClient.fetchConversationSummaries(
            http = http,
            conversationsUrl = "https://sim.agni.lindenlab.com/cap/convs",
            agentId = agentId,
            endpointPolicy = publicPolicy,
        )
        assertNotNull(ok)
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, recordedMaxBytes.get())

        // HTTP 500 and IOException degrade silently to null.
        assertNull(
            ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "https://sim.agni.lindenlab.com/cap/error500",
                agentId = agentId,
                endpointPolicy = publicPolicy,
            ),
        )
        assertNull(
            ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "https://sim.agni.lindenlab.com/cap/timeout",
                agentId = agentId,
                endpointPolicy = publicPolicy,
            ),
        )
        assertNull(
            ServerDmHistoryClient.fetchHistoryPage(
                http = http,
                historyUrl = "https://sim.agni.lindenlab.com/cap/history",
                agentId = agentId,
                residentId = peerId,
                endpointPolicy = publicPolicy,
            ),
        )

        // CancellationException must propagate for clean disconnect cancellation.
        var cancelled = false
        try {
            val _ = ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "https://sim.agni.lindenlab.com/cap/cancel",
                agentId = agentId,
                endpointPolicy = publicPolicy,
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue("CancellationException must propagate on disconnect", cancelled)
    }

    @Test
    fun `ChatHistoryDeduplicator deduplicates across timestamp skew and preserves genuine repeats 1-to-1`() {
        val imSession = Messages.imSessionId(agentId, peerId)
        val serverMsg = ChatEntry(
            id = -10L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "Meet at  the sandbox!",
            sessionId = imSession,
            outgoing = false,
            timestampMs = 1_700_000_000_000L,
            peerName = "Aria Vance",
            isHistorical = true,
            serverMessageId = msgId1,
        )
        val localSkewedDuplicate = ChatEntry(
            id = -20L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "  Meet at the sandbox! ",
            sessionId = imSession,
            outgoing = false,
            timestampMs = 1_700_000_045_000L, // 45s clock skew
            peerName = "Aria Vance",
            isHistorical = true,
        )
        val localGenuineSecond = ChatEntry(
            id = -21L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "Meet at the sandbox!",
            sessionId = imSession,
            outgoing = false,
            timestampMs = 1_700_000_050_000L, // Second distinct occurrence within window
            peerName = "Aria Vance",
            isHistorical = true,
        )
        val merged = ChatHistoryDeduplicator.mergeImSources(
            primary = listOf(serverMsg),
            secondary = listOf(localSkewedDuplicate, localGenuineSecond),
        )
        assertEquals(2, merged.size)
        assertEquals(msgId1, merged[0].serverMessageId)
        assertEquals(-21L, merged[1].id)

        // Live ReadOfflineMsgs entry matching serverMsg suppresses the historical duplicate.
        val offlineLive = ChatEntry(
            id = 1L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "Meet at the sandbox!",
            sessionId = imSession,
            outgoing = false,
            timestampMs = 1_700_000_002_000L,
            peerName = "Aria Vance",
            isHistorical = false,
        )
        val afterLive = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
            historical = merged,
            live = listOf(offlineLive),
        )
        assertEquals(1, afterLive.size)
        assertEquals(-21L, afterLive.single().id)
    }

    @Test
    fun `ViewerSession hydrateChatHistory deduplicates against live IMs and clearHistoricalChat wipes server DMs`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http = noHttp, scope = scope)
            val imSession = Messages.imSessionId(agentId, secondPeerId)

            val hist1 = ChatEntry(
                id = -100L,
                kind = ChatKind.IM,
                fromId = secondPeerId,
                fromName = "Kaelen Frost",
                text = "Sent from desktop",
                sessionId = imSession,
                outgoing = false,
                timestampMs = 1_700_000_100_000L,
                peerName = "Kaelen Frost",
                isHistorical = true,
                serverMessageId = msgId1,
            )
            session.hydrateChatHistory(listOf(hist1))
            assertEquals(1, session.chat.value.size)
            assertEquals(0, session.chatUnreadState.value.totalCount)

            // clearHistoricalChat strips hydrated server entries cleanly.
            session.clearHistoricalChat()
            assertTrue(session.chat.value.isEmpty())
            assertTrue(session.serverDmHistory.value.isEmpty())
            assertTrue(session.serverDmHasMore.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun serverDmMsg(
        peer: UUID,
        msgId: String,
        fromId: UUID,
        fromName: String,
        text: String,
        timestampMs: Long,
    ): ServerDmMessage {
        val convId = ServerDmHistoryClient.directConversationId(agentId, peer)
        return ServerDmMessage(
            conversationId = convId,
            msgId = msgId,
            fromId = fromId,
            fromName = fromName,
            message = text,
            dialog = 0,
            createdAtIso = "2026-11-24T18:30:00Z",
            timestampMs = timestampMs,
            key = ServerDmHistoryClient.parseTimeUuid(msgId)!!,
        )
    }

    @Test
    fun `applyServerDmHistoryPage scopes merge to affected imSession, handles scrollback, and skips empty terminal pages`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http = noHttp, scope = scope)
            val peerASession = Messages.imSessionId(agentId, peerId)
            val peerBSession = Messages.imSessionId(agentId, secondPeerId)

            val localChat = ChatEntry(
                id = -1L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "Bystander",
                text = "Local greeting",
                timestampMs = 1_000_000L,
                isHistorical = true,
            )
            val peerBLocalIm = ChatEntry(
                id = -2L,
                kind = ChatKind.IM,
                fromId = secondPeerId,
                fromName = "Kaelen Frost",
                text = "Unrelated peer IM",
                sessionId = peerBSession,
                outgoing = false,
                timestampMs = 2_000_000L,
                peerName = "Kaelen Frost",
                isHistorical = true,
            )
            val peerALocalOverlap = ChatEntry(
                id = -3L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Aria Vance",
                text = "See you at the sandbox?",
                sessionId = peerASession,
                outgoing = false,
                timestampMs = 3_010_000L, // 10s skew against server msgId2
                peerName = "Aria Vance",
                isHistorical = true,
            )
            session.hydrateChatHistory(listOf(localChat, peerBLocalIm, peerALocalOverlap))

            val chatEmissions = AtomicInteger(0)
            val collector = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                var first = true
                session.chat.collect {
                    if (first) first = false else chatEmissions.incrementAndGet()
                }
            }
            try {
                // Page 1 (head) for peer A: msgId2 overlaps local IM, msgId3 is desktop-only.
                val convA = ServerDmHistoryClient.directConversationId(agentId, peerId)
                session.applyServerDmHistoryPage(
                    me = agentId,
                    page = ServerDmHistoryPage(
                        conversationId = convA,
                        residentId = peerId,
                        messages = listOf(
                            serverDmMsg(peerId, msgId2, peerId, "Aria Vance", "See you at the sandbox?", 3_000_000L),
                            serverDmMsg(peerId, msgId3, agentId, "Me", "On my way!", 4_000_000L),
                        ),
                        nextCursor = msgId2,
                        terminal = false,
                    ),
                )
                assertEquals(1, chatEmissions.get())
                val afterPage1 = session.chat.value
                assertEquals(4, afterPage1.size)
                assertSame("Local chat entry must stay untouched", localChat, afterPage1[0])
                assertSame("Unrelated peer B entry must stay untouched", peerBLocalIm, afterPage1[1])
                assertEquals(msgId2, afterPage1[2].serverMessageId)
                assertEquals(msgId3, afterPage1[3].serverMessageId)

                // Page 2 (scrollback) for peer A: older msgId1 merges chronologically before peerBLocalIm.
                session.applyServerDmHistoryPage(
                    me = agentId,
                    page = ServerDmHistoryPage(
                        conversationId = convA,
                        residentId = peerId,
                        messages = listOf(
                            serverDmMsg(peerId, msgId1, peerId, "Aria Vance", "Earlier scrollback msg", 1_500_000L),
                        ),
                        nextCursor = msgId1,
                        terminal = false,
                    ),
                )
                assertEquals(2, chatEmissions.get())
                val afterPage2 = session.chat.value
                assertEquals(
                    listOf("Local greeting", "Earlier scrollback msg", "Unrelated peer IM", "See you at the sandbox?", "On my way!"),
                    afterPage2.map { it.text },
                )
                assertSame(localChat, afterPage2[0])
                assertSame(peerBLocalIm, afterPage2[2])

                // Terminal empty page must NOT emit a redundant _chat update.
                session.applyServerDmHistoryPage(
                    me = agentId,
                    page = ServerDmHistoryPage(
                        conversationId = convA,
                        residentId = peerId,
                        messages = emptyList(),
                        nextCursor = null,
                        terminal = true,
                    ),
                )
                assertEquals(2, chatEmissions.get())
                assertEquals(false, session.serverDmHasMore.value[peerId])
            } finally {
                collector.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `hydrateChatHistory atomically preserves concurrently arrived server DMs regardless of arrival order`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val peerASession = Messages.imSessionId(agentId, peerId)
            val peerBSession = Messages.imSessionId(agentId, secondPeerId)
            val convA = ServerDmHistoryClient.directConversationId(agentId, peerId)

            val localEntries = listOf(
                ChatEntry(
                    id = -10L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Bystander",
                    text = "Local chat line",
                    timestampMs = 1_000_000L,
                    isHistorical = true,
                ),
                ChatEntry(
                    id = -11L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Aria Vance",
                    text = "Local-only older IM",
                    sessionId = peerASession,
                    outgoing = false,
                    timestampMs = 1_500_000L,
                    peerName = "Aria Vance",
                    isHistorical = true,
                ),
                ChatEntry(
                    id = -12L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Aria Vance",
                    text = "Overlapping IM",
                    sessionId = peerASession,
                    outgoing = false,
                    timestampMs = 2_015_000L, // 15s skew against server msgId1
                    peerName = "Aria Vance",
                    isHistorical = true,
                ),
                ChatEntry(
                    id = -13L,
                    kind = ChatKind.IM,
                    fromId = secondPeerId,
                    fromName = "Kaelen Frost",
                    text = "Other peer local IM",
                    sessionId = peerBSession,
                    outgoing = false,
                    timestampMs = 2_500_000L,
                    peerName = "Kaelen Frost",
                    isHistorical = true,
                ),
            )
            val serverPage = ServerDmHistoryPage(
                conversationId = convA,
                residentId = peerId,
                messages = listOf(
                    serverDmMsg(peerId, msgId1, peerId, "Aria Vance", "Overlapping IM", 2_000_000L),
                    serverDmMsg(peerId, msgId2, agentId, "Me", "Desktop-only reply", 3_000_000L),
                ),
                nextCursor = null,
                terminal = true,
            )

            // Order 1: Server DM page arrives FIRST, then hydrateChatHistory completes concurrently.
            val serverFirst = createTestViewerSession(http = noHttp, scope = scope)
            serverFirst.applyServerDmHistoryPage(agentId, serverPage)
            serverFirst.hydrateChatHistory(localEntries)

            // Order 2: hydrateChatHistory completes FIRST, then server DM page arrives.
            val localFirst = createTestViewerSession(http = noHttp, scope = scope)
            localFirst.hydrateChatHistory(localEntries)
            localFirst.applyServerDmHistoryPage(agentId, serverPage)

            assertEquals(
                listOf("Local chat line", "Local-only older IM", "Overlapping IM", "Other peer local IM", "Desktop-only reply"),
                serverFirst.chat.value.map { it.text },
            )
            assertEquals(
                localFirst.chat.value.map { Triple(it.kind, it.text, it.serverMessageId) },
                serverFirst.chat.value.map { Triple(it.kind, it.text, it.serverMessageId) },
            )
            // Overlapping IM kept the authoritative server entry (serverMessageId == msgId1).
            val overlapEntry = serverFirst.chat.value.first { it.text == "Overlapping IM" }
            assertEquals(msgId1, overlapEntry.serverMessageId)

            // Toggling server DM sync off strips server entries while keeping local entries, and
            // re-hydrating local logs restores the local copy of "Overlapping IM".
            serverFirst.setServerDmSyncEnabled(false)
            assertFalse(serverFirst.chat.value.any { it.serverMessageId != null })
            assertEquals(
                listOf("Local chat line", "Local-only older IM", "Other peer local IM"),
                serverFirst.chat.value.map { it.text },
            )
            serverFirst.hydrateChatHistory(localEntries)
            assertEquals(
                listOf("Local chat line", "Local-only older IM", "Overlapping IM", "Other peer local IM"),
                serverFirst.chat.value.map { it.text },
            )
            assertNull(serverFirst.chat.value.first { it.text == "Overlapping IM" }.serverMessageId)
        } finally {
            scope.cancel()
        }
    }
}
