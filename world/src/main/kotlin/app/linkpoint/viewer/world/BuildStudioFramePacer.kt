package app.linkpoint.viewer.world

/**
 * Pure-Kotlin on-demand frame scheduler with pause/resume battery discipline for
 * [OfflineBuildStudioRenderer].
 */
internal class BuildStudioFramePacer(
    capTo30Fps: Boolean,
    private val scheduleFrame: () -> Unit,
    private val cancelFrame: () -> Unit,
) {
    @Volatile
    var capTo30Fps: Boolean = capTo30Fps
        private set

    @Volatile
    var isFrameDirty: Boolean = true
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
    }

    fun setPaused(paused: Boolean, started: Boolean, destroyed: Boolean) {
        if (isPaused == paused) return
        isPaused = paused
        if (paused) {
            isFrameScheduled = false
            cancelFrame()
        } else {
            requestFrameIfDirty(started = started, destroyed = destroyed)
        }
    }

    fun markDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed) return
        isFrameDirty = true
        requestFrameIfDirty(started = started, destroyed = destroyed)
    }

    fun requestFrameIfDirty(started: Boolean, destroyed: Boolean) {
        if (destroyed || !started || isPaused || !isFrameDirty || isFrameScheduled) return
        isFrameScheduled = true
        scheduleFrame()
    }

    fun onDoFrame(
        frameTimeNanos: Long,
        started: Boolean,
        destroyed: Boolean,
        hasSurface: Boolean,
        renderFrame: () -> Boolean,
    ): Boolean {
        isFrameScheduled = false
        if (destroyed || !started || isPaused || !isFrameDirty || !hasSurface) {
            return false
        }
        if (!WorldRenderOptimization.shouldRenderFrame(
                frameTimeNanos = frameTimeNanos,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                batterySaverEnabled = capTo30Fps,
            )
        ) {
            isFrameScheduled = true
            scheduleFrame()
            return false
        }

        isFrameDirty = false
        val rendered = renderFrame()
        if (rendered) {
            lastRenderedFrameNanos = frameTimeNanos
            hasRenderedFrame = true
            if (isFrameDirty && started && !destroyed && !isPaused && !isFrameScheduled) {
                isFrameScheduled = true
                scheduleFrame()
            }
            return true
        }

        isFrameDirty = true
        if (started && !destroyed && !isPaused && !isFrameScheduled) {
            isFrameScheduled = true
            scheduleFrame()
        }
        return false
    }

    fun cancelAll() {
        isFrameScheduled = false
        cancelFrame()
    }
}
