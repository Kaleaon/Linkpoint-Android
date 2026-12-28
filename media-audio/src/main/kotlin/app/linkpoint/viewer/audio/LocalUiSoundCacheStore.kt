package app.linkpoint.viewer.audio

import android.media.SoundPool
import android.util.Log
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Returns the total bytes currently occupied by cached WAV files in [cacheDir]. */
internal fun LocalUiSounds.cachedWavBytesUsedInternal(): Long = synchronized(cacheIoLock) {
    if (!cacheDir.isDirectory) return@synchronized 0L
    var total = 0L
    for (file in cacheDir.listFiles().orEmpty()) {
        if (file.isFile) {
            total += file.length().coerceAtLeast(0L)
        }
    }
    total
}

/**
 * Releases idle [SoundPool] resources and in-memory PCM caches under memory pressure.
 * When [aggressive] is true, also sweeps stale temporary/wrong-version files and idle cached
 * WAV files on [ioDispatcher] so they are re-synthesized cleanly on next playback.
 */
internal fun LocalUiSounds.trimMemoryInternal(aggressive: Boolean) {
    val releasedIdlePool = resetSoundPoolAndMemoryCaches(onlyWhenIdle = true)
    if (aggressive) {
        val _ = scope.launch(ioDispatcher) {
            if (synchronized(lock) { released }) return@launch
            if (releasedIdlePool) {
                val _ = deleteCachedWavFiles(bytesToFree = Long.MAX_VALUE, staleOnly = false)
            } else {
                val _ = deleteCachedWavFiles(bytesToFree = Long.MAX_VALUE, staleOnly = true)
            }
        }
    }
}

/**
 * Safely resets cached [SoundPool] references and in-memory PCM caches, then deletes up to
 * [bytesToFree] bytes of cached WAV files (oldest first) from [cacheDir] so future cues
 * re-synthesize cleanly on demand.
 */
internal fun LocalUiSounds.reclaimCachedWavsInternal(bytesToFree: Long): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    val _ = resetSoundPoolAndMemoryCaches(onlyWhenIdle = false)
    return deleteCachedWavFiles(bytesToFree = bytesToFree, staleOnly = false)
}

/**
 * Clears [cueCache] and resets/releases the [SoundPool] without marking this instance
 * permanently [released], allowing future cues to re-create the pool and re-synthesize WAVs
 * on demand. When [onlyWhenIdle] is true, preserves an actively playing or loading pool and
 * returns `false`.
 */
internal fun LocalUiSounds.resetSoundPoolAndMemoryCaches(onlyWhenIdle: Boolean): Boolean {
    val activePool: UiSoundPoolHandle?
    val streamsToStop: List<Int>
    val focusReleasesToCancel: List<LocalUiSounds.FocusReleaseEntry>
    val customToneToStop: LocalUiSounds.ActiveCustomTone?
    val customLoadToCancel: Job?
    synchronized(lock) {
        if (released) return false
        cueCache.clear()
        if (onlyWhenIdle) {
            pruneExpiredStreamsLocked(clockMs())
            val busy = activeStreams.isNotEmpty() ||
                pendingInteractionStops.isNotEmpty() ||
                inFlightPlays > 0 ||
                pendingEffects.isNotEmpty() ||
                pendingInteractions.isNotEmpty() ||
                loadingEffects.isNotEmpty() ||
                loadingInteractions.isNotEmpty() ||
                activeCustomTone != null ||
                customToneLoad != null
            if (busy) return false
        }
        backgroundGeneration++
        customToneSeq++
        invalidateInFlightTokensLocked(nonBypassOnly = false)
        activePool = pool
        pool = null
        streamsToStop = activeStreams.map { it.streamId } + pendingInteractionStops
        activeStreams.clear()
        pendingInteractionStops.clear()
        focusReleasesToCancel = focusReleaseJobs.toList()
        focusReleaseJobs.clear()
        customToneToStop = activeCustomTone
        activeCustomTone = null
        customLoadToCancel = customToneLoad?.job
        customToneLoad = null
        sampleIds.clear()
        sampleToEffect.clear()
        interactionSampleIds.clear()
        sampleToInteraction.clear()
        readySamples.clear()
        failedLoadSamples.clear()
        pendingUnloadSamples.clear()
        loadingEffects.clear()
        pendingEffects.clear()
        loadingInteractions.clear()
        pendingInteractions.clear()
        activeInteractionProfile = null
    }
    customLoadToCancel?.cancel()
    focusReleasesToCancel.forEach { it.job.cancel() }
    if (activePool != null || focusReleasesToCancel.isNotEmpty() || customToneToStop != null) {
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            customToneToStop?.let { releaseCustomToneUnlocked(it) }
            if (activePool != null) {
                for (streamId in streamsToStop) {
                    val _ = runCatching { activePool.stop(streamId) }
                }
                val _ = runCatching { activePool.release() }
            }
            for (entry in focusReleasesToCancel) {
                policyCoordinator?.releaseFocusLease(entry.lease)
            }
        }
    }
    return true
}

