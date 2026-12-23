package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MoreHubNavigationComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Declutter slice 9 (#2444): SYSTEM_AND_ACCOUNT starts collapsed; expand it. */
    private fun expandSystemSection() {
        val toggle = "more_section_toggle_system_and_account"
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(toggle))
        composeRule.onNodeWithTag("more_item_mcp_agent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(toggle).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun moreHubRendersCanonicalSectionsBalancedQuickTilesAndAllExposedRoutesWithTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_quick_tiles").assertIsDisplayed()

        val quickTileTags = listOf(
            "more_item_outfits",
            "more_item_grid_search",
            "more_item_places",
            "more_item_settings",
        )
        quickTileTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }

        // Canonical taxonomy section headers rendered in order, with legacy headers removed.
        val canonicalHeaders = listOf("World and Assets", "Social and Grid", "System and Account")
        val headerTops = canonicalHeaders.map { title ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasText(title))
            val _ = composeRule.onNodeWithText(title).assertIsDisplayed()
            composeRule.onNodeWithText(title).getUnclippedBoundsInRoot().top
        }
        assertTrue(
            "Expected World and Assets above Social and Grid (tops=$headerTops)",
            headerTops[0] < headerTops[1],
        )
        assertTrue(
            "Expected Social and Grid above System and Account (tops=$headerTops)",
            headerTops[1] < headerTops[2],
        )
        composeRule.onNodeWithText("Avatar & Creation").assertDoesNotExist()
        composeRule.onNodeWithText("World & Social").assertDoesNotExist()
        composeRule.onNodeWithText("Viewer & System").assertDoesNotExist()

        val expectedSectionTags = listOf(
            // World and Assets
            "more_item_gestures",
            "more_item_asset_upload",
            "more_item_controls",
            "more_item_area_search",
            "more_item_parcel",
            "more_item_teleport",
            "more_item_destinations",
            "more_item_sound",
            "more_item_asset_blacklist",
            // Social and Grid
            "more_item_groups",
            "more_item_notices",
            "more_item_transactions",
            "more_item_blocked",
            "more_item_experiences",
            "more_item_calendar",
            "more_item_report_abuse",
            // System and Account
            "more_item_mcp_agent",
            "more_item_cache",
            "more_item_diagnostics",
            "more_item_help_grid_status",
            "more_item_offline_grid",
            "more_item_grid_console",
            "more_item_developer_settings",
        )
        expandSystemSection()
        expectedSectionTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }

        // Deduplicated routes (primary tab / hero card) and design-only Login remain omitted.
        val hiddenTags = listOf(
            "more_item_inventory",
            "more_item_profile",
            "more_item_login",
        )
        hiddenTags.forEach { tag ->
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }
    }

    @Test
    fun tappingNewlyExposedMoreHubItemsRoutesToCorrespondingScreensAndPlacesTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.placesDrawerOpen.collectAsState()
                    if (drawerOpen) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }

        val subscreenRoutes = listOf(
            "more_item_cache" to "CACHE",
            "more_item_diagnostics" to "DIAGNOSTICS",
            "more_item_mcp_agent" to "MCP_AGENT",
            "more_item_offline_grid" to "OFFLINE_GRID",
            "more_item_grid_console" to "GRID_CONSOLE",
            "more_item_developer_settings" to "DEVELOPER_SETTINGS",
        )
        expandSystemSection()
        subscreenRoutes.forEach { (tag, expectedSubscreen) ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).performClick()
            composeRule.waitForIdle()
            assertEquals("Expected tapping $tag to open $expectedSubscreen", expectedSubscreen, host.activeMoreSubscreen.value)
            val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_teleport"))
        val _ = composeRule.onNodeWithTag("more_item_teleport").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping more_item_teleport to open TELEPORT", "TELEPORT", host.activeMoreSubscreen.value)
        assertFalse("Expected tapping more_item_teleport not to open PlacesDrawer", host.placesDrawerOpen.value)
        val _ = composeRule.onNodeWithTag("teleport_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_destinations"))
        val _ = composeRule.onNodeWithTag("more_item_destinations").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected tapping more_item_destinations to open PlacesDrawer", host.placesDrawerOpen.value)
        assertEquals(PlacesTab.DESTINATIONS, host.placesDrawerTab.value)
    }

    @Test
    fun pendingMoreNavigationStillResolvesHiddenMoreRoutesByEnumName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }

        val hiddenRoutes = listOf(
            "INVENTORY",
            "PROFILE",
            "CACHE",
            "MCP_AGENT",
            "DIAGNOSTICS",
            "OFFLINE_GRID",
            "GRID_CONSOLE",
        )
        hiddenRoutes.forEachIndexed { idx, routeName ->
            val token = 100L + idx
            composeRule.runOnUiThread {
                host.pendingMoreNavigation.value = token to routeName
            }
            composeRule.waitForIdle()
            assertEquals("Expected pendingMoreNavigation to open $routeName", routeName, host.activeMoreSubscreen.value)
            assertEquals("Expected pendingMoreNavigation token to be consumed for $routeName", null, host.pendingMoreNavigation.value)
            val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed()
        }
    }

    @Test
    fun frutigerAeroHubChromeUsesTransparentBackdropPackRadiiAndMediumIconBadgesWhenGlassEnabled() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.FRUTIGER_AERO
        val look = LookResolver.resolve(
            pack,
            buildLinkpointColorScheme(palette, pack),
            buildLinkpointExtraColors(palette, pack),
        )
        val shapes = LayoutPacks.shapesFor(pack)

        val glossConfig = resolveMoreHubChromeConfig(
            layout = pack,
            look = look,
            glassEnabled = true,
        )
        assertEquals(Color.Transparent, glossConfig.profileSurfaceColor)
        assertEquals(Color.Transparent, glossConfig.tileSurfaceColor)
        assertNull(glossConfig.profileAndTileBorder)
        assertNotNull(glossConfig.sectionCardBorder)
        assertTrue(glossConfig.useAeroProfileGloss)
        assertTrue(glossConfig.useAeroTileGloss)
        assertEquals(pack.cornerMedium, glossConfig.profileGlossCornerRadius)
        assertEquals(pack.cornerMedium, glossConfig.tileGlossCornerRadius)
        assertEquals(
            shapes.medium,
            resolveMoreQuickTileIconBadgeShape(NavChrome.FRUTIGER_AERO, shapes),
        )

        val fallbackConfig = resolveMoreHubChromeConfig(
            layout = pack,
            look = look,
            glassEnabled = false,
        )
        assertEquals(look.cardSurface, fallbackConfig.profileSurfaceColor)
        assertEquals(look.tileSurface, fallbackConfig.tileSurfaceColor)
        assertEquals(1f, fallbackConfig.profileSurfaceColor.alpha, 0.001f)
        assertEquals(1f, fallbackConfig.tileSurfaceColor.alpha, 0.001f)
        assertEquals(look.cardBorder, fallbackConfig.profileAndTileBorder)
        assertFalse(fallbackConfig.useAeroProfileGloss)
        assertFalse(fallbackConfig.useAeroTileGloss)

        // Non-Aero packs keep their existing badge geometry and opaque surface colors.
        assertEquals(
            RectangleShape,
            resolveMoreQuickTileIconBadgeShape(NavChrome.WIN95_CLASSIC, shapes),
        )
        assertEquals(
            shapes.small,
            resolveMoreQuickTileIconBadgeShape(NavChrome.BOTTOM_DOCK, shapes),
        )
    }

    @Test
    fun moreHubRendersProfileAndQuickTilesUnderFrutigerAeroWithGlassEnabledAndDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_quick_tiles").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun moreHubRendersProfileAndQuickTilesUnderFrutigerAeroWithGlassDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_quick_tiles").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun moreHubRendersMacAquaProfileCardAndQuickTilesWithWorkingClickTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.placesDrawerOpen.collectAsState()
                    if (drawerOpen) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_quick_tiles").assertIsDisplayed()

        val quickTileTags = listOf(
            "more_item_outfits",
            "more_item_grid_search",
            "more_item_places",
            "more_item_settings",
        )
        quickTileTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping MAC_AQUA profile card to open PROFILE", "PROFILE", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping MAC_AQUA outfits tile to open OUTFITS", "OUTFITS", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_item_places").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected tapping MAC_AQUA places tile to open PlacesDrawer", host.placesDrawerOpen.value)
        assertEquals(PlacesTab.FAVORITES, host.placesDrawerTab.value)
    }
}
