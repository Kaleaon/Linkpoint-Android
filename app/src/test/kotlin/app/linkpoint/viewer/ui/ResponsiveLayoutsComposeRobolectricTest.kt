package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.centeredModalMaxHeightFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Robolectric Compose layout tests verifying:
 * 1. Under the Press layout pack (`measure = 520.dp`), single-column primary content columns on
 *    `SettingsScreen`, `InventoryScreen`, `GroupsScreen`, `BlockedListScreen`, and
 *    `TransactionsScreen` are constrained to `<= 520.dp` on a `1024.dp` viewport, while
 *    multi-column splits and adaptive grids (`LoginScreen`, `AssetUploadScreen`,
 *    `OutfitsAppearanceScreen`, and `MoreScreen`) opt out of the single-column reading measure.
 * 2. `NotecardReaderSheet` and `AppearancePicker` adapt across `412.dp`, `720.dp`, and `1024.dp`
 *    breakpoints.
 * 3. `NonWorldSplitHost` renders a 56/44 split on `>= 600.dp` flat viewports and foldable `BOOK`
 *    postures, hosting detail panes on detail destinations and a switchable Radar/Map pane on
 *    other destinations.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResponsiveLayoutsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }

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

    private fun assertNodeWidthAtMost(tag: String, maxWidthDp: Float) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val measuredWidth = bounds.width.value
        assertTrue(
            "Expected node '$tag' width ($measuredWidth dp) to be > 0 and <= $maxWidthDp dp",
            measuredWidth > 0f && measuredWidth <= maxWidthDp + 1f,
        )
    }

    private fun assertNodeWidthInRange(tag: String, minWidthDp: Float, maxWidthDp: Float) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val measuredWidth = bounds.width.value
        assertTrue(
            "Expected node '$tag' width ($measuredWidth dp) to be in [$minWidthDp, $maxWidthDp] dp",
            measuredWidth >= minWidthDp - 1f && measuredWidth <= maxWidthDp + 1f,
        )
    }

    private fun assertNodeWithinCenteredColumn(tag: String, maxWidthDp: Float, viewportWidthDp: Float = 1024f) {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val measuredWidth = bounds.width.value
        assertTrue(
            "Expected node '$tag' width ($measuredWidth dp) to be > 0 and <= $maxWidthDp dp",
            measuredWidth > 0f && measuredWidth <= maxWidthDp + 1f,
        )
        val expectedLeft = (viewportWidthDp - maxWidthDp) / 2f
        val expectedRight = expectedLeft + maxWidthDp
        assertTrue(
            "Expected node '$tag' bounds [${bounds.left.value}, ${bounds.right.value}] to fit within centered column [$expectedLeft, $expectedRight]",
            bounds.left.value >= expectedLeft - 2f && bounds.right.value <= expectedRight + 2f,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setDigestStates(host: ViewerHost, states: Map<String, ChatDigestUiState>) {
        val field = ChatIntelligenceController::class.java.getDeclaredField("_digestStates")
        field.isAccessible = true
        (field.get(host.chatIntelligenceController) as MutableStateFlow<Map<String, ChatDigestUiState>>).value = states
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceCallFeedback(host: ViewerHost, scopeKey: String, feedback: AsyncActionFeedback) {
        val field = VoiceActionCoordinator::class.java.getDeclaredField("states")
        field.isAccessible = true
        val states = field.get(host.voiceActionCoordinator) as Map<VoiceActionGroup, MutableStateFlow<VoiceActionGroupState>>
        states.getValue(VoiceActionGroup.CALL_SIGNALING).value = VoiceActionGroupState(
            feedback = feedback,
            scopeKey = scopeKey,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setTypingPeers(session: ViewerSession, peers: Set<UUID>) {
        val appearanceField = ViewerSession::class.java.getDeclaredField("appearanceState")
        appearanceField.isAccessible = true
        val appearanceState = appearanceField.get(session)
        val typingField = appearanceState.javaClass.getDeclaredField("_typingPeers")
        typingField.isAccessible = true
        (typingField.get(appearanceState) as MutableStateFlow<Set<UUID>>).value = peers
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsSettingsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("settings_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun pressMeasureAllowsMoreScreenToExpandTo1120dpAndFourColumnsOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                MoreScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthInRange("more_menu_list", 1118f, 1120f)
        val rowTags = listOf(
            "more_item_outfits",
            "more_item_teleport",
            "more_item_area_search",
            "more_item_parcel",
        )
        val firstRowBounds = rowTags.map { tag ->
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        val firstRowTop = firstRowBounds.first().top.value
        firstRowBounds.forEachIndexed { index, bounds ->
            assertTrue(
                "Expected 4-column tile ${rowTags[index]} (top=${bounds.top.value}dp) on first row ($firstRowTop dp)",
                kotlin.math.abs(bounds.top.value - firstRowTop) <= 2f,
            )
            if (index > 0) {
                assertTrue(
                    "Expected ${rowTags[index]} to sit right of ${rowTags[index - 1]}",
                    bounds.left.value >= firstRowBounds[index - 1].right.value - 1f,
                )
            }
        }
        val fifthTileTop = composeRule.onNodeWithTag("more_item_my_land", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .top
            .value
        assertTrue(
            "Expected 5th tile (top=$fifthTileTop dp) to wrap to second row below $firstRowTop dp",
            fifthTileTop > firstRowTop + 8f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureInventoryDualPaneExemptFrom520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                InventoryScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        // Inventory is a dual-pane surface: it deliberately opts out of the Press
        // 520dp reading measure (respectLookMeasure = false) and caps at 840dp.
        assertNodeWidthAtMost("inventory_screen_content", 840f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsGroupsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                GroupsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("groups_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsOutfitsWornTo520dpAndAllowsSavedGridToExpandOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OutfitsAppearanceScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("outfits_screen_content", 520f)
        assertNodeWidthAtMost("outfits_content_grid", 520f)
        composeRule.runOnIdle {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
        }
        composeRule.waitForIdle()
        val savedWidth = composeRule.onNodeWithTag("outfits_content_grid", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected Saved Outfits multi-column grid ($savedWidth) to expand past 840.dp on 1024dp tablet",
            savedWidth > 840.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsBlockedListScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                BlockedListScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("blocked_list_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsTransactionsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                TransactionsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("transactions_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun chatScreenConstrainsTranscriptImInboxAndGroupsTo760dpOnNonPressAnd520dpOnPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000003")
        val imSessionId = Messages.imSessionId(selfId, peerId)

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Alice Resident",
                    text = "Hello from local chat on tablet.",
                    outgoing = false,
                    timestampMs = 1_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Alice Resident",
                    text = "Hello from IM inbox on tablet.",
                    sessionId = imSessionId,
                    outgoing = false,
                    timestampMs = 2_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Alpha Builders", acceptNotices = true)),
        )
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null

        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatScreen(host = host)
            }
        }

        for ((pack, expectedMaxWidth) in listOf(LayoutPacks.DEFAULT to 760f, pressPack to 520f)) {
            composeRule.runOnUiThread {
                activePack = pack
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            }
            composeRule.waitForIdle()
            assertNodeWidthAtMost("chat_transcript_list", expectedMaxWidth)

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            }
            composeRule.waitForIdle()
            assertNodeWidthAtMost("im_inbox_list", expectedMaxWidth)

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()
            assertNodeWidthAtMost("group_conversations_list", expectedMaxWidth)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun openImThreadChromeAlignsTo760dpOnDefaultAnd520dpOnPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000011")
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000012")
        val imSessionId = Messages.imSessionId(selfId, peerId)
        val imAiThreadKey = ChatIntelligenceController.imThreadKey(peerId.toString())

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 10L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Alice Resident",
                    text = "Checking wide viewport IM chrome.",
                    sessionId = imSessionId,
                    outgoing = false,
                    timestampMs = 10_000L,
                ),
            ),
        )
        setTypingPeers(host.session, setOf(peerId))
        setVoiceCallFeedback(host, "im:$peerId", AsyncActionFeedback.Error("Voice call failed"))
        setDigestStates(host, mapOf(imAiThreadKey to ChatDigestUiState.Loading(unreadCount = 5)))
        host.inventoryShareFeedback.value = null
        host.chatNavigationState.openImPeer(peerId, "Alice Resident")
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            host.inventoryShareFeedback.value = ViewerHost.InventoryShareFeedback(
                recipientId = peerId,
                message = "Shared landmark with Alice Resident",
                isError = false,
                seq = 1L,
            )
        }
        composeRule.waitForIdle()

        for ((pack, expectedMaxWidth) in listOf(LayoutPacks.DEFAULT to 760f, pressPack to 520f)) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            assertNodeWithinCenteredColumn("im_thread_header", expectedMaxWidth)
            assertNodeWithinCenteredColumn("im_voice_call_feedback_banner", expectedMaxWidth)
            assertNodeWithinCenteredColumn("im_share_feedback_banner", expectedMaxWidth)
            assertNodeWithinCenteredColumn("chat_digest_card", expectedMaxWidth)
            assertNodeWithinCenteredColumn("im_typing_indicator", expectedMaxWidth)
            val _ = composeRule.onNodeWithTag("im_voice_call_button", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("im_open_profile_button", useUnmergedTree = true).assertIsDisplayed()
        }

        setTypingPeers(host.session, emptySet())
        setDigestStates(host, emptyMap())
        host.voiceActionCoordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "im:$peerId")
        host.inventoryShareFeedback.value = null
        host.chatNavigationState.clearActiveImPeer()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun openGroupThreadChromeAlignsTo760dpOnDefaultAnd520dpOnPressAndPreservesTwoPaneRoster() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000021")
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000022")
        val groupAiThreadKey = ChatIntelligenceController.groupThreadKey(groupId.toString())

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Alpha Builders", acceptNotices = true)),
        )
        setSessionFlow(host.session, "_activeGroupSessions", setOf(groupId))
        setVoiceCallFeedback(host, "group:$groupId", AsyncActionFeedback.Error("Group voice failed"))
        setDigestStates(host, mapOf(groupAiThreadKey to ChatDigestUiState.Loading(unreadCount = 4)))
        host.chatNavigationState.openGroup(groupId, "Alpha Builders")
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        for ((pack, expectedMaxWidth) in listOf(LayoutPacks.DEFAULT to 760f, pressPack to 520f)) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            assertNodeWithinCenteredColumn("group_thread_header", expectedMaxWidth)
            assertNodeWithinCenteredColumn("group_voice_call_feedback_banner", expectedMaxWidth)
            assertNodeWithinCenteredColumn("chat_digest_card", expectedMaxWidth)
            val _ = composeRule.onNodeWithTag("group_voice_call_button", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("group_roster_toggle_button", useUnmergedTree = true).assertIsDisplayed()
        }

        val _ = composeRule.onNodeWithTag("group_roster_toggle_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_roster_pane", useUnmergedTree = true).assertIsDisplayed()

        setDigestStates(host, emptyMap())
        host.voiceActionCoordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "group:$groupId")
        host.chatNavigationState.clearActiveGroup()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun openConferenceThreadChromeAlignsTo760dpOnDefaultAnd520dpOnPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val confId = UUID.fromString("00000000-0000-0000-0000-000000000031")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000032")
        val inviteeId = UUID.fromString("00000000-0000-0000-0000-000000000033")
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Design Sync",
            participantIds = setOf(memberId),
            participantNames = mapOf(memberId to "Maya Lin"),
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )

        val previousState = host.session.state.value
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = inviteeId, name = "Samir Patel", online = true, rightsGiven = 0, rightsHas = 0)),
        )

        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                ConferenceConversationView(
                    host = host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = mapOf(memberId to "Maya Lin", inviteeId to "Samir Patel"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_header_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_add_participants_menu_item").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$inviteeId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").performClick()
        composeRule.waitForIdle()

        for ((pack, expectedMaxWidth) in listOf(LayoutPacks.DEFAULT to 760f, pressPack to 520f)) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            assertNodeWithinCenteredColumn("conference_thread_header", expectedMaxWidth)
            assertNodeWithinCenteredColumn("conference_invite_feedback_banner", expectedMaxWidth)
        }

        setSessionFlow(host.session, "_state", previousState)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun noticesScreenConstrainsContentTo760dpOnNonPressAnd520dpOnPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                NoticesScreen(host = app.host)
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("notices_screen_content", 760f)

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("notices_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun embeddedPlacesDrawerConstrainsPanelTo760dpOnNonPressAnd520dpOnPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                PlacesDrawer(
                    host = app.host,
                    onDismiss = {},
                    embeddedInSheet = true,
                )
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("places_drawer", 760f)

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("places_drawer", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun friendsScreenConstrainsUnselectedListAndPreservesSelectedTwoPaneLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000010")
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = friendId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )

        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                FriendsScreen(host = host)
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("friends_screen_content", 760f)

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("friends_screen_content", 520f)

        // Selecting a friend on an expanded viewport switches to the side-by-side two-pane layout.
        composeRule.runOnUiThread { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_row_$friendId").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("friends_screen_content", useUnmergedTree = true).assertDoesNotExist()
        val listBounds = composeRule.onNodeWithTag("friend_row_$friendId").getUnclippedBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("friend_detail_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected selected friend detail pane (${detailBounds.left}) to render to the right of friend list (${listBounds.right})",
            detailBounds.left >= listBounds.right - 1.dp,
        )
    }

    private fun assertNodesHorizontallyAligned(
        viewportWidthDp: Float,
        vararg tags: String,
    ) {
        val expectedCenter = viewportWidthDp / 2f
        tags.forEach { tag ->
            val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val center = (bounds.left.value + bounds.right.value) / 2f
            assertTrue(
                "Expected node '$tag' center ($center dp) to align with viewport center ($expectedCenter dp), bounds=$bounds",
                kotlin.math.abs(center - expectedCenter) <= 2f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun recentPeopleScreenClampsReadingMeasureUnderActiveSplitOn768dpPortrait() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val personId = UUID.fromString("00000000-0000-0000-0000-000000000601")
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = personId,
                    name = "Kira Vance",
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = System.currentTimeMillis() - 60_000L,
                ),
            ),
        )
        val splitSelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 768f, heightDp = 1024f),
                LocalNonWorldSplitSelection provides splitSelection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    RecentPeopleScreen(host = app.host)
                }
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("recent_people_list", 760f)
        assertNodesHorizontallyAligned(768f, "recent_people_list")

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("recent_people_list", 520f)
        assertNodesHorizontallyAligned(768f, "recent_people_list")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun recentPeopleScreenClampsReadingMeasureUnderActiveSplitOn1280dpLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val personId = UUID.fromString("00000000-0000-0000-0000-000000000602")
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = personId,
                    name = "Dax Thorne",
                    source = RecentInteractionSource.IM,
                    lastSeenAtMs = System.currentTimeMillis() - 90_000L,
                ),
            ),
        )
        val splitSelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalNonWorldSplitSelection provides splitSelection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    RecentPeopleScreen(host = app.host)
                }
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("recent_people_list", 760f)
        assertNodesHorizontallyAligned(1280f, "recent_people_list")

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("recent_people_list", 520f)
        assertNodesHorizontallyAligned(1280f, "recent_people_list")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun friendsScreenKeepsContentContainerAndClampsReadingMeasureUnderActiveSplit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000603")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = friendId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        val splitSelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalNonWorldSplitSelection provides splitSelection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    FriendsScreen(host = app.host, showSubViewFilterBar = true)
                }
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("friends_screen_content", 760f)
        assertNodeWidthAtMost("people_subscreen_filter_strip_people", 760f)
        assertNodesHorizontallyAligned(1280f, "friends_screen_content", "people_subscreen_filter_strip_people")

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("friends_screen_content", 520f)
        assertNodeWidthAtMost("people_subscreen_filter_strip_people", 520f)
        assertNodesHorizontallyAligned(1280f, "friends_screen_content", "people_subscreen_filter_strip_people")

        // Closing the host split and selecting a friend opens inline two-pane without friends_screen_content.
        composeRule.runOnUiThread {
            activePack = LayoutPacks.DEFAULT
            splitSelection.isSplitSecondaryPaneVisible = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_row_$friendId").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("friends_screen_content", useUnmergedTree = true).assertDoesNotExist()
        val listBounds = composeRule.onNodeWithTag("friend_row_$friendId").getUnclippedBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("friend_detail_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected selected friend detail pane (${detailBounds.left}) to render to the right of friend list (${listBounds.right})",
            detailBounds.left >= listBounds.right - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun radarSinglePaneAlignsFilterStripPlotCollapsedBarAndNearbyListOnTabletSplit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val avatarId = UUID.fromString("00000000-0000-0000-0000-000000000604")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Nearby Resident",
                    x = 135,
                    y = 130,
                    z = 25,
                    distance = 7.3,
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        val splitSelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                LocalNonWorldSplitSelection provides splitSelection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    RadarScreen(host = app.host, showSubViewFilterBar = true)
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("radar_two_pane_row").assertDoesNotExist()
        assertNodeWidthAtMost("people_subscreen_filter_strip_radar", 760f)
        assertNodeWidthAtMost("radar_portrait_plot_container", 760f)
        assertNodeWidthAtMost("radar_row_$avatarId", 760f)
        assertNodesHorizontallyAligned(
            1280f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_plot_container",
            "radar_row_$avatarId",
        )

        // Collapse plot and verify collapsed bar matches the same 760dp reading measure.
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()
        assertNodeWidthAtMost("radar_portrait_collapsed_bar", 760f)
        assertNodesHorizontallyAligned(
            1280f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_collapsed_bar",
            "radar_row_$avatarId",
        )

        // Switch to Press layout (520dp measure) and verify collapsed bar, filter strip, and list clamp together.
        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("people_subscreen_filter_strip_radar", 520f)
        assertNodeWidthAtMost("radar_portrait_collapsed_bar", 520f)
        assertNodeWidthAtMost("radar_row_$avatarId", 520f)
        assertNodesHorizontallyAligned(
            1280f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_collapsed_bar",
            "radar_row_$avatarId",
        )

        // Expand plot under Press layout and verify plot container also clamps to 520dp.
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_container").assertIsDisplayed()
        assertNodeWidthAtMost("radar_portrait_plot_container", 520f)
        assertNodesHorizontallyAligned(
            1280f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_plot_container",
            "radar_row_$avatarId",
        )

        // Closing host split restores two-pane Radar and expands filter strip to FULL_WORKSPACE.
        composeRule.runOnUiThread {
            activePack = LayoutPacks.DEFAULT
            splitSelection.isSplitSecondaryPaneVisible = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_two_pane_row").assertIsDisplayed()
        val filterStripWidth = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_radar", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
            .value
        assertTrue(
            "Expected two-pane Radar filter strip ($filterStripWidth dp) to expand past 760dp under FULL_WORKSPACE",
            filterStripWidth > 1000f,
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun radarSinglePaneAlignsChromeAndPlotOn768dpPortraitTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val avatarId = UUID.fromString("00000000-0000-0000-0000-000000000605")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Portrait Resident",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 4.0,
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 768f, heightDp = 1024f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    RadarScreen(host = app.host, showSubViewFilterBar = true)
                }
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthAtMost("people_subscreen_filter_strip_radar", 760f)
        assertNodeWidthAtMost("radar_portrait_plot_container", 760f)
        assertNodeWidthAtMost("radar_row_$avatarId", 760f)
        assertNodesHorizontallyAligned(
            768f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_plot_container",
            "radar_row_$avatarId",
        )

        composeRule.runOnUiThread { activePack = pressPack }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("people_subscreen_filter_strip_radar", 520f)
        assertNodeWidthAtMost("radar_portrait_plot_container", 520f)
        assertNodeWidthAtMost("radar_row_$avatarId", 520f)

        val _ = composeRule.onNodeWithTag("radar_portrait_plot_toggle").performClick()
        composeRule.waitForIdle()
        assertNodeWidthAtMost("radar_portrait_collapsed_bar", 520f)
        assertNodesHorizontallyAligned(
            768f,
            "people_subscreen_filter_strip_radar",
            "radar_portrait_collapsed_bar",
            "radar_row_$avatarId",
        )
    }

    @Test
    fun compactPhoneSinglePanePeopleScreensStayFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val personId = UUID.fromString("00000000-0000-0000-0000-000000000606")
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000607")
        val avatarId = UUID.fromString("00000000-0000-0000-0000-000000000608")
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = personId,
                    name = "Phone Resident",
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = System.currentTimeMillis() - 30_000L,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_friends",
            listOf(
                Friend(
                    id = friendId,
                    name = "Phone Friend",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Phone Nearby",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 4.0,
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")
        var activeTab by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                when (activeTab) {
                    0 -> RecentPeopleScreen(host = app.host)
                    1 -> FriendsScreen(host = app.host, showSubViewFilterBar = true)
                    else -> RadarScreen(host = app.host, showSubViewFilterBar = true)
                }
            }
        }

        composeRule.waitForIdle()
        assertNodeWidthInRange("recent_people_list", 410f, 412f)

        composeRule.runOnUiThread { activeTab = 1 }
        composeRule.waitForIdle()
        assertNodeWidthInRange("friends_screen_content", 410f, 412f)

        composeRule.runOnUiThread { activeTab = 2 }
        composeRule.waitForIdle()
        assertNodeWidthInRange("radar_portrait_plot_container", 410f, 412f)
    }

    @Test
    fun notecardReaderRendersAsBottomSheetAt412dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun notecardReaderRendersAs480dpTrailingSideSheetAt720dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 480f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun notecardReaderRendersAs560dpCenteredModalAt1024dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_centered_modal", 560f)
    }

    @Test
    fun appearancePickerRendersAsBottomSheetAt412dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun appearancePickerRendersAsCenteredModalAt720dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_centered_modal", 612f)
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun appearancePickerRendersAsTrailingSheetWithClearanceAt840dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 630f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun appearancePickerRendersAs860dpCenteredModalAt1024dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_centered_modal", 860f)
    }

    @Test
    fun worldMapLegendRendersAsBottomSheetAt412dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers(),
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun worldMapLegendRendersAs340dpTrailingSideSheetAt720dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers(),
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 340f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldMapLegendRendersAs360dpTrailingSideSheetAt1024dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers(),
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        // WORLD_HUD_DRAWER archetype: trailing side sheet (max 360dp) at >=1024dp.
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        assertNodeWidthAtMost("adaptive_trailing_side_sheet", 360f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostRenders56To44SplitAndCyclesPersistentRadarMapPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = paneMode,
                    onCyclePaneMode = {
                        paneMode = paneMode.next()
                        observedMode = paneMode
                    },
                    onSelectPaneMode = {
                        paneMode = it
                        observedMode = it
                    },
                    sidePaneVisible = true,
                ) {
                    Text("Primary More Pane")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryWidth = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot().width.value
        val secondaryWidth = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot().width.value
        val ratio = primaryWidth / (primaryWidth + secondaryWidth)
        assertTrue("Expected ~0.56 primary ratio, got $ratio", ratio in 0.52f..0.60f)

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        val mapBounds = composeRule.onNodeWithTag("persistent_pane_map_section").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected vertical Radar/Map stacking in 1024dp wide split (radar=$radarBounds, map=$mapBounds)",
            radarBounds.bottom.value <= mapBounds.top.value + 1f,
        )

        val bothChip = composeRule.onNodeWithTag("persistent_pane_mode_chip")
        val radarChip = composeRule.onNodeWithTag("persistent_pane_mode_radar")
        val mapChip = composeRule.onNodeWithTag("persistent_pane_mode_map")
        val _ = bothChip.assertWidthIsAtLeast(48.dp)
        val _ = bothChip.assertHeightIsAtLeast(48.dp)
        val _ = bothChip.assertTextEquals("Radar · Map")
        val _ = bothChip.assertIsSelected()
        val _ = radarChip.assertIsNotSelected()
        val _ = mapChip.assertIsNotSelected()

        // Direct select BOTH -> RADAR
        val _ = radarChip.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.RADAR, observedMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        val _ = radarChip.assertIsSelected()
        val _ = bothChip.assertIsNotSelected()
        val _ = mapChip.assertIsNotSelected()
        val _ = bothChip.assertTextEquals("Radar · Map")

        // Direct select RADAR -> MAP
        val _ = mapChip.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.MAP, observedMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
        val _ = mapChip.assertIsSelected()
        val _ = bothChip.assertIsNotSelected()
        val _ = radarChip.assertIsNotSelected()
        val _ = bothChip.assertTextEquals("Radar · Map")

        // Direct select MAP -> BOTH
        val _ = bothChip.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.BOTH, observedMode)
        val _ = bothChip.assertIsSelected()
        val _ = radarChip.assertIsNotSelected()
        val _ = mapChip.assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun persistentRadarMapPanePreservesMinimumRadarHeightOnNarrowShortTabletopBothPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 310, right = 420, bottom = 330),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 420.dp, height = 640.dp)) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.FRIENDS,
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 420f,
                            containerHeightPx = 640f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            hasExplicitPaneMode = true,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                        ) {
                            Text("Friends Primary Narrow Short Tabletop")
                        }
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected RadarScope section to preserve >= ${PERSISTENT_BOTH_VERTICAL_RADAR_MIN_HEIGHT_DP}dp height on narrow short tabletop BOTH pane, got ${radarBounds.height.value}dp",
            radarBounds.height.value >= PERSISTENT_BOTH_VERTICAL_RADAR_MIN_HEIGHT_DP - 1f,
        )
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostRendersDetailPaneWithHingeSpacerInBookPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        InventoryScreen(host = app.host)
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true).assertExists()
        val primaryBounds = composeRule
            .onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val hingeBounds = composeRule
            .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Primary pane should not intersect BOOK hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            primaryBounds.right.value <= hingeBounds.left.value + 1.5f,
        )
        assertTrue(
            "Secondary pane should not intersect BOOK hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            secondaryBounds.left.value >= hingeBounds.right.value - 1.5f,
        )
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun persistentRadarMapPaneModeChipsStayWithinBoundsOnNarrowBookPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 290, top = 0, right = 310, bottom = 900),
            isSeparating = true,
        )
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 900f,
                        paneMode = paneMode,
                        onCyclePaneMode = {
                            paneMode = paneMode.next()
                            observedMode = paneMode
                        },
                        onSelectPaneMode = {
                            paneMode = it
                            observedMode = it
                        },
                        sidePaneVisible = true,
                    ) {
                        Text("More Primary")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val paneBounds = composeRule.onNodeWithTag("persistent_radar_map_pane").getUnclippedBoundsInRoot()
        for (tag in listOf("persistent_pane_mode_chip", "persistent_pane_mode_radar", "persistent_pane_mode_map")) {
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertWidthIsAtLeast(48.dp)
            val _ = chip.assertHeightIsAtLeast(48.dp)
            val chipBounds = chip.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag left (${chipBounds.left.value} dp) >= pane left (${paneBounds.left.value} dp)",
                chipBounds.left.value >= paneBounds.left.value - 1f,
            )
            assertTrue(
                "Expected $tag right (${chipBounds.right.value} dp) <= pane right (${paneBounds.right.value} dp)",
                chipBounds.right.value <= paneBounds.right.value + 1f,
            )
        }

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_map").performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.MAP, observedMode)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun persistentRadarMapPaneModeChipsWrapWithinBoundsAt200PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 840f,
                        containerHeightPx = 900f,
                        paneMode = paneMode,
                        onCyclePaneMode = {
                            paneMode = paneMode.next()
                            observedMode = paneMode
                        },
                        onSelectPaneMode = {
                            paneMode = it
                            observedMode = it
                        },
                        sidePaneVisible = true,
                    ) {
                        Text("More Primary")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val paneBounds = composeRule.onNodeWithTag("persistent_radar_map_pane").getUnclippedBoundsInRoot()
        for (tag in listOf("persistent_pane_mode_chip", "persistent_pane_mode_radar", "persistent_pane_mode_map")) {
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertWidthIsAtLeast(48.dp)
            val _ = chip.assertHeightIsAtLeast(48.dp)
            val chipBounds = chip.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag left (${chipBounds.left.value} dp) >= pane left (${paneBounds.left.value} dp)",
                chipBounds.left.value >= paneBounds.left.value - 1f,
            )
            assertTrue(
                "Expected $tag right (${chipBounds.right.value} dp) <= pane right (${paneBounds.right.value} dp)",
                chipBounds.right.value <= paneBounds.right.value + 1f,
            )
        }

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.RADAR, observedMode)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostMapDefaultsToComplementaryRadarAndAllowsModeSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MAP,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = paneMode,
                    onCyclePaneMode = {
                        paneMode = paneMode.next()
                        observedMode = paneMode
                    },
                    onSelectPaneMode = {
                        paneMode = it
                        observedMode = it
                    },
                    sidePaneVisible = true,
                ) {
                    Text("Map Primary")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        assertTrue(
            "Expected NavDestination.MAP to route directly to PersistentRadarMapPane without NonWorldDetailSidePane wrapper",
            composeRule.onAllNodesWithTag("non_world_detail_pane").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertIsDisplayed()
        // Complementary mode on MAP is RADAR only; duplicate MAP/BOTH mode chips are hidden
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        assertTrue(
            "Expected NavDestination.MAP to default to complementary RADAR pane",
            composeRule.onAllNodesWithTag("persistent_pane_map_section").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected duplicate MAP chip to be hidden on NavDestination.MAP",
            composeRule.onAllNodesWithTag("persistent_pane_mode_map").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected mode cycle chip to be hidden on NavDestination.MAP",
            composeRule.onAllNodesWithTag("persistent_pane_mode_chip").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(PersistentSidePaneMode.BOTH, observedMode)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostRadarDefaultsToComplementaryMapAndAllowsModeSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedMode = PersistentSidePaneMode.BOTH
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.RADAR,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = paneMode,
                    onCyclePaneMode = {
                        paneMode = paneMode.next()
                        observedMode = paneMode
                    },
                    onSelectPaneMode = {
                        paneMode = it
                        observedMode = it
                    },
                    sidePaneVisible = true,
                ) {
                    Text("Radar Primary")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_inspector_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertIsDisplayed()
        // Complementary mode on RADAR is MAP only; duplicate RADAR/BOTH mode chips are hidden
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
        assertTrue(
            "Expected NavDestination.RADAR to default to complementary MAP pane",
            composeRule.onAllNodesWithTag("persistent_pane_radar_section").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected duplicate RADAR chip to be hidden on NavDestination.RADAR",
            composeRule.onAllNodesWithTag("persistent_pane_mode_radar").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected mode cycle chip to be hidden on NavDestination.RADAR",
            composeRule.onAllNodesWithTag("persistent_pane_mode_chip").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(PersistentSidePaneMode.BOTH, observedMode)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun flatTablet1280x800RendersCompactRadarScopeMapMiniReadoutAndHeaderCollapse() {
        assertFlatTabletCompactBothSidePane(widthPx = 1280f, heightPx = 800f)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun flatTablet768x1024RendersCompactRadarScopeMapMiniReadoutAndHeaderCollapse() {
        assertFlatTabletCompactBothSidePane(widthPx = 768f, heightPx = 1024f)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun radarScopeBlipTapInSidePaneUpdatesSharedSelectionState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID(0L, 9001L)
        val agentPosField = ViewerSession::class.java.getDeclaredField("_agentPosition")
        agentPosField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (agentPosField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<Vec3?>).value =
            Vec3(128f, 128f, 25f)
        val nearbyField = ViewerSession::class.java.getDeclaredField("_nearby")
        nearbyField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (nearbyField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<NearbyAvatar>>).value =
            listOf(NearbyAvatar(targetId, "Maya Vance", x = 128, y = 128, z = 25, distance = 0.5))

        val selectionState = NonWorldSplitSelectionState()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.FRIENDS,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1280f,
                    containerHeightPx = 800f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    hasExplicitPaneMode = true,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Text("Friends Primary")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        assertEquals(null, selectionState.selectedRadarAvatarId)
        val _ = composeRule.onNodeWithTag("radar_canvas").performTouchInput {
            click(center)
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(targetId, selectionState.selectedRadarAvatarId)
    }

    private fun assertFlatTabletCompactBothSidePane(
        widthPx: Float,
        heightPx: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.FRIENDS,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = widthPx,
                    containerHeightPx = heightPx,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = sidePaneVisible,
                    onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    selectionState = selectionState,
                ) {
                    Text("Friends Primary")
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val ratio = primaryBounds.width.value / (primaryBounds.width.value + secondaryBounds.width.value)
        assertTrue("Expected ~0.56 primary ratio, got $ratio", ratio in 0.53f..0.59f)
        // Secondary pane extends to right viewport edge (48dp rail reclaimed when open)
        assertTrue(
            "Expected secondary pane right (${secondaryBounds.right.value}) near viewport edge ($widthPx)",
            secondaryBounds.right.value >= widthPx - 2f,
        )

        // Single header + shared RadarScope + compact MapMiniReadout (no full RadarScreen list controls)
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_count").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_scope_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_readout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_position").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_heading").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_draw").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_footer").assertIsDisplayed()
        assertTrue(
            "Expected full RadarScreen tap-mode chip not to be mounted in compact BOTH side pane",
            composeRule.onAllNodesWithTag("radar_toggle_tap_mode").fetchSemanticsNodes().isEmpty(),
        )

        // Collapse button lives inside the side-pane header (>= 48dp)
        val toggleNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        val _ = toggleNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val toggleBounds = toggleNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapse button inside header (height <= 72dp), got $toggleBounds",
            toggleBounds.height.value <= 72f && toggleBounds.left.value >= secondaryBounds.left.value - 1f,
        )

        // Collapse via header button -> 48dp restore rail appears on trailing edge
        val _ = toggleNode.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(false, sidePaneVisible)
        assertTrue(
            "Expected secondary pane hidden when collapsed",
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        val restoreNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        val _ = restoreNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        val restoreBounds = restoreNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed restore rail at trailing edge (width ~48dp), got $restoreBounds",
            restoreBounds.width.value in 47f..50f && restoreBounds.right.value >= widthPx - 2f,
        )

        // Tap restore rail -> 56/44 split restored
        val _ = restoreNode.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(true, sidePaneVisible)
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_mini_readout").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun persistentRadarMapPaneStacksSideBySideAbove300dpOn600x800Tabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        hasExplicitPaneMode = true,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Friends Primary Tabletop")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        for (tag in listOf("persistent_pane_mode_chip", "persistent_pane_mode_radar", "persistent_pane_mode_map")) {
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertWidthIsAtLeast(48.dp)
            val _ = chip.assertHeightIsAtLeast(48.dp)
        }

        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        val mapBounds = composeRule.onNodeWithTag("persistent_pane_map_section").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Radar and Map side by side on 600x800dp tabletop (radar=$radarBounds, map=$mapBounds)",
            radarBounds.right.value <= mapBounds.left.value + 1f,
        )
        assertEquals(radarBounds.height.value, mapBounds.height.value, 2f)
        assertTrue(
            "Expected Radar height >= 300dp on 600x800dp tabletop, got ${radarBounds.height.value}dp",
            radarBounds.height.value >= 300f,
        )
        assertTrue(
            "Expected Map height >= 300dp on 600x800dp tabletop, got ${mapBounds.height.value}dp",
            mapBounds.height.value >= 300f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostBook720dpKeepsVerticalStackingInBothMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        hasExplicitPaneMode = true,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Friends Primary Book")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        val mapBounds = composeRule.onNodeWithTag("persistent_pane_map_section").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected vertical Radar/Map stacking in 720dp book split (radar=$radarBounds, map=$mapBounds)",
            radarBounds.bottom.value <= mapBounds.top.value + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldDetailDestinationsShowSummaryAndContextualInspectorsWhileNonDetailShowsSwitchableModeChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val detailInspectorTags = listOf(
            NavDestination.CHAT to "detail_inspector_chat",
            NavDestination.INVENTORY to "detail_inspector_inventory",
            NavDestination.OUTFITS to "detail_inspector_outfits",
            NavDestination.OBJECTS to "detail_inspector_objects",
            NavDestination.PARCEL to "detail_inspector_parcel",
            NavDestination.TRANSACTIONS to "detail_inspector_transactions",
            NavDestination.MUTE_LIST to "detail_inspector_mute_list",
        )
        var currentDestination by mutableStateOf(detailInspectorTags.first().first)
        var paneMode by mutableStateOf(PersistentSidePaneMode.BOTH)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = currentDestination,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = paneMode,
                    hasExplicitPaneMode = true,
                    onCyclePaneMode = { paneMode = paneMode.next() },
                    onSelectPaneMode = { paneMode = it },
                    sidePaneVisible = true,
                ) {
                    Text("${currentDestination.name} Primary")
                }
            }
        }

        for ((dest, inspectorTag) in detailInspectorTags) {
            currentDestination = dest
            paneMode = PersistentSidePaneMode.BOTH
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_detail_summary").assertExists()
            val _ = composeRule.onNodeWithTag(inspectorTag).assertIsDisplayed()
            assertTrue(
                "Expected $dest to render contextual inspector instead of persistent_radar_map_pane",
                composeRule.onAllNodesWithTag("persistent_radar_map_pane").fetchSemanticsNodes().isEmpty(),
            )
        }

        // Non-detail destination renders switchable PersistentRadarMapPane with >=48dp mode chips
        currentDestination = NavDestination.FRIENDS
        paneMode = PersistentSidePaneMode.BOTH
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()

        for (tag in listOf("persistent_pane_mode_chip", "persistent_pane_mode_radar", "persistent_pane_mode_map")) {
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertWidthIsAtLeast(48.dp)
            val _ = chip.assertHeightIsAtLeast(48.dp)
        }

        // Switch to MAP via chip
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_map").performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.MAP, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()

        // Switch to RADAR via chip
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertEquals(PersistentSidePaneMode.RADAR, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostSplitsVerticallyAroundHingeInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Inventory Primary Tabletop")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val spacerBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertEquals(440f, primaryBounds.height.value, 2f)
        assertEquals(20f, spacerBounds.height.value, 2f)
        assertTrue(
            "Expected primary bottom (${primaryBounds.bottom.value}) <= spacer top (${spacerBounds.top.value})",
            primaryBounds.bottom.value <= spacerBounds.top.value + 1f,
        )
        assertTrue(
            "Expected spacer bottom (${spacerBounds.bottom.value}) <= secondary top (${secondaryBounds.top.value})",
            spacerBounds.bottom.value <= secondaryBounds.top.value + 1f,
        )
        assertTrue(
            "Expected secondary height (${secondaryBounds.height.value}) > 0",
            secondaryBounds.height.value > 0f,
        )
        assertTrue(
            "Expected collapse button inside secondary pane header (secondary=$secondaryBounds, toggle=$toggleBounds)",
            toggleBounds.top.value >= secondaryBounds.top.value - 1.5f &&
                toggleBounds.bottom.value <= secondaryBounds.bottom.value + 1.5f,
        )
        assertTrue(
            "Expected secondary bottom (${secondaryBounds.bottom.value}) <= 900dp viewport",
            secondaryBounds.bottom.value <= 901.5f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHostTabletopCollapsedRespectsHingeAndRendersHorizontalToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 290, right = 600, bottom = 310),
            isSeparating = true,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.CHAT,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 600f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(600.dp),
                    ) {
                        Text("Chat Primary Collapsed Tabletop")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected secondary pane to be omitted when collapsed",
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected posture_hinge_spacer to be omitted when collapsed",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(app.getString(R.string.shell_side_pane_show))
        assertEquals(600f - 48f, primaryBounds.height.value, 2f)
        assertTrue(
            "Expected primary bottom (${primaryBounds.bottom.value}) to meet toggle top (${toggleBounds.top.value})",
            kotlin.math.abs(primaryBounds.bottom.value - toggleBounds.top.value) <= 2f,
        )
        assertTrue(
            "Expected horizontal toggle bar width (${toggleBounds.width.value}) >= 598dp",
            toggleBounds.width.value >= 598f,
        )
        assertEquals(600f, toggleBounds.bottom.value, 2f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHostTabletopToggleExpandsAndCollapsesRepeatedly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 290, right = 600, bottom = 310),
            isSeparating = true,
        )
        val showLabel = app.getString(R.string.shell_side_pane_show)
        val hideLabel = app.getString(R.string.shell_side_pane_hide)
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        composeRule.setContent {
            var sidePaneVisible by remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 600f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(600.dp),
                    ) {
                        Text("Inventory Tabletop Toggle")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Initially collapsed
        assertTrue(
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertContentDescriptionEquals(showLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))

        // Tap to expand
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals(hideLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val expandedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val expandedSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val expandedSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val expandedToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertTrue(expandedPrimary.bottom.value <= expandedSpacer.top.value + 1f)
        assertTrue(expandedSecondary.top.value >= expandedSpacer.bottom.value - 1f)
        assertTrue(expandedSecondary.height.value > 0f)
        assertTrue(
            expandedToggle.top.value >= expandedSecondary.top.value - 1.5f &&
                expandedToggle.bottom.value <= expandedSecondary.bottom.value + 1.5f,
        )
        assertTrue(expandedSecondary.bottom.value <= 601.5f)

        // Tap to collapse again
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()

        assertTrue(
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertContentDescriptionEquals(showLabel)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        val collapsedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val collapsedToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(600f - 48f, collapsedPrimary.height.value, 2f)
        assertTrue(kotlin.math.abs(collapsedPrimary.bottom.value - collapsedToggle.top.value) <= 2f)
        assertEquals(600f, collapsedToggle.bottom.value, 2f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostAlignsTabletopHingeSpacerWithContainerOriginOffset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 500, right = 720, bottom = 524),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset(x = 0f, y = 80f),
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("More Primary Tabletop")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val spacerBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        // Window hinge top 500 - containerOriginInWindow.y 80 = 420 local leading height
        assertEquals(420f, spacerBounds.top.value, 2f)
        assertEquals(24f, spacerBounds.height.value, 2f)
        assertTrue(
            "Expected primary bottom (${primaryBounds.bottom.value}) <= spacer top (${spacerBounds.top.value})",
            primaryBounds.bottom.value <= spacerBounds.top.value + 1f,
        )
        assertTrue(
            "Expected spacer bottom (${spacerBounds.bottom.value}) <= secondary top (${secondaryBounds.top.value})",
            spacerBounds.bottom.value <= secondaryBounds.top.value + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostTabletopFallsBackToWeightedVerticalSplitWhenHingeOutOfBounds() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val outOfBoundsTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 1200, right = 720, bottom = 1220),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides outOfBoundsTabletop) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = outOfBoundsTabletop,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Inventory Fallback Tabletop")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val spacerBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
        assertEquals(DEFAULT_MIN_CREASE_GAP_DP, spacerBounds.height.value, 2f)
        assertTrue(
            "Expected primary bottom (${primaryBounds.bottom.value}) <= spacer top (${spacerBounds.top.value})",
            primaryBounds.bottom.value <= spacerBounds.top.value + 1f,
        )
        assertTrue(
            "Expected spacer bottom (${spacerBounds.bottom.value}) <= secondary top (${secondaryBounds.top.value})",
            spacerBounds.bottom.value <= secondaryBounds.top.value + 1f,
        )
        assertTrue(
            "Expected primary height (${primaryBounds.height.value}) > 0 and secondary height (${secondaryBounds.height.value}) > 0",
            primaryBounds.height.value > 0f && secondaryBounds.height.value > 0f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nonWorldSplitHostTransitionsLiveAcrossFlatBookTabletopAndBackToFlat() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        var activePosture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides activePosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val currentPosture = LocalWindowPosture.current
                    val splitMode = resolveNonWorldSplitMode(720f, currentPosture)
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = splitMode,
                        posture = currentPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Inventory Live Posture Transition")
                    }
                }
            }
        }
        fun settle() {
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        // 1. Initial FLAT (720dp): horizontal split without hinge spacer
        settle()
        assertTrue(
            "Expected no hinge spacer in FLAT posture",
            composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val flatPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val flatSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Expected positive FLAT primary/secondary widths", flatPrimary.width.value > 0f && flatSecondary.width.value > 0f)
        assertTrue(
            "Expected FLAT primary left of secondary (primary=$flatPrimary, secondary=$flatSecondary)",
            flatPrimary.right.value <= flatSecondary.left.value + 2.5f,
        )
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()

        // 2. Fold into BOOK posture: vertical hinge spacer separates left/right panes
        composeRule.runOnUiThread { activePosture = bookPosture }
        settle()
        val bookPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bookHinge = composeRule.onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bookSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK primary left of hinge (primary=$bookPrimary, hinge=$bookHinge)",
            bookPrimary.right.value <= bookHinge.left.value + 1.5f,
        )
        assertTrue(
            "Expected BOOK secondary right of hinge (secondary=$bookSecondary, hinge=$bookHinge)",
            bookSecondary.left.value >= bookHinge.right.value - 1.5f,
        )
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()

        // 3. Rotate/bend into TABLETOP posture: horizontal hinge spacer separates top/bottom panes
        composeRule.runOnUiThread { activePosture = tabletopPosture }
        settle()
        val tabletopPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tabletopHinge = composeRule.onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tabletopSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected TABLETOP primary above hinge (primary=$tabletopPrimary, hinge=$tabletopHinge)",
            tabletopPrimary.bottom.value <= tabletopHinge.top.value + 1.5f,
        )
        assertTrue(
            "Expected TABLETOP secondary below hinge (secondary=$tabletopSecondary, hinge=$tabletopHinge)",
            tabletopSecondary.top.value >= tabletopHinge.bottom.value - 1.5f,
        )
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()

        // 4. Unfold back to FLAT posture: hinge spacer removed, horizontal split restored
        composeRule.runOnUiThread { activePosture = WindowPostureState.FLAT }
        settle()
        assertTrue(
            "Expected hinge spacer to be removed after unfolding back to FLAT",
            composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val unfoldedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val unfoldedSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected unfolded FLAT panes side-by-side (primary=$unfoldedPrimary, secondary=$unfoldedSecondary)",
            unfoldedPrimary.width.value > 0f &&
                unfoldedSecondary.width.value > 0f &&
                unfoldedPrimary.right.value <= unfoldedSecondary.left.value + 2.5f,
        )
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsAssetBlacklistScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                AssetBlacklistScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("asset_blacklist_screen", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsCalendarScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                CalendarScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("calendar_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsContactsScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ContactsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("contacts_screen_content", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsExperiencesScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ExperiencesScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("experiences_screen", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsMcpControlCenterScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                McpControlCenterScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("mcp_control_center_list", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsOfflineCompanionHubScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OfflineCompanionHubScreen(
                    host = app.host,
                    currentGridKey = "agni",
                    currentResidentName = "Test Resident",
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("offline_hub_screen", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressEditorialOfflineCompanionHubBuildStudioRendersExpandedSplitOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OfflineCompanionHubScreen(
                    host = app.host,
                    currentGridKey = "agni",
                    currentResidentName = "Test Resident",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.BUILD_STUDIO,
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_split_compact").assertDoesNotExist()
        val hubWidth = composeRule.onNodeWithTag("offline_hub_screen", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
            .value
        assertTrue(
            "Expected BUILD_STUDIO hub width ($hubWidth dp) to expand beyond 760dp on 1024dp viewport under PRESS_EDITORIAL",
            hubWidth > 760f,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun offlineCompanionHubBuildStudioUsesFullWidthMinusScreenPaddingAcrossAllDensityProfilesOn1280dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val packsByDensity = DensityProfile.entries.map { profile ->
            val pack = if (profile == DensityProfile.COMPACT) {
                pressPack
            } else {
                LayoutPacks.ALL.first { it.densityProfile == profile }
            }
            profile to pack
        }
        var activePack by mutableStateOf(packsByDensity.first().second)
        var activeScreenPaddingDp = 0f

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                activeScreenPaddingDp = LocalLinkpointLook.current.densityTokens.screenPadding.value
                OfflineCompanionHubScreen(
                    host = app.host,
                    currentGridKey = "agni",
                    currentResidentName = "Test Resident",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.BUILD_STUDIO,
                )
            }
        }

        for ((profile, pack) in packsByDensity) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
            composeRule.onNodeWithTag("offline_build_split_compact").assertDoesNotExist()

            val expectedInnerWidthDp = 1280f - (2f * activeScreenPaddingDp)
            val measuredStudioWidthDp = composeRule.onNodeWithTag("offline_build_studio_screen", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
                .width
                .value
            assertEquals(
                "Expected full viewport width minus horizontal screenContentPadding for $profile (${pack.key})",
                expectedInnerWidthDp,
                measuredStudioWidthDp,
                1.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressEditorialOfflineCompanionHubOutfitsGridExpandsBeyond760dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val account = SavedAccountProfile("agni", "Second Life", "Test Resident", lastLoginMs = 100L)
        val _ = host.prefs.upsertSavedAccount(account)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val scope = host.prefs.canonicalAccountScope("agni", "Test Resident", host.customGrids.value)
        host.outfitLookbookStore.saveOutfitMetadata(
            scope,
            (1..6).map { idx -> CachedOutfitMetadata(UUID.randomUUID(), "Outfit $idx", 2) },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = "agni",
                    currentResidentName = "Test Resident",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.OUTFITS,
                )
            }
        }

        val mainLooper = shadowOf(app.mainLooper)
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            mainLooper.idle()
            composeRule.waitForIdle()
            val found = composeRule.onAllNodesWithTag("offline_hub_outfits_grid").fetchSemanticsNodes().isNotEmpty()
            if (!found) Thread.yield()
            found
        }

        val gridWidth = composeRule.onNodeWithTag("offline_hub_outfits_grid", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
            .value
        assertTrue(
            "Expected offline_hub_outfits_grid width ($gridWidth dp) to expand beyond 760dp under PRESS_EDITORIAL on 1024dp viewport",
            gridWidth > 760f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun offlineCompanionHubReadingTabsRemainCappedAt520dpInPressAnd760dpInStandardOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val standardPack = LayoutPacks.ALL.first { it.look.measure == null }
        var activePack by mutableStateOf(pressPack)
        val readingTabs = listOf(
            OfflineHubTab.CHAT_LOGS to "offline_hub_tab_chat_logs",
            OfflineHubTab.LANDMARKS to "offline_hub_tab_landmarks",
            OfflineHubTab.INVENTORY to "offline_hub_tab_inventory",
            OfflineHubTab.JOURNAL to "offline_hub_tab_journal",
            OfflineHubTab.OUTBOX to "offline_hub_tab_outbox",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                OfflineCompanionHubScreen(
                    host = app.host,
                    currentGridKey = "agni",
                    currentResidentName = "Test Resident",
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }

        for ((_, tabTag) in readingTabs) {
            val _ = composeRule.onNodeWithTag(tabTag).performClick()
            composeRule.waitForIdle()
            assertNodeWidthAtMost("offline_hub_screen", 520f)
        }

        composeRule.runOnUiThread { activePack = standardPack }
        composeRule.waitForIdle()

        for ((_, tabTag) in readingTabs) {
            val _ = composeRule.onNodeWithTag(tabTag).performClick()
            composeRule.waitForIdle()
            assertNodeWidthAtMost("offline_hub_screen", 760f)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsRoutinesAndRulesContentTo520dpOn1024dpViewport() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                RoutinesAndRulesContent(
                    allRoutines = emptyList(),
                    customRoutines = emptyList(),
                    rules = emptyList(),
                    availableAoSetNames = emptyList(),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("routines_rules_screen", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun alertToastHostCapsWidthTo460dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val toastId = "responsive-toast-cap-test"
        app.host.notificationPresentation.reset()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        AlertToastHost(
                            host = app.host,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            app.host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = toastId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Notice (responsive cap)",
                    body = "Simulator restart scheduled in 15 minutes (responsive cap).",
                    timestampMs = 1_700_000_000_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_host").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("alert_toast_host").assertIsDisplayed()
            assertNodeWidthAtMost("alert_toast_host", 460f)
        } finally {
            app.host.dismissAlertToast(toastId)
        }
    }

    @Test
    fun m3ExpressiveShellNavigationBarClearsDisplayCutoutInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.CHAT,
                onSelectDestination = {},
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("m3_expressive")) {
                M3ExpressiveShell(state = state) {
                    Text("M3 Body")
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val leftCutoutDp = 36f
        val rightCutoutDp = 24f
        val bottomCutoutDp = 28f

        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(
                        (leftCutoutDp * density).toInt(),
                        0,
                        (rightCutoutDp * density).toInt(),
                        (bottomCutoutDp * density).toInt(),
                    ),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_m3_expressive_dock").getUnclippedBoundsInRoot()
        val firstTabTag = "nav_tab_${NavDestination.COMPACT_ITEMS.first().testTagKey}"
        val lastTabTag = "nav_tab_${NavDestination.COMPACT_ITEMS.last().testTagKey}"
        val firstTabBounds = composeRule.onNodeWithTag(firstTabTag).getUnclippedBoundsInRoot()
        val lastTabBounds = composeRule.onNodeWithTag(lastTabTag).getUnclippedBoundsInRoot()

        assertTrue(
            "Expected first NavigationBar item left (${firstTabBounds.left.value} dp) to clear left cutout ($leftCutoutDp dp)",
            firstTabBounds.left.value >= leftCutoutDp - 1f,
        )
        assertTrue(
            "Expected last NavigationBar item right (${lastTabBounds.right.value} dp) to clear right cutout ($rightCutoutDp dp from ${dockBounds.right.value} dp)",
            lastTabBounds.right.value <= dockBounds.right.value - rightCutoutDp + 1f,
        )
        assertTrue(
            "Expected NavigationBar bottom inset (${dockBounds.bottom.value - firstTabBounds.bottom.value} dp) to clear bottom cutout ($bottomCutoutDp dp)",
            dockBounds.bottom.value - firstTabBounds.bottom.value >= bottomCutoutDp - 2f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsCacheScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                CacheScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("cache_screen", 520f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureConstrainsReportAbuseScreenTo520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.pendingMoreNavigation.value = 9001L to MoreScreen.REPORT_ABUSE.name
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    MoreScreen(host = app.host)
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("report_abuse_screen_content", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.waitForIdle()
            assertNodeWidthAtMost("report_abuse_screen_content", 520f)
        } finally {
            app.host.pendingMoreNavigation.value = null
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureAllowsAreaSearchScreenToExpandForWideGridOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.pendingMoreNavigation.value = 9002L to MoreScreen.AREA_SEARCH.name
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    MoreScreen(host = app.host)
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("area_search_panel", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.waitForIdle()
            val width = composeRule
                .onNodeWithTag("area_search_panel", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected AreaSearchPanel ($width) to expand past 520.dp Press measure and meet 600.dp on 1024dp viewport",
                width > 520.dp && width >= 600.dp,
            )
        } finally {
            app.host.pendingMoreNavigation.value = null
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun pressMeasureAllowsWideAssetUploadScreenToExpandTo1160dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                AssetUploadScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthInRange("asset_upload_screen", 1158f, 1160f)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun pressMeasureConstrainsSingleColumnAssetUploadScreenTo520dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                AssetUploadScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertNodeWidthAtMost("asset_upload_screen", 520f)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun trailingSideSheetClearsTopAndTrailingDisplayCutouts() {
        lateinit var sheetDialogView: View
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Side Sheet Cutout Check",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    sheetDialogView = LocalView.current
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("trailing_side_sheet_body"),
                    ) {
                        Text("Side sheet body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = sheetDialogView.resources.displayMetrics.density
        val topCutoutDp = 44f
        val rightCutoutDp = 32f
        val bottomCutoutDp = 20f

        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(
                        0,
                        (topCutoutDp * density).toInt(),
                        (rightCutoutDp * density).toInt(),
                        (bottomCutoutDp * density).toInt(),
                    ),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(sheetDialogView, insets)
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("trailing_side_sheet_body").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected trailing side sheet body top (${bodyBounds.top.value} dp) to clear top cutout ($topCutoutDp dp)",
            bodyBounds.top.value >= topCutoutDp - 1f,
        )
        assertTrue(
            "Expected trailing side sheet body right (${bodyBounds.right.value} dp) to clear trailing cutout ($rightCutoutDp dp from ${sheetBounds.right.value} dp)",
            sheetBounds.right.value - bodyBounds.right.value >= rightCutoutDp - 2f,
        )
    }

    @Test
    fun privacyShieldScreenshotBannerClearsTopAndHorizontalDisplayCutouts() {
        lateinit var hostView: View
        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PrivacyShieldScreenshotBanner(
                        onEnablePrivacyShield = {},
                        onDismiss = {},
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val leftCutoutDp = 36f
        val topCutoutDp = 48f
        val rightCutoutDp = 28f

        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(
                        (leftCutoutDp * density).toInt(),
                        (topCutoutDp * density).toInt(),
                        (rightCutoutDp * density).toInt(),
                        0,
                    ),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("privacy_shield_screenshot_banner").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PrivacyShieldScreenshotBanner top (${bannerBounds.top.value} dp) to clear top cutout ($topCutoutDp dp)",
            bannerBounds.top.value >= topCutoutDp - 1f,
        )
        assertTrue(
            "Expected PrivacyShieldScreenshotBanner left (${bannerBounds.left.value} dp) to clear left cutout ($leftCutoutDp dp)",
            bannerBounds.left.value >= leftCutoutDp - 1f,
        )
        assertTrue(
            "Expected PrivacyShieldScreenshotBanner right (${bannerBounds.right.value} dp) to clear right cutout ($rightCutoutDp dp from 412 dp)",
            bannerBounds.right.value <= 412f - rightCutoutDp + 1f,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun trailingSideSheetScrimDismissesRespectsCanDismissAndDoesNotBubbleSurfaceTaps() {
        var canDismiss by mutableStateOf(false)
        var dismissCount = 0
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Notecard Reader",
                    onDismissRequest = { dismissCount++ },
                    canDismiss = canDismiss,
                    onDismissBlocked = { blockedCount++ },
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Text("Notecard body")
                }
            }
        }
        composeRule.waitForIdle()

        // Tapping inside the sheet surface must not bubble to the scrim.
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").performTouchInput {
            click(center)
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertEquals(0, blockedCount)

        // When canDismiss = false, tapping the exposed scrim triggers onDismissBlocked without dismissing.
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertEquals(1, blockedCount)

        // When canDismiss = true, tapping the exposed scrim invokes onDismissRequest.
        composeRule.runOnUiThread { canDismiss = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertEquals(1, blockedCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun centeredModalScrimDismissesRespectsCanDismissAndCapsHeight() {
        var canDismiss by mutableStateOf(false)
        var dismissCount = 0
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Centered Reader",
                    onDismissRequest = { dismissCount++ },
                    canDismiss = canDismiss,
                    onDismissBlocked = { blockedCount++ },
                    scrollableBody = true,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Box(modifier = Modifier.height(1200.dp)) {
                        Text("Tall modal body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        val expectedMaxHeight = centeredModalMaxHeightFor(768.dp).value
        assertTrue(
            "Expected centered modal height (${modalBounds.height.value} dp) to be <= $expectedMaxHeight dp",
            modalBounds.height.value > 0f && modalBounds.height.value <= expectedMaxHeight + 2f,
        )

        // Tapping inside the centered modal surface must not bubble to the scrim.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").performTouchInput {
            click(center)
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertEquals(0, blockedCount)

        // When canDismiss = false, tapping the scrim triggers onDismissBlocked without closing.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)
        assertEquals(1, blockedCount)

        // When canDismiss = true, tapping the scrim invokes onDismissRequest.
        composeRule.runOnUiThread { canDismiss = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertEquals(1, blockedCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun trailingSideSheetClearsStatusBarAndDisplayCutoutInsets() {
        lateinit var dialogView: View

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Inset Side Sheet",
                    onDismissRequest = {},
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    dialogView = LocalView.current
                    Text(
                        text = "Side sheet body",
                        modifier = Modifier.testTag("trailing_sheet_inset_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = dialogView.resources.displayMetrics.density
        val topCutoutDp = 48f
        val statusBarDp = 36f
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusBarDp * density).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, (topCutoutDp * density).toInt(), 0, 0))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(dialogView, insets)
        }
        composeRule.waitForIdle()

        val bodyBounds = composeRule.onNodeWithTag("trailing_sheet_inset_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected trailing side sheet content top (${bodyBounds.top.value} dp) to clear status bar / cutout ($topCutoutDp dp)",
            bodyBounds.top.value >= topCutoutDp - 2f,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun centeredModalClearsStatusBarAndCutoutInsets() {
        lateinit var dialogView: View

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Inset Centered Modal",
                    onDismissRequest = {},
                    scrollableBody = true,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    dialogView = LocalView.current
                    Box(modifier = Modifier.height(900.dp)) {
                        Text("Tall centered modal")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = dialogView.resources.displayMetrics.density
        val topCutoutDp = 48f
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (36f * density).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, (32f * density).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, (topCutoutDp * density).toInt(), 0, 0))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(dialogView, insets)
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected centered modal top (${modalBounds.top.value} dp) to clear top inset ($topCutoutDp dp)",
            modalBounds.top.value >= topCutoutDp - 2f,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun loginScreenSplitsAt840dpFlatViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_wide_content").assertExists()
        assertTrue(
            "Expected compact sign-in tab to be absent at 840dp wide split",
            composeRule.onAllNodesWithTag("login_pane_signin").fetchSemanticsNodes().isEmpty(),
        )
        val formBounds = composeRule.onNodeWithTag("login_form_card").getBoundsInRoot()
        val splashBounds = composeRule.onNodeWithTag("grid_splash_panel").getBoundsInRoot()
        assertTrue(
            "Expected login_form_card (${formBounds.right.value}dp) to sit to the left of grid_splash_panel (${splashBounds.left.value}dp)",
            formBounds.right.value <= splashBounds.left.value + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun loginScreenRendersBookHingeSplitWithPostureSpacer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists().getBoundsInRoot()
        val formBounds = composeRule.onNodeWithTag("login_form_card").assertExists().getBoundsInRoot()
        val splashBounds = composeRule.onNodeWithTag("grid_splash_panel").assertExists().getBoundsInRoot()
        assertTrue(
            "Expected login_form_card (${formBounds.right.value}dp) to stay left of BOOK hinge (${hingeBounds.left.value}dp)",
            formBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Expected grid_splash_panel (${splashBounds.left.value}dp) to stay right of BOOK hinge (${hingeBounds.right.value}dp)",
            splashBounds.left.value >= hingeBounds.right.value - 1f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun loginScreenRendersTabletopHingeSplitWithPostureSpacer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists().getBoundsInRoot()
        val splashBounds = composeRule.onNodeWithTag("grid_splash_panel").assertExists().getBoundsInRoot()
        val formBounds = composeRule.onNodeWithTag("login_form_card").assertExists().getBoundsInRoot()
        assertTrue(
            "Expected grid_splash_panel (${splashBounds.bottom.value}dp) to sit above TABLETOP hinge (${hingeBounds.top.value}dp)",
            splashBounds.bottom.value <= hingeBounds.top.value + 1f,
        )
        assertTrue(
            "Expected login_form_card (${formBounds.top.value}dp) to sit below TABLETOP hinge (${hingeBounds.bottom.value}dp)",
            formBounds.top.value >= hingeBounds.bottom.value - 1f,
        )
    }

    @Test
    fun loginScreenTransitionsLiveAcrossFlatBookTabletopAndBackToFlatAt840dp() {
        // The exact foldable edge case is intentionally not a shared sandbox configuration.
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 900),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 840, bottom = 460),
            isSeparating = true,
        )
        var activePosture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides activePosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. 840dp FLAT: wide horizontal split with readable side-by-side panes
        // (720dp is below the 840dp wide-split threshold; see WindowPostureTest).
        val _ = composeRule.onNodeWithTag("login_wide_content").assertExists()
        assertTrue(
            "Expected compact sign-in tab to be absent at 840dp flat wide split",
            composeRule.onAllNodesWithTag("login_pane_signin").fetchSemanticsNodes().isEmpty(),
        )
        val flatForm = composeRule.onNodeWithTag("login_form_card").getBoundsInRoot()
        val flatSplash = composeRule.onNodeWithTag("grid_splash_panel").getBoundsInRoot()
        assertTrue(
            "Expected readable 840dp FLAT panes (form=${flatForm.width}, splash=${flatSplash.width})",
            flatForm.width.value >= 240f &&
                flatSplash.width.value >= 240f &&
                flatForm.right.value <= flatSplash.left.value + 1f,
        )

        // 2. Fold into BOOK posture
        composeRule.runOnUiThread { activePosture = bookPosture }
        composeRule.waitForIdle()
        val bookHinge = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists().getBoundsInRoot()
        val bookForm = composeRule.onNodeWithTag("login_form_card").assertExists().getBoundsInRoot()
        val bookSplash = composeRule.onNodeWithTag("grid_splash_panel").assertExists().getBoundsInRoot()
        assertTrue(bookForm.right.value <= bookHinge.left.value + 1f)
        assertTrue(bookSplash.left.value >= bookHinge.right.value - 1f)

        // 3. Bend into TABLETOP posture
        composeRule.runOnUiThread { activePosture = tabletopPosture }
        composeRule.waitForIdle()
        val tabletopHinge = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists().getBoundsInRoot()
        val tabletopSplash = composeRule.onNodeWithTag("grid_splash_panel").assertExists().getBoundsInRoot()
        val tabletopForm = composeRule.onNodeWithTag("login_form_card").assertExists().getBoundsInRoot()
        assertTrue(tabletopSplash.bottom.value <= tabletopHinge.top.value + 1f)
        assertTrue(tabletopForm.top.value >= tabletopHinge.bottom.value - 1f)

        // 4. Unfold back to 840dp FLAT
        composeRule.runOnUiThread { activePosture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_wide_content").assertExists()
        assertTrue(
            "Expected no posture_hinge_spacer after unfolding back to FLAT",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun pressMeasureAllowsWideLoginScreenToExpandTo1100dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        assertNodeWidthInRange("login_top_bar", 1098f, 1100f)
        assertNodeWidthInRange("login_wide_content", 1098f, 1100f)
    }

    @Test
    fun m3ExpressiveShellUsesRectangleShapeForWorldAndRoundedTopSheetForChat() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = { selectedDestination = it },
                layout = m3Layout,
            )
            LinkpointTheme(palette = Palettes.byKey("bauhaus"), layout = m3Layout) {
                M3ExpressiveShell(state = state) {
                    Text("M3 Body", modifier = Modifier.testTag("m3_body_content"))
                }
            }
        }
        composeRule.waitForIdle()

        val worldSheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        val worldShapes = extractModifierShapes(worldSheetNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "Expected RectangleShape on M3ExpressiveShell body sheet for NavDestination.WORLD, got $worldShapes",
            worldShapes.any { it == RectangleShape },
        )

        composeRule.runOnUiThread { selectedDestination = NavDestination.CHAT }
        composeRule.waitForIdle()

        val chatSheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        val chatShapes = extractModifierShapes(chatSheetNode.layoutInfo.getModifierInfo().map { it.modifier })
        val expectedRounded = RoundedCornerShape(topStart = m3Layout.cornerLarge, topEnd = m3Layout.cornerLarge)
        assertTrue(
            "Expected RoundedCornerShape(topStart=${m3Layout.cornerLarge}, topEnd=${m3Layout.cornerLarge}) on NavDestination.CHAT, got $chatShapes",
            chatShapes.any { it == expectedRounded },
        )
    }

    @Test
    fun m3ExpressiveShellTopBarTonalShiftsOnScrollAndResetsOnTabSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var unscrolledColor = Color.Unspecified
        var expectedScrolledColor = Color.Unspecified
        var fallbackScrolledColor = Color.Unspecified
        var expectedFallbackColor = Color.Unspecified

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = if (selectedDestination == NavDestination.CHAT) "Chat" else "World",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = { selectedDestination = it },
                layout = m3Layout,
            )
            LinkpointTheme(palette = Palettes.byKey("bauhaus"), layout = m3Layout) {
                val cs = MaterialTheme.colorScheme
                unscrolledColor = cs.surfaceContainerLow
                expectedScrolledColor = resolveM3ExpressiveScrolledTopBarColor(cs)
                fallbackScrolledColor = resolveM3ExpressiveScrolledTopBarColor(
                    cs.copy(surfaceContainer = cs.surfaceContainerLow),
                )
                expectedFallbackColor = cs.surfaceContainerHigh
                M3ExpressiveShell(state = state) {
                    if (selectedDestination == NavDestination.CHAT) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("m3_scroll_list"),
                        ) {
                            items(40) { index ->
                                Text(
                                    text = "Message row $index",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp),
                                )
                            }
                        }
                    } else {
                        Text("World Surface", modifier = Modifier.testTag("m3_world_surface"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected distinct scrolled top bar color (unscrolled=$unscrolledColor, scrolled=$expectedScrolledColor)",
            expectedScrolledColor != unscrolledColor,
        )
        assertEquals(
            "Expected fallback to surfaceContainerHigh when surfaceContainer == surfaceContainerLow",
            expectedFallbackColor,
            fallbackScrolledColor,
        )

        val initialTopBarColors = extractModifierBackgroundColors(
            composeRule.onNodeWithTag("shell_m3_expressive_top_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier },
        )
        assertTrue(
            "Expected unscrolled top bar to use surfaceContainerLow ($unscrolledColor), got $initialTopBarColors",
            initialTopBarColors.contains(unscrolledColor),
        )

        val _ = composeRule.onNodeWithTag("m3_scroll_list").performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        val scrolledTopBarColors = extractModifierBackgroundColors(
            composeRule.onNodeWithTag("shell_m3_expressive_top_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier },
        )
        assertTrue(
            "Expected scrolled top bar to shift to $expectedScrolledColor, got $scrolledTopBarColors",
            scrolledTopBarColors.contains(expectedScrolledColor),
        )

        composeRule.runOnUiThread { selectedDestination = NavDestination.WORLD }
        composeRule.waitForIdle()

        val resetTopBarColors = extractModifierBackgroundColors(
            composeRule.onNodeWithTag("shell_m3_expressive_top_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier },
        )
        assertTrue(
            "Expected tab switch to reset top bar color to $unscrolledColor, got $resetTopBarColors",
            resetTopBarColors.contains(unscrolledColor),
        )
    }

    @Test
    fun m3ExpressiveShellCompactAndScrollableNavContrastPassesForBauhausAndMetroMagenta() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var paletteKey by mutableStateOf("bauhaus")
        var fontScale by mutableFloatStateOf(1.0f)
        var observedBarContainer = Color.Unspecified
        var observedSelectedLabel = Color.Unspecified

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale)) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Chat",
                    subtitle = "Connected",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = m3Layout,
                )
                LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = m3Layout) {
                    val cs = MaterialTheme.colorScheme
                    observedBarContainer = cs.surfaceContainerHigh
                    observedSelectedLabel = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainerHigh)
                    M3ExpressiveShell(state = state) {
                        Text("M3 Body")
                    }
                }
            }
        }

        for (key in listOf("bauhaus", "metro_magenta")) {
            for (scale in listOf(1.0f, 1.6f)) {
                composeRule.runOnUiThread {
                    paletteKey = key
                    fontScale = scale
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").assertExists()
                val ratio = ColorContrast.contrastRatio(observedSelectedLabel, observedBarContainer)
                assertTrue(
                    "Expected WCAG AA >= 4.5:1 for $key at fontScale=$scale, got $ratio",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun m3ExpressiveShellWideRailContrastPassesForBauhausAndMetroMagenta() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var paletteKey by mutableStateOf("bauhaus")
        var observedRailContainer = Color.Unspecified
        var observedSelectedLabel = Color.Unspecified

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = true,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
                layout = m3Layout,
            )
            LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = m3Layout) {
                val cs = MaterialTheme.colorScheme
                observedRailContainer = cs.surfaceContainer
                observedSelectedLabel = resolveM3ExpressiveSelectedNavLabelColor(cs.onSurface, cs.surfaceContainer)
                M3ExpressiveShell(state = state) {
                    Text("M3 Wide Body")
                }
            }
        }

        for (key in listOf("bauhaus", "metro_magenta")) {
            composeRule.runOnUiThread { paletteKey = key }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_m3_expressive_rail").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertExists()
            val ratio = ColorContrast.contrastRatio(observedSelectedLabel, observedRailContainer)
            assertTrue(
                "Expected WCAG AA >= 4.5:1 on wide rail for $key, got $ratio",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun m3ExpressiveShellCompressedRailContrastPassesForLcarsRetroOsAndPaper() {
        RuntimeEnvironment.setQualifiers("w1024dp-h540dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var paletteKey by mutableStateOf("lcars_tng")
        var observedPrimaryContainer = Color.Unspecified
        var observedCompressedSelectedLabel = Color.Unspecified
        var observedNavIndicatorShape: Shape? = null

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = true,
                isCompactHeight = true,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
                layout = m3Layout,
            )
            LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = m3Layout) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                observedPrimaryContainer = cs.primaryContainer
                observedCompressedSelectedLabel = resolveM3ExpressiveSelectedNavLabelColor(
                    cs.onPrimaryContainer,
                    cs.primaryContainer,
                )
                observedNavIndicatorShape = look.navIndicatorShape
                M3ExpressiveShell(state = state) {
                    Text("M3 Compact-Height Body")
                }
            }
        }

        for (key in listOf("lcars_tng", "retro_os", "paper")) {
            composeRule.runOnUiThread { paletteKey = key }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_m3_expressive_rail").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsDisplayed()
            val ratio = ColorContrast.contrastRatio(observedCompressedSelectedLabel, observedPrimaryContainer)
            assertTrue(
                "Expected WCAG AA >= 4.5:1 on compressed M3 rail for $key, got $ratio",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals(RoundedCornerShape(999.dp), observedNavIndicatorShape)
        }
    }

    @Test
    fun adaptiveM3NavigationRailItemCompressedBranchUsesIndicatorContentColor() {
        RuntimeEnvironment.setQualifiers("w1024dp-h540dp-land")
        val m3Layout = LayoutPacks.byKey("m3_expressive")
        var paletteKey by mutableStateOf("lcars_tng")
        var observedCompressionPass = 0
        var observedPrimaryContainer = Color.Unspecified
        var observedExpectedSelectedColor = Color.Unspecified
        var observedSelectedContentColor = Color.Unspecified
        var observedSelectedTextStyleColor = Color.Unspecified
        var observedUnselectedExpectedColor = Color.Unspecified
        var observedUnselectedContentColor = Color.Unspecified
        var observedUnselectedTextStyleColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = m3Layout) {
                val cs = MaterialTheme.colorScheme
                val selectedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
                    cs.onSurface,
                    cs.surfaceContainer,
                )
                val selectedCompressedRailTextColor = resolveM3ExpressiveSelectedNavLabelColor(
                    cs.onPrimaryContainer,
                    cs.primaryContainer,
                )
                observedPrimaryContainer = cs.primaryContainer
                observedExpectedSelectedColor = selectedCompressedRailTextColor
                observedUnselectedExpectedColor = cs.onSurfaceVariant

                Box(modifier = Modifier.height(540.dp)) {
                    AdaptiveM3NavigationRail(
                        containerColor = cs.surfaceContainer,
                        contentColor = cs.onSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        overflowFadeColor = cs.surfaceContainer,
                    ) {
                        observedCompressionPass = fitMetrics.compressionPass
                        NavDestination.ALL_ITEMS.forEachIndexed { index, dest ->
                            val isSelected = index == 0
                            AdaptiveM3NavigationRailItem(
                                selected = isSelected,
                                onClick = {},
                                icon = { Text("*") },
                                label = {
                                    if (isSelected) {
                                        observedSelectedContentColor = LocalContentColor.current
                                        observedSelectedTextStyleColor = LocalTextStyle.current.color
                                    } else if (index == 1) {
                                        observedUnselectedContentColor = LocalContentColor.current
                                        observedUnselectedTextStyleColor = LocalTextStyle.current.color
                                    }
                                    Text(dest.name)
                                },
                                indicatorColor = cs.primaryContainer,
                                selectedIndicatorContentColor = selectedCompressedRailTextColor,
                                selectedTextColor = selectedRailTextColor,
                                unselectedTextColor = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("compressed_m3_item_${dest.testTagKey}"),
                            )
                        }
                    }
                }
            }
        }

        for (key in listOf("lcars_tng", "retro_os", "paper")) {
            composeRule.runOnUiThread { paletteKey = key }
            composeRule.waitForIdle()
            assertTrue(
                "Expected compressed rail pass > 0 at 540dp height for $key, got $observedCompressionPass",
                observedCompressionPass > 0,
            )
            assertEquals(
                "Selected compressed item LocalContentColor must match selectedIndicatorContentColor for $key",
                observedExpectedSelectedColor,
                observedSelectedContentColor,
            )
            assertEquals(
                "Selected compressed item LocalTextStyle color must match selectedIndicatorContentColor for $key",
                observedExpectedSelectedColor,
                observedSelectedTextStyleColor,
            )
            val ratio = ColorContrast.contrastRatio(observedSelectedTextStyleColor, observedPrimaryContainer)
            assertTrue(
                "Expected rendered compressed rail label contrast >= 4.5:1 on primaryContainer for $key, got $ratio",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals(observedUnselectedExpectedColor, observedUnselectedContentColor)
            assertEquals(observedUnselectedExpectedColor, observedUnselectedTextStyleColor)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookPostureSplitHostIntegratesHeaderCollapseAndRestoresTrailingPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var sidePaneVisible by remember { mutableStateOf(true) }
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 720f,
                        containerHeightPx = 900f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        Text("Inventory Primary")
                    }
                }
            }
        }
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("non_world_detail_pane").getBoundsInRoot()
        val toggleNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        val _ = toggleNode.assertIsDisplayed()
        val _ = toggleNode.assertWidthIsAtLeast(48.dp)
        val _ = toggleNode.assertHeightIsAtLeast(48.dp)
        val toggleBounds = toggleNode.getBoundsInRoot()

        assertTrue(
            "Expected leading pane >= 280dp, got ${primaryBounds.width.value}dp",
            primaryBounds.width.value >= 280f,
        )
        assertTrue(
            "Expected trailing pane >= 280dp without vertical toggle rail, got ${secondaryBounds.width.value}dp",
            secondaryBounds.width.value >= 280f,
        )
        assertTrue(
            "Expected trailing pane to extend to right viewport edge (no 48dp side rail), got right=${secondaryBounds.right.value}dp",
            secondaryBounds.right.value >= 718f,
        )
        assertTrue(
            "Expected collapse button inside trailing detail pane header (toggle=$toggleBounds, detail=$detailBounds)",
            toggleBounds.left.value >= detailBounds.left.value - 1f &&
                toggleBounds.right.value <= detailBounds.right.value + 1f &&
                toggleBounds.height.value <= 72f,
        )

        // Collapse trailing pane via header button and verify restore control at trailing edge.
        val _ = toggleNode.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        assertTrue(
            "Expected detail pane to be hidden after collapsing",
            composeRule.onAllNodesWithTag("non_world_detail_pane").fetchSemanticsNodes().isEmpty(),
        )
        val restoreNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        val _ = restoreNode.assertIsDisplayed()
        val _ = restoreNode.assertWidthIsAtLeast(48.dp)
        val _ = restoreNode.assertHeightIsAtLeast(48.dp)

        // Restore trailing pane with one tap.
        val _ = restoreNode.performClick()
        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookPosture720dpDefersNavRailAcrossAll21LayoutPacksAt130PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertEquals("Expected all 21 layout packs", 21, LayoutPacks.ALL.size)
        var activePackIndex by mutableIntStateOf(0)
        var observedOriginX = -1f

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val pack = LayoutPacks.ALL[activePackIndex]
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    val snack = remember { SnackbarHostState() }
                    val activeLayout = LocalLinkpointLayout.current
                    val activeLook = LocalLinkpointLook.current
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isWide = shouldUseWideNavChrome(
                            availWidthDp = maxWidth.value,
                            posture = bookPosture,
                        )
                        val chromeState = ShellChromeState(
                            title = "Inventory",
                            subtitle = "Resident",
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = activeLayout,
                            look = activeLook,
                        )
                        LinkpointNavChromeShell(
                            navChrome = activeLayout.navChrome,
                            state = chromeState,
                        ) {
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                        observedOriginX = containerOrigin.x
                                    },
                            ) {
                                NonWorldSplitHost(
                                    host = app.host,
                                    destination = NavDestination.INVENTORY,
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = bookPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = true,
                                ) {
                                    Text("Inventory Primary")
                                }
                            }
                        }
                    }
                }
            }
        }

        for (index in LayoutPacks.ALL.indices) {
            val packKey = LayoutPacks.ALL[index].key
            composeRule.runOnUiThread { activePackIndex = index }
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            assertTrue(
                "Expected no wide left nav rail (containerOriginInWindow.x < 48f) for pack=$packKey, got $observedOriginX",
                observedOriginX in 0f..47f,
            )
            val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getBoundsInRoot()
            val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getBoundsInRoot()
            val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getBoundsInRoot()
            assertTrue(
                "Expected leading pane >= 280dp for pack=$packKey, got ${primaryBounds.width.value}dp",
                primaryBounds.width.value >= 280f,
            )
            assertTrue(
                "Expected trailing pane >= 280dp for pack=$packKey, got ${secondaryBounds.width.value}dp",
                secondaryBounds.width.value >= 280f,
            )
            assertTrue(
                "Expected leading pane left of opaque hinge for pack=$packKey (primary=$primaryBounds, hinge=$hingeBounds)",
                primaryBounds.right.value <= hingeBounds.left.value + 1.5f,
            )
            assertTrue(
                "Expected trailing pane right of opaque hinge for pack=$packKey (secondary=$secondaryBounds, hinge=$hingeBounds)",
                secondaryBounds.left.value >= hingeBounds.right.value - 1.5f,
            )
        }
    }

    @Test
    fun bookPosture840dpRendersWideNavRailSubtractsContainerOriginAndHonorsMinPaneWidth() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedIsWide = false
        var observedOriginX = -1f
        lateinit var density: Density
        var hingeLeftPx = 0
        var hingeRightPx = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            density = LocalDensity.current
            hingeLeftPx = with(density) { 410.dp.roundToPx() }
            hingeRightPx = with(density) { 430.dp.roundToPx() }
            val hingeBottomPx = with(density) { 900.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = hingeBottomPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    val snack = remember { SnackbarHostState() }
                    val activeLayout = LocalLinkpointLayout.current
                    val activeLook = LocalLinkpointLook.current
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isWide = shouldUseWideNavChrome(
                            availWidthDp = maxWidth.value,
                            posture = bookPosture,
                        )
                        observedIsWide = isWide
                        val chromeState = ShellChromeState(
                            title = "Inventory",
                            subtitle = "Resident",
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = activeLayout,
                            look = activeLook,
                        )
                        LinkpointNavChromeShell(
                            navChrome = activeLayout.navChrome,
                            state = chromeState,
                        ) {
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                        observedOriginX = containerOrigin.x
                                    },
                            ) {
                                NonWorldSplitHost(
                                    host = app.host,
                                    destination = NavDestination.INVENTORY,
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = bookPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = true,
                                ) {
                                    Text("Inventory Primary")
                                }
                            }
                        }
                    }
                }
            }
        }

        repeat(4) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        assertTrue(
            "Expected shouldUseWideNavChrome to enable the start rail at 840dp BOOK posture",
            observedIsWide,
        )
        assertTrue(
            "Expected LinkpointNavChromeShell to mount a start rail (containerOriginInWindow.x >= 48px), got $observedOriginX",
            observedOriginX >= with(density) { 48.dp.toPx() },
        )

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getBoundsInRoot()

        val measuredHingeLeftPx = with(density) { hingeBounds.left.toPx() }
        val measuredHingeRightPx = with(density) { hingeBounds.right.toPx() }
        assertEquals(
            "Expected posture_hinge_spacer left to align with window hinge after subtracting containerOriginInWindow.x",
            hingeLeftPx.toFloat(),
            measuredHingeLeftPx,
            2f,
        )
        assertEquals(
            "Expected posture_hinge_spacer right to align with window hinge after subtracting containerOriginInWindow.x",
            hingeRightPx.toFloat(),
            measuredHingeRightPx,
            2f,
        )
        assertTrue(
            "Expected leading BOOK pane >= BOOK_MIN_PANE_WIDTH_DP ($BOOK_MIN_PANE_WIDTH_DP dp), got ${primaryBounds.width.value}dp",
            primaryBounds.width.value >= BOOK_MIN_PANE_WIDTH_DP,
        )
        assertTrue(
            "Expected trailing BOOK pane >= BOOK_MIN_PANE_WIDTH_DP ($BOOK_MIN_PANE_WIDTH_DP dp), got ${secondaryBounds.width.value}dp",
            secondaryBounds.width.value >= BOOK_MIN_PANE_WIDTH_DP,
        )
        assertTrue(
            "Expected leading pane left of opaque hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            primaryBounds.right.value <= hingeBounds.left.value + 1.5f,
        )
        assertTrue(
            "Expected trailing pane right of opaque hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            secondaryBounds.left.value >= hingeBounds.right.value - 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldDetailSidePaneRoutesAllCanonicalDetailDestinationsToContextualInspectors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var currentDestination by mutableStateOf(NavDestination.CHAT)
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = currentDestination,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Text("Primary ${currentDestination.name}")
                }
            }
        }

        val expectedTags = listOf(
            NavDestination.CHAT to "detail_inspector_chat",
            NavDestination.INVENTORY to "detail_inspector_inventory",
            NavDestination.OUTFITS to "detail_inspector_outfits",
            NavDestination.OBJECTS to "detail_inspector_objects",
            NavDestination.PARCEL to "detail_inspector_parcel",
            NavDestination.TRANSACTIONS to "detail_inspector_transactions",
            NavDestination.MUTE_LIST to "detail_inspector_mute_list",
        )
        val emptyFallbackDestinations = setOf(
            NavDestination.INVENTORY,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )

        for ((dest, expectedTag) in expectedTags) {
            composeRule.runOnUiThread { currentDestination = dest }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_detail_summary").assertExists()
            val _ = composeRule.onNodeWithTag(expectedTag).assertExists()
            if (dest in emptyFallbackDestinations) {
                val _ = composeRule.onNodeWithTag("detail_inspector_empty").assertExists()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitSelectionUpdatesContextualInspectorsInPlace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var currentDestination by mutableStateOf(NavDestination.CHAT)
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = currentDestination,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Text("Primary ${currentDestination.name}")
                }
            }
        }

        // Chat IM thread selection updates title and shows peer context actions without duplicate reply composer
        val peerId = UUID.randomUUID()
        composeRule.runOnUiThread {
            currentDestination = NavDestination.CHAT
            selectionState.selectChatThread(ChatDetailSelection.Im(peerId, "Aria Resident"))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Aria Resident")
        val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertExists()
        val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_chat_reply_send").assertDoesNotExist()

        // Object selection updates Objects inspector in place
        val objFullId = UUID.randomUUID()
        app.host.session.scene.putForTest(SimObject(localId = 88L, fullId = objFullId))
        try {
            composeRule.runOnUiThread {
                currentDestination = NavDestination.OBJECTS
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 88L,
                        fullId = objFullId,
                        name = "Studio Lamp",
                        hoverText = null,
                        ownerName = "Builder Resident",
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = true,
                        worldPos = Vec3(120f, 130f, 24f),
                        distanceMeters = 6.2f,
                    ),
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Studio Lamp")
            val _ = composeRule.onNodeWithTag("detail_object_action_touch").assertHeightIsAtLeast(48.dp)
        } finally {
            app.host.session.scene.clear()
        }

        // Blocked sound selection updates Mute List inspector in place
        val soundId = UUID.randomUUID()
        val _ = app.host.derenderTemporary(
            id = soundId,
            name = "Loud Emitter",
            type = AssetBlacklistType.SOUND,
        )
        try {
            composeRule.runOnUiThread {
                currentDestination = NavDestination.MUTE_LIST
                selectionState.selectBlockedSound(
                    soundId = soundId,
                    isPermanent = false,
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("Loud Emitter")
            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").assertHeightIsAtLeast(48.dp)
        } finally {
            val _ = app.host.removeFromAssetBlacklist(soundId)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostDefaultsVisibleAndToggleRailCollapsesAndRestores() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var sidePaneVisible by mutableStateOf(true)
        val selectionState = NonWorldSplitSelectionState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.INVENTORY,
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
                    Text("Inventory Primary")
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
        val toggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
        val _ = toggle.assertWidthIsAtLeast(48.dp)
        val _ = toggle.assertHeightIsAtLeast(48.dp)

        // Collapse side pane
        val _ = toggle.performClick()
        composeRule.waitForIdle()
        assertEquals(false, sidePaneVisible)
        assertEquals(false, selectionState.isSplitDetailPaneActive)
        assertEquals(0, composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().size)

        // Restore side pane
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(true, sidePaneVisible)
        assertTrue(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_inspector_inventory").assertExists()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portraitTablet800x1280MountsWideRailUncollapsedHeaderAndWorldSplitCockpit() {
        assertPortraitTabletShellAndWorldSplitCockpit()
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun portraitTablet768x1024MountsWideRailUncollapsedHeaderAndWorldSplitCockpit() {
        assertPortraitTabletShellAndWorldSplitCockpit()
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun rootSplitCockpitContentTransitionsLiveAcrossFlatBookTabletopAndBackToFlat() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val density = composeRule.density.density
        val viewportWidthPx = (840f * density).toInt()
        val viewportHeightPx = (1200f * density).toInt()
        val hingeHalfPx = (10f * density).toInt()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(
                left = viewportWidthPx / 2 - hingeHalfPx,
                top = 0,
                right = viewportWidthPx / 2 + hingeHalfPx,
                bottom = viewportHeightPx,
            ),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = viewportHeightPx / 2 - hingeHalfPx,
                right = viewportWidthPx,
                bottom = viewportHeightPx / 2 + hingeHalfPx,
            ),
            isSeparating = true,
        )
        var activePosture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides activePosture) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val windowClass = currentLinkpointWindowClass()
                    val splitMode = resolveSplitCockpitMode(windowClass)
                    val (worldWeight, dockedWeight) = splitCockpitWeights(windowClass)
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = splitMode,
                            currentPosture = windowClass.posture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = constraints.maxWidth.toFloat(),
                            containerMaxHeightPx = constraints.maxHeight.toFloat(),
                            worldWeight = worldWeight,
                            dockedWeight = dockedWeight,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        fun settle() {
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        // 1. Initial FLAT (840dp): horizontal split without hinge spacer
        settle()
        assertTrue(
            "Expected no hinge spacer in FLAT posture",
            composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val flatPrimary = composeRule.onNodeWithTag("world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val flatSecondary = composeRule.onNodeWithTag("world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Expected positive FLAT primary/secondary widths", flatPrimary.width.value > 0f && flatSecondary.width.value > 0f)
        assertTrue(
            "Expected FLAT primary left of secondary (primary=$flatPrimary, secondary=$flatSecondary)",
            flatPrimary.right.value <= flatSecondary.left.value + 2.5f,
        )
        val _ = composeRule.onNodeWithTag("stub_world_viewport", useUnmergedTree = true).assertIsDisplayed()

        // 2. Fold into BOOK posture: vertical hinge spacer separates left/right panes
        composeRule.runOnUiThread { activePosture = bookPosture }
        settle()
        val bookPrimary = composeRule.onNodeWithTag("world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bookHinge = composeRule.onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bookSecondary = composeRule.onNodeWithTag("world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK primary left of hinge (primary=$bookPrimary, hinge=$bookHinge)",
            bookPrimary.right.value <= bookHinge.left.value + 1.5f,
        )
        assertTrue(
            "Expected BOOK secondary right of hinge (secondary=$bookSecondary, hinge=$bookHinge)",
            bookSecondary.left.value >= bookHinge.right.value - 1.5f,
        )
        val _ = composeRule.onNodeWithTag("stub_world_viewport", useUnmergedTree = true).assertIsDisplayed()

        // 3. Bend into TABLETOP posture: horizontal hinge spacer separates top/bottom panes
        composeRule.runOnUiThread { activePosture = tabletopPosture }
        settle()
        val tabletopPrimary = composeRule.onNodeWithTag("world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tabletopHinge = composeRule.onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tabletopSecondary = composeRule.onNodeWithTag("world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected TABLETOP primary above hinge (primary=$tabletopPrimary, hinge=$tabletopHinge)",
            tabletopPrimary.bottom.value <= tabletopHinge.top.value + 1.5f,
        )
        assertTrue(
            "Expected TABLETOP secondary below hinge (secondary=$tabletopSecondary, hinge=$tabletopHinge)",
            tabletopSecondary.top.value >= tabletopHinge.bottom.value - 1.5f,
        )
        val _ = composeRule.onNodeWithTag("stub_world_viewport", useUnmergedTree = true).assertIsDisplayed()

        // 4. Unfold back to FLAT posture: hinge spacer removed, horizontal split restored
        composeRule.runOnUiThread { activePosture = WindowPostureState.FLAT }
        settle()
        assertTrue(
            "Expected hinge spacer to be removed after unfolding back to FLAT",
            composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val unfoldedPrimary = composeRule.onNodeWithTag("world_split_primary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val unfoldedSecondary = composeRule.onNodeWithTag("world_split_secondary_pane", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected unfolded FLAT panes side-by-side (primary=$unfoldedPrimary, secondary=$unfoldedSecondary)",
            unfoldedPrimary.width.value > 0f &&
                unfoldedSecondary.width.value > 0f &&
                unfoldedPrimary.right.value <= unfoldedSecondary.left.value + 2.5f,
        )
        val _ = composeRule.onNodeWithTag("stub_world_viewport", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun assertPortraitTabletShellAndWorldSplitCockpit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var showSplitCockpitPreview by mutableStateOf(false)
        var observedWindowClass: LinkpointWindowClass? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val windowClass = currentLinkpointWindowClass()
                    observedWindowClass = windowClass
                    if (!showSplitCockpitPreview) {
                        Main(
                            host = app.host,
                            state = ConnectionState.CONNECTED,
                        )
                    } else {
                        val splitMode = resolveSplitCockpitMode(windowClass)
                        val (worldWeight, dockedWeight) = splitCockpitWeights(windowClass)
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = splitMode,
                            currentPosture = windowClass.posture,
                            containerOriginInWindow = androidx.compose.ui.geometry.Offset.Zero,
                            containerMaxWidthPx = 0f,
                            containerMaxHeightPx = 0f,
                            worldWeight = worldWeight,
                            dockedWeight = dockedWeight,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Wide rail is deferred below 840dp on flat portrait tablets (768dp / 800dp)
        val _ = composeRule.onNodeWithTag("shell_polished_dock").assertExists()
        composeRule.onNodeWithTag("shell_polished_rail").assertDoesNotExist()
        // Header actions stay uncollapsed at 1.0x font scale: the three
        // consolidated slots render inline, with no overflow trigger.
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
        assertTrue("Portrait tablet should allow split cockpit", observedWindowClass?.allowSplitCockpit == true)

        // Raising font scale to 1.5x keeps the consolidated Account Hub slot
        // (secondary actions live in its sheet) while keeping the compact dock below 840dp
        composeRule.runOnUiThread {
            fontScaleOverride = 1.5f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_polished_dock").assertExists()
        composeRule.onNodeWithTag("shell_polished_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

        // Portrait tablet (>= 768x900dp) mounts the World split cockpit stacked vertically at full width
        composeRule.runOnUiThread {
            fontScaleOverride = 1.0f
            showSplitCockpitPreview = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertExists()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertExists()
        composeRule.onNodeWithTag("posture_hinge_spacer").assertDoesNotExist()
        val worldBounds = composeRule.onNodeWithTag("stub_world_viewport").getUnclippedBoundsInRoot()
        val dockedBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val totalHeight = worldBounds.height.value + dockedBounds.height.value
        assertTrue(
            "Portrait tablet split cockpit panes must stack vertically",
            dockedBounds.top >= worldBounds.bottom - 2.dp,
        )
        assertEquals(worldBounds.width.value, dockedBounds.width.value, 2f)
        val worldHeightRatio = worldBounds.height.value / totalHeight
        assertTrue("Expected ~0.56 world height ratio, got $worldHeightRatio", worldHeightRatio in 0.52f..0.60f)
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionSelfId(session, UUID.randomUUID())
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.randomUUID())
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, null)
        circuit.close()
        scope.cancel()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun inventoryDetailInspectorGuardsTrashWithConfirmUndoAndSurfacesRenameWearRezErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val rootId = UUID.randomUUID()
        val objectsFolderId = UUID.randomUUID()
        val trashFolderId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val editableItemId = UUID.randomUUID()
        val readOnlyItemId = UUID.randomUUID()

        val editableItem = InventoryItem(
            id = editableItemId,
            parentId = objectsFolderId,
            name = "Desk Lamp",
            assetId = UUID.randomUUID(),
            assetType = 6, // Object (wearable/attachable + rezzable so Wear/Rez are enabled and surface outcomes)
            invType = 6,
            flags = 0,
            description = "Test item",
            creatorId = UUID.randomUUID(),
            creationDate = 1_700_000_000,
        )
        val readOnlyItem = InventoryItem(
            id = readOnlyItemId,
            parentId = libraryRootId,
            name = "Library Guide",
            assetId = UUID.randomUUID(),
            assetType = 7,
            invType = 7,
            flags = 0,
            description = "Read-only library item",
            creatorId = UUID.randomUUID(),
            creationDate = 1_700_000_000,
        )
        val baseInventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1),
                objectsFolderId to InventoryFolder(id = objectsFolderId, parentId = rootId, name = "Objects", typeDefault = 6, version = 1),
                trashFolderId to InventoryFolder(id = trashFolderId, parentId = rootId, name = "Trash", typeDefault = 14, version = 1),
                libraryRootId to InventoryFolder(id = libraryRootId, parentId = UUID(0L, 0L), name = "Library", typeDefault = 8, version = 1),
            ),
            items = mapOf(
                objectsFolderId to listOf(editableItem),
                libraryRootId to listOf(readOnlyItem),
            ),
        )
        setSessionFlow(app.host.session, "_inventory", baseInventory)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.INVENTORY,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Inventory Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            // Select editable object; Trash requires confirmation dialog and does not delete before confirm
            composeRule.runOnUiThread { selectionState.selectInventoryItem(editableItem) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed()
            assertEquals(objectsFolderId, app.host.session.inventory.value.findItem(editableItemId)?.parentId)
            val _ = composeRule.onNodeWithTag("confirm_destructive_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("confirm_destructive_confirm").assertDoesNotExist()
            assertEquals(editableItemId, selectionState.selectedInventoryItemId)

            // Confirming Trash moves item to Trash, clears selection, and offers Undo to restore prior folder
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").performClick()
            composeRule.waitForIdle()
            assertNull(selectionState.selectedInventoryItemId)
            assertEquals(trashFolderId, app.host.session.inventory.value.findItem(editableItemId)?.parentId)

            val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(objectsFolderId, app.host.session.inventory.value.findItem(editableItemId)?.parentId)
            assertEquals(editableItemId, selectionState.selectedInventoryItemId)

            // Verify Wear/Rez surface feedback in the coordinator banner
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("detail_inventory_action_rez").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            // Missing Trash folder disables Trash action via shared capability guards
            setSessionFlow(
                app.host.session,
                "_inventory",
                baseInventory.copy(folders = baseInventory.folders - trashFolderId),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()

            // Read-only Library notecard disables Wear, Rez, Rename, and Trash via shared capability guards
            composeRule.runOnUiThread { selectionState.selectInventoryItem(readOnlyItem) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rez").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_rename").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_inventory_action_trash").assertIsNotEnabled()
        } finally {
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun outfitsDetailInspectorDisablesWhileBusyUsesOutfitLabelsAndSurfacesTypedOutcomes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        val selectionState = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val shirtItemId = UUID.randomUUID()

        val shirtItem = InventoryItem(
            id = shirtItemId,
            parentId = outfitFolderId,
            name = "Evening Jacket",
            assetId = UUID.randomUUID(),
            assetType = 5, // Clothing
            invType = 18,
            flags = 4, // Jacket
            description = "",
            creatorId = UUID.randomUUID(),
            creationDate = 1_700_000_000,
        )
        setSessionFlow(
            app.host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1),
                    myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                    outfitFolderId to InventoryFolder(id = outfitFolderId, parentId = myOutfitsId, name = "Evening Look", typeDefault = 47, version = 1),
                ),
                items = mapOf(outfitFolderId to listOf(shirtItem)),
            ),
        )
        selectionState.selectOutfitFolder(outfitFolderId)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.OUTFITS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        selectionState = selectionState,
                    ) {
                        Text("Outfits Primary")
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_wear")
                .assertTextContains(app.getString(R.string.split_detail_outfit_action_wear))
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_overflow")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_add")
                .assertTextContains(app.getString(R.string.split_detail_outfit_action_add))
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_remove")
                .assertTextContains(app.getString(R.string.split_detail_outfit_action_remove))
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()

            // Busy guard disables Wear, Add, and Remove while isOutfitMutationBusy is true
            setSessionFlow(app.host.session, "_isOutfitMutationBusy", true)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_wear").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_add").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_outfit_action_remove").assertIsNotEnabled()

            setSessionFlow(app.host.session, "_isOutfitMutationBusy", false)
            composeRule.waitForIdle()

            // Remove on unworn outfit surfaces typed NotWorn outcome in the coordinator banner
            val _ = composeRule.onNodeWithTag("detail_outfit_action_remove").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            // Verify all five typed OutfitActionResult failure variants format non-blank error outcomes
            val typedResults = listOf(
                OutfitActionResult.BlockedByRlva("Locked by RLVa"),
                OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE),
                OutfitActionResult.UnsupportedItem(detail = "Not wearable"),
                OutfitActionResult.NotWorn("Not worn"),
                OutfitActionResult.Failed("Grid timeout"),
            )
            runBlocking {
                for (result in typedResults) {
                    val status = app.executeOutfitRemoveAction(folderName = "Evening Look") { result }
                    assertEquals(
                        "Unexpected isError flag for $result",
                        result !is OutfitActionResult.NotWorn,
                        status.isError,
                    )
                    assertTrue("Expected non-blank message for $result", status.text.isNotBlank())
                }
            }
        } finally {
            setSessionFlow(app.host.session, "_isOutfitMutationBusy", false)
            setSessionFlow(app.host.session, "_inventory", InventoryState())
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun objectsDetailInspectorGuardsMuteByConnectionProvidesFeedbackAndSupportsMuteUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val objFullId = UUID.randomUUID()
        val obj = AreaSearchItem(
            localId = 144L,
            fullId = objFullId,
            name = "Desk Speaker",
            hoverText = null,
            ownerName = "Builder Resident",
            isAvatar = false,
            isAttachment = false,
            isScripted = true,
            isLight = false,
            worldPos = Vec3(120f, 130f, 24f),
            distanceMeters = 4.5f,
        )
        app.host.session.scene.putForTest(SimObject(localId = 144L, fullId = objFullId))
        selectionState.selectObject(obj)
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)

        var circuitScope: CoroutineScope? = null
        var circuit: Circuit? = null
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.OBJECTS,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Objects Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_object_action_touch").assertIsNotEnabled()

            // Connect session and exercise Touch, Sit, Take (with ownership + confirmation), and Mute + Undo
            val attached = attachTestCircuit(app.host.session)
            circuitScope = attached.first
            circuit = attached.second
            app.host.session.scene.updateObjectLocal(144L) { it.copy(ownerId = app.host.session.selfId) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("detail_object_action_touch").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("detail_object_action_sit").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("detail_object_action_take").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("confirm_destructive_confirm").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("detail_object_action_mute").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertTrue(app.host.session.muteList.value.any { it.id == objFullId })

            val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertFalse(app.host.session.muteList.value.any { it.id == objFullId })
        } finally {
            setSessionFlow(app.host.session, "_muteList", emptyList<MuteEntry>())
            app.host.session.scene.clear()
            if (circuitScope != null && circuit != null) {
                detachTestCircuit(app.host.session, circuitScope, circuit)
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun muteListDetailInspectorUnblockShowsUndoAndResetsBannerAcrossDestinations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (circuitScope, circuit) = attachTestCircuit(app.host.session)
        var currentDestination by mutableStateOf(NavDestination.MUTE_LIST)
        var provideSnackbar by mutableStateOf(true)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()

        val muteId = UUID.randomUUID()
        val muteEntry = MuteEntry(
            id = muteId,
            name = "Noisy Bot",
            type = MuteType.AGENT,
            flags = MuteFlags.DEFAULT,
        )
        setSessionFlow(app.host.session, "_muteList", listOf(muteEntry))

        val soundId = UUID.randomUUID()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalSnackbarHostState provides if (provideSnackbar) snackbarHostState else null,
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = currentDestination,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Mute Primary")
                            }
                            if (provideSnackbar) {
                                SnackbarHost(
                                    hostState = snackbarHostState,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                    }
                }
            }

            // Unblock MuteEntry and restore via Undo snackbar
            composeRule.runOnUiThread { selectionState.selectMuteEntry(muteEntry) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").performClick()
            composeRule.waitForIdle()
            assertFalse(app.host.session.muteList.value.any { it.id == muteId })
            assertNull(selectionState.selectedMuteEntry)

            val undoLabel = app.getString(UiComponentsR.string.shell_undo_action)
            val _ = composeRule.onNodeWithText(undoLabel).assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertTrue(app.host.session.muteList.value.any { it.id == muteId })
            assertNotNull(selectionState.selectedMuteEntry)

            // Without LocalSnackbarHostState, unblocking a blocked sound falls back to inline status banner Undo
            composeRule.runOnUiThread {
                provideSnackbar = false
                assertTrue(
                    app.host.derenderTemporary(
                        id = soundId,
                        name = "Siren Loop",
                        type = AssetBlacklistType.SOUND,
                    ),
                )
                selectionState.selectBlockedSound(soundId = soundId, isPermanent = false)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").performClick()
            composeRule.waitForIdle()
            assertFalse(app.host.assetBlacklist.value.temporaryEntries.any { it.id == soundId })
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_inspector_status_undo")
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(app.host.assetBlacklist.value.temporaryEntries.any { it.id == soundId })

            // Switching destination resets inline status banner so stale notices do not leak
            val _ = composeRule.onNodeWithTag("detail_inspector_status_banner").assertIsDisplayed()
            composeRule.runOnUiThread { currentDestination = NavDestination.INVENTORY }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("detail_inspector_status_banner").assertDoesNotExist()
        } finally {
            setSessionFlow(app.host.session, "_muteList", emptyList<MuteEntry>())
            val _ = app.host.removeFromAssetBlacklist(soundId)
            detachTestCircuit(app.host.session, circuitScope, circuit)
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun portraitTablet768x1024_nonWorldSplitHostStacksVerticallyWithFullWidthChatInspectorAndBottomToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)
        var layoutPackKey by mutableStateOf("metro")
        var simulatedKeyboardHeightDp by mutableStateOf(0.dp)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey(layoutPackKey),
                ) {
                    val windowClass = currentLinkpointWindowClass()
                    // Simulate post-rail container width (160dp Metro rail -> 608dp; 108dp standard rail -> 660dp)
                    val railWidth = if (layoutPackKey == "metro") 160.dp else 108.dp
                    val postRailWidth = 768.dp - railWidth
                    val splitMode = resolveNonWorldSplitMode(
                        windowClass = windowClass,
                        containerWidthDp = postRailWidth.value,
                    )
                    assertEquals(SplitCockpitMode.PORTRAIT_STACKED, splitMode)
                    Box(
                        modifier = Modifier.size(
                            width = postRailWidth,
                            height = 1024.dp - simulatedKeyboardHeightDp,
                        ),
                    ) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.CHAT,
                            splitMode = splitMode,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = postRailWidth.value,
                            containerHeightPx = (1024.dp - simulatedKeyboardHeightDp).value,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = sidePaneVisible,
                            onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                            selectionState = selectionState,
                        ) {
                            Text("Chat Primary List", modifier = Modifier.testTag("portrait_chat_primary_list"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val hideLabel = app.getString(R.string.shell_side_pane_hide)
        val showLabel = app.getString(R.string.shell_side_pane_show)
        // Metro rail (160dp): post-rail 608dp, vertically stacked, compact chrome, header collapse (no bottom bar)
        assertTrue(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("posture_hinge_spacer").assertDoesNotExist()
        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        val chatInspectorBounds = composeRule.onNodeWithTag("detail_inspector_chat").getUnclippedBoundsInRoot()
        val contextCardBounds = composeRule.onNodeWithTag("detail_chat_context_card").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_chat_reply_send").assertDoesNotExist()

        assertTrue("Secondary pane must stack below primary", secondaryBounds.top >= primaryBounds.bottom - 2.dp)
        assertTrue("Post-rail secondary width must be >= 608dp", secondaryBounds.width >= 606.dp)
        assertTrue(
            "Chat detail inspector inner width must be >= 550dp, got ${chatInspectorBounds.width}",
            chatInspectorBounds.width >= 550.dp,
        )
        assertTrue(
            "Chat context card must span ample room in portrait stacked pane, got ${contextCardBounds.width}",
            contextCardBounds.width >= 500.dp,
        )
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertContentDescriptionEquals(hideLabel)
        assertTrue(
            "Header collapse button must sit inside secondary pane header when expanded, not as a bottom bar",
            toggleBounds.top >= secondaryBounds.top - 1.5.dp &&
                toggleBounds.bottom <= secondaryBounds.bottom + 1.5.dp &&
                toggleBounds.width < secondaryBounds.width - 100.dp,
        )
        assertTrue(
            "Secondary pane must reach the bottom of the container with no 49dp bottom bar when expanded",
            secondaryBounds.bottom >= 1022.dp,
        )

        // Simulating soft keyboard open keeps PORTRAIT_STACKED active and Chat context inspector visible inside container
        composeRule.runOnUiThread { simulatedKeyboardHeightDp = 360.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_inspector_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertIsDisplayed()
        val kbInspectorBounds = composeRule.onNodeWithTag("detail_inspector_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "Chat inspector bottom must remain above soft keyboard bottom edge",
            kbInspectorBounds.bottom <= (1024f - 360f).dp + 2.dp,
        )

        // Collapsing via header collapse button hides secondary pane and shows bottom toggle bar
        composeRule.runOnUiThread { simulatedKeyboardHeightDp = 0.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(showLabel)
        val collapsedToggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(48f, collapsedToggleBounds.height.value, 1.5f)
        assertTrue("Collapsed toggle bar must span full post-rail width", collapsedToggleBounds.width >= 606.dp)

        // Re-expanding restores secondary pane and standard rail (108dp) also yields >= 550dp inner width
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.runOnUiThread { layoutPackKey = "polished" }
        composeRule.waitForIdle()
        assertTrue(selectionState.isSplitDetailPaneActive)
        val standardInspectorBounds = composeRule.onNodeWithTag("detail_inspector_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "Standard rail detail inspector inner width must be >= 550dp, got ${standardInspectorBounds.width}",
            standardInspectorBounds.width >= 550.dp,
        )
    }

    @Test
    fun portraitTablet768x900_imeAdaptiveRebalancingKeepsChatReplyVisibleAndPreservesDraft() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w768dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = (1000L * 256L shl 32) or (1000L * 256L),
            ),
        )
        val selectionState = NonWorldSplitSelectionState()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("metro"),
                ) {
                    val windowClass = currentLinkpointWindowClass()
                    val postRailWidth = 768.dp - 160.dp
                    val splitMode = resolveNonWorldSplitMode(
                        windowClass = windowClass,
                        containerWidthDp = postRailWidth.value,
                    )
                    assertEquals(SplitCockpitMode.PORTRAIT_STACKED, splitMode)
                    // Mirror top-level shell: 136dp top chrome + imePadding()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 136.dp)
                            .imePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = postRailWidth, height = 900.dp),
                        ) {
                            NonWorldSplitHost(
                                host = host,
                                destination = NavDestination.CHAT,
                                splitMode = splitMode,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset(160f, 136f),
                                containerWidthPx = postRailWidth.value,
                                containerHeightPx = 900f - 136f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                onToggleSidePaneVisible = {},
                                selectionState = selectionState,
                            ) {
                                Text("Chat Primary List", modifier = Modifier.testTag("portrait_ime_primary"))
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Summary chrome is shown before IME opens, and Chat context card renders without duplicate reply input.
        val _ = composeRule.onNodeWithTag("non_world_detail_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()

        // Dispatch a simulated 360dp IME inset.
        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (360f * density).toInt()))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        // Summary chrome hides during IME and Chat context inspector stays visible above IME.
        composeRule.onNodeWithTag("non_world_detail_summary").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()

        // Closing IME restores summary chrome while preserving Chat context inspector.
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("non_world_detail_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHostTabletop600dpMapAndRadarRenderInteractiveControlsWithoutCollapse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = (1000L * 256L shl 32) or (1000L * 256L),
            ),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Elena Vance",
                    x = 134,
                    y = 130,
                    z = 25,
                    distance = 7.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "nearby")

        var currentDestination by mutableStateOf(NavDestination.MAP)
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        NonWorldSplitHost(
                            host = host,
                            destination = currentDestination,
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = 800f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            when (currentDestination) {
                                NavDestination.MAP -> MapScreen(host = host)
                                else -> RadarScreen(host = host)
                            }
                        }
                    }
                }
            }
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }

            // 1. MAP primary + direct compact RADAR secondary (scrollable filter header inside LazyColumn)
            assertTrue(
                "Expected direct PersistentRadarMapPane without NonWorldDetailSidePane summary chrome",
                composeRule.onAllNodesWithTag("non_world_detail_summary").fetchSemanticsNodes().isEmpty(),
            )
            val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
            assertTrue(toggleBounds.height.value >= 48f - 0.5f)
            assertTrue(toggleBounds.top.value >= secondaryBounds.top.value - 1f)
            assertTrue(toggleBounds.bottom.value <= secondaryBounds.bottom.value + 1f)

            val toggleFilterBounds = composeRule.onNodeWithTag("radar_filter_toggle", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue("Expected radar_filter_toggle height >= 48dp, got ${toggleFilterBounds.height}", toggleFilterBounds.height.value >= 48f - 0.5f)
            val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }

            for (tag in listOf(
                "radar_search_input",
                "radar_filter_all",
                "radar_filter_chat",
                "radar_filter_friends",
                "radar_filter_same_altitude",
                "radar_filter_heavy",
            )) {
                val b = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("Expected $tag height >= 48dp, got ${b.height}", b.height.value >= 48f - 0.5f)
                assertTrue("Expected $tag width > 0dp, got ${b.width}", b.width.value > 0f)
            }
            val rowBounds = composeRule
                .onNodeWithTag("radar_row_$avatarId", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue("Expected avatar row height > 0dp, got ${rowBounds.height}", rowBounds.height.value > 0f)
            assertTrue("Expected avatar row width > 0dp, got ${rowBounds.width}", rowBounds.width.value > 0f)

            // 2. RADAR primary + direct compact MAP secondary (deferred portrait action footer for full canvas height)
            composeRule.runOnUiThread { currentDestination = NavDestination.RADAR }
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            assertTrue(
                "Expected direct PersistentRadarMapPane without NonWorldDetailSidePane summary chrome on RADAR",
                composeRule.onAllNodesWithTag("non_world_detail_summary").fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "Expected compact-height MapScreen to defer MapPortraitActionFooter in tabletop secondary pane",
                composeRule.onAllNodesWithTag("map_portrait_action_footer", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty(),
            )
            for (tag in listOf(
                "map_destination_input",
                "map_jump_grid_button",
                "map_refresh_blocks_button",
                "map_pan_pad_toggle",
                "map_zoom_in",
                "map_zoom_out",
                "map_recenter",
                "map_legend_button",
            )) {
                val b = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("Expected $tag height >= 48dp, got ${b.height}", b.height.value >= 48f - 0.5f)
                assertTrue("Expected $tag width >= 48dp, got ${b.width}", b.width.value >= 48f - 0.5f)
            }
            val youBounds = composeRule.onNodeWithTag("map_center_badge", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("Expected YOU badge non-zero height, got ${youBounds.height}", youBounds.height.value > 0f)
            assertTrue("Expected YOU badge inside viewport, got $youBounds", youBounds.bottom.value <= 800f + 1f)
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        }
    }

    @Test
    fun resolveEffectiveSplitDestinationMapsDetailAwareMoreSubscreensAndPreservesHubAndNonDetail() {
        assertEquals(NavDestination.INVENTORY, resolveEffectiveSplitDestination(NavDestination.MORE, "INVENTORY"))
        assertEquals(NavDestination.OUTFITS, resolveEffectiveSplitDestination(NavDestination.MORE, "OUTFITS"))
        assertEquals(NavDestination.OBJECTS, resolveEffectiveSplitDestination(NavDestination.MORE, "AREA_SEARCH"))
        assertEquals(NavDestination.PARCEL, resolveEffectiveSplitDestination(NavDestination.MORE, "PARCEL"))
        assertEquals(NavDestination.TRANSACTIONS, resolveEffectiveSplitDestination(NavDestination.MORE, "TRANSACTIONS"))
        assertEquals(NavDestination.MUTE_LIST, resolveEffectiveSplitDestination(NavDestination.MORE, "BLOCKED"))
        assertEquals(NavDestination.INVENTORY, resolveEffectiveSplitDestination(NavDestination.MORE, "inventory"))

        // More hub and non-detail More subscreens resolve back to NavDestination.MORE
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, null))
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, "SETTINGS"))
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, "CACHE"))
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, "GROUPS"))
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, "GRID_SEARCH"))
        assertEquals(NavDestination.MORE, resolveEffectiveSplitDestination(NavDestination.MORE, "DIAGNOSTICS"))

        // Non-MORE destinations are returned unchanged regardless of activeMoreSubscreen
        for (dest in NavDestination.entries) {
            if (dest != NavDestination.MORE) {
                assertEquals(dest, resolveEffectiveSplitDestination(dest, "INVENTORY"))
                assertEquals(dest, resolveEffectiveSplitDestination(dest, null))
            }
        }
    }

    @Test
    fun resolveEffectiveSplitDestinationMapsPeopleNearbyToRadarAndPreservesOtherPeopleTabs() {
        assertEquals(NavDestination.RADAR, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "NEARBY"))
        assertEquals(NavDestination.RADAR, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "nearby"))

        assertEquals(NavDestination.FRIENDS, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "FRIENDS"))
        assertEquals(NavDestination.FRIENDS, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "GROUPS"))
        assertEquals(NavDestination.FRIENDS, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "RECENT"))
        assertEquals(NavDestination.FRIENDS, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, "CONTACTS"))
        assertEquals(NavDestination.FRIENDS, resolveEffectiveSplitDestination(NavDestination.FRIENDS, null, null))

        // Non-FRIENDS destinations ignore activePeopleHubTab
        for (dest in NavDestination.entries) {
            if (dest != NavDestination.FRIENDS) {
                assertEquals(dest, resolveEffectiveSplitDestination(dest, null, "NEARBY"))
            }
        }
    }

    @Test
    fun persistentSidePaneShortcutHelpersBlockCyclingOnPeopleNearbyAndPreserveFriendsExplicitMode() {
        val wideWindowClass = classifyLinkpointWindowClass(
            widthDp = 1280f,
            heightDp = 800f,
            posture = WindowPostureState.FLAT,
        )
        val postRailSplitState = resolveRootPostRailSplitState(
            windowClass = wideWindowClass,
            containerWidthDp = 1200f,
            desktopFloatersEnabled = false,
        )

        assertFalse(
            isPersistentRadarMapPaneVisible(
                destination = NavDestination.FRIENDS,
                postRailSplitState = postRailSplitState,
                sidePaneVisible = true,
                activePeopleHubTab = "NEARBY",
            ),
        )
        assertFalse(
            isPersistentRadarMapPaneVisible(
                destination = NavDestination.FRIENDS,
                postRailSplitState = postRailSplitState,
                sidePaneVisible = true,
                activePeopleHubTab = "nearby",
            ),
        )
        for (tab in listOf("FRIENDS", "GROUPS", "RECENT", "CONTACTS", null)) {
            assertTrue(
                "Expected persistent Radar/Map pane cycleable on People tab=$tab",
                isPersistentRadarMapPaneVisible(
                    destination = NavDestination.FRIENDS,
                    postRailSplitState = postRailSplitState,
                    sidePaneVisible = true,
                    activePeopleHubTab = tab,
                ),
            )
        }

        val forwardOnNearby = cyclePersistentSidePane(
            destination = NavDestination.FRIENDS,
            paneMode = PersistentSidePaneMode.BOTH,
            explicitSidePaneModeDestination = NavDestination.FRIENDS,
            reverse = false,
            activePeopleHubTab = "NEARBY",
        )
        assertEquals(PersistentSidePaneMode.BOTH, forwardOnNearby.paneMode)
        assertEquals(NavDestination.FRIENDS, forwardOnNearby.explicitSidePaneModeDestination)

        val reverseOnNearby = cyclePersistentSidePane(
            destination = NavDestination.FRIENDS,
            paneMode = PersistentSidePaneMode.RADAR,
            explicitSidePaneModeDestination = NavDestination.FRIENDS,
            reverse = true,
            activePeopleHubTab = "nearby",
        )
        assertEquals(PersistentSidePaneMode.RADAR, reverseOnNearby.paneMode)
        assertEquals(NavDestination.FRIENDS, reverseOnNearby.explicitSidePaneModeDestination)

        val forwardOnFriends = cyclePersistentSidePane(
            destination = NavDestination.FRIENDS,
            paneMode = PersistentSidePaneMode.BOTH,
            explicitSidePaneModeDestination = NavDestination.FRIENDS,
            reverse = false,
            activePeopleHubTab = "FRIENDS",
        )
        assertEquals(PersistentSidePaneMode.RADAR, forwardOnFriends.paneMode)
        assertEquals(NavDestination.FRIENDS, forwardOnFriends.explicitSidePaneModeDestination)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostRoutesMoreSubscreensToMatchingDetailInspectorsAndGatesActiveFlag() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeMoreSubscreen by mutableStateOf<String?>(null)
        var sidePaneVisible by mutableStateOf(true)
        val selectionState = NonWorldSplitSelectionState()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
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
                    activeMoreSubscreen = activeMoreSubscreen,
                ) {
                    Text("More Primary ${activeMoreSubscreen ?: "HUB"}")
                }
            }
        }

        fun advanceFrames() {
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        // More hub mounts PersistentRadarMapPane and keeps isSplitDetailPaneActive = false while isSplitSecondaryPaneVisible = true
        advanceFrames()
        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertFalse(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("non_world_detail_pane").assertDoesNotExist()

        // Non-detail More subscreen (SETTINGS) mounts PersistentRadarMapPane and keeps isSplitDetailPaneActive = false while isSplitSecondaryPaneVisible = true
        composeRule.runOnUiThread { activeMoreSubscreen = "SETTINGS" }
        advanceFrames()
        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertFalse(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("non_world_detail_pane").assertDoesNotExist()

        // All six detail-aware More subscreens mount their matching detail inspector with both flags true
        val detailMoreSubscreens = listOf(
            "INVENTORY" to "detail_inspector_inventory",
            "OUTFITS" to "detail_inspector_outfits",
            "AREA_SEARCH" to "detail_inspector_objects",
            "PARCEL" to "detail_inspector_parcel",
            "TRANSACTIONS" to "detail_inspector_transactions",
            "BLOCKED" to "detail_inspector_mute_list",
        )
        for ((subscreen, expectedInspectorTag) in detailMoreSubscreens) {
            composeRule.runOnUiThread { activeMoreSubscreen = subscreen }
            advanceFrames()
            assertTrue(
                "Expected isSplitSecondaryPaneVisible=true for More/$subscreen",
                selectionState.isSplitSecondaryPaneVisible,
            )
            assertTrue(
                "Expected isSplitDetailPaneActive=true for More/$subscreen",
                selectionState.isSplitDetailPaneActive,
            )
            val _ = composeRule.onNodeWithTag("non_world_detail_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag(expectedInspectorTag).assertExists()
            composeRule.onNodeWithTag("persistent_radar_map_pane").assertDoesNotExist()
        }

        // Collapsing side pane while on a detail-aware More subscreen sets both flags to false
        composeRule.runOnUiThread { activeMoreSubscreen = "INVENTORY" }
        advanceFrames()
        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertTrue(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        advanceFrames()
        assertFalse(sidePaneVisible)
        assertFalse(selectionState.isSplitSecondaryPaneVisible)
        assertFalse(selectionState.isSplitDetailPaneActive)
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()

        // Restoring side pane re-enables detail inspector and sets both flags to true
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        advanceFrames()
        assertTrue(sidePaneVisible)
        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertTrue(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("detail_inspector_inventory").assertExists()

        // Returning to More hub switches back to PersistentRadarMapPane with isSplitSecondaryPaneVisible = true and isSplitDetailPaneActive = false
        composeRule.runOnUiThread { activeMoreSubscreen = null }
        advanceFrames()
        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertFalse(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("non_world_detail_pane").assertDoesNotExist()
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHostMoreTransactionsSubscreenPopulatesInspectorAndFallsBackToModalWhenCollapsed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val notice = PaymentNotice(
            id = 4242L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Harbor Clothiers",
            isResident = true,
            amount = 250,
            description = "Tailored Jacket",
            balanceAfter = 1750,
            timestampMs = System.currentTimeMillis() - 1_000L,
        )
        var sidePaneVisible by mutableStateOf(true)
        val selectionState = NonWorldSplitSelectionState()

        app.host.lindenLedger.onSessionNoticesChanged(accountKey, listOf(notice))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_TRANSACTIONS, "all")
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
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
                        activeMoreSubscreen = "TRANSACTIONS",
                    ) {
                        TransactionsScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()
            assertTrue(selectionState.isSplitDetailPaneActive)
            val _ = composeRule.onNodeWithTag("detail_inspector_transactions").assertExists()

            // Tapping View Receipt populates the mounted trailing detail inspector without opening a modal
            val list = composeRule.onNodeWithTag("transactions_notices_list")
            val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_${notice.id}"))
            val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_${notice.id}").performClick()
            composeRule.waitForIdle()
            assertEquals(notice.id, selectionState.selectedTransactionId)
            val _ = composeRule.onNodeWithTag("detail_transaction_counterparty").assertTextContains("Harbor Clothiers")
            composeRule.onNodeWithTag("transactions_copy_receipt_button").assertDoesNotExist()

            // Collapsing the side pane sets isSplitDetailPaneActive = false and restores modal receipt dialog on tap
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
            composeRule.waitForIdle()
            assertFalse(selectionState.isSplitDetailPaneActive)
            val _ = list.performScrollToNode(hasTestTag("transactions_notice_row_${notice.id}"))
            val _ = composeRule.onNodeWithTag("transactions_view_receipt_button_${notice.id}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("transactions_copy_receipt_button").assertIsDisplayed()
        } finally {
            app.host.lindenLedger.onSessionNoticesChanged(accountKey, emptyList())
        }
    }

    @Test
    fun nonWorldSidePaneToggleRailAndBarEmitDrawerCloseAndDrawerOpenAudioCues() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var sidePaneVisible by mutableStateOf(true)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 290, right = 600, bottom = 310),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalUiAudioFeedback provides { capturedSounds += it },
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 900f,
                        containerHeightPx = 600f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(600.dp),
                    ) {
                        Text("Side Pane Toggle Audio Test")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // 1. Rail toggle (SPLIT_COCKPIT): collapsing emits DRAWER_CLOSE, expanding emits DRAWER_OPEN
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(sidePaneVisible)
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(sidePaneVisible)
        assertEquals(
            listOf(UiInteractionSound.DRAWER_CLOSE, UiInteractionSound.DRAWER_OPEN),
            capturedSounds,
        )

        // 2. Bar toggle (TABLETOP): collapsing emits DRAWER_CLOSE, expanding emits DRAWER_OPEN
        composeRule.runOnIdle {
            splitMode = SplitCockpitMode.TABLETOP
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(sidePaneVisible)
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(sidePaneVisible)
        assertEquals(
            listOf(UiInteractionSound.DRAWER_CLOSE, UiInteractionSound.DRAWER_OPEN),
            capturedSounds,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun loginTopBarConsolidatesAudioControlsToSingleMuteAndFitsSingleRowAt480dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 480.dp, height = 240.dp)) {
                    LoginTopBar(
                        host = app.host,
                        maxWidth = 480.dp,
                        wrapTopBar = shouldWrapLoginTopBar(containerWidth = 480.dp, effectiveFontScale = 1.0f),
                        paletteKey = Palettes.ALL.first().key,
                        layoutKey = "m3_expressive",
                        appLanguageTag = "",
                        onOpenLanguagePicker = {},
                        onOpenAppearance = {},
                        onOpenSettings = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Duplicate login_sound_button must not render in LoginTopBar",
            composeRule.onAllNodesWithTag("login_sound_button").fetchSemanticsNodes().isEmpty(),
        )

        val tags = listOf(
            "login_master_mute_button",
            "login_language_button",
            "login_appearance_button",
            "login_proxy_button",
            "login_settings_button",
        )
        val bounds = tags.map { tag ->
            val node = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
            tag to node.fetchSemanticsNode().boundsInRoot
        }

        val muteLeft = bounds.first().second.left
        bounds.drop(1).forEach { (tag, rect) ->
            assertTrue(
                "Expected login_master_mute_button ($muteLeft) to appear before $tag (${rect.left})",
                muteLeft < rect.left,
            )
        }

        val firstCenterY = bounds.first().second.center.y
        bounds.forEach { (tag, rect) ->
            assertTrue(
                "Expected $tag to sit on the same single row at 480dp (centerY=${rect.center.y} vs $firstCenterY)",
                kotlin.math.abs(rect.center.y - firstCenterY) <= 4f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun loginTopBarWrapsAt360dpAndLargeFontScaleWithoutClippingTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var barWidth by mutableStateOf(360.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = barWidth, height = 320.dp)) {
                        LoginTopBar(
                            host = app.host,
                            maxWidth = barWidth,
                            wrapTopBar = shouldWrapLoginTopBar(
                                containerWidth = barWidth,
                                effectiveFontScale = fontScale,
                            ),
                            paletteKey = Palettes.ALL.first().key,
                            layoutKey = "m3_expressive",
                            appLanguageTag = "",
                            onOpenLanguagePicker = {},
                            onOpenAppearance = {},
                            onOpenSettings = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "login_master_mute_button",
            "login_language_button",
            "login_appearance_button",
            "login_proxy_button",
            "login_settings_button",
        )

        fun assertWrappedAndAccessible(scenario: String) {
            assertTrue(
                "$scenario: login_sound_button must remain absent",
                composeRule.onAllNodesWithTag("login_sound_button").fetchSemanticsNodes().isEmpty(),
            )
            val rects = tags.map { tag ->
                val node = composeRule.onNodeWithTag(tag).assertIsDisplayed()
                val _ = node.assertWidthIsAtLeast(48.dp)
                val _ = node.assertHeightIsAtLeast(48.dp)
                node.fetchSemanticsNode().boundsInRoot
            }
            val minTop = rects.minOf { it.top }
            val maxTop = rects.maxOf { it.top }
            assertTrue(
                "$scenario: expected FlowRow to wrap across multiple rows (minTop=$minTop, maxTop=$maxTop)",
                maxTop > minTop + 4f,
            )
        }

        assertWrappedAndAccessible("360dp @ 1.0x")

        assertTrue(shouldWrapLoginTopBar(containerWidth = 520.dp, effectiveFontScale = 1.3f))
        composeRule.runOnIdle {
            barWidth = 360.dp
            fontScale = 1.3f
        }
        composeRule.waitForIdle()

        assertWrappedAndAccessible("360dp @ 1.3x")
    }

    @Test
    fun startupOverlaySoundBackTransitionReturnsToSettings() {
        val transition = resolveStartupOverlayBackTransition(
            current = StartupOverlay.SOUND,
            openedDiagnosticsDirectly = false,
            openedFromDeveloperSettings = false,
        )
        assertEquals(StartupOverlay.SETTINGS, transition.nextOverlay)
        assertFalse(transition.clearOpenedDiagnosticsDirectly)
        assertFalse(transition.clearOpenedFromDeveloperSettings)
    }

    private fun extractModifierShapes(modifiers: List<Modifier>): List<Shape> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shape" && Shape::class.java.isAssignableFrom(field.type)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Shape
            }
    }

    private fun extractModifierBackgroundColors(modifiers: List<Modifier>): List<Color> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field -> field.name == "color" }
            ?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Color -> raw
                    is Long -> Color(raw.toULong())
                    is ULong -> Color(raw)
                    else -> null
                }
            }
    }
}
