package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuTimingMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalDisplayMirrorPolicyTest {
    private fun budgetSnapshot(tier: AdaptiveFrameGovernor.BudgetTier): AdaptiveFrameGovernor.BudgetSnapshot = AdaptiveFrameGovernor(deviceTier = DeviceTier.HIGH_END).currentSnapshot.copy(tier = tier)

    @Test
    fun `resolveExternalDisplayMirrorMode returns PAUSED on constrained device tier`() {
        val mode = resolveExternalDisplayMirrorMode(
            deviceTier = DeviceTier.CONSTRAINED,
            budget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL),
            powerState = DevicePowerState(),
        )
        assertEquals(ExternalDisplayMirrorMode.PAUSED, mode)
    }

    @Test
    fun `resolveExternalDisplayMirrorMode returns PAUSED under effective Battery Saver`() {
        val fullBudget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL)

        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(),
                batterySaverEnabled = true,
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(appBatterySaver = true),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(osPowerSaveMode = true),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(gameMode = AndroidGameMode.BATTERY),
            ),
        )
    }

    @Test
    fun `resolveExternalDisplayMirrorMode returns PAUSED under active or severe thermal throttling`() {
        val fullBudget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL)

        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(thermalThrottling = true),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(isSevereThermal = true),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(thermalHeadroom = 0.92f),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.STANDARD,
                budget = fullBudget,
                powerState = DevicePowerState(),
                appliedThermalTier = ThermalHeadroomTier.THROTTLED,
            ),
        )
    }

    @Test
    fun `resolveExternalDisplayMirrorMode returns PAUSED under GPU overload or CONSERVE budget`() {
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL),
                powerState = DevicePowerState(),
                gpuOverloaded = true,
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PAUSED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.CONSERVE),
                powerState = DevicePowerState(),
            ),
        )
    }

    @Test
    fun `resolveExternalDisplayMirrorMode returns PACED under BALANCED budget or mild load`() {
        val fullBudget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL)
        val balancedBudget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.BALANCED)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(
                ExternalDisplayMirrorMode.PACED,
                resolveExternalDisplayMirrorMode(
                    deviceTier = tier,
                    budget = balancedBudget,
                    powerState = DevicePowerState(),
                ),
            )
        }
        assertEquals(
            ExternalDisplayMirrorMode.PACED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(thermalHeadroom = 0.80f),
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PACED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.STANDARD,
                budget = fullBudget,
                powerState = DevicePowerState(),
                appliedThermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            ),
        )
        assertEquals(
            ExternalDisplayMirrorMode.PACED,
            resolveExternalDisplayMirrorMode(
                deviceTier = DeviceTier.HIGH_END,
                budget = fullBudget,
                powerState = DevicePowerState(),
                mildLoad = true,
            ),
        )
    }

    @Test
    fun `resolveExternalDisplayMirrorMode returns FULL on unconstrained STANDARD and HIGH_END devices`() {
        val fullBudget = budgetSnapshot(AdaptiveFrameGovernor.BudgetTier.FULL)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (gameMode in listOf(AndroidGameMode.UNSUPPORTED, AndroidGameMode.STANDARD, AndroidGameMode.PERFORMANCE)) {
                assertEquals(
                    ExternalDisplayMirrorMode.FULL,
                    resolveExternalDisplayMirrorMode(
                        deviceTier = tier,
                        budget = fullBudget,
                        powerState = DevicePowerState(gameMode = gameMode),
                    ),
                )
            }
        }
    }

    @Test
    fun `ExternalDisplayMirrorPacer enforces FULL, PACED, PAUSED cadences and resets cleanly`() {
        val pacer = ExternalDisplayMirrorPacer()

        // FULL renders every frame.
        var fullRenders = 0
        repeat(6) {
            if (pacer.shouldRenderFrame(ExternalDisplayMirrorMode.FULL)) fullRenders++
        }
        assertEquals(6, fullRenders)
        assertEquals(ExternalDisplayMirrorMode.FULL, pacer.lastMode)

        // PACED renders every second primary frame.
        val pacedSequence = List(6) { pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED) }
        assertEquals(listOf(true, false, true, false, true, false), pacedSequence)
        assertEquals(ExternalDisplayMirrorMode.PACED, pacer.lastMode)

        // PAUSED renders zero frames and resets cadence phase for immediate recovery.
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED))
        assertEquals(1, pacer.pacedFrameCounter)
        repeat(4) {
            assertFalse(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PAUSED))
        }
        assertEquals(0, pacer.pacedFrameCounter)
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED))

        // Explicit lifecycle reset clears cadence counter and mode.
        assertEquals(1, pacer.pacedFrameCounter)
        pacer.reset()
        assertEquals(0, pacer.pacedFrameCounter)
        assertEquals(ExternalDisplayMirrorMode.PAUSED, pacer.lastMode)
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED))
    }

    @Test
    fun `executeSecondaryExternalMirrorPass notifies beginFrameBackoff on failed external beginFrame`() {
        val backoff = FilamentBeginFrameBackoff()
        val pacer = ExternalDisplayMirrorPacer()
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED))
        assertEquals(1, pacer.pacedFrameCounter)

        var renderCalled = false
        var endFrameCalled = false
        var reportedSkips = -1L

        val swapNs = executeSecondaryExternalMirrorPass(
            beginFrameBackoff = backoff,
            mirrorPacer = pacer,
            beginFrame = { false },
            renderPass = { renderCalled = true },
            endFrame = { endFrameCalled = true },
            onConsecutiveSkipsUpdated = { reportedSkips = it },
        )

        assertEquals(0L, swapNs)
        assertFalse(renderCalled)
        assertFalse(endFrameCalled)
        assertEquals(1L, backoff.consecutiveSkippedFrames)
        assertEquals(1L, reportedSkips)
        assertTrue(backoff.shouldDeferOptionalWork(gpuFallenBehind = false))
        assertEquals(0, pacer.pacedFrameCounter)
    }

    @Test
    fun `executeSecondaryExternalMirrorPass measures secondary endFrame swap duration on accepted beginFrame`() {
        val backoff = FilamentBeginFrameBackoff()
        val pacer = ExternalDisplayMirrorPacer()
        var clockNs = 10_000_000L
        var renderCalled = false
        var endFrameCalled = false

        val swapNs = executeSecondaryExternalMirrorPass(
            beginFrameBackoff = backoff,
            mirrorPacer = pacer,
            nanoTime = { clockNs },
            beginFrame = { true },
            renderPass = {
                renderCalled = true
                clockNs += 1_200_000L // CPU command encoding time (excluded from swap phase)
            },
            endFrame = {
                endFrameCalled = true
                clockNs += 3_400_000L // Secondary swap submission duration
            },
        )

        assertTrue(renderCalled)
        assertTrue(endFrameCalled)
        assertEquals(3_400_000L, swapNs)
        assertEquals(0L, backoff.consecutiveSkippedFrames)
    }

    @Test
    fun `secondary mirror swap duration is accounted in frameSwapPhaseNs and measuredGpuDurationNanos instead of cpuWorkNanos`() {
        val primarySwapNs = 4_000_000L
        val secondarySwapNs = 3_500_000L
        val combinedSwapNs = primarySwapNs + secondarySwapNs
        val totalWorkNs = 13_500_000L
        val cpuWorkNs = (totalWorkNs - combinedSwapNs).coerceAtLeast(0L)
        assertEquals(6_000_000L, cpuWorkNs)

        // Native callback mode: primary completion sample + secondary mirror swap phase.
        val nativeScratch = LongArray(FilamentGpuCompletionTracker.DEFAULT_MAX_SLOTS)
        nativeScratch[0] = 5_000_000L
        val nativeMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = true,
            drainedGpuCount = 1,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
            secondarySwapPhaseNanos = secondarySwapNs,
        )
        assertEquals(8_500_000L, nativeMeasuredGpuNs)

        // Native callback mode before any primary callback drains: falls back to secondary swap phase.
        val nativePendingMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = true,
            drainedGpuCount = 0,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
            secondarySwapPhaseNanos = secondarySwapNs,
        )
        assertEquals(secondarySwapNs, nativePendingMeasuredGpuNs)

        // Software GLES fallback mode: uses combined frameSwapPhaseNs without double-counting.
        val fallbackMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = false,
            drainedGpuCount = 0,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
            secondarySwapPhaseNanos = secondarySwapNs,
        )
        assertEquals(combinedSwapNs, fallbackMeasuredGpuNs)

        // End-to-end SharedFramePacingCoordinator + FramePacingTelemetry accounting.
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.HIGH_END,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(deviceTier = DeviceTier.HIGH_END),
        )
        val telemetry = FramePacingTelemetry(windowSize = 16)
        nativeScratch[0] += secondarySwapNs

        val frameResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = nativeMeasuredGpuNs,
            swapWaitNanos = combinedSwapNs,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = frameResult,
            syncNanos = 2_000_000L,
            avatarSkinNanos = 1_000_000L,
            uiNanos = 500_000L,
            swapNanos = combinedSwapNs,
            drawCalls = 120,
            triangleCount = 24_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            gpuWaitNanos = frameResult.measuredGpuDurationNanos,
            drainedGpuDurationsNanos = nativeScratch,
            drainedGpuDurationCount = 1,
        )

        assertEquals(cpuWorkNs, frameResult.adpfCpuDurationNanos)
        assertEquals(nativeMeasuredGpuNs, frameResult.measuredGpuDurationNanos)
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, snap.gpuDurationSampleCount)
        assertEquals(8.5f, snap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(7.5f, snap.swapPhaseMs, 0.01f)
        assertEquals(6.0f, snap.cpuFrameMs, 0.01f)
    }
}
