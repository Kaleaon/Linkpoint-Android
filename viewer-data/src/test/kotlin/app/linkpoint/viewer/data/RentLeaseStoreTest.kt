package app.linkpoint.viewer.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.AccountKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RentLeaseStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var store: RentLeaseStore

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "rent_leases").deleteRecursively()
        store = RentLeaseStore(app.filesDir)
    }

    @After
    fun tearDown() {
        File(app.filesDir, "rent_leases").deleteRecursively()
    }

    @Test
    fun persistsLeasesPerGridAndPerAccountWithIsolation() {
        val leaseA = RentLeaseRecord(
            id = "lease-a",
            rentBoxId = UUID.randomUUID(),
            rentBoxName = "Harbor Loft Box",
            parcelName = "Harbor Loft",
            slurl = "https://maps.secondlife.com/secondlife/Harbor/120/60/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_000_000_000L,
            cycleDurationDays = 7,
            amountLinden = 500,
        )
        val leaseB = leaseA.copy(
            id = "lease-b",
            rentBoxName = "Alt Skybox",
            gridScope = "osgrid_org",
        )

        val accountA = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val accountB = "osgrid_org_${AccountKey.of("osgrid_org", "bob.resident")}"

        val _ = store.upsert(accountA, leaseA)
        val _ = store.upsert(accountB, leaseB)

        val reloaded = RentLeaseStore(app.filesDir)
        val loadedA = reloaded.loadAll(accountA)
        val loadedB = reloaded.loadAll(accountB)
        assertEquals(listOf(leaseA), loadedA)
        assertEquals(listOf(leaseB), loadedB)

        // Updating an existing lease replaces by id
        val updatedA = leaseA.copy(expiryTimeUtcMs = 1_800_604_800_000L, amountLinden = 1000)
        val _ = reloaded.upsert(accountA, updatedA)
        assertEquals(listOf(updatedA), reloaded.loadAll(accountA))

        // Deleting removes only the target lease
        val _ = reloaded.delete(accountA, "lease-a")
        assertTrue(reloaded.loadAll(accountA).isEmpty())
        assertEquals(listOf(leaseB), reloaded.loadAll(accountB))

        // clearGrid wipes only the specified grid
        reloaded.clearGrid("osgrid_org")
        assertTrue(reloaded.loadAll(accountB).isEmpty())
    }

    @Test
    fun nilRentBoxIdIsNotPersistedAsABox() {
        val lease = RentLeaseRecord(
            id = "lease-nil-box",
            rentBoxId = UUID.fromString("00000000-0000-0000-0000-000000000000"),
            rentBoxName = "Nil Box",
            parcelName = "Nil Parcel",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_000_000_000L,
        )
        val account = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val _ = store.upsert(account, lease)
        val loaded = RentLeaseStore(app.filesDir).loadAll(account).single()
        assertNull(loaded.rentBoxId)
        assertEquals(lease.copy(rentBoxId = null), loaded)
    }

    @Test
    fun reportsPerGridLegacyAndTotalBytesOnDiskAccurately() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)

        assertEquals(0L, isolatedStore.totalBytesOnDisk())
        assertTrue(isolatedStore.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, isolatedStore.sharedLegacyBytesOnDisk())

        val leaseAgni = RentLeaseRecord(
            id = "lease-agni",
            rentBoxName = "Agni Loft",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_000_000_000L,
        )
        val leaseOsgrid = leaseAgni.copy(id = "lease-osgrid", rentBoxName = "OSGrid Skybox", gridScope = "osgrid_org")
        val leaseLegacy = leaseAgni.copy(id = "lease-legacy", rentBoxName = "Legacy Box", gridScope = "")

        val agniAccount = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val osgridAccount = "osgrid_org_${AccountKey.of("osgrid_org", "bob.resident")}"
        val legacyAccount = "legacy_flat_account"

        val _ = isolatedStore.upsert(agniAccount, leaseAgni)
        val _ = isolatedStore.upsert(osgridAccount, leaseOsgrid)
        val _ = isolatedStore.upsert(legacyAccount, leaseLegacy)

        val agniBytes = File(isolatedStore.dirForAccount(agniAccount), RentLeaseStore.LEASES_FILENAME).length()
        val osgridBytes = File(isolatedStore.dirForAccount(osgridAccount), RentLeaseStore.LEASES_FILENAME).length()
        val legacyBytes = File(isolatedStore.dirForAccount(legacyAccount), RentLeaseStore.LEASES_FILENAME).length()

        assertTrue(agniBytes > 0L)
        assertTrue(osgridBytes > 0L)
        assertTrue(legacyBytes > 0L)

        val perGrid = isolatedStore.perGridBytesOnDisk()
        assertEquals(mapOf("secondlife_agni" to agniBytes, "osgrid_org" to osgridBytes), perGrid)
        assertEquals(legacyBytes, isolatedStore.sharedLegacyBytesOnDisk())
        assertEquals(agniBytes + osgridBytes + legacyBytes, isolatedStore.totalBytesOnDisk())

        isolatedStore.clearGrid("osgrid_org")
        assertEquals(mapOf("secondlife_agni" to agniBytes), isolatedStore.perGridBytesOnDisk())
        assertEquals(legacyBytes, isolatedStore.sharedLegacyBytesOnDisk())
        assertEquals(agniBytes + legacyBytes, isolatedStore.totalBytesOnDisk())

        isolatedStore.clear(legacyAccount)
        assertEquals(0L, isolatedStore.sharedLegacyBytesOnDisk())
        assertEquals(agniBytes, isolatedStore.totalBytesOnDisk())
    }

    @Test
    fun loadAllPersistedReadsAcrossCanonicalGridsAndLegacyDirectories() {
        val isolatedRoot = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME)
        val _ = isolatedRoot.deleteRecursively()
        val isolatedStore = RentLeaseStore(isolatedRoot)

        assertTrue(isolatedStore.loadAllPersisted().isEmpty())

        val leaseLegacy = RentLeaseRecord(
            id = "lease-legacy",
            rentBoxName = "Legacy Box",
            gridScope = "",
            expiryTimeUtcMs = 1_800_100_000_000L,
        )
        val leaseAgni = RentLeaseRecord(
            id = "lease-agni",
            rentBoxName = "Agni Loft",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_200_000_000L,
        )
        val leaseOsgrid = RentLeaseRecord(
            id = "lease-osgrid",
            rentBoxName = "OSGrid Skybox",
            gridScope = "osgrid_org",
            expiryTimeUtcMs = 1_800_300_000_000L,
        )

        val agniAccount = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val osgridAccount = "osgrid_org_${AccountKey.of("osgrid_org", "bob.resident")}"
        val legacyAccount = "legacy_flat_account"

        val _ = isolatedStore.upsert(osgridAccount, leaseOsgrid)
        val _ = isolatedStore.upsert(agniAccount, leaseAgni)
        val _ = isolatedStore.upsert(legacyAccount, leaseLegacy)

        assertEquals(
            listOf(leaseLegacy, leaseAgni, leaseOsgrid),
            isolatedStore.loadAllPersisted(),
        )

        isolatedStore.clearGrid("osgrid_org")
        assertEquals(
            listOf(leaseLegacy, leaseAgni),
            isolatedStore.loadAllPersisted(),
        )

        isolatedStore.clear(legacyAccount)
        assertEquals(
            listOf(leaseAgni),
            isolatedStore.loadAllPersisted(),
        )
    }
}
