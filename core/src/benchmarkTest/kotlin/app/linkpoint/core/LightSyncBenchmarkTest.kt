package app.linkpoint.core

import app.linkpoint.core.scene.FadedNearbyLight
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.LightCandidate
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LightSyncGate
import app.linkpoint.core.scene.NearbyLight
import app.linkpoint.core.scene.NearbyLightFader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveFilamentLights
import app.linkpoint.core.scene.resolveFilamentLightsInto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM microbenchmark comparing baseline un-gated light sync against dirty-gated + scratch-buffer
 * light sync over 100 region lights and 1,000 stationary and active frames.
 *
 * Run via: `./gradlew :core:benchmarkTest --tests "*LightSyncBenchmarkTest*"`
 */
class LightSyncBenchmarkTest {
    private val dt = 1f / 60f

    private fun buildLitScene(lightCount: Int): SceneStore {
        val store = SceneStore()
        for (i in 1..lightCount) {
            val angle = i * 0.37
            val radius = 5f + (i % 25) * 2.5f
            val x = 128f + (kotlin.math.cos(angle) * radius).toFloat()
            val y = 128f + (kotlin.math.sin(angle) * radius).toFloat()
            val z = 24f + (i % 5) * 1.5f
            store.putForTest(
                SimObject(
                    localId = i.toLong(),
                    pcode = PCode.PRIM,
                    position = Vec3(x, y, z),
                    light = LightParams(
                        colorR = 1f,
                        colorG = 0.9f,
                        colorB = 0.75f,
                        intensity = 0.8f + (i % 3) * 0.1f,
                        radius = 8f + (i % 12).toFloat(),
                        falloff = 0.75f,
                        cutoff = 0f,
                    ),
                ),
            )
        }
        return store
    }

