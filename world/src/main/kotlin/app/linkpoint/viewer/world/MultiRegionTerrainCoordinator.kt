package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import com.google.android.filament.RenderableManager
import java.util.UUID

/**
 * Control surface shared by the root [TerrainRenderer] and every active neighbor [TerrainRenderer]
 * managed by [MultiRegionTerrainCoordinator].
 *
 * Keeping this interface narrow lets [MultiRegionTerrainCoordinator] fan out runtime controls and
 * replay cached state onto lazily created neighbor terrains while remaining pure-Kotlin testable
 * on the JVM without Filament JNI.
 */
internal interface FilamentTerrainControlTarget {
    fun setVisible(show: Boolean)

    fun rebindDetailSamplers()

    fun setTriplanarEnabled(
        enabled: Boolean,
        fadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS,
        fadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
    )

    fun updateDeviceTier(tier: DeviceTier)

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

    /**
     * Live-frame eviction teardown: detach/destroy chunk entities and mesh buffers immediately,
     * and retire owned MaterialInstances and GPU Textures through deferred reclamation without
     * calling `engine.flushAndWait()`.
     */
    fun destroyDeferred()

    /** Immediate teardown safe only after `engine.flushAndWait()` during full renderer destroy. */
    fun destroy()
}

/**
 * Single owner for Filament terrain runtime controls across the root region and all active
 * neighbor regions.
 *
 * All mutations must run on the Filament render thread to match [TerrainRenderer] and [Materials]
 * threading rules. Broadcast loops iterate a backing [ArrayList] by index to avoid per-frame
 * iterator allocations.
 */