internal fun LocalUiSounds.deleteCachedWavFiles(
    bytesToFree: Long,
    staleOnly: Boolean,
): PurgeResult {
    if (bytesToFree <= 0L) return PurgeResult()
    return synchronized(cacheIoLock) {
        if (!cacheDir.isDirectory) return@synchronized PurgeResult()
        val versionSuffix = "_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav"
        val candidates = cacheDir.listFiles()
            .orEmpty()
            .filter { it.isFile }
            .sortedBy { it.lastModified() }
        var filesRemoved = 0
        var bytesFreed = 0L
        for (file in candidates) {
            if (bytesFreed >= bytesToFree) break
            if (staleOnly) {
                val name = file.name
                val isStaleTmp = name.endsWith(".tmp")
                val isStaleOrInvalidWav = name.endsWith(".wav") && (!name.endsWith(versionSuffix) || !LocalUiSounds.isValidMonoWavFile(file))
                if (!isStaleTmp && !isStaleOrInvalidWav) continue
            }
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
        if (!staleOnly && filesRemoved > 0) {
            cachePruned = false
        }
        PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }
}

internal fun LocalUiSounds.stageAndLoadAsync(effect: UiSoundEffect) {
    val _ = scope.launch(ioDispatcher) {
        try {
            if (synchronized(lock) { released }) return@launch

            val wavFile = writeCueWav(effect)
            val activePool = ensurePool() ?: return@launch
            if (synchronized(lock) { released }) return@launch

            val sampleId = activePool.load(wavFile.absolutePath)
            var playDispatch: LocalUiSounds.PlayDispatch? = null
            synchronized(lock) {
                val _ = loadingEffects.remove(effect)
                if (released || pool !== activePool) {
                    val _ = pendingEffects.remove(effect)
                    return@synchronized
                }
                if (sampleId <= 0) {
                    val _ = Log.w(LocalUiSounds.TAG, "SoundPool.load returned $sampleId for $effect")
                    val _ = pendingEffects.remove(effect)
                    return@synchronized
                }
                if (failedLoadSamples.remove(sampleId)) {
                    val _ = readySamples.remove(sampleId)
                    val _ = pendingEffects.remove(effect)
                    return@synchronized
                }
                sampleIds[effect] = sampleId
                sampleToEffect[sampleId] = effect
                if (sampleId in readySamples) {
                    val pending = pendingEffects.remove(effect)
                    if (pending != null) {
                        playDispatch = preparePendingPlayLocked(
                            activePool = activePool,
                            effect = effect,
                            cooldownBucket = pending.cooldownBucket,
                            sampleId = sampleId,
                            userInitiated = pending.userInitiated,
                            bypassDnd = pending.bypassDnd,
                        )
                    }
                }
            }
            playDispatch?.let { dispatch ->
                audioWorkQueue.enqueue {
                    val _ = executePlayUnlocked(dispatch)
                }
            }
        } catch (ce: CancellationException) {
            synchronized(lock) {
                val _ = loadingEffects.remove(effect)
                val _ = pendingEffects.remove(effect)
            }
            throw ce
        } catch (err: Exception) {
            val _ = Log.w(LocalUiSounds.TAG, "Local UI sound $effect failed to load: ${err.message}")
            synchronized(lock) {
                val _ = loadingEffects.remove(effect)
                val _ = pendingEffects.remove(effect)
            }
        }
    }
}

internal fun LocalUiSounds.ensurePool(): UiSoundPoolHandle? {
    synchronized(lock) {
        if (released) return null
        pool?.let { return it }
    }

    val created = poolFactory()
    created.setOnLoadCompleteListener { id, status -> onLoadComplete(id, status) }

    var duplicateToRelease: UiSoundPoolHandle? = null
    val chosen: UiSoundPoolHandle?
    synchronized(lock) {
        when {
            released -> {
                duplicateToRelease = created
                chosen = null
            }

            pool != null -> {
                duplicateToRelease = created
                chosen = pool
            }

            else -> {
                pool = created
                chosen = created
            }
        }
    }
    duplicateToRelease?.takeIf { it !== chosen }?.let { unused ->
        val _ = runCatching { unused.release() }
    }
    return chosen
}

internal fun LocalUiSounds.stageAndLoadInteractionAsync(key: LocalUiSounds.CueCacheKey) {
    val _ = scope.launch(ioDispatcher) {
        try {
            if (synchronized(lock) { released }) return@launch

            val wavFile = writeInteractionWav(key)
            val activePool = ensurePool() ?: return@launch
            if (synchronized(lock) { released }) return@launch

            val sampleId = activePool.load(wavFile.absolutePath)
            var playDispatch: LocalUiSounds.InteractionPlayDispatch? = null
            var staleSampleToUnload: Int? = null
            synchronized(lock) {
                val _ = loadingInteractions.remove(key)
                if (released || pool !== activePool) {
                    val _ = pendingInteractions.remove(key)
                    return@synchronized
                }
                if (sampleId <= 0) {
                    val _ = Log.w(LocalUiSounds.TAG, "SoundPool.load returned $sampleId for interaction $key")
                    val _ = pendingInteractions.remove(key)
                    return@synchronized
                }
                if (failedLoadSamples.remove(sampleId)) {
                    val _ = readySamples.remove(sampleId)
                    val _ = pendingInteractions.remove(key)
                    return@synchronized
                }
                val currentProfile = activeInteractionProfile
                if (currentProfile != null && key.profile != currentProfile) {
                    val _ = pendingInteractions.remove(key)
                    if (readySamples.remove(sampleId)) {
                        staleSampleToUnload = sampleId
                    } else {
                        val _ = pendingUnloadSamples.add(sampleId)
                    }
                    return@synchronized
                }
                interactionSampleIds[key] = sampleId
                sampleToInteraction[sampleId] = key
                if (sampleId in readySamples) {
                    val pendingUserInitiated = pendingInteractions.remove(key)
                    if (pendingUserInitiated != null) {
                        playDispatch = preparePendingInteractionPlayLocked(
                            activePool = activePool,
                            key = key,
                            sampleId = sampleId,
                            userInitiated = pendingUserInitiated,
                        )
                    }
                }
            }
            if (staleSampleToUnload != null || playDispatch != null) {
                val unloadId = staleSampleToUnload
                val interactionDispatch = playDispatch
                audioWorkQueue.enqueue {
                    unloadId?.let { id ->
                        val _ = runCatching { activePool.unload(id) }
                    }
                    interactionDispatch?.let { executeInteractionPlayUnlocked(it) }
                }
            }
        } catch (ce: CancellationException) {
            synchronized(lock) {
                val _ = loadingInteractions.remove(key)
                val _ = pendingInteractions.remove(key)
            }
            throw ce
        } catch (err: Exception) {
            val _ = Log.w(LocalUiSounds.TAG, "UI interaction sound ${key.sound} (${key.profile}) failed to load: ${err.message}")
            synchronized(lock) {
                val _ = loadingInteractions.remove(key)
                val _ = pendingInteractions.remove(key)
            }
        }
    }
}

internal fun LocalUiSounds.onLoadComplete(sampleId: Int, status: Int) {
    var playDispatch: LocalUiSounds.PlayDispatch? = null
    var interactionDispatch: LocalUiSounds.InteractionPlayDispatch? = null
    var poolToUnload: UiSoundPoolHandle? = null
    var sampleToUnload: Int? = null
    synchronized(lock) {
        if (released) return
        if (pendingUnloadSamples.remove(sampleId)) {
            if (status == 0) {
                poolToUnload = pool
                sampleToUnload = sampleId
            }
            return@synchronized
        }
        if (status != 0) {
            val _ = Log.w(LocalUiSounds.TAG, "UI SoundPool load failed for sample $sampleId (status $status)")
            val failedEffect = sampleToEffect.remove(sampleId)
            val failedInteraction = sampleToInteraction.remove(sampleId)
            if (failedEffect != null) {
                val _ = sampleIds.remove(failedEffect)
                val _ = readySamples.remove(sampleId)
                val _ = pendingEffects.remove(failedEffect)
            }
            if (failedInteraction != null) {
                val _ = interactionSampleIds.remove(failedInteraction)
                val _ = readySamples.remove(sampleId)
                val _ = pendingInteractions.remove(failedInteraction)
            }
            if (failedEffect == null && failedInteraction == null) {
                val _ = failedLoadSamples.add(sampleId)
            }
            return
        }

        val _ = readySamples.add(sampleId)
        val activePool = pool ?: return
        val effect = sampleToEffect[sampleId]
        if (effect != null) {
            val pending = pendingEffects.remove(effect)
            if (pending != null) {
                playDispatch = preparePendingPlayLocked(
                    activePool = activePool,
                    effect = effect,
                    cooldownBucket = pending.cooldownBucket,
                    sampleId = sampleId,
                    userInitiated = pending.userInitiated,
                    bypassDnd = pending.bypassDnd,
                )
            }
            return@synchronized
        }
        val interactionKey = sampleToInteraction[sampleId] ?: return
        val pendingUserInitiated = pendingInteractions.remove(interactionKey)
        if (pendingUserInitiated != null) {
            interactionDispatch = preparePendingInteractionPlayLocked(
                activePool = activePool,
                key = interactionKey,
                sampleId = sampleId,
                userInitiated = pendingUserInitiated,
            )
        }
    }

    val unloadPool = poolToUnload
    val unloadId = sampleToUnload
    if (unloadPool != null && unloadId != null) {
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            val _ = runCatching { unloadPool.unload(unloadId) }
        }
        return
    }
    val pendingPlay = playDispatch
    val pendingInteraction = interactionDispatch
    if (pendingPlay != null || pendingInteraction != null) {
        pendingPlay?.let(::enqueueEvictionCleanup)
        audioWorkQueue.enqueue {
            val _ = pendingPlay?.let { executePlayUnlocked(it) }
            pendingInteraction?.let { executeInteractionPlayUnlocked(it) }
        }
    }
}

