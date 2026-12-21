package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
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
) {
    val interpColor get() = dataFlags and 0x001L != 0L
    val interpScale get() = dataFlags and 0x002L != 0L
    val bounce get() = dataFlags and 0x004L != 0L
    val followVelocity get() = dataFlags and 0x020L != 0L
    val emissive get() = dataFlags and 0x100L != 0L
    val objectRelative get() = partFlags and 0x01L != 0L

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
            endGlow == other.endGlow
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

        /** Decode a PSBlock. Returns null for an empty or malformed block. */
        fun parse(data: ByteArray, start: Int = 0, end: Int = data.size): ParticleParams? {
            val size = end - start
            if (size < LEGACY_SIZE || size > MAX_SIZE) return null
            val c = Cursor(data, start)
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
                val tex = c.uuid()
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
                if (size > LEGACY_SIZE && dataFlags and 0x10000L != 0L && c.remaining >= 2) {
                    sg = c.u8() / 255f
                    eg = c.u8() / 255f
                }
                return ParticleParams(partFlags, pattern, maxAge, startAge, inner, outer, rate, radius, smin, smax, count, av, acc, tex, target, dataFlags, partMax, sc, ec, ssx, ssy, esx, esy, sg, eg)
            } catch (_: IndexOutOfBoundsException) {
                return null
            }
        }
    }

    private class Cursor(val d: ByteArray, var pos: Int) {
        val remaining get() = d.size - pos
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
        const val FLAG_MASK: Int = FLAG_EMISSIVE or FLAG_FOLLOW_VELOCITY

        const val DEFAULT_INITIAL_CAPACITY: Int = 32

        fun packFlags(emissive: Boolean, followVelocity: Boolean): Int {
            var bits = 0
            if (emissive) bits = bits or FLAG_EMISSIVE
            if (followVelocity) bits = bits or FLAG_FOLLOW_VELOCITY
            return bits
        }

        fun isEmissiveFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_EMISSIVE) != 0

        fun isFollowVelocityFlag(packedFlags: Int): Boolean = (packedFlags and FLAG_FOLLOW_VELOCITY) != 0
    }
}

/**
 * Reusable per-frame collection of packed [ParticleSpriteBuffer]s keyed by `(textureId, emissive)`
 * without allocating [Pair] keys or discarding inner buffers between frames.
 */
class ParticleBatchSet(initialBatchCapacity: Int = DEFAULT_INITIAL_BATCH_CAPACITY) {
    private var textureIds = arrayOfNulls<UUID>(initialBatchCapacity.coerceAtLeast(1))
    private var emissives = BooleanArray(initialBatchCapacity.coerceAtLeast(1))
    private var buffers = arrayOfNulls<ParticleSpriteBuffer>(initialBatchCapacity.coerceAtLeast(1))

    /** Number of active `(textureId, emissive)` batches populated in the current frame. */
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

    /** Find the active [ParticleSpriteBuffer] for `(textureId, emissive)`, or `null` if absent. */
    fun find(textureId: UUID, emissive: Boolean): ParticleSpriteBuffer? {
        for (i in 0 until batchCount) {
            if (emissives[i] == emissive && textureIds[i] == textureId) {
                return buffers[i]
            }
        }
        return null
    }

    /** Returns `true` if an active batch exists for `(textureId, emissive)`. */
    fun contains(textureId: UUID, emissive: Boolean): Boolean = find(textureId, emissive) != null