internal class MultiRegionTerrainCoordinator<T : FilamentTerrainControlTarget>(
    val root: T,
) {
    private val neighborsByHandle = HashMap<Long, T>()
    private val neighborHandles = ArrayList<Long>()
    private val neighborList = ArrayList<T>()

    var rootVisible: Boolean = true
        private set

    var neighborsVisible: Boolean = true
        private set

    var triplanarEnabled: Boolean = false
        private set

    var triplanarFadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS
        private set

    var triplanarFadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS
        private set

    val hasNeighbors: Boolean
        get() = neighborList.isNotEmpty()

    val neighborCount: Int
        get() = neighborList.size

    @PublishedApi
    internal fun findNeighbor(handle: Long): T? = neighborsByHandle[handle]

    @PublishedApi
    internal fun neighborAt(index: Int): T = neighborList[index]

    @PublishedApi
    internal fun registerNewNeighbor(handle: Long, created: T): T {
        created.setVisible(neighborsVisible)
        created.setTriplanarEnabled(
            enabled = triplanarEnabled,
            fadeStartMeters = triplanarFadeStartMeters,
            fadeEndMeters = triplanarFadeEndMeters,
        )
        neighborsByHandle[handle] = created
        val _ = neighborHandles.add(handle)
        val _ = neighborList.add(created)
        return created
    }

    /**
     * Return the existing neighbor terrain for [handle], or invoke [create] and immediately replay
     * the cached neighbor visibility and triplanar configuration onto the new instance.
     */
    inline fun getOrCreateNeighbor(handle: Long, create: () -> T): T {
        val existing = findNeighbor(handle)
        if (existing != null) return existing
        return registerNewNeighbor(handle, create())
    }

    /** Zero-allocation indexed iteration over active neighbor terrains. */
    inline fun forEachNeighbor(action: (T) -> Unit) {
        val count = neighborCount
        for (i in 0 until count) {
            action(neighborAt(i))
        }
    }

    /**
     * Update root and neighbor visibility independently (for example, Developer Mode object
     * isolation hides neighbor terrains while keeping root terrain visibility controlled by
     * `showTerrain`).
     */
    fun setVisibility(showRoot: Boolean, showNeighbors: Boolean) {
        rootVisible = showRoot
        neighborsVisible = showNeighbors
        root.setVisible(showRoot)
        for (i in 0 until neighborList.size) {
            neighborList[i].setVisible(showNeighbors)
        }
    }

    fun rebindDetailSamplers() {
        root.rebindDetailSamplers()
        for (i in 0 until neighborList.size) {
            neighborList[i].rebindDetailSamplers()
        }
    }

    fun setTriplanarEnabled(
        enabled: Boolean,
        fadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS,
        fadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
    ) {
        triplanarEnabled = enabled
        triplanarFadeStartMeters = fadeStartMeters
        triplanarFadeEndMeters = fadeEndMeters
        root.setTriplanarEnabled(enabled, fadeStartMeters, fadeEndMeters)
        for (i in 0 until neighborList.size) {
            neighborList[i].setTriplanarEnabled(enabled, fadeStartMeters, fadeEndMeters)
        }
    }

    fun updateDeviceTier(
        tier: DeviceTier,
        maxTextureDimension: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    ) {
        root.updateDeviceTier(tier, maxTextureDimension)
        for (i in 0 until neighborList.size) {
            neighborList[i].updateDeviceTier(tier, maxTextureDimension)
        }
    }

    fun replaceLitMaterial() {
        root.replaceLitMaterial()
        for (i in 0 until neighborList.size) {
            neighborList[i].replaceLitMaterial()
        }
    }

    fun resetPbrCaches() {
        root.resetPbrCaches()
        for (i in 0 until neighborList.size) {
            neighborList[i].resetPbrCaches()
        }
    }

    fun trimMemory(tier: MemoryTrimTier) {
        root.trimMemory(tier)
        for (i in 0 until neighborList.size) {
            neighborList[i].trimMemory(tier)
        }
    }

    fun trimMemory(aggressive: Boolean) {
        root.trimMemory(aggressive)
        for (i in 0 until neighborList.size) {
            neighborList[i].trimMemory(aggressive)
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
        root.updateUnderwaterCaustics(strength, timeSeconds, colorR, colorG, colorB, frozen = frozen)
        for (i in 0 until neighborList.size) {
            neighborList[i].updateUnderwaterCaustics(strength, timeSeconds, colorR, colorG, colorB, frozen = frozen)
        }
    }

    fun collectActiveTextures(out: MutableSet<UUID>) {
        root.collectActiveTextures(out)
        for (i in 0 until neighborList.size) {
            neighborList[i].collectActiveTextures(out)
        }
    }

    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        root.collectActiveMaterialInstances(out, rm)
        for (i in 0 until neighborList.size) {
            neighborList[i].collectActiveMaterialInstances(out, rm)
        }
    }

    /**
     * Evict and remove every neighbor terrain whose region handle is not in [activeHandles] using
     * deferred GPU texture and material retirement (safe during live frame sync without flush).
     */
    fun retainNeighbors(activeHandles: Set<Long>) {
        var i = neighborList.size - 1
        while (i >= 0) {
            val handle = neighborHandles[i]
            if (handle !in activeHandles) {
                val evicted = neighborList.removeAt(i)
                val _ = neighborHandles.removeAt(i)
                val _ = neighborsByHandle.remove(handle)
                evicted.destroyDeferred()
            }
            i--
        }
    }

    /**
     * Evict all active neighbor terrains during live rendering (for example, when the root region
     * clears during transitions) using deferred GPU texture and material retirement.
     */
    fun destroyAllNeighbors() {
        for (i in 0 until neighborList.size) {
            neighborList[i].destroyDeferred()
        }
        neighborList.clear()
        neighborHandles.clear()
        neighborsByHandle.clear()
    }

    /**
     * Immediately destroy root and all active neighbor terrains. Safe only after
     * `engine.flushAndWait()` during full renderer teardown.
     */
    fun destroyAll() {
        root.destroy()
        for (i in 0 until neighborList.size) {
            neighborList[i].destroy()
        }
        neighborList.clear()
        neighborHandles.clear()
        neighborsByHandle.clear()
    }

    fun clearNeighborsCpuOnly() {
        neighborList.clear()
        neighborHandles.clear()
        neighborsByHandle.clear()
    }
}
