package app.linkpoint.viewer.world.gles

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM 128x128 2D split-sum GGX BRDF integration LUT generator (Karis 2013) with
 * `GL_RG16F` half-float and `GL_RGBA8` fallback packers.
 *
 * The float LUT and packed direct upload buffers are computed lazily at most once per process and
 * cached immutably so EGL context recreation only re-uploads cached bytes to a fresh GL texture
 * without reallocating or repacking.
 */
internal object GlesBrdfLutGenerator {
    const val LUT_SIZE: Int = 128
    const val SAMPLE_COUNT: Int = 128

    private val cacheLock = Any()
    private val rg16fCacheBuildCounter = AtomicInteger(0)
    private val rgba8CacheBuildCounter = AtomicInteger(0)

    @Volatile
    private var cachedFloatDataRef: FloatArray? = null

    @Volatile
    private var cachedRg16fBufferRef: ByteBuffer? = null

    @Volatile
    private var cachedRgba8BufferRef: ByteBuffer? = null

    /** Cached 128x128x2 linear float array (`[scale, bias]` per texel, row-major in roughness). */
    val cachedFloatData: FloatArray
        get() = cachedFloatDataRef ?: synchronized(cacheLock) {
            cachedFloatDataRef ?: generateFloatData(LUT_SIZE, SAMPLE_COUNT).also { cachedFloatDataRef = it }
        }

    internal val hasCachedFloatData: Boolean
        get() = cachedFloatDataRef != null

    internal val hasCachedRg16fBuffer: Boolean
        get() = cachedRg16fBufferRef != null

    internal val hasCachedRgba8Buffer: Boolean
        get() = cachedRgba8BufferRef != null

    /** Number of times the process-wide cached `GL_RG16F` direct buffer was packed since last trim. */
    internal val rg16fCacheBuildCount: Int
        get() = rg16fCacheBuildCounter.get()

    /** Number of times the process-wide cached `GL_RGBA8` fallback direct buffer was packed since last trim. */
    internal val rgba8CacheBuildCount: Int
        get() = rgba8CacheBuildCounter.get()

    /**
     * Returns a read-only native-order duplicate view of the process-cached 64 KiB `GL_RG16F`
     * direct buffer so GL uploads stay position-isolated without reallocating or repacking.
     */
    fun cachedRg16fBuffer(): ByteBuffer {
        val buf = cachedRg16fBufferRef ?: synchronized(cacheLock) {
            cachedRg16fBufferRef ?: run {
                val _ = rg16fCacheBuildCounter.incrementAndGet()
                packRg16fBuffer(cachedFloatData).asReadOnlyBuffer().order(ByteOrder.nativeOrder())
                    .also { cachedRg16fBufferRef = it }
            }
        }
        return buf.duplicate().order(ByteOrder.nativeOrder())
    }

    /**
     * Returns a read-only native-order duplicate view of the lazily process-cached 64 KiB
     * `GL_RGBA8` fallback direct buffer so fallback uploads stay position-isolated without
     * reallocating or repacking.
     */
    fun cachedRgba8Buffer(): ByteBuffer {
        val buf = cachedRgba8BufferRef ?: synchronized(cacheLock) {
            cachedRgba8BufferRef ?: run {
                val _ = rgba8CacheBuildCounter.incrementAndGet()
                packRgba8Buffer(cachedFloatData).asReadOnlyBuffer().order(ByteOrder.nativeOrder())
                    .also { cachedRgba8BufferRef = it }
            }
        }
        return buf.duplicate().order(ByteOrder.nativeOrder())
    }

    /**
     * Releases process-wide cached float LUT and packed direct upload buffers so aggressive memory
     * trims can reclaim them. Subsequent callers lazily recompute on demand.
     */
    fun trimMemory() {
        synchronized(cacheLock) {
            cachedFloatDataRef = null
            cachedRg16fBufferRef = null
            cachedRgba8BufferRef = null
            rg16fCacheBuildCounter.set(0)
            rgba8CacheBuildCounter.set(0)
        }
    }

    /**
     * Evaluates the split-sum GGX BRDF integral `(scale, bias)` at `(nDotV, roughness)`.
     * Uses `k = (roughness * roughness) / 2` (Smith GGX IBL geometry term).
     */
    fun integrateBrdf(
        nDotV: Float,
        roughness: Float,
        sampleCount: Int = SAMPLE_COUNT,
    ): Pair<Float, Float> {
        val out = FloatArray(2)
        integrateBrdfInto(nDotV, roughness, sampleCount, out)
        return out[0] to out[1]
    }

    internal fun integrateBrdfInto(
        nDotV: Float,
        roughness: Float,
        sampleCount: Int,
        out: FloatArray,
    ) {
        val ndv = nDotV.coerceIn(1e-4f, 1f).toDouble()
        val rough = roughness.coerceIn(0.04f, 1f).toDouble()
        val vx = sqrt(max(0.0, 1.0 - ndv * ndv))
        val vz = ndv
        val a = rough * rough
        val a2 = a * a
        val k = a * 0.5
        val oneMinusK = 1.0 - k
        val gV = ndv / (ndv * oneMinusK + k)

        var scale = 0.0
        var bias = 0.0
        val invN = 1.0 / sampleCount.toDouble()
        for (i in 0 until sampleCount) {
            val u1 = (i + 0.5) * invN
            val u2 = radicalInverseVdC(i)
            val phi = 2.0 * PI * u1
            val cosTheta = sqrt(((1.0 - u2) / (1.0 + (a2 - 1.0) * u2)).coerceIn(0.0, 1.0))
            val sinTheta = sqrt(max(0.0, 1.0 - cosTheta * cosTheta))

            val hx = cos(phi) * sinTheta
            val hy = sin(phi) * sinTheta
            val hz = cosTheta

            val vDotH = vx * hx + vz * hz
            val lz = 2.0 * vDotH * hz - vz
            if (lz > 0.0) {
                val nDotL = lz
                val nDotH = max(hz, 1e-6)
                val vdh = max(vDotH, 0.0)
                val gL = nDotL / (nDotL * oneMinusK + k)
                val g = gV * gL
                val gVis = (g * vdh) / max(nDotH * ndv, 1e-6)
                val fc = (1.0 - vdh).pow(5.0)
                scale += (1.0 - fc) * gVis
                bias += fc * gVis
            }
        }
        out[0] = (scale * invN).toFloat().coerceIn(0f, 1f)
        out[1] = (bias * invN).toFloat().coerceIn(0f, 1f)
    }

