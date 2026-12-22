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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM generator and packer for the 128x128 2D GGX split-sum BRDF integration LUT
 * (`(scale, bias)` such that specular IBL = `prefiltered * (F0 * scale + bias)`).
 *
 * Cached once per process in linear float precision so EGL context recreation re-uploads
 * immediately without recomputing importance samples.
 */
internal object GlesBrdfLutGenerator {
    const val LUT_SIZE: Int = 128
    const val SAMPLE_COUNT: Int = 64

    /** Cached linear float `(scale, bias)` pairs (`LUT_SIZE * LUT_SIZE * 2` floats). */
    val lutFloats: FloatArray by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        generateFloats(LUT_SIZE, SAMPLE_COUNT)
    }

    /** Generates a [size]x[size] split-sum BRDF LUT as interleaved `(scale, bias)` floats in `[0, 1]`. */
    fun generateFloats(
        size: Int = LUT_SIZE,
        sampleCount: Int = SAMPLE_COUNT,
    ): FloatArray {
        require(size >= 1) { "BRDF LUT size must be >= 1, got $size" }
        require(sampleCount >= 1) { "sampleCount must be >= 1, got $sampleCount" }
        val out = FloatArray(size * size * 2)
        val invSize = 1.0 / size.toDouble()
        var idx = 0
        for (y in 0 until size) {
            val roughness = ((y + 0.5) * invSize).coerceIn(1e-3, 1.0)
            for (x in 0 until size) {
                val nDotV = ((x + 0.5) * invSize).coerceIn(1e-3, 1.0)
                val pair = integrateBrdf(nDotV, roughness, sampleCount)
                out[idx++] = pair.first
                out[idx++] = pair.second
            }
        }
        return out
    }

    /**
     * Evaluates the Karis split-sum GGX BRDF integral at ([nDotV], [roughness]) using
     * [sampleCount] Hammersley low-discrepancy samples and IBL Smith-Schlick-GGX geometry.
     */
    fun integrateBrdf(
        nDotV: Double,
        roughness: Double,
        sampleCount: Int = SAMPLE_COUNT,
    ): Pair<Float, Float> {
        val clampedNdotV = nDotV.coerceIn(1e-4, 1.0)
        val clampedRoughness = roughness.coerceIn(1e-3, 1.0)
        val vx = sqrt(max(0.0, 1.0 - clampedNdotV * clampedNdotV))
        val vz = clampedNdotV
        val a = clampedRoughness * clampedRoughness
        val a2 = a * a
        val k = (clampedRoughness * clampedRoughness) * 0.5
        val oneMinusK = 1.0 - k
        val g1V = clampedNdotV / (clampedNdotV * oneMinusK + k)

        var scaleSum = 0.0
        var biasSum = 0.0
        val invSamples = 1.0 / sampleCount.toDouble()
        for (i in 0 until sampleCount) {
            val u1 = (i + 0.5) * invSamples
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
                val clampedVdotH = max(vDotH, 0.0)
                val g1L = nDotL / (nDotL * oneMinusK + k)
                val g = g1V * g1L
                val gVis = (g * clampedVdotH) / (nDotH * clampedNdotV)
                val omv = 1.0 - clampedVdotH
                val omv2 = omv * omv
                val fc = omv2 * omv2 * omv
                scaleSum += (1.0 - fc) * gVis
                biasSum += fc * gVis
            }
        }
        val scale = (scaleSum * invSamples).toFloat().coerceIn(0f, 1f)
        val bias = (biasSum * invSamples).toFloat().coerceIn(0f, 1f)
        return scale to bias
    }

    /** Packs interleaved `(scale, bias)` floats into a native-order direct buffer of IEEE-754 half-floats (`GL_RG16F`). */
    fun packRg16f(
        floats: FloatArray = lutFloats,
        size: Int = LUT_SIZE,
    ): ByteBuffer {
        val texels = size * size
        require(floats.size >= texels * 2) { "Expected at least ${texels * 2} floats, got ${floats.size}" }
        val buf = ByteBuffer.allocateDirect(texels * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until texels) {
            val scale = floats[i * 2]
            val bias = floats[i * 2 + 1]
            buf.putShort(floatToHalfBits(scale))
            buf.putShort(floatToHalfBits(bias))
        }
        buf.flip()
        return buf
    }

    /** Packs interleaved `(scale, bias)` floats into a `GL_RGBA8` fallback buffer (`R=scale, G=bias, B=0, A=255`). */
    fun packRgba8(
        floats: FloatArray = lutFloats,
        size: Int = LUT_SIZE,
    ): ByteBuffer {
        val texels = size * size
        require(floats.size >= texels * 2) { "Expected at least ${texels * 2} floats, got ${floats.size}" }
        val buf = ByteBuffer.allocateDirect(texels * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until texels) {
            val r = (floats[i * 2].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = (floats[i * 2 + 1].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            buf.put(r.toByte())
            buf.put(g.toByte())
            buf.put(0.toByte())
            buf.put(255.toByte())
        }
        buf.flip()
        return buf
    }

    /** Converts a finite non-negative Float in `[0, 65504]` to IEEE-754 binary16 bits (`GL_HALF_FLOAT`). */
    fun floatToHalfBits(value: Float): Short {
        if (!value.isFinite()) return if (value.isNaN()) 0x7E00.toShort() else 0x7C00.toShort()
        val fbits = value.toRawBits()
        val sign = (fbits ushr 16) and 0x8000
        var exp = ((fbits ushr 23) and 0xFF) - 127
        val mant = fbits and 0x7FFFFF
        if (exp > 15) {
            // Clamp to max finite half (65504.0).
            return (sign or 0x7BFF).toShort()
        }
        if (exp <= -15) {
            if (exp < -24) return sign.toShort()
            // Subnormal half-float.
            val fullMant = mant or 0x800000
            val shift = -exp - 1
            val rounded = (fullMant + (1 shl (shift - 1))) ushr shift
            return (sign or (rounded and 0x3FF)).toShort()
        }
        val halfExp = exp + 15
        var halfMant = (mant + 0x1000) ushr 13
        var finalExp = halfExp
        if (halfMant >= 0x400) {
            halfMant = 0
            finalExp++
            if (finalExp >= 31) return (sign or 0x7BFF).toShort()
        }
        return (sign or (finalExp shl 10) or (halfMant and 0x3FF)).toShort()
    }

    /** Decodes IEEE-754 binary16 bits back to Float (for unit test verification). */
    fun halfBitsToFloat(bits: Short): Float {
        val h = bits.toInt() and 0xFFFF
        val sign = if ((h and 0x8000) != 0) -1f else 1f
        val exp = (h ushr 10) and 0x1F
        val mant = h and 0x3FF
        return when (exp) {
            0 -> sign * (mant.toFloat() / 1024f) * (1f / 16384f)
            31 -> if (mant == 0) sign * Float.POSITIVE_INFINITY else Float.NaN
            else -> sign * (1f + mant.toFloat() / 1024f) * 2.0.pow(exp - 15).toFloat()
        }
    }

    private fun radicalInverseVdC(index: Int): Double {
        var bits = index
        bits = (bits shl 16) or (bits ushr 16)
        bits = ((bits and 0x55555555) shl 1) or ((bits ushr 1) and 0x55555555)
        bits = ((bits and 0x33333333) shl 2) or ((bits ushr 2) and 0x33333333)
        bits = ((bits and 0x0F0F0F0F) shl 4) or ((bits ushr 4) and 0x0F0F0F0F)
        bits = ((bits and 0x00FF00FF) shl 8) or ((bits ushr 8) and 0x00FF00FF)
        return (bits.toLong() and 0xFFFFFFFFL).toDouble() * 2.3283064365386963e-10
    }
}

/**
 * Pure-JVM packing and neutral-sky fallback utilities for OpenGL ES 3.0 sky IBL cubemaps.
 */
internal object GlesSkyCubemapPacker {
    const val NEUTRAL_CUBEMAP_SIZE: Int = 16
    const val NEUTRAL_INTENSITY: Float = 1.0f

    /** Neutral studio/overcast sky used when `dynamicSkyIbl == false` or before the first async cubemap finishes. */
    val neutralSky: Sky = Env.normalizeSky(
        mapOf(
            "blue_density" to listOf(0.55, 0.57, 0.60),
            "blue_horizon" to listOf(0.62, 0.63, 0.65),
            "sunlight_color" to listOf(0.0, 0.0, 0.0),
            "moon_brightness" to 0.0,
        ),
    )

    val neutralSkyState: SkyState = Env.skyState(
        sky = neutralSky,
        sun = doubleArrayOf(0.0, 0.0, -1.0),
        moon = doubleArrayOf(0.0, 0.0, -1.0),
    )

    /** Precomputed 27-float L2 SH matching [neutralSky] / [neutralSkyState]. */
    val neutralSh: FloatArray by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DynamicSH.computeSH(neutralSky, neutralSkyState)
    }

    /** Packed per-level, per-face `R11F_G11F_B10F` cubemap ready for GLES 3.0 upload. */
    class PackedCubemap(
        val size: Int,
        val levels: Int,
        /** `facesR11G11B10[level][face]`: native-order direct ByteBuffer of `R11F_G11F_B10F` words. */
        val facesR11G11B10: Array<Array<ByteBuffer>>,
    ) {
        val maxMip: Float get() = (levels - 1).coerceAtLeast(0).toFloat()

        fun levelSize(level: Int): Int = (size shr level).coerceAtLeast(1)
    }

    /** Packs all 6 faces across all mip levels of [cubemap] into `R11F_G11F_B10F` native-order buffers. */
    fun packCubemap(cubemap: DynamicCubemap.Cubemap): PackedCubemap {
        val faces = Array(cubemap.levels) { level ->
            Array(DynamicCubemap.FACE_COUNT) { face ->
                cubemap.faceBuffer(level, face)
            }
        }
        return PackedCubemap(size = cubemap.size, levels = cubemap.levels, facesR11G11B10 = faces)
    }

    /** Generates and caches the static neutral 16x16 5-mip cubemap. */
    val neutralCubemap: PackedCubemap by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        packCubemap(DynamicCubemap.generate(neutralSky, neutralSkyState, size = NEUTRAL_CUBEMAP_SIZE))
    }

    /**
     * Converts one face of packed `R11F_G11F_B10F` words into linear `GL_RGBA8` bytes
     * (`R, G, B` clamped to `[0, 1]`, `A = 255`) for drivers that reject half-float cubemap uploads.
     */
    fun convertFaceR11G11B10ToRgba8(
        r11g11b10Buffer: ByteBuffer,
        texelCount: Int,
    ): ByteBuffer {
        val src = r11g11b10Buffer.duplicate().order(ByteOrder.nativeOrder())
        src.rewind()
        val dst = ByteBuffer.allocateDirect(texelCount * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until texelCount) {
            val word = src.int
            val rgb = DynamicCubemap.unpackPixel(word)
            val r = (rgb[0].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = (rgb[1].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = (rgb[2].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            dst.put(r.toByte())
            dst.put(g.toByte())
            dst.put(b.toByte())
            dst.put(255.toByte())
        }
        dst.flip()
        return dst
    }
}

/**
 * Pure-JVM generation-gated background worker that runs [DynamicCubemap.generate] off the GL
 * render thread whenever [DynamicSH.fingerprint] changes and drops stale results monotonically.
 */
internal class GlesSkyIblWorker(
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
    },
    private val ownsExecutor: Boolean = true,
    private val cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val generator: ((Sky, SkyState, DynamicCubemap.Scratch) -> DynamicCubemap.Cubemap)? = null,
) {
    class ReadyResult(
        val generation: Long,
        val fingerprint: Long,
        val packed: GlesSkyCubemapPacker.PackedCubemap,
    )

    private val generation = AtomicLong(0L)
    private val pending = AtomicReference<ReadyResult?>(null)
    private val scratchHolder = AtomicReference<DynamicCubemap.Scratch?>(null)

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    @Volatile private var shutdownCalled: Boolean = false

    val currentGeneration: Long get() = generation.get()
    val hasPendingResult: Boolean get() = pending.get() != null

    /**
     * Requests an asynchronous cubemap generation for [fingerprint] if it differs from both the
     * installed and currently requested fingerprints. Returns true when a worker job was submitted.
     */
    fun request(
        fingerprint: Long,
        sky: Sky,
        state: SkyState,
    ): Boolean {
        if (shutdownCalled) return false
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val gen = generation.incrementAndGet()
        requestedFingerprint = fingerprint
        pending.set(null)
        try {
            executor.execute {
                if (generation.get() != gen || shutdownCalled) return@execute
                val scratch = scratchHolder.getAndSet(null)
                    ?.takeIf { it.size == cubemapSize && !it.level0Only }
                    ?: DynamicCubemap.Scratch(size = cubemapSize, level0Only = false)
                try {
                    val cubemap = generator?.invoke(sky, state, scratch)
                        ?: DynamicCubemap.generate(sky, state, scratch)
                    if (generation.get() != gen || shutdownCalled) return@execute
                    val packed = GlesSkyCubemapPacker.packCubemap(cubemap)
                    if (generation.get() != gen || shutdownCalled) return@execute
                    pending.set(ReadyResult(generation = gen, fingerprint = fingerprint, packed = packed))
                } catch (_: Exception) {
                    if (generation.get() == gen && requestedFingerprint == fingerprint) {
                        requestedFingerprint = null
                    }
                } finally {
                    scratchHolder.compareAndSet(null, scratch)
                }
            }
        } catch (_: Exception) {
            if (generation.get() == gen && requestedFingerprint == fingerprint) {
                requestedFingerprint = null
            }
            return false
        }
        return true
    }

    /** Non-blocking poll on the render thread; returns a ready cubemap only if its generation is still current. */
    fun takeReady(): ReadyResult? {
        val candidate = pending.getAndSet(null) ?: return null
        if (candidate.generation != generation.get()) return null
        return candidate
    }

    fun markInstalled(fingerprint: Long) {
        installedFingerprint = fingerprint
        if (requestedFingerprint == fingerprint) {
            requestedFingerprint = null
        }
    }

    /** Bumps generation and drops any in-flight or queued worker result (e.g. `dynamicSkyIbl = false` or context loss). */
    fun invalidate(clearInstalled: Boolean = true) {
        generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        if (clearInstalled) {
            installedFingerprint = null
        }
    }

    fun shutdown() {
        shutdownCalled = true
        invalidate(clearInstalled = true)
        scratchHolder.set(null)
        if (ownsExecutor) {
            executor.shutdownNow()
        }
    }
}

/**
 * Pure-JVM state holder for GLES 3.0 sky IBL SH coefficients, intensity, and `dynamicSkyIbl` mode.
 */
internal class GlesSkyIblState {
    val activeSh: FloatArray = GlesSkyCubemapPacker.neutralSh.copyOf()
    var activeIntensity: Float = GlesSkyCubemapPacker.NEUTRAL_INTENSITY
        private set
    var dynamicEnabled: Boolean = true
        private set
    var lastDynamicFingerprint: Long? = null
        private set

    /**
     * Updates active SH coefficients and intensity for [sample] and [ambient].
     * Returns the dynamic sky fingerprint when [dynamicEnabled] is true (so the caller can
     * schedule an async cubemap build), or `null` when [dynamicEnabled] is false.
     */
    fun sync(
        sample: EnvSample,
        ambient: FloatArray,
        dynamicEnabled: Boolean,
    ): Long? {
        this.dynamicEnabled = dynamicEnabled
        if (!dynamicEnabled) {
            GlesSkyCubemapPacker.neutralSh.copyInto(activeSh)
            activeIntensity = GlesSkyCubemapPacker.NEUTRAL_INTENSITY
            return null
        }
        val sh = sample.shIrradiance
        val count = min(sh.size, DynamicSH.SH_COEFFS)
        sh.copyInto(activeSh, destinationOffset = 0, startIndex = 0, endIndex = count)
        val intensity = DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance)
        activeIntensity = intensity
        val fp = DynamicSH.fingerprint(sh, intensity)
        lastDynamicFingerprint = fp
        return fp
    }

    fun reset() {
        GlesSkyCubemapPacker.neutralSh.copyInto(activeSh)
        activeIntensity = GlesSkyCubemapPacker.NEUTRAL_INTENSITY
        lastDynamicFingerprint = null
    }
}

