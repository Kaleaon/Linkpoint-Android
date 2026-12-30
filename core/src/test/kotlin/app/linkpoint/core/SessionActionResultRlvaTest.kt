package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

class SessionActionResultRlvaTest {

    private fun fakeHttp(): Http = object : Http {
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

    @Suppress("UNCHECKED_CAST")
    private fun createConnectedSession(scope: CoroutineScope): ViewerSession {
        val session = createTestViewerSession(http = fakeHttp(), scope = scope)
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val login = LoginResult(
            agentId = agentId.toString(),
            sessionId = sessionId.toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 1,
            simIp = "127.0.0.1",
            simPort = 9000,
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
        session.login = login
        session.agentIdBacking = agentId
        session.sessionIdBacking = sessionId
        session.circuit = Circuit(scope, InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        return session
    }

    @Test
    fun sendInstantMessageResultReturnsBlockedByRlvaAndEmitsNoticeWhileExemptingLinden() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")

            val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
            val blocked = session.sendInstantMessageResult(UUID.randomUUID(), "hello", peerName = "Bob Resident")
            assertTrue("Expected BlockedByRlva, got $blocked", blocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaImRestricted, (blocked as SessionActionResult.BlockedByRlva).typedReason)
            val notice = noticeDeferred.await() as ViewerNotice.Error
            assertEquals(SessionNoticeReason.RlvaImRestricted, notice.typedReason)

            val lindenResult = session.sendInstantMessageResult(UUID.randomUUID(), "support reply", peerName = "Governor Linden")
            assertEquals(SessionActionResult.Executed, lindenResult)
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun teleportResultReturnsBlockedByRlvaForTplocAndSeatedUnsit() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()
            val _ = session.rlva.processCommand(collar, "Collar", "@tploc=n")

            val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
            val tplocBlocked = session.teleportResult("Ahern", 128f, 128f, 30f)
            assertTrue("Expected BlockedByRlva for @tploc=n, got $tplocBlocked", tplocBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportLocationRestricted, (tplocBlocked as SessionActionResult.BlockedByRlva).typedReason)
            assertEquals(SessionNoticeReason.RlvaTeleportLocationRestricted, (noticeDeferred.await() as ViewerNotice.Error).typedReason)

            // Clear @tploc=n, apply seated @unsit=n -> still blocked.
            val _ = session.rlva.processCommand(collar, "Collar", "@clear,unsit=n")
            val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
            seatedField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (seatedField.get(session) as MutableStateFlow<Boolean>).value = true

            val seatedNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
            val seatedBlocked = session.teleportResult("Ahern", 128f, 128f, 30f)
            assertTrue("Expected BlockedByRlva for seated @unsit=n, got $seatedBlocked", seatedBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (seatedBlocked as SessionActionResult.BlockedByRlva).typedReason)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (seatedNotice.await() as ViewerNotice.Error).typedReason)
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun renameAndTransformResultsReturnBlockedByRlvaUnderEditLockAndExecutedWhenAllowed() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()
            val _ = session.rlva.processCommand(collar, "Collar", "@edit=n")

            val renameNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
            val renameBlocked = session.renameObjectResult(42L, "New Name", "Desc")
            assertTrue("Expected BlockedByRlva for rename under @edit=n, got $renameBlocked", renameBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaEditRestricted, (renameNotice.await() as ViewerNotice.Error).typedReason)

            val transformNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
            val transformBlocked = session.editObjectTransformResult(42L, position = Vec3(10f, 20f, 30f))
            assertTrue("Expected BlockedByRlva for transform under @edit=n, got $transformBlocked", transformBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaEditRestricted, (transformNotice.await() as ViewerNotice.Error).typedReason)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.renameObjectResult(42L, "New Name", "Desc"))
            assertEquals(SessionActionResult.Executed, session.editObjectTransformResult(42L, position = Vec3(10f, 20f, 30f)))
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun deleteTakeAndReturnObjectResultsReturnBlockedByRlvaUnderEditLockAndExecutedWhenAllowed() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()
            val _ = session.rlva.processCommand(collar, "Collar", "@edit=n")

            val deleteBlocked = session.deleteObjectResult(42L)
            assertTrue("Expected BlockedByRlva for delete under @edit=n, got $deleteBlocked", deleteBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaEditRestricted, (deleteBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val takeBlocked = session.takeObjectResult(42L)
            assertTrue("Expected BlockedByRlva for take under @edit=n, got $takeBlocked", takeBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaEditRestricted, (takeBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val returnBlocked = session.returnObjectResult(42L)
            assertTrue("Expected BlockedByRlva for return under @edit=n, got $returnBlocked", returnBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaEditRestricted, (returnBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.deleteObjectResult(42L))
            assertEquals(SessionActionResult.Executed, session.takeObjectResult(42L))
            assertEquals(SessionActionResult.Executed, session.returnObjectResult(42L))
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun sendChatResultReturnsBlockedByRlvaForAllChatRestrictionsAndExecutedWhenAllowed() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()

            val _ = session.rlva.processCommand(collar, "Collar", "@sendchannel=n")
            assertTrue(session.sendChatResult("cmd", chatType = 1, channel = 42) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,chatshout=n,chatnormal=n,chatwhisper=n")
            assertTrue(session.sendChatResult("hello loud", chatType = 2, channel = 0) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,chatnormal=n,chatwhisper=n")
            assertTrue(session.sendChatResult("hello normal", chatType = 1, channel = 0) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,chatwhisper=n")
            assertTrue(session.sendChatResult("hello quiet", chatType = 0, channel = 0) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,emote=n")
            assertTrue(session.sendChatResult("/me waves", chatType = 1, channel = 0) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,sendchat=n")
            assertTrue(session.sendChatResult("hello public", chatType = 1, channel = 0) is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.sendChatResult("hello world", chatType = 1, channel = 0))
            assertEquals(SessionActionResult.Executed, session.sendChatResult("cmd", chatType = 1, channel = 42))
            assertTrue(session.sendChatResult("   ", chatType = 1, channel = 0) is SessionActionResult.Skipped)
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun sendGroupChatResultReturnsBlockedByRlvaForSendImStartImAndRecvIm() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()
            val groupId = UUID.randomUUID()

            val _ = session.rlva.processCommand(collar, "Collar", "@sendim=n")
            assertTrue(session.sendGroupChatResult(groupId, "hello") is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,startim=n")
            assertTrue(session.sendGroupChatResult(groupId, "hello") is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear,recvim=n")
            assertTrue(session.sendGroupChatResult(groupId, "hello") is SessionActionResult.BlockedByRlva)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.sendGroupChatResult(groupId, "hello"))
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun teleportHomeBackForwardAndHistoryEntryDistinguishRlvaBlocksFromEmptyHistory() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()

            // Empty history stacks produce Skipped, not BlockedByRlva.
            assertTrue(session.teleportBackResult() is SessionActionResult.Skipped)
            assertTrue(session.teleportForwardResult() is SessionActionResult.Skipped)

            val historyEntry = TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = ((1000L * 256L) shl 32) or (1000L * 256L),
                x = 128f,
                y = 128f,
                z = 30f,
                timestampMs = 1_000L,
            )
            val historyField = ViewerSession::class.java.getDeclaredField("_teleportHistory")
            historyField.isAccessible = true
            (historyField.get(session) as MutableStateFlow<TeleportHistoryState>).value = TeleportHistoryState(
                backStack = listOf(historyEntry),
                forwardStack = listOf(historyEntry),
                recentLocations = listOf(historyEntry),
            )

            // Seated under @unsit=n blocks home, back, forward, and history entry with BlockedByRlva.
            val _ = session.rlva.processCommand(collar, "Collar", "@unsit=n")
            val seatedField = ViewerSession::class.java.getDeclaredField("_isSeated")
            seatedField.isAccessible = true
            (seatedField.get(session) as MutableStateFlow<Boolean>).value = true

            val homeSeated = session.teleportHomeResult()
            assertTrue(homeSeated is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (homeSeated as SessionActionResult.BlockedByRlva).typedReason)

            val backSeated = session.teleportBackResult()
            assertTrue(backSeated is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (backSeated as SessionActionResult.BlockedByRlva).typedReason)

            val forwardSeated = session.teleportForwardResult()
            assertTrue(forwardSeated is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (forwardSeated as SessionActionResult.BlockedByRlva).typedReason)

            val entrySeated = session.teleportToHistoryEntryResult(historyEntry)
            assertTrue(entrySeated is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, (entrySeated as SessionActionResult.BlockedByRlva).typedReason)

            // Unseated under @tplm=n blocks home; clearing allows all four.
            (seatedField.get(session) as MutableStateFlow<Boolean>).value = false
            val _ = session.rlva.processCommand(collar, "Collar", "@clear,tplm=n")
            val homeTplm = session.teleportHomeResult()
            assertTrue(homeTplm is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportHomeRestricted, (homeTplm as SessionActionResult.BlockedByRlva).typedReason)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.teleportHomeResult())
            assertEquals(SessionActionResult.Executed, session.teleportBackResult())
            assertEquals(SessionActionResult.Executed, session.teleportForwardResult())
            assertEquals(SessionActionResult.Executed, session.teleportToHistoryEntryResult(historyEntry))
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun acceptOfferResultReturnsBlockedByRlvaForRestrictedLureRequestAndConference() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createConnectedSession(sessionScope)
            session.setRlvaEnabled(true)
            val collar = UUID.randomUUID()
            val offersField = ViewerSession::class.java.getDeclaredField("_offers")
            offersField.isAccessible = true
            val offersFlow = offersField.get(session) as MutableStateFlow<List<PendingOffer>>

            val lure = PendingOffer.Lure(
                id = UUID.randomUUID(),
                fromName = "Bob Resident",
                text = "Join me",
                fromAgentId = UUID.randomUUID(),
            )
            offersFlow.value = listOf(lure)
            val _ = session.rlva.processCommand(collar, "Collar", "@tplure=n")
            val lureBlocked = session.acceptOfferResult(lure)
            assertTrue(lureBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportLureRestricted, (lureBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val tpReq = PendingOffer.TeleportRequest(
                id = UUID.randomUUID(),
                fromId = UUID.randomUUID(),
                fromName = "Bob Resident",
                text = "Can I TP to you?",
            )
            offersFlow.value = listOf(lure, tpReq)
            val _ = session.rlva.processCommand(collar, "Collar", "@clear,tprequest=n")
            val reqBlocked = session.acceptOfferResult(tpReq)
            assertTrue(reqBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTeleportRequestRestricted, (reqBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val confInvite = PendingOffer.ConferenceInvitation(
                id = UUID.randomUUID(),
                sessionId = UUID.randomUUID(),
                fromId = UUID.randomUUID(),
                fromName = "Bob Resident",
                sessionName = "Team Chat",
                text = "Join conference",
            )
            offersFlow.value = listOf(lure, tpReq, confInvite)
            val _ = session.rlva.processCommand(collar, "Collar", "@clear,startim=n")
            val confBlocked = session.acceptOfferResult(confInvite)
            assertTrue(confBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaImRestricted, (confBlocked as SessionActionResult.BlockedByRlva).typedReason)

            val _ = session.rlva.processCommand(collar, "Collar", "@clear")
            assertEquals(SessionActionResult.Executed, session.acceptOfferResult(lure))
            assertEquals(SessionActionResult.Executed, session.acceptOfferResult(tpReq))
            assertEquals(SessionActionResult.Executed, session.acceptOfferResult(confInvite))
        } finally {
            sessionScope.cancel()
        }
    }
}