    /** Generates a fresh `[size * size * 2]` float array (`u = NdotV`, `v = roughness`). */
    fun generateFloatData(
        size: Int = LUT_SIZE,
        sampleCount: Int = SAMPLE_COUNT,
    ): FloatArray {
        require(size >= 1) { "LUT size must be >= 1, got $size" }
        val data = FloatArray(size * size * 2)
        val pair = FloatArray(2)
        val invSize = 1f / size.toFloat()
        var idx = 0
        for (y in 0 until size) {
            val roughness = (y + 0.5f) * invSize
            for (x in 0 until size) {
                val nDotV = (x + 0.5f) * invSize
                integrateBrdfInto(nDotV, roughness, sampleCount, pair)
                data[idx] = pair[0]
                data[idx + 1] = pair[1]
                idx += 2
            }
        }
        return data
    }

    /** Packs `[scale, bias]` floats into a direct native-order `GL_RG16F` (`GL_HALF_FLOAT`) buffer. */
    fun packRg16fBuffer(data: FloatArray = cachedFloatData): ByteBuffer {
        val texelCount = data.size / 2
        val buf = ByteBuffer.allocateDirect(texelCount * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until texelCount) {
            val _ = buf.putShort(floatToHalf(data[i * 2]))
            val _ = buf.putShort(floatToHalf(data[i * 2 + 1]))
        }
        val _ = buf.flip()
        return buf
    }

    /** Packs `[scale, bias]` floats into a direct `GL_RGBA8` (`GL_UNSIGNED_BYTE`) fallback buffer. */
    fun packRgba8Buffer(data: FloatArray = cachedFloatData): ByteBuffer {
        val texelCount = data.size / 2
        val buf = ByteBuffer.allocateDirect(texelCount * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until texelCount) {
            val r = (data[i * 2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val g = (data[i * 2 + 1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val _ = buf.put(r.toByte())
            val _ = buf.put(g.toByte())
            val _ = buf.put(0.toByte())
            val _ = buf.put(255.toByte())
        }
        val _ = buf.flip()
        return buf
    }

    /** IEEE-754 binary32 -> binary16 conversion (non-negative finite values in `[0, 65504]`). */
    fun floatToHalf(value: Float): Short {
        val bits = value.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        val exp = ((bits ushr 23) and 0xFF) - 127 + 15
        val mant = bits and 0x007FFFFF
        if (exp <= 0) {
            if (exp < -10) return sign.toShort()
            val shifted = (mant or 0x00800000) ushr (1 - exp)
            return (sign or ((shifted + 0x1000) ushr 13)).toShort()
        }
        if (exp >= 31) {
            return (sign or 0x7BFF).toShort()
        }
        val rounded = mant + 0x1000
        if ((rounded and 0x00800000) != 0) {
            val bumpedExp = exp + 1
            return if (bumpedExp >= 31) {
                (sign or 0x7BFF).toShort()
            } else {
                (sign or (bumpedExp shl 10)).toShort()
            }
        }
        return (sign or (exp shl 10) or (rounded ushr 13)).toShort()
    }

    /** IEEE-754 binary16 -> binary32 conversion (used in unit tests to verify `RG16F` packing). */
    fun halfToFloat(half: Short): Float {
        val h = half.toInt() and 0xFFFF
        val sign = (h and 0x8000) shl 16
        val exp = (h ushr 10) and 0x1F
        val mant = h and 0x03FF
        return when (exp) {
            0 -> {
                if (mant == 0) {
                    Float.fromBits(sign)
                } else {
                    var m = mant
                    var e = -14
                    while ((m and 0x0400) == 0) {
                        m = m shl 1
                        e--
                    }
                    m = m and 0x03FF
                    Float.fromBits(sign or ((e + 127) shl 23) or (m shl 13))
                }
            }

            31 -> {
                Float.fromBits(sign or 0x7F800000 or (mant shl 13))
            }

            else -> {
                Float.fromBits(sign or ((exp - 15 + 127) shl 23) or (mant shl 13))
            }
        }
    }

    private fun radicalInverseVdC(index: Int): Double {
        var bits = index
        bits = (bits shl 16) or (bits ushr 16)
        bits = ((bits and 0x55555555) shl 1) or ((bits and 0xAAAAAAAA.toInt()) ushr 1)
        bits = ((bits and 0x33333333) shl 2) or ((bits and 0xCCCCCCCC.toInt()) ushr 2)
        bits = ((bits and 0x0F0F0F0F) shl 4) or ((bits and 0xF0F0F0F0.toInt()) ushr 4)
        bits = ((bits and 0x00FF00FF) shl 8) or ((bits and 0xFF00FF00.toInt()) ushr 8)
        return (bits.toLong() and 0xFFFFFFFFL).toDouble() * 2.3283064365386963e-10
    }
}
