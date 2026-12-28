package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ScreenSubViewRegistry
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
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class PeopleHubChildFiltersRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Test
    fun peopleHubAnchorsParentTabsAboveChildFiltersWithZeroVerticalShift() {
        val host = testHost()
        host.subViews.reset()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = resolveSubViewKey(
                                destination = NavDestination.FRIENDS,
                                activeMoreSubscreen = null,
                                activeWorldToolName = null,
                                activePeopleHubTab = host.activePeopleHubTab.value,
                            ),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            PeopleHubScreen(host = host)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val parentBar = composeRule.onNodeWithTag("themed_segmented_subview_bar")
        val initialParentBounds = parentBar.assertIsDisplayed().getUnclippedBoundsInRoot()

        // Friends: child filter strip appears strictly below parent bar with >= 48dp touch targets
        val friendsStripBounds = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_people")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Friends child filter strip top (${friendsStripBounds.top}) must be >= parent bar bottom (${initialParentBounds.bottom})",
            friendsStripBounds.top >= initialParentBounds.bottom,
        )
        for (id in listOf("all", "online", "offline")) {
            val bounds = composeRule.onNodeWithTag("people_tab_$id").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for people_tab_$id, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("people_tab_online").performClick()
        composeRule.waitForIdle()
        assertEquals("online", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        val _ = composeRule.onNodeWithTag("people_tab_online").assertIsSelected()

        // Nearby: parent bar stays pinned, Avatar / Object strip appears below it
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
        composeRule.waitForIdle()
        val nearbyParentBounds = parentBar.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(initialParentBounds.top, nearbyParentBounds.top)
        val radarStripBounds = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_radar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Radar child filter strip top (${radarStripBounds.top}) must be >= parent bar bottom (${nearbyParentBounds.bottom})",
            radarStripBounds.top >= nearbyParentBounds.bottom,
        )
        for (id in listOf("avatar", "object")) {
            val bounds = composeRule.onNodeWithTag("radar_tab_$id").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for radar_tab_$id, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("radar_tab_object").performClick()
        composeRule.waitForIdle()
        assertEquals("object", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_RADAR))
        val _ = composeRule.onNodeWithTag("radar_tab_object").assertIsSelected()

        // Groups: parent bar stays pinned, Groups / Roles strip appears below it
        val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
        composeRule.waitForIdle()
        val groupsParentBounds = parentBar.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(initialParentBounds.top, groupsParentBounds.top)
        val groupsStripBounds = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_groups")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Groups child filter strip top (${groupsStripBounds.top}) must be >= parent bar bottom (${groupsParentBounds.bottom})",
            groupsStripBounds.top >= groupsParentBounds.bottom,
        )
        for (id in listOf("groups", "roles")) {
            val bounds = composeRule.onNodeWithTag("subview_tab_groups_$id").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for subview_tab_groups_$id, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("subview_tab_groups_roles").performClick()
        composeRule.waitForIdle()
        assertEquals("roles", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GROUPS))
        val _ = composeRule.onNodeWithTag("subview_tab_groups_roles").assertIsSelected()

        // Recent: no child filter strip, zero vertical shift of parent bar
        val _ = composeRule.onNodeWithTag("people_hub_tab_recent").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(initialParentBounds.top, parentBar.assertIsDisplayed().getUnclippedBoundsInRoot().top)
        composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertDoesNotExist()
        composeRule.onNodeWithTag("people_subscreen_filter_strip_radar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_subscreen_filter_strip_groups").assertDoesNotExist()

        // Contacts: parent bar stays pinned, Friends / Groups / Blocked strip appears below it
        val _ = composeRule.onNodeWithTag("people_hub_tab_contacts").performScrollTo().performClick()
        composeRule.waitForIdle()
        val contactsParentBounds = parentBar.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(initialParentBounds.top, contactsParentBounds.top)
        val contactsStripBounds = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_contacts")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Contacts child filter strip top (${contactsStripBounds.top}) must be >= parent bar bottom (${contactsParentBounds.bottom})",
            contactsStripBounds.top >= contactsParentBounds.bottom,
        )
        for (id in listOf("friends", "groups", "blocked")) {
            val bounds = composeRule.onNodeWithTag("contacts_tab_$id").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for contacts_tab_$id, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("contacts_tab_groups").performClick()
        composeRule.waitForIdle()
        assertEquals("groups", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CONTACTS))
        val _ = composeRule.onNodeWithTag("contacts_tab_groups").assertIsSelected()
    }

    @Test
    fun standaloneRadarAndGroupsDoNotDuplicateSubViewFilterBars() {
        val host = testHost()
        host.subViews.reset()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = resolveSubViewKey(
                                destination = NavDestination.RADAR,
                                activeMoreSubscreen = null,
                                activeWorldToolName = null,
                            ),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            RadarScreen(host = host)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("radar_tab_avatar").assertCountEquals(1)
        composeRule.onAllNodesWithTag("radar_tab_object").assertCountEquals(1)
        composeRule.onNodeWithTag("people_subscreen_filter_strip_radar").assertDoesNotExist()
    }

    @Test
    fun metroPivotPeopleSubScreenFilterStripRendersLowercaseTabsWithMinTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.reset()
        host.activePeopleHubTab.value = PeopleHubTab.FRIENDS.name
        val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Box(Modifier.width(411.dp).height(891.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = resolveSubViewKey(
                                destination = NavDestination.FRIENDS,
                                activeMoreSubscreen = null,
                                activeWorldToolName = null,
                                activePeopleHubTab = host.activePeopleHubTab.value,
                            ),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            PeopleHubScreen(host = host)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Single parent segmented bar remains unique
        composeRule.onAllNodesWithTag("themed_segmented_subview_bar").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed()

        // Friends child strip renders lowercase labels with >= 48.dp touch targets
        for (entry in host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_PEOPLE)) {
            val expectedLabel = (entry.labelRes?.let { app.getString(it) } ?: entry.label).lowercase(locale)
            val node = composeRule.onNodeWithTag(peopleSubScreenFilterTabTag(ScreenSubViewRegistry.SCREEN_PEOPLE, entry.id))
            val _ = node.performScrollTo().assertIsDisplayed().assertTextEquals(expectedLabel)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for people_tab_${entry.id}, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("people_tab_online").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("online", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        val _ = composeRule.onNodeWithTag("people_tab_online").assertIsSelected()

        // Nearby child strip renders lowercase labels with >= 48.dp touch targets and working selection
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("people_subscreen_filter_strip_radar").assertIsDisplayed()
        for (entry in host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_RADAR)) {
            val expectedLabel = (entry.labelRes?.let { app.getString(it) } ?: entry.label).lowercase(locale)
            val node = composeRule.onNodeWithTag(peopleSubScreenFilterTabTag(ScreenSubViewRegistry.SCREEN_RADAR, entry.id))
            val _ = node.performScrollTo().assertIsDisplayed().assertTextEquals(expectedLabel)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48.dp height for radar_tab_${entry.id}, was ${bounds.height}", bounds.height >= 48.dp)
        }
        val _ = composeRule.onNodeWithTag("radar_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("object", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_RADAR))
        val _ = composeRule.onNodeWithTag("radar_tab_object").assertIsSelected()
    }
}
