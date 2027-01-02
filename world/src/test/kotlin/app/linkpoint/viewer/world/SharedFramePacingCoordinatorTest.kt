package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_FULL_CADENCE_FRAMES
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_MAX_STALE_FRAMES
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesPresentationPacingPolicy
import app.linkpoint.viewer.world.gles.GlesRenderScaleController
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.recordGlesSurfaceErrorSkippedFrame
import app.linkpoint.viewer.world.gles.reportGlesFramePacingAndAdpf
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowMapSize
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowMotionCadence
import app.linkpoint.viewer.world.gles.resolveGlesSurfaceScale
import app.linkpoint.viewer.world.gles.shouldRedrawGlesSunShadowMap
import app.linkpoint.viewer.world.gles.shouldRenderGlesSunShadowMap
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [SharedFramePacingCoordinator] and OpenGL ES budget/overload pass gates.
 */
class SharedFramePacingCoordinatorTest {
    private fun createCoordinator(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        stepDownBehindFrames: Int = 3,
        stepUpHealthyFrames: Int = 5,
        stepDownThresholdFrames: Int = 3,
        stepUpThresholdFrames: Int = 5,
    ): SharedFramePacingCoordinator = SharedFramePacingCoordinator(
        deviceTier = deviceTier,
        vsyncController = AdaptiveVSyncController(
            stepDownBehindFrames = stepDownBehindFrames,
            stepUpHealthyFrames = stepUpHealthyFrames,
            healthWindowFrames = 12,
            minWindowSamples = 8,
            stepDownDropRatio = 0.50f,
            stepUpMaxDropRatio = 0.20f,
        ),
        frameGovernor = AdaptiveFrameGovernor(
            stepDownThresholdFrames = stepDownThresholdFrames,
            stepUpThresholdFrames = stepUpThresholdFrames,
            deviceTier = deviceTier,
        ),
    )

    @Test
    fun `OpenGL ES deadline misses step down governor and V-Sync, and on-target V-Sync waits recover to FULL`() {
        val coordinator = createCoordinator()
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val initialSync = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(60f, initialSync.decision.targetFps, 0.01f)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        // Baseline frame establishes lastPresentedFrameNanos.
        var nowNs = 1_000_000_000L
        val fastCpuWorkNs = 5_000_000L // 5 ms CPU work (< RELAX_RATIO * 16.67 ms = 13 ms)
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = fastCpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )

        // Sustained GPU stalls: fast CPU work before swapBuffersStatus(), but presented intervals
        // miss the 60 Hz deadline (33.3 ms > 16.67 ms + 2 ms tolerance).
        var sawVsyncStepDown = false
        var sawConserve = false
        repeat(12) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = fastCpuWorkNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            assertTrue("Missed V-Sync deadline should be flagged", result.deadlineMissed)
            assertEquals(33_333_333L, result.effectiveFrameDurationNanos)
            if (result.vsyncDirty && coordinator.isGpuOverloaded) {
                sawVsyncStepDown = true
            }
            if (result.budget.tier == BudgetTier.CONSERVE) {
                sawConserve = true
            }
        }
        assertTrue("Expected AdaptiveVSyncController to step down for load", sawVsyncStepDown)
        assertTrue("Expected AdaptiveVSyncController.isSteppedDownForLoad to be true", coordinator.isGpuOverloaded)
        assertTrue("Expected AdaptiveFrameGovernor to step down to CONSERVE", sawConserve)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
        assertFalse(coordinator.currentBudget.allowOptionalPostFx)
        assertTrue(coordinator.currentBudget.sunCascadeReduction >= 2)

        // Sync after V-Sync load step-down caps target FPS to 30 FPS on 60 Hz.
        val steppedDownSync = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(30f, steppedDownSync.decision.targetFps, 0.01f)
        assertEquals(2, steppedDownSync.decision.vsyncInterval)
        assertEquals("Target FPS change must reset presented timestamp", 0L, coordinator.lastPresentedFrameNanos)

        // Healthy frames at on-target 30 FPS intervals (33.33 ms) with fast 5 ms CPU work:
        // effectiveFrameDurationNanos excludes V-Sync idle wait so V-Sync recovers first, then
        // governor steps CONSERVE -> BALANCED -> FULL.
        var sawVsyncRecovery = false
        var sawBalancedRecovery = false
        repeat(30) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = fastCpuWorkNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            assertFalse("On-target V-Sync interval should not be marked as deadline miss", result.deadlineMissed)
            assertEquals(fastCpuWorkNs, result.effectiveFrameDurationNanos)
            if (result.vsyncDirty && !coordinator.isGpuOverloaded) {
                sawVsyncRecovery = true
            }
            if (result.budget.tier == BudgetTier.BALANCED) {
                sawBalancedRecovery = true
            }
        }
        assertTrue("Expected V-Sync load step-down to recover after healthy frames", sawVsyncRecovery)
        assertFalse("Expected isGpuOverloaded to clear after healthy frames", coordinator.isGpuOverloaded)
        assertTrue("Expected governor recovery to step through BALANCED", sawBalancedRecovery)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
        assertTrue(coordinator.currentBudget.allowOptionalPostFx)
        assertEquals(0, coordinator.currentBudget.sunCascadeReduction)
    }

    @Test
    fun `fixed-refresh OS Battery Saver and thermal throttling immediately force CONSERVE and 30 FPS`() {
        val coordinator = createCoordinator()
        val normal60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = false, batteryPercent = 80),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = normal60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(60f, coordinator.currentVSyncDecision.targetFps, 0.01f)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        // 1. OS Battery Saver toggled on the same fixed 60 Hz display (refreshRateHz unchanged).
        val osPowerSave60Hz = normal60Hz.copy(
            powerState = normal60Hz.powerState.copy(osPowerSaveMode = true),
        )
        val saverSync = coordinator.syncDisplayTelemetry(
            telemetry = osPowerSave60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(saverSync.telemetryChanged)
        assertTrue(saverSync.vsyncDirty)
        assertTrue(saverSync.renderScaleDirty)
        assertTrue(saverSync.shadowsDirty)
        assertTrue(saverSync.postProcessingDirty)
        assertTrue(saverSync.budgetTierChanged)
        assertEquals(30f, saverSync.decision.targetFps, 0.01f)
        assertEquals(BudgetTier.CONSERVE, saverSync.budget.tier)
        assertFalse(saverSync.budget.allowOptionalPostFx)
        assertEquals(2, saverSync.budget.sunCascadeReduction)

        // 2. Disable OS Battery Saver and recover to FULL, then trigger thermal throttling on fixed 60 Hz.
        val recoveredCoordinator = createCoordinator()
        val _ = recoveredCoordinator.syncDisplayTelemetry(
            telemetry = normal60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val throttled60Hz = normal60Hz.copy(
            powerState = normal60Hz.powerState.copy(thermalThrottling = true),
        )
        val thermalSync = recoveredCoordinator.syncDisplayTelemetry(
            telemetry = throttled60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(thermalSync.telemetryChanged)
        assertTrue(thermalSync.vsyncDirty)
        assertTrue(thermalSync.renderScaleDirty)
        assertTrue(thermalSync.shadowsDirty)
        assertTrue(thermalSync.postProcessingDirty)
        assertTrue(thermalSync.budgetTierChanged)
        assertEquals(ThermalHeadroomTier.THROTTLED, recoveredCoordinator.appliedThermalTier)
        assertEquals(30f, thermalSync.decision.targetFps, 0.01f)
        assertEquals(BudgetTier.CONSERVE, thermalSync.budget.tier)
    }

    @Test
    fun `Filament explicit gpuFallenBehind and skipped-frame paths drive V-Sync and governor`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var nowNs = 1_000_000_000L
        var sawStepDown = false
        repeat(3) {
            nowNs += 16_666_667L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 4_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = true,
            )
            if (result.vsyncDirty) sawStepDown = true
        }
        assertTrue("Explicit Filament gpuFallenBehind should step down V-Sync", sawStepDown)
        assertTrue(coordinator.isGpuOverloaded)

        // Skipped frames continue driving governor down to CONSERVE.
        repeat(6) {
            val _ = coordinator.recordSkippedFrame(
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
    }

    @Test
    fun `lifecycle resets and cubemap capture overrides clear presentation timing and load hysteresis`() {
        val coordinator = createCoordinator()
        var nowNs = 2_000_000_000L
        repeat(4) {
            nowNs += 40_000_000L
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 25_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertTrue(coordinator.isGpuOverloaded)
        assertTrue(coordinator.lastPresentedFrameNanos > 0L)

        // Lifecycle transition (start / stop / surface loss / EGL context loss) clears both.
        val wasSteppedDown = coordinator.resetOnLifecycleTransition(
            resetRenderedTimestamp = true,
            resetLoadState = true,
        )
        assertTrue(wasSteppedDown)
        assertFalse(coordinator.isGpuOverloaded)
        assertEquals(0L, coordinator.lastPresentedFrameNanos)
        assertEquals(0L, coordinator.lastRenderedFrameNanos)

        // Establish a presented timestamp, then verify cubemap capture resets it and suppresses health recording.
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = 3_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        assertEquals(3_000_000_000L, coordinator.lastPresentedFrameNanos)

        repeat(4) { idx ->
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = 3_000_000_000L + (idx + 1) * 50_000_000L,
                workNanos = 40_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                capturingCubemap = true,
            )
            assertEquals(0L, result.presentedIntervalNanos)
            assertEquals(0L, coordinator.lastPresentedFrameNanos)
            assertFalse(result.vsyncDirty)
        }
        assertFalse("Cubemap capture must not trigger V-Sync load step-down", coordinator.isGpuOverloaded)
    }

    @Test
    fun `GLES optional post-FX and sun shadow gates shed under CONSERVE or GPU overload and re-enable on FULL`() {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 2)
        val fullBudget = gov.currentSnapshot
        assertEquals(BudgetTier.FULL, fullBudget.tier)

        // FULL tier with no overload: both optional post-FX and sun shadows enabled on ES 3.0.
        assertTrue(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = fullBudget.allowOptionalPostFx,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertTrue(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = fullBudget.sunCascadeReduction,
                gpuOverloaded = false,
            ),
        )

        // GPU overload while still in FULL tier: immediately sheds both.
        assertFalse(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = fullBudget.allowOptionalPostFx,
                gpuOverloaded = true,
                thermalThrottling = false,
            ),
        )
        assertFalse(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = fullBudget.sunCascadeReduction,
                gpuOverloaded = true,
            ),
        )

        // CONSERVE tier: sheds both even if gpuOverloaded is false.
        val conserveBudget = gov.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, conserveBudget.tier)
        assertFalse(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = conserveBudget.allowOptionalPostFx,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertFalse(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = conserveBudget.sunCascadeReduction,
                gpuOverloaded = false,
            ),
        )

        // Recovering back to FULL re-enables both automatically.
        repeat(6) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 5_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
        }
        val recoveredBudget = gov.currentSnapshot
        assertEquals(BudgetTier.FULL, recoveredBudget.tier)
        assertTrue(
            isGlesOptionalPostAllowed(
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = recoveredBudget.allowOptionalPostFx,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertTrue(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = recoveredBudget.sunCascadeReduction,
                gpuOverloaded = false,
            ),
        )
    }

    @Test
    fun `effectiveBatterySaver tracks batterySaverEnabled, osPowerSaveMode, and appBatterySaver transitions and marks render gates dirty`() {
        val coordinator = createCoordinator(deviceTier = DeviceTier.CONSTRAINED)
        val normalTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = false, batteryPercent = 80),
        )

        assertFalse(coordinator.effectiveBatterySaver)
        val initialSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.STRICT,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertFalse(coordinator.effectiveBatterySaver)
        assertEquals(30f, initialSync.decision.targetFps, 0.01f)
        assertEquals(2, initialSync.decision.vsyncInterval)
        assertEquals(
            RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).dynamicResMaxScale,
            resolveGlesSurfaceScale(
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = coordinator.effectiveBatterySaver,
                thermalTier = coordinator.appliedThermalTier,
            ),
            0.001f,
        )

        // 1. OS Battery Saver activates without in-app toggle -> effectiveBatterySaver turns true and marks all gates dirty.
        val osSaverTelemetry = normalTelemetry.copy(
            powerState = normalTelemetry.powerState.copy(osPowerSaveMode = true),
        )
        val osSaverSync = coordinator.syncDisplayTelemetry(
            telemetry = osSaverTelemetry,
            vsyncMode = VSyncMode.STRICT,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertTrue(coordinator.effectiveBatterySaver)
        assertTrue(osSaverSync.renderScaleDirty)
        assertTrue(osSaverSync.shadowsDirty)
        assertTrue(osSaverSync.postProcessingDirty)
        assertTrue(osSaverSync.vsyncDirty)
        assertEquals(30f, osSaverSync.decision.targetFps, 0.01f)
        assertEquals("Saver 30Hz", osSaverSync.decision.statusBadge)
        assertEquals(
            WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE,
            resolveGlesSurfaceScale(
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = coordinator.effectiveBatterySaver,
                thermalTier = coordinator.appliedThermalTier,
            ),
            0.001f,
        )

        // 2. Enabling in-app batterySaverEnabled while OS saver is on keeps effectiveBatterySaver true.
        val bothOnSync = coordinator.syncDisplayTelemetry(
            telemetry = osSaverTelemetry,
            vsyncMode = VSyncMode.STRICT,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = true,
            forceSync = false,
        )
        assertTrue(coordinator.effectiveBatterySaver)
        assertTrue(bothOnSync.renderScaleDirty)
        assertTrue(bothOnSync.shadowsDirty)
        assertTrue(bothOnSync.postProcessingDirty)

        // 3. Clearing OS saver while in-app batterySaverEnabled remains true keeps effectiveBatterySaver true.
        val osOffAppOnSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.STRICT,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = true,
            forceSync = false,
        )
        assertTrue(coordinator.effectiveBatterySaver)
        assertTrue(osOffAppOnSync.renderScaleDirty)
        assertTrue(osOffAppOnSync.shadowsDirty)
        assertTrue(osOffAppOnSync.postProcessingDirty)

        // 4. Clearing in-app batterySaverEnabled restores effectiveBatterySaver to false and marks gates dirty.
        val allOffSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.STRICT,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertFalse(coordinator.effectiveBatterySaver)
        assertTrue(allOffSync.renderScaleDirty)
        assertTrue(allOffSync.shadowsDirty)
        assertTrue(allOffSync.postProcessingDirty)

        // 5. Thermal throttling without Battery Saver downscales constrained GLES surface via appliedThermalTier.
        val throttledTelemetry = normalTelemetry.copy(
            powerState = normalTelemetry.powerState.copy(thermalHeadroom = 0.95f),
        )
        val thermalSync = coordinator.syncDisplayTelemetry(
            telemetry = throttledTelemetry,
            vsyncMode = VSyncMode.LOW_LATENCY,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = false,
        )
        assertFalse(coordinator.effectiveBatterySaver)
        assertEquals(ThermalHeadroomTier.THROTTLED, coordinator.appliedThermalTier)
        assertTrue(thermalSync.renderScaleDirty)
        assertTrue(thermalSync.shadowsDirty)
        assertTrue(thermalSync.postProcessingDirty)
        assertEquals(30f, thermalSync.decision.targetFps, 0.01f)
        assertEquals("Thermal 30Hz", thermalSync.decision.statusBadge)
        assertEquals(
            WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE,
            resolveGlesSurfaceScale(
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = coordinator.effectiveBatterySaver,
                thermalTier = coordinator.appliedThermalTier,
            ),
            0.001f,
        )
    }

    @Test
    fun `updateDeviceTier clamps AdaptiveFrameGovernor to BALANCED on CONSTRAINED and treats unchanged tiers as no-ops`() {
        val coordinator = createCoordinator(deviceTier = DeviceTier.STANDARD)
        assertEquals(DeviceTier.STANDARD, coordinator.currentDeviceTier)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        // Unchanged tier is a zero-dirty-flag no-op.
        val noop = coordinator.updateDeviceTier(DeviceTier.STANDARD)
        assertFalse(noop.tierChanged)
        assertFalse(noop.renderScaleDirty)
        assertFalse(noop.shadowsDirty)
        assertFalse(noop.postProcessingDirty)
        assertFalse(noop.budgetTierChanged)
        assertEquals(BudgetTier.FULL, noop.budget.tier)

        // Runtime downgrade to CONSTRAINED clamps governor to BALANCED and marks render scale,
        // shadows, and post-processing dirty.
        val downgraded = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(downgraded.tierChanged)
        assertTrue(downgraded.renderScaleDirty)
        assertTrue(downgraded.shadowsDirty)
        assertTrue(downgraded.postProcessingDirty)
        assertTrue(downgraded.budgetTierChanged)
        assertEquals(DeviceTier.CONSTRAINED, coordinator.currentDeviceTier)
        assertEquals(BudgetTier.BALANCED, downgraded.budget.tier)
        assertEquals(BudgetTier.BALANCED, coordinator.currentBudget.tier)
        assertTrue(downgraded.budget.preferCompactOpaqueRgb565)
        assertTrue(coordinator.currentBudget.preferCompactOpaqueRgb565)

        // Healthy frames on CONSTRAINED must never step back up to FULL.
        var nowNs = 1_000_000_000L
        repeat(20) {
            nowNs += 16_666_666L
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 4_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertEquals(BudgetTier.BALANCED, coordinator.currentBudget.tier)
        assertTrue(coordinator.currentBudget.preferCompactOpaqueRgb565)

        // Repeating CONSTRAINED is a no-op.
        val repeatConstrained = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertFalse(repeatConstrained.tierChanged)
        assertFalse(repeatConstrained.renderScaleDirty)
        assertFalse(repeatConstrained.shadowsDirty)
        assertFalse(repeatConstrained.postProcessingDirty)
        assertFalse(repeatConstrained.budgetTierChanged)
    }

    @Test
    fun `updateDeviceTier immediately refreshes preferCompactOpaqueRgb565 when already in BALANCED`() {
        val coordinator = createCoordinator(deviceTier = DeviceTier.STANDARD)
        val elevatedSync = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(
                refreshRateHz = 60f,
                powerState = DevicePowerState(thermalHeadroom = 0.85f),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(BudgetTier.BALANCED, elevatedSync.budget.tier)
        assertEquals(BudgetTier.BALANCED, coordinator.currentBudget.tier)
        assertFalse(elevatedSync.budget.preferCompactOpaqueRgb565)

        // Reclassifying STANDARD -> CONSTRAINED while already in BALANCED immediately enables RGB565 compaction.
        val toConstrained = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(toConstrained.tierChanged)
        assertFalse(toConstrained.budgetTierChanged)
        assertEquals(BudgetTier.BALANCED, toConstrained.budget.tier)
        assertTrue(toConstrained.budget.preferCompactOpaqueRgb565)
        assertTrue(coordinator.currentBudget.preferCompactOpaqueRgb565)

        // Reclassifying CONSTRAINED -> STANDARD while still in BALANCED immediately disables RGB565 compaction.
        val backToStandard = coordinator.updateDeviceTier(DeviceTier.STANDARD)
        assertTrue(backToStandard.tierChanged)
        assertFalse(backToStandard.budgetTierChanged)
        assertEquals(BudgetTier.BALANCED, backToStandard.budget.tier)
        assertFalse(backToStandard.budget.preferCompactOpaqueRgb565)
        assertFalse(coordinator.currentBudget.preferCompactOpaqueRgb565)
    }

    @Test
    fun `updateDeviceTier to CONSTRAINED does not relax CONSERVE budget during Battery Saver`() {
        val coordinator = createCoordinator(deviceTier = DeviceTier.STANDARD)
        val _ = coordinator.frameGovernor.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(
                refreshRateHz = 60f,
                powerState = DevicePowerState(osPowerSaveMode = true),
            ),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = true,
            forceSync = true,
        )
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)

        val result = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(result.tierChanged)
        assertTrue(result.renderScaleDirty)
        assertTrue(result.shadowsDirty)
        assertTrue(result.postProcessingDirty)
        assertFalse("CONSERVE must not be relaxed to BALANCED", result.budgetTierChanged)
        assertEquals(BudgetTier.CONSERVE, result.budget.tier)
    }

    @Test
    fun `BALANCED budget tier disables local probes and planar mirrors without enabling conserveMode`() {
        val gov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 2,
            deviceTier = DeviceTier.STANDARD,
        )

        val fullSnap = gov.currentSnapshot
        assertEquals(BudgetTier.FULL, fullSnap.tier)
        assertTrue(fullSnap.allowLocalProbeCapture)
        assertTrue(fullSnap.allowPlanarMirrors)
        assertTrue(fullSnap.allowWaterRefraction)
        assertFalse(fullSnap.toFilamentPowerLoadPolicy().conserveMode)

        // Elevated thermal pressure caps the governor to BALANCED immediately.
        val balancedSnap = gov.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, balancedSnap.tier)
        assertFalse(balancedSnap.allowLocalProbeCapture)
        assertFalse(balancedSnap.allowPlanarMirrors)
        assertFalse(balancedSnap.allowWaterRefraction)
        assertTrue(balancedSnap.allowOptionalPostFx)
        assertTrue(balancedSnap.allowDynamicIblRebuilds)
        assertFalse(
            "BALANCED must not set FilamentPowerLoadPolicy.conserveMode",
            balancedSnap.toFilamentPowerLoadPolicy().conserveMode,
        )

        // Thermal throttling steps down to CONSERVE, which disables both reflection passes and sets conserveMode.
        val conserveSnap = gov.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(BudgetTier.CONSERVE, conserveSnap.tier)
        assertFalse(conserveSnap.allowLocalProbeCapture)
        assertFalse(conserveSnap.allowPlanarMirrors)
        assertTrue(conserveSnap.toFilamentPowerLoadPolicy().conserveMode)
    }

    @Test
    fun `ADPF timing fields report non-zero GPU durations on healthy and skipped frames while clamping swapInterval sleep`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val target60Ns = 16_666_666L

        // 1. Healthy Filament frame without measured GPU wait: gpuDurationNanos remains 0L.
        var nowNs = 1_000_000_000L
        val baseline = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
        )
        assertEquals(5_000_000L, baseline.adpfCpuDurationNanos)
        assertEquals(0L, baseline.adpfGpuDurationNanos)
        assertEquals(5_000_000L, baseline.adpfTotalDurationNanos)

        // 1b. Healthy Filament frame with measured gpuWaitNanos reports non-zero adpfGpuDurationNanos.
        nowNs += 16_666_667L
        val filamentGpuWait = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            gpuWaitNanos = 2_500_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
        )
        assertFalse(filamentGpuWait.deadlineMissed)
        assertEquals(5_000_000L, filamentGpuWait.adpfCpuDurationNanos)
        assertEquals(2_500_000L, filamentGpuWait.adpfGpuDurationNanos)
        assertEquals(7_500_000L, filamentGpuWait.adpfTotalDurationNanos)

        // 2. Healthy GLES frame with swapInterval == 1 reports measured GPU wait in ADPF GPU time.
        nowNs += 16_666_667L
        val glesSwapWait = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 4_500_000L,
            gpuWaitNanos = 3_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            swapInterval = 1,
        )
        assertFalse(glesSwapWait.deadlineMissed)
        assertEquals(7_500_000L, glesSwapWait.effectiveFrameDurationNanos)
        assertEquals(4_500_000L, glesSwapWait.adpfCpuDurationNanos)
        assertEquals(3_000_000L, glesSwapWait.adpfGpuDurationNanos)
        assertEquals(7_500_000L, glesSwapWait.adpfTotalDurationNanos)

        // 2b. Healthy GLES frame with swapInterval == 2 (30 FPS on 60 Hz panel) clamps 1-vsync sleep
        // (~16.67ms) from gpuWaitNanos so only excess GPU work above V-Sync sleep is reported.
        val glesSwapInterval2Excess = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs + 33_333_333L,
            workNanos = 4_500_000L,
            gpuWaitNanos = 18_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
        )
        nowNs += 33_333_333L
        assertFalse(glesSwapInterval2Excess.deadlineMissed)
        assertEquals(4_500_000L, glesSwapInterval2Excess.adpfCpuDurationNanos)
        assertEquals(18_000_000L - target60Ns, glesSwapInterval2Excess.adpfGpuDurationNanos)
        assertEquals(4_500_000L + (18_000_000L - target60Ns), glesSwapInterval2Excess.adpfTotalDurationNanos)

        // 2c. Healthy GLES frame with swapInterval == 2 where gpuWaitNanos <= 1-vsync sleep clamps to 0L.
        val glesSwapInterval2PureSleep = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs + 33_333_333L,
            workNanos = 4_500_000L,
            gpuWaitNanos = 12_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
        )
        nowNs += 33_333_333L
        assertEquals(4_500_000L, glesSwapInterval2PureSleep.adpfCpuDurationNanos)
        assertEquals(0L, glesSwapInterval2PureSleep.adpfGpuDurationNanos)
        assertEquals(4_500_000L, glesSwapInterval2PureSleep.adpfTotalDurationNanos)

        // 3. Filament explicitGpuFallenBehind inflates ADPF total and attributes excess above CPU to GPU.
        nowNs += 16_666_667L
        val gpuBehind = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 4_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
        )
        assertEquals(4_000_000L, gpuBehind.adpfCpuDurationNanos)
        assertTrue(
            "GPU-behind frame must inflate ADPF total duration above 60 Hz target",
            gpuBehind.adpfTotalDurationNanos > target60Ns,
        )
        assertEquals(gpuBehind.adpfTotalDurationNanos - 4_000_000L, gpuBehind.adpfGpuDurationNanos)

        // 4. Missed V-Sync deadline inflates ADPF total to at least the presented interval and
        // attributes the non-CPU overrun to adpfGpuDurationNanos.
        nowNs += 33_333_333L
        val missed = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            gpuWaitNanos = 8_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            swapInterval = 1,
        )
        assertTrue(missed.deadlineMissed)
        assertEquals(5_000_000L, missed.adpfCpuDurationNanos)
        assertEquals(33_333_333L, missed.adpfTotalDurationNanos)
        assertEquals(33_333_333L - 5_000_000L, missed.adpfGpuDurationNanos)

        // 5. Skipped beginFrame emits inflated ADPF overrun total duration with non-zero GPU duration
        // while keeping effectiveFrameDurationNanos == 0.
        val skipped = coordinator.recordSkippedFrame(
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            workNanos = 500_000L,
        )
        assertEquals(0L, skipped.effectiveFrameDurationNanos)
        assertEquals(500_000L, skipped.adpfCpuDurationNanos)
        assertTrue(
            "Skipped frame must report overrun ADPF total duration above 60 Hz target",
            skipped.adpfTotalDurationNanos > target60Ns,
        )
        assertEquals(skipped.adpfTotalDurationNanos - 500_000L, skipped.adpfGpuDurationNanos)
        assertTrue("Skipped frame must report non-zero ADPF GPU duration", skipped.adpfGpuDurationNanos > 0L)
    }

    @Test
    fun `ADPF GPU duration forwards non-zero gpuDurationNanos into RenderPerformanceHintController on API 35+`() {
        val reportedGpuDurations = mutableListOf<Long>()
        val reportedTotalDurations = mutableListOf<Long>()
        val fakeAdapter = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) {
                reportedTotalDurations += actualDurationNanos
            }

            override fun reportActualWorkDuration(
                totalDurationNanos: Long,
                cpuDurationNanos: Long,
                gpuDurationNanos: Long,
                workPeriodStartTimestampNanos: Long,
            ) {
                reportedTotalDurations += totalDurationNanos
                reportedGpuDurations += gpuDurationNanos
            }

            override fun updateTargetWorkDuration(targetDurationNanos: Long) {}
            override fun close() {}
        }
        val controller = RenderPerformanceHintController(
            sdkInt = android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM,
            sessionFactory = { _, _ -> fakeAdapter },
            tidProvider = { 1234 },
        )
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val rendered = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 5_000_000L,
            gpuWaitNanos = 3_200_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        controller.reportActualWorkDuration(
            totalDurationNanos = rendered.adpfTotalDurationNanos,
            cpuDurationNanos = rendered.adpfCpuDurationNanos,
            gpuDurationNanos = rendered.adpfGpuDurationNanos,
            workPeriodStartTimestampNanos = 995_000_000L,
            targetFps = 60f,
        )

        val skipped = coordinator.recordSkippedFrame(
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            workNanos = 400_000L,
        )
        controller.reportActualWorkDuration(
            totalDurationNanos = skipped.adpfTotalDurationNanos,
            cpuDurationNanos = skipped.adpfCpuDurationNanos,
            gpuDurationNanos = skipped.adpfGpuDurationNanos,
            workPeriodStartTimestampNanos = 1_016_000_000L,
            targetFps = 60f,
        )

        assertEquals(2, reportedGpuDurations.size)
        assertEquals(3_200_000L, reportedGpuDurations[0])
        assertTrue("Skipped frame must forward non-zero GPU duration to ADPF", reportedGpuDurations[1] > 0L)
        assertEquals(8_200_000L, reportedTotalDurations[0])
        assertTrue(reportedTotalDurations[1] > 16_666_666L)
    }

    @Test
    fun `non-zero gpuWaitNanos forwards adpfGpuDurationNanos into RenderPerformanceHintController on API 35`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var reportedTotal = 0L
        var reportedCpu = 0L
        var reportedGpu = 0L
        var reportedStart = 0L
        val controller = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, _ ->
                object : PerformanceHintSessionAdapter {
                    override fun reportActualWorkDuration(actualDurationNanos: Long) {
                        reportedTotal = actualDurationNanos
                    }

                    override fun reportActualWorkDuration(
                        totalDurationNanos: Long,
                        cpuDurationNanos: Long,
                        gpuDurationNanos: Long,
                        workPeriodStartTimestampNanos: Long,
                    ) {
                        reportedTotal = totalDurationNanos
                        reportedCpu = cpuDurationNanos
                        reportedGpu = gpuDurationNanos
                        reportedStart = workPeriodStartTimestampNanos
                    }

                    override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

                    override fun close() = Unit
                }
            },
            tidProvider = { 1234 },
        )

        val workStartNs = 2_000_000_000L
        val result = coordinator.recordRenderedFrame(
            frameTimeNanos = workStartNs,
            workNanos = 5_200_000L,
            gpuWaitNanos = 7_400_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
        )
        assertEquals(5_200_000L, result.adpfCpuDurationNanos)
        assertEquals(7_400_000L, result.adpfGpuDurationNanos)
        assertEquals(12_600_000L, result.adpfTotalDurationNanos)

        controller.reportActualWorkDuration(
            totalDurationNanos = result.adpfTotalDurationNanos,
            cpuDurationNanos = result.adpfCpuDurationNanos,
            gpuDurationNanos = result.adpfGpuDurationNanos,
            workPeriodStartTimestampNanos = workStartNs,
            targetFps = 60f,
        )
        assertEquals(12_600_000L, reportedTotal)
        assertEquals(5_200_000L, reportedCpu)
        assertEquals(7_400_000L, reportedGpu)
        assertEquals(workStartNs, reportedStart)
        controller.close()
    }

    @Test
    fun `FilamentGpuCompletionTracker matches FIFO callbacks evicts stale samples and coexists with FirstFrameSwapChainCallbackTracker`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )

        // Before any completion callback, returns UNMEASURED_GPU_EXECUTION_NANOS.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.latestGpuExecutionNanos(10_000_000L),
        )
        assertTrue(tracker.recordSubmission(10_000_000L))
        assertEquals(1, tracker.activeSubmissionCount)

        // Backend callback completes 6ms later -> measures exact 6ms GPU execution without VSync idle wait.
        assertEquals(6_000_000L, tracker.onFrameCompleted(16_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)
        assertEquals(6_000_000L, tracker.latestGpuExecutionNanos(26_000_000L))

        // Stale sample older than maxSampleAgeNanos (100ms) is evicted to UNMEASURED.
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.latestGpuExecutionNanos(120_000_000L),
        )

        // Fill all 4 slots without callbacks, then submit a 5th -> evicts oldest (20ms).
        assertTrue(tracker.recordSubmission(20_000_000L))
        assertTrue(tracker.recordSubmission(30_000_000L))
        assertTrue(tracker.recordSubmission(40_000_000L))
        assertTrue(tracker.recordSubmission(50_000_000L))
        assertEquals(4, tracker.activeSubmissionCount)
        assertTrue(tracker.recordSubmission(60_000_000L))
        assertEquals(4, tracker.activeSubmissionCount)

        // Next completion matches the new oldest slot (30ms), not the evicted 20ms slot.
        assertEquals(5_000_000L, tracker.onFrameCompleted(35_000_000L))
        assertEquals(3, tracker.activeSubmissionCount)
        tracker.reset()
        assertEquals(0, tracker.activeSubmissionCount)

        // Coexistence / multiplexing with FirstFrameSwapChainCallbackTracker across primary and external swapchains.
        val attachedCallbacks = LinkedHashMap<String, () -> Unit>()
        var firstFrameSignals = 0
        var firstFrameCompleted = false
        val swapChainTracker = FirstFrameSwapChainCallbackTracker<String>(
            attachCallback = { sc ->
                attachedCallbacks[sc] = {
                    val _ = tracker.onFrameCompleted(204_000_000L)
                    if (!firstFrameCompleted) {
                        firstFrameCompleted = true
                        firstFrameSignals++
                    }
                }
            },
            detachCallback = { sc ->
                val _ = attachedCallbacks.remove(sc)
                tracker.reset()
            },
        )

        swapChainTracker.attachIfNeeded("primary-sc")
        assertTrue(tracker.recordSubmission(200_000_000L))
        attachedCallbacks["primary-sc"]?.invoke()
        assertEquals(1, firstFrameSignals)
        assertEquals(4_000_000L, tracker.latestGpuExecutionNanos(205_000_000L))
        // Callback stays attached after first frame so subsequent frames keep measuring GPU time.
        assertEquals("primary-sc", swapChainTracker.activeSwapChain)

        // Switching to external swapchain detaches primary, resets stale pending submissions, and attaches external.
        swapChainTracker.attachIfNeeded("external-sc")
        assertEquals("external-sc", swapChainTracker.activeSwapChain)
        assertEquals(0, tracker.activeSubmissionCount)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.latestGpuExecutionNanos(206_000_000L),
        )
        assertTrue(tracker.recordSubmission(201_000_000L))
        attachedCallbacks["external-sc"]?.invoke()
        // One-shot first-frame signal does not re-fire, while external GPU duration is recorded.
        assertEquals(1, firstFrameSignals)
        assertEquals(3_000_000L, tracker.latestGpuExecutionNanos(206_000_000L))

        // Cleanup detaches callback and resets tracker.
        swapChainTracker.clear()
        assertEquals(null, swapChainTracker.activeSwapChain)
        assertEquals(0, tracker.activeSubmissionCount)
    }

    @Test
    fun `FilamentGpuCompletionTracker handles inline endFrame completion without FIFO drift rolls back on throw and consumes fresh telemetry once`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )

        // Frame 1: recordSubmission BEFORE endFrame(), inline callback fires DURING endFrame().
        val frame1SubmitNs = 10_000_000L
        assertTrue(tracker.recordSubmission(frame1SubmitNs))
        // Inline callback fires during endFrame() 4ms later while pendingCount == 1.
        assertEquals(4_000_000L, tracker.onFrameCompleted(14_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)
        assertEquals(4_000_000L, tracker.latestGpuExecutionNanos(15_000_000L))
        // Telemetry consumes fresh completion exactly once.
        assertEquals(4_000_000L, tracker.consumeFreshGpuExecutionNanos(15_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeFreshGpuExecutionNanos(16_000_000L),
        )
        // Bounded-age cached value remains available for ADPF/pacing until maxSampleAgeNanos.
        assertEquals(4_000_000L, tracker.latestGpuExecutionNanos(50_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.latestGpuExecutionNanos(120_000_000L),
        )

        // Frame 2 & 3 pipelined: FIFO order stays aligned when Frame 2 completes during Frame 3's endFrame().
        assertTrue(tracker.recordSubmission(200_000_000L))
        assertTrue(tracker.recordSubmission(216_000_000L))
        assertEquals(2, tracker.activeSubmissionCount)
        assertEquals(7_000_000L, tracker.onFrameCompleted(207_000_000L))
        assertEquals(1, tracker.activeSubmissionCount)
        assertEquals(6_000_000L, tracker.onFrameCompleted(222_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)

        // Rollback removes only the failed submission when endFrame() throws, preserving older pending entries.
        assertTrue(tracker.recordSubmission(300_000_000L))
        assertTrue(tracker.recordSubmission(316_000_000L))
        assertEquals(2, tracker.activeSubmissionCount)
        assertTrue(tracker.rollbackLastSubmission(316_000_000L))
        assertEquals(1, tracker.activeSubmissionCount)
        // Non-matching timestamp does not remove the older entry.
        assertFalse(tracker.rollbackLastSubmission(316_000_000L))
        assertEquals(1, tracker.activeSubmissionCount)
        // Older entry (300ms) still pairs cleanly.
        assertEquals(8_000_000L, tracker.onFrameCompleted(308_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)
    }

    @Test
    fun `FilamentGpuCompletionTracker pairs inline endFrame callbacks without FIFO shift and rolls back on throw`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )

        // Discarding on an empty tracker is a safe no-op.
        assertFalse(tracker.discardLatestSubmission())
        assertEquals(0, tracker.activeSubmissionCount)

        // Helper modeling the pre-endFrame submission recording + catch rollback + post-endFrame consume contract.
        fun submitFrame(
            swapStartNs: Long,
            consumeNowNs: Long,
            useNativeCompletionCallback: Boolean = true,
            endFrame: () -> Unit,
        ): Long {
            val recorded = useNativeCompletionCallback && tracker.recordSubmission(swapStartNs)
            try {
                endFrame()
            } catch (t: Throwable) {
                if (recorded) {
                    val _ = tracker.discardLatestSubmission()
                }
                throw t
            }
            return if (useNativeCompletionCallback) {
                tracker.consumeLatestGpuExecutionNanos(consumeNowNs)
            } else {
                SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
        }

        // Frame 1: inline completion fires synchronously during endFrame() -> measured on the same frame with zero pending slots left.
        val frame1Duration = submitFrame(swapStartNs = 100_000_000L, consumeNowNs = 103_000_000L) {
            assertEquals(2_500_000L, tracker.onFrameCompleted(102_500_000L))
        }
        assertEquals(2_500_000L, frame1Duration)
        assertEquals(0, tracker.activeSubmissionCount)

        // Frame 2: inline completion with identical nanosecond timestamp (0ns) pops FIFO safely and reports UNMEASURED.
        val frame2Duration = submitFrame(swapStartNs = 116_000_000L, consumeNowNs = 116_000_000L) {
            assertEquals(
                SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
                tracker.onFrameCompleted(116_000_000L),
            )
        }
        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, frame2Duration)
        assertEquals(0, tracker.activeSubmissionCount)

        // Frame 3: asynchronous completion does not fire during endFrame(); Frame 4 completes Frame 3 inline before Frame 4 finishes.
        val frame3Duration = submitFrame(swapStartNs = 132_000_000L, consumeNowNs = 133_000_000L) {
            // GPU still busy; no callback yet.
        }
        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, frame3Duration)
        assertEquals(1, tracker.activeSubmissionCount)

        // Frame 4: endFrame() throws while Frame 3 is still pending -> rollback removes Frame 4 without disturbing Frame 3.
        var caught = false
        try {
            val _ = submitFrame(swapStartNs = 148_000_000L, consumeNowNs = 149_000_000L) {
                throw IllegalStateException("simulated endFrame failure")
            }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(1, tracker.activeSubmissionCount)

        // Frame 5: Frame 3 finishes during Frame 5's endFrame() -> paired strictly with Frame 3's 132ms timestamp (no 1-frame shift).
        val frame5Observed = submitFrame(swapStartNs = 164_000_000L, consumeNowNs = 166_000_000L) {
            assertEquals(7_000_000L, tracker.onFrameCompleted(139_000_000L))
        }
        assertEquals(7_000_000L, frame5Observed)
        assertEquals(1, tracker.activeSubmissionCount)

        // Frame 5 then completes -> paired strictly with Frame 5's 164ms timestamp.
        assertEquals(4_500_000L, tracker.onFrameCompleted(168_500_000L))
        assertEquals(0, tracker.activeSubmissionCount)
        assertEquals(4_500_000L, tracker.consumeLatestGpuExecutionNanos(170_000_000L))

        // When native completion callbacks are disabled, no submission is recorded and duration remains UNMEASURED.
        val disabledDuration = submitFrame(
            swapStartNs = 180_000_000L,
            consumeNowNs = 181_000_000L,
            useNativeCompletionCallback = false,
        ) {
            // No callback attached.
        }
        assertEquals(SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS, disabledDuration)
        assertEquals(0, tracker.activeSubmissionCount)
    }

    @Test
    fun `recordRenderedFrame separates measuredGpuDurationNanos from ADPF floors and PostFrameGovernorReconciliation never falls back to ADPF`() {
        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(windowSize = 16)
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        // Unmeasured hardware GPU under backpressure: ADPF gets non-negative floor, measuredGpuDurationNanos stays -1L.
        val backpressureResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos = 4_000_000L,
        )
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            backpressureResult.measuredGpuDurationNanos,
        )
        assertTrue(
            "ADPF GPU duration must preserve backpressure floor",
            backpressureResult.adpfGpuDurationNanos > 4_000_000L,
        )

        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = backpressureResult,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 4_000_000L,
            drawCalls = 50,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        val unmeasuredSnap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(0, unmeasuredSnap.gpuDurationSampleCount)
        assertEquals(null, unmeasuredSnap.gpuDurationMeanMs)
        assertEquals(null, unmeasuredSnap.gpuDurationP50Ms)
        assertEquals(null, unmeasuredSnap.gpuDurationP95Ms)
        assertEquals(null, unmeasuredSnap.gpuDurationSource)
        assertEquals(0f, unmeasuredSnap.gpuFrameMs, 1e-4f)

        // Cached pacing GPU duration with UNMEASURED fresh completion keeps ADPF active without polluting telemetry.
        val cachedOnlyResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_016_666_667L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = 9_000_000L,
            swapWaitNanos = 0L,
            freshGpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
        )
        assertEquals(9_000_000L, cachedOnlyResult.adpfGpuDurationNanos)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            cachedOnlyResult.measuredGpuDurationNanos,
        )
    }

    @Test
    fun `healthy Filament frames with asynchronous gpuExecutionNanos evaluate pipelined maxOf without false VSync step-downs`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val frameIntervalNs = 16_666_667L
        var nowNs = 1_000_000_000L
        // CPU = 10ms, asynchronous GPU = 11ms: serially summed = 21ms (> 18.67ms deadline),
        // but pipelined maxOf(10ms, 11ms) = 11ms (well within 60 FPS budget).
        repeat(20) {
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 10_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
                targetFps = 60f,
                displayRefreshHz = 60f,
                gpuExecutionNanos = 11_000_000L,
                swapWaitNanos = 0L,
            )
            assertFalse("Pipelined 10ms CPU + 11ms GPU must not miss 60 FPS deadline", result.deadlineMissed)
            assertFalse("Healthy pipelined frames must not step down VSync", coordinator.vsyncController.isSteppedDownForLoad)
            assertEquals(11_000_000L, result.effectiveFrameDurationNanos)
            assertEquals(10_000_000L, result.adpfCpuDurationNanos)
            assertEquals(11_000_000L, result.adpfGpuDurationNanos)
            assertEquals(11_000_000L, result.adpfTotalDurationNanos)
            nowNs += frameIntervalNs
        }

        // Software Filament fallback (unmeasured GPU execution + 0 swapWait) also reports zero false misses.
        val swResult = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 7_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos = 0L,
        )
        assertFalse(swResult.deadlineMissed)
        assertEquals(7_000_000L, swResult.effectiveFrameDurationNanos)
        assertEquals(0L, swResult.adpfGpuDurationNanos)
        assertEquals(7_000_000L, swResult.adpfTotalDurationNanos)
    }

    @Test
    fun `GLES frames with swapInterval greater than 1 preserve non-zero adpfGpuDurationNanos and telemetry gpuFrameMs`() {
        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(windowSize = 16)
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var nowNs = 2_000_000_000L
        repeat(4) {
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 2,
                gpuExecutionNanos = 8_500_000L,
                swapWaitNanos = 14_000_000L,
            )
            assertFalse("Healthy 30 FPS GLES frame must not miss deadline", result.deadlineMissed)
            assertEquals(8_500_000L, result.effectiveFrameDurationNanos)
            assertEquals(5_000_000L, result.adpfCpuDurationNanos)
            assertEquals(8_500_000L, result.adpfGpuDurationNanos)
            assertEquals(8_500_000L, result.measuredGpuDurationNanos)
            assertEquals(8_500_000L, result.adpfTotalDurationNanos)

            telemetry.recordRenderLoopFrame(
                frameDurationNanos = result.effectiveFrameDurationNanos,
                deadlineMissed = result.deadlineMissed,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 500_000L,
                swapNanos = 14_000_000L,
                drawCalls = 42,
                triangleCount = 12_000,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                cpuWorkNanos = result.adpfCpuDurationNanos,
                gpuWaitNanos = result.measuredGpuDurationNanos,
            )
            nowNs += 33_333_333L
        }

        val snapshot = telemetry.snapshot(nowNs)
        assertEquals(8.5f, snapshot.gpuFrameMs, 0.05f)
        assertEquals(8.5f, snapshot.gpuDurationMeanMs ?: 0f, 0.05f)
    }

    @Test
    fun `GlesWorldRenderer surface error and not-ready statuses record skipped frames in telemetry`() {
        val telemetry = FramePacingTelemetry(windowSize = 16)

        assertFalse(
            recordGlesSurfaceErrorSkippedFrame(
                status = GlesEglStatus.OK,
                frameTelemetry = telemetry,
                targetFps = 60f,
                workNanos = 4_000_000L,
            ),
        )
        assertFalse(
            recordGlesSurfaceErrorSkippedFrame(
                status = GlesEglStatus.CONTEXT_LOST,
                frameTelemetry = telemetry,
                targetFps = 60f,
                workNanos = 4_000_000L,
            ),
        )
        assertEquals(0, telemetry.snapshot().sampleCount)

        assertTrue(
            recordGlesSurfaceErrorSkippedFrame(
                status = GlesEglStatus.SURFACE_ERROR,
                frameTelemetry = telemetry,
                targetFps = 60f,
                workNanos = 5_000_000L,
            ),
        )
        assertTrue(
            recordGlesSurfaceErrorSkippedFrame(
                status = GlesEglStatus.NOT_READY,
                frameTelemetry = telemetry,
                targetFps = 60f,
                workNanos = 3_000_000L,
            ),
        )

        val snap = telemetry.snapshot()
        assertEquals(2, snap.sampleCount)
        assertEquals(2, snap.jankFrames)
        assertEquals(100f, snap.jankPercent, 0.01f)
        assertEquals(4.0f, snap.cpuFrameMs, 0.01f)
    }

    @Test
    fun `GLES sun shadow map size enforces device tier, detail, overload, and battery caps`() {
        val constrainedCap = RenderTierPolicy.CONSTRAINED_MAX_SHADOW_MAP_SIZE
        assertEquals(1024, constrainedCap)

        // DeviceTier.CONSTRAINED never exceeds 1024px on 1080p viewports regardless of detail or scale.
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920)) {
            for (detail in 1..3) {
                for (scale in listOf(0.5f, 1.0f, 1.5f)) {
                    val size = resolveGlesSunShadowMapSize(
                        viewportWidth = w,
                        viewportHeight = h,
                        shadowDetail = detail,
                        shadowResolutionScale = scale,
                        deviceTier = DeviceTier.CONSTRAINED,
                    )
                    assertTrue(
                        "CONSTRAINED shadow map ($w x $h, detail=$detail, scale=$scale) was $size",
                        size in 256..constrainedCap,
                    )
                }
                assertEquals(
                    528,
                    resolveGlesSunShadowMapSize(w, h, detail, 0.5f, deviceTier = DeviceTier.CONSTRAINED),
                )
                assertEquals(
                    1024,
                    resolveGlesSunShadowMapSize(w, h, detail, 1.0f, deviceTier = DeviceTier.CONSTRAINED),
                )
                assertEquals(
                    1024,
                    resolveGlesSunShadowMapSize(w, h, detail, 1.5f, deviceTier = DeviceTier.CONSTRAINED),
                )
            }
        }

        // STANDARD and HIGH_END match Filament's power-of-two detail-scaled ceilings (1024 / 2048 / 2048).
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(528, resolveGlesSunShadowMapSize(1920, 1080, 1, 0.5f, deviceTier = tier))
            assertEquals(1024, resolveGlesSunShadowMapSize(1920, 1080, 1, 1.0f, deviceTier = tier))
            assertEquals(1024, resolveGlesSunShadowMapSize(1920, 1080, 1, 1.5f, deviceTier = tier))

            assertEquals(976, resolveGlesSunShadowMapSize(1920, 1080, 2, 0.5f, deviceTier = tier))
            assertEquals(1936, resolveGlesSunShadowMapSize(1920, 1080, 2, 1.0f, deviceTier = tier))
            assertEquals(2048, resolveGlesSunShadowMapSize(1920, 1080, 2, 1.5f, deviceTier = tier))

            assertEquals(976, resolveGlesSunShadowMapSize(1920, 1080, 3, 0.5f, deviceTier = tier))
            assertEquals(1936, resolveGlesSunShadowMapSize(1920, 1080, 3, 1.0f, deviceTier = tier))
            assertEquals(2048, resolveGlesSunShadowMapSize(1920, 1080, 3, 1.5f, deviceTier = tier))
        }

        // GPU overload, battery saver, thermal throttling, and cascade reduction cap shadow map resolution to 1024px.
        assertEquals(
            1024,
            resolveGlesSunShadowMapSize(1920, 1080, 3, 1.5f, gpuOverloaded = true, deviceTier = DeviceTier.HIGH_END),
        )
        assertEquals(
            1024,
            resolveGlesSunShadowMapSize(1920, 1080, 3, 1.5f, batterySaverEnabled = true, deviceTier = DeviceTier.HIGH_END),
        )
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (detail in listOf(2, 3)) {
                assertEquals(
                    1024,
                    resolveGlesSunShadowMapSize(
                        1920,
                        1080,
                        detail,
                        1.5f,
                        deviceTier = tier,
                        thermalThrottling = true,
                    ),
                )
                assertEquals(
                    1024,
                    resolveGlesSunShadowMapSize(
                        1920,
                        1080,
                        detail,
                        1.5f,
                        deviceTier = tier,
                        sunCascadeReduction = 1,
                    ),
                )
            }
        }

        // Zero or negative viewports do not throw and remain within valid shadow target bounds.
        assertEquals(528, resolveGlesSunShadowMapSize(0, 0, 3, 1.0f, deviceTier = DeviceTier.CONSTRAINED))
        assertEquals(528, resolveGlesSunShadowMapSize(-1920, -1080, 3, 1.0f, deviceTier = DeviceTier.STANDARD))
        assertEquals(256, resolveGlesSunShadowMapSize(0, 0, 1, 0.25f, deviceTier = DeviceTier.CONSTRAINED))
    }

    @Test
    fun `shouldRenderGlesSunShadowMap respects DeviceTier CONSTRAINED low-detail load shedding`() {
        // STANDARD and HIGH_END render shadows at detail 1 even under BALANCED (sunCascadeReduction = 1).
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                shouldRenderGlesSunShadowMap(
                    isEs3 = true,
                    shadowDetail = 1,
                    batterySaverEnabled = false,
                    sunCascadeReduction = 1,
                    gpuOverloaded = false,
                    deviceTier = tier,
                ),
            )
        }

        // CONSTRAINED allows detail 1 under FULL, sheds detail 1 under BALANCED, and preserves detail >= 2 under BALANCED.
        assertTrue(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 1,
                batterySaverEnabled = false,
                sunCascadeReduction = 0,
                gpuOverloaded = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 1,
                batterySaverEnabled = false,
                sunCascadeReduction = 1,
                gpuOverloaded = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertTrue(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = 1,
                gpuOverloaded = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        // CONSERVE (sunCascadeReduction = 2) sheds on CONSTRAINED regardless of shadowDetail.
        assertFalse(
            shouldRenderGlesSunShadowMap(
                isEs3 = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                sunCascadeReduction = 2,
                gpuOverloaded = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )

        // Thermal throttling sheds CONSTRAINED across all shadow details (1..3) while keeping STANDARD/HIGH_END active.
        for (detail in 1..3) {
            assertFalse(
                shouldRenderGlesSunShadowMap(
                    isEs3 = true,
                    shadowDetail = detail,
                    batterySaverEnabled = false,
                    sunCascadeReduction = 0,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                    deviceTier = DeviceTier.CONSTRAINED,
                ),
            )
            assertFalse(
                shouldRenderGlesSunShadowMap(
                    isEs3 = true,
                    shadowDetail = detail,
                    batterySaverEnabled = false,
                    sunCascadeReduction = 1,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                    deviceTier = DeviceTier.CONSTRAINED,
                ),
            )
            for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
                assertTrue(
                    shouldRenderGlesSunShadowMap(
                        isEs3 = true,
                        shadowDetail = detail,
                        batterySaverEnabled = false,
                        sunCascadeReduction = 1,
                        gpuOverloaded = false,
                        thermalThrottling = true,
                        deviceTier = tier,
                    ),
                )
            }
        }
    }

    @Test
    fun `shouldRedrawGlesSunShadowMap throttles motion by DeviceTier and BudgetTier while preserving stationary reuse`() {
        assertEquals(GLES_SUN_SHADOW_FULL_CADENCE_FRAMES, resolveGlesSunShadowMotionCadence(DeviceTier.STANDARD, 0))
        assertEquals(GLES_SUN_SHADOW_FULL_CADENCE_FRAMES, resolveGlesSunShadowMotionCadence(DeviceTier.HIGH_END, 0))
        assertEquals(GLES_SUN_SHADOW_BALANCED_CADENCE_FRAMES, resolveGlesSunShadowMotionCadence(DeviceTier.STANDARD, 1))
        assertEquals(GLES_SUN_SHADOW_CONSTRAINED_CADENCE_FRAMES, resolveGlesSunShadowMotionCadence(DeviceTier.CONSTRAINED, 0))
        assertEquals(GLES_SUN_SHADOW_CONSTRAINED_BALANCED_CADENCE_FRAMES, resolveGlesSunShadowMotionCadence(DeviceTier.CONSTRAINED, 1))

        // Stationary scene skips until stale-frame ceiling.
        assertFalse(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = GLES_SUN_SHADOW_MAX_STALE_FRAMES - 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = GLES_SUN_SHADOW_MAX_STALE_FRAMES,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )

        // STANDARD / HIGH_END under FULL budget redraw every frame during dynamic motion.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                shouldRedrawGlesSunShadowMap(
                    hasValidCachedShadow = true,
                    targetReallocated = false,
                    framesSinceLastRedraw = 1,
                    structuralVersionChanged = false,
                    terrainVisibilityChanged = false,
                    shadowSizeChanged = false,
                    lightDirChanged = false,
                    snappedOriginChanged = false,
                    hasDynamicSceneMotion = true,
                    deviceTier = tier,
                    sunCascadeReduction = 0,
                ),
            )
        }

        // BALANCED on STANDARD throttles dynamic motion to every 2nd frame.
        assertFalse(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.STANDARD,
                sunCascadeReduction = 1,
            ),
        )
        assertTrue(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 2,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.STANDARD,
                sunCascadeReduction = 1,
            ),
        )

        // CONSTRAINED under BALANCED throttles dynamic motion to every 3rd frame.
        assertFalse(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 2,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.CONSTRAINED,
                sunCascadeReduction = 1,
            ),
        )
        assertTrue(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 3,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.CONSTRAINED,
                sunCascadeReduction = 1,
            ),
        )

        // Target reallocation or invalid cache forces immediate redraw even on CONSTRAINED.
        assertTrue(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = true,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = false,
                deviceTier = DeviceTier.CONSTRAINED,
                sunCascadeReduction = 1,
            ),
        )
    }

    @Test
    fun `GLES GPU swap stalls trigger deadline misses, overload step-down, and CONSERVE across 24, 30, 45, and 60 FPS caps`() {
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val capsAndStallDeltas = listOf(
            // 24 FPS on 60 Hz: 35 ms swap stall pushes real interval to 4 V-Syncs (66.67 ms > 52 ms pulldown threshold).
            FrameRateCap.FPS_24 to 66_666_667L,
            // 30 FPS on 60 Hz: 5 ms CPU + 35 ms swap wait = 40 ms > 35.33 ms threshold even at nominal 33.33 ms cadence.
            FrameRateCap.FPS_30 to 33_333_333L,
            // 45 FPS on 60 Hz: 5 ms CPU + 35 ms swap wait = 40 ms > 24.22 ms threshold.
            FrameRateCap.FPS_45 to 33_333_333L,
            // 60 FPS on 60 Hz: 5 ms CPU + 35 ms swap wait = 40 ms > 18.67 ms threshold.
            FrameRateCap.FPS_60 to 16_666_667L,
        )

        for ((cap, stallDeltaNs) in capsAndStallDeltas) {
            val coordinator = createCoordinator()
            val sync = coordinator.syncDisplayTelemetry(
                telemetry = telemetry60,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = cap,
                batterySaverEnabled = false,
                forceSync = true,
            )
            assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

            var nowNs = 1_000_000_000L
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 1_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = 1,
            )

            var sawBalanced = false
            var sawConserve = false
            repeat(18) {
                nowNs += stallDeltaNs
                val result = coordinator.recordRenderedFrame(
                    frameTimeNanos = nowNs,
                    workNanos = 5_000_000L,
                    gpuWaitNanos = 35_000_000L,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                    targetFps = sync.decision.targetFps,
                    displayRefreshHz = sync.decision.displayRefreshHz,
                    swapInterval = 1,
                )
                assertTrue("Expected deadlineMissed under ${cap.shortLabel} GPU stall", result.deadlineMissed)
                if (result.budget.tier == BudgetTier.BALANCED) sawBalanced = true
                if (result.budget.tier == BudgetTier.CONSERVE) sawConserve = true
            }

            assertTrue("Expected isGpuOverloaded under ${cap.shortLabel} GPU stall", coordinator.isGpuOverloaded)
            assertTrue("Expected governor to step through BALANCED under ${cap.shortLabel}", sawBalanced)
            assertTrue("Expected governor to reach CONSERVE under ${cap.shortLabel}", sawConserve)
            assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
            assertFalse(coordinator.currentBudget.allowOptionalPostFx)

            val scaleProfile = WorldRenderOptimization.RenderResolutionProfile(
                enabled = true,
                maxScale = coordinator.currentBudget.dynamicResMaxScale,
                minScale = coordinator.currentBudget.dynamicResMinScale,
                highQualityUpscaling = false,
            )
            val targetScale = GlesRenderScaleController.resolveTargetScale(
                profile = scaleProfile,
                isEs3 = true,
                fboBroken = false,
                emaFrameTimeMs = coordinator.currentBudget.emaFrameTimeMs,
                targetFrameTimeMs = coordinator.currentBudget.targetFrameTimeMs,
            )
            assertTrue(
                "Expected dynamic render scale to drop below 1.0 under ${cap.shortLabel} stall (was $targetScale)",
                targetScale < 1.0f,
            )
        }
    }

    @Test
    fun `healthy 24 FPS and 45 FPS non-divisor pulldown beats on 60 Hz report zero deadline misses and stay in FULL`() {
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val cases = listOf(
            FrameRateCap.FPS_24 to longArrayOf(33_333_333L, 50_000_000L),
            FrameRateCap.FPS_45 to longArrayOf(16_666_667L, 33_333_333L, 16_666_667L, 33_333_333L),
        )

        for ((cap, pattern) in cases) {
            val coordinator = createCoordinator()
            val sync = coordinator.syncDisplayTelemetry(
                telemetry = telemetry60,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = cap,
                batterySaverEnabled = false,
                forceSync = true,
            )
            var nowNs = 1_000_000_000L
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 2_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = 1,
            )

            repeat(40) { idx ->
                nowNs += pattern[idx % pattern.size]
                val result = coordinator.recordRenderedFrame(
                    frameTimeNanos = nowNs,
                    workNanos = 5_000_000L,
                    gpuWaitNanos = 2_000_000L,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                    targetFps = sync.decision.targetFps,
                    displayRefreshHz = sync.decision.displayRefreshHz,
                    swapInterval = 1,
                )
                assertFalse(
                    "Healthy ${cap.shortLabel} pulldown beat must not flag deadlineMissed",
                    result.deadlineMissed,
                )
                assertEquals(7_000_000L, result.effectiveFrameDurationNanos)
            }
            assertFalse("Healthy ${cap.shortLabel} pulldown must not overload V-Sync", coordinator.isGpuOverloaded)
            assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
            assertTrue(coordinator.currentBudget.allowOptionalPostFx)
        }
    }

    @Test
    fun `capped GLES session recovers from GPU overload CONSERVE back to FULL when healthy frames resume`() {
        val coordinator = createCoordinator()
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val sync = coordinator.syncDisplayTelemetry(
            telemetry = telemetry60,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var nowNs = 1_000_000_000L
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            gpuWaitNanos = 1_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = sync.decision.targetFps,
            displayRefreshHz = sync.decision.displayRefreshHz,
            swapInterval = 1,
        )

        // Drive into GPU overload and CONSERVE via swap stalls.
        repeat(15) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 35_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = 1,
            )
            assertTrue(result.deadlineMissed)
        }
        assertTrue(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
        assertFalse(coordinator.currentBudget.allowOptionalPostFx)

        // Resume healthy capped 30 FPS frames with low CPU work and low swap wait.
        repeat(35) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 2_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = 1,
            )
            assertFalse(result.deadlineMissed)
            assertEquals(7_000_000L, result.effectiveFrameDurationNanos)
        }
        assertFalse("Expected isGpuOverloaded to clear after healthy capped frames", coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
        assertTrue(coordinator.currentBudget.allowOptionalPostFx)
    }

    @Test
    fun `fallback eglSwapInterval greater than 1 excludes intentional V-Sync wait from overload while still catching real stalls`() {
        val coordinator = createCoordinator()
        val telemetry60 = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val sync = coordinator.syncDisplayTelemetry(
            telemetry = telemetry60,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val fallbackInterval = GlesPresentationPacingPolicy.resolveFallbackSwapInterval(
            decision = sync.decision,
            supportsPresentationTime = false,
        )
        assertEquals(2, fallbackInterval)

        var nowNs = 1_000_000_000L
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            gpuWaitNanos = 28_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = sync.decision.targetFps,
            displayRefreshHz = sync.decision.displayRefreshHz,
            swapInterval = fallbackInterval,
        )

        // 1. Healthy fallback-paced 30 FPS frames where eglSwapBuffers blocks ~28 ms waiting for 2nd V-Sync
        //    must NOT be mistaken for GPU overload.
        repeat(20) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 28_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = fallbackInterval,
            )
            assertFalse("Intentional fallback swapInterval V-Sync wait must not flag deadlineMissed", result.deadlineMissed)
            assertEquals(5_000_000L, result.effectiveFrameDurationNanos)
        }
        assertFalse(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        // 2. Real missed-VSync stalls (50 ms = 3 V-Syncs on 60 Hz) still trigger overload and CONSERVE.
        repeat(15) {
            nowNs += 50_000_000L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 45_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = fallbackInterval,
            )
            assertTrue("Real missed V-Sync under fallback swapInterval must flag deadlineMissed", result.deadlineMissed)
            assertEquals(50_000_000L, result.effectiveFrameDurationNanos)
        }
        assertTrue(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)

        // 3. Resuming healthy fallback-paced frames recovers back to FULL despite 28 ms V-Sync wait.
        repeat(35) {
            nowNs += 33_333_333L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                gpuWaitNanos = 28_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = sync.decision.targetFps,
                displayRefreshHz = sync.decision.displayRefreshHz,
                swapInterval = fallbackInterval,
            )
            assertFalse(result.deadlineMissed)
            assertEquals(5_000_000L, result.effectiveFrameDurationNanos)
        }
        assertFalse("Fallback swapInterval healthy frames must clear isGpuOverloaded", coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
    }

    @Test
    fun `CONSTRAINED coordinator caps Auto pacing to 30 FPS across 60Hz 90Hz and 120Hz and honors runtime tier reclassification`() {
        // Initial V-Sync decision reflects constructor deviceTier immediately.
        val constrainedCoordinator = createCoordinator(deviceTier = DeviceTier.CONSTRAINED)
        assertEquals(30f, constrainedCoordinator.currentVSyncDecision.targetFps, 0.01f)
        assertEquals(2, constrainedCoordinator.currentVSyncDecision.vsyncInterval)

        val standardCoordinator = createCoordinator(deviceTier = DeviceTier.STANDARD)
        assertEquals(60f, standardCoordinator.currentVSyncDecision.targetFps, 0.01f)
        assertEquals(1, standardCoordinator.currentVSyncDecision.vsyncInterval)

        val chargingPower = DevicePowerState(isCharging = true, batteryPercent = 90)
        for ((hz, expectedDivisor) in listOf(60f to 2, 90f to 3, 120f to 4)) {
            val autoSync = constrainedCoordinator.syncDisplayTelemetry(
                telemetry = DisplayPowerTelemetry(refreshRateHz = hz, powerState = chargingPower),
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = FrameRateCap.AUTO,
                batterySaverEnabled = false,
                forceSync = true,
            )
            assertEquals("Expected 30 FPS Auto cap on CONSTRAINED @ ${hz}Hz", 30f, autoSync.decision.targetFps, 0.01f)
            assertEquals(expectedDivisor, autoSync.decision.vsyncInterval)
            assertEquals(30f, autoSync.decision.surfaceFrameRateHint, 0.01f)
        }

        // Explicit user overrides (e.g. 60 FPS, 24 FPS) are preserved on CONSTRAINED.
        val telemetry120 = DisplayPowerTelemetry(refreshRateHz = 120f, powerState = chargingPower)
        val explicit60 = constrainedCoordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_60,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(60f, explicit60.decision.targetFps, 0.01f)
        assertEquals(2, explicit60.decision.vsyncInterval)

        val explicit24 = constrainedCoordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(24f, explicit24.decision.targetFps, 0.01f)
        assertEquals(5, explicit24.decision.vsyncInterval)

        // Runtime tier reclassification on STANDARD -> CONSTRAINED -> STANDARD updates Auto pacing cleanly.
        val initialStandard120 = standardCoordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(120f, initialStandard120.decision.targetFps, 0.01f)
        assertEquals(1, initialStandard120.decision.vsyncInterval)

        val downgraded = standardCoordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(downgraded.tierChanged)
        val afterDowngrade = standardCoordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertTrue(afterDowngrade.vsyncDirty)
        assertEquals(30f, afterDowngrade.decision.targetFps, 0.01f)
        assertEquals(4, afterDowngrade.decision.vsyncInterval)

        val upgraded = standardCoordinator.updateDeviceTier(DeviceTier.STANDARD)
        assertTrue(upgraded.tierChanged)
        val afterUpgrade = standardCoordinator.syncDisplayTelemetry(
            telemetry = telemetry120,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertTrue(afterUpgrade.vsyncDirty)
        assertEquals(120f, afterUpgrade.decision.targetFps, 0.01f)
        assertEquals(1, afterUpgrade.decision.vsyncInterval)
    }

    @Test
    fun `preferPowerEfficiency activates for Battery Saver, Game Mode Battery, Picture-in-Picture, and thermal pressure and resets on recovery`() {
        val coordinator = createCoordinator()
        val normal = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = false, batteryPercent = 80),
        )

        val baseline = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertFalse(baseline.preferPowerEfficiency)
        assertFalse(coordinator.preferPowerEfficiency)

        // 1. In-app Battery Saver toggle.
        val appSaver = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = true,
        )
        assertTrue(appSaver.preferPowerEfficiency)
        assertTrue(appSaver.preferPowerEfficiencyChanged)
        assertTrue(coordinator.preferPowerEfficiency)

        val appSaverOff = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(appSaverOff.preferPowerEfficiency)
        assertTrue(appSaverOff.preferPowerEfficiencyChanged)

        // 2. OS Battery Saver.
        val osSaver = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(osPowerSaveMode = true)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertTrue(osSaver.preferPowerEfficiency)
        assertTrue(osSaver.preferPowerEfficiencyChanged)

        val osSaverOff = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(osSaverOff.preferPowerEfficiency)
        assertTrue(osSaverOff.preferPowerEfficiencyChanged)

        // 3. Android Game Mode BATTERY.
        val gameBattery = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(gameMode = AndroidGameMode.BATTERY)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertTrue(gameBattery.preferPowerEfficiency)
        assertTrue(gameBattery.preferPowerEfficiencyChanged)

        val gameStandard = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(gameMode = AndroidGameMode.STANDARD)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(gameStandard.preferPowerEfficiency)
        assertTrue(gameStandard.preferPowerEfficiencyChanged)

        // 4. Picture-in-Picture mode.
        val pipOn = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(inPictureInPicture = true)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertTrue(pipOn.preferPowerEfficiency)
        assertTrue(pipOn.preferPowerEfficiencyChanged)

        val pipOff = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(pipOff.preferPowerEfficiency)
        assertTrue(pipOff.preferPowerEfficiencyChanged)

        // 5. Thermal pressure: ELEVATED (PRE_THROTTLE) and THROTTLING (THROTTLED), then recovery to NONE.
        val elevated = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(thermalHeadroom = 0.80f)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertEquals(ThermalPressure.ELEVATED, normal.powerState.copy(thermalHeadroom = 0.80f).thermalPressure)
        assertTrue(elevated.preferPowerEfficiency)
        assertTrue(elevated.preferPowerEfficiencyChanged)

        val throttled = coordinator.syncDisplayTelemetry(
            telemetry = normal.copy(powerState = normal.powerState.copy(thermalThrottling = true)),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertTrue(throttled.preferPowerEfficiency)
        assertFalse("Already active preferPowerEfficiency should not report changed", throttled.preferPowerEfficiencyChanged)

        val recovered = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(recovered.preferPowerEfficiency)
        assertTrue(recovered.preferPowerEfficiencyChanged)
        assertFalse(coordinator.preferPowerEfficiency)

        // Steady-state no-op preserves current preferPowerEfficiency with preferPowerEfficiencyChanged == false.
        val steady = coordinator.syncDisplayTelemetry(
            telemetry = normal,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
        )
        assertFalse(steady.preferPowerEfficiency)
        assertFalse(steady.preferPowerEfficiencyChanged)
    }

    @Test
    fun `rendered frames above 250 ms clamp into EMA, count as overloaded, never increment healthyFrames, and step down to CONSERVE`() {
        val gov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 3,
            stepUpThresholdFrames = 3,
            deviceTier = DeviceTier.STANDARD,
        )
        // Drive EMA low first so a single >250 ms frame at 24 FPS would still leave EMA below pressureThresholdMs
        // if severe stalls were not explicitly classified as overloaded.
        repeat(15) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 4_000_000L,
                targetFps = 24f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)

        // Repeated 300 ms frames must clamp into EMA, never count as healthy, and step FULL -> BALANCED -> CONSERVE.
        var previousEma = gov.currentSnapshot.emaFrameTimeMs
        repeat(3) {
            val snap = gov.recordFrameTimeNanos(
                frameDurationNanos = 300_000_000L,
                targetFps = 24f,
                batterySaverEnabled = false,
            )
            assertTrue("EMA must increase on clamped >250 ms stall", snap.emaFrameTimeMs > previousEma)
            assertTrue("EMA must remain bounded at 250 ms", snap.emaFrameTimeMs <= AdaptiveFrameGovernor.MAX_FRAME_SAMPLE_MS)
            previousEma = snap.emaFrameTimeMs
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)

        // Sustained >250 ms stalls transition BALANCED -> CONSERVE.
        repeat(3) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 350_000_000L,
                targetFps = 24f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(BudgetTier.CONSERVE, gov.currentSnapshot.tier)

        // Intermittent >250 ms stall while in low-EMA BALANCED must reset healthyFrames and prevent premature step-up.
        val intermittentGov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 3,
            stepUpThresholdFrames = 3,
            deviceTier = DeviceTier.STANDARD,
        )
        val _ = intermittentGov.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 24f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, intermittentGov.currentSnapshot.tier)

        // Two healthy frames at 24 FPS (ema < relaxThresholdMs = 32.5 ms) leave healthyFrames one short of step-up.
        repeat(2) {
            val _ = intermittentGov.recordFrameTimeNanos(
                frameDurationNanos = 4_000_000L,
                targetFps = 24f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(BudgetTier.BALANCED, intermittentGov.currentSnapshot.tier)

        // A single 320 ms stall must be classified as overloaded (never healthy) and reset healthyFrames to 0.
        val stallSnap = intermittentGov.recordFrameTimeNanos(
            frameDurationNanos = 320_000_000L,
            targetFps = 24f,
            batterySaverEnabled = false,
        )
        assertEquals(BudgetTier.BALANCED, stallSnap.tier)

        // Two more fast frames after the stall cannot reach stepUpThresholdFrames = 3 because healthyFrames was reset.
        repeat(2) {
            val _ = intermittentGov.recordFrameTimeNanos(
                frameDurationNanos = 4_000_000L,
                targetFps = 24f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(
            "Intermittent >250 ms stall must reset healthyFrames and prevent premature step-up",
            BudgetTier.BALANCED,
            intermittentGov.currentSnapshot.tier,
        )
    }

    @Test
    fun `Filament CPU deadline misses trigger V-Sync and budget step-down even when explicitGpuFallenBehind is false`() {
        val coordinator = createCoordinator(
            stepDownBehindFrames = 3,
            stepUpHealthyFrames = 5,
            stepDownThresholdFrames = 3,
            stepUpThresholdFrames = 5,
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
        assertFalse(coordinator.isGpuOverloaded)

        // Baseline frame establishes presentation timestamp.
        var nowNs = 1_000_000_000L
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
        )

        // Sustained Filament CPU-bound frames (25 ms work > 16.67 ms + 2 ms tolerance) with explicitGpuFallenBehind = false.
        var sawVsyncStepDown = false
        var sawBalanced = false
        repeat(8) {
            nowNs += 25_000_000L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 25_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
            )
            assertTrue("CPU work above 60 Hz deadline must flag deadlineMissed", result.deadlineMissed)
            if (result.vsyncDirty && coordinator.isGpuOverloaded) {
                sawVsyncStepDown = true
            }
            if (result.budget.tier == BudgetTier.BALANCED) {
                sawBalanced = true
            }
        }
        assertTrue("CPU deadline misses must step down AdaptiveVSyncController even when explicitGpuFallenBehind is false", sawVsyncStepDown)
        assertTrue("Expected isGpuOverloaded to be true after sustained Filament CPU misses", coordinator.isGpuOverloaded)
        assertTrue("Expected governor to step through BALANCED", sawBalanced)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
    }

    @Test
    fun `multi-second stalls keep EMA bounded at 250 ms and recover cleanly to FULL after healthy frames`() {
        val coordinator = createCoordinator(
            stepDownBehindFrames = 3,
            stepUpHealthyFrames = 5,
            stepDownThresholdFrames = 3,
            stepUpThresholdFrames = 5,
        )
        val fixed60Hz = DisplayPowerTelemetry(refreshRateHz = 60f)
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var nowNs = 1_000_000_000L
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
        )

        // Repeated 5-second stalls drive governor to CONSERVE while keeping emaFrameTimeMs <= 250 ms.
        repeat(40) {
            nowNs += 5_000_000_000L
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
            )
            assertTrue(
                "EMA must stay clamped at or below 250 ms during multi-second stalls (was ${result.budget.emaFrameTimeMs})",
                result.budget.emaFrameTimeMs <= AdaptiveFrameGovernor.MAX_FRAME_SAMPLE_MS,
            )
        }
        assertTrue(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)

        // Healthy 60 Hz frames decay the bounded 250 ms EMA and recover both V-Sync and BudgetTier.FULL.
        repeat(45) {
            nowNs += 16_666_667L
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 5_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
            )
        }
        assertFalse("V-Sync load step-down should recover after sustained healthy frames", coordinator.isGpuOverloaded)
        assertEquals("Governor should recover to FULL without unbounded EMA decay delay", BudgetTier.FULL, coordinator.currentBudget.tier)
    }

    @Test
    fun `lifecycle reset and cubemap capture prevent multi-second pause gaps from triggering false stall overloads`() {
        val coordinator = createCoordinator(
            stepDownBehindFrames = 1,
            stepUpHealthyFrames = 5,
            stepDownThresholdFrames = 1,
            stepUpThresholdFrames = 5,
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        // 1. Lifecycle reset before a 2-second pause suppresses false stall on the first resumed frame.
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        val _ = coordinator.resetOnLifecycleTransition(
            resetRenderedTimestamp = true,
            resetLoadState = true,
        )
        assertEquals(0L, coordinator.lastPresentedFrameNanos)

        val resumedAfterPause = coordinator.recordRenderedFrame(
            frameTimeNanos = 3_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        assertEquals(0L, resumedAfterPause.presentedIntervalNanos)
        assertFalse(resumedAfterPause.deadlineMissed)
        assertFalse(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        // 2. Cubemap capture clears lastPresentedFrameNanos so the next normal frame after a 1-second gap is not a stall.
        val cubemapFrame = coordinator.recordRenderedFrame(
            frameTimeNanos = 4_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            capturingCubemap = true,
        )
        assertEquals(0L, cubemapFrame.presentedIntervalNanos)
        assertEquals(0L, coordinator.lastPresentedFrameNanos)
        assertFalse(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)

        val resumedAfterCubemap = coordinator.recordRenderedFrame(
            frameTimeNanos = 5_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        assertEquals(0L, resumedAfterCubemap.presentedIntervalNanos)
        assertFalse(resumedAfterCubemap.deadlineMissed)
        assertFalse(coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
    }

    @Test
    fun `Filament gpuWaitNanos produces non-zero ADPF GPU duration under backpressure`() {
        val coordinator = createCoordinator()
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val baseline = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            gpuWaitNanos = 2_000_000L,
        )
        assertEquals(2_000_000L, baseline.adpfGpuDurationNanos)
        assertEquals(8_000_000L, baseline.adpfTotalDurationNanos)

        // Explicit Filament GPU backpressure with non-zero frameSwapPhaseNs -> non-zero adpfGpuDurationNanos.
        val swapWaitNanos = 8_500_000L
        val underBackpressure = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_016_666_667L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 60f,
            gpuWaitNanos = swapWaitNanos,
        )
        assertTrue(underBackpressure.adpfGpuDurationNanos >= swapWaitNanos)
        assertEquals(underBackpressure.adpfTotalDurationNanos - 6_000_000L, underBackpressure.adpfGpuDurationNanos)
        assertTrue(underBackpressure.adpfTotalDurationNanos >= 6_000_000L + swapWaitNanos)

        // Deadline overrun driven by swap wait alone also reports non-zero adpfGpuDurationNanos.
        val heavySwapWaitNanos = 15_000_000L
        val deadlineFromSwap = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_033_333_334L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            gpuWaitNanos = heavySwapWaitNanos,
        )
        assertTrue(deadlineFromSwap.deadlineMissed)
        assertEquals(heavySwapWaitNanos, deadlineFromSwap.adpfGpuDurationNanos)
    }

    @Test
    fun `buildThermalGovernorTelemetry reflects governor tier, thermal headroom, Battery Saver, Game Mode, and ADPF efficiency`() {
        val coordinator = createCoordinator()
        val nominalPower = DevicePowerState(
            isCharging = true,
            batteryPercent = 90,
            thermalHeadroom = 0.25f,
            gameMode = AndroidGameMode.STANDARD,
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f, powerState = nominalPower),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val nominalTelemetry = coordinator.buildThermalGovernorTelemetry(nominalPower)
        assertEquals("FULL", nominalTelemetry.budgetTier)
        assertEquals("NONE", nominalTelemetry.thermalPressure)
        assertEquals(0.25f, nominalTelemetry.thermalHeadroom!!, 0.001f)
        assertEquals("NORMAL", nominalTelemetry.thermalHeadroomTier)
        assertFalse(nominalTelemetry.effectiveBatterySaver)
        assertEquals("STANDARD", nominalTelemetry.androidGameMode)
        assertFalse(nominalTelemetry.preferPowerEfficiency)
        assertFalse(nominalTelemetry.gpuOverloaded)

        val throttledPower = DevicePowerState(
            isCharging = false,
            batteryPercent = 45,
            osPowerSaveMode = true,
            thermalThrottling = true,
            isSevereThermal = true,
            thermalHeadroom = 0.96f,
            gameMode = AndroidGameMode.BATTERY,
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f, powerState = throttledPower),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val throttledTelemetry = coordinator.buildThermalGovernorTelemetry(throttledPower)
        assertEquals("CONSERVE", throttledTelemetry.budgetTier)
        assertEquals("THROTTLING", throttledTelemetry.thermalPressure)
        assertEquals(0.96f, throttledTelemetry.thermalHeadroom!!, 0.001f)
        assertEquals("THROTTLED", throttledTelemetry.thermalHeadroomTier)
        assertTrue(throttledTelemetry.effectiveBatterySaver)
        assertEquals("BATTERY", throttledTelemetry.androidGameMode)
        assertTrue(throttledTelemetry.preferPowerEfficiency)
    }

    @Test
    fun `resolveWorldVideoRecordingPolicy and resolveWorldReplayBufferPolicy enforce battery saver under Game Mode Battery`() {
        val fullBudget = createCoordinator().currentBudget
        val plentyStorage = app.linkpoint.core.scene.VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES * 4L

        val batteryPower = DevicePowerState(gameMode = AndroidGameMode.BATTERY)
        val batteryVideo = resolveWorldVideoRecordingPolicy(
            deviceTier = DeviceTier.HIGH_END,
            graphicsPresetLevel = GraphicsPreset.HIGH.level,
            budget = fullBudget,
            powerState = batteryPower,
            batterySaverEnabled = false,
            availableStorageBytes = plentyStorage,
        )
        assertFalse("Video recording must be blocked under Game Mode Battery", batteryVideo.allowed)
        assertEquals(app.linkpoint.core.scene.VideoPolicyBlockReason.BATTERY_SAVER, batteryVideo.blockReason)

        val batteryReplay = resolveWorldReplayBufferPolicy(
            deviceTier = DeviceTier.HIGH_END,
            graphicsPresetLevel = GraphicsPreset.HIGH.level,
            budget = fullBudget,
            powerState = batteryPower,
            batterySaverEnabled = false,
            availableStorageBytes = plentyStorage,
        )
        assertFalse("Replay buffer must be blocked under Game Mode Battery", batteryReplay.allowed)
        assertEquals(app.linkpoint.core.scene.VideoPolicyBlockReason.BATTERY_SAVER, batteryReplay.blockReason)

        for (mode in listOf(AndroidGameMode.STANDARD, AndroidGameMode.PERFORMANCE)) {
            val normalPower = DevicePowerState(gameMode = mode)
            val normalVideo = resolveWorldVideoRecordingPolicy(
                deviceTier = DeviceTier.HIGH_END,
                graphicsPresetLevel = GraphicsPreset.HIGH.level,
                budget = fullBudget,
                powerState = normalPower,
                batterySaverEnabled = false,
                availableStorageBytes = plentyStorage,
            )
            assertTrue("Video recording must remain allowed under Game Mode $mode", normalVideo.allowed)

            val normalReplay = resolveWorldReplayBufferPolicy(
                deviceTier = DeviceTier.HIGH_END,
                graphicsPresetLevel = GraphicsPreset.HIGH.level,
                budget = fullBudget,
                powerState = normalPower,
                batterySaverEnabled = false,
                availableStorageBytes = plentyStorage,
            )
            assertTrue("Replay buffer must remain allowed under Game Mode $mode", normalReplay.allowed)
        }
    }

    @Test
    fun `unmeasured GPU execution keeps measuredGpuDurationNanos sentinel while preserving ADPF backpressure floor`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val result = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos = 0L,
        )

        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            result.measuredGpuDurationNanos,
        )
        assertTrue(
            "ADPF GPU duration must stay positive under backpressure",
            result.adpfGpuDurationNanos > 0L,
        )

        // Forwarding through PostFrameGovernorReconciliation must NOT fall back to adpfGpuDurationNanos.
        val telemetry = FramePacingTelemetry(windowSize = 16)
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = result,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 500_000L,
            drawCalls = 50,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertNull(snap.gpuDurationMeanMs)
        assertNull(snap.gpuDurationP50Ms)
        assertNull(snap.gpuDurationP95Ms)
        assertNull(snap.gpuDurationSource)
        assertEquals(0, snap.gpuDurationSampleCount)
        assertEquals(0f, snap.gpuFrameMs, 1e-4f)
    }

    @Test
    fun `FilamentGpuCompletionTracker handles inline completions during endFrame rollback on throw and single telemetry consumption`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )

        // Frame 1: record submission BEFORE endFrame(); callback fires inline during endFrame().
        val token1 = tracker.recordSubmissionToken(10_000_000L)
        assertTrue(token1 > 0L)
        assertEquals(1, tracker.activeSubmissionCount)
        assertEquals(3_000_000L, tracker.onFrameCompleted(13_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)

        // Telemetry consumes 3ms exactly once; pacing/ADPF still reads cached 3ms within maxSampleAgeNanos.
        assertEquals(3_000_000L, tracker.latestGpuExecutionNanos(14_000_000L))
        assertEquals(3_000_000L, tracker.consumeFreshTelemetryGpuDurationNanos(14_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeFreshTelemetryGpuDurationNanos(15_000_000L),
        )
        assertEquals(3_000_000L, tracker.latestGpuExecutionNanos(15_000_000L))

        // Frame 2 submitted (in-flight), Frame 3 submitted then endFrame() throws -> rollback removes Frame 3 only.
        val token2 = tracker.recordSubmissionToken(20_000_000L)
        val token3 = tracker.recordSubmissionToken(30_000_000L)
        assertTrue(token2 > 0L && token3 > token2)
        assertEquals(2, tracker.activeSubmissionCount)
        assertTrue(tracker.rollbackSubmission(token3))
        assertEquals(1, tracker.activeSubmissionCount)

        // Frame 2's callback pairs with Frame 2 (20ms -> 27ms = 7ms) with no FIFO shift.
        assertEquals(7_000_000L, tracker.onFrameCompleted(27_000_000L))
        assertEquals(0, tracker.activeSubmissionCount)
        assertEquals(7_000_000L, tracker.consumeFreshTelemetryGpuDurationNanos(28_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeFreshTelemetryGpuDurationNanos(29_000_000L),
        )
    }

    @Test
    fun `FilamentGpuCompletionTracker consumeLatestGpuExecutionNanos returns each completion at most once`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )

        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeLatestGpuExecutionNanos(10_000_000L),
        )

        assertTrue(tracker.recordSubmission(10_000_000L))
        assertEquals(6_500_000L, tracker.onFrameCompleted(16_500_000L))

        // First consume returns the measured duration; subsequent calls return UNMEASURED until another callback arrives.
        assertEquals(6_500_000L, tracker.consumeLatestGpuExecutionNanos(20_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeLatestGpuExecutionNanos(30_000_000L),
        )

        // A new completion becomes consumable once.
        assertTrue(tracker.recordSubmission(40_000_000L))
        assertEquals(4_200_000L, tracker.onFrameCompleted(44_200_000L))
        assertEquals(4_200_000L, tracker.consumeLatestGpuExecutionNanos(50_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeLatestGpuExecutionNanos(55_000_000L),
        )

        // Stale unconsumed completion older than maxSampleAgeNanos is discarded as UNMEASURED.
        assertTrue(tracker.recordSubmission(60_000_000L))
        assertEquals(5_000_000L, tracker.onFrameCompleted(65_000_000L))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.consumeLatestGpuExecutionNanos(200_000_000L),
        )
    }

    @Test
    fun `unmeasured and backpressure-only frames preserve ADPF hints while keeping FramePacingTelemetry GPU stats unmeasured`() {
        val glesCoordinator = createCoordinator()
        val glesTelemetry = FramePacingTelemetry(windowSize = 16)
        val displayTelemetry = DisplayPowerTelemetry(refreshRateHz = 60f)
        val _ = glesCoordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var lastAdpfGpuNanos = -1L
        val adpfController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, _ ->
                object : PerformanceHintSessionAdapter {
                    override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

                    override fun reportActualWorkDuration(
                        totalDurationNanos: Long,
                        cpuDurationNanos: Long,
                        gpuDurationNanos: Long,
                        workPeriodStartTimestampNanos: Long,
                    ) {
                        lastAdpfGpuNanos = gpuDurationNanos
                    }

                    override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

                    override fun close() = Unit
                }
            },
            tidProvider = { 4321 },
        )

        // 1. GLES unmeasured frame with swapWait + deadline miss (backpressure) -> ADPF gets positive GPU hint, telemetry stays unmeasured.
        val glesResult = reportGlesFramePacingAndAdpf(
            framePacing = glesCoordinator,
            frameTelemetry = glesTelemetry,
            performanceHintController = adpfController,
            frameTimeNanos = 1_000_000_000L,
            workStartNanos = 980_000_000L,
            workNanos = 6_000_000L,
            swapWaitNanos = 16_000_000L,
            measuredGpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            batterySaverEnabled = false,
            telemetry = displayTelemetry,
            capturingCubemap = false,
            decision = glesCoordinator.currentVSyncDecision,
            appliedSwapInterval = 1,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            drawCalls = 50,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        assertTrue("ADPF GPU duration must remain positive under backpressure", glesResult.adpfGpuDurationNanos > 0L)
        assertEquals(glesResult.adpfGpuDurationNanos, lastAdpfGpuNanos)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            glesResult.measuredGpuDurationNanos,
        )
        val glesSnap = glesTelemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, glesSnap.sampleCount)
        assertEquals(0, glesSnap.gpuDurationSampleCount)
        assertNull(glesSnap.gpuDurationMeanMs)
        assertNull(glesSnap.gpuDurationP50Ms)
        assertNull(glesSnap.gpuDurationP95Ms)
        assertNull(glesSnap.gpuDurationSource)
        assertEquals(0f, glesSnap.gpuFrameMs, 1e-4f)

        // 2. Filament backpressure-only frame with unmeasured GPU -> ADPF gets positive floor, PostFrameGovernorReconciliation keeps telemetry unmeasured.
        val filamentCoordinator = createCoordinator()
        val filamentTelemetry = FramePacingTelemetry(windowSize = 16)
        val filamentResult = filamentCoordinator.recordRenderedFrame(
            frameTimeNanos = 2_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos = 0L,
        )
        assertTrue("ADPF GPU duration must stay positive on explicit GPU backpressure", filamentResult.adpfGpuDurationNanos > 0L)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            filamentResult.measuredGpuDurationNanos,
        )
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = filamentTelemetry,
            frameResult = filamentResult,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 0L,
            drawCalls = 40,
            triangleCount = 8_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        val filamentSnap = filamentTelemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(1, filamentSnap.sampleCount)
        assertEquals(0, filamentSnap.gpuDurationSampleCount)
        assertNull(filamentSnap.gpuDurationMeanMs)
        assertNull(filamentSnap.gpuDurationP50Ms)
        assertNull(filamentSnap.gpuDurationP95Ms)
        assertNull(filamentSnap.gpuDurationSource)
        assertEquals(0f, filamentSnap.gpuFrameMs, 1e-4f)
        adpfController.close()
    }

    @Test
    fun `software-GL mode ignores blocking swapWaitNanos for overload attribution while hardware GPU still flags overload`() {
        val workNs = 7_000_000L // 7 ms CPU work
        val swapWaitNs = 89_000_000L // 89 ms SwiftShader blocking eglSwapBuffers wait
        val onTarget30FpsIntervalNs = 33_333_333L
        val softwareGlFrameStepNs = maxOf(onTarget30FpsIntervalNs, workNs + swapWaitNs) // 96 ms realistic SwiftShader cadence

        // 1. Direct AdaptiveFrameGovernor.effectiveFrameDurationNanos behavior.
        assertEquals(
            workNs,
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(
                workNanos = workNs,
                presentedIntervalNanos = softwareGlFrameStepNs,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = true,
            ),
        )
        assertEquals(
            workNs + swapWaitNs,
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(
                workNanos = workNs,
                presentedIntervalNanos = onTarget30FpsIntervalNs,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = false,
            ),
        )

        // 2. SharedFramePacingCoordinator on hardware GPU (isSoftwareGlRenderer = false) flags overload and pins CONSERVE.
        val hwCoordinator = createCoordinator()
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = hwCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var hwNowNs = 1_000_000_000L
        repeat(12) {
            hwNowNs += onTarget30FpsIntervalNs
            val result = hwCoordinator.recordRenderedFrame(
                frameTimeNanos = hwNowNs,
                workNanos = workNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = false,
            )
            assertTrue("Hardware GPU blocking swap wait must trigger deadlineMissed", result.deadlineMissed)
            assertEquals(workNs + swapWaitNs, result.effectiveFrameDurationNanos)
        }
        assertTrue("Hardware GPU must flag gpuOverloaded under blocking swap waits", hwCoordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, hwCoordinator.currentBudget.tier)

        // 3. SharedFramePacingCoordinator on software-GL (isSoftwareGlRenderer = true) recovers from CONSERVE to FULL
        //    under realistic 96 ms SwiftShader frame intervals (7 ms work + 89 ms blocking swap).
        val swCoordinator = createCoordinator()
        val _ = swCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var swNowNs = 1_000_000_000L
        // First force CONSERVE via thermal throttling.
        val throttled = swCoordinator.recordRenderedFrame(
            frameTimeNanos = swNowNs,
            workNanos = workNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            swapWaitNanos = swapWaitNs,
            isSoftwareGlRenderer = true,
        )
        assertEquals(BudgetTier.CONSERVE, throttled.budget.tier)
        assertFalse("Software-GL swap wait must not flag deadlineMissed", throttled.deadlineMissed)

        // Release thermal pressure while software swap waits remain 89 ms and Choreographer ticks every 96 ms;
        // governor must recover to FULL while preserving raw presentedIntervalNanos in FrameCompletionResult.
        repeat(30) {
            swNowNs += softwareGlFrameStepNs
            val result = swCoordinator.recordRenderedFrame(
                frameTimeNanos = swNowNs,
                workNanos = workNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = true,
            )
            assertEquals(softwareGlFrameStepNs, result.presentedIntervalNanos)
            assertFalse("Software-GL swap wait must not set deadlineMissed", result.deadlineMissed)
            assertEquals(workNs, result.effectiveFrameDurationNanos)
        }
        assertFalse("Software-GL swap wait must not set gpuOverloaded", swCoordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, swCoordinator.currentBudget.tier)
    }

    @Test
    fun `software-GL subtracts prior frame causal swap wait across variable consecutive swap waits`() {
        val coordinator = createCoordinator()
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val workNs = 7_000_000L
        val swapWaitsNs = longArrayOf(
            110_000_000L, // Frame 0: 110 ms swap wait delays Frame 1 by 117 ms
            70_000_000L, // Frame 1: 70 ms swap wait (if subtracted from 117 ms instead of prior 110 ms, 47 ms > 37.3 ms would falsely miss!)
            125_000_000L, // Frame 2: 125 ms swap wait delays Frame 3 by 132 ms
            60_000_000L, // Frame 3: 60 ms swap wait
        )
        var nowNs = 1_000_000_000L
        var priorSwapWaitNs = 0L
        for (index in swapWaitsNs.indices) {
            val swapWaitNs = swapWaitsNs[index]
            if (index > 0) {
                nowNs += workNs + priorSwapWaitNs
            }
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = workNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = true,
            )
            if (index > 0) {
                assertEquals(workNs + priorSwapWaitNs, result.presentedIntervalNanos)
            }
            assertFalse("Frame $index with prior causal swap wait must not trigger false deadlineMissed", result.deadlineMissed)
            assertEquals(workNs, result.effectiveFrameDurationNanos)
            priorSwapWaitNs = swapWaitNs
        }
        assertFalse("Variable software-GL swap waits must not set gpuOverloaded", coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
    }

    @Test
    fun `software-GL still detects genuine CPU work stalls and scheduling gaps beyond swap wait`() {
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val swapWaitNs = 89_000_000L

        // 1. Genuine CPU work stall (45 ms workNanos > ~37.3 ms 30 FPS deadline threshold).
        val cpuStallCoordinator = createCoordinator()
        val _ = cpuStallCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val stalledWorkNs = 45_000_000L
        var cpuNowNs = 1_000_000_000L
        repeat(12) { idx ->
            if (idx > 0) {
                cpuNowNs += stalledWorkNs + swapWaitNs
            }
            val result = cpuStallCoordinator.recordRenderedFrame(
                frameTimeNanos = cpuNowNs,
                workNanos = stalledWorkNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = true,
            )
            assertTrue("Genuine 45 ms CPU work stall on software-GL must flag deadlineMissed", result.deadlineMissed)
            assertEquals(stalledWorkNs, result.effectiveFrameDurationNanos)
        }
        assertTrue("Sustained CPU work stall on software-GL must flag gpuOverloaded", cpuStallCoordinator.isGpuOverloaded)
        assertTrue(
            "Sustained CPU work stall on software-GL must step down BudgetTier from FULL",
            cpuStallCoordinator.currentBudget.tier != BudgetTier.FULL,
        )

        // 2. Genuine main-thread scheduling gap (50 ms beyond the prior 89 ms swap wait).
        val gapCoordinator = createCoordinator()
        val _ = gapCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val normalWorkNs = 7_000_000L
        val schedulingGapNs = 50_000_000L
        var gapNowNs = 1_000_000_000L
        // Seed initial frame so lastPresentedFrameNanos and lastPresentedSwapWaitNanos are populated.
        val seed = gapCoordinator.recordRenderedFrame(
            frameTimeNanos = gapNowNs,
            workNanos = normalWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            swapWaitNanos = swapWaitNs,
            isSoftwareGlRenderer = true,
        )
        assertFalse(seed.deadlineMissed)

        repeat(12) {
            gapNowNs += swapWaitNs + schedulingGapNs // 139 ms raw interval -> 50 ms after subtracting 89 ms prior swap wait
            val result = gapCoordinator.recordRenderedFrame(
                frameTimeNanos = gapNowNs,
                workNanos = normalWorkNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = swapWaitNs,
                isSoftwareGlRenderer = true,
            )
            assertEquals(swapWaitNs + schedulingGapNs, result.presentedIntervalNanos)
            assertTrue("50 ms scheduling gap beyond prior swap wait must flag deadlineMissed", result.deadlineMissed)
            assertEquals(schedulingGapNs, result.effectiveFrameDurationNanos)
        }
        assertTrue("Sustained scheduling gap on software-GL must flag gpuOverloaded", gapCoordinator.isGpuOverloaded)
        assertTrue(
            "Sustained scheduling gap on software-GL must step down BudgetTier from FULL",
            gapCoordinator.currentBudget.tier != BudgetTier.FULL,
        )
    }

    @Test
    fun `reportGlesFramePacingAndAdpf forwards real swapWaitNanos to FramePacingTelemetry in software-GL mode`() {
        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(windowSize = 16)
        val displayTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val adpfController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, _ ->
                object : PerformanceHintSessionAdapter {
                    override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

                    override fun reportActualWorkDuration(
                        totalDurationNanos: Long,
                        cpuDurationNanos: Long,
                        gpuDurationNanos: Long,
                        workPeriodStartTimestampNanos: Long,
                    ) = Unit

                    override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

                    override fun close() = Unit
                }
            },
            tidProvider = { 4321 },
        )

        val workNs = 7_000_000L
        val swapWaitNs = 89_000_000L
        val frameStepNs = workNs + swapWaitNs
        val firstResult = reportGlesFramePacingAndAdpf(
            framePacing = coordinator,
            frameTelemetry = telemetry,
            performanceHintController = adpfController,
            frameTimeNanos = 1_000_000_000L,
            workStartNanos = 993_000_000L,
            workNanos = workNs,
            swapWaitNanos = swapWaitNs,
            measuredGpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            batterySaverEnabled = false,
            telemetry = displayTelemetry,
            capturingCubemap = false,
            decision = coordinator.currentVSyncDecision,
            appliedSwapInterval = 1,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            drawCalls = 50,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            isSoftwareGlRenderer = true,
        )
        assertFalse("Software-GL swap wait must not flag deadlineMissed", firstResult.deadlineMissed)
        assertFalse("Software-GL swap wait must not set gpuOverloaded", coordinator.isGpuOverloaded)
        assertEquals(workNs, firstResult.effectiveFrameDurationNanos)

        val secondResult = reportGlesFramePacingAndAdpf(
            framePacing = coordinator,
            frameTelemetry = telemetry,
            performanceHintController = adpfController,
            frameTimeNanos = 1_000_000_000L + frameStepNs,
            workStartNanos = 1_000_000_000L + frameStepNs - workNs,
            workNanos = workNs,
            swapWaitNanos = swapWaitNs,
            measuredGpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            batterySaverEnabled = false,
            telemetry = displayTelemetry,
            capturingCubemap = false,
            decision = coordinator.currentVSyncDecision,
            appliedSwapInterval = 1,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            drawCalls = 50,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            isSoftwareGlRenderer = true,
        )
        assertEquals(frameStepNs, secondResult.presentedIntervalNanos)
        assertFalse("Consecutive 96 ms software-GL frame must not flag deadlineMissed", secondResult.deadlineMissed)
        assertFalse("Consecutive 96 ms software-GL frame must not set gpuOverloaded", coordinator.isGpuOverloaded)
        assertEquals(workNs, secondResult.effectiveFrameDurationNanos)

        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L + frameStepNs)
        assertEquals(2, snap.sampleCount)
        assertEquals(89f, snap.swapPhaseMs, 0.1f)
        adpfController.close()
    }

    @Test
    fun `FilamentGpuCompletionTracker drainCompletedGpuExecutionsNanos preserves bursts and feeds telemetry`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 100_000_000L,
        )
        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
        )

        // Submit and complete 3 frames before polling.
        assertTrue(tracker.recordSubmission(10_000_000L))
        assertTrue(tracker.recordSubmission(20_000_000L))
        assertTrue(tracker.recordSubmission(30_000_000L))
        assertEquals(4_000_000L, tracker.onFrameCompleted(14_000_000L))
        assertEquals(8_000_000L, tracker.onFrameCompleted(28_000_000L))
        assertEquals(12_000_000L, tracker.onFrameCompleted(42_000_000L))

        val drained = LongArray(4)
        val count = tracker.drainCompletedGpuExecutionsNanos(nowNanos = 50_000_000L, outDurationsNanos = drained)
        assertEquals(3, count)
        assertEquals(4_000_000L, drained[0])
        assertEquals(8_000_000L, drained[1])
        assertEquals(12_000_000L, drained[2])
        assertEquals(0, tracker.drainCompletedGpuExecutionsNanos(nowNanos = 55_000_000L, outDurationsNanos = drained))

        val frameResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = drained[count - 1],
            swapWaitNanos = 2_000_000L,
        )
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = frameResult,
            syncNanos = 1_000_000L,
            avatarSkinNanos = 500_000L,
            uiNanos = 500_000L,
            swapNanos = 2_000_000L,
            drawCalls = 40,
            triangleCount = 10_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            drainedGpuDurationsNanos = drained,
            drainedGpuDurationCount = count,
        )
        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(3, snap.gpuDurationSampleCount)
        assertEquals(8.0f, snap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(8.0f, snap.gpuDurationP50Ms!!, 0.01f)
        assertEquals(12.0f, snap.gpuDurationP95Ms!!, 0.01f)
        assertEquals(
            app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            snap.gpuDurationSource,
        )

        // Stale completions are filtered out and clear lastCompletedGpuDurationNanos when all drained are stale.
        assertTrue(tracker.recordSubmission(60_000_000L))
        assertEquals(5_000_000L, tracker.onFrameCompleted(65_000_000L))
        assertEquals(0, tracker.drainCompletedGpuExecutionsNanos(nowNanos = 200_000_000L, outDurationsNanos = drained))
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            tracker.lastCompletedGpuDurationNanos,
        )
    }

    @Test
    fun `Filament swapWaitNanos forwarding includes swap cost in ADPF when unmeasured without double-counting measured callbacks`() {
        val coordinator = createCoordinator()
        val cpuWorkNs = 5_000_000L
        val swapPhaseNs = 3_000_000L

        // 1. Native callback disabled/unmeasured: swapWaitNanos = frameSwapPhaseNs flows into ADPF while telemetry GPU stays unmeasured.
        val unmeasuredResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            swapWaitNanos = swapPhaseNs,
        )
        assertEquals(cpuWorkNs, unmeasuredResult.adpfCpuDurationNanos)
        assertEquals(swapPhaseNs, unmeasuredResult.adpfGpuDurationNanos)
        assertEquals(cpuWorkNs + swapPhaseNs, unmeasuredResult.adpfTotalDurationNanos)
        assertEquals(
            SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS,
            unmeasuredResult.measuredGpuDurationNanos,
        )

        // 2. Native callback measured (10ms): ADPF GPU uses 10ms callback directly and total is pipelined max(cpu+swap, gpu).
        val measuredGpuNs = 10_000_000L
        val measuredResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_016_666_667L,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = measuredGpuNs,
            swapWaitNanos = swapPhaseNs,
        )
        assertEquals(cpuWorkNs, measuredResult.adpfCpuDurationNanos)
        assertEquals(measuredGpuNs, measuredResult.adpfGpuDurationNanos)
        assertEquals(measuredGpuNs, measuredResult.adpfTotalDurationNanos)
        assertEquals(measuredGpuNs, measuredResult.measuredGpuDurationNanos)
    }

    @Test
    fun `recordGlesSurfaceErrorSkippedFrame updates framePacing, ADPF, telemetry, and governor dirty flags`() {
        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
        )
        val displayTelemetry = DisplayPowerTelemetry(refreshRateHz = 60f)
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var adpfReports = 0
        var lastAdpfTotalNs = 0L
        var lastAdpfCpuNs = 0L
        var lastAdpfGpuNs = 0L
        val adpfController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, _ ->
                object : PerformanceHintSessionAdapter {
                    override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

                    override fun reportActualWorkDuration(
                        totalDurationNanos: Long,
                        cpuDurationNanos: Long,
                        gpuDurationNanos: Long,
                        workPeriodStartTimestampNanos: Long,
                    ) {
                        adpfReports++
                        lastAdpfTotalNs = totalDurationNanos
                        lastAdpfCpuNs = cpuDurationNanos
                        lastAdpfGpuNs = gpuDurationNanos
                    }

                    override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

                    override fun close() = Unit
                }
            },
            tidProvider = { 5432 },
        )

        // Non-error statuses return null and emit nothing.
        assertNull(
            recordGlesSurfaceErrorSkippedFrame(
                status = GlesEglStatus.OK,
                framePacing = coordinator,
                frameTelemetry = telemetry,
                performanceHintController = adpfController,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                capturingCubemap = false,
                targetFps = 60f,
                workStartNanos = 1_000_000_000L,
                workNanos = 4_000_000L,
            ),
        )
        assertEquals(0, adpfReports)
        assertEquals(0, telemetry.snapshot().sampleCount)

        // Sustained SURFACE_ERROR / NOT_READY skips drive vsyncDirty, renderScaleDirty, budgetTierChanged, and ADPF.
        var sawVsyncDirty = false
        var sawRenderScaleDirty = false
        var sawBudgetTierChanged = false
        repeat(16) { idx ->
            val status = if (idx % 2 == 0) GlesEglStatus.SURFACE_ERROR else GlesEglStatus.NOT_READY
            val result = recordGlesSurfaceErrorSkippedFrame(
                status = status,
                framePacing = coordinator,
                frameTelemetry = telemetry,
                performanceHintController = adpfController,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                capturingCubemap = false,
                targetFps = coordinator.currentVSyncDecision.targetFps,
                workStartNanos = 1_000_000_000L + idx * 16_666_667L,
                workNanos = 4_000_000L,
            )
            assertTrue("Expected non-null FrameCompletionResult on $status", result != null)
            val nonNullResult = result!!
            assertTrue(nonNullResult.deadlineMissed)
            if (nonNullResult.vsyncDirty) sawVsyncDirty = true
            if (nonNullResult.renderScaleDirty) sawRenderScaleDirty = true
            if (nonNullResult.budgetTierChanged) sawBudgetTierChanged = true
        }

        assertEquals(16, adpfReports)
        assertTrue("ADPF total duration must reflect skipped-frame backpressure", lastAdpfTotalNs > 16_666_667L)
        assertEquals(4_000_000L, lastAdpfCpuNs)
        assertTrue("ADPF GPU duration must be positive on skipped frame", lastAdpfGpuNs > 0L)
        assertTrue("Sustained GLES surface errors must trip vsyncDirty", sawVsyncDirty)
        assertTrue("Sustained GLES surface errors must trip renderScaleDirty", sawRenderScaleDirty)
        assertTrue("Sustained GLES surface errors must trip budgetTierChanged", sawBudgetTierChanged)

        val snap = telemetry.snapshot()
        assertEquals(16, snap.sampleCount)
        assertEquals(16, snap.jankFrames)
        assertEquals(100f, snap.jankPercent, 0.01f)
        adpfController.close()
    }

    @Test
    fun `Filament SWAP_COMPLETION_WALL_TIME and GLES ACTIVE_GPU_EXECUTION follow distinct pacing and ADPF paths`() {
        val filamentCoordinator = createCoordinator()
        val glesCoordinator = createCoordinator()
        val displayTelemetry = DisplayPowerTelemetry(refreshRateHz = 60f)
        val _ = filamentCoordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        val _ = glesCoordinator.syncDisplayTelemetry(
            telemetry = displayTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val cpuWorkNs = 5_000_000L
        val swapWaitNs = 2_000_000L
        val gpuDurationNs = 22_000_000L // Exceeds 60fps 16.67ms + 2ms deadline threshold

        // Seed initial presented timestamp on both coordinators.
        val t0 = 1_000_000_000L
        val _ = filamentCoordinator.recordRenderedFrame(
            frameTimeNanos = t0,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = gpuDurationNs,
            swapWaitNanos = swapWaitNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        val _ = glesCoordinator.recordRenderedFrame(
            frameTimeNanos = t0,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = gpuDurationNs,
            swapWaitNanos = swapWaitNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.ACTIVE_GPU_EXECUTION,
        )

        // Frame 2 arrives on target (16.67ms presented interval):
        // - Filament SWAP_COMPLETION_WALL_TIME must NOT treat VSync-inflated 22ms wall time as a deadline miss or ADPF GPU load.
        // - GLES ACTIVE_GPU_EXECUTION MUST treat 22ms active GPU timer query as a deadline miss and ADPF GPU load.
        val t1 = t0 + 16_666_667L
        val filamentResult = filamentCoordinator.recordRenderedFrame(
            frameTimeNanos = t1,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = gpuDurationNs,
            swapWaitNanos = swapWaitNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        val glesResult = glesCoordinator.recordRenderedFrame(
            frameTimeNanos = t1,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = gpuDurationNs,
            swapWaitNanos = swapWaitNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.ACTIVE_GPU_EXECUTION,
        )

        assertFalse("Filament swap-completion wall time must not trigger false deadline miss", filamentResult.deadlineMissed)
        assertEquals(cpuWorkNs + swapWaitNs, filamentResult.effectiveFrameDurationNanos)
        assertEquals(swapWaitNs, filamentResult.adpfGpuDurationNanos)
        assertEquals(cpuWorkNs + swapWaitNs, filamentResult.adpfTotalDurationNanos)
        assertEquals(gpuDurationNs, filamentResult.measuredGpuDurationNanos)

        assertTrue("GLES active GPU execution exceeding deadline must trigger deadline miss", glesResult.deadlineMissed)
        assertEquals(gpuDurationNs, glesResult.effectiveFrameDurationNanos)
        assertEquals(gpuDurationNs, glesResult.adpfGpuDurationNanos)
        assertTrue(glesResult.adpfTotalDurationNanos >= gpuDurationNs)
        assertEquals(gpuDurationNs, glesResult.measuredGpuDurationNanos)

        // Real Filament backpressure (explicitGpuFallenBehind = true) still activates ADPF backpressure floor.
        val filamentBackpressure = filamentCoordinator.recordRenderedFrame(
            frameTimeNanos = t1 + 16_666_667L,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 60f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = gpuDurationNs,
            swapWaitNanos = swapWaitNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        assertTrue(filamentBackpressure.adpfTotalDurationNanos > 16_666_667L)
        assertTrue(filamentBackpressure.adpfGpuDurationNanos > swapWaitNs)
    }

    @Test
    fun `Filament software GLES publishes labeled swap-phase wall fallback instead of unmeasured GPU time`() {
        val useNativeCallback = shouldUseNativeFirstFrameCallback(postProcessingSupported = false)
        assertFalse(useNativeCallback)

        val gpuSource = resolveFilamentGpuDurationSource(useNativeCompletionCallback = useNativeCallback)
        assertEquals(
            app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK,
            gpuSource,
        )
        assertEquals(
            app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            resolveFilamentGpuDurationSource(useNativeCompletionCallback = true),
        )

        val scratch = LongArray(FilamentGpuCompletionTracker.DEFAULT_MAX_SLOTS)
        val swapPhaseNs = 9_500_000L
        val measuredGpuNs = resolveFilamentMeasuredGpuDurationNanos(
            useNativeCompletionCallback = false,
            drainedGpuCount = 0,
            drainedGpuDurationsScratch = scratch,
            swapPhaseNanos = swapPhaseNs,
        )
        assertEquals(swapPhaseNs, measuredGpuNs)

        val coordinator = createCoordinator()
        val telemetry = FramePacingTelemetry(windowSize = 16)
        telemetry.setGpuDurationSource(gpuSource)

        val frameResult = coordinator.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 24f,
            displayRefreshHz = 60f,
            gpuExecutionNanos = measuredGpuNs,
            swapWaitNanos = swapPhaseNs,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = frameResult,
            syncNanos = 2_000_000L,
            avatarSkinNanos = 1_000_000L,
            uiNanos = 500_000L,
            swapNanos = swapPhaseNs,
            drawCalls = 50,
            triangleCount = 12_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            drainedGpuDurationsNanos = scratch,
            drainedGpuDurationCount = 0,
        )

        val snap = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, snap.gpuDurationSampleCount)
        assertEquals(9.5f, snap.gpuDurationMeanMs!!, 0.01f)
        assertEquals(9.5f, snap.gpuFrameMs, 0.01f)
        assertEquals(
            app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK,
            snap.gpuDurationSource,
        )
    }

    @Test
    fun `Filament fallback VRAM matches post-trim VRAM when splitTransmissionThicknessGpuBytes is non-zero`() {
        val mib = 1024L * 1024L
        val textureBytesUsed = 48L * mib
        val mediaTextureBytesUsed = 6L * mib
        val splitSpecularBytes = 4L * mib
        val splitTransmissionThicknessBytes = 12L * mib
        val terrainTextureBytes = 8L * mib

        val totalTextureBytes = computeTrackedGpuTextureBytes(
            textureBytesUsed = textureBytesUsed,
            mediaTextureBytesUsed = mediaTextureBytesUsed,
            splitSpecularBytes = splitSpecularBytes,
            splitTransmissionThicknessBytes = splitTransmissionThicknessBytes,
            terrainTextureBytes = terrainTextureBytes,
        )
        assertEquals(78L * mib, totalTextureBytes)

        // Fallback path (publishFrameTelemetryStats when snap.trackedGpuMemoryMb == 0).
        val fallbackVramMb = FramePacingTelemetry.bytesToMb(totalTextureBytes)

        // Post-trim path (refreshGpuMemoryStatsAfterTrim recording into FramePacingTelemetry).
        val telemetry = FramePacingTelemetry(windowSize = 16)
        telemetry.recordGpuMemory(
            textureBytes = totalTextureBytes,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
        )
        val postTrimVramMb = telemetry.snapshot(nowNanos = 1_000_000_000L).trackedGpuMemoryMb

        assertEquals(78, fallbackVramMb)
        assertEquals(postTrimVramMb, fallbackVramMb)
    }

    @Test
    fun `sustained software GL skips below target EMA exhaust grace and latch load`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertTrue(coordinator.currentBudget.emaFrameTimeMs < 1_000f / 24f)
        repeat(8) { index ->
            val result = coordinator.recordSkippedFrame(
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 24f,
                workNanos = 2_000_000L,
                isSoftwareGlRenderer = true,
            )
            assertEquals("Unpresented frame $index", index >= 2, result.deadlineMissed)
        }
        assertTrue(coordinator.currentBudget.emaFrameTimeMs < 1_000f / 24f)
        assertTrue("Sustained skips must signal load even with stale healthy EMA", coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)
    }

    @Test
    fun `software GL skip with missed CPU deadline never uses grace`() {
        val coordinator = createCoordinator()
        val result = coordinator.recordSkippedFrame(
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 24f,
            workNanos = 80_000_000L,
            isSoftwareGlRenderer = true,
        )
        assertTrue("A real CPU stall must not be hidden", result.deadlineMissed)
        assertEquals(80_000_000L, result.adpfCpuDurationNanos)
    }

    @Test
    fun `software GL skip grace rearms only after healthy real presentations`() {
        val coordinator = createCoordinator()
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = DisplayPowerTelemetry(refreshRateHz = 60f),
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var nowNs = 1_000_000_000L
        fun skip(): Boolean {
            nowNs += 41_666_667L
            return coordinator.recordSkippedFrame(
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 24f,
                workNanos = 2_000_000L,
                isSoftwareGlRenderer = true,
            ).deadlineMissed
        }
        fun render(): Boolean {
            nowNs += 41_666_667L
            return coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 20_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 24f,
                displayRefreshHz = 60f,
                isSoftwareGlRenderer = true,
            ).deadlineMissed
        }

        assertFalse(skip())
        assertFalse(render())
        assertFalse(skip())
        assertFalse(render())
        assertTrue("Alternating rejected and rendered frames cannot renew grace indefinitely", skip())
        // The first presentation after an ungraced skip may reflect a real cadence gap.
        val _ = render()
        repeat(4) { assertFalse(render()) }
        assertFalse("Healthy actual presentations renew transient grace", skip())
    }

    @Test
    fun `Filament software-GL pacing clears load step-down and recovers from CONSERVE to FULL within 15s budget`() {
        // Use production default hysteresis (90 healthy frames for V-Sync + 45 per governor step)
        // at Filament's software-GL 24 FPS cap (41.67 ms target on 60 Hz display).
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD),
        )
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val syncResult = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(24f, syncResult.decision.targetFps, 0.01f)

        // Latch load step-down and CONSERVE via genuine CPU work stalls + thermal throttling.
        var nowNs = 1_000_000_000L
        val frameStepNs = 41_666_667L // 24 FPS cadence
        repeat(10) {
            nowNs += frameStepNs
            val _ = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 55_000_000L, // > 43.67 ms deadline threshold
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
                explicitGpuFallenBehind = true,
                targetFps = 24f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = 18_000_000L,
                isSoftwareGlRenderer = true,
                gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            )
        }
        assertTrue("Precondition: V-Sync load step-down must be latched", coordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)

        // Thermal pressure clears while Filament on SwiftShader renders ~20 ms CPU work (< 41.67 ms
        // target), reports explicitGpuFallenBehind = true, incurs software swap waits, and
        // occasionally skips beginFrame. Recovery to BudgetTier.FULL must complete within 15 s.
        val recoveryStartNs = nowNs
        val recoveryBudgetNs = 15_000_000_000L
        var sawBalanced = false
        var recoveredToFullNs = -1L
        var tick = 0
        while (nowNs - recoveryStartNs < recoveryBudgetNs) {
            nowNs += frameStepNs
            tick++
            // Simulate periodic transient SwiftShader beginFrame skips once EMA is below target.
            if (tick > 15 && tick % 12 == 0) {
                val skipResult = coordinator.recordSkippedFrame(
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                    capturingCubemap = false,
                    targetFps = 24f,
                    workNanos = 2_000_000L,
                    isSoftwareGlRenderer = true,
                )
                assertFalse(
                    "Transient SwiftShader skip below target EMA must not flag deadlineMissed",
                    skipResult.deadlineMissed,
                )
                continue
            }
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 20_000_000L, // ~20 ms CPU work, matching CI finalEma ~19.3-21.3 ms
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = true,
                targetFps = 24f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                swapWaitNanos = 18_000_000L,
                isSoftwareGlRenderer = true,
                gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            )
            assertFalse("Healthy software-GL Filament frame must not flag deadlineMissed", result.deadlineMissed)
            if (result.budget.tier == BudgetTier.BALANCED) {
                sawBalanced = true
            }
            if (result.budget.tier == BudgetTier.FULL) {
                recoveredToFullNs = nowNs - recoveryStartNs
                break
            }
        }

        assertFalse("Expected software-GL Filament pacing to clear isGpuOverloaded", coordinator.isGpuOverloaded)
        assertTrue("Expected governor recovery to step through BALANCED", sawBalanced)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
        assertTrue(
            "Expected recovery to FULL within 15 s budget (actual=${recoveredToFullNs / 1_000_000L} ms)",
            recoveredToFullNs in 1L..recoveryBudgetNs,
        )
    }

    @Test
    fun `hardware GPU still latches overload on explicitGpuFallenBehind and software-GL still steps down on skips above target EMA`() {
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )

        // 1. Hardware GPU (isSoftwareGlRenderer = false) preserves explicitGpuFallenBehind step-down.
        val hwCoordinator = createCoordinator()
        val _ = hwCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        var hwNowNs = 1_000_000_000L
        repeat(10) {
            hwNowNs += 41_666_667L
            val _ = hwCoordinator.recordRenderedFrame(
                frameTimeNanos = hwNowNs,
                workNanos = 15_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = true,
                targetFps = 24f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                isSoftwareGlRenderer = false,
                gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            )
        }
        assertTrue("Hardware GPU must remain overloaded on explicitGpuFallenBehind", hwCoordinator.isGpuOverloaded)
        assertEquals(BudgetTier.CONSERVE, hwCoordinator.currentBudget.tier)

        // 2. Software-GL skips while EMA is at/above target still flag backpressure and step down.
        val swOverloadedCoordinator = createCoordinator()
        val _ = swOverloadedCoordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_24,
            batterySaverEnabled = false,
            forceSync = true,
        )
        // Push EMA above 41.67 ms target via sustained 60 ms CPU frames, then reset V-Sync load
        // hysteresis so the subsequent software-GL skips must independently latch overload.
        var swNowNs = 1_000_000_000L
        repeat(10) {
            swNowNs += 60_000_000L
            val _ = swOverloadedCoordinator.recordRenderedFrame(
                frameTimeNanos = swNowNs,
                workNanos = 60_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 24f,
                displayRefreshHz = 60f,
                isSoftwareGlRenderer = true,
            )
        }
        val _ = swOverloadedCoordinator.resetOnLifecycleTransition(
            resetRenderedTimestamp = true,
            resetLoadState = true,
        )
        assertFalse(swOverloadedCoordinator.isGpuOverloaded)
        assertTrue(swOverloadedCoordinator.currentBudget.emaFrameTimeMs >= 41.67f)
        repeat(6) {
            val skipResult = swOverloadedCoordinator.recordSkippedFrame(
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 24f,
                workNanos = 2_000_000L,
                isSoftwareGlRenderer = true,
            )
            assertTrue("Software-GL skip above target EMA must flag deadlineMissed", skipResult.deadlineMissed)
        }
        assertTrue(
            "Sustained software-GL skips above target EMA must flag gpuOverloaded",
            swOverloadedCoordinator.isGpuOverloaded,
        )
        assertEquals(BudgetTier.CONSERVE, swOverloadedCoordinator.currentBudget.tier)
    }

    @Test
    fun `COMPENSATED_SWAP_COMPLETION populates ADPF and governor on rising GPU load, clamps jitter, and steps down before deadline miss`() {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 5,
                stepUpThresholdFrames = 10,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_60,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var nowNs = 1_000_000_000L
        val frameStepNs = 16_666_667L
        val cpuWorkNs = 4_000_000L
        val endFrameCpuNs = 400_000L

        // Seed presented timestamp with light GPU work (8 ms).
        val seed = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            gpuExecutionNanos = 8_000_000L,
            swapWaitNanos = endFrameCpuNs,
            isSoftwareGlRenderer = false,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse(seed.deadlineMissed)
        assertEquals(8_000_000L, seed.adpfGpuDurationNanos)
        assertEquals(8_000_000L, seed.effectiveFrameDurationNanos)
        assertEquals(8_000_000L, seed.measuredGpuDurationNanos)

        // Rising GPU load below the 16.67 ms deadline threshold populates ADPF and governor duration.
        nowNs += frameStepNs
        val rising = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            gpuExecutionNanos = 14_000_000L,
            swapWaitNanos = endFrameCpuNs,
            isSoftwareGlRenderer = false,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse(rising.deadlineMissed)
        assertEquals(14_000_000L, rising.adpfGpuDurationNanos)
        assertEquals(14_000_000L, rising.effectiveFrameDurationNanos)
        assertEquals(14_000_000L, rising.adpfTotalDurationNanos)
        assertEquals(14_000_000L, rising.measuredGpuDurationNanos)

        // Single healthy-frame V-Sync jitter spike is clamped to the healthy ceiling without false deadline miss.
        nowNs += frameStepNs
        val expectedCeilingNs = (
            (1_000_000_000.0 / 60f).toLong().toDouble() * AdaptiveFrameGovernor.COMPENSATED_GPU_HEALTHY_CEILING_RATIO
            ).toLong()
        val jittered = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = cpuWorkNs,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            gpuExecutionNanos = 45_000_000L,
            swapWaitNanos = endFrameCpuNs,
            isSoftwareGlRenderer = false,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse("Healthy-frame jitter spike must not flag deadlineMissed", jittered.deadlineMissed)
        assertEquals(expectedCeilingNs, jittered.adpfGpuDurationNanos)
        assertEquals(expectedCeilingNs, jittered.effectiveFrameDurationNanos)
        assertEquals("Raw telemetry must preserve uncompensated sample", 45_000_000L, jittered.measuredGpuDurationNanos)
        assertFalse(coordinator.isGpuOverloaded)

        // Sustained GPU-bound frames step down AdaptiveFrameGovernor smoothly before presented intervals fail.
        repeat(40) {
            nowNs += frameStepNs
            val stepResult = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = cpuWorkNs,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
                targetFps = 60f,
                displayRefreshHz = 60f,
                swapInterval = 1,
                gpuExecutionNanos = 20_000_000L,
                swapWaitNanos = endFrameCpuNs,
                isSoftwareGlRenderer = false,
                gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
            )
            assertFalse(stepResult.deadlineMissed)
        }
        assertTrue(
            "Sustained GPU-bound compensated frames should step governor down from FULL (was ${coordinator.currentBudget.tier})",
            coordinator.currentBudget.tier != BudgetTier.FULL,
        )
    }

    @Test
    fun `COMPENSATED_SWAP_COMPLETION at swapInterval 2 subtracts V-Sync sleep and recovers CONSERVE to FULL`() {
        val coordinator = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            vsyncController = AdaptiveVSyncController(),
            frameGovernor = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD),
        )
        val fixed60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 100),
        )
        val _ = coordinator.syncDisplayTelemetry(
            telemetry = fixed60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )

        var nowNs = 1_000_000_000L
        val frameStepNs = 33_333_333L // 30 FPS at swapInterval = 2 on 60 Hz
        val endFrameCpuNs = 400_000L

        // Enter CONSERVE via temporary thermal throttling.
        val _ = coordinator.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 6_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            explicitGpuFallenBehind = false,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 24_000_000L,
            swapWaitNanos = endFrameCpuNs,
            isSoftwareGlRenderer = false,
            gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertEquals(BudgetTier.CONSERVE, coordinator.currentBudget.tier)

        // Thermal pressure clears: 24 ms completion includes ~16.67 ms V-Sync sleep -> ~7.33 ms active GPU.
        var sawBalanced = false
        repeat(140) {
            nowNs += frameStepNs
            val result = coordinator.recordRenderedFrame(
                frameTimeNanos = nowNs,
                workNanos = 6_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                explicitGpuFallenBehind = false,
                targetFps = 30f,
                displayRefreshHz = 60f,
                swapInterval = 2,
                gpuExecutionNanos = 24_000_000L,
                swapWaitNanos = endFrameCpuNs,
                isSoftwareGlRenderer = false,
                gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
            )
            assertFalse("Healthy swapInterval=2 frame must not flag deadlineMissed", result.deadlineMissed)
            assertTrue(
                "Compensated ADPF GPU duration should subtract ~16.67 ms V-Sync sleep (was ${result.adpfGpuDurationNanos})",
                result.adpfGpuDurationNanos in 7_000_000L..8_000_000L,
            )
            assertTrue(
                "Compensated effectiveFrameDurationNanos should reflect ~7.33 ms GPU work (was ${result.effectiveFrameDurationNanos})",
                result.effectiveFrameDurationNanos in 7_000_000L..8_000_000L,
            )
            assertEquals("Raw completion telemetry must remain 24 ms", 24_000_000L, result.measuredGpuDurationNanos)
            if (result.budget.tier == BudgetTier.BALANCED) sawBalanced = true
        }
        assertTrue("Governor recovery should pass through BALANCED", sawBalanced)
        assertEquals(BudgetTier.FULL, coordinator.currentBudget.tier)
        assertFalse(coordinator.isGpuOverloaded)
    }

    @Test
    fun `FilamentGpuCompletionTracker pairs onFrameScheduled with onFrameCompleted and falls back when unscheduled`() {
        val tracker = FilamentGpuCompletionTracker(
            maxSlots = 4,
            maxSampleAgeNanos = 500_000_000L,
        )
        // Unmatched scheduled callback is safely ignored.
        assertFalse(tracker.onFrameScheduled(100_000_000L))

        // Frame 1: scheduled 3 ms after submission, completed 8 ms after scheduled -> 8 ms measured.
        val token1 = tracker.recordSubmissionToken(100_000_000L)
        assertTrue(token1 > 0L)
        assertFalse("Scheduled timestamp earlier than submission must be rejected", tracker.onFrameScheduled(99_000_000L))
        assertTrue(tracker.onFrameScheduled(103_000_000L))
        assertEquals(8_000_000L, tracker.onFrameCompleted(111_000_000L))

        // Frame 2: no scheduled callback arrives -> falls back to submission timestamp (12 ms).
        val token2 = tracker.recordSubmissionToken(120_000_000L)
        assertTrue(token2 > 0L)
        assertEquals(12_000_000L, tracker.onFrameCompleted(132_000_000L))

        // Pipelined FIFO: two submissions, two scheduled callbacks, two completions preserve pairing.
        val _ = tracker.recordSubmissionToken(200_000_000L)
        val _ = tracker.recordSubmissionToken(216_000_000L)
        assertTrue(tracker.onFrameScheduled(202_000_000L))
        assertTrue(tracker.onFrameScheduled(219_000_000L))
        assertEquals(7_000_000L, tracker.onFrameCompleted(209_000_000L))
        assertEquals(9_000_000L, tracker.onFrameCompleted(228_000_000L))
    }
}
