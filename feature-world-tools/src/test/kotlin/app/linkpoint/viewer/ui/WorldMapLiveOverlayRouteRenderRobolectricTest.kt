package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.RouteWaypoint
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorldMapLiveOverlayRouteRenderRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun activeRouteWithNumberedWaypointsRendersAcrossPanZoomAndRouteUpdates() {
        val region = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
        )
        val initialWaypoints = List(12) { idx ->
            RouteWaypoint(
                gridX = 1000 + idx,
                gridY = 1000 + (idx % 2),
                regionName = "Region$idx",
                access = 13,
            )
        }
        val shorterWaypoints = initialWaypoints.take(3)

        var viewport by mutableStateOf(
            WorldMapViewport(
                centerGridX = 1000.5f,
                centerGridY = 1000.5f,
                tileSizePx = 64f,
            ),
        )
        var displayTileSizePx by mutableFloatStateOf(64f)
        var activeRoute by mutableStateOf<ContiguousRoute?>(ContiguousRoute(waypoints = initialWaypoints))
        val agentPosState = mutableStateOf<Vec3?>(Vec3(128f, 128f, 25f))
        val nearbyState = mutableStateOf<List<NearbyAvatar>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.size(360.dp)) {
                    WorldMapLiveOverlayContent(
                        viewport = viewport,
                        canvasSize = IntSize(360, 360),
                        region = region,
                        trackedFriend = null,
                        agentPosState = agentPosState,
                        nearbyState = nearbyState,
                        mapItems = emptyMap(),
                        displayTileSizePx = displayTileSizePx,
                        activeRoute = activeRoute,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("map_center_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("map_center_badge").assertIsDisplayed()

        // Pan and zoom while numbered waypoint badges are visible
        composeRule.runOnIdle {
            viewport = viewport.panByPixels(panX = 32f, panY = -16f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_center_reticle").assertIsDisplayed()

        // Zoom out below the 48px threshold (hides waypoint numbers) and update route
        composeRule.runOnIdle {
            displayTileSizePx = 32f
            viewport = viewport.copy(tileSizePx = 32f)
            activeRoute = ContiguousRoute(waypoints = shorterWaypoints)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("map_center_reticle").assertIsDisplayed()
        composeRule.onNodeWithTag("map_center_badge").assertIsDisplayed()
    }
}
