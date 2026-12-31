package app.linkpoint.core.model

import java.util.UUID

/** Spatial zone monitored by [app.linkpoint.core.RadarPresenceTracker]. */
enum class RadarPresenceZone {
    /** Local Say chat range (20m). */
    CHAT_RANGE,

    /** Active configured draw distance. */
    DRAW_DISTANCE,

    /** Simulator region presence. */
    REGION,
}

/** Direction of a radar presence zone transition. */
enum class RadarPresenceTransition {
    ENTER,
    LEAVE,
}

/**
 * Pure-Kotlin transition event emitted when another avatar enters or leaves a monitored radar zone.
 */
data class RadarPresenceEvent(
    val avatarId: UUID,
    val displayName: String?,
    val zone: RadarPresenceZone,
    val transition: RadarPresenceTransition,
    val distanceMeters: Double?,
    val timestampMs: Long,
)

/** Alert emitted when a nearby avatar's account age is strictly below the configured threshold. */
data class RadarYoungAvatarAlert(
    val avatarId: UUID,
    val displayName: String?,
    val ageDays: Int,
    val thresholdDays: Int,
    val timestampMs: Long,
)
