package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistTier
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RadarWatchlistFilterSortTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun watchlistFilterIsolatesFlaggedResidentsAndSortsByTierSeverityThenDistance() {
        val watchId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val hostileId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val banId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val innocentId = UUID.fromString("44444444-4444-4444-4444-444444444444")

        val avatars = listOf(
            NearbyAvatar(id = innocentId, name = "Friendly Neighbor", x = 128, y = 128, z = 25, distance = 2.0),
            NearbyAvatar(id = watchId, name = "Watch Target", x = 130, y = 128, z = 25, distance = 5.0),
            NearbyAvatar(id = hostileId, name = "Hostile Target", x = 140, y = 128, z = 25, distance = 15.0),
            NearbyAvatar(id = banId, name = "Ban Target", x = 160, y = 128, z = 25, distance = 35.0),
        )
        val watchlist = mapOf(
            watchId to SafetyWatchlistEntry(avatarId = watchId, displayName = "Watch Target", tier = SafetyWatchlistTier.WATCH, createdAtMs = 1_000L),
            hostileId to SafetyWatchlistEntry(avatarId = hostileId, displayName = "Hostile Target", tier = SafetyWatchlistTier.HOSTILE, createdAtMs = 1_000L),
            banId to SafetyWatchlistEntry(avatarId = banId, displayName = "Ban Target", tier = SafetyWatchlistTier.BAN_ON_SIGHT, createdAtMs = 1_000L),
        )

        val result = RadarFilterSortLogic.filterAndSortAvatars(
            avatars = avatars,
            query = "",
            filter = RadarAvatarFilter.WATCHLIST,
            sort = RadarAvatarSort.DISTANCE,
            friendIds = emptySet(),
            selfX = 128f,
            selfY = 128f,
            selfZ = 25f,
            hideNames = false,
            hideLocation = false,
            watchlistEntries = watchlist,
        )

        assertEquals(listOf(banId, hostileId, watchId), result.map { it.id })
    }

    @Test
    fun watchlistFilterFallsBackToAllWhenHideNamesIsActive() {
        assertEquals(
            RadarAvatarFilter.ALL,
            RadarFilterSortLogic.effectiveAvatarFilter(
                filter = RadarAvatarFilter.WATCHLIST,
                hideLocation = false,
                hideNames = true,
            ),
        )
    }
}
