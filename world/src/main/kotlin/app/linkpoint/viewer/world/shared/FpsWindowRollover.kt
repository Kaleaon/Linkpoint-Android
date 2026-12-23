package app.linkpoint.viewer.world.shared

import kotlin.math.roundToInt

/**
 * Elapsed-time normalized FPS and average frame time produced when a >1 s render-loop FPS
 * measurement window rolls over.
 */
data class FpsWindowSample(
    val normalizedFps: Int,
    val avgFrameMs: Float,
)

/**
 * Shared pure-Kotlin 1 Hz FPS measurement window rollover helper used by both Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
object FpsWindowRollover {
    const val WINDOW_THRESHOLD_NANOS: Long = 1_000_000_000L
    private const val NANOS_PER_SECOND: Double = 1_000_000_000.0
    private const val NANOS_PER_MS: Double = 1_000_000.0

    /**
     * Evaluates whether the FPS measurement window `[fpsClockNanos, frameTimeNanos]` has exceeded
     * [WINDOW_THRESHOLD_NANOS]. Returns `null` when the window has not yet rolled over; otherwise
     * returns elapsed-time normalized [FpsWindowSample], or zeros on unseeded startup windows
     * where `fpsClockNanos <= 0L` or `frames <= 0`.
     */
    fun evaluate(
        frames: Int,
        fpsClockNanos: Long,
        frameTimeNanos: Long,
    ): FpsWindowSample? {
        val windowNanos = frameTimeNanos - fpsClockNanos
        if (windowNanos <= WINDOW_THRESHOLD_NANOS) {
            return null
        }
        if (fpsClockNanos <= 0L || frames <= 0) {
            return FpsWindowSample(normalizedFps = 0, avgFrameMs = 0f)
        }
        val avgFrameMs = (windowNanos.toDouble() / (frames.toDouble() * NANOS_PER_MS))
            .toFloat()
            .coerceAtLeast(0f)
        val normalizedFps = ((frames.toDouble() * NANOS_PER_SECOND) / windowNanos.toDouble())
            .roundToInt()
            .coerceAtLeast(0)
        return FpsWindowSample(
            normalizedFps = normalizedFps,
            avgFrameMs = avgFrameMs,
        )
    }
}
