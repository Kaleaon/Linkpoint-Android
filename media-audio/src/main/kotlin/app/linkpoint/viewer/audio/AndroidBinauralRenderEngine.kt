package app.linkpoint.viewer.audio

import android.media.SoundPool
import android.os.Process
import android.util.Log
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.SpatialSourcePose
import java.io.File
import java.util.UUID
import kotlin.concurrent.withLock

internal fun AndroidSoundBackend.ensureBinauralEngineStarted() {
    val shouldStart = synchronized(lock) {
        if (released || !binauralEnabled || mixer == null || binauralEngineStartAttempted) {
            false
        } else {
            binauralEngineStartAttempted = true
            true
        }
    }
    if (shouldStart) {
        startBinauralEngine()
    }
}

internal fun AndroidSoundBackend.startBinauralEngine() {
    val sinkFactory = audioSinkFactory ?: return
    val activeMixer = mixer ?: return
    val sink = runCatching { sinkFactory() }.getOrElse { e ->
        Log.w(AndroidSoundBackend.TAG, "AudioTrack binaural sink unavailable (${e.message}); falling back to SoundPool/MediaPlayer")
        binauralEnabled = false
        ensureLegacySoundPoolInitAsync()
        return
    }

    headTrackerFactory?.let { factory ->
        runCatching {
            val tracker = factory { qx, qy, qz, qw ->
                activeMixer.setHeadTrackingRotation(qx, qy, qz, qw)
            }
            tracker.start()
            val stopImmediately = synchronized(lock) {
                if (released || suspended) {
                    if (!released) {
                        headTracker = tracker
                    }
                    true
                } else {
                    headTracker = tracker
                    false
                }
            }
            if (stopImmediately) {
                val _ = runCatching { tracker.stop() }
            }
        }.onFailure { e ->
            Log.w(AndroidSoundBackend.TAG, "Optional HeadTracker init skipped: ${e.message}")
        }
    }

    val thread = Thread(
        { runBinauralRenderLoop(activeMixer, sink) },
        "BinauralAudioRender",
    ).apply {
        isDaemon = true
    }
    val shouldStart = synchronized(lock) {
        if (released) {
            false
        } else {
            audioSink = sink
            renderThread = thread
            true
        }
    }
    if (shouldStart) {
        thread.start()
    } else {
        val _ = runCatching { sink.stopAndRelease() }
    }
}

internal fun AndroidSoundBackend.runBinauralRenderLoop(activeMixer: BinauralHrtfMixer, sink: AndroidSoundBackend.StereoAudioSink) {
    val _ = runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
    val pcm16Scratch = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
    var playing = false
    var idleSinceNs = 0L

    try {
        while (!renderStopped.get()) {
            if (renderSuspended.get()) {
                if (playing) {
                    if (!renderSinkPaused.getAndSet(true)) {
                        val _ = runCatching { sink.pauseAndFlush() }
                    }
                    playing = false
                    idleSinceNs = 0L
                }
                renderWakeLock.withLock {
                    while (!renderStopped.get() && renderSuspended.get()) {
                        renderThreadParked.set(true)
                        onRenderThreadParked?.invoke()
                        val _ = runCatching {
                            renderWakeCondition.await()
                        }
                    }
                    renderThreadParked.set(false)
                }
                continue
            }
            val _ = renderLoopIterations.incrementAndGet()
            if (activeMixer.activeSourceCount == 0) {
                if (playing) {
                    val now = System.nanoTime()
                    if (idleSinceNs == 0L) {
                        idleSinceNs = now
                    } else if (now - idleSinceNs >= AndroidSoundBackend.IDLE_PAUSE_NS) {
                        renderSinkPaused.set(true)
                        val _ = runCatching { sink.pauseAndFlush() }
                        playing = false
                        idleSinceNs = 0L
                    }
                }
                if (!playing) {
                    renderWakeLock.withLock {
                        while (!renderStopped.get() && !renderSuspended.get() && activeMixer.activeSourceCount == 0) {
                            renderThreadIdleParked.set(true)
                            onRenderThreadIdleParked?.invoke()
                            val _ = runCatching {
                                renderWakeCondition.await()
                            }
                        }
                        renderThreadIdleParked.set(false)
                    }
                    continue
                }
            } else {
                idleSinceNs = 0L
                if (!playing || renderSinkPaused.getAndSet(false)) {
                    val _ = runCatching { sink.play() }
                    playing = true
                }
            }

            val _ = activeMixer.renderBlock(pcm16Scratch, BinauralHrtfMixer.BLOCK_FRAMES)
            pcmTapSink.get()?.onPcmBlock(pcm16Scratch, 0, pcm16Scratch.size)
            val written = runCatching {
                sink.write(pcm16Scratch, 0, pcm16Scratch.size)
            }.getOrDefault(-1)
            if (written < 0 && !renderStopped.get() && !renderSuspended.get()) {
                val _ = runCatching { Thread.sleep(10L) }
            }
        }
    } finally {
        renderThreadParked.set(false)
        renderThreadIdleParked.set(false)
        val _ = runCatching { sink.stopAndRelease() }
    }
}

