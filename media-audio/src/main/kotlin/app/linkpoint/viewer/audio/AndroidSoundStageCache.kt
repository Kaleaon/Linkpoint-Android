package app.linkpoint.viewer.audio

import android.media.SoundPool
import android.util.Log
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.PurgeResult
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stop all active channels, unload cached PCM/SoundPool samples, recenter head tracking, and
 * optionally switch the Ogg staging directory (for per-grid isolation) or wipe staged `.ogg` files.
 */
internal fun AndroidSoundBackend.resetForGridSwitchInternal(
    newDir: File? = null,
    clearOldDir: Boolean = false,
    awaitClear: Boolean = false,
) {
    val detached = AndroidSoundBackend.DetachedResources()
    val unloadedSampleIds: List<Int>
    val activePool: AndroidSoundBackend.PoolHandle?
    val activeTracker: AndroidSoundBackend.HeadTrackerHandle?
    val oldDir: File
    val clearGeneration: Long
    synchronized(lock) {
        if (released) return
        gridGeneration++
        clearGeneration = gridGeneration
        pendingClearGeneration = if (clearOldDir && newDir == null) clearGeneration else null
        oldDir = dir
        if (newDir != null) {
            dir = newDir
        }
        for ((ch, c) in channels) stopChannelLocked(ch, c, detached)
        channels.clear()
        pcmCache.clear()
        pcmCacheBytes = 0L
        decodingPcm.clear()
        unloadedSampleIds = samples.values.toList()
        samples.clear()
        readySamples.clear()
        stagingSamples.clear()
        failedLoadSamples.clear()
        longSoundOverrides.clear()
        stagedFiles.clear()
        stagedBytesTotal = 0L
        scannedStagedDir = null
        activePool = pool
        activeTracker = headTracker
    }

    mixer?.stopAll()
    activeTracker?.recenter()
    cleanupDetached(detached)
    spatialAudioEngine.stopAllVoices()
    spatialAudioEngine.clearCache()
    if (activePool != null && unloadedSampleIds.isNotEmpty()) {
        callbackScheduler.post {
            for (sampleId in unloadedSampleIds) {
                val _ = runCatching { activePool.unload(sampleId) }
            }
        }
    }
    if (clearOldDir) {
        val preserveInUse = newDir == null
        val clearTask = {
            clearDirectoryContentsGuarded(
                targetDir = oldDir,
                expectedGeneration = clearGeneration,
                preserveInUse = preserveInUse,
            )
        }
        if (awaitClear && isCurrentThreadIoExecutor()) {
            clearTask()
        } else {
            val clearStarted = AtomicBoolean(false)
            val callerThread = Thread.currentThread()
            val future = try {
                ioExecutor.submit {
                    if (clearStarted.compareAndSet(false, true)) {
                        runOnIoWorker(callerThread, clearTask)
                    }
                }
            } catch (_: RejectedExecutionException) {
                clearPendingGenerationIfMatches(preserveInUse, clearGeneration)
                null
            }
            if (awaitClear && future != null) {
                try {
                    val _ = future.get()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    if ((future.cancel(false) || future.isCancelled) && clearStarted.compareAndSet(false, true)) {
                        clearPendingGenerationIfMatches(preserveInUse, clearGeneration)
                    }
                } catch (_: CancellationException) {
                    if (clearStarted.compareAndSet(false, true)) {
                        clearPendingGenerationIfMatches(preserveInUse, clearGeneration)
                    }
                } catch (_: ExecutionException) {
                    clearPendingGenerationIfMatches(preserveInUse, clearGeneration)
                }
            }
        }
    }
}

internal fun AndroidSoundBackend.clearPendingGenerationIfMatches(preserveInUse: Boolean, expectedGeneration: Long) {
    if (!preserveInUse) return
    synchronized(lock) {
        if (pendingClearGeneration == expectedGeneration) {
            pendingClearGeneration = null
        }
    }
}

