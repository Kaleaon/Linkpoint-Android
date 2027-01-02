package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class NavigationRecoveryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
                    visibleNavDestinations = NavDestination.COMPACT_ITEMS + NavDestination.INVENTORY,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
    }

    @Test
    fun moreScreen_socialPresetOmitsGroupsTileWhileKeepingNonPromotedTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val socialVisible = NavigationLayoutPreset.SOCIAL.toSettings().toProjection().compactItems
        assertTrue(NavDestination.GROUPS in socialVisible)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = socialVisible,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("more_item_groups").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("more_item_outfits").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun moreScreen_builderPresetOmitsPromotedInventoryObjectsAndParcelTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val builderVisible = NavigationLayoutPreset.BUILDER.toSettings().toProjection().compactItems
        assertTrue(NavDestination.INVENTORY in builderVisible)
        assertTrue(NavDestination.OBJECTS in builderVisible)
        assertTrue(NavDestination.PARCEL in builderVisible)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = builderVisible,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_area_search").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_parcel").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("more_item_groups").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun moreScreen_customPromotionOmitsOutfitsTransactionsAndBlockedTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val customVisible = listOf(
            NavDestination.WORLD,
            NavDestination.OUTFITS,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
            NavDestination.MORE,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = customVisible,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("more_item_outfits").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_transactions").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_blocked").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_inventory"))
        val _ = composeRule.onNodeWithTag("more_item_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
        val _ = composeRule.onNodeWithTag("more_item_groups").assertIsDisplayed()
    }

    @Test
    fun moreScreen_emptyDesktopVisibleListKeepsAllSevenPromotableTilesVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MoreScreen(
                    host = app.host,
                    visibleNavDestinations = emptyList(),
                )
            }
        }
        composeRule.waitForIdle()

        val expectedTags = listOf(
            "more_item_inventory",
            "more_item_outfits",
            "more_item_area_search",
            "more_item_parcel",
            "more_item_groups",
            "more_item_transactions",
            "more_item_blocked",
        )
        for (tag in expectedTags) {
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }
    }

    @Test
    fun moreScreen_pendingMoreNavigationStillOpensPromotedSubscreenRoute() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selectedPrimary = mutableListOf<NavDestination>()
        val socialVisible = NavigationLayoutPreset.SOCIAL.toSettings().toProjection().compactItems
        assertTrue(NavDestination.GROUPS in socialVisible)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    MoreScreen(
                        host = app.host,
                        visibleNavDestinations = socialVisible,
                        onSelectNavDestination = { selectedPrimary += it },
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                app.host.pendingMoreNavigation.value = 7701L to MoreScreen.GROUPS.name
            }
            composeRule.waitForIdle()

            assertEquals(MoreScreen.GROUPS.name, app.host.activeMoreSubscreen.value)
            assertNull(app.host.pendingMoreNavigation.value)
            assertTrue("pendingMoreNavigation must not redirect to primary tab", selectedPrimary.isEmpty())
        } finally {
            app.host.pendingMoreNavigation.value = null
            app.host.activeMoreSubscreen.value = null
        }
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

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_settings_button").performScrollTo().assertIsDisplayed().performClick()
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

    @Test
    fun metroOverflowMenuActions_scopesMoreBadgeToHiddenDestinations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pivotItems = listOf(NavDestination.WORLD, NavDestination.INVENTORY)
        val fullOverflowLayout = NavigationLayoutProjection(
            pivotItems = pivotItems,
            overflowItems = NavDestination.ALL_ITEMS.filterNot { it in pivotItems },
        )
        val hiddenFriendsLayout = NavigationLayoutProjection(
            wideItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.GROUPS,
                NavDestination.MORE,
            ),
            pivotItems = listOf(
                NavDestination.WORLD,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
            ),
            overflowItems = listOf(NavDestination.GROUPS, NavDestination.MORE),
        )
        val baseBadges = mapOf(
            NavDestination.CHAT to 2,
            NavDestination.FRIENDS to 5,
            NavDestination.GROUPS to 3,
        )
        val rolledBadges = resolveShellDestinationBadgesWithMoreRollup(
            baseBadges = baseBadges,
            visibleNavDestinations = pivotItems,
        )
        var allVisibleActionTrailingByTag: Map<String, Boolean> = emptyMap()
        var customPivotHiddenFriendsTrailingByTag: Map<String, Boolean> = emptyMap()

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val allVisibleState = ShellChromeState(
                    title = "Linkpoint",
                    subtitle = "Morris",
                    balance = "L$ 500",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    destinationBadges = rolledBadges,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    navLayout = fullOverflowLayout,
                )
                allVisibleActionTrailingByTag = metroOverflowMenuActions(
                    state = allVisibleState,
                    includeHeaderActions = false,
                ).associate { action -> (action.testTag ?: "") to (action.trailingContent != null) }

                val hiddenFriendsState = allVisibleState.copy(navLayout = hiddenFriendsLayout)
                customPivotHiddenFriendsTrailingByTag = metroOverflowMenuActions(
                    state = hiddenFriendsState,
                    includeHeaderActions = false,
                    pivotItems = pivotItems,
                ).associate { action -> (action.testTag ?: "") to (action.trailingContent != null) }
            }
        }
        composeRule.waitForIdle()

        assertEquals(true, allVisibleActionTrailingByTag["metro_appbar_dest_chat"])
        assertEquals(true, allVisibleActionTrailingByTag["metro_appbar_dest_${NavDestination.FRIENDS.testTagKey}"])
        assertEquals(true, allVisibleActionTrailingByTag["metro_appbar_dest_groups"])
        assertEquals(false, allVisibleActionTrailingByTag["metro_appbar_dest_more"])
        assertNull(allVisibleActionTrailingByTag["metro_appbar_dest_inventory"])

        assertEquals(true, customPivotHiddenFriendsTrailingByTag["metro_appbar_dest_chat"])
        assertEquals(true, customPivotHiddenFriendsTrailingByTag["metro_appbar_dest_groups"])
        assertEquals(true, customPivotHiddenFriendsTrailingByTag["metro_appbar_dest_more"])
        assertNotNull(customPivotHiddenFriendsTrailingByTag["metro_appbar_dest_more"])
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun ultraCompactMetro_builderPreset_hidesPivotRendersCompactAppBarAndSurfacesDisplacedFriendsInMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val compactPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 320.dp,
        )
        val chromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.TOP_PIVOT,
            useStartRail = compactPolicy.useStartRail,
            isUltraCompact = true,
            suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, chromeMode)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                CompositionLocalProvider(
                    LocalShellCompactHeightPolicy provides compactPolicy,
                    LocalRenderedNavChromeMode provides chromeMode,
                ) {
                    Box(Modifier.width(320.dp).height(640.dp)) {
                        MetroPivotShell(
                            state = ShellChromeState(
                                title = "More",
                                subtitle = "Morris",
                                balance = "L$ 500",
                                isWide = false,
                                isCompactHeight = false,
                                isUltraCompactWidth = true,
                                snack = snack,
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                                navLayout = navLayout,
                                layout = LayoutPacks.byKey("metro"),
                                viewportWidthDp = 320.dp,
                                renderedNavChromeMode = chromeMode,
                            ),
                        ) {
                            MoreScreen(
                                host = app.host,
                                visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_metro_appbar").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("nav_tab_people").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_map"))
        val _ = composeRule.onNodeWithTag("more_item_nav_map").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_people"))
        val _ = composeRule.onNodeWithTag("more_item_nav_people").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun ultraCompactMetro_fourSlotBar_surfacesDisplacedInventoryInMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutSettings.DEFAULT.copy(compactPrimarySlots = 4).toProjection()
        val chromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.TOP_PIVOT,
            useStartRail = false,
            isUltraCompact = true,
            suppressPspPivotStrip = false,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, chromeMode)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                CompositionLocalProvider(LocalRenderedNavChromeMode provides chromeMode) {
                    Box(Modifier.width(320.dp).height(640.dp)) {
                        MetroPivotShell(
                            state = ShellChromeState(
                                title = "More",
                                subtitle = "Morris",
                                balance = "L$ 500",
                                isWide = false,
                                isUltraCompactWidth = true,
                                snack = snack,
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                                navLayout = navLayout,
                                layout = LayoutPacks.byKey("metro"),
                                viewportWidthDp = 320.dp,
                                renderedNavChromeMode = chromeMode,
                            ),
                        ) {
                            MoreScreen(
                                host = app.host,
                                visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_metro_appbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_inventory").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_nav_map").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactHeightPspXmb_explorerPreset_suppressesPivotAndSurfacesDisplacedFriendsInMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        val compactPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 360.dp,
        )
        val chromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.PSP_XMB,
            useStartRail = compactPolicy.useStartRail,
            isUltraCompact = true,
            suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, chromeMode)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                CompositionLocalProvider(
                    LocalShellCompactHeightPolicy provides compactPolicy,
                    LocalRenderedNavChromeMode provides chromeMode,
                ) {
                    Box(Modifier.width(360.dp).height(460.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "More",
                                subtitle = "Morris",
                                balance = "L$ 500",
                                isWide = false,
                                isCompactHeight = true,
                                snack = snack,
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                                navLayout = navLayout,
                                layout = LayoutPacks.PSP_XMB,
                                viewportWidthDp = 360.dp,
                                renderedNavChromeMode = chromeMode,
                            ),
                        ) {
                            MoreScreen(
                                host = app.host,
                                visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("shell_psp_xmb_pivot_strip").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_people"))
        val _ = composeRule.onNodeWithTag("more_item_nav_people").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_map").fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun tabletopPspXmb_suppressesPivotAndSurfacesDisplacedFriendsInMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 380, right = 360, bottom = 400),
            isSeparating = true,
        )
        val compactPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 760.dp,
            posture = tabletopPosture,
        )
        assertFalse(compactPolicy.useStartRail)
        val chromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.PSP_XMB,
            useStartRail = compactPolicy.useStartRail,
            isUltraCompact = false,
            suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine || tabletopPosture.isTabletop,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, chromeMode)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                CompositionLocalProvider(
                    LocalWindowPosture provides tabletopPosture,
                    LocalShellCompactHeightPolicy provides compactPolicy,
                    LocalRenderedNavChromeMode provides chromeMode,
                ) {
                    Box(Modifier.width(360.dp).height(720.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "More",
                                subtitle = "Morris",
                                balance = "L$ 500",
                                isWide = true,
                                snack = snack,
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                                navLayout = navLayout,
                                layout = LayoutPacks.PSP_XMB,
                                viewportWidthDp = 760.dp,
                                renderedNavChromeMode = chromeMode,
                            ),
                        ) {
                            MoreScreen(
                                host = app.host,
                                visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("shell_psp_xmb_pivot_strip").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_people"))
        val _ = composeRule.onNodeWithTag("more_item_nav_people").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun standardCompactPspXmb_rendersDualStripsAndOmitsVisibleMapFromMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutSettings.DEFAULT.toProjection()
        val compactPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )
        val chromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.PSP_XMB,
            useStartRail = compactPolicy.useStartRail,
            isUltraCompact = false,
            suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT, chromeMode)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                CompositionLocalProvider(
                    LocalShellCompactHeightPolicy provides compactPolicy,
                    LocalRenderedNavChromeMode provides chromeMode,
                ) {
                    Box(Modifier.width(360.dp).height(760.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "More",
                                subtitle = "Morris",
                                balance = "L$ 500",
                                isWide = false,
                                snack = snack,
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.MORE,
                                onSelectDestination = {},
                                navLayout = navLayout,
                                layout = LayoutPacks.PSP_XMB,
                                viewportWidthDp = 360.dp,
                                renderedNavChromeMode = chromeMode,
                            ),
                        ) {
                            MoreScreen(
                                host = app.host,
                                visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_psp_xmb_crossbar").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_map").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_people").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_chat").fetchSemanticsNodes().size)
    }

    @Test
    fun startRailPolicyDivergence_alignsVisibleDestinationsWithCompactHeightPolicyInsteadOfUseWideRail() {
        val navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection()

        // Compact-height landscape phone: isWide = false, but compactPolicy.useStartRail = true -> wideItems.
        val landscapePhonePolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
        )
        assertTrue(landscapePhonePolicy.useStartRail)
        val landscapeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            useStartRail = landscapePhonePolicy.useStartRail,
            isUltraCompact = true,
            suppressPspPivotStrip = landscapePhonePolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.START_RAIL, landscapeMode)
        assertEquals(navLayout.wideItems, resolveVisibleNavDestinations(navLayout, landscapeMode))

        // Narrow book foldable: isWide = true (760dp), but compactPolicy.useStartRail = false -> compactItems.
        val narrowBookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 370, top = 0, right = 390, bottom = 800),
            isSeparating = true,
        )
        val narrowBookPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 760.dp,
            posture = narrowBookPosture,
        )
        assertFalse(narrowBookPolicy.useStartRail)
        val narrowBookMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            useStartRail = narrowBookPolicy.useStartRail,
            isUltraCompact = false,
            suppressPspPivotStrip = narrowBookPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, narrowBookMode)
        assertEquals(navLayout.compactItems, resolveVisibleNavDestinations(navLayout, narrowBookMode))

        // Keypad mode on wide screen: isWide = true, but compactPolicy.useStartRail = false -> compactItems.
        val keypadPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 900.dp,
            keypadActive = true,
        )
        assertFalse(keypadPolicy.useStartRail)
        val keypadMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            useStartRail = keypadPolicy.useStartRail,
            isUltraCompact = false,
            suppressPspPivotStrip = keypadPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, keypadMode)
        assertEquals(navLayout.compactItems, resolveVisibleNavDestinations(navLayout, keypadMode))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun desktopWorkspace_moreModalAndFallbackMoreScreenSurfaceSameRecoveryTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetNavigationLayoutSettings()
        val navLayout = NavigationLayoutSettings.DEFAULT.toProjection()

        val desktopChromeMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            useStartRail = true,
            isUltraCompact = false,
            suppressPspPivotStrip = false,
            isDesktopShellActive = true,
        )
        assertEquals(RenderedNavChromeMode.DESKTOP_WORKSPACE, desktopChromeMode)
        assertEquals(
            emptyList<NavDestination>(),
            resolveVisibleNavDestinations(navLayout, desktopChromeMode),
        )

        val expectedRecoveryTags = listOf(
            "more_item_inventory",
            "more_item_nav_map",
            "more_item_nav_chat",
            "more_item_nav_people",
            "more_item_nav_radar",
        )

        var showFallbackMore by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalRenderedNavChromeMode provides desktopChromeMode) {
                    if (showFallbackMore) {
                        DesktopFloaterPanelContent(
                            host = app.host,
                            panelId = "more",
                        )
                    } else {
                        DesktopMoreModalContent(
                            host = app.host,
                            visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                            onDismiss = {},
                            onSelectNavDestination = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (tag in expectedRecoveryTags) {
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }

        composeRule.runOnUiThread {
            showFallbackMore = true
        }
        composeRule.waitForIdle()

        for (tag in expectedRecoveryTags) {
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
        }
    }

    @Test
    fun floatingBookCompactRail_resolvesStartRailAndWideItemsWhileOtherChromesStayCompact() {
        val navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val narrowBookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 376, top = 0, right = 384, bottom = 460),
            isSeparating = true,
        )
        val narrowCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 760.dp,
            posture = narrowBookPosture,
        )
        assertFalse(narrowCompactBookPolicy.useStartRail)

        for (chrome in listOf(NavChrome.LIQUID_GLASS, NavChrome.ORBITAL_HUD)) {
            val useStartRail = narrowCompactBookPolicy.useStartRail ||
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                )
            assertTrue("Expected $chrome to promote to start rail", useStartRail)
            val mode = resolveRenderedNavChromeMode(
                effectiveNavChrome = chrome,
                useStartRail = useStartRail,
                isUltraCompact = true,
                suppressPspPivotStrip = narrowCompactBookPolicy.collapseHeaderToSingleLine,
            )
            assertEquals(RenderedNavChromeMode.START_RAIL, mode)
            assertEquals(navLayout.wideItems, resolveVisibleNavDestinations(navLayout, mode))

            // Keypad mode forces COMPACT_BAR even on compact-height narrow book floating chromes.
            val keypadEffectiveChrome = resolveEffectiveNavChrome(
                requested = chrome,
                keypadActive = true,
            )
            val keypadUseStartRail = narrowCompactBookPolicy.useStartRail ||
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = keypadEffectiveChrome,
                    keypadActive = true,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                )
            assertFalse("Expected $chrome in keypad mode to stay off start rail", keypadUseStartRail)
            val keypadMode = resolveRenderedNavChromeMode(
                effectiveNavChrome = keypadEffectiveChrome,
                useStartRail = keypadUseStartRail,
                isUltraCompact = true,
                suppressPspPivotStrip = narrowCompactBookPolicy.collapseHeaderToSingleLine,
            )
            assertEquals(RenderedNavChromeMode.COMPACT_BAR, keypadMode)
            assertEquals(navLayout.compactItems, resolveVisibleNavDestinations(navLayout, keypadMode))
        }

        // Non-floating narrow book foldable stays COMPACT_BAR / compactItems.
        val bottomDockUseStartRail = narrowCompactBookPolicy.useStartRail ||
            shouldUseFloatingBookCompactRail(
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                keypadActive = false,
                hasBookLeadingPane = true,
                isCompactHeight = true,
                compactPolicy = narrowCompactBookPolicy,
            )
        assertFalse(bottomDockUseStartRail)
        val bottomDockMode = resolveRenderedNavChromeMode(
            effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            useStartRail = bottomDockUseStartRail,
            isUltraCompact = true,
            suppressPspPivotStrip = narrowCompactBookPolicy.collapseHeaderToSingleLine,
        )
        assertEquals(RenderedNavChromeMode.COMPACT_BAR, bottomDockMode)
        assertEquals(navLayout.compactItems, resolveVisibleNavDestinations(navLayout, bottomDockMode))
    }

    @Test
    fun compactHeightNarrowBookOrbitalHud_omitsRailVisibleMoreTilesAndShowsWideRailSettingsPreview() {
        val viewportWidthInt = 760
        val viewportHeightInt = 460
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val wideRailPreviewTitle = app.getString(R.string.settings_nav_layout_wide_rail_preview_title)
        val compactPreviewTitle = app.getString(R.string.settings_nav_layout_compact_preview_title)
        val orbitalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        var capturedMode: RenderedNavChromeMode? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val snack = remember { SnackbarHostState() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { 376.dp.roundToPx() },
                    top = 0,
                    right = with(density) { 384.dp.roundToPx() },
                    bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                ),
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = viewportWidthInt.dp,
                posture = bookPosture,
            )
            // Intentionally seed an outer COMPACT_BAR to prove OrbitalHudShell itself overrides
            // LocalRenderedNavChromeMode to START_RAIL for its content subtree.
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalShellCompactHeightPolicy provides compactPolicy,
                LocalRenderedNavChromeMode provides RenderedNavChromeMode.COMPACT_BAR,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout) {
                    val look = LocalLinkpointLook.current
                    OrbitalHudShell(
                        state = ShellChromeState(
                            title = "More",
                            subtitle = "Morris",
                            balance = "L$ 500",
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidthInt.dp,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                            navLayout = navLayout,
                            layout = orbitalLayout,
                            look = look,
                        ),
                    ) {
                        capturedMode = LocalRenderedNavChromeMode.current
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                MoreScreen(
                                    host = app.host,
                                    visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                                )
                            }
                            SettingsNavigationLayoutPanel(
                                host = app.host,
                                accentColor = MaterialTheme.colorScheme.primary,
                                collapsible = false,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "settings_nav_layout_toggle",
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(RenderedNavChromeMode.START_RAIL, capturedMode)
        val _ = composeRule.onNodeWithTag("shell_orbital_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()

        // All wideItems destinations are visible in the floating start rail, so MoreScreen must not
        // duplicate them as recovery tiles.
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_map").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_people").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_chat").fetchSemanticsNodes().size)

        // SettingsNavigationLayoutPanel must hide compact slot chips and render the Wide Rail preview.
        assertEquals(0, composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_5").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText(wideRailPreviewTitle, ignoreCase = true).assertExists()
        composeRule.onNodeWithText(compactPreviewTitle, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun compactHeightNarrowBookLiquidGlass_omitsRailVisibleMoreTilesAndShowsWideRailSettingsPreview() {
        val viewportWidthInt = 760
        val viewportHeightInt = 460
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val wideRailPreviewTitle = app.getString(R.string.settings_nav_layout_wide_rail_preview_title)
        val compactPreviewTitle = app.getString(R.string.settings_nav_layout_compact_preview_title)
        var capturedMode: RenderedNavChromeMode? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val snack = remember { SnackbarHostState() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { 376.dp.roundToPx() },
                    top = 0,
                    right = with(density) { 384.dp.roundToPx() },
                    bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                ),
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = viewportWidthInt.dp,
                posture = bookPosture,
            )
            // Intentionally seed an outer COMPACT_BAR to prove LiquidGlassShell itself overrides
            // LocalRenderedNavChromeMode to START_RAIL for its content subtree.
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalShellCompactHeightPolicy provides compactPolicy,
                LocalRenderedNavChromeMode provides RenderedNavChromeMode.COMPACT_BAR,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    val look = LocalLinkpointLook.current
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "More",
                            subtitle = "Morris",
                            balance = "L$ 500",
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidthInt.dp,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                            navLayout = navLayout,
                            layout = LayoutPacks.LIQUID_GLASS,
                            look = look,
                        ),
                    ) {
                        capturedMode = LocalRenderedNavChromeMode.current
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                MoreScreen(
                                    host = app.host,
                                    visibleNavDestinations = resolveCurrentVisibleNavDestinations(navLayout),
                                )
                            }
                            SettingsNavigationLayoutPanel(
                                host = app.host,
                                accentColor = MaterialTheme.colorScheme.primary,
                                collapsible = false,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "settings_nav_layout_toggle",
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(RenderedNavChromeMode.START_RAIL, capturedMode)
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_liquid_glass_dock").assertDoesNotExist()

        // All wideItems destinations are visible in the floating start rail, so MoreScreen must not
        // duplicate them as recovery tiles.
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_map").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_inventory").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_people").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("more_item_nav_chat").fetchSemanticsNodes().size)

        // SettingsNavigationLayoutPanel must hide compact slot chips and render the Wide Rail preview.
        assertEquals(0, composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_4").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("settings_nav_layout_compact_slots_5").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithText(wideRailPreviewTitle).assertExists()
        composeRule.onNodeWithText(compactPreviewTitle).assertDoesNotExist()
    }
}