/**
 * OpenGL ES 3.0 sky IBL manager owning:
 * - The 128x128 2D split-sum BRDF integration LUT (`GL_RG16F` with `GL_RGBA8` fallback),
 * - The static neutral fallback sky cubemap (`GL_R11F_G11F_B10F` with `GL_RGBA8` fallback),
 * - The async GGX-prefiltered dynamic sky cubemap (`64x64`, 7 mips, 6 faces), and
 * - The 9-band L2 SH irradiance uniforms uploaded to `litFragmentShader` and `terrainEs3FragmentShader`.
 */
internal class GlesSkyIblManager(
    workerExecutor: ExecutorService? = null,
) {
    private val worker = GlesSkyIblWorker(
        executor = workerExecutor ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
        },
        ownsExecutor = workerExecutor == null,
    )
    private val state = GlesSkyIblState()

    private var brdfLutTex: Int = 0
    private var neutralCubemapTex: Int = 0
    private var dynamicCubemapTex: Int = 0
    private var dynamicCubemapMaxMip: Float = 0f
    private var hasDynamicCubemap: Boolean = false
    private var useCubemapRgba8Fallback: Boolean = false
    private var useBrdfRgba8Fallback: Boolean = false

    val isReady: Boolean get() = brdfLutTex != 0 && neutralCubemapTex != 0
    val isUsingCubemapRgba8Fallback: Boolean get() = useCubemapRgba8Fallback
    val isUsingBrdfRgba8Fallback: Boolean get() = useBrdfRgba8Fallback

    /** Creates the 128x128 BRDF LUT and neutral fallback cubemap on the active GLES 3.0 context. */
    fun initGpuResources() {
        if (brdfLutTex == 0) {
            brdfLutTex = uploadBrdfLut()
        }
        if (neutralCubemapTex == 0) {
            neutralCubemapTex = createAndUploadCubemap(GlesSkyCubemapPacker.neutralCubemap)
        }
    }

    /**
     * Synchronizes L2 SH coefficients and schedules an async dynamic cubemap rebuild when
     * [dynamicEnabled] is true and [DynamicSH.fingerprint] changes. Disabling [dynamicEnabled]
     * immediately pauses/invalidates worker builds and switches active bindings to neutral.
     */
    fun syncEnvironment(
        sample: EnvSample,
        ambient: FloatArray,
        dynamicEnabled: Boolean,
    ) {
        val fp = state.sync(sample, ambient, dynamicEnabled)
        if (fp == null) {
            worker.invalidate(clearInstalled = false)
            return
        }
        worker.request(fp, sample.sky, sample.state)
    }

    /** Non-blocking render-thread poll that uploads a completed background cubemap into GL. */
    fun pollAndUpload() {
        if (!state.dynamicEnabled || !isReady) return
        val ready = worker.takeReady() ?: return
        if (dynamicCubemapTex == 0) {
            dynamicCubemapTex = createAndUploadCubemap(ready.packed)
        } else {
            uploadCubemapInto(dynamicCubemapTex, ready.packed)
        }
        if (dynamicCubemapTex != 0) {
            dynamicCubemapMaxMip = ready.packed.maxMip
            hasDynamicCubemap = true
            worker.markInstalled(ready.fingerprint)
        }
    }

    /**
     * Uploads L2 SH + IBL scalar uniforms and binds `uIblEnvMap` on [envMapUnit] and `uBrdfLut`
     * on [brdfLutUnit], then restores `GL_TEXTURE0`.
     */
    fun bindToProgram(
        program: GlesProgram,
        envMapUnit: Int,
        brdfLutUnit: Int,
        ambiance: Float,
        activateTextureUnit: (Int) -> Unit = { unit -> GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit) },
    ) {
        val useDynamic = state.dynamicEnabled && hasDynamicCubemap && dynamicCubemapTex != 0
        val cubemapTex = if (useDynamic) dynamicCubemapTex else neutralCubemapTex
        val maxMip = when {
            !isReady || cubemapTex == 0 -> 0f
            useDynamic -> dynamicCubemapMaxMip
            else -> GlesSkyCubemapPacker.neutralCubemap.maxMip
        }

        val shLoc = program.uniform("uIblSh")
        if (shLoc >= 0) {
            GLES20.glUniform3fv(shLoc, 9, state.activeSh, 0)
        }
        val maxMipLoc = program.uniform("uIblMaxMip")
        if (maxMipLoc >= 0) {
            GLES20.glUniform1f(maxMipLoc, maxMip)
        }
        val intensityLoc = program.uniform("uIblIntensity")
        if (intensityLoc >= 0) {
            GLES20.glUniform1f(intensityLoc, state.activeIntensity)
        }
        val ambianceLoc = program.uniform("uIblAmbiance")
        if (ambianceLoc >= 0) {
            val clampedAmbiance = if (ambiance.isFinite()) ambiance.coerceAtLeast(0f) else 1f
            GLES20.glUniform1f(ambianceLoc, clampedAmbiance)
        }

        val envLoc = program.uniform("uIblEnvMap")
        if (envLoc >= 0 && cubemapTex != 0) {
            activateTextureUnit(envMapUnit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, cubemapTex)
            GLES20.glUniform1i(envLoc, envMapUnit)
        }
        val lutLoc = program.uniform("uBrdfLut")
        if (lutLoc >= 0 && brdfLutTex != 0) {
            activateTextureUnit(brdfLutUnit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, brdfLutTex)
            GLES20.glUniform1i(lutLoc, brdfLutUnit)
        }
        // Always restore GL_TEXTURE0 after binding IBL samplers.
        activateTextureUnit(0)
    }

    /** Drops stale GL handles without calling `glDeleteTextures` after `EGL_CONTEXT_LOST`. */
    fun resetAfterContextLoss() {
        worker.invalidate(clearInstalled = true)
        brdfLutTex = 0
        neutralCubemapTex = 0
        dynamicCubemapTex = 0
        dynamicCubemapMaxMip = 0f
        hasDynamicCubemap = false
    }

    /** Tears down GL textures (when [contextValid] is true) and shuts down the background worker. */
    fun destroy(contextValid: Boolean = true) {
        worker.shutdown()
        state.reset()
        if (contextValid) {
            val ids = intArrayOf(brdfLutTex, neutralCubemapTex, dynamicCubemapTex).filter { it != 0 }.toIntArray()
            if (ids.isNotEmpty()) {
                GLES20.glDeleteTextures(ids.size, ids, 0)
            }
        }
        brdfLutTex = 0
        neutralCubemapTex = 0
        dynamicCubemapTex = 0
        dynamicCubemapMaxMip = 0f
        hasDynamicCubemap = false
    }

    private fun drainGlErrors() {
        while (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            // Drain pre-existing GL error state before probing format support.
        }
    }

    private fun uploadBrdfLut(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val size = GlesBrdfLutGenerator.LUT_SIZE
        if (!useBrdfRgba8Fallback) {
            drainGlErrors()
            val rg16fBuf = GlesBrdfLutGenerator.packRg16f(GlesBrdfLutGenerator.lutFloats, size)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RG16F,
                size,
                size,
                0,
                GLES30.GL_RG,
                GLES30.GL_HALF_FLOAT,
                rg16fBuf,
            )
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                useBrdfRgba8Fallback = true
                drainGlErrors()
            }
        }
        if (useBrdfRgba8Fallback) {
            val rgba8Buf = GlesBrdfLutGenerator.packRgba8(GlesBrdfLutGenerator.lutFloats, size)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES30.GL_RGBA8,
                size,
                size,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                rgba8Buf,
            )
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun createAndUploadCubemap(packed: GlesSkyCubemapPacker.PackedCubemap): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        uploadCubemapInto(texId, packed)
        return texId
    }

    private fun uploadCubemapInto(
        texId: Int,
        packed: GlesSkyCubemapPacker.PackedCubemap,
    ) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, (packed.levels - 1).coerceAtLeast(0))

        if (!useCubemapRgba8Fallback) {
            drainGlErrors()
            val s0 = packed.levelSize(0)
            val face0 = packed.facesR11G11B10[0][0].duplicate().order(ByteOrder.nativeOrder())
            face0.rewind()
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
                0,
                GLES30.GL_R11F_G11F_B10F,
                s0,
                s0,
                0,
                GLES20.GL_RGB,
                GLES30.GL_UNSIGNED_INT_10F_11F_11F_REV,
                face0,
            )
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                useCubemapRgba8Fallback = true
                drainGlErrors()
            } else {
                // Upload remaining faces of level 0 and all faces of levels 1..levels-1.
                for (level in 0 until packed.levels) {
                    val s = packed.levelSize(level)
                    val startFace = if (level == 0) 1 else 0
                    for (face in startFace until DynamicCubemap.FACE_COUNT) {
                        val buf = packed.facesR11G11B10[level][face].duplicate().order(ByteOrder.nativeOrder())
                        buf.rewind()
                        GLES20.glTexImage2D(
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
                    }
                }
            }
        }

        if (useCubemapRgba8Fallback) {
            for (level in 0 until packed.levels) {
                val s = packed.levelSize(level)
                val texelCount = s * s
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    val rgba8 = GlesSkyCubemapPacker.convertFaceR11G11B10ToRgba8(
                        packed.facesR11G11B10[level][face],
                        texelCount,
                    )
                    GLES20.glTexImage2D(
                        GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                        level,
                        GLES30.GL_RGBA8,
                        s,
                        s,
                        0,
                        GLES20.GL_RGBA,
                        GLES20.GL_UNSIGNED_BYTE,
                        rgba8,
                    )
                }
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
    }

    companion object {
        const val LIT_ENV_MAP_TEXTURE_UNIT: Int = 8
        const val LIT_BRDF_LUT_TEXTURE_UNIT: Int = 9
        const val TERRAIN_ENV_MAP_TEXTURE_UNIT: Int = 9
        const val TERRAIN_BRDF_LUT_TEXTURE_UNIT: Int = 10

        fun bindTerrainOrReset(
            skyIbl: GlesSkyIblManager?,
            program: GlesProgram,
            iblAmbiance: Float,
        ) {
            if (skyIbl != null) {
                skyIbl.bindToProgram(
                    program = program,
                    envMapUnit = TERRAIN_ENV_MAP_TEXTURE_UNIT,
                    brdfLutUnit = TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                    ambiance = iblAmbiance,
                )
            } else {
                val maxMipLoc = program.uniform("uIblMaxMip")
                if (maxMipLoc >= 0) GLES20.glUniform1f(maxMipLoc, 0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            }
        }
    }
}

