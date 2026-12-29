package app.linkpoint.viewer.world

import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot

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
