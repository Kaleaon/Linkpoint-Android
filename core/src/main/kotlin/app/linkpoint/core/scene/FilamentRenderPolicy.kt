package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings

/**
 * Resolved Filament 1.81 post-processing & bloom configuration.
 *
 * Pure Kotlin model in `:core` so unit tests can pin Filament's bloom/highlight/post-process
 * guards independently of Android JNI bindings.
 */
data class FilamentPostProcessPlan(
    val postProcessingEnabled: Boolean,
    val bloomEnabled: Boolean,
    val bloomStrength: Float,
    val bloomResolution: Int,
    val bloomLevels: Int,
    val bloomThreshold: Boolean,
    val bloomHighlightClamp: Float,
    val bloomAnamorphism: Float,
    val bloomLensFlare: Boolean,
    val bloomAdditive: Boolean,
    val toneMappingLabel: String,
)

/**
 * Resolved Filament 1.81 `View.FogOptions` configuration.
 *
 * Linkpoint world space is Z-up, whereas Filament's built-in `View.FogOptions` assumes Y-up
 * (`worldPosition.y - fog.height`) and applies across unlit/device-domain layers. Therefore
 * view fog is disabled by default (underwater fog is already handled in Z-up shaders) and,
 * even when explicitly enabled for diagnostics, disables Y-up height falloff, IBL fog color
 * injection, and radial in-scattering so it cannot create a screen-covering white haze oval.
 */
data class FilamentViewFogPlan(
    val enabled: Boolean,
    val distance: Float,
    val cutOffDistance: Float,
    val maximumOpacity: Float,
    val density: Float,
    val height: Float,
    val heightFalloff: Float,
    val inScatteringStart: Float,
    val inScatteringSize: Float,
    val fogColorFromIbl: Boolean,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
)

/**
 * Pure policy resolvers for Filament-specific post-processing, atmospheric view fog,
 * and reversed-Z sky-dome clipping invariants.
 */
object FilamentRenderPolicy {
    /**
     * Filament 1.81 uses a reversed-Z depth buffer (`1.0` = near plane, `0.0` = far plane).
     * Sky-dome, cloud, star, and aurora shaders must pin clip-space Z to `0.0` (far plane),
     * NEVER `clip.w` (`z/w = 1.0`, near plane).
     */
    const val REVERSED_Z_FAR_PLANE_NDC: Float = 0.0f

    /** Maximum highlight radiance fed into Filament's bloom mip chain to prevent white-oval blowouts. */
    const val MAX_BLOOM_HIGHLIGHT_CLAMP: Float = 4.0f

    /** Upper bound on Filament additive bloom strength so bright skies/faces never veil the viewport. */
    const val MAX_FILAMENT_BLOOM_STRENGTH: Float = 0.28f

    /** Tighter 3-level Gaussian pyramid keeps glow localized on emissive prims instead of filling the screen. */
    const val SAFE_FILAMENT_BLOOM_LEVELS: Int = GLOW_FILAMENT_LEVELS_MIN

    /** Conservative cap on additive crepuscular god-ray intensity in Filament so it cannot wash out the screen. */
    const val MAX_FILAMENT_GOD_RAYS_STRENGTH: Float = 0.45f

    /**
     * Resolve safe Filament post-processing and bloom options from viewer glow settings,
     * Aurora frame parameters, and live 3D diagnostic overrides.
     */
    fun resolvePostProcess(
        glowOn: Boolean,
        auroraSettings: AuroraRenderSettings,
        auroraFrame: AuroraAtmosphereFrame?,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): FilamentPostProcessPlan {
        val requestedStrength = auroraFrame?.bloomStrength ?: auroraSettings.bloomStrength
        val bloomActive = glowOn &&
            filter.showFilamentBloom &&
            auroraSettings.bloomStrength > 0.01f &&
            requestedStrength > 0.01f
        if (!bloomActive) {
            return FilamentPostProcessPlan(
                postProcessingEnabled = false,
                bloomEnabled = false,
                bloomStrength = 0f,
                bloomResolution = glowBufferResolution(GLOW_RESOLUTION_POW_DEFAULT),
                bloomLevels = SAFE_FILAMENT_BLOOM_LEVELS,
                bloomThreshold = true,
                bloomHighlightClamp = MAX_BLOOM_HIGHLIGHT_CLAMP,
                bloomAnamorphism = 1.0f,
                bloomLensFlare = false,
                bloomAdditive = true,
                toneMappingLabel = "OFF",
            )
        }
        val safeStrength = (requestedStrength * 0.35f).coerceIn(0.02f, MAX_FILAMENT_BLOOM_STRENGTH)
        val base = resolveGlowBloom(enabled = true, settings = GlowSettings(strength = safeStrength))
        return FilamentPostProcessPlan(
            postProcessingEnabled = true,
            bloomEnabled = true,
            bloomStrength = base.strength.coerceAtMost(MAX_FILAMENT_BLOOM_STRENGTH),
            bloomResolution = base.resolution.coerceAtMost(384),
            bloomLevels = SAFE_FILAMENT_BLOOM_LEVELS,
            bloomThreshold = true,
            bloomHighlightClamp = MAX_BLOOM_HIGHLIGHT_CLAMP,
            bloomAnamorphism = 1.0f,
            bloomLensFlare = false,
            bloomAdditive = base.blendAdditive,
            toneMappingLabel = "LINEAR",
        )
    }

