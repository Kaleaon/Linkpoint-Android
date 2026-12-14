package app.linkpoint.viewer

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:app` JVM unit tests from introducing wall-clock polling loops
 * or local `eventually` / `waitUntil` / `waitFor` / `awaitUntil` polling helpers.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noAppUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("app")
        val violations = WallClockPollingScanner.scanDirectory(testRoot)

        assertTrue(
            "Wall-clock polling patterns found in :app unit tests. " +
                "Use EventDrivenTestHarness helpers or executor barriers instead:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsWaitUntilAndWallClockPollingLoopsInAppModule() {
        val sample =
            """
            package app.linkpoint.viewer
            class BadAppTest {
                private fun waitUntil(pred: () -> Boolean) {
                    val end = System.currentTimeMillis() + 2_000L
                    while (System.currentTimeMillis() < end) {
                        if (pred()) return
                        Thread.sleep(10)
                    }
                }
                suspend fun badNanoDelay() {
                    val deadline = System.nanoTime() + 1_000_000L
                    while (System.nanoTime() < deadline) {
                        delay(5)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("BadAppTest.kt", sample)
        assertEquals(3, violations.size)
        assertTrue(violations.any { it.reason.contains("Local polling helper") })
        assertEquals(2, violations.count { it.reason.contains("Wall-clock polling loop") })
    }
}
