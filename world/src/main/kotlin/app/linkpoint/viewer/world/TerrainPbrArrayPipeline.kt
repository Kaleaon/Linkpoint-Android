package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.sin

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

internal fun resolveTerrainPbrArrayMipPlan(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    supportsRgba8Mipmaps: Boolean,
): GpuTextures.Companion.UncompressedMipPlan {
    val requestedLevels = (floor(log2(dim.coerceAtLeast(1).toDouble())).toInt() + 1).coerceAtLeast(1)
    return GpuTextures.resolveUncompressedMipPlan(
        requestedLevels = requestedLevels,
        formatMipmappable = supportsRgba8Mipmaps,
    )
}

internal fun resolveTerrainSrgbArrayMipmappable(
    supportsSrgb8A8: Boolean,
    supportsSrgb8A8Mipmaps: Boolean,
    supportsRgba8Mipmaps: Boolean,
): Boolean = if (supportsSrgb8A8) supportsSrgb8A8Mipmaps else supportsRgba8Mipmaps

/**
 * Resolve the per-layer `uDetailUse` / `uEmissiveUse` uniform value for `terrain.mat`:
 * - `0f` when no texture is bound to the layer
 * - `1f` when the GPU supports hardware `SRGB8_A8` decoding
 * - `2f` when the array fell back to linear `RGBA8` and `terrain.mat` must run `srgbToLinear`.
 */
