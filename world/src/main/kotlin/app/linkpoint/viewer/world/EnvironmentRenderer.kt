package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.StarField
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WaterTransitionEvaluator
import app.linkpoint.core.scene.DisplacerCut
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.sqrt

/**
 * The sky dome (atmospheric scattering with sun and moon discs), the star field on that
 * dome, the procedural cloud layer, and the animated water surface, driven by the region's
 * environment. Parameters are named as in materials/sky.mat, stars.mat, clouds.mat and water.mat.
 */
class EnvironmentRenderer(
    private val engine: Engine,
    internal val scene: Scene,
    internal val materials: Materials,
    internal val gpuTextures: GpuTextures,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
) {
    internal val skyMi: MaterialInstance = materials.sky.createInstance()
    internal val waterDriver = WaterMaterialDriver(engine, materials, gpuTextures)
    private val waterMeshState = RegionWaterMeshTierState<WaterGpuBuffers>(deviceTier)
    private val rippleField = WaterRippleGpuField(engine, textureDestroyer)
    private var lastRegionWaterHeight = 20f

    /** True when the camera eye is currently below the region water surface. */
    val isEyeUnderwater: Boolean get() = waterDriver.isUnderwater

    /** Most recently synced region water elevation in meters. */
    val currentRegionWaterHeight: Float get() = lastRegionWaterHeight
    internal val cloudMi: MaterialInstance = materials.clouds.createInstance()
    internal val starsMi: MaterialInstance = materials.stars.createInstance()
    private var auroraSkyMi: MaterialInstance? = materials.auroraSky?.createInstance()
    private var godRaysMi: MaterialInstance? = materials.godRays?.createInstance()
    private var skyEntity = 0
    private var skyVb: VertexBuffer? = null
    private var skyIb: IndexBuffer? = null
    private var skyIndexCount = 0
    private var skyGeometryBytes = 0L
    private var waterEntity = 0
    internal var cloudEntity = 0
    private var cloudVb: VertexBuffer? = null
    private var cloudIb: IndexBuffer? = null
    private var cloudIndexCount = 0
    private var cloudGeometryBytes = 0L
    internal var starEntity = 0
    private var starVb: VertexBuffer? = null
    private var starIb: IndexBuffer? = null
    private var starIndexCount = 0
    private var starGeometryBytes = 0L
    private var auroraSkyEntity = 0
    private var auroraSkyVb: VertexBuffer? = null
    private var auroraSkyIb: IndexBuffer? = null
    private var auroraSkyIndexCount = 0
    private var auroraSkyGeometryBytes = 0L
    private var auroraSkyInScene = false
    private var godRaysEntity = 0
    private var godRaysVb: VertexBuffer? = null
    private var godRaysIb: IndexBuffer? = null
    private var godRaysIndexCount = 0
    private var godRaysGeometryBytes = 0L
    private var godRaysInScene = false
    private var godRaysWantActive = false
    private var godRaysDirectFallbackSuppressed = false
    private var godRaysDepthBound = false
    private var boundGodRaysDepthTexture: Texture? = null

    @Volatile private var destroyed = false

    /** Total GPU vertex + index buffer bytes across all active environment meshes (sky, clouds, stars, water, aurora, god rays). */
    val estimatedGeometryBytes: Long
        get() = if (destroyed) {
            0L
        } else {
            (
                skyGeometryBytes +
                    cloudGeometryBytes +
                    starGeometryBytes +
                    (waterMeshState.buffers?.estimatedGpuBytes ?: 0L) +
                    auroraSkyGeometryBytes +
                    godRaysGeometryBytes
                ).coerceAtLeast(0L)
        }
    private var skyInScene = false
    private var waterInScene = false
    internal var skyLayerVisible = true
    private var waterLayerVisible = true
    private var waterReceiveShadows = false
    internal var cloudsAndStarsVisible = true
    private var appliedCloudShadingTier: CloudShadingTier = CloudShadingTier.LEGACY_SINGLE_TAP
    private var lastAppliedGodRaysStrength = 0f

    /** Whether the star field is currently in the scene: it is added on the
     * first successful bloom-texture bind and removed again if the bound id
     * moves to a map that has not landed yet, or while star_alpha is below
     * 0.001 — the viewer draws nothing with a null bloom texture and returns
     * early below the threshold (design §6, stars). */
    internal var starInScene = false

    val isSkyVisible: Boolean get() = skyInScene
    val isCloudsActive: Boolean get() = cloudInScene
    val currentCloudShadingTier: CloudShadingTier get() = appliedCloudShadingTier
    val isStarsActive: Boolean get() = starInScene
    val isWaterVisible: Boolean get() = waterInScene
    val isAuroraSkyActive: Boolean get() = auroraSkyInScene
    val isGodRaysActive: Boolean get() = godRaysWantActive
    val activeGodRaysStrength: Float get() = if (godRaysWantActive) lastAppliedGodRaysStrength else 0f

    fun setGodRaysDirectFallbackSuppressed(suppressed: Boolean) {
        if (godRaysDirectFallbackSuppressed == suppressed) return
        godRaysDirectFallbackSuppressed = suppressed
        if (suppressed) {
            if (godRaysInScene && godRaysEntity != 0) {
                scene.remove(godRaysEntity)
                godRaysInScene = false
            }
        } else if (godRaysWantActive && !godRaysInScene && godRaysEntity != 0) {
            scene.addEntity(godRaysEntity)
            godRaysInScene = true
        }
    }
    val hasBoundGodRaysSceneDepth: Boolean get() = boundGodRaysDepthTexture != null

    fun isGodRaysSceneDepthBoundTo(texture: Texture?): Boolean = texture != null && boundGodRaysDepthTexture === texture

    /** Resident GPU texture bytes owned directly by [EnvironmentRenderer] (e.g. water ripple field). */
    val estimatedGpuTextureBytes: Long
        get() = rippleField.estimatedGpuTextureBytes

    /** Active sky, clouds, stars, aurora, god-rays, and region water draw calls currently in the scene. */
    val activeDrawCalls: Int
        get() {
            var calls = 0
            if (skyInScene && skyIndexCount > 0) calls++
            if (cloudInScene && cloudIndexCount > 0) calls++
            if (starInScene && starIndexCount > 0) calls++
            if (waterInScene && waterMeshState.indexCount > 0) calls++
            if (auroraSkyInScene && auroraSkyIndexCount > 0) calls++
            if (godRaysInScene && godRaysIndexCount > 0) calls++
            return calls
        }

    /** Total triangles across active sky, clouds, stars, aurora, god-rays, and region water entities. */
    val activeTriangleCount: Int
        get() {
            var tris = 0
            if (skyInScene) tris += skyIndexCount / 3
            if (cloudInScene) tris += cloudIndexCount / 3
            if (starInScene) tris += starIndexCount / 3
            if (waterInScene) tris += waterMeshState.indexCount / 3
            if (auroraSkyInScene) tris += auroraSkyIndexCount / 3
            if (godRaysInScene) tris += godRaysIndexCount / 3
            return tris
        }

    fun setLayerVisibility(
        showSky: Boolean,
        showWater: Boolean,
        showCloudsAndStars: Boolean = true,
    ) {
        skyLayerVisible = showSky
        waterLayerVisible = showWater
        cloudsAndStarsVisible = showCloudsAndStars
        if (skyEntity != 0) {
            if (showSky && !skyInScene) {
                scene.addEntity(skyEntity)
                skyInScene = true
            } else if (!showSky && skyInScene) {
                scene.remove(skyEntity)
                skyInScene = false
            }
        }
        if (!showSky || !showCloudsAndStars) {
            if (cloudInScene && cloudEntity != 0) {
                scene.remove(cloudEntity)
                cloudInScene = false
            }
            if (starInScene && starEntity != 0) {
                scene.remove(starEntity)
                starInScene = false
            }
        }
        if (!showSky) {
            if (auroraSkyInScene && auroraSkyEntity != 0) {
                scene.remove(auroraSkyEntity)
                auroraSkyInScene = false
            }
            if (godRaysInScene && godRaysEntity != 0) {
                scene.remove(godRaysEntity)
                godRaysInScene = false
                lastAppliedGodRaysStrength = 0f
            }
        }
        if (waterEntity != 0) {
            if (showWater && !waterInScene) {
                scene.addEntity(waterEntity)
                waterInScene = true
            } else if (!showWater && waterInScene) {
                scene.remove(waterEntity)
                waterInScene = false
            }
        }
    }

    /** Bloom-texture ids currently bound to uBloom / uBloomNext, so the bind
     * only re-issues when the bound id moves (same applied-id pattern as
     * WorldRenderer.refreshTextures). Null while the star field is off. */
    internal var appliedBloom: UUID? = null
    internal var appliedBloomTex: Texture? = null
    internal var appliedBloomNext: UUID? = null
    internal var appliedBloomNextTex: Texture? = null
    internal var appliedBloomUseFlag = 1f

    /** Sun/moon disc-texture ids currently bound to uSunTexture / uSunTextureNext /
     * uMoonTexture, so the bind only re-issues when the bound id moves (same
     * applied-id pattern as WorldRenderer.refreshTextures). Null while the
     * disc path is off. The moon binds the current texture only — the viewer
     * never cross-fades it (design §6, sun/moon discs). */
    internal var appliedSun: UUID? = null
    internal var appliedSunTex: Texture? = null
    internal var appliedSunNext: UUID? = null
    internal var appliedSunNextTex: Texture? = null
    internal var appliedSunBlend = -1.0
    internal var appliedMoon: UUID? = null
    internal var appliedMoonTex: Texture? = null
    internal var appliedSunUseFlag = 0f
    internal var appliedMoonUseFlag = 0f

    /** Rainbow/halo texture ids currently bound to uRainbowTexture /
     * uHaloTexture, so the bind only re-issues when the bound id moves (same
     * applied-id pattern as WorldRenderer.refreshTextures). Null while the
     * term is off. Neither texture cross-fades — the viewer binds the current
     * texture only (design §6, halo/rainbow, W-8). */
    internal var appliedRainbow: UUID? = null
    internal var appliedRainbowTex: Texture? = null
    internal var appliedHalo: UUID? = null
    internal var appliedHaloTex: Texture? = null
    internal var appliedRainbowUseFlag = 0f
    internal var appliedHaloUseFlag = 0f

    /** Whether the cloud renderable is currently in the scene: it is added on the first
     * successful noise-texture bind and removed again if the bound id moves to a map that
     * has not landed yet — the viewer draws nothing with a null noise texture, no
     * placeholder (design §6, clouds). */
    internal var cloudInScene = false

    /** Noise-texture ids currently bound to uCloudNoise / uCloudNoiseNext, so the bind
     * only re-issues when the bound id moves (same applied-id pattern as
     * WorldRenderer.refreshTextures). Null while the cloud layer is off. */
    internal var appliedCloudNoise: UUID? = null
    internal var appliedCloudNoiseTex: Texture? = null
    internal var appliedCloudNoiseNext: UUID? = null
    internal var appliedCloudNoiseNextTex: Texture? = null
    internal var appliedCloudBlend = -1.0

    /**
     * Pure-Kotlin per-frame animation state: caches the latest 1 Hz [EnvSample]
     * animation inputs (cloud scroll rate, base cloud_pos_density1, water fog
     * density/modifier, water height, and underwater state) and accumulates
     * cloud scroll delta in place with zero per-frame heap allocations.
     */
    private val frameState = EnvironmentFrameAnimationState()

    /**
     * Displacer cuts for the region water (Killer Frost water prims, spec §3
     * `d`/`x`/`k`; Phase 5 track, step (c)+(d)): the latest world-space cut
     * geometries from [WorldRenderer.syncWaterPrims], stored here so
     * [update] can filter them against the live region water level — the
     * Z-range straddle test needs the level, which only update() knows.
     * Empty until the first sync that finds a displacer.
     */
    private var regionDisplacers: List<WaterPrimRender.DisplacerCutGeometry> = emptyList()

    /**
     * Push the latest displacer cuts for the region water (called from
     * [WorldRenderer.syncWaterPrims] on the object-sync cadence). The
     * uniforms themselves are applied in [update], filtered by the live
     * water level — a stored list is never applied stale, because update()
     * re-filters every sync.
     */
    fun setRegionWaterDisplacers(cuts: List<WaterPrimRender.DisplacerCutGeometry>) {
        regionDisplacers = cuts
    }

    init {
        buildSky()
        buildWater()
        buildClouds()
        buildStars()
        if (auroraSkyMi != null) buildAuroraSky()
        if (godRaysMi != null) buildGodRays()
        // Cloud noise samplers (design §6, clouds): bound white until the first fetch
        // lands; the renderable is not in the scene until then, so nothing samples
        // them. See bindCloudNoise() for the bind policy.
        cloudMi.setParameter("uCloudNoise", materials.white, materials.sampler)
        cloudMi.setParameter("uCloudNoiseNext", materials.white, materials.sampler)
        cloudMi.setParameter("uBlendFactor", 0f)
        cloudMi.setParameter("uCloudQuality", appliedCloudShadingTier.shaderParamValue)
        // Bloom samplers (design §6, stars): bound white until the first fetch
        // lands; the renderable is not in the scene until then, so nothing samples
        // them. The blend factor is always 0.0 — renderStarsDeferred never
        // assigns it anything else. See bindStarBloom() for the bind policy.
        starsMi.setParameter("uBloom", materials.white, materials.sampler)
        starsMi.setParameter("uBloomNext", materials.white, materials.sampler)
        starsMi.setParameter("uBlendFactor", 0f)
        starsMi.setParameter("uUseTexture", 1f)
        starsMi.setParameter("uCustomAlpha", 0f)
        starsMi.setParameter("uStarTime", 0f)
        starsMi.setParameter("uStarAngle", 0f)
        // Sun/moon disc samplers (design §6, sun/moon discs): bound white until the first fetch
        // lands; the shader's uUseSunTexture/uUseMoonTexture flags stay 0 until then, so no disc
        // is ever drawn from the placeholder. See bindSunMoonTextures() for the bind policy.
        skyMi.setParameter("uSunTexture", materials.white, materials.sampler)
        skyMi.setParameter("uSunTextureNext", materials.white, materials.sampler)
        skyMi.setParameter("uMoonTexture", materials.white, materials.sampler)
        skyMi.setParameter("uRainbowTexture", materials.white, materials.sampler)
        skyMi.setParameter("uHaloTexture", materials.white, materials.sampler)
        skyMi.setParameter("uSunBlend", 0f)
        skyMi.setParameter("uUseSunTexture", 0f)
        skyMi.setParameter("uUseMoonTexture", 0f)
        skyMi.setParameter("uUseRainbowTexture", 0f)
        skyMi.setParameter("uUseHaloTexture", 0f)
    }

    private fun buildSky() {
        val (verts, idx) = icosphere(2)
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(verts.size / 3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12).build(engine)
        val vd = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            verts.forEach { b.putFloat(it) }
            b.flip()
        }
        vb.setBufferAt(engine, 0, vd)
        val ib = IndexBuffer.Builder().indexCount(idx.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val id = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
            idx.forEach { b.putShort(it.toShort()) }
            b.flip()
        }
        ib.setBuffer(engine, id)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size).material(0, skyMi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_SKY).castShadows(false).receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, e)
        if (skyLayerVisible) {
            scene.addEntity(e)
            skyInScene = true
        }
        skyEntity = e
        skyVb = vb
        skyIb = ib
        skyIndexCount = idx.size
        skyGeometryBytes = verts.size.toLong() * 4L + idx.size.toLong() * 2L
    }

    /**
     * The cloud layer's dome (design §6, clouds): the same unit icosphere as the sky dome,
     * drawn at renderable priority 2 so this transparent layer blends over the opaque sky
     * dome (drawn last in the opaque pass at priority 7) and the stars (priority 1 in the
     * transparent pass) — the viewer's draw order is haze → heavenly bodies → stars → clouds.
     * The entity is built here but NOT added to the scene — bindCloudNoise() adds it on the
     * first successful noise-texture bind, matching the viewer drawing nothing with a
     * null noise texture.
     */
    private fun buildClouds() {
        val (verts, idx) = icosphere(2)
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(verts.size / 3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12).build(engine)
        val vd = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            verts.forEach { b.putFloat(it) }
            b.flip()
        }
        vb.setBufferAt(engine, 0, vd)
        val ib = IndexBuffer.Builder().indexCount(idx.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val id = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
            idx.forEach { b.putShort(it.toShort()) }
            b.flip()
        }
        ib.setBuffer(engine, id)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size).material(0, cloudMi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_CLOUDS).castShadows(false).receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, e)
        cloudEntity = e
        cloudVb = vb
        cloudIb = ib
        cloudIndexCount = idx.size
        cloudGeometryBytes = verts.size.toLong() * 4L + idx.size.toLong() * 2L
    }

    /**
     * The star field (design §6, stars): 1000 camera-facing billboard quads on the unit
     * dome, built once from the core [StarField] (deterministic seed — the viewer's
     * unseeded ll_frand is not reproducible). The quads are tangent to the sphere, so
     * they face the camera exactly — the dome is centred on the camera, so no per-frame
     * rebuild is needed. Drawn at renderable priority 1 in the transparent pass, after the
     * opaque sky dome (priority 7 in the opaque pass) and before the clouds (priority 2).
     * The entity is built here but NOT added to the scene — bindStarBloom() adds it on the
     * first successful bloom-texture bind, matching the viewer drawing nothing with a null
     * bloom texture.
     */
    private fun buildStars() {
        val quads = StarField.buildQuads(StarField.generate())
        val vb = VertexBuffer.Builder().bufferCount(3).vertexCount(quads.positions.size / 3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8).build(engine)
        fun floatBuf(a: FloatArray) = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
            .also { b ->
                a.forEach { b.putFloat(it) }
                b.flip()
            }
        vb.setBufferAt(engine, 0, floatBuf(quads.positions))
        vb.setBufferAt(engine, 1, floatBuf(quads.colors))
        vb.setBufferAt(engine, 2, floatBuf(quads.uvs))
        val ib = IndexBuffer.Builder().indexCount(quads.indices.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val id = ByteBuffer.allocateDirect(quads.indices.size * 2).order(ByteOrder.nativeOrder())
            .also { b ->
                quads.indices.forEach { b.putShort(it.toShort()) }
                b.flip()
            }
        ib.setBuffer(engine, id)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, quads.indices.size).material(0, starsMi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_STARS_AND_AURORA).castShadows(false).receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, e)
        starEntity = e
        starVb = vb
        starIb = ib
        starIndexCount = quads.indices.size
        starGeometryBytes =
            quads.positions.size.toLong() * 4L +
            quads.colors.size.toLong() * 4L +
            quads.uvs.size.toLong() * 4L +
            quads.indices.size.toLong() * 2L
    }

    private class WaterGpuBuffers(
        val vb: VertexBuffer,
        val ib: IndexBuffer,
        val estimatedGpuBytes: Long,
    ) {
        fun destroy(engine: Engine) {
            engine.destroyVertexBuffer(vb)
            engine.destroyIndexBuffer(ib)
        }
    }

    private fun uploadWaterMesh(mesh: WaterLodGrid.Mesh): WaterGpuBuffers {
        val vb = VertexBuffer.Builder().bufferCount(2).vertexCount(mesh.vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.SHORT4, 0, 8)
            .normalized(VertexBuffer.VertexAttribute.TANGENTS)
            .build(engine)
        var ib: IndexBuffer? = null
        try {
            val vd = ByteBuffer.allocateDirect(mesh.positions.size * 4).order(ByteOrder.nativeOrder())
            for (v in mesh.positions) vd.putFloat(v)
            vd.flip()
            vb.setBufferAt(engine, 0, vd)
            val td = ByteBuffer.allocateDirect(mesh.vertexCount * 8).order(ByteOrder.nativeOrder())
            repeat(mesh.vertexCount) { td.putShort(0).putShort(0).putShort(0).putShort(Short.MAX_VALUE) }
            td.flip()
            vb.setBufferAt(engine, 1, td)
            val indexBuffer = IndexBuffer.Builder().indexCount(mesh.indexCount)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine)
            ib = indexBuffer
            val id = ByteBuffer.allocateDirect(mesh.indexCount * 2).order(ByteOrder.nativeOrder())
            for (i in mesh.indices) id.putShort(i)
            id.flip()
            indexBuffer.setBuffer(engine, id)
            val estimatedBytes = mesh.positions.size.toLong() * 4L +
                mesh.vertexCount.toLong() * 8L +
                mesh.indexCount.toLong() * 2L
            return WaterGpuBuffers(vb = vb, ib = indexBuffer, estimatedGpuBytes = estimatedBytes)
        } catch (e: Throwable) {
            ib?.let { engine.destroyIndexBuffer(it) }
            engine.destroyVertexBuffer(vb)
            throw e
        }
    }

    private fun buildWater() {
        val buffers = waterMeshState.initialize(::uploadWaterMesh)
        waterDriver.setWaterCameraFollow(waterMeshState.waterCameraFollow)
        waterDriver.setWaveDisplacementScale(waterMeshState.waveDisplacementScale)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(128f, 128f, 0f, WaterLodGrid.MAX_RADIUS_METERS, WaterLodGrid.MAX_RADIUS_METERS, WaterLodGrid.BOUNDING_BOX_HALF_HEIGHT))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, buffers.vb, buffers.ib, 0, waterMeshState.indexCount)
            .material(0, waterDriver.waterMi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_WATER).castShadows(false).receiveShadows(false)
            // Water layer only: the refraction pass deselects this bit, so the
            // region water never appears in the behind-water target (see WaterRenderLayers).
            .layerMask(WaterRenderLayers.WATER_LAYER_SELECT, WaterRenderLayers.WATER_LAYER_VALUES)
            .build(engine, e)
        if (waterReceiveShadows) {
            waterDriver.setReceiveShadows(e, true)
        }
        if (waterLayerVisible) {
            scene.addEntity(e)
            waterInScene = true
        }
        waterEntity = e
    }

    private fun buildAuroraSky() {
        val mi = auroraSkyMi ?: return
        val (verts, idx) = icosphere(2)
        val vb = VertexBuffer.Builder().bufferCount(1).vertexCount(verts.size / 3)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12).build(engine)
        val vd = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).also { b ->
            verts.forEach { b.putFloat(it) }
            b.flip()
        }
        vb.setBufferAt(engine, 0, vd)
        val ib = IndexBuffer.Builder().indexCount(idx.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val id = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).also { b ->
            idx.forEach { b.putShort(it.toShort()) }
            b.flip()
        }
        ib.setBuffer(engine, id)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size).material(0, mi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_STARS_AND_AURORA).castShadows(false).receiveShadows(false)
            .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
            .build(engine, e)
        auroraSkyEntity = e
        auroraSkyVb = vb
        auroraSkyIb = ib
        auroraSkyIndexCount = idx.size
        auroraSkyGeometryBytes = verts.size.toLong() * 4L + idx.size.toLong() * 2L
    }

    private fun buildGodRays() {
        val mi = godRaysMi ?: return
        val (verts, idx) = icosphere(2)
        val vertexCount = verts.size / 3
        val uvs = FloatArray(vertexCount * 2) { 0.5f }
        val vb = VertexBuffer.Builder().bufferCount(2).vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.UV0, 1, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        val pBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder())
            .also { b ->
                verts.forEach { b.putFloat(it) }
                b.flip()
            }
        val uBuf = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder())
            .also { b ->
                uvs.forEach { b.putFloat(it) }
                b.flip()
            }
        vb.setBufferAt(engine, 0, pBuf)
        vb.setBufferAt(engine, 1, uBuf)
        val ib = IndexBuffer.Builder().indexCount(idx.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        val iBuf = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder())
            .also { b ->
                idx.forEach { b.putShort(it.toShort()) }
                b.flip()
            }
        ib.setBuffer(engine, iBuf)
        val e = EntityManager.get().create()
        RenderableManager.Builder(1).boundingBox(Box(0f, 0f, 0f, 1.0e6f, 1.0e6f, 1.0e6f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, idx.size).material(0, mi)
            .culling(false).priority(FilamentRenderPolicy.PRIORITY_GOD_RAYS).castShadows(false).receiveShadows(false)
            // Isolate screen-space god rays on SCREEN_OVERLAY_LAYER so they only render in the
            // mono main View and never leak into offscreen, panorama, stereo, or shadow passes.
            .layerMask(WaterRenderLayers.SCREEN_OVERLAY_LAYER_SELECT, WaterRenderLayers.SCREEN_OVERLAY_LAYER_VALUES)
            .build(engine, e)
        godRaysEntity = e
        godRaysVb = vb
        godRaysIb = ib
        godRaysIndexCount = idx.size
        godRaysGeometryBytes = verts.size.toLong() * 4L + uvs.size.toLong() * 4L + idx.size.toLong() * 2L
        godRaysDepthBound = false
        boundGodRaysDepthTexture = null
        bindGodRaysSceneDepthMap(null, force = true)
    }

    /**
     * Bind or unbind the shared mono half-resolution scene depth map on the god-rays material
     * instance. Passing `null` binds the white placeholder with `uUseSceneDepth = 0` so no
     * offscreen pass or target release encounters a depth read-write feedback hazard.
     */
    fun bindGodRaysSceneDepthMap(
        depthTexture: Texture?,
        near: Float = 0.1f,
        far: Float = 1100f,
        force: Boolean = false,
    ) {
        val mi = godRaysMi ?: run {
            godRaysDepthBound = false
            boundGodRaysDepthTexture = null
            return
        }
        if (!force && godRaysDepthBound && boundGodRaysDepthTexture === depthTexture) {
            return
        }
        if (depthTexture != null) {
            val safeNear = near.coerceAtLeast(0.01f)
            val safeFar = far.coerceAtLeast(safeNear + 1f)
            mi.setParameter("uSceneDepthMap", depthTexture, materials.shadowMapSampler)
            mi.setParameter("uUseSceneDepth", 1f)
            mi.setParameter("uDepthNear", safeNear)
            mi.setParameter("uDepthFar", safeFar)
        } else {
            mi.setParameter("uSceneDepthMap", materials.white, materials.shadowMapSampler)
            mi.setParameter("uUseSceneDepth", 0f)
        }
        godRaysDepthBound = true
        boundGodRaysDepthTexture = depthTexture
    }

    private fun ensureAuroraSkyReady(): MaterialInstance? {
        auroraSkyMi?.let { return it }
        val mat = materials.auroraSky ?: return null
        val mi = mat.createInstance()
        auroraSkyMi = mi
        buildAuroraSky()
        return mi
    }

    private fun ensureGodRaysReady(): MaterialInstance? {
        godRaysMi?.let { return it }
        val mat = materials.godRays ?: return null
        val mi = mat.createInstance()
        godRaysMi = mi
        buildGodRays()
        return mi
    }

    /** Update per-frame sky aurora curtains and sun/moon radial god-ray uniforms + visibility. */
    fun updateAurora(
        aurora: AuroraAtmosphereFrame,
        timeSeconds: Float,
        aspect: Float,
        showSky: Boolean,
        effectiveAuroraStrength: Float = aurora.auroraStrength,
        effectiveGodRaysStrength: Float = aurora.godRaysStrength,
        godRaysSampleCount: Int = FilamentRenderPolicy.GOD_RAYS_SAMPLES_HIGH,
    ) {
        val wantAurora = showSky && skyLayerVisible && effectiveAuroraStrength > 0.005f
        val auroraMi = if (wantAurora) ensureAuroraSkyReady() else auroraSkyMi
        if (wantAurora && auroraMi != null && auroraSkyEntity != 0) {
            if (!auroraSkyInScene) {
                scene.addEntity(auroraSkyEntity)
                auroraSkyInScene = true
            }
            auroraMi.setParameter("uAuroraStrength", effectiveAuroraStrength)
            auroraMi.setParameter("uAuroraPhase", aurora.auroraPhase)
            auroraMi.setParameter("uTime", timeSeconds)
            auroraMi.setParameter("uAuroraPrimary", aurora.auroraPrimaryColor[0], aurora.auroraPrimaryColor[1], aurora.auroraPrimaryColor[2])
            auroraMi.setParameter("uAuroraSecondary", aurora.auroraSecondaryColor[0], aurora.auroraSecondaryColor[1], aurora.auroraSecondaryColor[2])
        } else if (auroraSkyInScene && auroraSkyEntity != 0) {
            scene.remove(auroraSkyEntity)
            auroraSkyInScene = false
        }

        val wantGodRays = showSky && skyLayerVisible && effectiveGodRaysStrength > 0.005f
        val raysMi = if (wantGodRays) ensureGodRaysReady() else godRaysMi
        if (wantGodRays && raysMi != null && godRaysEntity != 0) {
            godRaysWantActive = true
            if (!godRaysDirectFallbackSuppressed && !godRaysInScene) {
                scene.addEntity(godRaysEntity)
                godRaysInScene = true
            }
            raysMi.setParameter("uSunScreenPos", aurora.sunScreenU, aurora.sunScreenV)
            raysMi.setParameter("uRayColor", aurora.godRaysColor[0], aurora.godRaysColor[1], aurora.godRaysColor[2])
            raysMi.setParameter("uRayStrength", effectiveGodRaysStrength)
            raysMi.setParameter("uTime", timeSeconds)
            raysMi.setParameter("uAspect", aspect.coerceAtLeast(0.2f))
            raysMi.setParameter("uSampleCount", godRaysSampleCount.toFloat())
            lastAppliedGodRaysStrength = effectiveGodRaysStrength
        } else {
            godRaysWantActive = false
            if (godRaysInScene && godRaysEntity != 0) {
                scene.remove(godRaysEntity)
                godRaysInScene = false
            }
            lastAppliedGodRaysStrength = 0f
        }
    }

    /**
     * Lightweight per-frame animation tick for clouds, stars, region water
     * waves/reflections, and immediate underwater surface/fog transitions.
     * Safely no-ops and returns `false` before the first [EnvSample] arrives.
     * Returns `true` only when the effective fog density, underwater state,
     * or water level changed and [Materials.refog] should be invoked.
     */
    fun updateFrame(
        waterHeight: Float,
        camera: FloatArray,
        timeSeconds: Float,
        lighting: Lighting,
        cloudsPaused: Boolean = false,
    ): Boolean {
        if (!frameState.hasSample) return false
        lastRegionWaterHeight = waterHeight
        return frameState.stepFrame(
            waterHeight = waterHeight,
            cameraZ = camera[2],
            timeSeconds = timeSeconds,
            cloudInScene = cloudInScene,
            starInScene = starInScene,
            onUpdateCloudScroll = { x, y, z ->
                cloudMi.setParameter("uCloudPosDensity1", x, y, z)
            },
            onUpdateStars = { starTime, starAngle ->
                starsMi.setParameter("uStarTime", starTime)
                starsMi.setParameter("uStarAngle", starAngle)
            },
            onUpdateWater = { resolvedWaterHeight, eyeBelow ->
                waterDriver.updateFrame(
                    entity = waterEntity,
                    camera = camera,
                    timeSeconds = timeSeconds,
                    waterHeight = resolvedWaterHeight,
                    wantUnderwater = eyeBelow,
                )
            },
            onMeniscusChanged = { meniscusFactor ->
                waterDriver.setMeniscusFactor(meniscusFactor)
            },
            onFogChanged = { modifiedFogDensity, resolvedWaterHeight ->
                lighting.fogDensity = modifiedFogDensity
                lighting.waterHeight = resolvedWaterHeight
            },
            cloudsPaused = cloudsPaused,
        )
    }

    /**
     * Advances the tier-gated interactive 2D ripple/wake heightfield around the local avatar
     * and binds the resulting slope texture into region water when active.
     */
    fun updateWaterRipples(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
    ) {
        val _ = rippleField.update(
            avatarX = avatarX,
            avatarY = avatarY,
            avatarZ = avatarZ,
            waterHeight = waterHeight,
            dtSeconds = dtSeconds,
            config = config,
            onBeforeDestroyTexture = { waterDriver.bindRippleField(null, 0f, 0f, 0f, 0f) },
        )
        waterDriver.bindRippleField(
            texture = rippleField.activeTexture,
            centerX = rippleField.centerX,
            centerY = rippleField.centerY,
            invWorldSize = rippleField.invWorldSize,
            strength = config.normalStrength,
        )
    }

    /**
     * Switches `clouds.mat` between [CloudShadingTier.LEGACY_SINGLE_TAP] (`0f`) and
     * [CloudShadingTier.VOLUMETRIC_CIRRUS] (`1f`), skipping redundant JNI updates when unchanged.
     */
    fun setCloudShadingTier(tier: CloudShadingTier) {
        if (appliedCloudShadingTier == tier) return
        appliedCloudShadingTier = tier
        cloudMi.setParameter("uCloudQuality", tier.shaderParamValue)
    }

    /** Apply a new environment sample. [waterHeight] is the region's water level, [camera] the eye position. */
    fun update(
        s: EnvSample,
        waterHeight: Float,
        camera: FloatArray,
        timeSeconds: Float,
        pixelAngle: Float,
        lighting: Lighting,
        cloudsPaused: Boolean = false,
    ) {
        setAtmosphereUniforms(skyMi, s)
        val sky = s.sky
        val st = s.state
        fun v(name: String, a: DoubleArray) {
            val f = f3(a)
            skyMi.setParameter(name, f[0], f[1], f[2])
        }
        v("uSunDir", st.sunDirection)
        v("uMoonDir", st.moonDirection)
        // The disc size is the sun/moon scale (LLSettingsSky sun_scale/moon_scale); the shader
        // turns it into the viewer's angular half-size (0.05 / 0.045 × scale, llvosky.cpp:72-73).
        skyMi.setParameter("uSunScale", sky.sunScale.toFloat())
        skyMi.setParameter("uMoonScale", sky.moonScale.toFloat())
        skyMi.setParameter("uMoonBrightness", sky.moonBrightness.toFloat())
        skyMi.setParameter("uMoonUp", if (st.moonUp) 1f else 0f)
        bindSunMoonTextures(s)
        bindRainbowHaloTextures(s)

        setAtmosphereUniforms(cloudMi, s)
        val c = s.sky
        val w = s.water
        val transition = WaterTransitionEvaluator.evaluate(
            cameraZ = camera[2],
            waterHeight = waterHeight,
            rawFogDensity = w.fogDensity.toFloat(),
            fogModifier = w.fogMod,
        )
        val eyeBelow = transition.isUnderwater
        val cd = f3(c.cloudColor)
        cloudMi.setParameter("uCloudColor", cd[0], cd[1], cd[2])
        // Scroll fold (design §6, CLOUD_SCROLL resolved): the accumulated delta is
        // folded into the bound d1.xy with x negated — there is no scroll uniform in
        // the viewer; the shader's `uv1 += d1.xy` is the only consumer. The delta
        // lives in frameState because it persists across sky transitions
        // (LLEnvironment::mCloudScrollDelta) and advances smoothly in updateFrame().
        frameState.recordSync(
            cloudScrollRate = c.cloudScrollRate,
            cloudPosDensity1 = c.cloudPosDensity1,
            waterFogDensity = w.fogDensity,
            waterFogMod = w.fogMod,
            waterHeight = waterHeight,
            eyeUnderwater = eyeBelow,
            effectiveFogDensity = transition.effectiveFogDensity,
            timeSeconds = timeSeconds,
            onUpdateCloudScroll = { x, y, z ->
                cloudMi.setParameter("uCloudPosDensity1", x, y, z)
            },
            cloudsPaused = cloudsPaused,
        )
        val d2 = f3(c.cloudPosDensity2)
        cloudMi.setParameter("uCloudPosDensity2", d2[0], d2[1], d2[2])
        cloudMi.setParameter("uCloudScale", c.cloudScale.toFloat())
        cloudMi.setParameter("uCloudVariance", c.cloudVariance.toFloat())
        cloudMi.setParameter("uCloudQuality", appliedCloudShadingTier.shaderParamValue)
        bindCloudNoise(s)
        bindStarBloom(s, timeSeconds)

        val fog = f3(w.fogColor)
        val lc = f3(st.lightDiffuse)
        val zenithSky = Env.atmosphereColor(sky, st, doubleArrayOf(0.0, 0.0, 1.0))
        lastRegionWaterHeight = waterHeight
        val ns = f3(w.normalScale)
        waterDriver.update(
            entity = waterEntity,
            sample = s,
            camera = camera,
            params = WaterSurfaceParams(
                fogColorR = fog[0],
                fogColorG = fog[1],
                fogColorB = fog[2],
                fogDensity = w.fogDensity.toFloat(),
                fogModifier = w.fogMod,
                fresnelScale = w.fresnelScale.toFloat(),
                fresnelOffset = w.fresnelOffset.toFloat(),
                timeSeconds = timeSeconds,
                pixelAngle = pixelAngle,
                waterHeight = waterHeight,
                waveDir1X = w.wave1Direction[0].toFloat(),
                waveDir1Y = w.wave1Direction[1].toFloat(),
                waveDir2X = w.wave2Direction[0].toFloat(),
                waveDir2Y = w.wave2Direction[1].toFloat(),
                normalScaleMapX = ns[0],
                normalScaleMapY = ns[1],
                normalScaleMapZ = ns[2],
                normalMapCurrent = w.normalMap,
                normalMapNext = s.waterNext.normalMap,
                waterBlend = s.waterBlend.toFloat(),
                blurMultiplier = w.blurMultiplier,
                refractionAbove = w.scaleAbove.toFloat(),
                refractionBelow = w.scaleBelow.toFloat(),
                displacers = regionDisplacers,
                displacerTarget = DisplacerCut.REGION,
                snellStrength = 1f,
                meniscusFactor = transition.meniscusIntensity,
                skyZenithR = zenithSky[0].toFloat().coerceIn(0f, 4f),
                skyZenithG = zenithSky[1].toFloat().coerceIn(0f, 4f),
                skyZenithB = zenithSky[2].toFloat().coerceIn(0f, 4f),
                waveDisplacementScale = waterMeshState.waveDisplacementScale,
                waterCameraFollow = waterMeshState.waterCameraFollow,
            ),
            wantUnderwater = eyeBelow,
        )

        // Surfaces are lit by the one scene light (design §6, all-effects audit E-1):
        // lightDirection is sun / moon / straight down, lightDiffuse sun / moon / black.
        lighting.lightDir = f3(st.lightDirection)
        lighting.lightColor = lc
        // Scene ambient (design §6, E-6, session 259): the RAW sky ambient by day
        // (EnvSample.ambientColor) — the viewer's AMBIENT uniform is getTotalAmbient()
        // (raw); the cloud-shadow raise is re-applied in-shader for the analytic amblit
        // term only and never reaches the probe scale, so Lighting.ambient (IBL
        // intensity + reflections fingerprint) must not carry it. The water ambient
        // above deliberately keeps the raised sunAmbient (the amblit analogue).
        lighting.ambient = f3(s.ambientColor)
        // Water fog (design §6, underwater bullet; session 247, E-4): the
        // per-sync fog uniforms for the alpha-path materials (`prim_blend.mat`
        // + `prim_lit_mask.mat`, via `Materials.refog`). The density is
        // modified for the underwater state here — the viewer's
        // `getModifiedWaterFogDensity`, applied in
        // `LLSettingsVOWater::applySpecial` (`llsettingsvo.cpp:1130-1131`) —
        // while the eye position itself is read directly in-shader via
        // Filament's `getWorldCameraPosition()`, so camera movement needs no
        // per-frame fog uniform broadcasts.
        lighting.fogColor = f3(w.fogColor)
        lighting.fogDensity = transition.effectiveFogDensity
        lighting.fogKS = WaterFog.waterFogKS(st.lightDirection[2]).toFloat()
        lighting.waterHeight = waterHeight
        // The clear colour behind everything, for pixels the dome does not cover: the horizon colour.
        val horizon = Env.toneMapSky(Env.atmosphereColor(sky, st, doubleArrayOf(1.0, 0.0, 0.05)))
        lighting.sky = floatArrayOf(horizon[0].toFloat(), horizon[1].toFloat(), horizon[2].toFloat())
    }

    /**
     * Bind the reflections cubemap into the region water via [WaterMaterialDriver].
     */
    fun bindEnvironmentMap(texture: Texture?) {
        waterDriver.bindEnvironmentMap(texture)
    }

    /**
     * Bind the refraction color and optional sampleable depth textures into the region water via
     * [WaterMaterialDriver].
     */
    fun bindRefractionMap(texture: Texture?, depthTexture: Texture? = null) {
        waterDriver.bindRefractionMap(texture, depthTexture)
    }

    /**
     * Bind or unbind the dedicated planar water reflection texture and `proj * view` matrix into
     * the region water via [WaterMaterialDriver].
     */
    fun bindPlanarReflectionMap(
        texture: Texture?,
        reflectionMatrix: FloatArray?,
        maxLod: Float = 0f,
    ) {
        waterDriver.bindPlanarReflectionMap(texture, reflectionMatrix, maxLod)
    }

    /** Rebind region water normal-map samplers after [Materials.sampler] anisotropy changes. */
    fun rebindWaterSamplers() {
        waterDriver.rebindNormalMapSamplers()
    }

    /**
     * Unbind the interactive water ripple texture from region water materials and retire the GPU
     * ripple texture and native staging ring via deferred destruction.
     */
    fun releaseWaterRipples() {
        rippleField.release { waterDriver.bindRippleField(null, 0f, 0f, 0f, 0f) }
    }

    /** Update region water geometry, camera-follow flag, and wave displacement scale when [DeviceTier] changes. */
    fun updateDeviceTier(tier: DeviceTier) {
        if (tier == DeviceTier.CONSTRAINED) {
            releaseWaterRipples()
        }
        val inst = if (waterEntity != 0) engine.renderableManager.getInstance(waterEntity) else 0
        val changed = waterMeshState.updateDeviceTier(
            tier = tier,
            canSwapGeometry = inst != 0,
            upload = ::uploadWaterMesh,
            bindGeometry = { buffers, indexCount -> bindWaterGeometry(inst, buffers, indexCount) },
            destroy = { buffers -> buffers.destroy(engine) },
        )
        if (!changed) return
        waterDriver.setWaterCameraFollow(waterMeshState.waterCameraFollow)
        waterDriver.setWaveDisplacementScale(waterMeshState.waveDisplacementScale)
    }

    /**
     * Applies the per-frame resolved [RegionWaterMeshConfig] to region water geometry and vertex
     * wave uniforms. Downgrades to the flat quad apply immediately, while upgrades back to the
     * 8-ring LOD grid are debounced by [RegionWaterMeshTierState].
     */
    fun updateWaterMeshPolicy(config: RegionWaterMeshConfig): Boolean {
        val inst = if (waterEntity != 0) engine.renderableManager.getInstance(waterEntity) else 0
        val changed = waterMeshState.updatePolicy(
            config = config,
            canSwapGeometry = inst != 0,
            upload = ::uploadWaterMesh,
            bindGeometry = { buffers, indexCount -> bindWaterGeometry(inst, buffers, indexCount) },
            destroy = { buffers -> buffers.destroy(engine) },
        )
        if (!changed) return false
        waterDriver.setWaterCameraFollow(waterMeshState.waterCameraFollow)
        waterDriver.setWaveDisplacementScale(waterMeshState.waveDisplacementScale)
        return true
    }

    private fun bindWaterGeometry(
        renderableInstance: Int,
        buffers: WaterGpuBuffers,
        indexCount: Int,
    ) {
        engine.renderableManager.setGeometryAt(
            renderableInstance,
            0,
            RenderableManager.PrimitiveType.TRIANGLES,
            buffers.vb,
            buffers.ib,
            0,
            indexCount,
        )
    }

    /** Enable or disable directional CSM shadow reception on the region water plane. */
    fun setWaterReceiveShadows(enabled: Boolean) {
        if (waterReceiveShadows == enabled) return
        waterReceiveShadows = enabled
        if (waterEntity != 0) {
            waterDriver.setReceiveShadows(waterEntity, enabled)
        }
    }

    /**
     * Lazily attach `water_lit.mat` to the region water driver after a runtime tier upgrade and
     * re-apply the current shadow reception preference without hitting the unchanged-flag early return.
     */
    fun onWaterLitMaterialAttached() {
        val _ = waterDriver.attachLitMaterialIfAvailable(waterEntity)
        if (waterEntity != 0) {
            waterDriver.setReceiveShadows(waterEntity, waterReceiveShadows)
        }
    }

    /**
     * Detach and destroy single-owner optional material instances disabled by [policy] (e.g. on
     * runtime downgrade to [app.linkpoint.core.DeviceTier.CONSTRAINED]) before [Materials] retires
     * their parent Filament [com.google.android.filament.Material] handles.
     *
     * Must run on the Filament render thread.
     */
    fun releaseDisabledOptionalMaterials(policy: RenderTierPolicy) {
        if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AURORA_SKY)) {
            if (auroraSkyEntity != 0) {
                if (auroraSkyInScene) scene.remove(auroraSkyEntity)
                engine.destroyEntity(auroraSkyEntity)
                EntityManager.get().destroy(auroraSkyEntity)
                auroraSkyEntity = 0
            }
            auroraSkyInScene = false
            auroraSkyVb?.let { engine.destroyVertexBuffer(it) }
            auroraSkyIb?.let { engine.destroyIndexBuffer(it) }
            auroraSkyVb = null
            auroraSkyIb = null
            auroraSkyIndexCount = 0
            auroraSkyGeometryBytes = 0L
            auroraSkyMi?.let { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            auroraSkyMi = null
        }
        if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS)) {
            if (godRaysEntity != 0) {
                if (godRaysInScene) scene.remove(godRaysEntity)
                engine.destroyEntity(godRaysEntity)
                EntityManager.get().destroy(godRaysEntity)
                godRaysEntity = 0
            }
            godRaysInScene = false
            godRaysWantActive = false
            godRaysDepthBound = false
            boundGodRaysDepthTexture = null
            lastAppliedGodRaysStrength = 0f
            godRaysVb?.let { engine.destroyVertexBuffer(it) }
            godRaysIb?.let { engine.destroyIndexBuffer(it) }
            godRaysVb = null
            godRaysIb = null
            godRaysIndexCount = 0
            godRaysGeometryBytes = 0L
            godRaysMi?.let { mi ->
                if (safeMaterialNativeObject(mi) != 0L) {
                    engine.destroyMaterialInstance(mi)
                }
            }
            godRaysMi = null
        }
        if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_WATER_LIT)) {
            val _ = waterDriver.detachAndDestroyLitMaterial(waterEntity)
        }
    }

    /** Record all texture UUIDs currently bound to sky, cloud, star, and region water samplers. */
    fun collectActiveTextures(out: MutableSet<UUID>) = collectActiveTexturesImpl(out)

    /** Rebind or safely unbind any environment sampler referencing [oldTexture] before Filament destroys it. */
    fun onBeforeDestroyTexture(
        oldTexture: Texture,
        replacement: Texture?,
        replacementRequiresShaderSrgbDecode: Boolean = false,
    ) = onBeforeDestroyTextureImpl(oldTexture, replacement, replacementRequiresShaderSrgbDecode)

    fun destroy() {
        if (skyEntity != 0) {
            if (skyInScene) scene.remove(skyEntity)
            engine.destroyEntity(skyEntity)
            EntityManager.get().destroy(skyEntity)
        }
        if (waterEntity != 0) {
            if (waterInScene) scene.remove(waterEntity)
            engine.destroyEntity(waterEntity)
            EntityManager.get().destroy(waterEntity)
        }
        if (cloudEntity != 0) {
            if (cloudInScene) scene.remove(cloudEntity)
            engine.destroyEntity(cloudEntity)
            EntityManager.get().destroy(cloudEntity)
        }
        if (starEntity != 0) {
            if (starInScene) scene.remove(starEntity)
            engine.destroyEntity(starEntity)
            EntityManager.get().destroy(starEntity)
        }
        if (auroraSkyEntity != 0) {
            if (auroraSkyInScene) scene.remove(auroraSkyEntity)
            engine.destroyEntity(auroraSkyEntity)
            EntityManager.get().destroy(auroraSkyEntity)
        }
        if (godRaysEntity != 0) {
            if (godRaysInScene) scene.remove(godRaysEntity)
            engine.destroyEntity(godRaysEntity)
            EntityManager.get().destroy(godRaysEntity)
        }
        skyInScene = false
        waterInScene = false
        cloudInScene = false
        starInScene = false
        auroraSkyInScene = false
        godRaysInScene = false
        destroyed = true
        skyGeometryBytes = 0L
        cloudGeometryBytes = 0L
        starGeometryBytes = 0L
        auroraSkyGeometryBytes = 0L
        godRaysGeometryBytes = 0L
        skyVb?.let { engine.destroyVertexBuffer(it) }
        skyIb?.let { engine.destroyIndexBuffer(it) }
        waterMeshState.buffers?.destroy(engine)
        cloudVb?.let { engine.destroyVertexBuffer(it) }
        cloudIb?.let { engine.destroyIndexBuffer(it) }
        starVb?.let { engine.destroyVertexBuffer(it) }
        starIb?.let { engine.destroyIndexBuffer(it) }
        auroraSkyVb?.let { engine.destroyVertexBuffer(it) }
        auroraSkyIb?.let { engine.destroyIndexBuffer(it) }
        godRaysVb?.let { engine.destroyVertexBuffer(it) }
        godRaysIb?.let { engine.destroyIndexBuffer(it) }
        engine.destroyMaterialInstance(skyMi)
        rippleField.destroy { waterDriver.bindRippleField(null, 0f, 0f, 0f, 0f) }
        waterDriver.destroy()
        engine.destroyMaterialInstance(cloudMi)
        engine.destroyMaterialInstance(starsMi)
        auroraSkyMi?.let { engine.destroyMaterialInstance(it) }
        godRaysMi?.let { engine.destroyMaterialInstance(it) }
        godRaysDepthBound = false
        boundGodRaysDepthTexture = null
    }

    companion object {
        /**
         * Pure-JVM cloud shading tier resolution shared by [EnvironmentRenderer] and
         * [WorldRendererEnvironmentDelegate.syncQualityPostOptions].
         */
        fun resolveCloudShadingTier(
            preset: GraphicsPreset,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            batterySaverEnabled: Boolean = false,
            thermalThrottling: Boolean = false,
            gpuOverloaded: Boolean = false,
            postProcessingSupported: Boolean = true,
        ): CloudShadingTier = WorldRenderOptimization.resolveCloudShadingTier(
            presetLevel = preset.level,
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            gpuOverloaded = gpuOverloaded,
            postProcessingSupported = postProcessingSupported,
        )
    }

    /** Unit icosphere (20 * 4^n faces) with triangles wound inward, as seen from inside the dome. */
    private fun icosphere(subdivisions: Int): Pair<FloatArray, IntArray> {
        val t = (1 + sqrt(5.0)) / 2
        val seed = listOf(
            doubleArrayOf(-1.0, t, 0.0), doubleArrayOf(1.0, t, 0.0), doubleArrayOf(-1.0, -t, 0.0), doubleArrayOf(1.0, -t, 0.0),
            doubleArrayOf(0.0, -1.0, t), doubleArrayOf(0.0, 1.0, t), doubleArrayOf(0.0, -1.0, -t), doubleArrayOf(0.0, 1.0, -t),
            doubleArrayOf(t, 0.0, -1.0), doubleArrayOf(t, 0.0, 1.0), doubleArrayOf(-t, 0.0, -1.0), doubleArrayOf(-t, 0.0, 1.0),
        )
        fun norm(v: DoubleArray): DoubleArray {
            val l = sqrt(v.sumOf { it * it })
            return DoubleArray(3) { v[it] / l }
        }
        val verts = ArrayList(seed.map(::norm))
        var faces = listOf(
            intArrayOf(0, 11, 5), intArrayOf(0, 5, 1), intArrayOf(0, 1, 7), intArrayOf(0, 7, 10), intArrayOf(0, 10, 11),
            intArrayOf(1, 5, 9), intArrayOf(5, 11, 4), intArrayOf(11, 10, 2), intArrayOf(10, 7, 6), intArrayOf(7, 1, 8),
            intArrayOf(3, 9, 4), intArrayOf(3, 4, 2), intArrayOf(3, 2, 6), intArrayOf(3, 6, 8), intArrayOf(3, 8, 9),
            intArrayOf(4, 9, 5), intArrayOf(2, 4, 11), intArrayOf(6, 2, 10), intArrayOf(8, 6, 7), intArrayOf(9, 8, 1),
        )
        repeat(subdivisions) {
            val cache = HashMap<Long, Int>()
            fun mid(a: Int, b: Int): Int {
                val key = if (a < b) a.toLong() * 100000 + b else b.toLong() * 100000 + a
                return cache.getOrPut(key) {
                    verts.add(norm(DoubleArray(3) { (verts[a][it] + verts[b][it]) / 2 }))
                    verts.size - 1
                }
            }
            val next = ArrayList<IntArray>()
            for ((a, b, c) in faces.map { Triple(it[0], it[1], it[2]) }) {
                val ab = mid(a, b)
                val bc = mid(b, c)
                val ca = mid(c, a)
                next += intArrayOf(a, ab, ca)
                next += intArrayOf(b, bc, ab)
                next += intArrayOf(c, ca, bc)
                next += intArrayOf(ab, bc, ca)
            }
            faces = next
        }
        val out = FloatArray(verts.size * 3) { verts[it / 3][it % 3].toFloat() }
        val idx = IntArray(faces.size * 3)
        for ((i, f) in faces.withIndex()) {
            idx[i * 3] = f[0]
            idx[i * 3 + 1] = f[2]
            idx[i * 3 + 2] = f[1]
        }
        return out to idx
    }
}
