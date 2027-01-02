package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.setShowChatTimestamps
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ChatImComposeAndCloseRobolectricTest {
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
    fun emptyMessagesNewMessageOpensResidentPickerAndStartsConversation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val nearbyId = UUID.randomUUID()
        val directoryId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = friendId, name = "Alice Friend", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
                Friend(id = selfId, name = "Self Avatar", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = nearbyId, name = "Bob Nearby", x = 10, y = 10, z = 25, distance = 8.0),
            ),
        )
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                people = listOf(
                    DirPeopleResult(agentId = directoryId, firstName = "Cara", lastName = "Directory", online = true),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }

        val emptyCta = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
        val _ = emptyCta.assertIsDisplayed()
        val _ = emptyCta.assertHeightIsAtLeast(48.dp)
        val _ = emptyCta.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_resident_sheet").assertIsDisplayed()
        val friendsTab = composeRule.onNodeWithTag("im_compose_tab_friends")
        val nearbyTab = composeRule.onNodeWithTag("im_compose_tab_nearby")
        val searchTab = composeRule.onNodeWithTag("im_compose_tab_search")
        val _ = friendsTab.assertIsDisplayed()
        val _ = friendsTab.assertHeightIsAtLeast(48.dp)
        val _ = nearbyTab.assertIsDisplayed()
        val _ = nearbyTab.assertHeightIsAtLeast(48.dp)
        val _ = searchTab.assertIsDisplayed()
        val _ = searchTab.assertHeightIsAtLeast(48.dp)

        val friendRow = composeRule.onNodeWithTag("im_compose_resident_row_$friendId")
        val _ = friendRow.assertIsDisplayed()
        val _ = friendRow.assertWidthIsAtLeast(48.dp)
        val _ = friendRow.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_compose_online_dot_$friendId", useUnmergedTree = true).assertIsDisplayed()
        val friendImButton = composeRule.onNodeWithTag("im_compose_im_button_$friendId")
        val _ = friendImButton.assertIsDisplayed()
        val _ = friendImButton.assertHeightIsAtLeast(48.dp)
        val _ = friendRow.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = friendRow.assertIsFocused()

        composeRule.onNodeWithTag("im_compose_resident_row_$selfId").assertDoesNotExist()

        // Switch to NEARBY tab to verify distance-sorted nearby residents and meter pill.
        val _ = nearbyTab.performClick()
        composeRule.waitForIdle()
        val nearbyRow = composeRule.onNodeWithTag("im_compose_resident_row_$nearbyId")
        val _ = nearbyRow.assertIsDisplayed()
        val _ = nearbyRow.assertWidthIsAtLeast(48.dp)
        val _ = nearbyRow.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_compose_distance_pill_$nearbyId", useUnmergedTree = true).assertIsDisplayed()
        val _ = nearbyRow.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = nearbyRow.assertIsFocused()

        // Switch to SEARCH tab and query directory results.
        val _ = searchTab.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_compose_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("im_compose_search_input").performTextInput("Cara")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_compose_resident_row_$directoryId").assertIsDisplayed()

        // Selecting a resident opens their 1-to-1 conversation immediately.
        val directoryRow = composeRule.onNodeWithTag("im_compose_resident_row_$directoryId")
        val _ = directoryRow.assertHeightIsAtLeast(48.dp)
        val _ = directoryRow.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("im_compose_resident_sheet").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("im_header_more_button").assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_switcher_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_chip_$directoryId").assertDoesNotExist()
        assertTrue(
            composeRule.onAllNodesWithText("Cara Directory").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun imComposeSearchTabRendersFriendshipControlsAndDirectUuidFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val offeredId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val directUuid = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = friendId, name = "Nova Friend", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            ),
        )
        setSessionFlow(host.session, "_outgoingFriendRequests", setOf(offeredId))
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                people = listOf(
                    DirPeopleResult(agentId = friendId, firstName = "Nova", lastName = "Friend", online = true),
                    DirPeopleResult(agentId = offeredId, firstName = "Nova", lastName = "Offered", online = false),
                    DirPeopleResult(agentId = strangerId, firstName = "Nova", lastName = "Stranger", online = true),
                ),
            ),
        )
        setSessionFlow(host.session, "_knownNames", mapOf(directUuid to "Direct Resident"))

        var selectedPeer: Pair<UUID, String>? = null
        composeRule.setContent {
            ImComposeResidentSheet(
                host = host,
                isConnected = false,
                onDismiss = {},
                onSelectResident = { id, name -> selectedPeer = id to name },
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_input").performTextInput("Nova")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_friend_badge_$friendId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_compose_offered_badge_$offeredId", useUnmergedTree = true).assertIsDisplayed()
        val addBtn = composeRule.onNodeWithTag("im_compose_add_friend_button_$strangerId")
        val _ = addBtn.assertIsDisplayed()
        val _ = addBtn.assertHeightIsAtLeast(48.dp)

        // Disconnected ADD shows inline feedback rather than crashing.
        val _ = addBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_compose_status_message").assertIsDisplayed()

        // Direct UUID fallback works and opens IM on tap.
        composeRule.onNodeWithTag("im_compose_search_input").performSemanticsAction(SemanticsActions.SetText) {
            assertTrue(it(AnnotatedString(directUuid.toString())))
        }
        composeRule.waitForIdle()
        val directRow = composeRule.onNodeWithTag("im_compose_resident_row_$directUuid")
        val _ = directRow.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_compose_im_button_$directUuid").performClick()
        composeRule.waitForIdle()
        assertEquals(directUuid to "Direct Resident", selectedPeer)
    }

    @Test
    fun imComposeSearchAddFriendDispatchesRequestAndTransitionsToOfferedWhenConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            setSessionSelfId(host.session, selfId)
            val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionField.isAccessible = true
            sessionField.set(host.session, sessionId)
            val loginField = ViewerSession::class.java.getDeclaredField("login")
            loginField.isAccessible = true
            loginField.set(
                host.session,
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
            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            circuitField.set(host.session, circuit)
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            setSessionFlow(host.session, "_outgoingFriendRequests", emptySet<UUID>())
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    people = listOf(
                        DirPeopleResult(agentId = strangerId, firstName = "Lyra", lastName = "Sunspire", online = true),
                    ),
                ),
            )

            composeRule.setContent {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("im_compose_search_input").performTextInput("Lyra")
            composeRule.waitForIdle()

            val addBtn = composeRule.onNodeWithTag("im_compose_add_friend_button_$strangerId")
            val _ = addBtn.assertIsDisplayed()
            val _ = addBtn.performClick()
            composeRule.waitForIdle()

            assertTrue(strangerId in host.session.outgoingFriendRequests.value)
            val _ = composeRule.onNodeWithTag("im_compose_offered_badge_$strangerId", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("im_compose_add_friend_button_$strangerId").assertDoesNotExist()
        } finally {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(host.session, "_outgoingFriendRequests", emptySet<UUID>())
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun closeFromRowChipAndHeaderRemovesThreadClearsDraftAndUnreadAndReopensOnNewerImOrLure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val sessionA = Messages.imSessionId(selfId, peerA)
        val sessionB = Messages.imSessionId(selfId, peerB)

        setSessionSelfId(host.session, selfId)
        val initialEntries = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice Resident",
                text = "Hello Alice",
                sessionId = sessionA,
                outgoing = false,
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = peerB,
                fromName = "Bob Resident",
                text = "Hello Bob",
                sessionId = sessionB,
                outgoing = false,
                timestampMs = 2_000L,
            ),
        )
        setSessionFlow(host.session, "_chat", initialEntries)
        setSessionFlow(
            host.session,
            "_chatUnreadState",
            ChatUnreadState(imCounts = mapOf(sessionA to 3, sessionB to 1)),
        )
        host.chatDrafts.setDraft(ChatDraftKey.Im(peerA), "Unsent draft to Alice")
        host.chatDrafts.setDraft(ChatDraftKey.Im(peerB), "Unsent draft to Bob")
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }

        // Populated inbox exposes New message button and both threads.
        val headerNewMsg = composeRule.onNodeWithTag("im_inbox_new_message_button")
        val _ = headerNewMsg.assertIsDisplayed()
        val _ = headerNewMsg.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerA").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerB").assertIsDisplayed()

        // Close peerA from its inbox row action menu.
        val rowMenuA = composeRule.onNodeWithTag("im_thread_menu_row_$peerA")
        val _ = rowMenuA.assertWidthIsAtLeast(48.dp)
        val _ = rowMenuA.assertHeightIsAtLeast(48.dp)
        val _ = rowMenuA.performClick()
        composeRule.waitForIdle()
        val rowCloseA = composeRule.onNodeWithTag("im_thread_close_row_$peerA")
        val _ = rowCloseA.assertHeightIsAtLeast(48.dp)
        val _ = rowCloseA.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("im_thread_row_$peerA").assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_chip_$peerA").assertDoesNotExist()
        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Im(peerA)))
        assertEquals(0, host.session.chatUnreadState.value.imCounts[sessionA] ?: 0)
        assertTrue(peerA in host.dismissedImThreads.dismissedAtMs.value)

        // Open peerB, then close it from the conversation header overflow menu and verify return to inbox.
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerB").performClick()
        composeRule.waitForIdle()
        val headerMore = composeRule.onNodeWithTag("im_header_more_button")
        val _ = headerMore.assertIsDisplayed()
        val _ = headerMore.assertWidthIsAtLeast(48.dp)
        val _ = headerMore.assertHeightIsAtLeast(48.dp)
        val _ = headerMore.performClick()
        composeRule.waitForIdle()
        val headerClose = composeRule.onNodeWithTag("im_header_close_button")
        val _ = headerClose.assertIsDisplayed()
        val _ = headerClose.assertHeightIsAtLeast(48.dp)
        val _ = headerClose.performClick()
        composeRule.waitForIdle()

        assertEquals("", host.chatDrafts.draftFor(ChatDraftKey.Im(peerB)))
        assertEquals(0, host.session.chatUnreadState.value.imCounts[sessionB] ?: 0)
        val _ = composeRule.onNodeWithTag("im_empty_state").assertIsDisplayed()

        // A newer message from peerA automatically restores peerA to inbox and chip strip.
        composeRule.runOnUiThread {
            setSessionFlow(
                host.session,
                "_chat",
                initialEntries + ChatEntry(
                    id = 3L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Resident",
                    text = "Are you still around?",
                    sessionId = sessionA,
                    outgoing = false,
                    timestampMs = 5_000L,
                ),
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerA").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_chip_$peerA").assertIsDisplayed()

        // Close peerA from the horizontal switcher chip.
        val chipCloseA = composeRule.onNodeWithTag("im_thread_close_chip_$peerA")
        val _ = chipCloseA.assertWidthIsAtLeast(48.dp)
        val _ = chipCloseA.assertHeightIsAtLeast(48.dp)
        val _ = chipCloseA.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("im_thread_row_$peerA").assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_chip_$peerA").assertDoesNotExist()

        // A pending teleport lure from peerB automatically restores peerB.
        composeRule.runOnUiThread {
            setSessionFlow(
                host.session,
                "_offers",
                listOf(
                    PendingOffer.Lure(
                        id = UUID.randomUUID(),
                        fromName = "Bob Resident",
                        text = "Join me at Sandbox",
                        fromAgentId = peerB,
                    ),
                ),
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerB").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_chip_$peerB").assertIsDisplayed()
    }

    @Test
    fun openingUnreadImThreadTriggersCatchUpDigestBeforeClearingUnreadCount() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val sessionId = Messages.imSessionId(selfId, peerId)
        val threadKey = ChatIntelligenceController.imThreadKey(peerId.toString())

        setSessionSelfId(host.session, selfId)
        host.setChatAiDigestEnabled(true)
        host.setChatAiDigestUnreadThreshold(5)
        host.chatIntelligenceController.resetSessionState()

        val unreadEntries = (1..6).map { idx ->
            ChatEntry(
                id = idx.toLong(),
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Alice Resident",
                text = if (idx == 3) "Meet at secondlife://Moonbay/64/64/25" else "Unread IM $idx?",
                sessionId = sessionId,
                outgoing = false,
                timestampMs = idx * 1_000L,
            )
        }
        setSessionFlow(host.session, "_chat", unreadEntries)
        setSessionFlow(
            host.session,
            "_chatUnreadState",
            ChatUnreadState(imCounts = mapOf(sessionId to 6)),
        )
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_thread_row_$peerId").performClick()
        composeRule.waitForIdle()
        val unreadAfter = host.session.chatUnreadState.value.imCounts[sessionId] ?: 0
        val digestState = host.chatIntelligenceController.digestStates.value[threadKey]
        assertEquals("Expected unread count to be cleared after ImUnreadCaptureEffect", 0, unreadAfter)
        assertTrue(
            "Expected catch-up digest to be triggered when opening unread IM thread, digestStates=${host.chatIntelligenceController.digestStates.value}, unreadAfter=$unreadAfter",
            digestState != null,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun imComposeResidentCardRespectsMetroTileGeometryAndRoundedPackShapes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val nearbyId = UUID.randomUUID()
        val directUuid = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = friendId,
                    name = "Metro Friend",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = nearbyId, name = "Metro Nearby", x = 12, y = 12, z = 25, distance = 8.0),
            ),
        )
        setSessionFlow(host.session, "_knownNames", mapOf(directUuid to "Direct Metro Resident"))

        var activePack by mutableStateOf(LayoutPacks.METRO)
        var observedLook: ResolvedLook? = null
        var observedSurfaceLow = Color.Unspecified
        var observedSurfaceHigh = Color.Unspecified
        var observedSurfaceContainer = Color.Unspecified
        var observedOk = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    observedLook = LocalLinkpointLook.current
                    observedSurfaceLow = MaterialTheme.colorScheme.surfaceContainerLow
                    observedSurfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
                    observedSurfaceContainer = MaterialTheme.colorScheme.surfaceContainer
                    observedOk = LocalLinkpoint.current.ok
                    ImComposeResidentSheet(
                        host = host,
                        isConnected = false,
                        onDismiss = {},
                        onSelectResident = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Metro resolves sharp RectangleShape for badge/statusDot and null for cardBorder.
        assertEquals(RectangleShape, observedLook?.badgeShape)
        assertEquals(RectangleShape, observedLook?.statusDotShape)
        assertNull(observedLook?.cardBorder)

        val friendAvatarTag = "im_compose_avatar_$friendId"
        val friendDotTag = "im_compose_online_dot_$friendId"
        val _ = composeRule.onNodeWithTag(friendAvatarTag, useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(friendDotTag, useUnmergedTree = true).assertIsDisplayed()

        val metroAvatarBitmap = captureNodeBitmap(rootView, friendAvatarTag, useUnmergedTree = true)
        val metroAvatarCorner = Color(metroAvatarBitmap.getPixel(0, 0))
        assertTrue(
            "Metro avatar must have sharp 0dp corners and no raw border (top-left=$metroAvatarCorner, expected=$observedSurfaceHigh)",
            colorsClose(metroAvatarCorner, observedSurfaceHigh),
        )

        val metroDotBitmap = captureNodeBitmap(rootView, friendDotTag, useUnmergedTree = true)
        val metroDotInnerCorner = Color(metroDotBitmap.getPixel(2, 2))
        assertTrue(
            "Metro status dot must have sharp 0dp corners (inner corner (2,2)=$metroDotInnerCorner, expected=$observedOk)",
            colorsClose(metroDotInnerCorner, observedOk),
        )

        // Nearby tab distance pill must be sharp and borderless under Metro.
        val _ = composeRule.onNodeWithTag("im_compose_tab_nearby").performClick()
        composeRule.waitForIdle()
        val distancePillTag = "im_compose_distance_pill_$nearbyId"
        val _ = composeRule.onNodeWithTag(distancePillTag, useUnmergedTree = true).assertIsDisplayed()
        val metroDistanceBitmap = captureNodeBitmap(rootView, distancePillTag, useUnmergedTree = true)
        val metroDistanceCorner = Color(metroDistanceBitmap.getPixel(0, 0))
        assertTrue(
            "Metro distance pill must have sharp borderless corners (top-left=$metroDistanceCorner, expected=$observedSurfaceContainer)",
            colorsClose(metroDistanceCorner, observedSurfaceContainer),
        )

        // Direct UUID fallback hides the status dot while still rendering a sharp avatar under Metro.
        val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_input").performSemanticsAction(SemanticsActions.SetText) {
            assertTrue(it(AnnotatedString(directUuid.toString())))
        }
        composeRule.waitForIdle()
        val directAvatarTag = "im_compose_avatar_$directUuid"
        val _ = composeRule.onNodeWithTag(directAvatarTag, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("im_compose_online_dot_$directUuid", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("im_compose_offline_dot_$directUuid", useUnmergedTree = true).assertDoesNotExist()
        val directAvatarBitmap = captureNodeBitmap(rootView, directAvatarTag, useUnmergedTree = true)
        val directAvatarCorner = Color(directAvatarBitmap.getPixel(0, 0))
        assertTrue(
            "Metro direct UUID avatar must have sharp 0dp corners (top-left=$directAvatarCorner, expected=$observedSurfaceHigh)",
            colorsClose(directAvatarCorner, observedSurfaceHigh),
        )

        // Switch back to Friends tab and switch pack to Liquid Glass to verify circular corners are preserved.
        val _ = composeRule.onNodeWithTag("im_compose_tab_friends").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_input").performSemanticsAction(SemanticsActions.SetText) {
            assertTrue(it(AnnotatedString("")))
        }
        composeRule.runOnIdle { activePack = LayoutPacks.LIQUID_GLASS }
        composeRule.waitForIdle()

        assertNotEquals(RectangleShape, observedLook?.badgeShape)
        assertEquals(CircleShape, observedLook?.statusDotShape)

        val _ = composeRule.onNodeWithTag(friendAvatarTag, useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(friendDotTag, useUnmergedTree = true).assertIsDisplayed()

        val lgAvatarBitmap = captureNodeBitmap(rootView, friendAvatarTag, useUnmergedTree = true)
        val lgAvatarCorner = Color(lgAvatarBitmap.getPixel(0, 0))
        val lgAvatarTopCenter = Color(lgAvatarBitmap.getPixel(lgAvatarBitmap.width / 2, 4))
        assertTrue(
            "Liquid Glass avatar must keep circular corners (top-left=$lgAvatarCorner must match row surface=$observedSurfaceLow)",
            colorsClose(lgAvatarCorner, observedSurfaceLow),
        )
        assertTrue(
            "Liquid Glass avatar interior must be filled (top-center=$lgAvatarTopCenter, expected=$observedSurfaceHigh)",
            colorsClose(lgAvatarTopCenter, observedSurfaceHigh),
        )

        val lgDotBitmap = captureNodeBitmap(rootView, friendDotTag, useUnmergedTree = true)
        val lgDotInnerCorner = Color(lgDotBitmap.getPixel(2, 2))
        val lgDotCenter = Color(lgDotBitmap.getPixel(lgDotBitmap.width / 2, lgDotBitmap.height / 2))
        assertTrue(
            "Liquid Glass status dot must keep circular corners (inner corner (2,2)=$lgDotInnerCorner must not be ok=$observedOk)",
            !colorsClose(lgDotInnerCorner, observedOk),
        )
        assertTrue(
            "Liquid Glass status dot center must be filled (center=$lgDotCenter, expected=$observedOk)",
            colorsClose(lgDotCenter, observedOk),
        )
    }

    private fun colorsClose(a: Color, b: Color, tolerance: Float = 0.05f): Boolean = abs(a.red - b.red) <= tolerance &&
        abs(a.green - b.green) <= tolerance &&
        abs(a.blue - b.blue) <= tolerance

    private fun captureNodeBitmap(rootView: View, tag: String, useUnmergedTree: Boolean = false): Bitmap {
        composeRule.waitForIdle()
        val targetView = ShadowDialog.getLatestDialog()?.window?.decorView ?: rootView
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = targetView.width.coerceAtLeast(1),
            height = targetView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            targetView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun extractClipAndBorderShapes(layoutInfo: LayoutInfo): List<Shape> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName == "BackgroundElement") {
            return@mapNotNull null
        }
        val shapeField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("shape") }.getOrNull() }
            .firstOrNull()
        shapeField?.let { field ->
            field.isAccessible = true
            field.get(modifier) as? Shape
        }
    }

    @Test
    fun imComposeResidentCardFollowsResolvedLookShapeTokensAcrossSharpAndRoundedPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val onlineFriendId = UUID.randomUUID()
        val offlineFriendId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = onlineFriendId, name = "Alpha Online", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
                Friend(id = offlineFriendId, name = "Beta Offline", online = false, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            ),
        )

        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                capturedLook = LocalLinkpointLook.current
                ImComposeResidentSheet(
                    host = host,
                    isConnected = false,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        fun assertShapesForPack(
            expectedAvatarShape: Shape,
            expectedDotShape: Shape,
            hasCardBorder: Boolean,
            packLabel: String,
        ) {
            val onlineDotNode = composeRule
                .onNodeWithTag("im_compose_online_dot_$onlineFriendId", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val offlineDotNode = composeRule
                .onNodeWithTag("im_compose_offline_dot_$offlineFriendId", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val onlineDotShapes = extractClipAndBorderShapes(onlineDotNode.layoutInfo)
            val offlineDotShapes = extractClipAndBorderShapes(offlineDotNode.layoutInfo)
            assertEquals(
                "$packLabel online presence dot must have clip and border shapes (got $onlineDotShapes)",
                listOf(expectedDotShape, expectedDotShape),
                onlineDotShapes,
            )
            assertEquals(
                "$packLabel offline presence dot must have clip and border shapes (got $offlineDotShapes)",
                listOf(expectedDotShape, expectedDotShape),
                offlineDotShapes,
            )

            // The monogram Text("AO") is a direct child of the 40dp avatar container Box.
            val avatarBoxLayoutInfo = composeRule
                .onNodeWithText("AO", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .parentInfo
            assertTrue("$packLabel monogram text must have the 40dp avatar Box as parent", avatarBoxLayoutInfo != null)
            val avatarBoxShapes = extractClipAndBorderShapes(avatarBoxLayoutInfo!!)
            val expectedAvatarShapes = if (hasCardBorder) {
                listOf(expectedAvatarShape, expectedAvatarShape)
            } else {
                listOf(expectedAvatarShape)
            }
            assertEquals(
                "$packLabel 40dp avatar container must have expected clip/border shapes (got $avatarBoxShapes)",
                expectedAvatarShapes,
                avatarBoxShapes,
            )
        }

        // Sharp Art Deco (RULE_RAIL) pack: both avatar and presence dots must be sharp RectangleShape.
        val ruleRailLook = requireNotNull(capturedLook)
        assertEquals(RectangleShape, ruleRailLook.badgeShape)
        assertEquals(RectangleShape, ruleRailLook.statusDotShape)
        assertShapesForPack(
            expectedAvatarShape = RectangleShape,
            expectedDotShape = RectangleShape,
            hasCardBorder = ruleRailLook.cardBorder != null,
            packLabel = "RULE_RAIL",
        )

        // Rounded / pill pack (M3_EXPRESSIVE): avatar keeps pill badgeShape and presence dots keep CircleShape.
        composeRule.runOnIdle { activePack = LayoutPacks.M3_EXPRESSIVE }
        composeRule.waitForIdle()

        val roundedLook = requireNotNull(capturedLook)
        assertEquals(RoundedCornerShape(999.dp), roundedLook.badgeShape)
        assertEquals(CircleShape, roundedLook.statusDotShape)
        assertShapesForPack(
            expectedAvatarShape = roundedLook.badgeShape,
            expectedDotShape = CircleShape,
            hasCardBorder = roundedLook.cardBorder != null,
            packLabel = "M3_EXPRESSIVE",
        )
    }

    @Test
    fun imComposeSearchShowsSkeletonDuringLoadingAndTimeoutCardWithRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            setSessionSelfId(host.session, selfId)
            val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionField.isAccessible = true
            sessionField.set(host.session, sessionId)
            val loginField = ViewerSession::class.java.getDeclaredField("login")
            loginField.isAccessible = true
            loginField.set(
                host.session,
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
            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            circuitField.set(host.session, circuit)
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            setSessionFlow(host.session, "_gridSearch", GridSearchState())

            composeRule.setContent {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("im_compose_search_input").performTextInput("Cara")
            composeRule.mainClock.advanceTimeBy(300L)
            composeRule.waitForIdle()

            // Active PEOPLE search renders the skeleton card list instead of plain text.
            assertTrue(host.session.gridSearch.value.searching)
            assertEquals(GridSearchTab.PEOPLE, host.session.gridSearch.value.tab)
            val _ = composeRule.onNodeWithTag("im_compose_search_loading").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()
            composeRule.onNodeWithTag("im_compose_empty_state").assertDoesNotExist()

            // Simulated grid search timeout renders the timeout recovery card with Retry action.
            composeRule.runOnUiThread {
                setSessionFlow(
                    host.session,
                    "_gridSearch",
                    GridSearchState(
                        tab = GridSearchTab.PEOPLE,
                        query = "Cara",
                        searching = false,
                        hasSearched = true,
                        timedOut = true,
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("im_compose_search_timeout").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(app.getString(R.string.grid_search_timed_out)).assertIsDisplayed()
            val retryButton = composeRule.onNodeWithTag("im_compose_search_retry")
            val _ = retryButton.assertIsDisplayed()
            val _ = retryButton.assertWidthIsAtLeast(48.dp)
            val _ = retryButton.assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()

            // Tapping Retry immediately re-queries searchPeople and transitions back to loading.
            val _ = retryButton.performClick()
            composeRule.waitForIdle()

            assertTrue(host.session.gridSearch.value.searching)
            assertEquals(false, host.session.gridSearch.value.timedOut)
            assertEquals(GridSearchTab.PEOPLE, host.session.gridSearch.value.tab)
            assertEquals("Cara", host.session.gridSearch.value.query)
            val _ = composeRule.onNodeWithTag("skeleton_card_list").assertIsDisplayed()
            composeRule.onNodeWithTag("im_compose_search_timeout").assertDoesNotExist()
        } finally {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(host.session, "_gridSearch", GridSearchState())
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun imComposeSearchRetryWhileDisconnectedShowsStatusBannerWithoutThrowing() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_friends", emptyList<Friend>())
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Cara",
                searching = false,
                hasSearched = true,
                timedOut = true,
            ),
        )

        composeRule.setContent {
            ImComposeResidentSheet(
                host = host,
                isConnected = false,
                onDismiss = {},
                onSelectResident = { _, _ -> },
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_input").performTextInput("Cara")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_search_timeout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_compose_search_retry").performClick()
        composeRule.waitForIdle()

        assertEquals(false, host.session.gridSearch.value.searching)
        val _ = composeRule.onNodeWithTag("im_compose_status_message").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)).assertIsDisplayed()
    }

    @Test
    fun imComposeSearchIgnoresStaleTimeoutsFromOtherTabsShortQueriesAndDirectUuid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val directUuid = UUID.randomUUID()
        setSessionSelfId(host.session, UUID.randomUUID())
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_friends", emptyList<Friend>())
        setSessionFlow(host.session, "_knownNames", mapOf(directUuid to "Direct Resident"))
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Cara",
                searching = false,
                hasSearched = true,
                timedOut = true,
            ),
        )

        composeRule.setContent {
            ImComposeResidentSheet(
                host = host,
                isConnected = false,
                onDismiss = {},
                onSelectResident = { _, _ -> },
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
        composeRule.waitForIdle()

        // Empty query preserves im_compose_empty_state and ignores PEOPLE timeout.
        val _ = composeRule.onNodeWithTag("im_compose_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("im_compose_search_timeout").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()

        // Single-character query (<2 chars) still shows im_compose_empty_state and ignores timeout.
        composeRule.onNodeWithTag("im_compose_search_input").performTextInput("C")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_compose_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("im_compose_search_timeout").assertDoesNotExist()

        // Stale timeout from a non-PEOPLE tab (PLACES) is ignored for a >=2-char query;
        // offline and unsearched, the sheet says unavailable, not no-results.
        composeRule.runOnUiThread {
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.PLACES,
                    query = "Sandbox",
                    searching = false,
                    hasSearched = true,
                    timedOut = true,
                ),
            )
        }
        composeRule.onNodeWithTag("im_compose_search_input").performTextInput("ara")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_timeout").assertDoesNotExist()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("im_compose_search_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)).assertIsDisplayed()

        // Stale loading from a non-PEOPLE tab (EVENTS) does not render skeleton loading.
        composeRule.runOnUiThread {
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.EVENTS,
                    query = "Party",
                    searching = true,
                    hasSearched = false,
                    timedOut = false,
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skeleton_card_list").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("im_compose_search_empty").assertIsDisplayed()

        // Direct UUID fallback bypasses PEOPLE timeout and renders the direct resident row.
        composeRule.runOnUiThread {
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.PEOPLE,
                    query = "Cara",
                    searching = false,
                    hasSearched = true,
                    timedOut = true,
                ),
            )
        }
        composeRule.onNodeWithTag("im_compose_search_input").performSemanticsAction(SemanticsActions.SetText) {
            assertTrue(it(AnnotatedString(directUuid.toString())))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_compose_search_timeout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("im_compose_resident_row_$directUuid").assertIsDisplayed()
    }

    @Test
    fun imInboxRowsRenderPresenceMarkersTimestampsAndLureBadgesWithSentinelGuard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val onlineFriendId = UUID.randomUUID()
        val offlineFriendId = UUID.randomUUID()
        val blockedPeerId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val lureOnlyId = UUID.randomUUID()
        val confWithMsgId = UUID.randomUUID()
        val confEmptyId = UUID.randomUUID()

        val onlineSession = Messages.imSessionId(selfId, onlineFriendId)
        val offlineSession = Messages.imSessionId(selfId, offlineFriendId)
        val blockedSession = Messages.imSessionId(selfId, blockedPeerId)
        val strangerSession = Messages.imSessionId(selfId, strangerId)

        val onlineTs = 1_700_000_000_000L
        val offlineTs = 1_700_000_060_000L
        val blockedTs = 1_700_000_120_000L
        val strangerTs = 1_700_000_180_000L
        val confTs = 1_700_000_240_000L

        // Verify sentinel and invalid timestamps are guarded directly.
        assertNull(formatInboxRowTimestamp(null, showTimestamps = true))
        assertNull(formatInboxRowTimestamp(0L, showTimestamps = true))
        assertNull(formatInboxRowTimestamp(-10L, showTimestamps = true))
        assertNull(formatInboxRowTimestamp(Long.MAX_VALUE - 1L, showTimestamps = true))
        assertNull(formatInboxRowTimestamp(Long.MAX_VALUE, showTimestamps = true))
        assertNull(formatInboxRowTimestamp(onlineTs, showTimestamps = false))

        setSessionSelfId(host.session, selfId)
        host.setShowChatTimestamps(true)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = onlineFriendId, name = "Nyx Vaher", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
                Friend(id = offlineFriendId, name = "Mira Solis", online = false, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
                Friend(id = lureOnlyId, name = "Kaelen Frost", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            ),
        )
        setSessionFlow(host.session, "_mutedIds", setOf(blockedPeerId))
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confWithMsgId to ConferenceSession(
                    sessionId = confWithMsgId,
                    title = "Builders Guild",
                    participantIds = setOf(selfId, onlineFriendId),
                    startedAtMs = confTs - 10_000L,
                ),
                confEmptyId to ConferenceSession(
                    sessionId = confEmptyId,
                    title = "Quiet Planning",
                    participantIds = setOf(selfId),
                    startedAtMs = confTs - 20_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confWithMsgId to listOf(
                    ConferenceChatEntry(
                        id = 100L,
                        sessionId = confWithMsgId,
                        fromId = onlineFriendId,
                        fromName = "Nyx Vaher",
                        text = "Meet at the sandbox plaza",
                        outgoing = false,
                        timestampMs = confTs,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = onlineFriendId,
                    fromName = "Nyx Vaher",
                    text = "Gallery opening soon?",
                    sessionId = onlineSession,
                    outgoing = false,
                    timestampMs = onlineTs,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = offlineFriendId,
                    fromName = "Mira Solis",
                    text = "Sent the mesh pack",
                    sessionId = offlineSession,
                    outgoing = false,
                    timestampMs = offlineTs,
                ),
                ChatEntry(
                    id = 3L,
                    kind = ChatKind.IM,
                    fromId = blockedPeerId,
                    fromName = "Blocked Peer",
                    text = "Muted message",
                    sessionId = blockedSession,
                    outgoing = false,
                    timestampMs = blockedTs,
                ),
                ChatEntry(
                    id = 4L,
                    kind = ChatKind.IM,
                    fromId = strangerId,
                    fromName = "New Stranger",
                    text = "Hi from nearby",
                    sessionId = strangerSession,
                    outgoing = false,
                    timestampMs = strangerTs,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_offers",
            listOf(
                PendingOffer.Lure(
                    id = UUID.randomUUID(),
                    fromName = "Kaelen Frost",
                    text = "Teleport offer to Skyward Studio",
                    fromAgentId = lureOnlyId,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_chatUnreadState",
            ChatUnreadState(
                imCounts = mapOf(onlineSession to 2),
                conferenceCounts = mapOf(confWithMsgId to 3),
            ),
        )
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        // Conference with message displays timestamp; empty conference omits it.
        val expectedConfTime = formatChatTimestamp(confTs, showTimestamps = true, showSeconds = false)!!
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("conference_thread_row_$confWithMsgId"))
        val _ = composeRule.onNodeWithTag("conference_thread_timestamp_$confWithMsgId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(expectedConfTime)
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("conference_thread_row_$confEmptyId"))
        composeRule.onNodeWithTag("conference_thread_timestamp_$confEmptyId", useUnmergedTree = true).assertDoesNotExist()

        // Lure-only peer shows online presence, TP badge with Teleport Offer cd, and omits sentinel timestamp.
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("im_thread_row_$lureOnlyId"))
        val _ = composeRule.onNodeWithTag("im_thread_avatar_$lureOnlyId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_presence_online_$lureOnlyId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_lure_badge_$lureOnlyId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(FeatureSocialR.string.social_chat_teleport_offer))
        composeRule.onNodeWithTag("im_thread_timestamp_$lureOnlyId", useUnmergedTree = true).assertDoesNotExist()

        // Online friend shows online presence and real short timestamp.
        val expectedOnlineTime = formatChatTimestamp(onlineTs, showTimestamps = true, showSeconds = false)!!
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("im_thread_row_$onlineFriendId"))
        val _ = composeRule.onNodeWithTag("im_thread_presence_online_$onlineFriendId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_timestamp_$onlineFriendId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(expectedOnlineTime)

        // Offline friend shows offline presence.
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("im_thread_row_$offlineFriendId"))
        val _ = composeRule.onNodeWithTag("im_thread_presence_offline_$offlineFriendId", useUnmergedTree = true).assertIsDisplayed()

        // Blocked peer shows blocked marker.
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("im_thread_row_$blockedPeerId"))
        val _ = composeRule.onNodeWithTag("im_thread_presence_blocked_$blockedPeerId", useUnmergedTree = true).assertIsDisplayed()

        // Non-friend shows avatar without any friend/blocked presence marker.
        val _ = composeRule.onNodeWithTag("im_inbox_list").performScrollToNode(hasTestTag("im_thread_row_$strangerId"))
        val _ = composeRule.onNodeWithTag("im_thread_avatar_$strangerId", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_presence_online_$strangerId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_presence_offline_$strangerId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_presence_blocked_$strangerId", useUnmergedTree = true).assertDoesNotExist()

        // Respects showChatTimestamps = false across both 1:1 IM and conference rows.
        composeRule.runOnIdle { host.setShowChatTimestamps(false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_thread_timestamp_$onlineFriendId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("conference_thread_timestamp_$confWithMsgId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.runOnIdle { host.setShowChatTimestamps(true) }
    }

    @Test
    fun imSwitcherStripShowsPresenceDotsUnreadBadgesAndOverflowUnreadCounts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val onlineFriendId = UUID.randomUUID()
        val offlineFriendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val inlinePeer4 = UUID.randomUUID()
        val inlinePeer5 = UUID.randomUUID()
        val overflowPeer1 = UUID.randomUUID()
        val overflowPeer2 = UUID.randomUUID()

        val onlineSession = Messages.imSessionId(selfId, onlineFriendId)
        val offlineSession = Messages.imSessionId(selfId, offlineFriendId)
        val strangerSession = Messages.imSessionId(selfId, strangerId)
        val inlineSession4 = Messages.imSessionId(selfId, inlinePeer4)
        val inlineSession5 = Messages.imSessionId(selfId, inlinePeer5)
        val overflowSession1 = Messages.imSessionId(selfId, overflowPeer1)
        val overflowSession2 = Messages.imSessionId(selfId, overflowPeer2)

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = onlineFriendId, name = "Nyx Vaher", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
                Friend(id = offlineFriendId, name = "Mira Solis", online = false, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confId to ConferenceSession(
                    sessionId = confId,
                    title = "Builders Guild",
                    participantIds = setOf(selfId, onlineFriendId),
                    startedAtMs = 9_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(id = 1L, kind = ChatKind.IM, fromId = onlineFriendId, fromName = "Nyx Vaher", text = "Hey", sessionId = onlineSession, outgoing = false, timestampMs = 7_000L),
                ChatEntry(id = 2L, kind = ChatKind.IM, fromId = offlineFriendId, fromName = "Mira Solis", text = "Later", sessionId = offlineSession, outgoing = false, timestampMs = 6_000L),
                ChatEntry(id = 3L, kind = ChatKind.IM, fromId = strangerId, fromName = "Stranger Resident", text = "Hello", sessionId = strangerSession, outgoing = false, timestampMs = 5_000L),
                ChatEntry(id = 4L, kind = ChatKind.IM, fromId = inlinePeer4, fromName = "Inline Four", text = "Ping 4", sessionId = inlineSession4, outgoing = false, timestampMs = 4_000L),
                ChatEntry(id = 5L, kind = ChatKind.IM, fromId = inlinePeer5, fromName = "Inline Five", text = "Ping 5", sessionId = inlineSession5, outgoing = false, timestampMs = 3_000L),
                ChatEntry(id = 6L, kind = ChatKind.IM, fromId = overflowPeer1, fromName = "Overflow Alpha", text = "Ping 1", sessionId = overflowSession1, outgoing = false, timestampMs = 2_000L),
                ChatEntry(id = 7L, kind = ChatKind.IM, fromId = overflowPeer2, fromName = "Overflow Beta", text = "Ping 2", sessionId = overflowSession2, outgoing = false, timestampMs = 1_000L),
            ),
        )
        setSessionFlow(
            host.session,
            "_chatUnreadState",
            ChatUnreadState(
                imCounts = mapOf(
                    onlineSession to 2,
                    strangerSession to 1,
                    overflowSession1 to 4,
                    overflowSession2 to 7,
                ),
                conferenceCounts = mapOf(confId to 3),
            ),
        )
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        // Conference chip shows unread LinkpointBadge with >= 48dp touch target and pluralized cd.
        val confChip = composeRule.onNodeWithTag("conference_thread_chip_$confId")
        val _ = confChip.assertIsDisplayed()
        val _ = confChip.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("conference_thread_chip_unread_$confId")
            .assertIsDisplayed()
            .assertTextContains("3")
            .assertContentDescriptionEquals(app.resources.getQuantityString(FeatureSocialR.plurals.notif_unread_messages_count, 3, 3))

        // Online friend chip shows leading online dot, trailing unread badge, and separate close sibling.
        val onlineChip = composeRule.onNodeWithTag("im_thread_chip_$onlineFriendId")
        val _ = onlineChip.assertIsDisplayed()
        val _ = onlineChip.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_thread_chip_presence_online_$onlineFriendId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_chip_unread_$onlineFriendId")
            .assertIsDisplayed()
            .assertTextContains("2")
            .assertContentDescriptionEquals(app.resources.getQuantityString(FeatureSocialR.plurals.notif_unread_messages_count, 2, 2))
        val closeOnlineChip = composeRule.onNodeWithTag("im_thread_close_chip_$onlineFriendId")
        val _ = closeOnlineChip.assertIsDisplayed()
        val _ = closeOnlineChip.assertWidthIsAtLeast(48.dp)
        val _ = closeOnlineChip.assertHeightIsAtLeast(48.dp)

        // Offline friend chip shows offline dot and no unread badge.
        val _ = composeRule.onNodeWithTag("im_thread_chip_presence_offline_$offlineFriendId", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_chip_unread_$offlineFriendId", useUnmergedTree = true).assertDoesNotExist()

        // Non-friend chip omits presence dot while showing unread badge.
        val _ = composeRule.onNodeWithTag("im_thread_chip_$strangerId").assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_chip_presence_online_$strangerId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_chip_presence_offline_$strangerId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("im_thread_chip_presence_blocked_$strangerId", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("im_thread_chip_unread_$strangerId")
            .assertIsDisplayed()
            .assertTextContains("1")

        // Overflow menu includes formatted unread counts for overflowed threads.
        val _ = composeRule.onNodeWithTag("im_thread_switcher_overflow_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_switcher_overflow_menu").assertIsDisplayed()
        val overflowNode1 = composeRule.onNodeWithTag("im_thread_overflow_$overflowPeer1")
        val _ = overflowNode1.assertIsDisplayed()
        val overflowLabel1 = overflowNode1.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        assertTrue("Expected overflow label to include unread count (4), got: $overflowLabel1", overflowLabel1.contains("(4)"))
        val overflowNode2 = composeRule.onNodeWithTag("im_thread_overflow_$overflowPeer2")
        val _ = overflowNode2.assertIsDisplayed()
        val overflowLabel2 = overflowNode2.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        assertTrue("Expected overflow label to include unread count (7), got: $overflowLabel2", overflowLabel2.contains("(7)"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun radarFriendMarkerRendersSolidDiamondWhenOnlineAndHollowStrokedDiamondWhenOffline() {
        lateinit var rootView: View
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    Row {
                        RadarMarkerIcon(
                            kind = RadarMarkerKind.FRIEND,
                            color = Color.Green,
                            outlineColor = Color.White,
                            filled = true,
                            modifier = Modifier.testTag("test_friend_marker_filled"),
                        )
                        RadarMarkerIcon(
                            kind = RadarMarkerKind.FRIEND,
                            color = Color.Gray,
                            outlineColor = Color.White,
                            filled = false,
                            modifier = Modifier.testTag("test_friend_marker_hollow"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val filledBitmap = captureNodeBitmap(rootView, "test_friend_marker_filled")
        val hollowBitmap = captureNodeBitmap(rootView, "test_friend_marker_hollow")
        val filledCenterAlpha = android.graphics.Color.alpha(
            filledBitmap.getPixel(filledBitmap.width / 2, filledBitmap.height / 2),
        )
        val hollowCenterAlpha = android.graphics.Color.alpha(
            hollowBitmap.getPixel(hollowBitmap.width / 2, hollowBitmap.height / 2),
        )

        assertTrue(
            "Expected filled friend diamond center pixel to be opaque, alpha=$filledCenterAlpha",
            filledCenterAlpha > 200,
        )
        assertTrue(
            "Expected hollow offline friend diamond center pixel to be transparent, alpha=$hollowCenterAlpha",
            hollowCenterAlpha < 30,
        )

        // Verify the hollow diamond actually stroked its perimeter rather than drawing nothing.
        var hollowOpaquePixels = 0
        for (y in 0 until hollowBitmap.height) {
            for (x in 0 until hollowBitmap.width) {
                if (android.graphics.Color.alpha(hollowBitmap.getPixel(x, y)) > 100) {
                    hollowOpaquePixels++
                }
            }
        }
        assertTrue(
            "Expected hollow offline friend diamond to draw stroked perimeter pixels, got $hollowOpaquePixels",
            hollowOpaquePixels > 10,
        )
    }

    @Test
    fun imComposeEmptyStateExposesPoliteLiveRegionAcrossTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_friends", emptyList<Friend>())
        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(host.session, "_gridSearch", GridSearchState())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        // Friends tab empty state exposes polite live region.
        val friendsEmpty = composeRule.onNodeWithTag("im_compose_empty_state").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, friendsEmpty.config.getOrNull(SemanticsProperties.LiveRegion))

        // Nearby tab empty state exposes polite live region.
        val _ = composeRule.onNodeWithTag("im_compose_tab_nearby").performClick()
        composeRule.waitForIdle()
        val nearbyEmpty = composeRule.onNodeWithTag("im_compose_empty_state").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, nearbyEmpty.config.getOrNull(SemanticsProperties.LiveRegion))

        // Search tab prompt empty state exposes polite live region.
        val _ = composeRule.onNodeWithTag("im_compose_tab_search").performClick()
        composeRule.waitForIdle()
        val searchEmpty = composeRule.onNodeWithTag("im_compose_empty_state").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, searchEmpty.config.getOrNull(SemanticsProperties.LiveRegion))
    }
}
