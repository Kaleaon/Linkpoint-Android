package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterGlint
import app.linkpoint.core.env.WaterNormalBind
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import app.linkpoint.core.env.resolveEnvironmentMapBind
import app.linkpoint.core.env.resolveWaterNormalBind
import app.linkpoint.core.scene.DisplacerCut
import app.linkpoint.core.scene.RefractionMode
import app.linkpoint.core.scene.WaterPrimRefraction
import app.linkpoint.core.scene.WaterPrimRender
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-sync surface and underwater parameters consumed by [WaterMaterialDriver].
 * Both region water ([EnvironmentRenderer]) and Killer Frost water prims
 * ([WaterPrimRenderer]) populate this contract so every `water.mat` and
 * `underwater.mat` uniform is written in one place.
 */
data class WaterSurfaceParams(
    val fogColorR: Float,
    val fogColorG: Float,
    val fogColorB: Float,
    val fogDensity: Float,
    val fogModifier: Double,
    val fresnelScale: Float,
    val fresnelOffset: Float,
    val timeSeconds: Float,
    val pixelAngle: Float,
    val waterHeight: Float,
    val waveDir1X: Float,
    val waveDir1Y: Float,
    val waveDir2X: Float,
    val waveDir2Y: Float,
    val normalScaleMapX: Float,
    val normalScaleMapY: Float,
    val normalScaleMapZ: Float,
    val normalMapCurrent: UUID,
    val normalMapNext: UUID = normalMapCurrent,
    val waterBlend: Float = 0f,
    val blurMultiplier: Double,
    val refractionAbove: Float,
    val refractionBelow: Float,
    val refractionMode: RefractionMode? = null,
    val refractionDepth: Float? = null,
    val dispersion: Float? = null,
    val turbulence: Float = 0f,
    val dynamicWaves: Boolean = true,
    val caustics: Float = 0f,
    val volumetricLighting: Boolean = false,
    val displacers: List<WaterPrimRender.DisplacerCutGeometry> = emptyList(),
    val displacerTarget: DisplacerCut,
    val snellStrength: Float = 0f,
    val meniscusFactor: Float = 0f,
    val skyZenithR: Float = 0f,
    val skyZenithG: Float = 0f,
    val skyZenithB: Float = 0f,
    val shoreFadeDepth: Float = WaterMaterialDriver.DEFAULT_SHORE_FADE_DEPTH_METERS,
    val shoreFoamDepth: Float = WaterMaterialDriver.DEFAULT_SHORE_FOAM_DEPTH_METERS,
    val shoreFoamStrength: Float = WaterMaterialDriver.DEFAULT_SHORE_FOAM_STRENGTH,
    val waveDisplacementScale: Float = WaterMaterialDriver.DEFAULT_WAVE_DISPLACEMENT_SCALE,
    val waterCameraFollow: Boolean = false,
)

/**
 * Shared Filament material driver for a single water plane (region water or a
 * Killer Frost water prim). Owns one `water.mat` instance and one
 * `underwater.mat` instance, tracks all sampler bindings (`uNormalMap`,
 * `uNormalMap2`, `uEnvironmentMap`, `uRefractionMap`), writes all shared
 * surface and underwater uniforms, and swaps the entity's material instance
 * when the camera crosses the water plane.
 */
