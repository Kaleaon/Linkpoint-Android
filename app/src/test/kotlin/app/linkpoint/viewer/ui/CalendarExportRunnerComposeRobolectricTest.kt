package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.CalendarExportOutcome
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class CalendarExportRunnerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CALENDAR, "events")
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
        app.host.landWatchdog.leases.value.forEach { app.host.landWatchdog.deleteLease(it.id) }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test
    fun calendarNewEventSheetStaysOpenWithInputOnFailureAndClosesOnRetrySuccess() {
        val snackbarHostState = SnackbarHostState()
        val exportedDrafts = mutableListOf<CalendarEventDraft>()
        var failNext = true
        val expectedError = app.getString(R.string.event_error_share_failed)
        val expectedRetry = app.getString(UiComponentsR.string.action_retry)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalCalendarDraftExporter provides { _, draft ->
                        exportedDrafts += draft
                        if (failNext) {
                            CalendarExportOutcome.FallbackShareFailed(ActivityNotFoundException("No share handler"))
                        } else {
                            CalendarExportOutcome.SharedFallbackIcs
                        }
                    },
                ) {
                    CalendarScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("calendar_new_event_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()

        composeRule.onNodeWithTag("calendar_title_input").performTextInput("Sunset Jazz")
        composeRule.onNodeWithTag("calendar_where_input").performTextInput("Harbor Bay")
        composeRule.onNodeWithTag("calendar_details_input").performTextInput("Live quartet")

        val saveBtn = composeRule.onNodeWithTag("calendar_save_native_button")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performClick()
        composeRule.waitForIdle()

        // Sheet remains open with user input intact and shows inline assertive alert + snackbar Retry.
        assertEquals(1, exportedDrafts.size)
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_title_input").assertTextContains("Sunset Jazz")
        val _ = composeRule.onNodeWithTag("calendar_where_input").assertTextContains("Harbor Bay")
        val _ = composeRule.onNodeWithTag("calendar_details_input").assertTextContains("Live quartet")
        val errorBanner = composeRule.onNodeWithTag("calendar_export_error")
        val _ = errorBanner.performScrollTo()
        val _ = errorBanner.assertIsDisplayed()
        val _ = errorBanner.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertEquals(expectedError, snackbarHostState.currentSnackbarData?.visuals?.message)
        assertEquals(expectedRetry, snackbarHostState.currentSnackbarData?.visuals?.actionLabel)

        // Editing a form field clears the previous export error.
        composeRule.onNodeWithTag("calendar_details_input").performTextInput("!")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_export_error").assertDoesNotExist()
        assertNull(snackbarHostState.currentSnackbarData)

        // Fail again, then succeed via inline Retry -> sheet dismisses.
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(2, exportedDrafts.size)
        val _ = composeRule.onNodeWithTag("calendar_export_retry").assertIsDisplayed()

        failNext = false
        val _ = composeRule.onNodeWithTag("calendar_export_retry").performClick()
        composeRule.waitForIdle()

        assertEquals(3, exportedDrafts.size)
        assertEquals(exportedDrafts[1], exportedDrafts[2])
        composeRule.onNodeWithTag("calendar_new_event_sheet").assertDoesNotExist()
    }

    @Test
    fun calendarReminderSaveShowsInlineErrorAndSnackbarRetryOnFailure() {
        val nowMs = System.currentTimeMillis()
        val reminder = ScheduledEventReminder(
            id = "rem_export_1",
            title = "Gallery Opening",
            regionName = "Art Island",
            localX = 128,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Art%20Island/128/64/25",
            startTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2L * 60L * 60_000L + 45L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, reminder)

        val snackbarHostState = SnackbarHostState()
        val exportedDrafts = mutableListOf<CalendarEventDraft>()
        var failNext = true
        val expectedError = app.getString(R.string.event_error_share_failed)
        val expectedRetry = app.getString(UiComponentsR.string.action_retry)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalCalendarDraftExporter provides { _, draft ->
                        exportedDrafts += draft
                        if (failNext) {
                            CalendarExportOutcome.FallbackShareFailed(ActivityNotFoundException("No calendar"))
                        } else {
                            CalendarExportOutcome.LaunchedNativeCalendar
                        }
                    },
                ) {
                    CalendarScreen(host = app.host)
                }
            }
        }

        val saveBtn = composeRule.onNodeWithTag("calendar_reminder_calendar_rem_export_1")
        val _ = saveBtn.performScrollTo()
        val _ = saveBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(1, exportedDrafts.size)
        val errorBanner = composeRule.onNodeWithTag("calendar_reminder_export_error")
        val _ = errorBanner.performScrollTo()
        val _ = errorBanner.assertIsDisplayed()
        val _ = errorBanner.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertEquals(expectedError, snackbarHostState.currentSnackbarData?.visuals?.message)
        assertEquals(expectedRetry, snackbarHostState.currentSnackbarData?.visuals?.actionLabel)

        failNext = false
        snackbarHostState.currentSnackbarData?.performAction()
        composeRule.waitForIdle()

        assertEquals(2, exportedDrafts.size)
        assertEquals(exportedDrafts[0], exportedDrafts[1])
        composeRule.onNodeWithTag("calendar_reminder_export_error").assertDoesNotExist()
    }

    @Test
    fun landWatchdogPanelShowsErrorWithRetryAndGuardsConcurrentTaps() {
        val nowMs = System.currentTimeMillis()
        val lease = RentLeaseRecord(
            id = "lease_export_1",
            rentBoxName = "Harbor Rent Box",
            parcelName = "Harbor Parcel",
            regionName = "Harbor Bay",
            slurl = "secondlife://Harbor%20Bay/64/64/25",
            expiryTimeUtcMs = nowMs + 48L * 60L * 60_000L,
            cycleDurationDays = 7,
        )
        val _ = app.host.landWatchdog.saveManualLease(lease)

        val snackbarHostState = SnackbarHostState()
        val gate = CompletableDeferred<CalendarExportOutcome>()
        var exportCount = 0
        val expectedError = app.getString(R.string.event_error_share_failed)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalCalendarDraftExporter provides { _, _ ->
                        exportCount += 1
                        if (exportCount == 1) {
                            gate.await()
                        } else {
                            CalendarExportOutcome.SharedFallbackIcs
                        }
                    },
                ) {
                    LandWatchdogPanel(host = app.host, clock = { nowMs })
                }
            }
        }

        val calChip = composeRule.onNodeWithTag("rent_lease_calendar_lease_export_1")
        val _ = calChip.performClick()
        composeRule.waitForIdle()

        // While suspended, button is disabled and concurrent taps do not trigger overlapping exports.
        assertEquals(1, exportCount)
        val _ = calChip.assertIsNotEnabled()
        val _ = calChip.performClick()
        composeRule.waitForIdle()
        assertEquals(1, exportCount)

        // Complete with failure -> inline assertive alert and snackbar Retry appear.
        val _ = gate.complete(CalendarExportOutcome.FallbackShareFailed(ActivityNotFoundException("No share handler")))
        composeRule.waitForIdle()

        val errorBanner = composeRule.onNodeWithTag("land_watchdog_export_error")
        val _ = errorBanner.assertIsDisplayed()
        val _ = errorBanner.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertEquals(expectedError, snackbarHostState.currentSnackbarData?.visuals?.message)

        // Retry succeeds and clears the inline error.
        val _ = composeRule.onNodeWithTag("land_watchdog_export_retry").performClick()
        composeRule.waitForIdle()

        assertEquals(2, exportCount)
        composeRule.onNodeWithTag("land_watchdog_export_error").assertDoesNotExist()
    }

    @Test
    fun eventInspectorSheetShowsInlineErrorUpdatesStatusAndSupportsRetry() {
        val snackbarHostState = SnackbarHostState()
        val exportedDrafts = mutableListOf<CalendarEventDraft>()
        var failNext = true
        val expectedError = app.getString(R.string.event_error_share_failed)
        lateinit var searchState: GridSearchScreenState

        val info = EventDirectoryInfo(
            eventId = 4242L,
            creator = "DJ Nova",
            name = "Rooftop Synth Set",
            category = "Music",
            description = "Live modular set on the rooftop.",
            date = "2027-05-01 20:00",
            dateUtc = 1_809_201_600L,
            durationMinutes = 60L,
            cover = 0L,
            amount = 0L,
            simName = "Neon Bay",
            globalX = 256.0 * 1000 + 128.0,
            globalY = 256.0 * 1000 + 128.0,
            globalZ = 40.0,
            eventFlags = 0L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                val scope = rememberCoroutineScope()
                searchState = remember(scope) {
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
                    LocalSnackbarHostState provides snackbarHostState,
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

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_event_save_calendar").performClick()
        composeRule.waitForIdle()

        assertEquals(1, exportedDrafts.size)
        val errorBanner = composeRule.onNodeWithTag("grid_search_event_export_error")
        val _ = errorBanner.assertIsDisplayed()
        val _ = errorBanner.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertTrue(searchState.statusIsError)
        assertEquals(expectedError, searchState.statusMessage)
        assertNull(
            "Event detail dialog retry snackbar must render in the modal window rather than the root host",
            snackbarHostState.currentSnackbarData,
        )
        val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed()

        failNext = false
        val _ = composeRule.onNodeWithTag("grid_search_event_export_retry").performClick()
        composeRule.waitForIdle()

        assertEquals(2, exportedDrafts.size)
        composeRule.onNodeWithTag("grid_search_event_export_error").assertDoesNotExist()
    }

    @Test
    fun groupNoticeCardShowsErrorWithRetryAndGuardsConcurrentTaps() {
        val noticeId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val notice = GroupNotice(
            id = noticeId,
            groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
            groupName = "Jazz Club",
            senderName = "Host Resident",
            subject = "Live Show 2027-03-10 19:00 UTC",
            body = "Join us at secondlife://Blue%20Note/64/192/28 for live music!",
            timestampMs = 1_700_000_000_000L,
        )

        val snackbarHostState = SnackbarHostState()
        val gate = CompletableDeferred<CalendarExportOutcome>()
        var exportCount = 0
        val expectedError = app.getString(R.string.event_error_share_failed)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                val scope = rememberCoroutineScope()
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalCalendarDraftExporter provides { _, _ ->
                        exportCount += 1
                        if (exportCount == 1) {
                            gate.await()
                        } else {
                            CalendarExportOutcome.SharedFallbackIcs
                        }
                    },
                ) {
                    GroupNoticeCard(
                        notice = notice,
                        host = app.host,
                        exportScope = scope,
                    )
                }
            }
        }

        val saveBtn = composeRule.onNodeWithTag("notice_save_calendar_$noticeId")
        val _ = saveBtn.performClick()
        composeRule.waitForIdle()

        // Concurrent tap ignored while in flight.
        assertEquals(1, exportCount)
        val _ = saveBtn.assertIsNotEnabled()
        val _ = saveBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(1, exportCount)

        // Failure surfaces inline assertive alert and snackbar Retry.
        val _ = gate.complete(CalendarExportOutcome.FallbackShareFailed(ActivityNotFoundException("No share target")))
        composeRule.waitForIdle()

        val errorBanner = composeRule.onNodeWithTag("notice_export_ics_error_$noticeId")
        val _ = errorBanner.assertIsDisplayed()
        val _ = errorBanner.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertNotNull(snackbarHostState.currentSnackbarData)
        assertEquals(expectedError, snackbarHostState.currentSnackbarData?.visuals?.message)

        // Inline Retry re-runs and clears the error on success.
        val _ = composeRule.onNodeWithTag("notice_export_retry_$noticeId").performClick()
        composeRule.waitForIdle()

        assertEquals(2, exportCount)
        composeRule.onNodeWithTag("notice_export_ics_error_$noticeId").assertDoesNotExist()
    }
}
