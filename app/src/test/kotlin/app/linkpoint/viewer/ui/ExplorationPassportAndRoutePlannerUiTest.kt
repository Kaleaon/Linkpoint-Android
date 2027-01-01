package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.CardinalBearing
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.RouteGuidance
import app.linkpoint.core.tools.RouteWaypoint
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExplorationPassportAndRoutePlannerUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun legendSheetPersistsVisitedRegionsAndActiveRouteToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = app.host.prefs
        WorldMapOverlayLayers.saveToPrefs(prefs, WorldMapOverlayLayers.DEFAULT)

        var layers by mutableStateOf(WorldMapOverlayLayers.fromPrefs(prefs))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLegendSheet(
                    layers = layers,
                    onUpdateLayers = { transform ->
                        val next = transform(layers)
                        layers = next
                        WorldMapOverlayLayers.saveToPrefs(prefs, next)
                    },
                    onReset = {
                        layers = WorldMapOverlayLayers.DEFAULT
                        WorldMapOverlayLayers.saveToPrefs(prefs, WorldMapOverlayLayers.DEFAULT)
                    },
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_visited_regions")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_active_route")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()

        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_visited_regions")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_active_route")
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_visited_regions").assertIsOff()
        val _ = composeRule.onNodeWithTag("world_map_legend_toggle_active_route").assertIsOff()

        val reloaded = WorldMapOverlayLayers.fromPrefs(prefs)
        assertFalse(reloaded.showVisitedRegions)
        assertFalse(reloaded.showActiveRoute)
    }

    @Test
    fun simInfoCardShowsVisitedBadgeRouteStatsAndPlanClearRouteActions() {
        var planClicks = 0
        var clearClicks = 0
        var passportClicks = 0
        val summary = ExplorationContinents.summarize(mapOf((1030 to 975) to 4))
        val route = ContiguousRoute(
            waypoints = listOf(
                RouteWaypoint(1028, 975, "StartSim", access = 13),
                RouteWaypoint(1029, 975, "MidSim", access = 13),
                RouteWaypoint(1030, 975, "SSPE1205", access = 21),
            ),
        )
        val snapshot = WorldMapSimInfoSnapshot(
            regionName = "SSPE1205",
            gridX = 1030,
            gridY = 975,
            localX = 128f,
            localY = 128f,
            localZ = 25f,
            regionHandle = MapTiles.regionHandle(1030, 975),
            isCurrentRegion = false,
            isOnline = true,
            access = 21,
            maturityKind = RegionRatingKind.MODERATE,
            residentCount = 3,
            waterHeightLabel = "20 m",
            regionFlags = emptyList(),
            agentDots = emptyList(),
            mapItems = emptyList(),
        )

        var activeRoute by mutableStateOf<ContiguousRoute?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapSimInfoCard(
                    snapshot = snapshot,
                    isBeaconActive = false,
                    onTeleport = {},
                    onToggleBeacon = {},
                    onCopySlurl = {},
                    onRefreshInfo = {},
                    onSelectMapItem = {},
                    visitCount = 4,
                    continentProgress = summary.progressFor(
                        ExplorationContinents.continentFor(1030, 975)!!,
                    ),
                    activeRoute = activeRoute,
                    isPlanningRoute = false,
                    suppressExplorationOverlays = false,
                    onPlanRoute = {
                        planClicks++
                        activeRoute = route
                    },
                    onClearRoute = {
                        clearClicks++
                        activeRoute = null
                    },
                    onOpenPassport = { passportClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("sim_info_visited_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_continent_progress").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_plan_route_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, planClicks)

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sim_info_active_route_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sim_info_clear_route_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clearClicks)

        val _ = composeRule.onNodeWithTag("sim_info_passport_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, passportClicks)
    }

    @Test
    fun rlvaSuppressionHidesVisitedBadgeRouteControlsAndMiniChipGuidance() {
        assertTrue(shouldSuppressExplorationOverlays(worldMapLocked = true, hideLocation = false, miniMapLocked = false))
        assertTrue(shouldSuppressExplorationOverlays(worldMapLocked = false, hideLocation = true, miniMapLocked = false))
        assertTrue(shouldSuppressExplorationOverlays(worldMapLocked = false, hideLocation = false, miniMapLocked = true))
        assertFalse(shouldSuppressExplorationOverlays(worldMapLocked = false, hideLocation = false, miniMapLocked = false))

        val guidance = RouteGuidance(
            nextRegionName = "SSPE1206",
            nextGridX = 1031,
            nextGridY = 975,
            bearing = CardinalBearing.EAST,
            remainingCrossings = 3,
            remainingDistanceMeters = 768,
        )
        val drawDistanceFlow = MutableStateFlow(128f)
        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())

        var suppressed by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapMiniStatusChip(
                    drawDistanceMetersFlow = drawDistanceFlow,
                    nearbyFlow = nearbyFlow,
                    tileStatus = WorldMapTileStatus.LIVE,
                    routeGuidance = guidance,
                    suppressExplorationOverlays = suppressed,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("map_mini_route_guidance").assertIsDisplayed()

        suppressed = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_mini_route_guidance").assertDoesNotExist()
    }

    @Test
    fun explorationPassportSheetDisplaysStatsContinentBarsAndHandlesTrailTap() {
        val records = listOf(
            VisitedRegionRecord(1030, 975, "SSPE1205", 1_000L, 9_000L, 3),
            VisitedRegionRecord(980, 1000, "Ahern", 500L, 4_000L, 2),
        )
        val summary = ExplorationContinents.summarize(
            records.associate { it.gridKey to it.visitCount },
        )
        var tappedRegion: VisitedRegionRecord? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ExplorationPassportSheet(
                    summary = summary,
                    recentTrail = records,
                    onSelectRegion = { tappedRegion = it },
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("exploration_passport_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("exploration_passport_unique_count").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("exploration_passport_continent_bellisseria").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("exploration_passport_continent_mainland").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SSPE1205").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("exploration_passport_trail_1030_975")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals("SSPE1205", tappedRegion?.regionName)
    }
}
