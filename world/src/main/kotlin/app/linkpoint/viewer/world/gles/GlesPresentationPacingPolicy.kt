package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.RenderPerformanceHintController
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.VSyncDecision
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlin.math.abs

/**
 * Pure-JVM presentation timestamp pacing and swap-interval fallback policy for OpenGL ES
 * renderers ([GlesWorldRenderer] and [GlesPlanetRenderer]).
 *
 * Computes monotonic `CLOCK_MONOTONIC` presentation timestamps for `EGL_ANDROID_presentation_time`
 * anchored to the previous target timestamp plus the target frame period, eliminating VSync
 * boundary judder for both integer-divisor (30 FPS) and non-divisor (24 FPS, 45 FPS) caps
 * across Android 10 (API 29) and newer hardware.
 */
class GlesPresentationPacingPolicy {
    var lastTargetPresentationNanos: Long = 0L
        private set

    var lastTargetFps: Float = 0f
        private set

    /**
     * Computes the target `CLOCK_MONOTONIC` presentation timestamp in nanoseconds for the current
     * Choreographer frame, or returns `null` when running uncapped at native refresh rate, during
     * cubemap capture, or when [frameTimeNanos] is non-positive.
     */
    fun computePresentationTimeNanos(
        frameTimeNanos: Long,
        decision: VSyncDecision,
        telemetry: DisplayPowerTelemetry,
        capturingCubemap: Boolean = false,
    ): Long? {
        if (frameTimeNanos <= 0L || !shouldPacePresentation(decision, capturingCubemap)) {
            reset()
            return null
        }

        val targetFps = decision.targetFps.coerceAtLeast(1f)
        val targetPeriodNanos = targetFramePeriodNanos(targetFps)
        val nominalPresentNanos = frameTimeNanos + presentationLeadNanos(telemetry)

        val targetChanged = lastTargetPresentationNanos <= 0L || abs(targetFps - lastTargetFps) > TARGET_FPS_CHANGE_EPSILON
        val targetPresentationNanos = if (targetChanged) {
            nominalPresentNanos
        } else {
            val anchoredNanos = lastTargetPresentationNanos + targetPeriodNanos
            val driftNanos = anchoredNanos - nominalPresentNanos
            if (abs(driftNanos) > targetPeriodNanos) {
                nominalPresentNanos
            } else {
                anchoredNanos
            }
        }

        lastTargetPresentationNanos = targetPresentationNanos
        lastTargetFps = targetFps
        return targetPresentationNanos
    }

    /**
     * Resets the pacing anchor whenever [decision] changes target cadence or disables pacing.
     */
    fun onVSyncDecisionChanged(decision: VSyncDecision) {
        if (!shouldPacePresentation(decision) || abs(decision.targetFps - lastTargetFps) > TARGET_FPS_CHANGE_EPSILON) {
            reset()
        }
    }

    /** Clears the monotonic pacing anchor (on surface lifecycle transitions, stop, or `EGL_CONTEXT_LOST`). */
    fun reset() {
        lastTargetPresentationNanos = 0L
        lastTargetFps = 0f
    }

