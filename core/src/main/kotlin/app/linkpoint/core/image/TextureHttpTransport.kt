package app.linkpoint.core.image

import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.net.FailureTombstone
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LegacySurfaceMaterial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

internal data class MipRequestResult(
    val deferred: Deferred<Result<TextureData>>?,
    val newlyQueued: Boolean,
)

internal fun TextureFetcher.requestForDistanceDeferred(
    id: UUID,
    targetMaxDimension: Int,
    highPriority: Boolean = false,
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
): Deferred<Result<TextureData>>? {
    if (isNullUuid(id)) return null
    if (AvatarTextureSlots.isBomSentinel(id)) return null
    if (LocalTextureRegistry.isLocalTextureId(id)) return null
    val safeMax = maxDimension.coerceAtLeast(1)
    val usageMax = if (usage.isLuminanceBump) {
        minOf(safeMax, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
    } else {
        safeMax
    }
    val minTarget = minOf(TextureFetcher.MIN_PRELOAD_MIP_DIM, usageMax)
    val clampedTarget = targetMaxDimension.coerceIn(minTarget, usageMax)
    val usageKey = TextureFetcher.UsageCacheKey(id, usage)
    val prevTarget = getRequestedTarget(usageKey)
    val existingRaw = fullCache[usageKey]
    val existing =
        if (existingRaw != null && existingRaw.isCancelled) {
            if (fullCache.remove(usageKey, existingRaw) && prevTarget != null) {
                removeRequestedTargetIfValue(usageKey, prevTarget)
            }
            null
        } else {
            existingRaw
        }
    if (existing != null) {
        if (existing.completedFailureOrNull() != null) return existing
        val existingData = existing.completedValueOrNull()
        if (existingData != null && !existingData.isPreviewMip && existingData.targetMaxDimension >= clampedTarget) {
            telemetry.recordRamHit()
            if (prevTarget == null || clampedTarget > prevTarget) {
                putRequestedTarget(usageKey, clampedTarget)
            }
            return existing
        }
        if (prevTarget != null && prevTarget >= clampedTarget) {
            existing.start()
            if (existingData != null || existing.completedValueOrNull() != null) {
                telemetry.recordRamHit()
            } else {
                telemetry.recordCoalescedJoin()
            }
            return existing
        }
        // Only replace an existing decode when significantly higher detail is needed (e.g. >= 2x).
        if (prevTarget != null && clampedTarget < prevTarget * 2 && clampedTarget < usageMax) {
            existing.start()
            if (existingData != null || existing.completedValueOrNull() != null) {
                telemetry.recordRamHit()
            } else {
                telemetry.recordCoalescedJoin()
            }
            return existing
        }
        if (prevTarget != null && prevTarget == usageMax) {
            existing.start()
            if (existingData != null || existing.completedValueOrNull() != null) {
                telemetry.recordRamHit()
            } else {
                telemetry.recordCoalescedJoin()
            }
            return existing
        }
    } else {
        fullFailures.get(usageKey)?.let { err ->
            return CompletableDeferred(Result.failure(err))
        }
    }
    if (_sceneFetchPaused) {
        return null
    }
    val cacheKey = cacheKeyFor(id)
    val profile = compressionProfile
    val compressor = activeBlockCompressor
    val compCacheKey =
        if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
            compressedCacheKeyFor(id, clampedTarget, isPreview = false, profile = profile, usage = usage)
        } else {
            null
        }
    val cap = capability()
    if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
        return null
    }

    val reqGen = generation.get()
    val expectedDirGen = diskCache?.dirGeneration()
    val existingMipJob = mipCache[usageKey]
    val completedMipData = existingMipJob?.completedValueOrNull()
    val existingCompleted = existing?.completedValueOrNull() ?: completedMipData
    // Cancel any still-in-flight preview mip job superseded by this full-resolution request.
    if (existingMipJob != null && !existingMipJob.isCompleted && mipCache.remove(usageKey, existingMipJob)) {
        existingMipJob.cancel()
    }
    val hadPreview = completedMipData != null || mipCache.containsKey(usageKey)
    val decodeGate = if (highPriority) avatarDecodeGate else worldDecodeGate
    lateinit var job: Deferred<Result<TextureData>>
    job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            val cachedCompressed =
                if (compCacheKey != null) {
                    readCompressedDiskCache(
                        compCacheKey,
                        clampedTarget,
                        profile,
                        usage,
                        expectedDirGeneration = expectedDirGen,
                    )
                } else {
                    null
                }
            var isPartialTarget = false
            var retainedForMemPromotion: ByteArray? = null
            val data = if (cachedCompressed != null) {
                telemetry.recordDiskHit()
                isPartialTarget = cachedCompressed.isPreviewMip
                cachedCompressed
            } else {
                var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                var stagedBytes = 0L
                if (diskCache != null && diskCache.enabled) {
                    val rawSize = rawBytes!!.size.toLong()
                    if (tryReserveStagedBytes(rawSize)) {
                        stagedBytes = rawSize
                    } else {
                        rawBytes = null
                    }
                }
                try {
                    decodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        val bytesToDecode = rawBytes
                            ?: readDiskCachedRaw(cacheKey)
                            ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                        rawBytes = null
                        val effectiveMax = if (usage.isLuminanceBump) {
                            minOf(maxDimension.coerceAtLeast(1), LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
                        } else {
                            maxDimension.coerceAtLeast(1)
                        }
                        val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                        val discard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                        val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                        val targetDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveTarget)
                        val fullDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveMax)
                        isPartialTarget = effectiveTarget < effectiveMax && if (targetDims != null && fullDims != null) {
                            targetDims.first < fullDims.first || targetDims.second < fullDims.second
                        } else {
                            discard > fullDiscard
                        }
                        val decodeStartNs = System.nanoTime()
                        DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                            val img = J2kDecoder.decode(
                                bytesToDecode,
                                discardLevels = discard,
                                maxSourcePixels = maxSourcePixels,
                            )
                            if (isPartialTarget && diskCache == null) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPartialTarget,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                usage = usage,
                                existingCompressed = existingCompleted,
                                isSuperseded = { (getRequestedTarget(usageKey) ?: 0) > clampedTarget },
                            )
                        }.also {
                            telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                        }
                    }
                } finally {
                    if (stagedBytes > 0L) {
                        stagedRawBytes.addAndGet(-stagedBytes)
                    }
                }.also { built ->
                    if (compCacheKey != null && CompressedTextureCacheCodec.isCacheableMipChain(built)) {
                        writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                    }
                }
            }
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            retainedForMemPromotion?.let { bytes ->
                synchronized(rawMemLock) {
                    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                    rawMemLru[id] = bytes
                }
            }
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            val removedMip = mipCache.remove(usageKey)
            if (removedMip != null) untrackMipDecoded(usageKey)
            if (hadPreview || removedMip != null) {
                _upgradedToFullCount.incrementAndGet()
            }
            if (!isPartialTarget) {
                synchronized(rawMemLock) {
                    if (generation.get() == reqGen) {
                        val _ = rawMemLru.remove(id)
                    }
                }
            }
            if (!trackFullDecoded(usageKey, TextureEviction.gpuBytes(data), reqGen)) {
                throw CancellationException("TextureFetcher reset for grid switch")
            }
            data
        }.onFailure { err ->
            if (err is CancellationException) throw err
            var recordedFailure = false
            synchronized(decodedLock) {
                if (generation.get() == reqGen && FailureTombstone.isCacheable(err)) {
                    val _ = fullFailures.record(usageKey, err)
                    recordedFailure = true
                }
            }
            if (recordedFailure) {
                // Raw bytes are disk-cached before decode; if they cannot
                // decode they must be evicted or every retry re-decodes
                // the same poisoned entry (official viewer deletes the
                // cache entry and retries the network after cooldown).
                evictRawAfterDecodeFailure(id, cacheKey, compCacheKey, expectedDirGeneration = expectedDirGen)
            }
            if (fullCache.remove(usageKey, job)) {
                removeRequestedTargetIfValue(usageKey, clampedTarget)
            }
            if (recordedFailure) {
                notifyFailed(id, usage)
            }
        }
    }
    if (existing != null) {
        if (generation.get() != reqGen) {
            job.cancel()
            return null
        }
        val replaced = fullCache.replace(usageKey, existing, job)
        if (!replaced) {
            if (generation.get() != reqGen) {
                job.cancel()
                return null
            }
            val prior = fullCache.putIfAbsent(usageKey, job)
            if (prior != null) {
                job.cancel()
                prior.start()
                return prior
            }
        }
        putRequestedTarget(usageKey, clampedTarget)
        if (generation.get() != reqGen) {
            val _ = fullCache.remove(usageKey, job)
            removeRequestedTargetIfValue(usageKey, clampedTarget)
            job.cancel()
            return null
        }
        if (!existing.isCompleted) {
            existing.cancel()
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) {
                if (fullCache.remove(usageKey, job)) {
                    removeRequestedTargetIfValue(usageKey, clampedTarget)
                }
            } else if (generation.get() == reqGen && job.completedValueOrNull() != null) {
                notifyFullReady(id, usage)
            }
        }
        job.start()
        return job
    }
    val prior = fullCache.putIfAbsent(usageKey, job)
    if (prior != null) {
        job.cancel()
        prior.start()
        return prior
    }
    putRequestedTarget(usageKey, clampedTarget)
    if (generation.get() != reqGen) {
        val _ = fullCache.remove(usageKey, job)
        removeRequestedTargetIfValue(usageKey, clampedTarget)
        job.cancel()
        return null
    }
    job.invokeOnCompletion { cause ->
        if (cause != null) {
            if (fullCache.remove(usageKey, job)) {
                removeRequestedTargetIfValue(usageKey, clampedTarget)
            }
        } else if (generation.get() == reqGen && job.completedValueOrNull() != null) {
            notifyFullReady(id, usage)
        }
    }
    job.start()
    return job
}

