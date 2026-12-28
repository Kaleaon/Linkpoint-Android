package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import java.io.File
import java.security.MessageDigest

/**
 * Shared storage governance contract implemented by persistent disk stores in `:viewer-data`.
 *
 * Standardizes byte accounting, global cross-account byte cap visibility, and Tier 4
 * (`LOW_DISK_SPACE`) emergency reclamation while keeping each store's own lock, write-epoch,
 * and on-disk file format intact.
 */
interface GovernedDiskStore {
    /** Global byte cap enforced across all accounts/grids (`<= 0L` disables automatic cap enforcement). */
    val maxTotalBytes: Long

    /** Total bytes currently occupied on disk across all accounts, grids, and legacy/global files. */
    fun totalBytesOnDisk(): Long

    /** Per-grid bytes currently occupied on disk keyed by canonical grid key (empty for global stores). */
    fun perGridBytesOnDisk(): Map<String, Long> = emptyMap()

    /** Bytes not attributed to any canonical grid in [perGridBytesOnDisk] (legacy or global files). */
    fun sharedLegacyBytesOnDisk(): Long = 0L

    /**
     * Reclaims at least [bytesToFree] bytes of persisted data (oldest-first), protecting
     * [protectedAccountScope] first by evicting oldest inactive accounts before trimming or
     * evicting active-account state when additional space is still required.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String? = null,
    ): PurgeResult
}

/**
 * Stateless filesystem lifecycle helpers shared across account- and grid-scoped persistence stores
 * in `:viewer-data` and `:viewer-host`.
 *
 * All functions perform direct filesystem operations without acquiring any store locks; callers
 * remain responsible for holding their own synchronization locks and managing revision counters
 * or clear-epoch maps.
 */
object AccountGridStorageHelper {

    private const val TMP_SUFFIX = ".tmp"

    data class AccountKey(
        val dir: File,
        val accountKey: String,
        val gridKey: String?,
    )

    data class AccountDirStats(
        val dir: File,
        val bytes: Long,
        val lastModifiedMs: Long,
        val fileCount: Int,
    )

    /**
     * Returns true when flat account directory name [dirName] belongs to [gridKey].
     *
     * Supports both canonical `<gridCacheKey>_<accountHash>` names and legacy `<safeGrid>` /
     * `<safeGrid>_*` names.
     */
    fun matchesGridDirName(
        dirName: String,
        gridKey: String,
        sanitizeScope: (String) -> String = ChatLogStore::sanitizeKey,
    ): Boolean {
        val safeGrid = sanitizeScope(gridKey)
        val canonicalGrid = GridCacheKey.sanitize(gridKey)
        if (safeGrid.isEmpty()) return false
        val parsedCanonical = ChatLogStore.parseCanonicalAccountScope(dirName)
        return if (parsedCanonical != null) {
            parsedCanonical.first == canonicalGrid
        } else {
            val prefix = "${safeGrid}_"
            dirName == safeGrid ||
                dirName.startsWith(prefix) ||
                GridCacheKey.sanitize(dirName) == canonicalGrid
        }
    }

    /** Extracts the canonical grid key for a flat `<scope>` account directory name. */
    fun gridKeyForFlatAccountDir(dirName: String): String = ChatLogStore.parseCanonicalAccountScope(dirName)?.first
        ?: GridCacheKey.sanitize(dirName)

    /** Resolves a canonical `<rootDir>/<grid>/<hash>` or fallback `<rootDir>/<sha256_32hex>` key. */
    fun resolveAccountKey(rootDir: File, accountScope: String): AccountKey? {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return null
        val canonical = ChatLogStore.parseCanonicalAccountScope(normalized)
        return if (canonical != null) {
            AccountKey(
                dir = File(File(rootDir, canonical.first), canonical.second),
                accountKey = "${canonical.first}/${canonical.second}",
                gridKey = canonical.first,
            )
        } else {
            val fallback = fallbackAccountDirName(normalized)
            AccountKey(
                dir = File(rootDir, fallback),
                accountKey = fallback,
                gridKey = null,
            )
        }
    }

