package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.scene.FilamentCameraExposurePlan
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture
import com.google.android.filament.View
import java.nio.ByteBuffer

/**
 * Shared Filament three-point studio lighting rig used by offline studio renderers
 * ([OfflineBuildStudioRenderer] and [OfflineDressingRoomRenderer]).
 *
 * Uses a single directional key light (Filament's per-scene limit), point fill and rim lights
 * placed opposite their preset directions, and an [IndirectLight] with diffuse SH irradiance plus
 * a prefiltered studio reflections cubemap.
 */
internal class OfflineStudioLightingRig(
    keyLightEntity: Int = 0,
    fillLightEntity: Int = 0,
    rimLightEntity: Int = 0,
    indirectLight: IndirectLight? = null,
    reflectionsCubemap: Texture? = null,
    skybox: Skybox? = null,
) {
    internal var indirectLight: IndirectLight? = indirectLight
        private set
    internal var reflectionsCubemap: Texture? = reflectionsCubemap
        private set
    internal var skybox: Skybox? = skybox
        private set
    internal var keyLightEntity: Int = keyLightEntity
        private set
    internal var fillLightEntity: Int = fillLightEntity
        private set
    internal var rimLightEntity: Int = rimLightEntity
        private set

    fun apply(
        engine: Engine,
        scene: Scene?,
        materials: Materials?,
        preset: DressingRoomLightingPreset,
        castKeyShadows: Boolean = false,
        shadowMapSize: Int = DEFAULT_STUDIO_SHADOW_MAP_SIZE,
        shadowFarMeters: Float = DEFAULT_STUDIO_SHADOW_FAR_METERS,
        pointLightCenterX: Float = 0f,
        pointLightCenterY: Float = 0f,
        pointLightCenterZ: Float = DressingRoomCameraState.DEFAULT_TARGET_Z,
    ) {
        val sc = scene ?: return
        destroy(engine, sc)

        val em = EntityManager.get()
        keyLightEntity = em.create()
        val keyShadowOptions = buildStudioKeyShadowOptions(
            mapSize = shadowMapSize,
            shadowFarMeters = shadowFarMeters,
        )
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(preset.keyColor[0], preset.keyColor[1], preset.keyColor[2])
            .intensity(preset.keyIntensity)
            .direction(preset.keyDirection[0], preset.keyDirection[1], preset.keyDirection[2])
            .shadowOptions(keyShadowOptions)
            .castShadows(castKeyShadows)
            .build(engine, keyLightEntity)
        sc.addEntity(keyLightEntity)

        val rig = resolveStudioPointLightRig(
            preset = preset,
            centerZ = pointLightCenterZ,
            centerX = pointLightCenterX,
            centerY = pointLightCenterY,
        )
        fillLightEntity = em.create()
        LightManager.Builder(LightManager.Type.POINT)
            .position(rig.fillLight.position.x, rig.fillLight.position.y, rig.fillLight.position.z)
            .color(rig.fillLight.colorR, rig.fillLight.colorG, rig.fillLight.colorB)
            .intensity(rig.fillLight.intensityLumens)
            .falloff(rig.fillLight.falloffMeters)
            .castShadows(false)
            .build(engine, fillLightEntity)
        sc.addEntity(fillLightEntity)

        rimLightEntity = em.create()
        LightManager.Builder(LightManager.Type.POINT)
            .position(rig.rimLight.position.x, rig.rimLight.position.y, rig.rimLight.position.z)
            .color(rig.rimLight.colorR, rig.rimLight.colorG, rig.rimLight.colorB)
            .intensity(rig.rimLight.intensityLumens)
            .falloff(rig.rimLight.falloffMeters)
            .castShadows(false)
            .build(engine, rimLightEntity)
        sc.addEntity(rimLightEntity)

        reflectionsCubemap = buildStudioReflectionsTexture(engine, preset)
        val irradianceSh = computeStudioIrradianceSh(preset)
        val indirectBuilder = IndirectLight.Builder()
            .irradiance(3, irradianceSh)
            .intensity(STUDIO_INDIRECT_LIGHT_INTENSITY)
            .let { builder ->
                val cubemap = reflectionsCubemap
                if (cubemap != null) builder.reflections(cubemap) else builder
            }
        indirectLight = indirectBuilder.build(engine)
        sc.indirectLight = indirectLight

        skybox = Skybox.Builder()
            .color(
                preset.backdropRgba[0],
                preset.backdropRgba[1],
                preset.backdropRgba[2],
                preset.backdropRgba[3],
            )
            .build(engine)
        sc.skybox = skybox

        materials?.relight(
            Lighting(
                lightDir = floatArrayOf(-preset.keyDirection[0], -preset.keyDirection[1], -preset.keyDirection[2]),
                lightColor = preset.keyColor,
                ambient = preset.ambientSh,
            ),
        )
    }

    /**
     * Updates key directional light shadow casting and single-cascade [LightManager.ShadowOptions]
     * in-place without rebuilding the cubemap or skybox when render quality changes dynamically.
     */
    fun setKeyLightShadows(
        engine: Engine,
        enabled: Boolean,
        shadowMapSize: Int = DEFAULT_STUDIO_SHADOW_MAP_SIZE,
        shadowFarMeters: Float = DEFAULT_STUDIO_SHADOW_FAR_METERS,
    ) {
        val keyEntity = keyLightEntity
        if (keyEntity == 0) return
        val lm = engine.lightManager
        val inst = lm.getInstance(keyEntity)
        if (inst == 0) return
        if (enabled) {
            lm.setShadowOptions(
                inst,
                buildStudioKeyShadowOptions(
                    mapSize = shadowMapSize,
                    shadowFarMeters = shadowFarMeters,
                ),
            )
        }
        lm.setShadowCaster(inst, enabled)
    }

    /**
     * Repositions [fillLightEntity] and [rimLightEntity] around `(centerX, centerY, centerZ)`
     * in-place via [LightManager.setPosition] without rebuilding the reflections cubemap,
     * indirect light, or skybox.
     */
    fun setPointLightCenter(
        engine: Engine,
        preset: DressingRoomLightingPreset,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
    ) {
        if (!centerX.isFinite() || !centerY.isFinite() || !centerZ.isFinite()) return
        val fillEntity = fillLightEntity
        val rimEntity = rimLightEntity
        if (fillEntity == 0 && rimEntity == 0) return
        val rig = resolveStudioPointLightRig(
            preset = preset,
            centerZ = centerZ,
            centerX = centerX,
            centerY = centerY,
        )
        val lm = engine.lightManager
        if (fillEntity != 0) {
            val fillInst = lm.getInstance(fillEntity)
            if (fillInst != 0) {
                lm.setPosition(
                    fillInst,
                    rig.fillLight.position.x,
                    rig.fillLight.position.y,
                    rig.fillLight.position.z,
                )
            }
        }
        if (rimEntity != 0) {
            val rimInst = lm.getInstance(rimEntity)
            if (rimInst != 0) {
                lm.setPosition(
                    rimInst,
                    rig.rimLight.position.x,
                    rig.rimLight.position.y,
                    rig.rimLight.position.z,
                )
            }
        }
    }

    private fun buildStudioReflectionsTexture(
        engine: Engine,
        preset: DressingRoomLightingPreset,
    ): Texture? {
        val cubemap = generateStudioReflectionsCubemap(preset)
        val supportsR11G11B10 = runCatching {
            Texture.isTextureFormatSupported(engine, Texture.InternalFormat.R11F_G11F_B10F)
        }.getOrDefault(false)

        if (supportsR11G11B10) {
            val hdrTexture = buildStudioReflectionsTextureWithFormat(
                engine = engine,
                cubemap = cubemap,
                internalFormat = Texture.InternalFormat.R11F_G11F_B10F,
                uploadFormat = Texture.Format.RGB,
                uploadType = Texture.Type.UINT_10F_11F_11F_REV,
                packLevel = { level -> cubemap.levelBuffer(level) },
            )
            if (hdrTexture != null) return hdrTexture
        }

        val rgbaTexture = buildStudioReflectionsTextureWithFormat(
            engine = engine,
            cubemap = cubemap,
            internalFormat = Texture.InternalFormat.RGBA8,
            uploadFormat = Texture.Format.RGBA,
            uploadType = Texture.Type.UBYTE,
            packLevel = { level -> packStudioCubemapLevelRgba8(cubemap, level) },
        )
        if (rgbaTexture == null) {
            Log.w(TAG, "Failed to create studio reflections cubemap for ${preset.name}; continuing without specular IBL")
        }
        return rgbaTexture
    }

    private fun buildStudioReflectionsTextureWithFormat(
        engine: Engine,
        cubemap: DynamicCubemap.Cubemap,
        internalFormat: Texture.InternalFormat,
        uploadFormat: Texture.Format,
        uploadType: Texture.Type,
        packLevel: (Int) -> ByteBuffer,
    ): Texture? {
        val texture = try {
            Texture.Builder()
                .width(cubemap.size)
                .height(cubemap.size)
                .levels(cubemap.levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(internalFormat)
                .usage(Texture.Usage.DEFAULT)
                .build(engine)
        } catch (_: Exception) {
            return null
        }
        try {
            for (level in 0 until cubemap.levels) {
                val levelSize = cubemap.levelSize(level)
                val buf = packLevel(level)
                texture.uploadImage(
                    engine,
                    level,
                    0,
                    0,
                    0,
                    levelSize,
                    levelSize,
                    DynamicCubemap.FACE_COUNT,
                    buf,
                    uploadFormat,
                    uploadType,
                )
            }
            return texture
        } catch (_: Exception) {
            val _ = runCatching { engine.destroyTexture(texture) }
            return null
        }
    }

    fun destroy(engine: Engine, scene: Scene?) {
        val sc = scene ?: return
        if (keyLightEntity != 0 || fillLightEntity != 0 || rimLightEntity != 0) {
            val em = EntityManager.get()
            for (entity in intArrayOf(keyLightEntity, fillLightEntity, rimLightEntity)) {
                if (entity != 0) {
                    sc.remove(entity)
                    engine.destroyEntity(entity)
                    em.destroy(entity)
                }
            }
            keyLightEntity = 0
            fillLightEntity = 0
            rimLightEntity = 0
        }
        sc.indirectLight = null
        indirectLight?.let { engine.destroyIndirectLight(it) }
        indirectLight = null
        reflectionsCubemap?.let { engine.destroyTexture(it) }
        reflectionsCubemap = null
        sc.skybox = null
        skybox?.let { engine.destroySkybox(it) }
        skybox = null
    }

    fun abandonCpuOnly() {
        keyLightEntity = 0
        fillLightEntity = 0
        rimLightEntity = 0
        indirectLight = null
        reflectionsCubemap = null
        skybox = null
    }

    companion object {
        private const val TAG = "OfflineStudioLightingRig"
    }
}

internal fun applyStudioCameraLookAt(
    camera: Camera?,
    eye: Vec3,
    target: Vec3,
) {
    camera?.lookAt(
        eye.x.toDouble(),
        eye.y.toDouble(),
        eye.z.toDouble(),
        target.x.toDouble(),
        target.y.toDouble(),
        target.z.toDouble(),
        0.0,
        0.0,
        1.0,
    )
}

/**
 * Resolve Linkpoint's canonical unit-exposure camera plan (`aperture = 1.0f`, `shutterSpeed = 1.2f`,
 * `sensitivity = 100.0f`, giving `exposure = 1.0f`) via [FilamentRenderPolicy] so shared unlit,
 * fullbright, and PBR emissive shaders render at intended brightness in offline studios.
 */
fun resolveStudioCameraExposure(): FilamentCameraExposurePlan = FilamentRenderPolicy.resolveCameraExposure(
    adaptiveExposureEnabled = false,
    adaptiveExposureEv = 0f,
)

/**
 * Calibrate an offline studio Filament [Camera] to Linkpoint's unit-exposure baseline
 * (`exposure = 1.0f`) via [resolveStudioCameraExposure].
 */
fun applyStudioCameraExposure(camera: Camera?) {
    val plan = resolveStudioCameraExposure()
    camera?.setExposure(plan.aperture, plan.shutterSpeed, plan.sensitivity)
}

/**
 * Configures offline studio [View] shadowing and SSAO options.
 *
 * Always pins [View.ShadowType.PCF] so Filament never triggers PCSS/VSM shader variant compilation
 * or blur passes, and keeps `ssctEnabled = false`.
 */
internal fun applyStudioViewShadowAndSsao(
    view: View,
    shadowsEnabled: Boolean,
    ssaoEnabled: Boolean,
    ssaoResolution: Float,
    ssaoQuality: FilamentQualityLevel,
) {
    view.isShadowingEnabled = shadowsEnabled
    view.shadowType = View.ShadowType.PCF
    val ao = View.AmbientOcclusionOptions()
    ao.enabled = ssaoEnabled
    ao.ssctEnabled = false
    if (ssaoEnabled) {
        ao.resolution = ssaoResolution
        ao.radius = 0.25f
        ao.intensity = 1.0f
        ao.bilateralThreshold = 0.05f
        ao.quality = ssaoQuality.toStudioViewQualityLevel()
        ao.upsampling = if (ssaoResolution < 1.0f) View.QualityLevel.HIGH else View.QualityLevel.LOW
        ao.bentNormals = false
    }
    view.ambientOcclusionOptions = ao
}

private fun FilamentQualityLevel.toStudioViewQualityLevel(): View.QualityLevel = when (this) {
    FilamentQualityLevel.LOW -> View.QualityLevel.LOW
    FilamentQualityLevel.MEDIUM -> View.QualityLevel.MEDIUM
    FilamentQualityLevel.HIGH -> View.QualityLevel.HIGH
    FilamentQualityLevel.ULTRA -> View.QualityLevel.ULTRA
}
