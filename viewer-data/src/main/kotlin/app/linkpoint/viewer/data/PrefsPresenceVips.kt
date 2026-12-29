package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import java.util.Locale
import java.util.UUID

// Presence/away/busy messages, AO/blacklist/media filter, saved accounts, outfits, VIPs, and landmarks.

private fun Prefs.localizedDefaultString(
    key: ViewerDataStringKey,
    fallback: String,
    contextOverride: Context? = null,
): String {
    val ctx = contextOverride ?: defaultContext ?: return fallback
    val wrapped = ViewerDataHostBridge.wrapLocalizedContext(ctx)
    return runCatching { ViewerDataHostBridge.getString(wrapped, key) }.getOrDefault(fallback)
}

private fun Prefs.readPresenceMessage(
    key: String,
    defaultKey: ViewerDataStringKey,
    fallback: String,
    contextOverride: Context? = null,
): String {
    val stored = sp.getString(key, null)
    if (!stored.isNullOrBlank()) return stored
    return localizedDefaultString(defaultKey, fallback, contextOverride)
}

private fun Prefs.writePresenceMessage(
    key: String,
    value: String,
    defaultKey: ViewerDataStringKey,
    fallback: String,
) {
    val trimmed = value.take(500)
    val localizedDefault = localizedDefaultString(defaultKey, fallback)
    editPrefs {
        if (trimmed.isBlank() || (!sp.contains(key) && trimmed == localizedDefault)) {
            remove(key)
        } else {
            putString(key, trimmed)
        }
    }
}

/** Custom Away IM auto-response text. */
var Prefs.awayMessage: String
    get() = readPresenceMessage(
        key = "presence_away_message",
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AWAY_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AWAY_MESSAGE,
    )
    set(v) = writePresenceMessage(
        key = "presence_away_message",
        value = v,
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AWAY_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AWAY_MESSAGE,
    )

/** Custom Busy (Do Not Disturb) IM auto-response text. */
var Prefs.busyMessage: String
    get() = readPresenceMessage(
        key = "presence_busy_message",
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_BUSY_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_BUSY_MESSAGE,
    )
    set(v) = writePresenceMessage(
        key = "presence_busy_message",
        value = v,
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_BUSY_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_BUSY_MESSAGE,
    )

/** Automatically decline teleport offers while in Busy mode. */
var Prefs.busyAutoDeclineTp: Boolean
    get() = sp.getBoolean("presence_busy_auto_decline_tp", true)
    set(v) = editPrefs { putBoolean("presence_busy_auto_decline_tp", v) }

/** Automatically accept live incoming teleport lures from friends. */
var Prefs.autoAcceptFriendTp: Boolean
    get() = sp.getBoolean("presence_auto_accept_friend_tp", false)
    set(v) = editPrefs { putBoolean("presence_auto_accept_friend_tp", v) }

/** Exempt friends from Busy auto-decline of incoming teleport lures. */
var Prefs.busyExemptFriendsFromTpDecline: Boolean
    get() = sp.getBoolean("presence_busy_exempt_friends_tp_decline", false)
    set(v) = editPrefs { putBoolean("presence_busy_exempt_friends_tp_decline", v) }

/** Automatically decline live inventory offers while in Busy mode. */
var Prefs.busyAutoDeclineInventory: Boolean
    get() = sp.getBoolean("presence_busy_auto_decline_inventory", true)
    set(v) = editPrefs { putBoolean("presence_busy_auto_decline_inventory", v) }

/** Inactivity timeout in seconds before automatically entering Away (0 disables auto-away). */
var Prefs.autoAwayTimeoutSeconds: Int
    get() = sp.getInt(
        "presence_auto_away_timeout_seconds",
        app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_AWAY_TIMEOUT_SECONDS,
    ).coerceIn(0, app.linkpoint.core.tools.PresenceConfig.MAX_AUTO_AWAY_TIMEOUT_SECONDS)
    set(v) = editPrefs {
        putInt(
            "presence_auto_away_timeout_seconds",
            v.coerceIn(0, app.linkpoint.core.tools.PresenceConfig.MAX_AUTO_AWAY_TIMEOUT_SECONDS),
        )
    }

