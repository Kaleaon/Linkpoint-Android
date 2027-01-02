package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureConcurrencyLimits
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.VSyncMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class WorkerConcurrencyPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun boxKey(detail: Int): SharedGeometryKey.Prim = SharedGeometryKey.Prim(
        params = PrimParams(),
        mirrorMask = 0,
        detail = detail,
    )

    private fun boxSpec(detail: Int): GeometryBuildSpec.Prim = GeometryBuildSpec.Prim(
        params = PrimParams(),
        mirrorMask = 0,
        detail = detail,
        scale = Vec3(1f, 1f, 1f),
        textures = null,
    )

    private fun budgetProfileFor(tier: DeviceTier): MemoryBudgetProfile = when (tier) {
        DeviceTier.CONSTRAINED -> MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )

        DeviceTier.STANDARD -> MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            deviceTier = DeviceTier.STANDARD,
        )

        DeviceTier.HIGH_END -> MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
            deviceTier = DeviceTier.HIGH_END,
        )
    }

    @Test
    fun `resolveMaxBackgroundWorkers covers all DeviceTier, ThermalHeadroomTier, BatterySaver, and core count combinations`() {
        val coreCounts = listOf(1, 2, 3, 4, 6, 8, 12, 16)
        for (tier in DeviceTier.entries) {
            for (cores in coreCounts) {
                val base = when (tier) {
                    DeviceTier.CONSTRAINED -> 1
                    DeviceTier.STANDARD -> minOf(2, maxOf(1, cores / 2))
                    DeviceTier.HIGH_END -> (cores / 2).coerceIn(2, 4)
                }
                assertEquals(
                    "NORMAL + !batterySaver for $tier/$cores",
                    base,
                    SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                        deviceTier = tier,
                        thermalTier = ThermalHeadroomTier.NORMAL,
                        effectiveBatterySaver = false,
                        availableProcessors = cores,
                    ),
                )
                assertEquals(
                    "PRE_THROTTLE + !batterySaver for $tier/$cores",
                    (base / 2).coerceAtLeast(1),
                    SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                        deviceTier = tier,
                        thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                        effectiveBatterySaver = false,
                        availableProcessors = cores,
                    ),
                )
                assertEquals(
                    "THROTTLED + !batterySaver for $tier/$cores",
                    1,
                    SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                        deviceTier = tier,
                        thermalTier = ThermalHeadroomTier.THROTTLED,
                        effectiveBatterySaver = false,
                        availableProcessors = cores,
                    ),
                )
                for (thermalTier in ThermalHeadroomTier.entries) {
                    assertEquals(
                        "effectiveBatterySaver=true for $tier/$thermalTier/$cores",
                        1,
                        SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                            deviceTier = tier,
                            thermalTier = thermalTier,
                            effectiveBatterySaver = true,
                            availableProcessors = cores,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `SharedFramePacingCoordinator emits workerConcurrencyDirty across thermal, Battery Saver, and DeviceTier transitions`() {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.HIGH_END,
            availableProcessors = 8,
        )
        assertEquals(4, coordinator.currentMaxBackgroundWorkers)

        val normalTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = false, batteryPercent = 80, thermalHeadroom = 0.2f),
        )
        val initialSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(initialSync.workerConcurrencyDirty)
        assertEquals(4, initialSync.maxBackgroundWorkers)
        assertFalse(initialSync.workerConcurrencyConstrained)

        // Refresh-rate-only telemetry change leaves worker concurrency clean.
        val refreshOnlySync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry.copy(refreshRateHz = 90f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertFalse(refreshOnlySync.workerConcurrencyDirty)
        assertEquals(4, refreshOnlySync.maxBackgroundWorkers)
        assertFalse(refreshOnlySync.workerConcurrencyConstrained)

        // PRE_THROTTLE steps HIGH_END (4) down by half to 2.
        val preThrottleSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry.copy(
                powerState = normalTelemetry.powerState.copy(thermalHeadroom = 0.80f),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(preThrottleSync.workerConcurrencyDirty)
        assertEquals(2, preThrottleSync.maxBackgroundWorkers)
        assertTrue(preThrottleSync.workerConcurrencyConstrained)

        // THROTTLED clamps to 1.
        val throttledSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry.copy(
                powerState = normalTelemetry.powerState.copy(thermalThrottling = true),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(throttledSync.workerConcurrencyDirty)
        assertEquals(1, throttledSync.maxBackgroundWorkers)
        assertTrue(throttledSync.workerConcurrencyConstrained)

        // Recovery to NORMAL restores 4 workers and clears constraint.
        val recoveredSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(recoveredSync.workerConcurrencyDirty)
        assertEquals(4, recoveredSync.maxBackgroundWorkers)
        assertFalse(recoveredSync.workerConcurrencyConstrained)

        // OS Battery Saver / Game Mode Battery clamps to 1.
        val batterySaverSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry.copy(
                powerState = normalTelemetry.powerState.copy(gameMode = AndroidGameMode.BATTERY),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(batterySaverSync.workerConcurrencyDirty)
        assertEquals(1, batterySaverSync.maxBackgroundWorkers)
        assertTrue(batterySaverSync.workerConcurrencyConstrained)

        // Clearing Game Mode Battery restores 4.
        val batteryClearedSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(batteryClearedSync.workerConcurrencyDirty)
        assertEquals(4, batteryClearedSync.maxBackgroundWorkers)
        assertFalse(batteryClearedSync.workerConcurrencyConstrained)

        // Runtime DeviceTier downgrade HIGH_END -> STANDARD -> CONSTRAINED updates worker limit immediately.
        val toStandard = coordinator.updateDeviceTier(DeviceTier.STANDARD)
        assertTrue(toStandard.tierChanged)
        assertTrue(toStandard.workerConcurrencyDirty)
        assertEquals(2, toStandard.maxBackgroundWorkers)
        assertFalse(toStandard.workerConcurrencyConstrained)

        val toConstrained = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(toConstrained.tierChanged)
        assertTrue(toConstrained.workerConcurrencyDirty)
        assertEquals(1, toConstrained.maxBackgroundWorkers)
        assertFalse(toConstrained.workerConcurrencyConstrained)

        // On CONSTRAINED, entering THROTTLED still emits workerConcurrencyDirty so SharedRenderResourcePool latches the cap.
        val constrainedThrottled = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry.copy(
                powerState = normalTelemetry.powerState.copy(thermalThrottling = true),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(constrainedThrottled.workerConcurrencyDirty)
        assertEquals(1, constrainedThrottled.maxBackgroundWorkers)
        assertTrue(constrainedThrottled.workerConcurrencyConstrained)
    }

    @Test
    fun `BackgroundGeometryWorker updateWorkerCount shrinks cleanly under load, preserves queued work, and scales back up`() {
        val batch1Started = CountDownLatch(2)
        val batch1Release = CountDownLatch(1)
        val jobCounter = AtomicInteger(0)
        val currentJobId = ThreadLocal.withInitial { 0 }
        val activePhase2Packers = AtomicInteger(0)
        val peakPhase2Concurrency = AtomicInteger(0)
        val phase3Barrier = CyclicBarrier(2)

        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-resize",
            workerCount = 2,
            facePacker = { face, tScratch, bScratch ->
                val jobId = if (face.faceIndex == 0) {
                    jobCounter.incrementAndGet().also { currentJobId.set(it) }
                } else {
                    currentJobId.get()
                }
                when (jobId) {
                    1, 2 -> {
                        if (face.faceIndex == 0) {
                            batch1Started.countDown()
                            val _ = batch1Release.await(5, TimeUnit.SECONDS)
                        }
                    }

                    3, 4 -> {
                        val current = activePhase2Packers.incrementAndGet()
                        try {
                            peakPhase2Concurrency.accumulateAndGet(current, ::maxOf)
                        } finally {
                            val _ = activePhase2Packers.decrementAndGet()
                        }
                    }

                    5, 6 -> {
                        if (face.faceIndex == 0) {
                            val _ = phase3Barrier.await(5, TimeUnit.SECONDS)
                        }
                    }
                }
                Geometry.packStaticFace(face, tangentScratch = tScratch, bitangentScratch = bScratch)
            },
        )
        try {
            assertEquals(2, worker.stats().workerCount)
            assertEquals(2, worker.currentWorkerPoolCoreSize())
            assertEquals(2, worker.currentWorkerPoolMaxSize())

            // Start 2 in-flight jobs and enqueue 2 more waiting jobs.
            assertTrue(worker.enqueue(boxKey(detail = 4), boxSpec(detail = 4), distanceSq = 1f))
            assertTrue(worker.enqueue(boxKey(detail = 6), boxSpec(detail = 6), distanceSq = 2f))
            assertTrue("Both workers should start phase 1 jobs", batch1Started.await(5, TimeUnit.SECONDS))

            assertTrue(worker.enqueue(boxKey(detail = 8), boxSpec(detail = 8), distanceSq = 3f))
            assertTrue(worker.enqueue(boxKey(detail = 10), boxSpec(detail = 10), distanceSq = 4f))

            // Shrink concurrency to 1 while 2 jobs are in-flight and 2 are queued.
            worker.updateWorkerCount(1)
            assertEquals(1, worker.stats().workerCount)
            assertEquals(1, worker.currentWorkerPoolCoreSize())
            assertEquals(1, worker.currentWorkerPoolMaxSize())

            // Release phase 1 jobs: both in-flight jobs finish cleanly, excess worker exits, queued jobs run serially.
            batch1Release.countDown()
            assertTrue("All 4 jobs should complete without dropping queued geometry", worker.awaitIdleForTest(5_000L))
            assertEquals(4L, worker.stats().completedCount)
            assertEquals(0, worker.activeWorkerCountForTest())
            assertEquals(1, peakPhase2Concurrency.get())

            // Drain completed entries and verify all 4 keys arrived.
            val drained = mutableSetOf<Int>()
            while (true) {
                val ready = worker.pollReady() ?: break
                val _ = drained.add((ready.key as SharedGeometryKey.Prim).detail)
            }
            assertEquals(setOf(4, 6, 8, 10), drained)

            // Scale back up to 2 while 2 jobs wait (using phase 3 barrier that requires 2 concurrent workers).
            worker.updateWorkerCount(2)
            assertEquals(2, worker.stats().workerCount)
            assertEquals(2, worker.currentWorkerPoolCoreSize())
            assertEquals(2, worker.currentWorkerPoolMaxSize())
            assertTrue(worker.enqueue(boxKey(detail = 12), boxSpec(detail = 12), distanceSq = 1f))
            assertTrue(worker.enqueue(boxKey(detail = 14), boxSpec(detail = 14), distanceSq = 2f))
            assertTrue("Scaled-up workers must run both barrier jobs concurrently", worker.awaitIdleForTest(5_000L))
            assertEquals(6L, worker.stats().completedCount)

            // Values <= 0 clamp to 1.
            worker.updateWorkerCount(0)
            assertEquals(1, worker.stats().workerCount)
            assertEquals(1, worker.currentWorkerPoolMaxSize())
        } finally {
            batch1Release.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `BackgroundGeometryWorker updateWorkerCount is a no-op when ownsExecutor is false`() {
        val externalExecutor = ThreadPoolExecutor(
            2,
            2,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        )
        val worker = BackgroundGeometryWorker(
            threadName = "test-geom-external",
            workerCount = 2,
            executorOverride = externalExecutor,
        )
        try {
            worker.updateWorkerCount(1)
            assertEquals(2, externalExecutor.corePoolSize)
            assertEquals(2, externalExecutor.maximumPoolSize)
            assertEquals(2, worker.stats().workerCount)

            worker.updateWorkerCount(4)
            assertEquals(2, externalExecutor.corePoolSize)
            assertEquals(2, externalExecutor.maximumPoolSize)
            assertEquals(2, worker.stats().workerCount)
        } finally {
            worker.shutdown()
            assertFalse("External executor must not be shut down", externalExecutor.isShutdown)
            val _ = externalExecutor.shutdownNow()
        }
    }

    @Test
    fun `SplitPackWorkerPermitLimiter shrinks without interrupting in-flight jobs and wakes waiters on scale-up`() = runTest {
        val limiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers = 2)
        val job1Gate = CompletableDeferred<Unit>()
        val job2Gate = CompletableDeferred<Unit>()
        val job3Started = CompletableDeferred<Unit>()
        val job4Started = CompletableDeferred<Unit>()

        val job1 = launch {
            limiter.acquire()
            try {
                job1Gate.await()
            } finally {
                limiter.release()
            }
        }
        val job2 = launch {
            limiter.acquire()
            try {
                job2Gate.await()
            } finally {
                limiter.release()
            }
        }
        runCurrent()
        assertEquals(2, limiter.activeWorkerCount)

        // Thermal throttle shrinks limit to 1 while 2 jobs are in-flight.
        limiter.updateConcurrency(
            deviceTier = DeviceTier.HIGH_END,
            thermalTier = ThermalHeadroomTier.THROTTLED,
            effectiveBatterySaver = false,
            availableProcessors = 8,
        )
        assertEquals(1, limiter.maxConcurrentWorkers)
        assertEquals(2, limiter.activeWorkerCount)

        // Queue two additional jobs.
        val job3 = launch {
            limiter.acquire()
            val _ = job3Started.complete(Unit)
            limiter.release()
        }
        val job4 = launch {
            limiter.acquire()
            val _ = job4Started.complete(Unit)
            limiter.release()
        }
        runCurrent()
        assertEquals(2, limiter.pendingWaiterCount)
        assertFalse(job3Started.isCompleted)

        // Completing job1 reduces activeWorkers 2 -> 1 without waking job3 yet (limit is 1).
        val _ = job1Gate.complete(Unit)
        runCurrent()
        assertEquals(1, limiter.activeWorkerCount)
        assertFalse(job3Started.isCompleted)

        // Raising concurrency back to 2 wakes a pending waiter immediately.
        limiter.updateConcurrency(
            deviceTier = DeviceTier.HIGH_END,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            effectiveBatterySaver = false,
            availableProcessors = 8,
        )
        assertEquals(2, limiter.maxConcurrentWorkers)
        runCurrent()
        assertTrue(job3Started.isCompleted)
        assertTrue(job4Started.isCompleted)

        val _ = job2Gate.complete(Unit)
        job1.join()
        job2.join()
        job3.join()
        job4.join()
        assertEquals(0, limiter.activeWorkerCount)
    }

    @Test
    fun `SharedRenderResourcePool retains thermal and Battery Saver worker caps across applyBudgetProfile until recovery`() {
        val pool = SharedRenderResourcePool()
        val externalExecutor = ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        )
        val injectedPool = SharedRenderResourcePool(streamerWorkerExecutor = externalExecutor)
        try {
            val highEndProfile = budgetProfileFor(DeviceTier.HIGH_END)
            val constrainedProfile = budgetProfileFor(DeviceTier.CONSTRAINED)
            val expectedHighEnd = SharedFramePacingCoordinator.workerCountForDeviceTier(DeviceTier.HIGH_END)

            pool.applyBudgetProfile(highEndProfile)
            assertEquals(expectedHighEnd, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(expectedHighEnd, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Apply thermal/Battery Saver cap of 1.
            pool.updateWorkerConcurrency(maxWorkers = 1, powerConstrained = true)
            assertEquals(1, pool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(1, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Subsequent applyBudgetProfile(HIGH_END) must NOT overwrite the active thermal/Battery Saver cap.
            pool.applyBudgetProfile(highEndProfile)
            assertEquals(1, pool.textureStreamer.currentWorkerPoolCoreSize())
            assertEquals(1, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // PRE_THROTTLE cap of 2 also survives applyBudgetProfile(HIGH_END), while CONSTRAINED still clamps to 1.
            pool.updateWorkerConcurrency(maxWorkers = 2, powerConstrained = true)
            pool.applyBudgetProfile(highEndProfile)
            assertEquals(2, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(2, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(1, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Returning to NORMAL clears the power-constrained cap and restores full tier concurrency.
            pool.updateWorkerConcurrency(maxWorkers = expectedHighEnd, powerConstrained = false)
            assertEquals(expectedHighEnd, pool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(expectedHighEnd, pool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // External executor on SharedTextureStreamer remains untouched when ownsExecutor == false.
            injectedPool.updateWorkerConcurrency(maxWorkers = 4, powerConstrained = false)
            assertEquals(1, externalExecutor.corePoolSize)
            assertEquals(1, externalExecutor.maximumPoolSize)
            assertEquals(4, injectedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
        } finally {
            pool.shutdown()
            injectedPool.shutdown()
            val _ = externalExecutor.shutdownNow()
        }
    }

    @Test
    fun `applyWorkerConcurrencyUpdate propagates syncDisplayTelemetry and updateDeviceTier results to sharedPool and geometryWorker`() {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.HIGH_END,
            availableProcessors = 8,
        )
        val sharedPool = SharedRenderResourcePool()
        val geometryWorker = BackgroundGeometryWorker(
            threadName = "test-geom-propagate",
            workerCount = 4,
        )
        try {
            val highEndProfile = budgetProfileFor(DeviceTier.HIGH_END)
            val normalTelemetry = DisplayPowerTelemetry(
                refreshRateHz = 60f,
                powerState = DevicePowerState(isCharging = false, batteryPercent = 80, thermalHeadroom = 0.2f),
            )

            // Initial sync applies HIGH_END (4 workers) across all three pools.
            val initial = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = initial.workerConcurrencyDirty,
                maxBackgroundWorkers = initial.maxBackgroundWorkers,
                powerConstrained = initial.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
            )
            assertEquals(4, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(4, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
            assertEquals(4, geometryWorker.stats().workerCount)
            assertEquals(4, geometryWorker.currentWorkerPoolMaxSize())

            // Thermal PRE_THROTTLE steps all three pools down to 2 and survives applyBudgetProfile.
            val preThrottle = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(thermalHeadroom = 0.80f),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = preThrottle.workerConcurrencyDirty,
                maxBackgroundWorkers = preThrottle.maxBackgroundWorkers,
                powerConstrained = preThrottle.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
            )
            assertEquals(2, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(2, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
            assertEquals(2, geometryWorker.stats().workerCount)
            assertEquals(2, geometryWorker.currentWorkerPoolMaxSize())

            sharedPool.applyBudgetProfile(highEndProfile)
            assertEquals(2, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(2, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)

            // Thermal recovery restores 4 workers across all three pools.
            val recovered = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = recovered.workerConcurrencyDirty,
                maxBackgroundWorkers = recovered.maxBackgroundWorkers,
                powerConstrained = recovered.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
            )
            assertEquals(4, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(4, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
            assertEquals(4, geometryWorker.stats().workerCount)

            // Runtime DeviceTier downgrade shrinks all three pools to 1.
            val downgrade = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = downgrade.workerConcurrencyDirty,
                maxBackgroundWorkers = downgrade.maxBackgroundWorkers,
                powerConstrained = downgrade.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
            )
            assertEquals(1, sharedPool.textureStreamer.currentWorkerPoolMaxSize())
            assertEquals(1, sharedPool.splitPackWorkerPermitLimiter.maxConcurrentWorkers)
            assertEquals(1, geometryWorker.stats().workerCount)
            assertEquals(1, geometryWorker.currentWorkerPoolMaxSize())
        } finally {
            geometryWorker.shutdown()
            sharedPool.shutdown()
        }
    }

    @Test
    fun `applyWorkerConcurrencyUpdate coordinates TextureFetcher limits across PRE_THROTTLE, THROTTLED, Battery Saver, and recovery`() {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.HIGH_END,
            availableProcessors = 8,
        )
        val sharedPool = SharedRenderResourcePool()
        val geometryWorker = BackgroundGeometryWorker(
            threadName = "test-geom-tex-coord",
            workerCount = 4,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val textures = TextureFetcher.forMemoryTier(
            tier = TextureMemoryTier.STANDARD,
            http = stubHttp,
            scope = scope,
            capability = { "https://sim.example/GetTexture" },
            generateCpuMipChain = false,
        )
        try {
            val normalTelemetry = DisplayPowerTelemetry(
                refreshRateHz = 60f,
                powerState = DevicePowerState(isCharging = false, batteryPercent = 80, thermalHeadroom = 0.2f),
            )

            // Unthrottled HIGH_END keeps full TextureMemoryTier.STANDARD limits.
            val initial = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = initial.workerConcurrencyDirty,
                maxBackgroundWorkers = initial.maxBackgroundWorkers,
                powerConstrained = initial.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = initial.thermalTier,
                effectiveBatterySaver = initial.effectiveBatterySaver,
            )
            assertEquals(3, textures.maxConcurrent)
            assertEquals(3, textures.maxAvatarConcurrent)
            assertEquals(2, textures.maxPreloadConcurrent)
            assertEquals(1, textures.maxPreloadDecodeConcurrent)
            assertEquals(8, textures.httpConcurrencyLimit)

            // PRE_THROTTLE steps TextureFetcher down immediately.
            val preThrottle = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(thermalHeadroom = 0.80f),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            assertTrue(preThrottle.workerConcurrencyDirty)
            assertEquals(ThermalHeadroomTier.PRE_THROTTLE, preThrottle.thermalTier)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = preThrottle.workerConcurrencyDirty,
                maxBackgroundWorkers = preThrottle.maxBackgroundWorkers,
                powerConstrained = preThrottle.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = preThrottle.thermalTier,
                effectiveBatterySaver = preThrottle.effectiveBatterySaver,
            )
            assertEquals(1, textures.maxConcurrent)
            assertEquals(2, textures.maxAvatarConcurrent)
            assertEquals(1, textures.maxPreloadConcurrent)
            assertEquals(1, textures.maxPreloadDecodeConcurrent)
            assertEquals(4, textures.httpConcurrencyLimit)

            // THROTTLED clamps all decode gates to 1 and HTTP gate to 2.
            val throttled = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(thermalThrottling = true),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            assertTrue(throttled.workerConcurrencyDirty)
            assertEquals(ThermalHeadroomTier.THROTTLED, throttled.thermalTier)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = throttled.workerConcurrencyDirty,
                maxBackgroundWorkers = throttled.maxBackgroundWorkers,
                powerConstrained = throttled.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = throttled.thermalTier,
                effectiveBatterySaver = throttled.effectiveBatterySaver,
            )
            assertEquals(1, textures.maxConcurrent)
            assertEquals(1, textures.maxAvatarConcurrent)
            assertEquals(1, textures.maxPreloadConcurrent)
            assertEquals(1, textures.maxPreloadDecodeConcurrent)
            assertEquals(2, textures.httpConcurrencyLimit)

            // Thermal recovery restores full STANDARD limits.
            val recovered = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = recovered.workerConcurrencyDirty,
                maxBackgroundWorkers = recovered.maxBackgroundWorkers,
                powerConstrained = recovered.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = recovered.thermalTier,
                effectiveBatterySaver = recovered.effectiveBatterySaver,
            )
            assertEquals(3, textures.maxConcurrent)
            assertEquals(3, textures.maxAvatarConcurrent)
            assertEquals(2, textures.maxPreloadConcurrent)
            assertEquals(8, textures.httpConcurrencyLimit)

            // effectiveBatterySaver clamps TextureFetcher even when thermalTier is NORMAL.
            val batterySaver = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(osPowerSaveMode = true),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            assertTrue(batterySaver.workerConcurrencyDirty)
            assertTrue(batterySaver.effectiveBatterySaver)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = batterySaver.workerConcurrencyDirty,
                maxBackgroundWorkers = batterySaver.maxBackgroundWorkers,
                powerConstrained = batterySaver.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = batterySaver.thermalTier,
                effectiveBatterySaver = batterySaver.effectiveBatterySaver,
            )
            assertEquals(1, textures.maxConcurrent)
            assertEquals(1, textures.maxAvatarConcurrent)
            assertEquals(1, textures.maxPreloadConcurrent)
            assertEquals(2, textures.httpConcurrencyLimit)

            // Clearing Battery Saver while Data Saver is active must NOT exceed Data Saver limits.
            textures.updateDataSaverConcurrencyCeiling(
                TextureConcurrencyLimits(
                    maxConcurrent = 1,
                    maxAvatarConcurrent = 1,
                    maxPreloadConcurrent = 1,
                    maxHttpConcurrent = 3,
                    maxPreloadDecodeConcurrent = 1,
                ),
            )
            val batteryCleared = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = batteryCleared.workerConcurrencyDirty,
                maxBackgroundWorkers = batteryCleared.maxBackgroundWorkers,
                powerConstrained = batteryCleared.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = batteryCleared.thermalTier,
                effectiveBatterySaver = batteryCleared.effectiveBatterySaver,
            )
            assertEquals(1, textures.maxConcurrent)
            assertEquals(1, textures.maxAvatarConcurrent)
            assertEquals(1, textures.maxPreloadConcurrent)
            assertEquals(3, textures.httpConcurrencyLimit)

            // On CONSTRAINED, PRE_THROTTLE -> THROTTLED still emits workerConcurrencyDirty and steps down HTTP 4 -> 2.
            textures.updateDataSaverConcurrencyCeiling(null)
            textures.updateTierLimits(TextureMemoryTier.CONSTRAINED)
            val _ = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
            val constrainedPre = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(thermalHeadroom = 0.80f),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            assertTrue(constrainedPre.workerConcurrencyDirty)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = constrainedPre.workerConcurrencyDirty,
                maxBackgroundWorkers = constrainedPre.maxBackgroundWorkers,
                powerConstrained = constrainedPre.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = constrainedPre.thermalTier,
                effectiveBatterySaver = constrainedPre.effectiveBatterySaver,
            )
            assertEquals(4, textures.httpConcurrencyLimit)

            val constrainedThrottled = coordinator.syncDisplayTelemetry(
                telemetry = normalTelemetry.copy(
                    powerState = normalTelemetry.powerState.copy(thermalThrottling = true),
                ),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = false,
            )
            assertTrue(constrainedThrottled.workerConcurrencyDirty)
            SharedFramePacingCoordinator.applyWorkerConcurrencyUpdate(
                dirty = constrainedThrottled.workerConcurrencyDirty,
                maxBackgroundWorkers = constrainedThrottled.maxBackgroundWorkers,
                powerConstrained = constrainedThrottled.workerConcurrencyConstrained,
                sharedPool = sharedPool,
                geometryWorker = geometryWorker,
                textureFetcher = textures,
                thermalTier = constrainedThrottled.thermalTier,
                effectiveBatterySaver = constrainedThrottled.effectiveBatterySaver,
            )
            assertEquals(2, textures.httpConcurrencyLimit)
        } finally {
            scope.cancel()
            geometryWorker.shutdown()
            sharedPool.shutdown()
        }
    }
}
