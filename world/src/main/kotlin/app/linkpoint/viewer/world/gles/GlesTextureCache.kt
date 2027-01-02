package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureCompressionPressurePolicy
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import java.util.UUID

/**
 * VRAM-bounded LRU OpenGL ES texture cache mirroring [app.linkpoint.viewer.world.GpuTextures].
 *
 * Supports hardware block-compressed ASTC 4x4 and ETC2 mip chains (shared with Filament via
 * [SharedRenderResourcePool]), predictive preview mipmaps (with in-place full-resolution promotion),
 * dynamic media textures (dirty-rect sub-uploads via `glTexSubImage2D`), and ES 2.0 NPOT texture
 * parameter safety (`GL_CLAMP_TO_EDGE` + non-mipmapped filtering when required).
 */
class GlesTextureCache(
    private val fetcher: TextureFetcher,
    internal val isEs3: Boolean,
    internal val sharedPool: SharedRenderResourcePool? = null,
    maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
    val compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    internal val blockCompressor: TextureBlockCompressor? = NativeTextureCompressor.takeIf { it.isAvailable },
    private val uploadOverride: ((UUID, TextureData) -> GlesTexture)? = null,
    private val deleteOverride: ((Int) -> Unit)? = null,
    private val clockNs: () -> Long = System::nanoTime,
    internal val createMediaTextureIdOverride: ((width: Int, height: Int, backgroundColorArgb: Int) -> Int)? = null,
    private val uploadMediaSubRectOverride: ((GlesTexture, MediaFrame) -> Unit)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    val maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    private val uploadWithColorSpaceOverride: ((UUID, TextureData, TextureColorSpace, Boolean) -> GlesTexture)? = null,
    private val applyAnisotropyOverride: ((glId: Int, level: Float) -> Unit)? = null,
    internal val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    internal val allowGpuMipmapGeneration: Boolean = true,
    internal val compressedSrgbCaps: GlesCompressedSrgbCaps = GlesCompressedSrgbCaps.ALL_ASTC,
) {
    val maxTextureSize: Int =
        if (maxTextureSize > 0) {
            maxTextureSize.coerceAtLeast(TextureFetcher.MIN_PRELOAD_MIP_DIM)
        } else {
            DEFAULT_MAX_TEXTURE_SIZE
        }

    internal val maxTextureDimension: Int
        get() = fetcher.maxDimension.coerceAtLeast(1)

    /** Active tier media texture dimension cap (px), updated via [updateDeviceTier]. */
    @Volatile
    var maxMediaTextureDimension: Int = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
        private set

    val effectiveMediaMaxDimension: Int
        get() = minOf(maxMediaTextureDimension.coerceAtLeast(1), maxTextureSize)

    /** Update the active [DeviceTier] media texture ceiling on the GL render thread. */
    fun updateDeviceTier(tier: DeviceTier) {
        val previousCap = effectiveMediaMaxDimension
        maxMediaTextureDimension = RenderTierPolicy.forTier(tier).maxMediaTextureDimension
        if (effectiveMediaMaxDimension < previousCap) {
            coordinator.evictOversizedMediaTextures()
        }
    }
    internal val uploadPool = sharedPool?.textureStagingPool ?: NativeBufferPool(maxTotalRetainedBytes = 8L * 1024L * 1024L)
    private var preferCompactOpaqueRgb565: Boolean = false
    internal val useEs3StorageAndPbo: Boolean = isEs3 && glOps.supportsEs3StorageAndPbo
    internal val pboIds = IntArray(PBO_RING_SIZE)
    internal val pboCapacities = IntArray(PBO_RING_SIZE)
    internal var pboRingCursor: Int = 0

    /** Cumulative OpenGL ES 3.0 texture sub-image uploads staged through the PBO ring. */
    @Volatile
    var pboUploadCount: Long = 0L
        internal set

    /** Cumulative OpenGL ES 3.0 PBO staging failures that fell back to direct CPU uploads. */
    @Volatile
    var pboCpuFallbackCount: Long = 0L
        internal set
    internal val topDownGlIds = HashSet<Int>()
    private val srgbGlIds = HashSet<Int>()
    private val anisotropicEligibleGlIds = HashSet<Int>()
    private val widthByGlId = HashMap<Int, Int>()

    /** Whether the active GLES context supports `GL_EXT_texture_filter_anisotropic` (> 1.0x). */
    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    /** Active hardware anisotropic filtering level applied to repeating mipmapped textures (`>= 1.0f`). */
    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    /**
     * Update hardware anisotropic filtering on all resident repeating mipmapped textures when the
     * effective clamped level changes (matching Filament `Materials.setAnisotropy`), without
     * reloading textures or recreating the GL context.
     *
     * Returns `true` when the active anisotropy level changed.
     */
    fun setAnisotropy(requestedLevel: Float): Boolean {
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(requestedLevel, maxTextureAnisotropy)
        if (clamped == currentAnisotropy) return false
        currentAnisotropy = clamped
        if (!supportsAnisotropy || anisotropicEligibleGlIds.isEmpty()) return true
        val override = applyAnisotropyOverride
        if (override != null) {
            for (glId in anisotropicEligibleGlIds) {
                override(glId, clamped)
            }
            return true
        }
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        try {
            for (glId in anisotropicEligibleGlIds) {
                glOps.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    clamped,
                )
            }
        } finally {
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        return true
    }

    /**
     * Invoked immediately before [deleteGlTexture] is called for a live GL texture (preview-mip
     * promotion, LRU eviction, or media texture replacement/pruning) so passes holding cached
     * GL texture IDs can rebind or clear them before deletion.
     */
    var onBeforeDestroyTexture: ((textureId: UUID, oldGlId: Int, replacementGlId: Int?) -> Unit)? = null

    /**
     * Called on the GL thread for every successful asset texture upload or promotion, including
     * direct gets, prewarming and priority-queue drains outside the main scene draw-list pass.
     */
    var onAssetTextureUploaded: ((UUID) -> Unit)? = null

    init {
        val prevCap = fetcher.maxDimension
        fetcher.updateHardwareMaxDimension(this.maxTextureSize)
        if (compressionProfile.isEnabled && blockCompressor != null) {
            fetcher.configureCompression(compressionProfile, blockCompressor)
        } else {
            fetcher.configureCompression(TextureCompressionProfile.UNCOMPRESSED, null)
        }
        val effectiveCap = fetcher.maxDimension
        val _ = sharedPool?.purgeTexturesWhere {
            !supportsFormat(compressionProfile, it.pixelFormat, isEs3 = isEs3) ||
                maxOf(it.width, it.height) > this.maxTextureSize ||
                (effectiveCap < prevCap && (maxOf(it.width, it.height) > effectiveCap || it.targetMaxDimension > effectiveCap))
        }
        sharedPool?.textureStreamer?.updateFilamentPreparationConfig(
            preferCompactOpaqueRgb565 = preferCompactOpaqueRgb565,
            supportsSrgb8A8 = isEs3,
            supportsRgb565 = true,
            enabled = true,
        )
    }

    internal val textureFetcher: TextureFetcher
        get() = fetcher

    /**
     * Peek a lossless `RGBA8` level-0 pixel buffer for [id] from [sharedPool], falling back to
     * [SharedTextureEntry.currentFilamentPrepared] when `SharedTextureStreamer` stripped raw
     * `data.levels` after off-thread preparation. Lossy `RGB565` prepared buffers are rejected.
     */
    internal fun peekPooledRgba8Level0(id: UUID): GlesPooledRgba8Level0? {
        val entry = sharedPool?.peekTexture(id) ?: return null
        val data = entry.data
        if (data.pixelFormat != TexturePixelFormat.RGBA8 || data.width <= 0 || data.height <= 0) return null
        val expectedBytes = data.width.toLong() * data.height.toLong() * 4L
        val rawLevel0 = data.levels.firstOrNull()
        if (rawLevel0 != null && rawLevel0.size.toLong() == expectedBytes) {
            return GlesPooledRgba8Level0(
                rgba = rawLevel0,
                width = data.width,
                height = data.height,
                isTopDown = data.isTopDown,
            )
        }
        val preparedLevel0 = extractLosslessPreparedRgbaLevel0(data, entry.currentFilamentPrepared()) ?: return null
        return GlesPooledRgba8Level0(
            rgba = preparedLevel0,
            width = data.width,
            height = data.height,
            isTopDown = true,
        )
    }

    internal fun isUploadCompatible(
        data: TextureData,
        entry: SharedTextureEntry?,
        colorSpace: TextureColorSpace,
        allowCompactRgb565: Boolean,
    ): Boolean = backend.isUploadCompatible(data, entry, colorSpace, allowCompactRgb565)

    internal fun effectivePreparedColorSpace(
        data: TextureData,
        colorSpace: TextureColorSpace,
    ): TextureColorSpace = if (!isEs3 && colorSpace == TextureColorSpace.LINEAR && data.usage == TextureUsage.SRGB_COLOR) {
        TextureColorSpace.SRGB
    } else {
        colorSpace
    }

    internal fun supportsFormat(format: TexturePixelFormat): Boolean = supportsFormat(compressionProfile, format, isEs3 = isEs3)

    internal fun isCompressedSrgbSupported(format: TexturePixelFormat): Boolean = compressedSrgbCaps.isSrgbSupported(format, isEs3 = isEs3)

    internal fun isTopDownGlId(glId: Int): Boolean = glId != 0 && glId in topDownGlIds

    internal fun isSrgbGlId(glId: Int): Boolean = glId != 0 && glId in srgbGlIds

    internal fun widthOfGlId(glId: Int): Int? = if (glId != 0) widthByGlId[glId] else null

    internal fun trackUploadedTextureMetadata(uploaded: GlesTexture) {
        if (uploaded.glId == 0) return
        if (uploaded.width > 0) {
            widthByGlId[uploaded.glId] = uploaded.width
        }
        if (uploaded.isTopDown) {
            val _ = topDownGlIds.add(uploaded.glId)
        }
        if (uploaded.isSrgb) {
            val _ = srgbGlIds.add(uploaded.glId)
        }
        if (uploaded.isAnisotropicEligible) {
            val _ = anisotropicEligibleGlIds.add(uploaded.glId)
        }
    }

    private val backend = object : TextureCacheBackend<GlesTexture> {
        override fun isPreviewMip(texture: GlesTexture): Boolean = texture.isPreviewMip
        override fun targetMaxDimension(texture: GlesTexture): Int = texture.targetMaxDimension
        override fun hasAlpha(texture: GlesTexture): Boolean = texture.hasAlpha
        override fun supportsFormat(format: TexturePixelFormat): Boolean = supportsFormat(compressionProfile, format, isEs3 = isEs3)

        override fun isUploadCompatible(
            data: TextureData,
            entry: SharedTextureEntry?,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): Boolean {
            if (!supportsFormat(data.pixelFormat)) return false
            if (data.levels.isNotEmpty()) return true
            if (data.pixelFormat.isCompressed ||
                data.pixelFormat == TexturePixelFormat.RG8 ||
                data.usage.isTangentNormalMap
            ) {
                return false
            }
            val prepared = entry?.currentFilamentPrepared()
            val useRgb565 = shouldUseCompactRgb565(data, allowCompactRgb565, prepared)
            val effectiveColorSpace = effectivePreparedColorSpace(data, colorSpace)
            if (planPreparedUncompressedUpload(
                    data = data,
                    prepared = prepared,
                    useRgb565 = useRgb565,
                    maxTextureSize = maxTextureSize,
                    isEs3 = isEs3,
                    allowGpuMipmapGeneration = allowGpuMipmapGeneration,
                    colorSpace = effectiveColorSpace,
                ) != null
            ) {
                return true
            }
            return canFallbackToLosslessPreparedRgbaLevel0(
                data = data,
                prepared = prepared,
                useRgb565 = useRgb565,
            )
        }

        override fun isValid(texture: GlesTexture): Boolean = texture.glId != 0
        override fun estimateBytes(data: TextureData): Long = estimatedGlBytes(data)
        override fun estimateBytes(
            data: TextureData,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): Long = estimatedGlBytes(data, allowCompactRgb565)

        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): GlesTexture {
            val uploaded = uploadWithColorSpaceOverride?.invoke(id, data, TextureColorSpace.LINEAR, true)
                ?: uploadOverride?.invoke(id, data)
                ?: uploadTexture(
                    id = id,
                    d = data,
                    entry = entry,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = true,
                )
            trackUploadedTextureMetadata(uploaded)
            if (uploaded.glId != 0) onAssetTextureUploaded?.invoke(id)
            return uploaded
        }

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): GlesTexture {
            val uploaded = uploadWithColorSpaceOverride?.invoke(id, data, colorSpace, allowCompactRgb565)
                ?: uploadOverride?.invoke(id, data)
                ?: uploadTexture(
                    id = id,
                    d = data,
                    entry = entry,
                    colorSpace = colorSpace,
                    allowCompactRgb565 = allowCompactRgb565,
                )
            trackUploadedTextureMetadata(uploaded)
            if (uploaded.glId != 0) onAssetTextureUploaded?.invoke(id)
            return uploaded
        }

        override fun maxMediaDimension(): Int = effectiveMediaMaxDimension
        override fun supportsSrgbMedia(): Boolean = isEs3
        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GlesTexture = createGlMediaTexture(width, height, backgroundColorArgb, TextureColorSpace.LINEAR)

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
            colorSpace: TextureColorSpace,
        ): GlesTexture = createGlMediaTexture(width, height, backgroundColorArgb, colorSpace)

        override fun estimateMediaBytes(texture: GlesTexture, requestedWidth: Int, requestedHeight: Int): Long = texture.width.toLong() * texture.height.toLong() * 4L

        override fun mediaTextureExceedsCap(texture: GlesTexture): Boolean {
            val cap = effectiveMediaMaxDimension
            return texture.width > cap || texture.height > cap
        }

        override fun uploadMediaSubRect(texture: GlesTexture, frame: MediaFrame) {
            if (texture.glId == 0 || !mediaSubRectFitsTexture(texture.width, texture.height, frame)) {
                return
            }
            val subRectOverride = uploadMediaSubRectOverride
            if (subRectOverride != null) {
                subRectOverride(texture, frame)
                return
            }
            val _ = runCheckedTextureUpload(texture.glId) {
                glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                uploadSubImage2D(
                    level = 0,
                    xoffset = frame.dirtyX,
                    yoffset = frame.dirtyY,
                    width = frame.dirtyWidth,
                    height = frame.dirtyHeight,
                    format = GLES20.GL_RGBA,
                    type = GLES20.GL_UNSIGNED_BYTE,
                    sizeBytes = frame.rgba.size,
                    writePixels = { buf ->
                        val _ = buf.put(frame.rgba).flip()
                    },
                )
            }
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: GlesTexture, replacement: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, replacement.glId.takeIf { it != 0 })
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyReplacedMedia(id: UUID, oldTexture: GlesTexture, replacement: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, replacement.glId.takeIf { it != 0 })
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyPrunedMedia(id: UUID, oldTexture: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, null)
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyEvictedTexture(id: UUID, oldTexture: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, null)
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyOnTeardown(texture: GlesTexture) = deleteGlTexture(texture.glId)
    }

    internal val coordinator = SharedTextureCacheCoordinator(
        fetcher = fetcher,
        sharedPool = sharedPool,
        backend = backend,
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxUploadBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
        clockNs = clockNs,
        forceLinearColorSpace = !isEs3,
    )
    val uploadsDeferredThisFrame: Boolean
        get() = coordinator.uploadsDeferredThisFrame

    var budgetBytes: Long
        get() = coordinator.budgetBytes
        set(value) {
            coordinator.budgetBytes = value
        }

    /**
     * Lazy on-demand collector of texture UUIDs currently bound to active scene surfaces.
     * Invoked only when an upload exceeds [budgetBytes] or during a foreground [trimMemory] pass.
     */
    var collectActiveTextureIds: (() -> Set<UUID>)?
        get() = coordinator.collectActiveTextureIds
        set(value) {
            coordinator.collectActiveTextureIds = value
        }

    /**
     * Allocation-free scratch-set collector of texture UUIDs currently bound to active scene
     * surfaces. Takes precedence over [collectActiveTextureIds] when non-null.
     */
    var collectActiveTextureIdsInto: ((MutableSet<UUID>) -> Unit)?
        get() = coordinator.collectActiveTextureIdsInto
        set(value) {
            coordinator.collectActiveTextureIdsInto = value
        }

    /** Update GPU texture budget and immediately evict non-active textures on the GL render thread. */
    fun applyBudgetBytes(newBudgetBytes: Long) {
        coordinator.applyBudgetBytes(newBudgetBytes)
    }

    /** Enforce the current [budgetBytes] by immediately evicting non-active textures on the GL render thread. */
    fun enforceBudget() {
        coordinator.enforceBudget()
    }

    var whiteTextureId: Int = 0
        private set
    var transparentTextureId: Int = 0
        private set

    val textureBytesUsed: Long get() = coordinator.textureBytesUsed

    /** Total GPU bytes currently retained across active OpenGL ES 3.0 PBO staging slots. */
    val pboRingBytes: Long
        get() {
            var total = 0L
            for (i in pboIds.indices) {
                if (pboIds[i] != 0) {
                    total += pboCapacities[i].coerceAtLeast(0).toLong()
                }
            }
            return total
        }

    /** Thread-safe resident GPU bytes for [id], or `null` if not currently resident. */
    fun residentBytesForTexture(id: UUID): Long? = coordinator.residentBytesForTexture(id)
    val mediaTextureBytesUsed: Long get() = coordinator.mediaTextureBytesUsed
    val gpuTextureEvictions: Long get() = coordinator.gpuTextureEvictions
    val gpuTextureEvictedBytes: Long get() = coordinator.gpuTextureEvictedBytes
    val previewMipCount: Int get() = coordinator.previewMipCount
    val upgradedOnGpuCount: Int get() = coordinator.upgradedOnGpuCount

    internal val localUploadPoolPooledBytes: Long
        get() = if (sharedPool == null) uploadPool.pooledBytes else 0L

    internal val readyEventQueueSizeForTest: Int
        get() = coordinator.readyEventQueueSizeForTest

    internal val failedEventQueueSizeForTest: Int
        get() = coordinator.failedEventQueueSizeForTest

    fun trimMemory(
        tier: MemoryTrimTier,
        protectActiveFrame: Boolean = true,
    ) {
        coordinator.trimMemory(tier, protectActiveFrame = protectActiveFrame)
        if (tier.isAggressive || !protectActiveFrame) {
            destroyPbos()
        } else {
            releaseOversizedPbos()
        }
        if (tier.isAggressive && sharedPool == null) {
            uploadPool.clear()
        }
    }

    /** Evict inactive GPU textures on a region change while preserving active scene textures. */
    fun evictInactiveOnRegionChange() {
        coordinator.evictInactiveOnRegionChange()
        releaseOversizedPbos()
    }

    fun initFallbacks() {
        if (whiteTextureId == 0) {
            whiteTextureId = createSolidTexture(255, 255, 255, 255)
        }
        if (transparentTextureId == 0) {
            transparentTextureId = createSolidTexture(0, 0, 0, 0)
        }
    }

    fun beginFrame(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        preferCompactOpaqueRgb565 = budget?.preferCompactOpaqueRgb565 ?: false
        fetcher.compressionPressureElevated = SharedTextureCompressionPressurePolicy.isVramOrThermalPressureElevated(
            textureBytesUsed = textureBytesUsed,
            budgetBytes = budgetBytes,
            budget = budget,
        )
        sharedPool?.textureStreamer?.updateFilamentPreparationConfig(
            preferCompactOpaqueRgb565 = preferCompactOpaqueRgb565,
            supportsSrgb8A8 = isEs3,
            supportsRgb565 = true,
            enabled = true,
        )
        coordinator.beginFrameBudget(budget)
        sharedPool?.pumpAsyncStreams(fetcher)
    }

    /** Flush all cached asset textures on the GL thread while preserving active media textures. */
    fun flushCachedTextures() = coordinator.flushCachedTextures()

    /** Evict all resident GPU variants of [id] on the GL thread. */
    fun evictTexture(id: UUID): Boolean = coordinator.evictTexture(id)

    /** Evict all resident GPU allocations for synthetic Local Texture UUIDs on the GL thread. */
    fun evictLocalTextures(): Int = coordinator.evictLocalTextures()

    fun canAcceptForegroundUpload(): Boolean = coordinator.canAcceptForegroundUpload()

    fun enqueuePriority(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int = fetcher.maxDimension,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) {
        coordinator.enqueuePriorityLocal(
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
        sharedPool?.requestTextureAsync(
            fetcher = fetcher,
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            enqueueGpuUploadIfPooled = false,
            usage = usage,
            allowCompactRgb565 = allowCompactRgb565,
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
    ): Set<UUID> = coordinator.drainPriorityQueueAndCollectUploaded(maxItems, maxPriorityTier)

    /** Record a predictive preload hint on the GL render thread (normalized to LINEAR on ES 2.0). */
    fun recordPrefetchHint(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) = coordinator.recordHint(id, colorSpace, allowCompactRgb565, usage)

    /** Warm already-decoded predictive preview mipmaps onto GL strictly within spare preload budget. */
    fun warmReadyPrefetches(
        maxItems: Int = MAX_PRELOAD_UPLOADS_PER_FRAME,
        defaultColorSpace: TextureColorSpace = if (isEs3) TextureColorSpace.SRGB else TextureColorSpace.LINEAR,
    ): Int = coordinator.warmReadyPrefetches(maxItems, defaultColorSpace)

    fun peekResident(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): GlesTexture? = coordinator.peekResident(id, colorSpace, usage, allowCompactRgb565)

    /** True when this texture is already resident on GL at full resolution (not a preview mip). Thread-safe. */
    fun isResidentFull(id: UUID): Boolean = coordinator.isResidentFull(id)

    /** Thread-safe alpha lookup for a resident texture UUID, or `null` when not currently resident. */
    fun peekHasAlpha(id: UUID): Boolean? = coordinator.peekHasAlpha(id)

    fun isResidentFull(
        id: UUID,
        colorSpace: TextureColorSpace,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): Boolean = coordinator.isResidentFull(id, colorSpace, usage, allowCompactRgb565)

    /** Test helper for concurrent [isResidentFull] verification on JVM without an active GLES context. */
    internal fun markResidentFullForTest(id: UUID, resident: Boolean) = coordinator.markResidentFullForTest(id, resident)

    /** Record a predictive prefetch hint (normalized to [TextureColorSpace.LINEAR] on OpenGL ES 2.0). */
    fun recordPrefetchHint(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ) = coordinator.recordPrefetchHint(id, usageHint)

    fun warmPreviewMip(id: UUID): Boolean = coordinator.warmPreviewMip(id)

    fun warmPreviewMip(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ): Boolean = coordinator.warmPreviewMip(id, usageHint)

    fun get(
        id: UUID,
        highPriority: Boolean = false,
        targetMaxDimension: Int = fetcher.maxDimension,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ): GlesTexture? = coordinator.get(
        id = id,
        highPriority = highPriority,
        targetMaxDimension = targetMaxDimension,
        colorSpace = colorSpace,
        allowCompactRgb565 = allowCompactRgb565,
        usage = usage,
    )

    internal fun shouldUseCompactRgb565(
        d: TextureData,
        allowCompactRgb565: Boolean = true,
        prepared: PreparedFilamentTexture? = null,
    ): Boolean {
        if (!preferCompactOpaqueRgb565 ||
            !allowCompactRgb565 ||
            d.hasAlpha ||
            d.isPreviewMip ||
            d.isFullyTransparent ||
            d.pixelFormat != TexturePixelFormat.RGBA8 ||
            d.usage.isTangentNormalMap ||
            d.width <= 0 ||
            d.height <= 0
        ) {
            return false
        }
        if (d.levels.isNotEmpty()) {
            return d.levels[0].size == d.width * d.height * 4
        }
        if (prepared != null) {
            val expectedBytes = d.width * d.height * (if (prepared.isCompactedRgb565) 2 else 4)
            return prepared.levels.isNotEmpty() && prepared.levels[0].size == expectedBytes
        }
        return true
    }

    internal fun estimatedGlBytes(
        d: TextureData,
        allowCompactRgb565: Boolean = true,
    ): Long = if (shouldUseCompactRgb565(d, allowCompactRgb565)) {
        TextureEviction.gpuBytesRgb565(d)
    } else {
        TextureEviction.gpuBytes(d)
    }

    fun failed(id: UUID): Boolean = coordinator.failed(id)

    /**
     * Refresh the LRU position of [id] to the current frame when a surface unbinds it or leaves
     * the scene so newly unbound textures age out in least-recently-unbound order.
     */
    fun touch(id: UUID) {
        coordinator.touch(id)
    }

    /**
     * Return a resident media texture for [id] in [colorSpace] without triggering asset fetches or
     * priority queueing when no media frame has arrived yet. Refreshes media last-used timestamp
     * and LRU recency on hit.
     */
    fun getResidentMedia(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): GlesTexture? = coordinator.getResidentMedia(id, colorSpace)

    fun updateMediaFrame(
        id: UUID,
        frameData: MediaFrame,
        backgroundColorArgb: Int,
        clearFirst: Boolean,
    ): Boolean = coordinator.updateMediaFrame(id, frameData, backgroundColorArgb, clearFirst)

    fun pruneMediaTextures(nowMs: Long) = coordinator.pruneMediaTextures(nowMs)

    /** Returns `true` when a dynamic media texture for [id] is currently resident. */
    fun hasResidentMedia(id: UUID): Boolean = coordinator.hasResidentMedia(id)

    /** Evict only the dynamic media texture for [id] so static asset textures resume cleanly. */
    fun evictMedia(id: UUID): Boolean = coordinator.evictMedia(id)

    /** Force-evict all resident media textures on the GL thread (e.g. explicit cache clear or grid switch). */
    fun clearMediaTextures() = coordinator.pruneMediaTextures(nowMs = 0L, forceAll = true)

    internal fun deleteGlTexture(glId: Int) {
        if (glId != 0) {
            val _ = topDownGlIds.remove(glId)
            val _ = srgbGlIds.remove(glId)
            val _ = anisotropicEligibleGlIds.remove(glId)
            val _ = widthByGlId.remove(glId)
            val override = deleteOverride
            if (override != null) {
                override(glId)
            } else {
                glOps.glDeleteTexture(glId)
            }
        }
    }

    fun destroy() {
        onAssetTextureUploaded = null
        coordinator.destroy()
        deleteGlTexture(whiteTextureId)
        whiteTextureId = 0
        deleteGlTexture(transparentTextureId)
        transparentTextureId = 0
        destroyPbos()
        topDownGlIds.clear()
        srgbGlIds.clear()
        anisotropicEligibleGlIds.clear()
        widthByGlId.clear()
        if (sharedPool == null) uploadPool.clear()
    }

    /**
     * Detaches the [TextureFetcher] completion listener and resets CPU-side cache, callback, and
     * PBO tracking state after an EGL context loss without issuing OpenGL calls.
     */
    fun resetAfterContextLoss() {
        collectActiveTextureIds = null
        collectActiveTextureIdsInto = null
        onBeforeDestroyTexture = null
        onAssetTextureUploaded = null
        coordinator.resetAfterContextLoss()
        whiteTextureId = 0
        transparentTextureId = 0
        pboIds.fill(0)
        pboCapacities.fill(0)
        pboRingCursor = 0
        topDownGlIds.clear()
        srgbGlIds.clear()
        anisotropicEligibleGlIds.clear()
        widthByGlId.clear()
        if (sharedPool == null) uploadPool.clear()
    }

    companion object {
        internal const val DEFAULT_MAX_TEXTURE_SIZE = 2048
        private const val MAX_UPLOADS_PER_FRAME = 6
        private const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        private const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
        internal const val MAX_GL_ERROR_DRAIN_COUNT = 8
        internal const val PBO_RING_SIZE: Int = 4
        internal const val PBO_RETAIN_THRESHOLD_BYTES: Int = 256 * 1024
        internal const val GL_REPEAT_ENUM: Int = 0x2901
        internal const val GL_CLAMP_TO_EDGE_ENUM: Int = 0x812F

        internal fun isPowerOfTwo(v: Int): Boolean = GlesTextureUploadPlanner.isPowerOfTwo(v)

        internal fun supportsFormat(
            profile: TextureCompressionProfile,
            format: TexturePixelFormat,
            isEs3: Boolean = false,
        ): Boolean = GlesTextureUploadPlanner.supportsFormat(profile, format, isEs3)

        /**
         * Extract a lossless top-down `RGBA8` level-0 buffer from [prepared], or `null` if
         * [prepared] is absent, compacted to lossy `RGB565`, or has mismatched dimensions.
         */
        internal fun extractLosslessPreparedRgbaLevel0(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
        ): ByteArray? = GlesTextureUploadPlanner.extractLosslessPreparedRgbaLevel0(data, prepared)

        /**
         * Whether a stripped pool entry holding lossless top-down `RGBA8` prepared level-0 pixels
         * can satisfy an `RGB565` upload via level-0 conversion instead of re-decoding.
         */
        internal fun canFallbackToLosslessPreparedRgbaLevel0(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
            useRgb565: Boolean,
        ): Boolean = GlesTextureUploadPlanner.canFallbackToLosslessPreparedRgbaLevel0(data, prepared, useRgb565)

        /**
         * Plan direct upload of an off-thread prepared top-down uncompressed texture (`RGBA8` or
         * `RGB565`), either as a pre-built multi-level sRGB mip chain (no `glGenerateMipmap`) or as
         * a single prepared level-0 buffer (with optional `glGenerateMipmap`).
         */
        internal fun planPreparedUncompressedUpload(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
            useRgb565: Boolean,
            maxTextureSize: Int,
            isEs3: Boolean,
            allowGpuMipmapGeneration: Boolean = true,
            colorSpace: TextureColorSpace = TextureColorSpace.SRGB,
        ): GlesPreparedUploadPlan? = GlesTextureUploadPlanner.planPreparedUncompressedUpload(
            data = data,
            prepared = prepared,
            useRgb565 = useRgb565,
            maxTextureSize = maxTextureSize,
            isEs3 = isEs3,
            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
            colorSpace = colorSpace,
        )

        /**
         * Plan upload of a raw uncompressed texture (`RGBA8` or `RGB565`), selecting hardware
         * `GL_SRGB8_ALPHA8`, a CPU-built sRGB mip chain (no `glGenerateMipmap`), or single-level
         * upload with optional GPU mipmap generation.
         */
        internal fun planRawUncompressedUpload(
            uploadWidth: Int,
            uploadHeight: Int,
            useRgb565: Boolean,
            isEs3: Boolean,
            allowGpuMipmapGeneration: Boolean = true,
            colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        ): GlesRawUploadPlan? = GlesTextureUploadPlanner.planRawUncompressedUpload(
            uploadWidth = uploadWidth,
            uploadHeight = uploadHeight,
            useRgb565 = useRgb565,
            isEs3 = isEs3,
            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
            colorSpace = colorSpace,
        )

        /**
         * Plan direct upload of a pre-renormalized tangent-space normal mip chain (`RG8` or `RGBA8`).
         * Returns `null` if [data] uses `RG8` on an OpenGL ES 2.0 context or has malformed mip buffers.
         */
        internal fun planNormalMipChainUpload(
            data: TextureData,
            maxTextureSize: Int,
            isEs3: Boolean,
        ): GlesNormalMipUploadPlan? = GlesTextureUploadPlanner.planNormalMipChainUpload(data, maxTextureSize, isEs3)

        internal fun fullMipLevelCount(width: Int, height: Int): Int = GlesTextureUploadPlanner.fullMipLevelCount(width, height)

        /**
         * Plan GLES compressed texture upload parameters.
         */
        internal fun planCompressedUpload(
            width: Int,
            height: Int,
            availableLevels: Int,
            isEs3: Boolean,
            maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
        ): GlesCompressedUploadPlan? = GlesTextureUploadPlanner.planCompressedUpload(
            width = width,
            height = height,
            availableLevels = availableLevels,
            isEs3 = isEs3,
            maxTextureSize = maxTextureSize,
        )
    }
}
