package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying `NavDestination.GROUPS` as a first-class
 * primary destination: unread group notice badges, Stargate chevron sector mapping, LCARS
 * destination-keyed codes, `ScreenSubViewRegistry.SCREEN_GROUPS` resolution, end-to-end
 * compact Root swapping with `MoreScreen` recovery of displaced tabs, and wide-rail rendering
 * across Stargate and LCARS shells.
 */
@RunWith(RobolectricTestRunner::class)
class GroupsPrimaryNavDestinationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @After
    fun tearDown() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
    }

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        navLayout: NavigationLayoutProjection = NavigationLayoutProjection(compactItems = compactItems),
        badges: Map<NavDestination, Int> = emptyMap(),
    ): ShellChromeState = ShellChromeState(
        title = "Groups",
        subtitle = "Sandboxed Region · 128,128",
        balance = "L$500",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = badges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        compactItems = compactItems,
        navLayout = navLayout,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    fun badgesStargateSectorSubViewKeyAndLcarsCodesSupportGroups() {
        val badges = resolveShellDestinationBadges(
            chatUnread = ChatUnreadState(localCount = 2, imCounts = mapOf(UUID(0L, 1L) to 1)),
            unreadNotices = 4,
            pendingOffersCount = 3,
        )
        assertEquals(3, badges[NavDestination.CHAT])
        assertEquals(7, badges[NavDestination.FRIENDS])
        assertEquals(4, badges[NavDestination.GROUPS])

        val clamped = resolveShellDestinationBadges(
            chatUnread = ChatUnreadState(),
            unreadNotices = -2,
            pendingOffersCount = -1,
        )
        assertEquals(0, clamped[NavDestination.GROUPS])

        assertEquals(
            StargateChevronSector.CONTACTS,
            StargateChevronSector.forDestination(NavDestination.GROUPS),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_GROUPS,
            resolveSubViewKey(
                destination = NavDestination.GROUPS,
                activeMoreSubscreen = null,
                activeWorldToolName = null,
            ),
        )
        assertEquals(NavDestination.entries.toSet(), LCARS_DESTINATION_CODES.keys)
        assertTrue(LCARS_DESTINATION_CODES.keys.containsAll(NavDestination.ALL_ITEMS))
        assertTrue(LCARS_DESTINATION_CODES.getValue(NavDestination.GROUPS).isNotBlank())
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactRootGroupsSwapSurfacesDisplacedMapAndInventoryInMoreHubAndNavigatesBack() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Main(
                    host = host,
                    state = ConnectionState.CONNECTED,
                    worldViewportOverride = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Swap Groups into MAP slot -> MAP disappears from bottom bar, GROUPS appears.
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings {
                it.swap(NavigationLayoutSettings.KEY_MAP, NavigationLayoutSettings.KEY_GROUPS)
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("nav_tab_map").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertIsDisplayed()

        // Open More hub -> displaced MAP surfaces as more_item_nav_map and navigates back to MAP.
        val _ = composeRule.onNodeWithTag("nav_tab_more").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_nav_map").performScrollTo().assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("more_item_nav_map").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(500L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("MAP", host.activeAppTab.value)

        // Swap Groups into INVENTORY slot -> INVENTORY disappears from bottom bar and surfaces in More.
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings {
                NavigationLayoutSettings.DEFAULT.swap(
                    NavigationLayoutSettings.KEY_INVENTORY,
                    NavigationLayoutSettings.KEY_GROUPS,
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.onAllNodesWithTag("nav_tab_inventory").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("nav_tab_more").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(500L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_inventory").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun compactShellKeepsDefaultSixTabsAndShowsPinnedGroupsWithBadgeWhenOptedIn() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var compactItems by mutableStateOf(NavDestination.COMPACT_ITEMS)
        val badges = resolveShellDestinationBadges(
            chatUnread = ChatUnreadState(),
            unreadNotices = 5,
            pendingOffersCount = 1,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LinkpointNavChromeShell(
                    navChrome = LayoutPacks.DEFAULT.navChrome,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                        compactItems = compactItems,
                        badges = badges,
                    ),
                    content = { Text("body", modifier = Modifier.testTag("shell_body")) },
                )
            }
        }

        // Default 6-item compact bar does not include Groups.
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertIsDisplayed()

        // Opting in swaps Groups into the Map slot and renders its unread group notice badge.
        composeRule.runOnUiThread {
            compactItems = NavDestination.resolveCompactItems(NavDestination.MAP)
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("nav_tab_map").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("5", useUnmergedTree = true).assertExists()

        val _ = composeRule.onNodeWithTag("nav_tab_groups").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.GROUPS, selected)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun stargateAndLcarsWideRailsRenderGroupsDestination() {
        var selected by mutableStateOf(NavDestination.GROUPS)
        val badges = mapOf(NavDestination.GROUPS to 3)
        val socialLayout = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("stargate"), layout = LayoutPacks.byKey("stargate")) {
                StargateCommandShell(
                    state = makeState(
                        isWide = true,
                        selected = selected,
                        onSelect = { selected = it },
                        navLayout = socialLayout,
                        badges = badges,
                    ),
                    content = { Text("groups_body", modifier = Modifier.testTag("stargate_groups_body")) },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertExists()
        val _ = composeRule.onNodeWithTag("stargate_groups_body").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun lcarsWideRailRendersGroupsCodeWithoutIndexErrors() {
        var selected by mutableStateOf(NavDestination.GROUPS)
        val socialLayout = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars"), layout = LayoutPacks.byKey("lcars")) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.LCARS_SPLIT_FRAME,
                    state = makeState(
                        isWide = true,
                        selected = selected,
                        onSelect = { selected = it },
                        navLayout = socialLayout,
                        badges = mapOf(NavDestination.GROUPS to 2),
                    ),
                    content = { Text("lcars_groups_body", modifier = Modifier.testTag("lcars_groups_body")) },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertExists()
        val _ = composeRule.onNodeWithText(LCARS_DESTINATION_CODES.getValue(NavDestination.GROUPS), useUnmergedTree = true)
            .assertExists()
        val _ = composeRule.onNodeWithTag("lcars_groups_body").assertIsDisplayed()
    }
}