/** Automatically enter Away when the app moves to the background while Online. */
var Prefs.autoAwayOnBackground: Boolean
    get() = sp.getBoolean("presence_auto_away_on_background", false)
    set(v) = editPrefs { putBoolean("presence_auto_away_on_background", v) }

/** Opt-in: sync Android Do Not Disturb / Focus mode to Second Life Busy presence. */
var Prefs.syncAndroidDndToBusy: Boolean
    get() = sp.getBoolean("presence_sync_android_dnd_to_busy", false)
    set(v) = editPrefs { putBoolean("presence_sync_android_dnd_to_busy", v) }

/** Skip sending Busy IM auto-replies to starred/VIP friends. */
var Prefs.vipFriendsSkipAutoReply: Boolean
    get() = sp.getBoolean("presence_vip_friends_skip_auto_reply", false)
    set(v) = editPrefs { putBoolean("presence_vip_friends_skip_auto_reply", v) }

/** Send standalone IM auto-responses while remaining Online. */
var Prefs.autoResponseEnabled: Boolean
    get() = sp.getBoolean("presence_auto_response_enabled", false)
    set(v) = editPrefs { putBoolean("presence_auto_response_enabled", v) }

/** Custom standalone IM auto-response text. */
var Prefs.autoResponseMessage: String
    get() = readPresenceMessage(
        key = "presence_auto_response_message",
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MESSAGE,
    )
    set(v) = writePresenceMessage(
        key = "presence_auto_response_message",
        value = v,
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MESSAGE,
    )

/** Send IM auto-responses to non-friends while Online. */
var Prefs.autoResponseNonFriendsEnabled: Boolean
    get() = sp.getBoolean("presence_auto_response_non_friends_enabled", false)
    set(v) = editPrefs { putBoolean("presence_auto_response_non_friends_enabled", v) }

/** Custom non-friend IM auto-response text. */
var Prefs.autoResponseNonFriendsMessage: String
    get() = readPresenceMessage(
        key = "presence_auto_response_non_friends_message",
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
    )
    set(v) = writePresenceMessage(
        key = "presence_auto_response_non_friends_message",
        value = v,
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
    )

/** Send IM auto-responses to muted residents while keeping their messages suppressed. */
var Prefs.autoResponseMutedEnabled: Boolean
    get() = sp.getBoolean("presence_auto_response_muted_enabled", false)
    set(v) = editPrefs { putBoolean("presence_auto_response_muted_enabled", v) }

/** Custom muted resident IM auto-response text. */
var Prefs.autoResponseMutedMessage: String
    get() = readPresenceMessage(
        key = "presence_auto_response_muted_message",
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
    )
    set(v) = writePresenceMessage(
        key = "presence_auto_response_muted_message",
        value = v,
        defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
        fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
    )

/** Resolves [awayMessage] using [context] for localized default fallback when uncustomized. */
fun Prefs.awayMessage(context: Context): String = readPresenceMessage(
    key = "presence_away_message",
    defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AWAY_MESSAGE,
    fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AWAY_MESSAGE,
    contextOverride = context,
)

/** Resolves [busyMessage] using [context] for localized default fallback when uncustomized. */
fun Prefs.busyMessage(context: Context): String = readPresenceMessage(
    key = "presence_busy_message",
    defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_BUSY_MESSAGE,
    fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_BUSY_MESSAGE,
    contextOverride = context,
)

/** Resolves [autoResponseMessage] using [context] for localized default fallback when uncustomized. */
fun Prefs.autoResponseMessage(context: Context): String = readPresenceMessage(
    key = "presence_auto_response_message",
    defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MESSAGE,
    fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MESSAGE,
    contextOverride = context,
)

/** Resolves [autoResponseNonFriendsMessage] using [context] for localized default fallback when uncustomized. */
fun Prefs.autoResponseNonFriendsMessage(context: Context): String = readPresenceMessage(
    key = "presence_auto_response_non_friends_message",
    defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
    fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
    contextOverride = context,
)

/** Resolves [autoResponseMutedMessage] using [context] for localized default fallback when uncustomized. */
fun Prefs.autoResponseMutedMessage(context: Context): String = readPresenceMessage(
    key = "presence_auto_response_muted_message",
    defaultKey = ViewerDataStringKey.SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
    fallback = app.linkpoint.core.tools.PresenceConfig.DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
    contextOverride = context,
)

