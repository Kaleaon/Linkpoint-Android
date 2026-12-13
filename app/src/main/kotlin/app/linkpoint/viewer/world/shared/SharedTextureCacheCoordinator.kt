package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.TextureUploadBudget
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Backend-specific texture operations required by [SharedTextureCacheCoordinator].
 *
 * Runtime destruction is split into four explicit hooks so backends like Filament can notify
 * material bindings before destroying a live texture handle, while [destroyOnTeardown] handles
 * final cache shutdown after all material instances have already been destroyed.
 */
interface TextureCacheBackend<T : Any> {
    fun isPreviewMip(texture: T): Boolean
    fun targetMaxDimension(texture: T): Int
    fun supportsFormat(format: TexturePixelFormat): Boolean
    fun isValid(texture: T): Boolean = true
    fun estimateBytes(data: TextureData): Long
    fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): T
    fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): T
    fun uploadMediaSubRect(texture: T, frame: MediaFrame)
    fun destroyPromotedPreview(id: UUID, oldTexture: T, replacement: T)
    fun destroyReplacedMedia(id: UUID, oldTexture: T, replacement: T)
    fun destroyPrunedMedia(id: UUID, oldTexture: T)
    fun destroyEvictedTexture(id: UUID, oldTexture: T)
    fun destroyOnTeardown(texture: T)
}

/**
 * Composition-based coordinator owning backend-agnostic GPU texture streaming, per-frame upload
 * budgeting, predictive preview-mip promotion, media texture lifecycle tracking, and VRAM-bounded
 * LRU eviction for both Filament and OpenGL ES texture caches.
 */
