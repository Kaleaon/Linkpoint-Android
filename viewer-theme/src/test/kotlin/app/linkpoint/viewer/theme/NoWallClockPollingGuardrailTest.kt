package app.linkpoint.viewer.theme

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:viewer-theme` JVM unit tests from introducing wall-clock polling
 * loops, standalone `Thread.sleep()` calls, local polling helpers, tight `System.nanoTime()`
 * microbenchmark assertions, or unratcheted real-dispatcher timing waits.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noViewerThemeUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-theme")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("viewer-theme", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :viewer-theme unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noViewerThemeUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-theme")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("viewer-theme", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :viewer-theme unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }
}
