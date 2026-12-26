package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene

/** Per-mode RGBA color palette for [OfflineStudioFloorGrid]. */
internal class StudioFloorGridPalette(
    val minorColor: FloatArray,
    val majorColor: FloatArray,
    val xAxisColor: FloatArray,
    val yAxisColor: FloatArray,
) {
    companion object {
        val BUILD_STUDIO = StudioFloorGridPalette(
            minorColor = floatArrayOf(0.32f, 0.36f, 0.44f, 0.65f),
            majorColor = floatArrayOf(0.46f, 0.52f, 0.62f, 0.85f),
            xAxisColor = floatArrayOf(0.88f, 0.28f, 0.28f, 0.95f),
            yAxisColor = floatArrayOf(0.28f, 0.82f, 0.42f, 0.95f),
        )
        val AR_SPATIAL_INSPECTOR = StudioFloorGridPalette(
            minorColor = floatArrayOf(0.32f, 0.36f, 0.42f, 0.40f),
            majorColor = floatArrayOf(0.48f, 0.54f, 0.62f, 0.65f),
            xAxisColor = floatArrayOf(0.88f, 0.34f, 0.34f, 0.85f),
            yAxisColor = floatArrayOf(0.34f, 0.82f, 0.48f, 0.85f),
        )
    }
}

/** Shared studio floor grid mesh helper for [OfflineBuildStudioRenderer] and [ArSpatialInspectorRenderer]. */
internal class OfflineStudioFloorGrid(val palette: StudioFloorGridPalette) {
    private val gridEntities = ArrayList<Int>()
    private val gridFaces = ArrayList<GpuFace>()

    val entities: List<Int> get() = gridEntities
    var isAttached: Boolean = false
        private set

    fun build(engine: Engine, scene: Scene?, materials: Materials?, lighting: Lighting, transform: FloatArray, outputLinear: Boolean) {
        val sc = scene ?: return
        val mats = materials ?: return
        clear(engine, sc)
        val gridMeshes = StudioFloorGridGeometry.build()
        addGridMesh(engine, sc, mats, gridMeshes.minorLines, palette.minorColor, lighting, transform, outputLinear)
        addGridMesh(engine, sc, mats, gridMeshes.majorLines, palette.majorColor, lighting, transform, outputLinear)
        addGridMesh(engine, sc, mats, gridMeshes.xAxis, palette.xAxisColor, lighting, transform, outputLinear)
        addGridMesh(engine, sc, mats, gridMeshes.yAxis, palette.yAxisColor, lighting, transform, outputLinear)
        isAttached = true
    }

    fun setTransform(engine: Engine, transform: FloatArray) = setTransformWith { entity ->
        val tm = engine.transformManager
        val ti = tm.getInstance(entity)
        if (ti != 0) tm.setTransform(ti, transform)
    }

    internal fun setTransformWith(applyEntityTransform: (Int) -> Unit) = gridEntities.forEach(applyEntityTransform)

    fun setVisible(scene: Scene?, visible: Boolean) {
        val sc = scene ?: return
        setVisibleWith(visible, sc::addEntity, sc::remove)
    }

    internal fun setVisibleWith(visible: Boolean, addEntity: (Int) -> Unit, removeEntity: (Int) -> Unit) {
        if (visible == isAttached) return
        for (entity in gridEntities) if (visible) addEntity(entity) else removeEntity(entity)
        isAttached = visible
    }

    fun clear(engine: Engine, scene: Scene?) {
        val em = EntityManager.get()
        clearWith(
            removeEntity = { scene?.remove(it) },
            destroyEntity = { entity ->
                engine.destroyEntity(entity)
                em.destroy(entity)
            },
            destroyFace = { it.destroy(engine) },
        )
    }

    internal fun clearWith(removeEntity: (Int) -> Unit, destroyEntity: (Int) -> Unit, destroyFace: (GpuFace) -> Unit) {
        for (entity in gridEntities) {
            removeEntity(entity)
            destroyEntity(entity)
        }
        gridEntities.clear()
        gridFaces.forEach(destroyFace)
        gridFaces.clear()
        isAttached = false
    }

    fun abandonCpuOnly() {
        gridEntities.clear()
        gridFaces.clear()
        isAttached = false
    }

    internal fun populateEntitiesForTest(entities: List<Int>, attached: Boolean = true) {
        gridEntities.clear()
        val _ = gridEntities.addAll(entities)
        isAttached = attached
    }

    private fun addGridMesh(
        engine: Engine,
        sc: Scene,
        mats: Materials,
        face: MeshFace,
        color: FloatArray,
        lighting: Lighting,
        transform: FloatArray,
        outputLinear: Boolean,
    ) {
        if (face.vertexCount == 0 || face.indices.isEmpty()) return
        val gpuFace = Geometry.upload(engine, face)
        val mi = mats.face(
            app = FaceAppearance(FaceAppearance.NULL_ID, color, repeatU = 1f, repeatV = 1f, glow = 0f, fullbright = true),
            texture = null,
            blend = color[3] < 0.99f,
            light = lighting,
            doubleSided = true,
            outputLinear = outputLinear,
        )
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(GRID_BOUNDS)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, gpuFace.vb, gpuFace.ib, gpuFace.indexOffset, gpuFace.indexCount)
            .material(0, mi)
            .culling(false)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, entity)
        val tm = engine.transformManager
        if (tm.getInstance(entity) == 0) tm.create(entity)
        val ti = tm.getInstance(entity)
        if (ti != 0) tm.setTransform(ti, transform)
        sc.addEntity(entity)
        val _ = gridEntities.add(entity)
        val _ = gridFaces.add(gpuFace)
    }

    companion object {
        private val GRID_BOUNDS = Box(0f, 0f, 0f, 16f, 16f, 0.25f)
    }
}
