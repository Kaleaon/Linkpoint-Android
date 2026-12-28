package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.tan

/**
 * Mesh level-of-detail selection, ported from the official viewer (design §6,
 * session 231 spec-capture, pinned `cf58687`).
 *
 * The viewer picks the LOD from the apparent angle: `LLVOVolume::calcLOD()`
 * (`llvovolume.cpp:~1525-1670`) computes `tan_angle = (lod_factor*radius)/distance`,
 * scales it by the camera FOV zoom factor (`tan(DEFAULT_FOV / 2) / tan(fov / 2)`
 * unless `IgnoreFOVZoomForLODs` is enabled), rounds it to 0.01
 * (`ll_round(tan_angle, 0.01f)`), and `getDetailFromTan()` (`LLVolumeLODGroup`,
 * `indra/llmath/llvolumemgr.cpp:328`) maps it through the thresholds
 * `{0.03, 0.06, 0.24, 3.0}` — 0 = lowest for tan ≤ 0.03, 1 ≤ 0.06, 2 ≤ 0.24,
 * else 3 = highest. `RenderVolumeLODFactor` defaults to 1.0
 * (`settings.xml:10285-10294`, clamped ≥ 0.01 in `llappviewer.cpp:570`; the
 * MAX_LOD_FACTOR upper clamp was not pinned, so this port clamps only the
 * lower bound).
 *
 * Deliberately NOT modelled here (all recorded in the design §6 treatment):
 * the viewer's `sDistanceFactor` / `rampDist` squared-scale / `F_PI/3`
 * distance shaping (values unpinned), HUD volumes forcing detail 3, and rigged
 * volumes using the avatar's distance + dynamic-box radius. The resolver is the
 * tan/threshold core; callers supply the distance, radius, and active FOV.
 */
object MeshLod {
    /** `LLVolumeLODGroup::getDetailFromTan()` thresholds (`llvolumemgr.cpp:328`). */
    val DETAIL_THRESHOLDS = floatArrayOf(0.03f, 0.06f, 0.24f, 3.0f)

    /** `RenderVolumeLODFactor` default (`settings.xml:10294`). */
    const val DEFAULT_LOD_FACTOR = 1.0f

    /** Minimum `RenderVolumeLODFactor` (`llappviewer.cpp:570`). */
    const val MIN_LOD_FACTOR = 0.01f

    /** Reference vertical FOV in degrees where FOV zoom multiplier is exactly `1.0f`. */
    const val DEFAULT_FOV_DEGREES = CameraRig.DEFAULT_FOV_DEGREES

    /** Lower bound on the FOV zoom multiplier for wide-angle lenses (prevents excessive collapse). */
    const val MIN_FOV_ZOOM_MULTIPLIER = 0.5f

    /** Upper bound on the FOV zoom multiplier for extreme telephoto lenses (prevents region-wide high_lod spike). */
    const val MAX_FOV_ZOOM_MULTIPLIER = 4.0f

    /** Minimum FOV delta (degrees) required to trigger a scene-sync LOD re-evaluation pass. */
    const val FOV_LOD_REEVAL_THRESHOLD_DEGREES = 2.0f

    /** Minimum interval between FOV-triggered LOD re-evaluation passes during continuous slider scrubbing. */
    const val FOV_LOD_REEVAL_DEBOUNCE_NS = 100_000_000L

    private val HALF_DEFAULT_FOV_TAN = tan(DEFAULT_FOV_DEGREES.toDouble() * (PI / 360.0))

    /** Hysteresis band fraction (10%) applied around threshold crossings when [currentDetail] is known. */
    const val HYSTERESIS_MARGIN = 0.10f

    /** LOD header keys in `LlMesh` order, indexed by viewer detail (0 = lowest). */
    val LOD_NAMES = listOf("lowest_lod", "low_lod", "medium_lod", "high_lod")

    /** Discrete `PrimVolume.build` segment counts indexed by viewer detail tier (`0..3`). */
    val PRIM_DETAIL_STEPS = intArrayOf(6, 10, 16, 24)

