package app.linkpoint.viewer.ui

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:viewer-ui-state` JVM unit tests from introducing wall-clock
 * polling loops, standalone `Thread.sleep()` calls, local polling helpers, tight
 * `System.nanoTime()` microbenchmark assertions, or unratcheted real-dispatcher timing waits.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noViewerUiStateUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-ui-state")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("viewer-ui-state", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :viewer-ui-state unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noViewerUiStateUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-ui-state")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("viewer-ui-state", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :viewer-ui-state unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }
}
