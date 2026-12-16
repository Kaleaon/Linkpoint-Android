package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.RenderTarget
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shared Filament GPU GGX cubemap prefilter pass used by both [LocalProbeCapturePass] and
 * [ReflectionsManager].
 *
 * Reuses [Materials.probeGgxPrefilter] (`materials/probe_ggx_prefilter.mat`) to render mip 0
 * (direct copy) and mips 1..(levels-1) (filtered Hammersley GGX importance sampling matching
 * [DynamicCubemap]'s perceptual-roughness mapping) from a box-mipped source cubemap into a
 * destination cubemap (`COLOR_ATTACHMENT | SAMPLEABLE`).
 *
 * All [prefilter] calls MUST run strictly on the Filament render thread between
 * `Renderer.beginFrame` and `Renderer.endFrame`.
 */
internal class CubemapGgxPrefilter(
    private val engine: Engine,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    private val materialProvider: () -> Material? = { null },
) {
    private class PrefilterResources(
        val scene: Scene,
        val cameraEntity: Int,
        val view: View,
        val vertexBuffer: VertexBuffer,
        val indexBuffer: IndexBuffer,
        val quadEntity: Int,
        val sampler: TextureSampler,
    )

    private var resources: PrefilterResources? = null
    private var initFailed: Boolean = false

    /** True when the prefilter material is loaded and offscreen resources have not failed init. */
    val isMaterialAvailable: Boolean
        get() = !initFailed && materialProvider() != null

    private fun retireTexture(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun destroyTextureImmediately(texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.destroyImmediately(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun allocateOutputCubemap(
        size: Int,
        levels: Int,
        format: Texture.InternalFormat,
        usage: Int,
    ): Texture? = try {
        Texture.Builder()
            .width(size)
            .height(size)
            .levels(levels)
            .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
            .format(format)
            .usage(usage)
            .build(engine)
    } catch (_: Exception) {
        null
    }

    private fun ensureResources(material: Material): PrefilterResources? {
        resources?.let { return it }
        if (initFailed) return null
        var createdScene: Scene? = null
        var createdCamEntity = 0
        var createdView: View? = null
        var createdVb: VertexBuffer? = null
        var createdIb: IndexBuffer? = null
        var createdQuadEntity = 0
        return try {
            val pScene = engine.createScene().also { createdScene = it }
            val pCamEntity = EntityManager.get().create().also { createdCamEntity = it }
            val pCam = engine.createCamera(pCamEntity)
            val pView = engine.createView().also { createdView = it }
            pView.scene = pScene
            pView.camera = pCam
            pView.isPostProcessingEnabled = false
            pView.isShadowingEnabled = false
            pView.isScreenSpaceRefractionEnabled = false
            pView.antiAliasing = View.AntiAliasing.NONE
            pView.dithering = View.Dithering.NONE
            pView.isFrustumCullingEnabled = false

            // Single device-space fullscreen triangle covering NDC [-1, 1]^2 with zero diagonal seam.
            val verts = floatArrayOf(
                -1f, -1f, 0f,
                3f, -1f, 0f,
                -1f, 3f, 0f,
            )
            val vb = VertexBuffer.Builder()
                .bufferCount(1)
                .vertexCount(3)
                .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
                .build(engine)
                .also { createdVb = it }
            val vd = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).apply {
                for (v in verts) putFloat(v)
                flip()
            }
            vb.setBufferAt(engine, 0, vd)

            val ib = IndexBuffer.Builder()
                .indexCount(3)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
                .also { createdIb = it }
            val id = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder()).apply {
                putShort(0)
                putShort(1)
                putShort(2)
                flip()
            }
            ib.setBuffer(engine, id)

            val quadEntity = EntityManager.get().create().also { createdQuadEntity = it }
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 2f, 2f, 2f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 3)
                .material(0, material.defaultInstance)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .build(engine, quadEntity)
            pScene.addEntity(quadEntity)

            val sampler = TextureSampler(
                TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
                TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE,
            )
            PrefilterResources(
                scene = pScene,
                cameraEntity = pCamEntity,
                view = pView,
                vertexBuffer = vb,
                indexBuffer = ib,
                quadEntity = quadEntity,
                sampler = sampler,
            ).also { resources = it }
        } catch (_: Exception) {
            initFailed = true
            if (createdQuadEntity != 0) {
                createdScene?.remove(createdQuadEntity)
                engine.destroyEntity(createdQuadEntity)
                EntityManager.get().destroy(createdQuadEntity)
            }
            createdVb?.let { engine.destroyVertexBuffer(it) }
            createdIb?.let { engine.destroyIndexBuffer(it) }
            createdView?.let { engine.destroyView(it) }
            if (createdCamEntity != 0) {
                engine.destroyCameraComponent(createdCamEntity)
                EntityManager.get().destroy(createdCamEntity)
            }
            createdScene?.let { engine.destroyScene(it) }
            null
        }
    }

    /**
     * Render a GGX roughness-prefiltered cubemap from [sourceCubemap] (whose box mip chain has
     * already been generated via [Texture.generateMipmaps]). Populates mip 0 (direct copy) and
     * mips 1..([levels]-1) using [DynamicCubemap]'s GGX roughness mapping. Returns `null` if the
     * prefilter material is unavailable or any GPU step fails, cleaning up the destination target
     * safely via [LocalProbeTextureLifecycle.cleanupFailedPrefilterTarget].
     */
    fun prefilter(
        renderer: Renderer,
        sourceCubemap: Texture,
        size: Int,
        levels: Int,
        format: Texture.InternalFormat = Texture.InternalFormat.R11F_G11F_B10F,
        usage: Int = OUTPUT_USAGE,
        allocateDestination: () -> Texture? = { allocateOutputCubemap(size, levels, format, usage) },
    ): Texture? {
        val material = materialProvider() ?: return null
        val res = ensureResources(material) ?: return null
        val destCubemap = allocateDestination() ?: return null
        val rm = engine.renderableManager
        val renderableInstance = rm.getInstance(res.quadEntity)
        if (renderableInstance == 0) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        val mi = try {
            material.createInstance()
        } catch (_: Exception) {
            destroyTextureImmediately(destCubemap)
            return null
        }

        var activeTarget: RenderTarget? = null
        var renderSubmitted = false
        return try {
            mi.setParameter("uSourceCubemap", sourceCubemap, res.sampler)
            mi.setParameter("uSourceResolution", size.toFloat())
            mi.setParameter("uMaxMipLevel", (levels - 1).toFloat())
            rm.setMaterialInstanceAt(renderableInstance, 0, mi)

            for (level in 0 until levels) {
                val levelSize = DynamicCubemap.mipSizeForLevel(size, level)
                val roughness = DynamicCubemap.ggxPerceptualRoughnessForLevel(level, levels)
                val sampleCount = DynamicCubemap.ggxSampleCountForLevel(level)
                mi.setParameter("uRoughness", roughness)
                mi.setParameter("uSampleCount", sampleCount.toFloat())
                mi.setParameter("uMipLevel", level.toFloat())
                res.view.viewport = Viewport(0, 0, levelSize, levelSize)

                for (faceIndex in 0 until CUBEMAP_FACES.size) {
                    val face = CUBEMAP_FACES[faceIndex]
                    mi.setParameter("uFaceIndex", faceIndex.toFloat())
                    val target = RenderTarget.Builder()
                        .texture(RenderTarget.AttachmentPoint.COLOR0, destCubemap)
                        .mipLevel(RenderTarget.AttachmentPoint.COLOR0, level)
                        .layer(RenderTarget.AttachmentPoint.COLOR0, face.ordinal)
                        .build(engine)
                    activeTarget = target
                    res.view.renderTarget = target
                    renderSubmitted = true
                    renderer.render(res.view)
                    res.view.renderTarget = null
                    engine.destroyRenderTarget(target)
                    activeTarget = null
                }
            }
            destCubemap
        } catch (_: Exception) {
            res.view.renderTarget = null
            activeTarget?.let { engine.destroyRenderTarget(it) }
            LocalProbeTextureLifecycle.cleanupFailedPrefilterTarget(
                destCubemap = destCubemap,
                renderSubmitted = renderSubmitted,
                retire = ::retireTexture,
                destroyImmediately = ::destroyTextureImmediately,
            )
            null
        } finally {
            res.view.renderTarget = null
            rm.setMaterialInstanceAt(renderableInstance, 0, material.defaultInstance)
            engine.destroyMaterialInstance(mi)
        }
    }

    fun destroy() {
        val res = resources ?: return
        resources = null
        res.view.renderTarget = null
        res.scene.remove(res.quadEntity)
        engine.destroyEntity(res.quadEntity)
        EntityManager.get().destroy(res.quadEntity)
        engine.destroyVertexBuffer(res.vertexBuffer)
        engine.destroyIndexBuffer(res.indexBuffer)
        engine.destroyView(res.view)
        engine.destroyCameraComponent(res.cameraEntity)
        EntityManager.get().destroy(res.cameraEntity)
        engine.destroyScene(res.scene)
    }

    companion object {
        /**
         * Filament `Texture.Usage` flags for GPU-prefiltered cubemap outputs: rendered into via
         * `RenderTarget` color attachments and sampled by `IndirectLight`, `Skybox`, and water.
         */
        internal const val OUTPUT_USAGE: Int =
            Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE

        private val CUBEMAP_FACES: Array<Texture.CubemapFace> = arrayOf(
            Texture.CubemapFace.POSITIVE_X,
            Texture.CubemapFace.NEGATIVE_X,
            Texture.CubemapFace.POSITIVE_Y,
            Texture.CubemapFace.NEGATIVE_Y,
            Texture.CubemapFace.POSITIVE_Z,
            Texture.CubemapFace.NEGATIVE_Z,
        )
    }
}
