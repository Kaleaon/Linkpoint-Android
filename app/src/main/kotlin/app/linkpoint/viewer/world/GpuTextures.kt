package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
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
) {
    private val uploadStagingPool =
        sharedPool?.textureStagingPool ?: NativeBufferPool(
            minSlabBytes = 4 * 1024,
            maxRetainedSlabBytes = 4 * 1024 * 1024,
            maxTotalRetainedBytes = 12L * 1024L * 1024L,
        )

    /**
     * Invoked immediately before [engine.destroyTexture] is called for a live texture (preview-mip
     * promotion, LRU eviction, or media texture replacement/pruning). Consumers MUST rebind any
     * `MaterialInstance` sampler currently referencing `oldTexture` to `replacement` (or a safe
     * placeholder texture) before this callback returns so Filament's `FMaterialInstance::commit()`
     * never encounters a destroyed texture handle.
     */
    var onBeforeDestroyTexture: ((textureId: UUID, oldTexture: Texture, replacement: Texture?) -> Unit)? = null

    private val backend = object : TextureCacheBackend<GpuTexture> {
        override fun isPreviewMip(texture: GpuTexture): Boolean = texture.isPreviewMip
        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)
        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): GpuTexture = uploadTexture(id, data, entry)
        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GpuTexture = createFilamentMediaTexture(width, height, backgroundColorArgb)

        override fun uploadMediaSubRect(texture: GpuTexture, frame: MediaFrame) {
            val buf = ByteBuffer.allocateDirect(frame.rgba.size).order(ByteOrder.nativeOrder()).put(frame.rgba).also { it.flip() }
            texture.texture.uploadImage(engine, 0, frame.dirtyX, frame.dirtyY, frame.dirtyWidth, frame.dirtyHeight, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: GpuTexture, replacement: GpuTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.texture, replacement.texture)
            engine.destroyTexture(oldTexture.texture)
        }

        override fun destroyReplacedMedia(id: UUID, oldTexture: GpuTexture, replacement: GpuTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.texture, replacement.texture)
            engine.destroyTexture(oldTexture.texture)
        }

        override fun destroyPrunedMedia(id: UUID, oldTexture: GpuTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.texture, null)
            engine.destroyTexture(oldTexture.texture)
        }

        override fun destroyEvictedTexture(id: UUID, oldTexture: GpuTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.texture, null)
            engine.destroyTexture(oldTexture.texture)
        }

        override fun destroyOnTeardown(texture: GpuTexture) {
            engine.destroyTexture(texture.texture)
        }
    }

    private val coordinator = SharedTextureCacheCoordinator(
        fetcher = fetcher,
        sharedPool = sharedPool,
        backend = backend,
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxUploadBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
    )

    /** True when at least one already-decoded texture was deferred by the per-frame count/byte budget. */
    val uploadsDeferredThisFrame: Boolean
        get() = coordinator.uploadsDeferredThisFrame

    /** Configurable GPU texture VRAM cap in bytes (updated live from Settings -> VRAM Budget). */
    var budgetBytes: Long
        get() = coordinator.budgetBytes
        set(value) {
            coordinator.budgetBytes = value
        }

    /** Exact GPU bytes currently held (sum of the uploaded mip chains). */
    val textureBytesUsed: Long get() = coordinator.textureBytesUsed

    /** Exact GPU bytes currently held by media textures (no mip chains). */
    val mediaTextureBytesUsed: Long get() = coordinator.mediaTextureBytesUsed

    /** Total textures promoted in-place from a predictive preview mipmap to full resolution on the GPU. */
    val upgradedOnGpuCount: Int get() = coordinator.upgradedOnGpuCount

    /** Called once per frame so a burst of arrivals does not stall one frame. */
    fun beginFrame(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        coordinator.beginFrameBudget(budget)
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
        coordinator.enqueuePriorityLocal(id, priorityTier, distanceSq, targetMaxDimension, highPriority)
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
    ): Set<UUID> = coordinator.drainPriorityQueueAndCollectUploaded(maxItems, maxPriorityTier)

    /** Warm already-decoded predictive preview mipmaps onto the GPU strictly within spare preload budget. */
    fun warmReadyPrefetches(maxItems: Int = MAX_PRELOAD_UPLOADS_PER_FRAME): Int = coordinator.warmReadyPrefetches(maxItems)

    /** Inspect an already-uploaded GPU texture without triggering a fetch or upload. */
    fun peekResident(id: UUID): GpuTexture? = coordinator.peekResident(id)

    /** True when this texture is already resident on the GPU at full resolution (not a preview mip). Thread-safe. */
    fun isResidentFull(id: UUID): Boolean = coordinator.isResidentFull(id)

    /** Test helper for concurrent [isResidentFull] verification on JVM without a native Filament Engine. */
    internal fun markResidentFullForTest(
        id: UUID,
        resident: Boolean,
    ) = coordinator.markResidentFullForTest(id, resident)

    /**
     * Proactively upload an already-decoded predictive preview mipmap onto the GPU when spare
     * per-frame count & byte upload budget remains, so the texture is ready before viewport entry.
     */
    fun warmPreviewMip(id: UUID): Boolean = coordinator.warmPreviewMip(id)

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
    ): GpuTexture? = coordinator.get(id, highPriority, targetMaxDimension)

    fun failed(id: UUID): Boolean = coordinator.failed(id)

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
    fun updateMediaFrame(
        id: UUID,
        frame: MediaFrame,
        backgroundColorArgb: Int,
        clearFirst: Boolean,
    ): Boolean = coordinator.updateMediaFrame(id, frame, backgroundColorArgb, clearFirst)

    private fun createFilamentMediaTexture(
        width: Int,
        height: Int,
        backgroundColorArgb: Int,
    ): GpuTexture {
        val t =
            Texture
                .Builder()
                .width(width)
                .height(height)
                .levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .build(engine)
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
        val buf =
            ByteBuffer
                .allocateDirect(pixels.size)
                .order(ByteOrder.nativeOrder())
                .put(pixels)
                .also { it.flip() }
        t.uploadImage(engine, 0, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
        return GpuTexture(t, true, width)
    }

    /** Drop media textures idle longer than [ObjectMediaPlayback.MAX_INACTIVE_MS] (the viewer's 30 s rule). */
    fun pruneMediaTextures(nowMs: Long) = coordinator.pruneMediaTextures(nowMs)

    private fun uploadTexture(
        id: UUID,
        d: TextureData,
        @Suppress("UNUSED_PARAMETER") entry: SharedTextureEntry?,
    ): GpuTexture {
        val levels = maxOf(d.levels.size, d.expectedGpuMipLevels()).coerceAtLeast(1)
        val usage =
            if (levels > 1) {
                Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE
            } else {
                Texture.Usage.DEFAULT
            }
        val t =
            Texture
                .Builder()
                .width(d.width)
                .height(d.height)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .usage(usage)
                .build(engine)
        // Upload level 0 top-row-first (TextureOps stores rows bottom-up for legacy GL, while
        // Filament shaders compile with flipUV:true and expect top-row-first Texture.setImage data).
        // Borrow a direct staging slab from textureStagingPool and return it strictly inside
        // Filament's PixelBufferDescriptor completion callback once the render thread finishes reading.
        // Generate mipmaps on the GPU (Filament 1.53.4 JNI native buffer overflow avoidance).
        val descriptor = createTopDownPixelBufferDescriptor(d, uploadStagingPool)
        try {
            t.setImage(engine, 0, descriptor)
        } catch (err: Throwable) {
            uploadStagingPool.release(descriptor.storage as? ByteBuffer)
            throw err
        }
        if (levels > 1) t.generateMipmaps(engine)
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GpuTexture(t, d.hasAlpha, d.width, d.isFullyTransparent, isPreviewMip = d.isPreviewMip)
    }

    fun destroy() {
        coordinator.destroy()
        if (sharedPool == null) uploadStagingPool.clear()
    }

    companion object {
        private const val MAX_UPLOADS_PER_FRAME = 8
        private const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        private const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L

        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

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
