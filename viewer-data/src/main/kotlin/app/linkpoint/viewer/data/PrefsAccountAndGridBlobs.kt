package app.linkpoint.viewer.data

internal fun Prefs.migrateLegacyBlobsToFilesImpl(): Int {
    if (!blobStore.isFileBacked) return 0
    return synchronized(blobMigrationLock) {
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
            val hasRaw = sp.contains(rawKey)
            val hasCrc = sp.contains(crcKey)
            if (!hasRaw && !hasCrc) continue
            val raw = if (hasRaw) sp.getString(rawKey, null) ?: "" else ""
            val crcVal = if (hasCrc && snapshot[crcKey] is Long) {
                runCatching { sp.getLong(crcKey, 0L) }.getOrNull()
            } else {
                null
            }
            val crc = (crcVal ?: app.linkpoint.core.model.MuteListCodec.crc32(raw)) and 0xFFFFFFFFL
            if (raw.toByteArray(Charsets.UTF_8).size > Prefs.MAX_CACHED_MUTE_LIST_BYTES) {
                if (hasRaw) keysToRemove += rawKey
                if (hasCrc) keysToRemove += crcKey
                continue
            }
            if (blobStore.hasEntry(PrefsBlobNamespace.MUTE_LIST, suffix)) {
                if (hasRaw) keysToRemove += rawKey
                if (hasCrc) keysToRemove += crcKey
                continue
            }
            val encoded = CachedMuteListPayload.encode(raw, crc)
            if (blobStore.write(PrefsBlobNamespace.MUTE_LIST, suffix, encoded, populateCache = false)) {
                if (hasRaw) keysToRemove += rawKey
                if (hasCrc) keysToRemove += crcKey
                migratedCount++
            } else {
                anyMuteWriteFailed = true
            }
        }
        if (!anyMuteWriteFailed && sp.contains("last_mute_crc") && muteSuffixes.isNotEmpty()) {
            keysToRemove += "last_mute_crc"
        }

        // 2. Migrate allowlisted JSON blob families.
        for ((key, value) in snapshot) {
            if (value !is String) continue
            val match = PrefsBlobNamespace.fromBackupKey(key) ?: continue
            if (!sp.contains(key)) continue
            val liveValue = sp.getString(key, null) ?: continue
            val (namespace, scopeKey) = match
            if (blobStore.hasEntry(namespace, scopeKey)) {
                keysToRemove += key
                continue
            }
            if (blobStore.write(namespace, scopeKey, liveValue, populateCache = false)) {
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
        migratedCount
    }
}
