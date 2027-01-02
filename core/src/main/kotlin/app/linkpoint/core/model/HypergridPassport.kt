package app.linkpoint.core.model

import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.util.LocaleCollation
import java.net.URLEncoder
import java.util.Locale

/**
 * Single stamped foreign grid destination recorded in a resident's OpenSim Hypergrid Passport.
 */
data class HypergridPassportEntry(
    val id: String,
    val gridHost: String,
    val regionName: String,
    val x: Int = SlurlParser.DEFAULT_X,
    val y: Int = SlurlParser.DEFAULT_Y,
    val z: Int = SlurlParser.DEFAULT_Z,
    val visitCount: Int = 1,
    val firstVisitedAtMs: Long = 0L,
    val lastVisitedAtMs: Long = 0L,
    val pinned: Boolean = false,
) {
    /** Canonical `hop://<gridHost>/<region>/<x>/<y>/<z>` URI for clipboard sharing or re-hopping. */
    fun toHopUri(): String {
        val cleanHost = gridHost.trim()
        val encodedRegion = URLEncoder.encode(regionName.trim(), Charsets.UTF_8.name()).replace("+", "%20")
        val clampedX = x.coerceIn(0, 255)
        val clampedY = y.coerceIn(0, 255)
        val clampedZ = z.coerceIn(0, 4096)
        return "hop://$cleanHost/$encodedRegion/$clampedX/$clampedY/$clampedZ"
    }

    /** Converts this passport stamp into a [SlurlDestination] for confirmation and suitcase auditing. */
    fun toSlurlDestination(): SlurlDestination = SlurlDestination(
        region = regionName.trim(),
        x = x.coerceIn(0, 255),
        y = y.coerceIn(0, 255),
        z = z.coerceIn(0, 4096),
        gridHost = gridHost.trim(),
    )
}

/** Persisted per-account snapshot of all Hypergrid Passport stamps. */
data class HypergridPassportSnapshot(
    val entries: List<HypergridPassportEntry> = emptyList(),
)

/**
 * Pure state-transition reducer for [HypergridPassportSnapshot].
 *
 * Enforces the 200-entry per-account cap with LRU unpinned eviction (oldest unpinned
 * [HypergridPassportEntry.lastVisitedAtMs] evicted first) and deterministic sorting (pinned
 * stamps first, then most recently visited).
 */
object HypergridPassportReducer {
    const val MAX_ENTRIES: Int = 200
    private const val MAX_HOST_LENGTH: Int = 255
    private const val MAX_REGION_LENGTH: Int = 128

    /** Canonical deduplication key for a `(gridHost, regionName)` pair. */
    fun canonicalEntryId(gridHost: String, regionName: String): String {
        val cleanHost = gridHost.trim().lowercase(Locale.US)
        val cleanRegion = regionName.trim().lowercase(Locale.US)
        return "$cleanHost|$cleanRegion"
    }

    /** Records a completed cross-grid Hypergrid arrival, incrementing visit count or adding a new stamp. */
    fun recordArrival(
        snapshot: HypergridPassportSnapshot,
        gridHost: String,
        regionName: String,
        x: Int = SlurlParser.DEFAULT_X,
        y: Int = SlurlParser.DEFAULT_Y,
        z: Int = SlurlParser.DEFAULT_Z,
        nowMs: Long = System.currentTimeMillis(),
    ): HypergridPassportSnapshot {
        val cleanHost = gridHost.trim().take(MAX_HOST_LENGTH)
        val cleanRegion = regionName.trim().take(MAX_REGION_LENGTH)
        if (cleanHost.isEmpty() || cleanRegion.isEmpty()) return snapshot

        val clampedX = x.coerceIn(0, 255)
        val clampedY = y.coerceIn(0, 255)
        val clampedZ = z.coerceIn(0, 4096)
        val id = canonicalEntryId(cleanHost, cleanRegion)
        val existing = snapshot.entries.firstOrNull { it.id == id }
        val updatedEntry = if (existing != null) {
            existing.copy(
                gridHost = cleanHost,
                regionName = cleanRegion,
                x = clampedX,
                y = clampedY,
                z = clampedZ,
                visitCount = (existing.visitCount + 1).coerceAtLeast(1),
                lastVisitedAtMs = maxOf(existing.lastVisitedAtMs, nowMs),
            )
        } else {
            HypergridPassportEntry(
                id = id,
                gridHost = cleanHost,
                regionName = cleanRegion,
                x = clampedX,
                y = clampedY,
                z = clampedZ,
                visitCount = 1,
                firstVisitedAtMs = nowMs,
                lastVisitedAtMs = nowMs,
                pinned = false,
            )
        }
        val merged = snapshot.entries.filterNot { it.id == id } + updatedEntry
        return HypergridPassportSnapshot(entries = normalizeEntries(merged))
    }

    /** Toggles the favorite pin flag on [entryId]. */
    fun togglePin(
        snapshot: HypergridPassportSnapshot,
        entryId: String,
    ): HypergridPassportSnapshot {
        if (entryId.isBlank()) return snapshot
        var changed = false
        val updated = snapshot.entries.map { entry ->
            if (entry.id == entryId) {
                changed = true
                entry.copy(pinned = !entry.pinned)
            } else {
                entry
            }
        }
        if (!changed) return snapshot
        return HypergridPassportSnapshot(entries = normalizeEntries(updated))
    }

