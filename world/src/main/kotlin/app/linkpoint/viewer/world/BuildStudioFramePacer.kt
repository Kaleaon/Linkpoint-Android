package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.PresentationPacingPolicy

/**
 * Pure-Kotlin on-demand frame scheduler with pause/resume battery discipline for
 * [OfflineBuildStudioRenderer].
 */
internal class BuildStudioFramePacer(
    capTo30Fps: Boolean,
    private val scheduleFrame: () -> Unit,
    private val cancelFrame: () -> Unit,
    initialVSyncDecision: VSyncDecision = defaultVSyncDecision(capTo30Fps),
    val presentationPacing: PresentationPacingPolicy = PresentationPacingPolicy(),
) {
    @Volatile
    var capTo30Fps: Boolean = capTo30Fps
        private set

    @Volatile
    var vsyncDecision: VSyncDecision = initialVSyncDecision
        private set

    @Volatile
    var isFrameDirty: Boolean = true
        private set

    @Volatile
    var continuousAnimationActive: Boolean = false
        private set

    @Volatile
    var isFrameScheduled: Boolean = false
        private set

    @Volatile
    var isPaused: Boolean = false
        private set

    @Volatile
    var hasRenderedFrame: Boolean = false
        private set

    var lastRenderedFrameNanos: Long = 0L
        private set

    fun updateCapTo30Fps(capTo30Fps: Boolean) {
        this.capTo30Fps = capTo30Fps
        val decision = defaultVSyncDecision(capTo30Fps)
        this.vsyncDecision = decision
        presentationPacing.onVSyncDecisionChanged(decision)
    }

    fun updateVSyncDecision(decision: VSyncDecision) {
        this.vsyncDecision = decision
        this.capTo30Fps = decision.targetFps <= 30.5f
        presentationPacing.onVSyncDecisionChanged(decision)
    }

    fun computePresentationTimeNanos(
        frameTimeNanos: Long,
        telemetry: DisplayPowerTelemetry,
        bypassForCapture: Boolean = false,
    ): Long? = presentationPacing.computePresentationTimeNanos(
        frameTimeNanos = frameTimeNanos,
        decision = vsyncDecision,
        telemetry = telemetry,
        bypassForCapture = bypassForCapture,
    )

    fun resetPresentationPacing() {
        presentationPacing.reset()
    }

    fun setPaused(paused: Boolean, started: Boolean, destroyed: Boolean) {
        if (isPaused == paused) return
        isPaused = paused
        if (paused) {
            isFrameScheduled = false
            presentationPacing.reset()
            cancelFrame()
        } else {
            requestFrameIfDirty(started = started, destroyed = destroyed)
        }
    }

    fun setContinuousAnimation(active: Boolean, started: Boolean, destroyed: Boolean) {
        if (destroyed) {
            continuousAnimationActive = false
            return
        }
        if (continuousAnimationActive == active) return
        continuousAnimationActive = active
        if (active) {
            requestFrameIfDirty(started = started, destroyed = destroyed)
        }
    }

    fun markDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed) return
        isFrameDirty = true
        requestFrameIfDirty(started = started, destroyed = destroyed)
    }

    fun requestFrameIfDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed || !started || isPaused || (!isFrameDirty && !continuousAnimationActive) || isFrameScheduled) return
        isFrameScheduled = true
        scheduleFrame()
    }

    fun onDoFrame(
        frameTimeNanos: Long,
        started: Boolean,
        destroyed: Boolean,
        hasSurface: Boolean,
        onSkippedFrame: (frameTimeNanos: Long, reason: FilamentSkipFrameReason) -> Unit = { _, _ -> },
        renderFrame: () -> Boolean,
    ): Boolean {
        isFrameScheduled = false
        if (destroyed || !started || isPaused || (!isFrameDirty && !continuousAnimationActive) || !hasSurface) {
            presentationPacing.reset()
            return false
        }
        if (!AdaptiveVSyncController.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                decision = vsyncDecision,
            )
        ) {
            onSkippedFrame(frameTimeNanos, FilamentSkipFrameReason.RATE_CAP_OR_DUPLICATE_VSYNC)
            isFrameScheduled = true
            scheduleFrame()
            return false
        }
        val _ = presentationPacing.resetIfIdleGap(
            frameTimeNanos = frameTimeNanos,
            lastRenderedFrameNanos = lastRenderedFrameNanos,
            decision = vsyncDecision,
        )

        isFrameDirty = false
        val rendered = renderFrame()
        if (rendered) {
            lastRenderedFrameNanos = frameTimeNanos
            hasRenderedFrame = true
            if ((isFrameDirty || continuousAnimationActive) && started && !destroyed && !isPaused && !isFrameScheduled) {
                isFrameScheduled = true
                scheduleFrame()
            }
            return true
        }

        onSkippedFrame(frameTimeNanos, FilamentSkipFrameReason.BEGIN_FRAME_BACKOFF)
        isFrameDirty = true
        if (started && !destroyed && !isPaused && !isFrameScheduled) {
            isFrameScheduled = true
            scheduleFrame()
        }
        return false
    }

    fun cancelAll() {
        isFrameScheduled = false
        continuousAnimationActive = false
        presentationPacing.reset()
        cancelFrame()
    }

    companion object {
        private fun defaultVSyncDecision(capTo30Fps: Boolean): VSyncDecision = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
            power = DevicePowerState(appBatterySaver = capTo30Fps),
            userFrameRateCap = if (capTo30Fps) FrameRateCap.FPS_30 else FrameRateCap.AUTO,
        )
    }
}
