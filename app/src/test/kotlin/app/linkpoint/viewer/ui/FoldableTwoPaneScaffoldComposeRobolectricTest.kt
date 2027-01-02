package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Dynamic foldable posture transition tests verifying that [FoldableTwoPaneScaffold],
 * [RootSplitCockpitContent], [NonWorldSplitHost], and [LoginScreen] preserve composition
 * identity, remembered state, focus, and fresh callbacks across `FLAT`, `WIDE_HORIZONTAL`,
 * `BOOK`, `TABLETOP`, and `sidePaneVisible` transitions.
 */
@RunWith(RobolectricTestRunner::class)
class FoldableTwoPaneScaffoldComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun foldableTwoPaneScaffold_usesComplementaryFallbackWeightsWhenHingeGeometryIsNull() {
        var splitMode by mutableStateOf(SplitCockpitMode.BOOK)
        // Edge hinge smaller than BOOK_MIN_PANE_WIDTH_DP (240dp) forces computeHingeSplitGeometry == null.
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 40, top = 0, right = 52, bottom = 768),
                isSeparating = true,
            ),
        )
        var observedLeadingSpanDp: Dp? = 999.dp

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        primaryWeight = 0.6f,
                        secondaryWeight = 0.4f,
                        primaryContent = { paneModifier ->
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            Box(paneModifier.testTag("fallback_primary_pane"))
                        },
                        secondaryContent = { paneModifier ->
                            Box(paneModifier.testTag("fallback_secondary_pane"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bookPrimary = composeRule.onNodeWithTag("fallback_primary_pane").getUnclippedBoundsInRoot()
        val bookSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val bookSecondary = composeRule.onNodeWithTag("fallback_secondary_pane").getUnclippedBoundsInRoot()
        val bookAvailableWidth = 1024f - bookSpacer.width.value
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp in BOOK fallback", observedLeadingSpanDp)
        assertEquals(bookAvailableWidth * 0.6f, bookPrimary.width.value, 2f)
        assertEquals(bookAvailableWidth * 0.4f, bookSecondary.width.value, 2f)

        // Edge hinge smaller than DEFAULT_MIN_PANE_SIZE_DP (120dp) forces TABLETOP fallback.
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 40, right = 1024, bottom = 52),
                isSeparating = true,
            )
            splitMode = SplitCockpitMode.TABLETOP
        }
        composeRule.waitForIdle()

        val tabletopPrimary = composeRule.onNodeWithTag("fallback_primary_pane").getUnclippedBoundsInRoot()
        val tabletopSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val tabletopSecondary = composeRule.onNodeWithTag("fallback_secondary_pane").getUnclippedBoundsInRoot()
        val tabletopAvailableHeight = 768f - tabletopSpacer.height.value
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp in TABLETOP fallback", observedLeadingSpanDp)
        assertEquals(tabletopAvailableHeight * 0.6f, tabletopPrimary.height.value, 2f)
        assertEquals(tabletopAvailableHeight * 0.4f, tabletopSecondary.height.value, 2f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun rootSplitCockpitContent_allocatesHalfSpanInFallbackBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.BOOK)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = null,
                isSeparating = true,
            ),
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val stubWorldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit =
                        remember {
                            { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            }
                        }
                    RootSplitCockpitContent(
                        host = app.host,
                        splitMode = splitMode,
                        currentPosture = posture,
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

        val bookWorld = composeRule.onNodeWithTag("stub_world_viewport").getUnclippedBoundsInRoot()
        val bookSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val bookDocked = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val bookAvailableWidth = 1024f - bookSpacer.width.value
        assertEquals(bookAvailableWidth * 0.5f, bookWorld.width.value, 2f)
        assertEquals(bookAvailableWidth * 0.5f, bookDocked.width.value, 2f)

        posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = null,
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.TABLETOP
        pumpFrames()

        val tabletopWorld = composeRule.onNodeWithTag("stub_world_viewport").getUnclippedBoundsInRoot()
        val tabletopSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val tabletopDocked = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val tabletopAvailableHeight = 768f - tabletopSpacer.height.value
        assertEquals(tabletopAvailableHeight * 0.5f, tabletopWorld.height.value, 2f)
        assertEquals(tabletopAvailableHeight * 0.5f, tabletopDocked.height.value, 2f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHost_allocates56To44SplitInFallbackBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var splitMode by mutableStateOf(SplitCockpitMode.BOOK)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = null,
                isSeparating = true,
            ),
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        pumpFrames()

        val bookPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val bookSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val bookSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val bookAvailableWidth = 1024f - bookSpacer.width.value
        assertEquals(bookAvailableWidth * NON_WORLD_SPLIT_PRIMARY_WEIGHT, bookPrimary.width.value, 2f)
        assertEquals(bookAvailableWidth * NON_WORLD_SPLIT_SECONDARY_WEIGHT, bookSecondary.width.value, 2f)

        posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = null,
            isSeparating = true,
        )
        splitMode = SplitCockpitMode.TABLETOP
        pumpFrames()

        val tabletopPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val tabletopSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val totalPaneHeight = tabletopPrimary.height.value + tabletopSecondary.height.value
        assertEquals(totalPaneHeight * NON_WORLD_SPLIT_PRIMARY_WEIGHT, tabletopPrimary.height.value, 2f)
        assertEquals(totalPaneHeight * NON_WORLD_SPLIT_SECONDARY_WEIGHT, tabletopSecondary.height.value, 2f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_collapsedTabletopFillsHeightAboveToggleBarAndPreservesState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var sidePaneVisible by mutableStateOf(true)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        var observedLeadingSpanDp: Dp? = null

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        val token = remember { Any() }
                        var clicks by remember { mutableIntStateOf(0) }
                        primaryTokens += token
                        observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                        DisposableEffect(Unit) {
                            onDispose { primaryDisposals++ }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("collapsed_tabletop_primary_box")
                                .clickable { clicks++ },
                        ) {
                            Text("clicks:$clicks", modifier = Modifier.testTag("collapsed_tabletop_primary_count"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        val initialToken = primaryTokens.first()
        val _ = composeRule.onNodeWithTag("collapsed_tabletop_primary_box").performClick()
        pumpFrames()
        val _ = composeRule
            .onNodeWithTag("collapsed_tabletop_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Expanded hinge-aligned TABLETOP: primary stops at hinge (390dp) and spacer is visible.
        val expandedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        assertNotNull("Expected non-null LocalFoldableLeadingPaneSpanDp when TABLETOP expanded", observedLeadingSpanDp)
        assertEquals(390f, observedLeadingSpanDp!!.value, 2f)
        assertEquals(390f, expandedPrimary.height.value, 2f)

        // Collapse side pane: primary expands above the 48dp toggle bar with no spacer or blank lower half.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()

        assertTrue(
            "Expected secondary pane omitted when collapsed in TABLETOP",
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected posture_hinge_spacer omitted when collapsed in TABLETOP",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp when TABLETOP collapsed", observedLeadingSpanDp)

        val collapsedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val collapsedToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(48f, collapsedToggle.height.value, 1f)
        assertEquals(800f, collapsedToggle.bottom.value, 2f)
        assertEquals(collapsedToggle.top.value, collapsedPrimary.bottom.value, 2f)
        assertEquals(800f - 48f, collapsedPrimary.height.value, 2f)
        val _ = composeRule
            .onNodeWithTag("collapsed_tabletop_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Re-expand side pane: hinge-aligned split returns without disposing primary slot.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()

        val reExpandedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()
        assertNotNull("Expected non-null LocalFoldableLeadingPaneSpanDp after re-expanding", observedLeadingSpanDp)
        assertEquals(390f, reExpandedPrimary.height.value, 2f)
        assertEquals("Primary slot should never dispose across TABLETOP collapse/expand", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun foldableTwoPaneScaffold_portraitStackedUsesVerticalColumnWithoutHingeSpacerAndPreservesState() {
        var splitMode by mutableStateOf(SplitCockpitMode.PORTRAIT_STACKED)
        var showSecondary by mutableStateOf(true)
        var primaryDisposals = 0
        var secondaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 660f,
                        containerHeightPx = 1024f,
                        showSecondary = showSecondary,
                        primaryWeight = 0.56f,
                        secondaryWeight = 0.44f,
                        trailingTabletopBar = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("portrait_stacked_bottom_toggle_bar"),
                            )
                        },
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            primaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(
                                modifier = paneModifier
                                    .testTag("portrait_stacked_primary")
                                    .clickable { clicks++ },
                            ) {
                                Text("primary:$clicks", modifier = Modifier.testTag("portrait_stacked_primary_count"))
                            }
                        },
                        secondaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            secondaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { secondaryDisposals++ }
                            }
                            Box(
                                modifier = paneModifier
                                    .testTag("portrait_stacked_secondary")
                                    .clickable { clicks++ },
                            ) {
                                Text("secondary:$clicks", modifier = Modifier.testTag("portrait_stacked_secondary_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialPrimaryToken = primaryTokens.first()
        val initialSecondaryToken = secondaryTokens.first()

        // Verify vertical stacking, full width, and absence of foldable posture_hinge_spacer
        val primaryBounds = composeRule.onNodeWithTag("portrait_stacked_primary").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("portrait_stacked_secondary").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected secondary pane stacked below primary in PORTRAIT_STACKED",
            secondaryBounds.top >= primaryBounds.bottom - 2.dp,
        )
        assertEquals(primaryBounds.width.value, secondaryBounds.width.value, 2f)
        assertTrue(
            "PORTRAIT_STACKED must not render posture_hinge_spacer",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )

        val _ = composeRule.onNodeWithTag("portrait_stacked_primary").performClick()
        val _ = composeRule.onNodeWithTag("portrait_stacked_secondary").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("portrait_stacked_primary_count", useUnmergedTree = true).assertTextEquals("primary:1")
        val _ = composeRule.onNodeWithTag("portrait_stacked_secondary_count", useUnmergedTree = true).assertTextEquals("secondary:1")

        // Transition PORTRAIT_STACKED -> WIDE_HORIZONTAL preserves slot identity and click state
        composeRule.runOnIdle {
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL
        }
        composeRule.waitForIdle()
        val widePrimaryBounds = composeRule.onNodeWithTag("portrait_stacked_primary").getUnclippedBoundsInRoot()
        val wideSecondaryBounds = composeRule.onNodeWithTag("portrait_stacked_secondary").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected side-by-side panes after transitioning to WIDE_HORIZONTAL",
            wideSecondaryBounds.left >= widePrimaryBounds.right - 2.dp,
        )
        val _ = composeRule.onNodeWithTag("portrait_stacked_primary_count", useUnmergedTree = true).assertTextEquals("primary:1")
        val _ = composeRule.onNodeWithTag("portrait_stacked_secondary_count", useUnmergedTree = true).assertTextEquals("secondary:1")

        // Transition back to PORTRAIT_STACKED and collapse secondary pane
        composeRule.runOnIdle {
            splitMode = SplitCockpitMode.PORTRAIT_STACKED
            showSecondary = false
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("portrait_stacked_secondary").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("portrait_stacked_primary_count", useUnmergedTree = true).assertTextEquals("primary:1")

        assertEquals("Primary slot should never be disposed across PORTRAIT_STACKED transitions", 0, primaryDisposals)
        assertEquals("Secondary slot should only dispose when collapsed", 1, secondaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialPrimaryToken, token)
        }
        for (token in secondaryTokens) {
            assertSame(initialSecondaryToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_compactVerticalStackPreservesSlotsAndSpacingAcrossTransitions() {
        var splitMode by mutableStateOf(SplitCockpitMode.NONE)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var primaryDisposals = 0
        var secondaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()
        val observedModes = mutableListOf<SplitCockpitMode>()

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        showSecondary = true,
                        primaryWeight = 1.05f,
                        secondaryWeight = 0.95f,
                        stackVerticallyWhenCompact = true,
                        compactVerticalSpacing = 12.dp,
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            primaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            val capturedMode = splitMode
                            val slotModifier = if (capturedMode == SplitCockpitMode.NONE) {
                                paneModifier.height(180.dp)
                            } else {
                                paneModifier
                            }
                            Box(
                                modifier = slotModifier
                                    .testTag("compact_stack_primary")
                                    .clickable {
                                        clicks++
                                        observedModes += capturedMode
                                    },
                            ) {
                                Text("primary:$clicks", modifier = Modifier.testTag("compact_stack_primary_count"))
                            }
                        },
                        secondaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            secondaryTokens += token
                            DisposableEffect(Unit) {
                                onDispose { secondaryDisposals++ }
                            }
                            Box(
                                modifier = paneModifier
                                    .testTag("compact_stack_secondary")
                                    .clickable { clicks++ },
                            ) {
                                Text("secondary:$clicks", modifier = Modifier.testTag("compact_stack_secondary_count"))
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialPrimaryToken = primaryTokens.first()
        val initialSecondaryToken = secondaryTokens.first()

        // Compact vertical stack: primary above secondary with configured 12dp gap and no hinge spacer.
        val compactPrimaryBounds = composeRule.onNodeWithTag("compact_stack_primary").getUnclippedBoundsInRoot()
        val compactSecondaryBounds = composeRule.onNodeWithTag("compact_stack_secondary").getUnclippedBoundsInRoot()
        assertEquals(180f, compactPrimaryBounds.height.value, 1f)
        assertEquals(12f, (compactSecondaryBounds.top - compactPrimaryBounds.bottom).value, 1f)
        assertEquals(600f, compactPrimaryBounds.width.value, 1f)
        assertEquals(600f, compactSecondaryBounds.width.value, 1f)
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())

        val _ = composeRule.onNodeWithTag("compact_stack_primary").performClick()
        val _ = composeRule.onNodeWithTag("compact_stack_secondary").performClick()
        composeRule.waitForIdle()

        // Transition NONE -> WIDE_HORIZONTAL -> BOOK -> TABLETOP -> NONE
        composeRule.runOnIdle {
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("compact_stack_primary").performClick()
        val _ = composeRule.onNodeWithTag("compact_stack_secondary").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 290, top = 0, right = 310, bottom = 800),
                isSeparating = true,
            )
            splitMode = SplitCockpitMode.BOOK
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_stack_primary").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
                isSeparating = true,
            )
            splitMode = SplitCockpitMode.TABLETOP
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_stack_primary").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            posture = WindowPostureState.FLAT
            splitMode = SplitCockpitMode.NONE
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule
            .onNodeWithTag("compact_stack_primary_count", useUnmergedTree = true)
            .assertTextEquals("primary:4")
        val _ = composeRule
            .onNodeWithTag("compact_stack_secondary_count", useUnmergedTree = true)
            .assertTextEquals("secondary:2")
        assertEquals(0, primaryDisposals)
        assertEquals(0, secondaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialPrimaryToken, token)
        }
        for (token in secondaryTokens) {
            assertSame(initialSecondaryToken, token)
        }
        assertEquals(
            listOf(
                SplitCockpitMode.NONE,
                SplitCockpitMode.WIDE_HORIZONTAL,
                SplitCockpitMode.BOOK,
                SplitCockpitMode.TABLETOP,
            ),
            observedModes,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_keepsCompactHeightLayoutClassAndHingeBoundsInCollapsedTabletop() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var showSecondary by mutableStateOf(true)
        var observedPrimaryClass: WindowLayoutClass? = null
        var observedSecondaryClass: WindowLayoutClass? = null
        var observedLeadingSpanDp: Dp? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        showSecondary = showSecondary,
                        trailingTabletopBar = if (showSecondary) {
                            null
                        } else {
                            { Box(Modifier.fillMaxWidth().height(48.dp).testTag("stub_toggle_bar")) }
                        },
                        primaryContent = { paneModifier ->
                            observedPrimaryClass = LocalWindowLayoutClass.current
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            Box(paneModifier.testTag("scoped_primary"))
                        },
                        secondaryContent = { paneModifier ->
                            observedSecondaryClass = LocalWindowLayoutClass.current
                            Box(paneModifier.testTag("scoped_secondary"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expandedPrimary = requireNotNull(observedPrimaryClass)
        val expandedSecondary = requireNotNull(observedSecondaryClass)
        assertTrue("Expected primary tabletop pane to report isCompactHeight", expandedPrimary.isCompactHeight)
        assertTrue("Expected secondary tabletop pane to report isCompactHeight", expandedSecondary.isCompactHeight)
        assertEquals(390f, expandedPrimary.heightDp, 1f)
        assertEquals(390f, expandedSecondary.heightDp, 1f)
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1f)
        assertFalse(expandedPrimary.supportsTwoPaneForContainer(600.dp))
        assertFalse(expandedSecondary.supportsTwoPaneForContainer(600.dp))
        assertFalse(expandedPrimary.canUseInternalTwoPaneSplit(600.dp))

        // Collapsing secondary keeps the primary pane pinned above the horizontal hinge with upper-pane heightDp.
        composeRule.runOnIdle { showSecondary = false }
        composeRule.waitForIdle()
        val collapsedPrimary = requireNotNull(observedPrimaryClass)
        assertTrue("Expected collapsed tabletop primary pane to keep compact height", collapsedPrimary.isCompactHeight)
        assertEquals(390f, collapsedPrimary.heightDp, 1f)
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1f)
        assertFalse(collapsedPrimary.supportsTwoPaneForContainer(600.dp))
        assertFalse(collapsedPrimary.canUseInternalTwoPaneSplit(600.dp))

        val primaryBounds = composeRule.onNodeWithTag("scoped_primary").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val toggleBarBounds = composeRule.onNodeWithTag("stub_toggle_bar").getUnclippedBoundsInRoot()
        assertEquals(0f, primaryBounds.top.value, 1f)
        assertEquals(390f, primaryBounds.bottom.value, 1f)
        assertEquals(390f, hingeBounds.top.value, 1f)
        assertEquals(410f, hingeBounds.bottom.value, 1f)
        assertTrue(
            "Expected collapsed tabletop restore bar (${toggleBarBounds.top}) below hinge (${hingeBounds.bottom})",
            toggleBarBounds.top >= hingeBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun foldableTwoPaneScaffold_preservesNonCompactHeightOnFlatTabletEvenWhenContainerHeightShrinks() {
        var containerHeightPx by mutableFloatStateOf(768f)
        var observedPrimaryClass: WindowLayoutClass? = null
        var observedSecondaryClass: WindowLayoutClass? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowLayoutClass provides classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = containerHeightPx,
                        primaryContent = { paneModifier ->
                            observedPrimaryClass = LocalWindowLayoutClass.current
                            Box(paneModifier.testTag("flat_primary"))
                        },
                        secondaryContent = { paneModifier ->
                            observedSecondaryClass = LocalWindowLayoutClass.current
                            Box(paneModifier.testTag("flat_secondary"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val initialPrimary = requireNotNull(observedPrimaryClass)
        val initialSecondary = requireNotNull(observedSecondaryClass)
        assertFalse(initialPrimary.isCompactHeight)
        assertFalse(initialSecondary.isCompactHeight)
        assertTrue(initialPrimary.supportsTwoPaneForContainer(600.dp))

        // Simulate IME shrinking container height below 480dp on a flat tablet.
        composeRule.runOnIdle { containerHeightPx = 360f }
        composeRule.waitForIdle()
        val imePrimary = requireNotNull(observedPrimaryClass)
        val imeSecondary = requireNotNull(observedSecondaryClass)
        assertFalse("Flat tablet primary pane must stay non-compact when IME shrinks container", imePrimary.isCompactHeight)
        assertFalse("Flat tablet secondary pane must stay non-compact when IME shrinks container", imeSecondary.isCompactHeight)
        assertTrue(imePrimary.supportsTwoPaneForContainer(600.dp))
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_tabletopRadarAndMapUseSingleCompactBarWithInlineCollapse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var destination by mutableStateOf(NavDestination.MAP)
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = destination,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tabletop_compact_primary"))
                    }
                }
            }
        }
        pumpFrames()

        // MAP secondary pane routes directly to compact single-bar PersistentRadarMapPane (RADAR mode) without outer detail chrome.
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertExists()
        val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertExists()
        assertTrue(
            "Expected no redundant non_world_detail_summary in compact TABLETOP MAP pane",
            composeRule.onAllNodesWithTag("non_world_detail_summary").fetchSemanticsNodes().isEmpty(),
        )
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertTrue(toggleBounds.height.value >= 48f - 1f)
        assertTrue(toggleBounds.width.value >= 48f - 1f)
        assertTrue(toggleBounds.top.value >= secondaryBounds.top.value - 1f)
        assertTrue(toggleBounds.bottom.value <= secondaryBounds.bottom.value + 1f)

        // RADAR secondary pane also routes directly to compact single-bar PersistentRadarMapPane (MAP mode) without outer detail chrome.
        destination = NavDestination.RADAR
        pumpFrames()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertExists()
        val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertExists()
        assertTrue(
            "Expected no redundant non_world_detail_summary in compact TABLETOP RADAR pane",
            composeRule.onAllNodesWithTag("non_world_detail_summary").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun foldableTwoPaneScaffold_portraitStackedPropagatesPaneHeightsAndPreventsThreePaneNesting() {
        var showSecondary by mutableStateOf(true)
        var containerHeightPx by mutableFloatStateOf(1024f)
        var observedPrimaryClass: WindowLayoutClass? = null
        var observedSecondaryClass: WindowLayoutClass? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowLayoutClass provides classifyWindowLayout(768f, 1024f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 768f,
                        containerHeightPx = containerHeightPx,
                        showSecondary = showSecondary,
                        primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
                        secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
                        trailingTabletopBar = { Box(Modifier.fillMaxWidth().height(48.dp).testTag("stub_toggle_bar")) },
                        primaryContent = { paneModifier ->
                            observedPrimaryClass = LocalWindowLayoutClass.current
                            Box(paneModifier.testTag("portrait_stacked_height_primary"))
                        },
                        secondaryContent = { paneModifier ->
                            observedSecondaryClass = LocalWindowLayoutClass.current
                            Box(paneModifier.testTag("portrait_stacked_height_secondary"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expandedPrimary = requireNotNull(observedPrimaryClass)
        val expandedSecondary = requireNotNull(observedSecondaryClass)
        val expectedAvailable = 1024f - TRAILING_TABLETOP_BAR_HEIGHT_DP - 1f
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT, expandedPrimary.heightDp, 1f)
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT, expandedSecondary.heightDp, 1f)
        assertEquals(768f, expandedPrimary.widthDp, 1f)
        assertEquals(768f, expandedSecondary.widthDp, 1f)
        assertFalse(expandedPrimary.isCompactHeight)
        assertTrue("Expected lower PORTRAIT_STACKED pane (< 480dp) to report isCompactHeight", expandedSecondary.isCompactHeight)

        // Simulating IME shrinking live containerHeightPx must not alter structural pane height classification.
        composeRule.runOnIdle { containerHeightPx = 500f }
        composeRule.waitForIdle()
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT, requireNotNull(observedPrimaryClass).heightDp, 1f)
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT, requireNotNull(observedSecondaryClass).heightDp, 1f)

        // Collapsing secondary restores full structural window height in primary pane.
        composeRule.runOnIdle { showSecondary = false }
        composeRule.waitForIdle()
        val collapsedPrimary = requireNotNull(observedPrimaryClass)
        assertEquals(1024f, collapsedPrimary.heightDp, 1f)
        assertFalse(collapsedPrimary.isCompactHeight)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun nonWorldSplitHost_portraitStackedMapScreenPreventsLShapedThreePaneNesting() {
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
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowLayoutClass provides classifyWindowLayout(768f, 1024f, WindowPostureState.FLAT),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.MAP,
                        splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 768f,
                        containerHeightPx = 1024f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                        selectionState = selectionState,
                    ) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        pumpFrames(6)

        assertTrue(selectionState.isSplitSecondaryPaneVisible)
        assertFalse(selectionState.isSplitDetailPaneActive)
        val _ = composeRule.onNodeWithTag("map_portrait_footer").assertIsDisplayed()
        composeRule.onNodeWithTag("map_inspector_scroll").assertDoesNotExist()

        composeRule.runOnUiThread { sidePaneVisible = false }
        pumpFrames(6)

        assertFalse(selectionState.isSplitSecondaryPaneVisible)
        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun placesDrawer_enablesCompactHeightHandlingInTabletopAndPortraitStackedPanes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.openPlacesDrawer(PlacesTab.DESTINATIONS)

        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        var posture by mutableStateOf(tabletopPosture)
        var showSecondary by mutableStateOf(true)
        var windowClass by mutableStateOf(classifyWindowLayout(600f, 800f, tabletopPosture))

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides windowClass,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = windowClass.widthDp,
                        containerHeightPx = windowClass.heightDp,
                        showSecondary = showSecondary,
                        primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
                        secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
                        trailingTabletopBar = if (showSecondary) null else ({ Box(Modifier.fillMaxWidth().height(48.dp)) }),
                        primaryContent = { paneModifier ->
                            Box(paneModifier) {
                                PlacesDrawer(
                                    host = host,
                                    onDismiss = {},
                                    embeddedInSheet = true,
                                )
                            }
                        },
                        secondaryContent = { paneModifier ->
                            Box(paneModifier.testTag("places_compact_secondary_stub"))
                        },
                    )
                }
            }
        }
        pumpFrames(6)

        // In TABLETOP (390dp pane height -> isCompactHeight = true), Destinations hides headerContent (including reconnecting banner).
        val _ = composeRule.onNodeWithTag("places_destinations_pane").assertExists()
        assertTrue(
            "Expected PlacesDrawer Destinations header to collapse when TABLETOP pane isCompactHeight=true",
            composeRule.onAllNodesWithTag("places_reconnecting_banner").fetchSemanticsNodes().isEmpty(),
        )

        // In PORTRAIT_STACKED (800dp * 0.56 = 447dp -> isCompactHeight = true), PlacesDrawer also stays compact.
        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
            splitMode = SplitCockpitMode.PORTRAIT_STACKED
            windowClass = classifyWindowLayout(600f, 800f, WindowPostureState.FLAT)
        }
        pumpFrames(6)
        assertTrue(
            "Expected PlacesDrawer Destinations header to collapse when PORTRAIT_STACKED pane isCompactHeight=true",
            composeRule.onAllNodesWithTag("places_reconnecting_banner").fetchSemanticsNodes().isEmpty(),
        )

        // Collapsing secondary restores full 800dp non-compact height and shows the Destinations header banner.
        composeRule.runOnUiThread { showSecondary = false }
        pumpFrames(6)
        val _ = composeRule.onNodeWithTag("places_reconnecting_banner").assertExists()
        host.closePlacesDrawer()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun foldableTwoPaneScaffold_rtlBookWithStartRailAlignsHingeSpacerAndPrimaryPane() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 416, top = 0, right = 424, bottom = 768),
            isSeparating = true,
        )
        var observedLeadingSpanDp: Dp? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    // Simulate 840dp window with 80dp start rail (physical right [760, 840]) and
                    // 760dp split container at physical left (origin.x == 0f).
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .width(80.dp)
                                .fillMaxHeight()
                                .testTag("rtl_start_rail"),
                        )
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.BOOK,
                            posture = bookPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 760f,
                            containerHeightPx = 768f,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            primaryContent = { paneModifier ->
                                observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                                Box(paneModifier.testTag("rtl_rail_primary_pane"))
                            },
                            secondaryContent = { paneModifier ->
                                Box(paneModifier.testTag("rtl_rail_secondary_pane"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("rtl_start_rail").getUnclippedBoundsInRoot()
        val primaryBounds = composeRule.onNodeWithTag("rtl_rail_primary_pane").getUnclippedBoundsInRoot()
        val spacerBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("rtl_rail_secondary_pane").getUnclippedBoundsInRoot()

        assertEquals(760f, railBounds.left.value, 1f)
        assertEquals(840f, railBounds.right.value, 1f)
        assertEquals(424f, primaryBounds.left.value, 1f)
        assertEquals(760f, primaryBounds.right.value, 1f)
        assertEquals(336f, primaryBounds.width.value, 1f)
        assertEquals(416f, spacerBounds.left.value, 1f)
        assertEquals(424f, spacerBounds.right.value, 1f)
        assertEquals(0f, secondaryBounds.left.value, 1f)
        assertEquals(416f, secondaryBounds.right.value, 1f)
        assertEquals(416f, secondaryBounds.width.value, 1f)
        assertNotNull(observedLeadingSpanDp)
        assertEquals(primaryBounds.width.value, observedLeadingSpanDp!!.value, 1f)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun foldableTwoPaneScaffold_rtlBookOffCenterHingeAlignsSpacerLeadingSpanAndPreservesSlots() {
        val offCenterBookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 280, top = 0, right = 300, bottom = 768),
            isSeparating = true,
        )
        var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        var observedLeadingSpanDp: Dp? = null
        var primaryDisposals = 0
        var secondaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        val secondaryTokens = mutableListOf<Any>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalWindowPosture provides offCenterBookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.BOOK,
                        posture = offCenterBookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 840f,
                        containerHeightPx = 768f,
                        primaryContent = { paneModifier ->
                            primaryTokens += remember { Any() }
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            Box(paneModifier.testTag("offcenter_primary_pane"))
                        },
                        secondaryContent = { paneModifier ->
                            secondaryTokens += remember { Any() }
                            DisposableEffect(Unit) {
                                onDispose { secondaryDisposals++ }
                            }
                            Box(paneModifier.testTag("offcenter_secondary_pane"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialPrimaryToken = primaryTokens.first()
        val initialSecondaryToken = secondaryTokens.first()

        // In RTL with hinge [280, 300], primary occupies physical right [300, 840] (540dp wide),
        // hinge spacer covers [280, 300], and secondary occupies physical left [0, 280] (280dp wide).
        val rtlPrimary = composeRule.onNodeWithTag("offcenter_primary_pane").getUnclippedBoundsInRoot()
        val rtlSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val rtlSecondary = composeRule.onNodeWithTag("offcenter_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(280f, rtlSpacer.left.value, 1f)
        assertEquals(300f, rtlSpacer.right.value, 1f)
        assertEquals(300f, rtlPrimary.left.value, 1f)
        assertEquals(840f, rtlPrimary.right.value, 1f)
        assertEquals(540f, rtlPrimary.width.value, 1f)
        assertEquals(0f, rtlSecondary.left.value, 1f)
        assertEquals(280f, rtlSecondary.right.value, 1f)
        assertEquals(280f, rtlSecondary.width.value, 1f)
        assertNotNull(observedLeadingSpanDp)
        assertEquals(rtlPrimary.width.value, observedLeadingSpanDp!!.value, 1f)

        // Switching to LTR aligns primary to physical left [0, 280] while keeping hinge spacer at [280, 300]
        // and preserving movable slot identity.
        composeRule.runOnIdle {
            layoutDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()

        val ltrPrimary = composeRule.onNodeWithTag("offcenter_primary_pane").getUnclippedBoundsInRoot()
        val ltrSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val ltrSecondary = composeRule.onNodeWithTag("offcenter_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(280f, ltrSpacer.left.value, 1f)
        assertEquals(300f, ltrSpacer.right.value, 1f)
        assertEquals(0f, ltrPrimary.left.value, 1f)
        assertEquals(280f, ltrPrimary.right.value, 1f)
        assertEquals(300f, ltrSecondary.left.value, 1f)
        assertEquals(840f, ltrSecondary.right.value, 1f)
        assertEquals(ltrPrimary.width.value, observedLeadingSpanDp!!.value, 1f)
        assertEquals(0, primaryDisposals)
        assertEquals(0, secondaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialPrimaryToken, token)
        }
        for (token in secondaryTokens) {
            assertSame(initialSecondaryToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_narrowTabletopExcludesBottomChromeAndStaysStableOnImeShrinkage() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(720f)
        var observedPrimaryClass: WindowLayoutClass? = null
        var observedSecondaryClass: WindowLayoutClass? = null
        var observedLeadingSpanDp: Dp? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = containerHeightPx,
                            bottomChromeHeightDp = 80.dp,
                            primaryContent = { paneModifier ->
                                observedPrimaryClass = LocalWindowLayoutClass.current
                                observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                                Box(paneModifier.testTag("narrow_tabletop_primary"))
                            },
                            secondaryContent = { paneModifier ->
                                observedSecondaryClass = LocalWindowLayoutClass.current
                                Box(paneModifier.testTag("narrow_tabletop_secondary"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialPrimary = requireNotNull(observedPrimaryClass)
        val initialSecondary = requireNotNull(observedSecondaryClass)
        assertEquals(390f, initialPrimary.heightDp, 1f)
        assertEquals(310f, initialSecondary.heightDp, 1f)
        assertTrue(initialPrimary.isCompactHeight)
        assertTrue(initialSecondary.isCompactHeight)
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1f)

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val initialPrimaryBounds = composeRule.onNodeWithTag("narrow_tabletop_primary").getUnclippedBoundsInRoot()
        val initialSecondaryBounds = composeRule.onNodeWithTag("narrow_tabletop_secondary").getUnclippedBoundsInRoot()
        assertEquals(390f, initialSpacer.top.value, 1f)
        assertEquals(410f, initialSpacer.bottom.value, 1f)
        assertEquals(0f, initialPrimaryBounds.top.value, 1f)
        assertEquals(390f, initialPrimaryBounds.bottom.value, 1f)
        assertEquals(410f, initialSecondaryBounds.top.value, 1f)
        assertEquals(720f, initialSecondaryBounds.bottom.value, 1f)

        // Simulate IME shrinking live containerHeightPx from 720f to 460f:
        // structural pane classes, LocalFoldableLeadingPaneSpanDp, and laid-out hinge spacer stay pinned to [390, 410].
        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()
        val imePrimary = requireNotNull(observedPrimaryClass)
        val imeSecondary = requireNotNull(observedSecondaryClass)
        assertEquals(390f, imePrimary.heightDp, 1f)
        assertEquals(310f, imeSecondary.heightDp, 1f)
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1f)

        val imeSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val imePrimaryBounds = composeRule.onNodeWithTag("narrow_tabletop_primary").getUnclippedBoundsInRoot()
        val imeSecondaryBounds = composeRule.onNodeWithTag("narrow_tabletop_secondary").getUnclippedBoundsInRoot()
        assertEquals(390f, imeSpacer.top.value, 1f)
        assertEquals(410f, imeSpacer.bottom.value, 1f)
        assertEquals(0f, imePrimaryBounds.top.value, 1f)
        assertEquals(390f, imePrimaryBounds.bottom.value, 1f)
        assertEquals(410f, imeSecondaryBounds.top.value, 1f)
        assertEquals(460f, imeSecondaryBounds.bottom.value, 1f)

        // IME intersecting the hinge must clip the spacer, not pull it above the physical fold.
        composeRule.runOnIdle { containerHeightPx = 400f }
        composeRule.waitForIdle()
        val partialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val partialPrimaryBounds = composeRule.onNodeWithTag("narrow_tabletop_primary").getUnclippedBoundsInRoot()
        assertEquals(390f, partialPrimaryBounds.bottom.value, 1f)
        assertEquals(390f, partialSpacer.top.value, 1f)
        assertEquals(400f, partialSpacer.bottom.value, 1f)

        // When the keyboard covers the entire hinge, all visible space belongs to the
        // primary pane. Keep structural classification and restore the spacer on close.
        composeRule.runOnIdle { containerHeightPx = 300f }
        composeRule.waitForIdle()
        val extremePrimaryBounds = composeRule.onNodeWithTag("narrow_tabletop_primary").getUnclippedBoundsInRoot()
        assertEquals(300f, extremePrimaryBounds.bottom.value, 1f)
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertEquals(390f, requireNotNull(observedLeadingSpanDp).value, 1f)

        composeRule.runOnIdle { containerHeightPx = 720f }
        composeRule.waitForIdle()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_tabletopFormOnlyFallbackStaysSplitOnImeShrinkage() {
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
                isSeparating = true,
            ),
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var primaryDisposals = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = posture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = containerHeightPx,
                            tabletopFallbackPrimaryWeight = 0.45f,
                            tabletopFallbackSecondaryWeight = 0.55f,
                            fallbackToSinglePaneInTabletopWithoutHinge = true,
                            primaryContent = { paneModifier ->
                                DisposableEffect(Unit) {
                                    onDispose { primaryDisposals++ }
                                }
                                Box(paneModifier.testTag("form_only_primary"))
                            },
                            secondaryContent = { paneModifier ->
                                Box(paneModifier.testTag("form_only_secondary"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, initialSpacer.top.value, 1f)
        assertEquals(410f, initialSpacer.bottom.value, 1f)
        val _ = composeRule.onNodeWithTag("form_only_secondary").assertExists()

        // Shrinking live height for IME must NOT collapse tabletop form-only mode to renderSinglePane().
        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()
        val imeSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, imeSpacer.top.value, 1f)
        assertEquals(410f, imeSpacer.bottom.value, 1f)
        val _ = composeRule.onNodeWithTag("form_only_secondary").assertExists()
        assertEquals(0, primaryDisposals)

        // Removing hinge bounds genuinely has no structural hinge and still falls back to single-pane.
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = null,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("form_only_secondary").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("form_only_primary").assertExists()
        assertEquals(0, primaryDisposals)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_tabletopImeShrinkageHidesTrailingTabletopBarAndRestoresOnClose() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = containerHeightPx,
                            trailingTabletopBar = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("tabletop_trailing_bar"),
                                )
                            },
                            primaryContent = { paneModifier ->
                                Box(paneModifier.testTag("trailing_bar_primary"))
                            },
                            secondaryContent = { paneModifier ->
                                Box(paneModifier.testTag("trailing_bar_secondary"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val initialSecondary = composeRule.onNodeWithTag("trailing_bar_secondary").getUnclippedBoundsInRoot()
        assertEquals(390f, initialSpacer.top.value, 1f)
        assertEquals(410f, initialSpacer.bottom.value, 1f)
        val _ = composeRule.onNodeWithTag("tabletop_trailing_bar").assertIsDisplayed()
        assertEquals(751f, initialSecondary.bottom.value, 2f)

        // IME shrinks containerHeightPx to 460dp: hinge stays pinned at [390, 410] and
        // trailingTabletopBar is suppressed so lower pane keeps the full 50dp above the keyboard.
        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()
        val imeSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val imeSecondary = composeRule.onNodeWithTag("trailing_bar_secondary").getUnclippedBoundsInRoot()
        assertEquals(390f, imeSpacer.top.value, 1f)
        assertEquals(410f, imeSpacer.bottom.value, 1f)
        assertEquals(410f, imeSecondary.top.value, 1f)
        assertEquals(460f, imeSecondary.bottom.value, 1f)
        assertTrue(
            "Expected trailingTabletopBar to hide when IME constrains lower-pane height",
            composeRule.onAllNodesWithTag("tabletop_trailing_bar").fetchSemanticsNodes().isEmpty(),
        )

        // Closing IME restores trailingTabletopBar while keeping hinge aligned.
        composeRule.runOnIdle { containerHeightPx = 800f }
        composeRule.waitForIdle()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
        val _ = composeRule.onNodeWithTag("tabletop_trailing_bar").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_tabletopImeShrinkageKeepsHingeAlignedAndPreservesSlots() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var primaryDisposals = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.MORE,
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = containerHeightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                        ) {
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(Modifier.fillMaxSize().testTag("non_world_ime_primary_content"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, initialSpacer.top.value, 1f)
        assertEquals(410f, initialSpacer.bottom.value, 1f)

        // Simulate IME shrinking container height to 460dp: hinge stays pinned at [390, 410]
        // and lower pane spans [410, 460] without disposing primary content.
        containerHeightPx = 460f
        pumpFrames()

        val imeSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val imePrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val imeSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(390f, imeSpacer.top.value, 1f)
        assertEquals(410f, imeSpacer.bottom.value, 1f)
        assertEquals(390f, imePrimary.bottom.value, 1f)
        assertEquals(410f, imeSecondary.top.value, 1f)
        assertEquals(460f, imeSecondary.bottom.value, 1f)
        assertEquals(0, primaryDisposals)

        // Closing IME keeps hinge aligned and preserves primary slot identity.
        containerHeightPx = 800f
        pumpFrames()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
        assertEquals(0, primaryDisposals)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_collapsedTabletopAndPortraitStackedKeepToggleBarAboveFloatingDockAndReopen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        val flatPosture = WindowPostureState(kind = DevicePostureKind.FLAT)
        val floatingDockHeightDp = 92.dp
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        var posture by mutableStateOf(tabletopPosture)
        var sidePaneVisible by mutableStateOf(false)
        var observedPrimaryBottomInset: Dp? = null

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, posture),
                LocalShellOverlayInsets provides PaddingValues(bottom = floatingDockHeightDp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.MORE,
                            splitMode = splitMode,
                            posture = posture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = 800f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = sidePaneVisible,
                            onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                        ) {
                            observedPrimaryBottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                            Box(Modifier.fillMaxSize().testTag("collapsed_dock_primary"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        // Collapsed TABLETOP: toggle bar sits completely above the 92dp floating dock and has >= 48dp height.
        val tabletopToggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").assertIsDisplayed()
        assertTrue(
            "Expected TABLETOP toggle bar height >= 48dp, got ${tabletopToggleBounds.height}",
            tabletopToggleBounds.height >= 48.dp,
        )
        assertTrue(
            "Expected TABLETOP toggle bar bottom (${tabletopToggleBounds.bottom}) <= ${800.dp - floatingDockHeightDp}",
            tabletopToggleBounds.bottom <= 800.dp - floatingDockHeightDp + 1.dp,
        )
        assertEquals(0.dp, observedPrimaryBottomInset)

        // Clicking the toggle bar re-expands the secondary pane in TABLETOP.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        assertTrue(sidePaneVisible)
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()

        // Switch to collapsed PORTRAIT_STACKED and verify toggle bar also clears the 92dp floating dock.
        sidePaneVisible = false
        splitMode = SplitCockpitMode.PORTRAIT_STACKED
        posture = flatPosture
        pumpFrames()

        val portraitToggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").assertIsDisplayed()
        assertTrue(
            "Expected PORTRAIT_STACKED toggle bar height >= 48dp, got ${portraitToggleBounds.height}",
            portraitToggleBounds.height >= 48.dp,
        )
        assertTrue(
            "Expected PORTRAIT_STACKED toggle bar bottom (${portraitToggleBounds.bottom}) <= ${800.dp - floatingDockHeightDp}",
            portraitToggleBounds.bottom <= 800.dp - floatingDockHeightDp + 1.dp,
        )
        assertEquals(0.dp, observedPrimaryBottomInset)

        // Clicking re-expands the secondary pane in PORTRAIT_STACKED.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        assertTrue(sidePaneVisible)
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun foldableTwoPaneScaffold_scopesOverlayInsetsForTabletopTopPaneAndBookLeadingPaneDock() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 800, bottom = 410),
            isSeparating = true,
        )
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 390, top = 0, right = 410, bottom = 800),
            isSeparating = true,
        )
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        var posture by mutableStateOf(tabletopPosture)
        var leadingPaneBottomDock by mutableStateOf(true)
        var primaryBottomInset: Dp? = null
        var secondaryBottomInset: Dp? = null

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(800f, 800f, posture),
                LocalShellOverlayInsets provides PaddingValues(start = 12.dp, top = 20.dp, end = 8.dp, bottom = 92.dp),
                LocalShellLeadingPaneBottomDock provides leadingPaneBottomDock,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 800f,
                        containerHeightPx = 800f,
                        primaryContent = { paneModifier ->
                            primaryBottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                            Box(paneModifier.testTag("scoped_primary_pane"))
                        },
                        secondaryContent = { paneModifier ->
                            secondaryBottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                            Box(paneModifier.testTag("scoped_secondary_pane"))
                        },
                    )
                }
            }
        }
        pumpFrames()

        // TABLETOP: top primary pane receives 0.dp bottom inset, lower secondary pane receives 92.dp.
        assertEquals(0.dp, primaryBottomInset)
        assertEquals(92.dp, secondaryBottomInset)

        // BOOK with leading-pane bottom dock ON: leading primary keeps 92.dp, trailing secondary gets 0.dp.
        splitMode = SplitCockpitMode.BOOK
        posture = bookPosture
        leadingPaneBottomDock = true
        pumpFrames()
        assertEquals(92.dp, primaryBottomInset)
        assertEquals(0.dp, secondaryBottomInset)

        // BOOK with leading-pane bottom dock OFF: both panes receive 92.dp.
        leadingPaneBottomDock = false
        pumpFrames()
        assertEquals(92.dp, primaryBottomInset)
        assertEquals(92.dp, secondaryBottomInset)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_lowerTabletopPaneClearsFloatingDockWithoutDoublePaddingAcrossRadarMapAndDetail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        val floatingDockHeightDp = 92.dp
        val maxContentBottomDp = 800.dp - floatingDockHeightDp
        var destination by mutableStateOf(NavDestination.MORE)
        var paneMode by mutableStateOf(PersistentSidePaneMode.BOTH)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
                LocalShellOverlayInsets provides PaddingValues(bottom = floatingDockHeightDp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = destination,
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = 800f,
                            paneMode = paneMode,
                            onCyclePaneMode = {},
                            onSelectPaneMode = { paneMode = it },
                            sidePaneVisible = true,
                            hasExplicitPaneMode = true,
                        ) {
                            Box(Modifier.fillMaxSize().testTag("tabletop_lower_clearance_primary"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        // PersistentRadarMapPane in BOTH mode: clears 92dp dock without double-padding.
        val bothRadarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOTH mode radar section bottom (${bothRadarBounds.bottom}) <= $maxContentBottomDp",
            bothRadarBounds.bottom <= maxContentBottomDp + 1.dp,
        )
        assertTrue(
            "Expected BOTH mode radar section not double-padded (bottom=${bothRadarBounds.bottom})",
            bothRadarBounds.bottom >= maxContentBottomDp - 40.dp,
        )

        // PersistentRadarMapPane in RADAR mode: clears 92dp dock without double-padding.
        paneMode = PersistentSidePaneMode.RADAR
        pumpFrames()
        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        assertEquals(maxContentBottomDp.value, radarBounds.bottom.value, 1.5f)

        // PersistentRadarMapPane in MAP mode: clears 92dp dock without double-padding.
        paneMode = PersistentSidePaneMode.MAP
        pumpFrames()
        val mapBounds = composeRule.onNodeWithTag("persistent_pane_map_section").getUnclippedBoundsInRoot()
        assertEquals(maxContentBottomDp.value, mapBounds.bottom.value, 1.5f)

        // NonWorldDetailSidePane (CHAT with ChatDetailInspector): clears 92dp dock without double-padding.
        destination = NavDestination.CHAT
        pumpFrames()
        val detailPaneBounds = composeRule.onNodeWithTag("non_world_detail_pane").getUnclippedBoundsInRoot()
        val chatInspectorBounds = composeRule.onNodeWithTag("detail_inspector_chat").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("detail_chat_context_card").assertExists()
        composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
        assertTrue(
            "Expected detail pane bottom (${detailPaneBounds.bottom}) <= $maxContentBottomDp",
            detailPaneBounds.bottom <= maxContentBottomDp + 1.dp,
        )
        assertTrue(
            "Expected chat inspector bottom (${chatInspectorBounds.bottom}) <= $maxContentBottomDp",
            chatInspectorBounds.bottom <= maxContentBottomDp + 1.dp,
        )
        assertTrue(
            "Expected chat inspector not double-padded (bottom=${chatInspectorBounds.bottom})",
            chatInspectorBounds.bottom >= maxContentBottomDp - 48.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopPersistentRadarMapPaneHorizontalBothEnablesVerticalScrollOnShortMapSection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tabletop_scroll_primary"))
                    }
                }
            }
        }
        pumpFrames()

        val radarBounds = composeRule.onNodeWithTag("persistent_pane_radar_section").getUnclippedBoundsInRoot()
        val mapNode = composeRule.onNodeWithTag("persistent_pane_map_section")
        val mapBounds = mapNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected horizontal BOTH layout in tabletop lower pane (radarRight=${radarBounds.right}, mapLeft=${mapBounds.left})",
            mapBounds.left >= radarBounds.right - 2.dp,
        )
        assertTrue(
            "Expected short tabletop horizontal BOTH map section (< 360dp) to enable verticalScroll",
            SemanticsProperties.VerticalScrollAxisRange in mapNode.fetchSemanticsNode().config,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun foldableTwoPaneScaffold_bookFormOnlyFallbackRendersHingeAndFallsBackWhenHingeUnusable() {
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
                isSeparating = true,
            ),
        )
        var primaryDisposals = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(1024f, 768f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.BOOK,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        fallbackToSinglePaneInBookWithoutHinge = true,
                        primaryContent = { paneModifier ->
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(paneModifier.testTag("book_form_only_primary"))
                        },
                        secondaryContent = { paneModifier ->
                            Box(paneModifier.testTag("book_form_only_secondary"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val initialPrimary = composeRule.onNodeWithTag("book_form_only_primary").getUnclippedBoundsInRoot()
        assertEquals(500f, initialSpacer.left.value, 1f)
        assertEquals(524f, initialSpacer.right.value, 1f)
        assertTrue(
            "Expected primary pane right (${initialPrimary.right}) <= hinge left (${initialSpacer.left})",
            initialPrimary.right <= initialSpacer.left + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("book_form_only_secondary").assertExists()

        // Unusable edge hinge (< BOOK_MIN_PANE_WIDTH_DP) falls back to single-pane without disposing primary.
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 40, top = 0, right = 52, bottom = 768),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("book_form_only_secondary").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("book_form_only_primary").assertExists()
        assertEquals(0, primaryDisposals)

        // Null hinge bounds also fall back to single-pane without disposing primary.
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = null,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("book_form_only_secondary").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("book_form_only_primary").assertExists()
        assertEquals(0, primaryDisposals)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun loginScreen_linkpointWorldBookPostureKeepsFormInLeadingPaneAndFallsBackWithoutHinge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.prefs.gridKey = Grid.MY_WORLD.key
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
                isSeparating = true,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // BOOK posture with usable vertical hinge renders posture_hinge_spacer and keeps form inside leading pane.
        val spacerBounds = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists().getUnclippedBoundsInRoot()
        val scrollBounds = composeRule.onNodeWithTag("login_scroll_container").assertExists().getUnclippedBoundsInRoot()
        val inputBounds = composeRule.onNodeWithTag("world_display_name_input").assertExists().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected login_scroll_container right (${scrollBounds.right}) <= hinge left (${spacerBounds.left})",
            scrollBounds.right <= spacerBounds.left + 1.dp,
        )
        assertTrue(
            "Expected world_display_name_input right (${inputBounds.right}) <= hinge left (${spacerBounds.left})",
            inputBounds.right <= spacerBounds.left + 1.dp,
        )

        // Enter form text and verify input state survives BOOK -> TABLETOP -> FLAT -> BOOK fallback transitions.
        val _ = composeRule.onNodeWithTag("world_display_name_input").performClick()
        composeRule.onNodeWithTag("world_display_name_input").performTextInput("Explorer")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_display_name_input")
            .assertIsFocused()
            .assertTextContains("Explorer")

        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 1024, bottom = 396),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertExists()
        val _ = composeRule.onNodeWithTag("world_display_name_input").assertTextContains("Explorer")

        composeRule.runOnIdle {
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("world_display_name_input").assertTextContains("Explorer")

        // BOOK posture with unusable hinge bounds falls back to single-pane layout without losing form input.
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 40, top = 0, right = 52, bottom = 768),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()
        val _ = composeRule.onNodeWithTag("world_display_name_input").assertTextContains("Explorer")
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun shellScaffoldFrame_propagatesBottomChromeHeightToTabletopScaffoldAcrossImeTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 470, right = 600, bottom = 490),
            isSeparating = true,
        )
        var rootView: View? = null
        var observedBottomChromeDp: Dp? = null
        var observedPrimaryClass: WindowLayoutClass? = null
        var observedSecondaryClass: WindowLayoutClass? = null
        var observedLiveHeightPx = 0f

        composeRule.setContent {
            rootView = LocalView.current
            val snack = remember { SnackbarHostState() }
            val shellState = remember(app.host, snack) {
                ShellChromeState(
                    title = "Chat",
                    subtitle = "",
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
                    splitMode = SplitCockpitMode.TABLETOP,
                )
            }
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ShellScaffoldFrame(
                        state = shellState,
                        modifier = Modifier.fillMaxSize(),
                        bottomBar = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp)
                                    .testTag("test_docked_bottom_bar"),
                            )
                        },
                    ) {
                        observedBottomChromeDp = LocalShellBottomChromeHeightDp.current
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val density = LocalDensity.current
                            val widthPx = with(density) { maxWidth.toPx() }
                            val heightPx = with(density) { maxHeight.toPx() }
                            observedLiveHeightPx = heightPx
                            FoldableTwoPaneScaffold(
                                splitMode = SplitCockpitMode.TABLETOP,
                                posture = tabletopPosture,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = widthPx,
                                containerHeightPx = heightPx,
                                trailingTabletopBar = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("test_trailing_tabletop_bar"),
                                    )
                                },
                                primaryContent = { paneModifier ->
                                    observedPrimaryClass = LocalWindowLayoutClass.current
                                    Box(paneModifier.testTag("shell_tabletop_primary"))
                                },
                                secondaryContent = { paneModifier ->
                                    observedSecondaryClass = LocalWindowLayoutClass.current
                                    Box(paneModifier.testTag("shell_tabletop_secondary"))
                                },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // IME closed: ShellScaffoldFrame measures and publishes the 80.dp docked bottom bar height.
        // Lower pane has 800 - 490 - 80 = 230.dp (< 220 + 49 = 269.dp), so without bottom chrome
        // propagation isImeShrunk would falsely hide trailingTabletopBar and inflate heightDp to 310.
        assertEquals(80f, requireNotNull(observedBottomChromeDp).value, 1f)
        assertEquals(720f, observedLiveHeightPx, 1f)
        assertEquals(470f, requireNotNull(observedPrimaryClass).heightDp, 1f)
        assertEquals(230f, requireNotNull(observedSecondaryClass).heightDp, 1f)
        composeRule.onNodeWithTag("test_docked_bottom_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("test_trailing_tabletop_bar").assertIsDisplayed()

        // Open soft keyboard (280px): ShellScaffoldFrame hides bottomBar (hideBottomBarOnIme = true),
        // yet LocalShellBottomChromeHeightDp holds the pre-IME 80.dp height, structural pane height
        // classes stay pinned at 470 / 230, and trailingTabletopBar hides due to real IME shrinkage.
        val view = requireNotNull(rootView)
        composeRule.runOnIdle {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 280))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        assertEquals(80f, requireNotNull(observedBottomChromeDp).value, 1f)
        assertEquals(520f, observedLiveHeightPx, 1f)
        assertEquals(470f, requireNotNull(observedPrimaryClass).heightDp, 1f)
        assertEquals(230f, requireNotNull(observedSecondaryClass).heightDp, 1f)
        assertEquals(0, composeRule.onAllNodesWithTag("test_docked_bottom_bar").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("test_trailing_tabletop_bar").fetchSemanticsNodes().size)

        // Close soft keyboard: bottom bar and trailingTabletopBar return cleanly.
        composeRule.runOnIdle {
            val closedInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
        }
        composeRule.waitForIdle()

        assertEquals(80f, requireNotNull(observedBottomChromeDp).value, 1f)
        assertEquals(720f, observedLiveHeightPx, 1f)
        composeRule.onNodeWithTag("test_docked_bottom_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("test_trailing_tabletop_bar").assertIsDisplayed()
    }

    @Test
    fun rememberPreImeBottomChromeHeightDp_resetsWhenShellConfigChanges() {
        var measuredBottomDp by mutableStateOf(80.dp)
        var imeVisible by mutableStateOf(false)
        var configKey by mutableStateOf("pack_a")
        var observedHeightDp = 0.dp

        composeRule.setContent {
            observedHeightDp = rememberPreImeBottomChromeHeightDp(
                measuredBottomPaddingDp = measuredBottomDp,
                imeVisible = imeVisible,
                configKey,
            )
        }
        composeRule.waitForIdle()
        assertEquals(80f, observedHeightDp.value, 0.5f)

        // Opening IME holds the pre-IME 80.dp height even as measured padding drops to 0.dp.
        composeRule.runOnIdle {
            imeVisible = true
            measuredBottomDp = 0.dp
        }
        composeRule.waitForIdle()
        assertEquals(80f, observedHeightDp.value, 0.5f)

        // Switching shell chrome configuration resets cached height so stale bar heights never persist.
        composeRule.runOnIdle {
            configKey = "pack_b"
        }
        composeRule.waitForIdle()
        assertEquals(0f, observedHeightDp.value, 0.5f)

        // Closing IME records the new shell's 64.dp bottom bar height, then holds it on next IME open.
        composeRule.runOnIdle {
            imeVisible = false
            measuredBottomDp = 64.dp
        }
        composeRule.waitForIdle()
        assertEquals(64f, observedHeightDp.value, 0.5f)

        composeRule.runOnIdle {
            imeVisible = true
            measuredBottomDp = 0.dp
        }
        composeRule.waitForIdle()
        assertEquals(64f, observedHeightDp.value, 0.5f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun floatingOverlayShell_keepsBottomChromeHeightZeroAndDoesNotDoubleCountOverlayInsets() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var observedSecondaryClass: WindowLayoutClass? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
                LocalShellOverlayInsets provides PaddingValues(bottom = 88.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 600f,
                            containerHeightPx = 800f,
                            trailingTabletopBar = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("floating_trailing_tabletop_bar"),
                                )
                            },
                            primaryContent = { paneModifier ->
                                Box(paneModifier.testTag("floating_tabletop_primary"))
                            },
                            secondaryContent = { paneModifier ->
                                observedSecondaryClass = LocalWindowLayoutClass.current
                                Box(paneModifier.testTag("floating_tabletop_secondary"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(390f, requireNotNull(observedSecondaryClass).heightDp, 1f)
        val _ = composeRule.onNodeWithTag("floating_trailing_tabletop_bar").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun nonWorldSplitHost_collapsedBookExpandsPrimaryFullWidthAndKeepsToggleOnTrailingSideInLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 416, top = 0, right = 424, bottom = 768),
            isSeparating = true,
        )
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var sidePaneVisible by mutableStateOf(true)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalWindowPosture provides bookPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(840f, 768f, bookPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 840f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        val token = remember { Any() }
                        var clicks by remember { mutableIntStateOf(0) }
                        primaryTokens += token
                        DisposableEffect(Unit) {
                            onDispose { primaryDisposals++ }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { clicks++ }
                                .testTag("book_collapsed_primary_counter"),
                        ) {
                            Text("clicks:$clicks", modifier = Modifier.testTag("book_collapsed_primary_text"))
                        }
                    }
                }
            }
        }
        pumpFrames()
        val initialToken = primaryTokens.first()

        // Mutate primary state, then collapse via the inline header collapse button in LTR.
        val _ = composeRule.onNodeWithTag("book_collapsed_primary_counter").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        assertFalse(sidePaneVisible)
        assertTrue(composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty())
        assertTrue(
            "Expected posture_hinge_spacer omitted when collapsed in BOOK",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )

        // LTR: primary expands full width beside the 48dp trailing toggle rail at physical right [792, 840].
        val ltrPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val ltrToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(0f, ltrPrimary.left.value, 1f)
        assertEquals(48f, ltrToggle.width.value, 1f)
        assertEquals(840f, ltrToggle.right.value, 2f)
        assertEquals(ltrToggle.left.value, ltrPrimary.right.value, 2f)
        assertEquals(840f - 48f, ltrPrimary.width.value, 2f)

        // RTL: toggle rail sits at trailing (physical left) [0, 48] and primary expands across [48, 840].
        layoutDirection = LayoutDirection.Rtl
        pumpFrames()
        assertTrue(
            "Expected posture_hinge_spacer omitted when collapsed in RTL BOOK",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        val rtlPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val rtlToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(0f, rtlToggle.left.value, 2f)
        assertEquals(48f, rtlToggle.width.value, 1f)
        assertEquals(rtlToggle.right.value, rtlPrimary.left.value, 2f)
        assertEquals(840f, rtlPrimary.right.value, 1f)
        assertEquals(840f - 48f, rtlPrimary.width.value, 2f)

        // Clicking the restore rail remounts the hinge spacer and secondary pane without losing primary state.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        assertTrue(sidePaneVisible)
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("book_collapsed_primary_text", useUnmergedTree = true).assertTextEquals("clicks:1")
        assertEquals(0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_collapsedTabletopPinsPrimaryAboveHingeAndRestoresFullHeightOnUnfold() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        var posture by mutableStateOf(tabletopPosture)
        var sidePaneVisible by mutableStateOf(true)
        var observedPrimaryLayoutClass: WindowLayoutClass? = null
        var observedCanUseInternalSplit: Boolean? = null
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = splitMode,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        val token = remember { Any() }
                        var clicks by remember { mutableIntStateOf(0) }
                        primaryTokens += token
                        DisposableEffect(Unit) {
                            onDispose { primaryDisposals++ }
                        }
                        observedPrimaryLayoutClass = LocalWindowLayoutClass.current
                        observedCanUseInternalSplit = LocalWindowLayoutClass.current.canUseInternalTwoPaneSplit(
                            containerWidthDp = 600.dp,
                            splitSelection = LocalNonWorldSplitSelection.current,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { clicks++ }
                                .testTag("tabletop_collapsed_primary_counter"),
                        ) {
                            Text("clicks:$clicks", modifier = Modifier.testTag("tabletop_collapsed_primary_text"))
                        }
                    }
                }
            }
        }
        pumpFrames()
        val initialToken = primaryTokens.first()

        // Mutate primary state, then collapse via inline header collapse button.
        val _ = composeRule.onNodeWithTag("tabletop_collapsed_primary_counter").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()
        assertFalse(sidePaneVisible)
        assertTrue(composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty())

        // Collapsed TABLETOP keeps primary above hinge, retains posture_hinge_spacer, scopes heightDp, and puts toggle below hinge.
        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        assertEquals(0f, primaryBounds.top.value, 1f)
        assertEquals(390f, primaryBounds.bottom.value, 1f)
        assertEquals(390f, hingeBounds.top.value, 1f)
        assertEquals(410f, hingeBounds.bottom.value, 1f)
        assertTrue(
            "Expected TABLETOP restore bar (${toggleBounds.top}) below hinge (${hingeBounds.bottom})",
            toggleBounds.top >= hingeBounds.bottom - 1.dp,
        )
        assertEquals(390f, requireNotNull(observedPrimaryLayoutClass).heightDp, 1f)
        assertEquals(false, observedCanUseInternalSplit)

        // Unfolding to flat PORTRAIT_STACKED while collapsed restores full-height expansion and removes the hinge spacer.
        posture = WindowPostureState.FLAT
        splitMode = SplitCockpitMode.PORTRAIT_STACKED
        pumpFrames()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertEquals(800f, requireNotNull(observedPrimaryLayoutClass).heightDp, 1f)
        val flatPrimaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected flat collapsed PORTRAIT_STACKED primary height (${flatPrimaryBounds.height}) > 700dp",
            flatPrimaryBounds.height > 700.dp,
        )
        val _ = composeRule.onNodeWithTag("tabletop_collapsed_primary_text", useUnmergedTree = true).assertTextEquals("clicks:1")
        assertEquals(0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopPersistentRadarMapPane_stacksHeaderAt600dpAndUsesCompactRadarInHorizontalBothMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tabletop_compact_primary"))
                    }
                }
            }
        }
        pumpFrames()

        val titleBounds = composeRule.onNodeWithTag("persistent_pane_header_title").getUnclippedBoundsInRoot()
        val modeChipBounds = composeRule.onNodeWithTag("persistent_pane_mode_chip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 600dp tabletop header to stack mode chips below title (titleBottom=${titleBounds.bottom}, chipTop=${modeChipBounds.top})",
            modeChipBounds.top >= titleBounds.bottom - 2.dp,
        )

        val scopeBounds = composeRule.onNodeWithTag("radar_scope_frame").getUnclippedBoundsInRoot()
        val readoutBounds = composeRule.onNodeWithTag("radar_nearest_readout").getUnclippedBoundsInRoot()
        val leftInset = readoutBounds.left - scopeBounds.left
        assertTrue(
            "Expected compact RadarScope in horizontal BOTH mode to use compact readout inset (leftInset=$leftInset)",
            leftInset <= 8.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun persistentRadarMapPane_gatesWideHeaderOnWidthAndFontScaleAndForwardsCompactRadarScope() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var fontScale by mutableFloatStateOf(1.0f)
        var compactRadar by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .width(640.dp)
                                .height(320.dp),
                        ) {
                            PersistentRadarMapPane(
                                host = app.host,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(280.dp)
                                .height(220.dp)
                                .testTag("direct_radar_scope_host"),
                        ) {
                            RadarScope(
                                host = app.host,
                                selectedAvatarId = null,
                                onSelectAvatar = {},
                                modifier = Modifier.fillMaxSize(),
                                compact = compactRadar,
                            )
                        }
                    }
                }
            }
        }
        pumpFrames()

        // Above 600dp at 1.0x font scale: wide single-row header places mode chips beside the title.
        val wideTitleBounds = composeRule.onNodeWithTag("persistent_pane_header_title").getUnclippedBoundsInRoot()
        val wideChipBounds = composeRule.onNodeWithTag("persistent_pane_mode_chip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected >600dp header at 1.0x font scale to place mode chips beside title (titleRight=${wideTitleBounds.right}, chipLeft=${wideChipBounds.left})",
            wideChipBounds.left >= wideTitleBounds.right - 2.dp,
        )

        // Compare non-compact vs compact inset on the direct ViewerHost RadarScope overload.
        val directScopeBounds = composeRule.onAllNodesWithTag("radar_scope_frame")[1].getUnclippedBoundsInRoot()
        val nonCompactReadoutBounds = composeRule.onAllNodesWithTag("radar_nearest_readout")[1].getUnclippedBoundsInRoot()
        val nonCompactInset = nonCompactReadoutBounds.left - directScopeBounds.left

        composeRule.runOnIdle {
            fontScale = COMPACT_FONT_SCALE_BREAKPOINT
            compactRadar = true
        }
        pumpFrames()

        val scaledTitleBounds = composeRule.onNodeWithTag("persistent_pane_header_title").getUnclippedBoundsInRoot()
        val scaledChipBounds = composeRule.onNodeWithTag("persistent_pane_mode_chip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected >600dp header at 1.5x font scale to stack mode chips below title (titleBottom=${scaledTitleBounds.bottom}, chipTop=${scaledChipBounds.top})",
            scaledChipBounds.top >= scaledTitleBounds.bottom - 2.dp,
        )

        val compactReadoutBounds = composeRule.onAllNodesWithTag("radar_nearest_readout")[1].getUnclippedBoundsInRoot()
        val compactInset = compactReadoutBounds.left - directScopeBounds.left
        assertTrue(
            "Expected RadarScope(compact = true) to reduce overlay inset compared to compact = false (nonCompact=$nonCompactInset, compact=$compactInset)",
            compactInset < nonCompactInset,
        )
    }

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun assertHingeBackdropVisibility(
        layout: LayoutPack,
        splitMode: SplitCockpitMode,
        posture: WindowPostureState,
        expectBackdropVisible: Boolean,
        glassEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var capturedView: View? = null
        var showWaveBackdrop by mutableStateOf(false)

        composeRule.setContent {
            capturedView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layout,
                    glassEffectsEnabled = glassEffectsEnabled,
                    highContrastOverride = highContrastOverride,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        if (showWaveBackdrop) {
                            XmbSilkWaveBackdrop(animate = false)
                            if (highContrastOverride == true) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Magenta),
                                )
                            }
                        }
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.FRIENDS,
                            splitMode = splitMode,
                            posture = posture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 411f,
                            containerHeightPx = 891f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()

        val rootView = requireNotNull(capturedView)
        val withoutWaves = renderNodeToBitmap(rootView, "posture_hinge_spacer")
        try {
            composeRule.runOnUiThread {
                showWaveBackdrop = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()

            val withWaves = renderNodeToBitmap(rootView, "posture_hinge_spacer")
            try {
                if (expectBackdropVisible) {
                    assertFalse(
                        "posture_hinge_spacer in $splitMode under ${layout.key} must transmit XmbSilkWaveBackdrop pixels",
                        withoutWaves.sameAs(withWaves),
                    )
                } else {
                    assertTrue(
                        "posture_hinge_spacer in $splitMode under ${layout.key} must remain opaque",
                        withoutWaves.sameAs(withWaves),
                    )
                }
            } finally {
                withWaves.recycle()
            }
        } finally {
            withoutWaves.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeTransmitsXmbSilkWaveBackdropUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.TABLETOP,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
                isSeparating = true,
            ),
            expectBackdropVisible = true,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeTransmitsStaticXmbSilkWaveBackdropWhenGlassDisabledUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.TABLETOP,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
                isSeparating = true,
            ),
            expectBackdropVisible = true,
            glassEffectsEnabled = false,
            highContrastOverride = false,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeFallsBackToOpaqueInHighContrastUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.TABLETOP,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
                isSeparating = true,
            ),
            expectBackdropVisible = false,
            highContrastOverride = true,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeRemainsOpaqueUnderDefaultPack() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.DEFAULT,
            splitMode = SplitCockpitMode.TABLETOP,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
                isSeparating = true,
            ),
            expectBackdropVisible = false,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_bookHingeTransmitsXmbSilkWaveBackdropUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.BOOK,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 195, top = 0, right = 216, bottom = 891),
                isSeparating = true,
            ),
            expectBackdropVisible = true,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_bookHingeTransmitsStaticXmbSilkWaveBackdropWhenGlassDisabledUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.BOOK,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 195, top = 0, right = 216, bottom = 891),
                isSeparating = true,
            ),
            expectBackdropVisible = true,
            glassEffectsEnabled = false,
            highContrastOverride = false,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_bookHingeFallsBackToOpaqueInHighContrastUnderPspXmb() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.PSP_XMB,
            splitMode = SplitCockpitMode.BOOK,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 195, top = 0, right = 216, bottom = 891),
                isSeparating = true,
            ),
            expectBackdropVisible = false,
            highContrastOverride = true,
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_bookHingeRemainsOpaqueUnderDefaultPack() {
        assertHingeBackdropVisibility(
            layout = LayoutPacks.DEFAULT,
            splitMode = SplitCockpitMode.BOOK,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 195, top = 0, right = 216, bottom = 891),
                isSeparating = true,
            ),
            expectBackdropVisible = false,
        )
    }

    private fun assertPixelMatchesColor(
        actualArgb: Int,
        expected: Color,
        rawOutlineVariant: Color,
        label: String,
    ) {
        val expectedArgb = expected.toArgb()
        val rawArgb = rawOutlineVariant.toArgb()
        assertFalse(
            "$label test requires resolved divider color (${Integer.toHexString(expectedArgb)}) to differ from raw outlineVariant (${Integer.toHexString(rawArgb)})",
            expectedArgb == rawArgb,
        )
        val dr = abs(android.graphics.Color.red(actualArgb) - android.graphics.Color.red(expectedArgb))
        val dg = abs(android.graphics.Color.green(actualArgb) - android.graphics.Color.green(expectedArgb))
        val db = abs(android.graphics.Color.blue(actualArgb) - android.graphics.Color.blue(expectedArgb))
        assertTrue(
            "$label pixel=0x${Integer.toHexString(actualArgb)} should match resolved divider color 0x${Integer.toHexString(expectedArgb)} (raw outlineVariant=0x${Integer.toHexString(rawArgb)})",
            dr <= 2 && dg <= 2 && db <= 2,
        )
    }

    private fun assertNonWorldSplitTabletopHingeDividerColor(
        layout: LayoutPack,
        highContrastOverride: Boolean?,
        label: String,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val posture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 430, right = 411, bottom = 460),
            isSeparating = true,
        )
        var capturedView: View? = null
        var expectedDividerColor = Color.Unspecified
        var rawOutlineVariant = Color.Unspecified

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            capturedView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layout,
                    highContrastOverride = highContrastOverride,
                ) {
                    expectedDividerColor = resolveThemedDividerStyle(
                        look = LocalLinkpointLook.current,
                        highContrast = LocalHighContrastEnabled.current,
                    ).color
                    rawOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = posture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 411f,
                        containerHeightPx = 891f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val bitmap = renderNodeToBitmap(requireNotNull(capturedView), "posture_hinge_spacer")
        try {
            val midX = bitmap.width / 2
            assertPixelMatchesColor(
                actualArgb = bitmap.getPixel(midX, 0),
                expected = expectedDividerColor,
                rawOutlineVariant = rawOutlineVariant,
                label = "$label top hinge divider",
            )
            assertPixelMatchesColor(
                actualArgb = bitmap.getPixel(midX, bitmap.height - 1),
                expected = expectedDividerColor,
                rawOutlineVariant = rawOutlineVariant,
                label = "$label bottom hinge divider",
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertLoginBookHingeDividerColor(
        layout: LayoutPack,
        highContrastOverride: Boolean?,
        label: String,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val posture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
        )
        var capturedView: View? = null
        var expectedDividerColor = Color.Unspecified
        var rawOutlineVariant = Color.Unspecified

        composeRule.setContent {
            capturedView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layout,
                    highContrastOverride = highContrastOverride,
                ) {
                    expectedDividerColor = resolveThemedDividerStyle(
                        look = LocalLinkpointLook.current,
                        highContrast = LocalHighContrastEnabled.current,
                    ).color
                    rawOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                    LoginScreen(host = app.host)
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val bitmap = renderNodeToBitmap(requireNotNull(capturedView), "posture_hinge_spacer")
        try {
            val midY = bitmap.height / 2
            assertPixelMatchesColor(
                actualArgb = bitmap.getPixel(0, midY),
                expected = expectedDividerColor,
                rawOutlineVariant = rawOutlineVariant,
                label = "$label left hinge divider",
            )
            assertPixelMatchesColor(
                actualArgb = bitmap.getPixel(bitmap.width - 1, midY),
                expected = expectedDividerColor,
                rawOutlineVariant = rawOutlineVariant,
                label = "$label right hinge divider",
            )
        } finally {
            bitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeUsesResolvedDividerColorUnderTerminal() {
        assertNonWorldSplitTabletopHingeDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = false,
            label = "NonWorldSplitHost tabletop TERMINAL",
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun nonWorldSplitHost_tabletopHingeUsesResolvedDividerColorInHighContrast() {
        assertNonWorldSplitTabletopHingeDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = true,
            label = "NonWorldSplitHost tabletop TERMINAL HIGH_CONTRAST",
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun loginScreen_bookHingeUsesResolvedDividerColorUnderTerminal() {
        assertLoginBookHingeDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = false,
            label = "LoginScreen book TERMINAL",
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun loginScreen_bookHingeUsesResolvedDividerColorInHighContrast() {
        assertLoginBookHingeDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = true,
            label = "LoginScreen book TERMINAL HIGH_CONTRAST",
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun foldableTwoPaneScaffold_collapsedBookExpandsPrimaryFullWidthBesideTrailingRailAndPreservesState() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
        )
        var showSecondary by mutableStateOf(false)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        var observedLeadingSpanDp: Dp? = 999.dp

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        showSecondary = showSecondary,
                        trailingHorizontalRail = {
                            Box(
                                modifier = Modifier
                                    .width(48.dp)
                                    .fillMaxHeight()
                                    .testTag("collapsed_book_trailing_rail"),
                            )
                        },
                        primaryContent = { paneModifier ->
                            val token = remember { Any() }
                            var clicks by remember { mutableIntStateOf(0) }
                            primaryTokens += token
                            observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Box(
                                modifier = paneModifier
                                    .testTag("collapsed_book_primary_pane")
                                    .clickable { clicks++ },
                            ) {
                                Text("clicks:$clicks", modifier = Modifier.testTag("collapsed_book_primary_count"))
                            }
                        },
                        secondaryContent = { paneModifier ->
                            Box(modifier = paneModifier.testTag("collapsed_book_secondary_pane"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val initialToken = primaryTokens.first()
        val _ = composeRule.onNodeWithTag("collapsed_book_primary_pane").performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("collapsed_book_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Collapsed BOOK: primary expands across full width beside the 48dp trailing rail with no hinge spacer.
        assertTrue(
            "Expected posture_hinge_spacer omitted when BOOK is collapsed",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected secondary pane omitted when BOOK is collapsed",
            composeRule.onAllNodesWithTag("collapsed_book_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp when BOOK is collapsed", observedLeadingSpanDp)

        val collapsedPrimary = composeRule.onNodeWithTag("collapsed_book_primary_pane").getUnclippedBoundsInRoot()
        val collapsedRail = composeRule.onNodeWithTag("collapsed_book_trailing_rail").getUnclippedBoundsInRoot()
        assertEquals(0f, collapsedPrimary.left.value, 1f)
        assertEquals(48f, collapsedRail.width.value, 1f)
        assertEquals(1024f, collapsedRail.right.value, 2f)
        assertEquals(collapsedRail.left.value, collapsedPrimary.right.value, 2f)
        assertEquals(1024f - 48f, collapsedPrimary.width.value, 2f)

        // Expand BOOK: hinge-aligned split returns without disposing primary slot.
        composeRule.runOnIdle { showSecondary = true }
        composeRule.waitForIdle()

        val expandedPrimary = composeRule.onNodeWithTag("collapsed_book_primary_pane").getUnclippedBoundsInRoot()
        val expandedSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("collapsed_book_secondary_pane").assertIsDisplayed()
        assertNotNull("Expected non-null LocalFoldableLeadingPaneSpanDp when BOOK expanded", observedLeadingSpanDp)
        assertEquals(500f, observedLeadingSpanDp!!.value, 2f)
        assertEquals(500f, expandedPrimary.width.value, 2f)
        assertEquals(500f, expandedSpacer.left.value, 2f)
        assertEquals(524f, expandedSpacer.right.value, 2f)
        val _ = composeRule
            .onNodeWithTag("collapsed_book_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Collapse BOOK again: returns to full width without disposing primary slot.
        composeRule.runOnIdle { showSecondary = false }
        composeRule.waitForIdle()

        assertTrue(
            "Expected posture_hinge_spacer omitted after re-collapsing BOOK",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected secondary pane omitted after re-collapsing BOOK",
            composeRule.onAllNodesWithTag("collapsed_book_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp after re-collapsing BOOK", observedLeadingSpanDp)
        val reCollapsedPrimary = composeRule.onNodeWithTag("collapsed_book_primary_pane").getUnclippedBoundsInRoot()
        assertEquals(1024f - 48f, reCollapsedPrimary.width.value, 2f)
        val _ = composeRule
            .onNodeWithTag("collapsed_book_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")
        assertEquals("Primary slot should never dispose across BOOK collapse/expand", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldSplitHost_collapsedBookFillsWidthBesideToggleRailAndPreservesState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 524, bottom = 768),
            isSeparating = true,
        )
        var sidePaneVisible by mutableStateOf(DEFAULT_SIDE_PANE_VISIBLE)
        var primaryDisposals = 0
        val primaryTokens = mutableListOf<Any>()
        var observedLeadingSpanDp: Dp? = 999.dp

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                    ) {
                        val token = remember { Any() }
                        var clicks by remember { mutableIntStateOf(0) }
                        primaryTokens += token
                        observedLeadingSpanDp = LocalFoldableLeadingPaneSpanDp.current
                        DisposableEffect(Unit) {
                            onDispose { primaryDisposals++ }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("collapsed_book_host_primary_box")
                                .clickable { clicks++ },
                        ) {
                            Text("clicks:$clicks", modifier = Modifier.testTag("collapsed_book_host_primary_count"))
                        }
                    }
                }
            }
        }
        pumpFrames()

        val initialToken = primaryTokens.first()
        val _ = composeRule.onNodeWithTag("collapsed_book_host_primary_box").performClick()
        pumpFrames()
        val _ = composeRule
            .onNodeWithTag("collapsed_book_host_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Default collapsed BOOK: primary fills width beside 48dp toggle rail, no hinge spacer or blank right half.
        assertFalse("Expected DEFAULT_SIDE_PANE_VISIBLE to start collapsed", sidePaneVisible)
        assertTrue(
            "Expected secondary pane omitted when collapsed in BOOK",
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected posture_hinge_spacer omitted when collapsed in BOOK",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp when BOOK collapsed", observedLeadingSpanDp)

        val collapsedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val collapsedToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle").getUnclippedBoundsInRoot()
        val collapsedToggleSemantics = composeRule.onNodeWithTag("non_world_side_pane_toggle").fetchSemanticsNode()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            collapsedToggleSemantics.config[SemanticsProperties.StateDescription],
        )
        assertEquals(48f, collapsedToggle.width.value, 1f)
        assertEquals(1024f, collapsedToggle.right.value, 2f)
        assertEquals(collapsedToggle.left.value, collapsedPrimary.right.value, 2f)
        assertEquals(1024f - 48f, collapsedPrimary.width.value, 2f)

        // Tap toggle rail to expand into hinge-aware BOOK split.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()

        assertTrue("Expected sidePaneVisible to be true after toggle", sidePaneVisible)
        val expandedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertExists()
        assertNotNull("Expected non-null LocalFoldableLeadingPaneSpanDp when BOOK expanded", observedLeadingSpanDp)
        assertEquals(500f, observedLeadingSpanDp!!.value, 2f)
        assertEquals(500f, expandedPrimary.width.value, 2f)
        val _ = composeRule
            .onNodeWithTag("collapsed_book_host_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")

        // Tap toggle again to collapse back to full width without disposing primary slot.
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
        pumpFrames()

        assertFalse("Expected sidePaneVisible to be false after second toggle", sidePaneVisible)
        assertTrue(
            "Expected secondary pane omitted after re-collapsing BOOK",
            composeRule.onAllNodesWithTag("non_world_split_secondary_pane").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "Expected posture_hinge_spacer omitted after re-collapsing BOOK",
            composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty(),
        )
        assertNull("Expected null LocalFoldableLeadingPaneSpanDp after re-collapsing BOOK", observedLeadingSpanDp)
        val reCollapsedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        assertEquals(1024f - 48f, reCollapsedPrimary.width.value, 2f)
        val _ = composeRule
            .onNodeWithTag("collapsed_book_host_primary_count", useUnmergedTree = true)
            .assertTextEquals("clicks:1")
        assertEquals("Primary slot should never dispose across BOOK collapse/expand", 0, primaryDisposals)
        for (token in primaryTokens) {
            assertSame(initialToken, token)
        }
    }
}
