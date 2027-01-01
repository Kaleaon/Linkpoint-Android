package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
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
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shader channel-mask constants for `uIridescenceChannelMask` in `prim_lit_ext*.mat`:
 * - Bit 0 (`1`): iridescence factor channel active
 * - Bit 1 (`2`): iridescence thickness channel active
 * - Bit 2 (`4`): channels live in `B`/`A` of a CPU-repacked `RGBA8` clearcoat+iridescence map
 *   (reusing the `uClearcoatMap` fetch); otherwise channels live in `R`/`G` of a direct or
 *   CPU-packed `RG8` map bound to `uClearcoatMap`.
 */
object ClearcoatIridescenceChannelMask {
    const val NONE: Float = 0f
    const val FACTOR_RG: Float = 1f
    const val THICKNESS_RG: Float = 2f
    const val FACTOR_AND_THICKNESS_RG: Float = 3f
    const val FACTOR_BA: Float = 5f
    const val THICKNESS_BA: Float = 6f
    const val FACTOR_AND_THICKNESS_BA: Float = 7f

    fun hasFactor(mask: Float): Boolean = (mask.roundToInt() and 1) != 0

    fun hasThickness(mask: Float): Boolean = (mask.roundToInt() and 2) != 0

    fun usesBaChannels(mask: Float): Boolean = mask >= 3.5f
}

/**
 * Cache key for a CPU-packed linear texture sharing the `uClearcoatMap` sampler on `prim_lit_ext*`:
 * - When [clearcoatTextureId] is `null`, packs split iridescence factor (`R`) and thickness (`G`)
 *   into linear `RG8`.
 * - When [clearcoatTextureId] is non-null, packs clearcoat (`R`, `G`) alongside iridescence
 *   factor (`B`) and/or thickness (`A`) into linear `RGBA8`.
 */
data class ClearcoatIridescencePackKey(
    val clearcoatTextureId: UUID?,
    val clearcoatTransform: TextureTransform = TextureTransform(),
    val iridescenceTextureId: UUID?,
    val iridescenceTransform: TextureTransform = TextureTransform(),
    val iridescenceThicknessTextureId: UUID?,
    val iridescenceThicknessTransform: TextureTransform = TextureTransform(),
    val targetMaxDimension: Int,
) {
    val usesRgba8: Boolean get() = clearcoatTextureId != null
}

/** True when any non-null source id in this key is disallowed (null UUID, BoM sentinel, or invisible). */
fun ClearcoatIridescencePackKey.hasDisallowedTextureId(): Boolean = (clearcoatTextureId != null && isDisallowedSplitSpecularTextureId(clearcoatTextureId)) ||
    (iridescenceTextureId != null && isDisallowedSplitSpecularTextureId(iridescenceTextureId)) ||
    (iridescenceThicknessTextureId != null && isDisallowedSplitSpecularTextureId(iridescenceThicknessTextureId))

/** True when this packed entry depends on [sourceId] for any of its source slots. */
fun ClearcoatIridescencePackKey.referencesSourceTexture(sourceId: UUID): Boolean = clearcoatTextureId == sourceId ||
    iridescenceTextureId == sourceId ||
    iridescenceThicknessTextureId == sourceId

/**
 * Returns `true` when the active clearcoat / iridescence / iridescence-thickness UV transforms can
 * be represented by a single repeating packed tile (either all identical, or all axis-aligned
 * integer-scale unit-periodic transforms).
 */
fun canPackClearcoatIridescenceTransforms(
    clearcoatId: UUID?,
    clearcoatTransform: TextureTransform,
    iridescenceId: UUID?,
    iridescenceTransform: TextureTransform,
    iridescenceThicknessId: UUID?,
    iridescenceThicknessTransform: TextureTransform,
): Boolean {
    var first: TextureTransform? = null
    var allEqual = true
    var allPeriodic = true

    fun inspect(id: UUID?, transform: TextureTransform) {
        if (id == null) return
        if (first == null) {
            first = transform
        } else if (transform != first) {
            allEqual = false
        }
        if (!isUnitPeriodicIridescenceTransform(transform)) {
            allPeriodic = false
        }
    }

    inspect(clearcoatId, clearcoatTransform)
    inspect(iridescenceId, iridescenceTransform)
    inspect(iridescenceThicknessId, iridescenceThicknessTransform)
    return allEqual || allPeriodic
}

