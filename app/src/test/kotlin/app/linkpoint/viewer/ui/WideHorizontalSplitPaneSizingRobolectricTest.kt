package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSplitCockpitWorldPaneBounds
import app.linkpoint.viewer.ui.components.SplitCockpitWorldPaneBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WideHorizontalSplitPaneSizingRobolectricTest {
    @get:Rule
    val timeoutRule = TestTimeoutRule.seconds(60)

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertRootSplitCockpitCapsAt420Dp(viewportWidthDp: Int) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w${viewportWidthDp}dp-h800dp-land")
        var publishedBounds: SplitCockpitWorldPaneBounds? = null
        var densityValue = 1f
        composeRule.setContent {
            val density = LocalDensity.current
            densityValue = density.density
            val widthPx = with(density) { viewportWidthDp.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            val geometry = resolveWideHorizontalSplitGeometry(
                containerWidthDp = viewportWidthDp.toFloat(),
                floatingStartInsetDp = 108f,
                dividerWidthDp = 1f,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalShellOverlayInsets provides PaddingValues(start = 108.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RootSplitCockpitContent(
                        host = app.host,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        currentPosture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerMaxWidthPx = widthPx,
                        containerMaxHeightPx = heightPx,
                        worldWeight = geometry.primaryWeight,
                        dockedWeight = geometry.secondaryWeight,
                        wideHorizontalSecondaryWidthDp = geometry.secondaryWidthDp.dp,
                        mountWorldViewport = true,
                        splitPaneTab = SplitCockpitPane.CHAT,
                        onSelectSplitPaneTab = {},
                        onCollapseSplitCockpit = {},
                        onNavigateToDestination = {},
                        onNavigateToMoreSubscreen = {},
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            publishedBounds = LocalSplitCockpitWorldPaneBounds.current
                            Box(Modifier.fillMaxSize())
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val primaryBounds = composeRule.onNodeWithTag("world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("world_split_secondary_pane").getUnclippedBoundsInRoot()

        assertEquals(420f, secondaryBounds.width.value, 2f)
        val expectedUnobstructedPrimary = (viewportWidthDp - 108) - 420f
        assertEquals(expectedUnobstructedPrimary, primaryBounds.width.value - 108f, 2f)
        assertNotNull(publishedBounds)
        assertEquals(primaryBounds.width.value, publishedBounds!!.widthPx / densityValue, 2f)
    }

    private fun assertNonWorldSplitSizing(
        postRailWidthDp: Int,
        expectedSecondaryDp: Float,
        expectedPrimaryDp: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w${postRailWidthDp}dp-h800dp-land")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { postRailWidthDp.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.mainClock.advanceTimeByFrame()

        val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane").getUnclippedBoundsInRoot()

        assertEquals(expectedSecondaryDp, secondaryBounds.width.value, 2f)
        assertEquals(expectedPrimaryDp, primaryBounds.width.value, 2f)
    }

    @Test
    fun rootSplitCockpitContent_capsSecondaryAt420DpOn1280DpWith108DpRail() {
        assertRootSplitCockpitCapsAt420Dp(1280)
    }

    @Test
    fun rootSplitCockpitContent_capsSecondaryAt420DpOn1400DpWith108DpRail() {
        assertRootSplitCockpitCapsAt420Dp(1400)
    }

    @Test
    fun nonWorldSplitHost_clampsSecondaryTo320DpOn840DpPostRail() {
        assertNonWorldSplitSizing(postRailWidthDp = 840, expectedSecondaryDp = 320f, expectedPrimaryDp = 520f)
    }

    @Test
    fun nonWorldSplitHost_capsSecondaryAt420DpOn1172DpPostRail() {
        assertNonWorldSplitSizing(postRailWidthDp = 1172, expectedSecondaryDp = 420f, expectedPrimaryDp = 752f)
    }

    @Test
    fun nonWorldSplitHost_capsSecondaryAt420DpOn1292DpPostRail() {
        assertNonWorldSplitSizing(postRailWidthDp = 1292, expectedSecondaryDp = 420f, expectedPrimaryDp = 872f)
    }

    @Test
    fun foldableTwoPaneScaffold_nullBoundedWidthPreservesCustomWeightsForBuildStudio() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 1280.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    FoldableTwoPaneScaffold(
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        primaryWeight = 1.05f,
                        secondaryWeight = 0.95f,
                        primaryContent = { paneModifier ->
                            Box(paneModifier.testTag("build_studio_primary_pane"))
                        },
                        secondaryContent = { paneModifier ->
                            Box(paneModifier.testTag("build_studio_secondary_pane"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val primaryBounds = composeRule.onNodeWithTag("build_studio_primary_pane").getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule.onNodeWithTag("build_studio_secondary_pane").getUnclippedBoundsInRoot()

        assertEquals(1279f * (1.05f / 2f), primaryBounds.width.value, 3f)
        assertEquals(1279f * (0.95f / 2f), secondaryBounds.width.value, 3f)
    }
}