/** Per-account client-side Animation Overrider (AO) sets & toggle. */
fun Prefs.loadAoProfile(
    accountKey: String,
    legacyAccountKey: String? = null,
): app.linkpoint.core.tools.AoProfile {
    val canonicalKey = "ao_profile_${ChatLogStore.sanitizeKey(accountKey)}"
    if (sp.contains(canonicalKey)) {
        return app.linkpoint.core.tools.AoCodec.decode(sp.getString(canonicalKey, null))
    }
    if (!legacyAccountKey.isNullOrBlank()) {
        val legacyKey = "ao_profile_${ChatLogStore.sanitizeKey(legacyAccountKey)}"
        if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
            val raw = sp.getString(legacyKey, null)
            editPrefs {
                if (raw != null) putString(canonicalKey, raw)
                remove(legacyKey)
            }
            return app.linkpoint.core.tools.AoCodec.decode(raw)
        }
    }
    return app.linkpoint.core.tools.AoCodec.decode(null)
}

fun Prefs.saveAoProfile(
    accountKey: String,
    profile: app.linkpoint.core.tools.AoProfile,
    legacyAccountKey: String? = null,
) {
    val canonicalKey = "ao_profile_${ChatLogStore.sanitizeKey(accountKey)}"
    val legacyKey = legacyAccountKey?.takeIf { it.isNotBlank() }?.let { "ao_profile_${ChatLogStore.sanitizeKey(it)}" }
    editPrefs {
        putString(canonicalKey, app.linkpoint.core.tools.AoCodec.encode(profile))
        if (legacyKey != null && legacyKey != canonicalKey && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

/** Per-account/grid permanent Asset Blacklist entries (objects, avatars, textures, sounds). */
fun Prefs.loadAssetBlacklist(
    accountKey: String,
    legacyAccountKey: String? = null,
): List<app.linkpoint.core.scene.AssetBlacklistEntry> {
    val canonicalScope = ChatLogStore.sanitizeKey(accountKey)
    val canonicalKey = "asset_blacklist_v1_$canonicalScope"
    val legacyScope = legacyAccountKey?.takeIf { it.isNotBlank() }?.let { ChatLogStore.sanitizeKey(it) }
    val legacyKey = legacyScope?.takeIf { it != canonicalScope }?.let { "asset_blacklist_v1_$it" }
    if (blobStore.isFileBacked) {
        val stored = blobStore.read(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope)
        if (stored != null) {
            if (sp.contains(canonicalKey) || (legacyKey != null && sp.contains(legacyKey))) {
                editPrefs {
                    remove(canonicalKey)
                    if (legacyKey != null) remove(legacyKey)
                }
            }
            return app.linkpoint.core.scene.AssetBlacklistCodec.decode(stored)
        }
        if (legacyScope != null && legacyScope != canonicalScope) {
            val legacyBlob = blobStore.read(PrefsBlobNamespace.ASSET_BLACKLIST, legacyScope)
            if (legacyBlob != null) {
                if (blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope, legacyBlob)) {
                    val _ = blobStore.delete(PrefsBlobNamespace.ASSET_BLACKLIST, legacyScope)
                }
                if (sp.contains(canonicalKey) || (legacyKey != null && sp.contains(legacyKey))) {
                    editPrefs {
                        remove(canonicalKey)
                        if (legacyKey != null) remove(legacyKey)
                    }
                }
                return app.linkpoint.core.scene.AssetBlacklistCodec.decode(legacyBlob)
            }
        }
        if (sp.contains(canonicalKey)) {
            val raw = sp.getString(canonicalKey, null)
            if (raw != null && blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope, raw)) {
                editPrefs {
                    remove(canonicalKey)
                    if (legacyKey != null && sp.contains(legacyKey)) remove(legacyKey)
                }
            }
            return app.linkpoint.core.scene.AssetBlacklistCodec.decode(raw)
        }
        if (legacyKey != null && sp.contains(legacyKey)) {
            val raw = sp.getString(legacyKey, null)
            if (raw != null && blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope, raw)) {
                editPrefs {
                    remove(legacyKey)
                }
            }
            return app.linkpoint.core.scene.AssetBlacklistCodec.decode(raw)
        }
        return emptyList()
    }
    if (sp.contains(canonicalKey)) {
        return app.linkpoint.core.scene.AssetBlacklistCodec.decode(sp.getString(canonicalKey, null))
    }
    if (legacyKey != null && sp.contains(legacyKey)) {
        val raw = sp.getString(legacyKey, null)
        editPrefs {
            if (raw != null) putString(canonicalKey, raw)
            remove(legacyKey)
        }
        return app.linkpoint.core.scene.AssetBlacklistCodec.decode(raw)
    }
    return emptyList()
}

