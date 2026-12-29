package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.PersistedHudEntry
import java.util.Locale
import java.util.UUID

// Multi-HUD state, tap macros, roleplay personas, chat translation, group mutes, and chat AI preferences.

fun Prefs.loadMultiHudState(
    avatarId: UUID,
    gridScope: String = activeGridCacheKey,
): List<PersistedHudEntry> {
    val scope = resolveGridScope(gridScope)
    val key = multiHudStateKey(avatarId, scope)
    return MultiHudStateCodec.decode(sp.getString(key, null))
}

fun Prefs.saveMultiHudState(
    avatarId: UUID,
    entries: List<PersistedHudEntry>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val key = multiHudStateKey(avatarId, scope)
    editPrefs {
        putString(key, MultiHudStateCodec.encode(entries))
    }
}

private fun Prefs.multiHudStateKey(avatarId: UUID, resolvedGridScope: String): String = "${Prefs.KEY_MULTI_HUD_STATE_PREFIX}${resolvedGridScope}_$avatarId"

/**
 * Saved pinned 3D HUD tap macros per avatar UUID, scoped per grid.
 * Encoded as a versioned bounded JSON payload via [HudTapMacroCodec].
 */
fun Prefs.loadHudTapMacros(
    avatarId: UUID,
    gridScope: String = activeGridCacheKey,
): List<HudTapMacro> {
    val scope = resolveGridScope(gridScope)
    val key = hudTapMacrosKey(avatarId, scope)
    return HudTapMacroCodec.decode(sp.getString(key, null))
}

fun Prefs.saveHudTapMacros(
    avatarId: UUID,
    macros: List<HudTapMacro>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val key = hudTapMacrosKey(avatarId, scope)
    editPrefs {
        putString(key, HudTapMacroCodec.encode(macros))
    }
}

/**
 * Saved roleplay character personas per avatar UUID, scoped per grid.
 * Encoded as a versioned bounded JSON payload via [RoleplayPersonaCodec].
 */
fun Prefs.loadRoleplayPersonas(
    avatarId: UUID,
    gridScope: String = activeGridCacheKey,
): RoleplayPersonaStoreState {
    val scope = resolveGridScope(gridScope)
    val key = roleplayPersonasKey(avatarId, scope)
    return RoleplayPersonaCodec.decode(sp.getString(key, null))
}

fun Prefs.saveRoleplayPersonas(
    avatarId: UUID,
    state: RoleplayPersonaStoreState,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val key = roleplayPersonasKey(avatarId, scope)
    editPrefs {
        putString(key, RoleplayPersonaCodec.encode(state))
    }
}

private fun Prefs.roleplayPersonasKey(avatarId: UUID, resolvedGridScope: String): String = "${Prefs.KEY_ROLEPLAY_PERSONAS_PREFIX}${resolvedGridScope}_$avatarId"

private fun Prefs.hudTapMacrosKey(avatarId: UUID, resolvedGridScope: String): String = "${Prefs.KEY_HUD_TAP_MACROS_PREFIX}${resolvedGridScope}_$avatarId"

/** Whether the optional floating bottom HUD tap macro strip is expanded on the world viewport. */
var Prefs.hudMacroStripVisible: Boolean
    get() = sp.getBoolean("hud_macro_strip_visible", true)
    set(v) = editPrefs { putBoolean("hud_macro_strip_visible", v) }

/** Persist incoming/outgoing local chat, IMs, and group messages to app-private chat logs. */
var Prefs.chatLogsEnabled: Boolean
    get() = sp.getBoolean("chat_logs_enabled", true)
    set(v) = editPrefs { putBoolean("chat_logs_enabled", v) }

/** Merge recent Second Life server-side 1-to-1 direct messages into session memory (independent of [chatLogsEnabled]). */
var Prefs.serverDmHistorySyncEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_SERVER_DM_HISTORY_SYNC_ENABLED, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SERVER_DM_HISTORY_SYNC_ENABLED, v) }

/**
 * User-pinned target BCP-47 language code for on-device chat translation, or `null` when
 * following the active per-app language automatically.
 */