private fun isUnitPeriodicIridescenceTransform(transform: TextureTransform): Boolean = transform.rotation == 0f &&
    transform.offsetU.isFinite() &&
    transform.offsetV.isFinite() &&
    transform.scaleU.isFinite() &&
    transform.scaleV.isFinite() &&
    transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
    transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

internal fun ClearcoatIridescencePackKey.hasUnsupportedTransforms(): Boolean = !canPackClearcoatIridescenceTransforms(
    clearcoatId = clearcoatTextureId,
    clearcoatTransform = clearcoatTransform,
    iridescenceId = iridescenceTextureId,
    iridescenceTransform = iridescenceTransform,
    iridescenceThicknessId = iridescenceThicknessTextureId,
    iridescenceThicknessTransform = iridescenceThicknessTransform,
)

/**
 * Output of [packClearcoatIridescence]: a bottom-up linear `RG8` or `RGBA8` [TextureData] with
 * its linear 2x2 box-filter mip chain and resulting UV [outputTransform].
 */
data class PackedClearcoatIridescenceResult(
    val data: TextureData,
    val bakedTransforms: Boolean,
    val outputTransform: TextureTransform,
    val estimatedBytes: Long,
)

/**
 * Result of resolving the active `uClearcoatMap` binding, clearcoat/iridescence UV transforms,
 * and channel masks for an extended PBR (`prim_lit_ext*`) face.
 */
data class ProgressiveClearcoatIridescenceSelection<T>(
    val texture: T?,
    val clearcoatTransform: TextureTransform,
    val clearcoatChannelMask: Float,
    val iridescenceTransform: TextureTransform,
    val iridescenceChannelMask: Float,
    val usingPackedTexture: Boolean,
    val needsPacking: Boolean,
)

/**
 * Pure-Kotlin progressive resolver for sharing `uClearcoatMap` between `KHR_materials_clearcoat`
 * and `KHR_materials_iridescence` on `prim_lit_ext*` without adding any fragment sampler:
 *
 * - No iridescence maps: preserves clearcoat binding untouched.
 * - No clearcoat map + single iridescence map (or identical UUID & transform): binds the source
 *   texture directly with `R`/`G` channel mask (`1f`, `2f`, or `3f`) and zero CPU packing.
 * - No clearcoat map + split iridescence factor & thickness maps: binds a CPU-packed linear `RG8`
 *   texture (`mask = 3f`) when ready, or falls back progressively to whichever source map is
 *   resident while requesting background packing when transforms are packable.
 * - Clearcoat map + iridescence map(s): binds a CPU-packed linear `RGBA8` texture (`B`/`A` mask
 *   `5f`, `6f`, or `7f`) when ready; otherwise preserves the clearcoat texture and UV transform
 *   intact and falls back to scalar iridescence (`iridescenceChannelMask = 0f`).
 */
