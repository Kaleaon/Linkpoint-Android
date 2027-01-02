package app.linkpoint.viewer.ui

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyBottomDockAndHapticsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHapticView(context: Context) : View(context) {
        val performedConstants = mutableListOf<Int>()

        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            performedConstants += feedbackConstant
            return true
        }
    }

    @Test
    fun stepCompactDestination_advancesRewindsClampsAndProjectsWideDestinations() {
        val items = NavDestination.COMPACT_ITEMS
        assertEquals(items[1], stepCompactDestination(items[0], step = 1))
        assertEquals(items[0], stepCompactDestination(items[1], step = -1))
        assertEquals(items.first(), stepCompactDestination(items.first(), step = -1))
        assertEquals(items.last(), stepCompactDestination(items.last(), step = 1))
        // Wide-only RADAR projects to FRIENDS before stepping.
        val friendsIdx = items.indexOf(NavDestination.FRIENDS)
        assertEquals(items[friendsIdx + 1], stepCompactDestination(NavDestination.RADAR, step = 1))
        // Wide-only OUTFITS projects to MORE (last item) and clamps on +1.
        assertEquals(NavDestination.MORE, stepCompactDestination(NavDestination.OUTFITS, step = 1))
        assertEquals(items[items.lastIndex - 1], stepCompactDestination(NavDestination.OUTFITS, step = -1))
    }

    @Test
    fun selectShellDestinationWithAudio_emitsAudioAndHapticOnlyOnActualChange() {
        val sounds = mutableListOf<UiInteractionSound>()
        val haptics = mutableListOf<HapticEffect>()

        // Switching to a different destination emits both TAB_SWITCH and SELECTION_TICK.
        val switched = selectShellDestinationWithAudio(
            tapped = NavDestination.WORLD,
            currentDestination = NavDestination.CHAT,
            currentSplitPane = SplitCockpitPane.CHAT,
            isSplitCockpitOpen = false,
            performUiAudio = { sounds += it },
            performHaptic = { haptics += it },
        )
        assertEquals(NavDestination.WORLD, switched.destination)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), sounds)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), haptics)

        // Re-tapping the currently selected destination emits neither audio nor haptic feedback.
        val retapped = selectShellDestinationWithAudio(
            tapped = NavDestination.WORLD,
            currentDestination = NavDestination.WORLD,
            currentSplitPane = SplitCockpitPane.CHAT,
            isSplitCockpitOpen = false,
            performUiAudio = { sounds += it },
            performHaptic = { haptics += it },
        )
        assertEquals(NavDestination.WORLD, retapped.destination)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), sounds)
        assertEquals(listOf(HapticEffect.SELECTION_TICK), haptics)
    }

    @Test
    fun compactPipBoyShell_placesTelemetryInTopBarAndTabsInBottomDockWith48dpTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 1,250",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                        Text("PipBoy body")
                    }
                }
            }
        }

        val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("pipboy_test_body").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").getUnclippedBoundsInRoot()

        assertTrue(
            "Compact telemetry strip ($telemetryBounds) must sit above body ($bodyBounds)",
            telemetryBounds.bottom <= bodyBounds.top + 2.dp,
        )
        assertTrue(
            "Compact tab dock ($dockBounds) must sit below body ($bodyBounds)",
            dockBounds.top >= bodyBounds.bottom - 2.dp,
        )

        val inBottomDock = hasAnyAncestor(hasTestTag("shell_pipboy_bottom_dock"))
        NavDestination.COMPACT_ITEMS.forEach { dest ->
            val tabNode = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${dest.testTagKey}"))
            val _ = tabNode.assertIsDisplayed()
            val tabBounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.name} height (${tabBounds.height}) must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selected)
    }

    @Test
    fun compactPipBoyBottomDock_swipesStepDestinationsWithoutAffectingBodyGestures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.FRIENDS)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Friends",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                        Text("PipBoy body")
                    }
                }
            }
        }

        // Swiping horizontally over the body (World/Map surface) must NOT change tabs.
        val _ = composeRule.onNodeWithTag("pipboy_test_body").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.FRIENDS, selected)

        // Swiping left on the bottom dock advances to the next compact destination (MAP).
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)

        // Swiping right on the bottom dock rewinds to the previous compact destination (FRIENDS).
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.FRIENDS, selected)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPipBoyBottomDock_showsDirectionalOverflowCuesWhenScrollable() {
        RuntimeEnvironment.setFontScale(1.5f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey("pipboy"),
                largeTypeEnabled = true,
            ) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        // At initial scroll offset 0 with large type enabled, trailing overflow cue is shown.
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        // Selecting the trailing destination brings it into view and reveals the start overflow cue.
        composeRule.runOnUiThread {
            selected = NavDestination.MORE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun compactPipBoyBottomDock_at360dpDefaultFont_usesShortInventoryLabelWithFullTalkBackAndAllowsDragScrub() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.FRIENDS)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Friends",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        val expectedShort = app.getString(R.string.tab_inventory).uppercase()
        val expectedFull = app.getString(R.string.tab_inventory)
        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(expectedShort),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertEquals(
            listOf(expectedFull),
            inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        // Non-scrollable dock at 360dp 1.0x keeps horizontal drag tab scrubbing enabled.
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPipBoyBottomDock_at360dpLargeFont13x_scrollsWithFullLabelAndDisablesDragScrubbing() {
        RuntimeEnvironment.setFontScale(1.3f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        // Scrollable dock activates at 360dp and 1.3x font scale with overflow fade cues and full label.
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        val expectedFullUpper = app.getString(R.string.tab_inventory).uppercase()
        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(expectedFullUpper),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Horizontal swipe scrolls the dock without triggering tab scrubbing.
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
    }

    @Test
    fun compactPipBoyBottomDock_at411dpFontScale13xOverflowScroll_disablesDragScrubbingOnDockAndOverflowGutter() {
        RuntimeEnvironment.setQualifiers("w411dp-h800dp")
        RuntimeEnvironment.setFontScale(1.3f)
        assertFalse(
            "411dp at 1.3x font scale must be outside static scroll breakpoints",
            shouldScrollCompactNavBar(windowWidthDp = 411.dp, fontScale = 1.3f),
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        // Measured label overflow activates horizontal scrolling even though static breakpoints are false.
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        // Swiping on the dock or its non-scrolling overflow gutter must not trigger tab scrubbing.
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)

        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
    }

    @Test
    fun compactPipBoyBottomDock_sixCompactTabsOutsideStaticBreakpoints_disablesDragScrubbing() {
        RuntimeEnvironment.setQualifiers("w411dp-h800dp")
        RuntimeEnvironment.setFontScale(1.0f)
        assertFalse(
            "411dp at 1.0x font scale must be outside static scroll breakpoints",
            shouldScrollCompactNavBar(windowWidthDp = 411.dp, fontScale = 1.0f),
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sixTabLayout = NavigationLayoutProjection(
            compactItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.FRIENDS,
                NavDestination.MAP,
                NavDestination.GROUPS,
            ),
        )
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
                navLayout = sixTabLayout,
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        // Six compact tabs overflow the equal-weight slot budget and activate horizontal scrolling.
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        // Swiping on the dock or its overflow gutter must not switch tabs while scrolling is active.
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)

        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
    }

    @Test
    fun compactPipBoyBottomDock_at360dpFontScale150_rendersNonZeroLabelWidthForAllCompactItems() {
        assertScrollablePipBoyDockTabLabelsHaveNonZeroWidth(
            qualifiers = "w360dp-h800dp",
            fontScale = 1.5f,
        )
    }

    @Test
    fun compactPipBoyBottomDock_below360dpWidth_rendersNonZeroLabelWidthForAllCompactItems() {
        assertScrollablePipBoyDockTabLabelsHaveNonZeroWidth(
            qualifiers = "w320dp-h800dp",
            fontScale = 1.0f,
        )
    }

    private fun assertScrollablePipBoyDockTabLabelsHaveNonZeroWidth(
        qualifiers: String,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(fontScale)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Chat",
                subtitle = "Connected",
                balance = "L$ 500",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
                destinationBadges = mapOf(NavDestination.CHAT to 3),
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                }
            }
        }

        // Scrollable mode is active with the end overflow cue visible.
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        // Every compact dock tab label (including badged CHAT) must measure with non-zero width and height.
        NavDestination.COMPACT_ITEMS.forEach { dest ->
            val expectedLabel = app.getString(
                resolveTabLabelRes(dest, useCompactShortLabel = false),
            ).uppercase()
            val labelNode = composeRule.onNode(
                matcher = hasAnyAncestor(hasTestTag("nav_tab_${dest.testTagKey}")) and hasText(expectedLabel),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            assertTrue(
                "Expected non-zero label width for ${dest.name} ('$expectedLabel') at $qualifiers fontScale=$fontScale, got ${labelNode.size}",
                labelNode.size.width > 0,
            )
            assertTrue(
                "Expected non-zero label height for ${dest.name} ('$expectedLabel') at $qualifiers fontScale=$fontScale, got ${labelNode.size}",
                labelNode.size.height > 0,
            )
        }
    }

    @Test
    fun pipBoyTabSwitch_dispatchesSelectionTickHapticHonoringLocalHapticsEnabledAndSuppressingRetap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val sounds = mutableListOf<UiInteractionSound>()
        var hapticsEnabled by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticsEnabled provides hapticsEnabled) {
                lateinit var performHaptic: (HapticEffect) -> Unit
                CompositionLocalProvider(LocalView provides recordingView) {
                    performHaptic = rememberHapticPerformer()
                }
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Chat",
                    subtitle = "Connected",
                    balance = "L$ 500",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { tapped ->
                        val resolved = selectShellDestinationWithAudio(
                            tapped = tapped,
                            currentDestination = selected,
                            currentSplitPane = SplitCockpitPane.CHAT,
                            isSplitCockpitOpen = false,
                            performUiAudio = { sounds += it },
                            performHaptic = performHaptic,
                        )
                        selected = resolved.destination
                    },
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) {
                        Box(Modifier.fillMaxSize()) { Text("PipBoy body") }
                    }
                }
            }
        }

        val expectedConstant = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)

        // Switching to a different tab triggers SELECTION_TICK + TAB_SWITCH.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selected)
        assertEquals(listOf(expectedConstant), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), sounds)

        // Re-tapping the currently active tab emits neither audio nor haptic feedback.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(expectedConstant), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), sounds)

        // Disabling LocalHapticsEnabled suppresses haptic feedback on subsequent switches.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
        assertEquals(listOf(expectedConstant), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH, UiInteractionSound.TAB_SWITCH), sounds)
    }

    @Test
    fun widePipBoyShell_docksTelemetryInRailAndHidesBottomTelemetryBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.INVENTORY)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "Inventory",
                subtitle = "Connected",
                balance = "L$ 900",
                isWide = true,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                        Text("PipBoy wide body")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertExists()

        // Switching to WORLD keeps the bottom telemetry bar hidden and live telemetry docked in the left rail.
        composeRule.runOnUiThread { selected = NavDestination.WORLD }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertExists()
    }

    @Test
    fun wideTabletopPipBoyShell_rendersBottomNavDockAndSingleHeaderTelemetryStrip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.INVENTORY)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 700, right = 1680, bottom = 740),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = selected.name,
                subtitle = "Connected",
                balance = "L$ 900",
                isWide = true,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = { selected = it },
            )
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) {
                        Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                            Text("PipBoy wide tabletop body")
                        }
                    }
                }
            }
        }

        // Start rail is suppressed on separating tabletop foldables; bottom nav dock replaces it.
        composeRule.onNodeWithTag("shell_pipboy_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").assertIsDisplayed()

        // Only a single telemetry strip renders (in the header), with no duplicate in the bottom bar.
        val _ = composeRule.onAllNodesWithTag("shell_pipboy_telemetry_bar").assertCountEquals(1)
        val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("pipboy_test_body").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Tabletop telemetry strip ($telemetryBounds) must sit above body ($bodyBounds)",
            telemetryBounds.bottom <= bodyBounds.top + 2.dp,
        )
        assertTrue(
            "Tabletop bottom nav dock ($dockBounds) must sit below body ($bodyBounds)",
            dockBounds.top >= bodyBounds.bottom - 2.dp,
        )

        // All compact primary tabs render inside shell_pipboy_bottom_dock and switch destinations on click.
        val inBottomDock = hasAnyAncestor(hasTestTag("shell_pipboy_bottom_dock"))
        NavDestination.COMPACT_ITEMS.forEach { dest ->
            val _ = composeRule
                .onNode(inBottomDock and hasTestTag("nav_tab_${dest.testTagKey}"))
                .assertIsDisplayed()
        }

        val _ = composeRule
            .onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.MAP.testTagKey}"))
            .performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
        val _ = composeRule.onAllNodesWithTag("shell_pipboy_telemetry_bar").assertCountEquals(1)

        // Switching to WORLD keeps the bottom nav dock active while collapsing the header telemetry strip.
        val _ = composeRule
            .onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.WORLD.testTagKey}"))
            .performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selected)
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
    }

    @Test
    fun compactHeightWideTabletopPipBoyKeepsNavAndRestoresNonWorldTelemetryOnDemand() {
        RuntimeEnvironment.setQualifiers("w800dp-h480dp-land")
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            var selected by mutableStateOf(NavDestination.INVENTORY)
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 220, right = 800, bottom = 240),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                        val state = ShellChromeState(
                            title = selected.name,
                            subtitle = "Connected",
                            balance = "L$ 900",
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 800.dp,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                            layout = LayoutPacks.PIP_BOY,
                            look = LocalLinkpointLook.current,
                        )
                        PipBoyConsoleShell(state) {
                            Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                                Text("PipBoy compact-height wide tabletop body")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dock = composeRule.onNodeWithTag("shell_pipboy_bottom_dock")
            val body = composeRule.onNodeWithTag("pipboy_test_body")
            val toggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
            composeRule.onNodeWithTag("shell_pipboy_rail").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
            val _ = dock.assertIsDisplayed()
            val _ = toggle.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            val collapsedBody = body.getUnclippedBoundsInRoot()
            val originalDock = dock.getUnclippedBoundsInRoot()

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("shell_pipboy_telemetry_bar").assertCountEquals(1)
            val expandedBar = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
            val _ = composeRule.onNode(
                hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar")) and hasText("900"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            val expandedBody = body.getUnclippedBoundsInRoot()
            assertTrue("Expanded telemetry must not cover the body", expandedBar.bottom <= expandedBody.top + 1.dp)
            assertTrue("Expanded telemetry reserves temporary measured space", expandedBody.top > collapsedBody.top)
            assertEquals("Navigation dock stays fixed while telemetry is open", originalDock, dock.getUnclippedBoundsInRoot())
            val _ = dock.assertIsDisplayed()
            val inBottomDock = hasAnyAncestor(hasTestTag("shell_pipboy_bottom_dock"))
            NavDestination.COMPACT_ITEMS.forEach { dest ->
                val _ = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${dest.testTagKey}")).assertIsDisplayed()
            }

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            assertEquals("Closing telemetry restores the full body", collapsedBody, body.getUnclippedBoundsInRoot())

            val _ = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.MAP.testTagKey}")).performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.MAP, selected)
            val _ = toggle.assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()

            // The independently collapsed World overlay still uses its own toggle and nav remains.
            val _ = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.WORLD.testTagKey}")).performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, selected)
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            val _ = toggle.assertIsDisplayed()
            val _ = dock.assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun compactWorldPipBoyShell_skipsBodyRecompositionOnTelemetryUpdatesAndShowsLatestOnExpand() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(10.1f, 20.2f, 30.3f))
        val bodyCompositions = AtomicInteger(0)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 1,250",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                PipBoyConsoleShell(state) {
                    SideEffect { bodyCompositions.incrementAndGet() }
                    Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                        Text("PipBoy world body")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val baselineBodyCompositions = bodyCompositions.get()
        assertTrue("Expected initial PipBoy body composition", baselineBodyCompositions >= 1)

        // While compact World telemetry is collapsed, both sub-meter and whole-meter emissions
        // must not recompose the PipBoyConsoleShell body.
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(10.3f, 20.4f, 30.1f))
        composeRule.waitForIdle()
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(142.2f, 88.4f, 25.1f))
        composeRule.waitForIdle()
        assertEquals(
            "Hidden compact World telemetry must not recompose PipBoyConsoleShell body",
            baselineBodyCompositions,
            bodyCompositions.get(),
        )

        // Expanding telemetry immediately displays the latest StateFlow coordinates without waiting for another emission.
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar")) and hasText("142,88,25"),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val expandedBodyCompositions = bodyCompositions.get()

        // Sub-meter emissions with unchanged rounded coordinates must not recompose the shell body or alter display.
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(142.4f, 88.1f, 25.3f))
        composeRule.waitForIdle()
        assertEquals(
            "Sub-meter emissions with unchanged rounded coordinates must not recompose PipBoyConsoleShell body",
            expandedBodyCompositions,
            bodyCompositions.get(),
        )
        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar")) and hasText("142,88,25"),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Whole-meter emissions update the visible telemetry strip while still keeping the shell body unscoped from telemetry.
        setSessionFlow<Vec3?>(session, "_agentPosition", Vec3(201.0f, 115.0f, 40.0f))
        composeRule.waitForIdle()
        assertEquals(
            "Live coordinate updates in visible telemetry strip must not recompose PipBoyConsoleShell body",
            expandedBodyCompositions,
            bodyCompositions.get(),
        )
        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar")) and hasText("201,115,40"),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun compactHeightNarrowFlipPhone320dpPipBoyRestoresNonWorldTelemetryInTwoRowGrid() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128f, 64f, 25f))
            var selected by mutableStateOf(NavDestination.INVENTORY)

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalCrtEffectsEnabled provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                        val state = ShellChromeState(
                            title = selected.name,
                            subtitle = "Connected",
                            balance = "L$ 1,250",
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 320.dp,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                            layout = LayoutPacks.PIP_BOY,
                            look = LocalLinkpointLook.current,
                        )
                        PipBoyConsoleShell(state) {
                            Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                                Text("PipBoy flip-phone body")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
            val dock = composeRule.onNodeWithTag("shell_pipboy_bottom_dock")
            val body = composeRule.onNodeWithTag("pipboy_test_body")
            val toggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
            composeRule.onNodeWithTag("shell_pipboy_rail").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
            val _ = dock.assertIsDisplayed()
            val _ = toggle.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()

            // Verify single-line header keeps title and action icons within 320dp bounds without overlap.
            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val toggleBounds = toggle.getUnclippedBoundsInRoot()
            val soundBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val accountBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue("Header title slot must remain legible at 320dp", titleBounds.width > 0.dp)
            assertTrue("Title must not overlap telemetry toggle", titleBounds.right <= toggleBounds.left + 1.dp)
            assertTrue("Telemetry toggle must not overlap sound button", toggleBounds.right <= soundBounds.left + 1.dp)
            assertTrue("Header action icons must stay within 320dp root bounds", accountBounds.right <= rootBounds.right + 1.dp)

            val collapsedBody = body.getUnclippedBoundsInRoot()
            val originalDock = dock.getUnclippedBoundsInRoot()

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("shell_pipboy_telemetry_bar").assertCountEquals(1)
            val expandedBar = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
            val expandedBody = body.getUnclippedBoundsInRoot()
            assertTrue("Expanded telemetry must not cover the body", expandedBar.bottom <= expandedBody.top + 1.dp)
            assertTrue("Expanded telemetry reserves measured top-bar height", expandedBody.top > collapsedBody.top)
            assertEquals("Navigation dock stays fixed while telemetry is open", originalDock, dock.getUnclippedBoundsInRoot())

            val inTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val posNode = composeRule.onNode(inTelemetry and hasText("128,64,25"), useUnmergedTree = true)
            val linkNode = composeRule.onNode(inTelemetry and hasTestTag("shell_pipboy_link_gauge_bars"), useUnmergedTree = true)
            val balanceNode = composeRule.onNode(inTelemetry and hasText("1,250"), useUnmergedTree = true)
            val crtOnLabel = app.getString(R.string.shell_state_on)
            val crtNode = composeRule.onNode(inTelemetry and hasText(crtOnLabel), useUnmergedTree = true)
            val _ = posNode.assertIsDisplayed()
            val _ = linkNode.assertIsDisplayed()
            val _ = balanceNode.assertIsDisplayed()
            val _ = crtNode.assertIsDisplayed()
            assertTrue(
                "At 320dp width telemetry must use two-row grid (L$/CRT row below POS/LINK row)",
                balanceNode.getUnclippedBoundsInRoot().top >= posNode.getUnclippedBoundsInRoot().bottom - 1.dp,
            )

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            assertEquals("Collapsing telemetry restores original body bounds", collapsedBody, body.getUnclippedBoundsInRoot())

            // Switching to another non-World tab keeps toggle available; WORLD uses independent state.
            val inBottomDock = hasAnyAncestor(hasTestTag("shell_pipboy_bottom_dock"))
            val _ = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.MAP.testTagKey}")).performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.MAP, selected)
            val _ = toggle.assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()

            val _ = composeRule.onNode(inBottomDock and hasTestTag("nav_tab_${NavDestination.WORLD.testTagKey}")).performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, selected)
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            val _ = toggle.assertIsDisplayed()
            assertEquals("Navigation dock stays fixed on WORLD switch", originalDock, dock.getUnclippedBoundsInRoot())
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    fun compactHeightNarrowSplitPane480dpPipBoyRestoresNonWorldTelemetryInSingleRow() {
        RuntimeEnvironment.setQualifiers("w480dp-h480dp")
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(64f, 92f, 30f))
            var selected by mutableStateOf(NavDestination.CHAT)

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    val state = ShellChromeState(
                        title = selected.name,
                        subtitle = "Connected",
                        balance = "L$ 450",
                        isWide = false,
                        isCompactHeight = true,
                        viewportWidthDp = 480.dp,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { selected = it },
                        layout = LayoutPacks.PIP_BOY,
                        look = LocalLinkpointLook.current,
                    )
                    PipBoyConsoleShell(state) {
                        Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                            Text("PipBoy 480x480 split-pane body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dock = composeRule.onNodeWithTag("shell_pipboy_bottom_dock")
            val body = composeRule.onNodeWithTag("pipboy_test_body")
            val toggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
            composeRule.onNodeWithTag("shell_pipboy_rail").assertDoesNotExist()
            val _ = toggle.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            val collapsedBody = body.getUnclippedBoundsInRoot()
            val originalDock = dock.getUnclippedBoundsInRoot()

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithTag("shell_pipboy_telemetry_bar").assertCountEquals(1)
            val expandedBar = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
            val expandedBody = body.getUnclippedBoundsInRoot()
            assertTrue("Expanded telemetry must not cover the body", expandedBar.bottom <= expandedBody.top + 1.dp)
            assertTrue("Expanded telemetry reserves measured space", expandedBody.top > collapsedBody.top)
            assertEquals("Navigation dock stays fixed", originalDock, dock.getUnclippedBoundsInRoot())

            val inTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val posBounds = composeRule.onNode(inTelemetry and hasText("64,92,30"), useUnmergedTree = true).getUnclippedBoundsInRoot()
            val balanceBounds = composeRule.onNode(inTelemetry and hasText("450"), useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "At 480dp default font scale telemetry uses a single row",
                kotlin.math.abs((balanceBounds.top - posBounds.top).value) <= 6f,
            )

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            assertEquals("Collapsing telemetry restores original body bounds", collapsedBody, body.getUnclippedBoundsInRoot())
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    fun compactHeightNarrowFlipPhone320dpLargeFontScalePreservesHeaderBudgetAndTwoRowTelemetry() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    val state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "Connected",
                        balance = "L$ 2,500",
                        isWide = false,
                        isCompactHeight = true,
                        viewportWidthDp = 320.dp,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.INVENTORY,
                        onSelectDestination = {},
                        layout = LayoutPacks.PIP_BOY,
                        look = LocalLinkpointLook.current,
                    )
                    PipBoyConsoleShell(state) {
                        Box(Modifier.fillMaxSize().testTag("pipboy_test_body")) {
                            Text("PipBoy large font body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val toggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
            val _ = toggle.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val toggleBounds = toggle.getUnclippedBoundsInRoot()
            val soundBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val accountBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue("Header title slot stays visible at 320dp and 1.5x font scale", titleBounds.width > 0.dp)
            assertTrue("Title must not overlap telemetry toggle at 1.5x font scale", titleBounds.right <= toggleBounds.left + 1.dp)
            assertTrue("Toggle must not overlap sound icon at 1.5x font scale", toggleBounds.right <= soundBounds.left + 1.dp)
            assertTrue("Header actions must stay within 320dp root bounds at 1.5x font scale", accountBounds.right <= rootBounds.right + 1.dp)

            val _ = toggle.performClick()
            composeRule.waitForIdle()
            val expandedBar = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
            val expandedBody = composeRule.onNodeWithTag("pipboy_test_body").getUnclippedBoundsInRoot()
            assertTrue("Expanded telemetry at 1.5x font scale must stay above body", expandedBar.bottom <= expandedBody.top + 1.dp)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }
}
