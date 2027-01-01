package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.EventReminderSyncState
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GridSearchEventDetailAndSyncUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    private val ownerUuid = UUID.fromString("11111111-2222-4333-8444-555555555555")

    private val sampleEvent = EventDirectoryInfo(
        eventId = 4242L,
        creator = "Aria Linden",
        name = "Sunset Jazz at Caledon",
        category = "Music",
        description = "Live acoustic jazz quartet by the Victorian pier.",
        date = "12/10 08:00 PM",
        dateUtc = 1796932800L,
        durationMinutes = 90L,
        cover = 0L,
        amount = 0L,
        simName = "Caledon Oxbridge",
        globalX = 256_128.0,
        globalY = 256_064.0,
        globalZ = 25.0,
        eventFlags = 0L,
    )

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
    fun eventDetailDialogShowsGridSyncedStatusAndInvokesCreateLandmarkWhenConnected() {
        var landmarkClicks = 0

        composeRule.setContent {
            GridSearchEventDetailDialog(
                info = sampleEvent,
                ownerId = ownerUuid,
                isConnected = true,
                hasEventDraft = true,
                hasExistingReminder = true,
                onSaveCalendar = {},
                onRemindMe = {},
                onOpenHostProfile = {},
                onShowOnMap = {},
                onTeleport = {},
                onDismiss = {},
                isReminderGridSynced = true,
                reminderLeadTimeMinutes = 15,
                landmarkFeedback = "Landmark saved to Landmarks folder.",
                onCreateLandmark = { landmarkClicks++ },
            )
        }

        val _ = composeRule.onNodeWithTag("grid_search_event_sync_status")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Synced with grid", substring = true)
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("grid_search_event_landmark_feedback")
            .assertIsDisplayed()
            .assertTextContains("Landmarks", substring = true)

        composeRule.onNodeWithTag("grid_search_event_create_landmark").assertDoesNotExist()
        val moreButton = composeRule.onNodeWithTag("grid_search_event_more_actions")
        val _ = moreButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val landmarkButton = composeRule.onNodeWithTag("grid_search_event_create_landmark")
        val _ = landmarkButton.assertIsDisplayed()
        val _ = landmarkButton.assertIsEnabled()
        val _ = landmarkButton.assertHeightIsAtLeast(48.dp)
        val _ = landmarkButton.performClick()

        assertEquals(1, landmarkClicks)
    }

    @Test
    fun eventDetailDialogDisablesCreateLandmarkAndShowsOfflineHintWhenDisconnected() {
        var landmarkClicks = 0

        composeRule.setContent {
            GridSearchEventDetailDialog(
                info = sampleEvent,
                ownerId = ownerUuid,
                isConnected = false,
                hasEventDraft = true,
                hasExistingReminder = false,
                onSaveCalendar = {},
                onRemindMe = {},
                onOpenHostProfile = {},
                onShowOnMap = {},
                onTeleport = {},
                onDismiss = {},
                isReminderGridSynced = false,
                onCreateLandmark = { landmarkClicks++ },
            )
        }

        composeRule.onNodeWithTag("grid_search_event_sync_status").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_event_landmark_offline_hint").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val landmarkButton = composeRule.onNodeWithTag("grid_search_event_create_landmark")
        val _ = landmarkButton.assertIsDisplayed()
        val _ = landmarkButton.assertIsNotEnabled()
        val _ = landmarkButton.assertHeightIsAtLeast(48.dp)
        val _ = landmarkButton.performClick()

        assertEquals(0, landmarkClicks)
    }

    @Test
    fun calendarScreenDisplaysSyncBadgeOnlyForGridSyncedReminders() {
        val nowMs = System.currentTimeMillis()
        val syncedReminder = ScheduledEventReminder(
            id = "event_synced_1",
            title = "Synced Jazz Gala",
            regionName = "Caledon",
            localX = 128,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Caledon/128/64/25",
            startTimeUtcMs = nowMs + 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2L * 60L * 60_000L + 45L * 60_000L,
            gridEventId = 888L,
            syncState = EventReminderSyncState.GRID_SYNCED,
        )
        val localReminder = ScheduledEventReminder(
            id = "custom_local_2",
            title = "Local Tea Social",
            regionName = "Home",
            localX = 64,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Home/64/64/25",
            startTimeUtcMs = nowMs + 5L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 6L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 4L * 60L * 60_000L + 45L * 60_000L,
            gridEventId = null,
            syncState = EventReminderSyncState.LOCAL_ONLY,
        )
        val _ = EventReminderStore.upsert(app, syncedReminder)
        val _ = EventReminderStore.upsert(app, localReminder)

        composeRule.setContent {
            CalendarScreen(host = app.host)
        }

        val _ = composeRule.onNodeWithTag("calendar_reminder_sync_badge_event_synced_1")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Synced with grid", substring = true)
            .assertIsDisplayed()

        composeRule.onNodeWithTag("calendar_reminder_sync_badge_custom_local_2")
            .assertDoesNotExist()
    }
}