    /** Discrete `Sculpt.build` maximum grid sizes indexed by viewer detail tier (`0..3`). */
    val SCULPT_GRID_STEPS = intArrayOf(6, 8, 16, 32)

    /**
     * Effective vertical FOV in degrees to feed into LOD evaluation, returning
     * [DEFAULT_FOV_DEGREES] when [ignoreFovZoom] (`IgnoreFOVZoomForLODs`) is enabled
     * or [fovDegrees] is non-finite.
     */
    fun effectiveLodFovDegrees(
        fovDegrees: Float,
        ignoreFovZoom: Boolean = false,
    ): Float = if (ignoreFovZoom || !fovDegrees.isFinite()) {
        DEFAULT_FOV_DEGREES
    } else {
        CameraRig.clampFovDegrees(fovDegrees)
    }

    /**
     * Perspective zoom multiplier `tan(DEFAULT_FOV / 2) / tan(clampedFov / 2)` clamped to
     * `[MIN_FOV_ZOOM_MULTIPLIER, MAX_FOV_ZOOM_MULTIPLIER]`.
     *
     * Returns exact `1.0f` at [DEFAULT_FOV_DEGREES] (60°), when [ignoreFovZoom] is `true`,
     * or when [fovDegrees] is non-finite.
     */
    fun fovZoomMultiplier(
        fovDegrees: Float = DEFAULT_FOV_DEGREES,
        ignoreFovZoom: Boolean = false,
    ): Float {
        if (ignoreFovZoom || !fovDegrees.isFinite() || fovDegrees == DEFAULT_FOV_DEGREES) {
            return 1.0f
        }
        val clampedFov = CameraRig.clampFovDegrees(fovDegrees)
        if (clampedFov == DEFAULT_FOV_DEGREES) return 1.0f
        val halfFovTan = tan(clampedFov.toDouble() * (PI / 360.0))
        if (!halfFovTan.isFinite() || halfFovTan <= 0.0) return 1.0f
        val raw = (HALF_DEFAULT_FOV_TAN / halfFovTan).toFloat()
        return raw.coerceIn(MIN_FOV_ZOOM_MULTIPLIER, MAX_FOV_ZOOM_MULTIPLIER)
    }

    /**
     * Returns `true` when the active LOD FOV has changed enough from [lastEvaluatedFovDegrees]
     * to warrant a scene-sync LOD re-evaluation pass without causing per-frame rebuild churn
     * during continuous slider scrubbing.
     *
     * A non-finite [lastEvaluatedFovDegrees] (e.g., immediately after toggling
     * `IgnoreFOVZoomForLODs`) bypasses the debounce window so the preference takes effect
     * on the next sync pass.
     */
    fun shouldReevaluateForFovChange(
        lastEvaluatedFovDegrees: Float,
        currentFovDegrees: Float,
        nowNanos: Long,
        lastReevalNanos: Long,
        thresholdDegrees: Float = FOV_LOD_REEVAL_THRESHOLD_DEGREES,
        debounceNanos: Long = FOV_LOD_REEVAL_DEBOUNCE_NS,
    ): Boolean {
        if (!currentFovDegrees.isFinite()) return false
        if (!lastEvaluatedFovDegrees.isFinite()) return true
        if (abs(currentFovDegrees - lastEvaluatedFovDegrees) < thresholdDegrees) return false
        return lastReevalNanos == 0L || nowNanos < lastReevalNanos || nowNanos - lastReevalNanos >= debounceNanos
    }

    /**
     * Resolve a viewer detail index (0 = lowest, 3 = highest) from an `LlMesh`
     * header key, or `null` if [lodName] is null or unrecognized.
     */
    fun detailFromName(lodName: String?): Int? {
        if (lodName == null) return null
        val idx = LOD_NAMES.indexOf(lodName)
        return if (idx >= 0) idx else null
    }

