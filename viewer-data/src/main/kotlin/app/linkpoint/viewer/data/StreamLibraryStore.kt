package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.UUID

/**
 * A single heard-track record persisted in the local track journal when [app.linkpoint.viewer.audio.StreamPlayer]
 * emits a non-empty ICY or MediaMetadata title.
 */
data class TrackJournalEntry(
    val id: String,
    val title: String,
    val station: String? = null,
    val streamUrl: String,
    val recordedAtMs: Long,
    val parcelName: String? = null,
    val regionName: String? = null,
)

/**
 * A resident-saved DJ, club, or radio stream bookmark that can be replayed from `SoundScreen` or
 * browsed and played from Android Auto's Favorites folder.
 */
data class StreamBookmark(
    val id: String,
    val label: String,
    val url: String,
    val createdAtMs: Long,
    val lastPlayedAtMs: Long? = null,
)

/** Immutable snapshot of persisted track history (newest-first) and stream bookmarks. */
data class StreamLibrarySnapshot(
    val trackJournal: List<TrackJournalEntry> = emptyList(),
    val bookmarks: List<StreamBookmark> = emptyList(),
)

/**
 * Clean-room `kotlinx.serialization.json` codec and pure journal/bookmark transformation helpers for
 * [StreamLibraryStore].
 *
 * Enforces fail-closed decoding: malformed JSON, unsupported schema versions, or non-object roots
 * return `null` instead of throwing. Bookmark URLs are validated with
 * [StreamUrlResolver.isPlayableHttpUrl] and [ParcelMediaHttpGuard.isAllowedParcelMediaUrl].
 */
object StreamLibraryCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1
    const val MAX_JOURNAL_ENTRIES: Int = 200
    const val MAX_BOOKMARKS: Int = 200

    private const val FIELD_SCHEMA_VERSION = "schemaVersion"
    private const val FIELD_TRACK_JOURNAL = "trackJournal"
    private const val FIELD_BOOKMARKS = "bookmarks"

    private const val FIELD_ID = "id"
    private const val FIELD_TITLE = "title"
    private const val FIELD_STATION = "station"
    private const val FIELD_STREAM_URL = "streamUrl"
    private const val FIELD_RECORDED_AT_MS = "recordedAtMs"
    private const val FIELD_PARCEL_NAME = "parcelName"
    private const val FIELD_REGION_NAME = "regionName"

    private const val FIELD_LABEL = "label"
    private const val FIELD_URL = "url"
    private const val FIELD_CREATED_AT_MS = "createdAtMs"
    private const val FIELD_LAST_PLAYED_AT_MS = "lastPlayedAtMs"

    @OptIn(ExperimentalSerializationApi::class)
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    @Serializable
    internal data class TrackJournalEntryDto(
        val id: String,
        val title: String,
        val station: String? = null,
        val streamUrl: String,
        val recordedAtMs: Long,
        val parcelName: String? = null,
        val regionName: String? = null,
    )

    @Serializable
    private data class StreamBookmarkDto(
        val id: String,
        val label: String,
        val url: String,
        val createdAtMs: Long,
        val lastPlayedAtMs: Long? = null,
    )

    @Serializable
    private data class StreamLibrarySnapshotDto(
        val schemaVersion: Int,
        val trackJournal: List<TrackJournalEntryDto>,
        val bookmarks: List<StreamBookmarkDto>,
    )

    fun encode(snapshot: StreamLibrarySnapshot): String {
        val dto = StreamLibrarySnapshotDto(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            trackJournal = encodeJournalDtos(snapshot.trackJournal),
            bookmarks = snapshot.bookmarks
                .take(MAX_BOOKMARKS)
                .map { bookmark ->
                    StreamBookmarkDto(
                        id = bookmark.id,
                        label = bookmark.label,
                        url = bookmark.url,
                        createdAtMs = bookmark.createdAtMs,
                        lastPlayedAtMs = bookmark.lastPlayedAtMs,
                    )
                },
        )
        return json.encodeToString(StreamLibrarySnapshotDto.serializer(), dto)
    }

    /**
     * Decodes a persisted JSON string into a [StreamLibrarySnapshot], or returns `null` when the
     * payload is malformed, uses an unsupported schema version, or lacks valid top-level arrays.
     */
    fun decode(raw: String): StreamLibrarySnapshot? = runCatching {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
        if (FIELD_SCHEMA_VERSION !in root) return@runCatching null
        val version = (root[FIELD_SCHEMA_VERSION] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.intOrNull
            ?: -1
        if (version != CURRENT_SCHEMA_VERSION) return@runCatching null

        val journalArray = root[FIELD_TRACK_JOURNAL] as? JsonArray ?: return@runCatching null
        val bookmarksArray = root[FIELD_BOOKMARKS] as? JsonArray ?: return@runCatching null

        val journal = decodeJournalArray(journalArray)

        val bookmarks = buildList {
            for (elem in bookmarksArray) {
                if (size >= MAX_BOOKMARKS) break
                val obj = elem as? JsonObject ?: continue
                val id = obj.optNonBlankString(FIELD_ID) ?: continue
                val label = obj.optNonBlankString(FIELD_LABEL) ?: continue
                val url = obj.optNonBlankString(FIELD_URL) ?: continue
                if (!isAllowedBookmarkUrl(url)) continue
                val createdAtMs = obj.optValidLong(FIELD_CREATED_AT_MS) ?: continue
                val lastPlayedAtMs = obj.optValidLong(FIELD_LAST_PLAYED_AT_MS)
                add(
                    StreamBookmark(
                        id = id,
                        label = label,
                        url = url,
                        createdAtMs = createdAtMs,
                        lastPlayedAtMs = lastPlayedAtMs,
                    ),
                )
            }
        }

        StreamLibrarySnapshot(trackJournal = journal, bookmarks = bookmarks)
    }.getOrNull()

    /** True when [url] passes both [StreamUrlResolver.isPlayableHttpUrl] and [ParcelMediaHttpGuard]. */
    fun isAllowedBookmarkUrl(url: String): Boolean {
        val clean = url.trim()
        return StreamUrlResolver.isPlayableHttpUrl(clean) &&
            ParcelMediaHttpGuard.isAllowedParcelMediaUrl(clean)
    }

    /**
     * Prepends a new [TrackJournalEntry] to [journal] (newest-first), deduplicating consecutive
     * identical titles on the same stream URL and trimming the journal to [maxEntries].
     */
    fun appendTrack(
        journal: List<TrackJournalEntry>,
        title: String,
        station: String?,
        streamUrl: String,
        recordedAtMs: Long,
        parcelName: String?,
        regionName: String?,
        maxEntries: Int = MAX_JOURNAL_ENTRIES,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): List<TrackJournalEntry> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return journal
        val cleanUrl = streamUrl.trim()
        val cleanStation = station?.trim()?.takeIf { it.isNotEmpty() }
        val cleanParcel = parcelName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() }

        val latest = journal.firstOrNull()
        if (latest != null && latest.title == cleanTitle && latest.streamUrl == cleanUrl) {
            if (latest.station == null && cleanStation != null) {
                return listOf(latest.copy(station = cleanStation)) + journal.drop(1)
            }
            return journal
        }

        val entry = TrackJournalEntry(
            id = idGenerator(),
            title = cleanTitle,
            station = cleanStation,
            streamUrl = cleanUrl,
            recordedAtMs = recordedAtMs,
            parcelName = cleanParcel,
            regionName = cleanRegion,
        )
        return (listOf(entry) + journal).take(maxEntries.coerceAtLeast(1))
    }

    internal fun encodeJournalDtos(entries: List<TrackJournalEntry>): List<TrackJournalEntryDto> = entries
        .take(MAX_JOURNAL_ENTRIES)
        .map { entry ->
            TrackJournalEntryDto(
                id = entry.id,
                title = entry.title,
                station = entry.station,
                streamUrl = entry.streamUrl,
                recordedAtMs = entry.recordedAtMs,
                parcelName = entry.parcelName,
                regionName = entry.regionName,
            )
        }

    internal fun decodeJournalArray(journalArray: JsonArray): List<TrackJournalEntry> = buildList {
        for (elem in journalArray) {
            if (size >= MAX_JOURNAL_ENTRIES) break
            val obj = elem as? JsonObject ?: continue
            val id = obj.optNonBlankString(FIELD_ID) ?: continue
            val title = obj.optNonBlankString(FIELD_TITLE) ?: continue
            val streamUrl = obj.optString(FIELD_STREAM_URL).trim()
            val recordedAtMs = obj.optValidLong(FIELD_RECORDED_AT_MS) ?: continue
            add(
                TrackJournalEntry(
                    id = id,
                    title = title,
                    station = obj.optNonBlankString(FIELD_STATION),
                    streamUrl = streamUrl,
                    recordedAtMs = recordedAtMs,
                    parcelName = obj.optNonBlankString(FIELD_PARCEL_NAME),
                    regionName = obj.optNonBlankString(FIELD_REGION_NAME),
                ),
            )
        }
    }

    private fun JsonObject.optString(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""

    private fun JsonObject.optNonBlankString(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.optValidLong(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull?.takeIf { it != Long.MIN_VALUE }
}

/**
 * Clean-room `kotlinx.serialization.json` codec for per-account [TrackJournalStore] files.
 *
 * Enforces fail-closed decoding: malformed JSON, unsupported schema versions, or missing `entries`
 * arrays return `null` instead of throwing.
 */
object TrackJournalCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1

    private const val FIELD_SCHEMA_VERSION = "schemaVersion"
    private const val FIELD_ENTRIES = "entries"

    @Serializable
    private data class TrackJournalFileDto(
        val schemaVersion: Int,
        val entries: List<StreamLibraryCodec.TrackJournalEntryDto>,
    )

    fun encode(entries: List<TrackJournalEntry>): String {
        val dto = TrackJournalFileDto(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            entries = StreamLibraryCodec.encodeJournalDtos(entries),
        )
        return StreamLibraryCodec.json.encodeToString(TrackJournalFileDto.serializer(), dto)
    }

    fun decode(raw: String): List<TrackJournalEntry>? = runCatching {
        val root = StreamLibraryCodec.json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
        if (FIELD_SCHEMA_VERSION !in root) return@runCatching null
        val version = (root[FIELD_SCHEMA_VERSION] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.intOrNull
            ?: -1
        if (version != CURRENT_SCHEMA_VERSION) return@runCatching null
        val entriesArray = root[FIELD_ENTRIES] as? JsonArray ?: return@runCatching null
        StreamLibraryCodec.decodeJournalArray(entriesArray)
    }.getOrNull()
}

/**
 * Atomic disk store for global saved stream bookmarks (`filesDir/stream_library.json`).
 *
 * Writes go to a sibling temporary file (`<name>.tmp`) and are renamed into place so a crash
 * mid-write never leaves a torn JSON file. Loads fail closed and return an empty
 * [StreamLibrarySnapshot] when the file is absent, unreadable, or corrupt.
 *
 * On upgrade from legacy builds that stored `trackJournal` entries in the global file, [load]
 * strips any legacy unattributed `trackJournal` entries without migrating them into an account
 * scope and atomically rewrites the file with only valid bookmarks.
 */
class StreamLibraryStore(
    private val storageFile: File,
    override val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) : GovernedDiskStore {
    private val lock = Any()
    private var reclamationEpochCounter: Long = 0L

    /**
     * Monotonic reclamation epoch incremented whenever [reclaimBytes] frees bytes from disk.
     * Callers can pass this token to [save] via `expectedReclamationEpoch` to prevent an
     * in-flight async save from resurrecting reclaimed bookmarks.
     */
    fun reclamationEpoch(): Long = synchronized(lock) { reclamationEpochCounter }

    /** Total bytes currently occupied by `stream_library.json` on disk. */
    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Stream library bookmarks are global rather than grid-scoped. */
    override fun perGridBytesOnDisk(): Map<String, Long> = emptyMap()

    /** Total global bytes occupied by `stream_library.json` on disk. */
    override fun sharedLegacyBytesOnDisk(): Long = totalBytesOnDisk()

    /**
     * Loads the persisted [StreamLibrarySnapshot] from disk.
     * Never throws; returns an empty snapshot when the file is missing or corrupt.
     * Any legacy `trackJournal` entries present in `stream_library.json` are scrubbed from disk.
     */
    fun load(): StreamLibrarySnapshot = synchronized(lock) {
        if (!storageFile.isFile) return StreamLibrarySnapshot()
        val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return StreamLibrarySnapshot()
        val decoded = StreamLibraryCodec.decode(raw) ?: return StreamLibrarySnapshot()
        if (decoded.trackJournal.isNotEmpty()) {
            val scrubbed = StreamLibrarySnapshot(
                trackJournal = emptyList(),
                bookmarks = decoded.bookmarks,
            )
            val _ = saveLocked(scrubbed)
            return@synchronized scrubbed
        }
        decoded
    }

    /**
     * Atomically writes [snapshot]'s bookmarks to disk via a sibling temp file, always clearing
     * `trackJournal` in the global file and enforcing [maxTotalBytes]. When
     * [expectedReclamationEpoch] is provided and no longer matches the current epoch, skips the
     * write and returns `false` so stale saves cannot resurrect reclaimed bookmarks. Returns
     * `false` on any I/O failure without destroying a previously saved file.
     */
    fun save(
        snapshot: StreamLibrarySnapshot,
        expectedReclamationEpoch: Long? = null,
    ): Boolean = synchronized(lock) {
        if (expectedReclamationEpoch != null && expectedReclamationEpoch != reclamationEpochCounter) {
            return@synchronized false
        }
        val bookmarksOnly = StreamLibrarySnapshot(
            trackJournal = emptyList(),
            bookmarks = snapshot.bookmarks,
        )
        saveLocked(bookmarksOnly)
    }

    /**
     * Reclaims at least [bytesToFree] bytes of persisted stream bookmarks by evicting the oldest
     * bookmarks first (by `lastPlayedAtMs ?: createdAtMs`), deleting `stream_library.json` if all
     * bookmarks are removed.
     */
    override fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult = reclaimBytes(bytesToFree = bytesToFree, onReclaimed = null)

    /**
     * Reclaims at least [bytesToFree] bytes of persisted stream bookmarks and invokes
     * [onReclaimed] with the remaining snapshot strictly after releasing the internal store lock
     * when any bytes were freed.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        onReclaimed: ((StreamLibrarySnapshot) -> Unit)? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        var remainingSnapshot: StreamLibrarySnapshot? = null
        val result = synchronized(lock) {
            if (!storageFile.isFile) return@synchronized PurgeResult()
            val beforeBytes = storageFile.length().coerceAtLeast(0L)
            val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrNull()
            val decoded = raw?.let(StreamLibraryCodec::decode)
            if (decoded == null || decoded.bookmarks.isEmpty()) {
                val deleted = runCatching { storageFile.delete() }.getOrDefault(false)
                if (deleted) {
                    reclamationEpochCounter += 1L
                    remainingSnapshot = StreamLibrarySnapshot()
                    return@synchronized PurgeResult(filesRemoved = 1, bytesFreed = beforeBytes)
                }
                return@synchronized PurgeResult()
            }
            val evictionOrder = decoded.bookmarks.sortedWith(
                compareBy<StreamBookmark> { it.lastPlayedAtMs ?: it.createdAtMs }
                    .thenBy { it.createdAtMs }
                    .thenBy { it.id },
            )
            val remaining = decoded.bookmarks.toMutableList()
            var currentBytes = beforeBytes
            for (victim in evictionOrder) {
                if ((beforeBytes - currentBytes) >= bytesToFree) break
                val _ = remaining.removeAll { it.id == victim.id }
                if (remaining.isEmpty()) {
                    val _ = runCatching { storageFile.delete() }
                    currentBytes = if (storageFile.isFile) storageFile.length().coerceAtLeast(0L) else 0L
                    break
                } else {
                    val nextSnapshot = StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = remaining)
                    if (!writeSnapshotFileLocked(nextSnapshot)) break
                    currentBytes = if (storageFile.isFile) storageFile.length().coerceAtLeast(0L) else 0L
                }
            }
            val freed = (beforeBytes - currentBytes).coerceAtLeast(0L)
            if (freed > 0L) {
                reclamationEpochCounter += 1L
                remainingSnapshot = StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = remaining.toList())
            }
            PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
        }
        val snapshotToNotify = remainingSnapshot
        if (result.bytesFreed > 0L && snapshotToNotify != null) {
            onReclaimed?.invoke(snapshotToNotify)
        }
        return result
    }

    private fun totalBytesOnDiskLocked(): Long = if (storageFile.isFile) storageFile.length().coerceAtLeast(0L) else 0L

    private fun saveLocked(snapshot: StreamLibrarySnapshot): Boolean {
        val bounded = enforceByteCapOnSnapshot(snapshot)
        return writeSnapshotFileLocked(bounded)
    }

    private fun enforceByteCapOnSnapshot(snapshot: StreamLibrarySnapshot): StreamLibrarySnapshot {
        val budget = maxTotalBytes
        if (budget <= 0L || snapshot.bookmarks.isEmpty()) return snapshot
        if (StreamLibraryCodec.encode(snapshot).toByteArray(Charsets.UTF_8).size.toLong() <= budget) {
            return snapshot
        }
        val evictionOrder = snapshot.bookmarks.sortedWith(
            compareBy<StreamBookmark> { it.lastPlayedAtMs ?: it.createdAtMs }
                .thenBy { it.createdAtMs }
                .thenBy { it.id },
        )
        val remaining = snapshot.bookmarks.toMutableList()
        for (victim in evictionOrder) {
            if (remaining.isEmpty()) break
            val _ = remaining.removeAll { it.id == victim.id }
            val candidate = StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = remaining.toList())
            if (StreamLibraryCodec.encode(candidate).toByteArray(Charsets.UTF_8).size.toLong() <= budget) {
                return candidate
            }
        }
        return StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = emptyList())
    }

    private fun writeSnapshotFileLocked(snapshot: StreamLibrarySnapshot): Boolean = runCatching {
        val dir = storageFile.parentFile ?: return@runCatching false
        if (!dir.isDirectory && !dir.mkdirs()) return@runCatching false
        val tmp = File(dir, storageFile.name + TMP_SUFFIX)
        val encoded = StreamLibraryCodec.encode(snapshot)
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            val _ = storageFile.delete()
            if (!tmp.renameTo(storageFile)) {
                val _ = tmp.delete()
                return@runCatching false
            }
        }
        true
    }.getOrDefault(false)

    companion object {
        private const val FILE_NAME = "stream_library.json"
        private const val TMP_SUFFIX = ".tmp"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 512L * 1024L

        fun defaultFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)
    }
}

/**
 * Per-account partitioned disk store for [TrackJournalEntry] listening history.
 *
 * Disk layout (matching [SnapshotJournalStore]):
 * - `<rootDir>/<sanitizedAccountScope>/journal.json`
 *
 * Every read, write, and cleanup operation is scoped by a canonical account key produced via
 * [Prefs.canonicalAccountScope], guaranteeing strict multi-account and multi-grid isolation.
 * Writes use atomic sibling temp-file renames and loads fail closed to an empty list.
 */
class TrackJournalStore(
    private val rootDir: File,
) {
    private val lock = Any()
    private val reclamationEpochs = HashMap<String, Long>()

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun journalFile(accountScope: String): File = File(accountDirectory(accountScope), JOURNAL_FILE_NAME)

    /**
     * Monotonic per-account reclamation epoch incremented whenever [accountScope]'s persisted
     * journal is reclaimed or cleared on disk. Callers can pass this value to [save] via
     * `expectedReclamationEpoch` to prevent an in-flight write from resurrecting a deleted journal.
     */
    fun reclamationEpoch(accountScope: String): Long {
        if (accountScope.isBlank()) return 0L
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) { reclamationEpochs[scope] ?: 0L }
    }

    /**
     * Loads the persisted [TrackJournalEntry] list for [accountScope].
     * Never throws; returns an empty list when [accountScope] is blank or the file is missing/corrupt.
     */
    fun load(accountScope: String): List<TrackJournalEntry> {
        if (accountScope.isBlank()) return emptyList()
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val file = File(File(rootDir, scope), JOURNAL_FILE_NAME)
            if (!file.isFile) return@synchronized emptyList()
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@synchronized emptyList()
            TrackJournalCodec.decode(raw) ?: emptyList()
        }
    }

    /**
     * Atomically writes [entries] for [accountScope] via a sibling temp file.
     * When [entries] is empty, deletes the journal file and prunes the empty account directory.
     * When [expectedReclamationEpoch] is provided and no longer matches the current epoch for
     * [accountScope], skips the write and returns `false` so stale saves cannot resurrect a
     * reclaimed journal.
     * Returns `false` when [accountScope] is blank or on any I/O failure.
     */
    fun save(
        accountScope: String,
        entries: List<TrackJournalEntry>,
        expectedReclamationEpoch: Long? = null,
    ): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val currentEpoch = reclamationEpochs[scope] ?: 0L
            if (expectedReclamationEpoch != null && expectedReclamationEpoch != currentEpoch) {
                return@synchronized false
            }
            val accDir = File(rootDir, scope)
            val target = File(accDir, JOURNAL_FILE_NAME)
            if (entries.isEmpty()) {
                val deleted = runCatching { !target.exists() || target.delete() }.getOrDefault(false)
                pruneEmptyAccountDirLocked(accDir)
                return@synchronized deleted
            }
            runCatching {
                if (!accDir.isDirectory && !accDir.mkdirs()) return@runCatching false
                val tmp = File(accDir, JOURNAL_FILE_NAME + TMP_SUFFIX)
                val encoded = TrackJournalCodec.encode(entries)
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    val _ = target.delete()
                    if (!tmp.renameTo(target)) {
                        val _ = tmp.delete()
                        return@runCatching false
                    }
                }
                true
            }.getOrDefault(false)
        }
    }

    /** Deletes all persisted track journal files for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val deleted = AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
            if (deleted) {
                bumpReclamationEpochLocked(scope)
            }
            deleted
        }
    }

    /**
     * Deletes all track journal directories belonging to accounts on [gridKey] (matching either
     * canonical `<gridCacheKey>_<hash>` or `<safeGridKey>`/`<safeGridKey>_*` directories).
     */
    fun clearGrid(gridKey: String): Int {
        if (gridKey.isBlank()) return 0
        return synchronized(lock) {
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridKey,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
                onDeleted = { child -> bumpReclamationEpochLocked(child.name) },
            )
        }
    }

    /** Deletes all track journal directories across all grids under [rootDir]. */
    fun clearAllGrids(): Int = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0
        var count = 0
        rootDir.listFiles()?.forEach { child ->
            if (child.deleteRecursively()) {
                bumpReclamationEpochLocked(child.name)
                count++
            }
        }
        count
    }

    /** Total bytes currently occupied by persisted track journal files across all accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return@synchronized 0L
        var total = 0L
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val file = File(dir, JOURNAL_FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /** Per-grid bytes currently occupied by track journal files grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = JOURNAL_FILE_NAME)
    }

    /**
     * Reclaims up to [bytesToFree] bytes of persisted track journals by deleting the oldest
     * `journal.json` files first and pruning empty account directories.
     *
     * When [onAccountReclaimed] is supplied, it is invoked once per deleted account directory name
     * strictly *after* [lock] is released so callers can clear in-memory state without lock-order
     * inversion.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        onAccountReclaimed: ((String) -> Unit)? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val reclaimedScopes = ArrayList<String>()
        val result = synchronized(lock) {
            if (!rootDir.isDirectory) return@synchronized PurgeResult()
            val candidates = rootDir.listFiles()
                ?.asSequence()
                ?.filter { it.isDirectory }
                ?.mapNotNull { accountDir ->
                    val journalFile = File(accountDir, JOURNAL_FILE_NAME)
                    if (journalFile.isFile) {
                        Triple(journalFile, journalFile.lastModified(), journalFile.length().coerceAtLeast(0L))
                    } else {
                        null
                    }
                }
                ?.sortedBy { it.second }
                ?.toList()
                .orEmpty()
            if (candidates.isEmpty()) return@synchronized PurgeResult()
            var filesRemoved = 0
            var bytesFreed = 0L
            for ((file, _, sizeBytes) in candidates) {
                if (bytesFreed >= bytesToFree) break
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += sizeBytes
                    val accountDir = file.parentFile
                    if (accountDir != null) {
                        bumpReclamationEpochLocked(accountDir.name)
                        val _ = reclaimedScopes.add(accountDir.name)
                        pruneEmptyAccountDirLocked(accountDir)
                    }
                }
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
        if (onAccountReclaimed != null) {
            for (scope in reclaimedScopes) {
                onAccountReclaimed(scope)
            }
        }
        return result
    }

    private fun bumpReclamationEpochLocked(scope: String) {
        val next = (reclamationEpochs[scope] ?: 0L) + 1L
        val _ = reclamationEpochs.put(scope, next)
    }

    private fun pruneEmptyAccountDirLocked(accountDir: File) {
        if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
            val _ = accountDir.delete()
        }
    }

    companion object {
        const val ROOT_DIR_NAME: String = "track_journal"
        const val JOURNAL_FILE_NAME: String = "journal.json"
        private const val TMP_SUFFIX = ".tmp"

        fun defaultRootDir(context: Context): File = File(context.applicationContext.filesDir, ROOT_DIR_NAME)

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope)

        /** True when [accountScope] belongs to [gridKey]. */
        fun matchesGrid(accountScope: String, gridKey: String): Boolean {
            if (accountScope.isBlank() || gridKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(sanitizeScope(accountScope), gridKey, ::sanitizeScope)
        }
    }
}
