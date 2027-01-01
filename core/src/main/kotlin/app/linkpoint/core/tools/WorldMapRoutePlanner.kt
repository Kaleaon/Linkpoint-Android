package app.linkpoint.core.tools

import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.net.MapBlockInfo
import java.util.PriorityQueue
import kotlin.math.abs

/** Cardinal crossing direction between two orthogonally adjacent regions. */
enum class CardinalBearing(val shortCode: String) {
    NORTH("N"),
    SOUTH("S"),
    EAST("E"),
    WEST("W"),
}

/** Single region waypoint along a contiguous sim-to-sim route. */
data class RouteWaypoint(
    val gridX: Int,
    val gridY: Int,
    val regionName: String,
    val access: Int?,
) {
    val gridKey: Pair<Int, Int> get() = gridX to gridY
}

/** Contiguous four-way online route across Second Life / OpenSimulator regions. */
data class ContiguousRoute(
    val waypoints: List<RouteWaypoint>,
    val totalCrossings: Int = (waypoints.size - 1).coerceAtLeast(0),
    val estimatedDistanceMeters: Int = (waypoints.size - 1).coerceAtLeast(0) * REGION_SIZE_METERS,
) {
    val destination: RouteWaypoint? get() = waypoints.lastOrNull()

    companion object {
        const val REGION_SIZE_METERS = 256
    }
}

/** Live crossing guidance derived from an active [ContiguousRoute] and current grid coordinates. */
data class RouteGuidance(
    val nextRegionName: String,
    val nextGridX: Int,
    val nextGridY: Int,
    val bearing: CardinalBearing,
    val remainingCrossings: Int,
    val remainingDistanceMeters: Int,
)

/** Reason why a contiguous route could not be computed. */
enum class RouteUnreachableReason {
    DESTINATION_OFFLINE,
    EXCEEDS_MATURITY,
    NO_CONTIGUOUS_PATH,
    TOO_FAR,
}

/** Result of planning a contiguous route between two grid coordinates. */
sealed interface RoutePlanResult {
    data class Found(val route: ContiguousRoute) : RoutePlanResult
    data object AlreadyAtDestination : RoutePlanResult
    data class Unreachable(val reason: RouteUnreachableReason) : RoutePlanResult
}

/** Bounded grid rectangle for corridor `MapBlockRequest` queries. */
data class CorridorBounds(
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
)

/**
 * Four-way (North, South, East, West) A* pathfinder over [MapBlockInfo] tiles.
 * Only traverses online regions where [MapTiles.isBlockOnline] is true and respects
 * optional [MaturityRating] restrictions.
 */
object WorldMapRoutePlanner {
    /** Maximum Chebyshev span in regions for a single bounded corridor query. */
    const val MAX_CORRIDOR_SPAN_REGIONS = 24

    /** Maximum expanded A* nodes per planning call to bound CPU work. */
    const val MAX_SEARCH_NODES = 2_048

    private val CARDINAL_OFFSETS = arrayOf(
        intArrayOf(0, 1), // North
        intArrayOf(0, -1), // South
        intArrayOf(1, 0), // East
        intArrayOf(-1, 0), // West
    )

    /** Returns true when a region's `SimAccess` code is allowed under [maxMaturity] (or unconstrained when null). */
    fun isBlockAllowedByMaturity(access: Int?, maxMaturity: MaturityRating?): Boolean {
        if (maxMaturity == null) return true
        val required = when (access) {
            13 -> MaturityRating.GENERAL
            21 -> MaturityRating.MODERATE
            42 -> MaturityRating.ADULT
            else -> return true
        }
        return maxMaturity.allows(required)
    }

    /**
     * Computes a bounded corridor rectangle around `(startX, startY)` and `(goalX, goalY)` for
     * fetching missing `MapBlockInfo` tiles without flooding the simulator. Returns `null` when
     * the destination is farther than [MAX_CORRIDOR_SPAN_REGIONS] away.
     */
    fun computeCorridorBounds(
        startX: Int,
        startY: Int,
        goalX: Int,
        goalY: Int,
        marginRegions: Int = 3,
    ): CorridorBounds? {
        val dx = abs(goalX - startX)
        val dy = abs(goalY - startY)
        if (maxOf(dx, dy) > MAX_CORRIDOR_SPAN_REGIONS) return null
        val margin = marginRegions.coerceIn(0, 6)
        val minX = (minOf(startX, goalX) - margin).coerceAtLeast(0)
        val maxX = (maxOf(startX, goalX) + margin).coerceIn(minX, 65535)
        val minY = (minOf(startY, goalY) - margin).coerceAtLeast(0)
        val maxY = (maxOf(startY, goalY) + margin).coerceIn(minY, 65535)
        return CorridorBounds(minX = minX, maxX = maxX, minY = minY, maxY = maxY)
    }

