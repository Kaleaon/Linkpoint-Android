package app.linkpoint.viewer.audio

import app.linkpoint.viewer.ui.components.UiInteractionSound

/**
 * Pure, JVM-testable rate limiter preventing rapid interaction audio bursts (especially
 * slider scrubs) from clipping or saturating the low-latency playback pool.
 */
class UiInteractionRateLimiter(
    private val sliderMinIntervalMs: Long = DEFAULT_SLIDER_MIN_INTERVAL_MS,
    private val sameCueMinIntervalMs: Long = DEFAULT_SAME_CUE_MIN_INTERVAL_MS,
) {
    private val lastEmitByCue = HashMap<UiInteractionSound, Long>()

    @Synchronized
    fun shouldEmit(sound: UiInteractionSound, nowMs: Long): Boolean {
        val minInterval = when (sound) {
            UiInteractionSound.SLIDER_DETENT -> sliderMinIntervalMs
            UiInteractionSound.LAYOUT_SWITCH -> 0L
            else -> sameCueMinIntervalMs
        }
        val prev = lastEmitByCue[sound]
        if (prev != null && minInterval > 0L && (nowMs - prev) < minInterval) {
            return false
        }
        lastEmitByCue[sound] = nowMs
        return true
    }

    companion object {
        const val DEFAULT_SLIDER_MIN_INTERVAL_MS = 35L
        const val DEFAULT_SAME_CUE_MIN_INTERVAL_MS = 18L
    }
}
