package app.linkpoint.core.appearance

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/**
 * Standard Second Life / OpenSim legacy baked texture channels (`EBakedTextureIndex`).
 *
 * Each layer maps an `AgentCachedTexture` / `WearableData` index (`0..10`) to its avatar
 * `TextureEntry` baked face slot and the ordered list of [WearableType]s that composite onto it.
 */
enum class BakedTextureLayer(
    val bakeIndex: Int,
    val textureEntrySlot: Int,
    val contributingWearables: List<WearableType>,
    val baseRgba: IntArray,
    val isBomOnly: Boolean = false,
) {
    HEAD(
        bakeIndex = AvatarTextureSlots.BAKED_HEAD,
        textureEntrySlot = AvatarTextureSlots.HEAD_BAKED,
        contributingWearables = listOf(
            WearableType.SKIN,
            WearableType.TATTOO,
            WearableType.UNIVERSAL,
            WearableType.ALPHA,
        ),
        baseRgba = intArrayOf(224, 184, 152, 255),
    ),
    UPPER(
        bakeIndex = AvatarTextureSlots.BAKED_UPPER,
        textureEntrySlot = AvatarTextureSlots.UPPER_BAKED,
        contributingWearables = listOf(
            WearableType.SKIN,
            WearableType.TATTOO,
            WearableType.UNIVERSAL,
            WearableType.UNDERSHIRT,
            WearableType.GLOVES,
            WearableType.SHIRT,
            WearableType.JACKET,
            WearableType.ALPHA,
        ),
        baseRgba = intArrayOf(224, 184, 152, 255),
    ),
    LOWER(
        bakeIndex = AvatarTextureSlots.BAKED_LOWER,
        textureEntrySlot = AvatarTextureSlots.LOWER_BAKED,
        contributingWearables = listOf(
            WearableType.SKIN,
            WearableType.TATTOO,
            WearableType.UNIVERSAL,
            WearableType.UNDERPANTS,
            WearableType.SOCKS,
            WearableType.SHOES,
            WearableType.PANTS,
            WearableType.JACKET,
            WearableType.ALPHA,
        ),
        baseRgba = intArrayOf(224, 184, 152, 255),
    ),
    EYES(
        bakeIndex = AvatarTextureSlots.BAKED_EYES,
        textureEntrySlot = AvatarTextureSlots.EYES_BAKED,
        contributingWearables = listOf(
            WearableType.EYES,
            WearableType.UNIVERSAL,
            WearableType.ALPHA,
        ),
        baseRgba = intArrayOf(120, 150, 180, 255),
    ),
    SKIRT(
        bakeIndex = AvatarTextureSlots.BAKED_SKIRT,
        textureEntrySlot = AvatarTextureSlots.SKIRT_BAKED,
        contributingWearables = listOf(
            WearableType.SKIRT,
            WearableType.UNIVERSAL,
        ),
        baseRgba = intArrayOf(0, 0, 0, 0),
    ),
    HAIR(
        bakeIndex = AvatarTextureSlots.BAKED_HAIR,
        textureEntrySlot = AvatarTextureSlots.HAIR_BAKED,
        contributingWearables = listOf(
            WearableType.HAIR,
            WearableType.UNIVERSAL,
            WearableType.ALPHA,
        ),
        baseRgba = intArrayOf(96, 72, 52, 255),
    ),
    LEFTARM(
        bakeIndex = AvatarTextureSlots.BAKED_LEFTARM,
        textureEntrySlot = AvatarTextureSlots.LEFTARM_BAKED,
        contributingWearables = listOf(WearableType.UNIVERSAL),
        baseRgba = intArrayOf(0, 0, 0, 0),
        isBomOnly = true,
    ),
    LEFTLEG(
        bakeIndex = AvatarTextureSlots.BAKED_LEFTLEG,
        textureEntrySlot = AvatarTextureSlots.LEFTLEG_BAKED,
        contributingWearables = listOf(WearableType.UNIVERSAL),
        baseRgba = intArrayOf(0, 0, 0, 0),
        isBomOnly = true,
    ),
    AUX1(
        bakeIndex = AvatarTextureSlots.BAKED_AUX1,
        textureEntrySlot = AvatarTextureSlots.AUX1_BAKED,
        contributingWearables = listOf(WearableType.UNIVERSAL),
        baseRgba = intArrayOf(0, 0, 0, 0),
        isBomOnly = true,
    ),
    AUX2(
        bakeIndex = AvatarTextureSlots.BAKED_AUX2,
        textureEntrySlot = AvatarTextureSlots.AUX2_BAKED,
        contributingWearables = listOf(WearableType.UNIVERSAL),
        baseRgba = intArrayOf(0, 0, 0, 0),
        isBomOnly = true,
    ),
    AUX3(
        bakeIndex = AvatarTextureSlots.BAKED_AUX3,
        textureEntrySlot = AvatarTextureSlots.AUX3_BAKED,
        contributingWearables = listOf(WearableType.UNIVERSAL),
        baseRgba = intArrayOf(0, 0, 0, 0),
        isBomOnly = true,
    ),
    ;

    /** Ordered `ETextureIndex` slots contributing to this baked channel, derived from [AvatarTextureSlots]. */
    val textureSlots: List<Int> = contributingWearables.flatMap { wType ->
        AvatarTextureSlots.wearableSlotsFor(bakeIndex, wType).map { it.teIndex }
    }

    /** Canonical slot entries belonging to both this baked channel and [wearableType]. */
    fun textureSlotsFor(wearableType: WearableType): List<AvatarTextureSlots.WearableSlotEntry> = AvatarTextureSlots.wearableSlotsFor(bakeIndex, wearableType)

    companion object {
        fun fromBakeIndex(index: Int): BakedTextureLayer? = entries.firstOrNull { it.bakeIndex == index }
    }
}

