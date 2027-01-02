package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FriendAvailabilityPresenceIntegrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun prefKeyRegistryIncludesFriendPresenceHistoryEnabled() {
        val entry = PrefsKeyRegistry.EXACT_KEYS.firstOrNull { it.key == Prefs.KEY_FRIEND_PRESENCE_HISTORY_ENABLED }
        assertNotNull(entry)
        assertEquals(SettingsCategory.SOCIAL_AO, entry?.category)
        assertEquals(PrefValueType.BOOLEAN, entry?.valueType)
    }

    @Test
    fun recordingRespectsOptOutAndClearRemovesAllStoredBuckets() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val grid = "login.agni.lindenlab.com"
            val friendA = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
            val friendB = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")
            val ts = Instant.parse("2026-03-01T21:00:00Z").toEpochMilli()

            host.clearFriendPresenceHistory()
            host.setFriendPresenceHistoryEnabled(true)
            assertTrue(host.friendPresenceHistoryEnabled.value)

            val revBefore = host.friendAvailabilityRevision.value
            host.recordFriendPresenceOnline(
                friendIds = listOf(friendA),
                gridScope = grid,
                timestampMs = ts,
            )
            val loaded = host.loadFriendAvailabilityForGrid(grid)
            assertEquals(setOf(friendA), loaded.keys)
            assertTrue(host.friendAvailabilityRevision.value > revBefore)

            // Disabling presence history immediately clears stored buckets and suppresses new writes.
            host.setFriendPresenceHistoryEnabled(false)
            assertFalse(host.friendPresenceHistoryEnabled.value)
            assertTrue(host.loadFriendAvailabilityForGrid(grid).isEmpty())

            host.recordFriendPresenceOnline(
                friendIds = listOf(friendB),
                gridScope = grid,
                timestampMs = ts + 60_000L,
            )
            assertTrue(host.loadFriendAvailabilityForGrid(grid).isEmpty())
        } finally {
            host.close()
        }
    }
}
