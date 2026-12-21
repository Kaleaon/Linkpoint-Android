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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PspXmbShellAccessibilityRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wideRailExposesLocalizedNamesOnAllInactiveTabsWithoutDuplicatingActiveLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = NavDestination.WORLD
        val unreadCount = 3
        val expectedUnreadSemantics = app.resources.getQuantityString(
            R.plurals.shell_tab_unread_count,
            unreadCount,
            unreadCount,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = mapOf(NavDestination.CHAT to unreadCount),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val activeNode = composeRule.onNodeWithTag("nav_tab_${selected.testTagKey}").fetchSemanticsNode()
        val activeLabel = app.getString(selected.railLabelRes)
        assertEquals(Role.Tab, activeNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, activeNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf(activeLabel), activeNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(
            "Active wide-rail tab must not set duplicate contentDescription",
            activeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val inactiveDestinations = NavDestination.ALL_ITEMS.filterNot { it == selected }
        assertEquals(11, inactiveDestinations.size)

        for (dest in inactiveDestinations) {
            val node = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val expectedLabel = app.getString(dest.railLabelRes)
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(false, node.config.getOrNull(SemanticsProperties.Selected))
            assertNull(
                "Inactive PSP XMB wide-rail tab ${dest.name} should keep icon-only layout without Text",
                node.config.getOrNull(SemanticsProperties.Text),
            )

            val contentDescriptions = node.config.getOrNull(SemanticsProperties.ContentDescription)
            if (dest == NavDestination.CHAT) {
                assertEquals(
                    "Inactive tab with unread badge must expose tab label followed by unread count",
                    listOf(expectedLabel, expectedUnreadSemantics),
                    contentDescriptions,
                )
            } else {
                assertEquals(
                    "Inactive tab ${dest.name} must expose localized rail label via contentDescription",
                    listOf(expectedLabel),
                    contentDescriptions,
                )
            }
        }
    }

    @Test
    fun selectingInactiveWideRailTabTransfersSemanticsBetweenTextAndContentDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            var selected by remember { mutableStateOf(NavDestination.WORLD) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()

        val mapNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(NavDestination.MAP.railLabelRes)),
            mapNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(mapNode.config.getOrNull(SemanticsProperties.ContentDescription))

        val worldNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").fetchSemanticsNode()
        assertNull(worldNode.config.getOrNull(SemanticsProperties.Text))
        assertEquals(
            listOf(app.getString(NavDestination.WORLD.railLabelRes)),
            worldNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun dockedWideRailDestinationAvoidsDuplicateContentDescriptionWhilePreservingUnreadBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val unreadCount = 2
        val expectedUnreadSemantics = app.resources.getQuantityString(
            R.plurals.shell_tab_unread_count,
            unreadCount,
            unreadCount,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = mapOf(NavDestination.CHAT to unreadCount),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            dockedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val dockedChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        val chatLabel = app.getString(NavDestination.CHAT.railLabelRes)
        assertEquals(listOf(chatLabel), dockedChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        val dockedDescriptions = dockedChatNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(dockedDescriptions.contains(expectedUnreadSemantics))
        assertFalse(dockedDescriptions.contains(chatLabel))
    }

    @Test
    fun compactModeRendersTopPivotStripAndFiveDotAxisSynchronizedWithBottomCrossbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selected,
                            onSelectDestination = { selected = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertExists()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_dot_axis").assertExists()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertExists()
        composeRule.onNodeWithTag("shell_psp_xmb_rail").assertDoesNotExist()

        for (dest in NavDestination.COMPACT_PIVOT_ITEMS) {
            val pivotTab = composeRule.onNodeWithTag("xmb_pivot_tab_${dest.testTagKey}")
            val _ = pivotTab.assertExists()
            val _ = pivotTab.assertWidthIsAtLeast(48.dp)
            val _ = pivotTab.assertHeightIsAtLeast(48.dp)
            val node = pivotTab.fetchSemanticsNode()
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(dest == NavDestination.WORLD, node.config.getOrNull(SemanticsProperties.Selected))
            val _ = composeRule.onNodeWithTag("xmb_pivot_dot_${dest.testTagKey}").assertExists()
        }

        // Active dot is larger than inactive dots
        val activeDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot().width
        val inactiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Active dot ($activeDotWidth) should be wider than inactive dot ($inactiveDotWidth)", activeDotWidth > inactiveDotWidth)

        // Tapping a pivot tab updates selected destination, pivot selection, dot axis, and bottom crossbar
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val newActiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.INVENTORY.testTagKey}").getUnclippedBoundsInRoot().width
        val oldActiveDotWidth = composeRule.onNodeWithTag("xmb_pivot_dot_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot().width
        assertTrue("Newly active dot ($newActiveDotWidth) should be wider than deactivated dot ($oldActiveDotWidth)", newActiveDotWidth > oldActiveDotWidth)

        // Tapping a bottom crossbar tab updates top pivot strip and dot axis
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.CHAT.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.INVENTORY.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        // Tapping RADAR in top pivot strip selects RADAR and projects to FRIENDS on bottom crossbar
        val _ = composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.RADAR, selected)
        assertEquals(
            true,
            composeRule.onNodeWithTag("xmb_pivot_tab_${NavDestination.RADAR.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
    }

    @Test
    fun wideModeHidesCompactPivotStripAndShowsWideRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_rail").assertExists()
        composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_psp_xmb_dot_axis").assertDoesNotExist()
    }
}
