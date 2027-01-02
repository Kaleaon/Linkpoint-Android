package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SitTargetPosture
import app.linkpoint.core.scene.SitTargetSolver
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
 * On-demand Filament translucent 3D ghost avatar overlay for Build Studio's Sit Target tab.
 *
 * - Caches uploaded posed humanoid [GpuFace] lists keyed by `(SitTargetPosture, SitTargetAvatarHeight)`
 *   so scrubbing position/rotation sliders updates transforms interactively with zero mesh rebuilds.
 * - Renders the active seat in bright translucent cyan fill + crisp cyan wireframe, and secondary
 *   linkset seats in dimmed slate-cyan fill + soft wireframe simultaneously.
 * - Destroys all Filament entities, material instances, and cached GPU buffers immediately when
 *   [preview] is cleared, trimmed, or destroyed.
 */
internal class FilamentSitTargetGhostOverlayRenderer {
    private data class MeshKey(
        val posture: SitTargetPosture,
        val height: SitTargetAvatarHeight,
    )

    private val cachedFacesByKey = LinkedHashMap<MeshKey, List<GpuFace>>()
    private val activeEntities = ArrayList<Int>()
    private val activeMaterials = ArrayList<MaterialInstance>()
    private val scratchTx = FloatArray(16)
    private var lastSignature: Long = 0L

