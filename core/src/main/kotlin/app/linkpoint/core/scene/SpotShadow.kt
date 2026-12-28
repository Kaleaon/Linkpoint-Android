package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import kotlin.math.sqrt

/*
 * Spot shadow-map assignment (design §6, E-3 spot shadows; pinned official
 * viewer cf58687 — spec-capture browser-task:f45bf288, 02:42–03:16 CST).
 *
 * The viewer allocates exactly 2 spot shadow maps when `RenderShadowDetail`
 * > 1 (`allocateShadowBuffer`, `pipeline.cpp:1004–1010`) and picks the 2
 * winners by projected screen pixel area: `LLVOVolume::updateSpotLightPriority`
 * (`llvovolume.cpp:3334–3352`) scores `mSpotLightPriority =
 * gPipeline.calcPixelArea(pos, LLVector3(r,r,r), *camera)`, evaluated at a
 * doubly-offset point (`llvovolume.cpp:3342–3350`, raw-read follow-up
 * browser-task:f45bf288): `pos = light position + (spot direction × r) −
 * (camera at-axis × r)` — first pushed forward along the beam by the radius
 * (`:3345–3347`), then pulled back along the camera's forward axis by the
 * same radius (`:3349–3350`). `getSpotLightPriority` is :3329–3331; the
 * update early-returns during cube snapshots (:3336–3339).
 *
 * The trunk is FORWARD and the viewer has NO forward-path spot shadows
 * (`generateSunShadow` returns if `!sRenderDeferred`, `pipeline.cpp:9915`),
 * so this is a deliberate forward analogue, not viewer parity: Filament's
 * native shadow-casting spot lights (`LightManager.Builder.castShadows`)
 * stand in for the viewer's 2 deferred spot maps. The selection rule is
 * ported exactly; the sampling (5-tap `pcfSpotShadow`, `shadowUtil.glsl:73–95`)
 * and the `PROJECTOR_SHADOW_FADE` cross-fade have no Filament analogue —
 * Filament does its own PCF, and a slot change snaps (see below).
 */

/** The viewer allocates exactly 2 spot shadow maps (`pipeline.cpp:1004–1010`). */
const val MAX_SPOT_SHADOWS = 2

/** Spot shadows turn on at `RenderShadowDetail` ≥ 2 (viewer `> 1` ≡ `≥ 2`). */
const val SPOT_SHADOW_DETAIL_MIN = 2

/** The viewer's `RenderShadowDetail` default (`settings.xml:9461`). */
const val SHADOW_DETAIL_DEFAULT = 2

/**
 * Projected-area priority of one spot spec as seen from [camera] looking
 * along [cameraAt] (the camera's forward axis, unit length): the
 * `calcPixelArea` score with the constant screen factor divided out, so
 * ranking by this value is ranking by pixel area for a fixed frame.
 *
 * The evaluation point is the viewer's doubly-offset point
 * (`llvovolume.cpp:3342–3350`): `position + direction × radius −
 * cameraAt × radius` — forward along the beam, back along the camera axis.
 * `distance` is clamped to [MIN_SHADOW_DISTANCE] so a camera sitting on the
 * evaluation point scores finite instead of infinite.
 */
const val MIN_SHADOW_DISTANCE = 0.001f

fun spotShadowPriority(spec: FilamentLightSpec, camera: Vec3, cameraAt: Vec3): Float {
    if (!spec.isSpot || spec.radius <= 0f) return 0f
    val eval = spec.position + (spec.direction ?: Vec3(0f, 0f, -1f)) * spec.radius - cameraAt * spec.radius
    val distance = (eval - camera).length().coerceAtLeast(MIN_SHADOW_DISTANCE)
    val r = spec.radius / distance
    return r * r
}

/** Minimum power-of-two spotlight shadow-map resolution (px) for constrained/throttled budgets. */
const val SPOT_SHADOW_MAP_SIZE_MIN: Int = 256

/** Default power-of-two spotlight shadow-map resolution (px) for standard budgets. */
const val SPOT_SHADOW_MAP_SIZE_DEFAULT: Int = 512

/** Maximum power-of-two spotlight shadow-map resolution (px) for high-end full-detail budgets. */
const val SPOT_SHADOW_MAP_SIZE_MAX: Int = 1024

/** Physical bulb radius (meters) for local shadow-casting spotlights under Filament PCSS. */
const val SPOT_SHADOW_BULB_RADIUS_METERS: Float = 0.05f

/**
 * Priority multiplier granted to spotlights that already hold an active shadow
 * slot so small camera orbits do not thrash winners back and forth.
 */
