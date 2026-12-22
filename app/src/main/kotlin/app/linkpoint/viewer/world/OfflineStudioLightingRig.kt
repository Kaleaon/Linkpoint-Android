package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Skybox

/**
 * Shared Filament three-point studio lighting rig used by offline studio renderers
 * ([OfflineBuildStudioRenderer] and [OfflineDressingRoomRenderer]).
 */
internal class OfflineStudioLightingRig(
    keyLightEntity: Int = 0,
    fillLightEntity: Int = 0,
    rimLightEntity: Int = 0,
    indirectLight: IndirectLight? = null,
    skybox: Skybox? = null,
) {
    internal var indirectLight: IndirectLight? = indirectLight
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
    ) {
        val sc = scene ?: return
        destroy(engine, sc)

        val em = EntityManager.get()
        keyLightEntity = em.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(preset.keyColor[0], preset.keyColor[1], preset.keyColor[2])
            .intensity(preset.keyIntensity)
            .direction(preset.keyDirection[0], preset.keyDirection[1], preset.keyDirection[2])
            .castShadows(false)
            .build(engine, keyLightEntity)
        sc.addEntity(keyLightEntity)

        fillLightEntity = em.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(preset.fillColor[0], preset.fillColor[1], preset.fillColor[2])
            .intensity(preset.fillIntensity)
            .direction(preset.fillDirection[0], preset.fillDirection[1], preset.fillDirection[2])
            .castShadows(false)
            .build(engine, fillLightEntity)
        sc.addEntity(fillLightEntity)

        rimLightEntity = em.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(preset.rimColor[0], preset.rimColor[1], preset.rimColor[2])
            .intensity(preset.rimIntensity)
            .direction(preset.rimDirection[0], preset.rimDirection[1], preset.rimDirection[2])
            .castShadows(false)
            .build(engine, rimLightEntity)
        sc.addEntity(rimLightEntity)

        indirectLight = IndirectLight.Builder()
            .irradiance(1, preset.ambientSh)
            .intensity(INDIRECT_LIGHT_INTENSITY)
            .build(engine)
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
        sc.skybox = null
        skybox?.let { engine.destroySkybox(it) }
        skybox = null
    }

    fun abandonCpuOnly() {
        keyLightEntity = 0
        fillLightEntity = 0
        rimLightEntity = 0
        indirectLight = null
        skybox = null
    }

    companion object {
        private const val INDIRECT_LIGHT_INTENSITY = 28_000f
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
