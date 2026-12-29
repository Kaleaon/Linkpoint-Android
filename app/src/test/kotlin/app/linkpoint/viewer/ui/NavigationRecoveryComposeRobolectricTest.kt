package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
