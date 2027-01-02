package app.linkpoint.core.image

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

internal class CachedLocalTexture(
    val source: TextureData,
    val maxDimension: Int,
    val profile: TextureCompressionProfile,
    val data: TextureData,
    val byteSize: Long,
    val highPriority: Boolean = false,
    val buildUncompressedSrgbMips: Boolean = false,
)

internal class InFlightLocalPrep(
    val source: TextureData,
    val maxDimension: Int,
    val profile: TextureCompressionProfile,
    val job: Deferred<Result<TextureData>>,
    val highPriority: Boolean = false,
    val buildUncompressedSrgbMips: Boolean = false,
)

private fun TextureFetcher.getLocalPrepared(key: TextureFetcher.UsageCacheKey): CachedLocalTexture? = synchronized(localPreparedLock) {
    localPreparedCache[key]
}

private fun TextureFetcher.putLocalPrepared(
    key: TextureFetcher.UsageCacheKey,
    entry: CachedLocalTexture,
    reqGen: Long,
    reqEpoch: Long,
) {
    val stored = synchronized(localPreparedLock) {
        if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
            false
        } else {
            localPreparedCache.remove(key)?.let { old ->
                localPreparedBytes = (localPreparedBytes - old.byteSize).coerceAtLeast(0L)
            }
            localPreparedCache[key] = entry
            localPreparedBytes += entry.byteSize
            evictLocalPreparedToLimitsLocked(protectedKey = key)
            true
        }
    }
    if (stored) {
        notifyFullReady(key.id, key.usage)
    }
}

private fun TextureFetcher.removeLocalPrepared(key: TextureFetcher.UsageCacheKey) {
    synchronized(localPreparedLock) {
        localPreparedCache.remove(key)?.let { old ->
            localPreparedBytes = (localPreparedBytes - old.byteSize).coerceAtLeast(0L)
        }
    }
}

private fun TextureFetcher.cancelInFlightLocalPrep(key: TextureFetcher.UsageCacheKey) {
    localPrepInFlight.remove(key)?.let { inFlight ->
        if (!inFlight.job.isCompleted) {
            inFlight.job.cancel()
        }
    }
}

internal fun TextureFetcher.evictLocalPreparedToLimitsLocked(protectedKey: TextureFetcher.UsageCacheKey?) {
    val maxEntries = _maxLocalPreparedEntries.coerceAtLeast(1)
    val maxBytes = _maxLocalPreparedBytes.coerceAtLeast(1L)
    val it = localPreparedCache.entries.iterator()
    while (it.hasNext() && (localPreparedCache.size > maxEntries || localPreparedBytes > maxBytes)) {
        val oldest = it.next()
        if (oldest.key == protectedKey) continue
        localPreparedBytes = (localPreparedBytes - oldest.value.byteSize).coerceAtLeast(0L)
        it.remove()
    }
}

internal fun TextureFetcher.evictLocalPreparedInternal(id: UUID, usage: TextureUsage? = null) {
    val usages = if (usage != null) listOf(usage) else TextureUsage.entries
    for (u in usages) {
        val key = TextureFetcher.UsageCacheKey(id, u)
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
    }
}

internal fun TextureFetcher.evictAllLocalPreparedInternal() {
    val _ = localPreparedEpoch.incrementAndGet()
    synchronized(localPreparedLock) {
        localPreparedCache.clear()
        localPreparedBytes = 0L
    }
    val snapshot = ArrayList(localPrepInFlight.entries)
    localPrepInFlight.clear()
    for ((_, inFlight) in snapshot) {
        if (!inFlight.job.isCompleted) {
            inFlight.job.cancel()
        }
    }
}