/**
 * Attach a non-blocking PCM tap sink receiving each mixed 44.1 kHz stereo block from
 * [runBinauralRenderLoop]. Closing the returned handle detaches this sink without affecting
 * any newer tap that may have replaced it.
 */
internal fun AndroidSoundBackend.attachPcmTapInternal(sink: AndroidSoundBackend.PcmTapSink): AutoCloseable {
    pcmTapSink.set(sink)
    ensureBinauralEngineStarted()
    return AutoCloseable {
        val _ = pcmTapSink.compareAndSet(sink, null)
    }
}

internal fun AndroidSoundBackend.wakeRenderThread() {
    renderWakeLock.withLock {
        renderWakeCondition.signalAll()
    }
}

internal fun AndroidSoundBackend.suspendInternal() {
    val detached = AndroidSoundBackend.DetachedResources()
    val activeTracker: AndroidSoundBackend.HeadTrackerHandle?
    val activeSink: AndroidSoundBackend.StereoAudioSink?
    synchronized(lock) {
        if (released || suspended) return
        suspended = true
        for ((ch, c) in channels) stopChannelLocked(ch, c, detached)
        channels.clear()
        activeTracker = headTracker
        activeSink = audioSink
    }

    renderSuspended.set(true)
    mixer?.stopAll()
    if (activeSink != null) {
        renderSinkPaused.set(true)
        val _ = runCatching { activeSink.pauseAndFlush() }
    }
    wakeRenderThread()
    activeTracker?.let { val _ = runCatching { it.stop() } }
    cleanupDetached(detached)
    spatialAudioEngine.stopAllVoices()
}

internal fun AndroidSoundBackend.resumeInternal() {
    val activeTracker: AndroidSoundBackend.HeadTrackerHandle?
    synchronized(lock) {
        if (released || !suspended) return
        suspended = false
        activeTracker = headTracker
    }

    renderSuspended.set(false)
    activeTracker?.let { val _ = runCatching { it.start() } }
    wakeRenderThread()
}

internal fun AndroidSoundBackend.playBinaural(
    channel: Int,
    soundId: UUID,
    loop: Boolean,
    left: Float,
    right: Float,
    nonSpatial: Boolean,
) {
    if (synchronized(lock) { released || suspended }) return
    ensureBinauralEngineStarted()
    if (!binauralEnabled) {
        playLegacy(channel, soundId, loop, left, right, nonSpatial)
        return
    }
    val detached = AndroidSoundBackend.DetachedResources()
    var spatialStageRequest: AndroidSoundBackend.SpatialStageRequest? = null
    var startReq: AndroidSoundBackend.BinauralStartRequest? = null
    var decodeReq: AndroidSoundBackend.PcmDecodeRequest? = null
    val useSpatial = !nonSpatial && spatializerMonitor.status.value.isActive && spatialAudioEngine.maxVoices > 0

    synchronized(lock) {
        if (released || suspended) return
        channels[channel]?.let { previous ->
            stopChannelLocked(channel, previous, detached)
        }
        val c = AndroidSoundBackend.Chan(channel, soundId, loop, left, right, nonSpatial = nonSpatial)
        channels[channel] = c
        val activeSpatialCount =
            if (useSpatial) {
                channels.values.count { it.spatialReserved || it.spatialActive }
            } else {
                0
            }
        if (useSpatial && activeSpatialCount < spatialAudioEngine.maxVoices) {
            c.spatialReserved = true
            spatialStageRequest = AndroidSoundBackend.SpatialStageRequest(channel, c, soundId, sounds.peek(soundId)?.bytes, gridGeneration, dir)
        } else {
            val cachedPcm = pcmCache[soundId]
            if (cachedPcm != null) {
                c.binauralActive = true
                startReq = AndroidSoundBackend.BinauralStartRequest(channel, c, cachedPcm)
            } else if (soundId !in decodingPcm) {
                decodingPcm += soundId
                decodeReq = AndroidSoundBackend.PcmDecodeRequest(soundId, sounds.peek(soundId)?.bytes, gridGeneration, dir)
            }
        }
    }

    cleanupDetached(detached)
    spatialStageRequest?.let { scheduleSpatialStage(it) }
    startReq?.let { startBinauralChannelUnlocked(it) }
    decodeReq?.let { schedulePcmDecode(it) }
}

