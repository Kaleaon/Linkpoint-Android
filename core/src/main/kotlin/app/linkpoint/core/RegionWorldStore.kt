package app.linkpoint.core

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.terrain.Heightmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot

/** XY meter offset of a neighbor region relative to the active root region's SW origin. */
data class RegionOffset(
    val dx: Float,
    val dy: Float,
)

/** Eight cardinal and diagonal neighbor slots around a region, matching SL/Firestorm `LLWorld::addRegion`. */
enum class NeighborSlot {
    EAST,
    WEST,
    NORTH,
    SOUTH,
    NORTH_EAST,
    NORTH_WEST,
    SOUTH_EAST,
    SOUTH_WEST,
}

/** Result of rebalancing active neighbor world storage against the current proximity and tier budget. */
data class NeighborBudgetRebalanceResult(
    val promotedHandles: Set<Long> = emptySet(),
    val demotedHandles: Set<Long> = emptySet(),
)

/**
 * Per-region world state owned by [RegionWorldStore], indexed by 64-bit region [handle].
 *
 * Separates always-present lightweight metadata (region handle, endpoint, dimensions, name,
 * water level, [terrainInfo], and [coarseLocations]) from lazily allocated, releasable heavy
 * payloads ([SceneStore] and 256x256 [Heightmap]) so muted or trimmed neighbor simulators never
 * retain megabytes of scene collections or terrain arrays while still supporting coarse radar
 * and border crossings.
 */
