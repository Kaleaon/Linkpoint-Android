package app.linkpoint.viewer.world

import android.content.Context
import android.view.Choreographer
import android.view.SurfaceHolder
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.PlanetMesh
import app.linkpoint.core.worlds.Quatd
import app.linkpoint.core.worlds.Vec3d
import app.linkpoint.core.worlds.WorldSession
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.SwapChain
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * B0 planet renderer: Filament surface + seeded cubesphere terrain + sea
 * sphere + avatar marker, driven by a [WorldSession].
 *
 * Deliberately separate from WorldRenderer (which is Linden-session-shaped).
 * Shared with the Linden path: Filament engine/surface lifecycle pattern,
 * [Materials] (prim/flat), and the tangent-quat vertex packing in [Geometry].
 *
 * Precision: session state is f64 world space; conversion to f32 happens
 * here at upload, relative to the planet centre / camera.
 */
class PlanetRenderer(
    context: Context,
    private val session: WorldSession,
    /** Current control intent, read each frame; pads write, renderer consumes. */
    val input: () -> MoveInput,
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback {

    private val engine: Engine = Engine.create(Engine.Backend.OPENGL)
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val materials = Materials(engine, context)
    private var swapChain: SwapChain? = null
    private var width = 1
    private var height = 1
    private var lastFrameNs = 0L

    @Volatile
    private var destroyed = false

    private val entities = mutableListOf<Int>()
    private val vertexBuffers = mutableListOf<VertexBuffer>()
    private val indexBuffers = mutableListOf<IndexBuffer>()
    private val instances = mutableListOf<MaterialInstance>()
    private val avatarTransform = FloatArray(16)
    private val meshScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val meshLoadJob: Job
    private var avatarEntity = 0
    private var skybox: Skybox? = null

    init {
        view.scene = scene
        view.camera = camera
        skybox = Skybox.Builder().color(0.35f, 0.55f, 0.85f, 1f).build(engine).also { scene.skybox = it }
        avatarEntity = buildAvatarMarker()
        meshLoadJob = PlanetMeshLoader.launchLoad(
            scope = meshScope,
            session = session,
            isDestroyed = { destroyed },
            onReady = { meshes ->
                uploadTerrain(meshes.terrain)
                uploadSea(meshes.sea)
            },
        )
    }

    private fun primInstance(r: Float, g: Float, b: Float, a: Float = 1f): MaterialInstance = materials.prim.createInstance().also { mi ->
        mi.setParameter("uColor", r, g, b, a)
        mi.setParameter("uLightDir", 0.4f, 0.8f, 0.45f)
        mi.setParameter("uLightColor", 0.85f, 0.82f, 0.75f)
        mi.setParameter("uAmbientColor", 0.35f, 0.38f, 0.42f)
        mi.setParameter("uGlow", 0f)
        mi.setParameter("uUseTexture", 0f)
        mi.setParameter("uFullbright", 0f)
        mi.setParameter("uUvXform", 1f, 1f, 0f, 0f)
        mi.setParameter("uRotation", 0f)
        mi.setParameter("uTexture", materials.white, materials.sampler)
        instances += mi
    }

    /** Upload interleaved position + tangent-quat + uv (the prim material layout). */
    private fun upload(positions: FloatArray, normals: FloatArray, uvs: FloatArray, indices: IntArray, mi: MaterialInstance, bounds: Float): Int {
        val vertexCount = positions.size / 3
        val data = ByteBuffer.allocateDirect(vertexCount * Geometry.STRIDE).order(ByteOrder.nativeOrder())
        for (v in 0 until vertexCount) {
            data.putFloat(positions[v * 3])
            data.putFloat(positions[v * 3 + 1])
            data.putFloat(positions[v * 3 + 2])
            Geometry.packNormalToTangentQuatShort4(normals[v * 3], normals[v * 3 + 1], normals[v * 3 + 2], data)
            data.putFloat(uvs[v * 2])
            data.putFloat(uvs[v * 2 + 1])
        }
        data.flip()
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, Geometry.STRIDE)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, Geometry.STRIDE)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, Geometry.STRIDE)
            .build(engine)
        vb.setBufferAt(engine, 0, data)
        val ibData = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder())
        indices.forEach { ibData.putInt(it) }
        ibData.flip()
        val ib = IndexBuffer.Builder().indexCount(indices.size)
            .bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        ib.setBuffer(engine, ibData)
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, bounds, bounds, bounds))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, indices.size)
            .material(0, mi)
            .culling(false).castShadows(false).receiveShadows(false)
            .build(engine, entity)
        scene.addEntity(entity)
        entities += entity
        vertexBuffers += vb
        indexBuffers += ib
        return entity
    }

    private fun uploadTerrain(mesh: PlanetMesh) {
        val _ = upload(
            mesh.positions,
            mesh.normals,
            mesh.uvs,
            mesh.indices,
            primInstance(0.32f, 0.62f, 0.30f),
            (session.params.radius + 8.0).toFloat(),
        )
    }

    private fun uploadSea(mesh: PlanetMesh) {
        val mi = materials.flat.createInstance().also {
            it.setParameter("uColor", 0.10f, 0.35f, 0.75f, 0.72f)
            instances += it
        }
        // flat material needs only POSITION; reuse upload layout harmlessly
        // (extra attributes are ignored by Filament if undeclared).
        val _ = upload(
            mesh.positions,
            mesh.normals,
            mesh.uvs,
            mesh.indices,
            mi,
            (session.params.radius + 1.0).toFloat(),
        )
    }

    private fun buildAvatarMarker(): Int {
        // Octahedron marker, 0.5 m wide, 1.7 m tall, origin at feet.
        val pos = floatArrayOf(
            0f, 1.7f, 0f, 0f, 0f, 0f,
            0.25f, 0.85f, 0f, -0.25f, 0.85f, 0f, 0f, 0.85f, 0.25f, 0f, 0.85f, -0.25f,
        )
        val nrm = FloatArray(pos.size) { if (it % 3 == 1) 1f else 0f }
        val uv = FloatArray(12)
        val idx = intArrayOf(
            0, 4, 2, 0, 3, 4, 0, 5, 3, 0, 2, 5,
            1, 2, 4, 1, 4, 3, 1, 3, 5, 1, 5, 2,
        )
        return upload(pos, nrm, uv, idx, primInstance(0.95f, 0.55f, 0.15f), 2f)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (swapChain == null) swapChain = engine.createSwapChain(holder.surface)
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        view.viewport = Viewport(0, 0, this.width, this.height)
        camera.setProjection(60.0, this.width.toDouble() / this.height.toDouble(), 0.1, 2000.0, Camera.Fov.VERTICAL)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Choreographer.getInstance().removeFrameCallback(this)
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
    }

    override fun doFrame(frameTimeNs: Long) {
        if (destroyed) return
        Choreographer.getInstance().postFrameCallback(this)
        val dt = if (lastFrameNs == 0L) 0.0 else (frameTimeNs - lastFrameNs) / 1e9
        lastFrameNs = frameTimeNs
        session.tick(input(), dt)

        // Avatar marker transform from f64 state, converted at upload.
        val st = session.state
        val tm = engine.transformManager
        val inst = tm.getInstance(avatarEntity)
        if (inst != 0) {
            writeAvatarTransform(st.position, st.orientation, avatarTransform)
            tm.setTransform(inst, avatarTransform)
        }

        val (camPos, _) = session.cameraPose()
        val look = st.position + st.up * 1.6
        camera.lookAt(camPos.x, camPos.y, camPos.z, look.x, look.y, look.z, st.up.x, st.up.y, st.up.z)

        val sc = swapChain ?: return
        if (renderer.beginFrame(sc, frameTimeNs)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        meshLoadJob.cancel()
        meshScope.cancel()
        Choreographer.getInstance().removeFrameCallback(this)
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
        entities.forEach { e ->
            scene.remove(e)
            engine.destroyEntity(e)
            EntityManager.get().destroy(e)
        }
        vertexBuffers.forEach { engine.destroyVertexBuffer(it) }
        indexBuffers.forEach { engine.destroyIndexBuffer(it) }
        instances.forEach { engine.destroyMaterialInstance(it) }
        skybox?.let { engine.destroySkybox(it) }
        materials.destroy()
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyRenderer(renderer)
        engine.destroy()
    }
}