internal fun TextureFetcher.peekLocalTexture(id: UUID, usage: TextureUsage): TextureData? {
    val key = TextureFetcher.UsageCacheKey(id, usage)
    val raw = localTextureResolver?.invoke(id)
    if (raw == null) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        return null
    }
    val safeMax = maxDimension.coerceAtLeast(1)
    val compressor = activeBlockCompressor
    val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
    val expectedFormat = expectedPixelFormatFor(raw.hasAlpha, usage, effectiveProfile)
    val needsDownsample = maxOf(raw.width, raw.height) > safeMax
    val needsCompression = effectiveProfile.isEnabled &&
        compressor != null &&
        expectedFormat.isCompressed &&
        raw.pixelFormat != expectedFormat
    if (!needsDownsample && !needsCompression) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        return raw
    }
    val cached = getLocalPrepared(key)
    if (cached != null &&
        cached.source === raw &&
        cached.maxDimension == safeMax &&
        cached.profile == effectiveProfile
    ) {
        return cached.data
    }
    if (cached != null) {
        removeLocalPrepared(key)
    }
    return null
}

private fun TextureFetcher.downsampleLocalTexture(
    raw: TextureData,
    safeMax: Int,
    usage: TextureUsage,
): TextureData {
    if (raw.levels.isEmpty() || raw.pixelFormat != TexturePixelFormat.RGBA8) return raw
    if (raw.levels.size > 1) {
        var lw = raw.width
        var lh = raw.height
        for (idx in raw.levels.indices) {
            if (lw <= safeMax && lh <= safeMax) {
                return TextureData(
                    width = lw,
                    height = lh,
                    hasAlpha = raw.hasAlpha,
                    levels = raw.levels.subList(idx, raw.levels.size),
                    isFullyTransparent = raw.isFullyTransparent,
                    isPreviewMip = raw.isPreviewMip,
                    targetMaxDimension = maxOf(lw, lh),
                    pixelFormat = raw.pixelFormat,
                    usage = raw.usage,
                    isTopDown = raw.isTopDown,
                )
            }
            lw = maxOf(1, lw / 2)
            lh = maxOf(1, lh / 2)
        }
    }
    val downsampled = TextureOps.downsampleToMaxDimension(
        img = J2kImage(raw.width, raw.height, 4, raw.levels.first()),
        targetMaxDimension = safeMax,
        usage = usage,
    )
    val levels = if (generateCpuMipChain) {
        TextureOps.mipChain(downsampled.data, downsampled.width, downsampled.height, usage)
    } else {
        listOf(downsampled.data)
    }
    return TextureData(
        width = downsampled.width,
        height = downsampled.height,
        hasAlpha = raw.hasAlpha,
        levels = levels,
        isFullyTransparent = raw.isFullyTransparent,
        isPreviewMip = raw.isPreviewMip,
        targetMaxDimension = maxOf(downsampled.width, downsampled.height),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = raw.usage,
        isTopDown = raw.isTopDown,
    )
}

private fun TextureFetcher.compressLocalTexture(
    source: TextureData,
    targetFormat: TexturePixelFormat,
    usage: TextureUsage,
    compressor: TextureBlockCompressor,
): TextureData {
    val base = source.levels.firstOrNull() ?: return source
    val rowBytes = source.width * 4
    if (base.size < rowBytes * source.height) return source
    val rgbaTopDown = if (source.isTopDown) {
        base
    } else {
        ByteArray(rowBytes * source.height).also { flipped ->
            for (y in 0 until source.height) {
                System.arraycopy(base, (source.height - 1 - y) * rowBytes, flipped, y * rowBytes, rowBytes)
            }
        }
    }
    val compressedLevels = compressor.compressMipChain(
        rgbaTopDown = rgbaTopDown,
        width = source.width,
        height = source.height,
        format = targetFormat,
        usage = usage,
    )
    if (compressedLevels.isNullOrEmpty()) return source
    return TextureData(
        width = source.width,
        height = source.height,
        hasAlpha = source.hasAlpha,
        levels = compressedLevels,
        isFullyTransparent = source.isFullyTransparent,
        isPreviewMip = source.isPreviewMip,
        targetMaxDimension = maxOf(source.width, source.height),
        pixelFormat = targetFormat,
        usage = usage,
        isTopDown = true,
    )
}