    /** Computes the 32-char lowercase hex SHA-256 prefix used for non-canonical account directories. */
    fun fallbackAccountDirName(accountScope: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(accountScope.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(32)
        for (i in 0 until 16) {
            val value = digest[i].toInt() and 0xFF
            if (value < 16) hex.append('0')
            hex.append(value.toString(16))
        }
        return hex.toString()
    }

    /**
     * Recursively deletes [accountDir] if it exists, optionally pruning empty parent directories
     * up to (but not including) [rootDir]. Returns true when [accountDir] existed and was deleted.
     */
    fun clearAccountDir(
        rootDir: File,
        accountDir: File,
        pruneEmptyParents: Boolean = false,
    ): Boolean {
        if (!accountDir.exists()) return false
        val deleted = runCatching { accountDir.deleteRecursively() }.getOrDefault(false)
        if (pruneEmptyParents) {
            pruneEmptyParents(rootDir, accountDir.parentFile)
        }
        return deleted
    }

    /**
     * Deletes all flat `<rootDir>/<scope>` child directories matching [gridKey].
     *
     * @param rejectBlank When true (default), returns 0 immediately if [gridKey] is blank.
     * @param onBeforeDelete Optional callback invoked on each matching directory before deletion.
     * @param onDeleted Optional callback invoked on each matching directory that was deleted.
     * @return Number of matching directories deleted.
     */
    fun clearFlatGridDirs(
        rootDir: File,
        gridKey: String,
        rejectBlank: Boolean = true,
        sanitizeScope: (String) -> String = ChatLogStore::sanitizeKey,
        onBeforeDelete: ((File) -> Unit)? = null,
        onDeleted: ((File) -> Unit)? = null,
    ): Int {
        if (rejectBlank && gridKey.isBlank()) return 0
        if (!rootDir.isDirectory) return 0
        var count = 0
        rootDir.listFiles()?.forEach { child ->
            if (!child.isDirectory) return@forEach
            if (matchesGridDirName(child.name, gridKey, sanitizeScope)) {
                onBeforeDelete?.invoke(child)
                if (child.deleteRecursively()) {
                    onDeleted?.invoke(child)
                    count++
                }
            }
        }
        return count
    }

    /**
     * Deletes the canonical `<rootDir>/<safeGrid>` directory.
     *
     * @param rejectBlank When true, returns false immediately if [gridCacheKey] is blank so
     * [GridCacheKey.DEFAULT] is never accidentally purged. Pass false only for stores that
     * preserve legacy non-guarding semantics.
     * @param onBeforeDelete Optional callback invoked when the grid directory exists, before deletion.
     * @return True if the grid directory existed and was deleted.
     */
    fun clearCanonicalGridDir(
        rootDir: File,
        gridCacheKey: String,
        rejectBlank: Boolean,
        onBeforeDelete: ((File) -> Unit)? = null,
    ): Boolean {
        if (rejectBlank && gridCacheKey.isBlank()) return false
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val gridDir = File(rootDir, safeGrid)
        if (!gridDir.exists() || gridDir.parentFile != rootDir) return false
        onBeforeDelete?.invoke(gridDir)
        return runCatching { gridDir.deleteRecursively() }.getOrDefault(false)
    }

    /**
     * Deletes [dir] recursively, prunes empty parent directories up to [rootDir], and reports
     * the removed file count and bytes freed.
     */
    fun deleteDirAndReport(rootDir: File, dir: File): PurgeResult {
        if (!dir.exists()) return PurgeResult()
        var files = 0
        var bytes = 0L
        fun walk(f: File) {
            if (f.isFile) {
                files += 1
                bytes += f.length().coerceAtLeast(0L)
            } else if (f.isDirectory) {
                f.listFiles().orEmpty().forEach(::walk)
            }
        }
        walk(dir)
        val deleted = runCatching { dir.deleteRecursively() }.getOrDefault(false)
        if (!deleted) return PurgeResult()
        pruneEmptyParents(rootDir, dir.parentFile)
        return PurgeResult(filesRemoved = files, bytesFreed = bytes)
    }

    /**
     * Computes per-grid bytes on disk for flat-layout stores (`<rootDir>/<scope>/...`).
     *
     * When [measureAccountDir] is non-null, delegates byte measurement to it; otherwise when
     * [targetFileName] is non-null, measures only `File(dir, targetFileName)`; otherwise sums
     * recursive [directoryBytes].
     */
    fun perFlatGridBytesOnDisk(
        rootDir: File,
        targetFileName: String? = null,
        measureAccountDir: ((File) -> Long)? = null,
    ): Map<String, Long> {
        if (!rootDir.isDirectory) return emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        rootDir.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val bytes = when {
                measureAccountDir != null -> measureAccountDir(dir)

                targetFileName != null -> {
                    val file = File(dir, targetFileName)
                    if (file.isFile) file.length().coerceAtLeast(0L) else 0L
                }

                else -> directoryBytes(dir)
            }
            if (bytes > 0L) {
                val gridKey = gridKeyForFlatAccountDir(dir.name)
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + bytes
            }
        }
        return byGrid
    }