fun <T> resolveProgressiveClearcoatIridescence(
    clearcoatId: UUID?,
    clearcoatTransform: TextureTransform,
    clearcoatChannelMask: Float,
    clearcoatTexture: T?,
    iridescenceId: UUID?,
    iridescenceTransform: TextureTransform,
    iridescenceTexture: T?,
    iridescenceThicknessId: UUID?,
    iridescenceThicknessTransform: TextureTransform,
    iridescenceThicknessTexture: T?,
    packedTexture: T?,
    packedTransform: TextureTransform?,
): ProgressiveClearcoatIridescenceSelection<T> {
    val hasCc = clearcoatId != null && clearcoatChannelMask > 0.5f
    val hasIrid = iridescenceId != null
    val hasThick = iridescenceThicknessId != null

    if (!hasIrid && !hasThick) {
        return ProgressiveClearcoatIridescenceSelection(
            texture = clearcoatTexture,
            clearcoatTransform = clearcoatTransform,
            clearcoatChannelMask = if (hasCc && clearcoatTexture != null) clearcoatChannelMask else 0f,
            iridescenceTransform = TextureTransform(),
            iridescenceChannelMask = ClearcoatIridescenceChannelMask.NONE,
            usingPackedTexture = false,
            needsPacking = false,
        )
    }

    if (!hasCc) {
        if (hasIrid && !hasThick) {
            return ProgressiveClearcoatIridescenceSelection(
                texture = iridescenceTexture,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = iridescenceTransform,
                iridescenceChannelMask = if (iridescenceTexture != null) {
                    ClearcoatIridescenceChannelMask.FACTOR_RG
                } else {
                    ClearcoatIridescenceChannelMask.NONE
                },
                usingPackedTexture = false,
                needsPacking = false,
            )
        }
        if (!hasIrid && hasThick) {
            return ProgressiveClearcoatIridescenceSelection(
                texture = iridescenceThicknessTexture,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = iridescenceThicknessTransform,
                iridescenceChannelMask = if (iridescenceThicknessTexture != null) {
                    ClearcoatIridescenceChannelMask.THICKNESS_RG
                } else {
                    ClearcoatIridescenceChannelMask.NONE
                },
                usingPackedTexture = false,
                needsPacking = false,
            )
        }
        if (iridescenceId == iridescenceThicknessId && iridescenceTransform == iridescenceThicknessTransform) {
            val shared = iridescenceTexture ?: iridescenceThicknessTexture
            return ProgressiveClearcoatIridescenceSelection(
                texture = shared,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = iridescenceTransform,
                iridescenceChannelMask = if (shared != null) {
                    ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_RG
                } else {
                    ClearcoatIridescenceChannelMask.NONE
                },
                usingPackedTexture = false,
                needsPacking = false,
            )
        }

        val canPack = canPackClearcoatIridescenceTransforms(
            clearcoatId = null,
            clearcoatTransform = TextureTransform(),
            iridescenceId = iridescenceId,
            iridescenceTransform = iridescenceTransform,
            iridescenceThicknessId = iridescenceThicknessId,
            iridescenceThicknessTransform = iridescenceThicknessTransform,
        )
        return when {
            canPack && packedTexture != null -> {
                val outXform = packedTransform ?: TextureTransform()
                ProgressiveClearcoatIridescenceSelection(
                    texture = packedTexture,
                    clearcoatTransform = TextureTransform(),
                    clearcoatChannelMask = 0f,
                    iridescenceTransform = outXform,
                    iridescenceChannelMask = ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_RG,
                    usingPackedTexture = true,
                    needsPacking = false,
                )
            }

            iridescenceTexture != null -> ProgressiveClearcoatIridescenceSelection(
                texture = iridescenceTexture,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = iridescenceTransform,
                iridescenceChannelMask = ClearcoatIridescenceChannelMask.FACTOR_RG,
                usingPackedTexture = false,
                needsPacking = canPack,
            )

            iridescenceThicknessTexture != null -> ProgressiveClearcoatIridescenceSelection(
                texture = iridescenceThicknessTexture,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = iridescenceThicknessTransform,
                iridescenceChannelMask = ClearcoatIridescenceChannelMask.THICKNESS_RG,
                usingPackedTexture = false,
                needsPacking = canPack,
            )

            else -> ProgressiveClearcoatIridescenceSelection(
                texture = null,
                clearcoatTransform = TextureTransform(),
                clearcoatChannelMask = 0f,
                iridescenceTransform = TextureTransform(),
                iridescenceChannelMask = ClearcoatIridescenceChannelMask.NONE,
                usingPackedTexture = false,
                needsPacking = canPack,
            )
        }
    }

    val targetBaMask = when {
        hasIrid && hasThick -> ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_BA
        hasIrid -> ClearcoatIridescenceChannelMask.FACTOR_BA
        else -> ClearcoatIridescenceChannelMask.THICKNESS_BA
    }
    val canPack = canPackClearcoatIridescenceTransforms(
        clearcoatId = clearcoatId,
        clearcoatTransform = clearcoatTransform,
        iridescenceId = iridescenceId,
        iridescenceTransform = iridescenceTransform,
        iridescenceThicknessId = iridescenceThicknessId,
        iridescenceThicknessTransform = iridescenceThicknessTransform,
    )
    if (canPack && packedTexture != null) {
        val outXform = packedTransform ?: TextureTransform()
        return ProgressiveClearcoatIridescenceSelection(
            texture = packedTexture,
            clearcoatTransform = outXform,
            clearcoatChannelMask = clearcoatChannelMask,
            iridescenceTransform = outXform,
            iridescenceChannelMask = targetBaMask,
            usingPackedTexture = true,
            needsPacking = false,
        )
    }
    return ProgressiveClearcoatIridescenceSelection(
        texture = clearcoatTexture,
        clearcoatTransform = clearcoatTransform,
        clearcoatChannelMask = if (clearcoatTexture != null) clearcoatChannelMask else 0f,
        iridescenceTransform = TextureTransform(),
        iridescenceChannelMask = ClearcoatIridescenceChannelMask.NONE,
        usingPackedTexture = false,
        needsPacking = canPack,
    )
}