class WaterMaterialDriver(
    private val engine: Engine,
    private val materials: Materials,
    private val gpuTextures: GpuTextures,
    initialEnvironmentMap: Texture? = null,
    initialRefractionMap: Texture? = null,
    initialRefractionDepthMap: Texture? = null,
) {
    /** Above-water surface material instance (`materials/water.mat`). */
    val waterMi: MaterialInstance = materials.water.createInstance()

    /** Optional directional shadow-receiving surface material instance (`materials/water_lit.mat`, Standard/High tiers). */
    private var waterLitMi: MaterialInstance? = materials.waterLit?.createInstance()

    /** Pure-Kotlin directional shadow switching state (`water.mat` vs `water_lit.mat` and `receiveShadows`). */
    private val shadowState = WaterShadowSwitchState(hasLitMaterial = waterLitMi != null)

    /** Currently active above-water material instance (`water_lit.mat` when receiving shadows, else `water.mat`). */
    val activeAboveWaterMi: MaterialInstance
        get() {
            val litMi = waterLitMi
            return if (shadowState.useLitWater && litMi != null) litMi else waterMi
        }

    /** Underwater surface material instance (`materials/underwater.mat`). */
    private val underwaterMi: MaterialInstance = materials.underwater.createInstance()

    /** Pure-Kotlin per-frame animation state (cached refraction parameters, water level, underwater swap). */
    private val frameState = WaterFrameAnimationState()

    val isUnderwater: Boolean get() = frameState.underwaterApplied

    /** Normal-map ids/textures currently bound to `uNormalMap` / `uNormalMap2`. */
    private var appliedNormalMap: UUID? = null
    private var appliedNormalMapTex: Texture? = null
    private var appliedNormalMap2: UUID? = null
    private var appliedNormalMap2Tex: Texture? = null
    private var normalMapEnabled = false

    /** Reflections cubemap currently bound to `uEnvironmentMap` (identity-gated). */
    private var appliedEnvironmentMap: Texture? = null

    /** Refraction texture currently bound to `uRefractionMap` (identity-gated). */
    private var appliedRefractionMap: Texture? = null

    /** Sampleable refraction depth texture currently bound to `uRefractionDepthMap` (identity-gated). */
    private var appliedRefractionDepthMap: Texture? = null

    /** Local interactive ripple slope texture currently bound to `uRippleMap` (identity-gated). */
    private var appliedRippleMap: Texture? = null
    private var rippleMapActive: Boolean = false
    private var appliedRippleCenterX: Float = 0f
    private var appliedRippleCenterY: Float = 0f
    private var appliedRippleInvWorldSize: Float = 0f
    private var appliedRippleStrength: Float = 0f
    private var appliedMeniscusFactor: Float = -1f
    private var appliedWaveDisplacementScale: Float = DEFAULT_WAVE_DISPLACEMENT_SCALE
    private var appliedWaterCameraFollow: Boolean = false
    private var appliedCaustics: Float = 0f
    private var appliedVolumetric: Float = 0f

    /** Dedicated planar water reflection binding state (identity-gated). */
    private val planarReflectionState = WaterPlanarReflectionBindingState<Texture>()

    init {
        // Wave tables from the web renderer (WATER_WAVES in sky.ts).
        waterMi.setParameter("uFrequency", 17.951958f, 12.566371f, 8.975979f, 15.707963f)
        waterMi.setParameter("uPhase", 1.73f, 0.64f, 1.27f, 0.9f)
        waterMi.setParameter("uAmplitude", 0.5f, 0.5f, 0.3f, 0.4f)
        waterMi.setParameter("uDirection01", 1f, 0.3f, 0.4f, 0.75f)
        waterMi.setParameter("uDirection23", -0.5f, 0.7f, 0.63f, -0.3f)
        waterMi.setParameter("uNormalScale", 0.06f)
        waterMi.setParameter("uSunUp", 1f)
        // Normal-map path: bound white until the first fetch lands; uUseNormalMap
        // flips to 1 in update() once the resolved map has uploaded.
        waterMi.setParameter("uNormalMap", materials.white, materials.sampler)
        waterMi.setParameter("uNormalMap2", materials.white, materials.sampler)
        waterMi.setParameter("uUseNormalMap", 0f)
        waterMi.setParameter("uWaterBlend", 0f)
        // Reflection env: white cubemap placeholder until the reflections cubemap binds.
        waterMi.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
        waterMi.setParameter("uUseEnvironmentMap", 0f)
        // Screen-space refraction: white placeholder + analytic path until the first bind lands.
        waterMi.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
        waterMi.setParameter("uRefractionDepthMap", materials.white, materials.shadowMapSampler)
        waterMi.setParameter("uUseRefraction", 0f)
        waterMi.setParameter("uUseRefractionDepth", 0f)
        waterMi.setParameter("uRefractionOffset", 0f)
        waterMi.setParameter("uRefractionEta", 0f)
        waterMi.setParameter("uRefractionDispersion", 0f)
        waterMi.setParameter("uRefractionDepth", 1f)
        // Explicit matc defaults so neither region water nor prim water relies on
        // unconfirmed matc reflection defaults.
        waterMi.setParameter("uDynamicWaves", 1f)
        waterMi.setParameter("uTurbulence", 0f)
        waterMi.setParameter("uCaustics", 0f)
        waterMi.setParameter("uDisplacerCount", 0f)
        waterMi.setParameter("uRippleMap", materials.white, materials.clampLinearSampler)
        waterMi.setParameter("uRippleBounds", 0f, 0f, 0f, 0f)
        waterMi.setParameter("uUseRippleMap", 0f)
        waterMi.setParameter("uMeniscusFactor", 0f)
        waterMi.setParameter("uShoreFadeDepth", DEFAULT_SHORE_FADE_DEPTH_METERS)
        waterMi.setParameter("uShoreFoamDepth", DEFAULT_SHORE_FOAM_DEPTH_METERS)
        waterMi.setParameter("uShoreFoamStrength", DEFAULT_SHORE_FOAM_STRENGTH)
        waterMi.setParameter("uPlanarReflectionMap", materials.white, materials.clampLinearSampler)
        waterMi.setParameter("uUsePlanarReflection", 0f)
        waterMi.setParameter("uPlanarReflectionMaxLod", 0f)
        waterMi.setParameter("uPlanarReflectionMatrix", MaterialInstance.FloatElement.MAT4, IDENTITY_MATRIX_4X4, 0, 1)
        waterMi.setParameter("uWaveDisplacementScale", DEFAULT_WAVE_DISPLACEMENT_SCALE)
        waterMi.setParameter("uWaterCameraFollow", 0f)
        materials.registerAerialFogOnlyInstance(waterMi)
        waterLitMi?.let { litMi ->
            initSurfaceDefaults(litMi)
            materials.registerAerialFogOnlyInstance(litMi)
        }
        initWaveTableUniforms(underwaterMi)
        underwaterMi.setParameter("uTime", 0f)
        underwaterMi.setParameter("uDynamicWaves", 1f)
        underwaterMi.setParameter("uWaveDisplacementScale", DEFAULT_WAVE_DISPLACEMENT_SCALE)
        underwaterMi.setParameter("uWaterCameraFollow", 0f)
        underwaterMi.setParameter("uLightDir", 0f, 0f, 1f)
        underwaterMi.setParameter("uVolumetric", 0f)
        underwaterMi.setParameter("uSnellStrength", 0f)
        underwaterMi.setParameter("uMeniscusFactor", 0f)
        underwaterMi.setParameter("uSkyZenithColor", 0f, 0f, 0f)
        underwaterMi.setParameter("uNormalMap", materials.white, materials.sampler)
        underwaterMi.setParameter("uNormalMap2", materials.white, materials.sampler)
        underwaterMi.setParameter("uUseNormalMap", 0f)
        underwaterMi.setParameter("uWaterBlend", 0f)
        underwaterMi.setParameter("uWaveDir1", 0f, 0f)
        underwaterMi.setParameter("uWaveDir2", 0f, 0f)
        underwaterMi.setParameter("uNormalScaleMap", 1f, 1f, 1f)
        underwaterMi.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
        underwaterMi.setParameter("uUseRefraction", 0f)
        underwaterMi.setParameter("uRefractionDistortion", 0f)
        appliedMeniscusFactor = 0f
        // Seed active cubemap and refraction textures for instances created mid-session.
        bindEnvironmentMap(initialEnvironmentMap)
        bindRefractionMap(initialRefractionMap, initialRefractionDepthMap)
    }

    /**
     * Identity-gated reflections cubemap bind (`uEnvironmentMap` + `uUseEnvironmentMap`).
     * A null texture restores the white cubemap placeholder and disables the env-map path.
     */
    fun bindEnvironmentMap(texture: Texture?) {
        val bind = resolveEnvironmentMapBind(texture, appliedEnvironmentMap)
        if (!bind.changed) return
        if (bind.texture != null) {
            waterMi.setParameter("uEnvironmentMap", bind.texture, materials.sampler)
            waterLitMi?.setParameter("uEnvironmentMap", bind.texture, materials.sampler)
        } else {
            waterMi.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
            waterLitMi?.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
        }
        val useFlag = if (bind.useEnvironmentMap) 1f else 0f
        waterMi.setParameter("uUseEnvironmentMap", useFlag)
        waterLitMi?.setParameter("uUseEnvironmentMap", useFlag)
        appliedEnvironmentMap = texture
    }

    /**
     * Identity-gated screen-space refraction color and depth texture bind
     * (`uRefractionMap` + `uUseRefraction`, `uRefractionDepthMap` + `uUseRefractionDepth`).
     * Always binds color with [Materials.clampLinearSampler] and depth with
     * [Materials.shadowMapSampler] (`NEAREST` + `CLAMP_TO_EDGE` for OpenGL ES 3.0 / Vulkan
     * `DEPTH24` compatibility). Passing a `null` color texture unbinds both color and depth.
     */
    fun bindRefractionMap(texture: Texture?, depthTexture: Texture? = null) {
        val bind = resolveRefractionTextureBind(
            requestedColor = texture,
            appliedColor = appliedRefractionMap,
            requestedDepth = depthTexture,
            appliedDepth = appliedRefractionDepthMap,
        )
        if (bind.colorChanged) {
            val uwBind = resolveUnderwaterRefractionBind(
                requestedColor = bind.colorTexture,
                appliedColor = appliedRefractionMap,
                fallbackTexture = materials.white,
            )
            if (bind.colorTexture != null) {
                waterMi.setParameter("uRefractionMap", bind.colorTexture, materials.clampLinearSampler)
                waterLitMi?.setParameter("uRefractionMap", bind.colorTexture, materials.clampLinearSampler)
            } else {
                waterMi.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
                waterLitMi?.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
            }
            underwaterMi.setParameter("uRefractionMap", uwBind.boundTexture, materials.clampLinearSampler)
            val useRefractionFlag = if (bind.useRefraction) 1f else 0f
            waterMi.setParameter("uUseRefraction", useRefractionFlag)
            waterLitMi?.setParameter("uUseRefraction", useRefractionFlag)
            underwaterMi.setParameter("uUseRefraction", uwBind.useRefraction)
            appliedRefractionMap = bind.colorTexture
        }
        if (bind.depthChanged) {
            if (bind.depthTexture != null) {
                waterMi.setParameter("uRefractionDepthMap", bind.depthTexture, materials.shadowMapSampler)
                waterLitMi?.setParameter("uRefractionDepthMap", bind.depthTexture, materials.shadowMapSampler)
            } else {
                waterMi.setParameter("uRefractionDepthMap", materials.white, materials.shadowMapSampler)
                waterLitMi?.setParameter("uRefractionDepthMap", materials.white, materials.shadowMapSampler)
            }
            val useDepthFlag = if (bind.useRefractionDepth) 1f else 0f
            waterMi.setParameter("uUseRefractionDepth", useDepthFlag)
            waterLitMi?.setParameter("uUseRefractionDepth", useDepthFlag)
            appliedRefractionDepthMap = bind.depthTexture
        }
    }

    /**
     * Identity-gated planar water reflection bind (`uPlanarReflectionMap`, `uUsePlanarReflection`,
     * `uPlanarReflectionMatrix`, `uPlanarReflectionMaxLod`). Passing `texture = null` or
     * `reflectionMatrix = null` restores [Materials.white] and sets `uUsePlanarReflection = 0f`
     * so `water.mat` and `water_lit.mat` fall back smoothly to sky cubemap reflections.
     */
    fun bindPlanarReflectionMap(
        texture: Texture?,
        reflectionMatrix: FloatArray?,
        maxLod: Float = 0f,
    ) {
        val validTexture = texture?.takeIf { safeTextureNativeObject(it) != 0L }
        val changed = planarReflectionState.update(
            texture = validTexture,
            reflectionMatrix = reflectionMatrix,
            maxLod = maxLod,
        )
        if (!changed) return
        applyPlanarReflectionToInstance(waterMi)
        waterLitMi?.let { applyPlanarReflectionToInstance(it) }
    }

    private fun applyPlanarReflectionToInstance(mi: MaterialInstance) {
        val effectiveTexture = planarReflectionState.currentTexture
        val safeMaxLod = planarReflectionState.currentMaxLod
        if (effectiveTexture != null && planarReflectionState.hasCurrentMatrix) {
            val sampler = if (safeMaxLod > 0f) materials.cubemapClampSampler else materials.clampLinearSampler
            mi.setParameter("uPlanarReflectionMap", effectiveTexture, sampler)
            mi.setParameter("uUsePlanarReflection", 1f)
            mi.setParameter("uPlanarReflectionMaxLod", safeMaxLod)
            mi.setParameter(
                "uPlanarReflectionMatrix",
                MaterialInstance.FloatElement.MAT4,
                planarReflectionState.currentMatrix,
                0,
                1,
            )
        } else {
            mi.setParameter("uPlanarReflectionMap", materials.white, materials.clampLinearSampler)
            mi.setParameter("uUsePlanarReflection", 0f)
            mi.setParameter("uPlanarReflectionMaxLod", 0f)
        }
    }

    /**
     * Binds or unbinds the local interactive 2D ripple slope texture (`uRippleMap`, `uRippleBounds`,
     * `uUseRippleMap`). Passing `null` or non-positive [strength]/[invWorldSize] restores the white
     * placeholder and disables the shader fetch with zero cost.
     */
    fun bindRippleField(
        texture: Texture?,
        centerX: Float,
        centerY: Float,
        invWorldSize: Float,
        strength: Float,
    ) {
        val enable = texture != null && strength > 0.001f && invWorldSize > 0f
        if (enable) {
            if (appliedRippleMap !== texture) {
                waterMi.setParameter("uRippleMap", texture, materials.clampLinearSampler)
                waterLitMi?.setParameter("uRippleMap", texture, materials.clampLinearSampler)
                appliedRippleMap = texture
            }
            waterMi.setParameter("uRippleBounds", centerX, centerY, invWorldSize, strength)
            waterLitMi?.setParameter("uRippleBounds", centerX, centerY, invWorldSize, strength)
            appliedRippleCenterX = centerX
            appliedRippleCenterY = centerY
            appliedRippleInvWorldSize = invWorldSize
            appliedRippleStrength = strength
            if (!rippleMapActive) {
                waterMi.setParameter("uUseRippleMap", 1f)
                waterLitMi?.setParameter("uUseRippleMap", 1f)
                rippleMapActive = true
            }
        } else {
            if (appliedRippleMap != null) {
                waterMi.setParameter("uRippleMap", materials.white, materials.clampLinearSampler)
                waterLitMi?.setParameter("uRippleMap", materials.white, materials.clampLinearSampler)
                appliedRippleMap = null
            }
            if (rippleMapActive) {
                waterMi.setParameter("uUseRippleMap", 0f)
                waterLitMi?.setParameter("uUseRippleMap", 0f)
                rippleMapActive = false
            }
            appliedRippleCenterX = 0f
            appliedRippleCenterY = 0f
            appliedRippleInvWorldSize = 0f
            appliedRippleStrength = 0f
        }
    }

    /** Updates the smooth waterline meniscus factor on both `water.mat` and `underwater.mat`. */
    fun setMeniscusFactor(meniscusFactor: Float) {
        val clamped = meniscusFactor.coerceIn(0f, 1f)
        if (kotlin.math.abs(clamped - appliedMeniscusFactor) < 1e-4f) return
        appliedMeniscusFactor = clamped
        waterMi.setParameter("uMeniscusFactor", clamped)
        waterLitMi?.setParameter("uMeniscusFactor", clamped)
        underwaterMi.setParameter("uMeniscusFactor", clamped)
    }

    /** Updates the vertex wave displacement scale on `water.mat`, `water_lit.mat`, and `underwater.mat`. */
    fun setWaveDisplacementScale(scale: Float) {
        val safeScale = if (scale.isFinite()) scale.coerceAtLeast(0f) else 0f
        if (kotlin.math.abs(safeScale - appliedWaveDisplacementScale) < 1e-5f) return
        appliedWaveDisplacementScale = safeScale
        waterMi.setParameter("uWaveDisplacementScale", safeScale)
        waterLitMi?.setParameter("uWaveDisplacementScale", safeScale)
        underwaterMi.setParameter("uWaveDisplacementScale", safeScale)
    }

    /** Enables or disables quantized camera-centered LOD grid snapping in `materialVertex`. */
    fun setWaterCameraFollow(enabled: Boolean) {
        if (appliedWaterCameraFollow == enabled) return
        appliedWaterCameraFollow = enabled
        val flag = if (enabled) 1f else 0f
        waterMi.setParameter("uWaterCameraFollow", flag)
        waterLitMi?.setParameter("uWaterCameraFollow", flag)
        underwaterMi.setParameter("uWaterCameraFollow", flag)
    }

    /**
     * Lazily create and hydrate [waterLitMi] when [Materials.waterLit] becomes available mid-session
     * (e.g. after a runtime `CONSTRAINED` -> `STANDARD`/`HIGH_END` tier upgrade). Initializes surface
     * defaults, replays all active sampler bindings, ripple bounds, and meniscus factor, re-evaluates
     * [shadowState], and updates Filament's `RenderableManager` when shadow reception activates.
     *
     * Must run on the Filament main thread. Returns `true` when [waterLitMi] was newly created.
     */
    fun attachLitMaterialIfAvailable(entity: Int): Boolean {
        if (waterLitMi != null) return false
        val litMat = materials.waterLit ?: return false
        val litMi = litMat.createInstance()
        waterLitMi = litMi
        initSurfaceDefaults(litMi)
        materials.registerAerialFogOnlyInstance(litMi)

        val normalTex = appliedNormalMapTex?.takeIf { safeTextureNativeObject(it) != 0L }
        val normalTex2 = appliedNormalMap2Tex?.takeIf { safeTextureNativeObject(it) != 0L }
        if (normalMapEnabled && normalTex != null) {
            litMi.setParameter("uNormalMap", normalTex, materials.sampler)
            litMi.setParameter("uNormalMap2", normalTex2 ?: normalTex, materials.sampler)
            litMi.setParameter("uUseNormalMap", 1f)
        }
        appliedEnvironmentMap?.takeIf { safeTextureNativeObject(it) != 0L }?.let { envTex ->
            litMi.setParameter("uEnvironmentMap", envTex, materials.sampler)
            litMi.setParameter("uUseEnvironmentMap", 1f)
        }
        val refractionColor = appliedRefractionMap?.takeIf { safeTextureNativeObject(it) != 0L }
        if (refractionColor != null) {
            litMi.setParameter("uRefractionMap", refractionColor, materials.clampLinearSampler)
            litMi.setParameter("uUseRefraction", 1f)
            appliedRefractionDepthMap?.takeIf { safeTextureNativeObject(it) != 0L }?.let { depthTex ->
                litMi.setParameter("uRefractionDepthMap", depthTex, materials.shadowMapSampler)
                litMi.setParameter("uUseRefractionDepth", 1f)
            }
        }
        val rippleTex = appliedRippleMap?.takeIf { safeTextureNativeObject(it) != 0L }
        if (rippleMapActive && rippleTex != null) {
            litMi.setParameter("uRippleMap", rippleTex, materials.clampLinearSampler)
            litMi.setParameter(
                "uRippleBounds",
                appliedRippleCenterX,
                appliedRippleCenterY,
                appliedRippleInvWorldSize,
                appliedRippleStrength,
            )
            litMi.setParameter("uUseRippleMap", 1f)
        }
        if (appliedMeniscusFactor >= 0f) {
            litMi.setParameter("uMeniscusFactor", appliedMeniscusFactor)
        }
        litMi.setParameter("uCaustics", appliedCaustics)
        litMi.setParameter("uWaveDisplacementScale", appliedWaveDisplacementScale)
        litMi.setParameter("uWaterCameraFollow", if (appliedWaterCameraFollow) 1f else 0f)
        val planarTex = planarReflectionState.currentTexture?.takeIf { safeTextureNativeObject(it) != 0L }
        if (planarTex != null && planarReflectionState.hasCurrentMatrix) {
            val sampler = if (planarReflectionState.currentMaxLod > 0f) {
                materials.cubemapClampSampler
            } else {
                materials.clampLinearSampler
            }
            litMi.setParameter("uPlanarReflectionMap", planarTex, sampler)
            litMi.setParameter("uUsePlanarReflection", 1f)
            litMi.setParameter("uPlanarReflectionMaxLod", planarReflectionState.currentMaxLod)
            litMi.setParameter(
                "uPlanarReflectionMatrix",
                MaterialInstance.FloatElement.MAT4,
                planarReflectionState.currentMatrix,
                0,
                1,
            )
        }

        val decision = shadowState.updateLitMaterialAvailability(
            hasLitMaterial = true,
            isUnderwater = frameState.underwaterApplied,
        )
        applyShadowDecision(entity, decision)
        return true
    }

    /**
     * Detach [waterLitMi] from [entity] (switching back to unlit [waterMi] with `receiveShadows(false)`
     * when above water) and destroy the `water_lit.mat` [MaterialInstance] so [Materials] can safely
     * unload `water_lit` on a runtime downgrade to `DeviceTier.CONSTRAINED`.
     *
     * Must run on the Filament main thread. Returns `true` when [waterLitMi] was destroyed.
     */
    fun detachAndDestroyLitMaterial(entity: Int): Boolean {
        val litMi = waterLitMi ?: return false
        waterLitMi = null
        materials.unregisterAerialFogOnlyInstance(litMi)
        val decision = shadowState.updateLitMaterialAvailability(
            hasLitMaterial = false,
            isUnderwater = frameState.underwaterApplied,
        )
        applyShadowDecision(entity, decision)
        if (safeMaterialNativeObject(litMi) != 0L) {
            engine.destroyMaterialInstance(litMi)
        }
        return true
    }

    /**
     * Enable or disable Filament directional CSM shadow reception on [entity].
     * When enabled (and `water_lit.mat` is loaded), switches the above-water surface to [waterLitMi]
     * and sets `RenderableManager.setReceiveShadows(inst, true)`. Falls back to unlit [waterMi] with
     * `receiveShadows(false)` otherwise, and keeps underwater rendering on [underwaterMi].
     */
    fun setReceiveShadows(entity: Int, enabled: Boolean) {
        if (enabled && waterLitMi == null && materials.waterLit != null) {
            val _ = attachLitMaterialIfAvailable(entity)
        }
        val decision = shadowState.updateShadowPreference(
            requestedShadows = enabled,
            isUnderwater = frameState.underwaterApplied,
        )
        applyShadowDecision(entity, decision)
    }

    private fun applyShadowDecision(entity: Int, decision: WaterShadowSwitchDecision) {
        if (!decision.changed || entity == 0) return
        val inst = engine.renderableManager.getInstance(entity)
        if (inst != 0) {
            engine.renderableManager.setReceiveShadows(inst, decision.receiveShadows)
            if (!frameState.underwaterApplied) {
                engine.renderableManager.setMaterialInstanceAt(inst, 0, activeAboveWaterMi)
            }
        }
    }

    /**
     * Push all `water.mat` and `underwater.mat` uniforms for this sync, bind
     * normal maps via [resolveWaterNormalBind], and swap [entity]'s material
     * instance between [waterMi] and [underwaterMi] when [wantUnderwater] changes.
     */
    fun update(
        entity: Int,
        sample: EnvSample,
        camera: FloatArray,
        params: WaterSurfaceParams,
        wantUnderwater: Boolean,
    ) {
        val st = sample.state
        setAtmosphereUniforms(waterMi, sample)
        waterMi.setParameter("uFogColor", params.fogColorR, params.fogColorG, params.fogColorB)
        waterMi.setParameter("uFogDensity", params.fogDensity)
        waterMi.setParameter("uFresnelScale", params.fresnelScale)
        waterMi.setParameter("uFresnelOffset", params.fresnelOffset)
        val ld0 = st.lightDirection[0].toFloat()
        val ld1 = st.lightDirection[1].toFloat()
        val ld2 = st.lightDirection[2].toFloat()
        waterMi.setParameter("uLightDir", ld0, ld1, ld2)
        val lc0 = st.lightDiffuse[0].toFloat()
        val lc1 = st.lightDiffuse[1].toFloat()
        val lc2 = st.lightDiffuse[2].toFloat()
        waterMi.setParameter("uLightColor", lc0, lc1, lc2)
        val am = if (st.sunUp) st.sunAmbient else st.moonAmbient
        val am0 = am[0].toFloat()
        val am1 = am[1].toFloat()
        val am2 = am[2].toFloat()
        waterMi.setParameter("uSurfaceAmbient", am0, am1, am2)
        waterMi.setParameter("uTime", params.timeSeconds)
        waterMi.setParameter("uPixelAngle", params.pixelAngle)
        waterMi.setParameter("uWaterHeight", params.waterHeight)
        materials.applyDisplacers(
            waterMi,
            WaterPrimRender.cutsForLevel(params.displacers, params.waterHeight, params.displacerTarget),
        )
        waterMi.setParameter("uWaveDir1", params.waveDir1X, params.waveDir1Y)
        waterMi.setParameter("uWaveDir2", params.waveDir2X, params.waveDir2Y)
        waterMi.setParameter("uNormalScaleMap", params.normalScaleMapX, params.normalScaleMapY, params.normalScaleMapZ)
        waterMi.setParameter("uWaterBlend", params.waterBlend)
        waterMi.setParameter("uTurbulence", params.turbulence)
        waterMi.setParameter("uDynamicWaves", if (params.dynamicWaves) 1f else 0f)
        waterMi.setParameter("uCaustics", params.caustics)
        appliedCaustics = params.caustics
        bindNormalMaps(params.normalMapCurrent, params.normalMapNext)

        val rough = WaterGlint.glintRoughness(params.blurMultiplier)
        waterMi.setParameter("uRoughness", rough.toFloat())
        waterMi.setParameter("uReflectionLod", WaterGlint.probeLod(rough, DynamicCubemap.levelsFor()).toFloat())
        val spec = WaterGlint.waterSpecular(st.lightDiffuse, st.lightDirection)
        waterMi.setParameter("uSpecular", spec[0].toFloat(), spec[1].toFloat(), spec[2].toFloat())

        val eyeBelowWater = camera[2] < params.waterHeight
        val refraction = WaterPrimRefraction.resolve(
            params.refractionAbove,
            params.refractionBelow,
            params.refractionMode,
            params.refractionDepth,
            params.dispersion,
            eyeBelowWater,
        )
        waterMi.setParameter("uRefractionOffset", refraction.offsetScale)
        waterMi.setParameter("uRefractionEta", refraction.eta ?: 0f)
        waterMi.setParameter("uRefractionDispersion", refraction.dispersion)
        waterMi.setParameter("uRefractionDepth", refraction.depthMeters)
        val shoreFadeDepth = params.shoreFadeDepth.coerceAtLeast(0.05f)
        val shoreFoamDepth = params.shoreFoamDepth.coerceAtLeast(0.05f)
        val shoreFoamStrength = params.shoreFoamStrength.coerceIn(0f, 1f)
        val waveDisplacementScale = if (params.waveDisplacementScale.isFinite()) {
            params.waveDisplacementScale.coerceAtLeast(0f)
        } else {
            0f
        }
        val waterCameraFollowFlag = if (params.waterCameraFollow) 1f else 0f
        appliedWaveDisplacementScale = waveDisplacementScale
        appliedWaterCameraFollow = params.waterCameraFollow
        waterMi.setParameter("uShoreFadeDepth", shoreFadeDepth)
        waterMi.setParameter("uShoreFoamDepth", shoreFoamDepth)
        waterMi.setParameter("uShoreFoamStrength", shoreFoamStrength)
        waterMi.setParameter("uWaveDisplacementScale", waveDisplacementScale)
        waterMi.setParameter("uWaterCameraFollow", waterCameraFollowFlag)
        waterLitMi?.let { litMi ->
            setAtmosphereUniforms(litMi, sample)
            litMi.setParameter("uFogColor", params.fogColorR, params.fogColorG, params.fogColorB)
            litMi.setParameter("uFogDensity", params.fogDensity)
            litMi.setParameter("uFresnelScale", params.fresnelScale)
            litMi.setParameter("uFresnelOffset", params.fresnelOffset)
            litMi.setParameter("uLightDir", ld0, ld1, ld2)
            litMi.setParameter("uLightColor", lc0, lc1, lc2)
            litMi.setParameter("uSurfaceAmbient", am0, am1, am2)
            litMi.setParameter("uTime", params.timeSeconds)
            litMi.setParameter("uPixelAngle", params.pixelAngle)
            litMi.setParameter("uWaterHeight", params.waterHeight)
            materials.applyDisplacers(
                litMi,
                WaterPrimRender.cutsForLevel(params.displacers, params.waterHeight, params.displacerTarget),
            )
            litMi.setParameter("uWaveDir1", params.waveDir1X, params.waveDir1Y)
            litMi.setParameter("uWaveDir2", params.waveDir2X, params.waveDir2Y)
            litMi.setParameter("uNormalScaleMap", params.normalScaleMapX, params.normalScaleMapY, params.normalScaleMapZ)
            litMi.setParameter("uWaterBlend", params.waterBlend)
            litMi.setParameter("uTurbulence", params.turbulence)
            litMi.setParameter("uDynamicWaves", if (params.dynamicWaves) 1f else 0f)
            litMi.setParameter("uCaustics", params.caustics)
            litMi.setParameter("uRoughness", rough.toFloat())
            litMi.setParameter("uReflectionLod", WaterGlint.probeLod(rough, DynamicCubemap.levelsFor()).toFloat())
            litMi.setParameter("uSpecular", spec[0].toFloat(), spec[1].toFloat(), spec[2].toFloat())
            litMi.setParameter("uRefractionOffset", refraction.offsetScale)
            litMi.setParameter("uRefractionEta", refraction.eta ?: 0f)
            litMi.setParameter("uRefractionDispersion", refraction.dispersion)
            litMi.setParameter("uRefractionDepth", refraction.depthMeters)
            litMi.setParameter("uShoreFadeDepth", shoreFadeDepth)
            litMi.setParameter("uShoreFoamDepth", shoreFoamDepth)
            litMi.setParameter("uShoreFoamStrength", shoreFoamStrength)
            litMi.setParameter("uWaveDisplacementScale", waveDisplacementScale)
            litMi.setParameter("uWaterCameraFollow", waterCameraFollowFlag)
        }

        // Underwater uniforms ride every sync so the swap never shows stale values and overhead
        // wave displacement stays continuous with water.mat / water_lit.mat.
        underwaterMi.setParameter("uFogColor", params.fogColorR, params.fogColorG, params.fogColorB)
        underwaterMi.setParameter(
            "uFogDensity",
            WaterFog.modifiedWaterFogDensity(params.fogDensity.toDouble(), params.fogModifier, true).toFloat(),
        )
        underwaterMi.setParameter("uFogKS", WaterFog.waterFogKS(st.lightDirection[2]).toFloat())
        underwaterMi.setParameter("uWaterHeight", params.waterHeight)
        underwaterMi.setParameter("uSurfaceAmbient", am0, am1, am2)
        underwaterMi.setParameter("uLightColor", lc0, lc1, lc2)
        underwaterMi.setParameter("uLightDir", ld0, ld1, ld2)
        val volumetricFlag = if (params.volumetricLighting) 1f else 0f
        underwaterMi.setParameter("uVolumetric", volumetricFlag)
        appliedVolumetric = volumetricFlag
        underwaterMi.setParameter("uSnellStrength", params.snellStrength.coerceIn(0f, 1f))
        underwaterMi.setParameter("uSkyZenithColor", params.skyZenithR, params.skyZenithG, params.skyZenithB)
        underwaterMi.setParameter("uWaveDir1", params.waveDir1X, params.waveDir1Y)
        underwaterMi.setParameter("uWaveDir2", params.waveDir2X, params.waveDir2Y)
        underwaterMi.setParameter("uNormalScaleMap", params.normalScaleMapX, params.normalScaleMapY, params.normalScaleMapZ)
        underwaterMi.setParameter("uWaterBlend", params.waterBlend)
        underwaterMi.setParameter("uRefractionDistortion", resolveUnderwaterRefractionDistortion(params.refractionBelow))
        underwaterMi.setParameter("uTime", params.timeSeconds)
        underwaterMi.setParameter("uDynamicWaves", if (params.dynamicWaves) 1f else 0f)
        underwaterMi.setParameter("uWaveDisplacementScale", waveDisplacementScale)
        underwaterMi.setParameter("uWaterCameraFollow", waterCameraFollowFlag)
        setMeniscusFactor(params.meniscusFactor)

        if (wantUnderwater != frameState.underwaterApplied) {
            swapMaterialInstance(entity, wantUnderwater)
        }
        frameState.recordSync(
            waterHeight = params.waterHeight,
            refractionAbove = params.refractionAbove,
            refractionBelow = params.refractionBelow,
            refractionMode = params.refractionMode,
            refractionDepth = params.refractionDepth,
            dispersion = params.dispersion,
            eyeBelowWater = eyeBelowWater,
            underwaterApplied = wantUnderwater,
        )
    }

    /**
     * Lightweight per-frame uniform tick: updates `uTime` on [waterMi],
     * refreshes refraction uniforms when the camera crosses the water plane,
     * and swaps [entity] between [waterMi] and [underwaterMi] when
     * [wantUnderwater] changes. Camera position is read per-view in the shaders
     * via Filament's `getWorldCameraPosition()`.
     * Safely no-ops before the first [update] call and allocates nothing on the heap.
     */
    fun updateFrame(
        entity: Int,
        camera: FloatArray,
        timeSeconds: Float,
        waterHeight: Float = frameState.waterHeight,
        wantUnderwater: Boolean,
        meniscusFactor: Float? = null,
    ) {
        if (!frameState.hasParams) return
        if (meniscusFactor != null) {
            setMeniscusFactor(meniscusFactor)
        }
        frameState.applyFrame(
            cameraZ = camera[2],
            timeSeconds = timeSeconds,
            waterHeight = waterHeight,
            wantUnderwater = wantUnderwater,
            onWaterUniforms = { time ->
                waterMi.setParameter("uTime", time)
                waterLitMi?.setParameter("uTime", time)
                underwaterMi.setParameter("uTime", time)
            },
            onWaterHeightChanged = { resolvedHeight ->
                waterMi.setParameter("uWaterHeight", resolvedHeight)
                waterLitMi?.setParameter("uWaterHeight", resolvedHeight)
                underwaterMi.setParameter("uWaterHeight", resolvedHeight)
            },
            onRefractionChanged = { offsetScale, eta, dispersion, depthMeters ->
                waterMi.setParameter("uRefractionOffset", offsetScale)
                waterMi.setParameter("uRefractionEta", eta)
                waterMi.setParameter("uRefractionDispersion", dispersion)
                waterMi.setParameter("uRefractionDepth", depthMeters)
                waterLitMi?.setParameter("uRefractionOffset", offsetScale)
                waterLitMi?.setParameter("uRefractionEta", eta)
                waterLitMi?.setParameter("uRefractionDispersion", dispersion)
                waterLitMi?.setParameter("uRefractionDepth", depthMeters)
            },
            onSwapMaterial = { underwater ->
                swapMaterialInstance(entity, underwater)
            },
        )
    }

    /**
     * Push updated water-prim caustic (`uCaustics`) and underwater volumetric (`uVolumetric`)
     * uniforms immediately on policy transitions without running a full [update] sync. Allocates
     * nothing on the heap and skips redundant Filament uniform writes.
     */
    fun setWaterPrimEffects(caustics: Float, volumetricLighting: Boolean) {
        if (appliedCaustics != caustics) {
            appliedCaustics = caustics
            waterMi.setParameter("uCaustics", caustics)
            waterLitMi?.setParameter("uCaustics", caustics)
        }
        val volumetricFlag = if (volumetricLighting) 1f else 0f
        if (appliedVolumetric != volumetricFlag) {
            appliedVolumetric = volumetricFlag
            underwaterMi.setParameter("uVolumetric", volumetricFlag)
        }
    }

    private fun swapMaterialInstance(entity: Int, underwater: Boolean) {
        val inst = engine.renderableManager.getInstance(entity)
        if (inst != 0) {
            engine.renderableManager.setMaterialInstanceAt(inst, 0, if (underwater) underwaterMi else activeAboveWaterMi)
            engine.renderableManager.setReceiveShadows(inst, shadowState.effectiveReceiveShadows(underwater))
        }
    }

    private fun initWaveTableUniforms(mi: MaterialInstance) {
        mi.setParameter("uFrequency", 17.951958f, 12.566371f, 8.975979f, 15.707963f)
        mi.setParameter("uPhase", 1.73f, 0.64f, 1.27f, 0.9f)
        mi.setParameter("uAmplitude", 0.5f, 0.5f, 0.3f, 0.4f)
        mi.setParameter("uDirection01", 1f, 0.3f, 0.4f, 0.75f)
        mi.setParameter("uDirection23", -0.5f, 0.7f, 0.63f, -0.3f)
    }

    private fun initSurfaceDefaults(mi: MaterialInstance) {
        initWaveTableUniforms(mi)
        mi.setParameter("uNormalScale", 0.06f)
        mi.setParameter("uSunUp", 1f)
        mi.setParameter("uNormalMap", materials.white, materials.sampler)
        mi.setParameter("uNormalMap2", materials.white, materials.sampler)
        mi.setParameter("uUseNormalMap", 0f)
        mi.setParameter("uWaterBlend", 0f)
        mi.setParameter("uEnvironmentMap", materials.whiteCubemap, materials.sampler)
        mi.setParameter("uUseEnvironmentMap", 0f)
        mi.setParameter("uRefractionMap", materials.white, materials.clampLinearSampler)
        mi.setParameter("uRefractionDepthMap", materials.white, materials.shadowMapSampler)
        mi.setParameter("uUseRefraction", 0f)
        mi.setParameter("uUseRefractionDepth", 0f)
        mi.setParameter("uRefractionOffset", 0f)
        mi.setParameter("uRefractionEta", 0f)
        mi.setParameter("uRefractionDispersion", 0f)
        mi.setParameter("uRefractionDepth", 1f)
        mi.setParameter("uDynamicWaves", 1f)
        mi.setParameter("uTurbulence", 0f)
        mi.setParameter("uCaustics", 0f)
        mi.setParameter("uDisplacerCount", 0f)
        mi.setParameter("uRippleMap", materials.white, materials.clampLinearSampler)
        mi.setParameter("uRippleBounds", 0f, 0f, 0f, 0f)
        mi.setParameter("uUseRippleMap", 0f)
        mi.setParameter("uMeniscusFactor", 0f)
        mi.setParameter("uShoreFadeDepth", DEFAULT_SHORE_FADE_DEPTH_METERS)
        mi.setParameter("uShoreFoamDepth", DEFAULT_SHORE_FOAM_DEPTH_METERS)
        mi.setParameter("uShoreFoamStrength", DEFAULT_SHORE_FOAM_STRENGTH)
        mi.setParameter("uPlanarReflectionMap", materials.white, materials.clampLinearSampler)
        mi.setParameter("uUsePlanarReflection", 0f)
        mi.setParameter("uPlanarReflectionMaxLod", 0f)
        mi.setParameter("uPlanarReflectionMatrix", MaterialInstance.FloatElement.MAT4, IDENTITY_MATRIX_4X4, 0, 1)
        mi.setParameter("uWaveDisplacementScale", DEFAULT_WAVE_DISPLACEMENT_SCALE)
        mi.setParameter("uWaterCameraFollow", 0f)
    }

    /** Readiness-gated normal-map bind via [resolveWaterNormalBind] (supports both cross-fades and single-map prims). */
    private fun bindNormalMaps(currentId: UUID, nextId: UUID) {
        val resolved = resolveWaterNormalTextures(
            currentId = currentId,
            nextId = nextId,
            getTexture = { id, allowCompactRgb565 ->
                gpuTextures.get(id, allowCompactRgb565 = allowCompactRgb565)
            },
            peekResidentTexture = { id, allowCompactRgb565 ->
                gpuTextures.peekResident(id, allowCompactRgb565 = allowCompactRgb565)
            },
        )
        val cur = resolved.currentTexture
        val nxt = resolved.nextTexture
        val bind = resolved.bind
        if (bind.useNormalMap) {
            val curTex = cur!!.texture
            val nxtTex = (nxt ?: cur).texture
            if (appliedNormalMap != bind.currentId || appliedNormalMapTex !== curTex) {
                waterMi.setParameter("uNormalMap", curTex, materials.sampler)
                waterLitMi?.setParameter("uNormalMap", curTex, materials.sampler)
                underwaterMi.setParameter("uNormalMap", curTex, materials.sampler)
                appliedNormalMap = bind.currentId
                appliedNormalMapTex = curTex
            }
            if (appliedNormalMap2 != bind.nextId || appliedNormalMap2Tex !== nxtTex) {
                waterMi.setParameter("uNormalMap2", nxtTex, materials.sampler)
                waterLitMi?.setParameter("uNormalMap2", nxtTex, materials.sampler)
                underwaterMi.setParameter("uNormalMap2", nxtTex, materials.sampler)
                appliedNormalMap2 = bind.nextId
                appliedNormalMap2Tex = nxtTex
            }
            if (!normalMapEnabled) {
                waterMi.setParameter("uUseNormalMap", 1f)
                waterLitMi?.setParameter("uUseNormalMap", 1f)
                underwaterMi.setParameter("uUseNormalMap", 1f)
                normalMapEnabled = true
            }
        } else if (normalMapEnabled) {
            waterMi.setParameter("uNormalMap", materials.white, materials.sampler)
            waterMi.setParameter("uNormalMap2", materials.white, materials.sampler)
            waterMi.setParameter("uUseNormalMap", 0f)
            waterLitMi?.setParameter("uNormalMap", materials.white, materials.sampler)
            waterLitMi?.setParameter("uNormalMap2", materials.white, materials.sampler)
            waterLitMi?.setParameter("uUseNormalMap", 0f)
            underwaterMi.setParameter("uNormalMap", materials.white, materials.sampler)
            underwaterMi.setParameter("uNormalMap2", materials.white, materials.sampler)
            underwaterMi.setParameter("uUseNormalMap", 0f)
            normalMapEnabled = false
            appliedNormalMap = null
            appliedNormalMapTex = null
            appliedNormalMap2 = null
            appliedNormalMap2Tex = null
        }
    }

    /** Record all texture UUIDs currently bound to water normal-map samplers. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        appliedNormalMap?.let { out += it }
        appliedNormalMap2?.let { out += it }
    }

    /** Rebind `uNormalMap` and `uNormalMap2` using the updated [Materials.sampler]. */
    fun rebindNormalMapSamplers() {
        if (safeMaterialNativeObject(waterMi) == 0L) return
        val litMi = waterLitMi?.takeIf { safeMaterialNativeObject(it) != 0L }
        val uwMi = underwaterMi.takeIf { safeMaterialNativeObject(it) != 0L }
        rebindWaterNormalMapSlots(
            normalMapTex = appliedNormalMapTex,
            normalMap2Tex = appliedNormalMap2Tex,
            fallbackTexture = materials.white,
            isTextureAlive = { safeTextureNativeObject(it) != 0L },
            bindNormalMap = { tex ->
                waterMi.setParameter("uNormalMap", tex, materials.sampler)
                litMi?.setParameter("uNormalMap", tex, materials.sampler)
                uwMi?.setParameter("uNormalMap", tex, materials.sampler)
            },
            bindNormalMap2 = { tex ->
                waterMi.setParameter("uNormalMap2", tex, materials.sampler)
                litMi?.setParameter("uNormalMap2", tex, materials.sampler)
                uwMi?.setParameter("uNormalMap2", tex, materials.sampler)
            },
        )
    }

    /** Rebind or safely unbind normal-map samplers referencing [oldTexture] before Filament destroys it. */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) {
        if (appliedNormalMapTex === oldTexture || appliedNormalMap2Tex === oldTexture) {
            val target = replacement ?: materials.white
            if (appliedNormalMapTex === oldTexture) {
                waterMi.setParameter("uNormalMap", target, materials.sampler)
                waterLitMi?.setParameter("uNormalMap", target, materials.sampler)
                underwaterMi.setParameter("uNormalMap", target, materials.sampler)
                appliedNormalMapTex = replacement
                if (replacement == null) appliedNormalMap = null
            }
            if (appliedNormalMap2Tex === oldTexture) {
                waterMi.setParameter("uNormalMap2", target, materials.sampler)
                waterLitMi?.setParameter("uNormalMap2", target, materials.sampler)
                underwaterMi.setParameter("uNormalMap2", target, materials.sampler)
                appliedNormalMap2Tex = replacement
                if (replacement == null) appliedNormalMap2 = null
            }
            if (replacement == null && normalMapEnabled) {
                waterMi.setParameter("uUseNormalMap", 0f)
                waterLitMi?.setParameter("uUseNormalMap", 0f)
                underwaterMi.setParameter("uUseNormalMap", 0f)
                normalMapEnabled = false
            }
        }
    }

    /** Destroy `water.mat`, optional `water_lit.mat`, and `underwater.mat` material instances cleanly. */
    fun destroy() {
        materials.unregisterAerialFogOnlyInstance(waterMi)
        waterLitMi?.let { materials.unregisterAerialFogOnlyInstance(it) }
        engine.destroyMaterialInstance(waterMi)
        waterLitMi?.let { engine.destroyMaterialInstance(it) }
        engine.destroyMaterialInstance(underwaterMi)
    }

    companion object {
        /** Default depth (meters) over which shorelines smoothly feather into the behind-water scene. */
        const val DEFAULT_SHORE_FADE_DEPTH_METERS: Float = 0.35f

        /** Default depth (meters) below which procedural shallow-water shoreline foam appears. */
        const val DEFAULT_SHORE_FOAM_DEPTH_METERS: Float = 0.65f

        /** Default intensity scalar `[0..1]` for procedural shallow-water shoreline foam. */
        const val DEFAULT_SHORE_FOAM_STRENGTH: Float = 0.55f

        /** Default vertex wave displacement scale (`0.0` keeps water prims & constrained devices flat). */
        const val DEFAULT_WAVE_DISPLACEMENT_SCALE: Float = 0f

        /** Region water vertex wave displacement scale on [DeviceTier.CONSTRAINED]. */
        const val CONSTRAINED_WAVE_DISPLACEMENT_SCALE: Float = RegionWaterMeshPolicy.CONSTRAINED_WAVE_DISPLACEMENT_SCALE

        /** Region water vertex wave displacement scale on [DeviceTier.STANDARD] (moderate swells). */
        const val STANDARD_WAVE_DISPLACEMENT_SCALE: Float = RegionWaterMeshPolicy.STANDARD_WAVE_DISPLACEMENT_SCALE

        /** Region water vertex wave displacement scale on [DeviceTier.HIGH_END] (full swells). */
        const val HIGH_END_WAVE_DISPLACEMENT_SCALE: Float = RegionWaterMeshPolicy.HIGH_END_WAVE_DISPLACEMENT_SCALE

        /** Resolve region water vertex wave displacement scale for [deviceTier]. */
        fun waveDisplacementScaleForTier(deviceTier: DeviceTier): Float = RegionWaterMeshPolicy.resolve(deviceTier = deviceTier).waveDisplacementScale

        private val IDENTITY_MATRIX_4X4: FloatArray = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }
}

