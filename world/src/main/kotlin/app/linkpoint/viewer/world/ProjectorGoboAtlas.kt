package app.linkpoint.viewer.world

import android.os.Handler
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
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
import kotlin.math.min

/** Cached per-[Material] spotlight projector uniform capability flags. */
internal data class ProjectorParamCaps(
    val hasProjector: Boolean,
    val hasProjMap: Boolean,
    val hasProjUvRect: Boolean,
) {
    companion object {
        fun resolve(hasParameter: (String) -> Boolean): ProjectorParamCaps = ProjectorParamCaps(
            hasProjector = hasParameter("uUseProjector"),
            hasProjMap = hasParameter("uProjMap"),
            hasProjUvRect = hasParameter("uProjUvRect0") && hasParameter("uProjUvRect1"),
        )
    }
}

/**
 * Pure-Kotlin 2-slot projector gobo atlas planner, cache state machine, and UV sub-rect math.
 *
 * When only one spotlight projector is active or both projectors share the same gobo texture,
 * [State.resolvePlan] binds the source texture directly with [FULL_UV_RECT] (`[0, 0, 1, 1]`)
 * for zero atlas overhead. When two active projectors use distinct gobo textures, they are packed
 * side-by-side into a `1024x512` (`2 * 512x512`) RGBA8 atlas with a [GUTTER_PX]-pixel clamped-edge
 * gutter around each slot and clamped strictly to [SLOT0_UV_RECT] / [SLOT1_UV_RECT] in
 * `materials/include/pbr_projector_helper.glsl` (zero added samplers, preserving FL1's 9-sampler cap).
 */
object ProjectorGoboAtlas {
    const val SLOT_SIZE: Int = 512
    const val ATLAS_WIDTH: Int = SLOT_SIZE * 2
    const val ATLAS_HEIGHT: Int = SLOT_SIZE
    const val GUTTER_PX: Int = 16
    const val ATLAS_MIP_LEVELS: Int = 5
    const val ATLAS_MAX_SAFE_LOD: Float = 4f
    const val GUTTER_FRAC: Float = GUTTER_PX.toFloat() / SLOT_SIZE.toFloat()
    const val MATERIAL_PROJECTOR_GOBO_BLIT: String = "projector_gobo_blit"

    /**
     * Immutable Filament `Texture.Usage` flags for the 5-mip `1024x512` `RGBA8` gobo atlas texture.
     * Vulkan requires `GEN_MIPMAPPABLE` (`BLIT_SRC | BLIT_DST`) at `VkImage` creation time so
     * `Texture.generateMipmaps(engine)` can populate mip levels 1..4 safely.
     */
    const val ATLAS_TEXTURE_USAGE: Int =
        Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE or Texture.Usage.GEN_MIPMAPPABLE

    /**
     * Exact GPU byte size of the 5-level `1024x512` `RGBA8` atlas texture (levels 0..4 = `2,793,472` bytes).
     */
    const val ATLAS_ALLOCATED_BYTES: Long = 2_793_472L

    /** Compute exact mip-chain byte footprint for an `RGBA8` (4 bytes/px) 2D texture. */
    fun estimateAtlasBytes(
        width: Int = ATLAS_WIDTH,
        height: Int = ATLAS_HEIGHT,
        levels: Int = ATLAS_MIP_LEVELS,
    ): Long {
        if (width <= 0 || height <= 0 || levels <= 0) return 0L
        var total = 0L
        var w = width.toLong()
        var h = height.toLong()
        for (level in 0 until levels) {
            total += w * h * 4L
            w = (w shr 1).coerceAtLeast(1L)
            h = (h shr 1).coerceAtLeast(1L)
        }
        return total
    }

    /** Normalized UV sub-rectangle `(uMin, vMin, uMax, vMax)` inside `uProjMap`. */
    data class UvRect(
        val uMin: Float,
        val vMin: Float,
        val uMax: Float,
        val vMax: Float,
    ) {
        /**
         * Maps a projector cone UV `(u, v)` into this sub-rect and clamps strictly inside
         * `[uMin, uMax] x [vMin, vMax]` (matching `evalProjectorSlot` in `pbr_projector_helper.glsl`).
         */
        fun sampleClamped(u: Float, v: Float): Pair<Float, Float> {
            val mappedU = uMin + (uMax - uMin) * u
            val mappedV = vMin + (vMax - vMin) * v
            return mappedU.coerceIn(uMin, uMax) to mappedV.coerceIn(vMin, vMax)
        }
    }

    val FULL_UV_RECT: UvRect = UvRect(0f, 0f, 1f, 1f)

    val SLOT0_UV_RECT: UvRect = UvRect(
        uMin = GUTTER_PX.toFloat() / ATLAS_WIDTH.toFloat(),
        vMin = GUTTER_PX.toFloat() / ATLAS_HEIGHT.toFloat(),
        uMax = (SLOT_SIZE - GUTTER_PX).toFloat() / ATLAS_WIDTH.toFloat(),
        vMax = (SLOT_SIZE - GUTTER_PX).toFloat() / ATLAS_HEIGHT.toFloat(),
    )

