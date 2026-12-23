package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM microbenchmark for [OfflineLandImpactEstimator] linkset and studio-plan estimation.
 */
class OfflineLandImpactEstimatorBenchmarkTest {
    @Test
    fun benchmarkEstimateStudioPlanAndLinkset() {
        val studioPlan = buildStudioPlan(primCount = 256)
        val simObjects = buildSimObjects(primCount = 256)

        val initialPlanEstimate = OfflineLandImpactEstimator.estimateStudioPlan(studioPlan)
        assertTrue("Studio plan estimate should have positive land impact", initialPlanEstimate.landImpact > 0)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runStudioPlanBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val est = OfflineLandImpactEstimator.estimateStudioPlan(studioPlan)
                acc += est.landImpact.toLong() + est.downloadWeight.toBits() + est.physicsWeight.toBits()
            }
            return acc
        }

        fun runLinksetBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val est = OfflineLandImpactEstimator.estimateLinkset(simObjects)
                acc += est.landImpact.toLong() + est.downloadWeight.toBits() + est.physicsWeight.toBits()
            }
            return acc
        }

        // Warmup JIT
        repeat(10) {
            blackhole.consume(runStudioPlanBatch(iterations = 20))
            blackhole.consume(runLinksetBatch(iterations = 20))
        }

        val samples = 30
        val studioPlanSamplesNs = LongArray(samples)
        val linksetSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val planResult = runStudioPlanBatch(iterations = 100)
            studioPlanSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(planResult)

            val t1 = System.nanoTime()
            val linksetResult = runLinksetBatch(iterations = 100)
            linksetSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(linksetResult)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "OfflineLandImpactEstimatorBenchmarkTest",
            metric = "estimate_studio_plan_256_prims_x100",
            samplesNanos = studioPlanSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "OfflineLandImpactEstimatorBenchmarkTest",
            metric = "estimate_linkset_256_prims_x100",
            samplesNanos = linksetSamplesNs,
        )
    }

    private fun buildStudioPlan(primCount: Int): StudioPlan {
        val prims = List(primCount) { idx ->
            val hollow = if (idx % 3 == 0) 0.35f else 0f
            val pathCurve = if (idx % 4 == 0) 0x20 else 0x10
            val profileCurve = if (idx % 5 == 0) 0 else 1
            StudioPlanPrim(
                name = "PlanPrim_$idx",
                params = PrimParams(
                    pathCurve = pathCurve,
                    profileCurve = profileCurve,
                    profileHollow = hollow,
                ),
                scale = Vec3(
                    x = 0.25f + (idx % 8) * 0.5f,
                    y = 0.5f + (idx % 6) * 0.4f,
                    z = 0.5f + (idx % 5) * 0.6f,
                ),
                flags = StudioPlanFlags(
                    usePhysics = idx % 7 == 0,
                    isPhantom = idx % 11 == 0,
                ),
            )
        }
        return StudioPlan(name = "BenchmarkStudioPlan", prims = prims)
    }

    private fun buildSimObjects(primCount: Int): List<SimObject> = List(primCount) { idx ->
        val flags = (if (idx % 7 == 0) 0x00000001L else 0L) or (if (idx % 11 == 0) 0x00000400L else 0L)
        SimObject(
            localId = (idx + 1).toLong(),
            scale = Vec3(
                x = 0.25f + (idx % 8) * 0.5f,
                y = 0.5f + (idx % 6) * 0.4f,
                z = 0.5f + (idx % 5) * 0.6f,
            ),
            params = PrimParams(
                pathCurve = if (idx % 4 == 0) 0x20 else 0x10,
                profileCurve = if (idx % 5 == 0) 0 else 1,
                profileHollow = if (idx % 3 == 0) 0.35f else 0f,
            ),
            updateFlags = flags,
        )
    }
}
