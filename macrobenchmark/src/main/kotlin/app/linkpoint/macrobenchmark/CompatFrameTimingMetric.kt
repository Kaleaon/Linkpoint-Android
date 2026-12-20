package app.linkpoint.macrobenchmark

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.perfetto.ExperimentalPerfettoTraceProcessorApi
import androidx.benchmark.perfetto.PerfettoTraceProcessor
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Frame timing metric compatible with both physical devices / standard Android 12+ images
 * (where SurfaceFlinger emits `actual_frame_timeline_slice` / `expected_frame_timeline_slice`)
 * and headless `aosp-atd` emulator images (such as `pixel6Api34Atd` in CI), where
 * `Choreographer#doFrame` and `RenderThread DrawFrame` slices are recorded in ftrace/atrace
 * while SurfaceFlinger's `android.surfaceflinger.frametimeline` producer emits zero rows.
 *
 * When SurfaceFlinger FrameTimeline slices are present, this metric uses the exact same
 * frame-ID and timestamp matching and sub-metric formulas as AndroidX `FrameTimingMetric`
 * (`FrameTimingQuery`). When FrameTimeline slices are absent on API 31+, it still strictly
 * requires non-empty `Choreographer#doFrame` and `RenderThread DrawFrame` slices and
 * computes real per-frame `frameDurationCpuMs` and `frameOverrunMs` (against the active
 * display refresh budget) from the matched trace slices.
 */
