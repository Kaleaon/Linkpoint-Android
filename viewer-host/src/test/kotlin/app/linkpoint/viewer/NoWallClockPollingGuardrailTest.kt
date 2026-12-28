package app.linkpoint.viewer

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:viewer-host` JVM unit tests from introducing wall-clock polling
 * loops, standalone `Thread.sleep()` calls, local polling helpers, tight `System.nanoTime()`
 * microbenchmark assertions, or unratcheted real-dispatcher timing waits.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noViewerHostUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-host")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("viewer-host", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :viewer-host unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noViewerHostUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-host")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("viewer-host", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :viewer-host unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }
}
