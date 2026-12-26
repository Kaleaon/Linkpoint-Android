package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.Wire
import com.sun.management.ThreadMXBean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID

/**
 * Pure-JVM benchmark for [ParticleParams.parse], SoA [ParticleEmitter.step], linear `O(L)` burst
 * expiry, and zero-allocation packed sprite export via [ParticleEmitter.packSprites] /
 * [ParticleBatchSet].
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

    private fun buildExtendedBlendEmitterBlock(
        pattern: Int,
        accelZ: Float,
        textureId: UUID,
        emissive: Boolean,
        blendSrc: Int,
        blendDst: Int,
    ): ByteArray {
        val legacy = Wire.particleBlock(
            pattern = pattern,
            burstRate = 0.05f,
            burstPartCount = 6,
            speedMin = 0.6f,
            speedMax = 2.4f,
            accelZ = accelZ,
            partMaxAge = 2.5f,
            startColor = floatArrayOf(1f, 0.75f, 0.25f, 0.95f),
            endColor = floatArrayOf(0.2f, 0.4f, 1f, 0.1f),
            startScale = 0.25f,
            endScale = 0.85f,
            textureId = textureId,
            emissive = emissive,
        )
        // Wrap the 86-byte legacy block into the 96-byte extended PSBlock format with FLAG_BLEND_EXT
        // (4-byte SYS_SIZE prefix + 68-byte system header + 4-byte partDataLen + 18-byte part data + 2 blend bytes).
        val out = ByteArray(96)
        // SYS_SIZE (68) little-endian
        out[0] = (ParticleParams.SYS_SIZE and 0xFF).toByte()
        out[1] = ((ParticleParams.SYS_SIZE ushr 8) and 0xFF).toByte()
        // Copy 68-byte system header from legacy[0..67] into out[4..71]
        System.arraycopy(legacy, 0, out, 4, ParticleParams.SYS_SIZE)
        // partDataLen = 20 (18 legacy part bytes + 2 blend func bytes)
        out[72] = 20
        // Copy 18-byte legacy part data from legacy[68..85] into out[76..93]
        System.arraycopy(legacy, ParticleParams.SYS_SIZE, out, 76, 18)
        // OR FLAG_BLEND_EXT (0x20000L) into dataFlags at out[76..79]
        val existingFlags = (out[76].toInt() and 0xFF).toLong() or
            ((out[77].toInt() and 0xFF).toLong() shl 8) or
            ((out[78].toInt() and 0xFF).toLong() shl 16) or
            ((out[79].toInt() and 0xFF).toLong() shl 24)
        val mergedFlags = existingFlags or ParticleParams.FLAG_BLEND_EXT
        out[76] = (mergedFlags and 0xFFL).toByte()
        out[77] = ((mergedFlags ushr 8) and 0xFFL).toByte()
        out[78] = ((mergedFlags ushr 16) and 0xFFL).toByte()
        out[79] = ((mergedFlags ushr 24) and 0xFFL).toByte()
        out[94] = (blendSrc and 0xFF).toByte()
        out[95] = (blendDst and 0xFF).toByte()
        return out
    }

    private fun buildBfOneEmitterBlocks(count: Int): List<ByteArray> {
        val patterns = intArrayOf(
            ParticleParams.PATTERN_EXPLODE,
            ParticleParams.PATTERN_ANGLE_CONE,
            ParticleParams.PATTERN_ANGLE,
            ParticleParams.PATTERN_DROP,
        )
        return List(count) { idx ->
            val blendSrc = if (idx % 2 == 0) ParticleParams.BF_ONE else ParticleParams.BF_SOURCE_ALPHA
            val blendDst = if (idx % 3 == 0) ParticleParams.BF_ONE else ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA
            buildExtendedBlendEmitterBlock(
                pattern = patterns[idx % patterns.size],
                accelZ = -0.35f + (idx % 3) * 0.4f,
                textureId = UUID(0x6100L + idx, 0x7100L + idx),
                emissive = idx % 2 == 0,
                blendSrc = blendSrc,
                blendDst = blendDst,
            )
        }
    }

    @Test
    fun benchmarkParticleSystemSimulation() {
        val emitterCount = 16
        val framesPerSample = 60
        val dt = 1f / 60f
        val blocks = buildEmitterBlocks(emitterCount)
        val bfOneBlocks = buildBfOneEmitterBlocks(emitterCount)
        val parsedParams = blocks.map { block ->
            val p = ParticleParams.parse(block)
            assertNotNull(p)
            p!!
        }
        val parsedBfOneParams = bfOneBlocks.map { block ->
            val p = ParticleParams.parse(block)
            assertNotNull(p)
            p!!
        }
        assertTrue(
            "Expected BF_ONE source blend emitters for soft depth fade coverage",
            parsedBfOneParams.any { it.blendFuncSource == ParticleParams.BF_ONE },
        )
        assertTrue(
            "Expected BF_ONE dest blend emitters for additive fog/fade coverage",
            parsedBfOneParams.any { it.blendFuncDest == ParticleParams.BF_ONE },
        )
        val origins = List(emitterCount) { idx ->
            Vec3(100f + (idx % 4) * 5f, 100f + (idx / 4) * 5f, 25f + (idx % 3))
        }
        val rot = Quat.IDENTITY
        val batchSet = ParticleBatchSet(emitterCount)

        fun simulatePass(
            passBlocks: List<ByteArray>,
            fallbackParams: List<ParticleParams>,
        ): Double {
            var spriteChecksum = 0.0
            val emitters = List(emitterCount) { idx ->
                val p = ParticleParams.parse(passBlocks[idx]) ?: fallbackParams[idx]
                ParticleEmitter(params = p, seed = 42_000L + idx, maxLive = 300)
            }
            for (frame in 0 until framesPerSample) {
                batchSet.clear()
                for (i in emitters.indices) {
                    emitters[i].step(dt, origins[i], rot)
                    if (frame % 3 == 0 && emitters[i].count > 0) {
                        val p = emitters[i].params
                        val buf = batchSet.getOrCreate(p.textureId, p.blendMode, emitters[i].count)
                        val written = emitters[i].packSprites(buf, emitters[i].count)
                        spriteChecksum += written
                        if (buf.isNotEmpty) {
                            spriteChecksum += buf.x(0) + buf.sizeX(0)
                        }
                    }
                }
            }
            return spriteChecksum
        }

        val warmupRounds = 8
        val sampleCount = 30

        repeat(warmupRounds) {
            assertTrue(simulatePass(blocks, parsedParams) > 0.0)
            assertTrue(simulatePass(bfOneBlocks, parsedBfOneParams) > 0.0)
        }

        val samplesNs = LongArray(sampleCount)
        val bfOneSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0.0
        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            val sample = simulatePass(blocks, parsedParams)
            blackhole.consume(sample)
            checksum += sample
            samplesNs[s] = System.nanoTime() - t0

            val t1 = System.nanoTime()
            val bfOneSample = simulatePass(bfOneBlocks, parsedBfOneParams)
            blackhole.consume(bfOneSample)
            checksum += bfOneSample
            bfOneSamplesNs[s] = System.nanoTime() - t1
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive particle checksum", checksum.isFinite() && checksum > 0.0)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "ParticlesBenchmarkTest",
            metric = "simulate_16_emitters_60_frames",
            samplesNanos = samplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ParticlesBenchmarkTest",
            metric = "simulate_bf_one_16_emitters_60_frames",
            samplesNanos = bfOneSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkBurstExpiryIsLinearAtMaxLive400() {
        val origin = Vec3(10f, 20f, 30f)
        val rot = Quat.IDENTITY
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun measureExpiryNanos(maxLive: Int, iterations: Int): LongArray {
            val params = ParticleParams(
                partFlags = 0L,
                pattern = ParticleParams.PATTERN_EXPLODE,
                maxAge = 0f,
                startAge = 0f,
                innerAngle = 0f,
                outerAngle = 0f,
                burstRate = 0.1f,
                burstRadius = 0.25f,
                burstSpeedMin = 0.5f,
                burstSpeedMax = 1.5f,
                burstPartCount = maxLive,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3(0f, 0f, -1f),
                textureId = UUID(0x10L, 0x20L),
                targetId = UUID(0L, 0L),
                dataFlags = 0x007L,
                partMaxAge = 0.15f,
                startColor = floatArrayOf(1f, 1f, 1f, 1f),
                endColor = floatArrayOf(1f, 1f, 1f, 0f),
                startScaleX = 0.25f,
                startScaleY = 0.25f,
                endScaleX = 0.5f,
                endScaleY = 0.5f,
            )
            val emitter = ParticleEmitter(params = params, seed = 7L, maxLive = maxLive)
            val samples = LongArray(iterations)
            for (iter in 0 until iterations) {
                // Fill to maxLive with a single burst (age becomes 0.1f <= 0.15f).
                emitter.step(0.1f, origin, rot)
                assertEquals(maxLive, emitter.count)
                // Advance past partMaxAge without triggering a new burst (0.06f < 0.1f): all maxLive expire.
                val t0 = System.nanoTime()
                emitter.step(0.06f, origin, rot)
                blackhole.consume(emitter.count)
                samples[iter] = System.nanoTime() - t0
                assertEquals(0, emitter.count)
            }
            return samples
        }

        // Warmup JIT thoroughly so C2 compiles the expiry loop before timed sampling.
        val _ = measureExpiryNanos(maxLive = 100, iterations = 1_000)
        val _ = measureExpiryNanos(maxLive = 400, iterations = 1_000)

        val samples100 = measureExpiryNanos(maxLive = 100, iterations = 1_000)
        val samples400 = measureExpiryNanos(maxLive = 400, iterations = 1_000)
        val ns100 = samples100.sum()
        val ns400 = samples400.sum()
        BenchmarkReporter.recordNanos(
            suite = "ParticlesBenchmarkTest",
            metric = "burst_expiry_max_live_100",
            samplesNanos = samples100,
            unit = "us",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "ParticlesBenchmarkTest",
            metric = "burst_expiry_max_live_400",
            samplesNanos = samples400,
            unit = "us",
            scaleDivisor = 1_000.0,
        )
        // Linear O(L) scaling expects ~4x ratio; quadratic O(L^2) would be ~16x. Allow generous
        // headroom for JIT noise while still catching quadratic regressions.
        val ratio = ns400.toDouble() / ns100.coerceAtLeast(1L).toDouble()
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)
        assertTrue(
            "Expected linear O(L) burst expiry at maxLive=400 (ratio=$ratio, ns100=$ns100, ns400=$ns400)",
            ratio < 10.0,
        )
    }

    @Test
    fun benchmarkZeroPerFrameSpriteAllocationsAcrossDeviceTierBudgets() {
        val budgets = intArrayOf(256, 1_024, 1_536)
        val allocBean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val rot = Quat.IDENTITY
        val dt = 1f / 60f
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runBudget(budget: Int, recordMetrics: Boolean) {
            val emitterCount = 8
            val perEmitterLive = (budget / emitterCount).coerceAtLeast(1)
            val origins = Array(emitterCount) { idx -> Vec3(idx * 2f, 5f, 10f) }
            val emitters = Array(emitterCount) { idx ->
                val params = ParticleParams(
                    partFlags = 0x01L,
                    pattern = ParticleParams.PATTERN_ANGLE_CONE,
                    maxAge = 0f,
                    startAge = 0f,
                    innerAngle = 0.1f,
                    outerAngle = 0.6f,
                    burstRate = 0.05f,
                    burstRadius = 0.2f,
                    burstSpeedMin = 0.5f,
                    burstSpeedMax = 1.5f,
                    burstPartCount = 16,
                    angularVelocity = Vec3.ZERO,
                    partAcceleration = Vec3(0f, 0f, -0.5f),
                    textureId = UUID(0x100L + (idx % 4), 0x200L),
                    targetId = UUID(0L, 0L),
                    dataFlags = 0x123L,
                    partMaxAge = 1.0f,
                    startColor = floatArrayOf(1f, 0.8f, 0.4f, 1f),
                    endColor = floatArrayOf(0.2f, 0.4f, 1f, 0f),
                    startScaleX = 0.2f,
                    startScaleY = 0.2f,
                    endScaleX = 0.8f,
                    endScaleY = 0.8f,
                    startGlow = 0.2f,
                    endGlow = 0.9f,
                )
                ParticleEmitter(params = params, seed = 100L + idx, maxLive = perEmitterLive)
            }
            val batchSet = ParticleBatchSet(emitterCount)

            fun runSteadyFrame(): Int {
                batchSet.clear()
                var totalPacked = 0
                for (i in emitters.indices) {
                    emitters[i].step(dt, origins[i], rot)
                    val remaining = budget - totalPacked
                    if (remaining <= 0) continue
                    val live = emitters[i].count
                    if (live <= 0) continue
                    val toPack = minOf(live, remaining)
                    val p = emitters[i].params
                    val buf = batchSet.getOrCreate(p.textureId, p.blendMode, toPack)
                    totalPacked += emitters[i].packSprites(buf, toPack)
                }
                return totalPacked
            }

            // Warm up emitters to steady-state capacity, pre-size pooled batch buffers, and prime
            // ThreadMXBean allocation accounting before measuring steady-state passes.
            repeat(80) {
                val _ = runSteadyFrame()
            }
            if (allocBean != null) {
                val _ = allocBean.currentThreadAllocatedBytes
            }

            val measurementPasses = 3
            val framesPerPass = 30
            val passAllocBytes = LongArray(measurementPasses) { -1L }
            val frameSamplesNs = LongArray(measurementPasses * framesPerPass)
            var packed = 0
            for (pass in 0 until measurementPasses) {
                val allocBefore = allocBean?.currentThreadAllocatedBytes ?: -1L
                for (frame in 0 until framesPerPass) {
                    val t0 = System.nanoTime()
                    packed = runSteadyFrame()
                    blackhole.consume(packed)
                    frameSamplesNs[pass * framesPerPass + frame] = System.nanoTime() - t0
                }
                val allocAfter = allocBean?.currentThreadAllocatedBytes ?: -1L
                if (allocBefore >= 0L && allocAfter >= 0L) {
                    passAllocBytes[pass] = allocAfter - allocBefore
                }
            }

            if (!recordMetrics) return

            BenchmarkReporter.recordNanos(
                suite = "ParticlesBenchmarkTest",
                metric = "steady_state_frame_latency_budget_$budget",
                samplesNanos = frameSamplesNs,
                unit = "us/frame",
                scaleDivisor = 1_000.0,
            )

            assertEquals("Expected full steady-state budget=$budget", budget, packed)
            if (allocBean != null) {
                val measuredPasses = passAllocBytes.filter { it >= 0L }
                if (measuredPasses.isNotEmpty()) {
                    val minAllocBytes = measuredPasses.min()
                    BenchmarkReporter.recordValue(
                        suite = "ParticlesBenchmarkTest",
                        metric = "steady_state_alloc_bytes_budget_$budget",
                        unit = "bytes",
                        value = minAllocBytes.toDouble(),
                        sampleCount = measuredPasses.size,
                    )
                    assertEquals(
                        "Expected zero heap allocations during steady-state particle step & pack at budget=$budget " +
                            "(passAllocBytes=${passAllocBytes.contentToString()})",
                        0L,
                        minAllocBytes,
                    )
                }
            }
        }

        // Prime JIT compilation for runSteadyFrame before timing the first budget tier.
        repeat(2) {
            runBudget(budget = budgets.first(), recordMetrics = false)
        }
        for (budget in budgets) {
            runBudget(budget = budget, recordMetrics = true)
        }
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)
    }
}
