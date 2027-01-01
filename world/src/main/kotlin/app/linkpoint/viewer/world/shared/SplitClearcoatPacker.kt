package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shader channel-mask constants for `uClearcoatChannelMask` in `pbr_lit_ext_channels.glsl`:
 * bit 0 (`1f`) = R -> `material.clearCoat`, bit 1 (`2f`) = G -> `material.clearCoatRoughness`.
 */
object ClearcoatChannelMask {
    const val NONE: Float = 0f
    const val CLEARCOAT: Float = 1f
    const val CLEARCOAT_ROUGHNESS: Float = 2f
    const val ROUGHNESS: Float = CLEARCOAT_ROUGHNESS
    const val CLEARCOAT_AND_ROUGHNESS: Float = 3f
}

/**
 * Cache key for a CPU-composited linear `RG8` split `KHR_materials_clearcoat`
 * (`clearcoatTexture` R + `clearcoatRoughnessTexture` G) texture pair.
 */
data class SplitClearcoatKey(
    val clearcoatTextureId: UUID,
    val clearcoatTransform: TextureTransform,
    val clearcoatRoughnessTextureId: UUID,
    val clearcoatRoughnessTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun SplitClearcoatKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(clearcoatTextureId) ||
    isDisallowedSplitSpecularTextureId(clearcoatRoughnessTextureId)

/** True when this split-clearcoat entry depends on [sourceId] in either texture slot. */
fun SplitClearcoatKey.referencesSourceTexture(sourceId: UUID): Boolean = clearcoatTextureId == sourceId || clearcoatRoughnessTextureId == sourceId

/** True when either source texture in this key is a synthetic Local Texture UUID. */
fun SplitClearcoatKey.referencesLocalTexture(): Boolean = LocalTextureRegistry.isLocalTextureId(clearcoatTextureId) ||
    LocalTextureRegistry.isLocalTextureId(clearcoatRoughnessTextureId)

/** A repeating packed tile is valid for arbitrary UVs only when its baked transforms repeat at unit intervals. */
internal fun canPackSplitClearcoatTransforms(
    clearcoat: TextureTransform,
    clearcoatRoughness: TextureTransform,
): Boolean = clearcoat == clearcoatRoughness ||
    (isUnitPeriodicTransform(clearcoat) && isUnitPeriodicTransform(clearcoatRoughness))

internal fun canPackClearcoatTransforms(
    clearcoat: TextureTransform,
    roughness: TextureTransform,
): Boolean = canPackSplitClearcoatTransforms(clearcoat, roughness)

internal fun SplitClearcoatKey.hasUnsupportedTransforms(): Boolean = !canPackSplitClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)

/**
 * Output of [packSplitClearcoatRg]: a bottom-up linear `RG8` [TextureData] whose R channel comes
 * from `clearcoatTexture` and whose G channel comes from `clearcoatRoughnessTexture`.
 */
data class PackedClearcoatResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active clearcoat texture, UV transform, and shader channel mask for a face.
 *
 * - When only one slot is populated or both slots share the same UUID and UV transform, binds the
 *   source texture directly on a zero-copy fast path with no CPU compositing.
 * - When both slots are populated with distinct UUIDs or distinct unit-periodic UV transforms,
 *   binds the cached packed linear `RG8` texture when ready (`mask = 3f`), or falls back
 *   progressively to whichever source texture is already resident (`1f` or `2f`) while signaling
 *   [needsPacking].
 * - When distinct non-periodic UV transforms (rotated or fractional scales) cannot safely bake
 *   into a single repeating tile, rejects packing and keeps the primary clearcoat map (`mask = 1f`).
 */
data class ProgressiveClearcoatSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usingPackedRg: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive clearcoat selection shared by `WorldRenderer` and Offline Build Studio.
 */
