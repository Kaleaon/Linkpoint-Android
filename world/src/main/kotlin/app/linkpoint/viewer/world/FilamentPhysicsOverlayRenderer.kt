package app.linkpoint.viewer.world

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicsOverlayDataBatcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.PhysicsOverlayCollector
import app.linkpoint.viewer.world.shared.PhysicsShapeOverlayPalette
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import app.linkpoint.viewer.world.shared.trimPhysicsOverlayGpuCache
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.UUID

/**
 * On-demand Filament Physics Shapes debug overlay mirroring Second Life's
 * `LLPipeline::renderPhysicsDisplay()`.
 *
 * - Issues zero `GetObjectPhysicsData` or `physics_convex`/`physics_mesh` requests while
 *   `RenderDebugFilter.showPhysicsShapes` is `false`.
 * - Draws color-coded translucent collision fills (`TRIANGLES`) and crisp wire outlines (`LINES`)
 *   for prims and meshes within `physicsOverlayRangeMeters`.
 * - Evicts all Filament entities, material instances, and cached physics GPU buffers immediately
 *   when disabled or under memory trim.
 */
internal class FilamentPhysicsOverlayRenderer(
    private val session: ViewerSession,
    private val meshes: MeshFetcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val batcher = PhysicsOverlayDataBatcher(
        scope = scope,
        fetchBatch = { ids -> session.requestObjectPhysicsDataBatch(ids) },
    )

    private var unitBoxFace: GpuFace? = null
    private val meshPhysicsGpuCache = LinkedHashMap<Pair<UUID, Boolean>, List<GpuFace>>(32, 0.75f, true)

    internal val estimatedGeometryBytes: Long
        get() {
            var total = unitBoxFace?.estimatedGpuBytes() ?: 0L
            val cache: LinkedHashMap<Pair<UUID, Boolean>, List<GpuFace>>? = meshPhysicsGpuCache
            if (cache != null) {
                for (faces in cache.values) {
                    for (i in 0 until faces.size) {
                        total += faces[i].estimatedGpuBytes()
                    }
                }
            }
            return total.coerceAtLeast(0L)
        }

    @Volatile
    internal var activeDrawCalls: Int = 0
        private set

    @Volatile
    internal var activeTriangleCount: Int = 0
        private set

    private val activeEntities = ArrayList<Int>()
    private val activeMaterials = ArrayList<MaterialInstance>()
    private val scratchTx = FloatArray(16)
    private var lastSyncNanos: Long = 0L
    private var lastOpacity: Float = -1f
    private var lastRange: Float = -1f
    private var lastSignature: Long = 0L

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

    fun sync(
        engine: Engine,
        scene: Scene,
        tm: TransformManager,
        materials: Materials,
        lighting: Lighting,
        filter: RenderDebugFilter,
        cameraPos: Vec3,
        maxDrawDistanceMeters: Float,
        nowNanos: Long,
    ) {
        if (!filter.showPhysicsShapes) {
            batcher.setEnabled(false)
            meshes.setPhysicsShapesOverlayEnabled(false)
            if (activeEntities.isNotEmpty() || meshPhysicsGpuCache.isNotEmpty() || unitBoxFace != null) {
                clearGpuResources(engine, scene)
            }
            return
        }

        batcher.setEnabled(true)
        meshes.setPhysicsShapesOverlayEnabled(true)

        val effectiveRange = minOf(filter.physicsOverlayRangeMeters, maxDrawDistanceMeters)
            .coerceIn(RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS, RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS)
        val opacity = filter.physicsOverlayOpacity.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
        )

        val needsRefresh = (nowNanos - lastSyncNanos) >= REFRESH_INTERVAL_NANOS ||
            opacity != lastOpacity ||
            effectiveRange != lastRange ||
            activeEntities.isEmpty()
        if (!needsRefresh) return

        val plan = PhysicsOverlayCollector.collect(
            scene = session.scene,
            cameraPos = cameraPos,
            maxRangeMeters = effectiveRange,
            maxObjects = MAX_OVERLAY_OBJECTS,
        )
        if (plan.missingPhysicsDataIds.isNotEmpty()) {
            batcher.enqueueAndMaybeDispatch(plan.missingPhysicsDataIds)
        }

        var signature = 17L
        for (target in plan.targets) {
            signature = signature * 31L + target.localId
            signature = signature * 31L + target.physicsShapeType
            signature = signature * 31L + target.worldPos.x.toBits()
            signature = signature * 31L + target.worldPos.y.toBits()
            signature = signature * 31L + target.worldPos.z.toBits()
            signature = signature * 31L + target.fullId.hashCode()
            signature = signature * 31L + target.worldRot.hashCode()
            signature = signature * 31L + target.scale.hashCode()
            val meshId = target.meshAssetId
            signature = signature * 31L + meshId.hashCode()
            if (meshId != null) {
                val preferMesh = target.physicsShapeType == ObjectPhysicsData.PHYSICS_SHAPE_PRIM
                val hasReady = meshes.peekPhysicsGeometry(meshId, preferMesh) != null
                signature = signature * 31L + (if (hasReady) 1L else 0L)
            }
        }
        lastSyncNanos = nowNanos
        if (signature == lastSignature && opacity == lastOpacity && effectiveRange == lastRange) {
            return
        }
        lastSignature = signature
        lastOpacity = opacity
        lastRange = effectiveRange

        clearActiveEntities(engine, scene)
        if (plan.targets.isEmpty()) return

        val fallbackBox = ensureUnitBoxFace(engine)
        for (target in plan.targets) {
            val faces = resolvePhysicsFaces(engine, target.meshAssetId, target.physicsShapeType, fallbackBox)
            if (faces.isEmpty()) continue
            val fillCol = PhysicsShapeOverlayPalette.fillColor(target.physicsShapeType, opacity)
            val wireCol = PhysicsShapeOverlayPalette.wireColor(target.physicsShapeType, opacity)

            val fillMat = materials.face(
                FaceAppearance(
                    textureId = UUID(0L, 0L),
                    color = floatArrayOf(fillCol.r, fillCol.g, fillCol.b, fillCol.a),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0.1f,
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
                    glow = 0.25f,
                    fullbright = true,
                ),
                null,
                blend = true,
                light = lighting,
                doubleSided = true,
            )
            activeMaterials.add(fillMat)
            activeMaterials.add(wireMat)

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

            // Pass 1: translucent collision fill (TRIANGLES)
            val fillEnt = EntityManager.get().create()
            tm.create(fillEnt)
            val fb = RenderableManager.Builder(faces.size)
            var fillTriangles = 0
            for (i in faces.indices) {
                val f = faces[i]
                fb.geometry(i, RenderableManager.PrimitiveType.TRIANGLES, f.vb, f.ib, f.indexOffset, f.indexCount)
                fb.material(i, fillMat)
                fillTriangles += f.indexCount / 3
            }
            fb.boundingBox(faces[0].bounds)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                .build(engine, fillEnt)
            tm.setTransform(tm.getInstance(fillEnt), scratchTx)
            scene.addEntity(fillEnt)
            activeEntities.add(fillEnt)
            activeDrawCalls += faces.size
            activeTriangleCount += fillTriangles

            // Pass 2: crisp collision wire outline (LINES)
            val wireFaces = faces.mapNotNull { f ->
                val wib = f.ensureWireframeIndexBuffer(engine)
                if (wib != null && f.wireframeIndexCount > 0) f to wib else null
            }
            if (wireFaces.isNotEmpty()) {
                val wireEnt = EntityManager.get().create()
                tm.create(wireEnt)
                val wb = RenderableManager.Builder(wireFaces.size)
                for (i in wireFaces.indices) {
                    val (f, wib) = wireFaces[i]
                    wb.geometry(i, RenderableManager.PrimitiveType.LINES, f.vb, wib, 0, f.wireframeIndexCount)
                    wb.material(i, wireMat)
                }
                wb.boundingBox(wireFaces[0].first.bounds)
                    .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                    .culling(false)
                    .castShadows(false)
                    .receiveShadows(false)
                    .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                    .build(engine, wireEnt)
                tm.setTransform(tm.getInstance(wireEnt), scratchTx)
                scene.addEntity(wireEnt)
                activeEntities.add(wireEnt)
                activeDrawCalls += wireFaces.size
            }
        }
    }

    private fun resolvePhysicsFaces(
        engine: Engine,
        meshAssetId: UUID?,
        physicsShapeType: Int,
        fallbackBox: GpuFace,
    ): List<GpuFace> {
        if (meshAssetId == null) return listOf(fallbackBox)
        val preferMesh = physicsShapeType == ObjectPhysicsData.PHYSICS_SHAPE_PRIM
        val cacheKey = meshAssetId to preferMesh
        meshPhysicsGpuCache[cacheKey]?.let { return it }

        val decoded = meshes.peekPhysicsGeometry(meshAssetId, preferMesh)
        if (decoded == null) {
            val _ = meshes.requestPhysicsGeometry(meshAssetId, preferMesh)
            return listOf(fallbackBox)
        }
        if (decoded.isEmpty()) return listOf(fallbackBox)

        val uploaded = Geometry.uploadConsolidatedStatic(engine, decoded, retainWireframeIndices = true)
        if (uploaded.isEmpty()) return listOf(fallbackBox)
        meshPhysicsGpuCache[cacheKey] = uploaded
        meshPhysicsGpuCache.trimPhysicsOverlayGpuCache { faces ->
            for (f in faces) f.destroy(engine)
        }
        return uploaded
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
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearActiveEntities(engine, scene)
        for (faces in meshPhysicsGpuCache.values) {
            for (f in faces) f.destroy(engine)
        }
        meshPhysicsGpuCache.clear()
        unitBoxFace?.destroy(engine)
        unitBoxFace = null
        lastSignature = 0L
        lastSyncNanos = 0L
    }

    fun destroy(engine: Engine, scene: Scene) {
        batcher.setEnabled(false)
        meshes.setPhysicsShapesOverlayEnabled(false)
        clearGpuResources(engine, scene)
        scope.cancel()
    }

    companion object {
        private const val REFRESH_INTERVAL_NANOS: Long = 120_000_000L // ~8 Hz refresh
        private const val MAX_OVERLAY_OBJECTS: Int = PhysicsOverlayCollector.DEFAULT_MAX_OBJECTS
    }
}
