package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The legacy particle system block (PSBlock) of an object, decoded. */
data class ParticleParams(
    val partFlags: Long,
    val pattern: Int,
    val maxAge: Float,
    val startAge: Float,
    val innerAngle: Float,
    val outerAngle: Float,
    val burstRate: Float,
    val burstRadius: Float,
    val burstSpeedMin: Float,
    val burstSpeedMax: Float,
    val burstPartCount: Int,
    val angularVelocity: Vec3,
    val partAcceleration: Vec3,
    val textureId: UUID,
    val targetId: UUID,
    val dataFlags: Long,
    val partMaxAge: Float,
    val startColor: FloatArray,
    val endColor: FloatArray,
    val startScaleX: Float,
    val startScaleY: Float,
    val endScaleX: Float,
    val endScaleY: Float,
    val startGlow: Float = 0f,
    val endGlow: Float = 0f,
    val blendFuncSource: Int = BF_SOURCE_ALPHA,
    val blendFuncDest: Int = BF_ONE_MINUS_SOURCE_ALPHA,
) {
    val interpColor get() = dataFlags and 0x001L != 0L
    val interpScale get() = dataFlags and 0x002L != 0L
    val bounce get() = dataFlags and 0x004L != 0L
    val wind get() = dataFlags and 0x008L != 0L
    val followSrc get() = dataFlags and 0x010L != 0L
    val followVelocity get() = dataFlags and 0x020L != 0L
    val targetPos get() = dataFlags and 0x040L != 0L
    val targetLinear get() = dataFlags and 0x080L != 0L
    val emissive get() = dataFlags and 0x100L != 0L
    val ribbon get() = dataFlags and 0x400L != 0L
    val objectRelative get() = partFlags and 0x01L != 0L

    /** Packed `(blendFuncSource, blendFuncDest)` key for zero-allocation batching. */
    val blendMode: Int get() = packBlendMode(blendFuncSource, blendFuncDest)

    /**
     * Encode this particle system into the Second Life / OpenSim binary PSBlock wire format
     * matching [parse]. Emits the 86-byte legacy layout when neither glow nor blend extensions
     * are needed, or the 94..98-byte extended layout with `SYS_SIZE` / data-block headers when
     * glow or custom blend modes are active.
     */
    fun encode(): ByteArray {
        val includeGlow = (dataFlags and FLAG_GLOW_EXT) != 0L || startGlow != 0f || endGlow != 0f
        val safeBlendSrc = sanitizeBlendFunc(blendFuncSource, BF_SOURCE_ALPHA)
        val safeBlendDst = sanitizeBlendFunc(blendFuncDest, BF_ONE_MINUS_SOURCE_ALPHA)
        val includeBlend = (dataFlags and FLAG_BLEND_EXT) != 0L ||
            safeBlendSrc != BF_SOURCE_ALPHA ||
            safeBlendDst != BF_ONE_MINUS_SOURCE_ALPHA
        val extended = includeGlow || includeBlend
        val effectiveDataFlags = if (extended) {
            (dataFlags and (FLAG_GLOW_EXT or FLAG_BLEND_EXT).inv()) or
                (if (includeGlow) FLAG_GLOW_EXT else 0L) or
                (if (includeBlend) FLAG_BLEND_EXT else 0L)
        } else {
            dataFlags and (FLAG_GLOW_EXT or FLAG_BLEND_EXT).inv()
        }
        val dataBlockSize = (LEGACY_SIZE - SYS_SIZE) +
            (if (includeGlow) 2 else 0) +
            (if (includeBlend) 2 else 0)
        val totalSize = if (extended) 4 + SYS_SIZE + 4 + dataBlockSize else LEGACY_SIZE
        val out = ByteArray(totalSize)
        var pos = 0

        fun putU8(v: Int) {
            out[pos++] = (v and 0xFF).toByte()
        }

        fun putU16(v: Int) {
            out[pos++] = (v and 0xFF).toByte()
            out[pos++] = ((v ushr 8) and 0xFF).toByte()
        }

        fun putU32(v: Long) {
            out[pos++] = (v and 0xFFL).toByte()
            out[pos++] = ((v ushr 8) and 0xFFL).toByte()
            out[pos++] = ((v ushr 16) and 0xFFL).toByte()
            out[pos++] = ((v ushr 24) and 0xFFL).toByte()
        }

        fun putUuid(id: UUID) {
            val msb = id.mostSignificantBits
            val lsb = id.leastSignificantBits
            for (s in 56 downTo 0 step 8) putU8(((msb ushr s) and 0xFFL).toInt())
            for (s in 56 downTo 0 step 8) putU8(((lsb ushr s) and 0xFFL).toInt())
        }

        fun putFixed(value: Float, signed: Boolean, intBits: Int, fracBits: Int) {
            val safe = if (value.isFinite()) value else 0f
            val totalBits = intBits + fracBits + if (signed) 1 else 0
            val maxRaw = (1 shl totalBits) - 1
            val shifted = if (signed) safe + (1 shl intBits).toFloat() else safe
            val raw = (shifted * (1 shl fracBits).toFloat()).roundToInt().coerceIn(0, maxRaw)
            if (totalBits <= 8) {
                putU8(raw)
            } else if (totalBits <= 16) {
                putU16(raw)
            } else {
                putU32(raw.toLong())
            }
        }

        fun putColor4(rgba: FloatArray) {
            for (i in 0 until 4) {
                val c = if (i < rgba.size && rgba[i].isFinite()) rgba[i].coerceIn(0f, 1f) else 1f
                putU8((c * 255f).roundToInt().coerceIn(0, 255))
            }
        }

        if (extended) {
            putU32(SYS_SIZE.toLong())
        }
        putU32(0L) // CRC (ignored by viewers and simulators)
        putU32(partFlags)
        putU8(pattern)
        putFixed(maxAge, signed = false, intBits = 8, fracBits = 8)
        putFixed(startAge, signed = false, intBits = 8, fracBits = 8)
        putFixed(innerAngle, signed = false, intBits = 3, fracBits = 5)
        putFixed(outerAngle, signed = false, intBits = 3, fracBits = 5)
        putFixed(burstRate, signed = false, intBits = 8, fracBits = 8)
        putFixed(burstRadius, signed = false, intBits = 8, fracBits = 8)
        putFixed(burstSpeedMin, signed = false, intBits = 8, fracBits = 8)
        putFixed(burstSpeedMax, signed = false, intBits = 8, fracBits = 8)
        putU8(burstPartCount.coerceIn(0, 255))
        putFixed(angularVelocity.x, signed = true, intBits = 8, fracBits = 7)
        putFixed(angularVelocity.y, signed = true, intBits = 8, fracBits = 7)
        putFixed(angularVelocity.z, signed = true, intBits = 8, fracBits = 7)
        putFixed(partAcceleration.x, signed = true, intBits = 8, fracBits = 7)
        putFixed(partAcceleration.y, signed = true, intBits = 8, fracBits = 7)
        putFixed(partAcceleration.z, signed = true, intBits = 8, fracBits = 7)
        putUuid(textureId)
        putUuid(targetId)

        if (extended) {
            putU32(dataBlockSize.toLong())
        }
        putU32(effectiveDataFlags)
        putFixed(partMaxAge, signed = false, intBits = 8, fracBits = 8)
        putColor4(startColor)
        putColor4(endColor)
        putFixed(startScaleX, signed = false, intBits = 3, fracBits = 5)
        putFixed(startScaleY, signed = false, intBits = 3, fracBits = 5)
        putFixed(endScaleX, signed = false, intBits = 3, fracBits = 5)
        putFixed(endScaleY, signed = false, intBits = 3, fracBits = 5)
        if (includeGlow) {
            val sg = if (startGlow.isFinite()) startGlow.coerceIn(0f, 1f) else 0f
            val eg = if (endGlow.isFinite()) endGlow.coerceIn(0f, 1f) else 0f
            putU8((sg * 255f).roundToInt().coerceIn(0, 255))
            putU8((eg * 255f).roundToInt().coerceIn(0, 255))
        }
        if (includeBlend) {
            putU8(safeBlendSrc)
            putU8(safeBlendDst)
        }
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParticleParams) return false
        return partFlags == other.partFlags &&
            pattern == other.pattern &&
            maxAge == other.maxAge &&
            startAge == other.startAge &&
            innerAngle == other.innerAngle &&
            outerAngle == other.outerAngle &&
            burstRate == other.burstRate &&
            burstRadius == other.burstRadius &&
            burstSpeedMin == other.burstSpeedMin &&
            burstSpeedMax == other.burstSpeedMax &&
            burstPartCount == other.burstPartCount &&
            angularVelocity == other.angularVelocity &&
            partAcceleration == other.partAcceleration &&
            textureId == other.textureId &&
            targetId == other.targetId &&
            dataFlags == other.dataFlags &&
            partMaxAge == other.partMaxAge &&
            startColor.contentEquals(other.startColor) &&
            endColor.contentEquals(other.endColor) &&
            startScaleX == other.startScaleX &&
            startScaleY == other.startScaleY &&
            endScaleX == other.endScaleX &&
            endScaleY == other.endScaleY &&
            startGlow == other.startGlow &&
            endGlow == other.endGlow &&
            blendFuncSource == other.blendFuncSource &&
            blendFuncDest == other.blendFuncDest
    }

    override fun hashCode(): Int {
        var result = partFlags.hashCode()
        result = 31 * result + pattern
        result = 31 * result + maxAge.hashCode()
        result = 31 * result + startAge.hashCode()
        result = 31 * result + innerAngle.hashCode()
        result = 31 * result + outerAngle.hashCode()
        result = 31 * result + burstRate.hashCode()
        result = 31 * result + burstRadius.hashCode()
        result = 31 * result + burstSpeedMin.hashCode()
        result = 31 * result + burstSpeedMax.hashCode()
        result = 31 * result + burstPartCount
        result = 31 * result + angularVelocity.hashCode()
        result = 31 * result + partAcceleration.hashCode()
        result = 31 * result + textureId.hashCode()
        result = 31 * result + targetId.hashCode()
        result = 31 * result + dataFlags.hashCode()
        result = 31 * result + partMaxAge.hashCode()
        result = 31 * result + startColor.contentHashCode()
        result = 31 * result + endColor.contentHashCode()
        result = 31 * result + startScaleX.hashCode()
        result = 31 * result + startScaleY.hashCode()
        result = 31 * result + endScaleX.hashCode()
        result = 31 * result + endScaleY.hashCode()
        result = 31 * result + startGlow.hashCode()
        result = 31 * result + endGlow.hashCode()
        result = 31 * result + blendFuncSource
        result = 31 * result + blendFuncDest
        return result
    }

    companion object {
        const val SYS_SIZE = 68
        const val LEGACY_SIZE = 86
        const val MAX_SIZE = 98
        const val PATTERN_DROP = 0x01
        const val PATTERN_EXPLODE = 0x02
        const val PATTERN_ANGLE = 0x04
        const val PATTERN_ANGLE_CONE = 0x08
        const val PATTERN_ANGLE_CONE_EMPTY = 0x10

        const val FLAG_INTERP_COLOR: Long = 0x001L
        const val FLAG_INTERP_SCALE: Long = 0x002L
        const val FLAG_BOUNCE: Long = 0x004L
        const val FLAG_WIND: Long = 0x008L
        const val FLAG_FOLLOW_SRC: Long = 0x010L
        const val FLAG_FOLLOW_VELOCITY: Long = 0x020L
        const val FLAG_TARGET_POS: Long = 0x040L
        const val FLAG_TARGET_LINEAR: Long = 0x080L
        const val FLAG_EMISSIVE: Long = 0x100L
        const val FLAG_RIBBON: Long = 0x400L
        const val FLAG_GLOW_EXT: Long = 0x10000L
        const val FLAG_BLEND_EXT: Long = 0x20000L

        const val BF_ONE: Int = 0
        const val BF_ZERO: Int = 1
        const val BF_DEST_COLOR: Int = 2
        const val BF_SOURCE_COLOR: Int = 3
        const val BF_ONE_MINUS_DEST_COLOR: Int = 4
        const val BF_ONE_MINUS_SOURCE_COLOR: Int = 5
        const val BF_SOURCE_ALPHA: Int = 7
        const val BF_ONE_MINUS_SOURCE_ALPHA: Int = 9

        val DEFAULT_BLEND_MODE: Int = packBlendMode(BF_SOURCE_ALPHA, BF_ONE_MINUS_SOURCE_ALPHA)

        fun isValidBlendFunc(value: Int): Boolean = when (value) {
            BF_ONE,
            BF_ZERO,
            BF_DEST_COLOR,
            BF_SOURCE_COLOR,
            BF_ONE_MINUS_DEST_COLOR,
            BF_ONE_MINUS_SOURCE_COLOR,
            BF_SOURCE_ALPHA,
            BF_ONE_MINUS_SOURCE_ALPHA,
            -> true

            else -> false
        }

        fun sanitizeBlendFunc(value: Int, fallback: Int): Int = if (isValidBlendFunc(value)) value else fallback

        fun packBlendMode(blendFuncSource: Int, blendFuncDest: Int): Int {
            val src = sanitizeBlendFunc(blendFuncSource, BF_SOURCE_ALPHA)
            val dst = sanitizeBlendFunc(blendFuncDest, BF_ONE_MINUS_SOURCE_ALPHA)
            return (src and 0xFF) or ((dst and 0xFF) shl 8)
        }

        fun unpackBlendFuncSource(blendMode: Int): Int = sanitizeBlendFunc(blendMode and 0xFF, BF_SOURCE_ALPHA)

        fun unpackBlendFuncDest(blendMode: Int): Int = sanitizeBlendFunc((blendMode ushr 8) and 0xFF, BF_ONE_MINUS_SOURCE_ALPHA)

        /** Decode a PSBlock. Returns null for an empty or malformed block. */
        fun parse(data: ByteArray, start: Int = 0, end: Int = data.size): ParticleParams? {
            val size = end - start
            if (size < LEGACY_SIZE || size > MAX_SIZE) return null
            val c = Cursor(data, start, end)
            try {
                if (size > LEGACY_SIZE) {
                    if (c.u32().toInt() != SYS_SIZE) return null
                }
                val crcIgnored = c.u32()
                val partFlags = c.u32()
                val pattern = c.u8()
                val maxAge = c.fixed(false, 8, 8)
                val startAge = c.fixed(false, 8, 8)
                val inner = c.fixed(false, 3, 5)
                val outer = c.fixed(false, 3, 5)
                val rate = c.fixed(false, 8, 8)
                val radius = c.fixed(false, 8, 8)
                val smin = c.fixed(false, 8, 8)
                val smax = c.fixed(false, 8, 8)
                val count = c.u8()
                val av = Vec3(c.fixed(true, 8, 7), c.fixed(true, 8, 7), c.fixed(true, 8, 7))
                val acc = Vec3(c.fixed(true, 8, 7), c.fixed(true, 8, 7), c.fixed(true, 8, 7))
                val rawTex = c.uuid()
                // BoM sentinel = no particle texture, masked like nil.
                val tex = if (AvatarTextureSlots.isBomSentinel(rawTex)) UUID(0, 0) else rawTex
                val target = c.uuid()
                if (size > LEGACY_SIZE) c.u32() // size of the legacy data block
                val dataFlags = c.u32()
                val partMax = c.fixed(false, 8, 8)
                val sc = FloatArray(4) { c.u8() / 255f }
                val ec = FloatArray(4) { c.u8() / 255f }
                val ssx = c.fixed(false, 3, 5)
                val ssy = c.fixed(false, 3, 5)
                val esx = c.fixed(false, 3, 5)
                val esy = c.fixed(false, 3, 5)
                var sg = 0f
                var eg = 0f
                if (size > LEGACY_SIZE && dataFlags and FLAG_GLOW_EXT != 0L && c.remaining >= 2) {
                    sg = c.u8() / 255f
                    eg = c.u8() / 255f
                }
                var bfSrc = BF_SOURCE_ALPHA
                var bfDst = BF_ONE_MINUS_SOURCE_ALPHA
                if (size > LEGACY_SIZE && dataFlags and FLAG_BLEND_EXT != 0L && c.remaining >= 2) {
                    bfSrc = sanitizeBlendFunc(c.u8(), BF_SOURCE_ALPHA)
                    bfDst = sanitizeBlendFunc(c.u8(), BF_ONE_MINUS_SOURCE_ALPHA)
                }
                return ParticleParams(
                    partFlags = partFlags,
                    pattern = pattern,
                    maxAge = maxAge,
                    startAge = startAge,
                    innerAngle = inner,
                    outerAngle = outer,
                    burstRate = rate,
                    burstRadius = radius,
                    burstSpeedMin = smin,
                    burstSpeedMax = smax,
                    burstPartCount = count,
                    angularVelocity = av,
                    partAcceleration = acc,
                    textureId = tex,
                    targetId = target,
                    dataFlags = dataFlags,
                    partMaxAge = partMax,
                    startColor = sc,
                    endColor = ec,
                    startScaleX = ssx,
                    startScaleY = ssy,
                    endScaleX = esx,
                    endScaleY = esy,
                    startGlow = sg,
                    endGlow = eg,
                    blendFuncSource = bfSrc,
                    blendFuncDest = bfDst,
                )
            } catch (_: IndexOutOfBoundsException) {
                return null
            }
        }
    }

    private class Cursor(val d: ByteArray, var pos: Int, val end: Int = d.size) {
        val remaining get() = end - pos
        fun u8(): Int = d[pos++].toInt() and 0xFF
        fun u16(): Int = u8() or (u8() shl 8)
        fun u32(): Long = u16().toLong() or (u16().toLong() shl 16)
        fun uuid(): UUID {
            var msb = 0L
            var lsb = 0L
            repeat(8) { msb = (msb shl 8) or u8().toLong() }
            repeat(8) { lsb = (lsb shl 8) or u8().toLong() }
            return UUID(msb, lsb)
        }

        /** Fixed-point: signed values are stored offset by 2^intBits. */
        fun fixed(signed: Boolean, intBits: Int, fracBits: Int): Float {
            val total = intBits + fracBits + if (signed) 1 else 0
            val raw = if (total <= 8) {
                u8()
            } else if (total <= 16) {
                u16()
            } else {
                u32().toInt()
            }
            var v = raw.toFloat() / (1 shl fracBits)
            if (signed) v -= (1 shl intBits).toFloat()
            return v
        }
    }
}