    @Test
    fun benchmarkLightSyncBaselineVsGatedAndReusedScratch() {
        val lightCount = 100
        val warmupFrames = 200
        val measureFrames = 1_000
        val store = buildLitScene(lightCount)
        val baseCam = Vec3(128f, 128f, 25f)

        fun runBaseline(frames: Int, movingCamera: Boolean): Pair<Long, Int> {
            val fader = NearbyLightFader()
            // Settle fades first so stationary frames represent steady state.
            val settleCandidates = store.lightObjects().mapNotNull { o ->
                val light = o.light ?: return@mapNotNull null
                val wt = store.worldTransform(o) ?: return@mapNotNull null
                LightCandidate(o.localId, wt.first, light, rotation = wt.second, lightImage = o.lightImage)
            }
            repeat(15) {
                val _ = fader.update(settleCandidates, baseCam, 96f, deferred = true, frameIntervalSeconds = dt)
            }

            var checksum = 0
            val startNs = System.nanoTime()
            for (frame in 0 until frames) {
                val cam = if (movingCamera) {
                    Vec3(baseCam.x + (frame % 32) * 0.1f, baseCam.y, baseCam.z)
                } else {
                    baseCam
                }
                val candidates = ArrayList<LightCandidate>()
                for (o in store.lightObjects()) {
                    val light = o.light ?: continue
                    val wt = store.worldTransform(o) ?: continue
                    candidates += LightCandidate(o.localId, wt.first, light, rotation = wt.second, lightImage = o.lightImage)
                }
                val faded = fader.update(candidates, cam, 96f, deferred = true, frameIntervalSeconds = dt)
                val specs = resolveFilamentLights(
                    faded.map { NearbyLight(it.localId, it.position, it.params, it.distance, it.rotation, it.lightImage) },
                )
                checksum += specs.size
            }
            return (System.nanoTime() - startNs) to checksum
        }

        fun runOptimized(frames: Int, movingCamera: Boolean): Pair<Long, Int> {
            val fader = NearbyLightFader()
            val gate = LightSyncGate()
            val candidatesScratch = ArrayList<LightCandidate>(lightCount)
            val fadedScratch = ArrayList<FadedNearbyLight>(lightCount)
            val nearbyScratch = ArrayList<NearbyLight>(lightCount)
            val specsScratch = ArrayList<FilamentLightSpec>(lightCount)
            var lastSpecCount = 0

            fun syncOnce(camX: Float, camY: Float, camZ: Float) {
                val sceneVersion = store.version
                if (!gate.shouldSync(
                        sceneVersion = sceneVersion,
                        camX = camX,
                        camY = camY,
                        camZ = camZ,
                        targetX = 128f,
                        targetY = 138f,
                        targetZ = 25f,
                        maxLocalLights = 24,
                        maxLightRangeMeters = 96f,
                        allowProjectorPrefetch = true,
                        effectiveSpotShadowDetail = 2,
                        effectiveBatterySaver = false,
                        gpuOverloaded = false,
                        hasActiveFades = fader.hasActiveFades,
                        allowPendingProjectorRetry = false,
                    )
                ) {
                    return
                }
                val cam = Vec3(camX, camY, camZ)
                candidatesScratch.clear()
                store.forEachLightObject { o ->
                    val light = o.light ?: return@forEachLightObject
                    val wt = store.worldTransform(o) ?: return@forEachLightObject
                    candidatesScratch += LightCandidate(o.localId, wt.first, light, rotation = wt.second, lightImage = o.lightImage)
                }
                fader.updateInto(fadedScratch, candidatesScratch, cam, 96f, deferred = true, frameIntervalSeconds = dt)
                nearbyScratch.clear()
                for (i in 0 until fadedScratch.size) {
                    val f = fadedScratch[i]
                    nearbyScratch += NearbyLight(f.localId, f.position, f.params, f.distance, f.rotation, f.lightImage)
                }
                resolveFilamentLightsInto(nearbyScratch, specsScratch)
                lastSpecCount = specsScratch.size
                gate.recordSynced(
                    sceneVersion = sceneVersion,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    targetX = 128f,
                    targetY = 138f,
                    targetZ = 25f,
                    maxLocalLights = 24,
                    maxLightRangeMeters = 96f,
                    allowProjectorPrefetch = true,
                    effectiveSpotShadowDetail = 2,
                    effectiveBatterySaver = false,
                    gpuOverloaded = false,
                    hasPendingProjectorTextures = false,
                )
            }

            // Settle fades before measuring.
            repeat(15) { syncOnce(baseCam.x, baseCam.y, baseCam.z) }

            var checksum = 0
            val startNs = System.nanoTime()
            for (frame in 0 until frames) {
                val camX = if (movingCamera) baseCam.x + (frame % 32) * 0.1f else baseCam.x
                syncOnce(camX, baseCam.y, baseCam.z)
                checksum += lastSpecCount
            }
            return (System.nanoTime() - startNs) to checksum
        }

        // Warmup JIT
        val _ = runBaseline(warmupFrames, movingCamera = false)
        val _ = runOptimized(warmupFrames, movingCamera = false)
        val _ = runBaseline(warmupFrames, movingCamera = true)
        val _ = runOptimized(warmupFrames, movingCamera = true)

        val (baseStationaryNs, baseStationaryCheck) = runBaseline(measureFrames, movingCamera = false)
        val (optStationaryNs, optStationaryCheck) = runOptimized(measureFrames, movingCamera = false)
        val (baseActiveNs, baseActiveCheck) = runBaseline(measureFrames, movingCamera = true)
        val (optActiveNs, optActiveCheck) = runOptimized(measureFrames, movingCamera = true)

        assertEquals("stationary spec counts must match", baseStationaryCheck, optStationaryCheck)
        assertEquals("active spec counts must match", baseActiveCheck, optActiveCheck)

        val stationarySpeedup = baseStationaryNs.toDouble() / optStationaryNs.coerceAtLeast(1L).toDouble()
        val activeSpeedup = baseActiveNs.toDouble() / optActiveNs.coerceAtLeast(1L).toDouble()
        println(
            String.format(
                "LIGHT_SYNC_BENCH lights=%d frames=%d stationary: baseline=%.2fms optimized=%.2fms (%.1fx) | active: baseline=%.2fms optimized=%.2fms (%.2fx)",
                lightCount,
                measureFrames,
                baseStationaryNs / 1_000_000.0,
                optStationaryNs / 1_000_000.0,
                stationarySpeedup,
                baseActiveNs / 1_000_000.0,
                optActiveNs / 1_000_000.0,
                activeSpeedup,
            ),
        )
        assertTrue(
            "stationary gated light sync must be substantially faster than baseline (speedup=${stationarySpeedup}x)",
            stationarySpeedup > 5.0,
        )
    }
}
