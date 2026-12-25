package app.linkpoint.viewer.audio

import kotlin.math.abs
import kotlin.math.roundToInt

/** Source currently driving the unified beat clock. */
enum class BeatClockSource {
    PARCEL_STREAM,
    MANUAL_TAP,
}

/** Confidence state of the live BPM estimate. */
enum class BeatClockConfidence {
    NONE,
    LOW,
    LOCKED,
}

/** Immutable UI/coordinator snapshot of the unified beat clock. */
data class BeatClockSnapshot(
    val bpm: Float = 0f,
    val confidence: BeatClockConfidence = BeatClockConfidence.NONE,
    val source: BeatClockSource = BeatClockSource.PARCEL_STREAM,
    val beatCount: Long = 0L,
    val beatInBar: Int = 0,
    val lastBeatTimestampMs: Long = 0L,
    val lastBeatStrength: Float = 0f,
) {
    val roundedBpm: Int
        get() = if (bpm > 0f) bpm.roundToInt() else 0

    val hasTempo: Boolean
        get() = bpm in BeatClockTracker.MIN_BPM..BeatClockTracker.MAX_BPM
}

/**
 * Pure-JVM, allocation-free BPM and 4/4 bar-phase tracker fed by [BassBeatOnsetDetector] onsets
 * and optional manual tap-tempo taps.
 *
 * All audio-thread state lives in primitive fields and fixed primitive arrays so [onOnset]
 * performs zero heap allocations and zero locks on the Media3 audio rendering thread.
 */
