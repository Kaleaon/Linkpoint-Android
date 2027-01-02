package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import java.util.Arrays
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Shared rolling-window frame pacing, subsystem phase timing, draw-load, and unified memory
 * telemetry collector used by both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Uses pre-allocated fixed-size primitive ring buffers so hot-path per-frame recording performs
 * zero heap allocations. Primary 3D viewport metrics are always computed exclusively from the 3D
 * `SurfaceView` render-loop ring buffers; Activity window `Window.OnFrameMetricsAvailableListener`
 * samples are tracked independently in separate pre-allocated ring buffers and exposed via
 * [Snapshot.uiFrameTelemetry] / [toUiDiagnosticsTelemetry] without ever overwriting 3D timings.
 */
class FramePacingTelemetry(
    windowSize: Int = DEFAULT_WINDOW_SIZE,
    gpuDurationSource: String = FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP,
    drawTelemetryScope: String? = null,
) {
    /** Immutable snapshot of optional Compose/Activity HWUI window frame telemetry. */
    data class UiFrameSnapshot(
        val p50FrameMs: Float = 0f,
        val p95FrameMs: Float = 0f,
        val p99FrameMs: Float = 0f,
        val cpuFrameMs: Float = 0f,
        val gpuFrameMs: Float = 0f,
        val uiToSwapMs: Float = 0f,
        val jankFrames: Int = 0,
        val sampleCount: Int = 0,
        val jankPercent: Float = 0f,
        val gpuDurationMeanMs: Float? = null,
        val gpuDurationP50Ms: Float? = null,
        val gpuDurationP95Ms: Float? = null,
        val gpuDurationSampleCount: Int = 0,
        val gpuDurationSource: String? = null,
    )

    /** Immutable snapshot published at ~1 Hz into `WorldStats` and diagnostics exports. */
    data class Snapshot(
        val p50FrameMs: Float = 0f,
        val p95FrameMs: Float = 0f,
        val p99FrameMs: Float = 0f,
        val cpuFrameMs: Float = 0f,
        val gpuFrameMs: Float = 0f,
        val jankFrames: Int = 0,
        val sampleCount: Int = 0,
        val jankPercent: Float = 0f,
        val uiToSwapMs: Float = 0f,
        val frameMetricsActive: Boolean = false,
        val uiFrameTelemetry: UiFrameSnapshot? = null,
        val syncPhaseMs: Float = 0f,
        val avatarSkinPhaseMs: Float = 0f,
        val uiPhaseMs: Float = 0f,
        val swapPhaseMs: Float = 0f,
        val drawCalls: Int = 0,
        val triangleCount: Int = 0,
        val mainPassDrawCalls: Int = drawCalls,
        val mainPassTriangleCount: Int = triangleCount,
        val offscreenDrawCalls: Int = 0,
        val offscreenTriangleCount: Int = 0,
        val drawTelemetryScope: String? = null,
        val textureMemoryBytes: Long = 0L,
        val geometryMemoryBytes: Long = 0L,
        val shadowBufferMemoryBytes: Long = 0L,
        val trackedGpuMemoryMb: Int = 0,
        val textureMemoryMb: Int = 0,
        val geometryMemoryMb: Int = 0,
        val shadowBufferMemoryMb: Int = 0,
        val nativePssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
        val graphicsPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
        val totalPssMb: Int = FramePerformanceTelemetry.UNMEASURED_PSS_MB,
        val gpuDurationMeanMs: Float? = null,
        val gpuDurationP50Ms: Float? = null,
        val gpuDurationP95Ms: Float? = null,
        val gpuDurationSampleCount: Int = 0,
        val gpuDurationSource: String? = null,
    ) {
        val kTris: Float
            get() = triangleCount / 1000f
    }

    private val capacity: Int = windowSize.coerceIn(MIN_WINDOW_SIZE, MAX_WINDOW_SIZE)
    private var gpuDurationSourceLabel: String =
        gpuDurationSource.ifBlank { FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP }
    private var drawTelemetryScopeLabel: String? = drawTelemetryScope?.takeIf { it.isNotBlank() }
    private val lock = Any()

    // Separate Compose/Activity HWUI ring buffer populated by Android Window.OnFrameMetricsAvailableListener.
    private val fmDurationsNs = LongArray(capacity)
    private val fmCpuDurationsNs = LongArray(capacity)
    private val fmGpuDurationsNs = LongArray(capacity)
    private val fmCpuMeasured = BooleanArray(capacity)
    private val fmGpuMeasured = BooleanArray(capacity)
    private val fmUiToSwapNs = LongArray(capacity)
    private val fmGpuMeasuredDurationsNs = LongArray(capacity)
    private val fmJankFlags = BooleanArray(capacity)
    private var fmHead: Int = 0
    private var fmCount: Int = 0
    private var fmGpuHead: Int = 0
    private var fmGpuCount: Int = 0

    // Primary 3D viewport ring buffer populated by SharedFramePacingCoordinator on the render loop.
    private val loopDurationsNs = LongArray(capacity)
    private val loopCpuDurationsNs = LongArray(capacity)
    private val loopJankFlags = BooleanArray(capacity)
    private var loopHead: Int = 0
    private var loopCount: Int = 0
    private var loopFrameSequence: Long = 0L

    // Separate pre-allocated 3D GPU duration ring buffer supporting multiple drained queries per frame
    // while expiring stale samples once `capacity` unmeasured frames advance `loopFrameSequence`.
    private val loopGpuSamplesNs = LongArray(capacity)
    private val loopGpuSampleSeqs = LongArray(capacity)
    private var loopGpuHead: Int = 0
    private var loopGpuCount: Int = 0

    // Subsystem phase ring buffers populated by render-loop System.nanoTime() probes.
    private val syncPhaseNs = LongArray(capacity)
    private val avatarSkinPhaseNs = LongArray(capacity)
    private val uiPhaseNs = LongArray(capacity)
    private val swapPhaseNs = LongArray(capacity)
    private var phaseHead: Int = 0
    private var phaseCount: Int = 0

    // Pre-allocated scratch buffer for sorting percentiles with zero heap allocations.
    private val sortScratchNs = LongArray(capacity)

    // Latest draw load (zero-allocation primitive fields).
    private var latestDrawCalls: Int = 0
    private var latestTriangleCount: Int = 0
    private var latestMainPassDrawCalls: Int = 0
    private var latestMainPassTriangleCount: Int = 0
    private var latestOffscreenDrawCalls: Int = 0
    private var latestOffscreenTriangleCount: Int = 0

    // Latest unified GPU memory accounting (bytes).
    private var latestTextureBytes: Long = 0L
    private var latestGeometryBytes: Long = 0L
    private var latestShadowBufferBytes: Long = 0L

    // Latest throttled off-thread Debug.MemoryInfo PSS readings in KiB (-1 = unmeasured).
    private var latestNativePssKb: Int = UNMEASURED_KB
    private var latestGraphicsPssKb: Int = UNMEASURED_KB
    private var latestTotalPssKb: Int = UNMEASURED_KB

    /**
     * Updates the GPU duration source label reported in snapshots when 3D GPU samples are present
     * (e.g. switching Filament to [FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK]
     * on software OpenGL ES renderers).
     */
    fun setGpuDurationSource(source: String) {
        val resolved = source.ifBlank { FramePerformanceTelemetry.GPU_SOURCE_SURFACE_VIEW_RENDER_LOOP }
        synchronized(lock) {
            gpuDurationSourceLabel = resolved
        }
    }

    /** Updates the draw-load measurement scope label reported in snapshots and diagnostics exports. */
    fun setDrawTelemetryScope(scope: String?) {
        val resolved = scope?.takeIf { it.isNotBlank() }
        synchronized(lock) {
            drawTelemetryScopeLabel = resolved
        }
    }

    /**
     * Records a Compose/Activity HWUI frame sample from `Window.OnFrameMetricsAvailableListener`
     * into the separate UI ring buffers. Performs zero heap allocations.
     */
    fun recordFrameMetricsSample(
        totalDurationNanos: Long,
        uiToSwapNanos: Long,
        jank: Boolean,
        sampleTimestampNanos: Long = 0L,
        cpuDurationNanos: Long = UNMEASURED_DURATION_NS,
        gpuDurationNanos: Long = UNMEASURED_DURATION_NS,
    ) {
        if (totalDurationNanos <= 0L) return
        val safeUiToSwap = uiToSwapNanos.coerceAtLeast(0L)
        val hasGpuDuration = gpuDurationNanos >= 0L
        val hasCpuDuration = cpuDurationNanos >= 0L || hasGpuDuration
        val safeGpu = if (hasGpuDuration) gpuDurationNanos else 0L
        val safeCpu = when {
            cpuDurationNanos >= 0L -> cpuDurationNanos
            hasGpuDuration -> (totalDurationNanos - safeGpu).coerceAtLeast(0L)
            else -> 0L
        }
        synchronized(lock) {
            fmDurationsNs[fmHead] = totalDurationNanos
            fmCpuDurationsNs[fmHead] = safeCpu
            fmGpuDurationsNs[fmHead] = safeGpu
            fmCpuMeasured[fmHead] = hasCpuDuration
            fmGpuMeasured[fmHead] = hasGpuDuration
            fmUiToSwapNs[fmHead] = safeUiToSwap
            fmJankFlags[fmHead] = jank
            fmHead = (fmHead + 1) % capacity
            if (fmCount < capacity) {
                fmCount++
            }
            if (gpuDurationNanos >= 0L) {
                fmGpuMeasuredDurationsNs[fmGpuHead] = gpuDurationNanos
                fmGpuHead = (fmGpuHead + 1) % capacity
                if (fmGpuCount < capacity) {
                    fmGpuCount++
                }
            }
        }
    }

    /**
     * Records zero or more completed 3D GPU duration samples from a bounded completion-ring drain
     * into the dedicated zero-allocation GPU sample ring buffer. Performs zero heap allocations.
     */
    fun recordGpuDurationSamples(
        samplesNanos: LongArray,
        sampleCount: Int,
    ) {
        val boundedCount = sampleCount.coerceIn(0, samplesNanos.size)
        if (boundedCount <= 0) return
        synchronized(lock) {
            for (i in 0 until boundedCount) {
                recordLoopGpuSampleLocked(samplesNanos[i])
            }
        }
    }

    /**
     * Records a rendered frame from the render loop along with subsystem phase timings, draw load,
     * and unified GPU memory counters. Performs zero heap allocations.
     */
    fun recordRenderLoopFrame(
        frameDurationNanos: Long,
        deadlineMissed: Boolean,
        syncNanos: Long,
        avatarSkinNanos: Long,
        uiNanos: Long,
        swapNanos: Long,
        drawCalls: Int,
        triangleCount: Int,
        textureBytes: Long,
        geometryBytes: Long,
        shadowBufferBytes: Long,
        cpuWorkNanos: Long = 0L,
        gpuWaitNanos: Long = UNMEASURED_DURATION_NS,
        gpuSamplesNanos: LongArray? = null,
        gpuSampleCount: Int = 0,
        offscreenDrawCalls: Int = 0,
        offscreenTriangleCount: Int = 0,
    ) {
        val safeDuration = frameDurationNanos.coerceAtLeast(0L)
        val safeCpu = cpuWorkNanos.coerceAtLeast(0L)
        val boundedBatchCount = if (gpuSamplesNanos != null) {
            gpuSampleCount.coerceIn(0, gpuSamplesNanos.size)
        } else {
            0
        }
        val safeSync = syncNanos.coerceAtLeast(0L)
        val safeSkin = avatarSkinNanos.coerceAtLeast(0L)
        val safeUi = uiNanos.coerceAtLeast(0L)
        val safeSwap = swapNanos.coerceAtLeast(0L)
        synchronized(lock) {
            if (safeDuration > 0L) {
                loopDurationsNs[loopHead] = safeDuration
                loopCpuDurationsNs[loopHead] = safeCpu
                loopJankFlags[loopHead] = deadlineMissed
                loopHead = (loopHead + 1) % capacity
                if (loopCount < capacity) {
                    loopCount++
                }
                loopFrameSequence++
            }
            if (gpuSamplesNanos != null && boundedBatchCount > 0) {
                for (i in 0 until boundedBatchCount) {
                    recordLoopGpuSampleLocked(gpuSamplesNanos[i])
                }
            } else if (gpuWaitNanos > 0L) {
                recordLoopGpuSampleLocked(gpuWaitNanos)
            }
            syncPhaseNs[phaseHead] = safeSync
            avatarSkinPhaseNs[phaseHead] = safeSkin
            uiPhaseNs[phaseHead] = safeUi
            swapPhaseNs[phaseHead] = safeSwap
            phaseHead = (phaseHead + 1) % capacity
            if (phaseCount < capacity) {
                phaseCount++
            }
            val safeMainDrawCalls = drawCalls.coerceAtLeast(0)
            val safeMainTriangles = triangleCount.coerceAtLeast(0)
            val safeOffscreenDrawCalls = offscreenDrawCalls.coerceAtLeast(0)
            val safeOffscreenTriangles = offscreenTriangleCount.coerceAtLeast(0)
            latestMainPassDrawCalls = safeMainDrawCalls
            latestMainPassTriangleCount = safeMainTriangles
            latestOffscreenDrawCalls = safeOffscreenDrawCalls
            latestOffscreenTriangleCount = safeOffscreenTriangles
            latestDrawCalls = safeMainDrawCalls + safeOffscreenDrawCalls
            latestTriangleCount = safeMainTriangles + safeOffscreenTriangles
            latestTextureBytes = textureBytes.coerceAtLeast(0L)
            latestGeometryBytes = geometryBytes.coerceAtLeast(0L)
            latestShadowBufferBytes = shadowBufferBytes.coerceAtLeast(0L)
        }
    }

    /**
     * Records a single positive 3D GPU duration sample (e.g. a completed `GL_TIME_ELAPSED_EXT`
     * query drained from [app.linkpoint.viewer.world.gles.GlesGpuTimerRing]) into the pre-allocated
     * 3D GPU sample ring buffer, tagged with the current render-loop frame sequence so it expires
     * once [capacity] unmeasured frames pass. Performs zero heap allocations.
     */
    fun recordGpuDurationSample(gpuDurationNanos: Long) {
        if (gpuDurationNanos <= 0L) return
        synchronized(lock) {
            recordLoopGpuSampleLocked(gpuDurationNanos)
        }
    }

    private fun recordLoopGpuSampleLocked(gpuDurationNanos: Long) {
        if (gpuDurationNanos <= 0L) return
        loopGpuSamplesNs[loopGpuHead] = gpuDurationNanos
        loopGpuSampleSeqs[loopGpuHead] = loopFrameSequence
        loopGpuHead = (loopGpuHead + 1) % capacity
        if (loopGpuCount < capacity) {
            loopGpuCount++
        }
    }

    /**
     * Updates tracked GPU memory residency metrics without recording a render frame duration sample
     * (e.g. immediately after a memory trim while the render loop is stopped).
     */
    fun recordGpuMemory(
        textureBytes: Long,
        geometryBytes: Long,
        shadowBufferBytes: Long,
    ) {
        synchronized(lock) {
            latestTextureBytes = textureBytes.coerceAtLeast(0L)
            latestGeometryBytes = geometryBytes.coerceAtLeast(0L)
            latestShadowBufferBytes = shadowBufferBytes.coerceAtLeast(0L)
        }
    }

    /**
     * Updates tracked draw-call and triangle counts without recording a render frame duration
     * sample (e.g. immediately before a 1 Hz stats rollover or an on-demand diagnostics snapshot).
     * Performs zero heap allocations.
     */
    fun recordDrawLoad(
        drawCalls: Int,
        triangleCount: Int,
        offscreenDrawCalls: Int = 0,
        offscreenTriangleCount: Int = 0,
    ) {
        val safeMainDrawCalls = drawCalls.coerceAtLeast(0)
        val safeMainTriangles = triangleCount.coerceAtLeast(0)
        val safeOffscreenDrawCalls = offscreenDrawCalls.coerceAtLeast(0)
        val safeOffscreenTriangles = offscreenTriangleCount.coerceAtLeast(0)
        synchronized(lock) {
            latestMainPassDrawCalls = safeMainDrawCalls
            latestMainPassTriangleCount = safeMainTriangles
            latestOffscreenDrawCalls = safeOffscreenDrawCalls
            latestOffscreenTriangleCount = safeOffscreenTriangles
            latestDrawCalls = safeMainDrawCalls + safeOffscreenDrawCalls
            latestTriangleCount = safeMainTriangles + safeOffscreenTriangles
        }
    }

    /**
     * Records a skipped frame when the backend declines `beginFrame` under GPU backpressure.
     * Always counts as a jank frame in the fallback ring buffer. Performs zero heap allocations.
     */
    fun recordSkippedFrame(
        targetFrameIntervalNanos: Long,
        workNanos: Long = 0L,
    ) {
        val safeWork = workNanos.coerceAtLeast(0L)
        val duration = maxOf(targetFrameIntervalNanos.coerceAtLeast(1L), safeWork)
        synchronized(lock) {
            loopDurationsNs[loopHead] = duration
            loopCpuDurationsNs[loopHead] = safeWork
            loopJankFlags[loopHead] = true
            loopHead = (loopHead + 1) % capacity
            if (loopCount < capacity) {
                loopCount++
            }
            loopFrameSequence++
        }
    }

    /**
     * Updates cached process PSS readings in KiB from an off-render-thread `Debug.MemoryInfo`
     * poll. Pass `-1` for any unmeasured field. Performs zero heap allocations.
     */
    fun updateProcessMemoryPssKb(
        nativePssKb: Int,
        graphicsPssKb: Int,
        totalPssKb: Int,
    ) {
        synchronized(lock) {
            latestNativePssKb = if (nativePssKb >= 0) nativePssKb else UNMEASURED_KB
            latestGraphicsPssKb = if (graphicsPssKb >= 0) graphicsPssKb else UNMEASURED_KB
            latestTotalPssKb = if (totalPssKb >= 0) totalPssKb else UNMEASURED_KB
        }
    }

    /**
     * Clears rolling frame and phase ring buffers on lifecycle transitions (`start`/`stop`),
     * preserving the latest off-thread PSS sample so memory telemetry stays available.
     */
    fun resetWindow() {
        synchronized(lock) {
            fmHead = 0
            fmCount = 0
            fmGpuHead = 0
            fmGpuCount = 0
            loopHead = 0
            loopCount = 0
            loopFrameSequence = 0L
            loopGpuHead = 0
            loopGpuCount = 0
            phaseHead = 0
            phaseCount = 0
            latestDrawCalls = 0
            latestTriangleCount = 0
            latestMainPassDrawCalls = 0
            latestMainPassTriangleCount = 0
            latestOffscreenDrawCalls = 0
            latestOffscreenTriangleCount = 0
        }
    }

    /**
     * Computes an immutable [Snapshot] of the current rolling window.
     *
     * Primary 3D viewport metrics are always computed exclusively from the 3D render-loop ring
     * buffers; optional Activity window `FrameMetrics` samples are computed independently and
     * exposed via [Snapshot.uiFrameTelemetry].
     */
    fun snapshot(nowNanos: Long = System.nanoTime()): Snapshot = synchronized(lock) {
        val count = loopCount
        val cpuFrameMs = meanMs(loopCpuDurationsNs, count)

        val p50Ms: Float
        val p95Ms: Float
        val p99Ms: Float
        var jankCount = 0
        if (count > 0) {
            System.arraycopy(loopDurationsNs, 0, sortScratchNs, 0, count)
            Arrays.sort(sortScratchNs, 0, count)
            p50Ms = percentileMs(sortScratchNs, count, 0.50)
            p95Ms = percentileMs(sortScratchNs, count, 0.95)
            p99Ms = percentileMs(sortScratchNs, count, 0.99)
            for (i in 0 until count) {
                if (loopJankFlags[i]) jankCount++
            }
        } else {
            p50Ms = 0f
            p95Ms = 0f
            p99Ms = 0f
        }
        val jankPercent = if (count > 0) (jankCount * 100f) / count else 0f

        var measuredLoopGpuSumNs = 0L
        var gpuCount = 0
        for (i in 0 until loopGpuCount) {
            if (loopFrameSequence - loopGpuSampleSeqs[i] < capacity) {
                val gNs = loopGpuSamplesNs[i]
                measuredLoopGpuSumNs += gNs
                sortScratchNs[gpuCount] = gNs
                gpuCount++
            }
        }
        val gpuFrameMs: Float
        val gpuSource: String?
        val gpuMeanMs: Float?
        val gpuP50Ms: Float?
        val gpuP95Ms: Float?
        if (gpuCount > 0) {
            gpuFrameMs = (measuredLoopGpuSumNs.toDouble() / (gpuCount.toDouble() * NANOS_PER_MS))
                .toFloat()
                .coerceAtLeast(0f)
            gpuSource = gpuDurationSourceLabel
            gpuMeanMs = gpuFrameMs
            Arrays.sort(sortScratchNs, 0, gpuCount)
            gpuP50Ms = percentileMs(sortScratchNs, gpuCount, 0.50)
            gpuP95Ms = percentileMs(sortScratchNs, gpuCount, 0.95)
        } else {
            gpuFrameMs = 0f
            gpuSource = null
            gpuMeanMs = null
            gpuP50Ms = null
            gpuP95Ms = null
        }

        val uiSnap: UiFrameSnapshot? = if (fmCount > 0) {
            System.arraycopy(fmDurationsNs, 0, sortScratchNs, 0, fmCount)
            Arrays.sort(sortScratchNs, 0, fmCount)
            val uiP50Ms = percentileMs(sortScratchNs, fmCount, 0.50)
            val uiP95Ms = percentileMs(sortScratchNs, fmCount, 0.95)
            val uiP99Ms = percentileMs(sortScratchNs, fmCount, 0.99)
            var uiJankCount = 0
            var measuredCpuSumNs = 0L
            var measuredCpuCount = 0
            var measuredGpuSumNs = 0L
            var measuredGpuCount = 0
            for (i in 0 until fmCount) {
                if (fmJankFlags[i]) uiJankCount++
                if (fmCpuMeasured[i]) {
                    measuredCpuSumNs += fmCpuDurationsNs[i]
                    measuredCpuCount++
                }
                if (fmGpuMeasured[i]) {
                    measuredGpuSumNs += fmGpuDurationsNs[i]
                    measuredGpuCount++
                }
            }
            val uiCpuMs = if (measuredCpuCount > 0) {
                (measuredCpuSumNs.toDouble() / (measuredCpuCount.toDouble() * NANOS_PER_MS))
                    .toFloat()
                    .coerceAtLeast(0f)
            } else {
                0f
            }
            val uiGpuMs = if (measuredGpuCount > 0) {
                (measuredGpuSumNs.toDouble() / (measuredGpuCount.toDouble() * NANOS_PER_MS))
                    .toFloat()
                    .coerceAtLeast(0f)
            } else {
                0f
            }
            val uiGpuMeanMs: Float?
            val uiGpuP50Ms: Float?
            val uiGpuP95Ms: Float?
            val uiGpuSource: String?
            if (fmGpuCount > 0) {
                uiGpuMeanMs = meanMs(fmGpuMeasuredDurationsNs, fmGpuCount)
                System.arraycopy(fmGpuMeasuredDurationsNs, 0, sortScratchNs, 0, fmGpuCount)
                Arrays.sort(sortScratchNs, 0, fmGpuCount)
                uiGpuP50Ms = percentileMs(sortScratchNs, fmGpuCount, 0.50)
                uiGpuP95Ms = percentileMs(sortScratchNs, fmGpuCount, 0.95)
                uiGpuSource = FramePerformanceTelemetry.GPU_SOURCE_WINDOW_FRAME_METRICS
            } else {
                uiGpuMeanMs = null
                uiGpuP50Ms = null
                uiGpuP95Ms = null
                uiGpuSource = null
            }
            UiFrameSnapshot(
                p50FrameMs = uiP50Ms,
                p95FrameMs = uiP95Ms,
                p99FrameMs = uiP99Ms,
                cpuFrameMs = uiCpuMs,
                gpuFrameMs = uiGpuMs,
                uiToSwapMs = meanMs(fmUiToSwapNs, fmCount),
                jankFrames = uiJankCount,
                sampleCount = fmCount,
                jankPercent = (uiJankCount * 100f) / fmCount,
                gpuDurationMeanMs = uiGpuMeanMs,
                gpuDurationP50Ms = uiGpuP50Ms,
                gpuDurationP95Ms = uiGpuP95Ms,
                gpuDurationSampleCount = fmGpuCount,
                gpuDurationSource = uiGpuSource,
            )
        } else {
            null
        }

        val texMb = bytesToMb(latestTextureBytes)
        val geomMb = bytesToMb(latestGeometryBytes)
        val shadowMb = bytesToMb(latestShadowBufferBytes)
        val trackedGpuMb = bytesToMb(latestTextureBytes + latestGeometryBytes + latestShadowBufferBytes)

        Snapshot(
            p50FrameMs = p50Ms,
            p95FrameMs = p95Ms,
            p99FrameMs = p99Ms,
            cpuFrameMs = cpuFrameMs,
            gpuFrameMs = gpuFrameMs,
            jankFrames = jankCount,
            sampleCount = count,
            jankPercent = jankPercent,
            uiToSwapMs = 0f,
            frameMetricsActive = uiSnap != null,
            uiFrameTelemetry = uiSnap,
            syncPhaseMs = meanMs(syncPhaseNs, phaseCount),
            avatarSkinPhaseMs = meanMs(avatarSkinPhaseNs, phaseCount),
            uiPhaseMs = meanMs(uiPhaseNs, phaseCount),
            swapPhaseMs = meanMs(swapPhaseNs, phaseCount),
            drawCalls = latestDrawCalls,
            triangleCount = latestTriangleCount,
            mainPassDrawCalls = latestMainPassDrawCalls,
            mainPassTriangleCount = latestMainPassTriangleCount,
            offscreenDrawCalls = latestOffscreenDrawCalls,
            offscreenTriangleCount = latestOffscreenTriangleCount,
            drawTelemetryScope = drawTelemetryScopeLabel,
            textureMemoryBytes = latestTextureBytes,
            geometryMemoryBytes = latestGeometryBytes,
            shadowBufferMemoryBytes = latestShadowBufferBytes,
            trackedGpuMemoryMb = trackedGpuMb,
            textureMemoryMb = texMb,
            geometryMemoryMb = geomMb,
            shadowBufferMemoryMb = shadowMb,
            nativePssMb = kbToMbOrUnmeasured(latestNativePssKb),
            graphicsPssMb = kbToMbOrUnmeasured(latestGraphicsPssKb),
            totalPssMb = kbToMbOrUnmeasured(latestTotalPssKb),
            gpuDurationMeanMs = gpuMeanMs,
            gpuDurationP50Ms = gpuP50Ms,
            gpuDurationP95Ms = gpuP95Ms,
            gpuDurationSampleCount = gpuCount,
            gpuDurationSource = gpuSource,
        )
    }

    /**
     * Converts the current 3D render-loop telemetry into a pure-Kotlin [FramePerformanceTelemetry]
     * for diagnostics export. Always reports [FramePerformanceTelemetry.SOURCE_RENDER_LOOP] and
     * keeps Compose/Activity HWUI metrics separated in [toUiDiagnosticsTelemetry].
     */
    fun toDiagnosticsTelemetry(
        fps: Int,
        targetFps: Int,
        meanFrameMs: Float,
        nowNanos: Long = System.nanoTime(),
        snapshot: Snapshot = snapshot(nowNanos),
    ): FramePerformanceTelemetry = FramePerformanceTelemetry(
        fps = fps,
        targetFps = targetFps,
        meanFrameMs = meanFrameMs,
        cpuFrameMs = snapshot.cpuFrameMs,
        gpuFrameMs = snapshot.gpuFrameMs,
        p50FrameMs = snapshot.p50FrameMs,
        p95FrameMs = snapshot.p95FrameMs,
        p99FrameMs = snapshot.p99FrameMs,
        jankFrames = snapshot.jankFrames,
        sampleCount = snapshot.sampleCount,
        jankPercent = snapshot.jankPercent,
        uiToSwapMs = 0f,
        source = FramePerformanceTelemetry.SOURCE_RENDER_LOOP,
        syncPhaseMs = snapshot.syncPhaseMs,
        avatarSkinPhaseMs = snapshot.avatarSkinPhaseMs,
        uiPhaseMs = snapshot.uiPhaseMs,
        swapPhaseMs = snapshot.swapPhaseMs,
        drawCalls = snapshot.drawCalls,
        triangleCount = snapshot.triangleCount,
        kTris = snapshot.kTris,
        mainPassDrawCalls = snapshot.mainPassDrawCalls,
        mainPassTriangleCount = snapshot.mainPassTriangleCount,
        offscreenDrawCalls = snapshot.offscreenDrawCalls,
        offscreenTriangleCount = snapshot.offscreenTriangleCount,
        drawTelemetryScope = snapshot.drawTelemetryScope,
        textureMemoryMb = snapshot.textureMemoryMb,
        geometryMemoryMb = snapshot.geometryMemoryMb,
        shadowBufferMemoryMb = snapshot.shadowBufferMemoryMb,
        trackedGpuMemoryMb = snapshot.trackedGpuMemoryMb,
        nativePssMb = snapshot.nativePssMb,
        graphicsPssMb = snapshot.graphicsPssMb,
        totalPssMb = snapshot.totalPssMb,
        gpuDurationMeanMs = snapshot.gpuDurationMeanMs,
        gpuDurationP50Ms = snapshot.gpuDurationP50Ms,
        gpuDurationP95Ms = snapshot.gpuDurationP95Ms,
        gpuDurationSampleCount = snapshot.gpuDurationSampleCount,
        gpuDurationSource = snapshot.gpuDurationSource,
    )

    /**
     * Converts optional Compose/Activity HWUI `FrameMetrics` samples into a pure-Kotlin
     * [UiFramePerformanceTelemetry] for diagnostics export, or returns `null` when no Activity
     * window `FrameMetrics` samples have been recorded.
     */
    fun toUiDiagnosticsTelemetry(
        nowNanos: Long = System.nanoTime(),
        snapshot: Snapshot = snapshot(nowNanos),
    ): UiFramePerformanceTelemetry? {
        val ui = snapshot.uiFrameTelemetry ?: return null
        return UiFramePerformanceTelemetry(
            cpuFrameMs = ui.cpuFrameMs,
            gpuFrameMs = ui.gpuFrameMs,
            p50FrameMs = ui.p50FrameMs,
            p95FrameMs = ui.p95FrameMs,
            p99FrameMs = ui.p99FrameMs,
            uiToSwapMs = ui.uiToSwapMs,
            jankFrames = ui.jankFrames,
            sampleCount = ui.sampleCount,
            jankPercent = ui.jankPercent,
            source = FramePerformanceTelemetry.SOURCE_FRAME_METRICS,
            gpuDurationMeanMs = ui.gpuDurationMeanMs,
            gpuDurationP50Ms = ui.gpuDurationP50Ms,
            gpuDurationP95Ms = ui.gpuDurationP95Ms,
            gpuDurationSampleCount = ui.gpuDurationSampleCount,
            gpuDurationSource = ui.gpuDurationSource,
        )
    }

    companion object {
        const val DEFAULT_WINDOW_SIZE: Int = 120
        const val MIN_WINDOW_SIZE: Int = 16
        const val MAX_WINDOW_SIZE: Int = 600
        const val UNMEASURED_KB: Int = -1
        const val UNMEASURED_DURATION_NS: Long = -1L
        private const val BYTES_PER_MB: Double = 1024.0 * 1024.0
        private const val NANOS_PER_MS: Double = 1_000_000.0

        private fun percentileMs(sortedNanos: LongArray, count: Int, quantile: Double): Float {
            if (count <= 0) return 0f
            val rank = ceil(quantile * count).toInt().coerceIn(1, count) - 1
            return (sortedNanos[rank] / NANOS_PER_MS).toFloat().coerceAtLeast(0f)
        }

        private fun meanMs(values: LongArray, count: Int): Float {
            if (count <= 0) return 0f
            var sum = 0L
            for (i in 0 until count) {
                sum += values[i]
            }
            return (sum.toDouble() / (count.toDouble() * NANOS_PER_MS)).toFloat().coerceAtLeast(0f)
        }

        internal fun bytesToMb(bytes: Long): Int {
            if (bytes <= 0L) return 0
            return (bytes / BYTES_PER_MB).roundToInt()
        }

        private fun kbToMbOrUnmeasured(kb: Int): Int {
            if (kb < 0) return FramePerformanceTelemetry.UNMEASURED_PSS_MB
            return (kb / 1024.0).roundToInt()
        }
    }
}
