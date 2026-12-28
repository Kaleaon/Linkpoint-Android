package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ResolvedLure
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LureCardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun offlinePendingLureCardDisablesButtonsShowsHintAndBlocksCallbacks() {
        val lure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Meet us over at the plaza too",
            fromAgentId = UUID.randomUUID(),
        )
        var acceptClicks = 0
        var declineClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LureCard(
                    lure = lure,
                    onAccept = { acceptClicks++ },
                    onDecline = { declineClicks++ },
                    isConnected = false,
                    status = LureResponseStatus.PENDING,
                )
            }
        }
        composeRule.waitForIdle()

        val acceptNode = composeRule.onNodeWithTag("lure_card_accept_${lure.id}")
        val declineNode = composeRule.onNodeWithTag("lure_card_decline_${lure.id}")
        val _ = acceptNode.assertIsDisplayed().assertIsNotEnabled()
        val _ = declineNode.assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lure_card_offline_hint_${lure.id}")
            .assertIsDisplayed()
            .assertTextContains("Connect to respond to this teleport offer")
        composeRule.onNodeWithTag("lure_card_status_${lure.id}").assertDoesNotExist()

        val _ = acceptNode.performClick()
        val _ = declineNode.performClick()
        composeRule.waitForIdle()

        assertEquals(0, acceptClicks)
        assertEquals(0, declineClicks)
    }

    @Test
    fun onlinePendingLureCardEnablesButtonsAndInvokesCallbacks() {
        val lure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Join me at Ahern",
            fromAgentId = UUID.randomUUID(),
        )
        var acceptClicks = 0
        var declineClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LureCard(
                    lure = lure,
                    onAccept = { acceptClicks++ },
                    onDecline = { declineClicks++ },
                    isConnected = true,
                    status = LureResponseStatus.PENDING,
                )
            }
        }
        composeRule.waitForIdle()

        val acceptNode = composeRule.onNodeWithTag("lure_card_accept_${lure.id}")
        val declineNode = composeRule.onNodeWithTag("lure_card_decline_${lure.id}")
        val _ = acceptNode.assertIsDisplayed().assertIsEnabled().performClick()
        val _ = declineNode.assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.onNodeWithTag("lure_card_offline_hint_${lure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("lure_card_status_${lure.id}").assertDoesNotExist()
        composeRule.waitForIdle()

        assertEquals(1, acceptClicks)
        assertEquals(1, declineClicks)
    }

    @Test
    fun acceptedAndDeclinedLureCardsShowStatusBadgesAndHideActionButtons() {
        val acceptedLure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Come check out the new gallery build!",
            fromAgentId = UUID.randomUUID(),
        )
        val declinedLure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Maybe later",
            fromAgentId = UUID.randomUUID(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    LureCard(
                        lure = acceptedLure,
                        onAccept = {},
                        onDecline = {},
                        isConnected = false,
                        status = LureResponseStatus.ACCEPTED,
                    )
                    LureCard(
                        lure = declinedLure,
                        onAccept = {},
                        onDecline = {},
                        isConnected = true,
                        status = LureResponseStatus.DECLINED,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lure_card_status_${acceptedLure.id}")
            .assertIsDisplayed()
            .assertTextContains("Accepted")
        composeRule.onNodeWithTag("lure_card_accept_${acceptedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("lure_card_decline_${acceptedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("lure_card_offline_hint_${acceptedLure.id}").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("lure_card_status_${declinedLure.id}")
            .assertIsDisplayed()
            .assertTextContains("Declined")
        composeRule.onNodeWithTag("lure_card_accept_${declinedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("lure_card_decline_${declinedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("lure_card_offline_hint_${declinedLure.id}").assertDoesNotExist()
    }

    @Test
    fun chatScreenPreservesResolvedLureAcrossThreadSwitchesAndDisablesOfflinePendingLure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val sessionA = Messages.imSessionId(selfId, peerA)
        val sessionB = Messages.imSessionId(selfId, peerB)
        val acceptedLure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Come check out the new gallery build!",
            fromAgentId = peerA,
        )
        val pendingLure = PendingOffer.Lure(
            id = UUID.randomUUID(),
            fromName = "Aria Vance",
            text = "Meet us over at the plaza too",
            fromAgentId = peerA,
        )

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Aria Vance",
                    text = "Hey! The new skybox gallery is open.",
                    sessionId = sessionA,
                    outgoing = false,
                    timestampMs = 1_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerB,
                    fromName = "Bob Resident",
                    text = "Hello from Bob",
                    sessionId = sessionB,
                    outgoing = false,
                    timestampMs = 2_000L,
                ),
            ),
        )
        setSessionFlow(host.session, "_offers", listOf(pendingLure))
        setSessionFlow(
            host.session,
            "_resolvedLures",
            listOf(ResolvedLure(acceptedLure, LureResponseStatus.ACCEPTED, 1_500L)),
        )
        host.imTarget.value = peerA to "Aria Vance"
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_lure_card_${acceptedLure.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lure_card_status_${acceptedLure.id}")
            .assertIsDisplayed()
            .assertTextContains("Accepted")
        val _ = composeRule.onNodeWithTag("chat_lure_card_${pendingLure.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lure_card_accept_${pendingLure.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lure_card_decline_${pendingLure.id}").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lure_card_offline_hint_${pendingLure.id}").assertIsDisplayed()

        // Switch to peerB and back to peerA; resolved lure remains visible in peerA's thread.
        // Thread chips live in a wrapping flow row, not a scrollable parent.
        val _ = composeRule.onNodeWithTag("im_thread_chip_$peerB").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        // The switch must actually land on peerB's thread (not close it or
        // stay on peerA) before the lure absence means anything.
        val _ = composeRule.onNodeWithTag("im_thread_chip_$peerB").assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_close_chip_$peerB").assertExists()
        composeRule.onNodeWithTag("chat_lure_card_${acceptedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_lure_card_${pendingLure.id}").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("im_thread_chip_$peerA").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_lure_card_${acceptedLure.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lure_card_status_${acceptedLure.id}").assertIsDisplayed()

        // Resetting session clears both resolved and pending lures.
        composeRule.runOnUiThread {
            setSessionFlow(host.session, "_offers", emptyList<PendingOffer>())
            setSessionFlow(host.session, "_resolvedLures", emptyList<ResolvedLure>())
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_lure_card_${acceptedLure.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_lure_card_${pendingLure.id}").assertDoesNotExist()
    }
}
