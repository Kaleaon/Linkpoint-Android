package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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

    private val rg16fCacheBuildCounter = AtomicInteger(0)
    private val rgba8CacheBuildCounter = AtomicInteger(0)

    /** Cached 128x128x2 linear float array (`[scale, bias]` per texel, row-major in roughness). */
    val cachedFloatData: FloatArray by lazy { generateFloatData(LUT_SIZE, SAMPLE_COUNT) }

    private val cachedRg16fBufferStorage: ByteBuffer by lazy {
        val _ = rg16fCacheBuildCounter.incrementAndGet()
        packRg16fBuffer(cachedFloatData).asReadOnlyBuffer().order(ByteOrder.nativeOrder())
    }

    private val cachedRgba8BufferStorage: ByteBuffer by lazy {
        val _ = rgba8CacheBuildCounter.incrementAndGet()
        packRgba8Buffer(cachedFloatData).asReadOnlyBuffer().order(ByteOrder.nativeOrder())
    }

    /** Number of times the process-wide cached `GL_RG16F` direct buffer was packed (at most 1). */
    internal val rg16fCacheBuildCount: Int
        get() = rg16fCacheBuildCounter.get()

    /** Number of times the process-wide cached `GL_RGBA8` fallback direct buffer was packed (0 or 1). */
    internal val rgba8CacheBuildCount: Int
        get() = rgba8CacheBuildCounter.get()

    /**
     * Returns a read-only native-order duplicate view of the process-cached 64 KiB `GL_RG16F`
     * direct buffer so GL uploads stay position-isolated without reallocating or repacking.
     */
    fun cachedRg16fBuffer(): ByteBuffer = cachedRg16fBufferStorage.duplicate().order(ByteOrder.nativeOrder())

    /**
     * Returns a read-only native-order duplicate view of the lazily process-cached 64 KiB
     * `GL_RGBA8` fallback direct buffer so fallback uploads stay position-isolated without
     * reallocating or repacking.
     */
    fun cachedRgba8Buffer(): ByteBuffer = cachedRgba8BufferStorage.duplicate().order(ByteOrder.nativeOrder())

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

/**
 * Pure-JVM cubemap face packer for OpenGL ES 3.0 `GL_TEXTURE_CUBE_MAP` uploads in
 * `GL_R11F_G11F_B10F` (`GL_RGB`, `GL_UNSIGNED_INT_10F_11F_11F_REV`) with an automatic
 * `GL_RGBA8` (`GL_RGBA`, `GL_UNSIGNED_BYTE`) fallback converter.
 */
internal object GlesCubemapPacker {
    class PackedCubemap(
        val size: Int,
        val levels: Int,
        val r11g11b10fFaces: Array<Array<ByteBuffer>>,
    ) {
        fun levelSize(level: Int): Int = size shr level
    }

    /** Packs all 6 faces across all mip levels of [cubemap] into native-order `R11F_G11F_B10F` buffers. */
    fun packR11G11B10F(cubemap: DynamicCubemap.Cubemap): PackedCubemap {
        val faces = Array(cubemap.levels) { level ->
            Array(DynamicCubemap.FACE_COUNT) { face ->
                cubemap.faceBuffer(level, face)
            }
        }
        return PackedCubemap(size = cubemap.size, levels = cubemap.levels, r11g11b10fFaces = faces)
    }

