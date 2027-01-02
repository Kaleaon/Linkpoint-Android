package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeopleHubChromeWidthPolicyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressPeopleHubChromeAndSubViewBarAlignAcrossAllTabsAndResetOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID(0L, 42L)
        val recentId = UUID(0L, 84L)
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        var showPeopleHub by mutableStateOf(true)

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null
            setSessionFlow(
                host.session,
                "_friends",
                listOf(
                    Friend(
                        id = friendId,
                        name = "Alice Example",
                        online = true,
                        rightsGiven = FriendRights.ONLINE,
                        rightsHas = FriendRights.ONLINE,
                    ),
                ),
            )
            (host.session.autoPilot as MutableStateFlow<AutoPilotState>).value = AutoPilotState.WalkingTo(
                label = "Town Square",
                targetX = 128f,
                targetY = 128f,
                targetZ = 25f,
                distanceMeters = 24f,
            )
            host.session.hydrateRecentPeople(
                listOf(
                    RecentPerson(
                        id = recentId,
                        name = "Kira Vance",
                        source = RecentInteractionSource.LOCAL_CHAT,
                        lastSeenAtMs = System.currentTimeMillis() - 60_000L,
                    ),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(1024.dp, 768.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_shell_subview_host"),
                            ) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
                                    hideOnLcars = false,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (showPeopleHub) {
                                    PeopleHubScreen(host = host)
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            fun shellSubViewBarBounds() = composeRule
                .onNode(
                    hasTestTag("themed_segmented_subview_bar") and
                        hasAnyAncestor(hasTestTag("test_shell_subview_host")),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun parentTabBarBounds() = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun autoPilotBannerBounds() = composeRule
                .onNodeWithTag("autopilot_status_banner", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun assertReadingWidth(label: String, checkAutoPilot: Boolean = true) {
                assertEquals(
                    "Expected READING width policy for $label",
                    SubViewBarWidthPolicy.READING,
                    host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
                )
                val parentBounds = parentTabBarBounds()
                assertTrue(
                    "Expected $label parent tab bar width (${parentBounds.width}) <= 524dp",
                    parentBounds.width <= 524.dp,
                )
                val shellBounds = shellSubViewBarBounds()
                assertTrue(
                    "Expected $label SubViewBarHost width (${shellBounds.width}) <= 524dp",
                    shellBounds.width <= 524.dp,
                )
                if (checkAutoPilot) {
                    val bannerBounds = autoPilotBannerBounds()
                    assertTrue(
                        "Expected $label AutoPilot banner width (${bannerBounds.width}) <= 524dp",
                        bannerBounds.width <= 524.dp,
                    )
                }
            }

            fun assertFullWorkspaceWidth(label: String, checkAutoPilot: Boolean = true) {
                assertEquals(
                    "Expected FULL_WORKSPACE width policy for $label",
                    SubViewBarWidthPolicy.FULL_WORKSPACE,
                    host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
                )
                val parentBounds = parentTabBarBounds()
                assertTrue(
                    "Expected $label parent tab bar width (${parentBounds.width}) >= 900dp",
                    parentBounds.width >= 900.dp,
                )
                val shellBounds = shellSubViewBarBounds()
                assertTrue(
                    "Expected $label SubViewBarHost width (${shellBounds.width}) >= 900dp",
                    shellBounds.width >= 900.dp,
                )
                if (checkAutoPilot) {
                    val bannerBounds = autoPilotBannerBounds()
                    assertTrue(
                        "Expected $label AutoPilot banner width (${bannerBounds.width}) >= 900dp",
                        bannerBounds.width >= 900.dp,
                    )
                }
            }

            // Friends single-pane starts at reading width.
            assertReadingWidth("Friends single-pane")

            // Selecting a friend enters two-pane mode -> parent tabs, banner, and SubViewBarHost expand.
            val _ = composeRule.onNodeWithText("Alice Example").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Friends two-pane")

            // Dismissing the friend detail pane returns all chrome to reading width.
            val _ = composeRule
                .onNodeWithContentDescription("Close", substring = true)
                .performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Friends single-pane after close")

            // Nearby enters two-pane radar mode on 1024dp -> parent tabs and SubViewBarHost match child filter strip.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Nearby two-pane", checkAutoPilot = false)
            val nearbyFilterStrip = composeRule
                .onNodeWithTag("people_subscreen_filter_strip_radar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Nearby child filter strip width (${nearbyFilterStrip.width}) >= 900dp",
                nearbyFilterStrip.width >= 900.dp,
            )
            assertTrue(
                "Expected Nearby parent tab bar (${parentTabBarBounds().width}) to align with full-width filter strip (${nearbyFilterStrip.width})",
                abs(parentTabBarBounds().width.value - nearbyFilterStrip.width.value) <= 24f,
            )

            // Switching to Groups resets all chrome to reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Groups single-pane")

            // Recent starts at reading width until a person is selected.
            val _ = composeRule.onNodeWithTag("people_hub_tab_recent").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Recent single-pane")

            // Selecting a recent person opens two-pane detail -> all chrome expands to full width.
            val _ = composeRule.onNodeWithTag("recent_person_row_$recentId").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Recent two-pane")

            // Dismissing the recent person detail pane restores reading width.
            val _ = composeRule
                .onNode(
                    hasContentDescription("Close", substring = true) and
                        hasAnyAncestor(hasTestTag("recent_person_detail_sheet")),
                )
                .performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Recent single-pane after close")

            // Switching to Contacts keeps reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_contacts").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Contacts single-pane")

            // Disposing PeopleHubScreen clears SCREEN_PEOPLE width policy cleanly.
            composeRule.runOnIdle { showPeopleHub = false }
            composeRule.waitForIdle()
            assertNull(
                "Expected SCREEN_PEOPLE width policy to clear on PeopleHubScreen dispose",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
        } finally {
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            (host.session.autoPilot as MutableStateFlow<AutoPilotState>).value = AutoPilotState.Idle
            host.session.hydrateRecentPeople(emptyList())
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pipBoyBottomPeopleHubTabBarFollowsActiveChildWidthPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                        Box(Modifier.size(1024.dp, 768.dp)) {
                            PeopleHubScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs", useUnmergedTree = true).assertIsDisplayed()
            val friendsBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${friendsBottomBar.width}) <= 764dp on Friends single-pane",
                friendsBottomBar.width <= 764.dp,
            )

            // Switch to Nearby two-pane -> bottom-docked parent tab bar expands to full workspace width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            val nearbyBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${nearbyBottomBar.width}) >= 900dp on Nearby two-pane",
                nearbyBottomBar.width >= 900.dp,
            )

            // Switch to Groups -> bottom-docked parent tab bar returns to reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
            composeRule.waitForIdle()
            val groupsBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${groupsBottomBar.width}) <= 764dp on Groups single-pane",
                groupsBottomBar.width <= 764.dp,
            )
        } finally {
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun embeddedPeopleHubInSplitCockpitOrFloaterUpdatesLocalTabsWithoutMutatingMainShellPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        var mode by mutableStateOf("floater")

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null
            host.subViews.setActiveWidthPolicy(
                ScreenSubViewRegistry.SCREEN_PEOPLE,
                SubViewBarWidthPolicy.WIDE_GRID,
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Box(Modifier.size(1024.dp, 768.dp)) {
                            when (mode) {
                                "floater" -> CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                    PeopleHubScreen(host = host)
                                }

                                "split" -> CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                                    PeopleHubScreen(host = host)
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Floater starts at local reading width without overwriting main-shell SCREEN_PEOPLE policy.
            val floaterFriendsBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected floater PeopleHub tab bar (${floaterFriendsBar.width}) <= 524dp on Friends single-pane",
                floaterFriendsBar.width <= 524.dp,
            )
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            // Switching floater to Nearby expands local tab bar without mutating main-shell policy.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            val floaterNearbyBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected floater PeopleHub tab bar (${floaterNearbyBar.width}) >= 900dp on Nearby two-pane",
                floaterNearbyBar.width >= 900.dp,
            )
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
            assertFalse("Expected floater Radar not to mutate main-shell radarTwoPaneActive", host.subViews.radarTwoPaneActive.value)

            // Switching to split-cockpit pane and disposing must not overwrite or clear main-shell policy.
            composeRule.runOnIdle { mode = "split" }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            composeRule.runOnIdle { mode = "none" }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
        } finally {
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }
}