fun <T> resolveProgressiveClearcoat(
    clearcoatTextureId: UUID?,
    clearcoatTransform: TextureTransform,
    clearcoatRoughnessTextureId: UUID?,
    clearcoatRoughnessTransform: TextureTransform,
    clearcoatTexture: T?,
    clearcoatRoughnessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveClearcoatSelection<T> {
    val hasClearcoat = clearcoatTextureId != null
    val hasRoughness = clearcoatRoughnessTextureId != null
    if (!hasClearcoat && !hasRoughness) {
        return ProgressiveClearcoatSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = ClearcoatChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (hasClearcoat && !hasRoughness) {
        return ProgressiveClearcoatSelection(
            texture = clearcoatTexture,
            transform = clearcoatTransform,
            channelMask = if (clearcoatTexture != null) {
                ClearcoatChannelMask.CLEARCOAT
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (!hasClearcoat && hasRoughness) {
        return ProgressiveClearcoatSelection(
            texture = clearcoatRoughnessTexture,
            transform = clearcoatRoughnessTransform,
            channelMask = if (clearcoatRoughnessTexture != null) {
                ClearcoatChannelMask.CLEARCOAT_ROUGHNESS
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    if (clearcoatTextureId == clearcoatRoughnessTextureId && clearcoatTransform == clearcoatRoughnessTransform) {
        val shared = clearcoatTexture ?: clearcoatRoughnessTexture
        return ProgressiveClearcoatSelection(
            texture = shared,
            transform = clearcoatTransform,
            channelMask = if (shared != null) {
                ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS
            } else {
                ClearcoatChannelMask.NONE
            },
            usingPackedRg = false,
            needsPacking = false,
        )
    }
    val canPack = canPackSplitClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)
    return when {
        canPack && packedTexture != null -> ProgressiveClearcoatSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
            usingPackedRg = true,
            needsPacking = false,
        )

        clearcoatTexture != null -> ProgressiveClearcoatSelection(
            texture = clearcoatTexture,
            transform = clearcoatTransform,
            channelMask = ClearcoatChannelMask.CLEARCOAT,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        clearcoatRoughnessTexture != null -> ProgressiveClearcoatSelection(
            texture = clearcoatRoughnessTexture,
            transform = clearcoatRoughnessTransform,
            channelMask = ClearcoatChannelMask.CLEARCOAT_ROUGHNESS,
            usingPackedRg = false,
            needsPacking = canPack,
        )

        else -> ProgressiveClearcoatSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = ClearcoatChannelMask.NONE,
            usingPackedRg = false,
            needsPacking = canPack,
        )
    }
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_clearcoat` (`clearcoatTexture` R +
 * `clearcoatRoughnessTexture` G) textures.
 *
 * Packs linear R from [clearcoatData] and linear G from [clearcoatRoughnessData] into a single
 * bottom-up `RG8` [TextureData] with a linear box-filter mip chain.
 */
fun packSplitClearcoatRg(
    clearcoatData: TextureData,
    clearcoatRoughnessData: TextureData,
    clearcoatTransform: TextureTransform = TextureTransform(),
    clearcoatRoughnessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RG8,
    blockCompressor: TextureBlockCompressor? = null,
): PackedClearcoatResult? {
    if (!canPackSplitClearcoatTransforms(clearcoatTransform, clearcoatRoughnessTransform)) return null
    val ccStride = pixelByteStride(clearcoatData.pixelFormat) ?: return null
    val roughStride = pixelByteStride(clearcoatRoughnessData.pixelFormat) ?: return null
    val cw = clearcoatData.width
    val ch = clearcoatData.height
    val rw = clearcoatRoughnessData.width
    val rh = clearcoatRoughnessData.height
    if (cw <= 0 || ch <= 0 || rw <= 0 || rh <= 0) return null
    val ccSrc = clearcoatData.levels.firstOrNull() ?: return null
    val roughSrc = clearcoatRoughnessData.levels.firstOrNull() ?: return null
    if (ccSrc.size < cw * ch * ccStride || roughSrc.size < rw * rh * roughStride) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(cw, rw)
    val rawH = max(ch, rh)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = clearcoatTransform != clearcoatRoughnessTransform
    val outRg = ByteArray(outW * outH * 2)

    if (!bakeTransforms && cw == outW && ch == outH && rw == outW && rh == outH &&
        !clearcoatData.isTopDown && !clearcoatRoughnessData.isTopDown
    ) {
        var cOff = 0
        var rOff = 0
        var oOff = 0
        val pixelCount = outW * outH
        for (p in 0 until pixelCount) {
            outRg[oOff] = ccSrc[cOff]
            outRg[oOff + 1] = roughSrc[rOff + 1]
            cOff += ccStride
            rOff += roughStride
            oOff += 2
        }
    } else {
        val ccCos = cos(clearcoatTransform.rotation.toDouble()).toFloat()
        val ccSin = sin(clearcoatTransform.rotation.toDouble()).toFloat()
        val roughCos = cos(clearcoatRoughnessTransform.rotation.toDouble()).toFloat()
        val roughSin = sin(clearcoatRoughnessTransform.rotation.toDouble()).toFloat()
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val cu: Float
                val cv: Float
                val ru: Float
                val rv: Float
                if (bakeTransforms) {
                    val cKuvX = u * clearcoatTransform.scaleU
                    val cKuvY = v * clearcoatTransform.scaleV
                    cu = cKuvX * ccCos + cKuvY * ccSin + clearcoatTransform.offsetU
                    cv = -cKuvX * ccSin + cKuvY * ccCos + clearcoatTransform.offsetV

                    val rKuvX = u * clearcoatRoughnessTransform.scaleU
                    val rKuvY = v * clearcoatRoughnessTransform.scaleV
                    ru = rKuvX * roughCos + rKuvY * roughSin + clearcoatRoughnessTransform.offsetU
                    rv = -rKuvX * roughSin + rKuvY * roughCos + clearcoatRoughnessTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    ru = u
                    rv = v
                }

                val dst = (y * outW + x) * 2
                outRg[dst] = sampleSplitPackBilinearChannel(
                    src = ccSrc,
                    width = cw,
                    height = ch,
                    stride = ccStride,
                    channelOffset = 0,
                    isTopDown = clearcoatData.isTopDown,
                    u = cu,
                    v = cv,
                )
                outRg[dst + 1] = sampleSplitPackBilinearChannel(
                    src = roughSrc,
                    width = rw,
                    height = rh,
                    stride = roughStride,
                    channelOffset = 1,
                    isTopDown = clearcoatRoughnessData.isTopDown,
                    u = ru,
                    v = rv,
                )
            }
        }
    }

    val compressedLevels = if (generateMipChain && blockCompressor != null && isSupportedSyntheticPbrCompressedFormat(targetPixelFormat)) {
        val topDownRgba = expandBottomUpRg8ToTopDownRgba8(outRg, outW, outH)
        compressSyntheticPbrMipChain(
            rgbaTopDown = topDownRgba,
            width = outW,
            height = outH,
            targetFormat = targetPixelFormat,
            usage = TextureUsage.LINEAR_DATA,
            blockCompressor = blockCompressor,
        )
    } else {
        null
    }
    val levels: List<ByteArray>
    val outputPixelFormat: TexturePixelFormat
    val outputIsTopDown: Boolean
    if (compressedLevels != null) {
        levels = compressedLevels
        outputPixelFormat = targetPixelFormat
        outputIsTopDown = true
    } else {
        levels = if (generateMipChain) {
            buildLinearRg8MipChain(outRg, outW, outH)
        } else {
            listOf(outRg)
        }
        outputPixelFormat = TexturePixelFormat.RG8
        outputIsTopDown = false
    }
    val totalBytes = computeMipChainBytes(levels)
    val packedData = TextureData(
        width = outW,
        height = outH,
        hasAlpha = false,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = outputPixelFormat,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = outputIsTopDown,
    )
    return PackedClearcoatResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else clearcoatTransform,
        estimatedBytes = totalBytes,
    )
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed linear `RG8` split
 * `KHR_materials_clearcoat` textures.
 */
class SplitClearcoatPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RG8,
    blockCompressor: TextureBlockCompressor? = null,
) {
    private val compressionLock = Any()
    private var activeTargetPixelFormat: TexturePixelFormat = targetPixelFormat
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    private val delegate = AsyncSplitPackCache<SplitClearcoatKey, PackedClearcoatResult>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        workerScope = workerScope,
        ownsScope = ownsScope,
        workerPermitLimiter = workerPermitLimiter,
        isDisallowedKey = { it.hasDisallowedTextureId() || it.hasUnsupportedTransforms() },
        estimatedBytesOf = { it.estimatedBytes },
    )

    val maxEntries: Int get() = delegate.maxEntries
    val maxBytes: Long get() = delegate.maxBytes
    val maxConcurrentWorkers: Int get() = delegate.maxConcurrentWorkers
    val readyGeneration: Long get() = delegate.readyGeneration
    val size: Int get() = delegate.size
    val totalBytes: Long get() = delegate.totalBytes
    internal val pendingJobCount: Int get() = delegate.pendingJobCount

    fun get(key: SplitClearcoatKey): PackedClearcoatResult? = delegate.get(key)

    fun put(
        key: SplitClearcoatKey,
        result: PackedClearcoatResult,
    ): List<SplitClearcoatKey> = delegate.put(key, result)

    fun getOrEnqueue(
        key: SplitClearcoatKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitClearcoatKey) -> Unit)? = null,
    ): PackedClearcoatResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val clearcoatData = fetchUncompressed(k.clearcoatTextureId, k.targetMaxDimension)
        val roughnessData = if (k.clearcoatRoughnessTextureId == k.clearcoatTextureId) {
            clearcoatData
        } else {
            fetchUncompressed(k.clearcoatRoughnessTextureId, k.targetMaxDimension)
        }
        if (clearcoatData != null && roughnessData != null) {
            val (targetFormat, compressor) = synchronized(compressionLock) {
                activeTargetPixelFormat to activeBlockCompressor
            }
            packSplitClearcoatRg(
                clearcoatData = clearcoatData,
                clearcoatRoughnessData = roughnessData,
                clearcoatTransform = k.clearcoatTransform,
                clearcoatRoughnessTransform = k.clearcoatRoughnessTransform,
                maxDimension = k.targetMaxDimension,
                targetPixelFormat = targetFormat,
                blockCompressor = compressor,
            )
        } else {
            null
        }
    }

    /**
     * Configures background block compression for newly packed split-clearcoat textures. Clears
     * cached entries and cancels stale in-flight jobs whenever the effective output pixel format
     * changes (e.g. across Filament <-> OpenGL ES backend swaps).
     */
    fun configureCompression(
        targetPixelFormat: TexturePixelFormat,
        blockCompressor: TextureBlockCompressor?,
    ) {
        val shouldClear = synchronized(compressionLock) {
            val previousEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = activeTargetPixelFormat,
                blockCompressor = activeBlockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RG8,
            )
            val nextEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = targetPixelFormat,
                blockCompressor = blockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RG8,
            )
            activeTargetPixelFormat = targetPixelFormat
            activeBlockCompressor = blockCompressor
            previousEffective != nextEffective
        }
        if (shouldClear) {
            clear()
        }
    }

    /**
     * Evicts all cached split-clearcoat results (and cancels any matching in-flight pack jobs)
     * whose [SplitClearcoatKey] references [sourceId] in either texture slot.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = delegate.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached split-clearcoat results (and cancels any matching in-flight pack jobs)
     * referencing any synthetic Local Texture UUID.
     */
    fun evictLocalTextures(): Int = delegate.evictWhere { it.referencesLocalTexture() }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        delegate.resize(newMaxEntries, newMaxBytes)
    }

    fun trimMemory(aggressive: Boolean) {
        delegate.trimMemory(aggressive)
    }

    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        delegate.updateWorkerConcurrency(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )
    }

    fun clear() {
        delegate.clear()
    }

    fun close() {
        delegate.close()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_CLEARCOAT_PACK_BYTES
    }
}
