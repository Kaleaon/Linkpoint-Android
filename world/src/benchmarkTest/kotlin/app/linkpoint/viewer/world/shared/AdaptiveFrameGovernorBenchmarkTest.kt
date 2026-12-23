package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.viewer.world.ThermalPressure
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM benchmark for [AdaptiveFrameGovernor.recordFrameTimeNanos] and
 * [AdaptiveFrameGovernor.BudgetSnapshot.toFilamentPowerLoadPolicy] over a 1,000-frame
 * workload exercising healthy, overloaded, thermal-pressure, and recovery transitions.
 */
class AdaptiveFrameGovernorBenchmarkTest {

    @Test
    fun benchmarkClosedLoopFrameGovernor1000Frames() {
        val framesPerPass = 1_000
        val frameDurationsNs = LongArray(framesPerPass)
        val thermalStates = Array(framesPerPass) { ThermalPressure.NONE }
        val gpuOverloadedFlags = BooleanArray(framesPerPass)
        val batterySaverFlags = BooleanArray(framesPerPass)

        for (i in 0 until framesPerPass) {
            val phase = i % 200
            when {
                phase < 60 -> {
                    frameDurationsNs[i] = 14_500_000L + (i % 7) * 200_000L
                    thermalStates[i] = ThermalPressure.NONE
                }

                phase < 100 -> {
                    frameDurationsNs[i] = 24_000_000L + (i % 5) * 1_500_000L
                    thermalStates[i] = ThermalPressure.ELEVATED
                    gpuOverloadedFlags[i] = phase % 3 == 0
                }

                phase < 130 -> {
                    frameDurationsNs[i] = 31_000_000L + (i % 4) * 2_000_000L
                    thermalStates[i] = ThermalPressure.THROTTLING
                    batterySaverFlags[i] = phase >= 115
                }

                else -> {
                    frameDurationsNs[i] = 12_800_000L + (i % 5) * 150_000L
                    thermalStates[i] = ThermalPressure.NONE
                }
            }
        }

        val governor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runPass(): Int {
            governor.reset()
            var tierSum = 0
            for (i in 0 until framesPerPass) {
                val batterySaver = batterySaverFlags[i]
                val thermal = thermalStates[i]
                val gpuOverloaded = gpuOverloadedFlags[i]
                val snap = governor.recordFrameTimeNanos(
                    frameDurationNanos = frameDurationsNs[i],
                    targetFps = if (batterySaver) 30f else 60f,
                    batterySaverEnabled = batterySaver,
                    thermalPressure = thermal,
                    gpuOverloaded = gpuOverloaded,
                )
                val policy = snap.toFilamentPowerLoadPolicy(
                    batterySaverEnabled = batterySaver,
                    thermalThrottling = thermal == ThermalPressure.THROTTLING,
                    gpuOverloaded = gpuOverloaded,
                )
                tierSum += snap.tier.level + snap.maxUploadsPerFrame + if (policy.isConstrained) 1 else 0
                blackhole.consume(snap.tier.level)
            }
            return tierSum
        }

        val warmupPasses = 80
        repeat(warmupPasses) {
            val sum = runPass()
            blackhole.consume(sum)
        }

        val samples = 40
        val passesPerSample = 20
        val samplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            repeat(passesPerSample) {
                val sum = runPass()
                blackhole.consume(sum)
            }
            samplesNs[s] = (System.nanoTime() - t0) / passesPerSample
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume governor snapshots", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "AdaptiveFrameGovernorBenchmarkTest",
            metric = "record_frame_time_1000_frames",
            samplesNanos = samplesNs,
            unit = "ms",
        )
    }
}