internal fun TextureFetcher.requestLocalTexturePreparation(
    id: UUID,
    highPriority: Boolean,
    usage: TextureUsage,
): Boolean {
    val key = TextureFetcher.UsageCacheKey(id, usage)
    val raw = localTextureResolver?.invoke(id)
    if (raw == null) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        return false
    }
    val safeMax = maxDimension.coerceAtLeast(1)
    val compressor = activeBlockCompressor
    val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
    val expectedFormat = expectedPixelFormatFor(raw.hasAlpha, usage, effectiveProfile)
    val needsDownsample = maxOf(raw.width, raw.height) > safeMax
    val needsCompression = effectiveProfile.isEnabled &&
        compressor != null &&
        expectedFormat.isCompressed &&
        raw.pixelFormat != expectedFormat
    if (!needsDownsample && !needsCompression) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        return true
    }
    val cached = getLocalPrepared(key)
    if (cached != null) {
        if (cached.source === raw &&
            cached.maxDimension == safeMax &&
            cached.profile == effectiveProfile
        ) {
            return true
        }
        removeLocalPrepared(key)
    }
    val existing = localPrepInFlight[key]
    if (existing != null &&
        !existing.job.isCompleted &&
        !existing.job.isCancelled &&
        existing.source === raw &&
        existing.maxDimension == safeMax &&
        existing.profile == effectiveProfile
    ) {
        val _ = existing.job.start()
        return true
    }
    val reqGen = generation.get()
    val reqEpoch = localPreparedEpoch.get()
    val decodeGate = if (highPriority) avatarDecodeGate else worldDecodeGate
    lateinit var inFlight: InFlightLocalPrep
    val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                throw CancellationException("TextureFetcher local preparation invalidated")
            }
            decodeGate.withPermit {
                if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                    throw CancellationException("TextureFetcher local preparation invalidated")
                }
                if (localTextureResolver.invoke(id) !== raw) {
                    throw CancellationException("Local texture source changed or removed")
                }
                val capped = if (needsDownsample) {
                    downsampleLocalTexture(raw, safeMax, usage)
                } else {
                    raw
                }
                val prepared = if (needsCompression) {
                    compressLocalTexture(capped, expectedFormat, usage, checkNotNull(compressor))
                } else {
                    capped
                }
                if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                    throw CancellationException("TextureFetcher local preparation invalidated")
                }
                val currentMax = maxDimension.coerceAtLeast(1)
                val currentCompressor = activeBlockCompressor
                val currentProfile = if (currentCompressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
                if (localPrepInFlight[key] === inFlight &&
                    localTextureResolver.invoke(id) === raw &&
                    currentMax == safeMax &&
                    currentProfile == effectiveProfile
                ) {
                    val byteSize = prepared.levels.sumOf { it.size.toLong() }.coerceAtLeast(1L)
                    putLocalPrepared(
                        key = key,
                        entry = CachedLocalTexture(
                            source = raw,
                            maxDimension = safeMax,
                            profile = effectiveProfile,
                            data = prepared,
                            byteSize = byteSize,
                        ),
                        reqGen = reqGen,
                        reqEpoch = reqEpoch,
                    )
                }
                prepared
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }
    inFlight = InFlightLocalPrep(
        source = raw,
        maxDimension = safeMax,
        profile = effectiveProfile,
        job = job,
    )
    if (existing != null) {
        val replaced = localPrepInFlight.replace(key, existing, inFlight)
        if (!replaced) {
            val prior = localPrepInFlight.putIfAbsent(key, inFlight)
            if (prior != null) {
                job.cancel()
                val _ = prior.job.start()
                return true
            }
        } else if (!existing.job.isCompleted) {
            existing.job.cancel()
        }
    } else {
        val prior = localPrepInFlight.putIfAbsent(key, inFlight)
        if (prior != null) {
            job.cancel()
            val _ = prior.job.start()
            return true
        }
    }
    if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
        val _ = localPrepInFlight.remove(key, inFlight)
        job.cancel()
        return false
    }
    val _ = job.invokeOnCompletion {
        val _ = localPrepInFlight.remove(key, inFlight)
    }
    val _ = job.start()
    return true
}

