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
class TenantLeaseStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var store: TenantLeaseStore

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val _ = File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME).deleteRecursively()
        store = TenantLeaseStore(File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME))
    }

    @After
    fun tearDown() {
        val _ = File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME).deleteRecursively()
    }

    @Test
    fun persistsTenantLeasesPerGridAndPerAccountWithIsolation() {
        val tenantUuid = UUID.randomUUID()
        val parcelUuid = UUID.randomUUID()
        val leaseA = TenantLeaseRecord(
            id = "tenant-a",
            tenantId = tenantUuid,
            tenantName = "Maya Resident",
            parcelId = parcelUuid,
            parcelName = "Coral Cove Beach",
            regionName = "Blake Sea",
            localX = 128,
            localY = 64,
            localZ = 22,
            slurl = "https://maps.secondlife.com/secondlife/Blake%20Sea/128/64/22",
            rentAmountLinden = 750,
            billingCycleDays = 7,
            paidThroughUtcMs = 1_800_604_800_000L,
            gracePeriodDays = 3,
            primCap = 350,
            lastPaymentUtcMs = 1_800_000_000_000L,
            gridScope = "secondlife_agni",
        )
        val leaseB = leaseA.copy(
            id = "tenant-b",
            tenantName = "Owen Resident",
            gridScope = "osgrid_org",
            primCap = null,
        )

        val accountA = "secondlife_agni_${AccountKey.of("secondlife_agni", "landlord.a")}"
        val accountB = "osgrid_org_${AccountKey.of("osgrid_org", "landlord.b")}"

        val _ = store.upsert(accountA, leaseA)
        val _ = store.upsert(accountB, leaseB)

        val reloaded = TenantLeaseStore(File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME))
        assertEquals(listOf(leaseA), reloaded.loadAll(accountA))
        assertEquals(listOf(leaseB), reloaded.loadAll(accountB))
        assertEquals(listOf(leaseA, leaseB), reloaded.loadAllPersisted())

        // Upsert updates existing tenant lease in place
        val updatedA = leaseA.copy(
            paidThroughUtcMs = 1_801_209_600_000L,
            primCap = 400,
        )
        val _ = reloaded.upsert(accountA, updatedA)
        assertEquals(listOf(updatedA), reloaded.loadAll(accountA))

        // Delete removes only the target tenant lease
        val _ = reloaded.delete(accountA, "tenant-a")
        assertTrue(reloaded.loadAll(accountA).isEmpty())
        assertEquals(listOf(leaseB), reloaded.loadAll(accountB))

        // clearGrid removes only the target grid
        reloaded.clearGrid("osgrid_org")
        assertTrue(reloaded.loadAll(accountB).isEmpty())
    }

    @Test
    fun nilUuidsAndNonPositivePrimCapAreNormalizedOnPersist() {
        val nilUuid = UUID(0L, 0L)
        val lease = TenantLeaseRecord(
            id = "tenant-nil",
            tenantId = nilUuid,
            tenantName = "Nil Tenant",
            parcelId = nilUuid,
            parcelName = "Harbor Loft",
            rentAmountLinden = 500,
            billingCycleDays = 7,
            paidThroughUtcMs = 1_800_604_800_000L,
            gracePeriodDays = 2,
            primCap = 0,
            gridScope = "secondlife_agni",
        )
        val account = "secondlife_agni_${AccountKey.of("secondlife_agni", "landlord.a")}"
        val _ = store.upsert(account, lease)

        val loaded = TenantLeaseStore(File(app.filesDir, TenantLeaseStore.DIRECTORY_NAME))
            .loadAll(account)
            .single()
        assertNull(loaded.tenantId)
        assertNull(loaded.parcelId)
        assertNull(loaded.primCap)
    }

    @Test
    fun statusAtEvaluatesActiveExpiringGracePeriodAndOverdueAccurately() {
        val paidThrough = 1_800_000_000_000L
        val lease = TenantLeaseRecord(
            id = "tenant-status",
            tenantName = "Status Tenant",
            rentAmountLinden = 500,
            billingCycleDays = 7,
            paidThroughUtcMs = paidThrough,
            gracePeriodDays = 3,
        )

        assertEquals(TenantLeaseStatus.ACTIVE, lease.statusAt(paidThrough - 48L * 60L * 60_000L))
        assertEquals(TenantLeaseStatus.EXPIRING_SOON, lease.statusAt(paidThrough - 12L * 60L * 60_000L))
        assertEquals(TenantLeaseStatus.GRACE_PERIOD, lease.statusAt(paidThrough + 24L * 60L * 60_000L))
        assertEquals(TenantLeaseStatus.OVERDUE, lease.statusAt(paidThrough + 4L * RentLeaseRecord.MS_PER_DAY))

        val noGrace = lease.copy(gracePeriodDays = 0)
        assertEquals(TenantLeaseStatus.OVERDUE, noGrace.statusAt(paidThrough + 1_000L))
    }

    @Test
    fun reportsBytesOnDiskAndReclaimsInactiveAccountsFirst() {
        val agniAccount = "secondlife_agni_${AccountKey.of("secondlife_agni", "alice.resident")}"
        val osgridAccount = "osgrid_org_${AccountKey.of("osgrid_org", "bob.resident")}"

        val leaseAgni = TenantLeaseRecord(
            id = "tenant-agni",
            tenantName = "Agni Tenant",
            rentAmountLinden = 600,
            paidThroughUtcMs = 1_800_000_000_000L,
            gridScope = "secondlife_agni",
        )
        val leaseOsgrid = leaseAgni.copy(
            id = "tenant-osgrid",
            tenantName = "OSGrid Tenant",
            gridScope = "osgrid_org",
        )

        val _ = store.upsert(agniAccount, leaseAgni)
        val _ = store.upsert(osgridAccount, leaseOsgrid)

        val agniBytes = File(store.dirForAccount(agniAccount), TenantLeaseStore.TENANTS_FILENAME).length()
        val osgridBytes = File(store.dirForAccount(osgridAccount), TenantLeaseStore.TENANTS_FILENAME).length()
        assertTrue(agniBytes > 0L)
        assertTrue(osgridBytes > 0L)
        assertEquals(mapOf("secondlife_agni" to agniBytes, "osgrid_org" to osgridBytes), store.perGridBytesOnDisk())
        assertEquals(agniBytes + osgridBytes, store.totalBytesOnDisk())

        // Reclaiming enough for one file while protecting agniAccount evicts osgridAccount first
        val purge = store.reclaimBytes(bytesToFree = osgridBytes, activeAccountScope = agniAccount)
        assertTrue(purge.bytesFreed >= osgridBytes)
        assertTrue(store.loadAll(osgridAccount).isEmpty())
        assertEquals(listOf(leaseAgni), store.loadAll(agniAccount))

        store.clear(agniAccount)
        assertEquals(0L, store.totalBytesOnDisk())
    }
}