class SharedTextureCacheCoordinator<T : Any>(
    private val fetcher: TextureFetcher,
    private val sharedPool: SharedRenderResourcePool?,
    private val backend: TextureCacheBackend<T>,
    private val maxUploadsPerFrame: Int,
    private val maxPreloadUploadsPerFrame: Int = DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME,
    private val maxUploadBytesPerFrame: Long = DEFAULT_MAX_UPLOAD_BYTES_PER_FRAME,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val clockNs: () -> Long = System::nanoTime,
    private val maxUploadTimeBudgetNs: Long = TextureUploadBudget.DEFAULT_MAX_TIME_BUDGET_NS,
) {
    private val textures = HashMap<UUID, T>()
    private val residentFullIds = ConcurrentHashMap.newKeySet<UUID>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = maxUploadsPerFrame,
        maxPreloadUploadsPerFrame = maxPreloadUploadsPerFrame,
        maxBytesPerFrame = maxUploadBytesPerFrame,
        maxTimeBudgetNs = maxUploadTimeBudgetNs,
        nanoClock = clockNs,
    )
    private val loadQueue = PriorityTextureLoadQueue()

    val uploadsDeferredThisFrame: Boolean get() = uploadBudget.deferredThisFrame

    @Volatile
    var budgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES

    private val mediaTextures = HashMap<UUID, T>()
    private val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    private val mediaBytes = HashMap<UUID, Long>()
    private val mediaLastUsed = HashMap<UUID, Long>()
    private var mediaBytesUsed = 0L

    val textureBytesUsed: Long get() = bytesUsed
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed
    val previewMipCount: Int get() = textures.values.count { backend.isPreviewMip(it) }
    var upgradedOnGpuCount: Int = 0
        private set

    fun beginFrameBudget(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        val nowNs = clockNs()
        if (budget != null) {
            uploadBudget.beginFrame(
                timeBudgetNs = budget.uploadTimeBudgetNs,
                maxUploads = budget.maxUploadsPerFrame,
                maxPreloadUploads = budget.maxPreloadUploadsPerFrame,
                maxBytes = budget.maxUploadBytesPerFrame,
                nowNanos = nowNs,
            )
        } else {
            uploadBudget.beginFrame(nowNanos = nowNs)
        }
        usedThisFrame.clear()
        frame++
    }

    fun canAcceptForegroundUpload(): Boolean = !uploadBudget.deferredThisFrame &&
        (uploadBudget.uploadsThisFrame == 0 || uploadBudget.canUpload(0L, nowNanos = clockNs()))

    fun enqueuePriorityLocal(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int,
        highPriority: Boolean,
    ) = loadQueue.enqueue(id, priorityTier, distanceSq, targetMaxDimension, highPriority)

    fun drainPriorityQueueAndCollectUploaded(
        maxItems: Int = maxUploadsPerFrame,
        maxPriorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_DISTANT,
    ): Set<UUID> {
        if (maxItems <= 0) return emptySet()
        val uploadedIds = HashSet<UUID>()
        val streamer = sharedPool?.textureStreamer
        var remaining = maxItems
        if (streamer != null) {
            streamer.drainReadyForGpu(
                maxItems = remaining,
                maxPriorityTier = maxPriorityTier,
                shouldContinue = { canAcceptForegroundUpload() },
                consumer = { req, entry ->
                    if (tryUploadSharedEntry(req, entry)) {
                        uploadedIds.add(req.id)
                        remaining = (remaining - 1).coerceAtLeast(0)
                    }
                    !uploadBudget.deferredThisFrame && remaining > 0
                },
            )
        }
        if (remaining > 0 && !uploadBudget.deferredThisFrame) {
            loadQueue.drainBudgeted(
                maxItems = remaining,
                maxPriorityTier = maxPriorityTier,
                shouldContinue = { canAcceptForegroundUpload() },
                consumer = { req ->
                    val prev = textures[req.id]
                    val res = get(req.id, highPriority = req.highPriority, targetMaxDimension = req.targetMaxDimension)
                    if (res != null && (prev == null || res !== prev)) uploadedIds.add(req.id)
                    !uploadBudget.deferredThisFrame
                },
            )
        }
        return uploadedIds
    }

    fun warmReadyPrefetches(maxItems: Int = maxPreloadUploadsPerFrame): Int {
        if (maxItems <= 0) return 0
        val streamer = sharedPool?.textureStreamer ?: return 0
        return streamer.drainReadyForGpu(
            maxItems = maxItems,
            maxPriorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
            shouldContinue = { uploadBudget.canPreload(0L, nowNanos = clockNs()) },
            consumer = { req, entry ->
                tryUploadSharedEntry(req, entry)
                uploadBudget.canPreload(0L, nowNanos = clockNs())
            },
        )
    }

    private fun shouldPromote(existing: T, candidate: TextureData): Boolean {
        if (!backend.isPreviewMip(existing)) return false
        return !candidate.isPreviewMip || candidate.targetMaxDimension > backend.targetMaxDimension(existing)
    }

    private fun purgeIncompatible(id: UUID) {
        val _ = sharedPool?.removeTexture(id)
        fetcher.release(id)
    }

    private fun requestCompatibleDecode(
        id: UUID,
        highPriority: Boolean,
        targetMaxDimension: Int,
    ): Boolean = when {
        highPriority -> fetcher.requestAvatarProgressive(id)
        targetMaxDimension < fetcher.maxDimension -> fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
        else -> fetcher.request(id, highPriority = false)
    }

    private fun purgeIncompatibleAndReRequest(
        id: UUID,
        highPriority: Boolean,
        targetMaxDimension: Int,
    ) {
        purgeIncompatible(id)
        val _ = requestCompatibleDecode(id, highPriority, targetMaxDimension)
    }

    private fun tryUploadSharedEntry(req: PriorityTextureLoadQueue.Request, entry: SharedTextureEntry): Boolean {
        val id = req.id
        if (mediaTextures.containsKey(id)) return false
        val isPrefetchTier = req.priorityTier >= PriorityTextureLoadQueue.TIER_PREVIEW_MIP
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!backend.isPreviewMip(existing)) return false
            if (!backend.supportsFormat(entry.data.pixelFormat)) {
                purgeIncompatibleAndReRequest(id, highPriority = req.highPriority, targetMaxDimension = req.targetMaxDimension)
                return false
            }
            if (!shouldPromote(existing, entry.data)) return false
            val upgraded = promoteFromPreview(id, existing, entry.data, entry)
            if (upgraded === existing && uploadBudget.deferredThisFrame) {
                sharedPool?.textureStreamer?.requeueReadyForGpu(req)
                return false
            }
            return upgraded !== existing
        }
        if (!backend.supportsFormat(entry.data.pixelFormat)) {
            purgeIncompatibleAndReRequest(id, highPriority = req.highPriority, targetMaxDimension = req.targetMaxDimension)
            return false
        }
        val b = backend.estimateBytes(entry.data)
        val nowNs = clockNs()
        val allowed = if (isPrefetchTier) {
            uploadBudget.canPreload(b, nowNanos = nowNs)
        } else {
            uploadBudget.canUpload(b, nowNanos = nowNs)
        }
        if (!allowed) {
            if (!isPrefetchTier) uploadBudget.markDeferred()
            sharedPool?.textureStreamer?.requeueReadyForGpu(req)
            return false
        }
        val uploaded = backend.upload(id, entry.data, entry)
        if (!backend.isValid(uploaded)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        recordResident(id, uploaded, b, markUsedThisFrame = true)
        return true
    }

    fun peekResident(id: UUID): T? = mediaTextures[id] ?: textures[id]

    fun isResidentFull(id: UUID): Boolean = residentFullIds.contains(id)

    internal fun markResidentFullForTest(id: UUID, resident: Boolean) {
        if (resident) residentFullIds.add(id) else residentFullIds.remove(id)
    }

    fun warmPreviewMip(id: UUID): Boolean {
        if (mediaTextures.containsKey(id) || textures.containsKey(id)) return false
        val pooled = sharedPool?.peekTexture(id)
        val mip = pooled?.data ?: fetcher.peekMip(id) ?: return false
        if (!backend.supportsFormat(mip.pixelFormat)) {
            purgeIncompatible(id)
            if (mip.isPreviewMip) {
                val _ = fetcher.requestMip(id, mip.targetMaxDimension)
            } else {
                val _ = requestCompatibleDecode(id, highPriority = false, targetMaxDimension = mip.targetMaxDimension)
            }
            return false
        }
        val b = TextureEviction.gpuBytes(mip)
        if (!uploadBudget.canPreload(b, nowNanos = clockNs())) return false
        val uploaded = backend.upload(id, mip, pooled)
        if (!backend.isValid(uploaded)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        recordResident(id, uploaded, b, markUsedThisFrame = false)
        if (pooled == null) {
            if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, mip)
            if (mip.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        }
        return true
    }

    fun get(id: UUID, highPriority: Boolean = false, targetMaxDimension: Int = fetcher.maxDimension): T? {
        mediaTextures[id]?.let {
            mediaLastUsed[id] = clockMs()
            return it
        }
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!backend.isPreviewMip(existing)) return existing
            var current = existing
            val pooled = sharedPool?.peekTexture(id)
            if (pooled != null) {
                if (!backend.supportsFormat(pooled.data.pixelFormat)) {
                    purgeIncompatible(id)
                } else if (shouldPromote(current, pooled.data)) {
                    current = promoteFromPreview(id, current, pooled.data, pooled)
                    if (!backend.isPreviewMip(current)) return current
                }
            }
            val needsHigherTarget =
                highPriority ||
                    targetMaxDimension > backend.targetMaxDimension(current) ||
                    targetMaxDimension >= fetcher.maxDimension
            if (needsHigherTarget) {
                if (targetMaxDimension < fetcher.maxDimension && !highPriority) {
                    val _ = fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
                } else {
                    val _ = fetcher.request(id, highPriority = highPriority)
                }
            }
            val candidate = fetcher.peek(id)
            if (candidate != null) {
                if (!backend.supportsFormat(candidate.pixelFormat)) {
                    purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = targetMaxDimension)
                    return current
                }
                if (shouldPromote(current, candidate)) {
                    val entry = if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, candidate) else null
                    val upgraded = promoteFromPreview(id, current, candidate, entry)
                    if (upgraded !== current) {
                        if (candidate.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
                    }
                    return upgraded
                }
            }
            return current
        }

        val pooled = sharedPool?.getTexture(id)
        if (pooled != null) {
            val data = pooled.data
            if (!backend.supportsFormat(data.pixelFormat)) {
                purgeIncompatible(id)
            } else {
                if (data.isPreviewMip) {
                    val needsHigherTarget =
                        highPriority ||
                            targetMaxDimension > data.targetMaxDimension ||
                            targetMaxDimension >= fetcher.maxDimension
                    if (needsHigherTarget) {
                        val _ = requestCompatibleDecode(id, highPriority, targetMaxDimension)
                    }
                    val fullData = fetcher.peek(id)
                    if (fullData != null) {
                        if (!backend.supportsFormat(fullData.pixelFormat)) {
                            purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = targetMaxDimension)
                        } else if (!fullData.isPreviewMip || fullData.targetMaxDimension > data.targetMaxDimension) {
                            val fullBytes = backend.estimateBytes(fullData)
                            if (!uploadBudget.canUpload(fullBytes, nowNanos = clockNs())) {
                                uploadBudget.markDeferred()
                                return null
                            }
                            val uploadedFull = backend.upload(id, fullData, null)
                            if (backend.isValid(uploadedFull)) {
                                uploadBudget.recordUpload(fullBytes)
                                evictFor(fullBytes)
                                if (sharedPool.isBackendSwapPinned) sharedPool.putTexture(id, fullData)
                                recordResident(id, uploadedFull, fullBytes, markUsedThisFrame = true)
                                if (fullData.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
                                return uploadedFull
                            }
                        }
                    }
                }
                val b = backend.estimateBytes(data)
                if (!uploadBudget.canUpload(b, nowNanos = clockNs())) {
                    uploadBudget.markDeferred()
                    return null
                }
                val uploaded = backend.upload(id, data, pooled)
                if (!backend.isValid(uploaded)) return null
                uploadBudget.recordUpload(b)
                evictFor(b)
                recordResident(id, uploaded, b, markUsedThisFrame = true)
                return uploaded
            }
        }

        val queued = requestCompatibleDecode(id, highPriority, targetMaxDimension)
        if (!queued) return null
        val data = fetcher.peek(id) ?: fetcher.peekMip(id) ?: return null
        if (!backend.supportsFormat(data.pixelFormat)) {
            purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = targetMaxDimension)
            return null
        }
        val b = backend.estimateBytes(data)
        if (!uploadBudget.canUpload(b, nowNanos = clockNs())) {
            uploadBudget.markDeferred()
            return null
        }
        val uploaded = backend.upload(id, data, null)
        if (!backend.isValid(uploaded)) return null
        uploadBudget.recordUpload(b)
        evictFor(b)
        if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, data)
        recordResident(id, uploaded, b, markUsedThisFrame = true)
        if (data.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        return uploaded
    }

    private fun recordResident(id: UUID, uploaded: T, byteSize: Long, markUsedThisFrame: Boolean) {
        textures[id] = uploaded
        if (!backend.isPreviewMip(uploaded)) residentFullIds.add(id)
        lastUsed[id] = frame
        if (markUsedThisFrame) usedThisFrame += id
        bytes[id] = byteSize
        bytesUsed += byteSize
    }

    private fun promoteFromPreview(id: UUID, existing: T, fullData: TextureData, entry: SharedTextureEntry?): T {
        if (!backend.supportsFormat(fullData.pixelFormat)) {
            purgeIncompatibleAndReRequest(id, highPriority = false, targetMaxDimension = fullData.targetMaxDimension)
            return existing
        }
        val newBytes = backend.estimateBytes(fullData)
        if (!uploadBudget.canUpload(newBytes, nowNanos = clockNs())) {
            uploadBudget.markDeferred()
            return existing
        }
        val upgraded = backend.upload(id, fullData, entry)
        if (!backend.isValid(upgraded)) return existing
        uploadBudget.recordUpload(newBytes)
        val oldBytes = bytes[id] ?: 0L
        evictFor((newBytes - oldBytes).coerceAtLeast(0L))
        backend.destroyPromotedPreview(id, existing, upgraded)
        textures[id] = upgraded
        if (!backend.isPreviewMip(upgraded)) residentFullIds.add(id)
        bytes[id] = newBytes
        bytesUsed = (bytesUsed - oldBytes + newBytes).coerceAtLeast(0L)
        upgradedOnGpuCount++
        return upgraded
    }

    fun failed(id: UUID): Boolean = fetcher.failure(id) != null

    fun updateMediaFrame(id: UUID, frameData: MediaFrame, backgroundColorArgb: Int, clearFirst: Boolean): Boolean {
        if (!frameData.isValid) return false
        val size = mediaSizes[id]
        val existing = mediaTextures[id]
        if (existing == null || size == null || size.first != frameData.textureWidth || size.second != frameData.textureHeight || clearFirst) {
            val replacement = backend.createMediaTexture(frameData.textureWidth, frameData.textureHeight, backgroundColorArgb)
            if (!backend.isValid(replacement)) return false
            existing?.let { backend.destroyReplacedMedia(id, it, replacement) }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaTextures[id] = replacement
            residentFullIds.add(id)
            mediaSizes[id] = frameData.textureWidth to frameData.textureHeight
            val mem = frameData.textureWidth.toLong() * frameData.textureHeight * 4L
            mediaBytes[id] = mem
            mediaBytesUsed += mem
        }
        val tex = mediaTextures[id] ?: return false
        backend.uploadMediaSubRect(tex, frameData)
        mediaLastUsed[id] = clockMs()
        return true
    }

    fun pruneMediaTextures(nowMs: Long) {
        val stale = mediaLastUsed.filter { nowMs - it.value > ObjectMediaPlayback.MAX_INACTIVE_MS }.keys
        for (id in stale) {
            mediaTextures.remove(id)?.let { backend.destroyPrunedMedia(id, it) }
            if (textures[id]?.let { backend.isPreviewMip(it) } != false) residentFullIds.remove(id)
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaSizes.remove(id)
            mediaLastUsed.remove(id)
        }
    }

    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, budgetBytes, usedThisFrame)) {
            textures.remove(victim)?.let { backend.destroyEvictedTexture(victim, it) }
            if (!mediaTextures.containsKey(victim)) residentFullIds.remove(victim)
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    fun destroy() {
        loadQueue.clear()
        for (t in textures.values) backend.destroyOnTeardown(t)
        textures.clear()
        residentFullIds.clear()
        lastUsed.clear()
        bytes.clear()
        usedThisFrame.clear()
        bytesUsed = 0L
        for (t in mediaTextures.values) backend.destroyOnTeardown(t)
        mediaTextures.clear()
        mediaSizes.clear()
        mediaBytes.clear()
        mediaLastUsed.clear()
        mediaBytesUsed = 0L
    }

    companion object {
        const val DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val DEFAULT_MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
    }
}
