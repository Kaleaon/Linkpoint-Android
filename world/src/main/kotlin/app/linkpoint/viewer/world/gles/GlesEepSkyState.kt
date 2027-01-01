package app.linkpoint.viewer.world.gles

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.resolveCloudBind
import app.linkpoint.core.env.resolveHaloRainbowBind
import app.linkpoint.core.env.resolveSunMoonBind
import app.linkpoint.viewer.world.EnvironmentFrameAnimationState
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.util.UUID

/** Resolved resident GLES texture metadata for an EEP sky or cloud sampler slot. */
internal data class GlesResolvedSkyTexture(
    val glId: Int,
    val isSrgb: Boolean,
    val isTopDown: Boolean = false,
)

/**
 * Pure-Kotlin EEP sky dome and cloud layer uniform + texture-binding state holder for
 * [GlesEnvironmentPasses].
 *
 * Consumes the full [EnvSample] from `GlesWorldRenderer`, reuses the core [resolveSunMoonBind],
 * [resolveHaloRainbowBind], and [resolveCloudBind] resolvers plus [EnvironmentFrameAnimationState]
 * for continuous cloud scroll accumulation, and enforces absent-until-fetch gating so white
 * placeholder textures never draw celestial discs, optical effects, or cloud layers.
 */
internal class GlesEepSkyState {
    // ---- Shared EEP atmospheric scattering uniforms (materials/include/atmosphere.glsl) ----
    val blueHorizon = FloatArray(3)
    val blueDensity = FloatArray(3)
    val ambient = FloatArray(3)
    val sunlight = FloatArray(3)
    val glow = FloatArray(3)
    val lightNorm = FloatArray(3)
    var hazeHorizon: Float = Env.DEFAULT_SKY.hazeHorizon.toFloat()
        private set
    var hazeDensity: Float = Env.DEFAULT_SKY.hazeDensity.toFloat()
        private set
    var densityMultiplier: Float = Env.DEFAULT_SKY.densityMultiplier.toFloat()
        private set
    var maxY: Float = Env.DEFAULT_SKY.maxY.toFloat()
        private set
    var cloudShadow: Float = Env.DEFAULT_SKY.cloudShadow.toFloat()
        private set
    var sunUp: Float = 1f
        private set
    var sunMoonGlow: Float = 1f
        private set

    // ---- Celestial discs & optical effects (materials/sky.mat) ----
    val sunDir = floatArrayOf(0.4f, 0.3f, 0.85f)
    val moonDir = floatArrayOf(-0.4f, -0.3f, -0.85f)
    var sunScale: Float = Env.DEFAULT_SKY.sunScale.toFloat()
        private set
    var moonScale: Float = Env.DEFAULT_SKY.moonScale.toFloat()
        private set
    var moonBrightness: Float = Env.DEFAULT_SKY.moonBrightness.toFloat()
        private set
    var moonUp: Float = 0f
        private set

    var sunTextureId: UUID? = null
        private set
    var sunTextureGlId: Int = 0
        private set
    private var sunTextureIsSrgb: Boolean = false
    var sunTextureFlipY: Boolean = false
        private set

    var sunTextureNextId: UUID? = null
        private set
    var sunTextureNextGlId: Int = 0
        private set
    private var sunTextureNextIsSrgb: Boolean = false
    var sunTextureNextFlipY: Boolean = false
        private set

    var sunBlend: Float = 0f
        private set
    var useSunTexture: Float = 0f
        private set
    var useSunTextureNext: Float = 0f
        private set

    var moonTextureId: UUID? = null
        private set
    var moonTextureGlId: Int = 0
        private set
    private var moonTextureIsSrgb: Boolean = false
    var moonTextureFlipY: Boolean = false
        private set
    var useMoonTexture: Float = 0f
        private set

