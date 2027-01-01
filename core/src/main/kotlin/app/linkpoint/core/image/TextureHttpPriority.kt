package app.linkpoint.core.image

import java.util.concurrent.atomic.AtomicLong

/**
 * Priority tiers for texture HTTP permit scheduling in [TextureFetcher.httpGate].
 *
 * Ordered from highest urgency ([AVATAR]) to lowest ([PRELOAD]) so natural [Comparable] ordering
 * matches [app.linkpoint.core.net.PriorityConcurrencyGate].
 */
enum class TextureHttpPriority {
    /** Self/nearby avatars, BoM layers, and worn attachments. */
    AVATAR,

    /** Close-camera / full-resolution world surfaces. */
    NEAR_WORLD,

    /** Distant / distance-capped world surfaces. */
    FAR_WORLD,

    /** Predictive outer-frustum preview mip preloads. */
    PRELOAD,
    ;

    val isHighPriority: Boolean
        get() = this == AVATAR
}

internal fun classifyTextureHttpPriority(
    highPriority: Boolean,
    isPreload: Boolean,
    targetMaxDimension: Int,
    effectiveMaxDimension: Int,
): TextureHttpPriority = when {
    highPriority -> TextureHttpPriority.AVATAR
    isPreload -> TextureHttpPriority.PRELOAD
    targetMaxDimension >= effectiveMaxDimension || targetMaxDimension > effectiveMaxDimension / 2 -> TextureHttpPriority.NEAR_WORLD
    else -> TextureHttpPriority.FAR_WORLD
}

/** Per-tier HTTP gate wait statistics for a single [TextureHttpPriority]. */
data class TextureHttpTierWaitTelemetry(
    val count: Long = 0L,
    val totalWaitMs: Float = 0f,
    val avgWaitMs: Float = 0f,
    val maxWaitMs: Float = 0f,
)

/**
 * Immutable telemetry snapshot for progressive Range fetching, partial prefix caching,
 * full-body fallbacks, and per-tier HTTP wait times.
 */
data class TextureRangeTelemetry(
    val rangeRequests: Long = 0L,
    val partialCacheHits: Long = 0L,
    val continuationFetches: Long = 0L,
    val fullBodyFallbacks: Long = 0L,
    val avatarWait: TextureHttpTierWaitTelemetry = TextureHttpTierWaitTelemetry(),
    val nearWorldWait: TextureHttpTierWaitTelemetry = TextureHttpTierWaitTelemetry(),
    val farWorldWait: TextureHttpTierWaitTelemetry = TextureHttpTierWaitTelemetry(),
    val preloadWait: TextureHttpTierWaitTelemetry = TextureHttpTierWaitTelemetry(),
) {
    fun waitFor(priority: TextureHttpPriority): TextureHttpTierWaitTelemetry = when (priority) {
        TextureHttpPriority.AVATAR -> avatarWait
        TextureHttpPriority.NEAR_WORLD -> nearWorldWait
        TextureHttpPriority.FAR_WORLD -> farWorldWait
        TextureHttpPriority.PRELOAD -> preloadWait
    }
}

/** Zero-allocation primitive atomic counters for progressive Range fetching and per-tier HTTP waits. */
internal class TextureRangeTelemetryCounters {
    private val rangeRequests = AtomicLong(0L)
    private val partialCacheHits = AtomicLong(0L)
    private val continuationFetches = AtomicLong(0L)
    private val fullBodyFallbacks = AtomicLong(0L)

    private val waitCounts = Array(TextureHttpPriority.entries.size) { AtomicLong(0L) }
    private val waitTotalMicros = Array(TextureHttpPriority.entries.size) { AtomicLong(0L) }
    private val waitMaxMicros = Array(TextureHttpPriority.entries.size) { AtomicLong(0L) }

    fun recordRangeRequest() {
        val _ = rangeRequests.incrementAndGet()
    }

    fun recordPartialCacheHit() {
        val _ = partialCacheHits.incrementAndGet()
    }

    fun recordContinuationFetch() {
        val _ = continuationFetches.incrementAndGet()
    }

    fun recordFullBodyFallback() {
        val _ = fullBodyFallbacks.incrementAndGet()
    }

    fun recordTierWaitNanos(priority: TextureHttpPriority, waitNanos: Long) {
        val idx = priority.ordinal
        val micros = waitNanos.coerceAtLeast(0L) / 1_000L
        val _ = waitCounts[idx].incrementAndGet()
        val _ = waitTotalMicros[idx].addAndGet(micros)
        val maxCounter = waitMaxMicros[idx]
        var prev = maxCounter.get()
        while (micros > prev && !maxCounter.compareAndSet(prev, micros)) {
            prev = maxCounter.get()
        }
    }

    fun snapshot(): TextureRangeTelemetry = TextureRangeTelemetry(
        rangeRequests = rangeRequests.get(),
        partialCacheHits = partialCacheHits.get(),
        continuationFetches = continuationFetches.get(),
        fullBodyFallbacks = fullBodyFallbacks.get(),
        avatarWait = tierSnapshot(TextureHttpPriority.AVATAR),
        nearWorldWait = tierSnapshot(TextureHttpPriority.NEAR_WORLD),
        farWorldWait = tierSnapshot(TextureHttpPriority.FAR_WORLD),
        preloadWait = tierSnapshot(TextureHttpPriority.PRELOAD),
    )

    fun reset() {
        rangeRequests.set(0L)
        partialCacheHits.set(0L)
        continuationFetches.set(0L)
        fullBodyFallbacks.set(0L)
        for (i in waitCounts.indices) {
            waitCounts[i].set(0L)
            waitTotalMicros[i].set(0L)
            waitMaxMicros[i].set(0L)
        }
    }

    private fun tierSnapshot(priority: TextureHttpPriority): TextureHttpTierWaitTelemetry {
        val idx = priority.ordinal
        val count = waitCounts[idx].get()
        val totalUs = waitTotalMicros[idx].get()
        val maxUs = waitMaxMicros[idx].get()
        val totalMs = totalUs.toFloat() / 1_000f
        val avgMs = if (count > 0L) (totalUs.toDouble() / count.toDouble() / 1_000.0).toFloat() else 0f
        val maxMs = maxUs.toFloat() / 1_000f
        return TextureHttpTierWaitTelemetry(
            count = count,
            totalWaitMs = totalMs,
            avgWaitMs = avgMs,
            maxWaitMs = maxMs,
        )
    }
}
