package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.InboundShareStager
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Outcome of writing a single encoded bulk upload payload to the private disk spool. */
sealed class BulkSpoolWriteResult {
    data class Written(val file: File, val byteSize: Long) : BulkSpoolWriteResult()
    data class BudgetExceeded(val maxSpoolBytes: Long) : BulkSpoolWriteResult()
    data class LowFreeSpace(val minFreeSpaceBytes: Long) : BulkSpoolWriteResult()
    data class Error(val cause: Throwable? = null) : BulkSpoolWriteResult()
}

/**
 * Private disk spool helper for multi-asset bulk upload payloads under `cacheDir/bulk_upload_spool/`.
 *
 * Modeled on [InboundShareStager.stageBatchStreams], this enforces cumulative tier-bounded
 * [DeviceTierDefaults.bulkUploadMaxSpoolBytes] budgets, checks a minimum free-space reserve
 * before writing, and sweeps stale unreferenced spool directories on startup and memory trim
 * without touching active session directories.
 */
object BulkUploadSpooler {
    const val SPOOL_DIR_NAME = "bulk_upload_spool"
    const val LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME = "sound_studio_chunks"
    const val DEFAULT_MIN_FREE_SPACE_BYTES: Long = InboundShareStager.DEFAULT_MIN_FREE_SPACE_BYTES

    private val activeSpoolDirPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Creates and registers a dedicated session spool directory under
     * `cacheDir/bulk_upload_spool/spool_<timestamp>_<uuid8>/`.
     */
    fun createSessionDir(cacheDir: File): File {
        val spoolRoot = File(cacheDir, SPOOL_DIR_NAME)
        if (!spoolRoot.exists()) {
            val _ = spoolRoot.mkdirs()
        }
        val sessionDir = File(
            spoolRoot,
            "spool_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}",
        )
        val canonical = canonicalPathOrAbsolute(sessionDir)
        val _ = activeSpoolDirPaths.add(canonical)
        val _ = sessionDir.mkdirs()
        return sessionDir
    }

    /**
     * Writes [payloadBytes] for [itemId] into [spoolDir], enforcing [minFreeSpaceBytes] and
     * cumulative [maxSpoolBytes]. Deletes partial files on I/O failure.
     *
     * Production callers pass [InboundShareStager.allocatableSpaceBytes] (which uses
     * `StorageManager.getAllocatableBytes` on Android); `{ spoolDir.usableSpace }` is only
     * the pure-JVM test fallback.
     */
    @SuppressLint("UsableSpace")
    fun writePayload(
        spoolDir: File,
        itemId: Int,
        payloadBytes: ByteArray,
        currentSpooledBytes: Long,
        maxSpoolBytes: Long = DeviceTierDefaults.DEFAULT_BULK_UPLOAD_MAX_SPOOL_BYTES,
        minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
        usableSpaceProvider: () -> Long = { defaultUsableSpaceBytes(spoolDir) },
    ): BulkSpoolWriteResult {
        if (payloadBytes.isEmpty()) {
            return BulkSpoolWriteResult.Error()
        }
        val payloadSize = payloadBytes.size.toLong()
        if (minFreeSpaceBytes > 0L && usableSpaceProvider() < minFreeSpaceBytes) {
            return BulkSpoolWriteResult.LowFreeSpace(minFreeSpaceBytes = minFreeSpaceBytes)
        }
        if (currentSpooledBytes + payloadSize > maxSpoolBytes) {
            return BulkSpoolWriteResult.BudgetExceeded(maxSpoolBytes = maxSpoolBytes)
        }
        if (!spoolDir.exists()) {
            val _ = spoolDir.mkdirs()
        }
        val targetFile = File(spoolDir, "item_$itemId.bin")
        val writeResult = runCatching {
            targetFile.outputStream().use { out ->
                out.write(payloadBytes)
            }
        }
        if (writeResult.isFailure) {
            val _ = runCatching { targetFile.delete() }
            val err = writeResult.exceptionOrNull()
            // Retain the typed cause; the caller maps it to safe localized copy.
            return BulkSpoolWriteResult.Error(err)
        }
        return BulkSpoolWriteResult.Written(file = targetFile, byteSize = payloadSize)
    }

    /** Reads a spooled payload file from [path], returning null if missing, empty, or unreadable. */
    fun readPayload(path: String): ByteArray? {
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return bytes.takeIf { it.isNotEmpty() }
    }

