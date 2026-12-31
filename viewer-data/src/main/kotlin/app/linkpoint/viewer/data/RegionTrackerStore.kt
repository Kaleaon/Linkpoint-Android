package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ui.RegionTrackerSortMode
import app.linkpoint.viewer.ui.RegionTrackerStatus
import app.linkpoint.viewer.ui.TrackRegionResult
import app.linkpoint.viewer.ui.TrackedRegionEntry
import app.linkpoint.viewer.ui.TrackedRegionItem
import app.linkpoint.viewer.ui.TrackedRegionLiveState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/** Persisted snapshot of all tracked regions and preferred sort mode for one account+grid scope. */
data class RegionTrackerSnapshot(
    val entries: List<TrackedRegionEntry> = emptyList(),
    val sortMode: RegionTrackerSortMode = RegionTrackerSortMode.AGENTS,
)

/**
 * Pure state-transition reducer and comparator logic for [RegionTrackerSnapshot], shared across
 * [RegionTrackerStore] and [app.linkpoint.viewer.RegionTrackerController].
 */
object RegionTrackerReducer {
    const val MAX_TRACKED_REGIONS: Int = 50
    const val MAX_LABEL_LENGTH: Int = 80
    const val MAX_REGION_NAME_LENGTH: Int = 128

    /** Canonical case-insensitive key for deduplicating tracked region names. */
    fun regionKey(regionName: String): String = regionName.trim().lowercase(Locale.ROOT)

    /**
     * Adds [regionName] (with optional [customLabel] and known grid coordinates) or updates an
     * existing tracked entry matching [regionName] case-insensitively.
     */
    fun addOrUpdate(
        snapshot: RegionTrackerSnapshot,
        regionName: String,
        customLabel: String = "",
        gridX: Int? = null,
        gridY: Int? = null,
        nowMs: Long = 0L,
    ): Pair<RegionTrackerSnapshot, TrackRegionResult> {
        val cleanRegion = regionName.trim().take(MAX_REGION_NAME_LENGTH)
        if (cleanRegion.isEmpty()) return snapshot to TrackRegionResult.INVALID_NAME
        val cleanLabel = customLabel.trim().take(MAX_LABEL_LENGTH)
        val key = regionKey(cleanRegion)
        val existingIdx = snapshot.entries.indexOfFirst { regionKey(it.regionName) == key }
        if (existingIdx >= 0) {
            val existing = snapshot.entries[existingIdx]
            val updated = existing.copy(
                regionName = cleanRegion,
                customLabel = cleanLabel,
                lastGridX = gridX ?: existing.lastGridX,
                lastGridY = gridY ?: existing.lastGridY,
            )
            val nextEntries = snapshot.entries.toMutableList()
            nextEntries[existingIdx] = updated
            return snapshot.copy(entries = nextEntries) to TrackRegionResult.UPDATED
        }
        if (snapshot.entries.size >= MAX_TRACKED_REGIONS) {
            return snapshot to TrackRegionResult.LIMIT_REACHED
        }
        val created = TrackedRegionEntry(
            regionName = cleanRegion,
            customLabel = cleanLabel,
            lastGridX = gridX,
            lastGridY = gridY,
            addedAtMs = nowMs,
        )
        return snapshot.copy(entries = snapshot.entries + created) to TrackRegionResult.ADDED
    }

    /** Updates the optional custom label for [regionName]. Blank clears the custom label. */
    fun updateLabel(
        snapshot: RegionTrackerSnapshot,
        regionName: String,
        customLabel: String,
    ): RegionTrackerSnapshot {
        val key = regionKey(regionName)
        if (key.isEmpty()) return snapshot
        val cleanLabel = customLabel.trim().take(MAX_LABEL_LENGTH)
        var changed = false
        val updated = snapshot.entries.map { entry ->
            if (regionKey(entry.regionName) == key) {
                changed = true
                entry.copy(customLabel = cleanLabel)
            } else {
                entry
            }
        }
        return if (changed) snapshot.copy(entries = updated) else snapshot
    }

    /** Updates the last known grid coordinates for [regionName] when discovered from live replies. */
    fun updateCoordinates(
        snapshot: RegionTrackerSnapshot,
        regionName: String,
        gridX: Int,
        gridY: Int,
    ): RegionTrackerSnapshot {
        val key = regionKey(regionName)
        if (key.isEmpty()) return snapshot
        var changed = false
        val updated = snapshot.entries.map { entry ->
            if (regionKey(entry.regionName) == key && (entry.lastGridX != gridX || entry.lastGridY != gridY)) {
                changed = true
                entry.copy(lastGridX = gridX, lastGridY = gridY)
            } else {
                entry
            }
        }
        return if (changed) snapshot.copy(entries = updated) else snapshot
    }

