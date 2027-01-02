package app.linkpoint.viewer.data

import app.linkpoint.core.chat.AutoReplaceImportResult
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.core.chat.DefaultAutoReplaceLists

// Audio, sound, voice processing, chat input, auto-replace, and recent emoji preferences.

// Sound, music, parcel media, and local UI feedback sounds.
var Prefs.masterMuted: Boolean
    get() = sp.getBoolean("master_muted", false)
    set(v) = editPrefs { putBoolean("master_muted", v) }
var Prefs.masterVolume: Float
    get() = sp.getFloat("master_volume", 1.0f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("master_volume", v.coerceIn(0f, 1f)) }
var Prefs.muteWhenMinimized: Boolean
    get() = sp.getBoolean("mute_when_minimized", true)
    set(v) = editPrefs { putBoolean("mute_when_minimized", v) }
var Prefs.soundOn: Boolean
    get() = sp.getBoolean("sound_on", true)
    set(v) = editPrefs { putBoolean("sound_on", v) }
var Prefs.soundVolume: Float
    get() = sp.getFloat("sound_volume", 0.8f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("sound_volume", v.coerceIn(0f, 1f)) }
var Prefs.musicOn: Boolean
    get() = sp.getBoolean("music_on", true)
    set(v) = editPrefs { putBoolean("music_on", v) }
var Prefs.musicVolume: Float
    get() = sp.getFloat("music_volume", 0.6f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("music_volume", v.coerceIn(0f, 1f)) }
var Prefs.mediaOn: Boolean
    get() = sp.getBoolean("media_on", true)
    set(v) = editPrefs { putBoolean("media_on", v) }
var Prefs.mediaVolume: Float
    get() = sp.getFloat("media_volume", 0.75f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("media_volume", v.coerceIn(0f, 1f)) }
var Prefs.mediaFilterEnabled: Boolean
    get() = sp.getBoolean("media_filter_enabled", false)
    set(v) = editPrefs { putBoolean("media_filter_enabled", v) }
var Prefs.uiSoundsOn: Boolean
    get() = sp.getBoolean("ui_sounds_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_on", v) }
var Prefs.uiSoundsVolume: Float
    get() = sp.getFloat("ui_sounds_volume", 0.7f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("ui_sounds_volume", v.coerceIn(0f, 1f)) }
var Prefs.uiSoundsChatOn: Boolean
    get() = sp.getBoolean("ui_sounds_chat_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_chat_on", v) }
var Prefs.uiSoundsImAndGroupsOn: Boolean
    get() = sp.getBoolean("ui_sounds_im_groups_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_im_groups_on", v) }
var Prefs.uiSoundsInventoryAndCommerceOn: Boolean
    get() = sp.getBoolean("ui_sounds_inventory_commerce_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_inventory_commerce_on", v) }
var Prefs.uiSoundsWorldEventsOn: Boolean
    get() = sp.getBoolean("ui_sounds_world_events_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_world_events_on", v) }
var Prefs.damageAlertSoundOn: Boolean
    get() = sp.getBoolean("damage_alert_sound_on", true)
    set(v) = editPrefs { putBoolean("damage_alert_sound_on", v) }
var Prefs.chatTypingSoundOn: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_TYPING_SOUND_ON, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_TYPING_SOUND_ON, v) }
var Prefs.healthReductionThreshold: Float
    get() = sp.getFloat("health_reduction_threshold", 10f).coerceIn(1f, 100f)
    set(v) = editPrefs { putFloat("health_reduction_threshold", v.coerceIn(1f, 100f)) }
var Prefs.uiSoundsCameraAndUiOn: Boolean
    get() = sp.getBoolean("ui_sounds_camera_ui_on", true)
    set(v) = editPrefs { putBoolean("ui_sounds_camera_ui_on", v) }
var Prefs.uiInteractionSoundsOn: Boolean
    get() = sp.getBoolean("ui_interaction_sounds_on", true)
    set(v) = editPrefs { putBoolean("ui_interaction_sounds_on", v) }
var Prefs.uiPackAudioThemeEnabled: Boolean
    get() = sp.getBoolean("ui_pack_audio_theme_enabled", true)
    set(v) = editPrefs { putBoolean("ui_pack_audio_theme_enabled", v) }