internal fun LocalUiSounds.pruneCacheOnce() {
    if (cachePruned) return
    synchronized(cacheIoLock) {
        if (cachePruned) return
        if (cacheDir.isDirectory) {
            val versionSuffix = "_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav"
            val files = cacheDir.listFiles()
            if (files != null) {
                for (file in files) {
                    if (!file.isFile) continue
                    val name = file.name
                    val isStaleTmp = name.endsWith(".tmp")
                    val isStaleOrInvalidWav = name.endsWith(".wav") && (!name.endsWith(versionSuffix) || !LocalUiSounds.isValidMonoWavFile(file))
                    if (isStaleTmp || isStaleOrInvalidWav) {
                        val _ = file.delete()
                    }
                }
            }
        }
        cachePruned = true
    }
}

internal fun LocalUiSounds.writeCueWav(effect: UiSoundEffect): File {
    pruneCacheOnce()
    val fileName = "${effect.name.lowercase(Locale.US)}_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav"
    val existing = File(cacheDir, fileName)
    if (LocalUiSounds.isValidMonoWavFile(existing)) {
        return existing
    }
    val pcm = synthesizer(effect)
    return synchronized(cacheIoLock) {
        pruneCacheOnce()
        writeWavFile(
            fileName = fileName,
            pcm = pcm,
        )
    }
}

