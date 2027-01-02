package app.linkpoint.core.wear

import app.linkpoint.core.tools.PresenceStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Shared Wearable Data Layer paths used by both `:app` (phone) and `:wear` (watch).
 */
object WearDataLayerPaths {
    const val PRESENCE_DATA_PATH = "/linkpoint/presence/snapshot"
    const val IM_UNREAD_DATA_PATH = "/linkpoint/im/unread"
    const val RADAR_NEARBY_DATA_PATH = "/linkpoint/radar/nearby"
    const val ROUTINES_STATE_DATA_PATH = "/linkpoint/routines/state"
    const val CAMERA_STATUS_DATA_PATH = "/linkpoint/camera/status"
    const val OFFERS_PENDING_DATA_PATH = "/linkpoint/offers/pending"
    const val OUTFITS_SAVED_DATA_PATH = "/linkpoint/outfits/saved"
    const val LOCAL_CHAT_DATA_PATH = "/linkpoint/chat/local"
    const val GESTURES_ACTIVE_DATA_PATH = "/linkpoint/gestures/active"

    const val COMMAND_PATH_PREFIX = "/linkpoint/command/"
    const val CMD_TOGGLE_VOICE_MUTE = "${COMMAND_PATH_PREFIX}toggle_voice_mute"
    const val CMD_TOGGLE_AWAY = "${COMMAND_PATH_PREFIX}toggle_away"
    const val CMD_SET_PRESENCE = "${COMMAND_PATH_PREFIX}set_presence"
    const val CMD_TELEPORT_HOME = "${COMMAND_PATH_PREFIX}teleport_home"
    const val CMD_REQUEST_SYNC = "${COMMAND_PATH_PREFIX}request_sync"
    const val CMD_SEND_IM_REPLY = "${COMMAND_PATH_PREFIX}send_im_reply"
    const val CMD_RUN_QUICK_ROUTINE = "${COMMAND_PATH_PREFIX}run_quick_routine"
    const val CMD_STOP_QUICK_ROUTINE = "${COMMAND_PATH_PREFIX}stop_quick_routine"
    const val CMD_CAPTURE_SNAPSHOT = "${COMMAND_PATH_PREFIX}capture_snapshot"
    const val CMD_TRIGGER_HUD_MACRO = "${COMMAND_PATH_PREFIX}trigger_hud_macro"
    const val CMD_RESPOND_TO_OFFER = "${COMMAND_PATH_PREFIX}respond_to_offer"
    const val CMD_WEAR_SAVED_OUTFIT = "${COMMAND_PATH_PREFIX}wear_saved_outfit"
    const val CMD_SEND_LOCAL_CHAT = "${COMMAND_PATH_PREFIX}send_local_chat"
    const val CMD_TRIGGER_GESTURE = "${COMMAND_PATH_PREFIX}trigger_gesture"
    const val CMD_OFFER_TELEPORT = "${COMMAND_PATH_PREFIX}offer_teleport"
    const val CMD_CYCLE_CAMERA_PRESET = "${COMMAND_PATH_PREFIX}cycle_camera_preset"
    const val CMD_MARK_THREAD_READ = "${COMMAND_PATH_PREFIX}mark_thread_read"
}

/**
 * Shared Wearable `DataMap` keys for interactive companion snapshots.
 */
object WearCompanionKeys {
    const val PAYLOAD_JSON = "payload_json"
    const val UPDATED_AT_MS = "updated_at_ms"
}

/**
 * Strict bounds for synced Wear OS collections so DataItems stay small and battery-friendly.
 */
object WearSyncBounds {
    const val MAX_UNREAD_IM_THREADS = 5
    const val MAX_IM_PREVIEW_CHARS = 120
    const val MAX_IM_REPLY_CHARS = 512
    const val MAX_RADAR_AVATARS = 12
    const val MAX_QUICK_ROUTINES = 8
    const val MAX_ROUTINE_SUMMARY_CHARS = 120
    const val MAX_CAMERA_COUNTDOWN_SECONDS = 10
    const val MAX_STATUS_MESSAGE_CHARS = 160
    const val MAX_PENDING_OFFERS = 8
    const val MAX_OFFER_MESSAGE_CHARS = 120
    const val MAX_SAVED_OUTFITS = 12
    const val MAX_OUTFIT_NAME_CHARS = 64
    const val MAX_LOCAL_CHAT_MESSAGES = 12
    const val MAX_LOCAL_CHAT_MESSAGE_CHARS = 140
    const val MAX_LOCAL_CHAT_SEND_CHARS = 512
    const val MAX_ACTIVE_GESTURES = 10
    const val MAX_GESTURE_NAME_CHARS = 64
    const val MAX_CAMERA_PRESET_CHARS = 32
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
    const val KEY_UI_SOUNDS_ENABLED = "ui_sounds_enabled"
    const val KEY_HAPTIC_FEEDBACK_ENABLED = "haptic_feedback_enabled"
    const val KEY_PALETTE_KEY = "palette_key"
    const val KEY_LAYOUT_PACK_KEY = "layout_pack_key"
    const val KEY_HIGH_CONTRAST = "high_contrast"
    const val KEY_COLOR_VISION_MODE = "color_vision_mode"
}

/**
 * Color-vision deficiency (CVD) palette remapping mode synchronized over the Wearable Data Layer.
 *
 * Matches `app.linkpoint.viewer.theme.ColorVisionMode` storage keys so `:wear-contract` and `:wear`
 * remain decoupled from `:viewer-theme`.
 */
enum class WearColorVisionMode(val storageKey: String) {
    OFF("off"),
    PROTANOPIA("protanopia"),
    DEUTERANOPIA("deuteranopia"),
    TRITANOPIA("tritanopia"),
    ;

    val isActive: Boolean
        get() = this != OFF

