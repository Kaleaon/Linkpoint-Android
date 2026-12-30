package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MultiGridHealthAndPassportUiTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hypergridPassportEligibilityHidesSecondLifeAndOfflineWorlds() {
        val openSimGrid = Grid(
            key = "custom_osgrid",
            label = "OSGrid",
            loginUrl = "https://login.osgrid.org/",
        )
        val offlineWorld = Grid(
            key = "offline_world",
            label = "Offline World",
            loginUrl = "",
            kind = DestinationKind.LINKPOINT_WORLD,
        )

        assertFalse(isHypergridPassportEligible(Grid.AGNI, GridPlatform.SECOND_LIFE))
        assertFalse(isHypergridPassportEligible(Grid.AGNI, GridPlatform.UNKNOWN))
        assertFalse(isHypergridPassportEligible(Grid.ADITI, GridPlatform.OPENSIM))
        assertFalse(isHypergridPassportEligible(openSimGrid, GridPlatform.SECOND_LIFE))
        assertFalse(isHypergridPassportEligible(offlineWorld, GridPlatform.OPENSIM))
        assertTrue(isHypergridPassportEligible(openSimGrid, GridPlatform.OPENSIM))
        assertTrue(isHypergridPassportEligible(openSimGrid, GridPlatform.UNKNOWN))
    }

    @Test
    fun multiGridHealthPanelRendersStatusesLatencyAndTriggersRefreshAll() {
        val openSimGrid = Grid(
            key = "osgrid",
            label = "OSGrid",
            loginUrl = "https://login.osgrid.org/",
        )
        val healthByKey = mapOf(
            Grid.AGNI.key to GridHealthProbeResult(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                status = GridHealthStatus.ONLINE,
                latencyMs = 48L,
                info = GridLiveInfo(gridName = Grid.AGNI.label, latencyMs = 48L),
                probedAtMs = 1_000L,
            ),
            openSimGrid.key to GridHealthProbeResult(
                gridKey = openSimGrid.key,
                gridLabel = openSimGrid.label,
                status = GridHealthStatus.UNREACHABLE,
                latencyMs = null,
                info = GridLiveInfo(gridName = openSimGrid.label, error = "Grid info timed out after 6000 ms"),
                probedAtMs = 1_000L,
            ),
        )
        var refreshCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MultiGridHealthPanel(
                    grids = listOf(Grid.AGNI, openSimGrid),
                    healthByKey = healthByKey,
                    refreshing = false,
                    onRefreshAll = { refreshCount += 1 },
                )
            }
        }

        composeRule.onNodeWithTag("help_multi_grid_health_row_${Grid.AGNI.key}").assertIsDisplayed()
        composeRule.onNodeWithTag("help_multi_grid_health_latency_${Grid.AGNI.key}").assertIsDisplayed()
        composeRule.onNodeWithText("48 ms").assertIsDisplayed()
        composeRule.onNodeWithTag("help_multi_grid_health_row_${openSimGrid.key}").assertIsDisplayed()
        composeRule.onNodeWithTag("help_multi_grid_health_refresh_all").performClick()
        assertEquals(1, refreshCount)
    }

    @Test
    fun loginGridSelectorFieldRendersHealthDotsLatencyAndRefreshAction() {
        val openSimGrid = Grid(
            key = "osgrid",
            label = "OSGrid",
            loginUrl = "https://login.osgrid.org/",
        )
        val healthByKey = mapOf(
            Grid.AGNI.key to GridHealthProbeResult(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                status = GridHealthStatus.ONLINE,
                latencyMs = 35L,
                info = GridLiveInfo(gridName = Grid.AGNI.label, latencyMs = 35L),
                probedAtMs = 1_000L,
            ),
            openSimGrid.key to GridHealthProbeResult(
                gridKey = openSimGrid.key,
                gridLabel = openSimGrid.label,
                status = GridHealthStatus.DEGRADED,
                latencyMs = 180L,
                info = GridLiveInfo(gridName = openSimGrid.label, statusIndicator = "minor", latencyMs = 180L),
                probedAtMs = 1_000L,
            ),
        )
        var refreshCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    LoginGridSelectorField(
                        grid = Grid.AGNI,
                        presetGrids = listOf(Grid.AGNI),
                        customGrids = listOf(openSimGrid),
                        working = false,
                        gridHealthByKey = healthByKey,
                        gridHealthRefreshing = false,
                        onSelectGrid = {},
                        onEditCustomGrid = {},
                        onDeleteCustomGrid = {},
                        onRequestAddCustomGrid = {},
                        onRefreshGridHealth = { refreshCount += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("login_grid_health_dot_${Grid.AGNI.key}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("login_grid_health_latency_${Grid.AGNI.key}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("login_grid_health_dot_${openSimGrid.key}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("login_grid_health_refresh").performClick()
        assertEquals(1, refreshCount)
    }

    @Test
    fun hypergridPassportPanelSupportsHopBackCopyPinRemoveAndResetConfirm() {
        val entry = HypergridPassportEntry(
            id = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center"),
            gridHost = "grid.kitely.com:8002",
            regionName = "Kitely Welcome Center",
            x = 128,
            y = 128,
            z = 25,
            visitCount = 3,
            firstVisitedAtMs = 1_000L,
            lastVisitedAtMs = 2_000L,
            pinned = false,
        )
        var hoppedEntry: HypergridPassportEntry? = null
        var copiedEntry: HypergridPassportEntry? = null
        var pinnedId: String? = null
        var removedId: String? = null
        var cleared = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HypergridPassportPanel(
                    entries = listOf(entry),
                    onHopBack = { hoppedEntry = it },
                    onCopyHopUri = { copiedEntry = it },
                    onTogglePin = { pinnedId = it },
                    onRemoveEntry = { removedId = it },
                    onClearAll = { cleared = true },
                )
            }
        }

        composeRule.onNodeWithTag("help_hypergrid_passport_entry_${entry.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("help_hypergrid_passport_hop_${entry.id}").performClick()
        assertEquals(entry, hoppedEntry)

        composeRule.onNodeWithTag("help_hypergrid_passport_copy_${entry.id}").performClick()
        assertEquals(entry, copiedEntry)

        composeRule.onNodeWithTag("help_hypergrid_passport_pin_${entry.id}").performClick()
        assertEquals(entry.id, pinnedId)

        composeRule.onNodeWithTag("help_hypergrid_passport_remove_${entry.id}").performClick()
        assertEquals(entry.id, removedId)

        composeRule.onNodeWithTag("help_hypergrid_passport_reset_btn").performClick()
        composeRule.onNodeWithTag("help_hypergrid_passport_reset_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("help_hypergrid_passport_reset_confirm_btn").performClick()
        assertTrue(cleared)
    }
}
