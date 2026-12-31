package app.linkpoint.viewer.ui

import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.TestLinkpointApp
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
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class ChatSidePaneContextComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun nonWorldSplitHost_defaultsToCollapsedOnWideBookAndTabletopViewports() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.CHAT,
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Default sidePaneVisible == false on WIDE_HORIZONTAL: secondary pane hidden, 48dp toggle shown.
        assertFalse(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_inspector_chat").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // BOOK posture also starts collapsed by default.
        composeRule.runOnUiThread {
            splitMode = SplitCockpitMode.BOOK
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(500, 0, 524, 768),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertFalse(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // TABLETOP posture also starts collapsed by default.
        composeRule.runOnUiThread {
            splitMode = SplitCockpitMode.TABLETOP
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 372, 1024, 396),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertFalse(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun chatSidePaneToggle_expandsContextInspectorForAllThreadTypesAndCollapsesBackToFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val peerId = UUID.fromString("00000000-0000-4000-8000-00000000aa01")
        val confId = UUID.fromString("00000000-0000-4000-8000-00000000aa02")
        val groupId = UUID.fromString("00000000-0000-4000-8000-00000000aa03")
        val speakerId = UUID.fromString("00000000-0000-4000-8000-00000000aa04")

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            session,
            "_region",
            RegionInfo(name = "Da Boom", access = 13, handle = 1000L),
        )
        setSessionFlow(
            session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = peerId,
                    name = "Nyx Vaher",
                    x = 128,
                    y = 128,
                    z = 25,
                    distance = 14.0,
                ),
            ),
        )
        setSessionFlow(
            session,
            "_friends",
            listOf(
                Friend(
                    id = peerId,
                    name = "Nyx Vaher",
                    online = true,
                    rightsGiven = 0,
                    rightsHas = 0,
                ),
            ),
        )
        setSessionFlow(
            session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Nyx Vaher",
                    text = "Local transcript message should not be duplicated",
                    timestampMs = 1000L,
                ),
            ),
        )
        setSessionFlow(
            session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 2L,
                        sessionId = confId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Conference message should not be duplicated",
                        outgoing = false,
                        timestampMs = 2000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Builders Guild",
                    acceptNotices = true,
                ),
            ),
        )
        setSessionFlow(
            session,
            "_groupSessionRosters",
            mapOf(
                groupId to mapOf(
                    speakerId to GroupSessionParticipant(
                        agentId = speakerId,
                        isModerator = true,
                        isTextMuted = false,
                        isVoiceMuted = false,
                    ),
                ),
            ),
        )
        setSessionFlow(
            session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 3L,
                        groupId = groupId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Group message should not be duplicated",
                        outgoing = false,
                        timestampMs = 3000L,
                    ),
                ),
            ),
        )

        var sidePaneVisible by mutableStateOf(false)
        val selectionState = NonWorldSplitSelectionState()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.CHAT,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val collapsedPrimaryWidth = composeRule
                .onNodeWithTag("non_world_split_primary_pane")
                .getUnclippedBoundsInRoot()
                .width

            // Tap toggle to expand Chat context inspector (Local thread by default).
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(sidePaneVisible)
            assertTrue(selectionState.isSplitDetailPaneActive)
            val _ = composeRule.onNodeWithTag("detail_inspector_chat").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Da Boom").onFirst().assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Nyx Vaher").onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("Local transcript message should not be duplicated").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_reply_send").assertDoesNotExist()

            // Switch to IM thread -> shows peer presence and Profile/Mute quick actions.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Nyx Vaher")
            val _ = composeRule.onNodeWithText(app.getString(ViewerHostR.string.presence_status_online)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()

            // Switch to Conference thread -> shows participant summary without duplicating messages.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Conference(confId, "Design Sync"))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Design Sync")
            val _ = composeRule.onNodeWithText("Kit Sandalwood").assertIsDisplayed()
            composeRule.onNodeWithText("Conference message should not be duplicated").assertDoesNotExist()

            // Switch to Group thread -> reuses GroupRosterStateCollector for roster and moderation summary.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Group(groupId, "Builders Guild"))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Builders Guild")
            val _ = composeRule.onNodeWithTag("detail_chat_group_roster_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Kit Sandalwood").assertIsDisplayed()
            composeRule.onNodeWithText("Group message should not be duplicated").assertDoesNotExist()

            // Collapse side pane -> restores full-width primary Chat pane.
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
            composeRule.waitForIdle()
            assertFalse(sidePaneVisible)
            assertFalse(selectionState.isSplitDetailPaneActive)
            composeRule.onNodeWithTag("detail_inspector_chat").assertDoesNotExist()
            val restoredPrimaryWidth = composeRule
                .onNodeWithTag("non_world_split_primary_pane")
                .getUnclippedBoundsInRoot()
                .width
            assertEquals(collapsedPrimaryWidth.value, restoredPrimaryWidth.value, 1.5f)
        } finally {
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_region", null as RegionInfo?)
            setSessionFlow(session, "_nearby", emptyList<NearbyAvatar>())
            setSessionFlow(session, "_friends", emptyList<Friend>())
            setSessionFlow(session, "_chat", emptyList<ChatEntry>())
            setSessionFlow(session, "_conferenceChat", emptyMap<UUID, List<ConferenceChatEntry>>())
            setSessionFlow(session, "_groups", emptyList<GroupInfo>())
            setSessionFlow(session, "_groupSessionRosters", emptyMap<UUID, Map<UUID, GroupSessionParticipant>>())
            setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        }
    }
}
