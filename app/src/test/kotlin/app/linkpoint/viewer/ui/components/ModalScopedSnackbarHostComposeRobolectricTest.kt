package app.linkpoint.viewer.ui.components

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.addHudToolbarButton
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.CalendarExportOutcome
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.resetHudToolbarLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.EventInspectorSheetSection
import app.linkpoint.viewer.ui.GridSearchScreenState
import app.linkpoint.viewer.ui.HudToolbarToyboxSheet
import app.linkpoint.viewer.ui.LocalCalendarDraftExporter
import app.linkpoint.viewer.ui.VoiceLiveCaptionsMixerHostSection
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalScopedSnackbarHostComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetProvidesNonRootSnackbarHostRendersInModalAndDismissesOnClose() {
        val rootSnackbarHost = SnackbarHostState()
        var modalSnackbarHost: SnackbarHostState? = null
        var showSheet by mutableStateOf(true)
        lateinit var scope: CoroutineScope
        var undoCalled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                    if (showSheet) {
                        ThemedBottomSheet(
                            onDismissRequest = { showSheet = false },
                            title = "Sheet Modal",
                            playTransitionSound = false,
                        ) {
                            modalSnackbarHost = LocalSnackbarHostState.current
                            Text("Sheet body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull("ThemedBottomSheet must provide LocalSnackbarHostState", modalSnackbarHost)
        assertNotSame(
            "ThemedBottomSheet must provide a modal-scoped SnackbarHostState distinct from root",
            rootSnackbarHost,
            modalSnackbarHost,
        )
        composeRule.onAllNodesWithTag("modal_snackbar_host").assertCountEquals(1)

        val _ = scope.launch {
            val _ = showUndoSnackbar(
                hostState = modalSnackbarHost!!,
                message = "Sheet action undone",
                undoLabel = "Undo",
            ) {
                undoCalled = true
            }
        }
        composeRule.waitForIdle()

        assertNull("Root snackbar host must remain idle", rootSnackbarHost.currentSnackbarData)
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Sheet action undone").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Closing the sheet must cleanly dismiss the active modal snackbar.
        composeRule.runOnUiThread { showSheet = false }
        composeRule.waitForIdle()

        assertNull(
            "Active modal snackbar must be dismissed when ThemedBottomSheet closes",
            modalSnackbarHost?.currentSnackbarData,
        )
        assertFalse(undoCalled)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun themedBottomSheetDelegatedToDialogRendersSingleModalSnackbarHost() {
        val rootSnackbarHost = SnackbarHostState()
        var modalSnackbarHost: SnackbarHostState? = null
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Wide Sheet",
                        playTransitionSound = false,
                    ) {
                        modalSnackbarHost = LocalSnackbarHostState.current
                        Text("Side sheet body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull(modalSnackbarHost)
        assertNotSame(rootSnackbarHost, modalSnackbarHost)
        composeRule.onAllNodesWithTag("modal_snackbar_host").assertCountEquals(1)

        val _ = scope.launch {
            val _ = modalSnackbarHost!!.showSnackbar(message = "Wide sheet notice")
        }
        composeRule.waitForIdle()

        assertNull(rootSnackbarHost.currentSnackbarData)
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Wide sheet notice").assertIsDisplayed()
    }

    @Test
    fun themedDialogProvidesNonRootSnackbarHostAndRendersInsideDialogTree() {
        val rootSnackbarHost = SnackbarHostState()
        var dialogSnackbarHost: SnackbarHostState? = null
        var showDialog by mutableStateOf(true)
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Dialog Modal",
                            onDismissRequest = { showDialog = false },
                            playTransitionSound = false,
                        ) {
                            dialogSnackbarHost = LocalSnackbarHostState.current
                            Text("Dialog body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull("ThemedDialog must provide LocalSnackbarHostState", dialogSnackbarHost)
        assertNotSame(rootSnackbarHost, dialogSnackbarHost)
        composeRule.onAllNodesWithTag("modal_snackbar_host").assertCountEquals(1)

        val _ = scope.launch {
            val _ = dialogSnackbarHost!!.showSnackbar(message = "Dialog retry", actionLabel = "Retry")
        }
        composeRule.waitForIdle()

        assertNull(rootSnackbarHost.currentSnackbarData)
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Dialog retry").assertIsDisplayed()

        composeRule.runOnUiThread { showDialog = false }
        composeRule.waitForIdle()
        assertNull(dialogSnackbarHost?.currentSnackbarData)
    }

    @Test
    fun themedModalDialogAndAccessibleModalOverlayHostProvideModalSnackbarHosts() {
        val rootSnackbarHost = SnackbarHostState()
        var modalDialogHost: SnackbarHostState? = null
        var overlayHost: SnackbarHostState? = null
        var mode by mutableStateOf("modal_dialog")
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                    when (mode) {
                        "modal_dialog" -> ThemedModalDialog(
                            onDismissRequest = {},
                            paneTitle = "Custom Modal",
                            playTransitionSound = false,
                        ) { _ ->
                            modalDialogHost = LocalSnackbarHostState.current
                            Box(modifier = Modifier.fillMaxSize()) {
                                Text("Custom modal body")
                            }
                        }

                        "accessible_overlay" -> AccessibleModalOverlayHost(
                            paneTitle = "Accessible Overlay",
                            onDismiss = {},
                            playTransitionSound = false,
                        ) { _, _ ->
                            overlayHost = LocalSnackbarHostState.current
                            Text("Overlay body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull(modalDialogHost)
        assertNotSame(rootSnackbarHost, modalDialogHost)
        val _ = scope.launch {
            val _ = modalDialogHost!!.showSnackbar(message = "Modal dialog snackbar")
        }
        composeRule.waitForIdle()
        assertNull(rootSnackbarHost.currentSnackbarData)
        val _ = composeRule.onNodeWithText("Modal dialog snackbar").assertIsDisplayed()

        composeRule.runOnUiThread { mode = "accessible_overlay" }
        composeRule.waitForIdle()
        assertNull(modalDialogHost?.currentSnackbarData)
        assertNotNull(overlayHost)
        assertNotSame(rootSnackbarHost, overlayHost)

        val _ = scope.launch {
            val _ = overlayHost!!.showSnackbar(message = "Accessible overlay snackbar")
        }
        composeRule.waitForIdle()
        assertNull(rootSnackbarHost.currentSnackbarData)
        val _ = composeRule.onNodeWithText("Accessible overlay snackbar").assertIsDisplayed()
    }

    @Test
    fun hudToolbarToyboxSheetResetDisplaysUndoSnackbarInSheetAndRestoresLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetHudToolbarLayoutSettings()
        host.addHudToolbarButton(HudToolbarDockEdge.LEFT, HudToolbarActionIds.SHORTCUT_INVENTORY)
        val customizedLayout = host.hudToolbarLayoutSettings.value
        assertFalse("Precondition: toolbar layout should be customized", customizedLayout.isDefault)

        val rootSnackbarHost = SnackbarHostState()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                    CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                        HudToolbarToyboxSheet(
                            host = host,
                            initialEdge = HudToolbarDockEdge.LEFT,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("hud_toolbar_toybox_reset")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertTrue("Toolbar layout must reset to default", host.hudToolbarLayoutSettings.value.isDefault)
            assertNull(
                "Reset undo snackbar must not be posted to root snackbar host",
                rootSnackbarHost.currentSnackbarData,
            )
            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Tapping Undo in modal snackbar must restore prior HudToolbarLayoutSettings",
                customizedLayout,
                host.hudToolbarLayoutSettings.value,
            )
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun voiceLiveCaptionsClearDisplaysUndoSnackbarInVoiceSheetAndRestoresTranscript() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootSnackbarHost = SnackbarHostState()
        val speakerId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val initialSegment = VoiceCaptionSegment(
            id = 1L,
            speakerId = speakerId,
            speakerName = "Aria Linden",
            text = "Hello from voice captions",
            timestampMs = 1_000L,
            isFinal = true,
        )
        val stateField = VoiceLiveCaptionController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val captionStateFlow = stateField.get(host.voiceLiveCaptions) as MutableStateFlow<VoiceCaptionState>
        val originalCaptionState = captionStateFlow.value
        val populatedState = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            segments = listOf(initialSegment),
        )
        captionStateFlow.value = populatedState
        assertFalse(host.voiceLiveCaptions.state.value.segments.isEmpty())

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                    CompositionLocalProvider(LocalSnackbarHostState provides rootSnackbarHost) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Sound",
                            playTransitionSound = false,
                        ) {
                            VoiceLiveCaptionsMixerHostSection(
                                host = host,
                                captionState = populatedState,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("voice_mixer_captions_clear_button")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("voice_mixer_captions_clear_confirm")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(
                "Transcript must be cleared after tapping Clear",
                host.voiceLiveCaptions.state.value.segments.isEmpty(),
            )
            assertNull(
                "Clear transcript undo snackbar must render in voice sheet rather than root host",
                rootSnackbarHost.currentSnackbarData,
            )
            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertFalse(
                "Tapping Undo in modal snackbar must restore cleared voice caption transcript",
                host.voiceLiveCaptions.state.value.segments.isEmpty(),
            )
        } finally {
            val _ = host.voiceLiveCaptions.clearTranscript()
            captionStateFlow.value = originalCaptionState
        }
    }

    @Test
    fun eventDetailDialogFallbackShareFailedDisplaysRetrySnackbarInDialogAndRetriesExport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootSnackbarHost = SnackbarHostState()
        val exportedDrafts = mutableListOf<CalendarEventDraft>()
        var failNext = true
        val info = EventDirectoryInfo(
            eventId = 9001L,
            creator = "Aria Linden",
            name = "Modal Snackbar Concert",
            category = "Music",
            description = "Live concert event.",
            date = "12/10 08:00 PM",
            dateUtc = 1796932800L,
            durationMinutes = 60L,
            cover = 0L,
            amount = 0L,
            simName = "Caledon Oxbridge",
            globalX = 256_128.0,
            globalY = 256_064.0,
            globalZ = 25.0,
            eventFlags = 0L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                val scope = rememberCoroutineScope()
                val searchState = remember {
                    GridSearchScreenState(
                        host = app.host,
                        ctx = app,
                        scope = scope,
                        queryState = mutableStateOf(""),
                        filtersExpandedState = mutableStateOf(false),
                        includeGeneralState = mutableStateOf(true),
                        includeModerateState = mutableStateOf(true),
                        includeAdultState = mutableStateOf(false),
                        placeCategoryState = mutableIntStateOf(0),
                        eventCategoryState = mutableIntStateOf(0),
                        eventDateModeState = mutableStateOf(GridSearchEventDateMode.UPCOMING),
                        eventDayOffsetState = mutableIntStateOf(0),
                        classifiedCategoryState = mutableIntStateOf(0),
                        landTypeState = mutableStateOf(GridSearchLandType.ALL),
                        maxPriceTextState = mutableStateOf(""),
                        minAreaTextState = mutableStateOf(""),
                        sortOrderState = mutableStateOf(GridSearchSortOrder.DEFAULT),
                        regionFilterState = mutableStateOf(""),
                        regionDraftState = mutableStateOf(""),
                        initialTab = GridSearchTab.EVENTS,
                    ).apply {
                        selectedEvent = info to UUID.fromString("11111111-2222-3333-4444-555555555555")
                    }
                }
                CompositionLocalProvider(
                    LocalSnackbarHostState provides rootSnackbarHost,
                    LocalCalendarDraftExporter provides { _, draft ->
                        exportedDrafts += draft
                        if (failNext) {
                            CalendarExportOutcome.FallbackShareFailed(ActivityNotFoundException("No calendar"))
                        } else {
                            CalendarExportOutcome.LaunchedNativeCalendar
                        }
                    },
                ) {
                    searchState.EventInspectorSheetSection(
                        isConnected = true,
                        savedReminders = emptyList(),
                        activeGridScope = "agni",
                        teleportLabel = "Teleport",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_event_save_calendar").performClick()
        composeRule.waitForIdle()

        assertEquals(1, exportedDrafts.size)
        assertNull(
            "Event detail retry snackbar must render inside dialog window, not root host",
            rootSnackbarHost.currentSnackbarData,
        )
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()

        failNext = false
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Tapping Retry on the modal snackbar must call retryLastExport",
            2,
            exportedDrafts.size,
        )
        composeRule.onNodeWithTag("grid_search_event_export_error").assertDoesNotExist()
    }
}
