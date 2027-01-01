package app.linkpoint.wear

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.wear.ui.WEAR_SNAPSHOT_AGING_MAX_AGE_MS
import app.linkpoint.wear.ui.WEAR_SNAPSHOT_FRESH_MAX_AGE_MS
import app.linkpoint.wear.ui.WearSnapshotFreshnessTier
import app.linkpoint.wear.ui.evaluateWearSnapshotFreshness
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WearSnapshotFreshnessTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `updatedAtMs at or below zero maps to EMPTY with zero age`() {
        val zero = evaluateWearSnapshotFreshness(updatedAtMs = 0L, nowMs = 1_000_000L)
        assertEquals(WearSnapshotFreshnessTier.EMPTY, zero.tier)
        assertEquals(0L, zero.ageMs)

        val negative = evaluateWearSnapshotFreshness(updatedAtMs = -500L, nowMs = 1_000_000L)
        assertEquals(WearSnapshotFreshnessTier.EMPTY, negative.tier)
        assertEquals(0L, negative.ageMs)
    }

    @Test
    fun `age from zero through 60s maps to FRESH including clock skew clamping`() {
        val now = 1_000_000L

        // Future timestamp (clock skew) clamps to 0ms FRESH.
        val future = evaluateWearSnapshotFreshness(updatedAtMs = now + 5_000L, nowMs = now)
        assertEquals(WearSnapshotFreshnessTier.FRESH, future.tier)
        assertEquals(0L, future.ageMs)

        val exactNow = evaluateWearSnapshotFreshness(updatedAtMs = now, nowMs = now)
        assertEquals(WearSnapshotFreshnessTier.FRESH, exactNow.tier)
        assertEquals(0L, exactNow.ageMs)

        val atBoundary = evaluateWearSnapshotFreshness(
            updatedAtMs = now - WEAR_SNAPSHOT_FRESH_MAX_AGE_MS,
            nowMs = now,
        )
        assertEquals(WearSnapshotFreshnessTier.FRESH, atBoundary.tier)
        assertEquals(WEAR_SNAPSHOT_FRESH_MAX_AGE_MS, atBoundary.ageMs)
    }

    @Test
    fun `age from 60001ms through 300000ms maps to AGING`() {
        val now = 1_000_000L

        val justPastFresh = evaluateWearSnapshotFreshness(
            updatedAtMs = now - (WEAR_SNAPSHOT_FRESH_MAX_AGE_MS + 1L),
            nowMs = now,
        )
        assertEquals(WearSnapshotFreshnessTier.AGING, justPastFresh.tier)
        assertEquals(WEAR_SNAPSHOT_FRESH_MAX_AGE_MS + 1L, justPastFresh.ageMs)

        val atAgingBoundary = evaluateWearSnapshotFreshness(
            updatedAtMs = now - WEAR_SNAPSHOT_AGING_MAX_AGE_MS,
            nowMs = now,
        )
        assertEquals(WearSnapshotFreshnessTier.AGING, atAgingBoundary.tier)
        assertEquals(WEAR_SNAPSHOT_AGING_MAX_AGE_MS, atAgingBoundary.ageMs)
    }

    @Test
    fun `age strictly greater than 300000ms maps to STALE`() {
        val now = 10_000_000L

        val justPastAging = evaluateWearSnapshotFreshness(
            updatedAtMs = now - (WEAR_SNAPSHOT_AGING_MAX_AGE_MS + 1L),
            nowMs = now,
        )
        assertEquals(WearSnapshotFreshnessTier.STALE, justPastAging.tier)
        assertEquals(WEAR_SNAPSHOT_AGING_MAX_AGE_MS + 1L, justPastAging.ageMs)

        val veryOld = evaluateWearSnapshotFreshness(
            updatedAtMs = now - 3_600_000L,
            nowMs = now,
        )
        assertEquals(WearSnapshotFreshnessTier.STALE, veryOld.tier)
        assertEquals(3_600_000L, veryOld.ageMs)
    }
}
