package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState

/**
 * Map a resolved client-only studio light onto the GLES point-light
 * uniform array. The GLES shaders evaluate Second Life legacy distance
 * attenuation with packed falloff `falloff * DEFERRED_LIGHT_FALLOFF`,
 * using [LightParams.DEFAULT]'s calibrated falloff (`0.75`) so the
 * studio light matches a full SL prim light at default intensity.
 * Radius is the resolver's falloff distance.
 */
internal fun glesStudioLightUniform(resolved: ResolvedStudioLight): GlesLightUniform = GlesLightUniform(
    x = resolved.position.x,
    y = resolved.position.y,
    z = resolved.position.z,
    radius = resolved.falloffMeters,
    r = resolved.colorR,
    g = resolved.colorG,
    b = resolved.colorB,
    intensity = resolved.intensityCandela / StudioLightState.DEFAULT_INTENSITY_CANDELA,
    falloff = LightParams.DEFAULT.falloff,
)

/**
 * Priority order for GLES studio light slots when the device's point-light
 * budget (`maxLights`) is smaller than 3: Key first, then Rim, then Fill.
 */
internal fun glesStudioLightPriority(slot: StudioLightSlot): Int = when (slot) {
    StudioLightSlot.KEY -> 0
    StudioLightSlot.RIM -> 1
    StudioLightSlot.FILL -> 2
}

/**
 * Order resolved studio lights in GLES priority order (`Key`, `Rim`, `Fill`) and
 * truncate to at most `minOf(StudioLightState.MAX_SLOTS, maxLights)`.
 */
internal fun prioritizeGlesStudioLights(
    studioLights: List<ResolvedStudioLight>,
    maxLights: Int,
): List<ResolvedStudioLight> {
    if (maxLights <= 0 || studioLights.isEmpty()) return emptyList()
    val limit = minOf(StudioLightState.MAX_SLOTS, maxLights)
    return studioLights
        .sortedBy { glesStudioLightPriority(it.slot) }
        .take(limit)
}

/**
 * Merge up to three studio lights into the budgeted prim-light selection.
 * Studio lights are prioritized in `Key`, `Rim`, `Fill` order ahead of prim
 * lights; the result never exceeds [maxLights], and a zero budget yields no
 * lights at all (the caller must not claim a thermal cap for lights that were
 * not emitted).
 */
internal fun mergeGlesStudioLight(
    selected: List<GlesLightUniform>,
    studioLights: List<ResolvedStudioLight>,
    maxLights: Int,
): List<GlesLightUniform> {
    if (maxLights <= 0) return emptyList()
    val prioritized = prioritizeGlesStudioLights(studioLights, maxLights)
    if (prioritized.isEmpty()) return selected.take(maxLights)
    val studioUniforms = prioritized.map { glesStudioLightUniform(it) }
    val remaining = (maxLights - studioUniforms.size).coerceAtLeast(0)
    return if (remaining == 0) studioUniforms else studioUniforms + selected.take(remaining)
}

/**
 * Single-light overload retained for convenience when merging a single studio uniform.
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
