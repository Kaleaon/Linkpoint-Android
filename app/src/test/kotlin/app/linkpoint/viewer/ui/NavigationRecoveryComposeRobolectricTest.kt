package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NavigationRecoveryComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun moreScreen_surfacesInventoryTileOnlyWhenInventoryHiddenFromPrimaryNav() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hiddenInventoryNav = NavDestination.COMPACT_ITEMS.filterNot { it == NavDestination.INVENTORY }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = hiddenInventoryNav,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_item_inventory").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun moreScreen_omitsInventoryTileWhenInventoryIsVisibleInPrimaryNav() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = NavDestination.COMPACT_ITEMS,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun headerActionIcons_expandedTopBarKeepsSettingsInsideAccountHubWithoutExtraTopBarIcon() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var settingsOpened = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                HeaderActionIcons(
                    balance = "L$ 1,000",
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onOpenSettings = { settingsOpened++ },
                    onLogout = {},
                    host = app.host,
                    forceCollapseSecondary = false,
                )
            }
        }
        composeRule.waitForIdle()

        // No permanent extra settings icon in the expanded top bar row
        assertEquals(0, composeRule.onAllNodesWithTag("topbar_settings_menu_item").fetchSemanticsNodes().size)

        // Open Account Hub sheet and tap the Settings fallback entry
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_settings_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun headerActionIcons_compactOverflowExposesSettingsFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var settingsOpened = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                HeaderActionIcons(
                    balance = "L$ 500",
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onOpenSettings = { settingsOpened++ },
                    onLogout = {},
                    host = app.host,
                    snack = snack,
                    isUltraCompactWidth = true,
                    forceCollapseSecondary = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_more_actions_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_settings_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
    }

    @Test
    fun metroOverflowMenuActions_includesDisplacedPivotDestination() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = mutableListOf<NavDestination>()
        val pivotWithoutInventory = NavDestination.COMPACT_PIVOT_ITEMS.filterNot { it == NavDestination.INVENTORY }
        var actionTags: List<String> = emptyList()

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val state = ShellChromeState(
                    title = "Linkpoint",
                    subtitle = "Morris",
                    balance = "L$ 500",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = { selected += it },
                    navLayout = NavigationLayoutProjection(pivotItems = pivotWithoutInventory),
                )
                val actions = metroOverflowMenuActions(
                    state = state,
                    includeHeaderActions = false,
                )
                actionTags = actions.mapNotNull { it.testTag }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Displaced pivot destination INVENTORY must appear in Metro overflow actions",
            "metro_appbar_dest_inventory" in actionTags,
        )
    }
}