    internal val estimatedGeometryBytes: Long
        get() {
            var total = 0L
            for (faces in cachedFacesByKey.values) {
                for (i in 0 until faces.size) {
                    total += faces[i].estimatedGpuBytes()
                }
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
        preview: SitTargetGhostPreview?,
    ) {
        if (preview == null || preview.instances.isEmpty()) {
            if (activeEntities.isNotEmpty() || cachedFacesByKey.isNotEmpty()) {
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

        val activeFillMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(ACTIVE_FILL_R, ACTIVE_FILL_G, ACTIVE_FILL_B, ACTIVE_FILL_A),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.24f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
            doubleSided = true,
        )
        val activeWireMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(ACTIVE_WIRE_R, ACTIVE_WIRE_G, ACTIVE_WIRE_B, ACTIVE_WIRE_A),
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
        val dimmedFillMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(DIMMED_FILL_R, DIMMED_FILL_G, DIMMED_FILL_B, DIMMED_FILL_A),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.08f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
            doubleSided = true,
        )
        val dimmedWireMat = materials.face(
            FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(DIMMED_WIRE_R, DIMMED_WIRE_G, DIMMED_WIRE_B, DIMMED_WIRE_A),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.14f,
                fullbright = true,
            ),
            null,
            blend = true,
            light = lighting,
            doubleSided = true,
        )
        val _ = activeMaterials.add(activeFillMat)
        val _ = activeMaterials.add(activeWireMat)
        val _ = activeMaterials.add(dimmedFillMat)
        val _ = activeMaterials.add(dimmedWireMat)

        for (instance in preview.instances) {
            val faces = ensureFacesForPose(engine, instance.posture, instance.height)
            if (faces.isEmpty()) continue

            val fillMat = if (instance.isActive) activeFillMat else dimmedFillMat
            val wireMat = if (instance.isActive) activeWireMat else dimmedWireMat

            Geometry.transform(
                instance.worldPosition.x,
                instance.worldPosition.y,
                instance.worldPosition.z,
                instance.worldRotation.x,
                instance.worldRotation.y,
                instance.worldRotation.z,
                instance.worldRotation.w,
                1f,
                1f,
                1f,
                out = scratchTx,
            )

            // Pass 1: translucent cyan ghost fill (TRIANGLES)
            var instanceFillTriangles = 0
            val fillEnt = EntityManager.get().create()
            tm.create(fillEnt)
            val fb = RenderableManager.Builder(faces.size)
            for (i in faces.indices) {
                val f = faces[i]
                fb.geometry(i, RenderableManager.PrimitiveType.TRIANGLES, f.vb, f.ib, f.indexOffset, f.indexCount)
                fb.material(i, fillMat)
                instanceFillTriangles += f.indexCount / 3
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
            activeTriangleCount += instanceFillTriangles

            // Pass 2: subtle outline wireframe (LINES)
            val wireFaces = faces.mapNotNull { face ->
                val wib = face.ensureWireframeIndexBuffer(engine)
                if (wib != null && face.wireframeIndexCount > 0) face to wib else null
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
                val _ = activeEntities.add(wireEnt)
                activeDrawCalls += wireFaces.size
            }
        }
    }

    private fun ensureFacesForPose(
        engine: Engine,
        posture: SitTargetPosture,
        height: SitTargetAvatarHeight,
    ): List<GpuFace> {
        val key = MeshKey(posture, height)
        cachedFacesByKey[key]?.let { if (it.isNotEmpty()) return it }

        if (cachedFacesByKey.size >= MAX_CACHED_POSES) {
            val oldestKey = cachedFacesByKey.keys.firstOrNull()
            if (oldestKey != null) {
                cachedFacesByKey.remove(oldestKey)?.forEach { it.destroy(engine) }
            }
        }

        val builtFaces = runCatching {
            SitTargetSolver.buildPosedGhostAvatarFaces(posture, height)
        }.getOrDefault(emptyList())
        val uploaded = if (builtFaces.isNotEmpty()) {
            Geometry.uploadConsolidatedStatic(engine, builtFaces, retainWireframeIndices = true)
        } else {
            emptyList()
        }
        val resolved = if (uploaded.isNotEmpty()) {
            uploaded
        } else {
            listOf(Geometry.upload(engine, WireframeEdgeIndexBuilder.buildUnitBoxFace(), retainWireframeIndices = true))
        }
        cachedFacesByKey[key] = resolved
        return resolved
    }

    private fun computeSignature(preview: SitTargetGhostPreview): Long {
        var h = 17L
        h = h * 31L + preview.instances.size
        for (inst in preview.instances) {
            h = h * 31L + inst.linkNumber
            h = h * 31L + inst.primLocalId
            h = h * 31L + inst.worldPosition.x.toBits()
            h = h * 31L + inst.worldPosition.y.toBits()
            h = h * 31L + inst.worldPosition.z.toBits()
            h = h * 31L + inst.worldRotation.x.toBits()
            h = h * 31L + inst.worldRotation.y.toBits()
            h = h * 31L + inst.worldRotation.z.toBits()
            h = h * 31L + inst.worldRotation.w.toBits()
            h = h * 31L + inst.posture.ordinal
            h = h * 31L + inst.height.ordinal
            h = h * 31L + if (inst.isActive) 1 else 0
        }
        return h
    }

    private fun clearActiveEntities(engine: Engine, scene: Scene) {
        for (i in 0 until activeEntities.size) {
            val ent = activeEntities[i]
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
        for (faces in cachedFacesByKey.values) {
            for (face in faces) {
                face.destroy(engine)
            }
        }
        cachedFacesByKey.clear()
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        clearActiveEntities(engine, scene)
        destroyCachedFaces(engine)
        lastSignature = 0L
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene)
    }

    fun abandonCpuOnly() {
        activeEntities.clear()
        activeMaterials.clear()
        cachedFacesByKey.clear()
        activeDrawCalls = 0
        activeTriangleCount = 0
        lastSignature = 0L
    }

    companion object {
        private const val MAX_CACHED_POSES: Int = 6
        private const val ACTIVE_FILL_R: Float = 0.13f
        private const val ACTIVE_FILL_G: Float = 0.83f
        private const val ACTIVE_FILL_B: Float = 0.93f
        private const val ACTIVE_FILL_A: Float = 0.42f
        private const val ACTIVE_WIRE_R: Float = 0.54f
        private const val ACTIVE_WIRE_G: Float = 0.92f
        private const val ACTIVE_WIRE_B: Float = 1.0f
        private const val ACTIVE_WIRE_A: Float = 0.72f
        private const val DIMMED_FILL_R: Float = 0.30f
        private const val DIMMED_FILL_G: Float = 0.65f
        private const val DIMMED_FILL_B: Float = 0.78f
        private const val DIMMED_FILL_A: Float = 0.18f
        private const val DIMMED_WIRE_R: Float = 0.45f
        private const val DIMMED_WIRE_G: Float = 0.78f
        private const val DIMMED_WIRE_B: Float = 0.88f
        private const val DIMMED_WIRE_A: Float = 0.35f
    }
}
