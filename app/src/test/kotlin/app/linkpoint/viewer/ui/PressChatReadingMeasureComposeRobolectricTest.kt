package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.abs

/**
 * Behavioral Robolectric Compose UI tests verifying that the Press editorial layout pack's
 * 520dp reading measure (`LocalLinkpointLook.current.measure`) constrains and centers:
 * - Local, IM, Group (`TranscriptList`), and Conference (`ConferenceConversationView`) transcripts
 * - `Composer` inner controls while keeping `chat_composer_bar` full-bleed
 * - `TranscriptJumpToBottomPill` inside the 520dp centered column
 * while non-Press layout packs preserve full-width layout and `PostDisconnectChatSheet` renders
 * without clipping or double margins.
 */
@RunWith(RobolectricTestRunner::class)
class PressChatReadingMeasureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val nonPressPack by lazy { LayoutPacks.ALL.first { it.look.measure == null } }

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

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceState(voice: VoiceController, state: VoiceSessionState) {
        val field = VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as MutableStateFlow<VoiceSessionState>).value = state
    }

    private fun assertHorizontallyCenteredWithinMeasure(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        maxMeasureDp: Float = 520f,
    ) {
        val width = bounds.width.value
        assertTrue(
            "Expected $label width ($width dp) to be > 0 and <= $maxMeasureDp dp",
            width > 0f && width <= maxMeasureDp + 1f,
        )
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val nodeCenterX = (bounds.left.value + bounds.right.value) / 2f
        assertTrue(
            "Expected $label center ($nodeCenterX dp) to be centered on root ($rootCenterX dp)",
            abs(nodeCenterX - rootCenterX) <= 4f,
        )
    }

    private fun assertWithinCenteredColumn(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        measureDp: Float = 520f,
    ) {
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val columnLeft = rootCenterX - measureDp / 2f
        val columnRight = rootCenterX + measureDp / 2f
        assertTrue(
            "Expected $label left (${bounds.left.value} dp) >= column left ($columnLeft dp)",
            bounds.left.value >= columnLeft - 2f,
        )
        assertTrue(
            "Expected $label right (${bounds.right.value} dp) <= column right ($columnRight dp)",
            bounds.right.value <= columnRight + 2f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersLocalTranscriptComposerAndJumpPillOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val entries = (1L..40L).map { idx ->
            ChatEntry(
                id = idx,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Elena Vance",
                text = "Local dispatch line $idx with enough text to span across the reading measure cleanly.",
                timestampMs = 1_700_000_000_000L + idx * 1_000L,
            )
        }
        setSessionFlow(host.session, "_chat", entries)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val msgBounds = composeRule.onNodeWithTag("chat_message_row_40", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(msgBounds, rootBounds, "local message row")

        val composerBarBounds = composeRule.onNodeWithTag("chat_composer_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected outer chat_composer_bar (${composerBarBounds.width.value} dp) to remain full-bleed (~1024 dp)",
            composerBarBounds.width.value >= rootBounds.width.value - 2f,
        )

        val composerInputBounds = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val composerSendBounds = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(composerInputBounds, rootBounds, "composer input")
        assertWithinCenteredColumn(composerSendBounds, rootBounds, "composer send button")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersTranscriptJumpToBottomPillWithin520dpColumn() {
        val messages = (1L..60L).map { idx ->
            TranscriptMessage(
                id = idx,
                senderId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                senderHeader = "Elena Vance",
                actionSenderName = "Elena Vance",
                bodyText = "Transcript message $idx for jump pill alignment verification.",
                timestampMs = 1_700_000_000_000L + idx * 1_000L,
                outgoing = false,
                isObject = false,
                isHistorical = false,
            )
        }

        lateinit var listState: LazyListState
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                listState = rememberLazyListState()
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "chat_message_row_",
                    listState = listState,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            listState.requestScrollToItem(0)
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val rowBounds = composeRule.onNodeWithTag("chat_message_row_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(rowBounds, rootBounds, "transcript row")

        val pillBounds = composeRule.onNodeWithTag("transcript_jump_to_bottom_pill", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(pillBounds, rootBounds, "transcript jump-to-bottom pill")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersImAndGroupTranscriptsOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val groupId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val sid = Messages.imSessionId(selfId, peerId)
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 101L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Aria Vale",
                    text = "Direct message inside the Press 520dp reading measure.",
                    sessionId = sid,
                    outgoing = false,
                    timestampMs = 1_700_000_010_000L,
                    peerName = "Aria Vale",
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Editorial Guild", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 202L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Aria Vale",
                        text = "Group discussion inside the Press 520dp reading measure.",
                        timestampMs = 1_700_000_020_000L,
                    ),
                ),
            ),
        )

        host.imTarget.value = peerId to "Aria Vale"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val imRowBounds = composeRule.onNodeWithTag("chat_message_row_101", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(imRowBounds, rootBounds, "IM message row")

        host.groupTarget.value = groupId to "Editorial Guild"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        composeRule.waitForIdle()

        val groupRowBounds = composeRule.onNodeWithTag("group_message_row_202", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(groupRowBounds, rootBounds, "Group message row")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersConferenceTranscriptComposerAndJumpPillOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val aliceId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val confId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confId to ConferenceSession(
                    sessionId = confId,
                    title = "Press Layout Review",
                    participantIds = setOf(aliceId),
                    participantNames = mapOf(aliceId to "Alice"),
                    startedAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confId to (1L..50L).map { idx ->
                    ConferenceChatEntry(
                        id = idx,
                        sessionId = confId,
                        fromId = aliceId,
                        fromName = "Alice",
                        text = "Conference message $idx aligned to the 520dp Press reading measure.",
                        timestampMs = 1_700_000_000_000L + idx * 1_000L,
                    )
                },
            ),
        )
        host.conferenceTarget.value = confId to "Press Layout Review"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val confRowBounds = composeRule.onNodeWithTag("conference_message_row_50", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(confRowBounds, rootBounds, "conference message row")

        val composerInputBounds = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val composerSendBounds = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(composerInputBounds, rootBounds, "conference composer input")
        assertWithinCenteredColumn(composerSendBounds, rootBounds, "conference composer send button")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackKeepsFullWidthTranscriptAndComposerOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Elena Vance",
                    text = "Non-Press layout packs should cap transcript and composer reading width at 760dp.",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val msgBounds = composeRule.onNodeWithTag("chat_message_row_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press message row width (${msgBounds.width.value} dp) to exceed Press 520 dp measure while staying within 760 dp reading cap",
            msgBounds.width.value > 520f && msgBounds.width.value <= 760f + 1f,
        )

        val composerBarBounds = composeRule.onNodeWithTag("chat_composer_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected chat_composer_bar surface (${composerBarBounds.width.value} dp) to remain full-bleed (${rootBounds.width.value} dp)",
            composerBarBounds.width.value >= rootBounds.width.value - 2f,
        )

        val composerInputBounds = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press composer input width (${composerInputBounds.width.value} dp) to stay within 760 dp cap",
            composerInputBounds.width.value > 0f && composerInputBounds.width.value <= 760f + 1f,
        )
        assertWithinCenteredColumn(composerInputBounds, rootBounds, "non-Press composer input", measureDp = 760f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackCapsConferenceTranscriptAndComposerAt760dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val aliceId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val confId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                confId to ConferenceSession(
                    sessionId = confId,
                    title = "Tablet Reading Measure",
                    participantIds = setOf(aliceId),
                    participantNames = mapOf(aliceId to "Alice"),
                    startedAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 60L,
                        sessionId = confId,
                        fromId = aliceId,
                        fromName = "Alice",
                        text = "Conference messages on non-Press packs should stay within the 760dp cap.",
                        timestampMs = 1_700_000_000_000L,
                    ),
                ),
            ),
        )
        host.conferenceTarget.value = confId to "Tablet Reading Measure"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val confRowBounds = composeRule.onNodeWithTag("conference_message_row_60", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press conference row width (${confRowBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
            confRowBounds.width.value > 520f && confRowBounds.width.value <= 760f + 1f,
        )
        assertHorizontallyCenteredWithinMeasure(
            bounds = confRowBounds,
            rootBounds = rootBounds,
            label = "non-Press conference message row",
            maxMeasureDp = 760f,
        )

        val composerInputBounds = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(
            bounds = composerInputBounds,
            rootBounds = rootBounds,
            label = "non-Press conference composer input",
            measureDp = 760f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackCapsRadarAvatarAndObjectListsAt760dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val objectLocalId = 9101L
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Maya Lin",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 4.0,
                ),
            ),
        )
        host.session.scene.putForTest(
            SimObject(
                localId = objectLocalId,
                fullId = UUID(9L, objectLocalId),
                pcode = PCode.PRIM,
                position = Vec3(134f, 128f, 25f),
                text = "Observatory Console",
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                CompositionLocalProvider(
                    LocalWindowLayoutClass provides WindowLayoutClass(
                        widthDp = 1024f,
                        heightDp = 420f,
                        posture = WindowPostureState.FLAT,
                    ),
                ) {
                    RadarScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val avatarRowBounds = composeRule.onNodeWithTag("radar_row_$avatarId", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press radar avatar row width (${avatarRowBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
            avatarRowBounds.width.value > 520f && avatarRowBounds.width.value <= 760f + 1f,
        )
        assertHorizontallyCenteredWithinMeasure(
            bounds = avatarRowBounds,
            rootBounds = rootBounds,
            label = "non-Press radar avatar row",
            maxMeasureDp = 760f,
        )

        composeRule.runOnIdle {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "object")
        }
        // Object rows are produced asynchronously (produceState + Default dispatcher).
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("radar_object_row_$objectLocalId", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val objectRowBounds = composeRule.onNodeWithTag("radar_object_row_$objectLocalId", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press radar object row width (${objectRowBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
            objectRowBounds.width.value > 520f && objectRowBounds.width.value <= 760f + 1f,
        )
        assertHorizontallyCenteredWithinMeasure(
            bounds = objectRowBounds,
            rootBounds = rootBounds,
            label = "non-Press radar object row",
            maxMeasureDp = 760f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun postDisconnectChatSheetRendersTranscriptCleanlyInPressMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 77L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Maya Lin",
                    text = "Retained message visible in PostDisconnectChatSheet without clipping.",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                PostDisconnectChatSheet(
                    host = host,
                    notice = DisconnectNotice(reason = "Region restarted", regionName = "Sandbox Cordova"),
                    reconnectLabel = "Reconnect",
                    canReconnect = true,
                    onDismiss = {},
                    onReconnect = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rowBounds = composeRule.onNodeWithTag("post_disconnect_local_msg_77", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PostDisconnectChatSheet row width (${rowBounds.width.value} dp) to be > 200 dp and <= 520 dp",
            rowBounds.width.value > 200f && rowBounds.width.value <= 520f + 1f,
        )
        assertTrue(
            "Expected PostDisconnectChatSheet row height (${rowBounds.height.value} dp) to be > 0 dp",
            rowBounds.height.value > 0f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersGroupSessionNoticeListWithin520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val groupId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val noticeId = UUID.fromString("88888888-8888-8888-8888-888888888801")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Editorial Guild", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeId,
                    groupId = groupId,
                    groupName = "Editorial Guild",
                    senderName = "Elena Vance",
                    subject = "Evening Reading Salon",
                    body = "Join us in the Press reading room at 19:00 SLT.",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.groupTarget.value = groupId to "Editorial Guild"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_header_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_session_notices_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_session_notice_list").assertIsDisplayed()
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val noticeBounds = composeRule.onNodeWithTag("group_notice_card_$noticeId", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(noticeBounds, rootBounds, "group session notice card")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackKeepsWiderGroupSessionNoticeListUpTo760dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val groupId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val noticeId = UUID.fromString("88888888-8888-8888-8888-888888888802")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Boxed Guild", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeId,
                    groupId = groupId,
                    groupName = "Boxed Guild",
                    senderName = "Aria Vale",
                    subject = "Weekly Dispatch",
                    body = "Non-Press packs keep the 760 dp list cap.",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.groupTarget.value = groupId to "Boxed Guild"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_header_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_session_notices_toggle").performClick()
        composeRule.waitForIdle()

        val noticeBounds = composeRule.onNodeWithTag("group_notice_card_$noticeId", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press group notice width (${noticeBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
            noticeBounds.width.value > 520f && noticeBounds.width.value <= 760f + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackCentersChatTopChromeBarAndVoiceBarWithin760dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                    ChatScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            val presenceBounds = composeRule.onNodeWithTag("presence_status_chip", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val searchBounds = composeRule.onNodeWithTag("local_chat_search_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("chat_chrome_more_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertWithinCenteredColumn(presenceBounds, rootBounds, "non-Press presence status chip", measureDp = 760f)
            assertWithinCenteredColumn(searchBounds, rootBounds, "non-Press search header button", measureDp = 760f)
            assertWithinCenteredColumn(moreBounds, rootBounds, "non-Press overflow action button", measureDp = 760f)
            val chromeSpan = moreBounds.right.value - presenceBounds.left.value
            assertTrue(
                "Expected non-Press topChromeBar controls span ($chromeSpan dp) to exceed 520 dp and stay <= 760 dp",
                chromeSpan > 520f && chromeSpan <= 760f + 1f,
            )

            val voiceBarBounds = composeRule.onNodeWithTag("chat_voice_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected non-Press ChatVoiceBar width (${voiceBarBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
                voiceBarBounds.width.value > 520f && voiceBarBounds.width.value <= 760f + 1f,
            )
            assertHorizontallyCenteredWithinMeasure(
                bounds = voiceBarBounds,
                rootBounds = rootBounds,
                label = "non-Press ChatVoiceBar",
                maxMeasureDp = 760f,
            )
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersChatTopChromeBarAndVoiceBarWithin520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    ChatScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            val presenceBounds = composeRule.onNodeWithTag("presence_status_chip", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val searchBounds = composeRule.onNodeWithTag("local_chat_search_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("chat_chrome_more_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertWithinCenteredColumn(presenceBounds, rootBounds, "Press presence status chip", measureDp = 520f)
            assertWithinCenteredColumn(searchBounds, rootBounds, "Press search header button", measureDp = 520f)
            assertWithinCenteredColumn(moreBounds, rootBounds, "Press overflow action button", measureDp = 520f)

            val voiceBarBounds = composeRule.onNodeWithTag("chat_voice_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(
                bounds = voiceBarBounds,
                rootBounds = rootBounds,
                label = "Press ChatVoiceBar",
                maxMeasureDp = 520f,
            )
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    fun chatTopChromeBarAndVoiceBarFillNarrowPhoneViewportCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                    ChatScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            val presenceBounds = composeRule.onNodeWithTag("presence_status_chip", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("chat_chrome_more_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected presence chip left (${presenceBounds.left.value} dp) near viewport start on narrow phone",
                presenceBounds.left.value >= 0f && presenceBounds.left.value <= 24f,
            )
            assertTrue(
                "Expected overflow button right (${moreBounds.right.value} dp) near viewport end (${rootBounds.right.value} dp)",
                moreBounds.right.value <= rootBounds.right.value + 1f &&
                    moreBounds.right.value >= rootBounds.right.value - 24f,
            )

            val voiceBarBounds = composeRule.onNodeWithTag("chat_voice_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected ChatVoiceBar (${voiceBarBounds.width.value} dp) to fill narrow phone width (${rootBounds.width.value} dp) minus padding",
                voiceBarBounds.width.value >= rootBounds.width.value - 48f &&
                    voiceBarBounds.width.value <= rootBounds.width.value + 1f,
            )
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compactHeightFoldedTopChromeBarStaysAlignedWithinReadingMeasureWithoutDoubleClamping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 501L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Elena Vance",
                    text = "Compact height folded chrome test line.",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Box(modifier = Modifier.fillMaxWidth().height(240.dp)) {
                    ChatScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val presenceBounds = composeRule.onNodeWithTag("presence_status_chip", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("local_chat_search_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val moreBounds = composeRule.onNodeWithTag("chat_chrome_more_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertWithinCenteredColumn(presenceBounds, rootBounds, "folded Press presence status chip", measureDp = 520f)
        assertWithinCenteredColumn(searchBounds, rootBounds, "folded Press search header button", measureDp = 520f)
        assertWithinCenteredColumn(moreBounds, rootBounds, "folded Press overflow action button", measureDp = 520f)
    }
}
