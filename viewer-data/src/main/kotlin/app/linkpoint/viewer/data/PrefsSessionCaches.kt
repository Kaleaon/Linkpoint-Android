package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.CachedMuteList
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import java.util.Locale
import java.util.UUID

// Per-grid session cache persistence (mute list cache, grid session cache purge, and recent teleport history).

internal fun Prefs.loadCachedMuteListImpl(
    agentId: UUID,
    gridScope: String,
): CachedMuteList? {
    val scope = resolveGridScope(gridScope)
    val rawKey = "mute_raw_${scope}_$agentId"
    val crcKey = "mute_crc_${scope}_$agentId"
    if (blobStore.isFileBacked) {
        val blobScope = "${scope}_$agentId"
        val stored = blobStore.read(PrefsBlobNamespace.MUTE_LIST, blobScope)
        if (stored != null) {
            if (sp.contains(rawKey) || sp.contains(crcKey)) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
            }
            val decoded = CachedMuteListPayload.decode(stored) ?: return null
            if (decoded.raw.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES) {
                val _ = blobStore.delete(PrefsBlobNamespace.MUTE_LIST, blobScope)
                return null
            }
            return CachedMuteList(decoded.raw, decoded.crc and 0xFFFFFFFFL)
        }
        if (!sp.contains(rawKey) && !sp.contains(crcKey)) return null
        val raw = sp.getString(rawKey, "") ?: ""
        val crc = sp.getLong(crcKey, MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
        if (raw.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES) {
            editPrefs {
                remove(rawKey)
                remove(crcKey)
                if (sp.contains("last_mute_crc")) {
                    remove("last_mute_crc")
                }
            }
            return null
        }
        val encoded = CachedMuteListPayload.encode(raw, crc)
        if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, blobScope, encoded)) {
            editPrefs {
                remove(rawKey)
                remove(crcKey)
                if (sp.contains("last_mute_crc")) {
                    remove("last_mute_crc")
                }
            }
        }
        return CachedMuteList(raw, crc)
    }
    if (!sp.contains(rawKey) && !sp.contains(crcKey)) return null
    val raw = sp.getString(rawKey, "") ?: ""
    if (raw.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES) {
        editPrefs {
            remove(rawKey)
            remove(crcKey)
        }
        return null
    }
    val crc = sp.getLong(crcKey, MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
    return CachedMuteList(raw, crc)
}

internal fun Prefs.saveCachedMuteListImpl(
    agentId: UUID,
    rawText: String,
    crc: Long,
    gridScope: String,
) {
    val scope = resolveGridScope(gridScope)
    val rawKey = "mute_raw_${scope}_$agentId"
    val crcKey = "mute_crc_${scope}_$agentId"
    val u32 = crc and 0xFFFFFFFFL
    val oversized = rawText.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES
    if (blobStore.isFileBacked) {
        val blobScope = "${scope}_$agentId"
        if (oversized) {
            val _ = blobStore.delete(PrefsBlobNamespace.MUTE_LIST, blobScope)
            if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
            }
            return
        }
        val encoded = CachedMuteListPayload.encode(rawText, u32)
        if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, blobScope, encoded)) {
            if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
                editPrefs {
                    remove(rawKey)
                    remove(crcKey)
                    if (sp.contains("last_mute_crc")) {
                        remove("last_mute_crc")
                    }
                }
            }
        }
        return
    }
    if (oversized) {
        if (sp.contains(rawKey) || sp.contains(crcKey) || sp.contains("last_mute_crc")) {
            editPrefs {
                remove(rawKey)
                remove(crcKey)
                if (sp.contains("last_mute_crc")) {
                    remove("last_mute_crc")
                }
            }
        }
        return
    }
    editPrefs {
        putString(rawKey, rawText)
        putLong(crcKey, u32)
        if (sp.contains("last_mute_crc")) {
            remove("last_mute_crc")
        }
    }
}