    var rainbowTextureId: UUID? = null
        private set
    var rainbowTextureGlId: Int = 0
        private set
    private var rainbowTextureIsSrgb: Boolean = false
    var rainbowTextureFlipY: Boolean = false
        private set
    var useRainbowTexture: Float = 0f
        private set
    var moistureLevel: Float = 0f
        private set
    var dropletRadius: Float = Env.DEFAULT_SKY.dropletRadius.toFloat()
        private set

    var haloTextureId: UUID? = null
        private set
    var haloTextureGlId: Int = 0
        private set
    private var haloTextureIsSrgb: Boolean = false
    var haloTextureFlipY: Boolean = false
        private set
    var useHaloTexture: Float = 0f
        private set
    var iceLevel: Float = 0f
        private set

    // ---- Cloud layer uniforms & noise bindings (materials/clouds.mat) ----
    val cloudColor = FloatArray(3)
    val cloudPosDensity1 = FloatArray(3)
    val cloudPosDensity2 = FloatArray(3)
    var cloudScale: Float = Env.DEFAULT_SKY.cloudScale.toFloat()
        private set
    var cloudVariance: Float = Env.DEFAULT_SKY.cloudVariance.toFloat()
        private set
    var cloudBlendFactor: Float = 0f
        private set

    var cloudNoiseId: UUID? = null
        private set
    var cloudNoiseGlId: Int = 0
        private set
    var cloudNoiseFlipY: Boolean = false
        private set

    var cloudNoiseNextId: UUID? = null
        private set
    var cloudNoiseNextGlId: Int = 0
        private set
    var cloudNoiseNextFlipY: Boolean = false
        private set

    var cloudBindActive: Boolean = false
        private set

    internal val frameAnimationState = EnvironmentFrameAnimationState()
    private var lastFiniteTimeSeconds: Float = Float.NaN

    /** True only when a cloud noise texture is resident and `cloudScale >= 0.001`. */
    val shouldDrawClouds: Boolean
        get() = cloudBindActive && cloudNoiseGlId != 0 && cloudScale >= CLOUD_SCALE_MIN

    init {
        val def = Env.DEFAULT_SKY
        copyVec3(def.blueHorizon, blueHorizon)
        copyVec3(def.blueDensity, blueDensity)
        copyVec3(def.ambient, ambient)
        copyVec3(def.sunlightColor, sunlight)
        copyVec3(def.glow, glow)
        lightNorm[0] = sunDir[0]
        lightNorm[1] = sunDir[1]
        lightNorm[2] = sunDir[2]
        copyVec3(def.cloudColor, cloudColor)
        copyVec3(def.cloudPosDensity1, cloudPosDensity1)
        copyVec3(def.cloudPosDensity2, cloudPosDensity2)
    }

    /**
     * Synchronize all EEP atmosphere, celestial, optical, and cloud uniforms and texture bindings
     * from [sample]. Uses [fetchTexture] to trigger fetches and [peekTexture] to re-check residency
     * after subsequent gets so multi-slot fetches never bind evicted handles.
     */
    fun update(
        sample: EnvSample,
        timeSeconds: Float = Float.NaN,
        fetchTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        peekTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture? = fetchTexture,
        onTouchReleasedTexture: (UUID) -> Unit = {},
        cloudsPaused: Boolean = false,
    ) {
        val sky = sample.sky
        val st = sample.state

        copyVec3(sky.blueHorizon, blueHorizon)
        copyVec3(sky.blueDensity, blueDensity)
        copyVec3(sky.ambient, ambient)
        copyVec3(sky.sunlightColor, sunlight)
        copyVec3(sky.glow, glow)
        copyVec3(st.lightDirection, lightNorm)
        hazeHorizon = sky.hazeHorizon.toFloat()
        hazeDensity = sky.hazeDensity.toFloat()
        densityMultiplier = sky.densityMultiplier.toFloat()
        maxY = sky.maxY.toFloat()
        cloudShadow = sky.cloudShadow.toFloat()
        sunUp = if (st.sunUp) 1f else 0f
        sunMoonGlow = st.sunMoonGlowFactor.toFloat()

        copyVec3(st.sunDirection, sunDir)
        copyVec3(st.moonDirection, moonDir)
        sunScale = sky.sunScale.toFloat()
        moonScale = sky.moonScale.toFloat()
        moonBrightness = sky.moonBrightness.toFloat()
        moonUp = if (st.moonUp) 1f else 0f

        updateSunMoonBindings(sample, fetchTexture, peekTexture, onTouchReleasedTexture)
        updateHaloRainbowBindings(sample, fetchTexture, peekTexture, onTouchReleasedTexture)
        updateCloudBindings(sample, timeSeconds, fetchTexture, peekTexture, onTouchReleasedTexture, cloudsPaused)
    }

