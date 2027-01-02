package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.tools.HopTourShareCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Persisted snapshot of all hop itineraries and active tour progress for one account+grid scope. */
data class HopItinerarySnapshot(
    val itineraries: List<HopItinerary> = emptyList(),
    val activeItineraryId: String? = null,
    val activePaused: Boolean = false,
)

/**
 * Pure state-transition reducer for [HopItinerarySnapshot], used by [HopItineraryStore] and
 * [app.linkpoint.viewer.HopItineraryController].
 */
object HopItineraryReducer {
    const val MAX_ITINERARIES: Int = 50
    const val MAX_STOPS_PER_ITINERARY: Int = 64

    fun createItinerary(
        snapshot: HopItinerarySnapshot,
        name: String,
        nowMs: Long,
        id: String = UUID.randomUUID().toString(),
        eventEndsAtMs: Long? = null,
    ): Pair<HopItinerarySnapshot, HopItinerary> {
        val cleanName = name.trim().ifEmpty { "Hop Tour" }
        val created = HopItinerary(
            id = id,
            name = cleanName,
            stops = emptyList(),
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            eventEndsAtMs = eventEndsAtMs?.takeIf { it > 0L },
        )
        val updated = (listOf(created) + snapshot.itineraries).take(MAX_ITINERARIES)
        return snapshot.copy(itineraries = updated) to created
    }

