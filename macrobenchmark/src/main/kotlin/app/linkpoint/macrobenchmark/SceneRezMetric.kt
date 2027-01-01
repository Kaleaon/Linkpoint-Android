package app.linkpoint.macrobenchmark

import android.util.Log
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.perfetto.ExperimentalPerfettoTraceProcessorApi
import androidx.benchmark.perfetto.PerfettoTraceProcessor

/**
 * Perfetto [TraceMetric] that measures end-to-end 3D scene rez latency:
 * - [METRIC_TIME_TO_FIRST_3D_FRAME_MS]: elapsed time from activity launch to the first
 *   `Linkpoint.First3DFrame` completion milestone on initial launch (falling back to the first
 *   `Linkpoint.Frame` slice when the renderer surface was already initialized), or from
 *   `Linkpoint.SceneRezWindowStart` to the first post-transition `Linkpoint.RegionFirst3DFrame`
 *   completion milestone for teleport and region-crossing flows.
 * - [METRIC_SCENE_REZ_90_MS]: elapsed time until 90% of expected unique region textures, meshes,
 *   PBR materials, and legacy materials have been fetched.
 * - [METRIC_SCENE_REZ_100_MS]: elapsed time until 100% of expected unique region assets have
 *   converged (`Linkpoint.SceneRezConverged` trace milestone after `startTs` or
 *   `RegionRezConvergenceSnapshot.rez100DurationMs`; never aliased to 90% convergence).
 *
 * Shares process-filtering and slice helpers with [ResilientFrameTimingMetric].
 */