val Prefs.chatTranslationTargetLanguageOverride: String?
    get() = app.linkpoint.core.chat.SupportedTranslationLanguages.normalizeCode(
        sp.getString(Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG, null),
    )

/** Whether on-device chat translation follows the active per-app language instead of a pinned target. */
val Prefs.isChatTranslationFollowingAppLanguage: Boolean
    get() = chatTranslationTargetLanguageOverride == null

/** Clears any pinned chat translation target override so translation follows the active app language. */
fun Prefs.clearChatTranslationTargetLanguageOverride() {
    editPrefs { remove(Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG) }
}

/**
 * Resolves the effective target BCP-47 language code for on-device chat translation:
 * returns the user-pinned override when present, otherwise resolves from the effective per-app
 * locale via [app.linkpoint.viewer.locale.AppLocaleController.resolveEffectiveLocale] (falling
 * back to `"en"` when the effective locale language is unsupported).
 */
fun Prefs.resolveChatTranslationTargetLanguage(contextOverride: Context? = null): String {
    chatTranslationTargetLanguageOverride?.let { return it }
    val effectiveLocale = (contextOverride ?: defaultContext)?.let { ctx ->
        ViewerDataHostBridge.resolveEffectiveLocale(ctx)
    } ?: run {
        val storedAppTag = ViewerDataHostBridge.readStoredLanguageTag(this)
        if (storedAppTag.isNotEmpty()) {
            ViewerDataHostBridge.languageTagToLocale(storedAppTag)
        } else {
            Locale.getDefault()
        }
    }
    return app.linkpoint.core.chat.SupportedTranslationLanguages.normalizeCode(effectiveLocale.language)
        ?: "en"
}

/** Target BCP-47 language code for on-device chat translation (follows active per-app locale or "en" when unset). */
var Prefs.chatTranslationTargetLanguage: String
    get() = resolveChatTranslationTargetLanguage()
    set(v) {
        val normalized = app.linkpoint.core.chat.SupportedTranslationLanguages.normalizeCode(v) ?: "en"
        editPrefs { putString(Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG, normalized) }
    }

/** Automatically translate incoming foreign-language local chat messages inline. */
var Prefs.chatTranslationLocalAuto: Boolean
    get() = sp.getBoolean("chat_translation_local_auto", false)
    set(v) = editPrefs { putBoolean("chat_translation_local_auto", v) }

/** Comma-separated conversation IDs (e.g. `im:<uuid>`, `group:<uuid>`) with auto-translate enabled, scoped per grid. */
var Prefs.chatTranslationAutoThreadIds: Set<String>
    get() = loadChatTranslationAutoThreadIds()
    set(v) = saveChatTranslationAutoThreadIds(v)

fun Prefs.loadChatTranslationAutoThreadIds(gridScope: String = activeGridCacheKey): Set<String> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_V2_PREFIX}$scope"
    if (sp.contains(canonicalKey)) {
        return decodeChatTranslationAutoThreadIds(sp.getString(canonicalKey, ""))
    }
    if (sp.contains(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY)) {
        val decoded = decodeChatTranslationAutoThreadIds(sp.getString(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY, ""))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, encodeChatTranslationAutoThreadIds(decoded))
            }
            remove(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY)
        }
        return decoded
    }
    return emptySet()
}

fun Prefs.saveChatTranslationAutoThreadIds(
    ids: Set<String>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_V2_PREFIX}$scope"
    val serialized = encodeChatTranslationAutoThreadIds(ids)
    editPrefs {
        putString(canonicalKey, serialized)
        if (sp.contains(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY)) {
            remove(Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_LEGACY)
        }
    }
}

private fun Prefs.decodeChatTranslationAutoThreadIds(raw: String?): Set<String> {
    val text = raw.orEmpty()
    if (text.isBlank()) return emptySet()
    return text.split(',').mapNotNull { it.trim().takeIf { id -> id.isNotEmpty() } }.toSet()
}

