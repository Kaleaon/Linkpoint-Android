package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExtendedScreensSubViewParityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CALENDAR, "events")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, "mixer")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST, "all")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES, "auto_rules")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_DESTINATIONS, "featured")
    }

    @Test
    fun extendedMultiTabScreensMatchRegistryAndRoutingContracts() {
        val expectedEntries = mapOf(
            ScreenSubViewRegistry.SCREEN_CONTACTS to listOf("friends" to "01", "groups" to "02", "blocked" to "03"),
            ScreenSubViewRegistry.SCREEN_CALENDAR to listOf("events" to "01", "watchdog" to "02"),
            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST to listOf("all" to "01", "temporary" to "02", "permanent" to "03"),
            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES to listOf("auto_rules" to "01", "routines" to "02"),
            ScreenSubViewRegistry.SCREEN_SOUND to listOf("mixer" to "01", "ui_sounds" to "02", "alerts" to "03"),
            ScreenSubViewRegistry.SCREEN_DESTINATIONS to listOf("featured" to "01", "categories" to "02"),
        )

        expectedEntries.forEach { (screenKey, expected) ->
            assertTrue(
                "$screenKey must be registered in LIVE_SHELL_SCREENS",
                screenKey in ScreenSubViewRegistry.LIVE_SHELL_SCREENS,
            )
            val actual = app.host.subViews.entriesFor(screenKey).map { it.id to it.code }
            assertEquals("Sub-view entries mismatch for $screenKey", expected, actual)
            assertEquals(expected.first().first, app.host.subViews.activeSubView(screenKey))
        }

        assertEquals(
            ScreenSubViewRegistry.SCREEN_CALENDAR,
            resolveSubViewKey(NavDestination.MORE, "CALENDAR", activeWorldToolName = null),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_SOUND,
            resolveSubViewKey(NavDestination.MORE, "SOUND", activeWorldToolName = null),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST,
            resolveSubViewKey(NavDestination.MORE, "ASSET_BLACKLIST", activeWorldToolName = null),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_DESTINATIONS,
            resolveSubViewKey(NavDestination.MORE, "DESTINATIONS", activeWorldToolName = null),
        )
        assertEquals(
            ScreenSubViewRegistry.SCREEN_SOUND,
            resolveSplitCockpitSubViewKey(SplitCockpitPane.SOUND),
        )
    }

    @Test
    fun destinationsUrlForSubViewResolvesFeaturedAndCategories() {
        assertEquals(
            "https://secondlife.com/destinations",
            PlacesUiLogic.destinationsUrlForSubView("https://secondlife.com/destinations", "featured"),
        )
        assertEquals(
            "https://secondlife.com/destinations/categories",
            PlacesUiLogic.destinationsUrlForSubView("https://secondlife.com/destinations", "categories"),
        )
        assertEquals(
            "https://secondlife.com/destinations/categories",
            PlacesUiLogic.destinationsUrlForSubView("https://secondlife.com/destinations/", "categories"),
        )
        assertEquals(
            "https://example.org/custom-guide",
            PlacesUiLogic.destinationsUrlForSubView("https://example.org/custom-guide", "categories"),
        )
    }

    @Test
    fun calendarScreenSuppressesInlineTabsWhenShellHostedAndSyncsWithHost() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Column {
                    SubViewBarHost(host = app.host, screenKey = ScreenSubViewRegistry.SCREEN_CALENDAR)
                    CompositionLocalProvider(LocalShellHostedSubViewKey provides ScreenSubViewRegistry.SCREEN_CALENDAR) {
                        CalendarScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onAllNodesWithTag("calendar_tab_row").assertCountEquals(0)
        val _ = composeRule.onAllNodesWithTag("calendar_tab_events").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("calendar_tab_watchdog").assertCountEquals(1)

        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog").performClick()
        composeRule.waitForIdle()

        assertEquals("watchdog", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))
    }

    @Test
    fun soundScreenSuppressesInlineTabStripWhenShellHostedAndSyncsWithHost() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Column {
                    SubViewBarHost(host = app.host, screenKey = ScreenSubViewRegistry.SCREEN_SOUND)
                    CompositionLocalProvider(LocalShellHostedSubViewKey provides ScreenSubViewRegistry.SCREEN_SOUND) {
                        SoundScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onAllNodesWithTag("sound_screen_tabs").assertCountEquals(0)
        val _ = composeRule.onAllNodesWithTag("sound_screen_tab_mixer").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("sound_screen_tab_ui_sounds").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("sound_screen_tab_alerts").assertCountEquals(1)

        val _ = composeRule.onNodeWithTag("sound_screen_tab_ui_sounds").performClick()
        composeRule.waitForIdle()

        assertEquals("ui_sounds", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_SOUND))
    }

    @Test
    fun assetBlacklistSuppressesInlineScopeChipsWhenShellHostedAndKeepsTypeFilters() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    SubViewBarHost(host = app.host, screenKey = ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST)
                    CompositionLocalProvider(LocalShellHostedSubViewKey provides ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST) {
                        AssetBlacklistScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onAllNodesWithTag("blacklist_scope_all").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("blacklist_scope_temporary").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("blacklist_scope_permanent").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("blacklist_type_all").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("blacklist_scope_temporary").performClick()
        composeRule.waitForIdle()

        assertEquals("temporary", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST))
    }

    @Test
    fun routinesAndRulesOrdersAutoRulesBeforeRoutinesAndSyncsWithHost() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoutinesAndRulesContent(
                    allRoutines = BuiltInRoutines.ALL,
                    customRoutines = emptyList(),
                    rules = DefaultAutomationRules.STARTER_RULES,
                    availableAoSetNames = listOf("Default AO"),
                    routineStatus = QuickRoutineStatus.Idle,
                    killSwitchEngaged = false,
                    bannerState = null,
                    host = app.host,
                    onBack = {},
                    onRunRoutine = {},
                    onStopRoutine = {},
                    onSaveRoutine = {},
                    onDeleteRoutine = {},
                    onMoveCustomRoutine = { _, _ -> },
                    onSaveRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUndoBanner = {},
                    onDismissBanner = {},
                )
            }
        }

        val autoRulesBounds = composeRule.onNodeWithTag("automation_tab_auto_rules").getUnclippedBoundsInRoot()
        val routinesBounds = composeRule.onNodeWithTag("automation_tab_routines").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Auto Rules (${autoRulesBounds.left}) to appear to the left of Routines (${routinesBounds.left})",
            autoRulesBounds.left < routinesBounds.left,
        )

        val _ = composeRule.onNodeWithTag("automation_tab_routines").performClick()
        composeRule.waitForIdle()

        assertEquals("routines", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES))
    }

    @Test
    fun placesDestinationsTabExposesFeaturedAndCategoriesSubViews() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    SubViewBarHost(host = app.host, screenKey = ScreenSubViewRegistry.SCREEN_DESTINATIONS)
                    CompositionLocalProvider(LocalShellHostedSubViewKey provides ScreenSubViewRegistry.SCREEN_DESTINATIONS) {
                        PlacesDestinationsTabContent(
                            host = app.host,
                            activeGrid = app.host.activeGrid.value,
                            destinationsUrl = "",
                            destinationsExpanded = false,
                            onToggleDestinationsExpanded = {},
                            destinationsReloadNonce = 0,
                            onReloadDestinations = {},
                            slurlFocusRequester = FocusRequester(),
                            onDismiss = {},
                            isCompactHeight = false,
                            headerContent = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onAllNodesWithTag("destinations_tab_featured").assertCountEquals(1)
        val _ = composeRule.onAllNodesWithTag("destinations_tab_categories").assertCountEquals(1)

        val _ = composeRule.onNodeWithTag("destinations_tab_categories").performClick()
        composeRule.waitForIdle()

        assertEquals("categories", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_DESTINATIONS))
    }
}
