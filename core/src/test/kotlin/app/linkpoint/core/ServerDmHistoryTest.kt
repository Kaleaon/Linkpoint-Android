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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun `ChatHistoryDeduplicator normalizeText matches legacy whitespace and newline collapsing`() {
        val legacyRegex = Regex("\\s+")
        fun legacyNormalize(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').trim().replace(legacyRegex, " ")

        val samples = listOf(
            "",
            "   ",
            "\r\n\t  \r ",
            "hello",
            "hello world",
            "  hello world  ",
            "hello  world",
            "hello   world   again",
            "line1\r\nline2\rline3\nline4",
            "  \tMeet\r\nat  \t the\nsandbox! \r\n",
            "a\tb\nc\rd\r\ne",
            "already normalized text 123",
        )
        for (sample in samples) {
            assertEquals("Mismatch for sample: ${sample.replace("\r", "\\r").replace("\n", "\\n")}", legacyNormalize(sample), ChatHistoryDeduplicator.normalizeText(sample))
        }
    }

    @Test
    fun `ChatHistoryDeduplicator matches brute-force reference semantics across randomized inputs`() {
        fun referenceMerge(
            primary: List<ChatEntry>,
            secondary: List<ChatEntry>,
            windowMs: Long,
        ): List<ChatEntry> {
            if (primary.isEmpty()) return secondary.sortedBy { it.timestampMs }
            if (secondary.isEmpty()) return primary.sortedBy { it.timestampMs }
            val merged = ArrayList<ChatEntry>(primary.size + secondary.size)
            val primaryIms = ArrayList<ChatEntry>()
            for (entry in primary) {
                merged.add(entry)
                if (entry.kind == ChatKind.IM) primaryIms.add(entry)
            }
            val consumed = BooleanArray(primaryIms.size)
            val matched = BooleanArray(secondary.size)
            for (sIdx in secondary.indices) {
                val sec = secondary[sIdx]
                val secId = sec.serverMessageId?.takeIf { it.isNotBlank() } ?: continue
                if (sec.kind != ChatKind.IM) continue
                val matchIdx = primaryIms.indices.firstOrNull { pIdx ->
                    !consumed[pIdx] && primaryIms[pIdx].serverMessageId == secId
                }
                if (matchIdx != null) {
                    consumed[matchIdx] = true
                    matched[sIdx] = true
                }
            }
            for (sIdx in secondary.indices) {
                if (matched[sIdx]) continue
                val sec = secondary[sIdx]
                if (sec.kind != ChatKind.IM) {
                    merged.add(sec)
                    continue
                }
                var bestIdx = -1
                var bestDelta = Long.MAX_VALUE
                for (pIdx in primaryIms.indices) {
                    if (consumed[pIdx]) continue
                    val pri = primaryIms[pIdx]
                    if (ChatHistoryDeduplicator.isDuplicateIm(pri, sec, windowMs)) {
                        val delta = kotlin.math.abs(pri.timestampMs - sec.timestampMs)
                        if (delta < bestDelta) {
                            bestDelta = delta
                            bestIdx = pIdx
                        }
                    }
                }
                if (bestIdx >= 0) {
                    consumed[bestIdx] = true
                    matched[sIdx] = true
                } else {
                    merged.add(sec)
                }
            }
            merged.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
            return merged
        }

        val rng = java.util.Random(42L)
        val sessions = listOf(
            Messages.imSessionId(agentId, peerId),
            Messages.imSessionId(agentId, secondPeerId),
            null,
        )
        val texts = listOf("ok", "  ok ", "ok\r\n", "hello  world", "hello\tworld", "unique")
        val msgIds = listOf(null, "", "   ", msgId1, msgId2, msgId3, "srv-shared-1", "srv-shared-2")
        val kinds = listOf(ChatKind.IM, ChatKind.IM, ChatKind.IM, ChatKind.LOCAL, ChatKind.SYSTEM)
        val baseTs = 1_700_000_000_000L

        fun randomEntries(count: Int, idOffset: Long): List<ChatEntry> = List(count) { idx ->
            ChatEntry(
                id = idOffset - idx.toLong(),
                kind = kinds[rng.nextInt(kinds.size)],
                fromId = peerId,
                fromName = "Peer",
                text = texts[rng.nextInt(texts.size)],
                sessionId = sessions[rng.nextInt(sessions.size)],
                outgoing = rng.nextBoolean(),
                timestampMs = baseTs + (rng.nextInt(25) - 12) * 10_000L,
                isHistorical = true,
                serverMessageId = msgIds[rng.nextInt(msgIds.size)],
            )
        }

        for (windowMs in listOf(-1L, 0L, 10_000L, ChatHistoryDeduplicator.DEFAULT_TIMESTAMP_WINDOW_MS)) {
            repeat(15) { trial ->
                val primary = randomEntries(35, -1_000L * (trial + 1))
                val secondary = randomEntries(30, -50_000L * (trial + 1))
                val expected = referenceMerge(primary, secondary, windowMs)
                val actual = ChatHistoryDeduplicator.mergeImSources(primary, secondary, windowMs)
                assertEquals("mergeImSources mismatch on window=$windowMs trial=$trial", expected, actual)
            }
        }
    }

    @Test
    fun `ChatHistoryDeduplicator preserves edge-case semantics for ties, distinct serverMessageIds, repeats, and non-IMs`() {
        val imSession = Messages.imSessionId(agentId, peerId)
        val baseTs = 1_700_000_000_000L

        // Timestamp window boundary in isDuplicateIm
        val baseIm = ChatEntry(
            id = -1L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "Boundary check",
            sessionId = imSession,
            outgoing = false,
            timestampMs = baseTs,
            isHistorical = true,
        )
        assertTrue(
            ChatHistoryDeduplicator.isDuplicateIm(
                baseIm,
                baseIm.copy(id = -2L, timestampMs = baseTs + ChatHistoryDeduplicator.DEFAULT_TIMESTAMP_WINDOW_MS),
            ),
        )
        assertFalse(
            ChatHistoryDeduplicator.isDuplicateIm(
                baseIm,
                baseIm.copy(id = -3L, timestampMs = baseTs + ChatHistoryDeduplicator.DEFAULT_TIMESTAMP_WINDOW_MS + 1L),
            ),
        )

        // Distinct non-blank serverMessageIds never match heuristically even with identical text and timestamp.
        val serverA = baseIm.copy(id = -10L, text = "ok", timestampMs = baseTs, serverMessageId = msgId1)
        val serverB = baseIm.copy(id = -11L, text = "ok", timestampMs = baseTs, serverMessageId = msgId2)
        assertFalse(ChatHistoryDeduplicator.isDuplicateIm(serverA, serverB))

        val distinctIdMerged = ChatHistoryDeduplicator.mergeImSources(
            primary = listOf(serverA),
            secondary = listOf(serverB),
        )
        assertEquals(listOf(-11L, -10L), distinctIdMerged.map { it.id })

        val distinctIdFiltered = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
            historical = listOf(serverA),
            live = listOf(serverB.copy(isHistorical = false)),
        )
        assertEquals(listOf(-10L), distinctIdFiltered.map { it.id })

        // Exact serverMessageId match takes precedence over a closer-timestamp heuristic candidate.
        val priExactId = baseIm.copy(
            id = -20L,
            text = "edited text",
            timestampMs = baseTs + 500_000L, // outside heuristic window
            serverMessageId = msgId3,
        )
        val priHeuristic = baseIm.copy(
            id = -21L,
            text = "hello",
            timestampMs = baseTs,
            serverMessageId = null,
        )
        val secExactId = baseIm.copy(
            id = -22L,
            text = "hello",
            timestampMs = baseTs,
            serverMessageId = msgId3,
        )
        val secHeuristic = baseIm.copy(
            id = -23L,
            text = "hello",
            timestampMs = baseTs + 1_000L,
            serverMessageId = null,
        )
        val precedenceMerged = ChatHistoryDeduplicator.mergeImSources(
            primary = listOf(priExactId, priHeuristic),
            secondary = listOf(secExactId, secHeuristic),
        )
        // secExactId consumes priExactId by serverMessageId, leaving priHeuristic to consume secHeuristic.
        assertEquals(listOf(-21L, -20L), precedenceMerged.map { it.id })

        // Clock-skew tie-breaking: equidistant primary entries break ties by lowest original primary index.
        val tieEarlier = baseIm.copy(id = -30L, text = "tie", timestampMs = baseTs - 10_000L)
        val tieLater = baseIm.copy(id = -31L, text = "tie", timestampMs = baseTs + 10_000L)
        val secMiddle = baseIm.copy(id = -32L, text = "tie", timestampMs = baseTs)
        val secCloserToEarlier = baseIm.copy(id = -33L, text = "tie", timestampMs = baseTs - 12_000L)
        val tieMerged = ChatHistoryDeduplicator.mergeImSources(
            primary = listOf(tieLater, tieEarlier), // tieLater is index 0, tieEarlier is index 1
            secondary = listOf(secMiddle, secCloserToEarlier),
        )
        // secMiddle ties between tieLater (idx 0) and tieEarlier (idx 1) -> consumes tieLater (idx 0);
        // secCloserToEarlier then consumes tieEarlier (idx 1).
        assertEquals(listOf(-30L, -31L), tieMerged.map { it.id })

        // Repeated identical text: 2 in primary, 3 in secondary -> 1-to-1 consumption leaves 3 total.
        val repPri = listOf(
            baseIm.copy(id = -40L, text = "ok", timestampMs = baseTs),
            baseIm.copy(id = -41L, text = "ok", timestampMs = baseTs + 5_000L),
        )
        val repSec = listOf(
            baseIm.copy(id = -42L, text = "  ok ", timestampMs = baseTs + 1_000L),
            baseIm.copy(id = -43L, text = "ok\r\n", timestampMs = baseTs + 6_000L),
            baseIm.copy(id = -44L, text = "ok", timestampMs = baseTs + 7_000L),
        )
        val repMerged = ChatHistoryDeduplicator.mergeImSources(primary = repPri, secondary = repSec)
        assertEquals(listOf(-40L, -41L, -44L), repMerged.map { it.id })

        // Non-IM entries pass through untouched in both mergeImSources and filterHistoricalDuplicatesAgainstLive.
        val localChatPri = ChatEntry(
            id = -50L,
            kind = ChatKind.LOCAL,
            fromId = peerId,
            fromName = "Aria Vance",
            text = "Local line",
            timestampMs = baseTs,
            isHistorical = true,
        )
        val localChatSec = localChatPri.copy(id = -51L)
        val systemSec = ChatEntry(
            id = -52L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Notice",
            timestampMs = baseTs + 1_000L,
            isHistorical = true,
        )
        val nonImMerged = ChatHistoryDeduplicator.mergeImSources(
            primary = listOf(localChatPri, baseIm),
            secondary = listOf(localChatSec, systemSec),
        )
        assertEquals(listOf(-51L, -50L, -1L, -52L), nonImMerged.map { it.id })

        val nonImFiltered = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
            historical = listOf(localChatPri, baseIm, systemSec),
            live = listOf(localChatPri.copy(isHistorical = false), baseIm.copy(id = 100L, isHistorical = false)),
        )
        assertEquals(listOf(-50L, -52L), nonImFiltered.map { it.id })
    }

    @Test
    fun `ChatHistoryDeduplicator handles 2000-by-1000 merge and live filtering within tight latency budget`() {
        val threadCount = 20
        val sessions = List(threadCount) { idx ->
            val peer = UUID(0L, (idx + 100).toLong())
            peer to Messages.imSessionId(agentId, peer)
        }
        val baseTs = 1_700_000_000_000L

        val primary = ArrayList<ChatEntry>(2_000)
        for (i in 0 until 2_000) {
            val (peer, sessionId) = sessions[i % threadCount]
            // Mix unique messages with dense repeated "ok" messages to exercise bucket lookup & skip pointers.
            val text = if (i % 10 == 0) "ok" else "Server message #$i\r\nwith  spacing"
            primary.add(
                ChatEntry(
                    id = -(i + 1).toLong(),
                    kind = ChatKind.IM,
                    fromId = if (i % 2 == 0) peer else agentId,
                    fromName = "Peer ${i % threadCount}",
                    text = text,
                    sessionId = sessionId,
                    outgoing = i % 2 == 1,
                    timestampMs = baseTs + i * 1_000L,
                    isHistorical = true,
                    serverMessageId = "srv-msg-$i",
                ),
            )
        }

        val secondary = ArrayList<ChatEntry>(1_000)
        for (i in 0 until 1_000) {
            val (peer, sessionId) = sessions[i % threadCount]
            val isDuplicate = i < 700
            val text = when {
                !isDuplicate -> "Local-only message #$i"
                i % 10 == 0 -> "  ok  "
                else -> "Server message #$i with spacing"
            }
            secondary.add(
                ChatEntry(
                    id = -(10_000 + i).toLong(),
                    kind = ChatKind.IM,
                    fromId = if (i % 2 == 0) peer else agentId,
                    fromName = "Peer ${i % threadCount}",
                    text = text,
                    sessionId = sessionId,
                    outgoing = i % 2 == 1,
                    timestampMs = baseTs + i * 1_000L + 2_500L, // 2.5s skew
                    isHistorical = true,
                    serverMessageId = if (isDuplicate && i % 3 == 0) "srv-msg-$i" else null,
                ),
            )
        }

        val live = ArrayList<ChatEntry>(500)
        for (i in 1_500 until 2_000) {
            val (peer, sessionId) = sessions[i % threadCount]
            val text = if (i % 10 == 0) "ok" else "Server message #$i with spacing"
            live.add(
                ChatEntry(
                    id = (i + 1).toLong(),
                    kind = ChatKind.IM,
                    fromId = if (i % 2 == 0) peer else agentId,
                    fromName = "Peer ${i % threadCount}",
                    text = text,
                    sessionId = sessionId,
                    outgoing = i % 2 == 1,
                    timestampMs = baseTs + i * 1_000L + 1_000L,
                    isHistorical = false,
                ),
            )
        }

        // Warm up JIT before timing.
        val warmupMerged = ChatHistoryDeduplicator.mergeImSources(primary, secondary)
        val warmupFiltered = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(warmupMerged, live)
        assertEquals(2_300, warmupMerged.size)
        assertEquals(1_800, warmupFiltered.size)

        val startNanos = System.nanoTime()
        val merged = ChatHistoryDeduplicator.mergeImSources(primary, secondary)
        val filtered = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(merged, live)
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertEquals(2_300, merged.size)
        assertEquals(1_800, filtered.size)
        assertTrue(
            "Expected indexed 2,000x1,000 merge + live filter to complete within 500ms, took ${elapsedMs}ms",
            elapsedMs < 500L,
        )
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
}