    /**
     * Finds the shortest four-way contiguous online path from `(startX, startY)` to `(goalX, goalY)`
     * over [blocks].
     */
    fun findRoute(
        startX: Int,
        startY: Int,
        startRegionName: String?,
        startAccess: Int?,
        goalX: Int,
        goalY: Int,
        blocks: Map<Pair<Int, Int>, MapBlockInfo>,
        maxMaturity: MaturityRating? = null,
    ): RoutePlanResult {
        if (startX == goalX && startY == goalY) {
            return RoutePlanResult.AlreadyAtDestination
        }
        if (maxOf(abs(goalX - startX), abs(goalY - startY)) > MAX_CORRIDOR_SPAN_REGIONS) {
            return RoutePlanResult.Unreachable(RouteUnreachableReason.TOO_FAR)
        }
        val goalBlock = blocks[goalX to goalY]
        if (!MapTiles.isBlockOnline(goalBlock)) {
            return RoutePlanResult.Unreachable(RouteUnreachableReason.DESTINATION_OFFLINE)
        }
        if (!isBlockAllowedByMaturity(goalBlock?.access, maxMaturity)) {
            return RoutePlanResult.Unreachable(RouteUnreachableReason.EXCEEDS_MATURITY)
        }

        val startKey = startX to startY
        val goalKey = goalX to goalY

        val openSet = PriorityQueue<AStarNode>(compareBy<AStarNode> { it.fScore }.thenBy { it.hScore })
        val gScore = HashMap<Pair<Int, Int>, Int>()
        val cameFrom = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        val closed = HashSet<Pair<Int, Int>>()

        val initialH = manhattan(startX, startY, goalX, goalY)
        gScore[startKey] = 0
        openSet.add(AStarNode(startX, startY, gScore = 0, hScore = initialH))

        var expanded = 0
        while (openSet.isNotEmpty() && expanded < MAX_SEARCH_NODES) {
            val current = openSet.poll() ?: break
            val currentKey = current.x to current.y
            if (!closed.add(currentKey)) continue
            if (currentKey == goalKey) {
                val waypoints = reconstructWaypoints(
                    goalKey = goalKey,
                    startKey = startKey,
                    startRegionName = startRegionName,
                    startAccess = startAccess,
                    cameFrom = cameFrom,
                    blocks = blocks,
                )
                return RoutePlanResult.Found(ContiguousRoute(waypoints = waypoints))
            }
            expanded++
            val nextG = current.gScore + 1
            for (dir in CARDINAL_OFFSETS) {
                val nx = current.x + dir[0]
                val ny = current.y + dir[1]
                if (nx < 0 || ny < 0 || nx > 65535 || ny > 65535) continue
                val neighborKey = nx to ny
                if (neighborKey in closed) continue
                val block = blocks[neighborKey]
                if (!MapTiles.isBlockOnline(block)) continue
                if (!isBlockAllowedByMaturity(block?.access, maxMaturity)) continue
                val prevG = gScore[neighborKey]
                if (prevG == null || nextG < prevG) {
                    cameFrom[neighborKey] = currentKey
                    gScore[neighborKey] = nextG
                    val h = manhattan(nx, ny, goalX, goalY)
                    openSet.add(AStarNode(nx, ny, gScore = nextG, hScore = h))
                }
            }
        }
        return RoutePlanResult.Unreachable(RouteUnreachableReason.NO_CONTIGUOUS_PATH)
    }

    /** Computes the cardinal bearing from `(fromX, fromY)` toward `(toX, toY)`. */
    fun cardinalBearing(fromX: Int, fromY: Int, toX: Int, toY: Int): CardinalBearing {
        val dx = toX - fromX
        val dy = toY - fromY
        return if (abs(dx) >= abs(dy)) {
            if (dx >= 0) CardinalBearing.EAST else CardinalBearing.WEST
        } else {
            if (dy >= 0) CardinalBearing.NORTH else CardinalBearing.SOUTH
        }
    }

