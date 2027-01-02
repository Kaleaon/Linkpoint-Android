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

    internal enum class BlendMode {
        DIRECT,
        BOX_FILTER,
        BILINEAR,
    }

    /** Precomputed per-layer resampling metadata shared read-only across row-band workers. */
    internal class PreparedLayerBlend(
        val src: J2kImage,
        val isAlphaMask: Boolean,
        val applyTint: Boolean,
        val tintLinR: Float,
        val tintLinG: Float,
        val tintLinB: Float,
        val isOpaque: Boolean,
        val mode: BlendMode,
        val x0Arr: IntArray?,
        val x1Arr: IntArray?,
        val wxArr: FloatArray?,
    )

    private fun isFullyOpaque(sData: ByteArray, sc: Int, pixelCount: Int): Boolean = when (sc) {
        1, 3 -> true

        2 -> {
            val limit = minOf(sData.size, pixelCount * 2)
            var i = 1
            var opaque = true
            while (i < limit) {
                if (sData[i] != (-1).toByte()) {
                    opaque = false
                    break
                }
                i += 2
            }
            opaque
        }

        else -> {
            val limit = minOf(sData.size, pixelCount * 4)
            var i = 3
            var opaque = true
            while (i < limit) {
                if (sData[i] != (-1).toByte()) {
                    opaque = false
                    break
                }
                i += 4
            }
            opaque
        }
    }

    /**
     * Incremental streaming compositor that blends wearable textures one at a time onto a single
     * bounded premultiplied linear-light canvas so callers never retain an in-memory batch of
     * decoded [LayerInput]s and avoid repeated sRGB/linear conversions across wearable layers.
     */
    class StreamingCompositor(
        layer: BakedTextureLayer,
        bakeSize: Int = DEFAULT_BAKE_SIZE,
    ) {
        val size: Int = bakeSize.coerceIn(16, MAX_BAKE_SIZE)
        private val linearCanvas: FloatArray = FloatArray(size * size * 4)
        private var rgbaCache: ByteArray? = null
        private var rgbaDirty: Boolean = true
        var blendedCount: Int = 0
            private set

        init {
            val baByte = layer.baseRgba[3] and 0xFF
            if (baByte > 0) {
                val ba = baByte * INV_255
                val br = SRGB_TO_LINEAR[layer.baseRgba[0] and 0xFF] * ba
                val bg = SRGB_TO_LINEAR[layer.baseRgba[1] and 0xFF] * ba
                val bb = SRGB_TO_LINEAR[layer.baseRgba[2] and 0xFF] * ba
                var p = 0
                val total = linearCanvas.size
                while (p < total) {
                    linearCanvas[p] = br
                    linearCanvas[p + 1] = bg
                    linearCanvas[p + 2] = bb
                    linearCanvas[p + 3] = ba
                    p += 4
                }
            }
        }

        internal fun prepareBlend(
            image: J2kImage,
            isAlphaMask: Boolean = false,
            tintR: Float = 1f,
            tintG: Float = 1f,
            tintB: Float = 1f,
        ): PreparedLayerBlend? {
            if (image.width <= 0 || image.height <= 0 || image.components !in 1..4) return null
            val sw = image.width
            val sh = image.height
            val sc = image.components
            val tr = if (tintR.isFinite()) tintR.coerceIn(0f, 1f) else 1f
            val tg = if (tintG.isFinite()) tintG.coerceIn(0f, 1f) else 1f
            val tb = if (tintB.isFinite()) tintB.coerceIn(0f, 1f) else 1f
            val applyTint = !isAlphaMask && (tr != 1f || tg != 1f || tb != 1f)
            val tintLinR = if (applyTint) srgbToLinear(tr.toDouble()).toFloat() else 1f
            val tintLinG = if (applyTint) srgbToLinear(tg.toDouble()).toFloat() else 1f
            val tintLinB = if (applyTint) srgbToLinear(tb.toDouble()).toFloat() else 1f
            val isOpaque = !isAlphaMask && isFullyOpaque(image.data, sc, sw * sh)

            return when {
                sw == size && sh == size -> PreparedLayerBlend(
                    src = image,
                    isAlphaMask = isAlphaMask,
                    applyTint = applyTint,
                    tintLinR = tintLinR,
                    tintLinG = tintLinG,
                    tintLinB = tintLinB,
                    isOpaque = isOpaque,
                    mode = BlendMode.DIRECT,
                    x0Arr = null,
                    x1Arr = null,
                    wxArr = null,
                )

                sw >= size * 2 || sh >= size * 2 -> {
                    val x0Arr = IntArray(size) { x -> (x * sw) / size }
                    val x1Arr = IntArray(size) { x -> maxOf(x0Arr[x] + 1, ((x + 1) * sw) / size).coerceAtMost(sw) }
                    PreparedLayerBlend(
                        src = image,
                        isAlphaMask = isAlphaMask,
                        applyTint = applyTint,
                        tintLinR = tintLinR,
                        tintLinG = tintLinG,
                        tintLinB = tintLinB,
                        isOpaque = isOpaque,
                        mode = BlendMode.BOX_FILTER,
                        x0Arr = x0Arr,
                        x1Arr = x1Arr,
                        wxArr = null,
                    )
                }

                else -> {
                    val maxX = (sw - 1).toFloat()
                    val scaleX = sw.toFloat() / size.toFloat()
                    val x0Arr = IntArray(size)
                    val x1Arr = IntArray(size)
                    val wxArr = FloatArray(size)
                    for (x in 0 until size) {
                        val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, maxX)
                        val ix = floor(fx).toInt()
                        x0Arr[x] = ix
                        x1Arr[x] = (ix + 1).coerceAtMost(sw - 1)
                        wxArr[x] = fx - ix
                    }
                    PreparedLayerBlend(
                        src = image,
                        isAlphaMask = isAlphaMask,
                        applyTint = applyTint,
                        tintLinR = tintLinR,
                        tintLinG = tintLinG,
                        tintLinB = tintLinB,
                        isOpaque = isOpaque,
                        mode = BlendMode.BILINEAR,
                        x0Arr = x0Arr,
                        x1Arr = x1Arr,
                        wxArr = wxArr,
                    )
                }
            }
        }

        internal fun recordBlended(count: Int) {
            blendedCount += count
            rgbaDirty = true
        }

        /**
         * Blend [prepared] onto disjoint destination rows `[startRow, endRow)` of [linearCanvas].
         * Safe to call concurrently from multiple worker coroutines on non-overlapping row ranges.
         */
        internal fun blendPreparedRows(prepared: PreparedLayerBlend, startRow: Int, endRow: Int) {
            val clampedStart = startRow.coerceIn(0, size)
            val clampedEnd = endRow.coerceIn(clampedStart, size)
            if (clampedStart >= clampedEnd) return
            when (prepared.mode) {
                BlendMode.DIRECT -> blendDirect(
                    dst = linearCanvas,
                    dstSize = size,
                    sData = prepared.src.data,
                    sc = prepared.src.components,
                    isAlphaMask = prepared.isAlphaMask,
                    isOpaque = prepared.isOpaque,
                    applyTint = prepared.applyTint,
                    tintLinR = prepared.tintLinR,
                    tintLinG = prepared.tintLinG,
                    tintLinB = prepared.tintLinB,
                    startRow = clampedStart,
                    endRow = clampedEnd,
                )

                BlendMode.BOX_FILTER -> blendBoxFilter(
                    dst = linearCanvas,
                    dstSize = size,
                    sData = prepared.src.data,
                    sw = prepared.src.width,
                    sh = prepared.src.height,
                    sc = prepared.src.components,
                    isAlphaMask = prepared.isAlphaMask,
                    isOpaque = prepared.isOpaque,
                    applyTint = prepared.applyTint,
                    tintLinR = prepared.tintLinR,
                    tintLinG = prepared.tintLinG,
                    tintLinB = prepared.tintLinB,
                    x0Arr = prepared.x0Arr!!,
                    x1Arr = prepared.x1Arr!!,
                    startRow = clampedStart,
                    endRow = clampedEnd,
                )

                BlendMode.BILINEAR -> blendBilinear(
                    dst = linearCanvas,
                    dstSize = size,
                    sData = prepared.src.data,
                    sw = prepared.src.width,
                    sh = prepared.src.height,
                    sc = prepared.src.components,
                    isAlphaMask = prepared.isAlphaMask,
                    isOpaque = prepared.isOpaque,
                    applyTint = prepared.applyTint,
                    tintLinR = prepared.tintLinR,
                    tintLinG = prepared.tintLinG,
                    tintLinB = prepared.tintLinB,
                    x0Arr = prepared.x0Arr!!,
                    x1Arr = prepared.x1Arr!!,
                    wxArr = prepared.wxArr!!,
                    startRow = clampedStart,
                    endRow = clampedEnd,
                )
            }
        }

        internal fun ensureRgbaBuffer(): ByteArray = rgbaCache ?: ByteArray(size * size * 4).also { rgbaCache = it }

        /**
         * Convert premultiplied linear rows `[startRow, endRow)` into sRGB RGBA8 bytes in [outRgba].
         * Safe to call concurrently from multiple worker coroutines on non-overlapping row ranges.
         */
        internal fun materializeRgbaRows(outRgba: ByteArray, startRow: Int, endRow: Int) {
            val clampedStart = startRow.coerceIn(0, size)
            val clampedEnd = endRow.coerceIn(clampedStart, size)
            if (clampedStart >= clampedEnd) return
            val linear = linearCanvas
            val lut = LINEAR_TO_SRGB
            var p = clampedStart * size * 4
            val end = clampedEnd * size * 4
            while (p < end) {
                val a = linear[p + 3].coerceIn(0f, 1f)
                val aByte = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
                if (aByte == 0) {
                    outRgba[p] = 0
                    outRgba[p + 1] = 0
                    outRgba[p + 2] = 0
                    outRgba[p + 3] = 0
                } else if (a >= 1f) {
                    outRgba[p] = lut[(linear[p] * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 1] = lut[(linear[p + 1] * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 2] = lut[(linear[p + 2] * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 3] = (-1).toByte()
                } else {
                    val invA = 1f / a
                    outRgba[p] = lut[(linear[p] * invA * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 1] = lut[(linear[p + 1] * invA * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 2] = lut[(linear[p + 2] * invA * LINEAR_TO_SRGB_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_STEPS)]
                    outRgba[p + 3] = aByte.toByte()
                }
                p += 4
            }
        }

        internal fun markRgbaMaterialized() {
            rgbaDirty = false
        }

        fun blend(
            image: J2kImage,
            isAlphaMask: Boolean = false,
            tintR: Float = 1f,
            tintG: Float = 1f,
            tintB: Float = 1f,
        ) {
            blendedCount++
            val prepared = prepareBlend(
                image = image,
                isAlphaMask = isAlphaMask,
                tintR = tintR,
                tintG = tintG,
                tintB = tintB,
            ) ?: return
            rgbaDirty = true
            blendPreparedRows(prepared, 0, size)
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

        fun toRgba(): ByteArray {
            val out = ensureRgbaBuffer()
            if (rgbaDirty) {
                materializeRgbaRows(out, 0, size)
                rgbaDirty = false
            }
            return out
        }

        fun encodeToJ2k(): ByteArray = J2kEncoder.encode(
            width = size,
            height = size,
            components = 4,
            pixels = toRgba(),
            options = app.linkpoint.core.image.J2kEncodeOptions(resizeToPowerOfTwo = false),
        ).bytes

        /** Return both the composited top-row-first RGBA buffer and the encoded JPEG 2000 codestream. */
        fun finish(): CompositeBakeResult {
            val rgba = toRgba()
            return CompositeBakeResult(
                width = size,
                height = size,
                rgba = rgba,
                j2kBytes = J2kEncoder.encode(
                    width = size,
                    height = size,
                    components = 4,
                    pixels = rgba,
                    options = app.linkpoint.core.image.J2kEncodeOptions(resizeToPowerOfTwo = false),
                ).bytes,
            )
        }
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

    /** Direct 1:1 fast path when source and destination dimensions match. */
    private fun blendDirect(
        dst: FloatArray,
        dstSize: Int,
        sData: ByteArray,
        sc: Int,
        isAlphaMask: Boolean,
        isOpaque: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
        startRow: Int,
        endRow: Int,
    ) {
        val srgb = SRGB_TO_LINEAR
        val pixelCount = (endRow - startRow) * dstSize
        var sIdx = startRow * dstSize * sc
        var dIdx = startRow * dstSize * 4

        if (isAlphaMask) {
            for (i in 0 until pixelCount) {
                val sa = sampleAlphaByte(sData, sIdx, sc, isAlphaMask = true)
                if (sa == 0) {
                    dst[dIdx] = 0f
                    dst[dIdx + 1] = 0f
                    dst[dIdx + 2] = 0f
                    dst[dIdx + 3] = 0f
                } else if (sa < 255) {
                    val maskA = sa * INV_255
                    dst[dIdx] *= maskA
                    dst[dIdx + 1] *= maskA
                    dst[dIdx + 2] *= maskA
                    dst[dIdx + 3] *= maskA
                }
                sIdx += sc
                dIdx += 4
            }
            return
        }

        if (isOpaque) {
            if (sc <= 2) {
                if (applyTint) {
                    for (i in 0 until pixelCount) {
                        val g = srgb[sData[sIdx].toInt() and 0xFF]
                        dst[dIdx] = g * tintLinR
                        dst[dIdx + 1] = g * tintLinG
                        dst[dIdx + 2] = g * tintLinB
                        dst[dIdx + 3] = 1f
                        sIdx += sc
                        dIdx += 4
                    }
                } else {
                    for (i in 0 until pixelCount) {
                        val g = srgb[sData[sIdx].toInt() and 0xFF]
                        dst[dIdx] = g
                        dst[dIdx + 1] = g
                        dst[dIdx + 2] = g
                        dst[dIdx + 3] = 1f
                        sIdx += sc
                        dIdx += 4
                    }
                }
            } else if (applyTint) {
                for (i in 0 until pixelCount) {
                    dst[dIdx] = srgb[sData[sIdx].toInt() and 0xFF] * tintLinR
                    dst[dIdx + 1] = srgb[sData[sIdx + 1].toInt() and 0xFF] * tintLinG
                    dst[dIdx + 2] = srgb[sData[sIdx + 2].toInt() and 0xFF] * tintLinB
                    dst[dIdx + 3] = 1f
                    sIdx += sc
                    dIdx += 4
                }
            } else {
                for (i in 0 until pixelCount) {
                    dst[dIdx] = srgb[sData[sIdx].toInt() and 0xFF]
                    dst[dIdx + 1] = srgb[sData[sIdx + 1].toInt() and 0xFF]
                    dst[dIdx + 2] = srgb[sData[sIdx + 2].toInt() and 0xFF]
                    dst[dIdx + 3] = 1f
                    sIdx += sc
                    dIdx += 4
                }
            }
            return
        }

        for (i in 0 until pixelCount) {
            val sa = if (sc == 2) sData[sIdx + 1].toInt() and 0xFF else sData[sIdx + 3].toInt() and 0xFF
            if (sa == 255) {
                if (sc == 2) {
                    val g = srgb[sData[sIdx].toInt() and 0xFF]
                    if (applyTint) {
                        dst[dIdx] = g * tintLinR
                        dst[dIdx + 1] = g * tintLinG
                        dst[dIdx + 2] = g * tintLinB
                    } else {
                        dst[dIdx] = g
                        dst[dIdx + 1] = g
                        dst[dIdx + 2] = g
                    }
                } else if (applyTint) {
                    dst[dIdx] = srgb[sData[sIdx].toInt() and 0xFF] * tintLinR
                    dst[dIdx + 1] = srgb[sData[sIdx + 1].toInt() and 0xFF] * tintLinG
                    dst[dIdx + 2] = srgb[sData[sIdx + 2].toInt() and 0xFF] * tintLinB
                } else {
                    dst[dIdx] = srgb[sData[sIdx].toInt() and 0xFF]
                    dst[dIdx + 1] = srgb[sData[sIdx + 1].toInt() and 0xFF]
                    dst[dIdx + 2] = srgb[sData[sIdx + 2].toInt() and 0xFF]
                }
                dst[dIdx + 3] = 1f
            } else if (sa > 0) {
                val srcA = sa * INV_255
                val invSrcA = 1f - srcA
                if (sc == 2) {
                    val g = srgb[sData[sIdx].toInt() and 0xFF] * srcA
                    dst[dIdx] = g * tintLinR + dst[dIdx] * invSrcA
                    dst[dIdx + 1] = g * tintLinG + dst[dIdx + 1] * invSrcA
                    dst[dIdx + 2] = g * tintLinB + dst[dIdx + 2] * invSrcA
                } else {
                    val srcR = srgb[sData[sIdx].toInt() and 0xFF] * tintLinR * srcA
                    val srcG = srgb[sData[sIdx + 1].toInt() and 0xFF] * tintLinG * srcA
                    val srcB = srgb[sData[sIdx + 2].toInt() and 0xFF] * tintLinB * srcA
                    dst[dIdx] = srcR + dst[dIdx] * invSrcA
                    dst[dIdx + 1] = srcG + dst[dIdx + 1] * invSrcA
                    dst[dIdx + 2] = srcB + dst[dIdx + 2] * invSrcA
                }
                dst[dIdx + 3] = srcA + dst[dIdx + 3] * invSrcA
            }
            sIdx += sc
            dIdx += 4
        }
    }

    /** Box-filter downsampling in premultiplied linear space when downsampling by 2x or more. */
    private fun blendBoxFilter(
        dst: FloatArray,
        dstSize: Int,
        sData: ByteArray,
        sw: Int,
        sh: Int,
        sc: Int,
        isAlphaMask: Boolean,
        isOpaque: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
        x0Arr: IntArray,
        x1Arr: IntArray,
        startRow: Int,
        endRow: Int,
    ) {
        val srgb = SRGB_TO_LINEAR

        if (isAlphaMask) {
            for (y in startRow until endRow) {
                val y0 = (y * sh) / dstSize
                val y1 = maxOf(y0 + 1, ((y + 1) * sh) / dstSize).coerceAtMost(sh)
                val dstRow = y * dstSize * 4
                for (x in 0 until dstSize) {
                    val x0 = x0Arr[x]
                    val x1 = x1Arr[x]
                    val invCount = 1f / ((x1 - x0) * (y1 - y0)).toFloat()
                    var sumA = 0
                    for (sy in y0 until y1) {
                        var sIdx = (sy * sw + x0) * sc
                        for (sx in x0 until x1) {
                            sumA += sampleAlphaByte(sData, sIdx, sc, isAlphaMask = true)
                            sIdx += sc
                        }
                    }
                    val avgA = ((sumA * invCount) + 0.5f).toInt().coerceIn(0, 255)
                    val dIdx = dstRow + x * 4
                    if (avgA == 0) {
                        dst[dIdx] = 0f
                        dst[dIdx + 1] = 0f
                        dst[dIdx + 2] = 0f
                        dst[dIdx + 3] = 0f
                    } else if (avgA < 255) {
                        val maskA = avgA * INV_255
                        dst[dIdx] *= maskA
                        dst[dIdx + 1] *= maskA
                        dst[dIdx + 2] *= maskA
                        dst[dIdx + 3] *= maskA
                    }
                }
            }
            return
        }

        if (isOpaque) {
            for (y in startRow until endRow) {
                val y0 = (y * sh) / dstSize
                val y1 = maxOf(y0 + 1, ((y + 1) * sh) / dstSize).coerceAtMost(sh)
                val dstRow = y * dstSize * 4
                for (x in 0 until dstSize) {
                    val x0 = x0Arr[x]
                    val x1 = x1Arr[x]
                    val invCount = 1f / ((x1 - x0) * (y1 - y0)).toFloat()
                    val dIdx = dstRow + x * 4
                    if (sc <= 2) {
                        var sumG = 0f
                        for (sy in y0 until y1) {
                            var sIdx = (sy * sw + x0) * sc
                            for (sx in x0 until x1) {
                                sumG += srgb[sData[sIdx].toInt() and 0xFF]
                                sIdx += sc
                            }
                        }
                        val g = sumG * invCount
                        if (applyTint) {
                            dst[dIdx] = g * tintLinR
                            dst[dIdx + 1] = g * tintLinG
                            dst[dIdx + 2] = g * tintLinB
                        } else {
                            dst[dIdx] = g
                            dst[dIdx + 1] = g
                            dst[dIdx + 2] = g
                        }
                    } else {
                        var sumR = 0f
                        var sumG = 0f
                        var sumB = 0f
                        for (sy in y0 until y1) {
                            var sIdx = (sy * sw + x0) * sc
                            for (sx in x0 until x1) {
                                sumR += srgb[sData[sIdx].toInt() and 0xFF]
                                sumG += srgb[sData[sIdx + 1].toInt() and 0xFF]
                                sumB += srgb[sData[sIdx + 2].toInt() and 0xFF]
                                sIdx += sc
                            }
                        }
                        if (applyTint) {
                            dst[dIdx] = sumR * invCount * tintLinR
                            dst[dIdx + 1] = sumG * invCount * tintLinG
                            dst[dIdx + 2] = sumB * invCount * tintLinB
                        } else {
                            dst[dIdx] = sumR * invCount
                            dst[dIdx + 1] = sumG * invCount
                            dst[dIdx + 2] = sumB * invCount
                        }
                    }
                    dst[dIdx + 3] = 1f
                }
            }
            return
        }

        for (y in startRow until endRow) {
            val y0 = (y * sh) / dstSize
            val y1 = maxOf(y0 + 1, ((y + 1) * sh) / dstSize).coerceAtMost(sh)
            val dstRow = y * dstSize * 4
            for (x in 0 until dstSize) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val count = (x1 - x0) * (y1 - y0)
                val invCount = 1f / count.toFloat()
                val dIdx = dstRow + x * 4

                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumABytes = 0
                for (sy in y0 until y1) {
                    var sIdx = (sy * sw + x0) * sc
                    for (sx in x0 until x1) {
                        val sa = if (sc == 2) sData[sIdx + 1].toInt() and 0xFF else sData[sIdx + 3].toInt() and 0xFF
                        if (sa > 0) {
                            sumABytes += sa
                            val a = sa * INV_255
                            if (sc == 2) {
                                val gLin = srgb[sData[sIdx].toInt() and 0xFF] * a
                                sumR += gLin
                                sumG += gLin
                                sumB += gLin
                            } else {
                                sumR += srgb[sData[sIdx].toInt() and 0xFF] * a
                                sumG += srgb[sData[sIdx + 1].toInt() and 0xFF] * a
                                sumB += srgb[sData[sIdx + 2].toInt() and 0xFF] * a
                            }
                        }
                        sIdx += sc
                    }
                }
                if (sumABytes == 0) continue
                var srcPremulR = sumR * invCount
                var srcPremulG = sumG * invCount
                var srcPremulB = sumB * invCount
                if (applyTint) {
                    srcPremulR *= tintLinR
                    srcPremulG *= tintLinG
                    srcPremulB *= tintLinB
                }
                if (sumABytes == count * 255) {
                    dst[dIdx] = srcPremulR
                    dst[dIdx + 1] = srcPremulG
                    dst[dIdx + 2] = srcPremulB
                    dst[dIdx + 3] = 1f
                } else {
                    val srcA = (sumABytes * INV_255 * invCount).coerceIn(0f, 1f)
                    val invSrcA = 1f - srcA
                    dst[dIdx] = srcPremulR + dst[dIdx] * invSrcA
                    dst[dIdx + 1] = srcPremulG + dst[dIdx + 1] * invSrcA
                    dst[dIdx + 2] = srcPremulB + dst[dIdx + 2] * invSrcA
                    dst[dIdx + 3] = srcA + dst[dIdx + 3] * invSrcA
                }
            }
        }
    }

    /** Bilinear resampling in premultiplied linear space for other non-matching sizes. */
    private fun blendBilinear(
        dst: FloatArray,
        dstSize: Int,
        sData: ByteArray,
        sw: Int,
        sh: Int,
        sc: Int,
        isAlphaMask: Boolean,
        isOpaque: Boolean,
        applyTint: Boolean,
        tintLinR: Float,
        tintLinG: Float,
        tintLinB: Float,
        x0Arr: IntArray,
        x1Arr: IntArray,
        wxArr: FloatArray,
        startRow: Int,
        endRow: Int,
    ) {
        val srgb = SRGB_TO_LINEAR
        val maxY = (sh - 1).toFloat()
        val scaleY = sh.toFloat() / dstSize.toFloat()

        if (isAlphaMask) {
            for (y in startRow until endRow) {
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

                    val a00 = sampleAlphaByte(sData, (row0 + x0) * sc, sc, isAlphaMask = true)
                    val a10 = sampleAlphaByte(sData, (row0 + x1) * sc, sc, isAlphaMask = true)
                    val a01 = sampleAlphaByte(sData, (row1 + x0) * sc, sc, isAlphaMask = true)
                    val a11 = sampleAlphaByte(sData, (row1 + x1) * sc, sc, isAlphaMask = true)
                    val sa = (a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11 + 0.5f).toInt().coerceIn(0, 255)
                    val dIdx = dstRow + x * 4
                    if (sa == 0) {
                        dst[dIdx] = 0f
                        dst[dIdx + 1] = 0f
                        dst[dIdx + 2] = 0f
                        dst[dIdx + 3] = 0f
                    } else if (sa < 255) {
                        val maskA = sa * INV_255
                        dst[dIdx] *= maskA
                        dst[dIdx + 1] *= maskA
                        dst[dIdx + 2] *= maskA
                        dst[dIdx + 3] *= maskA
                    }
                }
            }
            return
        }

        if (isOpaque) {
            for (y in startRow until endRow) {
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

                    if (sc <= 2) {
                        val g = srgb[sData[i00].toInt() and 0xFF] * w00 +
                            srgb[sData[i10].toInt() and 0xFF] * w10 +
                            srgb[sData[i01].toInt() and 0xFF] * w01 +
                            srgb[sData[i11].toInt() and 0xFF] * w11
                        if (applyTint) {
                            dst[dIdx] = g * tintLinR
                            dst[dIdx + 1] = g * tintLinG
                            dst[dIdx + 2] = g * tintLinB
                        } else {
                            dst[dIdx] = g
                            dst[dIdx + 1] = g
                            dst[dIdx + 2] = g
                        }
                    } else {
                        val r = srgb[sData[i00].toInt() and 0xFF] * w00 +
                            srgb[sData[i10].toInt() and 0xFF] * w10 +
                            srgb[sData[i01].toInt() and 0xFF] * w01 +
                            srgb[sData[i11].toInt() and 0xFF] * w11
                        val g = srgb[sData[i00 + 1].toInt() and 0xFF] * w00 +
                            srgb[sData[i10 + 1].toInt() and 0xFF] * w10 +
                            srgb[sData[i01 + 1].toInt() and 0xFF] * w01 +
                            srgb[sData[i11 + 1].toInt() and 0xFF] * w11
                        val b = srgb[sData[i00 + 2].toInt() and 0xFF] * w00 +
                            srgb[sData[i10 + 2].toInt() and 0xFF] * w10 +
                            srgb[sData[i01 + 2].toInt() and 0xFF] * w01 +
                            srgb[sData[i11 + 2].toInt() and 0xFF] * w11
                        if (applyTint) {
                            dst[dIdx] = r * tintLinR
                            dst[dIdx + 1] = g * tintLinG
                            dst[dIdx + 2] = b * tintLinB
                        } else {
                            dst[dIdx] = r
                            dst[dIdx + 1] = g
                            dst[dIdx + 2] = b
                        }
                    }
                    dst[dIdx + 3] = 1f
                }
            }
            return
        }

        val alphaOffset = if (sc == 2) 1 else 3
        for (y in startRow until endRow) {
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
                val i00 = (row0 + x0) * sc
                val i10 = (row0 + x1) * sc
                val i01 = (row1 + x0) * sc
                val i11 = (row1 + x1) * sc

                val sa00 = sData[i00 + alphaOffset].toInt() and 0xFF
                val sa10 = sData[i10 + alphaOffset].toInt() and 0xFF
                val sa01 = sData[i01 + alphaOffset].toInt() and 0xFF
                val sa11 = sData[i11 + alphaOffset].toInt() and 0xFF
                if ((sa00 or sa10 or sa01 or sa11) == 0) continue

                val wx = wxArr[x]
                val oneMinusWx = 1f - wx
                val w00 = oneMinusWx * oneMinusWy
                val w10 = wx * oneMinusWy
                val w01 = oneMinusWx * wy
                val w11 = wx * wy
                val dIdx = dstRow + x * 4

                if ((sa00 and sa10 and sa01 and sa11) == 255) {
                    if (sc == 2) {
                        val g = srgb[sData[i00].toInt() and 0xFF] * w00 +
                            srgb[sData[i10].toInt() and 0xFF] * w10 +
                            srgb[sData[i01].toInt() and 0xFF] * w01 +
                            srgb[sData[i11].toInt() and 0xFF] * w11
                        if (applyTint) {
                            dst[dIdx] = g * tintLinR
                            dst[dIdx + 1] = g * tintLinG
                            dst[dIdx + 2] = g * tintLinB
                        } else {
                            dst[dIdx] = g
                            dst[dIdx + 1] = g
                            dst[dIdx + 2] = g
                        }
                    } else {
                        val r = srgb[sData[i00].toInt() and 0xFF] * w00 +
                            srgb[sData[i10].toInt() and 0xFF] * w10 +
                            srgb[sData[i01].toInt() and 0xFF] * w01 +
                            srgb[sData[i11].toInt() and 0xFF] * w11
                        val g = srgb[sData[i00 + 1].toInt() and 0xFF] * w00 +
                            srgb[sData[i10 + 1].toInt() and 0xFF] * w10 +
                            srgb[sData[i01 + 1].toInt() and 0xFF] * w01 +
                            srgb[sData[i11 + 1].toInt() and 0xFF] * w11
                        val b = srgb[sData[i00 + 2].toInt() and 0xFF] * w00 +
                            srgb[sData[i10 + 2].toInt() and 0xFF] * w10 +
                            srgb[sData[i01 + 2].toInt() and 0xFF] * w01 +
                            srgb[sData[i11 + 2].toInt() and 0xFF] * w11
                        if (applyTint) {
                            dst[dIdx] = r * tintLinR
                            dst[dIdx + 1] = g * tintLinG
                            dst[dIdx + 2] = b * tintLinB
                        } else {
                            dst[dIdx] = r
                            dst[dIdx + 1] = g
                            dst[dIdx + 2] = b
                        }
                    }
                    dst[dIdx + 3] = 1f
                    continue
                }

                val pw00 = sa00 * INV_255 * w00
                val pw10 = sa10 * INV_255 * w10
                val pw01 = sa01 * INV_255 * w01
                val pw11 = sa11 * INV_255 * w11
                val srcA = (pw00 + pw10 + pw01 + pw11).coerceIn(0f, 1f)
                if (srcA <= 0f) continue

                var srcPremulR: Float
                var srcPremulG: Float
                var srcPremulB: Float
                if (sc == 2) {
                    val g = srgb[sData[i00].toInt() and 0xFF] * pw00 +
                        srgb[sData[i10].toInt() and 0xFF] * pw10 +
                        srgb[sData[i01].toInt() and 0xFF] * pw01 +
                        srgb[sData[i11].toInt() and 0xFF] * pw11
                    srcPremulR = g
                    srcPremulG = g
                    srcPremulB = g
                } else {
                    srcPremulR = srgb[sData[i00].toInt() and 0xFF] * pw00 +
                        srgb[sData[i10].toInt() and 0xFF] * pw10 +
                        srgb[sData[i01].toInt() and 0xFF] * pw01 +
                        srgb[sData[i11].toInt() and 0xFF] * pw11
                    srcPremulG = srgb[sData[i00 + 1].toInt() and 0xFF] * pw00 +
                        srgb[sData[i10 + 1].toInt() and 0xFF] * pw10 +
                        srgb[sData[i01 + 1].toInt() and 0xFF] * pw01 +
                        srgb[sData[i11 + 1].toInt() and 0xFF] * pw11
                    srcPremulB = srgb[sData[i00 + 2].toInt() and 0xFF] * pw00 +
                        srgb[sData[i10 + 2].toInt() and 0xFF] * pw10 +
                        srgb[sData[i01 + 2].toInt() and 0xFF] * pw01 +
                        srgb[sData[i11 + 2].toInt() and 0xFF] * pw11
                }
                if (applyTint) {
                    srcPremulR *= tintLinR
                    srcPremulG *= tintLinG
                    srcPremulB *= tintLinB
                }
                val invSrcA = 1f - srcA
                dst[dIdx] = srcPremulR + dst[dIdx] * invSrcA
                dst[dIdx + 1] = srcPremulG + dst[dIdx + 1] * invSrcA
                dst[dIdx + 2] = srcPremulB + dst[dIdx + 2] * invSrcA
                dst[dIdx + 3] = srcA + dst[dIdx + 3] * invSrcA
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
