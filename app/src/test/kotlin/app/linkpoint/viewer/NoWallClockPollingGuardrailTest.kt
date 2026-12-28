package app.linkpoint.viewer

import app.linkpoint.core.WallClockPollingScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Static guardrail preventing `:app` JVM unit tests from introducing new wall-clock polling loops,
 * local `eventually` / `waitUntil` / `waitFor` / `awaitUntil` polling helpers, or tight
 * `System.nanoTime()` microbenchmark assertions.
 */
class NoWallClockPollingGuardrailTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun noAppUnitTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("app")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("app", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :app unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noAppUnitTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("app")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :app unit tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsAllPollingFormsAndTightNanoTimeBenchmarksInAppModule() {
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
                suspend fun badBalancedAndMultilineWhile() {
                    val deadline = System.nanoTime() + 1_000_000L
                    while (
                        (counter.get() < 3) &&
                        System.nanoTime() < deadline
                    ) {
                        delay(5)
                    }
                }
                suspend fun badRepeatAndWithTimeout() {
                    repeat(50) {
                        if (ready) return@repeat
                        delay(10)
                    }
                    withTimeout(1_000L) {
                        while (busy) kotlinx.coroutines.delay(5L)
                    }
                }
                fun badMicrobenchmark() {
                    val startNs = System.nanoTime()
                    renderFrame()
                    val medianMs = (System.nanoTime() - startNs) / 1_000_000.0
                    assertTrue("frame too slow", medianMs < 0.5)
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("BadAppTest.kt", sample)
        assertEquals(6, violations.size)
        assertEquals(1, violations.count { it.reason.contains("Local polling helper") })
        assertEquals(2, violations.count { it.reason.contains("Wall-clock polling loop") })
        assertEquals(1, violations.count { it.reason.contains("repeat() polling loop") })
        assertEquals(1, violations.count { it.reason.contains("withTimeout() while-delay") })
        assertEquals(1, violations.count { it.reason.contains("Tight System.nanoTime()") })
    }

    @Test
    fun scannerAllowsBlockingSocketsCoarseElapsedChecksAndNonPollingRepeatsInAppModule() {
        val sample =
            """
            package app.linkpoint.viewer
            class GoodAppTest {
                fun coarseElapsedCheck() {
                    val start = System.currentTimeMillis()
                    doWork()
                    val elapsed = System.currentTimeMillis() - start
                    assertTrue(elapsed < 5_000L)
                }
                fun blockingSocketLoop() {
                    val end = System.currentTimeMillis() + 2_000L
                    while (System.currentTimeMillis() < end) {
                        socket.receive(packet)
                    }
                }
                suspend fun nonPollingRepeat() {
                    repeat(10) {
                        emitEvent()
                        delay(5)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("GoodAppTest.kt", sample)
        assertTrue("Expected zero false positives: $violations", violations.isEmpty())
    }

    @Test
    fun scannerRejectsCountDownLatchPollingLoopsAndAllowsSingleCallLatchWaitInAppModule() {
        val badSample =
            """
            package app.linkpoint.viewer
            import java.util.concurrent.CountDownLatch
            import java.util.concurrent.TimeUnit
            class BadAppLatchPollingTest {
                fun wallClockLatchPolling(latch: CountDownLatch) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!ready && System.nanoTime() < deadline) {
                        val _ = latch.await(50, TimeUnit.MILLISECONDS)
                    }
                }
                fun counterLatchPolling(latch: CountDownLatch) {
                    var retries = 0
                    while (!ready && retries < 10) {
                        val _ = latch.await(25L, TimeUnit.MILLISECONDS)
                        retries++
                    }
                }
            }
            """.trimIndent()

        val badViolations = WallClockPollingScanner.scanSource("BadAppLatchPollingTest.kt", badSample)
        assertEquals("Expected 2 latch polling violations: $badViolations", 2, badViolations.size)
        assertEquals(1, badViolations.count { it.reason.contains("Wall-clock polling loop") })
        assertEquals(1, badViolations.count { it.reason.contains("Counter-bounded polling loop") })

        val goodSample =
            """
            package app.linkpoint.viewer
            import java.util.concurrent.CountDownLatch
            import java.util.concurrent.TimeUnit
            class GoodAppLatchWaitTest {
                fun directLatchAwait(latch: CountDownLatch) {
                    assertTrue(latch.await(5, TimeUnit.SECONDS))
                }
            }
            """.trimIndent()

        val goodViolations = WallClockPollingScanner.scanSource("GoodAppLatchWaitTest.kt", goodSample)
        assertTrue("Single-call latch.await must not be flagged: $goodViolations", goodViolations.isEmpty())
    }

    @Test
    fun scannerRejectsStandaloneThreadSleepAndDeduplicatesPollingLoopsInAppModule() {
        val sample =
            """
            package app.linkpoint.viewer
            class AppSleepTest {
                fun standalone() {
                    Thread.sleep(10L)
                }
                fun loopSleepNotDoubleCounted() {
                    val end = System.currentTimeMillis() + 1_000L
                    while (System.currentTimeMillis() < end) {
                        Thread.sleep(10L)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("AppSleepTest.kt", sample)
        assertEquals("Expected 1 standalone sleep + 1 polling loop: $violations", 2, violations.size)
        assertEquals(1, violations.count { it.reason == "Standalone Thread.sleep() call" })
        assertEquals(1, violations.count { it.reason.contains("Wall-clock polling loop") })
    }

    @Test
    fun ratchetBaselineEnforcesStandaloneThreadSleepDownwardOnlyInAppModule() {
        val testRoot = tempFolder.newFolder("app-standalone-sleep-test")
        val pkgDir = testRoot.resolve("app/linkpoint/viewer").apply { val _ = mkdirs() }
        val sleepFile = pkgDir.resolve("LegacyAppSleepTest.kt")
        sleepFile.writeText(
            """
            package app.linkpoint.viewer
            class LegacyAppSleepTest {
                fun legacy() {
                    Thread.sleep(10L)
                }
            }
            """.trimIndent(),
        )

        val baseline = tempFolder.newFile("app-baseline.txt")
        baseline.writeText("# empty\n")
        val unlistedErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("app", testRoot, baseline)
        assertEquals(1, unlistedErrors.size)
        assertTrue(unlistedErrors.single().contains("Unlisted file"))
        assertTrue(unlistedErrors.single().contains("CountDownLatch"))
        assertTrue(unlistedErrors.single().contains("runTest"))

        baseline.writeText("app/src/test/kotlin/app/linkpoint/viewer/LegacyAppSleepTest.kt 1\n")
        assertTrue(
            "Exact baseline match must pass",
            WallClockPollingScanner.verifyModuleAgainstBaseline("app", testRoot, baseline).isEmpty(),
        )

        baseline.writeText("app/src/test/kotlin/app/linkpoint/viewer/LegacyAppSleepTest.kt 2\n")
        val staleErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("app", testRoot, baseline)
        assertEquals(1, staleErrors.size)
        assertTrue(staleErrors.single().contains("Stale baseline entry"))
    }

    @Test
    fun realDispatcherScannerDetectsShortDelaysAndUnguardedHasAnyWithoutRunTestFalsePositives() {
        val badSample =
            """
            package app.linkpoint.viewer
            class BadRealDispatcherAppTest {
                fun badDelayRace() = runBlocking {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    delay(120L)
                    scope.cancel()
                }
                fun badUnguardedHasAny() {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    assertTrue("queued", fetcher.hasAny(id))
                    scope.cancel()
                }
            }
            """.trimIndent()

        val badViolations = WallClockPollingScanner.scanRealDispatcherSource("BadRealDispatcherAppTest.kt", badSample)
        assertEquals("Expected 2 dispatchers + 1 short delay + 1 unguarded hasAny: $badViolations", 4, badViolations.size)
        assertEquals(2, badViolations.count { it.reason.contains("Real coroutine dispatcher") })
        assertEquals(1, badViolations.count { it.reason.contains("Short real-time delay()") })
        assertEquals(1, badViolations.count { it.reason.contains("Unguarded fetcher.hasAny()") })

        val goodSample =
            """
            package app.linkpoint.viewer
            class GoodRunTestAppSuite {
                fun virtualTimeTest() = runTest {
                    delay(80L)
                    advanceTimeBy(160L)
                    runCurrent()
                }
            }
            """.trimIndent()

        val goodViolations = WallClockPollingScanner.scanRealDispatcherSource("GoodRunTestAppSuite.kt", goodSample)
        assertTrue("runTest suites must not trigger real-dispatcher violations: $goodViolations", goodViolations.isEmpty())

        val gatedHasAnySample =
            """
            package app.linkpoint.viewer
            class GatedHasAnyAppTest {
                fun gatedFetch() {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    val gate = CompletableDeferred<HttpResponse>()
                    assertTrue("queued", fetcher.hasAny(id))
                    gate.cancel()
                    scope.cancel()
                }
            }
            """.trimIndent()

        val gatedViolations = WallClockPollingScanner.scanRealDispatcherSource("GatedHasAnyAppTest.kt", gatedHasAnySample)
        assertEquals(1, gatedViolations.size)
        assertEquals(0, gatedViolations.count { it.reason.contains("Unguarded fetcher.hasAny()") })
    }

    @Test
    fun realDispatcherRatchetBaselineEnforcesDownwardOnlyInAppModule() {
        val testRoot = tempFolder.newFolder("app-real-dispatcher-test")
        val pkgDir = testRoot.resolve("app/linkpoint/viewer").apply { val _ = mkdirs() }
        val legacyFile = pkgDir.resolve("LegacyRealDispatcherAppTest.kt")
        legacyFile.writeText(
            """
            package app.linkpoint.viewer
            class LegacyRealDispatcherAppTest {
                fun legacy() = runBlocking {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    delay(100L)
                    scope.cancel()
                }
            }
            """.trimIndent(),
        )

        val baseline = tempFolder.newFile("app-real-dispatcher-baseline.txt")
        baseline.writeText("# empty\n")
        val unlistedErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, baseline)
        assertEquals(1, unlistedErrors.size)
        assertTrue(unlistedErrors.single().contains("Unlisted file"))
        assertTrue(unlistedErrors.single().contains("runTest"))
        assertTrue(unlistedErrors.single().contains("EventDrivenTestHarness"))

        baseline.writeText("app/src/test/kotlin/app/linkpoint/viewer/LegacyRealDispatcherAppTest.kt 2\n")
        assertTrue(
            "Exact baseline match must pass",
            WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, baseline).isEmpty(),
        )

        baseline.writeText("app/src/test/kotlin/app/linkpoint/viewer/LegacyRealDispatcherAppTest.kt 3\n")
        val staleErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, baseline)
        assertEquals(1, staleErrors.size)
        assertTrue(staleErrors.single().contains("Stale baseline entry"))

        baseline.writeText("app/src/test/kotlin/app/linkpoint/viewer/LegacyRealDispatcherAppTest.kt 1\n")
        val increasedErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, baseline)
        assertEquals(1, increasedErrors.size)
        assertTrue(increasedErrors.single().contains("increased real-dispatcher violations from ceiling 1 to 2"))
    }
}
