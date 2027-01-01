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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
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
    (isUnitPeriodicDiffuseTransmissionTransform(colorTransform) && isUnitPeriodicDiffuseTransmissionTransform(factorTransform))

private fun isUnitPeriodicDiffuseTransmissionTransform(transform: TextureTransform): Boolean = transform.rotation == 0f &&
    transform.offsetU.isFinite() &&
    transform.offsetV.isFinite() &&
    transform.scaleU.isFinite() &&
    transform.scaleV.isFinite() &&
    transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
    transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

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
                sampleDtColorBilinear(
                    src = colorSrc,
                    width = cw,
                    height = ch,
                    isTopDown = diffuseTransmissionColorData.isTopDown,
                    u = cu,
                    v = cv,
                    dst = outRgba,
                    dstOffset = dst,
                )
                outRgba[dst + 3] = sampleDtAlphaBilinear(
                    src = factorSrc,
                    width = fw,
                    height = fh,
                    isTopDown = diffuseTransmissionData.isTopDown,
                    u = fu,
                    v = fv,
                ).toByte()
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

private val DT_SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
    val s = i / 255f
    if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
}

private fun dtLinearToSrgbByte(linear: Float): Int {
    val c = linear.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) {
        c * 12.92f
    } else {
        (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
    return (s * 255f).roundToInt().coerceIn(0, 255)
}

private fun sampleDtColorBilinear(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
    dst: ByteArray,
    dstOffset: Int,
) {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val fx = wu * width.toFloat() - 0.5f
    val fy = (if (isTopDown) 1f - wv else wv) * height.toFloat() - 0.5f
    val x0 = floor(fx.toDouble()).toInt()
    val y0 = floor(fy.toDouble()).toInt()
    val tx = fx - x0.toFloat()
    val ty = fy - y0.toFloat()
    val ix0 = Math.floorMod(x0, width)
    val ix1 = Math.floorMod(x0 + 1, width)
    val iy0 = Math.floorMod(y0, height)
    val iy1 = Math.floorMod(y0 + 1, height)

    val i00 = (iy0 * width + ix0) * 4
    val i10 = (iy0 * width + ix1) * 4
    val i01 = (iy1 * width + ix0) * 4
    val i11 = (iy1 * width + ix1) * 4

    for (ch in 0 until 3) {
        val c00 = DT_SRGB_TO_LINEAR_LUT[src[i00 + ch].toInt() and 0xFF]
        val c10 = DT_SRGB_TO_LINEAR_LUT[src[i10 + ch].toInt() and 0xFF]
        val c01 = DT_SRGB_TO_LINEAR_LUT[src[i01 + ch].toInt() and 0xFF]
        val c11 = DT_SRGB_TO_LINEAR_LUT[src[i11 + ch].toInt() and 0xFF]
        val top = c00 + (c10 - c00) * tx
        val bot = c01 + (c11 - c01) * tx
        dst[dstOffset + ch] = dtLinearToSrgbByte(top + (bot - top) * ty).toByte()
    }
}

private fun sampleDtAlphaBilinear(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
): Int {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val fx = wu * width.toFloat() - 0.5f
    val fy = (if (isTopDown) 1f - wv else wv) * height.toFloat() - 0.5f
    val x0 = floor(fx.toDouble()).toInt()
    val y0 = floor(fy.toDouble()).toInt()
    val tx = fx - x0.toFloat()
    val ty = fy - y0.toFloat()
    val ix0 = Math.floorMod(x0, width)
    val ix1 = Math.floorMod(x0 + 1, width)
    val iy0 = Math.floorMod(y0, height)
    val iy1 = Math.floorMod(y0 + 1, height)

    val c00 = src[(iy0 * width + ix0) * 4 + 3].toInt() and 0xFF
    val c10 = src[(iy0 * width + ix1) * 4 + 3].toInt() and 0xFF
    val c01 = src[(iy1 * width + ix0) * 4 + 3].toInt() and 0xFF
    val c11 = src[(iy1 * width + ix1) * 4 + 3].toInt() and 0xFF

    val top = c00 + (c10 - c00) * tx
    val bot = c01 + (c11 - c01) * tx
    return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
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
                        DT_SRGB_TO_LINEAR_LUT[cur[i00 + chIdx].toInt() and 0xFF] +
                            DT_SRGB_TO_LINEAR_LUT[cur[i10 + chIdx].toInt() and 0xFF] +
                            DT_SRGB_TO_LINEAR_LUT[cur[i01 + chIdx].toInt() and 0xFF] +
                            DT_SRGB_TO_LINEAR_LUT[cur[i11 + chIdx].toInt() and 0xFF]
                        )
                    next[dst + chIdx] = dtLinearToSrgbByte(lin).toByte()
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
) {
    private val compressionLock = Any()
    private var activeTargetPixelFormat: TexturePixelFormat = targetPixelFormat
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    private val delegate = AsyncSplitPackCache<DiffuseTransmissionPackKey, PackedDiffuseTransmissionResult>(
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

    fun get(key: DiffuseTransmissionPackKey): PackedDiffuseTransmissionResult? = delegate.get(key)

    fun put(
        key: DiffuseTransmissionPackKey,
        result: PackedDiffuseTransmissionResult,
    ): List<DiffuseTransmissionPackKey> = delegate.put(key, result)

    fun getOrEnqueue(
        key: DiffuseTransmissionPackKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((DiffuseTransmissionPackKey) -> Unit)? = null,
    ): PackedDiffuseTransmissionResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val colorData = fetchUncompressed(k.diffuseTransmissionColorTextureId, k.targetMaxDimension)
            ?: return@getOrEnqueue null
        val factorData = if (k.diffuseTransmissionTextureId == k.diffuseTransmissionColorTextureId) {
            colorData
        } else {
            fetchUncompressed(k.diffuseTransmissionTextureId, k.targetMaxDimension)
                ?: return@getOrEnqueue null
        }
        val (targetFormat, compressor) = synchronized(compressionLock) {
            activeTargetPixelFormat to activeBlockCompressor
        }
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

    /**
     * Configures background block compression for newly packed diffuse-transmission textures.
     * Clears cached entries and cancels stale in-flight jobs whenever the effective output pixel
     * format changes (e.g. across Filament <-> OpenGL ES backend swaps).
     */
    fun configureCompression(
        targetPixelFormat: TexturePixelFormat,
        blockCompressor: TextureBlockCompressor?,
    ) {
        val shouldClear = synchronized(compressionLock) {
            val previousEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = activeTargetPixelFormat,
                blockCompressor = activeBlockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
            )
            val nextEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = targetPixelFormat,
                blockCompressor = blockCompressor,
                fallbackUncompressedFormat = TexturePixelFormat.RGBA8,
            )
            activeTargetPixelFormat = targetPixelFormat
            activeBlockCompressor = blockCompressor
            previousEffective != nextEffective
        }
        if (shouldClear) {
            clear()
        }
    }

    fun evictBySourceTextureId(sourceId: UUID): Int = delegate.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached diffuse-transmission results (and cancels any matching in-flight pack jobs)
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
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES
    }
}
