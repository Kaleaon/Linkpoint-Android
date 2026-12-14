package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrail preventing non-live `:core` tests from reintroducing wall-clock polling loops
 * or local `eventually` / `waitUntil` / `waitFor` / `awaitUntil` polling helpers.
 *
 * Delegates scanning to the shared [WallClockPollingScanner] in `:core` `testFixtures`.
 */
class NoWallClockPollingGuardrailTest {

    @Test
    fun noNonLiveCoreTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("core")
        val violations = WallClockPollingScanner.scanDirectory(testRoot)

        assertTrue(
            "Wall-clock polling patterns found in non-live :core tests. " +
                "Use EventDrivenTestHarness helpers instead:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun rejectsLocalEventuallyAndWaitUntilHelpers() {
        val sample =
            """
            package app.linkpoint.core
            class SampleTest {
                private suspend fun <T> eventually(timeoutMs: Long = 5000, check: () -> T?): T {
                    TODO()
                }
                private suspend fun waitUntil(pred: () -> Boolean) {
                    TODO()
                }
                private fun waitFor(pred: () -> Boolean) {
                    TODO()
                }
                private suspend fun awaitUntil(pred: () -> Boolean) {
                    TODO()
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("SampleTest.kt", sample)
        assertEquals(4, violations.size)
        assertTrue(violations.all { it.reason.contains("Local polling helper") })
    }

    @Test
    fun rejectsWallClockDelayAndSleepPollingLoops() {
        val sample =
            """
            package app.linkpoint.core
            class SampleLoopTest {
                suspend fun badDelayLoop() {
                    val end = System.currentTimeMillis() + 5_000
                    while (System.currentTimeMillis() < end) {
                        if (ready) break
                        delay(25)
                    }
                }
                fun badNanoSleepLoop() {
                    val deadline = System.nanoTime() + 1_000_000L
                    while (System.nanoTime() < deadline) {
                        Thread.sleep(10)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("SampleLoopTest.kt", sample)
        assertEquals(2, violations.size)
        assertTrue(violations.all { it.reason.contains("Wall-clock polling loop") })
    }

    @Test
    fun acceptsLegitimateTimingAssertionsAndBlockingSocketLoops() {
        val sample =
            """
            package app.linkpoint.core
            class LegitTest {
                fun timingAssertion() {
                    val start = System.currentTimeMillis()
                    doWork()
                    val elapsed = System.currentTimeMillis() - start
                    assertTrue(elapsed < 5_000L)
                }
                fun blockingSocketReceiveLoop() {
                    val deadline = System.currentTimeMillis() + 5_000L
                    while (System.currentTimeMillis() < deadline) {
                        socket.receive(packet)
                    }
                }
                fun resendUnackedForLoop() {
                    val now = System.currentTimeMillis()
                    for ((seq, entry) in unacked) {
                        if (now - entry.lastSentAt < 400) continue
                        socket.send(entry.packet)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("LegitTest.kt", sample)
        assertTrue("Legitimate timing/socket patterns must not be flagged: $violations", violations.isEmpty())
    }
}
