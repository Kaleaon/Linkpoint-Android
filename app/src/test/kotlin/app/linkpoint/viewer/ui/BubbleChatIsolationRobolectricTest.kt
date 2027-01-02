package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class BubbleChatIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        field.set(session, selfId)
    }

    @Test
    fun twoConcurrentBubblePanelsKeepIndependentTargetsAndSendToOriginalPeer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.outboundChatQueue.clear()

        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.RECONNECTING)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Resident",
                    text = "Hey from Alice",
                    timestampMs = 1_000L,
                    sessionId = Messages.imSessionId(selfId, peerA),
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerB,
                    fromName = "Bob Resident",
                    text = "Hey from Bob",
                    timestampMs = 2_000L,
                    sessionId = Messages.imSessionId(selfId, peerB),
                ),
            ),
        )

        var showBubbleB by mutableStateOf(false)
        val reportedKeysA = mutableListOf<String?>()
        val reportedKeysB = mutableListOf<String?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("bubble_a_host"),
                    ) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.PRIVATE_IM,
                                targetId = peerA,
                                displayName = "Alice Resident",
                            ),
                            onOpenInFullApp = {},
                            onActiveConversationChanged = { reportedKeysA += it },
                        )
                    }
                    if (showBubbleB) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bubble_b_host"),
                        ) {
                            BubbleChatPanel(
                                host = host,
                                deepLink = NotificationDeepLink(
                                    destination = NotificationDestination.PRIVATE_IM,
                                    targetId = peerB,
                                    displayName = "Bob Resident",
                                ),
                                onOpenInFullApp = {},
                                onActiveConversationChanged = { reportedKeysB += it },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(BackgroundNotificationManager.privateImKey(peerA), reportedKeysA.lastOrNull())

        showBubbleB = true
        composeRule.waitForIdle()

        assertEquals(BackgroundNotificationManager.privateImKey(peerA), reportedKeysA.lastOrNull())
        assertEquals(BackgroundNotificationManager.privateImKey(peerB), reportedKeysB.lastOrNull())

        val _ = composeRule
            .onNode(hasTestTag("bubble_chat_header_title") and hasAnyAncestor(hasTestTag("bubble_a_host")))
            .assertTextContains("Alice Resident", substring = true)
        val _ = composeRule
            .onNode(hasTestTag("bubble_chat_header_title") and hasAnyAncestor(hasTestTag("bubble_b_host")))
            .assertTextContains("Bob Resident", substring = true)

        composeRule
            .onNode(hasTestTag("chat_composer_input") and hasAnyAncestor(hasTestTag("bubble_a_host")))
            .performTextInput("Reply to Alice")
        val _ = composeRule
            .onNode(hasTestTag("chat_composer_send") and hasAnyAncestor(hasTestTag("bubble_a_host")))
            .performClick()
        composeRule.waitForIdle()

        composeRule
            .onNode(hasTestTag("chat_composer_input") and hasAnyAncestor(hasTestTag("bubble_b_host")))
            .performTextInput("Reply to Bob")
        val _ = composeRule
            .onNode(hasTestTag("chat_composer_send") and hasAnyAncestor(hasTestTag("bubble_b_host")))
            .performClick()
        composeRule.waitForIdle()

        val queued = host.outboundChatQueue.pendingMessages.value
        assertEquals(2, queued.size)
        val firstTarget = queued[0].target as OutboundChatTarget.PrivateIm
        assertEquals(peerA, firstTarget.peerId)
        assertEquals("Alice Resident", firstTarget.peerName)
        assertEquals("Reply to Alice", queued[0].text)

        val secondTarget = queued[1].target as OutboundChatTarget.PrivateIm
        assertEquals(peerB, secondTarget.peerId)
        assertEquals("Bob Resident", secondTarget.peerName)
        assertEquals("Reply to Bob", queued[1].text)

        assertNull(
            "Opening and replying in bubbles must not populate ViewerHost.chatNavigationState",
            host.chatNavigationState.state.value.activeImPeer,
        )
    }

    @Test
    fun pressingBackInSecondBubbleKeepsFirstBubbleNotificationKeyAndMainActivityState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val mainGroupId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        host.chatNavigationState.openGroup(mainGroupId, "Main Builders")

        val tokenA = Any()
        val tokenB = Any()
        val keyA = BackgroundNotificationManager.privateImKey(peerA)
        val keyB = BackgroundNotificationManager.privateImKey(peerB)
        val backCd = app.getString(UiComponentsR.string.chat_action_back_cd)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("bubble_a_host"),
                    ) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.PRIVATE_IM,
                                targetId = peerA,
                                displayName = "Alice Resident",
                            ),
                            onOpenInFullApp = {},
                            onActiveConversationChanged = { key ->
                                if (key != null) {
                                    host.backgroundNotifications.registerOpenBubbleConversation(tokenA, key)
                                } else {
                                    host.backgroundNotifications.unregisterOpenBubbleConversation(tokenA)
                                }
                            },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("bubble_b_host"),
                    ) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.PRIVATE_IM,
                                targetId = peerB,
                                displayName = "Bob Resident",
                            ),
                            onOpenInFullApp = {},
                            onActiveConversationChanged = { key ->
                                if (key != null) {
                                    host.backgroundNotifications.registerOpenBubbleConversation(tokenB, key)
                                } else {
                                    host.backgroundNotifications.unregisterOpenBubbleConversation(tokenB)
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyA))
        assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyB))
        assertEquals(mainGroupId, host.chatNavigationState.state.value.activeGroup?.groupId)

        val _ = composeRule
            .onNode(hasContentDescription(backCd) and hasAnyAncestor(hasTestTag("bubble_b_host")))
            .performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Pressing Back in Bubble B must keep Bubble A registered in BackgroundNotificationManager",
            host.backgroundNotifications.isConversationOpenInBubble(keyA),
        )
        assertFalse(
            "Pressing Back in Bubble B must unregister Bubble B's conversation key",
            host.backgroundNotifications.isConversationOpenInBubble(keyB),
        )
        assertEquals(
            "Pressing Back in a bubble must leave MainActivity's active group untouched",
            mainGroupId,
            host.chatNavigationState.state.value.activeGroup?.groupId,
        )
        assertNull(host.chatNavigationState.state.value.activeImPeer)

        host.backgroundNotifications.unregisterOpenBubbleConversation(tokenA)
        host.backgroundNotifications.unregisterOpenBubbleConversation(tokenB)
    }

    @Test
    fun openingImConferenceAndGroupBubblesPreservesHostTargetsAndMainActivitySelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val mainImPeerId = UUID.randomUUID()
        val mainGroupId = UUID.randomUUID()
        val pendingImTarget = UUID.randomUUID() to "Pending IM"
        val pendingConfTarget = UUID.randomUUID() to "Pending Conf"
        val pendingGroupTarget = UUID.randomUUID() to "Pending Group"

        val bubbleImPeerId = UUID.randomUUID()
        val bubbleConfId = UUID.randomUUID()
        val bubbleGroupId = UUID.randomUUID()

        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                bubbleConfId to ConferenceSession(
                    sessionId = bubbleConfId,
                    title = "Bubble Conf",
                    participantIds = setOf(bubbleImPeerId),
                    participantNames = mapOf(bubbleImPeerId to "Bubble Peer"),
                    startedAtMs = 1_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = bubbleGroupId, name = "Bubble Group", acceptNotices = true)),
        )

        host.chatNavigationState.openImPeer(mainImPeerId, "Main Peer")
        host.chatNavigationState.openGroup(mainGroupId, "Main Group")
        host.imTarget.value = pendingImTarget
        host.conferenceTarget.value = pendingConfTarget
        host.groupTarget.value = pendingGroupTarget

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.PRIVATE_IM,
                                targetId = bubbleImPeerId,
                                displayName = "Bubble Peer",
                            ),
                            onOpenInFullApp = {},
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.CONFERENCE_CHAT,
                                targetId = bubbleConfId,
                                displayName = "Bubble Conf",
                            ),
                            onOpenInFullApp = {},
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        BubbleChatPanel(
                            host = host,
                            deepLink = NotificationDeepLink(
                                destination = NotificationDestination.GROUP_CHAT,
                                targetId = bubbleGroupId,
                                displayName = "Bubble Group",
                            ),
                            onOpenInFullApp = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(pendingImTarget, host.imTarget.value)
        assertEquals(pendingConfTarget, host.conferenceTarget.value)
        assertEquals(pendingGroupTarget, host.groupTarget.value)
        assertEquals(mainImPeerId, host.chatNavigationState.state.value.activeImPeer?.peerId)
        assertEquals(mainGroupId, host.chatNavigationState.state.value.activeGroup?.groupId)
        assertNull(host.chatNavigationState.state.value.activeConferenceId)
    }

    @Test
    fun hostResetEpochClearsBubbleLocalStoreOnClearAllAndAccountSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val peerA = UUID.randomUUID()
        val bubbleStore = ChatNavigationStateStore()
        var deepLinkVersion by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                BubbleChatPanel(
                    host = host,
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.PRIVATE_IM,
                        targetId = peerA,
                        displayName = "Alice Resident",
                    ),
                    deepLinkVersion = deepLinkVersion,
                    chatNavigationState = bubbleStore,
                    onOpenInFullApp = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(peerA, bubbleStore.state.value.activeImPeer?.peerId)

        // Logout / clearAll increments host resetEpoch and must clear the bubble-local store.
        host.chatNavigationState.clearAll()
        composeRule.waitForIdle()

        assertNull(bubbleStore.state.value.activeImPeer)

        // Re-open the bubble thread, bind initial account (no reset), then switch account (resets).
        deepLinkVersion += 1
        composeRule.waitForIdle()
        assertEquals(peerA, bubbleStore.state.value.activeImPeer?.peerId)

        host.chatNavigationState.bindAccount("account-one")
        composeRule.waitForIdle()
        assertEquals(peerA, bubbleStore.state.value.activeImPeer?.peerId)

        host.chatNavigationState.bindAccount("account-two")
        composeRule.waitForIdle()
        assertNull(
            "Switching accounts via bindAccount() must reset the bubble-local navigation store",
            bubbleStore.state.value.activeImPeer,
        )
    }

    @Test
    fun navigatingWithinBubbleUpdatesHeaderTitleAndOpenInFullAppDeepLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Resident",
                    text = "Hi Alice",
                    timestampMs = 1_000L,
                    sessionId = Messages.imSessionId(selfId, peerA),
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerB,
                    fromName = "Bob Resident",
                    text = "Hi Bob",
                    timestampMs = 2_000L,
                    sessionId = Messages.imSessionId(selfId, peerB),
                ),
            ),
        )

        var openedDeepLink: NotificationDeepLink? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                BubbleChatPanel(
                    host = host,
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.PRIVATE_IM,
                        targetId = peerA,
                        displayName = "Alice Resident",
                    ),
                    onOpenInFullApp = { openedDeepLink = it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bubble_chat_header_title").assertTextContains("Alice Resident", substring = true)

        val backCd = app.getString(UiComponentsR.string.chat_action_back_cd)
        val _ = composeRule.onNode(hasContentDescription(backCd)).performClick()
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("bubble_chat_header_title")
            .assertTextContains(app.getString(FeatureSocialR.string.bubble_chat_title_default), substring = true)

        val _ = composeRule.onNodeWithTag("im_thread_row_$peerB").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bubble_chat_header_title").assertTextContains("Bob Resident", substring = true)

        val _ = composeRule.onNodeWithTag("bubble_chat_open_in_app_button").performClick()
        composeRule.waitForIdle()

        assertEquals(
            NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerB,
                displayName = "Bob Resident",
            ),
            openedDeepLink,
        )
        assertNull(host.chatNavigationState.state.value.activeImPeer)
    }

    @Test
    fun onNewIntentUpdatesOnlyTargetBubbleActivityAndPreservesOtherBubbleAndHostState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val mainGroupId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val peerC = UUID.randomUUID()
        host.chatNavigationState.openGroup(mainGroupId, "Main Group")

        val keyA = BackgroundNotificationManager.privateImKey(peerA)
        val keyB = BackgroundNotificationManager.privateImKey(peerB)
        val keyC = BackgroundNotificationManager.privateImKey(peerC)

        val intentA = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerA,
            displayName = "Alice Resident",
        ).applyToIntent(Intent(app, BubbleChatActivity::class.java))
        val intentB = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerB,
            displayName = "Bob Resident",
        ).applyToIntent(Intent(app, BubbleChatActivity::class.java))

        val controllerA = Robolectric.buildActivity(BubbleChatActivity::class.java, intentA).setup()
        val controllerB = Robolectric.buildActivity(BubbleChatActivity::class.java, intentB).setup()
        try {
            Shadows.shadowOf(controllerA.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyA))
            assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyB))
            assertEquals(mainGroupId, host.chatNavigationState.state.value.activeGroup?.groupId)
            assertNull(host.chatNavigationState.state.value.activeImPeer)

            val intentC = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerC,
                displayName = "Carol Resident",
            ).applyToIntent(Intent(app, BubbleChatActivity::class.java))
            val _ = controllerA.newIntent(intentC)
            Shadows.shadowOf(controllerA.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertFalse(host.backgroundNotifications.isConversationOpenInBubble(keyA))
            assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyB))
            assertTrue(host.backgroundNotifications.isConversationOpenInBubble(keyC))
            assertEquals(mainGroupId, host.chatNavigationState.state.value.activeGroup?.groupId)
            assertNull(host.chatNavigationState.state.value.activeImPeer)
        } finally {
            val _ = controllerB.pause().stop().destroy()
            val _ = controllerA.pause().stop().destroy()
        }
        assertFalse(host.backgroundNotifications.isConversationOpenInBubble(keyB))
        assertFalse(host.backgroundNotifications.isConversationOpenInBubble(keyC))
    }
}