fun Prefs.saveAssetBlacklist(
    accountKey: String,
    entries: List<app.linkpoint.core.scene.AssetBlacklistEntry>,
    legacyAccountKey: String? = null,
) {
    val canonicalScope = ChatLogStore.sanitizeKey(accountKey)
    val canonicalKey = "asset_blacklist_v1_$canonicalScope"
    val legacyScope = legacyAccountKey?.takeIf { it.isNotBlank() }?.let { ChatLogStore.sanitizeKey(it) }
    val legacyKey = legacyScope?.takeIf { it != canonicalScope }?.let { "asset_blacklist_v1_$it" }
    val encoded = app.linkpoint.core.scene.AssetBlacklistCodec.encode(entries)
    if (blobStore.isFileBacked) {
        if (blobStore.write(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope, encoded)) {
            if (legacyScope != null && legacyScope != canonicalScope) {
                val _ = blobStore.delete(PrefsBlobNamespace.ASSET_BLACKLIST, legacyScope)
            }
            if (sp.contains(canonicalKey) || (legacyKey != null && sp.contains(legacyKey))) {
                editPrefs {
                    remove(canonicalKey)
                    if (legacyKey != null) remove(legacyKey)
                }
            }
        }
        return
    }
    editPrefs {
        putString(canonicalKey, encoded)
        if (legacyKey != null && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

/** Per-account/grid persistent media domain filter allowlist and blocklist. */
fun Prefs.loadMediaFilterRules(
    accountKey: String,
    legacyAccountKey: String? = null,
): app.linkpoint.core.audio.MediaFilterRules {
    val canonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(accountKey)}"
    if (sp.contains(canonicalKey)) {
        return app.linkpoint.core.audio.MediaFilterRulesCodec.decode(sp.getString(canonicalKey, null))
    }
    if (!legacyAccountKey.isNullOrBlank()) {
        val legacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(legacyAccountKey)}"
        if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
            val raw = sp.getString(legacyKey, null)
            editPrefs {
                if (raw != null) putString(canonicalKey, raw)
                remove(legacyKey)
            }
            return app.linkpoint.core.audio.MediaFilterRulesCodec.decode(raw)
        }
    }
    return app.linkpoint.core.audio.MediaFilterRules.EMPTY
}

