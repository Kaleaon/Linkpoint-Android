package app.linkpoint.core.cache

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Metadata and raw prefix payload for a partially downloaded asset stored atomically in [DiskByteCache].
 *
 * @property data Raw prefix bytes starting at offset 0.
 * @property storedBytes Number of valid prefix bytes stored (always equals `data.size`).
 * @property totalBytes Known complete asset size in bytes, or `-1L` when unknown.
 * @property isComplete True once the full asset has been received.
 */
data class PartialCacheEntry(
    val data: ByteArray,
    val storedBytes: Int = data.size,
    val totalBytes: Long = -1L,
    val isComplete: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PartialCacheEntry) return false
        return storedBytes == other.storedBytes &&
            totalBytes == other.totalBytes &&
            isComplete == other.isComplete &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = data.contentHashCode()
        result = 31 * result + storedBytes
        result = 31 * result + totalBytes.hashCode()
        result = 31 * result + isComplete.hashCode()
        return result
    }
}

/**
 * Thread-safe persistent LRU disk cache backed by atomic `.tmp` -> `.dat` file writes.
 * Safe for pure-JVM unit tests as well as Android app-private internal/external cache dirs.
 */
class DiskByteCache(
    initialDir: File,
    initialMaxBytes: Long,
    initialEnabled: Boolean = true,
    eagerScan: Boolean = true,
) {
    private data class Entry(
        val fileName: String,
        val sizeBytes: Long,
        var lastAccessMs: Long,
        var lastTouchDiskMs: Long = lastAccessMs,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>(128, 0.75f, true)
    private var dir: File = initialDir
    private var maxBytes: Long = initialMaxBytes.coerceAtLeast(0L)
    private var bytesUsed: Long = 0L
    private var hits: Long = 0L
    private var misses: Long = 0L
    private var dirGeneration: Long = 0L

    @Volatile private var indexed: Boolean = false
    private val tmpCounter = AtomicLong(0L)
    private val activeTmpFiles = ConcurrentHashMap.newKeySet<String>()

    @Volatile var enabled: Boolean = initialEnabled

    @Volatile
    internal var deleteFileAction: (File) -> Boolean = { it.delete() }

    @Volatile
    internal var deleteTreeAction: (File) -> Boolean = { it.deleteRecursively() }

    /** Optional hook invoked after a new entry is persisted so background monitors can schedule threshold checks. */
    @Volatile var onBytesWritten: ((bytesWritten: Long) -> Unit)? = null

    /** Optional read-through hook for in-flight background writes not yet flushed to disk. */
    @Volatile internal var pendingReader: ((key: String) -> ByteArray?)? = null

    /** Optional hook to drop an in-flight background write for [key] when explicitly removed. */
    @Volatile internal var pendingRemover: ((key: String, expectedDirGeneration: Long?) -> Unit)? = null

    /** Optional async write-behind hook; returns true when the write was accepted for background persistence. */
    @Volatile internal var backgroundWriter: (
        (key: String, data: ByteArray, timestampMs: Long, expectedDirGeneration: Long?) -> Boolean
    )? = null

    /** Optional predicate returning true while disk writes must be paused due to low free disk space. */
    @Volatile var isDiskPressureActive: () -> Boolean = { false }

    init {
        if (eagerScan) {
            ensureIndexed()
        }
    }

    fun isIndexed(): Boolean = indexed

    /**
     * Scans the backing directory (if not already indexed), merges any entries written during startup,
     * and enforces the current [maxBytes] limit. All directory I/O and file deletions run outside [lock].
     */
    fun ensureIndexed() {
        if (indexed) return
        val (targetDir, generation) = synchronized(lock) {
            if (indexed) return
            dir to dirGeneration
        }

        val scanned = scanDirectoryOffLock(targetDir)
        val victims = synchronized(lock) {
            if (dirGeneration != generation || indexed) return
            val startupEntries = ArrayList(entries.values)
            val startupNames = HashSet<String>(startupEntries.size)
            for (e in startupEntries) {
                startupNames.add(e.fileName)
            }
            entries.clear()
            bytesUsed = 0L
            for (entry in scanned) {
                if (entry.fileName !in startupNames) {
                    entries[entry.fileName] = entry
                    bytesUsed += entry.sizeBytes
                }
            }
            for (entry in startupEntries) {
                entries[entry.fileName] = entry
                bytesUsed += entry.sizeBytes
            }
            indexed = true
            collectTrimVictimsLocked(maxBytes).second
        }
        deleteFiles(victims)
    }

    fun directory(): File = synchronized(lock) { dir }

    fun dirGeneration(): Long = synchronized(lock) { dirGeneration }

    fun maxBytes(): Long = synchronized(lock) { maxBytes }

    fun bytesUsed(): Long = synchronized(lock) { bytesUsed }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun statsSnapshot(): StatsSnapshot = synchronized(lock) {
        StatsSnapshot(
            bytesUsed = bytesUsed,
            limitBytes = maxBytes,
            entryCount = entries.size,
            hits = hits,
            misses = misses,
            enabled = enabled,
        )
    }

    data class StatsSnapshot(
        val bytesUsed: Long,
        val limitBytes: Long,
        val entryCount: Int,
        val hits: Long,
        val misses: Long,
        val enabled: Boolean,
    )

    fun setMaxBytes(newMaxBytes: Long) {
        val victims = synchronized(lock) {
            maxBytes = newMaxBytes.coerceAtLeast(0L)
            collectTrimVictimsLocked(maxBytes).second
        }
        deleteFiles(victims)
    }

    fun switchDirectory(newDir: File, clearPreviousDir: Boolean = true) {
        val oldDir = synchronized(lock) {
            if (dir.absolutePath == newDir.absolutePath) return
            val previous = dir
            dir = newDir
            entries.clear()
            bytesUsed = 0L
            dirGeneration++
            indexed = false
            previous
        }
        if (clearPreviousDir) {
            val failedCount = deleteDirectoryContentsChecked(oldDir, deleteFileAction, deleteTreeAction)
            ensureIndexed()
            if (failedCount > 0) {
                throw IOException("Failed to delete $failedCount cached file(s) from ${oldDir.name}.")
            }
            return
        }
        ensureIndexed()
    }

    fun get(key: String): ByteArray? {
        if (!enabled) return null
        pendingReader?.invoke(key)?.let { pending ->
            synchronized(lock) { hits++ }
            return pending
        }
        val fileName = hashedFileName(key)
        val now = System.currentTimeMillis()
        val entry: Entry?
        val currentDir: File
        val generation: Long
        var shouldTouchDisk = false
        synchronized(lock) {
            entry = entries[fileName]
            currentDir = dir
            generation = dirGeneration
            if (entry == null && indexed) {
                misses++
                return null
            }
            if (entry != null) {
                entry.lastAccessMs = now
                if (now - entry.lastTouchDiskMs >= TOUCH_THROTTLE_MS) {
                    entry.lastTouchDiskMs = now
                    shouldTouchDisk = true
                }
            }
        }

        val file = File(currentDir, fileName)
        val data = try {
            if (!file.isFile) null else file.readBytes()
        } catch (_: Exception) {
            null
        }

        if (data != null) {
            if (shouldTouchDisk) {
                val _ = runCatching { file.setLastModified(now) }
            }
            synchronized(lock) {
                hits++
                if (entry == null && !indexed && dirGeneration == generation && !entries.containsKey(fileName)) {
                    val size = data.size.toLong()
                    entries[fileName] = Entry(fileName, size, now, now)
                    bytesUsed += size
                }
            }
            return data
        }

        synchronized(lock) {
            misses++
            if (entry != null && dirGeneration == generation && entries[fileName] === entry) {
                entries.remove(fileName)
                bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
            }
        }
        return null
    }

    fun contains(key: String): Boolean {
        if (!enabled) return false
        if (pendingReader?.invoke(key) != null) return true
        val fileName = hashedFileName(key)
        val unindexedDir: File? = synchronized(lock) {
            if (entries.containsKey(fileName)) return true
            if (indexed) return false
            dir
        }
        return unindexedDir != null && File(unindexedDir, fileName).isFile
    }

    fun put(
        key: String,
        data: ByteArray,
        timestampMs: Long = System.currentTimeMillis(),
        expectedDirGeneration: Long? = null,
    ) {
        if (!enabled || data.isEmpty() || isDiskPressureActive()) return
        if (expectedDirGeneration != null && dirGeneration() != expectedDirGeneration) return
        val writer = backgroundWriter
        if (writer != null && writer(key, data, timestampMs, expectedDirGeneration)) {
            return
        }
        val _ = putImmediate(key, data, timestampMs, expectedDirGeneration = expectedDirGeneration)
    }

    /** Synchronous disk write used directly or by [BackgroundAssetCacheEngine]'s IO worker. */
    fun putImmediate(
        key: String,
        data: ByteArray,
        timestampMs: Long = System.currentTimeMillis(),
        expectedDirGeneration: Long? = null,
        canPublish: () -> Boolean = { true },
    ): Boolean {
        if (!enabled || data.isEmpty() || isDiskPressureActive()) return false
        val size = data.size.toLong()
        val fileName = hashedFileName(key)
        val (targetDir, generation) = synchronized(lock) {
            if (maxBytes <= 0L || size > maxBytes) return false
            if (expectedDirGeneration != null && dirGeneration != expectedDirGeneration) return false
            if (!canPublish()) return false
            dir to dirGeneration
        }

        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory) return false

        val target = File(targetDir, fileName)
        val tmpName = "$fileName.${tmpCounter.incrementAndGet()}.tmp"
        val tmp = File(targetDir, tmpName)
        activeTmpFiles.add(tmpName)
        val victims = try {
            FileOutputStream(tmp).use { out ->
                out.write(data)
                out.flush()
            }
            val _ = runCatching { tmp.setLastModified(timestampMs) }
            // Publication and index updates share the removal lock. The write-behind
            // request's identity must still be current at the instant of publication.
            synchronized(lock) {
                if (dirGeneration != generation || !enabled || maxBytes <= 0L || size > maxBytes || !canPublish()) {
                    return false
                }
                if (!moveAtomically(tmp, target)) return false
                entries.remove(fileName)?.let { old ->
                    bytesUsed = (bytesUsed - old.sizeBytes).coerceAtLeast(0L)
                }
                entries[fileName] = Entry(fileName, size, timestampMs, timestampMs)
                bytesUsed += size
                collectTrimVictimsLocked(maxBytes).second
            }
        } catch (_: Exception) {
            return false
        } finally {
            val _ = runCatching { tmp.delete() }
            activeTmpFiles.remove(tmpName)
        }
        deleteFiles(victims)
        onBytesWritten?.invoke(size)
        return true
    }

    fun trimToSize(targetBytes: Long): PurgeResult {
        val (result, victims) = synchronized(lock) {
            collectTrimVictimsLocked(targetBytes.coerceAtLeast(0L))
        }
        deleteFiles(victims)
        return result
    }

    /** Evict the least-recently-used entries until at least [bytesToFree] bytes have been reclaimed. */
    fun evictOldest(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val (result, victims) = synchronized(lock) {
            val target = (bytesUsed - bytesToFree).coerceAtLeast(0L)
            collectTrimVictimsLocked(target)
        }
        deleteFiles(victims)
        return result
    }

    /** Purge entries whose last-access timestamp is strictly older than [cutoffEpochMs]. */
    fun purgeOlderThan(cutoffEpochMs: Long): PurgeResult {
        if (cutoffEpochMs <= 0L) return PurgeResult()
        val (result, victims) = synchronized(lock) {
            var removed = 0
            var freed = 0L
            val files = ArrayList<File>()
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val (_, entry) = it.next()
                if (entry.lastAccessMs < cutoffEpochMs) {
                    files.add(File(dir, entry.fileName))
                    bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                    removed++
                    freed += entry.sizeBytes
                    it.remove()
                }
            }
            PurgeResult(removed, freed) to files
        }
        deleteFiles(victims)
        return result
    }

    /**
     * Remove every indexed entry whose cached file name satisfies [predicate], delete the
     * matching files off-lock, and update [bytesUsed].
     */
    fun removeWhere(predicate: (fileName: String) -> Boolean): PurgeResult {
        ensureIndexed()
        val (result, victims) = synchronized(lock) {
            var removed = 0
            var freed = 0L
            val files = ArrayList<File>()
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val (_, entry) = it.next()
                if (predicate(entry.fileName)) {
                    files.add(File(dir, entry.fileName))
                    bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                    removed++
                    freed += entry.sizeBytes
                    it.remove()
                }
            }
            PurgeResult(removed, freed) to files
        }
        deleteFiles(victims)
        return result
    }

    /** Remove a single cached entry identified by raw cache [key], returning true if removed. */
    fun remove(key: String, expectedDirGeneration: Long? = null): Boolean = removeKeys(listOf(key), expectedDirGeneration = expectedDirGeneration).filesRemoved > 0

    /**
     * Persists a partial raw asset prefix keyed by `(id, type)` with prefix metadata
     * (`storedBytes`, `totalBytes`, `isComplete`) atomically via write-temp-then-rename.
     */
    fun putPartial(
        id: UUID,
        type: String,
        entry: PartialCacheEntry,
        timestampMs: Long = System.currentTimeMillis(),
        expectedDirGeneration: Long? = null,
    ) {
        if (!enabled || entry.data.isEmpty() || isDiskPressureActive()) return
        val encoded = encodePartialEntry(entry)
        put(partialKey(id, type), encoded, timestampMs = timestampMs, expectedDirGeneration = expectedDirGeneration)
    }

    /**
     * Synchronous variant of [putPartial] that writes and atomically renames immediately on the
     * calling thread. Returns `true` when persisted.
     */
    fun putPartialImmediate(
        id: UUID,
        type: String,
        entry: PartialCacheEntry,
        timestampMs: Long = System.currentTimeMillis(),
        expectedDirGeneration: Long? = null,
        canPublish: () -> Boolean = { true },
    ): Boolean {
        if (!enabled || entry.data.isEmpty() || isDiskPressureActive()) return false
        val encoded = encodePartialEntry(entry)
        return putImmediate(
            key = partialKey(id, type),
            data = encoded,
            timestampMs = timestampMs,
            expectedDirGeneration = expectedDirGeneration,
            canPublish = canPublish,
        )
    }

    /**
     * Reads a partial raw asset prefix keyed by `(id, type)`, or returns `null` when absent or
     * malformed.
     */
    fun getPartial(id: UUID, type: String): PartialCacheEntry? {
        val raw = get(partialKey(id, type)) ?: return null
        return decodePartialEntry(raw)
    }

    /** Returns `true` if a partial entry exists for `(id, type)`. */
    fun containsPartial(id: UUID, type: String): Boolean = contains(partialKey(id, type))

    /** Removes a partial entry keyed by `(id, type)`. */
    fun removePartial(
        id: UUID,
        type: String,
        expectedDirGeneration: Long? = null,
    ): Boolean = remove(partialKey(id, type), expectedDirGeneration = expectedDirGeneration)

    /**
     * Remove cached entries for all raw cache [keys], dropping any pending background writes,
     * deleting matching `.dat` files off-lock, and updating [bytesUsed].
     */
    fun removeKeys(
        keys: Collection<String>,
        expectedDirGeneration: Long? = null,
    ): PurgeResult {
        if (keys.isEmpty()) return PurgeResult()
        val hashedTargets = HashSet<String>(keys.size * 2)
        for (key in keys) {
            val _ = hashedTargets.add(hashedFileName(key))
        }
        val (result, victims, unindexedCandidates) = synchronized(lock) {
            if (expectedDirGeneration != null && dirGeneration != expectedDirGeneration) {
                return PurgeResult()
            }
            pendingRemover?.let { remover ->
                for (key in keys) {
                    remover(key, expectedDirGeneration)
                }
            }
            var removed = 0
            var freed = 0L
            val files = ArrayList<File>(hashedTargets.size)
            val unindexed = if (!indexed) ArrayList<File>() else null
            for (fileName in hashedTargets) {
                val entry = entries.remove(fileName)
                if (entry != null) {
                    files.add(File(dir, entry.fileName))
                    bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                    removed++
                    freed += entry.sizeBytes
                } else if (unindexed != null) {
                    unindexed.add(File(dir, fileName))
                }
            }
            Triple(PurgeResult(removed, freed), files, unindexed)
        }
        deleteFiles(victims)
        if (unindexedCandidates.isNullOrEmpty()) return result
        var extraRemoved = 0
        var extraFreed = 0L
        for (file in unindexedCandidates) {
            if (file.isFile) {
                val len = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    extraRemoved++
                    extraFreed += len
                }
            }
        }
        if (extraRemoved == 0) return result
        return result + PurgeResult(filesRemoved = extraRemoved, bytesFreed = extraFreed)
    }

    fun clear() {
        val targetDir = synchronized(lock) {
            entries.clear()
            bytesUsed = 0L
            hits = 0L
            misses = 0L
            dirGeneration++
            indexed = true
            dir
        }
        val failedCount = deleteDirectoryContentsChecked(targetDir, deleteFileAction, deleteTreeAction)
        if (failedCount > 0) {
            throw IOException("Failed to delete $failedCount cached file(s) from ${targetDir.name}.")
        }
    }

    private fun scanDirectoryOffLock(targetDir: File): List<Entry> {
        if (!targetDir.exists()) return emptyList()
        val files = targetDir.listFiles() ?: return emptyList()
        val scanned = ArrayList<Entry>(files.size)
        for (f in files) {
            if (!f.isFile) continue
            val name = f.name
            if (name.endsWith(".tmp")) {
                if (name !in activeTmpFiles) {
                    val _ = runCatching { f.delete() }
                }
                continue
            }
            if (!name.endsWith(".dat")) continue
            val len = f.length().coerceAtLeast(0L)
            val mtime = f.lastModified()
            scanned += Entry(name, len, mtime, mtime)
        }
        // Insert oldest last-modified first so LinkedHashMap(accessOrder=true) evicts oldest first.
        scanned.sortBy { it.lastAccessMs }
        return scanned
    }

    private fun collectTrimVictimsLocked(limit: Long): Pair<PurgeResult, List<File>> {
        if (bytesUsed <= limit) return PurgeResult() to emptyList()
        var removed = 0
        var freed = 0L
        val victims = ArrayList<File>()
        val it = entries.entries.iterator()
        while (bytesUsed > limit && it.hasNext()) {
            val (_, entry) = it.next()
            victims.add(File(dir, entry.fileName))
            bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
            removed++
            freed += entry.sizeBytes
            it.remove()
        }
        return PurgeResult(removed, freed) to victims
    }

    private fun deleteFiles(files: List<File>) {
        for (file in files) {
            val _ = runCatching { file.delete() }
        }
    }

    private fun moveAtomically(tmp: File, target: File): Boolean = try {
        Files.move(
            tmp.toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
        true
    } catch (_: AtomicMoveNotSupportedException) {
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            if (tmp.renameTo(target)) {
                true
            } else {
                val _ = runCatching { tmp.delete() }
                false
            }
        }
    } catch (_: Exception) {
        val _ = runCatching { tmp.delete() }
        false
    }

    companion object {
        internal const val TOUCH_THROTTLE_MS: Long = 60_000L
        private const val PARTIAL_MAGIC: Int = 0x4C505054 // "LPPT"
        private const val PARTIAL_VERSION: Byte = 1
        private const val PARTIAL_FLAG_COMPLETE: Int = 1
        private const val PARTIAL_HEADER_BYTES: Int = 18

        /** Composite cache key for a partial asset prefix keyed by `(uuid, type)`. */
        fun partialKey(id: UUID, type: String): String = "partial_${type}_$id"

        internal fun encodePartialEntry(entry: PartialCacheEntry): ByteArray {
            val payloadSize = entry.data.size
            val stored = entry.storedBytes.coerceIn(0, payloadSize)
            val total = if (entry.totalBytes >= 0L) entry.totalBytes else -1L
            val out = ByteArray(PARTIAL_HEADER_BYTES + stored)
            val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
            buf.putInt(PARTIAL_MAGIC)
            buf.put(PARTIAL_VERSION)
            buf.put((if (entry.isComplete) PARTIAL_FLAG_COMPLETE else 0).toByte())
            buf.putInt(stored)
            buf.putLong(total)
            entry.data.copyInto(out, destinationOffset = PARTIAL_HEADER_BYTES, startIndex = 0, endIndex = stored)
            return out
        }

        internal fun decodePartialEntry(raw: ByteArray): PartialCacheEntry? {
            if (raw.size < PARTIAL_HEADER_BYTES) return null
            val buf = ByteBuffer.wrap(raw, 0, PARTIAL_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
            if (buf.int != PARTIAL_MAGIC) return null
            if (buf.get() != PARTIAL_VERSION) return null
            val flags = buf.get().toInt() and 0xFF
            val stored = buf.int
            val total = buf.long
            val payloadLen = raw.size - PARTIAL_HEADER_BYTES
            if (stored < 0 || stored != payloadLen) return null
            if (total >= 0L && stored.toLong() > total) return null
            val isComplete = (flags and PARTIAL_FLAG_COMPLETE) != 0
            val payload = raw.copyOfRange(PARTIAL_HEADER_BYTES, raw.size)
            return PartialCacheEntry(
                data = payload,
                storedBytes = stored,
                totalBytes = total,
                isComplete = isComplete,
            )
        }

        internal fun hashedFileName(key: String): String = "${MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).toHexString()}.dat"

        fun deleteDirectoryContents(dir: File) {
            val _ = deleteDirectoryContentsChecked(dir)
        }

        internal fun deleteDirectoryContentsChecked(
            dir: File,
            deleteFile: (File) -> Boolean = { it.delete() },
            deleteTree: (File) -> Boolean = { it.deleteRecursively() },
        ): Int {
            if (!dir.exists()) return 0
            val children = dir.listFiles() ?: return 1
            var failures = 0
            for (child in children) {
                val deleted = try {
                    if (child.isDirectory) {
                        deleteTree(child) || !child.exists()
                    } else {
                        deleteFile(child) || !child.exists()
                    }
                } catch (_: Exception) {
                    false
                }
                if (!deleted) {
                    failures++
                }
            }
            return failures
        }
    }
}
