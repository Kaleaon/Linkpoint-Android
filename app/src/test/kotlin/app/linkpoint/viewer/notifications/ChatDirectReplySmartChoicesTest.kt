package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.chat.ChatDigestMessage
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadLine
import app.linkpoint.viewer.UnreadNotificationStore
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.ChatCatchUpDigestCard
import app.linkpoint.viewer.ui.ChatThreadDigestHeader
import app.linkpoint.viewer.ui.SmartReplyChipStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class, qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDirectReplySmartChoicesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `unread notification store retains bounded burst buffer past 6 messages and emits catch-up summary`() {
        val store = UnreadNotificationStore()
        val peerId = UUID.randomUUID()
        val deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId)

        var snapshot = store.appendMessage(
            conversationKey = "im_$peerId",
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Maya",
            lineText = "First message",
            timestampMs = 1_000L,
            deepLink = deepLink,
            senderName = "Maya",
        )
        assertNotNull(snapshot)
        assertNull(snapshot!!.catchUpSummary)

        for (idx in 2..12) {
            snapshot = store.appendMessage(
                conversationKey = "im_$peerId",
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Maya",
                lineText = if (idx == 3) "Meet at secondlife://Moonbay/64/64/22" else "Message $idx",
                timestampMs = idx * 1_000L,
                deepLink = deepLink,
                senderName = "Maya",
            )
        }

        val finalSnapshot = snapshot!!
        assertEquals(UnreadNotificationStore.MAX_INBOX_LINES, finalSnapshot.messages.size)
        assertEquals(12, finalSnapshot.totalUnreadCount)
        assertEquals(12, finalSnapshot.burstMessageCount)
        val summary = requireNotNull(finalSnapshot.catchUpSummary)
        assertTrue(summary.contains("12 unread"))
        assertTrue(summary.contains("1 SLURL"))
    }

    @Test
    fun `buildReplyAction attaches up to 3 sanitized contextual choices to RemoteInput`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val target = DirectReplyTarget.PrivateIm(
            peerId = UUID.randomUUID(),
            sessionId = UUID.randomUUID(),
            peerName = "Maya",
        )

        val action = ChatDirectReply.buildReplyAction(
            context = context,
            target = target,
            notificationId = 2101,
            channelId = "im_channel",
            groupKey = "linkpoint_messages",
            smartReplyChoices = listOf("On my way!", "  ", "Send TP please", "On my way!", "Be there soon", "Extra fourth"),
        )

        assertNotNull(action)
        val remoteInputs = action!!.remoteInputs
        assertNotNull(remoteInputs)
        assertEquals(1, remoteInputs!!.size)
        val choices = remoteInputs[0].choices?.map { it.toString() }
        assertEquals(listOf("On my way!", "Send TP please", "Be there soon"), choices)
    }

    @Test
    fun `ChatCatchUpDigestCard and SmartReplyChipStrip render and invoke callbacks`() {
        var toggled = false
        var dismissed = false
        var selectedReply: String? = null

        val state = ChatDigestUiState.Ready(
            digest = ChatDigestResult(
                threadKey = "group_test",
                bullets = listOf("Maya shared Moonbay SLURL", "Liam asked about timing"),
                mentions = listOf("Liam: Kalea are you coming?"),
                slurls = listOf("secondlife://Moonbay/64/64/22"),
                speakerCount = 2,
                messageCount = 7,
                tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
                compactSummaryLine = "7 unread (2 speakers)",
            ),
            unreadCount = 7,
            expanded = true,
        )

        composeRule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    ChatCatchUpDigestCard(
                        state = state,
                        onToggleExpanded = { toggled = true },
                        onDismiss = { dismissed = true },
                    )
                    SmartReplyChipStrip(
                        suggestions = listOf("On my way!", "Send TP please", "Sounds good!"),
                        onSelectSuggestion = { selectedReply = it },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("chat_digest_card").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_bullet_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_digest_card_toggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            .performClick()
        composeRule.onNodeWithTag("chat_digest_card_dismiss").performClick()

        composeRule.onNodeWithTag("chat_smart_reply_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_smart_reply_chip_0").performClick()

        assertTrue(toggled)
        assertTrue(dismissed)
        assertEquals("On my way!", selectedReply)
    }

    @Test
    fun `postConversation gates catchUpSummary on chatAiDigestEnabled and per-thread opt-out`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)
        val prefs = Prefs(context)
        val poster = AndroidBackgroundNotificationPoster(
            context = context,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )

        val peerId = UUID.randomUUID()
        val imNotificationId = 7301
        val catchUpText = "10 unread · 1 SLURL"
        val imSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = imNotificationId,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Maya",
            deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId, "Maya"),
            totalUnreadCount = 10,
            inboxLines = listOf("Maya: Hello"),
            latestLine = "Maya: Hello",
            latestTimestampMs = 2_000L,
            messages = listOf(UnreadLine(text = "Hello", timestampMs = 2_000L, senderName = "Maya")),
            replyPeerId = peerId,
            catchUpSummary = catchUpText,
            burstMessageCount = 10,
        )

        // Enabled and not opted out -> summary appears in MessagingStyle.
        prefs.chatAiDigestEnabled = true
        prefs.chatAiOptOutThreadIds = emptySet()
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val enabledStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(enabledStyle)
        assertTrue(enabledStyle!!.messages.any { it.text.toString() == catchUpText })

        // Globally disabled -> summary is omitted.
        prefs.chatAiDigestEnabled = false
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val disabledStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(disabledStyle)
        assertFalse(disabledStyle!!.messages.any { it.text.toString() == catchUpText })

        // Re-enabled, but thread opted out -> summary is omitted.
        prefs.chatAiDigestEnabled = true
        prefs.chatAiOptOutThreadIds = setOf(ChatIntelligenceController.imThreadKey(peerId.toString()))
        poster.postConversation(imSnapshot, onlyAlertOnce = true)
        val optedOutStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            requireNotNull(shadowOf(nm).getNotification(imNotificationId)),
        )
        assertNotNull(optedOutStyle)
        assertFalse(optedOutStyle!!.messages.any { it.text.toString() == catchUpText })

        // InboxStyle (non-reply target) also honors chatAiDigestEnabled = false.
        val localNotificationId = 7302
        val localSnapshot = UnreadConversationSnapshot(
            conversationKey = "local",
            notificationId = localNotificationId,
            baseChannel = BackgroundNotificationChannel.LOCAL_CHAT,
            title = "Local Chat",
            deepLink = NotificationDeepLink(NotificationDestination.LOCAL_CHAT),
            totalUnreadCount = 10,
            inboxLines = listOf("Maya: Hello"),
            latestLine = "Maya: Hello",
            latestTimestampMs = 2_000L,
            catchUpSummary = catchUpText,
            burstMessageCount = 10,
        )
        prefs.chatAiDigestEnabled = false
        poster.postConversation(localSnapshot, onlyAlertOnce = true)
        val localNotif = requireNotNull(shadowOf(nm).getNotification(localNotificationId))
        val textLines = localNotif.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        assertFalse(textLines.contains(catchUpText))
    }

    @Test
    fun `ChatThreadDigestHeader cancels thread jobs on dispose and ViewerHost resets AI state on cancelLogin and logout`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val threadKey = ChatIntelligenceController.imThreadKey(UUID.randomUUID().toString())

        // Seed Loading state by manually checking dispose cancellation via ChatThreadDigestHeader.
        var showHeader by mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (showHeader) {
                    ChatThreadDigestHeader(host = host, threadKey = threadKey)
                }
            }
        }
        composeRule.waitForIdle()
        // Trigger a digest and immediately dispose header.
        val messages = (1..6).map { idx ->
            ChatDigestMessage(
                id = idx.toLong(),
                senderName = "Maya",
                text = "Message $idx?",
                timestampMs = idx * 1_000L,
            )
        }
        val _ = host.chatIntelligenceController.captureAndSummarizeUnread(
            threadKey = threadKey,
            threadTitle = "Maya",
            messages = messages,
            unreadCount = 6,
        )
        showHeader = false
        composeRule.waitForIdle()
        assertFalse(host.chatIntelligenceController.digestStates.value[threadKey] is ChatDigestUiState.Loading)

        // Verify cancelLogin and logout reset sessionEpoch and clear AI caches.
        val epochBeforeCancel = host.chatIntelligenceController.sessionEpoch.value
        host.cancelLogin()
        assertTrue(host.chatIntelligenceController.sessionEpoch.value > epochBeforeCancel)
        assertTrue(host.chatIntelligenceController.digestStates.value.isEmpty())
        assertTrue(host.chatIntelligenceController.smartReplies.value.isEmpty())

        val epochBeforeLogout = host.chatIntelligenceController.sessionEpoch.value
        host.logout()
        assertTrue(host.chatIntelligenceController.sessionEpoch.value > epochBeforeLogout)
        assertTrue(host.chatIntelligenceController.digestStates.value.isEmpty())
        assertTrue(host.chatIntelligenceController.smartReplies.value.isEmpty())
    }
}
