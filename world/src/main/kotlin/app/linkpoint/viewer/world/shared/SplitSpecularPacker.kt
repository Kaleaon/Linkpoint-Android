package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpecularChannelMode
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
 * Cache key for a CPU-composited RGBA8 split `KHR_materials_specular` texture pair.
 */
data class SplitSpecularKey(
    val specularTextureId: UUID,
    val specularTextureTransform: TextureTransform,
    val specularColorTextureId: UUID,
    val specularColorTextureTransform: TextureTransform,
    val targetMaxDimension: Int,
)

/**
 * True for texture ids that must never be fetched or packed as a split-specular source: the null
 * UUID, a Bakes on Mesh sentinel, or a built-in invisible texture. A `SPLIT` key carrying one of
 * these in either slot has no real source texture for that channel, so packing is refused and
 * callers keep the progressive single-channel fallback instead of fetching a sentinel.
 */
fun isDisallowedSplitSpecularTextureId(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
    AvatarTextureSlots.isBomSentinel(id) ||
    AvatarTextureSlots.isInvisibleTexture(id)

/** True when either source id in this key is disallowed; see [isDisallowedSplitSpecularTextureId]. */
fun SplitSpecularKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(specularTextureId) ||
    isDisallowedSplitSpecularTextureId(specularColorTextureId)

/** True when this split-specular entry depends on [sourceId] in either texture slot. */
fun SplitSpecularKey.referencesSourceTexture(sourceId: UUID): Boolean = specularTextureId == sourceId || specularColorTextureId == sourceId

/** True when either source texture in this key is a synthetic Local Texture UUID. */
fun SplitSpecularKey.referencesLocalTexture(): Boolean = LocalTextureRegistry.isLocalTextureId(specularTextureId) ||
    LocalTextureRegistry.isLocalTextureId(specularColorTextureId)

/**
 * Output of [packSplitSpecularRgba]: a bottom-up `RGBA8` [TextureData] whose RGB channels come from
 * `specularColorTexture` (sRGB byte space) and whose alpha channel comes from `specularTexture`
 * (linear byte space).
 */
data class PackedSpecularResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active specular texture, UV transform, and shader channel mask for a face.
 *
 * - For single-channel (`ALPHA_ONLY`, `RGB_ONLY`) and `PACKED_RGBA` materials, selects the source
 *   texture directly on a zero-copy fast path with no CPU compositing.
 * - For `SPLIT` materials, selects the packed RGBA texture when ready (`mask = 3f`), or falls back
 *   progressively to whichever source texture is already resident (`RGB_ONLY` `2f` or `ALPHA_ONLY`
 *   `1f`), and signals [needsPacking] so callers can enqueue background compositing.
 */
data class ProgressiveSpecularSelection<T>(
    val texture: T?,
    val transform: TextureTransform,
    val channelMask: Float,
    val usingPackedRgba: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive specular selection shared by Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`).
 */
fun <T> resolveProgressiveSpecular(
    mode: SpecularChannelMode,
    specularTexture: T?,
    specularTransform: TextureTransform,
    specularColorTexture: T?,
    specularColorTransform: TextureTransform,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSpecularSelection<T> = when (mode) {
    SpecularChannelMode.NONE -> ProgressiveSpecularSelection(
        texture = null,
        transform = TextureTransform(),
        channelMask = SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.ALPHA_ONLY -> ProgressiveSpecularSelection(
        texture = specularTexture,
        transform = specularTransform,
        channelMask = if (specularTexture != null) SpecularChannelMode.MASK_ALPHA else SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.RGB_ONLY -> ProgressiveSpecularSelection(
        texture = specularColorTexture,
        transform = specularColorTransform,
        channelMask = if (specularColorTexture != null) SpecularChannelMode.MASK_RGB else SpecularChannelMode.MASK_NONE,
        usingPackedRgba = false,
        needsPacking = false,
    )

    SpecularChannelMode.PACKED_RGBA -> {
        val tex = specularColorTexture ?: specularTexture
        ProgressiveSpecularSelection(
            texture = tex,
            transform = specularColorTransform,
            channelMask = if (tex != null) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }

    SpecularChannelMode.SPLIT -> when {
        packedTexture != null -> ProgressiveSpecularSelection(
            texture = packedTexture,
            transform = packedTransform ?: TextureTransform(),
            channelMask = SpecularChannelMode.MASK_RGBA,
            usingPackedRgba = true,
            needsPacking = false,
        )

        specularColorTexture != null -> ProgressiveSpecularSelection(
            texture = specularColorTexture,
            transform = specularColorTransform,
            channelMask = SpecularChannelMode.MASK_RGB,
            usingPackedRgba = false,
            needsPacking = true,
        )

        specularTexture != null -> ProgressiveSpecularSelection(
            texture = specularTexture,
            transform = specularTransform,
            channelMask = SpecularChannelMode.MASK_ALPHA,
            usingPackedRgba = false,
            needsPacking = true,
        )

        else -> ProgressiveSpecularSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = true,
        )
    }
}

/**
 * Convenience overload deriving [SpecularChannelMode] and transforms directly from [ResolvedPbr].
 */
fun <T> resolveProgressiveSpecular(
    pbr: ResolvedPbr?,
    specularTexture: T?,
    specularColorTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSpecularSelection<T> {
    if (pbr == null) {
        return ProgressiveSpecularSelection(
            texture = null,
            transform = TextureTransform(),
            channelMask = SpecularChannelMode.MASK_NONE,
            usingPackedRgba = false,
            needsPacking = false,
        )
    }
    return resolveProgressiveSpecular(
        mode = pbr.specularChannelMode,
        specularTexture = specularTexture,
        specularTransform = pbr.specularTextureTransform,
        specularColorTexture = specularColorTexture,
        specularColorTransform = pbr.specularColorTextureTransform,
        packedTexture = packedTexture,
        packedTransform = packedTransform,
    )
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_specular` textures.
 *
 * Packs sRGB RGB from [colorData] (`specularColorTexture`) and linear alpha from [alphaData]
 * (`specularTexture`) into a single bottom-up `RGBA8` [TextureData] (suitable for `SRGB8_A8`
 * GPU upload).
 *
 * - Output dimensions are `(max(w1, w2), max(h1, h2))` proportionally clamped to [maxDimension].
 * - When [colorTransform] == [alphaTransform], transforms are not baked into pixels and
 *   [PackedSpecularResult.outputTransform] preserves the shared transform (taking a zero-resample
 *   byte-copy fast path when dimensions and row orientation also match).
 * - When [colorTransform] != [alphaTransform], each texture's `KHR_texture_transform` (matching
 *   `khrUv()` in both Filament and OpenGL ES shaders) is baked into the output texels and
 *   [PackedSpecularResult.outputTransform] is identity [TextureTransform].
 */
fun packSplitSpecularRgba(
    colorData: TextureData,
    alphaData: TextureData,
    colorTransform: TextureTransform = TextureTransform(),
    alphaTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
): PackedSpecularResult? {
    if (colorData.pixelFormat != TexturePixelFormat.RGBA8 || alphaData.pixelFormat != TexturePixelFormat.RGBA8) {
        return null
    }
    val cw = colorData.width
    val ch = colorData.height
    val aw = alphaData.width
    val ah = alphaData.height
    if (cw <= 0 || ch <= 0 || aw <= 0 || ah <= 0) return null
    val colorSrc = colorData.levels.firstOrNull() ?: return null
    val alphaSrc = alphaData.levels.firstOrNull() ?: return null
    if (colorSrc.size < cw * ch * 4 || alphaSrc.size < aw * ah * 4) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(cw, aw)
    val rawH = max(ch, ah)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = colorTransform != alphaTransform
    val outRgba = ByteArray(outW * outH * 4)

    if (!bakeTransforms && cw == outW && ch == outH && aw == outW && ah == outH &&
        !colorData.isTopDown && !alphaData.isTopDown
    ) {
        var i = 0
        val totalBytes = outRgba.size
        while (i < totalBytes) {
            outRgba[i] = colorSrc[i]
            outRgba[i + 1] = colorSrc[i + 1]
            outRgba[i + 2] = colorSrc[i + 2]
            outRgba[i + 3] = alphaSrc[i + 3]
            i += 4
        }
    } else {
        val colorCos = cos(colorTransform.rotation.toDouble()).toFloat()
        val colorSin = sin(colorTransform.rotation.toDouble()).toFloat()
        val alphaCos = cos(alphaTransform.rotation.toDouble()).toFloat()
        val alphaSin = sin(alphaTransform.rotation.toDouble()).toFloat()
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val cu: Float
                val cv: Float
                val au: Float
                val av: Float
                if (bakeTransforms) {
                    val cKuvX = u * colorTransform.scaleU
                    val cKuvY = v * colorTransform.scaleV
                    cu = cKuvX * colorCos + cKuvY * colorSin + colorTransform.offsetU
                    cv = -cKuvX * colorSin + cKuvY * colorCos + colorTransform.offsetV

                    val aKuvX = u * alphaTransform.scaleU
                    val aKuvY = v * alphaTransform.scaleV
                    au = aKuvX * alphaCos + aKuvY * alphaSin + alphaTransform.offsetU
                    av = -aKuvX * alphaSin + aKuvY * alphaCos + alphaTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    au = u
                    av = v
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
                    src = alphaSrc,
                    width = aw,
                    height = ah,
                    stride = 4,
                    channelOffset = 3,
                    isTopDown = alphaData.isTopDown,
                    u = au,
                    v = av,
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
    return PackedSpecularResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else colorTransform,
        estimatedBytes = totalBytes,
    )
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed split `KHR_materials_specular` RGBA8
 * textures, shared across Filament (`WorldRenderer`) and OpenGL ES 3.0 (`GlesWorldRenderer`).
 */
class SplitSpecularPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
) : PbrPackCacheBase<SplitSpecularKey, PackedSpecularResult>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    workerScope = workerScope,
    ownsScope = ownsScope,
    workerPermitLimiter = workerPermitLimiter,
    targetPixelFormat = targetPixelFormat,
    blockCompressor = blockCompressor,
    fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
    isDisallowedKey = { it.hasDisallowedTextureId() },
    referencesSourceTexture = { key, sourceId -> key.referencesSourceTexture(sourceId) },
    referencesLocalTexture = { it.referencesLocalTexture() },
    estimatedBytesOf = { it.estimatedBytes },
) {
    /**
     * Returns the cached [PackedSpecularResult] for [key] if resident, or enqueues a single
     * deduplicated background worker job that fetches both uncompressed RGBA8 source textures via
     * [fetchUncompressed], composites them with [packSplitSpecularRgba], and stores the result.
     */
    override fun getOrEnqueue(
        key: SplitSpecularKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((SplitSpecularKey) -> Unit)?,
    ): PackedSpecularResult? = enqueueOrGet(key = key, onReady = onReady) { k ->
        val (colorData, alphaData) = fetchTexturePairConcurrently(
            firstId = k.specularColorTextureId,
            secondId = k.specularTextureId,
            targetMaxDimension = k.targetMaxDimension,
            fetchUncompressed = fetchUncompressed,
        ) ?: return@enqueueOrGet null
        val (targetFormat, compressor) = activeCompression()
        packSplitSpecularRgba(
            colorData = colorData,
            alphaData = alphaData,
            colorTransform = k.specularColorTextureTransform,
            alphaTransform = k.specularTextureTransform,
            maxDimension = k.targetMaxDimension,
            targetPixelFormat = targetFormat,
            blockCompressor = compressor,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES
    }
}
