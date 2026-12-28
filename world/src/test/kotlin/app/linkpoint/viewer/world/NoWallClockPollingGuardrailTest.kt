package app.linkpoint.viewer.world

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:world` JVM unit tests from introducing wall-clock polling loops,
 * standalone `Thread.sleep()` calls, local polling helpers, tight `System.nanoTime()`
 * microbenchmark assertions, or unratcheted real-dispatcher timing waits.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noWorldUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("world")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("world", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :world unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noWorldUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("world")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("world", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :world unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }
}
