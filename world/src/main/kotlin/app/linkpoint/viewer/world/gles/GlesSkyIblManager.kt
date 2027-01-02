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
import java.util.concurrent.ExecutorService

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
    staticIblEnabled: Boolean = true,
) {
    constructor(
        workerExecutor: ExecutorService? = null,
        cubemapSize: Int = DynamicCubemap.BASE_SIZE,
        staticIblEnabled: Boolean = true,
    ) : this(
        workerExecutor = workerExecutor,
        cubemapSize = cubemapSize,
        glOps = AndroidGlesSkyIblGlOps,
        dynamicGenerator = null,
        bootstrapGenerator = null,
        executorFactory = GlesSkyIblWorker.DEFAULT_EXECUTOR_FACTORY,
        staticIblCache = sharedStaticIblCache,
        staticIblEnabled = staticIblEnabled,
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
    private var staticIblEnabled: Boolean = staticIblEnabled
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

    internal val isStaticIblEnabled: Boolean
        get() = staticIblEnabled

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
        if (cache != null && (staticIblEnabled || dynamicModeEnabled)) {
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
     * Syncs the active [EnvSample], `dynamicSkyIbl` flag, power/governor [allowRebuild] gate, and
     * [staticEnabled] flag.
     *
     * - When [dynamicEnabled] is `false`, tears down dynamic cubemap resources, clears scratch
     *   buffers, invalidates worker state, and shuts down the idle lazy worker thread. If
     *   [staticEnabled] is also `false`, replaces full static BRDF LUT and neutral cubemap
     *   textures with 1x1 `GL_RGBA8` placeholders (28 B total).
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
        staticEnabled: Boolean = staticIblEnabled,
    ) {
        if (invalidated) return
        dynamicModeEnabled = dynamicEnabled
        staticIblEnabled = staticEnabled
        if (!dynamicEnabled) {
            deleteDynamicCubemapTexture()
            rgba8ScratchBuf = null
            if (!staticIblEnabled) {
                resetStaticTexturesToPlaceholders()
            }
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
        if (cache != null && glResourcesInitialized && (staticIblEnabled || dynamicModeEnabled) && (!brdfLutReady || !neutralCubemapReady)) {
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
     * the dynamic cubemap GL texture, evicts process-wide static IBL buffers ([staticIblCache],
     * [GlesBrdfLutGenerator], and [cachedNeutralPackedCubemapRef]), and shuts down the idle lazy
     * worker thread while keeping bound placeholder/neutral textures valid.
     */
    fun trimMemory(aggressive: Boolean) {
        rgba8ScratchBuf = null
        DynamicCubemap.trimMemory(aggressive)
        if (aggressive) {
            deleteDynamicCubemapTexture()
            staticIblCache?.clear()
            trimStaticCaches()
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
     * cubemap texture on tier downgrade, replaces full static textures with 1x1 placeholders on
     * [DeviceTier.CONSTRAINED] when dynamic IBL is disabled, and clears the installed fingerprint
     * so subsequent syncs rebuild at the new resolution.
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
        if (tier == DeviceTier.CONSTRAINED && !dynamicModeEnabled) {
            staticIblEnabled = false
            resetStaticTexturesToPlaceholders()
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

    private fun resetStaticTexturesToPlaceholders() {
        if (!glResourcesInitialized || invalidated) return
        var resetAny = false
        if (brdfLutReady || brdfLutEstimatedBytes > PLACEHOLDER_2D_BYTES) {
            if (brdfLutTexId != 0) {
                glOps.deleteTextures(1, intArrayOf(brdfLutTexId))
                brdfLutTexId = 0
            }
            brdfLutReady = false
            brdfLutEstimatedBytes = 0L
            createBrdfLutPlaceholderTexture()
            resetAny = true
        }
        if (neutralCubemapReady || neutralCubemapEstimatedBytes > PLACEHOLDER_CUBEMAP_BYTES) {
            if (neutralCubemapTexId != 0) {
                glOps.deleteTextures(1, intArrayOf(neutralCubemapTexId))
                neutralCubemapTexId = 0
            }
            neutralCubemapReady = false
            neutralCubemapLevels = 1
            neutralCubemapEstimatedBytes = 0L
            createNeutralCubemapPlaceholderTexture()
            resetAny = true
        }
        if (resetAny) {
            worker.resetBootstrap()
            glOps.activeTexture(GLES20.GL_TEXTURE0)
        }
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
        // 8: occlusion sampler2D; 12: glTF specular sampler2D (multiplexed with
        // clearcoat normal maps in extended lit shaders, with specular taking precedence).
        // IBL env is a samplerCube, so it must not share unit 8 (GLSL ES forbids two
        // active sampler types on one unit; strict ES 3.0 drivers may fail the draw).
        // Sky IBL takes 10/11, local box probe cubemap takes 13, and planar mirror 2D
        // reflection takes 14, all within the ES 3.0 minimum of 16 fragment texture units.
        const val LIT_REFRACT_COLOR_TEXTURE_UNIT: Int = 9
        const val LIT_EXT_CLEARCOAT_TEXTURE_UNIT: Int = 9
        const val LIT_IBL_ENV_TEXTURE_UNIT: Int = 10
        const val LIT_BRDF_LUT_TEXTURE_UNIT: Int = 11
        const val LIT_EXT_CLEARCOAT_NORMAL_TEXTURE_UNIT: Int = 12
        const val LIT_LOCAL_PROBE_TEXTURE_UNIT: Int = 13
        const val LIT_PLANAR_MIRROR_TEXTURE_UNIT: Int = 14
        const val LIT_EXT_SHEEN_TEXTURE_UNIT: Int = 14
        const val LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT: Int = 15
        const val LIT_EXT_ANISOTROPY_TEXTURE_UNIT: Int = 15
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
        private val cachedNeutralPackedCubemapLock = Any()

        @Volatile
        private var cachedNeutralPackedCubemapRef: GlesCubemapPacker.PackedCubemap? = null

        internal val hasCachedNeutralPackedCubemap: Boolean
            get() = cachedNeutralPackedCubemapRef != null

        internal fun trimStaticCaches() {
            synchronized(cachedNeutralPackedCubemapLock) {
                cachedNeutralPackedCubemapRef = null
            }
            GlesBrdfLutGenerator.trimMemory()
        }

        internal fun prepareDefaultStaticIblAssets(): PreparedStaticIblAssets {
            val _ = GlesBrdfLutGenerator.cachedRg16fBuffer()
            return PreparedStaticIblAssets(
                rg16fBrdfBufferProvider = GlesBrdfLutGenerator::cachedRg16fBuffer,
                rgba8BrdfBufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
                neutralCubemap = getOrCreateCachedNeutralPackedCubemap(),
            )
        }

        /** Process-wide static IBL cache shared across GL contexts and [GlesSkyIblManager] instances. */
        internal val sharedStaticIblCache: GlesStaticIblCache = GlesStaticIblCache()

        internal fun getOrCreateCachedNeutralPackedCubemap(): GlesCubemapPacker.PackedCubemap = cachedNeutralPackedCubemapRef ?: synchronized(cachedNeutralPackedCubemapLock) {
            cachedNeutralPackedCubemapRef ?: GlesCubemapPacker.packR11G11B10F(
                DynamicCubemap.generate(neutralSky, neutralState, size = NEUTRAL_CUBEMAP_SIZE),
            ).also { cachedNeutralPackedCubemapRef = it }
        }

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
