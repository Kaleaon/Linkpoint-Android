package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TeleportAutoRetryState
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.HopItineraryController
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.crystal.TeleportModalSheetContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HopItineraryHudAndTeleportBannerComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun tourDeletionOpensConfirmDialogCancelPreservesTourAndConfirmDeletesWithUndo() {
        val store = HopItineraryStore(tempFolder.newFolder("hop_ui_tour_undo"))
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
        )
        controller.bindAccount("secondlife:alice.resident")
        val tour = controller.createItinerary("Friday Hunt")
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-1", title = "Gallery A", regionName = "Alpha"),
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-2", title = "Gallery B", regionName = "Beta"),
        )
        controller.toggleStopVisited(tour.id, "stop-1")
        controller.startItinerary(tour.id)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val uiState by controller.state.collectAsStateWithLifecycle()
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val context = LocalContext.current
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            HopItineraryPanel(
                                state = uiState,
                                canTeleport = true,
                                onCreateItinerary = { val _ = controller.createItinerary(it) },
                                onRenameItinerary = controller::renameItinerary,
                                onMoveItinerary = controller::moveItinerary,
                                onDuplicateItinerary = { val _ = controller.duplicateItinerary(it) },
                                onDeleteItinerary = { itineraryId ->
                                    deleteHopItineraryWithUndo(
                                        controller = controller,
                                        scope = scope,
                                        context = context,
                                        snack = snackbarHostState,
                                        itineraryId = itineraryId,
                                    )
                                },
                                onStartItinerary = controller::startItinerary,
                                onExitItinerary = controller::exitActiveItinerary,
                                onToggleStopVisited = controller::toggleStopVisited,
                                onMoveStop = controller::moveStop,
                                onRemoveStop = { itineraryId, stopId ->
                                    removeHopStopWithUndo(
                                        controller = controller,
                                        scope = scope,
                                        context = context,
                                        snack = snackbarHostState,
                                        itineraryId = itineraryId,
                                        stopId = stopId,
                                    )
                                },
                                onTeleportToStop = { _, _ -> },
                                onImportTour = { val _ = controller.importTour(it) },
                                onStatusMessage = { _, _ -> },
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        // Open tour overflow menu and tap Delete -> ConfirmDestructiveDialog opens with tour name, stop count, and active warning.
        val _ = composeRule.onNodeWithTag("hop_itinerary_more_${tour.id}").performClick()
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_action_${tour.id}").performClick()

        val _ = composeRule.onNodeWithText("Delete “Friday Hunt” and its 2 stops?", substring = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("currently active", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Cancel preserves the tour and its active status.
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_dismiss").performClick()
        assertEquals(1, controller.state.value.itineraries.size)
        assertEquals(tour.id, controller.state.value.activeItineraryId)
        val _ = composeRule.onNodeWithTag("hop_itinerary_card_${tour.id}").assertIsDisplayed()

        // Confirm deletes the tour and shows the Undo snackbar.
        val _ = composeRule.onNodeWithTag("hop_itinerary_more_${tour.id}").performClick()
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_action_${tour.id}").performClick()
        val _ = composeRule.onNodeWithTag("hop_itinerary_delete_confirm").performClick()

        assertTrue(controller.state.value.itineraries.isEmpty())
        assertNull(controller.state.value.activeItineraryId)
        val _ = composeRule.onNodeWithTag("hop_itinerary_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Tapping Undo restores the tour, its active flag, and its visited stop.
        assertEquals(1, controller.state.value.itineraries.size)
        assertEquals(tour.id, controller.state.value.activeItineraryId)
        assertEquals(HopStopStatus.VISITED, controller.state.value.itineraries.single().stops.first().status)
        val _ = composeRule.onNodeWithTag("hop_itinerary_card_${tour.id}").assertIsDisplayed()
    }

    @Test
    fun stopRemovalShowsUndoSnackbarAndRestoresStop() {
        val store = HopItineraryStore(tempFolder.newFolder("hop_ui_stop_undo"))
        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife" },
            launchTeleport = {},
            cancelActiveTeleport = {},
        )
        controller.bindAccount("secondlife:alice.resident")
        val tour = controller.createItinerary("Weekend Shops")
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-1", title = "Mainstore", regionName = "ShopSim"),
        )
        val _ = controller.addStop(
            tour.id,
            HopItineraryStop(id = "stop-2", title = "Cafe", regionName = "CafeSim"),
        )
        controller.toggleStopVisited(tour.id, "stop-1")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val uiState by controller.state.collectAsStateWithLifecycle()
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val context = LocalContext.current
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            HopItineraryPanel(
                                state = uiState,
                                canTeleport = true,
                                onCreateItinerary = { val _ = controller.createItinerary(it) },
                                onRenameItinerary = controller::renameItinerary,
                                onMoveItinerary = controller::moveItinerary,
                                onDuplicateItinerary = { val _ = controller.duplicateItinerary(it) },
                                onDeleteItinerary = { itineraryId ->
                                    deleteHopItineraryWithUndo(
                                        controller = controller,
                                        scope = scope,
                                        context = context,
                                        snack = snackbarHostState,
                                        itineraryId = itineraryId,
                                    )
                                },
                                onStartItinerary = controller::startItinerary,
                                onExitItinerary = controller::exitActiveItinerary,
                                onToggleStopVisited = controller::toggleStopVisited,
                                onMoveStop = controller::moveStop,
                                onRemoveStop = { itineraryId, stopId ->
                                    removeHopStopWithUndo(
                                        controller = controller,
                                        scope = scope,
                                        context = context,
                                        snack = snackbarHostState,
                                        itineraryId = itineraryId,
                                        stopId = stopId,
                                    )
                                },
                                onTeleportToStop = { _, _ -> },
                                onImportTour = { val _ = controller.importTour(it) },
                                onStatusMessage = { _, _ -> },
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        // Remove stop-1 -> removed immediately and Undo snackbar is displayed.
        val _ = composeRule.onNodeWithTag("hop_stop_more_stop-1").performClick()
        val _ = composeRule.onNodeWithTag("hop_stop_remove_action_stop-1").performClick()

        assertEquals(listOf("stop-2"), controller.state.value.itineraries.single().stops.map { it.id })
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .performClick()

        // Tapping Undo restores stop-1 at index 0 with its visited status preserved.
        val restoredStops = controller.state.value.itineraries.single().stops
        assertEquals(listOf("stop-1", "stop-2"), restoredStops.map { it.id })
        assertEquals(HopStopStatus.VISITED, restoredStops.first().status)
        val _ = composeRule.onNodeWithTag("hop_stop_row_stop-1").assertIsDisplayed()
    }

    @Test
    fun hopItineraryHudPillScalesTextStylesAndCollapseIconAt075x100xAnd140x() {
        var currentScale by mutableFloatStateOf(0.75f)
        val itinerary = HopItinerary(
            id = "tour-scale",
            name = "Scale Tour",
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
                    paused = true,
                    collapsed = false,
                    onToggleCollapsed = {},
                    onNextStop = {},
                    onSkipStop = {},
                    onTogglePause = {},
                    onExit = {},
                    scale = currentScale,
                    reducedMotionOverride = true,
                )
            }
        }

        fun readFontSize(tag: String): Float {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            val _ = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            return results.first().layoutInput.style.fontSize.value
        }

        val textTags = listOf(
            "hop_hud_progress_count",
            "hop_hud_paused_badge",
            "hop_hud_current_stop",
            "hop_hud_deferred_summary",
            "hop_hud_next_stop",
            "hop_hud_skip",
            "hop_hud_pause",
            "hop_hud_exit",
        )

        composeRule.waitForIdle()
        val sizes075 = textTags.associateWith { readFontSize(it) }
        val icon075 = composeRule.onNodeWithTag("hop_hud_collapse_icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val toggle075 = composeRule.onNodeWithTag("hop_hud_collapse_toggle").getUnclippedBoundsInRoot()
        assertTrue("0.75x collapse toggle must preserve 48dp floor", toggle075.height >= 48.dp)

        currentScale = 1.0f
        composeRule.waitForIdle()
        val sizes100 = textTags.associateWith { readFontSize(it) }
        val icon100 = composeRule.onNodeWithTag("hop_hud_collapse_icon", useUnmergedTree = true).getUnclippedBoundsInRoot()

        currentScale = 1.40f
        composeRule.waitForIdle()
        val sizes140 = textTags.associateWith { readFontSize(it) }
        val icon140 = composeRule.onNodeWithTag("hop_hud_collapse_icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val toggle140 = composeRule.onNodeWithTag("hop_hud_collapse_toggle").getUnclippedBoundsInRoot()

        assertTrue("1.40x collapse toggle (${toggle140.height}) must scale above 66dp", toggle140.height >= 66.dp)
        assertTrue("Collapse icon width must scale from 0.75x (${icon075.width}) to 1.0x (${icon100.width})", icon075.width < icon100.width)
        assertTrue("Collapse icon width must scale from 1.0x (${icon100.width}) to 1.40x (${icon140.width})", icon100.width < icon140.width)
        for (tag in textTags) {
            assertTrue(
                "$tag fontSize must scale from 0.75x (${sizes075[tag]}) to 1.0x (${sizes100[tag]})",
                sizes075.getValue(tag) < sizes100.getValue(tag),
            )
            assertTrue(
                "$tag fontSize must scale from 1.0x (${sizes100[tag]}) to 1.40x (${sizes140[tag]})",
                sizes100.getValue(tag) < sizes140.getValue(tag),
            )
        }
    }

    @Test
    fun hudPillRendersHuntClueCountdownHuntPrimAndClaimPrizeToggle() {
        val nowMs = 1_750_000_000_000L
        var huntPrimStopId: String? = null
        var claimedStopId: String? = null

        val huntStop = HopItineraryStop(
            id = "hunt-stop-1",
            title = "Velvet Fox Booth",
            regionName = "Moonlit Market",
            x = 128,
            y = 64,
            z = 25,
            clueText = "Hidden behind the glowing lantern",
            primSearchKeyword = "Pumpkin #12",
            maxPriceLinden = 1,
            prizeClaimed = false,
            eventEndsAtMs = nowMs + 3L * 60L * 60L * 1000L,
        )
        val itinerary = HopItinerary(
            id = "hunt-tour-1",
            name = "Autumn Grid Hunt",
            eventEndsAtMs = nowMs + 5L * 60L * 60L * 1000L,
            stops = listOf(huntStop),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HopItineraryHudPill(
                    itinerary = itinerary,
                    paused = false,
                    collapsed = false,
                    onToggleCollapsed = {},
                    onNextStop = {},
                    onSkipStop = {},
                    onTogglePause = {},
                    onExit = {},
                    displayStopOverride = huntStop,
                    nowMs = nowMs,
                    onHuntPrim = { huntPrimStopId = it.id },
                    onTogglePrizeClaimed = { claimedStopId = it.id },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("hop_hud_event_countdown")
            .assertIsDisplayed()
            .assertTextContains("3h", substring = true)
        val _ = composeRule.onNodeWithTag("hop_hud_clue_box")
            .assertIsDisplayed()
            .assertTextContains("Hidden behind the glowing lantern", substring = true)
        val _ = composeRule.onNodeWithTag("hop_hud_hunt_prim")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("hop_hud_claim_prize")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals("hunt-stop-1", huntPrimStopId)
        assertEquals("hunt-stop-1", claimedStopId)
    }
}
