package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.addPendingGridStoragePurge
import app.linkpoint.viewer.data.loadPendingGridStoragePurges
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID
import app.linkpoint.feature.social.R as SocialR

/**
 * Source-contract and wiring tests for the session-scoped [app.linkpoint.core.OutboundChatQueue]
 * across [ViewerHost], [app.linkpoint.viewer.ui.ChatScreen], and
 * [app.linkpoint.viewer.notifications.ChatDirectReplyReceiver].
 */
class OutboundChatQueueIntegrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun viewerHostOwnsQueueFlushesOnConnectedAndClearsOnLogoutOrTeardown() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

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
            hostSrc.contains("mcpApprovalNotifications.cancelForSessionReset()\n    if (userInitiated || clearOutboundChat) outboundChatQueue.clear()"),
        )
        assertTrue(
            "ViewerHost must drain outboundChatQueue and notify failed direct replies on non-reconnecting disconnect",
            hostSrc.contains("backgroundNotifications.failTrackedDirectRepliesAfter(drainedQueuedIds)"),
        )
        assertTrue(
            "ViewerHost must drain outboundChatQueue when AutoReconnectState.Exhausted settles disconnected",
            Regex(
                """is\s+AutoReconnectState\.Exhausted\s*->\s*\{\s*refreshActiveGrid\(\)\s*if\s*\(session\.state\.value\s*==\s*ConnectionState\.DISCONNECTED\)\s*\{\s*val\s+drainedIds\s*=\s*outboundChatQueue\.drainAll\(\)\.map\s*\{\s*it\.clientId\s*\}""",
            ).containsMatchIn(hostSrc),
        )
    }

    @Test
    fun viewerHostScopesQueueByGridAndAccountAndClearsOnGridTransitions() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

        assertTrue(
            "ViewerHost.flushOutboundChatQueueOnConnect must pass currentGridKey and currentAccountId",
            hostSrc.contains("currentGridKey = currentGridKey") &&
                hostSrc.contains("currentAccountId = currentAccountId") &&
                hostSrc.contains("val currentAccountId = session.selfId"),
        )
        assertTrue(
            "ViewerHost.cancelLogin must clear outboundChatQueue and session notifications",
            Regex(
                """loginUi\.value\s*=\s*LoginUi\.Idle\s*refreshActiveGrid\(\)\s*outboundChatQueue\.clear\(\)\s*clearSessionNotifications\(\)""",
            ).containsMatchIn(hostSrc),
        )
        assertTrue(
            "ViewerHost.enterWorld must clear outboundChatQueue and session notifications",
            Regex(
                """require\(grid\.kind == DestinationKind\.LINKPOINT_WORLD\) \{ "not a world destination" \}.*?retainedGrid = null.*?outboundChatQueue\.clear\(\)\s*clearSessionNotifications\(\)""",
                RegexOption.DOT_MATCHES_ALL,
            ).containsMatchIn(hostSrc),
        )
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
        val chatSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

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
                chatSrc.contains("SocialR.string.chat_queued_will_send_on_reconnect") &&
                chatSrc.contains("SocialR.string.chat_queued_cancel") &&
                chatSrc.contains("chat_queued_cancel_\${queued.clientId}") &&
                chatSrc.contains("host.cancelQueuedChatMessage("),
        )
    }

    @Test
    fun directReplyReceiverAndPosterWireSessionScopeAndStaleSessionHandling() {
        val receiverSrc = loadPackage("viewer-host", "app.linkpoint.viewer.notifications")
        val notifSrc = loadPackage("viewer-host", "app.linkpoint.viewer")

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
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
            host.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readSessionScopeProvider(host: ViewerHost): () -> ChatSessionScope? {
        val posterField = host.backgroundNotifications.javaClass.getDeclaredField("poster").apply {
            isAccessible = true
        }
        val poster = checkNotNull(posterField.get(host.backgroundNotifications))
        val field = poster.javaClass.getDeclaredField("sessionScopeProvider").apply {
            isAccessible = true
        }
        return checkNotNull(field.get(poster)) as () -> ChatSessionScope?
    }

    @LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
    @Test
    fun switchActiveGridCacheLockedPreservesQueueOnSameGridDrainsPurgesAndClearsOnCrossGrid() = runBlocking {
        withTimeout(10_000L) {
            val host = createHost("grid_switch_locked")
            val agentId = UUID.randomUUID()
            val peerId = UUID.randomUUID()
            try {
                val initialGrid = Grid.AGNI
                val initialKey = GridCacheKey.fromGrid(initialGrid)
                val targetGrid = Grid.ADITI
                val targetKey = GridCacheKey.fromGrid(targetGrid)
                assertEquals(initialKey, host.caches.activeGridKey())

                // Queue an outbound IM while reconnecting on the active grid.
                host.prefs.gridKey = initialGrid.key
                setAgentId(host, agentId)
                sessionStateFlow(host).value = ConnectionState.CONNECTED
                assertEquals(
                    "BackgroundNotificationManager sessionScopeProvider must delegate to activeDirectReplySessionScope",
                    ChatSessionScope(initialGrid.key, agentId),
                    readSessionScopeProvider(host)(),
                )
                host.session.cancelConnection(preserveReconnectState = true)
                sessionStateFlow(host).value = ConnectionState.RECONNECTING
                val queued = host.enqueuePrivateIm(peerId, "Alice", "Hold across same-grid switch")
                assertNotNull("Expected queued outbound IM before grid switch", queued)
                assertEquals(1, host.outboundChatQueue.pendingMessages.value.size)

                // Seed a stale pending grid storage purge key not in use by any preset/custom grid.
                val stalePurgeKey = "stale_purge_${UUID.randomUUID()}"
                host.prefs.addPendingGridStoragePurge(stalePurgeKey)
                assertTrue(stalePurgeKey in host.prefs.loadPendingGridStoragePurges())

                // Same-grid switch with drainPendingPurges = false keeps both queued chat and pending purge.
                host.switchActiveGridCache(initialGrid, drainPendingPurges = false)
                assertEquals(initialKey, host.activeGridCacheKey.value)
                assertEquals(1, host.outboundChatQueue.pendingMessages.value.size)
                assertTrue(
                    "Same-grid switch with drainPendingPurges=false must not drain pending purges",
                    stalePurgeKey in host.prefs.loadPendingGridStoragePurges(),
                )

                // Same-grid switch with drainPendingPurges = true keeps queued chat AND drains pending purges.
                host.switchActiveGridCache(initialGrid, drainPendingPurges = true)
                assertEquals(initialKey, host.activeGridCacheKey.value)
                assertEquals(
                    "Same-grid switch must preserve queued outbound chat",
                    1,
                    host.outboundChatQueue.pendingMessages.value.size,
                )
                assertFalse(
                    "Same-grid switch with drainPendingPurges=true must drain pending grid storage purges",
                    stalePurgeKey in host.prefs.loadPendingGridStoragePurges(),
                )

                // Seed a session notification toast and switch to a different grid: queue and notifications must clear.
                host.notificationPresentation.onLiveNotification(
                    NotificationRecord(
                        id = "toast-${UUID.randomUUID()}",
                        kind = NotificationKind.SIMULATOR_ALERT,
                        category = NotificationCategory.ALERTS,
                        title = "Grid Alert",
                        body = "Before cross-grid switch",
                        timestampMs = 1_000L,
                        status = NotificationStatus.UNREAD,
                    ),
                )
                assertTrue(host.notificationPresentation.activeAlertToasts.value.isNotEmpty())

                host.switchActiveGridCache(targetGrid, drainPendingPurges = true)
                assertEquals(targetKey, host.caches.activeGridKey())
                assertEquals(targetKey, host.activeGridCacheKey.value)
                assertTrue(
                    "Cross-grid switch must clear queued outbound chat",
                    host.outboundChatQueue.pendingMessages.value.isEmpty(),
                )
                assertTrue(
                    "Cross-grid switch must clear session notifications",
                    host.notificationPresentation.activeAlertToasts.value.isEmpty(),
                )
            } finally {
                host.close()
            }
        }
    }
}