private fun Prefs.encodeChatTranslationAutoThreadIds(ids: Set<String>): String = ids
    .mapNotNull { it.trim().takeIf { id -> id.isNotEmpty() } }
    .sorted()
    .joinToString(",")

fun Prefs.loadGroupChatMuteRules(
    gridScope: String = activeGridCacheKey,
    nowMs: Long = System.currentTimeMillis(),
): Map<UUID, PersistedGroupSilence> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_GROUP_CHAT_MUTE_RULES_PREFIX}$scope"
    val raw = sp.getString(canonicalKey, null) ?: return emptyMap()
    val decoded = GroupChatSilenceCodec.decode(raw, nowMs = nowMs)
    val normalized = GroupChatSilenceCodec.encode(decoded, nowMs = nowMs)
    if (normalized != raw) {
        editPrefs {
            if (normalized.isEmpty()) {
                remove(canonicalKey)
            } else {
                putString(canonicalKey, normalized)
            }
        }
    }
    return decoded
}

fun Prefs.saveGroupChatMuteRules(
    rules: Map<UUID, PersistedGroupSilence>,
    gridScope: String = activeGridCacheKey,
    nowMs: Long = System.currentTimeMillis(),
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_GROUP_CHAT_MUTE_RULES_PREFIX}$scope"
    val v2Key = "${Prefs.KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX}$scope"
    val serialized = GroupChatSilenceCodec.encode(rules, nowMs = nowMs)
    editPrefs {
        if (serialized.isEmpty()) {
            remove(canonicalKey)
        } else {
            putString(canonicalKey, serialized)
        }
        // Invalidate v2 cache when legacy v1 rules are written directly so reload migrates cleanly.
        remove(v2Key)
    }
}

fun Prefs.loadGroupNotificationRules(
    gridScope: String = activeGridCacheKey,
    nowMs: Long = System.currentTimeMillis(),
): Map<UUID, GroupNotificationRule> {
    val scope = resolveGridScope(gridScope)
    val v2Key = "${Prefs.KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX}$scope"
    val rawV2 = sp.getString(v2Key, null)
    if (rawV2 != null) {
        val decoded = GroupNotificationRulesCodec.decode(rawV2, nowMs = nowMs)
        val normalized = GroupNotificationRulesCodec.encode(decoded, nowMs = nowMs)
        if (normalized != rawV2) {
            editPrefs {
                if (normalized.isEmpty()) {
                    remove(v2Key)
                } else {
                    putString(v2Key, normalized)
                }
            }
        }
        return decoded
    }
    val legacy = loadGroupChatMuteRules(gridScope = scope, nowMs = nowMs)
    if (legacy.isEmpty()) return emptyMap()
    val migrated = GroupNotificationRulesCodec.migrateFromLegacySilence(legacy, nowMs = nowMs)
    if (migrated.isNotEmpty()) {
        val serialized = GroupNotificationRulesCodec.encode(migrated, nowMs = nowMs)
        if (serialized.isNotEmpty()) {
            editPrefs {
                putString(v2Key, serialized)
            }
        }
    }
    return migrated
}

fun Prefs.saveGroupNotificationRules(
    rules: Map<UUID, GroupNotificationRule>,
    gridScope: String = activeGridCacheKey,
    nowMs: Long = System.currentTimeMillis(),
) {
    val scope = resolveGridScope(gridScope)
    val v2Key = "${Prefs.KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX}$scope"
    val legacyKey = "${Prefs.KEY_GROUP_CHAT_MUTE_RULES_PREFIX}$scope"
    val serializedV2 = GroupNotificationRulesCodec.encode(rules, nowMs = nowMs)
    val legacyProjection = LinkedHashMap<UUID, PersistedGroupSilence>()
    for ((groupId, rule) in rules) {
        val legacy = rule.toLegacySilenceOrNull(nowMs)
        if (legacy != null) {
            legacyProjection[groupId] = legacy
        }
    }
    val serializedLegacy = GroupChatSilenceCodec.encode(legacyProjection, nowMs = nowMs)
    editPrefs {
        if (serializedV2.isEmpty()) {
            remove(v2Key)
        } else {
            putString(v2Key, serializedV2)
        }
        if (serializedLegacy.isEmpty()) {
            remove(legacyKey)
        } else {
            putString(legacyKey, serializedLegacy)
        }
    }
}