var Prefs.uiSoundMutedEventNames: Set<String>
    get() {
        val raw = sp.getString("ui_sound_muted_events", null).orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }
    set(v) = editPrefs {
        val normalized = v.map { it.trim() }.filter { it.isNotEmpty() }.sorted()
        if (normalized.isEmpty()) {
            remove("ui_sound_muted_events")
        } else {
            putString("ui_sound_muted_events", normalized.joinToString(","))
        }
    }
var Prefs.uiSoundCustomUuids: Map<String, String>
    get() = loadUiSoundCustomUuids()
    set(v) = saveUiSoundCustomUuids(v)

fun Prefs.loadUiSoundCustomUuids(gridScope: String = activeGridCacheKey): Map<String, String> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX}$scope"
    if (sp.contains(canonicalKey)) {
        return decodeUiSoundCustomUuids(sp.getString(canonicalKey, null))
    }
    if (sp.contains(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_LEGACY)) {
        val decoded = decodeUiSoundCustomUuids(sp.getString(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_LEGACY, null))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, encodeUiSoundCustomUuids(decoded))
            }
            remove(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_LEGACY)
        }
        return decoded
    }
    return emptyMap()
}

fun Prefs.saveUiSoundCustomUuids(
    uuids: Map<String, String>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX}$scope"
    val serialized = encodeUiSoundCustomUuids(uuids)
    editPrefs {
        if (serialized.isEmpty()) {
            remove(canonicalKey)
        } else {
            putString(canonicalKey, serialized)
        }
        if (sp.contains(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_LEGACY)) {
            remove(Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_LEGACY)
        }
    }
}

private fun decodeUiSoundCustomUuids(raw: String?): Map<String, String> {
    val text = raw.orEmpty()
    if (text.isBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (line in text.lineSequence()) {
        val sep = line.indexOf('=')
        if (sep <= 0) continue
        val key = line.substring(0, sep).trim()
        val value = line.substring(sep + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty()) {
            result[key] = value
        }
    }
    return result
}

private fun encodeUiSoundCustomUuids(uuids: Map<String, String>): String = uuids.entries
    .mapNotNull { (k, rawVal) ->
        val key = k.trim()
        val value = rawVal.trim()
        if (key.isEmpty() || value.isEmpty()) null else "$key=$value"
    }
    .sorted()
    .joinToString("\n")
var Prefs.uiSoundImSplitMigrated: Boolean
    get() = sp.getBoolean(Prefs.KEY_UI_SOUND_IM_SPLIT_MIGRATED, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_UI_SOUND_IM_SPLIT_MIGRATED, v) }

/**
 * One-time idempotent migration that copies legacy `IM_RECEIVED` mute and custom UUID entries
 * to the newly split chat stream sound effects (`VIP_FRIEND_IM`, `GROUP_CHAT_MESSAGE`,
 * `CONFERENCE_CHAT_MESSAGE`) without overwriting any already-configured per-stream custom UUIDs.
 */
fun Prefs.migrateLegacyImUiSoundSettingsOnce(
    legacyEffectName: String,
    splitEffectNames: Iterable<String>,
): Boolean {
    if (uiSoundImSplitMigrated) return false
    val currentMuted = uiSoundMutedEventNames
    if (legacyEffectName in currentMuted) {
        val nextMuted = LinkedHashSet(currentMuted)
        for (name in splitEffectNames) {
            val _ = nextMuted.add(name)
        }
        if (nextMuted != currentMuted) {
            uiSoundMutedEventNames = nextMuted
        }
    }
    val currentUuids = uiSoundCustomUuids
    val legacyUuid = currentUuids[legacyEffectName]
    if (!legacyUuid.isNullOrBlank()) {
        val nextUuids = LinkedHashMap(currentUuids)
        var changed = false
        for (name in splitEffectNames) {
            if (name !in nextUuids) {
                nextUuids[name] = legacyUuid
                changed = true
            }
        }
        if (changed) {
            uiSoundCustomUuids = nextUuids
        }
    }
    uiSoundImSplitMigrated = true
    return true
}
var Prefs.uiSoundMoneyThreshold: Int
    get() = resolveUnifiedLindenSalesThreshold()
    set(v) = writeUnifiedLindenSalesThreshold(v)
var Prefs.earsAtCamera: Boolean
    get() = sp.getBoolean("ears_at_camera", true)
    set(v) = editPrefs { putBoolean("ears_at_camera", v) }
