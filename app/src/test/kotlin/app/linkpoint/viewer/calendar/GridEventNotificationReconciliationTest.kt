package app.linkpoint.viewer.calendar

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.serialization.json.JsonObject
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
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
class GridEventNotificationReconciliationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test
    fun reconcileAddsRemoteEventsPreservesLocalCustomizationsRemovesCanceledAndIsolatesGridScope() {
        val nowMs = 1_796_900_000_000L
        val future1Sec = (nowMs + 2L * 60L * 60_000L) / 1_000L
        val future2Sec = (nowMs + 4L * 60L * 60_000L) / 1_000L
        val slScope = "secondlife"
        val osScope = "opensim-example"

        // Existing local reminder matching remote event 1001 with custom lead time & ready kit
        val existingMatching = ScheduledEventReminder(
            id = "event_1001",
            title = "Jazz Night",
            regionName = "Caledon",
            localX = 128,
            localY = 64,
            localZ = 25,
            slurl = "secondlife://Caledon/128/64/25",
            startTimeUtcMs = future1Sec * 1_000L,
            endTimeUtcMs = (future1Sec + 3600L) * 1_000L,
            leadTimeMinutes = 30,
            triggerAtUtcMs = future1Sec * 1_000L - 30L * 60_000L,
            gridScope = slScope,
            readyKit = EventReadyKit(outfitFolderId = "folder-jazz", outfitLabel = "Formal Jazz"),
            gridEventId = 1001L,
            syncState = EventReminderSyncState.LOCAL_ONLY,
        )
        // Previously grid-synced reminder that was canceled remotely on another viewer
        val staleRemote = ScheduledEventReminder(
            id = "event_9999",
            title = "Canceled Elsewhere",
            regionName = "Ahern",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Ahern/128/128/25",
            startTimeUtcMs = future2Sec * 1_000L,
            endTimeUtcMs = (future2Sec + 3600L) * 1_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = future2Sec * 1_000L - 15L * 60_000L,
            gridScope = slScope,
            gridEventId = 9999L,
            syncState = EventReminderSyncState.GRID_SYNCED,
        )
        // Local-only custom reminder (must NEVER be deleted by grid reconciliation)
        val localCustom = ScheduledEventReminder(
            id = "custom_local_1",
            title = "Private Tea Party",
            regionName = "Home",
            localX = 64,
            localY = 64,
            localZ = 30,
            slurl = "secondlife://Home/64/64/30",
            startTimeUtcMs = future2Sec * 1_000L,
            endTimeUtcMs = (future2Sec + 3600L) * 1_000L,
            leadTimeMinutes = 10,
            triggerAtUtcMs = future2Sec * 1_000L - 10L * 60_000L,
            gridScope = slScope,
            gridEventId = null,
            syncState = EventReminderSyncState.LOCAL_ONLY,
        )
        // Grid-synced reminder on a DIFFERENT grid (must NEVER be deleted by SL reconciliation)
        val otherGridSynced = ScheduledEventReminder(
            id = "event_9999_os",
            title = "OpenSim Meetup",
            regionName = "Plaza",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Plaza/128/128/25",
            startTimeUtcMs = future2Sec * 1_000L,
            endTimeUtcMs = (future2Sec + 3600L) * 1_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = future2Sec * 1_000L - 15L * 60_000L,
            gridScope = osScope,
            gridEventId = 9999L,
            syncState = EventReminderSyncState.GRID_SYNCED,
        )

        val _ = EventReminderStore.upsert(app, existingMatching)
        val _ = EventReminderStore.upsert(app, staleRemote)
        val _ = EventReminderStore.upsert(app, localCustom)
        val _ = EventReminderStore.upsert(app, otherGridSynced)

        val remote = listOf(
            LoginEventNotification(
                eventId = 1001L,
                eventDateUtc = future1Sec,
                eventDate = "12/10 08:00 PM",
                eventName = "Jazz Night",
            ),
            LoginEventNotification(
                eventId = 2002L,
                eventDateUtc = future2Sec,
                eventDate = "12/10 10:00 PM",
                eventName = "Firestorm Subscribed Concert",
            ),
        )

        val result = EventReminderScheduler.reconcileGridEventNotifications(
            context = app,
            notifications = remote,
            remoteSupported = true,
            gridScope = slScope,
            nowMs = nowMs,
        )

        assertEquals(listOf("event_secondlife_2002"), result.added.map { it.id })
        assertEquals(listOf("event_1001"), result.updated.map { it.id })
        assertEquals(listOf("event_9999"), result.removed.map { it.id })

        val updated1001 = EventReminderStore.findById(app, "event_1001")
        assertNotNull(updated1001)
        assertEquals(EventReminderSyncState.GRID_SYNCED, updated1001!!.syncState)
        assertEquals(1001L, updated1001.gridEventId)
        assertEquals(30, updated1001.leadTimeMinutes)
        assertEquals("Formal Jazz", updated1001.readyKit?.outfitLabel)

        val added2002 = EventReminderStore.findById(app, "event_secondlife_2002")
        assertNotNull(added2002)
        assertEquals("Firestorm Subscribed Concert", added2002!!.title)
        assertEquals(EventReminderSyncState.GRID_SYNCED, added2002.syncState)
        assertEquals(2002L, added2002.gridEventId)
        assertEquals(slScope, added2002.gridScope)

        assertNull(EventReminderStore.findById(app, "event_9999"))
        assertNotNull(EventReminderStore.findById(app, "custom_local_1"))
        assertNotNull(EventReminderStore.findById(app, "event_9999_os"))
    }

    @Test
    fun reconcileNoOpsWhenRemoteGridDoesNotSupportEventNotifications() {
        val nowMs = 1_796_900_000_000L
        val futureSec = (nowMs + 2L * 60L * 60_000L) / 1_000L
        val existing = ScheduledEventReminder(
            id = "event_500",
            title = "OpenSim Grid Event",
            regionName = "Sandbox",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Sandbox/128/128/25",
            startTimeUtcMs = futureSec * 1_000L,
            endTimeUtcMs = (futureSec + 3600L) * 1_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = futureSec * 1_000L - 15L * 60_000L,
            gridScope = "opensim-local",
            gridEventId = 500L,
            syncState = EventReminderSyncState.GRID_SYNCED,
        )
        val _ = EventReminderStore.upsert(app, existing)

        val result = EventReminderScheduler.reconcileGridEventNotifications(
            context = app,
            notifications = emptyList(),
            remoteSupported = false,
            gridScope = "opensim-local",
            nowMs = nowMs,
        )

        assertTrue(result.added.isEmpty())
        assertTrue(result.updated.isEmpty())
        assertTrue(result.removed.isEmpty())
        assertNotNull(EventReminderStore.findById(app, "event_500"))
    }

    @Test
    fun scheduledEventReminderJsonRoundTripPreservesGridSyncFieldsAndSupportsLegacyPayload() {
        val nowMs = 1_796_900_000_000L
        val synced = ScheduledEventReminder(
            id = "event_777",
            title = "Symphony Hall",
            regionName = "Caledon",
            localX = 100,
            localY = 200,
            localZ = 30,
            slurl = "secondlife://Caledon/100/200/30",
            startTimeUtcMs = nowMs + 7_200_000L,
            endTimeUtcMs = nowMs + 10_800_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 6_300_000L,
            gridEventId = 777L,
            syncState = EventReminderSyncState.GRID_SYNCED,
        )
        val roundTripped = ScheduledEventReminder.fromJson(synced.toJson())
        assertNotNull(roundTripped)
        assertEquals(777L, roundTripped!!.gridEventId)
        assertEquals(EventReminderSyncState.GRID_SYNCED, roundTripped.syncState)
        assertTrue(roundTripped.isGridSynced)

        val legacyJson = JsonObject(
            synced.toJson().filterKeys { it != "gridEventId" && it != "syncState" },
        )
        val legacyParsed = ScheduledEventReminder.fromJson(legacyJson)
        assertNotNull(legacyParsed)
        assertNull(legacyParsed!!.gridEventId)
        assertEquals(EventReminderSyncState.LOCAL_ONLY, legacyParsed.syncState)
        assertFalse(legacyParsed.isGridSynced)
    }
}