@OptIn(ExperimentalMetricApi::class, ExperimentalPerfettoTraceProcessorApi::class)
internal class SceneRezMetric(
    private val requireFullConvergence: Boolean = true,
    private val convergenceSnapshotProvider: () -> RegionRezConvergenceSnapshot? = { null },
) : TraceMetric() {

    internal data class SceneRezResult(
        val timeToFirst3DFrameMs: Double,
        val sceneRez90Ms: Double,
        val sceneRez100Ms: Double,
        val usedFirst3DFrameSlice: Boolean,
        val usedPerfettoConvergedSlice: Boolean,
    )

    @Volatile
    var lastResult: SceneRezResult? = null
        private set

    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: PerfettoTraceProcessor.Session,
    ): List<Measurement> {
        val pkg = captureInfo.targetPackageName
        val slices = traceSession
            .query(buildSliceQuery(pkg))
            .map { row ->
                ResilientFrameTimingMetric.TraceSlice(
                    name = row.string("name"),
                    ts = row.long("ts"),
                    dur = row.long("dur"),
                )
            }
            .filter { it.dur >= 0L }
            .toList()

        val traceStartTs = traceSession
            .query(TRACE_BOUNDS_QUERY)
            .map { row -> row.long("start_ts") }
            .firstOrNull()

        val snapshot = convergenceSnapshotProvider()
        val result = computeRezResult(
            pkg = pkg,
            slices = slices,
            traceStartTs = traceStartTs,
            convergenceSnapshot = snapshot,
            requireFullConvergence = requireFullConvergence,
        )
        lastResult = result
        Log.i(
            TAG,
            "SceneRezMetric for $pkg: timeToFirst3DFrameMs=${result.timeToFirst3DFrameMs}, " +
                "sceneRez90Ms=${result.sceneRez90Ms}, sceneRez100Ms=${result.sceneRez100Ms} " +
                "(first3DFrameSlice=${result.usedFirst3DFrameSlice}, " +
                "perfettoConvergedSlice=${result.usedPerfettoConvergedSlice})",
        )
        return listOf(
            Measurement(METRIC_TIME_TO_FIRST_3D_FRAME_MS, result.timeToFirst3DFrameMs),
            Measurement(METRIC_SCENE_REZ_90_MS, result.sceneRez90Ms),
            Measurement(METRIC_SCENE_REZ_100_MS, result.sceneRez100Ms),
        )
    }

    companion object {
        private const val TAG = "SceneRezMetric"
        internal const val METRIC_TIME_TO_FIRST_3D_FRAME_MS = "timeToFirst3DFrameMs"
        internal const val METRIC_SCENE_REZ_90_MS = "sceneRez90Ms"
        internal const val METRIC_SCENE_REZ_100_MS = "sceneRez100Ms"

        private const val SLICE_FIRST_3D_FRAME = "Linkpoint.First3DFrame"
        private const val SLICE_REGION_FIRST_3D_FRAME = "Linkpoint.RegionFirst3DFrame"
        private const val SLICE_SCENE_REZ_WINDOW_START = BenchmarkWorkloadServer.SECTION_SCENE_REZ_WINDOW_START
        private const val SLICE_SCENE_REZ_CONVERGED = BenchmarkWorkloadServer.SECTION_SCENE_REZ_CONVERGED
        private const val SLICE_FRAME = "Linkpoint.Frame"
        private const val SLICE_BIND_APPLICATION = "bindApplication"
        private const val SLICE_ACTIVITY_START = "activityStart"
        private const val PREFIX_UI = "Choreographer#doFrame"
        private const val MIN_POSITIVE_MS = 0.001

        internal const val TRACE_BOUNDS_QUERY = "SELECT start_ts FROM trace_bounds LIMIT 1"

        internal fun buildSliceQuery(pkg: String): String {
            val pkgPredicate = ResilientFrameTimingMetric.processNameLikePkg(pkg)
            return """
                SELECT
                    slice.name as name,
                    slice.ts as ts,
                    slice.dur as dur
                FROM slice
                INNER JOIN thread_track ON slice.track_id = thread_track.id
                INNER JOIN thread USING(utid)
                INNER JOIN process USING(upid)
                WHERE
                    slice.dur >= 0 AND (
                        slice.name = "$SLICE_SCENE_REZ_WINDOW_START" OR
                        slice.name = "$SLICE_SCENE_REZ_CONVERGED" OR (
                            $pkgPredicate AND (
                                slice.name = "$SLICE_FIRST_3D_FRAME" OR
                                slice.name = "$SLICE_REGION_FIRST_3D_FRAME" OR
                                slice.name = "$SLICE_FRAME" OR
                                slice.name = "launching: $pkg" OR
                                slice.name = "$SLICE_BIND_APPLICATION" OR
                                slice.name = "$SLICE_ACTIVITY_START" OR
                                slice.name LIKE "$PREFIX_UI%"
                            )
                        )
                    )
                ORDER BY slice.ts ASC
            """.trimIndent()
        }

        internal fun computeRezResult(
            pkg: String,
            slices: List<ResilientFrameTimingMetric.TraceSlice>,
            traceStartTs: Long?,
            convergenceSnapshot: RegionRezConvergenceSnapshot?,
            requireFullConvergence: Boolean = true,
        ): SceneRezResult {
            val launchPrefix = "launching: $pkg"
            val launchAnchorTs = slices
                .firstOrNull {
                    it.name == launchPrefix ||
                        it.name == SLICE_BIND_APPLICATION ||
                        it.name == SLICE_ACTIVITY_START
                }
                ?.ts
            val windowStartAnchorTs = slices
                .firstOrNull { it.name == SLICE_SCENE_REZ_WINDOW_START }
                ?.ts
            val isTransitionTrace = launchAnchorTs == null && windowStartAnchorTs != null
            val uiAnchorTs = slices.firstOrNull { it.name.startsWith(PREFIX_UI) }?.ts
            val startTs = launchAnchorTs
                ?: windowStartAnchorTs
                ?: traceStartTs
                ?: uiAnchorTs
                ?: slices.firstOrNull()?.ts
                ?: error("Observed no trace slices or trace_bounds for $pkg when computing SceneRezMetric.")

            val targetFrameSlice: ResilientFrameTimingMetric.TraceSlice
            val usedFirst3DFrameSlice: Boolean
            if (isTransitionTrace) {
                val regionFirst3DFrameSlice = slices.firstOrNull {
                    it.name == SLICE_REGION_FIRST_3D_FRAME && it.endTs >= startTs
                }
                check(regionFirst3DFrameSlice != null) {
                    "Observed no $SLICE_REGION_FIRST_3D_FRAME slice after $SLICE_SCENE_REZ_WINDOW_START " +
                        "(startTs=$startTs) in Perfetto trace for $pkg."
                }
                targetFrameSlice = regionFirst3DFrameSlice
                usedFirst3DFrameSlice = true
            } else {
                val first3DFrameSlice = slices.firstOrNull { it.name == SLICE_FIRST_3D_FRAME && it.endTs >= startTs }
                    ?: slices.firstOrNull { it.name == SLICE_FIRST_3D_FRAME }
                    ?: slices.firstOrNull { it.name == SLICE_REGION_FIRST_3D_FRAME && it.endTs >= startTs }
                val fallbackFrameSlice = slices.firstOrNull { it.name == SLICE_FRAME && it.endTs >= startTs }
                    ?: slices.firstOrNull { it.name == SLICE_FRAME }

                val resolvedFrameSlice = first3DFrameSlice ?: fallbackFrameSlice
                check(resolvedFrameSlice != null) {
                    "Observed neither $SLICE_FIRST_3D_FRAME nor $SLICE_FRAME slices in Perfetto trace for $pkg."
                }
                targetFrameSlice = resolvedFrameSlice
                usedFirst3DFrameSlice = first3DFrameSlice != null
            }

            val timeToFirst3DFrameMs = ((targetFrameSlice.endTs - startTs).coerceAtLeast(1L)) /
                ResilientFrameTimingMetric.NS_PER_MS

            val convergedSlice = slices.firstOrNull { it.name == SLICE_SCENE_REZ_CONVERGED && it.endTs >= startTs }
            val snapRez90Ms = convergenceSnapshot?.rez90DurationMs
            val snapRez100Ms = convergenceSnapshot?.rez100DurationMs

            val sceneRez100Ms = when {
                convergedSlice != null -> {
                    (((convergedSlice.endTs - startTs).coerceAtLeast(1L)) / ResilientFrameTimingMetric.NS_PER_MS)
                        .coerceAtLeast(MIN_POSITIVE_MS)
                }

                snapRez100Ms != null -> snapRez100Ms.coerceAtLeast(MIN_POSITIVE_MS)

                !requireFullConvergence -> {
                    maxOf(timeToFirst3DFrameMs, snapRez90Ms ?: timeToFirst3DFrameMs)
                        .coerceAtLeast(MIN_POSITIVE_MS)
                }

                else -> error(
                    "Incomplete 100% scene rez convergence for $pkg: observed neither " +
                        "$SLICE_SCENE_REZ_CONVERGED after startTs=$startTs nor " +
                        "RegionRezConvergenceSnapshot.rez100DurationMs " +
                        "(convergenceFraction=${convergenceSnapshot?.convergenceFraction}, " +
                        "rez90DurationMs=$snapRez90Ms).",
                )
            }

            val sceneRez90Ms = when {
                snapRez90Ms != null && convergedSlice != null && snapRez100Ms != null -> {
                    val delta90To100Ms = (snapRez100Ms - snapRez90Ms).coerceAtLeast(0.0)
                    (sceneRez100Ms - delta90To100Ms).coerceIn(MIN_POSITIVE_MS, sceneRez100Ms)
                }

                snapRez90Ms != null -> snapRez90Ms.coerceIn(MIN_POSITIVE_MS, sceneRez100Ms)

                else -> sceneRez100Ms
            }

            return SceneRezResult(
                timeToFirst3DFrameMs = timeToFirst3DFrameMs.coerceAtLeast(MIN_POSITIVE_MS),
                sceneRez90Ms = sceneRez90Ms,
                sceneRez100Ms = sceneRez100Ms.coerceAtLeast(sceneRez90Ms),
                usedFirst3DFrameSlice = usedFirst3DFrameSlice,
                usedPerfettoConvergedSlice = convergedSlice != null,
            )
        }
    }
}
