package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Static guardrail preventing non-live `:core` tests from introducing new wall-clock polling loops,
 * local `eventually` / `waitUntil` / `waitFor` / `awaitUntil` polling helpers, or tight
 * `System.nanoTime()` microbenchmark assertions.
 *
 * Delegates scanning and downward-only ratchet verification to the shared [WallClockPollingScanner]
 * in `:core` `testFixtures`.
 */
class NoWallClockPollingGuardrailTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun noNonLiveCoreTestsContainWallClockPolling() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("core")
        val baselineFile = WallClockPollingScanner.resolveBaselineFile()
        val errors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baselineFile)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :core tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noNonLiveCoreTestsIntroduceRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("core")
        val baselineFile =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val errors = WallClockPollingScanner.verifyRealDispatcherBaseline("core", testRoot, baselineFile)

        assertTrue(
            "Real-dispatcher test ratchet failed in :core tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noNonLiveCoreTestsMixRunTestWithUnisolatedUdp() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("core")
        val errors = WallClockPollingScanner.verifyNoVirtualTimeUdpMixing("core", testRoot)

        assertTrue(
            "Virtual-time UDP isolation guardrail failed in :core tests:\n" +
                errors.joinToString("\n\n"),
            errors.isEmpty(),
        )
    }

    @Test
    fun noWearContractUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("wear-contract")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("wear-contract", testRoot, pollingBaseline)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :wear-contract unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )

        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("wear-contract", testRoot, dispatcherBaseline)

        assertTrue(
            "Real-dispatcher test ratchet failed in :wear-contract unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noBuildLogicUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("build-logic")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("build-logic", testRoot, pollingBaseline)

        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :build-logic unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )

        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("build-logic", testRoot, dispatcherBaseline)

        assertTrue(
            "Real-dispatcher test ratchet failed in :build-logic unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noFeatureBuildStudioUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("feature-build-studio")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("feature-build-studio", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :feature-build-studio unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("feature-build-studio", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :feature-build-studio unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noFeatureSettingsUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("feature-settings")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("feature-settings", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :feature-settings unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("feature-settings", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :feature-settings unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noViewerUiComponentsUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-ui-components")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("viewer-ui-components", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :viewer-ui-components unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("viewer-ui-components", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :viewer-ui-components unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noViewerHostUiUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("viewer-host-ui")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("viewer-host-ui", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :viewer-host-ui unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("viewer-host-ui", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :viewer-host-ui unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noAppUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("app")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("app", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :app unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("app", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :app unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noFeatureInventoryUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("feature-inventory")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("feature-inventory", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :feature-inventory unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("feature-inventory", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :feature-inventory unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noFeatureSocialUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("feature-social")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("feature-social", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :feature-social unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("feature-social", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :feature-social unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
        )
    }

    @Test
    fun noFeatureWorldToolsUnitTestsContainWallClockPollingOrRealDispatcherRaces() {
        val testRoot = WallClockPollingScanner.resolveModuleTestRoot("feature-world-tools")
        val pollingBaseline = WallClockPollingScanner.resolveBaselineFile()
        val pollingErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("feature-world-tools", testRoot, pollingBaseline)
        assertTrue(
            "Wall-clock polling / microbenchmark guardrail failed in :feature-world-tools unit tests:\n" +
                pollingErrors.joinToString("\n\n"),
            pollingErrors.isEmpty(),
        )
        val dispatcherBaseline =
            WallClockPollingScanner.resolveBaselineFile(
                WallClockPollingScanner.DEFAULT_REAL_DISPATCHER_BASELINE_PATH,
            )
        val dispatcherErrors =
            WallClockPollingScanner.verifyRealDispatcherBaseline("feature-world-tools", testRoot, dispatcherBaseline)
        assertTrue(
            "Real-dispatcher test ratchet failed in :feature-world-tools unit tests:\n" +
                dispatcherErrors.joinToString("\n\n"),
            dispatcherErrors.isEmpty(),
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
    fun rejectsCountDownLatchAwaitPollingLoopsAndAllowsSingleCallLatchAwait() {
        val badSample =
            """
            package app.linkpoint.core
            import java.util.concurrent.CountDownLatch
            import java.util.concurrent.TimeUnit
            class BadLatchPollingTest {
                fun wallClockLatchPolling(latch: CountDownLatch) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!ready && System.nanoTime() < deadline) {
                        val _ = latch.await(50, TimeUnit.MILLISECONDS)
                    }
                }
                fun counterBoundedLatchPolling(latch: CountDownLatch) {
                    var attempts = 0
                    while (!ready && attempts < 20) {
                        val _ = latch.await(25L, TimeUnit.MILLISECONDS)
                        attempts++
                    }
                }
            }
            """.trimIndent()

        val badViolations = WallClockPollingScanner.scanSource("BadLatchPollingTest.kt", badSample)
        assertEquals("Expected wall-clock and counter-bounded latch polling violations: $badViolations", 2, badViolations.size)
        assertEquals(1, badViolations.count { it.reason.contains("Wall-clock polling loop") })
        assertEquals(1, badViolations.count { it.reason.contains("Counter-bounded polling loop") })

        val goodSample =
            """
            package app.linkpoint.core
            import java.util.concurrent.CountDownLatch
            import java.util.concurrent.TimeUnit
            class GoodLatchWaitTest {
                fun singleCallLatchWait(latch: CountDownLatch) {
                    assertTrue(latch.await(5, TimeUnit.SECONDS))
                }
            }
            """.trimIndent()

        val goodViolations = WallClockPollingScanner.scanSource("GoodLatchWaitTest.kt", goodSample)
        assertTrue("Single-call latch.await(5, TimeUnit.SECONDS) must not be flagged: $goodViolations", goodViolations.isEmpty())
    }

    @Test
    fun rejectsNestedParenAndMultilineWhilePollingLoops() {
        val sample =
            """
            package app.linkpoint.core
            class BalancedWhileTest {
                suspend fun nestedParenLoop() {
                    val deadline = System.currentTimeMillis() + 2_000L
                    while (textureRequests.get() < 1 && System.currentTimeMillis() < deadline) {
                        delay(15L)
                    }
                }
                suspend fun multilineWhileLoop() {
                    val deadline = System.currentTimeMillis() + 5_000L
                    while (
                        (progress.value.isCrawling || visited.size < 10) &&
                        System.currentTimeMillis() < deadline
                    ) {
                        delay(10)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("BalancedWhileTest.kt", sample)
        assertEquals(2, violations.size)
        assertTrue(violations.all { it.reason.contains("Wall-clock polling loop") })
    }

    @Test
    fun rejectsRepeatWithEarlyExitAndWithTimeoutWhileDelayLoops() {
        val sample =
            """
            package app.linkpoint.core
            class RepeatAndTimeoutTest {
                suspend fun repeatReturnPolling() {
                    repeat(100) {
                        if (fetcher.peek(id) != null) return@repeat
                        delay(10)
                    }
                }
                fun repeatBreakSleepPolling() {
                    repeat(50) {
                        if (ready) break
                        Thread.sleep(5)
                    }
                }
                suspend fun withTimeoutWhileDelay() {
                    withTimeout(5_000) {
                        while (count.get() < 3) delay(5)
                    }
                }
                suspend fun withTimeoutQualifiedDelay() {
                    withTimeoutOrNull(1_000L) {
                        while (busy) {
                            kotlinx.coroutines.delay(5L)
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("RepeatAndTimeoutTest.kt", sample)
        assertEquals(4, violations.size)
        assertEquals(2, violations.count { it.reason.contains("repeat() polling loop") })
        assertEquals(2, violations.count { it.reason.contains("withTimeout() while-delay") })
    }

    @Test
    fun rejectsPackageQualifiedWithTimeoutAndCounterBoundedWhilePollingLoops() {
        val sample =
            """
            package app.linkpoint.core
            class QualifiedTimeoutAndCounterLoopTest {
                suspend fun qualifiedWithTimeout() {
                    kotlinx.coroutines.withTimeout(3_000L) {
                        while (!ready) {
                            kotlinx.coroutines.delay(10)
                        }
                    }
                }
                suspend fun qualifiedWithTimeoutOrNull() {
                    kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                        while (!done) delay(5)
                    }
                }
                suspend fun counterIncrementPolling() {
                    var attempts = 0
                    while (!ready && attempts < 50) {
                        delay(10)
                        attempts++
                    }
                }
                suspend fun counterCompoundAssignmentPolling() {
                    var waited = 0
                    while (items.isEmpty() && waited < 2000) {
                        delay(20)
                        waited += 20
                    }
                }
                fun counterDecrementWithThreadSleepNotDoubleCounted() {
                    var remaining = 10
                    while (!ready && remaining > 0) {
                        Thread.sleep(10)
                        remaining--
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("QualifiedTimeoutAndCounterLoopTest.kt", sample)
        assertEquals(
            "Expected 2 qualified withTimeout + 3 counter-bounded loops without double-counting Thread.sleep: $violations",
            5,
            violations.size,
        )
        assertEquals(2, violations.count { it.reason.contains("withTimeout() while-delay") })
        assertEquals(3, violations.count { it.reason.contains("Counter-bounded polling loop") })
    }

    @Test
    fun acceptsMemberWithTimeoutAndNonCounterWhileDelayLoops() {
        val sample =
            """
            package app.linkpoint.core
            class LegitimateMemberAndWhileLoopTest {
                suspend fun memberWithTimeout() {
                    client.withTimeout(5_000L) {
                        while (!ready) {
                            delay(10)
                        }
                    }
                    client.withTimeoutOrNull(5_000L) {
                        while (!done) delay(5)
                    }
                }
                suspend fun fakeClockDriverLoop() {
                    while (session.state.value != ConnectionState.RECONNECTING) {
                        fakeMono.advanceBy(50L)
                        delay(20)
                    }
                }
                suspend fun activeWorkerLoops() {
                    while (isActive) {
                        processNext()
                        delay(10)
                    }
                    while (true) {
                        tick()
                        delay(10)
                    }
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("LegitimateMemberAndWhileLoopTest.kt", sample)
        assertTrue(
            "Member withTimeout calls and non-counter while loops must not be flagged: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun rejectsTightNanoTimeBenchmarkAssertions() {
        val sample =
            """
            package app.linkpoint.core
            class TightBenchTest {
                fun latencyBench() {
                    val startNs = System.nanoTime()
                    doWork()
                    val medianMs = (System.nanoTime() - startNs) / 1_000_000.0
                    assertTrue("too slow", medianMs < 0.5)
                }
                fun speedupBench() = runBlocking {
                    val t0 = System.nanoTime()
                    doOld()
                    val oldNs = System.nanoTime() - t0
                    val t1 = System.nanoTime()
                    doNew()
                    val newNs = System.nanoTime() - t1
                    val speedup = oldNs.toDouble() / newNs.toDouble()
                    assertTrue("expected speedup", speedup >= 4.0)
                    assertTrue("faster", newNs < oldNs)
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("TightBenchTest.kt", sample)
        assertEquals(3, violations.size)
        assertTrue(violations.all { it.reason.contains("Tight System.nanoTime()") })
    }

    @Test
    fun rejectsTightKotlinTimingHelperBenchmarkAssertions() {
        val sample =
            """
            package app.linkpoint.core
            class TightKotlinTimingBenchTest {
                fun trailingLambdaMeasureNanoTime() {
                    val cachedCountNs = measureNanoTime {
                        doWork()
                    }
                    assertTrue("too slow", cachedCountNs < 50_000_000L)
                }
                fun parenthesizedMeasureTimeMillis() {
                    val elapsedMs = measureTimeMillis({ doWork() })
                    assertTrue(elapsedMs < 50L)
                }
                fun qualifiedMeasureNanoTime() {
                    val scanNs = kotlin.system.measureNanoTime {
                        doWork()
                    }
                    val scanMs = scanNs / 1_000_000.0
                    assertTrue("scan too slow", scanMs < 50.0)
                }
                fun qualifiedMeasureTimeWithWholeNanos() {
                    val elapsed = kotlin.time.measureTime {
                        doWork()
                    }
                    assertTrue(elapsed.inWholeNanoseconds < 50_000_000L)
                }
                fun measureTimeWithWholeMillisAndDurationLiterals() {
                    val elapsed = measureTime {
                        doWork()
                    }
                    assertTrue(elapsed.inWholeMilliseconds < 50L)
                    assertTrue(elapsed < 50.milliseconds)
                    assertTrue(elapsed < 50_000_000.nanoseconds)
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("TightKotlinTimingBenchTest.kt", sample)
        assertEquals("Expected 7 tight Kotlin timing helper violations, got: $violations", 7, violations.size)
        assertTrue(
            violations.all {
                it.reason.contains("Tight System.nanoTime()") && it.reason.contains("Kotlin timing helper")
            },
        )
    }

    @Test
    fun acceptsLegitimateTimingAssertionsBlockingSocketsAndNonPollingRepeats() {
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
                fun coarseNanoDeadlineAssertion() {
                    val startedAt = System.nanoTime()
                    doRequest()
                    val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                    assertTrue("must fail within 1s", elapsedMs < 1_000L)
                    assertTrue("expected emissions <= 4", emissions.get() <= 4)
                }
                fun coarseKotlinTimingHelperAssertions() {
                    val elapsedMs = measureTimeMillis { doRequest() }
                    assertTrue("must complete within 1s", elapsedMs < 1_000L)
                    assertTrue("non-timing count", emissions.get() <= 4)
                    val elapsedNs = measureNanoTime { doRequest() }
                    assertTrue("must complete within 1s", elapsedNs < 1_000_000_000L)
                    val elapsed = measureTime { doRequest() }
                    assertTrue(elapsed.inWholeMilliseconds < 1_000L)
                    assertTrue(elapsed.inWholeNanoseconds < 1_000_000_000L)
                    assertTrue(elapsed < 1_000.milliseconds)
                    assertTrue(elapsed < 1.seconds)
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
                suspend fun repeatLoadGeneratorWithoutEarlyExit() {
                    repeat(20) {
                        sendPacket()
                        delay(5)
                    }
                }
                fun commentsAndStringsIgnored() {
                    // while (System.currentTimeMillis() < end) { delay(10) }
                    /* withTimeout(5_000) { /* nested */ while (busy) delay(5) } */
                    val text = "while (System.currentTimeMillis() < end) { delay(10) }"
                    assertTrue(text.isNotEmpty())
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("LegitTest.kt", sample)
        assertTrue("Legitimate timing/socket/load patterns must not be flagged: $violations", violations.isEmpty())
    }

    @Test
    fun ratchetBaselineFailsOnUnlistedIncreasedAndStaleEntries() {
        val testRoot = tempFolder.newFolder("core-src-test")
        val pkgDir = testRoot.resolve("app/linkpoint/core").apply { val _ = mkdirs() }
        val legacyFile = pkgDir.resolve("LegacyPollingTest.kt")
        legacyFile.writeText(
            """
            package app.linkpoint.core
            class LegacyPollingTest {
                suspend fun legacy() {
                    withTimeout(1_000) {
                        while (!ready) delay(10)
                    }
                }
            }
            """.trimIndent(),
        )

        val baseline = tempFolder.newFile("baseline.txt")
        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyPollingTest.kt 1\n")
        assertTrue(
            "Exact baseline match must pass",
            WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline).isEmpty(),
        )

        // Stale higher ceiling must fail
        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyPollingTest.kt 2\n")
        val staleErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, staleErrors.size)
        assertTrue(staleErrors.single().contains("Stale baseline entry"))

        // Unlisted file must fail
        baseline.writeText("# empty\n")
        val unlistedErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, unlistedErrors.size)
        assertTrue(unlistedErrors.single().contains("Unlisted file"))
        assertTrue(unlistedErrors.single().contains("EventDrivenTestHarness"))

        // Increased count must fail
        legacyFile.writeText(
            """
            package app.linkpoint.core
            class LegacyPollingTest {
                suspend fun legacy() {
                    withTimeout(1_000) { while (!ready) delay(10) }
                    withTimeout(1_000) { while (!done) delay(10) }
                }
            }
            """.trimIndent(),
        )
        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyPollingTest.kt 1\n")
        val increasedErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, increasedErrors.size)
        assertTrue(increasedErrors.single().contains("increased violations from ceiling 1 to 2"))
    }

    @Test
    fun rejectsStandaloneThreadSleepAndDeduplicatesFlaggedPollingLoops() {
        val sample =
            """
            package app.linkpoint.core
            class StandaloneSleepTest {
                fun standaloneSleeps() {
                    Thread.sleep(50L)
                    java.lang.Thread.sleep(25L)
                }
                fun flaggedLoopSleepNotDoubleCounted() {
                    val deadline = System.nanoTime() + 1_000_000L
                    while (System.nanoTime() < deadline) {
                        Thread.sleep(10)
                    }
                    repeat(50) {
                        if (ready) break
                        Thread.sleep(5)
                    }
                    withTimeout(1_000L) {
                        while (!done) {
                            Thread.sleep(5)
                        }
                    }
                }
                fun commentsAndStringsIgnored() {
                    // Thread.sleep(100)
                    /* Thread.sleep(200) */
                    val text = "Thread.sleep(300)"
                    assertTrue(text.isNotEmpty())
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanSource("StandaloneSleepTest.kt", sample)
        assertEquals("Expected 2 standalone sleeps + 3 polling loops without double-counting: $violations", 5, violations.size)
        assertEquals(2, violations.count { it.reason == "Standalone Thread.sleep() call" })
        assertEquals(1, violations.count { it.reason.contains("Wall-clock polling loop") })
        assertEquals(1, violations.count { it.reason.contains("repeat() polling loop") })
        assertEquals(1, violations.count { it.reason.contains("withTimeout() while-delay") })
    }

    @Test
    fun ratchetBaselineEnforcesStandaloneThreadSleepDownwardOnlyWithActionableGuidance() {
        val testRoot = tempFolder.newFolder("core-standalone-sleep-test")
        val pkgDir = testRoot.resolve("app/linkpoint/core").apply { val _ = mkdirs() }
        val sleepFile = pkgDir.resolve("LegacySleepTest.kt")
        sleepFile.writeText(
            """
            package app.linkpoint.core
            class LegacySleepTest {
                fun legacy() {
                    Thread.sleep(10L)
                }
            }
            """.trimIndent(),
        )

        val baseline = tempFolder.newFile("standalone-sleep-baseline.txt")
        baseline.writeText("# empty\n")
        val unlistedErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, unlistedErrors.size)
        assertTrue(unlistedErrors.single().contains("Unlisted file"))
        assertTrue(unlistedErrors.single().contains("EventDrivenTestHarness"))
        assertTrue(unlistedErrors.single().contains("CountDownLatch"))
        assertTrue(unlistedErrors.single().contains("runTest"))
        assertTrue(unlistedErrors.single().contains("Standalone Thread.sleep() call"))

        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacySleepTest.kt 1\n")
        assertTrue(
            "Exact standalone sleep baseline match must pass",
            WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline).isEmpty(),
        )

        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacySleepTest.kt 2\n")
        val staleErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, staleErrors.size)
        assertTrue(staleErrors.single().contains("Stale baseline entry"))

        sleepFile.writeText(
            """
            package app.linkpoint.core
            class LegacySleepTest {
                fun legacy() {
                    Thread.sleep(10L)
                    Thread.sleep(20L)
                }
            }
            """.trimIndent(),
        )
        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacySleepTest.kt 1\n")
        val increasedErrors = WallClockPollingScanner.verifyModuleAgainstBaseline("core", testRoot, baseline)
        assertEquals(1, increasedErrors.size)
        assertTrue(increasedErrors.single().contains("increased violations from ceiling 1 to 2"))
        assertTrue(increasedErrors.single().contains("CountDownLatch"))
        assertTrue(increasedErrors.single().contains("runTest"))
    }

    @Test
    fun realDispatcherScannerRejectsShortDelaysAndUnguardedHasAnyWithoutRunTestFalsePositives() {
        val badSample =
            """
            package app.linkpoint.core
            class BadRealDispatcherCoreTest {
                fun badShortDelay() = runBlocking {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    delay(80L)
                    delay(50.milliseconds)
                    scope.cancel()
                }
                fun badUnguardedHasAny() {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                    assertTrue(fetcher.hasAny(textureId))
                    scope.cancel()
                }
                fun safeRunTest() = runTest {
                    delay(40L)
                    advanceTimeBy(100L)
                }
                fun gatedHasAny() {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    val gate = CompletableDeferred<Unit>()
                    assertTrue(fetcher.hasAny(textureId))
                    gate.cancel()
                    scope.cancel()
                }
                fun commentsAndStringsIgnored() {
                    // Dispatchers.Default delay(10L)
                    val s = "Dispatchers.IO assertTrue(fetcher.hasAny(id))"
                    assertTrue(s.isNotEmpty())
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanRealDispatcherSource("BadRealDispatcherCoreTest.kt", badSample)
        assertEquals("Expected 3 dispatchers + 2 short delays + 1 unguarded hasAny: $violations", 6, violations.size)
        assertEquals(3, violations.count { it.reason.contains("Real coroutine dispatcher") })
        assertEquals(2, violations.count { it.reason.contains("Short real-time delay()") })
        assertEquals(1, violations.count { it.reason.contains("Unguarded fetcher.hasAny()") })
    }

    @Test
    fun realDispatcherRatchetBaselineEnforcesDownwardOnlyInCoreModule() {
        val testRoot = tempFolder.newFolder("core-real-dispatcher-test")
        val pkgDir = testRoot.resolve("app/linkpoint/core").apply { val _ = mkdirs() }
        val legacyFile = pkgDir.resolve("LegacyRealDispatcherCoreTest.kt")
        legacyFile.writeText(
            """
            package app.linkpoint.core
            class LegacyRealDispatcherCoreTest {
                fun legacy() = runBlocking {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    delay(50L)
                    scope.cancel()
                }
            }
            """.trimIndent(),
        )

        val baseline = tempFolder.newFile("core-real-dispatcher-baseline.txt")
        baseline.writeText("# empty\n")
        val unlistedErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("core", testRoot, baseline)
        assertEquals(1, unlistedErrors.size)
        assertTrue(unlistedErrors.single().contains("Unlisted file"))
        assertTrue(unlistedErrors.single().contains("runTest"))
        assertTrue(unlistedErrors.single().contains("EventDrivenTestHarness"))

        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyRealDispatcherCoreTest.kt 2\n")
        assertTrue(
            "Exact real-dispatcher baseline match must pass",
            WallClockPollingScanner.verifyRealDispatcherBaseline("core", testRoot, baseline).isEmpty(),
        )

        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyRealDispatcherCoreTest.kt 3\n")
        val staleErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("core", testRoot, baseline)
        assertEquals(1, staleErrors.size)
        assertTrue(staleErrors.single().contains("Stale baseline entry"))

        legacyFile.writeText(
            """
            package app.linkpoint.core
            class LegacyRealDispatcherCoreTest {
                fun legacy() = runBlocking {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    delay(50L)
                    delay(60L)
                    scope.cancel()
                }
            }
            """.trimIndent(),
        )
        baseline.writeText("core/src/test/kotlin/app/linkpoint/core/LegacyRealDispatcherCoreTest.kt 2\n")
        val increasedErrors = WallClockPollingScanner.verifyRealDispatcherBaseline("core", testRoot, baseline)
        assertEquals(1, increasedErrors.size)
        assertTrue(increasedErrors.single().contains("increased real-dispatcher violations from ceiling 2 to 3"))
        assertTrue(increasedErrors.single().contains("runTest"))
    }

    @Test
    fun virtualTimeUdpScannerRejectsUnisolatedConnectAndDatagramSocketInRunTest() {
        val badSample =
            """
            package app.linkpoint.core
            class BadVirtualTimeUdpTest {
                fun unisolatedHandshakeAndSocket() = runTest {
                    val socket = DatagramSocket(0)
                    session.connect(login(socket.localPort))
                    advanceTimeBy(1_000L)
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanVirtualTimeUdpSource("BadVirtualTimeUdpTest.kt", badSample)
        assertEquals("Expected 2 unisolated virtual-time UDP violations, got: $violations", 2, violations.size)
        assertEquals(1, violations.count { it.reason.contains("DatagramSocket") })
        assertEquals(1, violations.count { it.reason.contains(".connect()") })

        val testRoot = tempFolder.newFolder("core-virtual-time-udp-bad")
        val pkgDir = testRoot.resolve("app/linkpoint/core").apply { val _ = mkdirs() }
        pkgDir.resolve("BadVirtualTimeUdpTest.kt").writeText(badSample)
        val errors = WallClockPollingScanner.verifyNoVirtualTimeUdpMixing("core", testRoot)
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("withContext(Dispatchers.Default)"))
    }

    @Test
    fun virtualTimeUdpScannerAcceptsIsolatedWithContextDefaultAndRunBlocking() {
        val goodSample =
            """
            package app.linkpoint.core
            class GoodVirtualTimeUdpTest {
                fun isolatedHandshake() = runTest {
                    withContext(Dispatchers.Default) {
                        val socket = DatagramSocket(0)
                        session.connect(login(socket.localPort))
                    }
                    advanceTimeBy(1_000L)
                    runCurrent()
                    withContext(Dispatchers.Default) {
                        session.logout()
                    }
                }
                fun realWallClockRunBlocking() = runBlocking {
                    val socket = DatagramSocket(0)
                    session.connect(login(socket.localPort))
                    session.logout()
                }
                fun commentsAndStringsIgnored() = runTest {
                    // session.connect(login(sim))
                    val text = "DatagramSocket(0) session.connect(login(sim))"
                    assertTrue(text.isNotEmpty())
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanVirtualTimeUdpSource("GoodVirtualTimeUdpTest.kt", goodSample)
        assertTrue("Isolated virtual-time UDP calls and runBlocking must pass: $violations", violations.isEmpty())

        val realDispatcherViolations = WallClockPollingScanner.scanRealDispatcherSource("GoodVirtualTimeUdpTest.kt", goodSample)
        assertTrue(
            "withContext(Dispatchers.Default) inside runTest must not trigger real-dispatcher violations: $realDispatcherViolations",
            realDispatcherViolations.isEmpty(),
        )
    }

    @Test
    fun virtualTimeUdpScannerRejectsTestDispatcherMaintenanceInConnectFunctions() {
        val badSample =
            """
            package app.linkpoint.core
            class BadMaintenanceDispatcherTest {
                fun runTestWithPausedMaintenance() = runTest {
                    val scheduler = TestCoroutineScheduler()
                    val dispatcher = UnconfinedTestDispatcher(scheduler)
                    val session = createTestViewerSession(
                        circuitFactory = { s, h, p ->
                            Circuit(
                                scope = s,
                                remote = InetSocketAddress(h, p),
                                maintenanceDispatcher = dispatcher,
                            )
                        },
                    )
                    withContext(Dispatchers.Default) {
                        session.connect(login(sim))
                    }
                }
                fun runBlockingWithDirectStandardTestDispatcher() = runBlocking {
                    val scheduler = TestCoroutineScheduler()
                    val session = createTestViewerSession(
                        circuitFactory = { s, h, p ->
                            Circuit(
                                scope = s,
                                remote = InetSocketAddress(h, p),
                                maintenanceDispatcher = StandardTestDispatcher(scheduler),
                            )
                        },
                    )
                    session.connect(login(sim))
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanVirtualTimeUdpSource("BadMaintenanceDispatcherTest.kt", badSample)
        assertEquals(
            "Expected 2 maintenanceDispatcher violations (UnconfinedTestDispatcher variable + StandardTestDispatcher direct), got: $violations",
            2,
            violations.size,
        )
        assertTrue(violations.all { it.reason.contains("Circuit.maintenanceDispatcher") })
    }

    @Test
    fun virtualTimeUdpScannerAllowsDirectCircuitUnitTestsAndRealMaintenanceDispatchers() {
        val goodSample =
            """
            package app.linkpoint.core
            class GoodMaintenanceDispatcherTest {
                fun directCircuitUnitTestWithoutConnect() = runTest {
                    val scheduler = TestCoroutineScheduler()
                    val circuit = Circuit(
                        scope = backgroundScope,
                        remote = InetSocketAddress("127.0.0.1", 12000),
                        maintenanceDispatcher = StandardTestDispatcher(scheduler),
                    )
                    circuit.start()
                }
                fun connectWithDefaultCircuitMaintenance() = runTest {
                    val scheduler = TestCoroutineScheduler()
                    val dispatcher = UnconfinedTestDispatcher(scheduler)
                    val sessionScope = CoroutineScope(SupervisorJob() + dispatcher)
                    val session = createTestViewerSession(
                        scope = sessionScope,
                        circuitFactory = { s, h, p ->
                            Circuit(
                                scope = s,
                                remote = InetSocketAddress(h, p),
                                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                            )
                        },
                    )
                    withContext(Dispatchers.Default) {
                        session.connect(login(sim))
                    }
                }
                fun connectWithRealExecutorMaintenance() = runBlocking {
                    val executor = Executors.newFixedThreadPool(2)
                    val asyncDispatcher = executor.asCoroutineDispatcher()
                    val session = createTestViewerSession(
                        circuitFactory = { s, h, p ->
                            Circuit(
                                scope = s,
                                remote = InetSocketAddress(h, p),
                                maintenanceDispatcher = asyncDispatcher,
                            )
                        },
                    )
                    session.connect(login(sim))
                }
            }
            """.trimIndent()

        val violations = WallClockPollingScanner.scanVirtualTimeUdpSource("GoodMaintenanceDispatcherTest.kt", goodSample)
        assertTrue(
            "Direct Circuit unit tests without .connect() and real maintenance dispatchers must pass: $violations",
            violations.isEmpty(),
        )
    }
}
