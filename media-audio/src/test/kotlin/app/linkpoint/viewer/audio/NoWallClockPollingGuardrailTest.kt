package app.linkpoint.viewer.audio

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:media-audio` JVM unit tests from introducing wall-clock polling
 * loops, standalone `Thread.sleep()` calls, local polling helpers, tight `System.nanoTime()`
 * microbenchmark assertions, or unratcheted real-dispatcher timing waits.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noMediaAudioUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("media-audio")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("media-audio", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :media-audio unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noMediaAudioUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("media-audio")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("media-audio", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :media-audio unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }
}
