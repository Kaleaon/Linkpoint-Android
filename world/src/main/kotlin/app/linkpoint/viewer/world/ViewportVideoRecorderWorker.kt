package app.linkpoint.viewer.world

import android.media.MediaCodec
import android.media.MediaFormat
import app.linkpoint.core.scene.GopReplayRingBuffer
import app.linkpoint.core.scene.ReplayBufferSnapshot
import app.linkpoint.core.scene.SyntheticPtsRetimer
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class PendingMuxerSample(
    val isAudio: Boolean,
    val bytes: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int,
)

internal class RecordingResources(
    val codec: VideoCodecHandle,
    val surface: VideoSurfaceHandle,
    val muxer: VideoMuxerHandle?,
    val tempFile: File?,
    val audioCodec: AudioCodecHandle? = null,
    val audioTap: VideoAudioPcmTap? = null,
    clockOriginNanos: Long = 0L,
    val replayBuffer: GopReplayRingBuffer? = null,
    val encodedWidth: Int = 0,
    val encodedHeight: Int = 0,
    val orientationHintDegrees: Int = 0,
    val syntheticPtsRetimer: SyntheticPtsRetimer? = null,
    val maxTempFileBytesOverride: Long? = null,
) {
    val isReplayMode: Boolean
        get() = replayBuffer != null

    val isRotatedEncoding: Boolean
        get() = orientationHintDegrees == 90 || orientationHintDegrees == 270

    fun displayWidthFor(resolution: VideoResolution): Int = when {
        encodedWidth <= 0 || encodedHeight <= 0 -> resolution.width
        isRotatedEncoding -> encodedHeight
        else -> encodedWidth
    }

    fun displayHeightFor(resolution: VideoResolution): Int = when {
        encodedWidth <= 0 || encodedHeight <= 0 -> resolution.height
        isRotatedEncoding -> encodedWidth
        else -> encodedHeight
    }

    @Volatile var videoOutputFormat: MediaFormat? = null

    @Volatile var audioOutputFormat: MediaFormat? = null
    private val mediaLock = Any()
    private val mediaReleased = AtomicBoolean(false)
    private val tempFileDeleted = AtomicBoolean(false)
    val sessionEosSeen = AtomicBoolean(false)
    val videoEosSeen = AtomicBoolean(false)
    val audioEosSeen = AtomicBoolean(audioCodec == null)
    val audioInputEosQueued = AtomicBoolean(audioCodec == null)
    val sessionFaulted = AtomicBoolean(false)
    val videoTimestampNormalizer = VideoTimestampNormalizer(clockOriginNanos)
    val audioFramePacer = if (audioCodec != null) {
        AudioFramePacer(
            sampleRateHz = audioTap?.sampleRateHz ?: ViewportVideoRecorder.AUDIO_SAMPLE_RATE_HZ,
            channelCount = audioTap?.channelCount ?: ViewportVideoRecorder.AUDIO_CHANNEL_COUNT,
            clockOriginNanos = clockOriginNanos,
        )
    } else {
        null
    }
    val audioScratch = if (audioCodec != null) ShortArray(ViewportVideoRecorder.AUDIO_FEED_FRAMES * ViewportVideoRecorder.AUDIO_CHANNEL_COUNT) else null
    var pendingAudioFrames: Int = 0
    var pendingAudioPtsUs: Long = 0L
    val pendingSamples = ArrayList<PendingMuxerSample>()
    var lastAudioPtsUs: Long = Long.MIN_VALUE
    var writtenBytes: Long = 0L

    @Volatile var faultMessage: String? = null

    @Volatile var allowSurfaceRelease: Boolean = true

    val hasAudio: Boolean
        get() = audioCodec != null

    fun signalEndOfInputStreamIfActive() {
        synchronized(mediaLock) {
            if (mediaReleased.get()) return
            val _ = runCatching { codec.signalEndOfInputStream() }
        }
    }

    fun releaseMediaOnce(
        isMuxerStarted: () -> Boolean,
        onMuxerStateReset: () -> Unit,
        releaseSurface: Boolean = true,
    ) {
        synchronized(mediaLock) {
            if (!mediaReleased.compareAndSet(false, true)) return
            audioTap?.let { tap -> val _ = runCatching { tap.close() } }
            val _ = runCatching { codec.stop() }
            val _ = runCatching { codec.release() }
            audioCodec?.let { ac ->
                val _ = runCatching { ac.stop() }
                val _ = runCatching { ac.release() }
            }
            if (releaseSurface && allowSurfaceRelease) {
                val _ = runCatching { surface.release() }
            }
            val activeMuxer = muxer
            if (activeMuxer != null) {
                if (isMuxerStarted()) {
                    val _ = runCatching { activeMuxer.stop() }
                }
                val _ = runCatching { activeMuxer.release() }
            }
            pendingSamples.clear()
            replayBuffer?.clear()
            onMuxerStateReset()
        }
    }

    fun deleteTempFileOnce() {
        val file = tempFile ?: return
        if (!tempFileDeleted.compareAndSet(false, true)) return
        ViewportVideoRecorder.unregisterActiveTempFile(file)
        val _ = runCatching { file.delete() }
    }
}

