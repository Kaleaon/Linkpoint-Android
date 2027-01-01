package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

internal val TERRAIN_DETAIL_COLOR_SPACE: TextureColorSpace = TextureColorSpace.SRGB
internal val TERRAIN_PBR_DATA_COLOR_SPACE: TextureColorSpace = TextureColorSpace.LINEAR
internal const val TERRAIN_LEGACY_ROUGHNESS: Float = 0.9f
internal const val TERRAIN_LEGACY_METALLIC: Float = 0.0f
internal const val TERRAIN_PBR_ARRAY_DIMENSION: Int = RenderTierPolicy.STANDARD_TERRAIN_PBR_ARRAY_DIMENSION
internal const val TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED: Int = RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION
internal const val TERRAIN_PBR_SLICE_CACHE_MAX_ENTRIES: Int = RenderTierPolicy.STANDARD_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES
internal const val TERRAIN_PBR_SLICE_CACHE_MAX_ENTRIES_CONSTRAINED: Int =
    RenderTierPolicy.CONSTRAINED_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES
internal const val TERRAIN_PBR_STAGING_MAX_SLAB_BYTES: Int = 1 * 1024 * 1024
internal const val TERRAIN_PBR_STAGING_MAX_TOTAL_BYTES: Long = 4L * 1024L * 1024L
internal const val TERRAIN_PBR_STAGING_MAX_SLAB_BYTES_CONSTRAINED: Int =
    TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED * TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED * 4
internal const val TERRAIN_PBR_STAGING_MAX_TOTAL_BYTES_CONSTRAINED: Long =
    TERRAIN_PBR_STAGING_MAX_SLAB_BYTES_CONSTRAINED.toLong() * 4L
private val TERRAIN_DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

/**
 * Resolve effective terrain PBR enablement by gating the user PBR setting against the active
 * adaptive budget's [allowSecondaryMaterialMaps] flag (false under `BudgetTier.CONSERVE`),
 * Battery Saver, thermal throttling (including `ThermalHeadroomTier.PRE_THROTTLE`), and GPU
 * overload.
 */
internal fun resolveTerrainPbrEnabled(
    pbrMaterialsEnabled: Boolean,
    allowSecondaryMaterialMaps: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean = false,
    gpuOverloaded: Boolean = false,
): Boolean = pbrMaterialsEnabled &&
    allowSecondaryMaterialMaps &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    !gpuOverloaded

/**
 * Resolve effective OpenGL ES terrain triplanar shading enablement by gating ES3 + offscreen
 * post-processing + `BudgetTier.FULL` + `GraphicsPreset.HIGH`+ against Battery Saver, thermal
 * throttling (including `ThermalHeadroomTier.PRE_THROTTLE`), GPU overload, and the active
 * [DeviceTier]'s [RenderTierPolicy.allowHeavyPostAndAa] policy.
 */
internal fun resolveGlesTerrainTriplanarEnabled(
    es3Pipeline: Boolean,
    allowOffscreenPostProcessing: Boolean,
    batterySaverEnabled: Boolean,
    budgetTier: AdaptiveFrameGovernor.BudgetTier,
    preset: GraphicsPreset,
    deviceTier: DeviceTier,
    thermalThrottling: Boolean = false,
    gpuOverloaded: Boolean = false,
    terrainTriplanarRequested: Boolean = preset.level >= GraphicsPreset.HIGH.level,
): Boolean = es3Pipeline &&
    allowOffscreenPostProcessing &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    !gpuOverloaded &&
    RenderTierPolicy.forTier(deviceTier).allowHeavyPostAndAa &&
    budgetTier == AdaptiveFrameGovernor.BudgetTier.FULL &&
    terrainTriplanarRequested

internal fun resolveTerrainPbrArrayDimension(
    deviceTier: DeviceTier,
    maxTextureDimension: Int,
): Int {
    val tierDim = RenderTierPolicy.forTier(deviceTier).terrainPbrArrayDimension
    return if (maxTextureDimension <= TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED) {
        minOf(tierDim, TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED)
    } else {
        tierDim
    }
}

internal fun resolveTerrainPbrSliceCacheMaxEntries(
    deviceTier: DeviceTier,
): Int = RenderTierPolicy.forTier(deviceTier).maxTerrainPbrSliceCacheEntries

