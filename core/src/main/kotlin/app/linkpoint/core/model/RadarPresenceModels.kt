package app.linkpoint.core.model

import java.util.UUID

/** Spatial zone or resident alert condition monitored by [app.linkpoint.core.RadarPresenceTracker]. */
enum class RadarPresenceZone {
    /** Local Say chat range (20m). */
    CHAT_RANGE,

    /** Active configured draw distance. */
    DRAW_DISTANCE,

    /** Simulator region presence. */
    REGION,

    /** Newly detected resident whose account age is at or below the configured young-avatar threshold. */
    YOUNG_AVATAR,
}

/** Direction of a radar presence zone transition. */
enum class RadarPresenceTransition {
    ENTER,
    LEAVE,
}

/**
 * Pure-Kotlin transition event emitted when another avatar enters or leaves a monitored radar zone
 * or triggers a young-avatar age alert.
 */
data class RadarPresenceEvent(
    val avatarId: UUID,
    val displayName: String?,
    val zone: RadarPresenceZone,
    val transition: RadarPresenceTransition,
    val distanceMeters: Double?,
    val timestampMs: Long,
    val ageDays: Int? = null,
)