fun resolveTerrainSrgbUseFlag(
    applied: Boolean,
    supportsSrgb8A8: Boolean,
): Float = when {
    !applied -> 0f
    supportsSrgb8A8 -> 1f
    else -> 2f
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

/**
 * Pure-Kotlin, zero-allocation GPU byte estimate for one square 4-layer RGBA8 / SRGB8_A8
 * mipmapped terrain PBR texture array.
 */
internal fun computeTerrainPbrArrayTextureBytes(
    dim: Int,
    levels: Int,
    layers: Int = 4,
    bytesPerPixel: Int = 4,
): Long {
    if (dim <= 0 || levels <= 0 || layers <= 0 || bytesPerPixel <= 0) return 0L
    var total = 0L
    var size = dim
    var level = 0
    while (level < levels) {
        total += size.toLong() * size.toLong() * bytesPerPixel.toLong() * layers.toLong()
        size = (size shr 1).coerceAtLeast(1)
        level++
    }
    return total
}

internal data class DetachedTerrainArrays<T : Any>(
    val detail: T?,
    val normal: T?,
    val mr: T?,
    val emissive: T?,
)

/**
 * Coordinates lazy creation, callback-released [NativeBufferPool] staging uploads, batched
 * `generateMipmaps` calls, and teardown for Filament's 2D-array terrain detail (sRGB),
 * normal (linear), metallic-roughness + occlusion (linear), and emissive (sRGB) textures.
 */
internal class TerrainPbrArrayUploader<T : Any>(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    private val supportsRgba8Mipmaps: Boolean,
    private val supportsSrgb8A8Mipmaps: Boolean = supportsRgba8Mipmaps,
    internal val stagingPool: NativeBufferPool = createTerrainPbrStagingPool(),
    private val createTexture: (dim: Int, mipPlan: GpuTextures.Companion.UncompressedMipPlan) -> T,
    private val createSrgbTexture: (dim: Int, mipPlan: GpuTextures.Companion.UncompressedMipPlan) -> T = createTexture,
    private val bindTexture: (paramName: String, texture: T) -> Unit,
    private val uploadSlice: (
        texture: T,
        layer: Int,
        dim: Int,
        buffer: ByteBuffer,
        callbackExecutor: Executor,
        callback: Runnable,
    ) -> Unit,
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

    private var linearArrayBytes: Long = computeTerrainPbrArrayTextureBytes(dim = dim, levels = mipPlan.levels)
    private var srgbArrayBytes: Long = computeTerrainPbrArrayTextureBytes(dim = dim, levels = srgbMipPlan.levels)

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
     * (`detailArrayTex` and `emissiveArrayTex` using `srgbMipPlan.levels`; `normalArrayTex` and
     * `mrArrayTex` using `mipPlan.levels`). Zero-allocation; returns `0L` for detached/destroyed
     * arrays.
     */
    val estimatedGpuBytes: Long
        get() {
            var total = 0L
            if (isAllocated(detailArrayTex)) total += srgbArrayBytes
            if (isAllocated(normalArrayTex)) total += linearArrayBytes
            if (isAllocated(mrArrayTex)) total += linearArrayBytes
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

    fun hasMrRgbSlice(slot: Int): Boolean = slot in 0..3 && mrRgbSlices[slot]?.size == dim * dim * 4

    fun hasOccAlphaSlice(slot: Int): Boolean = slot in 0..3 && occAlphaSlices[slot]?.size == dim * dim * 4

    fun updateDimension(newDim: Int) {
        if (newDim == dim) return
        dim = newDim
        mipPlan = resolveTerrainPbrArrayMipPlan(dim = newDim, supportsRgba8Mipmaps = supportsRgba8Mipmaps)
        srgbMipPlan = resolveTerrainPbrArrayMipPlan(dim = newDim, supportsRgba8Mipmaps = supportsSrgb8A8Mipmaps)
        linearArrayBytes = computeTerrainPbrArrayTextureBytes(dim = newDim, levels = mipPlan.levels)
        srgbArrayBytes = computeTerrainPbrArrayTextureBytes(dim = newDim, levels = srgbMipPlan.levels)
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
        if (srgbMipPlan.generateGpuMipmaps) {
            if (detailArrayDirty) {
                detailArrayTex?.let(generateMipmaps)
            }
            if (emissiveArrayDirty) {
                emissiveArrayTex?.let(generateMipmaps)
            }
        }
        if (mipPlan.generateGpuMipmaps) {
            if (normalArrayDirty) {
                normalArrayTex?.let(generateMipmaps)
            }
            if (mrArrayDirty) {
                mrArrayTex?.let(generateMipmaps)
            }
        }
        detailArrayDirty = false
        normalArrayDirty = false
        mrArrayDirty = false
        emissiveArrayDirty = false
    }

    fun destroy() {
        detailArrayTex?.let(destroyTexture)
        detailArrayTex = null
        normalArrayTex?.let(destroyTexture)
        normalArrayTex = null
        mrArrayTex?.let(destroyTexture)
        mrArrayTex = null
        emissiveArrayTex?.let(destroyTexture)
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
    ): T {
        if (existing != null) return existing
        val created = if (srgb) createSrgbTexture(dim, srgbMipPlan) else createTexture(dim, mipPlan)
        val sliceBytes = dim * dim * 4
        val rb = r.toByte()
        val gb = g.toByte()
        val bb = b.toByte()
        val ab = a.toByte()
        for (layer in 0..3) {
            uploadPooledSlice(created, layer, sliceBytes) { buf ->
                for (p in 0 until dim * dim) {
                    val _ = buf.put(rb)
                    val _ = buf.put(gb)
                    val _ = buf.put(bb)
                    val _ = buf.put(ab)
                }
            }
        }
        bindTexture(paramName, created)
        return created
    }

    private inline fun uploadPooledSlice(
        tex: T,
        layer: Int,
        byteCount: Int,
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
            uploadSlice(tex, layer, dim, buf, TERRAIN_DIRECT_CALLBACK_EXECUTOR, releaseOnce)
        } catch (err: Throwable) {
            releaseOnce.run()
            throw err
        }
    }
}
internal val TERRAIN_IDENTITY_TRANSFORM = TextureTransform()
internal val TERRAIN_LINEAR_FALLBACK_COLORS: Array<FloatArray> = Array(4) {
    linearizeTerrainFallbackColor(TerrainComposition.FALLBACK_COLORS[it])
}

/**
 * Exact 2D affine UV transform `p' = M * p + offset`, representing the composition of a region
 * terrain transform followed by a glTF `KHR_texture_transform` without losing non-commutative
 * rotation and unequal-scale ordering.
 */
data class TerrainAffineTransform(
    val m00: Float = 1f,
    val m01: Float = 0f,
    val m10: Float = 0f,
    val m11: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
) {
    fun applyUv(u: Float, v: Float): Pair<Float, Float> = (m00 * u + m01 * v + offsetU) to (m10 * u + m11 * v + offsetV)

    fun applyGrad(du: Float, dv: Float): Pair<Float, Float> = (m00 * du + m01 * dv) to (m10 * du + m11 * dv)

    companion object {
        val IDENTITY = TerrainAffineTransform()

        fun fromTextureTransform(transform: TextureTransform): TerrainAffineTransform {
            if (transform == TERRAIN_IDENTITY_TRANSFORM) return IDENTITY
            val cs = cos(transform.rotation.toDouble()).toFloat()
            val sn = sin(transform.rotation.toDouble()).toFloat()
            return TerrainAffineTransform(
                m00 = transform.scaleU * cs,
                m01 = transform.scaleV * sn,
                m10 = -transform.scaleU * sn,
                m11 = transform.scaleV * cs,
                offsetU = transform.offsetU,
                offsetV = transform.offsetV,
            )
        }
    }
}

internal fun composeTerrainTransform(
    regionTransform: TextureTransform,
    slotTransform: TextureTransform,
): TerrainAffineTransform {
    if (regionTransform == TERRAIN_IDENTITY_TRANSFORM) {
        return TerrainAffineTransform.fromTextureTransform(slotTransform)
    }
    if (slotTransform == TERRAIN_IDENTITY_TRANSFORM) {
        return TerrainAffineTransform.fromTextureTransform(regionTransform)
    }
    val a = TerrainAffineTransform.fromTextureTransform(regionTransform)
    val b = TerrainAffineTransform.fromTextureTransform(slotTransform)
    return TerrainAffineTransform(
        m00 = b.m00 * a.m00 + b.m01 * a.m10,
        m01 = b.m00 * a.m01 + b.m01 * a.m11,
        m10 = b.m10 * a.m00 + b.m11 * a.m10,
        m11 = b.m10 * a.m01 + b.m11 * a.m11,
        offsetU = b.m00 * a.offsetU + b.m01 * a.offsetV + b.offsetU,
        offsetV = b.m10 * a.offsetU + b.m11 * a.offsetV + b.offsetV,
    )
}

internal fun resampleRgba8Slice(
    srcRgba: ByteArray,
    srcWidth: Int,
    srcHeight: Int,
    dstDim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    flipVertical: Boolean = false,
): ByteArray {
    val dstBytes = dstDim * dstDim * 4
    if (srcWidth == dstDim && srcHeight == dstDim && srcRgba.size >= dstBytes) {
        if (!flipVertical) {
            return if (srcRgba.size == dstBytes) srcRgba else srcRgba.copyOf(dstBytes)
        }
        val out = ByteArray(dstBytes)
        val rowBytes = dstDim * 4
        for (dy in 0 until dstDim) {
            val sy = dstDim - 1 - dy
            val _ = srcRgba.copyInto(
                destination = out,
                destinationOffset = dy * rowBytes,
                startIndex = sy * rowBytes,
                endIndex = (sy + 1) * rowBytes,
            )
        }
        return out
    }
    val out = ByteArray(dstBytes)
    if (srcWidth <= 0 || srcHeight <= 0 || srcRgba.size < srcWidth * srcHeight * 4) return out
    val scaleX = srcWidth.toFloat() / dstDim.toFloat()
    val scaleY = srcHeight.toFloat() / dstDim.toFloat()
    for (dy in 0 until dstDim) {
        val rawSy = (dy * scaleY).toInt().coerceIn(0, srcHeight - 1)
        val sy = if (flipVertical) srcHeight - 1 - rawSy else rawSy
        val srcRow = sy * srcWidth
        val dstRow = dy * dstDim
        for (dx in 0 until dstDim) {
            val sx = (dx * scaleX).toInt().coerceIn(0, srcWidth - 1)
            val s = (srcRow + sx) * 4
            val d = (dstRow + dx) * 4
            out[d] = srcRgba[s]
            out[d + 1] = srcRgba[s + 1]
            out[d + 2] = srcRgba[s + 2]
            out[d + 3] = srcRgba[s + 3]
        }
    }
    return out
}

class TerrainPbrSliceCache(
    dim: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    maxEntries: Int = TERRAIN_PBR_SLICE_CACHE_MAX_ENTRIES,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockNanos: () -> Long = System::nanoTime,
    private val initialBackoffNanos: Long = INITIAL_RETRY_BACKOFF_NANOS,
    private val maxBackoffNanos: Long = MAX_RETRY_BACKOFF_NANOS,
    private val fetchTexture: suspend (TextureFetcher, UUID, Int) -> TextureData? = { fetcher, id, targetMaxDimension ->
        fetcher.awaitTexture(id, targetMaxDimension = targetMaxDimension)
    },
    private val onJobSettled: (UUID) -> Unit = {},
    private val resample: (
        srcRgba: ByteArray,
        srcWidth: Int,
        srcHeight: Int,
        dstDim: Int,
        flipVertical: Boolean,
    ) -> ByteArray = ::resampleRgba8Slice,
) {
    private data class FailureBackoff(
        val attempts: Int,
        val retryAtNanos: Long,
    )

    @Volatile
    private var dim: Int = dim

    @Volatile
    private var maxEntries: Int = maxEntries

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val ready = ConcurrentHashMap<UUID, ByteArray>()
    private val inFlight = ConcurrentHashMap<UUID, Long>()
    private val retryAfter = ConcurrentHashMap<UUID, FailureBackoff>()

    val currentDim: Int get() = dim
    val currentMaxEntries: Int get() = maxEntries
    val readyCount: Int get() = ready.size
    val failedCount: Int get() = retryAfter.size
    val inFlightCount: Int get() = inFlight.size

    fun requestOrGet(id: UUID, fetcher: TextureFetcher?): ByteArray? {
        if (fetcher == null) return ready[id]
        val targetDim = dim
        return requestOrGet(id) { fetchTexture(fetcher, it, targetDim) }
    }

    fun requestOrGet(id: UUID, fetch: suspend (UUID) -> TextureData?): ByteArray? {
        ready[id]?.let { return it }
        val backoff = retryAfter[id]
        if (backoff != null && (clockNanos() - backoff.retryAtNanos) < 0L) return null
        val requestGen = generation.get()
        val targetDim = dim
        if (inFlight.putIfAbsent(id, requestGen) != null) return null
        if (generation.get() != requestGen) {
            val _ = inFlight.remove(id, requestGen)
            return null
        }
        val _ = scope.launch {
            try {
                val data = fetch(id)
                if (generation.get() != requestGen) return@launch
                val level0 = data?.levels?.firstOrNull()
                if (data != null && level0 != null && !data.pixelFormat.isCompressed) {
                    val resampled = resample(level0, data.width, data.height, targetDim, !data.isTopDown)
                    synchronized(stateLock) {
                        if (generation.get() != requestGen) return@synchronized
                        val cap = maxEntries.coerceAtLeast(1)
                        while (ready.size >= cap) {
                            val oldest = ready.keys.firstOrNull { it != id } ?: break
                            val _ = ready.remove(oldest)
                        }
                        ready[id] = resampled
                        val _ = retryAfter.remove(id)
                    }
                } else {
                    synchronized(stateLock) {
                        if (generation.get() == requestGen) {
                            recordFailure(id)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                synchronized(stateLock) {
                    if (generation.get() == requestGen) {
                        recordFailure(id)
                    }
                }
            } finally {
                val _ = inFlight.remove(id, requestGen)
                onJobSettled(id)
            }
        }
        return null
    }

    internal suspend fun awaitIdle() {
        scope.coroutineContext.job.children.toList().forEach { it.join() }
    }

    /**
     * Non-destructive runtime trim: clears cached slices and retry backoff markers and cancels
     * in-flight child downloads while keeping the parent [CoroutineScope] active for future requests.
     */
    fun trim() {
        synchronized(stateLock) {
            val _ = generation.incrementAndGet()
            ready.clear()
            inFlight.clear()
            retryAfter.clear()
        }
        scope.coroutineContext.cancelChildren()
    }

    fun reset() {
        trim()
    }

    /** Evict specific cached slices (e.g. immediately after uploading them into GPU texture arrays). */
    fun evictAll(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        synchronized(stateLock) {
            for (id in ids) {
                val _ = ready.remove(id)
            }
        }
    }

    /**
     * Update target slice dimension and entry cap. Returns true when [newDim] changed (in which
     * case existing cached slices and in-flight downloads are trimmed so callers re-upload at the
     * new resolution).
     */
    fun updateConfig(newDim: Int, newMaxEntries: Int): Boolean {
        val dimChanged = newDim != dim
        val cap = newMaxEntries.coerceAtLeast(1)
        dim = newDim
        maxEntries = cap
        if (dimChanged) {
            trim()
        } else {
            synchronized(stateLock) {
                while (ready.size > cap) {
                    val oldest = ready.keys.firstOrNull() ?: break
                    val _ = ready.remove(oldest)
                }
            }
        }
        return dimChanged
    }

    private fun recordFailure(id: UUID) {
        val safeInitial = initialBackoffNanos.coerceAtLeast(1L)
        val safeMax = maxBackoffNanos.coerceAtLeast(safeInitial)
        val now = clockNanos()
        val _ = retryAfter.compute(id) { _, prev ->
            val attempts = (prev?.attempts ?: 0) + 1
            val shift = (attempts - 1).coerceAtMost(30)
            val delay = try {
                Math.multiplyExact(safeInitial, 1L shl shift).coerceAtMost(safeMax)
            } catch (_: ArithmeticException) {
                safeMax
            }
            FailureBackoff(attempts = attempts, retryAtNanos = now + delay)
        }
    }

    /** Clear pending retry cooldowns (e.g. when texture capability becomes ready or changes). */
    fun clearRetryBackoffs() {
        retryAfter.clear()
    }

    /** Permanently cancel the coroutine scope and drop all cached and in-flight state. */
    fun clear() {
        synchronized(stateLock) {
            val _ = generation.incrementAndGet()
            ready.clear()
            inFlight.clear()
            retryAfter.clear()
        }
        scope.cancel()
    }

    companion object {
        const val INITIAL_RETRY_BACKOFF_NANOS: Long = 1_000_000_000L
        const val MAX_RETRY_BACKOFF_NANOS: Long = 60_000_000_000L
    }
}

/**
 * Unbind terrain detail and PBR array samplers to default textures, reset applied flags and shader
 * use uniforms, and retire the old array textures in strict unbind-before-retire order.
 */
inline fun <T : Any> releaseTerrainPbrArrays(
    state: TerrainPbrLayerState,
    normalArray: T?,
    mrArray: T?,
    rebindNormalDefault: () -> Unit,
    rebindMrDefault: () -> Unit,
    resetNormalUse: () -> Unit,
    resetMrUse: () -> Unit,
    retireTexture: (T) -> Unit,
    detailArray: T? = null,
    rebindDetailDefault: () -> Unit = {},
    resetDetailUse: () -> Unit = {},
    emissiveArray: T? = null,
    rebindEmissiveDefault: () -> Unit = {},
    resetEmissiveUse: () -> Unit = {},
    occlusionArray: T? = null,
    rebindOcclusionDefault: () -> Unit = {},
    resetOcclusionUse: () -> Unit = {},
) {
    var detailChanged = false
    var normalChanged = false
    var mrChanged = false
    var occlusionChanged = false
    var emissiveChanged = false
    for (i in 0..3) {
        if (state.detailApplied[i]) {
            state.detailApplied[i] = false
            detailChanged = true
        }
        if (state.normalApplied[i]) {
            state.normalApplied[i] = false
            normalChanged = true
        }
        if (state.mrApplied[i]) {
            state.mrApplied[i] = false
            mrChanged = true
        }
        if (state.occlusionApplied[i] || state.appliedOcclusionUse[i] != 0f) {
            state.occlusionApplied[i] = false
            state.appliedOcclusionUse[i] = 0f
            occlusionChanged = true
        }
        if (state.emissiveApplied[i]) {
            state.emissiveApplied[i] = false
            emissiveChanged = true
        }
    }
    if (detailArray != null) {
        rebindDetailDefault()
    }
    if (normalArray != null) {
        rebindNormalDefault()
    }
    if (mrArray != null) {
        rebindMrDefault()
    }
    if (occlusionArray != null) {
        rebindOcclusionDefault()
    }
    if (emissiveArray != null) {
        rebindEmissiveDefault()
    }
    if (detailChanged || detailArray != null) {
        resetDetailUse()
    }
    if (normalChanged || normalArray != null) {
        resetNormalUse()
    }
    if (mrChanged || mrArray != null) {
        resetMrUse()
    }
    if (occlusionChanged || occlusionArray != null) {
        resetOcclusionUse()
    }
    if (emissiveChanged || emissiveArray != null) {
        resetEmissiveUse()
    }
    if (detailArray != null) {
        retireTexture(detailArray)
    }
    if (normalArray != null) {
        retireTexture(normalArray)
    }
    if (mrArray != null) {
        retireTexture(mrArray)
    }
    if (occlusionArray != null) {
        retireTexture(occlusionArray)
    }
    if (emissiveArray != null) {
        retireTexture(emissiveArray)
    }
}

/**
 * Detach, rebind to defaults, and retire any secondary PBR array textures (`normalArrayTex`,
 * `mrArrayTex`, `emissiveArrayTex`) that are no longer needed because [pbrEnabled] is `false` or
 * all four terrain slots for that channel are cleared. Keeps `detailArrayTex` bound and intact.
 */
internal inline fun <T : Any> releaseUnusedSecondaryTerrainPbrArrays(
    state: TerrainPbrLayerState,
    uploader: TerrainPbrArrayUploader<T>,
    pbrEnabled: Boolean,
    rebindNormalDefault: () -> Unit,
    rebindMrDefault: () -> Unit,
    rebindEmissiveDefault: () -> Unit,
    resetNormalUse: () -> Unit,
    resetMrUse: () -> Unit,
    resetOcclusionUse: () -> Unit,
    resetEmissiveUse: () -> Unit,
    retireTexture: (T) -> Unit,
) {
    val releaseNormal = (!pbrEnabled || state.normalApplied.none { it }) && uploader.normalArrayTex != null
    val releaseMr = (
        !pbrEnabled ||
            (state.mrApplied.none { it } && state.occlusionApplied.none { it })
        ) && uploader.mrArrayTex != null
    val releaseEmissive = (!pbrEnabled || state.emissiveApplied.none { it }) && uploader.emissiveArrayTex != null
    if (!releaseNormal && !releaseMr && !releaseEmissive) return

    val detached = uploader.detachSecondaryArrays(
        detachNormal = releaseNormal,
        detachMr = releaseMr,
        detachEmissive = releaseEmissive,
    )
    if (releaseNormal) {
        for (i in 0..3) {
            state.normalApplied[i] = false
        }
    }
    if (releaseMr) {
        for (i in 0..3) {
            state.mrApplied[i] = false
            state.occlusionApplied[i] = false
            state.appliedOcclusionUse[i] = 0f
        }
    }
    if (releaseEmissive) {
        for (i in 0..3) {
            state.emissiveApplied[i] = false
        }
    }
    if (detached.normal != null) {
        rebindNormalDefault()
    }
    if (detached.mr != null) {
        rebindMrDefault()
    }
    if (detached.emissive != null) {
        rebindEmissiveDefault()
    }
    if (detached.normal != null) {
        resetNormalUse()
    }
    if (detached.mr != null) {
        resetMrUse()
        resetOcclusionUse()
    }
    if (detached.emissive != null) {
        resetEmissiveUse()
    }
    detached.normal?.let(retireTexture)
    detached.mr?.let(retireTexture)
    detached.emissive?.let(retireTexture)
}

class TerrainPbrLayerState {
    val detailApplied = BooleanArray(4)
    val detailIds = arrayOfNulls<UUID>(4)

    val normalApplied = BooleanArray(4)
    val normalIds = arrayOfNulls<UUID>(4)

    val mrApplied = BooleanArray(4)
    val mrIds = arrayOfNulls<UUID>(4)

    val occlusionApplied = BooleanArray(4)
    val occlusionIds = arrayOfNulls<UUID>(4)

    val emissiveApplied = BooleanArray(4)
    val emissiveIds = arrayOfNulls<UUID>(4)

    val activeMaterialIds = arrayOfNulls<UUID>(4)
    val resolvedMaterials = arrayOfNulls<GltfMaterial>(4)

    val appliedFallbacks = Array(4) { TERRAIN_LINEAR_FALLBACK_COLORS[it].copyOf() }
    val appliedBaseColorFactors = Array(4) { floatArrayOf(1f, 1f, 1f) }
    val appliedEmissiveFactors = Array(4) { floatArrayOf(0f, 0f, 0f) }
    val appliedRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }
    val appliedMetallic = FloatArray(4)
    val appliedNormalScale = FloatArray(4) { 1f }
    val appliedOcclusionStrength = FloatArray(4)
    val appliedOcclusionUse = FloatArray(4)
    val appliedBaseTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedNormalTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedMrTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedOcclusionTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedEmissiveTransforms = Array(4) { TerrainAffineTransform.IDENTITY }
    val appliedRegionTransforms = Array(4) { TERRAIN_IDENTITY_TRANSFORM }
    val appliedTransformMaterials = arrayOfNulls<GltfMaterial>(4)

    fun collectActiveTextures(out: MutableSet<UUID>) {
        for (i in 0..3) {
            if (detailApplied[i]) {
                detailIds[i]?.let { out += it }
            }
            if (normalApplied[i]) {
                normalIds[i]?.let { out += it }
            }
            if (mrApplied[i]) {
                mrIds[i]?.let { out += it }
            }
            if (occlusionApplied[i]) {
                occlusionIds[i]?.let { out += it }
            }
            if (emissiveApplied[i]) {
                emissiveIds[i]?.let { out += it }
            }
        }
    }

    fun clearAll(onUnbindTexture: (UUID) -> Unit = {}) {
        for (i in 0..3) {
            if (detailApplied[i]) detailIds[i]?.let(onUnbindTexture)
            if (normalApplied[i]) normalIds[i]?.let(onUnbindTexture)
            if (mrApplied[i]) mrIds[i]?.let(onUnbindTexture)
            if (occlusionApplied[i]) occlusionIds[i]?.let(onUnbindTexture)
            if (emissiveApplied[i]) emissiveIds[i]?.let(onUnbindTexture)
            detailApplied[i] = false
            detailIds[i] = null
            normalApplied[i] = false
            normalIds[i] = null
            mrApplied[i] = false
            mrIds[i] = null
            occlusionApplied[i] = false
            occlusionIds[i] = null
            emissiveApplied[i] = false
            emissiveIds[i] = null
            appliedEmissiveFactors[i].fill(0f)
            appliedOcclusionUse[i] = 0f
            appliedOcclusionTransforms[i] = TerrainAffineTransform.IDENTITY
            appliedEmissiveTransforms[i] = TerrainAffineTransform.IDENTITY
            activeMaterialIds[i] = null
            resolvedMaterials[i] = null
            appliedRegionTransforms[i] = TERRAIN_IDENTITY_TRANSFORM
            appliedTransformMaterials[i] = null
        }
    }
}

/**
 * Resolve a terrain material or detail texture UUID for fetching/uploading. Terrain has no
 * owning avatar, so the null/blank UUIDs, built-in invisible textures, and Bakes on Mesh
 * sentinels all resolve to null (the layer keeps its fallback colour / factor-only shading)
 * instead of enqueueing fetches for a sentinel id, matching the secondary-slot rule for
 * unowned faces.
 */
internal fun resolveTerrainTextureId(id: UUID?): UUID? = AvatarAppearanceResolver.resolveSecondaryTexture(id, hasOwnerAvatar = false)

internal fun resolveTerrainEmissiveFactor(
    emissive: FloatArray,
    emissiveStrength: Float,
): FloatArray {
    val strength = emissiveStrength.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 1f
    return floatArrayOf(
        (emissive.getOrElse(0) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
        (emissive.getOrElse(1) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
        (emissive.getOrElse(2) { 0f }.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f) * strength,
    )
}

internal inline fun reconcileTerrainSlice(
    slot: Int,
    desiredId: UUID?,
    applied: BooleanArray,
    ids: Array<UUID?>,
    resolveSlice: (UUID) -> ByteArray?,
    uploadSlice: (slot: Int, rgba: ByteArray) -> Unit,
    onUnbindTexture: (UUID) -> Unit,
): Boolean {
    var changed = false
    if (desiredId == null) {
        if (applied[slot]) {
            ids[slot]?.let(onUnbindTexture)
            applied[slot] = false
            changed = true
        }
        ids[slot] = null
        return changed
    }
    if (ids[slot] != desiredId) {
        if (applied[slot]) {
            ids[slot]?.let(onUnbindTexture)
            applied[slot] = false
            changed = true
        }
        ids[slot] = desiredId
    }
    if (!applied[slot]) {
        val slice = resolveSlice(desiredId)
        if (slice != null) {
            uploadSlice(slot, slice)
            applied[slot] = true
            changed = true
        }
    }
    return changed
}

internal inline fun applyTerrainTransform(
    slot: Int,
    desired: TerrainAffineTransform,
    applied: Array<TerrainAffineTransform>,
    updateTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
): Boolean {
    val prev = applied[slot]
    if (prev == desired) return false
    applied[slot] = desired
    updateTransform(slot, desired)
    return prev.offsetU != desired.offsetU || prev.offsetV != desired.offsetV
}

internal inline fun reconcileTerrainPbrLayers(
    info: TerrainInfo,
    state: TerrainPbrLayerState,
    requestMaterial: (UUID) -> Unit,
    peekMaterial: (UUID) -> GltfMaterial?,
    resolveDetailSlice: (UUID) -> ByteArray?,
    resolveNormalSlice: (UUID) -> ByteArray?,
    resolveMrSlice: (UUID) -> ByteArray?,
    uploadDetailSlice: (slot: Int, rgba: ByteArray) -> Unit,
    uploadNormalSlice: (slot: Int, rgba: ByteArray) -> Unit,
    uploadMrSlice: (slot: Int, rgba: ByteArray) -> Unit,
    updateDetailUse: (BooleanArray) -> Unit,
    updateNormalUse: (BooleanArray) -> Unit,
    updateMrUse: (BooleanArray) -> Unit,
    updateFallbackColor: (slot: Int, r: Float, g: Float, b: Float) -> Unit,
    updateBaseColorFactor: (slot: Int, r: Float, g: Float, b: Float) -> Unit,
    updateRoughnessFactors: (FloatArray) -> Unit,
    updateMetallicFactors: (FloatArray) -> Unit,
    updateNormalScales: (FloatArray) -> Unit,
    updateOcclusionStrengths: (FloatArray) -> Unit,
    updateBaseTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateBaseOffsets: (Array<TerrainAffineTransform>) -> Unit,
    updateNormalTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateNormalOffsets: (Array<TerrainAffineTransform>) -> Unit,
    updateMrTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit,
    updateMrOffsets: (Array<TerrainAffineTransform>) -> Unit,
    onUnbindTexture: (UUID) -> Unit = {},
    resolveOcclusionSlice: (UUID) -> ByteArray? = { null },
    uploadOcclusionSlice: (slot: Int, rgba: ByteArray) -> Unit = { _, _ -> },
    updateOcclusionUse: (FloatArray) -> Unit = {},
    updateOcclusionTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit = { _, _ -> },
    updateOcclusionOffsets: (Array<TerrainAffineTransform>) -> Unit = {},
    resolveEmissiveSlice: (UUID) -> ByteArray? = { null },
    uploadEmissiveSlice: (slot: Int, rgba: ByteArray) -> Unit = { _, _ -> },
    updateEmissiveUse: (BooleanArray) -> Unit = {},
    updateEmissiveFactor: (slot: Int, r: Float, g: Float, b: Float) -> Unit = { _, _, _, _ -> },
    updateEmissiveTransform: (slot: Int, transform: TerrainAffineTransform) -> Unit = { _, _ -> },
    updateEmissiveOffsets: (Array<TerrainAffineTransform>) -> Unit = {},
    pbrEnabled: Boolean = true,
    allowSecondaryMaps: Boolean = true,
    rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
    hasMrCompanionSlice: (slot: Int) -> Boolean = { true },
    hasOcclusionCompanionSlice: (slot: Int) -> Boolean = { true },
) {
    val effectiveAllowSecondaryMaps =
        allowSecondaryMaps && !shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false)
    var detailUseChanged = false
    var normalUseChanged = false
    var mrUseChanged = false
    var occlusionUseChanged = false
    var emissiveUseChanged = false
    var roughnessChanged = false
    var metallicChanged = false
    var normalScaleChanged = false
    var occlusionChanged = false
    var baseOffsetsChanged = false
    var normalOffsetsChanged = false
    var mrOffsetsChanged = false
    var occlusionOffsetsChanged = false
    var emissiveOffsetsChanged = false

    for (i in 0..3) {
        val rawMatId = if (pbrEnabled) {
            resolveTerrainTextureId(info.materialIds.getOrNull(i))
        } else {
            null
        }
        if (state.activeMaterialIds[i] != rawMatId) {
            state.activeMaterialIds[i] = rawMatId
            state.resolvedMaterials[i] = null
        }
        val mat: GltfMaterial? = if (rawMatId != null) {
            state.resolvedMaterials[i] ?: run {
                requestMaterial(rawMatId)
                peekMaterial(rawMatId)?.also { state.resolvedMaterials[i] = it }
            }
        } else {
            null
        }
        val regionXform = info.materialTransforms.getOrNull(i) ?: TERRAIN_IDENTITY_TRANSFORM

        val desiredDetailId: UUID?
        val desiredFallbackR: Float
        val desiredFallbackG: Float
        val desiredFallbackB: Float
        val desiredFactorR: Float
        val desiredFactorG: Float
        val desiredFactorB: Float
        val desiredEmissiveR: Float
        val desiredEmissiveG: Float
        val desiredEmissiveB: Float
        val desiredRoughness: Float
        val desiredMetallic: Float
        val desiredNormalScale: Float
        val desiredOcclusion: Float
        val desiredNormalId: UUID?
        val desiredMrId: UUID?
        val desiredOccId: UUID?
        val desiredEmissiveId: UUID?
        val desiredBaseXform: TerrainAffineTransform
        val desiredNormalXform: TerrainAffineTransform
        val desiredMrXform: TerrainAffineTransform
        val desiredOccXform: TerrainAffineTransform
        val desiredEmissiveXform: TerrainAffineTransform

        if (mat != null) {
            val matBaseTex = resolveTerrainTextureId(mat.textures[TextureSlot.BASE_COLOR])
            if (matBaseTex != null) {
                desiredDetailId = matBaseTex
                val defFb = TERRAIN_LINEAR_FALLBACK_COLORS[i]
                desiredFallbackR = defFb[0]
                desiredFallbackG = defFb[1]
                desiredFallbackB = defFb[2]
                desiredFactorR = mat.baseColor.getOrElse(0) { 1f }
                desiredFactorG = mat.baseColor.getOrElse(1) { 1f }
                desiredFactorB = mat.baseColor.getOrElse(2) { 1f }
            } else {
                desiredDetailId = null
                desiredFallbackR = mat.baseColor.getOrElse(0) { 1f }
                desiredFallbackG = mat.baseColor.getOrElse(1) { 1f }
                desiredFallbackB = mat.baseColor.getOrElse(2) { 1f }
                desiredFactorR = 1f
                desiredFactorG = 1f
                desiredFactorB = 1f
            }
            val emissiveFactor = resolveTerrainEmissiveFactor(mat.emissive, mat.emissiveStrength)
            desiredEmissiveR = emissiveFactor[0]
            desiredEmissiveG = emissiveFactor[1]
            desiredEmissiveB = emissiveFactor[2]
            desiredRoughness = mat.roughnessFactor
            desiredMetallic = mat.metallicFactor
            desiredNormalScale = mat.normalScale
            desiredNormalId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.NORMAL])
            } else {
                null
            }
            desiredMrId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.METALLIC_ROUGHNESS])
            } else {
                null
            }
            desiredOccId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.OCCLUSION])
            } else {
                null
            }
            desiredEmissiveId = if (effectiveAllowSecondaryMaps) {
                resolveTerrainTextureId(mat.textures[TextureSlot.EMISSIVE])
            } else {
                null
            }
            desiredOcclusion = if (desiredOccId != null) mat.occlusionStrength else 0f
            if (state.appliedTransformMaterials[i] !== mat || state.appliedRegionTransforms[i] != regionXform) {
                desiredBaseXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.BASE_COLOR] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredNormalXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.NORMAL] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredMrXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.METALLIC_ROUGHNESS] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredOccXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.OCCLUSION] ?: TERRAIN_IDENTITY_TRANSFORM)
                desiredEmissiveXform = composeTerrainTransform(regionXform, mat.transforms[TextureSlot.EMISSIVE] ?: TERRAIN_IDENTITY_TRANSFORM)
                state.appliedTransformMaterials[i] = mat
                state.appliedRegionTransforms[i] = regionXform
            } else {
                desiredBaseXform = state.appliedBaseTransforms[i]
                desiredNormalXform = state.appliedNormalTransforms[i]
                desiredMrXform = state.appliedMrTransforms[i]
                desiredOccXform = state.appliedOcclusionTransforms[i]
                desiredEmissiveXform = state.appliedEmissiveTransforms[i]
            }
        } else {
            desiredDetailId = resolveTerrainTextureId(info.detailTextureIds.getOrNull(i))
            val defFb = TERRAIN_LINEAR_FALLBACK_COLORS[i]
            desiredFallbackR = defFb[0]
            desiredFallbackG = defFb[1]
            desiredFallbackB = defFb[2]
            desiredFactorR = 1f
            desiredFactorG = 1f
            desiredFactorB = 1f
            desiredEmissiveR = 0f
            desiredEmissiveG = 0f
            desiredEmissiveB = 0f
            desiredRoughness = TERRAIN_LEGACY_ROUGHNESS
            desiredMetallic = TERRAIN_LEGACY_METALLIC
            desiredNormalScale = 1f
            desiredOcclusion = 0f
            desiredNormalId = null
            desiredMrId = null
            desiredOccId = null
            desiredEmissiveId = null
            desiredBaseXform = TerrainAffineTransform.IDENTITY
            desiredNormalXform = TerrainAffineTransform.IDENTITY
            desiredMrXform = TerrainAffineTransform.IDENTITY
            desiredOccXform = TerrainAffineTransform.IDENTITY
            desiredEmissiveXform = TerrainAffineTransform.IDENTITY
            state.appliedTransformMaterials[i] = null
            state.appliedRegionTransforms[i] = TERRAIN_IDENTITY_TRANSFORM
        }

        val curFb = state.appliedFallbacks[i]
        if (curFb[0] != desiredFallbackR || curFb[1] != desiredFallbackG || curFb[2] != desiredFallbackB) {
            curFb[0] = desiredFallbackR
            curFb[1] = desiredFallbackG
            curFb[2] = desiredFallbackB
            updateFallbackColor(i, desiredFallbackR, desiredFallbackG, desiredFallbackB)
        }
        val curFactor = state.appliedBaseColorFactors[i]
        if (curFactor[0] != desiredFactorR || curFactor[1] != desiredFactorG || curFactor[2] != desiredFactorB) {
            curFactor[0] = desiredFactorR
            curFactor[1] = desiredFactorG
            curFactor[2] = desiredFactorB
            updateBaseColorFactor(i, desiredFactorR, desiredFactorG, desiredFactorB)
        }
        val curEmissive = state.appliedEmissiveFactors[i]
        if (curEmissive[0] != desiredEmissiveR || curEmissive[1] != desiredEmissiveG || curEmissive[2] != desiredEmissiveB) {
            curEmissive[0] = desiredEmissiveR
            curEmissive[1] = desiredEmissiveG
            curEmissive[2] = desiredEmissiveB
            updateEmissiveFactor(i, desiredEmissiveR, desiredEmissiveG, desiredEmissiveB)
        }
        if (state.appliedRoughness[i] != desiredRoughness) {
            state.appliedRoughness[i] = desiredRoughness
            roughnessChanged = true
        }
        if (state.appliedMetallic[i] != desiredMetallic) {
            state.appliedMetallic[i] = desiredMetallic
            metallicChanged = true
        }
        if (state.appliedNormalScale[i] != desiredNormalScale) {
            state.appliedNormalScale[i] = desiredNormalScale
            normalScaleChanged = true
        }
        if (state.appliedOcclusionStrength[i] != desiredOcclusion) {
            state.appliedOcclusionStrength[i] = desiredOcclusion
            occlusionChanged = true
        }
        if (applyTerrainTransform(i, desiredBaseXform, state.appliedBaseTransforms, updateBaseTransform)) {
            baseOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredNormalXform, state.appliedNormalTransforms, updateNormalTransform)) {
            normalOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredMrXform, state.appliedMrTransforms, updateMrTransform)) {
            mrOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredOccXform, state.appliedOcclusionTransforms, updateOcclusionTransform)) {
            occlusionOffsetsChanged = true
        }
        if (applyTerrainTransform(i, desiredEmissiveXform, state.appliedEmissiveTransforms, updateEmissiveTransform)) {
            emissiveOffsetsChanged = true
        }

        // Reconcile sRGB detail / baseColor slice for layer i.
        val effectiveDetailId = resolveRlvaTerrainDetailTextureId(desiredDetailId, rlvaCameraTextureOverride)
        if (reconcileTerrainSlice(i, effectiveDetailId, state.detailApplied, state.detailIds, resolveDetailSlice, uploadDetailSlice, onUnbindTexture)) {
            detailUseChanged = true
        }

        // Reconcile linear normal map slice for layer i.
        if (reconcileTerrainSlice(i, desiredNormalId, state.normalApplied, state.normalIds, resolveNormalSlice, uploadNormalSlice, onUnbindTexture)) {
            normalUseChanged = true
        }

        // Reconcile linear metallic-roughness-AO map slice for layer i.
        val mrChanged = reconcileTerrainSlice(i, desiredMrId, state.mrApplied, state.mrIds, resolveMrSlice, uploadMrSlice, onUnbindTexture)
        if (mrChanged) {
            mrUseChanged = true
            // If MR just uploaded after a moderate trim cleared occAlphaSlices, invalidate
            // occlusionApplied so the companion occlusion channel re-fetches and composites cleanly.
            if (state.mrApplied[i] && state.occlusionApplied[i] && !hasOcclusionCompanionSlice(i)) {
                state.occlusionApplied[i] = false
            }
        }

        // Reconcile ambient occlusion for layer i:
        // 0 = none, 1 = packed ORM (reuses uMrArray mr.r), 2 = separate uMrArray.a slice.
        val isPackedOrm = desiredOccId != null &&
            desiredMrId != null &&
            desiredOccId == desiredMrId &&
            desiredOccXform == desiredMrXform
        val separateOccId = if (desiredOccId != null && !isPackedOrm) desiredOccId else null
        val occChanged = reconcileTerrainSlice(i, separateOccId, state.occlusionApplied, state.occlusionIds, resolveOcclusionSlice, uploadOcclusionSlice, onUnbindTexture)
        if (occChanged && state.occlusionApplied[i] && state.mrApplied[i] && !hasMrCompanionSlice(i)) {
            // Separate occlusion just uploaded after a moderate trim cleared mrRgbSlices; re-fetch
            // the companion MR channel so RGB is not left overwritten with white.
            state.mrApplied[i] = false
            mrUseChanged = true
            val _ = reconcileTerrainSlice(i, desiredMrId, state.mrApplied, state.mrIds, resolveMrSlice, uploadMrSlice, onUnbindTexture)
        }
        val desiredOcclusionUse = when {
            desiredOcclusion <= 0f || desiredOccId == null -> 0f
            isPackedOrm && state.mrApplied[i] -> 1f
            !isPackedOrm && state.occlusionApplied[i] -> 2f
            else -> 0f
        }
        if (state.appliedOcclusionUse[i] != desiredOcclusionUse) {
            state.appliedOcclusionUse[i] = desiredOcclusionUse
            occlusionUseChanged = true
        }

        // Reconcile sRGB emissive map slice for layer i.
        if (reconcileTerrainSlice(i, desiredEmissiveId, state.emissiveApplied, state.emissiveIds, resolveEmissiveSlice, uploadEmissiveSlice, onUnbindTexture)) {
            emissiveUseChanged = true
        }
    }

    if (detailUseChanged) updateDetailUse(state.detailApplied)
    if (normalUseChanged) updateNormalUse(state.normalApplied)
    if (mrUseChanged) updateMrUse(state.mrApplied)
    if (occlusionUseChanged) updateOcclusionUse(state.appliedOcclusionUse)
    if (emissiveUseChanged) updateEmissiveUse(state.emissiveApplied)
    if (roughnessChanged) updateRoughnessFactors(state.appliedRoughness)
    if (metallicChanged) updateMetallicFactors(state.appliedMetallic)
    if (normalScaleChanged) updateNormalScales(state.appliedNormalScale)
    if (occlusionChanged) updateOcclusionStrengths(state.appliedOcclusionStrength)
    if (baseOffsetsChanged) updateBaseOffsets(state.appliedBaseTransforms)
    if (normalOffsetsChanged) updateNormalOffsets(state.appliedNormalTransforms)
    if (mrOffsetsChanged) updateMrOffsets(state.appliedMrTransforms)
    if (occlusionOffsetsChanged) updateOcclusionOffsets(state.appliedOcclusionTransforms)
    if (emissiveOffsetsChanged) updateEmissiveOffsets(state.appliedEmissiveTransforms)
}

