package app.linkpoint.core

import app.linkpoint.core.chat.TypingPeerTracker
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class LocalTypingIndicatorsTest {

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun chatFromSimulatorPacket(
        fromName: String,
        sourceId: UUID,
        ownerId: UUID = sourceId,
        sourceType: Int = 1,
        chatType: Int,
        audible: Int = 1,
        message: String = "",
    ): Received {
        val w = WireWriter()
        w.str1(fromName)
        w.uuid(sourceId)
        w.uuid(ownerId)
        w.u8(sourceType)
        w.u8(chatType)
        w.u8(audible)
        w.vec3(128f, 128f, 25f)
        w.str2(message)
        return Received(Msg.ChatFromSimulator, w.toByteArray())
    }

    private fun setSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun applyMuteEntriesForTest(session: ViewerSession, entries: List<MuteEntry>) {
        val method = ViewerSession::class.java.getDeclaredMethod(
            "applyMuteEntries",
            List::class.java,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        method.invoke(session, entries, false)
    }

    @Test
    fun blankStartAndStopTypingPacketsUpdateLocalTypingPeersWithoutAddingChatOrBubbles() = runTest {
        val selfId = UUID.randomUUID()
        val ariaId = UUID.randomUUID()
        val kaiId = UUID.randomUUID()
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope, clock = { testScheduler.currentTime })
        setSelfId(session, selfId)

        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Aria Vance",
                sourceId = ariaId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(mapOf(ariaId to "Aria Vance"), session.localTypingPeers.value)
        assertTrue("START_TYPING must not add a chat entry", session.chat.value.isEmpty())
        assertTrue(
            "START_TYPING must not add an overhead chat bubble",
            session.activeOverheadChatUtterances(nowMs = testScheduler.currentTime).isEmpty(),
        )

        // Self typing packets must be ignored.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Self Resident",
                sourceId = selfId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertFalse("Self avatar must never appear in localTypingPeers", selfId in session.localTypingPeers.value)

        // Object typing packets (sourceType == 2) must be ignored.
        val objectId = UUID.randomUUID()
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Chatty Prim",
                sourceId = objectId,
                sourceType = 2,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertFalse("Non-avatar sources must not appear in localTypingPeers", objectId in session.localTypingPeers.value)

        // Second resident starts typing.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Kai Lin",
                sourceId = kaiId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(
            mapOf(ariaId to "Aria Vance", kaiId to "Kai Lin"),
            session.localTypingPeers.value,
        )

        // Explicit STOP_TYPING clears Aria while leaving Kai active.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Aria Vance",
                sourceId = ariaId,
                chatType = ChatType.STOP_TYPING,
                message = "",
            ),
        )
        assertEquals(mapOf(kaiId to "Kai Lin"), session.localTypingPeers.value)

        // Delivered local chat message from Kai immediately clears Kai from localTypingPeers.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Kai Lin",
                sourceId = kaiId,
                chatType = ChatType.NORMAL,
                message = "Bringing the camera rig now",
            ),
        )
        assertTrue("Delivered local chat must clear sender from localTypingPeers", session.localTypingPeers.value.isEmpty())
        assertEquals(1, session.chat.value.size)
        assertEquals("Bringing the camera rig now", session.chat.value.single().text)
    }

    @Test
    fun mutedResidentsAreBlockedOnStartAndPurgedWhenMutedMidTyping() = runTest {
        val selfId = UUID.randomUUID()
        val mutedId = UUID.randomUUID()
        val activeId = UUID.randomUUID()
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope, clock = { testScheduler.currentTime })
        setSelfId(session, selfId)

        applyMuteEntriesForTest(
            session,
            listOf(MuteEntry(type = MuteType.AGENT, id = mutedId, name = "Muted Peer", flags = MuteFlags.DEFAULT)),
        )

        // Already muted resident's START_TYPING is ignored.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Muted Peer",
                sourceId = mutedId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertTrue(session.localTypingPeers.value.isEmpty())

        // Active typer is purged immediately when added to mute list.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Active Peer",
                sourceId = activeId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(mapOf(activeId to "Active Peer"), session.localTypingPeers.value)

        applyMuteEntriesForTest(
            session,
            listOf(
                MuteEntry(type = MuteType.AGENT, id = mutedId, name = "Muted Peer", flags = MuteFlags.DEFAULT),
                MuteEntry(type = MuteType.AGENT, id = activeId, name = "Active Peer", flags = MuteFlags.DEFAULT),
            ),
        )
        assertTrue(
            "Muting an actively typing resident must purge them from localTypingPeers",
            session.localTypingPeers.value.isEmpty(),
        )
    }

    @Test
    fun rlvaRecvChatRestrictionBlocksAndClearsLocalTypingPeers() = runTest {
        val selfId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope, clock = { testScheduler.currentTime })
        setSelfId(session, selfId)
        session.setRlvaEnabled(true)

        // Peer starts typing while chat is allowed.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Elena Park",
                sourceId = peerId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(mapOf(peerId to "Elena Park"), session.localTypingPeers.value)

        // RLVa @recvchat=n clears active local typers and blocks new START_TYPING packets.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "RLV Collar",
                sourceId = objectId,
                ownerId = selfId,
                sourceType = 2,
                chatType = 8,
                message = "@recvchat=n",
            ),
        )
        assertFalse(session.rlva.canReceiveChat())
        assertTrue(
            "RLVa @recvchat=n must clear active localTypingPeers",
            session.localTypingPeers.value.isEmpty(),
        )

        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Elena Park",
                sourceId = peerId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertTrue(
            "RLVa @recvchat=n must ignore incoming START_TYPING packets",
            session.localTypingPeers.value.isEmpty(),
        )
    }

    @Test
    fun clearTypingPeersClearsBothImAndLocalTypersAndExpiredTyperIsDroppedAfterTwentySeconds() = runTest {
        val selfId = UUID.randomUUID()
        val imPeerId = UUID.randomUUID()
        val localPeerId = UUID.randomUUID()
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope, clock = { testScheduler.currentTime })
        setSelfId(session, selfId)

        session.noteTypingPeer(imPeerId, typing = true)
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Maya",
                sourceId = localPeerId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(setOf(imPeerId), session.typingPeers.value)
        assertEquals(mapOf(localPeerId to "Maya"), session.localTypingPeers.value)

        session.clearTypingPeers()
        assertTrue(session.typingPeers.value.isEmpty())
        assertTrue(session.localTypingPeers.value.isEmpty())

        // Verify exact 20-second virtual-time expiry when STOP_TYPING never arrives.
        session.dispatchMessageForTest(
            chatFromSimulatorPacket(
                fromName = "Maya",
                sourceId = localPeerId,
                chatType = ChatType.START_TYPING,
                message = "",
            ),
        )
        assertEquals(mapOf(localPeerId to "Maya"), session.localTypingPeers.value)

        advanceTimeBy(TypingPeerTracker.TYPING_PEER_TIMEOUT_MS - 1L)
        runCurrent()
        assertEquals(mapOf(localPeerId to "Maya"), session.localTypingPeers.value)

        advanceTimeBy(1L)
        runCurrent()
        assertTrue(
            "Local typer must expire after 20 seconds when STOP_TYPING is lost",
            session.localTypingPeers.value.isEmpty(),
        )
    }

    @Test
    fun enterSimulatorClearsLocalTypingPeersWithoutClearingImTypingPeers() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
                val session = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    val login = LoginResult(
                        agentId = west.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 99,
                        simIp = "127.0.0.1",
                        simPort = west.socket.localPort,
                        seedCapability = "",
                        firstName = "Test",
                        lastName = "Resident",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    )
                    session.connect(login)
                    val _ = session.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val imPeerId = UUID.randomUUID()
                    val localPeerId = UUID.randomUUID()
                    session.noteTypingPeer(imPeerId, typing = true)
                    session.dispatchMessageForTest(
                        chatFromSimulatorPacket(
                            fromName = "Aria Vance",
                            sourceId = localPeerId,
                            chatType = ChatType.START_TYPING,
                            message = "",
                        ),
                    )
                    assertEquals(setOf(imPeerId), session.typingPeers.value)
                    assertEquals(mapOf(localPeerId to "Aria Vance"), session.localTypingPeers.value)

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        startCapabilities = false,
                    )

                    assertTrue(
                        "enterSimulator must clear stale nearby localTypingPeers on teleport/region crossing",
                        session.localTypingPeers.value.isEmpty(),
                    )
                    assertEquals(
                        "enterSimulator must preserve grid-wide 1-to-1 IM typingPeers",
                        setOf(imPeerId),
                        session.typingPeers.value,
                    )
                } finally {
                    try {
                        session.logout()
                    } finally {
                        sc.cancel()
                    }
                }
            }
        }
    }

    @Test
    fun refreshedLocalTypingStartSurvivesOlderExpiryTimerAndConcurrentRefresh() = runTest {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val session = createTestViewerSession(http = noHttp, scope = backgroundScope, clock = { testScheduler.currentTime })
        setSelfId(session, selfId)

        // Start typing at t = 0 (deadline = 20_000).
        session.noteLocalTypingPeer(peerId, "Aria Vance", typing = true)
        assertEquals(mapOf(peerId to "Aria Vance"), session.localTypingPeers.value)

        // Refresh at t = 15_000 (new deadline = 35_000).
        advanceTimeBy(15_000L)
        runCurrent()
        session.noteLocalTypingPeer(peerId, "Aria Vance", typing = true)

        // When the original 20_000 timer fires, the refreshed typer must remain active.
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(
            "Older expiry timer must not drop a refreshed local typer",
            mapOf(peerId to "Aria Vance"),
            session.localTypingPeers.value,
        )

        // Typer remains active up to 1 ms before the refreshed deadline, then expires cleanly.
        advanceTimeBy(TypingPeerTracker.TYPING_PEER_TIMEOUT_MS - 5_000L - 1L)
        runCurrent()
        assertEquals(mapOf(peerId to "Aria Vance"), session.localTypingPeers.value)

        advanceTimeBy(1L)
        runCurrent()
        assertTrue(session.localTypingPeers.value.isEmpty())

        // Verify localTypingLock serializes expiry and concurrent refresh across real threads.
        val now = AtomicLong(1_000L)
        // The timer remains on the test scheduler; the explicit refresh thread
        // below still races the lock against a real second thread.
        val threadedScope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        val threadedSession = createTestViewerSession(http = noHttp, scope = threadedScope, clock = { now.get() })
        setSelfId(threadedSession, selfId)
        try {
            val refreshStarted = CountDownLatch(1)
            val refreshDone = CountDownLatch(1)
            threadedSession.noteLocalTypingPeer(peerId, "Aria Vance", typing = true)

            // Hold localTypingLock while advancing clock past the original deadline and spawning a refresh;
            // the refresh must wait until the lock is released and then leave the peer active.
            val refreshThread = Thread {
                refreshStarted.countDown()
                threadedSession.noteLocalTypingPeer(peerId, "Aria Vance", typing = true)
                refreshDone.countDown()
            }
            synchronized(threadedSession.localTypingLock) {
                now.set(1_000L + TypingPeerTracker.TYPING_PEER_TIMEOUT_MS)
                refreshThread.start()
                assertTrue(refreshStarted.await(5, TimeUnit.SECONDS))
                val expired = threadedSession.localTypingPeerTracker.expireDue(now.get())
                if (expired.isNotEmpty()) {
                    threadedSession._localTypingPeers.value = threadedSession._localTypingPeers.value - expired
                }
            }
            assertTrue(refreshDone.await(5, TimeUnit.SECONDS))
            assertEquals(
                "Concurrent refresh serialized by localTypingLock must survive expiry",
                mapOf(peerId to "Aria Vance"),
                threadedSession.localTypingPeers.value,
            )
        } finally {
            threadedScope.cancel()
        }
    }
}
