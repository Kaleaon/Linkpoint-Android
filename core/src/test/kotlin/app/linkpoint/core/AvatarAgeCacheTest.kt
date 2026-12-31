package app.linkpoint.core

import app.linkpoint.core.model.NearbyAvatar
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AvatarAgeCacheTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val june15UtcMs: Long = LocalDate.of(2026, 6, 15)
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli() + 12 * 3_600_000L

    private fun nearby(id: UUID, distance: Double): NearbyAvatar = NearbyAvatar(
        id = id,
        name = "Resident",
        x = 128,
        y = 128,
        z = 25,
        distance = distance,
    )

    @Test
    fun parseBornOnToAgeDaysHandlesSlMmDdYyyyIsoDatesAndTimestamps() {
        assertEquals(0, AvatarAgeCache.parseBornOnToAgeDays("06/15/2026", june15UtcMs))
        assertEquals(3, AvatarAgeCache.parseBornOnToAgeDays("6/12/2026", june15UtcMs))
        assertEquals(30, AvatarAgeCache.parseBornOnToAgeDays("2026-05-16", june15UtcMs))
        assertEquals(30, AvatarAgeCache.parseBornOnToAgeDays("2026/05/16", june15UtcMs))
        assertEquals(5, AvatarAgeCache.parseBornOnToAgeDays("2026-06-10T14:30:00Z", june15UtcMs))
        assertEquals(5, AvatarAgeCache.parseBornOnToAgeDays("2026-06-10 14:30:00", june15UtcMs))
    }

    @Test
    fun parseBornOnToAgeDaysRejectsBlankFutureOrMalformedDates() {
        assertNull(AvatarAgeCache.parseBornOnToAgeDays("", june15UtcMs))
        assertNull(AvatarAgeCache.parseBornOnToAgeDays("   ", june15UtcMs))
        assertNull(AvatarAgeCache.parseBornOnToAgeDays("2026-06-20", june15UtcMs))
        assertNull(AvatarAgeCache.parseBornOnToAgeDays("02/30/2026", june15UtcMs))
        assertNull(AvatarAgeCache.parseBornOnToAgeDays("not-a-date", june15UtcMs))
    }

    @Test
    fun deduplicatesRequestsPrioritizesChatRangeAndThrottlesConcurrency() = runTest {
        val requestedOrder = mutableListOf<UUID>()
        val gates = mutableMapOf<UUID, CompletableDeferred<String?>>()
        val resolved = mutableListOf<Pair<UUID, Int>>()

        val cache = AvatarAgeCache(
            maxConcurrentRequests = 1,
            requestSpacingMs = 250L,
            requestTimeoutMs = 5_000L,
            clock = { june15UtcMs + testScheduler.currentTime },
        )

        val farId = UUID.fromString("00000000-0000-0000-0000-000000000010")
        val chatId = UUID.fromString("00000000-0000-0000-0000-000000000011")
        val midId = UUID.fromString("00000000-0000-0000-0000-000000000012")

        val fetch: suspend (UUID) -> String? = { id ->
            requestedOrder += id
            gates.getOrPut(id) { CompletableDeferred() }.await()
        }
        val onResolved: (UUID, Int) -> Unit = { id, days -> resolved += id to days }

        // Enqueue together: chat-range avatar (12m) should be dispatched first
        cache.enqueue(
            avatars = listOf(
                nearby(farId, 95.0),
                nearby(chatId, 12.0),
                nearby(midId, 40.0),
                nearby(chatId, 12.0), // duplicate
            ),
            scope = backgroundScope,
            fetchBornOn = fetch,
            onResolved = onResolved,
        )
        runCurrent()

        // Only 1 concurrent request allowed, and chatId wins priority
        assertEquals(listOf(chatId), requestedOrder)

        // Complete chatId
        val _ = gates[chatId]!!.complete("06/12/2026")
        runCurrent()
        assertEquals(3, cache.getAgeDays(chatId))
        assertEquals(listOf(chatId to 3), resolved)

        // Next request waits for spacing (250ms)
        assertEquals(1, requestedOrder.size)
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(listOf(chatId, midId), requestedOrder)

        // Complete midId and farId
        val _ = gates[midId]!!.complete("2026-06-01")
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(listOf(chatId, midId, farId), requestedOrder)
        val _ = gates[farId]!!.complete("06/15/2020")
        runCurrent()

        assertEquals(14, cache.getAgeDays(midId))
        assertTrue((cache.getAgeDays(farId) ?: 0) > 2000)

        // Re-enqueuing already-cached avatars should not trigger any new fetches
        cache.enqueue(
            avatars = listOf(nearby(chatId, 10.0), nearby(midId, 30.0)),
            scope = backgroundScope,
            fetchBornOn = fetch,
            onResolved = onResolved,
        )
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(3, requestedOrder.size)
    }

    @Test
    fun negativeCachesTimeoutsAndRetriesAfterBackoff() = runTest {
        var attempts = 0
        val id = UUID.fromString("00000000-0000-0000-0000-000000000020")

        val cache = AvatarAgeCache(
            maxConcurrentRequests = 1,
            requestSpacingMs = 50L,
            requestTimeoutMs = 1_000L,
            negativeCacheBackoffMs = 60_000L,
            clock = { june15UtcMs + testScheduler.currentTime },
        )

        val fetch: suspend (UUID) -> String? = {
            attempts++
            if (attempts == 1) null else "06/10/2026"
        }

        cache.enqueue(listOf(nearby(id, 10.0)), backgroundScope, fetch) { _, _ -> }
        runCurrent()
        assertEquals(1, attempts)
        assertNull(cache.getAgeDays(id))

        // Within backoff window: re-enqueue does not refetch
        advanceTimeBy(30_000L)
        cache.enqueue(listOf(nearby(id, 10.0)), backgroundScope, fetch) { _, _ -> }
        runCurrent()
        assertEquals(1, attempts)

        // After backoff expires: retry succeeds and caches age
        advanceTimeBy(31_000L)
        cache.enqueue(listOf(nearby(id, 10.0)), backgroundScope, fetch) { _, _ -> }
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(5, cache.getAgeDays(id))
    }

    @Test
    fun evictsOldestEntryWhenMaxEntriesExceededAndClearDropsState() = runTest {
        val cache = AvatarAgeCache(
            maxEntries = 2,
            clock = { june15UtcMs },
        )

        val id1 = UUID.fromString("00000000-0000-0000-0000-000000000031")
        val id2 = UUID.fromString("00000000-0000-0000-0000-000000000032")
        val id3 = UUID.fromString("00000000-0000-0000-0000-000000000033")

        val _ = cache.recordBornOn(id1, "06/14/2026")
        val _ = cache.recordBornOn(id2, "06/13/2026")
        assertEquals(1, cache.getAgeDays(id1))
        assertEquals(2, cache.getAgeDays(id2))

        // Adding 3rd entry evicts least-recently-used (id1)
        val _ = cache.recordBornOn(id3, "06/12/2026")
        assertNull(cache.getAgeDays(id1))
        assertEquals(2, cache.getAgeDays(id2))
        assertEquals(3, cache.getAgeDays(id3))

        cache.clear()
        assertNull(cache.getAgeDays(id2))
        assertNull(cache.getAgeDays(id3))
    }
}