internal fun AndroidSoundBackend.clearDirectoryContentsGuarded(
    targetDir: File,
    expectedGeneration: Long,
    preserveInUse: Boolean,
) {
    if (!preserveInUse) {
        val shouldClear = synchronized(lock) {
            !released && gridGeneration == expectedGeneration && dir != targetDir
        }
        if (shouldClear) {
            app.linkpoint.core.cache.DiskByteCache.deleteDirectoryContents(targetDir)
        }
        return
    }

    try {
        val canProceed = synchronized(lock) {
            !released && gridGeneration == expectedGeneration && dir == targetDir
        }
        if (!canProceed || !targetDir.isDirectory) return

        val children = targetDir.listFiles() ?: return
        for (child in children) {
            val soundId = parseStagedSoundId(child.name)
            val shouldDelete = synchronized(lock) {
                !released &&
                    gridGeneration == expectedGeneration &&
                    dir == targetDir &&
                    (soundId == null || !isSoundTrackedOrBusyLocked(soundId))
            }
            if (!shouldDelete) continue
            if (child.isDirectory) {
                val _ = runCatching { child.deleteRecursively() }
            } else {
                val _ = runCatching { child.delete() }
            }
        }
    } finally {
        synchronized(lock) {
            if (pendingClearGeneration == expectedGeneration) {
                pendingClearGeneration = null
            }
        }
    }
}

internal fun AndroidSoundBackend.parseStagedSoundId(fileName: String): UUID? {
    val uuidPart = when {
        fileName.endsWith(".ogg") -> fileName.removeSuffix(".ogg")
        fileName.endsWith(".tmp") -> fileName.substringBefore('.')
        else -> return null
    }
    return runCatching { UUID.fromString(uuidPart) }.getOrNull()
}

internal fun AndroidSoundBackend.isSoundTrackedOrBusyLocked(soundId: UUID): Boolean = soundId in stagedFiles ||
    soundId in stagingSamples ||
    soundId in decodingPcm ||
    channels.values.any { it.soundId == soundId }

/** Stop playback, unload cached samples, and delete staged `.ogg` files in the active directory. */
internal fun AndroidSoundBackend.clearStagedSoundsInternal(awaitCompletion: Boolean = true) = resetForGridSwitchInternal(newDir = null, clearOldDir = true, awaitClear = awaitCompletion)

/** Total bytes currently occupied by staged `.ogg` files on disk. */
internal fun AndroidSoundBackend.stagedBytesUsedInternal(): Long {
    val currentDir = dir
    if (!currentDir.isDirectory) return 0L
    return currentDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
}

internal fun AndroidSoundBackend.currentCacheDirInternal(): File = dir

/**
 * Reclaim oldest inactive staged `.ogg` files in the active staging directory until at least
 * [bytesToFree] bytes have been freed (or no inactive staged files remain).
 */