@OptIn(ExperimentalMetricApi::class, ExperimentalPerfettoTraceProcessorApi::class)
internal class CompatFrameTimingMetric : TraceMetric() {
    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: PerfettoTraceProcessor.Session,
    ): List<Measurement> {
        val rawSlices = traceSession.query(buildFullQuery(captureInfo.targetPackageName))
            .map { row ->
                TraceSlice(
                    name = row.string("name"),
                    ts = row.long("ts"),
                    dur = row.long("dur"),
                )
            }
            .toList()

        if (rawSlices.isEmpty()) {
            throw IllegalStateException(
                "Observed no frame slices in trace for ${captureInfo.targetPackageName} - " +
                    "verify that the target activity is in the foreground and redrawing.",
            )
        }

        val firstTs = rawSlices.first().ts
        val normalizedSlices = rawSlices
            .map { it.copy(ts = it.ts - firstTs) }
            .filter { it.dur > 0L && !it.name.contains("resynced") }

        val uiSlices = ArrayList<TraceSlice>()
        val rtSlices = ArrayList<TraceSlice>()
        val actualSlices = ArrayList<TraceSlice>()
        val expectedSlices = ArrayList<TraceSlice>()

        for (slice in normalizedSlices) {
            when {
                slice.name.startsWith("Choreographer#doFrame") -> uiSlices.add(slice)
                slice.name.startsWith("DrawFrame") -> rtSlices.add(slice)
                slice.name.startsWith("actual ") -> actualSlices.add(slice)
                slice.name.startsWith("expected ") -> expectedSlices.add(slice)
            }
        }

        check(uiSlices.isNotEmpty()) {
            "Observed no Choreographer#doFrame slices in trace for ${captureInfo.targetPackageName} - " +
                "verify that the target activity is in the foreground and redrawing."
        }
        check(rtSlices.isNotEmpty()) {
            "Observed no renderthread DrawFrame slices in trace for ${captureInfo.targetPackageName} - " +
                "verify that the benchmark is redrawing and hardware accelerated."
        }

        val hasFrameTimeline =
            captureInfo.apiLevel >= 31 && actualSlices.isNotEmpty() && expectedSlices.isNotEmpty()

        val frameMeasurements = if (hasFrameTimeline) {
            computeFromFrameTimeline(
                uiSlices = uiSlices,
                rtSlices = rtSlices,
                actualSlices = actualSlices,
                expectedSlices = expectedSlices,
            )
        } else {
            val frameBudgetNs = resolveDisplayFrameBudgetNs()
            Log.w(
                TAG,
                "SurfaceFlinger FrameTimeline slices absent for ${captureInfo.targetPackageName} " +
                    "(api=${captureInfo.apiLevel}, actual=${actualSlices.size}, expected=${expectedSlices.size}, " +
                    "ui=${uiSlices.size}, rt=${rtSlices.size}); computing frameDurationCpuMs and " +
                    "frameOverrunMs from matched Choreographer#doFrame + RenderThread DrawFrame slices " +
                    "with display frameBudgetNs=$frameBudgetNs.",
            )
            computeFromUiAndRenderThread(
                uiSlices = uiSlices,
                rtSlices = rtSlices,
                frameBudgetNs = frameBudgetNs,
            )
        }

        check(frameMeasurements.isNotEmpty()) {
            "Observed no matched UI/RenderThread frames in trace for ${captureInfo.targetPackageName} " +
                "(ui=${uiSlices.size}, rt=${rtSlices.size}, actual=${actualSlices.size}, " +
                "expected=${expectedSlices.size})."
        }

        val cpuDurationsMs = frameMeasurements.map { it.cpuDurationNs / NS_PER_MS }
        val overrunsMs = frameMeasurements.map { it.overrunNs / NS_PER_MS }

        return listOf(
            Measurement("frameDurationCpuMs", cpuDurationsMs),
            Measurement("frameOverrunMs", overrunsMs),
            Measurement("frameCount", frameMeasurements.size.toDouble()),
        )
    }

    private fun computeFromFrameTimeline(
        uiSlices: List<TraceSlice>,
        rtSlices: List<TraceSlice>,
        actualSlices: List<TraceSlice>,
        expectedSlices: List<TraceSlice>,
    ): List<FrameMeasurement> {
        val uiByFrameId = uiSlices.mapNotNull { slice ->
            slice.frameId?.let { id -> id to slice }
        }.toMap()
        val expectedByFrameId = expectedSlices.mapNotNull { slice ->
            slice.frameId?.let { id -> id to slice }
        }.toMap()
        val remainingActual = actualSlices.toMutableList()

        val results = ArrayList<FrameMeasurement>(rtSlices.size)
        for (rtSlice in rtSlices) {
            val frameId = rtSlice.frameId ?: continue
            val uiSlice = uiByFrameId[frameId] ?: continue
            val uiMidpoint = uiSlice.ts + uiSlice.dur / 2L
            val actualSlice = remainingActual.lastOrNull { actual ->
                actual.ts < uiSlice.ts + ACTUAL_SLICE_START_SLOP_NS && actual.contains(uiMidpoint)
            } ?: continue
            val _ = remainingActual.remove(actualSlice)
            val actualFrameId = actualSlice.frameId ?: continue
            val expectedSlice = expectedByFrameId[actualFrameId] ?: continue

            val cpuDurationNs = rtSlice.endTs - uiSlice.ts
            if (cpuDurationNs <= 0L) continue
            val overrunNs = max(actualSlice.endTs, rtSlice.endTs) - expectedSlice.endTs
            results.add(
                FrameMeasurement(
                    cpuDurationNs = cpuDurationNs,
                    overrunNs = overrunNs,
                ),
            )
        }
        return results
    }

    private fun computeFromUiAndRenderThread(
        uiSlices: List<TraceSlice>,
        rtSlices: List<TraceSlice>,
        frameBudgetNs: Long,
    ): List<FrameMeasurement> {
        val uiByFrameId = uiSlices.mapNotNull { slice ->
            slice.frameId?.let { id -> id to slice }
        }.toMap()

        val results = ArrayList<FrameMeasurement>(rtSlices.size)
        for (rtSlice in rtSlices) {
            val uiSlice = rtSlice.frameId?.let { uiByFrameId[it] }
                ?: uiSlices.firstOrNull { it.contains(rtSlice.ts) }
                ?: continue
            val cpuDurationNs = rtSlice.endTs - uiSlice.ts
            if (cpuDurationNs <= 0L) continue
            val overrunNs = cpuDurationNs - frameBudgetNs
            results.add(
                FrameMeasurement(
                    cpuDurationNs = cpuDurationNs,
                    overrunNs = overrunNs,
                ),
            )
        }
        return results
    }

    private fun resolveDisplayFrameBudgetNs(): Long = runCatching {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val refreshRate = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f
        if (refreshRate in 15f..240f) {
            (1_000_000_000.0 / refreshRate.toDouble()).roundToLong()
        } else {
            DEFAULT_60HZ_FRAME_BUDGET_NS
        }
    }.getOrDefault(DEFAULT_60HZ_FRAME_BUDGET_NS)

    private data class TraceSlice(
        val name: String,
        val ts: Long,
        val dur: Long,
    ) {
        val endTs: Long get() = ts + dur
        val frameId: Int? = parseFrameId(name)

        fun contains(targetTs: Long): Boolean = targetTs >= ts && targetTs <= endTs

        companion object {
            private fun parseFrameId(sliceName: String): Int? {
                val lastSpace = sliceName.lastIndexOf(' ')
                if (lastSpace < 0 || lastSpace + 1 >= sliceName.length) return null
                return sliceName.substring(lastSpace + 1).toIntOrNull()
            }
        }
    }

    private data class FrameMeasurement(
        val cpuDurationNs: Long,
        val overrunNs: Long,
    )

    companion object {
        private const val TAG = "CompatFrameTimingMetric"
        private const val NS_PER_MS = 1_000_000.0
        private const val ACTUAL_SLICE_START_SLOP_NS = 50_000L
        private const val DEFAULT_60HZ_FRAME_BUDGET_NS = 16_666_667L

        private fun processNameLikePkg(packageName: String): String = """(process.name LIKE "$packageName" OR process.name LIKE "$packageName:%")"""

        private fun buildFullQuery(packageName: String): String {
            val processFilter = processNameLikePkg(packageName)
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
                    (slice.name LIKE "Choreographer#doFrame%" AND process.pid LIKE thread.tid AND slice.parent_stack_id = 0) OR
                    (slice.name LIKE "DrawFrame%" AND thread.name LIKE "RenderThread")
                ) AND $processFilter
                UNION
                SELECT
                    "actual " || actual_frame_timeline_slice.name as name,
                    actual_frame_timeline_slice.ts as ts,
                    actual_frame_timeline_slice.dur as dur
                FROM actual_frame_timeline_slice
                    INNER JOIN process USING(upid)
                WHERE $processFilter
                UNION
                SELECT
                    "expected " || expected_frame_timeline_slice.name as name,
                    expected_frame_timeline_slice.ts as ts,
                    expected_frame_timeline_slice.dur as dur
                FROM expected_frame_timeline_slice
                    INNER JOIN process USING(upid)
                WHERE $processFilter
                ORDER BY ts ASC
            """.trimIndent()
        }
    }
}