private fun buildTopDownSrgbMipTextureData(source: TextureData): TextureData {
    val base = source.levels.firstOrNull() ?: return source
    if (source.width <= 0 || source.height <= 0 || source.pixelFormat != TexturePixelFormat.RGBA8) return source
    if (source.isTopDown && source.usage == TextureUsage.SRGB_COLOR && source.levels.size > 1) {
        return source
    }
    val mipLevels = TextureOps.buildSrgbMipChain(
        rgba = base,
        w = source.width,
        h = source.height,
        flipSourceVertically = !source.isTopDown,
        packRgb565 = false,
    )
    if (mipLevels.isEmpty()) return source
    return TextureData(
        width = source.width,
        height = source.height,
        hasAlpha = source.hasAlpha,
        levels = mipLevels,
        isFullyTransparent = source.isFullyTransparent,
        isPreviewMip = source.isPreviewMip,
        targetMaxDimension = maxOf(source.width, source.height),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = true,
    )
}

internal fun TextureFetcher.peekBakedTexture(id: UUID): TextureData? {
    val raw = bakedTextureResolver?.invoke(id) ?: return null
    val usage = TextureUsage.SRGB_COLOR
    val key = TextureFetcher.UsageCacheKey(id, usage)
    val safeMax = maxDimension.coerceAtLeast(1)
    val compressor = activeBlockCompressor
    val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
    val expectedFormat = expectedPixelFormatFor(
        hasAlpha = raw.hasAlpha,
        usage = usage,
        profile = effectiveProfile,
        highPriority = true,
    )
    val needsDownsample = maxOf(raw.width, raw.height) > safeMax
    val needsCompression = effectiveProfile.isEnabled &&
        compressor != null &&
        expectedFormat.isCompressed &&
        raw.pixelFormat != expectedFormat
    val needsSrgbMipChain = !needsCompression &&
        raw.pixelFormat == TexturePixelFormat.RGBA8 &&
        ((raw.levels.size <= 1 && maxOf(raw.width, raw.height) > 1) || !raw.isTopDown)
    if (!needsDownsample && !needsCompression && !needsSrgbMipChain) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        return raw
    }
    val cached = getLocalPrepared(key)
    if (cached != null &&
        cached.source === raw &&
        cached.maxDimension == safeMax &&
        cached.profile == effectiveProfile &&
        cached.highPriority &&
        cached.buildUncompressedSrgbMips
    ) {
        return cached.data
    }
    if (cached != null) {
        removeLocalPrepared(key)
    }
    return null
}

