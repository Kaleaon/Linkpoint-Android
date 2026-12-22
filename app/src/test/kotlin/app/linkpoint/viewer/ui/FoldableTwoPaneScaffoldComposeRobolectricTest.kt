package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dynamic foldable posture transition tests verifying that [FoldableTwoPaneScaffold],
 * [RootSplitCockpitContent], [NonWorldSplitHost], and [LoginScreen] preserve composition
 * identity, remembered state, focus, and fresh callbacks across `FLAT`, `WIDE_HORIZONTAL`,
 * `BOOK`, `TABLETOP`, and `sidePaneVisible` transitions.
 */
@RunWith(RobolectricTestRunner::class)
class FoldableTwoPaneScaffoldComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun pumpFrames(count: Int = 4) {
        repeat(count) {
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun foldableTwoPaneScaffold_preservesSlotStateAndFreshCallbacksAcrossPostures() {
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var showSecondary by mutableStateOf(true)
        var primaryDisposals = 0
        var secondaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()
        val observedPrimaryCallbackModes = mutableListOf<SplitCockpitMode>()
        val observedSecondaryCallbackModes = mutableListOf<SplitCockpitMode>()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        showSecondary = showSecondary,
                        primaryWeight = 0.6f,
                        secondaryWeight = 0.4f,
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            primaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            val capturedMode = splitMode
                            Box(
                                modifier = paneModifier
                                    .testTag("scaffold_primary_slot")
                                    .clickable {
                                        clicks++
                                        observedPrimaryCallbackModes += capturedMode
                                    },
                            ) {
                                Text("primary:$clicks", modifier = Modifier.testTag("scaffold_primary_count"))
                            }
                        },
                        secondaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            secondaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { secondaryDisposals++ }
                            }
                            val capturedMode = splitMode
                            Box(
                                modifier = paneModifier
                                    .testTag("scaffold_secondary_slot")
                                    .clickable {
                                        clicks++
                                        observedSecondaryCallbackModes += capturedMode
                                    },
                            ) {
                                Text("secondary:$clicks", modifier = Modifier.testTag("scaffold_secondary_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialPrimaryToken = primaryTokens.first()
        val initialSecondaryToken = secondaryTokens.first()

        // Interact in WIDE_HORIZONTAL
        val _ = composeRule.onNodeWithTag("scaffold_primary_slot").performClick()
        val _ = composeRule.onNodeWithTag("scaffold_secondary_slot").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scaffold_primary_count", useUnmergedTree = true).assertTextEquals("primary:1")
        val _ = composeRule.onNodeWithTag("scaffold_secondary_count", useUnmergedTree = true).assertTextEquals("secondary:1")
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())

        // Transition WIDE_HORIZONTAL -> BOOK
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
                isSeparating = true,
            )
            splitMode = SplitCockpitMode.BOOK
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("scaffold_primary_slot").performClick()
        val _ = composeRule.onNodeWithTag("scaffold_secondary_slot").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scaffold_primary_count", useUnmergedTree = true).assertTextEquals("primary:2")
        val _ = composeRule.onNodeWithTag("scaffold_secondary_count", useUnmergedTree = true).assertTextEquals("secondary:2")

        // Transition BOOK -> TABLETOP
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 1024, bottom = 396),
                isSeparating = true,
            )
            splitMode = SplitCockpitMode.TABLETOP
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("scaffold_primary_slot").performClick()
        val _ = composeRule.onNodeWithTag("scaffold_secondary_slot").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scaffold_primary_count", useUnmergedTree = true).assertTextEquals("primary:3")
        val _ = composeRule.onNodeWithTag("scaffold_secondary_count", useUnmergedTree = true).assertTextEquals("secondary:3")

        // Transition TABLETOP -> single-pane (showSecondary = false)
        composeRule.runOnIdle {
            posture = WindowPostureState.FLAT
            splitMode = SplitCockpitMode.NONE
            showSecondary = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("scaffold_primary_count", useUnmergedTree = true).assertTextEquals("primary:3")
        assertTrue(composeRule.onAllNodesWithTag("scaffold_secondary_slot").fetchSemanticsNodes().isEmpty())

        assertEquals("Primary slot should never be disposed across transitions", 0, primaryDisposals)
        assertEquals("Secondary slot should only dispose when hidden", 1, secondaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialPrimaryToken, token)
        }
        for (token in secondaryTokens) {
            assertSame(initialSecondaryToken, token)
        }
        assertEquals(
            listOf(SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.BOOK, SplitCockpitMode.TABLETOP),
            observedPrimaryCallbackModes,
        )
        assertEquals(
            listOf(SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.BOOK, SplitCockpitMode.TABLETOP),
            observedSecondaryCallbackModes,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun rootSplitCockpitContent_preservesToolsMenuAndViewportAcrossPostures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var viewportDisposals = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val stubWorldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit =
                        remember {
                            { _, _, _, _ ->
                                DisposableEffect(Unit) {
                                    onDispose { viewportDisposals++ }
                                }
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            }
                        }
                    RootSplitCockpitContent(
                        host = app.host,
                        splitMode = splitMode,
                        currentPosture = posture,
                        currentWindowWidthDp = 1024.dp,
                        containerOriginInWindow = Offset.Zero,
                        containerMaxWidthPx = 1024f,
                        containerMaxHeightPx = 768f,
                        worldWeight = 0.64f,
                        dockedWeight = 0.36f,
                        mountWorldViewport = true,
                        splitPaneTab = SplitCockpitPane.CHAT,
                        onSelectSplitPaneTab = {},
                        onCollapseSplitCockpit = {},
                        onNavigateToDestination = {},
                        onNavigateToMoreSubscreen = {},
                        toggleZen = {},
                        worldViewport = stubWorldViewport,
                    )
                }
            }
        }
        pumpFrames()

        // Open tools menu inside AdaptiveSplitCockpitPane
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertExists()

        // Transition WIDE_HORIZONTAL -> BOOK
        posture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.BOOK
        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertExists()

        // Transition BOOK -> TABLETOP
        posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 1024, bottom = 396),
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.TABLETOP
        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertExists()

        // Transition TABLETOP -> WIDE_HORIZONTAL
        posture = WindowPostureState.FLAT
        splitMode = SplitCockpitMode.WIDE_HORIZONTAL
        pumpFrames()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu").assertExists()
        assertEquals("World viewport slot should not dispose across posture transitions", 0, viewportDisposals)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHost_preservesPrimaryAndSecondaryAcrossPosturesAndSidePaneToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var sidePaneVisible by mutableStateOf(true)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    var paneMode by remember { mutableStateOf(PersistentSidePaneMode.BOTH) }
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = paneMode,
                        onCyclePaneMode = { paneMode = paneMode.next() },
                        onSelectPaneMode = { paneMode = it },
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        val token = remember { Any() }
                        var counter by remember { mutableIntStateOf(0) }
                        primaryTokens += token
                        DisposableEffect(Unit) {
                            onDispose { primaryDisposals++ }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("non_world_primary_counter_box")
                                .clickable { counter++ },
                        ) {
                            Text("count:$counter", modifier = Modifier.testTag("non_world_primary_counter"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        val initialToken = primaryTokens.first()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter_box").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()

        // WIDE_HORIZONTAL -> BOOK
        posture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.BOOK
        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()

        // BOOK -> TABLETOP
        posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 1024, bottom = 396),
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.TABLETOP
        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()

        // TABLETOP -> NONE (still visible) -> toggle sidePaneVisible false -> true
        posture = WindowPostureState.FLAT
        splitMode = SplitCockpitMode.NONE
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")

        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")
        assertTrue(composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty())

        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_counter", useUnmergedTree = true).assertTextEquals("count:1")
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()

        assertEquals("Primary content should never dispose across posture or sidePaneVisible changes", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun loginScreen_preservesInputFocusAndGridSplashTabAcrossFlatBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Switch GridSplashPanel activeTab from SPLASH -> DESTINATIONS and focus username input
        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").performClick()
        val _ = composeRule.onNodeWithTag("login_name_input").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").assertIsSelected()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()

        // Transition FLAT -> BOOK
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").assertIsSelected()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()

        // Transition BOOK -> TABLETOP
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 1024, bottom = 396),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").assertIsSelected()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()

        // Transition TABLETOP -> FLAT
        composeRule.runOnIdle {
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").assertIsSelected()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()
    }
}