class Particle(var x: Float, var y: Float, var z: Float, var vx: Float, var vy: Float, var vz: Float, var age: Float)

/**
 * A particle ready to draw: position in region metres, sRGB RGBA 0..1, size in metres,
 * interpolated glow 0..1, lighting/orientation flags, and world-space velocity in m/s.
 */
class ParticleSprite(
    val x: Float,
    val y: Float,
    val z: Float,
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
    val sizeX: Float,
    val sizeY: Float,
    val glow: Float = 0f,
    val emissive: Boolean = false,
    val followVelocity: Boolean = false,
    val vx: Float = 0f,
    val vy: Float = 0f,
    val vz: Float = 0f,
)

/**
 * Contiguous Structure-of-Arrays-style packed sprite buffer storing primitive float attributes
 * (`x, y, z, r, g, b, a, sizeX, sizeY, glow, vx, vy, vz`) and bit-packed integer flags
 * (`emissive`, `followVelocity`) without allocating [ParticleSprite] objects per frame.
 */
class ParticleSpriteBuffer(initialCapacity: Int = DEFAULT_INITIAL_CAPACITY) {
    private var floats: FloatArray
    private var flags: IntArray

    /** Number of packed sprites currently stored in this buffer. */
    var size: Int = 0
        private set

    /** Allocated sprite capacity before backing arrays need to grow. */
    val capacity: Int get() = flags.size

