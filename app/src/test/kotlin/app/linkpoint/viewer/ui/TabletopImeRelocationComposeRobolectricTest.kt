package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that tabletop soft-keyboard starvation relocates
 * the focused pane above the physical hinge across [FoldableTwoPaneScaffold], [LoginScreen],
 * [RootSplitCockpitContent], [NonWorldSplitHost], and [OfflineBuildStudioScreen] with usable
 * height, preserved focus/drafts, and zero slot disposals.
 */
@RunWith(RobolectricTestRunner::class)
class TabletopImeRelocationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun pumpFrames(count: Int = 4) {
        repeat(count) {
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun dispatchSafeAreaAndImeInsets(
        view: View,
        statusBarTopPx: Int,
        displayCutoutTopPx: Int,
        imeBottomPx: Int,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarTopPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, displayCutoutTopPx, 0, 0))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_promotesFocusedBottomAndTopPanesAboveHingeWithZeroDisposals() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var primaryDisposals = 0
        var secondaryDisposals = 0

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
                                        .testTag("relocation_trailing_bar"),
                                )
                            },
                            primaryContent = { paneModifier ->
                                var topDraft by remember { mutableStateOf("") }
                                DisposableEffect(Unit) {
                                    onDispose { primaryDisposals++ }
                                }
                                Column(paneModifier.testTag("relocation_primary_pane")) {
                                    BasicTextField(
                                        value = topDraft,
                                        onValueChange = { topDraft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("relocation_top_input"),
                                    )
                                }
                            },
                            secondaryContent = { paneModifier ->
                                var bottomDraft by remember { mutableStateOf("") }
                                DisposableEffect(Unit) {
                                    onDispose { secondaryDisposals++ }
                                }
                                Column(paneModifier.testTag("relocation_secondary_pane")) {
                                    BasicTextField(
                                        value = bottomDraft,
                                        onValueChange = { bottomDraft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("relocation_bottom_input"),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Focus bottom pane input and type before keyboard shrinks container.
        val _ = composeRule.onNodeWithTag("relocation_bottom_input").performClick()
        composeRule.onNodeWithTag("relocation_bottom_input").performTextInput("Bottom draft")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("relocation_bottom_input")
            .assertIsFocused()
            .assertTextContains("Bottom draft")

        // Shrink container to simulate IME starving lower pane (50dp < 200dp).
        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()

        val relocatedBottomPane = composeRule.onNodeWithTag("relocation_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(0f, relocatedBottomPane.top.value, 1f)
        assertTrue(
            "Relocated bottom pane must stay above hinge top (390dp), got bottom=${relocatedBottomPane.bottom}",
            relocatedBottomPane.bottom.value <= 391f,
        )
        assertTrue(
            "Relocated bottom pane must have >= ${DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP}dp height, got ${relocatedBottomPane.height}",
            relocatedBottomPane.height.value >= DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP,
        )
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("relocation_trailing_bar").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("relocation_bottom_input")
            .assertIsFocused()
            .assertTextContains("Bottom draft")
        assertEquals(0, primaryDisposals)
        assertEquals(0, secondaryDisposals)

        // Close keyboard: both panes and hinge spacer restore cleanly with zero disposals.
        composeRule.runOnIdle { containerHeightPx = 800f }
        composeRule.waitForIdle()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
        val _ = composeRule.onNodeWithTag("relocation_trailing_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("relocation_bottom_input").assertTextContains("Bottom draft")
        assertEquals(0, primaryDisposals)
        assertEquals(0, secondaryDisposals)

        // 2. Focus top pane input and open keyboard: upper pane stays above hinge, occluded lower pane & trailing bar hide.
        val _ = composeRule.onNodeWithTag("relocation_top_input").performClick()
        composeRule.onNodeWithTag("relocation_top_input").performTextInput("Top draft")
        composeRule.waitForIdle()
        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()

        val focusedTopPane = composeRule.onNodeWithTag("relocation_primary_pane").getUnclippedBoundsInRoot()
        assertEquals(0f, focusedTopPane.top.value, 1f)
        assertEquals(390f, focusedTopPane.bottom.value, 1f)
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("relocation_trailing_bar").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("relocation_top_input")
            .assertIsFocused()
            .assertTextContains("Top draft")
        assertEquals(0, primaryDisposals)
        assertEquals(0, secondaryDisposals)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_relocatedBottomPaneReceivesTopOverlayInsetsAndRestoresOnClose() {
        assertRelocatedBottomPaneOverlayInsets(swapPanesInTabletop = false)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_swappedRelocatedBottomPaneReceivesTopOverlayInsetsAndRestoresOnClose() {
        assertRelocatedBottomPaneOverlayInsets(swapPanesInTabletop = true)
    }

    private fun assertRelocatedBottomPaneOverlayInsets(swapPanesInTabletop: Boolean) {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        val shellInsets = PaddingValues(start = 12.dp, top = 56.dp, end = 16.dp, bottom = 64.dp)
        var containerHeightPx by mutableFloatStateOf(800f)
        var primaryInsets by mutableStateOf(PaddingValues(0.dp))
        var secondaryInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
                LocalShellOverlayInsets provides shellInsets,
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
                            swapPanesInTabletop = swapPanesInTabletop,
                            primaryContent = { paneModifier ->
                                primaryInsets = LocalShellOverlayInsets.current
                                var draft by remember { mutableStateOf("") }
                                Column(paneModifier.testTag("overlay_primary_pane")) {
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("overlay_primary_input"),
                                    )
                                }
                            },
                            secondaryContent = { paneModifier ->
                                secondaryInsets = LocalShellOverlayInsets.current
                                var draft by remember { mutableStateOf("") }
                                Column(paneModifier.testTag("overlay_secondary_pane")) {
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("overlay_secondary_input"),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bottomInputTag = if (swapPanesInTabletop) "overlay_primary_input" else "overlay_secondary_input"
        fun observedTopInsets(): PaddingValues = if (swapPanesInTabletop) secondaryInsets else primaryInsets
        fun observedBottomInsets(): PaddingValues = if (swapPanesInTabletop) primaryInsets else secondaryInsets

        // Before keyboard opens: top slot gets top overlay padding, bottom slot gets bottom overlay padding.
        assertEquals(56.dp, observedTopInsets().calculateTopPadding())
        assertEquals(0.dp, observedTopInsets().calculateBottomPadding())
        assertEquals(0.dp, observedBottomInsets().calculateTopPadding())
        assertEquals(64.dp, observedBottomInsets().calculateBottomPadding())
        assertEquals(12.dp, observedBottomInsets().calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(16.dp, observedBottomInsets().calculateEndPadding(LayoutDirection.Ltr))

        // Focus bottom slot input and shrink container to relocate it above the hinge.
        val _ = composeRule.onNodeWithTag(bottomInputTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(bottomInputTag).assertIsFocused()

        composeRule.runOnIdle { containerHeightPx = 460f }
        composeRule.waitForIdle()

        assertEquals(56.dp, observedBottomInsets().calculateTopPadding())
        assertEquals(0.dp, observedBottomInsets().calculateBottomPadding())
        assertEquals(12.dp, observedBottomInsets().calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(16.dp, observedBottomInsets().calculateEndPadding(LayoutDirection.Ltr))

        // Close keyboard: bottom slot restores bottomOverlayInsets cleanly.
        composeRule.runOnIdle { containerHeightPx = 800f }
        composeRule.waitForIdle()

        assertEquals(0.dp, observedBottomInsets().calculateTopPadding())
        assertEquals(64.dp, observedBottomInsets().calculateBottomPadding())
        assertEquals(56.dp, observedTopInsets().calculateTopPadding())
        assertEquals(0.dp, observedTopInsets().calculateBottomPadding())
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun loginScreen_tabletopImeRelocatesFocusedBottomFormAboveHingeAndRestoresOnClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.prefs.gridKey = Grid.AGNI.key
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val initialSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, initialSpacer.top.value, 1f)
        val initialForm = composeRule.onNodeWithTag("login_scroll_container").getUnclippedBoundsInRoot()
        assertTrue("Login form starts below hinge in tabletop two-pane (top=${initialForm.top})", initialForm.top.value >= 409f)

        val _ = composeRule.onNodeWithTag("login_name_input").performScrollTo().performClick()
        composeRule.onNodeWithTag("login_name_input").performTextInput("TabletopExplorer")
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        composeRule.runOnIdle { dispatchImeInsets(view, imeBottomPx = 340) }
        composeRule.waitForIdle()

        val relocatedForm = composeRule.onNodeWithTag("login_scroll_container").getUnclippedBoundsInRoot()
        assertEquals(0f, relocatedForm.top.value, 1f)
        assertTrue(
            "Relocated login form must stay above hinge (bottom=${relocatedForm.bottom})",
            relocatedForm.bottom.value <= 391f,
        )
        assertTrue(
            "Relocated login form must have >= ${DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP}dp height (got ${relocatedForm.height})",
            relocatedForm.height.value >= DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP,
        )
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("login_name_input")
            .assertIsFocused()
            .assertTextContains("TabletopExplorer")

        // Close IME -> restores two-pane layout around hinge without losing draft text.
        composeRule.runOnIdle { dispatchImeInsets(view, imeBottomPx = 0) }
        composeRule.waitForIdle()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        val _ = composeRule.onNodeWithTag("login_name_input").assertTextContains("TabletopExplorer")
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun rootSplitCockpitContent_tabletopImeRelocatesDockedChatAboveHingeWithZeroViewportDisposals() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var viewportDisposals = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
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
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.TABLETOP,
                            currentPosture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = 600f,
                            containerMaxHeightPx = containerHeightPx,
                            worldWeight = 0.5f,
                            dockedWeight = 0.5f,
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
        }
        pumpFrames()

        val chatInput = composeRule.onNodeWithTag("chat_composer_input")
        val _ = chatInput.performClick()
        chatInput.performTextInput("Hello tabletop world")
        pumpFrames()

        // Simulate IME shrinking container to 460dp -> docked chat pane promotes above hinge with zero viewport disposals.
        containerHeightPx = 460f
        pumpFrames()

        val relocatedChatPane = composeRule.onNodeWithTag("world_split_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(0f, relocatedChatPane.top.value, 1f)
        assertTrue(
            "Relocated docked chat pane must stay above hinge (bottom=${relocatedChatPane.bottom})",
            relocatedChatPane.bottom.value <= 391f,
        )
        assertTrue(
            "Relocated docked chat pane must have >= ${DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP}dp height (got ${relocatedChatPane.height})",
            relocatedChatPane.height.value >= DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP,
        )
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertIsFocused()
            .assertTextContains("Hello tabletop world")
        assertEquals("World viewport slot must never be disposed during tabletop IME relocation", 0, viewportDisposals)

        // Close IME -> restores split with zero viewport disposals.
        containerHeightPx = 800f
        pumpFrames()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(0, viewportDisposals)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_tabletopImeRelocatesFocusedLowerPaneAboveHingeWithZeroDisposals() {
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
                            var primaryDraft by remember { mutableStateOf("") }
                            DisposableEffect(Unit) {
                                onDispose { primaryDisposals++ }
                            }
                            Column(Modifier.fillMaxSize().testTag("non_world_relocation_primary")) {
                                BasicTextField(
                                    value = primaryDraft,
                                    onValueChange = { primaryDraft = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("non_world_primary_input"),
                                )
                            }
                        }
                    }
                }
            }
        }
        pumpFrames()

        // Focus top primary pane input and open keyboard -> stays above hinge with zero disposals.
        val _ = composeRule.onNodeWithTag("non_world_primary_input").performClick()
        composeRule.onNodeWithTag("non_world_primary_input").performTextInput("Split note")
        pumpFrames()

        containerHeightPx = 460f
        pumpFrames()

        val relocatedPrimary = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        assertEquals(0f, relocatedPrimary.top.value, 1f)
        assertTrue(relocatedPrimary.bottom.value <= 391f)
        assertTrue(relocatedPrimary.height.value >= DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP)
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("non_world_primary_input")
            .assertIsFocused()
            .assertTextContains("Split note")
        assertEquals(0, primaryDisposals)

        // Close keyboard -> restores split.
        containerHeightPx = 800f
        pumpFrames()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(0, primaryDisposals)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun offlineBuildStudioScreen_tabletopImeRelocatesFocusedInspectorAboveHinge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val state = OfflineBuildStudioState()
        val _ = state.createPrim()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().imePadding()) {
                        OfflineBuildStudioScreen(state = state)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialInspector = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue("Inspector starts below hinge in tabletop", initialInspector.top.value >= 409f)

        val nameField = composeRule.onNodeWithText(app.getString(R.string.world_build_studio_name))
        val _ = nameField.performScrollTo()
        val _ = nameField.performClick()
        nameField.performTextInput(" Bench")
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        composeRule.runOnIdle { dispatchImeInsets(view, imeBottomPx = 340) }
        composeRule.waitForIdle()

        val relocatedInspector = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Relocated Build Studio inspector must stay above hinge (bottom=${relocatedInspector.bottom})",
            relocatedInspector.bottom.value <= 391f,
        )
        assertTrue(
            "Relocated Build Studio inspector must have >= ${DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP}dp height (got ${relocatedInspector.height})",
            relocatedInspector.height.value >= DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP,
        )
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())

        // Close IME -> restores inspector below hinge.
        composeRule.runOnIdle { dispatchImeInsets(view, imeBottomPx = 0) }
        composeRule.waitForIdle()
        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTwoPaneScaffold_relocatedBottomPaneAppliesAndConsumesTopSafeAreaChromePadding() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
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
                            primaryContent = { paneModifier ->
                                Box(paneModifier.testTag("safe_area_primary_pane"))
                            },
                            secondaryContent = { paneModifier ->
                                var draft by remember { mutableStateOf("") }
                                Column(paneModifier.testTag("safe_area_secondary_pane")) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .safeAreaChromePadding(WindowInsetsSides.Top)
                                            .testTag("safe_area_secondary_inner_header"),
                                    ) {
                                        BasicTextField(
                                            value = draft,
                                            onValueChange = { draft = it },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("safe_area_bottom_input"),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        composeRule.runOnIdle {
            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 36,
                displayCutoutTopPx = 44,
                imeBottomPx = 0,
            )
        }
        composeRule.waitForIdle()

        // Pre-IME: bottom pane starts immediately below hinge (410dp) with zero top safe-area gap.
        val initialSecondary = composeRule.onNodeWithTag("safe_area_secondary_pane").getUnclippedBoundsInRoot()
        val initialInput = composeRule.onNodeWithTag("safe_area_bottom_input").getUnclippedBoundsInRoot()
        assertEquals(410f, initialSecondary.top.value, 1f)
        assertEquals(410f, initialInput.top.value, 1f)

        // Focus bottom input and relocate above hinge -> top safe-area padding (44dp) applied once and consumed.
        val _ = composeRule.onNodeWithTag("safe_area_bottom_input").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 36,
                displayCutoutTopPx = 44,
                imeBottomPx = 340,
            )
            containerHeightPx = 460f
        }
        composeRule.waitForIdle()

        val relocatedSecondary = composeRule.onNodeWithTag("safe_area_secondary_pane").getUnclippedBoundsInRoot()
        val relocatedInput = composeRule.onNodeWithTag("safe_area_bottom_input").getUnclippedBoundsInRoot()
        assertEquals(
            "Relocated bottom pane must clear 44dp display cutout / status bar",
            44f,
            relocatedSecondary.top.value,
            1f,
        )
        assertEquals(
            "Inner safeAreaChromePadding(Top) must not double-pad once scaffold consumes top insets",
            44f,
            relocatedInput.top.value,
            1f,
        )
        assertTrue(
            "Relocated bottom pane must stay above hinge (bottom=${relocatedSecondary.bottom})",
            relocatedSecondary.bottom.value <= 391f,
        )

        // Close keyboard -> bottom pane returns below hinge with zero top safe-area gap.
        composeRule.runOnIdle {
            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 36,
                displayCutoutTopPx = 44,
                imeBottomPx = 0,
            )
            containerHeightPx = 800f
        }
        composeRule.waitForIdle()

        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val restoredSecondary = composeRule.onNodeWithTag("safe_area_secondary_pane").getUnclippedBoundsInRoot()
        val restoredInput = composeRule.onNodeWithTag("safe_area_bottom_input").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
        assertEquals(410f, restoredSecondary.top.value, 1f)
        assertEquals(410f, restoredInput.top.value, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun rootSplitCockpitContent_relocatedDockedChatHeaderClearsStatusBarAndDisplayCutout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var rootView: View? = null

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(600f, 800f, tabletopPosture),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val stubWorldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit =
                        remember {
                            { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport_safe_area"))
                            }
                        }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(containerHeightPx.dp),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.TABLETOP,
                            currentPosture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = 600f,
                            containerMaxHeightPx = containerHeightPx,
                            worldWeight = 0.5f,
                            dockedWeight = 0.5f,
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
        }
        pumpFrames()

        val view = requireNotNull(rootView)
        dispatchSafeAreaAndImeInsets(
            view = view,
            statusBarTopPx = 32,
            displayCutoutTopPx = 44,
            imeBottomPx = 0,
        )
        pumpFrames()

        val _ = composeRule.onNodeWithTag("chat_composer_input").performClick()
        pumpFrames()

        dispatchSafeAreaAndImeInsets(
            view = view,
            statusBarTopPx = 32,
            displayCutoutTopPx = 44,
            imeBottomPx = 340,
        )
        containerHeightPx = 460f
        pumpFrames()

        val relocatedPane = composeRule.onNodeWithTag("world_split_secondary_pane").getUnclippedBoundsInRoot()
        val relocatedClose = composeRule.onNodeWithTag("split_cockpit_collapse").getUnclippedBoundsInRoot()
        assertTrue(
            "Relocated docked chat pane must clear 44dp display cutout/status bar (top=${relocatedPane.top})",
            relocatedPane.top.value >= 43f,
        )
        assertTrue(
            "Relocated ThemedToolPanel Close button must clear 44dp display cutout/status bar (top=${relocatedClose.top})",
            relocatedClose.top.value >= 43f,
        )
        assertTrue(
            "Relocated docked chat pane must stay above hinge (bottom=${relocatedPane.bottom})",
            relocatedPane.bottom.value <= 391f,
        )

        // Close IME -> restores below hinge with zero top safe-area gap.
        dispatchSafeAreaAndImeInsets(
            view = view,
            statusBarTopPx = 32,
            displayCutoutTopPx = 44,
            imeBottomPx = 0,
        )
        containerHeightPx = 800f
        pumpFrames()

        val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val restoredPane = composeRule.onNodeWithTag("world_split_secondary_pane").getUnclippedBoundsInRoot()
        assertEquals(390f, restoredSpacer.top.value, 1f)
        assertEquals(410f, restoredSpacer.bottom.value, 1f)
        assertEquals(410f, restoredPane.top.value, 1f)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonWorldSplitHost_relocatedDualPaneInventoryHeaderClearsStatusBarAndDisplayCutout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        var containerHeightPx by mutableFloatStateOf(800f)
        var rootView: View? = null

        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val invFlow = invField.get(host.session) as MutableStateFlow<InventoryState>

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        val prevInv = invFlow.value
        val prevState = stateFlow.value
        invFlow.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        stateFlow.value = ConnectionState.CONNECTED
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                rootView = LocalView.current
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
                                host = host,
                                destination = NavDestination.INVENTORY,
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
                                Box(Modifier.fillMaxSize().testTag("non_world_inventory_primary_stub"))
                            }
                        }
                    }
                }
            }
            pumpFrames()

            val view = requireNotNull(rootView)
            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 32,
                displayCutoutTopPx = 44,
                imeBottomPx = 0,
            )
            pumpFrames()

            val secondarySearchInput = composeRule.onNode(
                hasTestTag("inventory_search_input") and
                    hasAnyAncestor(hasTestTag("inventory_dual_pane_secondary_host")),
            )
            val _ = secondarySearchInput.performClick()
            pumpFrames()

            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 32,
                displayCutoutTopPx = 44,
                imeBottomPx = 340,
            )
            containerHeightPx = 460f
            pumpFrames()

            val relocatedSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
            val relocatedInventoryHost = composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").getUnclippedBoundsInRoot()
            assertTrue(
                "Relocated non-world secondary pane must clear 44dp display cutout/status bar (top=${relocatedSecondary.top})",
                relocatedSecondary.top.value >= 43f,
            )
            assertTrue(
                "Relocated dual-pane Inventory header host must clear 44dp display cutout/status bar (top=${relocatedInventoryHost.top})",
                relocatedInventoryHost.top.value >= 43f,
            )
            assertTrue(
                "Relocated non-world secondary pane must stay above hinge (bottom=${relocatedSecondary.bottom})",
                relocatedSecondary.bottom.value <= 391f,
            )

            // Close IME -> restores below hinge with zero top safe-area gap.
            dispatchSafeAreaAndImeInsets(
                view = view,
                statusBarTopPx = 32,
                displayCutoutTopPx = 44,
                imeBottomPx = 0,
            )
            containerHeightPx = 800f
            pumpFrames()

            val restoredSpacer = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
            val restoredSecondary = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()
            assertEquals(390f, restoredSpacer.top.value, 1f)
            assertEquals(410f, restoredSpacer.bottom.value, 1f)
            assertEquals(410f, restoredSecondary.top.value, 1f)
        } finally {
            host.inventoryPaneCoordinator.setDualPaneEnabled(false)
            invFlow.value = prevInv
            stateFlow.value = prevState
        }
    }
}
