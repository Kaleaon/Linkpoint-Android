package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM benchmark for [RegionHandoffCoordinator] deduplication, superseded in-flight handoff
 * cancellation, and multi-region SeedCaps switch completion against local [MockGrid].
 */
class RegionHandoffBenchmarkTest {

    @Test
    fun benchmarkRegionHandoffDedupSupersedeAndSwitch() = runBlocking {
        val warmup = 10
        val samples = 40
        val dedupBatchSize = 32

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Benchmark 1: Pure coordinator deduplication + superseded handoff cancellation
            suspend fun runDedupAndSupersedeBatch(iterationOffset: Int): Int {
                val coordinator = RegionHandoffCoordinator()
                val origin = RegionHandoffTarget("127.0.0.1", 9000, "http://127.0.0.1/seed?region=0")
                coordinator.recordActiveDestination(origin)

                var suppressedCount = 0
                var cancelledPriorCount = 0

                for (i in 0 until dedupBatchSize) {
                    val idx = iterationOffset * dedupBatchSize + i
                    val targetA = RegionHandoffTarget("127.0.0.1", 9001 + (idx % 8), "http://127.0.0.1/seed?region=${idx * 2 + 1}")
                    val targetB = RegionHandoffTarget("127.0.0.1", 9001 + ((idx + 1) % 8), "http://127.0.0.1/seed?region=${idx * 2 + 2}")

                    // Duplicate against active target must be suppressed as ALREADY_ACTIVE
                    val currentActive = requireNotNull(coordinator.activeDestination())
                    val activeDup = coordinator.submit(scope, currentActive) { true }
                    assertEquals(
                        RegionHandoffDecision.Suppressed(RegionHandoffSuppressionReason.ALREADY_ACTIVE),
                        activeDup,
                    )
                    suppressedCount++

                    // Start an in-flight handoff to targetA that awaits cancellation
                    val startedA = coordinator.submit(scope, targetA) {
                        awaitCancellation()
                    }
                    assertTrue(startedA is RegionHandoffDecision.Started)

                    // Duplicate against in-flight targetA must be suppressed as IN_FLIGHT
                    val inFlightDup = coordinator.submit(scope, targetA) { true }
                    assertEquals(
                        RegionHandoffDecision.Suppressed(RegionHandoffSuppressionReason.IN_FLIGHT),
                        inFlightDup,
                    )
                    suppressedCount++

                    // Supersede targetA with targetB and complete immediately
                    val gate = CompletableDeferred<Unit>()
                    val startedB = coordinator.submit(scope, targetB) {
                        val _ = gate.complete(Unit)
                        true
                    }
                    val startedBDecision = startedB as RegionHandoffDecision.Started
                    assertEquals(targetA, startedBDecision.cancelledPriorTarget)
                    cancelledPriorCount++

                    gate.await()
                    startedBDecision.job.join()
                    (startedA as RegionHandoffDecision.Started).job.join()
                    assertEquals(targetB, coordinator.activeDestination())
                }
                return suppressedCount + cancelledPriorCount
            }

            repeat(warmup) { idx ->
                val _ = runDedupAndSupersedeBatch(idx)
            }

            val dedupSamplesNs = LongArray(samples)
            var dedupChecksum = 0
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                dedupChecksum += runDedupAndSupersedeBatch(warmup + s)
                dedupSamplesNs[s] = System.nanoTime() - t0
            }
            assertTrue("Expected positive dedup checksum", dedupChecksum > 0)

            // Benchmark 2: Multi-region switch completion fetching real SeedCaps from MockGrid
            val regionCount = 16
            val switchSamplesNs = LongArray(samples)
            var switchChecksum = 0

            MockGrid(regionCount = regionCount).start().use { grid ->
                val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
                val baseUrl = grid.loginUrl.substringBefore("/login")
                val coordinator = RegionHandoffCoordinator()
                coordinator.recordActiveDestination(
                    RegionHandoffTarget("127.0.0.1", grid.udpPort, "$baseUrl/seed?region=0"),
                )

                suspend fun performRegionSwitch(regionIdx: Int): Int {
                    val seedUrl = "$baseUrl/seed?region=$regionIdx"
                    val target = RegionHandoffTarget("127.0.0.1", grid.udpPort, seedUrl)
                    var capCount = 0
                    val decision = coordinator.submit(scope, target) {
                        val caps = Caps.fetchWithFeatures(
                            http = http,
                            seedUrl = seedUrl,
                            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                        ).caps
                        capCount = caps.size
                        assertNotNull(caps["EventQueueGet"])
                        true
                    }
                    val started = decision as RegionHandoffDecision.Started
                    started.job.join()
                    assertEquals(target, coordinator.activeDestination())
                    return capCount
                }

                repeat(warmup) { idx ->
                    val _ = performRegionSwitch((idx % (regionCount - 1)) + 1)
                }

                for (s in 0 until samples) {
                    val regionIdx = ((warmup + s) % (regionCount - 1)) + 1
                    val t0 = System.nanoTime()
                    switchChecksum += performRegionSwitch(regionIdx)
                    switchSamplesNs[s] = System.nanoTime() - t0
                }
            }
            assertTrue("Expected positive switch checksum", switchChecksum > 0)

            BenchmarkReporter.recordNanos(
                suite = "RegionHandoffBenchmarkTest",
                metric = "handoff_dedup_and_supersede_batch_32",
                samplesNanos = dedupSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "RegionHandoffBenchmarkTest",
                metric = "handoff_region_switch_mockgrid",
                samplesNanos = switchSamplesNs,
                unit = "ms",
            )
        } finally {
            scope.cancel()
        }
    }
}