var Prefs.headTrackedSpatialAudio: Boolean
    get() = sp.getBoolean("head_tracked_spatial_audio", true)
    set(v) = editPrefs { putBoolean("head_tracked_spatial_audio", v) }
var Prefs.environmentAcousticsEnabled: Boolean
    get() = sp.getBoolean("environment_acoustics_enabled", deviceTierDefaults.environmentAcousticsEnabled)
    set(v) = editPrefs { putBoolean("environment_acoustics_enabled", v) }
var Prefs.audioRolloffFactor: Float
    get() = sp.getFloat("audio_rolloff_factor", 1.0f).let { if (it.isFinite()) it.coerceIn(0f, 4f) else 1.0f }
    set(v) = editPrefs { putFloat("audio_rolloff_factor", if (v.isFinite()) v.coerceIn(0f, 4f) else 1.0f) }
var Prefs.audioUnderwaterRolloffFactor: Float
    get() = sp.getFloat("audio_underwater_rolloff_factor", 1.0f).let { if (it.isFinite()) it.coerceIn(0f, 4f) else 1.0f }
    set(v) = editPrefs { putFloat("audio_underwater_rolloff_factor", if (v.isFinite()) v.coerceIn(0f, 4f) else 1.0f) }
var Prefs.audioDopplerFactor: Float
    get() = sp.getFloat("audio_doppler_factor", 1.0f).let { if (it.isFinite()) it.coerceIn(0f, 4f) else 1.0f }
    set(v) = editPrefs { putFloat("audio_doppler_factor", if (v.isFinite()) v.coerceIn(0f, 4f) else 1.0f) }
var Prefs.soundRadarMode: app.linkpoint.viewer.audio.SoundRadarMode
    get() = app.linkpoint.viewer.audio.SoundRadarMode.fromKey(
        sp.getString("sound_radar_mode", app.linkpoint.viewer.audio.SoundRadarMode.AUTO_WHEN_MUTED.key),
    )
    set(v) = editPrefs { putString("sound_radar_mode", v.key) }
var Prefs.spokenReadoutEnabled: Boolean
    get() = sp.getBoolean("spoken_readout_enabled", false)
    set(v) = editPrefs { putBoolean("spoken_readout_enabled", v) }
var Prefs.spokenReadoutVolume: Float
    get() = sp.getFloat("spoken_readout_volume", 0.85f).coerceIn(0f, 1f)
    set(v) = editPrefs { putFloat("spoken_readout_volume", v.coerceIn(0f, 1f)) }
var Prefs.spokenReadoutRate: Float
    get() = sp.getFloat("spoken_readout_rate", 1.0f).coerceIn(0.5f, 2.0f)
    set(v) = editPrefs { putFloat("spoken_readout_rate", v.coerceIn(0.5f, 2.0f)) }
var Prefs.spokenReadoutHeadsetOnly: Boolean
    get() = sp.getBoolean("spoken_readout_headset_only", true)
    set(v) = editPrefs { putBoolean("spoken_readout_headset_only", v) }
var Prefs.spokenReadoutLocalChat: Boolean
    get() = sp.getBoolean("spoken_readout_local_chat", true)
    set(v) = editPrefs { putBoolean("spoken_readout_local_chat", v) }
var Prefs.spokenReadoutPrivateIm: Boolean
    get() = sp.getBoolean("spoken_readout_private_im", true)
    set(v) = editPrefs { putBoolean("spoken_readout_private_im", v) }
var Prefs.spokenReadoutGroupChat: Boolean
    get() = sp.getBoolean("spoken_readout_group_chat", false)
    set(v) = editPrefs { putBoolean("spoken_readout_group_chat", v) }
var Prefs.spokenReadoutRadarAlerts: Boolean
    get() = sp.getBoolean("spoken_readout_radar_alerts", true)
    set(v) = editPrefs { putBoolean("spoken_readout_radar_alerts", v) }
var Prefs.spokenReadoutScriptDialogs: Boolean
    get() = sp.getBoolean("spoken_readout_script_dialogs", true)
    set(v) = editPrefs { putBoolean("spoken_readout_script_dialogs", v) }
var Prefs.sleepTimerDefaultMinutes: Int
    get() = sp.getInt("sleep_timer_default_minutes", 30).coerceIn(1, 480)
    set(v) = editPrefs { putInt("sleep_timer_default_minutes", v.coerceIn(1, 480)) }