    val isEmpty: Boolean get() = size == 0
    val isNotEmpty: Boolean get() = size > 0

    init {
        require(initialCapacity >= 0) { "initialCapacity must be >= 0 (was $initialCapacity)" }
        floats = FloatArray(initialCapacity * FLOAT_STRIDE)
        flags = IntArray(initialCapacity)
    }

    /** Reset sprite count to zero while retaining backing arrays for allocation-free reuse. */
    fun clear() {
        size = 0
    }

    /** Ensure backing arrays can store at least [requiredSprites] sprites without reallocation. */
    fun ensureCapacity(requiredSprites: Int) {
        if (requiredSprites <= flags.size) return
        var nextCapacity = if (flags.isEmpty()) DEFAULT_INITIAL_CAPACITY else flags.size
        while (nextCapacity < requiredSprites) {
            nextCapacity *= 2
        }
        floats = floats.copyOf(nextCapacity * FLOAT_STRIDE)
        flags = flags.copyOf(nextCapacity)
    }

    /** Append one sprite using individual fields and boolean flags. */
    fun add(
        x: Float,
        y: Float,
        z: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
        sizeX: Float,
        sizeY: Float,
        glow: Float = 0f,
        emissive: Boolean = false,
        followVelocity: Boolean = false,
        vx: Float = 0f,
        vy: Float = 0f,
        vz: Float = 0f,
    ) {
        addWithPackedFlags(
            x = x,
            y = y,
            z = z,
            r = r,
            g = g,
            b = b,
            a = a,
            sizeX = sizeX,
            sizeY = sizeY,
            glow = glow,
            packedFlags = packFlags(emissive = emissive, followVelocity = followVelocity),
            vx = vx,
            vy = vy,
            vz = vz,
        )
    }