    /** Removes a single passport stamp by [entryId]. */
    fun removeEntry(
        snapshot: HypergridPassportSnapshot,
        entryId: String,
    ): HypergridPassportSnapshot {
        if (entryId.isBlank()) return snapshot
        val remaining = snapshot.entries.filterNot { it.id == entryId }
        if (remaining.size == snapshot.entries.size) return snapshot
        return HypergridPassportSnapshot(entries = remaining)
    }

    /**
     * Restores a previously removed passport stamp (for example, after tapping Undo) without
     * clobbering concurrent edits. If a stamp with the same canonical ID was re-added in the
     * meantime, preserves the newer arrival timestamp while merging pin state and visit count.
     */
    fun restoreEntry(
        snapshot: HypergridPassportSnapshot,
        entry: HypergridPassportEntry,
    ): HypergridPassportSnapshot {
        val cleanHost = entry.gridHost.trim().take(MAX_HOST_LENGTH)
        val cleanRegion = entry.regionName.trim().take(MAX_REGION_LENGTH)
        if (cleanHost.isEmpty() || cleanRegion.isEmpty()) return snapshot
        val id = canonicalEntryId(cleanHost, cleanRegion)
        val existing = snapshot.entries.firstOrNull { it.id == id }
        val restored = if (existing != null) {
            existing.copy(
                visitCount = maxOf(existing.visitCount, entry.visitCount),
                firstVisitedAtMs = minOf(existing.firstVisitedAtMs, entry.firstVisitedAtMs),
                lastVisitedAtMs = maxOf(existing.lastVisitedAtMs, entry.lastVisitedAtMs),
                pinned = existing.pinned || entry.pinned,
            )
        } else {
            entry.copy(
                id = id,
                gridHost = cleanHost,
                regionName = cleanRegion,
            )
        }
        val merged = snapshot.entries.filterNot { it.id == id } + restored
        return HypergridPassportSnapshot(entries = normalizeEntries(merged))
    }

    /** Clears all stamps in the passport. */
    fun clearAll(): HypergridPassportSnapshot = HypergridPassportSnapshot()

    /**
     * Deduplicates, enforces the [MAX_ENTRIES] cap via LRU unpinned eviction, and sorts entries
     * with pinned stamps first and most-recent arrivals first within each group.
     */
    fun normalizeEntries(
        rawEntries: List<HypergridPassportEntry>,
        maxEntries: Int = MAX_ENTRIES,
    ): List<HypergridPassportEntry> {
        val byId = LinkedHashMap<String, HypergridPassportEntry>()
        for (raw in rawEntries) {
            val cleanHost = raw.gridHost.trim().take(MAX_HOST_LENGTH)
            val cleanRegion = raw.regionName.trim().take(MAX_REGION_LENGTH)
            if (cleanHost.isEmpty() || cleanRegion.isEmpty()) continue
            val id = canonicalEntryId(cleanHost, cleanRegion)
            val normalized = raw.copy(
                id = id,
                gridHost = cleanHost,
                regionName = cleanRegion,
                x = raw.x.coerceIn(0, 255),
                y = raw.y.coerceIn(0, 255),
                z = raw.z.coerceIn(0, 4096),
                visitCount = raw.visitCount.coerceAtLeast(1),
                firstVisitedAtMs = raw.firstVisitedAtMs.coerceAtLeast(0L),
                lastVisitedAtMs = maxOf(raw.lastVisitedAtMs, raw.firstVisitedAtMs).coerceAtLeast(0L),
            )
            val prev = byId[id]
            if (prev == null || normalized.lastVisitedAtMs >= prev.lastVisitedAtMs) {
                byId[id] = if (prev != null) {
                    normalized.copy(
                        visitCount = maxOf(normalized.visitCount, prev.visitCount),
                        firstVisitedAtMs = minOf(normalized.firstVisitedAtMs, prev.firstVisitedAtMs),
                        pinned = normalized.pinned || prev.pinned,
                    )
                } else {
                    normalized
                }
            }
        }

        val mutable = byId.values.toMutableList()
        val cap = maxEntries.coerceAtLeast(1)
        while (mutable.size > cap) {
            val victimIdx = findLruEvictionIndex(mutable)
            val _ = mutable.removeAt(victimIdx)
        }
        val collator = LocaleCollation.stringComparator()
        mutable.sortWith(
            compareByDescending<HypergridPassportEntry> { it.pinned }
                .thenByDescending { it.lastVisitedAtMs }
                .thenBy(collator) { it.gridHost }
                .thenBy(collator) { it.regionName },
        )
        return mutable
    }

    private fun findLruEvictionIndex(entries: List<HypergridPassportEntry>): Int {
        var oldestUnpinnedIdx = -1
        var oldestUnpinnedTs = Long.MAX_VALUE
        var oldestAnyIdx = 0
        var oldestAnyTs = Long.MAX_VALUE
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.lastVisitedAtMs < oldestAnyTs) {
                oldestAnyTs = entry.lastVisitedAtMs
                oldestAnyIdx = i
            }
            if (!entry.pinned && entry.lastVisitedAtMs < oldestUnpinnedTs) {
                oldestUnpinnedTs = entry.lastVisitedAtMs
                oldestUnpinnedIdx = i
            }
        }
        return if (oldestUnpinnedIdx >= 0) oldestUnpinnedIdx else oldestAnyIdx
    }
}
