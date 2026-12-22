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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
    fun wideRailExposesLocalizedLabelsOnAllTabsWithoutDuplicateContentDescriptionAndMeetsTouchTargets() {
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

        val activeInteraction = composeRule.onNodeWithTag("nav_tab_${selected.testTagKey}")
        val _ = activeInteraction.assertWidthIsAtLeast(48.dp)
        val _ = activeInteraction.assertHeightIsAtLeast(48.dp)
        val activeNode = activeInteraction.fetchSemanticsNode()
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
            val interaction = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = interaction.assertWidthIsAtLeast(48.dp)
            val _ = interaction.assertHeightIsAtLeast(48.dp)
            val node = interaction.fetchSemanticsNode()
            val expectedLabel = app.getString(dest.railLabelRes)
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(false, node.config.getOrNull(SemanticsProperties.Selected))
            assertEquals(
                "Inactive PSP XMB wide-rail tab ${dest.name} must expose localized rail label via Text",
                listOf(expectedLabel),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )

            val contentDescriptions = node.config.getOrNull(SemanticsProperties.ContentDescription)
            if (dest == NavDestination.CHAT) {
                assertEquals(
                    "Inactive tab with unread badge must expose unread count without duplicating tab label",
                    listOf(expectedUnreadSemantics),
                    contentDescriptions,
                )
            } else {
                assertNull(
                    "Inactive tab ${dest.name} must not duplicate visible rail label in contentDescription",
                    contentDescriptions,
                )
            }
        }
    }

    @Test
    fun selectingInactiveWideRailTabUpdatesSelectionWhileKeepingVisibleLabelsWithoutDuplicateDescriptions() {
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
        assertEquals(true, mapNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            listOf(app.getString(NavDestination.MAP.railLabelRes)),
            mapNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(mapNode.config.getOrNull(SemanticsProperties.ContentDescription))

        val worldNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").fetchSemanticsNode()
        assertEquals(false, worldNode.config.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            listOf(app.getString(NavDestination.WORLD.railLabelRes)),
            worldNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(worldNode.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun compactCrossbarTabsMeetMinimum48dpTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(720.dp)) {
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
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        for (dest in NavDestination.COMPACT_ITEMS) {
            val interaction = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = interaction.assertWidthIsAtLeast(48.dp)
            val _ = interaction.assertHeightIsAtLeast(48.dp)
            val node = interaction.fetchSemanticsNode()
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertEquals(
                listOf(app.getString(dest.labelRes)),
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
        }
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
}