    companion object {
        const val EGL_ANDROID_PRESENTATION_TIME: String = "EGL_ANDROID_presentation_time"
        const val ONE_SECOND_NANOS: Long = 1_000_000_000L
        const val TARGET_FPS_EPSILON: Float = 0.5f
        private const val TARGET_FPS_CHANGE_EPSILON: Float = 0.01f

        /**
         * Pure-JVM parser checking whether [eglExtensions] (from `EGL14.eglQueryString`) advertises
         * the exact `EGL_ANDROID_presentation_time` extension token.
         */
        fun supportsPresentationTime(eglExtensions: String?): Boolean = eglExtensions
            ?.split(' ', '\t', '\n', '\r')
            ?.any { it == EGL_ANDROID_PRESENTATION_TIME } == true

        /**
         * Returns `true` only when [decision] requires frame-rate pacing below native refresh rate
         * and cubemap capture is inactive. Native refresh-rate and uncapped `LOW_LATENCY` paths
         * return `false` to avoid adding any presentation latency.
         */
        fun shouldPacePresentation(
            decision: VSyncDecision,
            capturingCubemap: Boolean = false,
        ): Boolean {
            if (capturingCubemap || decision.targetFps <= 0f) return false
            return decision.vsyncInterval > 1 || decision.targetFps + TARGET_FPS_EPSILON < decision.displayRefreshHz
        }

        /**
         * Resolves the EGL swap interval to apply via `EGL14.eglSwapInterval`.
         *
         * When `EGL_ANDROID_presentation_time` is supported, keeps swap interval at `1` so
         * SurfaceFlinger presentation timestamps govern pacing without double-waiting. When the
         * extension is unavailable, forwards `decision.vsyncInterval.coerceAtLeast(1)`.
         */
        fun resolveFallbackSwapInterval(
            decision: VSyncDecision,
            supportsPresentationTime: Boolean,
        ): Int = if (supportsPresentationTime) {
            1
        } else {
            decision.vsyncInterval.coerceAtLeast(1)
        }

        fun targetFramePeriodNanos(targetFps: Float): Long {
            val safeFps = targetFps.coerceIn(1f, AdaptiveVSyncController.MAX_REFRESH_HZ)
            return (ONE_SECOND_NANOS.toDouble() / safeFps).toLong().coerceAtLeast(1L)
        }

        fun presentationLeadNanos(telemetry: DisplayPowerTelemetry): Long {
            val refreshHz = AdaptiveVSyncController.sanitizeRefreshHz(telemetry.refreshRateHz)
            val refreshPeriodNs = (ONE_SECOND_NANOS.toDouble() / refreshHz).toLong().coerceAtLeast(1L)
            val rawDeadlineNs = telemetry.presentationDeadlineNanos
            val sanitizedDeadlineNs = if (rawDeadlineNs > 0L) rawDeadlineNs else refreshPeriodNs
            val sanitizedVsyncOffsetNs = telemetry.appVsyncOffsetNanos.coerceIn(0L, refreshPeriodNs)
            val leadNs = sanitizedDeadlineNs - sanitizedVsyncOffsetNs
            return leadNs.coerceIn(refreshPeriodNs / 2L, refreshPeriodNs * 3L)
        }
    }
}

/**
 * Records a completed GLES frame in [framePacing], forwards timing/resource metrics to
 * [frameTelemetry], and reports actual CPU/GPU work durations to ADPF via
 * [performanceHintController].
 */
internal fun reportGlesFramePacingAndAdpf(
    framePacing: SharedFramePacingCoordinator,
    frameTelemetry: FramePacingTelemetry,
    performanceHintController: RenderPerformanceHintController,
    frameTimeNanos: Long,
    workStartNanos: Long,
    workNanos: Long,
    swapWaitNanos: Long,
    measuredGpuExecutionNanos: Long,
    telemetryGpuExecutionNanos: Long = measuredGpuExecutionNanos,
    batterySaverEnabled: Boolean,
    telemetry: DisplayPowerTelemetry,
    capturingCubemap: Boolean,
    decision: VSyncDecision,
    appliedSwapInterval: Int,
    syncNanos: Long,
    avatarSkinNanos: Long,
    uiNanos: Long,
    drawCalls: Int,
    triangleCount: Int,
    textureBytes: Long,
    geometryBytes: Long,
    shadowBufferBytes: Long,
    freshGpuExecutionNanos: Long = telemetryGpuExecutionNanos,
    isSoftwareGlRenderer: Boolean = false,
    drainedGpuDurationsNanos: LongArray? = null,
    drainedGpuDurationCount: Int = 0,
    gpuTelemetryAlreadyRecorded: Boolean = false,
): SharedFramePacingCoordinator.FrameCompletionResult {
    val frameResult = framePacing.recordRenderedFrame(
        frameTimeNanos = frameTimeNanos,
        workNanos = workNanos,
        batterySaverEnabled = batterySaverEnabled,
        thermalPressure = telemetry.powerState.thermalPressure,
        capturingCubemap = capturingCubemap,
        targetFps = decision.targetFps,
        displayRefreshHz = decision.displayRefreshHz,
        swapInterval = appliedSwapInterval.coerceAtLeast(1),
        gpuExecutionNanos = measuredGpuExecutionNanos,
        swapWaitNanos = swapWaitNanos,
        telemetryGpuExecutionNanos = telemetryGpuExecutionNanos,
        freshGpuExecutionNanos = freshGpuExecutionNanos,
        isSoftwareGlRenderer = isSoftwareGlRenderer,
        gpuTimingMode = app.linkpoint.viewer.world.shared.GpuTimingMode.ACTIVE_GPU_EXECUTION,
    )
    frameTelemetry.recordRenderLoopFrame(
        frameDurationNanos = frameResult.effectiveFrameDurationNanos,
        deadlineMissed = frameResult.deadlineMissed,
        syncNanos = syncNanos,
        avatarSkinNanos = avatarSkinNanos,
        uiNanos = uiNanos,
        swapNanos = swapWaitNanos,
        drawCalls = drawCalls,
        triangleCount = triangleCount,
        textureBytes = textureBytes,
        geometryBytes = geometryBytes,
        shadowBufferBytes = shadowBufferBytes,
        cpuWorkNanos = frameResult.adpfCpuDurationNanos,
        gpuWaitNanos = if (gpuTelemetryAlreadyRecorded || (drainedGpuDurationsNanos != null && drainedGpuDurationCount > 0)) {
            FramePacingTelemetry.UNMEASURED_DURATION_NS
        } else {
            frameResult.measuredGpuDurationNanos
        },
        gpuSamplesNanos = if (gpuTelemetryAlreadyRecorded) null else drainedGpuDurationsNanos,
        gpuSampleCount = if (gpuTelemetryAlreadyRecorded) 0 else drainedGpuDurationCount,
    )
    performanceHintController.reportActualWorkDuration(
        totalDurationNanos = frameResult.adpfTotalDurationNanos,
        cpuDurationNanos = frameResult.adpfCpuDurationNanos,
        gpuDurationNanos = frameResult.adpfGpuDurationNanos,
        workPeriodStartTimestampNanos = workStartNanos,
        targetFps = decision.targetFps,
    )
    return frameResult
}

