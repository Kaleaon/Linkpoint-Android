package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.viewer.world.AntiAliasingMode
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-Kotlin JVM microbenchmark for hybrid MSAA/FXAA resolution in
 * [GlesAntiAliasingPolicy] paired with headless offscreen render-target planning in
 * [GlesPostBloomPass] (no EGL context or GLES calls).
 */
class GlesAntiAliasingPolicyBenchmarkTest {
    @Test
    fun benchmarkAntiAliasingPolicyAndOffscreenTargetPlanning() {
        val modes = arrayOf(
            AntiAliasingMode.NONE,
            AntiAliasingMode.FXAA,
            AntiAliasingMode.TAA,
            AntiAliasingMode.MSAA_4X,
        )
        val widths = intArrayOf(1280, 1920, 2400)
        val heights = intArrayOf(720, 1080, 1080)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runPolicyAndPlanBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val mode = modes[i and 3]
                val isEs3 = (i and 7) != 7
                val dofActive = (i and 15) == 3
                val ssaoActive = (i and 7) == 2
                val allowOptionalPost = (i and 31) != 31
                val aaPlan = GlesAntiAliasingPolicy.resolve(
                    requestedMode = mode,
                    isEs3 = isEs3,
                    maxSamples = 4,
                    fboBroken = false,
                    dofActive = dofActive,
                    depthTextureRequired = dofActive || ssaoActive,
                    isSoftwareRenderer = false,
                    allowOptionalPost = allowOptionalPost,
                    msaaUnsupported = false,
                    es2EglMsaaSamples = 4,
                )
                val resIdx = i % widths.size
                val w = widths[resIdx]
                val h = heights[resIdx]
                val allocPlan = GlesPostBloomPass.resolveAllocationPlan(
                    isEs3 = isEs3,
                    fboBroken = false,
                    sceneWidth = w,
                    sceneHeight = h,
                    wantOffscreenScene = aaPlan.requiresOffscreenScene || ssaoActive,
                    wantBloom = allowOptionalPost,
                    wantDofDepth = dofActive,
                    wantSsao = ssaoActive,
                    wantSsr = (i and 15) == 5,
                    wantMsaaSamples = if (aaPlan.useMsaaFbo) aaPlan.msaaSamples else 0,
                    wantFxaaLdrTarget = aaPlan.useFxaa,
                )
                val needsRealloc = GlesPostBloomPass.needsSceneFboReallocation(
                    hasSceneFbo = true,
                    allocatedWidth = 1920,
                    allocatedHeight = 1080,
                    allocatedHdrRequested = true,
                    depthTexAllocated = dofActive,
                    plan = allocPlan,
                    isHdrColorTargetActive = true,
                    materialMaskAllocated = false,
                    hasMsaaFbo = aaPlan.useMsaaFbo,
                    allocatedMsaaSamples = aaPlan.msaaSamples,
                )
                val targetBytes = GlesPostBloomPass.computeAllocatedTargetBytes(
                    fboWidth = w,
                    fboHeight = h,
                    hasSceneColor = allocPlan.allocateSceneFbo,
                    colorBytesPerPixel = if (allocPlan.preferHdrColorTarget) 8 else 4,
                    hasSceneDepth = allocPlan.allocateSceneFbo,
                    sceneDepthBytesPerPixel = 4,
                    bloomTargetCount = if (allocPlan.allocateBloomFbos) 4 else 0,
                    msaaSamples = allocPlan.msaaSamples,
                    hasMsaaColor = allocPlan.allocateMsaaFbo,
                    msaaColorBytesPerPixel = if (allocPlan.preferHdrColorTarget) 8 else 4,
                    hasMsaaDepth = allocPlan.allocateMsaaFbo,
                    msaaDepthBytesPerPixel = 4,
                    hasFxaaLdrColor = allocPlan.allocateFxaaLdrFbo,
                )
                acc += aaPlan.effectiveMode.ordinal.toLong() +
                    aaPlan.msaaSamples.toLong() +
                    (if (needsRealloc) 1L else 0L) +
                    (targetBytes ushr 12)
            }
            return acc
        }

        val sanityAcc = runPolicyAndPlanBatch(iterations = 16)
        assertTrue("Expected positive anti-aliasing planning accumulator", sanityAcc > 0L)

        // Warmup JIT and escape analysis
        repeat(40) {
            blackhole.consume(runPolicyAndPlanBatch(iterations = 4_000))
        }

        val samples = 40
        val planSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc = runPolicyAndPlanBatch(iterations = 4_000)
            planSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesAntiAliasingPolicyBenchmarkTest",
            metric = "aa_policy_and_offscreen_plan_4000_frames",
            samplesNanos = planSamplesNs,
        )
    }
}
