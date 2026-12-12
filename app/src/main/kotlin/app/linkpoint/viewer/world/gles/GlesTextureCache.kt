package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.TextureUploadBudget
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Uploaded OpenGL ES 2D texture handle and metadata. */
internal class GlesTexture(
    val glId: Int,
    val hasAlpha: Boolean,
    val width: Int,
    val height: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
)

/**
 * VRAM-bounded LRU OpenGL ES texture cache mirroring [app.linkpoint.viewer.world.GpuTextures].
 *
 * Supports predictive preview mipmaps (with in-place full-resolution promotion), dynamic
 * media textures (dirty-rect sub-uploads via `glTexSubImage2D`), and ES 2.0 NPOT texture
 * parameter safety (`GL_CLAMP_TO_EDGE` + non-mipmapped filtering when required).
 */
internal class GlesTextureCache(
    private val fetcher: TextureFetcher,
    private val isEs3: Boolean,
    private val sharedPool: SharedRenderResourcePool? = null,
) {
    private val textures = HashMap<UUID, GlesTexture>()
    private val residentFullIds = ConcurrentHashMap.newKeySet<UUID>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private val uploadPool = sharedPool?.textureStagingPool ?: NativeBufferPool(maxTotalRetainedBytes = 8L * 1024L * 1024L)
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
    )
    private val loadQueue = PriorityTextureLoadQueue()
    private var preferCompactOpaqueRgb565: Boolean = false

    init {
        fetcher.configureCompression(TextureCompressionProfile.UNCOMPRESSED, null)
    }

    val uploadsDeferredThisFrame: Boolean
        get() = uploadBudget.deferredThisFrame

    @Volatile var budgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES

    private val mediaTextures = HashMap<UUID, GlesTexture>()
    private val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    private val mediaBytes = HashMap<UUID, Long>()
    private val mediaLastUsed = HashMap<UUID, Long>()
    private var mediaBytesUsed = 0L

    var whiteTextureId: Int = 0
        private set
    var transparentTextureId: Int = 0
        private set

    val textureBytesUsed: Long get() = bytesUsed
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed
    val previewMipCount: Int get() = textures.values.count { it.isPreviewMip }
    var upgradedOnGpuCount: Int = 0
        private set

    fun initFallbacks() {
        if (whiteTextureId == 0) {
            whiteTextureId = createSolidTexture(255, 255, 255, 255)
        }
        if (transparentTextureId == 0) {
            transparentTextureId = createSolidTexture(0, 0, 0, 0)
        }
    }

    fun beginFrame(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        if (budget != null) {
            preferCompactOpaqueRgb565 = budget.preferCompactOpaqueRgb565
            uploadBudget.beginFrame(
                timeBudgetNs = budget.uploadTimeBudgetNs,
                maxUploads = budget.maxUploadsPerFrame,
                maxPreloadUploads = budget.maxPreloadUploadsPerFrame,
                maxBytes = budget.maxUploadBytesPerFrame,
            )
        } else {
            preferCompactOpaqueRgb565 = false
            uploadBudget.beginFrame()
        }
        usedThisFrame.clear()
        frame++
        sharedPool?.pumpAsyncStreams(fetcher, prepareTopDownSlab = false)
    }

    fun canAcceptForegroundUpload(): Boolean = !uploadBudget.deferredThisFrame && (uploadBudget.uploadsThisFrame == 0 || uploadBudget.canUpload(0L))

    fun enqueuePriority(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int = fetcher.maxDimension,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
    ) {
        loadQueue.enqueue(id, priorityTier, distanceSq, targetMaxDimension, highPriority)
        sharedPool?.requestTextureAsync(
            fetcher = fetcher,
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            prepareTopDownSlab = false,
            enqueueGpuUploadIfPooled = false,
        )
    }

    fun drainPriorityQueue(maxItems: Int = MAX_UPLOADS_PER_FRAME): Int = drainPriorityQueueAndCollectUploaded(maxItems).size

    /**
     * Drain ready decoded visible textures from the shared async streamer and local priority queue
     * into GL textures before issuing draw calls, returning newly uploaded/upgraded UUIDs.
     */
    fun drainPriorityQueueAndCollectUploaded(
        maxItems: Int = MAX_UPLOADS_PER_FRAME,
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
                    val uploaded = tryUploadSharedEntry(req, entry)
                    if (uploaded) {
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
                    if (res != null && (prev == null || res !== prev)) {
                        uploadedIds.add(req.id)
                    }
                    !uploadBudget.deferredThisFrame
                },
            )
        }
        return uploadedIds
    }

    /** Warm already-decoded predictive preview mipmaps onto GL strictly within spare preload budget. */
    fun warmReadyPrefetches(maxItems: Int = MAX_PRELOAD_UPLOADS_PER_FRAME): Int {
        if (maxItems <= 0) return 0
        val streamer = sharedPool?.textureStreamer ?: return 0
        return streamer.drainReadyForGpu(
            maxItems = maxItems,
            maxPriorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
            shouldContinue = { uploadBudget.canPreload(0L) },
            consumer = { req, entry ->
                tryUploadSharedEntry(req, entry)
                uploadBudget.canPreload(0L)
            },
        )
    }

    private fun tryUploadSharedEntry(req: PriorityTextureLoadQueue.Request, entry: SharedTextureEntry): Boolean {
        val id = req.id
        if (mediaTextures.containsKey(id)) return false
        val isPrefetchTier = req.priorityTier >= PriorityTextureLoadQueue.TIER_PREVIEW_MIP
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!existing.isPreviewMip || entry.data.isPreviewMip) return false
            val upgraded = promoteFromPreview(id, existing, entry.data)
            if (upgraded === existing && uploadBudget.deferredThisFrame) {
                sharedPool?.textureStreamer?.requeueReadyForGpu(req)
                return false
            }
            return upgraded !== existing
        }
        val b = estimatedGlBytes(entry.data)
        val allowed = if (isPrefetchTier) {
            uploadBudget.canPreload(b)
        } else {
            uploadBudget.canUpload(b)
        }
        if (!allowed) {
            if (!isPrefetchTier) uploadBudget.markDeferred()
            sharedPool?.textureStreamer?.requeueReadyForGpu(req)
            return false
        }
        uploadBudget.recordUpload(b)
        evictFor(b)
        val uploaded = upload(id, entry.data)
        if (uploaded.glId == 0) return false
        textures[id] = uploaded
        if (!uploaded.isPreviewMip) residentFullIds.add(id)
        lastUsed[id] = frame
        usedThisFrame += id
        bytes[id] = b
        bytesUsed += b
        return true
    }

    fun peekResident(id: UUID): GlesTexture? = mediaTextures[id] ?: textures[id]

    /** True when this texture is already resident on GL at full resolution (not a preview mip). Thread-safe. */
    fun isResidentFull(id: UUID): Boolean = residentFullIds.contains(id)

    /** Test helper for concurrent [isResidentFull] verification on JVM without an active GLES context. */
    internal fun markResidentFullForTest(id: UUID, resident: Boolean) {
        if (resident) residentFullIds.add(id) else residentFullIds.remove(id)
    }

    fun warmPreviewMip(id: UUID): Boolean {
        if (mediaTextures.containsKey(id) || textures.containsKey(id)) return false
        val pooled = sharedPool?.peekTexture(id)
        val mip = pooled?.data ?: fetcher.peekMip(id) ?: return false
        val b = TextureEviction.gpuBytes(mip)
        if (!uploadBudget.canPreload(b)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        val uploaded = upload(id, mip)
        if (uploaded.glId == 0) return false
        textures[id] = uploaded
        if (!uploaded.isPreviewMip) residentFullIds.add(id)
        lastUsed[id] = frame
        bytes[id] = b
        bytesUsed += b
        if (pooled == null) {
            if (sharedPool?.isBackendSwapPinned == true) {
                sharedPool.putTexture(id, mip)
            }
            if (mip.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        }
        return true
    }

    fun get(
        id: UUID,
        highPriority: Boolean = false,
        targetMaxDimension: Int = fetcher.maxDimension,
    ): GlesTexture? {
        mediaTextures[id]?.let {
            mediaLastUsed[id] = System.currentTimeMillis()
            return it
        }
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!existing.isPreviewMip) return existing
            val pooledFull = sharedPool?.peekTexture(id)?.takeUnless { it.data.isPreviewMip }
            if (pooledFull != null) {
                return promoteFromPreview(id, existing, pooledFull.data)
            }
            if (targetMaxDimension < fetcher.maxDimension && !highPriority) {
                fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
            } else {
                fetcher.request(id, highPriority = highPriority)
            }
            val fullData = fetcher.peek(id)
            if (fullData != null) {
                if (sharedPool?.isBackendSwapPinned == true) {
                    sharedPool.putTexture(id, fullData)
                }
                val upgraded = promoteFromPreview(id, existing, fullData)
                if (upgraded !== existing) fetcher.release(id)
                return upgraded
            }
            return existing
        }

        val pooled = sharedPool?.getTexture(id)
        if (pooled != null) {
            val data = pooled.data
            if (data.isPreviewMip) {
                if (highPriority) {
                    fetcher.requestAvatarProgressive(id)
                } else {
                    fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
                }
                val fullData = fetcher.peek(id)
                if (fullData != null) {
                    val fullBytes = estimatedGlBytes(fullData)
                    if (!uploadBudget.canUpload(fullBytes)) {
                        uploadBudget.markDeferred()
                        return null
                    }
                    uploadBudget.recordUpload(fullBytes)
                    evictFor(fullBytes)
                    val uploadedFull = upload(id, fullData)
                    if (uploadedFull.glId != 0) {
                        if (sharedPool.isBackendSwapPinned) {
                            sharedPool.putTexture(id, fullData)
                        }
                        textures[id] = uploadedFull
                        if (!uploadedFull.isPreviewMip) residentFullIds.add(id)
                        lastUsed[id] = frame
                        usedThisFrame += id
                        bytes[id] = fullBytes
                        bytesUsed += fullBytes
                        fetcher.release(id)
                        return uploadedFull
                    }
                }
            }
            val b = estimatedGlBytes(data)
            if (!uploadBudget.canUpload(b)) {
                uploadBudget.markDeferred()
                return null
            }
            uploadBudget.recordUpload(b)
            evictFor(b)
            val uploaded = upload(id, data)
            if (uploaded.glId == 0) return null
            textures[id] = uploaded
            if (!uploaded.isPreviewMip) residentFullIds.add(id)
            lastUsed[id] = frame
            usedThisFrame += id
            bytes[id] = b
            bytesUsed += b
            return uploaded
        }

        val queued = when {
            highPriority -> fetcher.requestAvatarProgressive(id)
            targetMaxDimension < fetcher.maxDimension -> fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
            else -> fetcher.request(id, highPriority = false)
        }
        if (!queued) return null
        val data = fetcher.peek(id) ?: fetcher.peekMip(id) ?: return null
        val b = estimatedGlBytes(data)
        if (!uploadBudget.canUpload(b)) {
            uploadBudget.markDeferred()
            return null
        }
        uploadBudget.recordUpload(b)
        evictFor(b)
        val uploaded = upload(id, data)
        if (uploaded.glId == 0) return null
        if (sharedPool?.isBackendSwapPinned == true) {
            sharedPool.putTexture(id, data)
        }
        textures[id] = uploaded
        if (!uploaded.isPreviewMip) residentFullIds.add(id)
        lastUsed[id] = frame
        usedThisFrame += id
        bytes[id] = b
        bytesUsed += b
        if (data.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        return uploaded
    }

    private fun shouldUseCompactRgb565(d: TextureData): Boolean = preferCompactOpaqueRgb565 && !d.hasAlpha && !d.isPreviewMip && !d.isFullyTransparent &&
        d.width > 0 && d.height > 0 && d.levels[0].size == d.width * d.height * 4

    private fun estimatedGlBytes(d: TextureData): Long {
        val full = TextureEviction.gpuBytes(d)
        return if (shouldUseCompactRgb565(d)) (full / 2L).coerceAtLeast(1L) else full
    }

    private fun promoteFromPreview(id: UUID, existing: GlesTexture, fullData: TextureData): GlesTexture {
        val newBytes = estimatedGlBytes(fullData)
        if (!uploadBudget.canUpload(newBytes)) {
            uploadBudget.markDeferred()
            return existing
        }
        uploadBudget.recordUpload(newBytes)
        val oldBytes = bytes[id] ?: 0L
        evictFor((newBytes - oldBytes).coerceAtLeast(0L))
        val upgraded = upload(id, fullData)
        if (upgraded.glId == 0) return existing
        deleteGlTexture(existing.glId)
        textures[id] = upgraded
        if (!upgraded.isPreviewMip) residentFullIds.add(id)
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
            val replacement = createMediaTexture(frameData.textureWidth, frameData.textureHeight, backgroundColorArgb)
            if (replacement.glId == 0) return false
            existing?.let { deleteGlTexture(it.glId) }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaTextures[id] = replacement
            residentFullIds.add(id)
            mediaSizes[id] = frameData.textureWidth to frameData.textureHeight
            val mem = frameData.textureWidth.toLong() * frameData.textureHeight * 4L
            mediaBytes[id] = mem
            mediaBytesUsed += mem
        }
        val tex = mediaTextures[id] ?: return false
        uploadPool.withScratch(frameData.rgba.size) { buf ->
            buf.put(frameData.rgba).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex.glId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                frameData.dirtyX,
                frameData.dirtyY,
                frameData.dirtyWidth,
                frameData.dirtyHeight,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        mediaLastUsed[id] = System.currentTimeMillis()
        return true
    }

    fun pruneMediaTextures(nowMs: Long) {
        val stale = mediaLastUsed.filter { nowMs - it.value > ObjectMediaPlayback.MAX_INACTIVE_MS }.keys
        for (id in stale) {
            mediaTextures.remove(id)?.let { deleteGlTexture(it.glId) }
            if (textures[id]?.isPreviewMip != false) residentFullIds.remove(id)
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaSizes.remove(id)
            mediaLastUsed.remove(id)
        }
    }

    private fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GlesTexture {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return GlesTexture(0, true, width, height)
        val r = ((backgroundColorArgb shr 16) and 0xFF).toByte()
        val g = ((backgroundColorArgb shr 8) and 0xFF).toByte()
        val b = (backgroundColorArgb and 0xFF).toByte()
        val a = ((backgroundColorArgb ushr 24) and 0xFF).toByte()
        val pixels = ByteArray(width * height * 4)
        var i = 0
        while (i < pixels.size) {
            pixels[i] = r
            pixels[i + 1] = g
            pixels[i + 2] = b
            pixels[i + 3] = a
            i += 4
        }
        uploadPool.withScratch(pixels.size) { buf ->
            buf.put(pixels).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        }
        return GlesTexture(texId, hasAlpha = true, width = width, height = height)
    }

    private fun upload(id: UUID, d: TextureData): GlesTexture {
        if (d.pixelFormat.isCompressed || d.levels.isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        // TextureOps stores rows bottom-up for legacy GL, matching OpenGL ES's bottom-left (0,0) UV origin.
        val base = d.levels[0]
        val pot = isPowerOfTwo(d.width) && isPowerOfTwo(d.height)
        val canMipmap = (isEs3 || pot) && d.width > 1 && d.height > 1
        val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val useRgb565 = shouldUseCompactRgb565(d)
        val payload = if (useRgb565) TextureOps.packRgb565(base, d.width * d.height) else base

        uploadPool.withScratch(payload.size) { buf ->
            buf.put(payload).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (useRgb565) 2 else 1)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                if (useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA,
                d.width,
                d.height,
                0,
                if (useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA,
                if (useRgb565) GLES20.GL_UNSIGNED_SHORT_5_6_5 else GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
            if (useRgb565) {
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            }
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            if (canMipmap) {
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            } else {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            }
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = d.width,
            height = d.height,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
        )
    }

    private fun createSolidTexture(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        uploadPool.withScratch(4) { buf ->
            buf.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte()).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        }
        return texId
    }

    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, budgetBytes, usedThisFrame)) {
            textures.remove(victim)?.let { deleteGlTexture(it.glId) }
            if (!mediaTextures.containsKey(victim)) residentFullIds.remove(victim)
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    private fun deleteGlTexture(glId: Int) {
        if (glId != 0) GLES20.glDeleteTextures(1, intArrayOf(glId), 0)
    }

    fun destroy() {
        loadQueue.clear()
        for (t in textures.values) deleteGlTexture(t.glId)
        textures.clear()
        residentFullIds.clear()
        lastUsed.clear()
        bytes.clear()
        usedThisFrame.clear()
        bytesUsed = 0L
        for (t in mediaTextures.values) deleteGlTexture(t.glId)
        mediaTextures.clear()
        mediaSizes.clear()
        mediaBytes.clear()
        mediaLastUsed.clear()
        mediaBytesUsed = 0L
        deleteGlTexture(whiteTextureId)
        whiteTextureId = 0
        deleteGlTexture(transparentTextureId)
        transparentTextureId = 0
        if (sharedPool == null) uploadPool.clear()
    }

    private companion object {
        const val MAX_UPLOADS_PER_FRAME = 6
        const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
        fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0
    }
}
