package app.linkpoint.viewer.wear

import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceSnapshot
import com.google.android.gms.wearable.DataMap

/**
 * Pure serialization helpers converting between [SessionPresenceSnapshot],
 * [WearPresenceSnapshot], and Wearable Data Layer [DataMap] payloads.
 */
object SessionPresenceDataMapCodec {
    fun toWearSnapshot(
        snapshot: SessionPresenceSnapshot,
        updatedAtMs: Long = 0L,
        appLanguageTag: String = "",
    ): WearPresenceSnapshot {
        val norm = snapshot.normalized()
        return WearPresenceSnapshot(
            connected = norm.connected,
            regionName = norm.regionName,
            onlineFriendsCount = norm.onlineFriendsCount,
            unreadImCount = norm.unreadImCount,
            voiceActive = norm.voiceActive,
            voiceMuted = norm.voiceMuted,
            presenceStatus = norm.presenceStatus,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
            appLanguageTag = appLanguageTag.trim(),
        ).normalized()
    }

    fun toSessionSnapshot(snapshot: WearPresenceSnapshot): SessionPresenceSnapshot {
        val norm = snapshot.normalized()
        if (!norm.connected) return SessionPresenceSnapshot.OFFLINE
        return SessionPresenceSnapshot(
            connected = true,
            regionName = norm.regionName,
            onlineFriendsCount = norm.onlineFriendsCount,
            unreadImCount = norm.unreadImCount,
            voiceActive = norm.voiceActive,
            voiceMuted = norm.voiceMuted,
            presenceStatus = norm.presenceStatus,
        ).normalized()
    }

    fun writeToDataMap(
        snapshot: SessionPresenceSnapshot,
        target: DataMap,
        updatedAtMs: Long = 0L,
        appLanguageTag: String = "",
    ): DataMap {
        val wear = toWearSnapshot(snapshot, updatedAtMs, appLanguageTag)
        target.putBoolean(WearPresenceKeys.CONNECTED, wear.connected)
        val regionName = wear.regionName
        if (regionName != null) {
            target.putString(WearPresenceKeys.REGION_NAME, regionName)
        } else {
            val _ = target.remove(WearPresenceKeys.REGION_NAME)
        }
        target.putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, wear.onlineFriendsCount)
        target.putInt(WearPresenceKeys.UNREAD_IM_COUNT, wear.unreadImCount)
        target.putBoolean(WearPresenceKeys.VOICE_ACTIVE, wear.voiceActive)
        target.putBoolean(WearPresenceKeys.VOICE_MUTED, wear.voiceMuted)
        target.putString(WearPresenceKeys.PRESENCE_STATUS, wear.presenceStatus.name)
        target.putLong(WearPresenceKeys.UPDATED_AT_MS, wear.updatedAtMs)
        target.putString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG, wear.appLanguageTag)
        return target
    }

    fun toDataMap(
        snapshot: SessionPresenceSnapshot,
        updatedAtMs: Long = 0L,
        appLanguageTag: String = "",
    ): DataMap = writeToDataMap(snapshot, DataMap(), updatedAtMs, appLanguageTag)

    fun fromDataMap(dataMap: DataMap): SessionPresenceSnapshot {
        val connected = dataMap.getBoolean(WearPresenceKeys.CONNECTED, false)
        if (!connected) return SessionPresenceSnapshot.OFFLINE
        return SessionPresenceSnapshot(
            connected = true,
            regionName = dataMap.getString(WearPresenceKeys.REGION_NAME),
            onlineFriendsCount = dataMap.getInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 0),
            unreadImCount = dataMap.getInt(WearPresenceKeys.UNREAD_IM_COUNT, 0),
            voiceActive = dataMap.getBoolean(WearPresenceKeys.VOICE_ACTIVE, false),
            voiceMuted = dataMap.getBoolean(WearPresenceKeys.VOICE_MUTED, false),
            presenceStatus = PresenceStatus.fromKey(dataMap.getString(WearPresenceKeys.PRESENCE_STATUS)),
        ).normalized()
    }
}