/**
 * Pure-Kotlin identity-gated binding state for planar water reflection parameters
 * (`uPlanarReflectionMap`, `uUsePlanarReflection`, `uPlanarReflectionMatrix`,
 * `uPlanarReflectionMaxLod`), generic over [T] so pure-JVM unit tests can verify change detection,
 * matrix updates, `maxLod` clamping, and null unbinding without Filament JNI.
 */
internal class WaterPlanarReflectionBindingState<T : Any> {
    var currentTexture: T? = null
        private set
    val currentMatrix: FloatArray = FloatArray(16)
    var hasCurrentMatrix: Boolean = false
        private set
    var currentMaxLod: Float = 0f
        private set

    /** True when a valid planar water reflection texture and 4x4 projection-view matrix are bound. */
    val hasBoundReflection: Boolean
        get() = currentTexture != null && hasCurrentMatrix

    /**
     * Update the planar reflection binding state.
     * Returns `true` when the effective binding changed and live water material instances must be
     * updated; returns `false` on a redundant no-op bind.
     */
    fun update(
        texture: T?,
        reflectionMatrix: FloatArray?,
        maxLod: Float = 0f,
    ): Boolean {
        val valid = texture != null && reflectionMatrix != null && reflectionMatrix.size >= 16
        val effectiveTexture = if (valid) texture else null
        val effectiveMatrix = if (valid) reflectionMatrix else null
        val safeMaxLod = if (valid && maxLod.isFinite()) maxLod.coerceAtLeast(0f) else 0f

        val unchanged = effectiveTexture === currentTexture &&
            (effectiveMatrix != null) == hasCurrentMatrix &&
            kotlin.math.abs(safeMaxLod - currentMaxLod) < 1e-4f &&
            (effectiveMatrix == null || matricesClose(currentMatrix, effectiveMatrix))
        if (unchanged) return false

        currentTexture = effectiveTexture
        currentMaxLod = safeMaxLod
        if (effectiveMatrix != null) {
            effectiveMatrix.copyInto(currentMatrix, destinationOffset = 0, startIndex = 0, endIndex = 16)
            hasCurrentMatrix = true
        } else {
            hasCurrentMatrix = false
        }
        return true
    }