    val SLOT1_UV_RECT: UvRect = UvRect(
        uMin = (SLOT_SIZE + GUTTER_PX).toFloat() / ATLAS_WIDTH.toFloat(),
        vMin = GUTTER_PX.toFloat() / ATLAS_HEIGHT.toFloat(),
        uMax = (ATLAS_WIDTH - GUTTER_PX).toFloat() / ATLAS_WIDTH.toFloat(),
        vMax = (SLOT_SIZE - GUTTER_PX).toFloat() / ATLAS_HEIGHT.toFloat(),
    )

    /** Effective binding plan for `uProjMap`, `uProjUvRect0/1`, and `uUseProjector/1`. */
    data class BindingPlan<T : Any>(
        val boundTexture: T?,
        val usesAtlas: Boolean,
        val uvRect0: UvRect,
        val uvRect1: UvRect,
        val useFlag0: Float,
        val useFlag1: Float,
        val maxLodCap0: Float,
        val maxLodCap1: Float,
        val needsComposite: Boolean,
    )

    /** Pending composite request when two distinct gobo textures have not yet been packed. */
    data class CompositeRequest<T : Any>(
        val tex0: T,
        val decodeSrgb0: Boolean,
        val tex1: T,
        val decodeSrgb1: Boolean,
    )

    /**
     * Stateful cache coordinator for the 2-slot gobo atlas. Uses texture reference identity (`===`)
     * so preview-mip upgrades, media texture replacements, or LRU evictions invalidate immediately.
     */
    class State<T : Any> {
        private var cachedTex0: T? = null
        private var cachedSrgb0: Boolean = false
        private var cachedTex1: T? = null
        private var cachedSrgb1: Boolean = false
        private var cachedAtlasTexture: T? = null
        private var pendingRequest: CompositeRequest<T>? = null

        val currentAtlasTexture: T? get() = cachedAtlasTexture
        val hasCachedAtlas: Boolean get() = cachedAtlasTexture != null
        val pendingCompositeRequest: CompositeRequest<T>? get() = pendingRequest

        fun resolvePlan(
            hasProjector0: Boolean,
            tex0: T?,
            srgb0: Boolean,
            hasProjector1: Boolean,
            tex1: T?,
            srgb1: Boolean,
        ): BindingPlan<T> {
            if (!hasProjector0 || tex0 == null) {
                pendingRequest = null
                return BindingPlan(
                    boundTexture = null,
                    usesAtlas = false,
                    uvRect0 = FULL_UV_RECT,
                    uvRect1 = FULL_UV_RECT,
                    useFlag0 = 0f,
                    useFlag1 = 0f,
                    maxLodCap0 = Float.POSITIVE_INFINITY,
                    maxLodCap1 = Float.POSITIVE_INFINITY,
                    needsComposite = false,
                )
            }
            val directFlag0 = TextureRebindLogic.resolveLitColorUseFlag(
                hasTexture = true,
                requiresShaderSrgbDecode = srgb0,
            )
            if (!hasProjector1 || tex1 == null) {
                pendingRequest = null
                return BindingPlan(
                    boundTexture = tex0,
                    usesAtlas = false,
                    uvRect0 = FULL_UV_RECT,
                    uvRect1 = FULL_UV_RECT,
                    useFlag0 = directFlag0,
                    useFlag1 = 0f,
                    maxLodCap0 = Float.POSITIVE_INFINITY,
                    maxLodCap1 = Float.POSITIVE_INFINITY,
                    needsComposite = false,
                )
            }
            if (tex1 === tex0) {
                pendingRequest = null
                val directFlag1 = TextureRebindLogic.resolveLitColorUseFlag(
                    hasTexture = true,
                    requiresShaderSrgbDecode = srgb1,
                )
                return BindingPlan(
                    boundTexture = tex0,
                    usesAtlas = false,
                    uvRect0 = FULL_UV_RECT,
                    uvRect1 = FULL_UV_RECT,
                    useFlag0 = directFlag0,
                    useFlag1 = directFlag1,
                    maxLodCap0 = Float.POSITIVE_INFINITY,
                    maxLodCap1 = Float.POSITIVE_INFINITY,
                    needsComposite = false,
                )
            }
            val atlas = cachedAtlasTexture
            val isCacheHit = atlas != null &&
                cachedTex0 === tex0 &&
                cachedSrgb0 == srgb0 &&
                cachedTex1 === tex1 &&
                cachedSrgb1 == srgb1
            if (isCacheHit) {
                pendingRequest = null
                return BindingPlan(
                    boundTexture = atlas,
                    usesAtlas = true,
                    uvRect0 = SLOT0_UV_RECT,
                    uvRect1 = SLOT1_UV_RECT,
                    useFlag0 = 2f,
                    useFlag1 = 2f,
                    maxLodCap0 = ATLAS_MAX_SAFE_LOD,
                    maxLodCap1 = ATLAS_MAX_SAFE_LOD,
                    needsComposite = false,
                )
            }
            pendingRequest = CompositeRequest(tex0, srgb0, tex1, srgb1)
            return BindingPlan(
                boundTexture = tex0,
                usesAtlas = false,
                uvRect0 = FULL_UV_RECT,
                uvRect1 = FULL_UV_RECT,
                useFlag0 = directFlag0,
                useFlag1 = 3f,
                maxLodCap0 = Float.POSITIVE_INFINITY,
                maxLodCap1 = Float.POSITIVE_INFINITY,
                needsComposite = true,
            )
        }