const val SPOT_SHADOW_HYSTERESIS_FACTOR: Float = 1.15f

/**
 * Resolve a Filament-valid power-of-two spotlight shadow-map dimension (`256`, `512`, or `1024`,
 * always `>= 8`) bounded by [deviceTier], [shadowDetail], [shadowResolutionScale],
 * [gpuOverloaded], and [batterySaverEnabled].
 *
 * Keeps local spotlight shadow memory compact on constrained, standard, reduced-scale, or
 * thermally/power-throttled configurations instead of allocating Filament's fixed `1024x1024`
 * default on every spotlight.
 */
fun resolveSpotShadowMapSize(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    shadowDetail: Int = SHADOW_DETAIL_DEFAULT,
    shadowResolutionScale: Float = SHADOW_RESOLUTION_SCALE_DEFAULT,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
): Int {
    val maxAllowed = when {
        gpuOverloaded || batterySaverEnabled || deviceTier == DeviceTier.CONSTRAINED -> SPOT_SHADOW_MAP_SIZE_MIN
        deviceTier == DeviceTier.STANDARD -> SPOT_SHADOW_MAP_SIZE_DEFAULT
        else -> SPOT_SHADOW_MAP_SIZE_MAX
    }
    val safeScale = if (shadowResolutionScale.isFinite()) {
        shadowResolutionScale.coerceIn(0.25f, 2.0f)
    } else {
        SHADOW_RESOLUTION_SCALE_DEFAULT
    }
    val baseSize = if (shadowDetail >= 3) SPOT_SHADOW_MAP_SIZE_MAX else SPOT_SHADOW_MAP_SIZE_DEFAULT
    val scaled = (baseSize * safeScale).toInt()
    val quantized = when {
        scaled < 384 -> SPOT_SHADOW_MAP_SIZE_MIN
        scaled < 768 -> SPOT_SHADOW_MAP_SIZE_DEFAULT
        else -> SPOT_SHADOW_MAP_SIZE_MAX
    }
    return quantized.coerceIn(SPOT_SHADOW_MAP_SIZE_MIN, maxAllowed)
}

/**
 * Returns whether local shadow-casting spotlights should enable Filament's
 * screen-space contact shadows, matching `WorldRenderer.syncSunShadows`:
 * requires [shadowDetail] >= [SPOT_SHADOW_DETAIL_MIN] on non-constrained tiers
 * while neither GPU-overloaded nor in battery saver.
 */