internal fun ViewportVideoRecorder.extractTrailingReplayMp4Internal(
    trailingDurationMs: Long = ViewportVideoRecorder.DEFAULT_MOTION_PHOTO_DURATION_MS,
): ReplayMicroVideoClip? {
    if (stateMachine.state != VideoRecordingState.ARMED_REPLAY) return null
    val resources = synchronized(resourceLock) { activeResources } ?: return null
    val ringBuffer = resources.replayBuffer ?: return null
    val videoFormat = resources.videoOutputFormat ?: return null
    val audioFormat = resources.audioOutputFormat
    val clampedDurationMs = trailingDurationMs.coerceIn(ViewportVideoRecorder.MIN_MOTION_PHOTO_DURATION_MS, ViewportVideoRecorder.MAX_MOTION_PHOTO_DURATION_MS)
    val snapshot = ringBuffer.snapshotTrailingRebased(clampedDurationMs)
    if (snapshot.isEmpty) return null

    val resolution = activeResolution
    val orientationHintDegrees = resources.orientationHintDegrees
    val displayWidth = resources.displayWidthFor(resolution)
    val displayHeight = resources.displayHeightFor(resolution)
    var tempFile: File? = null
    var muxer: VideoMuxerHandle? = null
    var localMuxerStarted = false
    return try {
        tempFile = File.createTempFile(ViewportVideoRecorder.TEMP_MOTION_PREFIX, ViewportVideoRecorder.TEMP_CLIP_SUFFIX, appContext.cacheDir)
        ViewportVideoRecorder.registerActiveTempFile(tempFile)
        muxer = backend.createMuxerForFile(tempFile)
        muxer.setOrientationHint(orientationHintDegrees)
        val vTrack = muxer.addTrack(videoFormat)
        val aTrack = if (audioFormat != null && snapshot.audioSamples.isNotEmpty()) {
            muxer.addTrack(audioFormat)
        } else {
            -1
        }
        muxer.start()
        localMuxerStarted = true

        val bufferInfo = MediaCodec.BufferInfo()
        for (sample in snapshot.videoSamples) {
            bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
            muxer.writeSampleData(vTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
        }
        if (aTrack >= 0) {
            for (sample in snapshot.audioSamples) {
                bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                muxer.writeSampleData(aTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
            }
        }
        muxer.stop()
        localMuxerStarted = false
        muxer.release()
        muxer = null

        val mp4Bytes = tempFile.readBytes()
        if (mp4Bytes.isEmpty()) return null
        val durationMs = snapshot.durationMs.coerceAtLeast(framePacer.frameIntervalNanos / VideoFramePacer.NANOS_PER_MILLI)
        val presentationTimestampUs = snapshot.videoSamples.last().presentationTimeUs
        ReplayMicroVideoClip(
            mp4Bytes = mp4Bytes,
            durationMs = durationMs,
            presentationTimestampUs = presentationTimestampUs,
            width = displayWidth,
            height = displayHeight,
        )
    } catch (_: Exception) {
        null
    } finally {
        if (muxer != null) {
            if (localMuxerStarted) {
                val _ = runCatching { muxer.stop() }
            }
            val _ = runCatching { muxer.release() }
        }
        tempFile?.let { file ->
            ViewportVideoRecorder.unregisterActiveTempFile(file)
            val _ = runCatching { file.delete() }
        }
    }
}

internal fun ViewportVideoRecorder.flushReplaySnapshotOnWorker(
    snapshot: ReplayBufferSnapshot,
    videoFormat: MediaFormat,
    audioFormat: MediaFormat?,
    metadata: SnapshotMetadata?,
    resolution: VideoResolution,
    orientationHintDegrees: Int,
    displayWidth: Int,
    displayHeight: Int,
) {
    var tempFile: File? = null
    var muxer: VideoMuxerHandle? = null
    var localMuxerStarted = false
    var savedClip: SavedVideoClip? = null
    var errorMessage: String? = null
    try {
        tempFile = File.createTempFile(ViewportVideoRecorder.TEMP_CLIP_PREFIX, ViewportVideoRecorder.TEMP_CLIP_SUFFIX, appContext.cacheDir)
        ViewportVideoRecorder.registerActiveTempFile(tempFile)
        muxer = backend.createMuxerForFile(tempFile)
        muxer.setOrientationHint(orientationHintDegrees)
        val vTrack = muxer.addTrack(videoFormat)
        val aTrack = if (audioFormat != null && snapshot.audioSamples.isNotEmpty()) {
            muxer.addTrack(audioFormat)
        } else {
            -1
        }
        muxer.start()
        localMuxerStarted = true

        val bufferInfo = MediaCodec.BufferInfo()
        for (sample in snapshot.videoSamples) {
            bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
            muxer.writeSampleData(vTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
        }
        if (aTrack >= 0) {
            for (sample in snapshot.audioSamples) {
                bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                muxer.writeSampleData(aTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
            }
        }
        muxer.stop()
        localMuxerStarted = false
        muxer.release()
        muxer = null

        val durationMs = snapshot.durationMs.coerceAtLeast(framePacer.frameIntervalNanos / VideoFramePacer.NANOS_PER_MILLI)
        val displayName = ViewportVideoMediaStore.formatClipDisplayName(metadata)
        val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
            context = appContext,
            sourceFile = tempFile,
            displayName = displayName,
            metadata = metadata,
            durationMs = durationMs,
            resolution = resolution,
            orientationHintDegrees = orientationHintDegrees,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
        )
        if (savedUri != null) {
            savedClip = SavedVideoClip(
                uri = savedUri,
                displayName = displayName,
                durationMs = durationMs,
                resolution = resolution,
                shareCaption = SnapshotCapture.buildShareCaption(metadata),
                orientationHintDegrees = orientationHintDegrees,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
            )
        } else {
            errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED_MOVIES)
        }
    } catch (e: Exception) {
        errorMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED)
    } finally {
        if (muxer != null) {
            if (localMuxerStarted) {
                val _ = runCatching { muxer.stop() }
            }
            val _ = runCatching { muxer.release() }
        }
        tempFile?.let { file ->
            ViewportVideoRecorder.unregisterActiveTempFile(file)
            val _ = runCatching { file.delete() }
        }
        savingReplay.set(false)
        _state.update { cur ->
            cur.copy(
                isSavingReplay = false,
                lastSavedClip = savedClip ?: cur.lastSavedClip,
                errorMessage = errorMessage,
            )
        }
    }
}

internal fun ViewportVideoRecorder.resetMuxerTrackState() {
    muxerStarted = false
    videoTrackIndex = -1
    audioTrackIndex = -1
}

internal fun ViewportVideoRecorder.tryStartMuxerIfReady(
    resources: RecordingResources,
    sizeCapCheck: () -> Boolean,
): Boolean {
    val muxer = resources.muxer ?: return false
    if (muxerStarted) return true
    val videoReady = videoTrackIndex >= 0
    val audioReady = !resources.hasAudio || audioTrackIndex >= 0
    if (!videoReady || !audioReady) return false

    muxer.setOrientationHint(resources.orientationHintDegrees)
    muxer.start()
    muxerStarted = true

    if (resources.pendingSamples.isNotEmpty()) {
        val flushInfo = MediaCodec.BufferInfo()
        for (sample in resources.pendingSamples) {
            val trackIndex = if (sample.isAudio) audioTrackIndex else videoTrackIndex
            if (trackIndex < 0) continue
            flushInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
            val buf = ByteBuffer.wrap(sample.bytes)
            muxer.writeSampleData(trackIndex, buf, flushInfo)
            resources.writtenBytes += sample.bytes.size.toLong()
        }
        resources.pendingSamples.clear()
        if (sizeCapCheck()) {
            return true
        }
    }
    return true
}

internal fun ViewportVideoRecorder.writeOrQueueSample(
    resources: RecordingResources,
    isAudio: Boolean,
    encodedData: ByteBuffer,
    bufferInfo: MediaCodec.BufferInfo,
    presentationTimeUs: Long,
    sizeCapTriggered: Boolean,
    onBytesWritten: () -> Boolean,
): Boolean {
    if (sizeCapTriggered || bufferInfo.size <= 0 || (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
        return false
    }
    encodedData.position(bufferInfo.offset)
    encodedData.limit(bufferInfo.offset + bufferInfo.size)
    val ringBuffer = resources.replayBuffer
    if (ringBuffer != null) {
        val copy = ByteArray(bufferInfo.size)
        encodedData.get(copy)
        if (isAudio) {
            val _ = ringBuffer.appendAudio(
                bytes = copy,
                presentationTimeUs = presentationTimeUs,
                flags = bufferInfo.flags,
            )
        } else {
            val isKeyFrame = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            val _ = ringBuffer.appendVideo(
                bytes = copy,
                presentationTimeUs = presentationTimeUs,
                flags = bufferInfo.flags,
                isKeyFrame = isKeyFrame,
            )
        }
        val bufferedMs = ringBuffer.bufferedDurationMs
        val bufferedBytes = ringBuffer.totalBytes
        _state.update { cur ->
            if (cur.state == VideoRecordingState.ARMED_REPLAY &&
                (cur.replayBufferedMs != bufferedMs || cur.replayBufferedBytes != bufferedBytes)
            ) {
                cur.copy(
                    replayBufferedMs = bufferedMs,
                    replayBufferedBytes = bufferedBytes,
                )
            } else {
                cur
            }
        }
        return false
    }
    val muxer = resources.muxer ?: return false
    val trackIndex = if (isAudio) audioTrackIndex else videoTrackIndex
    if (muxerStarted && trackIndex >= 0) {
        val writeInfo = MediaCodec.BufferInfo().apply {
            set(bufferInfo.offset, bufferInfo.size, presentationTimeUs, bufferInfo.flags)
        }
        muxer.writeSampleData(trackIndex, encodedData, writeInfo)
        resources.writtenBytes += bufferInfo.size.toLong()
        return onBytesWritten()
    } else if (resources.hasAudio && resources.pendingSamples.size < ViewportVideoRecorder.MAX_PENDING_MUXER_SAMPLES) {
        val copy = ByteArray(bufferInfo.size)
        encodedData.get(copy)
        resources.pendingSamples.add(
            PendingMuxerSample(
                isAudio = isAudio,
                bytes = copy,
                presentationTimeUs = presentationTimeUs,
                flags = bufferInfo.flags,
            ),
        )
    }
    return false
}

internal fun ViewportVideoRecorder.feedAudioInput(
    resources: RecordingResources,
    queueEosWhenDrained: Boolean,
) {
    val audioCodec = resources.audioCodec ?: return
    if (resources.audioInputEosQueued.get()) return
    val pacer = resources.audioFramePacer ?: return
    val scratch = resources.audioScratch ?: return
    val channelCount = pacer.channelCount
    val nowNanos = clockNanos()

    var iterations = 0
    while (iterations < ViewportVideoRecorder.MAX_AUDIO_FEED_PER_ITERATION) {
        iterations++
        if (resources.pendingAudioFrames == 0) {
            val ptsUs = pacer.nextPresentationTimeUs()
            val frames = pacer.nextBlock(
                tap = resources.audioTap,
                nowNanos = nowNanos,
                dest = scratch,
                maxFrames = scratch.size / channelCount,
                flushToNow = queueEosWhenDrained,
            )
            if (frames > 0) {
                resources.pendingAudioFrames = frames
                resources.pendingAudioPtsUs = ptsUs
            } else if (!queueEosWhenDrained) {
                return
            }
        }

        val inputIndex = audioCodec.dequeueInputBuffer(0L)
        if (inputIndex < 0) return
        val inputBuffer = audioCodec.getInputBuffer(inputIndex)
        if (inputBuffer == null) {
            audioCodec.queueInputBuffer(inputIndex, 0, 0, pacer.nextPresentationTimeUs(), 0)
            return
        }

        val framesToWrite = resources.pendingAudioFrames
        if (framesToWrite > 0) {
            val maxFramesForBuffer = inputBuffer.capacity() / (channelCount * ViewportVideoRecorder.BYTES_PER_SHORT)
            val countFrames = minOf(framesToWrite, maxFramesForBuffer)
            val sampleCount = countFrames * channelCount
            inputBuffer.clear()
            val _ = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until sampleCount) {
                val _ = inputBuffer.putShort(scratch[i])
            }
            audioCodec.queueInputBuffer(
                index = inputIndex,
                offset = 0,
                size = sampleCount * ViewportVideoRecorder.BYTES_PER_SHORT,
                presentationTimeUs = resources.pendingAudioPtsUs,
                flags = 0,
            )
            val leftoverFrames = framesToWrite - countFrames
            if (leftoverFrames > 0) {
                scratch.copyInto(
                    scratch,
                    destinationOffset = 0,
                    startIndex = sampleCount,
                    endIndex = sampleCount + leftoverFrames * channelCount,
                )
                resources.pendingAudioFrames = leftoverFrames
                resources.pendingAudioPtsUs += (countFrames.toLong() * 1_000_000L) / pacer.sampleRateHz.toLong()
            } else {
                resources.pendingAudioFrames = 0
            }
        } else if (queueEosWhenDrained) {
            audioCodec.queueInputBuffer(
                index = inputIndex,
                offset = 0,
                size = 0,
                presentationTimeUs = pacer.nextPresentationTimeUs(),
                flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            resources.audioInputEosQueued.set(true)
            return
        }
    }
}

internal fun ViewportVideoRecorder.drainAudioOutputs(
    resources: RecordingResources,
    audioBufferInfo: MediaCodec.BufferInfo,
    sizeCapTriggered: Boolean,
    onBytesWritten: () -> Boolean,
): Boolean {
    val audioCodec = resources.audioCodec ?: return false
    var hitSizeCap = sizeCapTriggered
    while (!resources.audioEosSeen.get()) {
        val status = audioCodec.dequeueOutputBuffer(audioBufferInfo, 0L)
        when {
            status == MediaCodec.INFO_TRY_AGAIN_LATER -> break

            status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                resources.audioOutputFormat = audioCodec.outputFormat
                val muxer = resources.muxer
                if (muxer != null && audioTrackIndex < 0) {
                    audioTrackIndex = muxer.addTrack(audioCodec.outputFormat)
                    val _ = tryStartMuxerIfReady(resources) {
                        if (!hitSizeCap && onBytesWritten()) {
                            hitSizeCap = true
                        }
                        hitSizeCap
                    }
                }
            }

            status >= 0 -> {
                val encodedData = audioCodec.getOutputBuffer(status)
                if (encodedData != null && audioBufferInfo.size > 0 &&
                    (audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    var audioPtsUs = audioBufferInfo.presentationTimeUs.coerceAtLeast(0L)
                    if (resources.lastAudioPtsUs != Long.MIN_VALUE && audioPtsUs <= resources.lastAudioPtsUs) {
                        audioPtsUs = resources.lastAudioPtsUs + 1L
                    }
                    resources.lastAudioPtsUs = audioPtsUs
                    if (writeOrQueueSample(
                            resources = resources,
                            isAudio = true,
                            encodedData = encodedData,
                            bufferInfo = audioBufferInfo,
                            presentationTimeUs = audioPtsUs,
                            sizeCapTriggered = hitSizeCap,
                            onBytesWritten = onBytesWritten,
                        )
                    ) {
                        hitSizeCap = true
                    }
                }
                audioCodec.releaseOutputBuffer(status, false)
                if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    resources.audioEosSeen.set(true)
                    if (resources.videoEosSeen.get()) {
                        eosSeen.set(true)
                        resources.sessionEosSeen.set(true)
                    }
                }
            }
        }
    }
    return hitSizeCap
}

internal fun ViewportVideoRecorder.checkSizeCap(
    resources: RecordingResources,
    alreadyTriggered: Boolean,
): Boolean {
    if (resources.isReplayMode) return false
    val effectiveCapBytes = resources.maxTempFileBytesOverride ?: maxTempFileBytes
    if (alreadyTriggered || effectiveCapBytes <= 0L) return alreadyTriggered
    val fileLen = resources.tempFile?.length() ?: 0L
    if (resources.writtenBytes >= effectiveCapBytes || fileLen >= effectiveCapBytes) {
        requestAutoStopFromWorker(VideoStopReason.MAX_FILE_SIZE_REACHED)
        return true
    }
    return false
}

internal fun ViewportVideoRecorder.drainEncoderLoop(resources: RecordingResources) {
    val videoBufferInfo = MediaCodec.BufferInfo()
    val audioBufferInfo = MediaCodec.BufferInfo()
    var sizeCapTriggered = false
    val videoDequeueTimeoutUs = if (resources.hasAudio) ViewportVideoRecorder.AUDIO_LOOP_DEQUEUE_TIMEOUT_US else ViewportVideoRecorder.DEQUEUE_TIMEOUT_US
    try {
        while (!eosSeen.get()) {
            if (resources.hasAudio) {
                val stoppingAudio = drainShouldStop.get() || sizeCapTriggered
                feedAudioInput(resources, queueEosWhenDrained = stoppingAudio)
                sizeCapTriggered = drainAudioOutputs(
                    resources = resources,
                    audioBufferInfo = audioBufferInfo,
                    sizeCapTriggered = sizeCapTriggered,
                    onBytesWritten = { checkSizeCap(resources, sizeCapTriggered) },
                )
            }

            if (resources.videoEosSeen.get()) {
                if (resources.audioEosSeen.get()) {
                    eosSeen.set(true)
                    resources.sessionEosSeen.set(true)
                    break
                }
                if (drainShouldStop.get() || sizeCapTriggered) {
                    break
                }
                val _ = runCatching { Thread.sleep(1L) }
                continue
            }

            val status = resources.codec.dequeueOutputBuffer(videoBufferInfo, videoDequeueTimeoutUs)
            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (drainShouldStop.get() || sizeCapTriggered) {
                        // Continue draining briefly until EOS arrives after signalEndOfInputStream().
                        break
                    }
                }

                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    resources.videoOutputFormat = resources.codec.outputFormat
                    val muxer = resources.muxer
                    if (muxer != null && videoTrackIndex < 0) {
                        videoTrackIndex = muxer.addTrack(resources.codec.outputFormat)
                        val _ = tryStartMuxerIfReady(resources) {
                            sizeCapTriggered = checkSizeCap(resources, sizeCapTriggered)
                            sizeCapTriggered
                        }
                    }
                }

                status >= 0 -> {
                    val encodedData = resources.codec.getOutputBuffer(status)
                    if (encodedData != null && videoBufferInfo.size > 0 &&
                        (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    ) {
                        val normalizedPtsUs = when {
                            resources.syntheticPtsRetimer != null -> resources.syntheticPtsRetimer.nextPtsUs()

                            resources.hasAudio || resources.isReplayMode -> {
                                resources.videoTimestampNormalizer.normalize(
                                    rawPtsUs = videoBufferInfo.presentationTimeUs,
                                    nowNanos = clockNanos(),
                                )
                            }

                            else -> videoBufferInfo.presentationTimeUs
                        }
                        if (writeOrQueueSample(
                                resources = resources,
                                isAudio = false,
                                encodedData = encodedData,
                                bufferInfo = videoBufferInfo,
                                presentationTimeUs = normalizedPtsUs,
                                sizeCapTriggered = sizeCapTriggered,
                                onBytesWritten = { checkSizeCap(resources, sizeCapTriggered) },
                            )
                        ) {
                            sizeCapTriggered = true
                        }
                    }
                    resources.codec.releaseOutputBuffer(status, false)
                    if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        resources.videoEosSeen.set(true)
                        if (resources.audioEosSeen.get()) {
                            eosSeen.set(true)
                            resources.sessionEosSeen.set(true)
                        }
                    }
                }
            }
        }
    } catch (e: Exception) {
        handleWorkerFault(resources, e)
    }
}

