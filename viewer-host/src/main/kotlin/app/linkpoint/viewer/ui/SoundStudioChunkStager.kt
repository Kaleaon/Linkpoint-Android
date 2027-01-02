package app.linkpoint.viewer.ui

import app.linkpoint.core.cache.PurgeResult
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Managed staging helper for Sound Studio split WAV chunks under `cacheDir/sound_studio_chunks/`.
 *
 * Tracks active canonical file paths in a thread-safe set so queued Sound Studio chunks stay
 * protected during startup sweeps, memory trim sweeps, and low-disk reclamation while orphaned
 * WAV files left behind by process death are accounted for, reclaimed oldest-first, and swept
 * cleanly on startup and cache clear.
 */
object SoundStudioChunkStager {
    const val STAGING_DIR_NAME: String = "sound_studio_chunks"

    private val activeFilePaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Returns the managed Sound Studio chunk staging directory under [cacheDir]. */
    fun stagingDir(cacheDir: File): File = File(cacheDir, STAGING_DIR_NAME)

    /** Marks [path] as actively queued so background sweeps and low-disk reclamation preserve it. */
    fun registerActivePath(path: String?) {
        if (path.isNullOrBlank()) return
        val canonical = canonicalPathOrAbsolute(File(path))
        val _ = activeFilePaths.add(canonical)
    }

    /** Removes [path] from the active protection set without deleting the file. */
    fun unregisterActivePath(path: String?) {
        if (path.isNullOrBlank()) return
        val canonical = canonicalPathOrAbsolute(File(path))
        val _ = activeFilePaths.remove(canonical)
    }

    /**
     * Writes [wavBytes] for [suggestedName] into `cacheDir/sound_studio_chunks/`, registering its
     * canonical path as active before writing so concurrent sweeps cannot delete it mid-write.
     * Cleans up any partial file and unregisters the path on failure.
     */
    fun stageChunk(
        cacheDir: File,
        suggestedName: String,
        wavBytes: ByteArray,
    ): File {
        val dir = stagingDir(cacheDir)
        if (!dir.exists()) {
            val _ = dir.mkdirs()
        }
        val safeName = suggestedName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { "chunk.wav" }
        val fileName = if (safeName.endsWith(".wav", ignoreCase = true)) {
            safeName
        } else {
            "$safeName.wav"
        }
        val targetFile = File(dir, "${UUID.randomUUID()}_$fileName")
        val canonical = canonicalPathOrAbsolute(targetFile)
        val _ = activeFilePaths.add(canonical)
        try {
            targetFile.outputStream().use { out ->
                out.write(wavBytes)
            }
            return targetFile
        } catch (t: Throwable) {
            val _ = activeFilePaths.remove(canonical)
            val _ = runCatching { targetFile.delete() }
            throw t
        }
    }

    /** Unregisters [path] from active protection and deletes the file from disk if it exists. */
    fun deleteStagedFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val file = File(path)
        val canonical = canonicalPathOrAbsolute(file)
        val _ = activeFilePaths.remove(canonical)
        if (!file.exists()) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    /** Returns total bytes currently occupied by regular files under `cacheDir/sound_studio_chunks/`. */
    fun stagedBytesUsed(cacheDir: File): Long {
        val root = stagingDir(cacheDir)
        if (!root.isDirectory) return 0L
        var total = 0L
        for (entry in root.walkTopDown()) {
            if (entry.isFile) {
                total += entry.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    /**
     * Reclaims up to [bytesToFree] bytes from stale unreferenced files under
     * `cacheDir/sound_studio_chunks/` oldest-first, preserving any file currently registered in
     * [activeFilePaths], and pruning empty directories.
     */
    fun reclaimStaleBytes(
        cacheDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val root = stagingDir(cacheDir)
        if (!root.isDirectory) return PurgeResult()

        val candidates = ArrayList<File>()
        val dirsToPrune = ArrayList<File>()
        for (entry in root.walkTopDown()) {
            if (entry.isFile) {
                val canonical = canonicalPathOrAbsolute(entry)
                if (canonical !in activeFilePaths) {
                    val _ = candidates.add(entry)
                }
            } else if (entry.isDirectory) {
                val _ = dirsToPrune.add(entry)
            }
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
        dirsToPrune.sortByDescending { it.path.length }
        for (dir in dirsToPrune) {
            if (dir.listFiles().orEmpty().isEmpty()) {
                val _ = runCatching { dir.delete() }
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Deletes all stale unreferenced files and empty directories under
     * `cacheDir/sound_studio_chunks/`, preserving any file currently registered in
     * [activeFilePaths].
     */
    fun cleanupStaleFiles(cacheDir: File): Int {
        val root = stagingDir(cacheDir)
        if (!root.isDirectory) return 0
        var deleted = 0
        for (entry in root.walkBottomUp()) {
            if (entry.isFile) {
                val canonical = canonicalPathOrAbsolute(entry)
                if (canonical !in activeFilePaths && runCatching { entry.delete() }.getOrDefault(false)) {
                    deleted++
                }
            } else if (entry.isDirectory) {
                if (entry.listFiles().orEmpty().isEmpty()) {
                    val _ = runCatching { entry.delete() }
                }
            }
        }
        return deleted
    }

    private fun canonicalPathOrAbsolute(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}
