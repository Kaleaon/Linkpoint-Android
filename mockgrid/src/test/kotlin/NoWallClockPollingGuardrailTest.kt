import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing `:mockgrid` unit tests from introducing wall-clock polling loops
 * or local `eventually` / `waitUntil` / `waitFor` / `awaitUntil` polling helpers.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noMockGridUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("mockgrid")
        val violations = WallClockPollingScanner.scanDirectory(testRoot)

        assertTrue(
            "Wall-clock polling patterns found in :mockgrid unit tests. " +
                "Use EventDrivenTestHarness helpers instead:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsWaitUntilAndWallClockPollingLoopsInMockGridModule() {
        val sample =
            """
            class BadMockGridTest {
                private suspend fun waitUntil(pred: () -> Boolean) {
                    val end = System.currentTimeMillis() + 2_000L
                    while (System.currentTimeMillis() < end) {
                        if (pred()) return
                        delay(10)
                    }
                }
                fun badNanoSleep() {
                    val deadline = System.nanoTime() + 1_000_000L
                    while (System.nanoTime() < deadline) {
                        Thread.sleep(5)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("BadMockGridTest.kt", sample)
        assertEquals(3, violations.size)
        assertTrue(violations.any { it.reason.contains("Local polling helper") })
        assertEquals(2, violations.count { it.reason.contains("Wall-clock polling loop") })
    }
}
