package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.EnvSample
import com.google.android.filament.Engine
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture

/**
 * Dynamic-sky IBL, step 3 — the reflections cubemap and the skybox, regenerated from the
 * resolved sky (the dynamic form of the Lumiya P3 sessions 29–30 splice).
 *
 * Owns the scene's cubemap Texture and the Skybox built from it. [update] renders the
 * sample's sky into a [DynamicCubemap] (the same analytic sky the SH is projected
 * from), uploads it as a mip-mapped R11F_G11F_B10F cubemap, and builds a Skybox from
 * the same texture — but only when the sky actually moved, gated on the same
 * [DynamicSH.fingerprint] the IndirectLight rebuild uses, so the reflections, the
 * skybox and the irradiance SH all change on the same sync.
 *
 * The manager takes ownership of the scene skybox from construction: the flat-colour
 * skybox the WorldRenderer starts with is destroyed when the first cubemap skybox is
 * installed, and [destroy] tears the current skybox down before its texture (a Skybox
 * does not own its texture — Lumiya session 30). The WorldRenderer keeps calling
 * setColor on the flat skybox only while [installed] is false.
 *
 * Never throws from [update]: an unsupported format or a failed upload leaves the
 * previous skybox (or the flat colour) in place and returns false, so a device that
 * cannot do R11F_G11F_B10F cubemaps still renders. showSun is explicitly false: the
 * sun and moon discs are already baked into the generated cubemap (the sky function's
 * glow) and drawn by the sky dome, so a second Filament-drawn sun would double them —
 * and this scene has no SUN light for it to use anyway. Skybox intensity is omitted:
 * it is ignored while an IndirectLight is set on the scene.
 *
 * Honest limits, same as the rest of this splice: the cubemap's mip chain is a
 * box-filtered approximation of cmgen's roughness convolution (see DynamicCubemap),
 * and the face orientation (V-flip) is device-pending — the mapping is pinned in the
 * core tests as written. No device/emulator exists in this sandbox, so on-screen
 * reflections/skybox behaviour is unverified (standing fact); what is verified is the
 * core generation, the compile against the pinned Filament 1.53.4 API, and the
 * change-detection behaviour (WorldStats.reflectionsRebuilds).
 */
class ReflectionsManager(initialSkybox: Skybox?) {
    private var texture: Texture? = null
    private var retiredTexture: Texture? = null
    private var skybox: Skybox? = initialSkybox
    private var lastFingerprint: Long? = null
    private var formatChecked = false
    private var formatSupported = false

    /** The live world skybox currently owned by this manager (flat-colour or cubemap), or null after [destroy]. */
    val activeSkybox: Skybox? get() = skybox

    /** The cubemap texture feeding IndirectLight.reflections, or null while unavailable. */
    val reflections: Texture? get() = texture

    /** True once a cubemap skybox has replaced the initial flat-colour skybox. */
    val installed: Boolean get() = texture != null

