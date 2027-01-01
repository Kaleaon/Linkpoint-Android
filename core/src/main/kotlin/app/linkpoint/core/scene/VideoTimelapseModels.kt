package app.linkpoint.core.scene

/**
 * Capture mode selectable within Phototools' Video capture bar.
 */
enum class VideoCaptureMode {
    /** Real-time continuous H.264 MP4 recording at 24–30 fps with optional world audio. */
    VIDEO,

    /** Low-duty-cycle interval-sampled H.264 MP4 time-lapse (muted, synthetic constant-fps PTS). */
    TIMELAPSE,

    /** Automated sun-arc sky hyperlapse stepping sun azimuth & elevation on each captured frame. */
    SKY_HYPERLAPSE,
}

/**
 * Configuration for an interval-sampled time-lapse or sky hyperlapse recording session.
 *
 * Pure-JVM model in `:core` with zero Android framework imports.
 *
 * @property intervalMs Wall-clock interval between captured frames in milliseconds (clamped to
 *   `[VideoRecordingPolicy.MIN_TIMELAPSE_INTERVAL_MS, VideoRecordingPolicy.MAX_TIMELAPSE_INTERVAL_MS]`).
 * @property outputFps Target playback framerate for synthetic PTS retiming (typically 24 or 30 fps).
 * @property targetFrameCount Optional fixed frame count (`> 0` for finite sky hyperlapses;
 *   `0` for open-ended time-lapse capture until manually stopped or policy caps trigger).
 */
data class TimelapseConfig(
    val intervalMs: Long = VideoRecordingPolicy.DEFAULT_TIMELAPSE_INTERVAL_MS,
    val outputFps: Int = VideoRecordingPolicy.DEFAULT_TIMELAPSE_OUTPUT_FPS,
    val targetFrameCount: Int = 0,
) {
    init {
        require(intervalMs in VideoRecordingPolicy.MIN_TIMELAPSE_INTERVAL_MS..VideoRecordingPolicy.MAX_TIMELAPSE_INTERVAL_MS) {
            "intervalMs ($intervalMs) must be in ${VideoRecordingPolicy.MIN_TIMELAPSE_INTERVAL_MS}..${VideoRecordingPolicy.MAX_TIMELAPSE_INTERVAL_MS}"
        }
        require(outputFps in MIN_OUTPUT_FPS..MAX_OUTPUT_FPS) {
            "outputFps ($outputFps) must be in $MIN_OUTPUT_FPS..$MAX_OUTPUT_FPS"
        }
        require(targetFrameCount >= 0) {
            "targetFrameCount ($targetFrameCount) must be non-negative"
        }
    }

    val intervalNanos: Long
        get() = intervalMs * NANOS_PER_MILLI

    /** Estimated output clip duration in milliseconds for [capturedFrames] frames at [outputFps]. */
    fun estimatedOutputDurationMs(capturedFrames: Int): Long {
        if (capturedFrames <= 0) return 0L
        return (capturedFrames.toLong() * 1_000L) / outputFps.toLong()
    }

    companion object {
        const val DEFAULT_INTERVAL_MS: Long = VideoRecordingPolicy.DEFAULT_TIMELAPSE_INTERVAL_MS
        const val DEFAULT_OUTPUT_FPS: Int = VideoRecordingPolicy.DEFAULT_TIMELAPSE_OUTPUT_FPS
        const val MIN_OUTPUT_FPS: Int = 1
        const val MAX_OUTPUT_FPS: Int = 60
        const val OUTPUT_FPS_24: Int = 24
        const val OUTPUT_FPS_30: Int = 30
        private const val NANOS_PER_MILLI: Long = 1_000_000L

        /** Standard selectable capture intervals (ms) exposed in Phototools. */
        val INTERVAL_PRESETS_MS: List<Long> = listOf(500L, 1_000L, 2_000L, 5_000L, 10_000L)

        /** Standard selectable playback framerates exposed in Phototools. */
        val OUTPUT_FPS_PRESETS: List<Int> = listOf(OUTPUT_FPS_24, OUTPUT_FPS_30)

        /** Standard selectable sky hyperlapse output clip durations in seconds. */
        val HYPERLAPSE_DURATION_PRESETS_SECONDS: List<Int> = listOf(5, 10, 15, 30)

        /** Compute total sampled frames for a fixed output clip duration at [outputFps]. */
        fun targetFramesForDuration(
            durationSeconds: Int,
            outputFps: Int,
        ): Int = (durationSeconds.coerceAtLeast(1) * outputFps.coerceIn(MIN_OUTPUT_FPS, MAX_OUTPUT_FPS))
    }
}

/**
 * Pure-JVM synthetic constant-framerate presentation timestamp generator for time-lapse and
 * sky hyperlapse MP4 muxing.
 *
 * Produces strictly monotonic microsecond timestamps `frameIndex * 1_000_000L / outputFps` so
 * frames captured seconds apart play back smoothly at 24 or 30 fps without A/V drift.
 */
class SyntheticPtsRetimer(
    val outputFps: Int,
) {
    init {
        require(outputFps > 0) { "outputFps must be positive ($outputFps)" }
    }

    var frameIndex: Long = 0L
        private set

    /** Return the synthetic presentation timestamp in microseconds for the next encoded frame. */
    fun nextPtsUs(): Long {
        val ptsUs = (frameIndex * MICROS_PER_SECOND) / outputFps.toLong()
        frameIndex++
        return ptsUs
    }

    /** Total encoded output duration in milliseconds across all retimed frames so far. */
    fun encodedDurationMs(): Long {
        if (frameIndex <= 0L) return 0L
        return (frameIndex * 1_000L) / outputFps.toLong()
    }

    fun reset() {
        frameIndex = 0L
    }

    companion object {
        const val MICROS_PER_SECOND: Long = 1_000_000L
    }
}