    /** Advance continuous cloud scroll delta for the current render frame with zero allocations. */
    fun stepCloudScroll(timeSeconds: Float, cloudsPaused: Boolean = false) {
        if (!timeSeconds.isFinite()) return
        lastFiniteTimeSeconds = timeSeconds
        if (!frameAnimationState.hasSample) return
        val _ = frameAnimationState.stepFrame(
            waterHeight = 20f,
            cameraZ = 25f,
            timeSeconds = timeSeconds,
            cloudInScene = true,
            starInScene = false,
            onUpdateCloudScroll = { x, y, z ->
                cloudPosDensity1[0] = x
                cloudPosDensity1[1] = y
                cloudPosDensity1[2] = z
            },
            onUpdateStars = { _, _ -> },
            onUpdateWater = { _, _ -> },
            onFogChanged = { _, _ -> },
            cloudsPaused = cloudsPaused,
        )
    }

    /** Record all currently bound EEP sky and cloud texture UUIDs for LRU protection. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        sunTextureId?.let { val _ = out.add(it) }
        sunTextureNextId?.let { val _ = out.add(it) }
        moonTextureId?.let { val _ = out.add(it) }
        rainbowTextureId?.let { val _ = out.add(it) }
        haloTextureId?.let { val _ = out.add(it) }
        cloudNoiseId?.let { val _ = out.add(it) }
        cloudNoiseNextId?.let { val _ = out.add(it) }
    }

    /**
     * Rebind or clear any cached sky/cloud sampler referencing [oldGlId] immediately before
     * `GlesTextureCache` deletes [oldGlId] (e.g., preview-mip promotion or LRU eviction).
     */
    fun onBeforeDestroyTexture(
        oldGlId: Int,
        replacementGlId: Int?,
        replacementIsSrgb: Boolean = false,
        replacementFlipY: Boolean = false,
    ) {
        if (oldGlId == 0) return
        val validReplacement = replacementGlId?.takeIf { it != 0 }

        if (sunTextureGlId == oldGlId) {
            if (validReplacement != null) {
                sunTextureGlId = validReplacement
                sunTextureIsSrgb = replacementIsSrgb
                sunTextureFlipY = replacementFlipY
            } else {
                clearSunBindings()
            }
        }
        if (sunTextureNextGlId == oldGlId) {
            if (validReplacement != null) {
                sunTextureNextGlId = validReplacement
                sunTextureNextIsSrgb = replacementIsSrgb
                sunTextureNextFlipY = replacementFlipY
            } else if (sunTextureGlId != 0) {
                sunTextureNextId = sunTextureId
                sunTextureNextGlId = sunTextureGlId
                sunTextureNextIsSrgb = sunTextureIsSrgb
                sunTextureNextFlipY = sunTextureFlipY
                sunBlend = 0f
            } else {
                clearSunBindings()
            }
        }
        if (sunTextureGlId != 0 && sunTextureNextGlId != 0) {
            useSunTexture = resolveColorUseFlag(sunTextureIsSrgb)
            useSunTextureNext = resolveColorUseFlag(sunTextureNextIsSrgb)
        }

        if (moonTextureGlId == oldGlId) {
            if (validReplacement != null) {
                moonTextureGlId = validReplacement
                moonTextureIsSrgb = replacementIsSrgb
                moonTextureFlipY = replacementFlipY
                useMoonTexture = resolveColorUseFlag(moonTextureIsSrgb)
            } else {
                clearMoonBindings()
            }
        }

        if (rainbowTextureGlId == oldGlId) {
            if (validReplacement != null) {
                rainbowTextureGlId = validReplacement
                rainbowTextureIsSrgb = replacementIsSrgb
                rainbowTextureFlipY = replacementFlipY
                useRainbowTexture = resolveColorUseFlag(rainbowTextureIsSrgb)
            } else {
                clearRainbowBindings()
            }
        }

        if (haloTextureGlId == oldGlId) {
            if (validReplacement != null) {
                haloTextureGlId = validReplacement
                haloTextureIsSrgb = replacementIsSrgb
                haloTextureFlipY = replacementFlipY
                useHaloTexture = resolveColorUseFlag(haloTextureIsSrgb)
            } else {
                clearHaloBindings()
            }
        }

        if (cloudNoiseGlId == oldGlId) {
            if (validReplacement != null) {
                cloudNoiseGlId = validReplacement
                cloudNoiseFlipY = replacementFlipY
            } else {
                clearCloudBindings()
            }
        }
        if (cloudNoiseNextGlId == oldGlId) {
            if (validReplacement != null) {
                cloudNoiseNextGlId = validReplacement
                cloudNoiseNextFlipY = replacementFlipY
            } else if (cloudNoiseGlId != 0) {
                cloudNoiseNextId = cloudNoiseId
                cloudNoiseNextGlId = cloudNoiseGlId
                cloudNoiseNextFlipY = cloudNoiseFlipY
                cloudBlendFactor = 0f
            } else {
                clearCloudBindings()
            }
        }
    }