internal fun resolveTerrainPbrStagingLimits(
    deviceTier: DeviceTier,
): Pair<Int, Long> = when (deviceTier) {
    DeviceTier.CONSTRAINED ->
        TERRAIN_PBR_STAGING_MAX_SLAB_BYTES_CONSTRAINED to TERRAIN_PBR_STAGING_MAX_TOTAL_BYTES_CONSTRAINED

    DeviceTier.STANDARD,
    DeviceTier.HIGH_END,
    -> TERRAIN_PBR_STAGING_MAX_SLAB_BYTES to TERRAIN_PBR_STAGING_MAX_TOTAL_BYTES
}

internal fun createTerrainPbrStagingPool(
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): NativeBufferPool {
    val (maxSlabBytes, maxTotalBytes) = resolveTerrainPbrStagingLimits(deviceTier)
    return NativeBufferPool(
        minSlabBytes = NativeBufferPool.DEFAULT_MIN_SLAB_BYTES,
        maxRetainedSlabBytes = maxSlabBytes,
        maxTotalRetainedBytes = maxTotalBytes,
    )
}

internal const val TERRAIN_SECONDARY_TRIM_COOLDOWN_NS: Long = 30L * 1_000_000_000L

/**
 * Bounded, wraparound-safe suppression window activated by [MemoryTrimTier.NORMAL] so active
 * frames do not immediately re-upload secondary terrain PBR arrays (`normalArrayTex`,
 * `mrArrayTex`, `emissiveArrayTex`). Cleared on region change, runtime [DeviceTier] upgrade,
 * [MemoryTrimTier.AGGRESSIVE] teardown, or when [durationNanos] elapses.
 */
internal class TerrainSecondaryTrimCooldown(
    private val durationNanos: Long = TERRAIN_SECONDARY_TRIM_COOLDOWN_NS,
) {
    private var active: Boolean = false
    private var suppressUntilNanos: Long = 0L

    val isActive: Boolean
        get() = active

    fun activate(nowNanos: Long) {
        if (durationNanos <= 0L) {
            active = false
            return
        }
        active = true
        suppressUntilNanos = nowNanos + durationNanos
    }

    fun clear() {
        active = false
        suppressUntilNanos = 0L
    }

    fun isSuppressed(nowNanos: Long): Boolean {
        if (!active) return false
        if (nowNanos - suppressUntilNanos >= 0L) {
            active = false
            return false
        }
        return true
    }
}

internal data class DetachedTerrainArrays<T : Any>(
    val detail: T?,
    val normal: T?,
    val mr: T?,
    val emissive: T?,
)

/**
 * Coordinates lazy creation, callback-released [NativeBufferPool] staging uploads, batched
 * `generateMipmaps` calls (for uncompressed arrays), per-mip compressed uploads (for ASTC/ETC2
 * arrays), and teardown for Filament's 2D-array terrain detail (sRGB), normal (linear),
 * metallic-roughness + occlusion (linear), and emissive (sRGB) textures.
 */
