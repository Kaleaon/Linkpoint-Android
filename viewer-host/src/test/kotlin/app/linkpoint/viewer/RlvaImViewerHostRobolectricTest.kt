package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaImViewerHostRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun viewerHostEnqueueAndReconnectFlushRespectCanSendIm() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val accountId = UUID.randomUUID()
            val blockedPeer = UUID.randomUUID()
            val exemptPeer = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val collarId = UUID.randomUUID()

            val agentIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentIdField.isAccessible = true
            agentIdField.set(host.session, accountId)
            val loginField = ViewerSession::class.java.getDeclaredField("login")
            loginField.isAccessible = true
            loginField.set(
                host.session,
                LoginResult(
                    agentId = accountId.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 1,
                    simIp = "127.0.0.1",
                    simPort = 9000,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "User",
                    regionX = 256000,
                    regionY = 256000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = UUID.randomUUID().toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            host.setRlvaEnabled(true)

            val queued = host.enqueuePrivateIm(blockedPeer, "queued while open", peerName = "Blocked Resident")
            assertNotNull("Unrestricted enqueuePrivateIm should succeed", queued)

            val _ = host.session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$exemptPeer=add")

            assertNull(host.enqueuePrivateIm(blockedPeer, "blocked enqueue", peerName = "Blocked Resident"))
            assertNull(host.enqueueGroupChat(groupId, "blocked group enqueue", groupName = "Group"))
            assertNull(host.enqueueConferenceChat(UUID.randomUUID(), "blocked conf enqueue"))
            assertNotNull(host.enqueuePrivateIm(exemptPeer, "allowed enqueue", peerName = "Exempt Resident"))

            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            val report = host.flushOutboundChatQueueOnConnect()
            assertTrue(
                "Restricted queued IM must be marked FAILED during flush",
                queued!!.clientId in report.failedIds,
            )
            val failedEntry = host.outboundChatQueue.pendingMessages.value.firstOrNull { it.clientId == queued.clientId }
            assertEquals(QueuedChatStatus.FAILED, failedEntry?.status)
            assertTrue(failedEntry?.target is OutboundChatTarget.PrivateIm)
        } finally {
            host.close()
        }
    }
}
