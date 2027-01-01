package app.linkpoint.core

import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.CardinalBearing
import app.linkpoint.core.tools.ExplorationContinentId
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.RoutePlanResult
import app.linkpoint.core.tools.RouteUnreachableReason
import app.linkpoint.core.tools.WorldMapRoutePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldMapRoutePlannerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun block(
        x: Int,
        y: Int,
        name: String = "Sim_${x}_$y",
        access: Int = 13,
    ): MapBlockInfo = MapBlockInfo(
        x = x,
        y = y,
        name = name,
        access = access,
        regionFlags = 0L,
        waterHeight = 20,
        agents = 0,
        mapImageId = Messages.NULL_UUID,
    )

    @Test
    fun findsShortestOrthogonalRouteDetouringAroundWaterAndOfflineGaps() {
        // Direct east path (1001, 1000) is offline (254) and (1002, 1000) is water (255).
        // Detour north via (1000, 1001) -> (1001, 1001) -> (1002, 1001) -> (1003, 1001) -> (1003, 1000).
        val tiles = listOf(
            block(1000, 1000, "Start"),
            block(1001, 1000, "OfflineGap", access = 254),
            block(1002, 1000, "", access = 255),
            block(1003, 1000, "Goal"),
            block(1000, 1001, "North1"),
            block(1001, 1001, "North2"),
            block(1002, 1001, "North3"),
            block(1003, 1001, "North4"),
        ).associateBy { it.x to it.y }

        val result = WorldMapRoutePlanner.findRoute(
            startX = 1000,
            startY = 1000,
            startRegionName = "Start",
            startAccess = 13,
            goalX = 1003,
            goalY = 1000,
            blocks = tiles,
            maxMaturity = MaturityRating.ADULT,
        )

        assertTrue(result is RoutePlanResult.Found)
        val route = (result as RoutePlanResult.Found).route
        assertEquals(6, route.waypoints.size)
        assertEquals(5, route.totalCrossings)
        assertEquals(5 * 256, route.estimatedDistanceMeters)
        assertEquals(1000 to 1000, route.waypoints.first().gridX to route.waypoints.first().gridY)
        assertEquals(1003 to 1000, route.waypoints.last().gridX to route.waypoints.last().gridY)
        assertFalse(route.waypoints.any { it.gridX == 1001 && it.gridY == 1000 })
        assertFalse(route.waypoints.any { it.gridX == 1002 && it.gridY == 1000 })
    }

    @Test
    fun excludesRegionsAboveAccountMaturityWhenConfigured() {
        // Direct east path crosses an Adult sim (access 42); Moderate detour goes south.
        val tiles = listOf(
            block(1000, 1000, "Start", access = 13),
            block(1001, 1000, "AdultMid", access = 42),
            block(1002, 1000, "Goal", access = 13),
            block(1000, 999, "SafeSouth1", access = 21),
            block(1001, 999, "SafeSouth2", access = 21),
            block(1002, 999, "SafeSouth3", access = 13),
        ).associateBy { it.x to it.y }

        val moderateResult = WorldMapRoutePlanner.findRoute(
            startX = 1000,
            startY = 1000,
            startRegionName = "Start",
            startAccess = 13,
            goalX = 1002,
            goalY = 1000,
            blocks = tiles,
            maxMaturity = MaturityRating.MODERATE,
        )
        assertTrue(moderateResult is RoutePlanResult.Found)
        val modRoute = (moderateResult as RoutePlanResult.Found).route
        assertEquals(4, modRoute.totalCrossings)
        assertFalse(modRoute.waypoints.any { it.regionName == "AdultMid" })

        // General-only cannot cross Moderate (21) or Adult (42), so no path fits maturity.
        val generalResult = WorldMapRoutePlanner.findRoute(
            startX = 1000,
            startY = 1000,
            startRegionName = "Start",
            startAccess = 13,
            goalX = 1002,
            goalY = 1000,
            blocks = tiles,
            maxMaturity = MaturityRating.GENERAL,
        )
        assertTrue(generalResult is RoutePlanResult.Unreachable)

        // Direct Adult goal with General maturity returns EXCEEDS_MATURITY.
        val adultGoal = mapOf(
            (1000 to 1000) to block(1000, 1000, "Start", access = 13),
            (1001 to 1000) to block(1001, 1000, "AdultGoal", access = 42),
        )
        assertEquals(
            RoutePlanResult.Unreachable(RouteUnreachableReason.EXCEEDS_MATURITY),
            WorldMapRoutePlanner.findRoute(
                startX = 1000,
                startY = 1000,
                startRegionName = "Start",
                startAccess = 13,
                goalX = 1001,
                goalY = 1000,
                blocks = adultGoal,
                maxMaturity = MaturityRating.GENERAL,
            ),
        )
    }

    @Test
    fun returnsUnreachableForOfflineGoalDisconnectedIslandAndOutOfCorridor() {
        val offlineGoal = mapOf(
            (1000 to 1000) to block(1000, 1000, "Start"),
            (1001 to 1000) to block(1001, 1000, "DownSim", access = 254),
        )
        assertEquals(
            RoutePlanResult.Unreachable(RouteUnreachableReason.DESTINATION_OFFLINE),
            WorldMapRoutePlanner.findRoute(
                startX = 1000,
                startY = 1000,
                startRegionName = "Start",
                startAccess = 13,
                goalX = 1001,
                goalY = 1000,
                blocks = offlineGoal,
            ),
        )

        val islandTiles = mapOf(
            (1000 to 1000) to block(1000, 1000, "Start"),
            (1002 to 1000) to block(1002, 1000, "IslandGoal"),
        )
        assertEquals(
            RoutePlanResult.Unreachable(RouteUnreachableReason.NO_CONTIGUOUS_PATH),
            WorldMapRoutePlanner.findRoute(
                startX = 1000,
                startY = 1000,
                startRegionName = "Start",
                startAccess = 13,
                goalX = 1002,
                goalY = 1000,
                blocks = islandTiles,
            ),
        )

        val tooFar = WorldMapRoutePlanner.findRoute(
            startX = 1000,
            startY = 1000,
            startRegionName = "Start",
            startAccess = 13,
            goalX = 1000 + WorldMapRoutePlanner.MAX_CORRIDOR_SPAN_REGIONS + 5,
            goalY = 1000,
            blocks = emptyMap(),
        )
        assertEquals(
            RoutePlanResult.Unreachable(RouteUnreachableReason.TOO_FAR),
            tooFar,
        )
    }

    @Test
    fun guidanceComputesCardinalBearingAndAdvancesAndClearsOnArrival() {
        val tiles = listOf(
            block(1000, 1000, "Alpha"),
            block(1001, 1000, "Beta"),
            block(1001, 1001, "Gamma"),
        ).associateBy { it.x to it.y }

        val route = (
            WorldMapRoutePlanner.findRoute(
                startX = 1000,
                startY = 1000,
                startRegionName = "Alpha",
                startAccess = 13,
                goalX = 1001,
                goalY = 1001,
                blocks = tiles,
            ) as RoutePlanResult.Found
            ).route

        val firstGuidance = WorldMapRoutePlanner.computeGuidance(route, 1000, 1000)
        assertNotNull(firstGuidance)
        assertEquals("Beta", firstGuidance?.nextRegionName)
        assertEquals(CardinalBearing.EAST, firstGuidance?.bearing)
        assertEquals(2, firstGuidance?.remainingCrossings)
        assertEquals(512, firstGuidance?.remainingDistanceMeters)

        // Crossing into Beta trims Alpha and updates guidance to North -> Gamma.
        val afterFirstCrossing = WorldMapRoutePlanner.advanceRouteOnRegionChange(route, 1001, 1000)
        assertNotNull(afterFirstCrossing)
        val secondGuidance = WorldMapRoutePlanner.computeGuidance(afterFirstCrossing!!, 1001, 1000)
        assertEquals("Gamma", secondGuidance?.nextRegionName)
        assertEquals(CardinalBearing.NORTH, secondGuidance?.bearing)
        assertEquals(1, secondGuidance?.remainingCrossings)

        // Arriving at Gamma clears the active route.
        val afterArrival = WorldMapRoutePlanner.advanceRouteOnRegionChange(afterFirstCrossing, 1001, 1001)
        assertNull(afterArrival)
    }

    @Test
    fun explorationContinentsSummarizesMainlandAndBellisseriaCompletion() {
        val visited = mapOf(
            (1030 to 970) to 4, // Bellisseria
            (1031 to 970) to 2, // Bellisseria
            (980 to 1000) to 2, // Mainland
            (500 to 500) to 1, // Private estate outside continents
        )
        val summary = ExplorationContinents.summarize(visited)
        assertEquals(4, summary.totalUniqueRegions)
        assertEquals(9, summary.totalVisits)

        val bellisseria = summary.progressFor(ExplorationContinentId.BELLISSERIA)
        val mainland = summary.progressFor(ExplorationContinentId.MAINLAND)
        assertNotNull(bellisseria)
        assertNotNull(mainland)
        assertEquals(2, bellisseria?.visitedCount)
        assertEquals(1, mainland?.visitedCount)
        assertTrue((bellisseria?.fraction ?: 0f) > 0f)
        assertTrue((mainland?.fraction ?: 0f) > 0f)
    }
}