    /** Append one sprite from a legacy [ParticleSprite] instance (primarily for tests). */
    fun add(sprite: ParticleSprite) {
        add(
            x = sprite.x,
            y = sprite.y,
            z = sprite.z,
            r = sprite.r,
            g = sprite.g,
            b = sprite.b,
            a = sprite.a,
            sizeX = sprite.sizeX,
            sizeY = sprite.sizeY,
            glow = sprite.glow,
            emissive = sprite.emissive,
            followVelocity = sprite.followVelocity,
            vx = sprite.vx,
            vy = sprite.vy,
            vz = sprite.vz,
        )
    }

    /** Append one sprite with pre-packed [packedFlags] bits. */
    fun addWithPackedFlags(
        x: Float,
        y: Float,
        z: Float,
        r: Float,
        g: Float,
        b: Float,
        a: Float,
        sizeX: Float,
        sizeY: Float,
        glow: Float,
        packedFlags: Int,
        vx: Float,
        vy: Float,
        vz: Float,
    ) {
        val index = size
        ensureCapacity(index + 1)
        val base = index * FLOAT_STRIDE
        val dst = floats
        dst[base + OFFSET_X] = x
        dst[base + OFFSET_Y] = y
        dst[base + OFFSET_Z] = z
        dst[base + OFFSET_R] = r
        dst[base + OFFSET_G] = g
        dst[base + OFFSET_B] = b
        dst[base + OFFSET_A] = a
        dst[base + OFFSET_SIZE_X] = sizeX
        dst[base + OFFSET_SIZE_Y] = sizeY
        dst[base + OFFSET_GLOW] = glow
        dst[base + OFFSET_VX] = vx
        dst[base + OFFSET_VY] = vy
        dst[base + OFFSET_VZ] = vz
        flags[index] = packedFlags and FLAG_MASK
        size = index + 1
    }

    private fun floatOffset(index: Int, fieldOffset: Int): Int {
        if (index !in 0 until size) {
            throw IndexOutOfBoundsException("Sprite index $index out of bounds for size $size")
        }
        return index * FLOAT_STRIDE + fieldOffset
    }

    fun x(index: Int): Float = floats[floatOffset(index, OFFSET_X)]
    fun y(index: Int): Float = floats[floatOffset(index, OFFSET_Y)]
    fun z(index: Int): Float = floats[floatOffset(index, OFFSET_Z)]
    fun r(index: Int): Float = floats[floatOffset(index, OFFSET_R)]
    fun g(index: Int): Float = floats[floatOffset(index, OFFSET_G)]
    fun b(index: Int): Float = floats[floatOffset(index, OFFSET_B)]
    fun a(index: Int): Float = floats[floatOffset(index, OFFSET_A)]
    fun sizeX(index: Int): Float = floats[floatOffset(index, OFFSET_SIZE_X)]
    fun sizeY(index: Int): Float = floats[floatOffset(index, OFFSET_SIZE_Y)]
    fun glow(index: Int): Float = floats[floatOffset(index, OFFSET_GLOW)]
    fun vx(index: Int): Float = floats[floatOffset(index, OFFSET_VX)]
    fun vy(index: Int): Float = floats[floatOffset(index, OFFSET_VY)]
    fun vz(index: Int): Float = floats[floatOffset(index, OFFSET_VZ)]

    fun flags(index: Int): Int {
        if (index !in 0 until size) {
            throw IndexOutOfBoundsException("Sprite index $index out of bounds for size $size")
        }
        return flags[index]
    }

    fun isEmissive(index: Int): Boolean = isEmissiveFlag(flags(index))
    fun isFollowVelocity(index: Int): Boolean = isFollowVelocityFlag(flags(index))
    fun isRibbon(index: Int): Boolean = isRibbonFlag(flags(index))
    fun isRibbonStart(index: Int): Boolean = isRibbonStartFlag(flags(index))

    /** Materialize one sprite at [index] into a legacy [ParticleSprite] object. */
    fun toSprite(index: Int): ParticleSprite {
        val base = floatOffset(index, 0)
        val src = floats
        val f = flags[index]
        return ParticleSprite(
            x = src[base + OFFSET_X],
            y = src[base + OFFSET_Y],
            z = src[base + OFFSET_Z],
            r = src[base + OFFSET_R],
            g = src[base + OFFSET_G],
            b = src[base + OFFSET_B],
            a = src[base + OFFSET_A],
            sizeX = src[base + OFFSET_SIZE_X],
            sizeY = src[base + OFFSET_SIZE_Y],
            glow = src[base + OFFSET_GLOW],
            emissive = isEmissiveFlag(f),
            followVelocity = isFollowVelocityFlag(f),
            vx = src[base + OFFSET_VX],
            vy = src[base + OFFSET_VY],
            vz = src[base + OFFSET_VZ],
        )
    }

