package app.linkpoint.viewer

import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadNotificationAccountScopeTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingPoster : BackgroundNotificationPoster {
        val postedConversations = LinkedHashMap<Int, UnreadConversationSnapshot>()
        val conversationPostHistory = ArrayList<UnreadConversationSnapshot>()
        val queuedDirectReplySnapshots = ArrayList<UnreadConversationSnapshot?>()
        val cancelledIds = ArrayList<Int>()
        var latestSummary: UnreadSummarySnapshot? = null

        override fun ensureChannelsRegistered() = Unit

        override fun postConversation(
            snapshot: UnreadConversationSnapshot,
            onlyAlertOnce: Boolean,
            silent: Boolean,
        ) {
            postedConversations[snapshot.notificationId] = snapshot
            val _ = conversationPostHistory.add(snapshot)
        }

        override fun postDirectReplyQueued(
            request: DirectReplyRequest,
            senderName: String,
            timestampMs: Long,
            snapshot: UnreadConversationSnapshot?,
        ) {
            val _ = queuedDirectReplySnapshots.add(snapshot)
        }

        override fun postSummary(snapshot: UnreadSummarySnapshot) {
            latestSummary = snapshot
        }

        override fun cancel(notificationId: Int) {
            val _ = cancelledIds.add(notificationId)
            if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
                latestSummary = null
            } else {
                val _ = postedConversations.remove(notificationId)
            }
        }
    }

    @Test
    fun `UnreadNotificationStore persists trimmed accountScope across snapshot mutations`() {
        val store = UnreadNotificationStore()
        val peerId = UUID.randomUUID()
        val key = BackgroundNotificationManager.privateImKey(peerId)
        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerId,
            displayName = "Alice",
        )

        val initial = store.appendMessage(
            conversationKey = key,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Alice",
            lineText = "Hello",
            timestampMs = 1_000L,
            deepLink = deepLink,
            entryKey = "entry-1",
            senderName = "Alice",
            replyPeerId = peerId,
            accountScope = "  agni_maya_linden  ",
        )
        assertNotNull(initial)
        assertEquals("agni_maya_linden", initial!!.accountScope)

        // Blank or null scope on subsequent append does not clobber stored scope.
        val second = store.appendMessage(
            conversationKey = key,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Alice",
            lineText = "Still there?",
            timestampMs = 2_000L,
            deepLink = deepLink,
            entryKey = "entry-2",
            senderName = "Alice",
            accountScope = "   ",
        )
        assertNotNull(second)
        assertEquals("agni_maya_linden", second!!.accountScope)

        val queued = store.recordOutgoingReply(
            conversationKey = key,
            senderName = "You",
            text = "On my way",
            timestampMs = 3_000L,
            queued = true,
            queuedClientId = "client-1",
        )
        assertNotNull(queued)
        assertEquals("agni_maya_linden", queued!!.accountScope)

        val sent = store.markQueuedOutgoingReplySent(
            conversationKey = key,
            clientId = "client-1",
            timestampMs = 4_000L,
        )
        assertNotNull(sent)
        assertEquals("agni_maya_linden", sent!!.accountScope)

        val queued2 = store.recordOutgoingReply(
            conversationKey = key,
            senderName = "You",
            text = "Queued again",
            timestampMs = 5_000L,
            queued = true,
            queuedClientId = "client-2",
        )
        assertEquals("agni_maya_linden", queued2?.accountScope)

        val (_, afterRemovedQueued) = store.removeQueuedOutgoingReply(key, "client-2")
        assertNotNull(afterRemovedQueued)
        assertEquals("agni_maya_linden", afterRemovedQueued!!.accountScope)

        val (_, afterRemovedEntry) = store.removeEntry(key, "entry-1")
        assertNotNull(afterRemovedEntry)
        assertEquals("agni_maya_linden", afterRemovedEntry!!.accountScope)

        assertEquals("agni_maya_linden", store.snapshotFor(key)?.accountScope)
        assertEquals(listOf("agni_maya_linden"), store.activeConversations().map { it.accountScope })
    }

    @Test
    fun `onPrivacyShieldStateChanged preserves primary and distinct companion accountScopes`() = runTest(UnconfinedTestDispatcher()) {
        var shieldActive = false
        val primaryScope = "agni_primary_maya"
        val companionRawScope = "raw_companion_storebot"
        val companionResolvedScope = "agni_companion_storebot"
        val poster = RecordingPoster()
        val session = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            isPrivacyShieldActive = { shieldActive },
            activeAccountScopeProvider = { primaryScope },
            companionNotificationScopeResolver = { raw ->
                if (raw == companionRawScope) companionResolvedScope else raw
            },
        )
        val primaryPeerId = UUID.randomUUID()
        val companionPeerId = UUID.randomUUID()

        manager.onIncomingChatEntry(
            ChatEntry(1L, ChatKind.IM, primaryPeerId, "Alice", "Primary message", sessionId = primaryPeerId, timestampMs = 1_000L),
        )
        manager.onCompanionIncomingIm(
            accountScope = companionRawScope,
            companionResidentName = "Storebot Resident",
            entry = ChatEntry(2L, ChatKind.IM, companionPeerId, "Bob", "Companion message", sessionId = companionPeerId, timestampMs = 2_000L),
        )
        manager.awaitPendingIpc()

        val primaryKey = BackgroundNotificationManager.privateImKey(primaryPeerId)
        val companionKey = BackgroundNotificationManager.companionImKey(companionRawScope, companionPeerId)
        assertEquals(primaryScope, manager.store.snapshotFor(primaryKey)?.accountScope)
        assertEquals(companionResolvedScope, manager.store.snapshotFor(companionKey)?.accountScope)

        poster.conversationPostHistory.clear()
        shieldActive = true
        manager.onPrivacyShieldStateChanged(true)
        manager.awaitPendingIpc()

        val repostedPrimary = poster.conversationPostHistory.firstOrNull { it.conversationKey == primaryKey }
        val repostedCompanion = poster.conversationPostHistory.firstOrNull { it.conversationKey == companionKey }
        assertNotNull("Expected primary conversation to be re-posted under Privacy Shield", repostedPrimary)
        assertNotNull("Expected companion conversation to be re-posted under Privacy Shield", repostedCompanion)
        assertEquals(primaryScope, repostedPrimary!!.accountScope)
        assertEquals(companionResolvedScope, repostedCompanion!!.accountScope)
    }

    @Test
    fun `store-backed re-post paths preserve accountScope across direct replies, flush, cancel, and alert resolution`() = runTest(UnconfinedTestDispatcher()) {
        val primaryScope = "agni_primary_maya"
        val poster = RecordingPoster()
        val session = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            activeAccountScopeProvider = { primaryScope },
        )
        val peerId = UUID.randomUUID()

        // 1. Incoming IM persists accountScope in the store.
        manager.onIncomingChatEntry(
            ChatEntry(10L, ChatKind.IM, peerId, "Alice", "Ping!", sessionId = peerId, timestampMs = 1_000L),
        )
        manager.awaitPendingIpc()
        val imKey = BackgroundNotificationManager.privateImKey(peerId)
        val imNotifId = manager.store.snapshotFor(imKey)!!.notificationId
        assertEquals(primaryScope, manager.store.snapshotFor(imKey)?.accountScope)

        // 2. onDirectReplySent re-posts with persisted accountScope.
        poster.conversationPostHistory.clear()
        val replyRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
            replyText = "Direct reply",
            notificationId = imNotifId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(primaryScope, 1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            accountScope = primaryScope,
        )
        assertTrue(manager.onDirectReplySent(replyRequest, senderName = "You", timestampMs = 2_000L))
        manager.awaitPendingIpc()
        assertEquals(primaryScope, poster.conversationPostHistory.lastOrNull()?.accountScope)

        // 3. onDirectReplyQueued + onOutboundChatFlushed preserves accountScope.
        poster.conversationPostHistory.clear()
        poster.queuedDirectReplySnapshots.clear()
        manager.onDirectReplyQueued(
            request = replyRequest.copy(replyText = "Queued reply"),
            senderName = "You",
            timestampMs = 3_000L,
            clientId = "client-flush-1",
        )
        manager.awaitPendingIpc()
        assertEquals(primaryScope, poster.queuedDirectReplySnapshots.lastOrNull()?.accountScope)

        manager.onOutboundChatFlushed(
            report = OutboundChatFlushReport(sentIds = listOf("client-flush-1")),
            timestampMs = 4_000L,
        )
        manager.awaitPendingIpc()
        assertEquals(primaryScope, poster.conversationPostHistory.lastOrNull()?.accountScope)

        // 4. onQueuedDirectReplyCancelled (removeQueuedLineFromStore) preserves accountScope on remaining lines.
        poster.conversationPostHistory.clear()
        manager.onDirectReplyQueued(
            request = replyRequest.copy(replyText = "Cancel me"),
            senderName = "You",
            timestampMs = 5_000L,
            clientId = "client-cancel-1",
        )
        manager.onQueuedDirectReplyCancelled("client-cancel-1")
        manager.awaitPendingIpc()
        assertEquals(primaryScope, poster.conversationPostHistory.lastOrNull()?.accountScope)

        // 5. onWorldAlertResolved re-posts remaining alerts with persisted accountScope.
        poster.conversationPostHistory.clear()
        manager.onNewWorldAlert("alert-1", "Teleport offer 1", 6_000L)
        manager.onNewWorldAlert("alert-2", "Teleport offer 2", 7_000L)
        manager.awaitPendingIpc()
        poster.conversationPostHistory.clear()

        manager.onWorldAlertResolved("alert-1")
        manager.awaitPendingIpc()
        val remainingWorldAlert = poster.conversationPostHistory.lastOrNull {
            it.conversationKey == NotificationIdAllocator.KEY_WORLD_ALERTS
        }
        assertNotNull("Expected remaining world alert to be re-posted", remainingWorldAlert)
        assertEquals(primaryScope, remainingWorldAlert!!.accountScope)
    }

    @Test
    fun `primary payment notices and group digests persist accountScope and global fallback stays null`() = runTest(UnconfinedTestDispatcher()) {
        val primaryScope = "agni_primary_maya"
        val companionRawScope = "raw_companion_storebot"
        val companionResolvedScope = "agni_companion_storebot"
        var nowMs = 1_700_000_000_000L
        val digestGroupId = UUID.randomUUID()
        val companionGroupId = UUID.randomUUID()
        val digestRule = GroupNotificationRule(
            deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST,
            digestIntervalMinutes = 15,
        )
        val paymentNotices = MutableStateFlow<List<PaymentNotice>>(emptyList())
        val poster = RecordingPoster()
        val session = ViewerSession(http = UrlConnectionHttp(), scope = backgroundScope)
        val manager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyInventoryOffers = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            sessionStateFlow = MutableStateFlow(ConnectionState.CONNECTED),
            paymentNoticesFlow = paymentNotices,
            groupNotificationRuleProvider = { groupId ->
                if (groupId == digestGroupId) digestRule else GroupNotificationRule()
            },
            companionFilterPolicy = object : CompanionAlertFilterResolver {
                override fun isDoNotDisturb(accountScope: String): Boolean = false

                override fun mutedIds(accountScope: String): Set<UUID> = emptySet()

                override fun isVipFriend(accountScope: String, senderId: UUID): Boolean = false

                override fun isGroupMuted(accountScope: String, groupId: UUID, nowMs: Long): Boolean = false

                override fun keywordMatcher(accountScope: String): KeywordAlertMatcher? = null

                override fun groupNotificationRule(accountScope: String, groupId: UUID, nowMs: Long): GroupNotificationRule = if (groupId == companionGroupId) digestRule else GroupNotificationRule()
            },
            activeAccountScopeProvider = { primaryScope },
            companionNotificationScopeResolver = { raw ->
                if (raw == companionRawScope) companionResolvedScope else raw
            },
        )
        manager.start()

        // 1. Primary payment notice persists primaryScope in the store.
        paymentNotices.value = listOf(
            PaymentNotice(
                id = 101L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Buyer Resident",
                isResident = true,
                amount = 250,
                description = "Mesh Jacket",
                timestampMs = nowMs,
            ),
        )
        manager.awaitPendingIpc()
        assertEquals(primaryScope, manager.store.snapshotFor(NotificationIdAllocator.KEY_LINDEN_SALES)?.accountScope)

        // 2. Primary and companion group digests persist their respective scopes on flush.
        manager.onIncomingGroupMessage(
            groupId = digestGroupId,
            groupName = "Builders",
            entry = GroupChatEntry(
                id = 1L,
                groupId = digestGroupId,
                fromId = UUID.randomUUID(),
                fromName = "Alice",
                text = "Digest hello",
                timestampMs = nowMs,
            ),
        )
        manager.onCompanionGroupNotice(
            accountScope = companionRawScope,
            companionResidentName = "Storebot Resident",
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = companionGroupId,
                groupName = "Store VIPs",
                senderName = "Owner",
                subject = "Sale",
                body = "Weekend promo",
                timestampMs = nowMs,
            ),
        )
        nowMs += 16L * 60_000L
        manager.flushPendingGroupDigests(nowMs)
        manager.awaitPendingIpc()

        assertEquals(primaryScope, manager.store.snapshotFor(BackgroundNotificationManager.groupChatKey(digestGroupId))?.accountScope)
        assertEquals(
            companionResolvedScope,
            manager.store.snapshotFor(BackgroundNotificationManager.companionGroupNoticeKey(companionRawScope, companionGroupId))?.accountScope,
        )

        // 3. When activeAccountScopeProvider returns null, store snapshot keeps accountScope = null (global fallback).
        val globalPoster = RecordingPoster()
        val globalManager = BackgroundNotificationManager(
            session = session,
            scope = backgroundScope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = globalPoster,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            activeAccountScopeProvider = { null },
        )
        val globalPeerId = UUID.randomUUID()
        globalManager.onIncomingChatEntry(
            ChatEntry(99L, ChatKind.IM, globalPeerId, "Charlie", "Global fallback", sessionId = globalPeerId, timestampMs = nowMs),
        )
        globalManager.awaitPendingIpc()
        assertNull(globalManager.store.snapshotFor(BackgroundNotificationManager.privateImKey(globalPeerId))?.accountScope)
    }
}
