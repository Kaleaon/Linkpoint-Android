package app.linkpoint.macrobenchmark

import android.util.Log
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.perfetto.ExperimentalPerfettoTraceProcessorApi
import androidx.benchmark.perfetto.PerfettoTraceProcessor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Frame-timing [TraceMetric] that mirrors AndroidX `FrameTimingMetric` (`frameDurationCpuMs`,
 * `frameOverrunMs`, and `frameCount`) while remaining functional on headless `aosp-atd`
 * emulators where SurfaceFlinger's `android.surfaceflinger.frametimeline` Perfetto data source
 * emits zero `expected_frame_timeline_slice` / `actual_frame_timeline_slice` rows.
 *
 * - When SurfaceFlinger FrameTimeline slices are present (physical devices and full Android
 *   API 31+ system images), frame durations and overruns are computed identically to AndroidX
 *   `FrameTimingQuery`:
 *   - `frameDurationCpuMs = (rtSlice.endTs - uiSlice.ts) / 1e6`
 *   - `frameOverrunMs = (max(actualSlice.endTs, rtSlice.endTs) - expectedSlice.endTs) / 1e6`
 * - When SurfaceFlinger FrameTimeline slices are absent (e.g. `aosp-atd` API 34), this metric
 *   still strictly requires both `Choreographer#doFrame` (UI thread) and `DrawFrame`
 *   (`RenderThread`) slices to be present, pairs them via frame ID or timestamp containment
 *   (matching AndroidX's pre-API-31 `FrameTimingQuery` path), and computes:
 *   - `frameDurationCpuMs = (max(uiSlice.endTs, rtSlice.endTs) - uiSlice.ts) / 1e6`
 *   - `frameOverrunMs = frameDurationCpuMs - 16.666667` (60 Hz vsync budget)
 */
@OptIn(ExperimentalMetricApi::class, ExperimentalPerfettoTraceProcessorApi::class)
internal class ResilientFrameTimingMetric : TraceMetric() {
    enum class TimingSource(val label: String, val excludesGpuLatency: Boolean) {
        SURFACE_FLINGER_FRAME_TIMELINE("surfaceflinger_frametimeline", excludesGpuLatency = false),
        CPU_ONLY_FALLBACK("cpu_only_fallback_no_gpu_latency", excludesGpuLatency = true),
    }

    @Volatile
    var lastTimingSource: TimingSource? = null
        private set

    @Volatile
    var lastRendererFrameCount: Int = 0
        private set

    private val accumulatedRendererFrameCount = AtomicInteger(0)

    val totalRendererFrameCount: Int
        get() = accumulatedRendererFrameCount.get()

    private data class TraceSlice(
        val name: String,
        val ts: Long,
        val dur: Long,
    ) {
        val endTs: Long
            get() = ts + dur

        fun contains(timestamp: Long): Boolean = timestamp in ts..endTs

        fun frameIdOrNull(): Long? = name.substringAfterLast(' ').toLongOrNull()
    }

    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: PerfettoTraceProcessor.Session,
    ): List<Measurement> {
        val pkg = captureInfo.targetPackageName
        val rawSlices = traceSession
            .query(buildQuery(pkg))
            .map { row ->
                TraceSlice(
                    name = row.string("name"),
                    ts = row.long("ts"),
                    dur = row.long("dur"),
                )
            }
            .filter { it.dur > 0L }
            .toList()

        val uiSlices = ArrayList<TraceSlice>()
        val rtSlices = ArrayList<TraceSlice>()
        val actualSlices = ArrayList<TraceSlice>()
        val expectedSlices = ArrayList<TraceSlice>()
        val rendererFrameDurationsMs = ArrayList<Double>()
        val rendererRenderDurationsMs = ArrayList<Double>()
        val rendererGpuSwapDurationsMs = ArrayList<Double>()
        val rendererSceneSyncDurationsMs = ArrayList<Double>()
        val rendererAvatarSkinDurationsMs = ArrayList<Double>()
        val rendererGpuTextureUploadDurationsMs = ArrayList<Double>()
        val rendererTextureDecodeDurationsMs = ArrayList<Double>()
        val rendererMeshDecodeDurationsMs = ArrayList<Double>()

        for (slice in rawSlices) {
            when {
                slice.name.startsWith(PREFIX_UI) -> {
                    val _ = uiSlices.add(slice)
                }

                slice.name.startsWith(PREFIX_RT) -> {
                    val _ = rtSlices.add(slice)
                }

                slice.name.startsWith(PREFIX_ACTUAL) -> {
                    val _ = actualSlices.add(slice)
                }

                slice.name.startsWith(PREFIX_EXPECTED) -> {
                    val _ = expectedSlices.add(slice)
                }

                slice.name == SLICE_LINKPOINT_FRAME -> {
                    val _ = rendererFrameDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_RENDER -> {
                    val _ = rendererRenderDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_GPU_SUBMIT_SWAP -> {
                    val _ = rendererGpuSwapDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_SCENE_SYNC -> {
                    val _ = rendererSceneSyncDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_AVATAR_SKIN -> {
                    val _ = rendererAvatarSkinDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_GPU_TEXTURE_UPLOAD -> {
                    val _ = rendererGpuTextureUploadDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_TEXTURE_DECODE -> {
                    val _ = rendererTextureDecodeDurationsMs.add(slice.dur / NS_PER_MS)
                }

                slice.name == SLICE_LINKPOINT_MESH_DECODE -> {
                    val _ = rendererMeshDecodeDurationsMs.add(slice.dur / NS_PER_MS)
                }
            }
        }

        check(uiSlices.isNotEmpty()) {
            "Observed no Choreographer#doFrame slices in trace for $pkg — " +
                "verify that the target activity is in the foreground and actively redrawing."
        }
        check(rtSlices.isNotEmpty()) {
            "Observed no RenderThread DrawFrame slices in trace for $pkg — " +
                "verify that the benchmark is redrawing and hardware accelerated."
        }

        val cpuDurationsMs = ArrayList<Double>()
        val overrunsMs = ArrayList<Double>()
        var usedSurfaceFlingerFrameTimeline = false

        if (captureInfo.apiLevel >= 31 && actualSlices.isNotEmpty() && expectedSlices.isNotEmpty()) {
            val actualById = HashMap<Long, TraceSlice>(actualSlices.size)
            for (slice in actualSlices) {
                val id = slice.frameIdOrNull() ?: continue
                val _ = actualById.put(id, slice)
            }
            val expectedById = HashMap<Long, TraceSlice>(expectedSlices.size)
            for (slice in expectedSlices) {
                val id = slice.frameIdOrNull() ?: continue
                val _ = expectedById.put(id, slice)
            }
            val uiById = HashMap<Long, TraceSlice>(uiSlices.size)
            for (slice in uiSlices) {
                val id = slice.frameIdOrNull() ?: continue
                val _ = uiById.put(id, slice)
            }

            for (rtSlice in rtSlices) {
                val frameId = rtSlice.frameIdOrNull() ?: continue
                val uiSlice = uiById[frameId] ?: uiSlices.firstOrNull { it.contains(rtSlice.ts) } ?: continue
                val actualSlice = actualById[frameId] ?: continue
                val expectedSlice = expectedById[frameId] ?: continue

                val cpuNs = maxOf(uiSlice.endTs, rtSlice.endTs) - uiSlice.ts
                val overrunNs = maxOf(actualSlice.endTs, rtSlice.endTs) - expectedSlice.endTs
                val _ = cpuDurationsMs.add(cpuNs / NS_PER_MS)
                val _ = overrunsMs.add(overrunNs / NS_PER_MS)
            }
            usedSurfaceFlingerFrameTimeline = cpuDurationsMs.isNotEmpty()
        }

        val usedCpuFallback: Boolean
        if (!usedSurfaceFlingerFrameTimeline) {
            usedCpuFallback = true
            lastTimingSource = TimingSource.CPU_ONLY_FALLBACK
            Log.w(
                TAG,
                "timingSource=${TimingSource.CPU_ONLY_FALLBACK.label}: " +
                    "SurfaceFlinger FrameTimeline slices unavailable for $pkg on API ${captureInfo.apiLevel} " +
                    "(frameTimingGpuBacked=0.0, ui=${uiSlices.size}, rt=${rtSlices.size}, " +
                    "actual=${actualSlices.size}, expected=${expectedSlices.size}, " +
                    "rendererFrame=${rendererFrameDurationsMs.size}, " +
                    "rendererRender=${rendererRenderDurationsMs.size}, " +
                    "rendererGpuSwap=${rendererGpuSwapDurationsMs.size}); " +
                    "falling back to Choreographer+RenderThread pairing " +
                    "(GPU and presentation latency excluded).",
            )
            val uiById = HashMap<Long, TraceSlice>(uiSlices.size)
            for (slice in uiSlices) {
                val id = slice.frameIdOrNull() ?: continue
                val _ = uiById.put(id, slice)
            }
            for (rtSlice in rtSlices) {
                val frameId = rtSlice.frameIdOrNull()
                val uiSlice =
                    (if (frameId != null) uiById[frameId] else null)
                        ?: uiSlices.firstOrNull { it.contains(rtSlice.ts) }
                        ?: continue
                val cpuMs = (maxOf(uiSlice.endTs, rtSlice.endTs) - uiSlice.ts) / NS_PER_MS
                val overrunMs = cpuMs - DEFAULT_VSYNC_BUDGET_MS
                val _ = cpuDurationsMs.add(cpuMs)
                val _ = overrunsMs.add(overrunMs)
            }
        } else {
            usedCpuFallback = false
            lastTimingSource = TimingSource.SURFACE_FLINGER_FRAME_TIMELINE
            Log.i(
                TAG,
                "timingSource=${TimingSource.SURFACE_FLINGER_FRAME_TIMELINE.label}: " +
                    "paired ${cpuDurationsMs.size} SurfaceFlinger FrameTimeline frame(s) for $pkg " +
                    "on API ${captureInfo.apiLevel} (frameTimingGpuBacked=1.0, " +
                    "rendererFrame=${rendererFrameDurationsMs.size}, " +
                    "rendererRender=${rendererRenderDurationsMs.size}, " +
                    "rendererGpuSwap=${rendererGpuSwapDurationsMs.size}, " +
                    "GPU and presentation latency included).",
            )
        }

        check(cpuDurationsMs.isNotEmpty()) {
            "Observed ui=${uiSlices.size} and rt=${rtSlices.size} slices for $pkg, " +
                "but could not pair any Choreographer#doFrame and DrawFrame slices."
        }

        val rendererFrames = rendererFrameDurationsMs.size
        lastRendererFrameCount = rendererFrames
        val _ = accumulatedRendererFrameCount.addAndGet(rendererFrames)

        val measurements = ArrayList<Measurement>(14)
        val _ = measurements.add(Measurement("frameDurationCpuMs", cpuDurationsMs))
        val _ = measurements.add(Measurement("frameOverrunMs", overrunsMs))
        val _ = measurements.add(Measurement("frameCount", cpuDurationsMs.size.toDouble()))
        val _ = measurements.add(Measurement(METRIC_GPU_BACKED, if (usedSurfaceFlingerFrameTimeline) 1.0 else 0.0))
        val _ = measurements.add(Measurement(METRIC_CPU_FALLBACK, if (usedCpuFallback) 1.0 else 0.0))
        if (rendererFrameDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_FRAME_DURATION_MS, rendererFrameDurationsMs))
            val _ = measurements.add(Measurement(METRIC_RENDERER_FRAME_COUNT, rendererFrameDurationsMs.size.toDouble()))
        }
        if (rendererRenderDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_RENDER_DURATION_MS, rendererRenderDurationsMs))
        }
        if (rendererGpuSwapDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_GPU_SUBMIT_SWAP_DURATION_MS, rendererGpuSwapDurationsMs))
        }
        if (rendererSceneSyncDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_SCENE_SYNC_DURATION_MS, rendererSceneSyncDurationsMs))
        }
        if (rendererAvatarSkinDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_AVATAR_SKIN_DURATION_MS, rendererAvatarSkinDurationsMs))
        }
        if (rendererGpuTextureUploadDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_GPU_TEXTURE_UPLOAD_DURATION_MS, rendererGpuTextureUploadDurationsMs))
        }
        if (rendererTextureDecodeDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_TEXTURE_DECODE_DURATION_MS, rendererTextureDecodeDurationsMs))
        }
        if (rendererMeshDecodeDurationsMs.isNotEmpty()) {
            val _ = measurements.add(Measurement(METRIC_RENDERER_MESH_DECODE_DURATION_MS, rendererMeshDecodeDurationsMs))
        }
        return measurements
    }

    companion object {
        internal const val METRIC_CPU_FALLBACK = "frameTimingCpuFallback"
        internal const val METRIC_RENDERER_FRAME_DURATION_MS = "rendererFrameDurationMs"
        internal const val METRIC_RENDERER_FRAME_COUNT = "rendererFrameCount"
        internal const val METRIC_RENDERER_RENDER_DURATION_MS = "rendererRenderDurationMs"
        internal const val METRIC_RENDERER_GPU_SUBMIT_SWAP_DURATION_MS = "rendererGpuSubmitSwapDurationMs"
        internal const val METRIC_RENDERER_SCENE_SYNC_DURATION_MS = "rendererSceneSyncDurationMs"
        internal const val METRIC_RENDERER_AVATAR_SKIN_DURATION_MS = "rendererAvatarSkinDurationMs"
        internal const val METRIC_RENDERER_GPU_TEXTURE_UPLOAD_DURATION_MS = "rendererGpuTextureUploadDurationMs"
        internal const val METRIC_RENDERER_TEXTURE_DECODE_DURATION_MS = "rendererTextureDecodeDurationMs"
        internal const val METRIC_RENDERER_MESH_DECODE_DURATION_MS = "rendererMeshDecodeDurationMs"
        private const val TAG = "ResilientFrameTiming"
        const val METRIC_GPU_BACKED = "frameTimingGpuBacked"
        private const val PREFIX_UI = "Choreographer#doFrame"
        private const val PREFIX_RT = "DrawFrame"
        private const val PREFIX_ACTUAL = "actual "
        private const val PREFIX_EXPECTED = "expected "
        private const val SLICE_LINKPOINT_FRAME = "Linkpoint.Frame"
        private const val SLICE_LINKPOINT_RENDER = "Linkpoint.Render"
        private const val SLICE_LINKPOINT_GPU_SUBMIT_SWAP = "Linkpoint.GpuSubmitSwap"
        private const val SLICE_LINKPOINT_SCENE_SYNC = "Linkpoint.SceneSync"
        private const val SLICE_LINKPOINT_AVATAR_SKIN = "Linkpoint.AvatarSkin"
        private const val SLICE_LINKPOINT_GPU_TEXTURE_UPLOAD = "Linkpoint.GpuTextureUpload"
        private const val SLICE_LINKPOINT_TEXTURE_DECODE = "Linkpoint.TextureDecode"
        private const val SLICE_LINKPOINT_MESH_DECODE = "Linkpoint.MeshDecode"
        private const val NS_PER_MS = 1_000_000.0
        private const val DEFAULT_VSYNC_BUDGET_MS = 1_000.0 / 60.0

        private fun processNameLikePkg(pkg: String): String = "(process.name LIKE \"$pkg\" OR process.name LIKE \"$pkg:%\")"

        private fun buildQuery(pkg: String): String {
            val pkgPredicate = processNameLikePkg(pkg)
            return """
                SELECT
                    slice.name as name,
                    slice.ts as ts,
                    slice.dur as dur
                FROM slice
                    INNER JOIN thread_track on slice.track_id = thread_track.id
                    INNER JOIN thread USING(utid)
                    INNER JOIN process USING(upid)
                WHERE (
                    ( slice.name LIKE "Choreographer#doFrame%" AND process.pid LIKE thread.tid AND slice.parent_stack_id = 0 ) OR
                    ( slice.name LIKE "DrawFrame%" AND thread.name LIKE "RenderThread" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_FRAME" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_RENDER" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_GPU_SUBMIT_SWAP" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_SCENE_SYNC" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_AVATAR_SKIN" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_GPU_TEXTURE_UPLOAD" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_TEXTURE_DECODE" ) OR
                    ( slice.name = "$SLICE_LINKPOINT_MESH_DECODE" )
                ) AND $pkgPredicate
                UNION
                SELECT
                    "actual " || actual_frame_timeline_slice.name as name,
                    actual_frame_timeline_slice.ts as ts,
                    actual_frame_timeline_slice.dur as dur
                FROM actual_frame_timeline_slice
                    INNER JOIN process USING(upid)
                WHERE $pkgPredicate
                UNION
                SELECT
                    "expected " || expected_frame_timeline_slice.name as name,
                    expected_frame_timeline_slice.ts as ts,
                    expected_frame_timeline_slice.dur as dur
                FROM expected_frame_timeline_slice
                    INNER JOIN process USING(upid)
                WHERE $pkgPredicate
                ORDER BY ts ASC
            """.trimIndent()
        }
    }
}
