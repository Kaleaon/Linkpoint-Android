package app.linkpoint.viewer.world.shared

import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.VSyncDecision
import kotlin.math.abs

/**
 * Pure-JVM monotonic `CLOCK_MONOTONIC` presentation timestamp pacing policy shared by both
 * Filament (`Renderer.setPresentationTime`) and OpenGL ES (`EGL_ANDROID_presentation_time`)
 * renderers.
 *
 * Anchors each target presentation timestamp to the previous target timestamp plus the target
 * frame period, eliminating SurfaceFlinger latching judder for both integer-divisor (30 FPS,
 * 60 FPS) and non-divisor (24 FPS, 45 FPS) caps on 60/90/120 Hz displays while bypassing
 * scheduling on uncapped native-refresh and capture passes.
 */
class PresentationPacingPolicy {
    var lastTargetPresentationNanos: Long = 0L
        private set

    var lastTargetFps: Float = 0f
        private set

    /**
     * Computes the target `CLOCK_MONOTONIC` presentation timestamp in nanoseconds for the current
     * Choreographer frame, or returns `null` when running uncapped at native refresh rate, during
     * cubemap/portrait capture, or when [frameTimeNanos] is non-positive.
     */
    fun computePresentationTimeNanos(
        frameTimeNanos: Long,
        decision: VSyncDecision,
        telemetry: DisplayPowerTelemetry,
        bypassForCapture: Boolean = false,
    ): Long? {
        if (frameTimeNanos <= 0L || !shouldPacePresentation(decision, bypassForCapture)) {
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

    /**
     * Resets the pacing anchor when an on-demand renderer wakes from an idle gap or when the next
     * anchored timestamp would fall at or before [frameTimeNanos].
     */
    fun resetIfIdleGap(
        frameTimeNanos: Long,
        lastRenderedFrameNanos: Long,
        decision: VSyncDecision,
    ): Boolean {
        if (lastTargetPresentationNanos <= 0L) return false
        val targetPeriodNanos = targetFramePeriodNanos(decision.targetFps)
        val stalePastAnchor = frameTimeNanos > 0L && (lastTargetPresentationNanos + targetPeriodNanos) <= frameTimeNanos
        if (stalePastAnchor || isIdleGap(frameTimeNanos, lastRenderedFrameNanos, decision)) {
            reset()
            return true
        }
        return false
    }

    /** Clears the monotonic pacing anchor (on surface lifecycle transitions, pause/stop, or context loss). */
    fun reset() {
        lastTargetPresentationNanos = 0L
        lastTargetFps = 0f
    }

    companion object {
        const val ONE_SECOND_NANOS: Long = 1_000_000_000L
        const val TARGET_FPS_EPSILON: Float = 0.5f
        private const val TARGET_FPS_CHANGE_EPSILON: Float = 0.01f

        /**
         * Returns `true` only when [decision] requires frame-rate pacing below native refresh rate
         * and capture bypass is inactive. Native refresh-rate and uncapped `LOW_LATENCY` paths
         * return `false` to avoid adding any presentation latency.
         */
        fun shouldPacePresentation(
            decision: VSyncDecision,
            bypassForCapture: Boolean = false,
        ): Boolean {
            if (bypassForCapture || decision.targetFps <= 0f) return false
            return decision.vsyncInterval > 1 || decision.targetFps + TARGET_FPS_EPSILON < decision.displayRefreshHz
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

        /**
         * Returns `true` when the elapsed time since [lastRenderedFrameNanos] exceeds continuous
         * cadence bounds for [decision], indicating an on-demand idle gap that must re-anchor.
         */
        fun isIdleGap(
            frameTimeNanos: Long,
            lastRenderedFrameNanos: Long,
            decision: VSyncDecision,
        ): Boolean {
            if (lastRenderedFrameNanos <= 0L || frameTimeNanos <= lastRenderedFrameNanos) return false
            val targetPeriodNanos = targetFramePeriodNanos(decision.targetFps)
            val refreshHz = AdaptiveVSyncController.sanitizeRefreshHz(decision.displayRefreshHz)
            val refreshPeriodNanos = (ONE_SECOND_NANOS.toDouble() / refreshHz).toLong().coerceAtLeast(1L)
            val idleThresholdNanos = maxOf(
                targetPeriodNanos + (targetPeriodNanos / 2L),
                targetPeriodNanos + refreshPeriodNanos + AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS,
            )
            return (frameTimeNanos - lastRenderedFrameNanos) > idleThresholdNanos
        }
    }
}