    /**
     * Converts a native-order `R11F_G11F_B10F` face buffer into a `GL_RGBA8` (`GL_UNSIGNED_BYTE`)
     * fallback buffer, clamping linear radiance to `[0, 1]`. Does not mutate [src]'s position.
     */
    fun unpackR11G11B10FToRgba8(
        src: ByteBuffer,
        texelCount: Int,
        dst: ByteBuffer = ByteBuffer.allocateDirect(texelCount * 4).order(ByteOrder.nativeOrder()),
    ): ByteBuffer {
        val bytes = texelCount * 4
        require(src.remaining() >= bytes) { "src remaining ${src.remaining()} < required $bytes" }
        require(dst.capacity() >= bytes) { "dst capacity ${dst.capacity()} < required $bytes" }
        val view = src.duplicate().order(ByteOrder.nativeOrder())
        val _ = dst.order(ByteOrder.nativeOrder())
        val _ = dst.clear()
        val _ = dst.limit(bytes)
        for (i in 0 until texelCount) {
            val rgb = DynamicCubemap.unpackPixel(view.getInt())
            val r = (rgb[0].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val g = (rgb[1].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val b = (rgb[2].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val _ = dst.put(r.toByte())
            val _ = dst.put(g.toByte())
            val _ = dst.put(b.toByte())
            val _ = dst.put(255.toByte())
        }
        val _ = dst.flip()
        return dst
    }

    /** Packs one face of [cubemap] directly into `GL_RGBA8` bytes (convenience for tests). */
    fun packFaceRgba8(cubemap: DynamicCubemap.Cubemap, level: Int, face: Int): ByteBuffer {
        val r11 = cubemap.faceBuffer(level, face)
        val s = cubemap.levelSize(level)
        return unpackR11G11B10FToRgba8(r11, s * s)
    }
}

/**
 * Pure-JVM mirror of the GLSL ES 3.0 `evalShIrradiance(vec3 n)` L2 spherical harmonics polynomial,
 * used by unit tests to validate diffuse irradiance directionality and ambiance scaling.
 */
internal object GlesShEvaluator {
    fun evalIrradiance(
        sh: FloatArray,
        nx: Float,
        ny: Float,
        nz: Float,
        intensity: Float = 1f,
        ambiance: Float = 1f,
        outRgb: FloatArray = FloatArray(3),
    ): FloatArray {
        require(sh.size >= DynamicSH.SH_COEFFS) { "Expected ${DynamicSH.SH_COEFFS} SH coeffs, got ${sh.size}" }
        val scale = max(intensity, 0f) * max(ambiance, 0f)
        val p1 = ny
        val p2 = nz
        val p3 = nx
        val p4 = nx * ny
        val p5 = ny * nz
        val p6 = 3f * nz * nz - 1f
        val p7 = nx * nz
        val p8 = nx * nx - ny * ny
        for (c in 0..2) {
            val v = sh[c] +
                sh[3 + c] * p1 +
                sh[6 + c] * p2 +
                sh[9 + c] * p3 +
                sh[12 + c] * p4 +
                sh[15 + c] * p5 +
                sh[18 + c] * p6 +
                sh[21 + c] * p7 +
                sh[24 + c] * p8
            outRgb[c] = max(v, 0f) * scale
        }
        return outRgb
    }
}

/**
 * Generation-gated background worker for GLES 3.0 dynamic sky cubemap generation.
 *
 * Runs [DynamicCubemap.generate] + [GlesCubemapPacker.packR11G11B10F] off the GL render thread
 * whenever [DynamicSH.fingerprint] moves, dropping stale worker results via a monotonic
 * [AtomicLong] generation counter. Separated from Android GLES calls for deterministic JVM tests.
 */
internal class GlesSkyIblWorker(
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
    },
    private val ownsExecutor: Boolean = true,
    private val cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val generator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
) {
    internal class ReadySkyCubemap(
        val generation: Long,
        val fingerprint: Long,
        val packed: GlesCubemapPacker.PackedCubemap,
    )

    private val generation = AtomicLong(0L)
    private val pending = AtomicReference<ReadySkyCubemap?>(null)
    private val scratchHolder = AtomicReference<DynamicCubemap.Scratch?>(null)

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    @Volatile private var shutdownCalled: Boolean = false

    val currentGeneration: Long get() = generation.get()
    val hasPendingResult: Boolean get() = pending.get() != null

    /**
     * Requests an asynchronous cubemap build for [fingerprint] unless it is already installed or
     * in flight. Returns `true` if a new background task was submitted.
     */
    fun request(fingerprint: Long, sky: Sky, state: SkyState): Boolean {
        if (shutdownCalled) return false
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val gen = generation.incrementAndGet()
        requestedFingerprint = fingerprint
        pending.set(null)
        try {
            executor.execute {
                if (shutdownCalled || generation.get() != gen) return@execute
                var workerScratch: DynamicCubemap.Scratch? = null
                val packed = try {
                    val cubemap = if (generator != null) {
                        generator.invoke(sky, state)
                    } else {
                        val existing = scratchHolder.getAndSet(null)
                        val scratch = if (existing != null && existing.size == cubemapSize && !existing.level0Only) {
                            existing
                        } else {
                            DynamicCubemap.Scratch(size = cubemapSize, level0Only = false)
                        }
                        workerScratch = scratch
                        DynamicCubemap.generate(sky, state, scratch)
                    }
                    if (shutdownCalled || generation.get() != gen) return@execute
                    GlesCubemapPacker.packR11G11B10F(cubemap)
                } catch (_: Exception) {
                    if (generation.get() == gen && requestedFingerprint == fingerprint) {
                        requestedFingerprint = null
                    }
                    return@execute
                } finally {
                    if (workerScratch != null && !shutdownCalled) {
                        scratchHolder.compareAndSet(null, workerScratch)
                    }
                }
                if (shutdownCalled || generation.get() != gen) return@execute
                val ready = ReadySkyCubemap(generation = gen, fingerprint = fingerprint, packed = packed)
                pending.set(ready)
                // Re-check generation after publishing to eliminate any race with invalidate()/shutdown().
                if (shutdownCalled || generation.get() != gen) {
                    pending.compareAndSet(ready, null)
                }
            }
            return true
        } catch (_: Exception) {
            if (generation.get() == gen && requestedFingerprint == fingerprint) {
                requestedFingerprint = null
            }
            return false
        }
    }

    /** Non-blocking render-thread poll returning the latest ready cubemap, or `null` if none. */
    fun takeReady(): ReadySkyCubemap? {
        val ready = pending.getAndSet(null) ?: return null
        if (shutdownCalled || ready.generation != generation.get()) return null
        return ready
    }

    /** Marks [fingerprint] as uploaded on the GL thread so redundant rebuilds are skipped. */
    fun markInstalled(fingerprint: Long) {
        installedFingerprint = fingerprint
    }

    /** Clears [requestedFingerprint] if an upload failed so the next sync can retry. */
    fun clearRequestedOnFailure(fingerprint: Long) {
        if (requestedFingerprint == fingerprint) {
            requestedFingerprint = null
        }
    }

    /**
     * Invalidates any in-flight or pending background build (e.g. when `dynamicSkyIbl` is
     * toggled off) without shutting down the executor.
     */
    fun invalidate() {
        val _ = generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        installedFingerprint = null
    }

    /** Stops the background worker and drops pending state on teardown or EGL context loss. */
    fun shutdown() {
        shutdownCalled = true
        val _ = generation.incrementAndGet()
        pending.set(null)
        scratchHolder.set(null)
        requestedFingerprint = null
        installedFingerprint = null
        if (ownsExecutor) {
            val _ = executor.shutdownNow()
        }
    }
}

/**
 * Immutable bundle of process-cached static GLES 3.0 IBL upload buffers (128x128 BRDF LUT +
 * 32x32 6-mip neutral sky cubemap).
 */
internal class PreparedStaticIblAssets(
    private val rg16fBrdfBufferProvider: () -> ByteBuffer,
    private val rgba8BrdfBufferProvider: () -> ByteBuffer,
    val neutralCubemap: GlesCubemapPacker.PackedCubemap,
) {
    fun rg16fBrdfBufferView(): ByteBuffer = rg16fBrdfBufferProvider()

    fun rgba8BrdfBufferView(): ByteBuffer = rgba8BrdfBufferProvider()
}

/**
 * Process-wide asynchronous cache for static GLES 3.0 IBL assets.
 *
 * Runs [prepareAssets] at most once on a background worker thread and publishes the packed buffers
 * via a lock-free [AtomicReference] so [GlesSkyIblManager.initGlResources] never blocks the UI/GL
 * thread on BRDF LUT integration or neutral cubemap synthesis.
 */
internal class GlesStaticIblCache(
    private val executor: Executor = defaultStaticIblExecutor,
    private val prepareAssets: () -> PreparedStaticIblAssets = GlesSkyIblManager::prepareDefaultStaticIblAssets,
) {
    private val started = AtomicBoolean(false)
    private val ready = AtomicReference<PreparedStaticIblAssets?>(null)

    val isReady: Boolean
        get() = ready.get() != null

    fun getIfReady(): PreparedStaticIblAssets? = ready.get()

    /**
     * Submits the one-time background preparation task if not already ready or in flight.
     * Returns `true` when a new background task was submitted.
     */
    fun ensureStarted(): Boolean {
        if (ready.get() != null) return false
        if (!started.compareAndSet(false, true)) return false
        try {
            executor.execute {
                try {
                    val prepared = prepareAssets()
                    ready.set(prepared)
                } catch (t: Throwable) {
                    started.set(false)
                    if (t is Error) throw t
                }
            }
            return true
        } catch (t: Throwable) {
            started.set(false)
            if (t is Error) throw t
            return false
        }
    }

    companion object {
        private val defaultStaticIblExecutor: Executor = Executor { command ->
            Thread(command, "linkpoint-gles-static-ibl").apply {
                isDaemon = true
                start()
            }
        }
    }
}

/**
 * Minimal GLES 2.0/3.0 call seam used by [GlesSkyIblManager] so unit tests can deterministically
 * verify async texture upload, `GL_RGBA8` fallback, `uIblParams` gating, and teardown behavior
 * on the pure JVM without requiring an EGL context.
 */
internal interface GlesIblGlOps {
    fun genTexture(): Int

    fun deleteTextures(count: Int, textures: IntArray)

    fun activeTexture(textureUnitEnum: Int)

    fun bindTexture(target: Int, textureId: Int)

    fun texParameteri(target: Int, pname: Int, param: Int)

    fun pixelStorei(pname: Int, param: Int)

    fun texImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    )

    fun getError(): Int

    fun uniform1i(location: Int, x: Int)

    fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int)

    fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float)
}

private object AndroidGlesIblGlOps : GlesIblGlOps {
    override fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun deleteTextures(count: Int, textures: IntArray) {
        GLES20.glDeleteTextures(count, textures, 0)
    }

    override fun activeTexture(textureUnitEnum: Int) {
        GLES20.glActiveTexture(textureUnitEnum)
    }

    override fun bindTexture(target: Int, textureId: Int) {
        GLES20.glBindTexture(target, textureId)
    }

    override fun texParameteri(target: Int, pname: Int, param: Int) {
        GLES20.glTexParameteri(target, pname, param)
    }

    override fun pixelStorei(pname: Int, param: Int) {
        GLES20.glPixelStorei(pname, param)
    }

    override fun texImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) {
        GLES20.glTexImage2D(
            target,
            level,
            internalFormat,
            width,
            height,
            border,
            format,
            type,
            pixels,
        )
    }

    override fun getError(): Int = GLES20.glGetError()

    override fun uniform1i(location: Int, x: Int) {
        GLES20.glUniform1i(location, x)
    }

    override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) {
        GLES20.glUniform3fv(location, count, value, offset)
    }

    override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
        GLES20.glUniform4f(location, x, y, z, w)
    }
}

/**
 * OpenGL ES 3.0 Sky IBL manager: owns the GGX-prefiltered sky `GL_TEXTURE_CUBE_MAP`
 * (dynamic EEP sky + static neutral fallback), the 128x128 2D split-sum BRDF LUT, and the
 * 9-band L2 spherical harmonics diffuse irradiance coefficients.
 *
 * Strictly uses core OpenGL ES 3.0 APIs (`GL_R11F_G11F_B10F` + `GL_RG16F`, with automatic
 * `GL_RGBA8` fallback on drivers that reject half-float uploads) and never blocks the GL
 * render thread on BRDF LUT integration or [DynamicCubemap.generate].
 */