/** Deterministic cache hash computation for legacy `AgentCachedTexture` / `AgentSetAppearance.WearableData`. */
object LegacyBakeHasher {
    const val HASH_VERSION_PREFIX = "linkpoint-legacy-bake-v4"

    private val layerVisualParamIndices: Array<IntArray> by lazy {
        Array(BakedTextureLayer.entries.size) { ordinal ->
            BakedTextureLayer.entries[ordinal]
                .contributingWearables
                .flatMap { VisualParams.wireIndicesFor(it) }
                .distinct()
                .sorted()
                .toIntArray()
        }
    }

    /**
     * Compute a deterministic 128-bit UUID cache hash for [layer] from the active [wearables],
     * the [visualParams] bytes owned by [layer]'s `contributingWearables`, and the target
     * [bakeSize]. Identical contributing wearable sets, layer-scoped visual parameters, and bake
     * dimensions produce identical cache hashes so legacy simulators can return cache hits in
     * `AgentCachedTextureResponse` across shape and physics edits while never returning stale
     * lower-resolution bakes across tier or version changes.
     */
    fun computeCacheHash(
        layer: BakedTextureLayer,
        wearables: Map<WearableType, List<WornWearable>>,
        visualParams: ByteArray,
        bakeSize: Int = AvatarLayerCompositor.resolveBakeSize(layer, DeviceTier.STANDARD),
    ): UUID {
        val md = MessageDigest.getInstance("MD5")
        md.update(HASH_VERSION_PREFIX.toByteArray(Charsets.UTF_8))
        md.update(layer.bakeIndex.toByte())
        val sizeBuf = ByteArray(4)
        sizeBuf[0] = (bakeSize ushr 24).toByte()
        sizeBuf[1] = (bakeSize ushr 16).toByte()
        sizeBuf[2] = (bakeSize ushr 8).toByte()
        sizeBuf[3] = bakeSize.toByte()
        md.update(sizeBuf)
        for (type in layer.contributingWearables) {
            for (worn in wearables[type].orEmpty()) {
                md.update(type.code.toByte())
                val effectiveId = if (worn.assetId != Messages.NULL_UUID) worn.assetId else worn.itemId
                val bb = ByteBuffer.allocate(16)
                bb.putLong(effectiveId.mostSignificantBits)
                bb.putLong(effectiveId.leastSignificantBits)
                md.update(bb.array())
            }
        }
        if (visualParams.isNotEmpty()) {
            val paramBuf = ByteArray(5)
            for (wireIndex in layerVisualParamIndices[layer.ordinal]) {
                if (wireIndex in visualParams.indices) {
                    paramBuf[0] = (wireIndex ushr 24).toByte()
                    paramBuf[1] = (wireIndex ushr 16).toByte()
                    paramBuf[2] = (wireIndex ushr 8).toByte()
                    paramBuf[3] = wireIndex.toByte()
                    paramBuf[4] = visualParams[wireIndex]
                    md.update(paramBuf)
                }
            }
        }
        val digest = md.digest()
        val buf = ByteBuffer.wrap(digest)
        return UUID(buf.long, buf.long)
    }