internal fun ViewportVideoRecorder.drainRemainingUntilEos(resources: RecordingResources) {
    val videoBufferInfo = MediaCodec.BufferInfo()
    val audioBufferInfo = MediaCodec.BufferInfo()
    val deadlineNs = System.nanoTime() + ViewportVideoRecorder.EOS_DRAIN_TIMEOUT_NANOS
    val videoDequeueTimeoutUs = if (resources.hasAudio) ViewportVideoRecorder.AUDIO_LOOP_DEQUEUE_TIMEOUT_US else ViewportVideoRecorder.DEQUEUE_TIMEOUT_US
    try {
        while (!eosSeen.get() && System.nanoTime() < deadlineNs) {
            if (resources.hasAudio) {
                feedAudioInput(resources, queueEosWhenDrained = true)
                val _ = drainAudioOutputs(
                    resources = resources,
                    audioBufferInfo = audioBufferInfo,
                    sizeCapTriggered = false,
                    onBytesWritten = { false },
                )
            }

            if (resources.videoEosSeen.get()) {
                if (resources.audioEosSeen.get()) {
                    eosSeen.set(true)
                    resources.sessionEosSeen.set(true)
                    break
                }
                val _ = runCatching { Thread.sleep(1L) }
                continue
            }

            val status = resources.codec.dequeueOutputBuffer(videoBufferInfo, videoDequeueTimeoutUs)
            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> continue

                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    resources.videoOutputFormat = resources.codec.outputFormat
                    val muxer = resources.muxer
                    if (muxer != null && videoTrackIndex < 0) {
                        videoTrackIndex = muxer.addTrack(resources.codec.outputFormat)
                        val _ = tryStartMuxerIfReady(resources) { false }
                    }
                }

                status >= 0 -> {
                    val encodedData = resources.codec.getOutputBuffer(status)
                    if (encodedData != null && videoBufferInfo.size > 0 &&
                        (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    ) {
                        val normalizedPtsUs = when {
                            resources.syntheticPtsRetimer != null -> resources.syntheticPtsRetimer.nextPtsUs()

                            resources.hasAudio || resources.isReplayMode -> {
                                resources.videoTimestampNormalizer.normalize(
                                    rawPtsUs = videoBufferInfo.presentationTimeUs,
                                    nowNanos = clockNanos(),
                                )
                            }

                            else -> videoBufferInfo.presentationTimeUs
                        }
                        val _ = writeOrQueueSample(
                            resources = resources,
                            isAudio = false,
                            encodedData = encodedData,
                            bufferInfo = videoBufferInfo,
                            presentationTimeUs = normalizedPtsUs,
                            sizeCapTriggered = false,
                            onBytesWritten = { false },
                        )
                    }
                    resources.codec.releaseOutputBuffer(status, false)
                    if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        resources.videoEosSeen.set(true)
                        if (resources.audioEosSeen.get()) {
                            eosSeen.set(true)
                            resources.sessionEosSeen.set(true)
                            break
                        }
                    }
                }
            }
        }
    } catch (e: Exception) {
        workerFaulted.set(true)
        resources.sessionFaulted.set(true)
        resources.faultMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_DRAIN_FAILED)
    }
}