    /** Map a viewer detail tier (`0..3`) to a discrete `PrimVolume.build` segment count (`6`, `10`, `16`, `24`). */
    fun primDetailForTier(detail: Int): Int = PRIM_DETAIL_STEPS[detail.coerceIn(0, 3)]

    /** Map an `LlMesh` LOD header key (or `null` -> highest detail) to a `PrimVolume.build` segment count. */
    fun primDetailForLodName(lodName: String?): Int = primDetailForTier(detailFromName(lodName) ?: 3)

    /** Map a viewer detail tier (`0..3`) to a discrete `Sculpt.build` maximum grid size (`6`, `8`, `16`, `32`). */
    fun sculptGridForTier(detail: Int): Int = SCULPT_GRID_STEPS[detail.coerceIn(0, 3)]

    /** Map an `LlMesh` LOD header key (or `null` -> highest detail) to a `Sculpt.build` maximum grid size. */
    fun sculptGridForLodName(lodName: String?): Int = sculptGridForTier(detailFromName(lodName) ?: 3)

    /**
     * The viewer detail (0 = lowest, 3 = highest) for an object [distance]
     * metres from the camera with bounding-sphere [radius] metres, at the
     * given `RenderVolumeLODFactor` and active vertical [fovDegrees]. A
     * non-positive or NaN distance means the camera is inside the object:
     * highest detail. A zero radius subtends nothing: lowest detail.
     *
     * When [currentDetail] is provided (in `0..3`), a [HYSTERESIS_MARGIN] (10%)
     * band around each threshold prevents oscillation when an object sits near
     * a LOD boundary.
     */
    fun selectDetail(
        distance: Float,
        radius: Float,
        lodFactor: Float = DEFAULT_LOD_FACTOR,
        currentDetail: Int? = null,
        fovDegrees: Float = DEFAULT_FOV_DEGREES,
    ): Int {
        if (distance <= 0f || distance.isNaN()) return 3
        if (radius <= 0f || radius.isNaN()) return 0
        val factor = maxOf(lodFactor, MIN_LOD_FACTOR)
        val fovScale = fovZoomMultiplier(fovDegrees)
        val rawTan = (factor * radius / distance) * fovScale
        // ll_round(tan_angle, 0.01f): round to the nearest hundredth first —
        // the rounding moves the effective boundaries (e.g. tan 0.0345 rounds
        // to 0.03, so detail 0 holds a little past the raw 0.03 threshold).
        val tan = round(rawTan * 100f) / 100f
        val rawDetail = when {
            tan <= DETAIL_THRESHOLDS[0] -> 0
            tan <= DETAIL_THRESHOLDS[1] -> 1
            tan <= DETAIL_THRESHOLDS[2] -> 2
            else -> 3
        }
        if (currentDetail != null && currentDetail in 0..3 && rawDetail != currentDetail) {
            if (rawDetail > currentDetail) {
                var detail = currentDetail
                while (detail < rawDetail && rawTan > DETAIL_THRESHOLDS[detail] * (1f + HYSTERESIS_MARGIN)) {
                    detail++
                }
                return detail
            } else {
                var detail = currentDetail
                while (detail > rawDetail && rawTan < DETAIL_THRESHOLDS[detail - 1] * (1f - HYSTERESIS_MARGIN)) {
                    detail--
                }
                return detail
            }
        }
        return rawDetail
    }

    /** The `LlMesh` header key for a viewer [detail] (0 = lowest, 3 = highest). */
    fun lodName(detail: Int): String = LOD_NAMES[detail.coerceIn(0, 3)]

    /** The `LlMesh` header key for an object [distance] metres away at [fovDegrees]. */
    fun selectLodName(
        distance: Float,
        radius: Float,
        lodFactor: Float = DEFAULT_LOD_FACTOR,
        currentLod: String? = null,
        fovDegrees: Float = DEFAULT_FOV_DEGREES,
    ): String = lodName(selectDetail(distance, radius, lodFactor, detailFromName(currentLod), fovDegrees))
}
