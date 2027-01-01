package app.linkpoint.viewer.ui.components

import app.linkpoint.core.model.ConnectionState
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

data class WinampEqTelemetry(
    val active: Boolean,
    val levels: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WinampEqTelemetry) return false
        return active == other.active && levels.contentEquals(other.levels)
    }

    override fun hashCode(): Int = 31 * active.hashCode() + levels.contentHashCode()
}

data class WinampEqVerticalGeometry(
    val segmentHeightPx: Float,
    val gapYPx: Float,
    val peakCapHeightPx: Float,
) {
    fun totalHeightPx(segments: Int = WinampEqMath.SEGMENTS): Float {
        val safeSegments = segments.coerceAtLeast(1)
        return safeSegments * segmentHeightPx + (safeSegments - 1) * gapYPx
    }
}

object WinampEqMath {
    const val MIN_BANDS: Int = 3
    const val MAX_BANDS: Int = 16
    const val SEGMENTS: Int = 6
    const val STATIC_PHASE: Float = 0.5f
    const val PEAK_DECAY_PER_FRAME: Float = 0.018f
    private const val MIN_SEGMENT_HEIGHT_PX: Float = 1.5f
    const val PREPARING_STREAM_GAIN: Float = 0.45f
    const val PLAYING_STREAM_GAIN: Float = 1.0f
    private const val NEUTRAL_FPS_FACTOR: Float = 0.75f
    private const val MIN_FPS_FACTOR: Float = 0.55f
    private const val FPS_REFERENCE: Float = 60f

    private val baseWeights = floatArrayOf(0.85f, 0.95f, 0.72f, 0.90f, 0.68f, 0.82f, 0.58f, 0.76f)

    fun clampBandCount(bars: Int): Int = bars.coerceIn(MIN_BANDS, MAX_BANDS)

    fun resolveVerticalGeometry(
        canvasHeightPx: Float,
        preferredGapYPx: Float,
        segments: Int = SEGMENTS,
        minSegmentHeightPx: Float = MIN_SEGMENT_HEIGHT_PX,
    ): WinampEqVerticalGeometry {
        if (!canvasHeightPx.isFinite() || canvasHeightPx <= 0f) {
            return WinampEqVerticalGeometry(segmentHeightPx = 0f, gapYPx = 0f, peakCapHeightPx = 0f)
        }
        val safeSegments = segments.coerceAtLeast(1)
        val gapCount = safeSegments - 1
        val safePreferredGap = if (preferredGapYPx.isFinite()) preferredGapYPx.coerceAtLeast(0f) else 0f
        val safeMinSeg = if (minSegmentHeightPx.isFinite()) minSegmentHeightPx.coerceAtLeast(0f) else 0f
        val gapY = if (gapCount == 0) {
            0f
        } else {
            val maxGapForMinSeg = ((canvasHeightPx - safeSegments * safeMinSeg) / gapCount).coerceAtLeast(0f)
            minOf(safePreferredGap, maxGapForMinSeg)
        }
        val segH = ((canvasHeightPx - gapCount * gapY) / safeSegments).coerceAtLeast(0f)
        val peakCapH = (segH * 0.55f).coerceAtLeast(minOf(safeMinSeg, segH)).coerceAtMost(canvasHeightPx)
        return WinampEqVerticalGeometry(
            segmentHeightPx = segH,
            gapYPx = gapY,
            peakCapHeightPx = peakCapH,
        )
    }

    fun fromLiveTelemetry(
        musicGain: Float,
        mediaGain: Float,
        connectionState: ConnectionState,
        fps: Int?,
        bars: Int,
    ): WinampEqTelemetry {
        val bandCount = clampBandCount(bars)
        if (connectionState != ConnectionState.CONNECTED) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val clampedMusicGain = if (musicGain.isFinite()) musicGain.coerceIn(0f, 1f) else 0f
        val clampedMediaGain = if (mediaGain.isFinite()) mediaGain.coerceIn(0f, 1f) else 0f
        if (clampedMusicGain <= 0f && clampedMediaGain <= 0f) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val fpsFactor = when {
            fps == null || fps <= 0 -> NEUTRAL_FPS_FACTOR
            else -> MIN_FPS_FACTOR + (1f - MIN_FPS_FACTOR) * (fps.coerceIn(0, FPS_REFERENCE.toInt()) / FPS_REFERENCE)
        }
        val levels = FloatArray(bandCount) { bandIndex ->
            val position = if (bandCount <= 1) 0f else bandIndex.toFloat() / (bandCount - 1).toFloat()
            val weight = baseWeights[bandIndex % baseWeights.size]
            val musicBand = clampedMusicGain * (1f - 0.30f * position)
            val mediaBand = clampedMediaGain * (0.70f + 0.30f * position)
            val combined = maxOf(musicBand, mediaBand) + 0.20f * minOf(musicBand, mediaBand)
            sanitizeLevel(combined * weight * fpsFactor)
        }
        return WinampEqTelemetry(active = true, levels = levels)
    }

    fun harmonicMultiplier(bandIndex: Int): Int = 1 + (bandIndex.coerceAtLeast(0) % 3)

    private fun harmonicWave(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val harmonic = harmonicMultiplier(safeBand)
        val phase = tick.toDouble() * harmonic + safeBand * 0.9
        return abs(sin(phase)).toFloat()
    }

    fun syntheticBandLevel(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val weight = baseWeights[safeBand % baseWeights.size]
        val wave = harmonicWave(safeBand, tick)
        return ((0.22f + wave * 0.78f) * weight).coerceIn(0.16f, 1f)
    }

    fun sanitizeLevel(raw: Float): Float = if (raw.isNaN()) 0f else raw.coerceIn(0f, 1f)

    fun resolveBandLevel(
        bandIndex: Int,
        tick: Float,
        levels: FloatArray?,
        animate: Boolean = false,
    ): Float {
        if (levels == null || levels.isEmpty()) {
            return syntheticBandLevel(bandIndex, tick)
        }
        val baseLevel = if (bandIndex in levels.indices) {
            sanitizeLevel(levels[bandIndex])
        } else {
            0f
        }
        if (!animate || baseLevel <= 0f) {
            return baseLevel
        }
        val wave = harmonicWave(bandIndex, tick)
        return sanitizeLevel(baseLevel * (0.22f + wave * 0.78f))
    }

    fun litSegmentCount(level: Float, segments: Int = SEGMENTS): Int {
        val safeSegments = segments.coerceAtLeast(1)
        return (sanitizeLevel(level) * safeSegments).roundToInt().coerceIn(0, safeSegments)
    }

    fun updatePeakHold(
        peaks: FloatArray,
        bandIndex: Int,
        currentLevel: Float,
        animate: Boolean,
        decayStep: Float = PEAK_DECAY_PER_FRAME,
    ): Float {
        val level = sanitizeLevel(currentLevel)
        if (bandIndex !in peaks.indices) return level
        val nextPeak = if (!animate) {
            level
        } else {
            val previous = sanitizeLevel(peaks[bandIndex])
            if (level >= previous) {
                level
            } else {
                (previous - decayStep.coerceAtLeast(0f)).coerceAtLeast(level)
            }
        }
        peaks[bandIndex] = nextPeak
        return nextPeak
    }
}