internal fun ViewportVideoRecorder.handleWorkerFault(
    resources: RecordingResources,
    error: Exception,
) {
    val message = error.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED)
    workerFaulted.set(true)
    resources.sessionFaulted.set(true)
    resources.faultMessage = message

    stateMachine.markFailed(message, VideoStopReason.ENCODER_ERROR)
    _state.update { cur ->
        cur.copy(
            state = VideoRecordingState.ERROR,
            elapsedMs = 0L,
            encodedFrames = 0,
            lastStopReason = VideoStopReason.ENCODER_ERROR,
            errorMessage = message,
        )
    }

    val faultedMuxerStarted = muxerStarted
    resetMuxerTrackState()

    val shouldDeferRelease = synchronized(resourceLock) {
        if (activeResources === resources) {
            activeResources = null
            activeMetadata = null
            drainFuture = null
        }
        val swapChainInUse = activeSwapChain != null || swapChainDestroying
        if (swapChainInUse) {
            val _ = pendingFaultCleanups.add(ViewportVideoRecorder.PendingFaultCleanup(resources, faultedMuxerStarted))
            hasPendingFaultCleanup.set(true)
        }
        swapChainInUse
    }

    if (shouldDeferRelease) {
        requestFaultCleanupFromWorker()
    } else {
        resources.releaseMediaOnce(
            isMuxerStarted = { faultedMuxerStarted },
            onMuxerStateReset = {},
        )
        resources.deleteTempFileOnce()
    }
}