    private fun matricesClose(a: FloatArray, b: FloatArray): Boolean {
        for (i in 0 until 16) {
            if (kotlin.math.abs(a[i] - b[i]) > 1e-5f) return false
        }
        return true
    }
}

internal data class WaterShadowSwitchDecision(
    val changed: Boolean,
    val useLitWater: Boolean,
    val receiveShadows: Boolean,
)

/**
 * Pure-Kotlin state machine governing `water.mat` vs `water_lit.mat` selection and
 * `RenderableManager.setReceiveShadows` toggling for a water entity.
 */
internal class WaterShadowSwitchState(
    hasLitMaterial: Boolean,
) {
    var hasLitMaterial: Boolean = hasLitMaterial
        private set
    var requestedShadows: Boolean = false
        private set
    var useLitWater: Boolean = false
        private set

    fun effectiveReceiveShadows(isUnderwater: Boolean): Boolean = !isUnderwater && useLitWater

    fun updateLitMaterialAvailability(
        hasLitMaterial: Boolean,
        isUnderwater: Boolean,
    ): WaterShadowSwitchDecision {
        this.hasLitMaterial = hasLitMaterial
        return evaluate(isUnderwater)
    }

    fun updateShadowPreference(
        requestedShadows: Boolean,
        isUnderwater: Boolean,
    ): WaterShadowSwitchDecision {
        this.requestedShadows = requestedShadows
        return evaluate(isUnderwater)
    }

    private fun evaluate(isUnderwater: Boolean): WaterShadowSwitchDecision {
        val wantLit = requestedShadows && hasLitMaterial
        if (wantLit == useLitWater) {
            return WaterShadowSwitchDecision(
                changed = false,
                useLitWater = useLitWater,
                receiveShadows = effectiveReceiveShadows(isUnderwater),
            )
        }
        useLitWater = wantLit
        return WaterShadowSwitchDecision(
            changed = true,
            useLitWater = useLitWater,
            receiveShadows = effectiveReceiveShadows(isUnderwater),
        )
    }
}

