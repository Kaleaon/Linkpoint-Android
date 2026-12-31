package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.sunShadowsEnabled

/**
 * Pure-Kotlin eligibility policy determining which deferred OpenGL ES shader programs should be
 * warmed up for the active ES capability, [RenderTierPolicy], and [shadowDetail] setting.
 *
 * Mirrors [RenderTierPolicy.filterWarmupMaterialNames] and Filament's
 * `Materials.selectCoreWarmupMaterialNames` with zero Android GL dependencies so host JVM unit
 * tests can verify every tier, ES version, and shadow configuration matrix.
 */
data class GlesShaderWarmupPolicy(
    val preferEs3: Boolean,
    val tierPolicy: RenderTierPolicy = RenderTierPolicy.STANDARD,
    val shadowDetail: Int = 1,
) {
    /** True when directional sun shadow shaders can run on the active GL context, tier, and setting. */
    val shadowsEligible: Boolean
        get() = preferEs3 && sunShadowsEnabled(shadowDetail) && tierPolicy.maxSunShadowCascades > 0

    /** True when optional post-FX passes (bloom, god rays, weather precipitation) are permitted on this tier. */
    val optionalPostFxEligible: Boolean
        get() = !tierPolicy.capOptionalPostFx && tierPolicy.tier != DeviceTier.CONSTRAINED

    /** True when offscreen bloom/composite can run (requires ES 3.0 and optional post-FX eligibility). */
    val postBloomEligible: Boolean
        get() = preferEs3 && optionalPostFxEligible

    /** True when ES 3.0 STANDARD extended PBR shaders (`PRIM_LIT_EXT`, `RIGGED_MESH_EXT`) are eligible. */
    val extendedPbrEligible: Boolean
        get() = preferEs3 && tierPolicy.tier != DeviceTier.CONSTRAINED

    /** Returns whether [id] should be warmed up by [GlesShaderLibrary.warmUpNext]. */
    fun isEligibleForWarmup(id: GlesShaderProgramId): Boolean = when (id) {
        GlesShaderProgramId.SHADOW_DEPTH,
        GlesShaderProgramId.SHADOW_RIGGED,
        GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        GlesShaderProgramId.SHADOW_RIGGED_MASKED,
        -> shadowsEligible

        GlesShaderProgramId.POST_BLOOM -> postBloomEligible

        // Extended PBR variants are lazily compiled on first draw to avoid shader warmup hitches
        // in scenes without extended PBR materials.
        GlesShaderProgramId.PRIM_LIT_EXT,
        GlesShaderProgramId.RIGGED_MESH_EXT,
        -> false

        GlesShaderProgramId.GOD_RAYS,
        GlesShaderProgramId.WEATHER_PRECIP,
        -> optionalPostFxEligible

        else -> true
    }

    /** Returns the ordered subset of [programs] eligible for deferred warmup under this policy. */
    fun selectDeferredWarmupPrograms(
        programs: List<GlesShaderProgramId> = GlesShaderLibrary.DEFERRED_PROGRAMS,
    ): List<GlesShaderProgramId> = programs.filter(::isEligibleForWarmup)

    companion object {
        fun resolve(
            preferEs3: Boolean,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            shadowDetail: Int = 1,
        ): GlesShaderWarmupPolicy = GlesShaderWarmupPolicy(
            preferEs3 = preferEs3,
            tierPolicy = RenderTierPolicy.forTier(deviceTier),
            shadowDetail = shadowDetail,
        )
    }
}
