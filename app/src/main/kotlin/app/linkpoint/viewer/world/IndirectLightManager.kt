package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.Scene
import com.google.android.filament.Texture

/**
 * Dynamic-sky IBL, step 2 — the app side of the Lumiya P3 session-31 splice.
 *
 * Builds the scene's [IndirectLight] from the EnvSample.shIrradiance the core computes per
 * environment sample, and rebuilds it only when the sky actually moved: the quantized
 * fingerprint ([DynamicSH.fingerprint]) covers the SH plus the intensity, mirroring Lumiya's
 * rebuild-on-apply (FilamentEnvironment + its controller). The intensity comes from the
 * ambient ([DynamicSH.iblIntensity]) — the same Lighting.ambient the EnvironmentRenderer
 * already updates from the sample, so the IBL dims at night exactly when the flat ambient
 * does. The reflections cubemap and the skybox stay the fixed noon-sky assets — regenerating
 * those from the sky is the next dynamic-IBL step, not this one. (Step 3 did it:
 * DynamicCubemap + ReflectionsManager; this line stays as the step-2 record.)
 *
 * Honest limit, recorded here so nobody mistakes this for a visible change yet: every
 * material in the materials folder is `shadingModel : unlit` with the viewer's own lighting
 * model (ambient + one directional term via Lighting), so a scene IndirectLight has no
 * consumer in the world renderer today. This manager keeps the live IBL attached and
 * following the day cycle so the lit-material path (Phase 4 PBR, design §6/§8) lights
 * correctly the moment a lit material lands — and the rebuild/change-detection behaviour
 * is verifiable now (WorldStats.iblRebuilds) instead of being debugged alongside the
 * first lit material.
 * No device/emulator exists in this sandbox, so on-screen IBL behaviour is unverified
 * (standing fact); what is verified is the compile against the pinned Filament 1.81.0 API
 * and the core-side fingerprint/intensity pins.
 *
 * REFLECTIONS — step 3 of the splice hands this manager the cubemap texture
 * ([ReflectionsManager]) through [update]: the Builder takes it at build time (the Java
 * API has no post-hoc attach — Builder.reflections only), so a new reflections texture
 * forces a rebuild even when the SH fingerprint did not move.
 */
class IndirectLightManager {
    private var indirectLight: IndirectLight? = null
    private var lastFingerprint: Long? = null
    private var lastReflections: Texture? = null

    /** True while a scene IndirectLight is attached (false before the first build / after destroy). */
    val installed: Boolean get() = indirectLight != null

    /** Rebuilds since creation (surfaced as WorldStats.iblRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Applies one environment sample's IBL. Returns true when the IndirectLight was rebuilt
     * (fingerprint moved, or the reflections texture changed); false when the sky was
     * unchanged and the existing light stands. [sh] is the pre-scaled irradiance SH in
     * IndirectLight.Builder.irradiance(3, sh) order (EnvSample.shIrradiance); [ambient]
     * is the sample's ambient (Lighting.ambient). [reflections] is the cubemap texture
     * from [ReflectionsManager] (null while unavailable): the Builder takes it at build
     * time — the Java API has no post-hoc attach — so a new texture forces a rebuild.
     */
    fun update(engine: Engine, scene: Scene, sh: FloatArray, ambient: FloatArray, reflections: Texture? = null): Boolean {
        val intensity = DynamicSH.iblIntensity(ambient)
        val fp = DynamicSH.fingerprint(sh, intensity)
        if (fp == lastFingerprint && reflections === lastReflections) return false
        val oldLight = indirectLight
        val builder = IndirectLight.Builder()
            .irradiance(3, sh)
            .intensity(intensity)
        if (reflections != null) builder.reflections(reflections)
        val newLight = builder.build(engine)
        indirectLight = newLight
        scene.indirectLight = newLight
        oldLight?.let { engine.destroyIndirectLight(it) }
        lastFingerprint = fp
        lastReflections = reflections
        rebuilds++
        return true
    }

    fun destroy(engine: Engine, scene: Scene) {
        scene.indirectLight = null
        indirectLight?.let { engine.destroyIndirectLight(it) }
        indirectLight = null
        lastFingerprint = null
        lastReflections = null
    }
}
