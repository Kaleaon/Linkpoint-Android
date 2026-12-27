package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicsOverlayDataBatcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.world.shared.PhysicsOverlayCollector
import app.linkpoint.viewer.world.shared.PhysicsShapeOverlayPalette
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.UUID

/**
 * On-demand OpenGL ES Physics Shapes debug overlay mirroring Second Life's
 * `LLPipeline::renderPhysicsDisplay()`.
 *
 * - Issues zero `GetObjectPhysicsData` or `physics_convex`/`physics_mesh` requests while
 *   `RenderDebugFilter.showPhysicsShapes` is `false`.
 * - Draws color-coded translucent collision fills (`GL_TRIANGLES`) and wire outlines (`GL_LINES`)
 *   for prims and meshes within `physicsOverlayRangeMeters`.
 * - Releases all cached GPU buffers immediately when disabled or on memory trim.
 */
internal class GlesPhysicsOverlayRenderer(
    private val session: ViewerSession,
    private val meshes: MeshFetcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val batcher = PhysicsOverlayDataBatcher(
        scope = scope,
        fetchBatch = { ids -> session.requestObjectPhysicsDataBatch(ids) },
    )

    private var unitBoxBuffer: GlesMeshBuffer? = null
    private val meshPhysicsGpuCache = LinkedHashMap<Pair<UUID, Boolean>, List<GlesMeshBuffer>>(32, 0.75f, true)
    private val scratchModel = FloatArray(16)

    fun syncAndDraw(
        program: GlesProgram?,
        viewProj: FloatArray,
        whiteTextureId: Int,
        filter: RenderDebugFilter,
        cameraPos: Vec3,
        maxDrawDistanceMeters: Float,
        isEs3: Boolean,
        directToneMap: Boolean,
        counters: GlesFrameCounters? = null,
    ) {
        if (!filter.showPhysicsShapes) {
            batcher.setEnabled(false)
            meshes.setPhysicsShapesOverlayEnabled(false)
            if (meshPhysicsGpuCache.isNotEmpty() || unitBoxBuffer != null) {
                clearGpuResources()
            }
            return
        }
        if (program == null) return

        batcher.setEnabled(true)
        meshes.setPhysicsShapesOverlayEnabled(true)

        val effectiveRange = minOf(filter.physicsOverlayRangeMeters, maxDrawDistanceMeters)
            .coerceIn(RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS, RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS)
        val opacity = filter.physicsOverlayOpacity.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
        )

        val plan = PhysicsOverlayCollector.collect(
            scene = session.scene,
            cameraPos = cameraPos,
            maxRangeMeters = effectiveRange,
            maxObjects = MAX_OVERLAY_OBJECTS,
        )
        if (plan.missingPhysicsDataIds.isNotEmpty()) {
            batcher.enqueueAndMaybeDispatch(plan.missingPhysicsDataIds)
        }
        if (plan.targets.isEmpty()) return

        val fallbackBox = ensureUnitBoxBuffer(isEs3) ?: return

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        program.use()
        bindGlesPhysicsOverlayUniforms(
            usesFrameUbo = program.usesFrameUbo,
            viewProj = viewProj,
            whiteTextureId = whiteTextureId,
            directToneMap = directToneMap,
            uniformLocation = program::uniform,
            uploadMat4 = { loc, value -> GLES20.glUniformMatrix4fv(loc, 1, false, value, 0) },
            uploadFloat = GLES20::glUniform1f,
            uploadVec2 = GLES20::glUniform2f,
            uploadVec4 = GLES20::glUniform4f,
            uploadInt = GLES20::glUniform1i,
            bindTextureUnit0 = { texId ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            },
        )

        val modelLoc = program.uniform("uModel")
        val colorLoc = program.uniform("uColor")

        for (target in plan.targets) {
            val buffers = resolvePhysicsBuffers(target.meshAssetId, target.physicsShapeType, isEs3, fallbackBox)
            if (buffers.isEmpty()) continue

            val _ = composeTrsMatrix(
                px = target.worldPos.x,
                py = target.worldPos.y,
                pz = target.worldPos.z,
                qx = target.worldRot.x,
                qy = target.worldRot.y,
                qz = target.worldRot.z,
                qw = target.worldRot.w,
                sx = target.scale.x,
                sy = target.scale.y,
                sz = target.scale.z,
                out = scratchModel,
            )
            if (modelLoc >= 0) {
                GLES20.glUniformMatrix4fv(modelLoc, 1, false, scratchModel, 0)
            }

            // Pass 1: translucent collision fill (GL_TRIANGLES)
            val fillCol = PhysicsShapeOverlayPalette.fillColor(target.physicsShapeType, opacity)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, fillCol.r, fillCol.g, fillCol.b, fillCol.a)
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = false)
                counters?.recordIndexedTriangles(buf.indexCount)
            }

            // Pass 2: crisp collision wire outline (GL_LINES)
            val wireCol = PhysicsShapeOverlayPalette.wireColor(target.physicsShapeType, opacity)
            if (colorLoc >= 0) {
                GLES20.glUniform4f(colorLoc, wireCol.r, wireCol.g, wireCol.b, wireCol.a)
            }
            for (buf in buffers) {
                GlesGeometryBuilder.drawMesh(program, buf, wireframe = true)
            }
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
    }

    private fun resolvePhysicsBuffers(
        meshAssetId: UUID?,
        physicsShapeType: Int,
        isEs3: Boolean,
        fallbackBox: GlesMeshBuffer,
    ): List<GlesMeshBuffer> {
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

        val uploaded = decoded.flatMap { face ->
            GlesGeometryBuilder.uploadStaticFaces(
                face,
                dynamicUsage = false,
                isEs3 = isEs3,
                retainWireframeIndices = true,
            )
        }
        if (uploaded.isEmpty()) return listOf(fallbackBox)
        meshPhysicsGpuCache[cacheKey] = uploaded
        while (meshPhysicsGpuCache.size > MAX_CACHED_PHYSICS_MESHES) {
            val it = meshPhysicsGpuCache.entries.iterator()
            if (!it.hasNext()) break
            val eldest = it.next()
            it.remove()
            for (b in eldest.value) b.destroy()
        }
        return uploaded
    }

    private fun ensureUnitBoxBuffer(isEs3: Boolean): GlesMeshBuffer? {
        unitBoxBuffer?.let { return it }
        return GlesGeometryBuilder.uploadStatic(
            WireframeEdgeIndexBuilder.buildUnitBoxFace(),
            dynamicUsage = false,
            isEs3 = isEs3,
            retainWireframeIndices = true,
        )?.also { unitBoxBuffer = it }
    }

    fun resetAfterContextLoss() {
        meshPhysicsGpuCache.clear()
        unitBoxBuffer = null
    }

    fun clearGpuResources() {
        for (buffers in meshPhysicsGpuCache.values) {
            for (b in buffers) b.destroy()
        }
        meshPhysicsGpuCache.clear()
        unitBoxBuffer?.destroy()
        unitBoxBuffer = null
    }

    fun destroy() {
        batcher.setEnabled(false)
        meshes.setPhysicsShapesOverlayEnabled(false)
        clearGpuResources()
        scope.cancel()
    }

    companion object {
        private const val MAX_OVERLAY_OBJECTS: Int = 96
        private const val MAX_CACHED_PHYSICS_MESHES: Int = 64
    }
}