fun Prefs.saveMediaFilterRules(
    accountKey: String,
    rules: app.linkpoint.core.audio.MediaFilterRules,
    legacyAccountKey: String? = null,
) {
    val canonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(accountKey)}"
    val legacyKey = legacyAccountKey?.takeIf { it.isNotBlank() }?.let { "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(it)}" }
    editPrefs {
        putString(canonicalKey, app.linkpoint.core.audio.MediaFilterRulesCodec.encode(rules))
        if (legacyKey != null && legacyKey != canonicalKey && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

/** Saved account metadata list for Linkpoint's one-tap Alt Switcher (passwords stay in SecretStore). */
fun Prefs.loadSavedAccounts(): List<SavedAccountProfile> = SavedAccountCodec.decode(sp.getString("saved_account_profiles", null))

fun Prefs.upsertSavedAccount(profile: SavedAccountProfile): List<SavedAccountProfile> {
    val id = profile.normalizedIdentity()
    val updated = (loadSavedAccounts().filterNot { it.normalizedIdentity() == id } + profile)
        .sortedByDescending { it.lastLoginMs }
        .take(16)
    editPrefs { putString("saved_account_profiles", SavedAccountCodec.encode(updated)) }
    return updated
}

fun Prefs.removeSavedAccount(gridKey: String, residentName: String): List<SavedAccountProfile> = synchronized(blobMigrationLock) {
    val targetId = SavedAccountProfile(gridKey, gridKey, residentName).normalizedIdentity()
    val updated = loadSavedAccounts().filterNot { it.normalizedIdentity() == targetId }
    val favKey = cachedFavoritesStorageKey(gridKey, residentName)
    val legacyFavKey = legacyCachedFavoritesStorageKey(gridKey, residentName)
    val pinnedOutfitsKey = pinnedOutfitsStorageKey(gridKey, residentName)
    val protectedFoldersKey = protectedFoldersStorageKey(gridKey, residentName)
    val vipFriendsKey = vipFriendsStorageKey(gridKey, residentName)
    val lastLogoffKey = lastLogoffEpochSecStorageKey(gridKey, residentName)
    val contactSetsKey = contactSetsStorageKey(gridKey, residentName)
    val recentPeopleKey = recentPeopleStorageKey(gridKey, residentName)
    val outfitMetadataKey = outfitMetadataStorageKey(gridKey, residentName)
    val favoriteLandmarkOrderKey = favoriteLandmarkOrderStorageKey(gridKey, residentName)
    val spendGuardrailsKey = lindenSpendGuardrailsStorageKey(gridKey, residentName)
    val aoProfileKey = aoProfileStorageKey(gridKey, residentName)
    val legacyAoProfileKey = legacyAoProfileStorageKey(gridKey, residentName)
    val assetBlacklistKey = assetBlacklistStorageKey(gridKey, residentName)
    val legacyAssetBlacklistKey = legacyAssetBlacklistStorageKey(gridKey, residentName)
    val mediaFilterKey = mediaFilterStorageKey(gridKey, residentName)
    val legacyMediaFilterKey = legacyMediaFilterStorageKey(gridKey, residentName)
    if (blobStore.isFileBacked) {
        val cleanGrid = gridKey.trim().lowercase(Locale.US)
        val cleanName = residentName.trim()
        if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
            val canonicalScope = ChatLogStore.sanitizeKey(canonicalAccountScope(cleanGrid, cleanName))
            val legacyScope = ChatLogStore.sanitizeKey("${cleanGrid}_$cleanName")
            val _ = blobStore.delete(PrefsBlobNamespace.ASSET_BLACKLIST, canonicalScope)
            val _ = blobStore.delete(PrefsBlobNamespace.CONTACT_SETS, canonicalScope)
            if (legacyScope != canonicalScope) {
                val _ = blobStore.delete(PrefsBlobNamespace.ASSET_BLACKLIST, legacyScope)
                val _ = blobStore.delete(PrefsBlobNamespace.CONTACT_SETS, legacyScope)
            }
        }
    }
    editPrefs {
        putString("saved_account_profiles", SavedAccountCodec.encode(updated))
        if (favKey != null) {
            remove(favKey)
        }
        if (legacyFavKey != null && legacyFavKey != favKey) {
            remove(legacyFavKey)
        }
        if (pinnedOutfitsKey != null) {
            remove(pinnedOutfitsKey)
        }
        if (protectedFoldersKey != null) {
            remove(protectedFoldersKey)
        }
        if (vipFriendsKey != null) {
            remove(vipFriendsKey)
        }
        if (lastLogoffKey != null) {
            remove(lastLogoffKey)
        }
        if (contactSetsKey != null) {
            remove(contactSetsKey)
        }
        if (recentPeopleKey != null) {
            remove(recentPeopleKey)
        }
        if (outfitMetadataKey != null) {
            remove(outfitMetadataKey)
        }
        if (favoriteLandmarkOrderKey != null) {
            remove(favoriteLandmarkOrderKey)
        }
        if (spendGuardrailsKey != null) {
            remove(spendGuardrailsKey)
        }
        if (aoProfileKey != null) {
            remove(aoProfileKey)
        }
        if (legacyAoProfileKey != null && legacyAoProfileKey != aoProfileKey) {
            remove(legacyAoProfileKey)
        }
        if (assetBlacklistKey != null) {
            remove(assetBlacklistKey)
        }
        if (legacyAssetBlacklistKey != null && legacyAssetBlacklistKey != assetBlacklistKey) {
            remove(legacyAssetBlacklistKey)
        }
        if (mediaFilterKey != null) {
            remove(mediaFilterKey)
        }
        if (legacyMediaFilterKey != null && legacyMediaFilterKey != mediaFilterKey) {
            remove(legacyMediaFilterKey)
        }
    }
    updated
}

private fun Prefs.aoProfileStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "ao_profile_${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.legacyAoProfileStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    return "ao_profile_${ChatLogStore.sanitizeKey("${cleanGrid}_$cleanName")}"
}