class GlesSkyIblManager internal constructor(
    workerExecutor: ExecutorService?,
    private val cubemapSize: Int,
    private val staticIblCache: GlesStaticIblCache,
    private val glOps: GlesIblGlOps,
) {
    constructor(
        workerExecutor: ExecutorService? = null,
        cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    ) : this(
        workerExecutor = workerExecutor,
        cubemapSize = cubemapSize,
        staticIblCache = sharedStaticIblCache,
        glOps = AndroidGlesIblGlOps,
    )

    private val worker = GlesSkyIblWorker(
        executor = workerExecutor ?: Executors.newSingleThreadExecutor { r ->
            Thread(r, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
        },
        ownsExecutor = workerExecutor == null,
        cubemapSize = cubemapSize,
    )

    private var brdfLutTexId: Int = 0
    private var neutralCubemapTexId: Int = 0
    private var dynamicCubemapTexId: Int = 0
    private var neutralCubemapLevels: Int = DynamicCubemap.levelsFor(NEUTRAL_CUBEMAP_SIZE)
    private var dynamicCubemapLevels: Int = DynamicCubemap.levelsFor(cubemapSize)
    private var dynamicCubemapReady: Boolean = false
    private var dynamicModeEnabled: Boolean = true
    private var glResourcesInitialized: Boolean = false
    private var invalidated: Boolean = false

    private var cubemapUseRgba8Fallback: Boolean = false
    private var brdfLutUseRgba8Fallback: Boolean = false

    private val activeDynamicSh: FloatArray = neutralSh.copyOf()
    private var activeDynamicIntensity: Float = neutralIntensity

    private var rgba8ScratchBuf: ByteBuffer? = null

    val isReady: Boolean
        get() = brdfLutTexId != 0 && (neutralCubemapTexId != 0 || (dynamicCubemapReady && dynamicCubemapTexId != 0))

    val isDynamicModeEnabled: Boolean
        get() = dynamicModeEnabled

    val isUsingRgba8CubemapFallback: Boolean
        get() = cubemapUseRgba8Fallback

    val isUsingRgba8BrdfFallback: Boolean
        get() = brdfLutUseRgba8Fallback

    /**
     * Initializes static IBL GL resources without blocking the caller thread.
     *
     * When the process-wide packed BRDF LUT and neutral cubemap buffers are already prepared, they
     * are uploaded immediately on the active GL context. Otherwise, background preparation is
     * started and [pollAndUpload] uploads the textures as soon as synthesis finishes.
     */
    fun initGlResources() {
        if (invalidated) return
        glResourcesInitialized = true
        val prepared = staticIblCache.getIfReady()
        if (prepared != null) {
            val _ = uploadStaticResources(prepared)
        } else {
            val _ = staticIblCache.ensureStarted()
        }
    }

    /**
     * Syncs the active [EnvSample] and `dynamicSkyIbl` flag.
     *
     * When [dynamicEnabled] is `false`, pauses background cubemap builds, drops stale pending
     * results, and binds the static neutral sky cubemap + neutral L2 SH immediately.
     */
    fun syncEnvironment(
        sample: EnvSample,
        ambient: FloatArray,
        dynamicEnabled: Boolean,
    ) {
        if (invalidated) return
        dynamicModeEnabled = dynamicEnabled
        if (!dynamicEnabled) {
            worker.invalidate()
            return
        }
        val sh = sample.shIrradiance
        if (sh.size >= DynamicSH.SH_COEFFS) {
            sh.copyInto(activeDynamicSh, destinationOffset = 0, startIndex = 0, endIndex = DynamicSH.SH_COEFFS)
        }
        val intensity = DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance)
        activeDynamicIntensity = intensity
        val fp = DynamicSH.fingerprint(activeDynamicSh, intensity)
        val _ = worker.request(fp, sample.sky, sample.state)
    }

    /**
     * Polls for completed background static IBL assets (BRDF LUT + neutral cubemap) and dynamic
     * sky cubemaps, uploading them on the GL render thread. Returns `true` when any texture was
     * uploaded.
     */
    fun pollAndUpload(): Boolean {
        if (invalidated) return false
        var uploadedAny = false
        if (glResourcesInitialized && (brdfLutTexId == 0 || neutralCubemapTexId == 0)) {
            val prepared = staticIblCache.getIfReady()
            if (prepared != null) {
                if (uploadStaticResources(prepared)) {
                    uploadedAny = true
                }
            } else {
                val _ = staticIblCache.ensureStarted()
            }
        }
        if (!dynamicModeEnabled) {
            val _ = worker.takeReady()
            return uploadedAny
        }
        val ready = worker.takeReady() ?: return uploadedAny
        if (dynamicCubemapTexId == 0) {
            dynamicCubemapTexId = glOps.genTexture()
        }
        if (dynamicCubemapTexId == 0) {
            worker.clearRequestedOnFailure(ready.fingerprint)
            return uploadedAny
        }
        val uploaded = uploadCubemapToHandle(dynamicCubemapTexId, ready.packed)
        glOps.activeTexture(GLES20.GL_TEXTURE0)
        if (!uploaded) {
            worker.clearRequestedOnFailure(ready.fingerprint)
            return uploadedAny
        }
        dynamicCubemapLevels = ready.packed.levels
        dynamicCubemapReady = true
        worker.markInstalled(ready.fingerprint)
        return true
    }

    /**
     * Binds `uIblEnvMap` (cubemap) on [envMapUnit] and `uBrdfLut` (2D) on [brdfLutUnit],
     * uploads `uIblSh` (9 `vec3`s) and `uIblParams` (`enabled, maxMip, intensity, ambiance`),
     * and restores `GL_TEXTURE0` via [activateTextureUnit].
     */
    fun bindForProgram(
        program: GlesProgram,
        envMapUnit: Int,
        brdfLutUnit: Int,
        ambiance: Float,
        activateTextureUnit: (Int) -> Unit = { unit -> glOps.activeTexture(GLES20.GL_TEXTURE0 + unit) },
    ) {
        val paramsLoc = program.uniform("uIblParams")
        val useDynamic = dynamicModeEnabled && dynamicCubemapReady && dynamicCubemapTexId != 0
        val activeCubemap = if (useDynamic) dynamicCubemapTexId else neutralCubemapTexId
        val activeLevels = if (useDynamic) dynamicCubemapLevels else neutralCubemapLevels
        val activeSh = if (dynamicModeEnabled) activeDynamicSh else neutralSh
        val activeIntensity = if (dynamicModeEnabled) activeDynamicIntensity else neutralIntensity

        if (activeCubemap == 0 || brdfLutTexId == 0) {
            if (paramsLoc >= 0) {
                glOps.uniform4f(paramsLoc, 0f, 0f, 0f, 1f)
            }
            return
        }

        val shLoc = program.uniform("uIblSh")
        if (shLoc >= 0) {
            glOps.uniform3fv(shLoc, 9, activeSh, 0)
        }
        if (paramsLoc >= 0) {
            val maxMip = (activeLevels - 1).coerceAtLeast(0).toFloat()
            val clampedAmbiance = if (ambiance.isFinite()) ambiance.coerceAtLeast(0f) else 1f
            glOps.uniform4f(paramsLoc, 1f, maxMip, activeIntensity, clampedAmbiance)
        }

        val envLoc = program.uniform("uIblEnvMap")
        if (envLoc >= 0) {
            activateTextureUnit(envMapUnit)
            glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, activeCubemap)
            glOps.uniform1i(envLoc, envMapUnit)
        }
        val lutLoc = program.uniform("uBrdfLut")
        if (lutLoc >= 0) {
            activateTextureUnit(brdfLutUnit)
            glOps.bindTexture(GLES20.GL_TEXTURE_2D, brdfLutTexId)
            glOps.uniform1i(lutLoc, brdfLutUnit)
        }
        // Always restore GL_TEXTURE0 after binding IBL samplers.
        activateTextureUnit(0)
    }

    /** Drops GL handles without calling `glDeleteTextures` and stops the background worker. */
    fun handleContextLost() {
        invalidated = true
        glResourcesInitialized = false
        brdfLutTexId = 0
        neutralCubemapTexId = 0
        dynamicCubemapTexId = 0
        dynamicCubemapReady = false
        cubemapUseRgba8Fallback = false
        brdfLutUseRgba8Fallback = false
        rgba8ScratchBuf = null
        worker.shutdown()
    }

    /** Deletes GL textures on the active context and shuts down the background worker. */
    fun destroy() {
        invalidated = true
        glResourcesInitialized = false
        val toDelete = IntArray(3)
        var count = 0
        if (brdfLutTexId != 0) toDelete[count++] = brdfLutTexId
        if (neutralCubemapTexId != 0) toDelete[count++] = neutralCubemapTexId
        if (dynamicCubemapTexId != 0) toDelete[count++] = dynamicCubemapTexId
        if (count > 0) {
            glOps.deleteTextures(count, toDelete)
        }
        brdfLutTexId = 0
        neutralCubemapTexId = 0
        dynamicCubemapTexId = 0
        dynamicCubemapReady = false
        rgba8ScratchBuf = null
        worker.shutdown()
    }

    private fun uploadStaticResources(prepared: PreparedStaticIblAssets): Boolean {
        var uploadedAny = false
        if (brdfLutTexId == 0) {
            createBrdfLutTexture(prepared)
            if (brdfLutTexId != 0) uploadedAny = true
        }
        if (neutralCubemapTexId == 0) {
            createNeutralCubemapTexture(prepared)
            if (neutralCubemapTexId != 0) uploadedAny = true
        }
        if (uploadedAny) {
            glOps.activeTexture(GLES20.GL_TEXTURE0)
        }
        return uploadedAny
    }

    private fun createBrdfLutTexture(prepared: PreparedStaticIblAssets) {
        val texId = glOps.genTexture()
        if (texId == 0) return

        glOps.activeTexture(GLES20.GL_TEXTURE0)
        glOps.bindTexture(GLES20.GL_TEXTURE_2D, texId)
        glOps.texParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        glOps.pixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)

        drainGlErrors()
        var uploaded = false
        if (!brdfLutUseRgba8Fallback) {
            val rg16fBuf = prepared.rg16fBrdfBufferView()
            glOps.texImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RG16F,
                GlesBrdfLutGenerator.LUT_SIZE,
                GlesBrdfLutGenerator.LUT_SIZE,
                0,
                GLES30.GL_RG,
                GLES30.GL_HALF_FLOAT,
                rg16fBuf,
            )
            if (glOps.getError() == GLES20.GL_NO_ERROR) {
                uploaded = true
            } else {
                drainGlErrors()
                brdfLutUseRgba8Fallback = true
            }
        }
        if (!uploaded) {
            val rgba8Buf = prepared.rgba8BrdfBufferView()
            glOps.texImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RGBA8,
                GlesBrdfLutGenerator.LUT_SIZE,
                GlesBrdfLutGenerator.LUT_SIZE,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                rgba8Buf,
            )
            uploaded = glOps.getError() == GLES20.GL_NO_ERROR
            drainGlErrors()
        }
        glOps.bindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (uploaded) {
            brdfLutTexId = texId
        } else {
            glOps.deleteTextures(1, intArrayOf(texId))
        }
    }

    private fun createNeutralCubemapTexture(prepared: PreparedStaticIblAssets) {
        val texId = glOps.genTexture()
        if (texId == 0) return

        val uploaded = uploadCubemapToHandle(texId, prepared.neutralCubemap)
        if (uploaded) {
            neutralCubemapTexId = texId
            neutralCubemapLevels = prepared.neutralCubemap.levels
        } else {
            glOps.deleteTextures(1, intArrayOf(texId))
        }
    }

    private fun uploadCubemapToHandle(
        texId: Int,
        packed: GlesCubemapPacker.PackedCubemap,
    ): Boolean {
        glOps.activeTexture(GLES20.GL_TEXTURE0)
        glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, texId)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, (packed.levels - 1).coerceAtLeast(0))
        glOps.pixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)

        drainGlErrors()
        var uploaded = false
        if (!cubemapUseRgba8Fallback) {
            var ok = true
            outer@ for (level in 0 until packed.levels) {
                val s = packed.levelSize(level)
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    val buf = packed.r11g11b10fFaces[level][face].duplicate().order(ByteOrder.nativeOrder())
                    glOps.texImage2D(
                        GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                        level,
                        GLES30.GL_R11F_G11F_B10F,
                        s,
                        s,
                        0,
                        GLES20.GL_RGB,
                        GLES30.GL_UNSIGNED_INT_10F_11F_11F_REV,
                        buf,
                    )
                    if (level == 0 && face == 0 && glOps.getError() != GLES20.GL_NO_ERROR) {
                        drainGlErrors()
                        cubemapUseRgba8Fallback = true
                        ok = false
                        break@outer
                    }
                }
            }
            if (ok) {
                if (glOps.getError() == GLES20.GL_NO_ERROR) {
                    uploaded = true
                } else {
                    drainGlErrors()
                    cubemapUseRgba8Fallback = true
                }
            }
        }
        if (!uploaded) {
            val maxBytes = packed.size * packed.size * 4
            val scratch = rgba8ScratchBuf?.takeIf { it.capacity() >= maxBytes }
                ?: ByteBuffer.allocateDirect(maxBytes).order(ByteOrder.nativeOrder()).also { rgba8ScratchBuf = it }
            for (level in 0 until packed.levels) {
                val s = packed.levelSize(level)
                val texels = s * s
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    val rgbaBuf = GlesCubemapPacker.unpackR11G11B10FToRgba8(
                        src = packed.r11g11b10fFaces[level][face],
                        texelCount = texels,
                        dst = scratch,
                    )
                    glOps.texImage2D(
                        GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                        level,
                        GLES30.GL_RGBA8,
                        s,
                        s,
                        0,
                        GLES20.GL_RGBA,
                        GLES20.GL_UNSIGNED_BYTE,
                        rgbaBuf,
                    )
                }
            }
            uploaded = glOps.getError() == GLES20.GL_NO_ERROR
            drainGlErrors()
        }

        glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        return uploaded
    }

    private fun drainGlErrors() {
        var guard = 0
        while (glOps.getError() != GLES20.GL_NO_ERROR && guard++ < 16) {
            // Drain stale GL errors prior to probing format support.
        }
    }

    companion object {
        // Lit units 0-4: diffuse/normal/MR/emissive/shadow; 5-7: spot projectors;
        // 8: occlusion sampler2D. IBL env is a samplerCube, so it must not share
        // unit 8 (GLSL ES forbids two active sampler types on one unit; strict
        // ES 3.0 drivers may fail the draw). IBL takes 10/11, within the ES 3.0
        // minimum of 16 fragment texture units.
        const val LIT_IBL_ENV_TEXTURE_UNIT: Int = 10
        const val LIT_BRDF_LUT_TEXTURE_UNIT: Int = 11
        const val TERRAIN_IBL_ENV_TEXTURE_UNIT: Int = 9
        const val TERRAIN_BRDF_LUT_TEXTURE_UNIT: Int = 10

        /** Static neutral cubemap resolution (32x32, 6 mips) for fast startup and `dynamicSkyIbl = false`. */
        internal const val NEUTRAL_CUBEMAP_SIZE: Int = 32

        private val neutralSky: Sky = Env.DEFAULT_SKY
        private val neutralState: SkyState = Env.skyState(neutralSky)
        private val neutralAmbient: FloatArray = floatArrayOf(
            neutralSky.ambient[0].toFloat(),
            neutralSky.ambient[1].toFloat(),
            neutralSky.ambient[2].toFloat(),
        )

        /** Cached static neutral L2 SH irradiance (27 floats) for `dynamicSkyIbl = false`. */
        internal val neutralSh: FloatArray by lazy { DynamicSH.computeSH(neutralSky, neutralState) }

        /** Cached static neutral IBL intensity multiplier. */
        internal val neutralIntensity: Float by lazy {
            DynamicSH.iblIntensity(neutralAmbient, neutralSky.reflectionProbeAmbiance)
        }

        /** Process-wide asynchronous cache for the static BRDF LUT and 32x32 neutral cubemap. */
        private val sharedStaticIblCache: GlesStaticIblCache = GlesStaticIblCache()

        internal fun prepareDefaultStaticIblAssets(): PreparedStaticIblAssets {
            val _ = GlesBrdfLutGenerator.cachedRg16fBuffer()
            val neutralPacked = GlesCubemapPacker.packR11G11B10F(
                DynamicCubemap.generate(neutralSky, neutralState, size = NEUTRAL_CUBEMAP_SIZE),
            )
            return PreparedStaticIblAssets(
                rg16fBrdfBufferProvider = GlesBrdfLutGenerator::cachedRg16fBuffer,
                rgba8BrdfBufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
                neutralCubemap = neutralPacked,
            )
        }

        /** Binds terrain ES 3.0 IBL uniforms/textures or disables IBL if [skyIbl] is null, restoring `GL_TEXTURE0`. */
        internal fun bindTerrainIbl(skyIbl: GlesSkyIblManager?, program: GlesProgram, ambiance: Float) {
            if (skyIbl != null) {
                skyIbl.bindForProgram(
                    program = program,
                    envMapUnit = TERRAIN_IBL_ENV_TEXTURE_UNIT,
                    brdfLutUnit = TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                    ambiance = ambiance,
                )
            } else {
                val iblParamsLoc = program.uniform("uIblParams")
                if (iblParamsLoc >= 0) GLES20.glUniform4f(iblParamsLoc, 0f, 0f, 0f, 1f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            }
        }
    }
}

