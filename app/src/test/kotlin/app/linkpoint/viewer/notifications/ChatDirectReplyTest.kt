package app.linkpoint.viewer.notifications

import android.app.PendingIntent
import android.os.Build
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BackgroundNotificationPoster
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadSummarySnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

private class DirectReplyRecordingPoster : BackgroundNotificationPoster {
    val postedConversations = LinkedHashMap<Int, UnreadConversationSnapshot>()
    val postedOnlyAlertOnce = mutableListOf<Pair<Int, Boolean>>()
    var latestSummary: UnreadSummarySnapshot? = null
    var summaryPostCount = 0
    val sentUpdates = mutableListOf<Triple<DirectReplyRequest, String, Long>>()
    val queuedUpdates = mutableListOf<Triple<DirectReplyRequest, String, Long>>()
    val disconnectedFailures = mutableListOf<DirectReplyRequest>()
    val staleSessionFailures = mutableListOf<DirectReplyRequest>()
    val cancelled = mutableListOf<Int>()

    override fun ensureChannelsRegistered() = Unit

    override fun postConversation(snapshot: UnreadConversationSnapshot, onlyAlertOnce: Boolean) {
        postedConversations[snapshot.notificationId] = snapshot
        postedOnlyAlertOnce += snapshot.notificationId to onlyAlertOnce
    }

    override fun postSummary(snapshot: UnreadSummarySnapshot) {
        latestSummary = snapshot
        summaryPostCount++
    }

    override fun cancel(notificationId: Int) {
        if (notificationId == NotificationIdAllocator.SUMMARY_NOTIFICATION_ID) {
            latestSummary = null
        } else {
            postedConversations.remove(notificationId)
        }
        cancelled += notificationId
    }

    override fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) {
        sentUpdates += Triple(request, senderName, timestampMs)
    }

    override fun postDirectReplyQueued(request: DirectReplyRequest, senderName: String, timestampMs: Long) {
        queuedUpdates += Triple(request, senderName, timestampMs)
    }

    override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
        disconnectedFailures += request
    }

    override fun postDirectReplyStaleSession(request: DirectReplyRequest) {
        staleSessionFailures += request
    }
}

class ChatDirectReplyTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    // --- 1. RemoteInput Extraction & Extras Round-Trip ---

    @Test
    fun remoteInputKeyAndTextSanitizationTrimAndRejectBlankReplies() {
        assertEquals("key_direct_reply_text", ChatDirectReply.KEY_TEXT_REPLY)
        assertEquals("Hello there!", ChatDirectReply.sanitizeReplyText("  Hello there! \n"))
        assertNull(ChatDirectReply.sanitizeReplyText(null))
        assertNull(ChatDirectReply.sanitizeReplyText(""))
        assertNull(ChatDirectReply.sanitizeReplyText("   \t\n  "))
        assertNull(ChatDirectReply.extractReplyText(null as android.os.Bundle?))
        assertNull(ChatDirectReply.extractReplyText(null as android.content.Intent?))
    }

    @Test
    fun pendingIntentFlagsRequireMutableOnApi31PlusAndUpdateCurrentOnAllApis() {
        val api31Flags = ChatDirectReply.pendingIntentFlags(Build.VERSION_CODES.S)
        assertTrue((api31Flags and PendingIntent.FLAG_MUTABLE) != 0)
        assertTrue((api31Flags and PendingIntent.FLAG_UPDATE_CURRENT) != 0)
        assertEquals(0, api31Flags and PendingIntent.FLAG_IMMUTABLE)

        val api30Flags = ChatDirectReply.pendingIntentFlags(Build.VERSION_CODES.R)
        assertTrue((api30Flags and PendingIntent.FLAG_UPDATE_CURRENT) != 0)
        assertEquals(0, api30Flags and PendingIntent.FLAG_MUTABLE)
    }

    @Test
    fun extrasRoundTripPrivateImAndGroupChatAndRejectInvalidTargets() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val imTarget = DirectReplyTarget.PrivateIm(peerId, sessionId, "Alice Resident")
        val imNotifId = 2100
        val imExtras = ChatDirectReply.toExtrasMap(
            target = imTarget,
            notificationId = imNotifId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val parsedIm = ChatDirectReply.parseExtras(
            targetType = imExtras[ChatDirectReply.EXTRA_TARGET_TYPE] as? String,
            peerId = imExtras[ChatDirectReply.EXTRA_PEER_ID] as? String,
            sessionId = imExtras[ChatDirectReply.EXTRA_SESSION_ID] as? String,
            groupId = imExtras[ChatDirectReply.EXTRA_GROUP_ID] as? String,
            conversationTitle = imExtras[ChatDirectReply.EXTRA_CONVERSATION_TITLE] as? String,
            notificationId = imExtras[ChatDirectReply.EXTRA_NOTIFICATION_ID] as Int,
            channelId = imExtras[ChatDirectReply.EXTRA_CHANNEL_ID] as? String,
            groupKey = imExtras[ChatDirectReply.EXTRA_GROUP_KEY] as? String,
            rawReplyText = "  On my way! ",
        )
        assertNotNull(parsedIm)
        assertEquals(imTarget, parsedIm!!.target)
        assertEquals("On my way!", parsedIm.replyText)
        assertEquals(imNotifId, parsedIm.notificationId)
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM.channelId, parsedIm.channelId)
        assertEquals(BackgroundNotificationManager.GROUP_KEY_MESSAGES, parsedIm.groupKey)

        val groupTarget = DirectReplyTarget.GroupChat(groupId, "Builders Brewery")
        val groupNotifId = 2101
        val groupExtras = ChatDirectReply.toExtrasMap(
            target = groupTarget,
            notificationId = groupNotifId,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val parsedGroup = ChatDirectReply.parseExtras(
            targetType = groupExtras[ChatDirectReply.EXTRA_TARGET_TYPE] as? String,
            peerId = groupExtras[ChatDirectReply.EXTRA_PEER_ID] as? String,
            sessionId = groupExtras[ChatDirectReply.EXTRA_SESSION_ID] as? String,
            groupId = groupExtras[ChatDirectReply.EXTRA_GROUP_ID] as? String,
            conversationTitle = groupExtras[ChatDirectReply.EXTRA_CONVERSATION_TITLE] as? String,
            notificationId = groupExtras[ChatDirectReply.EXTRA_NOTIFICATION_ID] as Int,
            channelId = groupExtras[ChatDirectReply.EXTRA_CHANNEL_ID] as? String,
            groupKey = groupExtras[ChatDirectReply.EXTRA_GROUP_KEY] as? String,
            rawReplyText = "See you in class!",
        )
        assertNotNull(parsedGroup)
        assertEquals(groupTarget, parsedGroup!!.target)
        assertEquals("See you in class!", parsedGroup.replyText)
        assertEquals(groupNotifId, parsedGroup.notificationId)

        // Blank reply or malformed UUIDs return null cleanly.
        assertNull(
            ChatDirectReply.parseExtras(
                targetType = ChatDirectReply.TYPE_PRIVATE_IM,
                peerId = peerId.toString(),
                sessionId = sessionId.toString(),
                groupId = null,
                conversationTitle = "Alice",
                notificationId = imNotifId,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                rawReplyText = "   ",
            ),
        )
        assertNull(
            ChatDirectReply.parseExtras(
                targetType = ChatDirectReply.TYPE_GROUP_CHAT,
                peerId = null,
                sessionId = null,
                groupId = "not-a-uuid",
                conversationTitle = "Broken Group",
                notificationId = 5000,
                channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                rawReplyText = "Hello",
            ),
        )
        assertNull(
            ChatDirectReply.parseExtras(
                targetType = "unknown",
                peerId = peerId.toString(),
                sessionId = null,
                groupId = null,
                conversationTitle = "Alice",
                notificationId = 5000,
                channelId = null,
                groupKey = null,
                rawReplyText = "Hello",
            ),
        )

        // Request codes are distinct from notification IDs and between targets.
        val imReplyCode = ChatDirectReply.requestCodeFor(imTarget, imNotifId)
        val groupReplyCode = ChatDirectReply.requestCodeFor(groupTarget, groupNotifId)
        assertNotEquals(imReplyCode, groupReplyCode)
        assertNotEquals(imReplyCode, imNotifId)
        assertNotEquals(groupReplyCode, groupNotifId)

        // Reconnect deep-link round-trip preserves destination, targetId, and reconnect flag.
        val reconnectDeepLink = imTarget.toDeepLink(reconnect = true)
        val deepLinkExtras = reconnectDeepLink.toExtrasMap()
        val parsedDeepLink = NotificationDeepLink.parseFromExtras(
            destination = deepLinkExtras[NotificationDeepLink.EXTRA_DESTINATION],
            targetId = deepLinkExtras[NotificationDeepLink.EXTRA_TARGET_ID],
            displayName = deepLinkExtras[NotificationDeepLink.EXTRA_DISPLAY_NAME],
            showNotices = deepLinkExtras[NotificationDeepLink.EXTRA_SHOW_NOTICES],
            reconnect = deepLinkExtras[NotificationDeepLink.EXTRA_RECONNECT],
        )
        assertEquals(
            NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Alice Resident",
                reconnect = true,
            ),
            parsedDeepLink,
        )
    }

    // --- 2. Target Routing (1-on-1 IM vs Group Chat Session UUID) ---

    @Test
    fun dispatcherRoutesPrivateImWithDirectPeerIdAndSessionIdLookup() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val sentIms = mutableListOf<Triple<UUID, String, String?>>()
        val sentGroups = mutableListOf<Pair<UUID, String>>()
        val sentCallbacks = mutableListOf<DirectReplyRequest>()
        val disconnectedCallbacks = mutableListOf<DirectReplyRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { sid -> if (sid == sessionId) peerId else null },
            sendPrivateIm = { pid, text, name -> sentIms += Triple(pid, text, name) },
            sendGroupChat = { gid, text -> sentGroups += gid to text },
            onReplySent = { sentCallbacks += it },
            onReplyDisconnected = { disconnectedCallbacks += it },
        )

        // Direct peerId IM reply
        val directImRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "Be right there",
            notificationId = 4100,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val directOutcome = dispatcher.dispatch(directImRequest)
        assertEquals(DirectReplyOutcome.Sent(directImRequest), directOutcome)
        assertEquals(listOf(Triple(peerId, "Be right there", "Alice")), sentIms)
        assertTrue(sentGroups.isEmpty())
        assertEquals(1, sentCallbacks.size)
        assertTrue(disconnectedCallbacks.isEmpty())

        // Session-UUID-only IM reply resolves peerId from active session history
        val sessionOnlyRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = null, sessionId = sessionId, peerName = "Alice"),
            replyText = "Resolved by session",
            notificationId = 4100,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val sessionOutcome = dispatcher.dispatch(sessionOnlyRequest)
        assertEquals(DirectReplyOutcome.Sent(sessionOnlyRequest), sessionOutcome)
        assertEquals(2, sentIms.size)
        assertEquals(Triple(peerId, "Resolved by session", "Alice"), sentIms[1])

        // Unknown session UUID with null peerId is ignored safely
        val unknownSessionRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = null, sessionId = UUID.randomUUID(), peerName = "Ghost"),
            replyText = "Hello?",
            notificationId = 4101,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Ignored, dispatcher.dispatch(unknownSessionRequest))
        assertEquals(2, sentIms.size)
        assertTrue(disconnectedCallbacks.isEmpty())
    }

    @Test
    fun dispatcherRoutesGroupChatByGroupUuid() {
        val groupId = UUID.randomUUID()
        val sentIms = mutableListOf<Triple<UUID, String, String?>>()
        val sentGroups = mutableListOf<Pair<UUID, String>>()
        val sentCallbacks = mutableListOf<DirectReplyRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { null },
            sendPrivateIm = { pid, text, name -> sentIms += Triple(pid, text, name) },
            sendGroupChat = { gid, text -> sentGroups += gid to text },
            onReplySent = { sentCallbacks += it },
            onReplyDisconnected = { throw AssertionError("Should not fire disconnected callback") },
        )

        val groupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders Brewery"),
            replyText = "Thanks for hosting!",
            notificationId = 4200,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val outcome = dispatcher.dispatch(groupRequest)
        assertEquals(DirectReplyOutcome.Sent(groupRequest), outcome)
        assertTrue(sentIms.isEmpty())
        assertEquals(listOf(groupId to "Thanks for hosting!"), sentGroups)
        assertEquals(listOf(groupRequest), sentCallbacks)
    }

    // --- 3. Disconnected Session Fallback Handling ---

    @Test
    fun dispatcherHandlesDisconnectedSessionAndRequireConnectedExceptions() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        var connected = false
        var throwOnSend = false
        val sentIms = mutableListOf<String>()
        val sentGroups = mutableListOf<String>()
        val sentCallbacks = mutableListOf<DirectReplyRequest>()
        val disconnectedCallbacks = mutableListOf<DirectReplyRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { connected },
            resolvePeerIdForSession = { null },
            sendPrivateIm = { _, text, _ ->
                if (throwOnSend) throw IllegalStateException("Not connected")
                sentIms += text
            },
            sendGroupChat = { _, text ->
                if (throwOnSend) throw IllegalStateException("Not connected")
                sentGroups += text
            },
            onReplySent = { sentCallbacks += it },
            onReplyDisconnected = { disconnectedCallbacks += it },
        )

        val imRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = null, peerName = "Alice"),
            replyText = "Are you still online?",
            notificationId = 4300,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Disconnected(imRequest), dispatcher.dispatch(imRequest))
        assertTrue(sentIms.isEmpty())
        assertTrue(sentCallbacks.isEmpty())
        assertEquals(listOf(imRequest), disconnectedCallbacks)

        // Race condition: isConnected() returns true, then sendGroupChat throws IllegalStateException
        connected = true
        throwOnSend = true
        val groupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Linkpoint Testers"),
            replyText = "Testing reconnect fallback",
            notificationId = 4301,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Disconnected(groupRequest), dispatcher.dispatch(groupRequest))
        assertTrue(sentGroups.isEmpty())
        assertTrue(sentCallbacks.isEmpty())
        assertEquals(listOf(imRequest, groupRequest), disconnectedCallbacks)
    }

    // --- 4. Notification Thread Update & Disconnected Failure Posting ---

    @Test
    fun managerAppendsDirectReplySilentlyClearsUnreadCountSyncsSummaryAndPostsDisconnectedFailure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1000L },
        )

        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val otherPeerId = UUID.randomUUID()

        manager.onIncomingChatEntry(
            entry = ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Hey, are you free?", 1, sessionId, false, 1000L),
        )
        manager.onIncomingChatEntry(
            entry = ChatEntry(2L, ChatKind.IM, otherPeerId, "Bob", "Ping", 1, otherPeerId, false, 1500L),
        )
        val initialSnapshot = poster.postedConversations.values.first { it.title == "Alice" }
        assertEquals(1, initialSnapshot.totalUnreadCount)
        assertEquals(2, poster.latestSummary!!.totalUnreadCount)
        assertEquals(false, poster.postedOnlyAlertOnce.first { it.first == initialSnapshot.notificationId }.second)

        val replyRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, sessionId, "Alice"),
            replyText = "Yes, jumping in now!",
            notificationId = initialSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val handled = manager.onDirectReplySent(replyRequest, senderName = "You", timestampMs = 2000L)
        assertTrue(handled)
        val updatedSnapshot = poster.postedConversations[initialSnapshot.notificationId]
        assertNotNull(updatedSnapshot)
        // Replying clears unread count to 0, posts silently, and refreshes summary to reflect only Bob's unread IM.
        assertEquals(0, updatedSnapshot!!.totalUnreadCount)
        assertEquals(initialSnapshot.notificationId to true, poster.postedOnlyAlertOnce.last())
        assertEquals(2, updatedSnapshot.messages.size)
        assertFalse(updatedSnapshot.messages[0].outgoing)
        assertTrue(updatedSnapshot.messages[1].outgoing)
        assertEquals("Yes, jumping in now!", updatedSnapshot.messages[1].text)
        assertEquals("You: Yes, jumping in now!", updatedSnapshot.latestLine)
        assertEquals(1, poster.latestSummary!!.totalUnreadCount)
        assertEquals(1, poster.latestSummary!!.conversationCount)

        // Replying to Bob as well leaves 0 total unread and cancels the grouped summary.
        val bobSnapshot = poster.postedConversations.values.first { it.title == "Bob" }
        val bobReply = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(otherPeerId, otherPeerId, "Bob"),
            replyText = "Pong!",
            notificationId = bobSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertTrue(manager.onDirectReplySent(bobReply, senderName = "You", timestampMs = 3000L))
        assertNull(poster.latestSummary)
        assertTrue(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID in poster.cancelled)
        // Initial incoming IMs alert audibly; inline direct reply updates post silently.
        assertEquals(listOf(false, false, true, true), poster.postedOnlyAlertOnce.map { it.second })

        // Disconnected failure delegates to poster.postDirectReplyDisconnected
        manager.onDirectReplyDisconnected(replyRequest)
        assertEquals(listOf(replyRequest), poster.disconnectedFailures)
    }

    @Test
    fun dispatcherAdvancesReadCursorsOnSentReplyAndResolvesNullFromIdFromSession() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1000L },
        )

        val resolvedPeerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        // Incoming private IM with null fromId and non-null sessionId
        manager.onIncomingChatEntry(
            entry = ChatEntry(1L, ChatKind.IM, null, "Alice", "Reply here", 1, sessionId, false, 1000L),
        )
        val snapshot = poster.postedConversations.values.single()
        val replyTarget = AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(snapshot)
        assertEquals(DirectReplyTarget.PrivateIm(peerId = null, sessionId = sessionId, peerName = "Alice"), replyTarget)

        val sentIms = mutableListOf<UUID>()
        val markedImReads = mutableListOf<Pair<UUID, UUID?>>()
        val markedGroupReads = mutableListOf<UUID>()
        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { sid -> if (sid == sessionId) resolvedPeerId else null },
            sendPrivateIm = { peerId, _, _ -> sentIms += peerId },
            sendGroupChat = { _, _ -> },
            onReplySent = { req ->
                val _ = manager.onDirectReplySent(req, senderName = "You", timestampMs = 2000L)
            },
            onReplyDisconnected = { throw AssertionError("Should not disconnect") },
            markImRead = { peerId, sid -> markedImReads += peerId to sid },
            markGroupRead = { gid -> markedGroupReads += gid },
        )

        val imRequest = DirectReplyRequest(
            target = replyTarget!!,
            replyText = "Got it!",
            notificationId = snapshot.notificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Sent(imRequest), dispatcher.dispatch(imRequest))
        assertEquals(listOf(resolvedPeerId), sentIms)
        assertEquals(listOf(resolvedPeerId to sessionId), markedImReads)
        assertTrue(markedGroupReads.isEmpty())

        val groupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Hello group!",
            notificationId = 2101,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Sent(groupRequest), dispatcher.dispatch(groupRequest))
        assertEquals(listOf(groupId), markedGroupReads)
    }

    @Test
    fun keywordEscalatedPrivateImAndGroupResolveDirectReplyAndDispatchWhileNonReplyableAlertsReturnNull() {
        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "urgent, auction",
                watchLocalChat = true,
                watchPrivateIm = true,
                watchGroupChat = true,
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(true),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1_000L },
            keywordMatcherProvider = { matcher },
        )

        val peerId = UUID.randomUUID()
        val sessionOnlyId = UUID.randomUUID()
        val resolvedPeerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()

        // 1. Private IM escalated to KEYWORD_ALERTS (with fromId)
        manager.onIncomingChatEntry(
            ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Urgent ping!", 1, peerId, false, 1_000L),
        )
        val imSnapshot = poster.postedConversations.values.first { it.deepLink.targetId == peerId }
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, imSnapshot.channel)
        val imTarget = AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(imSnapshot)
        assertEquals(
            DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
            imTarget,
        )

        // 2. Private IM escalated to KEYWORD_ALERTS (null fromId, non-null sessionId)
        manager.onIncomingChatEntry(
            ChatEntry(2L, ChatKind.IM, null, "Bob", "Urgent session IM!", 1, sessionOnlyId, false, 2_000L),
        )
        val sessionImSnapshot = poster.postedConversations.values.first { it.deepLink.targetId == sessionOnlyId }
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, sessionImSnapshot.channel)
        val sessionImTarget = AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(sessionImSnapshot)
        assertEquals(
            DirectReplyTarget.PrivateIm(peerId = null, sessionId = sessionOnlyId, peerName = "Bob"),
            sessionImTarget,
        )

        // 3. Group chat escalated to KEYWORD_ALERTS
        manager.onIncomingGroupMessage(
            groupId = groupId,
            groupName = "Builders",
            entry = GroupChatEntry(3L, groupId, peerId, "Alice", "Live auction now!", outgoing = false, timestampMs = 3_000L),
        )
        val groupSnapshot = poster.postedConversations.values.first { it.deepLink.targetId == groupId }
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, groupSnapshot.channel)
        val groupTarget = AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(groupSnapshot)
        assertEquals(
            DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            groupTarget,
        )

        // 4. Non-replyable keyword alerts: LOCAL_CHAT, OBJECT_IM, and CONFERENCE_CHAT must return null
        manager.onIncomingChatEntry(
            ChatEntry(4L, ChatKind.LOCAL, peerId, "Alice", "Auction in local!", 0, null, false, 4_000L),
        )
        val localSnapshot = poster.postedConversations[NotificationIdAllocator.LOCAL_CHAT_NOTIFICATION_ID]
        assertNotNull(localSnapshot)
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, localSnapshot!!.channel)
        assertNull(AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(localSnapshot))

        manager.onIncomingChatEntry(
            ChatEntry(5L, ChatKind.OBJECT_IM, objectId, "Vendor Bot", "Urgent object notice", 0, objectId, false, 5_000L),
        )
        val objectImSnapshot = poster.postedConversations.values.first { it.title == "Vendor Bot" }
        assertEquals(BackgroundNotificationChannel.KEYWORD_ALERTS, objectImSnapshot.channel)
        assertNull(AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(objectImSnapshot))

        val conferenceSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.conferenceChatKey(conferenceId),
            notificationId = 2299,
            channel = BackgroundNotificationChannel.KEYWORD_ALERTS,
            title = "Ad-hoc Conference",
            deepLink = NotificationDeepLink(NotificationDestination.CONFERENCE_CHAT, conferenceId, "Ad-hoc Conference"),
            totalUnreadCount = 1,
            inboxLines = listOf("Alice: Urgent conference!"),
            latestLine = "Alice: Urgent conference!",
            latestTimestampMs = 6_000L,
        )
        assertNull(AndroidBackgroundNotificationPoster.resolveDirectReplyTarget(conferenceSnapshot))
        // Verify ConferenceChatEntry deep link destination matches CONFERENCE_CHAT
        val confEntry = ConferenceChatEntry(6L, conferenceId, peerId, "Alice", "Urgent conference!", false, 6_000L)
        assertEquals(conferenceId, confEntry.sessionId)

        // 5. Dispatching direct replies from keyword-escalated snapshots sends replies and marks conversations read
        val sentIms = mutableListOf<Pair<UUID, String>>()
        val sentGroups = mutableListOf<Pair<UUID, String>>()
        val markedImReads = mutableListOf<Pair<UUID, UUID?>>()
        val markedGroupReads = mutableListOf<UUID>()
        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { true },
            resolvePeerIdForSession = { sid -> if (sid == sessionOnlyId) resolvedPeerId else null },
            sendPrivateIm = { targetPeerId, text, _ -> sentIms += targetPeerId to text },
            sendGroupChat = { targetGroupId, text -> sentGroups += targetGroupId to text },
            onReplySent = { req ->
                val _ = manager.onDirectReplySent(req, senderName = "You", timestampMs = 7_000L)
            },
            onReplyDisconnected = { throw AssertionError("Should not disconnect") },
            markImRead = { targetPeerId, sid -> markedImReads += targetPeerId to sid },
            markGroupRead = { targetGroupId -> markedGroupReads += targetGroupId },
        )

        val imRequest = DirectReplyRequest(
            target = imTarget!!,
            replyText = "On it!",
            notificationId = imSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Sent(imRequest), dispatcher.dispatch(imRequest))

        val sessionImRequest = DirectReplyRequest(
            target = sessionImTarget!!,
            replyText = "Got your session IM!",
            notificationId = sessionImSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Sent(sessionImRequest), dispatcher.dispatch(sessionImRequest))

        val groupRequest = DirectReplyRequest(
            target = groupTarget!!,
            replyText = "Heading to the auction!",
            notificationId = groupSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Sent(groupRequest), dispatcher.dispatch(groupRequest))

        assertEquals(listOf(peerId to "On it!", resolvedPeerId to "Got your session IM!"), sentIms)
        assertEquals(listOf(groupId to "Heading to the auction!"), sentGroups)
        assertEquals(listOf(peerId to peerId, resolvedPeerId to sessionOnlyId), markedImReads)
        assertEquals(listOf(groupId), markedGroupReads)
    }

    // --- 5. Manifest & Component Wiring Contract ---

    @Test
    fun manifestAndNotificationBuildersWireNonExportedDirectReplyReceiverAndRemoteInput() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:name=".notifications.ChatDirectReplyReceiver""""))
        assertTrue(
            Regex(
                """<receiver[^>]*android:name="\.notifications\.ChatDirectReplyReceiver"[^>]*android:exported="false"""",
                setOf(RegexOption.DOT_MATCHES_ALL),
            ).containsMatchIn(manifest),
        )

        val receiverSource =
            resolveAppFile("src/main/kotlin/app/linkpoint/viewer/notifications/ChatDirectReplyReceiver.kt").readText()
        assertTrue(receiverSource.contains("""const val KEY_TEXT_REPLY = "key_direct_reply_text""""))
        assertTrue(receiverSource.contains("RemoteInput.Builder(KEY_TEXT_REPLY)"))
        assertTrue(receiverSource.contains("NotificationCompat.Action.SEMANTIC_ACTION_REPLY"))
        assertTrue(receiverSource.contains(".setShowsUserInterface(false)"))
        assertTrue(receiverSource.contains("PendingIntent.FLAG_MUTABLE"))
        assertTrue(receiverSource.contains("Intent(context, ChatDirectReplyReceiver::class.java)"))
        assertTrue(receiverSource.contains("RemoteInput.getResultsFromIntent(intent)"))
        assertTrue(receiverSource.contains("markImSessionRead("))
        assertTrue(receiverSource.contains("markGroupChatRead("))

        val managerSource =
            resolveAppFile("src/main/kotlin/app/linkpoint/viewer/BackgroundNotificationManager.kt")
                .readText()
        assertTrue(managerSource.contains("ChatDirectReply.buildReplyAction"))
        assertTrue(managerSource.contains("NotificationCompat.MessagingStyle"))
        assertTrue(managerSource.contains("reconnect = true"))
        assertTrue(managerSource.contains("RECONNECT_REQUEST_CODE_OFFSET = 300_000"))
        assertTrue(managerSource.contains(".setOnlyAlertOnce(onlyAlertOnce)"))
    }

    // --- 6. Reconnect Buffering, FIFO Flush, TTL Expiry, Capacity Eviction & Logout Clearing ---

    @Test
    fun dispatcherQueuesRepliesDuringReconnectAndResolvesNullPeerIdBeforeQueuing() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        var connected = false
        var reconnecting = true
        var throwOnSend = false
        val queuedCallbacks = mutableListOf<DirectReplyRequest>()
        val disconnectedCallbacks = mutableListOf<DirectReplyRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { connected },
            isReconnecting = { reconnecting },
            resolvePeerIdForSession = { sid -> if (sid == sessionId) peerId else null },
            sendPrivateIm = { _, _, _ -> if (throwOnSend) throw IllegalStateException("Reconnecting") },
            sendGroupChat = { _, _ -> if (throwOnSend) throw IllegalStateException("Reconnecting") },
            onReplySent = { throw AssertionError("Should not mark sent while reconnecting") },
            onReplyBuffered = { queuedCallbacks += it },
            onReplyDisconnected = { disconnectedCallbacks += it },
        )

        // Private IM with null peerId resolves peerId before queuing so reconnect does not lose recipient.
        val sessionOnlyIm = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = null, sessionId = sessionId, peerName = "Alice"),
            replyText = "Hold on, reconnecting!",
            notificationId = 5100,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val expectedResolvedIm = sessionOnlyIm.copy(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
        )
        assertEquals(DirectReplyOutcome.Queued(expectedResolvedIm), dispatcher.dispatch(sessionOnlyIm))
        assertEquals(listOf(expectedResolvedIm), queuedCallbacks)
        assertTrue(disconnectedCallbacks.isEmpty())

        // Mid-send race: isConnected() was true, sendGroupChat throws IllegalStateException while reconnecting.
        connected = true
        throwOnSend = true
        val groupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Mid-send reconnect race",
            notificationId = 5101,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Queued(groupRequest), dispatcher.dispatch(groupRequest))
        assertEquals(listOf(expectedResolvedIm, groupRequest), queuedCallbacks)
        assertTrue(disconnectedCallbacks.isEmpty())

        // Once reconnect is no longer active, IllegalStateException falls back to Disconnected.
        reconnecting = false
        assertEquals(DirectReplyOutcome.Disconnected(groupRequest), dispatcher.dispatch(groupRequest))
        assertEquals(listOf(groupRequest), disconnectedCallbacks)
    }

    @Test
    fun managerBuffersDuringReconnectClearsSpinnerSilentlyAndFlushesFifoOnConnected() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val sessionState = MutableStateFlow(ConnectionState.RECONNECTING)
        val autoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.Idle)
        var nowMs = 10_000L
        val sentOrder = mutableListOf<String>()
        val markedImReads = mutableListOf<Pair<UUID, UUID?>>()
        val markedGroupReads = mutableListOf<UUID>()

        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            autoReconnectState = autoReconnectState,
            sessionStateFlow = sessionState,
            sendPrivateIm = { pid, text, _ -> sentOrder += "im:$pid:$text" },
            sendGroupChat = { gid, text -> sentOrder += "group:$gid:$text" },
            markImRead = { pid, sid -> markedImReads += pid to sid },
            markGroupRead = { gid -> markedGroupReads += gid },
        )
        manager.start()

        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        manager.onIncomingChatEntry(
            ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Are you there?", 1, sessionId, false, 9_000L),
        )
        val aliceSnapshot = poster.postedConversations.values.first { it.title == "Alice" }
        val postsBeforeEnqueue = poster.postedOnlyAlertOnce.size

        val imReply = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "First reply",
            notificationId = aliceSnapshot.notificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val groupReply = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Second reply",
            notificationId = 5201,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        manager.enqueuePendingDirectReply(imReply, senderName = "You", enqueuedAtMs = nowMs)
        // Enqueue re-posts tracked conversation with onlyAlertOnce = true to clear the inline reply spinner.
        assertEquals(postsBeforeEnqueue + 1, poster.postedOnlyAlertOnce.size)
        assertEquals(aliceSnapshot.notificationId to true, poster.postedOnlyAlertOnce.last())

        nowMs += 1_000L
        manager.enqueuePendingDirectReply(groupReply, senderName = "You", enqueuedAtMs = nowMs)
        assertEquals(2, manager.pendingDirectReplyCount())
        assertTrue(sentOrder.isEmpty())
        assertTrue(poster.disconnectedFailures.isEmpty())

        // Preserving pending replies across reconnect cleanup keeps them queued until CONNECTED.
        manager.cancelAllBackgroundNotifications(clearPendingReplies = false)
        assertEquals(2, manager.pendingDirectReplyCount())

        // Transitioning to CONNECTED flushes in strict FIFO order, advances read cursors, and posts sent updates.
        nowMs += 2_000L
        sessionState.value = ConnectionState.CONNECTED
        assertEquals(0, manager.pendingDirectReplyCount())
        assertEquals(
            listOf("im:$peerId:First reply", "group:$groupId:Second reply"),
            sentOrder,
        )
        assertEquals(listOf(peerId to sessionId), markedImReads)
        assertEquals(listOf(groupId), markedGroupReads)
        assertTrue(poster.disconnectedFailures.isEmpty())
        assertEquals(2, poster.sentUpdates.size)
        assertEquals(imReply, poster.sentUpdates[0].first)
        assertEquals(groupReply, poster.sentUpdates[1].first)
    }

    @Test
    fun managerFailsQueuedRepliesOnTtlExpiryReconnectExhaustionAndTerminalDisconnect() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val sessionState = MutableStateFlow(ConnectionState.RECONNECTING)
        val autoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.Scheduled(1, 10, 2_000L))
        var nowMs = 1_000L
        val sentTexts = mutableListOf<String>()

        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            autoReconnectState = autoReconnectState,
            sessionStateFlow = sessionState,
            sendPrivateIm = { _, text, _ -> sentTexts += text },
            sendGroupChat = { _, text -> sentTexts += text },
            markImRead = { _, _ -> },
            markGroupRead = {},
        )
        manager.start()

        val peerId = UUID.randomUUID()
        val staleReply = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, null, "Alice"),
            replyText = "Expired reply",
            notificationId = 5300,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        manager.enqueuePendingDirectReply(staleReply, enqueuedAtMs = nowMs)

        // Advance past 60s TTL; reconnecting to CONNECTED fails the stale reply instead of sending it.
        nowMs += BackgroundNotificationManager.PENDING_DIRECT_REPLY_TTL_MS + 1L
        sessionState.value = ConnectionState.CONNECTED
        assertTrue(sentTexts.isEmpty())
        assertEquals(listOf(staleReply), poster.disconnectedFailures)
        assertEquals(0, manager.pendingDirectReplyCount())

        // AutoReconnectState.Exhausted fails queued replies.
        sessionState.value = ConnectionState.DISCONNECTED
        autoReconnectState.value = AutoReconnectState.Attempting(10, 10)
        val exhaustedReply = staleReply.copy(replyText = "Exhausted reply", notificationId = 5301)
        manager.enqueuePendingDirectReply(exhaustedReply, enqueuedAtMs = nowMs)
        autoReconnectState.value = AutoReconnectState.Exhausted(10)
        assertEquals(listOf(staleReply, exhaustedReply), poster.disconnectedFailures)
        assertEquals(0, manager.pendingDirectReplyCount())

        // Terminal disconnect (DISCONNECTED with Idle auto-reconnect) fails queued replies.
        sessionState.value = ConnectionState.RECONNECTING
        autoReconnectState.value = AutoReconnectState.Idle
        val terminalReply = staleReply.copy(replyText = "Terminal disconnect reply", notificationId = 5302)
        manager.enqueuePendingDirectReply(terminalReply, enqueuedAtMs = nowMs)
        sessionState.value = ConnectionState.DISCONNECTED
        assertEquals(listOf(staleReply, exhaustedReply, terminalReply), poster.disconnectedFailures)
        assertEquals(0, manager.pendingDirectReplyCount())
    }

    @Test
    fun managerEnforcesQueueCapacityEvictionAndHandlesMidFlushFailure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val sessionState = MutableStateFlow(ConnectionState.RECONNECTING)
        val autoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.Idle)
        val nowMs = 5_000L
        var throwOnSend = false
        val sentTexts = mutableListOf<String>()

        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { nowMs },
            autoReconnectState = autoReconnectState,
            sessionStateFlow = sessionState,
            sendPrivateIm = { _, text, _ ->
                if (throwOnSend) throw IllegalStateException("Disconnected mid-flush")
                sentTexts += text
            },
            sendGroupChat = { _, text ->
                if (throwOnSend) throw IllegalStateException("Disconnected mid-flush")
                sentTexts += text
            },
            markImRead = { _, _ -> },
            markGroupRead = {},
        )
        manager.start()

        val peerId = UUID.randomUUID()
        val requests = (1..18).map { idx ->
            DirectReplyRequest(
                target = DirectReplyTarget.PrivateIm(peerId, null, "Alice"),
                replyText = "Msg #$idx",
                notificationId = 5400 + idx,
                channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            )
        }
        for (req in requests) {
            manager.enqueuePendingDirectReply(req, enqueuedAtMs = nowMs)
        }

        // Queue is bounded to 16; oldest 2 entries were evicted with disconnected failure alerts.
        assertEquals(BackgroundNotificationManager.MAX_PENDING_DIRECT_REPLIES, manager.pendingDirectReplyCount())
        assertEquals(listOf(requests[0], requests[1]), poster.disconnectedFailures)

        // Flushing on CONNECTED sends the remaining 16 entries in FIFO order.
        sessionState.value = ConnectionState.CONNECTED
        assertEquals((3..18).map { "Msg #$it" }, sentTexts)
        assertEquals(0, manager.pendingDirectReplyCount())

        // Mid-flush IllegalStateException after reconnect stops posts disconnected alert instead of dropping.
        sessionState.value = ConnectionState.RECONNECTING
        val raceReply = requests[0].copy(replyText = "Mid-flush fail", notificationId = 5500)
        manager.enqueuePendingDirectReply(raceReply, enqueuedAtMs = nowMs)
        throwOnSend = true
        sessionState.value = ConnectionState.CONNECTED
        assertEquals(listOf(requests[0], requests[1], raceReply), poster.disconnectedFailures)
        assertEquals(0, manager.pendingDirectReplyCount())
    }

    @Test
    fun managerClearsPendingRepliesSilentlyOnExplicitLogout() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val sessionState = MutableStateFlow(ConnectionState.RECONNECTING)
        val autoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.Scheduled(1, 10, 2_000L))
        val sentTexts = mutableListOf<String>()

        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 1_000L },
            autoReconnectState = autoReconnectState,
            sessionStateFlow = sessionState,
            sendPrivateIm = { _, text, _ -> sentTexts += text },
            sendGroupChat = { _, text -> sentTexts += text },
            markImRead = { _, _ -> },
            markGroupRead = {},
        )
        manager.start()

        val peerId = UUID.randomUUID()
        val logoutReply = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, null, "Alice"),
            replyText = "Never send after logout",
            notificationId = 5600,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        manager.enqueuePendingDirectReply(logoutReply, enqueuedAtMs = 1_000L)
        assertEquals(1, manager.pendingDirectReplyCount())

        // Explicit logout cancels notifications and clears pending replies silently (no error alerts).
        manager.cancelAllBackgroundNotifications(clearPendingReplies = true)
        assertEquals(0, manager.pendingDirectReplyCount())
        assertTrue(poster.disconnectedFailures.isEmpty())

        // LOGGING_OUT state also clears any queued reply silently without posting error alerts.
        manager.enqueuePendingDirectReply(logoutReply, enqueuedAtMs = 1_000L)
        sessionState.value = ConnectionState.LOGGING_OUT
        assertEquals(0, manager.pendingDirectReplyCount())
        assertTrue(poster.disconnectedFailures.isEmpty())

        // Subsequent CONNECTED does not send anything that was cleared.
        sessionState.value = ConnectionState.CONNECTED
        assertTrue(sentTexts.isEmpty())
    }

    // --- 7. Reconnect Outbound Queueing for Notification Direct Replies ---

    @Test
    fun dispatcherQueuesPrivateImAndGroupRepliesWhileReconnectingAndPostsQueuedConfirmation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val poster = DirectReplyRecordingPoster()
        val manager = BackgroundNotificationManager(
            session = session,
            scope = scope,
            appInForeground = MutableStateFlow(false),
            notifyPrivateIm = MutableStateFlow(true),
            notifyGroupChat = MutableStateFlow(true),
            notifyLocalChat = MutableStateFlow(false),
            notifyWorldAlerts = MutableStateFlow(true),
            poster = poster,
            clock = { 5_000L },
        )
        val queue = app.linkpoint.core.OutboundChatQueue(maxItems = 2, clock = { 5_000L })

        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val markedImReads = mutableListOf<Pair<UUID, UUID?>>()
        val markedGroupReads = mutableListOf<UUID>()
        val disconnected = mutableListOf<DirectReplyRequest>()

        manager.onIncomingChatEntry(
            entry = ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Walking out of Wi-Fi?", 1, sessionId, false, 1000L),
        )
        val aliceNotifId = poster.postedConversations.values.first { it.title == "Alice" }.notificationId

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { false },
            resolvePeerIdForSession = { sid -> if (sid == sessionId) peerId else null },
            sendPrivateIm = { _, _, _ -> throw AssertionError("Must not send directly while reconnecting") },
            sendGroupChat = { _, _ -> throw AssertionError("Must not send directly while reconnecting") },
            onReplySent = { throw AssertionError("Must not mark sent while reconnecting") },
            onReplyDisconnected = { disconnected += it },
            markImRead = { pid, sid -> markedImReads += pid to sid },
            markGroupRead = { gid -> markedGroupReads += gid },
            canQueueWhileReconnecting = { true },
            enqueuePrivateIm = { pid, text, name, sid ->
                queue.enqueue(app.linkpoint.core.OutboundChatTarget.PrivateIm(pid, name, sid), text)?.clientId
            },
            enqueueGroupChat = { gid, text, name ->
                queue.enqueue(app.linkpoint.core.OutboundChatTarget.GroupChat(gid, name), text)?.clientId
            },
            onReplyQueued = { req, _ ->
                manager.onDirectReplyQueued(req, senderName = "You", timestampMs = 5_000L)
            },
        )

        val imRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "On 5G in a sec!",
            notificationId = aliceNotifId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val imOutcome = dispatcher.dispatch(imRequest)
        assertTrue(imOutcome is DirectReplyOutcome.Queued)
        assertEquals(listOf(peerId to sessionId), markedImReads)
        assertEquals(1, poster.queuedUpdates.size)
        assertEquals(imRequest, poster.queuedUpdates[0].first)
        assertNull(poster.latestSummary)

        val groupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Still here!",
            notificationId = 4500,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val groupOutcome = dispatcher.dispatch(groupRequest)
        assertTrue(groupOutcome is DirectReplyOutcome.Queued)
        assertEquals(listOf(groupId), markedGroupReads)
        assertEquals(2, queue.pendingMessages.value.size)

        // Third reply exceeds maxItems=2 -> falls back to Disconnected cleanly.
        val overflowRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Overflow message",
            notificationId = 4501,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.Disconnected(overflowRequest), dispatcher.dispatch(overflowRequest))
        assertEquals(listOf(overflowRequest), disconnected)
    }

    @Test
    fun parseExtrasDoesNotFallBackToUnversionedChannelIdsAndTargetMapsToNotificationChannel() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val parsedIm = ChatDirectReply.parseExtras(
            targetType = ChatDirectReply.TYPE_PRIVATE_IM,
            peerId = peerId.toString(),
            sessionId = null,
            groupId = null,
            conversationTitle = "Alice",
            notificationId = 2100,
            channelId = null,
            groupKey = null,
            rawReplyText = "Hello",
        )
        assertNotNull(parsedIm)
        assertEquals("", parsedIm!!.channelId)
        assertEquals(BackgroundNotificationChannel.PRIVATE_IM, parsedIm.target.toNotificationChannel())

        val parsedGroup = ChatDirectReply.parseExtras(
            targetType = ChatDirectReply.TYPE_GROUP_CHAT,
            peerId = null,
            sessionId = null,
            groupId = groupId.toString(),
            conversationTitle = "Builders",
            notificationId = 2101,
            channelId = "   ",
            groupKey = null,
            rawReplyText = "Hey group",
        )
        assertNotNull(parsedGroup)
        assertEquals("", parsedGroup!!.channelId)
        assertEquals(BackgroundNotificationChannel.GROUP_CHAT, parsedGroup.target.toNotificationChannel())
    }

    // --- 7. Session-Scoped Direct Replies (Grid & Account Isolation) ---

    @Test
    fun extrasRoundTripPreservesNormalizedGridKeyAndAccountId() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        val target = DirectReplyTarget.PrivateIm(peerId, sessionId, "Alice")

        val extras = ChatDirectReply.toExtrasMap(
            target = target,
            notificationId = 2200,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "  AGNI ",
            accountId = accountId,
        )
        assertEquals("agni", extras[ChatDirectReply.EXTRA_GRID_KEY])
        assertEquals(accountId.toString(), extras[ChatDirectReply.EXTRA_ACCOUNT_ID])

        val parsed = ChatDirectReply.parseExtras(
            targetType = extras[ChatDirectReply.EXTRA_TARGET_TYPE] as? String,
            peerId = extras[ChatDirectReply.EXTRA_PEER_ID] as? String,
            sessionId = extras[ChatDirectReply.EXTRA_SESSION_ID] as? String,
            groupId = extras[ChatDirectReply.EXTRA_GROUP_ID] as? String,
            conversationTitle = extras[ChatDirectReply.EXTRA_CONVERSATION_TITLE] as? String,
            notificationId = extras[ChatDirectReply.EXTRA_NOTIFICATION_ID] as Int,
            channelId = extras[ChatDirectReply.EXTRA_CHANNEL_ID] as? String,
            groupKey = extras[ChatDirectReply.EXTRA_GROUP_KEY] as? String,
            rawReplyText = "Hello!",
            gridKey = extras[ChatDirectReply.EXTRA_GRID_KEY] as? String,
            accountId = extras[ChatDirectReply.EXTRA_ACCOUNT_ID] as? String,
        )
        assertNotNull(parsed)
        assertEquals("agni", parsed!!.gridKey)
        assertEquals(accountId, parsed.accountId)
        assertEquals(DirectReplySessionScope("agni", accountId), parsed.sessionScope)
    }

    @Test
    fun dispatcherRejectsCrossGridCrossAccountAndUnscopedRepliesWithoutSendingOrQueueing() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val accountA = UUID.randomUUID()
        val accountB = UUID.randomUUID()

        var connected = true
        var canQueue = false
        var activeScope: DirectReplySessionScope? = DirectReplySessionScope("aditi", accountB)
        val sentIms = mutableListOf<String>()
        val sentGroups = mutableListOf<String>()
        val queuedIms = mutableListOf<String>()
        val queuedGroups = mutableListOf<String>()
        val markedRead = mutableListOf<UUID>()
        val staleCallbacks = mutableListOf<DirectReplyRequest>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { connected },
            resolvePeerIdForSession = { peerId },
            sendPrivateIm = { _, text, _ -> sentIms += text },
            sendGroupChat = { _, text -> sentGroups += text },
            onReplySent = { throw AssertionError("Stale reply must never report Sent") },
            onReplyDisconnected = { throw AssertionError("Active stale reply should invoke stale callback") },
            markImRead = { pid, _ -> markedRead += pid },
            markGroupRead = { gid -> markedRead += gid },
            canQueueWhileReconnecting = { canQueue },
            enqueuePrivateIm = { _, text, _, _ ->
                queuedIms += text
                "queued-im"
            },
            enqueueGroupChat = { _, text, _ ->
                queuedGroups += text
                "queued-group"
            },
            onReplyQueued = { _, _ -> throw AssertionError("Stale reply must never report Queued") },
            activeSessionScope = { activeScope },
            onReplyStaleSession = { staleCallbacks += it },
        )

        // 1. Cross-grid reply while connected to Grid B
        val crossGridRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, peerId, "Alice"),
            replyText = "Still on Grid A?",
            notificationId = 4600,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountB,
        )
        assertEquals(DirectReplyOutcome.StaleSession(crossGridRequest), dispatcher.dispatch(crossGridRequest))

        // 2. Cross-account reply on the same grid while connected
        val crossAccountRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId, "Builders"),
            replyText = "Wrong account",
            notificationId = 4601,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "aditi",
            accountId = accountA,
        )
        assertEquals(DirectReplyOutcome.StaleSession(crossAccountRequest), dispatcher.dispatch(crossAccountRequest))

        // 3. Legacy broadcast missing grid/account scope while connected
        val legacyUnscopedRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, peerId, "Alice"),
            replyText = "Legacy broadcast",
            notificationId = 4602,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        assertEquals(DirectReplyOutcome.StaleSession(legacyUnscopedRequest), dispatcher.dispatch(legacyUnscopedRequest))

        // 4. Cross-grid reply while reconnecting on Grid B must NOT enqueue
        connected = false
        canQueue = true
        assertEquals(DirectReplyOutcome.StaleSession(crossGridRequest), dispatcher.dispatch(crossGridRequest))

        // 5. Unverifiable live scope while reconnecting must NOT enqueue
        activeScope = null
        val matchingGridRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId, "Builders"),
            replyText = "Cannot verify session",
            notificationId = 4603,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "aditi",
            accountId = accountB,
        )
        assertEquals(DirectReplyOutcome.StaleSession(matchingGridRequest), dispatcher.dispatch(matchingGridRequest))

        assertTrue(sentIms.isEmpty())
        assertTrue(sentGroups.isEmpty())
        assertTrue(queuedIms.isEmpty())
        assertTrue(queuedGroups.isEmpty())
        assertTrue(markedRead.isEmpty())
        assertEquals(5, staleCallbacks.size)
    }

    @Test
    fun dispatcherAllowsMatchingNormalizedScopeForSendAndReconnectQueueing() {
        val peerId = UUID.randomUUID()
        val accountId = UUID.randomUUID()
        var connected = true
        var canQueue = false
        val sentIms = mutableListOf<String>()
        val queuedIms = mutableListOf<String>()

        val dispatcher = ChatDirectReplyDispatcher(
            isConnected = { connected },
            resolvePeerIdForSession = { peerId },
            sendPrivateIm = { _, text, _ -> sentIms += text },
            sendGroupChat = { _, _ -> },
            onReplySent = {},
            onReplyDisconnected = { throw AssertionError("Matching scope should not disconnect") },
            canQueueWhileReconnecting = { canQueue },
            enqueuePrivateIm = { _, text, _, _ ->
                queuedIms += text
                "q-1"
            },
            onReplyQueued = { _, _ -> },
            activeSessionScope = { DirectReplySessionScope("  AGNI ", accountId) },
            onReplyStaleSession = { throw AssertionError("Matching scope must not trigger stale session") },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId, peerId, "Alice"),
            replyText = "Same grid reply",
            notificationId = 4700,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            gridKey = "agni",
            accountId = accountId,
        )
        assertEquals(DirectReplyOutcome.Sent(request), dispatcher.dispatch(request))
        assertEquals(listOf("Same grid reply"), sentIms)

        connected = false
        canQueue = true
        val queuedRequest = request.copy(replyText = "Queued while reconnecting")
        assertEquals(DirectReplyOutcome.Queued(queuedRequest, "q-1"), dispatcher.dispatch(queuedRequest))
        assertEquals(listOf("Queued while reconnecting"), queuedIms)
    }
}
