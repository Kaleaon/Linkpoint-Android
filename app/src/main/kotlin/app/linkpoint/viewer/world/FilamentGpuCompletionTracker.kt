package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator

/**
 * Bounded, zero-allocation callback-driven GPU completion timing ring for Filament.
 *
 * Pairs `renderer.endFrame()` submission timestamps (recorded on the render thread) with
 * `SwapChain.setFrameCompletedCallback` completion timestamps (recorded directly on Filament's
 * backend thread via an inline [java.util.concurrent.Executor]). Pending submissions are capped at
 * [maxSlots] (default 4) so dropped or uncompleted callbacks cannot leak or desynchronize timing,
 * and stale samples older than [maxSampleAgeNanos] are evicted so frame pacing never reuses
 * outdated GPU durations.
 */
internal class FilamentGpuCompletionTracker(
    maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val maxSampleAgeNanos: Long = DEFAULT_MAX_SAMPLE_AGE_NANOS,
) {
    private val slotCount: Int = maxSlots.coerceIn(1, MAX_SLOTS)
    private val lock = Any()
    private val pendingSubmittedNanos = LongArray(slotCount)
    private val pendingSubmissionTokens = LongArray(slotCount)
    private var nextSubmissionToken: Long = 1L
    private var head: Int = 0
    private var pendingCount: Int = 0
    private var lastCompletedAtNanos: Long = 0L
    private var cachedCompletedGpuDurationNanos: Long = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    private var unconsumedTelemetryGpuDurationNanos: Long = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    private var unconsumedTelemetryCompletedAtNanos: Long = 0L

    val lastCompletedGpuDurationNanos: Long
        get() = synchronized(lock) { cachedCompletedGpuDurationNanos }

    val activeSubmissionCount: Int
        get() = synchronized(lock) { pendingCount }

    /**
     * Records a frame submission timestamp at [submittedAtNanos] immediately before
     * `renderer.endFrame()`. When all [slotCount] slots are occupied, evicts the oldest pending
     * submission first. Performs zero heap allocations.
     */
    fun recordSubmission(submittedAtNanos: Long): Boolean = recordSubmissionToken(submittedAtNanos) > 0L

    /**
     * Records a frame submission timestamp at [submittedAtNanos] immediately before
     * `renderer.endFrame()` and returns a unique positive token that can be passed to
     * [rollbackSubmission] if `renderer.endFrame()` throws. Performs zero heap allocations.
     */
    fun recordSubmissionToken(submittedAtNanos: Long): Long {
        if (submittedAtNanos <= 0L) return 0L
        synchronized(lock) {
            if (pendingCount >= slotCount) {
                pendingSubmittedNanos[head] = 0L
                pendingSubmissionTokens[head] = 0L
                head = (head + 1) % slotCount
                pendingCount--
            }
            val token = nextSubmissionToken++
            if (nextSubmissionToken <= 0L) {
                nextSubmissionToken = 1L
            }
            val tail = (head + pendingCount) % slotCount
            pendingSubmittedNanos[tail] = submittedAtNanos
            pendingSubmissionTokens[tail] = token
            pendingCount++
            return token
        }
    }

    /**
     * Removes the most recently queued submission if it matches [token] and has not already been
     * consumed by a completion callback. Used when `renderer.endFrame()` throws. Performs zero
     * heap allocations.
     */
    fun rollbackSubmission(token: Long): Boolean {
        if (token <= 0L) return false
        synchronized(lock) {
            if (pendingCount <= 0) return false
            val tail = (head + pendingCount - 1) % slotCount
            if (pendingSubmissionTokens[tail] != token) return false
            pendingSubmittedNanos[tail] = 0L
            pendingSubmissionTokens[tail] = 0L
            pendingCount--
            return true
        }
    }

    /**
     * Records a backend frame completion timestamp at [completedAtNanos] from
     * `SwapChain.setFrameCompletedCallback`. Matches the oldest pending submission in FIFO order
     * and returns the measured GPU duration in nanoseconds, or
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] if no matching submission
     * existed or the elapsed duration was invalid/stale. Performs zero heap allocations.
     */
    fun onFrameCompleted(completedAtNanos: Long): Long {
        if (completedAtNanos <= 0L) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        synchronized(lock) {
            if (pendingCount <= 0) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            val submittedNs = pendingSubmittedNanos[head]
            pendingSubmittedNanos[head] = 0L
            pendingSubmissionTokens[head] = 0L
            head = (head + 1) % slotCount
            pendingCount--
            if (submittedNs <= 0L || completedAtNanos <= submittedNs) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            val durationNs = completedAtNanos - submittedNs
            if (maxSampleAgeNanos > 0L && durationNs > maxSampleAgeNanos) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            cachedCompletedGpuDurationNanos = durationNs
            lastCompletedAtNanos = completedAtNanos
            unconsumedTelemetryGpuDurationNanos = durationNs
            unconsumedTelemetryCompletedAtNanos = completedAtNanos
            return durationNs
        }
    }

    /**
     * Returns the latest bounded-age callback-measured GPU execution duration in nanoseconds for
     * ADPF and frame pacing, or [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS]
     * when no completion has been observed yet or the last completion is older than
     * [maxSampleAgeNanos]. Performs zero heap allocations.
     */
    fun latestGpuExecutionNanos(nowNanos: Long): Long = synchronized(lock) {
        val measured = cachedCompletedGpuDurationNanos
        if (measured <= 0L || lastCompletedAtNanos <= 0L) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        if (maxSampleAgeNanos > 0L && nowNanos > lastCompletedAtNanos && (nowNanos - lastCompletedAtNanos) > maxSampleAgeNanos) {
            cachedCompletedGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        measured
    }

    /**
     * Consumes and returns a newly completed callback-measured GPU execution duration in
     * nanoseconds for telemetry, ensuring each completion is recorded at most once. Returns
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] when no fresh completion has
     * arrived since the last call or the unconsumed sample exceeded [maxSampleAgeNanos]. Performs
     * zero heap allocations.
     */
    fun consumeFreshTelemetryGpuDurationNanos(nowNanos: Long): Long = synchronized(lock) {
        val fresh = unconsumedTelemetryGpuDurationNanos
        val completedAt = unconsumedTelemetryCompletedAtNanos
        unconsumedTelemetryGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        unconsumedTelemetryCompletedAtNanos = 0L
        if (fresh <= 0L || completedAt <= 0L) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        if (maxSampleAgeNanos > 0L && nowNanos > completedAt && (nowNanos - completedAt) > maxSampleAgeNanos) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        fresh
    }

    /** Clears all pending submissions and cached GPU duration on swapchain detach, pause, or teardown. */
    fun reset() {
        synchronized(lock) {
            for (i in 0 until slotCount) {
                pendingSubmittedNanos[i] = 0L
                pendingSubmissionTokens[i] = 0L
            }
            head = 0
            pendingCount = 0
            lastCompletedAtNanos = 0L
            cachedCompletedGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            unconsumedTelemetryGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            unconsumedTelemetryCompletedAtNanos = 0L
        }
    }

    companion object {
        const val DEFAULT_MAX_SLOTS: Int = 4
        const val DEFAULT_MAX_SAMPLE_AGE_NANOS: Long = 500_000_000L
        private const val MAX_SLOTS: Int = 8
    }
}
