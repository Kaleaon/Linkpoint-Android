package app.linkpoint.viewer.data

import androidx.core.content.edit

const val KEY_PENDING_GRID_STORAGE_PURGES = "pending_grid_storage_purges"

/**
 * Device-local set of obsolete [app.linkpoint.core.cache.GridCacheKey] namespaces whose storage
 * purge was deferred because the namespace was still active when a custom grid changed endpoints.
 * Excluded from Auto Backup and manual settings exports via [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
fun Prefs.loadPendingGridStoragePurges(): Set<String> = sp.getStringSet(KEY_PENDING_GRID_STORAGE_PURGES, emptySet())
    ?.asSequence()
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.toCollection(LinkedHashSet())
    .orEmpty()

/** Persists [gridCacheKey] to the deferred grid storage purge queue. */
fun Prefs.addPendingGridStoragePurge(gridCacheKey: String) {
    val clean = gridCacheKey.trim()
    if (clean.isEmpty()) return
    val updated = loadPendingGridStoragePurges().toCollection(LinkedHashSet())
    if (!updated.add(clean)) return
    sp.edit {
        putStringSet(KEY_PENDING_GRID_STORAGE_PURGES, updated)
    }
}

/** Removes [gridCacheKey] from the deferred grid storage purge queue. */
fun Prefs.removePendingGridStoragePurge(gridCacheKey: String) {
    val clean = gridCacheKey.trim()
    if (clean.isEmpty()) return
    val updated = loadPendingGridStoragePurges().toCollection(LinkedHashSet())
    if (!updated.remove(clean)) return
    sp.edit {
        if (updated.isEmpty()) {
            remove(KEY_PENDING_GRID_STORAGE_PURGES)
        } else {
            putStringSet(KEY_PENDING_GRID_STORAGE_PURGES, updated)
        }
    }
}
