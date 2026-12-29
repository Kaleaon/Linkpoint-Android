package app.linkpoint.core.image

/**
 * Update texture HTTP and J2K decode concurrency ceilings safely across threads without
 * altering [TextureFetcher.maxDimension], response-size caps, or evicting cached textures.
 */
fun TextureFetcher.updateDecodeConcurrency(
    maxConcurrent: Int,
    maxAvatarConcurrent: Int = maxConcurrent,
    maxPreloadConcurrent: Int = 1,
    maxHttpConcurrent: Int = maxConcurrent + maxPreloadConcurrent,
) {
    val clampedWorld = maxConcurrent.coerceAtLeast(1)
    val clampedAvatar = maxAvatarConcurrent.coerceAtLeast(1)
    val clampedPreload = maxPreloadConcurrent.coerceAtLeast(1)
    val nextHttpLimit = computeHttpConcurrencyLimit(
        maxConcurrent = clampedWorld,
        maxPreloadConcurrent = clampedPreload,
        maxAvatarConcurrent = clampedAvatar,
        maxHttpConcurrent = maxHttpConcurrent.coerceAtLeast(1),
    )
    httpGate.updateLimit(nextHttpLimit)
    preloadHttpGate.updateLimit(clampedPreload)
    worldDecodeGate.updateLimit(clampedWorld)
    avatarDecodeGate.updateLimit(clampedAvatar)
}