/**
 * Resolve the screen-space UV distortion scalar (`uRefractionDistortion`) for `underwater.mat`
 * from EEP/prim `refractionBelow`. Non-finite or negative values clamp to `0f` and large prim
 * values cap at `0.35f` so wave-normal refraction never pulls edge pixels across the viewport.
 */
internal fun resolveUnderwaterRefractionDistortion(refractionBelow: Float): Float = if (refractionBelow.isFinite()) refractionBelow.coerceIn(0f, 0.35f) else 0f

internal data class UnderwaterRefractionBindResult<T : Any>(
    val boundTexture: T,
    val useRefraction: Float,
    val changed: Boolean,
)

/**
 * Pure-Kotlin helper resolving the `underwaterMi` refraction texture and `uUseRefraction` flag
 * (`1f` when a live refraction target is bound, `0f` with [fallbackTexture] when disabled or
 * unbound on constrained devices).
 */
internal fun <T : Any> resolveUnderwaterRefractionBind(
    requestedColor: T?,
    appliedColor: T?,
    fallbackTexture: T,
): UnderwaterRefractionBindResult<T> {
    val decision = resolveRefractionTextureBind(
        requestedColor = requestedColor,
        appliedColor = appliedColor,
        requestedDepth = null,
        appliedDepth = null,
    )
    return UnderwaterRefractionBindResult(
        boundTexture = decision.colorTexture ?: fallbackTexture,
        useRefraction = if (decision.useRefraction) 1f else 0f,
        changed = decision.colorChanged,
    )
}