    /** Clear all cached GL handles and UUIDs after `EGL_CONTEXT_LOST` without touching GL. */
    fun clearForContextLost() {
        clearSunBindings()
        clearMoonBindings()
        clearRainbowBindings()
        clearHaloBindings()
        clearCloudBindings()
    }

    /** Touch all bound texture UUIDs and clear handles during renderer teardown. */
    fun clearForDestroy(onTouch: (UUID) -> Unit) {
        sunTextureId?.let(onTouch)
        sunTextureNextId?.takeIf { it != sunTextureId }?.let(onTouch)
        moonTextureId?.let(onTouch)
        rainbowTextureId?.let(onTouch)
        haloTextureId?.let(onTouch)
        cloudNoiseId?.let(onTouch)
        cloudNoiseNextId?.takeIf { it != cloudNoiseId }?.let(onTouch)
        clearForContextLost()
    }

    private fun updateSunMoonBindings(
        sample: EnvSample,
        fetchTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        peekTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        onTouchReleasedTexture: (UUID) -> Unit,
    ) {
        val sky = sample.sky
        val skyNext = sample.skyNext
        val prevSunId = sunTextureId
        val prevSunNextId = sunTextureNextId
        val prevMoonId = moonTextureId

        val sunCurFetched = sky.sunId?.let { fetchTexture(it, TextureColorSpace.SRGB) }
        val _ = if (skyNext.sunId != null && skyNext.sunId != sky.sunId) {
            fetchTexture(skyNext.sunId!!, TextureColorSpace.SRGB)
        } else {
            sunCurFetched
        }
        val moonCurTex = fetchTexture(sky.moonId, TextureColorSpace.SRGB)?.takeIf { it.glId != 0 }
        val sunCurTex = sky.sunId?.let { peekTexture(it, TextureColorSpace.SRGB) }?.takeIf { it.glId != 0 }
        val sunNxtTex = skyNext.sunId?.let { peekTexture(it, TextureColorSpace.SRGB) }?.takeIf { it.glId != 0 }

        val bind = resolveSunMoonBind(
            sunCurrentId = sky.sunId,
            sunNextId = skyNext.sunId,
            sunCurrentReady = sunCurTex != null,
            sunNextReady = sunNxtTex != null,
            sunUp = sample.state.sunUp,
            skyBlend = sample.skyBlend,
            moonCurrentId = sky.moonId,
            moonCurrentReady = moonCurTex != null,
            moonUp = sample.state.moonUp,
        )

        fun sunTexFor(id: UUID?): GlesResolvedSkyTexture? = when (id) {
            sky.sunId -> sunCurTex
            skyNext.sunId -> sunNxtTex
            else -> null
        }

        if (bind.bindSun) {
            val cur = sunTexFor(bind.sunCurrentId)
            val nxt = sunTexFor(bind.sunNextId)
            if (cur != null && nxt != null) {
                sunTextureId = bind.sunCurrentId
                sunTextureGlId = cur.glId
                sunTextureIsSrgb = cur.isSrgb
                sunTextureFlipY = cur.isTopDown
                sunTextureNextId = bind.sunNextId
                sunTextureNextGlId = nxt.glId
                sunTextureNextIsSrgb = nxt.isSrgb
                sunTextureNextFlipY = nxt.isTopDown
                sunBlend = bind.sunBlend.toFloat()
                useSunTexture = resolveColorUseFlag(cur.isSrgb)
                useSunTextureNext = resolveColorUseFlag(nxt.isSrgb)
            } else {
                clearSunBindings()
            }
        } else {
            clearSunBindings()
        }

        if (bind.bindMoon && moonCurTex != null) {
            moonTextureId = bind.moonCurrentId
            moonTextureGlId = moonCurTex.glId
            moonTextureIsSrgb = moonCurTex.isSrgb
            moonTextureFlipY = moonCurTex.isTopDown
            useMoonTexture = resolveColorUseFlag(moonCurTex.isSrgb)
        } else {
            clearMoonBindings()
        }

        touchIfReplaced(prevSunId, sunTextureId, sunTextureNextId, onTouchReleasedTexture)
        if (prevSunNextId != prevSunId) {
            touchIfReplaced(prevSunNextId, sunTextureId, sunTextureNextId, onTouchReleasedTexture)
        }
        touchIfReplaced(prevMoonId, moonTextureId, null, onTouchReleasedTexture)
    }

