package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.LocalBoxProbeBindingLogic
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
 * Pure-Kotlin gate for whether OpenGL ES 3.0 dynamic sky IBL may dispatch background rebuilds
 * or upload new cubemaps on the current frame, matching Filament `ReflectionsManager.update()`.
 */
internal fun shouldAllowGlesDynamicSkyIblRebuild(
    dynamicSkyIbl: Boolean,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    budgetAllowsDynamicIblRebuilds: Boolean,
    isGpuOverloaded: Boolean,
): Boolean = dynamicSkyIbl &&
    !batterySaverEnabled &&
    !thermalThrottling &&
    budgetAllowsDynamicIblRebuilds &&
    !isGpuOverloaded

/**
 * Thin GL operations adapter for [GlesSkyIblManager], defaulting to [GLES20]/[GLES30] on device
 * while enabling deterministic pure-JVM unit tests for placeholder startup, async uploads,
 * sampler unit binding, and teardown.
 */
internal interface GlesSkyIblGlOps {
    fun genTexture(): Int
    fun deleteTextures(count: Int, ids: IntArray)
    fun activeTexture(texture: Int)
    fun bindTexture(target: Int, texture: Int)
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
        pixels: ByteBuffer?,
    )
    fun getError(): Int
    fun uniform1i(location: Int, value: Int)
    fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float)
    fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int)
}

internal object AndroidGlesSkyIblGlOps : GlesSkyIblGlOps {
    override fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun deleteTextures(count: Int, ids: IntArray) {
        GLES20.glDeleteTextures(count, ids, 0)
    }

    override fun activeTexture(texture: Int) {
        GLES20.glActiveTexture(texture)
    }

    override fun bindTexture(target: Int, texture: Int) {
        GLES20.glBindTexture(target, texture)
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
        pixels: ByteBuffer?,
    ) {
        GLES20.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels)
    }

    override fun getError(): Int = GLES20.glGetError()

    override fun uniform1i(location: Int, value: Int) {
        GLES20.glUniform1i(location, value)
    }

    override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
        GLES20.glUniform4f(location, x, y, z, w)
    }

    override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) {
        GLES20.glUniform3fv(location, count, value, offset)
    }
}

/**
 * Generation-gated background worker for GLES 3.0 sky IBL bootstrap (128x128 BRDF LUT + 32x32
 * neutral sky cubemap) and dynamic sky cubemap generation.
 *
 * The owned daemon thread (`linkpoint-gles-sky-ibl`) is created lazily on the first submitted job
 * and can be shut down when idle on disable or aggressive memory trim. Stale worker results are
 * dropped cleanly via monotonic [AtomicLong] generation counters.
 */
