package app.linkpoint.viewer.land

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeParser
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.RentLeaseStore
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStore
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.EventReminderReceiver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.UUID
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class LandWatchdogControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var store: RentLeaseStore
    private lateinit var testScope: CoroutineScope
    private var nowMs: Long = 1_800_000_000_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "rent_leases").deleteRecursively()
        store = RentLeaseStore(app.filesDir)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        File(app.filesDir, "rent_leases").deleteRecursively()
        EventReminderStore.clearAllForTesting(app)
    }

    @Test
    fun newRentalPaymentRequiresConfirmationThenSchedulesMultiStageAlarmsAndAutoRenews() {
        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        val accountKey = "secondlife_agni/alice.resident"
        controller.bindAccount(accountKey, "secondlife_agni")

        val boxId = UUID.randomUUID()
        val firstPay = PaymentNotice(
            id = 101L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = boxId,
            targetName = "CasperLet Loft Box",
            isResident = false,
            amount = 500,
            timestampMs = nowMs,
        )

        // First payment for an unknown rent box must prompt, NOT silently add a lease
        val firstOutcome = controller.onConfirmedOutgoingObjectPayment(
            accountKey = accountKey,
            notice = firstPay,
            currentRegionName = "Harbor",
            localX = 128,
            localY = 64,
            localZ = 25,
        )
        assertTrue(firstOutcome is RentalSignalOutcome.PromptedForConfirmation)
        assertTrue(controller.leases.value.isEmpty())
        assertNotNull(controller.pendingLeasePrompt.value)

        // Confirming persists the lease and schedules 48h, 24h, 2h reminders
        val initialExpiry = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val saved = requireNotNull(
            controller.confirmPendingLease(
                rentBoxNameOverride = "CasperLet Loft Box",
                cycleDurationDaysOverride = 7,
                expiryTimeUtcMsOverride = initialExpiry,
            ),
        )
        assertNull(controller.pendingLeasePrompt.value)
        assertEquals(1, controller.leases.value.size)

        val scheduled = EventReminderStore.loadAll(app)
        assertEquals(3, scheduled.size)
        assertEquals(listOf(2880, 1440, 120), scheduled.map { it.leadTimeMinutes }.sortedDescending())
        assertTrue(scheduled.all { it.seriesId == EventCalendarIntents.rentLeaseSeriesId(saved.id, saved.gridScope) })

        // Subsequent confirmed payment to the same rent box auto-advances expiry by 7 days
        // and replaces the 3 alarms without prompting again
        val secondPay = firstPay.copy(id = 102L, amount = 500, timestampMs = nowMs + 60_000L)
        val secondOutcome = controller.onConfirmedOutgoingObjectPayment(
            accountKey = accountKey,
            notice = secondPay,
            currentRegionName = "Harbor",
            localX = 128,
            localY = 64,
            localZ = 25,
        )
        assertTrue(secondOutcome is RentalSignalOutcome.RenewedTrackedLease)
        assertNull(controller.pendingLeasePrompt.value)
        val renewed = controller.leases.value.single()
        assertEquals(initialExpiry + 7L * RentLeaseRecord.MS_PER_DAY, renewed.expiryTimeUtcMs)

        val rescheduled = EventReminderStore.loadAll(app)
        assertEquals(3, rescheduled.size)
        assertTrue(rescheduled.all { it.startTimeUtcMs == renewed.expiryTimeUtcMs })
    }

    @Test
    fun bootReceiverReschedulesAndRollsOverRecurringLeaseAlarms() {
        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        controller.bindAccount("secondlife_agni/alice.resident", "secondlife_agni")

        val initialExpiry = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val lease = RentLeaseRecord(
            id = "lease-boot",
            rentBoxName = "Meadow Rental Box",
            slurl = "https://maps.secondlife.com/secondlife/Meadow/40/80/22",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = initialExpiry,
            cycleDurationDays = 7,
        )
        val _ = controller.saveManualLease(lease)

        // Verify boot receiver schedules alarms for the persisted reminders
        val alarmManager = app.getSystemService(AlarmManager::class.java)!!
        val shadowAlarm = shadowOf(alarmManager)
        shadowAlarm.scheduledAlarms.clear()

        EventReminderBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(shadowAlarm.scheduledAlarms.isNotEmpty())

        // Verify recurring rollover past the initial expiry advances the reminder by 1 cycle
        val pastFirstCycleMs = initialExpiry + 3_600_000L
        val rolledOver = EventReminderStore.pruneExpired(app, pastFirstCycleMs)
        assertEquals(3, rolledOver.size)
        assertTrue(rolledOver.all { it.startTimeUtcMs == initialExpiry + 7L * RentLeaseRecord.MS_PER_DAY })
    }

    @Test
    fun calendarIntentsBuildsNativeIntentAndIcsFromRentLease() {
        val expiryMs = 1_800_604_800_000L
        val lease = RentLeaseRecord(
            id = "lease-cal",
            rentBoxName = "Coral Bay Cottage",
            parcelName = "Coral Cottage",
            slurl = "https://maps.secondlife.com/secondlife/Coral%20Bay/128/64/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = expiryMs,
            cycleDurationDays = 7,
            amountLinden = 750,
        )

        val draft = EventCalendarIntents.fromRentLease(lease)
        val intent = EventCalendarIntents.buildCalendarInsertIntent(draft)
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertEquals(expiryMs, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L))
        assertTrue(intent.getStringExtra(CalendarContract.Events.TITLE).orEmpty().contains("Coral Bay Cottage"))
        assertTrue(
            intent.getStringExtra(CalendarContract.Events.DESCRIPTION).orEmpty()
                .contains("maps.secondlife.com/secondlife/Coral%20Bay/128/64/25"),
        )
    }

    @Test
    fun objectImExpiryWarningPromptsForUntrackedRentBox() {
        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        controller.bindAccount("secondlife_agni/alice.resident", "secondlife_agni")

        val signal = requireNotNull(
            RentalNoticeParser.parseObjectMessage(
                senderId = UUID.randomUUID(),
                senderName = "HippoRENT Tier Box",
                text = "Rent expires in 2 days! Please pay soon.",
                source = RentalDetectionSource.OBJECT_ALERT,
                currentRegionName = "Harbor",
                nowMs = nowMs,
            ),
        )
        val outcome = controller.onObjectRentalSignal(signal)
        assertTrue(outcome is RentalSignalOutcome.PromptedForConfirmation)
        assertEquals("HippoRENT Tier Box", controller.pendingLeasePrompt.value?.rentBoxName)

        controller.dismissPendingLease()
        assertNull(controller.pendingLeasePrompt.value)
    }

    @Test
    fun localeRefreshRebuildsPersistedRentReminderTitlesAndNotificationsAcrossLocales() {
        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        controller.bindAccount("secondlife_agni/alice.resident", "secondlife_agni")

        val initialExpiry = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val lease = RentLeaseRecord(
            id = "lease-locale",
            rentBoxName = "Coral Bay Cottage",
            ownerName = "Landlord Bob",
            parcelName = "Coral Parcel",
            slurl = "https://maps.secondlife.com/secondlife/Coral%20Bay/128/64/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = initialExpiry,
            cycleDurationDays = 7,
            amountLinden = 1500,
        )
        val _ = controller.saveManualLease(lease)

        val initialReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(3, initialReminders.size)
        val expectedIds = initialReminders.map { it.id }
        val expectedSeriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
        val expectedRecurrenceMs = lease.cycleDurationMs
        assertTrue(initialReminders.all { it.title == "Rent Due: Coral Bay Cottage" })

        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        controller.refreshLocale(jaContext)
        val jaReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(expectedIds, jaReminders.map { it.id })
        assertTrue(jaReminders.all { it.seriesId == expectedSeriesId })
        assertTrue(jaReminders.all { it.recurrenceIntervalMs == expectedRecurrenceMs })
        assertTrue(jaReminders.all { it.title == "賃料期限: Coral Bay Cottage" })
        assertTrue(jaReminders.all { it.description.contains("賃料: L$1,500") })
        val jaNotif = EventReminderNotification.buildNotification(jaContext, jaReminders.first())
        assertEquals("賃料期限: Coral Bay Cottage", jaNotif.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())

        val arContext = AppLocaleController.createTargetLocaleContext(app, "ar")
        controller.refreshLocale(arContext)
        val arReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(expectedIds, arReminders.map { it.id })
        assertTrue(arReminders.all { it.title == "استحقاق الإيجار: Coral Bay Cottage" })
        assertTrue(arReminders.all { it.description.contains("\u2066L$") && it.description.contains("\u2069") })
        val arNotif = EventReminderNotification.buildNotification(arContext, arReminders.first())
        assertEquals("استحقاق الإيجار: Coral Bay Cottage", arNotif.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())

        val deContext = AppLocaleController.createTargetLocaleContext(app, "de")
        controller.refreshLocale(deContext)
        val deReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(expectedIds, deReminders.map { it.id })
        assertTrue(deReminders.all { it.title == "Miete fällig: Coral Bay Cottage" })
        assertTrue(deReminders.all { it.description.contains("Miete: L$1.500") })
        assertTrue(deReminders.all { it.description.contains("Zyklus: 7 T") })
        val deNotif = EventReminderNotification.buildNotification(deContext, deReminders.first())
        assertEquals("Miete fällig: Coral Bay Cottage", deNotif.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
    }

    @Test
    fun localeRefreshUpdatesTextInPlacePreservingRolloverSnoozeCanceledStagesAndZeroReminderNoOp() {
        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        controller.bindAccount("secondlife_agni/alice.resident", "secondlife_agni")

        val initialExpiry = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val lease = RentLeaseRecord(
            id = "lease-locale-preserve",
            rentBoxName = "Coral Bay Cottage",
            ownerName = "Landlord Bob",
            parcelName = "Coral Parcel",
            slurl = "https://maps.secondlife.com/secondlife/Coral%20Bay/128/64/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = initialExpiry,
            cycleDurationDays = 7,
            amountLinden = 1500,
        )
        val _ = controller.saveManualLease(lease)

        val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
        val initialReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(3, initialReminders.size)

        // Advance time past the original lease.expiryTimeUtcMs so recurring alarms roll over by 1 cycle
        nowMs = initialExpiry + 3_600_000L
        val rolledOver = EventReminderStore.pruneExpired(app, nowMs).sortedByDescending { it.leadTimeMinutes }
        assertEquals(3, rolledOver.size)
        val expectedRolledStart = initialExpiry + 7L * RentLeaseRecord.MS_PER_DAY
        assertTrue(rolledOver.all { it.startTimeUtcMs == expectedRolledStart })

        // Cancel the 48h stage and snooze the 24h stage by 15 minutes
        val stage48h = rolledOver.first { it.leadTimeMinutes == 2880 }
        val stage24h = rolledOver.first { it.leadTimeMinutes == 1440 }
        val stage2h = rolledOver.first { it.leadTimeMinutes == 120 }
        EventReminderScheduler.cancelReminder(app, stage48h.id, nowMs)
        val snoozed24h = requireNotNull(EventReminderScheduler.snoozeReminder(app, stage24h.id, snoozeMinutes = 15, nowMs = nowMs))
        val expectedSnoozeTrigger = nowMs + 15L * 60_000L
        assertEquals(expectedSnoozeTrigger, snoozed24h.triggerAtUtcMs)

        // Switch locale to Japanese and refresh
        val alarmManager = app.getSystemService(AlarmManager::class.java)!!
        val shadowAlarm = shadowOf(alarmManager)

        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        controller.refreshLocale(jaContext)

        val afterJa = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        // Canceled 48h stage must NOT be resurrected
        assertEquals(listOf(stage24h.id, stage2h.id), afterJa.map { it.id })
        // Rolled-over start/end times and snoozed trigger time must be preserved verbatim
        val updated24h = afterJa.first { it.id == stage24h.id }
        val updated2h = afterJa.first { it.id == stage2h.id }
        assertEquals(expectedRolledStart, updated24h.startTimeUtcMs)
        assertEquals(snoozed24h.endTimeUtcMs, updated24h.endTimeUtcMs)
        assertEquals(expectedSnoozeTrigger, updated24h.triggerAtUtcMs)
        assertEquals(stage24h.numericId, updated24h.numericId)
        assertEquals(expectedRolledStart, updated2h.startTimeUtcMs)
        assertEquals(stage2h.endTimeUtcMs, updated2h.endTimeUtcMs)
        assertEquals(stage2h.triggerAtUtcMs, updated2h.triggerAtUtcMs)
        assertEquals(stage2h.numericId, updated2h.numericId)

        // Localized title and description must be updated in place
        assertTrue(afterJa.all { it.title == "賃料期限: Coral Bay Cottage" })
        assertTrue(afterJa.all { it.description.contains("賃料: L$1,500") })

        // Future AlarmManager PendingIntents must be re-registered with localized EXTRA_EVENT_TITLE
        assertEquals(2, shadowAlarm.scheduledAlarms.size)
        assertEquals(
            listOf(expectedSnoozeTrigger, stage2h.triggerAtUtcMs).sorted(),
            shadowAlarm.scheduledAlarms.map { it.triggerAtMs }.sorted(),
        )
        for (reminder in listOf(updated24h, updated2h)) {
            val lookupIntent = Intent(app, EventReminderReceiver::class.java).apply {
                action = EventReminderReceiver.ACTION_FIRE_REMINDER
                data = EventReminderScheduler.reminderIntentUri(reminder.id)
            }
            val registeredPi = PendingIntent.getBroadcast(
                app,
                EventReminderScheduler.alarmRequestCode(reminder),
                lookupIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            assertNotNull(registeredPi)
            assertEquals(
                "賃料期限: Coral Bay Cottage",
                shadowOf(registeredPi!!).savedIntent.getStringExtra(EventReminderReceiver.EXTRA_EVENT_TITLE),
            )
        }

        // When all reminders for the series are canceled, refreshLocale must no-op and not recreate alarms
        val removedCount = EventReminderScheduler.cancelReminderSeries(app, seriesId, nowMs)
        assertEquals(2, removedCount)
        shadowAlarm.scheduledAlarms.clear()

        val deContext = AppLocaleController.createTargetLocaleContext(app, "de")
        controller.refreshLocale(deContext)
        assertTrue(EventReminderStore.loadAll(app).isEmpty())
        assertTrue(shadowAlarm.scheduledAlarms.isEmpty())
    }

    @Test
    fun clearGridDeletesPersistedLeasesSynchronouslyAndResetsMatchingActiveAccount() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)
        val osgridAccount = "osgrid_org_${AccountKey.of("osgrid_org", "bob.resident")}"
        val agniAccount = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val osgridLease = RentLeaseRecord(
            id = "lease-sync-osgrid",
            rentBoxName = "OSGrid Rental",
            gridScope = "osgrid_org",
            expiryTimeUtcMs = nowMs + 7L * RentLeaseRecord.MS_PER_DAY,
        )
        val agniLease = osgridLease.copy(
            id = "lease-sync-agni",
            rentBoxName = "Agni Rental",
            gridScope = "secondlife_agni",
        )
        val _ = isolatedStore.upsert(osgridAccount, osgridLease)
        val _ = isolatedStore.upsert(agniAccount, agniLease)
        assertTrue((isolatedStore.perGridBytesOnDisk()["osgrid_org"] ?: 0L) > 0L)

        var asyncDispatchCount = 0
        var executeDispatchedBlocks = true
        val controllableDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                asyncDispatchCount += 1
                if (executeDispatchedBlocks) {
                    block.run()
                }
            }
        }
        val controller = LandWatchdogController(
            context = app,
            store = isolatedStore,
            scope = testScope,
            ioDispatcher = controllableDispatcher,
            clock = { nowMs },
        )

        // Hydrate the matching active account before clearGrid so reset() is exercised.
        controller.bindAccount(osgridAccount, "osgrid_org")
        controller.ensureHydrated()
        assertEquals(listOf(osgridLease), controller.leases.value)

        // clearGrid must delete persisted lease files synchronously and reset matching in-memory state
        // without launching on ioDispatcher.
        executeDispatchedBlocks = false
        asyncDispatchCount = 0
        controller.clearGrid("osgrid_org")
        assertEquals(0, asyncDispatchCount)
        assertTrue(controller.leases.value.isEmpty())
        assertTrue(isolatedStore.loadAll(osgridAccount).isEmpty())
        assertEquals(null, isolatedStore.perGridBytesOnDisk()["osgrid_org"])
        assertEquals(listOf(agniLease), isolatedStore.loadAll(agniAccount))

        // Clearing another grid must preserve in-memory leases for a bound account on a different grid.
        val _ = isolatedStore.upsert(osgridAccount, osgridLease)
        assertTrue((isolatedStore.perGridBytesOnDisk()["osgrid_org"] ?: 0L) > 0L)
        executeDispatchedBlocks = true
        controller.bindAccount(agniAccount, "secondlife_agni")
        controller.ensureHydrated()
        assertEquals(listOf(agniLease), controller.leases.value)

        executeDispatchedBlocks = false
        asyncDispatchCount = 0
        controller.clearGrid("osgrid_org")
        assertEquals(0, asyncDispatchCount)
        assertEquals(listOf(agniLease), controller.leases.value)
        assertTrue(isolatedStore.loadAll(osgridAccount).isEmpty())
        assertEquals(listOf(agniLease), isolatedStore.loadAll(agniAccount))
    }

    @Test
    fun localeRefreshUpdatesPersistedRentRemindersWhileLoggedOutAndPrefersInMemoryLeases() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)
        val accountKey = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val controller = LandWatchdogController(
            context = app,
            store = isolatedStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        controller.bindAccount(accountKey, "secondlife_agni")

        val initialExpiry = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val lease = RentLeaseRecord(
            id = "lease-logged-out",
            rentBoxName = "Coral Bay Cottage",
            ownerName = "Landlord Bob",
            parcelName = "Coral Parcel",
            slurl = "https://maps.secondlife.com/secondlife/Coral%20Bay/128/64/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = initialExpiry,
            cycleDurationDays = 7,
            amountLinden = 1500,
        )
        val saved = controller.saveManualLease(lease)

        val initialReminders = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(3, initialReminders.size)
        val canceledStage48h = initialReminders.first { it.leadTimeMinutes == 2880 }
        EventReminderScheduler.cancelReminder(app, canceledStage48h.id, nowMs)

        // Disconnect clears in-memory leases while keeping persisted leases and reminders
        controller.reset()
        assertTrue(controller.leases.value.isEmpty())

        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        controller.refreshLocale(jaContext)

        val afterLoggedOutJa = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(2, afterLoggedOutJa.size)
        assertTrue(afterLoggedOutJa.all { it.title == "賃料期限: Coral Bay Cottage" })
        assertTrue(afterLoggedOutJa.all { it.description.contains("賃料: L$1,500") })
        for (reminder in afterLoggedOutJa) {
            val lookupIntent = Intent(app, EventReminderReceiver::class.java).apply {
                action = EventReminderReceiver.ACTION_FIRE_REMINDER
                data = EventReminderScheduler.reminderIntentUri(reminder.id)
            }
            val registeredPi = PendingIntent.getBroadcast(
                app,
                EventReminderScheduler.alarmRequestCode(reminder),
                lookupIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            assertNotNull(registeredPi)
            assertEquals(
                "賃料期限: Coral Bay Cottage",
                shadowOf(registeredPi!!).savedIntent.getStringExtra(EventReminderReceiver.EXTRA_EVENT_TITLE),
            )
        }

        // Rebind, hydrate in-memory leases, then simulate a stale disk copy
        // while in-memory state has a newer name
        controller.bindAccount(accountKey, "secondlife_agni")
        controller.ensureHydrated()
        val _ = isolatedStore.upsert(accountKey, saved.copy(rentBoxName = "Stale Disk Box"))
        val deContext = AppLocaleController.createTargetLocaleContext(app, "de")
        controller.refreshLocale(deContext)

        val afterInMemoryDe = EventReminderStore.loadAll(app).sortedByDescending { it.leadTimeMinutes }
        assertEquals(2, afterInMemoryDe.size)
        assertTrue(afterInMemoryDe.all { it.title == "Miete fällig: Coral Bay Cottage" })
    }

    @Test
    fun coldStartLocaleRefreshCoordinatorRefreshesPersistedRentRemindersWithoutInitializingViewerHost() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)
        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        val currentNowMs = System.currentTimeMillis()
        val expiryMs = currentNowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val agniAccount = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val legacyAccount = "legacy_flat_account"

        val agniLease = RentLeaseRecord(
            id = "lease-cold-agni",
            rentBoxName = "Harbor Loft",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = expiryMs,
            cycleDurationDays = 7,
            amountLinden = 1200,
        )
        val legacyLease = RentLeaseRecord(
            id = "lease-cold-legacy",
            rentBoxName = "Legacy Cabin",
            gridScope = "",
            expiryTimeUtcMs = expiryMs,
            cycleDurationDays = 7,
            amountLinden = 800,
        )
        val _ = isolatedStore.upsert(agniAccount, agniLease)
        val _ = isolatedStore.upsert(legacyAccount, legacyLease)

        for (lease in listOf(agniLease, legacyLease)) {
            val draft = EventCalendarIntents.fromRentLease(lease, context = app)
            val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
            val _ = EventReminderScheduler.scheduleMultiStageReminders(
                context = app,
                draft = draft,
                leadTimesMinutes = lease.normalizedLeadTimesMinutes(),
                seriesId = seriesId,
                recurrenceIntervalMs = lease.cycleDurationMs,
                nowMs = currentNowMs,
            )
        }
        assertEquals(6, EventReminderStore.loadAll(app).size)

        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        LocaleRefreshCoordinator.refresh(jaContext)

        assertNull("Cold-start locale refresh must not initialize ViewerHost", app.hostOrNull)

        val refreshed = EventReminderStore.loadAll(app)
        assertEquals(6, refreshed.size)
        val agniSeriesId = EventCalendarIntents.rentLeaseSeriesId(agniLease.id, agniLease.gridScope)
        val legacySeriesId = EventCalendarIntents.rentLeaseSeriesId(legacyLease.id, legacyLease.gridScope)
        val agniReminders = refreshed.filter { it.seriesId == agniSeriesId }
        val legacyReminders = refreshed.filter { it.seriesId == legacySeriesId }
        assertEquals(3, agniReminders.size)
        assertEquals(3, legacyReminders.size)
        assertTrue(agniReminders.all { it.title == "賃料期限: Harbor Loft" })
        assertTrue(agniReminders.all { it.description.contains("賃料: L$1,200") })
        assertTrue(legacyReminders.all { it.title == "賃料期限: Legacy Cabin" })
        assertTrue(legacyReminders.all { it.description.contains("賃料: L$800") })

        for (reminder in refreshed) {
            val lookupIntent = Intent(app, EventReminderReceiver::class.java).apply {
                action = EventReminderReceiver.ACTION_FIRE_REMINDER
                data = EventReminderScheduler.reminderIntentUri(reminder.id)
            }
            val registeredPi = PendingIntent.getBroadcast(
                app,
                EventReminderScheduler.alarmRequestCode(reminder),
                lookupIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            assertNotNull(registeredPi)
            val expectedTitle = if (reminder.seriesId == agniSeriesId) {
                "賃料期限: Harbor Loft"
            } else {
                "賃料期限: Legacy Cabin"
            }
            assertEquals(
                expectedTitle,
                shadowOf(registeredPi!!).savedIntent.getStringExtra(EventReminderReceiver.EXTRA_EVENT_TITLE),
            )
        }
    }

    @Test
    fun bindAccountReconnectRefreshesPersistedRentReminderLocale() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)
        val accountKey = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"

        val initialController = LandWatchdogController(
            context = app,
            store = isolatedStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        initialController.bindAccount(accountKey, "secondlife_agni")

        val expiryMs = nowMs + 7L * RentLeaseRecord.MS_PER_DAY
        val lease = RentLeaseRecord(
            id = "lease-reconnect",
            rentBoxName = "Coral Bay Cottage",
            parcelName = "Coral Parcel",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = expiryMs,
            cycleDurationDays = 7,
            amountLinden = 1500,
        )
        val _ = initialController.saveManualLease(lease)
        val beforeReconnect = EventReminderStore.loadAll(app)
        assertEquals(3, beforeReconnect.size)
        assertTrue(beforeReconnect.all { it.title == "Rent Due: Coral Bay Cottage" })
        initialController.reset()

        val deContext = AppLocaleController.createTargetLocaleContext(app, "de")
        val reconnectedController = LandWatchdogController(
            context = deContext,
            store = isolatedStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        reconnectedController.bindAccount(accountKey, "secondlife_agni")
        assertTrue("bindAccount must not eagerly hydrate leases at startup", reconnectedController.leases.value.isEmpty())

        reconnectedController.scheduleLocaleReconciliation()
        assertEquals(1, reconnectedController.leases.value.size)
        val afterReconnect = EventReminderStore.loadAll(app)
        assertEquals(3, afterReconnect.size)
        assertTrue(afterReconnect.all { it.title == "Miete fällig: Coral Bay Cottage" })
        assertTrue(afterReconnect.all { it.description.contains("Miete: L$1.500") })
        for (reminder in afterReconnect) {
            val lookupIntent = Intent(app, EventReminderReceiver::class.java).apply {
                action = EventReminderReceiver.ACTION_FIRE_REMINDER
                data = EventReminderScheduler.reminderIntentUri(reminder.id)
            }
            val registeredPi = PendingIntent.getBroadcast(
                app,
                EventReminderScheduler.alarmRequestCode(reminder),
                lookupIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            assertNotNull(registeredPi)
            assertEquals(
                "Miete fällig: Coral Bay Cottage",
                shadowOf(registeredPi!!).savedIntent.getStringExtra(EventReminderReceiver.EXTRA_EVENT_TITLE),
            )
        }
    }

    @Test
    fun bindIsLazyHydratesOnPanelOrPaymentAndDehydratesOnAggressiveTrim() {
        val accountKey = "secondlife_agni/alice.resident"
        val isolatedStore = RentLeaseStore(File(app.cacheDir, "lazy_trim_watchdog_${System.nanoTime()}").apply { mkdirs() })
        val rentalBoxId = UUID.randomUUID()
        val persistedLease = RentLeaseRecord(
            id = "lease_lazy_1",
            rentBoxId = rentalBoxId,
            rentBoxName = "Bayside Rental Box",
            parcelName = "Sunset Loft",
            regionName = "Bayside",
            slurl = "secondlife://Bayside/100/100/25",
            gridScope = "secondlife_agni",
            amountLinden = 500,
            cycleDurationDays = 7,
            expiryTimeUtcMs = nowMs + 7L * RentLeaseRecord.MS_PER_DAY,
            createdAtUtcMs = nowMs - 1_000L,
            updatedAtUtcMs = nowMs - 1_000L,
        )
        val _ = isolatedStore.upsert(accountKey, persistedLease)

        var scheduleCalls = 0
        var localeUpdateCalls = 0
        val lazyController = LandWatchdogController(
            context = app,
            store = isolatedStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
            scheduleLeaseAlarms = { _, _, _, _, _, _ -> scheduleCalls++ },
            cancelLeaseAlarms = { _, _, _ -> },
            updateLeaseAlarmsLocale = { _, _, _, _ -> localeUpdateCalls++ },
        )

        // bindAccount stays lazy: no disk read and no alarm scheduling/locale updates at startup.
        lazyController.bindAccount(accountKey, "secondlife_agni")
        assertTrue(lazyController.leases.value.isEmpty())
        assertEquals(0, scheduleCalls)
        assertEquals(0, localeUpdateCalls)

        // Opening LandWatchdogPanel hydrates persisted leases.
        lazyController.onPanelOpened()
        assertEquals(1, lazyController.leases.value.size)
        assertEquals("Sunset Loft", lazyController.leases.value.first().parcelName)

        // AGGRESSIVE trim while panel is open preserves leases.
        lazyController.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, lazyController.leases.value.size)

        // Closing panel + AGGRESSIVE trim dehydrates leases without deleting disk file.
        lazyController.onPanelClosed()
        lazyController.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(lazyController.leases.value.isEmpty())
        assertEquals(1, isolatedStore.loadAll(accountKey).size)

        // Confirmed outgoing object payment hydrates on demand and extends the matching lease.
        val paymentNotice = PaymentNotice(
            id = 77L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = rentalBoxId,
            targetName = "Bayside Rental Box",
            isResident = false,
            amount = 500,
            timestampMs = nowMs,
        )
        val _ = lazyController.onConfirmedOutgoingObjectPayment(accountKey, paymentNotice)
        assertEquals(1, lazyController.leases.value.size)
        assertTrue(lazyController.leases.value.first().expiryTimeUtcMs > persistedLease.expiryTimeUtcMs)
        assertTrue(scheduleCalls > 0)

        // scheduleLocaleReconciliation updates localized reminders asynchronously.
        val callsBeforeLocale = localeUpdateCalls
        lazyController.scheduleLocaleReconciliation(app)
        assertTrue(localeUpdateCalls > callsBeforeLocale)
    }

    @Test
    fun tenantLeaseReconcilesIncomingPaymentsWithoutAdvancingUnderpaymentsAndSchedulesRenewalAndGraceAlarms() {
        val tenantRoot = File(app.cacheDir, "tenant_reconcile_${System.nanoTime()}").apply { val _ = mkdirs() }
        val tenantStore = TenantLeaseStore(tenantRoot)
        val controller = LandWatchdogController(
            context = app,
            store = store,
            tenantStore = tenantStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        val accountKey = "secondlife_agni_${AccountKey.of("secondlife_agni", "landlord.resident")}"
        controller.bindAccount(accountKey, "secondlife_agni")

        val tenantId = UUID.randomUUID()
        val initialPaidThrough = nowMs + 5L * RentLeaseRecord.MS_PER_DAY
        val saved = controller.saveTenantLease(
            TenantLeaseRecord(
                id = "tenant-harbor",
                tenantId = tenantId,
                tenantName = "Maya Resident",
                parcelName = "Harbor Loft",
                regionName = "Blake Sea",
                slurl = "https://maps.secondlife.com/secondlife/Blake%20Sea/128/64/25",
                rentAmountLinden = 500,
                billingCycleDays = 7,
                paidThroughUtcMs = initialPaidThrough,
                gracePeriodDays = 3,
                primCap = 300,
                gridScope = "secondlife_agni",
            ),
        )
        assertEquals(1, controller.tenantLeases.value.size)

        // Renewal alarms (48h, 24h, 2h) + grace-period expiry alarms (24h, 2h before grace ends) are scheduled
        val renewalSeriesId = EventCalendarIntents.tenantLeaseRenewalSeriesId(saved.id, saved.gridScope)
        val graceSeriesId = EventCalendarIntents.tenantLeaseGraceSeriesId(saved.id, saved.gridScope)
        val initialReminders = EventReminderStore.loadAll(app)
        assertEquals(3, initialReminders.count { it.seriesId == renewalSeriesId })
        assertEquals(2, initialReminders.count { it.seriesId == graceSeriesId })

        // Underpayment must NOT advance paidThroughUtcMs
        val underpayNotice = PaymentNotice(
            id = 201L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = tenantId,
            targetName = "Maya Resident",
            isResident = true,
            amount = 250,
            timestampMs = nowMs + 10_000L,
        )
        val underpayOutcome = controller.onIncomingPayment(accountKey, underpayNotice)
        assertTrue(underpayOutcome is TenantPaymentReconciliationOutcome.Underpaid)
        assertEquals(initialPaidThrough, controller.tenantLeases.value.single().paidThroughUtcMs)
        assertNull(controller.tenantLeases.value.single().lastPaymentUtcMs)

        // Multi-cycle payment (L$1000 = 2 cycles of L$500) advances paidThroughUtcMs by 14 days
        val doublePayNotice = underpayNotice.copy(
            id = 202L,
            amount = 1000,
            timestampMs = nowMs + 20_000L,
        )
        val advanceOutcome = controller.onIncomingPayment(accountKey, doublePayNotice)
        assertTrue(advanceOutcome is TenantPaymentReconciliationOutcome.AdvancedTenantLease)
        val advanced = (advanceOutcome as TenantPaymentReconciliationOutcome.AdvancedTenantLease)
        assertEquals(2, advanced.cyclesAdded)
        val expectedPaidThrough = initialPaidThrough + 14L * RentLeaseRecord.MS_PER_DAY
        assertEquals(expectedPaidThrough, advanced.lease.paidThroughUtcMs)
        assertEquals(nowMs + 20_000L, advanced.lease.lastPaymentUtcMs)

        // Rescheduled reminders point to the new paid-through and grace-expiry timestamps
        val updatedReminders = EventReminderStore.loadAll(app)
        assertTrue(updatedReminders.filter { it.seriesId == renewalSeriesId }.all { it.startTimeUtcMs == expectedPaidThrough })
        assertTrue(
            updatedReminders.filter { it.seriesId == graceSeriesId }
                .all { it.startTimeUtcMs == expectedPaidThrough + 3L * RentLeaseRecord.MS_PER_DAY },
        )

        // Deleting the tenant lease removes disk persistence and cancels both renewal and grace alarms
        controller.deleteTenantLease(saved.id)
        assertTrue(controller.tenantLeases.value.isEmpty())
        assertTrue(tenantStore.loadAll(accountKey).isEmpty())
        assertTrue(EventReminderStore.loadAll(app).none { it.seriesId == renewalSeriesId || it.seriesId == graceSeriesId })
    }

    @Test
    fun tenantPaymentReconciliationDisambiguatesMultiParcelTenantByNoteAndAmount() {
        val tenantRoot = File(app.cacheDir, "tenant_multi_parcel_${System.nanoTime()}").apply { val _ = mkdirs() }
        val tenantStore = TenantLeaseStore(tenantRoot)
        val controller = LandWatchdogController(
            context = app,
            store = store,
            tenantStore = tenantStore,
            scope = testScope,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { nowMs },
        )
        val accountKey = "secondlife_agni_${AccountKey.of("secondlife_agni", "landlord.resident")}"
        controller.bindAccount(accountKey, "secondlife_agni")

        val tenantId = UUID.randomUUID()
        val paidThrough = nowMs + 4L * RentLeaseRecord.MS_PER_DAY
        val _ = controller.saveTenantLease(
            TenantLeaseRecord(
                id = "parcel-loft",
                tenantId = tenantId,
                tenantName = "Maya Resident",
                parcelName = "Harbor Loft",
                regionName = "Blake Sea",
                rentAmountLinden = 500,
                billingCycleDays = 7,
                paidThroughUtcMs = paidThrough,
                gridScope = "secondlife_agni",
            ),
        )
        val _ = controller.saveTenantLease(
            TenantLeaseRecord(
                id = "parcel-shop",
                tenantId = tenantId,
                tenantName = "Maya Resident",
                parcelName = "Skyline Shop",
                regionName = "Caledon",
                rentAmountLinden = 900,
                billingCycleDays = 7,
                paidThroughUtcMs = paidThrough,
                gridScope = "secondlife_agni",
            ),
        )

        val shopPayment = PaymentNotice(
            id = 301L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = tenantId,
            targetName = "Maya Resident",
            isResident = true,
            amount = 900,
            description = "Rent for Skyline Shop",
            timestampMs = nowMs + 5_000L,
        )
        val outcome = controller.onIncomingPayment(accountKey, shopPayment)
        assertTrue(outcome is TenantPaymentReconciliationOutcome.AdvancedTenantLease)
        assertEquals("parcel-shop", (outcome as TenantPaymentReconciliationOutcome.AdvancedTenantLease).lease.id)
        val loft = controller.tenantLeases.value.first { it.id == "parcel-loft" }
        val shop = controller.tenantLeases.value.first { it.id == "parcel-shop" }
        assertEquals(paidThrough, loft.paidThroughUtcMs)
        assertEquals(paidThrough + 7L * RentLeaseRecord.MS_PER_DAY, shop.paidThroughUtcMs)

        // clearAccount removes persisted tenant leases and cancels alarms
        controller.clearAccount(accountKey)
        assertTrue(controller.tenantLeases.value.isEmpty())
        assertTrue(tenantStore.loadAll(accountKey).isEmpty())
    }
}