var Prefs.sleepTimerFadeSeconds: Int
    get() = sp.getInt("sleep_timer_fade_seconds", 30).coerceIn(10, 120)
    set(v) = editPrefs { putInt("sleep_timer_fade_seconds", v.coerceIn(10, 120)) }
var Prefs.sleepTimerPostFadeAction: app.linkpoint.viewer.audio.SleepTimerPostFadeAction
    get() = app.linkpoint.viewer.audio.SleepTimerPostFadeAction.fromKey(
        sp.getString("sleep_timer_post_fade_action", app.linkpoint.viewer.audio.SleepTimerPostFadeAction.PAUSE_STREAM.key),
    )
    set(v) = editPrefs { putString("sleep_timer_post_fade_action", v.key) }
var Prefs.voicePttEnabled: Boolean
    get() = sp.getBoolean("voice_ptt_enabled", false)
    set(v) = editPrefs { putBoolean("voice_ptt_enabled", v) }
var Prefs.voicePttToggleMode: Boolean
    get() = sp.getBoolean("voice_ptt_toggle_mode", false)
    set(v) = editPrefs { putBoolean("voice_ptt_toggle_mode", v) }
var Prefs.voiceHardwarePttBinding: app.linkpoint.viewer.voice.HardwarePttBinding
    get() = app.linkpoint.viewer.voice.HardwarePttBinding.fromKey(
        sp.getString(Prefs.KEY_VOICE_HARDWARE_PTT_BINDING, null),
    )
    set(v) = editPrefs { putString(Prefs.KEY_VOICE_HARDWARE_PTT_BINDING, v.key) }
var Prefs.voiceLiveCaptionsEnabled: Boolean
    get() = sp.getBoolean("voice_live_captions_enabled", false)
    set(v) = editPrefs { putBoolean("voice_live_captions_enabled", v) }
var Prefs.voiceHandheldSpeakerDefault: Boolean
    get() = sp.getBoolean(Prefs.KEY_VOICE_HANDHELD_SPEAKER_DEFAULT, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_VOICE_HANDHELD_SPEAKER_DEFAULT, v) }
var Prefs.autoSendDictatedChat: Boolean
    get() = sp.getBoolean("auto_send_dictated_chat", false)
    set(v) = editPrefs { putBoolean("auto_send_dictated_chat", v) }
var Prefs.playTypingAnimation: Boolean
    get() = sp.getBoolean(Prefs.KEY_PLAY_TYPING_ANIMATION, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_PLAY_TYPING_ANIMATION, v) }
var Prefs.sendLocalTypingIndicators: Boolean
    get() = sp.getBoolean(Prefs.KEY_SEND_LOCAL_TYPING_INDICATORS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SEND_LOCAL_TYPING_INDICATORS, v) }
var Prefs.sendImTypingIndicators: Boolean
    get() = sp.getBoolean(Prefs.KEY_SEND_IM_TYPING_INDICATORS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SEND_IM_TYPING_INDICATORS, v) }
var Prefs.chatBarCommandLineEnabled: Boolean
    get() = sp.getBoolean("chat_bar_command_line_enabled", true)
    set(v) = editPrefs { putBoolean("chat_bar_command_line_enabled", v) }
var Prefs.rezPlatformSizeMeters: Float
    get() = Prefs.clampRezPlatformSizeMeters(
        sp.getFloat(Prefs.KEY_REZ_PLATFORM_SIZE_METERS, Prefs.DEFAULT_REZ_PLATFORM_SIZE_METERS),
    )
    set(v) = editPrefs {
        putFloat(Prefs.KEY_REZ_PLATFORM_SIZE_METERS, Prefs.clampRezPlatformSizeMeters(v))
    }
var Prefs.chatAllowMuPose: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_ALLOW_MU_POSE, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_ALLOW_MU_POSE, v) }
var Prefs.chatAutoCloseOoc: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AUTO_CLOSE_OOC, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AUTO_CLOSE_OOC, v) }
var Prefs.chatAutoSplitLongMessages: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES, v) }
fun Prefs.chatAutoReplaceEnabledForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED,
    accountScope = accountScope,
    defaultValue = false,
)

fun Prefs.setChatAutoReplaceEnabledForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED,
    accountScope = accountScope,
    value = value,
)

