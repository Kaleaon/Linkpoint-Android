package app.linkpoint.viewer.ui

import app.linkpoint.core.tools.RegionRatingKind

/** Sorting options for the Places Region Tracker watchlist. */
enum class RegionTrackerSortMode {
    AGENTS,
    LABEL,
    REGION_NAME,
}

/** Live reachability status for a tracked region. */
enum class RegionTrackerStatus {
    UNKNOWN,
    ONLINE,
    OFFLINE,
}

/** Result of attempting to add or update a region in the Region Tracker watchlist. */
enum class TrackRegionResult {
    ADDED,
    UPDATED,
    LIMIT_REACHED,
    INVALID_NAME,
}

/** Persisted user-configured entry in the per-account/per-grid Region Tracker watchlist. */
data class TrackedRegionEntry(
    val regionName: String,
    val customLabel: String = "",
    val lastGridX: Int? = null,
    val lastGridY: Int? = null,
    val addedAtMs: Long = 0L,
) {
    val displayTitle: String
        get() = customLabel.trim().ifEmpty { regionName }

    val hasCustomLabel: Boolean
        get() = customLabel.isNotBlank() && !customLabel.trim().equals(regionName.trim(), ignoreCase = true)
}

/** Transient live status polled from `MapNameRequest` -> `MapBlockReply` for a tracked region. */
data class TrackedRegionLiveState(
    val status: RegionTrackerStatus = RegionTrackerStatus.UNKNOWN,
    val rating: RegionRatingKind = RegionRatingKind.UNKNOWN,
    val agents: Int? = null,
    val gridX: Int? = null,
    val gridY: Int? = null,
    val access: Int? = null,
    val updatedAtMs: Long = 0L,
)

/** Combined persisted entry and live status rendered as a card in the Region Tracker tab. */
data class TrackedRegionItem(
    val entry: TrackedRegionEntry,
    val live: TrackedRegionLiveState = TrackedRegionLiveState(),
) {
    val effectiveGridX: Int?
        get() = live.gridX ?: entry.lastGridX

    val effectiveGridY: Int?
        get() = live.gridY ?: entry.lastGridY
}
