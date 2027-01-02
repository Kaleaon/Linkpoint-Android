package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMention
import app.linkpoint.core.chat.ChatDigestMessage
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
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
@Config(qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDigestPrivacyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ChatCatchUpDigestCard redacts names, suppresses RawText, omits regionHint, and hides SLURLs under LocalDisplayPrivacyPolicy`() {
        var openedSlurl: String? = null
        val digest = ChatDigestResult(
            threadKey = "group_privacy",
            bullets = listOf(
                ChatDigestBullet.RawText("Maya invited Kalea to Moonbay"),
                ChatDigestBullet.TeleportWithRegion(
                    senderName = "Maya Secret",
                    regionHint = "Moonbay",
                    snippet = "Meet at secondlife://Moonbay/128/128/25",
                ),
                ChatDigestBullet.Mention(
                    senderName = "Liam Secret",
                    snippet = "Kalea check secondlife://Ahern/64/64/24",
                ),
            ),
            mentions = listOf(
                ChatDigestMention(
                    senderName = "Liam Secret",
                    snippet = "Kalea check secondlife://Ahern/64/64/24",
                ),
            ),
            slurls = listOf("secondlife://Moonbay/128/128/25"),
            speakerCount = 2,
            messageCount = 6,
            tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
        )
        val state = ChatDigestUiState.Ready(
            digest = digest,
            unreadCount = 6,
            expanded = true,
        )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDisplayPrivacyPolicy provides NotificationPrivacyPolicy(
                        hideNames = true,
                        hideLocation = true,
                    ),
                ) {
                    ChatCatchUpDigestCard(
                        state = state,
                        onToggleExpanded = {},
                        onOpenSlurl = { openedSlurl = it },
                    )
                }
            }
        }

        // RawText bullet is suppressed -> only 2 structured bullets remain (index 0 and 1).
        composeRule.onNodeWithTag("chat_digest_card_bullet_0")
            .assertIsDisplayed()
            .assertTextContains("Resident", substring = true)
            .assertTextContains("Location Hidden", substring = true)
        composeRule.onNodeWithTag("chat_digest_card_bullet_1")
            .assertIsDisplayed()
            .assertTextContains("Resident", substring = true)
            .assertTextContains("Location Hidden", substring = true)
        composeRule.onNodeWithTag("chat_digest_card_bullet_2").assertDoesNotExist()

        // Hidden names, region hint, and SLURLs never appear anywhere in the card.
        composeRule.onNodeWithText("Maya", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Liam", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Moonbay", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Ahern", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("secondlife://", substring = true).assertDoesNotExist()

        // SLURL chip and panel are hidden.
        composeRule.onNodeWithTag("chat_digest_card_slurls_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_digest_card_slurls_panel").assertDoesNotExist()

        // Mentions panel masks sender name and scrubs embedded SLURLs.
        composeRule.onNodeWithTag("chat_digest_card_mentions_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat_digest_card_mentions_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_mention_0")
            .assertIsDisplayed()
            .assertTextContains("Resident", substring = true)
            .assertTextContains("Location Hidden", substring = true)
        composeRule.onNodeWithText("Liam Secret", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Ahern", substring = true).assertDoesNotExist()
        assertNull(openedSlurl)
    }

    @Test
    fun `ChatThreadDigestHeader blocks SLURL opening when hideLocation is true and preserves unrestricted behavior`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setChatAiDigestEnabled(true)
        host.setChatAiDigestUnreadThreshold(5)
        host.chatIntelligenceController.resetSessionState()

        val threadKey = ChatIntelligenceController.groupThreadKey("privacy-header-test")
        val messages = (1..5).map { idx ->
            ChatDigestMessage(
                id = idx.toLong(),
                senderName = "Maya Lin",
                text = if (idx == 2) "TP to secondlife://Moonbay/128/128/25" else "Line $idx",
                timestampMs = idx * 1_000L,
            )
        }
        val started = host.chatIntelligenceController.captureAndSummarizeUnread(
            threadKey = threadKey,
            threadTitle = "Crew",
            messages = messages,
            unreadCount = 5,
        )
        assertTrue(started)

        val deadline = System.currentTimeMillis() + 5_000L
        while (host.chatIntelligenceController.digestStates.value[threadKey] !is ChatDigestUiState.Ready &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20L)
        }
        assertTrue(host.chatIntelligenceController.digestStates.value[threadKey] is ChatDigestUiState.Ready)

        // Restricted: SLURL chip, panel, and region hints are hidden.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalDisplayPrivacyPolicy provides NotificationPrivacyPolicy(
                        hideNames = false,
                        hideLocation = true,
                    ),
                ) {
                    ChatThreadDigestHeader(host = host, threadKey = threadKey)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_digest_card").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_slurls_chip").assertDoesNotExist()
        composeRule.onNodeWithText("Moonbay", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("secondlife://", substring = true).assertDoesNotExist()

        host.chatIntelligenceController.resetSessionState()
    }

    @Test
    fun `ChatThreadDigestHeader renders clickable SLURLs in unrestricted sessions`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setChatAiDigestEnabled(true)
        host.setChatAiDigestUnreadThreshold(5)
        host.chatIntelligenceController.resetSessionState()

        val threadKey = ChatIntelligenceController.groupThreadKey("unrestricted-header-test")
        val messages = (1..5).map { idx ->
            ChatDigestMessage(
                id = idx.toLong(),
                senderName = "Maya Lin",
                text = if (idx == 2) "TP to secondlife://Moonbay/128/128/25" else "Line $idx",
                timestampMs = idx * 1_000L,
            )
        }
        val started = host.chatIntelligenceController.captureAndSummarizeUnread(
            threadKey = threadKey,
            threadTitle = "Crew",
            messages = messages,
            unreadCount = 5,
        )
        assertTrue(started)

        val deadline = System.currentTimeMillis() + 5_000L
        while (host.chatIntelligenceController.digestStates.value[threadKey] !is ChatDigestUiState.Ready &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(20L)
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalDisplayPrivacyPolicy provides NotificationPrivacyPolicy.UNRESTRICTED,
                ) {
                    ChatThreadDigestHeader(host = host, threadKey = threadKey)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_digest_card_slurls_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat_digest_card_slurls_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_digest_card_slurl_0")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertTextContains("secondlife://Moonbay/128/128/25", substring = true)

        host.chatIntelligenceController.resetSessionState()
    }

    @Test
    fun `PostDisconnectChatSheet redacts retained digest sender names, region hints, and SLURLs when LocalDisplayPrivacyPolicy restricts them`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setChatAiDigestEnabled(true)
        host.chatIntelligenceController.resetSessionState()

        val peerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val retainedLines = (1..6).map { idx ->
            ChatEntry(
                id = idx.toLong(),
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Secret Resident",
                text = if (idx == 3) "Join us at secondlife://SecretIsle/128/128/25" else "Retained local line $idx",
                timestampMs = idx * 1_000L,
                isHistorical = false,
            )
        }
        setSessionFlow(host.session, "_chat", retainedLines)

        val notice = DisconnectNotice(
            reason = "Connection lost",
            typedReason = DisconnectReason.SimulatorUnresponsive,
            regionName = "SecretIsle",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalDisplayPrivacyPolicy provides NotificationPrivacyPolicy(
                        hideNames = true,
                        hideLocation = true,
                    ),
                ) {
                    PostDisconnectChatSheet(
                        host = host,
                        notice = notice,
                        reconnectLabel = "Reconnect",
                        canReconnect = true,
                        onDismiss = {},
                        onReconnect = {},
                    )
                }
            }
        }

        val deadline = System.currentTimeMillis() + 5_000L
        while (host.chatIntelligenceController.digestStates.value[ChatIntelligenceController.localThreadKey()] !is ChatDigestUiState.Ready &&
            System.currentTimeMillis() < deadline
        ) {
            composeRule.waitForIdle()
            Thread.sleep(20L)
        }
        composeRule.waitForIdle()

        val ready = host.chatIntelligenceController.digestStates.value[ChatIntelligenceController.localThreadKey()] as? ChatDigestUiState.Ready
        assertEquals(true, ready != null)
        assertTrue(ready!!.digest.slurls.isEmpty())
        assertTrue(ready.digest.bullets.none { it is ChatDigestBullet.RawText })
        assertTrue(ready.digest.bullets.none { it is ChatDigestBullet.TeleportWithRegion })
        assertTrue(ready.digest.bullets.none { it.toString().contains("Secret Resident") })
        assertTrue(ready.digest.bullets.none { it.toString().contains("SecretIsle") })

        composeRule.onNodeWithTag("post_disconnect_digest_card").assertIsDisplayed()
        composeRule.onNodeWithTag("post_disconnect_digest_card_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("post_disconnect_digest_card_bullet_0")
            .assertIsDisplayed()
            .assertTextContains("Resident", substring = true)
        composeRule.onNodeWithTag("post_disconnect_digest_card_slurls_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("post_disconnect_digest_card_slurls_panel").assertDoesNotExist()

        host.chatIntelligenceController.resetSessionState()
        setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }
}