private fun Prefs.assetBlacklistStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "asset_blacklist_v1_${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.legacyAssetBlacklistStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    return "asset_blacklist_v1_${ChatLogStore.sanitizeKey("${cleanGrid}_$cleanName")}"
}

private fun Prefs.mediaFilterStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.legacyMediaFilterStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    return "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey("${cleanGrid}_$cleanName")}"
}

private fun Prefs.lindenSpendGuardrailsStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.ROOT)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$scope"
}

private fun Prefs.pinnedOutfitsStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_OUTFIT_PINNED_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.protectedFoldersStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.vipFriendsStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.lastLogoffEpochSecStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

private fun Prefs.outfitMetadataStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_OUTFIT_METADATA_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

/** Per-account pinned favorite outfit folder UUIDs. */
fun Prefs.loadPinnedOutfitIds(accountScope: String): Set<UUID> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptySet()
    val raw = sp.getString("${Prefs.KEY_OUTFIT_PINNED_PREFIX}$safeScope", null).orEmpty()
    if (raw.isBlank()) return emptySet()
    return raw.split(',')
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { token -> runCatching { UUID.fromString(token) }.getOrNull() }
        .filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
        .toCollection(LinkedHashSet())
}

fun Prefs.savePinnedOutfitIds(
    accountScope: String,
    ids: Set<UUID>,
) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_OUTFIT_PINNED_PREFIX}$safeScope"
    val cleaned = ids.filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(key)
        } else {
            putString(key, cleaned.joinToString(",") { it.toString() })
        }
    }
}

fun Prefs.clearPinnedOutfitIds(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    editPrefs { remove("${Prefs.KEY_OUTFIT_PINNED_PREFIX}$safeScope") }
}

/** Per-account user-protected inventory folder UUIDs. */
fun Prefs.loadProtectedFolderIds(accountScope: String): Set<UUID> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptySet()
    val raw = sp.getString("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}$safeScope", null).orEmpty()
    if (raw.isBlank()) return emptySet()
    return raw.split(',')
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { token -> runCatching { UUID.fromString(token) }.getOrNull() }
        .filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
        .toCollection(LinkedHashSet())
}

fun Prefs.saveProtectedFolderIds(
    accountScope: String,
    ids: Set<UUID>,
) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}$safeScope"
    val cleaned = ids.filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(key)
        } else {
            putString(key, cleaned.joinToString(",") { it.toString() })
        }
    }
}

fun Prefs.clearProtectedFolderIds(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    editPrefs { remove("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}$safeScope") }
}

private fun Prefs.contactSetsStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_CONTACT_SETS_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

/** Per-account Contact Sets store (named sets, colors, presence alert flags, and private aliases). */
fun Prefs.loadContactSets(accountScope: String): ContactSetState {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return ContactSetState.EMPTY
    val key = "${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$safeScope"
    if (blobStore.isFileBacked) {
        val stored = blobStore.read(PrefsBlobNamespace.CONTACT_SETS, safeScope)
        if (stored != null) {
            if (sp.contains(key)) {
                editPrefs { remove(key) }
            }
            return ContactSets.decode(stored)
        }
        if (sp.contains(key)) {
            val raw = sp.getString(key, null)
            if (raw != null && blobStore.write(PrefsBlobNamespace.CONTACT_SETS, safeScope, raw)) {
                editPrefs { remove(key) }
            }
            return ContactSets.decode(raw)
        }
        return ContactSetState.EMPTY
    }
    return ContactSets.decode(sp.getString(key, null))
}

