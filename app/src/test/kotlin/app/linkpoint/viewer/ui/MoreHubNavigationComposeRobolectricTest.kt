package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.drawStartAccentBar
import app.linkpoint.viewer.ui.components.resolveThemedCardAccentBarDrawColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoreHubNavigationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun expandSystemAndAccountSection() {
        val sysToggle = "more_section_toggle_system_and_account"
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun moreHubTileColumnsScaleAcrossUltraCompactPhoneFoldableAndTabletBreakpoints() {
        assertEquals(1, moreHubTileColumnsForWidth(0.dp))
        assertEquals(1, moreHubTileColumnsForWidth(320.dp))
        assertEquals(1, moreHubTileColumnsForWidth(359.dp))
        assertEquals(2, moreHubTileColumnsForWidth(360.dp))
        assertEquals(2, moreHubTileColumnsForWidth(411.dp))
        assertEquals(2, moreHubTileColumnsForWidth(599.dp))
        assertEquals(3, moreHubTileColumnsForWidth(600.dp))
        assertEquals(3, moreHubTileColumnsForWidth(720.dp))
        assertEquals(3, moreHubTileColumnsForWidth(839.dp))

        assertEquals(4, moreHubTileColumnsForWidth(840.dp))
        assertEquals(4, moreHubTileColumnsForWidth(1024.dp))
        assertEquals(4, moreHubTileColumnsForWidth(1120.dp))

        assertEquals(2, moreHubTileColumnsForWidth(360.dp, fontScale = 1.49f))
        assertEquals(1, moreHubTileColumnsForWidth(360.dp, fontScale = 1.5f))
        assertEquals(1, moreHubTileColumnsForWidth(600.dp, fontScale = 1.5f))
        assertEquals(1, moreHubTileColumnsForWidth(1024.dp, fontScale = 2.0f))

        MoreSection.entries.forEach { section ->
            val expectedExpanded = section != MoreSection.SYSTEM_AND_ACCOUNT
            assertEquals(
                "Unexpected default expanded state for $section",
                expectedExpanded,
                defaultMoreSectionExpanded(section),
            )
        }
    }

    @Test
    fun systemAndAccountSectionStartsCollapsedByDefaultAndExpandsOnToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }

        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val sysToggle = "more_section_toggle_system_and_account" // World and Assets starts expanded; System and Account starts collapsed.

        val _ = composeRule
            .onNodeWithTag("more_section_toggle_world_and_assets")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule
            .onNodeWithTag(sysToggle)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        composeRule.onNodeWithTag("more_item_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("more_item_mcp_agent").assertDoesNotExist()

        // Tapping System and Account header expands its items.
        val _ = composeRule.onNodeWithTag(sysToggle).performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag(sysToggle)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Tapping again collapses System and Account.
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag(sysToggle)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        composeRule.onNodeWithTag("more_item_settings").assertDoesNotExist()
    }

    @Test
    fun moreHubRendersCanonicalOpenSectionsCountBadgesAndAllExposedRoutesWithTouchTargets() {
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
        composeRule.onNodeWithTag("more_quick_tiles").assertDoesNotExist()
        composeRule.onNodeWithTag("more_item_teleport").assertDoesNotExist()
        composeRule.onNodeWithTag("more_item_destinations").assertDoesNotExist()

        // Canonical taxonomy section headers rendered in order, with count badges and legacy headers removed.
        val canonicalHeaders = listOf(
            Triple("World and Assets", "more_section_count_world_and_assets", "13"),
            Triple("Social and Grid", "more_section_count_social_and_grid", "9"),
            Triple("System and Account", "more_section_count_system_and_account", "4"),
        )
        canonicalHeaders.forEach { (title, countTag, expectedCount) ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasText(title))
            val _ = composeRule.onNodeWithText(title).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag(countTag, useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                expectedCount,
                composeRule.onNodeWithTag(countTag, useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                    .joinToString("") { it.text },
            )
        }
        composeRule.onNodeWithText("Avatar & Creation").assertDoesNotExist()
        composeRule.onNodeWithText("World & Social").assertDoesNotExist()
        composeRule.onNodeWithText("Viewer & System").assertDoesNotExist()

        // World and Assets + Social and Grid start expanded; System and Account starts collapsed.
        val defaultExpandedSectionTags = listOf(
            // World and Assets (13; Inventory surfaced under 5-slot default, Teleport/Destinations folded into Places)
            "more_item_inventory",
            "more_item_outfits",
            "more_item_avatar_render_settings",
            "more_item_places",
            "more_item_area_search",
            "more_item_parcel",
            "more_item_my_land",
            "more_item_gestures",
            "more_item_asset_upload",
            "more_item_controls",
            "more_item_sound",
            "more_item_performance_deck",
            "more_item_asset_blacklist",
            // Social and Grid (9)
            "more_item_profile",
            "more_item_groups",
            "more_item_notices",
            "more_item_transactions",
            "more_item_blocked",
            "more_item_grid_search",
            "more_item_experiences",
            "more_item_calendar",
            "more_item_report_abuse",
        )
        defaultExpandedSectionTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }

        // Section headers expose localized expandable state and remain toggleable.
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        MoreSection.entries.forEach { section ->
            val toggleTag = "more_section_toggle_${section.name.lowercase()}"
            val expectedStateLabel = if (section == MoreSection.SYSTEM_AND_ACCOUNT) collapsedLabel else expandedLabel
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(toggleTag))
            val _ = composeRule
                .onNodeWithTag(toggleTag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedStateLabel))
        }
        composeRule.onNodeWithTag("more_item_mcp_agent").assertDoesNotExist()
        val sysToggle = "more_section_toggle_system_and_account"
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag(sysToggle)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val standardSystemAndAccountTags = listOf(
            // System and Account (4 when developer mode is disabled)
            "more_item_settings",
            "more_item_cache",
            "more_item_offline_grid",
            "more_item_help_grid_status",
        )
        standardSystemAndAccountTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        val developerOnlySystemAndAccountTags = listOf(
            "more_item_diagnostics",
            "more_item_grid_console",
            "more_item_mcp_agent",
            "more_item_developer_settings",
        )
        developerOnlySystemAndAccountTags.forEach { tag ->
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }

        // Enabling developer mode surfaces the 4 developer-gated tiles and updates the badge to 8.
        try {
            composeRule.runOnUiThread { host.setDeveloperModeEnabled(true) }
            composeRule.waitForIdle()
            assertEquals(
                "8",
                composeRule.onNodeWithTag("more_section_count_system_and_account", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                    .joinToString("") { it.text },
            )
            developerOnlySystemAndAccountTags.forEach { tag ->
                val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
                val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
        } finally {
            composeRule.runOnUiThread { host.setDeveloperModeEnabled(false) }
            composeRule.waitForIdle()
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(sysToggle))
        val _ = composeRule.onNodeWithTag(sysToggle).performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag(sysToggle)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        composeRule.onNodeWithTag("more_item_mcp_agent").assertDoesNotExist()

        // Design-only Login remains omitted.
        val hiddenTags = listOf(
            "more_item_login",
        )
        hiddenTags.forEach { tag ->
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w1024dp-h768dp-land")
    fun nonMetroMoreHubRendersFourColumnsOnTabletViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val firstRowTags = listOf(
            "more_item_inventory",
            "more_item_outfits",
            "more_item_places",
            "more_item_area_search",
        )
        val bounds = firstRowTags.map { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstTop = bounds.first().top.value
        bounds.forEachIndexed { idx, b ->
            assertTrue(
                "Expected ${firstRowTags[idx]} in first row on 1024dp tablet (top=${b.top.value}, expected ~$firstTop)",
                kotlin.math.abs(b.top.value - firstTop) <= 2f,
            )
            if (idx > 0) {
                assertTrue(
                    "Expected ${firstRowTags[idx]} to the right of ${firstRowTags[idx - 1]}",
                    b.left.value > bounds[idx - 1].left.value,
                )
            }
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w720dp-h900dp-port")
    fun nonMetroMoreHubRendersThreeColumnsOnMediumViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val firstRowTags = listOf("more_item_inventory", "more_item_outfits", "more_item_places")
        val bounds = firstRowTags.map { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstTop = bounds.first().top.value
        bounds.forEachIndexed { idx, b ->
            assertTrue(
                "Expected ${firstRowTags[idx]} in first row on 720dp viewport (top=${b.top.value}, expected ~$firstTop)",
                kotlin.math.abs(b.top.value - firstTop) <= 2f,
            )
            if (idx > 0) {
                assertTrue(
                    "Expected ${firstRowTags[idx]} to the right of ${firstRowTags[idx - 1]}",
                    b.left.value > bounds[idx - 1].left.value,
                )
            }
        }
        val fourthBounds = composeRule.onNodeWithTag("more_item_area_search").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 4th tile (area_search) to wrap to second row on 720dp viewport (areaSearchTop=${fourthBounds.top}, firstBottom=${bounds.first().bottom})",
            fourthBounds.top >= bounds.first().bottom - 1.dp,
        )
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
                    val drawerOpen by host.placesDrawerOpen.collectAsStateWithLifecycle()
                    if (drawerOpen) {
                        PlacesDrawer(
                            host = host,
                            onDismiss = host::closePlacesDrawer,
                        )
                    }
                }
            }
        }

        host.setDeveloperModeEnabled(true)
        try {
            expandSystemAndAccountSection()
            val subscreenRoutes = listOf(
                "more_item_settings" to "SETTINGS",
                "more_item_cache" to "CACHE",
                "more_item_diagnostics" to "DIAGNOSTICS",
                "more_item_mcp_agent" to "MCP_AGENT",
                "more_item_offline_grid" to "OFFLINE_GRID",
                "more_item_grid_console" to "GRID_CONSOLE",
                "more_item_developer_settings" to "DEVELOPER_SETTINGS",
            )
            subscreenRoutes.forEach { (tag, expectedSubscreen) ->
                val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
                val _ = composeRule.onNodeWithTag(tag).performClick()
                composeRule.waitForIdle()
                assertEquals("Expected tapping $tag to open $expectedSubscreen", expectedSubscreen, host.activeMoreSubscreen.value)
                val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
                composeRule.waitForIdle()
            }
        } finally {
            host.setDeveloperModeEnabled(false)
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_places"))
        val _ = composeRule.onNodeWithTag("more_item_places").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected tapping more_item_places to open PlacesDrawer", host.placesDrawerOpen.value)
        assertEquals(PlacesTab.FAVORITES, host.placesDrawerTab.value)
        val _ = composeRule.onNodeWithTag("places_drawer").assertIsDisplayed()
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
        assertFalse(
            "Expected section surface treatment to be suppressed when Aero tile gloss is active",
            resolveMoreSectionAppliesSurfaceTreatment(
                isFrosted = false,
                navChrome = NavChrome.FRUTIGER_AERO,
                hubChrome = glossConfig,
            ),
        )
        assertTrue(
            "Expected section surface treatment to remain enabled when Aero tile gloss is inactive",
            resolveMoreSectionAppliesSurfaceTreatment(
                isFrosted = false,
                navChrome = NavChrome.FRUTIGER_AERO,
                hubChrome = fallbackConfig,
            ),
        )

        val highContrastLook = LookResolver.resolve(
            layout = pack,
            colorScheme = buildLinkpointColorScheme(palette, pack),
            extra = buildLinkpointExtraColors(palette, pack),
            highContrast = true,
        )
        assertEquals(SurfaceTreatment.STANDARD, highContrastLook.surfaceTreatment)
        for (glassEnabled in listOf(true, false)) {
            val highContrastConfig = resolveMoreHubChromeConfig(
                layout = pack,
                look = highContrastLook,
                glassEnabled = glassEnabled,
            )
            assertFalse(
                "Expected high-contrast Frutiger Aero to disable profile gloss (glass=$glassEnabled)",
                highContrastConfig.useAeroProfileGloss,
            )
            assertFalse(
                "Expected high-contrast Frutiger Aero to disable tile gloss (glass=$glassEnabled)",
                highContrastConfig.useAeroTileGloss,
            )
            assertEquals(highContrastLook.cardSurface, highContrastConfig.profileSurfaceColor)
            assertEquals(highContrastLook.tileSurface, highContrastConfig.tileSurfaceColor)
            assertEquals(1f, highContrastConfig.profileSurfaceColor.alpha, 0.001f)
            assertEquals(1f, highContrastConfig.tileSurfaceColor.alpha, 0.001f)
            assertNotNull(highContrastConfig.profileAndTileBorder)
            assertEquals(highContrastLook.cardBorder, highContrastConfig.profileAndTileBorder)
            assertEquals(highContrastLook.cardBorder, highContrastConfig.sectionCardBorder)
        }

        // Non-Aero packs keep their existing badge geometry and opaque surface colors.
        assertEquals(
            LayoutPacks.shapesFor(LayoutPacks.ORBITAL).medium,
            resolveMoreQuickTileIconBadgeShape(NavChrome.ORBITAL_HUD, LayoutPacks.shapesFor(LayoutPacks.ORBITAL)),
        )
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
        val _ = composeRule.onNodeWithTag("more_section_grid_world_and_assets").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        expandSystemAndAccountSection()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun moreHubRendersProfileAndSectionTilesUnderFrutigerAeroWithGlassDisabled() {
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
        val _ = composeRule.onNodeWithTag("more_section_grid_world_and_assets").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        expandSystemAndAccountSection()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun frutigerAeroMoreHubClipsBeforeGlossDecorAndSuppressesSectionDoubleGloss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.FRUTIGER_AERO,
                glassEffectsEnabled = true,
                highContrastOverride = false,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileLayoutInfo = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertClipPrecedesAeroGloss(profileLayoutInfo, "more_item_my_profile")

        val tileLayoutInfo = composeRule
            .onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertClipPrecedesAeroGloss(tileLayoutInfo, "more_item_outfits")

        val sectionCardLayoutInfo = composeRule
            .onNodeWithTag("more_section_card_world_and_assets")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        val sectionGridLayoutInfo = composeRule
            .onNodeWithTag("more_section_grid_world_and_assets")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        var cursor: LayoutInfo? = sectionGridLayoutInfo
        while (cursor != null) {
            assertFalse(
                "Expected section container chain to omit frutigerAeroGloss when tile gloss is active",
                hasAeroGlossModifier(cursor),
            )
            if (cursor == sectionCardLayoutInfo) break
            cursor = cursor.parentInfo
        }
    }

    @Test
    fun frutigerAeroHighContrastMoreHubDisablesGlossAndRendersTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.FRUTIGER_AERO,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileLayoutInfo = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
            .layoutInfo
        assertFalse(
            "Expected high-contrast Frutiger Aero profile card to omit frutigerAeroGloss",
            hasAeroGlossModifier(profileLayoutInfo),
        )

        val tileLayoutInfo = composeRule
            .onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
            .layoutInfo
        assertFalse(
            "Expected high-contrast Frutiger Aero tile to omit frutigerAeroGloss",
            hasAeroGlossModifier(tileLayoutInfo),
        )
    }

    private fun hasAeroGlossModifier(layoutInfo: LayoutInfo): Boolean = layoutInfo.getModifierInfo().any { it.modifier.javaClass.simpleName == "ThemedFrutigerAeroGlossElement" }

    private fun hasDrawWithContentModifier(layoutInfo: LayoutInfo): Boolean = layoutInfo.getModifierInfo().any { it.modifier.javaClass.simpleName == "DrawWithContentElement" }

    private fun isClipModifier(modifier: Modifier): Boolean {
        val clipField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("clip") }.getOrNull() }
            .firstOrNull()
            ?: return false
        clipField.isAccessible = true
        return clipField.get(modifier) as? Boolean == true
    }

    private fun assertClipPrecedesAeroGloss(
        layoutInfo: LayoutInfo,
        tag: String,
    ) {
        val modifiers = layoutInfo.getModifierInfo()
        val glossIndex = modifiers.indexOfFirst {
            it.modifier.javaClass.simpleName == "ThemedFrutigerAeroGlossElement"
        }
        assertTrue("Expected $tag to apply frutigerAeroGloss modifier", glossIndex >= 0)
        val clipBeforeGlossIndex = modifiers.indexOfFirst { isClipModifier(it.modifier) }
        assertTrue(
            "Expected $tag to apply clip before frutigerAeroGloss (clipIndex=$clipBeforeGlossIndex, glossIndex=$glossIndex)",
            clipBeforeGlossIndex in 0 until glossIndex,
        )
    }

    @Test
    fun moreHubRendersMacAquaProfileCardAndSectionTilesWithWorkingClickTargets() {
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
                    val drawerOpen by host.placesDrawerOpen.collectAsStateWithLifecycle()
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
        val _ = composeRule.onNodeWithTag("more_section_grid_world_and_assets").assertIsDisplayed()

        expandSystemAndAccountSection()
        val canonicalTileTags = listOf(
            "more_item_outfits",
            "more_item_places",
            "more_item_grid_search",
            "more_item_settings",
        )
        canonicalTileTags.forEach { tag ->
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_my_profile"))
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

    @Test
    fun swissGridHubChromeResolves1dpTopHairlineRuleAndOmitsRulesForNonRulePacks() {
        val palette = Palettes.byKey("ink")
        val swissPack = LayoutPacks.SWISS
        val swissLook = LookResolver.resolve(
            swissPack,
            buildLinkpointColorScheme(palette, swissPack),
            buildLinkpointExtraColors(palette, swissPack),
        )

        for (glassEnabled in listOf(true, false)) {
            val swissConfig = resolveMoreHubChromeConfig(
                layout = swissPack,
                look = swissLook,
                glassEnabled = glassEnabled,
            )
            assertNull("Expected SWISS profile/tile border to be null (glass=$glassEnabled)", swissConfig.profileAndTileBorder)
            assertNull("Expected SWISS section border to be null (glass=$glassEnabled)", swissConfig.sectionCardBorder)
            assertEquals(1.dp, swissConfig.topRuleWidth)
            assertEquals(swissLook.headerDividerColor, swissConfig.topRuleColor)
            assertEquals(0.dp, swissConfig.bottomRuleWidth)
            assertEquals(Color.Transparent, swissConfig.bottomRuleColor)
        }
        assertEquals(RectangleShape, swissLook.cardShape)

        val nonRulePacks = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.METRO,
        )
        nonRulePacks.forEach { pack ->
            val look = LookResolver.resolve(
                pack,
                buildLinkpointColorScheme(palette, pack),
                buildLinkpointExtraColors(palette, pack),
            )
            val config = resolveMoreHubChromeConfig(
                layout = pack,
                look = look,
                glassEnabled = true,
            )
            assertEquals("Expected ${pack.key} topRuleWidth to be 0.dp", 0.dp, config.topRuleWidth)
            assertEquals("Expected ${pack.key} topRuleColor to be Transparent", Color.Transparent, config.topRuleColor)
            assertEquals("Expected ${pack.key} bottomRuleWidth to be 0.dp", 0.dp, config.bottomRuleWidth)
            assertEquals("Expected ${pack.key} bottomRuleColor to be Transparent", Color.Transparent, config.bottomRuleColor)
        }
    }

    @Test
    fun pressHubChromeResolvesBottomHairlineRulesInStandardAndHighContrastModes() {
        val palette = Palettes.byKey("ink")
        val pressPack = LayoutPacks.PRESS
        val pressScheme = buildLinkpointColorScheme(palette, pressPack)
        val pressExtra = buildLinkpointExtraColors(palette, pressPack)

        val standardLook = LookResolver.resolve(
            pressPack,
            pressScheme,
            pressExtra,
            highContrast = false,
        )
        for (glassEnabled in listOf(true, false)) {
            val standardConfig = resolveMoreHubChromeConfig(
                layout = pressPack,
                look = standardLook,
                glassEnabled = glassEnabled,
            )
            assertNull("Expected PRESS profile/tile border to be null (glass=$glassEnabled)", standardConfig.profileAndTileBorder)
            assertNull("Expected PRESS section border to be null (glass=$glassEnabled)", standardConfig.sectionCardBorder)
            assertEquals(0.dp, standardConfig.topRuleWidth)
            assertEquals(Color.Transparent, standardConfig.topRuleColor)
            assertEquals(1.dp, standardConfig.bottomRuleWidth)
            assertNotEquals(Color.Transparent, standardConfig.bottomRuleColor)
            assertNotEquals(Color.Unspecified, standardConfig.bottomRuleColor)
            assertTrue(
                "Expected PRESS standard bottomRuleColor to meet chromeFloor contrast",
                ColorContrast.contrastRatio(standardConfig.bottomRuleColor, standardLook.cardContrastSurface) >= standardLook.chromeFloor,
            )
        }

        val highContrastLook = LookResolver.resolve(
            pressPack,
            pressScheme,
            pressExtra,
            highContrast = true,
        )
        for (glassEnabled in listOf(true, false)) {
            val highContrastConfig = resolveMoreHubChromeConfig(
                layout = pressPack,
                look = highContrastLook,
                glassEnabled = glassEnabled,
            )
            assertNull("Expected PRESS HC profile/tile border to be null (glass=$glassEnabled)", highContrastConfig.profileAndTileBorder)
            assertNull("Expected PRESS HC section border to be null (glass=$glassEnabled)", highContrastConfig.sectionCardBorder)
            assertEquals(0.dp, highContrastConfig.topRuleWidth)
            assertEquals(Color.Transparent, highContrastConfig.topRuleColor)
            assertTrue(
                "Expected PRESS HC bottomRuleWidth >= 2.dp, was ${highContrastConfig.bottomRuleWidth}",
                highContrastConfig.bottomRuleWidth >= 2.dp,
            )
            assertNotEquals(Color.Transparent, highContrastConfig.bottomRuleColor)
            assertNotEquals(Color.Unspecified, highContrastConfig.bottomRuleColor)
            assertTrue(
                "Expected PRESS HC bottomRuleColor to meet chromeFloor contrast",
                ColorContrast.contrastRatio(highContrastConfig.bottomRuleColor, highContrastLook.cardContrastSurface) >= highContrastLook.chromeFloor,
            )
        }
    }

    @Test
    fun moreHubRendersPressBottomHairlinesOnProfileSectionsAndTilesInStandardMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.PRESS,
                highContrastOverride = false,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileNode = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertTrue(
            "Expected Press MoreProfileCard to draw its bottom hairline rule",
            hasDrawWithContentModifier(profileNode.fetchSemanticsNode().layoutInfo),
        )

        val sectionCardNode = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
        assertTrue(
            "Expected Press section card to draw its bottom hairline rule",
            hasDrawWithContentModifier(sectionCardNode.fetchSemanticsNode().layoutInfo),
        )

        val tileNode = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(64.dp)
        assertTrue(
            "Expected Press quick tile to draw its bottom hairline rule",
            hasDrawWithContentModifier(tileNode.fetchSemanticsNode().layoutInfo),
        )

        val _ = composeRule.onNodeWithTag("more_item_my_profile").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping PRESS profile card to open PROFILE", "PROFILE", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping PRESS outfits tile to open OUTFITS", "OUTFITS", host.activeMoreSubscreen.value)
    }

    @Test
    fun moreHubRendersPressBottomHairlinesOnProfileSectionsAndTilesInHighContrastMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.PRESS,
                highContrastOverride = true,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileNode = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertTrue(
            "Expected Press HC MoreProfileCard to draw its bottom hairline rule",
            hasDrawWithContentModifier(profileNode.fetchSemanticsNode().layoutInfo),
        )

        val sectionCardNode = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
        assertTrue(
            "Expected Press HC section card to draw its bottom hairline rule",
            hasDrawWithContentModifier(sectionCardNode.fetchSemanticsNode().layoutInfo),
        )

        val tileNode = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(64.dp)
        assertTrue(
            "Expected Press HC quick tile to draw its bottom hairline rule",
            hasDrawWithContentModifier(tileNode.fetchSemanticsNode().layoutInfo),
        )

        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping PRESS HC outfits tile to open OUTFITS", "OUTFITS", host.activeMoreSubscreen.value)
    }

    @Test
    fun moreHubRendersSwissGridProfileSectionsAndTilesWithTouchTargetsAndWorkingNavigation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_section_grid_world_and_assets").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().assertHeightIsAtLeast(64.dp)

        expandSystemAndAccountSection()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_section_card_system_and_account").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_settings").assertIsDisplayed().assertHeightIsAtLeast(64.dp)

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_my_profile"))
        val _ = composeRule.onNodeWithTag("more_item_my_profile").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping SWISS profile card to open PROFILE", "PROFILE", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping SWISS outfits tile to open OUTFITS", "OUTFITS", host.activeMoreSubscreen.value)
    }

    @Test
    fun moreHubTileColumnsStepDownForSwissGridAtCompactPhoneWidthAndKeepMultiColumnWhenWider() {
        val swissTokens = LookResolver.densityTokensFor(LayoutPacks.SWISS)
        assertEquals(1, moreHubTileColumnsForWidth(360.dp, densityTokens = swissTokens))
        assertEquals(2, moreHubTileColumnsForWidth(411.dp, densityTokens = swissTokens))
        assertEquals(3, moreHubTileColumnsForWidth(600.dp, densityTokens = swissTokens))
        assertEquals(3, moreHubTileColumnsForWidth(720.dp, densityTokens = swissTokens))
        assertEquals(4, moreHubTileColumnsForWidth(840.dp, densityTokens = swissTokens))
        assertEquals(4, moreHubTileColumnsForWidth(1024.dp, densityTokens = swissTokens))
        assertEquals(1, moreHubTileColumnsForWidth(1024.dp, fontScale = 1.5f, densityTokens = swissTokens))

        val compactTokens = LookResolver.densityTokensFor(LayoutPacks.COMPACT)
        assertEquals(2, moreHubTileColumnsForWidth(360.dp, densityTokens = compactTokens))
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h800dp")
    fun swissGridMoreHubRendersSingleColumnAt360dpWithReadableTilesAndTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
            .getUnclippedBoundsInRoot()
        val teleportBounds = composeRule.onNodeWithTag("more_item_teleport")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Swiss Grid at 360dp to stack tiles in 1 column " +
                "(teleport.top=${teleportBounds.top}, outfits.bottom=${outfitsBounds.bottom})",
            teleportBounds.top >= outfitsBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected single-column Swiss Grid tiles to align horizontally " +
                "(outfits.left=${outfitsBounds.left}, teleport.left=${teleportBounds.left})",
            kotlin.math.abs(outfitsBounds.left.value - teleportBounds.left.value) <= 2f,
        )
    }

    @Test
    fun resolveMoreSectionContentPaddingZeroesHorizontalPaddingOnlyForUnframedSwissRuleSections() {
        val darkPalette = Palettes.byKey("ink")
        val darkColorScheme = buildLinkpointColorScheme(darkPalette)
        val darkExtraColors = buildLinkpointExtraColors(darkPalette)

        fun resolvePaddingFor(
            pack: LayoutPack,
            highContrast: Boolean = false,
            glassEnabled: Boolean = true,
        ): Pair<PaddingValues, PaddingValues> {
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = darkColorScheme,
                extra = darkExtraColors,
                highContrast = highContrast,
            )
            val hubChrome = resolveMoreHubChromeConfig(
                layout = pack,
                look = look,
                glassEnabled = glassEnabled,
            )
            val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
            val drawsTopRule = shouldMoreSectionDrawTopHairlineRule(
                hasCardBorder = hubChrome.sectionCardBorder != null,
                topRuleWidth = hubChrome.topRuleWidth,
                headStyle = look.look.head,
            )
            val resolved = resolveMoreSectionContentPadding(
                look = look,
                hubChrome = hubChrome,
                isFrosted = isFrosted,
                drawsSectionTopRule = drawsTopRule,
            )
            return resolved to look.densityTokens.cardContentPadding
        }

        // Swiss standard: transparent, borderless, unruled CardStyle.RULE -> 0.dp horizontal, preserved vertical
        val (swissPadding, swissDefault) = resolvePaddingFor(LayoutPacks.SWISS, highContrast = false)
        assertEquals(0.dp, swissPadding.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, swissPadding.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(swissDefault.calculateTopPadding(), swissPadding.calculateTopPadding())
        assertEquals(swissDefault.calculateBottomPadding(), swissPadding.calculateBottomPadding())

        // Swiss high-contrast: sectionCardBorder != null -> keeps full cardContentPadding
        val (swissHighContrastPadding, swissHighContrastDefault) = resolvePaddingFor(
            LayoutPacks.SWISS,
            highContrast = true,
        )
        assertEquals(swissHighContrastDefault, swissHighContrastPadding)

        // Art Deco (RULE_RAIL): HeadStyle.RULE draws outer top rule -> keeps full cardContentPadding
        val (artDecoPadding, artDecoDefault) = resolvePaddingFor(LayoutPacks.RULE_RAIL)
        assertEquals(artDecoDefault, artDecoPadding)

        // Press: CardStyle.QUIET with bottom rule -> keeps full cardContentPadding
        val (pressPadding, pressDefault) = resolvePaddingFor(LayoutPacks.PRESS)
        assertEquals(pressDefault, pressPadding)

        // Boxed and frosted packs keep full cardContentPadding
        for (pack in listOf(LayoutPacks.COMPACT, LayoutPacks.POLISHED, LayoutPacks.TERMINAL, LayoutPacks.LIQUID_GLASS)) {
            val (padding, defaultPadding) = resolvePaddingFor(pack)
            assertEquals("Expected ${pack.key} to keep default cardContentPadding", defaultPadding, padding)
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h800dp")
    fun swissGridMoreHubAlignsTileEdgesFlushWithProfileCardAt360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileBounds = composeRule.onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inventoryBounds = composeRule.onNodeWithTag("more_item_inventory")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Swiss inventory tile left (${inventoryBounds.left}) to match profile card left (${profileBounds.left})",
            kotlin.math.abs(inventoryBounds.left.value - profileBounds.left.value) <= 1f,
        )
        assertTrue(
            "Expected Swiss inventory tile right (${inventoryBounds.right}) to match profile card right (${profileBounds.right})",
            kotlin.math.abs(inventoryBounds.right.value - profileBounds.right.value) <= 1f,
        )
        assertTrue(
            "Expected Swiss outfits tile left (${outfitsBounds.left}) to match profile card left (${profileBounds.left})",
            kotlin.math.abs(outfitsBounds.left.value - profileBounds.left.value) <= 1f,
        )
        assertTrue(
            "Expected Swiss outfits tile right (${outfitsBounds.right}) to match profile card right (${profileBounds.right})",
            kotlin.math.abs(outfitsBounds.right.value - profileBounds.right.value) <= 1f,
        )
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h800dp")
    fun swissGridMoreHubDeduplicatesTopHairlinesOnSingleColumnAndPreservesProfileRule() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Profile card keeps its top hairline rule; section card and row 0 tile suppress redundant rules; row 1 keeps its divider.
        val profileLayoutInfo = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertTrue(
            "Expected Swiss MoreHubProfileCard to preserve its top hairline rule",
            hasDrawWithContentModifier(profileLayoutInfo),
        )

        val sectionCardLayoutInfo = composeRule
            .onNodeWithTag("more_section_card_world_and_assets")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertFalse(
            "Expected Swiss section card under HeadStyle.STACK to omit top hairline rule",
            hasDrawWithContentModifier(sectionCardLayoutInfo),
        )

        val firstRowTileLayoutInfo = composeRule
            .onNodeWithTag("more_item_inventory")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertFalse(
            "Expected Swiss row 0 tile to omit redundant top hairline rule",
            hasDrawWithContentModifier(firstRowTileLayoutInfo),
        )

        val secondRowTileLayoutInfo = composeRule
            .onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertTrue(
            "Expected Swiss row 1 tile to keep its horizontal divider top hairline rule",
            hasDrawWithContentModifier(secondRowTileLayoutInfo),
        )

        // Collapsing and re-expanding the section hides the card cleanly and restores row rules.
        val _ = composeRule.onNodeWithTag("more_section_toggle_world_and_assets").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_section_card_world_and_assets").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_section_toggle_world_and_assets").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
        assertFalse(
            hasDrawWithContentModifier(
                composeRule.onNodeWithTag("more_item_inventory").fetchSemanticsNode().layoutInfo,
            ),
        )
        assertTrue(
            hasDrawWithContentModifier(
                composeRule.onNodeWithTag("more_item_outfits").fetchSemanticsNode().layoutInfo,
            ),
        )
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w1024dp-h768dp-land")
    fun swissGridMoreHubSuppressesTopHairlineForEveryTileInFirstRowOnWideMultiColumnGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val firstRowTags = listOf(
            "more_item_inventory",
            "more_item_outfits",
            "more_item_places",
            "more_item_area_search",
        )
        firstRowTags.forEach { tag ->
            val layoutInfo = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().layoutInfo
            assertFalse(
                "Expected row 0 tile $tag to omit top hairline rule on wide Swiss grid",
                hasDrawWithContentModifier(layoutInfo),
            )
        }

        val secondRowLayoutInfo = composeRule
            .onNodeWithTag("more_item_parcel")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        assertTrue(
            "Expected row 1 tile more_item_parcel to retain top hairline rule on wide Swiss grid",
            hasDrawWithContentModifier(secondRowLayoutInfo),
        )
    }

    @Test
    fun swissGridLoginAndMoreRuleDeduplicationHelpersAndShellBehaveAsExpected() {
        // Section rule helper: suppressed under HeadStyle.STACK, preserved for HeadStyle.RULE (non-STACK).
        assertFalse(
            shouldMoreSectionDrawTopHairlineRule(
                hasCardBorder = false,
                topRuleWidth = 1.dp,
                headStyle = HeadStyle.STACK,
            ),
        )
        assertTrue(
            shouldMoreSectionDrawTopHairlineRule(
                hasCardBorder = false,
                topRuleWidth = 1.dp,
                headStyle = HeadStyle.RULE,
            ),
        )
        assertFalse(
            shouldMoreSectionDrawTopHairlineRule(
                hasCardBorder = true,
                topRuleWidth = 1.dp,
                headStyle = HeadStyle.RULE,
            ),
        )

        // Tile rule helper: row 0 suppressed when suppressFirstRowTopRule=true; row > 0 preserved.
        assertFalse(
            shouldMoreHubTileDrawTopHairlineRule(
                rowIndex = 0,
                suppressFirstRowTopRule = true,
                profileAndTileBorder = null,
                topRuleWidth = 1.dp,
            ),
        )
        assertTrue(
            shouldMoreHubTileDrawTopHairlineRule(
                rowIndex = 1,
                suppressFirstRowTopRule = true,
                profileAndTileBorder = null,
                topRuleWidth = 1.dp,
            ),
        )
        assertTrue(
            shouldMoreHubTileDrawTopHairlineRule(
                rowIndex = 0,
                suppressFirstRowTopRule = false,
                profileAndTileBorder = null,
                topRuleWidth = 1.dp,
            ),
        )

        // LoginCardShell under SWISS renders login_header_swiss without login_card_shell_top_rule.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                val look = LocalLinkpointLook.current
                LoginCardShell(
                    layout = LayoutPacks.SWISS,
                    look = look,
                    glassEnabled = false,
                ) {
                    LoginBrandHeader(brandHeader = "Linkpoint")
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_header_swiss", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("login_card_shell_top_rule", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun pipBoyMoreProfileCardExposesPlainAccountLabelWithoutBracketsToTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountLabel = "Jane Resident"
        var clicked = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                val look = LocalLinkpointLook.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = LayoutPacks.PIP_BOY,
                    look = look,
                    glassEnabled = false,
                )
                MoreProfileCard(
                    accountLabel = accountLabel,
                    presenceStatus = PresenceStatus.ONLINE,
                    layout = LayoutPacks.PIP_BOY,
                    look = look,
                    hubChrome = hubChrome,
                    glassEnabled = false,
                    onClick = { clicked = true },
                )
            }
        }
        composeRule.waitForIdle()

        val cardNode = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val mergedTexts = cardNode.config[SemanticsProperties.Text].map { it.text }
        val expectedSubtitle = app.getString(R.string.shell_more_my_profile_bio_picks_classifieds)

        assertTrue(
            "Expected Pip-Boy MoreProfileCard TalkBack text to include plain '$accountLabel', got $mergedTexts",
            accountLabel in mergedTexts,
        )
        assertFalse(
            "Expected Pip-Boy MoreProfileCard TalkBack text to omit square brackets, got $mergedTexts",
            mergedTexts.any { it.contains('[') || it.contains(']') },
        )
        assertEquals(
            "Expected accountLabel to appear once without duplicate TalkBack text, got $mergedTexts",
            1,
            mergedTexts.count { it == accountLabel },
        )
        assertTrue(
            "Expected subtitle to remain present in merged card semantics, got $mergedTexts",
            expectedSubtitle in mergedTexts,
        )

        val _ = composeRule.onNodeWithTag("more_item_my_profile").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected tapping Pip-Boy MoreProfileCard to invoke onClick", clicked)
    }

    @Test
    fun pipBoyMoreHubCornerFrameSpecResolvesContrastCompliantBracketsAndPreservesBordersAcrossAllFivePalettes() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val pipBoyPack = LayoutPacks.PIP_BOY
        assertFalse(
            "Expected SurfaceCornerFrame.PIP_BOY_BRACKETS.ownsOuterBorder to remain false",
            SurfaceCornerFrame.PIP_BOY_BRACKETS.ownsOuterBorder,
        )

        pipBoyPaletteKeys.forEach { key ->
            val palette = Palettes.byKey(key)
            val colorScheme = buildLinkpointColorScheme(palette, pipBoyPack)
            val extra = buildLinkpointExtraColors(palette, pipBoyPack)

            listOf(false, true).forEach { highContrast ->
                val minRatio = if (highContrast) 4.5 else 3.0
                val look = LookResolver.resolve(
                    layout = pipBoyPack,
                    colorScheme = colorScheme,
                    extra = extra,
                    highContrast = highContrast,
                )
                assertEquals(
                    "Expected PIP_BOY to resolve SurfaceCornerFrame.PIP_BOY_BRACKETS ($key, hc=$highContrast)",
                    SurfaceCornerFrame.PIP_BOY_BRACKETS,
                    look.toolPanelChrome.surfaceCornerFrame,
                )

                val hubChrome = resolveMoreHubChromeConfig(
                    layout = pipBoyPack,
                    look = look,
                    glassEnabled = false,
                )
                assertNotNull(
                    "Expected PIP_BOY profileAndTileBorder to be preserved ($key, hc=$highContrast)",
                    hubChrome.profileAndTileBorder,
                )
                assertNotNull(
                    "Expected PIP_BOY sectionCardBorder to be preserved ($key, hc=$highContrast)",
                    hubChrome.sectionCardBorder,
                )

                val roleSurfaces = listOf(
                    Triple(MoreHubCornerFrameRole.PROFILE, hubChrome.profileSurfaceColor, 10.dp to 2.dp),
                    Triple(MoreHubCornerFrameRole.SECTION, hubChrome.sectionSurfaceColor, 10.dp to 2.dp),
                    Triple(MoreHubCornerFrameRole.TILE, hubChrome.tileSurfaceColor, 6.dp to 1.5.dp),
                )
                roleSurfaces.forEach { (role, surfaceColor, expectedGeometry) ->
                    val spec = resolveMoreHubCornerFrameSpec(
                        look = look,
                        role = role,
                        accentColor = colorScheme.primary,
                        surfaceBackground = surfaceColor,
                        fallbackBackground = colorScheme.background,
                    )
                    assertNotNull(
                        "Expected non-null corner-frame spec for $role ($key, hc=$highContrast)",
                        spec,
                    )
                    val resolved = spec!!
                    assertEquals(SurfaceCornerFrame.PIP_BOY_BRACKETS, resolved.cornerFrame)
                    assertEquals(
                        "Unexpected armLength for $role ($key, hc=$highContrast)",
                        expectedGeometry.first,
                        resolved.armLength,
                    )
                    assertEquals(
                        "Unexpected strokeWidth for $role ($key, hc=$highContrast)",
                        expectedGeometry.second,
                        resolved.strokeWidth,
                    )
                    val opaqueSurface = surfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
                        ?.copy(alpha = 1f)
                        ?: colorScheme.background.copy(alpha = 1f)
                    val contrast = ColorContrast.contrastRatio(resolved.accentColor, opaqueSurface)
                    assertTrue(
                        "Expected $role bracket contrast >= $minRatio for $key (hc=$highContrast), got $contrast",
                        contrast >= minRatio,
                    )
                }
            }
        }

        // Non-Pip-Boy layout packs must not resolve Pip-Boy corner-frame brackets.
        val fallbackPalette = Palettes.byKey("ink")
        LayoutPacks.ALL.filter { it.navChrome != NavChrome.PIP_BOY }.forEach { pack ->
            val cs = buildLinkpointColorScheme(fallbackPalette, pack)
            val lp = buildLinkpointExtraColors(fallbackPalette, pack)
            val look = LookResolver.resolve(pack, cs, lp)
            MoreHubCornerFrameRole.entries.forEach { role ->
                assertNull(
                    "Expected ${pack.key} ($role) to skip Pip-Boy More Hub corner-frame spec",
                    resolveMoreHubCornerFrameSpec(
                        look = look,
                        role = role,
                        accentColor = cs.primary,
                        surfaceBackground = look.cardSurface,
                        fallbackBackground = cs.background,
                    ),
                )
            }
        }
    }

    @Test
    fun pipBoyMoreHubRendersCornerBracketDecoratorsAndTouchTargetsInDarkAndManualPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = false,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileNode = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertTrue(
            "Expected Pip-Boy MoreProfileCard to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(profileNode.fetchSemanticsNode().layoutInfo),
        )

        val sectionCardNode = composeRule
            .onNodeWithTag("more_section_card_world_and_assets")
            .assertIsDisplayed()
        assertTrue(
            "Expected Pip-Boy MoreSection card container to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(sectionCardNode.fetchSemanticsNode().layoutInfo),
        )

        val tileNode = composeRule
            .onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
        assertTrue(
            "Expected Pip-Boy MoreHubTile to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(tileNode.fetchSemanticsNode().layoutInfo),
        )

        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        assertEquals("Expected tapping Pip-Boy outfits tile to open OUTFITS", "OUTFITS", host.activeMoreSubscreen.value)
    }

    @Test
    fun pipBoyMoreHubRendersCornerBracketDecoratorsInDaylightManualHighContrastMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closePlacesDrawer()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_manual"),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = true,
            ) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val profileNode = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertTrue(
            "Expected Pip-Boy manual HC MoreProfileCard to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(profileNode.fetchSemanticsNode().layoutInfo),
        )

        val sectionCardNode = composeRule
            .onNodeWithTag("more_section_card_world_and_assets")
            .assertIsDisplayed()
        assertTrue(
            "Expected Pip-Boy manual HC MoreSection card container to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(sectionCardNode.fetchSemanticsNode().layoutInfo),
        )

        val tileNode = composeRule
            .onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
        assertTrue(
            "Expected Pip-Boy manual HC MoreHubTile to attach pipBoyCornerBrackets drawWithContent modifier",
            hasDrawWithContentModifier(tileNode.fetchSemanticsNode().layoutInfo),
        )
    }

    @Test
    fun metroMoreProfileCardRenders4dpStartAccentBarAndTileStylingAcrossPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountLabel = "Alice Resident"
        val expectedSubtitle = app.getString(R.string.shell_more_my_profile_bio_picks_classifieds)
        val expectedOnline = PresenceStatus.ONLINE.localizedLabel(app)
        val palettesAndContrast = listOf(
            Palettes.ALL.first { !it.light } to false,
            Palettes.ALL.first { it.light } to false,
            Palettes.byKey("metro") to true,
            Palettes.ALL.first { it.light } to true,
        )

        palettesAndContrast.forEach { (palette, highContrast) ->
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.METRO, highContrast = highContrast)
            val extraColors = buildLinkpointExtraColors(palette, LayoutPacks.METRO, colorScheme, highContrast = highContrast)
            val look = LookResolver.resolve(LayoutPacks.METRO, colorScheme, extraColors, highContrast = highContrast)
            val hubChrome = resolveMoreHubChromeConfig(
                layout = LayoutPacks.METRO,
                look = look,
                glassEnabled = false,
            )

            assertEquals(PreviewCardChrome.METRO_FLAT, look.previewCardChrome)
            assertEquals(4.dp, look.cardAccentBarWidth)
            assertEquals(RectangleShape, look.cardShape)
            assertNull("Expected Metro profileAndTileBorder to remain null", hubChrome.profileAndTileBorder)
            assertEquals(0.dp, hubChrome.topRuleWidth)
            assertEquals(0.dp, hubChrome.bottomRuleWidth)

            val drawnAccent = resolveThemedCardAccentBarDrawColor(
                accentColor = look.cardAccentBarColor,
                look = look,
                containerColor = hubChrome.profileSurfaceColor,
                colorScheme = colorScheme,
            )
            assertNotEquals(Color.Transparent, drawnAccent)
            assertNotEquals(Color.Unspecified, drawnAccent)
            assertTrue(
                "Expected Metro accent bar color to meet chromeFloor (${look.chromeFloor}) for ${palette.key} hc=$highContrast",
                ColorContrast.contrastRatio(drawnAccent, hubChrome.profileSurfaceColor) >= look.chromeFloor,
            )
        }

        var activePalette by mutableStateOf(Palettes.ALL.first { !it.light })
        var activeHighContrast by mutableStateOf(false)
        var clickCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.METRO,
                highContrastOverride = activeHighContrast,
            ) {
                val look = LocalLinkpointLook.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = LayoutPacks.METRO,
                    look = look,
                    glassEnabled = false,
                )
                MoreProfileCard(
                    accountLabel = accountLabel,
                    presenceStatus = PresenceStatus.ONLINE,
                    layout = LayoutPacks.METRO,
                    look = look,
                    hubChrome = hubChrome,
                    glassEnabled = false,
                    onClick = { clickCount++ },
                )
            }
        }

        palettesAndContrast.forEachIndexed { index, (palette, highContrast) ->
            composeRule.runOnIdle {
                activePalette = palette
                activeHighContrast = highContrast
            }
            composeRule.waitForIdle()

            val cardInteraction = composeRule
                .onNodeWithTag("more_item_my_profile")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val cardNode = cardInteraction.fetchSemanticsNode()
            assertTrue(
                "Expected Metro MoreProfileCard to attach DrawWithContentElement for start accent bar (${palette.key}, hc=$highContrast)",
                hasDrawWithContentModifier(cardNode.layoutInfo),
            )
            val mergedTexts = cardNode.config[SemanticsProperties.Text].map { it.text }
            assertTrue(
                "Expected Metro MoreProfileCard to preserve resident accountLabel '$accountLabel', got $mergedTexts",
                accountLabel in mergedTexts,
            )
            assertTrue(
                "Expected Metro MoreProfileCard to lowercase presence metadata '${expectedOnline.lowercase()}', got $mergedTexts",
                expectedOnline.lowercase() in mergedTexts,
            )
            assertTrue(
                "Expected Metro MoreProfileCard to lowercase subtitle '${expectedSubtitle.lowercase()}', got $mergedTexts",
                expectedSubtitle.lowercase() in mergedTexts,
            )

            val _ = cardInteraction.performClick()
            composeRule.waitForIdle()
            assertEquals("Expected click callback to fire for ${palette.key} hc=$highContrast", index + 1, clickCount)
        }
    }

    @Test
    fun drawStartAccentBarHandlesRtlNoOpEdgesAndKeepsNonMetroProfileCardUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountLabel = "Alice Resident"
        val expectedSubtitle = app.getString(R.string.shell_more_my_profile_bio_picks_classifieds)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var activeLayout by mutableStateOf(LayoutPacks.METRO)
        var clicked = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                LinkpointTheme(
                    palette = Palettes.byKey("metro"),
                    layout = activeLayout,
                ) {
                    val look = LocalLinkpointLook.current
                    val hubChrome = resolveMoreHubChromeConfig(
                        layout = activeLayout,
                        look = look,
                        glassEnabled = false,
                    )
                    Box {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .drawStartAccentBar(width = 0.dp, color = Color.Red)
                                .testTag("accent_bar_zero_width"),
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .drawStartAccentBar(width = 4.dp, color = Color.Transparent)
                                .testTag("accent_bar_transparent"),
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .drawStartAccentBar(width = 4.dp, color = Color.Red)
                                .testTag("accent_bar_visible"),
                        )
                        MoreProfileCard(
                            accountLabel = accountLabel,
                            presenceStatus = PresenceStatus.ONLINE,
                            layout = activeLayout,
                            look = look,
                            hubChrome = hubChrome,
                            glassEnabled = false,
                            onClick = { clicked++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse(
            "Expected drawStartAccentBar with 0.dp width to be a no-op",
            hasDrawWithContentModifier(composeRule.onNodeWithTag("accent_bar_zero_width").fetchSemanticsNode().layoutInfo),
        )
        assertFalse(
            "Expected drawStartAccentBar with Transparent color to be a no-op",
            hasDrawWithContentModifier(composeRule.onNodeWithTag("accent_bar_transparent").fetchSemanticsNode().layoutInfo),
        )
        assertTrue(
            "Expected drawStartAccentBar with 4.dp opaque color to attach DrawWithContentElement in LTR",
            hasDrawWithContentModifier(composeRule.onNodeWithTag("accent_bar_visible").fetchSemanticsNode().layoutInfo),
        )

        val ltrCardBounds = composeRule.onNodeWithTag("more_item_my_profile").getUnclippedBoundsInRoot()
        val ltrTitleBounds = composeRule.onNodeWithText(accountLabel, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val ltrLeftInset = ltrTitleBounds.left - ltrCardBounds.left

        // Switch to RTL and verify accent bar modifier stays active, content mirrors, and click still works.
        composeRule.runOnIdle { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        assertTrue(
            "Expected drawStartAccentBar with 4.dp opaque color to attach DrawWithContentElement in RTL",
            hasDrawWithContentModifier(composeRule.onNodeWithTag("accent_bar_visible").fetchSemanticsNode().layoutInfo),
        )
        val rtlCardNode = composeRule
            .onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .fetchSemanticsNode()
        assertTrue(
            "Expected Metro MoreProfileCard to keep DrawWithContentElement in RTL",
            hasDrawWithContentModifier(rtlCardNode.layoutInfo),
        )
        val rtlCardBounds = composeRule.onNodeWithTag("more_item_my_profile").getUnclippedBoundsInRoot()
        val rtlTitleBounds = composeRule.onNodeWithText(accountLabel, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val rtlRightInset = rtlCardBounds.right - rtlTitleBounds.right
        assertTrue(
            "Expected RTL title inset from right edge ($rtlRightInset) to mirror LTR inset from left edge ($ltrLeftInset)",
            kotlin.math.abs(rtlRightInset.value - ltrLeftInset.value) <= 2f,
        )
        val _ = composeRule.onNodeWithTag("more_item_my_profile").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicked)

        // Verify non-Metro pack (DEFAULT) keeps its original casing and does not draw a Metro start accent bar.
        composeRule.runOnIdle {
            direction = LayoutDirection.Ltr
            activeLayout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()

        val defaultCardNode = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed().fetchSemanticsNode()
        assertFalse(
            "Expected DEFAULT MoreProfileCard not to attach Metro start accent bar",
            hasDrawWithContentModifier(defaultCardNode.layoutInfo),
        )
        val defaultTexts = defaultCardNode.config[SemanticsProperties.Text].map { it.text }
        assertTrue(
            "Expected DEFAULT MoreProfileCard to keep original subtitle casing '$expectedSubtitle', got $defaultTexts",
            expectedSubtitle in defaultTexts,
        )
    }

    private fun countLiquidGlassElementsInSubtree(
        node: SemanticsNode,
        stopAtAncestor: LayoutInfo? = null,
    ): Int {
        val visited = LinkedHashSet<LayoutInfo>()
        var count = 0
        fun visitLayout(info: LayoutInfo?) {
            var current = info
            while (current != null && current != stopAtAncestor) {
                if (!visited.add(current)) break
                count += current.getModifierInfo().count { it.modifier is ThemedLiquidGlassElement }
                if (stopAtAncestor == null) break
                current = current.parentInfo
            }
        }
        fun walk(current: SemanticsNode) {
            visitLayout(current.layoutInfo)
            for (child in current.children) {
                walk(child)
            }
        }
        walk(node)
        return count
    }

    private fun hasBorderModifierInSubtree(node: SemanticsNode): Boolean {
        if (node.layoutInfo.getModifierInfo().any { it.modifier.javaClass.simpleName.contains("Border", ignoreCase = true) }) {
            return true
        }
        return node.children.any { hasBorderModifierInSubtree(it) }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun moreScreenInsideDesktopModalAndFloaterSuppressesNestedFrostingAndRendersInsetBorders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val frostedPacks = listOf(LayoutPacks.POLISHED, LayoutPacks.LIQUID_GLASS, LayoutPacks.ORBITAL, LayoutPacks.PSP_XMB)
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(frostedPacks.first())
        var hostMode by mutableStateOf("modal")

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        when (hostMode) {
                            "modal" -> {
                                DesktopModalOverlayDialog(
                                    title = "More",
                                    onDismissRequest = {},
                                ) {
                                    MoreScreen(host = host)
                                }
                            }

                            "floater" -> {
                                FloaterWindowFrame(
                                    panelId = "more",
                                    title = "More",
                                    rect = LpRect(xDp = 24, yDp = 24, widthDp = 640, heightDp = 620),
                                    viewport = LpViewport(widthDp = 1024, heightDp = 768),
                                    stackIndex = 0,
                                    isFocused = true,
                                    shaded = false,
                                    canMinimise = true,
                                    canClose = true,
                                    onFocus = {},
                                    onRectChange = {},
                                    onToggleShade = {},
                                    onMinimise = {},
                                    onClose = {},
                                ) {
                                    MoreScreen(host = host)
                                }
                            }

                            else -> {
                                MoreScreen(host = host)
                            }
                        }
                    }
                }
            }
        }

        for (pack in frostedPacks) {
            composeRule.runOnIdle {
                activePack = pack
                hostMode = "modal"
            }
            composeRule.waitForIdle()

            val modalDialogNode = composeRule
                .onNodeWithTag("desktop_modal_overlay_dialog", useUnmergedTree = true)
                .fetchSemanticsNode()
            val modalMoreListNode = composeRule
                .onNodeWithTag("more_menu_list", useUnmergedTree = true)
                .fetchSemanticsNode()
            val modalProfileNode = composeRule
                .onNodeWithTag("more_item_my_profile", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val modalSectionNode = composeRule
                .onNodeWithTag("more_section_card_world_and_assets", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()

            assertEquals(
                "${pack.key} DesktopModalOverlayDialog must render exactly 1 outer ThemedLiquidGlassElement",
                1,
                countLiquidGlassElementsInSubtree(modalDialogNode),
            )
            assertEquals(
                "${pack.key} MoreProfileCard inside DesktopModalOverlayDialog must attach 0 nested ThemedLiquidGlassElement modifiers",
                0,
                countLiquidGlassElementsInSubtree(modalProfileNode, stopAtAncestor = modalMoreListNode.layoutInfo),
            )
            assertEquals(
                "${pack.key} MoreSection card inside DesktopModalOverlayDialog must attach 0 nested ThemedLiquidGlassElement modifiers",
                0,
                countLiquidGlassElementsInSubtree(modalSectionNode, stopAtAncestor = modalMoreListNode.layoutInfo),
            )
            assertTrue(
                "${pack.key} MoreProfileCard inside DesktopModalOverlayDialog must render a frosted inset border",
                hasBorderModifierInSubtree(modalProfileNode),
            )
            assertTrue(
                "${pack.key} MoreSection card inside DesktopModalOverlayDialog must render a frosted inset border",
                hasBorderModifierInSubtree(modalSectionNode),
            )

            composeRule.runOnIdle {
                hostMode = "floater"
            }
            composeRule.waitForIdle()

            val floaterMoreListNode = composeRule
                .onNodeWithTag("more_menu_list", useUnmergedTree = true)
                .fetchSemanticsNode()
            val floaterProfileNode = composeRule
                .onNodeWithTag("more_item_my_profile", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val floaterSectionNode = composeRule
                .onNodeWithTag("more_section_card_world_and_assets", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()

            assertEquals(
                "${pack.key} MoreProfileCard inside FloaterWindowFrame must attach 0 nested ThemedLiquidGlassElement modifiers",
                0,
                countLiquidGlassElementsInSubtree(floaterProfileNode, stopAtAncestor = floaterMoreListNode.layoutInfo),
            )
            assertEquals(
                "${pack.key} MoreSection card inside FloaterWindowFrame must attach 0 nested ThemedLiquidGlassElement modifiers",
                0,
                countLiquidGlassElementsInSubtree(floaterSectionNode, stopAtAncestor = floaterMoreListNode.layoutInfo),
            )
            assertTrue(
                "${pack.key} MoreProfileCard inside FloaterWindowFrame must render a frosted inset border",
                hasBorderModifierInSubtree(floaterProfileNode),
            )
            assertTrue(
                "${pack.key} MoreSection card inside FloaterWindowFrame must render a frosted inset border",
                hasBorderModifierInSubtree(floaterSectionNode),
            )

            composeRule.runOnIdle {
                hostMode = "standalone"
            }
            composeRule.waitForIdle()

            val standaloneMoreListNode = composeRule
                .onNodeWithTag("more_menu_list", useUnmergedTree = true)
                .fetchSemanticsNode()
            val standaloneProfileNode = composeRule
                .onNodeWithTag("more_item_my_profile", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val standaloneSectionNode = composeRule
                .onNodeWithTag("more_section_card_world_and_assets", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertEquals(
                "${pack.key} standalone MoreProfileCard must retain 1 ThemedLiquidGlassElement",
                1,
                countLiquidGlassElementsInSubtree(standaloneProfileNode, stopAtAncestor = standaloneMoreListNode.layoutInfo),
            )
            assertEquals(
                "${pack.key} standalone MoreSection card must retain 1 ThemedLiquidGlassElement",
                1,
                countLiquidGlassElementsInSubtree(standaloneSectionNode, stopAtAncestor = standaloneMoreListNode.layoutInfo),
            )
        }
    }
}
