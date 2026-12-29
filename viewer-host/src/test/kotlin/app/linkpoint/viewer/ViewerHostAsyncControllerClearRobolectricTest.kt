package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagStore
import app.linkpoint.viewer.data.InventorySmartCollectionFilterSpec
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlin.coroutines.CoroutineContext

/**
 * Behavioral Robolectric tests verifying that [ViewerHost.deleteCustomGrid] and
 * [ViewerHost.removeSavedAccount] await disk deletion across all four async controllers
 * ([HopItineraryController], [ShoppingWishlistController], [LindenLedgerController], and
 * [app.linkpoint.viewer.land.LandWatchdogController]) on a gated I/O dispatcher before
 * publishing `caches.overview()`.
 */
@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostAsyncControllerClearRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()
    private val createdExecutors = mutableListOf<ExecutorService>()

    @Before
    fun setUp() {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        for (executor in createdExecutors) {
            val _ = executor.shutdownNow()
        }
        createdExecutors.clear()
    }

    private class GatedIoDispatcher(
        private val executor: ExecutorService,
    ) : CoroutineDispatcher() {
        @Volatile
        private var gate: CountDownLatch? = null

        @Volatile
        private var firstDispatchObserved: CountDownLatch? = null

        fun pauseNextDispatches(): Pair<CountDownLatch, CountDownLatch> {
            val observed = CountDownLatch(1)
            val release = CountDownLatch(1)
            firstDispatchObserved = observed
            gate = release
            return observed to release
        }

        fun releaseGate() {
            gate?.countDown()
            gate = null
            firstDispatchObserved = null
        }

        fun drain() {
            val drained = CountDownLatch(1)
            executor.execute { drained.countDown() }
            assertTrue("Timed out draining gated I/O dispatcher", drained.await(5, TimeUnit.SECONDS))
        }

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val activeGate = gate
            val observed = firstDispatchObserved
            executor.execute {
                observed?.countDown()
                if (activeGate != null) {
                    val _ = activeGate.await(5, TimeUnit.SECONDS)
                }
                block.run()
            }
        }
    }

    private fun createGatedDispatcher(): GatedIoDispatcher {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "gated-controller-clear-io")
        }
        val _ = createdExecutors.add(executor)
        return GatedIoDispatcher(executor)
    }

    private fun createHost(
        app: Application,
        prefsName: String,
        persistenceIoDispatcher: CoroutineDispatcher,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_$prefsName") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        return ViewerHost(
            app = app,
            prefs = prefs,
            persistenceIoDispatcher = persistenceIoDispatcher,
        ).also { createdHosts.add(it) }
    }

    @Test
    fun deleteCustomGridAwaitsAsyncControllerClearsBeforePublishingCacheOverview() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "hop_itineraries").deleteRecursively()
        File(app.filesDir, "shopping_wishlist").deleteRecursively()
        File(app.filesDir, "linden_ledger").deleteRecursively()
        File(app.filesDir, "rent_leases").deleteRecursively()
        File(app.filesDir, InventorySmartCollectionStore.DIRECTORY_NAME).deleteRecursively()
        File(app.filesDir, InventoryItemTagStore.DIRECTORY_NAME).deleteRecursively()

        val gatedDispatcher = createGatedDispatcher()
        val host = createHost(app, "async_clear_grid_${UUID.randomUUID()}", gatedDispatcher)
        gatedDispatcher.drain()

        val customGrid = Grid(
            key = "craft_test_grid",
            label = "Craft Test Grid",
            loginUrl = "https://craft-test.example.org/login/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        val gridCacheKey = GridCacheKey.fromGrid(customGrid)
        val accountScope = host.prefs.canonicalAccountScope(customGrid.key, "Aria Craft")

        // Seed all four stores on disk for the custom grid.
        host.hopItineraryStore.save(
            accountScope,
            HopItinerarySnapshot(
                itineraries = listOf(
                    HopItinerary(
                        id = "tour-1",
                        name = "Custom Grid Tour",
                        stops = listOf(HopItineraryStop(id = "stop-1", title = "Plaza", regionName = "CraftPlaza")),
                    ),
                ),
            ),
        )
        val wishlistStore = ShoppingWishlistStore(app)
        wishlistStore.save(
            accountScope,
            ShoppingWishlistSnapshot(
                items = listOf(
                    ShoppingWishlistItem(
                        id = "wish-1",
                        title = "Craft Jacket",
                        creatorName = "Builder",
                        priceLinden = 150,
                        storeSlurl = "secondlife://CraftPlaza/128/128/25",
                        regionName = "CraftPlaza",
                    ),
                ),
            ),
        )
        val _ = host.lindenLedgerStore.upsert(
            accountScope,
            LindenLedgerRecord.fromPaymentNotice(
                recordKey = "rec_1",
                notice = PaymentNotice(
                    id = 1L,
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = UUID.randomUUID(),
                    targetName = "Craft Vendor",
                    isResident = false,
                    amount = 150,
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        val _ = host.rentLeaseStore.upsert(
            accountScope,
            RentLeaseRecord(
                id = "lease-1",
                rentBoxName = "Craft Parcel Box",
                gridScope = gridCacheKey,
                expiryTimeUtcMs = 1_900_000_000_000L,
                cycleDurationDays = 7,
            ),
        )
        val _ = host.inventorySmartCollectionStore.addPreset(
            accountScope = accountScope,
            name = "Craft Preset",
            filterSpec = InventorySmartCollectionFilterSpec(demosOnly = true),
            id = "craft-preset",
        )
        val _ = host.inventoryItemTagStore.setEntry(
            accountScope = accountScope,
            targetId = UUID.randomUUID(),
            tags = listOf("craft"),
            colorLabel = InventoryColorLabel.BLUE,
        )

        val beforeOverview = host.caches.overview()
        val beforeGrid = beforeOverview.gridEntries.firstOrNull { it.gridKey == gridCacheKey }
        assertNotNull("Expected custom grid entry in cache overview before deletion", beforeGrid)
        assertTrue("Expected positive bytes before deletion", beforeGrid!!.bytesUsed > 0L)
        assertTrue(host.inventorySmartCollectionStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(host.inventoryItemTagStore.perGridBytesOnDisk().containsKey(gridCacheKey))

        // Block controller I/O clears while deleteCustomGrid runs, then release the gate.
        val (firstClearDispatched, releaseClearGate) = gatedDispatcher.pauseNextDispatches()
        try {
            host.deleteCustomGrid(customGrid.key)
            assertTrue(
                "Expected controller clear to be dispatched on persistenceIoDispatcher",
                firstClearDispatched.await(5, TimeUnit.SECONDS),
            )
            // Release blocked controller I/O; deleteCustomGrid must wait for all four clears before publishing.
            releaseClearGate.countDown()
            gatedDispatcher.releaseGate()
            runBlocking {
                withTimeout(10_000L) {
                    host.awaitGridCacheIdle()
                }
            }
        } finally {
            gatedDispatcher.releaseGate()
        }

        val publishedOverview = host.cacheOverview.value
        assertFalse(
            "Deleted custom grid must not appear as a ghost entry in published cache overview",
            publishedOverview.gridEntries.any { it.gridKey == gridCacheKey },
        )
        assertFalse(host.hopItineraryStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.lindenLedgerStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.rentLeaseStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.inventorySmartCollectionStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.inventoryItemTagStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(wishlistStore.load(accountScope).items.isEmpty())
        assertTrue(host.inventorySmartCollectionStore.load(accountScope).userPresets.isEmpty())
        assertTrue(host.inventoryItemTagStore.load(accountScope).entries.isEmpty())
    }

    @Test
    fun removeSavedAccountEvictsInMemorySynchronouslyAndAwaitsAsyncDiskDeletionBeforePublishingOverview() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "hop_itineraries").deleteRecursively()
        File(app.filesDir, "shopping_wishlist").deleteRecursively()
        File(app.filesDir, "linden_ledger").deleteRecursively()
        File(app.filesDir, "rent_leases").deleteRecursively()
        File(app.filesDir, InventorySmartCollectionStore.DIRECTORY_NAME).deleteRecursively()
        File(app.filesDir, InventoryItemTagStore.DIRECTORY_NAME).deleteRecursively()

        val gatedDispatcher = createGatedDispatcher()
        val host = createHost(app, "async_clear_account_${UUID.randomUUID()}", gatedDispatcher)
        gatedDispatcher.drain()

        val customGrid = Grid(
            key = "account_remove_grid",
            label = "Account Remove Grid",
            loginUrl = "https://account-remove.example.org/login/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        val gridCacheKey = GridCacheKey.fromGrid(customGrid)
        val profile = SavedAccountProfile(
            gridKey = customGrid.key,
            gridLabel = customGrid.label,
            residentName = "Bob Resident",
        )
        val _ = host.prefs.upsertSavedAccount(profile)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val accountScope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)

        // Seed disk + bind in-memory state across all four controllers.
        host.hopItineraryController.bindAccount(accountScope)
        val _ = host.hopItineraryController.createItinerary("Bob's Tour")
        host.shoppingWishlistController.bindAccount(accountScope)
        val _ = host.shoppingWishlistController.pinVendor(
            title = "Bob's Boots",
            creatorName = "Creator",
            priceLinden = 200,
            storeSlurl = "secondlife://Hub/10/20/30",
            regionName = "Hub",
        )
        host.lindenLedger.bindAccount(accountScope)
        host.lindenLedger.onSessionNoticesChanged(
            accountScope,
            listOf(
                PaymentNotice(
                    id = 42L,
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = UUID.randomUUID(),
                    targetName = "Hub Vendor",
                    isResident = false,
                    amount = 200,
                    timestampMs = 1_700_000_100_000L,
                ),
            ),
        )
        host.landWatchdog.bindAccount(accountScope, gridCacheKey)
        val _ = host.landWatchdog.saveManualLease(
            RentLeaseRecord(
                id = "lease-bob",
                rentBoxName = "Bob's Rental Box",
                gridScope = gridCacheKey,
                expiryTimeUtcMs = 1_900_000_000_000L,
                cycleDurationDays = 7,
            ),
        )
        host.inventoryOrganizationController.bindAccount(accountScope)
        val _ = host.inventoryOrganizationController.addSmartCollection(
            name = "Bob's Presets",
            filterSpec = InventorySmartCollectionFilterSpec(tagFilter = "bob"),
            id = "bob-preset",
        )
        host.inventoryOrganizationController.setItemTags(
            targetId = UUID.randomUUID(),
            tags = listOf("bob"),
            colorLabel = InventoryColorLabel.GREEN,
        )

        // Drain the single-threaded I/O executor so all initial writes finish deterministically.
        gatedDispatcher.drain()
        gatedDispatcher.drain()
        assertTrue(host.hopItineraryStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(host.lindenLedgerStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(host.rentLeaseStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(host.inventorySmartCollectionStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(host.inventoryItemTagStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(ShoppingWishlistStore(app).load(accountScope).items.isNotEmpty())

        // Pause controller I/O clears before calling removeSavedAccount.
        val (firstClearDispatched, releaseClearGate) = gatedDispatcher.pauseNextDispatches()
        val cleanupJob = try {
            host.removeSavedAccount(profile)

            // In-memory state must be evicted synchronously on the calling thread.
            assertTrue(host.lindenLedger.ledgerEntries.value.isEmpty())
            assertTrue(host.landWatchdog.leases.value.isEmpty())
            assertTrue(host.hopItineraryController.state.value.itineraries.isEmpty())
            assertTrue(host.shoppingWishlistController.state.value.items.isEmpty())
            assertTrue(host.inventoryOrganizationController.smartCollections.value.all { it.isStarter })
            assertTrue(host.inventoryOrganizationController.itemTags.value.isEmpty())

            val job = host.lastAccountCleanupJob
            assertNotNull(job)
            assertTrue(
                "Expected account clear to dispatch onto persistenceIoDispatcher",
                firstClearDispatched.await(5, TimeUnit.SECONDS),
            )
            // Cleanup job must still be active while controller disk deletion is blocked.
            assertTrue("lastAccountCleanupJob must await blocked controller disk deletion", job!!.isActive)

            releaseClearGate.countDown()
            gatedDispatcher.releaseGate()
            job
        } finally {
            gatedDispatcher.releaseGate()
        }

        runBlocking {
            withTimeout(10_000L) {
                cleanupJob.join()
            }
        }

        val publishedOverview = host.cacheOverview.value
        assertFalse(
            "Removed account's grid bytes must be cleared before cacheOverview is published",
            publishedOverview.gridEntries.any { it.gridKey == gridCacheKey },
        )
        assertFalse(host.hopItineraryStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.lindenLedgerStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.rentLeaseStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.inventorySmartCollectionStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertFalse(host.inventoryItemTagStore.perGridBytesOnDisk().containsKey(gridCacheKey))
        assertTrue(ShoppingWishlistStore(app).load(accountScope).items.isEmpty())
        assertTrue(host.inventorySmartCollectionStore.load(accountScope).userPresets.isEmpty())
        assertTrue(host.inventoryItemTagStore.load(accountScope).entries.isEmpty())
    }
}