    fun renameItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        newName: String,
        nowMs: Long,
    ): HopItinerarySnapshot {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return snapshot
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id == itineraryId) {
                    item.copy(name = cleanName, updatedAtMs = nowMs)
                } else {
                    item
                }
            },
        )
    }

    fun moveItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        delta: Int,
    ): HopItinerarySnapshot {
        val idx = snapshot.itineraries.indexOfFirst { it.id == itineraryId }
        if (idx < 0) return snapshot
        val target = (idx + delta).coerceIn(0, snapshot.itineraries.lastIndex)
        if (target == idx) return snapshot
        val mutable = snapshot.itineraries.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(target, moved)
        return snapshot.copy(itineraries = mutable)
    }

    fun duplicateItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        copySuffix: String,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItinerary?> {
        val source = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        val duplicated = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name} $copySuffix".trim(),
            stops = source.stops.map { stop ->
                stop.copy(
                    id = UUID.randomUUID().toString(),
                    status = HopStopStatus.PENDING,
                    visitedAtMs = null,
                    prizeClaimed = false,
                )
            },
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val idx = snapshot.itineraries.indexOfFirst { it.id == itineraryId }
        val mutable = snapshot.itineraries.toMutableList()
        mutable.add((idx + 1).coerceAtMost(mutable.size), duplicated)
        return snapshot.copy(itineraries = mutable.take(MAX_ITINERARIES)) to duplicated
    }

    fun deleteItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
    ): HopItinerarySnapshot {
        val remaining = snapshot.itineraries.filterNot { it.id == itineraryId }
        val clearedActive = if (snapshot.activeItineraryId == itineraryId) null else snapshot.activeItineraryId
        return snapshot.copy(
            itineraries = remaining,
            activeItineraryId = clearedActive,
            activePaused = if (clearedActive == null) false else snapshot.activePaused,
        )
    }

    fun restoreItinerary(
        snapshot: HopItinerarySnapshot,
        itinerary: HopItinerary,
        index: Int,
        wasActive: Boolean = false,
        wasPaused: Boolean = false,
    ): HopItinerarySnapshot {
        if (snapshot.itineraries.any { it.id == itinerary.id }) return snapshot
        val mutable = snapshot.itineraries.toMutableList()
        val targetIndex = index.coerceIn(0, mutable.size)
        mutable.add(targetIndex, itinerary)
        val updated = mutable.take(MAX_ITINERARIES)
        val restoredPresent = updated.any { it.id == itinerary.id }
        val restoreActive = wasActive && snapshot.activeItineraryId == null && restoredPresent
        return snapshot.copy(
            itineraries = updated,
            activeItineraryId = if (restoreActive) itinerary.id else snapshot.activeItineraryId,
            activePaused = if (restoreActive) wasPaused else snapshot.activePaused,
        )
    }

    fun addStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stop: HopItineraryStop,
        nowMs: Long,
    ): HopItinerarySnapshot = snapshot.copy(
        itineraries = snapshot.itineraries.map { item ->
            if (item.id == itineraryId) {
                val nextStops = (item.stops + stop).take(MAX_STOPS_PER_ITINERARY)
                item.copy(stops = nextStops, updatedAtMs = nowMs)
            } else {
                item
            }
        },
    )

    fun removeStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): HopItinerarySnapshot = snapshot.copy(
        itineraries = snapshot.itineraries.map { item ->
            if (item.id == itineraryId) {
                item.copy(
                    stops = item.stops.filterNot { it.id == stopId },
                    updatedAtMs = nowMs,
                )
            } else {
                item
            }
        },
    )

    fun restoreStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stop: HopItineraryStop,
        index: Int,
        nowMs: Long,
    ): HopItinerarySnapshot {
        val target = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot
        if (target.stops.any { it.id == stop.id }) return snapshot
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) {
                    item
                } else {
                    val mutable = item.stops.toMutableList()
                    val targetIndex = index.coerceIn(0, mutable.size)
                    mutable.add(targetIndex, stop)
                    item.copy(
                        stops = mutable.take(MAX_STOPS_PER_ITINERARY),
                        updatedAtMs = nowMs,
                    )
                }
            },
        )
    }

    fun moveStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        delta: Int,
        nowMs: Long,
    ): HopItinerarySnapshot {
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) return@map item
                val idx = item.stops.indexOfFirst { it.id == stopId }
                if (idx < 0) return@map item
                val target = (idx + delta).coerceIn(0, item.stops.lastIndex)
                if (target == idx) return@map item
                val mutable = item.stops.toMutableList()
                val moved = mutable.removeAt(idx)
                mutable.add(target, moved)
                item.copy(stops = mutable, updatedAtMs = nowMs)
            },
        )
    }

    fun toggleStopVisited(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): HopItinerarySnapshot {
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) return@map item
                item.copy(
                    stops = item.stops.map { stop ->
                        if (stop.id != stopId) {
                            stop
                        } else if (stop.status == HopStopStatus.VISITED) {
                            stop.copy(status = HopStopStatus.PENDING, visitedAtMs = null)
                        } else {
                            stop.copy(status = HopStopStatus.VISITED, visitedAtMs = nowMs)
                        }
                    },
                    updatedAtMs = nowMs,
                )
            },
        )
    }

    /**
     * Marks [stopId]'s hunt prize as claimed or unclaimed. Claiming a prize also marks the stop
     * [HopStopStatus.VISITED] so overall itinerary progress advances.
     */
    fun setStopPrizeClaimed(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        claimed: Boolean,
        nowMs: Long,
    ): HopItinerarySnapshot {
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) return@map item
                item.copy(
                    stops = item.stops.map { stop ->
                        if (stop.id != stopId) {
                            stop
                        } else if (claimed) {
                            stop.copy(
                                prizeClaimed = true,
                                status = HopStopStatus.VISITED,
                                visitedAtMs = stop.visitedAtMs ?: nowMs,
                            )
                        } else {
                            stop.copy(prizeClaimed = false)
                        }
                    },
                    updatedAtMs = nowMs,
                )
            },
        )
    }

    /** Toggles [stopId]'s hunt prize-claimed state. */
    fun toggleStopPrizeClaimed(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): HopItinerarySnapshot {
        val currentClaimed = snapshot.itineraries
            .firstOrNull { it.id == itineraryId }
            ?.stops
            ?.firstOrNull { it.id == stopId }
            ?.prizeClaimed
            ?: return snapshot
        return setStopPrizeClaimed(
            snapshot = snapshot,
            itineraryId = itineraryId,
            stopId = stopId,
            claimed = !currentClaimed,
            nowMs = nowMs,
        )
    }

    /**
     * Marks a stop in [itineraryId] as [HopStopStatus.VISITED] when a teleport completes in
     * [arrivedRegionName], preferring [preferredStopId] when it matches the arrived region (or when
     * [arrivedRegionName] is unavailable).
     */
    fun markArrivalVisited(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        arrivedRegionName: String?,
        preferredStopId: String?,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItineraryStop?> {
        val itinerary = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        val normalizedRegion = arrivedRegionName?.trim().orEmpty()
        val matchedStop =
            itinerary.stops.firstOrNull { stop ->
                stop.id == preferredStopId &&
                    stop.status != HopStopStatus.VISITED &&
                    (normalizedRegion.isEmpty() || stop.regionName.equals(normalizedRegion, ignoreCase = true))
            } ?: if (normalizedRegion.isNotEmpty()) {
                itinerary.stops.firstOrNull { stop ->
                    stop.status != HopStopStatus.VISITED &&
                        stop.regionName.equals(normalizedRegion, ignoreCase = true)
                }
            } else {
                null
            }
        if (matchedStop == null) return snapshot to null

        val updatedStop = matchedStop.copy(status = HopStopStatus.VISITED, visitedAtMs = nowMs)
        val updatedSnapshot = snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) {
                    item
                } else {
                    item.copy(
                        stops = item.stops.map { if (it.id == matchedStop.id) updatedStop else it },
                        updatedAtMs = nowMs,
                    )
                }
            },
        )
        return updatedSnapshot to updatedStop
    }

    /**
     * Marks [stopId] as [HopStopStatus.DEFERRED] and returns the updated snapshot along with the
     * next open ([HopStopStatus.PENDING]) stop to teleport to immediately, if one exists.
     */
    fun deferStopAndSelectNextOpen(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItineraryStop?> {
        val itinerary = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        if (itinerary.stops.none { it.id == stopId }) return snapshot to null

        val updatedStops = itinerary.stops.map { stop ->
            if (stop.id == stopId) {
                stop.copy(status = HopStopStatus.DEFERRED, visitedAtMs = null)
            } else {
                stop
            }
        }
        val nextOpen = updatedStops.firstOrNull { it.status == HopStopStatus.PENDING && it.id != stopId }
        val updatedSnapshot = snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id == itineraryId) {
                    item.copy(stops = updatedStops, updatedAtMs = nowMs)
                } else {
                    item
                }
            },
        )
        return updatedSnapshot to nextOpen
    }

    fun importTour(
        snapshot: HopItinerarySnapshot,
        decoded: DecodedHopTour,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItinerary> {
        val imported = HopItinerary(
            id = UUID.randomUUID().toString(),
            name = decoded.name.trim().ifEmpty { HopTourShareCodec.DEFAULT_TOUR_NAME },
            stops = decoded.stops.take(MAX_STOPS_PER_ITINERARY).map { stop ->
                stop.copy(
                    id = UUID.randomUUID().toString(),
                    status = HopStopStatus.PENDING,
                    visitedAtMs = null,
                    prizeClaimed = false,
                )
            },
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            eventEndsAtMs = decoded.eventEndsAtMs?.takeIf { it > 0L },
        )
        val updated = (listOf(imported) + snapshot.itineraries).take(MAX_ITINERARIES)
        return snapshot.copy(itineraries = updated) to imported
    }

    /**
     * Atomically removes any existing itinerary matching [name] (case-insensitive), creates a new
     * itinerary with up to [MAX_STOPS_PER_ITINERARY] [stops], caps the list to [MAX_ITINERARIES],
     * and marks the new itinerary active and unpaused.
     */
    fun replaceAndStartItinerary(
        snapshot: HopItinerarySnapshot,
        name: String,
        stops: List<HopItineraryStop>,
        nowMs: Long,
        id: String = UUID.randomUUID().toString(),
        eventEndsAtMs: Long? = null,
    ): Pair<HopItinerarySnapshot, HopItinerary> {
        val cleanName = name.trim().ifEmpty { "Hop Tour" }
        val remaining = snapshot.itineraries.filterNot { it.name.equals(cleanName, ignoreCase = true) }
        val created = HopItinerary(
            id = id,
            name = cleanName,
            stops = stops.take(MAX_STOPS_PER_ITINERARY),
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            eventEndsAtMs = eventEndsAtMs?.takeIf { it > 0L },
        )
        val updated = (listOf(created) + remaining).take(MAX_ITINERARIES)
        return snapshot.copy(
            itineraries = updated,
            activeItineraryId = created.id,
            activePaused = false,
        ) to created
    }
}