internal fun TextureFetcher.requestMipDeferred(
    id: UUID,
    targetMaxDimension: Int = TextureFetcher.DEFAULT_PRELOAD_MIP_DIM,
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
): MipRequestResult {
    if (isNullUuid(id)) return MipRequestResult(null, newlyQueued = false)
    if (AvatarTextureSlots.isBomSentinel(id)) return MipRequestResult(null, newlyQueued = false)
    if (LocalTextureRegistry.isLocalTextureId(id)) return MipRequestResult(null, newlyQueued = false)
    val usageKey = TextureFetcher.UsageCacheKey(id, usage)
    val existingFull = fullCache[usageKey]
    if (existingFull != null) {
        if (existingFull.isCancelled) {
            val _ = fullCache.remove(usageKey, existingFull)
        } else {
            val activeMip = mipCache[usageKey]?.takeUnless { it.isCancelled }
            return MipRequestResult(activeMip ?: existingFull, newlyQueued = false)
        }
    }
    val existingMip = mipCache[usageKey]
    if (existingMip != null) {
        if (existingMip.isCancelled) {
            val _ = mipCache.remove(usageKey, existingMip)
        } else {
            return MipRequestResult(existingMip, newlyQueued = false)
        }
    }
    (fullFailures.get(usageKey) ?: mipFailures.get(usageKey))?.let { err ->
        return MipRequestResult(CompletableDeferred(Result.failure(err)), newlyQueued = false)
    }
    val cacheKey = cacheKeyFor(id)
    val safeMax = maxDimension.coerceAtLeast(1)
    val usageMax = if (usage.isLuminanceBump) {
        minOf(safeMax, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
    } else {
        safeMax
    }
    val minTarget = minOf(TextureFetcher.MIN_PRELOAD_MIP_DIM, usageMax)
    val clampedTarget = targetMaxDimension.coerceIn(minTarget, usageMax)
    val profile = compressionProfile
    val compressor = activeBlockCompressor
    val compCacheKey =
        if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
            compressedCacheKeyFor(id, clampedTarget, isPreview = true, profile = profile, usage = usage)
        } else {
            null
        }
    if (_sceneFetchPaused) {
        return MipRequestResult(null, newlyQueued = false)
    }
    val cap = capability()
    if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
        return MipRequestResult(null, newlyQueued = false)
    }

    val reqGen = generation.get()
    val expectedDirGen = diskCache?.dirGeneration()
    lateinit var job: Deferred<Result<TextureData>>
    job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            val cachedCompressed =
                if (compCacheKey != null) {
                    readCompressedDiskCache(
                        compCacheKey,
                        clampedTarget,
                        profile,
                        usage,
                        expectedDirGeneration = expectedDirGen,
                    )
                } else {
                    null
                }
            var isPreview = false
            var retainedForMemPromotion: ByteArray? = null
            val data = if (cachedCompressed != null) {
                telemetry.recordDiskHit()
                isPreview = cachedCompressed.isPreviewMip
                cachedCompressed
            } else {
                var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                var stagedBytes = 0L
                if (diskCache != null && diskCache.enabled) {
                    val rawSize = rawBytes!!.size.toLong()
                    if (tryReserveStagedBytes(rawSize)) {
                        stagedBytes = rawSize
                    } else {
                        rawBytes = null
                    }
                }
                try {
                    preloadDecodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        if (fullCache.containsKey(usageKey)) {
                            throw CancellationException("Preview mip superseded by full-resolution request")
                        }
                        val bytesToDecode = rawBytes
                            ?: readDiskCachedRaw(cacheKey)
                            ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                        rawBytes = null
                        val effectiveMax = if (usage.isLuminanceBump) {
                            minOf(maxDimension.coerceAtLeast(1), LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
                        } else {
                            maxDimension.coerceAtLeast(1)
                        }
                        val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                        val mipDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                        val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                        val targetDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveTarget)
                        val fullDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveMax)
                        isPreview = effectiveTarget < effectiveMax && if (targetDims != null && fullDims != null) {
                            targetDims.first < fullDims.first || targetDims.second < fullDims.second
                        } else {
                            mipDiscard > fullDiscard
                        }
                        val decodeStartNs = System.nanoTime()
                        DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                            val img = J2kDecoder.decode(
                                bytesToDecode,
                                discardLevels = mipDiscard,
                                maxSourcePixels = maxSourcePixels,
                            )
                            if (isPreview && diskCache == null) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPreview,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                usage = usage,
                                isSuperseded = { fullCache.containsKey(usageKey) },
                            )
                        }.also {
                            telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                        }
                    }
                } finally {
                    if (stagedBytes > 0L) {
                        stagedRawBytes.addAndGet(-stagedBytes)
                    }
                }.also { built ->
                    if (compCacheKey != null && CompressedTextureCacheCodec.isCacheableMipChain(built)) {
                        writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                    }
                }
            }
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            val byteCount = TextureEviction.gpuBytes(data)
            if (isPreview) {
                retainedForMemPromotion?.let { bytes ->
                    synchronized(rawMemLock) {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        rawMemLru[id] = bytes
                    }
                }
                if (!trackMipDecoded(usageKey, byteCount, reqGen)) {
                    throw CancellationException("TextureFetcher reset for grid switch")
                }
                _preloadedMipCount.incrementAndGet()
            } else {
                // Source texture is already <= targetMaxDimension: promote directly to fullCache
                // so entering the viewport never triggers a redundant second decode.
                val promoted = kotlinx.coroutines.CompletableDeferred(Result.success(data))
                if (fullCache.putIfAbsent(usageKey, promoted) == null) {
                    if (generation.get() != reqGen) {
                        val _ = fullCache.remove(usageKey, promoted)
                        throw CancellationException("TextureFetcher reset for grid switch")
                    }
                    putRequestedTarget(usageKey, clampedTarget)
                    if (generation.get() != reqGen) {
                        val _ = fullCache.remove(usageKey, promoted)
                        removeRequestedTargetIfValue(usageKey, clampedTarget)
                        throw CancellationException("TextureFetcher reset for grid switch")
                    }
                    if (!trackFullDecoded(usageKey, byteCount, reqGen)) {
                        val _ = fullCache.remove(usageKey, promoted)
                        removeRequestedTargetIfValue(usageKey, clampedTarget)
                        throw CancellationException("TextureFetcher reset for grid switch")
                    }
                    notifyFullReady(id, usage)
                }
                if (!trackMipDecoded(usageKey, byteCount, reqGen)) {
                    throw CancellationException("TextureFetcher reset for grid switch")
                }
                _preloadedMipCount.incrementAndGet()
            }
            data
        }.onFailure { err ->
            if (err is CancellationException) throw err
            var recordedFailure = false
            synchronized(decodedLock) {
                if (generation.get() == reqGen && FailureTombstone.isCacheable(err)) {
                    val _ = mipFailures.record(usageKey, err)
                    recordedFailure = true
                }
            }
            if (recordedFailure) {
                evictRawAfterDecodeFailure(id, cacheKey, compCacheKey, expectedDirGeneration = expectedDirGen)
            }
            val _ = mipCache.remove(usageKey, job)
            if (recordedFailure) {
                notifyFailed(id, usage)
            }
        }
    }
    val prior = mipCache.putIfAbsent(usageKey, job)
    if (prior != null) {
        job.cancel()
        return MipRequestResult(prior, newlyQueued = false)
    }
    if (generation.get() != reqGen) {
        val _ = mipCache.remove(usageKey, job)
        job.cancel()
        return MipRequestResult(null, newlyQueued = false)
    }
    job.invokeOnCompletion { cause ->
        if (cause != null) {
            val _ = mipCache.remove(usageKey, job)
        }
    }
    job.start()
    return MipRequestResult(job, newlyQueued = true)
}