        fun markComposited(
            atlasTexture: T,
            tex0: T,
            srgb0: Boolean,
            tex1: T,
            srgb1: Boolean,
        ) {
            cachedAtlasTexture = atlasTexture
            cachedTex0 = tex0
            cachedSrgb0 = srgb0
            cachedTex1 = tex1
            cachedSrgb1 = srgb1
            val pending = pendingRequest
            if (pending != null &&
                pending.tex0 === tex0 &&
                pending.decodeSrgb0 == srgb0 &&
                pending.tex1 === tex1 &&
                pending.decodeSrgb1 == srgb1
            ) {
                pendingRequest = null
            }
        }

        fun invalidateTexture(texture: T): Boolean {
            var invalidated = false
            if (texture === cachedTex0 || texture === cachedTex1 || texture === cachedAtlasTexture) {
                cachedTex0 = null
                cachedSrgb0 = false
                cachedTex1 = null
                cachedSrgb1 = false
                if (texture === cachedAtlasTexture) {
                    cachedAtlasTexture = null
                }
                invalidated = true
            }
            val pending = pendingRequest
            if (pending != null && (pending.tex0 === texture || pending.tex1 === texture)) {
                pendingRequest = null
                invalidated = true
            }
            return invalidated
        }

        fun clear() {
            cachedTex0 = null
            cachedSrgb0 = false
            cachedTex1 = null
            cachedSrgb1 = false
            cachedAtlasTexture = null
            pendingRequest = null
        }
    }

    fun effectiveProjLod(rawLod: Float, maxLodCap: Float): Float = if (maxLodCap.isFinite()) min(rawLod, maxLodCap) else rawLod
}

/**
 * Single-pass Filament GPU compositor for [ProjectorGoboAtlas].
 *
 * Lazily allocates a `1024x512` mipmapped `RGBA8` atlas texture and fullscreen-triangle offscreen
 * view backed by `materials/projector_gobo_blit.mat`. Must run strictly on the Filament render
 * thread inside `Renderer.beginFrame`..`Renderer.endFrame`, and [destroy] must run before
 * [Materials.destroy] so its private [MaterialInstance] and quad entity are destroyed while the
 * parent `projector_gobo_blit` [Material] is still alive. [releaseTargets] enqueues
 * [atlasTexture] on `textureDestroyer` so `textureDestroyer.flushAll()` destroys the texture after
 * [Materials.destroy].
 */
