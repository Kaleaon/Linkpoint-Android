package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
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
 * Shader channel-mask constants for `uSheenChannelMask` in `pbr_lit_ext_channels.glsl`:
 * bit 0 (`1f`) = sRGB RGB -> `material.sheenColor`, bit 1 (`2f`) = linear A -> `material.sheenRoughness`.
 */
object SheenChannelMask {
    const val NONE: Float = 0f
    const val SHEEN_COLOR: Float = 1f
    const val COLOR: Float = SHEEN_COLOR
    const val SHEEN_ROUGHNESS: Float = 2f
    const val ROUGHNESS: Float = SHEEN_ROUGHNESS
    const val SHEEN_COLOR_AND_ROUGHNESS: Float = 3f
    const val COLOR_AND_ROUGHNESS: Float = SHEEN_COLOR_AND_ROUGHNESS
}

/**
 * Cache key for a CPU-composited `RGBA8` (`TextureUsage.SRGB_COLOR`) split `KHR_materials_sheen`
 * (`sheenColorTexture` sRGB RGB + `sheenRoughnessTexture` linear A) texture pair.
 */
data class SplitSheenKey(
    val sheenColorTextureId: UUID,
    val sheenColorTransform: TextureTransform,
    val sheenRoughnessTextureId: UUID,
    val sheenRoughnessTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun SplitSheenKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(sheenColorTextureId) ||
    isDisallowedSplitSpecularTextureId(sheenRoughnessTextureId)

/** True when this split-sheen entry depends on [sourceId] in either texture slot. */
fun SplitSheenKey.referencesSourceTexture(sourceId: UUID): Boolean = sheenColorTextureId == sourceId || sheenRoughnessTextureId == sourceId

/** True when either source texture in this key is a synthetic Local Texture UUID. */
fun SplitSheenKey.referencesLocalTexture(): Boolean = LocalTextureRegistry.isLocalTextureId(sheenColorTextureId) ||
    LocalTextureRegistry.isLocalTextureId(sheenRoughnessTextureId)

/** A repeating packed tile is valid for arbitrary UVs only when its baked transforms repeat at unit intervals. */
internal fun canPackSplitSheenTransforms(
    sheenColor: TextureTransform,
    sheenRoughness: TextureTransform,
): Boolean = sheenColor == sheenRoughness ||
    (isUnitPeriodicTransform(sheenColor) && isUnitPeriodicTransform(sheenRoughness))

internal fun canPackSheenTransforms(
    color: TextureTransform,
    roughness: TextureTransform,
): Boolean = canPackSplitSheenTransforms(color, roughness)

internal fun SplitSheenKey.hasUnsupportedTransforms(): Boolean = !canPackSplitSheenTransforms(sheenColorTransform, sheenRoughnessTransform)

/**
 * Output of [packSplitSheenRgba]: a bottom-up `RGBA8` (`TextureUsage.SRGB_COLOR`) [TextureData]
 * whose RGB channels come from `sheenColorTexture` (sRGB byte space) and whose alpha channel comes
 * from `sheenRoughnessTexture` (linear byte space).
 */
data class PackedSheenResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active sheen texture, UV transform, color-space flag, and shader channel
 * mask for a face.
 *
 * - When only one slot is populated or both slots share the same UUID and UV transform, binds the
 *   source texture directly on a zero-copy fast path with no CPU compositing.
 * - When both slots are populated with distinct UUIDs or distinct unit-periodic UV transforms,
 *   binds the cached packed `RGBA8` texture when ready (`mask = 3f`, `usesSrgb = true`), or falls
 *   back progressively to whichever source texture is already resident (`1f` sRGB color or `2f`
 *   linear roughness) while signaling [needsPacking].
 * - When distinct non-periodic UV transforms (rotated or fractional scales) cannot safely bake
 *   into a single repeating tile, rejects packing and keeps the primary sheen color map (`mask = 1f`).
 */
data class ProgressiveSheenSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usesSrgb: Boolean,
    val usingPackedRgba: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive sheen selection shared by `WorldRenderer` and Offline Build Studio.
 */
fun <T> resolveProgressiveSheen(
    sheenColorTextureId: UUID?,
    sheenColorTransform: TextureTransform,
    sheenRoughnessTextureId: UUID?,
    sheenRoughnessTransform: TextureTransform,
    sheenColorTexture: T?,
    sheenRoughnessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSheenSelection<T> {
    val hasColor = sheenColorTextureId != null
    val hasRoughness = sheenRoughnessTextureId != null
    if (!hasColor && !hasRoughness) {
        return ProgressiveSheenSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SheenChannelMask.NONE,
            usesSrgb = false,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (hasColor && !hasRoughness) {
        return ProgressiveSheenSelection(
            texture = sheenColorTexture,
            transform = sheenColorTransform,
            channelMask = if (sheenColorTexture != null) {
                SheenChannelMask.SHEEN_COLOR
            } else {
                SheenChannelMask.NONE
            },
            usesSrgb = true,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (!hasColor && hasRoughness) {
        return ProgressiveSheenSelection(
            texture = sheenRoughnessTexture,
            transform = sheenRoughnessTransform,
            channelMask = if (sheenRoughnessTexture != null) {
                SheenChannelMask.SHEEN_ROUGHNESS
            } else {
                SheenChannelMask.NONE
            },
            usesSrgb = false,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    if (sheenColorTextureId == sheenRoughnessTextureId && sheenColorTransform == sheenRoughnessTransform) {
        val shared = sheenColorTexture ?: sheenRoughnessTexture
        return ProgressiveSheenSelection(
            texture = shared,
            transform = sheenColorTransform,
            channelMask = if (shared != null) {
                SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS
            } else {
                SheenChannelMask.NONE
            },
            usesSrgb = true,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    val canPack = canPackSplitSheenTransforms(sheenColorTransform, sheenRoughnessTransform)
    return when {
        canPack && packedTexture != null -> ProgressiveSheenSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS,
            usesSrgb = true,
            usingPackedRgba = true,
            needsPacking = false,
        )

        sheenColorTexture != null -> ProgressiveSheenSelection(
            texture = sheenColorTexture,
            transform = sheenColorTransform,
            channelMask = SheenChannelMask.SHEEN_COLOR,
            usesSrgb = true,
            usingPackedRgba = false,
            needsPacking = canPack,
        )

        sheenRoughnessTexture != null -> ProgressiveSheenSelection(
            texture = sheenRoughnessTexture,
            transform = sheenRoughnessTransform,
            channelMask = SheenChannelMask.SHEEN_ROUGHNESS,
            usesSrgb = false,
            usingPackedRgba = false,
            needsPacking = canPack,
        )

        else -> ProgressiveSheenSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SheenChannelMask.NONE,
            usesSrgb = true,
            usingPackedRgba = false,
            needsPacking = canPack,
        )
    }
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_sheen` (`sheenColorTexture` sRGB RGB +
 * `sheenRoughnessTexture` linear A) textures.
 *
 * Packs sRGB RGB from [sheenColorData] and linear alpha from [sheenRoughnessData] into a single
 * bottom-up `RGBA8` [TextureData] (`TextureUsage.SRGB_COLOR`) with an sRGB-correct mip chain built
 * via [TextureOps.buildSrgbMipChain].
 */
fun packSplitSheenRgba(
    sheenColorData: TextureData,
    sheenRoughnessData: TextureData,
    sheenColorTransform: TextureTransform = TextureTransform(),
    sheenRoughnessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
): PackedSheenResult? {
    val colorData = sheenColorData
    val roughnessData = sheenRoughnessData
    val colorTransform = sheenColorTransform
    val roughnessTransform = sheenRoughnessTransform
    if (!canPackSplitSheenTransforms(colorTransform, roughnessTransform)) return null
    if (colorData.pixelFormat != TexturePixelFormat.RGBA8 || roughnessData.pixelFormat != TexturePixelFormat.RGBA8) {
        return null
    }
    val cw = colorData.width
    val ch = colorData.height
    val rw = roughnessData.width
    val rh = roughnessData.height
    if (cw <= 0 || ch <= 0 || rw <= 0 || rh <= 0) return null
    val colorSrc = colorData.levels.firstOrNull() ?: return null
    val roughSrc = roughnessData.levels.firstOrNull() ?: return null
    if (colorSrc.size < cw * ch * 4 || roughSrc.size < rw * rh * 4) return null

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

    val bakeTransforms = colorTransform != roughnessTransform
    val outRgba = ByteArray(outW * outH * 4)

    if (!bakeTransforms && cw == outW && ch == outH && rw == outW && rh == outH &&
        !colorData.isTopDown && !roughnessData.isTopDown
    ) {
        var i = 0
        val totalBytes = outRgba.size
        while (i < totalBytes) {
            outRgba[i] = colorSrc[i]
            outRgba[i + 1] = colorSrc[i + 1]
            outRgba[i + 2] = colorSrc[i + 2]
            outRgba[i + 3] = roughSrc[i + 3]
            i += 4
        }
    } else {
        val colorCos = cos(colorTransform.rotation.toDouble()).toFloat()
        val colorSin = sin(colorTransform.rotation.toDouble()).toFloat()
        val roughCos = cos(roughnessTransform.rotation.toDouble()).toFloat()
        val roughSin = sin(roughnessTransform.rotation.toDouble()).toFloat()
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
                    val cKuvX = u * colorTransform.scaleU
                    val cKuvY = v * colorTransform.scaleV
                    cu = cKuvX * colorCos + cKuvY * colorSin + colorTransform.offsetU
                    cv = -cKuvX * colorSin + cKuvY * colorCos + colorTransform.offsetV

                    val rKuvX = u * roughnessTransform.scaleU
                    val rKuvY = v * roughnessTransform.scaleV
                    ru = rKuvX * roughCos + rKuvY * roughSin + roughnessTransform.offsetU
                    rv = -rKuvX * roughSin + rKuvY * roughCos + roughnessTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    ru = u
                    rv = v
                }

                val dst = (y * outW + x) * 4
                sampleLinearBilinearRgb(
                    src = colorSrc,
                    width = cw,
                    height = ch,
                    isTopDown = colorData.isTopDown,
                    u = cu,
                    v = cv,
                    dst = outRgba,
                    dstOffset = dst,
                )
                outRgba[dst + 3] = sampleSplitPackBilinearChannel(
                    src = roughSrc,
                    width = rw,
                    height = rh,
                    stride = 4,
                    channelOffset = 3,
                    isTopDown = roughnessData.isTopDown,
                    u = ru,
                    v = rv,
                )
            }
        }
    }

    val compressedLevels = if (generateMipChain && blockCompressor != null && isSupportedSyntheticPbrCompressedFormat(targetPixelFormat)) {
        val topDown = flipBottomUpRgbaToTopDown(outRgba, outW, outH)
        compressSyntheticPbrMipChain(
            rgbaTopDown = topDown,
            width = outW,
            height = outH,
            targetFormat = targetPixelFormat,
            usage = TextureUsage.SRGB_COLOR,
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
            TextureOps.buildSrgbMipChain(outRgba, outW, outH)
        } else {
            listOf(outRgba)
        }
        outputPixelFormat = TexturePixelFormat.RGBA8
        outputIsTopDown = false
    }
    val totalBytes = computeMipChainBytes(levels)
    val packedData = TextureData(
        width = outW,
        height = outH,
        hasAlpha = true,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = outputPixelFormat,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = outputIsTopDown,
    )
    return PackedSheenResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else colorTransform,
        estimatedBytes = totalBytes,
    )
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed `RGBA8` (`TextureUsage.SRGB_COLOR`)
 * split `KHR_materials_sheen` textures.
 */
class SplitSheenPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
) : PbrPackCacheBase<SplitSheenKey, PackedSheenResult>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    workerScope = workerScope,
    ownsScope = ownsScope,
    workerPermitLimiter = workerPermitLimiter,
    targetPixelFormat = targetPixelFormat,
    blockCompressor = blockCompressor,
    fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
    isDisallowedKey = { it.hasDisallowedTextureId() || it.hasUnsupportedTransforms() },
    referencesSourceTexture = { key, sourceId -> key.referencesSourceTexture(sourceId) },
    referencesLocalTexture = { it.referencesLocalTexture() },
    estimatedBytesOf = { it.estimatedBytes },
) {
    override fun getOrEnqueue(
        key: SplitSheenKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitSheenKey) -> Unit)?,
    ): PackedSheenResult? = enqueueOrGet(key = key, onReady = onReady) { k ->
        val colorData = fetchUncompressed(k.sheenColorTextureId, k.targetMaxDimension)
        val roughnessData = if (k.sheenRoughnessTextureId == k.sheenColorTextureId) {
            colorData
        } else {
            fetchUncompressed(k.sheenRoughnessTextureId, k.targetMaxDimension)
        }
        if (colorData != null && roughnessData != null) {
            val (targetFormat, compressor) = activeCompression()
            packSplitSheenRgba(
                sheenColorData = colorData,
                sheenRoughnessData = roughnessData,
                sheenColorTransform = k.sheenColorTransform,
                sheenRoughnessTransform = k.sheenRoughnessTransform,
                maxDimension = k.targetMaxDimension,
                targetPixelFormat = targetFormat,
                blockCompressor = compressor,
            )
        } else {
            null
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SHEEN_PACK_BYTES
    }
}
