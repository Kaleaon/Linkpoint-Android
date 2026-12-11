package app.linkpoint.viewer.notifications

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContextWrapper
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingNotificationPoster(
    var allowed: Boolean = true,
) : NotificationPoster {
    var channelsEnsuredCount = 0
    val postedConversations = LinkedHashMap<Int, ConversationNotificationSpec>()
    val postedSummaries = LinkedHashMap<Int, SummaryNotificationSpec>()
    val postHistory = mutableListOf<Int>()
    val cancelled = mutableListOf<Int>()

    override fun canPostNotifications(): Boolean = allowed

    override fun ensureChannels() {
        channelsEnsuredCount++
    }

    override fun postConversation(spec: ConversationNotificationSpec) {
        if (!allowed) return
        postedConversations[spec.notificationId] = spec
        postHistory += spec.notificationId
    }

    override fun postSummary(spec: SummaryNotificationSpec) {
        if (!allowed) return
        postedSummaries[spec.notificationId] = spec
        postHistory += spec.notificationId
    }

    override fun cancel(notificationId: Int) {
        postedConversations.remove(notificationId)
        postedSummaries.remove(notificationId)
        cancelled += notificationId
    }
}

class BackgroundChatNotificationsTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    // --- 1. Channel Definitions ---

    @Test
    fun channelDefinitionsExposeLocalGroupAndPrivateImChannelsWithExpectedDefaults() {
        val specs = ChatNotificationChannelManager.defaultSpecs()
        assertEquals(3, specs.size)

        val ids = specs.map { it.channelId }.toSet()
        assertEquals(setOf("localChat", "groupChat", "privateIM"), ids)

        val local = specs.first { it.channelId == "localChat" }
        assertEquals(NotificationManager.IMPORTANCE_LOW, local.importance)
        assertFalse(local.showBadge)
        assertFalse(local.enableVibration)
        assertTrue(local.name.isNotBlank())
        assertTrue(local.description.isNotBlank())

        val group = specs.first { it.channelId == "groupChat" }
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, group.importance)
        assertTrue(group.showBadge)
        assertTrue(group.enableVibration)
        assertTrue(group.name.isNotBlank())
        assertTrue(group.description.isNotBlank())

        val im = specs.first { it.channelId == "privateIM" }
        assertEquals(NotificationManager.IMPORTANCE_HIGH, im.importance)
        assertTrue(im.showBadge)
        assertTrue(im.enableVibration)
        assertTrue(im.name.isNotBlank())
        assertTrue(im.description.isNotBlank())

        // Distinct group keys and summary IDs (none colliding with foreground service IDs 1..3).
        val groupKeys = ChatNotificationChannel.entries.map { it.groupKey }.toSet()
        val summaryIds = ChatNotificationChannel.entries.map { it.summaryNotificationId }.toSet()
        assertEquals(3, groupKeys.size)
        assertEquals(3, summaryIds.size)
        assertTrue(summaryIds.all { it > 1000 })

        assertEquals(ChatNotificationChannel.LOCAL_CHAT, ChatNotificationChannel.byChannelId("localChat"))
        assertEquals(ChatNotificationChannel.GROUP_CHAT, ChatNotificationChannel.byChannelId("groupChat"))
        assertEquals(ChatNotificationChannel.PRIVATE_IM, ChatNotificationChannel.byChannelId("privateIM"))
        assertNull(ChatNotificationChannel.byChannelId("unknown"))
    }

    // --- 2. Unread Aggregation, Visibility & Clearing ---

    @Test
    fun unreadTrackerSuppressesVisibleConversationAndTracksNonVisibleOnes() {
        val tracker = UnreadNotificationTracker()
        val aliceId = UUID.randomUUID()
        val aliceSession = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val bobSession = UUID.randomUUID()
        val aliceKey = ConversationKey.PrivateIm(aliceId, aliceSession)
        val bobKey = ConversationKey.PrivateIm(bobId, bobSession)

        // Foreground + actively viewing Alice's IM -> Alice is suppressed, Bob is tracked.
        tracker.setAppInForeground(true)
        tracker.setActiveChatView(ActiveChatView.PrivateIm(aliceId, aliceSession))

        assertTrue(tracker.isConversationVisible(aliceKey))
        assertFalse(tracker.isConversationVisible(bobKey))

        assertFalse(
            tracker.recordIncomingMessage(aliceKey, "Alice", "Alice", "Hey there", 1000L),
        )
        assertEquals(0, tracker.unreadCountFor(aliceKey))

        assertTrue(
            tracker.recordIncomingMessage(bobKey, "Bob", "Bob", "Are you free?", 1100L),
        )
        assertEquals(1, tracker.unreadCountFor(bobKey))
        assertEquals(1, tracker.totalUnreadCount.value)

        // Backgrounding makes even Alice's conversation non-visible so new IMs accumulate.
        tracker.setAppInForeground(false)
        assertFalse(tracker.isConversationVisible(aliceKey))
        assertTrue(
            tracker.recordIncomingMessage(aliceKey, "Alice", "Alice", "Ping while away", 1200L),
        )
        assertEquals(1, tracker.unreadCountFor(aliceKey))
        assertEquals(2, tracker.totalUnreadCount.value)

        // Returning to foreground while still on Alice's IM clears Alice automatically, keeping Bob.
        val plansOnResume = tracker.setAppInForeground(true)
        assertEquals(1, plansOnResume.size)
        assertEquals(0, tracker.unreadCountFor(aliceKey))
        assertEquals(1, tracker.unreadCountFor(bobKey))
        assertTrue(aliceKey.notificationId in plansOnResume.first().cancelledNotificationIds)
        assertNotNull(plansOnResume.first().summary)

        // Switching active view to Bob clears Bob and cancels the PRIVATE_IM summary.
        val plansOnOpenBob = tracker.setActiveChatView(ActiveChatView.PrivateIm(bobId, bobSession))
        assertEquals(1, plansOnOpenBob.size)
        assertEquals(0, tracker.unreadCountFor(bobKey))
        assertEquals(0, tracker.totalUnreadCount.value)
        assertNull(plansOnOpenBob.first().summary)
        assertTrue(bobKey.notificationId in plansOnOpenBob.first().cancelledNotificationIds)
        assertTrue(
            ChatNotificationChannel.PRIVATE_IM.summaryNotificationId in plansOnOpenBob.first().cancelledNotificationIds,
        )
    }

    @Test
    fun unreadTrackerCapsRecentLinesWhilePreservingExactTotalCount() {
        val tracker = UnreadNotificationTracker(maxRecentMessagesPerConversation = 3)
        tracker.setAppInForeground(false)

        for (i in 1..5) {
            tracker.recordIncomingMessage(
                key = ConversationKey.LocalChat,
                conversationTitle = "Local Chat",
                senderName = "Resident$i",
                text = "Message $i",
                timestampMs = i * 1000L,
            )
        }

        assertEquals(5, tracker.unreadCountFor(ConversationKey.LocalChat))
        val plan = tracker.buildChannelPlan(ChatNotificationChannel.LOCAL_CHAT)
        assertEquals(1, plan.conversations.size)
        val spec = plan.conversations.first()
        assertEquals(5, spec.unreadCount)
        assertEquals(
            listOf("Resident3: Message 3", "Resident4: Message 4", "Resident5: Message 5"),
            spec.inboxLines,
        )
        assertEquals("Resident5: Message 5", spec.previewText)
    }

    // --- 3. Notification Grouping Logic ---

    @Test
    fun groupingBuildsPerConversationAndSummaryNotificationsAcrossChannels() {
        val tracker = UnreadNotificationTracker()
        tracker.setAppInForeground(false)

        val aliceId = UUID.randomUUID()
        val aliceSid = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val bobSid = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        tracker.recordIncomingMessage(
            ConversationKey.PrivateIm(aliceId, aliceSid),
            "Alice",
            "Alice",
            "Hi from Alice",
            1000L,
        )
        tracker.recordIncomingMessage(
            ConversationKey.PrivateIm(bobId, bobSid),
            "Bob",
            "Bob",
            "Hi from Bob",
            2000L,
        )
        tracker.recordIncomingMessage(
            ConversationKey.GroupChat(groupId),
            "Builders Brewery",
            "Host",
            "[Notice] Class starts now",
            3000L,
            isGroupNotice = true,
        )

        // PRIVATE_IM plan: 2 conversations + 1 summary deep-linking to MessagesList.
        val imPlan = tracker.buildChannelPlan(ChatNotificationChannel.PRIVATE_IM)
        assertEquals(2, imPlan.conversations.size)
        assertEquals("Bob", imPlan.conversations[0].title) // sorted newest first
        assertEquals("Alice", imPlan.conversations[1].title)
        assertNotEquals(imPlan.conversations[0].notificationId, imPlan.conversations[1].notificationId)

        val imSummary = imPlan.summary
        assertNotNull(imSummary)
        assertEquals(ChatNotificationChannel.PRIVATE_IM.summaryNotificationId, imSummary!!.notificationId)
        assertEquals(2, imSummary.conversationCount)
        assertEquals(2, imSummary.totalUnreadCount)
        assertEquals(ChatDeepLinkTarget.MessagesList, imSummary.deepLinkTarget)

        // GROUP_CHAT plan: 1 group with notice -> summary deep-links directly to that group with showNotices = true.
        val groupPlan = tracker.buildChannelPlan(ChatNotificationChannel.GROUP_CHAT)
        assertEquals(1, groupPlan.conversations.size)
        val groupTarget = groupPlan.conversations.first().deepLinkTarget as ChatDeepLinkTarget.GroupChat
        assertEquals(groupId, groupTarget.groupId)
        assertEquals("Builders Brewery", groupTarget.groupName)
        assertTrue(groupTarget.showNotices)
        assertEquals(groupTarget, groupPlan.summary?.deepLinkTarget)

        // clearAll returns all active conversation IDs plus all channel summary IDs.
        val cancelled = tracker.clearAll()
        assertTrue(ConversationKey.PrivateIm(aliceId, aliceSid).notificationId in cancelled)
        assertTrue(ConversationKey.PrivateIm(bobId, bobSid).notificationId in cancelled)
        assertTrue(ConversationKey.GroupChat(groupId).notificationId in cancelled)
        for (ch in ChatNotificationChannel.entries) {
            assertTrue(ch.summaryNotificationId in cancelled)
        }
        assertEquals(0, tracker.totalUnreadCount.value)
    }

    // --- 4. Deep-Link Intent Extras & Routing ---

    @Test
    fun deepLinkExtrasRoundTripAllConversationTypesAndHandleMalformedInput() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        // Local chat
        val localExtras = ChatNotificationDeepLink.toExtrasMap(ChatDeepLinkTarget.LocalChat)
        assertEquals(
            ChatDeepLinkTarget.LocalChat,
            ChatNotificationDeepLink.parseExtras(
                type = localExtras[ChatNotificationDeepLink.EXTRA_CHAT_TYPE] as? String,
                targetId = null,
                sessionId = null,
                targetName = null,
            ),
        )

        // Private IM
        val imTarget = ChatDeepLinkTarget.PrivateIm(peerId, sessionId, "Alice Resident")
        val imExtras = ChatNotificationDeepLink.toExtrasMap(imTarget)
        assertEquals(
            imTarget,
            ChatNotificationDeepLink.parseExtras(
                type = imExtras[ChatNotificationDeepLink.EXTRA_CHAT_TYPE] as? String,
                targetId = imExtras[ChatNotificationDeepLink.EXTRA_TARGET_ID] as? String,
                sessionId = imExtras[ChatNotificationDeepLink.EXTRA_SESSION_ID] as? String,
                targetName = imExtras[ChatNotificationDeepLink.EXTRA_TARGET_NAME] as? String,
            ),
        )

        // Group chat with notices expanded
        val groupTarget = ChatDeepLinkTarget.GroupChat(groupId, "Builders Brewery", showNotices = true)
        val groupExtras = ChatNotificationDeepLink.toExtrasMap(groupTarget)
        assertEquals(
            groupTarget,
            ChatNotificationDeepLink.parseExtras(
                type = groupExtras[ChatNotificationDeepLink.EXTRA_CHAT_TYPE] as? String,
                targetId = groupExtras[ChatNotificationDeepLink.EXTRA_TARGET_ID] as? String,
                sessionId = null,
                targetName = groupExtras[ChatNotificationDeepLink.EXTRA_TARGET_NAME] as? String,
                showNotices = groupExtras[ChatNotificationDeepLink.EXTRA_SHOW_GROUP_NOTICES] as? Boolean ?: false,
            ),
        )

        // Malformed UUIDs degrade safely to list tabs rather than throwing.
        assertEquals(
            ChatDeepLinkTarget.MessagesList,
            ChatNotificationDeepLink.parseExtras(
                type = ChatNotificationDeepLink.TYPE_PRIVATE_IM,
                targetId = "not-a-uuid",
                sessionId = "also-bad",
                targetName = "Ghost",
            ),
        )
        assertEquals(
            ChatDeepLinkTarget.GroupsList,
            ChatNotificationDeepLink.parseExtras(
                type = ChatNotificationDeepLink.TYPE_GROUP_CHAT,
                targetId = "invalid-uuid",
                sessionId = null,
                targetName = "Broken Group",
            ),
        )
        assertNull(ChatNotificationDeepLink.parseExtras("unknown_type", null, null, null))

        // PendingIntent flags enforce immutability + update-current for modern Android SDK 34+.
        assertTrue((ChatNotificationDeepLink.PENDING_INTENT_FLAGS and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertTrue((ChatNotificationDeepLink.PENDING_INTENT_FLAGS and PendingIntent.FLAG_UPDATE_CURRENT) != 0)

        // Distinct request codes across targets.
        val codes = setOf(
            ChatNotificationDeepLink.requestCodeFor(ChatDeepLinkTarget.LocalChat),
            ChatNotificationDeepLink.requestCodeFor(ChatDeepLinkTarget.MessagesList),
            ChatNotificationDeepLink.requestCodeFor(ChatDeepLinkTarget.GroupsList),
            ChatNotificationDeepLink.requestCodeFor(imTarget),
            ChatNotificationDeepLink.requestCodeFor(groupTarget),
        )
        assertEquals(5, codes.size)
    }

    // --- 5. Permission Safety & Background Manager Behavior ---

    @Test
    fun managerRespectsDeniedPermissionAndChannelPrefsWithoutCrashing() {
        val poster = RecordingNotificationPoster(allowed = false)
        val manager = BackgroundChatNotificationManager(
            context = ContextWrapper(null),
            poster = poster,
        )
        manager.setAppInForeground(false)

        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val sid = UUID.randomUUID()

        // Permission denied: unread count still tracks, but no crash and no notification posted.
        manager.onIncomingChatEntry(
            entry = ChatEntry(1L, ChatKind.IM, peerId, "Alice", "Hello!", 1, sid, false, 1000L),
            selfId = selfId,
            notifyImGroup = true,
            notifyLocalChat = false,
        )
        assertEquals(1, manager.totalUnreadCount.value)
        assertTrue(poster.postedConversations.isEmpty())
        assertTrue(poster.postedSummaries.isEmpty())

        // Grant permission: next message posts both conversation and summary notifications.
        poster.allowed = true
        val groupId = UUID.randomUUID()
        manager.onIncomingGroupChat(
            entry = GroupChatEntry(1L, groupId, peerId, "Alice", "Group ping", false, 2000L),
            groupName = "Linkpoint Testers",
            notifyImGroup = true,
        )
        assertEquals(2, manager.totalUnreadCount.value)
        val groupNotif = poster.postedConversations[ConversationKey.GroupChat(groupId).notificationId]
        val groupSummary = poster.postedSummaries[ChatNotificationChannel.GROUP_CHAT.summaryNotificationId]
        assertNotNull(groupNotif)
        assertNotNull(groupSummary)
        assertEquals("groupChat", groupNotif!!.channel.channelId)
        assertEquals("groupChat", groupSummary!!.channel.channelId)

        // Group notice also notifies under groupChat channel.
        manager.onIncomingGroupNotice(
            notice = GroupNotice(
                id = UUID.randomUUID(),
                groupId = groupId,
                groupName = "Linkpoint Testers",
                senderName = "Mod",
                subject = "Update",
                body = "New release tonight",
                timestampMs = 3000L,
            ),
            notifyImGroup = true,
        )
        assertEquals(3, manager.totalUnreadCount.value)
        assertEquals(2, manager.tracker.unreadCountFor(ConversationKey.GroupChat(groupId)))
        val updatedGroupTarget = poster.postedConversations[ConversationKey.GroupChat(groupId).notificationId]
            ?.deepLinkTarget as ChatDeepLinkTarget.GroupChat
        assertTrue(updatedGroupTarget.showNotices)

        // Local chat stays silent when notifyLocalChat == false, even though unread tracks.
        val postsBeforeLocal = poster.postHistory.size
        manager.onIncomingChatEntry(
            entry = ChatEntry(2L, ChatKind.LOCAL, peerId, "Nearby", "Hi all", 1, null, false, 4000L),
            selfId = selfId,
            notifyImGroup = true,
            notifyLocalChat = false,
        )
        assertEquals(postsBeforeLocal, poster.postHistory.size)

        // Outgoing messages and SYSTEM lines are ignored.
        manager.onIncomingChatEntry(
            entry = ChatEntry(3L, ChatKind.IM, peerId, "Me", "My own msg", 1, sid, true, 5000L),
            selfId = selfId,
            notifyImGroup = true,
            notifyLocalChat = true,
        )
        manager.onIncomingChatEntry(
            entry = ChatEntry(4L, ChatKind.SYSTEM, null, "System", "Region restart", 1, null, false, 6000L),
            selfId = selfId,
            notifyImGroup = true,
            notifyLocalChat = true,
        )
        assertEquals(1, manager.tracker.unreadCountFor(ConversationKey.PrivateIm(peerId, sid)))

        // Opening the group conversation in foreground cancels its notification & summary.
        manager.setAppInForeground(true)
        manager.setActiveChatView(ActiveChatView.GroupChat(groupId))
        assertEquals(0, manager.tracker.unreadCountFor(ConversationKey.GroupChat(groupId)))
        assertFalse(ConversationKey.GroupChat(groupId).notificationId in poster.postedConversations)
        assertFalse(ChatNotificationChannel.GROUP_CHAT.summaryNotificationId in poster.postedSummaries)

        // clearAll clears remaining unread state and cancels all summary IDs.
        manager.clearAll()
        assertEquals(0, manager.totalUnreadCount.value)
    }

    // --- 6. App Wiring Contract ---

    @Test
    fun mainActivityViewerHostRootAndChatScreenWireBackgroundNotificationsAndDeepLinks() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.POST_NOTIFICATIONS"))

        val mainActivity = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/MainActivity.kt").readText()
        assertTrue(mainActivity.contains("ChatNotificationDeepLink.parseIntent"))
        assertTrue(mainActivity.contains("host.handleChatNotificationDeepLink"))
        assertTrue(mainActivity.contains("host.onActivityStarted()"))
        assertTrue(mainActivity.contains("host.onActivityStopped()"))

        val viewerHost = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").readText()
        assertTrue(viewerHost.contains("BackgroundChatNotificationManager"))
        assertTrue(viewerHost.contains("chatNotifications.setAppInForeground(inForeground)"))
        assertTrue(viewerHost.contains("session.groupNotices.collect"))
        assertTrue(viewerHost.contains("handleChatNotificationDeepLink"))
        assertTrue(viewerHost.contains("chatNotifications.clearAll()"))

        val root = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").readText()
        assertTrue(root.contains("host.chatTabTarget.collectAsState"))

        val chatScreen = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt").readText()
        assertTrue(chatScreen.contains("ActiveChatView.LocalChat"))
        assertTrue(chatScreen.contains("ActiveChatView.PrivateIm"))
        assertTrue(chatScreen.contains("ActiveChatView.GroupChat"))
        assertTrue(chatScreen.contains("host.groupNoticeTarget.collectAsState"))
    }
}