class ProjectorGoboAtlasPass(
    private val engine: Engine,
    private val materialProvider: () -> Material?,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
) {
    private class PassResources(
        val scene: Scene,
        val cameraEntity: Int,
        val view: View,
        val vertexBuffer: VertexBuffer,
        val indexBuffer: IndexBuffer,
        val quadEntity: Int,
        val materialInstance: MaterialInstance,
        val atlasTexture: Texture,
        val renderTarget: RenderTarget,
        val sourceSampler: TextureSampler,
    )

    private var resources: PassResources? = null
    private var initFailed: Boolean = false

    val atlasTexture: Texture?
        get() = resources?.atlasTexture

    /** True once the offscreen `1024x512` 5-mip `RGBA8` atlas target and pass resources are allocated. */
    val isReady: Boolean
        get() = resources != null

    /** Exact VRAM bytes allocated for the `1024x512` 5-level `RGBA8` atlas, or `0L` when released. */
    val allocatedTargetBytes: Long
        get() = if (resources != null) ProjectorGoboAtlas.ATLAS_ALLOCATED_BYTES else 0L

    private fun ensureResources(material: Material): PassResources? {
        resources?.let { return it }
        if (initFailed) return null
        var createdScene: Scene? = null
        var createdCamEntity = 0
        var createdView: View? = null
        var createdVb: VertexBuffer? = null
        var createdIb: IndexBuffer? = null
        var createdQuadEntity = 0
        var createdMi: MaterialInstance? = null
        var createdAtlas: Texture? = null
        var createdRt: RenderTarget? = null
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
            pView.viewport = Viewport(0, 0, ProjectorGoboAtlas.ATLAS_WIDTH, ProjectorGoboAtlas.ATLAS_HEIGHT)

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
            val vbBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).apply {
                asFloatBuffer().put(verts)
            }
            vb.setBufferAt(engine, 0, vbBuf)

            val indices = shortArrayOf(0, 1, 2)
            val ib = IndexBuffer.Builder()
                .indexCount(3)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
                .also { createdIb = it }
            val ibBuf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).apply {
                asShortBuffer().put(indices)
            }
            ib.setBuffer(engine, ibBuf)

            val mi = material.createInstance().also { createdMi = it }
            val quadEntity = EntityManager.get().create().also { createdQuadEntity = it }
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 1f, 1f, 1f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, 3)
                .material(0, mi)
                .castShadows(false)
                .receiveShadows(false)
                .culling(false)
                .build(engine, quadEntity)
            pScene.addEntity(quadEntity)

            val atlasTex = Texture.Builder()
                .width(ProjectorGoboAtlas.ATLAS_WIDTH)
                .height(ProjectorGoboAtlas.ATLAS_HEIGHT)
                .levels(ProjectorGoboAtlas.ATLAS_MIP_LEVELS)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .usage(ProjectorGoboAtlas.ATLAS_TEXTURE_USAGE)
                .build(engine)
                .also { createdAtlas = it }

            val rt = RenderTarget.Builder()
                .texture(RenderTarget.AttachmentPoint.COLOR, atlasTex)
                .mipLevel(RenderTarget.AttachmentPoint.COLOR, 0)
                .build(engine)
                .also { createdRt = it }
            pView.renderTarget = rt

            val sourceSampler = TextureSampler(
                TextureSampler.MinFilter.LINEAR,
                TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE,
            )
            PassResources(
                scene = pScene,
                cameraEntity = pCamEntity,
                view = pView,
                vertexBuffer = vb,
                indexBuffer = ib,
                quadEntity = quadEntity,
                materialInstance = mi,
                atlasTexture = atlasTex,
                renderTarget = rt,
                sourceSampler = sourceSampler,
            ).also { resources = it }
        } catch (_: Throwable) {
            createdRt?.let { val _ = runCatching { engine.destroyRenderTarget(it) } }
            createdAtlas?.let { tex ->
                val _ = runCatching {
                    if (textureDestroyer != null) textureDestroyer.destroyImmediately(tex) else engine.destroyTexture(tex)
                }
            }
            if (createdQuadEntity != 0) {
                createdScene?.remove(createdQuadEntity)
                val _ = runCatching { engine.destroyEntity(createdQuadEntity) }
                EntityManager.get().destroy(createdQuadEntity)
            }
            createdMi?.let { val _ = runCatching { engine.destroyMaterialInstance(it) } }
            createdIb?.let { val _ = runCatching { engine.destroyIndexBuffer(it) } }
            createdVb?.let { val _ = runCatching { engine.destroyVertexBuffer(it) } }
            createdView?.let { val _ = runCatching { engine.destroyView(it) } }
            if (createdCamEntity != 0) {
                val _ = runCatching { engine.destroyCameraComponent(createdCamEntity) }
                EntityManager.get().destroy(createdCamEntity)
            }
            createdScene?.let { val _ = runCatching { engine.destroyScene(it) } }
            initFailed = true
            null
        }
    }

    /** Composites [tex0] (left slot) and [tex1] (right slot) into the cached 2-slot atlas. */
    fun composite(
        renderer: Renderer,
        tex0: Texture,
        decodeSrgb0: Boolean,
        tex1: Texture,
        decodeSrgb1: Boolean,
    ): Texture? {
        val mat = materialProvider() ?: return null
        val res = ensureResources(mat) ?: return null
        res.materialInstance.setParameter("uSourceMap0", tex0, res.sourceSampler)
        res.materialInstance.setParameter("uSourceMap1", tex1, res.sourceSampler)
        res.materialInstance.setParameter("uDecodeSrgb0", if (decodeSrgb0) 1f else 0f)
        res.materialInstance.setParameter("uDecodeSrgb1", if (decodeSrgb1) 1f else 0f)
        res.materialInstance.setParameter("uGutterFrac", ProjectorGoboAtlas.GUTTER_FRAC)
        renderer.render(res.view)
        res.atlasTexture.generateMipmaps(engine)
        return res.atlasTexture
    }

    /**
     * Releases the `RenderTarget`, `1024x512` mipmapped `RGBA8` atlas `Texture`, and auxiliary
     * Filament pass handles while allowing subsequent [composite] calls to reallocate lazily.
     *
     * Callers MUST unbind `uProjMap` from all live lit and masked [MaterialInstance]s (via
     * [Materials.unbindProjectorGoboAtlas]) before calling this method so `FMaterialInstance::commit()`
     * never samples a retired Filament texture.
     */
    fun releaseTargets() {
        val res = resources ?: return
        resources = null
        res.view.renderTarget = null
        engine.destroyRenderTarget(res.renderTarget)
        res.scene.remove(res.quadEntity)
        engine.destroyEntity(res.quadEntity)
        EntityManager.get().destroy(res.quadEntity)
        engine.destroyMaterialInstance(res.materialInstance)
        engine.destroyIndexBuffer(res.indexBuffer)
        engine.destroyVertexBuffer(res.vertexBuffer)
        engine.destroyView(res.view)
        engine.destroyCameraComponent(res.cameraEntity)
        EntityManager.get().destroy(res.cameraEntity)
        engine.destroyScene(res.scene)
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(res.atlasTexture)
        } else {
            engine.destroyTexture(res.atlasTexture)
        }
    }

    fun destroy() {
        releaseTargets()
    }
}