private fun TextureFetcher.buildTextureData(
    img: J2kImage,
    isPreviewMip: Boolean,
    targetMaxDimension: Int,
    profile: TextureCompressionProfile,
    compressor: TextureBlockCompressor?,
    usage: TextureUsage,
    existingCompressed: TextureData? = null,
    isSuperseded: () -> Boolean = { false },
): TextureData {
    val effectiveCap = if (usage.isLuminanceBump) {
        minOf(targetMaxDimension, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
    } else {
        targetMaxDimension
    }
    val cappedImg = TextureOps.downsampleToMaxDimension(
        img = img,
        targetMaxDimension = effectiveCap,
        usage = if (usage.isLuminanceBump) TextureUsage.LINEAR_DATA else usage,
    )
    if (cappedImg.width > 0 && cappedImg.height > 0 && usage.isLuminanceBump) {
        val topDown = TextureOps.toTopDownRgba(cappedImg)
        val diffuseRgba = TextureData(
            width = cappedImg.width,
            height = cappedImg.height,
            hasAlpha = false,
            levels = listOf(topDown.rgba),
            isFullyTransparent = false,
            isPreviewMip = isPreviewMip,
            targetMaxDimension = effectiveCap,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = usage,
            isTopDown = true,
        )
        val normalRgba = LegacySurfaceMaterial.generateLuminanceBumpNormalMap(
            diffuse = diffuseRgba,
            invert = usage == TextureUsage.LUMINANCE_BUMP_DARKNESS,
            maxDim = effectiveCap,
        )
        if (normalRgba != null && normalRgba.levels.isNotEmpty()) {
            val targetFormat = TexturePixelFormat.RG8
            if (existingCompressed != null &&
                existingCompressed.pixelFormat == targetFormat &&
                existingCompressed.usage == usage &&
                existingCompressed.isTopDown &&
                existingCompressed.width == normalRgba.width &&
                existingCompressed.height == normalRgba.height &&
                !existingCompressed.hasAlpha &&
                !existingCompressed.isFullyTransparent &&
                existingCompressed.levels.isNotEmpty()
            ) {
                return TextureData(
                    width = normalRgba.width,
                    height = normalRgba.height,
                    hasAlpha = false,
                    levels = existingCompressed.levels,
                    isFullyTransparent = false,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = effectiveCap,
                    pixelFormat = targetFormat,
                    usage = usage,
                    isTopDown = true,
                )
            }
            if (isSuperseded()) {
                throw CancellationException("Texture compression superseded by higher-resolution request")
            }
            val levels = compressor?.compressMipChain(
                rgbaTopDown = normalRgba.levels[0],
                width = normalRgba.width,
                height = normalRgba.height,
                format = targetFormat,
                usage = TextureUsage.TANGENT_NORMAL,
            )?.takeIf { it.isNotEmpty() }
                ?: TextureOps.buildNormalMipChain(
                    rgbaTopDown = normalRgba.levels[0],
                    w = normalRgba.width,
                    h = normalRgba.height,
                    hasAlpha = false,
                )
            return TextureData(
                width = normalRgba.width,
                height = normalRgba.height,
                hasAlpha = false,
                levels = levels,
                isFullyTransparent = false,
                isPreviewMip = isPreviewMip,
                targetMaxDimension = effectiveCap,
                pixelFormat = targetFormat,
                usage = usage,
                isTopDown = true,
            )
        }
    }
    if (cappedImg.width > 0 && cappedImg.height > 0 && usage == TextureUsage.TANGENT_NORMAL) {
        val topDown = TextureOps.toTopDownRgba(cappedImg)
        val targetFormat = if (topDown.hasAlpha) TexturePixelFormat.RGBA8 else TexturePixelFormat.RG8
        if (existingCompressed != null &&
            existingCompressed.pixelFormat == targetFormat &&
            existingCompressed.usage == TextureUsage.TANGENT_NORMAL &&
            existingCompressed.isTopDown &&
            existingCompressed.width == cappedImg.width &&
            existingCompressed.height == cappedImg.height &&
            existingCompressed.hasAlpha == topDown.hasAlpha &&
            existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
            existingCompressed.levels.isNotEmpty()
        ) {
            return TextureData(
                width = cappedImg.width,
                height = cappedImg.height,
                hasAlpha = topDown.hasAlpha,
                levels = existingCompressed.levels,
                isFullyTransparent = topDown.isFullyTransparent,
                isPreviewMip = isPreviewMip,
                targetMaxDimension = targetMaxDimension,
                pixelFormat = targetFormat,
                usage = TextureUsage.TANGENT_NORMAL,
                isTopDown = true,
            )
        }
        if (isSuperseded()) {
            throw CancellationException("Texture compression superseded by higher-resolution request")
        }
        val levels = compressor?.compressMipChain(
            rgbaTopDown = topDown.rgba,
            width = cappedImg.width,
            height = cappedImg.height,
            format = targetFormat,
            usage = TextureUsage.TANGENT_NORMAL,
        )?.takeIf { it.isNotEmpty() }
            ?: TextureOps.buildNormalMipChain(
                rgbaTopDown = topDown.rgba,
                w = cappedImg.width,
                h = cappedImg.height,
                hasAlpha = topDown.hasAlpha,
            )
        return TextureData(
            width = cappedImg.width,
            height = cappedImg.height,
            hasAlpha = topDown.hasAlpha,
            levels = levels,
            isFullyTransparent = topDown.isFullyTransparent,
            isPreviewMip = isPreviewMip,
            targetMaxDimension = targetMaxDimension,
            pixelFormat = targetFormat,
            usage = TextureUsage.TANGENT_NORMAL,
            isTopDown = true,
        )
    }
    if (profile.isEnabled && compressor != null && cappedImg.width > 0 && cappedImg.height > 0) {
        val topDown = TextureOps.toTopDownRgba(cappedImg)
        val targetFormat = profile.formatFor(topDown.hasAlpha)
        if (targetFormat.isCompressed) {
            if (existingCompressed != null &&
                existingCompressed.pixelFormat == targetFormat &&
                existingCompressed.usage == usage &&
                existingCompressed.width == cappedImg.width &&
                existingCompressed.height == cappedImg.height &&
                existingCompressed.hasAlpha == topDown.hasAlpha &&
                existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
                existingCompressed.levels.isNotEmpty()
            ) {
                return TextureData(
                    width = cappedImg.width,
                    height = cappedImg.height,
                    hasAlpha = topDown.hasAlpha,
                    levels = existingCompressed.levels,
                    isFullyTransparent = topDown.isFullyTransparent,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = targetMaxDimension,
                    pixelFormat = targetFormat,
                    usage = usage,
                    isTopDown = true,
                )
            }
            if (isSuperseded()) {
                throw CancellationException("Texture compression superseded by higher-resolution request")
            }
            val compressedLevels = compressor.compressMipChain(
                rgbaTopDown = topDown.rgba,
                width = cappedImg.width,
                height = cappedImg.height,
                format = targetFormat,
                usage = usage,
            )
            if (!compressedLevels.isNullOrEmpty()) {
                return TextureData(
                    width = cappedImg.width,
                    height = cappedImg.height,
                    hasAlpha = topDown.hasAlpha,
                    levels = compressedLevels,
                    isFullyTransparent = topDown.isFullyTransparent,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = targetMaxDimension,
                    pixelFormat = targetFormat,
                    usage = usage,
                    isTopDown = true,
                )
            }
        }
    }
    return TextureOps.fromImage(
        img = cappedImg,
        isPreviewMip = isPreviewMip,
        generateCpuMipChain = generateCpuMipChain,
        targetMaxDimension = targetMaxDimension,
        usage = usage,
    )
}

/**
 * Evict raw/compressed disk entries (and the in-memory raw ring) after a
 * decode failure so the next post-cooldown request refetches from the
 * network instead of re-decoding poisoned bytes. Fire-and-forget on IO:
 * decode failure paths must not stall on disk deletes.
 */
private fun TextureFetcher.evictRawAfterDecodeFailure(
    id: UUID,
    cacheKey: String,
    compCacheKey: String?,
    expectedDirGeneration: Long? = null,
) {
    synchronized(rawMemLock) { val _ = rawMemLru.remove(id) }
    val cache = diskCache?.takeIf { it.enabled } ?: return
    val targetDirGen = expectedDirGeneration ?: cache.dirGeneration()
    val keys = listOfNotNull(cacheKey, compCacheKey)
    scope.launch(Dispatchers.IO) {
        val _ = runCatching {
            cache.removeKeys(keys, expectedDirGeneration = targetDirGen)
        }
    }
}

private suspend fun TextureFetcher.readCompressedDiskCache(
    compCacheKey: String,
    targetMaxDimension: Int,
    profile: TextureCompressionProfile,
    usage: TextureUsage,
    expectedDirGeneration: Long? = null,
): TextureData? {
    val readDirGen = expectedDirGeneration ?: diskCache?.dirGeneration()
    val blob = readDiskCachedRaw(compCacheKey) ?: return null
    val decoded = CompressedTextureCacheCodec.decode(blob, targetMaxDimension)
    if (decoded == null) {
        // Undecodable compressed entry: evict instead of re-reading it
        // on every request.
        diskCache?.takeIf { it.enabled }?.let { cache ->
            withContext(Dispatchers.IO) {
                val _ = runCatching {
                    cache.removeKeys(
                        listOf(compCacheKey),
                        expectedDirGeneration = readDirGen,
                    )
                }
            }
        }
        return null
    }
    if (decoded.usage != usage) return null
    if (decoded.pixelFormat != expectedPixelFormatFor(decoded.hasAlpha, usage, profile)) return null
    if (decoded.width > targetMaxDimension || decoded.height > targetMaxDimension) return null
    return decoded
}

private suspend fun TextureFetcher.writeCompressedDiskCache(
    compCacheKey: String,
    data: TextureData,
    expectedDirGeneration: Long? = null,
) {
    val blob = CompressedTextureCacheCodec.encode(data) ?: return
    writeDiskCachedRaw(compCacheKey, blob, expectedDirGeneration = expectedDirGeneration)
}

internal fun TextureFetcher.hasLocalRaw(id: UUID, cacheKey: String): Boolean {
    if (diskCache?.contains(cacheKey) == true) return true
    if (inFlightRaw.containsKey(id)) return true
    return synchronized(rawMemLock) { rawMemLru.containsKey(id) }
}

internal fun TextureFetcher.tryReserveStagedBytes(bytes: Long): Boolean {
    if (bytes <= 0L) return true
    while (true) {
        val current = stagedRawBytes.get()
        if (current + bytes > maxStagedRawBytesLimit) return false
        if (stagedRawBytes.compareAndSet(current, current + bytes)) return true
    }
}

internal suspend fun TextureFetcher.readDiskCachedRaw(cacheKey: String): ByteArray? {
    val cache = diskCache ?: return null
    if (!cache.enabled) return null
    return withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.get(cacheKey)
        }
    }
}

