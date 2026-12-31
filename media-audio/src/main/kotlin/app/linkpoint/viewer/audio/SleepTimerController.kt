package app.linkpoint.viewer.audio

import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/** Pure math helpers for the bedtime sleep timer fade-out gain curve and countdown formatting. */
object SleepTimerFadeCurve {
    /**
     * Computes the smooth volume multiplier in `[0f, 1f]` for [remainingMs] against [fadeDurationMs].
     * Returns `1f` outside the fade window, `0f` at or below zero remaining, and a smooth monotonic
     * quadratic taper (`(remaining / fadeDuration)^2`) during the fade window for natural perceptual
     * loudness attenuation.
     */
    fun computeMultiplier(
        remainingMs: Long,
        fadeDurationMs: Long,
    ): Float {
        if (remainingMs <= 0L) return 0f
        if (fadeDurationMs <= 0L || remainingMs >= fadeDurationMs) return 1f
        val linear = (remainingMs.toDouble() / fadeDurationMs.toDouble()).coerceIn(0.0, 1.0)
        return (linear * linear).toFloat().coerceIn(0f, 1f)
    }

    /** Computes fade progress in `[0f, 1f]` (`0f` before fade begins, `1f` when fully faded). */
    fun computeFadeProgress(
        remainingMs: Long,
        fadeDurationMs: Long,
    ): Float {
        if (fadeDurationMs <= 0L) return if (remainingMs <= 0L) 1f else 0f
        if (remainingMs <= 0L) return 1f
        if (remainingMs >= fadeDurationMs) return 0f
        return (1.0 - (remainingMs.toDouble() / fadeDurationMs.toDouble())).toFloat().coerceIn(0f, 1f)
    }

    /** Formats [remainingMs] as `MM:SS` (or `H:MM:SS` when >= 1 hour) using ceiling seconds. */
    fun formatRemaining(
        remainingMs: Long,
        locale: Locale? = null,
    ): String {
        val totalSeconds = if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1_000L
        return if (locale != null) {
            LocaleFormatters.formatMediaDuration(totalSeconds * 1_000L, locale = locale)
        } else {
            LocaleFormatters.formatMediaDuration(totalSeconds * 1_000L)
        }
    }
}

/** Observable bedtime wind-down countdown and fade-out state. */
data class SleepTimerState(
    val isActive: Boolean = false,
    val remainingMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val fadeDurationMs: Long = AudioSettings.DEFAULT_SLEEP_TIMER_FADE_SECONDS * 1_000L,
    val fadeProgress: Float = 0f,
    val volumeMultiplier: Float = 1f,
    val isFading: Boolean = false,
    val postFadeAction: SleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
) {
    /** Ceiling remaining whole seconds for display and notification updates. */
    val remainingSeconds: Long
        get() = if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1_000L

    /** Tabular `MM:SS` or `H:MM:SS` readout of remaining countdown time. */
    val formattedRemaining: String
        get() = SleepTimerFadeCurve.formatRemaining(remainingMs)

    /** Whole minutes until fade-out begins, or `0` if already fading or inactive. */
    val minutesUntilFade: Int
        get() {
            if (!isActive || isFading) return 0
            val untilFadeMs = (remainingMs - fadeDurationMs).coerceAtLeast(0L)
            return ((untilFadeMs + 59_999L) / 60_000L).toInt()
        }
}

/**
 * Coordinates bedtime sleep timer countdowns, smooth fade-out volume scaling, lock-screen `+15m`
 * extension, manual-stop cancellation, and post-fade session action dispatch.
 */