/**
 * Pure-Kotlin CPU packer for `uClearcoatMap` + `KHR_materials_iridescence`:
 * - When [clearcoatData] is `null`, packs linear `R` from [iridescenceData] and linear `G` from
 *   [iridescenceThicknessData] into a bottom-up linear `RG8` texture.
 * - When [clearcoatData] is non-null, packs linear `R`/`G` from [clearcoatData], linear `R` from
 *   [iridescenceData] into `B` (default `255`), and linear `G` from [iridescenceThicknessData] into
 *   `A` (default `255`) into a bottom-up linear `RGBA8` texture.
 */
fun packClearcoatIridescence(
    clearcoatData: TextureData?,
    clearcoatTransform: TextureTransform = TextureTransform(),
    iridescenceData: TextureData?,
    iridescenceTransform: TextureTransform = TextureTransform(),
    iridescenceThicknessData: TextureData?,
    iridescenceThicknessTransform: TextureTransform = TextureTransform(),
    maxDimension: Int = 1024,
    generateMipChain: Boolean = true,
    targetPixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    blockCompressor: TextureBlockCompressor? = null,
): PackedClearcoatIridescenceResult? {
    if (clearcoatData == null && (iridescenceData == null || iridescenceThicknessData == null)) {
        return null
    }
    if (clearcoatData != null && iridescenceData == null && iridescenceThicknessData == null) {
        return null
    }

    val ccSource = clearcoatData?.let { validateLinearSource(it) ?: return null }
    val iridSource = iridescenceData?.let { validateLinearSource(it) ?: return null }
    val thickSource = iridescenceThicknessData?.let { validateLinearSource(it) ?: return null }

    var firstTransform: TextureTransform? = null
    var allEqual = true
    var allPeriodic = true
    fun inspectTransform(present: Boolean, xform: TextureTransform) {
        if (!present) return
        if (firstTransform == null) {
            firstTransform = xform
        } else if (xform != firstTransform) {
            allEqual = false
        }
        if (!isUnitPeriodicIridescenceTransform(xform)) {
            allPeriodic = false
        }
    }
    inspectTransform(ccSource != null, clearcoatTransform)
    inspectTransform(iridSource != null, iridescenceTransform)
    inspectTransform(thickSource != null, iridescenceThicknessTransform)
    if (!allEqual && !allPeriodic) return null

    val bakeTransforms = !allEqual
    val outputTransform = if (bakeTransforms) TextureTransform() else (firstTransform ?: TextureTransform())

    var rawW = 1
    var rawH = 1
    if (ccSource != null) {
        rawW = max(rawW, ccSource.width)
        rawH = max(rawH, ccSource.height)
    }
    if (iridSource != null) {
        rawW = max(rawW, iridSource.width)
        rawH = max(rawH, iridSource.height)
    }
    if (thickSource != null) {
        rawW = max(rawW, thickSource.width)
        rawH = max(rawH, thickSource.height)
    }

    val limit = maxDimension.coerceAtLeast(1)
    val maxRaw = max(rawW, rawH)
    val (outW, outH) = if (maxRaw <= limit) {
        rawW to rawH
    } else {
        val scale = limit.toDouble() / maxRaw.toDouble()
        max(1, (rawW * scale).roundToInt()).coerceAtMost(limit) to
            max(1, (rawH * scale).roundToInt()).coerceAtMost(limit)
    }

    val useRgba8 = ccSource != null
    val outChannels = if (useRgba8) 4 else 2
    val outBytes = ByteArray(outW * outH * outChannels)

    val ccExact = ccSource != null && !bakeTransforms &&
        ccSource.width == outW && ccSource.height == outH && !ccSource.isTopDown
    val iridExact = iridSource != null && !bakeTransforms &&
        iridSource.width == outW && iridSource.height == outH && !iridSource.isTopDown
    val thickExact = thickSource != null && !bakeTransforms &&
        thickSource.width == outW && thickSource.height == outH && !thickSource.isTopDown

    if (!useRgba8) {
        val irid = iridSource!!
        val thick = thickSource!!
        if (iridExact && thickExact) {
            val pixelCount = outW * outH
            var iOff = 0
            var tOff = 0
            var dst = 0
            for (p in 0 until pixelCount) {
                outBytes[dst] = irid.bytes[iOff]
                outBytes[dst + 1] = if (thick.stride >= 2) thick.bytes[tOff + 1] else thick.bytes[tOff]
                iOff += irid.stride
                tOff += thick.stride
                dst += 2
            }
        } else {
            val iCos = if (bakeTransforms) cos(iridescenceTransform.rotation.toDouble()).toFloat() else 1f
            val iSin = if (bakeTransforms) sin(iridescenceTransform.rotation.toDouble()).toFloat() else 0f
            val tCos = if (bakeTransforms) cos(iridescenceThicknessTransform.rotation.toDouble()).toFloat() else 1f
            val tSin = if (bakeTransforms) sin(iridescenceThicknessTransform.rotation.toDouble()).toFloat() else 0f
            val invOutW = 1f / outW.toFloat()
            val invOutH = 1f / outH.toFloat()
            val thickChannel = if (thick.stride >= 2) 1 else 0
            for (y in 0 until outH) {
                val v = (y + 0.5f) * invOutH
                for (x in 0 until outW) {
                    val u = (x + 0.5f) * invOutW
                    val iu: Float
                    val iv: Float
                    val tu: Float
                    val tv: Float
                    if (bakeTransforms) {
                        val ikx = u * iridescenceTransform.scaleU
                        val iky = v * iridescenceTransform.scaleV
                        iu = ikx * iCos + iky * iSin + iridescenceTransform.offsetU
                        iv = -ikx * iSin + iky * iCos + iridescenceTransform.offsetV

                        val tkx = u * iridescenceThicknessTransform.scaleU
                        val tky = v * iridescenceThicknessTransform.scaleV
                        tu = tkx * tCos + tky * tSin + iridescenceThicknessTransform.offsetU
                        tv = -tkx * tSin + tky * tCos + iridescenceThicknessTransform.offsetV
                    } else {
                        iu = u
                        iv = v
                        tu = u
                        tv = v
                    }
                    val dst = (y * outW + x) * 2
                    outBytes[dst] = if (iridExact) {
                        irid.bytes[(y * outW + x) * irid.stride]
                    } else {
                        sampleLinearBilinearChannel(irid, channelOffset = 0, u = iu, v = iv)
                    }
                    outBytes[dst + 1] = if (thickExact) {
                        thick.bytes[(y * outW + x) * thick.stride + thickChannel]
                    } else {
                        sampleLinearBilinearChannel(thick, channelOffset = thickChannel, u = tu, v = tv)
                    }
                }
            }
        }
    } else {
        val cc = ccSource
        val ccGChannel = if (cc.stride >= 2) 1 else 0
        val thickGChannel = if (thickSource != null && thickSource.stride >= 2) 1 else 0
        if (ccExact && (iridSource == null || iridExact) && (thickSource == null || thickExact)) {
            val pixelCount = outW * outH
            var cOff = 0
            var iOff = 0
            var tOff = 0
            var dst = 0
            for (p in 0 until pixelCount) {
                outBytes[dst] = cc.bytes[cOff]
                outBytes[dst + 1] = cc.bytes[cOff + ccGChannel]
                outBytes[dst + 2] = if (iridSource != null) iridSource.bytes[iOff] else 0xFF.toByte()
                outBytes[dst + 3] = if (thickSource != null) {
                    thickSource.bytes[tOff + thickGChannel]
                } else {
                    0xFF.toByte()
                }
                cOff += cc.stride
                if (iridSource != null) iOff += iridSource.stride
                if (thickSource != null) tOff += thickSource.stride
                dst += 4
            }
        } else {
            val cCos = if (bakeTransforms) cos(clearcoatTransform.rotation.toDouble()).toFloat() else 1f
            val cSin = if (bakeTransforms) sin(clearcoatTransform.rotation.toDouble()).toFloat() else 0f
            val iCos = if (bakeTransforms) cos(iridescenceTransform.rotation.toDouble()).toFloat() else 1f
            val iSin = if (bakeTransforms) sin(iridescenceTransform.rotation.toDouble()).toFloat() else 0f
            val tCos = if (bakeTransforms) cos(iridescenceThicknessTransform.rotation.toDouble()).toFloat() else 1f
            val tSin = if (bakeTransforms) sin(iridescenceThicknessTransform.rotation.toDouble()).toFloat() else 0f
            val invOutW = 1f / outW.toFloat()
            val invOutH = 1f / outH.toFloat()
            for (y in 0 until outH) {
                val v = (y + 0.5f) * invOutH
                for (x in 0 until outW) {
                    val u = (x + 0.5f) * invOutW
                    val cu: Float
                    val cv: Float
                    val iu: Float
                    val iv: Float
                    val tu: Float
                    val tv: Float
                    if (bakeTransforms) {
                        val ckx = u * clearcoatTransform.scaleU
                        val cky = v * clearcoatTransform.scaleV
                        cu = ckx * cCos + cky * cSin + clearcoatTransform.offsetU
                        cv = -ckx * cSin + cky * cCos + clearcoatTransform.offsetV

                        val ikx = u * iridescenceTransform.scaleU
                        val iky = v * iridescenceTransform.scaleV
                        iu = ikx * iCos + iky * iSin + iridescenceTransform.offsetU
                        iv = -ikx * iSin + iky * iCos + iridescenceTransform.offsetV

                        val tkx = u * iridescenceThicknessTransform.scaleU
                        val tky = v * iridescenceThicknessTransform.scaleV
                        tu = tkx * tCos + tky * tSin + iridescenceThicknessTransform.offsetU
                        tv = -tkx * tSin + tky * tCos + iridescenceThicknessTransform.offsetV
                    } else {
                        cu = u
                        cv = v
                        iu = u
                        iv = v
                        tu = u
                        tv = v
                    }
                    val dst = (y * outW + x) * 4
                    if (ccExact) {
                        val idx = (y * outW + x) * cc.stride
                        outBytes[dst] = cc.bytes[idx]
                        outBytes[dst + 1] = cc.bytes[idx + ccGChannel]
                    } else {
                        outBytes[dst] = sampleLinearBilinearChannel(cc, channelOffset = 0, u = cu, v = cv)
                        outBytes[dst + 1] = sampleLinearBilinearChannel(cc, channelOffset = ccGChannel, u = cu, v = cv)
                    }
                    outBytes[dst + 2] = when {
                        iridSource == null -> 0xFF.toByte()
                        iridExact -> iridSource.bytes[(y * outW + x) * iridSource.stride]
                        else -> sampleLinearBilinearChannel(iridSource, channelOffset = 0, u = iu, v = iv)
                    }
                    outBytes[dst + 3] = when {
                        thickSource == null -> 0xFF.toByte()
                        thickExact -> thickSource.bytes[(y * outW + x) * thickSource.stride + thickGChannel]
                        else -> sampleLinearBilinearChannel(thickSource, channelOffset = thickGChannel, u = tu, v = tv)
                    }
                }
            }
        }
    }

    val compressedLevels = if (generateMipChain && blockCompressor != null && isSupportedSyntheticPbrCompressedFormat(targetPixelFormat)) {
        val topDownRgba = if (useRgba8) {
            flipBottomUpRgbaToTopDown(outBytes, outW, outH)
        } else {
            expandBottomUpRg8ToTopDownRgba8(outBytes, outW, outH)
        }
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
            buildLinearBoxMipChain(outBytes, outW, outH, outChannels)
        } else {
            listOf(outBytes)
        }
        outputPixelFormat = if (useRgba8) TexturePixelFormat.RGBA8 else TexturePixelFormat.RG8
        outputIsTopDown = false
    }
    val totalBytes = computeMipChainBytes(levels)
    val packedData = TextureData(
        width = outW,
        height = outH,
        hasAlpha = useRgba8,
        levels = levels,
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(outW, outH),
        pixelFormat = outputPixelFormat,
        usage = TextureUsage.LINEAR_DATA,
        isTopDown = outputIsTopDown,
    )
    return PackedClearcoatIridescenceResult(
        data = packedData,
        bakedTransforms = bakeTransforms,
        outputTransform = outputTransform,
        estimatedBytes = totalBytes,
    )
}

