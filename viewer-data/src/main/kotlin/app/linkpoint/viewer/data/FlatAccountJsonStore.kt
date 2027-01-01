package app.linkpoint.viewer.data

import app.linkpoint.core.cache.PurgeResult
import java.io.File
import java.util.Locale

/**
 * Shared internal persistence engine for flat per-account JSON stores (`<rootDir>/<sanitizedScope>/<fileName>`).
 *
 * Encapsulates synchronized [WriteEpoch] staleness protection, clear-epoch tracking across account,
 * grid, and global scopes, atomic sibling `.tmp` writes via [AccountGridStorageHelper.writeAtomically],
 * global byte-cap enforcement, and Tier 4 emergency reclamation.
 */
internal class FlatAccountJsonStore<T>(
    private val rootDir: File,
    private val fileName: String,
    maxTotalBytes: Long,
    private val defaultValue: () -> T,
    private val encode: (T) -> String,
    private val decode: (String) -> T?,
    private val sanitizeScope: (String) -> String = ChatLogStore::sanitizeKey,
) {
    /**
     * Snapshot of clear-epoch counters and the account's latest reserved write revision.
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
        val writeRevision: Long = 0L,
    )

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    private val lock = Any()
    private var globalClearEpoch: Long = 0L
    private val gridClearEpochs = HashMap<String, Long>()
    private val accountClearEpochs = HashMap<String, Long>()
    private var nextWriteRevision = 0L
    private val latestWriteRevisions = HashMap<String, Long>()

    fun updateLimits(maxTotalBytes: Long) {
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        synchronized(lock) {
            effectiveMaxTotalBytes = clampedBytes
            val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = clampedBytes,
                protectedDir = null,
                allowProtectedEviction = false,
                onBeforeDeleteAccountDir = { victim ->
                    accountClearEpochs[victim.dir.name] = (accountClearEpochs[victim.dir.name] ?: 0L) + 1L
                },
            )
        }
    }

    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun dataFile(accountScope: String): File = File(accountDirectory(accountScope), fileName)

    fun currentWriteEpoch(accountScope: String): WriteEpoch {
        if (accountScope.isBlank()) return WriteEpoch(0L, 0L, 0L)
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) { currentWriteEpochLocked(scope) }
    }

    fun reserveWriteEpoch(accountScope: String): WriteEpoch {
        if (accountScope.isBlank()) return WriteEpoch(0L, 0L, 0L)
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            nextWriteRevision += 1L
            latestWriteRevisions[scope] = nextWriteRevision
            currentWriteEpochLocked(scope)
        }
    }

    private fun currentWriteEpochLocked(scope: String): WriteEpoch = WriteEpoch(
        globalEpoch = globalClearEpoch,
        gridEpoch = effectiveGridEpochLocked(scope),
        accountEpoch = accountClearEpochs[scope] ?: 0L,
        writeRevision = latestWriteRevisions[scope] ?: 0L,
    )

    fun load(accountScope: String): T {
        if (accountScope.isBlank()) return defaultValue()
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            val file = File(File(rootDir, scope), fileName)
            if (!file.isFile) return@synchronized defaultValue()
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@synchronized defaultValue()
            decode(raw) ?: defaultValue()
        }
    }

    fun save(
        accountScope: String,
        value: T,
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            if (!isWriteEpochCurrentLocked(scope, expectedEpoch)) return@synchronized false
            val accDir = File(rootDir, scope)
            val target = File(accDir, fileName)
            val encodedBytes = runCatching {
                encode(value).toByteArray(Charsets.UTF_8)
            }.getOrNull() ?: return@synchronized false
            val wrote = AccountGridStorageHelper.writeAtomically(
                target = target,
                bytes = encodedBytes,
                fallbackToDirectWrite = false,
            )
            if (wrote) {
                val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                    rootDir = rootDir,
                    maxTotalBytes = effectiveMaxTotalBytes,
                    protectedDir = accDir,
                    allowProtectedEviction = false,
                    onBeforeDeleteAccountDir = { victim ->
                        accountClearEpochs[victim.dir.name] = (accountClearEpochs[victim.dir.name] ?: 0L) + 1L
                    },
                )
            }
            wrote
        }
    }

    fun clearAccount(accountScope: String): Boolean {
        if (accountScope.isBlank()) return false
        val scope = sanitizeScope(accountScope)
        return synchronized(lock) {
            accountClearEpochs[scope] = (accountClearEpochs[scope] ?: 0L) + 1L
            AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, scope))
        }
    }

    fun clearGrid(gridKey: String): Int {
        if (gridKey.isBlank()) return 0
        val normalizedGrid = gridKey.trim().lowercase(Locale.US)
        return synchronized(lock) {
            gridClearEpochs[normalizedGrid] = (gridClearEpochs[normalizedGrid] ?: 0L) + 1L
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridKey,
                rejectBlank = true,
                sanitizeScope = sanitizeScope,
            )
        }
    }

    fun clearAllGrids(): Int = synchronized(lock) {
        globalClearEpoch += 1L
        if (!rootDir.isDirectory) return@synchronized 0
        var count = 0
        rootDir.listFiles()?.forEach { child ->
            if (child.deleteRecursively()) {
                count++
            }
        }
        count
    }

    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = fileName)
    }

    fun totalBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.collectAccountDirs(rootDir).sumOf { it.bytes }
    }

    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = activeAccountScope?.takeIf { it.isNotBlank() }?.let(::accountDirectory),
                allowProtectedFallback = true,
                onBeforeDeleteAccountDir = { victim ->
                    accountClearEpochs[victim.dir.name] = (accountClearEpochs[victim.dir.name] ?: 0L) + 1L
                },
            )
        }
    }

    private fun effectiveGridEpochLocked(scope: String): Long {
        var total = 0L
        for ((clearedGridKey, count) in gridClearEpochs) {
            if (AccountGridStorageHelper.matchesGridDirName(scope, clearedGridKey, sanitizeScope)) {
                total += count
            }
        }
        return total
    }

    private fun isWriteEpochCurrentLocked(scope: String, expectedEpoch: WriteEpoch?): Boolean {
        if (expectedEpoch == null) return true
        if (expectedEpoch.globalEpoch != globalClearEpoch) return false
        if (expectedEpoch.gridEpoch != effectiveGridEpochLocked(scope)) return false
        val currentAccountEpoch = accountClearEpochs[scope] ?: 0L
        return expectedEpoch.accountEpoch == currentAccountEpoch &&
            expectedEpoch.writeRevision == (latestWriteRevisions[scope] ?: 0L)
    }
}