internal fun WorldRenderer.runProjectorGoboAtlasComposite(renderer: Renderer) {
    val req = materials.pendingProjectorGoboCompositeRequest ?: return
    val atlasTex = projectorGoboAtlasPass.composite(
        renderer = renderer,
        tex0 = req.tex0,
        decodeSrgb0 = req.decodeSrgb0,
        tex1 = req.tex1,
        decodeSrgb1 = req.decodeSrgb1,
    ) ?: return
    materials.bindProjectorGoboAtlas(
        atlasTexture = atlasTex,
        tex0 = req.tex0,
        decodeSrgb0 = req.decodeSrgb0,
        tex1 = req.tex1,
        decodeSrgb1 = req.decodeSrgb1,
    )
}

/**
 * Unbinds any cached gobo atlas texture from live lit/masked material instances, clears
 * [Materials.projectorGoboAtlas] cache state, and releases [ProjectorGoboAtlasPass] GPU targets.
 */
internal fun WorldRenderer.unbindAndReleaseProjectorGoboAtlas() {
    if (projectorGoboAtlasPass.isReady || materials.projectorGoboAtlas.hasCachedAtlas) {
        materials.unbindProjectorGoboAtlas()
    } else if (!materials.hasDistinctDualProjectorGobos) {
        materials.projectorGoboAtlas.clear()
    }
    projectorGoboAtlasPass.releaseTargets()
}

