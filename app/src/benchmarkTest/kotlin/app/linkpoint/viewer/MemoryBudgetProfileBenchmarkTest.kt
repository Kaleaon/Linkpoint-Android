package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM microbenchmarks for [MemoryBudgetProfile] covering device-tier profile
 * resolution, VRAM-scaled auxiliary PBR GPU cache aggregate capping, and heap/GPU budget totals.
 */
class MemoryBudgetProfileBenchmarkTest {

    private data class DeviceScenario(
        val maxHeapBytes: Long,
        val totalDeviceRamBytes: Long,
        val vramBudgetMb: Int,
        val isLowRamDevice: Boolean,
        val deviceTier: DeviceTier,
    )

    @Test
    fun benchmarkDeviceProfileResolutionAndAuxiliaryPbrScaling() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        val scenarios = arrayOf(
            // High-end 8 GiB device at default and low VRAM budgets
            DeviceScenario(512L * mib, 8L * gib, 512, false, DeviceTier.HIGH_END),
            DeviceScenario(512L * mib, 8L * gib, 256, false, DeviceTier.STANDARD),
            DeviceScenario(512L * mib, 8L * gib, 128, false, DeviceTier.STANDARD),
            // 6 GiB mid-tier device
            DeviceScenario(512L * mib, 6L * gib, 256, false, DeviceTier.STANDARD),
            // 4 GiB constrained physical RAM with largeHeap
            DeviceScenario(512L * mib, 4L * gib, 192, false, DeviceTier.STANDARD),
            // 3 GiB constrained device
            DeviceScenario(256L * mib, 3L * gib, 128, false, DeviceTier.CONSTRAINED),
            // 2 GiB low-RAM device
            DeviceScenario(192L * mib, 2L * gib, 64, true, DeviceTier.CONSTRAINED),
            // Explicit constrained tier on > 4 GiB RAM
            DeviceScenario(512L * mib, 8L * gib, 128, false, DeviceTier.CONSTRAINED),
        )

        fun runForDeviceBatch(blackhole: BenchmarkBlackhole): Long {
            var totalBytes = 0L
            for (round in 0 until 125) {
                for (scenario in scenarios) {
                    val profile = MemoryBudgetProfile.forDevice(
                        maxHeapBytes = scenario.maxHeapBytes,
                        totalDeviceRamBytes = scenario.totalDeviceRamBytes,
                        vramBudgetMb = scenario.vramBudgetMb,
                        isLowRamDevice = scenario.isLowRamDevice,
                        deviceTier = scenario.deviceTier,
                    )
                    totalBytes += profile.totalGpuAuxiliaryPbrCacheBytes + profile.gpuTextureBudgetBytes
                }
            }
            blackhole.consume(totalBytes)
            return totalBytes
        }

        val prebuiltProfiles = Array(scenarios.size) { idx ->
            val scenario = scenarios[idx]
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = scenario.maxHeapBytes,
                totalDeviceRamBytes = scenario.totalDeviceRamBytes,
                vramBudgetMb = scenario.vramBudgetMb,
                isLowRamDevice = scenario.isLowRamDevice,
                deviceTier = scenario.deviceTier,
            )
        }

        // Verify the 25% auxiliary PBR GPU aggregate cap holds for constrained/VRAM-scaled profiles.
        for (profile in prebuiltProfiles) {
            if (profile.effectiveVramBudgetMb < MemoryBudgetProfile.DEFAULT_VRAM_BUDGET_MB ||
                profile.isLowRamDevice ||
                profile.deviceTier == DeviceTier.CONSTRAINED
            ) {
                val capBytes = (profile.gpuTextureBudgetBytes * MemoryBudgetProfile.MAX_GPU_AUXILIARY_PBR_PERCENT_OF_TEXTURE_BUDGET) / 100L
                assertTrue(
                    "Auxiliary PBR GPU cache bytes (${profile.totalGpuAuxiliaryPbrCacheBytes}) exceeded 25% cap ($capBytes)",
                    profile.totalGpuAuxiliaryPbrCacheBytes <= capBytes,
                )
            }
        }

        fun runBudgetTotalsBatch(blackhole: BenchmarkBlackhole): Long {
            var sum = 0L
            for (round in 0 until 500) {
                for (profile in prebuiltProfiles) {
                    sum += profile.totalJvmHeapCacheBytes +
                        profile.totalGpuAuxiliaryPbrCacheBytes +
                        profile.totalGpuGeometryCacheBytes +
                        profile.totalNativeStagingPoolBytes
                }
            }
            blackhole.consume(sum)
            return sum
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        repeat(30) {
            val _ = runForDeviceBatch(blackhole)
            val _ = runBudgetTotalsBatch(blackhole)
        }

        val samples = 40
        val forDeviceSamplesNs = LongArray(samples)
        val totalsSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val v0 = runForDeviceBatch(blackhole)
            forDeviceSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(v0)

            val t1 = System.nanoTime()
            val v1 = runBudgetTotalsBatch(blackhole)
            totalsSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(v1)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume profile results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "MemoryBudgetProfileBenchmarkTest",
            metric = "for_device_resolve_1000_profiles",
            samplesNanos = forDeviceSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "MemoryBudgetProfileBenchmarkTest",
            metric = "budget_totals_aggregate_4000_profiles",
            samplesNanos = totalsSamplesNs,
            unit = "ms",
        )
    }
}