    /** Removes [regionName] (case-insensitive) from the watchlist. */
    fun remove(
        snapshot: RegionTrackerSnapshot,
        regionName: String,
    ): RegionTrackerSnapshot {
        val key = regionKey(regionName)
        if (key.isEmpty()) return snapshot
        val remaining = snapshot.entries.filterNot { regionKey(it.regionName) == key }
        return if (remaining.size == snapshot.entries.size) snapshot else snapshot.copy(entries = remaining)
    }

    /** Persists the selected [RegionTrackerSortMode]. */
    fun setSortMode(
        snapshot: RegionTrackerSnapshot,
        sortMode: RegionTrackerSortMode,
    ): RegionTrackerSnapshot = if (snapshot.sortMode == sortMode) snapshot else snapshot.copy(sortMode = sortMode)

    /**
     * Maps a live `MapBlockReply` [block] (or `null` when no online simulator replied) into a
     * [TrackedRegionLiveState], decoding maturity via [MapTiles.ratingKind] and explicitly marking
     * access code 254 or missing replies as [RegionTrackerStatus.OFFLINE].
     */
    fun mapBlockToLiveState(
        block: MapBlockInfo?,
        nowMs: Long,
    ): TrackedRegionLiveState {
        if (block == null) {
            return TrackedRegionLiveState(
                status = RegionTrackerStatus.OFFLINE,
                rating = RegionRatingKind.OFFLINE,
                agents = 0,
                updatedAtMs = nowMs,
            )
        }
        val rating = MapTiles.ratingKind(block.access)
        val isOnline = MapTiles.isBlockOnline(block) && rating != RegionRatingKind.OFFLINE
        return if (isOnline) {
            TrackedRegionLiveState(
                status = RegionTrackerStatus.ONLINE,
                rating = rating,
                agents = block.agents.coerceAtLeast(0),
                gridX = block.x.takeIf { it > 0 || block.y > 0 },
                gridY = block.y.takeIf { it > 0 || block.x > 0 },
                access = block.access,
                updatedAtMs = nowMs,
            )
        } else {
            TrackedRegionLiveState(
                status = RegionTrackerStatus.OFFLINE,
                rating = RegionRatingKind.OFFLINE,
                agents = 0,
                gridX = block.x.takeIf { it > 0 || block.y > 0 },
                gridY = block.y.takeIf { it > 0 || block.x > 0 },
                access = block.access,
                updatedAtMs = nowMs,
            )
        }
    }

    /** Sorts [items] deterministically according to [sortMode]. */
    fun sortItems(
        items: List<TrackedRegionItem>,
        sortMode: RegionTrackerSortMode,
    ): List<TrackedRegionItem> {
        val collator = LocaleCollation.stringComparator()
        return when (sortMode) {
            RegionTrackerSortMode.AGENTS -> items.sortedWith(
                compareByDescending<TrackedRegionItem> { statusRankForAgentSort(it.live.status) }
                    .thenByDescending { it.live.agents ?: -1 }
                    .thenBy(collator) { it.entry.displayTitle }
                    .thenBy(collator) { it.entry.regionName },
            )

            RegionTrackerSortMode.LABEL -> items.sortedWith(
                compareBy<TrackedRegionItem, String>(collator) { it.entry.displayTitle }
                    .thenBy(collator) { it.entry.regionName },
            )

            RegionTrackerSortMode.REGION_NAME -> items.sortedWith(
                compareBy<TrackedRegionItem, String>(collator) { it.entry.regionName }
                    .thenBy(collator) { it.entry.displayTitle },
            )
        }
    }

    private fun statusRankForAgentSort(status: RegionTrackerStatus): Int = when (status) {
        RegionTrackerStatus.ONLINE -> 2
        RegionTrackerStatus.UNKNOWN -> 1
        RegionTrackerStatus.OFFLINE -> 0
    }
}

/**
 * File-backed atomic JSON persistence store for tracked regions scoped by canonical account + grid
 * key under `<storageDir>/<gridCacheKey>/<accountHash>/tracked_regions.json`.
 */
