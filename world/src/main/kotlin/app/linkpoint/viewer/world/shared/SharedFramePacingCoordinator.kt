package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.image.TextureConcurrencyLimits
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.VSyncMode

/**
 * Pure-Kotlin coordinator shared by both Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`) backends to own adaptive V-Sync decisions, frame-time budgeting,
 * display/power/thermal telemetry synchronization, and consecutive presented-frame timing.
 *
 * Keeps zero Android or Filament native dependencies so all pacing, thermal, battery-saver,
 * and hysteresis transitions are deterministically verifiable in JVM unit tests.
 */
class SharedFramePacingCoordinator(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    val vsyncController: AdaptiveVSyncController = AdaptiveVSyncController(),
    val frameGovernor: AdaptiveFrameGovernor = AdaptiveFrameGovernor(deviceTier = deviceTier),
    val presentationPacing: PresentationPacingPolicy = PresentationPacingPolicy(),
    private val availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
) {
    /**
     * Dirty flags and resolved state returned by [syncDisplayTelemetry].
     */
    data class TelemetrySyncResult(
        val telemetryChanged: Boolean = false,
        val displayInfoDirty: Boolean = false,
        val vsyncDirty: Boolean = false,
        val renderScaleDirty: Boolean = false,
        val shadowsDirty: Boolean = false,
        val postProcessingDirty: Boolean = false,
        val budgetTierChanged: Boolean = false,
        val preferPowerEfficiency: Boolean = false,
        val preferPowerEfficiencyChanged: Boolean = false,
        val decision: VSyncDecision,
        val budget: AdaptiveFrameGovernor.BudgetSnapshot,
        val workerConcurrencyDirty: Boolean = false,
        val maxBackgroundWorkers: Int = MIN_BACKGROUND_WORKERS,
        val workerConcurrencyConstrained: Boolean = false,
        val thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        val effectiveBatterySaver: Boolean = false,
    )

    /**
     * Dirty flags and resolved budget returned by [updateDeviceTier].
     */
    data class DeviceTierUpdateResult(
        val tierChanged: Boolean = false,
        val renderScaleDirty: Boolean = false,
        val shadowsDirty: Boolean = false,
        val postProcessingDirty: Boolean = false,
        val budgetTierChanged: Boolean = false,
        val budget: AdaptiveFrameGovernor.BudgetSnapshot,
        val workerConcurrencyDirty: Boolean = false,
        val maxBackgroundWorkers: Int = MIN_BACKGROUND_WORKERS,
        val workerConcurrencyConstrained: Boolean = false,
        val thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
        val effectiveBatterySaver: Boolean = false,
    )

    /**
     * Dirty flags and measured frame timing returned by [recordRenderedFrame] or [recordSkippedFrame].
     */
    data class FrameCompletionResult(
        val presentedIntervalNanos: Long,
        val effectiveFrameDurationNanos: Long,
        val adpfCpuDurationNanos: Long = 0L,
        val adpfGpuDurationNanos: Long = 0L,
        val adpfTotalDurationNanos: Long = 0L,
        val measuredGpuDurationNanos: Long = UNMEASURED_GPU_EXECUTION_NANOS,
        val deadlineMissed: Boolean,
        val vsyncDirty: Boolean,
        val renderScaleDirty: Boolean,
        val shadowsDirty: Boolean,
        val postProcessingDirty: Boolean,
        val budgetTierChanged: Boolean,
        val budget: AdaptiveFrameGovernor.BudgetSnapshot,
    )

    @Volatile var currentVSyncDecision: VSyncDecision = vsyncController.resolve(
        mode = VSyncMode.DEFAULT,
        displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
        power = DevicePowerState(),
        deviceTier = deviceTier,
    )
        private set

    @Volatile var currentDeviceTier: DeviceTier = deviceTier
        private set

    @Volatile var currentBudget: AdaptiveFrameGovernor.BudgetSnapshot = frameGovernor.currentSnapshot
        private set

    var appliedDisplayTelemetry: DisplayPowerTelemetry? = null
        private set

    var appliedThermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL
        private set

    /**
     * Unified Battery Saver state combining the in-app toggle, Android OS Battery Saver
     * (`osPowerSaveMode`), and `telemetry.powerState.appBatterySaver`.
     */
    @Volatile var effectiveBatterySaver: Boolean = false
        private set

    /**
     * Whether ADPF should prefer power efficiency (API 35+), active during Battery Saver,
     * Android Game Mode Battery, Picture-in-Picture, or any thermal pressure.
     */
    @Volatile var preferPowerEfficiency: Boolean = false
        private set

    /**
     * Active background worker concurrency cap shared by geometry, texture, and split-pack pools.
     */
    @Volatile var currentMaxBackgroundWorkers: Int = resolveMaxBackgroundWorkers(
        deviceTier = deviceTier,
        thermalTier = ThermalHeadroomTier.NORMAL,
        effectiveBatterySaver = false,
        availableProcessors = availableProcessors,
    )
        private set

    private var appliedWorkerConcurrencyConstrained: Boolean = false

    private var appliedBatterySaverEnabled: Boolean = false

    @Volatile var lastRenderedFrameNanos: Long = 0L

    @Volatile var lastPresentedFrameNanos: Long = 0L
        private set

    @Volatile private var lastPresentedSwapWaitNanos: Long = 0L

    // Skip grace is earned by real healthy presentations, not by repeatedly rejecting beginFrame.
    private var softwareSkipGraceRemaining = MAX_SOFTWARE_GL_TRANSIENT_SKIP_GRACE
    private var healthySoftwarePresentationStreak = 0

    /** True when [vsyncController] has stepped down due to sustained GPU or deadline-miss load. */
    val isGpuOverloaded: Boolean
        get() = vsyncController.isSteppedDownForLoad

    /**
     * Captures the current adaptive frame governor, thermal headroom, Battery Saver, Game Mode,
     * and ADPF `preferPowerEfficiency` state for [app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot].
     */
    fun buildThermalGovernorTelemetry(
        powerState: DevicePowerState = appliedDisplayTelemetry?.powerState ?: DevicePowerState(),
    ): ThermalGovernorTelemetry {
        val budget = currentBudget
        return ThermalGovernorTelemetry(
            budgetTier = budget.tier.name,
            emaFrameTimeMs = budget.emaFrameTimeMs,
            targetFrameTimeMs = budget.targetFrameTimeMs,
            thermalPressure = powerState.thermalPressure.name,
            thermalHeadroom = powerState.sanitizedThermalHeadroom,
            thermalHeadroomTier = powerState.thermalTier.name,
            effectiveBatterySaver = effectiveBatterySaver,
            androidGameMode = powerState.gameMode.name,
            preferPowerEfficiency = preferPowerEfficiency,
            gpuOverloaded = isGpuOverloaded,
        )
    }

    /**
     * Updates the active [DeviceTier] at runtime, clamping [frameGovernor] down to
     * [AdaptiveFrameGovernor.BudgetTier.BALANCED] on [DeviceTier.CONSTRAINED] and returning dirty
     * flags for render scale, shadows, and post-processing. Unchanged tiers are no-ops.
     */
    fun updateDeviceTier(tier: DeviceTier): DeviceTierUpdateResult {
        if (tier == currentDeviceTier) {
            return DeviceTierUpdateResult(
                budget = currentBudget,
                workerConcurrencyDirty = false,
                maxBackgroundWorkers = currentMaxBackgroundWorkers,
                workerConcurrencyConstrained = appliedWorkerConcurrencyConstrained,
                thermalTier = appliedThermalTier,
                effectiveBatterySaver = effectiveBatterySaver,
            )
        }
        currentDeviceTier = tier
        val previousTier = currentBudget.tier
        val nextBudget = frameGovernor.updateDeviceTier(tier)
        currentBudget = nextBudget
        val budgetTierChanged = nextBudget.tier != previousTier
        val nextWorkerConstrained = isWorkerConcurrencyConstrained(
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
        )
        val nextMaxBackgroundWorkers = resolveMaxBackgroundWorkers(
            deviceTier = tier,
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
            availableProcessors = availableProcessors,
        )
        val workerConcurrencyDirty =
            nextMaxBackgroundWorkers != currentMaxBackgroundWorkers ||
                nextWorkerConstrained != appliedWorkerConcurrencyConstrained
        currentMaxBackgroundWorkers = nextMaxBackgroundWorkers
        appliedWorkerConcurrencyConstrained = nextWorkerConstrained
        return DeviceTierUpdateResult(
            tierChanged = true,
            renderScaleDirty = true,
            shadowsDirty = true,
            postProcessingDirty = true,
            budgetTierChanged = budgetTierChanged,
            budget = nextBudget,
            workerConcurrencyDirty = workerConcurrencyDirty,
            maxBackgroundWorkers = nextMaxBackgroundWorkers,
            workerConcurrencyConstrained = nextWorkerConstrained,
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
        )
    }

    /**
     * Updates the active [GovernorDegradationPriority] on [frameGovernor] and refreshes [currentBudget].
     */
    fun updateDegradationPriority(priority: GovernorDegradationPriority): AdaptiveFrameGovernor.BudgetSnapshot {
        val nextBudget = frameGovernor.updateDegradationPriority(priority)
        currentBudget = nextBudget
        return nextBudget
    }

    /**
     * Pure Choreographer frame gate delegating to [AdaptiveVSyncController.shouldRenderFrame].
     */
    fun shouldRenderFrame(
        frameTimeNanos: Long,
        capturingCubemap: Boolean = false,
    ): Boolean = AdaptiveVSyncController.shouldRenderFrame(
        frameTimeNanos = frameTimeNanos,
        lastRenderedFrameNanos = lastRenderedFrameNanos,
        decision = currentVSyncDecision,
        capturingCubemap = capturingCubemap,
    )

    /**
     * Computes the target `CLOCK_MONOTONIC` presentation timestamp in nanoseconds for the current
     * Choreographer frame, or returns `null` when uncapped at native refresh rate, during
     * cubemap/portrait capture, or when [frameTimeNanos] is non-positive.
     */
    fun computePresentationTimeNanos(
        frameTimeNanos: Long,
        telemetry: DisplayPowerTelemetry = appliedDisplayTelemetry ?: DisplayPowerTelemetry(),
        bypassForCapture: Boolean = false,
        decision: VSyncDecision = currentVSyncDecision,
    ): Long? = presentationPacing.computePresentationTimeNanos(
        frameTimeNanos = frameTimeNanos,
        decision = decision,
        telemetry = telemetry,
        bypassForCapture = bypassForCapture,
    )

    /** Clears the monotonic presentation pacing anchor without resetting load hysteresis. */
    fun resetPresentationPacing() {
        presentationPacing.reset()
    }

    /**
     * Synchronizes full [DisplayPowerTelemetry] and [ThermalHeadroomTier] changes, resolves the
     * active [VSyncDecision], immediately refreshes [frameGovernor] on power or thermal transitions,
     * and returns dirty flags for V-Sync, render scale, shadows, and post-processing.
     */
    fun syncDisplayTelemetry(
        telemetry: DisplayPowerTelemetry,
        vsyncMode: VSyncMode,
        frameRateCap: FrameRateCap,
        batterySaverEnabled: Boolean,
        forceSync: Boolean = false,
    ): TelemetrySyncResult {
        val telemetryChanged = telemetry != appliedDisplayTelemetry
        val batteryFlagChanged = batterySaverEnabled != appliedBatterySaverEnabled
        if (!telemetryChanged && !batteryFlagChanged && !forceSync) {
            return TelemetrySyncResult(
                preferPowerEfficiency = preferPowerEfficiency,
                decision = currentVSyncDecision,
                budget = currentBudget,
                workerConcurrencyDirty = false,
                maxBackgroundWorkers = currentMaxBackgroundWorkers,
                workerConcurrencyConstrained = appliedWorkerConcurrencyConstrained,
                thermalTier = appliedThermalTier,
                effectiveBatterySaver = effectiveBatterySaver,
            )
        }

        val previousTelemetry = appliedDisplayTelemetry
        val nextEffectiveBatterySaver = resolveEffectiveBatterySaver(batterySaverEnabled, telemetry)
        val effectiveBatterySaverChanged = nextEffectiveBatterySaver != effectiveBatterySaver
        if (effectiveBatterySaverChanged) {
            effectiveBatterySaver = nextEffectiveBatterySaver
        }
        val nextPreferPowerEfficiency = resolvePreferPowerEfficiency(
            effectiveBatterySaver = nextEffectiveBatterySaver,
            powerState = telemetry.powerState,
        )
        val preferPowerEfficiencyChanged = nextPreferPowerEfficiency != preferPowerEfficiency || previousTelemetry == null
        if (nextPreferPowerEfficiency != preferPowerEfficiency) {
            preferPowerEfficiency = nextPreferPowerEfficiency
        }
        val powerConstraintChanged =
            previousTelemetry == null ||
                batteryFlagChanged ||
                effectiveBatterySaverChanged ||
                telemetry.powerState.osPowerSaveMode != previousTelemetry.powerState.osPowerSaveMode ||
                telemetry.powerState.appBatterySaver != previousTelemetry.powerState.appBatterySaver ||
                telemetry.powerState.thermalThrottling != previousTelemetry.powerState.thermalThrottling ||
                telemetry.powerState.gameMode != previousTelemetry.powerState.gameMode
        val colorOrPowerChanged =
            powerConstraintChanged ||
                telemetry.isWideColorGamut != previousTelemetry.isWideColorGamut

        val thermalTier = telemetry.powerState.thermalTier
        val thermalTierChanged = thermalTier != appliedThermalTier
        if (thermalTierChanged) {
            appliedThermalTier = thermalTier
        }
        if (telemetryChanged) {
            appliedDisplayTelemetry = telemetry
        }
        appliedBatterySaverEnabled = batterySaverEnabled

        val decision = vsyncController.resolve(
            mode = vsyncMode,
            displayRefreshHz = telemetry.refreshRateHz,
            power = telemetry.powerState,
            userFrameRateCap = frameRateCap,
            deviceTier = currentDeviceTier,
        )
        val previousDecision = currentVSyncDecision
        val decisionChanged = decision != previousDecision || forceSync
        if (decisionChanged) {
            currentVSyncDecision = decision
            presentationPacing.onVSyncDecisionChanged(decision)
            if (decision.targetFps != previousDecision.targetFps ||
                decision.vsyncInterval != previousDecision.vsyncInterval
            ) {
                resetPresentedTimestamp()
            }
        }

        var budgetTierChanged = false
        if (thermalTierChanged || powerConstraintChanged) {
            val previousTier = currentBudget.tier
            val nextBudget = frameGovernor.recordFrameTimeNanos(
                frameDurationNanos = 0L,
                targetFps = currentVSyncDecision.targetFps,
                batterySaverEnabled = effectiveBatterySaver,
                thermalPressure = telemetry.powerState.thermalPressure,
                gpuOverloaded = vsyncController.isSteppedDownForLoad,
            )
            currentBudget = nextBudget
            budgetTierChanged = nextBudget.tier != previousTier
        }

        val nextWorkerConstrained = isWorkerConcurrencyConstrained(
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
        )
        val nextMaxBackgroundWorkers = resolveMaxBackgroundWorkers(
            deviceTier = currentDeviceTier,
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
            availableProcessors = availableProcessors,
        )
        val workerConcurrencyDirty =
            previousTelemetry == null ||
                forceSync ||
                thermalTierChanged ||
                effectiveBatterySaverChanged ||
                nextMaxBackgroundWorkers != currentMaxBackgroundWorkers ||
                nextWorkerConstrained != appliedWorkerConcurrencyConstrained
        currentMaxBackgroundWorkers = nextMaxBackgroundWorkers
        appliedWorkerConcurrencyConstrained = nextWorkerConstrained

        return TelemetrySyncResult(
            telemetryChanged = telemetryChanged,
            displayInfoDirty = telemetryChanged,
            vsyncDirty = decisionChanged,
            renderScaleDirty = thermalTierChanged || powerConstraintChanged || budgetTierChanged,
            shadowsDirty = thermalTierChanged || powerConstraintChanged || budgetTierChanged,
            postProcessingDirty = thermalTierChanged || colorOrPowerChanged || budgetTierChanged,
            budgetTierChanged = budgetTierChanged,
            preferPowerEfficiency = preferPowerEfficiency,
            preferPowerEfficiencyChanged = preferPowerEfficiencyChanged,
            decision = currentVSyncDecision,
            budget = currentBudget,
            workerConcurrencyDirty = workerConcurrencyDirty,
            maxBackgroundWorkers = nextMaxBackgroundWorkers,
            workerConcurrencyConstrained = nextWorkerConstrained,
            thermalTier = appliedThermalTier,
            effectiveBatterySaver = effectiveBatterySaver,
        )
    }

    /**
     * Records a completed rendered frame, computes [FrameCompletionResult.presentedIntervalNanos]
     * from consecutive real [frameTimeNanos] timestamps, feeds GPU/deadline health into
     * [vsyncController], computes [AdaptiveFrameGovernor.effectiveFrameDurationNanos], and updates
     * [frameGovernor].
     *
     * Pass [explicitGpuFallenBehind] on Filament (from `renderer.hasGpuFallenBehind()`); leave it
     * `null` on OpenGL ES. When [gpuTimingMode] is [GpuTimingMode.ACTIVE_GPU_EXECUTION] (e.g.
     * GLES `GL_EXT_disjoint_timer_query`), asynchronous hardware [gpuExecutionNanos] is evaluated
     * pipelined via `maxOf(safeWorkNanos + countedSwapWaitNanos, activeGpuExecutionNanos)` and
     * forwarded into [FrameCompletionResult.adpfGpuDurationNanos] across all [swapInterval] values.
     * When [gpuTimingMode] is [GpuTimingMode.SWAP_COMPLETION_WALL_TIME] (e.g. Filament swapchain
     * completion callbacks or software-GLES swap-phase wall fallback), [gpuExecutionNanos] is
     * preserved in [FrameCompletionResult.measuredGpuDurationNanos] for telemetry but excluded from
     * deadline-miss detection, governor work duration, and ADPF GPU hints so V-Sync presentation
     * wait does not inflate ADPF or trigger false misses. Only blocking [swapWaitNanos] (aliased by
     * legacy [gpuWaitNanos] when omitted) is gated by `swapInterval <= 1` so V-Sync sleep does not
     * trigger false misses.
     *
     * [presentationTimeNanos] is retained only for source compatibility and is intentionally
     * ignored for deadline detection because synthetic SurfaceFlinger presentation timestamps
     * would mask real GPU stalls.
     */
    @Suppress("UNUSED_PARAMETER")
    fun recordRenderedFrame(
        frameTimeNanos: Long,
        workNanos: Long,
        batterySaverEnabled: Boolean,
        thermalPressure: ThermalPressure,
        capturingCubemap: Boolean = false,
        explicitGpuFallenBehind: Boolean? = null,
        targetFps: Float = currentVSyncDecision.targetFps,
        gpuWaitNanos: Long = 0L,
        presentationTimeNanos: Long? = null,
        displayRefreshHz: Float = currentVSyncDecision.displayRefreshHz,
        swapInterval: Int = 1,
        gpuExecutionNanos: Long = UNMEASURED_GPU_EXECUTION_NANOS,
        swapWaitNanos: Long = gpuWaitNanos,
        telemetryGpuExecutionNanos: Long = gpuExecutionNanos,
        freshGpuExecutionNanos: Long = telemetryGpuExecutionNanos,
        isSoftwareGlRenderer: Boolean = false,
        gpuTimingMode: GpuTimingMode = GpuTimingMode.ACTIVE_GPU_EXECUTION,
    ): FrameCompletionResult {
        val safeWorkNanos = workNanos.coerceAtLeast(0L)
        val safeSwapWaitNanos = swapWaitNanos.coerceAtLeast(0L)
        val previousSwapWaitNanos: Long
        val presentedIntervalNanos = if (capturingCubemap) {
            resetPresentedTimestamp()
            previousSwapWaitNanos = 0L
            0L
        } else {
            val previousPresented = lastPresentedFrameNanos
            previousSwapWaitNanos = if (previousPresented > 0L) lastPresentedSwapWaitNanos else 0L
            lastPresentedFrameNanos = frameTimeNanos
            lastPresentedSwapWaitNanos = safeSwapWaitNanos
            if (previousPresented > 0L && frameTimeNanos > previousPresented) {
                frameTimeNanos - previousPresented
            } else {
                0L
            }
        }

        val countedSwapWaitNanos = if (!isSoftwareGlRenderer && swapInterval <= 1) safeSwapWaitNanos else 0L
        val hasMeasuredGpuExecution = gpuExecutionNanos > 0L
        val measuredGpuDurationNanos = if (freshGpuExecutionNanos > 0L) {
            freshGpuExecutionNanos
        } else {
            UNMEASURED_GPU_EXECUTION_NANOS
        }
        val hasActiveGpuExecution =
            hasMeasuredGpuExecution && gpuTimingMode == GpuTimingMode.ACTIVE_GPU_EXECUTION
        val activeGpuExecutionNanos = if (hasActiveGpuExecution) gpuExecutionNanos else 0L
        val blockingWorkNanos = safeWorkNanos + countedSwapWaitNanos
        val effectiveWorkNanos = maxOf(blockingWorkNanos, activeGpuExecutionNanos)
        val safeTargetFps = targetFps.coerceIn(24f, 144f)
        val targetIntervalNanos = (1_000_000_000.0 / safeTargetFps).toLong()
        val workDeadlineThresholdNanos = targetIntervalNanos + AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS
        val presentedDeadlineThresholdNanos = AdaptiveFrameGovernor.presentedDeadlineThresholdNanos(
            targetFps = safeTargetFps,
            displayRefreshHz = displayRefreshHz,
        )
        val adjustedPresentedIntervalNanos = if (isSoftwareGlRenderer) {
            (presentedIntervalNanos - previousSwapWaitNanos).coerceAtLeast(0L)
        } else {
            presentedIntervalNanos
        }
        val deadlineMissed =
            adjustedPresentedIntervalNanos > presentedDeadlineThresholdNanos ||
                effectiveWorkNanos > workDeadlineThresholdNanos
        val effectiveExplicitGpuFallenBehind = !isSoftwareGlRenderer && (explicitGpuFallenBehind == true)
        val backpressureActive = effectiveExplicitGpuFallenBehind || deadlineMissed
        if (!capturingCubemap) {
            if (isSoftwareGlRenderer && !deadlineMissed) {
                healthySoftwarePresentationStreak = (healthySoftwarePresentationStreak + 1)
                    .coerceAtMost(SOFTWARE_GL_PRESENTATIONS_TO_REARM_SKIP_GRACE)
                if (healthySoftwarePresentationStreak == SOFTWARE_GL_PRESENTATIONS_TO_REARM_SKIP_GRACE) {
                    softwareSkipGraceRemaining = MAX_SOFTWARE_GL_TRANSIENT_SKIP_GRACE
                }
            } else {
                healthySoftwarePresentationStreak = 0
                if (isSoftwareGlRenderer) softwareSkipGraceRemaining = 0 else resetSoftwareSkipGrace()
            }
        }

        val effectiveBatterySaver = resolveEffectiveBatterySaver(batterySaverEnabled, appliedDisplayTelemetry)
        val vsyncTransitioned = if (!effectiveBatterySaver && !capturingCubemap) {
            vsyncController.recordFrameHealth(backpressureActive)
        } else {
            false
        }

        val effectiveFrameDurationNanos = AdaptiveFrameGovernor.effectiveFrameDurationNanos(
            workNanos = safeWorkNanos,
            presentedIntervalNanos = presentedIntervalNanos,
            targetFps = targetFps,
            displayRefreshHz = displayRefreshHz,
            swapInterval = swapInterval,
            gpuExecutionNanos = gpuExecutionNanos,
            swapWaitNanos = safeSwapWaitNanos,
            isSoftwareGlRenderer = isSoftwareGlRenderer,
            excludedSwapWaitNanos = previousSwapWaitNanos,
            gpuTimingMode = gpuTimingMode,
        )

        val adpfCpuDurationNanos = safeWorkNanos
        val displayPeriodNanos = (1_000_000_000.0 / AdaptiveVSyncController.sanitizeRefreshHz(displayRefreshHz)).toLong()
        val vsyncSleepNanos = if (swapInterval > 1) (swapInterval - 1L) * displayPeriodNanos else 0L
        val healthySwapGpuNanos = if (isSoftwareGlRenderer || safeSwapWaitNanos <= 0L) {
            0L
        } else if (swapInterval <= 1) {
            safeSwapWaitNanos
        } else {
            (safeSwapWaitNanos - vsyncSleepNanos).coerceAtLeast(0L)
        }
        val isCompensatedHardwareGpu =
            !isSoftwareGlRenderer &&
                hasMeasuredGpuExecution &&
                gpuTimingMode == GpuTimingMode.COMPENSATED_SWAP_COMPLETION
        val healthyCompensatedGpuNanos = if (isCompensatedHardwareGpu) {
            AdaptiveFrameGovernor.compensatedHardwareGpuDurationNanos(
                gpuExecutionNanos = gpuExecutionNanos,
                targetFps = safeTargetFps,
                displayRefreshHz = displayRefreshHz,
                swapInterval = swapInterval,
                clampForHealthyFrame = true,
            )
        } else {
            0L
        }
        val healthyAdpfGpuNanos = if (hasActiveGpuExecution) {
            activeGpuExecutionNanos
        } else if (isCompensatedHardwareGpu) {
            maxOf(healthyCompensatedGpuNanos, healthySwapGpuNanos)
        } else {
            healthySwapGpuNanos
        }
        val adpfTotalDurationNanos = if (backpressureActive) {
            val backpressureFloorNanos = maxOf(workDeadlineThresholdNanos, (targetIntervalNanos * 5L) / 4L)
            maxOf(effectiveFrameDurationNanos, effectiveWorkNanos, backpressureFloorNanos)
        } else if (hasActiveGpuExecution) {
            maxOf(blockingWorkNanos, activeGpuExecutionNanos)
        } else if (isCompensatedHardwareGpu) {
            maxOf(safeWorkNanos + healthySwapGpuNanos, healthyCompensatedGpuNanos)
        } else {
            safeWorkNanos + healthySwapGpuNanos
        }
        val adpfGpuDurationNanos = if (backpressureActive) {
            val backpressureGpuFloorNanos = (adpfTotalDurationNanos - safeWorkNanos).coerceAtLeast(1L)
            val measuredBackpressureGpuNanos = if (hasActiveGpuExecution) {
                activeGpuExecutionNanos
            } else if (isCompensatedHardwareGpu) {
                val rawCompensatedGpuNanos = AdaptiveFrameGovernor.compensatedHardwareGpuDurationNanos(
                    gpuExecutionNanos = gpuExecutionNanos,
                    targetFps = safeTargetFps,
                    displayRefreshHz = displayRefreshHz,
                    swapInterval = swapInterval,
                    clampForHealthyFrame = false,
                )
                maxOf(rawCompensatedGpuNanos, healthySwapGpuNanos)
            } else {
                healthySwapGpuNanos
            }
            maxOf(measuredBackpressureGpuNanos, backpressureGpuFloorNanos)
        } else {
            healthyAdpfGpuNanos
        }

        val previousTier = currentBudget.tier
        val nextBudget = frameGovernor.recordFrameTimeNanos(
            frameDurationNanos = effectiveFrameDurationNanos,
            targetFps = targetFps,
            batterySaverEnabled = effectiveBatterySaver,
            thermalPressure = thermalPressure,
            gpuOverloaded = vsyncController.isSteppedDownForLoad,
            frameSkipped = false,
        )
        currentBudget = nextBudget
        val budgetTierChanged = nextBudget.tier != previousTier

        return FrameCompletionResult(
            presentedIntervalNanos = presentedIntervalNanos,
            effectiveFrameDurationNanos = effectiveFrameDurationNanos,
            adpfCpuDurationNanos = adpfCpuDurationNanos,
            adpfGpuDurationNanos = adpfGpuDurationNanos,
            adpfTotalDurationNanos = adpfTotalDurationNanos,
            measuredGpuDurationNanos = measuredGpuDurationNanos,
            deadlineMissed = deadlineMissed,
            vsyncDirty = vsyncTransitioned,
            renderScaleDirty = budgetTierChanged,
            shadowsDirty = vsyncTransitioned || budgetTierChanged,
            postProcessingDirty = vsyncTransitioned || budgetTierChanged,
            budgetTierChanged = budgetTierChanged,
            budget = nextBudget,
        )
    }

    /**
     * Records a skipped frame when the backend declines `beginFrame` due to GPU backpressure.
     *
     * When [isSoftwareGlRenderer] is `true` and [AdaptiveFrameGovernor] frame EMA is below the
     * active target interval, a bounded number of transient SwiftShader `beginFrame` skips
     * reset the presented timestamp without latching [AdaptiveVSyncController.isSteppedDownForLoad]
     * or resetting governor recovery progress. Excess skips or missed CPU deadlines still count
     * as overload, and only real healthy presentations rearm the grace.
     */
    fun recordSkippedFrame(
        batterySaverEnabled: Boolean,
        thermalPressure: ThermalPressure,
        capturingCubemap: Boolean = false,
        targetFps: Float = currentVSyncDecision.targetFps,
        workNanos: Long = 0L,
        isSoftwareGlRenderer: Boolean = false,
    ): FrameCompletionResult {
        if (capturingCubemap) {
            resetPresentedTimestamp()
        }
        val safeWorkNanos = workNanos.coerceAtLeast(0L)
        val safeTargetFps = targetFps.coerceIn(24f, 144f)
        val targetIntervalNanos = (1_000_000_000.0 / safeTargetFps).toLong()
        val deadlineThresholdNanos = targetIntervalNanos + AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS
        val adpfCpuDurationNanos = safeWorkNanos
        val adpfTotalDurationNanos = maxOf(
            safeWorkNanos,
            deadlineThresholdNanos,
            (targetIntervalNanos * 5L) / 4L,
        )
        val adpfGpuDurationNanos = (adpfTotalDurationNanos - safeWorkNanos).coerceAtLeast(1L)

        val effectiveBatterySaver = resolveEffectiveBatterySaver(batterySaverEnabled, appliedDisplayTelemetry)
        val targetFrameMs = 1_000f / safeTargetFps
        val softwareSkipGraceActive = isSoftwareGlRenderer &&
            !capturingCubemap &&
            softwareSkipGraceRemaining > 0 &&
            safeWorkNanos <= deadlineThresholdNanos &&
            currentBudget.emaFrameTimeMs < targetFrameMs
        if (isSoftwareGlRenderer && !capturingCubemap) {
            healthySoftwarePresentationStreak = 0
            softwareSkipGraceRemaining = if (softwareSkipGraceActive) softwareSkipGraceRemaining - 1 else 0
        }
        if (softwareSkipGraceActive) {
            resetPresentedTimestamp()
        }
        val vsyncTransitioned = if (!effectiveBatterySaver && !capturingCubemap && !softwareSkipGraceActive) {
            vsyncController.recordFrameHealth(true)
        } else {
            false
        }
        val previousTier = currentBudget.tier
        val nextBudget = frameGovernor.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = targetFps,
            batterySaverEnabled = effectiveBatterySaver,
            thermalPressure = thermalPressure,
            gpuOverloaded = vsyncController.isSteppedDownForLoad,
            frameSkipped = !capturingCubemap && !softwareSkipGraceActive,
        )
        currentBudget = nextBudget
        val budgetTierChanged = nextBudget.tier != previousTier

        return FrameCompletionResult(
            presentedIntervalNanos = 0L,
            effectiveFrameDurationNanos = 0L,
            adpfCpuDurationNanos = adpfCpuDurationNanos,
            adpfGpuDurationNanos = adpfGpuDurationNanos,
            adpfTotalDurationNanos = adpfTotalDurationNanos,
            deadlineMissed = !softwareSkipGraceActive,
            vsyncDirty = vsyncTransitioned,
            renderScaleDirty = budgetTierChanged,
            shadowsDirty = vsyncTransitioned || budgetTierChanged,
            postProcessingDirty = vsyncTransitioned || budgetTierChanged,
            budgetTierChanged = budgetTierChanged,
            budget = nextBudget,
            measuredGpuDurationNanos = UNMEASURED_GPU_EXECUTION_NANOS,
        )
    }

    /**
     * Resets presentation timestamps and/or load hysteresis on lifecycle boundaries (`start()`,
     * `stop()`, surface loss, EGL context loss, or V-Sync mode changes).
     *
     * Returns `true` if [vsyncController] was previously stepped down for load and was cleared.
     */
    fun resetOnLifecycleTransition(
        resetRenderedTimestamp: Boolean = true,
        resetLoadState: Boolean = true,
    ): Boolean {
        if (resetRenderedTimestamp) {
            lastRenderedFrameNanos = 0L
        }
        resetPresentedTimestamp()
        resetSoftwareSkipGrace()
        return if (resetLoadState) {
            resetLoadState()
        } else {
            false
        }
    }

    /** Clears [lastPresentedFrameNanos], tracked prior swap wait, and presentation pacing anchor (e.g., on surface resize, missing swapchain, or cubemap override). */
    fun resetPresentedTimestamp() {
        lastPresentedFrameNanos = 0L
        lastPresentedSwapWaitNanos = 0L
        presentationPacing.reset()
    }

    private fun resetSoftwareSkipGrace() {
        softwareSkipGraceRemaining = MAX_SOFTWARE_GL_TRANSIENT_SKIP_GRACE
        healthySoftwarePresentationStreak = 0
    }

    /** Clears [vsyncController] load hysteresis and returns whether it was stepped down prior to reset. */
    fun resetLoadState(): Boolean {
        val wasSteppedDown = vsyncController.isSteppedDownForLoad
        vsyncController.resetLoadState()
        return wasSteppedDown
    }

    private fun resolveEffectiveBatterySaver(
        batterySaverEnabled: Boolean,
        telemetry: DisplayPowerTelemetry?,
    ): Boolean = Companion.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaverEnabled,
        telemetry = telemetry,
    )

    companion object {
        private const val MAX_SOFTWARE_GL_TRANSIENT_SKIP_GRACE = 2
        private const val SOFTWARE_GL_PRESENTATIONS_TO_REARM_SKIP_GRACE = 4

        /** Minimum active background workers allowed for any asset worker pool. */
        const val MIN_BACKGROUND_WORKERS: Int = 1

        /** Maximum active background workers allowed for any asset worker pool. */
        const val MAX_BACKGROUND_WORKERS: Int = 4

        /** Sentinel indicating hardware GPU execution time was not measured for this frame. */
        const val UNMEASURED_GPU_EXECUTION_NANOS: Long = AdaptiveFrameGovernor.UNMEASURED_GPU_EXECUTION_NANOS

        /**
         * Returns `true` when thermal pressure or effective Battery Saver constrains background
         * worker concurrency below the unconstrained [DeviceTier] ceiling.
         */
        fun isWorkerConcurrencyConstrained(
            thermalTier: ThermalHeadroomTier,
            effectiveBatterySaver: Boolean,
        ): Boolean = effectiveBatterySaver || thermalTier != ThermalHeadroomTier.NORMAL

        /**
         * Compute the baseline unconstrained background worker count for [deviceTier] and
         * [availableProcessors].
         *
         * - [DeviceTier.CONSTRAINED]: 1 worker
         * - [DeviceTier.STANDARD]: `minOf(2, maxOf(1, processors / 2))`
         * - [DeviceTier.HIGH_END]: `(processors / 2).coerceIn(2, 4)`
         */
        fun workerCountForDeviceTier(
            deviceTier: DeviceTier,
            availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
        ): Int {
            val processors = availableProcessors.coerceAtLeast(1)
            return when (deviceTier) {
                DeviceTier.CONSTRAINED -> MIN_BACKGROUND_WORKERS
                DeviceTier.STANDARD -> minOf(2, maxOf(MIN_BACKGROUND_WORKERS, processors / 2))
                DeviceTier.HIGH_END -> (processors / 2).coerceIn(2, MAX_BACKGROUND_WORKERS)
            }
        }

        /**
         * Compute the shared target background worker concurrency limit from [deviceTier],
         * [thermalTier], [effectiveBatterySaver], and [availableProcessors].
         *
         * - [ThermalHeadroomTier.THROTTLED] or [effectiveBatterySaver]: clamped to `1`
         * - [ThermalHeadroomTier.PRE_THROTTLE] (Battery Saver off): half the baseline tier count,
         *   rounded down, minimum `1`
         * - [ThermalHeadroomTier.NORMAL] (Battery Saver off): baseline tier count
         */
        fun resolveMaxBackgroundWorkers(
            deviceTier: DeviceTier,
            thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
            effectiveBatterySaver: Boolean = false,
            availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
        ): Int {
            if (effectiveBatterySaver || thermalTier == ThermalHeadroomTier.THROTTLED) {
                return MIN_BACKGROUND_WORKERS
            }
            val baseWorkers = workerCountForDeviceTier(
                deviceTier = deviceTier,
                availableProcessors = availableProcessors,
            )
            return when (thermalTier) {
                ThermalHeadroomTier.NORMAL -> baseWorkers
                ThermalHeadroomTier.PRE_THROTTLE -> (baseWorkers / 2).coerceAtLeast(MIN_BACKGROUND_WORKERS)
                ThermalHeadroomTier.THROTTLED -> MIN_BACKGROUND_WORKERS
            }
        }

        /**
         * Deterministically resolves whether Battery Saver gating is effectively active across
         * the in-app toggle, OS Power Save Mode, mirrored [DevicePowerState.appBatterySaver], and
         * Android Game Mode Battery (`GAME_MODE_BATTERY`) for both renderers and Compose UI panels.
         */
        fun resolveEffectiveBatterySaver(
            batterySaverEnabled: Boolean,
            powerState: DevicePowerState?,
        ): Boolean = powerState?.isEffectiveBatterySaver(batterySaverEnabled) ?: batterySaverEnabled

        /**
         * Convenience overload resolving effective Battery Saver from [DisplayPowerTelemetry].
         */
        fun resolveEffectiveBatterySaver(
            batterySaverEnabled: Boolean,
            telemetry: DisplayPowerTelemetry?,
        ): Boolean = resolveEffectiveBatterySaver(
            batterySaverEnabled = batterySaverEnabled,
            powerState = telemetry?.powerState,
        )

        /**
         * Deterministically resolves whether ADPF should prefer power efficiency (API 35+) from
         * Battery Saver, Android Game Mode Battery, Picture-in-Picture, and thermal pressure.
         */
        fun resolvePreferPowerEfficiency(
            effectiveBatterySaver: Boolean,
            powerState: DevicePowerState,
            pictureInPictureMode: Boolean = false,
        ): Boolean = powerState.isEffectiveBatterySaver(effectiveBatterySaver) ||
            powerState.inPictureInPicture ||
            pictureInPictureMode ||
            powerState.thermalPressure != ThermalPressure.NONE

        /**
         * Resolves the independent thermal / Battery Saver texture concurrency ceiling for
         * [TextureFetcher], or `null` when thermal headroom is [ThermalHeadroomTier.NORMAL] and
         * [effectiveBatterySaver] is `false` so baseline tier limits apply unconstrained.
         *
         * - [ThermalHeadroomTier.THROTTLED] or [effectiveBatterySaver]: single world/avatar/preload
         *   decode and HTTP preload permits, 2 total HTTP permits
         * - [ThermalHeadroomTier.PRE_THROTTLE] (Battery Saver off): 1 world decode, 2 avatar decode,
         *   1 preload HTTP/decode, 4 total HTTP permits
         * - [ThermalHeadroomTier.NORMAL] (Battery Saver off): `null` (unconstrained)
         */
        fun resolveTextureConcurrencyCeiling(
            thermalTier: ThermalHeadroomTier,
            effectiveBatterySaver: Boolean,
        ): TextureConcurrencyLimits? = when {
            effectiveBatterySaver || thermalTier == ThermalHeadroomTier.THROTTLED -> TextureConcurrencyLimits(
                maxConcurrent = 1,
                maxAvatarConcurrent = 1,
                maxPreloadConcurrent = 1,
                maxHttpConcurrent = 2,
                maxPreloadDecodeConcurrent = 1,
            )

            thermalTier == ThermalHeadroomTier.PRE_THROTTLE -> TextureConcurrencyLimits(
                maxConcurrent = 1,
                maxAvatarConcurrent = 2,
                maxPreloadConcurrent = 1,
                maxHttpConcurrent = 4,
                maxPreloadDecodeConcurrent = 1,
            )

            else -> null
        }

        /**
         * Propagates a dirty worker concurrency update from [TelemetrySyncResult] or
         * [DeviceTierUpdateResult] to [sharedPool], (on Filament) [geometryWorker], and
         * [textureFetcher].
         */
        fun applyWorkerConcurrencyUpdate(
            dirty: Boolean,
            maxBackgroundWorkers: Int,
            powerConstrained: Boolean,
            sharedPool: SharedRenderResourcePool,
            geometryWorker: BackgroundGeometryWorker? = null,
            textureFetcher: TextureFetcher? = null,
            thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
            effectiveBatterySaver: Boolean = false,
        ) {
            if (!dirty) return
            sharedPool.updateWorkerConcurrency(
                maxWorkers = maxBackgroundWorkers,
                powerConstrained = powerConstrained,
            )
            geometryWorker?.updateWorkerCount(maxBackgroundWorkers)
            textureFetcher?.updateThermalConcurrencyCeiling(
                resolveTextureConcurrencyCeiling(
                    thermalTier = thermalTier,
                    effectiveBatterySaver = effectiveBatterySaver,
                ),
            )
        }
    }
}

