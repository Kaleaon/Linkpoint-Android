package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Behavioral unit tests for [RegionSettlePolicy] verifying physical-device timeout retention,
 * software-emulator timeout scaling, active-progress continuation past 30 s, and early stall
 * detection after fixture framing.
 */
class RegionSettlePolicyTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun physicalDeviceRetainsDefaultTimeoutRegardlessOfTextureCount() {
        val zeroTex = RegionSettlePolicy.resolve(
            isSoftwareEmulator = false,
            expectedTextureCount = 0,
        )
        val soakRegionTex = RegionSettlePolicy.resolve(
            isSoftwareEmulator = false,
            expectedTextureCount = 28,
        )
        val largeRegionTex = RegionSettlePolicy.resolve(
            isSoftwareEmulator = false,
            expectedTextureCount = 64,
        )
        val customBase = RegionSettlePolicy.resolve(
            isSoftwareEmulator = false,
            expectedTextureCount = 28,
            baseTimeoutMs = 45_000L,
        )

        assertEquals(RegionSettlePolicy.DEFAULT_TIMEOUT_MS, zeroTex.effectiveTimeoutMs)
        assertEquals(RegionSettlePolicy.DEFAULT_TIMEOUT_MS, soakRegionTex.effectiveTimeoutMs)
        assertEquals(RegionSettlePolicy.DEFAULT_TIMEOUT_MS, largeRegionTex.effectiveTimeoutMs)
        assertEquals(45_000L, customBase.effectiveTimeoutMs)
        assertFalse(soakRegionTex.isSoftwareEmulator)
    }

    @Test
    fun softwareEmulatorScalesTimeoutByTextureCountUpToCeiling() {
        val zeroTex = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 0,
        )
        val smallRegion = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 10,
        )
        val soakRegion28 = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 28,
        )
        val cappedRegion = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 40,
        )
        val explicitHigherBase = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 28,
            baseTimeoutMs = 120_000L,
        )

        assertEquals(30_000L, zeroTex.effectiveTimeoutMs)
        assertEquals(50_000L, smallRegion.effectiveTimeoutMs)
        assertEquals(86_000L, soakRegion28.effectiveTimeoutMs)
        assertTrue(soakRegion28.effectiveTimeoutMs > RegionSettlePolicy.DEFAULT_TIMEOUT_MS)
        assertTrue(soakRegion28.effectiveTimeoutMs <= RegionSettlePolicy.SOFTWARE_EMULATOR_MAX_TIMEOUT_MS)
        assertEquals(RegionSettlePolicy.SOFTWARE_EMULATOR_MAX_TIMEOUT_MS, cappedRegion.effectiveTimeoutMs)
        assertEquals(120_000L, explicitHigherBase.effectiveTimeoutMs)
        assertTrue(soakRegion28.isSoftwareEmulator)
    }

    @Test
    fun softwareEmulatorContinuesPast30SecondsWhileAssetRequestsAdvance() {
        val config = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 28,
        )
        val startMs = 1_000_000L
        val tracker = RegionSettlePolicy.ProgressTracker(
            config = config,
            startTimeMs = startMs,
            trackAssetProgress = true,
        )

        // Frame fixture at 2s; then stream 28 textures at 1.5s each (total 44s > 30s).
        val framedEval = tracker.evaluate(
            nowMs = startMs + 2_000L,
            fixtureFramed = true,
            textureRequestCount = 1,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, framedEval.status)
        assertFalse(framedEval.shouldAbort)

        for (i in 2..28) {
            val nowMs = startMs + 2_000L + (i - 1) * 1_500L
            val eval = tracker.evaluate(
                nowMs = nowMs,
                fixtureFramed = true,
                textureRequestCount = i,
                meshRequestCount = 2,
            )
            assertEquals("Expected CONTINUE at texture $i (elapsed=${eval.elapsedMs}ms)", RegionSettlePolicy.Status.CONTINUE, eval.status)
            assertEquals(0L, eval.idleMs)
            assertFalse(eval.shouldAbort)
        }

        // Verify we progressed cleanly well past 30,000 ms (42,500 ms elapsed).
        val finalEval = tracker.evaluate(
            nowMs = startMs + 45_000L,
            fixtureFramed = true,
            textureRequestCount = 28,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, finalEval.status)
        assertEquals(45_000L, finalEval.elapsedMs)
        assertEquals(2_500L, finalEval.idleMs)
    }

    @Test
    fun detectsStallEarlyAfterFixtureFramingWhenRequestsStopGrowing() {
        val config = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 28,
        )
        val startMs = 5_000L
        val tracker = RegionSettlePolicy.ProgressTracker(
            config = config,
            startTimeMs = startMs,
            trackAssetProgress = true,
        )

        // Before framing: waiting 10s does not trigger stall.
        val preFrame = tracker.evaluate(
            nowMs = startMs + 10_000L,
            fixtureFramed = false,
            textureRequestCount = 0,
            meshRequestCount = 0,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, preFrame.status)
        assertEquals(0L, preFrame.idleMs)

        // Frame at +10s with 20 textures requested.
        val framed = tracker.evaluate(
            nowMs = startMs + 10_000L,
            fixtureFramed = true,
            textureRequestCount = 20,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, framed.status)

        // Advance one texture at +15s; stall timer resets.
        val progress = tracker.evaluate(
            nowMs = startMs + 15_000L,
            fixtureFramed = true,
            textureRequestCount = 21,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, progress.status)
        assertEquals(0L, progress.idleMs)

        // Still under 20s idle at +34,999ms (idle=19,999ms).
        val almostStalled = tracker.evaluate(
            nowMs = startMs + 34_999L,
            fixtureFramed = true,
            textureRequestCount = 21,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, almostStalled.status)
        assertEquals(19_999L, almostStalled.idleMs)

        // At +35,000ms (idle=20,000ms), aborts early with STALLED well before 86,000ms deadline.
        val stalled = tracker.evaluate(
            nowMs = startMs + 35_000L,
            fixtureFramed = true,
            textureRequestCount = 21,
            meshRequestCount = 2,
        )
        assertEquals(RegionSettlePolicy.Status.STALLED, stalled.status)
        assertTrue(stalled.shouldAbort)
        assertEquals(35_000L, stalled.elapsedMs)
        assertEquals(20_000L, stalled.idleMs)
    }

    @Test
    fun meshRequestGrowthResetsStallTimer() {
        val config = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 28,
        )
        val startMs = 10_000L
        val tracker = RegionSettlePolicy.ProgressTracker(
            config = config,
            startTimeMs = startMs,
            trackAssetProgress = true,
        )

        val _ = tracker.evaluate(startMs + 1_000L, fixtureFramed = true, textureRequestCount = 10, meshRequestCount = 1)
        val meshProgress = tracker.evaluate(startMs + 19_000L, fixtureFramed = true, textureRequestCount = 10, meshRequestCount = 2)
        assertEquals(RegionSettlePolicy.Status.CONTINUE, meshProgress.status)
        assertEquals(0L, meshProgress.idleMs)

        // 19s after mesh progress (38s elapsed) should still continue.
        val stillContinuing = tracker.evaluate(startMs + 38_000L, fixtureFramed = true, textureRequestCount = 10, meshRequestCount = 2)
        assertEquals(RegionSettlePolicy.Status.CONTINUE, stillContinuing.status)
        assertEquals(19_000L, stillContinuing.idleMs)
    }

    @Test
    fun skipsAssetStallChecksWhenTrackAssetProgressIsFalse() {
        val config = RegionSettlePolicy.resolve(
            isSoftwareEmulator = true,
            expectedTextureCount = 0,
        )
        val startMs = 20_000L
        val tracker = RegionSettlePolicy.ProgressTracker(
            config = config,
            startTimeMs = startMs,
            trackAssetProgress = false,
        )

        val after25s = tracker.evaluate(
            nowMs = startMs + 25_000L,
            fixtureFramed = true,
            textureRequestCount = 0,
            meshRequestCount = 0,
        )
        assertEquals(RegionSettlePolicy.Status.CONTINUE, after25s.status)
        assertEquals(0L, after25s.idleMs)

        val atDeadline = tracker.evaluate(
            nowMs = startMs + 30_000L,
            fixtureFramed = true,
            textureRequestCount = 0,
            meshRequestCount = 0,
        )
        assertEquals(RegionSettlePolicy.Status.TIMED_OUT, atDeadline.status)
        assertTrue(atDeadline.shouldAbort)
        assertEquals(30_000L, atDeadline.elapsedMs)
        assertEquals(0L, atDeadline.idleMs)
    }
}
