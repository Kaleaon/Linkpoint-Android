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
 * Shader channel-mask constants for `uDiffuseTransmissionChannelMask` in `prim_lit_ext*.mat`:
 * - Bit 0 (`1f`): linear `A` channel -> `material.diffuseTransmission`
 * - Bit 1 (`2f`): sRGB `RGB` channels -> `material.diffuseTransmissionColor`
 *
 * Shares the existing `uSheenMap` sampler (`sRGB RGB` + `linear A`) with zero additional samplers.
 */
object DiffuseTransmissionChannelMask {
    const val NONE: Float = 0f
    const val FACTOR: Float = 1f
    const val COLOR: Float = 2f
    const val FACTOR_AND_COLOR: Float = 3f

    fun hasFactor(mask: Float): Boolean = (mask.roundToInt() and 1) != 0

    fun hasColor(mask: Float): Boolean = (mask.roundToInt() and 2) != 0
}

/**
 * Cache key for a CPU-composited `RGBA8` split `KHR_materials_diffuse_transmission` texture
 * (`diffuseTransmissionColorTexture` sRGB RGB + `diffuseTransmissionTexture` linear A) sharing
 * the `uSheenMap` sampler on `prim_lit_ext*` / `prim_lit_ext_fl2*`.
 */
data class DiffuseTransmissionPackKey(
    val diffuseTransmissionColorTextureId: UUID,
    val diffuseTransmissionColorTransform: TextureTransform = TextureTransform(),
    val diffuseTransmissionTextureId: UUID,
    val diffuseTransmissionTransform: TextureTransform = TextureTransform(),
    val targetMaxDimension: Int,
)

/** True when either source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun DiffuseTransmissionPackKey.hasDisallowedTextureId(): Boolean = isDisallowedSplitSpecularTextureId(diffuseTransmissionColorTextureId) ||
    isDisallowedSplitSpecularTextureId(diffuseTransmissionTextureId)

/** True when this packed entry depends on [sourceId] for either source slot. */
fun DiffuseTransmissionPackKey.referencesSourceTexture(sourceId: UUID): Boolean = diffuseTransmissionColorTextureId == sourceId ||
    diffuseTransmissionTextureId == sourceId

/** True when either source texture in this key is a synthetic Local Texture UUID. */
fun DiffuseTransmissionPackKey.referencesLocalTexture(): Boolean = LocalTextureRegistry.isLocalTextureId(diffuseTransmissionColorTextureId) ||
    LocalTextureRegistry.isLocalTextureId(diffuseTransmissionTextureId)

/**
 * Returns `true` when the active diffuse-transmission color and factor UV transforms can be
 * represented by a single repeating packed tile (either identical, or both axis-aligned
 * integer-scale unit-periodic transforms).
 */
fun canPackDiffuseTransmissionTransforms(
    colorTransform: TextureTransform,
    factorTransform: TextureTransform,
): Boolean = colorTransform == factorTransform ||
    (isUnitPeriodicTransform(colorTransform) && isUnitPeriodicTransform(factorTransform))

internal fun DiffuseTransmissionPackKey.hasUnsupportedTransforms(): Boolean = !canPackDiffuseTransmissionTransforms(
    colorTransform = diffuseTransmissionColorTransform,
    factorTransform = diffuseTransmissionTransform,
)

/**
 * Output of [packDiffuseTransmissionRgba]: a bottom-up `RGBA8` [TextureData] whose `RGB` channels
 * come from `diffuseTransmissionColorTexture` (sRGB byte space) and whose `A` channel comes from
 * `diffuseTransmissionTexture` (linear byte space), with an sRGB-aware RGB + linear-A mip chain.
 */
data class PackedDiffuseTransmissionResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active `uSheenMap` binding, UV transforms, sRGB decode requirement,
 * and channel masks for sharing `uSheenMap` between `KHR_materials_sheen` and
 * `KHR_materials_diffuse_transmission` on `prim_lit_ext*` / `prim_lit_ext_fl2*`.
 */
