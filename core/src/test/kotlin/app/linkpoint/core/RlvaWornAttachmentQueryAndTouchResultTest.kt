package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

class RlvaWornAttachmentQueryAndTouchResultTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    private fun createConnectedSession(scope: CoroutineScope, selfId: UUID = UUID.randomUUID()): ViewerSession {
        val session = createTestViewerSession(http = fakeHttp(), scope = scope)
        val sessionId = UUID.randomUUID()
        val login = LoginResult(
            agentId = selfId.toString(),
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
        session.agentIdBacking = selfId
        session.sessionIdBacking = sessionId
        session.circuit = Circuit(scope, InetSocketAddress("127.0.0.1", 9000), endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        return session
    }

    private fun seedSelfAndAttachments(
        session: ViewerSession,
        selfId: UUID,
        tempAttachmentId: UUID,
        hudAttachmentId: UUID,
    ) {
        session.scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = 47,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        // Temporary attachment on Chest (point 1) with no inventory attachItemId
        session.scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = tempAttachmentId,
                parentId = 10L,
                pcode = 9,
                attachmentPoint = 1, // Chest
                attachItemId = null,
            ),
        )
        // HUD attachment on HUD Top Left (point 32)
        session.scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = hudAttachmentId,
                parentId = 10L,
                pcode = 9,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                attachItemId = null,
            ),
        )
    }

    @Test
    fun queryRlvaDetachObjectBlockReasonCoversTemporaryAttachmentsAndOptIn() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val selfId = UUID.randomUUID()
            val tempObjId = UUID.randomUUID()
            val hudObjId = UUID.randomUUID()
            val session = createConnectedSession(scope, selfId)
            seedSelfAndAttachments(session, selfId, tempObjId, hudObjId)

            // Opt-in guarantee: when RLVa is disabled, always returns null even if rules exist.
            session.setRlvaEnabled(false)
            val _ = session.rlva.processCommand(tempObjId, "Temp Collar", "@detach=n")
            assertNull(session.queryRlvaDetachObjectBlockReason(localId = 101L))

            // Enable RLVa: per-object @detach=n blocks temporary attachment.
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(tempObjId, "Temp Collar", "@detach=n")
            assertEquals(
                SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
                session.queryRlvaDetachObjectBlockReason(localId = 101L),
            )

            // Clear per-object lock -> allowed.
            val _ = session.rlva.processCommand(tempObjId, "Temp Collar", "@clear")
            assertNull(session.queryRlvaDetachObjectBlockReason(localId = 101L))

            // Per-point @detach:chest=n blocks temporary attachment on chest.
            val controllerId = UUID.randomUUID()
            val _ = session.rlva.processCommand(controllerId, "Controller", "@detach:chest=n")
            assertEquals(
                SessionNoticeReason.RlvaDetachPointRestricted("chest"),
                session.queryRlvaDetachObjectBlockReason(localId = 101L),
            )

            // Global @remattach=n blocks detach with RlvaDetachRestricted.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear,remattach=n")
            assertEquals(
                SessionNoticeReason.RlvaDetachRestricted,
                session.queryRlvaDetachObjectBlockReason(localId = 101L),
            )

            // Clearing restores allowed state.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear")
            assertNull(session.queryRlvaDetachObjectBlockReason(localId = 101L))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun touchObjectResultReturnsStructuredRlvaReasonsAndPreservesBooleanApi() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val selfId = UUID.randomUUID()
            val tempObjId = UUID.randomUUID()
            val hudObjId = UUID.randomUUID()
            val session = createConnectedSession(scope, selfId)
            seedSelfAndAttachments(session, selfId, tempObjId, hudObjId)
            session.setRlvaEnabled(true)

            val controllerId = UUID.randomUUID()

            // Allowed by default.
            assertEquals(
                SessionActionResult.Executed,
                session.touchObjectResult(102L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO),
            )
            assertTrue(session.touchObject(102L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO))

            // @touchhud=n blocks HUD touch with RlvaTouchRestricted.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@touchhud=n")
            val hudBlocked = session.touchObjectResult(102L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected BlockedByRlva, got $hudBlocked", hudBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted, (hudBlocked as SessionActionResult.BlockedByRlva).typedReason)
            assertFalse(session.touchObject(102L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO))

            // @touchattachself=n blocks self-attachment touch with RlvaTouchRestricted.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear,touchattachself=n")
            val selfBlocked = session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected BlockedByRlva, got $selfBlocked", selfBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted, (selfBlocked as SessionActionResult.BlockedByRlva).typedReason)

            // @touchattach=n blocks self-attachment touch.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear,touchattach=n")
            val attachBlocked = session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected BlockedByRlva, got $attachBlocked", attachBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted, (attachBlocked as SessionActionResult.BlockedByRlva).typedReason)

            // @touchall=n blocks both self-attachment and HUD.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear,touchall=n")
            val allBlocked = session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected BlockedByRlva, got $allBlocked", allBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted, (allBlocked as SessionActionResult.BlockedByRlva).typedReason)

            // @interact=n blocks with RlvaInteractRestricted.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear,interact=n")
            val interactBlocked = session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected BlockedByRlva, got $interactBlocked", interactBlocked is SessionActionResult.BlockedByRlva)
            assertEquals(SessionNoticeReason.RlvaInteractRestricted, (interactBlocked as SessionActionResult.BlockedByRlva).typedReason)

            // Clearing re-enables touchObjectResult.
            val _ = session.rlva.processCommand(controllerId, "Controller", "@clear")
            assertEquals(
                SessionActionResult.Executed,
                session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO),
            )

            // Disconnected session returns Skipped without throwing.
            session.circuit = null
            val skipped = session.touchObjectResult(101L, 0, Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
            assertTrue("Expected Skipped when disconnected, got $skipped", skipped is SessionActionResult.Skipped)
        } finally {
            scope.cancel()
        }
    }
}
