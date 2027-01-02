package app.linkpoint.viewer.ui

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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import app.linkpoint.core.model.GroupModerationFailureReason
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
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
import java.util.concurrent.atomic.AtomicBoolean
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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

    private fun setSessionAgentId(session: ViewerSession, agentId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, agentId)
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
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.split_detail_chat_thread_context_title))
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Da Boom").onFirst().assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("Nyx Vaher").onFirst().assertIsDisplayed()
            composeRule.onNodeWithText("Local transcript message should not be duplicated").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_action_teleport").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_reply_send").assertDoesNotExist()

            // Switch to IM thread -> shows peer presence and Profile/Mute/Teleport quick actions.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Nyx Vaher")
            val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.presence_status_online)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertHeightIsAtLeast(48.dp)
            val _ = composeRule
                .onNodeWithTag("detail_chat_action_teleport")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertTextContains(app.getString(FeatureSocialR.string.shell_root_teleport))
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

    @Test
    fun chatDetailInspector_groupModerationDisablesButtonWhilePendingAndSurfacesSimulatorError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val groupId = UUID.fromString("00000000-0000-4000-8000-00000000bb01")
        val speakerId = UUID.fromString("00000000-0000-4000-8000-00000000bb02")
        val postStarted = AtomicBoolean(false)
        val pendingResponse = CompletableDeferred<HttpResponse>()
        val httpField = ViewerSession::class.java.getDeclaredField("http").apply { isAccessible = true }
        val originalHttp = httpField.get(session) as Http
        httpField.set(
            session,
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    postStarted.set(true)
                    return pendingResponse.await()
                }
            },
        )

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            session,
            "_capabilities",
            mapOf("ChatSessionRequest" to "https://sim.example.test/cap/chat-session"),
        )
        setSessionFlow(
            session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Builders Guild",
                    acceptNotices = true,
                    powers = GroupPowers.SESSION_MODERATE,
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
                        isModerator = false,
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
                        id = 10L,
                        groupId = groupId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Hello group",
                        outgoing = false,
                        timestampMs = 4000L,
                    ),
                ),
            ),
        )

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Group(groupId, "Builders Guild"))
        }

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
                        sidePaneVisible = true,
                        onToggleSidePaneVisible = {},
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val muteTag = "detail_chat_group_mute_$speakerId"
            val _ = composeRule.onNodeWithTag(muteTag).assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag(muteTag).performClick()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                postStarted.get()
            }
            val _ = composeRule.onNodeWithTag(muteTag).assertIsNotEnabled()

            val _ = pendingResponse.complete(
                HttpResponse(
                    200,
                    "<llsd><map><key>error</key><string>Moderator denied</string></map></llsd>".toByteArray(),
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("detail_inspector_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(GroupModerationFailureReason.SIMULATOR_REJECTED.formatLocalized(app))
            val _ = composeRule.onNodeWithTag(muteTag).assertIsEnabled()
        } finally {
            val _ = pendingResponse.complete(HttpResponse(500, ByteArray(0)))
            httpField.set(session, originalHttp)
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_capabilities", emptyMap<String, String>())
            setSessionFlow(session, "_groups", emptyList<GroupInfo>())
            setSessionFlow(session, "_groupSessionRosters", emptyMap<UUID, Map<UUID, GroupSessionParticipant>>())
            setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        }
    }

    @Test
    fun chatDetailInspector_groupModerationSurfacesCapabilityUnavailableError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val groupId = UUID.fromString("00000000-0000-4000-8000-00000000cc01")
        val speakerId = UUID.fromString("00000000-0000-4000-8000-00000000cc02")

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_capabilities", emptyMap<String, String>())
        setSessionFlow(
            session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Builders Guild",
                    acceptNotices = true,
                    powers = GroupPowers.SESSION_MODERATE,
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
                        isModerator = false,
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
                        id = 11L,
                        groupId = groupId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Hello group",
                        outgoing = false,
                        timestampMs = 5000L,
                    ),
                ),
            ),
        )

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Group(groupId, "Builders Guild"))
        }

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
                        sidePaneVisible = true,
                        onToggleSidePaneVisible = {},
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val muteTag = "detail_chat_group_mute_$speakerId"
            val _ = composeRule.onNodeWithTag(muteTag).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("detail_inspector_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(GroupModerationFailureReason.CAPABILITY_UNAVAILABLE.formatLocalized(app))
            val _ = composeRule.onNodeWithTag(muteTag).assertIsEnabled()
        } finally {
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_capabilities", emptyMap<String, String>())
            setSessionFlow(session, "_groups", emptyList<GroupInfo>())
            setSessionFlow(session, "_groupSessionRosters", emptyMap<UUID, Map<UUID, GroupSessionParticipant>>())
            setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        }
    }

    @Test
    fun chatDetailInspector_muteAndUnmuteErrorsSurfaceInStatusBannerAcrossThreads() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val peerId = UUID.fromString("00000000-0000-4000-8000-00000000dd01")
        val groupId = UUID.fromString("00000000-0000-4000-8000-00000000dd02")
        val confId = UUID.fromString("00000000-0000-4000-8000-00000000dd03")
        val speakerId = UUID.fromString("00000000-0000-4000-8000-00000000dd04")
        val notConnectedError = app.getString(UiComponentsR.string.core_notice_not_connected)
        val fallbackBlockError = app.getString(FeatureSocialR.string.social_profile_error_update_block_status)

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
        setSessionFlow(session, "_mutedIds", emptySet<UUID>())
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
                        isModerator = false,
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
                        id = 12L,
                        groupId = groupId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Group hello",
                        outgoing = false,
                        timestampMs = 6000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 13L,
                        sessionId = confId,
                        fromId = speakerId,
                        fromName = "Kit Sandalwood",
                        text = "Conference hello",
                        outgoing = false,
                        timestampMs = 7000L,
                    ),
                ),
            ),
        )

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
        }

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
                        sidePaneVisible = true,
                        onToggleSidePaneVisible = {},
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // IM muteEntity failure (no live agent/circuit) surfaces localized not-connected error and re-enables button.
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("detail_inspector_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(notConnectedError)
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertIsEnabled()

            // IM unmuteEntity failure when peer is muted surfaces fallback block-status error and re-enables button.
            setSessionFlow(session, "_mutedIds", setOf(peerId))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").performClick()
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(fallbackBlockError)
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertIsEnabled()

            // Group non-moderator block button failure clears prior banner on switch, then shows localized error.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Group(groupId, "Builders Guild"))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inspector_status_banner").assertDoesNotExist()
            val groupBlockTag = "detail_chat_group_block_$speakerId"
            val _ = composeRule.onNodeWithTag(groupBlockTag).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("detail_inspector_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(notConnectedError)
            val _ = composeRule.onNodeWithTag(groupBlockTag).assertIsEnabled()

            // Conference mute button failure clears prior banner on switch, then shows localized error.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Conference(confId, "Design Sync"))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inspector_status_banner").assertDoesNotExist()
            val confMuteTag = "detail_chat_conf_mute_$speakerId"
            val _ = composeRule.onNodeWithTag(confMuteTag).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("detail_inspector_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(notConnectedError)
            val _ = composeRule.onNodeWithTag(confMuteTag).assertIsEnabled()
        } finally {
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_muteList", emptyList<MuteEntry>())
            setSessionFlow(session, "_mutedIds", emptySet<UUID>())
            setSessionFlow(session, "_friends", emptyList<Friend>())
            setSessionFlow(session, "_groups", emptyList<GroupInfo>())
            setSessionFlow(session, "_groupSessionRosters", emptyMap<UUID, Map<UUID, GroupSessionParticipant>>())
            setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
            setSessionFlow(session, "_conferenceChat", emptyMap<UUID, List<ConferenceChatEntry>>())
        }
    }

    @Test
    fun chatDetailInspector_imTeleportActionGatesStateLaunchesDialogDismissesOnSwitchAndSurfacesRlvaOrError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID.fromString("00000000-0000-4000-8000-00000000dd01")
        val peerId = UUID.fromString("00000000-0000-4000-8000-00000000dd02")
        val rlvaRestrictedError = app.getString(UiComponentsR.string.core_notice_rlva_teleport_lure_restricted)
        val fallbackOfferError = app.getString(FeatureSocialR.string.social_profile_error_send_tp_offer)
        val prevRlvaEnabled = session.rlva.enabled

        setSessionAgentId(session, selfId)
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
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

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
        }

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
                        sidePaneVisible = true,
                        onToggleSidePaneVisible = {},
                        selectionState = selectionState,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("chat_primary_content")) {
                            Text("Primary Chat")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Expanded Chat side pane shows Thread Context heading.
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.split_detail_chat_thread_context_title))
                .assertIsDisplayed()

            // Disconnected state disables Teleport action.
            val _ = composeRule
                .onNodeWithTag("detail_chat_action_teleport")
                .assertIsDisplayed()
                .assertIsNotEnabled()

            // Connected state with selfId as peer disables Teleport action.
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Im(selfId, "Self Resident"))
            }
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithTag("detail_chat_action_teleport")
                .assertIsDisplayed()
                .assertIsNotEnabled()

            // Connected state with another peer enables 48dp Teleport action and opens HostTeleportMessageDialog.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
            }
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithTag("detail_chat_action_teleport")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("teleport_message_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("teleport_message_recipient").assertTextContains("Nyx Vaher", substring = true)

            // Switching threads dismisses any open teleport dialog and hides Teleport on Local chat.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Local)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("teleport_message_dialog").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_action_teleport").assertDoesNotExist()

            // Confirming while RLVa @showloc is restricted surfaces localized RLVa restriction banner.
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@showloc=n")
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Nyx Vaher"))
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_chat_action_teleport").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("teleport_message_confirm_btn").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("teleport_message_dialog").assertDoesNotExist()
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(rlvaRestrictedError)

            // Clearing RLVa and confirming without a live circuit surfaces localized fallback error banner.
            session.rlva.clearAll()
            val _ = composeRule.onNodeWithTag("detail_chat_action_teleport").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("teleport_message_confirm_btn").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("teleport_message_dialog").assertDoesNotExist()
            val _ = composeRule
                .onNodeWithTag("detail_inspector_status_banner")
                .assertIsDisplayed()
                .assertTextContains(fallbackOfferError)
        } finally {
            session.rlva.clearAll()
            session.rlva.enabled = prevRlvaEnabled
            setSessionAgentId(session, null)
            setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(session, "_friends", emptyList<Friend>())
        }
    }
}
