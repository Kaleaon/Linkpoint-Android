package app.linkpoint.viewer.data

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.AccountKey
import app.linkpoint.viewer.TestLinkpointApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RentLeaseStoreTest {

    private lateinit var app: TestLinkpointApp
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
}
