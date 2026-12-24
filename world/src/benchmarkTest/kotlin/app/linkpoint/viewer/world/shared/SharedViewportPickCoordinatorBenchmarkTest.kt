package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.MultiHudState
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [SharedViewportPickCoordinator] using a synchronous [Executor]
 * over a populated scene and terrain heightmap.
 */
class SharedViewportPickCoordinatorBenchmarkTest {

    @Test
    fun benchmarkViewportTapAndDoubleTapPicking() {
        val scene = SceneStore()
        val primCount = 120
        val avatarCount = 8

        for (i in 0 until primCount) {
            val localId = 1_000L + i.toLong()
            val row = i / 12
            val col = i % 12
            val obj = SimObject(
                localId = localId,
                fullId = UUID(0x3100L, localId),
                pcode = PCode.PRIM,
                position = Vec3(62f + col * 2.2f, 70f + row * 2.4f, 23f + (i % 4) * 1.1f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1.1f, 1.1f, 1.3f),
                params = PrimParams(),
            )
            scene.putForTest(obj)
        }

        for (a in 0 until avatarCount) {
            val localId = 100L + a.toLong()
            val angle = (a * 2.0 * Math.PI / avatarCount).toFloat()
            val avatar = SimObject(
                localId = localId,
                fullId = UUID(0x3200L, localId),
                pcode = PCode.AVATAR,
                position = Vec3(74f + cos(angle) * 6f, 78f + sin(angle) * 6f, 23.5f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            )
            scene.putForTest(avatar)
        }

        val heightmap = Heightmap().apply {
            for (py in 3..5) {
                for (px in 3..5) {
                    val heights = FloatArray(256) { idx ->
                        val lx = idx % 16
                        val ly = idx / 16
                        21.5f + 0.12f * lx + 0.08f * ly
                    }
                    put(TerrainPatch(px, py, heights))
                }
            }
        }

        val pose = CameraPose(
            eye = Vec3(74f, 58f, 30f),
            center = Vec3(74f, 78f, 24f),
            up = Vec3(0f, 0f, 1f),
        )

        val hudControls = SharedHudControlCoordinator(
            multiHudState = MultiHudState(),
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1080 to 1920 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        var worldHitCount = 0L
        var doubleTapHitCount = 0L
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = CameraRig(),
            hudControls = hudControls,
            pickingSupport = support,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { pose },
            targetProvider = { pose.center },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { false },
            setDiagnosticPickMode = {},
            ownLocalIdProvider = { null },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = {
                { hit ->
                    worldHitCount += hit.obj.localId
                }
            },
            onDiagnosticPickProvider = { null },
            pickExecutor = Executor { it.run() },
            heightmapProvider = { heightmap },
            onWorldDoubleTapProvider = {
                { pos ->
                    doubleTapHitCount += pos.x.toBits().toLong() + pos.z.toBits().toLong()
                }
            },
        )

        val tapCoords = arrayOf(
            360f to 780f,
            540f to 960f,
            720f to 840f,
            480f to 1080f,
            600f to 920f,
            420f to 1020f,
            660f to 980f,
            540f to 1140f,
        )

        try {
            val warmupIterations = 12
            val sampleCount = 35
            val batchSize = 8
            var sink = 0L

            repeat(warmupIterations) { idx ->
                val (tx, ty) = tapCoords[idx % tapCoords.size]
                val _ = coordinator.dispatchViewportTap(null, tx, ty, 1080, 1920) { it() }
                val _ = coordinator.dispatchViewportDoubleTap(null, tx, ty, 1080, 1920) { it() }
            }

            val tapSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                for (b in 0 until batchSize) {
                    val (tx, ty) = tapCoords[(s + b) % tapCoords.size]
                    val _ = coordinator.dispatchViewportTap(null, tx, ty, 1080, 1920) { it() }
                }
                tapSamples[s] = (System.nanoTime() - start) / batchSize
                sink = sink xor worldHitCount
            }

            val doubleTapSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                for (b in 0 until batchSize) {
                    val (tx, ty) = tapCoords[(s + b) % tapCoords.size]
                    val _ = coordinator.dispatchViewportDoubleTap(null, tx, ty, 1080, 1920) { it() }
                }
                doubleTapSamples[s] = (System.nanoTime() - start) / batchSize
                sink = sink xor doubleTapHitCount
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)
            assertTrue("Expected at least one world pick hit", worldHitCount != 0L)
            assertTrue("Expected at least one double-tap hit", doubleTapHitCount != 0L)

            BenchmarkReporter.recordNanos(
                suite = "SharedViewportPickCoordinatorBenchmarkTest",
                metric = "dispatch_viewport_tap_120_prims_8_avatars",
                samplesNanos = tapSamples,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedViewportPickCoordinatorBenchmarkTest",
                metric = "dispatch_viewport_double_tap_scene_and_terrain",
                samplesNanos = doubleTapSamples,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
        } finally {
            pool.clear()
        }
    }
}