internal data class RefractionBindDecision<T : Any>(
    val colorChanged: Boolean,
    val colorTexture: T?,
    val useRefraction: Boolean,
    val depthChanged: Boolean,
    val depthTexture: T?,
    val useRefractionDepth: Boolean,
)

internal fun <T : Any> resolveEffectiveRefractionDepthTexture(
    colorTexture: T?,
    depthTexture: T?,
): T? = if (colorTexture != null) depthTexture else null

/**
 * Pure-Kotlin identity-gated resolver for coupled refraction color and depth texture binds.
 * Whenever [requestedColor] is `null`, the effective depth texture is forced to `null` so
 * unbinding refraction color always unbinds `uRefractionDepthMap` cleanly as well.
 */
internal fun <T : Any> resolveRefractionTextureBind(
    requestedColor: T?,
    appliedColor: T?,
    requestedDepth: T?,
    appliedDepth: T?,
): RefractionBindDecision<T> {
    val colorBind = resolveEnvironmentMapBind(requestedColor, appliedColor)
    val effectiveDepth = resolveEffectiveRefractionDepthTexture(requestedColor, requestedDepth)
    val depthBind = resolveEnvironmentMapBind(effectiveDepth, appliedDepth)
    return RefractionBindDecision(
        colorChanged = colorBind.changed,
        colorTexture = requestedColor,
        useRefraction = requestedColor != null,
        depthChanged = depthBind.changed,
        depthTexture = effectiveDepth,
        useRefractionDepth = effectiveDepth != null,
    )
}

