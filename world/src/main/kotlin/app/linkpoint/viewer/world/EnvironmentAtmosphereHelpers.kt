package app.linkpoint.viewer.world

import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentCameraExposurePlan
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.core.scene.exposureLuminanceProxy
import com.google.android.filament.Camera
import com.google.android.filament.LightManager
import com.google.android.filament.MaterialInstance
import kotlin.math.abs

/** Float3 helper for the atmosphere uniforms below. */
internal fun f3(a: DoubleArray) = floatArrayOf(a[0].toFloat(), a[1].toFloat(), a[2].toFloat())

/**
 * The shared atmosphere uniforms (the `uBlueHorizon` … `uSunMoonGlow`
 * parameters all the .mat files take): the sky, cloud and water materials
 * all take the same block from the same sample — and the water-prim
 * instances take it too — so one function binds it everywhere and the
 * four can never disagree.
 */
internal fun setAtmosphereUniforms(mi: MaterialInstance, s: EnvSample) {
    val sky = s.sky
    val st = s.state
    fun v(name: String, a: DoubleArray) {
        val f = f3(a)
        mi.setParameter(name, f[0], f[1], f[2])
    }
    v("uBlueHorizon", sky.blueHorizon)
    v("uBlueDensity", sky.blueDensity)
    v("uAmbient", sky.ambient)
    v("uSunlight", sky.sunlightColor)
    v("uGlow", sky.glow)
    v("uLightNorm", st.lightDirection)
    mi.setParameter("uHazeHorizon", sky.hazeHorizon.toFloat())
    mi.setParameter("uHazeDensity", sky.hazeDensity.toFloat())
    mi.setParameter("uDensityMultiplier", sky.densityMultiplier.toFloat())
    mi.setParameter("uMaxY", sky.maxY.toFloat())
    mi.setParameter("uCloudShadow", sky.cloudShadow.toFloat())
    mi.setParameter("uSunUp", if (st.sunUp) 1f else 0f)
    mi.setParameter("uSunMoonGlow", st.sunMoonGlowFactor.toFloat())
}

/**
 * Resolve EEP v2 `sun_brightness`-scaled directional light intensity attenuated by
 * [horizonIntensityFactor] (in `[0f, 1f]`, fading through `0f` at `sunDir[2] == 0.0` so
 * the single CSM directional light swaps between sun and moon without a shadow snap).
 */
internal fun resolveHorizonAttenuatedSunIntensity(
    sky: Sky,
    baseSunIntensity: Float,
    lightningBoost: Float,
    horizonIntensityFactor: Float = 1f,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
): Float {
    val safeHorizonFactor = if (horizonIntensityFactor.isFinite()) horizonIntensityFactor.coerceIn(0f, 1f) else 1f
    val rawTarget = FilamentRenderPolicy.resolveSunLightIntensity(
        sky = sky,
        baseSunIntensity = baseSunIntensity,
        lightningBoost = lightningBoost,
        visualComfort = visualComfort,
    )
    return rawTarget * safeHorizonFactor
}

/** Convenience overload deriving both [Sky] and `horizonLightIntensityFactor` from [sample]. */
internal fun resolveHorizonAttenuatedSunIntensity(
    sample: EnvSample,
    baseSunIntensity: Float,
    lightningBoost: Float,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
): Float = resolveHorizonAttenuatedSunIntensity(
    sky = sample.sky,
    baseSunIntensity = baseSunIntensity,
    lightningBoost = lightningBoost,
    horizonIntensityFactor = sample.state.horizonLightIntensityFactor.toFloat(),
    visualComfort = visualComfort,
)

/**
 * Update the Filament directional sun light direction/color (when [lighting] is provided) and
 * EEP v2 `sun_brightness`-scaled intensity (attenuated by [horizonIntensityFactor] near
 * `sunDir[2] == 0.0`), returning the newly applied intensity.
 *
 * When [visualComfort] enables sky/lightning smoothing and [dtSeconds] > 0, ramps large
 * directional sun intensity jumps smoothly across frames via
 * [VisualComfortSettings.slewLimitSunIntensity].
 */
