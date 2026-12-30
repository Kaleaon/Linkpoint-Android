package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState

/**
 * Result of partitioning a unified per-frame local-light budget between client-only studio
 * portrait lights and world prim local lights.
 */
data class StudioLightBudgetPartition(
    val keptStudioLights: List<ResolvedStudioLight>,
    val remainingWorldLocalLights: Int,
) {
    companion object {
        val EMPTY = StudioLightBudgetPartition(
            keptStudioLights = emptyList(),
            remainingWorldLocalLights = 0,
        )
    }
}

/**
 * Shared pure-Kotlin studio-light prioritization and local-light budget partitioner used by both
 * Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Studio lights are ordered in canonical priority order (`KEY`, `RIM`, `FILL`), truncated to
 * `minOf(StudioLightState.MAX_SLOTS, maxLocalLights, maxStudioLights)`, and subtracted from
 * `maxLocalLights` to yield the remaining budget for world prim local lights.
 */
object SharedStudioLightBudgetPartitioner {

    /**
     * Canonical slot priority order when the local-light budget is smaller than 3:
     * Key first, then Rim, then Fill.
     */
    fun slotPriority(slot: StudioLightSlot): Int = when (slot) {
        StudioLightSlot.KEY -> 0
        StudioLightSlot.RIM -> 1
        StudioLightSlot.FILL -> 2
    }

    /**
     * Order [resolvedStudioLights] in canonical priority order (`KEY`, `RIM`, `FILL`) and truncate
     * to at most `minOf(StudioLightState.MAX_SLOTS, maxLights)`.
     */
    fun prioritize(
        resolvedStudioLights: List<ResolvedStudioLight>,
        maxLights: Int,
    ): List<ResolvedStudioLight> {
        if (maxLights <= 0 || resolvedStudioLights.isEmpty()) return emptyList()
        val limit = minOf(StudioLightState.MAX_SLOTS, maxLights)
        if (resolvedStudioLights.size == 1) return resolvedStudioLights
        if (resolvedStudioLights.size <= limit && isPriorityOrdered(resolvedStudioLights)) {
            return resolvedStudioLights
        }
        return resolvedStudioLights
            .sortedBy { slotPriority(it.slot) }
            .take(limit)
    }

    /**
     * Partition [maxLocalLights] between [resolvedStudioLights] and world local lights.
     *
     * Returns zero studio lights and zero remaining world lights when [maxLocalLights] is `<= 0`.
     * Otherwise keeps at most `minOf(StudioLightState.MAX_SLOTS, maxLocalLights, maxStudioLights)`
     * studio lights in `KEY`, `RIM`, `FILL` order and computes
     * `remainingWorldLocalLights = (maxLocalLights - keptStudioLights.size).coerceAtLeast(0)`.
     */
    fun partition(
        resolvedStudioLights: List<ResolvedStudioLight>,
        maxLocalLights: Int,
        maxStudioLights: Int = StudioLightState.MAX_SLOTS,
    ): StudioLightBudgetPartition {
        if (maxLocalLights <= 0) return StudioLightBudgetPartition.EMPTY
        val studioLimit = minOf(
            StudioLightState.MAX_SLOTS,
            maxLocalLights,
            maxStudioLights.coerceAtLeast(0),
        )
        val kept = if (studioLimit <= 0 || resolvedStudioLights.isEmpty()) {
            emptyList()
        } else {
            prioritize(resolvedStudioLights, studioLimit)
        }
        return StudioLightBudgetPartition(
            keptStudioLights = kept,
            remainingWorldLocalLights = (maxLocalLights - kept.size).coerceAtLeast(0),
        )
    }

    private fun isPriorityOrdered(lights: List<ResolvedStudioLight>): Boolean {
        var prevPriority = -1
        for (i in lights.indices) {
            val priority = slotPriority(lights[i].slot)
            if (priority < prevPriority) return false
            prevPriority = priority
        }
        return true
    }
}