internal data class ResolvedWaterNormalTextures<T : Any>(
    val bind: WaterNormalBind,
    val currentTexture: T?,
    val nextTexture: T?,
)

/**
 * Fetch and readiness-resolve water normal-map textures with RGB565 compaction disabled so
 * 5-6-5 quantization never corrupts tangent-space wave normals under adaptive memory pressure.
 */
internal fun <T : Any> resolveWaterNormalTextures(
    currentId: UUID,
    nextId: UUID,
    getTexture: (id: UUID, allowCompactRgb565: Boolean) -> T?,
    peekResidentTexture: (id: UUID, allowCompactRgb565: Boolean) -> T?,
): ResolvedWaterNormalTextures<T> {
    val curFetched = getTexture(currentId, false)
    val nxt = if (nextId != currentId) getTexture(nextId, false) else curFetched
    val cur = if (nextId != currentId) peekResidentTexture(currentId, false) else nxt
    val bind = resolveWaterNormalBind(currentId, nextId, cur != null, nxt != null)
    return ResolvedWaterNormalTextures(
        bind = bind,
        currentTexture = cur,
        nextTexture = nxt,
    )
}

internal fun <T : Any> rebindWaterNormalMapSlots(
    normalMapTex: T?,
    normalMap2Tex: T?,
    fallbackTexture: T,
    isTextureAlive: (T) -> Boolean = { true },
    bindNormalMap: (T) -> Unit,
    bindNormalMap2: (T) -> Unit,
) {
    bindNormalMap(normalMapTex?.takeIf(isTextureAlive) ?: fallbackTexture)
    bindNormalMap2(normalMap2Tex?.takeIf(isTextureAlive) ?: fallbackTexture)
}

