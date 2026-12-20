package app.linkpoint.core.wear

import app.linkpoint.core.tools.PresenceStatus

/**
 * Shared Wearable Data Layer paths used by both `:app` (phone) and `:wear` (watch).
 */
object WearDataLayerPaths {
    const val PRESENCE_DATA_PATH = "/linkpoint/presence/snapshot"
    const val COMMAND_PATH_PREFIX = "/linkpoint/command/"
    const val CMD_TOGGLE_VOICE_MUTE = "${COMMAND_PATH_PREFIX}toggle_voice_mute"
    const val CMD_TOGGLE_AWAY = "${COMMAND_PATH_PREFIX}toggle_away"
    const val CMD_SET_PRESENCE = "${COMMAND_PATH_PREFIX}set_presence"
    const val CMD_TELEPORT_HOME = "${COMMAND_PATH_PREFIX}teleport_home"
    const val CMD_REQUEST_SYNC = "${COMMAND_PATH_PREFIX}request_sync"
}

/**
 * Shared Wearable `DataMap` keys for [WearPresenceSnapshot].
 */
object WearPresenceKeys {
    const val CONNECTED = "connected"
    const val REGION_NAME = "region_name"
    const val ONLINE_FRIENDS_COUNT = "online_friends_count"
    const val UNREAD_IM_COUNT = "unread_im_count"
    const val VOICE_ACTIVE = "voice_active"
    const val VOICE_MUTED = "voice_muted"
    const val PRESENCE_STATUS = "presence_status"
    const val UPDATED_AT_MS = "updated_at_ms"
    const val KEY_APP_LANGUAGE_TAG = "app_language_tag"
}

/**
 * Lightweight, immutable presence model synchronized over the Wearable Data Layer between
 * `:app` and `:wear`.
 */
data class WearPresenceSnapshot(
    val connected: Boolean = false,
    val regionName: String? = null,
    val onlineFriendsCount: Int = 0,
    val unreadImCount: Int = 0,
    val voiceActive: Boolean = false,
    val voiceMuted: Boolean = false,
    val presenceStatus: PresenceStatus = PresenceStatus.ONLINE,
    val updatedAtMs: Long = 0L,
    val appLanguageTag: String = "",
) {
    val isAway: Boolean
        get() = connected && (presenceStatus == PresenceStatus.AWAY || presenceStatus == PresenceStatus.BUSY)

    fun normalized(): WearPresenceSnapshot {
        val normalizedLanguageTag = appLanguageTag.trim()
        if (!connected) {
            return OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = normalizedLanguageTag,
            )
        }
        return copy(
            regionName = regionName?.trim()?.takeIf { it.isNotEmpty() },
            onlineFriendsCount = onlineFriendsCount.coerceAtLeast(0),
            unreadImCount = unreadImCount.coerceAtLeast(0),
            voiceMuted = if (voiceActive) voiceMuted else false,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
            appLanguageTag = normalizedLanguageTag,
        )
    }

    fun toPayloadMap(): Map<String, Any> {
        val norm = normalized()
        val map = LinkedHashMap<String, Any>(9)
        map[WearPresenceKeys.CONNECTED] = norm.connected
        if (norm.regionName != null) {
            map[WearPresenceKeys.REGION_NAME] = norm.regionName
        }
        map[WearPresenceKeys.ONLINE_FRIENDS_COUNT] = norm.onlineFriendsCount
        map[WearPresenceKeys.UNREAD_IM_COUNT] = norm.unreadImCount
        map[WearPresenceKeys.VOICE_ACTIVE] = norm.voiceActive
        map[WearPresenceKeys.VOICE_MUTED] = norm.voiceMuted
        map[WearPresenceKeys.PRESENCE_STATUS] = norm.presenceStatus.name
        map[WearPresenceKeys.UPDATED_AT_MS] = norm.updatedAtMs
        map[WearPresenceKeys.KEY_APP_LANGUAGE_TAG] = norm.appLanguageTag
        return map
    }

    companion object {
        val OFFLINE = WearPresenceSnapshot(
            connected = false,
            regionName = null,
            onlineFriendsCount = 0,
            unreadImCount = 0,
            voiceActive = false,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
            updatedAtMs = 0L,
            appLanguageTag = "",
        )

        fun fromPayloadMap(map: Map<String, Any?>): WearPresenceSnapshot {
            val connected = map[WearPresenceKeys.CONNECTED] as? Boolean ?: false
            val updatedAtMs = (map[WearPresenceKeys.UPDATED_AT_MS] as? Number)?.toLong() ?: 0L
            val appLanguageTag = (map[WearPresenceKeys.KEY_APP_LANGUAGE_TAG] as? String).orEmpty().trim()
            if (!connected) {
                return OFFLINE.copy(
                    updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                    appLanguageTag = appLanguageTag,
                )
            }
            return WearPresenceSnapshot(
                connected = true,
                regionName = map[WearPresenceKeys.REGION_NAME] as? String,
                onlineFriendsCount = (map[WearPresenceKeys.ONLINE_FRIENDS_COUNT] as? Number)?.toInt() ?: 0,
                unreadImCount = (map[WearPresenceKeys.UNREAD_IM_COUNT] as? Number)?.toInt() ?: 0,
                voiceActive = map[WearPresenceKeys.VOICE_ACTIVE] as? Boolean ?: false,
                voiceMuted = map[WearPresenceKeys.VOICE_MUTED] as? Boolean ?: false,
                presenceStatus = PresenceStatus.fromKey(map[WearPresenceKeys.PRESENCE_STATUS] as? String),
                updatedAtMs = updatedAtMs,
                appLanguageTag = appLanguageTag,
            ).normalized()
        }
    }
}

/**
 * Commands sent from the Wear OS companion app or Tile to the phone's `ViewerService`
 * via the Wearable `MessageClient`.
 */
sealed class WearCommand {
    data object ToggleVoiceMute : WearCommand()

    data object ToggleAway : WearCommand()

    data class SetPresence(val status: PresenceStatus) : WearCommand()

    data object TeleportHome : WearCommand()

    data object RequestSync : WearCommand()

    fun toPathAndPayload(): Pair<String, ByteArray> = when (this) {
        ToggleVoiceMute -> WearDataLayerPaths.CMD_TOGGLE_VOICE_MUTE to ByteArray(0)
        ToggleAway -> WearDataLayerPaths.CMD_TOGGLE_AWAY to ByteArray(0)
        is SetPresence -> WearDataLayerPaths.CMD_SET_PRESENCE to status.name.toByteArray(Charsets.UTF_8)
        TeleportHome -> WearDataLayerPaths.CMD_TELEPORT_HOME to ByteArray(0)
        RequestSync -> WearDataLayerPaths.CMD_REQUEST_SYNC to ByteArray(0)
    }

    companion object {
        fun fromPathAndPayload(path: String, payload: ByteArray?): WearCommand? = when (path) {
            WearDataLayerPaths.CMD_TOGGLE_VOICE_MUTE -> ToggleVoiceMute

            WearDataLayerPaths.CMD_TOGGLE_AWAY -> ToggleAway

            WearDataLayerPaths.CMD_SET_PRESENCE -> {
                val raw = payload?.toString(Charsets.UTF_8)?.trim()
                if (raw.isNullOrEmpty()) null else SetPresence(PresenceStatus.fromKey(raw))
            }

            WearDataLayerPaths.CMD_TELEPORT_HOME -> TeleportHome

            WearDataLayerPaths.CMD_REQUEST_SYNC -> RequestSync

            else -> null
        }
    }
}