internal fun resetTerrainPbrCaches(
    state: TerrainPbrLayerState,
    onUnbindTexture: (UUID) -> Unit = {},
    resetSliceCache: () -> Unit = {},
    isMaterialAlive: () -> Boolean = { true },
    setFloat3: (name: String, x: Float, y: Float, z: Float) -> Unit,
    setFloat4: (name: String, x: Float, y: Float, z: Float, w: Float) -> Unit,
) {
    resetSliceCache()
    state.clearAll(onUnbindTexture)
    if (!isMaterialAlive()) return
    for (i in 0..3) {
        setFloat3("uEmissiveFactor$i", 0f, 0f, 0f)
        setFloat4("uOcclusionXform$i", 1f, 0f, 0f, 1f)
        setFloat4("uEmissiveXform$i", 1f, 0f, 0f, 1f)
    }
    setFloat4("uOcclusionOffset01", 0f, 0f, 0f, 0f)
    setFloat4("uOcclusionOffset23", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveOffset01", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveOffset23", 0f, 0f, 0f, 0f)
    setFloat4("uDetailUse", 0f, 0f, 0f, 0f)
    setFloat4("uNormalUse", 0f, 0f, 0f, 0f)
    setFloat4("uMrUse", 0f, 0f, 0f, 0f)
    setFloat4("uOcclusionUse", 0f, 0f, 0f, 0f)
    setFloat4("uEmissiveUse", 0f, 0f, 0f, 0f)
}