/**
 * Pure-Kotlin per-frame animation state for [WaterMaterialDriver]: caches the
 * latest 1 Hz refraction parameters and water level, drives allocation-free
 * per-frame `uTime` updates, refreshes refraction uniforms only
 * when the camera crosses the water plane, and tracks the active material
 * variant (`water.mat` vs `underwater.mat`).
 */
internal class WaterFrameAnimationState {
    var hasParams: Boolean = false
        private set
    var waterHeight: Float = 0f
        private set
    var underwaterApplied: Boolean = false
        private set
    var lastRefractionEyeBelow: Boolean = false
        private set

    private var refractionAbove: Float = 0f
    private var refractionBelow: Float = 0f
    private var refractionMode: RefractionMode? = null
    private var refractionDepth: Float? = null
    private var dispersion: Float? = null
    private var refractionInitialized: Boolean = false

    fun recordSync(
        waterHeight: Float,
        refractionAbove: Float,
        refractionBelow: Float,
        refractionMode: RefractionMode?,
        refractionDepth: Float?,
        dispersion: Float?,
        eyeBelowWater: Boolean,
        underwaterApplied: Boolean,
    ) {
        this.hasParams = true
        this.waterHeight = waterHeight
        this.refractionAbove = refractionAbove
        this.refractionBelow = refractionBelow
        this.refractionMode = refractionMode
        this.refractionDepth = refractionDepth
        this.dispersion = dispersion
        this.lastRefractionEyeBelow = eyeBelowWater
        this.refractionInitialized = true
        this.underwaterApplied = underwaterApplied
    }

    inline fun applyFrame(
        cameraZ: Float,
        timeSeconds: Float,
        waterHeight: Float = this.waterHeight,
        wantUnderwater: Boolean,
        onWaterUniforms: (timeSeconds: Float) -> Unit,
        onWaterHeightChanged: (waterHeight: Float) -> Unit = {},
        onRefractionChanged: (offsetScale: Float, eta: Float, dispersion: Float, depthMeters: Float) -> Unit,
        onSwapMaterial: (underwater: Boolean) -> Unit,
    ) {
        if (!hasParams) return
        onWaterUniforms(timeSeconds)
        if (waterHeight != this.waterHeight) {
            this.waterHeight = waterHeight
            onWaterHeightChanged(waterHeight)
        }
        val eyeBelowWater = cameraZ < waterHeight
        if (!refractionInitialized || eyeBelowWater != lastRefractionEyeBelow) {
            lastRefractionEyeBelow = eyeBelowWater
            refractionInitialized = true
            val resolvedMode = refractionMode ?: RefractionMode.SIMPLE
            val offsetScale = (if (eyeBelowWater) refractionBelow else refractionAbove).coerceIn(0f, 3f)
            val depthMeters = (refractionDepth ?: WaterPrimRefraction.DEFAULT_DEPTH_METERS).coerceIn(0.1f, 50f)
            val resolvedDispersion = (dispersion ?: 0f).coerceIn(0f, 1f)
            val eta = if (resolvedMode == RefractionMode.IOR) {
                if (eyeBelowWater) WaterPrimRefraction.IOR else 1f / WaterPrimRefraction.IOR
            } else {
                0f
            }
            onRefractionChanged(offsetScale, eta, resolvedDispersion, depthMeters)
        }
        if (wantUnderwater != underwaterApplied) {
            underwaterApplied = wantUnderwater
            onSwapMaterial(wantUnderwater)
        }
    }
}

/**
 * Pure-Kotlin per-prim state tracking raw authored `caustics` / `volumetricLighting` alongside
 * the last-uploaded effective values so policy transitions (tier, preset, Battery Saver, thermal
 * throttling, or conserve budget) immediately zero or restore uniforms with zero heap allocation.
 */
internal class WaterPrimEffectsUniformState {
    var rawCaustics: Float = 0f
        private set
    var rawVolumetricLighting: Boolean = false
        private set
    var appliedCaustics: Float = 0f
        private set
    var appliedVolumetricLighting: Boolean = false
        private set
    var hasSynced: Boolean = false
        private set

    fun recordSync(
        rawCaustics: Float?,
        rawVolumetricLighting: Boolean?,
        effectsEnabled: Boolean,
    ) {
        val sanitizedCaustics = WaterPrimEffectsPolicy.sanitizeCaustics(rawCaustics)
        val authoredVolumetric = rawVolumetricLighting == true
        this.rawCaustics = sanitizedCaustics
        this.rawVolumetricLighting = authoredVolumetric
        this.appliedCaustics = WaterPrimEffectsPolicy.resolveCaustics(sanitizedCaustics, effectsEnabled)
        this.appliedVolumetricLighting = WaterPrimEffectsPolicy.resolveVolumetricLighting(authoredVolumetric, effectsEnabled)
        this.hasSynced = true
    }

    inline fun applyPolicy(
        effectsEnabled: Boolean,
        onEffectsChanged: (caustics: Float, volumetricLighting: Boolean) -> Unit,
    ) {
        if (!hasSynced) return
        val nextCaustics = WaterPrimEffectsPolicy.resolveCaustics(rawCaustics, effectsEnabled)
        val nextVolumetric = WaterPrimEffectsPolicy.resolveVolumetricLighting(rawVolumetricLighting, effectsEnabled)
        if (nextCaustics != appliedCaustics || nextVolumetric != appliedVolumetricLighting) {
            appliedCaustics = nextCaustics
            appliedVolumetricLighting = nextVolumetric
            onEffectsChanged(nextCaustics, nextVolumetric)
        }
    }
}