internal class TerrainPbrArrayUploader<T : Any>(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    private val supportsRgba8Mipmaps: Boolean,
    private val supportsSrgb8A8Mipmaps: Boolean = supportsRgba8Mipmaps,
    internal val stagingPool: NativeBufferPool = createTerrainPbrStagingPool(),
    val formatProfile: TerrainPbrArrayFormatProfile = TerrainPbrArrayFormatProfile.uncompressed(),
    private val createTexture: (dim: Int, mipPlan: GpuTextures.Companion.UncompressedMipPlan) -> T,
    private val createSrgbTexture: (dim: Int, mipPlan: GpuTextures.Companion.UncompressedMipPlan) -> T = createTexture,
    private val createCompressedTexture: (
        (
            dim: Int,
            levels: Int,
            format: TexturePixelFormat,
            srgb: Boolean,
            srgbHardwareDecode: Boolean,
        ) -> T
    )? = null,
    private val bindTexture: (paramName: String, texture: T) -> Unit,
    private val uploadSlice: (
        texture: T,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
        callbackExecutor: Executor,
        callback: Runnable,
    ) -> Unit,
    private val uploadCompressedSlice: (
        (
            texture: T,
            layer: Int,
            level: Int,
            width: Int,
            height: Int,
            buffer: ByteBuffer,
            format: TexturePixelFormat,
            srgb: Boolean,
            srgbHardwareDecode: Boolean,
            sizeInBytes: Int,
            callbackExecutor: Executor,
            callback: Runnable,
        ) -> Unit
    )? = null,
    private val generateMipmaps: (texture: T) -> Unit,
    private val destroyTexture: (texture: T) -> Unit,
) {
    var dim: Int = dim
        private set

    var mipPlan: GpuTextures.Companion.UncompressedMipPlan =
        resolveTerrainPbrArrayMipPlan(dim = dim, supportsRgba8Mipmaps = supportsRgba8Mipmaps)
        private set

    var srgbMipPlan: GpuTextures.Companion.UncompressedMipPlan =
        resolveTerrainPbrArrayMipPlan(dim = dim, supportsRgba8Mipmaps = supportsSrgb8A8Mipmaps)
        private set

    private var srgbArrayBytes: Long = computeChannelArrayBytes(dim, formatProfile.srgbFormat, srgbMipPlan)
    private var normalArrayBytes: Long = computeChannelArrayBytes(dim, formatProfile.normalFormat, mipPlan)
    private var mrArrayBytes: Long = computeChannelArrayBytes(dim, formatProfile.mrFormat, mipPlan)

    private fun computeChannelArrayBytes(
        dimension: Int,
        format: TexturePixelFormat,
        uncompressedPlan: GpuTextures.Companion.UncompressedMipPlan,
    ): Long {
        val levels = if (format.isCompressed) resolveTerrainPbrArrayMipLevels(dimension) else uncompressedPlan.levels
        return computeTerrainPbrArrayTextureBytes(dim = dimension, levels = levels, format = format)
    }

    var detailArrayTex: T? = null
        private set
    var normalArrayTex: T? = null
        private set
    var mrArrayTex: T? = null
        private set
    var emissiveArrayTex: T? = null
        private set

    /**
     * Exact GPU byte total for all currently allocated 4-layer terrain PBR texture arrays
     * accounting for each channel's active format (ASTC 4x4, ETC2 EAC RGBA8, or RGBA8/SRGB8_A8)
     * and mip count. Zero-allocation; returns `0L` for detached/destroyed arrays.
     */
    val estimatedGpuBytes: Long
        get() {
            var total = 0L
            if (isAllocated(detailArrayTex)) total += srgbArrayBytes
            if (isAllocated(normalArrayTex)) total += normalArrayBytes
            if (isAllocated(mrArrayTex)) total += mrArrayBytes
            if (isAllocated(emissiveArrayTex)) total += srgbArrayBytes
            return total
        }

    private fun isAllocated(tex: T?): Boolean = tex != null && tex != 0

    private var detailArrayDirty = false
    private var normalArrayDirty = false
    private var mrArrayDirty = false
    private var emissiveArrayDirty = false
    private val mrRgbSlices = arrayOfNulls<ByteArray>(4)
    private val occAlphaSlices = arrayOfNulls<ByteArray>(4)

    val mrRgbSliceCount: Int get() = mrRgbSlices.count { it != null }
    val occAlphaSliceCount: Int get() = occAlphaSlices.count { it != null }

    fun hasMrRgbSlice(slot: Int): Boolean = formatProfile.mrFormat.isCompressed || (slot in 0..3 && mrRgbSlices[slot]?.size == dim * dim * 4)

    fun hasOccAlphaSlice(slot: Int): Boolean = !formatProfile.mrFormat.isCompressed && slot in 0..3 && occAlphaSlices[slot]?.size == dim * dim * 4

    fun updateDimension(newDim: Int) {
        if (newDim == dim) return
        dim = newDim
        mipPlan = resolveTerrainPbrArrayMipPlan(dim = newDim, supportsRgba8Mipmaps = supportsRgba8Mipmaps)
        srgbMipPlan = resolveTerrainPbrArrayMipPlan(dim = newDim, supportsRgba8Mipmaps = supportsSrgb8A8Mipmaps)
        srgbArrayBytes = computeChannelArrayBytes(newDim, formatProfile.srgbFormat, srgbMipPlan)
        normalArrayBytes = computeChannelArrayBytes(newDim, formatProfile.normalFormat, mipPlan)
        mrArrayBytes = computeChannelArrayBytes(newDim, formatProfile.mrFormat, mipPlan)
        mrRgbSlices.fill(null)
        occAlphaSlices.fill(null)
    }

    fun updateStagingLimits(deviceTier: DeviceTier) {
        val (maxSlabBytes, maxTotalBytes) = resolveTerrainPbrStagingLimits(deviceTier)
        stagingPool.resize(
            newMaxTotalRetainedBytes = maxTotalBytes,
            newMaxRetainedSlabBytes = maxSlabBytes,
        )
    }

    fun clearCpuSlices() {
        mrRgbSlices.fill(null)
        occAlphaSlices.fill(null)
    }

    fun trimStagingPool() {
        stagingPool.clear()
    }

    /**
     * Detach selected secondary PBR array textures (`normalArrayTex`, `mrArrayTex`,
     * `emissiveArrayTex`) while leaving `detailArrayTex` bound and intact.
     */
    fun detachSecondaryArrays(
        detachNormal: Boolean = true,
        detachMr: Boolean = true,
        detachEmissive: Boolean = true,
    ): DetachedTerrainArrays<T> {
        val detachedNormal = if (detachNormal) {
            normalArrayTex.also {
                normalArrayTex = null
                normalArrayDirty = false
            }
        } else {
            null
        }
        val detachedMr = if (detachMr) {
            mrArrayTex.also {
                mrArrayTex = null
                mrArrayDirty = false
                mrRgbSlices.fill(null)
                occAlphaSlices.fill(null)
            }
        } else {
            null
        }
        val detachedEmissive = if (detachEmissive) {
            emissiveArrayTex.also {
                emissiveArrayTex = null
                emissiveArrayDirty = false
            }
        } else {
            null
        }
        return DetachedTerrainArrays(
            detail = null,
            normal = detachedNormal,
            mr = detachedMr,
            emissive = detachedEmissive,
        )
    }

    fun detachArrays(): DetachedTerrainArrays<T> {
        val detached = DetachedTerrainArrays(
            detail = detailArrayTex,
            normal = normalArrayTex,
            mr = mrArrayTex,
            emissive = emissiveArrayTex,
        )
        detailArrayTex = null
        normalArrayTex = null
        mrArrayTex = null
        emissiveArrayTex = null
        detailArrayDirty = false
        normalArrayDirty = false
        mrArrayDirty = false
        emissiveArrayDirty = false
        mrRgbSlices.fill(null)
        occAlphaSlices.fill(null)
        return detached
    }

    fun uploadDetailSlice(slot: Int, rgba: ByteArray) {
        if (rgba.size != dim * dim * 4) return
        val tex = ensureArrayTexture(detailArrayTex, 255, 255, 255, 255, "uDetailArray", srgb = true)
        detailArrayTex = tex
        uploadPooledSlice(tex, slot, rgba.size) { buf ->
            val _ = buf.put(rgba)
        }
        detailArrayDirty = true
    }

    fun uploadNormalSlice(slot: Int, rgba: ByteArray) {
        if (rgba.size != dim * dim * 4) return
        val tex = ensureArrayTexture(normalArrayTex, 128, 128, 255, 255, "uNormalArray", srgb = false)
        normalArrayTex = tex
        uploadPooledSlice(tex, slot, rgba.size) { buf ->
            val _ = buf.put(rgba)
        }
        normalArrayDirty = true
    }

    fun uploadMrSlice(slot: Int, rgba: ByteArray) {
        if (rgba.size != dim * dim * 4) return
        mrRgbSlices[slot] = rgba
        uploadCompositedMrSlice(slot)
    }

    fun uploadOcclusionSlice(slot: Int, rgba: ByteArray) {
        if (rgba.size != dim * dim * 4) return
        occAlphaSlices[slot] = rgba
        uploadCompositedMrSlice(slot)
    }

    fun uploadEmissiveSlice(slot: Int, rgba: ByteArray) {
        if (rgba.size != dim * dim * 4) return
        val tex = ensureArrayTexture(emissiveArrayTex, 255, 255, 255, 255, "uEmissiveArray", srgb = true)
        emissiveArrayTex = tex
        uploadPooledSlice(tex, slot, rgba.size) { buf ->
            val _ = buf.put(rgba)
        }
        emissiveArrayDirty = true
    }

    fun uploadDetailPreparedSlice(slot: Int, prepared: TerrainPreparedSlice) {
        when (prepared) {
            is TerrainPreparedSlice.Uncompressed -> uploadDetailSlice(slot, prepared.rgba)

            is TerrainPreparedSlice.UncompressedMipChain -> {
                if (prepared.dim != dim) return
                val tex = ensureArrayTexture(detailArrayTex, 255, 255, 255, 255, "uDetailArray", srgb = true, initAllMipLevels = true)
                detailArrayTex = tex
                uploadUncompressedMipChain(tex, slot, prepared.slice, maxLevels = srgbMipPlan.levels)
            }

            is TerrainPreparedSlice.Compressed -> {
                if (!formatProfile.srgbFormat.isCompressed || prepared.dim != dim) return
                val tex = ensureCompressedArrayTexture(detailArrayTex, "uDetailArray", prepared.format, srgb = true)
                detailArrayTex = tex
                uploadCompressedMipChain(tex, slot, prepared.slice, srgb = true)
            }
        }
    }

    fun uploadNormalPreparedSlice(slot: Int, prepared: TerrainPreparedSlice) {
        when (prepared) {
            is TerrainPreparedSlice.Uncompressed -> {
                val explicitMips = prepared.mipLevels
                if (explicitMips != null && explicitMips.isNotEmpty()) {
                    if (prepared.dim != dim) return
                    val tex = ensureArrayTexture(
                        normalArrayTex,
                        128,
                        128,
                        255,
                        255,
                        "uNormalArray",
                        srgb = false,
                        initAllMipLevels = true,
                    )
                    normalArrayTex = tex
                    uploadUncompressedByteArrayMipChain(tex, slot, explicitMips, maxLevels = mipPlan.levels)
                } else {
                    uploadNormalSlice(slot, prepared.rgba)
                }
            }

            is TerrainPreparedSlice.UncompressedMipChain -> {
                if (prepared.dim != dim) return
                val tex = ensureArrayTexture(
                    normalArrayTex,
                    128,
                    128,
                    255,
                    255,
                    "uNormalArray",
                    srgb = false,
                    initAllMipLevels = true,
                )
                normalArrayTex = tex
                uploadUncompressedMipChain(tex, slot, prepared.slice, maxLevels = mipPlan.levels)
            }

            is TerrainPreparedSlice.Compressed -> {
                if (!formatProfile.normalFormat.isCompressed || prepared.dim != dim) return
                val tex = ensureCompressedArrayTexture(normalArrayTex, "uNormalArray", prepared.format, srgb = false)
                normalArrayTex = tex
                uploadCompressedMipChain(tex, slot, prepared.slice, srgb = false)
            }
        }
    }

    fun uploadMrPreparedSlice(slot: Int, prepared: TerrainPreparedSlice) {
        when (prepared) {
            is TerrainPreparedSlice.Uncompressed -> uploadMrSlice(slot, prepared.rgba)

            is TerrainPreparedSlice.UncompressedMipChain -> {
                if (prepared.dim != dim) return
                val tex = ensureArrayTexture(mrArrayTex, 255, 255, 255, 255, "uMrArray", srgb = false, initAllMipLevels = true)
                mrArrayTex = tex
                uploadUncompressedMipChain(tex, slot, prepared.slice, maxLevels = mipPlan.levels)
            }

            is TerrainPreparedSlice.Compressed -> {
                if (!formatProfile.mrFormat.isCompressed || prepared.dim != dim) return
                val tex = ensureCompressedArrayTexture(mrArrayTex, "uMrArray", prepared.format, srgb = false)
                mrArrayTex = tex
                uploadCompressedMipChain(tex, slot, prepared.slice, srgb = false)
            }
        }
    }

    fun uploadOcclusionPreparedSlice(slot: Int, prepared: TerrainPreparedSlice) {
        when (prepared) {
            is TerrainPreparedSlice.Uncompressed -> uploadOcclusionSlice(slot, prepared.rgba)

            is TerrainPreparedSlice.UncompressedMipChain -> {
                if (prepared.dim != dim) return
                val tex = ensureArrayTexture(mrArrayTex, 255, 255, 255, 255, "uMrArray", srgb = false, initAllMipLevels = true)
                mrArrayTex = tex
                uploadUncompressedMipChain(tex, slot, prepared.slice, maxLevels = mipPlan.levels)
            }

            is TerrainPreparedSlice.Compressed -> {
                if (!formatProfile.mrFormat.isCompressed || prepared.dim != dim) return
                val tex = ensureCompressedArrayTexture(mrArrayTex, "uMrArray", prepared.format, srgb = false)
                mrArrayTex = tex
                uploadCompressedMipChain(tex, slot, prepared.slice, srgb = false)
            }
        }
    }

    fun uploadEmissivePreparedSlice(slot: Int, prepared: TerrainPreparedSlice) {
        when (prepared) {
            is TerrainPreparedSlice.Uncompressed -> uploadEmissiveSlice(slot, prepared.rgba)

            is TerrainPreparedSlice.UncompressedMipChain -> {
                if (prepared.dim != dim) return
                val tex = ensureArrayTexture(emissiveArrayTex, 255, 255, 255, 255, "uEmissiveArray", srgb = true, initAllMipLevels = true)
                emissiveArrayTex = tex
                uploadUncompressedMipChain(tex, slot, prepared.slice, maxLevels = srgbMipPlan.levels)
            }

            is TerrainPreparedSlice.Compressed -> {
                if (!formatProfile.srgbFormat.isCompressed || prepared.dim != dim) return
                val tex = ensureCompressedArrayTexture(emissiveArrayTex, "uEmissiveArray", prepared.format, srgb = true)
                emissiveArrayTex = tex
                uploadCompressedMipChain(tex, slot, prepared.slice, srgb = true)
            }
        }
    }

    private fun ensureCompressedArrayTexture(
        existing: T?,
        paramName: String,
        format: TexturePixelFormat,
        srgb: Boolean,
    ): T {
        if (existing != null) return existing
        val creator = requireNotNull(createCompressedTexture) {
            "createCompressedTexture must be provided when uploading compressed terrain arrays"
        }
        val levels = resolveTerrainPbrArrayMipLevels(dim)
        val created = creator(dim, levels, format, srgb, formatProfile.srgbHardwareDecode)
        bindTexture(paramName, created)
        return created
    }

    private fun uploadUncompressedMipChain(
        tex: T,
        layer: Int,
        chain: CompressedTerrainSlice,
        maxLevels: Int,
    ) {
        for (mip in chain.mipLevels) {
            if (mip.level >= maxLevels) break
            val dup = mip.retainDuplicate() ?: continue
            val released = AtomicBoolean(false)
            val releaseOnce = Runnable {
                if (released.compareAndSet(false, true)) {
                    mip.release()
                }
            }
            try {
                uploadSlice(
                    tex,
                    layer,
                    mip.level,
                    mip.width,
                    mip.height,
                    dup,
                    TERRAIN_DIRECT_CALLBACK_EXECUTOR,
                    releaseOnce,
                )
            } catch (err: Throwable) {
                releaseOnce.run()
                throw err
            }
        }
    }

    private fun uploadUncompressedByteArrayMipChain(
        tex: T,
        layer: Int,
        mipLevels: List<ByteArray>,
        maxLevels: Int,
    ) {
        val levelCount = minOf(maxLevels, mipLevels.size)
        var size = dim
        for (level in 0 until levelCount) {
            val bytes = mipLevels[level]
            val expectedBytes = size * size * 4
            if (bytes.size != expectedBytes) break
            uploadPooledSlice(tex, layer, expectedBytes, level = level, width = size, height = size) { buf ->
                val _ = buf.put(bytes)
            }
            size = (size shr 1).coerceAtLeast(1)
        }
    }

    private fun uploadCompressedMipChain(
        tex: T,
        layer: Int,
        compressed: CompressedTerrainSlice,
        srgb: Boolean,
    ) {
        val uploader = requireNotNull(uploadCompressedSlice) {
            "uploadCompressedSlice must be provided when uploading compressed terrain arrays"
        }
        for (mip in compressed.mipLevels) {
            val dup = mip.retainDuplicate() ?: continue
            val released = AtomicBoolean(false)
            val releaseOnce = Runnable {
                if (released.compareAndSet(false, true)) {
                    mip.release()
                }
            }
            try {
                uploader(
                    tex,
                    layer,
                    mip.level,
                    mip.width,
                    mip.height,
                    dup,
                    compressed.format,
                    srgb,
                    formatProfile.srgbHardwareDecode,
                    mip.sizeInBytes,
                    TERRAIN_DIRECT_CALLBACK_EXECUTOR,
                    releaseOnce,
                )
            } catch (err: Throwable) {
                releaseOnce.run()
                throw err
            }
        }
    }

    private fun uploadCompositedMrSlice(slot: Int) {
        val expectedBytes = dim * dim * 4
        val tex = ensureArrayTexture(mrArrayTex, 255, 255, 255, 255, "uMrArray", srgb = false)
        mrArrayTex = tex
        val mr = mrRgbSlices[slot]?.takeIf { it.size == expectedBytes }
        val occ = occAlphaSlices[slot]?.takeIf { it.size == expectedBytes }
        uploadPooledSlice(tex, slot, expectedBytes) { buf ->
            if (occ == null && mr != null) {
                val _ = buf.put(mr)
            } else {
                val white = 0xFF.toByte()
                val pixelCount = dim * dim
                for (p in 0 until pixelCount) {
                    val base = p * 4
                    val _ = buf.put(mr?.get(base) ?: white)
                    val _ = buf.put(mr?.get(base + 1) ?: white)
                    val _ = buf.put(mr?.get(base + 2) ?: white)
                    val _ = buf.put(occ?.get(base) ?: white)
                }
            }
        }
        mrArrayDirty = true
    }

    fun flushDirtyMipmaps() {
        if (srgbMipPlan.generateGpuMipmaps && !formatProfile.srgbFormat.isCompressed) {
            if (detailArrayDirty) {
                detailArrayTex?.let(generateMipmaps)
            }
            if (emissiveArrayDirty) {
                emissiveArrayTex?.let(generateMipmaps)
            }
        }
        if (mipPlan.generateGpuMipmaps) {
            if (normalArrayDirty && !formatProfile.normalFormat.isCompressed) {
                normalArrayTex?.let(generateMipmaps)
            }
            if (mrArrayDirty && !formatProfile.mrFormat.isCompressed) {
                mrArrayTex?.let(generateMipmaps)
            }
        }
        detailArrayDirty = false
        normalArrayDirty = false
        mrArrayDirty = false
        emissiveArrayDirty = false
    }

    fun destroy(onDestroyTexture: (texture: T) -> Unit = destroyTexture) {
        detailArrayTex?.let(onDestroyTexture)
        detailArrayTex = null
        normalArrayTex?.let(onDestroyTexture)
        normalArrayTex = null
        mrArrayTex?.let(onDestroyTexture)
        mrArrayTex = null
        emissiveArrayTex?.let(onDestroyTexture)
        emissiveArrayTex = null
        detailArrayDirty = false
        normalArrayDirty = false
        mrArrayDirty = false
        emissiveArrayDirty = false
        mrRgbSlices.fill(null)
        occAlphaSlices.fill(null)
        stagingPool.clear()
    }

    private fun ensureArrayTexture(
        existing: T?,
        r: Int,
        g: Int,
        b: Int,
        a: Int,
        paramName: String,
        srgb: Boolean,
        initAllMipLevels: Boolean = false,
    ): T {
        if (existing != null) return existing
        val plan = if (srgb) srgbMipPlan else mipPlan
        val created = if (srgb) createSrgbTexture(dim, plan) else createTexture(dim, plan)
        val levelsToInit = if (initAllMipLevels) plan.levels.coerceAtLeast(1) else 1
        val rb = r.toByte()
        val gb = g.toByte()
        val bb = b.toByte()
        val ab = a.toByte()
        for (layer in 0..3) {
            var mipSize = dim
            for (level in 0 until levelsToInit) {
                val pixelCount = mipSize * mipSize
                val sliceBytes = pixelCount * 4
                uploadPooledSlice(created, layer, sliceBytes, level = level, width = mipSize, height = mipSize) { buf ->
                    for (p in 0 until pixelCount) {
                        val _ = buf.put(rb)
                        val _ = buf.put(gb)
                        val _ = buf.put(bb)
                        val _ = buf.put(ab)
                    }
                }
                mipSize = (mipSize shr 1).coerceAtLeast(1)
            }
        }
        bindTexture(paramName, created)
        return created
    }

    private inline fun uploadPooledSlice(
        tex: T,
        layer: Int,
        byteCount: Int,
        level: Int = 0,
        width: Int = dim,
        height: Int = dim,
        fill: (ByteBuffer) -> Unit,
    ) {
        val buf = stagingPool.acquire(byteCount)
        val released = AtomicBoolean(false)
        val releaseOnce = Runnable {
            if (released.compareAndSet(false, true)) {
                stagingPool.release(buf)
            }
        }
        try {
            fill(buf)
            val _ = buf.flip()
            uploadSlice(tex, layer, level, width, height, buf, TERRAIN_DIRECT_CALLBACK_EXECUTOR, releaseOnce)
        } catch (err: Throwable) {
            releaseOnce.run()
            throw err
        }
    }
}
