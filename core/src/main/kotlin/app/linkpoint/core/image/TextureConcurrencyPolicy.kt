package app.linkpoint.core.image

/**
 * Per-gate HTTP and JPEG 2000 decode concurrency ceilings for [TextureFetcher].
 */
data class TextureConcurrencyLimits(
    val maxConcurrent: Int,
    val maxAvatarConcurrent: Int,
    val maxPreloadConcurrent: Int,
    val maxHttpConcurrent: Int,
    val maxPreloadDecodeConcurrent: Int = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
) {
    /** Returns a copy with every gate limit clamped to at least `1`. */
    fun normalized(): TextureConcurrencyLimits = TextureConcurrencyLimits(
        maxConcurrent = maxConcurrent.coerceAtLeast(1),
        maxAvatarConcurrent = maxAvatarConcurrent.coerceAtLeast(1),
        maxPreloadConcurrent = maxPreloadConcurrent.coerceAtLeast(1),
        maxHttpConcurrent = maxHttpConcurrent.coerceAtLeast(1),
        maxPreloadDecodeConcurrent = maxPreloadDecodeConcurrent.coerceAtLeast(1),
    )

    companion object {
        /** Builds baseline concurrency limits from a [TextureMemoryTier]. */
        fun fromTier(tier: TextureMemoryTier): TextureConcurrencyLimits = TextureConcurrencyLimits(
            maxConcurrent = tier.maxConcurrent,
            maxAvatarConcurrent = tier.maxAvatarConcurrent,
            maxPreloadConcurrent = tier.maxPreloadConcurrent,
            maxHttpConcurrent = tier.maxHttpConcurrent,
            maxPreloadDecodeConcurrent = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
        ).normalized()
    }
}

/**
 * Pure, JVM-testable concurrency composition helper for [TextureFetcher].
 *
 * Composes three independent ceiling sources — baseline [TextureMemoryTier], thermal / Battery Saver
 * pressure, and Cellular Data Saver preset — by taking the per-gate minimum across all active
 * sources so clearing one constraint never raises concurrency above another active constraint.
 */
object TextureConcurrencyPolicy {
    fun compose(
        baseline: TextureConcurrencyLimits,
        thermalCeiling: TextureConcurrencyLimits? = null,
        dataSaverCeiling: TextureConcurrencyLimits? = null,
    ): TextureConcurrencyLimits {
        val base = baseline.normalized()
        var world = base.maxConcurrent
        var avatar = base.maxAvatarConcurrent
        var preloadHttp = base.maxPreloadConcurrent
        var http = base.maxHttpConcurrent
        var preloadDecode = base.maxPreloadDecodeConcurrent

        thermalCeiling?.normalized()?.let { cap ->
            world = minOf(world, cap.maxConcurrent)
            avatar = minOf(avatar, cap.maxAvatarConcurrent)
            preloadHttp = minOf(preloadHttp, cap.maxPreloadConcurrent)
            http = minOf(http, cap.maxHttpConcurrent)
            preloadDecode = minOf(preloadDecode, cap.maxPreloadDecodeConcurrent)
        }

        dataSaverCeiling?.normalized()?.let { cap ->
            world = minOf(world, cap.maxConcurrent)
            avatar = minOf(avatar, cap.maxAvatarConcurrent)
            preloadHttp = minOf(preloadHttp, cap.maxPreloadConcurrent)
            http = minOf(http, cap.maxHttpConcurrent)
            preloadDecode = minOf(preloadDecode, cap.maxPreloadDecodeConcurrent)
        }

        return TextureConcurrencyLimits(
            maxConcurrent = world,
            maxAvatarConcurrent = avatar,
            maxPreloadConcurrent = preloadHttp,
            maxHttpConcurrent = http,
            maxPreloadDecodeConcurrent = preloadDecode,
        )
    }
}