    /** Compute `(bakeIndex, cacheHash)` pairs for all active legacy baked layers. */
    fun computeAllHashes(
        wearables: Map<WearableType, List<WornWearable>>,
        visualParams: ByteArray,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): List<Pair<Int, UUID>> = BakedTextureLayer.entries.map { layer ->
        layer.bakeIndex to computeCacheHash(
            layer = layer,
            wearables = wearables,
            visualParams = visualParams,
            bakeSize = AvatarLayerCompositor.resolveBakeSize(layer, deviceTier),
        )
    }
}

/**
 * Bounded-memory software compositor for legacy OpenSim avatar baking.
 *
 * Composites ordered wearable textures onto a tier-sized RGBA canvas (`<= 1024x1024`, `512x512` on
 * [DeviceTier.CONSTRAINED], `128x128` for [BakedTextureLayer.EYES]) using filtered resampling and
 * linear-light Porter-Duff over blending, then encodes the result as a valid lossless JPEG 2000
 * codestream.
 */
object AvatarLayerCompositor {
    const val DEFAULT_BAKE_SIZE = 256
    const val EYES_BAKE_SIZE = 128
    const val CONSTRAINED_BAKE_SIZE = 512
    const val MAX_BAKE_SIZE = J2kEncoder.SL_MAX_TEXTURE_DIMENSION

    private const val INV_255 = 1f / 255f
    private const val LINEAR_TO_SRGB_STEPS = 4096

    /** Precomputed exact IEC 61966-2-1 sRGB byte (`0..255`) to linear light (`0f..1f`) LUT. */
    private val SRGB_TO_LINEAR: FloatArray = FloatArray(256) { i ->
        srgbToLinear(i / 255.0).toFloat()
    }

    /** Precomputed linear light (`0..LINEAR_TO_SRGB_STEPS`) to sRGB byte (`0..255`) LUT. */
    private val LINEAR_TO_SRGB: ByteArray = ByteArray(LINEAR_TO_SRGB_STEPS + 1) { i ->
        val linear = i.toDouble() / LINEAR_TO_SRGB_STEPS.toDouble()
        (linearToSrgb(linear) * 255.0 + 0.5).toInt().coerceIn(0, 255).toByte()
    }

    internal fun srgbToLinear(c: Double): Double = if (c <= 0.04045) {
        c / 12.92
    } else {
        ((c + 0.055) / 1.055).pow(2.4)
    }

    internal fun linearToSrgb(linear: Double): Double {
        val clamped = linear.coerceIn(0.0, 1.0)
        return if (clamped <= 0.0031308) {
            12.92 * clamped
        } else {
            1.055 * clamped.pow(1.0 / 2.4) - 0.055
        }
    }

    private fun linearToSrgbByte(linear: Float): Byte {
        val idx = (linear * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)
        return LINEAR_TO_SRGB[idx]
    }

    /**
     * Resolve the target legacy bake dimension for [layer] on [deviceTier].
     *
     * Matches Second Life Wiki Limits (`1024x1024` for body/BoM layers, `128x128` for eyes) while
     * bounding body/BoM bakes to `512x512` on [DeviceTier.CONSTRAINED] devices.
     */
    fun resolveBakeSize(layer: BakedTextureLayer, deviceTier: DeviceTier): Int = when {
        layer == BakedTextureLayer.EYES -> EYES_BAKE_SIZE
        deviceTier == DeviceTier.CONSTRAINED -> CONSTRAINED_BAKE_SIZE
        else -> MAX_BAKE_SIZE
    }

    /** Combined composited top-row-first RGBA buffer and encoded JPEG 2000 codestream. */
    class CompositeBakeResult(
        val width: Int,
        val height: Int,
        val rgba: ByteArray,
        val j2kBytes: ByteArray,
    )

    data class LayerInput(
        val image: J2kImage,
        val isAlphaMask: Boolean = false,
        val tintR: Float = 1f,
        val tintG: Float = 1f,
        val tintB: Float = 1f,
    )

    /**
     * Return true when [paramId] matches one of the RGB tint parameter IDs for
     * [wearableType] in [VisualParams.WEARABLE_TINT_SPECS].
     */
    fun isWearableTintParam(wearableType: WearableType, paramId: Int): Boolean {
        val spec = VisualParams.tintSpecFor(wearableType) ?: return false
        return paramId == spec.redParamId || paramId == spec.greenParamId || paramId == spec.blueParamId
    }

