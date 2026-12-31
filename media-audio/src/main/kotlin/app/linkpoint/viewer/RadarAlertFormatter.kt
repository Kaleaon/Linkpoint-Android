package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Localized string templates for [RadarAlertFormatter] so pure JVM unit tests remain deterministic
 * while Android resolves all strings via [LocalizedContextProvider].
 */
data class RadarAlertStrings(
    val title: String = "Radar Presence",
    val anonymousResident: String = "Someone",
    val unknownResident: String = "A resident",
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
    val youngAvatar: (name: String, days: Int) -> String = { name, d -> "$name is $d days old" },
    val youngAvatarSingular: (name: String) -> String = { name -> "$name is 1 day old" },
) {
    companion object {
        fun fromContext(context: Context): RadarAlertStrings {
            val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
            return RadarAlertStrings(
                title = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_NOTICE_TITLE),
                anonymousResident = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_ANONYMOUS_RESIDENT),
                unknownResident = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_UNKNOWN_RESIDENT),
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
                youngAvatarSingular = { name ->
                    MediaAudioHostBridge.getString(localized, MediaAudioStringKey.RADAR_ALERT_YOUNG_AVATAR_SINGULAR, name)
                },
            )
        }
    }
}

/**
 * Pure-Kotlin helper that filters and formats [RadarPresenceEvent] alerts while enforcing zone
 * toggles, mute lists, and RLVa `canShowNames()` / `canShowLocation()` privacy restrictions.
 */
object RadarAlertFormatter {

    const val DEFAULT_AGE_ALERT_THRESHOLD_DAYS = 7

    fun isZoneEnabled(
        zone: RadarPresenceZone,
        chatRangeEnabled: Boolean,
        drawDistanceEnabled: Boolean,
        regionEnabled: Boolean,
        ageAlertEnabled: Boolean = false,
    ): Boolean = when (zone) {
        RadarPresenceZone.CHAT_RANGE -> chatRangeEnabled
        RadarPresenceZone.DRAW_DISTANCE -> drawDistanceEnabled
        RadarPresenceZone.REGION -> regionEnabled
        RadarPresenceZone.YOUNG_AVATAR -> ageAlertEnabled
    }

    fun shouldSuppress(
        event: RadarPresenceEvent,
        mutedIds: Set<UUID>,
        chatRangeEnabled: Boolean,
        drawDistanceEnabled: Boolean,
        regionEnabled: Boolean,
        ageAlertEnabled: Boolean = false,
        ageAlertThresholdDays: Int = DEFAULT_AGE_ALERT_THRESHOLD_DAYS,
    ): Boolean {
        if (event.avatarId in mutedIds) return true
        if (!isZoneEnabled(
                zone = event.zone,
                chatRangeEnabled = chatRangeEnabled,
                drawDistanceEnabled = drawDistanceEnabled,
                regionEnabled = regionEnabled,
                ageAlertEnabled = ageAlertEnabled,
            )
        ) {
            return true
        }
        if (event.zone == RadarPresenceZone.YOUNG_AVATAR) {
            val ageDays = event.accountAgeDays ?: return true
            if (ageDays < 0 || ageAlertThresholdDays <= 0 || ageDays > ageAlertThresholdDays) {
                return true
            }
        }
        return false
    }

    fun formatMessage(
        event: RadarPresenceEvent,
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

            RadarPresenceZone.YOUNG_AVATAR -> {
                val days = (event.accountAgeDays ?: 0).coerceAtLeast(0)
                if (days == 1) {
                    strings.youngAvatarSingular(displayLabel)
                } else {
                    strings.youngAvatar(displayLabel, days)
                }
            }
        }
    }
}
