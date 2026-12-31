package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * Deterministic JVM benchmark for [BackgroundGeometryWorker] using a synchronous direct executor
 * to measure prim tessellation + vertex packing throughput and closest-first ready queue draining
 * without thread-scheduling jitter.
 */
class BackgroundGeometryWorkerBenchmarkTest {

    private class DirectExecutorService : AbstractExecutorService() {
        @Volatile private var terminated = false

        override fun shutdown() {
            terminated = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            terminated = true
            return ArrayList()
        }

        override fun isShutdown(): Boolean = terminated

        override fun isTerminated(): Boolean = terminated

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true

        override fun execute(command: Runnable) {
            command.run()
        }
    }

    @Test
    fun benchmarkBuildPackAndDrainReadyQueue() {
        val shapeCount = 24
        val keys = ArrayList<SharedGeometryKey.Prim>(shapeCount)
        val specs = ArrayList<GeometryBuildSpec.Prim>(shapeCount)

        for (i in 0 until shapeCount) {
            val params = PrimParams(
                pathCurve = when (i % 3) {
                    0 -> 16

                    // straight
                    1 -> 32

                    // circle (torus/ring)
                    else -> 48 // circle2
                },
                profileCurve = when (i % 4) {
                    0 -> 0

                    // circle
                    1 -> 1

                    // square
                    2 -> 2

                    // iso triangle
                    else -> 5 // half circle
                },
                twist = if (i % 5 == 0) 0.35f else 0f,
                taperX = if (i % 4 == 0) 0.2f else 0f,
                taperY = i * 0.02f,
            )
            val detail = 8 + (i % 3) * 4
            val _ = keys.add(SharedGeometryKey.Prim(params = params, mirrorMask = 0, detail = detail))
            val _ = specs.add(
                GeometryBuildSpec.Prim(
                    params = params,
                    mirrorMask = 0,
                    detail = detail,
                    scale = Vec3(1f + (i % 3) * 0.5f, 1f, 1.5f),
                    textures = null,
                ),
            )
        }

        val worker = BackgroundGeometryWorker(
            threadName = "bench-geom-direct",
            maxQueuedRequests = 128,
            maxReadyEntries = 128,
            maxReadyBytes = 64L * 1024L * 1024L,
            executorOverride = DirectExecutorService(),
        )

        try {
            val warmupIterations = 40
            val sampleCount = 50
            val drainBatchesPerSample = 100
            var sink = 0L

            repeat(warmupIterations) {
                worker.invalidate()
                for (i in 0 until shapeCount) {
                    val _ = worker.enqueue(
                        key = keys[i],
                        spec = specs[i],
                        distanceSq = (shapeCount - i).toFloat() * 4f,
                        localId = 1_000L + i,
                    )
                }
                val drained = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = Long.MAX_VALUE,
                    maxEntries = shapeCount,
                ) { ready ->
                    sink += ready.estimatedBytes
                }
                assertEquals(shapeCount, drained.uploadedCount)
            }

            val buildSamples = LongArray(sampleCount)
            val drainSamples = LongArray(sampleCount)

            // Phase 1: Measure enqueue + prim tessellation + vertex packing
            for (s in 0 until sampleCount) {
                worker.invalidate()

                val buildStart = System.nanoTime()
                var enqueued = 0
                for (i in 0 until shapeCount) {
                    if (worker.enqueue(
                            key = keys[i],
                            spec = specs[i],
                            distanceSq = ((i * 7 + s) % shapeCount + 1).toFloat() * 3.5f,
                            localId = 1_000L + i,
                        )
                    ) {
                        enqueued++
                    }
                }
                buildSamples[s] = System.nanoTime() - buildStart

                var uploadedBytes = 0L
                val drained = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = Long.MAX_VALUE,
                    maxEntries = shapeCount,
                ) { ready ->
                    uploadedBytes += ready.estimatedBytes
                }
                assertEquals(enqueued, drained.uploadedCount)
                sink = sink xor uploadedBytes
            }

            // Capture 24 pre-built ReadyPackedGeometry entries once outside Phase 2 so prim
            // tessellation and buffer allocation never trigger GC pauses inside the drain loop.
            worker.invalidate()
            for (i in 0 until shapeCount) {
                val _ = worker.enqueue(
                    key = keys[i],
                    spec = specs[i],
                    distanceSq = (i + 1).toFloat() * 3.5f,
                    localId = 1_000L + i,
                )
            }
            val baseReadyEntries = ArrayList<ReadyPackedGeometry>(shapeCount)
            val captureDrained = worker.drainReadyWithinBudget(
                uploadTimeBudgetNs = Long.MAX_VALUE,
                maxEntries = shapeCount,
            ) { ready ->
                val _ = baseReadyEntries.add(ready)
            }
            assertEquals(shapeCount, captureDrained.uploadedCount)
            assertEquals(shapeCount, baseReadyEntries.size)

            // Pre-build per-permutation ReadyPackedGeometry lists with varied distanceSq ordering
            // outside the timed loop so Phase 2 performs zero geometry tessellation or per-batch allocation.
            val drainBatches = Array<List<ReadyPackedGeometry>>(shapeCount) { phase ->
                List(shapeCount) { i ->
                    baseReadyEntries[i].withDistanceSq(((i * 7 + phase) % shapeCount + 1).toFloat() * 3.5f)
                }
            }