internal fun AndroidSoundBackend.startBinauralChannelUnlocked(req: AndroidSoundBackend.BinauralStartRequest) {
    val activeMixer = mixer ?: return
    val left: Float
    val right: Float
    val pose: SpatialSourcePose?
    synchronized(lock) {
        if (released || suspended || channels[req.channel] !== req.chan) return
        left = req.chan.left
        right = req.chan.right
        pose = if (req.chan.nonSpatial) null else req.chan.pose
    }
    val started = activeMixer.startSource(
        channel = req.channel,
        pcmMono44k = req.pcm,
        loop = req.chan.loop,
        fallbackLeft = left,
        fallbackRight = right,
        pose = pose,
        nonSpatial = req.chan.nonSpatial,
    )
    if (started) {
        wakeRenderThread()
    } else {
        val finishedChannels = ArrayList<Int>(1)
        val detached = AndroidSoundBackend.DetachedResources()
        synchronized(lock) {
            finishNowLocked(req.channel, req.chan, finishedChannels, detached)
        }
        cleanupDetached(detached)
        for (ch in finishedChannels) onFinished(ch)
    }
}

internal fun AndroidSoundBackend.schedulePcmDecode(req: AndroidSoundBackend.PcmDecodeRequest) {
    val decoder = pcmDecoder ?: return
    submitIo {
        val shouldContinue = synchronized(lock) {
            if (released || gridGeneration != req.generation) {
                false
            } else if (suspended || req.soundId !in decodingPcm) {
                val _ = decodingPcm.remove(req.soundId)
                false
            } else {
                true
            }
        }
        if (!shouldContinue) return@submitIo

        val diskFile = File(req.targetDir, "${req.soundId}.ogg").takeIf { it.isFile && it.length() > 0L }
        val decoded = decoder.decode(req.bytes, diskFile)

        val finishedChannels = ArrayList<Int>(2)
        val detached = AndroidSoundBackend.DetachedResources()
        val startRequests = ArrayList<AndroidSoundBackend.BinauralStartRequest>(2)

        synchronized(lock) {
            if (released || gridGeneration != req.generation) return@synchronized
            val _ = decodingPcm.remove(req.soundId)
            if (decoded == null || decoded.isEmpty()) {
                for ((channel, c) in channels.toMap()) {
                    if (c.soundId == req.soundId && !c.binauralActive && !c.spatialActive && !c.spatialReserved) {
                        finishNowLocked(channel, c, finishedChannels, detached)
                    }
                }
            } else {
                putPcmLocked(req.soundId, decoded)
                if (!suspended) {
                    for ((channel, c) in channels.toMap()) {
                        if (c.soundId == req.soundId && !c.binauralActive && !c.spatialActive && !c.spatialReserved) {
                            c.binauralActive = true
                            startRequests += AndroidSoundBackend.BinauralStartRequest(channel, c, decoded)
                        }
                    }
                }
            }
        }

        cleanupDetached(detached)
        for (ch in finishedChannels) onFinished(ch)
        for (start in startRequests) startBinauralChannelUnlocked(start)
    }
}

internal fun AndroidSoundBackend.putPcmLocked(soundId: UUID, pcm: FloatArray) {
    pcmCache.remove(soundId)?.let { old ->
        pcmCacheBytes = (pcmCacheBytes - old.size * 4L).coerceAtLeast(0L)
    }
    pcmCache[soundId] = pcm
    pcmCacheBytes += pcm.size * 4L

    if (pcmCache.size <= AndroidSoundBackend.MAX_PCM_ENTRIES && pcmCacheBytes <= maxPcmCacheBytesLimit) return
    val busy = HashSet<UUID>(channels.size + decodingPcm.size)
    for (c in channels.values) busy += c.soundId
    busy.addAll(decodingPcm)
    busy += soundId
    val it = pcmCache.entries.iterator()
    while ((pcmCache.size > AndroidSoundBackend.MAX_PCM_ENTRIES || pcmCacheBytes > maxPcmCacheBytesLimit) && it.hasNext()) {
        val (id, buf) = it.next()
        if (id in busy) continue
        pcmCacheBytes = (pcmCacheBytes - buf.size * 4L).coerceAtLeast(0L)
        it.remove()
    }
}

/**
 * Update the decoded PCM cache ceiling in bytes and the budget-scaled legacy `SoundPool`
 * sample limit, then immediately evict least-recently-used idle buffers and idle `SoundPool`
 * samples over the new limits without interrupting active channels, in-flight decodes/staging,
 * or deleting staged `.ogg` files on disk.
 */

internal fun AndroidSoundBackend.onBinauralChannelFinished(channel: Int) {
    val finished = synchronized(lock) {
        val c = channels[channel]
        if (c != null && c.binauralActive) {
            channels.remove(channel)
            c.binauralActive = false
            true
        } else {
            false
        }
    }
    if (finished) onFinished(channel)
}