    /** Cubemap rebuilds since creation (surfaced as WorldStats.reflectionsRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Applies one environment sample's reflections. Returns true when the cubemap (and
     * the skybox built from it) was rebuilt; false when the sky was unchanged, the
     * format is unsupported, or the build failed. [ambient] is the sample's ambient
     * (Lighting.ambient) — the same value the IBL intensity is derived from, so the
     * fingerprint here and in [IndirectLightManager] agree. The intensity is the
     * probe-scale-aware one ([DynamicSH.iblIntensity] with the sample sky's
     * `reflectionProbeAmbiance`, design §6 E-6 remainder, session 262), so a probe
     * scale move rebuilds the cubemap skybox on the same sync as the IndirectLight.
     */
    fun update(
        engine: Engine,
        scene: Scene,
        sample: EnvSample,
        ambient: FloatArray,
        attachToScene: Boolean = true,
    ): Boolean {
        val fp = DynamicSH.fingerprint(sample.shIrradiance, DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance))
        if (fp == lastFingerprint) return false
        if (!formatChecked) {
            formatSupported = Texture.isTextureFormatSupported(engine, Texture.InternalFormat.R11F_G11F_B10F)
            formatChecked = true
        }
        if (!formatSupported) return false
        val cubemap = DynamicCubemap.generate(sample.sky, sample.state)
        val newTexture = buildTexture(engine, cubemap) ?: return false
        val newSkybox = try {
            Skybox.Builder().environment(newTexture).showSun(false).build(engine)
        } catch (e: Exception) {
            engine.destroyTexture(newTexture)
            return false
        }
        // Install: point the scene at the new skybox first (when not overridden by a
        // studio backdrop), then destroy the old skybox. Defer destroying the old texture
        // until after consumers (water, IndirectLight) have switched to the new texture
        // via destroyRetired(engine).
        val oldSkybox = skybox
        val oldTexture = texture
        skybox = newSkybox
        texture = newTexture
        if (attachToScene) {
            scene.skybox = newSkybox
        }
        oldSkybox?.let { engine.destroySkybox(it) }
        retiredTexture?.let { engine.destroyTexture(it) }
        retiredTexture = oldTexture
        lastFingerprint = fp
        rebuilds++
        return true
    }

    /** Destroys a replaced reflections cubemap once all consumers have rebound. */
    fun destroyRetired(engine: Engine) {
        retiredTexture?.let { engine.destroyTexture(it) }
        retiredTexture = null
    }

    /**
     * Flag-off path (design §6 "Dynamic sky lighting"): tears the cubemap skybox and
     * its texture down and installs a fresh flat-colour skybox from [sky]
     * (Lighting.sky), exposed via [activeSkybox] so the caller can keep calling setColor
     * on it while the flag is off. Resets the fingerprint, so the next [update] after the
     * flag comes back on rebuilds from scratch. The manager keeps owning the flat skybox:
     * a later [update] destroys it when the first cubemap skybox installs, exactly as it
     * did the WorldRenderer's original flat skybox. When [attachToScene] is false (e.g.
     * while a studio backdrop overrides the world sky), `scene.skybox` is left untouched.
     */
    fun uninstall(engine: Engine, scene: Scene, sky: FloatArray, attachToScene: Boolean = true) {
        val flat = Skybox.Builder().color(sky[0], sky[1], sky[2], 1f).build(engine)
        val oldSkybox = skybox
        val oldTexture = texture
        skybox = flat
        texture = null
        if (attachToScene) {
            scene.skybox = flat
        }
        oldSkybox?.let { engine.destroySkybox(it) }
        oldTexture?.let { engine.destroyTexture(it) }
        destroyRetired(engine)
        lastFingerprint = null
    }

    /**
     * Uploads one generated cubemap as a mip-mapped SAMPLER_CUBEMAP texture, one face at
     * a time through the 3D `setImage` overload (zoffset is the face index, depth is 1).
     *
     * History: on Filament 1.53.4 this used the all-faces
     * `setImage(engine, level, buffer, faceOffsets)` overload (`nSetImageCubemap`),
     * because 1.53.4's JNI `nSetImage3D` shifts the passed `height` right by `level`
     * when computing `PixelBufferDescriptor.sizeInBytes`, which halves the buffer size
     * at level 1 and aborts in `FTexture::setImage` with a buffer-overflow precondition.
     * Filament 1.81 removed the face-offsets overload from the Java API entirely, and
     * its APIGEN-generated JNI layer takes the buffer size from the NIO buffer instead
     * of computing it — the double-shift no longer exists, so the per-face path is
     * safe again (and is the only cubemap upload path 1.81 exposes).
     * Returns null on any failure, destroying a half-built texture first; never throws.
     */
    private fun buildTexture(engine: Engine, cubemap: DynamicCubemap.Cubemap): Texture? {
        val texture = try {
            Texture.Builder()
                .width(cubemap.size).height(cubemap.size).levels(cubemap.levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .usage(Texture.Usage.SAMPLEABLE)
                .build(engine)
        } catch (e: Exception) {
            return null
        }
        try {
            for (level in 0 until cubemap.levels) {
                val size = cubemap.levelSize(level)
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    texture.uploadImage(
                        engine, level, 0, 0, face, size, size, 1,
                        cubemap.faceBuffer(level, face),
                        Texture.Format.RGB, Texture.Type.UINT_10F_11F_11F_REV,
                    )
                }
            }
        } catch (e: Exception) {
            engine.destroyTexture(texture)
            return null
        }
        return texture
    }

    fun destroy(engine: Engine, scene: Scene) {
        scene.skybox = null
        skybox?.let { engine.destroySkybox(it) }
        skybox = null
        texture?.let { engine.destroyTexture(it) }
        texture = null
        destroyRetired(engine)
        lastFingerprint = null
    }
}
