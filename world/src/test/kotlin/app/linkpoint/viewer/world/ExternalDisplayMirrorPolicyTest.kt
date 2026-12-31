package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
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
    fun `executeSecondaryExternalMirrorPass backs off only the mirror after failed external beginFrame`() {
        val backoff = FilamentBeginFrameBackoff()
        val pacer = ExternalDisplayMirrorPacer()
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.PACED))
        assertEquals(1, pacer.pacedFrameCounter)

        var renderCalled = false
        var endFrameCalled = false

        val swapNs = executeSecondaryExternalMirrorPass(
            mirrorPacer = pacer,
            beginFrame = { false },
            renderPass = { renderCalled = true },
            endFrame = { endFrameCalled = true },
        )

        assertEquals(0L, swapNs)
        assertFalse(renderCalled)
        assertFalse(endFrameCalled)
        assertEquals(0L, backoff.consecutiveSkippedFrames)
        assertFalse(backoff.shouldDeferOptionalWork(gpuFallenBehind = false))
        assertEquals(0, pacer.pacedFrameCounter)

        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.FULL))
        val _ = executeSecondaryExternalMirrorPass(
            mirrorPacer = pacer,
            beginFrame = { false },
            renderPass = { error("Rejected mirror frame cannot render") },
            endFrame = { error("Rejected mirror frame cannot end") },
        )
        assertFalse(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.FULL))
        assertTrue(backoff.shouldAttemptBeginFrame())
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.FULL))
        val _ = executeSecondaryExternalMirrorPass(
            mirrorPacer = pacer,
            beginFrame = { true },
            renderPass = {},
            endFrame = {},
        )
        assertTrue(pacer.shouldRenderFrame(ExternalDisplayMirrorMode.FULL))
        assertEquals(0L, backoff.consecutiveSkippedFrames)
    }

    @Test
    fun `executeSecondaryExternalMirrorPass measures secondary endFrame swap duration on accepted beginFrame`() {
        val backoff = FilamentBeginFrameBackoff()
        val pacer = ExternalDisplayMirrorPacer()
        var clockNs = 10_000_000L
        var renderCalled = false
        var endFrameCalled = false

        val swapNs = executeSecondaryExternalMirrorPass(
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
    fun `secondary mirror preserves AR world and HUD order and skips rejected frames`() {
        val pacer = ExternalDisplayMirrorPacer()
        val calls = mutableListOf<String>()
        fun submit(accepted: Boolean) = executeSecondaryExternalMirrorPass(
            mirrorPacer = pacer,
            beginFrame = {
                calls += "begin"
                accepted
            },
            renderPass = {
                renderSecondaryExternalFramePasses(
                    arCoreSessionActive = true,
                    renderArCoreBackground = { calls += "ar" },
                    renderMainView = { calls += "world" },
                    shouldRenderHuds = true,
                    renderHuds = { calls += "hud" },
                )
            },
            endFrame = { calls += "end" },
        )
        val _ = submit(true)
        assertEquals(listOf("begin", "ar", "world", "hud", "end"), calls)
        calls.clear()
        assertEquals(0L, submit(false))
        assertEquals(listOf("begin"), calls)
    }

    @Test
    fun `secondary swap wall time stays separate from native completion duration and CPU work`() {
        val primarySwapNs = 4_000_000L
        val secondarySwapNs = 3_500_000L
        val combinedSwapNs = primarySwapNs + secondarySwapNs
        val totalWorkNs = 13_500_000L
        val cpuWorkNs = (totalWorkNs - combinedSwapNs).coerceAtLeast(0L)
        assertEquals(6_000_000L, cpuWorkNs)

        // Native callback mode: only the primary completion sample.
        val nativeScratch = LongArray(FilamentGpuCompletionTracker.DEFAULT_MAX_SLOTS)
        nativeScratch[0] = 5_000_000L
        val nativeMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = true,
            drainedGpuCount = 1,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
        )
        assertEquals(5_000_000L, nativeMeasuredGpuNs)

        // Pending native callback: swap wait must not impersonate completion.
        val nativePendingMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = true,
            drainedGpuCount = 0,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
        )
        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, nativePendingMeasuredGpuNs)

        // Software GLES fallback mode: uses combined frameSwapPhaseNs without double-counting.
        val fallbackMeasuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = false,
            drainedGpuCount = 0,
            drainedGpuDurationsScratch = nativeScratch,
            swapPhaseNanos = combinedSwapNs,
        )
        assertEquals(combinedSwapNs, fallbackMeasuredGpuNs)
        assertEquals(
            nativeMeasuredGpuNs,
            resolveFilamentPacingGpuDurationNanos(true, 1, nativeMeasuredGpuNs) {
                error("Fresh completion must not request stale pacing sample")
            },
        )
        assertEquals(
            fallbackMeasuredGpuNs,
            resolveFilamentPacingGpuDurationNanos(false, 0, fallbackMeasuredGpuNs) {
                error("Software fallback must not consult native tracking")
            },
        )

        // End-to-end SharedFramePacingCoordinator + FramePacingTelemetry accounting.
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.HIGH_END,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(deviceTier = DeviceTier.HIGH_END),
        )
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = resolveFilamentGpuDurationSource(useNativeCompletionCallback = true),
        )
        assertEquals(5_000_000L, nativeScratch[0])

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
        assertEquals(FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME, snap.gpuDurationSource)
        assertEquals(5.0f, snap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(7.5f, snap.swapPhaseMs, 0.01f)
        assertEquals(6.0f, snap.cpuFrameMs, 0.01f)
    }

    @Test
    fun `mirror swap without native completion leaves measured telemetry empty`() {
        val scratch = longArrayOf(9_000_000L)
        val swapWaitNs = 7_500_000L
        val measuredNs = resolveFilamentMeasuredGpuDurationNanos(true, 0, scratch, swapWaitNs)
        val tracker = FilamentGpuCompletionTracker()
        assertTrue(tracker.recordSubmission(970_000_000L))
        val _ = tracker.onFrameCompleted(975_000_000L)
        val completed = LongArray(FilamentGpuCompletionTracker.DEFAULT_MAX_SLOTS)
        assertEquals(1, tracker.drainCompletedGpuExecutionsNanos(980_000_000L, completed))
        assertEquals(5_000_000L, completed[0])
        val pacingNs = resolveFilamentPacingGpuDurationNanos(true, 0, measuredNs) {
            tracker.latestGpuExecutionNanos(1_000_000_000L)
        }
        assertEquals(5_000_000L, pacingNs)
        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, measuredNs)
        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.HIGH_END)
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = resolveFilamentGpuDurationSource(useNativeCompletionCallback = true),
        )
        val frameResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = pacingNs,
            swapWaitNanos = swapWaitNs,
            freshGpuExecutionNanos = measuredNs,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = frameResult,
            syncNanos = 0L,
            avatarSkinNanos = 0L,
            uiNanos = 0L,
            swapNanos = swapWaitNs,
            drawCalls = 0,
            triangleCount = 0,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            drainedGpuDurationsNanos = scratch,
            drainedGpuDurationCount = 0,
        )
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(0, snap.gpuDurationSampleCount)
        assertEquals(null, snap.gpuDurationSource)
        assertEquals(null, snap.gpuDurationMeanMs)
        assertEquals(7.5f, snap.swapPhaseMs, 0.01f)
        assertEquals(9_000_000L, scratch[0])
    }

    @Test
    fun `active ARCore external mirror adapts custom projection and UVs and restores primary state`() {
        val primaryProjection = DoubleArray(16) { index -> (index + 1).toDouble() }
        primaryProjection[0] = 2.4
        primaryProjection[5] = 1.35
        val displayAspect = 1080.0 / 1920.0
        val extWidth = 1920
        val extHeight = 1080
        val extAspect = extWidth.toDouble() / extHeight.toDouble()
        val expectedAdapted = ArCoreCoordinateBridge.adaptProjectionForAspect(
            arProjection = primaryProjection,
            displayAspect = displayAspect,
            targetAspect = extAspect,
        )

        val events = mutableListOf<String>()
        val appliedCustomProjections = mutableListOf<DoubleArray>()
        var verticalProjectionCalls = 0
        var appliedUvPair: Pair<Double, Double>? = null
        var restoredHudViewport: Pair<Int, Int>? = null

        val swapNs = executeSecondaryExternalMirrorWithProjection(
            extWidth = extWidth,
            extHeight = extHeight,
            displayWidth = 1080,
            displayHeight = 1920,
            displayAspect = displayAspect,
            fovDegrees = 60.0,
            near = 0.1,
            far = 512.0,
            arCoreSessionActive = true,
            customProjectionMatrix = primaryProjection,
            setExternalViewport = { w, h -> events += "extViewport:$w:$h" },
            setVerticalProjection = { _, _, _, _ -> verticalProjectionCalls++ },
            setCustomProjection = { matrix, near, far ->
                assertEquals(0.1, near, 1e-9)
                assertEquals(512.0, far, 1e-9)
                appliedCustomProjections += matrix.copyOf()
                events += "customProj:${appliedCustomProjections.size}"
            },
            applyExternalAspectUvs = { disp, target ->
                appliedUvPair = disp to target
                events += "applyUvs"
                true
            },
            restoreDisplayAspectUvs = { events += "restoreUvs" },
            restoreHudViewport = { w, h ->
                restoredHudViewport = w to h
                events += "restoreHud:$w:$h"
            },
            executeMirrorPass = {
                events += "renderMirror"
                4_200_000L
            },
        )

        assertEquals(4_200_000L, swapNs)
        assertEquals(0, verticalProjectionCalls)
        assertEquals(2, appliedCustomProjections.size)
        for (i in 0 until 16) {
            assertEquals("Adapted matrix mismatch at [$i]", expectedAdapted[i], appliedCustomProjections[0][i], 1e-9)
            assertEquals("Restored matrix mismatch at [$i]", primaryProjection[i], appliedCustomProjections[1][i], 1e-9)
        }
        val uvPair = requireNotNull(appliedUvPair)
        assertEquals(displayAspect, uvPair.first, 1e-9)
        assertEquals(extAspect, uvPair.second, 1e-9)
        assertEquals(1080 to 1920, restoredHudViewport)
        assertEquals(
            listOf(
                "extViewport:1920:1080",
                "customProj:1",
                "applyUvs",
                "renderMirror",
                "customProj:2",
                "restoreHud:1080:1920",
                "restoreUvs",
            ),
            events,
        )
    }

    @Test
    fun `active ARCore external mirror restores primary projection and display UVs on exception`() {
        val primaryProjection = DoubleArray(16) { index -> (index + 1).toDouble() }
        primaryProjection[0] = 2.0
        val displayAspect = 9.0 / 16.0
        val appliedCustomProjections = mutableListOf<DoubleArray>()
        var restoreUvsCalls = 0
        var restoredHudViewport: Pair<Int, Int>? = null

        var thrown: IllegalStateException? = null
        try {
            val _ = executeSecondaryExternalMirrorWithProjection(
                extWidth = 1920,
                extHeight = 1080,
                displayWidth = 1080,
                displayHeight = 1920,
                displayAspect = displayAspect,
                fovDegrees = 60.0,
                near = 0.1,
                far = 512.0,
                arCoreSessionActive = true,
                customProjectionMatrix = primaryProjection,
                setExternalViewport = { _, _ -> },
                setVerticalProjection = { _, _, _, _ -> error("Standard projection must not be used during active ARCore") },
                setCustomProjection = { matrix, _, _ -> appliedCustomProjections += matrix.copyOf() },
                applyExternalAspectUvs = { _, _ -> true },
                restoreDisplayAspectUvs = { restoreUvsCalls++ },
                restoreHudViewport = { w, h -> restoredHudViewport = w to h },
                executeMirrorPass = { throw IllegalStateException("External swapchain lost") },
            )
        } catch (e: IllegalStateException) {
            thrown = e
        }

        assertEquals("External swapchain lost", thrown?.message)
        assertEquals(2, appliedCustomProjections.size)
        for (i in 0 until 16) {
            assertEquals(primaryProjection[i], appliedCustomProjections[1][i], 1e-9)
        }
        assertEquals(1, restoreUvsCalls)
        assertEquals(1080 to 1920, restoredHudViewport)
    }

    @Test
    fun `active ARCore mirror skips redundant UV restore when external aspect matches display aspect`() {
        val primaryProjection = DoubleArray(16) { index -> (index + 1).toDouble() }
        val matchingAspect = 16.0 / 9.0
        val appliedCustomProjections = mutableListOf<DoubleArray>()
        var applyUvsCalls = 0
        var restoreUvsCalls = 0

        val _ = executeSecondaryExternalMirrorWithProjection(
            extWidth = 1920,
            extHeight = 1080,
            displayWidth = 1920,
            displayHeight = 1080,
            displayAspect = matchingAspect,
            fovDegrees = 60.0,
            near = 0.1,
            far = 512.0,
            arCoreSessionActive = true,
            customProjectionMatrix = primaryProjection,
            setExternalViewport = { _, _ -> },
            setVerticalProjection = { _, _, _, _ -> error("Standard projection must not be used") },
            setCustomProjection = { matrix, _, _ -> appliedCustomProjections += matrix.copyOf() },
            applyExternalAspectUvs = { _, _ ->
                applyUvsCalls++
                false
            },
            restoreDisplayAspectUvs = { restoreUvsCalls++ },
            restoreHudViewport = { _, _ -> },
            executeMirrorPass = { 1_000_000L },
        )

        assertEquals(1, applyUvsCalls)
        assertEquals(0, restoreUvsCalls)
        assertEquals(2, appliedCustomProjections.size)
        for (i in 0 until 16) {
            assertEquals(primaryProjection[i], appliedCustomProjections[1][i], 1e-9)
        }
    }

    @Test
    fun `external mirror falls back to standard perspective when ARCore custom projection is absent or inactive`() {
        val verticalAspects = mutableListOf<Double>()
        var customProjectionCalls = 0
        var applyUvsCalls = 0
        var restoreUvsCalls = 0

        // Active ARCore before first frame populates arCoreCustomProjection.
        val _ = executeSecondaryExternalMirrorWithProjection(
            extWidth = 1920,
            extHeight = 1080,
            displayWidth = 1080,
            displayHeight = 1920,
            displayAspect = 1080.0 / 1920.0,
            fovDegrees = 60.0,
            near = 0.1,
            far = 512.0,
            arCoreSessionActive = true,
            customProjectionMatrix = null,
            setExternalViewport = { _, _ -> },
            setVerticalProjection = { _, aspect, _, _ -> verticalAspects += aspect },
            setCustomProjection = { _, _, _ -> customProjectionCalls++ },
            applyExternalAspectUvs = { _, _ ->
                applyUvsCalls++
                true
            },
            restoreDisplayAspectUvs = { restoreUvsCalls++ },
            restoreHudViewport = { _, _ -> },
            executeMirrorPass = { 2_000_000L },
        )

        assertEquals(2, verticalAspects.size)
        assertEquals(1920.0 / 1080.0, verticalAspects[0], 1e-9)
        assertEquals(1080.0 / 1920.0, verticalAspects[1], 1e-9)
        assertEquals(0, customProjectionCalls)
        assertEquals(0, applyUvsCalls)
        assertEquals(0, restoreUvsCalls)

        // Inactive ARCore with stale custom projection matrix must still use standard perspective.
        verticalAspects.clear()
        val staleProjection = DoubleArray(16) { 1.0 }
        val _ = executeSecondaryExternalMirrorWithProjection(
            extWidth = 1920,
            extHeight = 1080,
            displayWidth = 1080,
            displayHeight = 1920,
            displayAspect = 1080.0 / 1920.0,
            fovDegrees = 60.0,
            near = 0.1,
            far = 512.0,
            arCoreSessionActive = false,
            customProjectionMatrix = staleProjection,
            setExternalViewport = { _, _ -> },
            setVerticalProjection = { _, aspect, _, _ -> verticalAspects += aspect },
            setCustomProjection = { _, _, _ -> customProjectionCalls++ },
            applyExternalAspectUvs = { _, _ ->
                applyUvsCalls++
                true
            },
            restoreDisplayAspectUvs = { restoreUvsCalls++ },
            restoreHudViewport = { _, _ -> },
            executeMirrorPass = { 2_000_000L },
        )

        assertEquals(2, verticalAspects.size)
        assertEquals(1920.0 / 1080.0, verticalAspects[0], 1e-9)
        assertEquals(1080.0 / 1920.0, verticalAspects[1], 1e-9)
        assertEquals(0, customProjectionCalls)
        assertEquals(0, applyUvsCalls)
        assertEquals(0, restoreUvsCalls)
    }
}
