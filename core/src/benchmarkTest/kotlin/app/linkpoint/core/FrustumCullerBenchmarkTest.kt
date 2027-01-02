package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-JVM benchmark for [FrustumCuller.fromCamera], [FrustumCuller.intersectsSphere],
 * and [FrustumCuller.intersectsAabb] across deterministic batches of scene bounds.
 */
class FrustumCullerBenchmarkTest {

    @Test
    fun benchmarkFrustumCullerBuildAndBatchIntersection() {
        val poseCount = 16
        val poses = List(poseCount) { idx ->
            val angle = (idx * 2.0 * Math.PI / poseCount).toFloat()
            val eye = Vec3(128f + cos(angle) * 20f, 128f + sin(angle) * 20f, 28f)
            val center = Vec3(eye.x + cos(angle) * 32f, eye.y + sin(angle) * 32f, 24f)
            CameraPose(eye = eye, center = center, up = Vec3(0f, 0f, 1f), fovYDegrees = 60f)
        }

        val objectCount = 4_000
        val sphereX = FloatArray(objectCount)
        val sphereY = FloatArray(objectCount)
        val sphereZ = FloatArray(objectCount)
        val sphereR = FloatArray(objectCount)
        val aabbMinX = FloatArray(objectCount)
        val aabbMinY = FloatArray(objectCount)
        val aabbMinZ = FloatArray(objectCount)
        val aabbMaxX = FloatArray(objectCount)
        val aabbMaxY = FloatArray(objectCount)
        val aabbMaxZ = FloatArray(objectCount)

        // Deterministic spread across a 256x256x80 region so ~25-40% are inside the frustum.
        for (i in 0 until objectCount) {
            val x = ((i * 73) % 256).toFloat() + 0.5f
            val y = ((i * 137) % 256).toFloat() + 0.5f
            val z = ((i * 29) % 80).toFloat() + 2f
            val r = 0.5f + (i % 7) * 0.45f
            sphereX[i] = x
            sphereY[i] = y
            sphereZ[i] = z
            sphereR[i] = r
            aabbMinX[i] = x - r
            aabbMinY[i] = y - r
            aabbMinZ[i] = z - r
            aabbMaxX[i] = x + r
            aabbMaxY[i] = y + r
            aabbMaxZ[i] = z + r
        }

        val culler = FrustumCuller.fromCamera(poses.first(), aspect = 16f / 9f, near = 0.1f, far = 256f)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT past HotSpot C2 compilation threshold (>10k calls) before timed samples.
        val warmupPasses = 20
        val warmupCameraBuilds = 2_000
        repeat(warmupPasses) {
            var vis = 0
            for (i in 0 until objectCount) {
                if (culler.intersectsSphere(sphereX[i], sphereY[i], sphereZ[i], sphereR[i])) vis++
                if (culler.intersectsAabb(
                        aabbMinX[i],
                        aabbMinY[i],
                        aabbMinZ[i],
                        aabbMaxX[i],
                        aabbMaxY[i],
                        aabbMaxZ[i],
                    )
                ) {
                    vis++
                }
            }
            assertTrue(vis > 0)
            repeat(warmupCameraBuilds) { idx ->
                val built = FrustumCuller.fromCamera(poses[idx % poseCount], aspect = 16f / 9f, near = 0.1f, far = 256f)
                blackhole.consume(built)
            }
        }

        // 40 samples so the reporter's nearest-rank p95 is the 38th sample, not the max
        // (at 15 samples p95 == max, so one scheduler/GC pause hard-fails the gate).
        // Each intersection sample repeats the 4,000-bound pass and is divided back down,
        // keeping the reported unit "ms per 4,000 bounds" comparable to the baseline
        // median while making a single pause a small fraction of a multi-ms sample
        // instead of 25-50x a ~50-135 us single pass.
        val samples = 40
        val intersectionPassesPerSample = 60
        val cameraBuildsPerSample = 2_000
        val buildSamplesNs = LongArray(samples)
        val sphereSamplesNs = LongArray(samples)
        val aabbSamplesNs = LongArray(samples)
        var visibleSpheresTotal = 0
        var visibleAabbsTotal = 0

        val allocCullers = Array(poseCount) { idx ->
            FrustumCuller.fromCamera(poses[idx], aspect = 16f / 9f, near = 0.1f, far = 256f)
        }

        // Isolate zero-allocation intersection loops from fromCamera allocation churn.
        for (s in 0 until samples) {
            val activeCuller = allocCullers[s % poseCount]
            val t1 = System.nanoTime()
            var visS = 0
            repeat(intersectionPassesPerSample) {
                for (i in 0 until objectCount) {
                    if (activeCuller.intersectsSphere(sphereX[i], sphereY[i], sphereZ[i], sphereR[i])) visS++
                }
            }
            sphereSamplesNs[s] = (System.nanoTime() - t1) / intersectionPassesPerSample
            visibleSpheresTotal += visS
        }

        for (s in 0 until samples) {
            val activeCuller = allocCullers[s % poseCount]
            val t2 = System.nanoTime()
            var visA = 0
            repeat(intersectionPassesPerSample) {
                for (i in 0 until objectCount) {
                    if (activeCuller.intersectsAabb(
                            aabbMinX[i],
                            aabbMinY[i],
                            aabbMinZ[i],
                            aabbMaxX[i],
                            aabbMaxY[i],
                            aabbMaxZ[i],
                        )
                    ) {
                        visA++
                    }
                }
            }
            aabbSamplesNs[s] = (System.nanoTime() - t2) / intersectionPassesPerSample
            visibleAabbsTotal += visA
        }

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            for (k in 0 until cameraBuildsPerSample) {
                val built = FrustumCuller.fromCamera(poses[k % poseCount], aspect = 16f / 9f, near = 0.1f, far = 256f)
                blackhole.consume(built)
            }
            buildSamplesNs[s] = System.nanoTime() - t0
        }