internal fun selectLitExtShaderPathImpl(
    baseShaderPath: String,
    hasExtendedTexture: Boolean,
    extMaterialReady: Boolean,
    hasAnisotropyTexture: Boolean,
    extProbeMaterialReady: Boolean,
    hasActiveProjector: Boolean,
    extProjMaterialReady: Boolean,
    extTwoPassMaterialReady: Boolean = extMaterialReady,
    extProbeTwoPassMaterialReady: Boolean = extProbeMaterialReady,
    extProjTwoPassMaterialReady: Boolean = extProjMaterialReady,
    supportsFeatureLevel2: Boolean = false,
    hasLocalProbe: Boolean = false,
    extFl2MaterialReady: Boolean = false,
    extFl2TwoPassMaterialReady: Boolean = extFl2MaterialReady,
    supportsFeatureLevel3: Boolean = false,
    hasProjectorShadows: Boolean = false,
    extFl3MaterialReady: Boolean = false,
    extFl3TwoPassMaterialReady: Boolean = extFl3MaterialReady,
): String {
    if (!hasExtendedTexture) return baseShaderPath
    val useTwoPass = baseShaderPath == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS
    val routing = when (baseShaderPath) {
        "prim_lit" -> resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = supportsFeatureLevel2,
            hasAnisotropyMap = hasAnisotropyTexture,
            hasActiveProjector = hasActiveProjector,
            localProbeId = if (hasLocalProbe) 1L else 0L,
            useTwoPass = false,
            resolveFl2Material = {
                if (extFl2MaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2 else null
            },
            resolveProjMaterial = {
                if (extProjMaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ else null
            },
            extendedProbeMaterial = if (extProbeMaterialReady) {
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE
            } else {
                null
            },
            extendedProbeIsTwoPass = false,
            extendedMaterial = if (extMaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT else null,
            extendedIsTwoPass = false,
            supportsFeatureLevel3 = supportsFeatureLevel3,
            hasProjectorShadows = hasProjectorShadows,
            resolveFl3Material = {
                if (extFl3MaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3 else null
            },
        )

        "prim_lit_mask" -> resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = supportsFeatureLevel2,
            hasAnisotropyMap = hasAnisotropyTexture,
            hasActiveProjector = hasActiveProjector,
            localProbeId = if (hasLocalProbe) 1L else 0L,
            useTwoPass = false,
            resolveFl2Material = {
                if (extFl2MaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK else null
            },
            resolveProjMaterial = {
                if (extProjMaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK else null
            },
            extendedProbeMaterial = if (extProbeMaterialReady) {
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK
            } else {
                null
            },
            extendedProbeIsTwoPass = false,
            extendedMaterial = if (extMaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK else null,
            extendedIsTwoPass = false,
            supportsFeatureLevel3 = supportsFeatureLevel3,
            hasProjectorShadows = hasProjectorShadows,
            resolveFl3Material = {
                if (extFl3MaterialReady) WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK else null
            },
        )

        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
        -> resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = supportsFeatureLevel2,
            hasAnisotropyMap = hasAnisotropyTexture,
            hasActiveProjector = hasActiveProjector,
            localProbeId = if (hasLocalProbe) 1L else 0L,
            useTwoPass = useTwoPass,
            resolveFl2Material = { twoPass ->
                if (twoPass) {
                    if (extFl2TwoPassMaterialReady) {
                        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS
                    } else {
                        null
                    }
                } else if (extFl2MaterialReady) {
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND
                } else {
                    null
                }
            },
            resolveProjMaterial = { twoPass ->
                if (twoPass) {
                    if (extProjTwoPassMaterialReady) {
                        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS
                    } else {
                        null
                    }
                } else if (extProjMaterialReady) {
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND
                } else {
                    null
                }
            },
            extendedProbeMaterial = when {
                useTwoPass && extProbeTwoPassMaterialReady ->
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS

                extProbeMaterialReady ->
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND

                else -> null
            },
            extendedProbeIsTwoPass = useTwoPass && extProbeTwoPassMaterialReady,
            extendedMaterial = when {
                useTwoPass && extTwoPassMaterialReady ->
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS

                extMaterialReady ->
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND

                else -> null
            },
            extendedIsTwoPass = useTwoPass && extTwoPassMaterialReady,
            supportsFeatureLevel3 = supportsFeatureLevel3,
            hasProjectorShadows = hasProjectorShadows,
            resolveFl3Material = { twoPass ->
                if (twoPass) {
                    if (extFl3TwoPassMaterialReady) {
                        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS
                    } else {
                        null
                    }
                } else if (extFl3MaterialReady) {
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND
                } else {
                    null
                }
            },
        )

        else -> return baseShaderPath
    }
    return routing.selectedMaterial ?: baseShaderPath
}

internal fun shouldForceSyncOnOptionalMaterialAttachImpl(materialName: String): Boolean = when (materialName) {
    RenderTierPolicy.MATERIAL_PRIM_MIRROR,
    RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND,
    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2,
    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
    -> true

    else -> false
}

internal fun isBlendShaderPathImpl(path: String): Boolean = path == WorldRenderOptimization.SHADER_PATH_PRIM_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS ||
    path == WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_HIGHLIGHT

internal fun Materials.selectExtShaderPath(
    baseShaderPath: String,
    hasExtendedTexture: Boolean,
    hasAnisotropyTexture: Boolean,
    hasLocalProbe: Boolean = false,
): String {
    val fl2Supported = supportsFeatureLevel2()
    val fl3Supported = supportsFeatureLevel3()
    val projShadows = hasBoundProjectorShadow
    return when (baseShaderPath) {
        "prim_lit" -> WorldRenderOptimization.selectLitExtShaderPath(
            baseShaderPath = baseShaderPath,
            hasExtendedTexture = hasExtendedTexture,
            extMaterialReady = isPrimLitExtReady,
            hasAnisotropyTexture = hasAnisotropyTexture,
            extProbeMaterialReady = isPrimLitExtProbeReady,
            hasActiveProjector = hasActiveProjector,
            extProjMaterialReady = isPrimLitExtProjReady,
            supportsFeatureLevel2 = fl2Supported,
            hasLocalProbe = hasLocalProbe,
            extFl2MaterialReady = isPrimLitExtFl2Ready,
            supportsFeatureLevel3 = fl3Supported,
            hasProjectorShadows = projShadows,
            extFl3MaterialReady = isPrimLitExtFl3Ready,
        )

        "prim_lit_mask" -> WorldRenderOptimization.selectLitExtShaderPath(
            baseShaderPath = baseShaderPath,
            hasExtendedTexture = hasExtendedTexture,
            extMaterialReady = isPrimLitExtMaskReady,
            hasAnisotropyTexture = hasAnisotropyTexture,
            extProbeMaterialReady = isPrimLitExtProbeMaskReady,
            hasActiveProjector = hasActiveProjector,
            extProjMaterialReady = isPrimLitExtProjMaskReady,
            supportsFeatureLevel2 = fl2Supported,
            hasLocalProbe = hasLocalProbe,
            extFl2MaterialReady = isPrimLitExtFl2MaskReady,
            supportsFeatureLevel3 = fl3Supported,
            hasProjectorShadows = projShadows,
            extFl3MaterialReady = isPrimLitExtFl3MaskReady,
        )

        WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS -> WorldRenderOptimization.selectLitExtShaderPath(
            baseShaderPath = baseShaderPath,
            hasExtendedTexture = hasExtendedTexture,
            extMaterialReady = isPrimLitExtBlendReady,
            hasAnisotropyTexture = hasAnisotropyTexture,
            extProbeMaterialReady = isPrimLitExtProbeBlendReady,
            hasActiveProjector = hasActiveProjector,
            extProjMaterialReady = isPrimLitExtProjBlendReady,
            extTwoPassMaterialReady = isPrimLitExtBlend2PassReady,
            extProbeTwoPassMaterialReady = isPrimLitExtProbeBlend2PassReady,
            extProjTwoPassMaterialReady = isPrimLitExtProjBlend2PassReady,
            supportsFeatureLevel2 = fl2Supported,
            hasLocalProbe = hasLocalProbe,
            extFl2MaterialReady = isPrimLitExtFl2BlendReady,
            extFl2TwoPassMaterialReady = isPrimLitExtFl2Blend2PassReady,
            supportsFeatureLevel3 = fl3Supported,
            hasProjectorShadows = projShadows,
            extFl3MaterialReady = isPrimLitExtFl3BlendReady,
            extFl3TwoPassMaterialReady = isPrimLitExtFl3Blend2PassReady,
        )

        else -> WorldRenderOptimization.selectLitExtShaderPath(
            baseShaderPath = baseShaderPath,
            hasExtendedTexture = hasExtendedTexture,
            extMaterialReady = isPrimLitExtBlendReady,
            hasAnisotropyTexture = hasAnisotropyTexture,
            extProbeMaterialReady = isPrimLitExtProbeBlendReady,
            hasActiveProjector = hasActiveProjector,
            extProjMaterialReady = isPrimLitExtProjBlendReady,
            supportsFeatureLevel2 = fl2Supported,
            hasLocalProbe = hasLocalProbe,
            extFl2MaterialReady = isPrimLitExtFl2BlendReady,
            supportsFeatureLevel3 = fl3Supported,
            hasProjectorShadows = projShadows,
            extFl3MaterialReady = isPrimLitExtFl3BlendReady,
        )
    }
}

/** True when at least one spotlight projector is currently bound. */
internal val Materials.hasActiveProjector: Boolean
    get() = projectorState.lastAppliedProjector != null

/** Pending 2-slot gobo atlas composite request when two distinct gobos are active. */
internal val Materials.pendingProjectorGoboCompositeRequest: ProjectorGoboAtlas.CompositeRequest<Texture>?
    get() = projectorGoboAtlas.pendingCompositeRequest

/** True when two active spotlight projectors currently require distinct gobo textures. */
internal val Materials.hasDistinctDualProjectorGobos: Boolean
    get() {
        val tex0 = projectorState.currentProjectorTexture ?: return false
        val tex1 = projectorState.currentProjectorTexture1 ?: return false
        return projectorState.lastAppliedProjector != null &&
            projectorState.lastAppliedProjector1 != null &&
            tex0 !== tex1
    }

internal val Materials.isPrimLitExtProjReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ] != null

internal val Materials.isPrimLitExtProjMaskReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK] != null

internal val Materials.isPrimLitExtProjBlendReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND] != null

internal val Materials.isPrimLitExtProjBlend2PassReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS] != null

