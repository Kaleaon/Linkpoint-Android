package app.linkpoint.viewer.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FriendAvailabilityStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var store: FriendAvailabilityStore

    private val alice = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val bob = UUID.fromString("22222222-2222-2222-2222-222222222222")

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        store = FriendAvailabilityStore(app)
        store.clearAll()
    }

    @Test
    fun persistsPerGridBucketsWithoutMixingSecondLifeAndOpenSim() {
        val slGrid = "login.agni.lindenlab.com"
        val osGrid = "osgrid.org:8002"
        val t1 = Instant.parse("2026-02-10T19:00:00Z").toEpochMilli()
        val t2 = Instant.parse("2026-02-11T04:00:00Z").toEpochMilli()

        val _ = store.recordOnlineTransitions(slGrid, listOf(alice, bob), t1)
        val _ = store.recordOnlineTransitions(osGrid, listOf(alice), t2)

        // Reload via a fresh store instance backed by the same app-private SharedPreferences
        val reloaded = FriendAvailabilityStore(ApplicationProvider.getApplicationContext<Application>())
        val slProfiles = reloaded.loadForGrid(slGrid)
        val osProfiles = reloaded.loadForGrid(osGrid)

        assertEquals(setOf(alice, bob), slProfiles.keys)
        assertEquals(setOf(alice), osProfiles.keys)
        assertEquals(t1, slProfiles[alice]?.lastSeenUtcMs)
        assertEquals(t2, osProfiles[alice]?.lastSeenUtcMs)
        assertEquals(1, slProfiles[bob]?.sessionCount)
    }

    @Test
    fun clearGridAndClearAllRemoveStoredBucketsImmediately() {
        val slGrid = "login.agni.lindenlab.com"
        val osGrid = "grid.kitely.com:8002"
        val ts = Instant.parse("2026-02-10T19:00:00Z").toEpochMilli()

        val _ = store.recordOnlineTransitions(slGrid, listOf(alice), ts)
        val _ = store.recordOnlineTransitions(osGrid, listOf(bob), ts)

        store.clearGrid(slGrid)
        assertTrue(store.loadForGrid(slGrid).isEmpty())
        assertEquals(setOf(bob), store.loadForGrid(osGrid).keys)

        store.clearAll()
        assertTrue(store.loadForGrid(osGrid).isEmpty())
    }
}