            // Warm up Phase 2 seeding + closest-first draining before recording samples.
            repeat(warmupIterations) { w ->
                worker.invalidate()
                worker.seedReadyForTest(drainBatches[w % shapeCount])
                val drained = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = Long.MAX_VALUE,
                    maxEntries = shapeCount,
                ) { ready ->
                    sink += ready.estimatedBytes
                }
                assertEquals(shapeCount, drained.uploadedCount)
            }

            // Phase 2: Measure ready-queue draining amortized across multiple passes per sample
            // to smooth out sub-microsecond timer jitter without tessellation/GC interference.
            for (s in 0 until sampleCount) {
                var totalDrainNs = 0L
                for (b in 0 until drainBatchesPerSample) {
                    worker.invalidate()
                    worker.seedReadyForTest(drainBatches[(s + b) % shapeCount])
                    val drainStart = System.nanoTime()
                    var uploadedBytes = 0L
                    val drained = worker.drainReadyWithinBudget(
                        uploadTimeBudgetNs = Long.MAX_VALUE,
                        maxEntries = shapeCount,
                    ) { ready ->
                        uploadedBytes += ready.estimatedBytes
                    }
                    totalDrainNs += System.nanoTime() - drainStart
                    assertEquals(shapeCount, drained.uploadedCount)
                    sink = sink xor uploadedBytes
                }
                drainSamples[s] = totalDrainNs
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = "BackgroundGeometryWorkerBenchmarkTest",
                metric = "enqueue_build_and_pack_24_prims",
                samplesNanos = buildSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "BackgroundGeometryWorkerBenchmarkTest",
                metric = "drain_ready_24_packed_geometries",
                samplesNanos = drainSamples,
                unit = "us/pass",
                scaleDivisor = 1_000.0 * drainBatchesPerSample,
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun benchmarkParallelBuildAndPack24Prims() {
        val shapeCount = 24
        val keys = ArrayList<SharedGeometryKey.Prim>(shapeCount)
        val specs = ArrayList<GeometryBuildSpec.Prim>(shapeCount)

        for (i in 0 until shapeCount) {
            val params = PrimParams(
                pathCurve = when (i % 3) {
                    0 -> 16
                    1 -> 32
                    else -> 48
                },
                profileCurve = when (i % 4) {
                    0 -> 0
                    1 -> 1
                    2 -> 2
                    else -> 5
                },
                twist = if (i % 5 == 0) 0.35f else 0f,
                taperX = if (i % 4 == 0) 0.2f else 0f,
                taperY = i * 0.02f,
            )
            val detail = 8 + (i % 3) * 4
            val _ = keys.add(SharedGeometryKey.Prim(params = params, mirrorMask = 0, detail = detail))
            val _ = specs.add(
                GeometryBuildSpec.Prim(
                    params = params,
                    mirrorMask = 0,
                    detail = detail,
                    scale = Vec3(1f + (i % 3) * 0.5f, 1f, 1.5f),
                    textures = null,
                ),
            )
        }

        val worker = BackgroundGeometryWorker(
            threadName = "bench-geom-parallel",
            maxQueuedRequests = 128,
            maxReadyEntries = 128,
            maxReadyBytes = 64L * 1024L * 1024L,
            workerCount = 2,
        )

        try {
            val warmupIterations = 40
            val sampleCount = 40
            var sink = 0L

            repeat(warmupIterations) {
                worker.invalidate()
                for (i in 0 until shapeCount) {
                    val _ = worker.enqueue(
                        key = keys[i],
                        spec = specs[i],
                        distanceSq = (shapeCount - i).toFloat() * 4f,
                        localId = 2_000L + i,
                    )
                }
                assertTrue(worker.awaitIdleForTest(5_000L))
                val drained = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = Long.MAX_VALUE,
                    maxEntries = shapeCount,
                ) { ready ->
                    sink += ready.estimatedBytes
                }
                assertEquals(shapeCount, drained.uploadedCount)
            }

            val buildSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                worker.invalidate()
                val buildStart = System.nanoTime()
                var enqueued = 0
                for (i in 0 until shapeCount) {
                    if (worker.enqueue(
                            key = keys[i],
                            spec = specs[i],
                            distanceSq = ((i * 7 + s) % shapeCount + 1).toFloat() * 3.5f,
                            localId = 2_000L + i,
                        )
                    ) {
                        enqueued++
                    }
                }
                assertTrue(worker.awaitIdleForTest(5_000L))
                buildSamples[s] = System.nanoTime() - buildStart

                var uploadedBytes = 0L
                val drained = worker.drainReadyWithinBudget(
                    uploadTimeBudgetNs = Long.MAX_VALUE,
                    maxEntries = shapeCount,
                ) { ready ->
                    uploadedBytes += ready.estimatedBytes
                }
                assertEquals(enqueued, drained.uploadedCount)
                sink = sink xor uploadedBytes
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = "BackgroundGeometryWorkerBenchmarkTest",
                metric = "parallel_enqueue_build_and_pack_24_prims",
                samplesNanos = buildSamples,
                unit = "ms",
            )
        } finally {
            worker.shutdown()
        }
    }
}
