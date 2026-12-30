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

/**
 * Per-region world state owned by [RegionWorldStore], indexed by 64-bit region [handle].
 * Holds the region's own [SceneStore], [Heightmap], terrain metadata, water level, dimensions
 * (supporting both 256m standard regions and OpenSim VarRegions), and latest coarse locations.
 */
class RegionWorldEntry(
    val handle: Long,
    selfIdProvider: () -> UUID? = { null },
    regionSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS,
    regionSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS,
    simIp: String? = null,
    simPort: Int = 0,
) {
    val scene: SceneStore = SceneStore(selfIdProvider = selfIdProvider)
    val heightmap: Heightmap = Heightmap()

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

    fun clear() {
        scene.clear()
        heightmap.clear()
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
) {
    private val entries = ConcurrentHashMap<Long, RegionWorldEntry>()

    @Volatile var activeRootHandle: Long = 0L
        internal set

    private val _revision = MutableStateFlow(0L)

    /** Monotonic revision bumped whenever region membership, metadata, or objects change. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _terrainRevision = MutableStateFlow(0L)

    /** Monotonic revision bumped whenever any neighbor region's heightmap or terrain metadata changes. */
    val terrainRevision: StateFlow<Long> = _terrainRevision.asStateFlow()

    val size: Int get() = entries.size

    fun get(handle: Long): RegionWorldEntry? = if (handle == 0L) null else entries[handle]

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

    fun remove(handle: Long): RegionWorldEntry? {
        if (handle == 0L) return null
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
        if (entries.isEmpty() && activeRootHandle == 0L) return
        val snapshot = entries.values.toList()
        entries.clear()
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
