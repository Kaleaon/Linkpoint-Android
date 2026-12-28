package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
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
}