fun Prefs.saveContactSets(
    accountScope: String,
    state: ContactSetState,
) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_CONTACT_SETS_V1_PREFIX}$safeScope"
    if (blobStore.isFileBacked) {
        if (state.isEmpty) {
            val _ = blobStore.delete(PrefsBlobNamespace.CONTACT_SETS, safeScope)
            if (sp.contains(key)) {
                editPrefs { remove(key) }
            }
        } else {
            val encoded = ContactSets.encode(state)
            if (blobStore.write(PrefsBlobNamespace.CONTACT_SETS, safeScope, encoded) && sp.contains(key)) {
                editPrefs { remove(key) }
            }
        }
        return
    }
    editPrefs {
        if (state.isEmpty) {
            remove(key)
        } else {
            putString(key, ContactSets.encode(state))
        }
    }
}

/** Per-account Unix epoch second when the previous session ended, or null if none recorded. */
fun Prefs.getLastLogoffEpochSec(accountScope: String): Long? {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return null
    val key = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}$safeScope"
    if (!sp.contains(key)) return null
    return sp.getLong(key, 0L).takeIf { it > 0L }
}

/** Persists the Unix epoch second when [accountScope] logged off or disconnected without reconnect. */
fun Prefs.setLastLogoffEpochSec(accountScope: String, epochSec: Long) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX}$safeScope"
    editPrefs {
        if (epochSec > 0L) {
            putLong(key, epochSec)
        } else {
            remove(key)
        }
    }
}

/** Per-account starred/VIP friend UUIDs allowed to break through Do Not Disturb. */
fun Prefs.loadVipFriendIds(accountScope: String): Set<UUID> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptySet()
    val raw = sp.getString("${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}$safeScope", null).orEmpty()
    if (raw.isBlank()) return emptySet()
    return raw.split(',')
        .mapNotNull { token -> runCatching { UUID.fromString(token.trim()) }.getOrNull() }
        .filterTo(LinkedHashSet()) { it != app.linkpoint.core.net.Messages.NULL_UUID }
}

fun Prefs.saveVipFriendIds(accountScope: String, ids: Set<UUID>) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}$safeScope"
    val cleaned = ids.filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(key)
        } else {
            putString(key, cleaned.joinToString(",") { it.toString() })
        }
    }
}

private fun Prefs.recentPeopleStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}${ChatLogStore.sanitizeKey(scope)}"
}

/** Per-account bounded snapshot of recently encountered residents (capped at 200 entries). */
fun Prefs.loadRecentPeople(accountScope: String): List<app.linkpoint.core.RecentPerson> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptyList()
    return app.linkpoint.core.RecentPeopleCodec.decode(
        sp.getString("${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}$safeScope", null),
    )
}

fun Prefs.saveRecentPeople(
    accountScope: String,
    entries: List<app.linkpoint.core.RecentPerson>,
) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}$safeScope"
    editPrefs {
        if (entries.isEmpty()) {
            remove(key)
        } else {
            putString(key, app.linkpoint.core.RecentPeopleCodec.encode(entries))
        }
    }
}

fun Prefs.clearRecentPeople(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    editPrefs { remove("${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}$safeScope") }
}

/** Per-account cached outfit metadata index for offline lookbook browsing. */
fun Prefs.loadCachedOutfitMetadata(accountScope: String): List<CachedOutfitMetadata> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptyList()
    return CachedOutfitMetadataCodec.decode(sp.getString("${Prefs.KEY_OUTFIT_METADATA_PREFIX}$safeScope", null))
}

fun Prefs.saveCachedOutfitMetadata(
    accountScope: String,
    entries: List<CachedOutfitMetadata>,
) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    val key = "${Prefs.KEY_OUTFIT_METADATA_PREFIX}$safeScope"
    val encoded = CachedOutfitMetadataCodec.encode(entries)
    editPrefs {
        if (encoded.isEmpty()) {
            remove(key)
        } else {
            putString(key, encoded)
        }
    }
}

fun Prefs.clearCachedOutfitMetadata(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return
    editPrefs { remove("${Prefs.KEY_OUTFIT_METADATA_PREFIX}$safeScope") }
}