class SleepTimerController(
    private val scope: CoroutineScope,
    private val onExpired: (SleepTimerPostFadeAction) -> Unit = {},
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val normalTickMs: Long = DEFAULT_NORMAL_TICK_MS,
    private val fadeTickMs: Long = DEFAULT_FADE_TICK_MS,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private val _volumeMultiplier = MutableStateFlow(1f)
    val volumeMultiplier: StateFlow<Float> = _volumeMultiplier.asStateFlow()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private var tickerJob: Job? = null
    private var generation: Long = 0L
    private var endTimeMs: Long = 0L
    private var totalDurationMs: Long = 0L
    private var fadeDurationMs: Long = AudioSettings.DEFAULT_SLEEP_TIMER_FADE_SECONDS * 1_000L
    private var postFadeAction: SleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM

    /** Starts or restarts the bedtime sleep timer for [durationMinutes]. */
    fun start(
        durationMinutes: Int,
        fadeSeconds: Int = AudioSettings.DEFAULT_SLEEP_TIMER_FADE_SECONDS,
        postFadeAction: SleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
    ) {
        val clampedMinutes = durationMinutes.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_MINUTES,
            AudioSettings.MAX_SLEEP_TIMER_MINUTES,
        )
        val clampedFadeSeconds = fadeSeconds.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS,
            AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS,
        )
        startDurationMs(
            durationMs = clampedMinutes * 60_000L,
            fadeMs = clampedFadeSeconds * 1_000L,
            postFadeAction = postFadeAction,
        )
    }

    /** Starts or restarts the bedtime sleep timer with explicit millisecond durations. */
    fun startDurationMs(
        durationMs: Long,
        fadeMs: Long,
        postFadeAction: SleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
    ) {
        val safeDurationMs = durationMs.coerceAtLeast(1_000L)
        val safeFadeMs = fadeMs.coerceIn(0L, safeDurationMs)
        val now = clockMs()
        val activeGen: Long
        val nextState: SleepTimerState
        synchronized(lock) {
            tickerJob?.cancel()
            tickerJob = null
            generation += 1L
            activeGen = generation
            endTimeMs = now + safeDurationMs
            totalDurationMs = safeDurationMs
            fadeDurationMs = safeFadeMs
            this.postFadeAction = postFadeAction
            nextState = buildActiveStateLocked(remainingMs = safeDurationMs)
        }
        publishState(nextState)
        val job = scope.launch {
            runTickerLoop(activeGen)
        }
        synchronized(lock) {
            if (generation == activeGen) {
                tickerJob = job
            } else {
                job.cancel()
            }
        }
    }

    /**
     * Extends an active sleep timer by [additionalMinutes] (default 15 minutes) and immediately
     * restores volume if the timer was already fading out. Returns `true` if extended.
     */
    fun extend(additionalMinutes: Int = DEFAULT_EXTEND_MINUTES): Boolean {
        val addMs = additionalMinutes.coerceAtLeast(1) * 60_000L
        val nextState: SleepTimerState
        synchronized(lock) {
            if (!_state.value.isActive) return false
            val now = clockMs()
            val currentRemaining = (endTimeMs - now).coerceAtLeast(0L)
            val updatedRemaining = (currentRemaining + addMs).coerceAtMost(MAX_TOTAL_DURATION_MS)
            endTimeMs = now + updatedRemaining
            totalDurationMs = maxOf(totalDurationMs, updatedRemaining)
            nextState = buildActiveStateLocked(remainingMs = updatedRemaining)
        }
        publishState(nextState)
        return true
    }

    /** Updates the fade-out duration of an active timer without restarting the countdown. */
    fun updateFadeSeconds(fadeSeconds: Int) {
        val clampedFadeMs = fadeSeconds.coerceIn(
            AudioSettings.MIN_SLEEP_TIMER_FADE_SECONDS,
            AudioSettings.MAX_SLEEP_TIMER_FADE_SECONDS,
        ) * 1_000L
        val nextState: SleepTimerState?
        synchronized(lock) {
            if (!_state.value.isActive) {
                fadeDurationMs = clampedFadeMs
                return
            }
            val now = clockMs()
            val remaining = (endTimeMs - now).coerceAtLeast(0L)
            fadeDurationMs = clampedFadeMs.coerceAtMost(totalDurationMs)
            nextState = buildActiveStateLocked(remainingMs = remaining)
        }
        if (nextState != null) {
            publishState(nextState)
        }
    }

    /** Updates the post-fade action of an active timer without restarting the countdown. */
    fun updatePostFadeAction(action: SleepTimerPostFadeAction) {
        val nextState: SleepTimerState?
        synchronized(lock) {
            postFadeAction = action
            if (!_state.value.isActive) return
            val now = clockMs()
            val remaining = (endTimeMs - now).coerceAtLeast(0L)
            nextState = buildActiveStateLocked(remainingMs = remaining)
        }
        if (nextState != null) {
            publishState(nextState)
        }
    }

    /**
     * Cancels any active sleep timer, immediately restores full `volumeMultiplier` (`1f`),
     * and skips the scheduled post-fade action.
     */
    fun cancel() {
        val nextState: SleepTimerState
        synchronized(lock) {
            generation += 1L
            tickerJob?.cancel()
            tickerJob = null
            endTimeMs = 0L
            totalDurationMs = 0L
            nextState = SleepTimerState(
                isActive = false,
                remainingMs = 0L,
                totalDurationMs = 0L,
                fadeDurationMs = fadeDurationMs,
                fadeProgress = 0f,
                volumeMultiplier = 1f,
                isFading = false,
                postFadeAction = postFadeAction,
            )
        }
        publishState(nextState)
    }

    /**
     * Called when the resident manually pauses or stops playback before expiration so the
     * scheduled Away or disconnect action never fires unexpectedly.
     */
    fun onPlaybackManuallyStopped() {
        if (_state.value.isActive) {
            cancel()
        }
    }

    /** Releases active timer coroutines on host teardown. */
    fun release() {
        cancel()
    }

    private suspend fun runTickerLoop(expectedGen: Long) {
        while (true) {
            val stepDelayMs: Long
            var expiredAction: SleepTimerPostFadeAction? = null
            var nextState: SleepTimerState? = null
            synchronized(lock) {
                if (generation != expectedGen) return
                val now = clockMs()
                val remaining = (endTimeMs - now).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    generation += 1L
                    tickerJob = null
                    endTimeMs = 0L
                    totalDurationMs = 0L
                    expiredAction = postFadeAction
                    nextState = SleepTimerState(
                        isActive = false,
                        remainingMs = 0L,
                        totalDurationMs = 0L,
                        fadeDurationMs = fadeDurationMs,
                        fadeProgress = 0f,
                        volumeMultiplier = 1f,
                        isFading = false,
                        postFadeAction = postFadeAction,
                    )
                    stepDelayMs = 0L
                } else {
                    val activeState = buildActiveStateLocked(remainingMs = remaining)
                    nextState = activeState
                    val baseStep = if (activeState.isFading || remaining <= fadeDurationMs + normalTickMs) {
                        fadeTickMs
                    } else {
                        normalTickMs
                    }
                    stepDelayMs = minOf(baseStep.coerceAtLeast(10L), remaining)
                }
            }
            if (expiredAction != null) {
                // Ensure volume reaches 0f before stopping playback, then restore 1f after callback.
                _volumeMultiplier.value = 0f
                try {
                    onExpired(expiredAction)
                } finally {
                    nextState?.let(::publishState)
                }
                return
            }
            nextState?.let(::publishState)
            if (!scope.isActive) return
            delay(stepDelayMs)
        }
    }

    private fun buildActiveStateLocked(remainingMs: Long): SleepTimerState {
        val effectiveFadeMs = fadeDurationMs.coerceAtMost(totalDurationMs)
        val isFading = effectiveFadeMs > 0L && remainingMs <= effectiveFadeMs
        val fadeProgress = SleepTimerFadeCurve.computeFadeProgress(remainingMs, effectiveFadeMs)
        val multiplier = SleepTimerFadeCurve.computeMultiplier(remainingMs, effectiveFadeMs)
        return SleepTimerState(
            isActive = true,
            remainingMs = remainingMs,
            totalDurationMs = totalDurationMs,
            fadeDurationMs = effectiveFadeMs,
            fadeProgress = fadeProgress,
            volumeMultiplier = multiplier,
            isFading = isFading,
            postFadeAction = postFadeAction,
        )
    }

    private fun publishState(next: SleepTimerState) {
        _state.value = next
        _volumeMultiplier.value = next.volumeMultiplier
        _isActive.value = next.isActive
    }

    companion object {
        const val DEFAULT_EXTEND_MINUTES: Int = 15
        const val DEFAULT_NORMAL_TICK_MS: Long = 1_000L
        const val DEFAULT_FADE_TICK_MS: Long = 200L
        const val MAX_TOTAL_DURATION_MS: Long = AudioSettings.MAX_SLEEP_TIMER_MINUTES * 60_000L
    }
}