    /** Deletes a single spooled payload file on disk. */
    fun deletePayloadFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val file = File(path)
        if (!file.exists()) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    /** Unregisters and recursively deletes a session spool directory. */
    fun deleteSessionDir(dirPath: String?): Boolean {
        if (dirPath.isNullOrBlank()) return false
        val dir = File(dirPath)
        val canonical = canonicalPathOrAbsolute(dir)
        val _ = activeSpoolDirPaths.remove(canonical)
        if (!dir.exists()) return false
        return runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    /**
     * Returns total bytes currently occupied by regular files under `cacheDir/bulk_upload_spool/`
     * and any pre-existing legacy `cacheDir/sound_studio_chunks/` directory.
     */
    fun spooledBytesUsed(cacheDir: File): Long {
        var total = 0L
        for (dirName in listOf(SPOOL_DIR_NAME, LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)) {
            val root = File(cacheDir, dirName)
            if (!root.isDirectory) continue
            for (entry in root.walkTopDown()) {
                if (entry.isFile) {
                    total += entry.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    /**
     * Reclaims up to [bytesToFree] bytes from stale spool files and directories under
     * `cacheDir/bulk_upload_spool/` and any pre-existing legacy `cacheDir/sound_studio_chunks/`
     * directory oldest-first, preserving [keepDirPath] and any directory currently registered in
     * [activeSpoolDirPaths], and removing empty stale/legacy directories.
     */
    fun reclaimStaleBytes(
        cacheDir: File,
        bytesToFree: Long,
        keepDirPath: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val spoolRoot = File(cacheDir, SPOOL_DIR_NAME)
        val legacyRoot = File(cacheDir, LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)
        if (!spoolRoot.isDirectory && !legacyRoot.isDirectory) return PurgeResult()
        val keepDirCanonical = keepDirPath
            ?.takeIf { it.isNotBlank() }
            ?.let { path -> canonicalPathOrAbsolute(File(path)) }

        val candidates = ArrayList<File>()
        val staleDirs = ArrayList<File>()
        if (spoolRoot.isDirectory) {
            for (entry in spoolRoot.listFiles().orEmpty()) {
                val candidatePath = canonicalPathOrAbsolute(entry)
                if (entry.isDirectory) {
                    if ((keepDirCanonical != null && candidatePath == keepDirCanonical) || candidatePath in activeSpoolDirPaths) {
                        continue
                    }
                    val _ = staleDirs.add(entry)
                    for (child in entry.listFiles().orEmpty()) {
                        if (child.isFile) {
                            val _ = candidates.add(child)
                        }
                    }
                } else if (entry.isFile) {
                    val _ = candidates.add(entry)
                }
            }
        }
        val legacyDirsToPrune = ArrayList<File>()
        if (legacyRoot.isDirectory) {
            for (entry in legacyRoot.walkTopDown()) {
                if (entry.isFile) {
                    val _ = candidates.add(entry)
                } else if (entry.isDirectory) {
                    val _ = legacyDirsToPrune.add(entry)
                }
            }
            legacyDirsToPrune.sortByDescending { it.path.length }
        }

        candidates.sortBy { it.lastModified() }
        var filesRemoved = 0
        var bytesFreed = 0L
        for (file in candidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
        for (dir in staleDirs) {
            if (dir.listFiles().orEmpty().isEmpty()) {
                val _ = runCatching { dir.delete() }
            }
        }
        for (dir in legacyDirsToPrune) {
            if (dir.listFiles().orEmpty().isEmpty()) {
                val _ = runCatching { dir.delete() }
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Deletes stale spool files and session directories under `cacheDir/bulk_upload_spool/`
     * as well as any pre-existing legacy `cacheDir/sound_studio_chunks/` files and empty
     * directories, preserving [keepDirPath] and any directory currently registered in
     * [activeSpoolDirPaths].
     */
    fun cleanupStaleDirs(
        cacheDir: File,
        keepDirPath: String? = null,
    ): Int {
        val spoolRoot = File(cacheDir, SPOOL_DIR_NAME)
        val legacyRoot = File(cacheDir, LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME)
        if (!spoolRoot.isDirectory && !legacyRoot.isDirectory) return 0
        val keepDirCanonical = keepDirPath
            ?.takeIf { it.isNotBlank() }
            ?.let { path -> canonicalPathOrAbsolute(File(path)) }
        var deleted = 0
        if (spoolRoot.isDirectory) {
            for (entry in spoolRoot.listFiles().orEmpty()) {
                val candidatePath = canonicalPathOrAbsolute(entry)
                if (entry.isDirectory) {
                    if ((keepDirCanonical != null && candidatePath == keepDirCanonical) || candidatePath in activeSpoolDirPaths) {
                        continue
                    }
                    for (child in entry.listFiles().orEmpty()) {
                        if (runCatching { child.delete() }.getOrDefault(false)) {
                            deleted++
                        }
                    }
                    val _ = runCatching { entry.delete() }
                } else if (entry.isFile) {
                    if (runCatching { entry.delete() }.getOrDefault(false)) {
                        deleted++
                    }
                }
            }
        }
        if (legacyRoot.isDirectory) {
            for (entry in legacyRoot.walkBottomUp()) {
                if (entry.isFile) {
                    if (runCatching { entry.delete() }.getOrDefault(false)) {
                        deleted++
                    }
                } else if (entry.isDirectory) {
                    val _ = runCatching { entry.delete() }
                }
            }
        }
        return deleted
    }

    private fun defaultUsableSpaceBytes(dir: File): Long {
        var candidate: File? = dir
        while (candidate != null && !candidate.exists()) {
            candidate = candidate.parentFile
        }
        val existing = candidate ?: return 0L
        return runCatching { Files.getFileStore(existing.toPath()).usableSpace }.getOrDefault(0L)
    }

    private fun canonicalPathOrAbsolute(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}
