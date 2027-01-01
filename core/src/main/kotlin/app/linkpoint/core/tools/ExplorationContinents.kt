package app.linkpoint.core.tools

import kotlin.math.roundToInt

/** Tracked Second Life continents for Exploration Passport completion progress. */
enum class ExplorationContinentId {
    BELLISSERIA,
    MAINLAND,
}

/** Grid bounding box and target region milestone for a tracked continent. */
data class ExplorationContinentBounds(
    val id: ExplorationContinentId,
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
    val targetSimCount: Int,
) {
    fun contains(gridX: Int, gridY: Int): Boolean = gridX in minX..maxX && gridY in minY..maxY
}

/** Completion metrics for a single tracked continent. */
data class ExplorationContinentProgress(
    val id: ExplorationContinentId,
    val visitedCount: Int,
    val targetCount: Int,
) {
    val fraction: Float
        get() = if (targetCount <= 0) 0f else (visitedCount.toFloat() / targetCount.toFloat()).coerceIn(0f, 1f)

    val percent: Int
        get() = (fraction * 100f).roundToInt().coerceIn(0, 100)
}

/** Aggregated Exploration Passport progress summary across all visited regions. */
data class ExplorationProgressSummary(
    val totalUniqueRegions: Int,
    val totalVisits: Int,
    val continents: List<ExplorationContinentProgress>,
) {
    fun progressFor(id: ExplorationContinentId): ExplorationContinentProgress? = continents.firstOrNull { it.id == id }
}

/**
 * Canonical non-overlapping grid bounding boxes for Bellisseria and Mainland exploration progress.
 */
object ExplorationContinents {
    val BELLISSERIA = ExplorationContinentBounds(
        id = ExplorationContinentId.BELLISSERIA,
        minX = 1020,
        maxX = 1075,
        minY = 945,
        maxY = 1025,
        targetSimCount = 200,
    )

    val MAINLAND = ExplorationContinentBounds(
        id = ExplorationContinentId.MAINLAND,
        minX = 940,
        maxX = 1019,
        minY = 860,
        maxY = 1080,
        targetSimCount = 500,
    )

    val ALL: List<ExplorationContinentBounds> = listOf(BELLISSERIA, MAINLAND)

    /** Returns the tracked continent containing `(gridX, gridY)`, or `null` for estates/other grids. */
    fun continentFor(gridX: Int, gridY: Int): ExplorationContinentId? = ALL.firstOrNull { it.contains(gridX, gridY) }?.id

    /** Computes unique region totals and continent completion progress from visited `(gridX, gridY) -> visitCount` records. */
    fun summarize(visitedCountsByCoord: Map<Pair<Int, Int>, Int>): ExplorationProgressSummary {
        var totalVisits = 0
        val countsByContinent = HashMap<ExplorationContinentId, Int>(ALL.size)
        for ((coord, visits) in visitedCountsByCoord) {
            totalVisits += visits.coerceAtLeast(1)
            val continent = continentFor(coord.first, coord.second)
            if (continent != null) {
                countsByContinent[continent] = (countsByContinent[continent] ?: 0) + 1
            }
        }
        val continents = ALL.map { bounds ->
            ExplorationContinentProgress(
                id = bounds.id,
                visitedCount = countsByContinent[bounds.id] ?: 0,
                targetCount = bounds.targetSimCount,
            )
        }
        return ExplorationProgressSummary(
            totalUniqueRegions = visitedCountsByCoord.size,
            totalVisits = totalVisits,
            continents = continents,
        )
    }
}