/**
 * Shared OpenGL ES 3.0 GLSL snippets for sky IBL cubemap sampling, split-sum BRDF LUT evaluation,
 * and L2 spherical harmonics diffuse irradiance.
 */
internal object GlesSkyIblShaderSnippets {
    private fun indentBlock(block: String, indent: String): String = block.trimIndent().lineSequence().joinToString("\n") { line -> if (line.isEmpty()) "" else "$indent$line" }

    fun iblUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform samplerCube uIblEnvMap;
            uniform sampler2D uBrdfLut;
            uniform vec3 uIblSh[9];
            uniform vec4 uIblParams;
            #define uIblMaxMip uIblParams.y
            #define uIblAmbiance uIblParams.w
            """,
        indent,
    )

    fun evalShIrradianceSnippet(indent: String): String = indentBlock(
        """
            vec3 evalShIrradiance(vec3 n) {
                vec3 res = uIblSh[0]
                    + uIblSh[1] * n.y
                    + uIblSh[2] * n.z
                    + uIblSh[3] * n.x
                    + uIblSh[4] * (n.x * n.y)
                    + uIblSh[5] * (n.y * n.z)
                    + uIblSh[6] * (3.0 * n.z * n.z - 1.0)
                    + uIblSh[7] * (n.x * n.z)
                    + uIblSh[8] * (n.x * n.x - n.y * n.y);
                return max(res, vec3(0.0));
            }
            """,
        indent,
    )

    fun iblEnvDiffuseSpecSnippet(indent: String): String = indentBlock(
        """
            float iblScale = uIblParams.z * uIblAmbiance;
            vec3 reflDir = reflect(-viewDir, n);
            vec3 diffIrradiance = (uIblParams.x > 0.5)
                ? (evalShIrradiance(n) * iblScale * ao)
                : ambEnv;
            vec3 envDiff = (vec3(1.0) - Fenv) * (1.0 - metallic) * albedoLin * diffIrradiance;
            vec2 brdf = texture(uBrdfLut, vec2(clamp(ndv, 0.0, 1.0), roughness)).rg;
            vec3 prefiltered = textureLod(uIblEnvMap, reflDir, roughness * uIblMaxMip).rgb;
            vec3 envSpec = (uIblParams.x > 0.5)
                ? (prefiltered * (F0 * brdf.x + brdf.y) * iblScale * ao)
                : vec3(0.0);
            """,
        indent,
    )
}