    /**
     * Extract normalized RGB tint multipliers (`0f..1f`) for [wearableType] from parsed `LLWearable`
     * [parameters], using the canonical [VisualParams.WEARABLE_TINT_SPECS] table.
     */
    fun extractWearableTint(wearableType: WearableType, parameters: Map<Int, Float>): Triple<Float, Float, Float> {
        val spec = VisualParams.tintSpecFor(wearableType) ?: return Triple(1f, 1f, 1f)
        fun channel(id: Int): Float {
            val value = parameters[id] ?: return 1f
            return if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
        }
        return Triple(channel(spec.redParamId), channel(spec.greenParamId), channel(spec.blueParamId))
    }

    /**
     * Incremental streaming compositor that blends wearable textures one at a time onto a single
     * bounded RGBA canvas so callers never retain an in-memory batch of decoded [LayerInput]s.
     */
    class StreamingCompositor(
        layer: BakedTextureLayer,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ) {
        val size: Int = bakeSize.coerceIn(16, MAX_BAKE_SIZE)
        private val canvas: ByteArray = ByteArray(size * size * 4)
        var blendedCount: Int = 0
            private set

        init {
            val br = layer.baseRgba[0].toByte()
            val bg = layer.baseRgba[1].toByte()
            val bb = layer.baseRgba[2].toByte()
            val ba = layer.baseRgba[3].toByte()
            var p = 0
            while (p < canvas.size) {
                canvas[p] = br
                canvas[p + 1] = bg
                canvas[p + 2] = bb
                canvas[p + 3] = ba
                p += 4
            }
        }

        fun blend(
            image: J2kImage,
            isAlphaMask: Boolean = false,
            tintR: Float = 1f,
            tintG: Float = 1f,
            tintB: Float = 1f,
        ) {
            blendedCount++
            if (image.width <= 0 || image.height <= 0 || image.components !in 1..4) return
            blendImage(
                dst = canvas,
                dstSize = size,
                src = image,
                isAlphaMask = isAlphaMask,
                tintR = tintR,
                tintG = tintG,
                tintB = tintB,
            )
        }

        fun blend(input: LayerInput) {
            blend(
                image = input.image,
                isAlphaMask = input.isAlphaMask,
                tintR = input.tintR,
                tintG = input.tintG,
                tintB = input.tintB,
            )
        }

        fun toRgba(): ByteArray = canvas

        fun encodeToJ2k(): ByteArray = J2kEncoder.encode(
            width = size,
            height = size,
            components = 4,
            pixels = canvas,
            options = app.linkpoint.core.image.J2kEncodeOptions(resizeToPowerOfTwo = false),
        ).bytes

        /** Return both the composited top-row-first RGBA buffer and the encoded JPEG 2000 codestream. */
        fun finish(): CompositeBakeResult = CompositeBakeResult(
            width = size,
            height = size,
            rgba = canvas,
            j2kBytes = encodeToJ2k(),
        )
    }

    /** Create an incremental [StreamingCompositor] initialized with [layer]'s base RGBA color. */
    fun startStreaming(
        layer: BakedTextureLayer,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ): StreamingCompositor = StreamingCompositor(layer, bakeSize)

    /**
     * Composite [inputs] in order onto a bounded `size x size` RGBA canvas for [layer]
     * and return both the composited RGBA buffer and encoded JPEG 2000 codestream bytes.
     */
    fun compositeToBakeResult(
        layer: BakedTextureLayer,
        inputs: List<LayerInput>,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ): CompositeBakeResult {
        val compositor = startStreaming(layer, bakeSize)
        for (input in inputs) {
            compositor.blend(input)
        }
        return compositor.finish()
    }

    /**
     * Composite [inputs] in order onto a bounded `size x size` RGBA canvas for [layer]
     * and return the encoded JPEG 2000 codestream bytes.
     */
    fun compositeToJ2k(
        layer: BakedTextureLayer,
        inputs: List<LayerInput>,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ): ByteArray = compositeToBakeResult(layer, inputs, bakeSize).j2kBytes

    /** Composite [inputs] in order onto a bounded `size x size` top-row-first RGBA byte buffer. */
    fun compositeToRgba(
        layer: BakedTextureLayer,
        inputs: List<LayerInput>,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ): ByteArray {
        val compositor = startStreaming(layer, bakeSize)
        for (input in inputs) {
            compositor.blend(input)
        }
        return compositor.toRgba()
    }

