package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [OffscreenPassBudgetArbiter.planFrame], measuring
 * per-frame urgency sorting, budget capping, deferral-age fairness, and starvation promotion
 * across all eight [OffscreenPassKind] passes.
 */
class OffscreenPassBudgetArbiterBenchmarkTest {

    @Test
    fun benchmarkOffscreenPassBudgetArbitration() {
        val allPasses = OffscreenPassKind.entries
        val steadyRequests = listOf(
            OffscreenPassRequest(
                pass = OffscreenPassKind.WATER_REFRACTION,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PLANAR_MIRROR,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.WATER_PLANAR_REFLECTION,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.SCENE_DEPTH,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = false,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PROJECTOR_SHADOW,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.PROJECTOR_GOBO_ATLAS,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.LOCAL_PROBE,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_MULTI_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
            OffscreenPassRequest(
                pass = OffscreenPassKind.SKY_GGX_PREFILTER,
                eligible = true,
                costUnits = FilamentRenderPolicy.OFFSCREEN_PASS_SINGLE_VIEW_COST,
                missingOrInvalidTarget = false,
                isOptional = true,
            ),
        )
        val missingTargetRequests = steadyRequests.mapIndexed { idx, req ->
            if (idx % 3 == 0) req.copy(missingOrInvalidTarget = true) else req
        }
        val mixedCaps = intArrayOf(6, 3, 2, 1, 2, 0)

        val balancedArbiter = OffscreenPassBudgetArbiter()
        val mixedArbiter = OffscreenPassBudgetArbiter()
        val blackhole = BenchmarkBlackhole()
        val initialState = blackhole.flush()

        fun runBalancedPass(frames: Int): Long {
            balancedArbiter.reset()
            var acc = 0L
            for (frame in 0 until frames) {
                val plan = balancedArbiter.planFrame(
                    budgetCapUnits = 2,
                    requests = steadyRequests,
                )
                acc = acc * 31L + plan.usedCostUnits.toLong() +
                    (plan.executedPasses.size.toLong() shl 4) +
                    (plan.starvedPromotedPasses.size.toLong() shl 8) +
                    balancedArbiter.consecutiveDeferredFrames(allPasses[frame % allPasses.size]).toLong()
            }
            return acc
        }

        fun runMixedTierPass(frames: Int): Long {
            mixedArbiter.reset()
            var acc = 0L
            for (frame in 0 until frames) {
                val cap = mixedCaps[frame % mixedCaps.size]
                val reqs = if ((frame and 7) == 0) missingTargetRequests else steadyRequests
                val plan = mixedArbiter.planFrame(
                    budgetCapUnits = cap,
                    requests = reqs,
                )
                acc = acc * 31L + plan.usedCostUnits.toLong() +
                    (plan.executedPasses.size.toLong() shl 4) +
                    (plan.deferredPasses.size.toLong() shl 8) +
                    (plan.starvedPromotedPasses.size.toLong() shl 12)
            }
            return acc
        }

        val sanityBalanced = runBalancedPass(frames = 120)
        val sanityMixed = runMixedTierPass(frames = 120)
        assertNotEquals("Expected non-zero balanced arbitration checksum", 0L, sanityBalanced)
        assertNotEquals("Expected non-zero mixed-tier arbitration checksum", 0L, sanityMixed)

        repeat(120) {
            blackhole.consume(runBalancedPass(frames = 120))
            blackhole.consume(runMixedTierPass(frames = 120))
        }

        val samples = 45
        val batchesPerSample = 24
        val balancedSamplesNs = LongArray(samples)
        val mixedSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            var acc0 = 0L
            repeat(batchesPerSample) {
                acc0 = acc0 xor runBalancedPass(frames = 120)
            }
            balancedSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc0)
        }
        for (s in 0 until samples) {
            val t1 = System.nanoTime()
            var acc1 = 0L
            repeat(batchesPerSample) {
                acc1 = acc1 xor runMixedTierPass(frames = 120)
            }
            mixedSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(acc1)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 2).toLong())
        assertNotEquals("Blackhole accumulator should advance", initialState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "OffscreenPassBudgetArbiterBenchmarkTest",
            metric = "arbitrate_8_passes_120_frames_balanced",
            samplesNanos = balancedSamplesNs,
            scaleDivisor = 1_000_000.0 * batchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "OffscreenPassBudgetArbiterBenchmarkTest",
            metric = "arbitrate_8_passes_120_frames_mixed_tiers",
            samplesNanos = mixedSamplesNs,
            scaleDivisor = 1_000_000.0 * batchesPerSample,
        )
    }
}
