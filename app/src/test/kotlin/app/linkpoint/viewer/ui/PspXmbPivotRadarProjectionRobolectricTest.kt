package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PspXmbPivotRadarProjectionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactModeProjectsHiddenRadarToFriendsAcrossPivotStripDotAxisAndBottomCrossbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val defaultProjection = NavigationLayoutProjection.DEFAULT
        val customWithRadarProjection = NavigationLayoutProjection(
            pivotItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.RADAR,
            ),
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var navLayout by mutableStateOf(defaultProjection)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(412.dp).height(840.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            viewportWidthDp = 412.dp,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                            navLayout = navLayout,
                            layout = LayoutPacks.PSP_XMB,
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Selecting RADAR (absent from default pivotItems) highlights FRIENDS on the top pivot strip,
        // dot axis, and bottom compact crossbar in unison.
        composeRule.runOnUiThread { selected = NavDestination.RADAR }
        composeRule.waitForIdle()

        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.WORLD.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val _ = composeRule
            .onNodeWithTag("xmb_pivot_active_bar_${NavDestination.FRIENDS.testTagKey}", useUnmergedTree = true)
            .assertExists()
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        val friendsDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.FRIENDS.testTagKey}")
            .getUnclippedBoundsInRoot().width
        val worldDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}")
            .getUnclippedBoundsInRoot().width
        assertTrue(
            "Projected FRIENDS dot ($friendsDotWidth) should be wider than inactive WORLD dot ($worldDotWidth)",
            friendsDotWidth > worldDotWidth,
        )

        // When a custom layout explicitly includes RADAR in pivotItems, RADAR selects itself
        // directly on the pivot strip and dot axis while the bottom crossbar still projects to FRIENDS.
        composeRule.runOnUiThread { navLayout = customWithRadarProjection }
        composeRule.waitForIdle()

        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val _ = composeRule
            .onNodeWithTag("xmb_pivot_active_bar_${NavDestination.RADAR.testTagKey}", useUnmergedTree = true)
            .assertExists()
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val radarDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.RADAR.testTagKey}")
            .getUnclippedBoundsInRoot().width
        val inactiveFriendsDotWidth = composeRule
            .onNodeWithTag("xmb_pivot_dot_${NavDestination.FRIENDS.testTagKey}")
            .getUnclippedBoundsInRoot().width
        assertTrue(
            "Direct RADAR dot ($radarDotWidth) should be wider than inactive FRIENDS dot ($inactiveFriendsDotWidth)",
            radarDotWidth > inactiveFriendsDotWidth,
        )
    }
}
