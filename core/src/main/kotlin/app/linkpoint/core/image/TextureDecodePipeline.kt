package app.linkpoint.core.image

import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.net.FailureTombstone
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
import kotlinx.coroutines.sync.withPermit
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
    isDistant: Boolean = false,
): Deferred<Result<TextureData>>? {
    if (isNullUuid(id)) return null
    if (AvatarTextureSlots.isBomSentinel(id)) return null
    if (LocalTextureRegistry.isLocalTextureId(id)) return null
    bakedTextureResolver?.invoke(id)?.let { baked ->
        return requestBakedTexturePreparationDeferred(id, baked)
    }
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
    val distantOrPressured = !highPriority &&
        (
            isDistant ||
                compressionPressureElevated ||
                (clampedTarget <= TextureFetcher.DISTANT_COMPRESSION_MAX_DIM && safeMax > TextureFetcher.DISTANT_COMPRESSION_MAX_DIM)
            )
    val tierTag = resolveCompressedCacheTierTag(
        profile = profile,
        usage = usage,
        highPriority = highPriority,
        distantOrPressured = distantOrPressured,
    )
    val compCacheKey =
        if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
            compressedCacheKeyFor(
                id = id,
                targetMaxDimension = clampedTarget,
                isPreview = false,
                profile = profile,
                usage = usage,
                tierTag = tierTag,
            )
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
    val httpPriority = classifyTextureHttpPriority(
        highPriority = highPriority,
        isPreload = false,
        targetMaxDimension = clampedTarget,
        effectiveMaxDimension = usageMax,
    )
    // Promote any already-queued in-flight raw fetch for this UUID to the caller's priority.
    inFlightRaw[id]?.let { existingRawFetch ->
        val _ = existingRawFetch.priorityToken.promote(httpPriority)
    }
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
                        highPriority = highPriority,
                        distantOrPressured = distantOrPressured,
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
                var rawFetch: TextureRawFetchResult? = fetchRawBytes(
                    id = id,
                    cacheKey = cacheKey,
                    capturedCap = cap,
                    reqGen = reqGen,
                    expectedDirGen = expectedDirGen,
                    isPreload = false,
                    priority = httpPriority,
                    targetMaxDimension = clampedTarget,
                )
                var rawBytes: ByteArray? = rawFetch!!.bytes
                var stagedBytes = 0L
                if (diskCache != null && diskCache.enabled) {
                    val rawSize = rawBytes!!.size.toLong()
                    if (tryReserveStagedBytes(rawSize)) {
                        stagedBytes = rawSize
                    } else {
                        rawBytes = null
                        rawFetch = null
                    }
                }
                try {
                    decodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        val fetched = rawFetch ?: (if (expectedDirGen == null || diskCache.dirGeneration() == expectedDirGen) readDiskCachedRaw(cacheKey) else null)?.let {
                            TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
                        } ?: fetchRawBytes(
                            id = id,
                            cacheKey = cacheKey,
                            capturedCap = cap,
                            reqGen = reqGen,
                            expectedDirGen = expectedDirGen,
                            isPreload = false,
                            priority = httpPriority,
                            targetMaxDimension = clampedTarget,
                        )
                        rawBytes = null
                        rawFetch = null
                        val bytesToDecode = fetched.bytes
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
                            val img = decodeWithPartialFallback(
                                id = id,
                                cacheKey = cacheKey,
                                capturedCap = cap,
                                reqGen = reqGen,
                                priority = httpPriority,
                                initial = fetched,
                                discardLevels = discard,
                                targetMaxDimension = effectiveTarget,
                                isPreload = false,
                                expectedDirGen = expectedDirGen,
                            )
                            if (isPartialTarget && diskCache == null && fetched.isComplete) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPartialTarget,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                usage = usage,
                                highPriority = highPriority,
                                distantOrPressured = distantOrPressured,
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
    if (bakedTextureResolver?.invoke(id) != null) return MipRequestResult(null, newlyQueued = false)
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
    val mipDistantOrPressured = true
    val mipTierTag = resolveCompressedCacheTierTag(
        profile = profile,
        usage = usage,
        highPriority = false,
        distantOrPressured = mipDistantOrPressured,
    )
    val compCacheKey =
        if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
            compressedCacheKeyFor(
                id = id,
                targetMaxDimension = clampedTarget,
                isPreview = true,
                profile = profile,
                usage = usage,
                tierTag = mipTierTag,
            )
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
                        highPriority = false,
                        distantOrPressured = mipDistantOrPressured,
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
                var rawFetch: TextureRawFetchResult? = fetchRawBytes(
                    id = id,
                    cacheKey = cacheKey,
                    capturedCap = cap,
                    reqGen = reqGen,
                    expectedDirGen = expectedDirGen,
                    isPreload = true,
                    priority = TextureHttpPriority.PRELOAD,
                    targetMaxDimension = clampedTarget,
                )
                var rawBytes: ByteArray? = rawFetch!!.bytes
                var stagedBytes = 0L
                if (diskCache != null && diskCache.enabled) {
                    val rawSize = rawBytes!!.size.toLong()
                    if (tryReserveStagedBytes(rawSize)) {
                        stagedBytes = rawSize
                    } else {
                        rawBytes = null
                        rawFetch = null
                    }
                }
                try {
                    preloadDecodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        if (fullCache.containsKey(usageKey)) {
                            throw CancellationException("Preview mip superseded by full-resolution request")
                        }
                        val fetched = rawFetch ?: (if (expectedDirGen == null || diskCache.dirGeneration() == expectedDirGen) readDiskCachedRaw(cacheKey) else null)?.let {
                            TextureRawFetchResult(bytes = it, isComplete = true, totalBytes = it.size.toLong(), fromPartialCache = false)
                        } ?: fetchRawBytes(
                            id = id,
                            cacheKey = cacheKey,
                            capturedCap = cap,
                            reqGen = reqGen,
                            expectedDirGen = expectedDirGen,
                            isPreload = true,
                            priority = TextureHttpPriority.PRELOAD,
                            targetMaxDimension = clampedTarget,
                        )
                        rawBytes = null
                        rawFetch = null
                        val bytesToDecode = fetched.bytes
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
                            val img = decodeWithPartialFallback(
                                id = id,
                                cacheKey = cacheKey,
                                capturedCap = cap,
                                reqGen = reqGen,
                                priority = TextureHttpPriority.PRELOAD,
                                initial = fetched,
                                discardLevels = mipDiscard,
                                targetMaxDimension = effectiveTarget,
                                isPreload = true,
                                expectedDirGen = expectedDirGen,
                            )
                            if (isPreview && diskCache == null && fetched.isComplete) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPreview,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                usage = usage,
                                highPriority = false,
                                distantOrPressured = mipDistantOrPressured,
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

private fun resolveCompressedCacheTierTag(
    profile: TextureCompressionProfile,
    usage: TextureUsage,
    highPriority: Boolean,
    distantOrPressured: Boolean,
): String {
    if (!profile.hasAdaptiveDiffuseTiers || usage != TextureUsage.SRGB_COLOR) return ""
    return when {
        highPriority -> "hp"
        distantOrPressured -> "dp"
        else -> ""
    }
}

private fun TextureFetcher.buildTextureData(
    img: J2kImage,
    isPreviewMip: Boolean,
    targetMaxDimension: Int,
    profile: TextureCompressionProfile,
    compressor: TextureBlockCompressor?,
    usage: TextureUsage,
    highPriority: Boolean = false,
    distantOrPressured: Boolean = false,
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
            if (compressor != null && profile.normalMapFormat == TexturePixelFormat.EAC_RG11) {
                if (existingCompressed != null &&
                    existingCompressed.pixelFormat == TexturePixelFormat.EAC_RG11 &&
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
                        pixelFormat = TexturePixelFormat.EAC_RG11,
                        usage = usage,
                        isTopDown = true,
                    )
                }
                if (isSuperseded()) {
                    throw CancellationException("Texture compression superseded by higher-resolution request")
                }
                val eacLevels = compressor.compressMipChain(
                    rgbaTopDown = normalRgba.levels[0],
                    width = normalRgba.width,
                    height = normalRgba.height,
                    format = TexturePixelFormat.EAC_RG11,
                    usage = TextureUsage.TANGENT_NORMAL,
                )?.takeIf { it.isNotEmpty() }
                if (eacLevels != null) {
                    return TextureData(
                        width = normalRgba.width,
                        height = normalRgba.height,
                        hasAlpha = false,
                        levels = eacLevels,
                        isFullyTransparent = false,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = effectiveCap,
                        pixelFormat = TexturePixelFormat.EAC_RG11,
                        usage = usage,
                        isTopDown = true,
                    )
                }
            }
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
        if (!topDown.hasAlpha && compressor != null && profile.normalMapFormat == TexturePixelFormat.EAC_RG11) {
            if (existingCompressed != null &&
                existingCompressed.pixelFormat == TexturePixelFormat.EAC_RG11 &&
                existingCompressed.usage == TextureUsage.TANGENT_NORMAL &&
                existingCompressed.isTopDown &&
                existingCompressed.width == cappedImg.width &&
                existingCompressed.height == cappedImg.height &&
                !existingCompressed.hasAlpha &&
                existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
                existingCompressed.levels.isNotEmpty()
            ) {
                return TextureData(
                    width = cappedImg.width,
                    height = cappedImg.height,
                    hasAlpha = false,
                    levels = existingCompressed.levels,
                    isFullyTransparent = topDown.isFullyTransparent,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = targetMaxDimension,
                    pixelFormat = TexturePixelFormat.EAC_RG11,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                )
            }
            if (isSuperseded()) {
                throw CancellationException("Texture compression superseded by higher-resolution request")
            }
            val eacLevels = compressor.compressMipChain(
                rgbaTopDown = topDown.rgba,
                width = cappedImg.width,
                height = cappedImg.height,
                format = TexturePixelFormat.EAC_RG11,
                usage = TextureUsage.TANGENT_NORMAL,
            )?.takeIf { it.isNotEmpty() }
            if (eacLevels != null) {
                return TextureData(
                    width = cappedImg.width,
                    height = cappedImg.height,
                    hasAlpha = false,
                    levels = eacLevels,
                    isFullyTransparent = topDown.isFullyTransparent,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = targetMaxDimension,
                    pixelFormat = TexturePixelFormat.EAC_RG11,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                )
            }
        }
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
        val targetFormat = profile.formatFor(
            hasAlpha = topDown.hasAlpha,
            usage = usage,
            highPriority = highPriority,
            distantOrPressured = distantOrPressured,
        )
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
