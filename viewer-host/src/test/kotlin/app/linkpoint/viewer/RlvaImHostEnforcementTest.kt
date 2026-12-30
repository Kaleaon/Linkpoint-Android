package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaImHostEnforcementTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingPoster : BackgroundNotificationPoster {
        val posted = ArrayList<UnreadConversationSnapshot>()
        override fun ensureChannelsRegistered() = Unit
        override fun canChannelBypassDnd(channel: BackgroundNotificationChannel): Boolean = false
        override fun activeBubbleNotificationIds(): Set<Int> = emptySet()
        override fun postDirectReplyQueued(
            request: app.linkpoint.viewer.notifications.DirectReplyRequest,
            senderName: String,
            timestampMs: Long,
            snapshot: UnreadConversationSnapshot?,
        ) = Unit
        override fun postConversation(snapshot: UnreadConversationSnapshot, onlyAlertOnce: Boolean, silent: Boolean) {
            val _ = posted.add(snapshot)
        }
        override fun postSummary(snapshot: UnreadSummarySnapshot) = Unit
        override fun cancel(notificationId: Int) = Unit
    }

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
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun backgroundNotificationsSuppressRestrictedImGroupAndConferenceWhileAllowingObjectAndLinden() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = fakeHttp(), scope = scope)
        val poster = RecordingPoster()
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val blockedPeer = UUID.randomUUID()
        val exemptPeer = UUID.randomUUID()
        val lindenPeer = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        val _ = rlva.processCommand(collarId, "Collar", "@recvim=n,recvim:$exemptPeer=add")

        val mgr = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            ioDispatcher = Dispatchers.Unconfined,
            canReceiveIm = { id -> rlva.canReceiveIm(id) },
        )

        // Restricted 1:1 IM, group chat, and conference chat are suppressed.
        mgr.onIncomingChatEntry(
            ChatEntry(1L, ChatKind.IM, blockedPeer, "Blocked Resident", "hello", 1, UUID.randomUUID(), false, 1_000L),
        )
        mgr.onIncomingGroupMessage(
            groupId = groupId,
            groupName = "Builders",
            entry = GroupChatEntry(2L, groupId, blockedPeer, "Blocked Resident", "group msg", false, 1_001L),
        )
        mgr.onIncomingConferenceMessage(
            sessionId = confId,
            title = "Team",
            entry = ConferenceChatEntry(3L, confId, blockedPeer, "Blocked Resident", "conf msg", false, 1_002L),
        )
        assertTrue("Expected restricted IM/group/conference notifications to be suppressed", poster.posted.isEmpty())

        // Exempt 1:1 IM, Linden staff IM, and OBJECT_IM are delivered.
        mgr.onIncomingChatEntry(
            ChatEntry(4L, ChatKind.IM, exemptPeer, "Exempt Resident", "exempt hi", 1, UUID.randomUUID(), false, 1_003L),
        )
        mgr.onIncomingChatEntry(
            ChatEntry(5L, ChatKind.IM, lindenPeer, "Governor Linden", "linden hi", 1, UUID.randomUUID(), false, 1_004L),
        )
        mgr.onIncomingChatEntry(
            ChatEntry(6L, ChatKind.OBJECT_IM, UUID.randomUUID(), "Scripted Vendor", "object hi", 1, null, false, 1_005L),
        )
        assertEquals(3, poster.posted.size)

        scope.cancel()
    }

    @Test
    fun companionSessionManagerRespectsRlvaCanSendIm() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val companionSession = ViewerSession(http = fakeHttp(), scope = scope)
        val grid = Grid("agni", "Second Life", "https://login.agni.lindenlab.com/cgi-bin/login.cgi")
        val profile = SavedAccountProfile(
            gridKey = grid.key,
            gridLabel = "Second Life",
            residentName = "Alt Resident",
        )
        val accountScope = profile.normalizedIdentity()
        val loginResult = LoginResult(
            agentId = UUID.randomUUID().toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 1,
            simIp = "127.0.0.1",
            simPort = 9000,
            seedCapability = "",
            firstName = "Alt",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )
        val manager = CompanionSessionManager(
            parentScope = scope,
            activePrimaryAccountScope = { "" },
            endpointPolicyForGrid = { EndpointPolicy.ALLOW_LOCAL },
            sessionFactory = { _, _, _, _ -> companionSession },
            loginAction = { _, _, _, _, _ -> loginResult },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
        )
        try {
            val peerId = UUID.randomUUID()
            val collarId = UUID.randomUUID()
            val started = manager.startCompanion(
                profile = profile,
                grid = grid,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected companion start to succeed, got $started", started is CompanionStartResult.Started)
            companionSession.setRlvaEnabled(true)
            val _ = companionSession.rlva.processCommand(collarId, "Collar", "@sendim=n")

            assertFalse(
                "CompanionSessionManager.sendInstantMessage must return false when @sendim=n is active",
                manager.sendInstantMessage(accountScope, peerId, "blocked companion im", peerName = "Peer Resident"),
            )
        } finally {
            scope.cancel()
        }
    }
}
