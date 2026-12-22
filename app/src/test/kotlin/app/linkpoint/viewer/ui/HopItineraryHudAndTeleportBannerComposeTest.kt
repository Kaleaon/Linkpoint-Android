package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TeleportAutoRetryState
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.crystal.TeleportModalSheetContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HopItineraryHudAndTeleportBannerComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudPillRendersProgressControlsWith48DpTouchTargetsAndTriggersCallbacks() {
        var nextClicks = 0
        var skipClicks = 0
        var pauseClicks = 0
        var exitClicks = 0
        var toggleCollapseClicks = 0

        val itinerary = HopItinerary(
            id = "tour-1",
            name = "Friday Hunt",
            stops = listOf(
                HopItineraryStop(id = "s1", title = "Stop One", regionName = "Alpha", status = HopStopStatus.VISITED),
                HopItineraryStop(id = "s2", title = "Stop Two", regionName = "Beta", status = HopStopStatus.PENDING),
                HopItineraryStop(id = "s3", title = "Stop Three", regionName = "Gamma", status = HopStopStatus.DEFERRED),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HopItineraryHudPill(
                    itinerary = itinerary,
                    paused = false,
                    collapsed = false,
                    onToggleCollapsed = { toggleCollapseClicks++ },
                    onNextStop = { nextClicks++ },
                    onSkipStop = { skipClicks++ },
                    onTogglePause = { pauseClicks++ },
                    onExit = { exitClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hop_itinerary_hud_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hop_hud_progress_count").assertTextContains("1/3")
        val _ = composeRule.onNodeWithTag("hop_hud_current_stop").assertTextContains("Stop Two")
        val _ = composeRule.onNodeWithTag("hop_hud_deferred_summary").assertIsDisplayed()

        // Verify >= 48.dp touch targets on interactive controls.
        val _ = composeRule.onNodeWithTag("hop_hud_collapse_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hop_hud_next_stop").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hop_hud_skip").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hop_hud_pause").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hop_hud_exit").assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("hop_hud_next_stop").performClick()
        val _ = composeRule.onNodeWithTag("hop_hud_skip").performClick()
        val _ = composeRule.onNodeWithTag("hop_hud_pause").performClick()
        val _ = composeRule.onNodeWithTag("hop_hud_exit").performClick()
        val _ = composeRule.onNodeWithTag("hop_hud_collapse_toggle").performClick()

        assertEquals(1, nextClicks)
        assertEquals(1, skipClicks)
        assertEquals(1, pauseClicks)
        assertEquals(1, exitClicks)
        assertEquals(1, toggleCollapseClicks)
    }

    @Test
    fun teleportModalSheetDisplaysFullRegionCountdownCancelAndSkipAndRetryLater() {
        var cancelAutoRetryClicked = false
        var skipAndRetryLaterClicked = false

        val failedFullState = TeleportSessionState(
            attemptId = 7L,
            destination = "Packed Venue",
            phase = TeleportPhase.FAILED,
            error = "Region is full.",
            reasonCode = TeleportMessages.CODE_REGION_FULL,
            autoRetry = TeleportAutoRetryState(
                attempt = 1,
                maxAttempts = 5,
                delaySeconds = 15,
                remainingSeconds = 12,
                nextRetryAtMs = 99_999L,
                reasonCode = TeleportMessages.CODE_REGION_FULL,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TeleportModalSheetContent(
                    teleport = failedFullState,
                    onRetry = {},
                    onRetryHome = {},
                    onCancel = {},
                    onCancelAutoRetry = { cancelAutoRetryClicked = true },
                    canSkipAndRetryLater = true,
                    onSkipAndRetryLater = { skipAndRetryLaterClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_auto_retry_countdown")
            .assertIsDisplayed()
            .assertTextContains("12s", substring = true)
            .assertTextContains("1/5", substring = true)

        val _ = composeRule.onNodeWithTag("teleport_auto_retry_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        val _ = composeRule.onNodeWithTag("teleport_skip_and_retry_later")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(cancelAutoRetryClicked)
        assertTrue(skipAndRetryLaterClicked)
    }

    @Test
    fun hopItineraryPanelRendersToursAndTriggersStartAction() {
        var startedId: String? = null
        val tour = HopItinerary(
            id = "tour-panel-1",
            name = "Weekend Shops",
            stops = listOf(
                HopItineraryStop(id = "stop-1", title = "Mainstore", regionName = "ShopSim"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    HopItineraryPanel(
                        state = HopItineraryUiState(itineraries = listOf(tour)),
                        canTeleport = true,
                        onCreateItinerary = {},
                        onRenameItinerary = { _, _ -> },
                        onMoveItinerary = { _, _ -> },
                        onDuplicateItinerary = {},
                        onDeleteItinerary = {},
                        onStartItinerary = { startedId = it },
                        onExitItinerary = {},
                        onToggleStopVisited = { _, _ -> },
                        onMoveStop = { _, _, _ -> },
                        onRemoveStop = { _, _ -> },
                        onTeleportToStop = { _, _ -> },
                        onImportTour = {},
                        onStatusMessage = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("hop_itinerary_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hop_itinerary_card_tour-panel-1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hop_itinerary_start_tour-panel-1").performClick()

        assertEquals("tour-panel-1", startedId)
    }
}
