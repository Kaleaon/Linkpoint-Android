package app.linkpoint.viewer.world

import app.linkpoint.core.NeighborSlot
import app.linkpoint.core.RegionWorldEntry
import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.terrain.Heightmap

/**
 * Snapshot of 256x256 height arrays for up to 8 adjacent neighbor regions around a target region,
 * enabling seamless border vertex bridging (`x = 256`, `y = 256`) and continuous central-difference
 * normals across all 8 cardinal and diagonal borders (matching Official SL Viewer / Firestorm
 * `LLWorld::addRegion` + `LLSurface::connectNeighbor`).
 */
internal class AdjacentTerrainHeights(
    val east: FloatArray? = null,
    val west: FloatArray? = null,
    val north: FloatArray? = null,
    val south: FloatArray? = null,
    val northEast: FloatArray? = null,
    val northWest: FloatArray? = null,
    val southEast: FloatArray? = null,
    val southWest: FloatArray? = null,
    val version: Long = 0L,
) {
    val hasEast: Boolean get() = east != null
    val hasWest: Boolean get() = west != null
    val hasNorth: Boolean get() = north != null
    val hasSouth: Boolean get() = south != null
    val hasAny: Boolean
        get() = east != null || west != null || north != null || south != null ||
            northEast != null || northWest != null || southEast != null || southWest != null

    /**
     * Sample a height at extended coordinates `(x, y)` in `-1..256` x `-1..256`, bridging into
     * the corresponding adjacent neighbor's border row/column/corner when available and clamping
     * cleanly to `[0, 255]` when a neighbor slot is absent.
     */
    fun sampleHeight(heights: FloatArray, x: Int, y: Int): Float {
        val n = Heightmap.SIZE
        val maxIdx = n - 1
        if (x in 0..maxIdx && y in 0..maxIdx) {
            return heights[y * n + x]
        }
        return when {
            x >= n && y >= n -> {
                northEast?.get(0)
                    ?: east?.get(maxIdx * n)
                    ?: north?.get(maxIdx)
                    ?: heights[maxIdx * n + maxIdx]
            }

            x < 0 && y >= n -> {
                northWest?.get(maxIdx)
                    ?: west?.get(maxIdx * n + maxIdx)
                    ?: north?.get(0)
                    ?: heights[maxIdx * n]
            }

            x >= n && y < 0 -> {
                southEast?.get(maxIdx * n)
                    ?: east?.get(0)
                    ?: south?.get(maxIdx * n + maxIdx)
                    ?: heights[maxIdx]
            }

            x < 0 && y < 0 -> {
                southWest?.get(maxIdx * n + maxIdx)
                    ?: west?.get(maxIdx)
                    ?: south?.get(maxIdx * n)
                    ?: heights[0]
            }

            x >= n -> {
                val cy = y.coerceIn(0, maxIdx)
                east?.get(cy * n) ?: heights[cy * n + maxIdx]
            }

            x < 0 -> {
                val cy = y.coerceIn(0, maxIdx)
                west?.get(cy * n + maxIdx) ?: heights[cy * n]
            }

            y >= n -> {
                val cx = x.coerceIn(0, maxIdx)
                north?.get(cx) ?: heights[maxIdx * n + cx]
            }

            else -> { // y < 0
                val cx = x.coerceIn(0, maxIdx)
                south?.get(maxIdx * n + cx) ?: heights[cx]
            }
        }
    }
}

/** Lightweight descriptor of a region's heightmap for 8-neighbor stitching resolution. */
internal data class TerrainRegionSnapshot(
    val handle: Long,
    val sizeX: Float,
    val sizeY: Float,
    val heightmap: Heightmap,
)

/** Resolves 8-neighbor [AdjacentTerrainHeights] around any root or neighbor region. */
internal object TerrainEdgeStitcher {
    fun resolveAdjacentHeights(
        targetHandle: Long,
        targetSizeX: Float,
        targetSizeY: Float,
        candidates: List<TerrainRegionSnapshot>,
    ): AdjacentTerrainHeights? {
        if (targetHandle == 0L || candidates.isEmpty()) return null
        var east: FloatArray? = null
        var west: FloatArray? = null
        var north: FloatArray? = null
        var south: FloatArray? = null
        var northEast: FloatArray? = null
        var northWest: FloatArray? = null
        var southEast: FloatArray? = null
        var southWest: FloatArray? = null
        var versionHash = 17L
        var any = false

        for (candidate in candidates) {
            if (candidate.handle == 0L || candidate.handle == targetHandle) continue
            if (candidate.heightmap.patchCount == 0) continue
            val slot = RegionWorldStore.classifyNeighborSlot(
                originHandle = targetHandle,
                originSizeX = targetSizeX,
                originSizeY = targetSizeY,
                neighborHandle = candidate.handle,
                neighborSizeX = candidate.sizeX,
                neighborSizeY = candidate.sizeY,
            ) ?: continue
            val heights = candidate.heightmap.snapshotHeights()
            val slotBit = 1L shl slot.ordinal
            versionHash = 31L * versionHash + (slotBit xor (candidate.heightmap.version.toLong() * 1315423911L))
            any = true
            when (slot) {
                NeighborSlot.EAST -> east = heights
                NeighborSlot.WEST -> west = heights
                NeighborSlot.NORTH -> north = heights
                NeighborSlot.SOUTH -> south = heights
                NeighborSlot.NORTH_EAST -> northEast = heights
                NeighborSlot.NORTH_WEST -> northWest = heights
                NeighborSlot.SOUTH_EAST -> southEast = heights
                NeighborSlot.SOUTH_WEST -> southWest = heights
            }
        }
        if (!any) return null
        return AdjacentTerrainHeights(
            east = east,
            west = west,
            north = north,
            south = south,
            northEast = northEast,
            northWest = northWest,
            southEast = southEast,
            southWest = southWest,
            version = versionHash,
        )
    }

    fun buildRegionSnapshots(
        rootHandle: Long,
        rootRegion: RegionInfo?,
        rootHeightmap: Heightmap,
        neighbors: List<RegionWorldEntry>,
    ): List<TerrainRegionSnapshot> {
        val out = ArrayList<TerrainRegionSnapshot>(neighbors.size + 1)
        if (rootHandle != 0L && rootHeightmap.patchCount > 0) {
            val _ = out.add(
                TerrainRegionSnapshot(
                    handle = rootHandle,
                    sizeX = rootRegion?.regionSizeX ?: RegionInfo.DEFAULT_SIZE_METERS,
                    sizeY = rootRegion?.regionSizeY ?: RegionInfo.DEFAULT_SIZE_METERS,
                    heightmap = rootHeightmap,
                ),
            )
        }
        for (entry in neighbors) {
            val entryHeightmap = entry.heightmapOrNull ?: continue
            if (entryHeightmap.patchCount > 0) {
                val _ = out.add(
                    TerrainRegionSnapshot(
                        handle = entry.handle,
                        sizeX = entry.regionSizeX,
                        sizeY = entry.regionSizeY,
                        heightmap = entryHeightmap,
                    ),
                )
            }
        }
        return out
    }
}