var Prefs.chatAutoReplaceEnabled: Boolean
    get() = chatAutoReplaceEnabledForAccount(defaultAccountScope())
    set(v) = setChatAutoReplaceEnabledForAccount(defaultAccountScope(), v)

fun Prefs.chatAutoReplaceListsXmlForAccount(accountScope: String): String? {
    if (!blobStore.isFileBacked) {
        return readAccountScopedString(
            prefix = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX,
            legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML,
            accountScope = accountScope,
            defaultValue = null,
        )
    }
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    val scopedKey = "${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}$safeScope"
    val legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML
    val stored = blobStore.read(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope)
    if (stored != null) {
        if (sp.contains(scopedKey)) {
            editPrefs { remove(scopedKey) }
        }
        return stored
    }
    if (sp.contains(scopedKey)) {
        val raw = sp.getString(scopedKey, null)
        if (raw != null) {
            if (blobStore.write(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope, raw)) {
                editPrefs { remove(scopedKey) }
            }
        } else {
            editPrefs { remove(scopedKey) }
        }
        return raw
    }
    if (sp.contains(legacyKey)) {
        val legacyRaw = sp.getString(legacyKey, null)
        if (!isSyntheticAccountScope(accountScope)) {
            if (legacyRaw != null) {
                if (blobStore.write(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope, legacyRaw)) {
                    editPrefs { remove(legacyKey) }
                }
            } else {
                editPrefs { remove(legacyKey) }
            }
        }
        return legacyRaw
    }
    return null
}

fun Prefs.setChatAutoReplaceListsXmlForAccount(accountScope: String, value: String?) {
    if (!blobStore.isFileBacked) {
        writeAccountScopedString(
            prefix = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX,
            legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML,
            accountScope = accountScope,
            value = value,
        )
        return
    }
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    val scopedKey = "${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}$safeScope"
    val legacyKey = Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML
    val allowLegacyCleanup = !isSyntheticAccountScope(accountScope)
    if (value == null) {
        val _ = blobStore.delete(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope)
        if (sp.contains(scopedKey) || (allowLegacyCleanup && sp.contains(legacyKey))) {
            editPrefs {
                remove(scopedKey)
                if (allowLegacyCleanup) {
                    remove(legacyKey)
                }
            }
        }
    } else if (blobStore.write(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope, value)) {
        if (sp.contains(scopedKey) || (allowLegacyCleanup && sp.contains(legacyKey))) {
            editPrefs {
                remove(scopedKey)
                if (allowLegacyCleanup) {
                    remove(legacyKey)
                }
            }
        }
    }
}

var Prefs.chatAutoReplaceListsXml: String?
    get() = chatAutoReplaceListsXmlForAccount(defaultAccountScope())
    set(v) = setChatAutoReplaceListsXmlForAccount(defaultAccountScope(), v)

fun Prefs.loadChatAutoReplaceLists(
    accountScope: String = defaultAccountScope(),
): List<AutoReplaceList> {
    val raw = chatAutoReplaceListsXmlForAccount(accountScope) ?: return DefaultAutoReplaceLists.defaults()
    return when (val parsed = AutoReplaceLlsdCodec.importFromXml(raw)) {
        is AutoReplaceImportResult.Success -> parsed.lists
        is AutoReplaceImportResult.Failure -> DefaultAutoReplaceLists.defaults()
    }
}

fun Prefs.saveChatAutoReplaceLists(
    lists: List<AutoReplaceList>,
    accountScope: String = defaultAccountScope(),
) {
    setChatAutoReplaceListsXmlForAccount(accountScope, AutoReplaceLlsdCodec.exportToXml(lists))
}

fun Prefs.resetChatAutoReplaceSettingsForAccount(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (blobStore.isFileBacked) {
        val _ = blobStore.delete(PrefsBlobNamespace.CHAT_AUTO_REPLACE_LISTS, safeScope)
    }
    editPrefs {
        remove("${Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML_V1_PREFIX}$safeScope")
    }
}

