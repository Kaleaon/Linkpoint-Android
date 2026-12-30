package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.TransformManager
import java.util.UUID

/**
 * On-demand Filament translucent cyan ghost preview overlay for Build Studio's parametric array
 * and arch generator.
 *
 * - Shares a single uploaded [GpuFace] geometry set for the active [PrimParams] across all preview
 *   instances so scrubbing sliders stays interactive even at 100+ ghosts.
 * - Renders translucent cyan fill (`TRIANGLES`) plus crisp cyan wireframe outlines (`LINES`).
 * - Destroys all Filament entities, material instances, and cached GPU buffers immediately when
 *   [preview] is cleared, trimmed, or destroyed.
 */
internal class FilamentArrayGhostOverlayRenderer {
    private var cachedParams: PrimParams? = null
    private var cachedFaces: List<GpuFace> = emptyList()
    private val activeEntities = ArrayList<Int>()
    private val activeMaterials = ArrayList<MaterialInstance>()
    private val scratchTx = FloatArray(16)
    private var lastSignature: Long = 0L

    internal val estimatedGeometryBytes: Long
        get() {
            val faces: List<GpuFace>? = cachedFaces
            if (faces == null) return 0L
            var total = 0L
            for (i in 0 until faces.size) {
                total += faces[i].estimatedGpuBytes()
            }
            return total.coerceAtLeast(0L)
        }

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
        preview: ProceduralArrayGhostPreview?,
    ) {
        if (preview == null || preview.instances.isEmpty()) {
            if (activeEntities.isNotEmpty() || cachedFaces.isNotEmpty()) {
                clearGpuResources(engine, scene)
            }
            return
        }

        val signature = computeSignature(preview)
        if (signature == lastSignature && activeEntities.isNotEmpty()) {
            return
        }
        lastSignature = signature

        clearActiveEntities(engine, scene)
        val faces = ensureFacesForParams(engine, preview.params)
        if (faces.isEmpty()) return

        val fillMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(FILL_R, FILL_G, FILL_B, FILL_A),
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
                color = floatArrayOf(WIRE_R, WIRE_G, WIRE_B, WIRE_A),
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

        val wireFaces = faces.mapNotNull { face ->
            val wib = face.ensureWireframeIndexBuffer(engine)
            if (wib != null && face.wireframeIndexCount > 0) face to wib else null
        }
        var perInstanceFillTriangles = 0
        for (i in faces.indices) {
            perInstanceFillTriangles += faces[i].indexCount / 3
        }

        for (instance in preview.instances) {
            Geometry.transform(
                instance.position.x,
                instance.position.y,
                instance.position.z,
                instance.rotation.x,
                instance.rotation.y,
                instance.rotation.z,
                instance.rotation.w,
                instance.scale.x,
                instance.scale.y,
                instance.scale.z,
                out = scratchTx,
            )

            // Pass 1: translucent cyan fill (TRIANGLES)
            val fillEnt = EntityManager.get().create()
            tm.create(fillEnt)
            val fb = RenderableManager.Builder(faces.size)
            for (i in faces.indices) {
                val f = faces[i]
                fb.geometry(i, RenderableManager.PrimitiveType.TRIANGLES, f.vb, f.ib, f.indexOffset, f.indexCount)
                fb.material(i, fillMat)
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
            val _ = activeEntities.add(fillEnt)
            activeDrawCalls += faces.size
            activeTriangleCount += perInstanceFillTriangles

            // Pass 2: crisp cyan wireframe outline (LINES)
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
                val _ = activeEntities.add(wireEnt)
                activeDrawCalls += wireFaces.size
            }
        }
    }

    private fun ensureFacesForParams(engine: Engine, params: PrimParams): List<GpuFace> {
        if (cachedParams == params && cachedFaces.isNotEmpty()) {
            return cachedFaces
        }
        destroyCachedFaces(engine)
        val builtMesh = runCatching { PrimVolume.build(params) }.getOrNull()
        val uploaded = if (builtMesh != null && builtMesh.faces.isNotEmpty()) {
            Geometry.uploadConsolidatedStatic(engine, builtMesh.faces, retainWireframeIndices = true)
        } else {
            emptyList()
        }
        cachedFaces = if (uploaded.isNotEmpty()) {
            uploaded
        } else {
            listOf(Geometry.upload(engine, WireframeEdgeIndexBuilder.buildUnitBoxFace(), retainWireframeIndices = true))
        }
        cachedParams = params
        return cachedFaces
    }

    private fun computeSignature(preview: ProceduralArrayGhostPreview): Long {
        var h = 17L
        h = h * 31L + preview.params.hashCode()
        h = h * 31L + preview.instances.size
        for (inst in preview.instances) {
            h = h * 31L + inst.position.x.toBits()
            h = h * 31L + inst.position.y.toBits()
            h = h * 31L + inst.position.z.toBits()
            h = h * 31L + inst.rotation.x.toBits()
            h = h * 31L + inst.rotation.y.toBits()
            h = h * 31L + inst.rotation.z.toBits()
            h = h * 31L + inst.rotation.w.toBits()
            h = h * 31L + inst.scale.x.toBits()
            h = h * 31L + inst.scale.y.toBits()
            h = h * 31L + inst.scale.z.toBits()
        }
        return h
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

    private fun destroyCachedFaces(engine: Engine) {
        for (face in cachedFaces) {
            face.destroy(engine)
        }
        cachedFaces = emptyList()
        cachedParams = null
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearActiveEntities(engine, scene)
        destroyCachedFaces(engine)
        lastSignature = 0L
    }

    fun abandonCpuOnly() {
        activeEntities.clear()
        activeMaterials.clear()
        activeDrawCalls = 0
        activeTriangleCount = 0
        cachedFaces = emptyList()
        cachedParams = null
        lastSignature = 0L
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene)
    }

    companion object {
        private const val FILL_R: Float = 0.0f
        private const val FILL_G: Float = 0.83f
        private const val FILL_B: Float = 1.0f
        private const val FILL_A: Float = 0.28f
        private const val WIRE_R: Float = 0.36f
        private const val WIRE_G: Float = 0.90f
        private const val WIRE_B: Float = 1.0f
        private const val WIRE_A: Float = 0.85f
    }
}