/**
 * Binds `PRIM_UNLIT` pass-level uniforms for the physics shapes overlay.
 *
 * - Gates `uViewProj` and `uToneMapEnabled` on `!usesFrameUbo` because ES 3.0 supplies both via
 *   `FrameUniforms`.
 * - Uploads identity `vec2` rotation `(1, 0)` to `uUvRot` matching `uniform vec2 uUvRot`.
 * - Resets inherited fragment flags (`uPremulAlpha`, `uTexFlipY`, and ES 3.0 `uColorTexLinear`)
 *   so prior transparent or flipped draws on the shared `PRIM_UNLIT` program cannot darken or
 *   corrupt straight-alpha collision overlays.
 * - Binds `whiteTextureId` on texture unit 0 and assigns `uTex = 0`.
 */
internal fun bindGlesPhysicsOverlayUniforms(
    usesFrameUbo: Boolean,
    viewProj: FloatArray,
    whiteTextureId: Int,
    directToneMap: Boolean,
    uniformLocation: (String) -> Int,
    uploadMat4: (location: Int, value: FloatArray) -> Unit,
    uploadFloat: (location: Int, value: Float) -> Unit,
    uploadVec2: (location: Int, x: Float, y: Float) -> Unit,
    uploadVec4: (location: Int, x: Float, y: Float, z: Float, w: Float) -> Unit,
    uploadInt: (location: Int, value: Int) -> Unit,
    bindTextureUnit0: (textureId: Int) -> Unit,
) {
    if (!usesFrameUbo) {
        val vpLoc = uniformLocation("uViewProj")
        if (vpLoc >= 0) uploadMat4(vpLoc, viewProj)
        val toneLoc = uniformLocation("uToneMapEnabled")
        if (toneLoc >= 0) uploadFloat(toneLoc, if (directToneMap) 1f else 0f)
    }
    val uvLoc = uniformLocation("uUvTransform")
    if (uvLoc >= 0) uploadVec4(uvLoc, 1f, 1f, 0f, 0f)
    val uvRotLoc = uniformLocation("uUvRot")
    if (uvRotLoc >= 0) uploadVec2(uvRotLoc, 1f, 0f)
    val glowLoc = uniformLocation("uGlow")
    if (glowLoc >= 0) uploadFloat(glowLoc, 0.15f)
    val alphaCutLoc = uniformLocation("uAlphaCutoff")
    if (alphaCutLoc >= 0) uploadFloat(alphaCutLoc, 0f)
    val premulAlphaLoc = uniformLocation("uPremulAlpha")
    if (premulAlphaLoc >= 0) uploadFloat(premulAlphaLoc, 0f)
    val texFlipYLoc = uniformLocation("uTexFlipY")
    if (texFlipYLoc >= 0) uploadFloat(texFlipYLoc, 0f)
    val colorTexLinearLoc = uniformLocation("uColorTexLinear")
    if (colorTexLinearLoc >= 0) uploadVec2(colorTexLinearLoc, 0f, 0f)

    bindTextureUnit0(whiteTextureId)
    val texLoc = uniformLocation("uTex")
    if (texLoc >= 0) uploadInt(texLoc, 0)
}
