package app.linkpoint.viewer.world

import app.linkpoint.core.audio.BinauralHrtfMixer
import kotlin.math.abs

/**
 * Audio capture mode for Phototools viewport video recording.
 */
enum class VideoAudioMode(val key: String) {
    WORLD_AUDIO("world_audio"),
    MUTE("mute"),
}

/**
 * Factory supplying an optional in-process [VideoAudioPcmTap] for a recording session, keeping
 * [ViewportVideoRecorder] decoupled from audio backend internals.
 */
fun interface VideoAudioPcmTapProvider {
    fun openTap(): VideoAudioPcmTap?
}

/**
 * Pure-JVM audio frame pacer that pulls real tapped 44.1 kHz stereo PCM from [VideoAudioPcmTap]
 * and paces zero-filled silent frames whenever the sound backend is idle/parked so the AAC
 * encoder always receives a continuous stream aligned to [clockOriginNanos].
 */
internal class AudioFramePacer(
    val sampleRateHz: Int = BinauralHrtfMixer.SAMPLE_RATE_HZ,
    val channelCount: Int = StereoPcmRingBuffer.STEREO_CHANNELS,
    val clockOriginNanos: Long,
    private val minSilenceChunkFrames: Int = BinauralHrtfMixer.BLOCK_FRAMES,
    private val silenceGapThresholdFrames: Int = DEFAULT_SILENCE_GAP_THRESHOLD_FRAMES,
) {
    var totalFramesFed: Long = 0L
        private set

    fun nextPresentationTimeUs(): Long = (totalFramesFed * MICROS_PER_SECOND) / sampleRateHz.toLong()

    fun expectedFramesAt(nowNanos: Long): Long {
        val elapsedNanos = (nowNanos - clockOriginNanos).coerceAtLeast(0L)
        return (elapsedNanos * sampleRateHz.toLong()) / NANOS_PER_SECOND
    }

    /**
     * Fills [dest] with the next block of PCM (real tapped audio or paced silence) up to
     * [maxFrames] stereo frames. Returns the number of frames written into [dest], or `0` if
     * no frames are due yet.
     *
     * When [flushToNow] is `true` (stopping), any remaining sub-block silence deficit up to
     * [nowNanos] is emitted so the audio track duration matches the recording elapsed time.
     */
    fun nextBlock(
        tap: VideoAudioPcmTap?,
        nowNanos: Long,
        dest: ShortArray,
        maxFrames: Int = dest.size / channelCount,
        flushToNow: Boolean = false,
    ): Int {
        val frameCap = minOf(maxFrames, dest.size / channelCount)
        if (frameCap <= 0) return 0

        val targetFrames = expectedFramesAt(nowNanos)
        val deficitFrames = targetFrames - totalFramesFed

        // If we fell behind wall-clock time during a quiet gap (e.g., mixer parked then resumed),
        // pad silence before draining newly arrived real audio so it lands at the right timestamp.
        if (deficitFrames > silenceGapThresholdFrames.toLong()) {
            val padFrames = minOf(deficitFrames - silenceGapThresholdFrames.toLong(), frameCap.toLong()).toInt()
            if (padFrames > 0) {
                dest.fill(0, 0, padFrames * channelCount)
                totalFramesFed += padFrames.toLong()
                return padFrames
            }
        }

        if (tap != null) {
            val drainedSamples = tap.drainInterleavedPcm16(dest, 0, frameCap * channelCount)
            val drainedFrames = drainedSamples / channelCount
            if (drainedFrames > 0) {
                totalFramesFed += drainedFrames.toLong()
                return drainedFrames
            }
        }

        val minNeeded = if (flushToNow) 1L else minSilenceChunkFrames.toLong()
        if (deficitFrames >= minNeeded) {
            val silentFrames = minOf(deficitFrames, frameCap.toLong()).toInt()
            if (silentFrames > 0) {
                dest.fill(0, 0, silentFrames * channelCount)
                totalFramesFed += silentFrames.toLong()
                return silentFrames
            }
        }

        return 0
    }

    companion object {
        private const val MICROS_PER_SECOND: Long = 1_000_000L
        private const val NANOS_PER_SECOND: Long = 1_000_000_000L

        /** ~20 ms at 44.1 kHz before inserting catch-up silence ahead of resumed PCM. */
        const val DEFAULT_SILENCE_GAP_THRESHOLD_FRAMES: Int = 882
    }
}

/**
 * Normalizes video encoder presentation timestamps into monotonic 0-based microseconds anchored
 * to the same [clockOriginNanos] used by [AudioFramePacer].
 */
internal class VideoTimestampNormalizer(
    private val clockOriginNanos: Long,
) {
    private var basePtsUs: Long = UNSET
    private var lastNormalizedPtsUs: Long = UNSET

    fun normalize(
        rawPtsUs: Long,
        nowNanos: Long,
    ): Long {
        if (basePtsUs == UNSET) {
            val nowUs = nowNanos / 1_000L
            val originUs = clockOriginNanos / 1_000L
            basePtsUs = if (abs(rawPtsUs - nowUs) < SAME_CLOCK_TOLERANCE_US) {
                originUs
            } else {
                val elapsedUs = ((nowNanos - clockOriginNanos).coerceAtLeast(0L)) / 1_000L
                rawPtsUs - elapsedUs
            }
        }
        var normalized = (rawPtsUs - basePtsUs).coerceAtLeast(0L)
        if (lastNormalizedPtsUs != UNSET && normalized <= lastNormalizedPtsUs) {
            normalized = lastNormalizedPtsUs + 1L
        }
        lastNormalizedPtsUs = normalized
        return normalized
    }

    companion object {
        private const val UNSET: Long = Long.MIN_VALUE
        private const val SAME_CLOCK_TOLERANCE_US: Long = 5_000_000L
    }
}