        val expectedBuilds = (warmupPasses.toLong() * warmupCameraBuilds) + (samples.toLong() * cameraBuildsPerSample)
        val flushedBlackhole = blackhole.flush()
        assertEquals("Expected every fromCamera result to be consumed by blackhole", expectedBuilds, blackhole.consumedCount)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
        assertTrue("Expected visible spheres across samples", visibleSpheresTotal > 0)
        assertTrue("Expected visible AABBs across samples", visibleAabbsTotal > 0)

        BenchmarkReporter.recordAllocations(
            suite = "FrustumCullerBenchmarkTest",
            metric = "intersects_sphere_4000_bounds_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 0L,
        ) { pass ->
            val activeCuller = allocCullers[pass % poseCount]
            var vis = 0
            for (i in 0 until objectCount) {
                if (activeCuller.intersectsSphere(sphereX[i], sphereY[i], sphereZ[i], sphereR[i])) vis++
            }
            blackhole.consume(vis)
        }
        BenchmarkReporter.recordAllocations(
            suite = "FrustumCullerBenchmarkTest",
            metric = "intersects_aabb_4000_bounds_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 0L,
        ) { pass ->
            val activeCuller = allocCullers[pass % poseCount]
            var vis = 0
            for (i in 0 until objectCount) {
                if (activeCuller.intersectsAabb(
                        aabbMinX[i],
                        aabbMinY[i],
                        aabbMinZ[i],
                        aabbMaxX[i],
                        aabbMaxY[i],
                        aabbMaxZ[i],
                    )
                ) {
                    vis++
                }
            }
            blackhole.consume(vis)
        }

        BenchmarkReporter.recordNanos(
            suite = "FrustumCullerBenchmarkTest",
            metric = "from_camera_2000_builds",
            samplesNanos = buildSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "FrustumCullerBenchmarkTest",
            metric = "intersects_sphere_4000_bounds",
            samplesNanos = sphereSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "FrustumCullerBenchmarkTest",
            metric = "intersects_aabb_4000_bounds",
            samplesNanos = aabbSamplesNs,
            unit = "ms",
        )
    }
}