internal fun Prefs.clearGridSessionCachesImpl(gridCacheKey: String) {
    synchronized(blobMigrationLock) {
        val customGrids = loadCustomGrids()
        val canonicalScope = resolveGridScope(gridCacheKey, customGrids)
        val rawLower = gridCacheKey.trim().lowercase(Locale.US)
        val scopes = buildSet {
            add(canonicalScope)
            if (rawLower.isNotEmpty()) {
                add(ChatLogStore.sanitizeKey(rawLower))
            }
            if (canonicalScope == Grid.LOCAL.key) {
                add(Grid.LEGACY_MOCK_KEY)
            }
            for (g in customGrids) {
                val gKey = g.key.trim().lowercase(Locale.US)
                if (GridCacheKey.fromGrid(g) == canonicalScope || gKey == rawLower) {
                    add(ChatLogStore.sanitizeKey(gKey))
                    add(GridCacheKey.fromIdentity(gKey))
                }
            }
        }
        if (blobStore.isFileBacked) {
            val _ = blobStore.deleteByGridScopes(scopes, setOf(PrefsBlobNamespace.MUTE_LIST))
        }
        val keysToRemove = sp.all.keys.filter { storedKey ->
            storedKey == "last_mute_crc" ||
                matchesFixedSuffixScopedKey(storedKey, "mute_raw_", scopes) ||
                matchesFixedSuffixScopedKey(storedKey, "mute_crc_", scopes) ||
                matchesFixedSuffixScopedKey(storedKey, "notifications_", scopes) ||
                matchesFixedSuffixScopedKey(storedKey, "cached_favorites_", scopes) ||
                matchesAccountScopedKey(storedKey, Prefs.KEY_OUTFIT_METADATA_PREFIX, scopes) ||
                matchesAccountScopedKey(storedKey, Prefs.KEY_RECENT_PEOPLE_V1_PREFIX, scopes) ||
                scopes.any { scope ->
                    storedKey == "recent_teleports_$scope" ||
                        storedKey == "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
                }
        }
        if (keysToRemove.isEmpty()) return
        editPrefs {
            for (k in keysToRemove) {
                remove(k)
            }
        }
    }
}

internal fun Prefs.loadRecentTeleportLocationsImpl(gridKey: String): List<TeleportHistoryEntry> {
    val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
    if (sp.contains(canonicalKey)) {
        return RecentTeleportCodec.decode(sp.getString(canonicalKey, null))
    }
    val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
    if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
        val raw = sp.getString(legacyKey, null)
        editPrefs {
            if (raw != null) putString(canonicalKey, raw)
            remove(legacyKey)
        }
        return RecentTeleportCodec.decode(raw)
    }
    return emptyList()
}

internal fun Prefs.saveRecentTeleportLocationsImpl(
    gridKey: String,
    entries: List<TeleportHistoryEntry>,
) {
    val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
    val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
    val normalized = TeleportHistoryFilter.mergeRecent(entries, emptyList())
    editPrefs {
        putString(canonicalKey, RecentTeleportCodec.encode(normalized))
        if (legacyKey != canonicalKey && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

internal fun Prefs.clearRecentTeleportLocationsImpl(gridKey: String) {
    val canonicalKey = "recent_teleports_${canonicalGridCacheKey(gridKey)}"
    val legacyKey = "recent_teleports_${ChatLogStore.sanitizeKey(gridKey.ifBlank { "default" })}"
    editPrefs {
        remove(canonicalKey)
        if (legacyKey != canonicalKey) {
            remove(legacyKey)
        }
    }
}

internal fun Prefs.countAllRecentTeleportLocationsImpl(): Int {
    var total = 0
    for ((key, value) in sp.all) {
        if (key.startsWith("recent_teleports_") && value is String) {
            total += RecentTeleportCodec.decode(value).size
        }
    }
    return total
}

internal fun Prefs.clearAllRecentTeleportLocationsImpl() {
    val keysToRemove = sp.all.keys.filter { it.startsWith("recent_teleports_") }
    if (keysToRemove.isEmpty()) return
    editPrefs {
        for (key in keysToRemove) {
            remove(key)
        }
    }
}
