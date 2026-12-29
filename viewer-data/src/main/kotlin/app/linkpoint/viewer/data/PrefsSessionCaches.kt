package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.CachedMuteList
import app.linkpoint.core.model.MuteListCodec
import java.util.Locale
import java.util.UUID

// Mute-list cache, per-grid session cache purge, and legacy blob migration helpers for Prefs.

internal fun Prefs.readCachedMuteList(agentId: UUID, gridScope: String): CachedMuteList? {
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

internal fun Prefs.writeCachedMuteList(agentId: UUID, rawText: String, crc: Long, gridScope: String) {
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

internal fun Prefs.purgeGridSessionCaches(gridCacheKey: String) {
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

internal fun Prefs.purgeAllGridSessionCaches() {
    if (blobStore.isFileBacked) {
        val _ = blobStore.deleteAll(setOf(PrefsBlobNamespace.MUTE_LIST))
    }
    val keysToRemove = sp.all.keys.filter { storedKey ->
        storedKey == "last_mute_crc" ||
            storedKey == Prefs.KEY_ACCOUNT_MATURITY_RATING ||
            storedKey.startsWith(Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX) ||
            storedKey.startsWith("mute_raw_") ||
            storedKey.startsWith("mute_crc_") ||
            storedKey.startsWith("notifications_") ||
            storedKey.startsWith("cached_favorites_") ||
            storedKey.startsWith(Prefs.KEY_OUTFIT_METADATA_PREFIX) ||
            storedKey.startsWith(Prefs.KEY_RECENT_PEOPLE_V1_PREFIX) ||
            storedKey.startsWith("recent_teleports_")
    }
    if (keysToRemove.isEmpty()) return
    editPrefs {
        for (k in keysToRemove) {
            remove(k)
        }
    }
}

internal fun Prefs.migrateLegacyBlobsToFilesImpl(): Int {
    if (!blobStore.isFileBacked) return 0
    val snapshot = sp.all
    if (snapshot.isEmpty()) return 0

    val keysToRemove = LinkedHashSet<String>()
    var migratedCount = 0

    // 1. Pair up mute_raw_* and mute_crc_* keys by "<scope>_<agentId>".
    val muteSuffixes = LinkedHashSet<String>()
    for (key in snapshot.keys) {
        when {
            key.startsWith("mute_raw_") && key.length > "mute_raw_".length ->
                muteSuffixes += key.substring("mute_raw_".length)

            key.startsWith("mute_crc_") && key.length > "mute_crc_".length ->
                muteSuffixes += key.substring("mute_crc_".length)
        }
    }
    var anyMuteWriteFailed = false
    for (suffix in muteSuffixes) {
        val rawKey = "mute_raw_$suffix"
        val crcKey = "mute_crc_$suffix"
        val raw = snapshot[rawKey] as? String ?: ""
        val crc = ((snapshot[crcKey] as? Long) ?: MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
        if (raw.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES) {
            if (rawKey in snapshot) keysToRemove += rawKey
            if (crcKey in snapshot) keysToRemove += crcKey
            continue
        }
        if (blobStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, suffix)) {
            if (rawKey in snapshot) keysToRemove += rawKey
            if (crcKey in snapshot) keysToRemove += crcKey
            continue
        }
        val encoded = CachedMuteListPayload.encode(raw, crc)
        if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, suffix, encoded, populateCache = false)) {
            if (rawKey in snapshot) keysToRemove += rawKey
            if (crcKey in snapshot) keysToRemove += crcKey
            migratedCount++
        } else {
            anyMuteWriteFailed = true
        }
    }
    if (!anyMuteWriteFailed && "last_mute_crc" in snapshot && muteSuffixes.isNotEmpty()) {
        keysToRemove += "last_mute_crc"
    }

    // 2. Migrate allowlisted JSON blob families.
    for ((key, value) in snapshot) {
        if (value !is String) continue
        val match = PrefsBlobNamespace.fromBackupKey(key) ?: continue
        val (namespace, scopeKey) = match
        if (blobStore.hasEntry(namespace, scopeKey)) {
            keysToRemove += key
            continue
        }
        if (blobStore.write(namespace, scopeKey, value, populateCache = false)) {
            keysToRemove += key
            migratedCount++
        }
    }

    if (keysToRemove.isNotEmpty()) {
        editPrefs {
            for (key in keysToRemove) {
                remove(key)
            }
        }
    }
    return migratedCount
}
