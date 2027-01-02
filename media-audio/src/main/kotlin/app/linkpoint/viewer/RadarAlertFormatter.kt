package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import java.util.UUID
import kotlin.math.roundToInt

/** Dedicated state emitted when a watchlisted resident triggers a radar arrival alert. */
data class RadarWatchlistAlertState(
    val avatarId: UUID,
    val displayName: String,
    val tier: SafetyWatchlistTier,
    val zone: RadarPresenceZone,
    val distanceMeters: Int?,
    val message: String,
    val timestampMs: Long,
)

/**
 * Localized string templates for [RadarAlertFormatter] so pure JVM unit tests remain deterministic
 * while Android resolves all strings via [LocalizedContextProvider].
 */
data class RadarAlertStrings(
    val title: String = "Radar Presence",
    val watchlistTitle: String = "Safety Watchlist Alert",
    val anonymousResident: String = "Someone",
    val unknownResident: String = "A resident",
    val watchlistTierWatch: String = "Watch",
    val watchlistTierHostile: String = "Hostile",
    val watchlistTierBanOnSight: String = "Ban on Sight",
    val enteredChatRangeWithDistance: (name: String, meters: Int) -> String = { name, m -> "$name entered chat range (${m}m)" },
    val enteredChatRange: (name: String) -> String = { name -> "$name entered chat range" },
    val leftChatRangeWithDistance: (name: String, meters: Int) -> String = { name, m -> "$name left chat range (${m}m)" },
    val leftChatRange: (name: String) -> String = { name -> "$name left chat range" },
    val enteredDrawDistanceWithDistance: (name: String, meters: Int) -> String = { name, m -> "$name entered draw distance (${m}m)" },
    val enteredDrawDistance: (name: String) -> String = { name -> "$name entered draw distance" },
    val leftDrawDistanceWithDistance: (name: String, meters: Int) -> String = { name, m -> "$name left draw distance (${m}m)" },
    val leftDrawDistance: (name: String) -> String = { name -> "$name left draw distance" },
    val enteredRegion: (name: String) -> String = { name -> "$name entered the region" },
    val leftRegion: (name: String) -> String = { name -> "$name left the region" },
    val youngAvatar: (name: String, ageDays: Int) -> String = { name, days ->
        "$name entered the region (account age ${days}d)"
    },
    val watchlistEnteredRegion: (tierLabel: String, name: String) -> String = { tier, name ->
        "Watchlist alert ($tier): $name entered the region"
    },
    val watchlistEnteredChatRange: (tierLabel: String, name: String) -> String = { tier, name ->
        "Watchlist alert ($tier): $name entered chat range"
    },
    val watchlistEnteredChatRangeWithDistance: (tierLabel: String, name: String, meters: Int) -> String = { tier, name, m ->
        "Watchlist alert ($tier): $name entered chat range (${m}m)"
    },
) {
    fun tierLabel(tier: SafetyWatchlistTier): String = when (tier) {
        SafetyWatchlistTier.WATCH -> watchlistTierWatch
        SafetyWatchlistTier.HOSTILE -> watchlistTierHostile
        SafetyWatchlistTier.BAN_ON_SIGHT -> watchlistTierBanOnSight
    }

    companion object {
        fun fromContext(context: Context): RadarAlertStrings {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            return RadarAlertStrings(
                title = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_NOTICE_TITLE),
                watchlistTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TITLE),
                anonymousResident = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ANONYMOUS_RESIDENT),
                unknownResident = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_UNKNOWN_RESIDENT),
                watchlistTierWatch = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_WATCH),
                watchlistTierHostile = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_HOSTILE),
                watchlistTierBanOnSight = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_TIER_BAN_ON_SIGHT),
                enteredChatRangeWithDistance = { name, m ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ENTERED_CHAT_RANGE_DIST, name, m)
                },
                enteredChatRange = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ENTERED_CHAT_RANGE, name)
                },
                leftChatRangeWithDistance = { name, m ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_LEFT_CHAT_RANGE_DIST, name, m)
                },
                leftChatRange = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_LEFT_CHAT_RANGE, name)
                },
                enteredDrawDistanceWithDistance = { name, m ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ENTERED_DRAW_DISTANCE_DIST, name, m)
                },
                enteredDrawDistance = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ENTERED_DRAW_DISTANCE, name)
                },
                leftDrawDistanceWithDistance = { name, m ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_LEFT_DRAW_DISTANCE_DIST, name, m)
                },
                leftDrawDistance = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_LEFT_DRAW_DISTANCE, name)
                },
                enteredRegion = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ENTERED_REGION, name)
                },
                leftRegion = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_LEFT_REGION, name)
                },
                youngAvatar = { name, days ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_YOUNG_AVATAR, name, days)
                },
                watchlistEnteredRegion = { tier, name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_REGION, tier, name)
                },
                watchlistEnteredChatRange = { tier, name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE, tier, name)
                },
                watchlistEnteredChatRangeWithDistance = { tier, name, m ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_WATCHLIST_ENTERED_CHAT_RANGE_DIST, tier, name, m)
                },
            )
        }
    }
}

/**
 * Pure-Kotlin helper that filters and formats [RadarPresenceEvent] alerts while enforcing zone
 * toggles, mute lists, persistent safety watchlist matching, and RLVa
 * `canShowNearby()` / `canShowNames()` / `canShowLocation()` privacy restrictions.
 */
object RadarAlertFormatter {

