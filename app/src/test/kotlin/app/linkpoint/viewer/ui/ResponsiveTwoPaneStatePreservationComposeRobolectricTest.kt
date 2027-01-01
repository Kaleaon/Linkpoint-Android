package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.FavoriteWearablesSnapshot
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.InlineTranscriptSearchBar
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.world.ContactSheetTile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Robolectric Compose transition tests verifying that [MovableTwoPaneContainer],
 * [MovableListDetailContainer], hoisted scroll states, and all eight migrated responsive surfaces
 * preserve composition identity, scroll offset, focus, and local state across foldable/tablet
 * breakpoint transitions (compact <-> 600dp / 840dp, `compactChrome`, and `loginSplitMode`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class ResponsiveTwoPaneStatePreservationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDownSessionState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.clearRecentPeople()
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(session, "_friends", emptyList<Friend>())
        setSessionFlow(session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(session, "_region", null)
        setSessionFlow(session, "_groups", emptyList<GroupInfo>())
        setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        setSessionFlow(session, "_favoriteWearablesSnapshot", FavoriteWearablesSnapshot())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val directField = runCatching { ViewerSession::class.java.getDeclaredField(fieldName) }.getOrNull()
        val flow = if (directField != null) {
            directField.isAccessible = true
            directField.get(session) as MutableStateFlow<T>
        } else {
            val invHolderField = ViewerSession::class.java.getDeclaredField("inventoryState")
            invHolderField.isAccessible = true
            val invHolder = invHolderField.get(session)!!
            val holderField = invHolder.javaClass.getDeclaredField(fieldName)
            holderField.isAccessible = true
            holderField.get(invHolder) as MutableStateFlow<T>
        }
        flow.value = value
    }

    @Test
    fun movableTwoPaneContainer_preservesIdentityFocusAndCallbacksAcrossModeToggle() {
        var useTwoPane by mutableStateOf(true)
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()
        var primaryDisposals = 0
        var secondaryDisposals = 0
        val observedCallbackModes = mutableListOf<Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    MovableTwoPaneContainer(
                        useTwoPane = useTwoPane,
                        layoutKey = useTwoPane,
                        primaryContent = { mod ->
                            val token = remember { Any() }
                            var text by remember { mutableStateOf("") }
                            primaryTokens += token
                            DisposableEffect(Unit) { onDispose { primaryDisposals++ } }
                            TextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = mod.testTag("movable_primary_input"),
                            )
                        },
                        secondaryContent = { mod ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            secondaryTokens += token
                            DisposableEffect(Unit) { onDispose { secondaryDisposals++ } }
                            val capturedMode = useTwoPane
                            Box(
                                modifier = mod
                                    .testTag("movable_secondary_box")
                                    .clickable {
                                        clicks++
                                        observedCallbackModes += capturedMode
                                    },
                            ) {
                                Text("clicks:$clicks", modifier = Modifier.testTag("movable_secondary_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("movable_primary_input").performClick()
        composeRule.onNodeWithTag("movable_primary_input").performTextInput("Linkpoint")
        val _ = composeRule.onNodeWithTag("movable_secondary_box").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("movable_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("movable_secondary_count", useUnmergedTree = true).assertTextEquals("clicks:1")

        // Fold from two-pane Row -> stacked Column.
        composeRule.runOnUiThread { useTwoPane = false }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("movable_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("movable_primary_input").assertTextContains("Linkpoint")
        val _ = composeRule.onNodeWithTag("movable_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("movable_secondary_box").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("movable_secondary_count", useUnmergedTree = true).assertTextEquals("clicks:2")

        // Unfold back to two-pane Row.
        composeRule.runOnUiThread { useTwoPane = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("movable_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("movable_primary_input").assertTextContains("Linkpoint")
        val _ = composeRule.onNodeWithTag("movable_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("movable_secondary_count", useUnmergedTree = true).assertTextEquals("clicks:2")

        assertEquals("Primary slot must never dispose across mode transitions", 0, primaryDisposals)
        assertEquals("Secondary slot must never dispose across mode transitions", 0, secondaryDisposals)
        assertSame(primaryTokens.first(), primaryTokens.last())
        assertSame(secondaryTokens.first(), secondaryTokens.last())
        assertEquals(listOf(true, false), observedCallbackModes)
    }

    @Test
    fun movableListDetailContainer_preservesListScrollAndDetailIdentityAcrossInlineAndSheetTransition() {
        var useTwoPane by mutableStateOf(true)
        var showDetail by mutableStateOf(true)
        val primaryTokens = mutableListOf<Any>()
        val detailTokens = mutableListOf<Any>()
        var primaryDisposals = 0
        var detailDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    val listState = rememberLazyListState()
                    MovableListDetailContainer(
                        useTwoPane = useTwoPane,
                        showDetail = showDetail,
                        onDismissDetail = { showDetail = false },
                        detailSheetTitle = "Detail",
                        primaryContent = { mod ->
                            val token = remember { Any() }
                            primaryTokens += token
                            DisposableEffect(Unit) { onDispose { primaryDisposals++ } }
                            LazyColumn(
                                state = listState,
                                modifier = mod.testTag("list_detail_primary_list"),
                            ) {
                                items((0 until 40).toList(), key = { it }) { idx ->
                                    Text("Row $idx", modifier = Modifier.height(48.dp).testTag("list_row_$idx"))
                                }
                            }
                        },
                        detailContent = { mod ->
                            val token = remember { Any() }
                            var count by remember { mutableIntStateOf(0) }
                            detailTokens += token
                            DisposableEffect(Unit) { onDispose { detailDisposals++ } }
                            Box(
                                modifier = mod
                                    .testTag("list_detail_secondary_pane")
                                    .clickable { count++ },
                            ) {
                                Text("detail:$count", modifier = Modifier.testTag("list_detail_secondary_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("list_detail_primary_list").performScrollToIndex(20)
        val _ = composeRule.onNodeWithTag("list_detail_secondary_pane").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_row_20").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_count", useUnmergedTree = true).assertTextEquals("detail:1")

        // Fold to compact width: detail moves from inline side pane into ThemedBottomSheet
        // while primary list preserves its composition identity and scroll offset.
        composeRule.runOnUiThread { useTwoPane = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_row_20").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_pane").assertIsDisplayed()

        // Unfold back to wide two-pane.
        composeRule.runOnUiThread { useTwoPane = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_row_20").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_pane").assertIsDisplayed()

        assertEquals(0, primaryDisposals)
        assertSame(primaryTokens.first(), primaryTokens.last())
        assertTrue("Expected detail slot to compose across inline and sheet transitions", detailTokens.isNotEmpty())
        assertEquals("Detail slot must never dispose across inline and sheet transitions", 0, detailDisposals)
        assertSame(detailTokens.first(), detailTokens.last())
    }

    @Test
    fun movableListDetailContainer_preservesPrimaryFocusAcrossFoldAndUnfold() {
        var useTwoPane by mutableStateOf(true)
        var showDetail by mutableStateOf(true)
        val primaryTokens = mutableListOf<Any>()
        var primaryDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    MovableListDetailContainer(
                        useTwoPane = useTwoPane,
                        showDetail = showDetail,
                        onDismissDetail = { showDetail = false },
                        detailSheetTitle = "Detail",
                        primaryContent = { mod ->
                            val token = remember { Any() }
                            var query by remember { mutableStateOf("") }
                            primaryTokens += token
                            DisposableEffect(Unit) { onDispose { primaryDisposals++ } }
                            TextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = mod.testTag("list_detail_primary_input"),
                            )
                        },
                        detailContent = { mod ->
                            Box(modifier = mod.testTag("list_detail_focus_secondary_pane")) {
                                Text("Detail pane")
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("list_detail_primary_input").performClick()
        composeRule.onNodeWithTag("list_detail_primary_input").performTextInput("Filter")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_primary_input").assertIsFocused()

        // Fold to single pane (with detail dismissed so primary pane remains active in window).
        composeRule.runOnUiThread {
            showDetail = false
            useTwoPane = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("list_detail_primary_input").assertTextContains("Filter")

        // Unfold back to two-pane with detail inline.
        composeRule.runOnUiThread {
            useTwoPane = true
            showDetail = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("list_detail_primary_input").assertTextContains("Filter")

        assertEquals("Primary slot must never dispose across fold/unfold", 0, primaryDisposals)
        assertSame(primaryTokens.first(), primaryTokens.last())
    }

    @Test
    fun friendsScreen_preservesScrollOffsetAcross600And840BreakpointTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friends = (1..35).map { idx ->
            Friend(
                id = UUID(0L, idx.toLong()),
                name = "Friend %02d Resident".format(idx),
                online = true,
                rightsGiven = FriendRights.ONLINE,
                rightsHas = FriendRights.ONLINE,
            )
        }
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_friends", friends)

        var containerWidthDp by mutableStateOf(420.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        FriendsScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val targetFriend = friends[24]
        val _ = composeRule.onNodeWithTag("friends_list").performScrollToIndex(25)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_row_${targetFriend.id}").assertIsDisplayed()

        // Unfold across 600dp / 840dp breakpoint.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_row_${targetFriend.id}").assertIsDisplayed()

        // Fold back to compact phone width.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("friend_row_${targetFriend.id}").assertIsDisplayed()
    }

    @Test
    fun recentPeopleScreen_preservesScrollOffsetAcrossBreakpointTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val now = System.currentTimeMillis()
        val recentPeople = (1..35).map { idx ->
            RecentPerson(
                id = UUID(1L, idx.toLong()),
                name = "Recent %02d Resident".format(idx),
                source = RecentInteractionSource.NEARBY,
                lastSeenAtMs = now - idx * 1_000L,
            )
        }
        host.session.hydrateRecentPeople(recentPeople)

        var containerWidthDp by mutableStateOf(420.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        RecentPeopleScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_people_list").performScrollToIndex(22)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_${recentPeople[22].id}").assertIsDisplayed()

        // Unfold to expanded width.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_${recentPeople[22].id}").assertIsDisplayed()

        // Fold back to compact width.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_${recentPeople[22].id}").assertIsDisplayed()
    }

    @Test
    fun radarScreen_preservesNearbyListAcrossTwoPaneAndPortraitTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nearby = (1..15).map { idx ->
            NearbyAvatar(
                id = UUID(2L, idx.toLong()),
                name = "Nearby %02d Resident".format(idx),
                x = 128 + idx,
                y = 128,
                z = 25,
                distance = idx.toDouble(),
            )
        }
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(host.session, "_nearby", nearby)

        var containerWidthDp by mutableStateOf(900.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        RadarScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_two_pane_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_search_input").performClick()
        composeRule.onNodeWithTag("radar_search_input").performTextInput("Nearby 05")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertTextContains("Nearby 05")

        // Fold to compact portrait.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_container").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertTextContains("Nearby 05")

        // Unfold back to wide two-pane.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_two_pane_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("radar_search_input").assertTextContains("Nearby 05")
    }

    @Test
    fun mapScreen_preservesWorldMapViewAcrossTwoPaneAndCompactTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))

        var containerWidthDp by mutableStateOf(900.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_world_view").assertIsDisplayed()

        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_world_view").assertIsDisplayed()

        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_world_view").assertIsDisplayed()
    }

    @Test
    fun groupsChat_preservesTranscriptAndRosterAcrossWideAndCompactTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000901")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000902")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Foldable Builders", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 1L,
                        groupId = groupId,
                        fromId = memberId,
                        fromName = "Alice Builder",
                        text = "Hello foldable world",
                        timestampMs = 1_700_000_000_000L,
                    ),
                ),
            ),
        )

        var containerWidthDp by mutableStateOf(900.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        GroupsChat(
                            host = host,
                            groupTarget = groupId to "Foldable Builders",
                            isConnected = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Fold to compact width and back to wide without crashing or losing transcript.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("group_message_row_1").fetchSemanticsNodes().isNotEmpty())

        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("group_message_row_1").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun nonWorldDetailSidePane_preservesPersistentRadarMapPaneAcrossCompactChromeAndOrientation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L))
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))

        var compactChrome by mutableStateOf(false)
        var paneWidthDp by mutableStateOf(620.dp)
        var paneHeightDp by mutableStateOf(300.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(paneWidthDp).height(paneHeightDp)) {
                    NonWorldDetailSidePane(
                        host = host,
                        destination = NavDestination.RADAR,
                        paneMode = PersistentSidePaneMode.BOTH,
                        compactChrome = compactChrome,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()

        // Switch compactChrome=true and vertical orientation.
        composeRule.runOnUiThread {
            compactChrome = true
            paneWidthDp = 360.dp
            paneHeightDp = 500.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()

        // Switch back to compactChrome=false and horizontal orientation.
        composeRule.runOnUiThread {
            compactChrome = false
            paneWidthDp = 620.dp
            paneHeightDp = 300.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()
    }

    @Test
    fun customThemeStudioTabContent_preservesThemeNameFocusAcrossTwoColumnToggle() {
        val basePalette = Palettes.ALL.first()
        val fallbackColors = CustomThemeCodec.fallbackColorsForPalette(basePalette)
        var draftTheme by mutableStateOf(
            CustomTheme(
                name = "Ocean",
                colors = fallbackColors,
            ),
        )
        var containerWidthDp by mutableStateOf(900.dp)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = basePalette, layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp).verticalScroll(rememberScrollState())) {
                        CustomThemeStudioTabContent(
                            draftTheme = draftTheme,
                            fallbackColors = fallbackColors,
                            contrastWarnings = emptyList(),
                            errorMessage = null,
                            statusMessage = null,
                            onDismissError = {},
                            onRenameTheme = { draftTheme = draftTheme.copy(name = it) },
                            onSelectToken = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_two_column_layout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").performClick()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput(" Breeze")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertTextContains("Ocean Breeze")

        // Fold to single column: edited theme name and keyboard focus survive layout transition.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertTextContains("Ocean Breeze")

        // Unfold back to two columns: edited theme name and keyboard focus remain intact.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_two_column_layout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("theme_studio_name_input").assertTextContains("Ocean Breeze")
    }

    @Test
    fun snapshotPreviewStudioLayout_preservesPaneIdentityAcrossTwoColumnToggle() {
        var twoColumn by mutableStateOf(true)
        val headerTokens = mutableListOf<Any>()
        val previewTokens = mutableListOf<Any>()
        val controlsTokens = mutableListOf<Any>()
        var disposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    SnapshotPreviewStudioLayout(
                        adaptiveSpec = AdaptiveSheetSpec(
                            presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                            maxWidth = 840.dp,
                            twoColumn = twoColumn,
                        ),
                        headerContent = {
                            val token = remember { Any() }
                            headerTokens += token
                            DisposableEffect(Unit) { onDispose { disposals++ } }
                            Text("Header", modifier = Modifier.testTag("snap_header"))
                        },
                        previewImageContent = {
                            val token = remember { Any() }
                            previewTokens += token
                            DisposableEffect(Unit) { onDispose { disposals++ } }
                            Text("Preview", modifier = Modifier.testTag("snap_preview"))
                        },
                        controlsContent = {
                            val token = remember { Any() }
                            var count by remember { mutableIntStateOf(0) }
                            controlsTokens += token
                            DisposableEffect(Unit) { onDispose { disposals++ } }
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("snap_controls")
                                    .clickable { count++ },
                            ) {
                                Text("controls:$count", modifier = Modifier.testTag("snap_controls_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_two_column_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("snap_controls").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snap_controls_count", useUnmergedTree = true).assertTextEquals("controls:1")

        // Fold to single-column layout.
        composeRule.runOnUiThread { twoColumn = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snap_controls_count", useUnmergedTree = true).assertTextEquals("controls:1")

        // Unfold back to two-column layout.
        composeRule.runOnUiThread { twoColumn = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("snapshot_preview_two_column_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("snap_controls_count", useUnmergedTree = true).assertTextEquals("controls:1")

        assertEquals("Snapshot preview slots must not dispose across twoColumn toggles", 0, disposals)
        assertSame(headerTokens.first(), headerTokens.last())
        assertSame(previewTokens.first(), previewTokens.last())
        assertSame(controlsTokens.first(), controlsTokens.last())
    }

    @Test
    fun movableTwoPaneLayout_hoistedPaneParametersPreventDisposalsAndPreserveFocus() {
        var useTwoPane by mutableStateOf(true)
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()
        var primaryDisposals = 0
        var secondaryDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    val primaryCompact = !useTwoPane
                    val secondaryCompact = !useTwoPane
                    MovableTwoPaneLayout(
                        primaryContent = { mod ->
                            val token = remember { Any() }
                            var text by remember { mutableStateOf("") }
                            primaryTokens += token
                            DisposableEffect(Unit) { onDispose { primaryDisposals++ } }
                            Column(mod) {
                                Text("compact:$primaryCompact", modifier = Modifier.testTag("hoisted_primary_mode"))
                                TextField(
                                    value = text,
                                    onValueChange = { text = it },
                                    modifier = Modifier.testTag("hoisted_primary_input"),
                                )
                            }
                        },
                        secondaryContent = { mod ->
                            val token = remember { Any() }
                            secondaryTokens += token
                            DisposableEffect(Unit) { onDispose { secondaryDisposals++ } }
                            Text("compact:$secondaryCompact", modifier = mod.testTag("hoisted_secondary_mode"))
                        },
                        layoutKey = useTwoPane,
                    ) { movablePrimary, movableSecondary ->
                        if (useTwoPane) {
                            Column(Modifier.fillMaxSize()) {
                                movablePrimary(Modifier.fillMaxWidth())
                                movableSecondary(Modifier.fillMaxWidth())
                            }
                        } else {
                            Box(Modifier.fillMaxSize()) {
                                Column(Modifier.fillMaxSize()) {
                                    movablePrimary(Modifier.fillMaxWidth())
                                    movableSecondary(Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("hoisted_primary_input").performClick()
        composeRule.onNodeWithTag("hoisted_primary_input").performTextInput("Ahern")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hoisted_primary_input").assertIsFocused()

        composeRule.runOnUiThread { useTwoPane = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hoisted_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("hoisted_primary_input").assertTextContains("Ahern")
        val _ = composeRule.onNodeWithTag("hoisted_primary_mode").assertTextEquals("compact:true")
        val _ = composeRule.onNodeWithTag("hoisted_secondary_mode").assertTextEquals("compact:true")

        composeRule.runOnUiThread { useTwoPane = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hoisted_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("hoisted_primary_input").assertTextContains("Ahern")
        val _ = composeRule.onNodeWithTag("hoisted_primary_mode").assertTextEquals("compact:false")
        val _ = composeRule.onNodeWithTag("hoisted_secondary_mode").assertTextEquals("compact:false")

        assertEquals("Primary slot must not dispose when parameters are hoisted", 0, primaryDisposals)
        assertEquals("Secondary slot must not dispose when parameters are hoisted", 0, secondaryDisposals)
        assertSame(primaryTokens.first(), primaryTokens.last())
        assertSame(secondaryTokens.first(), secondaryTokens.last())
    }

    @Test
    fun offlineCompanionHubScreen_preservesChatLogsSearchAcrossCompactHeightTransition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val account = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Foldable ChatTester",
            lastLoginMs = 500L,
        )
        val _ = host.prefs.upsertSavedAccount(account)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val scopeKey = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Foldable ChatTester")
        for (i in 0 until 12) {
            host.chatLogStore.append(
                scopeKey,
                ChatLogRecord(
                    timestampMs = 1_700_000_000_000L + i * 1_000L,
                    channelKey = ChatLogStore.CHANNEL_LOCAL,
                    channelLabel = "Local Chat",
                    senderName = "Resident",
                    message = "Foldable log message ${i.toString().padStart(2, '0')}",
                    outgoing = false,
                ),
            )
        }

        val regularLayout = classifyWindowLayout(widthDp = 412f, heightDp = 800f, posture = WindowPostureState.FLAT)
        val compactLayout = classifyWindowLayout(widthDp = 412f, heightDp = 420f, posture = WindowPostureState.FLAT)
        var layoutClass by mutableStateOf(regularLayout)

        val mainLooper = shadowOf(app.mainLooper)
        fun awaitCondition(predicate: () -> Boolean) {
            val prevAutoAdvance = composeRule.mainClock.autoAdvance
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    mainLooper.idle()
                    composeRule.mainClock.advanceTimeByFrame()
                    composeRule.waitForIdle()
                    predicate()
                }
            } finally {
                composeRule.mainClock.autoAdvance = prevAutoAdvance
            }
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        Box(Modifier.width(412.dp).height(if (layoutClass.isCompactHeight) 420.dp else 800.dp)) {
                            OfflineCompanionHubScreen(
                                host = host,
                                currentGridKey = Grid.AGNI.key,
                                currentResidentName = "Foldable ChatTester",
                                onConnectAndTeleport = { _, _ -> },
                            )
                        }
                    }
                }
            }

            awaitCondition {
                composeRule.onAllNodesWithTag("offline_hub_chat_search_input").fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("offline_hub_chat_search_input").performTextInput("message 07")
            composeRule.mainClock.advanceTimeBy(250L)
            awaitCondition {
                composeRule.onAllNodesWithText("Foldable log message 07").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithText("Foldable log message 06").fetchSemanticsNodes().isEmpty()
            }

            // Transition to compact-height tabletop posture (unified hub scroll).
            composeRule.runOnUiThread { layoutClass = compactLayout }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_hub_chat_search_input").assertTextContains("message 07")
            assertTrue(
                "Filtered chat log row must remain loaded after compact-height transition",
                composeRule.onAllNodesWithText("Foldable log message 07").fetchSemanticsNodes().isNotEmpty(),
            )
            assertTrue(
                "Non-matching chat log row must stay filtered after compact-height transition",
                composeRule.onAllNodesWithText("Foldable log message 06").fetchSemanticsNodes().isEmpty(),
            )

            // Transition back to standard height.
            composeRule.runOnUiThread { layoutClass = regularLayout }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_hub_chat_search_input").assertTextContains("message 07")
            assertTrue(
                "Filtered chat log row must remain loaded after unfolding back to standard height",
                composeRule.onAllNodesWithText("Foldable log message 07").fetchSemanticsNodes().isNotEmpty(),
            )
        } finally {
            host.chatLogStore.clear(scopeKey)
            host.savedAccounts.value = emptyList()
        }
    }

    @Test
    fun diagnosticsTelemetryBreakdownSection_preservesCardsAcrossTwoColumnToggle() {
        var containerWidthDp by mutableStateOf(900.dp)
        val nowMs = 1_700_000_000_000L
        val simTelemetry = SimTelemetry(
            physicsFps = 45.0f,
            activeScripts = 120,
            scriptsTimeMs = 2.5f,
            frameTimeMs = 22.0f,
            activeAgents = 12,
            simObjects = 3400,
            updatedAtMs = nowMs,
        )
        val region = RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        DiagnosticsTelemetryBreakdownSection(
                            simTelemetry = simTelemetry,
                            networkTelemetry = null,
                            region = region,
                            circuitRemote = "127.0.0.1:13000",
                            nowMs = nowMs,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_physics_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_network_panel").assertIsDisplayed()

        // Fold to single column.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("diagnostics_physics_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_network_panel").assertIsDisplayed()

        // Unfold back to two columns.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("diagnostics_physics_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_network_panel").assertIsDisplayed()
    }

    @Test
    fun movableListDetailContainer_preservesDetailFocusAcrossFoldAndUnfold() {
        var useTwoPane by mutableStateOf(true)
        var showDetail by mutableStateOf(true)
        val detailTokens = mutableListOf<Any>()
        var detailDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    MovableListDetailContainer(
                        useTwoPane = useTwoPane,
                        showDetail = showDetail,
                        onDismissDetail = { showDetail = false },
                        detailSheetTitle = "Detail",
                        layoutKey = useTwoPane,
                        primaryContent = { mod ->
                            Box(modifier = mod.testTag("list_detail_focus_primary_pane")) {
                                Text("Primary pane")
                            }
                        },
                        detailContent = { mod ->
                            val token = remember { Any() }
                            var note by remember { mutableStateOf("") }
                            detailTokens += token
                            DisposableEffect(Unit) { onDispose { detailDisposals++ } }
                            TextField(
                                value = note,
                                onValueChange = { note = it },
                                modifier = mod.testTag("list_detail_secondary_input"),
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").performClick()
        composeRule.onNodeWithTag("list_detail_secondary_input").performTextInput("Hello")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()

        // Fold from inline side pane -> bottom sheet while keeping detail open.
        composeRule.runOnUiThread { useTwoPane = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertTextContains("Hello")
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()

        // Unfold from bottom sheet -> inline side pane.
        composeRule.runOnUiThread { useTwoPane = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertTextContains("Hello")
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()

        assertEquals("Detail pane must not dispose across fold/unfold", 0, detailDisposals)
        assertSame(detailTokens.first(), detailTokens.last())
    }

    @Test
    fun adaptiveCoordinateInputGroup_preservesFocusAcrossWidthBreakpoint() {
        var containerWidthDp by mutableStateOf(440.dp)
        var xDisposals = 0
        var zDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidthDp).height(300.dp)) {
                    AdaptiveCoordinateInputGroup(
                        xField = { mod ->
                            var x by remember { mutableStateOf("128") }
                            DisposableEffect(Unit) { onDispose { xDisposals++ } }
                            ThemedTextField(
                                value = x,
                                onValueChange = { x = it },
                                modifier = mod.testTag("coord_x_input"),
                            )
                        },
                        yField = { mod ->
                            var y by remember { mutableStateOf("128") }
                            ThemedTextField(
                                value = y,
                                onValueChange = { y = it },
                                modifier = mod.testTag("coord_y_input"),
                            )
                        },
                        zField = { mod ->
                            var z by remember { mutableStateOf("25") }
                            DisposableEffect(Unit) { onDispose { zDisposals++ } }
                            ThemedTextField(
                                value = z,
                                onValueChange = { z = it },
                                modifier = mod.testTag("coord_z_input"),
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("coord_z_input").performClick()
        composeRule.onNodeWithTag("coord_z_input").performTextInput("0")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_z_input").assertIsFocused()

        // Fold below 400dp threshold (single Row -> 2+1 Column layout).
        composeRule.runOnUiThread { containerWidthDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_z_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("coord_z_input").assertTextContains("250")

        // Unfold back above 400dp threshold.
        composeRule.runOnUiThread { containerWidthDp = 440.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_z_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("coord_z_input").assertTextContains("250")

        assertEquals(0, xDisposals)
        assertEquals(0, zDisposals)
    }

    @Test
    fun buildStudioFeaturesTab_preservesTextFieldFocusAcrossWidthBreakpoint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var containerWidthDp by mutableStateOf(420.dp)
        val selected = SimObject(
            localId = 77L,
            fullId = UUID.randomUUID(),
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.5f,
                clipDistance = 1.5f,
                isBox = true,
                isDynamic = false,
                isMirror = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidthDp).height(760.dp)) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        BuildStudioFeaturesTab(
                            backend = LiveSessionBuildBackend(
                                session = app.host.session,
                                disconnectedMessage = "Disconnected",
                            ),
                            selectedObject = selected,
                            inspectInfo = null,
                            inventoryState = InventoryState(),
                            capabilities = emptyMap(),
                            isConnected = true,
                            host = app.host,
                            onOpenAssetPicker = { _, _, _ -> },
                            onStatus = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertIsFocused()

        // Fold below 320dp inline breakpoint.
        composeRule.runOnUiThread { containerWidthDp = 290.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertIsFocused()

        // Unfold back above 320dp.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertIsFocused()

        // Now focus a physics numeric field in FeaturesNumericFieldsRow and fold across 320dp.
        val _ = composeRule.onNodeWithTag("features_physics_density")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_physics_density").assertIsFocused()

        composeRule.runOnUiThread { containerWidthDp = 290.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_physics_density").assertIsFocused()
    }

    @Test
    fun favoriteWearablesTab_preservesSearchFocusAndSubfolderScrollAcrossWidthBreakpoint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val firestormId = UUID.randomUUID()
        val favsId = UUID.randomUUID()
        val subfolders = (0 until 12).map { index ->
            InventoryFolder(
                id = UUID.randomUUID(),
                parentId = favsId,
                name = "Subfolder $index",
                typeDefault = -1,
                version = 1,
            )
        }
        val allFolders = listOf(
            InventoryFolder(rootId, UUID(0L, 0L), "My Inventory", 8, 1),
            InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
            InventoryFolder(favsId, firestormId, "Wearable Favorites", -1, 1),
        ) + subfolders
        val favItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = favsId,
            name = "Favorite Hat",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = allFolders.associateBy { it.id },
            items = mapOf(favsId to listOf(favItem)),
            loaded = setOf(rootId, firestormId, favsId),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setSessionFlow(
            host.session,
            "_favoriteWearablesSnapshot",
            FavoriteWearablesSnapshot(
                firestormFolderId = firestormId,
                rootFolderId = favsId,
                subfolders = subfolders,
                loadedFolderIds = setOf(favsId),
            ),
        )

        var containerWidthDp by mutableStateOf(440.dp)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidthDp).height(700.dp)) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Scroll the subfolder LazyRow horizontally to a later chip.
        val _ = composeRule.onNodeWithTag("outfits_favorites_subfolder_row").performScrollToIndex(9)
        composeRule.waitForIdle()
        val targetFolderTag = "outfits_favorites_chip_folder_${subfolders[9].id}"
        val _ = composeRule.onNodeWithTag(targetFolderTag).assertIsDisplayed()

        // Focus search input and type query.
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").performClick()
        composeRule.onNodeWithTag("outfits_favorites_search_input").performTextInput("Hat")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()

        // Fold across 400dp compact width threshold.
        composeRule.runOnUiThread { containerWidthDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertTextContains("Hat")
        val _ = composeRule.onNodeWithTag(targetFolderTag).assertIsDisplayed()

        // Unfold back above 400dp.
        composeRule.runOnUiThread { containerWidthDp = 440.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag(targetFolderTag).assertIsDisplayed()
    }

    @Test
    fun mapInspectorSheet_preservesVerticalScrollOffsetAcrossCompactPortraitToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val region = RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L)
        var isCompactPortrait by mutableStateOf(false)

        composeRule.setContent {
            val ctx = LocalContext.current
            val clipboard = LocalClipboard.current
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val uiState = remember {
                MapUiState(
                    initialViewport = WorldMapViewport(
                        centerGridX = 1000f,
                        centerGridY = 1000f,
                    ),
                    initialOverlayLayers = WorldMapOverlayLayers(),
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).height(360.dp)) {
                    MapInspectorSheet(
                        host = host,
                        context = ctx,
                        uiState = uiState,
                        modifier = Modifier.fillMaxSize(),
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        r = region,
                        teleportHistory = TeleportHistoryState(),
                        mapBlocks = emptyMap(),
                        mapBlocksFetchedAtMs = 0L,
                        mapItems = emptyMap(),
                        activeBeacon = null,
                        trackedFriend = null,
                        scope = scope,
                        snack = snack,
                        clipboard = clipboard,
                        destination = "",
                        onDestinationChange = {},
                        parsedDestination = null,
                        triggerTeleport = {},
                        triggerRegionSearch = { _, _, _ -> },
                        selectSearchResult = { _, _ -> },
                        minTileSizePx = 16f,
                        onWorldZoomLevelChange = {},
                        activeInspectorTab = "coords",
                        onActiveInspectorTabChange = {},
                        landmarkUnresolvedMsg = "Unresolved",
                        landmarkReadOnlyMsg = "Read only",
                        displayLandmarks = emptyList(),
                        syncSelectedCoords = { _, _, _ -> },
                        activeMapItemTypes = emptyList(),
                        onBookmarkNameInputChange = {},
                        onBookmarkPinToFavoritesChange = {},
                        isCompactPortrait = isCompactPortrait,
                        isExpanded = true,
                        expandedMaxHeight = 240.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_inspector_scroll").performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        val scrollOffsetBefore = composeRule.onNodeWithTag("map_inspector_scroll")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value
            ?.invoke() ?: 0f
        assertTrue("Expected map_inspector_scroll to have positive vertical scroll offset", scrollOffsetBefore > 0f)

        // Toggle isCompactPortrait -> true (switches modifier branch from weight(1f) to heightIn(max=...)).
        composeRule.runOnUiThread { isCompactPortrait = true }
        composeRule.waitForIdle()
        val scrollOffsetCompact = composeRule.onNodeWithTag("map_inspector_scroll")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value
            ?.invoke() ?: 0f
        assertTrue(
            "Expected map_inspector_scroll offset ($scrollOffsetCompact) to survive isCompactPortrait=true",
            scrollOffsetCompact > 0f,
        )

        // Toggle isCompactPortrait -> false.
        composeRule.runOnUiThread { isCompactPortrait = false }
        composeRule.waitForIdle()
        val scrollOffsetAfter = composeRule.onNodeWithTag("map_inspector_scroll")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value
            ?.invoke() ?: 0f
        assertTrue(
            "Expected map_inspector_scroll offset ($scrollOffsetAfter) to survive unfolding back to isCompactPortrait=false",
            scrollOffsetAfter > 0f,
        )
    }

    @Test
    fun contactSheetStudioSheet_preservesGridPreviewAcrossTwoColumnToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bmp = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, CameraRig().captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            ContactSheetTile(
                index = angle.index,
                label = angle.label,
                pose = angle,
                bitmap = bmp,
            )
        }
        var widthDp by mutableFloatStateOf(411f)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = widthDp,
                    heightDp = 800f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        studioBackdrop = StudioBackdropMode.WORLD,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contact_sheet_tile_1").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Unfold to two-column studio width.
        composeRule.runOnUiThread { widthDp = 960f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("contact_sheet_tile_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet").assertIsDisplayed()

        // Fold back to single-column studio width.
        composeRule.runOnUiThread { widthDp = 411f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("contact_sheet_tile_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet").assertIsDisplayed()
    }

    @Test
    fun offlineCompanionHubScreen_inventoryTab_preservesSearchFocusAndAnchorsFoldedHeaderAtTop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val account = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Foldable InventoryTester",
            lastLoginMs = 600L,
        )
        val _ = host.prefs.upsertSavedAccount(account)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val scopeKey = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Foldable InventoryTester")
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val items = (0 until 20).map { idx ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Foldable Artifact ${idx.toString().padStart(2, '0')}",
                assetType = 7,
                invType = 7,
                description = "Offline inventory item $idx",
                assetId = UUID.randomUUID(),
            )
        }
        val snapshot = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "Artifacts", -1, 1),
            ),
            items = mapOf(folderId to items),
            loaded = setOf(rootId, folderId),
        )
        assertTrue(host.offlineInventorySnapshotStore.saveSnapshot(scopeKey, snapshot, savedAtMs = 1_700_000_000_000L))

        val regularLayout = classifyWindowLayout(widthDp = 412f, heightDp = 800f, posture = WindowPostureState.FLAT)
        val compactLayout = classifyWindowLayout(
            widthDp = 412f,
            heightDp = 420f,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 400, 412, 420),
                isSeparating = true,
            ),
        )
        var layoutClass by mutableStateOf(regularLayout)

        val mainLooper = shadowOf(app.mainLooper)
        fun awaitCondition(predicate: () -> Boolean) {
            val prevAutoAdvance = composeRule.mainClock.autoAdvance
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.waitUntil(timeoutMillis = 10_000L) {
                    mainLooper.idle()
                    composeRule.mainClock.advanceTimeByFrame()
                    composeRule.waitForIdle()
                    predicate()
                }
            } finally {
                composeRule.mainClock.autoAdvance = prevAutoAdvance
            }
        }

        fun settleFrames(frames: Int = 5) {
            repeat(frames) {
                mainLooper.idle()
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.waitForIdle()
            }
        }

        val prevAutoAdvance = composeRule.mainClock.autoAdvance
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        Box(Modifier.width(412.dp).height(if (layoutClass.isCompactHeight) 420.dp else 800.dp)) {
                            OfflineCompanionHubScreen(
                                host = host,
                                currentGridKey = Grid.AGNI.key,
                                currentResidentName = "Foldable InventoryTester",
                                onConnectAndTeleport = { _, _ -> },
                            )
                        }
                    }
                }
            }

            awaitCondition {
                composeRule.onAllNodesWithTag("offline_hub_tab_inventory").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("offline_hub_tab_inventory").performClick()
            awaitCondition {
                composeRule.onAllNodesWithTag("offline_hub_inventory_freshness").fetchSemanticsNodes().isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").performClick()
            composeRule.onNodeWithTag("offline_hub_inventory_search_input").performTextInput("Artifact")
            composeRule.mainClock.advanceTimeBy(250L)
            awaitCondition {
                composeRule.onAllNodesWithText("Foldable Artifact 00").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertIsFocused()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertTextContains("Artifact")

            // Fold into compact-height tabletop unified scroll while list is anchored at index 0.
            composeRule.runOnUiThread { layoutClass = compactLayout }
            settleFrames()
            val _ = composeRule.onNodeWithTag("offline_hub_status_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertIsFocused()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertTextContains("Artifact")

            // Unfold back to standard height.
            composeRule.runOnUiThread { layoutClass = regularLayout }
            settleFrames()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertIsFocused()
            val _ = composeRule.onNodeWithTag("offline_hub_inventory_search_input").assertTextContains("Artifact")
        } finally {
            composeRule.mainClock.autoAdvance = prevAutoAdvance
            host.removeSavedAccount(account)
            host.savedAccounts.value = emptyList()
        }
    }

    @Test
    fun commandPaletteSheetContent_preservesSearchAndBestMatchSlotFocusAcrossUnifiedScrollToggle() {
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(412.dp).height(640.dp)) {
                        CommandPaletteSheetContent(
                            routines = BuiltInRoutines.ALL,
                            toolPermissions = emptyMap(),
                            killSwitchEngaged = false,
                            pendingApprovals = emptyList(),
                            recentIds = emptyList(),
                            canUndo = false,
                            dictationController = null,
                            onExecuteTool = { _, _ -> McpExecutionResult(isError = false, text = "ok") },
                            onStartRoutine = { QuickRoutineStartResult.Started },
                            onDispatchShortcut = {},
                            onRecordRecent = {},
                            onResolveApproval = { _, _ -> },
                            onUndo = {},
                            onDismissSheet = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Focus search bar and toggle unifiedScroll false -> true -> false.
        val _ = composeRule.onNodeWithTag("command_palette_search_input").performClick()
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("teleport to slurl")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertTextContains("teleport to slurl")

        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertTextContains("teleport to slurl")

        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("command_palette_search_input").assertTextContains("teleport to slurl")

        // 2. Focus BestMatchCard slot input and toggle unifiedScroll false -> true -> false.
        val slotTag = "command_palette_slot_input_tool:teleport_to_slurl_destination"
        val _ = composeRule.onNodeWithTag(slotTag).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(slotTag).performTextInput("Ahern")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(slotTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(slotTag).assertTextContains("Ahern", substring = true)

        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(slotTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(slotTag).assertTextContains("Ahern", substring = true)

        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(slotTag).assertIsFocused()
        val _ = composeRule.onNodeWithTag(slotTag).assertTextContains("Ahern", substring = true)
    }

    @Test
    fun appearanceBottomSheet_twoPaneTab_preservesFocusWhenUnifiedScrollTogglesWithConstantTwoColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val expandedFlatLayout = classifyWindowLayout(
            widthDp = 960f,
            heightDp = 800f,
            posture = WindowPostureState.FLAT,
        )
        val expandedTabletopLayout = classifyWindowLayout(
            widthDp = 960f,
            heightDp = 420f,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 400, 960, 420),
                isSeparating = true,
            ),
        )
        var layoutClass by mutableStateOf(expandedFlatLayout)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(960.dp).height(if (layoutClass.isCompactHeight) 420.dp else 800.dp)) {
                        AppearanceBottomSheet(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Switch to Palettes tab which uses AppearanceStudioTwoPaneTab.
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertIsDisplayed()

        val paletteTag = "palette_${Palettes.MATERIAL_YOU_KEY}"
        val _ = composeRule.onNodeWithTag(paletteTag).performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(paletteTag).assertIsFocused()

        // Toggle TABLETOP compact-height so unifiedScroll flips true while twoColumn stays true.
        composeRule.runOnUiThread { layoutClass = expandedTabletopLayout }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(paletteTag).assertIsFocused()

        // Unfold back to standard height FLAT so unifiedScroll flips false while twoColumn stays true.
        composeRule.runOnUiThread { layoutClass = expandedFlatLayout }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(paletteTag).assertIsFocused()
    }

    @Test
    fun hingeSafeModalFrame_preservesTextFieldFocusAcrossConstrainedPostureTransition() {
        var posture by mutableStateOf(WindowPostureState.FLAT)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 800),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(720.dp).height(800.dp)) {
                        HingeSafeModalFrame(fillWindowWhenUnconstrained = true) { _ ->
                            var text by remember { mutableStateOf("") }
                            TextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = Modifier.testTag("hinge_modal_focus_input"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").performClick()
        composeRule.onNodeWithTag("hinge_modal_focus_input").performTextInput("HingeKeep")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").assertIsFocused()

        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").assertTextContains("HingeKeep")

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("hinge_modal_focus_input").assertTextContains("HingeKeep")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun themedBottomSheet_preservesTextFieldFocusAcrossModalAndDialogHandoff() {
        var posture by mutableStateOf(WindowPostureState.FLAT)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 450),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Focus Sheet",
                        playTransitionSound = false,
                    ) {
                        var text by remember { mutableStateOf("") }
                        TextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.testTag("sheet_handoff_focus_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").performClick()
        composeRule.onNodeWithTag("sheet_handoff_focus_input").performTextInput("SheetKeep")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").assertIsFocused()

        composeRule.runOnUiThread { posture = tabletopPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").assertTextContains("SheetKeep")

        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("sheet_handoff_focus_input").assertTextContains("SheetKeep")
    }

    @Test
    fun inlineTranscriptSearchBar_preservesInputFocusAcrossStackedAndSingleRowWidthToggle() {
        var barWidthDp by mutableStateOf(640.dp)
        var query by mutableStateOf("")
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(barWidthDp)) {
                    InlineTranscriptSearchBar(
                        visible = true,
                        query = query,
                        onQueryChange = { query = it },
                        activeMatchIndex = 0,
                        totalMatches = 2,
                        onPrevious = {},
                        onNext = {},
                        onClose = {},
                        worldInput = worldInput,
                        testTagPrefix = "focus_reflow",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").performClick()
        composeRule.onNodeWithTag("focus_reflow_search_input").performTextInput("Cordova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").assertIsFocused()

        composeRule.runOnUiThread { barWidthDp = 280.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").assertTextContains("Cordova")

        composeRule.runOnUiThread { barWidthDp = 640.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("focus_reflow_search_input").assertTextContains("Cordova")
    }

    @Test
    fun loginScreen_preservesInputFocusAcrossCompactWideAndBookTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val compactLayout = classifyWindowLayout(widthDp = 412f, heightDp = 800f, posture = WindowPostureState.FLAT)
        val wideLayout = classifyWindowLayout(widthDp = 960f, heightDp = 800f, posture = WindowPostureState.FLAT)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 470, top = 0, right = 490, bottom = 800),
            isSeparating = true,
        )
        val bookLayout = classifyWindowLayout(widthDp = 960f, heightDp = 800f, posture = bookPosture)
        var layoutClass by mutableStateOf(compactLayout)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides layoutClass,
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(if (layoutClass == compactLayout) 412.dp else 960.dp).height(800.dp)) {
                        LoginScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_name_input").performClick()
        composeRule.onNodeWithTag("login_name_input").performTextInput("Ada.Lovelace")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()

        composeRule.runOnUiThread {
            layoutClass = wideLayout
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()

        composeRule.runOnUiThread {
            layoutClass = bookLayout
            posture = bookPosture
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()
    }

    @Test
    fun movableTwoPaneContainer_preservesFocusWhenScrollBranchFlagTogglesWithUseTwoPaneFalse() {
        var isUnifiedScroll by mutableStateOf(false)
        var primaryDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val scrollState = rememberScrollState()
                Box(Modifier.width(412.dp).height(600.dp)) {
                    MovableTwoPaneContainer(
                        useTwoPane = false,
                        layoutKey = Pair(false, isUnifiedScroll),
                        stackedModifier = if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth().verticalScroll(scrollState)
                        },
                        primaryContent = { mod ->
                            var text by remember { mutableStateOf("") }
                            DisposableEffect(Unit) { onDispose { primaryDisposals++ } }
                            TextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = mod.testTag("scroll_flag_focus_input"),
                            )
                        },
                        secondaryContent = { mod ->
                            Box(mod) { Text("Secondary") }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").performClick()
        composeRule.onNodeWithTag("scroll_flag_focus_input").performTextInput("ScrollKeep")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").assertIsFocused()

        composeRule.runOnUiThread { isUnifiedScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").assertTextContains("ScrollKeep")

        composeRule.runOnUiThread { isUnifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("scroll_flag_focus_input").assertTextContains("ScrollKeep")
        assertEquals(0, primaryDisposals)
    }
}