internal fun TextureFetcher.requestBakedTexturePreparationDeferred(
    id: UUID,
    raw: TextureData,
): Deferred<Result<TextureData>>? {
    val usage = TextureUsage.SRGB_COLOR
    val key = TextureFetcher.UsageCacheKey(id, usage)
    val safeMax = maxDimension.coerceAtLeast(1)
    val compressor = activeBlockCompressor
    val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
    val expectedFormat = expectedPixelFormatFor(
        hasAlpha = raw.hasAlpha,
        usage = usage,
        profile = effectiveProfile,
        highPriority = true,
    )
    val needsDownsample = maxOf(raw.width, raw.height) > safeMax
    val needsCompression = effectiveProfile.isEnabled &&
        compressor != null &&
        expectedFormat.isCompressed &&
        raw.pixelFormat != expectedFormat
    val needsSrgbMipChain = !needsCompression &&
        raw.pixelFormat == TexturePixelFormat.RGBA8 &&
        ((raw.levels.size <= 1 && maxOf(raw.width, raw.height) > 1) || !raw.isTopDown)
    if (!needsDownsample && !needsCompression && !needsSrgbMipChain) {
        removeLocalPrepared(key)
        cancelInFlightLocalPrep(key)
        telemetry.recordRamHit()
        return CompletableDeferred(Result.success(raw))
    }
    val cached = getLocalPrepared(key)
    if (cached != null) {
        if (cached.source === raw &&
            cached.maxDimension == safeMax &&
            cached.profile == effectiveProfile &&
            cached.highPriority &&
            cached.buildUncompressedSrgbMips
        ) {
            telemetry.recordRamHit()
            return CompletableDeferred(Result.success(cached.data))
        }
        removeLocalPrepared(key)
    }
    val existing = localPrepInFlight[key]
    if (existing != null &&
        !existing.job.isCompleted &&
        !existing.job.isCancelled &&
        existing.source === raw &&
        existing.maxDimension == safeMax &&
        existing.profile == effectiveProfile &&
        existing.highPriority &&
        existing.buildUncompressedSrgbMips
    ) {
        val _ = existing.job.start()
        telemetry.recordCoalescedJoin()
        return existing.job
    }
    val reqGen = generation.get()
    val reqEpoch = localPreparedEpoch.get()
    lateinit var inFlight: InFlightLocalPrep
    val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                throw CancellationException("TextureFetcher local preparation invalidated")
            }
            avatarDecodeGate.withPermit {
                if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                    throw CancellationException("TextureFetcher local preparation invalidated")
                }
                if (bakedTextureResolver?.invoke(id) !== raw) {
                    throw CancellationException("Baked texture source changed or removed")
                }
                val capped = if (needsDownsample) {
                    downsampleLocalTexture(raw, safeMax, usage)
                } else {
                    raw
                }
                val compressed = if (needsCompression) {
                    compressLocalTexture(capped, expectedFormat, usage, checkNotNull(compressor))
                } else {
                    capped
                }
                val prepared = if (compressed.pixelFormat.isCompressed) {
                    compressed
                } else {
                    buildTopDownSrgbMipTextureData(compressed)
                }
                if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                    throw CancellationException("TextureFetcher local preparation invalidated")
                }
                val currentMax = maxDimension.coerceAtLeast(1)
                val currentCompressor = activeBlockCompressor
                val currentProfile = if (currentCompressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
                if (localPrepInFlight[key] === inFlight &&
                    bakedTextureResolver.invoke(id) === raw &&
                    currentMax == safeMax &&
                    currentProfile == effectiveProfile
                ) {
                    val byteSize = prepared.levels.sumOf { it.size.toLong() }.coerceAtLeast(1L)
                    putLocalPrepared(
                        key = key,
                        entry = CachedLocalTexture(
                            source = raw,
                            maxDimension = safeMax,
                            profile = effectiveProfile,
                            data = prepared,
                            byteSize = byteSize,
                            highPriority = true,
                            buildUncompressedSrgbMips = true,
                        ),
                        reqGen = reqGen,
                        reqEpoch = reqEpoch,
                    )
                }
                prepared
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }
    inFlight = InFlightLocalPrep(
        source = raw,
        maxDimension = safeMax,
        profile = effectiveProfile,
        job = job,
        highPriority = true,
        buildUncompressedSrgbMips = true,
    )
    if (existing != null) {
        val replaced = localPrepInFlight.replace(key, existing, inFlight)
        if (!replaced) {
            val prior = localPrepInFlight.putIfAbsent(key, inFlight)
            if (prior != null) {
                job.cancel()
                val _ = prior.job.start()
                return prior.job
            }
        } else if (!existing.job.isCompleted) {
            existing.job.cancel()
        }
    } else {
        val prior = localPrepInFlight.putIfAbsent(key, inFlight)
        if (prior != null) {
            job.cancel()
            val _ = prior.job.start()
            return prior.job
        }
    }
    if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
        val _ = localPrepInFlight.remove(key, inFlight)
        job.cancel()
        return null
    }
    val _ = job.invokeOnCompletion {
        val _ = localPrepInFlight.remove(key, inFlight)
    }
    val _ = job.start()
    return job
}
