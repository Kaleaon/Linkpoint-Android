package app.linkpoint.viewer.land

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.RentLeaseStore
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LandWatchdogControllerAsyncClearRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: Application
    private var nowMs: Long = 1_800_000_000_000L

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @Test
    fun clearAccountAndAwaitAndClearGridAndAwaitCancelAlarmsAndDeleteDiskOnIoDispatcher() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val store = RentLeaseStore(tempFolder.newFolder("rent_leases_async_clear"))
        val customGridKey = "custom-grid-9876543210fedcba"
        val accountA = "agni_${"1".repeat(64)}"
        val accountCustom = "${customGridKey}_${"2".repeat(64)}"
        val cancelledSeries = mutableListOf<String>()

        val controller = LandWatchdogController(
            context = app,
            store = store,
            scope = controllerScope,
            ioDispatcher = dispatcher,
            clock = { nowMs },
            scheduleLeaseAlarms = { _, _, _, _, _, _ -> },
            cancelLeaseAlarms = { _, seriesId, _ -> val _ = cancelledSeries.add(seriesId) },
        )

        val leaseA = RentLeaseRecord(
            id = "lease-await-a",
            rentBoxName = "Harbor Box",
            gridScope = "agni",
            expiryTimeUtcMs = nowMs + 7L * RentLeaseRecord.MS_PER_DAY,
            cycleDurationDays = 7,
        )
        val leaseCustom = RentLeaseRecord(
            id = "lease-await-custom",
            rentBoxName = "Custom Box",
            gridScope = customGridKey,
            expiryTimeUtcMs = nowMs + 7L * RentLeaseRecord.MS_PER_DAY,
            cycleDurationDays = 7,
        )

        controller.bindAccount(accountA, "agni")
        val _ = controller.saveManualLease(leaseA)
        controllerScope.advanceUntilIdle()
        assertEquals(1, store.loadAll(accountA).size)
        assertTrue(store.perGridBytesOnDisk().containsKey("agni"))

        var accountClearReturned = false
        val accountJob = launch {
            controller.clearAccountAndAwait(accountA)
            accountClearReturned = true
        }
        assertFalse(accountClearReturned)
        advanceUntilIdle()
        accountJob.join()
        assertTrue(accountClearReturned)
        assertTrue(controller.leases.value.isEmpty())
        assertTrue(store.loadAll(accountA).isEmpty())
        assertFalse(store.perGridBytesOnDisk().containsKey("agni"))
        assertEquals(
            listOf(EventCalendarIntents.rentLeaseSeriesId(leaseA.id, leaseA.gridScope)),
            cancelledSeries,
        )

        // Verify clearGridAndAwait deletes persisted grid lease files before returning.
        controller.bindAccount(accountCustom, customGridKey)
        val _ = controller.saveManualLease(leaseCustom)
        controllerScope.advanceUntilIdle()
        assertEquals(1, store.loadAll(accountCustom).size)
        assertTrue(store.perGridBytesOnDisk().containsKey(customGridKey))

        var gridClearReturned = false
        val gridJob = launch {
            controller.clearGridAndAwait(customGridKey)
            gridClearReturned = true
        }
        assertFalse(gridClearReturned)
        advanceUntilIdle()
        gridJob.join()
        assertTrue(gridClearReturned)
        assertTrue(controller.leases.value.isEmpty())
        assertTrue(store.loadAll(accountCustom).isEmpty())
        assertFalse(store.perGridBytesOnDisk().containsKey(customGridKey))
    }
}