    /**
     * Computes per-grid bytes on disk for canonical-grid-layout stores
     * (`<rootDir>/<gridCacheKey>/<accountHash>/...`).
     *
     * - When both [targetFileName] and [measureAccountDir] are null, sums recursive [directoryBytes]
     *   for every canonical grid directory (directories containing at least one subdirectory) keyed
     *   by `child.name`.
     * - When [targetFileName] or [measureAccountDir] is provided, iterates each `<accountHash>`
     *   subdirectory under `<gridCacheKey>` and sums bytes keyed by `GridCacheKey.sanitize(child.name)`.
     */
    fun perCanonicalGridBytesOnDisk(
        rootDir: File,
        targetFileName: String? = null,
        measureAccountDir: ((File) -> Long)? = null,
    ): Map<String, Long> {
        if (!rootDir.isDirectory) return emptyMap()
        val children = rootDir.listFiles() ?: return emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        if (targetFileName == null && measureAccountDir == null) {
            for (child in children) {
                if (!child.isDirectory) continue
                if (isCanonicalGridDir(child)) {
                    val bytes = directoryBytes(child)
                    if (bytes > 0L) {
                        byGrid[child.name] = bytes
                    }
                }
            }
            return byGrid
        }
        for (child in children) {
            if (!child.isDirectory) continue
            val grandChildren = child.listFiles() ?: continue
            val gridKey = GridCacheKey.sanitize(child.name)
            var gridBytes = 0L
            for (grandChild in grandChildren) {
                if (!grandChild.isDirectory) continue
                gridBytes += if (measureAccountDir != null) {
                    measureAccountDir(grandChild)
                } else {
                    val file = File(grandChild, targetFileName!!)
                    if (file.isFile) file.length().coerceAtLeast(0L) else 0L
                }
            }
            if (gridBytes > 0L) {
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + gridBytes
            }
        }
        return byGrid
    }

    /** Total bytes used by non-canonical (legacy/fallback) directories and stray files under [rootDir]. */
    fun sharedLegacyBytesOnDisk(rootDir: File): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (child.isDirectory && !isCanonicalGridDir(child)) {
                total += directoryBytes(child)
            } else if (child.isFile) {
                total += child.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    /** True when [dir] contains at least one subdirectory (canonical `<grid>/<account>` layout). */
    fun isCanonicalGridDir(dir: File): Boolean = dir.listFiles().orEmpty().any { it.isDirectory }

    /** Recursively sums file lengths under [dir]. */
    fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length().coerceAtLeast(0L)
        var total = 0L
        for (child in dir.listFiles().orEmpty()) {
            total += directoryBytes(child)
        }
        return total
    }

    /** Collects [AccountDirStats] for every canonical and fallback account directory under [rootDir]. */
    fun collectAccountDirs(rootDir: File): List<AccountDirStats> {
        if (!rootDir.isDirectory) return emptyList()
        val out = ArrayList<AccountDirStats>()
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            if (isCanonicalGridDir(child)) {
                for (accountDir in child.listFiles().orEmpty()) {
                    if (!accountDir.isDirectory) continue
                    statsForAccountDir(accountDir)?.let { out += it }
                }
            } else {
                statsForAccountDir(child)?.let { out += it }
            }
        }
        return out
    }

    /** Computes [AccountDirStats] for direct files inside [dir], or null when [dir] has no files. */
    fun statsForAccountDir(dir: File): AccountDirStats? {
        val files = dir.listFiles().orEmpty().filter { it.isFile }
        if (files.isEmpty()) return null
        var bytes = 0L
        var latestMod = 0L
        for (file in files) {
            bytes += file.length().coerceAtLeast(0L)
            latestMod = maxOf(latestMod, file.lastModified())
        }
        return AccountDirStats(
            dir = dir,
            bytes = bytes,
            lastModifiedMs = latestMod,
            fileCount = files.size,
        )
    }

