package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Opt-in wall-clock microbenchmark comparing tiered camera distance re-sorting against full
 * rebuilds in [RetainedGlesDrawCache].
 * Run explicitly via `./gradlew :app:benchmarkTest`.
 */
class RetainedGlesDrawCacheTieringBenchmarkTest {
    private fun translationMatrix(
        x: Float,
        y: Float = 0f,
        z: Float = 0f,
    ): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        x, y, z, 1f,
    )

    @Test
    fun microbenchmarkTieredResortReducesLatencyAcross1000And2500Objects() {
        for (objectCount in listOf(1000, 2500)) {
            val matrices =
                Array(objectCount) { idx ->
                    val angle = idx * 0.37f
                    val radius = 2f + (idx % 60) * 0.75f
                    translationMatrix(
                        x = cos(angle) * radius,
                        y = (idx % 15) * 0.5f,
                        z = sin(angle) * radius,
                    )
                }

            fun buildSceneItems(
                camX: Float,
                camY: Float,
                camZ: Float,
            ): List<GlesDrawItem<String>> {
                val out = ArrayList<GlesDrawItem<String>>(objectCount)
                for (idx in 0 until objectCount) {
                    val m = matrices[idx]
                    val dx = m[12] - camX
                    val dy = m[13] - camY
                    val dz = m[14] - camZ
                    val isTransparent = (idx % 5) == 0 // 20% transparent, 80% opaque
                    out +=
                        GlesDrawItem(
                            localId = idx.toLong() + 1L,
                            mesh = "mesh_$idx",
                            modelMatrix = m,
                            textureGlId = (idx % 64) + 1,
                            colorR = 1f,
                            colorG = 1f,
                            colorB = 1f,
                            colorA = if (isTransparent) 0.5f else 1f,
                            isTransparent = isTransparent,
                            distSq = dx * dx + dy * dy + dz * dz,
                        )
                }
                return out
            }

            val transparentWarmupSteps = 250
            val fullWarmupSteps = 60
            val sampleSteps = 30
            val baselineCache =
                RetainedGlesDrawCache<String>(
                    cameraCellMeters = 0.5f,
                    opaqueResortDistanceMeters = 0.5f,
                    fullRebuildDistanceMeters = 0.5f,
                )
            val tieredCache = RetainedGlesDrawCache<String>()

            // Warmup both transparent-only and combined opaque+transparent re-sort paths (>= 25 steps
            // and past HotSpot C2 compilation thresholds so initial samples are steady-state).
            val _ = baselineCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            val _ = tieredCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            for (w in 1..transparentWarmupSteps) {
                val tx = if (w % 2 == 0) 0.5f else 1.0f
                val _ = tieredCache.getOrRebuild(1L, true, tx, 0f, 0f, false) { buildSceneItems(tx, 0f, 0f) }
            }
            for (w in 1..fullWarmupSteps) {
                val fx = if (w % 2 == 0) 4.5f else -4.5f
                val _ = baselineCache.getOrRebuild(1L, true, fx, 0f, 0f, false) { buildSceneItems(fx, 0f, 0f) }
                val _ = tieredCache.getOrRebuild(1L, true, fx, 0f, 0f, false) { buildSceneItems(fx, 0f, 0f) }
            }

            val expectedTransparentCount = (objectCount + 4) / 5
            val expectedOpaqueCount = objectCount - expectedTransparentCount
            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            // 1. Measure baseline full rebuilds for comparison with symmetric blackhole and per-step timing.
            baselineCache.clear()
            var lastBaselineBuckets =
                baselineCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            val baseRebuildsBefore = baselineCache.rebuildCount
            val baseDistanceResortsBefore = baselineCache.distanceResortHits
            val baselineConsumedBefore = blackhole.consumedCount
            val baselineStepNs = LongArray(sampleSteps)
            for (step in 0 until sampleSteps) {
                val camX = if (step % 2 == 0) 4.5f else -4.5f
                val stepStart = System.nanoTime()
                lastBaselineBuckets =
                    baselineCache.getOrRebuild(1L, true, camX, 0f, 0f, false) { buildSceneItems(camX, 0f, 0f) }
                blackhole.consume(lastBaselineBuckets.opaque.size)
                blackhole.consume(lastBaselineBuckets.transparent.size)
                baselineStepNs[step] = System.nanoTime() - stepStart
            }
            assertTrue(baselineStepNs.all { it >= 0L })
            assertTrue("Expected blackhole to consume baseline draw cache buckets", blackhole.consumedCount > baselineConsumedBefore)
            assertEquals(sampleSteps.toLong(), baselineCache.rebuildCount - baseRebuildsBefore)
            assertEquals(0L, baselineCache.distanceResortHits - baseDistanceResortsBefore)
            assertEquals(expectedOpaqueCount, lastBaselineBuckets.opaque.size)
            assertEquals(expectedTransparentCount, lastBaselineBuckets.transparent.size)

            // 2. Measure pure transparent-only re-sorts (fine cell changes across 0.5 m / 1.0 m,
            // staying strictly inside the 4.0 m opaque threshold and 8.0 m coarse rebuild radius).
            // Batch multiple steps per sample and normalize to per-step nanoseconds so sub-10us
            // single-call scheduler jitter does not skew p95.
            val transparentStepsPerSample = 20
            tieredCache.clear()
            val _ = tieredCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            val transRebuildsBefore = tieredCache.rebuildCount
            val transCountBefore = tieredCache.transparentResortCount
            val opaqueCountBeforeTrans = tieredCache.opaqueResortCount
            val transparentConsumedBefore = blackhole.consumedCount

            val transparentStepNs = LongArray(sampleSteps)
            var lastTransparentBuckets =
                tieredCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) {
                    error("Tiered cache must not rebuild at origin")
                }
            var transStepIndex = 0
            for (sample in 0 until sampleSteps) {
                val sampleStart = System.nanoTime()
                for (rep in 0 until transparentStepsPerSample) {
                    val camX = if (transStepIndex % 2 == 0) 0.5f else 1.0f
                    transStepIndex++
                    lastTransparentBuckets =
                        tieredCache.getOrRebuild(1L, true, camX, 0f, 0f, false) {
                            error("Tiered cache must not rebuild on transparent-only step $transStepIndex")
                        }
                    blackhole.consume(lastTransparentBuckets.transparent.size)
                }
                transparentStepNs[sample] = (System.nanoTime() - sampleStart) / transparentStepsPerSample
            }
            assertTrue("Expected blackhole to consume transparent draw cache buckets", blackhole.consumedCount > transparentConsumedBefore)
            assertEquals(0L, tieredCache.rebuildCount - transRebuildsBefore)
            assertEquals(
                (sampleSteps * transparentStepsPerSample).toLong(),
                tieredCache.transparentResortCount - transCountBefore,
            )
            assertEquals(0L, tieredCache.opaqueResortCount - opaqueCountBeforeTrans)
            for (i in 1 until lastTransparentBuckets.transparent.size) {
                assertTrue(lastTransparentBuckets.transparent[i - 1].distSq >= lastTransparentBuckets.transparent[i].distSq)
            }

            // 3. Measure combined opaque-plus-transparent re-sorts (alternating +4.5 m / -4.5 m:
            // every step exceeds the 4.0 m opaque threshold while staying inside the 8.0 m rebuild radius).
            tieredCache.clear()
            val initialFullBuckets =
                tieredCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            val fullRebuildsBefore = tieredCache.rebuildCount
            val fullDistanceResortsBefore = tieredCache.distanceResortHits
            val fullTransBefore = tieredCache.transparentResortCount
            val fullOpaqueBefore = tieredCache.opaqueResortCount
            val fullConsumedBefore = blackhole.consumedCount

            val fullResortStepNs = LongArray(sampleSteps)
            var lastFullBuckets = initialFullBuckets
            for (step in 0 until sampleSteps) {
                val camX = if (step % 2 == 0) 4.5f else -4.5f
                val stepStart = System.nanoTime()
                lastFullBuckets =
                    tieredCache.getOrRebuild(1L, true, camX, 0f, 0f, false) {
                        error("Tiered cache must not rebuild on full-resort step $step")
                    }
                blackhole.consume(lastFullBuckets.opaque.size)
                blackhole.consume(lastFullBuckets.transparent.size)
                fullResortStepNs[step] = System.nanoTime() - stepStart
                assertSame(initialFullBuckets, lastFullBuckets)
            }
            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected blackhole to consume full-resort draw cache buckets", blackhole.consumedCount > fullConsumedBefore)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
            assertEquals(0L, tieredCache.rebuildCount - fullRebuildsBefore)
            assertEquals(sampleSteps.toLong(), tieredCache.distanceResortHits - fullDistanceResortsBefore)
            assertEquals(sampleSteps.toLong(), tieredCache.transparentResortCount - fullTransBefore)
            assertEquals(sampleSteps.toLong(), tieredCache.opaqueResortCount - fullOpaqueBefore)
            assertEquals(expectedOpaqueCount, lastFullBuckets.opaque.size)
            assertEquals(expectedTransparentCount, lastFullBuckets.transparent.size)
            for (i in 1 until lastFullBuckets.transparent.size) {
                assertTrue(lastFullBuckets.transparent[i - 1].distSq >= lastFullBuckets.transparent[i].distSq)
            }

            BenchmarkReporter.recordNanos(
                suite = "RetainedGlesDrawCacheTieringBenchmarkTest",
                metric = "transparent_resort_${objectCount}_objs",
                samplesNanos = transparentStepNs,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "RetainedGlesDrawCacheTieringBenchmarkTest",
                metric = "full_resort_${objectCount}_objs",
                samplesNanos = fullResortStepNs,
                unit = "ms",
            )

            // 4. Measure steady-state per-step heap allocations for transparent-only and full resorts.
            val noRebuild: () -> List<GlesDrawItem<String>> = {
                error("Tiered cache must not rebuild during allocation measurement")
            }
            val transparentAllocBudgetBytes = if (objectCount <= 1000) 1_024L else 2_048L
            val fullResortAllocBudgetBytes = if (objectCount <= 1000) 400_000L else 1_000_000L
            tieredCache.clear()
            val _ = tieredCache.getOrRebuild(1L, true, 0f, 0f, 0f, false) { buildSceneItems(0f, 0f, 0f) }
            BenchmarkReporter.recordAllocations(
                suite = "RetainedGlesDrawCacheTieringBenchmarkTest",
                metric = "transparent_resort_${objectCount}_objs_alloc_bytes",
                sampleCount = sampleSteps,
                warmupPasses = 4,
                maxAllowedBytes = transparentAllocBudgetBytes,
            ) { pass ->
                val camX = if (pass % 2 == 0) 0.5f else 1.0f
                val buckets = tieredCache.getOrRebuild(1L, true, camX, 0f, 0f, false, noRebuild)
                blackhole.consume(buckets.transparent.size)
            }
            BenchmarkReporter.recordAllocations(
                suite = "RetainedGlesDrawCacheTieringBenchmarkTest",
                metric = "full_resort_${objectCount}_objs_alloc_bytes",
                sampleCount = sampleSteps,
                warmupPasses = 4,
                maxAllowedBytes = fullResortAllocBudgetBytes,
            ) { pass ->
                val camX = if (pass % 2 == 0) 4.5f else -4.5f
                val buckets = tieredCache.getOrRebuild(1L, true, camX, 0f, 0f, false, noRebuild)
                blackhole.consume(buckets.opaque.size)
                blackhole.consume(buckets.transparent.size)
            }

            val sortedTransparentNs = transparentStepNs.sortedArray()
            val sortedFullNs = fullResortStepNs.sortedArray()
            val transparentMedianNs = sortedTransparentNs[sampleSteps / 2]
            val fullMedianNs = sortedFullNs[sampleSteps / 2]
            assertTrue(
                "Expected transparent-only re-sort (${transparentMedianNs}ns) to be faster than combined opaque+transparent re-sort (${fullMedianNs}ns) for $objectCount objects",
                transparentMedianNs < fullMedianNs,
            )
        }
    }
}