    /**
     * Return the active [ParticleSpriteBuffer] for `(textureId, emissive)`, activating a pooled
     * buffer (or allocating one once if the pool has never reached this size) if not yet present.
     */
    fun getOrCreate(
        textureId: UUID,
        emissive: Boolean,
        expectedAdditionalSprites: Int = 0,
    ): ParticleSpriteBuffer {
        for (i in 0 until batchCount) {
            if (emissives[i] == emissive && textureIds[i] == textureId) {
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
            emissives = emissives.copyOf(nextCapacity)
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
        emissives[slot] = emissive
        batchCount = slot + 1
        return buffer
    }

    fun textureIdAt(index: Int): UUID {
        checkBatchIndex(index)
        return textureIds[index]!!
    }

    fun emissiveAt(index: Int): Boolean {
        checkBatchIndex(index)
        return emissives[index]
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
 * emission, expiry (O(1) swap-with-last), and sprite packing perform zero per-particle heap
 * allocations.
 */
class ParticleEmitter(val params: ParticleParams, seed: Long = System.nanoTime(), private val maxLive: Int = 400) {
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
    val count: Int get() = liveCount

    private fun rand() = rnd.nextFloat()

    /** Advance by [dt] seconds; the emitter sits at [origin] with orientation [rot]. */
    fun step(dt: Float, origin: Vec3, rot: Quat) {
        systemAge += dt
        val active = systemAge >= params.startAge && (params.maxAge <= 0f || systemAge <= params.maxAge + params.startAge)
        if (active) {
            sinceBurst += dt
            val rate = params.burstRate.coerceAtLeast(0.01f)
            while (sinceBurst >= rate) {
                sinceBurst -= rate
                repeat(params.burstPartCount) { if (liveCount < capacity) emit(origin, rot) }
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
        val bounce = params.bounce
        val originZ = origin.z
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
            val vx = pvx[i] + accX * dt
            val vy = pvy[i] + accY * dt
            var vz = pvz[i] + accZ * dt
            val x = px[i] + vx * dt
            val y = py[i] + vy * dt
            var z = pz[i] + vz * dt
            if (bounce && z < originZ) {
                z = originZ
                vz = -vz * 0.5f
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

    private fun emit(origin: Vec3, rot: Quat) {
        val speed = params.burstSpeedMin + rand() * (params.burstSpeedMax - params.burstSpeedMin)
        var dirX: Float
        var dirY: Float
        var dirZ: Float
        when (params.pattern) {
            ParticleParams.PATTERN_EXPLODE, ParticleParams.PATTERN_ANGLE_CONE_EMPTY -> {
                val z = rand() * 2f - 1f
                val a = rand() * 2f * PI.toFloat()
                val r = sqrt(1f - z * z)
                dirX = r * cos(a)
                dirY = r * sin(a)
                dirZ = z
            }

            ParticleParams.PATTERN_ANGLE, ParticleParams.PATTERN_ANGLE_CONE -> {
                val maxPi = PI.toFloat()
                val minAngle = minOf(params.innerAngle, params.outerAngle).coerceIn(0f, maxPi)
                val maxAngle = maxOf(params.innerAngle, params.outerAngle).coerceIn(0f, maxPi)
                val theta = minAngle + rand() * (maxAngle - minAngle)
                val phi = rand() * 2f * maxPi
                val sinTheta = sin(theta)
                dirX = sinTheta * cos(phi)
                dirY = sinTheta * sin(phi)
                dirZ = cos(theta)
            }

            else -> {
                dirX = 0f
                dirY = 0f
                dirZ = 0f
            }
        }
        if (params.objectRelative || params.pattern != ParticleParams.PATTERN_EXPLODE) {
            val qx = rot.x
            val qy = rot.y
            val qz = rot.z
            val qw = rot.w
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
        val packedFlags = ParticleSpriteBuffer.packFlags(
            emissive = params.emissive,
            followVelocity = params.followVelocity,
        )
        for (i in 0 until toWrite) {
            val t = (pAge[i] / denom).coerceIn(0f, 1f)
            val r: Float
            val g: Float
            val b: Float
            val a: Float
            val rawGlow: Float
            if (interpColor) {
                r = sr + dr * t
                g = sg + dg * t
                b = sb + db * t
                a = sa + da * t
                rawGlow = startGlow + dGlow * t
            } else {
                r = sr
                g = sg
                b = sb
                a = sa
                rawGlow = startGlow
            }
            val sizeX = if (interpScale) ssx + dsx * t else ssx
            val sizeY = if (interpScale) ssy + dsy * t else ssy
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
                packedFlags = packedFlags,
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