internal fun linearizeTerrainFallbackColor(srgb: FloatArray): FloatArray = floatArrayOf(
    DynamicSH.srgbToLinear(srgb[0].toDouble()).toFloat(),
    DynamicSH.srgbToLinear(srgb[1].toDouble()).toFloat(),
    DynamicSH.srgbToLinear(srgb[2].toDouble()).toFloat(),
)

internal fun <T : Any> rebindTerrainArraySamplers(
    detailArray: T?,
    defaultDetailArray: T,
    normalArray: T?,
    defaultNormalArray: T,
    mrArray: T?,
    defaultMrArray: T,
    emissiveArray: T?,
    defaultEmissiveArray: T,
    isTextureAlive: (T) -> Boolean = { true },
    bindSampler: (paramName: String, texture: T) -> Unit,
) {
    val activeDetail = detailArray?.takeIf(isTextureAlive) ?: defaultDetailArray
    if (isTextureAlive(activeDetail)) bindSampler("uDetailArray", activeDetail)
    val activeNormal = normalArray?.takeIf(isTextureAlive) ?: defaultNormalArray
    if (isTextureAlive(activeNormal)) bindSampler("uNormalArray", activeNormal)
    val activeMr = mrArray?.takeIf(isTextureAlive) ?: defaultMrArray
    if (isTextureAlive(activeMr)) bindSampler("uMrArray", activeMr)
    val activeEmissive = emissiveArray?.takeIf(isTextureAlive) ?: defaultEmissiveArray
    if (isTextureAlive(activeEmissive)) bindSampler("uEmissiveArray", activeEmissive)
}
