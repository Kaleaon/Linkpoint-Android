package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightState

/**
 * Map the resolved client-only studio light onto the GLES point-light
 * uniform array. The GLES shaders attenuate point lights by
 * (1 - d / radius)^2 scaled by the uniform intensity, where prim lights
 * carry SL intensity (1.0 = full). The studio light's candela scale is
 * normalized so the default intensity equals one full prim light; the
 * thermal cap and the user maximum then read as fractions/multiples of
 * that. Radius is the resolver's falloff distance.
 */
internal fun glesStudioLightUniform(resolved: ResolvedStudioLight): GlesLightUniform =
    GlesLightUniform(
        x = resolved.position.x,
        y = resolved.position.y,
        z = resolved.position.z,
        radius = resolved.falloffMeters,
        r = resolved.colorR,
        g = resolved.colorG,
        b = resolved.colorB,
        intensity = resolved.intensityCandela / StudioLightState.DEFAULT_INTENSITY_CANDELA,
    )

/**
 * Merge the studio light into the budgeted prim-light selection. The
 * studio light is the user's own portrait light, so it reserves the
 * first slot and prim lights fill the rest; the result never exceeds
 * [maxLights], and a zero budget yields no lights at all (the caller
 * must not claim a thermal cap for a light that was not emitted).
 */
internal fun mergeGlesStudioLight(
    selected: List<GlesLightUniform>,
    studio: GlesLightUniform?,
    maxLights: Int,
): List<GlesLightUniform> {
    if (maxLights <= 0) return emptyList()
    if (studio == null) return selected.take(maxLights)
    return (listOf(studio) + selected).take(maxLights)
}
