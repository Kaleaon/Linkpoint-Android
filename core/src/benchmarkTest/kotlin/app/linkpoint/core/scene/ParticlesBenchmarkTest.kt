package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.Wire
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM benchmark for [ParticleParams.parse] and [ParticleEmitter.step] / [ParticleEmitter.sprites]
 * simulation across 16 seeded emitters over 60 frames.
 */
class ParticlesBenchmarkTest {

    private fun buildEmitterBlocks(count: Int): List<ByteArray> {
        val patterns = intArrayOf(
            ParticleParams.PATTERN_EXPLODE,
            ParticleParams.PATTERN_ANGLE_CONE,
            ParticleParams.PATTERN_ANGLE,
            ParticleParams.PATTERN_DROP,
        )
        return List(count) { idx ->
            Wire.particleBlock(
                pattern = patterns[idx % patterns.size],
                burstRate = 0.05f,
                burstPartCount = 6,
                speedMin = 0.6f,
                speedMax = 2.4f,
                accelZ = -0.35f + (idx % 3) * 0.4f,
                partMaxAge = 2.5f,
                startColor = floatArrayOf(1f, 0.75f, 0.25f, 0.95f),
                endColor = floatArrayOf(0.2f, 0.4f, 1f, 0.1f),
                startScale = 0.25f,
                endScale = 0.85f,
                textureId = UUID(0x6000L + idx, 0x7000L + idx),
                emissive = idx % 2 == 0,
            )
        }
    }

    @Test
    fun benchmarkParticleSystemSimulation() {
        val emitterCount = 16
        val framesPerSample = 60
        val dt = 1f / 60f
        val blocks = buildEmitterBlocks(emitterCount)
        val parsedParams = blocks.map { block ->
            val p = ParticleParams.parse(block)
            assertNotNull(p)
            p!!
        }
        val origins = List(emitterCount) { idx ->
            Vec3(100f + (idx % 4) * 5f, 100f + (idx / 4) * 5f, 25f + (idx % 3))
        }
        val rot = Quat.IDENTITY

        fun simulatePass(): Double {
            var spriteChecksum = 0.0
            val emitters = List(emitterCount) { idx ->
                val p = ParticleParams.parse(blocks[idx]) ?: parsedParams[idx]
                ParticleEmitter(params = p, seed = 42_000L + idx, maxLive = 300)
            }
            for (frame in 0 until framesPerSample) {
                for (i in emitters.indices) {
                    emitters[i].step(dt, origins[i], rot)
                    if (frame % 3 == 0) {
                        val sprites = emitters[i].sprites()
                        spriteChecksum += sprites.size
                        if (sprites.isNotEmpty()) {
                            spriteChecksum += sprites[0].x + sprites[0].sizeX
                        }
                    }
                }
            }
            return spriteChecksum
        }

        val warmupRounds = 4
        val sampleCount = 15

        repeat(warmupRounds) {
            assertTrue(simulatePass() > 0.0)
        }

        val samplesNs = LongArray(sampleCount)
        var checksum = 0.0
        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            checksum += simulatePass()
            samplesNs[s] = System.nanoTime() - t0
        }

        assertTrue("Expected positive particle checksum", checksum.isFinite() && checksum > 0.0)

        BenchmarkReporter.recordNanos(
            suite = "ParticlesBenchmarkTest",
            metric = "simulate_16_emitters_60_frames",
            samplesNanos = samplesNs,
            unit = "ms",
        )
    }
}
