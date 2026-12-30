package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ObjectUpdateBlipKind
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager

private const val OBJECT_UPDATE_BLIP_SIZE_METERS = 0.22f

internal fun WorldRenderer.ensureObjectUpdateBlipFace(): GpuFace? {
    objectUpdateBlipFace?.let { return it }
    val box = PrimVolume.build(PrimParams()).faces.firstOrNull() ?: return null
    return Geometry.upload(engine, box).also { objectUpdateBlipFace = it }
}

internal fun WorldRenderer.objectUpdateBlipMaterial(
    kind: ObjectUpdateBlipKind,
): MaterialInstance {
    objectUpdateBlipMaterials[kind]?.let { return it }
    val mi = materials.flat.createInstance().apply {
        setParameter("uColor", kind.r, kind.g, kind.b, kind.a)
        setDepthCulling(false)
        setDepthWrite(false)
    }
    objectUpdateBlipMaterials[kind] = mi
    return mi
}

internal fun WorldRenderer.destroyObjectUpdateBlipResourcesImpl() {
    for (i in objectUpdateBlipEntities.indices) {
        val ent = objectUpdateBlipEntities[i]
        if (objectUpdateBlipInScene[i]) scene.remove(ent)
        engine.destroyEntity(ent)
        EntityManager.get().destroy(ent)
    }
    objectUpdateBlipEntities.clear()
    objectUpdateBlipInScene.clear()
    objectUpdateBlipAssignedKind.clear()
    for (mi in objectUpdateBlipMaterials.values) {
        engine.destroyMaterialInstance(mi)
    }
    objectUpdateBlipMaterials.clear()
    objectUpdateBlipScratch.clear()
}

internal fun WorldRenderer.hideAllObjectUpdateBlipEntities() {
    for (i in objectUpdateBlipEntities.indices) {
        if (objectUpdateBlipInScene[i]) {
            scene.remove(objectUpdateBlipEntities[i])
            objectUpdateBlipInScene[i] = false
        }
    }
}

internal fun WorldRenderer.syncObjectUpdateBlips(
    filter: RenderDebugFilter,
    now: Long,
) {
    val enabled = filter.showObjectUpdates
    session.scene.captureObjectUpdateBlips = enabled
    if (!enabled) {
        session.scene.clearObjectUpdateBlips()
        if (objectUpdateBlipEntities.isNotEmpty() || objectUpdateBlipMaterials.isNotEmpty()) {
            destroyObjectUpdateBlipResourcesImpl()
        }
        return
    }
    if (cubemapPoseOverride != null) {
        hideAllObjectUpdateBlipEntities()
        return
    }
    val count = session.scene.collectActiveObjectUpdateBlips(now, objectUpdateBlipScratch)
    if (count == 0) {
        hideAllObjectUpdateBlipEntities()
        return
    }
    val face = ensureObjectUpdateBlipFace() ?: return
    for (i in 0 until count) {
        val blip = objectUpdateBlipScratch[i]
        val mi = objectUpdateBlipMaterial(blip.kind)
        if (i >= objectUpdateBlipEntities.size) {
            val ent = EntityManager.get().create()
            tm.create(ent)
            RenderableManager.Builder(1)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, face.vb, face.ib, face.indexOffset, face.indexCount)
                .material(0, mi)
                .boundingBox(face.bounds)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.SCREEN_OVERLAY_LAYER_SELECT, WaterRenderLayers.SCREEN_OVERLAY_LAYER_VALUES)
                .build(engine, ent)
            objectUpdateBlipEntities.add(ent)
            objectUpdateBlipInScene.add(false)
            objectUpdateBlipAssignedKind.add(blip.kind)
        }
        val ent = objectUpdateBlipEntities[i]
        if (objectUpdateBlipAssignedKind[i] != blip.kind) {
            val ri = rm.getInstance(ent)
            if (ri != 0) rm.setMaterialInstanceAt(ri, 0, mi)
            objectUpdateBlipAssignedKind[i] = blip.kind
        }
        if (!objectUpdateBlipInScene[i]) {
            scene.addEntity(ent)
            objectUpdateBlipInScene[i] = true
        }
        val alphaScale = (0.45f + 0.55f * blip.resolveAlpha(now)).coerceIn(0.35f, 1.0f)
        val size = OBJECT_UPDATE_BLIP_SIZE_METERS * alphaScale
        Geometry.transform(
            blip.x,
            blip.y,
            blip.resolveWorldZ(now),
            0f,
            0f,
            0f,
            1f,
            size,
            size,
            size,
            out = scratchTx,
        )
        tm.setTransform(tm.getInstance(ent), scratchTx)
    }
    for (i in count until objectUpdateBlipEntities.size) {
        if (objectUpdateBlipInScene[i]) {
            scene.remove(objectUpdateBlipEntities[i])
            objectUpdateBlipInScene[i] = false
        }
    }
}
