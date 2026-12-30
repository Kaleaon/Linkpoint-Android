package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import com.sun.management.ThreadMXBean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID

/**
 * Deterministic pure-JVM microbenchmarks for [SecondaryPassVisibilityVolumes]:
 * - [SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum]
 * - [SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum]
 * - [SecondaryPassVisibilityVolumes.resolveLocalProbeCaptureRadius]
 * - Batched [SecondaryPassVisibilityVolumes.intersectsAny] across all five active secondary passes
 * - Steady-state allocation check via [ThreadMXBean] verifying zero heap allocations during
 *   [SecondaryPassVisibilityVolumes.intersectsAny]
 */
class SecondaryPassVisibilityVolumesBenchmarkTest {

    @Test
    fun benchmarkSecondaryPassVisibilityVolumesAndZeroAllocIntersectsAny() {
        val northPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 138f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val tiltedWaterPose = CameraPose(
            eye = Vec3(128f, 128f, 22f),
            center = Vec3(128f, 138f, 19f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 50f,
        )
        val mirror = ResolvedPlanarMirror(
            localId = 500L,
            planePoint = Vec3(128f, 134f, 25f),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(6f, 0.1f, 4f),
            clipDistance = 0.1f,
            ambiance = 0f,
            isDynamic = true,
            distSq = 36f,
        )
        val projectorA = SpotProjector(
            localId = 700L,
            texture = UUID(0x700L, 0x1L),
            origin = Vec3(128f, 126f, 27f),
            axis = Vec3(0f, -1f, 0f),
            right = Vec3(-1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            tanHalfFov = 0.5f,
            aspect = 1f,
            near = 0.2f,
            far = 30f,
            range = 29.8f,
            focus = 0f,
            ambiance = 0f,
            projLod = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            falloff = 1f,
            size = 30f,
            center = Vec3(128f, 126f, 27f),
        )
        val projectorB = projectorA.copy(
            localId = 701L,
            texture = UUID(0x701L, 0x2L),
            origin = Vec3(156f, 128f, 27f),
            axis = Vec3(1f, 0f, 0f),
            right = Vec3(0f, -1f, 0f),
            center = Vec3(156f, 128f, 27f),
        )

        val mirrorFrustum = SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum(
            cameraPose = northPose,
            mirror = mirror,
            cullFovDegrees = 68f,
            aspect = 16f / 9f,
            cameraNear = 0.25f,
            far = 128f,
        )
        val waterFrustum = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
            cameraPose = tiltedWaterPose,
            waterHeight = 20f,
            cullFovDegrees = 58f,
            aspect = 16f / 9f,
            cameraNear = 0.25f,
            far = 128f,
        )
        val probeRadius = SecondaryPassVisibilityVolumes.resolveLocalProbeCaptureRadius(
            scaleX = 24f,
            scaleY = 20f,
            scaleZ = 12f,
            drawDistanceMeters = 128f,
        )
        assertTrue(probeRadius >= SecondaryPassVisibilityVolumes.MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS)

        val volumes = SecondaryPassVisibilityVolumes().apply {
            setSunShadow(originX = 128f, originY = 128f, originZ = 25f, rangeMeters = 24f)
            setProjectorFrustums(
                listOf(
                    FrustumCuller.fromSpotProjector(projectorA),
                    FrustumCuller.fromSpotProjector(projectorB),
                ),
            )
            planarMirrorFrustum = mirrorFrustum
            waterReflectionFrustum = waterFrustum
            setLocalProbe(centerX = 192f, centerY = 128f, centerZ = 25f, captureRadiusMeters = probeRadius)
        }
        assertTrue("Expected all five secondary pass volumes active", volumes.hasAnyActiveVolume)
        assertTrue("Sun shadow hit", volumes.intersectsAny(128f, 112f, 25f, 1.5f))
        assertTrue("Projector hit", volumes.intersectsAny(168f, 128f, 27f, 1.5f))
        assertTrue("Mirror hit", volumes.intersectsAny(128f, 120f, 25f, 1.5f))
        assertTrue("Water reflection hit", volumes.intersectsAny(128f, 138f, 29f, 1.5f))
        assertTrue("Local probe hit", volumes.intersectsAny(192f, 135f, 25f, 1.5f))
        assertFalse("Far sphere outside all 5 passes", volumes.intersectsAny(10f, 10f, 90f, 1.5f))

        // Deterministic mix of hits across all 5 passes plus full-traversal misses.
        val queryCount = 512
        val xs = FloatArray(queryCount)
        val ys = FloatArray(queryCount)
        val zs = FloatArray(queryCount)
        val rs = FloatArray(queryCount)
        for (i in 0 until queryCount) {
            when (i and 7) {
                0 -> { // Sun shadow hit
                    xs[i] = 128f + ((i % 7) - 3) * 2f
                    ys[i] = 114f + (i % 5) * 2f
                    zs[i] = 25f
                }

                1 -> { // Projector B hit
                    xs[i] = 166f + (i % 6) * 1.5f
                    ys[i] = 128f + ((i % 3) - 1) * 1.5f
                    zs[i] = 27f
                }

                2 -> { // Planar mirror hit
                    xs[i] = 128f + ((i % 5) - 2) * 1.5f
                    ys[i] = 120f - (i % 4) * 2f
                    zs[i] = 25f
                }

                3 -> { // Water reflection hit
                    xs[i] = 128f + ((i % 5) - 2) * 1.5f
                    ys[i] = 138f + (i % 6) * 2f
                    zs[i] = 29f
                }

                4 -> { // Local probe hit
                    xs[i] = 192f + ((i % 5) - 2) * 2f
                    ys[i] = 134f + (i % 4) * 2f
                    zs[i] = 25f
                }

                else -> { // Miss across all five passes (exercises full worst-case traversal)
                    xs[i] = 12f + (i % 16) * 1.5f
                    ys[i] = 16f + ((i / 16) % 16) * 1.5f
                    zs[i] = 85f + (i % 5)
                }
            }
            rs[i] = 1.25f + (i % 4) * 0.25f
        }

        fun runFrustumBuildBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val delta = (i and 31) * 0.05f
                val pose = northPose.copy(eye = Vec3(128f + delta, 128f, 25f))
                val mf = SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum(
                    cameraPose = pose,
                    mirror = mirror,
                    cullFovDegrees = 68f,
                    aspect = 16f / 9f,
                    cameraNear = 0.25f,
                    far = 128f,
                )
                val wf = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
                    cameraPose = tiltedWaterPose.copy(eye = Vec3(128f + delta, 128f, 22f)),
                    waterHeight = 20f,
                    cullFovDegrees = 58f,
                    aspect = 16f / 9f,
                    cameraNear = 0.25f,
                    far = 128f,
                )
                val pr = SecondaryPassVisibilityVolumes.resolveLocalProbeCaptureRadius(
                    scaleX = 20f + delta,
                    scaleY = 18f + delta,
                    scaleZ = 10f,
                    drawDistanceMeters = 128f,
                )
                if (mf.intersectsSphere(128f, 120f, 25f, 1.5f)) acc++
                if (wf.intersectsSphere(128f, 138f, 29f, 1.5f)) acc++
                acc += pr.toRawBits().toLong() and 0xFFL
            }
            return acc
        }

        fun runIntersectsBatch(repeats: Int): Int {
            var hits = 0
            for (r in 0 until repeats) {
                for (i in 0 until queryCount) {
                    if (volumes.intersectsAny(xs[i], ys[i], zs[i], rs[i])) {
                        hits++
                    }
                }
            }
            return hits
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT
        repeat(20) {
            blackhole.consume(runFrustumBuildBatch(250))
            blackhole.consume(runIntersectsBatch(16))
        }

        val samples = 35
        val frustumBuildNs = LongArray(samples)
        val intersectsNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val buildAcc = runFrustumBuildBatch(500)
            frustumBuildNs[s] = System.nanoTime() - t0
            blackhole.consume(buildAcc)

            val t1 = System.nanoTime()
            val hits = runIntersectsBatch(32)
            intersectsNs[s] = System.nanoTime() - t1
            blackhole.consume(hits)
        }

        // Steady-state heap allocation verification for intersectsAny.
        val allocBean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        if (allocBean != null) {
            // Prime ThreadMXBean accounting before recording.
            val _ = allocBean.currentThreadAllocatedBytes
            val allocBytes = DoubleArray(samples)
            for (s in 0 until samples) {
                val before = allocBean.currentThreadAllocatedBytes
                val hits = runIntersectsBatch(8)
                val after = allocBean.currentThreadAllocatedBytes
                blackhole.consume(hits)
                allocBytes[s] = (after - before).coerceAtLeast(0L).toDouble()
            }
            val maxAlloc = allocBytes.max()
            BenchmarkReporter.recordSamples(
                suite = "SecondaryPassVisibilityVolumesBenchmarkTest",
                metric = "intersects_any_steady_state_alloc_bytes",
                unit = "bytes",
                samples = allocBytes,
            )
            assertEquals(
                "Expected zero heap allocations during steady-state SecondaryPassVisibilityVolumes.intersectsAny",
                0.0,
                maxAlloc,
                0.0,
            )
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "SecondaryPassVisibilityVolumesBenchmarkTest",
            metric = "build_secondary_pass_volumes_500x",
            samplesNanos = frustumBuildNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "SecondaryPassVisibilityVolumesBenchmarkTest",
            metric = "intersects_any_5_passes_16384_queries",
            samplesNanos = intersectsNs,
        )
    }
}