    private fun updateHaloRainbowBindings(
        sample: EnvSample,
        fetchTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        peekTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        onTouchReleasedTexture: (UUID) -> Unit,
    ) {
        val sky = sample.sky
        val prevRainbowId = rainbowTextureId
        val prevHaloId = haloTextureId

        val _ = fetchTexture(sky.rainbowId, TextureColorSpace.SRGB)
        val haloTex = fetchTexture(sky.haloId, TextureColorSpace.SRGB)?.takeIf { it.glId != 0 }
        val rainbowTex = peekTexture(sky.rainbowId, TextureColorSpace.SRGB)?.takeIf { it.glId != 0 }

        val bind = resolveHaloRainbowBind(
            rainbowId = sky.rainbowId,
            rainbowReady = rainbowTex != null,
            moistureLevel = sky.moistureLevel,
            dropletRadius = sky.dropletRadius,
            haloId = sky.haloId,
            haloReady = haloTex != null,
            iceLevel = sky.iceLevel,
            sunUp = sample.state.sunUp,
            moonUp = sample.state.moonUp,
        )

        moistureLevel = bind.moistureLevel.toFloat()
        dropletRadius = bind.dropletRadius.toFloat()
        iceLevel = bind.iceLevel.toFloat()

        if (bind.bindRainbow && rainbowTex != null) {
            rainbowTextureId = bind.rainbowId
            rainbowTextureGlId = rainbowTex.glId
            rainbowTextureIsSrgb = rainbowTex.isSrgb
            rainbowTextureFlipY = rainbowTex.isTopDown
            useRainbowTexture = resolveColorUseFlag(rainbowTex.isSrgb)
        } else {
            clearRainbowBindings()
        }

        if (bind.bindHalo && haloTex != null) {
            haloTextureId = bind.haloId
            haloTextureGlId = haloTex.glId
            haloTextureIsSrgb = haloTex.isSrgb
            haloTextureFlipY = haloTex.isTopDown
            useHaloTexture = resolveColorUseFlag(haloTex.isSrgb)
        } else {
            clearHaloBindings()
        }

        touchIfReplaced(prevRainbowId, rainbowTextureId, null, onTouchReleasedTexture)
        touchIfReplaced(prevHaloId, haloTextureId, null, onTouchReleasedTexture)
    }

