package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.Vec3
import com.sun.management.ThreadMXBean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory

/**
 * Deterministic pure-JVM microbenchmarks for live Filament studio light budgeting and entity pool
 * synchronization:
 * - [allowedFilamentStudioLightCount] across device tiers and constrained power/thermal policies
 * - [prioritizeFilamentStudioLights] across unconstrained, constrained-device, and constrained-power caps
 * - [syncStudioLightPool] across steady-state updates and slot enable/disable transitions
 * - Current-thread heap allocation tracking via [ThreadMXBean] in `bytes`
 */
class LiveStudioLightPoolBenchmarkTest {

    @Test
    fun benchmarkLiveStudioLightPoolAndAllocations() {
        val eye = Vec3(128f, 128f, 30f)
        val target = Vec3(130f, 128f, 30f)
        val up = Vec3(0f, 0f, 1f)

        val threeSlotsState = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)
        val allThreeNormal = StudioLight.resolveAll(threeSlotsState, eye, target, up, thermalThrottling = false)
        val allThreeThrottled = StudioLight.resolveAll(threeSlotsState, eye, target, up, thermalThrottling = true)
        assertEquals(3, allThreeNormal.size)
        assertEquals(3, allThreeThrottled.size)

        val normalPolicy = FilamentPowerLoadPolicy()
        val batterySaverPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true)
        val thermalPolicy = FilamentPowerLoadPolicy(thermalThrottling = true)
        val gpuOverloadPolicy = FilamentPowerLoadPolicy(gpuOverloaded = true)
        val conservePolicy = FilamentPowerLoadPolicy(conserveMode = true)

        val policies = arrayOf(
            normalPolicy,
            normalPolicy,
            batterySaverPolicy,
            thermalPolicy,
            gpuOverloadPolicy,
            conservePolicy,
        )
        val tiers = arrayOf(
            DeviceTier.HIGH_END,
            DeviceTier.STANDARD,
            DeviceTier.CONSTRAINED,
            DeviceTier.HIGH_END,
            DeviceTier.STANDARD,
            DeviceTier.CONSTRAINED,
        )
        val localBudgets = intArrayOf(8, 6, 8, 4, 2, 0)

        // Behavioral sanity checks before timing.
        assertEquals(3, allowedFilamentStudioLightCount(8, normalPolicy, DeviceTier.HIGH_END))
        assertEquals(2, allowedFilamentStudioLightCount(6, normalPolicy, DeviceTier.CONSTRAINED))
        assertEquals(1, allowedFilamentStudioLightCount(8, batterySaverPolicy, DeviceTier.HIGH_END))
        assertEquals(0, allowedFilamentStudioLightCount(0, normalPolicy, DeviceTier.HIGH_END))
        assertEquals(
            listOf(StudioLightSlot.KEY, StudioLightSlot.RIM),
            prioritizeFilamentStudioLights(allThreeNormal, 2).map { it.slot },
        )

        val twoLights = prioritizeFilamentStudioLights(allThreeNormal, 2)
        val oneLight = prioritizeFilamentStudioLights(allThreeThrottled, 1)
        val noLights = emptyList<ResolvedStudioLight>()

        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 100
        var lifecycleChecksum = 0L
        val createLight: (ResolvedStudioLight) -> Int = { light ->
            val id = nextEntityId++
            if (nextEntityId > 1_000_000) nextEntityId = 100
            lifecycleChecksum += id.toLong() + light.slot.ordinal.toLong()
            id
        }
        val updateLight: (Int, ResolvedStudioLight) -> Unit = { entity, light ->
            lifecycleChecksum += entity.toLong() + light.intensityCandela.toRawBits().toLong()
        }
        val destroyLight: (Int) -> Unit = { entity ->
            lifecycleChecksum += entity.toLong()
        }

        fun runBudgetAndPrioritizeBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val idx = i % policies.size
                val allowed = allowedFilamentStudioLightCount(
                    maxFilamentLocalLights = localBudgets[idx],
                    powerPolicy = policies[idx],
                    deviceTier = tiers[idx],
                )
                val source = if ((i and 1) == 0) allThreeNormal else allThreeThrottled
                val prioritized = prioritizeFilamentStudioLights(source, allowed)
                acc += allowed.toLong() + prioritized.size.toLong()
                if (prioritized.isNotEmpty()) {
                    acc += prioritized[0].slot.ordinal.toLong()
                }
            }
            return acc
        }

        fun runPoolSyncBatch(iterations: Int): Long {
            var acc = 0L
            // Interleave steady-state 3-slot updates with constrained device/power trims and re-creation.
            for (i in 0 until iterations) {
                val desired = when (i and 7) {
                    0, 1, 2, 3 -> allThreeNormal
                    4 -> twoLights
                    5 -> oneLight
                    6 -> noLights
                    else -> allThreeThrottled
                }
                val capped = syncStudioLightPool(
                    pool = pool,
                    resolvedLights = desired,
                    createLight = createLight,
                    updateLight = updateLight,
                    destroyLight = destroyLight,
                )
                if (capped) acc++
                acc += pool[0].toLong() + pool[1].toLong() + pool[2].toLong()
            }
            return acc + lifecycleChecksum
        }

        fun runSingleFrameAllocCycle(frames: Int): Long {
            var acc = 0L
            for (f in 0 until frames) {
                val idx = f % policies.size
                val allowed = allowedFilamentStudioLightCount(
                    maxFilamentLocalLights = localBudgets[idx],
                    powerPolicy = policies[idx],
                    deviceTier = tiers[idx],
                )
                val prioritized = prioritizeFilamentStudioLights(allThreeNormal, allowed)
                val capped = syncStudioLightPool(
                    pool = pool,
                    resolvedLights = prioritized,
                    createLight = createLight,
                    updateLight = updateLight,
                    destroyLight = destroyLight,
                )
                if (capped) acc++
                acc += prioritized.size.toLong()
            }
            return acc
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT (exceed C2 invocation threshold before timed sampling)
        repeat(30) {
            blackhole.consume(runBudgetAndPrioritizeBatch(1_500))
            blackhole.consume(runPoolSyncBatch(1_500))
            blackhole.consume(runSingleFrameAllocCycle(120))
        }

        val samples = 35
        val budgetAndPrioritizeNs = LongArray(samples)
        val poolSyncNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val budgetAcc = runBudgetAndPrioritizeBatch(20_000)
            budgetAndPrioritizeNs[s] = System.nanoTime() - t0
            blackhole.consume(budgetAcc)

            val t1 = System.nanoTime()
            val syncAcc = runPoolSyncBatch(4_000)
            poolSyncNs[s] = System.nanoTime() - t1
            blackhole.consume(syncAcc)
        }

        // Measure current-thread allocated bytes over 60 frame syncs per sample.
        val allocBean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        if (allocBean != null) {
            val _ = allocBean.currentThreadAllocatedBytes
            val allocBytes = DoubleArray(samples)
            for (s in 0 until samples) {
                val before = allocBean.currentThreadAllocatedBytes
                val acc = runSingleFrameAllocCycle(60)
                val after = allocBean.currentThreadAllocatedBytes
                blackhole.consume(acc)
                allocBytes[s] = (after - before).coerceAtLeast(0L).toDouble()
            }
            BenchmarkReporter.recordSamples(
                suite = "LiveStudioLightPoolBenchmarkTest",
                metric = "studio_light_frame_sync_60_frames_alloc_bytes",
                unit = "bytes",
                samples = allocBytes,
            )
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "LiveStudioLightPoolBenchmarkTest",
            metric = "allowed_and_prioritize_studio_lights_20000x",
            samplesNanos = budgetAndPrioritizeNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "LiveStudioLightPoolBenchmarkTest",
            metric = "sync_studio_light_pool_steady_and_transitions_4000x",
            samplesNanos = poolSyncNs,
        )
    }
}
