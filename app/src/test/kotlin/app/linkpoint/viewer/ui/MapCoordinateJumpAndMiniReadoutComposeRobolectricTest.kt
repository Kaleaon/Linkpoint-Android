package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapCoordinateJumpAndMiniReadoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun floatingSearchBarClearsErrorAndShowsTopCoordinateJumpForAllTupleFormats() {
        var query by mutableStateOf("<112, 44, 51>")
        val jumpedCoords = mutableListOf<LocalCoordinates>()
        val sampleRegion = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Da Boom",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 14,
            mapImageId = Messages.NULL_UUID,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                val localCoords = SlurlParser.parseLocalCoordinates(query)
                val parsedDest = if (localCoords != null) null else SlurlParser.parse(query)
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    WorldMapFloatingSearchBar(
                        destination = query,
                        onDestinationChange = { query = it },
                        parsedDestination = parsedDest,
                        parsedLocalCoordinates = localCoords,
                        isConnected = true,
                        isSearching = false,
                        onFind = { localCoords?.let { jumpedCoords += it } },
                        onImeSearch = { localCoords?.let { jumpedCoords += it } },
                    )
                    WorldMapFloatingSearchResultsOverlay(
                        isSearching = false,
                        searchError = null,
                        searchResults = listOf(sampleRegion),
                        lastSearchQuery = null,
                        selectedTarget = null,
                        onSelectResult = {},
                        parsedLocalCoordinates = localCoords,
                        coordinateJumpRegionName = "Da Boom",
                        isSelectedRegionTarget = false,
                        onJumpToCoordinates = { jumpedCoords += it },
                    )
                }
            }
        }

        for (tupleInput in listOf("<112, 44, 51>", "112, 44, 51", "112/44/51")) {
            composeRule.runOnUiThread { query = tupleInput }
            composeRule.waitForIdle()

            // No destination error on bare coordinate tuples.
            val errorNode = composeRule.onNodeWithTag("map_destination_input").fetchSemanticsNode()
            assertNull(
                "Expected no destination error for '$tupleInput'",
                errorNode.config.getOrElseNullable(SemanticsProperties.Error) { null },
            )

            // Suggestion row appears at the top above region results.
            val suggestionNode = composeRule.onNodeWithTag("map_coord_jump_suggestion")
            val _ = suggestionNode
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertTextContains("Jump to coordinates <112, 44, 51>", substring = true)

            val suggestionBounds = suggestionNode.getUnclippedBoundsInRoot()
            val regionRowBounds = composeRule.onNodeWithTag("map_search_result_1000_1000").getUnclippedBoundsInRoot()
            assertTrue(
                "Coordinate jump row (${suggestionBounds.bottom}) must appear above Da Boom (${regionRowBounds.top})",
                suggestionBounds.bottom <= regionRowBounds.top + 2.dp,
            )
        }

        // Tapping the suggestion row invokes jump callback.
        val _ = composeRule.onNodeWithTag("map_coord_jump_suggestion").performClick()
        assertEquals(listOf(LocalCoordinates(112, 44, 51)), jumpedCoords)

        // Pressing IME Search also invokes jump callback.
        composeRule.onNodeWithTag("map_destination_input").performImeAction()
        assertEquals(
            listOf(LocalCoordinates(112, 44, 51), LocalCoordinates(112, 44, 51)),
            jumpedCoords,
        )
    }

    @Test
    fun miniMapViewDisplaysSharedReadoutUpdatesLiveAndRespectsRlvaAndTouchTargets() {
        val region = RegionInfo(
            name = "Da Boom",
            access = 13,
            handle = MapScreenAccessibility.regionHandleForGrid(1000, 1000),
        )
        val agentPos = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 26f))
        val nearby = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        val headingDeg = MutableStateFlow<Int?>(214)
        val drawDist = MutableStateFlow(128f)
        var hideLocation by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                Box(modifier = Modifier.size(width = 390.dp, height = 844.dp)) {
                    MiniMapView(
                        availW = 390.dp,
                        region = region,
                        mapServerUrl = null,
                        localTerrainTile = null,
                        agentPositionFlow = agentPos,
                        nearbyFlow = nearby,
                        headingDegreesFlow = headingDeg,
                        drawDistanceMetersFlow = drawDist,
                        hideLocation = hideLocation,
                        snack = remember { SnackbarHostState() },
                        onRecenter = {},
                        onTeleportHome = {},
                        onBookmark = {},
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp),
                    )
                }
            }
        }

        val readoutBounds = composeRule.onNodeWithTag("map_mini_readout")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val canvasBounds = composeRule.onNodeWithTag("map_mini_canvas")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        // Shared MapMiniReadout is stacked above the radar canvas without overlapping.
        assertTrue(
            "MapMiniReadout (${readoutBounds.bottom}) must be above radar canvas (${canvasBounds.top})",
            readoutBounds.bottom <= canvasBounds.top + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("map_mini_region").assertTextContains("Da Boom", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_position").assertTextContains("128, 128, 26", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_heading").assertTextContains("214°", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_draw").assertTextContains("128 m", substring = true)

        // All 3 action buttons meet 48dp minimum touch targets and sit below the radar canvas.
        for (tag in listOf("map_mini_recenter_button", "map_mini_home_button", "map_mini_bookmark_button")) {
            val btnBounds = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "$tag (${btnBounds.top}) must not overlap radar canvas (${canvasBounds.bottom})",
                btnBounds.top >= canvasBounds.bottom - 1.dp,
            )
        }

        // Turning avatar in place and changing draw distance updates HEADING and DRAW live.
        headingDeg.value = 90
        drawDist.value = 256f
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_heading").assertTextContains("90°", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_draw").assertTextContains("256 m", substring = true)

        // Enabling RLVa location restriction redacts REGION and POSITION while keeping HEADING and DRAW visible.
        composeRule.runOnUiThread { hideLocation = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("map_mini_region").assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_position").assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_heading").assertTextContains("90°", substring = true)
        val _ = composeRule.onNodeWithTag("map_mini_draw").assertTextContains("256 m", substring = true)
    }

    @Test
    fun coordinateJumpSuggestionRowRendersCurrentAndSelectedRegionLabelsAndAppliesJump() {
        var isSelectedRegion by mutableStateOf(false)
        var applied: LocalCoordinates? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    MapCoordinateJumpSuggestionRow(
                        coordinates = LocalCoordinates(112, 44, 51),
                        regionName = "Da Boom",
                        isSelectedRegion = isSelectedRegion,
                        showDivider = true,
                        onClick = { applied = LocalCoordinates(112, 44, 51) },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("map_coord_jump_suggestion")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Jump to coordinates <112, 44, 51>", substring = true)
            .assertTextContains("Current region · Da Boom", substring = true)

        composeRule.runOnUiThread { isSelectedRegion = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_coord_jump_suggestion")
            .assertTextContains("Selected region · Da Boom", substring = true)
            .performClick()

        assertEquals(LocalCoordinates(112, 44, 51), applied)
    }
}