internal class GlesSkyIblWorker(
    executor: ExecutorService? = null,
    private val ownsExecutor: Boolean = executor == null,
    cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val generator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
    private val bootstrapGenerator: (() -> ReadyBootstrap)? = null,
    private val executorFactory: () -> ExecutorService = DEFAULT_EXECUTOR_FACTORY,
) {
    internal class ReadySkyCubemap(
        val generation: Long,
        val fingerprint: Long,
        val packed: GlesCubemapPacker.PackedCubemap,
    )

    internal class ReadyBootstrap(
        val generation: Long,
        val brdfFloatData: FloatArray,
        val brdfRg16fBuffer: ByteBuffer,
        val brdfSize: Int,
        val neutralPacked: GlesCubemapPacker.PackedCubemap,
        val brdfRgba8BufferProvider: (() -> ByteBuffer)? = null,
    )

    private val externalExecutor: ExecutorService? = executor
    private val executorLock = Any()

    @Volatile private var ownedExecutor: ExecutorService? = null

    @Volatile private var shutdownWhenIdle: Boolean = false

    private val activeTasks = AtomicInteger(0)

    private val generation = AtomicLong(0L)
    private val bootstrapGeneration = AtomicLong(0L)
    private val pending = AtomicReference<ReadySkyCubemap?>(null)
    private val pendingBootstrap = AtomicReference<ReadyBootstrap?>(null)
    private val scratchHolder = AtomicReference<DynamicCubemap.Scratch?>(null)
    private val scratchEpoch = AtomicLong(0L)

    @Volatile private var targetCubemapSize: Int = cubemapSize

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    @Volatile private var bootstrapRequested: Boolean = false

    @Volatile private var bootstrapInstalled: Boolean = false

    @Volatile private var shutdownCalled: Boolean = false

    val currentGeneration: Long get() = generation.get()
    val hasPendingResult: Boolean get() = pending.get() != null
    val hasPendingBootstrap: Boolean get() = pendingBootstrap.get() != null
    val activeCubemapSize: Int get() = targetCubemapSize
    val hasRetainedScratch: Boolean get() = scratchHolder.get() != null
    val hasActiveExecutor: Boolean get() = ownedExecutor != null

    /**
     * Requests one-time asynchronous generation of the 128x128 BRDF LUT and 32x32 neutral
     * cubemap unless already installed or in flight. Returns `true` if submitted.
     */
    fun requestBootstrap(): Boolean {
        if (shutdownCalled || bootstrapInstalled || bootstrapRequested) return false
        val exec = acquireExecutorForTask() ?: return false
        val gen = bootstrapGeneration.incrementAndGet()
        bootstrapRequested = true
        pendingBootstrap.set(null)
        try {
            exec.execute {
                try {
                    if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                    val ready = try {
                        if (bootstrapGenerator != null) {
                            val custom = bootstrapGenerator.invoke()
                            ReadyBootstrap(
                                generation = gen,
                                brdfFloatData = custom.brdfFloatData,
                                brdfRg16fBuffer = custom.brdfRg16fBuffer,
                                brdfSize = custom.brdfSize,
                                neutralPacked = custom.neutralPacked,
                            )
                        } else {
                            val brdfData = GlesBrdfLutGenerator.cachedFloatData
                            if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                            val brdfRg16f = GlesBrdfLutGenerator.cachedRg16fBuffer()
                            if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                            val neutralPacked = GlesSkyIblManager.getOrCreateCachedNeutralPackedCubemap()
                            ReadyBootstrap(
                                generation = gen,
                                brdfFloatData = brdfData,
                                brdfRg16fBuffer = brdfRg16f,
                                brdfSize = GlesBrdfLutGenerator.LUT_SIZE,
                                neutralPacked = neutralPacked,
                                brdfRgba8BufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
                            )
                        }
                    } catch (_: Exception) {
                        if (bootstrapGeneration.get() == gen) {
                            bootstrapRequested = false
                        }
                        return@execute
                    }
                    if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                    pendingBootstrap.set(ready)
                    if (shutdownCalled || bootstrapGeneration.get() != gen) {
                        val _ = pendingBootstrap.compareAndSet(ready, null)
                    }
                } finally {
                    onTaskFinished()
                }
            }
            return true
        } catch (_: Exception) {
            onTaskFinished()
            if (bootstrapGeneration.get() == gen) {
                bootstrapRequested = false
            }
            return false
        }
    }

    /** Non-blocking render-thread poll returning ready bootstrap data, or `null` if none. */
    fun takeReadyBootstrap(): ReadyBootstrap? {
        val ready = pendingBootstrap.getAndSet(null) ?: return null
        if (shutdownCalled || ready.generation != bootstrapGeneration.get()) return null
        return ready
    }

    /** Marks one-time bootstrap as uploaded on the GL thread. */
    fun markBootstrapInstalled() {
        bootstrapInstalled = true
    }

    /** Allows bootstrap retry on a later sync if GL upload failed. */
    fun clearBootstrapRequestedOnFailure() {
        bootstrapRequested = false
    }

    /**
     * Requests an asynchronous cubemap build for [fingerprint] unless it is already installed or
     * in flight. Returns `true` if a new background task was submitted.
     */
    fun request(fingerprint: Long, sky: Sky, state: SkyState): Boolean {
        if (shutdownCalled) return false
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val exec = acquireExecutorForTask() ?: return false
        val gen = generation.incrementAndGet()
        val sizeForBuild = targetCubemapSize
        val lookupGeneration = DynamicCubemap.captureLookupGeneration()
        requestedFingerprint = fingerprint
        pending.set(null)
        try {
            exec.execute {
                try {
                    if (shutdownCalled || generation.get() != gen) return@execute
                    var workerScratch: DynamicCubemap.Scratch? = null
                    var checkedOutEpoch = 0L
                    val packed = try {
                        val cubemap = if (generator != null) {
                            generator.invoke(sky, state)
                        } else {
                            checkedOutEpoch = scratchEpoch.get()
                            val existing = scratchHolder.getAndSet(null)
                            val scratch = if (existing != null && existing.size == sizeForBuild && !existing.level0Only) {
                                existing
                            } else {
                                DynamicCubemap.Scratch(size = sizeForBuild, level0Only = false)
                            }
                            workerScratch = scratch
                            DynamicCubemap.generate(sky, state, scratch, lookupGeneration)
                        }
                        if (shutdownCalled || generation.get() != gen) return@execute
                        GlesCubemapPacker.packR11G11B10F(cubemap)
                    } catch (_: Exception) {
                        if (generation.get() == gen && requestedFingerprint == fingerprint) {
                            requestedFingerprint = null
                        }
                        return@execute
                    } finally {
                        if (workerScratch != null && !shutdownCalled && scratchEpoch.get() == checkedOutEpoch) {
                            val _ = scratchHolder.compareAndSet(null, workerScratch)
                        }
                    }
                    if (shutdownCalled || generation.get() != gen) return@execute
                    val ready = ReadySkyCubemap(generation = gen, fingerprint = fingerprint, packed = packed)
                    pending.set(ready)
                    // Re-check generation after publishing to eliminate any race with invalidate()/shutdown().
                    if (shutdownCalled || generation.get() != gen) {
                        val _ = pending.compareAndSet(ready, null)
                    }
                } finally {
                    onTaskFinished()
                }
            }
            return true
        } catch (_: Exception) {
            onTaskFinished()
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

    /** Clears [installedFingerprint] so the next sync triggers a rebuild (e.g. after tier upgrade). */
    fun clearInstalledFingerprint() {
        installedFingerprint = null
    }

    /** Clears [requestedFingerprint] if an upload failed so the next sync can retry. */
    fun clearRequestedOnFailure(fingerprint: Long) {
        if (requestedFingerprint == fingerprint) {
            requestedFingerprint = null
        }
    }

    /**
     * Releases any retained [DynamicCubemap.Scratch] without racing an active worker task;
     * any in-flight worker checks out its scratch under the prior epoch and will not re-store it.
     */
    fun releaseScratch() {
        val _ = scratchEpoch.incrementAndGet()
        scratchHolder.set(null)
    }

    /**
     * Cancels pending dynamic cubemap builds and releases retained worker scratch arrays while
     * preserving [installedFingerprint] (used by non-aggressive memory trim and tier updates).
     */
    fun cancelPendingAndReleaseScratch() {
        val _ = generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        releaseScratch()
    }

    /** Updates the target base cubemap resolution for subsequent builds and drops mismatched scratch. */
    fun setCubemapSize(size: Int) {
        val _ = DynamicCubemap.levelsFor(size)
        if (targetCubemapSize != size) {
            targetCubemapSize = size
            releaseScratch()
        }
    }

    /**
     * Invalidates any in-flight or pending background builds, cancels pending un-installed
     * bootstrap, clears retained scratch arrays, and resets fingerprints.
     */
    fun invalidate() {
        val _ = generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        installedFingerprint = null
        if (!bootstrapInstalled) {
            val _ = bootstrapGeneration.incrementAndGet()
            pendingBootstrap.set(null)
            bootstrapRequested = false
        }
        releaseScratch()
    }

    /**
     * Shuts down the owned lazy worker thread if idle (or marks it to shut down as soon as the
     * active task completes), while allowing subsequent requests to lazily respawn it.
     */
    fun shutdownIfIdle() {
        if (!ownsExecutor || externalExecutor != null) return
        synchronized(executorLock) {
            val exec = ownedExecutor ?: return
            if (activeTasks.get() == 0) {
                ownedExecutor = null
                shutdownWhenIdle = false
                val _ = exec.shutdownNow()
            } else {
                shutdownWhenIdle = true
            }
        }
    }

    /** Permanently stops the background worker and drops all pending state on teardown or context loss. */
    fun shutdown() {
        shutdownCalled = true
        val _ = generation.incrementAndGet()
        val _ = bootstrapGeneration.incrementAndGet()
        pending.set(null)
        pendingBootstrap.set(null)
        requestedFingerprint = null
        installedFingerprint = null
        bootstrapRequested = false
        bootstrapInstalled = false
        releaseScratch()
        if (ownsExecutor) {
            synchronized(executorLock) {
                shutdownWhenIdle = false
                val exec = ownedExecutor ?: externalExecutor
                ownedExecutor = null
                if (exec != null) {
                    val _ = exec.shutdownNow()
                }
            }
        }
    }

    private fun acquireExecutorForTask(): ExecutorService? {
        if (externalExecutor != null) {
            if (shutdownCalled) return null
            val _ = activeTasks.incrementAndGet()
            return externalExecutor
        }
        synchronized(executorLock) {
            if (shutdownCalled) return null
            shutdownWhenIdle = false
            val exec = ownedExecutor ?: executorFactory().also { ownedExecutor = it }
            val _ = activeTasks.incrementAndGet()
            return exec
        }
    }

    private fun onTaskFinished() {
        val remaining = activeTasks.decrementAndGet()
        if (remaining == 0 && ownsExecutor && externalExecutor == null) {
            synchronized(executorLock) {
                if (shutdownWhenIdle && activeTasks.get() == 0) {
                    val exec = ownedExecutor
                    ownedExecutor = null
                    shutdownWhenIdle = false
                    if (exec != null) {
                        val _ = exec.shutdownNow()
                    }
                }
            }
        }
    }

    internal companion object {
        val DEFAULT_EXECUTOR_FACTORY: () -> ExecutorService = {
            Executors.newSingleThreadExecutor { r ->
                Thread(r, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
            }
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
 * OpenGL ES 3.0 Sky IBL manager: owns the GGX-prefiltered sky `GL_TEXTURE_CUBE_MAP`
 * (dynamic EEP sky + static neutral fallback), the 128x128 2D split-sum BRDF LUT, and the
 * 9-band L2 spherical harmonics diffuse irradiance coefficients.
 *
 * Strictly uses core OpenGL ES 3.0 APIs (`GL_R11F_G11F_B10F` + `GL_RG16F`, with automatic
 * `GL_RGBA8` fallback on drivers that reject half-float uploads). Startup creates only
 * lightweight 1x1 `GL_RGBA8` placeholder textures and spawns zero worker threads until sky IBL
 * is actively enabled, offloading both one-time bootstrap (BRDF LUT + neutral cubemap) and
 * dynamic cubemap prefiltering off the GL render thread while reusing process-cached packed
 * BRDF LUT buffers across EGL context losses.
 */
class GlesSkyIblManager internal constructor(
    workerExecutor: ExecutorService? = null,
    cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val glOps: GlesSkyIblGlOps = AndroidGlesSkyIblGlOps,
    dynamicGenerator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
    bootstrapGenerator: (() -> GlesSkyIblWorker.ReadyBootstrap)? = null,
    executorFactory: () -> ExecutorService = GlesSkyIblWorker.DEFAULT_EXECUTOR_FACTORY,
    internal val staticIblCache: GlesStaticIblCache? = null,
) {
    constructor(
        workerExecutor: ExecutorService? = null,
        cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    ) : this(
        workerExecutor = workerExecutor,
        cubemapSize = cubemapSize,
        glOps = AndroidGlesSkyIblGlOps,
        dynamicGenerator = null,
        bootstrapGenerator = null,
        executorFactory = GlesSkyIblWorker.DEFAULT_EXECUTOR_FACTORY,
        staticIblCache = sharedStaticIblCache,
    )

    private val worker = GlesSkyIblWorker(
        executor = workerExecutor,
        ownsExecutor = workerExecutor == null,
        cubemapSize = cubemapSize,
        generator = dynamicGenerator,
        bootstrapGenerator = bootstrapGenerator,
        executorFactory = executorFactory,
    )

    private var targetCubemapSize: Int = cubemapSize
    private var brdfLutTexId: Int = 0
    private var neutralCubemapTexId: Int = 0
    private var dynamicCubemapTexId: Int = 0
    private var brdfLutReady: Boolean = false
    private var neutralCubemapReady: Boolean = false
    private var neutralCubemapLevels: Int = 1
    private var dynamicCubemapSize: Int = 0
    private var dynamicCubemapLevels: Int = 0
    private var dynamicCubemapReady: Boolean = false
    private var dynamicModeEnabled: Boolean = false
    private var glResourcesInitialized: Boolean = false
    private var invalidated: Boolean = false

    private var brdfLutEstimatedBytes: Long = 0L
    private var neutralCubemapEstimatedBytes: Long = 0L
    private var dynamicCubemapEstimatedBytes: Long = 0L

    private var cubemapUseRgba8Fallback: Boolean = false
    private var brdfLutUseRgba8Fallback: Boolean = false

    private val activeDynamicSh: FloatArray = FloatArray(DynamicSH.SH_COEFFS)
    private var activeDynamicIntensity: Float = 0f
    private var hasDynamicSh: Boolean = false

    private var rgba8ScratchBuf: ByteBuffer? = null

    val isReady: Boolean
        get() = brdfLutReady &&
            brdfLutTexId != 0 &&
            ((neutralCubemapReady && neutralCubemapTexId != 0) || (dynamicCubemapReady && dynamicCubemapTexId != 0))

    val isDynamicModeEnabled: Boolean
        get() = dynamicModeEnabled

    val isUsingRgba8CubemapFallback: Boolean
        get() = cubemapUseRgba8Fallback

    val isUsingRgba8BrdfFallback: Boolean
        get() = brdfLutUseRgba8Fallback

    /** Live GPU texture residency across BRDF LUT, neutral cubemap, and dynamic cubemap textures. */
    val estimatedGpuBytes: Long
        get() = brdfLutEstimatedBytes + neutralCubemapEstimatedBytes + dynamicCubemapEstimatedBytes

    internal val activeCubemapSize: Int
        get() = worker.activeCubemapSize

    internal val isBrdfLutReady: Boolean
        get() = brdfLutReady

    internal val isNeutralCubemapReady: Boolean
        get() = neutralCubemapReady

    internal val isDynamicCubemapReady: Boolean
        get() = dynamicCubemapReady

    internal val hasDynamicCubemapTexture: Boolean
        get() = dynamicCubemapTexId != 0

    internal val hasRgba8ScratchBuf: Boolean
        get() = rgba8ScratchBuf != null

    internal val hasRetainedWorkerScratch: Boolean
        get() = worker.hasRetainedScratch

    internal val hasActiveWorkerExecutor: Boolean
        get() = worker.hasActiveExecutor

    /**
     * Initializes static IBL GL resources without blocking the caller thread.
     *
     * When a [GlesStaticIblCache] is supplied and already prepared, its process-cached packed
     * BRDF LUT and neutral cubemap buffers are uploaded immediately on the active GL context.
     * Otherwise, creates lightweight 1x1 `GL_RGBA8` placeholder textures so ES 3.0 shaders always
     * have valid sampler bindings while keeping `uIblParams.x == 0.0` until real BRDF LUT and
     * cubemap textures upload asynchronously.
     */
    fun initGlResources() {
        if (invalidated) return
        glResourcesInitialized = true
        val cache = staticIblCache
        if (cache != null) {
            val prepared = cache.getIfReady()
            if (prepared != null) {
                val _ = uploadStaticResources(prepared)
                return
            }
            val _ = cache.ensureStarted()
        }
        createBrdfLutPlaceholderTexture()
        createNeutralCubemapPlaceholderTexture()
        glOps.activeTexture(GLES20.GL_TEXTURE0)
    }

    /**
     * Syncs the active [EnvSample], `dynamicSkyIbl` flag, and power/governor [allowRebuild] gate.
     *
     * - When [dynamicEnabled] is `false`, tears down dynamic cubemap resources, clears scratch
     *   buffers, invalidates worker state, and shuts down the idle lazy worker thread.
     * - When [dynamicEnabled] is `true` and [allowRebuild] is `false` (e.g. battery saver,
     *   thermal throttling, `CONSERVE` budget, or GPU overload), pauses new background rebuilds
     *   while keeping the last uploaded cubemap bound.
     * - When both are `true`, triggers one-time async bootstrap (BRDF LUT + neutral cubemap) if
     *   not yet uploaded and dispatches dynamic cubemap prefiltering when the sky fingerprint moves.
     */
    fun syncEnvironment(
        sample: EnvSample,
        ambient: FloatArray,
        dynamicEnabled: Boolean,
        allowRebuild: Boolean = true,
    ) {
        if (invalidated) return
        dynamicModeEnabled = dynamicEnabled
        if (!dynamicEnabled) {
            deleteDynamicCubemapTexture()
            rgba8ScratchBuf = null
            worker.invalidate()
            worker.shutdownIfIdle()
            return
        }
        val sh = sample.shIrradiance
        if (sh.size >= DynamicSH.SH_COEFFS) {
            sh.copyInto(activeDynamicSh, destinationOffset = 0, startIndex = 0, endIndex = DynamicSH.SH_COEFFS)
            hasDynamicSh = true
        }
        val intensity = DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance)
        activeDynamicIntensity = intensity
        if (!allowRebuild) {
            return
        }
        if (staticIblCache == null && (!brdfLutReady || !neutralCubemapReady)) {
            val _ = worker.requestBootstrap()
        }
        val fp = DynamicSH.fingerprint(activeDynamicSh, intensity)
        val _ = worker.request(fp, sample.sky, sample.state)
    }

    /**
     * Non-blockingly polls for completed async bootstrap (128x128 BRDF LUT + 32x32 neutral
     * cubemap), [GlesStaticIblCache] preparation, and dynamic sky cubemap results and uploads
     * them on the GL render thread. Returns `true` when any new IBL texture was uploaded.
     */
    fun pollAndUpload(allowDynamicUpload: Boolean = true): Boolean {
        if (invalidated) return false
        var uploadedAny = false
        val cache = staticIblCache
        if (cache != null && glResourcesInitialized && (!brdfLutReady || !neutralCubemapReady)) {
            val prepared = cache.getIfReady()
            if (prepared != null) {
                if (uploadStaticResources(prepared)) {
                    uploadedAny = true
                }
            } else {
                val _ = cache.ensureStarted()
            }
        }
        val readyBootstrap = worker.takeReadyBootstrap()
        if (readyBootstrap != null) {
            if (dynamicModeEnabled) {
                val brdfOk = uploadBrdfLutFromBootstrap(readyBootstrap)
                val neutralOk = uploadNeutralCubemap(readyBootstrap.neutralPacked)
                glOps.activeTexture(GLES20.GL_TEXTURE0)
                if (brdfOk && neutralOk) {
                    worker.markBootstrapInstalled()
                    uploadedAny = true
                } else {
                    worker.clearBootstrapRequestedOnFailure()
                }
            } else {
                worker.clearBootstrapRequestedOnFailure()
            }
        }
        if (!dynamicModeEnabled) {
            val _ = worker.takeReady()
            return uploadedAny
        }
        if (!allowDynamicUpload) {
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
        dynamicCubemapSize = ready.packed.size
        dynamicCubemapLevels = ready.packed.levels
        dynamicCubemapReady = true
        dynamicCubemapEstimatedBytes = cubemapEstimatedBytes(ready.packed.size, ready.packed.levels)
        worker.markInstalled(ready.fingerprint)
        return true
    }

    /**
     * Releases CPU scratch buffers (`rgba8ScratchBuf` and worker `DynamicCubemap.Scratch`) and
     * drops queued worker results on any memory trim. When [aggressive] is `true`, also deletes
     * the dynamic cubemap GL texture and shuts down the idle lazy worker thread while keeping
     * placeholder/neutral textures valid.
     */
    fun trimMemory(aggressive: Boolean) {
        rgba8ScratchBuf = null
        DynamicCubemap.trimMemory(aggressive)
        if (aggressive) {
            deleteDynamicCubemapTexture()
            worker.invalidate()
            worker.shutdownIfIdle()
        } else {
            worker.cancelPendingAndReleaseScratch()
        }
    }

    /**
     * Applies a runtime [DeviceTier] transition on the GL thread: releases CPU scratch buffers,
     * cancels pending worker builds, drops oversized [DynamicCubemap] static lookup tables,
     * updates the target cubemap resolution from [RenderTierPolicy.forTier], deletes the dynamic
     * cubemap texture on tier downgrade, and clears the installed fingerprint so subsequent syncs
     * rebuild at the new resolution.
     */
    fun updateDeviceTier(tier: DeviceTier) {
        val nextSize = RenderTierPolicy.forTier(tier).skyCubemapSize
        val isDowngrade = nextSize < targetCubemapSize || (dynamicCubemapSize > 0 && nextSize < dynamicCubemapSize)
        val sizeChanged = nextSize != targetCubemapSize
        rgba8ScratchBuf = null
        targetCubemapSize = nextSize
        worker.cancelPendingAndReleaseScratch()
        worker.setCubemapSize(nextSize)
        DynamicCubemap.trimForMaxCubemapSize(nextSize)
        if (isDowngrade) {
            deleteDynamicCubemapTexture()
            worker.invalidate()
            if (!dynamicModeEnabled) {
                worker.shutdownIfIdle()
            }
        } else if (sizeChanged) {
            worker.clearInstalledFingerprint()
        }
    }

    /**
     * Binds `uIblEnvMap` (cubemap) on [envMapUnit] and `uBrdfLut` (2D) on [brdfLutUnit],
     * uploads `uIblSh` (9 `vec3`s) and `uIblParams` (`enabled, maxMip, intensity, ambiance`),
     * and restores `GL_TEXTURE0` via [activateTextureUnit].
     *
     * Always assigns `uIblEnvMap` and `uBrdfLut` to their disjoint units with valid bound
     * textures even when `uIblParams.x == 0.0` (before async bootstrap completes).
     */
    fun bindForProgram(
        program: GlesProgram,
        envMapUnit: Int,
        brdfLutUnit: Int,
        ambiance: Float,
        activateTextureUnit: (Int) -> Unit = { unit -> glOps.activeTexture(GLES20.GL_TEXTURE0 + unit) },
    ) {
        bindForLocations(
            paramsLoc = program.uniform("uIblParams"),
            shLoc = program.uniform("uIblSh"),
            envLoc = program.uniform("uIblEnvMap"),
            lutLoc = program.uniform("uBrdfLut"),
            envMapUnit = envMapUnit,
            brdfLutUnit = brdfLutUnit,
            ambiance = ambiance,
            activateTextureUnit = activateTextureUnit,
        )
    }

    internal fun bindForLocations(
        paramsLoc: Int,
        shLoc: Int,
        envLoc: Int,
        lutLoc: Int,
        envMapUnit: Int,
        brdfLutUnit: Int,
        ambiance: Float,
        activateTextureUnit: (Int) -> Unit = { unit -> glOps.activeTexture(GLES20.GL_TEXTURE0 + unit) },
    ) {
        val useDynamic = dynamicModeEnabled && dynamicCubemapReady && dynamicCubemapTexId != 0
        val activeCubemap = if (useDynamic) dynamicCubemapTexId else neutralCubemapTexId
        val activeCubemapReady = if (useDynamic) dynamicCubemapReady else neutralCubemapReady
        val activeLevels = if (useDynamic) dynamicCubemapLevels else neutralCubemapLevels
        val iblActive = brdfLutReady && brdfLutTexId != 0 && activeCubemapReady && activeCubemap != 0

        if (iblActive) {
            val activeSh = if (dynamicModeEnabled && hasDynamicSh) activeDynamicSh else neutralSh
            val activeIntensity = if (dynamicModeEnabled && hasDynamicSh) activeDynamicIntensity else neutralIntensity
            if (shLoc >= 0) {
                glOps.uniform3fv(shLoc, 9, activeSh, 0)
            }
            if (paramsLoc >= 0) {
                val maxMip = (activeLevels - 1).coerceAtLeast(0).toFloat()
                val clampedAmbiance = if (ambiance.isFinite()) ambiance.coerceAtLeast(0f) else 1f
                glOps.uniform4f(paramsLoc, 1f, maxMip, activeIntensity, clampedAmbiance)
            }
        } else if (paramsLoc >= 0) {
            glOps.uniform4f(paramsLoc, 0f, 0f, 0f, 1f)
        }

        if (envLoc >= 0) {
            activateTextureUnit(envMapUnit)
            glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, activeCubemap)
            glOps.uniform1i(envLoc, envMapUnit)
        }
        if (lutLoc >= 0) {
            activateTextureUnit(brdfLutUnit)
            glOps.bindTexture(GLES20.GL_TEXTURE_2D, brdfLutTexId)
            glOps.uniform1i(lutLoc, brdfLutUnit)
        }
        // Always restore GL_TEXTURE0 after binding IBL samplers.
        activateTextureUnit(0)
    }

    /**
     * Binds `uLocalProbeMap` on [localProbeUnit] (default [LIT_LOCAL_PROBE_TEXTURE_UNIT] = 13)
     * and uploads oriented box-projection uniforms (`uLocalProbeCenter`, `uLocalProbeAxisX/Y/Z`,
     * `uLocalProbeHalfExtents`, `uLocalProbeParams`, `uLocalProbeWeight`) matching
     * [LocalBoxProbeBindingLogic.BoxProbeUniforms]. Always binds a valid cubemap fallback when
     * inactive and restores `GL_TEXTURE0` via [activateTextureUnit].
     */
    internal fun bindLocalBoxProbeForProgram(
        program: GlesProgram,
        localProbeTexId: Int,
        uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
        localProbeUnit: Int = LIT_LOCAL_PROBE_TEXTURE_UNIT,
        activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
    ) {
        val weightLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_WEIGHT)
        val mapLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_MAP)
        if (weightLoc < 0 && mapLoc < 0) return

        val useDynamic = dynamicModeEnabled && dynamicCubemapReady && dynamicCubemapTexId != 0
        val fallbackCubemap = if (useDynamic) dynamicCubemapTexId else neutralCubemapTexId
        val active = localProbeTexId != 0 && uniforms != null && uniforms.weight > 1e-4f
        val boundCubemap = if (active) localProbeTexId else fallbackCubemap

        if (mapLoc >= 0 && boundCubemap != 0) {
            activateTextureUnit(localProbeUnit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, boundCubemap)
            GLES20.glUniform1i(mapLoc, localProbeUnit)
        }
        if (active) {
            if (weightLoc >= 0) GLES20.glUniform1f(weightLoc, uniforms.weight)
            val centerLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_CENTER)
            if (centerLoc >= 0) {
                GLES20.glUniform3f(centerLoc, uniforms.center.x, uniforms.center.y, uniforms.center.z)
            }
            val axisXLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_AXIS_X)
            if (axisXLoc >= 0) {
                GLES20.glUniform3f(axisXLoc, uniforms.axisX.x, uniforms.axisX.y, uniforms.axisX.z)
            }
            val axisYLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_AXIS_Y)
            if (axisYLoc >= 0) {
                GLES20.glUniform3f(axisYLoc, uniforms.axisY.x, uniforms.axisY.y, uniforms.axisY.z)
            }
            val axisZLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_AXIS_Z)
            if (axisZLoc >= 0) {
                GLES20.glUniform3f(axisZLoc, uniforms.axisZ.x, uniforms.axisZ.y, uniforms.axisZ.z)
            }
            val halfExtLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_HALF_EXTENTS)
            if (halfExtLoc >= 0) {
                GLES20.glUniform3f(halfExtLoc, uniforms.halfExtents.x, uniforms.halfExtents.y, uniforms.halfExtents.z)
            }
            val paramsLoc = program.uniform(LocalBoxProbeBindingLogic.PARAM_PARAMS)
            if (paramsLoc >= 0) {
                GLES20.glUniform4f(
                    paramsLoc,
                    uniforms.maxMipLevel,
                    uniforms.iblIntensity,
                    if (uniforms.isSphere) 1f else 0f,
                    0f,
                )
            }
        } else if (weightLoc >= 0) {
            GLES20.glUniform1f(weightLoc, 0f)
        }
        activateTextureUnit(0)
    }

    /** Drops GL handles without calling `glDeleteTextures` and stops the background worker. */
    fun handleContextLost() {
        invalidated = true
        glResourcesInitialized = false
        brdfLutTexId = 0
        neutralCubemapTexId = 0
        dynamicCubemapTexId = 0
        brdfLutReady = false
        neutralCubemapReady = false
        neutralCubemapLevels = 1
        dynamicCubemapSize = 0
        dynamicCubemapLevels = 0
        dynamicCubemapReady = false
        brdfLutEstimatedBytes = 0L
        neutralCubemapEstimatedBytes = 0L
        dynamicCubemapEstimatedBytes = 0L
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
        brdfLutReady = false
        neutralCubemapReady = false
        neutralCubemapLevels = 1
        dynamicCubemapSize = 0
        dynamicCubemapLevels = 0
        dynamicCubemapReady = false
        brdfLutEstimatedBytes = 0L
        neutralCubemapEstimatedBytes = 0L
        dynamicCubemapEstimatedBytes = 0L
        rgba8ScratchBuf = null
        worker.shutdown()
    }

    private fun deleteDynamicCubemapTexture() {
        if (dynamicCubemapTexId != 0) {
            glOps.deleteTextures(1, intArrayOf(dynamicCubemapTexId))
            dynamicCubemapTexId = 0
        }
        dynamicCubemapSize = 0
        dynamicCubemapLevels = 0
        dynamicCubemapReady = false
        dynamicCubemapEstimatedBytes = 0L
    }

    private fun uploadStaticResources(prepared: PreparedStaticIblAssets): Boolean {
        var uploadedAny = false
        if (!brdfLutReady) {
            if (uploadBrdfLut(
                    brdfSize = GlesBrdfLutGenerator.LUT_SIZE,
                    rg16fBufferProvider = prepared::rg16fBrdfBufferView,
                    rgba8BufferProvider = prepared::rgba8BrdfBufferView,
                )
            ) {
                uploadedAny = true
            }
        }
        if (!neutralCubemapReady) {
            if (uploadNeutralCubemap(prepared.neutralCubemap)) {
                uploadedAny = true
            }
        }
        if (uploadedAny) {
            glOps.activeTexture(GLES20.GL_TEXTURE0)
        }
        return uploadedAny
    }

    private fun createBrdfLutPlaceholderTexture() {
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
        val pixel = placeholderPixelBuffer()
        glOps.texImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            1,
            1,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            pixel,
        )
        val uploaded = glOps.getError() == GLES20.GL_NO_ERROR
        drainGlErrors()
        glOps.bindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (uploaded) {
            brdfLutTexId = texId
            brdfLutReady = false
            brdfLutEstimatedBytes = PLACEHOLDER_2D_BYTES
        } else {
            glOps.deleteTextures(1, intArrayOf(texId))
        }
    }

    private fun createNeutralCubemapPlaceholderTexture() {
        val texId = glOps.genTexture()
        if (texId == 0) return

        glOps.activeTexture(GLES20.GL_TEXTURE0)
        glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, texId)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        glOps.texParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, 0)
        glOps.pixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)

        drainGlErrors()
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            val pixel = placeholderPixelBuffer()
            glOps.texImage2D(
                GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                0,
                GLES30.GL_RGBA8,
                1,
                1,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                pixel,
            )
        }
        val uploaded = glOps.getError() == GLES20.GL_NO_ERROR
        drainGlErrors()
        glOps.bindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        if (uploaded) {
            neutralCubemapTexId = texId
            neutralCubemapReady = false
            neutralCubemapLevels = 1
            neutralCubemapEstimatedBytes = PLACEHOLDER_CUBEMAP_BYTES
        } else {
            glOps.deleteTextures(1, intArrayOf(texId))
        }
    }

    private fun uploadBrdfLutFromBootstrap(bootstrap: GlesSkyIblWorker.ReadyBootstrap): Boolean = uploadBrdfLut(
        brdfSize = bootstrap.brdfSize,
        rg16fBufferProvider = { bootstrap.brdfRg16fBuffer.duplicate().order(ByteOrder.nativeOrder()) },
        rgba8BufferProvider = {
            bootstrap.brdfRgba8BufferProvider?.invoke()
                ?: GlesBrdfLutGenerator.packRgba8Buffer(bootstrap.brdfFloatData)
        },
    )

    private fun uploadBrdfLut(
        brdfSize: Int,
        rg16fBufferProvider: () -> ByteBuffer,
        rgba8BufferProvider: () -> ByteBuffer,
    ): Boolean {
        if (brdfLutTexId == 0) {
            brdfLutTexId = glOps.genTexture()
        }
        val texId = brdfLutTexId
        if (texId == 0) return false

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
            val rg16fBuf = rg16fBufferProvider()
            glOps.texImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RG16F,
                brdfSize,
                brdfSize,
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
            val rgba8Buf = rgba8BufferProvider()
            glOps.texImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RGBA8,
                brdfSize,
                brdfSize,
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
            brdfLutReady = true
            brdfLutEstimatedBytes = brdfSize.toLong() * brdfSize.toLong() * 4L
        }
        return uploaded
    }

    private fun uploadNeutralCubemap(neutralPacked: GlesCubemapPacker.PackedCubemap): Boolean {
        if (neutralCubemapTexId == 0) {
            neutralCubemapTexId = glOps.genTexture()
        }
        val texId = neutralCubemapTexId
        if (texId == 0) return false

        val uploaded = uploadCubemapToHandle(texId, neutralPacked)
        if (uploaded) {
            neutralCubemapReady = true
            neutralCubemapLevels = neutralPacked.levels
            neutralCubemapEstimatedBytes = cubemapEstimatedBytes(
                neutralPacked.size,
                neutralPacked.levels,
            )
        }
        return uploaded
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
        // 8: occlusion sampler2D; 12: glTF specular sampler2D. IBL env is a samplerCube,
        // so it must not share unit 8 (GLSL ES forbids two active sampler types on one
        // unit; strict ES 3.0 drivers may fail the draw). Sky IBL takes 10/11, local box
        // probe cubemap takes 13, and planar mirror 2D reflection takes 14, all within
        // the ES 3.0 minimum of 16 fragment texture units.
        const val LIT_IBL_ENV_TEXTURE_UNIT: Int = 10
        const val LIT_BRDF_LUT_TEXTURE_UNIT: Int = 11
        const val LIT_LOCAL_PROBE_TEXTURE_UNIT: Int = 13
        const val LIT_PLANAR_MIRROR_TEXTURE_UNIT: Int = 14
        const val TERRAIN_IBL_ENV_TEXTURE_UNIT: Int = 9
        const val TERRAIN_BRDF_LUT_TEXTURE_UNIT: Int = 10

        /** Static neutral cubemap resolution (32x32, 6 mips) for fast startup and `dynamicSkyIbl = false`. */
        internal const val NEUTRAL_CUBEMAP_SIZE: Int = 32

        internal const val PLACEHOLDER_2D_BYTES: Long = 4L
        internal const val PLACEHOLDER_CUBEMAP_BYTES: Long = 6L * 4L

        private val placeholderRgba8Bytes: ByteBuffer = ByteBuffer.allocateDirect(4)
            .order(ByteOrder.nativeOrder())
            .apply {
                val _ = put(0.toByte())
                val _ = put(0.toByte())
                val _ = put(0.toByte())
                val _ = put(255.toByte())
                val _ = flip()
            }

        private fun placeholderPixelBuffer(): ByteBuffer = placeholderRgba8Bytes.duplicate().order(ByteOrder.nativeOrder())

        /** Exact live GPU texture bytes for a 6-face cubemap with [levels] mip levels at 4 bytes/texel. */
        internal fun cubemapEstimatedBytes(size: Int, levels: Int): Long {
            if (size <= 0 || levels <= 0) return 0L
            var total = 0L
            for (level in 0 until levels) {
                val edge = (size shr level).coerceAtLeast(1).toLong()
                total += DynamicCubemap.FACE_COUNT.toLong() * edge * edge * 4L
            }
            return total
        }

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

        /** Cached static neutral packed cubemap (computed lazily on the background worker once per process). */
        private val cachedNeutralPackedCubemap: GlesCubemapPacker.PackedCubemap by lazy {
            GlesCubemapPacker.packR11G11B10F(
                DynamicCubemap.generate(neutralSky, neutralState, size = NEUTRAL_CUBEMAP_SIZE),
            )
        }

        internal fun prepareDefaultStaticIblAssets(): PreparedStaticIblAssets {
            val _ = GlesBrdfLutGenerator.cachedRg16fBuffer()
            return PreparedStaticIblAssets(
                rg16fBrdfBufferProvider = GlesBrdfLutGenerator::cachedRg16fBuffer,
                rgba8BrdfBufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
                neutralCubemap = cachedNeutralPackedCubemap,
            )
        }

        /** Process-wide static IBL cache shared across GL contexts and [GlesSkyIblManager] instances. */
        internal val sharedStaticIblCache: GlesStaticIblCache = GlesStaticIblCache()

        internal fun getOrCreateCachedNeutralPackedCubemap(): GlesCubemapPacker.PackedCubemap = cachedNeutralPackedCubemap

        /**
         * Disables sky IBL for [program] by zeroing `uIblParams`, binding texture `0` on
         * [envMapUnit] and [brdfLutUnit], assigning `uIblEnvMap` and `uBrdfLut` to their dedicated
         * units so `samplerCube uIblEnvMap` never collides with `sampler2D` uniforms on unit `0`
         * under strict ES 3.0 drivers, and restoring `GL_TEXTURE0` via [activateTextureUnit].
         */
        internal fun bindDisabledForProgram(
            program: GlesProgram,
            envMapUnit: Int,
            brdfLutUnit: Int,
            activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
            glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
            glUniform1i: (location: Int, value: Int) -> Unit = GLES20::glUniform1i,
            glUniform4f: (location: Int, x: Float, y: Float, z: Float, w: Float) -> Unit = GLES20::glUniform4f,
        ) {
            val paramsLoc = program.uniform("uIblParams")
            if (paramsLoc >= 0) {
                glUniform4f(paramsLoc, 0f, 0f, 0f, 1f)
            }
            val envLoc = program.uniform("uIblEnvMap")
            if (envLoc >= 0) {
                activateTextureUnit(envMapUnit)
                glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
                glUniform1i(envLoc, envMapUnit)
            }
            val lutLoc = program.uniform("uBrdfLut")
            if (lutLoc >= 0) {
                activateTextureUnit(brdfLutUnit)
                glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                glUniform1i(lutLoc, brdfLutUnit)
            }
            // Always restore GL_TEXTURE0 after binding IBL samplers.
            activateTextureUnit(0)
        }

        /** Binds terrain ES 3.0 IBL uniforms/textures or disables IBL if [skyIbl] is null, restoring `GL_TEXTURE0`. */
        internal fun bindTerrainIbl(
            skyIbl: GlesSkyIblManager?,
            program: GlesProgram,
            ambiance: Float,
            activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
            glBindTexture: (target: Int, texture: Int) -> Unit = GLES20::glBindTexture,
            glUniform1i: (location: Int, value: Int) -> Unit = GLES20::glUniform1i,
            glUniform4f: (location: Int, x: Float, y: Float, z: Float, w: Float) -> Unit = GLES20::glUniform4f,
        ) {
            if (skyIbl != null) {
                skyIbl.bindForProgram(
                    program = program,
                    envMapUnit = TERRAIN_IBL_ENV_TEXTURE_UNIT,
                    brdfLutUnit = TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                    ambiance = ambiance,
                    activateTextureUnit = activateTextureUnit,
                )
            } else {
                bindDisabledForProgram(
                    program = program,
                    envMapUnit = TERRAIN_IBL_ENV_TEXTURE_UNIT,
                    brdfLutUnit = TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                    activateTextureUnit = activateTextureUnit,
                    glBindTexture = glBindTexture,
                    glUniform1i = glUniform1i,
                    glUniform4f = glUniform4f,
                )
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

    fun iblDiffuseAmbientSnippet(indent: String): String = indentBlock(
        """
            vec3 legacyAmb = (uIblParams.x > 0.5)
                ? (evalShIrradiance(n) * (uIblParams.z * uIblAmbiance))
                : (uAmbientColor * mix(0.74, 1.14, hemi));
            """,
        indent,
    )

    fun localProbeUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform samplerCube uLocalProbeMap;
            uniform highp vec3 uLocalProbeCenter;
            uniform vec3 uLocalProbeAxisX;
            uniform vec3 uLocalProbeAxisY;
            uniform vec3 uLocalProbeAxisZ;
            uniform vec3 uLocalProbeHalfExtents;
            uniform vec4 uLocalProbeParams;
            uniform float uLocalProbeWeight;
            """,
        indent,
    )

    fun localProbeBoxProjectionSnippet(indent: String): String = indentBlock(
        """
            vec3 sampleLocalProbeRadiance(vec3 reflDir, float sampleRoughness, out float outProbeBlend) {
                outProbeBlend = 0.0;
                if (uLocalProbeWeight > 0.001) {
                    highp vec3 probeRelPos = vWorldPos - uLocalProbeCenter;
                    vec3 probeLocalPos = vec3(
                        dot(probeRelPos, uLocalProbeAxisX),
                        dot(probeRelPos, uLocalProbeAxisY),
                        dot(probeRelPos, uLocalProbeAxisZ)
                    );
                    vec3 probeHalfExt = max(uLocalProbeHalfExtents, vec3(0.01));
                    bool probeIsSphere = uLocalProbeParams.z > 0.5;
                    vec3 probeSignedNormPos = probeLocalPos / probeHalfExt;
                    float probeDistNorm = probeIsSphere
                        ? length(probeSignedNormPos)
                        : max(abs(probeSignedNormPos.x), max(abs(probeSignedNormPos.y), abs(probeSignedNormPos.z)));
                    float probeFade = 1.0 - smoothstep(0.85, 1.0, probeDistNorm);
                    float probeBlend = clamp(uLocalProbeWeight * probeFade, 0.0, 1.0);
                    if (probeBlend > 0.001) {
                        vec3 probeLocalR = vec3(
                            dot(reflDir, uLocalProbeAxisX),
                            dot(reflDir, uLocalProbeAxisY),
                            dot(reflDir, uLocalProbeAxisZ)
                        );
                        float probeTHit = 0.0;
                        if (probeIsSphere) {
                            vec3 probeRNorm = probeLocalR / probeHalfExt;
                            float probeA = dot(probeRNorm, probeRNorm);
                            float probeB = dot(probeSignedNormPos, probeRNorm);
                            float probeC = dot(probeSignedNormPos, probeSignedNormPos) - 1.0;
                            float probeDisc = probeB * probeB - probeA * probeC;
                            if (probeA > 1e-6 && probeDisc >= 0.0) {
                                probeTHit = max((-probeB + sqrt(probeDisc)) / probeA, 0.0);
                            }
                        } else {
                            vec3 probeSafeR = vec3(
                                abs(probeLocalR.x) > 1e-4 ? probeLocalR.x : (probeLocalR.x >= 0.0 ? 1e-4 : -1e-4),
                                abs(probeLocalR.y) > 1e-4 ? probeLocalR.y : (probeLocalR.y >= 0.0 ? 1e-4 : -1e-4),
                                abs(probeLocalR.z) > 1e-4 ? probeLocalR.z : (probeLocalR.z >= 0.0 ? 1e-4 : -1e-4)
                            );
                            vec3 probeTMax = (probeHalfExt - probeLocalPos) / probeSafeR;
                            vec3 probeTMin = (-probeHalfExt - probeLocalPos) / probeSafeR;
                            vec3 probeTLargest = max(probeTMax, probeTMin);
                            probeTHit = max(min(min(probeTLargest.x, probeTLargest.y), probeTLargest.z), 0.0);
                        }
                        highp vec3 probeHitOffset = probeRelPos + reflDir * probeTHit;
                        highp float probeHitLenSq = dot(probeHitOffset, probeHitOffset);
                        vec3 probeSampleDir = (probeHitLenSq > 1e-8)
                            ? (probeHitOffset * inversesqrt(probeHitLenSq))
                            : reflDir;
                        float probeLod = sampleRoughness * max(uLocalProbeParams.x, 0.0);
                        vec3 probeRadiance = textureLod(uLocalProbeMap, probeSampleDir, probeLod).rgb;
                        float probeIntensity = max(uLocalProbeParams.y, 0.0);
                        outProbeBlend = probeBlend;
                        return probeRadiance * probeIntensity;
                    }
                }
                return vec3(0.0);
            }
            """,
        indent,
    )

    fun planarMirrorRadianceHelperSnippet(indent: String): String = indentBlock(
        """
            vec3 samplePlanarMirrorRadiance(highp vec2 mirrorUv, float sampleRoughness, float mirrorStrength) {
                float mirrorLod = sampleRoughness * max(uMirrorParams.z, 0.0);
                return textureLod(uMirrorMap, mirrorUv, mirrorLod).rgb * mirrorStrength;
            }
            """,
        indent,
    )

    fun planarMirrorUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform sampler2D uMirrorMap;
            uniform highp mat4 uMirrorViewProj;
            uniform vec4 uMirrorParams;
            """,
        indent,
    )

    private fun planarMirrorSampleBlockSnippet(
        indent: String,
        body: String,
    ): String = indentBlock(
        """
            if (uMirrorParams.x > 0.5) {
                highp vec4 mirrorClip = uMirrorViewProj * vec4(vWorldPos, 1.0);
                if (mirrorClip.w > 0.0) {
                    highp vec2 mirrorBaseUv = (mirrorClip.xy / mirrorClip.w) * 0.5 + vec2(0.5);
                    if (mirrorBaseUv.x >= 0.0 && mirrorBaseUv.x <= 1.0 && mirrorBaseUv.y >= 0.0 && mirrorBaseUv.y <= 1.0) {
                        highp vec3 mirrorRowX = vec3(uMirrorViewProj[0].x, uMirrorViewProj[1].x, uMirrorViewProj[2].x);
                        highp vec3 mirrorRowY = vec3(uMirrorViewProj[0].y, uMirrorViewProj[1].y, uMirrorViewProj[2].y);
                        vec3 mirrorAxisX = mirrorRowX / max(length(mirrorRowX), 1e-4);
                        vec3 mirrorAxisY = mirrorRowY / max(length(mirrorRowY), 1e-4);
                        vec3 worldNormalDelta = n - geomN;
                        vec2 mirrorNormalOffset = clamp(vec2(dot(worldNormalDelta, mirrorAxisX), dot(worldNormalDelta, mirrorAxisY)) * 0.04, vec2(-0.04), vec2(0.04));
                        highp vec2 mirrorUv = clamp(mirrorBaseUv + mirrorNormalOffset, vec2(0.002), vec2(0.998));
                        float edgeDist = min(min(mirrorBaseUv.x, 1.0 - mirrorBaseUv.x), min(mirrorBaseUv.y, 1.0 - mirrorBaseUv.y));
                        float edgeFade = smoothstep(0.0, 0.06, edgeDist);
                        float mirrorStrength = clamp(uMirrorParams.y, 0.0, 2.0);
                        float mirrorBlend = clamp(mirrorStrength, 0.0, 1.0) * edgeFade;
${indentBlock(body, "                        ")}
                    }
                }
            }
            """,
        indent,
    )

    fun planarMirrorCompositeSnippet(indent: String): String = indentBlock(
        """
            highp vec2 envMirrorBaseUv = vec2(0.0);
            float envMirrorStrength = 0.0;
            float envMirrorBlend = 0.0;
            ${planarMirrorSampleBlockSnippet(
            indent = "            ",
            body = """
                envMirrorBaseUv = clamp(mirrorBaseUv, vec2(0.002), vec2(0.998));
                envMirrorStrength = mirrorStrength;
                envMirrorBlend = mirrorBlend;
                float mirrorLod = roughness * max(uMirrorParams.z, 0.0);
                vec3 mirrorRefl = textureLod(uMirrorMap, mirrorUv, mirrorLod).rgb;
                vec3 mirrorSpec = mirrorRefl * (F0 * brdf.x + brdf.y) * mirrorStrength * ao;
                envSpec = mix(envSpec, mirrorSpec, mirrorBlend);
                """,
        ).trimStart()}
            """,
        indent,
    )

    fun legacyPlanarMirrorCompositeSnippet(indent: String): String = planarMirrorSampleBlockSnippet(
        indent = indent,
        body = """
            vec3 mirrorRefl = textureLod(uMirrorMap, mirrorUv, 0.0).rgb;
            shaded = mix(shaded, mirrorRefl * base.rgb * mirrorStrength, mirrorBlend);
            """,
    )
}