    /**
     * Resolve Filament `View.FogOptions`.
     *
     * Disabled by default for Z-up worlds (`filter.showFilamentViewFog == false`) and always
     * disabled underwater (where dedicated Z-up water-fog shaders handle attenuation). When
     * explicitly enabled via Diagnostics, enforces Z-up-safe parameters: `heightFalloff = 0f`,
     * `fogColorFromIbl = false`, and `inScatteringSize = -1f`.
     */
    fun resolveViewFog(
        auroraFrame: AuroraAtmosphereFrame,
        drawDistanceMeters: Float,
        cameraFar: Float,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): FilamentViewFogPlan {
        val enabled = filter.showFilamentViewFog && !auroraFrame.underwater && auroraFrame.fogDensity > 0.0005f
        if (!enabled) {
            return FilamentViewFogPlan(
                enabled = false,
                distance = 0f,
                cutOffDistance = Float.POSITIVE_INFINITY,
                maximumOpacity = 0f,
                density = 0f,
                height = 0f,
                heightFalloff = 0f,
                inScatteringStart = 0f,
                inScatteringSize = -1f,
                fogColorFromIbl = false,
                colorR = 0f,
                colorG = 0f,
                colorB = 0f,
            )
        }
        return FilamentViewFogPlan(
            enabled = true,
            distance = 36f,
            cutOffDistance = (drawDistanceMeters * 1.10f).coerceIn(64f, (cameraFar - 40f).coerceAtLeast(64f)),
            maximumOpacity = (auroraFrame.fogDensity * 14f).coerceIn(0.04f, 0.45f),
            density = (auroraFrame.fogDensity * 0.25f).coerceIn(0.0005f, 0.012f),
            // Filament View.FogOptions treats `height` as world Y; disable height falloff so
            // Z-up region movement along Y never saturates fog density.
            height = 0f,
            heightFalloff = 0f,
            inScatteringStart = 0f,
            inScatteringSize = -1f,
            // Never inject bright HDR IBL cubemap radiance into fog color.
            fogColorFromIbl = false,
            colorR = auroraFrame.fogHorizonColor.getOrElse(0) { 0.6f }.coerceIn(0f, 1f),
            colorG = auroraFrame.fogHorizonColor.getOrElse(1) { 0.7f }.coerceIn(0f, 1f),
            colorB = auroraFrame.fogHorizonColor.getOrElse(2) { 0.85f }.coerceIn(0f, 1f),
        )
    }

    /** Effective dynamic resolution enablement combining user graphics setting and diagnostic filter. */
    fun resolveDynamicResolutionEnabled(
        userEnabled: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): Boolean = userEnabled && filter.enableDynamicResolution

    /** Bounded Filament god-ray strength that respects diagnostic isolation and avoids white-oval washout. */
    fun resolveGodRaysStrength(
        rawStrength: Float,
        showSky: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): Float {
        if (!showSky || !filter.showSky || !filter.showGodRays || filter.isolatedLocalId != null) return 0f
        if (!rawStrength.isFinite() || rawStrength <= 0.005f) return 0f
        return (rawStrength * 0.65f).coerceIn(0f, MAX_FILAMENT_GOD_RAYS_STRENGTH)
    }

    /** Bounded Filament sky-aurora strength respecting live diagnostic toggles. */
    fun resolveSkyAuroraStrength(
        rawStrength: Float,
        showSky: Boolean,
        filter: RenderDebugFilter = RenderDebugFilter(),
    ): Float {
        if (!showSky || !filter.showSky || !filter.showSkyAurora || filter.isolatedLocalId != null) return 0f
        if (!rawStrength.isFinite() || rawStrength <= 0.005f) return 0f
        return rawStrength.coerceIn(0f, 1f)
    }
}
