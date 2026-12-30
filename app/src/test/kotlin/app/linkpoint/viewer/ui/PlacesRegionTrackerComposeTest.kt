package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.RegionTrackerUiState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.RegionTrackerReducer
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlacesRegionTrackerComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun trackerTabRendersOnlineAndOfflineCardsWithSortingAndActions() {
        val initialItems = listOf(
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Caledon Oxbridge", customLabel = "Friday Jazz Club"),
                live = TrackedRegionLiveState(
                    status = RegionTrackerStatus.ONLINE,
                    rating = RegionRatingKind.GENERAL,
                    agents = 38,
                    updatedAtMs = 1_000L,
                ),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Bellisseria Fairgrounds", customLabel = "Weekend Shopping"),
                live = TrackedRegionLiveState(
                    status = RegionTrackerStatus.ONLINE,
                    rating = RegionRatingKind.MODERATE,
                    agents = 24,
                    updatedAtMs = 1_000L,
                ),
            ),
            TrackedRegionItem(
                entry = TrackedRegionEntry(regionName = "Ahern", customLabel = "Building Sandbox"),
                live = TrackedRegionLiveState(
                    status = RegionTrackerStatus.OFFLINE,
                    rating = RegionRatingKind.OFFLINE,
                    agents = 0,
                    updatedAtMs = 1_000L,
                ),
            ),
        )

        var teleportedRegion: String? = null
        var mappedRegion: String? = null
        var selectedSortMode = RegionTrackerSortMode.AGENTS
        var addedPair: Pair<String, String>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var sortMode by remember { mutableStateOf(RegionTrackerSortMode.AGENTS) }
                val uiState = remember(sortMode) {
                    RegionTrackerUiState(
                        items = RegionTrackerReducer.sortItems(initialItems, sortMode),
                        sortMode = sortMode,
                        isRefreshing = false,
                        lastRefreshedAtMs = 1_000L,
                    )
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    PlacesRegionTrackerTabContent(
                        state = uiState,
                        isConnected = true,
                        canTeleport = true,
                        onVisibilityChanged = { _, _ -> },
                        onRefreshNow = {},
                        onSelectSortMode = { next ->
                            sortMode = next
                            selectedSortMode = next
                        },
                        onAddRegion = { region, label ->
                            addedPair = region to label
                            TrackRegionResult.ADDED
                        },
                        onEditLabel = { _, _ -> },
                        onRemoveRegion = {},
                        onTeleportRegion = { teleportedRegion = it.entry.regionName },
                        onOpenOnMap = { mappedRegion = it.entry.regionName },
                        onStatusMessage = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("region_tracker_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_tracker_sort_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_tracker_refresh_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_tracker_add_button").assertHeightIsAtLeast(48.dp)

        // Online region card shows custom label, region name, Online status, agent count, and enabled Teleport.
        val _ = composeRule.onNodeWithText("Friday Jazz Club").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Caledon Oxbridge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("38 agents").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_tracker_teleport_caledon_oxbridge").assertIsEnabled()

        // Offline region card shows red accent, Offline status, and disabled Teleport button.
        val _ = composeRule.onNodeWithTag("region_tracker_offline_accent_ahern").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Offline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_tracker_teleport_ahern").assertIsNotEnabled()

        // One-tap Teleport and Show on Map actions fire callbacks.
        val _ = composeRule.onNodeWithTag("region_tracker_teleport_caledon_oxbridge").performClick()
        assertEquals("Caledon Oxbridge", teleportedRegion)

        val _ = composeRule.onNodeWithTag("region_tracker_map_bellisseria_fairgrounds").performClick()
        assertEquals("Bellisseria Fairgrounds", mappedRegion)

        // Sort menu updates sort mode.
        val _ = composeRule.onNodeWithTag("region_tracker_sort_button").performClick()
        val _ = composeRule.onNodeWithTag("region_tracker_sort_option_label").performClick()
        assertEquals(RegionTrackerSortMode.LABEL, selectedSortMode)

        // Add Region dialog accepts region name + optional custom label.
        val _ = composeRule.onNodeWithTag("region_tracker_add_button").performClick()
        composeRule.onNodeWithTag("region_tracker_add_region_input").performTextInput("London City")
        composeRule.onNodeWithTag("region_tracker_add_label_input").performTextInput("Art Gallery")
        val _ = composeRule.onNodeWithTag("region_tracker_add_confirm").performClick()
        assertEquals("London City" to "Art Gallery", addedPair)
    }

    @Test
    fun worldMapSelectionPinsRegionWithOptionalCustomLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.regionTrackerController.bindAccount("agni_${"1111111111111111".repeat(4)}")
        host.regionTrackerController.removeRegion("Morris")

        val selected = MapTapResult.OnlineRegion(
            gridX = 999,
            gridY = 999,
            localX = 128f,
            localY = 128f,
            regionName = "Morris",
            access = 13,
            regionHandle = 0L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val uiState = remember {
                    MapUiState(
                        initialViewport = WorldMapViewport(
                            centerGridX = 999f,
                            centerGridY = 999f,
                        ),
                        initialOverlayLayers = WorldMapOverlayLayers(),
                    )
                }
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Column(modifier = Modifier.fillMaxSize()) {
                    MapInspectorSearchAndSelectionSection(
                        host = host,
                        context = app,
                        uiState = uiState,
                        isConnected = true,
                        disconnectedMsg = "Disconnected",
                        scope = scope,
                        snack = snack,
                        selectSearchResult = { _, _ -> },
                        onDestinationChange = {},
                        sel = selected,
                        selIsSameRegion = false,
                        defaultSelectedZ = 25f,
                        resolvedX = 128f,
                        resolvedY = 128f,
                        resolvedZ = 25f,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("map_selected_track_region_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("region_tracker_label_input").performTextInput("Sandbox Hub")
        val _ = composeRule.onNodeWithTag("region_tracker_label_confirm").performClick()

        assertTrue(host.regionTrackerController.isRegionTracked("Morris"))
        val saved = host.regionTrackerController.state.value.entryForRegion("Morris")
        assertEquals("Sandbox Hub", saved?.customLabel)
        assertEquals(999, saved?.lastGridX)
        assertEquals(999, saved?.lastGridY)
    }
}