    private fun updateCloudBindings(
        sample: EnvSample,
        timeSeconds: Float,
        fetchTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        peekTexture: (UUID, TextureColorSpace) -> GlesResolvedSkyTexture?,
        onTouchReleasedTexture: (UUID) -> Unit,
        cloudsPaused: Boolean = false,
    ) {
        val sky = sample.sky
        val skyNext = sample.skyNext
        val prevCloudId = cloudNoiseId
        val prevCloudNextId = cloudNoiseNextId

        copyVec3(sky.cloudColor, cloudColor)
        copyVec3(sky.cloudPosDensity2, cloudPosDensity2)
        cloudScale = sky.cloudScale.toFloat()
        cloudVariance = sky.cloudVariance.toFloat()

        val effectiveTime = if (timeSeconds.isFinite()) {
            lastFiniteTimeSeconds = timeSeconds
            timeSeconds
        } else {
            lastFiniteTimeSeconds
        }
        frameAnimationState.recordSync(
            cloudScrollRate = sky.cloudScrollRate,
            cloudPosDensity1 = sky.cloudPosDensity1,
            waterFogDensity = sample.water.fogDensity,
            waterFogMod = sample.water.fogMod,
            waterHeight = 20f,
            eyeUnderwater = false,
            timeSeconds = effectiveTime,
            onUpdateCloudScroll = { x, y, z ->
                cloudPosDensity1[0] = x
                cloudPosDensity1[1] = y
                cloudPosDensity1[2] = z
            },
            cloudsPaused = cloudsPaused,
        )

        val curFetched = fetchTexture(sky.cloudId, TextureColorSpace.LINEAR)
        val nxt = if (skyNext.cloudId != sky.cloudId) {
            fetchTexture(skyNext.cloudId, TextureColorSpace.LINEAR)?.takeIf { it.glId != 0 }
        } else {
            curFetched?.takeIf { it.glId != 0 }
        }
        val cur = if (skyNext.cloudId != sky.cloudId) {
            peekTexture(sky.cloudId, TextureColorSpace.LINEAR)?.takeIf { it.glId != 0 }
        } else {
            nxt
        }

        val bind = resolveCloudBind(
            currentId = sky.cloudId,
            nextId = skyNext.cloudId,
            currentReady = cur != null,
            nextReady = nxt != null,
            scrollRate = sky.cloudScrollRate,
            blend = sample.skyBlend,
        )

        if (bind.bind && cur != null) {
            val resolvedNext = nxt ?: cur
            cloudBindActive = true
            cloudNoiseId = bind.currentId
            cloudNoiseGlId = cur.glId
            cloudNoiseFlipY = cur.isTopDown
            cloudNoiseNextId = bind.nextId
            cloudNoiseNextGlId = resolvedNext.glId
            cloudNoiseNextFlipY = resolvedNext.isTopDown
            cloudBlendFactor = bind.blendFactor.toFloat()
        } else {
            clearCloudBindings()
        }

        touchIfReplaced(prevCloudId, cloudNoiseId, cloudNoiseNextId, onTouchReleasedTexture)
        if (prevCloudNextId != prevCloudId) {
            touchIfReplaced(prevCloudNextId, cloudNoiseId, cloudNoiseNextId, onTouchReleasedTexture)
        }
    }