class RegionWorldEntry(
    val handle: Long,
    private val selfIdProvider: () -> UUID? = { null },
    regionSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS,
    regionSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS,
    simIp: String? = null,
    simPort: Int = 0,
) {
    private val payloadLock = Any()

    @Volatile private var sceneStorage: SceneStore? = null

    @Volatile private var heightmapStorage: Heightmap? = null

    /** Non-allocating read view of this neighbor's [SceneStore], or `null` when muted/trimmed. */
    val sceneOrNull: SceneStore? get() = sceneStorage

    /** Non-allocating read view of this neighbor's [Heightmap], or `null` when muted/trimmed. */
    val heightmapOrNull: Heightmap? get() = heightmapStorage

    /** True when a [SceneStore] is currently allocated for this neighbor. */
    val hasScene: Boolean get() = sceneStorage != null

    /** True when a 256x256 [Heightmap] is currently allocated for this neighbor. */
    val hasHeightmap: Boolean get() = heightmapStorage != null

    /** True when either [SceneStore] or [Heightmap] is currently allocated for this neighbor. */
    val hasWorldPayload: Boolean get() = sceneStorage != null || heightmapStorage != null

    /** True when this neighbor is currently granted an active storage slot by [RegionWorldStore]. */
    @Volatile var storageActive: Boolean = false
        internal set

    @Volatile var terrainInfo: TerrainInfo? = null

    @Volatile var waterHeight: Float? = null

    @Volatile var regionSizeX: Float = RegionInfo.sanitizeSizeMeters(regionSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS

    @Volatile var regionSizeY: Float = RegionInfo.sanitizeSizeMeters(regionSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS

    @Volatile var coarseLocations: Incoming.CoarseLocations? = null

    @Volatile var regionName: String? = null

    @Volatile var simIp: String? = simIp

    @Volatile var simPort: Int = simPort

    /** Region grid X index (global origin metres / 256). */
    val gridX: Int get() = (((handle ushr 32) and 0xFFFFFFFFL) / 256L).toInt()

    /** Region grid Y index (global origin metres / 256). */
    val gridY: Int get() = ((handle and 0xFFFFFFFFL) / 256L).toInt()

    /** Lazily allocate and return this neighbor's [SceneStore]. */
    fun getOrCreateScene(): SceneStore {
        sceneStorage?.let { return it }
        return synchronized(payloadLock) {
            sceneStorage ?: SceneStore(selfIdProvider = selfIdProvider).also { sceneStorage = it }
        }
    }

    /** Lazily allocate and return this neighbor's 256x256 [Heightmap]. */
    fun getOrCreateHeightmap(): Heightmap {
        heightmapStorage?.let { return it }
        return synchronized(payloadLock) {
            heightmapStorage ?: Heightmap().also { heightmapStorage = it }
        }
    }

    /**
     * Release the heavy [SceneStore] and [Heightmap] payloads for GC while preserving lightweight
     * neighbor metadata ([coarseLocations], [terrainInfo], [waterHeight], [regionName], endpoint,
     * and dimensions) for radar and border crossing readiness.
     */
    fun releaseWorldPayload(): Boolean = synchronized(payloadLock) {
        val hadScene = sceneStorage != null
        val hadHeightmap = heightmapStorage != null
        sceneStorage?.clear()
        sceneStorage = null
        heightmapStorage = null
        hadScene || hadHeightmap
    }

    fun clear() {
        val _ = releaseWorldPayload()
        storageActive = false
        terrainInfo = null
        waterHeight = null
        coarseLocations = null
    }
}

/**
 * Region-keyed world container indexed by 64-bit region handle.
 *
 * The active root region continues to live in [ViewerSession.scene] and [ViewerSession.heightmap]
 * to preserve all single-region invariants (self-avatar attachments, HUDs, RLVa, terrain sculpting),
 * while neighboring child simulators and demoted departed regions populate [RegionWorldEntry] slots
 * here until promoted on crossing or released on `DisableSimulator` / teleport / disconnect.
 */
class RegionWorldStore(
    private val selfIdProvider: () -> UUID? = { null },
    initialBudget: NeighborStorageBudget = DeviceTierDefaults.STANDARD.resolveNeighborStorageBudget(),
) {
    private val entries = ConcurrentHashMap<Long, RegionWorldEntry>()
    private val activeStorageHandles = ConcurrentHashMap.newKeySet<Long>()
    private val budgetLock = Any()

    @Volatile var maxActiveNeighborRegions: Int = initialBudget.maxActiveNeighborRegions.coerceAtLeast(0)
        private set

    @Volatile var maxNeighborObjectsPerRegion: Int = initialBudget.maxNeighborObjectsPerRegion.coerceAtLeast(0)
        private set

    @Volatile private var trimActiveRegionCeiling: Int? = null

    @Volatile var activeRootHandle: Long = 0L
        internal set(value) {
            if (field != value) {
                field = value
                trimActiveRegionCeiling = null
            }
        }

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision bumped whenever region membership, metadata, or objects change. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _terrainRevision = MutableStateFlow(0L)

    /** Monotonic revision bumped whenever any neighbor region's heightmap or terrain metadata changes. */
    val terrainRevision: StateFlow<Long> = _terrainRevision.asStateFlow()

    val size: Int get() = entries.size

    fun get(handle: Long): RegionWorldEntry? = if (handle == 0L) null else entries[handle]

    /** True when [handle] is currently within the active neighbor storage budget. */
    fun isStorageActive(handle: Long): Boolean = handle != 0L && handle in activeStorageHandles

    /** Snapshot of neighbor region handles currently granted active storage. */
    fun activeStorageHandleSnapshot(): Set<Long> = activeStorageHandles.toSet()

    /** Number of stored neighbor entries that currently hold an allocated [SceneStore] or [Heightmap]. */
    fun activePayloadCount(): Int = entries.values.count { it.hasWorldPayload }

    /** Update the active neighbor region count and per-neighbor object ceiling. */
    fun updateBudget(budget: NeighborStorageBudget) {
        synchronized(budgetLock) {
            maxActiveNeighborRegions = budget.maxActiveNeighborRegions.coerceAtLeast(0)
            maxNeighborObjectsPerRegion = budget.maxNeighborObjectsPerRegion.coerceAtLeast(0)
            trimActiveRegionCeiling = null
        }
    }

    fun getOrCreate(
        handle: Long,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
        simIp: String? = null,
        simPort: Int = 0,
    ): RegionWorldEntry {
        require(handle != 0L) { "Region handle must be non-zero" }
        var created = false
        val entry = entries.computeIfAbsent(handle) {
            created = true
            RegionWorldEntry(
                handle = handle,
                selfIdProvider = selfIdProvider,
                regionSizeX = regionSizeX ?: RegionInfo.DEFAULT_SIZE_METERS,
                regionSizeY = regionSizeY ?: RegionInfo.DEFAULT_SIZE_METERS,
                simIp = simIp,
                simPort = simPort,
            )
        }
        RegionInfo.sanitizeSizeMeters(regionSizeX)?.let { entry.regionSizeX = it }
        RegionInfo.sanitizeSizeMeters(regionSizeY)?.let { entry.regionSizeY = it }
        if (simIp != null) entry.simIp = simIp
        if (simPort > 0) entry.simPort = simPort
        if (created) {
            bumpRevision()
        }
        return entry
    }

    fun findByEndpoint(ip: String, port: Int): RegionWorldEntry? {
        for (entry in entries.values) {
            if (entry.simIp == ip && entry.simPort == port) return entry
        }
        return null
    }

    /** Returns all stored neighbor region entries, excluding [excludeHandle] (defaults to [activeRootHandle]). */
    fun neighborEntries(excludeHandle: Long = activeRootHandle): List<RegionWorldEntry> {
        if (entries.isEmpty()) return emptyList()
        val out = ArrayList<RegionWorldEntry>(entries.size)
        for (entry in entries.values) {
            if (excludeHandle != 0L && entry.handle == excludeHandle) continue
            val _ = out.add(entry)
        }
        return out
    }

    /**
     * Rank connected neighbors by horizontal distance from `(refX, refY)` in [rootHandle] and grant
     * active [SceneStore]/[Heightmap] storage only to the closest neighbors within the active cap.
     *
     * Existing active neighbors are replaced by a closer muted neighbor only when the muted
     * neighbor is closer by more than [hysteresisMeters], preventing allocation thrashing along
     * diagonals or region centers. Demoted or over-budget entries have their world payloads
     * immediately released while keeping lightweight metadata intact.
     */
    fun rebalanceActiveNeighbors(
        rootHandle: Long = activeRootHandle,
        refX: Float = Float.NaN,
        refY: Float = Float.NaN,
        maxActiveRegions: Int = maxActiveNeighborRegions,
        hysteresisMeters: Float = DEFAULT_HYSTERESIS_METERS,
        resetTrimCap: Boolean = false,
    ): NeighborBudgetRebalanceResult = synchronized(budgetLock) {
        if (resetTrimCap) {
            trimActiveRegionCeiling = null
        }
        val effectiveCap = minOf(
            maxActiveRegions.coerceAtLeast(0),
            trimActiveRegionCeiling ?: maxActiveRegions.coerceAtLeast(0),
        )
        val neighbors = neighborEntries(excludeHandle = rootHandle)
        val previousActive = activeStorageHandles.toSet()

        val selected = LinkedHashSet<Long>(effectiveCap.coerceAtLeast(1) * 2)
        if (effectiveCap > 0 && neighbors.isNotEmpty()) {
            val distByHandle = HashMap<Long, Float>(neighbors.size * 2)
            for (entry in neighbors) {
                distByHandle[entry.handle] = distanceMetersToRegion(rootHandle, entry, refX, refY)
            }
            val comparator = compareBy<RegionWorldEntry>({ distByHandle[it.handle] ?: Float.POSITIVE_INFINITY }, { it.handle })
            val currentActiveEntries = neighbors.filter { it.handle in previousActive }.sortedWith(comparator)
            val currentMutedEntries = neighbors.filter { it.handle !in previousActive }.sortedWith(comparator)

            // 1. Keep up to effectiveCap closest currently-active entries.
            for (i in 0 until minOf(currentActiveEntries.size, effectiveCap)) {
                val _ = selected.add(currentActiveEntries[i].handle)
            }

            // 2. Fill any open slots from the closest muted entries.
            var nextMutedIdx = 0
            while (selected.size < effectiveCap && nextMutedIdx < currentMutedEntries.size) {
                val _ = selected.add(currentMutedEntries[nextMutedIdx].handle)
                nextMutedIdx++
            }

            // 3. Swap closer muted neighbors in for farthest active neighbors when outside hysteresis band.
            val safeHysteresis = hysteresisMeters.coerceAtLeast(0f)
            while (nextMutedIdx < currentMutedEntries.size && selected.size == effectiveCap) {
                val bestMuted = currentMutedEntries[nextMutedIdx]
                val bestMutedDist = distByHandle[bestMuted.handle] ?: Float.POSITIVE_INFINITY
                if (!bestMutedDist.isFinite()) break
                var worstHandle = 0L
                var worstDist = Float.NEGATIVE_INFINITY
                for (handle in selected) {
                    val d = distByHandle[handle] ?: Float.POSITIVE_INFINITY
                    if (d > worstDist || (d == worstDist && handle > worstHandle)) {
                        worstDist = d
                        worstHandle = handle
                    }
                }
                if (worstHandle != 0L && bestMutedDist + safeHysteresis < worstDist) {
                    val _ = selected.remove(worstHandle)
                    val _ = selected.add(bestMuted.handle)
                    nextMutedIdx++
                } else {
                    break
                }
            }
        }

        val promoted = LinkedHashSet<Long>()
        val demoted = LinkedHashSet<Long>()
        for (handle in selected) {
            if (handle !in previousActive) {
                val _ = promoted.add(handle)
            }
        }
        for (handle in previousActive) {
            if (handle !in selected) {
                val _ = demoted.add(handle)
            }
        }

        activeStorageHandles.clear()
        val _ = activeStorageHandles.addAll(selected)

        var payloadMutated = false
        val maxObjects = maxNeighborObjectsPerRegion
        for (entry in neighbors) {
            val active = entry.handle in selected
            entry.storageActive = active
            if (!active) {
                if (entry.releaseWorldPayload()) {
                    payloadMutated = true
                    val _ = demoted.add(entry.handle)
                }
            } else {
                val existingScene = entry.sceneOrNull
                if (existingScene != null && existingScene.size > maxObjects) {
                    if (existingScene.trimToMaxObjects(maxObjects) > 0) {
                        payloadMutated = true
                    }
                }
            }
        }

        if (payloadMutated || promoted.isNotEmpty() || demoted.isNotEmpty()) {
            bumpRevision()
            bumpTerrainRevision()
        }
        NeighborBudgetRebalanceResult(
            promotedHandles = promoted,
            demotedHandles = demoted,
        )
    }

    /**
     * Release neighbor [SceneStore] and [Heightmap] payloads in response to Android memory pressure
     * while preserving lightweight neighbor metadata ([RegionWorldEntry.coarseLocations], endpoint,
     * dimensions, and region info) for neighbor radar and crossing readiness.
     *
     * - [MemoryTrimTier.MODERATE]: releases the farthest half of active/populated neighbor payloads.
     * - [MemoryTrimTier.NORMAL]: keeps at most the single closest active/populated neighbor payload.
     * - [MemoryTrimTier.AGGRESSIVE]: releases all neighbor [SceneStore] and [Heightmap] payloads.
     *
     * @return the set of neighbor region handles whose payloads were released or deactivated.
     */
    fun trimMemory(
        tier: MemoryTrimTier,
        rootHandle: Long = activeRootHandle,
        refX: Float = Float.NaN,
        refY: Float = Float.NaN,
    ): Set<Long> = synchronized(budgetLock) {
        val neighbors = neighborEntries(excludeHandle = rootHandle)
        if (neighbors.isEmpty()) {
            if (tier == MemoryTrimTier.AGGRESSIVE) {
                trimActiveRegionCeiling = 0
                activeStorageHandles.clear()
            }
            return@synchronized emptySet()
        }
        val candidates = neighbors
            .filter { it.hasWorldPayload || it.handle in activeStorageHandles }
            .sortedWith(
                compareBy<RegionWorldEntry>(
                    { distanceMetersToRegion(rootHandle, it, refX, refY) },
                    { it.handle },
                ),
            )
        val keepCount = when (tier) {
            MemoryTrimTier.MODERATE -> candidates.size / 2
            MemoryTrimTier.NORMAL -> if (candidates.size > 1) 1 else 0
            MemoryTrimTier.AGGRESSIVE -> 0
        }
        trimActiveRegionCeiling = keepCount

        val keepHandles = LinkedHashSet<Long>(keepCount.coerceAtLeast(1) * 2)
        for (i in 0 until minOf(keepCount, candidates.size)) {
            val _ = keepHandles.add(candidates[i].handle)
        }

        val released = LinkedHashSet<Long>()
        var payloadMutated = false
        for (entry in neighbors) {
            if (entry.handle in keepHandles) {
                entry.storageActive = true
            } else {
                val wasActive = activeStorageHandles.remove(entry.handle)
                entry.storageActive = false
                val hadPayload = entry.releaseWorldPayload()
                if (wasActive || hadPayload) {
                    val _ = released.add(entry.handle)
                    if (hadPayload) payloadMutated = true
                }
            }
        }
        activeStorageHandles.clear()
        val _ = activeStorageHandles.addAll(keepHandles)

        if (payloadMutated || released.isNotEmpty()) {
            bumpRevision()
            bumpTerrainRevision()
        }
        released
    }

    fun remove(handle: Long): RegionWorldEntry? {
        if (handle == 0L) return null
        val _ = activeStorageHandles.remove(handle)
        val removed = entries.remove(handle) ?: return null
        removed.clear()
        bumpRevision()
        bumpTerrainRevision()
        return removed
    }

    fun removeByEndpoint(ip: String, port: Int): RegionWorldEntry? {
        val match = findByEndpoint(ip, port) ?: return null
        return remove(match.handle)
    }

    /** Remove all neighbor entries (preserving none) and release their SceneStore/Heightmap state. */
    fun clearAll() {
        if (entries.isEmpty() && activeRootHandle == 0L && activeStorageHandles.isEmpty()) return
        val snapshot = entries.values.toList()
        entries.clear()
        activeStorageHandles.clear()
        trimActiveRegionCeiling = null
        activeRootHandle = 0L
        for (entry in snapshot) {
            entry.clear()
        }
        bumpRevision()
        bumpTerrainRevision()
    }

    /** Remove all neighbor entries except [keepHandles]. */
    fun retainOnly(keepHandles: Set<Long>) {
        var changed = false
        for (handle in entries.keys.toList()) {
            if (handle !in keepHandles) {
                val _ = activeStorageHandles.remove(handle)
                entries.remove(handle)?.clear()
                changed = true
            }
        }
        if (changed) {
            bumpRevision()
            bumpTerrainRevision()
        }
    }

    fun notifyUpdated() {
        bumpRevision()
    }

    fun notifyTerrainUpdated() {
        bumpTerrainRevision()
        bumpRevision()
    }

    private fun bumpRevision() {
        _revision.update { it + 1L }
    }

    private fun bumpTerrainRevision() {
        _terrainRevision.update { it + 1L }
    }

    companion object {
        /** Hysteresis margin (meters) preventing active-neighbor thrashing near equidistant borders. */
        const val DEFAULT_HYSTERESIS_METERS: Float = 12f

        /**
         * Horizontal distance in meters from `(refX, refY)` in [rootHandle]'s local coordinate
         * frame to the nearest point inside [entry]'s XY footprint. Returns [Float.POSITIVE_INFINITY]
         * when [rootHandle] is unknown or reference coordinates are non-finite.
         */
        fun distanceMetersToRegion(
            rootHandle: Long,
            entry: RegionWorldEntry,
            refX: Float,
            refY: Float,
        ): Float {
            if (rootHandle == 0L || entry.handle == 0L || !refX.isFinite() || !refY.isFinite()) {
                return Float.POSITIVE_INFINITY
            }
            val offset = computeOffsetMeters(rootHandle, entry.handle)
            val clampedX = refX.coerceIn(offset.dx, offset.dx + entry.regionSizeX)
            val clampedY = refY.coerceIn(offset.dy, offset.dy + entry.regionSizeY)
            return hypot(refX - clampedX, refY - clampedY)
        }

        /**
         * Compute [neighborHandle]'s SW-origin offset in metres relative to [rootHandle]'s SW origin:
         * `(neighborOriginX - rootOriginX, neighborOriginY - rootOriginY)`.
         * Works identically for 256m standard regions and OpenSim VarRegions because 64-bit region
         * handles encode global SW-corner metres in the high/low 32-bit words.
         */
        fun computeOffsetMeters(rootHandle: Long, neighborHandle: Long): RegionOffset {
            if (rootHandle == 0L || neighborHandle == 0L || rootHandle == neighborHandle) {
                return RegionOffset(0f, 0f)
            }
            val rootOriginX = (rootHandle ushr 32) and 0xFFFFFFFFL
            val rootOriginY = rootHandle and 0xFFFFFFFFL
            val neighborOriginX = (neighborHandle ushr 32) and 0xFFFFFFFFL
            val neighborOriginY = neighborHandle and 0xFFFFFFFFL
            return RegionOffset(
                dx = (neighborOriginX - rootOriginX).toFloat(),
                dy = (neighborOriginY - rootOriginY).toFloat(),
            )
        }

        /**
         * Classify [neighborHandle] into one of the 8 adjacent [NeighborSlot]s around [originHandle],
         * accounting for both 256m standard regions and OpenSim VarRegion sizes. Returns `null` when
         * the two regions do not share an edge or corner.
         */
        fun classifyNeighborSlot(
            originHandle: Long,
            originSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS,
            originSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS,
            neighborHandle: Long,
            neighborSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS,
            neighborSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS,
        ): NeighborSlot? {
            if (originHandle == 0L || neighborHandle == 0L || originHandle == neighborHandle) return null
            val offset = computeOffsetMeters(originHandle, neighborHandle)
            val dx = offset.dx
            val dy = offset.dy
            val ox = RegionInfo.sanitizeSizeMeters(originSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS
            val oy = RegionInfo.sanitizeSizeMeters(originSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS
            val nx = RegionInfo.sanitizeSizeMeters(neighborSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS
            val ny = RegionInfo.sanitizeSizeMeters(neighborSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS

            val eps = 0.5f
            val touchesEast = kotlin.math.abs(dx - ox) <= eps
            val touchesWest = kotlin.math.abs(dx + nx) <= eps
            val touchesNorth = kotlin.math.abs(dy - oy) <= eps
            val touchesSouth = kotlin.math.abs(dy + ny) <= eps
            val overlapsX = dx < ox - eps && dx + nx > eps
            val overlapsY = dy < oy - eps && dy + ny > eps

            return when {
                touchesEast && touchesNorth -> NeighborSlot.NORTH_EAST
                touchesWest && touchesNorth -> NeighborSlot.NORTH_WEST
                touchesEast && touchesSouth -> NeighborSlot.SOUTH_EAST
                touchesWest && touchesSouth -> NeighborSlot.SOUTH_WEST
                touchesEast && overlapsY -> NeighborSlot.EAST
                touchesWest && overlapsY -> NeighborSlot.WEST
                touchesNorth && overlapsX -> NeighborSlot.NORTH
                touchesSouth && overlapsX -> NeighborSlot.SOUTH
                else -> null
            }
        }
    }
}