private fun Prefs.cachedFavoritesStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "cached_favorites_$scope"
}

private fun Prefs.legacyCachedFavoritesStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val safeGrid = ChatLogStore.sanitizeKey(cleanGrid)
    val accountHash = AccountKey.of(cleanGrid, cleanName)
    return "cached_favorites_${safeGrid}_$accountHash"
}

/** Per-account cached favorite landmarks resolved during connected sessions for LoginScreen. */
fun Prefs.loadCachedFavoriteLandmarks(gridKey: String, residentName: String): List<CachedFavoriteLandmark> {
    val key = cachedFavoritesStorageKey(gridKey, residentName) ?: return emptyList()
    if (sp.contains(key)) {
        return CachedFavoriteLandmarkCodec.decode(sp.getString(key, null))
    }
    val legacyKey = legacyCachedFavoritesStorageKey(gridKey, residentName)
    if (legacyKey != null && legacyKey != key && sp.contains(legacyKey)) {
        val raw = sp.getString(legacyKey, null)
        editPrefs {
            if (raw != null) putString(key, raw)
            remove(legacyKey)
        }
        return CachedFavoriteLandmarkCodec.decode(raw)
    }
    return emptyList()
}

fun Prefs.saveCachedFavoriteLandmarks(
    gridKey: String,
    residentName: String,
    landmarks: List<CachedFavoriteLandmark>,
) {
    val key = cachedFavoritesStorageKey(gridKey, residentName) ?: return
    val legacyKey = legacyCachedFavoritesStorageKey(gridKey, residentName)
    val encoded = CachedFavoriteLandmarkCodec.encode(landmarks)
    editPrefs {
        if (encoded.isEmpty()) {
            remove(key)
        } else {
            putString(key, encoded)
        }
        if (legacyKey != null && legacyKey != key && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

fun Prefs.clearCachedFavoriteLandmarks(gridKey: String, residentName: String) {
    val key = cachedFavoritesStorageKey(gridKey, residentName) ?: return
    val legacyKey = legacyCachedFavoritesStorageKey(gridKey, residentName)
    editPrefs {
        remove(key)
        if (legacyKey != null && legacyKey != key) {
            remove(legacyKey)
        }
    }
}

private fun Prefs.favoriteLandmarkOrderStorageKey(gridKey: String, residentName: String): String? {
    val cleanGrid = gridKey.trim().lowercase(Locale.US)
    val cleanName = residentName.trim()
    if (cleanGrid.isEmpty() || cleanName.isEmpty()) return null
    val scope = canonicalAccountScope(cleanGrid, cleanName)
    return "${Prefs.KEY_FAVORITES_ORDER_V1_PREFIX}$scope"
}

/** Load custom Favorites item UUID sequence scoped to avatar and grid. */
fun Prefs.loadFavoriteLandmarkOrder(gridKey: String, residentName: String): List<java.util.UUID> {
    val key = favoriteLandmarkOrderStorageKey(gridKey, residentName) ?: return emptyList()
    val raw = sp.getString(key, null)?.trim() ?: return emptyList()
    if (raw.isEmpty()) return emptyList()
    val result = ArrayList<java.util.UUID>()
    val seen = HashSet<java.util.UUID>()
    for (token in raw.split(',')) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) continue
        val uuid = runCatching { java.util.UUID.fromString(trimmed) }.getOrNull() ?: continue
        if (uuid == app.linkpoint.core.net.Messages.NULL_UUID) continue
        if (seen.add(uuid)) {
            result += uuid
        }
    }
    return result
}

/** Persist custom Favorites item UUID sequence scoped to avatar and grid. */
fun Prefs.saveFavoriteLandmarkOrder(
    gridKey: String,
    residentName: String,
    order: List<java.util.UUID>,
) {
    val key = favoriteLandmarkOrderStorageKey(gridKey, residentName) ?: return
    val distinct = order.distinct().filter { it != app.linkpoint.core.net.Messages.NULL_UUID }
    editPrefs {
        if (distinct.isEmpty()) {
            remove(key)
        } else {
            putString(key, distinct.joinToString(",") { it.toString() })
        }
    }
}
