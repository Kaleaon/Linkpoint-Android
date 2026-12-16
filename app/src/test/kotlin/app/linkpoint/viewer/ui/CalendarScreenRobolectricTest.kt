package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class CalendarScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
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
}