internal val Materials.isPrimLitExtFl2Ready: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2] != null

internal val Materials.isPrimLitExtFl2MaskReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK] != null

internal val Materials.isPrimLitExtFl2BlendReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND] != null

internal val Materials.isPrimLitExtFl2Blend2PassReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS] != null

internal val Materials.isPrimLitExtFl3Ready: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3] != null

internal val Materials.isPrimLitExtFl3MaskReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK] != null

internal val Materials.isPrimLitExtFl3BlendReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND] != null

internal val Materials.isPrimLitExtFl3Blend2PassReady: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS] != null

internal val Materials.isPrimLitRefractFl2Ready: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2] != null

internal val Materials.isPrimLitRefractThinFl2Ready: Boolean
    get() = lazyProjectorMaterials[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2] != null

/** Lazily loads the single-pass GPU gobo atlas blit material (`projector_gobo_blit`). */
internal fun Materials.ensureProjectorGoboBlitMaterial(): Material? = ensureLazyProjectorMaterial(ProjectorGoboAtlas.MATERIAL_PROJECTOR_GOBO_BLIT)

/** Records a newly composited 2-slot gobo atlas and rebinds active lit instances. */
internal fun Materials.bindProjectorGoboAtlas(
    atlasTexture: Texture,
    tex0: Texture,
    decodeSrgb0: Boolean,
    tex1: Texture,
    decodeSrgb1: Boolean,
) = syncProjectorGoboAtlasImpl(atlasTexture, tex0, decodeSrgb0, tex1, decodeSrgb1)

internal fun Materials.ensureLazyProjectorMaterial(
    assetName: String,
    loader: (String) -> Material? = { name ->
        MobileMaterialCompiler.loadOrCompile(
            engine = engine,
            context = context,
            name = name,
            targetApi = targetApi,
        )
    },
    compileMaterial: ((Material, Material.CompilerPriorityQueue, Int, Handler?, Runnable) -> Unit)? = null,
): Material? {
    if (destroyed) return null
    lazyProjectorMaterials[assetName]?.let { return it }
    if (assetName in failedLazyProjectorMaterials) return null
    val loaded = loader(assetName)
    if (loaded != null) {
        lazyProjectorMaterials[assetName] = loaded
        activeWarmupSettings?.let { settings ->
            val _ = warmOptionalVariantImpl(
                name = assetName,
                handler = settings.handler,
                ssrEnabled = settings.ssrEnabled,
                vsmEnabled = settings.vsmEnabled,
                allowShadows = settings.allowShadows,
                allowSkinning = settings.allowSkinning,
                onVariantWarmed = settings.onVariantWarmed,
                compileMaterial = compileMaterial,
            )
        }
    } else {
        val _ = failedLazyProjectorMaterials.add(assetName)
    }
    return loaded
}