private suspend fun TextureFetcher.writeDiskCachedRaw(
    cacheKey: String,
    data: ByteArray,
    expectedDirGeneration: Long? = null,
) {
    val cache = diskCache ?: return
    if (!cache.enabled || data.isEmpty()) return
    withContext(Dispatchers.IO) {
        diskGate.withPermit {
            cache.put(cacheKey, data, expectedDirGeneration = expectedDirGeneration)
        }
    }
}

private suspend fun TextureFetcher.fetchFromHttpWithRetry(id: UUID, url: String, isPreload: Boolean): ByteArray {
    val missTracker = TextureHttpMissTracker(telemetry::recordMiss)
    var lastError: Throwable? = null
    for (attempt in 0 until TextureFetcher.MAX_HTTP_ATTEMPTS) {
        try {
            val r = withContext(Dispatchers.IO) {
                if (isPreload) {
                    preloadHttpGate.withPermit {
                        missTracker.withPermit(httpGate) {
                            telemetry.beginHttpRequest()
                            val httpStartNs = System.nanoTime()
                            try {
                                http.get(url, TextureFetcher.HEADERS, TextureFetcher.TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also { response ->
                                    telemetry.recordHttpFetchNanos(
                                        elapsedNanos = System.nanoTime() - httpStartNs,
                                        responseBytes = response.body.size.toLong(),
                                    )
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                                throw e
                            } finally {
                                telemetry.endHttpRequest()
                            }
                        }
                    }
                } else {
                    missTracker.withPermit(httpGate) {
                        telemetry.beginHttpRequest()
                        val httpStartNs = System.nanoTime()
                        try {
                            http.get(url, TextureFetcher.HEADERS, TextureFetcher.TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also { response ->
                                telemetry.recordHttpFetchNanos(
                                    elapsedNanos = System.nanoTime() - httpStartNs,
                                    responseBytes = response.body.size.toLong(),
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                            throw e
                        } finally {
                            telemetry.endHttpRequest()
                        }
                    }
                }
            }
            if (r.ok) return r.body
            telemetry.recordHttpError()
            val err = HttpStatusException(r.status, "Texture $id: HTTP ${r.status}")
            if (err.isPermanentClientError) throw err
            lastError = err
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.isPermanentClientError) throw e
            lastError = e
        } catch (e: IOException) {
            telemetry.recordHttpError()
            lastError = e
        }
        if (attempt + 1 < TextureFetcher.MAX_HTTP_ATTEMPTS) {
            delay(TextureFetcher.HTTP_RETRY_DELAY_MS)
        }
    }
    throw lastError ?: IOException("Texture $id: HTTP download failed")
}

internal suspend fun TextureFetcher.fetchRawBytes(
    id: UUID,
    cacheKey: String,
    capturedCap: String?,
    reqGen: Long,
    isPreload: Boolean = false,
): ByteArray {
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    synchronized(rawMemLock) { rawMemLru[id] }?.let {
        telemetry.recordRawRamHit()
        return it
    }
    readDiskCachedRaw(cacheKey)?.let {
        telemetry.recordRawDiskHit()
        return it
    }

    val existing = inFlightRaw[id]
    if (existing != null && !existing.isCancelled) {
        telemetry.recordCoalescedJoin()
        existing.start()
        val bytes = existing.await().getOrThrow()
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        return bytes
    }

    val downloadJob = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
        runCatching {
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            synchronized(rawMemLock) { rawMemLru[id] }?.let {
                telemetry.recordRawRamHit()
                return@runCatching it
            }
            readDiskCachedRaw(cacheKey)?.let {
                telemetry.recordRawDiskHit()
                return@runCatching it
            }
            if (_sceneFetchPaused) {
                throw CancellationException("Scene texture fetch paused")
            }
            val activeCap = capturedCap ?: capability()
                ?: throw NoCapabilityException("No capability for Texture $id")
            val expectedDirGen = diskCache?.dirGeneration()
            val url = capabilityAssetUrl(activeCap, "texture_id", id)
            val body = fetchFromHttpWithRetry(id, url, isPreload)
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            if (diskCache != null && diskCache.enabled) {
                writeDiskCachedRaw(cacheKey, body, expectedDirGeneration = expectedDirGen)
            } else {
                // Retain the raw bytes before this job completes and
                // leaves inFlightRaw, so a decode path arriving after
                // the download finishes -- but before the first decode
                // stores or drops its copy -- joins this download
                // instead of issuing a duplicate HTTP fetch (CI #7951
                // TextureFetcherConcurrencyTest coalescing failure).
                // Bounded by the rawMemLru promotion ring; a completed
                // full decode drops the entry again.
                synchronized(rawMemLock) {
                    if (generation.get() == reqGen) {
                        rawMemLru[id] = body
                    }
                }
            }
            body
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }
    val winner = inFlightRaw.putIfAbsent(id, downloadJob) ?: downloadJob
    if (winner === downloadJob) {
        if (generation.get() != reqGen) {
            val _ = inFlightRaw.remove(id, downloadJob)
            downloadJob.cancel()
            throw CancellationException("TextureFetcher reset for grid switch")
        }
        downloadJob.invokeOnCompletion { val _ = inFlightRaw.remove(id, downloadJob) }
    } else {
        downloadJob.cancel()
        telemetry.recordCoalescedJoin()
    }
    winner.start()
    val bytes = winner.await().getOrThrow()
    if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
    return bytes
}
