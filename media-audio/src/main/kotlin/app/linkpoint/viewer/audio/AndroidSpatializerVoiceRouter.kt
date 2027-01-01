package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.ChannelSpatialState
import app.linkpoint.core.scene.Vec3
import kotlin.math.max

internal fun AndroidSoundBackend.scheduleSpatialStage(req: AndroidSoundBackend.SpatialStageRequest) {
    submitIo {
        val initialSpatial: ChannelSpatialState =
            synchronized(lock) {
                if (released || suspended || gridGeneration != req.generation || channels[req.channel] !== req.chan || !req.chan.spatialReserved) {
                    return@submitIo
                }
                req.chan.spatialState ?: fallbackSpatialState(req.chan)
            }

        val file = ensureDiskFile(req.soundId, req.bytes, req.targetDir, req.generation)
        if (file == null) {
            val finishedChannels = ArrayList<Int>(1)
            val detached = AndroidSoundBackend.DetachedResources()
            synchronized(lock) {
                if (gridGeneration == req.generation) {
                    finishNowLocked(req.channel, req.chan, finishedChannels, detached)
                }
            }
            cleanupDetached(detached)
            for (ch in finishedChannels) onFinished(ch)
            return@submitIo
        }

        var initialLoop = false
        val canStartSpatial = synchronized(lock) {
            if (!released && !suspended && gridGeneration == req.generation && channels[req.channel] === req.chan) {
                initialLoop = req.chan.loop
                true
            } else {
                false
            }
        }
        if (!canStartSpatial) return@submitIo

        val started =
            if (spatializerMonitor.status.value.isActive) {
                spatialAudioEngine.startVoice(
                    channel = req.channel,
                    soundId = req.soundId,
                    oggFile = file,
                    loop = initialLoop,
                    initialSpatial = initialSpatial,
                )
            } else {
                false
            }

        if (!started) {
            if (synchronized(lock) { !released && !suspended && gridGeneration == req.generation }) {
                fallbackToStereoAfterSpatialFailure(req.channel, req.chan)
            }
            return@submitIo
        }

        var stopOrphanSpatial = false
        var latestSpatial: ChannelSpatialState? = null
        var latestLoop: Boolean? = null
        synchronized(lock) {
            if (released || suspended || gridGeneration != req.generation || channels[req.channel] !== req.chan || !spatializerMonitor.status.value.isActive) {
                stopOrphanSpatial = true
            } else {
                req.chan.spatialActive = true
                latestSpatial = req.chan.spatialState
                if (req.chan.loop != initialLoop) {
                    latestLoop = req.chan.loop
                }
            }
        }
        if (stopOrphanSpatial) {
            spatialAudioEngine.stopVoice(req.channel)
            if (synchronized(lock) { !released && !suspended && gridGeneration == req.generation }) {
                fallbackToStereoAfterSpatialFailure(req.channel, req.chan)
            }
            return@submitIo
        }
        latestSpatial?.let { spatialAudioEngine.updateSpatial(req.channel, it) }
        latestLoop?.let { val _ = spatialAudioEngine.setVoiceLoop(req.channel, it) }
    }
}