    /**
     * Choose J2K discard levels from the SIZ header so decoded wearable textures stay bounded in a
     * single decode pass. When [strictBound] is `true`, discard levels increase until the decoded
     * max dimension is `<= targetSize`; otherwise `<= targetSize * 2`.
     */
    fun decodeBounded(
        j2kBytes: ByteArray,
        targetSize: Int = DEFAULT_BAKE_SIZE,
        strictBound: Boolean = false,
        decoder: (ByteArray, Int) -> J2kImage = J2kDecoder::decode,
    ): J2kImage? = runCatching {
        val safeTarget = targetSize.coerceAtLeast(1)
        val maxDecodedDim = if (strictBound) {
            safeTarget
        } else {
            (safeTarget.toLong() * 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val dims = J2kDecoder.probeDimensions(j2kBytes)
        val discard = if (dims != null) {
            var d = 0
            var dim = max(dims.first, dims.second)
            while (dim > maxDecodedDim && d < 4) {
                dim = (dim + 1) / 2
                d++
            }
            d
        } else {
            0
        }
        decoder(j2kBytes, discard)
    }.getOrNull()

    private fun blendImage(
        dst: ByteArray,
        dstSize: Int,
        src: J2kImage,
        isAlphaMask: Boolean,
        tintR: Float,
        tintG: Float,
        tintB: Float,
    ) {
        val sw = src.width
        val sh = src.height
        val sc = src.components
        val sData = src.data
        val tr = if (tintR.isFinite()) tintR.coerceIn(0f, 1f) else 1f
        val tg = if (tintG.isFinite()) tintG.coerceIn(0f, 1f) else 1f
        val tb = if (tintB.isFinite()) tintB.coerceIn(0f, 1f) else 1f
        val applyTint = !isAlphaMask && (tr != 1f || tg != 1f || tb != 1f)
        val tintLinR = if (applyTint) srgbToLinear(tr.toDouble()).toFloat() else 1f
        val tintLinG = if (applyTint) srgbToLinear(tg.toDouble()).toFloat() else 1f
        val tintLinB = if (applyTint) srgbToLinear(tb.toDouble()).toFloat() else 1f

        when {
            sw == dstSize && sh == dstSize -> blendDirect(
                dst = dst,
                dstSize = dstSize,
                sData = sData,
                sc = sc,
                isAlphaMask = isAlphaMask,
                applyTint = applyTint,
                tintLinR = tintLinR,
                tintLinG = tintLinG,
                tintLinB = tintLinB,
            )

            sw >= dstSize * 2 || sh >= dstSize * 2 -> blendBoxFilter(
                dst = dst,
                dstSize = dstSize,
                sData = sData,
                sw = sw,
                sh = sh,
                sc = sc,
                isAlphaMask = isAlphaMask,
                applyTint = applyTint,
                tintLinR = tintLinR,
                tintLinG = tintLinG,
                tintLinB = tintLinB,
            )

            else -> blendBilinear(
                dst = dst,
                dstSize = dstSize,
                sData = sData,
                sw = sw,
                sh = sh,
                sc = sc,
                isAlphaMask = isAlphaMask,
                applyTint = applyTint,
                tintLinR = tintLinR,
                tintLinG = tintLinG,
                tintLinB = tintLinB,
            )
        }
    }

    /** Direct 1:1 fast path when source and destination dimensions match. */
    private fun blendDirect(
        dst: ByteArray,
        dstSize: Int,
        sData: ByteArray,
        sc: Int,
        isAlphaMask: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
    ) {
        val pixelCount = dstSize * dstSize
        var sIdx = 0
        var dIdx = 0
        for (i in 0 until pixelCount) {
            val sr: Int
            val sg: Int
            val sb: Int
            val sa: Int
            when (sc) {
                1 -> {
                    val g = sData[sIdx].toInt() and 0xFF
                    sr = g
                    sg = g
                    sb = g
                    sa = if (isAlphaMask) g else 255
                }

                2 -> {
                    val g = sData[sIdx].toInt() and 0xFF
                    sr = g
                    sg = g
                    sb = g
                    sa = sData[sIdx + 1].toInt() and 0xFF
                }

                3 -> {
                    sr = sData[sIdx].toInt() and 0xFF
                    sg = sData[sIdx + 1].toInt() and 0xFF
                    sb = sData[sIdx + 2].toInt() and 0xFF
                    sa = if (isAlphaMask) {
                        ((77 * sr + 150 * sg + 29 * sb + 128) ushr 8).coerceIn(0, 255)
                    } else {
                        255
                    }
                }

                else -> {
                    sr = sData[sIdx].toInt() and 0xFF
                    sg = sData[sIdx + 1].toInt() and 0xFF
                    sb = sData[sIdx + 2].toInt() and 0xFF
                    sa = sData[sIdx + 3].toInt() and 0xFF
                }
            }
            if (isAlphaMask) {
                val da = dst[dIdx + 3].toInt() and 0xFF
                dst[dIdx + 3] = ((da * sa + 127) / 255).coerceIn(0, 255).toByte()
            } else if (sa == 255) {
                if (!applyTint) {
                    dst[dIdx] = sr.toByte()
                    dst[dIdx + 1] = sg.toByte()
                    dst[dIdx + 2] = sb.toByte()
                    dst[dIdx + 3] = (-1).toByte()
                } else {
                    dst[dIdx] = linearToSrgbByte(SRGB_TO_LINEAR[sr] * tintLinR)
                    dst[dIdx + 1] = linearToSrgbByte(SRGB_TO_LINEAR[sg] * tintLinG)
                    dst[dIdx + 2] = linearToSrgbByte(SRGB_TO_LINEAR[sb] * tintLinB)
                    dst[dIdx + 3] = (-1).toByte()
                }
            } else if (sa > 0) {
                val srcA = sa * INV_255
                val srcPremulR = SRGB_TO_LINEAR[sr] * tintLinR * srcA
                val srcPremulG = SRGB_TO_LINEAR[sg] * tintLinG * srcA
                val srcPremulB = SRGB_TO_LINEAR[sb] * tintLinB * srcA
                compositeLinearOver(dst, dIdx, srcPremulR, srcPremulG, srcPremulB, srcA)
            }
            sIdx += sc
            dIdx += 4
        }
    }

    /** Box-filter downsampling in premultiplied linear space when downsampling by 2x or more. */
    private fun blendBoxFilter(
        dst: ByteArray,
        dstSize: Int,
        sData: ByteArray,
        sw: Int,
        sh: Int,
        sc: Int,
        isAlphaMask: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
    ) {
        val x0Arr = IntArray(dstSize) { x -> (x * sw) / dstSize }
        val x1Arr = IntArray(dstSize) { x -> maxOf(x0Arr[x] + 1, ((x + 1) * sw) / dstSize).coerceAtMost(sw) }

        for (y in 0 until dstSize) {
            val y0 = (y * sh) / dstSize
            val y1 = maxOf(y0 + 1, ((y + 1) * sh) / dstSize).coerceAtMost(sh)
            val dstRow = y * dstSize * 4
            for (x in 0 until dstSize) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val count = (x1 - x0) * (y1 - y0)
                val invCount = 1f / count.toFloat()
                val dIdx = dstRow + x * 4

                if (isAlphaMask) {
                    var sumA = 0
                    for (sy in y0 until y1) {
                        var sIdx = (sy * sw + x0) * sc
                        for (sx in x0 until x1) {
                            sumA += sampleAlphaByte(sData, sIdx, sc, isAlphaMask = true)
                            sIdx += sc
                        }
                    }
                    val avgA = ((sumA * invCount) + 0.5f).toInt().coerceIn(0, 255)
                    val da = dst[dIdx + 3].toInt() and 0xFF
                    dst[dIdx + 3] = ((da * avgA + 127) / 255).coerceIn(0, 255).toByte()
                    continue
                }

                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumA = 0f
                for (sy in y0 until y1) {
                    var sIdx = (sy * sw + x0) * sc
                    for (sx in x0 until x1) {
                        val sa = sampleAlphaByte(sData, sIdx, sc, isAlphaMask = false)
                        if (sa > 0) {
                            val a = sa * INV_255
                            sumA += a
                            when (sc) {
                                1, 2 -> {
                                    val gLin = SRGB_TO_LINEAR[sData[sIdx].toInt() and 0xFF] * a
                                    sumR += gLin
                                    sumG += gLin
                                    sumB += gLin
                                }

                                else -> {
                                    sumR += SRGB_TO_LINEAR[sData[sIdx].toInt() and 0xFF] * a
                                    sumG += SRGB_TO_LINEAR[sData[sIdx + 1].toInt() and 0xFF] * a
                                    sumB += SRGB_TO_LINEAR[sData[sIdx + 2].toInt() and 0xFF] * a
                                }
                            }
                        }
                        sIdx += sc
                    }
                }
                val srcA = (sumA * invCount).coerceIn(0f, 1f)
                if (srcA > 0f) {
                    var srcPremulR = sumR * invCount
                    var srcPremulG = sumG * invCount
                    var srcPremulB = sumB * invCount
                    if (applyTint) {
                        srcPremulR *= tintLinR
                        srcPremulG *= tintLinG
                        srcPremulB *= tintLinB
                    }
                    compositeLinearOver(dst, dIdx, srcPremulR, srcPremulG, srcPremulB, srcA)
                }
            }
        }
    }

    /** Bilinear resampling in premultiplied linear space for other non-matching sizes. */
    private fun blendBilinear(
        dst: ByteArray,
        dstSize: Int,
        sData: ByteArray,
        sw: Int,
        sh: Int,
        sc: Int,
        isAlphaMask: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
    ) {
        val maxX = (sw - 1).toFloat()
        val maxY = (sh - 1).toFloat()
        val x0Arr = IntArray(dstSize)
        val x1Arr = IntArray(dstSize)
        val wxArr = FloatArray(dstSize)
        val scaleX = sw.toFloat() / dstSize.toFloat()
        val scaleY = sh.toFloat() / dstSize.toFloat()
        for (x in 0 until dstSize) {
            val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, maxX)
            val ix = floor(fx).toInt()
            x0Arr[x] = ix
            x1Arr[x] = (ix + 1).coerceAtMost(sw - 1)
            wxArr[x] = fx - ix
        }

        for (y in 0 until dstSize) {
            val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, maxY)
            val y0 = floor(fy).toInt()
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val wy = fy - y0
            val oneMinusWy = 1f - wy
            val row0 = y0 * sw
            val row1 = y1 * sw
            val dstRow = y * dstSize * 4

            for (x in 0 until dstSize) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val wx = wxArr[x]
                val oneMinusWx = 1f - wx

                val w00 = oneMinusWx * oneMinusWy
                val w10 = wx * oneMinusWy
                val w01 = oneMinusWx * wy
                val w11 = wx * wy

                val i00 = (row0 + x0) * sc
                val i10 = (row0 + x1) * sc
                val i01 = (row1 + x0) * sc
                val i11 = (row1 + x1) * sc
                val dIdx = dstRow + x * 4

                if (isAlphaMask) {
                    val a00 = sampleAlphaByte(sData, i00, sc, isAlphaMask = true)
                    val a10 = sampleAlphaByte(sData, i10, sc, isAlphaMask = true)
                    val a01 = sampleAlphaByte(sData, i01, sc, isAlphaMask = true)
                    val a11 = sampleAlphaByte(sData, i11, sc, isAlphaMask = true)
                    val sa = (a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11 + 0.5f).toInt().coerceIn(0, 255)
                    val da = dst[dIdx + 3].toInt() and 0xFF
                    dst[dIdx + 3] = ((da * sa + 127) / 255).coerceIn(0, 255).toByte()
                    continue
                }

                val a00 = sampleAlphaByte(sData, i00, sc, isAlphaMask = false) * INV_255
                val a10 = sampleAlphaByte(sData, i10, sc, isAlphaMask = false) * INV_255
                val a01 = sampleAlphaByte(sData, i01, sc, isAlphaMask = false) * INV_255
                val a11 = sampleAlphaByte(sData, i11, sc, isAlphaMask = false) * INV_255

                val pw00 = a00 * w00
                val pw10 = a10 * w10
                val pw01 = a01 * w01
                val pw11 = a11 * w11
                val srcA = (pw00 + pw10 + pw01 + pw11).coerceIn(0f, 1f)
                if (srcA <= 0f) continue

                var srcPremulR: Float
                var srcPremulG: Float
                var srcPremulB: Float
                if (sc <= 2) {
                    val g = SRGB_TO_LINEAR[sData[i00].toInt() and 0xFF] * pw00 +
                        SRGB_TO_LINEAR[sData[i10].toInt() and 0xFF] * pw10 +
                        SRGB_TO_LINEAR[sData[i01].toInt() and 0xFF] * pw01 +
                        SRGB_TO_LINEAR[sData[i11].toInt() and 0xFF] * pw11
                    srcPremulR = g
                    srcPremulG = g
                    srcPremulB = g
                } else {
                    srcPremulR = SRGB_TO_LINEAR[sData[i00].toInt() and 0xFF] * pw00 +
                        SRGB_TO_LINEAR[sData[i10].toInt() and 0xFF] * pw10 +
                        SRGB_TO_LINEAR[sData[i01].toInt() and 0xFF] * pw01 +
                        SRGB_TO_LINEAR[sData[i11].toInt() and 0xFF] * pw11
                    srcPremulG = SRGB_TO_LINEAR[sData[i00 + 1].toInt() and 0xFF] * pw00 +
                        SRGB_TO_LINEAR[sData[i10 + 1].toInt() and 0xFF] * pw10 +
                        SRGB_TO_LINEAR[sData[i01 + 1].toInt() and 0xFF] * pw01 +
                        SRGB_TO_LINEAR[sData[i11 + 1].toInt() and 0xFF] * pw11
                    srcPremulB = SRGB_TO_LINEAR[sData[i00 + 2].toInt() and 0xFF] * pw00 +
                        SRGB_TO_LINEAR[sData[i10 + 2].toInt() and 0xFF] * pw10 +
                        SRGB_TO_LINEAR[sData[i01 + 2].toInt() and 0xFF] * pw01 +
                        SRGB_TO_LINEAR[sData[i11 + 2].toInt() and 0xFF] * pw11
                }
                if (applyTint) {
                    srcPremulR *= tintLinR
                    srcPremulG *= tintLinG
                    srcPremulB *= tintLinB
                }
                compositeLinearOver(dst, dIdx, srcPremulR, srcPremulG, srcPremulB, srcA)
            }
        }
    }

    private fun sampleAlphaByte(sData: ByteArray, sIdx: Int, sc: Int, isAlphaMask: Boolean): Int = when (sc) {
        1 -> if (isAlphaMask) sData[sIdx].toInt() and 0xFF else 255

        2 -> sData[sIdx + 1].toInt() and 0xFF

        3 -> if (isAlphaMask) {
            val r = sData[sIdx].toInt() and 0xFF
            val g = sData[sIdx + 1].toInt() and 0xFF
            val b = sData[sIdx + 2].toInt() and 0xFF
            ((77 * r + 150 * g + 29 * b + 128) ushr 8).coerceIn(0, 255)
        } else {
            255
        }

        else -> sData[sIdx + 3].toInt() and 0xFF
    }

    /** Porter-Duff "over" compositing of premultiplied linear source over an sRGB RGBA8 destination pixel. */
    private fun compositeLinearOver(
        dst: ByteArray,
        dIdx: Int,
        srcPremulR: Float,
        srcPremulG: Float,
        srcPremulB: Float,
        srcA: Float,
    ) {
        if (srcA >= 1f) {
            dst[dIdx] = linearToSrgbByte(srcPremulR)
            dst[dIdx + 1] = linearToSrgbByte(srcPremulG)
            dst[dIdx + 2] = linearToSrgbByte(srcPremulB)
            dst[dIdx + 3] = (-1).toByte()
            return
        }
        val da = dst[dIdx + 3].toInt() and 0xFF
        val invSrcA = 1f - srcA
        if (da == 0) {
            val invA = 1f / srcA
            dst[dIdx] = linearToSrgbByte(srcPremulR * invA)
            dst[dIdx + 1] = linearToSrgbByte(srcPremulG * invA)
            dst[dIdx + 2] = linearToSrgbByte(srcPremulB * invA)
            dst[dIdx + 3] = (srcA * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
            return
        }
        val dstA = da * INV_255
        val dstWeight = dstA * invSrcA
        val outA = srcA + dstWeight
        if (outA <= 0f) return
        val invOutA = 1f / outA
        val dr = dst[dIdx].toInt() and 0xFF
        val dg = dst[dIdx + 1].toInt() and 0xFF
        val db = dst[dIdx + 2].toInt() and 0xFF
        val outLinR = (srcPremulR + SRGB_TO_LINEAR[dr] * dstWeight) * invOutA
        val outLinG = (srcPremulG + SRGB_TO_LINEAR[dg] * dstWeight) * invOutA
        val outLinB = (srcPremulB + SRGB_TO_LINEAR[db] * dstWeight) * invOutA
        dst[dIdx] = linearToSrgbByte(outLinR)
        dst[dIdx + 1] = linearToSrgbByte(outLinG)
        dst[dIdx + 2] = linearToSrgbByte(outLinB)
        dst[dIdx + 3] = (outA * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
    }

    /** Build a serialized avatar [TextureEntry] populating all baked texture slots. */
    fun buildBakedTextureEntry(bakedByIndex: Map<Int, UUID>, hasSkirt: Boolean): TextureEntry {
        val defaultFace = FaceAppearance(
            textureId = AvatarTextureSlots.IMG_DEFAULT_AVATAR,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val faces = LinkedHashMap<Int, FaceAppearance>()
        for (layer in BakedTextureLayer.entries) {
            val texId = bakedByIndex[layer.bakeIndex]
                ?: if ((layer == BakedTextureLayer.SKIRT && !hasSkirt) || layer.isBomOnly) AvatarTextureSlots.IMG_INVISIBLE else null
            if (texId != null && texId != Messages.NULL_UUID) {
                faces[layer.textureEntrySlot] = defaultFace.copy(textureId = texId)
            }
        }
        return TextureEntry(default = defaultFace, faces = faces)
    }
}