/**
 * File-backed JSON persistence store for multi-stop hop itineraries scoped by canonical
 * account + grid key under `<storageDir>/<gridCacheKey>/<accountHash>/itineraries.json`.
 */
open class HopItineraryStore(
    private val storageDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()

    open fun load(accountScope: String): HopItinerarySnapshot = synchronized(lock) {
        val resolved = resolveFiles(accountScope) ?: return HopItinerarySnapshot()
        if (!resolved.primaryFile.isFile && resolved.legacyFile.isFile) {
            migrateLegacyFileLocked(resolved.legacyFile, resolved.primaryFile)
        }
        val readable = when {
            resolved.primaryFile.isFile -> resolved.primaryFile
            resolved.legacyFile.isFile -> resolved.legacyFile
            else -> return HopItinerarySnapshot()
        }
        val raw = runCatching { readable.readText(Charsets.UTF_8) }.getOrNull() ?: return HopItinerarySnapshot()
        return decode(raw) ?: HopItinerarySnapshot()
    }

    open fun save(accountScope: String, snapshot: HopItinerarySnapshot) {
        synchronized(lock) {
            val resolved = resolveFiles(accountScope) ?: return
            if (snapshot.itineraries.isEmpty() && snapshot.activeItineraryId == null) {
                if (resolved.primaryFile.exists()) {
                    val _ = resolved.primaryFile.delete()
                    AccountGridStorageHelper.pruneEmptyParents(storageDir, resolved.primaryFile.parentFile)
                }
                if (resolved.legacyFile.exists()) {
                    val _ = resolved.legacyFile.delete()
                }
                return
            }
            val parentDir = resolved.primaryFile.parentFile ?: return
            if (!parentDir.isDirectory && !parentDir.mkdirs()) return
            val target = resolved.primaryFile
            val tmp = File(parentDir, "${target.name}$TMP_SUFFIX")
            val encoded = encode(snapshot)
            val written = runCatching {
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(encoded, Charsets.UTF_8)
                    val _ = tmp.delete()
                }
                true
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
            if (written && resolved.legacyFile.exists()) {
                val _ = resolved.legacyFile.delete()
            }
            if (written) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = storageDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = parentDir,
                    allowProtectedEviction = false,
                    includeRootLevelFiles = true,
                )
            }
        }
    }

    /** Delete canonical/flat itinerary files and any legacy flat file for [accountScope], pruning empty parents. */
    open fun clearAccount(accountScope: String) {
        val resolved = resolveFiles(accountScope) ?: return
        synchronized(lock) {
            val accountDir = resolved.primaryFile.parentFile
            if (accountDir != null && accountDir != storageDir && accountDir.exists()) {
                val _ = AccountGridStorageHelper.clearAccountDir(storageDir, accountDir, pruneEmptyParents = true)
            } else if (resolved.primaryFile.exists()) {
                val _ = resolved.primaryFile.delete()
            }
            if (resolved.legacyFile.exists()) {
                val _ = resolved.legacyFile.delete()
            }
        }
    }

    /**
     * Delete all hop itineraries stored under `<storageDir>/<safeGrid>/`.
     * Rejects blank grid keys so [GridCacheKey.DEFAULT] is never accidentally purged.
     */
    open fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        synchronized(lock) {
            val _ = AccountGridStorageHelper.clearCanonicalGridDir(storageDir, gridCacheKey, rejectBlank = true)
        }
    }

    /** Delete all persisted hop itineraries across every grid and legacy location. */
    fun clearAllGrids() {
        synchronized(lock) {
            if (!storageDir.isDirectory) return
            val children = storageDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    /** Per-grid itinerary bytes across canonical `<storageDir>/<gridCacheKey>/<accountHash>/itineraries.json` files. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        perGridBytesOnDiskLocked()
    }

    /**
     * Total bytes occupied by unmigrated legacy flat `itineraries_<24hex>.json` files and
     * non-canonical flat-subdirectory `<storageDir>/<accountDirName>/itineraries.json` files.
     */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        sharedLegacyBytesOnDiskLocked()
    }

    /** Total bytes occupied by all persisted hop itinerary files across canonical and legacy locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDiskLocked().values.sum() + sharedLegacyBytesOnDiskLocked()
    }

    /**
     * Tier 4 emergency reclamation freeing at least [bytesToFree] bytes by evicting oldest
     * inactive account itineraries first and only touching [activeAccountScope] if inactive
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
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::dirForAccount),
                allowProtectedFallback = true,
                includeRootLevelFiles = true,
            )
        }
    }

    internal fun dirForAccount(accountScope: String): File? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            File(File(storageDir, canonical.first), canonical.second)
        } else {
            File(storageDir, accountDirName(normalized))
        }
    }

    internal fun fileForAccount(accountScope: String): File? = dirForAccount(accountScope)?.let { File(it, ITINERARIES_FILENAME) }

    fun legacyFileForScope(accountScope: String): File {
        val normalized = accountScope.trim().lowercase(Locale.US).ifEmpty { "default" }
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        val hex = digest.toHexString(0, 12)
        return File(storageDir, "$LEGACY_FILE_PREFIX$hex$LEGACY_FILE_SUFFIX")
    }

    private data class ResolvedItineraryFiles(
        val primaryFile: File,
        val legacyFile: File,
    )

    private fun resolveFiles(accountScope: String): ResolvedItineraryFiles? {
        val primary = fileForAccount(accountScope) ?: return null
        return ResolvedItineraryFiles(
            primaryFile = primary,
            legacyFile = legacyFileForScope(accountScope),
        )
    }

    private fun migrateLegacyFileLocked(
        legacyFile: File,
        canonicalFile: File,
    ) {
        val canonicalDir = canonicalFile.parentFile ?: return
        if (!canonicalDir.isDirectory && !canonicalDir.mkdirs()) return
        var moved = runCatching { legacyFile.renameTo(canonicalFile) }.getOrDefault(false)
        if (!moved) {
            val tmp = File(canonicalDir, "${canonicalFile.name}$TMP_SUFFIX")
            moved = runCatching {
                val _ = legacyFile.copyTo(tmp, overwrite = true)
                if (tmp.renameTo(canonicalFile)) {
                    val _ = legacyFile.delete()
                    true
                } else {
                    val _ = tmp.delete()
                    false
                }
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
        }
        if (moved) {
            AccountGridStorageHelper.pruneEmptyParents(storageDir, legacyFile.parentFile)
        }
    }

    private fun perGridBytesOnDiskLocked(): Map<String, Long> = AccountGridStorageHelper.perCanonicalGridBytesOnDisk(storageDir, targetFileName = ITINERARIES_FILENAME)

    private fun sharedLegacyBytesOnDiskLocked(): Long {
        if (!storageDir.isDirectory) return 0L
        val children = storageDir.listFiles() ?: return 0L
        var total = 0L
        for (child in children) {
            if (child.isFile && child.name.startsWith(LEGACY_FILE_PREFIX) && child.name.endsWith(LEGACY_FILE_SUFFIX)) {
                total += child.length().coerceAtLeast(0L)
            } else if (child.isDirectory) {
                val flatFile = File(child, ITINERARIES_FILENAME)
                if (flatFile.isFile) {
                    total += flatFile.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    @Serializable
    private data class StopDto(
        val id: String,
        val title: String,
        val regionName: String,
        val x: Int = 128,
        val y: Int = 128,
        val z: Int = 30,
        val slurl: String = "",
        val gridScope: String = "",
        val landmarkAssetId: String? = null,
        val status: String = HopStopStatus.PENDING.name,
        val visitedAtMs: Long? = null,
        val clueText: String? = null,
        val primSearchKeyword: String? = null,
        val maxPriceLinden: Int? = null,
        val prizeClaimed: Boolean = false,
        val eventEndsAtMs: Long? = null,
    )

    @Serializable
    private data class ItineraryDto(
        val id: String,
        val name: String,
        val stops: List<StopDto> = emptyList(),
        val createdAtMs: Long = 0L,
        val updatedAtMs: Long = 0L,
        val eventEndsAtMs: Long? = null,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val itineraries: List<ItineraryDto> = emptyList(),
        val activeItineraryId: String? = null,
        val activePaused: Boolean = false,
    )

    companion object {
        private const val DIRECTORY_NAME = "hop_itineraries"
        const val ITINERARIES_FILENAME = "itineraries.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        private const val LEGACY_FILE_PREFIX = "itineraries_"
        private const val LEGACY_FILE_SUFFIX = ".json"
        private const val TMP_SUFFIX = ".tmp"
        const val CURRENT_SCHEMA_VERSION: Int = 1

        /** Truncated SHA-256 hex for non-canonical account scopes so raw names never reach disk. */
        internal fun accountDirName(accountScope: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accountScope.trim().lowercase(Locale.US).toByteArray(Charsets.UTF_8))
            return digest.toHexString(0, 16)
        }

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

        fun encode(snapshot: HopItinerarySnapshot): String {
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                itineraries = snapshot.itineraries.map { item ->
                    ItineraryDto(
                        id = item.id,
                        name = item.name,
                        stops = item.stops.map { stop ->
                            StopDto(
                                id = stop.id,
                                title = stop.title,
                                regionName = stop.regionName,
                                x = stop.x,
                                y = stop.y,
                                z = stop.z,
                                slurl = stop.slurl,
                                gridScope = stop.gridScope,
                                landmarkAssetId = stop.landmarkAssetId,
                                status = stop.status.name,
                                visitedAtMs = stop.visitedAtMs,
                                clueText = stop.clueText?.trim()?.takeIf { it.isNotEmpty() },
                                primSearchKeyword = stop.primSearchKeyword?.trim()?.takeIf { it.isNotEmpty() },
                                maxPriceLinden = stop.maxPriceLinden?.takeIf { it >= 0 },
                                prizeClaimed = stop.prizeClaimed,
                                eventEndsAtMs = stop.eventEndsAtMs?.takeIf { it > 0L },
                            )
                        },
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                        eventEndsAtMs = item.eventEndsAtMs?.takeIf { it > 0L },
                    )
                },
                activeItineraryId = snapshot.activeItineraryId,
                activePaused = snapshot.activePaused,
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        fun decode(raw: String): HopItinerarySnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val itineraries = dto.itineraries.map { item ->
                HopItinerary(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    name = item.name.trim().ifEmpty { "Hop Tour" },
                    stops = item.stops.map { stop ->
                        val parsedStatus = runCatching { HopStopStatus.valueOf(stop.status) }
                            .getOrDefault(HopStopStatus.PENDING)
                        HopItineraryStop(
                            id = stop.id.ifBlank { UUID.randomUUID().toString() },
                            title = stop.title.trim().ifEmpty { stop.regionName },
                            regionName = stop.regionName.trim(),
                            x = stop.x,
                            y = stop.y,
                            z = stop.z,
                            slurl = stop.slurl.ifBlank {
                                HopTourShareCodec.canonicalSlurl(stop.regionName, stop.x, stop.y, stop.z)
                            },
                            gridScope = stop.gridScope,
                            landmarkAssetId = stop.landmarkAssetId,
                            status = parsedStatus,
                            visitedAtMs = stop.visitedAtMs,
                            clueText = stop.clueText?.trim()?.takeIf { it.isNotEmpty() },
                            primSearchKeyword = stop.primSearchKeyword?.trim()?.takeIf { it.isNotEmpty() },
                            maxPriceLinden = stop.maxPriceLinden?.takeIf { it >= 0 },
                            prizeClaimed = stop.prizeClaimed,
                            eventEndsAtMs = stop.eventEndsAtMs?.takeIf { it > 0L },
                        )
                    },
                    createdAtMs = item.createdAtMs,
                    updatedAtMs = item.updatedAtMs,
                    eventEndsAtMs = item.eventEndsAtMs?.takeIf { it > 0L },
                )
            }
            val validActiveId = dto.activeItineraryId?.takeIf { id -> itineraries.any { it.id == id } }
            return HopItinerarySnapshot(
                itineraries = itineraries,
                activeItineraryId = validActiveId,
                activePaused = validActiveId != null && dto.activePaused,
            )
        }
    }
}