    private fun clearSunBindings() {
        sunTextureId = null
        sunTextureGlId = 0
        sunTextureIsSrgb = false
        sunTextureFlipY = false
        sunTextureNextId = null
        sunTextureNextGlId = 0
        sunTextureNextIsSrgb = false
        sunTextureNextFlipY = false
        sunBlend = 0f
        useSunTexture = 0f
        useSunTextureNext = 0f
    }

    private fun clearMoonBindings() {
        moonTextureId = null
        moonTextureGlId = 0
        moonTextureIsSrgb = false
        moonTextureFlipY = false
        useMoonTexture = 0f
    }

    private fun clearRainbowBindings() {
        rainbowTextureId = null
        rainbowTextureGlId = 0
        rainbowTextureIsSrgb = false
        rainbowTextureFlipY = false
        useRainbowTexture = 0f
    }

    private fun clearHaloBindings() {
        haloTextureId = null
        haloTextureGlId = 0
        haloTextureIsSrgb = false
        haloTextureFlipY = false
        useHaloTexture = 0f
    }

    private fun clearCloudBindings() {
        cloudBindActive = false
        cloudNoiseId = null
        cloudNoiseGlId = 0
        cloudNoiseFlipY = false
        cloudNoiseNextId = null
        cloudNoiseNextGlId = 0
        cloudNoiseNextFlipY = false
        cloudBlendFactor = 0f
    }

    companion object {
        const val CLOUD_SCALE_MIN: Float = 0.001f
        const val USE_FLAG_DISABLED: Float = 0f
        const val USE_FLAG_HARDWARE_SRGB: Float = 1f
        const val USE_FLAG_SHADER_SRGB_DECODE: Float = 2f

        /** Texture unit assignments for `GlesShaderProgramId.SKY` (5 units <= 8 ES 2.0 limit). */
        const val SKY_UNIT_SUN: Int = 0
        const val SKY_UNIT_SUN_NEXT: Int = 1
        const val SKY_UNIT_MOON: Int = 2
        const val SKY_UNIT_RAINBOW: Int = 3
        const val SKY_UNIT_HALO: Int = 4
        const val SKY_MAX_TEXTURE_UNITS: Int = 5

        /** Texture unit assignments for `GlesShaderProgramId.SKY_CLOUDS` (2 units <= 8 ES 2.0 limit). */
        const val CLOUDS_UNIT_NOISE: Int = 0
        const val CLOUDS_UNIT_NOISE_NEXT: Int = 1
        const val CLOUDS_MAX_TEXTURE_UNITS: Int = 2

        /**
         * Resolves `uLinearOutput` for `SKY` and `SKY_CLOUDS`:
         * - `1f` (emit linear HDR radiance for `POST_BLOOM`) only when ES 3.0 and `!directToneMap`.
         * - `0f` (apply in-shader `toneMapSky` matching `Env.toneMapSky`) otherwise.
         */
        fun resolveLinearOutputFlag(
            isEs3: Boolean,
            directToneMap: Boolean,
        ): Float = if (isEs3 && !directToneMap) 1f else 0f

        internal fun resolveColorUseFlag(hardwareSrgbDecoded: Boolean): Float = if (hardwareSrgbDecoded) USE_FLAG_HARDWARE_SRGB else USE_FLAG_SHADER_SRGB_DECODE

        private fun copyVec3(src: DoubleArray, dst: FloatArray) {
            dst[0] = src[0].toFloat()
            dst[1] = src[1].toFloat()
            dst[2] = src[2].toFloat()
        }

        private fun touchIfReplaced(
            previous: UUID?,
            currentA: UUID?,
            currentB: UUID?,
            onTouch: (UUID) -> Unit,
        ) {
            if (previous != null && previous != currentA && previous != currentB) {
                onTouch(previous)
            }
        }
    }
}
