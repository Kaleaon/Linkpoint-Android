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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.Collections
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

    private fun testPeerId(index: Int): UUID = UUID.fromString("44444444-4444-4444-8444-%012x".format(index + 1))

    private fun testTimeUuid(index: Int): String = "%08x-0000-11f1-8000-%012x".format(index + 1, index + 1)

    private fun conversationsXml(me: UUID, peers: List<UUID>): ByteArray {
        val payload = peers.mapIndexed { idx, peer ->
            mapOf(
                "conversation_type" to "direct",
                "conversation_id" to ServerDmHistoryClient.directConversationId(me, peer),
                "other_participant_id" to peer.toString(),
                "last_msg_id" to testTimeUuid(idx),
            )
        }
        return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
    }

    private fun historyPageXml(me: UUID, peer: UUID, idx: Int): ByteArray {
        val convId = ServerDmHistoryClient.directConversationId(me, peer)
        val payload = mapOf(
            "conversation_id" to convId,
            "limit" to ServerDmHistoryClient.DEFAULT_PAGE_LIMIT,
            "messages" to listOf(
                mapOf(
                    "conversation_id" to convId,
                    "msg_id" to testTimeUuid(idx),
                    "from_id" to peer.toString(),
                    "from_name" to "Peer $idx",
                    "message" to "Hello from peer $idx",
                    "dialog" to 0,
                    "created_at" to "2026-11-24T18:%02d:00Z".format(idx % 60),
                ),
            ),
        )
        return Llsd.toXml(payload).toByteArray(Charsets.UTF_8)
    }

    private fun extractRequestedConversationId(body: ByteArray): String {
        val parsed = Llsd.parseXml(body) as Map<*, *>
        return parsed["conversation_id"] as String
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `fetchInitialServerDmHistory bounds concurrency, runs in parallel waves, and emits once`() = runTest {
        val threadCount = ViewerSession.MAX_INITIAL_SERVER_DM_THREADS
        val peers = (0 until threadCount).map { testPeerId(it) }
        val peerByConvId = peers.withIndex().associate { (idx, peer) ->
            ServerDmHistoryClient.directConversationId(agentId, peer) to (idx to peer)
        }
        val convUrl = "https://sim.agni.lindenlab.com/cap/convs"
        val histUrl = "https://sim.agni.lindenlab.com/cap/history"
        val perRequestDelayMs = 100L

        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val postCalls = AtomicInteger(0)

        val mockHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, conversationsXml(agentId, peers))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = postCalls.incrementAndGet()
                val active = inFlight.incrementAndGet()
                val _ = maxInFlight.accumulateAndGet(active, ::maxOf)
                try {
                    delay(perRequestDelayMs)
                    val convId = extractRequestedConversationId(body)
                    val (idx, peer) = peerByConvId.getValue(convId)
                    return HttpResponse(200, historyPageXml(agentId, peer, idx))
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }
        }

        val session = createTestViewerSession(http = mockHttp, scope = backgroundScope)
        session.configureConnectedForServerDmTest(agentId = agentId)

        val historyEmissions = AtomicInteger(0)
        val hasMoreEmissions = AtomicInteger(0)
        val chatEmissions = AtomicInteger(0)
        val collectorDispatcher = UnconfinedTestDispatcher(testScheduler)
        val historyCollector = backgroundScope.launch(collectorDispatcher) {
            session.serverDmHistory.drop(1).collect { val _ = historyEmissions.incrementAndGet() }
        }
        val hasMoreCollector = backgroundScope.launch(collectorDispatcher) {
            session.serverDmHasMore.drop(1).collect { val _ = hasMoreEmissions.incrementAndGet() }
        }
        val chatCollector = backgroundScope.launch(collectorDispatcher) {
            session.chat.drop(1).collect { val _ = chatEmissions.incrementAndGet() }
        }

        val startVirtualMs = currentTime
        session.fetchInitialServerDmHistory(
            conversationsUrl = convUrl,
            historyUrl = histUrl,
            me = agentId,
        )
        val elapsedVirtualMs = currentTime - startVirtualMs

        historyCollector.cancel()
        hasMoreCollector.cancel()
        chatCollector.cancel()

        assertEquals(threadCount, postCalls.get())
        assertEquals(
            "Peak concurrent fetchHistoryPage calls must equal SERVER_DM_FETCH_CONCURRENCY",
            ViewerSession.SERVER_DM_FETCH_CONCURRENCY,
            maxInFlight.get(),
        )
        val expectedWaves = (threadCount + ViewerSession.SERVER_DM_FETCH_CONCURRENCY - 1) / ViewerSession.SERVER_DM_FETCH_CONCURRENCY
        assertEquals(
            "20 threads must complete in ceil(20 / SERVER_DM_FETCH_CONCURRENCY) wave times",
            expectedWaves * perRequestDelayMs,
            elapsedVirtualMs,
        )
        assertEquals("_serverDmHistory must emit once for the entire initial batch", 1, historyEmissions.get())
        assertEquals("_serverDmHasMore must emit once for the entire initial batch", 1, hasMoreEmissions.get())
        assertEquals("_chat must emit once for the entire initial batch", 1, chatEmissions.get())
        assertEquals(peers.toSet(), session.serverDmHistory.value.keys)
        assertEquals(threadCount, session.chat.value.size)
    }

    @Test
    fun `fetchInitialServerDmHistory filters muted residents upfront before launching HTTP requests`() = runTest {
        val peers = (0 until 6).map { testPeerId(it) }
        val mutedPeers = setOf(peers[1], peers[4])
        val unmutedPeers = peers.filterNot { it in mutedPeers }
        val peerByConvId = peers.withIndex().associate { (idx, peer) ->
            ServerDmHistoryClient.directConversationId(agentId, peer) to (idx to peer)
        }
        val requestedConvIds = Collections.synchronizedList(mutableListOf<String>())

        val mockHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, conversationsXml(agentId, peers))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val convId = extractRequestedConversationId(body)
                val _ = requestedConvIds.add(convId)
                val (idx, peer) = peerByConvId.getValue(convId)
                return HttpResponse(200, historyPageXml(agentId, peer, idx))
            }
        }

        val session = createTestViewerSession(http = mockHttp, scope = backgroundScope)
        session.configureConnectedForServerDmTest(agentId = agentId, mutedIds = mutedPeers)

        session.fetchInitialServerDmHistory(
            conversationsUrl = "https://sim.agni.lindenlab.com/cap/convs",
            historyUrl = "https://sim.agni.lindenlab.com/cap/history",
            me = agentId,
        )

        val mutedConvIds = mutedPeers.map { ServerDmHistoryClient.directConversationId(agentId, it) }.toSet()
        assertTrue("Muted residents must never trigger fetchHistoryPage requests", requestedConvIds.none { it in mutedConvIds })
        assertEquals(unmutedPeers.size, requestedConvIds.size)
        assertEquals(unmutedPeers.toSet(), session.serverDmHistory.value.keys)
        assertEquals(unmutedPeers.size, session.chat.value.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `fetchInitialServerDmHistory isolates per-thread failures without aborting sibling fetches`() = runTest {
        val peers = (0 until 10).map { testPeerId(it) }
        val peerByConvId = peers.withIndex().associate { (idx, peer) ->
            ServerDmHistoryClient.directConversationId(agentId, peer) to (idx to peer)
        }
        val failingIndices = setOf(1, 3, 5, 7)

        val mockHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, conversationsXml(agentId, peers))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val convId = extractRequestedConversationId(body)
                val (idx, peer) = peerByConvId.getValue(convId)
                return when (idx) {
                    1 -> HttpResponse(500, ByteArray(0))
                    3 -> throw IOException("Read timed out")
                    5 -> HttpResponse(200, "<not-valid-llsd".toByteArray(Charsets.UTF_8))
                    7 -> throw IllegalStateException("Unexpected error")
                    else -> HttpResponse(200, historyPageXml(agentId, peer, idx))
                }
            }
        }

        val session = createTestViewerSession(http = mockHttp, scope = backgroundScope)
        session.configureConnectedForServerDmTest(agentId = agentId)

        val historyEmissions = AtomicInteger(0)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.serverDmHistory.drop(1).collect { val _ = historyEmissions.incrementAndGet() }
        }

        session.fetchInitialServerDmHistory(
            conversationsUrl = "https://sim.agni.lindenlab.com/cap/convs",
            historyUrl = "https://sim.agni.lindenlab.com/cap/history",
            me = agentId,
        )
        collector.cancel()

        val expectedHealthyPeers = peers.filterIndexed { idx, _ -> idx !in failingIndices }.toSet()
        assertEquals(1, historyEmissions.get())
        assertEquals(expectedHealthyPeers, session.serverDmHistory.value.keys)
        assertEquals(expectedHealthyPeers.size, session.chat.value.size)
    }

    @Test
    fun `disabling sync or disconnecting mid-sync cancels in-flight fetches and leaves history empty`() = runBlocking {
        suspend fun verifyMidSyncCancellation(triggerCancel: suspend (ViewerSession) -> Unit) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val peers = (0 until ViewerSession.MAX_INITIAL_SERVER_DM_THREADS).map { testPeerId(it) }
                val inFlight = AtomicInteger(0)
                val cancelled = AtomicInteger(0)
                val firstWaveActive = CompletableDeferred<Unit>()
                val holdGate = CompletableDeferred<Unit>()
                val allExited = CompletableDeferred<Unit>()

                val mockHttp = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = HttpResponse(200, conversationsXml(agentId, peers))

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        val active = inFlight.incrementAndGet()
                        if (active >= ViewerSession.SERVER_DM_FETCH_CONCURRENCY) {
                            val _ = firstWaveActive.complete(Unit)
                        }
                        try {
                            holdGate.await()
                            return HttpResponse(200, ByteArray(0))
                        } catch (e: CancellationException) {
                            val _ = cancelled.incrementAndGet()
                            throw e
                        } finally {
                            if (inFlight.decrementAndGet() == 0 && firstWaveActive.isCompleted) {
                                val _ = allExited.complete(Unit)
                            }
                        }
                    }
                }

                val session = createTestViewerSession(http = mockHttp, scope = scope)
                session.configureConnectedForServerDmTest(agentId = agentId)
                session.launchServerDmHistoryHydration(
                    mapOf(
                        Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS to "https://sim.agni.lindenlab.com/cap/convs",
                        Caps.CAP_PERSISTENT_CHAT_HISTORY to "https://sim.agni.lindenlab.com/cap/history",
                    ),
                )

                withTimeout(2_000L) { firstWaveActive.await() }
                triggerCancel(session)
                withTimeout(2_000L) { allExited.await() }

                assertTrue(
                    "All in-flight wave fetches must be cancelled, got ${cancelled.get()}",
                    cancelled.get() >= ViewerSession.SERVER_DM_FETCH_CONCURRENCY,
                )
                assertTrue("serverDmHistory must remain empty after mid-sync cancel", session.serverDmHistory.value.isEmpty())
                assertTrue("chat must remain empty after mid-sync cancel", session.chat.value.isEmpty())
            } finally {
                scope.cancel()
            }
        }

        verifyMidSyncCancellation { session -> session.setServerDmSyncEnabled(false) }
        verifyMidSyncCancellation { session -> session.logout() }
    }
}