private fun AndroidSoundBackend.fallbackToStereoAfterSpatialFailure(
    channel: Int,
    c: AndroidSoundBackend.Chan,
) {
    val finishedChannels = ArrayList<Int>(1)
    val detached = AndroidSoundBackend.DetachedResources()
    var binauralStartReq: AndroidSoundBackend.BinauralStartRequest? = null
    var pcmDecodeReq: AndroidSoundBackend.PcmDecodeRequest? = null
    var poolPlayRequest: AndroidSoundBackend.PoolPlayRequest? = null
    var shortStageRequest: AndroidSoundBackend.ShortStageRequest? = null
    var longStageRequest: AndroidSoundBackend.LongStageRequest? = null

    synchronized(lock) {
        if (released || suspended || channels[channel] !== c) return
        c.spatialReserved = false
        c.spatialActive = false
        if (binauralEnabled && mixer != null) {
            val cachedPcm = pcmCache[c.soundId]
            if (cachedPcm != null) {
                c.binauralActive = true
                binauralStartReq = AndroidSoundBackend.BinauralStartRequest(channel, c, cachedPcm)
            } else if (c.soundId !in decodingPcm) {
                decodingPcm += c.soundId
                pcmDecodeReq = AndroidSoundBackend.PcmDecodeRequest(c.soundId, sounds.peek(c.soundId)?.bytes, gridGeneration, dir)
            }
        } else if (shouldUseLongPlayerLocked(c.soundId)) {
            longStageRequest = reserveLongChannelLocked(channel, c, finishedChannels, detached)
        } else {
            val existingSample = samples[c.soundId]
            if (existingSample != null) {
                if (existingSample in readySamples) {
                    poolPlayRequest = AndroidSoundBackend.PoolPlayRequest(channel, c, existingSample)
                }
            } else if (c.soundId !in stagingSamples) {
                stagingSamples += c.soundId
                shortStageRequest = AndroidSoundBackend.ShortStageRequest(c.soundId, sounds.peek(c.soundId)?.bytes, gridGeneration, dir)
            }
        }
    }

    cleanupDetached(detached)
    for (ch in finishedChannels) onFinished(ch)
    binauralStartReq?.let { startBinauralChannelUnlocked(it) }
    pcmDecodeReq?.let { schedulePcmDecode(it) }
    poolPlayRequest?.let { startPoolChannelUnlocked(it) }
    shortStageRequest?.let { scheduleShortStage(it) }
    longStageRequest?.let { scheduleLongStage(it) }
}

internal fun AndroidSoundBackend.onSpatialVoiceFinished(channel: Int) {
    val finished =
        synchronized(lock) {
            val c = channels[channel]
            if (c != null && (c.spatialActive || c.spatialReserved)) {
                channels.remove(channel)
                c.spatialActive = false
                c.spatialReserved = false
                true
            } else {
                false
            }
        }
    if (finished) onFinished(channel)
}

internal fun AndroidSoundBackend.onSpatialVoiceLoopWrapped(channel: Int) {
    val active =
        synchronized(lock) {
            val c = channels[channel]
            c != null && c.spatialActive && c.loop
        }
    if (active) onLoopWrapped(channel)
}

internal fun AndroidSoundBackend.onSpatializerActiveChanged(active: Boolean) {
    val finishedChannels = ArrayList<Int>()
    val detached = AndroidSoundBackend.DetachedResources()
    synchronized(lock) {
        if (released || suspended) return
        for ((ch, c) in channels.toMap()) {
            val shouldReroute =
                if (active) {
                    // Promote looping spatial-eligible stereo/binaural channels on the next SoundScene tick.
                    !c.nonSpatial && c.loop && !c.spatialActive && !c.spatialReserved
                } else {
                    // Drop spatial channels so SoundScene immediately resumes them on binaural/stereo.
                    c.spatialActive || c.spatialReserved
                }
            if (shouldReroute) {
                finishNowLocked(ch, c, finishedChannels, detached)
            }
        }
    }
    cleanupDetached(detached)
    if (!active) {
        spatialAudioEngine.stopAllVoices()
    }
    for (ch in finishedChannels) onFinished(ch)
}

internal fun AndroidSoundBackend.fallbackSpatialState(c: AndroidSoundBackend.Chan): ChannelSpatialState {
    val atten = max(c.left, c.right).coerceIn(0f, 1f)
    val pan =
        if (atten > 1e-4f) {
            ((c.right - c.left) / atten).coerceIn(-1f, 1f)
        } else {
            0f
        }
    return ChannelSpatialState(
        worldPosition = lastListener?.position ?: Vec3.ZERO,
        relativeRight = pan,
        relativeForward = 1f,
        relativeUp = 0f,
        distanceMeters = 1f,
        attenuation = atten,
    )
}
