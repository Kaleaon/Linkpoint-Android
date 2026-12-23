package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM microbenchmark for [CinematicLook] grade resolution, split-wipe frustums, and preset JSON codec.
 */
class CinematicLookBenchmarkTest {
    @Test
    fun benchmarkResolveSplitWipeAndPresetCodec() {
        val filters = PhotoLookFilter.entries
        val curves = ToneMapperCurve.entries
        val settingsBatch = List(24) { idx ->
            CinematicLookSettings(
                lookFilter = filters[idx % filters.size],
                toneMapper = curves[idx % curves.size],
                exposureEv = -1.0f + (idx % 10) * 0.2f,
                contrast = 0.8f + (idx % 6) * 0.1f,
                saturation = 0.6f + (idx % 8) * 0.15f,
                temperature = -0.4f + (idx % 9) * 0.1f,
                tint = -0.2f + (idx % 5) * 0.1f,
                shadowsBalance = -0.3f + (idx % 7) * 0.1f,
                midtonesBalance = -0.2f + (idx % 5) * 0.1f,
                highlightsBalance = -0.3f + (idx % 7) * 0.1f,
                dofEnabled = idx % 2 == 0,
                dofFocusDistanceMeters = 1.5f + idx * 0.5f,
                dofApertureFStop = 1.8f + (idx % 5) * 0.8f,
                vignetteEnabled = idx % 3 == 0,
                bloomAnamorphism = 0.5f + (idx % 4) * 0.5f,
                bloomLensFlare = idx % 4 == 0,
            )
        }
        val presets = settingsBatch.mapIndexed { idx, s ->
            SavedLookPreset(id = "preset_$idx", name = "Look Preset $idx", settings = s)
        }
        val encodedPresets = CinematicLookCodec.encodePresets(presets)
        assertEquals(presets.size, CinematicLookCodec.decodePresets(encodedPresets).size)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runResolveAndFrustumBatch(rounds: Int): Long {
            var acc = 0L
            for (r in 0 until rounds) {
                for ((idx, s) in settingsBatch.withIndex()) {
                    val grade = CinematicLook.resolve(s, ToneMapperCurve.ACES)
                    val weights = CinematicLook.threeWayWeights(grade)
                    val frustums = CinematicLook.computeSplitWipeFrustums(
                        fovYDegrees = 60.0,
                        aspect = 16.0 / 9.0,
                        near = 0.1,
                        far = 512.0,
                        splitRatio = 0.1f + (idx % 9) * 0.1f,
                    )
                    acc += grade.exposureEv.toBits().toLong() +
                        weights.shadows[0].toBits().toLong() +
                        frustums.left.right.toBits()
                }
            }
            return acc
        }

        fun runPresetCodecBatch(rounds: Int): Long {
            var acc = 0L
            for (r in 0 until rounds) {
                val json = CinematicLookCodec.encodePresets(presets)
                val decoded = CinematicLookCodec.decodePresets(json)
                acc += json.length.toLong() + decoded.size.toLong()
            }
            return acc
        }

        // Warmup JIT
        repeat(10) {
            blackhole.consume(runResolveAndFrustumBatch(rounds = 30))
            blackhole.consume(runPresetCodecBatch(rounds = 4))
        }

        val samples = 25
        val resolveSamplesNs = LongArray(samples)
        val codecSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val resolveAcc = runResolveAndFrustumBatch(rounds = 150)
            resolveSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(resolveAcc)

            val t1 = System.nanoTime()
            val codecAcc = runPresetCodecBatch(rounds = 20)
            codecSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(codecAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "CinematicLookBenchmarkTest",
            metric = "resolve_threeway_splitwipe_3600_calls",
            samplesNanos = resolveSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "CinematicLookBenchmarkTest",
            metric = "preset_json_roundtrip_24_presets_x20",
            samplesNanos = codecSamplesNs,
        )
    }
}