    /** Materialize all packed sprites into a [List] of legacy [ParticleSprite] objects. */
    fun toSpriteList(): List<ParticleSprite> {
        if (size == 0) return emptyList()
        val out = ArrayList<ParticleSprite>(size)
        for (i in 0 until size) {
            out.add(toSprite(i))
        }
        return out
    }

    companion object {
        const val OFFSET_X: Int = 0
        const val OFFSET_Y: Int = 1
        const val OFFSET_Z: Int = 2
        const val OFFSET_R: Int = 3
        const val OFFSET_G: Int = 4
        const val OFFSET_B: Int = 5
        const val OFFSET_A: Int = 6
        const val OFFSET_SIZE_X: Int = 7
        const val OFFSET_SIZE_Y: Int = 8
        const val OFFSET_GLOW: Int = 9
        const val OFFSET_VX: Int = 10
        const val OFFSET_VY: Int = 11
        const val OFFSET_VZ: Int = 12
        const val FLOAT_STRIDE: Int = 13

        const val FLAG_EMISSIVE: Int = 1 shl 0
        const val FLAG_FOLLOW_VELOCITY: Int = 1 shl 1
        const val FLAG_RIBBON: Int = 1 shl 2
        const val FLAG_RIBBON_START: Int = 1 shl 3
        const val FLAG_MASK: Int = FLAG_EMISSIVE or FLAG_FOLLOW_VELOCITY or FLAG_RIBBON or FLAG_RIBBON_START

        const val DEFAULT_INITIAL_CAPACITY: Int = 32

        fun packFlags(
            emissive: Boolean,
            followVelocity: Boolean,
            ribbon: Boolean = false,
            ribbonStart: Boolean = false,
        ): Int {
            var bits = 0
            if (emissive) bits = bits or FLAG_EMISSIVE
            if (followVelocity) bits = bits or FLAG_FOLLOW_VELOCITY
            if (ribbon) bits = bits or FLAG_RIBBON
            if (ribbonStart) bits = bits or FLAG_RIBBON_START
            return bits
        }

        fun isEmissiveFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_EMISSIVE) != 0

        fun isFollowVelocityFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_FOLLOW_VELOCITY) != 0

        fun isRibbonFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_RIBBON) != 0

        fun isRibbonStartFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_RIBBON_START) != 0
    }
}

/**
 * Reusable per-frame collection of packed [ParticleSpriteBuffer]s keyed by `(textureId, blendMode)`
 * without allocating key objects or discarding inner buffers between frames.
 */
class ParticleBatchSet(initialBatchCapacity: Int = DEFAULT_INITIAL_BATCH_CAPACITY) {
    private var textureIds = arrayOfNulls<UUID>(initialBatchCapacity.coerceAtLeast(1))
    private var blendModes = IntArray(initialBatchCapacity.coerceAtLeast(1))
    private var buffers = arrayOfNulls<ParticleSpriteBuffer>(initialBatchCapacity.coerceAtLeast(1))

    /** Number of active `(textureId, blendMode)` batches populated in the current frame. */
    var batchCount: Int = 0
        private set

    val isEmpty: Boolean get() = batchCount == 0
    val isNotEmpty: Boolean get() = batchCount > 0

    /** Total number of packed sprites across all active batches. */
    val totalSprites: Int
        get() {
            var sum = 0
            for (i in 0 until batchCount) {
                sum += buffers[i]!!.size
            }
            return sum
        }

    /** Returns `true` if at least one active batch contains a sprite. */
    fun hasAnySprites(): Boolean {
        for (i in 0 until batchCount) {
            if (buffers[i]!!.isNotEmpty) return true
        }
        return false
    }

    /**
     * Clear all active batches while retaining pooled [ParticleSpriteBuffer] instances so steady-
     * state frames perform zero heap allocations.
     */
    fun clear() {
        for (i in 0 until batchCount) {
            buffers[i]?.clear()
            textureIds[i] = null
        }
        batchCount = 0
    }

    /** Find the active [ParticleSpriteBuffer] for `(textureId, blendMode)`, or `null` if absent. */
    fun find(textureId: UUID, blendMode: Int = ParticleParams.DEFAULT_BLEND_MODE): ParticleSpriteBuffer? {
        for (i in 0 until batchCount) {
            if (blendModes[i] == blendMode && textureIds[i] == textureId) {
                return buffers[i]
            }
        }
        return null
    }

    /** Returns `true` if an active batch exists for `(textureId, blendMode)`. */
    fun contains(textureId: UUID, blendMode: Int = ParticleParams.DEFAULT_BLEND_MODE): Boolean = find(textureId, blendMode) != null

    /**
     * Return the active [ParticleSpriteBuffer] for `(textureId, blendMode)`, activating a pooled
     * buffer (or allocating one once if the pool has never reached this size) if not yet present.
     */
    fun getOrCreate(
        textureId: UUID,
        blendMode: Int = ParticleParams.DEFAULT_BLEND_MODE,
        expectedAdditionalSprites: Int = 0,
    ): ParticleSpriteBuffer {
        for (i in 0 until batchCount) {
            if (blendModes[i] == blendMode && textureIds[i] == textureId) {
                val existing = buffers[i]!!
                if (expectedAdditionalSprites > 0) {
                    existing.ensureCapacity(existing.size + expectedAdditionalSprites)
                }
                return existing
            }
        }
        val slot = batchCount
        if (slot >= textureIds.size) {
            val nextCapacity = textureIds.size * 2
            textureIds = textureIds.copyOf(nextCapacity)
            blendModes = blendModes.copyOf(nextCapacity)
            buffers = buffers.copyOf(nextCapacity)
        }
        var buffer = buffers[slot]
        if (buffer == null) {
            buffer = ParticleSpriteBuffer(
                maxOf(ParticleSpriteBuffer.DEFAULT_INITIAL_CAPACITY, expectedAdditionalSprites),
            )
            buffers[slot] = buffer
        } else {
            buffer.clear()
            if (expectedAdditionalSprites > 0) {
                buffer.ensureCapacity(expectedAdditionalSprites)
            }
        }
        textureIds[slot] = textureId
        blendModes[slot] = blendMode
        batchCount = slot + 1
        return buffer
    }

