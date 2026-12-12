package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/** The uploaded texture plus its decoded width (the spot-projector pass needs the width for `PROJECTOR_LOD` = log2(width) — design §6, E-3 material pass, session 246; the fetcher releases decoded pixels after upload, so the width is remembered here). */
class GpuTexture(
    val texture: Texture,
    val hasAlpha: Boolean,
    val width: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
)

/**
 * Turns fetched, decoded textures into Filament textures (with their mip chains) on first use.
 *
 * GPU memory is bounded (design §6, session 231): every uploaded texture is accounted by its
 * exact mip-chain bytes ([TextureEviction.gpuBytes]) and, on upload, least-recently-used
 * textures not used this frame are evicted until the projected total is within
 * [TextureEviction.DEFAULT_BUDGET_BYTES]. Without this the map below grew without bound —
 * the android-kotlin stress run's unbounded GPU texture memory. A texture used this frame is
 * never evicted; a single texture larger than the whole budget is still admitted.
 *
 * Media textures (design §6, Phase 5 playback) live apart: their ids are viewer-local
 * (`LLMediaEntry::getMediaID`), never asset ids, so the fetcher can never resolve them —
 * before this registry a media face sat in "still downloading" forever. A media texture is
 * registered on the first frame, filled with the background colour (the viewer's
 * `updateMediaImage` clear), and updated dirty-rect by dirty-rect; it is pruned after
 * 30 s idle (the viewer's `MAX_INACTIVE_TIME`). Media textures are not LRU-evicted with
 * the asset textures — the impl registry bounds them instead — and they carry no mip
 * chain (levels = 1, like the viewer's per-update recreated texture).
 */