fun Prefs.loadChatRecentEmojis(): List<String> {
    val raw = sp.getString(Prefs.KEY_CHAT_RECENT_EMOJIS, null).orEmpty()
    if (raw.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>(Prefs.MAX_RECENT_EMOJIS)
    for (token in raw.split(',')) {
        val normalized = token.trim().removePrefix(":").removeSuffix(":")
        if (normalized.isNotEmpty() && seen.size < Prefs.MAX_RECENT_EMOJIS) {
            val _ = seen.add(normalized)
        }
    }
    return seen.toList()
}

fun Prefs.saveChatRecentEmojis(shortcodes: List<String>) {
    val normalized = LinkedHashSet<String>(Prefs.MAX_RECENT_EMOJIS)
    for (raw in shortcodes) {
        val token = raw.trim().removePrefix(":").removeSuffix(":")
        if (token.isNotEmpty() && normalized.size < Prefs.MAX_RECENT_EMOJIS) {
            val _ = normalized.add(token)
        }
    }
    editPrefs {
        if (normalized.isEmpty()) {
            remove(Prefs.KEY_CHAT_RECENT_EMOJIS)
        } else {
            putString(Prefs.KEY_CHAT_RECENT_EMOJIS, normalized.joinToString(","))
        }
    }
}
var Prefs.customMusicUrl: String
    get() = sp.getString("custom_music_url", "") ?: ""
    set(v) = editPrefs { putString("custom_music_url", v.trim()) }

// WebRTC voice audio processing settings (AEC, AGC, 5-level noise suppression).
var Prefs.voiceEchoCancellation: Boolean
    get() = sp.getBoolean(
        "voice_echo_cancellation",
        app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT.echoCancellation,
    )
    set(v) = editPrefs { putBoolean("voice_echo_cancellation", v) }
var Prefs.voiceAutomaticGainControl: Boolean
    get() = sp.getBoolean(
        "voice_automatic_gain_control",
        app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT.automaticGainControl,
    )
    set(v) = editPrefs { putBoolean("voice_automatic_gain_control", v) }
var Prefs.voiceNoiseSuppressionLevel: Int
    get() = sp.getInt(
        "voice_noise_suppression_level",
        app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT.noiseSuppressionLevel,
    ).coerceIn(
        app.linkpoint.core.voice.VoiceProcessingSettings.NS_NONE,
        app.linkpoint.core.voice.VoiceProcessingSettings.NS_VERY_HIGH,
    )
    set(v) = editPrefs {
        putInt(
            "voice_noise_suppression_level",
            v.coerceIn(
                app.linkpoint.core.voice.VoiceProcessingSettings.NS_NONE,
                app.linkpoint.core.voice.VoiceProcessingSettings.NS_VERY_HIGH,
            ),
        )
    }

var Prefs.voiceMicGain: Float
    get() = sp.getFloat(
        "voice_mic_gain",
        app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT.micGain,
    ).takeIf { it.isFinite() }?.coerceIn(
        app.linkpoint.core.voice.VoiceProcessingSettings.MIN_MIC_GAIN,
        app.linkpoint.core.voice.VoiceProcessingSettings.MAX_MIC_GAIN,
    ) ?: app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT_MIC_GAIN
    set(v) = editPrefs {
        val clamped = v.takeIf { it.isFinite() }?.coerceIn(
            app.linkpoint.core.voice.VoiceProcessingSettings.MIN_MIC_GAIN,
            app.linkpoint.core.voice.VoiceProcessingSettings.MAX_MIC_GAIN,
        ) ?: app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT_MIC_GAIN
        putFloat("voice_mic_gain", clamped)
    }

fun Prefs.loadVoiceProcessingSettings(): app.linkpoint.core.voice.VoiceProcessingSettings = app.linkpoint.core.voice.VoiceProcessingSettings(
    echoCancellation = voiceEchoCancellation,
    automaticGainControl = voiceAutomaticGainControl,
    noiseSuppressionLevel = voiceNoiseSuppressionLevel,
    micGain = voiceMicGain,
)

fun Prefs.saveVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings) {
    val clampedNs = settings.noiseSuppressionLevel.coerceIn(
        app.linkpoint.core.voice.VoiceProcessingSettings.NS_NONE,
        app.linkpoint.core.voice.VoiceProcessingSettings.NS_VERY_HIGH,
    )
    val clampedGain = settings.clampedMicGain()
    editPrefs {
        putBoolean("voice_echo_cancellation", settings.echoCancellation)
        putBoolean("voice_automatic_gain_control", settings.automaticGainControl)
        putInt("voice_noise_suppression_level", clampedNs)
        putFloat("voice_mic_gain", clampedGain)
    }
}
