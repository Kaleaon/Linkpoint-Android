package app.linkpoint.core.image

/**
 * Update baseline texture HTTP and J2K decode concurrency ceilings safely across threads without
 * altering [TextureFetcher.maxDimension], response-size caps, or evicting cached textures.
 *
 * Effective gate limits are recomposed with any active thermal / Battery Saver or Cellular Data
 * Saver ceilings via [TextureConcurrencyPolicy.compose].
 */
fun TextureFetcher.updateDecodeConcurrency(
    maxConcurrent: Int,
    maxAvatarConcurrent: Int = maxConcurrent,
    maxPreloadConcurrent: Int = 1,
    maxHttpConcurrent: Int = maxConcurrent + maxPreloadConcurrent,
    maxPreloadDecodeConcurrent: Int = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
) {
    val clampedWorld = maxConcurrent.coerceAtLeast(1)
    val clampedAvatar = maxAvatarConcurrent.coerceAtLeast(1)
    val clampedPreload = maxPreloadConcurrent.coerceAtLeast(1)
    val clampedPreloadDecode = maxPreloadDecodeConcurrent.coerceAtLeast(1)
    val nextHttpLimit = computeHttpConcurrencyLimit(
        maxConcurrent = clampedWorld,
        maxPreloadConcurrent = clampedPreload,
        maxAvatarConcurrent = clampedAvatar,
        maxHttpConcurrent = maxHttpConcurrent.coerceAtLeast(1),
    )
    updateBaselineConcurrencyLimits(
        TextureConcurrencyLimits(
            maxConcurrent = clampedWorld,
            maxAvatarConcurrent = clampedAvatar,
            maxPreloadConcurrent = clampedPreload,
            maxHttpConcurrent = nextHttpLimit,
            maxPreloadDecodeConcurrent = clampedPreloadDecode,
        ),
    )
}
