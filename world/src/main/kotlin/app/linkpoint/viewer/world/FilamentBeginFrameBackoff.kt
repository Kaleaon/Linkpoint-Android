package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator

/**
 * Pure-Kotlin, zero-allocation pacing guard for Filament's `Renderer.beginFrame()`.
 *
 * When Filament's backend thread or GPU falls behind (or when a Vulkan driver fails
 * `vkQueueSubmit`, which in Filament 1.82.0 leaks an age in `CommandBufferAgeCounter`),
 * `Renderer.beginFrame()` returns `false` and internally submits a `skipFrame()` command.
 * Calling `beginFrame()` on every 60–120 Hz Choreographer VSync tick during a stall adds
 * unnecessary command-buffer churn and accelerates exhaustion of Filament Vulkan's 90-age
 * window (`MAX_ACTIVE = 90`).
 *
 * This guard introduces a bounded VSync-tick cooldown after consecutive skipped frames and
 * resets immediately on the first accepted `beginFrame()`, so normal rendering has zero
 * overhead while stalled GPUs get breathing room to drain in-flight command buffers.
 */
internal class FilamentBeginFrameBackoff {
    var consecutiveSkippedFrames: Long = 0L
        private set

    var remainingCooldownTicks: Int = 0
        private set

    var deferredTickCount: Long = 0L
        private set

    /**
     * Returns `true` when the caller may invoke `renderer.beginFrame()` on the current
     * Choreographer VSync tick, or `false` when a backoff cooldown tick is active.
     *
     * Panorama cubemap capture bypasses cooldown so multi-face captures do not stall.
     */
    fun shouldAttemptBeginFrame(bypassForCapture: Boolean = false): Boolean {
        if (bypassForCapture) return true
        if (remainingCooldownTicks > 0) {
            remainingCooldownTicks--
            deferredTickCount++
            return false
        }
        return true
    }

    /** Record that `renderer.beginFrame()` returned `true` and clear any active backoff. */
    fun onBeginFrameAccepted() {
        consecutiveSkippedFrames = 0L
        remainingCooldownTicks = 0
    }

    /** Record that `renderer.beginFrame()` returned `false` and arm bounded cooldown ticks. */
    fun onBeginFrameSkipped() {
        consecutiveSkippedFrames++
        remainingCooldownTicks = cooldownTicksForConsecutiveSkips(consecutiveSkippedFrames)
    }

    /** Clear all backoff state on lifecycle boundaries (`start()`, `stop()`, surface changes). */
    fun reset() {
        consecutiveSkippedFrames = 0L
        remainingCooldownTicks = 0
    }

    /**
     * Returns `true` when optional multi-pass offscreen or secondary-swapchain work
     * (such as sky GGX prefilter ticks or secondary external mirror frames) should be
     * deferred to avoid overloading a saturated GPU command queue.
     */
    fun shouldDeferOptionalWork(gpuFallenBehind: Boolean): Boolean = gpuFallenBehind || consecutiveSkippedFrames > 0L