/**
 * Records a skipped frame across [framePacing], [frameTelemetry], and [performanceHintController]
 * when an OpenGL ES window surface operation (`makeCurrentWindowStatus` or `swapBuffersStatus`)
 * returns [GlesEglStatus.SURFACE_ERROR] or [GlesEglStatus.NOT_READY], keeping OpenGL ES pacing,
 * adaptive governor, jank accounting, and ADPF reporting in parity with Filament's skipped
 * `beginFrame` path.
 *
 * Returns the resulting [SharedFramePacingCoordinator.FrameCompletionResult] so callers can
 * reconcile governor dirty flags (`vsyncDirty`, `renderScaleDirty`, `budgetTierChanged`), or
 * `null` for non-error statuses.
 */
internal fun recordGlesSurfaceErrorSkippedFrame(
    status: GlesEglStatus,
    framePacing: SharedFramePacingCoordinator,
    frameTelemetry: FramePacingTelemetry,
    performanceHintController: RenderPerformanceHintController,
    batterySaverEnabled: Boolean,
    thermalPressure: ThermalPressure,
    capturingCubemap: Boolean,
    targetFps: Float,
    workStartNanos: Long,
    workNanos: Long = 0L,
): SharedFramePacingCoordinator.FrameCompletionResult? {
    if (status != GlesEglStatus.SURFACE_ERROR && status != GlesEglStatus.NOT_READY) {
        return null
    }
    val safeWorkNanos = workNanos.coerceAtLeast(0L)
    val frameResult = framePacing.recordSkippedFrame(
        batterySaverEnabled = batterySaverEnabled,
        thermalPressure = thermalPressure,
        capturingCubemap = capturingCubemap,
        targetFps = targetFps,
        workNanos = safeWorkNanos,
    )
    val safeFps = if (targetFps.isFinite()) targetFps.coerceIn(24f, 144f) else 60f
    val targetFrameIntervalNanos = (1_000_000_000.0 / safeFps).toLong()
    frameTelemetry.recordSkippedFrame(
        targetFrameIntervalNanos = targetFrameIntervalNanos,
        workNanos = safeWorkNanos,
    )
    performanceHintController.reportActualWorkDuration(
        totalDurationNanos = frameResult.adpfTotalDurationNanos,
        cpuDurationNanos = frameResult.adpfCpuDurationNanos,
        gpuDurationNanos = frameResult.adpfGpuDurationNanos,
        workPeriodStartTimestampNanos = workStartNanos,
        targetFps = targetFps,
    )
    return frameResult
}

/**
 * Records a skipped frame in [FramePacingTelemetry] when an OpenGL ES window surface operation
 * (`makeCurrentWindowStatus` or `swapBuffersStatus`) returns [GlesEglStatus.SURFACE_ERROR] or
 * [GlesEglStatus.NOT_READY], keeping OpenGL ES jank accounting in parity with Filament's skipped
 * `beginFrame` path.
 *
 * Returns `true` when a skipped frame was recorded.
 */
internal fun recordGlesSurfaceErrorSkippedFrame(
    status: GlesEglStatus,
    frameTelemetry: FramePacingTelemetry,
    targetFps: Float,
    workNanos: Long = 0L,
): Boolean {
    if (status != GlesEglStatus.SURFACE_ERROR && status != GlesEglStatus.NOT_READY) {
        return false
    }
    val safeFps = if (targetFps.isFinite()) targetFps.coerceIn(24f, 144f) else 60f
    val targetFrameIntervalNanos = (1_000_000_000.0 / safeFps).toLong()
    frameTelemetry.recordSkippedFrame(
        targetFrameIntervalNanos = targetFrameIntervalNanos,
        workNanos = workNanos,
    )
    return true
}
