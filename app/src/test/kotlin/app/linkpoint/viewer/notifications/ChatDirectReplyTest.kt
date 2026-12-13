package app.linkpoint.viewer.notifications

import android.app.PendingIntent
import android.os.Build
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BackgroundNotificationPoster
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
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
    val postedOnlyAlertOnce = mutableListOf<Boolean>()
    var latestSummary: UnreadSummarySnapshot? = null
    val sentUpdates = mutableListOf<Triple<DirectReplyRequest, String, Long>>()
    val disconnectedFailures = mutableListOf<DirectReplyRequest>()
    val cancelled = mutableListOf<Int>()

    override fun ensureChannelsRegistered() = Unit

    override fun postConversation(snapshot: UnreadConversationSnapshot, onlyAlertOnce: Boolean) {
        postedConversations[snapshot.notificationId] = snapshot
        postedOnlyAlertOnce += onlyAlertOnce
    }

    override fun postSummary(snapshot: UnreadSummarySnapshot) {
        latestSummary = snapshot
    }

    override fun cancel(notificationId: Int) {
        postedConversations.remove(notificationId)
        cancelled += notificationId
    }

    override fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) {
        sentUpdates += Triple(request, senderName, timestampMs)
    }

    override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
        disconnectedFailures += request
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
    fun managerAppendsDirectReplyWithoutInflatingUnreadCountAndPostsDisconnectedFailure() {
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

        manager.onIncomingChatEntry(
            entry = ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Hey, are you free?", 1, sessionId, false, 1000L),
        )
        val initialSnapshot = poster.postedConversations.values.single()
        assertEquals(1, initialSnapshot.totalUnreadCount)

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
        // Unread count remains 1 (outgoing reply does not inflate unread badge).
        assertEquals(1, updatedSnapshot!!.totalUnreadCount)
        assertEquals(2, updatedSnapshot.messages.size)
        assertFalse(updatedSnapshot.messages[0].outgoing)
        assertTrue(updatedSnapshot.messages[1].outgoing)
        assertEquals("Yes, jumping in now!", updatedSnapshot.messages[1].text)
        assertEquals("You: Yes, jumping in now!", updatedSnapshot.latestLine)
        // Initial incoming IM alerts audibly; inline direct reply update posts silently.
        assertEquals(listOf(false, true), poster.postedOnlyAlertOnce)

        // Disconnected failure delegates to poster.postDirectReplyDisconnected
        manager.onDirectReplyDisconnected(replyRequest)
        assertEquals(listOf(replyRequest), poster.disconnectedFailures)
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

        val managerSource =
            resolveAppFile("src/main/kotlin/app/linkpoint/viewer/BackgroundNotificationManager.kt")
                .readText()
        assertTrue(managerSource.contains("ChatDirectReply.buildReplyAction"))
        assertTrue(managerSource.contains("NotificationCompat.MessagingStyle"))
        assertTrue(managerSource.contains("reconnect = true"))
    }
}