    /**
     * Evicts oldest-modified account directories under [rootDir] (excluding [protectedDir]) until
     * at least [bytesToFree] bytes have been reclaimed.
     *
     * [onBeforeDeleteAccountDir] is invoked immediately before deleting each victim directory so
     * callers can update clear-epoch maps according to their own concurrency contract.
     */
    fun reclaimAccountDirs(
        rootDir: File,
        bytesToFree: Long,
        protectedDir: File? = null,
        onBeforeDeleteAccountDir: ((AccountDirStats) -> Unit)? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedPath = protectedDir?.canonicalPath
        val victims = collectAccountDirs(rootDir)
            .filter { protectedPath == null || it.dir.canonicalPath != protectedPath }
            .sortedBy { it.lastModifiedMs }
        var freedBytes = 0L
        var deletedFiles = 0
        for (victim in victims) {
            if (freedBytes >= bytesToFree) break
            onBeforeDeleteAccountDir?.invoke(victim)
            if (runCatching { victim.dir.deleteRecursively() }.getOrDefault(false)) {
                freedBytes += victim.bytes
                deletedFiles += victim.fileCount
                pruneEmptyParents(rootDir, victim.dir.parentFile)
            }
        }
        return PurgeResult(filesRemoved = deletedFiles, bytesFreed = freedBytes)
    }

    /**
     * Iteratively invokes [reclaim] while [currentBytesProvider] exceeds [maxTotalBytes] and
     * stops as soon as usage is within budget or a pass frees zero bytes.
     *
     * Callers must hold their own store lock while calling this helper.
     */
    fun enforceGlobalByteCap(
        maxTotalBytes: Long,
        currentBytesProvider: () -> Long,
        reclaim: (bytesToFree: Long) -> PurgeResult,
    ): PurgeResult {
        if (maxTotalBytes <= 0L) return PurgeResult()
        var totalFilesRemoved = 0
        var totalBytesFreed = 0L
        while (true) {
            val overflow = currentBytesProvider() - maxTotalBytes
            if (overflow <= 0L) break
            val step = reclaim(overflow)
            if (step.bytesFreed <= 0L) break
            totalFilesRemoved += step.filesRemoved
            totalBytesFreed += step.bytesFreed
        }
        return PurgeResult(filesRemoved = totalFilesRemoved, bytesFreed = totalBytesFreed)
    }

    /**
     * Walks upward from [dir] deleting empty directories until reaching [rootDir] (which is never
     * deleted) or a non-empty directory.
     */
    fun pruneEmptyParents(rootDir: File, dir: File?) {
        var current = dir
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return
        val rootPrefix = rootCanonical.path + File.separator
        while (current != null) {
            val currentCanonical = runCatching { current.canonicalFile }.getOrNull() ?: break
            if (currentCanonical == rootCanonical) break
            if (!currentCanonical.path.startsWith(rootPrefix)) break
            if (!currentCanonical.isDirectory || !currentCanonical.list().isNullOrEmpty()) break
            if (!currentCanonical.delete()) break
            current = currentCanonical.parentFile
        }
    }

    /**
     * Atomically replaces [target] with [bytes] via a sibling `.tmp` file.
     *
     * @param fallbackToDirectWrite When true, falls back to writing directly to [target] if
     * `tmp.renameTo(target)` fails (matching `ScriptDialogShortcutsStore`, `SpatialPinStore`,
     * and `SnapshotJournalStore`). When false (default), deletes [target] and retries
     * `tmp.renameTo(target)` (matching `GroupNoticeDigestCacheStore` and
     * `OfflineInventorySnapshotStore`).
     */
    fun writeAtomically(
        target: File,
        bytes: ByteArray,
        fallbackToDirectWrite: Boolean = false,
    ): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, target.name + TMP_SUFFIX)
        return runCatching {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                if (fallbackToDirectWrite) {
                    target.writeBytes(bytes)
                    val _ = tmp.delete()
                } else {
                    val _ = target.delete()
                    if (!tmp.renameTo(target)) {
                        val _ = tmp.delete()
                        return@runCatching false
                    }
                }
            }
            true
        }.getOrElse {
            val _ = runCatching { tmp.delete() }
            false
        }
    }
}
