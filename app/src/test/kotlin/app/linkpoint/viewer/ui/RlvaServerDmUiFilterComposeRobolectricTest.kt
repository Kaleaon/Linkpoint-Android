package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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
class RlvaServerDmUiFilterComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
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
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaServerDmHud", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Test
    fun filterRlvaRestrictedServerDmEntriesPreservesOutgoingExemptLindenLiveAndLocalLogs() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val blockedPeer = UUID.randomUUID()
        val exemptPeer = UUID.randomUUID()
        val lindenPeer = UUID.randomUUID()
        val _ = rlva.processCommand(collarId, "Collar", "@recvim=n,recvim:$exemptPeer=add")

        val blockedIncomingServerDm = ChatEntry(
            id = -1L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Blocked Sender",
            text = "Blocked server DM",
            sessionId = Messages.imSessionId(selfId, blockedPeer),
            outgoing = false,
            timestampMs = 1_000L,
            peerName = "Blocked Sender",
            isHistorical = true,
            serverMessageId = "10000000-0000-11f1-8000-000000000001",
        )
        val outgoingServerDm = ChatEntry(
            id = -2L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Me Resident",
            text = "My outgoing server DM",
            sessionId = Messages.imSessionId(selfId, blockedPeer),
            outgoing = true,
            timestampMs = 2_000L,
            peerName = "Blocked Sender",
            isHistorical = true,
            serverMessageId = "20000000-0000-11f1-8000-000000000002",
        )
        val exemptIncomingServerDm = ChatEntry(
            id = -3L,
            kind = ChatKind.IM,
            fromId = exemptPeer,
            fromName = "Exempt Friend",
            text = "Exempt server DM",
            sessionId = Messages.imSessionId(selfId, exemptPeer),
            outgoing = false,
            timestampMs = 3_000L,
            peerName = "Exempt Friend",
            isHistorical = true,
            serverMessageId = "30000000-0000-11f1-8000-000000000003",
        )
        val lindenIncomingServerDm = ChatEntry(
            id = -4L,
            kind = ChatKind.IM,
            fromId = lindenPeer,
            fromName = "Governor Linden",
            text = "Linden server DM",
            sessionId = Messages.imSessionId(selfId, lindenPeer),
            outgoing = false,
            timestampMs = 4_000L,
            peerName = "Governor Linden",
            isHistorical = true,
            serverMessageId = "40000000-0000-11f1-8000-000000000004",
        )
        val localChatLogEntry = ChatEntry(
            id = -5L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Blocked Sender",
            text = "Local ChatLogStore row",
            sessionId = Messages.imSessionId(selfId, blockedPeer),
            outgoing = false,
            timestampMs = 5_000L,
            peerName = "Blocked Sender",
            isHistorical = true,
            serverMessageId = null,
        )
        val liveEntry = ChatEntry(
            id = 6L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Blocked Sender",
            text = "Live IM row",
            sessionId = Messages.imSessionId(selfId, blockedPeer),
            outgoing = false,
            timestampMs = 6_000L,
            peerName = "Blocked Sender",
            isHistorical = false,
            serverMessageId = null,
        )

        val allEntries = listOf(
            blockedIncomingServerDm,
            outgoingServerDm,
            exemptIncomingServerDm,
            lindenIncomingServerDm,
            localChatLogEntry,
            liveEntry,
        )

        val filtered = filterRlvaRestrictedServerDmEntries(allEntries, rlvaEnabled = true, rlva = rlva)
        assertFalse(blockedIncomingServerDm in filtered)
        assertTrue(outgoingServerDm in filtered)
        assertTrue(exemptIncomingServerDm in filtered)
        assertTrue(lindenIncomingServerDm in filtered)
        assertTrue(localChatLogEntry in filtered)
        assertTrue(liveEntry in filtered)

        val unfiltered = filterRlvaRestrictedServerDmEntries(allEntries, rlvaEnabled = false, rlva = rlva)
        assertEquals(allEntries, unfiltered)
    }

    @Test
    fun messagesUiHidesRestrictedServerDmFromInboxPreviewTranscriptSearchAndLoadOlderUntilCleared() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockObjectId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val blockedPeer = UUID.randomUUID()
        val blockedSession = Messages.imSessionId(selfId, blockedPeer)

        setSessionSelfId(host.session, selfId)
        host.setServerDmHistorySyncEnabled(true)
        setSessionFlow(host.session, "_serverDmHasMore", mapOf(blockedPeer to true))

        val incomingBlocked = ChatEntry(
            id = -101L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Alice Restricted",
            text = "Hidden secret server DM",
            sessionId = blockedSession,
            outgoing = false,
            timestampMs = 10_000L,
            peerName = "Alice Restricted",
            isHistorical = true,
            serverMessageId = "10000000-0000-11f1-8000-000000000101",
        )
        val outgoingAllowed = ChatEntry(
            id = -102L,
            kind = ChatKind.IM,
            fromId = blockedPeer,
            fromName = "Test Resident",
            text = "Visible outgoing reply",
            sessionId = blockedSession,
            outgoing = true,
            timestampMs = 9_000L,
            peerName = "Alice Restricted",
            isHistorical = true,
            serverMessageId = "20000000-0000-11f1-8000-000000000102",
        )
        val ims = listOf(outgoingAllowed, incomingBlocked)

        applyRlvaCommand(app, lockObjectId, "@recvim=n")
        host.chatNavigationState.clearActiveImOrConference()

        val imConvId = ChatTranslationController.imConversationId(blockedPeer.toString())
        host.toggleChatTranslationThreadAuto(imConvId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Messages(
                    host = host,
                    ims = ims,
                    target = null,
                    isConnected = true,
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Inbox preview hides the newer blocked incoming server DM and shows the outgoing reply.
        assertEquals(0, composeRule.onAllNodesWithText("Hidden secret server DM", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Visible outgoing reply", substring = true).assertIsDisplayed()

        // 2. Opening the thread hides the blocked incoming row, hides Load Older, and omits it from inline search.
        composeRule.runOnIdle {
            host.chatNavigationState.openImPeer(blockedPeer, "Alice Restricted")
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithText("Hidden secret server DM", substring = true).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText("Visible outgoing reply", substring = true).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("im_load_older_history_button").fetchSemanticsNodes().size)
        assertFalse(
            "Hidden restricted incoming server DM must not enter auto-translation state",
            host.chatTranslationController.messageStates.value.containsKey(incomingBlocked.id),
        )

        val _ = composeRule.onNodeWithTag("im_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_search_input").performTextInput("Hidden secret")
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("1 / 1", substring = true).fetchSemanticsNodes().size)

        // 3. Releasing @recvim=y restores the incoming server DM and the Load Older button.
        composeRule.runOnIdle {
            applyRlvaCommand(app, lockObjectId, "@recvim=y")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Hidden secret server DM", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_load_older_history_button").assertIsDisplayed()
    }
}