/**
 * Shared simulation clock and automatic-unfreeze policy used by both Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`) backends to implement
 * Firestorm / Official Second Life Viewer Freeze Frame parity.
 *
 * When [frozen] is `true`, [elapsedSeconds] and [envTimeSeconds] remain constant
 * and [advance] returns `0f` so local avatars, Animesh, flexi prims, texture
 * animations, water surfaces, weather, and particles stay paused while camera
 * controls, EEP sky/sun adjustments, shadows, and post-processing remain live.
 */
class FreezeFrameClock {
    var elapsedSeconds: Float = 0f
        private set

    var envTimeSeconds: Float = 0f
        private set

    private var wasFrozen: Boolean = false

    /**
     * Advance simulation clocks by [dtSeconds] when [frozen] is `false`.
     * Returns the effective simulation delta (`0f` while frozen).
     */
    fun advance(dtSeconds: Float, frozen: Boolean): Float {
        if (frozen) {
            wasFrozen = true
            return 0f
        }
        val clampedDt = if (dtSeconds.isFinite() && dtSeconds > 0f) dtSeconds else 0f
        elapsedSeconds += clampedDt
        envTimeSeconds += clampedDt
        return clampedDt
    }

    /**
     * Returns `true` exactly once when transitioning from frozen (`true`) back to
     * running (`false`), signalling the renderer to force a clean scene resync for
     * network updates accumulated while frozen.
     */
    fun consumeResumeEdge(frozen: Boolean): Boolean {
        if (frozen) {
            wasFrozen = true
            return false
        }
        if (wasFrozen) {
            wasFrozen = false
            return true
        }
        return false
    }

    companion object {
        /**
         * Returns `true` when an active Freeze Frame session must be automatically
         * cleared so the user is never stranded in a paused scene.
         */
        fun shouldAutoUnfreeze(
            regionChanged: Boolean = false,
            videoRecordingStarting: Boolean = false,
            teleportActive: Boolean = false,
            sessionDisconnected: Boolean = false,
        ): Boolean = regionChanged || videoRecordingStarting || teleportActive || sessionDisconnected
    }
}