data class ProgressiveSheenDiffuseTransmissionSelection<T>(
    val texture: T?,
    val sheenTransform: TextureTransform,
    val sheenChannelMask: Float,
    val diffuseTransmissionTransform: TextureTransform,
    val diffuseTransmissionChannelMask: Float,
    val usesSrgb: Boolean,
    val usingPackedTexture: Boolean,
    val needsPacking: Boolean,
    val sheenConflictFallback: Boolean,
)

/**
 * Pure-Kotlin progressive resolver for sharing `uSheenMap` between `KHR_materials_sheen` and
 * `KHR_materials_diffuse_transmission` with zero additional fragment samplers:
 *
 * - **Deterministic sheen-conflict policy**: when a face authors textured sheen
 *   ([sheenId] != `null` && [sheenChannelMask] > `0.5f`), sheen takes priority on `uSheenMap` and
 *   diffuse transmission falls back to scalar uniforms (`diffuseTransmissionChannelMask = 0f`,
 *   `sheenConflictFallback = true` whenever diffuse transmission textures were also authored).
 * - **Diffuse transmission only (single slot)**: binds the authored texture directly with zero
 *   CPU packing (`FACTOR` in linear space or `COLOR` in sRGB space).
 * - **Diffuse transmission shared UUID & transform**: binds the single sRGB texture directly with
 *   `FACTOR_AND_COLOR` (`3f`) and zero CPU packing.
 * - **Diffuse transmission split slots**: binds a CPU-packed `RGBA8` (`RGB` = sRGB color,
 *   `A` = linear factor) texture when ready, or falls back progressively to whichever source map
 *   is resident while requesting background packing when transforms are packable.
 */
