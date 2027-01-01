package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic pure-Kotlin JVM microbenchmark for per-frame split-pass EEP sky and cloud
 * uniform/texture synchronization in [GlesEepSkyState].
 */
class GlesEepSkyStateBenchmarkTest {
    @Test
    fun benchmarkEepSkyStateUpdateAndCloudScroll() {
        val regionEnv = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0)
        val envSamples = Array(8) { idx ->
            regionEnv.sample(idx * 1800.0)
        }
        val residentTextures = HashMap<UUID, GlesResolvedSkyTexture>(16)
        var nextGlId = 100
        for (sample in envSamples) {
            sample.sky.sunId?.let { id ->
                val _ = residentTextures.putIfAbsent(id, GlesResolvedSkyTexture(nextGlId++, isSrgb = true))
            }
            sample.skyNext.sunId?.let { id ->
                val _ = residentTextures.putIfAbsent(id, GlesResolvedSkyTexture(nextGlId++, isSrgb = true))
            }
            val _ = residentTextures.putIfAbsent(sample.sky.moonId, GlesResolvedSkyTexture(nextGlId++, isSrgb = true))
            val _ = residentTextures.putIfAbsent(sample.sky.rainbowId, GlesResolvedSkyTexture(nextGlId++, isSrgb = true))
            val _ = residentTextures.putIfAbsent(sample.sky.haloId, GlesResolvedSkyTexture(nextGlId++, isSrgb = true))
            val _ = residentTextures.putIfAbsent(sample.sky.cloudId, GlesResolvedSkyTexture(nextGlId++, isSrgb = false))
            val _ = residentTextures.putIfAbsent(sample.skyNext.cloudId, GlesResolvedSkyTexture(nextGlId++, isSrgb = false))
        }

        val skyState = GlesEepSkyState()
        val activeTextures = HashSet<UUID>(16)
        val fetchTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture? = { id, _ ->
            residentTextures[id]
        }
        val peekTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture? = { id, _ ->
            residentTextures[id]
        }
        var releasedTouches = 0L
        val onTouchReleased: (UUID) -> Unit = { _ -> releasedTouches++ }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runSkyUpdateAndScrollBatch(iterations: Int, timeBaseSeconds: Float): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val sample = envSamples[i % envSamples.size]
                val t = timeBaseSeconds + i * (1f / 60f)
                skyState.update(
                    sample = sample,
                    timeSeconds = t,
                    fetchTexture = fetchTexture,
                    peekTexture = peekTexture,
                    onTouchReleasedTexture = onTouchReleased,
                )
                skyState.stepCloudScroll(t + 1f / 120f)
                activeTextures.clear()
                skyState.collectActiveTextures(activeTextures)
                if ((i and 31) == 31 && skyState.cloudNoiseGlId != 0) {
                    val oldId = skyState.cloudNoiseGlId
                    skyState.onBeforeDestroyTexture(oldId, replacementGlId = oldId, replacementIsSrgb = false)
                }
                acc += skyState.sunTextureGlId.toLong() +
                    skyState.cloudNoiseGlId.toLong() +
                    skyState.cloudPosDensity1[0].toBits().toLong() +
                    activeTextures.size.toLong() +
                    if (skyState.shouldDrawClouds) 1L else 0L
            }
            return acc
        }

        // Sanity check that cloud and sky bindings resolve cleanly.
        val sanityAcc = runSkyUpdateAndScrollBatch(iterations = 4, timeBaseSeconds = 0f)
        assertTrue("Expected non-zero sky state accumulator", sanityAcc != 0L)
        assertTrue("Expected active EEP sky/cloud textures", activeTextures.isNotEmpty())

        // Warmup JIT
        repeat(12) { w ->
            blackhole.consume(runSkyUpdateAndScrollBatch(iterations = 250, timeBaseSeconds = w * 10f))
        }

        val samples = 35
        val updateSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc = runSkyUpdateAndScrollBatch(iterations = 1_000, timeBaseSeconds = 100f + s * 20f)
            updateSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesEepSkyStateBenchmarkTest",
            metric = "eep_sky_state_update_and_cloud_scroll_1000_frames",
            samplesNanos = updateSamplesNs,
        )
    }
}
