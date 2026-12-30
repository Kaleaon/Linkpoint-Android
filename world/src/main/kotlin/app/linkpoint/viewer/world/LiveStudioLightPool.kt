package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.viewer.world.shared.SharedStudioLightBudgetPartitioner
import app.linkpoint.viewer.world.shared.StudioLightBudgetPartition

internal const val CONSTRAINED_POWER_STUDIO_LIGHT_CAP = 1
internal const val CONSTRAINED_DEVICE_STUDIO_LIGHT_CAP = 2

/**
 * Compute the maximum number of live Filament studio point lights allowed for the current frame.
 *
 * Returns `0` when the local-light budget is exhausted (`maxFilamentLocalLights <= 0`), caps to
 * `1` slot under any power/thermal/GPU/governor constraint ([FilamentPowerLoadPolicy.isConstrained]),
 * caps to `2` slots on [DeviceTier.CONSTRAINED], and never exceeds [StudioLightState.MAX_SLOTS].
 */
internal fun allowedFilamentStudioLightCount(
    maxFilamentLocalLights: Int,
    powerPolicy: FilamentPowerLoadPolicy,
    deviceTier: DeviceTier,
): Int {
    if (maxFilamentLocalLights <= 0) return 0
    var limit = minOf(StudioLightState.MAX_SLOTS, maxFilamentLocalLights)
    if (deviceTier == DeviceTier.CONSTRAINED) {
        limit = minOf(limit, CONSTRAINED_DEVICE_STUDIO_LIGHT_CAP)
    }
    if (powerPolicy.isConstrained) {
        limit = minOf(limit, CONSTRAINED_POWER_STUDIO_LIGHT_CAP)
    }
    return limit
}

/**
 * Canonical slot priority order when Filament studio lights are trimmed below 3 slots:
 * Key first, then Rim, then Fill (shared with GLES via [SharedStudioLightBudgetPartitioner]).
 */
internal fun filamentStudioLightPriority(slot: StudioLightSlot): Int = SharedStudioLightBudgetPartitioner.slotPriority(slot)

/**
 * Order resolved studio lights in canonical priority order (`Key`, `Rim`, `Fill`) and
 * truncate to at most `minOf(StudioLightState.MAX_SLOTS, maxAllowedLights)`.
 */
internal fun prioritizeFilamentStudioLights(
    studioLights: List<ResolvedStudioLight>,
    maxAllowedLights: Int,
): List<ResolvedStudioLight> = SharedStudioLightBudgetPartitioner.prioritize(
    resolvedStudioLights = studioLights,
    maxLights = maxAllowedLights,
)

/**
 * Partition [maxFilamentLocalLights] between Filament studio portrait lights and world prim local
 * lights using [SharedStudioLightBudgetPartitioner], respecting Filament's device-tier and power
 * caps ([allowedFilamentStudioLightCount]).
 */
internal fun partitionFilamentStudioLights(
    resolvedStudioLights: List<ResolvedStudioLight>,
    maxFilamentLocalLights: Int,
    powerPolicy: FilamentPowerLoadPolicy,
    deviceTier: DeviceTier,
): StudioLightBudgetPartition = SharedStudioLightBudgetPartitioner.partition(
    resolvedStudioLights = resolvedStudioLights,
    maxLocalLights = maxFilamentLocalLights,
    maxStudioLights = allowedFilamentStudioLightCount(
        maxFilamentLocalLights = maxFilamentLocalLights,
        powerPolicy = powerPolicy,
        deviceTier = deviceTier,
    ),
)

/**
 * Pure-Kotlin 3-slot entity pool synchronizer for live Filament studio point lights.
 *
 * Updates active slot entities in place, creates entities for newly enabled slots, and
 * destroys entities for slots that are disabled or resolved to zero intensity. Returns
 * `true` when any active studio light is thermally capped.
 */
internal fun syncStudioLightPool(
    pool: IntArray,
    resolvedLights: List<ResolvedStudioLight>,
    createLight: (ResolvedStudioLight) -> Int,
    updateLight: (entity: Int, light: ResolvedStudioLight) -> Unit,
    destroyLight: (entity: Int) -> Unit,
): Boolean {
    val slotCount = StudioLightSlot.entries.size
    require(pool.size >= slotCount) { "Studio light pool size (${pool.size}) must be >= $slotCount" }
    val resolvedBySlot = arrayOfNulls<ResolvedStudioLight>(slotCount)
    var anyThermallyCapped = false
    for (light in resolvedLights) {
        resolvedBySlot[light.slot.ordinal] = light
        if (light.thermallyCapped) anyThermallyCapped = true
    }
    for (i in 0 until slotCount) {
        val desired = resolvedBySlot[i]
        val existing = pool[i]
        if (desired == null) {
            if (existing != 0) {
                destroyLight(existing)
                pool[i] = 0
            }
        } else if (existing == 0) {
            pool[i] = createLight(desired)
        } else {
            updateLight(existing, desired)
        }
    }
    return anyThermallyCapped
}
