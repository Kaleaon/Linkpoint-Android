package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose UI tests verifying that [FoldableTwoPaneScaffold],
 * [NonWorldSplitHost], [RootMainActiveContent]'s `destinationBody`, and `worldViewport` preserve
 * active text focus and dynamic IME split weights across foldable posture changes without stealing
 * focus into hidden or collapsed panes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovableFocusSplitScaffoldComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @After
    fun tearDown() {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
    }

    private fun pumpFrames(count: Int = 4) {
        repeat(count) {
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun foldableTwoPaneScaffold_preservesFocusAcrossAllSplitModesAndShowSecondaryToggles() {
        var splitMode by mutableStateOf(SplitCockpitMode.NONE)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var showSecondary by mutableStateOf(false)
        var stackVerticallyWhenCompact by mutableStateOf(false)
        var primaryHasFocus = false
        var secondaryHasFocus = false

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 390, top = 0, right = 410, bottom = 800),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 800, bottom = 410),
            isSeparating = true,
        )

        composeRule.setContent {
            val density = LocalDensity.current
            val sizePx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(800f, 800f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(800.dp).height(800.dp)) {
                        FoldableTwoPaneScaffold(
                            splitMode = splitMode,
                            posture = posture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = sizePx,
                            containerHeightPx = sizePx,
                            showSecondary = showSecondary,
                            stackVerticallyWhenCompact = stackVerticallyWhenCompact,
                            onPrimaryFocusChanged = { primaryHasFocus = it },
                            onSecondaryFocusChanged = { secondaryHasFocus = it },
                            primaryContent = { paneModifier ->
                                var draft by remember { mutableStateOf("") }
                                Column(paneModifier.testTag("focus_primary_pane")) {
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("focus_primary_input"),
                                    )
                                }
                            },
                            secondaryContent = { paneModifier ->
                                var draft by remember { mutableStateOf("") }
                                Column(paneModifier.testTag("focus_secondary_pane")) {
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("focus_secondary_input"),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Focus primary input in single-pane mode.
        val _ = composeRule.onNodeWithTag("focus_primary_input").performClick()
        composeRule.onNodeWithTag("focus_primary_input").performTextInput("hello")
        pumpFrames()
        val _ = composeRule.onNodeWithTag("focus_primary_input").assertIsFocused()
        assertTrue("Primary focus flag should be true", primaryHasFocus)

        // Transition NONE (single pane) -> WIDE_HORIZONTAL (split) -> BOOK -> TABLETOP -> PORTRAIT_STACKED -> NONE (compact stacked) -> NONE (single pane).
        val transitions = listOf(
            Triple(SplitCockpitMode.WIDE_HORIZONTAL, WindowPostureState.FLAT, true),
            Triple(SplitCockpitMode.BOOK, bookPosture, true),
            Triple(SplitCockpitMode.TABLETOP, tabletopPosture, true),
            Triple(SplitCockpitMode.PORTRAIT_STACKED, WindowPostureState.FLAT, true),
            Triple(SplitCockpitMode.NONE, WindowPostureState.FLAT, true),
            Triple(SplitCockpitMode.NONE, WindowPostureState.FLAT, false),
        )
        transitions.forEachIndexed { index, (nextMode, nextPosture, nextShowSecondary) ->
            composeRule.runOnIdle {
                splitMode = nextMode
                posture = nextPosture
                showSecondary = nextShowSecondary
                stackVerticallyWhenCompact = nextMode == SplitCockpitMode.NONE && nextShowSecondary
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("focus_primary_input")
                .assertIsDisplayed()
                .assertIsFocused()
                .assertTextContains("hello")
            assertTrue(
                "Primary focus flag should remain true after transition #$index ($nextMode, showSecondary=$nextShowSecondary)",
                primaryHasFocus,
            )
        }

        // Now verify collapsed secondary pane does NOT steal focus when re-expanded.
        composeRule.runOnIdle {
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL
            posture = WindowPostureState.FLAT
            showSecondary = true
        }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("focus_secondary_input").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("focus_secondary_input").assertIsFocused()
        assertTrue("Secondary focus flag should be true", secondaryHasFocus)

        // Collapse secondary pane, focus primary, then re-expand secondary.
        composeRule.runOnIdle { showSecondary = false }
        pumpFrames()
        assertFalse("Secondary focus flag must clear when secondary is collapsed", secondaryHasFocus)

        val _ = composeRule.onNodeWithTag("focus_primary_input").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("focus_primary_input").assertIsFocused()

        composeRule.runOnIdle { showSecondary = true }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("focus_primary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("focus_secondary_input").assertIsNotFocused()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun rootMainActiveContent_destinationBodyRetainsFocusAcrossNonWorldSplitModeTransitions() {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
        val _ = host.requestAppNavigation(tab = "CHAT")

        var containerWidthDp by mutableStateOf(400.dp)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(containerWidthDp.value, 800f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(containerWidthDp).height(800.dp)) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Start in single-pane compact width (nonWorldSplitMode == NONE) and focus Chat composer.
        composeRule.onNodeWithTag("non_world_split_host").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_composer_input").performClick()
        composeRule.onNodeWithTag("chat_composer_input").performTextInput("draft msg")
        pumpFrames()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsFocused()

        // Unfold into wide split mode (nonWorldSplitMode != NONE): destinationBody moves into NonWorldSplitHost.
        composeRule.runOnIdle {
            containerWidthDp = 1000.dp
        }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertIsDisplayed()
            .assertIsFocused()
            .assertTextContains("draft msg")

        // Fold back into compact single-pane mode (nonWorldSplitMode == NONE): destinationBody moves back out.
        composeRule.runOnIdle {
            containerWidthDp = 400.dp
        }
        pumpFrames()
        composeRule.onNodeWithTag("non_world_split_host").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertIsDisplayed()
            .assertIsFocused()
            .assertTextContains("draft msg")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun root_worldViewportRetainsFocusAcrossSplitCockpitToggleAndDoesNotStealWhenHidden() {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
        host.setKeepWorldSceneInBackground(true)
        val _ = host.requestAppNavigation(tab = "WORLD")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { isWorldVisible, _, _, _ ->
                            var worldDraft by remember { mutableStateOf("") }
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport")) {
                                BasicTextField(
                                    value = worldDraft,
                                    onValueChange = { worldDraft = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag(
                                            if (isWorldVisible) {
                                                "world_viewport_input_visible"
                                            } else {
                                                "world_viewport_input_hidden"
                                            },
                                        ),
                                )
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Focus text field inside single-pane World viewport.
        val _ = composeRule.onNodeWithTag("world_viewport_input_visible").performClick()
        composeRule.onNodeWithTag("world_viewport_input_visible").performTextInput("world chat")
        pumpFrames()
        val _ = composeRule.onNodeWithTag("world_viewport_input_visible").assertIsFocused()

        // Expand split cockpit: worldViewport reparents from RootDestinationBody into RootSplitCockpitContent.
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_viewport_input_visible")
            .assertIsDisplayed()
            .assertIsFocused()
            .assertTextContains("world chat")

        // Collapse split cockpit: worldViewport reparents back to RootDestinationBody.
        val _ = composeRule.onNodeWithTag("split_cockpit_collapse").performClick()
        pumpFrames()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_viewport_input_visible")
            .assertIsDisplayed()
            .assertIsFocused()
            .assertTextContains("world chat")

        // Re-expand split cockpit, keep focus in worldViewport, then navigate to CHAT so
        // worldViewport moves into RootDestinationBody with isWorldVisible == false.
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("world_viewport_input_visible").assertIsFocused()

        composeRule.runOnIdle {
            val _ = host.requestAppNavigation(tab = "CHAT")
        }
        pumpFrames()

        // Focus Chat composer and verify hidden background worldViewport does NOT steal focus.
        val _ = composeRule.onNodeWithTag("chat_composer_input").performClick()
        pumpFrames()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("world_viewport_input_hidden").assertIsNotFocused()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun nonWorldSplitHost_retainsDynamicImeSplitWeightsAcrossPostureChanges() {
        val host = testHost()
        var splitMode by mutableStateOf(SplitCockpitMode.PORTRAIT_STACKED)
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var rootView: View? = null

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 390, top = 0, right = 410, bottom = 1000),
            isSeparating = true,
        )

        fun pumpManualFrames(frames: Int = 8) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            rootView = LocalView.current
            val density = LocalDensity.current
            val widthPx = with(density) { 800.dp.toPx() }
            val heightPx = with(density) { 1000.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalWindowLayoutClass provides classifyWindowLayout(800f, 1000f, posture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(800.dp).height(1000.dp)) {
                        NonWorldSplitHost(
                            host = host,
                            destination = NavDestination.FRIENDS,
                            splitMode = splitMode,
                            posture = posture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                        ) {
                            var primaryDraft by remember { mutableStateOf("") }
                            Column(Modifier.fillMaxSize()) {
                                BasicTextField(
                                    value = primaryDraft,
                                    onValueChange = { primaryDraft = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("non_world_primary_ime_input"),
                                )
                            }
                        }
                    }
                }
            }
        }
        pumpManualFrames()

        // Measure unfocused PORTRAIT_STACKED primary pane height with IME visible.
        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(rootView), imeBottomPx = 300)
        }
        pumpManualFrames()
        val unfocusedPrimaryHeight =
            composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot().height

        // Focus primary text field and verify dynamic IME split weight expands the primary pane.
        val _ = composeRule.onNodeWithTag("non_world_primary_ime_input").performClick()
        pumpManualFrames()
        composeRule.onNodeWithTag("non_world_primary_ime_input").performTextInput("search")
        pumpManualFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_ime_input").assertIsFocused()
        val focusedPrimaryHeightBeforeTransition =
            composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected focused primary IME height ($focusedPrimaryHeightBeforeTransition) > unfocused ($unfocusedPrimaryHeight)",
            focusedPrimaryHeightBeforeTransition > unfocusedPrimaryHeight + 20.dp,
        )

        // Transition PORTRAIT_STACKED -> BOOK -> WIDE_HORIZONTAL -> PORTRAIT_STACKED while IME stays open.
        composeRule.runOnUiThread {
            splitMode = SplitCockpitMode.BOOK
            posture = bookPosture
        }
        pumpManualFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_ime_input").assertIsFocused()

        composeRule.runOnUiThread {
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL
            posture = WindowPostureState.FLAT
        }
        pumpManualFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_ime_input").assertIsFocused()

        composeRule.runOnUiThread {
            splitMode = SplitCockpitMode.PORTRAIT_STACKED
            posture = WindowPostureState.FLAT
        }
        pumpManualFrames()
        val _ = composeRule.onNodeWithTag("non_world_primary_ime_input")
            .assertIsFocused()
            .assertTextContains("search")
        val focusedPrimaryHeightAfterTransition =
            composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected focused primary IME height after posture round-trip ($focusedPrimaryHeightAfterTransition) to remain expanded above unfocused ($unfocusedPrimaryHeight)",
            focusedPrimaryHeightAfterTransition > unfocusedPrimaryHeight + 20.dp,
        )
    }
}
