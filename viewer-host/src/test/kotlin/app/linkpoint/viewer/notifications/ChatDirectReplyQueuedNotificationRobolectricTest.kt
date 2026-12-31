package app.linkpoint.viewer.notifications

import app.linkpoint.viewer.host.R as ViewerHostR
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ChatDirectReplyQueuedNotificationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as android.app.Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = context.getSystemService(NotificationManager::class.java)
    }

    @Test
    fun postDirectReplyQueuedPreservesThreadHistoryAndAttachesShortcutAndBubbleMetadata() {
        val peerId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val notificationId = 6100
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = sessionId, peerName = "Alice"),
            replyText = "On 5G in a moment!",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val snapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = notificationId,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Alice",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Alice",
            ),
            totalUnreadCount = 0,
            inboxLines = listOf("Hey, still around?", "You: On 5G in a moment!"),
            latestLine = "You: On 5G in a moment!",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Hey, still around?", timestampMs = 1_000L, senderName = "Alice", outgoing = false),
                UnreadLine(
                    text = "On 5G in a moment!",
                    timestampMs = 2_000L,
                    senderName = "You",
                    outgoing = true,
                    queued = true,
                    queuedClientId = "client-1",
                ),
            ),
            replyPeerId = peerId,
            replySessionId = sessionId,
        )

        poster.postDirectReplyQueued(
            request = request,
            senderName = "You",
            timestampMs = 2_000L,
            snapshot = snapshot,
        )

        val posted = shadowOf(notificationManager).getNotification(notificationId)
        assertNotNull("Expected queued notification to be posted", posted)
        assertEquals("conv_im_$peerId", posted.shortcutId)
        assertNotNull("Expected BubbleMetadata to be attached when chat bubbles are enabled", posted.bubbleMetadata)

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted)
        assertNotNull("Expected MessagingStyle on queued reply notification", style)
        assertEquals(2, style!!.messages.size)
        assertEquals("Hey, still around?", style.messages[0].text.toString())
        val queuedStatus = context.getString(ViewerHostR.string.notif_direct_reply_queued_status)
        val expectedQueuedText = context.getString(
            ViewerHostR.string.notif_direct_reply_queued_message,
            "On 5G in a moment!",
            queuedStatus,
        )
        assertEquals(expectedQueuedText, style.messages[1].text.toString())

        // After flush marks the reply sent, postConversation preserves thread history and clears queued status.
        val sentSnapshot = snapshot.copy(
            messages = listOf(
                snapshot.messages[0],
                snapshot.messages[1].copy(queued = false, queuedClientId = null, timestampMs = 3_000L),
            ),
            latestTimestampMs = 3_000L,
        )
        poster.postConversation(sentSnapshot, onlyAlertOnce = true)

        val refreshed = shadowOf(notificationManager).getNotification(notificationId)
        assertNotNull(refreshed)
        assertEquals("conv_im_$peerId", refreshed.shortcutId)
        assertNotNull(refreshed.bubbleMetadata)
        val refreshedStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(refreshed)
        assertNotNull(refreshedStyle)
        assertEquals(2, refreshedStyle!!.messages.size)
        assertEquals("Hey, still around?", refreshedStyle.messages[0].text.toString())
        assertEquals("On 5G in a moment!", refreshedStyle.messages[1].text.toString())
    }

    @Test
    fun postDirectReplyQueuedWithoutSnapshotStillAttachesShortcutAndBubbleMetadata() {
        val groupId = UUID.randomUUID()
        val notificationId = 6101
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        val request = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Reconnecting now",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        poster.postDirectReplyQueued(
            request = request,
            senderName = "You",
            timestampMs = 4_000L,
            snapshot = null,
        )

        val posted = shadowOf(notificationManager).getNotification(notificationId)
        assertNotNull(posted)
        assertEquals("conv_group_$groupId", posted.shortcutId)
        assertNotNull(posted.bubbleMetadata)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted)
        assertNotNull(style)
        assertTrue(style!!.isGroupConversation)
        assertEquals(1, style.messages.size)

        // When bubbles are disabled, bubbleMetadata and shortcutId are omitted.
        val noBubblePoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        noBubblePoster.postDirectReplyQueued(
            request = request.copy(notificationId = 6102),
            senderName = "You",
            timestampMs = 4_000L,
            snapshot = null,
        )
        val noBubblePosted = shadowOf(notificationManager).getNotification(6102)
        assertNotNull(noBubblePosted)
        assertNull(noBubblePosted.bubbleMetadata)
        assertNull(noBubblePosted.shortcutId)
    }

    @Test
    fun allFiveDirectReplyPostPathsPreserveVipFriendImNotificationChannel() {
        val vipId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        val vipTarget = DirectReplyTarget.PrivateIm(
            peerId = vipId,
            sessionId = sessionId,
            peerName = "Partner VIP",
            isVipFriend = true,
        )
        fun requestFor(notificationId: Int) = DirectReplyRequest(
            target = vipTarget,
            replyText = "On my way!",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        fun snapshotFor(notificationId: Int) = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(vipId),
            notificationId = notificationId,
            baseChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            deliveryChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            title = "Partner VIP",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = vipId,
                displayName = "Partner VIP",
            ),
            totalUnreadCount = 0,
            inboxLines = listOf("Are you free?", "You: On my way!"),
            latestLine = "You: On my way!",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Are you free?", timestampMs = 1_000L, senderName = "Partner VIP", outgoing = false),
                UnreadLine(text = "On my way!", timestampMs = 2_000L, senderName = "You", outgoing = true),
            ),
            replyPeerId = vipId,
            replySessionId = sessionId,
        )

        val expectedChannelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1)

        poster.postDirectReplySent(requestFor(6201), senderName = "You", timestampMs = 2_000L)
        assertEquals(expectedChannelId, shadowOf(notificationManager).getNotification(6201)?.channelId)

        poster.postDirectReplyQueued(requestFor(6202), senderName = "You", timestampMs = 2_000L, snapshot = snapshotFor(6202))
        assertEquals(expectedChannelId, shadowOf(notificationManager).getNotification(6202)?.channelId)

        poster.postDirectReplyDisconnected(requestFor(6203))
        assertEquals(expectedChannelId, shadowOf(notificationManager).getNotification(6203)?.channelId)

        poster.postDirectReplyStaleSession(requestFor(6204))
        assertEquals(expectedChannelId, shadowOf(notificationManager).getNotification(6204)?.channelId)

        poster.postDirectReplyBlocked(requestFor(6205))
        assertEquals(expectedChannelId, shadowOf(notificationManager).getNotification(6205)?.channelId)
    }

    @Test
    fun postDirectReplyQueuedRedactsSnapshotAndSuppressesBubblesUnderPrivacyShield() {
        val vipId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val notificationId = 6301
        var privacyChecks = 0
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = {
                privacyChecks++
                true
            },
        )

        val request = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(
                peerId = vipId,
                sessionId = sessionId,
                peerName = "Partner VIP",
                isVipFriend = true,
            ),
            replyText = "Secret coordinates 128, 64",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val snapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(vipId),
            notificationId = notificationId,
            baseChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            deliveryChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            title = "Partner VIP",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = vipId,
                displayName = "Partner VIP",
            ),
            totalUnreadCount = 1,
            inboxLines = listOf("Are you at home?", "SecretAvatar: Secret coordinates 128, 64"),
            latestLine = "SecretAvatar: Secret coordinates 128, 64",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Are you at home?", timestampMs = 1_000L, senderName = "Partner VIP", outgoing = false),
                UnreadLine(
                    text = "Secret coordinates 128, 64",
                    timestampMs = 2_000L,
                    senderName = "SecretAvatar",
                    outgoing = true,
                    queued = true,
                    queuedClientId = "client-shield-1",
                ),
            ),
            replyPeerId = vipId,
            replySessionId = sessionId,
        )

        poster.postDirectReplyQueued(
            request = request,
            senderName = "SecretAvatar",
            timestampMs = 2_000L,
            snapshot = snapshot,
        )

        assertEquals(1, privacyChecks)
        val posted = shadowOf(notificationManager).getNotification(notificationId)
        assertNotNull(posted)
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val redactedBody = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_body)
        val queuedStatus = context.getString(ViewerHostR.string.notif_direct_reply_queued_status)
        val expectedRedactedQueuedText = context.getString(
            ViewerHostR.string.notif_direct_reply_queued_message,
            redactedBody,
            queuedStatus,
        )
        val selfLabel = context.getString(ViewerHostR.string.notif_direct_reply_you)

        assertEquals(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1), posted.channelId)
        assertEquals(NotificationCompat.CATEGORY_MESSAGE, posted.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, posted.groupAlertBehavior)
        assertTrue(posted.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
        val deepLink = NotificationDeepLink.parseFromIntent(shadowOf(posted.contentIntent).savedIntent)
        assertNotNull(deepLink)
        assertNull(deepLink!!.displayName)
        assertEquals(vipId, deepLink.targetId)
        val extraTitle = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(extraTitle.startsWith(redactedSender))
        assertFalse(extraTitle.contains("Partner VIP"))
        assertFalse(extraTitle.contains("SecretAvatar"))
        assertEquals(expectedRedactedQueuedText, posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertNull(posted.bubbleMetadata)
        assertNull(posted.shortcutId)
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).none { it.id == "conv_im_$vipId" })

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted)
        assertNotNull(style)
        assertEquals(redactedSender, style!!.conversationTitle?.toString())
        assertEquals(2, style.messages.size)
        assertEquals(redactedBody, style.messages[0].text.toString())
        assertEquals(expectedRedactedQueuedText, style.messages[1].text.toString())
        for (message in style.messages) {
            val text = message.text.toString()
            val personName = message.person?.name?.toString().orEmpty()
            assertFalse(text.contains("Partner VIP"))
            assertFalse(text.contains("Are you at home?"))
            assertFalse(text.contains("Secret coordinates"))
            assertFalse(personName.contains("Partner VIP"))
            assertFalse(personName.contains("SecretAvatar"))
        }
        assertEquals(redactedSender, style.messages[0].person?.name?.toString())
        assertEquals(selfLabel, style.messages[1].person?.name?.toString())

        val actions = compatActionsOf(posted)
        assertFalse(actions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(actions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })
    }

    @Test
    fun postDirectReplyQueuedWithoutSnapshotRedactsAndSuppressesBubblesUnderPrivacyShield() {
        val groupId = UUID.randomUUID()
        val notificationId = 6302
        var privacyChecks = 0
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = {
                privacyChecks++
                true
            },
        )
        val request = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Secret Builders"),
            replyText = "Reconnecting to private island",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.GROUP_CHAT.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        poster.postDirectReplyQueued(
            request = request,
            senderName = "SecretAvatar",
            timestampMs = 4_000L,
            snapshot = null,
        )

        assertEquals(1, privacyChecks)
        val posted = shadowOf(notificationManager).getNotification(notificationId)
        assertNotNull(posted)
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val redactedBody = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_body)
        val selfLabel = context.getString(ViewerHostR.string.notif_direct_reply_you)

        assertEquals(NotificationCompat.CATEGORY_MESSAGE, posted.category)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, posted.groupAlertBehavior)
        assertTrue(posted.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
        val deepLink = NotificationDeepLink.parseFromIntent(shadowOf(posted.contentIntent).savedIntent)
        assertNotNull(deepLink)
        assertNull(deepLink!!.displayName)
        assertEquals(groupId, deepLink.targetId)
        val extraTitle = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue(extraTitle.startsWith(redactedSender))
        assertFalse(extraTitle.contains("Secret Builders"))
        assertFalse(extraTitle.contains("SecretAvatar"))
        assertEquals(redactedBody, posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertNull(posted.bubbleMetadata)
        assertNull(posted.shortcutId)
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).none { it.id == "conv_group_$groupId" })

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(posted)
        assertNotNull(style)
        assertEquals(redactedSender, style!!.conversationTitle?.toString())
        assertTrue(style.isGroupConversation)
        assertEquals(1, style.messages.size)
        assertEquals(redactedBody, style.messages.single().text.toString())
        assertEquals(selfLabel, style.messages.single().person?.name?.toString())

        val actions = compatActionsOf(posted)
        assertFalse(actions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY })
        assertTrue(actions.any { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ })
    }

    @Test
    fun allFiveDirectReplyHandlersRedactUnderPrivacyShieldAndPostSilentlyInBothStates() {
        val redactedSender = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender)
        val redactedBody = context.getString(ViewerHostR.string.privacy_shield_redacted_chat_body)
        val queuedStatus = context.getString(ViewerHostR.string.notif_direct_reply_queued_status)
        val selfLabel = context.getString(ViewerHostR.string.notif_direct_reply_you)

        fun assertSilentDirectReply(notification: android.app.Notification) {
            assertEquals(
                "DirectReply updates must set silent (GROUP_ALERT_SUMMARY on API 26+)",
                android.app.Notification.GROUP_ALERT_SUMMARY,
                notification.groupAlertBehavior,
            )
            assertTrue(
                "DirectReply updates must set FLAG_ONLY_ALERT_ONCE",
                notification.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0,
            )
        }

        fun buildRequest(peerId: UUID, sessionId: UUID, notificationId: Int) = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(
                peerId = peerId,
                sessionId = sessionId,
                peerName = "Partner VIP",
                isVipFriend = true,
            ),
            replyText = "Secret coordinates 128, 64",
            notificationId = notificationId,
            channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )

        fun buildSnapshot(peerId: UUID, sessionId: UUID, notificationId: Int) = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = notificationId,
            baseChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            deliveryChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            title = "Partner VIP",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Partner VIP",
            ),
            totalUnreadCount = 1,
            inboxLines = listOf("Are you free?", "SecretAvatar: Secret coordinates 128, 64"),
            latestLine = "SecretAvatar: Secret coordinates 128, 64",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Are you free?", timestampMs = 1_000L, senderName = "Partner VIP", outgoing = false),
                UnreadLine(
                    text = "Secret coordinates 128, 64",
                    timestampMs = 2_000L,
                    senderName = "SecretAvatar",
                    outgoing = true,
                    queued = true,
                    queuedClientId = "client-queued-1",
                ),
            ),
            replyPeerId = peerId,
            replySessionId = sessionId,
        )

        // 1. Privacy Shield INACTIVE: full content, deep-link displayName, shortcuts/bubbles, and silent updates.
        val unshieldedPeerId = UUID.randomUUID()
        val unshieldedSessionId = UUID.randomUUID()
        val unshieldedPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = { false },
        )

        unshieldedPoster.postDirectReplySent(
            buildRequest(unshieldedPeerId, unshieldedSessionId, 6401),
            senderName = "SecretAvatar",
            timestampMs = 2_000L,
        )
        val unshieldedSent = shadowOf(notificationManager).getNotification(6401)
        assertNotNull(unshieldedSent)
        assertSilentDirectReply(unshieldedSent)
        assertEquals("conv_im_$unshieldedPeerId", unshieldedSent.shortcutId)
        assertNotNull(unshieldedSent.bubbleMetadata)
        assertEquals(
            "Partner VIP",
            NotificationDeepLink.parseFromIntent(shadowOf(unshieldedSent.contentIntent).savedIntent)?.displayName,
        )

        unshieldedPoster.postDirectReplyQueued(
            buildRequest(unshieldedPeerId, unshieldedSessionId, 6402),
            senderName = "SecretAvatar",
            timestampMs = 2_000L,
            snapshot = buildSnapshot(unshieldedPeerId, unshieldedSessionId, 6402),
        )
        val unshieldedQueued = shadowOf(notificationManager).getNotification(6402)
        assertNotNull(unshieldedQueued)
        assertSilentDirectReply(unshieldedQueued)
        assertEquals("conv_im_$unshieldedPeerId", unshieldedQueued.shortcutId)
        assertNotNull(unshieldedQueued.bubbleMetadata)
        assertEquals(
            "Partner VIP",
            NotificationDeepLink.parseFromIntent(shadowOf(unshieldedQueued.contentIntent).savedIntent)?.displayName,
        )

        unshieldedPoster.postDirectReplyDisconnected(buildRequest(unshieldedPeerId, unshieldedSessionId, 6403))
        val unshieldedDisconnected = shadowOf(notificationManager).getNotification(6403)
        assertNotNull(unshieldedDisconnected)
        assertSilentDirectReply(unshieldedDisconnected)
        assertEquals("Partner VIP", unshieldedDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        val unshieldedReconnectLink = NotificationDeepLink.parseFromIntent(
            shadowOf(unshieldedDisconnected.contentIntent).savedIntent,
        )
        assertEquals("Partner VIP", unshieldedReconnectLink?.displayName)
        assertTrue(unshieldedReconnectLink?.reconnect == true)

        unshieldedPoster.postDirectReplyStaleSession(buildRequest(unshieldedPeerId, unshieldedSessionId, 6404))
        val unshieldedStale = shadowOf(notificationManager).getNotification(6404)
        assertNotNull(unshieldedStale)
        assertSilentDirectReply(unshieldedStale)
        assertEquals("Partner VIP", unshieldedStale.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())

        unshieldedPoster.postDirectReplyBlocked(buildRequest(unshieldedPeerId, unshieldedSessionId, 6405))
        val unshieldedBlocked = shadowOf(notificationManager).getNotification(6405)
        assertNotNull(unshieldedBlocked)
        assertSilentDirectReply(unshieldedBlocked)
        assertEquals("Partner VIP", unshieldedBlocked.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())

        // 2. Privacy Shield ACTIVE: redacted titles/bodies/senders, scrubbed deep-link displayNames,
        //    no shortcuts/bubbles, and silent updates across all five handlers.
        val shieldedPeerId = UUID.randomUUID()
        val shieldedSessionId = UUID.randomUUID()
        val shieldedPoster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { true },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
            isPrivacyShieldActive = { true },
        )

        shieldedPoster.postDirectReplySent(
            buildRequest(shieldedPeerId, shieldedSessionId, 6501),
            senderName = "SecretAvatar",
            timestampMs = 2_000L,
        )
        val shieldedSent = shadowOf(notificationManager).getNotification(6501)
        assertNotNull(shieldedSent)
        assertSilentDirectReply(shieldedSent)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldedSent.visibility)
        assertNull(shieldedSent.shortcutId)
        assertNull(shieldedSent.bubbleMetadata)
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).none { it.id == "conv_im_$shieldedPeerId" })
        assertNull(NotificationDeepLink.parseFromIntent(shadowOf(shieldedSent.contentIntent).savedIntent)?.displayName)
        val sentStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shieldedSent)
        assertNotNull(sentStyle)
        assertEquals(redactedSender, sentStyle!!.conversationTitle?.toString())
        assertEquals(redactedBody, sentStyle.messages.single().text.toString())
        assertEquals(selfLabel, sentStyle.messages.single().person?.name?.toString())

        shieldedPoster.postDirectReplyQueued(
            buildRequest(shieldedPeerId, shieldedSessionId, 6502),
            senderName = "SecretAvatar",
            timestampMs = 2_000L,
            snapshot = buildSnapshot(shieldedPeerId, shieldedSessionId, 6502),
        )
        val shieldedQueued = shadowOf(notificationManager).getNotification(6502)
        assertNotNull(shieldedQueued)
        assertSilentDirectReply(shieldedQueued)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldedQueued.visibility)
        assertNull(shieldedQueued.shortcutId)
        assertNull(shieldedQueued.bubbleMetadata)
        assertNull(NotificationDeepLink.parseFromIntent(shadowOf(shieldedQueued.contentIntent).savedIntent)?.displayName)
        assertEquals(queuedStatus, shieldedQueued.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT)?.toString())

        shieldedPoster.postDirectReplyDisconnected(buildRequest(shieldedPeerId, shieldedSessionId, 6503))
        val shieldedDisconnected = shadowOf(notificationManager).getNotification(6503)
        assertNotNull(shieldedDisconnected)
        assertSilentDirectReply(shieldedDisconnected)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldedDisconnected.visibility)
        assertEquals(redactedSender, shieldedDisconnected.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
        val shieldedReconnectLink = NotificationDeepLink.parseFromIntent(
            shadowOf(shieldedDisconnected.contentIntent).savedIntent,
        )
        assertNotNull(shieldedReconnectLink)
        assertNull(shieldedReconnectLink!!.displayName)
        assertTrue(shieldedReconnectLink.reconnect)

        shieldedPoster.postDirectReplyStaleSession(buildRequest(shieldedPeerId, shieldedSessionId, 6504))
        val shieldedStale = shadowOf(notificationManager).getNotification(6504)
        assertNotNull(shieldedStale)
        assertSilentDirectReply(shieldedStale)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldedStale.visibility)
        assertEquals(redactedSender, shieldedStale.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())

        shieldedPoster.postDirectReplyBlocked(buildRequest(shieldedPeerId, shieldedSessionId, 6505))
        val shieldedBlocked = shadowOf(notificationManager).getNotification(6505)
        assertNotNull(shieldedBlocked)
        assertSilentDirectReply(shieldedBlocked)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, shieldedBlocked.visibility)
        assertEquals(redactedSender, shieldedBlocked.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
    }

    private fun compatActionsOf(notification: android.app.Notification): List<NotificationCompat.Action> {
        val count = NotificationCompat.getActionCount(notification)
        return (0 until count).mapNotNull { NotificationCompat.getAction(notification, it) }
    }
}