internal fun applyDirectionalSunLight(
    lm: LightManager,
    sunEntity: Int,
    sample: EnvSample,
    baseSunIntensity: Float,
    lightningBoost: Float,
    previousIntensity: Float,
    lighting: Lighting? = null,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
    dtSeconds: Float = 0f,
): Float = applyDirectionalSunLight(
    lm = lm,
    sunEntity = sunEntity,
    sky = sample.sky,
    baseSunIntensity = baseSunIntensity,
    lightningBoost = lightningBoost,
    previousIntensity = previousIntensity,
    lighting = lighting,
    visualComfort = visualComfort,
    dtSeconds = dtSeconds,
    horizonIntensityFactor = sample.state.horizonLightIntensityFactor.toFloat(),
)

/**
 * Update the Filament directional sun light direction/color (when [lighting] is provided) and
 * EEP v2 `sun_brightness`-scaled intensity (attenuated by [horizonIntensityFactor] near
 * `sunDir[2] == 0.0`), returning the newly applied intensity.
 *
 * When [visualComfort] enables sky/lightning smoothing and [dtSeconds] > 0, ramps large
 * directional sun intensity jumps smoothly across frames via
 * [VisualComfortSettings.slewLimitSunIntensity].
 */
internal fun applyDirectionalSunLight(
    lm: LightManager,
    sunEntity: Int,
    sky: Sky,
    baseSunIntensity: Float,
    lightningBoost: Float,
    previousIntensity: Float,
    lighting: Lighting? = null,
    visualComfort: VisualComfortSettings = VisualComfortSettings.OFF,
    dtSeconds: Float = 0f,
    horizonIntensityFactor: Float = 1f,
): Float {
    val sunInst = lm.getInstance(sunEntity)
    if (sunInst == 0) return previousIntensity
    if (lighting != null) {
        lm.setDirection(sunInst, -lighting.lightDir[0], -lighting.lightDir[1], -lighting.lightDir[2])
        lm.setColor(sunInst, lighting.lightColor[0], lighting.lightColor[1], lighting.lightColor[2])
    }
    val rawTarget = resolveHorizonAttenuatedSunIntensity(
        sky = sky,
        baseSunIntensity = baseSunIntensity,
        lightningBoost = lightningBoost,
        horizonIntensityFactor = horizonIntensityFactor,
        visualComfort = visualComfort,
    )
    val target = if (visualComfort.smoothSkyLightningEnabled && dtSeconds > 0f && previousIntensity > 0f) {
        VisualComfortSettings.slewLimitSunIntensity(
            current = previousIntensity,
            target = rawTarget,
            dtSeconds = dtSeconds,
            maxDeltaPerSecond = visualComfort.maxSunIntensitySlewPerSecond,
        )
    } else {
        rawTarget
    }
    if (lighting == null || abs(target - previousIntensity) > 1e-4f) {
        lm.setIntensity(sunInst, target)
    }
    return target
}

/** Update [adaptiveExposure] with EEP v2 exposure bounds and return the new EV compensation. */
internal fun updateAdaptiveExposureForSky(
    adaptiveExposure: AdaptiveExposure,
    enabled: Boolean,
    lighting: Lighting,
    dtSeconds: Float,
    sky: Sky,
    look: CinematicLookSettings,
    luminanceProxyOverride: Float? = null,
): Float {
    if (!enabled) {
        adaptiveExposure.reset()
        return 0f
    }
    val b = FilamentRenderPolicy.resolveEepCameraExposureBounds(sky, look)
    val luminanceProxy = luminanceProxyOverride ?: exposureLuminanceProxy(lighting.ambient, lighting.lightColor)
    return adaptiveExposure.update(
        luminanceProxy,
        dtSeconds,
        b.minEv,
        b.maxEv,
        b.offsetEv,
    )
}

/** Resolve and apply Filament `Camera.setExposure` for EEP v2 + adaptive exposure when changed. */
internal fun applyCameraExposureForSky(
    camera: Camera,
    previousPlan: FilamentCameraExposurePlan?,
    adaptiveExposureEnabled: Boolean,
    adaptiveExposureEv: Float,
    dofEnabled: Boolean,
    look: CinematicLookSettings,
    sky: Sky,
): FilamentCameraExposurePlan? {
    val safeLook = look.sanitized()
    val plan = FilamentRenderPolicy.resolveCameraExposure(
        adaptiveExposureEnabled,
        adaptiveExposureEv,
        dofEnabled,
        safeLook.dofApertureFStop,
        FilamentRenderPolicy.resolveEepCameraExposureBounds(sky, safeLook),
    )
    if (!FilamentRenderPolicy.shouldUpdateCameraExposure(previousPlan, plan)) return previousPlan
    camera.setExposure(plan.aperture, plan.shutterSpeed, plan.sensitivity)
    return plan
}
