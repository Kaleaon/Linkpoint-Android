package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BubbleChatPanelConferenceRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(app.host.session, "_friends", emptyList<Friend>())
        conferenceSessionsFlow(app).value = emptyMap()
        app.host.conferenceTarget.value = null
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun conferenceSessionsFlow(app: TestLinkpointApp): MutableStateFlow<Map<UUID, ConferenceSession>> {
        val field = app.host.session.javaClass.getDeclaredField("_conferenceSessions").apply { isAccessible = true }
        return field.get(app.host.session) as MutableStateFlow<Map<UUID, ConferenceSession>>
    }

    private fun configureConnectedSession(
        session: ViewerSession,
        selfId: UUID,
        friends: List<Friend>,
    ) {
        val sessionId = UUID.randomUUID()
        ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(session, selfId)
        }
        ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply {
            isAccessible = true
            set(session, sessionId)
        }
        ViewerSession::class.java.getDeclaredField("login").apply {
            isAccessible = true
            set(
                session,
                LoginResult(
                    agentId = selfId.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 42,
                    simIp = "127.0.0.1",
                    simPort = 9000,
                    seedCapability = "",
                    firstName = "Self",
                    lastName = "Tester",
                    regionX = 1000,
                    regionY = 1000,
                    message = "Welcome",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
        }
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        ViewerSession::class.java.getDeclaredField("circuit").apply {
            isAccessible = true
            set(session, activeCircuit)
        }
        setSessionFlow(session, "_friends", friends)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
    }

    @Test
    fun escalatingPrivateImInBubbleOpensConferenceWithoutMutatingHostConferenceTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        val aliceId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002")
        val bobId = UUID.fromString("cccccccc-0000-4000-8000-000000000003")
        configureConnectedSession(
            session = app.host.session,
            selfId = selfId,
            friends = listOf(
                Friend(id = aliceId, name = "Alice", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = bobId, name = "Bob", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        conferenceSessionsFlow(app).value = emptyMap()
        app.host.conferenceTarget.value = null
        val reportedKeys = mutableListOf<String?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                BubbleChatPanel(
                    host = app.host,
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.PRIVATE_IM,
                        targetId = aliceId,
                        displayName = "Alice",
                    ),
                    onOpenInFullApp = {},
                    onActiveConversationChanged = { reportedKeys += it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_header_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_overflow_add_to_conference_item").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_participant_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$bobId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").performClick()
        composeRule.waitForIdle()

        val newConfId = app.host.session.conferenceSessions.value.keys.single()
        val _ = composeRule.onNodeWithTag("conference_session_view").assertIsDisplayed()
        assertEquals(BackgroundNotificationManager.conferenceChatKey(newConfId), reportedKeys.lastOrNull())
        assertNull(app.host.conferenceTarget.value)
    }

    @Test
    fun activeConferenceDeepLinkOpensConferenceConversationViewAndReportsActiveKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val confId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        conferenceSessionsFlow(app).value = mapOf(
            confId to ConferenceSession(
                sessionId = confId,
                title = "Design Review",
                participantIds = setOf(aliceId),
                participantNames = mapOf(aliceId to "Alice"),
                startedAtMs = 1_000L,
            ),
        )
        val reportedKeys = mutableListOf<String?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                BubbleChatPanel(
                    host = app.host,
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.CONFERENCE_CHAT,
                        targetId = confId,
                        displayName = "Design Review",
                    ),
                    onOpenInFullApp = {},
                    onActiveConversationChanged = { reportedKeys += it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bubble_chat_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_session_view").assertIsDisplayed()
        assertEquals(BackgroundNotificationManager.conferenceChatKey(confId), reportedKeys.lastOrNull())
    }

    @Test
    fun endedConferenceDeepLinkRendersEndedSessionState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val endedConfId = UUID.randomUUID()
        conferenceSessionsFlow(app).value = emptyMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                BubbleChatPanel(
                    host = app.host,
                    deepLink = NotificationDeepLink(
                        destination = NotificationDestination.CONFERENCE_CHAT,
                        targetId = endedConfId,
                        displayName = "Ended Sync",
                    ),
                    onOpenInFullApp = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bubble_chat_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_session_ended_state").assertIsDisplayed()
    }
}
