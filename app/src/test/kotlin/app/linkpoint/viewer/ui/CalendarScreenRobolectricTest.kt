package app.linkpoint.viewer.ui

import android.Manifest
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReadyKit
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.nextHalfHourLocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class CalendarScreenRobolectricTest {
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
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test
    fun calendarScreenDisplaysSavedRemindersAndCancelsOnTap() {
        val nowMs = System.currentTimeMillis()
        val reminder = ScheduledEventReminder(
            id = "event_555",
            title = "Harbor Fireworks",
            regionName = "Harbor Bay",
            localX = 128,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Harbor%20Bay/128/64/25",
            startTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2L * 60L * 60_000L + 45L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, reminder)

        composeRule.setContent {
            CalendarScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("calendar_upcoming_events_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_reminder_card_event_555").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_reminder_teleport_event_555").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_reminder_calendar_event_555").assertIsDisplayed()

        val cancelButton = composeRule.onNodeWithTag("calendar_reminder_cancel_event_555")
        val _ = cancelButton.performScrollTo()
        val _ = cancelButton.performClick()
        composeRule.waitForIdle()

        assertTrue(EventReminderStore.loadAll(app).isEmpty())
        val _ = composeRule.onNodeWithTag("calendar_upcoming_empty").assertIsDisplayed()
    }

    @Test
    fun calendarScreenShowsOnlyRemindersForActiveGrid() {
        val nowMs = System.currentTimeMillis()
        val agniReminder = ScheduledEventReminder(
            id = "event_agni_101",
            title = "Agni Concert",
            regionName = "Harbor Bay",
            localX = 128,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Harbor%20Bay/128/64/25",
            startTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2L * 60L * 60_000L + 45L * 60_000L,
            gridScope = "agni",
        )
        val osgridReminder = ScheduledEventReminder(
            id = "event_osgrid_202",
            title = "OSgrid Meetup",
            regionName = "Welcome",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Welcome/128/128/25",
            startTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2L * 60L * 60_000L + 45L * 60_000L,
            gridScope = "osgrid",
        )
        val _ = EventReminderStore.upsert(app, agniReminder)
        val _ = EventReminderStore.upsert(app, osgridReminder)

        app.host.activeGridCacheKey.value = "osgrid"
        composeRule.setContent {
            CalendarScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("calendar_reminder_card_event_osgrid_202").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_reminder_card_event_agni_101").assertDoesNotExist()
    }

    @Test
    fun pickerDialogShowsExactAlarmWarningAndClearsOnResumeAfterGrant() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val lifecycleOwner = object : LifecycleOwner {
            val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        var settingsClicks = 0
        val draft = EventCalendarIntents.fromManualEvent(
            title = "Sunset Ball",
            startAt = Instant.now().plusSeconds(7200),
            durationMinutes = 60L,
            where = "secondlife://Sunset%20Isle/128/128/25",
            details = "Formal attire",
            id = "event_exact_dialog",
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                EventReminderPickerDialog(
                    draft = draft,
                    existingReminder = null,
                    onSelectLeadTime = {},
                    onCancelReminder = {},
                    onDismiss = {},
                    onOpenExactAlarmSettings = { settingsClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("event_reminder_exact_alarm_warning").assertIsDisplayed()
        val settingsBtn = composeRule.onNodeWithTag("event_reminder_exact_alarm_settings_button")
        val _ = settingsBtn.assertIsDisplayed()
        val _ = settingsBtn.performClick()
        assertEquals(1, settingsClicks)

        // Simulate user granting Alarms & reminders in system settings and returning to the dialog.
        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("event_reminder_exact_alarm_warning").assertDoesNotExist()
        composeRule.onNodeWithTag("event_reminder_exact_alarm_settings_button").assertDoesNotExist()
    }

    @Test
    fun resolveReminderScheduleFeedbackDistinguishesExactApproximateAndDenied() {
        val exact = resolveReminderScheduleFeedback(
            usedExactAlarm = true,
            hasNotificationPermission = true,
            exactScheduledMessage = "exact",
            approximateScheduledMessage = "approx",
            permissionDeniedMessage = "denied",
        )
        assertEquals("exact", exact.message)
        assertFalse(exact.isError)
        assertFalse(exact.showExactAlarmSettingsAction)

        val approx = resolveReminderScheduleFeedback(
            usedExactAlarm = false,
            hasNotificationPermission = true,
            exactScheduledMessage = "exact",
            approximateScheduledMessage = "approx",
            permissionDeniedMessage = "denied",
        )
        assertEquals("approx", approx.message)
        assertFalse(approx.isError)
        assertTrue(approx.showExactAlarmSettingsAction)

        val denied = resolveReminderScheduleFeedback(
            usedExactAlarm = false,
            hasNotificationPermission = false,
            exactScheduledMessage = "exact",
            approximateScheduledMessage = "approx",
            permissionDeniedMessage = "denied",
        )
        assertEquals("denied", denied.message)
        assertTrue(denied.isError)
        assertFalse(denied.showExactAlarmSettingsAction)
    }

    @Test
    fun calendarScreenShowsApproximateTimingFeedbackAndSettingsShortcutWhenExactDenied() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        composeRule.setContent {
            CalendarScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("calendar_new_event_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()

        composeRule.onNodeWithTag("calendar_title_input").performScrollTo().performTextInput("Grid Gala")
        val _ = composeRule.onNodeWithTag("calendar_remind_me_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("event_reminder_exact_alarm_warning").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("event_reminder_lead_15").performClick()
        val _ = composeRule.onNodeWithTag("event_reminder_save_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("calendar_status_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(app.getString(R.string.event_reminder_scheduled_approximate_feedback))
        val _ = composeRule.onNodeWithTag("calendar_exact_alarm_settings_button")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun calendarScreenSwitchesBetweenEventsAndLandWatchdogTabs() {
        composeRule.setContent {
            CalendarScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("calendar_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_tab_events").assertIsSelected()
        val _ = composeRule.onNodeWithTag("calendar_new_event_button").assertIsDisplayed()
        composeRule.onNodeWithTag("land_watchdog_panel").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog").performClick()
        composeRule.waitForIdle()

        assertEquals("watchdog", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))
        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog").assertIsSelected()
        val _ = composeRule.onNodeWithTag("land_watchdog_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("calendar_new_event_button").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("calendar_tab_events").performClick()
        composeRule.waitForIdle()

        assertEquals("events", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))
        val _ = composeRule.onNodeWithTag("calendar_new_event_button").assertIsDisplayed()
        composeRule.onNodeWithTag("land_watchdog_panel").assertDoesNotExist()
    }

    @Test
    fun calendarScreenHidesTabsWhenHostIsNull() {
        composeRule.setContent {
            CalendarScreen(host = null)
        }

        composeRule.onNodeWithTag("calendar_tab_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("calendar_new_event_button").assertIsDisplayed()
        composeRule.onNodeWithTag("land_watchdog_panel").assertDoesNotExist()
    }

    @Test
    fun newEventSheetSupportsNativePickersDurationPresetsAndReminderCreation() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val fixedNowMs = Instant.parse("2026-11-05T19:10:00Z").toEpochMilli()

        composeRule.setContent {
            CalendarScreen(host = app.host, clock = { fixedNowMs })
        }

        val _ = composeRule.onNodeWithTag("calendar_new_event_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()

        // Open and confirm native Material3 DatePickerDialog.
        val _ = composeRule.onNodeWithTag("calendar_start_date_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_start_date_button_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_start_date_button_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_start_date_button_dialog").assertDoesNotExist()

        // Open and confirm native Material3 TimePicker dialog.
        val _ = composeRule.onNodeWithTag("calendar_start_time_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_start_time_button_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_start_time_button_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_start_time_button_dialog").assertDoesNotExist()

        // Tap duration preset chips and verify custom duration field updates immediately.
        val _ = composeRule.onNodeWithTag("calendar_duration_chip_30").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_minutes_input").assertTextContains("30")

        val _ = composeRule.onNodeWithTag("calendar_duration_chip_90").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_minutes_input").assertTextContains("90")

        val _ = composeRule.onNodeWithTag("calendar_duration_chip_120").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_minutes_input").assertTextContains("120")

        // Enter custom numeric duration and verify non-digits are filtered out.
        composeRule.onNodeWithTag("calendar_minutes_input").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("calendar_minutes_input").performTextInput("45abc")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_minutes_input").assertTextContains("45")

        // Enter title and schedule reminder.
        composeRule.onNodeWithTag("calendar_title_input").performScrollTo().performTextInput("Sunset Concert")
        val _ = composeRule.onNodeWithTag("calendar_remind_me_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("event_reminder_lead_15").performClick()
        val _ = composeRule.onNodeWithTag("event_reminder_save_button").performClick()
        composeRule.waitForIdle()

        val saved = EventReminderStore.loadAll(app)
        assertEquals(1, saved.size)
        assertEquals("Sunset Concert", saved.first().title)
        assertEquals(45L * 60_000L, saved.first().endTimeUtcMs - saved.first().startTimeUtcMs)
        val _ = composeRule.onNodeWithTag("calendar_status_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(app.getString(R.string.event_reminder_scheduled_feedback))
    }

    @Test
    fun nextHalfHourAndValidateCalendarFormHandleStructuredAndStringInputs() {
        val beforeHalf = Instant.parse("2026-11-05T19:12:45Z").toEpochMilli()
        assertEquals(
            LocalDateTime.of(2026, 11, 5, 19, 30, 0),
            nextHalfHourLocalDateTime(nowMs = beforeHalf, zoneId = ZoneOffset.UTC),
        )
        val afterHalf = Instant.parse("2026-11-05T19:30:00Z").toEpochMilli()
        assertEquals(
            LocalDateTime.of(2026, 11, 5, 20, 0, 0),
            nextHalfHourLocalDateTime(nowMs = afterHalf, zoneId = ZoneOffset.UTC),
        )

        val structuredValid = validateCalendarForm(
            title = "Jazz Night",
            startDateTime = LocalDateTime.of(2026, 11, 5, 19, 30),
            minutes = "60",
            zoneId = ZoneOffset.UTC,
        )
        assertTrue(structuredValid.isValid)
        assertEquals(Instant.parse("2026-11-05T19:30:00Z"), structuredValid.startAt)
        assertEquals(60L, structuredValid.durationMinutes)
        assertNull(structuredValid.startError)

        val stringInvalid = validateCalendarForm(
            title = "Jazz Night",
            start = "not-a-date",
            minutes = "60",
            zoneId = ZoneOffset.UTC,
        )
        assertFalse(stringInvalid.isValid)
        assertNotNull(stringInvalid.startError)
    }

    @Test
    fun calendarScreenDisplaysRawLocationFallbackAndUpdatesCountdownEveryMinute() {
        var fakeNowMs = 1_800_000_000_000L
        val upcoming = ScheduledEventReminder(
            id = "raw_556",
            title = "Courtyard Acoustic Set",
            regionName = "",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "",
            startTimeUtcMs = fakeNowMs + 5L * 60_000L,
            endTimeUtcMs = fakeNowMs + 20L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = fakeNowMs + 60_000L,
            rawLocation = "Main Stage Courtyard",
        )
        val expiringSoon = ScheduledEventReminder(
            id = "expiring_557",
            title = "Ending Soon Show",
            regionName = "Stage Island",
            localX = 64,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Stage%20Island/64/64/25",
            startTimeUtcMs = fakeNowMs - 10L * 60_000L,
            endTimeUtcMs = fakeNowMs + 30_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = fakeNowMs - 25L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, upcoming)
        val _ = EventReminderStore.upsert(app, expiringSoon)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CalendarScreen(host = app.host, clock = { fakeNowMs })
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("calendar_reminder_location_raw_556")
            .assertIsDisplayed()
            .assertTextEquals("Main Stage Courtyard")
        val _ = composeRule.onNodeWithTag("calendar_reminder_countdown_raw_556")
            .assertTextEquals(app.getString(R.string.event_reminder_countdown_minutes, 5))
        val _ = composeRule.onNodeWithTag("calendar_reminder_card_expiring_557").assertIsDisplayed()

        // Advance the fake clock and Compose ticker by 1 minute.
        fakeNowMs += 60_000L
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("calendar_reminder_countdown_raw_556")
            .assertTextEquals(app.getString(R.string.event_reminder_countdown_minutes, 4))
        assertEquals(listOf("raw_556"), EventReminderStore.loadAll(app).map { it.id })
        composeRule.onNodeWithTag("calendar_reminder_card_expiring_557").assertDoesNotExist()
    }

    @Test
    fun metroPivotCalendarTabsRenderLowercaseLabelsAndSwitchTabs() {
        val locale = app.resources.configuration.locales.get(0) ?: Locale.getDefault()
        val expectedEventsLabel = app.getString(R.string.calendar_tab_events).lowercase(locale)
        val expectedWatchdogLabel = app.getString(R.string.calendar_tab_land_watchdog).lowercase(locale)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                CalendarScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("calendar_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_tab_events")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(expectedEventsLabel)
        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(expectedWatchdogLabel)

        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog").performClick()
        composeRule.waitForIdle()

        assertEquals("watchdog", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))
        val _ = composeRule.onNodeWithTag("calendar_tab_watchdog").assertIsSelected()
        val _ = composeRule.onNodeWithTag("land_watchdog_panel").assertIsDisplayed()
    }

    @Test
    fun calendarScreenSchedulesReminderWithReadyKitAndDisplaysSummaryChipsAndEditFlow() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val fakeNowMs = 1_800_000_000_000L
        val existingWithKit = ScheduledEventReminder(
            id = "kit_card_1",
            title = "Midnight Jazz",
            regionName = "Calleta",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Calleta/128/128/25",
            startTimeUtcMs = fakeNowMs + 30L * 60_000L,
            endTimeUtcMs = fakeNowMs + 90L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = fakeNowMs + 15L * 60_000L,
            readyKit = EventReadyKit(
                outfitFolderId = "outfit_jazz",
                outfitLabel = "Velvet Suit",
                lookPresetId = "look_preset_gala_1",
                lookPresetName = "Gala Glow",
                inviteFriendIds = listOf("00000000-0000-0000-0000-000000000001"),
                sendOfflineSlurl = false,
            ),
        )
        val _ = EventReminderStore.upsert(app, existingWithKit)

        composeRule.setContent {
            CalendarScreen(host = app.host, clock = { fakeNowMs })
        }
        composeRule.waitForIdle()

        // Verify Ready Kit summary chips, Launch Ready Kit button, and Edit Kit button.
        val _ = composeRule.onNodeWithTag("calendar_reminder_ready_kit_summary_kit_card_1")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("calendar_reminder_teleport_kit_card_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.event_reminder_action_launch_ready_kit))
        val _ = composeRule.onNodeWithTag("calendar_reminder_edit_kit_kit_card_1")
            .performScrollTo()
            .assertIsDisplayed()

        // Tapping Edit Kit opens dialog with Ready Kit accordion already expanded.
        val _ = composeRule.onNodeWithTag("calendar_reminder_edit_kit_kit_card_1")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("event_reminder_ready_kit_body")
            .performScrollTo()
            .assertIsDisplayed()

        // Toggle offline SLURL IM switch and save.
        val _ = composeRule.onNodeWithTag("event_reminder_ready_kit_offline_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("event_reminder_save_button").performClick()
        composeRule.waitForIdle()

        val updated = EventReminderStore.loadAll(app).firstOrNull { it.id == "kit_card_1" }
        assertNotNull(updated)
        assertTrue(updated!!.readyKit?.sendOfflineSlurl == true)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun newEventSheetCleanDismissesImmediatelyAndDirtyPromptsOnScrimAndBack() {
        val fixedClockMs = 1_750_000_000_000L

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CalendarScreen(
                    host = app.host,
                    clock = { fixedClockMs },
                )
            }
        }
        composeRule.waitForIdle()

        // Open new event sheet cleanly -> scrim tap dismisses immediately without prompt.
        val _ = composeRule.onNodeWithTag("calendar_new_event_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calendar_new_event_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open, enter a title -> scrim tap blocks dismissal and shows discard confirmation.
        val _ = composeRule.onNodeWithTag("calendar_new_event_button").performClick()
        composeRule.waitForIdle()
        val sheetDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.onNodeWithTag("calendar_title_input").performScrollTo().performTextInput("Harbor Gala")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("calendar_new_event_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep Editing keeps the sheet open and preserves the draft title.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("calendar_title_input").assertTextContains("Harbor Gala")

        // Back press while dirty opens confirmation, and Confirm discards and closes cleanly.
        composeRule.runOnUiThread {
            sheetDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("calendar_new_event_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
    }
}
