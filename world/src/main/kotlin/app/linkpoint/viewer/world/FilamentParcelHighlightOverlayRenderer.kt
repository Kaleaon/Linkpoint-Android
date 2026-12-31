package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.ParcelHighlightOverlayCollector
import app.linkpoint.viewer.world.shared.ParcelHighlightOverlayPalette
import app.linkpoint.viewer.world.shared.ParcelHighlightTarget
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import java.util.UUID

/**
 * On-demand Filament 3D bounding-box overlay for About Land parcel object highlighting
 * (`ParcelSelectObjects` / `ForceObjectSelect`).
 *
 * - Allocates zero GPU buffers when `highlightedLocalIds` is empty.
 * - Renders a translucent cyan fill (`TRIANGLES`) plus a crisp luminous cyan wireframe (`LINES`)
 *   for each matching linkset root, bounded by [DeviceTier].
 * - Evicts all Filament entities, material instances, and the shared unit-box buffer immediately
 *   when cleared, under memory trim, or on destroy.
 */
internal class FilamentParcelHighlightOverlayRenderer(
    private val session: ViewerSession,
) {
    private var unitBoxFace: GpuFace? = null
    private val activeEntities = ArrayList<Int>()
    private val activeMaterials = ArrayList<MaterialInstance>()
    private val scratchTx = FloatArray(16)
    private var lastSignature: Long = 0L
    private var lastSyncNanos: Long = 0L

    internal val estimatedGeometryBytes: Long
        get() = (unitBoxFace?.estimatedGpuBytes() ?: 0L).coerceAtLeast(0L)

    internal val entities: List<Int>
        get() = activeEntities

    internal val activeEntityCount: Int
        get() = activeEntities.size

    @Volatile
    internal var activeDrawCalls: Int = 0
        private set

    @Volatile
    internal var activeTriangleCount: Int = 0
        private set

    @Volatile
    internal var lastTargetCount: Int = 0
        private set

    fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        collectActiveMaterialHandles(
            out = out,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
            materialNativeObjectOf = ::safeMaterialNativeObject,
        )
    }

    internal fun collectActiveMaterialHandles(
        out: MutableSet<Long>,
        instanceOf: (Int) -> Int,
        primitiveCountOf: (Int) -> Int,
        materialHandleAt: (Int, Int) -> Long,
        materialNativeObjectOf: (MaterialInstance) -> Long = ::safeMaterialNativeObject,
    ) {
        collectRetainedAndRenderableMaterialHandles(
            retainedMaterials = activeMaterials,
            entities = activeEntities,
            out = out,
            materialNativeObjectOf = materialNativeObjectOf,
            instanceOf = instanceOf,
            primitiveCountOf = primitiveCountOf,
            materialHandleAt = materialHandleAt,
        )
    }

    internal fun collectTargets(
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        deviceTier: DeviceTier,
    ): List<ParcelHighlightTarget> = ParcelHighlightOverlayCollector.collect(
        scene = session.scene,
        highlightedLocalIds = highlightedLocalIds,
        cameraPos = cameraPos,
        deviceTier = deviceTier,
    )

    fun sync(
        engine: Engine,
        scene: Scene,
        tm: TransformManager,
        materials: Materials,
        lighting: Lighting,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        deviceTier: DeviceTier,
        nowNanos: Long,
    ) {
        if (highlightedLocalIds.isEmpty()) {
            if (activeEntities.isNotEmpty() || unitBoxFace != null || lastTargetCount != 0) {
                clearGpuResources(engine, scene)
            }
            return
        }

        val needsRefresh = (nowNanos - lastSyncNanos) >= REFRESH_INTERVAL_NANOS ||
            activeEntities.isEmpty()
        if (!needsRefresh) return

        val targets = collectTargets(highlightedLocalIds, cameraPos, deviceTier)
        val signature = computeSignature(targets)
        lastSyncNanos = nowNanos
        if (signature == lastSignature && (targets.isEmpty() || activeEntities.isNotEmpty())) {
            lastTargetCount = targets.size
            return
        }
        lastSignature = signature
        lastTargetCount = targets.size

        clearActiveEntities(engine, scene)
        if (targets.isEmpty()) return

        val boxFace = ensureUnitBoxFace(engine)
        val wireIb = boxFace.ensureWireframeIndexBuffer(engine)
        val fillMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(
                    ParcelHighlightOverlayPalette.FILL_R,
                    ParcelHighlightOverlayPalette.FILL_G,
                    ParcelHighlightOverlayPalette.FILL_B,
                    ParcelHighlightOverlayPalette.FILL_A,
                ),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.18f,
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
                color = floatArrayOf(
                    ParcelHighlightOverlayPalette.WIRE_R,
                    ParcelHighlightOverlayPalette.WIRE_G,
                    ParcelHighlightOverlayPalette.WIRE_B,
                    ParcelHighlightOverlayPalette.WIRE_A,
                ),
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
        val _ = activeMaterials.add(fillMat)
        val _ = activeMaterials.add(wireMat)

        val fillTrianglesPerBox = boxFace.indexCount / 3
        for (target in targets) {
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
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, boxFace.vb, boxFace.ib, boxFace.indexOffset, boxFace.indexCount)
                .material(0, fillMat)
                .boundingBox(boxFace.bounds)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                .build(engine, fillEnt)
            tm.setTransform(tm.getInstance(fillEnt), scratchTx)
            scene.addEntity(fillEnt)
            val _ = activeEntities.add(fillEnt)
            activeDrawCalls += 1
            activeTriangleCount += fillTrianglesPerBox

            // Pass 2: crisp luminous cyan wireframe outline (LINES)
            if (wireIb != null && boxFace.wireframeIndexCount > 0) {
                val wireEnt = EntityManager.get().create()
                tm.create(wireEnt)
                RenderableManager.Builder(1)
                    .geometry(0, RenderableManager.PrimitiveType.LINES, boxFace.vb, wireIb, 0, boxFace.wireframeIndexCount)
                    .material(0, wireMat)
                    .boundingBox(boxFace.bounds)
                    .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(false)
                    .castShadows(false)
                    .receiveShadows(false)
                    .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                    .build(engine, wireEnt)
                tm.setTransform(tm.getInstance(wireEnt), scratchTx)
                scene.addEntity(wireEnt)
                val _ = activeEntities.add(wireEnt)
                activeDrawCalls += 1
            }
        }
    }

    private fun ensureUnitBoxFace(engine: Engine): GpuFace {
        unitBoxFace?.let { return it }
        return Geometry.upload(engine, WireframeEdgeIndexBuilder.buildUnitBoxFace(), retainWireframeIndices = true).also {
            unitBoxFace = it
        }
    }

    private fun computeSignature(targets: List<ParcelHighlightTarget>): Long {
        var sig = 17L
        for (t in targets) {
            sig = sig * 31L + t.localId
            sig = sig * 31L + t.worldPos.x.toBits()
            sig = sig * 31L + t.worldPos.y.toBits()
            sig = sig * 31L + t.worldPos.z.toBits()
            sig = sig * 31L + t.worldRot.hashCode()
            sig = sig * 31L + t.scale.hashCode()
        }
        return sig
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
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearActiveEntities(engine, scene)
        unitBoxFace?.destroy(engine)
        unitBoxFace = null
        lastSignature = 0L
        lastSyncNanos = 0L
        lastTargetCount = 0
    }

    fun abandonCpuOnly() {
        activeEntities.clear()
        activeMaterials.clear()
        unitBoxFace = null
        activeDrawCalls = 0
        activeTriangleCount = 0
        lastSignature = 0L
        lastSyncNanos = 0L
        lastTargetCount = 0
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene)
    }

    companion object {
        private const val REFRESH_INTERVAL_NANOS: Long = 120_000_000L // ~8 Hz refresh
    }
}