private class LinearSourceImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val stride: Int,
    val isTopDown: Boolean,
)

private fun validateLinearSource(data: TextureData): LinearSourceImage? {
    val stride = when (data.pixelFormat) {
        TexturePixelFormat.RGBA8 -> 4
        TexturePixelFormat.RG8 -> 2
        else -> return null
    }
    val w = data.width
    val h = data.height
    if (w <= 0 || h <= 0) return null
    val src = data.levels.firstOrNull() ?: return null
    if (src.size < w * h * stride) return null
    return LinearSourceImage(
        bytes = src,
        width = w,
        height = h,
        stride = stride,
        isTopDown = data.isTopDown,
    )
}

private fun sampleLinearBilinearChannel(
    src: LinearSourceImage,
    channelOffset: Int,
    u: Float,
    v: Float,
): Byte {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val vOriented = if (src.isTopDown) 1f - wv else wv
    val fx = wu * src.width - 0.5f
    val fy = vOriented * src.height - 0.5f
    val x0i = floor(fx.toDouble()).toInt()
    val y0i = floor(fy.toDouble()).toInt()
    val tx = fx - x0i
    val ty = fy - y0i
    val x0 = Math.floorMod(x0i, src.width)
    val x1 = Math.floorMod(x0i + 1, src.width)
    val y0 = Math.floorMod(y0i, src.height)
    val y1 = Math.floorMod(y0i + 1, src.height)

    val c00 = src.bytes[(y0 * src.width + x0) * src.stride + channelOffset].toInt() and 0xFF
    val c10 = src.bytes[(y0 * src.width + x1) * src.stride + channelOffset].toInt() and 0xFF
    val c01 = src.bytes[(y1 * src.width + x0) * src.stride + channelOffset].toInt() and 0xFF
    val c11 = src.bytes[(y1 * src.width + x1) * src.stride + channelOffset].toInt() and 0xFF

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    val blended = c00 * w00 + c10 * w10 + c01 * w01 + c11 * w11
    return blended.roundToInt().coerceIn(0, 255).toByte()
}