fun <T> resolveProgressiveSheenOrDiffuseTransmission(
    sheenId: UUID?,
    sheenTransform: TextureTransform,
    sheenChannelMask: Float,
    sheenUsesSrgb: Boolean,
    sheenTexture: T?,
    diffuseTransmissionId: UUID?,
    diffuseTransmissionTransform: TextureTransform,
    diffuseTransmissionTexture: T?,
    diffuseTransmissionColorId: UUID?,
    diffuseTransmissionColorTransform: TextureTransform,
    diffuseTransmissionColorTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveSheenDiffuseTransmissionSelection<T> {
    val hasSheen = sheenId != null && sheenChannelMask > 0.5f
    val hasDtFactor = diffuseTransmissionId != null
    val hasDtColor = diffuseTransmissionColorId != null

    if (hasSheen || (!hasDtFactor && !hasDtColor)) {
        return ProgressiveSheenDiffuseTransmissionSelection(
            texture = if (hasSheen) sheenTexture else null,
            sheenTransform = if (hasSheen) sheenTransform else TextureTransform(),
            sheenChannelMask = if (hasSheen && sheenTexture != null) sheenChannelMask else 0f,
            diffuseTransmissionTransform = TextureTransform(),
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.NONE,
            usesSrgb = hasSheen && sheenUsesSrgb,
            usingPackedTexture = false,
            needsPacking = false,
            sheenConflictFallback = hasSheen && (hasDtFactor || hasDtColor),
        )
    }

    if (hasDtFactor && !hasDtColor) {
        return ProgressiveSheenDiffuseTransmissionSelection(
            texture = diffuseTransmissionTexture,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = diffuseTransmissionTransform,
            diffuseTransmissionChannelMask = if (diffuseTransmissionTexture != null) {
                DiffuseTransmissionChannelMask.FACTOR
            } else {
                DiffuseTransmissionChannelMask.NONE
            },
            usesSrgb = false,
            usingPackedTexture = false,
            needsPacking = false,
            sheenConflictFallback = false,
        )
    }

    if (!hasDtFactor && hasDtColor) {
        return ProgressiveSheenDiffuseTransmissionSelection(
            texture = diffuseTransmissionColorTexture,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = diffuseTransmissionColorTransform,
            diffuseTransmissionChannelMask = if (diffuseTransmissionColorTexture != null) {
                DiffuseTransmissionChannelMask.COLOR
            } else {
                DiffuseTransmissionChannelMask.NONE
            },
            usesSrgb = true,
            usingPackedTexture = false,
            needsPacking = false,
            sheenConflictFallback = false,
        )
    }

    if (diffuseTransmissionId == diffuseTransmissionColorId &&
        diffuseTransmissionTransform == diffuseTransmissionColorTransform
    ) {
        val shared = diffuseTransmissionColorTexture ?: diffuseTransmissionTexture
        return ProgressiveSheenDiffuseTransmissionSelection(
            texture = shared,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = diffuseTransmissionColorTransform,
            diffuseTransmissionChannelMask = if (shared != null) {
                DiffuseTransmissionChannelMask.FACTOR_AND_COLOR
            } else {
                DiffuseTransmissionChannelMask.NONE
            },
            usesSrgb = true,
            usingPackedTexture = false,
            needsPacking = false,
            sheenConflictFallback = false,
        )
    }

    val canPack = canPackDiffuseTransmissionTransforms(
        colorTransform = diffuseTransmissionColorTransform,
        factorTransform = diffuseTransmissionTransform,
    )
    return when {
        canPack && packedTexture != null -> ProgressiveSheenDiffuseTransmissionSelection(
            texture = packedTexture,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = packedTransform ?: TextureTransform(),
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
            usesSrgb = true,
            usingPackedTexture = true,
            needsPacking = false,
            sheenConflictFallback = false,
        )

        diffuseTransmissionColorTexture != null -> ProgressiveSheenDiffuseTransmissionSelection(
            texture = diffuseTransmissionColorTexture,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = diffuseTransmissionColorTransform,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.COLOR,
            usesSrgb = true,
            usingPackedTexture = false,
            needsPacking = canPack,
            sheenConflictFallback = false,
        )

        diffuseTransmissionTexture != null -> ProgressiveSheenDiffuseTransmissionSelection(
            texture = diffuseTransmissionTexture,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = diffuseTransmissionTransform,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR,
            usesSrgb = false,
            usingPackedTexture = false,
            needsPacking = canPack,
            sheenConflictFallback = false,
        )

        else -> ProgressiveSheenDiffuseTransmissionSelection(
            texture = null,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            diffuseTransmissionTransform = TextureTransform(),
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.NONE,
            usesSrgb = false,
            usingPackedTexture = false,
            needsPacking = canPack,
            sheenConflictFallback = false,
        )
    }
}

/**
 * Pure-Kotlin CPU compositor for split `KHR_materials_diffuse_transmission` textures
 * (`diffuseTransmissionColorTexture` sRGB RGB + `diffuseTransmissionTexture` linear A).
 *
 * Packs sRGB RGB from [diffuseTransmissionColorData] and linear A from [diffuseTransmissionData]
 * into a single bottom-up `RGBA8` [TextureData] with an sRGB-aware RGB + linear-A mip chain.
 */
fun packDiffuseTransmissionRgba(
    diffuseTransmissionColorData: TextureData,
    diffuseTransmissionData: TextureData,
    diffuseTransmissionColorTransform: TextureTransform = TextureTransform(),
    diffuseTransmissionTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
): PackedDiffuseTransmissionResult? {
    if (!canPackDiffuseTransmissionTransforms(diffuseTransmissionColorTransform, diffuseTransmissionTransform)) {
        return null
    }
    if (diffuseTransmissionColorData.pixelFormat != TexturePixelFormat.RGBA8 ||
        diffuseTransmissionData.pixelFormat != TexturePixelFormat.RGBA8
    ) {
        return null
    }
    val cw = diffuseTransmissionColorData.width
    val ch = diffuseTransmissionColorData.height
    val fw = diffuseTransmissionData.width
    val fh = diffuseTransmissionData.height
    if (cw <= 0 || ch <= 0 || fw <= 0 || fh <= 0) return null
    val colorSrc = diffuseTransmissionColorData.levels.firstOrNull() ?: return null
    val factorSrc = diffuseTransmissionData.levels.firstOrNull() ?: return null
    if (colorSrc.size < cw * ch * 4 || factorSrc.size < fw * fh * 4) return null

    val limit = maxDimension.coerceAtLeast(1)
    val rawW = max(cw, fw)
    val rawH = max(ch, fh)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val bakeTransforms = diffuseTransmissionColorTransform != diffuseTransmissionTransform
    val outRgba = ByteArray(outW * outH * 4)

    if (!bakeTransforms && cw == outW && ch == outH && fw == outW && fh == outH &&
        !diffuseTransmissionColorData.isTopDown && !diffuseTransmissionData.isTopDown
    ) {
        val pixelCount = outW * outH
        var off = 0
        for (p in 0 until pixelCount) {
            outRgba[off] = colorSrc[off]
            outRgba[off + 1] = colorSrc[off + 1]
            outRgba[off + 2] = colorSrc[off + 2]
            outRgba[off + 3] = factorSrc[off + 3]
            off += 4
        }
    } else {
        val cCos = if (bakeTransforms) cos(diffuseTransmissionColorTransform.rotation.toDouble()).toFloat() else 1f
        val cSin = if (bakeTransforms) sin(diffuseTransmissionColorTransform.rotation.toDouble()).toFloat() else 0f
        val fCos = if (bakeTransforms) cos(diffuseTransmissionTransform.rotation.toDouble()).toFloat() else 1f
        val fSin = if (bakeTransforms) sin(diffuseTransmissionTransform.rotation.toDouble()).toFloat() else 0f
        val invOutW = 1f / outW.toFloat()
        val invOutH = 1f / outH.toFloat()

        for (y in 0 until outH) {
            val v = (y + 0.5f) * invOutH
            for (x in 0 until outW) {
                val u = (x + 0.5f) * invOutW
                val cu: Float
                val cv: Float
                val fu: Float
                val fv: Float
                if (bakeTransforms) {
                    val ckx = u * diffuseTransmissionColorTransform.scaleU
                    val cky = v * diffuseTransmissionColorTransform.scaleV
                    cu = ckx * cCos + cky * cSin + diffuseTransmissionColorTransform.offsetU
                    cv = -ckx * cSin + cky * cCos + diffuseTransmissionColorTransform.offsetV

                    val fkx = u * diffuseTransmissionTransform.scaleU
                    val fky = v * diffuseTransmissionTransform.scaleV
                    fu = fkx * fCos + fky * fSin + diffuseTransmissionTransform.offsetU
                    fv = -fkx * fSin + fky * fCos + diffuseTransmissionTransform.offsetV
                } else {
                    cu = u
                    cv = v
                    fu = u
                    fv = v
                }
                val dst = (y * outW + x) * 4
                sampleSrgbBilinearRgb(
                    src = colorSrc,
                    width = cw,
                    height = ch,
                    isTopDown = diffuseTransmissionColorData.isTopDown,
                    u = cu,
                    v = cv,
                    dst = outRgba,
                    dstOffset = dst,
                )
                outRgba[dst + 3] = sampleSplitPackBilinearChannel(
                    src = factorSrc,
                    width = fw,
                    height = fh,
                    stride = 4,
                    channelOffset = 3,
                    isTopDown = diffuseTransmissionData.isTopDown,
                    u = fu,
                    v = fv,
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
            buildDtSrgbRgba8MipChain(outRgba, outW, outH)
        } else {
            listOf(outRgba)
        }
        outputPixelFormat = TexturePixelFormat.RGBA8
        outputIsTopDown = false
    }
    val totalBytes = computeMipChainBytes(levels)
    val data = TextureData(
        width = outW,
        height = outH,
        levels = levels,
        hasAlpha = true,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = outputPixelFormat,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = outputIsTopDown,
    )
    return PackedDiffuseTransmissionResult(
        data = data,
        bakedTransforms = bakeTransforms,
        outputTransform = if (bakeTransforms) TextureTransform() else diffuseTransmissionColorTransform,
        estimatedBytes = totalBytes,
    )
}

private fun buildDtSrgbRgba8MipChain(
    baseRgba: ByteArray,
    width: Int,
    height: Int,
): List<ByteArray> {
    val levels = ArrayList<ByteArray>(12)
    val _ = levels.add(baseRgba)
    var cur = baseRgba
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val sy0 = (y * 2).coerceAtMost(ch - 1)
            val sy1 = (sy0 + 1).coerceAtMost(ch - 1)
            for (x in 0 until nw) {
                val sx0 = (x * 2).coerceAtMost(cw - 1)
                val sx1 = (sx0 + 1).coerceAtMost(cw - 1)
                val i00 = (sy0 * cw + sx0) * 4
                val i10 = (sy0 * cw + sx1) * 4
                val i01 = (sy1 * cw + sx0) * 4
                val i11 = (sy1 * cw + sx1) * 4
                val dst = (y * nw + x) * 4
                for (chIdx in 0 until 3) {
                    val lin = 0.25f * (
                        PBR_PACK_SRGB_TO_LINEAR_LUT[cur[i00 + chIdx].toInt() and 0xFF] +
                            PBR_PACK_SRGB_TO_LINEAR_LUT[cur[i10 + chIdx].toInt() and 0xFF] +
                            PBR_PACK_SRGB_TO_LINEAR_LUT[cur[i01 + chIdx].toInt() and 0xFF] +
                            PBR_PACK_SRGB_TO_LINEAR_LUT[cur[i11 + chIdx].toInt() and 0xFF]
                        )
                    next[dst + chIdx] = pbrPackLinearToSrgbByte(lin).toByte()
                }
                val a = (
                    (cur[i00 + 3].toInt() and 0xFF) +
                        (cur[i10 + 3].toInt() and 0xFF) +
                        (cur[i01 + 3].toInt() and 0xFF) +
                        (cur[i11 + 3].toInt() and 0xFF) + 2
                    ) shr 2
                next[dst + 3] = a.toByte()
            }
        }
        val _ = levels.add(next)
        cur = next
        cw = nw
        ch = nh
    }
    return levels
}

/**
 * Thread-safe bounded LRU background cache for CPU-packed `RGBA8` split
 * `KHR_materials_diffuse_transmission` textures (`RGB` = sRGB color, `A` = linear factor)
 * sharing the `uSheenMap` sampler on `prim_lit_ext*` / `prim_lit_ext_fl2*`.
 */
class DiffuseTransmissionPackCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ownsScope: Boolean = true,
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
    workerPermitLimiter: SplitPackWorkerPermitLimiter = SplitPackWorkerPermitLimiter(initialMaxConcurrentWorkers),
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
) : PbrPackCacheBase<DiffuseTransmissionPackKey, PackedDiffuseTransmissionResult>(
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
        key: DiffuseTransmissionPackKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((DiffuseTransmissionPackKey) -> Unit)?,
    ): PackedDiffuseTransmissionResult? = enqueueOrGet(key = key, onReady = onReady) { k ->
        val colorData = fetchUncompressed(k.diffuseTransmissionColorTextureId, k.targetMaxDimension)
            ?: return@enqueueOrGet null
        val factorData = if (k.diffuseTransmissionTextureId == k.diffuseTransmissionColorTextureId) {
            colorData
        } else {
            fetchUncompressed(k.diffuseTransmissionTextureId, k.targetMaxDimension)
                ?: return@enqueueOrGet null
        }
        val (targetFormat, compressor) = activeCompression()
        packDiffuseTransmissionRgba(
            diffuseTransmissionColorData = colorData,
            diffuseTransmissionData = factorData,
            diffuseTransmissionColorTransform = k.diffuseTransmissionColorTransform,
            diffuseTransmissionTransform = k.diffuseTransmissionTransform,
            maxDimension = k.targetMaxDimension,
            targetPixelFormat = targetFormat,
            blockCompressor = compressor,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_BYTES
    }
}
