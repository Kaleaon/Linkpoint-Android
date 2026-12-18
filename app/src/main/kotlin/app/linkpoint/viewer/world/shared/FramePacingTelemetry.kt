package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.FrameTelemetrySnapshot
import app.linkpoint.viewer.world.AdaptiveVSyncController
import java.util.Arrays
import kotlin.math.ceil

/**
 * Zero-allocation rolling-window frame pacing and subsystem phase telemetry collector shared
 * by both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`) backends.
 *
 * All rolling histories are backed by pre-allocated primitive ring buffers so recording a frame
 * performs zero heap allocations on the render thread. When Android `Window.OnFrameMetricsAvailableListener`
 * callbacks are active, compositor-accurate total frame durations and UI-to-swap latencies drive
 * the rolling percentiles and jank counters. When `FrameMetrics` callbacks are unavailable or stale
 * (e.g., headless tests or unsupported SurfaceView compositing paths), the collector falls back
 * seamlessly to [SharedFramePacingCoordinator.FrameCompletionResult] timestamps.
 */
internal class FramePacingTelemetry(
    val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val frameMetricsStaleTimeoutNanos: Long = DEFAULT_FRAME_METRICS_STALE_NS,
) {
    init {
        require(windowSize >= 1) { "windowSize must be >= 1, got $windowSize" }
    }

    private val lock = Any()

    // Rolling total frame duration ring buffer (populated by FrameMetrics when active, else render loop).
    private val frameDurationsNs = LongArray(windowSize)
    private val frameJankFlags = BooleanArray(windowSize)
    private val scratchSortedNs = LongArray(windowSize)
    private var frameWriteIdx = 0
    private var frameCount = 0
    private var rollingJankCount = 0
    private var cumulativeFrames = 0

    // Rolling UI-to-swap latency ring buffer (populated by FrameMetrics).
    private val uiToSwapDurationsNs = LongArray(windowSize)
    private var uiToSwapWriteIdx = 0
    private var uiToSwapCount = 0
    private var uiToSwapSumNs = 0L

    // Rolling render-loop subsystem phase timers (sync, avatarSkin, ui, swap).
    private val syncPhaseNs = LongArray(windowSize)
    private val avatarSkinPhaseNs = LongArray(windowSize)
    private val uiPhaseNs = LongArray(windowSize)
    private val swapPhaseNs = LongArray(windowSize)
    private var phaseWriteIdx = 0
    private var phaseCount = 0
    private var syncSumNs = 0L
    private var avatarSkinSumNs = 0L
    private var uiSumNs = 0L
    private var swapSumNs = 0L

    // Latest per-frame draw load.
    private var latestDrawCalls = 0
    private var latestTriangles = 0

    // Tracks whether Android FrameMetrics callbacks are actively arriving.
    private var lastFrameMetricsNanos = 0L
    private var usingFrameMetricsSource = false

    /**
     * Records a compositor-accurate frame sample from `Window.OnFrameMetricsAvailableListener`.
     *
     * Runs on the dedicated `FrameMetrics` handler thread; performs zero heap allocations.
     */
    fun recordFrameMetricsSample(
        totalDurationNanos: Long,
        uiToSwapNanos: Long,
        targetFps: Float,
        nowNanos: Long,
    ) {
        if (totalDurationNanos <= 0L) return
        val thresholdNs = jankThresholdNanos(targetFps)
        val isJank = totalDurationNanos > thresholdNs
        synchronized(lock) {
            if (!usingFrameMetricsSource) {
                clearFrameDurationRingLocked()
                usingFrameMetricsSource = true
            }
            lastFrameMetricsNanos = nowNanos
            pushFrameDurationLocked(totalDurationNanos, isJank)
            if (uiToSwapNanos >= 0L) {
                pushUiToSwapLocked(uiToSwapNanos)
            }
        }
    }

    /**
     * Records a completed render-loop frame's subsystem phase durations, draw load, and
     * (when `FrameMetrics` is unavailable or stale) fallback frame duration from
     * [SharedFramePacingCoordinator.FrameCompletionResult].
     *
     * Performs zero heap allocations on the render thread.
     */
    fun recordRenderLoopFrame(
        frameResult: SharedFramePacingCoordinator.FrameCompletionResult,
        syncNanos: Long,
        avatarSkinNanos: Long,
        uiNanos: Long,
        swapNanos: Long,
        drawCalls: Int,
        triangles: Int,
        targetFps: Float,
        nowNanos: Long,
    ) {
        val safeSync = syncNanos.coerceAtLeast(0L)
        val safeSkin = avatarSkinNanos.coerceAtLeast(0L)
        val safeUi = uiNanos.coerceAtLeast(0L)
        val safeSwap = swapNanos.coerceAtLeast(0L)
        val safeDrawCalls = drawCalls.coerceAtLeast(0)
        val safeTriangles = triangles.coerceAtLeast(0)

        synchronized(lock) {
            pushPhaseSampleLocked(safeSync, safeSkin, safeUi, safeSwap)
            latestDrawCalls = safeDrawCalls
            latestTriangles = safeTriangles

            val metricsActive = isFrameMetricsActiveLocked(nowNanos)
            if (!metricsActive) {
                if (usingFrameMetricsSource) {
                    clearFrameDurationRingLocked()
                    clearUiToSwapRingLocked()
                    usingFrameMetricsSource = false
                }
                val fallbackDurationNs = when {
                    frameResult.presentedIntervalNanos > 0L -> frameResult.presentedIntervalNanos
                    frameResult.effectiveFrameDurationNanos > 0L -> frameResult.effectiveFrameDurationNanos
                    else -> 0L
                }
                if (fallbackDurationNs > 0L) {
                    val isJank = frameResult.deadlineMissed || fallbackDurationNs > jankThresholdNanos(targetFps)
                    pushFrameDurationLocked(fallbackDurationNs, isJank)
                }
            }
        }
    }

    /**
     * Records a skipped frame (e.g., Filament `beginFrame` returning false under GPU backpressure).
     * Counts as a jank event when operating in fallback mode.
     */
    fun recordSkippedFrame(
        targetFps: Float,
        nowNanos: Long,
    ) {
        val safeTargetFps = targetFps.coerceIn(24f, 144f)
        val penaltyNs = ((1_000_000_000.0 / safeTargetFps) * 2.0).toLong()
        synchronized(lock) {
            if (!isFrameMetricsActiveLocked(nowNanos)) {
                if (usingFrameMetricsSource) {
                    clearFrameDurationRingLocked()
                    clearUiToSwapRingLocked()
                    usingFrameMetricsSource = false
                }
                pushFrameDurationLocked(penaltyNs, isJank = true)
            }
        }
    }

    /** Clears all rolling windows on lifecycle transitions (`stop()`, surface replacement). */
    fun reset() {
        synchronized(lock) {
            clearFrameDurationRingLocked()
            clearUiToSwapRingLocked()
            clearPhaseRingLocked()
            latestDrawCalls = 0
            latestTriangles = 0
            lastFrameMetricsNanos = 0L
            usingFrameMetricsSource = false
        }
    }

    /**
     * Captures an immutable [FrameTelemetrySnapshot] from the rolling ring buffers, combined
     * with the latest [UnifiedMemorySnapshot]. Called at 1 Hz on stats publication or on demand
     * for diagnostics capture.
     */
    fun snapshot(
        memory: UnifiedMemorySnapshot,
        fps: Int,
        targetFps: Int,
        meanFrameMs: Float,
        nowNanos: Long,
    ): FrameTelemetrySnapshot {
        synchronized(lock) {
            val count = frameCount
            val p50Ms: Float
            val p95Ms: Float
            val p99Ms: Float
            if (count > 0) {
                System.arraycopy(frameDurationsNs, 0, scratchSortedNs, 0, count)
                Arrays.sort(scratchSortedNs, 0, count)
                p50Ms = percentileNanos(scratchSortedNs, count, 0.50) * NS_TO_MS
                p95Ms = percentileNanos(scratchSortedNs, count, 0.95) * NS_TO_MS
                p99Ms = percentileNanos(scratchSortedNs, count, 0.99) * NS_TO_MS
            } else {
                p50Ms = 0f
                p95Ms = 0f
                p99Ms = 0f
            }

            val pCount = phaseCount
            val syncMs = if (pCount > 0) (syncSumNs.toDouble() / pCount * NS_TO_MS).toFloat() else 0f
            val skinMs = if (pCount > 0) (avatarSkinSumNs.toDouble() / pCount * NS_TO_MS).toFloat() else 0f
            val uiMs = if (pCount > 0) (uiSumNs.toDouble() / pCount * NS_TO_MS).toFloat() else 0f
            val swapMs = if (pCount > 0) (swapSumNs.toDouble() / pCount * NS_TO_MS).toFloat() else 0f

            val metricsActive = isFrameMetricsActiveLocked(nowNanos)
            val uiToSwapMs = if (metricsActive && uiToSwapCount > 0) {
                (uiToSwapSumNs.toDouble() / uiToSwapCount * NS_TO_MS).toFloat()
            } else {
                0f
            }

            return FrameTelemetrySnapshot(
                fps = fps,
                targetFps = targetFps,
                meanFrameMs = meanFrameMs,
                p50FrameMs = p50Ms,
                p95FrameMs = p95Ms,
                p99FrameMs = p99Ms,
                jankCount = rollingJankCount,
                totalFrames = cumulativeFrames,
                uiToSwapMs = uiToSwapMs,
                frameMetricsActive = metricsActive,
                syncPhaseMs = syncMs,
                avatarSkinPhaseMs = skinMs,
                uiPhaseMs = uiMs,
                swapPhaseMs = swapMs,
                drawCalls = latestDrawCalls,
                triangles = latestTriangles,
                textureMemoryMb = memory.textureMb,
                geometryMemoryMb = memory.geometryMb,
                shadowMemoryMb = memory.shadowMb,
                trackedGpuMemoryMb = memory.trackedGpuMb,
                nativePssMb = memory.nativePssMb,
                graphicsPssMb = memory.graphicsPssMb,
            )
        }
    }

    private fun isFrameMetricsActiveLocked(nowNanos: Long): Boolean {
        val last = lastFrameMetricsNanos
        if (!usingFrameMetricsSource || last <= 0L) return false
        return nowNanos <= last || (nowNanos - last) <= frameMetricsStaleTimeoutNanos
    }

    private fun pushFrameDurationLocked(durationNs: Long, isJank: Boolean) {
        if (frameCount == windowSize) {
            if (frameJankFlags[frameWriteIdx]) {
                rollingJankCount = (rollingJankCount - 1).coerceAtLeast(0)
            }
        } else {
            frameCount++
        }
        frameDurationsNs[frameWriteIdx] = durationNs
        frameJankFlags[frameWriteIdx] = isJank
        if (isJank) {
            rollingJankCount++
        }
        frameWriteIdx = (frameWriteIdx + 1) % windowSize
        cumulativeFrames++
    }

    private fun pushUiToSwapLocked(durationNs: Long) {
        if (uiToSwapCount == windowSize) {
            uiToSwapSumNs -= uiToSwapDurationsNs[uiToSwapWriteIdx]
        } else {
            uiToSwapCount++
        }
        uiToSwapDurationsNs[uiToSwapWriteIdx] = durationNs
        uiToSwapSumNs += durationNs
        uiToSwapWriteIdx = (uiToSwapWriteIdx + 1) % windowSize
    }

    private fun pushPhaseSampleLocked(
        syncNs: Long,
        skinNs: Long,
        uiNs: Long,
        swapNs: Long,
    ) {
        if (phaseCount == windowSize) {
            syncSumNs -= syncPhaseNs[phaseWriteIdx]
            avatarSkinSumNs -= avatarSkinPhaseNs[phaseWriteIdx]
            uiSumNs -= uiPhaseNs[phaseWriteIdx]
            swapSumNs -= swapPhaseNs[phaseWriteIdx]
        } else {
            phaseCount++
        }
        syncPhaseNs[phaseWriteIdx] = syncNs
        avatarSkinPhaseNs[phaseWriteIdx] = skinNs
        uiPhaseNs[phaseWriteIdx] = uiNs
        swapPhaseNs[phaseWriteIdx] = swapNs
        syncSumNs += syncNs
        avatarSkinSumNs += skinNs
        uiSumNs += uiNs
        swapSumNs += swapNs
        phaseWriteIdx = (phaseWriteIdx + 1) % windowSize
    }

    private fun clearFrameDurationRingLocked() {
        frameWriteIdx = 0
        frameCount = 0
        rollingJankCount = 0
        cumulativeFrames = 0
    }

    private fun clearUiToSwapRingLocked() {
        uiToSwapWriteIdx = 0
        uiToSwapCount = 0
        uiToSwapSumNs = 0L
    }

    private fun clearPhaseRingLocked() {
        phaseWriteIdx = 0
        phaseCount = 0
        syncSumNs = 0L
        avatarSkinSumNs = 0L
        uiSumNs = 0L
        swapSumNs = 0L
    }

    companion object {
        const val DEFAULT_WINDOW_SIZE: Int = 120
        const val DEFAULT_FRAME_METRICS_STALE_NS: Long = 2_000_000_000L
        private const val NS_TO_MS: Float = 1f / 1_000_000f

        internal fun jankThresholdNanos(targetFps: Float): Long {
            val safeFps = targetFps.coerceIn(24f, 144f)
            val targetIntervalNs = (1_000_000_000.0 / safeFps).toLong()
            return targetIntervalNs + AdaptiveVSyncController.FRAME_PACING_TOLERANCE_NS
        }

        internal fun percentileNanos(sorted: LongArray, count: Int, quantile: Double): Long {
            if (count <= 0) return 0L
            val rank = ceil(quantile * count).toInt().coerceIn(1, count)
            return sorted[rank - 1]
        }
    }
}