    fun textureIdAt(index: Int): UUID {
        checkBatchIndex(index)
        return textureIds[index]!!
    }

    fun blendModeAt(index: Int): Int {
        checkBatchIndex(index)
        return blendModes[index]
    }

    fun bufferAt(index: Int): ParticleSpriteBuffer {
        checkBatchIndex(index)
        return buffers[index]!!
    }

    private fun checkBatchIndex(index: Int) {
        if (index !in 0 until batchCount) {
            throw IndexOutOfBoundsException("Batch index $index out of bounds for batchCount $batchCount")
        }
    }

    companion object {
        const val DEFAULT_INITIAL_BATCH_CAPACITY: Int = 16
        val EMPTY: ParticleBatchSet = ParticleBatchSet(1)
    }
}

/**
 * CPU simulation of one object's particle system. The grid sends the parameters; the viewer is
 * responsible for emitting and moving particles.
 *
 * Particle state is stored in fixed-capacity Structure-of-Arrays primitive buffers so stepping,
 * emission, expiry (O(1) swap-with-last for billboards, single-pass chronological compaction for
 * ribbons), and sprite packing perform zero per-particle heap allocations.
 */
class ParticleEmitter(
    params: ParticleParams,
    seed: Long = System.nanoTime(),
    private val maxLive: Int = 400,
) {
    var params: ParticleParams = params
        private set
    private val rnd = java.util.Random(seed)
    private val capacity = maxLive.coerceAtLeast(0)
    private val px = FloatArray(capacity)
    private val py = FloatArray(capacity)
    private val pz = FloatArray(capacity)
    private val pvx = FloatArray(capacity)
    private val pvy = FloatArray(capacity)
    private val pvz = FloatArray(capacity)
    private val pAge = FloatArray(capacity)
    private var liveCount = 0
    private var sinceBurst = 0f
    private var systemAge = 0f
    private var hasPrevOrigin = false
    private var prevOriginX = 0f
    private var prevOriginY = 0f
    private var prevOriginZ = 0f
    private var spinX = 0f
    private var spinY = 0f
    private var spinZ = 0f
    private var spinW = 1f
    val count: Int get() = liveCount

    /**
     * Return the largest Euclidean distance from `(originX, originY, originZ)` across all live
     * particles without allocating. Returns `0f` when no live particles exist or the origin is
     * non-finite.
     */
    fun maxLiveDistanceFrom(originX: Float, originY: Float, originZ: Float): Float {
        if (liveCount <= 0 || !originX.isFinite() || !originY.isFinite() || !originZ.isFinite()) {
            return 0f
        }
        var maxDistSq = 0f
        for (i in 0 until liveCount) {
            val dx = px[i] - originX
            val dy = py[i] - originY
            val dz = pz[i] - originZ
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq.isFinite() && distSq > maxDistSq) {
                maxDistSq = distSq
            }
        }
        return if (maxDistSq > 0f) sqrt(maxDistSq) else 0f
    }

    private fun rand() = rnd.nextFloat()

    /**
     * Update emitter parameters in place without discarding live particles, burst cadence,
     * origin tracking, or accumulated spin.
     *
     * Matches `LLViewerPartSourceScript::unpackPSS`: for finite emitters (`newParams.maxAge > 0f`),
     * resets local elapsed `systemAge` only when `maxAge` or `startAge` changes.
     */
    fun updateParams(newParams: ParticleParams) {
        val prevParams = params
        params = newParams
        if (newParams.maxAge > 0f && (newParams.maxAge != prevParams.maxAge || newParams.startAge != prevParams.startAge)) {
            systemAge = 0f
        }
    }

    /**
     * Advance by [dt] seconds; the emitter sits at [origin] with orientation [rot], optional
     * resolved [targetPos] for `TARGET_POS` / `TARGET_LINEAR`, and optional region [wind].
     */
    fun step(
        dt: Float,
        origin: Vec3,
        rot: Quat,
        targetPos: Vec3? = null,
        wind: Vec3 = Vec3.ZERO,
    ) {
        if (hasPrevOrigin && params.followSrc && !params.targetLinear) {
            val deltaX = origin.x - prevOriginX
            val deltaY = origin.y - prevOriginY
            val deltaZ = origin.z - prevOriginZ
            if (deltaX != 0f || deltaY != 0f || deltaZ != 0f) {
                for (i in 0 until liveCount) {
                    px[i] += deltaX
                    py[i] += deltaY
                    pz[i] += deltaZ
                }
            }
        }
        prevOriginX = origin.x
        prevOriginY = origin.y
        prevOriginZ = origin.z
        hasPrevOrigin = true

        val omega = params.angularVelocity
        val omegaSq = omega.x * omega.x + omega.y * omega.y + omega.z * omega.z
        if (omegaSq > 1e-12f && dt != 0f) {
            val omegaLen = sqrt(omegaSq)
            val halfAngle = 0.5f * omegaLen * dt
            val s = sin(halfAngle) / omegaLen
            val dqx = omega.x * s
            val dqy = omega.y * s
            val dqz = omega.z * s
            val dqw = cos(halfAngle)
            val nx = dqw * spinX + dqx * spinW + dqy * spinZ - dqz * spinY
            val ny = dqw * spinY - dqx * spinZ + dqy * spinW + dqz * spinX
            val nz = dqw * spinZ + dqx * spinY - dqy * spinX + dqz * spinW
            val nw = dqw * spinW - dqx * spinX - dqy * spinY - dqz * spinZ
            val nLen = sqrt(nx * nx + ny * ny + nz * nz + nw * nw)
            if (nLen > 1e-6f) {
                val invLen = 1f / nLen
                spinX = nx * invLen
                spinY = ny * invLen
                spinZ = nz * invLen
                spinW = nw * invLen
            }
        }

        // Compose effective emission rotation = rot * spin without allocating a Quat.
        val effQx = rot.w * spinX + rot.x * spinW + rot.y * spinZ - rot.z * spinY
        val effQy = rot.w * spinY - rot.x * spinZ + rot.y * spinW + rot.z * spinX
        val effQz = rot.w * spinZ + rot.x * spinY - rot.y * spinX + rot.z * spinW
        val effQw = rot.w * spinW - rot.x * spinX - rot.y * spinY - rot.z * spinZ

        systemAge += dt
        val active = params.maxAge <= 0f || params.startAge.coerceAtLeast(0f) + systemAge <= params.maxAge
        if (active) {
            sinceBurst += dt
            val rate = params.burstRate.coerceAtLeast(0.01f)
            while (sinceBurst >= rate) {
                sinceBurst -= rate
                repeat(params.burstPartCount) {
                    if (liveCount < capacity) emit(origin, effQx, effQy, effQz, effQw)
                }
            }
        }

        val rawAcc = params.partAcceleration
        val accX: Float
        val accY: Float
        val accZ: Float
        if (params.objectRelative) {
            val qx = rot.x
            val qy = rot.y
            val qz = rot.z
            val qw = rot.w
            val tx = 2f * (qy * rawAcc.z - qz * rawAcc.y)
            val ty = 2f * (qz * rawAcc.x - qx * rawAcc.z)
            val tz = 2f * (qx * rawAcc.y - qy * rawAcc.x)
            accX = rawAcc.x + qw * tx + (qy * tz - qz * ty)
            accY = rawAcc.y + qw * ty + (qz * tx - qx * tz)
            accZ = rawAcc.z + qw * tz + (qx * ty - qy * tx)
        } else {
            accX = rawAcc.x
            accY = rawAcc.y
            accZ = rawAcc.z
        }

        val maxPartAge = params.partMaxAge
        val safeMaxAge = maxPartAge.coerceAtLeast(0.001f)
        val invMaxAge = 1f / safeMaxAge
        val bounce = params.bounce
        val useWind = params.wind
        val windBlend = dt.coerceIn(0f, 1f)
        val useTargetLinear = params.targetLinear
        val useTargetPos = !useTargetLinear && params.targetPos
        val resolvedTarget = targetPos ?: origin
        val targetX = resolvedTarget.x
        val targetY = resolvedTarget.y
        val targetZ = resolvedTarget.z
        val originX = origin.x
        val originY = origin.y
        val originZ = origin.z
        val linearVx = (targetX - originX) * invMaxAge
        val linearVy = (targetY - originY) * invMaxAge
        val linearVz = (targetZ - originZ) * invMaxAge
        val safeDt = dt.coerceAtLeast(0.001f)

        if (params.ribbon) {
            var writeIdx = 0
            for (readIdx in 0 until liveCount) {
                val nextAge = pAge[readIdx] + dt
                if (nextAge > maxPartAge) continue
                var vx: Float
                var vy: Float
                var vz: Float
                var x: Float
                var y: Float
                var z: Float
                if (useTargetLinear) {
                    val t = (nextAge * invMaxAge).coerceIn(0f, 1f)
                    x = originX + (targetX - originX) * t
                    y = originY + (targetY - originY) * t
                    z = originZ + (targetZ - originZ) * t
                    vx = linearVx
                    vy = linearVy
                    vz = linearVz
                } else {
                    vx = pvx[readIdx] + accX * dt
                    vy = pvy[readIdx] + accY * dt
                    vz = pvz[readIdx] + accZ * dt
                    if (useWind) {
                        vx += (wind.x - vx) * windBlend
                        vy += (wind.y - vy) * windBlend
                        vz += (wind.z - vz) * windBlend
                    }
                    if (useTargetPos) {
                        val remaining = (maxPartAge - nextAge).coerceAtLeast(safeDt)
                        val steer = (dt / remaining).coerceIn(0f, 1f)
                        val desiredVx = (targetX - px[readIdx]) / remaining
                        val desiredVy = (targetY - py[readIdx]) / remaining
                        val desiredVz = (targetZ - pz[readIdx]) / remaining
                        vx += (desiredVx - vx) * steer
                        vy += (desiredVy - vy) * steer
                        vz += (desiredVz - vz) * steer
                    }
                    x = px[readIdx] + vx * dt
                    y = py[readIdx] + vy * dt
                    z = pz[readIdx] + vz * dt
                    if (bounce && z < originZ) {
                        z = originZ
                        vz = -vz * 0.5f
                    }
                }
                px[writeIdx] = x
                py[writeIdx] = y
                pz[writeIdx] = z
                pvx[writeIdx] = vx
                pvy[writeIdx] = vy
                pvz[writeIdx] = vz
                pAge[writeIdx] = nextAge
                writeIdx++
            }
            liveCount = writeIdx
        } else {
            var i = 0
            while (i < liveCount) {
                val nextAge = pAge[i] + dt
                if (nextAge > maxPartAge) {
                    val last = --liveCount
                    if (i != last) {
                        px[i] = px[last]
                        py[i] = py[last]
                        pz[i] = pz[last]
                        pvx[i] = pvx[last]
                        pvy[i] = pvy[last]
                        pvz[i] = pvz[last]
                        pAge[i] = pAge[last]
                    }
                    continue
                }
                pAge[i] = nextAge
                var vx: Float
                var vy: Float
                var vz: Float
                var x: Float
                var y: Float
                var z: Float
                if (useTargetLinear) {
                    val t = (nextAge * invMaxAge).coerceIn(0f, 1f)
                    x = originX + (targetX - originX) * t
                    y = originY + (targetY - originY) * t
                    z = originZ + (targetZ - originZ) * t
                    vx = linearVx
                    vy = linearVy
                    vz = linearVz
                } else {
                    vx = pvx[i] + accX * dt
                    vy = pvy[i] + accY * dt
                    vz = pvz[i] + accZ * dt
                    if (useWind) {
                        vx += (wind.x - vx) * windBlend
                        vy += (wind.y - vy) * windBlend
                        vz += (wind.z - vz) * windBlend
                    }
                    if (useTargetPos) {
                        val remaining = (maxPartAge - nextAge).coerceAtLeast(safeDt)
                        val steer = (dt / remaining).coerceIn(0f, 1f)
                        val desiredVx = (targetX - px[i]) / remaining
                        val desiredVy = (targetY - py[i]) / remaining
                        val desiredVz = (targetZ - pz[i]) / remaining
                        vx += (desiredVx - vx) * steer
                        vy += (desiredVy - vy) * steer
                        vz += (desiredVz - vz) * steer
                    }
                    x = px[i] + vx * dt
                    y = py[i] + vy * dt
                    z = pz[i] + vz * dt
                    if (bounce && z < originZ) {
                        z = originZ
                        vz = -vz * 0.5f
                    }
                }
                px[i] = x
                py[i] = y
                pz[i] = z
                pvx[i] = vx
                pvy[i] = vy
                pvz[i] = vz
                i++
            }
        }
    }

    private fun emit(origin: Vec3, qx: Float, qy: Float, qz: Float, qw: Float) {
        val speed = params.burstSpeedMin + rand() * (params.burstSpeedMax - params.burstSpeedMin)
        var dirX: Float
        var dirY: Float
        var dirZ: Float
        when (params.pattern) {
            ParticleParams.PATTERN_EXPLODE -> {
                val z = rand() * 2f - 1f
                val a = rand() * 2f * PI.toFloat()
                val r = sqrt(1f - z * z)
                dirX = r * cos(a)
                dirY = r * sin(a)
                dirZ = z
            }

            ParticleParams.PATTERN_ANGLE -> {
                val maxPi = PI.toFloat()
                val rawInner = if (params.innerAngle.isNaN()) 0f else params.innerAngle
                val rawOuter = if (params.outerAngle.isNaN()) 0f else params.outerAngle
                val minAngle = minOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val maxAngle = maxOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val theta = minAngle + rand() * (maxAngle - minAngle)
                val sign = if (rand() < 0.5f) -1f else 1f
                dirX = sign * sin(theta)
                dirY = 0f
                dirZ = cos(theta)
            }

            ParticleParams.PATTERN_ANGLE_CONE -> {
                val maxPi = PI.toFloat()
                val rawInner = if (params.innerAngle.isNaN()) 0f else params.innerAngle
                val rawOuter = if (params.outerAngle.isNaN()) 0f else params.outerAngle
                val minAngle = minOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val maxAngle = maxOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val theta = minAngle + rand() * (maxAngle - minAngle)
                val phi = rand() * 2f * maxPi
                val sinTheta = sin(theta)
                dirX = sinTheta * cos(phi)
                dirY = sinTheta * sin(phi)
                dirZ = cos(theta)
            }

            ParticleParams.PATTERN_ANGLE_CONE_EMPTY -> {
                val maxPi = PI.toFloat()
                val rawInner = if (params.innerAngle.isNaN()) 0f else params.innerAngle
                val rawOuter = if (params.outerAngle.isNaN()) 0f else params.outerAngle
                val minAngle = minOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val maxAngle = maxOf(rawInner, rawOuter).coerceIn(0f, maxPi)
                val lowerSpan = minAngle
                val upperSpan = maxPi - maxAngle
                val totalSpan = lowerSpan + upperSpan
                if (totalSpan <= 0f) {
                    dirX = 0f
                    dirY = 0f
                    dirZ = 0f
                } else {
                    val sample = rand() * totalSpan
                    val theta = if (upperSpan <= 0f || sample < lowerSpan) {
                        sample.coerceIn(0f, minAngle)
                    } else {
                        (maxAngle + (sample - lowerSpan)).coerceIn(maxAngle, maxPi)
                    }
                    val phi = rand() * 2f * maxPi
                    val sinTheta = sin(theta)
                    dirX = sinTheta * cos(phi)
                    dirY = sinTheta * sin(phi)
                    dirZ = cos(theta)
                }
            }

            else -> {
                dirX = 0f
                dirY = 0f
                dirZ = 0f
            }
        }
        if (params.objectRelative || params.pattern != ParticleParams.PATTERN_EXPLODE) {
            val tx = 2f * (qy * dirZ - qz * dirY)
            val ty = 2f * (qz * dirX - qx * dirZ)
            val tz = 2f * (qx * dirY - qy * dirX)
            dirX = dirX + qw * tx + (qy * tz - qz * ty)
            dirY = dirY + qw * ty + (qz * tx - qx * tz)
            dirZ = dirZ + qw * tz + (qx * ty - qy * tx)
        }
        val radius = params.burstRadius
        val slot = liveCount++
        px[slot] = origin.x + dirX * radius
        py[slot] = origin.y + dirY * radius
        pz[slot] = origin.z + dirZ * radius
        pvx[slot] = dirX * speed
        pvy[slot] = dirY * speed
        pvz[slot] = dirZ * speed
        pAge[slot] = 0f
    }

    /**
     * Pack up to [maxCount] live interpolated sprites directly into [out] without allocating
     * per-sprite heap objects. Returns the number of sprites written.
     */
    fun packSprites(out: ParticleSpriteBuffer, maxCount: Int = liveCount): Int {
        val toWrite = minOf(liveCount, maxCount.coerceAtLeast(0))
        if (toWrite == 0) return 0
        out.ensureCapacity(out.size + toWrite)
        val denom = params.partMaxAge.coerceAtLeast(0.001f)
        val interpColor = params.interpColor
        val interpScale = params.interpScale
        val sc = params.startColor
        val ec = params.endColor
        val sr = sc[0]
        val sg = sc[1]
        val sb = sc[2]
        val sa = sc[3]
        val dr = ec[0] - sr
        val dg = ec[1] - sg
        val db = ec[2] - sb
        val da = ec[3] - sa
        val ssx = params.startScaleX
        val ssy = params.startScaleY
        val dsx = params.endScaleX - ssx
        val dsy = params.endScaleY - ssy
        val startGlow = params.startGlow
        val dGlow = params.endGlow - startGlow
        val isRibbon = params.ribbon
        val basePackedFlags = ParticleSpriteBuffer.packFlags(
            emissive = params.emissive,
            followVelocity = params.followVelocity,
            ribbon = isRibbon,
            ribbonStart = false,
        )
        val firstPackedFlags = if (isRibbon) {
            basePackedFlags or ParticleSpriteBuffer.FLAG_RIBBON_START
        } else {
            basePackedFlags
        }
        for (i in 0 until toWrite) {
            val t = (pAge[i] / denom).coerceIn(0f, 1f)
            val r: Float
            val g: Float
            val b: Float
            val a: Float
            if (interpColor) {
                r = sr + dr * t
                g = sg + dg * t
                b = sb + db * t
                a = sa + da * t
            } else {
                r = sr
                g = sg
                b = sb
                a = sa
            }
            val sizeX = if (interpScale) ssx + dsx * t else ssx
            val sizeY = if (interpScale) ssy + dsy * t else ssy
            val rawGlow = startGlow + dGlow * t
            val glow = if (rawGlow.isFinite()) rawGlow.coerceIn(0f, 1f) else 0f
            out.addWithPackedFlags(
                x = px[i],
                y = py[i],
                z = pz[i],
                r = r,
                g = g,
                b = b,
                a = a,
                sizeX = sizeX,
                sizeY = sizeY,
                glow = glow,
                packedFlags = if (i == 0) firstPackedFlags else basePackedFlags,
                vx = pvx[i],
                vy = pvy[i],
                vz = pvz[i],
            )
        }
        return toWrite
    }

    /** Legacy helper materializing all live particles as [ParticleSprite] objects for unit tests. */
    fun sprites(): List<ParticleSprite> {
        if (liveCount == 0) return emptyList()
        val buf = ParticleSpriteBuffer(liveCount)
        val _ = packSprites(buf, liveCount)
        return buf.toSpriteList()
    }
}