internal fun AndroidSoundBackend.reclaimStagedBytesInternal(bytesToFree: Long): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    val (currentDir, expectedGeneration) = synchronized(lock) {
        if (released || pendingClearGeneration == gridGeneration) return PurgeResult()
        dir to gridGeneration
    }
    if (!currentDir.isDirectory) return PurgeResult()

    seedStagedFilesFromDiskIfNeeded(currentDir, expectedGeneration)

    val candidates = ArrayList<Pair<UUID, Long>>()
    synchronized(lock) {
        if (
            released ||
            gridGeneration != expectedGeneration ||
            pendingClearGeneration == gridGeneration ||
            dir != currentDir
        ) {
            return PurgeResult()
        }
        val busy = HashSet<UUID>(channels.size + stagingSamples.size + decodingPcm.size)
        for (c in channels.values) busy += c.soundId
        busy.addAll(stagingSamples)
        busy.addAll(decodingPcm)
        for ((id, sizeBytes) in stagedFiles.entries) {
            if (id !in busy) {
                candidates += id to sizeBytes
            }
        }
    }
    if (candidates.isEmpty()) return PurgeResult()

    var filesRemoved = 0
    var bytesFreed = 0L
    for ((id, trackedSize) in candidates) {
        if (bytesFreed >= bytesToFree) break
        val stillEligible = synchronized(lock) {
            !released &&
                gridGeneration == expectedGeneration &&
                dir == currentDir &&
                id in stagedFiles &&
                id !in stagingSamples &&
                id !in decodingPcm &&
                channels.values.none { it.soundId == id }
        }
        if (!stillEligible) continue

        val file = File(currentDir, "$id.ogg")
        val fileLength = if (file.isFile) file.length() else 0L
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (deleted) {
            synchronized(lock) {
                if (
                    !released &&
                    gridGeneration == expectedGeneration &&
                    dir == currentDir &&
                    id !in stagingSamples &&
                    id !in decodingPcm &&
                    channels.values.none { it.soundId == id }
                ) {
                    val removedSize = stagedFiles.remove(id)
                    if (removedSize != null) {
                        stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                    }
                }
            }
            filesRemoved++
            bytesFreed += if (fileLength > 0L) fileLength else trackedSize
        } else if (!file.exists()) {
            synchronized(lock) {
                if (
                    !released &&
                    gridGeneration == expectedGeneration &&
                    dir == currentDir &&
                    id !in stagingSamples &&
                    id !in decodingPcm &&
                    channels.values.none { it.soundId == id }
                ) {
                    val removedSize = stagedFiles.remove(id)
                    if (removedSize != null) {
                        stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                    }
                }
            }
        }
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

/**
 * Purge inactive staged `.ogg` files in the active staging directory whose last-modified
 * timestamp is strictly older than [cutoffEpochMs].
 */
internal fun AndroidSoundBackend.purgeStagedOlderThanInternal(cutoffEpochMs: Long): PurgeResult {
    if (cutoffEpochMs <= 0L) return PurgeResult()
    val (currentDir, expectedGeneration) = synchronized(lock) {
        if (released || pendingClearGeneration == gridGeneration) return PurgeResult()
        dir to gridGeneration
    }
    if (!currentDir.isDirectory) return PurgeResult()

    seedStagedFilesFromDiskIfNeeded(currentDir, expectedGeneration)

    val candidates = ArrayList<Pair<UUID, Long>>()
    synchronized(lock) {
        if (
            released ||
            gridGeneration != expectedGeneration ||
            pendingClearGeneration == gridGeneration ||
            dir != currentDir
        ) {
            return PurgeResult()
        }
        val busy = HashSet<UUID>(channels.size + stagingSamples.size + decodingPcm.size)
        for (c in channels.values) busy += c.soundId
        busy.addAll(stagingSamples)
        busy.addAll(decodingPcm)
        for ((id, sizeBytes) in stagedFiles.entries) {
            if (id !in busy) {
                candidates += id to sizeBytes
            }
        }
    }
    if (candidates.isEmpty()) return PurgeResult()

    var filesRemoved = 0
    var bytesFreed = 0L
    for ((id, trackedSize) in candidates) {
        val stillEligible = synchronized(lock) {
            !released &&
                gridGeneration == expectedGeneration &&
                dir == currentDir &&
                id in stagedFiles &&
                id !in stagingSamples &&
                id !in decodingPcm &&
                channels.values.none { it.soundId == id }
        }
        if (!stillEligible) continue

        val file = File(currentDir, "$id.ogg")
        if (!file.isFile) {
            if (!file.exists()) {
                synchronized(lock) {
                    if (
                        !released &&
                        gridGeneration == expectedGeneration &&
                        dir == currentDir &&
                        id !in stagingSamples &&
                        id !in decodingPcm &&
                        channels.values.none { it.soundId == id }
                    ) {
                        val removedSize = stagedFiles.remove(id)
                        if (removedSize != null) {
                            stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                        }
                    }
                }
            }
            continue
        }
        if (file.lastModified() >= cutoffEpochMs) continue

        val fileLength = file.length()
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (deleted) {
            synchronized(lock) {
                if (
                    !released &&
                    gridGeneration == expectedGeneration &&
                    dir == currentDir &&
                    id !in stagingSamples &&
                    id !in decodingPcm &&
                    channels.values.none { it.soundId == id }
                ) {
                    val removedSize = stagedFiles.remove(id)
                    if (removedSize != null) {
                        stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                    }
                }
            }
            filesRemoved++
            bytesFreed += if (fileLength > 0L) fileLength else trackedSize
        } else if (!file.exists()) {
            synchronized(lock) {
                if (
                    !released &&
                    gridGeneration == expectedGeneration &&
                    dir == currentDir &&
                    id !in stagingSamples &&
                    id !in decodingPcm &&
                    channels.values.none { it.soundId == id }
                ) {
                    val removedSize = stagedFiles.remove(id)
                    if (removedSize != null) {
                        stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                    }
                }
            }
        }
    }
    return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
}

/**
 * Ensures [soundId].ogg exists on disk using atomic `.tmp` -> `.ogg` rename.
 * If [bytes] is null (e.g. after [SoundFetcher.trimMemory]), reuses an existing non-empty `.ogg` file.
 * Tracks staged `.ogg` files across spatial, SoundPool, and MediaPlayer paths and evicts LRU
 * inactive files when the total exceeds [maxStagedBytes].
 */
internal fun AndroidSoundBackend.ensureDiskFile(
    soundId: UUID,
    bytes: ByteArray?,
    targetDir: File,
    expectedGeneration: Long,
): File? {
    if (synchronized(lock) { released || gridGeneration != expectedGeneration }) return null
    val file = File(targetDir, "$soundId.ogg")
    return try {
        if (bytes == null) {
            return if (file.isFile && file.length() > 0L) {
                if (synchronized(lock) { released || gridGeneration != expectedGeneration }) return null
                trackStagedFileAndEvict(targetDir, soundId, file.length(), expectedGeneration)
                file
            } else {
                null
            }
        }
        if (!targetDir.exists()) {
            val _ = targetDir.mkdirs()
        }
        if (file.isFile && file.length() == bytes.size.toLong()) {
            if (synchronized(lock) { released || gridGeneration != expectedGeneration }) return null
            trackStagedFileAndEvict(targetDir, soundId, file.length(), expectedGeneration)
            return file
        }
        val tmp = File(targetDir, "$soundId.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(bytes)
            if (synchronized(lock) { released || gridGeneration != expectedGeneration }) {
                val _ = tmp.delete()
                return null
            }
            if (!tmp.renameTo(file)) {
                val _ = file.delete()
                if (!tmp.renameTo(file)) {
                    val _ = tmp.delete()
                    return null
                }
            }
            if (synchronized(lock) { released || gridGeneration != expectedGeneration }) {
                return null
            }
            trackStagedFileAndEvict(targetDir, soundId, file.length(), expectedGeneration)
            file
        } catch (e: Exception) {
            val _ = tmp.delete()
            throw e
        }
    } catch (e: Exception) {
        Log.w(AndroidSoundBackend.TAG, "Could not cache sound $soundId to disk: ${e.message}")
        null
    }
}

internal fun AndroidSoundBackend.seedStagedFilesFromDiskIfNeeded(currentDir: File, expectedGeneration: Long) {
    val alreadyScanned = synchronized(lock) {
        released ||
            gridGeneration != expectedGeneration ||
            pendingClearGeneration == gridGeneration ||
            scannedStagedDir == currentDir
    }
    if (alreadyScanned) return
    val existing = currentDir
        .listFiles { f -> f.isFile && f.name.endsWith(".ogg") }
        ?.sortedBy { it.lastModified() }
        ?.mapNotNull { f ->
            val id = runCatching { UUID.fromString(f.name.removeSuffix(".ogg")) }.getOrNull()
            if (id != null) id to f.length() else null
        }
        .orEmpty()
    synchronized(lock) {
        if (
            released ||
            gridGeneration != expectedGeneration ||
            pendingClearGeneration == gridGeneration ||
            dir != currentDir ||
            scannedStagedDir == currentDir
        ) {
            return
        }
        for ((id, size) in existing) {
            if (id !in stagedFiles) {
                stagedFiles[id] = size
                stagedBytesTotal += size
            }
        }
        scannedStagedDir = currentDir
    }
}

internal fun AndroidSoundBackend.trackStagedFileAndEvict(
    currentDir: File,
    soundId: UUID,
    sizeBytes: Long,
    expectedGeneration: Long,
) {
    seedStagedFilesFromDiskIfNeeded(currentDir, expectedGeneration)
    val candidates = ArrayList<UUID>()
    synchronized(lock) {
        if (released || gridGeneration != expectedGeneration || dir != currentDir) return
        val prev = stagedFiles.put(soundId, sizeBytes)
        if (prev != null) {
            stagedBytesTotal = (stagedBytesTotal - prev).coerceAtLeast(0L)
        }
        stagedBytesTotal += sizeBytes
        if (stagedBytesTotal > maxStagedBytes) {
            val busy = HashSet<UUID>(channels.size + stagingSamples.size + decodingPcm.size + 1)
            busy += soundId
            for (c in channels.values) busy += c.soundId
            busy.addAll(stagingSamples)
            busy.addAll(decodingPcm)
            val it = stagedFiles.entries.iterator()
            while (stagedBytesTotal > maxStagedBytes && it.hasNext()) {
                val (id, sz) = it.next()
                if (id in busy) continue
                it.remove()
                stagedBytesTotal = (stagedBytesTotal - sz).coerceAtLeast(0L)
                candidates += id
            }
        }
    }
    for (id in candidates) {
        val canDelete = synchronized(lock) {
            !released &&
                gridGeneration == expectedGeneration &&
                dir == currentDir &&
                id !in stagingSamples &&
                id !in decodingPcm &&
                channels.values.none { it.soundId == id }
        }
        if (canDelete) {
            val _ = runCatching { File(currentDir, "$id.ogg").delete() }
        }
    }
}

/**
 * Evict least-recently-used idle entries from [samples] and [readySamples] into
 * [detached.unloads] until `samples.size <= targetSize`, skipping sounds referenced by active
 * [channels] or [stagingSamples]. Only load-overflow eviction ([deleteStagedFiles] = true)
 * schedules conditional deletion of staged `.ogg` files.
 */
internal fun AndroidSoundBackend.evictIdleSamplesLocked(
    targetSize: Int,
    detached: AndroidSoundBackend.DetachedResources,
    deleteStagedFiles: Boolean,
) {
    val clampedTarget = targetSize.coerceAtLeast(0)
    if (samples.size <= clampedTarget) return
    val busy = HashSet<UUID>(channels.size + stagingSamples.size)
    for (c in channels.values) busy += c.soundId
    busy.addAll(stagingSamples)
    val it = samples.entries.iterator()
    while (samples.size > clampedTarget && it.hasNext()) {
        val (id, sample) = it.next()
        if (id in busy) continue
        detached.unloads += sample
        readySamples.remove(sample)
        it.remove()
        if (deleteStagedFiles) {
            detached.deleteSoundIds += id
        }
    }
    if (deleteStagedFiles && detached.deleteSoundIds.isNotEmpty()) {
        detached.deleteGeneration = gridGeneration
        detached.deleteDir = dir
    }
}

/** Keep the number of loaded samples bounded: evict LRU entries that are not playing or staging. */
internal fun AndroidSoundBackend.trimLocked(detached: AndroidSoundBackend.DetachedResources) {
    evictIdleSamplesLocked(
        targetSize = (maxSamplesLimit - 1).coerceAtLeast(0),
        detached = detached,
        deleteStagedFiles = true,
    )
}

internal fun AndroidSoundBackend.scheduleConditionalDeletes(soundIds: List<UUID>, expectedGeneration: Long, targetDir: File) {
    val snapshot = soundIds.toList()
    submitIo {
        for (id in snapshot) {
            val canDelete = synchronized(lock) {
                val ok = !released &&
                    gridGeneration == expectedGeneration &&
                    dir == targetDir &&
                    id !in samples &&
                    id !in stagingSamples &&
                    id !in decodingPcm &&
                    channels.values.none { it.soundId == id }
                if (ok) {
                    val removedSize = stagedFiles.remove(id)
                    if (removedSize != null) {
                        stagedBytesTotal = (stagedBytesTotal - removedSize).coerceAtLeast(0L)
                    }
                }
                ok
            }
            if (canDelete) {
                val _ = runCatching { File(targetDir, "$id.ogg").delete() }
            }
        }
    }
}
