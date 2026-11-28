package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.Scene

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
 * those from the sky is the next dynamic-IBL step, not this one.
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
 * (standing fact); what is verified is the compile against the pinned Filament 1.53.4 API
 * and the core-side fingerprint/intensity pins.
 */
class IndirectLightManager {
    private var indirectLight: IndirectLight? = null
    private var lastFingerprint: Long? = null

    /** Rebuilds since creation (surfaced as WorldStats.iblRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Applies one environment sample's IBL. Returns true when the IndirectLight was rebuilt
     * (fingerprint moved); false when the sky was unchanged and the existing light stands.
     * [sh] is the pre-scaled irradiance SH in IndirectLight.Builder.irradiance(3, sh) order
     * (EnvSample.shIrradiance); [ambient] is the sample's ambient (Lighting.ambient).
     */
    fun update(engine: Engine, scene: Scene, sh: FloatArray, ambient: FloatArray): Boolean {
        val intensity = DynamicSH.iblIntensity(ambient)
        val fp = DynamicSH.fingerprint(sh, intensity)
        if (fp == lastFingerprint) return false
        indirectLight?.let { engine.destroyIndirectLight(it) }
        indirectLight = IndirectLight.Builder()
            .irradiance(3, sh)
            .intensity(intensity)
            .build(engine)
        scene.indirectLight = indirectLight
        lastFingerprint = fp
        rebuilds++
        return true
    }

    fun destroy(engine: Engine, scene: Scene) {
        indirectLight?.let { engine.destroyIndirectLight(it) }
        indirectLight = null
        scene.indirectLight = null
        lastFingerprint = null
    }
}
