package app.linkpoint.viewer.notifications

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UnreadNotificationStore
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.ui.ChatCatchUpDigestCard
import app.linkpoint.viewer.ui.SmartReplyChipStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
        composeRule.onNodeWithTag("chat_digest_card_toggle").performClick()
        composeRule.onNodeWithTag("chat_digest_card_dismiss").performClick()

        composeRule.onNodeWithTag("chat_smart_reply_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_smart_reply_chip_0").performClick()

        assertTrue(toggled)
        assertTrue(dismissed)
        assertEquals("On my way!", selectedReply)
    }
}
