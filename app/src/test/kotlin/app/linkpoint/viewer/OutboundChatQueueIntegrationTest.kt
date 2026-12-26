package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

/**
 * Source-contract and wiring tests for the session-scoped [app.linkpoint.core.OutboundChatQueue]
 * across [ViewerHost], [app.linkpoint.viewer.ui.ChatScreen], and
 * [app.linkpoint.viewer.notifications.ChatDirectReplyReceiver].
 */
class OutboundChatQueueIntegrationTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
            File("../app/src/main/kotlin/$relativePath"),
            File("../viewer-host/src/main/kotlin/$relativePath"),
            File("viewer-host/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        val files = when (file.name) {
            "ViewerHost.kt" -> listOf(
                file,
                File(file.parentFile, "ViewerHostSessionRegionCollectors.kt"),
            )

            else -> listOf(file)
        }
        return files.joinToString("\n") { it.readText() }
    }

    @Test
    fun viewerHostOwnsQueueFlushesOnConnectedAndClearsOnLogoutOrTeardown() {
        val hostSrc = readAppSource("app/linkpoint/viewer/ViewerHost.kt")

        assertTrue(
            "ViewerHost must expose session-scoped outboundChatQueue",
            hostSrc.contains("val outboundChatQueue = OutboundChatQueue()"),
        )
        assertTrue(
            "ViewerHost must flush outboundChatQueue when ConnectionState.CONNECTED returns and reconcile notifications",
            hostSrc.contains("backgroundNotifications.onOutboundChatFlushed(report)"),
        )
        assertTrue(
            "ViewerHost must clear outboundChatQueue silently on logout / transient state reset",
            hostSrc.contains("mcpApprovalNotifications.cancelForSessionReset()\n        outboundChatQueue.clear()"),
        )
        assertTrue(
            "ViewerHost must drain outboundChatQueue and notify failed direct replies on non-reconnecting disconnect",
            hostSrc.contains("backgroundNotifications.failTrackedDirectRepliesAfter(drainedQueuedIds)"),
        )
        assertTrue(
            "ViewerHost must drain outboundChatQueue when AutoReconnectState.Exhausted settles disconnected",
            hostSrc.contains("is AutoReconnectState.Exhausted -> {\n                        refreshActiveGrid()\n                        if (session.state.value == ConnectionState.DISCONNECTED) {\n                            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }"),
        )
    }

    @Test
    fun viewerHostScopesQueueByGridAndAccountAndClearsOnGridTransitions() {
        val hostSrc = readAppSource("app/linkpoint/viewer/ViewerHost.kt")

        assertTrue(
            "ViewerHost.flushOutboundChatQueueOnConnect must pass currentGridKey and currentAccountId",
            hostSrc.contains("currentGridKey = currentGridKey") &&
                hostSrc.contains("currentAccountId = currentAccountId") &&
                hostSrc.contains("val currentAccountId = session.selfId"),
        )
        assertTrue(
            "ViewerHost.cancelLogin must clear outboundChatQueue and session notifications",
            hostSrc.contains("loginUi.value = LoginUi.Idle\n        refreshActiveGrid()\n        outboundChatQueue.clear()\n        clearSessionNotifications()"),
        )
        assertTrue(
            "ViewerHost.enterWorld must clear outboundChatQueue and session notifications",
            hostSrc.contains("require(grid.kind == DestinationKind.LINKPOINT_WORLD) { \"not a world destination\" }\n        val disconnectJob = abortInFlightLindenLoginAndConnection(markUserInitiatedLogout = true)\n        val transitionEpoch = worldTransitionEpoch.incrementAndGet()\n        retainedGrid = null\n        outboundChatQueue.clear()\n        clearSessionNotifications()"),
        )
        // Scope this structural contract to the grid-switch method; unrelated
        // transition preparations (e.g. cancelling pending Lookbook writes) may
        // legitimately appear between the same-grid guard and the queue clear.
        val switchBody = Regex(
            pattern = """private suspend fun switchActiveGridCacheLocked\(.*?(?=\n    private fun clearInMemoryAssetCaches\()""",
            option = RegexOption.DOT_MATCHES_ALL,
        ).find(hostSrc)?.value
        assertNotNull("ViewerHost must expose the grid-switch body", switchBody)
        assertTrue(
            "ViewerHost must preserve the same-grid queue and clear outbound chat and session notifications before switching cache",
            gridSwitchOrderingIsValid(switchBody!!),
        )
        assertTrue(
            "ViewerHost must wire sessionScopeProvider into BackgroundNotificationManager",
            hostSrc.contains("sessionScopeProvider = ::activeDirectReplySessionScope"),
        )
    }

    private val gridSwitchOrderTokens = listOf(
        "if (targetKey == caches.activeGridKey()) {\n            activeGridCacheKey.value = targetKey\n            return\n        }",
        "\n        outboundChatQueue.clear()",
        "\n        clearSessionNotifications()",
        "\n        withStreamingCacheResetLocked(",
    )

    private fun gridSwitchOrderingIsValid(body: String): Boolean {
        // Compare the earliest occurrence of each step. An existential ordered
        // match can ignore an earlier destructive action and match a duplicate.
        val positions = gridSwitchOrderTokens.map { token ->
            Regex(Regex.escape(token)).find(body)?.range?.first ?: -1
        }
        return positions.all { it >= 0 } && positions.zipWithNext().all { (first, second) -> first < second }
    }

    @Test
    fun gridSwitchOrderingRejectsEarlyDestructiveActionsEvenWhenLaterDuplicatesRemain() {
        val validBody = gridSwitchOrderTokens.joinToString("\n")
        assertTrue(gridSwitchOrderingIsValid(validBody))
        for (prematureAction in gridSwitchOrderTokens.drop(1)) {
            assertFalse(
                "An early $prematureAction must fail even with a later duplicate",
                gridSwitchOrderingIsValid("$prematureAction\n$validBody"),
            )
        }
    }

    @Test
    fun shouldClearSessionStateOnLoginPreservesSameGridAutoReconnectAndClearsGridOrAccountSwitch() {
        assertFalse(
            "Same-grid auto-reconnect must preserve queued chat and notifications",
            shouldClearSessionStateOnLogin(
                isAutoReconnect = true,
                previousGridKey = "agni",
                targetGridKey = "agni",
                previousResidentName = "Alice Resident",
                targetResidentName = "Alice Resident",
            ),
        )
        assertFalse(
            "Manual re-login to same grid and resident (ignoring case/whitespace) does not clear prematurely",
            shouldClearSessionStateOnLogin(
                isAutoReconnect = false,
                previousGridKey = " AGNI ",
                targetGridKey = "agni",
                previousResidentName = "Alice Resident",
                targetResidentName = "alice resident",
            ),
        )
        assertTrue(
            "Manual login to a different grid must clear queued chat and notifications",
            shouldClearSessionStateOnLogin(
                isAutoReconnect = false,
                previousGridKey = "agni",
                targetGridKey = "aditi",
                previousResidentName = "Alice Resident",
                targetResidentName = "Alice Resident",
            ),
        )
        assertTrue(
            "Manual login to a different resident on the same grid must clear queued chat and notifications",
            shouldClearSessionStateOnLogin(
                isAutoReconnect = false,
                previousGridKey = "agni",
                targetGridKey = "agni",
                previousResidentName = "Alice Resident",
                targetResidentName = "Bob Resident",
            ),
        )
    }

    @Test
    fun chatScreenRendersQueuedBubblesWithTapToCancelAndQueuesWhileReconnecting() {
        val chatSrc = listOf(
            "app/linkpoint/viewer/ui/ChatScreen.kt",
            "app/linkpoint/viewer/ui/ChatRichContent.kt",
            "app/linkpoint/viewer/ui/GroupsChat.kt",
        ).joinToString("\n") { readAppSource(it) }

        assertTrue(
            "ChatScreen must collect host.outboundChatQueue.pendingMessages",
            chatSrc.contains("host.outboundChatQueue.pendingMessages.collectAsStateWithLifecycle()"),
        )
        assertTrue(
            "ChatScreen must enqueue local chat, 1:1 IM, and group chat when canQueueOutboundChat() is true",
            chatSrc.contains("host.enqueueLocalChat(") &&
                chatSrc.contains("host.enqueuePrivateIm(") &&
                chatSrc.contains("host.enqueueGroupChat("),
        )
        assertTrue(
            "ChatScreen must render QueuedChatBubble with localized status strings and cancel button",
            chatSrc.contains("internal fun QueuedChatBubble(") &&
                chatSrc.contains("R.string.chat_queued_will_send_on_reconnect") &&
                chatSrc.contains("R.string.chat_queued_cancel") &&
                chatSrc.contains("chat_queued_cancel_\${queued.clientId}") &&
                chatSrc.contains("host.cancelQueuedChatMessage("),
        )
    }

    @Test
    fun directReplyReceiverAndPosterWireSessionScopeAndStaleSessionHandling() {
        val receiverSrc = readAppSource("app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt")
        val notifSrc = readAppSource("app/linkpoint/viewer/BackgroundNotificationManager.kt")

        assertTrue(
            "ChatDirectReplyReceiver must check host.canQueueOutboundChat()",
            receiverSrc.contains("canQueueWhileReconnecting = { host?.canQueueOutboundChat() == true }"),
        )
        assertTrue(
            "ChatDirectReplyReceiver must enqueue private IM and group replies",
            receiverSrc.contains("host?.enqueuePrivateIm(") && receiverSrc.contains("host?.enqueueGroupChat("),
        )
        assertTrue(
            "ChatDirectReplyReceiver must post queued notification confirmation",
            receiverSrc.contains("onDirectReplyQueued(") && receiverSrc.contains("postDirectReplyQueued("),
        )
        assertTrue(
            "ChatDirectReplyReceiver must verify activeSessionScope and handle stale sessions",
            receiverSrc.contains("activeSessionScope = { host?.activeDirectReplySessionScope() }") &&
                receiverSrc.contains("onDirectReplyStaleSession(") &&
                receiverSrc.contains("postDirectReplyStaleSession("),
        )
        assertTrue(
            "AndroidBackgroundNotificationPoster must attach gridKey and accountId to buildReplyAction calls",
            notifSrc.contains("gridKey = sessionScope?.gridKey") &&
                notifSrc.contains("accountId = sessionScope?.accountId") &&
                notifSrc.contains("gridKey = sentScope?.gridKey") &&
                notifSrc.contains("gridKey = queuedScope?.gridKey"),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
class OutboundChatQueueReconnectBehaviorTest {

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("outbound_chat_reconnect_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionStateFlow(host: ViewerHost): MutableStateFlow<ConnectionState> {
        val field = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        return field.get(host.session) as MutableStateFlow<ConnectionState>
    }

    private fun setAgentId(host: ViewerHost, agentId: UUID?) {
        host.session.javaClass.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(host.session, agentId)
        }
    }

    @Test
    fun scopeAndEnqueueFallBackToRetainedReconnectAgentIdDuringAutoReconnectAndFailAfterSnapshotClear() = runBlocking {
        val host = createHost("retained_fallback")
        val agentId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        try {
            host.prefs.gridKey = "agni"
            setAgentId(host, agentId)
            sessionStateFlow(host).value = ConnectionState.CONNECTED

            assertEquals(agentId, host.activeChatSessionAccountId())
            assertEquals(ChatSessionScope("agni", agentId), host.activeDirectReplySessionScope())

            // Simulate involuntary disconnect with reconnect continuity preserved.
            host.session.cancelConnection(preserveReconnectState = true)
            assertNull("Teardown must clear live selfId", host.session.selfId)
            assertEquals(
                "Teardown must retain agent ID in reconnectSnapshot",
                agentId,
                host.session.retainedReconnectAgentId,
            )

            // While fully disconnected without active auto-reconnect, queuing and scope must remain closed.
            assertFalse(host.canQueueOutboundChat())
            assertNull(host.activeChatSessionAccountId())
            assertNull(host.activeDirectReplySessionScope())
            assertNull(host.enqueuePrivateIm(peerId, "Should not queue disconnected", "Alice"))

            // Enter RECONNECTING while selfId is still null.
            sessionStateFlow(host).value = ConnectionState.RECONNECTING
            assertTrue(host.canQueueOutboundChat())
            assertNull(host.session.selfId)
            assertEquals(agentId, host.activeChatSessionAccountId())
            assertEquals(ChatSessionScope("agni", agentId), host.activeDirectReplySessionScope())

            val queuedIm = host.enqueuePrivateIm(peerId = peerId, text = "Queued IM", peerName = "Alice")
            val queuedGroup = host.enqueueGroupChat(groupId = groupId, text = "Queued Group", groupName = "Builders")
            val queuedLocal = host.enqueueLocalChat(text = "Queued Local")

            assertNotNull("enqueuePrivateIm must succeed during reconnect via retained agent ID", queuedIm)
            assertNotNull("enqueueGroupChat must succeed during reconnect via retained agent ID", queuedGroup)
            assertNotNull("enqueueLocalChat must succeed during reconnect via retained agent ID", queuedLocal)
            assertEquals("agni", queuedIm!!.gridKey)
            assertEquals(agentId, queuedIm.accountId)
            assertEquals("agni", queuedGroup!!.gridKey)
            assertEquals(agentId, queuedGroup.accountId)
            assertEquals("agni", queuedLocal!!.gridKey)
            assertEquals(agentId, queuedLocal.accountId)
            assertEquals(3, host.outboundChatQueue.pendingMessages.value.size)

            // Clearing the reconnect snapshot (logout, kick, or exhaustion) revokes the fallback.
            host.session.clearReconnectSnapshot()
            assertNull(host.session.retainedReconnectAgentId)
            assertNull(host.activeChatSessionAccountId())
            assertNull(host.activeDirectReplySessionScope())
            assertNull(host.enqueuePrivateIm(peerId = peerId, text = "After clear", peerName = "Alice"))
            assertNull(host.enqueueGroupChat(groupId = groupId, text = "After clear", groupName = "Builders"))
            assertNull(host.enqueueLocalChat(text = "After clear"))
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun freshFirstLoginConnectingWithoutPriorSnapshotReturnsNullScopeAndRejectsEnqueue() {
        val host = createHost("fresh_first_login")
        try {
            host.prefs.gridKey = "agni"
            sessionStateFlow(host).value = ConnectionState.CONNECTING

            assertTrue(host.canQueueOutboundChat())
            assertNull(host.session.selfId)
            assertNull(host.session.retainedReconnectAgentId)
            assertNull(host.activeChatSessionAccountId())
            assertNull(host.activeDirectReplySessionScope())
            assertNull(host.enqueuePrivateIm(UUID.randomUUID(), "No prior session", "Alice"))
            assertNull(host.enqueueGroupChat(UUID.randomUUID(), "No prior session", "Builders"))
            assertNull(host.enqueueConferenceChat(UUID.randomUUID(), "No prior session", "Ad-hoc"))
            assertNull(host.enqueueLocalChat("No prior session"))
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun conferenceEnqueueDuringReconnectAndFlushFailsCleanlyWhenConferenceEnded() = runBlocking {
        val host = createHost("conference_flush_ended")
        val agentId = UUID.randomUUID()
        val endedConfId = UUID.randomUUID()
        try {
            host.prefs.gridKey = "agni"
            setAgentId(host, agentId)
            sessionStateFlow(host).value = ConnectionState.CONNECTED

            host.session.cancelConnection(preserveReconnectState = true)
            sessionStateFlow(host).value = ConnectionState.RECONNECTING

            val queued = host.enqueueConferenceChat(
                sessionId = endedConfId,
                text = "Are we still meeting?",
                conferenceTitle = "Project Sync",
            )
            assertNotNull("enqueueConferenceChat must succeed during reconnect", queued)
            assertEquals("agni", queued!!.gridKey)
            assertEquals(agentId, queued.accountId)

            // Reconnect completes, but the conference session is no longer in session.conferenceSessions.
            setAgentId(host, agentId)
            sessionStateFlow(host).value = ConnectionState.CONNECTED

            // Synchronize through flushOutboundChatQueueOnConnect (which acquires flushLock) so
            // whether ViewerHost's CONNECTED collector or this direct call performs the flush first,
            // the ended conference entry has deterministically transitioned to FAILED.
            val report = host.flushOutboundChatQueueOnConnect()
            assertTrue("Ended conference message must not report as sent", report.sentIds.isEmpty())
            assertEquals(0, report.deferredCount)
            assertTrue("Ended conference message must not expire", report.expiredIds.isEmpty())
            assertTrue("Ended conference message must not discard for scope mismatch", report.discardedScopeMismatchIds.isEmpty())
            assertTrue("Ended conference message must not discard for region mismatch", report.discardedRegionMismatchIds.isEmpty())
            assertTrue(
                "Direct flush report must either record the failure or be empty if CONNECTED collector flushed first",
                report.failedIds == listOf(queued.clientId) || report.failedIds.isEmpty(),
            )
            val failedEntry = host.outboundChatQueue.pendingMessages.value.singleOrNull { it.clientId == queued.clientId }
            assertNotNull("Ended conference message must remain in queue with FAILED status", failedEntry)
            assertEquals(QueuedChatStatus.FAILED, failedEntry!!.status)
            assertEquals(
                "Conference session $endedConfId is no longer active",
                failedEntry.failureReason,
            )
        } finally {
            host.scope.cancel()
        }
    }
}
