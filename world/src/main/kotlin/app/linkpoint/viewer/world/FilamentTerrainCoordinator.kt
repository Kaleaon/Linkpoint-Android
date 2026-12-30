package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import com.google.android.filament.RenderableManager
import java.util.UUID

/**
 * Control surface implemented by [TerrainRenderer] and coordinated across the root region and all
 * active neighbor regions by [FilamentTerrainCoordinator].
 */
interface FilamentTerrainControlTarget {
    fun setVisible(show: Boolean)

    fun rebindDetailSamplers()

    fun setTriplanarEnabled(
        enabled: Boolean,
        fadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS,
        fadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
    )

    fun updateDeviceTier(
        tier: DeviceTier,
        maxTextureDimension: Int,
    )

    fun replaceLitMaterial()

    fun resetPbrCaches()

    fun trimMemory(tier: MemoryTrimTier)

    fun trimMemory(aggressive: Boolean)

    fun updateUnderwaterCaustics(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        frozen: Boolean = false,
    )

    fun collectActiveTextures(out: MutableSet<UUID>)

    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager)

    fun destroy()
}

/**
 * Multi-region terrain control coordinator for Filament [WorldRenderer].
 *
 * Centralizes runtime control fan-out, visibility policy (including Developer Mode object
 * isolation), and lazy neighbor terrain state replay so root and neighbor terrains stay in sync
 * across anisotropy, triplanar cliff projection, device tier swaps, texture cache flushes, memory
 * trims, underwater caustics, and active resource collection.
 *
 * All mutations must run on the Filament render thread to match [TerrainRenderer] and [Materials]
 * threading rules. Broadcast loops iterate a compact indexed slot list to avoid per-frame iterator
 * allocations.
 */
internal class FilamentTerrainCoordinator<T : FilamentTerrainControlTarget>(
    private val root: T,
    private val neighbors: HashMap<Long, T> = HashMap(),
    private val createNeighbor: () -> T,
) {
    private class NeighborSlot<T>(
        val handle: Long,
        val target: T,
    )

    private val neighborSlots = ArrayList<NeighborSlot<T>>(8)

    private var rootVisible: Boolean = true
    private var neighborsVisible: Boolean = true
    private var triplanarEnabled: Boolean = false
    private var triplanarFadeStartMeters: Float = 0f
    private var triplanarFadeEndMeters: Float = 0f

    val hasNeighbors: Boolean
        get() = neighborSlots.isNotEmpty()

    val neighborCount: Int
        get() = neighborSlots.size

    fun neighborAt(index: Int): T = neighborSlots[index].target

    /**
     * Returns the existing neighbor terrain for [regionHandle] or lazily creates one via
     * [createNeighbor], immediately replaying the active neighbor visibility policy and triplanar
     * settings.
     */
    fun getOrCreateNeighbor(regionHandle: Long): T {
        val existing = neighbors[regionHandle]
        if (existing != null) return existing
        val created = createNeighbor()
        created.setVisible(neighborsVisible)
        created.setTriplanarEnabled(
            enabled = triplanarEnabled,
            fadeStartMeters = triplanarFadeStartMeters,
            fadeEndMeters = triplanarFadeEndMeters,
        )
        neighbors[regionHandle] = created
        val _ = neighborSlots.add(NeighborSlot(regionHandle, created))
        return created
    }

    /** Destroy and remove any neighbor terrain whose region handle is not in [activeHandles]. */
    fun retainNeighbors(activeHandles: Set<Long>) {
        var i = neighborSlots.size - 1
        while (i >= 0) {
            val slot = neighborSlots[i]
            if (slot.handle !in activeHandles) {
                val _ = neighborSlots.removeAt(i)
                val _ = neighbors.remove(slot.handle)
                slot.target.destroy()
            }
            i--
        }
    }

    /**
     * Update root and neighbor visibility independently. Neighbor visibility is cached and replayed
     * onto any neighbor terrain created afterwards.
     */
    fun setVisibility(showRoot: Boolean, showNeighbors: Boolean) {
        rootVisible = showRoot
        neighborsVisible = showNeighbors
        root.setVisible(showRoot)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.setVisible(showNeighbors)
        }
    }

    /**
     * Apply [RenderDebugFilter] terrain visibility rules: root terrain follows
     * [RenderDebugFilter.showTerrain], while neighbor terrains are additionally hidden when
     * Developer Mode object isolation ([RenderDebugFilter.isolatedLocalId]) is active.
     */
    fun applyRenderDebugFilter(filter: RenderDebugFilter) {
        setVisibility(
            showRoot = filter.showTerrain,
            showNeighbors = filter.showTerrain && filter.isolatedLocalId == null,
        )
    }

    fun rebindDetailSamplers() {
        root.rebindDetailSamplers()
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.rebindDetailSamplers()
        }
    }

    fun setTriplanarEnabled(
        enabled: Boolean,
        fadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS,
        fadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
    ) {
        val (effectiveStart, effectiveEnd) = sanitizeTerrainTriplanarFade(
            enabled = enabled,
            fadeStartMeters = fadeStartMeters,
            fadeEndMeters = fadeEndMeters,
        )
        triplanarEnabled = enabled
        triplanarFadeStartMeters = effectiveStart
        triplanarFadeEndMeters = effectiveEnd
        root.setTriplanarEnabled(enabled, effectiveStart, effectiveEnd)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.setTriplanarEnabled(enabled, effectiveStart, effectiveEnd)
        }
    }

    fun updateDeviceTier(
        tier: DeviceTier,
        maxTextureDimension: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    ) {
        root.updateDeviceTier(tier, maxTextureDimension)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.updateDeviceTier(tier, maxTextureDimension)
        }
    }

    fun replaceLitMaterial() {
        root.replaceLitMaterial()
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.replaceLitMaterial()
        }
    }

    fun resetPbrCaches() {
        root.resetPbrCaches()
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.resetPbrCaches()
        }
    }

    fun trimMemory(tier: MemoryTrimTier) {
        root.trimMemory(tier)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.trimMemory(tier)
        }
    }

    fun trimMemory(aggressive: Boolean) {
        root.trimMemory(aggressive)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.trimMemory(aggressive)
        }
    }

    fun updateUnderwaterCaustics(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        frozen: Boolean = false,
    ) {
        root.updateUnderwaterCaustics(strength, timeSeconds, colorR, colorG, colorB, frozen)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.updateUnderwaterCaustics(strength, timeSeconds, colorR, colorG, colorB, frozen)
        }
    }

    fun collectActiveTextures(out: MutableSet<UUID>) {
        root.collectActiveTextures(out)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.collectActiveTextures(out)
        }
    }

    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        root.collectActiveMaterialInstances(out, rm)
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.collectActiveMaterialInstances(out, rm)
        }
    }

    fun destroyAllNeighbors() {
        for (i in 0 until neighborSlots.size) {
            neighborSlots[i].target.destroy()
        }
        neighborSlots.clear()
        neighbors.clear()
    }

    fun destroyAll() {
        root.destroy()
        destroyAllNeighbors()
    }

    fun clearNeighborsCpuOnly() {
        neighborSlots.clear()
        neighbors.clear()
    }
}