internal fun writeAvatarTransform(position: Vec3d, orientation: Quatd, out: FloatArray) {
    val x = orientation.x
    val y = orientation.y
    val z = orientation.z
    val w = orientation.w
    // Column-major T * R.
    out[0] = (1.0 - 2.0 * (y * y + z * z)).toFloat()
    out[1] = (2.0 * (x * y + z * w)).toFloat()
    out[2] = (2.0 * (x * z - y * w)).toFloat()
    out[3] = 0f
    out[4] = (2.0 * (x * y - z * w)).toFloat()
    out[5] = (1.0 - 2.0 * (x * x + z * z)).toFloat()
    out[6] = (2.0 * (y * z + x * w)).toFloat()
    out[7] = 0f
    out[8] = (2.0 * (x * z + y * w)).toFloat()
    out[9] = (2.0 * (y * z - x * w)).toFloat()
    out[10] = (1.0 - 2.0 * (x * x + y * y)).toFloat()
    out[11] = 0f
    out[12] = position.x.toFloat()
    out[13] = position.y.toFloat()
    out[14] = position.z.toFloat()
    out[15] = 1f
}

internal data class GeneratedPlanetMeshes(
    val terrain: PlanetMesh,
    val sea: PlanetMesh,
)

internal object PlanetMeshLoader {
    const val TERRAIN_RESOLUTION = 48
    const val SEA_RESOLUTION = 32

    suspend fun generateMeshes(session: WorldSession): GeneratedPlanetMeshes {
        currentCoroutineContext().ensureActive()
        val terrain = PlanetMesh.generate(session, resolution = TERRAIN_RESOLUTION)
        currentCoroutineContext().ensureActive()
        // Sea-level sphere: terrain below radius reads as ocean floor.
        val seaSession = object : WorldSession by session {
            override fun heightAt(direction: Vec3d): Double = 0.0
        }
        val sea = PlanetMesh.generate(seaSession, resolution = SEA_RESOLUTION)
        return GeneratedPlanetMeshes(terrain = terrain, sea = sea)
    }

    fun launchLoad(
        scope: CoroutineScope,
        session: WorldSession,
        computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
        uploadDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        isDestroyed: () -> Boolean,
        onReady: (GeneratedPlanetMeshes) -> Unit,
    ): Job = scope.launch(computeDispatcher) {
        if (isDestroyed()) return@launch
        val meshes = generateMeshes(session)
        withContext(uploadDispatcher) {
            if (!isDestroyed()) {
                onReady(meshes)
            }
        }
    }
}
