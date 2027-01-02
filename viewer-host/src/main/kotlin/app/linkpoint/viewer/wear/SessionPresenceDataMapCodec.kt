package app.linkpoint.viewer.wear

import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearCompanionKeys
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutinesSnapshot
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
        uiSoundsEnabled: Boolean = true,
        hapticFeedbackEnabled: Boolean = true,
        paletteKey: String = "",
        layoutPackKey: String = "",
        highContrast: Boolean = false,
        colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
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
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = paletteKey.trim(),
            layoutPackKey = layoutPackKey.trim(),
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        ).normalized()
    }

    fun writeToDataMap(
        snapshot: SessionPresenceSnapshot,
        target: DataMap,
        updatedAtMs: Long = 0L,
        appLanguageTag: String = "",
        uiSoundsEnabled: Boolean = true,
        hapticFeedbackEnabled: Boolean = true,
        paletteKey: String = "",
        layoutPackKey: String = "",
        highContrast: Boolean = false,
        colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    ): DataMap {
        val wear = toWearSnapshot(
            snapshot = snapshot,
            updatedAtMs = updatedAtMs,
            appLanguageTag = appLanguageTag,
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = paletteKey,
            layoutPackKey = layoutPackKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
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
        target.putBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, wear.uiSoundsEnabled)
        target.putBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, wear.hapticFeedbackEnabled)
        target.putString(WearPresenceKeys.KEY_PALETTE_KEY, wear.paletteKey)
        target.putString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY, wear.layoutPackKey)
        target.putBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST, wear.highContrast)
        target.putString(WearPresenceKeys.KEY_COLOR_VISION_MODE, wear.colorVisionMode.storageKey)
        return target
    }

    fun toDataMap(
        snapshot: SessionPresenceSnapshot,
        updatedAtMs: Long = 0L,
        appLanguageTag: String = "",
        uiSoundsEnabled: Boolean = true,
        hapticFeedbackEnabled: Boolean = true,
        paletteKey: String = "",
        layoutPackKey: String = "",
        highContrast: Boolean = false,
        colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    ): DataMap = writeToDataMap(
        snapshot = snapshot,
        target = DataMap(),
        updatedAtMs = updatedAtMs,
        appLanguageTag = appLanguageTag,
        uiSoundsEnabled = uiSoundsEnabled,
        hapticFeedbackEnabled = hapticFeedbackEnabled,
        paletteKey = paletteKey,
        layoutPackKey = layoutPackKey,
        highContrast = highContrast,
        colorVisionMode = colorVisionMode,
    )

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

/**
 * Pure DataMap codecs for multi-path Wear OS companion snapshots (unread IMs, nearby radar,
 * Quick Routines, and remote camera shutter feedback).
 */
object WearCompanionDataMapCodec {
    fun toDataMap(snapshot: WearImUnreadSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun unreadImsFromDataMap(dataMap: DataMap): WearImUnreadSnapshot = WearImUnreadSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearRadarSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun radarFromDataMap(dataMap: DataMap): WearRadarSnapshot = WearRadarSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearRoutinesSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun routinesFromDataMap(dataMap: DataMap): WearRoutinesSnapshot = WearRoutinesSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearCameraStatusSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun cameraStatusFromDataMap(dataMap: DataMap): WearCameraStatusSnapshot = WearCameraStatusSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearOffersSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun offersFromDataMap(dataMap: DataMap): WearOffersSnapshot = WearOffersSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearOutfitsSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun outfitsFromDataMap(dataMap: DataMap): WearOutfitsSnapshot = WearOutfitsSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearLocalChatSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun localChatFromDataMap(dataMap: DataMap): WearLocalChatSnapshot = WearLocalChatSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))

    fun toDataMap(snapshot: WearGesturesSnapshot, updatedAtMs: Long = snapshot.updatedAtMs): DataMap {
        val norm = snapshot.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L)).normalized()
        return DataMap().apply {
            putString(WearCompanionKeys.PAYLOAD_JSON, norm.toJsonString())
            putLong(WearCompanionKeys.UPDATED_AT_MS, norm.updatedAtMs)
        }
    }

    fun gesturesFromDataMap(dataMap: DataMap): WearGesturesSnapshot = WearGesturesSnapshot.fromJsonString(dataMap.getString(WearCompanionKeys.PAYLOAD_JSON))
}
