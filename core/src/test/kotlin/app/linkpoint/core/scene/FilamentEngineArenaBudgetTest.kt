package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentEngineArenaBudgetTest {
    private val gib: Long = 1024L * 1024L * 1024L
    private val mib: Long = 1024L * 1024L

    @Test
    fun `STANDARD and HIGH_END non-constrained profiles preserve Filament 1_81_1 default arenas`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (workload in FilamentEngineWorkload.entries) {
                val budget = FilamentEngineArenaBudget.resolve(
                    deviceTier = tier,
                    workload = workload,
                    isLowRamDevice = false,
                    totalDeviceRamBytes = 8L * gib,
                    maxHeapBytes = 512L * mib,
                )
                assertEquals(FilamentEngineArenaBudget.DEFAULT, budget)
                assertTrue(budget.useFilamentDefaults)
                assertEquals(64L, budget.resourceAllocatorCacheSizeMB)
                assertEquals(0L, budget.driverHandleArenaSizeMB)
                assertEquals(8L, budget.effectiveDriverHandleArenaSizeMB)
                assertEquals(3L, budget.commandBufferSizeMB)
                assertEquals(3L, budget.perRenderPassArenaSizeMB)
                assertEquals(2L, budget.perFrameCommandsSizeMB)
                assertEquals(80L, budget.estimatedTotalArenaMB)
            }
        }
    }

    @Test
    fun `CONSTRAINED tier reduces arena headroom by at least 50 percent for WORLD and 75 percent for PLANET`() {
        val defaultTotal = FilamentEngineArenaBudget.DEFAULT.estimatedTotalArenaMB

        val world = FilamentEngineArenaBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            workload = FilamentEngineWorkload.WORLD,
        )
        assertFalse(world.useFilamentDefaults)
        assertTrue(
            "Constrained WORLD arena (${world.estimatedTotalArenaMB} MiB) must be <= 50% of default ($defaultTotal MiB)",
            world.estimatedTotalArenaMB * 2L <= defaultTotal,
        )
        assertTrue(world.resourceAllocatorCacheSizeMB < FilamentEngineArenaBudget.DEFAULT.resourceAllocatorCacheSizeMB)
        assertTrue(world.effectiveDriverHandleArenaSizeMB < FilamentEngineArenaBudget.DEFAULT.effectiveDriverHandleArenaSizeMB)
        assertTrue(world.commandBufferSizeMB < FilamentEngineArenaBudget.DEFAULT.commandBufferSizeMB)
        assertTrue(world.perRenderPassArenaSizeMB < FilamentEngineArenaBudget.DEFAULT.perRenderPassArenaSizeMB)
        assertTrue(world.perFrameCommandsSizeMB < FilamentEngineArenaBudget.DEFAULT.perFrameCommandsSizeMB)
        assertTrue(world.perRenderPassArenaSizeMB >= world.perFrameCommandsSizeMB)
        assertTrue(world.commandBufferSizeMB >= FilamentEngineArenaBudget.MIN_COMMAND_BUFFER_MB)
        assertTrue(world.perFrameCommandsSizeMB >= FilamentEngineArenaBudget.MIN_PER_FRAME_COMMANDS_MB)

        val planet = FilamentEngineArenaBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            workload = FilamentEngineWorkload.PLANET,
        )
        assertFalse(planet.useFilamentDefaults)
        assertTrue(
            "Constrained PLANET arena (${planet.estimatedTotalArenaMB} MiB) must be <= 25% of default ($defaultTotal MiB)",
            planet.estimatedTotalArenaMB * 4L <= defaultTotal,
        )
        assertTrue(
            "Constrained PLANET arena (${planet.estimatedTotalArenaMB} MiB) must be strictly smaller than WORLD (${world.estimatedTotalArenaMB} MiB)",
            planet.estimatedTotalArenaMB < world.estimatedTotalArenaMB,
        )
        assertTrue(planet.perRenderPassArenaSizeMB >= planet.perFrameCommandsSizeMB)
        assertTrue(planet.commandBufferSizeMB >= FilamentEngineArenaBudget.MIN_COMMAND_BUFFER_MB)
        assertTrue(planet.perFrameCommandsSizeMB >= FilamentEngineArenaBudget.MIN_PER_FRAME_COMMANDS_MB)
        val dressingRoom = FilamentEngineArenaBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            workload = FilamentEngineWorkload.DRESSING_ROOM,
        )
        assertFalse(dressingRoom.useFilamentDefaults)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_DRESSING_ROOM, dressingRoom)
        assertTrue(
            "Constrained DRESSING_ROOM arena (${dressingRoom.estimatedTotalArenaMB} MiB) must be <= 25% of default ($defaultTotal MiB)",
            dressingRoom.estimatedTotalArenaMB * 4L <= defaultTotal,
        )
        assertTrue(
            "Constrained DRESSING_ROOM arena (${dressingRoom.estimatedTotalArenaMB} MiB) must be strictly smaller than WORLD (${world.estimatedTotalArenaMB} MiB)",
            dressingRoom.estimatedTotalArenaMB < world.estimatedTotalArenaMB,
        )
        assertTrue(dressingRoom.perRenderPassArenaSizeMB >= dressingRoom.perFrameCommandsSizeMB)
        assertTrue(dressingRoom.commandBufferSizeMB >= FilamentEngineArenaBudget.MIN_COMMAND_BUFFER_MB)
        assertTrue(dressingRoom.perFrameCommandsSizeMB >= FilamentEngineArenaBudget.MIN_PER_FRAME_COMMANDS_MB)

        val buildStudio = FilamentEngineArenaBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            workload = FilamentEngineWorkload.BUILD_STUDIO,
        )
        assertFalse(buildStudio.useFilamentDefaults)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_BUILD_STUDIO, buildStudio)
        assertEquals(20L, buildStudio.estimatedTotalArenaMB)
        assertTrue(
            "Constrained BUILD_STUDIO arena (${buildStudio.estimatedTotalArenaMB} MiB) must be <= 25% of default ($defaultTotal MiB)",
            buildStudio.estimatedTotalArenaMB * 4L <= defaultTotal,
        )
        assertTrue(
            "Constrained BUILD_STUDIO arena (${buildStudio.estimatedTotalArenaMB} MiB) must be strictly smaller than WORLD (${world.estimatedTotalArenaMB} MiB)",
            buildStudio.estimatedTotalArenaMB < world.estimatedTotalArenaMB,
        )
        assertTrue(buildStudio.perRenderPassArenaSizeMB >= buildStudio.perFrameCommandsSizeMB)
        assertTrue(buildStudio.commandBufferSizeMB >= FilamentEngineArenaBudget.MIN_COMMAND_BUFFER_MB)
        assertTrue(buildStudio.perFrameCommandsSizeMB >= FilamentEngineArenaBudget.MIN_PER_FRAME_COMMANDS_MB)
    }

    @Test
    fun `low-RAM, 4 GiB or less RAM, and sub-512 MiB heap trigger constrained budgets even on STANDARD tier`() {
        val constrainedSignals = listOf(
            Triple(true, 6L * gib, 512L * mib),
            Triple(false, 4L * gib, 512L * mib),
            Triple(false, 2L * gib, 512L * mib),
            Triple(false, 6L * gib, 256L * mib),
        )
        for ((lowRam, totalRam, maxHeap) in constrainedSignals) {
            val world = FilamentEngineArenaBudget.resolve(
                deviceTier = DeviceTier.STANDARD,
                workload = FilamentEngineWorkload.WORLD,
                isLowRamDevice = lowRam,
                totalDeviceRamBytes = totalRam,
                maxHeapBytes = maxHeap,
            )
            assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD, world)
            assertTrue(world.estimatedTotalArenaMB < FilamentEngineArenaBudget.DEFAULT.estimatedTotalArenaMB)

            val planet = FilamentEngineArenaBudget.resolve(
                deviceTier = DeviceTier.STANDARD,
                workload = FilamentEngineWorkload.PLANET,
                isLowRamDevice = lowRam,
                totalDeviceRamBytes = totalRam,
                maxHeapBytes = maxHeap,
            )
            assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET, planet)
            assertTrue(planet.estimatedTotalArenaMB < world.estimatedTotalArenaMB)

            val dressingRoom = FilamentEngineArenaBudget.resolve(
                deviceTier = DeviceTier.STANDARD,
                workload = FilamentEngineWorkload.DRESSING_ROOM,
                isLowRamDevice = lowRam,
                totalDeviceRamBytes = totalRam,
                maxHeapBytes = maxHeap,
            )
            assertEquals(FilamentEngineArenaBudget.CONSTRAINED_DRESSING_ROOM, dressingRoom)
            assertTrue(dressingRoom.estimatedTotalArenaMB < world.estimatedTotalArenaMB)

            val buildStudio = FilamentEngineArenaBudget.resolve(
                deviceTier = DeviceTier.STANDARD,
                workload = FilamentEngineWorkload.BUILD_STUDIO,
                isLowRamDevice = lowRam,
                totalDeviceRamBytes = totalRam,
                maxHeapBytes = maxHeap,
            )
            assertEquals(FilamentEngineArenaBudget.CONSTRAINED_BUILD_STUDIO, buildStudio)
            assertEquals(20L, buildStudio.estimatedTotalArenaMB)
            assertTrue(buildStudio.estimatedTotalArenaMB < world.estimatedTotalArenaMB)
        }
    }

    @Test
    fun `FilamentEngineAsyncTuning resolves tier and workload aware async mode, frame budget, and thread cap`() {
        // Non-constrained STANDARD WORLD -> THREAD_PREFERRED, 2 ms budget, heuristic (0) threads.
        val standardWorld = FilamentEngineAsyncTuning.resolve(
            deviceTier = DeviceTier.STANDARD,
            workload = FilamentEngineWorkload.WORLD,
            isLowRamDevice = false,
            totalDeviceRamBytes = 8L * gib,
            maxHeapBytes = 512L * mib,
        )
        assertEquals(FilamentEngineAsyncTuning.STANDARD_WORLD, standardWorld)
        assertEquals(FilamentAsynchronousMode.THREAD_PREFERRED, standardWorld.asynchronousMode)
        assertEquals(2_000_000L, standardWorld.asynchronousFrameBudgetNanos)
        assertEquals(0L, standardWorld.jobSystemThreadCount)

        // Non-constrained HIGH_END WORLD -> THREAD_PREFERRED, 3 ms budget, heuristic (0) threads.
        val highEndWorld = FilamentEngineAsyncTuning.resolve(
            deviceTier = DeviceTier.HIGH_END,
            workload = FilamentEngineWorkload.WORLD,
            isLowRamDevice = false,
            totalDeviceRamBytes = 12L * gib,
            maxHeapBytes = 1024L * mib,
        )
        assertEquals(FilamentEngineAsyncTuning.HIGH_END_WORLD, highEndWorld)
        assertEquals(FilamentAsynchronousMode.THREAD_PREFERRED, highEndWorld.asynchronousMode)
        assertEquals(3_000_000L, highEndWorld.asynchronousFrameBudgetNanos)
        assertEquals(0L, highEndWorld.jobSystemThreadCount)

        // CONSTRAINED WORLD -> AMORTIZATION, 1 ms budget, capped JobSystem threads.
        val constrainedWorld = FilamentEngineAsyncTuning.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            workload = FilamentEngineWorkload.WORLD,
            isLowRamDevice = false,
            totalDeviceRamBytes = 8L * gib,
            maxHeapBytes = 512L * mib,
        )
        assertEquals(FilamentEngineAsyncTuning.CONSTRAINED_WORLD, constrainedWorld)
        assertEquals(FilamentAsynchronousMode.AMORTIZATION, constrainedWorld.asynchronousMode)
        assertEquals(1_000_000L, constrainedWorld.asynchronousFrameBudgetNanos)
        assertTrue(constrainedWorld.jobSystemThreadCount > 0L)

        // PLANET, DRESSING_ROOM, and BUILD_STUDIO always use AMORTIZATION, 1 ms budget, and capped JobSystem threads.
        for (tier in DeviceTier.entries) {
            for (workload in listOf(
                FilamentEngineWorkload.PLANET,
                FilamentEngineWorkload.DRESSING_ROOM,
                FilamentEngineWorkload.BUILD_STUDIO,
            )) {
                val tuning = FilamentEngineAsyncTuning.resolve(
                    deviceTier = tier,
                    workload = workload,
                    isLowRamDevice = false,
                    totalDeviceRamBytes = 12L * gib,
                    maxHeapBytes = 1024L * mib,
                )
                assertEquals(FilamentEngineAsyncTuning.LIGHTWEIGHT_WORKLOAD, tuning)
                assertEquals(FilamentAsynchronousMode.AMORTIZATION, tuning.asynchronousMode)
                assertEquals(1_000_000L, tuning.asynchronousFrameBudgetNanos)
                assertTrue(tuning.jobSystemThreadCount > 0L)
            }
        }

        // Constrained memory signals downgrade STANDARD/HIGH_END WORLD to AMORTIZATION + 1 ms + capped threads.
        val constrainedSignals = listOf(
            Triple(true, 8L * gib, 512L * mib),
            Triple(false, 4L * gib, 512L * mib),
            Triple(false, 8L * gib, 256L * mib),
        )
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for ((lowRam, totalRam, maxHeap) in constrainedSignals) {
                val tuning = FilamentEngineAsyncTuning.resolve(
                    deviceTier = tier,
                    workload = FilamentEngineWorkload.WORLD,
                    isLowRamDevice = lowRam,
                    totalDeviceRamBytes = totalRam,
                    maxHeapBytes = maxHeap,
                )
                assertEquals(FilamentEngineAsyncTuning.CONSTRAINED_WORLD, tuning)
                assertEquals(FilamentAsynchronousMode.AMORTIZATION, tuning.asynchronousMode)
                assertEquals(1_000_000L, tuning.asynchronousFrameBudgetNanos)
                assertTrue(tuning.jobSystemThreadCount > 0L)
            }
        }
    }

    @Test
    fun `isSoftwareOpenGlEs routes all tiers to constrained arena budgets and bounded single-worker NONE async tuning`() {
        val expectedByWorkload = mapOf(
            FilamentEngineWorkload.WORLD to FilamentEngineArenaBudget.CONSTRAINED_WORLD,
            FilamentEngineWorkload.PLANET to FilamentEngineArenaBudget.CONSTRAINED_PLANET,
            FilamentEngineWorkload.DRESSING_ROOM to FilamentEngineArenaBudget.CONSTRAINED_DRESSING_ROOM,
            FilamentEngineWorkload.BUILD_STUDIO to FilamentEngineArenaBudget.CONSTRAINED_BUILD_STUDIO,
        )

        for (tier in DeviceTier.entries) {
            for ((workload, expectedBudget) in expectedByWorkload) {
                val swBudget = FilamentEngineArenaBudget.resolve(
                    deviceTier = tier,
                    workload = workload,
                    isLowRamDevice = false,
                    totalDeviceRamBytes = 12L * gib,
                    maxHeapBytes = 1024L * mib,
                    isSoftwareOpenGlEs = true,
                )
                assertEquals(
                    "Software OpenGL ES must select compact arena budget for $tier/$workload",
                    expectedBudget,
                    swBudget,
                )
                assertFalse(swBudget.useFilamentDefaults)

                val swAsync = FilamentEngineAsyncTuning.resolve(
                    deviceTier = tier,
                    workload = workload,
                    isLowRamDevice = false,
                    totalDeviceRamBytes = 12L * gib,
                    maxHeapBytes = 1024L * mib,
                    isSoftwareOpenGlEs = true,
                )
                assertEquals(FilamentEngineAsyncTuning.SOFTWARE_GLES, swAsync)
                assertEquals(FilamentAsynchronousMode.NONE, swAsync.asynchronousMode)
                assertEquals(FilamentEngineAsyncTuning.BUDGET_CONSTRAINED_OR_PLANET_NS, swAsync.asynchronousFrameBudgetNanos)
                assertEquals(FilamentEngineAsyncTuning.JOB_SYSTEM_THREADS_LIGHTWEIGHT_WORKLOAD, swAsync.jobSystemThreadCount)
            }
        }

        // Hardware path (isSoftwareOpenGlEs = false) stays unaffected for high-RAM STANDARD/HIGH_END.
        val hwWorldBudget = FilamentEngineArenaBudget.resolve(
            deviceTier = DeviceTier.HIGH_END,
            workload = FilamentEngineWorkload.WORLD,
            isLowRamDevice = false,
            totalDeviceRamBytes = 12L * gib,
            maxHeapBytes = 1024L * mib,
            isSoftwareOpenGlEs = false,
        )
        val hwWorldAsync = FilamentEngineAsyncTuning.resolve(
            deviceTier = DeviceTier.HIGH_END,
            workload = FilamentEngineWorkload.WORLD,
            isLowRamDevice = false,
            totalDeviceRamBytes = 12L * gib,
            maxHeapBytes = 1024L * mib,
            isSoftwareOpenGlEs = false,
        )
        assertEquals(FilamentEngineArenaBudget.DEFAULT, hwWorldBudget)
        assertEquals(FilamentEngineAsyncTuning.HIGH_END_WORLD, hwWorldAsync)
    }
}