internal fun ViewportVideoRecorder.finalizeRecordingOnWorker(
    previousDrain: Future<*>?,
    resources: RecordingResources?,
    metadata: SnapshotMetadata?,
    resolution: VideoResolution,
    durationMs: Long,
    encodedFrames: Int,
    reason: VideoStopReason,
    releaseSurface: Boolean = true,
) {
    try {
        if (previousDrain != null) {
            val _ = runCatching { previousDrain.get(ViewportVideoRecorder.EOS_DRAIN_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
        if (resources != null &&
            !eosSeen.get() &&
            !resources.sessionEosSeen.get() &&
            !workerFaulted.get() &&
            !resources.sessionFaulted.get()
        ) {
            drainRemainingUntilEos(resources)
        }
    } finally {
        resources?.releaseMediaOnce(
            isMuxerStarted = { muxerStarted },
            onMuxerStateReset = ::resetMuxerTrackState,
            releaseSurface = releaseSurface,
        )
    }

    if (workerFaulted.get() || resources?.sessionFaulted?.get() == true) {
        resources?.deleteTempFileOnce()
        val faultMessage = resources?.faultMessage ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED)
        if (stateMachine.state != VideoRecordingState.ERROR) {
            stateMachine.markFailed(faultMessage, VideoStopReason.ENCODER_ERROR)
        }
        _state.update { cur ->
            cur.copy(
                state = VideoRecordingState.ERROR,
                elapsedMs = 0L,
                encodedFrames = 0,
                lastStopReason = VideoStopReason.ENCODER_ERROR,
                errorMessage = faultMessage,
            )
        }
        return
    }

    var savedClip: SavedVideoClip? = null
    var errorMessage: String? = null
    val tempFile = resources?.tempFile
    try {
        if (tempFile != null && encodedFrames > 0 && tempFile.isFile && tempFile.length() > 0L) {
            val displayName = ViewportVideoMediaStore.formatClipDisplayName(metadata)
            val orientationHintDegrees = resources.orientationHintDegrees
            val displayWidth = resources.displayWidthFor(resolution)
            val displayHeight = resources.displayHeightFor(resolution)
            val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
                context = appContext,
                sourceFile = tempFile,
                displayName = displayName,
                metadata = metadata,
                durationMs = durationMs,
                resolution = resolution,
                orientationHintDegrees = orientationHintDegrees,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
            )
            if (savedUri != null) {
                savedClip = SavedVideoClip(
                    uri = savedUri,
                    displayName = displayName,
                    durationMs = durationMs,
                    resolution = resolution,
                    shareCaption = SnapshotCapture.buildShareCaption(metadata),
                    orientationHintDegrees = orientationHintDegrees,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                )
            } else {
                errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED_MOVIES)
            }
        }
    } catch (e: Exception) {
        errorMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED)
    } finally {
        resources?.deleteTempFileOnce()
    }

    if (errorMessage != null) {
        stateMachine.markFailed(errorMessage, reason)
        _state.update { cur ->
            cur.copy(
                state = VideoRecordingState.ERROR,
                elapsedMs = 0L,
                encodedFrames = 0,
                lastStopReason = reason,
                errorMessage = errorMessage,
            )
        }
    } else {
        val _ = stateMachine.markStopped()
        _state.update { cur ->
            cur.copy(
                state = VideoRecordingState.IDLE,
                elapsedMs = 0L,
                encodedFrames = 0,
                replayBufferedMs = 0L,
                replayBufferedBytes = 0L,
                lastSavedClip = savedClip ?: cur.lastSavedClip,
                lastStopReason = reason,
                errorMessage = null,
            )
        }
    }
}

internal fun ViewportVideoRecorder.clearActiveWorkerHandles() {
    synchronized(resourceLock) {
        activeResources = null
        activeMetadata = null
        drainFuture = null
    }
}