fun resolveSpotShadowContactShadows(
    shadowDetail: Int = SHADOW_DETAIL_DEFAULT,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean = shadowDetail >= SPOT_SHADOW_DETAIL_MIN &&
    !gpuOverloaded &&
    !batterySaverEnabled &&
    deviceTier != DeviceTier.CONSTRAINED

/**
 * The localIds of the spot lights that cast shadows this frame: spots only,
 * the [MAX_SPOT_SHADOWS] highest priorities, gated on [shadowDetail] ≥
 * [SPOT_SHADOW_DETAIL_MIN]. Ties keep input order (Kotlin's sort is stable,
 * matching the viewer's insertion sort in `setupSpotLight`). Empty when the
 * gate is off — level 0/1 in the trunk behaves like the viewer with spot
 * maps unallocated (the sun maps the level-1 half would buy are a later gap:
 * the trunk sun stays `castShadows(false)`).
 *
 * When [previousWinners] is non-empty, active shadow-casting spotlights receive
 * a [SPOT_SHADOW_HYSTERESIS_FACTOR] priority bonus so small camera orbits do
 * not repeatedly flip shadow slots between nearly-tied lights.
 *
 * Point lights never win: the viewer's 2 maps are spot maps only
 * (`mShadowSpotLight[2]`), and a point light has no projection frustum to
 * shadow-map.
 */
fun selectSpotShadowLights(
    specs: List<FilamentLightSpec>,
    camera: Vec3,
    cameraAt: Vec3,
    shadowDetail: Int,
    previousWinners: Set<Long> = emptySet(),
): Set<Long> {
    if (shadowDetail < SPOT_SHADOW_DETAIL_MIN) return emptySet()
    return specs.asSequence()
        .filter { it.isSpot }
        .sortedByDescending { spec ->
            val base = spotShadowPriority(spec, camera, cameraAt)
            if (spec.localId in previousWinners) base * SPOT_SHADOW_HYSTERESIS_FACTOR else base
        }
        .take(MAX_SPOT_SHADOWS)
        .map { it.localId }
        .toSet()
}

/**
 * Hard ceiling on concurrent shadow-casting local point lights (2 × 6 = 12 cube-face passes),
 * keeping total shadow maps well within Filament 1.82.0's 128-shadowmap / 64-layer atlas ceiling
 * alongside up to 4 sun cascades and [MAX_SPOT_SHADOWS] spotlights.
 */
const val MAX_POINT_SHADOWS: Int = 2

/** Point-light shadows turn on at `RenderShadowDetail` >= 2. */
const val POINT_SHADOW_DETAIL_MIN: Int = 2

/** Minimum power-of-two per-face cube shadow-map resolution (px) for point lights. */
const val POINT_SHADOW_MAP_SIZE_MIN: Int = 256

/** Maximum power-of-two per-face cube shadow-map resolution (px) for point lights on mobile GPUs. */
const val POINT_SHADOW_MAP_SIZE_MAX: Int = 512

/** Physical bulb radius (meters) for local shadow-casting point lights under Filament PCSS. */
const val POINT_SHADOW_BULB_RADIUS_METERS: Float = 0.05f

/**
 * Stronger priority multiplier granted to active shadow-casting point lights so small camera
 * movements do not thrash 6-face cube shadow allocations.
 */
const val POINT_SHADOW_HYSTERESIS_FACTOR: Float = 1.25f

/**
 * Maximum camera distance (meters) at which a local point light is eligible for 6-face shadow
 * casting so distant exterior lights never consume 6 shadow passes.
 */
const val POINT_SHADOW_MAX_DISTANCE_METERS: Float = 32f

/** Upper bound on candela fed into [pointShadowPriority] so extreme values remain finite. */
private const val POINT_SHADOW_MAX_INTENSITY_CANDELA: Float = 1_000_000f

/**
 * Resolve the maximum number of concurrent shadow-casting point lights (`0`, `1`, or `2`)
 * gated by [deviceTier], [shadowDetail], [allowSpotShadows] (governor `BudgetTier.FULL`),
 * and [powerPolicy] (Battery Saver, GPU overload, thermal throttling, and `CONSERVE` mode).
 */
fun resolveMaxPointShadowLights(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    shadowDetail: Int = SHADOW_DETAIL_DEFAULT,
    allowSpotShadows: Boolean = true,
    powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
): Int {
    if (deviceTier == DeviceTier.CONSTRAINED ||
        shadowDetail < POINT_SHADOW_DETAIL_MIN ||
        !allowSpotShadows ||
        !powerPolicy.allowPointLightShadows
    ) {
        return 0
    }
    val tierCap = RenderTierPolicy.forTier(deviceTier).maxPointLightShadows.coerceIn(0, MAX_POINT_SHADOWS)
    val detailCap = if (shadowDetail >= 3) MAX_POINT_SHADOWS else 1
    return minOf(tierCap, detailCap)
}

/**
 * Resolve a Filament-valid power-of-two per-face cube shadow-map dimension (`256` or `512` px;
 * never `1024` px on mobile GPUs) bounded by [deviceTier], [shadowDetail],
 * [shadowResolutionScale], [gpuOverloaded], [batterySaverEnabled], and [thermalThrottling].
 */
fun resolvePointShadowMapSize(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    shadowDetail: Int = SHADOW_DETAIL_DEFAULT,
    shadowResolutionScale: Float = SHADOW_RESOLUTION_SCALE_DEFAULT,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
): Int {
    val tierMax = RenderTierPolicy.forTier(deviceTier).maxPointShadowMapSize
        .coerceIn(POINT_SHADOW_MAP_SIZE_MIN, POINT_SHADOW_MAP_SIZE_MAX)
    val maxAllowed = if (
        gpuOverloaded ||
        batterySaverEnabled ||
        thermalThrottling ||
        deviceTier != DeviceTier.HIGH_END ||
        shadowDetail < 3
    ) {
        POINT_SHADOW_MAP_SIZE_MIN
    } else {
        tierMax
    }
    if (maxAllowed <= POINT_SHADOW_MAP_SIZE_MIN) {
        return POINT_SHADOW_MAP_SIZE_MIN
    }
    val safeScale = if (shadowResolutionScale.isFinite()) {
        shadowResolutionScale.coerceIn(0.25f, 2.0f)
    } else {
        SHADOW_RESOLUTION_SCALE_DEFAULT
    }
    val scaled = (POINT_SHADOW_MAP_SIZE_MAX * safeScale).toInt()
    val quantized = if (scaled < 384) POINT_SHADOW_MAP_SIZE_MIN else POINT_SHADOW_MAP_SIZE_MAX
    return quantized.coerceIn(POINT_SHADOW_MAP_SIZE_MIN, maxAllowed)
}

/**
 * Returns whether local shadow-casting point lights should enable Filament's screen-space
 * contact shadows: requires [shadowDetail] >= [POINT_SHADOW_DETAIL_MIN] on non-constrained
 * tiers while neither GPU-overloaded, in Battery Saver, nor thermally throttled.
 */
fun resolvePointShadowContactShadows(
    shadowDetail: Int = SHADOW_DETAIL_DEFAULT,
    gpuOverloaded: Boolean = false,
    batterySaverEnabled: Boolean = false,
    thermalThrottling: Boolean = false,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): Boolean = shadowDetail >= POINT_SHADOW_DETAIL_MIN &&
    !gpuOverloaded &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    deviceTier != DeviceTier.CONSTRAINED

/**
 * Priority score for one local point light as seen from [camera] looking along [cameraAt].
 *
 * Combines:
 * - camera-relative projected prominence `(radius / distance)²`
 * - luminous intensity weight `sqrt(intensityCandela)`
 * - smooth forward view weight (`0.25` directly behind camera to `1.0` directly ahead)
 *
 * Returns `0f` for spotlights, non-positive/non-finite radius or intensity, or lights farther
 * than [maxDistanceMeters] from [camera].
 */
fun pointShadowPriority(
    spec: FilamentLightSpec,
    camera: Vec3,
    cameraAt: Vec3,
    maxDistanceMeters: Float = POINT_SHADOW_MAX_DISTANCE_METERS,
): Float {
    if (spec.isSpot || !spec.radius.isFinite() || spec.radius <= 0f) return 0f
    if (!spec.intensityCandela.isFinite() || spec.intensityCandela <= 0f) return 0f
    val delta = spec.position - camera
    val rawDistance = delta.length()
    if (!rawDistance.isFinite()) return 0f
    val safeMaxDistance = if (maxDistanceMeters.isFinite() && maxDistanceMeters > 0f) {
        maxDistanceMeters
    } else {
        POINT_SHADOW_MAX_DISTANCE_METERS
    }
    if (rawDistance > safeMaxDistance) return 0f
    val distance = rawDistance.coerceAtLeast(MIN_SHADOW_DISTANCE)
    val projected = (spec.radius / distance).let { it * it }
    val intensityWeight = sqrt(spec.intensityCandela.coerceAtMost(POINT_SHADOW_MAX_INTENSITY_CANDELA))
    val forwardDot = if (rawDistance > MIN_SHADOW_DISTANCE) {
        val toLight = delta * (1f / rawDistance)
        toLight.dot(cameraAt.normalized()).coerceIn(-1f, 1f)
    } else {
        1f
    }
    val forwardWeight = 0.25f + 0.75f * ((forwardDot + 1f) * 0.5f)
    val score = projected * intensityWeight * forwardWeight
    return if (score.isFinite() && score > 0f) score else 0f
}

/**
 * The localIds of the point lights that cast 6-face cube shadows this frame: point lights only,
 * up to `maxPointShadows.coerceIn(0, MAX_POINT_SHADOWS)` highest priorities within
 * [maxDistanceMeters]. Ties preserve input order via Kotlin's stable sort.
 *
 * Active winners in [previousWinners] receive a [POINT_SHADOW_HYSTERESIS_FACTOR] (`1.25×`) bonus
 * so small camera orbits do not thrash 6-face shadow allocations. Candidates with zero priority
 * (beyond [maxDistanceMeters], zero radius, or zero intensity) are excluded even if incumbent.
 */
fun selectPointShadowLights(
    specs: List<FilamentLightSpec>,
    camera: Vec3,
    cameraAt: Vec3,
    maxPointShadows: Int,
    previousWinners: Set<Long> = emptySet(),
    maxDistanceMeters: Float = POINT_SHADOW_MAX_DISTANCE_METERS,
): Set<Long> {
    val cap = maxPointShadows.coerceIn(0, MAX_POINT_SHADOWS)
    if (cap <= 0) return emptySet()
    return specs.asSequence()
        .filter { !it.isSpot }
        .mapNotNull { spec ->
            val base = pointShadowPriority(spec, camera, cameraAt, maxDistanceMeters)
            if (base <= 0f) {
                null
            } else {
                val effective = if (spec.localId in previousWinners) base * POINT_SHADOW_HYSTERESIS_FACTOR else base
                spec.localId to effective
            }
        }
        .sortedByDescending { it.second }
        .take(cap)
        .map { it.first }
        .toSet()
}