internal fun LocalUiSounds.writeInteractionWav(key: LocalUiSounds.CueCacheKey): File {
    pruneCacheOnce()
    val fileName = "interaction_${key.profile.name.lowercase(Locale.US)}_${key.sound.name.lowercase(Locale.US)}_v${LocalUiSounds.SYNTH_CACHE_VERSION}.wav"
    val existing = File(cacheDir, fileName)
    if (LocalUiSounds.isValidMonoWavFile(existing)) {
        return existing
    }
    val pcm = LocalUiSounds.synthesizeInteractionPcm(key.sound, key.profile)
    return synchronized(cacheIoLock) {
        pruneCacheOnce()
        writeWavFile(
            fileName = fileName,
            pcm = pcm,
        )
    }
}

internal fun LocalUiSounds.writeWavFile(fileName: String, pcm: ShortArray): File {
    if (!cacheDir.exists() && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
        error("Unable to create UI sounds cache directory: ${cacheDir.absolutePath}")
    }
    val wavBytes = LocalUiSounds.encodeMonoWav(pcm)
    val target = File(cacheDir, fileName)
    val tmp = File(cacheDir, "$fileName.${System.nanoTime()}.tmp")
    try {
        tmp.writeBytes(wavBytes)
        if (!tmp.renameTo(target)) {
            val _ = target.delete()
            if (!tmp.renameTo(target)) {
                val _ = tmp.delete()
                error("Unable to move UI sound WAV into place: ${target.absolutePath}")
            }
        }
        return target
    } catch (err: Exception) {
        val _ = tmp.delete()
        throw err
    }
}

internal class AndroidUiSoundPoolHandle(
    private val delegate: SoundPool,
) : UiSoundPoolHandle {
    override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
        delegate.setOnLoadCompleteListener { _, sampleId, status -> listener(sampleId, status) }
    }

    override fun load(path: String): Int = delegate.load(path, 1)

    override fun unload(sampleId: Int): Boolean = delegate.unload(sampleId)

    override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int = delegate.play(sampleId, leftVolume, rightVolume, 1, 0, 1f)

    override fun stop(streamId: Int) {
        delegate.stop(streamId)
    }

    override fun release() {
        delegate.release()
    }
}