/** Shared GLES 3.0 Sky IBL GLSL snippets used by [GlesShaderCatalog]. */
internal object GlesSkyIblShaders {
    const val DECLS: String = """
            uniform mediump samplerCube uIblEnvMap;
            uniform mediump sampler2D uBrdfLut;
            uniform vec3 uIblSh[9];
            uniform float uIblMaxMip;
            uniform float uIblIntensity;
            uniform float uIblAmbiance;
            """

    const val EVAL_DIFFUSE_SH: String = """
            vec3 evalIblDiffuseSh(vec3 n) {
                vec3 irrad = uIblSh[0]
                    + uIblSh[1] * n.y
                    + uIblSh[2] * n.z
                    + uIblSh[3] * n.x
                    + uIblSh[4] * (n.x * n.y)
                    + uIblSh[5] * (n.y * n.z)
                    + uIblSh[6] * (3.0 * n.z * n.z - 1.0)
                    + uIblSh[7] * (n.x * n.z)
                    + uIblSh[8] * (n.x * n.x - n.y * n.y);
                return max(irrad, vec3(0.0));
            }
            """

    const val EVAL_ENV_PBR: String = """
            float iblWeight = uIblIntensity * uIblAmbiance;
            vec3 reflDir = reflect(-viewDir, n);
            vec3 envDiff;
            vec3 envSpec;
            if (uIblMaxMip > 0.0) {
                vec3 shDiffuse = evalIblDiffuseSh(n) * iblWeight;
                envDiff = (vec3(1.0) - Fenv) * (1.0 - metallic) * albedoLin * shDiffuse * ao;
                vec3 prefiltered = textureLod(uIblEnvMap, reflDir, roughness * uIblMaxMip).rgb;
                vec2 brdf = texture(uBrdfLut, vec2(clamp(ndv, 0.0, 1.0), clamp(roughness, 0.0, 1.0))).rg;
                envSpec = prefiltered * (F0 * brdf.x + vec3(brdf.y)) * iblWeight * ao;
            } else {
                envDiff = (vec3(1.0) - Fenv) * (1.0 - metallic) * albedoLin * ambEnv;
                envSpec = vec3(0.0);
            }
            """
}