    companion object {
        internal const val MAX_COOLDOWN_TICKS: Int = 3

        internal fun cooldownTicksForConsecutiveSkips(consecutiveSkips: Long): Int = when {
            consecutiveSkips <= 1L -> 0
            consecutiveSkips <= 3L -> 1
            consecutiveSkips <= 5L -> 2
            else -> MAX_COOLDOWN_TICKS
        }
    }
}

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
    private val pendingScheduledNanos = LongArray(slotCount)
    private val pendingSubmissionTokens = LongArray(slotCount)
    private var nextSubmissionToken: Long = 1L
    private var head: Int = 0
    private var pendingCount: Int = 0
    private val completedDurationsNanos = LongArray(slotCount)
    private val completedAtTimestampsNanos = LongArray(slotCount)
    private var completedHead: Int = 0
    private var completedCount: Int = 0
    private var lastCompletedAtNanos: Long = 0L
    private var cachedCompletedGpuDurationNanos: Long = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS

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
                pendingScheduledNanos[head] = 0L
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
            pendingScheduledNanos[tail] = 0L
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
            pendingScheduledNanos[tail] = 0L
            pendingSubmissionTokens[tail] = 0L
            pendingCount--
            return true
        }
    }

    /**
     * Rolls back the most recently queued submission matching [submittedAtNanos] if
     * `renderer.endFrame()` throws before the backend consumes it. Performs zero heap allocations.
     */
    fun rollbackLastSubmission(submittedAtNanos: Long): Boolean {
        if (submittedAtNanos <= 0L) return false
        synchronized(lock) {
            if (pendingCount <= 0) return false
            val lastIdx = (head + pendingCount - 1) % slotCount
            if (pendingSubmittedNanos[lastIdx] != submittedAtNanos) return false
            pendingSubmittedNanos[lastIdx] = 0L
            pendingScheduledNanos[lastIdx] = 0L
            pendingSubmissionTokens[lastIdx] = 0L
            pendingCount--
            return true
        }
    }

    /**
     * Discards the most recently recorded pending submission when `renderer.endFrame()` throws
     * before submitting the frame to Filament's backend, preventing an orphaned FIFO slot from
     * shifting subsequent frame pairings. Performs zero heap allocations.
     */
    fun discardLatestSubmission(): Boolean = synchronized(lock) {
        if (pendingCount <= 0) return false
        pendingCount--
        val tail = (head + pendingCount) % slotCount
        pendingSubmittedNanos[tail] = 0L
        pendingScheduledNanos[tail] = 0L
        pendingSubmissionTokens[tail] = 0L
        true
    }

    /**
     * Records a backend frame scheduling timestamp at [scheduledAtNanos] from
     * `SwapChain.setFrameScheduledCallback`. Pairs with the oldest pending submission that has not
     * yet been marked scheduled in FIFO order so [onFrameCompleted] can measure backend-scheduled
     * GPU completion without CPU queue wait. Performs zero heap allocations.
     */
    fun onFrameScheduled(scheduledAtNanos: Long): Boolean {
        if (scheduledAtNanos <= 0L) return false
        synchronized(lock) {
            if (pendingCount <= 0) return false
            for (offset in 0 until pendingCount) {
                val idx = (head + offset) % slotCount
                if (pendingScheduledNanos[idx] == 0L) {
                    val submittedNs = pendingSubmittedNanos[idx]
                    if (submittedNs <= 0L || scheduledAtNanos < submittedNs) {
                        return false
                    }
                    pendingScheduledNanos[idx] = scheduledAtNanos
                    return true
                }
            }
            return false
        }
    }

    /**
     * Records a backend frame completion timestamp at [completedAtNanos] from
     * `SwapChain.setFrameCompletedCallback`. Matches the oldest pending submission in FIFO order
     * (preferring the paired [onFrameScheduled] timestamp when available, otherwise falling back
     * to the submission timestamp) and returns the measured GPU duration in nanoseconds, or
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] if no matching submission
     * existed or the elapsed duration was invalid/stale. Performs zero heap allocations.
     */
    fun onFrameCompleted(completedAtNanos: Long): Long {
        if (completedAtNanos <= 0L) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        synchronized(lock) {
            if (pendingCount <= 0) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            val submittedNs = pendingSubmittedNanos[head]
            val scheduledNs = pendingScheduledNanos[head]
            pendingSubmittedNanos[head] = 0L
            pendingScheduledNanos[head] = 0L
            pendingSubmissionTokens[head] = 0L
            head = (head + 1) % slotCount
            pendingCount--
            val startNs = if (scheduledNs > 0L && scheduledNs >= submittedNs && scheduledNs < completedAtNanos) {
                scheduledNs
            } else {
                submittedNs
            }
            if (startNs <= 0L || completedAtNanos <= startNs) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            val durationNs = completedAtNanos - startNs
            if (maxSampleAgeNanos > 0L && durationNs > maxSampleAgeNanos) {
                return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            }
            cachedCompletedGpuDurationNanos = durationNs
            lastCompletedAtNanos = completedAtNanos
            if (completedCount >= slotCount) {
                completedDurationsNanos[completedHead] = 0L
                completedAtTimestampsNanos[completedHead] = 0L
                completedHead = (completedHead + 1) % slotCount
                completedCount--
            }
            val completedTail = (completedHead + completedCount) % slotCount
            completedDurationsNanos[completedTail] = durationNs
            completedAtTimestampsNanos[completedTail] = completedAtNanos
            completedCount++
            return durationNs
        }
    }

    /**
     * Drains all unconsumed fresh callback-measured GPU execution durations into
     * [outDurationsNanos] in FIFO completion order without heap allocations, returning the number
     * of valid samples written (up to `outDurationsNanos.size`).
     *
     * Stale completions older than [maxSampleAgeNanos] are discarded; if every drained completion
     * was stale, [lastCompletedGpuDurationNanos] is also cleared.
     */
    fun drainCompletedGpuExecutionsNanos(
        nowNanos: Long,
        outDurationsNanos: LongArray,
    ): Int = synchronized(lock) {
        if (completedCount <= 0) return 0
        val maxOut = outDurationsNanos.size
        var written = 0
        var sawStale = false
        while (completedCount > 0) {
            val durationNs = completedDurationsNanos[completedHead]
            val completedAt = completedAtTimestampsNanos[completedHead]
            completedDurationsNanos[completedHead] = 0L
            completedAtTimestampsNanos[completedHead] = 0L
            completedHead = (completedHead + 1) % slotCount
            completedCount--
            if (durationNs <= 0L || completedAt <= 0L) {
                continue
            }
            if (maxSampleAgeNanos > 0L && nowNanos > completedAt && (nowNanos - completedAt) > maxSampleAgeNanos) {
                sawStale = true
                continue
            }
            if (written < maxOut) {
                outDurationsNanos[written] = durationNs
                written++
            }
        }
        completedHead = 0
        if (written == 0 && sawStale) {
            cachedCompletedGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
        }
        written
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
            for (i in 0 until slotCount) {
                completedDurationsNanos[i] = 0L
                completedAtTimestampsNanos[i] = 0L
            }
            completedHead = 0
            completedCount = 0
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        measured
    }

    /**
     * Consumes and returns a newly completed callback-measured GPU execution duration in
     * nanoseconds at most once, or [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS]
     * when no unconsumed completion is available or the sample is older than [maxSampleAgeNanos].
     * Alias for [consumeFreshTelemetryGpuDurationNanos]. Performs zero heap allocations.
     */
    fun consumeFreshGpuExecutionNanos(nowNanos: Long): Long = consumeFreshTelemetryGpuDurationNanos(nowNanos)

    /**
     * Consumes and returns a newly completed callback-measured GPU execution duration in
     * nanoseconds at most once, or [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS]
     * when no unconsumed completion is available or the sample is older than [maxSampleAgeNanos].
     * Alias for [consumeFreshTelemetryGpuDurationNanos]. Performs zero heap allocations.
     */
    fun consumeLatestGpuExecutionNanos(nowNanos: Long): Long = consumeFreshTelemetryGpuDurationNanos(nowNanos)

    /**
     * Consumes and returns a newly completed callback-measured GPU execution duration in
     * nanoseconds for telemetry, ensuring each completion is recorded at most once. Returns
     * [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] when no fresh completion has
     * arrived since the last call or the unconsumed sample exceeded [maxSampleAgeNanos]. Performs
     * zero heap allocations.
     */
    fun consumeFreshTelemetryGpuDurationNanos(nowNanos: Long): Long = synchronized(lock) {
        if (completedCount <= 0) {
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        var newestFresh = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        var sawStale = false
        while (completedCount > 0) {
            val durationNs = completedDurationsNanos[completedHead]
            val completedAt = completedAtTimestampsNanos[completedHead]
            completedDurationsNanos[completedHead] = 0L
            completedAtTimestampsNanos[completedHead] = 0L
            completedHead = (completedHead + 1) % slotCount
            completedCount--
            if (durationNs <= 0L || completedAt <= 0L) {
                continue
            }
            if (maxSampleAgeNanos > 0L && nowNanos > completedAt && (nowNanos - completedAt) > maxSampleAgeNanos) {
                sawStale = true
                continue
            }
            newestFresh = durationNs
        }
        completedHead = 0
        if (newestFresh <= 0L && sawStale) {
            cachedCompletedGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            lastCompletedAtNanos = 0L
        }
        newestFresh
    }

    /** Clears all pending submissions and cached GPU duration on swapchain detach, pause, or teardown. */
    fun reset() {
        synchronized(lock) {
            for (i in 0 until slotCount) {
                pendingSubmittedNanos[i] = 0L
                pendingScheduledNanos[i] = 0L
                pendingSubmissionTokens[i] = 0L
                completedDurationsNanos[i] = 0L
                completedAtTimestampsNanos[i] = 0L
            }
            head = 0
            pendingCount = 0
            completedHead = 0
            completedCount = 0
            lastCompletedAtNanos = 0L
            cachedCompletedGpuDurationNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
    }

    companion object {
        const val DEFAULT_MAX_SLOTS: Int = 4
        const val DEFAULT_MAX_SAMPLE_AGE_NANOS: Long = 500_000_000L
        private const val MAX_SLOTS: Int = 8
    }
}
