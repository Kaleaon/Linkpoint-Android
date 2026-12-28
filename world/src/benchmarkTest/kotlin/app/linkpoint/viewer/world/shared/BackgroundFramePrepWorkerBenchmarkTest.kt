package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [BackgroundFramePrepWorker] covering background scene-culling
 * scheduling/consumption and lock-free freshness cache checks.
 */
class BackgroundFramePrepWorkerBenchmarkTest {

    @Test
    fun benchmarkScheduleConsumeAndFreshnessCheck() {
        val scene = SceneStore()
        val selfAvatarId = UUID(0x7000L, 1L)
        val selfLocalId = 1L
        val avatarCount = 16
        val worldObjectCount = 800

        for (a in 0 until avatarCount) {
            val localId = (a + 1).toLong()
            val angle = (a * 2.0 * Math.PI / avatarCount).toFloat()
            val radius = if (a == 0) 0f else 8f + (a % 8) * 7f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = if (a == 0) selfAvatarId else UUID(0x7000L, localId),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f + cos(angle) * radius, 128f + sin(angle) * radius, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 1.8f),
                ),
            )
        }

        for (i in 0 until worldObjectCount) {
            val localId = 10_000L + i.toLong()
            val angle = i * 2.399963f
            val radius = 6f + (i % 90).toFloat()
            val scale = 0.6f + (i % 7) * 0.4f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0x7100L, localId),
                    pcode = PCode.PRIM,
                    position = Vec3(128f + cos(angle) * radius, 128f + sin(angle) * radius, 23f + (i % 12) * 0.7f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(scale, scale, scale),
                    sculpt = if (i % 3 == 0) SculptInfo(UUID(0x7200L, localId), type = 5) else null,
                ),
            )
        }

        val poseCount = 8
        val camPos = Vec3(128f, 128f, 27f)
        val forwards = Array(poseCount) { idx ->
            val angle = (idx * 2.0 * Math.PI / poseCount).toFloat()
            Vec3(cos(angle), sin(angle), -0.05f)
        }
        val cullers = Array(poseCount) { idx ->
            val fwd = forwards[idx]
            FrustumCuller.fromCamera(
                CameraPose(
                    eye = camPos,
                    center = Vec3(camPos.x + fwd.x * 32f, camPos.y + fwd.y * 32f, camPos.z + fwd.z * 32f),
                    up = Vec3(0f, 0f, 1f),
                    fovYDegrees = 60f,
                ),
                aspect = 16f / 9f,
                near = 0.1f,
                far = 192f,
            )
        }

        val filter = RenderDebugFilter()
        val worker = BackgroundFramePrepWorker(threadName = "bench-frame-prep")
        try {
            val warmupIterations = 8
            val sampleCount = 35
            val scheduleBatch = 4
            var sink = 0L

            repeat(warmupIterations) { idx ->
                val p = idx % poseCount
                worker.schedule(
                    scene = scene,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    culler = cullers[p],
                    filter = filter,
                    selfLocalId = selfLocalId,
                    isMouselook = false,
                    waterHiddenLocalIds = emptySet(),
                    isJellyDolledSnapshot = emptySet(),
                    selfAvatarId = selfAvatarId,
                    camForward = forwards[p],
                )
                assertTrue(worker.awaitPredictivePreloadIdleForTest(5_000L))
                val result = worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    camForward = forwards[p],
                )
                assertNotNull(result)
                sink += (result?.candidates?.size ?: 0).toLong()
            }

            val scheduleSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until scheduleBatch) {
                    val p = (s * scheduleBatch + b) % poseCount
                    worker.schedule(
                        scene = scene,
                        camPos = camPos,
                        drawDistanceMeters = 128f,
                        culler = cullers[p],
                        filter = filter,
                        selfLocalId = selfLocalId,
                        isMouselook = false,
                        waterHiddenLocalIds = emptySet(),
                        isJellyDolledSnapshot = emptySet(),
                        selfAvatarId = selfAvatarId,
                        camForward = forwards[p],
                    )
                    assertTrue(worker.awaitPredictivePreloadIdleForTest(5_000L))
                    val result = worker.consumeIfFresh(
                        sceneVersion = scene.structuralVersion,
                        camPos = camPos,
                        drawDistanceMeters = 128f,
                        isMouselook = false,
                        filter = filter,
                        selfLocalId = selfLocalId,
                        camForward = forwards[p],
                    )
                    localSink += (result?.candidates?.size ?: 0).toLong()
                }
                scheduleSamples[s] = (System.nanoTime() - start) / scheduleBatch
                sink = sink xor localSink
            }

            // Populate latest snapshot once, then benchmark lock-free hasFreshOrInFlight checks.
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = cullers[0],
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                selfAvatarId = selfAvatarId,
                camForward = forwards[0],
            )
            assertTrue(worker.awaitPredictivePreloadIdleForTest(5_000L))

            val freshnessBatch = 2_000
            val freshnessSamples = LongArray(sampleCount)
            val sceneVersion = scene.structuralVersion
            repeat(warmupIterations) {
                var warmHits = 0L
                for (b in 0 until freshnessBatch) {
                    if (worker.hasFreshOrInFlight(
                            sceneVersion = sceneVersion,
                            camPos = camPos,
                            drawDistanceMeters = 128f,
                            isMouselook = false,
                            filter = filter,
                            selfLocalId = selfLocalId,
                            camForward = forwards[0],
                        )
                    ) {
                        warmHits++
                    }
                }
                sink = sink xor warmHits
            }
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var hits = 0L
                for (b in 0 until freshnessBatch) {
                    if (worker.hasFreshOrInFlight(
                            sceneVersion = sceneVersion,
                            camPos = camPos,
                            drawDistanceMeters = 128f,
                            isMouselook = false,
                            filter = filter,
                            selfLocalId = selfLocalId,
                            camForward = forwards[0],
                        )
                    ) {
                        hits++
                    }
                }
                freshnessSamples[s] = System.nanoTime() - start
                sink = sink xor hits
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = "BackgroundFramePrepWorkerBenchmarkTest",
                metric = "schedule_await_and_consume_816_objects",
                samplesNanos = scheduleSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "BackgroundFramePrepWorkerBenchmarkTest",
                metric = "has_fresh_or_in_flight_2000_checks",
                samplesNanos = freshnessSamples,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
        } finally {
            worker.shutdown()
        }
    }
}
