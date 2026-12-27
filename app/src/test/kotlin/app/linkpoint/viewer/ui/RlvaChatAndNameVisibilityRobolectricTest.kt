package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaChatAndNameVisibilityRobolectricTest {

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

    private fun applyRlvaCommand(app: TestLinkpointApp, objectId: UUID, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaTestHud", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Test
    fun shownametagsHides3dNametagsWithoutRedactingChatNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_groups", listOf(GroupInfo(groupId, "Builders Guild", acceptNotices = true)))
        setSessionFlow(host.session, "_activeGroupSessions", setOf(groupId))
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 1L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Alice Builder",
                        text = "Hello guild",
                        outgoing = false,
                        timestampMs = 1_000L,
                    ),
                ),
            ),
        )
        host.chatNavigationState.openGroup(groupId, "Builders Guild")
        applyRlvaCommand(app, lockObjectId, "@shownametags=n")

        assertFalse("3D nametags gate must be false under @shownametags=n", host.session.rlva.canShowNametags())
        assertTrue("Chat name gate must stay true under @shownametags=n alone", host.session.rlva.canShowNames())

        composeRule.setContent {
            LinkpointTheme {
                GroupsChat(host = host, groupTarget = groupId to "Builders Guild", isConnected = true)
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Alice Builder", substring = true).assertIsDisplayed()
    }

    @Test
    fun groupsChatRedactsSenderNamesUnderShownamesAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_groups", listOf(GroupInfo(groupId, "Design Crew", acceptNotices = true)))
        setSessionFlow(host.session, "_activeGroupSessions", setOf(groupId))
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 10L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Bob Architect",
                        text = "Check the plaza",
                        outgoing = false,
                        timestampMs = 2_000L,
                    ),
                ),
            ),
        )
        host.chatNavigationState.openGroup(groupId, "Design Crew")
        applyRlvaCommand(app, lockObjectId, "@shownames=n")

        composeRule.setContent {
            LinkpointTheme {
                GroupsChat(host = host, groupTarget = groupId to "Design Crew", isConnected = true)
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Bob Architect", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Check the plaza", substring = true).assertIsDisplayed()

        composeRule.runOnIdle {
            applyRlvaCommand(app, lockObjectId, "@shownames=y")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Bob Architect", substring = true).assertIsDisplayed()
    }

    @Test
    fun conferenceConversationRedactsSenderNamesUnderShownamesAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val confId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Event Sync",
            participantIds = setOf(selfId, peerId),
            participantNames = mapOf(peerId to "Clara Host"),
            startedAtMs = 3_000L,
        )
        val entries = listOf(
            ConferenceChatEntry(
                id = 20L,
                sessionId = confId,
                fromId = peerId,
                fromName = "Clara Host",
                text = "Starting in five",
                outgoing = false,
                timestampMs = 3_100L,
            ),
        )
        applyRlvaCommand(app, lockObjectId, "@shownames=n")

        composeRule.setContent {
            LinkpointTheme {
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = entries,
                    mutedIds = emptySet(),
                    knownNames = mapOf(peerId to "Clara Host"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Clara Host", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Starting in five", substring = true).assertIsDisplayed()

        composeRule.runOnIdle {
            applyRlvaCommand(app, lockObjectId, "@shownames=y")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Clara Host", substring = true).assertIsDisplayed()
    }

    @Test
    fun imConversationRedactsHeaderTranscriptTypingAndComposerUnderShownamesAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val sessionKey = Messages.imSessionId(selfId, peerId)

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_ims",
            mapOf(
                sessionKey to listOf(
                    ChatEntry(
                        id = 30L,
                        kind = ChatKind.IM,
                        fromId = peerId,
                        fromName = "Dana Mentor",
                        text = "Meet at the dock",
                        chatType = 1,
                        sessionId = sessionKey,
                        outgoing = false,
                        timestampMs = 4_000L,
                        peerName = "Dana Mentor",
                    ),
                ),
            ),
        )
        setSessionFlow(host.session, "_typingPeers", setOf(peerId))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Dana Mentor")
        applyRlvaCommand(app, lockObjectId, "@shownames=n")

        composeRule.setContent {
            LinkpointTheme {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Dana Mentor", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Meet at the dock", substring = true).assertIsDisplayed()

        composeRule.runOnIdle {
            applyRlvaCommand(app, lockObjectId, "@shownames=y")
        }
        composeRule.waitForIdle()

        assertTrue(composeRule.onAllNodesWithText("Dana Mentor", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
}