    /**
     * Computes live next-crossing guidance for [route] given the avatar's current region
     * `(currentGridX, currentGridY)`. Returns `null` when the route is empty or arrived.
     */
    fun computeGuidance(
        route: ContiguousRoute?,
        currentGridX: Int,
        currentGridY: Int,
    ): RouteGuidance? {
        if (route == null || route.waypoints.size < 2) return null
        val dest = route.waypoints.last()
        if (currentGridX == dest.gridX && currentGridY == dest.gridY) return null

        val currentIndex = route.waypoints.indexOfFirst { it.gridX == currentGridX && it.gridY == currentGridY }
        val nextIndex = when {
            currentIndex in 0 until route.waypoints.lastIndex -> currentIndex + 1

            else -> {
                // Off-route fallback: guide toward the closest remaining waypoint after start
                var bestIdx = 1
                var bestDist = Int.MAX_VALUE
                for (i in 1..route.waypoints.lastIndex) {
                    val wp = route.waypoints[i]
                    val d = manhattan(currentGridX, currentGridY, wp.gridX, wp.gridY)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                bestIdx
            }
        }
        val nextWp = route.waypoints[nextIndex]
        val remainingCrossings = if (currentIndex in 0 until route.waypoints.lastIndex) {
            route.waypoints.lastIndex - currentIndex
        } else {
            (route.waypoints.lastIndex - nextIndex + 1).coerceAtLeast(1)
        }
        return RouteGuidance(
            nextRegionName = nextWp.regionName,
            nextGridX = nextWp.gridX,
            nextGridY = nextWp.gridY,
            bearing = cardinalBearing(currentGridX, currentGridY, nextWp.gridX, nextWp.gridY),
            remainingCrossings = remainingCrossings,
            remainingDistanceMeters = remainingCrossings * ContiguousRoute.REGION_SIZE_METERS,
        )
    }

    /**
     * Advances [route] when the avatar crosses into `(currentGridX, currentGridY)`.
     * Returns `null` upon arrival at the final destination to clear the route automatically.
     */
    fun advanceRouteOnRegionChange(
        route: ContiguousRoute?,
        currentGridX: Int,
        currentGridY: Int,
    ): ContiguousRoute? {
        if (route == null || route.waypoints.isEmpty()) return null
        val dest = route.waypoints.last()
        if (currentGridX == dest.gridX && currentGridY == dest.gridY) {
            return null
        }
        val idx = route.waypoints.indexOfFirst { it.gridX == currentGridX && it.gridY == currentGridY }
        if (idx <= 0) return route
        val remaining = route.waypoints.drop(idx)
        return ContiguousRoute(waypoints = remaining)
    }

    private fun reconstructWaypoints(
        goalKey: Pair<Int, Int>,
        startKey: Pair<Int, Int>,
        startRegionName: String?,
        startAccess: Int?,
        cameFrom: Map<Pair<Int, Int>, Pair<Int, Int>>,
        blocks: Map<Pair<Int, Int>, MapBlockInfo>,
    ): List<RouteWaypoint> {
        val reversed = ArrayList<Pair<Int, Int>>()
        var cursor: Pair<Int, Int>? = goalKey
        while (cursor != null) {
            reversed += cursor
            if (cursor == startKey) break
            cursor = cameFrom[cursor]
        }
        reversed.reverse()
        return reversed.map { (gx, gy) ->
            val block = blocks[gx to gy]
            val name = block?.name?.takeIf { it.isNotBlank() }
                ?: if (gx == startKey.first && gy == startKey.second) {
                    startRegionName?.takeIf { it.isNotBlank() } ?: "$gx, $gy"
                } else {
                    "$gx, $gy"
                }
            val access = block?.access
                ?: if (gx == startKey.first && gy == startKey.second) startAccess else null
            RouteWaypoint(gridX = gx, gridY = gy, regionName = name, access = access)
        }
    }

    private fun manhattan(ax: Int, ay: Int, bx: Int, by: Int): Int = abs(ax - bx) + abs(ay - by)

    private data class AStarNode(
        val x: Int,
        val y: Int,
        val gScore: Int,
        val hScore: Int,
    ) {
        val fScore: Int get() = gScore + hScore
    }
}