private fun buildLinearBoxMipChain(
    base: ByteArray,
    width: Int,
    height: Int,
    channels: Int,
): List<ByteArray> {
    val levels = ArrayList<ByteArray>()
    val _ = levels.add(base)
    var cur = base
    var cw = width
    var ch = height
    while (cw > 1 || ch > 1) {
        val nw = max(1, cw / 2)
        val nh = max(1, ch / 2)
        val next = ByteArray(nw * nh * channels)
        for (y in 0 until nh) {
            val y0 = minOf(2 * y, ch - 1)
            val y1 = minOf(2 * y + 1, ch - 1)
            for (x in 0 until nw) {
                val x0 = minOf(2 * x, cw - 1)
                val x1 = minOf(2 * x + 1, cw - 1)
                val i00 = (y0 * cw + x0) * channels
                val i10 = (y0 * cw + x1) * channels
                val i01 = (y1 * cw + x0) * channels
                val i11 = (y1 * cw + x1) * channels
                val dst = (y * nw + x) * channels
                for (c in 0 until channels) {
                    val avg = (
                        (cur[i00 + c].toInt() and 0xFF) +
                            (cur[i10 + c].toInt() and 0xFF) +
                            (cur[i01 + c].toInt() and 0xFF) +
                            (cur[i11 + c].toInt() and 0xFF) + 2
                        ) shr 2
                    next[dst + c] = avg.toByte()
                }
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
 * Thread-safe bounded LRU background cache for CPU-packed linear `RG8` / `RGBA8`
 * clearcoat + iridescence textures sharing the `uClearcoatMap` sampler on `prim_lit_ext*`.
 */
class ClearcoatIridescencePackCache(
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

    private val delegate = AsyncSplitPackCache<ClearcoatIridescencePackKey, PackedClearcoatIridescenceResult>(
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

    fun get(key: ClearcoatIridescencePackKey): PackedClearcoatIridescenceResult? = delegate.get(key)

    fun put(
        key: ClearcoatIridescencePackKey,
        result: PackedClearcoatIridescenceResult,
    ): List<ClearcoatIridescencePackKey> = delegate.put(key, result)

    fun getOrEnqueue(
        key: ClearcoatIridescencePackKey,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((ClearcoatIridescencePackKey) -> Unit)? = null,
    ): PackedClearcoatIridescenceResult? = delegate.getOrEnqueue(key = key, onReady = onReady) { k ->
        val fetched = HashMap<UUID, TextureData>(3)
        suspend fun fetchCached(id: UUID?): TextureData? {
            if (id == null) return null
            fetched[id]?.let { return it }
            val loaded = fetchUncompressed(id, k.targetMaxDimension) ?: return null
            fetched[id] = loaded
            return loaded
        }

        val ccData = if (k.clearcoatTextureId != null) {
            fetchCached(k.clearcoatTextureId) ?: return@getOrEnqueue null
        } else {
            null
        }
        val iridData = if (k.iridescenceTextureId != null) {
            fetchCached(k.iridescenceTextureId) ?: return@getOrEnqueue null
        } else {
            null
        }
        val thickData = if (k.iridescenceThicknessTextureId != null) {
            fetchCached(k.iridescenceThicknessTextureId) ?: return@getOrEnqueue null
        } else {
            null
        }
        val (targetFormat, compressor) = synchronized(compressionLock) {
            activeTargetPixelFormat to activeBlockCompressor
        }
        packClearcoatIridescence(
            clearcoatData = ccData,
            clearcoatTransform = k.clearcoatTransform,
            iridescenceData = iridData,
            iridescenceTransform = k.iridescenceTransform,
            iridescenceThicknessData = thickData,
            iridescenceThicknessTransform = k.iridescenceThicknessTransform,
            maxDimension = k.targetMaxDimension,
            targetPixelFormat = targetFormat,
            blockCompressor = compressor,
        )
    }

    /**
     * Configures background block compression for newly packed clearcoat+iridescence textures.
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
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_ORM_REPACK_PACK_BYTES
    }
}