internal fun Materials.retireLazyProjectorMaterial(assetName: String) {
    lazyProjectorMaterials.remove(assetName)?.let { mat ->
        val _ = retiredMaterials.add(mat)
    }
    val _ = failedLazyProjectorMaterials.remove(assetName)
}

internal fun Materials.resolveExtendedProjectorMaterial(
    cacheKind: Materials.CacheKind,
    useTwoPass: Boolean = false,
): Material? {
    val (assetName, gateMaterialName) = when (cacheKind) {
        Materials.CacheKind.LIT -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT

        Materials.CacheKind.LIT_MASKED -> RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK

        Materials.CacheKind.LIT_BLEND -> if (useTwoPass) {
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS
        } else {
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND to RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND
        }

        else -> return null
    }
    if (!RenderTierPolicy.forTier(activeDeviceTier).isMaterialEnabled(gateMaterialName)) {
        return null
    }
    return ensureLazyProjectorMaterial(assetName)
}

internal fun Materials.projectorParamCapsFor(mat: Material): ProjectorParamCaps = projectorParamCapsCache.getOrPut(mat) {
    ProjectorParamCaps.resolve { name -> mat.hasParameter(name) }
}

internal fun Materials.syncProjectorGoboAtlasImpl(
    atlasTexture: Texture,
    tex0: Texture,
    decodeSrgb0: Boolean,
    tex1: Texture,
    decodeSrgb1: Boolean,
) {
    if (destroyed) return
    projectorGoboAtlas.markComposited(
        atlasTexture = atlasTexture,
        tex0 = tex0,
        srgb0 = decodeSrgb0,
        tex1 = tex1,
        srgb1 = decodeSrgb1,
    )
    val boundProjector0 = projectorState.lastAppliedProjector ?: return
    val boundTexture0 = projectorState.currentProjectorTexture ?: return
    val boundProjector1 = projectorState.lastAppliedProjector1 ?: return
    val boundTexture1 = projectorState.currentProjectorTexture1 ?: return
    if (boundTexture0 !== tex0 || boundTexture1 !== tex1) return
    val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
    val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
    forEachActiveLitAndMaskedInstance { mi ->
        applyProjectorToInstance(
            mi = mi,
            projector = boundProjector0,
            texture = boundTexture0,
            projector1 = boundProjector1,
            texture1 = boundTexture1,
            applyShadow = false,
            requiresShaderSrgbDecode = boundSrgb0,
            requiresShaderSrgbDecode1 = boundSrgb1,
        )
    }
}

/**
 * Unbinds any cached 2-slot gobo atlas texture from `uProjMap` across all live lit and masked
 * [MaterialInstance]s (including retired in-flight instances) and clears [Materials.projectorGoboAtlas]
 * cache state.
 *
 * When two active projectors with distinct gobos remain bound, falls back to slot 0 direct texture
 * binding + slot 1 untextured cone (`3f`) and re-queues a pending composite request so a later frame
 * can rebuild the atlas once offscreen budget allows.
 */
internal fun Materials.unbindProjectorGoboAtlas() {
    if (destroyed) {
        projectorGoboAtlas.clear()
        return
    }
    projectorGoboAtlas.clear()
    val boundProjector0 = projectorState.lastAppliedProjector
    val boundTexture0 = validBindableTexture(projectorState.currentProjectorTexture)
    val boundProjector1 = projectorState.lastAppliedProjector1
    val boundTexture1 = validBindableTexture(projectorState.currentProjectorTexture1)
    val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
    val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
    forEachLitAndMaskedInstance { mi ->
        if (safeMaterialNativeObject(mi) != 0L) {
            applyProjectorToInstance(
                mi = mi,
                projector = boundProjector0,
                texture = boundTexture0,
                projector1 = boundProjector1,
                texture1 = boundTexture1,
                applyShadow = false,
                requiresShaderSrgbDecode = boundSrgb0,
                requiresShaderSrgbDecode1 = boundSrgb1,
            )
        }
    }
    if (boundProjector0 != null &&
        boundTexture0 != null &&
        boundProjector1 != null &&
        boundTexture1 != null &&
        boundTexture0 !== boundTexture1 &&
        projectorGoboAtlas.pendingCompositeRequest == null
    ) {
        val _ = projectorGoboAtlas.resolvePlan(
            hasProjector0 = true,
            tex0 = boundTexture0,
            srgb0 = boundSrgb0,
            hasProjector1 = true,
            tex1 = boundTexture1,
            srgb1 = boundSrgb1,
        )
    }
}