    companion object {
        fun fromKey(raw: String?): WearColorVisionMode {
            val trimmed = raw?.trim() ?: return OFF
            return entries.firstOrNull {
                it.storageKey.equals(trimmed, ignoreCase = true) ||
                    it.name.equals(trimmed, ignoreCase = true)
            } ?: OFF
        }
    }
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
    val uiSoundsEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val paletteKey: String = "",
    val layoutPackKey: String = "",
    val highContrast: Boolean = false,
    val colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
) {
    val isAway: Boolean
        get() = connected && (presenceStatus == PresenceStatus.AWAY || presenceStatus == PresenceStatus.BUSY)

    fun normalized(): WearPresenceSnapshot {
        val normalizedLanguageTag = appLanguageTag.trim()
        val normalizedPaletteKey = paletteKey.trim()
        val normalizedLayoutPackKey = layoutPackKey.trim()
        if (!connected) {
            return OFFLINE.copy(
                updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                appLanguageTag = normalizedLanguageTag,
                uiSoundsEnabled = uiSoundsEnabled,
                hapticFeedbackEnabled = hapticFeedbackEnabled,
                paletteKey = normalizedPaletteKey,
                layoutPackKey = normalizedLayoutPackKey,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
            )
        }
        return copy(
            regionName = regionName?.trim()?.takeIf { it.isNotEmpty() },
            onlineFriendsCount = onlineFriendsCount.coerceAtLeast(0),
            unreadImCount = unreadImCount.coerceAtLeast(0),
            voiceMuted = if (voiceActive) voiceMuted else false,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
            appLanguageTag = normalizedLanguageTag,
            uiSoundsEnabled = uiSoundsEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
            paletteKey = normalizedPaletteKey,
            layoutPackKey = normalizedLayoutPackKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
    }

    fun toPayloadMap(): Map<String, Any> {
        val norm = normalized()
        val map = LinkedHashMap<String, Any>(15)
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
        map[WearPresenceKeys.KEY_UI_SOUNDS_ENABLED] = norm.uiSoundsEnabled
        map[WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED] = norm.hapticFeedbackEnabled
        map[WearPresenceKeys.KEY_PALETTE_KEY] = norm.paletteKey
        map[WearPresenceKeys.KEY_LAYOUT_PACK_KEY] = norm.layoutPackKey
        map[WearPresenceKeys.KEY_HIGH_CONTRAST] = norm.highContrast
        map[WearPresenceKeys.KEY_COLOR_VISION_MODE] = norm.colorVisionMode.storageKey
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
            uiSoundsEnabled = true,
            hapticFeedbackEnabled = true,
            paletteKey = "",
            layoutPackKey = "",
            highContrast = false,
            colorVisionMode = WearColorVisionMode.OFF,
        )

        fun fromPayloadMap(map: Map<String, Any?>): WearPresenceSnapshot {
            val connected = map[WearPresenceKeys.CONNECTED] as? Boolean ?: false
            val updatedAtMs = (map[WearPresenceKeys.UPDATED_AT_MS] as? Number)?.toLong() ?: 0L
            val appLanguageTag = (map[WearPresenceKeys.KEY_APP_LANGUAGE_TAG] as? String).orEmpty().trim()
            val uiSoundsEnabled = map[WearPresenceKeys.KEY_UI_SOUNDS_ENABLED] as? Boolean ?: true
            val hapticFeedbackEnabled = map[WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED] as? Boolean ?: true
            val paletteKey = (map[WearPresenceKeys.KEY_PALETTE_KEY] as? String).orEmpty().trim()
            val layoutPackKey = (map[WearPresenceKeys.KEY_LAYOUT_PACK_KEY] as? String).orEmpty().trim()
            val highContrast = map[WearPresenceKeys.KEY_HIGH_CONTRAST] as? Boolean ?: false
            val colorVisionMode = WearColorVisionMode.fromKey(map[WearPresenceKeys.KEY_COLOR_VISION_MODE] as? String)
            if (!connected) {
                return OFFLINE.copy(
                    updatedAtMs = updatedAtMs.coerceAtLeast(0L),
                    appLanguageTag = appLanguageTag,
                    uiSoundsEnabled = uiSoundsEnabled,
                    hapticFeedbackEnabled = hapticFeedbackEnabled,
                    paletteKey = paletteKey,
                    layoutPackKey = layoutPackKey,
                    highContrast = highContrast,
                    colorVisionMode = colorVisionMode,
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
                uiSoundsEnabled = uiSoundsEnabled,
                hapticFeedbackEnabled = hapticFeedbackEnabled,
                paletteKey = paletteKey,
                layoutPackKey = layoutPackKey,
                highContrast = highContrast,
                colorVisionMode = colorVisionMode,
            ).normalized()
        }
    }
}

/**
 * Compact unread IM thread preview synced over `/linkpoint/im/unread`.
 */
data class WearImPreview(
    val peerId: String,
    val peerName: String,
    val lastMessagePreview: String,
    val unreadCount: Int = 1,
    val timestampMs: Long = 0L,
) {
    fun normalized(): WearImPreview = copy(
        peerId = peerId.trim(),
        peerName = peerName.trim().take(64),
        lastMessagePreview = lastMessagePreview.trim().take(WearSyncBounds.MAX_IM_PREVIEW_CHARS),
        unreadCount = unreadCount.coerceAtLeast(1),
        timestampMs = timestampMs.coerceAtLeast(0L),
    )
}

/**
 * Bounded list of unread IM thread previews synced from phone to watch.
 */
data class WearImUnreadSnapshot(
    val connected: Boolean = false,
    val threads: List<WearImPreview> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearImUnreadSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanThreads = threads.asSequence()
            .map { it.normalized() }
            .filter { it.peerId.isNotEmpty() && it.peerName.isNotEmpty() }
            .distinctBy { it.peerId }
            .sortedByDescending { it.timestampMs }
            .take(WearSyncBounds.MAX_UNREAD_IM_THREADS)
            .toList()
        return copy(
            connected = true,
            threads = cleanThreads,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearImUnreadSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected && a.threads == b.threads
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "threads",
                buildJsonArray {
                    for (thread in norm.threads) {
                        val _ = add(
                            buildJsonObject {
                                put("peerId", thread.peerId)
                                put("peerName", thread.peerName)
                                put("preview", thread.lastMessagePreview)
                                put("unreadCount", thread.unreadCount)
                                put("timestampMs", thread.timestampMs)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearImUnreadSnapshot(connected = false, threads = emptyList(), updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearImUnreadSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("threads") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val peerId = item.stringField("peerId")?.trim().orEmpty()
                val peerName = item.stringField("peerName")?.trim().orEmpty()
                if (peerId.isEmpty() || peerName.isEmpty()) return@mapNotNull null
                WearImPreview(
                    peerId = peerId,
                    peerName = peerName,
                    lastMessagePreview = item.stringField("preview").orEmpty(),
                    unreadCount = item.intField("unreadCount") ?: 1,
                    timestampMs = item.longField("timestampMs") ?: 0L,
                )
            }
            return WearImUnreadSnapshot(
                connected = true,
                threads = parsed,
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearImUnreadSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Compact nearby avatar entry synced over `/linkpoint/radar/nearby`.
 */
data class WearNearbyAvatar(
    val id: String,
    val displayName: String,
    val distanceMeters: Double? = null,
) {
    fun normalized(): WearNearbyAvatar = copy(
        id = id.trim(),
        displayName = displayName.trim().take(64),
        distanceMeters = distanceMeters?.takeIf { it.isFinite() && it >= 0.0 },
    )
}

/**
 * Bounded list of closest nearby avatars synced from phone to watch.
 */
data class WearRadarSnapshot(
    val connected: Boolean = false,
    val avatars: List<WearNearbyAvatar> = emptyList(),
    val totalCount: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearRadarSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanAvatars = avatars.asSequence()
            .map { it.normalized() }
            .filter { it.id.isNotEmpty() && it.displayName.isNotEmpty() }
            .distinctBy { it.id }
            .sortedWith(
                compareBy<WearNearbyAvatar>(
                    { it.distanceMeters ?: Double.POSITIVE_INFINITY },
                    { it.displayName.lowercase() },
                ),
            )
            .take(WearSyncBounds.MAX_RADAR_AVATARS)
            .toList()
        return copy(
            connected = true,
            avatars = cleanAvatars,
            totalCount = totalCount.coerceAtLeast(cleanAvatars.size),
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearRadarSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected && a.totalCount == b.totalCount && a.avatars == b.avatars
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("totalCount", norm.totalCount)
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "avatars",
                buildJsonArray {
                    for (avatar in norm.avatars) {
                        val _ = add(
                            buildJsonObject {
                                put("id", avatar.id)
                                put("displayName", avatar.displayName)
                                avatar.distanceMeters?.let { put("distanceMeters", it) }
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearRadarSnapshot(connected = false, avatars = emptyList(), totalCount = 0, updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearRadarSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("avatars") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val id = item.stringField("id")?.trim().orEmpty()
                val displayName = item.stringField("displayName")?.trim().orEmpty()
                if (id.isEmpty() || displayName.isEmpty()) return@mapNotNull null
                WearNearbyAvatar(
                    id = id,
                    displayName = displayName,
                    distanceMeters = item.doubleField("distanceMeters"),
                )
            }
            val totalCount = obj.intField("totalCount") ?: parsed.size
            return WearRadarSnapshot(
                connected = true,
                avatars = parsed,
                totalCount = totalCount,
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearRadarSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Compact Quick Routine catalog entry synced over `/linkpoint/routines/state`.
 */
data class WearQuickRoutineItem(
    val id: String,
    val name: String,
    val summary: String = "",
    val iconKey: String = "",
    val stepCount: Int = 0,
    val isBuiltIn: Boolean = true,
) {
    fun normalized(): WearQuickRoutineItem = copy(
        id = id.trim(),
        name = name.trim().take(64),
        summary = summary.trim().take(WearSyncBounds.MAX_ROUTINE_SUMMARY_CHARS),
        iconKey = iconKey.trim().take(32),
        stepCount = stepCount.coerceAtLeast(0),
    )
}

/**
 * Execution lifecycle state mirrored from `QuickRoutineRunner.status` to Wear OS.
 */
enum class WearRoutineRunState {
    IDLE,
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
    ;

    companion object {
        fun fromKey(raw: String?): WearRoutineRunState = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
    }
}

/**
 * Bounded Quick Routine catalog and active runner status synced from phone to watch.
 */
data class WearRoutinesSnapshot(
    val connected: Boolean = false,
    val routines: List<WearQuickRoutineItem> = emptyList(),
    val runState: WearRoutineRunState = WearRoutineRunState.IDLE,
    val activeRoutineId: String? = null,
    val activeRoutineName: String? = null,
    val stepIndex: Int = 0,
    val totalSteps: Int = 0,
    val statusMessage: String? = null,
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearRoutinesSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanRoutines = routines.asSequence()
            .map { it.normalized() }
            .filter { it.id.isNotEmpty() && it.name.isNotEmpty() }
            .distinctBy { it.id }
            .take(WearSyncBounds.MAX_QUICK_ROUTINES)
            .toList()
        return copy(
            connected = true,
            routines = cleanRoutines,
            activeRoutineId = activeRoutineId?.trim()?.takeIf { it.isNotEmpty() },
            activeRoutineName = activeRoutineName?.trim()?.takeIf { it.isNotEmpty() }?.take(64),
            stepIndex = stepIndex.coerceAtLeast(0),
            totalSteps = totalSteps.coerceAtLeast(0),
            statusMessage = statusMessage?.trim()?.takeIf { it.isNotEmpty() }?.take(WearSyncBounds.MAX_STATUS_MESSAGE_CHARS),
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearRoutinesSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected &&
            a.routines == b.routines &&
            a.runState == b.runState &&
            a.activeRoutineId == b.activeRoutineId &&
            a.activeRoutineName == b.activeRoutineName &&
            a.stepIndex == b.stepIndex &&
            a.totalSteps == b.totalSteps &&
            a.statusMessage == b.statusMessage
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("runState", norm.runState.name)
            norm.activeRoutineId?.let { put("activeRoutineId", it) }
            norm.activeRoutineName?.let { put("activeRoutineName", it) }
            put("stepIndex", norm.stepIndex)
            put("totalSteps", norm.totalSteps)
            norm.statusMessage?.let { put("statusMessage", it) }
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "routines",
                buildJsonArray {
                    for (routine in norm.routines) {
                        val _ = add(
                            buildJsonObject {
                                put("id", routine.id)
                                put("name", routine.name)
                                put("summary", routine.summary)
                                put("iconKey", routine.iconKey)
                                put("stepCount", routine.stepCount)
                                put("isBuiltIn", routine.isBuiltIn)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearRoutinesSnapshot(connected = false, routines = emptyList(), updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearRoutinesSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("routines") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val id = item.stringField("id")?.trim().orEmpty()
                val name = item.stringField("name")?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                WearQuickRoutineItem(
                    id = id,
                    name = name,
                    summary = item.stringField("summary").orEmpty(),
                    iconKey = item.stringField("iconKey").orEmpty(),
                    stepCount = item.intField("stepCount") ?: 0,
                    isBuiltIn = item.booleanField("isBuiltIn") ?: true,
                )
            }
            return WearRoutinesSnapshot(
                connected = true,
                routines = parsed,
                runState = WearRoutineRunState.fromKey(obj.stringField("runState")),
                activeRoutineId = obj.stringField("activeRoutineId"),
                activeRoutineName = obj.stringField("activeRoutineName"),
                stepIndex = obj.intField("stepIndex") ?: 0,
                totalSteps = obj.intField("totalSteps") ?: 0,
                statusMessage = obj.stringField("statusMessage"),
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearRoutinesSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Remote camera shutter feedback state synced over `/linkpoint/camera/status`.
 */
enum class WearCameraCaptureState {
    IDLE,
    CAPTURING,
    SAVED,
    ERROR,
    ;

    companion object {
        fun fromKey(raw: String?): WearCameraCaptureState = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
    }
}

/**
 * Remote viewport snapshot status synced from phone to watch.
 */
data class WearCameraStatusSnapshot(
    val state: WearCameraCaptureState = WearCameraCaptureState.IDLE,
    val fileName: String? = null,
    val errorMessage: String? = null,
    val updatedAtMs: Long = 0L,
    val activePreset: String? = null,
) {
    fun normalized(): WearCameraStatusSnapshot = copy(
        fileName = fileName?.trim()?.takeIf { it.isNotEmpty() }?.take(120),
        errorMessage = errorMessage?.trim()?.takeIf { it.isNotEmpty() }?.take(WearSyncBounds.MAX_STATUS_MESSAGE_CHARS),
        updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        activePreset = activePreset?.trim()?.takeIf { it.isNotEmpty() }?.take(WearSyncBounds.MAX_CAMERA_PRESET_CHARS),
    )

    fun contentEquals(other: WearCameraStatusSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.state == b.state &&
            a.fileName == b.fileName &&
            a.errorMessage == b.errorMessage &&
            a.activePreset == b.activePreset
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("state", norm.state.name)
            norm.fileName?.let { put("fileName", it) }
            norm.errorMessage?.let { put("errorMessage", it) }
            norm.activePreset?.let { put("activePreset", it) }
            put("updatedAtMs", norm.updatedAtMs)
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val IDLE = WearCameraStatusSnapshot(state = WearCameraCaptureState.IDLE, updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearCameraStatusSnapshot {
            if (raw.isNullOrBlank()) return IDLE
            val obj = parseJsonObjectOrNull(raw) ?: return IDLE
            return WearCameraStatusSnapshot(
                state = WearCameraCaptureState.fromKey(obj.stringField("state")),
                fileName = obj.stringField("fileName"),
                errorMessage = obj.stringField("errorMessage"),
                updatedAtMs = obj.longField("updatedAtMs") ?: 0L,
                activePreset = obj.stringField("activePreset"),
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearCameraStatusSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Kind of pending Second Life offer synced over `/linkpoint/offers/pending`.
 */
enum class WearOfferKind {
    LURE,
    FRIEND,
    INVENTORY,
    GROUP_INVITE,
    TELEPORT_REQUEST,
    CONFERENCE_INVITE,
    ;

    companion object {
        fun fromKey(raw: String?): WearOfferKind? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * Compact pending offer card entry synced from phone to watch.
 */
data class WearPendingOfferItem(
    val id: String,
    val kind: WearOfferKind,
    val fromName: String,
    val messagePreview: String = "",
    val detailLabel: String? = null,
    val membershipFee: Int = 0,
) {
    val requiresAcceptConfirmation: Boolean
        get() = kind == WearOfferKind.LURE || (kind == WearOfferKind.GROUP_INVITE && membershipFee > 0)

    fun normalized(): WearPendingOfferItem = copy(
        id = id.trim(),
        fromName = fromName.trim().take(64),
        messagePreview = messagePreview.trim().take(WearSyncBounds.MAX_OFFER_MESSAGE_CHARS),
        detailLabel = detailLabel?.trim()?.takeIf { it.isNotEmpty() }?.take(64),
        membershipFee = membershipFee.coerceAtLeast(0),
    )
}

/**
 * Bounded list of pending offers synced over `/linkpoint/offers/pending`.
 */
data class WearOffersSnapshot(
    val connected: Boolean = false,
    val offers: List<WearPendingOfferItem> = emptyList(),
    val totalCount: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearOffersSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanOffers = offers.asSequence()
            .map { it.normalized() }
            .filter { it.id.isNotEmpty() && it.fromName.isNotEmpty() }
            .distinctBy { it.id }
            .take(WearSyncBounds.MAX_PENDING_OFFERS)
            .toList()
        return copy(
            connected = true,
            offers = cleanOffers,
            totalCount = totalCount.coerceAtLeast(cleanOffers.size),
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearOffersSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected && a.totalCount == b.totalCount && a.offers == b.offers
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("totalCount", norm.totalCount)
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "offers",
                buildJsonArray {
                    for (offer in norm.offers) {
                        val _ = add(
                            buildJsonObject {
                                put("id", offer.id)
                                put("kind", offer.kind.name)
                                put("fromName", offer.fromName)
                                put("messagePreview", offer.messagePreview)
                                offer.detailLabel?.let { put("detailLabel", it) }
                                put("membershipFee", offer.membershipFee)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearOffersSnapshot(connected = false, offers = emptyList(), totalCount = 0, updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearOffersSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("offers") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val id = item.stringField("id")?.trim().orEmpty()
                val kind = WearOfferKind.fromKey(item.stringField("kind")) ?: return@mapNotNull null
                val fromName = item.stringField("fromName")?.trim().orEmpty()
                if (id.isEmpty() || fromName.isEmpty()) return@mapNotNull null
                WearPendingOfferItem(
                    id = id,
                    kind = kind,
                    fromName = fromName,
                    messagePreview = item.stringField("messagePreview").orEmpty(),
                    detailLabel = item.stringField("detailLabel"),
                    membershipFee = item.intField("membershipFee") ?: 0,
                )
            }
            val totalCount = obj.intField("totalCount") ?: parsed.size
            return WearOffersSnapshot(
                connected = true,
                offers = parsed,
                totalCount = totalCount,
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearOffersSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Compact saved outfit folder entry synced over `/linkpoint/outfits/saved`.
 */
data class WearSavedOutfitItem(
    val folderId: String,
    val name: String,
) {
    fun normalized(): WearSavedOutfitItem = copy(
        folderId = folderId.trim(),
        name = name.trim().take(WearSyncBounds.MAX_OUTFIT_NAME_CHARS),
    )
}

/**
 * Outfit switch lifecycle state synced over `/linkpoint/outfits/saved`.
 */
enum class WearOutfitSwitchState {
    IDLE,
    SWITCHING,
    APPLIED,
    FAILED,
    ;

    companion object {
        fun fromKey(raw: String?): WearOutfitSwitchState = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
    }
}

/**
 * Bounded list of saved outfit folders and active outfit metadata synced from phone to watch.
 */
data class WearOutfitsSnapshot(
    val connected: Boolean = false,
    val activeOutfitId: String? = null,
    val activeOutfitTitle: String? = null,
    val outfits: List<WearSavedOutfitItem> = emptyList(),
    val updatedAtMs: Long = 0L,
    val switchState: WearOutfitSwitchState = WearOutfitSwitchState.IDLE,
    val pendingOutfitId: String? = null,
    val statusMessage: String? = null,
) {
    fun normalized(): WearOutfitsSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanOutfits = outfits.asSequence()
            .map { it.normalized() }
            .filter { it.folderId.isNotEmpty() && it.name.isNotEmpty() }
            .distinctBy { it.folderId }
            .take(WearSyncBounds.MAX_SAVED_OUTFITS)
            .toList()
        val isIdle = switchState == WearOutfitSwitchState.IDLE
        return copy(
            connected = true,
            activeOutfitId = activeOutfitId?.trim()?.takeIf { it.isNotEmpty() },
            activeOutfitTitle = activeOutfitTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(WearSyncBounds.MAX_OUTFIT_NAME_CHARS),
            outfits = cleanOutfits,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
            switchState = switchState,
            pendingOutfitId = if (isIdle) null else pendingOutfitId?.trim()?.takeIf { it.isNotEmpty() },
            statusMessage = if (isIdle) {
                null
            } else {
                statusMessage?.trim()?.takeIf { it.isNotEmpty() }?.take(WearSyncBounds.MAX_STATUS_MESSAGE_CHARS)
            },
        )
    }

    fun contentEquals(other: WearOutfitsSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected &&
            a.activeOutfitId == b.activeOutfitId &&
            a.activeOutfitTitle == b.activeOutfitTitle &&
            a.outfits == b.outfits &&
            a.switchState == b.switchState &&
            a.pendingOutfitId == b.pendingOutfitId &&
            a.statusMessage == b.statusMessage
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            norm.activeOutfitId?.let { put("activeOutfitId", it) }
            norm.activeOutfitTitle?.let { put("activeOutfitTitle", it) }
            put("switchState", norm.switchState.name)
            norm.pendingOutfitId?.let { put("pendingOutfitId", it) }
            norm.statusMessage?.let { put("statusMessage", it) }
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "outfits",
                buildJsonArray {
                    for (outfit in norm.outfits) {
                        val _ = add(
                            buildJsonObject {
                                put("folderId", outfit.folderId)
                                put("name", outfit.name)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearOutfitsSnapshot(connected = false, outfits = emptyList(), updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearOutfitsSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("outfits") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val folderId = item.stringField("folderId")?.trim().orEmpty()
                val name = item.stringField("name")?.trim().orEmpty()
                if (folderId.isEmpty() || name.isEmpty()) return@mapNotNull null
                WearSavedOutfitItem(
                    folderId = folderId,
                    name = name,
                )
            }
            return WearOutfitsSnapshot(
                connected = true,
                activeOutfitId = obj.stringField("activeOutfitId"),
                activeOutfitTitle = obj.stringField("activeOutfitTitle"),
                outfits = parsed,
                updatedAtMs = updatedAtMs,
                switchState = WearOutfitSwitchState.fromKey(obj.stringField("switchState")),
                pendingOutfitId = obj.stringField("pendingOutfitId"),
                statusMessage = obj.stringField("statusMessage"),
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearOutfitsSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Local chat delivery range supported from the Wear OS companion.
 *
 * Matches Second Life's `ChatFromViewer` `Type` byte (`0` = whisper, `1` = say).
 */
enum class WearLocalChatType(val wireChatType: Int) {
    WHISPER(0),
    SAY(1),
    ;

    companion object {
        fun fromKeyOrNull(raw: String?): WearLocalChatType? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }

        fun fromKey(raw: String?): WearLocalChatType = fromKeyOrNull(raw) ?: SAY

        fun fromWireChatType(chatType: Int): WearLocalChatType = if (chatType == WHISPER.wireChatType) WHISPER else SAY
    }
}

/**
 * Compact nearby local chat entry synced over `/linkpoint/chat/local`.
 */
data class WearLocalChatMessage(
    val id: Long,
    val senderName: String,
    val text: String,
    val timestampMs: Long = 0L,
    val outgoing: Boolean = false,
    val chatType: WearLocalChatType = WearLocalChatType.SAY,
) {
    fun normalized(): WearLocalChatMessage = copy(
        senderName = senderName.trim().take(64),
        text = text.trim().take(WearSyncBounds.MAX_LOCAL_CHAT_MESSAGE_CHARS),
        timestampMs = timestampMs.coerceAtLeast(0L),
    )
}

/**
 * Bounded list of recent nearby `ChatKind.LOCAL` entries synced from phone to watch.
 */
data class WearLocalChatSnapshot(
    val connected: Boolean = false,
    val messages: List<WearLocalChatMessage> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearLocalChatSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanMessages = messages.asSequence()
            .map { it.normalized() }
            .filter { it.senderName.isNotEmpty() && it.text.isNotEmpty() }
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<WearLocalChatMessage> { it.timestampMs }
                    .thenByDescending { it.id },
            )
            .take(WearSyncBounds.MAX_LOCAL_CHAT_MESSAGES)
            .toList()
        return copy(
            connected = true,
            messages = cleanMessages,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearLocalChatSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected && a.messages == b.messages
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "messages",
                buildJsonArray {
                    for (message in norm.messages) {
                        val _ = add(
                            buildJsonObject {
                                put("id", message.id)
                                put("senderName", message.senderName)
                                put("text", message.text)
                                put("timestampMs", message.timestampMs)
                                put("outgoing", message.outgoing)
                                put("chatType", message.chatType.name)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearLocalChatSnapshot(connected = false, messages = emptyList(), updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearLocalChatSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("messages") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val id = item.longField("id") ?: return@mapNotNull null
                val senderName = item.stringField("senderName")?.trim().orEmpty()
                val text = item.stringField("text")?.trim().orEmpty()
                if (senderName.isEmpty() || text.isEmpty()) return@mapNotNull null
                WearLocalChatMessage(
                    id = id,
                    senderName = senderName,
                    text = text,
                    timestampMs = item.longField("timestampMs") ?: 0L,
                    outgoing = item.booleanField("outgoing") ?: false,
                    chatType = WearLocalChatType.fromKey(item.stringField("chatType")),
                )
            }
            return WearLocalChatSnapshot(
                connected = true,
                messages = parsed,
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearLocalChatSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Compact loaded avatar gesture entry synced over `/linkpoint/gestures/active`.
 */
data class WearGestureItem(
    val itemId: String,
    val name: String,
    val trigger: String = "",
) {
    fun normalized(): WearGestureItem = copy(
        itemId = itemId.trim(),
        name = name.trim().take(WearSyncBounds.MAX_GESTURE_NAME_CHARS),
        trigger = trigger.trim().take(32),
    )
}

/**
 * Bounded list of loaded active avatar gestures synced from phone to watch.
 */
data class WearGesturesSnapshot(
    val connected: Boolean = false,
    val gestures: List<WearGestureItem> = emptyList(),
    val updatedAtMs: Long = 0L,
) {
    fun normalized(): WearGesturesSnapshot {
        if (!connected) {
            return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
        }
        val cleanGestures = gestures.asSequence()
            .map { it.normalized() }
            .filter { it.itemId.isNotEmpty() && it.name.isNotEmpty() }
            .distinctBy { it.itemId }
            .take(WearSyncBounds.MAX_ACTIVE_GESTURES)
            .toList()
        return copy(
            connected = true,
            gestures = cleanGestures,
            updatedAtMs = updatedAtMs.coerceAtLeast(0L),
        )
    }

    fun contentEquals(other: WearGesturesSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.connected == b.connected && a.gestures == b.gestures
    }

    fun toJsonString(): String {
        val norm = normalized()
        return buildJsonObject {
            put("connected", norm.connected)
            put("updatedAtMs", norm.updatedAtMs)
            put(
                "gestures",
                buildJsonArray {
                    for (gesture in norm.gestures) {
                        val _ = add(
                            buildJsonObject {
                                put("itemId", gesture.itemId)
                                put("name", gesture.name)
                                if (gesture.trigger.isNotEmpty()) {
                                    put("trigger", gesture.trigger)
                                }
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun toPayloadBytes(): ByteArray = toJsonString().toByteArray(Charsets.UTF_8)

    companion object {
        val EMPTY = WearGesturesSnapshot(connected = false, gestures = emptyList(), updatedAtMs = 0L)

        fun fromJsonString(raw: String?): WearGesturesSnapshot {
            if (raw.isNullOrBlank()) return EMPTY
            val obj = parseJsonObjectOrNull(raw) ?: return EMPTY
            val connected = obj.booleanField("connected") ?: false
            val updatedAtMs = obj.longField("updatedAtMs") ?: 0L
            if (!connected) {
                return EMPTY.copy(updatedAtMs = updatedAtMs.coerceAtLeast(0L))
            }
            val arr = obj.arrayField("gestures") ?: JsonArray(emptyList())
            val parsed = arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                val itemId = item.stringField("itemId")?.trim().orEmpty()
                val name = item.stringField("name")?.trim().orEmpty()
                if (itemId.isEmpty() || name.isEmpty()) return@mapNotNull null
                WearGestureItem(
                    itemId = itemId,
                    name = name,
                    trigger = item.stringField("trigger").orEmpty(),
                )
            }
            return WearGesturesSnapshot(
                connected = true,
                gestures = parsed,
                updatedAtMs = updatedAtMs,
            ).normalized()
        }

        fun fromPayloadBytes(bytes: ByteArray?): WearGesturesSnapshot = fromJsonString(bytes?.toString(Charsets.UTF_8))
    }
}

/**
 * Validation contract for session-scoped opaque peer tokens emitted in Wear OS IM snapshots when
 * RLVa `@shownames=n` hides raw resident UUIDs.
 */
object WearOpaquePeerToken {
    const val PREFIX = "opaque-im-"
    private val TOKEN_PATTERN = Regex("""^opaque-im-[a-f0-9]{16,64}$""")

    fun isValidToken(value: String): Boolean = TOKEN_PATTERN.matches(value)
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

    data class SendImReply(
        val peerId: String,
        val message: String,
        val peerName: String? = null,
    ) : WearCommand()

    data class RunQuickRoutine(val routineId: String) : WearCommand()

    data object StopQuickRoutine : WearCommand()

    data class CaptureSnapshot(val countdownSeconds: Int = 0) : WearCommand()

    data class TriggerHudMacro(val macroId: String) : WearCommand()

    data class RespondToOffer(
        val offerId: String,
        val accept: Boolean,
    ) : WearCommand()

    data class WearSavedOutfit(
        val folderId: String,
        val replace: Boolean = true,
    ) : WearCommand()

    data class SendLocalChat(
        val message: String,
        val chatType: WearLocalChatType = WearLocalChatType.SAY,
    ) : WearCommand()

    data class TriggerGesture(val itemId: String) : WearCommand()

    data class OfferTeleport(
        val peerId: String,
        val peerName: String? = null,
    ) : WearCommand()

    data object CycleCameraPreset : WearCommand()

    data class MarkThreadRead(val peerId: String) : WearCommand()

    fun toPathAndPayload(): Pair<String, ByteArray> = when (this) {
        ToggleVoiceMute -> WearDataLayerPaths.CMD_TOGGLE_VOICE_MUTE to ByteArray(0)

        ToggleAway -> WearDataLayerPaths.CMD_TOGGLE_AWAY to ByteArray(0)

        is SetPresence -> WearDataLayerPaths.CMD_SET_PRESENCE to status.name.toByteArray(Charsets.UTF_8)

        TeleportHome -> WearDataLayerPaths.CMD_TELEPORT_HOME to ByteArray(0)

        RequestSync -> WearDataLayerPaths.CMD_REQUEST_SYNC to ByteArray(0)

        is SendImReply -> {
            val json = buildJsonObject {
                put("peerId", peerId.trim())
                put("message", message.trim().take(WearSyncBounds.MAX_IM_REPLY_CHARS))
                peerName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("peerName", it.take(64)) }
            }.toString()
            WearDataLayerPaths.CMD_SEND_IM_REPLY to json.toByteArray(Charsets.UTF_8)
        }

        is RunQuickRoutine ->
            WearDataLayerPaths.CMD_RUN_QUICK_ROUTINE to
                routineId.trim().toByteArray(Charsets.UTF_8)

        StopQuickRoutine -> WearDataLayerPaths.CMD_STOP_QUICK_ROUTINE to ByteArray(0)

        is CaptureSnapshot -> {
            val clamped = countdownSeconds.coerceIn(0, WearSyncBounds.MAX_CAMERA_COUNTDOWN_SECONDS)
            val json = buildJsonObject {
                put("countdownSeconds", clamped)
            }.toString()
            WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT to json.toByteArray(Charsets.UTF_8)
        }

        is TriggerHudMacro ->
            WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO to
                macroId.trim().toByteArray(Charsets.UTF_8)

        is RespondToOffer -> {
            val json = buildJsonObject {
                put("offerId", offerId.trim())
                put("accept", accept)
            }.toString()
            WearDataLayerPaths.CMD_RESPOND_TO_OFFER to json.toByteArray(Charsets.UTF_8)
        }

        is WearSavedOutfit -> {
            val json = buildJsonObject {
                put("folderId", folderId.trim())
                put("replace", replace)
            }.toString()
            WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT to json.toByteArray(Charsets.UTF_8)
        }

        is SendLocalChat -> {
            val json = buildJsonObject {
                put("message", message.trim().take(WearSyncBounds.MAX_LOCAL_CHAT_SEND_CHARS))
                put("chatType", chatType.name)
            }.toString()
            WearDataLayerPaths.CMD_SEND_LOCAL_CHAT to json.toByteArray(Charsets.UTF_8)
        }

        is TriggerGesture -> {
            val json = buildJsonObject {
                put("itemId", itemId.trim())
            }.toString()
            WearDataLayerPaths.CMD_TRIGGER_GESTURE to json.toByteArray(Charsets.UTF_8)
        }

        is OfferTeleport -> {
            val json = buildJsonObject {
                put("peerId", peerId.trim())
                peerName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("peerName", it.take(64)) }
            }.toString()
            WearDataLayerPaths.CMD_OFFER_TELEPORT to json.toByteArray(Charsets.UTF_8)
        }

        CycleCameraPreset -> WearDataLayerPaths.CMD_CYCLE_CAMERA_PRESET to ByteArray(0)

        is MarkThreadRead -> {
            val json = buildJsonObject {
                put("peerId", peerId.trim())
            }.toString()
            WearDataLayerPaths.CMD_MARK_THREAD_READ to json.toByteArray(Charsets.UTF_8)
        }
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

            WearDataLayerPaths.CMD_SEND_IM_REPLY -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val peerId = obj.stringField("peerId")?.trim().orEmpty()
                val message = obj.stringField("message")?.trim().orEmpty()
                if (peerId.isEmpty() || message.isEmpty()) return null
                val isValidPeerId = runCatching { UUID.fromString(peerId) }.isSuccess ||
                    WearOpaquePeerToken.isValidToken(peerId)
                if (!isValidPeerId) return null
                val peerName = obj.stringField("peerName")?.trim()?.takeIf { it.isNotEmpty() }?.take(64)
                SendImReply(
                    peerId = peerId,
                    message = message.take(WearSyncBounds.MAX_IM_REPLY_CHARS),
                    peerName = peerName,
                )
            }

            WearDataLayerPaths.CMD_RUN_QUICK_ROUTINE -> {
                val routineId = payload?.toString(Charsets.UTF_8)?.trim()
                if (routineId.isNullOrEmpty() || routineId.length > 128) null else RunQuickRoutine(routineId)
            }

            WearDataLayerPaths.CMD_STOP_QUICK_ROUTINE -> StopQuickRoutine

            WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT -> {
                if (payload == null || payload.isEmpty()) {
                    CaptureSnapshot(countdownSeconds = 0)
                } else {
                    val obj = parseJsonObjectOrNull(payload.toString(Charsets.UTF_8)) ?: return null
                    val rawSeconds = obj.intField("countdownSeconds") ?: return null
                    if (rawSeconds < 0 || rawSeconds > WearSyncBounds.MAX_CAMERA_COUNTDOWN_SECONDS) {
                        null
                    } else {
                        CaptureSnapshot(countdownSeconds = rawSeconds)
                    }
                }
            }

            WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO -> {
                val macroId = payload?.toString(Charsets.UTF_8)?.trim()
                if (macroId.isNullOrEmpty() || macroId.length > 128) null else TriggerHudMacro(macroId)
            }

            WearDataLayerPaths.CMD_RESPOND_TO_OFFER -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val offerId = obj.stringField("offerId")?.trim().orEmpty()
                val accept = obj.booleanField("accept") ?: return null
                if (offerId.isEmpty() || runCatching { UUID.fromString(offerId) }.isFailure) return null
                RespondToOffer(offerId = offerId, accept = accept)
            }

            WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val folderId = obj.stringField("folderId")?.trim().orEmpty()
                if (folderId.isEmpty() || runCatching { UUID.fromString(folderId) }.isFailure) return null
                val replace = if ("replace" in obj) {
                    obj.booleanField("replace") ?: return null
                } else {
                    true
                }
                WearSavedOutfit(folderId = folderId, replace = replace)
            }

            WearDataLayerPaths.CMD_SEND_LOCAL_CHAT -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val message = obj.stringField("message")?.trim().orEmpty()
                if (message.isEmpty()) return null
                val chatType = if ("chatType" in obj) {
                    WearLocalChatType.fromKeyOrNull(obj.stringField("chatType")) ?: return null
                } else {
                    WearLocalChatType.SAY
                }
                SendLocalChat(
                    message = message.take(WearSyncBounds.MAX_LOCAL_CHAT_SEND_CHARS),
                    chatType = chatType,
                )
            }

            WearDataLayerPaths.CMD_TRIGGER_GESTURE -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val itemId = obj.stringField("itemId")?.trim().orEmpty()
                if (itemId.isEmpty() || runCatching { UUID.fromString(itemId) }.isFailure) return null
                TriggerGesture(itemId = itemId)
            }

            WearDataLayerPaths.CMD_OFFER_TELEPORT -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val peerId = obj.stringField("peerId")?.trim().orEmpty()
                if (peerId.isEmpty()) return null
                val isValidPeerId = runCatching { UUID.fromString(peerId) }.isSuccess ||
                    WearOpaquePeerToken.isValidToken(peerId)
                if (!isValidPeerId) return null
                val peerName = obj.stringField("peerName")?.trim()?.takeIf { it.isNotEmpty() }?.take(64)
                OfferTeleport(peerId = peerId, peerName = peerName)
            }

            WearDataLayerPaths.CMD_CYCLE_CAMERA_PRESET -> CycleCameraPreset

            WearDataLayerPaths.CMD_MARK_THREAD_READ -> {
                val obj = parseJsonObjectOrNull(payload?.toString(Charsets.UTF_8)) ?: return null
                val peerId = obj.stringField("peerId")?.trim().orEmpty()
                if (peerId.isEmpty()) return null
                val isValidPeerId = runCatching { UUID.fromString(peerId) }.isSuccess ||
                    WearOpaquePeerToken.isValidToken(peerId)
                if (!isValidPeerId) return null
                MarkThreadRead(peerId = peerId)
            }

            else -> null
        }
    }
}

private fun parseJsonObjectOrNull(raw: String?): JsonObject? {
    if (raw.isNullOrBlank()) return null
    return runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
}

private fun JsonObject.stringField(key: String): String? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return if (prim.isString) prim.content else null
}

private fun JsonObject.booleanField(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.longField(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.doubleField(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.arrayField(key: String): JsonArray? = this[key] as? JsonArray