/** Require an unmetered Wi-Fi connection before automatically downloading ~30 MB ML Kit language packs. */
var Prefs.chatTranslationWifiOnly: Boolean
    get() = sp.getBoolean("chat_translation_wifi_only", true)
    set(v) = editPrefs { putBoolean("chat_translation_wifi_only", v) }

/** Enable on-device catch-up digests for unread IM/Group bursts and retained post-disconnect threads. */
var Prefs.chatAiDigestEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AI_DIGEST_ENABLED, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AI_DIGEST_ENABLED, v) }

/** Enable contextual on-device smart-reply chips in Composer and notification direct reply. */
var Prefs.chatAiSmartReplyEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AI_SMART_REPLY_ENABLED, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AI_SMART_REPLY_ENABLED, v) }

/** When true, tapping a smart-reply chip sends immediately; when false, populates the draft. */
var Prefs.chatAiSmartReplyAutoSend: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AI_SMART_REPLY_AUTO_SEND, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AI_SMART_REPLY_AUTO_SEND, v) }

/** Minimum unread messages in an IM or group thread before showing a catch-up digest card. */
var Prefs.chatAiDigestUnreadThreshold: Int
    get() = sp.getInt(
        Prefs.KEY_CHAT_AI_DIGEST_UNREAD_THRESHOLD,
        app.linkpoint.core.chat.UnreadSliceCapture.DEFAULT_UNREAD_THRESHOLD,
    ).coerceIn(
        app.linkpoint.core.chat.UnreadSliceCapture.MIN_UNREAD_THRESHOLD,
        app.linkpoint.core.chat.UnreadSliceCapture.MAX_UNREAD_THRESHOLD,
    )
    set(v) {
        val clamped = v.coerceIn(
            app.linkpoint.core.chat.UnreadSliceCapture.MIN_UNREAD_THRESHOLD,
            app.linkpoint.core.chat.UnreadSliceCapture.MAX_UNREAD_THRESHOLD,
        )
        editPrefs { putInt(Prefs.KEY_CHAT_AI_DIGEST_UNREAD_THRESHOLD, clamped) }
    }

/** Require an unmetered Wi-Fi connection before requesting optional on-device AICore model downloads. */
var Prefs.chatAiWifiOnly: Boolean
    get() = sp.getBoolean(Prefs.KEY_CHAT_AI_WIFI_ONLY, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_CHAT_AI_WIFI_ONLY, v) }

/** Thread keys (e.g. `im_<uuid>`, `group_<uuid>`) where the user opted out of on-device AI assistance, scoped per grid. */
var Prefs.chatAiOptOutThreadIds: Set<String>
    get() = loadChatAiOptOutThreadIds()
    set(v) = saveChatAiOptOutThreadIds(v)

fun Prefs.loadChatAiOptOutThreadIds(gridScope: String = activeGridCacheKey): Set<String> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$scope"
    return decodeChatTranslationAutoThreadIds(sp.getString(canonicalKey, ""))
}

fun Prefs.saveChatAiOptOutThreadIds(
    ids: Set<String>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$scope"
    val serialized = encodeChatTranslationAutoThreadIds(ids)
    editPrefs {
        if (serialized.isEmpty()) {
            remove(canonicalKey)
        } else {
            putString(canonicalKey, serialized)
        }
    }
}

/** Resident display name presentation format (`display_only`, `display_and_username`, `legacy_only`). */
var Prefs.displayNameFormat: app.linkpoint.core.model.DisplayNameFormat
    get() = app.linkpoint.core.model.DisplayNameFormat.fromKey(
        sp.getString("display_name_format", app.linkpoint.core.model.DisplayNameFormat.DEFAULT.key),
    )
    set(v) = editPrefs { putString("display_name_format", v.key) }