    fun isZoneEnabled(
        zone: RadarPresenceZone,
        chatRangeEnabled: Boolean,
        drawDistanceEnabled: Boolean,
        regionEnabled: Boolean,
        youngAvatarEnabled: Boolean = false,
    ): Boolean = when (zone) {
        RadarPresenceZone.CHAT_RANGE -> chatRangeEnabled
        RadarPresenceZone.DRAW_DISTANCE -> drawDistanceEnabled
        RadarPresenceZone.REGION -> regionEnabled
        RadarPresenceZone.YOUNG_AVATAR -> youngAvatarEnabled
    }

    /**
     * Returns `true` when [event] represents a non-expired watchlisted resident entering the
     * region or chat range.
     */
    fun isWatchlistAlertTrigger(
        event: RadarPresenceEvent,
        watchlistEntry: SafetyWatchlistEntry?,
        nowMs: Long = event.timestampMs,
    ): Boolean {
        if (watchlistEntry == null || watchlistEntry.isExpired(nowMs)) return false
        if (watchlistEntry.avatarId != event.avatarId) return false
        if (event.transition != RadarPresenceTransition.ENTER) return false
        return event.zone == RadarPresenceZone.REGION || event.zone == RadarPresenceZone.CHAT_RANGE
    }

    fun shouldSuppress(
        event: RadarPresenceEvent,
        mutedIds: Set<UUID>,
        chatRangeEnabled: Boolean,
        drawDistanceEnabled: Boolean,
        regionEnabled: Boolean,
        youngAvatarEnabled: Boolean = false,
        canShowNames: Boolean = true,
        canShowNearby: Boolean = true,
        watchlistEntry: SafetyWatchlistEntry? = null,
        nowMs: Long = event.timestampMs,
    ): Boolean {
        if (!canShowNearby) return true
        if (canShowNames && isWatchlistAlertTrigger(event, watchlistEntry, nowMs)) {
            return false
        }
        if (event.avatarId in mutedIds) return true
        if (event.zone == RadarPresenceZone.YOUNG_AVATAR && !canShowNames) return true
        return !isZoneEnabled(
            zone = event.zone,
            chatRangeEnabled = chatRangeEnabled,
            drawDistanceEnabled = drawDistanceEnabled,
            regionEnabled = regionEnabled,
            youngAvatarEnabled = youngAvatarEnabled,
        )
    }

    fun formatWatchlistMessage(
        event: RadarPresenceEvent,
        tier: SafetyWatchlistTier,
        canShowNames: Boolean,
        canShowLocation: Boolean,
        strings: RadarAlertStrings = RadarAlertStrings(),
    ): String {
        val displayLabel = if (!canShowNames) {
            strings.anonymousResident
        } else {
            event.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: strings.unknownResident
        }
        val roundedMeters = if (canShowLocation) {
            event.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }?.roundToInt()
        } else {
            null
        }
        val tierLabel = strings.tierLabel(tier)
        return when (event.zone) {
            RadarPresenceZone.CHAT_RANGE -> if (roundedMeters != null) {
                strings.watchlistEnteredChatRangeWithDistance(tierLabel, displayLabel, roundedMeters)
            } else {
                strings.watchlistEnteredChatRange(tierLabel, displayLabel)
            }

            RadarPresenceZone.REGION,
            RadarPresenceZone.DRAW_DISTANCE,
            RadarPresenceZone.YOUNG_AVATAR,
            -> strings.watchlistEnteredRegion(tierLabel, displayLabel)
        }
    }

    fun formatMessage(
        event: RadarPresenceEvent,
        canShowNames: Boolean,
        canShowLocation: Boolean,
        strings: RadarAlertStrings = RadarAlertStrings(),
        watchlistTier: SafetyWatchlistTier? = null,
    ): String {
        if (watchlistTier != null && event.transition == RadarPresenceTransition.ENTER) {
            return formatWatchlistMessage(
                event = event,
                tier = watchlistTier,
                canShowNames = canShowNames,
                canShowLocation = canShowLocation,
                strings = strings,
            )
        }
        val displayLabel = if (!canShowNames) {
            strings.anonymousResident
        } else {
            event.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: strings.unknownResident
        }
        val roundedMeters = if (canShowLocation) {
            event.distanceMeters?.takeIf { it.isFinite() && it >= 0.0 }?.roundToInt()
        } else {
            null
        }
        return when (event.zone) {
            RadarPresenceZone.CHAT_RANGE -> when (event.transition) {
                RadarPresenceTransition.ENTER -> if (roundedMeters != null) {
                    strings.enteredChatRangeWithDistance(displayLabel, roundedMeters)
                } else {
                    strings.enteredChatRange(displayLabel)
                }

                RadarPresenceTransition.LEAVE -> if (roundedMeters != null) {
                    strings.leftChatRangeWithDistance(displayLabel, roundedMeters)
                } else {
                    strings.leftChatRange(displayLabel)
                }
            }

            RadarPresenceZone.DRAW_DISTANCE -> when (event.transition) {
                RadarPresenceTransition.ENTER -> if (roundedMeters != null) {
                    strings.enteredDrawDistanceWithDistance(displayLabel, roundedMeters)
                } else {
                    strings.enteredDrawDistance(displayLabel)
                }

                RadarPresenceTransition.LEAVE -> if (roundedMeters != null) {
                    strings.leftDrawDistanceWithDistance(displayLabel, roundedMeters)
                } else {
                    strings.leftDrawDistance(displayLabel)
                }
            }

            RadarPresenceZone.REGION -> when (event.transition) {
                RadarPresenceTransition.ENTER -> strings.enteredRegion(displayLabel)
                RadarPresenceTransition.LEAVE -> strings.leftRegion(displayLabel)
            }

            RadarPresenceZone.YOUNG_AVATAR -> strings.youngAvatar(
                displayLabel,
                (event.ageDays ?: 0).coerceAtLeast(0),
            )
        }
    }
}