class BeatClockTracker(
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val onsetTimestamps = LongArray(ONSET_HISTORY_SIZE)
    private var onsetWriteIndex: Int = 0
    private var onsetCount: Int = 0

    private val intervalScratch = LongArray(ONSET_HISTORY_SIZE)

    private val tapTimestamps = LongArray(TAP_HISTORY_SIZE)
    private var tapCount: Int = 0

    @Volatile
    var detectedBpm: Float = 0f
        private set

    @Volatile
    var confidence: BeatClockConfidence = BeatClockConfidence.NONE
        private set

    @Volatile
    var source: BeatClockSource = BeatClockSource.PARCEL_STREAM
        private set

    @Volatile
    var beatCount: Long = 0L
        private set

    @Volatile
    var beatInBar: Int = 0
        private set

    @Volatile
    var lastBeatTimestampMs: Long = 0L
        private set

    @Volatile
    var lastBeatStrength: Float = 0f
        private set

    /**
     * Records a bass onset detected on the audio thread.
     *
     * Allocation-free and lock-free. When [source] is [BeatClockSource.MANUAL_TAP], parcel audio
     * onsets still update the background auto-detected history without overriding the manual clock.
     *
     * @return `true` if this onset advanced the active beat clock (i.e. source is [BeatClockSource.PARCEL_STREAM]).
     */
    fun onOnset(strength: Float, timestampMs: Long = clockMs()): Boolean {
        if (onsetCount > 0) {
            val prevIdx = (onsetWriteIndex - 1 + ONSET_HISTORY_SIZE) % ONSET_HISTORY_SIZE
            val prevTs = onsetTimestamps[prevIdx]
            if (timestampMs - prevTs > MAX_ONSET_GAP_MS) {
                onsetCount = 0
                onsetWriteIndex = 0
            }
        }

        onsetTimestamps[onsetWriteIndex] = timestampMs
        onsetWriteIndex = (onsetWriteIndex + 1) % ONSET_HISTORY_SIZE
        if (onsetCount < ONSET_HISTORY_SIZE) {
            onsetCount++
        }

        if (source == BeatClockSource.MANUAL_TAP) {
            return false
        }

        val nextBeat = beatCount + 1L
        beatCount = nextBeat
        beatInBar = ((nextBeat - 1L) % BEATS_PER_BAR.toLong()).toInt()
        lastBeatTimestampMs = timestampMs
        lastBeatStrength = strength

        recomputeAutoBpm()
        return true
    }

    /**
     * Records a user tap for manual Tap Tempo override.
     *
     * After 2 or more taps within [MAX_TAP_GAP_MS], switches [source] to [BeatClockSource.MANUAL_TAP],
     * clamps the estimated BPM into `[60f, 180f]`, marks confidence as [BeatClockConfidence.LOCKED],
     * and aligns the bar downbeat phase.
     */
    fun recordTap(nowMs: Long = clockMs()): BeatClockSnapshot {
        if (tapCount > 0 && nowMs - tapTimestamps[tapCount - 1] > MAX_TAP_GAP_MS) {
            tapCount = 0
        }
        if (tapCount < TAP_HISTORY_SIZE) {
            tapTimestamps[tapCount] = nowMs
            tapCount++
        } else {
            var i = 1
            while (i < TAP_HISTORY_SIZE) {
                tapTimestamps[i - 1] = tapTimestamps[i]
                i++
            }
            tapTimestamps[TAP_HISTORY_SIZE - 1] = nowMs
        }

        source = BeatClockSource.MANUAL_TAP
        val nextBeat = beatCount + 1L
        beatCount = nextBeat
        beatInBar = ((nextBeat - 1L) % BEATS_PER_BAR.toLong()).toInt()
        lastBeatTimestampMs = nowMs
        lastBeatStrength = 1f

        if (tapCount >= 2) {
            var intervalSum = 0L
            var intervalCount = 0
            var i = 1
            while (i < tapCount) {
                val delta = tapTimestamps[i] - tapTimestamps[i - 1]
                if (delta in MIN_TAP_INTERVAL_MS..MAX_TAP_GAP_MS) {
                    intervalSum += delta
                    intervalCount++
                }
                i++
            }
            if (intervalCount > 0) {
                val avgIntervalMs = intervalSum.toFloat() / intervalCount.toFloat()
                val rawBpm = 60_000f / avgIntervalMs
                detectedBpm = foldBpmIntoRange(rawBpm)
                confidence = if (tapCount >= 3) BeatClockConfidence.LOCKED else BeatClockConfidence.LOW
            }
        }
        return snapshot()
    }

    /**
     * Advances the manual beat clock by one beat tick (called by the coroutine ticker when
     * [source] is [BeatClockSource.MANUAL_TAP] and a valid BPM is set).
     */
    fun onManualTick(nowMs: Long = clockMs()): BeatClockSnapshot {
        if (source != BeatClockSource.MANUAL_TAP || detectedBpm < MIN_BPM) {
            return snapshot()
        }
        val nextBeat = beatCount + 1L
        beatCount = nextBeat
        beatInBar = ((nextBeat - 1L) % BEATS_PER_BAR.toLong()).toInt()
        lastBeatTimestampMs = nowMs
        lastBeatStrength = 0.85f
        return snapshot()
    }

    /** Clears manual Tap Tempo override and returns to automatic parcel stream tracking. */
    fun clearManualTempo(): BeatClockSnapshot {
        tapCount = 0
        source = BeatClockSource.PARCEL_STREAM
        if (onsetCount >= 3) {
            recomputeAutoBpm()
        } else {
            detectedBpm = 0f
            confidence = BeatClockConfidence.NONE
        }
        return snapshot()
    }

    /** Resets automatic parcel stream onset history (e.g. when parcel audio stops or changes). */
    fun resetAutoStream(): BeatClockSnapshot {
        onsetCount = 0
        onsetWriteIndex = 0
        if (source == BeatClockSource.PARCEL_STREAM) {
            detectedBpm = 0f
            confidence = BeatClockConfidence.NONE
            beatInBar = 0
            lastBeatStrength = 0f
        }
        return snapshot()
    }

    /** Resets all automatic and manual beat clock state. */
    fun resetAll(): BeatClockSnapshot {
        onsetCount = 0
        onsetWriteIndex = 0
        tapCount = 0
        detectedBpm = 0f
        confidence = BeatClockConfidence.NONE
        source = BeatClockSource.PARCEL_STREAM
        beatCount = 0L
        beatInBar = 0
        lastBeatTimestampMs = 0L
        lastBeatStrength = 0f
        return snapshot()
    }

    fun snapshot(): BeatClockSnapshot = BeatClockSnapshot(
        bpm = detectedBpm,
        confidence = confidence,
        source = source,
        beatCount = beatCount,
        beatInBar = beatInBar,
        lastBeatTimestampMs = lastBeatTimestampMs,
        lastBeatStrength = lastBeatStrength,
    )

    private fun recomputeAutoBpm() {
        val count = onsetCount
        if (count < 3) {
            confidence = BeatClockConfidence.NONE
            return
        }

        // Extract consecutive inter-onset intervals into pre-allocated scratch array.
        val oldestIndex = (onsetWriteIndex - count + ONSET_HISTORY_SIZE) % ONSET_HISTORY_SIZE
        var validIntervals = 0
        var i = 1
        while (i < count) {
            val prevIdx = (oldestIndex + i - 1) % ONSET_HISTORY_SIZE
            val currIdx = (oldestIndex + i) % ONSET_HISTORY_SIZE
            val rawDelta = onsetTimestamps[currIdx] - onsetTimestamps[prevIdx]
            if (rawDelta >= MIN_RAW_INTERVAL_MS && rawDelta <= MAX_RAW_INTERVAL_MS) {
                intervalScratch[validIntervals] = foldIntervalIntoRangeMs(rawDelta)
                validIntervals++
            }
            i++
        }

        if (validIntervals < 2) {
            confidence = BeatClockConfidence.NONE
            return
        }

        // Find the largest consistent cluster within ±8% tolerance without allocating.
        var bestCenter = intervalScratch[0]
        var bestMatches = 0
        var bestSum = 0L
        var a = 0
        while (a < validIntervals) {
            val candidate = intervalScratch[a]
            val tolerance = (candidate * CLUSTER_TOLERANCE_RATIO).toLong().coerceAtLeast(18L)
            var matches = 0
            var sum = 0L
            var b = 0
            while (b < validIntervals) {
                val other = intervalScratch[b]
                if (abs(other - candidate) <= tolerance) {
                    matches++
                    sum += other
                }
                b++
            }
            if (matches > bestMatches) {
                bestMatches = matches
                bestSum = sum
                bestCenter = candidate
            }
            a++
        }

        if (bestMatches <= 0) {
            confidence = BeatClockConfidence.NONE
            return
        }

        val meanIntervalMs = bestSum.toFloat() / bestMatches.toFloat()
        val candidateBpm = foldBpmIntoRange(60_000f / meanIntervalMs)

        // Smooth transitions slightly when already tracking a similar tempo.
        val prevBpm = detectedBpm
        detectedBpm = if (prevBpm in MIN_BPM..MAX_BPM && abs(prevBpm - candidateBpm) <= 12f) {
            prevBpm * 0.65f + candidateBpm * 0.35f
        } else {
            candidateBpm
        }

        val agreementRatio = bestMatches.toFloat() / validIntervals.toFloat()
        confidence = when {
            bestMatches >= 3 && agreementRatio >= 0.6f -> BeatClockConfidence.LOCKED
            bestMatches >= 2 && bestCenter > 0L -> BeatClockConfidence.LOW
            else -> BeatClockConfidence.NONE
        }
    }

    companion object {
        const val MIN_BPM: Float = 60f
        const val MAX_BPM: Float = 180f
        const val BEATS_PER_BAR: Int = 4

        private const val ONSET_HISTORY_SIZE: Int = 16
        private const val TAP_HISTORY_SIZE: Int = 8
        private const val MIN_RAW_INTERVAL_MS: Long = 160L
        private const val MAX_RAW_INTERVAL_MS: Long = 2_400L
        private const val MAX_ONSET_GAP_MS: Long = 3_000L
        private const val MIN_TAP_INTERVAL_MS: Long = 200L
        private const val MAX_TAP_GAP_MS: Long = 2_500L
        private const val MIN_FOLDED_INTERVAL_MS: Long = 333L // 180 BPM
        private const val MAX_FOLDED_INTERVAL_MS: Long = 1_000L // 60 BPM
        private const val CLUSTER_TOLERANCE_RATIO: Float = 0.08f

        internal fun foldIntervalIntoRangeMs(intervalMs: Long): Long {
            var v = intervalMs
            while (v < MIN_FOLDED_INTERVAL_MS && v > 0L) {
                v *= 2L
            }
            while (v > MAX_FOLDED_INTERVAL_MS) {
                v /= 2L
            }
            return v.coerceIn(MIN_FOLDED_INTERVAL_MS, MAX_FOLDED_INTERVAL_MS)
        }

        internal fun foldBpmIntoRange(rawBpm: Float): Float {
            if (!rawBpm.isFinite() || rawBpm <= 0f) return 0f
            var v = rawBpm
            while (v < MIN_BPM) {
                v *= 2f
            }
            while (v > MAX_BPM) {
                v /= 2f
            }
            return v.coerceIn(MIN_BPM, MAX_BPM)
        }
    }
}