open class RegionTrackerStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    open fun load(accountScope: String): RegionTrackerSnapshot = synchronized(lock) {
        val target = fileForAccount(accountScope) ?: return RegionTrackerSnapshot()
        if (!target.isFile) return RegionTrackerSnapshot()
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull() ?: return RegionTrackerSnapshot()
        return decode(raw) ?: RegionTrackerSnapshot()
    }

    open fun save(accountScope: String, snapshot: RegionTrackerSnapshot) {
        synchronized(lock) {
            val target = fileForAccount(accountScope) ?: return
            if (snapshot.entries.isEmpty() && snapshot.sortMode == RegionTrackerSortMode.AGENTS) {
                if (target.exists()) {
                    val _ = target.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, target.parentFile)
                }
                return
            }
            val encoded = encode(snapshot).toByteArray(Charsets.UTF_8)
            val wrote = AccountGridStorageHelper.writeAtomically(
                target = target,
                bytes = encoded,
                fallbackToDirectWrite = true,
            )
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = target.parentFile,
                    allowProtectedEviction = false,
                )
            }
        }
    }

    /** Deletes persisted tracker data for [accountScope] and prunes empty parent directories. */
    open fun clearAccount(accountScope: String) {
        val resolved = AccountGridStorageHelper.resolveAccountKey(storageDir, accountScope) ?: return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearAccountDir(
                rootDir = storageDir,
                accountDir = resolved.dir,
                pruneEmptyParents = true,
            )
        }
    }

    /** Deletes all tracked regions stored under `<storageDir>/<safeGrid>/`. */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(
                rootDir = storageDir,
                gridCacheKey = gridCacheKey,
                rejectBlank = true,
            )
        }
    }

    /** Per-grid tracker bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/tracked_regions.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(
            rootDir = storageDir,
            targetFileName = TRACKER_FILENAME,
        )
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under [storageDir]. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.sharedLegacyBytesOnDisk(storageDir)
    }

    /** Total bytes occupied by all persisted tracked region files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account tracker files first and protecting [activeAccountScope] until inactive
     * scopes are exhausted.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = storageDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope
                    ?.takeIf { it.isNotBlank() }
                    ?.let { AccountGridStorageHelper.resolveAccountKey(storageDir, it)?.dir },
                allowProtectedFallback = true,
            )
        }
    }

    internal fun fileForAccount(accountScope: String): File? = AccountGridStorageHelper
        .resolveAccountKey(storageDir, accountScope)
        ?.let { File(it.dir, TRACKER_FILENAME) }

    @Serializable
    private data class EntryDto(
        val regionName: String,
        val customLabel: String = "",
        val lastGridX: Int? = null,
        val lastGridY: Int? = null,
        val addedAtMs: Long = 0L,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val sortMode: String = RegionTrackerSortMode.AGENTS.name,
        val entries: List<EntryDto> = emptyList(),
    )

    companion object {
        private const val DIRECTORY_NAME = "region_tracker"
        const val TRACKER_FILENAME = "tracked_regions.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        const val CURRENT_SCHEMA_VERSION: Int = 1

        /** Returns true if [accountScope] belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            val safeGrid = GridCacheKey.sanitize(gridCacheKey)
            val canonical = ChatLogStore.parseCanonicalAccountScope(accountScope)
            if (canonical != null) {
                return canonical.first == safeGrid
            }
            val trimmed = accountScope.trim()
            return trimmed.startsWith("${safeGrid}_", ignoreCase = true) ||
                trimmed.startsWith("$safeGrid:", ignoreCase = true)
        }

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        fun encode(snapshot: RegionTrackerSnapshot): String {
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                sortMode = snapshot.sortMode.name,
                entries = snapshot.entries.take(RegionTrackerReducer.MAX_TRACKED_REGIONS).map { entry ->
                    EntryDto(
                        regionName = entry.regionName,
                        customLabel = entry.customLabel,
                        lastGridX = entry.lastGridX,
                        lastGridY = entry.lastGridY,
                        addedAtMs = entry.addedAtMs,
                    )
                },
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        fun decode(raw: String): RegionTrackerSnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val sortMode = runCatching { RegionTrackerSortMode.valueOf(dto.sortMode) }
                .getOrDefault(RegionTrackerSortMode.AGENTS)
            val seen = HashSet<String>()
            val entries = ArrayList<TrackedRegionEntry>()
            for (item in dto.entries) {
                val cleanName = item.regionName.trim().take(RegionTrackerReducer.MAX_REGION_NAME_LENGTH)
                if (cleanName.isEmpty()) continue
                val key = RegionTrackerReducer.regionKey(cleanName)
                if (!seen.add(key)) continue
                entries += TrackedRegionEntry(
                    regionName = cleanName,
                    customLabel = item.customLabel.trim().take(RegionTrackerReducer.MAX_LABEL_LENGTH),
                    lastGridX = item.lastGridX,
                    lastGridY = item.lastGridY,
                    addedAtMs = item.addedAtMs,
                )
                if (entries.size >= RegionTrackerReducer.MAX_TRACKED_REGIONS) break
            }
            return RegionTrackerSnapshot(
                entries = entries,
                sortMode = sortMode,
            )
        }
    }
}
