package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightCollector
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightPalette
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import java.util.UUID

/**
 * On-demand Filament 3D overlay for parcel object highlighting (`ParcelSelectObjects` / `ForceObjectSelect`).
 *
 * - Allocates zero GPU buffers or entities when [highlightedLocalIds] is empty.
 * - Renders translucent cyan bounding-box fills (`TRIANGLES`) and crisp wireframe outlines (`LINES`)
 *   bounded by [DeviceTier] for frame-pacing safety on crowded parcels.
 * - Evicts all entities, material instances, and cached unit-box buffers immediately when cleared
 *   or under memory trim.
 */
internal class FilamentParcelObjectHighlightOverlayRenderer(
    private val session: ViewerSession,
) {
    private var unitBoxFace: GpuFace? = null

    internal val estimatedGeometryBytes: Long
        get() = (unitBoxFace?.estimatedGpuBytes() ?: 0L).coerceAtLeast(0L)

    @Volatile
    internal var activeDrawCalls: Int = 0
        private set

    @Volatile
    internal var activeTriangleCount: Int = 0
        private set

    @Volatile
    internal var activeTargetCount: Int = 0
        private set

    private val activeEntities = ArrayList<Int>()
    private val activeMaterials = ArrayList<MaterialInstance>()
    private val scratchTx = FloatArray(16)
    private var lastSyncNanos: Long = 0L
    private var lastSignature: Long = 0L

    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        collectRetainedAndRenderableMaterialHandles(
            retainedMaterials = activeMaterials,
            entities = activeEntities,
            out = out,
            materialNativeObjectOf = ::safeMaterialNativeObject,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
    }

    fun sync(
        engine: Engine,
        scene: Scene,
        tm: TransformManager,
        materials: Materials,
        lighting: Lighting,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        maxDrawDistanceMeters: Float,
        deviceTier: DeviceTier,
        nowNanos: Long,
    ) {
        if (highlightedLocalIds.isEmpty()) {
            if (activeEntities.isNotEmpty() || unitBoxFace != null || lastSignature != 0L) {
                clearGpuResources(engine, scene)
            }
            return
        }

        val needsRefresh = (nowNanos - lastSyncNanos) >= REFRESH_INTERVAL_NANOS ||
            activeEntities.isEmpty() ||
            lastSignature == 0L
        if (!needsRefresh) return

        val plan = ParcelObjectHighlightCollector.collect(
            scene = session.scene,
            highlightedLocalIds = highlightedLocalIds,
            cameraPos = cameraPos,
            maxRangeMeters = maxDrawDistanceMeters,
            deviceTier = deviceTier,
        )

        var signature = 17L
        signature = signature * 31L + deviceTier.ordinal
        for (target in plan.targets) {
            signature = signature * 31L + target.localId
            signature = signature * 31L + target.worldPos.x.toBits()
            signature = signature * 31L + target.worldPos.y.toBits()
            signature = signature * 31L + target.worldPos.z.toBits()
            signature = signature * 31L + target.worldRot.hashCode()
            signature = signature * 31L + target.scale.hashCode()
        }
        lastSyncNanos = nowNanos
        if (signature == lastSignature) return
        lastSignature = signature

        clearActiveEntities(engine, scene)
        if (plan.targets.isEmpty()) return

        val box = ensureUnitBoxFace(engine)
        val wireIb = box.ensureWireframeIndexBuffer(engine)
        val fillCol = ParcelObjectHighlightPalette.FILL_COLOR
        val wireCol = ParcelObjectHighlightPalette.WIRE_COLOR

        val fillMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(fillCol.r, fillCol.g, fillCol.b, fillCol.a),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.15f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
            doubleSided = true,
        )
        val wireMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(wireCol.r, wireCol.g, wireCol.b, wireCol.a),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.35f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
            doubleSided = true,
        )
        activeMaterials.add(fillMat)
        activeMaterials.add(wireMat)

        for (target in plan.targets) {
            Geometry.transform(
                target.worldPos.x,
                target.worldPos.y,
                target.worldPos.z,
                target.worldRot.x,
                target.worldRot.y,
                target.worldRot.z,
                target.worldRot.w,
                target.scale.x,
                target.scale.y,
                target.scale.z,
                out = scratchTx,
            )

            // Pass 1: translucent cyan fill (TRIANGLES)
            val fillEnt = EntityManager.get().create()
            tm.create(fillEnt)
            RenderableManager.Builder(1)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, box.vb, box.ib, box.indexOffset, box.indexCount)
                .material(0, fillMat)
                .boundingBox(box.bounds)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                .build(engine, fillEnt)
            tm.setTransform(tm.getInstance(fillEnt), scratchTx)
            scene.addEntity(fillEnt)
            activeEntities.add(fillEnt)
            activeDrawCalls += 1
            activeTriangleCount += box.indexCount / 3

            // Pass 2: crisp cyan wireframe outline (LINES)
            if (wireIb != null && box.wireframeIndexCount > 0) {
                val wireEnt = EntityManager.get().create()
                tm.create(wireEnt)
                RenderableManager.Builder(1)
                    .geometry(0, RenderableManager.PrimitiveType.LINES, box.vb, wireIb, 0, box.wireframeIndexCount)
                    .material(0, wireMat)
                    .boundingBox(box.bounds)
                    .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(false)
                    .castShadows(false)
                    .receiveShadows(false)
                    .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                    .build(engine, wireEnt)
                tm.setTransform(tm.getInstance(wireEnt), scratchTx)
                scene.addEntity(wireEnt)
                activeEntities.add(wireEnt)
                activeDrawCalls += 1
            }
        }
        activeTargetCount = plan.targets.size
    }

    private fun ensureUnitBoxFace(engine: Engine): GpuFace {
        unitBoxFace?.let { return it }
        return Geometry.upload(engine, WireframeEdgeIndexBuilder.buildUnitBoxFace(), retainWireframeIndices = true).also {
            unitBoxFace = it
        }
    }

    private fun clearActiveEntities(engine: Engine, scene: Scene) {
        for (ent in activeEntities) {
            scene.remove(ent)
            engine.destroyEntity(ent)
            EntityManager.get().destroy(ent)
        }
        activeEntities.clear()
        activeMaterials.clear()
        activeDrawCalls = 0
        activeTriangleCount = 0
        activeTargetCount = 0
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearActiveEntities(engine, scene)
        unitBoxFace?.destroy(engine)
        unitBoxFace = null
        lastSignature = 0L
        lastSyncNanos = 0L
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene)
    }

    companion object {
        private const val REFRESH_INTERVAL_NANOS: Long = 120_000_000L
    }
}