class GpuTextures(
    private val engine: Engine,
    private val fetcher: TextureFetcher,
    private val sharedPool: SharedRenderResourcePool? = null,
    blockCompressor: TextureBlockCompressor? = NativeTextureCompressor.takeIf { it.isAvailable },
) {
    /** Hardware-supported compressed texture target pair probed once from Filament at startup. */
    val compressionProfile: TextureCompressionProfile = probeCompressionProfile(engine)

    init {
        if (compressionProfile.isEnabled && blockCompressor != null) {
            fetcher.configureCompression(compressionProfile, blockCompressor)
        }
    }
    private val textures = HashMap<UUID, GpuTexture>()
    private val residentFullIds = ConcurrentHashMap.newKeySet<UUID>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private val uploadStagingPool = sharedPool?.textureStagingPool ?: NativeBufferPool(
        minSlabBytes = 4 * 1024,
        maxRetainedSlabBytes = 4 * 1024 * 1024,
        maxTotalRetainedBytes = 12L * 1024L * 1024L,
    )
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
    )
    private val loadQueue = PriorityTextureLoadQueue()

    /** True when at least one already-decoded texture was deferred by the per-frame count/byte budget. */
    val uploadsDeferredThisFrame: Boolean
        get() = uploadBudget.deferredThisFrame

    /** Configurable GPU texture VRAM cap in bytes (updated live from Settings -> VRAM Budget). */
    @Volatile var budgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES

    /**
     * Invoked immediately before [engine.destroyTexture] is called for a live texture (preview-mip
     * promotion, LRU eviction, or media texture replacement/pruning). Consumers MUST rebind any
     * `MaterialInstance` sampler currently referencing `oldTexture` to `replacement` (or a safe
     * placeholder texture) before this callback returns so Filament's `FMaterialInstance::commit()`
     * never encounters a destroyed texture handle.
     */
    var onBeforeDestroyTexture: ((textureId: UUID, oldTexture: Texture, replacement: Texture?) -> Unit)? = null

    /** Media textures, by viewer-local media id (design §6, Phase 5 playback). */
    private val mediaTextures = HashMap<UUID, GpuTexture>()
    private val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    private val mediaBytes = HashMap<UUID, Long>()
    private val mediaLastUsed = HashMap<UUID, Long>()
    private var mediaBytesUsed = 0L

    /** Exact GPU bytes currently held (sum of the uploaded mip chains). */
    val textureBytesUsed: Long get() = bytesUsed

    /** Exact GPU bytes currently held by media textures (no mip chains). */
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed

    /** Total textures promoted in-place from a predictive preview mipmap to full resolution on the GPU. */
    var upgradedOnGpuCount: Int = 0
        private set

    /** Called once per frame so a burst of arrivals does not stall one frame. */
    fun beginFrame(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        if (budget != null) {
            uploadBudget.beginFrame(
                timeBudgetNs = budget.uploadTimeBudgetNs,
                maxUploads = budget.maxUploadsPerFrame,
                maxPreloadUploads = budget.maxPreloadUploadsPerFrame,
                maxBytes = budget.maxUploadBytesPerFrame,
            )
        } else {
            uploadBudget.beginFrame()
        }
        usedThisFrame.clear()
        frame++
        sharedPool?.pumpAsyncStreams(fetcher, prepareTopDownSlab = true)
    }

    /** Enqueue a needed texture into the deduplicated distance/priority load queue and async streamer. */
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
            prepareTopDownSlab = true,
            enqueueGpuUploadIfPooled = false,
        )
    }

    /** Drain highest-priority ready textures within this frame's count, byte, and ns time budget. */
    fun drainPriorityQueue(maxItems: Int = MAX_UPLOADS_PER_FRAME): Int = drainPriorityQueueAndCollectUploaded(maxItems).size

    /**
     * Drain decoded visible textures from the shared async stream queue and local load queue into
     * GPU memory before issuing draw calls, returning all newly uploaded/promoted texture IDs.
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
                shouldContinue = { !uploadBudget.deferredThisFrame && (uploadBudget.uploadsThisFrame == 0 || uploadBudget.canUpload(0L)) },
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
                shouldContinue = { !uploadBudget.deferredThisFrame && (uploadBudget.uploadsThisFrame == 0 || uploadBudget.canUpload(0L)) },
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

    /** Warm already-decoded predictive preview mipmaps onto the GPU strictly within spare preload budget. */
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
            val upgraded = promoteFromPreview(id, existing, entry.data, entry)
            if (upgraded === existing && uploadBudget.deferredThisFrame) {
                sharedPool?.textureStreamer?.requeueReadyForGpu(req)
                return false
            }
            return upgraded !== existing
        }
        val b = TextureEviction.gpuBytes(entry.data)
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
        val uploaded = upload(id, entry.data, entry)
        textures[id] = uploaded
        if (!uploaded.isPreviewMip) residentFullIds.add(id)
        lastUsed[id] = frame
        usedThisFrame += id
        bytes[id] = b
        bytesUsed += b
        return true
    }

    /** Inspect an already-uploaded GPU texture without triggering a fetch or upload. */
    fun peekResident(id: UUID): GpuTexture? = mediaTextures[id] ?: textures[id]

    /** True when this texture is already resident on the GPU at full resolution (not a preview mip). Thread-safe. */
    fun isResidentFull(id: UUID): Boolean = residentFullIds.contains(id)

    /** Test helper for concurrent [isResidentFull] verification on JVM without a native Filament Engine. */
    internal fun markResidentFullForTest(id: UUID, resident: Boolean) {
        if (resident) residentFullIds.add(id) else residentFullIds.remove(id)
    }

    /**
     * Proactively upload an already-decoded predictive preview mipmap onto the GPU when spare
     * per-frame count & byte upload budget remains, so the texture is ready before viewport entry.
     */
    fun warmPreviewMip(id: UUID): Boolean {
        if (mediaTextures.containsKey(id) || textures.containsKey(id)) return false
        val pooled = sharedPool?.peekTexture(id)
        val mip = pooled?.data ?: fetcher.peekMip(id) ?: return false
        val b = TextureEviction.gpuBytes(mip)
        if (!uploadBudget.canPreload(b)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        val entry = pooled ?: if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, mip) else null
        val uploaded = upload(id, mip, entry)
        textures[id] = uploaded
        if (!uploaded.isPreviewMip) residentFullIds.add(id)
        lastUsed[id] = frame
        bytes[id] = b
        bytesUsed += b
        if (pooled == null) {
            if (mip.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        }
        return true
    }

    /**
     * The uploaded texture, or null while downloading/decoding or failed.
     *
     * When a predictive low-res preview mipmap is available (either pre-uploaded or decoded in
     * [TextureFetcher]), returns it immediately while triggering/completing full-resolution
     * promotion in place so avatars and world objects never flash gray before sharpening.
     */
    fun get(
        id: UUID,
        highPriority: Boolean = false,
        targetMaxDimension: Int = fetcher.maxDimension,
    ): GpuTexture? {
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
                return promoteFromPreview(id, existing, pooledFull.data, pooledFull)
            }
            // Preview mip is resident: ensure full-resolution decode is running and promote in place once ready.
            if (targetMaxDimension < fetcher.maxDimension && !highPriority) {
                fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
            } else {
                fetcher.request(id, highPriority = highPriority)
            }
            val fullData = fetcher.peek(id)
            if (fullData != null) {
                val entry = if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, fullData) else null
                val upgraded = promoteFromPreview(id, existing, fullData, entry)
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
                    val fullBytes = TextureEviction.gpuBytes(fullData)
                    if (!uploadBudget.canUpload(fullBytes)) {
                        uploadBudget.markDeferred()
                        return null
                    }
                    uploadBudget.recordUpload(fullBytes)
                    evictFor(fullBytes)
                    val entry = if (sharedPool.isBackendSwapPinned) sharedPool.putTexture(id, fullData) else null
                    return upload(id, fullData, entry).also {
                        textures[id] = it
                        if (!it.isPreviewMip) residentFullIds.add(id)
                        lastUsed[id] = frame
                        usedThisFrame += id
                        bytes[id] = fullBytes
                        bytesUsed += fullBytes
                        fetcher.release(id)
                    }
                }
            }
            val b = TextureEviction.gpuBytes(data)
            if (!uploadBudget.canUpload(b)) {
                uploadBudget.markDeferred()
                return null
            }
            uploadBudget.recordUpload(b)
            evictFor(b)
            return upload(id, data, pooled).also {
                textures[id] = it
                if (!it.isPreviewMip) residentFullIds.add(id)
                lastUsed[id] = frame
                usedThisFrame += id
                bytes[id] = b
                bytesUsed += b
            }
        }

        val queued = when {
            highPriority -> fetcher.requestAvatarProgressive(id)
            targetMaxDimension < fetcher.maxDimension -> fetcher.requestForDistance(id, targetMaxDimension, highPriority = false)
            else -> fetcher.request(id, highPriority = false)
        }
        if (!queued) return null
        val data = fetcher.peek(id) ?: fetcher.peekMip(id) ?: return null
        val b = TextureEviction.gpuBytes(data)
        if (!uploadBudget.canUpload(b)) {
            uploadBudget.markDeferred()
            return null
        }
        uploadBudget.recordUpload(b)
        evictFor(b)
        val entry = if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, data) else null
        return upload(id, data, entry).also {
            textures[id] = it
            if (!it.isPreviewMip) residentFullIds.add(id)
            lastUsed[id] = frame
            usedThisFrame += id
            bytes[id] = b
            bytesUsed += b
            if (data.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        }
    }

    private fun promoteFromPreview(
        id: UUID,
        existing: GpuTexture,
        fullData: TextureData,
        entry: SharedTextureEntry?,
    ): GpuTexture {
        val newBytes = TextureEviction.gpuBytes(fullData)
        if (!uploadBudget.canUpload(newBytes)) {
            uploadBudget.markDeferred()
            return existing
        }
        uploadBudget.recordUpload(newBytes)
        val oldBytes = bytes[id] ?: 0L
        evictFor((newBytes - oldBytes).coerceAtLeast(0L))
        val upgraded = upload(id, fullData, entry)
        onBeforeDestroyTexture?.invoke(id, existing.texture, upgraded.texture)
        engine.destroyTexture(existing.texture)
        textures[id] = upgraded
        if (!upgraded.isPreviewMip) residentFullIds.add(id)
        bytes[id] = newBytes
        bytesUsed = (bytesUsed - oldBytes + newBytes).coerceAtLeast(0L)
        upgradedOnGpuCount++
        return upgraded
    }

    fun failed(id: UUID): Boolean = fetcher.failure(id) != null

    /**
     * Upload one decoded media frame into its texture (design §6, Phase 5
     * playback; the viewer's `doMediaTexUpdate`, `llviewermedia.cpp:3107`).
     * The texture is (re)created — filled with [backgroundColorArgb], the
     * viewer's `updateMediaImage` clear — when there is none yet, when the
     * frame's size changed, or when [clearFirst] is set (plugin change);
     * otherwise only the frame's dirty rect is uploaded, via Filament's
     * sub-rect `setImage`. Returns false when the frame is invalid. Unlike
     * the viewer, the trunk does NOT recreate the GL texture on every update
     * (the viewer does so only to dodge a Windows/Nvidia GL blocking quirk).
     * The dirty rect's V orientation is passed through unchanged — whether
     * dirtyY counts from the top is not pinned at cf58687 and a device run
     * must confirm which edge is up.
     */
    fun updateMediaFrame(id: UUID, frame: MediaFrame, backgroundColorArgb: Int, clearFirst: Boolean): Boolean {
        if (!frame.isValid) return false
        val size = mediaSizes[id]
        val existing = mediaTextures[id]
        if (existing == null || size == null || size.first != frame.textureWidth || size.second != frame.textureHeight || clearFirst) {
            val replacement = createMediaTexture(frame.textureWidth, frame.textureHeight, backgroundColorArgb)
            existing?.let {
                onBeforeDestroyTexture?.invoke(id, it.texture, replacement.texture)
                engine.destroyTexture(it.texture)
            }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaTextures[id] = replacement
            residentFullIds.add(id)
            mediaSizes[id] = frame.textureWidth to frame.textureHeight
            mediaBytes[id] = frame.textureWidth.toLong() * frame.textureHeight * 4
            mediaBytesUsed += mediaBytes[id] ?: 0L
        }
        val tex = mediaTextures[id] ?: return false
        val buf = ByteBuffer.allocateDirect(frame.rgba.size).order(ByteOrder.nativeOrder()).put(frame.rgba).also { it.flip() }
        tex.texture.uploadImage(
            engine, 0, frame.dirtyX, frame.dirtyY, frame.dirtyWidth, frame.dirtyHeight,
            buf, Texture.Format.RGBA, Texture.Type.UBYTE,
        )
        mediaLastUsed[id] = System.currentTimeMillis()
        return true
    }

    private fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GpuTexture {
        val t = Texture.Builder().width(width).height(height).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
        val r = (backgroundColorArgb shr 16) and 0xFF
        val g = (backgroundColorArgb shr 8) and 0xFF
        val b = backgroundColorArgb and 0xFF
        val a = (backgroundColorArgb ushr 24) and 0xFF
        val pixels = ByteArray(width * height * 4)
        var i = 0
        while (i < pixels.size) {
            pixels[i] = r.toByte()
            pixels[i + 1] = g.toByte()
            pixels[i + 2] = b.toByte()
            pixels[i + 3] = a.toByte()
            i += 4
        }
        val buf = ByteBuffer.allocateDirect(pixels.size).order(ByteOrder.nativeOrder()).put(pixels).also { it.flip() }
        t.uploadImage(engine, 0, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
        return GpuTexture(t, true, width)
    }

    /** Drop media textures idle longer than [ObjectMediaPlayback.MAX_INACTIVE_MS] (the viewer's 30 s rule). */
    fun pruneMediaTextures(nowMs: Long) {
        val stale = mediaLastUsed.filter { nowMs - it.value > ObjectMediaPlayback.MAX_INACTIVE_MS }.keys
        for (id in stale) {
            mediaTextures.remove(id)?.let {
                onBeforeDestroyTexture?.invoke(id, it.texture, null)
                engine.destroyTexture(it.texture)
            }
            if (textures[id]?.isPreviewMip != false) residentFullIds.remove(id)
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaSizes.remove(id)
            mediaLastUsed.remove(id)
        }
    }

    /** Evict least-recently-used textures not used this frame until admitting [incomingBytes] fits. */
    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, budgetBytes, usedThisFrame)) {
            textures.remove(victim)?.let {
                onBeforeDestroyTexture?.invoke(victim, it.texture, null)
                engine.destroyTexture(it.texture)
            }
            if (!mediaTextures.containsKey(victim)) residentFullIds.remove(victim)
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    private fun upload(id: UUID, d: TextureData, @Suppress("UNUSED_PARAMETER") entry: SharedTextureEntry?): GpuTexture {
        val compressedType = filamentCompressedType(d.pixelFormat)
        val t = if (compressedType != null && d.levels.isNotEmpty()) {
            val levels = d.levels.size.coerceAtLeast(1)
            val internalFormat = filamentInternalFormat(d.pixelFormat)
            val tex = Texture.Builder()
                .width(d.width)
                .height(d.height)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(internalFormat)
                .usage(Texture.Usage.DEFAULT)
                .build(engine)
            // Compressed levels are pre-generated top-down on background decode workers.
            // Upload every mip level directly and skip generateMipmaps (unsupported on compressed formats).
            for (level in 0 until levels) {
                val descriptor = createCompressedLevelDescriptor(d.levels[level], compressedType, uploadStagingPool)
                try {
                    tex.setImage(engine, level, descriptor)
                } catch (err: Throwable) {
                    uploadStagingPool.release(descriptor.storage as? ByteBuffer)
                    throw err
                }
            }
            tex
        } else {
            val levels = maxOf(d.levels.size, d.expectedGpuMipLevels()).coerceAtLeast(1)
            val usage = if (levels > 1) {
                Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE
            } else {
                Texture.Usage.DEFAULT
            }
            val tex = Texture.Builder().width(d.width).height(d.height).levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8)
                .usage(usage)
                .build(engine)
            // Upload level 0 top-row-first (TextureOps stores rows bottom-up for legacy GL, while
            // Filament shaders compile with flipUV:true and expect top-row-first Texture.setImage data).
            // Borrow a direct staging slab from textureStagingPool and return it strictly inside
            // Filament's PixelBufferDescriptor completion callback once the render thread finishes reading.
            // Generate mipmaps on the GPU (Filament 1.53.4 JNI native buffer overflow avoidance).
            val descriptor = createTopDownPixelBufferDescriptor(d, uploadStagingPool)
            try {
                tex.setImage(engine, 0, descriptor)
            } catch (err: Throwable) {
                uploadStagingPool.release(descriptor.storage as? ByteBuffer)
                throw err
            }
            if (levels > 1) tex.generateMipmaps(engine)
            tex
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GpuTexture(t, d.hasAlpha, d.width, d.isFullyTransparent, isPreviewMip = d.isPreviewMip)
    }

    fun destroy() {
        loadQueue.clear()
        for (t in textures.values) engine.destroyTexture(t.texture)
        textures.clear()
        residentFullIds.clear()
        lastUsed.clear()
        bytes.clear()
        usedThisFrame.clear()
        bytesUsed = 0L
        for (t in mediaTextures.values) engine.destroyTexture(t.texture)
        mediaTextures.clear()
        mediaSizes.clear()
        mediaBytes.clear()
        mediaLastUsed.clear()
        mediaBytesUsed = 0L
        if (sharedPool == null) uploadStagingPool.clear()
    }

    companion object {
        private const val MAX_UPLOADS_PER_FRAME = 8
        private const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        private const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L

        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

        /**
         * Select the highest-priority supported hardware compressed texture pair:
         * 1. `RGBA_ASTC_4x4` for both opaque and alpha textures (1.0 B/px, 4x VRAM savings).
         * 2. `ETC2_RGB8` (0.5 B/px) for opaque + `ETC2_EAC_RGBA8` (1.0 B/px) for alpha textures.
         * 3. `RGBA8` uncompressed fallback.
         */
        internal fun selectCompressionProfile(
            isSupported: (Texture.InternalFormat) -> Boolean,
        ): TextureCompressionProfile {
            if (isSupported(Texture.InternalFormat.RGBA_ASTC_4x4)) {
                return TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ASTC_4X4,
                    alphaFormat = TexturePixelFormat.ASTC_4X4,
                )
            }
            val hasEtc2Rgba = isSupported(Texture.InternalFormat.ETC2_EAC_RGBA8)
            val hasEtc2Rgb = isSupported(Texture.InternalFormat.ETC2_RGB8)
            val opaque = when {
                hasEtc2Rgb -> TexturePixelFormat.ETC2_RGB8
                hasEtc2Rgba -> TexturePixelFormat.ETC2_EAC_RGBA8
                else -> TexturePixelFormat.RGBA8
            }
            val alpha = if (hasEtc2Rgba) TexturePixelFormat.ETC2_EAC_RGBA8 else TexturePixelFormat.RGBA8
            return TextureCompressionProfile(opaqueFormat = opaque, alphaFormat = alpha)
        }

        /** Probe Filament's supported compressed texture formats once at startup (safe on JVM tests). */
        internal fun probeCompressionProfile(engine: Engine): TextureCompressionProfile = selectCompressionProfile { format ->
            runCatching { Texture.isTextureFormatSupported(engine, format) }.getOrDefault(false)
        }

        internal fun filamentInternalFormat(format: TexturePixelFormat): Texture.InternalFormat = when (format) {
            TexturePixelFormat.ASTC_4X4 -> Texture.InternalFormat.RGBA_ASTC_4x4
            TexturePixelFormat.ETC2_EAC_RGBA8 -> Texture.InternalFormat.ETC2_EAC_RGBA8
            TexturePixelFormat.ETC2_RGB8 -> Texture.InternalFormat.ETC2_RGB8
            TexturePixelFormat.RGBA8 -> Texture.InternalFormat.RGBA8
        }

        internal fun filamentCompressedType(format: TexturePixelFormat): Texture.CompressedType? = when (format) {
            TexturePixelFormat.ASTC_4X4 -> Texture.CompressedType.RGBA_ASTC_4x4
            TexturePixelFormat.ETC2_EAC_RGBA8 -> Texture.CompressedType.ETC2_EAC_RGBA8
            TexturePixelFormat.ETC2_RGB8 -> Texture.CompressedType.ETC2_RGB8
            TexturePixelFormat.RGBA8 -> null
        }

        /**
         * Build a Filament `PixelBufferDescriptor` backed by a direct staging slab containing one
         * pre-compressed mip level. The slab is recycled strictly inside the completion callback.
         */
        internal fun createCompressedLevelDescriptor(
            levelBytes: ByteArray,
            compressedType: Texture.CompressedType,
            stagingPool: NativeBufferPool,
        ) = run {
            val buf = stagingPool.acquire(levelBytes.size)
            val _ = buf.put(levelBytes)
            val _ = buf.flip()
            compressedPixelBufferDescriptor(
                buffer = buf,
                compressedType = compressedType,
                compressedSizeInBytes = levelBytes.size,
                callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                callback = Runnable { stagingPool.release(buf) },
            )
        }

        /**
         * Build a Filament `PixelBufferDescriptor` backed by a direct top-down RGBA8 slab
         * borrowed from [stagingPool]. The slab is recycled strictly inside the descriptor's
         * completion callback once Filament's render thread finishes uploading level 0.
         */
        internal fun createTopDownPixelBufferDescriptor(
            d: TextureData,
            stagingPool: NativeBufferPool,
        ) = run {
            val buf = SharedTextureStreamer.createFilamentTopDownLevel0Buffer(d, stagingPool)
            pixelBufferDescriptor(
                buffer = buf,
                format = Texture.Format.RGBA,
                type = Texture.Type.UBYTE,
                callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                callback = Runnable { stagingPool.release(buf) },
            )
        }
    }
}
